package com.doc.agent.core.loop;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.exception.StaleCheckpointException;
import com.doc.agent.core.exception.StopException;
import com.doc.agent.core.llm.LlmClient;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.entity.SessionSummary;
import com.doc.agent.service.SessionMessageService;
import com.doc.agent.store.CheckpointStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Agent 主循环。只管循环本身：按顺序调用五步，根据返回的 checkpoint 决定是否继续。每一步具体做什么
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
 * <p>历史和摘要在开跑时从库里读一次，之后每轮把新消息接在后面，不重复读。第五步每轮把消息和快照
 * 一起写进 MySQL，所以后端挂了最多丢正在跑的那一轮。任务在运行期间被删除，这次提交就会失败，
 * 运行就此停下。</p>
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
    @Autowired
    private SessionMessageService sessionMessageService;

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
            String sessionId = state.getSessionId();
            SessionSummary summary = sessionMessageService.getSummary(sessionId);
            List<SessionMessage> history = new ArrayList<>(sessionMessageService.getHistoryAfter(sessionId, summary));
            if (summary == null) {
                summary = new SessionSummary();
                summary.setSessionId(sessionId);
            }
            if (state.getStatus() == AgentState.TaskStatus.WAITING_USER) {
                // 先把用户回答加入上下文，再执行已批准的工具。
                Set<String> grants = toolExecutor.grantedApprovals(state, approved);
                checkpoint = stateUpdater.recordAnswers(checkpoint, state, history, answers);
                List<AssistantMessage.ToolCall> pending = contextManager.pendingToolCalls(
                        contextManager.buildMessages(state, history, summary));
                List<AgentToolResult> results = toolExecutor.execute(state, pending, grants);
                checkpoint = stateUpdater.recordResults(checkpoint, state, history, pending, results);
            }
            while (checkpoint.state().getStatus() == AgentState.TaskStatus.RUNNING) {
                ContextManager.Context context = contextManager.prepare(state, history, summary);
                // 调用一收完整就交出去，模型还在说：只读的马上跑，写的等它前面的跑完；
                // 说完再按顺序收回结果。交出去之前先过第 3 步
                ToolExecutor.Batch batch = toolExecutor.batch(state);
                List<CompletableFuture<AgentToolResult>> running = new ArrayList<>();
                LlmClient.ModelResponse response = modelCaller.call(state, context,
                        call -> running.add(exitPolicy.refuses(state, call)
                                ? toolExecutor.skip(state, call)
                                : batch.submit(call, false)));
                Optional<StopReason> stop = exitPolicy.check(state, context, response);
                List<AgentToolResult> results = toolExecutor.await(running);
                checkpoint = stateUpdater.record(checkpoint, state, history, response.message(), results, stop);
            }
            return checkpoint;
        } catch (StaleCheckpointException e) {
            log.info("Run {} stopped: {}", state.getTaskId(), e.getMessage());
            return latest(checkpoint);
        } catch (Exception e) {
            return finishUnlessChanged(checkpoint, state, e);
        }
    }

    // 结束时发现任务已经被删除，就不写了，读回最新状态。
    private Checkpoint finishUnlessChanged(Checkpoint checkpoint, AgentState state, Exception error) {
        try {
            if (error instanceof StopException stop) {
                log.info("Run {} stopped: {}", state.getTaskId(), stop.getMessage());
                return stateUpdater.finish(checkpoint, state, stop.reason());
            }
            log.warn("Run {} failed", state.getTaskId(), error);
            return stateUpdater.fail(checkpoint, error);
        } catch (StaleCheckpointException stale) {
            return latest(checkpoint);
        }
    }

    private Checkpoint latest(Checkpoint fallback) {
        Checkpoint current = checkpointStore.load(fallback.taskId());
        return current == null ? fallback : current;
    }
}
