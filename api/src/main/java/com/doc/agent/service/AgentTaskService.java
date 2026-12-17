package com.doc.agent.service;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.exception.StaleCheckpointException;
import com.doc.agent.core.loop.AgentLoop;
import com.doc.agent.core.loop.StateUpdater;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.dto.ContinueTaskRequest;
import com.doc.agent.dto.NewTaskRequest;
import com.doc.agent.entity.Session;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.store.CheckpointStore;
import com.doc.agent.store.MemoryStore;
import com.doc.agent.stream.TaskEventStream;
import com.doc.agent.vo.AgentTaskResponse;
import com.doc.common.security.RequestUserContext;
import com.doc.document.service.DocumentService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * Agent 任务的生命周期：建任务、续接、拒绝审批、查询、删除，以及按任务鉴权。
 * 一次运行的执行交给 {@link AgentLoop}，这里只管开跑前的检查和准备、开跑和跑完的收尾。
 *
 * <p>发消息（新任务、回答提问、批准）先同步做完会失败的检查，再把运行交给
 * {@code agentRunPool} 线程池，调用方随即接上这个任务的进度流。运行不依赖这条连接：连接断了，
 * 运行照样跑完。同一个幂等键再提交，就是客户端在重连，接上原来的运行，不再开新的。
 * 线程池的排队满了，任务直接以 {@code queue_full} 结束。</p>
 *
 * <p>新任务和续接只是从哪儿开始跑不同。开跑前都要在运行表里占位
 * （{@link TaskEventStream}），同一个任务同一时间只有一次运行：两次运行往同一份
 * 会话记录里交错追加，重建出来的消息链会有重复的轮次。</p>
 */
@Service
public class AgentTaskService {

    private static final Logger log = LoggerFactory.getLogger(AgentTaskService.class);

    // 告诉模型「今天」用的时区。用户在国内，与数据库连接的 serverTimezone 一致。
    private static final ZoneId USER_ZONE = ZoneId.of("Asia/Shanghai");

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private AgentLoop agentLoop;
    @Autowired
    private StateUpdater stateUpdater;
    @Autowired
    private SessionMessageService sessionMessageService;

    @Autowired
    private ThreadPoolExecutor runPool;
    @Autowired
    private TaskEventStream events;
    @Autowired
    private CheckpointStore checkpointStore;
    @Autowired
    private SessionService sessionService;
    @Autowired
    private RequestUserContext requestUserContext;

    // 组装任务响应用到的
    @Autowired
    private ContextManager contextManager;
    @Autowired
    private ObjectMapper objectMapper;

    // 新任务的运行配置用到的
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private PromptEngineeringService promptEngineeringService;
    @Autowired
    private MemoryStore memoryStore;
    @Autowired
    private DocumentService documentService;

    @Value("${ai.agent.default-model}")
    private String defaultModel;

    @Value("${ai.agent.max-iterations}")
    private int maxIterations;

    @Value("${ai.agent.max-task-tokens}")
    private long maxTaskTokens;

    /**
     * 每次新的提问都会创建任务。首次提问创建会话，后续提问沿用请求中的会话。
     * 相同幂等键的请求直接返回原任务 ID。
     *
     * @throws IllegalArgumentException 参数不对
     */
    public String submit(NewTaskRequest request) {
        Long userId = requestUserContext.getRequiredUserId();
        String key = requireKey(request.idempotencyKey());
        if (request.task() == null || request.task().isBlank()) {
            throw new IllegalArgumentException("task must not be blank");
        }
        // 先按幂等键查重。这里只读已有任务，不写会话和消息。
        String taskId = UUID.nameUUIDFromBytes(
                ("agent-task:" + key).getBytes(StandardCharsets.UTF_8)).toString();
        Checkpoint existingTask = checkpointStore.load(taskId);
        if (existingTask != null) {
            assertOwner(existingTask, userId);
            return taskId;
        }

        String documentId = blankTo(request.documentId(), null);
        String workspace = blankTo(request.workspace(), "all");
        String title = documentId == null ? null : documentService.getAccessibleTitle(documentId, userId);
        String workspaceBrief = promptEngineeringService.workspaceBrief(
                LocalDate.now(USER_ZONE), workspace, documentId, title);
        PromptEngineeringService.AgentPrompt prompt = promptEngineeringService.agentPrompt(workspaceBrief,
                promptEngineeringService.memoryBrief(memoryStore.forRun(userId, documentId)));
        AgentState.RunConfig config = new AgentState.RunConfig(
                request.task(), blankTo(request.model(), defaultModel),
                prompt.system(), prompt.context(), toolRegistry.selectableToolNames(),
                documentId, workspace, maxIterations, maxTaskTokens);

        Checkpoint initial = createTaskInSession(request, taskId, userId, config);
        if (initial == null) {
            requireTask(taskId, userId);
            return taskId;
        }

        String sessionId = initial.state().getSessionId();
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        execute(initial, () -> run(initial, user, Map.of(), List.of(),
                "task_started", Map.of("taskId", taskId, "sessionId", sessionId, "task", request.task())));
        return taskId;
    }

    // 会话、用户消息和任务在同一事务中保存。并发重连时返回 null。
    private Checkpoint createTaskInSession(NewTaskRequest request, String taskId, Long userId,
                                           AgentState.RunConfig config) {
        if (!events.beginRun(taskId)) {
            return null;
        }

        Checkpoint created = null;
        try {
            created = transactionTemplate.execute(status -> {
                Session session = sessionService.getOrCreateSession(
                        request.sessionId(), userId, config.documentId(), request.task());
                String sessionId = session.getId();
                String lastId = session.getLastTaskId();
                Checkpoint last = lastId == null ? null : checkpointStore.load(lastId);
                if (last != null && !taskId.equals(lastId) && !last.state().getStatus().terminal()) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "当前会话已有未结束的任务，请先完成该任务。");
                }
                long questionId = sessionMessageService.appendUser(sessionId, taskId, request.task());

                long now = System.currentTimeMillis();
                AgentState state = AgentState.create(taskId, sessionId, userId, config, now);
                state.claimRun(request.idempotencyKey(), questionId);
                // 首个 checkpoint 就是 agent_task 表里的任务记录。
                Checkpoint initial = Checkpoint.initial(state, now);
                if (!checkpointStore.create(initial)) {
                    status.setRollbackOnly();
                    return null;
                }
                return initial;
            });
            return created;
        } finally {
            if (created == null) {
                events.endRun(taskId, null);
            }
        }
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
        Session session = sessionService.getSession(current.state().getSessionId(), userId);
        if (!events.beginRun(taskId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Task is already being resumed: " + taskId);
        }
        AgentState claimed = current.state().copy();
        claimed.claimRun(key, session.getLastMessageId());
        Checkpoint start = current.next(claimed, System.currentTimeMillis());
        // 读完之后任务变了：被取消了，或者另一次续接已经跑完一轮
        if (!checkpointStore.save(start)) {
            events.endRun(taskId, null);
            throw new ResponseStatusException(HttpStatus.CONFLICT,
                    "Task changed while it was being resumed: " + taskId);
        }
        Authentication user = SecurityContextHolder.getContext().getAuthentication();
        execute(start, () -> run(start, user, request.userInputs(),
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
        if (!events.connect(taskId, cursor, emitter)) {
            Checkpoint latest = checkpointStore.load(taskId);
            events.sendResult(emitter, stoppedEvent(latest));
        }
    }

    @Transactional(readOnly = true)
    public AgentTaskResponse getTask(String taskId) {
        return toResponse(requireTask(taskId, requestUserContext.getRequiredUserId()));
    }

    // 等待审批时，前一批消息已经入库。拒绝操作只需补齐对应的工具回复。
    public boolean cancelApproval(String taskId) {
        Checkpoint current = checkpointStore.load(taskId);
        if (current == null) {
            return false;
        }
        assertOwner(current, requestUserContext.getRequiredUserId());
        AgentState state = current.state().copy();
        List<SessionMessage> replies = stateUpdater.rejectedTools(state);
        if (replies.isEmpty()) {
            return false;
        }
        state.finish(StopReason.APPROVAL_CANCELLED);
        try {
            sessionMessageService.commit(current, state, replies);
            return true;
        } catch (StaleCheckpointException changed) {
            return false;
        }
    }

    public boolean deleteTask(String taskId) {
        Checkpoint checkpoint = checkpointStore.load(taskId);
        if (checkpoint == null) {
            return false;
        }
        assertOwner(checkpoint, requestUserContext.getRequiredUserId());
        return checkpointStore.delete(taskId);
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
            try {
                AgentState state = start.state().copy();
                state.finish(StopReason.QUEUE_FULL);
                checkpointStore.save(start.next(state, System.currentTimeMillis()));
            } finally {
                events.endRun(start.taskId(), null);
            }
        }
    }

    /**
     * 在线程池里跑一次运行，跑完释放占位、发出结束事件、关掉这次运行的进度流。
     *
     * <p>运行线程上没有请求，要把发起这次运行的用户的身份带过来：下层服务从线程上取当前用户（尤其是选存储桶）。
     * 跑完清掉，线程池里的线程下一次跑的是别人的任务。</p>
     */
    private void run(Checkpoint start, Authentication user,
                     Map<String, String> answers, List<String> approved,
                     String startType, Map<String, Object> startData) {
        String taskId = start.taskId();
        TaskEventStream.Event stopped = null;
        SecurityContextHolder.setContext(new SecurityContextImpl(user));
        try {
            events.publish(taskId, startType, startData);
            stopped = stoppedEvent(agentLoop.run(start, answers, approved));
        } catch (Exception e) {
            log.warn("Run of task {} failed outside the loop", taskId, e);
        } finally {
            SecurityContextHolder.clearContext();
            events.endRun(taskId, stopped);
        }
    }

    // 任务停下时的最后一个事件，数据是完整的任务响应。
    private TaskEventStream.Event stoppedEvent(Checkpoint checkpoint) {
        String type = switch (checkpoint.state().getStatus()) {
            case WAITING_USER -> "task_waiting_user";
            case CANCELLED -> "task_cancelled";
            default -> "task_finished";
        };
        return new TaskEventStream.Event(type, toResponse(checkpoint));
    }

    // 转成给前端的任务。状态换成前端用的叫法，等用户处理的调用补上参数。
    private AgentTaskResponse toResponse(Checkpoint checkpoint) {
        AgentState state = checkpoint.state();
        AgentTaskResponse response = new AgentTaskResponse();
        response.setTaskId(state.getTaskId());
        response.setSessionId(state.getSessionId());
        response.setStatus(switch (state.getStatus()) {
            case RUNNING -> "running";
            case WAITING_USER -> "action_required";
            case SUCCEEDED -> "success";
            case FAILED -> "error";
            case CANCELLED -> "cancelled";
        });
        response.setAnswer(state.getAnswer());
        response.setArtifacts(state.getArtifacts());
        response.setIterations(state.getBudget().iterationsUsed());
        response.setPromptTokens(state.getBudget().usage().promptTokens());
        response.setCachedPromptTokens(state.getBudget().usage().cachedPromptTokens());
        response.setCompletionTokens(state.getBudget().usage().completionTokens());
        response.setContextTokens(state.getContextTokens());
        response.setContextWindow(contextManager.getContextWindowTokens());
        response.setStoppedReason(state.getStoppedReason());
        if (state.getStatus() == AgentState.TaskStatus.WAITING_USER) {
            response.setPending(pendingResponses(state));
        }
        return response;
    }

    // checkpoint 只记着在等哪几个调用，问题和参数从会话记录里读。
    private List<AgentTaskResponse.PendingResponse> pendingResponses(AgentState state) {
        Map<String, String> arguments = new HashMap<>();
        for (AssistantMessage.ToolCall call
                : sessionMessageService.lastToolCalls(state.getSessionId(), state.getTaskId())) {
            arguments.put(call.id(), call.arguments());
        }
        List<AgentTaskResponse.PendingResponse> responses = new ArrayList<>();
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            Map<String, Object> params = readParams(arguments.get(pending.toolCallId()));
            responses.add(new AgentTaskResponse.PendingResponse(
                    pending.kind().name(), pending.toolCallId(), pending.toolName(),
                    Objects.toString(params.get("question"), null), params));
        }
        return responses;
    }

    private Map<String, Object> readParams(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(arguments, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (JsonProcessingException e) {
            // 参数是模型写的，可能不是合法的 JSON
            log.debug("Skipping unreadable tool arguments: {}", e.getMessage());
            return Map.of();
        }
    }

    // 任务不存在是 404，不是任务所属的用户抛 SecurityException。
    private Checkpoint requireTask(String taskId, Long userId) {
        Checkpoint checkpoint = checkpointStore.load(taskId);
        if (checkpoint == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Task does not exist: " + taskId);
        }
        assertOwner(checkpoint, userId);
        return checkpoint;
    }

    // 管理员可以访问任何任务。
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
