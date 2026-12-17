package com.doc.agentservice.agentloop;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.model.StopException;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.context.ContextManager;
import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.task.CheckpointStore;
import com.doc.agentservice.task.StaleCheckpointException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import com.doc.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Future;

/**
 * Agent 主循环。只管循环本身：按顺序调用五步、写 checkpoint、决定结束。每一步具体做什么
 * 在各自的类里：
 *
 * <ol>
 *   <li>准备上下文：{@link ContextManager#prepare}</li>
 *   <li>调模型：{@link ModelCaller}</li>
 *   <li>判断退出：{@link ExitPolicy}</li>
 *   <li>执行工具：{@link ToolExecutor}</li>
 *   <li>构建下一轮状态：{@link StateUpdater}</li>
 * </ol>
 *
 * <p>checkpoint 只在这里写，五步都不碰。每轮在写完会话记录之后提交一次；任务在运行期间
 * 被取消或删除，这次提交就会失败，运行就此停下。</p>
 */
@Component
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

    @Autowired
    private ContextManager contextManager;
    @Autowired
    private ModelCaller modelCaller;
    @Autowired
    private ExitPolicy exitPolicy;
    @Autowired
    private ToolExecutor toolExecutor;
    @Autowired
    private StateUpdater stateUpdater;
    @Autowired
    private CheckpointStore checkpointStore;

    /**
     * 跑到结束，或者跑到需要用户为止。
     *
     * @param start    这次运行从哪个 checkpoint 开始
     * @param answers  用户的回答，键是它回答的那次工具调用的 id
     * @param approved 用户批准的、运行停在那儿的调用的 id
     * @return 这次运行最后写下的 checkpoint
     */
    public Checkpoint run(Checkpoint start,
                          Map<String, String> answers,
                          List<String> approved) {
        AgentState state = start.state().copy();
        Checkpoint checkpoint = start;
        try {
            if (state.getStatus() == AgentState.TaskStatus.WAITING_USER) {
                checkpoint = resume(checkpoint, state, answers, approved);
                if (state.getStatus() == AgentState.TaskStatus.WAITING_USER) {
                    return checkpoint;
                }
            }
            while (true) {
                ContextManager.Context context = contextManager.prepare(state);
                // 调用一收完整就交出去，模型还在说：只读的马上跑，写的等它前面的跑完；
                // 说完再按顺序收回结果。交出去之前先过第 3 步
                ToolExecutor.Batch batch = toolExecutor.batch(state);
                List<Future<AgentToolResult>> running = new ArrayList<>();
                LlmClient.ModelResponse response = modelCaller.call(state, context,
                        call -> running.add(exitPolicy.refuses(state, call)
                                ? toolExecutor.skip(state, call)
                                : batch.submit(call, false)));
                Optional<StopReason> stop = exitPolicy.check(state, context, response);
                AssistantMessage reply = response.message();
                List<AgentToolResult> results = toolExecutor.await(reply.toolCalls(), running);
                List<AgentState.Pending> needsUser = stateUpdater.record(state, reply, results);
                if (stop.isPresent()) {
                    return finish(checkpoint, state, stop.get());
                }
                checkpoint = pauseOrCommit(checkpoint, state, needsUser);
                if (state.getStatus() == AgentState.TaskStatus.WAITING_USER) {
                    return checkpoint;
                }
            }
        } catch (StopException e) {
            log.info("Run {} stopped: {}", state.getTaskId(), e.getMessage());
            return finishUnlessChanged(checkpoint, state, e.reason());
        } catch (StaleCheckpointException e) {
            log.info("Run {} stopped: {}", state.getTaskId(), e.getMessage());
            return latest(checkpoint, state);
        } catch (Exception e) {
            log.warn("Run {} failed", state.getTaskId(), e);
            state.recordError(e.getMessage());
            return finishUnlessChanged(checkpoint, state, StopReason.RUN_FAILED);
        }
    }

    /**
     * 从暂停处接着跑：记下用户的回答，执行批准了的调用。停下的那一轮回复已经在会话记录里，
     * 这里只补它没有结果的调用。
     */
    private Checkpoint resume(Checkpoint checkpoint,
                              AgentState state,
                              Map<String, String> answers,
                              List<String> approved) {
        // 都要在 resume() 之前读：它会清掉状态上记着的待处理调用
        Set<String> grants = toolExecutor.grantedApprovals(state, approved);
        stateUpdater.recordAnswers(state, answers);
        List<AssistantMessage.ToolCall> pending =
                contextManager.pendingToolCalls(contextManager.buildMessages(state));
        state.resume();
        checkpoint = checkpointStore.commit(checkpoint, state);

        List<AgentToolResult> results = toolExecutor.execute(state, pending, grants);
        return pauseOrCommit(checkpoint, state, stateUpdater.recordResults(state, pending, results));
    }

    /** 这一批有需要用户处理的就停下等，没有就提交这一轮。 */
    private Checkpoint pauseOrCommit(Checkpoint checkpoint,
                                     AgentState state,
                                     List<AgentState.Pending> needsUser) {
        if (!needsUser.isEmpty()) {
            state.pause(needsUser);
        }
        return checkpointStore.commit(checkpoint, state);
    }

    private Checkpoint finish(Checkpoint checkpoint, AgentState state, StopReason reason) {
        state.finish(reason);
        return checkpointStore.commit(checkpoint, state);
    }

    /** 结束时发现任务已经被取消或删除，就不写了，读回最新状态。 */
    private Checkpoint finishUnlessChanged(Checkpoint checkpoint, AgentState state, StopReason reason) {
        try {
            return finish(checkpoint, state, reason);
        } catch (StaleCheckpointException stale) {
            return latest(checkpoint, state);
        }
    }

    private Checkpoint latest(Checkpoint fallback, AgentState state) {
        Checkpoint current = checkpointStore.load(state.getTaskId());
        return current == null ? fallback : current;
    }
}
