package com.doc.agent.vo;

import com.doc.agent.core.state.AgentState;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.util.List;
import java.util.Map;

// 接口返回的任务，由 Checkpoint 转换而来。
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class AgentTaskResponse {

    private String status;
    private String taskId;
    private String sessionId;
    private String answer;

    private List<AgentState.Artifact> artifacts;

    private Integer iterations;
    private Long promptTokens;
    /**
     * {@code promptTokens} 里命中模型服务前缀缓存的部分，是它的子集，不另外累加。
     * 两个数放在一起才看得出运行是不是在反复重发模型服务已有的消息链，这取决于链怎么组装，总数里看不出。
     */
    private Long cachedPromptTokens;
    private Long completionTokens;

    // 最近一次调模型的输入加输出，即会话的上下文现在有多大。还没调过模型时为 0。
    private Long contextTokens;
    // 上下文窗口的大小，contextTokens 接近它时会自动压缩。
    private Long contextWindow;

    private String stoppedReason;

    // 运行在等的所有调用，调用方一次就能处理完整批。只有任务在等用户时非空。
    private List<PendingResponse> pending;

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
