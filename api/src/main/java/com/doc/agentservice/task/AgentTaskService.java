package com.doc.agentservice.task;

import com.doc.agentservice.agentloop.AgentLoop;
import com.doc.agentservice.agentloop.StateUpdater;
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
import com.doc.common.security.SecurityContexts;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Agent 任务的生命周期：建任务、续接、取消、查询、删除，以及按任务鉴权。
 * 一次运行的执行交给 {@link AgentLoop}，这里只管开跑前的检查和准备、开跑和跑完的收尾。
 *
 * <p>发消息（新任务、回答提问、批准）先同步做完会失败的检查，再把运行交给
 * {@code agentRunPool} 线程池，调用方随即接上这个任务的进度流。运行不依赖这条连接：连接断了，
 * 运行照样跑完。同一个幂等键再提交，就是客户端在重连，接上原来的运行，不再开新的。
 * 线程池的排队满了，任务直接以 {@code queue_full} 结束。</p>
 *
 * <p>新任务和续接只是从哪儿开始跑不同。开跑前都要在运行表里占位
 * （{@link TaskEventStream#beginRun}），同一个任务同一时间只有一次运行：两次运行往同一份
 * 会话记录里交错追加，重建出来的消息链会有重复的轮次。占不到位不等，告诉调用方已经有运行了。</p>
 */
@Service
public class AgentTaskService {

    private static final Logger log = LoggerFactory.getLogger(AgentTaskService.class);

    /** 告诉模型「今天」用的时区。用户在国内，与数据库连接的 serverTimezone 一致。 */
    private static final ZoneId USER_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private AgentLoop agentLoop;
    @Autowired
    private StateUpdater stateUpdater;
    @Autowired
    private ThreadPoolExecutor runPool;
    @Autowired
    private TaskEventStream events;
    @Autowired
    private CheckpointStore checkpointStore;
    @Autowired
    private AgentTaskResponseAssembler responseAssembler;
    @Autowired
    private SessionManager sessionManager;
    @Autowired
    private RequestUserContext requestUserContext;

    // 新任务的运行配置用到的
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private PromptEngineeringService promptEngineeringService;
    @Autowired
    private AgentMemoryStore memoryStore;
    @Autowired
    private DocumentService documentService;

    @Value("${ai.agent.default-model}")
    private String defaultModel;

    @Value("${ai.agent.max-iterations}")
    private int maxIterations;

    /**
     * 新任务：检查通过就开跑，返回 taskId。
     *
     * @throws IllegalArgumentException 参数不对
     */
    public String submit(NewTaskRequest request) {
        Long userId = requestUserContext.getRequiredUserId();
        String key = requireKey(request.idempotencyKey());
        if (request.task() == null || request.task().isBlank()) {
            throw new IllegalArgumentException("task must not be blank");
        }
        // 任务 id 由幂等键推出来，重发的提交落在同一个任务上。不直接用键：任务 id 由服务端发放
        String taskId = UUID.nameUUIDFromBytes(
                ("agent-task:" + key).getBytes(StandardCharsets.UTF_8)).toString();
        // 同一次提交又来了：客户端在重连。在写任何东西之前认出来，不然提问会再记一遍
        Checkpoint existing = checkpointStore.load(taskId);
        if (existing != null) {
            assertOwner(existing, userId);
            return taskId;
        }

        String documentId = blankTo(request.documentId(), null);
        String workspace = blankTo(request.workspace(), "all");
        String sessionId = sessionManager.ensureSession(
                request.sessionId(), userId, documentId, request.task());

        // 工作区说明：今天的日期和范围，挂着文档时再带上它的标题
        DocumentVO document = documentId == null ? null : documentService.getById(documentId, userId);
        String workspaceBrief = promptEngineeringService.workspaceBrief(
                LocalDate.now(USER_ZONE), workspace, documentId,
                document == null ? null : document.getTitle());

        // 工作区和记忆读一次，和系统提示词一起固定在配置里：续接时用的还是当初那份
        PromptEngineeringService.AgentPrompt prompt = promptEngineeringService.agentPrompt(workspaceBrief,
                promptEngineeringService.memoryBrief(memoryStore.forRun(userId, documentId)));
        AgentState.RunConfig config = new AgentState.RunConfig(
                request.task(),
                blankTo(request.model(), defaultModel),
                prompt.system(),
                prompt.context(),
                toolRegistry.selectableToolNames(),
                documentId,
                workspace,
                maxIterations);

        // 提问先写进会话记录，再建 checkpoint：checkpoint 记的是建在已有消息上的运行
        sessionManager.appendUser(sessionId, taskId, request.task());

        long now = System.currentTimeMillis();
        AgentState state = AgentState.create(taskId, sessionId, userId, config, now);
        state.claimRun(key);
        Checkpoint checkpoint = Checkpoint.initial(state, now);
        // 同一个键的两次提交同时到达，另一次已经开跑或者已经建好了任务：接上它的运行就行
        if (!events.beginRun(taskId)) {
            return taskId;
        }
        if (!checkpointStore.create(checkpoint)) {
            events.endRun(taskId, null);
            return taskId;
        }
        execute(checkpoint, () -> run(checkpoint, userId, Map.of(), List.of(),
                "task_started", Map.of("taskId", taskId, "task", request.task())));
        return taskId;
    }

    /**
     * 回答提问或批准操作，让停下的任务接着跑，返回 taskId。
     *
     * @throws IllegalArgumentException 参数不对，或者任务所在的会话已经被删掉
     * @throws SecurityException        不是任务所属的用户
     * @throws ResponseStatusException  任务不存在（404）、不在等用户或已被别的续接拿走（409）
     */
    public String resume(String taskId, ContinueTaskRequest request) {
        Long userId = requestUserContext.getRequiredUserId();
        String key = requireKey(request.idempotencyKey());
        Checkpoint current = requireTask(taskId, userId);
        // 启动当前这次运行的就是这个键：客户端在重连
        if (key.equals(current.state().getRunKey())) {
            return taskId;
        }
        if (current.state().getStatus() != AgentState.TaskStatus.WAITING_USER) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Task is not waiting for approval or user input: " + taskId);
        }
        // 会话删了消息也跟着删了，续接只能在空的历史上跑，所以不重建，直接拒绝
        sessionManager.assertOwner(current.state().getSessionId(), userId);
        if (!events.beginRun(taskId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Task is already being resumed: " + taskId);
        }
        AgentState claimed = current.state().copy();
        claimed.claimRun(key);
        Checkpoint start = current.next(claimed, System.currentTimeMillis());
        // 读完之后任务变了：被取消了，或者另一次续接已经跑完一轮
        if (!checkpointStore.save(start)) {
            events.endRun(taskId, null);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Task changed while it was being resumed: " + taskId);
        }
        execute(start, () -> run(start, userId, request.userInputs(),
                request.approvedToolCallIds(), "task_continued", Map.of("taskId", taskId)));
        return taskId;
    }

    /**
     * 接上一个任务的进度流：任务在运行，就从游标之后补发再推实时事件；
     * 不在运行，就发它的结束事件后关闭。
     *
     * @param cursor 客户端最后收到的事件 id，可以为空
     */
    public void attach(String taskId, String cursor, SseEmitter emitter) {
        requireTask(taskId, requestUserContext.getRequiredUserId());
        events.attach(taskId, cursor, emitter, () -> stoppedEvent(checkpointStore.load(taskId)));
    }

    public AgentTaskResponse getTask(String taskId) {
        return responseAssembler.toResponse(requireTask(taskId, requestUserContext.getRequiredUserId()));
    }

    @Transactional
    public boolean cancelTask(String taskId) {
        return cancel(taskId, StopReason.CANCELLED);
    }

    /** 拒绝一批审批里的任何一个就取消整个任务：模型把这些调用作为一步发出，没有只跑一部分的做法。 */
    @Transactional
    public boolean cancelApproval(String taskId) {
        return cancel(taskId, StopReason.APPROVAL_CANCELLED);
    }

    public boolean deleteTask(String taskId) {
        Checkpoint checkpoint = checkpointStore.load(taskId);
        if (checkpoint == null) {
            return false;
        }
        assertOwner(checkpoint, requestUserContext.getRequiredUserId());
        return checkpointStore.delete(taskId);
    }

    /** 删会话连同它的任务：任务指着会话记录里的一段，会话没了，任务既看不了也续不上。 */
    @Transactional
    public void deleteSession(String sessionId) {
        sessionManager.deleteSession(sessionId, requestUserContext.getRequiredUserId());
        checkpointStore.deleteBySession(sessionId);
    }

    /**
     * 启动时把还在运行中的任务标为中断。运行在进程里，进程没了它们也就停了，
     * 不标的话前端会一直显示 Working。只跑一个实例时，启动时看到的运行中任务都属于上一个进程。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void markInterruptedRuns() {
        long now = System.currentTimeMillis();
        for (Checkpoint checkpoint : checkpointStore.listRunning()) {
            AgentState state = checkpoint.state().copy();
            state.finish(StopReason.INTERRUPTED);
            if (checkpointStore.save(checkpoint.next(state, now))) {
                log.info("Marked task {} interrupted", state.getTaskId());
            }
        }
    }

    /**
     * 把运行交给线程池。排队也满了，任务就此以 {@link StopReason#QUEUE_FULL} 结束，调用方随后接上进度流，
     * 收到的就是这个结束。先存结束状态再释放占位：释放之后接上的流读的是 checkpoint。
     */
    private void execute(Checkpoint start, Runnable run) {
        try {
            runPool.execute(run);
        } catch (RejectedExecutionException e) {
            AgentState state = start.state().copy();
            state.finish(StopReason.QUEUE_FULL);
            checkpointStore.save(start.next(state, System.currentTimeMillis()));
            events.endRun(start.taskId(), null);
        }
    }

    /** 在线程池里跑一次运行，跑完释放占位、发出结束事件、关掉这次运行的进度流。 */
    private void run(Checkpoint start, Long userId,
                     Map<String, String> answers, List<String> approved,
                     String startType, Map<String, Object> startData) {
        String taskId = start.taskId();
        TaskEventStream.Event stopped = null;
        try {
            stopped = SecurityContexts.callAs(SecurityContexts.userContext(userId), () -> {
                events.publish(taskId, startType, startData);
                return stoppedEvent(agentLoop.run(start, answers, approved));
            });
        } catch (Exception e) {
            log.warn("Run of task {} failed outside the loop", taskId, e);
        } finally {
            events.endRun(taskId, stopped);
        }
    }

    private boolean cancel(String taskId, StopReason reason) {
        Checkpoint current = checkpointStore.load(taskId);
        if (current == null) {
            return false;
        }
        assertOwner(current, requestUserContext.getRequiredUserId());
        if (current.state().getStatus().terminal()) {
            return false;
        }
        AgentState state = current.state().copy();
        List<AgentState.Pending> unanswered = state.getPendingInteractions();
        state.finish(reason);
        boolean cancelled = checkpointStore.save(current.next(state, System.currentTimeMillis()));
        if (cancelled) {
            stateUpdater.recordCancelled(state, unanswered, reason);
            // 运行要到下一次提交才发现被取消，先告诉正在看的人
            events.publish(taskId, "task_cancelled", Map.of("taskId", taskId));
        }
        return cancelled;
    }

    /** 任务停下时的最后一个事件，数据是完整的任务响应。 */
    private TaskEventStream.Event stoppedEvent(Checkpoint checkpoint) {
        String type = switch (checkpoint.state().getStatus()) {
            case WAITING_USER -> "task_waiting_user";
            case CANCELLED -> "task_cancelled";
            default -> "task_finished";
        };
        return new TaskEventStream.Event(type, responseAssembler.toResponse(checkpoint));
    }

    /** 任务不存在是 404，不是任务所属的用户抛 {@link SecurityException}。 */
    private Checkpoint requireTask(String taskId, Long userId) {
        Checkpoint checkpoint = checkpointStore.load(taskId);
        if (checkpoint == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Task does not exist: " + taskId);
        }
        assertOwner(checkpoint, userId);
        return checkpoint;
    }

    /** 管理员可以访问任何任务。 */
    private void assertOwner(Checkpoint checkpoint, Long userId) {
        if (!requestUserContext.isAdmin()
                && !userId.equals(checkpoint.state().getUserId())) {
            throw new SecurityException("No permission to access this Agent task");
        }
    }

    private String requireKey(String key) {
        if (key == null || key.isBlank()) {
            throw new IllegalArgumentException("idempotencyKey must not be blank");
        }
        return key;
    }

    private String blankTo(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }
}
