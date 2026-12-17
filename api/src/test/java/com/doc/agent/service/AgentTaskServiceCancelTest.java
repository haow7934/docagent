package com.doc.agent.service;

import com.doc.agent.core.loop.StateUpdater;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.store.CheckpointStore;
import com.doc.common.security.RequestUserContext;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

// 拒绝审批时要补齐工具回复。
class AgentTaskServiceCancelTest {

    private AgentTaskService service;
    private CheckpointStore checkpointStore;
    private SessionMessageService sessionMessageService;

    @BeforeEach
    void setUp() {
        checkpointStore = mock(CheckpointStore.class);
        sessionMessageService = spy(new SessionMessageService());
        doReturn(null).when(sessionMessageService).commit(any(), any(), any());
        RequestUserContext user = mock(RequestUserContext.class);
        when(user.getRequiredUserId()).thenReturn(7L);

        StateUpdater stateUpdater = new StateUpdater();
        ReflectionTestUtils.setField(stateUpdater, "objectMapper", new ObjectMapper());

        service = new AgentTaskService();
        ReflectionTestUtils.setField(service, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(service, "checkpointStore", checkpointStore);
        ReflectionTestUtils.setField(service, "requestUserContext", user);
        ReflectionTestUtils.setField(service, "stateUpdater", stateUpdater);
    }

    @Test
    void rejectingAnApprovalAnswersTheCallsItWasWaitingOn() {
        AgentState state = state();
        state.pause(List.of(AgentState.Pending.approval("call-1", "document_delete")));
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state, 0L));

        assertThat(service.cancelApproval("task-1")).isTrue();

        verify(sessionMessageService).commit(any(), any(), argThat(rows -> rows.size() == 1
                && "session-1".equals(rows.get(0).getSessionId())
                && "task-1".equals(rows.get(0).getTaskId())
                && "call-1".equals(rows.get(0).getToolCallId())
                && "document_delete".equals(rows.get(0).getToolName())
                && rows.get(0).getContent().contains("用户已拒绝该操作")));
    }

    @Test
    void runningTaskHasNoApprovalToReject() {
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state(), 0L));

        assertThat(service.cancelApproval("task-1")).isFalse();

        verify(sessionMessageService, org.mockito.Mockito.never()).commit(any(), any(), any());
    }

    private static AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("document_delete"), "doc-1", "all", 6),
                0L);
    }
}
