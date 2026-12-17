package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.dto.DocumentCreateDTO;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentVO;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 新建一篇业务文档。
 *
 * <p>产出的就是正式文档，不是附件：写完之后 document_read 读得回来，replace_text
 * 改得动，版本和协同编辑照常。</p>
 */
@Component
public class DocumentCreateTool implements AgentTool<DocumentCreateArgs> {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_create")
                .desc("新建一篇业务文档并写入正文，返回 documentId。"
                        + "用于保存生成的内容，之后可用 document_read 读取、"
                        + "replace_text 修改。修改已有文档时不要使用，否则会产生重复文档。")
                .args(DocumentCreateArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentCreateArgs args, AgentState state) {
        DocumentCreateDTO dto = new DocumentCreateDTO();
        dto.setTitle(normalizeTitle(args.title()));
        dto.setContent(args.content());
        dto.setCategory(args.category());

        DocumentVO created = documentService.create(dto, state.getUserId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("persisted", true);
        data.put("documentId", created.getId());
        data.put("title", dto.getTitle());
        data.put("contentLength", dto.getContent().length());
        return AgentToolResult.success(
                "document_create", "文档已创建: " + dto.getTitle(), data);
    }

    // 标题进的是一行文本，换行和制表符会让列表和标签页显示错位。
    private String normalizeTitle(String title) {
        String normalized = title.replaceAll("[\\r\\n\\t]", " ").trim();
        return normalized.isBlank() ? "未命名文档" : normalized;
    }
}

record DocumentCreateArgs(
        @JsonPropertyDescription("文档标题") @NotBlank String title,
        @JsonPropertyDescription("文档正文，markdown") @NotBlank String content,
        @JsonPropertyDescription("分类，默认 default") String category) {

    DocumentCreateArgs {
        if (category == null || category.isBlank()) {
            category = "default";
        }
    }
}
