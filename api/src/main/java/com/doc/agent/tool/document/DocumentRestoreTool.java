package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentVO;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把文档恢复到某个历史版本。
 *
 * <p>文档服务覆盖前会把当前内容存成新版本，但仍然要审批：内容能找回，可这是 Agent 自己决定替换整篇文档，
 * 所有正在看的人都受影响，该由用户确认，确认也只是点一下。</p>
 */
@Component
public class DocumentRestoreTool implements AgentTool<DocumentRestoreArgs> {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_restore")
                .desc("将业务文档恢复到指定历史版本。"
                        + "版本号来自 document_version_list，不要猜测。")
                .requiresApproval()
                .args(DocumentRestoreArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(DocumentRestoreArgs args, AgentState state) {
        String documentId = args.documentId();
        int versionNumber = args.versionNumber();
        DocumentVO restored = documentService.restoreVersion(
                documentId, versionNumber, state.getUserId());

        String content = restored.getContent() == null ? "" : restored.getContent();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", restored.getId());
        data.put("restoredFrom", versionNumber);
        data.put("documentVersion", restored.getVersion());
        data.put("documentTitle", restored.getTitle());
        data.put("contentLength", content.length());
        return AgentToolResult.success("document_restore",
                "文档已恢复到版本 " + versionNumber, data);
    }
}

record DocumentRestoreArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId,
        @JsonPropertyDescription("目标版本号，来自 document_version_list")
        @NotNull @Min(1) @Max(100000) Integer versionNumber) {
}
