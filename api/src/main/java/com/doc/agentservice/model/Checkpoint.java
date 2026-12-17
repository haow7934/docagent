package com.doc.agentservice.model;

/**
 * 一个 Agent 任务的持久化形态：冻结的 {@link AgentState}，加上存储安全写入要用的字段。
 *
 * <p>这是任务唯一的持久记录，快照就是状态。</p>
 *
 * <p>内容大小有上界：消息链留在会话记录里，不复制进来；暂停的任务在等的调用，就是最后一条
 * 助手消息里的调用减去后面已有的结果，推出来就行，不存。每轮整份重写快照全靠这一点才负担得起。</p>
 */
public record Checkpoint(
        /**
         * 每写一次加一，同时是比较并交换的版本号：写入只落在作者读到的那个版本上，
         * 中间发生的改动（取消、删除）不会被覆盖。
         */
        long seq,

        long updatedAt,

        AgentState state
) {

    public Checkpoint {
        state.validate();
        // 冻结一份：运行方还会接着改它传进来的那个对象
        state = state.copy();
    }

    /** 第一个 checkpoint，运行的头几条消息写进会话记录后写下。 */
    public static Checkpoint initial(AgentState state, long now) {
        return new Checkpoint(0L, now, state);
    }

    /** 这个任务的下一个版本，调用方已经推进过 {@code state}。 */
    public Checkpoint next(AgentState state, long now) {
        return new Checkpoint(seq + 1, now, state);
    }

    public String taskId() {
        return state.getTaskId();
    }
}
