package com.doc.agent.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

// agent_task 的一行：一个任务的 checkpoint。只在 CheckpointStore 里用。
@Data
@TableName("agent_task")
public class AgentTask {

    @TableId(type = IdType.INPUT)
    private String id;

    private String sessionId;

    // 从 state 里抄出来的状态，启动时按它找还在运行中的任务。
    private String status;

    private Long seq;

    private Long updatedAt;

    // 整份 AgentState 的 JSON。
    private String state;
}
