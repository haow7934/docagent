package com.doc.agentservice.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.agentloop.StateUpdater;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.session.SessionManager;
import com.doc.common.security.RequestUserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 停在等用户时取消任务：没有回应的调用要补上结果，不然同一会话的下一个任务发给模型会被拒绝。
 */
class AgentTaskServiceCancelTest {

    private AgentTaskService service;
    private CheckpointStore checkpointStore;
    private SessionManager sessionManager;

    @BeforeEach
    void setUp() {
        checkpointStore = mock(CheckpointStore.class);
        sessionManager = mock(SessionManager.class);
        RequestUserContext user = mock(RequestUserContext.class);
        when(user.getRequiredUserId()).thenReturn(7L);
        when(checkpointStore.save(any())).thenReturn(true);

        StateUpdater stateUpdater = new StateUpdater();
        ReflectionTestUtils.setField(stateUpdater, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(stateUpdater, "objectMapper", new ObjectMapper());

        service = new AgentTaskService();
        ReflectionTestUtils.setField(service, "checkpointStore", checkpointStore);
        ReflectionTestUtils.setField(service, "requestUserContext", user);
        ReflectionTestUtils.setField(service, "stateUpdater", stateUpdater);
        ReflectionTestUtils.setField(service, "events", mock(TaskEventStream.class));
    }

    @Test
    void rejectingAnApprovalAnswersTheCallsItWasWaitingOn() {
        AgentState state = state();
        state.pause(List.of(AgentState.Pending.approval("call-1", "document_delete")));
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state, 0L));

        assertThat(service.cancelApproval("task-1")).isTrue();

        verify(sessionManager).appendTool(eq("session-1"), eq("task-1"), eq("call-1"),
                eq("document_delete"), contains("用户拒绝了这个操作"));
    }

    @Test
    void cancellingARunningTaskWritesNoResults() {
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state(), 0L));

        assertThat(service.cancelTask("task-1")).isTrue();

        verify(sessionManager, never()).appendTool(anyString(), anyString(), anyString(), anyString(), anyString());
    }

    private static AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("document_delete"), "doc-1", "all", 6),
                0L);
    }
}
