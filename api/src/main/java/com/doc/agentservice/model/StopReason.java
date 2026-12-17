package com.doc.agentservice.model;

/**
 * 一次运行为什么结束。所有结束方式都列在这里，要知道运行有哪些退出路径，看这一个文件就够了。
 *
 * <p>{@code code} 写进 checkpoint、返回给前端，所以是固定的字符串，改常量名不能改它。</p>
 */
public enum StopReason {

    /** 模型没要工具，这一轮就是最后一轮。它什么都没说时答复为空，也算完成。 */
    COMPLETED(AgentState.TaskStatus.SUCCEEDED, "completed"),

    /** 预算用完，不给工具的那一轮给出了回答。 */
    BUDGET_EXHAUSTED(AgentState.TaskStatus.SUCCEEDED, "budget_exhausted"),

    /** 回答写到一半到了输出长度上限，被截断了。 */
    OUTPUT_TRUNCATED(AgentState.TaskStatus.FAILED, "output_truncated"),

    /**
     * 模型的流式输出中途断开，而断开前已经有调用交出去执行了。这些调用照常记下，
     * 会话里的消息链是完整的。一个调用都没交出去时按模型调用出错算，是 {@link #RUN_FAILED}。
     */
    MODEL_STREAM_INTERRUPTED(AgentState.TaskStatus.FAILED, "model_stream_interrupted"),

    /** 同一个工具用同样的参数连续失败到了上限，模型还在发它：那次不执行，这一轮跑完就停。 */
    REPEATED_TOOL_FAILURE(AgentState.TaskStatus.FAILED, "repeated_tool_failure"),

    /** 把更早的轮次折成摘要之后，消息链还是放不进窗口。 */
    CONTEXT_EXHAUSTED(AgentState.TaskStatus.FAILED, "context_exhausted"),

    /** 模型服务不认这个 key：无效、过期，或者没有这个模型的权限（401、403）。 */
    MODEL_AUTH_FAILED(AgentState.TaskStatus.FAILED, "model_auth_failed"),

    /** 模型服务的账户余额不足（402）。 */
    MODEL_BALANCE_INSUFFICIENT(AgentState.TaskStatus.FAILED, "model_balance_insufficient"),

    /** 模型服务拒绝了请求本身：格式、参数、模型名不对，或者输入超出了模型的窗口（400、404、422）。 */
    MODEL_REQUEST_REJECTED(AgentState.TaskStatus.FAILED, "model_request_rejected"),

    /**
     * 运行中抛出的其他异常：模型服务限流、出错或连不上，SDK 重试完仍然失败；存储出错；代码缺陷。
     */
    RUN_FAILED(AgentState.TaskStatus.FAILED, "run_failed"),

    /** 同时运行的任务满了，排队的也满了，运行没有开始。 */
    QUEUE_FULL(AgentState.TaskStatus.FAILED, "queue_full"),

    /** 后端重启时运行还没结束。运行在进程里，进程没了它也就没了。 */
    INTERRUPTED(AgentState.TaskStatus.FAILED, "interrupted"),

    /** 用户取消了任务。 */
    CANCELLED(AgentState.TaskStatus.CANCELLED, "cancelled"),

    /** 用户拒绝了运行正在等的审批。 */
    APPROVAL_CANCELLED(AgentState.TaskStatus.CANCELLED, "approval_cancelled");

    private final AgentState.TaskStatus status;
    private final String code;

    StopReason(AgentState.TaskStatus status, String code) {
        this.status = status;
        this.code = code;
    }

    /** 结束后任务的状态。 */
    public AgentState.TaskStatus status() {
        return status;
    }

    /** 写进 checkpoint 的 {@code stoppedReason}。 */
    public String code() {
        return code;
    }
}
