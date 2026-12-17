package com.doc.agent.core.llm;

import com.doc.agent.config.MultiModelConfig;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.SystemMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.message.UserMessage;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

// 对每家模型服务的真实 API 走一遍工具往返：模型发起工具调用，拿到工具结果后回答。key 取自环境变量。
@EnabledIfEnvironmentVariable(named = "RUN_LIVE_MODEL_TESTS", matches = "true")
class LlmClientLiveTest {

    @ParameterizedTest
    @CsvSource({
            "deepseek-flash, DEEPSEEK_API_KEY, https://api.deepseek.com",
            "deepseek-v4-pro, DEEPSEEK_API_KEY, https://api.deepseek.com",
            "qwen4-max, DASHSCOPE_API_KEY, https://dashscope.aliyuncs.com/compatible-mode/v1",
            "qwen3.8-max, DASHSCOPE_API_KEY, https://dashscope.aliyuncs.com/compatible-mode/v1"
    })
    void completesAToolRoundTrip(String model, String keyVariable, String baseUrl) {
        MultiModelConfig.ModelConfig settings = new MultiModelConfig.ModelConfig();
        settings.setName(model);
        settings.setApiKey(System.getenv(keyVariable));
        settings.setBaseUrl(baseUrl);
        MultiModelConfig config = new MultiModelConfig();
        config.setModels(new LinkedHashMap<>(Map.of(model, settings)));
        LlmClient client = new LlmClient(config);

        List<ModelToolDefinition> tools = List.of(new ModelToolDefinition("web_search", "搜索网页", Map.of(
                "type", "object",
                "properties", Map.of("query", Map.of("type", "string")),
                "required", List.of("query"))));
        List<ChatMessage> chain = new ArrayList<>(List.of(
                new SystemMessage("你是文档助手。需要查资料时必须调用工具。"),
                new UserMessage("帮我查一下 Spring AI 是什么，用一句话回答。")));
        LlmClient.ModelResponse asked = client.complete(model, chain, tools);
        assertThat(asked.message().toolCalls()).isNotEmpty();
        // 推理内容随助手消息传回，第二次请求要被接受
        assertThat(asked.message().reasoning()).isNotEmpty();
        assertThat(asked.usage().promptTokens()).isPositive();

        chain.add(asked.message());
        for (AssistantMessage.ToolCall call : asked.message().toolCalls()) {
            chain.add(new ToolMessage(call.id(),
                    "Spring AI 是 Spring 官方的 AI 应用开发框架，为对话、嵌入、工具调用提供统一的 Java 接口。"));
        }
        LlmClient.ModelResponse answered = client.complete(model, chain, tools);
        assertThat(answered.message().content()).contains("Spring");
    }
}
