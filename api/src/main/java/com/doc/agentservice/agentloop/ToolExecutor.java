package com.doc.agentservice.agentloop;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.task.TaskEventStream;
import com.doc.agentservice.tool.AgentToolDefinition;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.common.security.SecurityContexts;
import com.doc.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

/**
 * 第 4 步：执行模型这一轮要的工具调用。单次调用的校验、审批和截断在
 * {@link AgentToolGateway}，这里管的是调用怎么跑。
 *
 * <p>模型流式输出时，调用一收完整就交进来（{@link Batch#submit}），模型还在继续说；
 * 这一轮说完后按模型声明的顺序收回结果（{@link #await}）。同一轮里只读的调用一起跑；
 * 写调用按模型给出的顺序一个一个跑，等它前面的调用都跑完才开始，它后面的调用也等它跑完。</p>
 *
 * <p>不写会话记录、不写 checkpoint：结果交回去，由下一步按模型声明的顺序记下。
 * 每个调用跑完就推一个 {@code step_tool}，不等同一轮的其他调用。</p>
 *
 * <p>调用方的身份随调用带到工作线程：下层服务仍从线程上取身份（尤其是选存储桶），
 * 不带过去就成了匿名操作。</p>
 */
@Component
public class ToolExecutor {

    /**
     * 排队等线程的调用最多几个。同时跑的任务有上限，每轮的调用也有限，正常排不满；
     * 排满了说明调用在异常地堆积，再收下去只会占满内存。
     */
    static final int QUEUE_CAPACITY = 64;

    private final ThreadPoolExecutor pool;

    @Autowired
    private AgentToolGateway toolGateway;
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private TaskEventStream events;

    /** 核心线程数等于最大线程数：队列满了宁可拒绝，也不多开线程。 */
    public ToolExecutor(@Value("${ai.agent.tool-pool-size}") int poolSize) {
        AtomicInteger counter = new AtomicInteger();
        this.pool = new ThreadPoolExecutor(
                poolSize, poolSize,
                0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                runnable -> {
                    Thread thread = new Thread(runnable, "agent-tool-" + counter.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                });
    }

    /** 开始一轮：这一轮的调用都从它交出去。 */
    public Batch batch(AgentState state) {
        return new Batch(state);
    }

    /**
     * 一轮的调用，按交进来的顺序排。只读调用只等它前面最近的一个写调用；写调用等它前面的
     * 调用全部跑完。前面的跑完才接着交给线程池，不占着线程等。只在一个线程里交调用。
     */
    public final class Batch {

        private final AgentState state;
        /** 最近交出去的写调用 */
        private CompletableFuture<AgentToolResult> lastWrite = CompletableFuture.completedFuture(null);
        /** 最近的写调用之后交出去的只读调用 */
        private final List<CompletableFuture<AgentToolResult>> readsSince = new ArrayList<>();

        private Batch(AgentState state) {
            this.state = state;
        }

        /**
         * 交出一个调用，马上返回。需要用户审批或回答的调用不执行，作为结果交回，由下一步收集。
         *
         * @param approved 用户批准过这次调用
         */
        public Future<AgentToolResult> submit(AssistantMessage.ToolCall call, boolean approved) {
            SecurityContext caller = SecurityContextHolder.getContext();
            AgentToolDefinition definition = toolRegistry.get(call.name());
            boolean readOnly = definition != null && definition.isReadOnly();
            CompletableFuture<?> after = readOnly
                    ? lastWrite
                    : CompletableFuture.allOf(Stream.concat(Stream.of(lastWrite), readsSince.stream())
                            .toArray(CompletableFuture[]::new));
            CompletableFuture<AgentToolResult> run = after
                    .thenApplyAsync(ignored -> run(state, caller, call, approved), pool)
                    // run 自己不抛异常，走到这里是线程池排满拒绝了：和执行出错一样给这个调用一个结果，
                    // 排在它后面的调用照常跑
                    .exceptionally(rejected -> {
                        AgentToolResult result = AgentToolResult.error(call.name(), "未执行：工具调用排队已满，稍后再试。");
                        publishStep(state, call, result);
                        return result;
                    });
            if (readOnly) {
                readsSince.add(run);
            } else {
                lastWrite = run;
                readsSince.clear();
            }
            return run;
        }
    }

    private AgentToolResult run(AgentState state,
                                SecurityContext caller,
                                AssistantMessage.ToolCall call,
                                boolean approved) {
        AgentToolResult result;
        try {
            result = SecurityContexts.callAs(caller, () -> toolGateway.execute(call, state, approved));
        } catch (Exception e) {
            // 跑不出结果也要给这个调用一个回应，排在它后面的调用也照常跑
            result = AgentToolResult.error(call.name(), e.getMessage());
        }
        // 需要用户处理的不算跑完，结束事件里会带上它们
        if (!result.needsUser()) {
            publishStep(state, call, result);
        }
        return result;
    }

    /**
     * 反复失败的调用不执行，直接给它一个报错的结果：消息链要求每个调用都有回应。
     * 不附错误原文：模型在前几次的结果里看过了；被拦过一次以后，最近一次的"错误"就是这段提示本身。
     */
    public Future<AgentToolResult> skip(AgentState state, AssistantMessage.ToolCall call) {
        AgentToolResult result = AgentToolResult.error(call.name(), "未执行：同样的工具和参数已经连续失败 "
                + state.failuresOf(call) + " 次，再发结果也一样。不要原样重发，换参数或换工具。");
        publishStep(state, call, result);
        return CompletableFuture.completedFuture(result);
    }

    /**
     * 按模型声明的顺序收回结果，和谁先跑完无关。
     *
     * @param futures 与 {@code calls} 一一对应，{@link Batch#submit} 交回的
     * @return 与 {@code calls} 一一对应的结果
     */
    public List<AgentToolResult> await(List<AssistantMessage.ToolCall> calls,
                                       List<Future<AgentToolResult>> futures) {
        List<AgentToolResult> results = new ArrayList<>(calls.size());
        for (int i = 0; i < calls.size(); i++) {
            results.add(await(futures.get(i), calls.get(i)));
        }
        return results;
    }

    /**
     * 一批调用一起交出再收回，顺序规则和一轮里的一样。只有从暂停处续接时用：那时这一批的调用
     * 都已经在会话记录里了。
     *
     * @param approved 用户批准过的调用 id
     * @return 与 {@code calls} 一一对应的结果
     */
    public List<AgentToolResult> execute(AgentState state,
                                         List<AssistantMessage.ToolCall> calls,
                                         Set<String> approved) {
        Batch batch = batch(state);
        List<Future<AgentToolResult>> futures = new ArrayList<>(calls.size());
        for (AssistantMessage.ToolCall call : calls) {
            futures.add(batch.submit(call, approved.contains(call.id())));
        }
        return await(calls, futures);
    }

    /**
     * 调用方说批了哪几次调用，只认运行确实停在那儿等审批的；其余的不算批准，执行时会被重新挑战。
     *
     * <p>要在 {@link AgentState#resume()} 之前读：恢复会清掉状态上记着的待批调用。</p>
     */
    public Set<String> grantedApprovals(AgentState state, List<String> granted) {
        Set<String> approved = new HashSet<>();
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            if (pending.kind() == AgentState.Pending.Kind.APPROVAL && granted.contains(pending.toolCallId())) {
                approved.add(pending.toolCallId());
            }
        }
        return approved;
    }

    private void publishStep(AgentState state, AssistantMessage.ToolCall call, AgentToolResult result) {
        events.publish(state.getTaskId(), "step_tool", Map.of(
                "toolCallId", call.id(),
                "toolName", call.name(),
                "status", result.getStatus(),
                "message", result.getMessage() == null ? "" : result.getMessage()));
    }

    /**
     * 收回一个调用的结果。工作线程根本没产出结果的，记成这个调用的报错，这一批仍然每个调用都有回应。
     */
    private AgentToolResult await(Future<AgentToolResult> future,
                                  AssistantMessage.ToolCall call) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return AgentToolResult.error(call.name(), "工具执行被中断");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause() == null ? e : e.getCause();
            return AgentToolResult.error(call.name(), cause.getMessage());
        }
    }
}
