package com.doc.agentservice.context;

import java.util.List;

/**
 * 模型的一轮回复。
 *
 * @param reasoning 推理过程（DeepSeek 和 Qwen 的 {@code reasoning_content}），
 *                  随会话记录存下，之后的每次请求都原样传回
 * @param toolCalls 这一轮要的工具调用；没有就是空列表
 */
public record AssistantMessage(String content, String reasoning, List<ToolCall> toolCalls)
        implements ChatMessage {

    public AssistantMessage {
        content = content == null ? "" : content;
        reasoning = reasoning == null ? "" : reasoning;
        toolCalls = toolCalls == null ? List.of() : List.copyOf(toolCalls);
    }

    public AssistantMessage(String content) {
        this(content, "", List.of());
    }

    public boolean hasToolCalls() {
        return !toolCalls.isEmpty();
    }

    /**
     * 一次工具调用。
     *
     * @param id        模型给的调用 id，工具结果靠它对回这次调用
     * @param arguments 模型写的参数，原样的 JSON 字符串
     */
    public record ToolCall(String id, String name, String arguments) {
    }
}
