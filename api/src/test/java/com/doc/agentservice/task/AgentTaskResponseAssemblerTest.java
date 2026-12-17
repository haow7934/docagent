package com.doc.agentservice.task;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentTaskResponse;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.session.SessionMessage;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.context.TokenUsage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentTaskResponseAssemblerTest {

    private AgentTaskResponseAssembler assembler;
    private SessionManager sessionManager;

    @BeforeEach
    void setUp() {
        assembler = new AgentTaskResponseAssembler();
        sessionManager = mock(SessionManager.class);
        ReflectionTestUtils.setField(assembler, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(assembler, "sessionManager", sessionManager);
    }

    @Test
    void doesNotLeakRecoveryMachineryToCallers() {
        AgentTaskResponse response = assembler.toResponse(checkpoint(running()));
        // 结束事件和 GET 都交给 Spring 的 Jackson 序列化，这里看它会写出哪些键
        Map<String, Object> payload = new ObjectMapper().convertValue(response, new TypeReference<>() { });

        assertThat(payload).doesNotContainKeys(
                "seq",
                "contextStartId", "contextEndId", "state", "systemPrompt");
    }

    @Test
    void translatesInternalStatusToTheVocabularyCallersAlreadyRead() {
        assertThat(assembler.toResponse(checkpoint(running())).getStatus())
                .isEqualTo("running");
        assertThat(assembler.toResponse(checkpoint(paused())).getStatus())
                .isEqualTo("action_required");
        assertThat(assembler.toResponse(checkpoint(finished(StopReason.COMPLETED))).getStatus())
                .isEqualTo("success");
        assertThat(assembler.toResponse(checkpoint(finished(StopReason.RUN_FAILED))).getStatus())
                .isEqualTo("error");
        assertThat(assembler.toResponse(checkpoint(finished(StopReason.CANCELLED))).getStatus())
                .isEqualTo("cancelled");
    }

    @Test
    void exposesAPendingApproval() {
        AgentState state = running();
        state.pause(List.of(AgentState.Pending.approval("call-1", "document_delete")));

        AgentTaskResponse response = assembler.toResponse(checkpoint(state));

        assertThat(response.getPending()).singleElement().satisfies(pending -> {
            assertThat(pending.kind()).isEqualTo("APPROVAL");
            assertThat(pending.toolName()).isEqualTo("document_delete");
        });
    }

    @Test
    void reportsTokensSpentAlongsideTheCallCounts() {
        AgentState state = running();
        state.chargeModelCall(new TokenUsage(120L, 0L, 30L));
        state.chargeToolCall();

        AgentTaskResponse response = assembler.toResponse(checkpoint(state));

        assertThat(response.getIterations()).isEqualTo(1);
        assertThat(response.getToolCallCount()).isEqualTo(1);
        assertThat(response.getPromptTokens()).isEqualTo(120L);
        assertThat(response.getCompletionTokens()).isEqualTo(30L);
    }

    /** 链就是执行记录，步骤从链上读回。 */
    @Test
    void rebuildsExecutedStepsFromTheToolEntriesOfThisTask() {
        when(sessionManager.getHistoryFrom(eq("session-1"), any())).thenReturn(List.of(
                user(1L, "task-1", "question"),
                toolResult(2L, "task-1", "call-a",
                        "{\"toolName\":\"document_read\",\"status\":\"success\","
                                + "\"message\":\"read\",\"durationMs\":12}"),
                // 同一会话里别的任务写的，不能算进来
                toolResult(3L, "task-2", "call-b",
                        "{\"toolName\":\"document_create\",\"status\":\"success\"}")
        ));

        AgentTaskResponse response = assembler.toResponse(checkpoint(running()));

        assertThat(response.getSteps()).singleElement().satisfies(step -> {
            assertThat(step.id()).isEqualTo("step-1");
            assertThat(step.toolName()).isEqualTo("document_read");
            assertThat(step.durationMs()).isEqualTo(12L);
        });
    }

    private Checkpoint checkpoint(AgentState state) {
        return Checkpoint.initial(state, 1_000L);
    }

    private AgentState running() {
        AgentState.RunConfig config = new AgentState.RunConfig(
                "summarize", "internal-model", "system prompt",
                List.of("document_read"), "doc-1", "all", 6);
        AgentState state = AgentState.create(
                "task-1", "session-1", 1L, config, 0L);
        return state;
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

    private SessionMessage user(Long id, String taskId, String content) {
        SessionMessage message = row(id, taskId, "user");
        message.setContent(content);
        return message;
    }

    private SessionMessage toolResult(Long id, String taskId, String toolCallId, String content) {
        SessionMessage message = row(id, taskId, "tool");
        message.setToolCallId(toolCallId);
        message.setContent(content);
        return message;
    }

    private SessionMessage row(Long id, String taskId, String role) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setSessionId("session-1");
        message.setTaskId(taskId);
        message.setRole(role);
        return message;
    }
}
