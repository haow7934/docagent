package com.doc.agentservice.session;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.baomidou.mybatisplus.extension.handlers.JacksonTypeHandler;
import com.doc.agentservice.context.AssistantMessage;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.List;

@Data
@TableName(value = "agent_session_message", autoResultMap = true)
public class SessionMessage {

    @TableId(type = IdType.AUTO)
    private Long id;

    private String sessionId;

    private String taskId;

    private String role;

    /** 发给模型的内容：工具结果被小压缩过就是压缩后的样子 */
    private String content;

    /** 工具结果被小压缩之前的原文，没压缩过就是 null；tool_result_read 从这里读 */
    private String archivedContent;

    /** 助手消息的推理过程，之后的请求要原样传回模型 */
    private String reasoning;

    private String toolCallId;

    private String toolName;

    @TableField(typeHandler = JacksonTypeHandler.class)
    private List<AssistantMessage.ToolCall> toolCalls;

    private LocalDateTime createTime;
}
