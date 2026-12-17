package com.doc.agentservice.model;

import com.fasterxml.jackson.annotation.JsonValue;
import lombok.Data;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 所有 Agent 工具统一的返回结果。
 */
@Data
public class AgentToolResult {

    private String toolName;
    private Status status;
    private String message;
    private long startedAt;
    private long finishedAt;
    private long durationMs;
    private Map<String, Object> data = new LinkedHashMap<>();

    /** 要用户处理的两种不写进会话记录，也不推进度事件，只在服务端内部流转。 */
    public enum Status {
        SUCCESS("success"),
        ERROR("error"),
        /** 要用户批准才执行，这次没有执行 */
        NEEDS_APPROVAL("needs_approval"),
        /** 在等用户回答（ask_user） */
        NEEDS_ANSWER("needs_answer");

        private final String value;

        Status(String value) {
            this.value = value;
        }

        @JsonValue
        public String value() {
            return value;
        }
    }

    public static AgentToolResult success(String toolName, String message, Map<String, Object> data) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus(Status.SUCCESS);
        result.setMessage(message);
        result.setData(data);
        return result;
    }

    public static AgentToolResult error(String toolName, String message) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus(Status.ERROR);
        result.setMessage(message);
        return result;
    }

    public static AgentToolResult needsApproval(String toolName) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus(Status.NEEDS_APPROVAL);
        return result;
    }

    /** 问题在调用参数里，用户的回答在续接时写成这次调用的结果。 */
    public static AgentToolResult needsAnswer(String toolName) {
        AgentToolResult result = new AgentToolResult();
        result.setToolName(toolName);
        result.setStatus(Status.NEEDS_ANSWER);
        return result;
    }

    /** 要用户审批或回答才能往下走。不叫 isXxx：那样 Jackson 会把它当字段写进结果。 */
    public boolean needsUser() {
        return status == Status.NEEDS_APPROVAL || status == Status.NEEDS_ANSWER;
    }

    /** 工具报错了。不叫 isXxx，理由同上。 */
    public boolean failed() {
        return status == Status.ERROR;
    }

    public void setData(Map<String, Object> data) {
        this.data = data != null ? new LinkedHashMap<>(data) : new LinkedHashMap<>();
    }
}
