package com.doc.agent.core.context;

import com.doc.agent.core.exception.StopException;
import com.doc.agent.core.llm.ModelToolDefinition;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.SystemMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.message.UserMessage;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.entity.SessionSummary;
import com.doc.agent.service.SessionMessageService;
import lombok.Getter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 拼出一次模型调用的消息链。
 *
 * <p>会话记录按发给模型的样子存：压缩直接改写记录（{@link MicroCompactor}）或折进摘要
 * （{@link AutoCompactor}），拼装只是照读。两次压缩之间每轮读到的链相同，前缀缓存才保得住。</p>
 *
 * <p>之前的对话按原本的轮次发送，不拼成一条文字记录。系统提示词和任务上下文（工作区、用户记忆）
 * 原样取自这次运行冻结的配置，不在这里现算：否则运行中改了自己的文档或记下新记忆，就会改写链头，
 * 丢掉前缀缓存。</p>
 *
 * <p>系统提示词所有任务共用；各任务不同的上下文作为第一条消息发送，不接在系统提示词末尾：
 * 模型服务把工具定义排在系统提示词后面，那里一变，工具定义连同之后的内容都掉出前缀缓存。</p>
 */
@Component
public class ContextManager {

    private static final Logger log = LoggerFactory.getLogger(ContextManager.class);

    @Autowired
    private SessionMessageService sessionMessageService;

    @Autowired
    private MicroCompactor microCompactor;

    @Autowired
    private AutoCompactor autoCompactor;

    @Autowired
    private AgentToolRegistry toolRegistry;

    @Autowired
    private PromptEngineeringService promptEngineeringService;

    @Getter
    @Value("${ai.agent.context-window-tokens}")
    private long contextWindowTokens;

    @Value("${ai.agent.chars-per-token}")
    private double charsPerToken;

    // 链到窗口的这个比例就压缩
    @Value("${ai.agent.compact-at-ratio}")
    private double compactAtRatio;

    // 小压缩要压到这个比例以下，压不到就接着大压缩
    @Value("${ai.agent.compact-target-ratio}")
    private double compactTargetRatio;

    // 用户离开这么久再回来，新任务开始时先做一次小压缩
    @Value("${ai.agent.offload-after-ms}")
    private long offloadAfterMs;

    /**
     * 第 1 步准备好的上下文：这一轮发给模型的消息链和工具。
     *
     * @param wrapUp 预算已经用完：这一轮不给工具，只让模型用已有的内容收尾
     */
    public record Context(List<ChatMessage> messages,
                          List<ModelToolDefinition> tools,
                          boolean wrapUp) {
    }

    /**
     * 第 1 步：准备这一轮发给模型的上下文。
     *
     * <p>压缩只在两种时候做：用户离开一段时间后回来的第一轮，这时前缀缓存早就冷了；链涨到
     * 窗口的 {@code compactAtRatio}，不压就快放不下了。其余时候不动消息，前缀缓存才稳定。</p>
     *
     * <p>预算用完的那一轮不给工具，并在链尾说明原因：系统提示词里承诺过的工具突然不见，
     * 模型会当成故障。</p>
     *
     * @throws StopException 压缩之后还是放不进窗口
     */
    public Context prepare(AgentState state, List<SessionMessage> history, SessionSummary summary) {
        if (state.getBudget().iterationsUsed() == 0) {
            LocalDateTime lastSeen = previousMessageTime(state, history, summary);
            if (lastSeen != null && Duration.between(lastSeen, LocalDateTime.now()).toMillis() > offloadAfterMs) {
                microCompactor.compact(history);
            }
        }

        List<ChatMessage> messages = buildMessages(state, history, summary);
        // 量的是马上要发的这条链，只有这时才知道它多大；这次运行的累计用量说明不了这一次放不放得下
        if (nearlyFull(messages)) {
            // 小压缩会改写较早的工具结果；大压缩写摘要发的是改写之前这条，它的前缀上一轮刚发过，缓存里有
            List<ChatMessage> beforeMicro = messages;
            microCompactor.compact(history);
            messages = buildMessages(state, history, summary);
            // 小压缩要留出余量：刚好压到线下一点，下一轮又会超，每轮改写消息、缓存每轮失效
            if (estimateTokens(messages) > contextWindowTokens * compactTargetRatio
                    && autoCompactor.compact(state, history, summary, beforeMicro)) {
                messages = buildMessages(state, history, summary);
            }
            if (estimateTokens(messages) > contextWindowTokens) {
                throw new StopException(StopReason.CONTEXT_EXHAUSTED,
                        "chain does not fit the context window: " + state.getTaskId());
            }
        }

        if (state.budgetExhausted()) {
            messages.add(new UserMessage(promptEngineeringService.budgetExhaustedInstruction()));
            return new Context(messages, List.of(), true);
        }
        return new Context(messages,
                toolRegistry.modelTools(state.getConfig().availableTools()), false);
    }

    // 历史按消息编号升序排列，只有摘要覆盖了之前的消息时才需要补查时间。
    private LocalDateTime previousMessageTime(AgentState state, List<SessionMessage> history, SessionSummary summary) {
        for (int i = history.size() - 1; i >= 0; i--) {
            SessionMessage message = history.get(i);
            if (message.getTaskId() != null && !state.getTaskId().equals(message.getTaskId())) {
                return message.getCreateTime();
            }
        }
        return summary.getCoveredTo() == null ? null
                : sessionMessageService.lastMessageTimeBefore(state.getSessionId(), state.getTaskId());
    }

    // 这条链是不是快占满窗口了：主循环到这时压缩，子 Agent 到这时收尾。
    public boolean nearlyFull(List<ChatMessage> messages) {
        return estimateTokens(messages) > contextWindowTokens * compactAtRatio;
    }

    /**
     * 估算发送这条链要多少 token。
     *
     * <p>按字符数估，不用分词器：分词器只对一个模型的词表准，换个模型就不准。这个数用来决定要不要压缩，
     * 压早了代价小，压晚了请求会被拒，所以除数故意取小、宁可高估。</p>
     */
    public long estimateTokens(List<ChatMessage> messages) {
        long chars = 0;
        for (ChatMessage message : messages) {
            chars += message.content().length();
            if (message instanceof AssistantMessage assistant) {
                chars += assistant.reasoning().length();
                for (AssistantMessage.ToolCall call : assistant.toolCalls()) {
                    chars += call.name().length() + call.arguments().length();
                }
            }
        }
        return (long) Math.ceil(chars / Math.max(0.5, charsPerToken));
    }

    /**
     * 拼出下一次模型调用的消息链。
     *
     * <p>系统提示词和上下文取自这次运行冻结的配置、放在最前面，都不和会话记录一起存：改它们不会改写历史，
     * 多个任务的会话里也各只有一份。</p>
     */
    public List<ChatMessage> buildMessages(AgentState state, List<SessionMessage> history, SessionSummary summary) {
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(state.getConfig().systemPrompt()));
        if (!state.getConfig().context().isBlank()) {
            messages.add(new UserMessage(state.getConfig().context()));
        }

        // 从摘要覆盖到的位置之后开始读，之前的由摘要代替
        if (summary.getSummaryText() != null) {
            messages.add(new UserMessage(summary.getSummaryText()));
        }

        Set<String> declaredCalls = new HashSet<>();
        for (SessionMessage message : history) {
            switch (message.getRole()) {
                case "user" -> messages.add(new UserMessage(message.getContent()));
                case "assistant" -> {
                    AssistantMessage reply = new AssistantMessage(
                            message.getContent(), message.getReasoning(), message.getToolCalls());
                    if (!reply.hasToolCalls() && reply.content().isBlank()) {
                        continue;
                    }
                    reply.toolCalls().forEach(call -> declaredCalls.add(call.id()));
                    messages.add(reply);
                }
                case "tool" -> {
                    // 认领它的调用不在链上：两个任务在同一个会话里交替写入，调用那条
                    // 已经折进了摘要。协议不收没有调用的结果，丢掉它。
                    if (!declaredCalls.contains(message.getToolCallId())) {
                        log.warn("Dropping orphan tool response {} in session {}",
                                message.getToolCallId(), state.getSessionId());
                        continue;
                    }
                    messages.add(new ToolMessage(message.getToolCallId(), message.getContent()));
                }
                default -> throw new IllegalStateException(
                        "Unsupported history role: " + message.getRole());
            }
        }
        return messages;
    }

    /**
     * 最后一条 assistant 消息里还没有工具结果的工具调用。
     *
     * <p>从链上读出来，不单独存：每个调用都有结果之前，模型这一轮就没结束，链本身已经说明了这点，
     * 另存一份只可能和它对不上。</p>
     *
     * <p>从链尾往回找到那条 assistant 消息就停，它之后的都是它的工具结果，更早的历史不碰。</p>
     */
    public List<AssistantMessage.ToolCall> pendingToolCalls(List<ChatMessage> messages) {
        Set<String> answered = new HashSet<>();
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage message = messages.get(i);
            if (message instanceof ToolMessage response) {
                answered.add(response.toolCallId());
            } else if (message instanceof AssistantMessage assistant
                    && assistant.hasToolCalls()) {
                return assistant.toolCalls().stream()
                        .filter(call -> !answered.contains(call.id()))
                        .toList();
            }
        }
        return List.of();
    }
}
