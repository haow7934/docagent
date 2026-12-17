package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.service.DocumentService;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

// 统计文档正文的字符、中文、英文、数字、空格、标点和段落数。
@Component
public class TextAnalyzeTool implements AgentTool<TextAnalyzeArgs> {

    @Autowired
    private DocumentService documentService;

    @Autowired
    private ObjectMapper objectMapper;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("text_analyze")
                .desc("统计业务文档正文的字符、中文、英文、数字、空格、标点、段落数。")
                .args(TextAnalyzeArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(TextAnalyzeArgs args, AgentState state) {
        String documentId = args.documentId();
        Map<String, Object> stats = objectMapper.convertValue(
                documentService.getStats(documentId, state.getUserId()), new TypeReference<>() { });
        return AgentToolResult.success("text_analyze", "文本分析完成: " + documentId, stats);
    }
}

record TextAnalyzeArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId) {
}
