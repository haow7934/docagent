package com.doc.agentservice.llm;

import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.ModelToolDefinition;
import com.doc.agentservice.context.SystemMessage;
import com.doc.agentservice.context.TokenUsage;
import com.doc.agentservice.context.ToolMessage;
import com.doc.agentservice.context.UserMessage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.config.MultiModelConfig;
import com.openai.errors.UnauthorizedException;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 用本地服务器回放从 DeepSeek 录下的响应来测客户端，协议两头都验：发出去的请求，和真实回复解析成什么。
 */
class LlmClientTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String MODEL = "deepseek-flash";

    private HttpServer server;
    private final Deque<HttpHandler> replies = new ArrayDeque<>();
    private final List<String> requests = new ArrayList<>();
    private LlmClient client;

    @BeforeEach
    void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/chat/completions", exchange -> {
            requests.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            replies.poll().handle(exchange);
        });
        server.start();

        client = new LlmClient(config(Map.of(MODEL,
                model("DeepSeek", "test-key", "http://127.0.0.1:" + server.getAddress().getPort()))));
    }

    @AfterEach
    void stopServer() {
        server.stop(0);
    }

    @Test
    void sendsTheChainAndToolsInTheOpenAiShape() throws Exception {
        replies.add(json(200, fixture("deepseek-answer.json")));

        client.complete(MODEL, List.of(
                new SystemMessage("你是文档助手"),
                new UserMessage("查一下 Spring AI"),
                new AssistantMessage("", "先搜一下", List.of(
                        new AssistantMessage.ToolCall("call-1", "web_search", "{\"query\":\"Spring AI\"}"))),
                new ToolMessage("call-1", "{\"status\":\"success\"}")
        ), List.of(new ModelToolDefinition("web_search", "搜索网页", Map.of(
                "type", "object",
                "properties", Map.of("query", Map.of("type", "string")),
                "required", List.of("query")))));

        JsonNode request = JSON.readTree(requests.get(0));
        assertThat(request.path("model").asText()).isEqualTo("deepseek-flash");

        JsonNode messages = request.path("messages");
        assertThat(messages).extracting(message -> message.path("role").asText())
                .containsExactly("system", "user", "assistant", "tool");
        JsonNode call = messages.get(2).path("tool_calls").get(0);
        assertThat(call.path("id").asText()).isEqualTo("call-1");
        assertThat(call.path("type").asText()).isEqualTo("function");
        assertThat(call.path("function").path("name").asText()).isEqualTo("web_search");
        assertThat(call.path("function").path("arguments").asText()).isEqualTo("{\"query\":\"Spring AI\"}");
        assertThat(messages.get(2).path("reasoning_content").asText()).isEqualTo("先搜一下");
        assertThat(messages.get(3).path("tool_call_id").asText()).isEqualTo("call-1");

        JsonNode function = request.path("tools").get(0).path("function");
        assertThat(function.path("name").asText()).isEqualTo("web_search");
        assertThat(function.path("parameters").path("required").get(0).asText()).isEqualTo("query");
        assertThat(function.path("parameters").path("properties").path("query").path("type").asText())
                .isEqualTo("string");
    }

    @Test
    void readsToolCallsReasoningAndCacheHitsOffARealReply() {
        replies.add(json(200, fixture("deepseek-tool-call.json")));

        LlmClient.ModelResponse response = client.complete(MODEL,
                List.of(new UserMessage("帮我查一下 Spring AI 是什么")), List.of());

        assertThat(response.message().content()).isEmpty();
        assertThat(response.message().reasoning()).startsWith("The user asks about Spring AI");
        assertThat(response.message().toolCalls()).singleElement().satisfies(call -> {
            assertThat(call.id()).isEqualTo("call_00_GMLgAaUiibI6copx9Qte1783");
            assertThat(call.name()).isEqualTo("web_search");
            assertThat(call.arguments()).contains("Spring AI");
        });
        assertThat(response.usage()).isEqualTo(new TokenUsage(307L, 0L, 91L));
        assertThat(response.end()).isEqualTo(LlmClient.End.COMPLETE);
    }

    /** 输出到了长度上限：finish_reason 是 length，回复不完整。 */
    @Test
    void marksAReplyCutOffAtTheOutputLimit() {
        String cutOff = fixture("deepseek-answer.json")
                .replaceFirst("\"finish_reason\"\\s*:\\s*\"stop\"", "\"finish_reason\":\"length\"");
        assertThat(cutOff).contains("\"finish_reason\":\"length\"");
        replies.add(json(200, cutOff));

        LlmClient.ModelResponse response = client.complete(MODEL,
                List.of(new UserMessage("写一篇长文")), List.of());

        assertThat(response.end()).isEqualTo(LlmClient.End.TRUNCATED);
    }

    @Test
    void readsTheCachedShareFromTheStandardField() {
        replies.add(json(200, fixture("deepseek-answer.json")));

        LlmClient.ModelResponse response = client.complete(MODEL,
                List.of(new UserMessage("问题")), List.of());

        assertThat(response.message().content()).startsWith("Spring AI");
        assertThat(response.message().hasToolCalls()).isFalse();
        assertThat(response.usage().cachedPromptTokens()).isEqualTo(256L);
    }

    @Test
    void retriesARateLimitedCall() {
        replies.add(json(429, "{\"error\":{\"message\":\"Rate limit reached\"}}"));
        replies.add(json(200, fixture("deepseek-answer.json")));

        LlmClient.ModelResponse response = client.complete(MODEL,
                List.of(new UserMessage("问题")), List.of());

        assertThat(requests).hasSize(2);
        assertThat(response.message().content()).isNotBlank();
    }

    @Test
    void doesNotRetryARejectedKey() {
        replies.add(json(401, "{\"error\":{\"message\":\"Authentication Fails\","
                + "\"type\":\"authentication_error\",\"code\":\"invalid_request_error\"}}"));

        assertThatThrownBy(() -> client.complete(MODEL,
                List.of(new UserMessage("问题")), List.of()))
                .isInstanceOf(UnauthorizedException.class);
        assertThat(requests).hasSize(1);
    }

    /**
     * 真实的 DeepSeek 流：先推理，再正文，最后四个工具调用。每个分片一到就交给 listener，推理内容自己拼，
     * 回复完整返回，用量取自最后一片。
     */
    @Test
    void streamsAReplyPieceByPieceAndReturnsItWhole() throws Exception {
        replies.add(sse(streamEvents()));
        Recorder heard = new Recorder();

        LlmClient.ModelResponse response = client.stream(MODEL,
                List.of(new UserMessage("先帮我把两边的资料查一下")), List.of(), heard);

        JsonNode request = JSON.readTree(requests.get(0));
        assertThat(request.path("stream").asBoolean()).isTrue();
        assertThat(request.path("stream_options").path("include_usage").asBoolean()).isTrue();

        AssistantMessage reply = response.message();
        assertThat(reply.reasoning()).isNotEmpty().isEqualTo(heard.reasoning.toString());
        assertThat(reply.content()).isNotEmpty().isEqualTo(heard.text.toString());
        assertThat(reply.toolCalls()).hasSize(4).isEqualTo(heard.calls);
        for (AssistantMessage.ToolCall call : reply.toolCalls()) {
            assertThat(call.id()).startsWith("call_");
            assertThat(call.name()).isEqualTo("web_search");
            assertThat(JSON.readTree(call.arguments()).path("query").asText()).isNotBlank();
        }
        // 模型先推理，再说要做什么，最后发起工具调用
        assertThat(heard.order).startsWith("reasoning").endsWith("call");
        assertThat(heard.order.indexOf("text")).isGreaterThan(heard.order.lastIndexOf("reasoning"));
        assertThat(heard.order.indexOf("call")).isGreaterThan(heard.order.lastIndexOf("text"));
        assertThat(response.usage()).isEqualTo(new TokenUsage(327L, 0L, 266L));
        assertThat(response.end()).isEqualTo(LlmClient.End.COMPLETE);
    }

    /**
     * 下一个调用一开始，前一个就交出去，不等回复结束。服务端扣住最后一片，等第三个调用交出去才发；
     * 要等整条回复才交出调用的客户端，在这里永远等不到。
     */
    @Test
    void handsOutACallBeforeTheReplyFinishes() {
        List<String> events = streamEvents();
        CountDownLatch thirdHeard = new CountDownLatch(3);
        AtomicBoolean heardBeforeTheEnd = new AtomicBoolean();
        replies.add(exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                // 最后两条是带 finish_reason 的那片和 [DONE]
                write(out, events.subList(0, events.size() - 2));
                out.flush();
                heardBeforeTheEnd.set(thirdHeard.await(5, TimeUnit.SECONDS));
                write(out, events.subList(events.size() - 2, events.size()));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        Recorder heard = new Recorder() {
            @Override
            public void onToolCall(AssistantMessage.ToolCall call) {
                super.onToolCall(call);
                thirdHeard.countDown();
            }
        };

        client.stream(MODEL, List.of(new UserMessage("查资料")), List.of(), heard);

        assertThat(heardBeforeTheEnd).isTrue();
    }

    /**
     * 第三个调用收到一半时流断了。前两个已经在调用方执行，所以返回它们而不是抛异常；收了一半的第三个丢掉，
     * 也拿不到用量。
     */
    @Test
    void returnsTheCallsHandedOutWhenTheStreamBreaks() {
        List<String> events = streamEvents();
        replies.add(broken(events.subList(0, firstPieceOf(events, 2) + 3)));
        Recorder heard = new Recorder();

        LlmClient.ModelResponse response = client.stream(MODEL,
                List.of(new UserMessage("查资料")), List.of(), heard);

        assertThat(response.end()).isEqualTo(LlmClient.End.INTERRUPTED);
        assertThat(response.message().toolCalls()).hasSize(2).isEqualTo(heard.calls);
        assertThat(response.usage()).isEqualTo(TokenUsage.zero());
    }

    /** 一个调用都没交出去，就没有在执行的：断开按普通失败处理。 */
    @Test
    void throwsWhenTheStreamBreaksBeforeAnyCallIsComplete() {
        List<String> events = streamEvents();
        replies.add(broken(events.subList(0, firstPieceOf(events, 0) + 3)));
        Recorder heard = new Recorder();

        assertThatThrownBy(() -> client.stream(MODEL,
                List.of(new UserMessage("查资料")), List.of(), heard))
                .isInstanceOf(RuntimeException.class);
        assertThat(heard.calls).isEmpty();
    }

    /** 到了输出长度上限，正在收的调用被截断：丢掉它，之前的照常保留。 */
    @Test
    void dropsTheCallCutOffAtTheOutputLimit() {
        List<String> events = streamEvents();
        String last = events.get(events.size() - 2);
        String cutOff = last.replace("\"finish_reason\":\"tool_calls\"", "\"finish_reason\":\"length\"");
        assertThat(cutOff).contains("\"finish_reason\":\"length\"");
        List<String> truncated = new ArrayList<>(events.subList(0, firstPieceOf(events, 1) + 3));
        truncated.add(cutOff);
        truncated.add("[DONE]");
        replies.add(sse(truncated));
        Recorder heard = new Recorder();

        LlmClient.ModelResponse response = client.stream(MODEL,
                List.of(new UserMessage("查资料")), List.of(), heard);

        assertThat(response.end()).isEqualTo(LlmClient.End.TRUNCATED);
        assertThat(response.message().toolCalls()).hasSize(1).isEqualTo(heard.calls);
        assertThat(response.usage().completionTokens()).isEqualTo(266L);
    }

    /** 没配 key 的模型不建客户端，调用时当场报错。 */
    @Test
    void rejectsAModelWithoutAKey() {
        LlmClient unconfigured = new LlmClient(config(Map.of("gpt-6-luna",
                model("GPT", "", "https://api.openai.com/v1"))));
        assertThatThrownBy(() -> unconfigured.complete("gpt-6-luna",
                List.of(new UserMessage("问题")), List.of()))
                .hasMessageContaining("Model not available: gpt-6-luna");
    }

    /** 按顺序记下流交给 listener 的内容。 */
    private static class Recorder implements LlmClient.StreamListener {

        final StringBuilder reasoning = new StringBuilder();
        final StringBuilder text = new StringBuilder();
        final List<AssistantMessage.ToolCall> calls = new ArrayList<>();
        final List<String> order = new ArrayList<>();

        @Override
        public void onReasoning(String piece) {
            reasoning.append(piece);
            order.add("reasoning");
        }

        @Override
        public void onText(String piece) {
            text.append(piece);
            order.add("text");
        }

        @Override
        public void onToolCall(AssistantMessage.ToolCall call) {
            calls.add(call);
            order.add("call");
        }
    }

    private static HttpHandler json(int status, String body) {
        return exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            // 让 SDK 的退避不拖慢测试
            exchange.getResponseHeaders().add("Retry-After-Ms", "10");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        };
    }

    /** 正常发完的流。 */
    private static HttpHandler sse(List<String> events) {
        return exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                write(out, events);
            }
        };
    }

    /** 中途断开的流：响应头声明的字节数比实际发的多，客户端读到一半连接就断了。 */
    private static HttpHandler broken(List<String> events) {
        return exchange -> {
            byte[] bytes = String.join("", events.stream().map(e -> "data: " + e + "\n\n").toList())
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length + 1_000L);
            OutputStream out = exchange.getResponseBody();
            out.write(bytes);
            out.flush();
            try {
                exchange.close();
            } catch (RuntimeException e) {
                // 少发了字节，服务端会报错，要的就是这个效果
            }
        };
    }

    private static void write(OutputStream out, List<String> events) throws IOException {
        for (String event : events) {
            out.write(("data: " + event + "\n\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    /** 录下的流里按顺序的 data 行，最后一条是 [DONE]。 */
    private static List<String> streamEvents() {
        return fixture("deepseek-stream-tool-calls.txt").lines()
                .filter(line -> line.startsWith("data: "))
                .map(line -> line.substring("data: ".length()))
                .toList();
    }

    /** 这个 index 的调用从哪一片开始。 */
    private static int firstPieceOf(List<String> events, int index) {
        for (int i = 0; i < events.size(); i++) {
            if (events.get(i).startsWith("{")) {
                try {
                    JsonNode calls = JSON.readTree(events.get(i))
                            .path("choices").path(0).path("delta").path("tool_calls");
                    if (calls.isArray() && calls.path(0).path("index").asInt(-1) == index) {
                        return i;
                    }
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        throw new IllegalArgumentException("No call with index " + index);
    }

    private static MultiModelConfig config(Map<String, MultiModelConfig.ModelConfig> models) {
        MultiModelConfig config = new MultiModelConfig();
        config.setModels(new LinkedHashMap<>(models));
        return config;
    }

    private static MultiModelConfig.ModelConfig model(String name, String apiKey, String baseUrl) {
        MultiModelConfig.ModelConfig model = new MultiModelConfig.ModelConfig();
        model.setName(name);
        model.setApiKey(apiKey);
        model.setBaseUrl(baseUrl);
        return model;
    }

    private static String fixture(String name) {
        try (InputStream in = LlmClientTest.class.getResourceAsStream("/llm/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
