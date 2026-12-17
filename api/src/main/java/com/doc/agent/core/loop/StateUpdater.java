package com.doc.agent.core.loop;

import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.service.SessionMessageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

// 第 5 步：更新任务状态，把这一轮的消息和快照写进 MySQL，再把消息接到 history 后面给下一轮用，返回新的快照。
@Component
public class StateUpdater {

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionMessageService sessionMessageService;

    private SessionMessage message(AgentState state, String role, String content) {
        SessionMessage message = new SessionMessage();
        message.setSessionId(state.getSessionId());
        message.setTaskId(state.getTaskId());
        message.setRole(role);
        message.setContent(content);
        return message;
    }

    private SessionMessage tool(AgentState state, String callId, String name, AgentToolResult result) {
        SessionMessage message = message(state, "tool", serialize(result));
        message.setToolCallId(callId);
        message.setToolName(name);
        return message;
    }

    // 回复排在工具结果之前。等待用户处理的调用在续接或取消时补上。
    public Checkpoint record(Checkpoint previous, AgentState state, List<SessionMessage> history,
                             AssistantMessage reply, List<AgentToolResult> results, Optional<StopReason> stop) {
        SessionMessage assistant = message(state, "assistant", reply.content());
        assistant.setReasoning(reply.reasoning().isEmpty() ? null : reply.reasoning());
        assistant.setToolCalls(reply.toolCalls().isEmpty() ? null : reply.toolCalls());
        List<SessionMessage> messages = new ArrayList<>();
        messages.add(assistant);
        messages.addAll(toolResults(state, reply.toolCalls(), results));
        stop.ifPresent(state::finish);
        return save(previous, state, history, messages);
    }

    // 续接时模型回复已经保存，只补上这次执行的工具结果。
    public Checkpoint recordResults(Checkpoint previous, AgentState state, List<SessionMessage> history,
                                    List<AssistantMessage.ToolCall> calls, List<AgentToolResult> results) {
        return save(previous, state, history, toolResults(state, calls, results));
    }

    private Checkpoint save(Checkpoint previous, AgentState state,
                            List<SessionMessage> history, List<SessionMessage> messages) {
        Checkpoint saved = sessionMessageService.commit(previous, state, messages);
        history.addAll(messages);
        return saved;
    }

    // 把工具结果记到状态上，转成消息返回。有调用要等用户处理时，它们没有结果，任务暂停。
    private List<SessionMessage> toolResults(AgentState state, List<AssistantMessage.ToolCall> calls,
                                             List<AgentToolResult> results) {
        List<SessionMessage> messages = new ArrayList<>();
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
            messages.add(tool(state, call.id(), call.name(), result));
        }
        if (!needsUser.isEmpty()) {
            state.pause(needsUser);
        }
        return messages;
    }

    /**
     * 把用户的回答写成工具结果，运行停在那儿的调用就有了回应。
     *
     * <p>审批不在这里处理：不给它们写记录，这些调用仍然没有回应，续接时带着批准执行。</p>
     */
    public Checkpoint recordAnswers(Checkpoint previous, AgentState state, List<SessionMessage> history,
                                    Map<String, String> answers) {
        List<SessionMessage> messages = new ArrayList<>();
        for (AgentState.Pending pending : state.getPendingInteractions()) {
            if (pending.kind() != AgentState.Pending.Kind.ASK_USER) {
                continue;
            }
            String answer = answers.get(pending.toolCallId());
            AgentToolResult result = AgentToolResult.success(
                    pending.toolName(),
                    "已收到用户回答",
                    Map.of("userInput", answer == null ? "" : answer));
            messages.add(tool(state, pending.toolCallId(), pending.toolName(), result));
        }
        state.resume();
        return save(previous, state, history, messages);
    }

    public Checkpoint finish(Checkpoint previous, AgentState state, StopReason reason) {
        state.finish(reason);
        return sessionMessageService.commit(previous, state, List.of());
    }

    // 丢弃本轮尚未完成的状态变更，从上一个完整轮次记录失败。
    public Checkpoint fail(Checkpoint previous, Exception error) {
        AgentState failed = previous.state().copy();
        failed.recordError(error.getMessage());
        return finish(previous, failed, StopReason.RUN_FAILED);
    }

    // 拒绝一批操作时，补齐所有未执行的工具回复，保持会话消息链完整。
    public List<SessionMessage> rejectedTools(AgentState state) {
        List<AgentState.Pending> calls = state.getPendingInteractions();
        if (calls.stream().noneMatch(call -> call.kind() == AgentState.Pending.Kind.APPROVAL)) {
            return List.of();
        }
        return calls.stream().map(call -> tool(state, call.toolCallId(), call.toolName(),
                AgentToolResult.error(call.toolName(), "用户已拒绝该操作，未执行，任务已取消"))).toList();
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
