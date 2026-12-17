package com.doc.agentservice.llm;

import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.ChatMessage;
import com.doc.agentservice.context.ModelToolDefinition;
import com.doc.agentservice.context.SystemMessage;
import com.doc.agentservice.context.TokenUsage;
import com.doc.agentservice.context.ToolMessage;
import com.doc.agentservice.context.UserMessage;
import com.doc.agentservice.config.MultiModelConfig;
import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.ChatCompletion;
import com.openai.core.http.StreamResponse;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionFunctionTool;
import com.openai.models.chat.completions.ChatCompletionMessage;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionStreamOptions;
import com.openai.models.chat.completions.ChatCompletionSystemMessageParam;
import com.openai.models.chat.completions.ChatCompletionTool;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import com.openai.models.chat.completions.ChatCompletionUserMessageParam;
import com.openai.models.completions.CompletionUsage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 调模型的统一入口，主循环、子 Agent 和压缩都走这里。
 *
 * <p>通过 openai-java 说 OpenAI 协议，也只有这个类接触 SDK 的类型，其余代码都用 {@link ChatMessage}。
 * DeepSeek 和 Qwen 在协议之外多给的推理内容，在这里从响应的额外属性里读出来。</p>
 *
 * <p>模型取自 {@code ai.models}，应用启动时给每个配了 API key 的模型建一个客户端。</p>
 *
 * <p>重试交给 SDK：408、409、429、5xx 和 I/O 错误按指数退避加抖动重试，遵守 {@code Retry-After}；
 * 其余状态以 SDK 对应的异常抛给调用方。SDK 只在收到响应之前重试，流开始后中途断开不重试。</p>
 */
@Component
public class LlmClient {

    private static final Logger log = LoggerFactory.getLogger(LlmClient.class);

    /** DeepSeek 和 Qwen 放推理内容的字段，不属于 OpenAI 协议。 */
    private static final String REASONING_CONTENT = "reasoning_content";

    /** 有 key 的模型才有客户端；键是模型名。 */
    private final Map<String, OpenAIClient> clients = new HashMap<>();

    public LlmClient(MultiModelConfig config) {
        config.getModels().forEach((model, settings) -> {
            if (settings.available()) {
                clients.put(model, OpenAIOkHttpClient.builder()
                        .apiKey(settings.getApiKey())
                        .baseUrl(settings.getBaseUrl())
                        .build());
            }
        });
    }

    /**
     * 调一次模型 API 的结果：模型的回复，加上这次调用的用量。
     *
     * <p>回复是消息链上的一条消息，用量是这次请求的花费，不属于对话，所以两者分开装。
     * 用量和回复一起回来、不走旁路，因为它是预算的输入，要在产生它的同一步里记账。</p>
     *
     * @param end 回复是怎么结束的；不是 {@link End#COMPLETE} 时回复不完整
     */
    public record ModelResponse(AssistantMessage message, TokenUsage usage, End end) {
    }

    /** 一次回复怎么结束的。 */
    public enum End {
        /** 模型说完了。 */
        COMPLETE,
        /** 输出到了长度上限被截断（{@code finish_reason=length}）。 */
        TRUNCATED,
        /** 流式输出中途断开，回复里只有断开前收完整的部分。 */
        INTERRUPTED
    }

    /**
     * 流式调用时模型输出到达的回调，都在调用 {@link #stream} 的线程上按到达顺序调用。
     */
    public interface StreamListener {

        /** 推理内容的一个分片。 */
        void onReasoning(String text);

        /** 正文的一个分片。 */
        void onText(String text);

        /** 一个工具调用收完整了，模型可能还在继续输出。 */
        void onToolCall(AssistantMessage.ToolCall call);
    }

    /** @param tools 这一轮给模型的工具；空列表就是不给 */
    public ModelResponse complete(String model,
                                  List<ChatMessage> messages,
                                  List<ModelToolDefinition> tools) {
        ChatCompletion completion = client(model).chat().completions()
                .create(params(model, messages, tools).build());
        ChatCompletion.Choice choice = completion.choices().get(0);
        ChatCompletionMessage reply = choice.message();
        List<AssistantMessage.ToolCall> calls = reply.toolCalls().orElse(List.of()).stream()
                .map(ChatCompletionMessageToolCall::asFunction)
                .map(call -> new AssistantMessage.ToolCall(
                        call.id(), call.function().name(), call.function().arguments()))
                .toList();
        // 用量是预算的输入，缺了就报错，不当成 0
        CompletionUsage usage = completion.usage().orElseThrow();
        return new ModelResponse(
                new AssistantMessage(reply.content().orElse(""),
                        reasoningOf(reply._additionalProperties()), calls),
                usageOf(usage),
                ChatCompletion.Choice.FinishReason.LENGTH.equals(choice.finishReason())
                        ? End.TRUNCATED : End.COMPLETE);
    }

    /**
     * 流式调用：推理和正文每来一个分片就交给 {@code listener}，工具调用一收完整就交出去，
     * 不等模型说完。返回的回复和 {@link #complete} 一样是完整的一条。
     *
     * <p>工具调用按 {@code index} 分片到达。下一个 {@code index} 开始，或者收到
     * {@code finish_reason} 为 {@code tool_calls}、{@code stop}，前一个才算收完整；
     * 到了长度上限或者流断开时正在收的那个参数不完整，丢掉，不交出去。</p>
     *
     * <p>流中途断开时：一个调用都没交出去，照常抛异常；交出去过，调用方已经在执行它们了，
     * 不能当它们没发生，所以不抛，带着它们以 {@link End#INTERRUPTED} 返回。用量在最后一个
     * 分片里，断开的那次拿不到，记 0。</p>
     */
    public ModelResponse stream(String model,
                                List<ChatMessage> messages,
                                List<ModelToolDefinition> tools,
                                StreamListener listener) {
        ChatCompletionCreateParams params = params(model, messages, tools)
                .streamOptions(ChatCompletionStreamOptions.builder().includeUsage(true).build())
                .build();
        StringBuilder reasoning = new StringBuilder();
        StringBuilder text = new StringBuilder();
        List<AssistantMessage.ToolCall> calls = new ArrayList<>();
        PartialCall receiving = null;
        CompletionUsage usage = null;
        End end = null;

        try (StreamResponse<ChatCompletionChunk> stream =
                     client(model).chat().completions().createStreaming(params)) {
            Iterator<ChatCompletionChunk> chunks = stream.stream().iterator();
            while (chunks.hasNext()) {
                ChatCompletionChunk chunk = chunks.next();
                // DeepSeek 把用量放在带 finish_reason 的那片里，OpenAI 放在之后一个没有 choices 的片里
                if (chunk.usage().isPresent()) {
                    usage = chunk.usage().get();
                }
                for (ChatCompletionChunk.Choice choice : chunk.choices()) {
                    ChatCompletionChunk.Choice.Delta delta = choice.delta();
                    // 推理内容逐片出现在额外属性里，SDK 不会帮着拼，自己拼
                    String reasoningPiece = reasoningOf(delta._additionalProperties());
                    if (!reasoningPiece.isEmpty()) {
                        reasoning.append(reasoningPiece);
                        listener.onReasoning(reasoningPiece);
                    }
                    String textPiece = delta.content().orElse("");
                    if (!textPiece.isEmpty()) {
                        text.append(textPiece);
                        listener.onText(textPiece);
                    }
                    for (ChatCompletionChunk.Choice.Delta.ToolCall piece : delta.toolCalls().orElse(List.of())) {
                        if (receiving == null || receiving.index != piece.index()) {
                            if (receiving != null) {
                                calls.add(receiving.handOut(listener));
                            }
                            receiving = new PartialCall(piece.index());
                        }
                        receiving.add(piece);
                    }
                    if (choice.finishReason().isPresent()) {
                        ChatCompletionChunk.Choice.FinishReason reason = choice.finishReason().get();
                        boolean said = ChatCompletionChunk.Choice.FinishReason.TOOL_CALLS.equals(reason)
                                || ChatCompletionChunk.Choice.FinishReason.STOP.equals(reason);
                        if (receiving != null && said) {
                            calls.add(receiving.handOut(listener));
                        }
                        receiving = null;
                        end = ChatCompletionChunk.Choice.FinishReason.LENGTH.equals(reason)
                                ? End.TRUNCATED : End.COMPLETE;
                    }
                }
            }
        } catch (RuntimeException e) {
            if (calls.isEmpty()) {
                throw e;
            }
            log.warn("Model stream broke after {} tool call(s) were handed out", calls.size(), e);
            if (end == null) {
                end = End.INTERRUPTED;
            }
        }

        AssistantMessage reply = new AssistantMessage(text.toString(), reasoning.toString(), calls);
        if (end == null) {
            // 流结束了却没收到 finish_reason：和断开一样，回复不完整
            if (calls.isEmpty()) {
                throw new IllegalStateException("Model stream ended before the reply finished");
            }
            log.warn("Model stream ended without a finish reason after {} tool call(s)", calls.size());
            end = End.INTERRUPTED;
        }
        if (usage == null) {
            // 用量是预算的输入，缺了就报错；只有调用已经交出去时才记 0，理由同上
            if (calls.isEmpty()) {
                throw new IllegalStateException("Model stream carried no usage");
            }
            return new ModelResponse(reply, TokenUsage.zero(), end);
        }
        return new ModelResponse(reply, usageOf(usage), end);
    }

    /** 正在分片到达的一个工具调用。id 和名字在第一片里，参数分散在后面每一片里。 */
    private static final class PartialCall {

        private final long index;
        private String id = "";
        private String name = "";
        private final StringBuilder arguments = new StringBuilder();

        private PartialCall(long index) {
            this.index = index;
        }

        private void add(ChatCompletionChunk.Choice.Delta.ToolCall piece) {
            piece.id().ifPresent(value -> id = value);
            piece.function().ifPresent(function -> {
                function.name().ifPresent(value -> name = value);
                function.arguments().ifPresent(arguments::append);
            });
        }

        private AssistantMessage.ToolCall handOut(StreamListener listener) {
            AssistantMessage.ToolCall call = new AssistantMessage.ToolCall(id, name, arguments.toString());
            listener.onToolCall(call);
            return call;
        }
    }

    /** 没配 key 的模型没有客户端：当场报错，列出能用的模型。 */
    private OpenAIClient client(String model) {
        OpenAIClient client = clients.get(model);
        if (client == null) {
            throw new IllegalStateException("Model not available: " + model
                    + "; available models are " + clients.keySet());
        }
        return client;
    }

    private static ChatCompletionCreateParams.Builder params(String model,
                                                             List<ChatMessage> messages,
                                                             List<ModelToolDefinition> tools) {
        ChatCompletionCreateParams.Builder params = ChatCompletionCreateParams.builder().model(model);
        // 消息链转成协议里的消息
        for (ChatMessage message : messages) {
            if (message instanceof SystemMessage system) {
                params.addMessage(ChatCompletionSystemMessageParam.builder()
                        .content(system.content()).build());
            } else if (message instanceof UserMessage user) {
                params.addMessage(ChatCompletionUserMessageParam.builder()
                        .content(user.content()).build());
            } else if (message instanceof AssistantMessage assistant) {
                ChatCompletionAssistantMessageParam.Builder param =
                        ChatCompletionAssistantMessageParam.builder().content(assistant.content());
                for (AssistantMessage.ToolCall call : assistant.toolCalls()) {
                    param.addToolCall(ChatCompletionMessageFunctionToolCall.builder()
                            .id(call.id())
                            .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                                    .name(call.name())
                                    .arguments(call.arguments())
                                    .build())
                            .build());
                }
                // 推理内容原样传回：DeepSeek 要求带工具的请求带上之前每一轮的推理，
                // 模型靠它接着上一步的思路往下想；不带工具时它会忽略
                if (!assistant.reasoning().isEmpty()) {
                    param.putAdditionalProperty(REASONING_CONTENT, JsonValue.from(assistant.reasoning()));
                }
                params.addMessage(param.build());
            } else if (message instanceof ToolMessage tool) {
                params.addMessage(ChatCompletionToolMessageParam.builder()
                        .toolCallId(tool.toolCallId())
                        .content(tool.content())
                        .build());
            }
        }
        // 工具定义转成 function 工具；参数的 JSON Schema 原样放进 parameters
        if (!tools.isEmpty()) {
            List<ChatCompletionTool> functions = new ArrayList<>();
            for (ModelToolDefinition tool : tools) {
                FunctionParameters.Builder parameters = FunctionParameters.builder();
                tool.parameters().forEach((key, value) ->
                        parameters.putAdditionalProperty(key, JsonValue.from(value)));
                functions.add(ChatCompletionTool.ofFunction(ChatCompletionFunctionTool.builder()
                        .function(FunctionDefinition.builder()
                                .name(tool.name())
                                .description(tool.description())
                                .parameters(parameters.build())
                                .build())
                        .build()));
            }
            params.tools(functions);
        }
        return params;
    }

    /** 推理内容不在协议里，DeepSeek 和 Qwen 放在 reasoning_content；没有或为 null 时是空串。 */
    private static String reasoningOf(Map<String, JsonValue> additionalProperties) {
        JsonValue value = additionalProperties.get(REASONING_CONTENT);
        Optional<String> text = value == null ? Optional.empty() : value.asString();
        return text.orElse("");
    }

    /** 缓存命中读标准的 prompt_tokens_details.cached_tokens，DeepSeek 和 Qwen 都返回它。 */
    private static TokenUsage usageOf(CompletionUsage usage) {
        return new TokenUsage(
                usage.promptTokens(),
                usage.promptTokensDetails()
                        .flatMap(CompletionUsage.PromptTokensDetails::cachedTokens)
                        .orElse(0L),
                usage.completionTokens());
    }
}
