package com.doc.agent.tool.internal;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.service.SessionMessageService;
import com.doc.agent.tool.support.TextWindow;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 读回一次较早工具调用的完整结果。小压缩把较早的长结果在上下文里换成了摘录或占位，
 * 原文从存档列取。
 */
@Component
public class ToolResultReadTool implements AgentTool<ToolResultReadArgs> {

    @Autowired
    private SessionMessageService sessionMessageService;

    @Value("${ai.agent.document-read-max-chars}")
    private int maxChars;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("tool_result_read")
                .desc("读取一次较早工具调用的完整结果。较早的长结果在上下文中只保留开头结尾或存档编号"
                        + "（archived），用该编号读取全文。读取的是调用当时的结果，文档和网页此后可能已变更，"
                        + "修改文档前仍需先用 document_read。单次最多读取 " + maxChars + " 字，"
                        + "offset 的用法与 document_read 相同。")
                .args(ToolResultReadArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(ToolResultReadArgs args, AgentState state) {
        SessionMessage result = sessionMessageService.findToolResult(state.getSessionId(), args.id());
        if (result == null) {
            return AgentToolResult.error("tool_result_read", "当前会话中不存在调用 " + args.id() + " 的结果");
        }
        String whole = result.getArchivedContent() != null ? result.getArchivedContent() : result.getContent();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("id", args.id());
        TextWindow.of(whole, args.offset(), args.limit(), maxChars).putInto(data, "content");
        return AgentToolResult.success("tool_result_read", "已读取调用 " + args.id() + " 的结果", data);
    }
}

record ToolResultReadArgs(
        @JsonPropertyDescription("存档编号，即对应工具调用的 id") @NotBlank String id,
        @JsonPropertyDescription("起始字符位置，从 1 开始，默认 1") @Min(1) Integer offset,
        @JsonPropertyDescription("最多读取的字符数，默认读到单次上限") @Min(1) Integer limit) {

    ToolResultReadArgs {
        if (offset == null) {
            offset = 1;
        }
    }
}
