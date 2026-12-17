package com.doc.document.client;

import com.doc.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

/**
 * Agent 对文档的读写、版本恢复都经协同服务，而不是直接落库。
 *
 * <p>写必须走这里：直接写库时打开着编辑器的那份 ydoc 并不知情，它随后的防抖回存
 * 会把改动整片覆盖掉。读也必须走这里，否则同一次 run 里第二次读会读到
 * 尚未回存的旧内容。</p>
 *
 * <p>协同服务认的是密钥，不查用户权限，所以调用方要先查好权限再调。</p>
 */
@Component
public class CollabClient {

    private static final Logger log = LoggerFactory.getLogger(CollabClient.class);

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    // 协同服务改完要当场回存，几十万字的文档也只要一两秒，到这么久就是它卡住了
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(20);

    private final RestClient http;
    private final String secret;

    public CollabClient(
            @Value("${ai.collab.url}") String baseUrl,
            @Value("${ai.collab.secret}") String secret) {
        // 必须钉死 HTTP/1.1：RestClient 默认的 JDK 客户端会先试 HTTP/2，而协同服务的
        // HTTP 层是 uWebSockets，只认 1.1，会把升级握手当成非法方法回 405 text/html。
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(CONNECT_TIMEOUT)
                .build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.http = RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(baseUrl)
                .build();
        this.secret = secret;
    }

    // 读整篇 markdown，编辑器里还没回存的改动也在里面。读不到抛 BusinessException。
    public String read(String documentId) {
        Map<String, Object> result = call("/ai/read", Map.of("documentId", documentId));
        if (result.get("error") != null) {
            throw new BusinessException(String.valueOf(result.get("error")));
        }
        return (String) result.get("markdown");
    }

    // 替换一段原文。替换不了、或者改了但没保存下来，返回里有 error，是给模型看的原因。
    public Map<String, Object> replace(String documentId, String oldText, String newText) {
        return call("/ai/replace", Map.of("documentId", documentId, "old", oldText, "new", newText));
    }

    /**
     * 整篇换成 markdown 的内容，返回换掉之前的 markdown。
     * 协同服务会当场回存，回存要更新文档行，所以调用方不能拿着这一行的事务锁来调。
     */
    public String overwrite(String documentId, String markdown) {
        Map<String, Object> result = call("/ai/overwrite",
                Map.of("documentId", documentId, "markdown", markdown == null ? "" : markdown));
        if (result.get("error") != null) {
            throw new BusinessException("协同服务写入失败: " + result.get("error"));
        }
        return String.valueOf(result.get("previous"));
    }

    /**
     * 断开这篇文档的全部连接，编辑器会自动重连并重新鉴权。权限变了、文档删了之后调用，
     * 要在改动提交之后，不然重连时查到的还是旧权限。
     *
     * <p>协同服务连不上时只记日志：这时也没有连接需要断开，不影响已经完成的操作。</p>
     */
    public void disconnect(String documentId) {
        try {
            call("/ai/disconnect", Map.of("documentId", documentId));
        } catch (BusinessException e) {
            log.warn("断开协同连接失败: documentId={}, {}", documentId, e.getMessage());
        }
    }

    // markdown 转协同状态。不带 documentId：那侧是纯函数，不碰任何已存在的文档。
    public byte[] convert(String markdown) {
        try {
            byte[] state = http.post()
                    .uri("/ai/convert")
                    .header("X-AI-Secret", secret)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("markdown", markdown == null ? "" : markdown))
                    .retrieve()
                    .body(byte[].class);
            if (state == null || state.length == 0) {
                throw new BusinessException("协同服务返回了空的协同状态");
            }
            return state;
        } catch (RestClientException e) {
            throw new BusinessException("协同服务不可达，无法建立文档: " + e.getMessage());
        }
    }

    private Map<String, Object> call(String path, Map<String, Object> body) {
        try {
            // 出错时协同服务也返回 JSON，原因在 error 里，由调用方处理
            return http.post()
                    .uri(path)
                    .header("X-AI-Secret", secret)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .onStatus(HttpStatusCode::isError, (request, response) -> { })
                    .body(new ParameterizedTypeReference<>() { });
        } catch (RestClientException e) {
            throw new BusinessException("协同服务不可达，文档读写暂不可用: " + e.getMessage());
        }
    }
}
