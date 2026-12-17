package com.doc.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.context.AssistantMessage;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 第 5 步：把这一轮记进会话记录和运行状态，交给下一轮。
 *
 * <p>只更新状态和会话记录，不写 checkpoint：那是主循环的事。</p>
 */
@Component
public class StateUpdater {

    @Autowired
    private SessionManager sessionManager;
    @Autowired
    private ObjectMapper objectMapper;

    /**
     * 一轮结束时一起写：先写模型的回复，再按它声明的顺序写工具结果。放在一个事务里，
     * 一轮要么整轮在记录里，要么都不在，不会留下有调用没结果的半截。
     *
     * @param results 与回复里的调用一一对应
     * @return 需要用户处理的调用；空表示可以进入下一轮
     */
    @Transactional
    public List<AgentState.Pending> record(AgentState state,
                                           AssistantMessage reply,
                                           List<AgentToolResult> results) {
        sessionManager.appendAssistant(state.getSessionId(), state.getTaskId(),
                reply.content(), reply.reasoning(), reply.toolCalls());
        return recordResults(state, reply.toolCalls(), results);
    }

    /**
     * 按模型声明的顺序，逐个把结果写进会话记录、计费、更新调用的错误记录、记下产物。
     *
     * <p>需要用户审批或回答的调用不写任何记录：链上留着它没有回应，续接时才执行。
     * 它们被收集起来一起交回，一批只打断用户一次。</p>
     *
     * @param results 与 {@code calls} 一一对应
     * @return 需要用户处理的调用；空表示可以进入下一轮
     */
    @Transactional
    public List<AgentState.Pending> recordResults(AgentState state,
                                                  List<AssistantMessage.ToolCall> calls,
                                                  List<AgentToolResult> results) {
        List<AgentState.Pending> needsUser = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            AssistantMessage.ToolCall call = calls.get(i);
            AgentToolResult result = results.get(i);
            if (result.needsUser()) {
                needsUser.add(result.getStatus() == AgentToolResult.Status.NEEDS_APPROVAL
                        ? AgentState.Pending.approval(call.id(), call.name())
                        : AgentState.Pending.askUser(call.id(), call.name()));
                continue;
            }

            state.chargeToolCall();
            state.recordToolResult(call, result);
            recordArtifacts(state, result);
            sessionManager.appendTool(state.getSessionId(), state.getTaskId(),
                    call.id(), call.name(), serialize(result));
        }
        return needsUser;
    }

    /**
     * 把用户的回答写成工具结果，运行停在那儿的调用就有了回应。
     *
     * <p>审批不在这里处理：不给它们写记录，这些调用仍然没有回应，续接时带着批准执行。</p>
     */
    public void recordAnswers(AgentState state, Map<String, String> answers) {
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            if (pending.kind() != AgentState.Pending.Kind.ASK_USER) {
                continue;
            }
            String answer = answers.get(pending.toolCallId());
            AgentToolResult result = AgentToolResult.success(
                    pending.toolName(),
                    "User input received",
                    Map.of("userInput", answer == null ? "" : answer));
            sessionManager.appendTool(state.getSessionId(), state.getTaskId(),
                    pending.toolCallId(), pending.toolName(), serialize(result));
        }
    }

    /**
     * 停在等用户时任务被取消：给还没有回应的调用写上没执行的结果。链上留着有调用没结果的回复，
     * 同一会话的下一个任务发给模型时会被拒绝。
     */
    public void recordCancelled(AgentState state, List<AgentState.Pending> unanswered, StopReason reason) {
        String message = reason == StopReason.APPROVAL_CANCELLED
                ? "用户拒绝了这个操作，没有执行，任务已取消"
                : "任务被用户取消，这个调用没有执行";
        for (AgentState.Pending pending : unanswered) {
            sessionManager.appendTool(state.getSessionId(), state.getTaskId(),
                    pending.toolCallId(), pending.toolName(),
                    serialize(AgentToolResult.error(pending.toolName(), message)));
        }
    }

    /**
     * 记下调用产出了什么。消息链上也有，但工具结果被压缩掉之后，这里还在。
     *
     * <p>{@code persisted} 是工具自己声明确实创建了持久的东西，不只是碰过：
     * document_read 也会返回 documentId。</p>
     */
    private void recordArtifacts(AgentState state, AgentToolResult result) {
        Map<String, Object> data = result.getData();
        Object documentId = data.get("documentId");
        if (documentId != null && Boolean.TRUE.equals(data.get("persisted"))) {
            AgentState.Artifact artifact = new AgentState.Artifact(
                    "documentId",
                    String.valueOf(documentId),
                    String.valueOf(data.getOrDefault("title", documentId)));
            state.recordArtifact(artifact);
        }
    }

    private String serialize(AgentToolResult result) {
        try {
            return objectMapper.writeValueAsString(result);
        } catch (Exception e) {
            throw new IllegalStateException("Failed to serialize tool result", e);
        }
    }
}
