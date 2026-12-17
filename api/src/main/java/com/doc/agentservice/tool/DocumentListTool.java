package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.dto.DocumentQueryDTO;
import com.doc.documentservice.entity.Document;
import com.doc.documentservice.service.DocumentContentService;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class DocumentListTool implements AgentTool<DocumentListArgs> {

    @Autowired
    private DocumentService documentService;

    @Autowired
    private DocumentContentService documentContentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_list")
                .desc("列出当前用户可访问的业务文档，返回 documentId 与标题，不返回正文。"
                        + "用于将用户口中的标题解析为 documentId。"
                        + "sizeBytes 是正文的 UTF-8 字节数（中文约 3 字节一个字），"
                        + "读之前据此判断代价：加起来很大就别自己读，交给 subagent。"
                        + "带 status 的文档还不能读写：processing 是上传的文件还在导入，failed 是导入失败。")
                .args(DocumentListArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentListArgs args, AgentState state) {
        String keyword = args.keyword();
        DocumentQueryDTO query = new DocumentQueryDTO();
        query.setKeyword(keyword == null || keyword.isBlank() ? null : keyword.trim());

        List<DocumentVO> found = documentService.search(query, state.getUserId());
        List<Map<String, Object>> listed = found.stream()
                .limit(args.limit())
                .map(this::describe)
                .toList();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("matched", found.size());
        data.put("returned", listed.size());
        data.put("documents", listed);
        return AgentToolResult.success("document_list",
                "文档列表查询完成: " + listed.size() + "/" + found.size(), data);
    }

    private Map<String, Object> describe(DocumentVO document) {
        Map<String, Object> described = new LinkedHashMap<>();
        described.put("documentId", document.getId());
        described.put("title", document.getTitle());
        described.put("category", document.getCategory());
        described.put("updatedAt", document.getUpdateTime());
        if (!Document.STATUS_ACTIVE.equals(document.getStatus())) {
            described.put("status", document.getStatus());
        }
        long sizeBytes = documentContentService.getContentSize(
                document.getId(), document.getBucketName());
        if (sizeBytes >= 0) {
            described.put("sizeBytes", sizeBytes);
        }
        return described;
    }
}

record DocumentListArgs(
        @JsonPropertyDescription("匹配标题或关键词，留空则列出全部") String keyword,
        @JsonPropertyDescription("最多返回几条，默认 20") @Min(1) @Max(50) Integer limit) {

    DocumentListArgs {
        if (limit == null) {
            limit = 20;
        }
    }
}
