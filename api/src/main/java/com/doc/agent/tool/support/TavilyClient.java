package com.doc.agent.tool.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.doc.common.exception.BusinessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.net.http.HttpClient;
import java.time.Duration;
import java.util.Map;

// 调 Tavily 的 HTTP 接口，web_search 和 web_fetch 共用。
@Component
public class TavilyClient {

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
    // Tavily 自己抓一个网页最多等 10 秒，这里要比它长
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(20);

    private final RestClient http;
    private final String apiKey;

    public TavilyClient(
            @Value("${ai.tavily.base-url}") String baseUrl,
            @Value("${ai.tavily.api-key}") String apiKey) {
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build());
        requestFactory.setReadTimeout(READ_TIMEOUT);
        this.http = RestClient.builder()
                .requestFactory(requestFactory)
                .baseUrl(baseUrl)
                .build();
        this.apiKey = apiKey;
    }

    /**
     * 调一个接口，返回它的 JSON。
     *
     * @throws BusinessException 没有配置 key、连不上或返回错误状态码；消息可以直接交给模型
     */
    public JsonNode call(String path, Map<String, Object> body) {
        if (apiKey.isBlank()) {
            throw new BusinessException("联网搜索和网页读取未配置，请设置 TAVILY_API_KEY");
        }
        try {
            return http.post()
                    .uri(path)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(JsonNode.class);
        } catch (RestClientException e) {
            // 返回错误状态码时，消息里带着 Tavily 给的原因
            throw new BusinessException("调用 Tavily 失败：" + e.getMessage());
        }
    }
}
