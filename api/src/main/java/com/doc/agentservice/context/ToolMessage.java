package com.doc.agentservice.context;

/**
 * 一次工具调用的结果。
 *
 * @param toolCallId 它回应的那次调用的 id
 */
public record ToolMessage(String toolCallId, String content) implements ChatMessage {

    public ToolMessage {
        content = content == null ? "" : content;
    }
}
