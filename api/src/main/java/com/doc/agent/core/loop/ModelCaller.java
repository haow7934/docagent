package com.doc.agent.core.loop;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.exception.StopException;
import com.doc.agent.core.llm.LlmClient;
import com.doc.agent.core.llm.TokenUsage;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.stream.TaskEventStream;
import com.openai.errors.OpenAIServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 第 2 步：把这一轮的上下文发给模型，流式地拿回它的回复。推理和正文每来一个分片就推一个
 * {@code model_delta}；工具调用一收完整就推 {@code tool_call}，再交给调用方开始执行，
 * 不等模型说完；说完再推一个 {@code context_usage}，是现在上下文有多大。回复和工具结果在这一轮
 * 结束时一起追加到当前任务（{@link AgentLoop}）。
 */
@Component
public class ModelCaller {

    private static final Logger log = LoggerFactory.getLogger(ModelCaller.class);

    @Autowired
    private LlmClient modelClient;
    @Autowired
    private ContextManager contextManager;
    @Autowired
    private TaskEventStream events;

    /**
     * @param onToolCall 一个调用收完整时调用，在本线程上、按模型声明的顺序；
     *                   {@code tool_call} 先推，所以前端总是先看到调用、再看到它的结果
     */
    public LlmClient.ModelResponse call(AgentState state,
                                        ContextManager.Context context,
                                        Consumer<AssistantMessage.ToolCall> onToolCall) {
        String taskId = state.getTaskId();
        LlmClient.ModelResponse response;
        try {
            response = modelClient.stream(
                    state.getConfig().model(), context.messages(), context.tools(),
                    new LlmClient.StreamListener() {
                        @Override
                        public void onReasoning(String text) {
                            events.publish(taskId, "model_delta", Map.of("kind", "reasoning", "text", text));
                        }

                        @Override
                        public void onText(String text) {
                            events.publish(taskId, "model_delta", Map.of("kind", "text", "text", text));
                        }

                        @Override
                        public void onToolCall(AssistantMessage.ToolCall call) {
                            events.publish(taskId, "tool_call", Map.of(
                                    "toolCallId", call.id(),
                                    "toolName", call.name(),
                                    "arguments", call.arguments()));
                            onToolCall.accept(call);
                        }
                    });
        } catch (OpenAIServiceException e) {
            // 这几类错误重发还是同一个结果，SDK 不重试，这里按原因结束。限流、服务端出错由 SDK
            // 重试过，用完了仍然失败的照常抛出，算运行失败
            StopReason reason = switch (e.statusCode()) {
                case 401, 403 -> StopReason.MODEL_AUTH_FAILED;
                case 402 -> StopReason.MODEL_BALANCE_INSUFFICIENT;
                case 400, 404, 422 -> StopReason.MODEL_REQUEST_REJECTED;
                default -> throw e;
            };
            throw new StopException(reason, e.getMessage());
        }
        AssistantMessage reply = response.message();
        state.chargeModelCall(response.usage());
        logUsage(state, response.usage(), context.messages());
        events.publish(taskId, "context_usage", Map.of(
                "contextTokens", state.getContextTokens(),
                "contextWindow", contextManager.getContextWindowTokens()));

        if (!reply.content().isBlank()) {
            state.setAnswer(reply.content());
        }
        return response;
    }

    /**
     * 每次调模型记一行：花了多少、其中多少是工具结果。要看的是逐轮的走势，运行总数看不出来。
     *
     * <p>前缀一直保得住，缓存命中占比会逐轮涨到接近整条链；改写了前面的消息，链再长也贴着零。
     * 两种花的 token 一样多，要修的地方不同，所以逐次记，不只记总和。</p>
     *
     * <p>链长记在同一行：链变短的那次命中占比掉下来，就是组装时改写了历史。</p>
     *
     * <p>工具结果的长度从旧到新列，和清理规则处理的顺序一致：「保留最近 n 条」能省多少，
     * 就是去掉最后 n 项后的和，事后只能从这里算。</p>
     */
    private void logUsage(AgentState state, TokenUsage usage, List<ChatMessage> messages) {
        long prompt = usage.promptTokens();
        long cached = usage.cachedPromptTokens();
        log.info("Iteration {} of task {}: messages={} est={} prompt={} cached={} ({}%) "
                        + "completion={} resultChars={}",
                state.getBudget().iterationsUsed(),
                state.getTaskId(),
                messages.size(),
                contextManager.estimateTokens(messages),
                prompt,
                cached,
                prompt == 0L ? 0L : Math.round(cached * 100.0 / prompt),
                usage.completionTokens(),
                messages.stream()
                        .filter(ToolMessage.class::isInstance)
                        .map(message -> message.content().length())
                        .toList());
    }
}
