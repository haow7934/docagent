package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.service.DocumentService;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 永久删除一篇业务文档。
 *
 * <p>危险操作：走到这里时，用户已经批准过这次调用，所以直接调文档服务，不再走确认流程。</p>
 */
@Component
public class DocumentDeleteTool implements AgentTool<DocumentDeleteArgs> {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_delete")
                .desc("永久删除指定业务文档及其文件。只有文档所有者能删。")
                .requiresApproval()
                .args(DocumentDeleteArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentDeleteArgs args, AgentState state) {
        String documentId = args.documentId();
        documentService.delete(documentId, state.getUserId());

        return AgentToolResult.success(
                "document_delete", "业务文档已永久删除: " + documentId, Map.of("documentId", documentId));
    }
}

record DocumentDeleteArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId) {
}
