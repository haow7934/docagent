package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.client.CollabClient;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 读取业务文档，返回 markdown。
 *
 * <p>模型自始至终不接触 HTML：存储格式与 markdown 之间的转换发生在协同服务里。
 * 也没有行号或段号这类地址——改文档时用 {@code replace_text} 逐字引用读到的文本，
 * 引用不上就说明文档变了，这一条同时充当了定位和并发校验。</p>
 */
@Component
public class DocumentReadTool implements AgentTool<DocumentReadArgs> {

    @Autowired
    private CollabClient collab;

    @Value("${ai.agent.document-read-max-chars}")
    private int maxChars;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_read")
                .desc("读取业务文档内容，返回 markdown。要修改文档必须先读，"
                        + "replace_text 的 old 必须逐字取自这里的输出。"
                        + "一次最多读 " + maxChars + " 字，整篇装不下时只返回一段并标记 truncated，"
                        + "把 offset 设成上一次的 to 加一继续读，直到 to 等于 total。")
                .args(DocumentReadArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentReadArgs args, AgentState state) {
        Map<String, Object> view =
                collab.read(args.documentId(), state.getUserId(), 1, Integer.MAX_VALUE);
        if (view.get("error") != null) {
            return AgentToolResult.error("document_read", String.valueOf(view.get("error")));
        }

        TextWindow window = TextWindow.of(String.valueOf(view.getOrDefault("markdown", "")), args.offset(),
                args.limit() == null ? maxChars : Math.min(args.limit(), maxChars));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", args.documentId());
        data.put("title", view.get("title"));
        data.put("from", window.from());
        data.put("to", window.to());
        data.put("total", window.total());
        data.put("truncated", window.truncated());
        data.put("markdown", window.text());
        return AgentToolResult.success(
                "document_read", "业务文档读取完成: " + args.documentId(), data);
    }
}

/** limit 的默认值和上限都是配置里的单次读取上限，注解里写不了，由 DocumentReadTool 补上。 */
record DocumentReadArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId,
        @JsonPropertyDescription("起始字符位置，从 1 开始，默认 1") @Min(1) Integer offset,
        @JsonPropertyDescription("最多读取的字符数，默认读到单次上限") @Min(1) Integer limit) {

    DocumentReadArgs {
        if (offset == null) {
            offset = 1;
        }
    }
}
