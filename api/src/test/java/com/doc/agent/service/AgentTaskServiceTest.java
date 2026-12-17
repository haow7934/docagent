package com.doc.agent.service;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.loop.AgentLoop;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.dto.ContinueTaskRequest;
import com.doc.agent.dto.NewTaskRequest;
import com.doc.agent.entity.Session;
import com.doc.agent.store.CheckpointStore;
import com.doc.agent.store.MemoryStore;
import com.doc.agent.stream.TaskEventStream;
import com.doc.common.security.RequestUserContext;
import com.doc.document.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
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
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentTaskServiceTest {

    private AgentTaskService service;
    private CheckpointStore checkpointStore;
    private SessionService sessionService;
    private final Session session = new Session();
    private final SessionMessageService sessionMessageService = mock(SessionMessageService.class);
    private DocumentService documentService;
    private TransactionStatus transactionStatus;
    private AgentLoop loop;
    private TaskEventStream events;

    @BeforeEach
    void setUp() {
        service = new AgentTaskService();
        checkpointStore = mock(CheckpointStore.class);
        sessionService = mock(SessionService.class);
        documentService = mock(DocumentService.class);
        transactionStatus = mock(TransactionStatus.class);
        TransactionTemplate transactionTemplate = mock(TransactionTemplate.class);
        when(transactionTemplate.execute(any())).thenAnswer(call ->
                call.getArgument(0, TransactionCallback.class).doInTransaction(transactionStatus));
        ReflectionTestUtils.setField(service, "transactionTemplate", transactionTemplate);
        ReflectionTestUtils.setField(service, "documentService", documentService);
        loop = mock(AgentLoop.class);
        events = spy(new TaskEventStream());
        AgentToolRegistry toolRegistry = mock(AgentToolRegistry.class);
        RequestUserContext requestUserContext = mock(RequestUserContext.class);

        when(requestUserContext.getRequiredUserId()).thenReturn(1L);
        session.setId("session-1");
        session.setLastMessageId(8L);
        when(sessionService.getSession("session-1", 1L)).thenReturn(session);
        when(sessionMessageService.appendUser(any(), any(), any())).thenReturn(5L);
        when(sessionService.getOrCreateSession(any(), any(), any(), any())).thenReturn(session);
        when(toolRegistry.selectableToolNames()).thenReturn(List.of("web_search"));
        when(checkpointStore.create(any())).thenReturn(true);
        when(checkpointStore.save(any())).thenReturn(true);
        when(loop.run(any(), any(), any())).thenAnswer(call -> call.getArgument(0));

        ReflectionTestUtils.setField(service, "agentLoop", loop);
        ReflectionTestUtils.setField(service, "sessionMessageService", sessionMessageService);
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
        ReflectionTestUtils.setField(service, "sessionService", sessionService);
        ReflectionTestUtils.setField(service, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(service, "memoryStore", mock(MemoryStore.class));
        ReflectionTestUtils.setField(service, "promptEngineeringService", new PromptEngineeringService());
        ReflectionTestUtils.setField(service, "requestUserContext", requestUserContext);
        ReflectionTestUtils.setField(service, "contextManager", mock(ContextManager.class));
        ReflectionTestUtils.setField(service, "defaultModel", "test-model");
        ReflectionTestUtils.setField(service, "maxIterations", 50);
        ReflectionTestUtils.setField(service, "maxTaskTokens", 1000L);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void refusesAnotherTaskBeforeAppendingTheQuestion(boolean waiting) {
        session.setLastTaskId("task-1");
        AgentState last = waiting ? paused("task-1", "key-1") : running("task-1", "key-1");
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(last));

        assertThatThrownBy(() -> service.submit(new NewTaskRequest("追问", "session-1", null, null, null, "key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(sessionMessageService, never()).appendUser(any(), any(), any());
        verify(checkpointStore, never()).create(any());
        verify(events).endRun(anyString(), eq(null));
        verifyNoInteractions(loop);
    }

    // 任务用请求里选的模型，token 上限取配置。
    @Test
    void aTaskRunsOnTheRequestedModelWithinTheTokenLimit() {
        service.submit(new NewTaskRequest("总结", "session-1", "expensive-model", null, null, "key-1"));

        assertThat(created().state().getConfig().model()).isEqualTo("expensive-model");
        assertThat(created().state().getConfig().maxTokens()).isEqualTo(1000L);
        assertThat(created().state().getConfig().workspace()).isEqualTo("all");
        verifyNoInteractions(documentService);
    }

    @Test
    void checksTheDocumentBeforeWritingTheSession() {
        when(documentService.getAccessibleTitle("doc-1", 1L)).thenReturn("需求说明");

        service.submit(new NewTaskRequest("总结", null, null, "doc-1", "current", "key-1"));

        var order = inOrder(documentService, sessionService);
        order.verify(documentService).getAccessibleTitle("doc-1", 1L);
        order.verify(sessionService).getOrCreateSession(null, 1L, "doc-1", "总结");
        assertThat(created().state().getConfig().context()).contains("需求说明");
    }

    @Test
    void deniedDocumentLeavesNoSessionOrRun() {
        when(documentService.getAccessibleTitle("doc-1", 1L)).thenThrow(new SecurityException());
        var request = new NewTaskRequest("总结", null, null, "doc-1", "all", "key-1");

        assertThatThrownBy(() -> service.submit(request)).isInstanceOf(SecurityException.class);
        verifyNoInteractions(sessionService, sessionMessageService, events, loop);
        verify(checkpointStore, never()).create(any());
    }

    @Test
    void currentWorkspaceNeedsADocumentBeforeWritingAnything() {
        var request = new NewTaskRequest("总结", null, null, " ", "current", "key-1");

        assertThatThrownBy(() -> service.submit(request)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(documentService, sessionService, sessionMessageService, events, loop);
    }

    @Test
    void failedCreationReleasesTheRunForRetry() {
        when(checkpointStore.create(any())).thenThrow(new IllegalStateException("write failed")).thenReturn(true);

        assertThatThrownBy(() -> service.submit(newTask("key-1"))).hasMessage("write failed");
        service.submit(newTask("key-1"));

        verify(loop).run(any(), any(), any());
    }

    @Test
    void duplicateCheckpointRollsBackTheQuestionAndJoinsTheWinner() {
        when(checkpointStore.load(anyString())).thenReturn(null, checkpoint(running("task-1", "key-1")));
        when(checkpointStore.create(any())).thenReturn(false);

        String taskId = service.submit(newTask("key-1"));

        verify(transactionStatus).setRollbackOnly();
        verify(events).endRun(taskId, null);
        verifyNoInteractions(loop);
    }

    // 首次提交已经占位、任务还没写完时，同一个键又提交了一次。
    @Test
    void aRetryWhileTheTaskIsBeingCreatedWritesNothing() {
        doReturn(false).when(events).beginRun(anyString());

        assertThatThrownBy(() -> service.submit(newTask("key-1"))).isInstanceOf(ResponseStatusException.class);

        verify(checkpointStore, never()).create(any());
        verifyNoInteractions(sessionMessageService, loop);
    }

    @Test
    void differentKeysAreDifferentTasks() {
        String first = service.submit(newTask("key-1"));
        String second = service.submit(newTask("key-2"));

        assertThat(first).isNotEqualTo(second);
        assertThat(created().taskId()).isEqualTo(second);
    }

    // 客户端重连时重发的请求：不再记提问、不再建任务、不再跑。
    @Test
    void aResubmittedKeyJoinsTheTaskWithoutWritingAnything() {
        String taskId = service.submit(newTask("key-1"));
        when(checkpointStore.load(taskId)).thenReturn(checkpoint(running(taskId, "key-1")));

        assertThat(service.submit(newTask("key-1"))).isEqualTo(taskId);

        verify(sessionMessageService).appendUser(anyString(), anyString(), anyString());
        verify(checkpointStore).create(any());
        verify(loop).run(any(), any(), any());
    }

    // 新会话的第一条提问和后续提问都先确定会话，再记消息、建任务。
    @Test
    void twoQuestionsUseOneSessionAndCreateTwoTasks() {
        String first = service.submit(new NewTaskRequest("总结", null, null, null, null, "key-1"));
        String sessionId = created().state().getSessionId();
        session.setLastTaskId(first);
        AgentState last = running(first, "key-1");
        last.finish(StopReason.COMPLETED);
        when(checkpointStore.load(first)).thenReturn(checkpoint(last));
        String second = service.submit(new NewTaskRequest("再简短些", sessionId, null, null, null, "key-2"));

        var order = inOrder(sessionService, sessionMessageService, checkpointStore);
        order.verify(sessionService).getOrCreateSession(null, 1L, null, "总结");
        order.verify(sessionMessageService).appendUser(sessionId, first, "总结");
        order.verify(checkpointStore).create(argThat(c -> c.taskId().equals(first)));
        order.verify(sessionService).getOrCreateSession(sessionId, 1L, null, "再简短些");
        order.verify(sessionMessageService).appendUser(sessionId, second, "再简短些");
        order.verify(checkpointStore).create(argThat(c -> c.taskId().equals(second)));
        assertThat(second).isNotEqualTo(first);
        assertThat(created().state().getSessionId()).isEqualTo(sessionId);
        assertThat(created().state().getRunKey()).isEqualTo("key-2");
        assertThat(created().state().getRunStartMessageId()).isEqualTo(5L);
    }

    @Test
    void aRunPublishesItsStartAndEndsWithItsResult() {
        String taskId = service.submit(newTask("key-1"));

        var order = inOrder(events);
        order.verify(events).beginRun(taskId);
        // 新会话的 id 是服务端发的，前端靠开始事件知道
        order.verify(events).publish(eq(taskId), eq("task_started"),
                argThat(data -> "session-1".equals(data.get("sessionId"))));
        order.verify(events).endRun(eq(taskId), argThat(end -> end.type().equals("task_finished")));
    }

    @Test
    void theRunIsReleasedEvenWhenItBlowsUp() {
        when(loop.run(any(), any(), any())).thenThrow(new IllegalStateException("boom"));

        String taskId = service.submit(newTask("key-1"));

        verify(events).endRun(taskId, null);
    }

    // 同一个键的另一次提交已经在跑：当重连，不建任务、不跑。
    @Test
    void aSubmissionWhoseTaskIsAlreadyRunningJoinsIt() {
        doReturn(false).when(events).beginRun(anyString());
        when(checkpointStore.load(anyString())).thenReturn(null, checkpoint(running("task-1", "key-1")));

        service.submit(newTask("key-1"));

        verifyNoInteractions(sessionService, sessionMessageService);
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
        // 续接从会话当时的最后一条消息之后开始
        assertThat(saved.getValue().state().getRunStartMessageId()).isEqualTo(8L);
        verify(loop).run(eq(saved.getValue()), eq(Map.of("call-1", "好")), eq(List.of()));
        verify(events).publish(eq("task-1"), eq("task_continued"), any());
    }

    // 启动当前这次运行的就是这个键：客户端在重连，接上就行。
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

    // 两个不同的回答同时到：先占到位的跑，另一个被告知冲突。
    @Test
    void aTaskThatAlreadyHasARunIsAConflict() {
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused("task-1", "key-1")));
        events.beginRun("task-1");

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOfSatisfying(ResponseStatusException.class, e ->
                        assertThat(e.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
        verify(checkpointStore, never()).save(any());
        verify(loop, never()).run(any(), any(), any());
    }

    // 读完之后任务被取消了：不跑，把占位还回去。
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

    // 会话删了，消息也跟着删了：不重建一个空会话接着跑。
    @Test
    void aTaskWhoseSessionWasDeletedCannotBeContinued() {
        AgentState paused = paused("task-1", "key-1");
        when(checkpointStore.load("task-1")).thenReturn(checkpoint(paused));
        doThrow(new IllegalArgumentException("会话不存在"))
                .when(sessionService).getSession(paused.getSessionId(), 1L);

        assertThatThrownBy(() -> service.resume("task-1", answer("key-2")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(sessionService, never()).getOrCreateSession(any(), any(), any(), any());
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

    // 排队也满了：不跑，任务以 queue_full 结束，先存结束状态再释放占位。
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

    // 重启前还在跑的运行没人接着跑了，标成中断。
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
        state.claimRun(runKey, 0L);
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
