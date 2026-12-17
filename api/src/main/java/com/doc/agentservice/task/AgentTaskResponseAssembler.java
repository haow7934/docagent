package com.doc.agentservice.task;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentTaskResponse;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.session.SessionMessage;
import com.doc.agentservice.session.SessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** 把 checkpoint 转成对外的任务接口响应。 */
@Component
public class AgentTaskResponseAssembler {

    private static final Logger log =
            LoggerFactory.getLogger(AgentTaskResponseAssembler.class);

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private SessionManager sessionManager;

    /** 含已执行的步骤，步骤从会话记录里读回。 */
    public AgentTaskResponse toResponse(Checkpoint checkpoint) {
        AgentState state = checkpoint.state();
        AgentState.RunConfig config = state.getConfig();
        // 步骤和等待中的调用都从会话里读，读一遍两处共用
        List<SessionMessage> history = readHistory(state);

        AgentTaskResponse response = new AgentTaskResponse();
        response.setStatus(externalStatus(state.getStatus()));
        response.setTaskId(state.getTaskId());
        response.setSessionId(state.getSessionId());
        response.setUserId(state.getUserId());
        response.setTask(config.goal());
        response.setDocumentId(config.documentId());
        response.setAnswer(state.getAnswer());
        response.setArtifacts(state.getArtifacts());
        response.setAvailableTools(config.availableTools());
        response.setIterations(state.getBudget().iterationsUsed());
        response.setToolCallCount(state.getBudget().toolCallsUsed());
        response.setPromptTokens(state.getBudget().usage().promptTokens());
        response.setCachedPromptTokens(state.getBudget().usage().cachedPromptTokens());
        response.setCompletionTokens(state.getBudget().usage().completionTokens());
        response.setStoppedReason(state.getStoppedReason());
        response.setDurationMs(Math.max(0L, checkpoint.updatedAt() - state.getStartedAt()));
        response.setCancelledAt(state.getCancelledAt());
        response.setSavedAt(checkpoint.updatedAt());
        applyPending(response, state, history);
        response.setSteps(readSteps(state, history));
        return response;
    }

    /** 对外的状态名比内部的早，调用方还在用，所以在这里翻译，不改内部状态的名字。 */
    private String externalStatus(AgentState.TaskStatus status) {
        return switch (status) {
            case RUNNING -> "running";
            case WAITING_USER -> "action_required";
            case SUCCEEDED -> "success";
            case FAILED -> "error";
            case CANCELLED -> "cancelled";
        };
    }

    /** 这次运行在等什么。 */
    private void applyPending(AgentTaskResponse response, AgentState state, List<SessionMessage> history) {
        List<AgentState.Pending> interactions = state.getPendingInteractions();
        if (interactions.isEmpty()) {
            return;
        }
        Map<String, ToolCallDetail> asked = askedCalls(history, interactions);
        List<AgentTaskResponse.PendingResponse> pending = interactions.stream()
                .map(interaction -> {
                    ToolCallDetail detail = asked.get(interaction.toolCallId());
                    return new AgentTaskResponse.PendingResponse(
                            interaction.kind().name(),
                            interaction.toolCallId(),
                            interaction.toolName(),
                            detail == null ? null : detail.question(),
                            detail == null ? Map.of() : detail.params());
                })
                .toList();
        response.setPending(pending);
    }

    /**
     * 从链上读回运行停下时那几个工具调用的参数。
     *
     * <p>任务上不存：发起调用的 assistant 消息里已经有，多存一份只会和它对不上。</p>
     */
    private Map<String, ToolCallDetail> askedCalls(
            List<SessionMessage> history, List<AgentState.Pending> interactions) {
        Set<String> wanted = interactions.stream()
                .map(AgentState.Pending::toolCallId)
                .collect(Collectors.toSet());
        Map<String, ToolCallDetail> detail = new LinkedHashMap<>();
        for (SessionMessage message : history) {
            if (!"assistant".equals(message.getRole()) || message.getToolCalls() == null) {
                continue;
            }
            for (AssistantMessage.ToolCall call : message.getToolCalls()) {
                if (!wanted.contains(call.id())) {
                    continue;
                }
                Map<String, Object> params = readParams(call.arguments());
                String question = stringValue(params.get("question"));
                detail.put(call.id(), new ToolCallDetail(question, params));
            }
        }
        return detail;
    }

    private Map<String, Object> readParams(String arguments) {
        if (arguments == null || arguments.isBlank()) {
            return Map.of();
        }
        try {
            return objectMapper.readValue(
                    arguments, new TypeReference<LinkedHashMap<String, Object>>() { });
        } catch (Exception e) {
            log.debug("Skipping unreadable tool arguments: {}", e.getMessage());
            return Map.of();
        }
    }

    private String stringValue(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private record ToolCallDetail(String question, Map<String, Object> params) {
    }

    /** 用这个任务写下的工具消息重建已执行的步骤。链就是执行记录，不为了省事往任务上再抄一份。 */
    private List<AgentTaskResponse.StepResponse> readSteps(AgentState state, List<SessionMessage> history) {
        List<AgentTaskResponse.StepResponse> steps = new ArrayList<>();
        for (SessionMessage message : history) {
            if (!"tool".equals(message.getRole())
                    || !state.getTaskId().equals(message.getTaskId())) {
                continue;
            }
            AgentToolResult result = readResult(message.getContent());
            AgentTaskResponse.StepResponse step = new AgentTaskResponse.StepResponse(
                    "step-" + (steps.size() + 1),
                    result.getToolName(),
                    result.getStatus().value(),
                    result.getMessage(),
                    result.getDurationMs(),
                    result.needsUser());
            steps.add(step);
        }
        return steps;
    }

    /** 不为这些细节让查询失败：会话记录读不出来，只是少了步骤，响应照样返回。 */
    private List<SessionMessage> readHistory(AgentState state) {
        try {
            // 读整个会话：步骤反正按 taskId 挑（见 readSteps）
            return sessionManager.getHistoryFrom(state.getSessionId(), null);
        } catch (Exception e) {
            log.warn("Cannot read history for task {}", state.getTaskId(), e);
            return List.of();
        }
    }

    /** 工具消息都是 {@code StateUpdater} 写下的 JSON，小压缩换掉的也只是其中的 data。 */
    private AgentToolResult readResult(String payload) {
        try {
            return objectMapper.readValue(payload, AgentToolResult.class);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Unreadable tool entry", e);
        }
    }
}
