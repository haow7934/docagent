package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.entity.DocumentVersion;
import com.doc.document.service.DocumentService;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 列出文档的历史版本，供后续调用指定版本号。
 *
 * <p>版本是文档自己的，不是存储对象的：用户说的旧版本是他编辑的那篇文档带编号的修订，恢复要放回的也是它。</p>
 */
@Component
public class DocumentVersionListTool implements AgentTool<DocumentVersionListArgs> {

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("document_version_list")
                .desc("列出业务文档的历史版本，返回版本号、修改说明和摘要，不返回正文。"
                        + "用于在恢复某一版之前确定版本号。")
                .args(DocumentVersionListArgs.class)
                .readOnly()
                .build();
    }

    /**
     * 只返回每个版本的说明，不返回正文。
     *
     * <p>每个版本都是整篇文档的副本，原样列出十个版本就是十篇文档进了消息链，而这次运行的消息裁不掉；
     * 模型选版本号也用不上正文。版本自带的摘要足以区分，读它也不用访问对象存储。</p>
     */
    @Override
    public AgentToolResult execute(DocumentVersionListArgs args, AgentState state) {
        String documentId = args.documentId();
        List<DocumentVersion> versions =
                documentService.getVersions(documentId, state.getUserId());

        List<Map<String, Object>> listed = versions.stream()
                .map(this::describe)
                .toList();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("documentId", documentId);
        data.put("versionCount", listed.size());
        data.put("versions", listed);
        return AgentToolResult.success(
                "document_version_list", "文档版本查询完成: " + documentId, data);
    }

    private Map<String, Object> describe(DocumentVersion version) {
        Map<String, Object> described = new LinkedHashMap<>();
        described.put("versionNumber", version.getVersionNumber());
        described.put("title", version.getTitle());
        described.put("changeLog", version.getChangeLog());
        described.put("createdBy", version.getCreatedBy());
        described.put("createTime", version.getCreateTime());
        described.put("summary", version.getSummary());
        return described;
    }
}

record DocumentVersionListArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId) {
}
