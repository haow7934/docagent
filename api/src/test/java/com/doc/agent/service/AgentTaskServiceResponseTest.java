package com.doc.agent.service;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.llm.TokenUsage;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.store.CheckpointStore;
import com.doc.agent.vo.AgentTaskResponse;
import com.doc.common.security.RequestUserContext;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

// checkpoint 转成给前端的任务。
class AgentTaskServiceResponseTest {

    private AgentTaskService service;
    private CheckpointStore checkpointStore;
    private SessionMessageService sessionMessageService;

    @BeforeEach
    void setUp() {
        service = new AgentTaskService();
        checkpointStore = mock(CheckpointStore.class);
        sessionMessageService = mock(SessionMessageService.class);
        RequestUserContext user = mock(RequestUserContext.class);
        when(user.getRequiredUserId()).thenReturn(1L);
        ContextManager contextManager = new ContextManager();
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", 400_000L);
        ReflectionTestUtils.setField(service, "checkpointStore", checkpointStore);
        ReflectionTestUtils.setField(service, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(service, "requestUserContext", user);
        ReflectionTestUtils.setField(service, "contextManager", contextManager);
        ReflectionTestUtils.setField(service, "objectMapper", new ObjectMapper());
    }

    @Test
    void doesNotLeakRecoveryMachineryToCallers() {
        // 结束事件和 GET 都交给 Spring 的 Jackson 序列化，这里看它会写出哪些键
        Map<String, Object> payload = new ObjectMapper().convertValue(
                response(running()), new TypeReference<>() { });

        assertThat(payload).doesNotContainKeys(
                "steps", "seq",
                "contextStartId", "contextEndId", "state", "systemPrompt");
    }

    @Test
    void translatesInternalStatusToTheVocabularyCallersAlreadyRead() {
        assertThat(response(running()).getStatus()).isEqualTo("running");
        assertThat(response(paused()).getStatus()).isEqualTo("action_required");
        assertThat(response(finished(StopReason.COMPLETED)).getStatus()).isEqualTo("success");
        assertThat(response(finished(StopReason.RUN_FAILED)).getStatus()).isEqualTo("error");
        assertThat(response(finished(StopReason.APPROVAL_CANCELLED)).getStatus()).isEqualTo("cancelled");
    }

    @Test
    void exposesAPendingApproval() {
        AgentState state = running();
        state.pause(List.of(AgentState.Pending.approval("call-1", "document_delete")));

        assertThat(response(state).getPending()).singleElement().satisfies(pending -> {
            assertThat(pending.kind()).isEqualTo("APPROVAL");
            assertThat(pending.toolName()).isEqualTo("document_delete");
        });
    }

    @Test
    void reportsTokensSpentAlongsideTheIterations() {
        AgentState state = running();
        state.chargeModelCall(new TokenUsage(120L, 0L, 30L));

        AgentTaskResponse response = response(state);

        assertThat(response.getIterations()).isEqualTo(1);
        assertThat(response.getPromptTokens()).isEqualTo(120L);
        assertThat(response.getCompletionTokens()).isEqualTo(30L);
    }

    // 上下文看最近一次调用，不是累计。
    @Test
    void reportsContextSize() {
        AgentState state = running();
        state.chargeModelCall(new TokenUsage(5_000L, 0L, 200L));
        state.chargeModelCall(new TokenUsage(5_600L, 5_100L, 80L));

        AgentTaskResponse response = response(state);

        assertThat(response.getContextTokens()).isEqualTo(5_680L);
        assertThat(response.getContextWindow()).isEqualTo(400_000L);
    }

    @Test
    void skipsMessageQueriesUntilUserInputIsNeeded() {
        response(running());
        response(finished(StopReason.COMPLETED));
        verifyNoInteractions(sessionMessageService);
    }

    @Test
    void readsPendingQuestionFromLastToolCalls() {
        when(sessionMessageService.lastToolCalls("session-1", "task-1")).thenReturn(List.of(
                new AssistantMessage.ToolCall("call-1", "ask_user", "{\"question\":\"选哪个？\"}")));

        assertThat(response(paused()).getPending()).singleElement().satisfies(item -> {
            assertThat(item.question()).isEqualTo("选哪个？");
            assertThat(item.params()).containsEntry("question", "选哪个？");
        });
    }

    private AgentTaskResponse response(AgentState state) {
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state, 1_000L));
        return service.getTask("task-1");
    }

    private AgentState running() {
        return AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "summarize", "internal-model", "system prompt",
                List.of("document_read"), "doc-1", "all", 6), 0L);
    }

    private AgentState paused() {
        AgentState state = running();
        state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user")));
        return state;
    }

    private AgentState finished(StopReason reason) {
        AgentState state = running();
        state.finish(reason);
        return state;
    }
}
