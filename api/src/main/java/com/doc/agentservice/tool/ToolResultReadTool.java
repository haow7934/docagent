package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.session.SessionMessage;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 读回一次较早工具调用的完整结果。小压缩把较早的长结果在上下文里换成了摘录或占位，
 * 原文存在会话记录的存档列里。
 */
@Component
public class ToolResultReadTool implements AgentTool<ToolResultReadArgs> {

    @Autowired
    private SessionManager sessionManager;

    @Value("${ai.agent.document-read-max-chars}")
    private int maxChars;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("tool_result_read")
                .desc("读回一次较早工具调用的完整结果。较早的长结果在上下文里只留开头结尾或只留存档编号"
                        + "（archived），用这个编号读全文。读到的是当时的结果：文档和网页后来可能改了，"
                        + "要改文档还是先用 document_read。一次最多读 " + maxChars + " 字，"
                        + "用法同 document_read 的 offset。")
                .args(ToolResultReadArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(ToolResultReadArgs args, AgentState state) {
        SessionMessage result = sessionManager.findToolResult(state.getSessionId(), args.id());
        if (result == null) {
            return AgentToolResult.error("tool_result_read", "这个会话里没有调用 " + args.id() + " 的结果");
        }
        String whole = result.getArchivedContent() != null ? result.getArchivedContent() : result.getContent();
        TextWindow window = TextWindow.of(whole, args.offset(),
                args.limit() == null ? maxChars : Math.min(args.limit(), maxChars));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", args.id());
        data.put("from", window.from());
        data.put("to", window.to());
        data.put("total", window.total());
        data.put("truncated", window.truncated());
        data.put("content", window.text());
        return AgentToolResult.success("tool_result_read", "已读回调用 " + args.id() + " 的结果", data);
    }
}

record ToolResultReadArgs(
        @JsonPropertyDescription("存档编号，也就是那次工具调用的 id") @NotBlank String id,
        @JsonPropertyDescription("起始字符位置，从 1 开始，默认 1") @Min(1) Integer offset,
        @JsonPropertyDescription("最多读取的字符数，默认读到单次上限") @Min(1) Integer limit) {

    ToolResultReadArgs {
        if (offset == null) {
            offset = 1;
        }
    }
}
