package com.doc.agentservice.model;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.List;
import java.util.Map;

/** 接口返回的任务，由 {@link Checkpoint} 转换而来。 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AgentTaskResponse {

    private String status;
    private String taskId;
    private String sessionId;
    private String task;
    private String documentId;
    private String answer;
    private Long userId;

    /**
     * 运行实际做了什么，按顺序。从会话记录读回来，不存在任务上，要多读一次，所以只在查单个任务时才填。
     */
    private List<StepResponse> steps;
    private List<AgentState.Artifact> artifacts;
    private List<String> availableTools;

    private Integer iterations;
    private Integer toolCallCount;
    private Long promptTokens;
    /**
     * {@code promptTokens} 里命中模型服务前缀缓存的部分，是它的子集，不另外累加。
     * 两个数放在一起才看得出运行是不是在反复重发模型服务已有的消息链，这取决于链怎么组装，总数里看不出。
     */
    private Long cachedPromptTokens;
    private Long completionTokens;

    private String stoppedReason;
    private Long durationMs;
    private Long cancelledAt;
    private Long savedAt;

    /**
     * 运行在等的所有调用，调用方一次就能处理完整批。只有任务在等用户时非空。
     */
    private List<PendingResponse> pending;

    private String currentStatus;
    private Long retryAfterMs;

    /** 一次执行过的工具调用，按运行执行的顺序排。 */
    public record StepResponse(
            String id,
            String toolName,
            String status,
            String message,
            Long durationMs,
            boolean requiresApproval) {
    }

    /**
     * 运行要用户处理的一件事。
     *
     * @param kind     {@code APPROVAL} 或 {@code ASK_USER}
     * @param question 从提问的那次调用读回来；运行不存问题文本，链上已经有了
     */
    public record PendingResponse(
            String kind,
            String toolCallId,
            String toolName,
            String question,
            Map<String, Object> params) {
    }
}
