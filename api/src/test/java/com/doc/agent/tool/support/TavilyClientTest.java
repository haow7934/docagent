package com.doc.agent.tool.support;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.common.exception.BusinessException;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 用本地 HTTP 服务代替 Tavily，核对发出去的请求和对错误的处理。
class TavilyClientTest {

    private HttpServer server;
    private int replyStatus;
    private String replyBody;
    private String authorization;
    private String requestBody;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", exchange -> {
            authorization = exchange.getRequestHeaders().getFirst("Authorization");
            requestBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            byte[] body = replyBody.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(replyStatus, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsTheKeyInTheHeaderAndReturnsTheJson() throws Exception {
        replyStatus = 200;
        replyBody = "{\"results\":[{\"title\":\"标题\"}]}";

        JsonNode response = client("tvly-test").call("/search", Map.of("query", "协同编辑"));

        assertThat(authorization).isEqualTo("Bearer tvly-test");
        assertThat(new ObjectMapper().readTree(requestBody).path("query").asText()).isEqualTo("协同编辑");
        assertThat(response.path("results").path(0).path("title").asText()).isEqualTo("标题");
    }

    // 返回错误状态码时抛出，消息带上 Tavily 给的原因，网关把它作为报错结果交给模型。
    @Test
    void anErrorStatusCarriesTheReason() {
        replyStatus = 429;
        replyBody = "{\"detail\":{\"error\":\"rate limited\"}}";

        assertThatThrownBy(() -> client("tvly-test").call("/search", Map.of("query", "q")))
                .isInstanceOf(BusinessException.class)
                .hasMessageStartingWith("调用 Tavily 失败：")
                .hasMessageContaining("rate limited");
    }

    @Test
    void refusesWithoutAKey() {
        assertThatThrownBy(() -> client("").call("/search", Map.of("query", "q")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("TAVILY_API_KEY");
        assertThat(requestBody).isNull();
    }

    private TavilyClient client(String apiKey) {
        return new TavilyClient("http://127.0.0.1:" + server.getAddress().getPort(), apiKey);
    }
}
