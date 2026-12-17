package com.doc.agentservice.task;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

/** {@code agent_task} 的一行：一个任务的 checkpoint。只在 {@link CheckpointStore} 里用。 */
@Data
@TableName("agent_task")
public class AgentTask {

    @TableId(type = IdType.INPUT)
    private String id;

    private String sessionId;

    /** 从 {@code state} 里抄出来的状态，启动时按它找还在运行中的任务。 */
    private String status;

    private Long seq;

    private Long updatedAt;

    /** 整份 {@code AgentState} 的 JSON。 */
    private String state;
}
