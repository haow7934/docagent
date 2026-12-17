package com.doc.agent.core.context;

import com.doc.agent.core.llm.LlmClient;
import com.doc.agent.core.llm.ModelToolDefinition;
import com.doc.agent.core.llm.TokenUsage;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.AssistantMessage.ToolCall;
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
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutoCompactorTest {

    private static final List<ModelToolDefinition> TOOLS =
            List.of(new ModelToolDefinition("document_read", "读文档", Map.of()));

    private AutoCompactor compactor;
    private SessionMessageService sessionMessageService;
    private LlmClient modelClient;
    private List<SessionMessage> rows;

    @BeforeEach
    void setUp() {
        compactor = new AutoCompactor();
        sessionMessageService = mock(SessionMessageService.class);
        modelClient = mock(LlmClient.class);
        AgentToolRegistry toolRegistry = mock(AgentToolRegistry.class);
        PromptEngineeringService prompts = mock(PromptEngineeringService.class);

        ReflectionTestUtils.setField(compactor, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(compactor, "modelClient", modelClient);
        ReflectionTestUtils.setField(compactor, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(compactor, "promptEngineeringService", prompts);
        when(toolRegistry.modelTools(List.of("document_read"))).thenReturn(TOOLS);
        when(prompts.compactionInstruction()).thenReturn("压缩指令");
        when(modelClient.complete(anyString(), any(), any())).thenReturn(
                new LlmClient.ModelResponse(new AssistantMessage("助手做了些事。"), TokenUsage.zero(), LlmClient.End.COMPLETE));
    }

    // 正在跑的任务整段保留：它是进行中的推理，折掉一半就接不上了；工具调用也会丢掉结果，API 不收这样的链。
    @Test
    void foldsEverythingBeforeTheRunningTaskAndNothingOfIt() {
        history(
                user(1, "task-1", "总结这个文档"),
                assistant(2, "task-1", "总结如下"),
                user(3, "task-2", "再润色一下"),
                assistant(4, "task-2", "好的")
        );

        compact("task-2");

        assertThat(saved().getCoveredTo()).isEqualTo(2L);
    }

    /**
     * 模型写的那部分，发的是上一轮发过的链截到当前任务之前，接上压缩指令，工具照带：前缀和
     * 上一轮一样，缓存命中；模型也看得到自己当时的工具调用。
     */
    @Test
    void writesTheSummaryOnThePrefixTheLastCallWasSent() {
        ToolCall read = new ToolCall("call-a", "document_read", "{\"documentId\":\"doc-7\"}");
        history(
                user(1, "task-1", "读一下"),
                assistant(2, "task-1", "", read),
                toolResult(3, "task-1", "call-a", "document_read", "{\"data\":\"正文\"}"),
                assistant(4, "task-1", "看完了"),
                user(5, "task-2", "继续"),
                assistant(6, "task-2", "", new ToolCall("call-b", "document_read", "{}"))
        );

        compact("task-2");

        verify(modelClient).complete("test-model", List.of(
                new SystemMessage("system prompt"),
                new UserMessage("读一下"),
                new AssistantMessage("", "", List.of(read)),
                new ToolMessage("call-a", "{\"data\":\"正文\"}"),
                new AssistantMessage("看完了"),
                new UserMessage("压缩指令")), TOOLS);
        assertThat(saved().getSummaryText()).endsWith("【处理过程】\n助手做了些事。");
    }

    // 用户的原话照抄，不让模型概括：那是用户到底要什么的唯一记录，交给模型压缩，约束往往比它自己的推理先被改写掉。
    @Test
    void copiesTheUsersOwnWordsRatherThanSummarisingThem() {
        history(
                user(1, "task-1", "改成正式文风，别动第一段"),
                assistant(2, "task-1", "改好了"),
                user(3, "task-2", "现在呢")
        );

        compact("task-2");

        assertThat(saved().getSummaryText()).contains("改成正式文风，别动第一段");
    }

    // 涉及的文档从工具调用里读出来，不靠推断。
    @Test
    void namesTheDocumentsTheFoldedTurnsTouched() {
        history(
                user(1, "task-1", "读一下"),
                assistant(2, "task-1", "", new ToolCall("call-a",
                        "document_read", "{\"documentId\":\"doc-7\"}")),
                toolResult(3, "task-1", "call-a", "document_read", "{}"),
                assistant(4, "task-1", "看完了"),
                user(5, "task-2", "继续")
        );

        compact("task-2");

        assertThat(saved().getSummaryText()).contains("doc-7");
    }

    // 最要紧的部分不靠模型，模型不可用时只少些细节，大压缩照样完成；否则这次运行没法再缩小，只能失败。
    @Test
    void stillFoldsWhenTheModelCannotBeReached() {
        when(modelClient.complete(anyString(), any(), any()))
                .thenThrow(new IllegalStateException("model unavailable"));
        history(
                user(1, "task-1", "第一个问题"),
                assistant(2, "task-1", "第一个回答"),
                user(3, "task-2", "第二个问题")
        );

        compact("task-2");
        assertThat(saved().getSummaryText()).contains("第一个问题");
    }

    // 没东西可折，说明这次运行已经缩不了了。如实返回，运行才能带着原因停下，而不是发一个明知会被拒的请求。
    @Test
    void reportsThatNothingIsLeftToFold() {
        history(user(1, "task-1", "唯一的问题"));

        assertThat(compact("task-1")).isFalse();
        verify(sessionMessageService, never()).saveSummary(any());
    }

    // 第二次大压缩把第一次的摘要带上，不丢。
    @Test
    void keepsWhatAnEarlierFoldAlreadyCovered() {
        fold("更早的摘要：用户问过 A", 1L);
        history(
                user(1, "task-1", "问题 A"),
                user(2, "task-2", "问题 B"),
                assistant(3, "task-2", "回答 B"),
                user(4, "task-3", "问题 C")
        );

        compact("task-3");

        SessionSummary saved = saved();
        assertThat(saved.getCoveredTo()).isEqualTo(3L);
        assertThat(saved.getSummaryText()).contains("更早的摘要：用户问过 A").contains("问题 B");
    }

    // 跑一次大压缩。链按这些记录原样拼，和小压缩之前组装的一样；任务的目标就是它的第一条用户消息。
    private boolean compact(String taskId) {
        List<ChatMessage> chain = new ArrayList<>(List.of(new SystemMessage("system prompt")));
        String goal = null;
        for (SessionMessage row : rows) {
            if (goal == null && taskId.equals(row.getTaskId())) {
                goal = row.getContent();
            }
            chain.add(switch (row.getRole()) {
                case "user" -> new UserMessage(row.getContent());
                case "assistant" -> new AssistantMessage(row.getContent(), "", row.getToolCalls());
                default -> new ToolMessage(row.getToolCallId(), row.getContent());
            });
        }
        AgentState state = AgentState.create(taskId, "session-1", 1L,
                new AgentState.RunConfig(goal, "test-model", "system prompt",
                        List.of("document_read"), null, "all", 6),
                0L);
        SessionSummary summary = sessionMessageService.getSummary("session-1");
        List<SessionMessage> history = new ArrayList<>(sessionMessageService.getHistoryAfter("session-1", summary));
        return compactor.compact(state, history, summary == null ? new SessionSummary() : summary, chain);
    }

    private void fold(String text, long coveredTo) {
        SessionSummary summary = new SessionSummary();
        summary.setSessionId("session-1");
        summary.setSummaryText(text);
        summary.setCoveredTo(coveredTo);
        when(sessionMessageService.getSummary("session-1")).thenReturn(summary);
    }

    private SessionSummary saved() {
        ArgumentCaptor<SessionSummary> captor = ArgumentCaptor.forClass(SessionSummary.class);
        verify(sessionMessageService).saveSummary(captor.capture());
        return captor.getValue();
    }

    // 和真实查询一样只给摘要覆盖位置之后的。
    private void history(SessionMessage... rows) {
        this.rows = List.of(rows);
        when(sessionMessageService.getHistoryAfter(eq("session-1"), any())).thenAnswer(call -> {
            SessionSummary summary = call.getArgument(1);
            if (summary == null) {
                return this.rows;
            }
            return this.rows.stream().filter(row -> row.getId() > summary.getCoveredTo()).toList();
        });
    }

    private SessionMessage user(long id, String taskId, String content) {
        SessionMessage message = row(id, taskId, "user");
        message.setContent(content);
        return message;
    }

    private SessionMessage assistant(long id, String taskId, String content, ToolCall... calls) {
        SessionMessage message = row(id, taskId, "assistant");
        message.setContent(content);
        message.setToolCalls(calls.length == 0 ? null : List.of(calls));
        return message;
    }

    private SessionMessage toolResult(long id, String taskId, String toolCallId,
                                      String toolName, String content) {
        SessionMessage message = row(id, taskId, "tool");
        message.setToolCallId(toolCallId);
        message.setToolName(toolName);
        message.setContent(content);
        return message;
    }

    private SessionMessage row(long id, String taskId, String role) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setSessionId("session-1");
        message.setTaskId(taskId);
        message.setRole(role);
        return message;
    }
}
