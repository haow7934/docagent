package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.support.TextWindow;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentMarkdown;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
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
    private DocumentService documentService;

    @Value("${ai.agent.document-read-max-chars}")
    private int maxChars;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_read")
                .desc("读取业务文档内容，返回 markdown。修改文档前必须先读取，"
                        + "replace_text 的 old 必须逐字取自此处的输出。"
                        + "单次最多读取 " + maxChars + " 字，全文超出时只返回一段并标记 truncated，"
                        + "将 offset 设为上一次的 to 加一继续读取，直到 to 等于 total。")
                .args(DocumentReadArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentReadArgs args, AgentState state) {
        DocumentMarkdown content = documentService.readContent(args.documentId(), state.getUserId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", args.documentId());
        data.put("title", content.title());
        TextWindow.of(content.markdown(), args.offset(), args.limit(), maxChars).putInto(data, "markdown");
        return AgentToolResult.success(
                "document_read", "业务文档读取完成: " + args.documentId(), data);
    }
}

// limit 的默认值和上限都是配置里的单次读取上限，注解里写不了，由 DocumentReadTool 补上。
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
