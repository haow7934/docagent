package com.doc.agentservice.task;

import com.doc.agentservice.agentloop.AgentLoop;
import com.doc.agentservice.prompt.PromptEngineeringService;
import com.doc.agentservice.memory.AgentMemoryStore;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentTaskResponse;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.model.ContinueTaskRequest;
import com.doc.agentservice.model.NewTaskRequest;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.common.security.RequestUserContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentTaskServiceTest {

    private AgentTaskService service;
    private CheckpointStore checkpointStore;
    private SessionManager sessionManager;
    private AgentLoop loop;
    private TaskEventStream events;

    @BeforeEach
    void setUp() {
        service = new AgentTaskService();
        checkpointStore = mock(CheckpointStore.class);
        sessionManager = mock(SessionManager.class);
        loop = mock(AgentLoop.class);
        events = mock(TaskEventStream.class);
        AgentToolRegistry toolRegistry = mock(AgentToolRegistry.class);
        RequestUserContext requestUserContext = mock(RequestUserContext.class);
        AgentTaskResponseAssembler responseAssembler = mock(AgentTaskResponseAssembler.class);

        when(requestUserContext.getRequiredUserId()).thenReturn(1L);
        when(sessionManager.ensureSession(any(), any(), any(), any())).thenReturn("session-1");
        when(toolRegistry.selectableToolNames()).thenReturn(List.of("web_search"));
        when(events.beginRun(anyString())).thenReturn(true);
        when(checkpointStore.create(any())).thenReturn(true);
        when(checkpointStore.save(any())).thenReturn(true);
        when(loop.run(any(), any(), any())).thenAnswer(call -> call.getArgument(0));
        when(responseAssembler.toResponse(any())).thenReturn(new AgentTaskResponse());

        ReflectionTestUtils.setField(service, "agentLoop", loop);
        // 在调用线程上跑完，测试里看得到运行的结果
        ReflectionTestUtils.setField(service, "runPool", new ThreadPoolExecutor(
                1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>()) {
            @Override
            public void execute(Runnable command) {
                command.run();
            }
        });
        ReflectionTestUtils.setField(service, "events", events);
        ReflectionTestUtils.setField(service, "checkpointStore", checkpointStore);
        ReflectionTestUtils.setField(service, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(service, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(service, "memoryStore", mock(AgentMemoryStore.class));
        ReflectionTestUtils.setField(service, "promptEngineeringService", new PromptEngineeringService());
        ReflectionTestUtils.setField(service, "requestUserContext", requestUserContext);
        ReflectionTestUtils.setField(service, "responseAssembler", responseAssembler);
        ReflectionTestUtils.setField(service, "defaultModel", "test-model");
        ReflectionTestUtils.setField(service, "maxIterations", 50);
    }

    @Test
    void differentKeysAreDifferentTasks() {
        String first = service.submit(newTask("key-1"));
        String second = service.submit(newTask("key-2"));

        assertThat(first).isNotEqualTo(second);
        assertThat(created().taskId()).isEqualTo(second);
    }

    /** 客户端重连时重发的请求：不再记提问、不再建任务、不再跑。 */
    @Test
    void aResubmittedKeyJoinsTheTaskWithoutWritingAnything() {
        String taskId = service.submit(newTask("key-1"));
        when(checkpointStore.load(taskId)).thenReturn(checkpoint(running(taskId, "key-1")));

        assertThat(service.submit(newTask("key-1"))).isEqualTo(taskId);

        verify(sessionManager).appendUser(anyString(), anyString(), anyString());
        verify(checkpointStore).create(any());
        verify(loop).run(any(), any(), any());
    }

    /** 检查点记的是已经发生的事：提问先进会话记录，再建 checkpoint。 */
    @Test
    void writesTheQuestionBeforeCheckpointingIt() {
        service.submit(newTask("key-1"));

        var order = inOrder(sessionManager, checkpointStore);
        order.verify(sessionManager).appendUser(anyString(), anyString(), anyString());
        order.verify(checkpointStore).create(any());
        assertThat(created().state().getRunKey()).isEqualTo("key-1");
    }

    @Test
    void aRunPublishesItsStartAndEndsWithItsResult() {
        String taskId = service.submit(newTask("key-1"));

        var order = inOrder(events);
        order.verify(events).beginRun(taskId);
        order.verify(events).publish(eq(taskId), eq("task_started"), any());
        order.verify(events).endRun(eq(taskId), argThat(end -> end.type().equals("task_finished")));
    }

    @Test
    void theRunIsReleasedEvenWhenItBlowsUp() {
        when(loop.run(any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        String taskId = service.submit(newTask("key-1"));

        verify(events).endRun(taskId, null);
    }

    /** 同一个键的另一次提交已经在跑：当重连，不建任务、不跑。 */
    @Test
    void aSubmissionWhoseTaskIsAlreadyRunningJoinsIt() {
        when(events.beginRun(anyString())).thenReturn(false);

        service.submit(newTask("key-1"));

        verify(checkpointStore, never()).create(any());
        verify(loop, never()).run(any(), any(), any());
    }

    @Test
    void submittingWithoutAKeyIsRejected() {
        assertThatThrownBy(() -> service.submit(new NewTaskRequest("总结", null, null, null, null, " ")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void continuingRecordsTheNewKeyAndRuns() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused("task-1", "key-1")));

        service.resume("task-1", answer("key-2"));

        ArgumentCaptor<Checkpoint> saved = ArgumentCaptor.forClass(Checkpoint.class);
        verify(checkpointStore).save(saved.capture());
        assertThat(saved.getValue().seq()).isEqualTo(1L);
        assertThat(saved.getValue().state().getRunKey()).isEqualTo("key-2");
        verify(loop).run(eq(saved.getValue()), eq(Map.of("call-1", "好")), eq(List.of()));
        verify(events).publish(eq("task-1"), eq("task_continued"), any());
    }

    /** 启动当前这次运行的就是这个键：客户端在重连，接上就行。 */
    @Test
    void theKeyThatStartedTheRunJoinsIt() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(running("task-1", "key-2")));

        assertThat(service.resume("task-1", answer("key-2"))).isEqualTo("task-1");

        verify(events, never()).beginRun(anyString());
        verify(loop, never()).run(any(), any(), any());
    }

    @Test
    void aTaskThatIsNotWaitingCannotBeContinued() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(running("task-1", "key-1")));

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
    }

    /** 两个不同的回答同时到：先占到位的跑，另一个被告知冲突。 */
    @Test
    void aTaskThatAlreadyHasARunIsAConflict() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused("task-1", "key-1")));
        when(events.beginRun("task-1")).thenReturn(false);

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(checkpointStore, never()).save(any());
        verify(loop, never()).run(any(), any(), any());
    }

    /** 读完之后任务被取消了：不跑，把占位还回去。 */
    @Test
    void aTaskThatChangedWhileResumingIsAConflictAndReleasesTheRun() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused("task-1", "key-1")));
        when(checkpointStore.save(any())).thenReturn(false);

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(events).endRun("task-1", null);
        verify(loop, never()).run(any(), any(), any());
    }

    @Test
    void continuingAMissingTaskIsNotFound() {
        assertThatThrownBy(() -> service.resume("task-9", answer("key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        assertThatThrownBy(() -> service.getTask("task-9"))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    /** 会话删了，消息也跟着删了：不重建一个空会话接着跑。 */
    @Test
    void aTaskWhoseSessionWasDeletedCannotBeContinued() {
        AgentState paused = paused("task-1", "key-1");
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused));
        doThrow(new IllegalArgumentException("Session does not exist"))
                .when(sessionManager).assertOwner(paused.getSessionId(), 1L);

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(sessionManager, never()).ensureSession(any(), any(), any(), any());
        verify(loop, never()).run(any(), any(), any());
    }

    @Test
    void someoneElsesTaskIsForbidden() {
        AgentState other = paused("task-1", "key-1");
        ReflectionTestUtils.setField(other, "userId", 2L);
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(other));

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOf(SecurityException.class);
    }

    /** 排队也满了：不跑，任务以 queue_full 结束，先存结束状态再释放占位。 */
    @Test
    void aRunThePoolTurnsAwayEndsTheTaskAsQueueFull() {
        ThreadPoolExecutor full = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        full.shutdown();
        ReflectionTestUtils.setField(service, "runPool", full);

        String taskId = service.submit(newTask("key-1"));

        verify(loop, never()).run(any(), any(), any());
        ArgumentCaptor<Checkpoint> saved = ArgumentCaptor.forClass(Checkpoint.class);
        var order = inOrder(checkpointStore, events);
        order.verify(checkpointStore).save(saved.capture());
        order.verify(events).endRun(taskId, null);
        assertThat(saved.getValue().state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(saved.getValue().state().getStoppedReason()).isEqualTo(StopReason.QUEUE_FULL.code());
    }

    /** 重启前还在跑的运行没人接着跑了，标成中断。 */
    @Test
    void startupMarksRunsThatWereStillRunningAsInterrupted() {
        when(checkpointStore.listRunning()).thenReturn(List.of(checkpoint(running("task-1", "key-1"))));
        service.markInterruptedRuns();

        ArgumentCaptor<Checkpoint> saved = ArgumentCaptor.forClass(Checkpoint.class);
        verify(checkpointStore).save(saved.capture());
        assertThat(saved.getValue().taskId()).isEqualTo("task-1");
        assertThat(saved.getValue().state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(saved.getValue().state().getStoppedReason())
                .isEqualTo(StopReason.INTERRUPTED.code());
    }

    /** 任务指着会话记录里的一段，会话删了任务也一起删。 */
    @Test
    void deletingASessionDeletesItsTasks() {
        service.deleteSession("session-1");

        verify(sessionManager).deleteSession("session-1", 1L);
        verify(checkpointStore).deleteBySession("session-1");
    }

    private Checkpoint created() {
        ArgumentCaptor<Checkpoint> created = ArgumentCaptor.forClass(Checkpoint.class);
        verify(checkpointStore, org.mockito.Mockito.atLeastOnce()).create(created.capture());
        return created.getValue();
    }

    private NewTaskRequest newTask(String key) {
        return new NewTaskRequest("总结这个文档", "session-1", null, null, null, key);
    }

    private ContinueTaskRequest answer(String key) {
        return new ContinueTaskRequest(key, Map.of("call-1", "好"), List.of());
    }

    private AgentState running(String taskId, String runKey) {
        AgentState state = AgentState.create(taskId, "session-1", 1L, new AgentState.RunConfig(
                "总结这个文档", "test-model", "system", List.of("ask_user"),
                null, "all", 50), 0L);
        state.claimRun(runKey);
        return state;
    }

    private AgentState paused(String taskId, String runKey) {
        AgentState state = running(taskId, runKey);
        state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user")));
        return state;
    }

    private Checkpoint checkpoint(AgentState state) {
        return Checkpoint.initial(state, 0L);
    }
}
