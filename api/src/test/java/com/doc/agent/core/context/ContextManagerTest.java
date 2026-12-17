package com.doc.agent.core.context;

import com.doc.agent.core.exception.StopException;
import com.doc.agent.core.message.AssistantMessage.ToolCall;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.SystemMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.message.UserMessage;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.entity.SessionSummary;
import com.doc.agent.service.SessionMessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class ContextManagerTest {

    private static final LocalDateTime T0 = LocalDateTime.of(2026, 1, 1, 9, 0);

    private final List<SessionMessage> history = new ArrayList<>();
    private final SessionSummary summary = new SessionSummary();
    private ContextManager contextManager;
    private SessionMessageService sessionMessageService;
    private MicroCompactor microCompactor;
    private AutoCompactor autoCompactor;

    @BeforeEach
    void setUp() {
        contextManager = new ContextManager();
        sessionMessageService = spy(new SessionMessageService());
        microCompactor = mock(MicroCompactor.class);
        autoCompactor = mock(AutoCompactor.class);

        ReflectionTestUtils.setField(contextManager, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(contextManager, "microCompactor", microCompactor);
        ReflectionTestUtils.setField(contextManager, "autoCompactor", autoCompactor);
        ReflectionTestUtils.setField(contextManager, "toolRegistry", mock(AgentToolRegistry.class));
        ReflectionTestUtils.setField(contextManager, "promptEngineeringService", new PromptEngineeringService());
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", 1_000_000L);
        ReflectionTestUtils.setField(contextManager, "charsPerToken", 1.0);
        ReflectionTestUtils.setField(contextManager, "compactAtRatio", 0.9);
        ReflectionTestUtils.setField(contextManager, "compactTargetRatio", 0.8);
        ReflectionTestUtils.setField(contextManager, "offloadAfterMs", Duration.ofDays(1).toMillis());
    }

    // ---- 拼消息数组：表里存的就是发给模型的，读出来直接用 ----

    // 之前运行的工具调用和结果留在链上：整段丢掉的话，新任务什么都看不到，上次读过的内容要用就得重读。
    @Test
    void keepsEarlierRunsToolTrafficRatherThanReducingThemToQuestionAndAnswer() {
        history(
                user(1, "task-1", "总结这个文档"),
                assistant(2, "task-1", "", call("call-a", "document_read")),
                toolResult(3, "task-1", "call-a", "{\"ok\":1}"),
                assistant(4, "task-1", "总结如下"),
                user(5, "task-2", "再润色一下"),
                assistant(6, "task-2", "", call("call-b", "text_analyze")),
                toolResult(7, "task-2", "call-b", "{\"ok\":2}")
        );

        List<ChatMessage> messages = build(state("task-2"));

        assertThat(messages).hasSize(8);
        assertThat(messages.get(0)).isInstanceOf(SystemMessage.class);
        assertThat(messages.get(1).content()).isEqualTo("总结这个文档");
        assertThat(((AssistantMessage) messages.get(2)).toolCalls())
                .extracting(AssistantMessage.ToolCall::id).containsExactly("call-a");
        assertThat(messages.get(3)).isInstanceOf(ToolMessage.class);
        assertThat(messages.get(4).content()).isEqualTo("总结如下");
        assertThat(messages.get(5).content()).isEqualTo("再润色一下");
        assertThat(((AssistantMessage) messages.get(6)).toolCalls())
                .extracting(AssistantMessage.ToolCall::id).containsExactly("call-b");
        assertThat(messages.get(7)).isInstanceOf(ToolMessage.class);
    }

    // 小压缩过的结果发的是压缩后的内容，存档的原文不发。
    @Test
    void sendsACompactedResultAsCompacted() {
        SessionMessage result = toolResult(3, "task-1", "call-a", "{\"data\":{\"archived\":\"call-a\"}}");
        result.setArchivedContent("{\"data\":{\"markdown\":\"原文\"}}");
        history(user(1, "task-1", "问题"), assistant(2, "task-1", "", call("call-a", "document_read")), result);

        assertThat(build(state("task-1")))
                .filteredOn(ToolMessage.class::isInstance)
                .singleElement()
                .satisfies(message -> assertThat(message.content()).isEqualTo("{\"data\":{\"archived\":\"call-a\"}}"));
    }

    // 摘要代替它覆盖的消息，而不是和它们并存：查询从摘要覆盖到的位置之后开始，覆盖的部分不再读出。
    @Test
    void putsTheFoldInPlaceOfTheTurnsItCovers() {
        fold("以下是更早对话的摘要。用户问过 A。", 4L);
        history(
                user(1, "task-1", "问题 A"),
                assistant(4, "task-1", "回答 A"),
                user(5, "task-2", "问题 B")
        );

        List<ChatMessage> messages = build(state("task-2"));

        assertThat(messages).extracting(ChatMessage::content)
                .anyMatch(content -> content.contains("用户问过 A"));
        assertThat(messages).extracting(ChatMessage::content)
                .noneMatch(content -> content.equals("问题 A"))
                .noneMatch(content -> content.equals("回答 A"));
    }

    @Test
    void systemPromptComesFromTheRunAndAppearsOnceHoweverManyTasksTheSessionHas() {
        history(
                user(1, "task-1", "第一个问题"),
                assistant(2, "task-1", "第一个回答"),
                user(3, "task-2", "第二个问题")
        );

        List<ChatMessage> messages = build(state("task-2"));

        assertThat(messages).filteredOn(SystemMessage.class::isInstance)
                .singleElement()
                .satisfies(message ->
                        assertThat(message.content()).isEqualTo("frozen system prompt"));
    }

    // 工作区和记忆来自这次运行的配置，排在系统提示词后面、历史前面。
    @Test
    void sendsTheRunsContextRightAfterTheSystemPrompt() {
        history(user(1, "task-1", "问题"));
        AgentState state = AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "当前问题", "test-model", "frozen system prompt", "frozen context",
                List.of("document_read"), null, "all", 6, null), 0L);

        assertThat(build(state)).extracting(ChatMessage::content)
                .containsExactly("frozen system prompt", "frozen context", "问题");
    }

    // 工作区和记忆不拼进用户消息，用户消息原样发出，前后任务都一样。
    @Test
    void sendsUserMessagesAsStored() {
        history(
                user(1, "task-1", "旧问题"),
                assistant(2, "task-1", "旧回答"),
                user(3, "task-2", "新问题")
        );

        List<ChatMessage> messages = build(state("task-2"));

        assertThat(messages.get(1).content()).isEqualTo("旧问题");
        assertThat(messages.get(3).content()).isEqualTo("新问题");
    }

    @Test
    void storedReasoningGoesBackWithItsAssistantMessage() {
        SessionMessage asked = assistant(2, "task-1", "", call("call-a", "document_read"));
        asked.setReasoning("先读一下文档");
        history(
                user(1, "task-1", "问题"),
                asked,
                toolResult(3, "task-1", "call-a", "{}")
        );

        List<ChatMessage> messages = build(state("task-1"));

        assertThat(messages).filteredOn(AssistantMessage.class::isInstance)
                .singleElement()
                .satisfies(message -> assertThat(((AssistantMessage) message).reasoning())
                        .isEqualTo("先读一下文档"));
    }

    // 工具结果对应的调用不在链上（同一会话里另一个任务还在写时，调用那条已经折进了摘要）就丢掉：协议不收没有调用的结果。
    @Test
    void dropsAnOrphanToolResponseRatherThanBuildingAnInvalidChain() {
        history(
                user(1, "task-1", "问题"),
                toolResult(2, "task-1", "call-ghost", "{}")
        );

        List<ChatMessage> messages = build(state("task-1"));

        assertThat(messages).noneMatch(ToolMessage.class::isInstance);
    }

    @Test
    void pendingCallsAreTheLastTurnsCallsThatNoResponseAnswered() {
        List<ChatMessage> messages = new ArrayList<>(List.of(
                new UserMessage("问题"),
                new AssistantMessage("", "", List.of(
                        new AssistantMessage.ToolCall("call-a", "t1", "{}"),
                        new AssistantMessage.ToolCall("call-b", "t2", "{}"),
                        new AssistantMessage.ToolCall("call-c", "t3", "{}"))),
                new ToolMessage("call-a", "{}")
        ));

        assertThat(contextManager.pendingToolCalls(messages))
                .extracting(AssistantMessage.ToolCall::id)
                .containsExactly("call-b", "call-c");
    }

    @Test
    void aFullyAnsweredTurnLeavesNothingPending() {
        List<ChatMessage> messages = new ArrayList<>(List.of(
                new AssistantMessage("", "", List.of(
                        new AssistantMessage.ToolCall("call-a", "t1", "{}"))),
                new ToolMessage("call-a", "{}")
        ));

        assertThat(contextManager.pendingToolCalls(messages)).isEmpty();
    }

    // ---- 什么时候压缩 ----

    // 用户离开超过一天再回来：前缀缓存早就冷了，新任务开始时先做一次小压缩。
    @Test
    void compactsOnceWhenTheUserComesBackAfterABreak() {
        SessionMessage previous = assistant(1, "task-1", "上次的回答");
        previous.setCreateTime(LocalDateTime.now().minusDays(2));
        history(previous, user(2, "task-2", "回来了"));

        contextManager.prepare(state("task-2"), history, summary);

        verify(sessionMessageService, never()).lastMessageTimeBefore(any(), any());
        verify(microCompactor).compact(any());
        verify(autoCompactor, never()).compact(any(), any(), any(), any());
    }

    // 连着干活、链也没满：不动消息，前缀缓存才稳定。
    @Test
    void leavesTheChainAloneOtherwise() {
        SessionMessage previous = assistant(2, "task-1", "刚才的回答");
        previous.setCreateTime(LocalDateTime.now().minusMinutes(10));
        history(user(1, "task-1", "问题"), previous, user(3, "task-2", "接着改"));

        contextManager.prepare(state("task-2"), history, summary);

        verify(sessionMessageService, never()).lastMessageTimeBefore(any(), any());
        verify(microCompactor, never()).compact(any());
        verify(autoCompactor, never()).compact(any(), any(), any(), any());
    }

    @Test
    void looksUpPreviousTimeWhenSummaryCoversTheLastTask() {
        fold("上次的对话", 2L);
        history(user(3, "task-2", "回来了"));
        doReturn(LocalDateTime.now().minusDays(2)).when(sessionMessageService)
                .lastMessageTimeBefore("session-1", "task-2");

        contextManager.prepare(state("task-2"), history, summary);

        verify(sessionMessageService).lastMessageTimeBefore("session-1", "task-2");
        verify(microCompactor).compact(any());
    }

    // 到了窗口的 90% 先小压缩；压到 80% 以下就够了，不再大压缩。
    @Test
    void compactsSmallFirstAndStopsThereWhenThatLeavesRoom() {
        // 系统提示词 20 字，加上用户消息 80 字：100 token，窗口 110 的 90% 是 99
        history(user(1, "task-1", "长".repeat(80)));
        window(110);
        doAnswer(invocation -> {
            invocation.<List<SessionMessage>>getArgument(0).get(0).setContent("短");
            return null;
        }).when(microCompactor).compact(any());

        contextManager.prepare(state("task-1"), history, summary);

        verify(microCompactor).compact(any());
        verify(autoCompactor, never()).compact(any(), any(), any(), any());
    }

    /**
     * 小压缩之后还超过 80%，接着大压缩：小压缩要留出余量，不然下一轮又会超、每轮改写消息。
     * 大压缩没有可折的、但还放得下，就照常往下跑。
     */
    @Test
    void foldsWhenSmallCompactionLeavesTooLittleRoomAndCarriesOnIfItStillFits() {
        history(user(1, "task-1", "长".repeat(80)));
        window(110);

        contextManager.prepare(state("task-1"), history, summary);

        var order = inOrder(microCompactor, autoCompactor);
        order.verify(microCompactor).compact(any());
        order.verify(autoCompactor).compact(any(), any(), any(), any());
    }

    // 大压缩拿到的是小压缩改写之前那条链：它的前缀上一轮刚发过，写摘要那次请求才命中缓存。
    @Test
    void handsTheFoldTheChainAsItWasBeforeSmallCompaction() {
        history(user(1, "task-1", "长".repeat(80)));
        window(110);
        // 小压缩改写之后 90 token，还超过 80% 的 88
        doAnswer(invocation -> {
            invocation.<List<SessionMessage>>getArgument(0).get(0).setContent("长".repeat(70));
            return null;
        }).when(microCompactor).compact(any());

        contextManager.prepare(state("task-1"), history, summary);

        verify(autoCompactor).compact(any(), any(), any(), eq(List.of(
                new SystemMessage("frozen system prompt"),
                new UserMessage("长".repeat(80)))));
    }

    // 两种压缩都做了还放不下，这次运行只能结束。
    @Test
    void endsTheRunWhenTheChainStillDoesNotFit() {
        history(user(1, "task-1", "长".repeat(200)));
        window(110);

        assertThatThrownBy(() -> contextManager.prepare(state("task-1"), history, summary))
                .isInstanceOf(StopException.class);
    }

    private void window(long tokens) {
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", tokens);
    }

    private void fold(String text, long coveredTo) {
        summary.setSessionId("session-1");
        summary.setSummaryText(text);
        summary.setCoveredTo(coveredTo);
    }

    // 和真实查询一样只给摘要覆盖位置之后的。
    private void history(SessionMessage... rows) {
        history.clear();
        for (SessionMessage row : rows) {
            if (summary.getCoveredTo() == null || row.getId() > summary.getCoveredTo()) {
                history.add(row);
            }
        }
    }

    private SessionMessage user(long id, String taskId, String content) {
        SessionMessage message = row(id, taskId, "user");
        message.setContent(content);
        return message;
    }

    private SessionMessage assistant(long id, String taskId, String content,
                                     ToolCall... calls) {
        SessionMessage message = row(id, taskId, "assistant");
        message.setContent(content);
        message.setToolCalls(calls.length == 0 ? null : List.of(calls));
        return message;
    }

    private SessionMessage toolResult(long id, String taskId, String toolCallId, String content) {
        SessionMessage message = row(id, taskId, "tool");
        message.setToolCallId(toolCallId);
        message.setContent(content);
        return message;
    }

    private SessionMessage row(long id, String taskId, String role) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setSessionId("session-1");
        message.setTaskId(taskId);
        message.setRole(role);
        message.setCreateTime(T0.plusSeconds(id));
        return message;
    }

    private ToolCall call(String id, String name) {
        return new ToolCall(id, name, "{}");
    }

    private List<ChatMessage> build(AgentState state) {
        return contextManager.buildMessages(state, history, summary);
    }

    private AgentState state(String taskId) {
        AgentState.RunConfig config = new AgentState.RunConfig(
                "当前问题", "test-model", "frozen system prompt",
                List.of("document_read"), null, "all", 6);
        return AgentState.create(taskId, "session-1", 1L, config, 0L);
    }
}
