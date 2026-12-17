package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.client.CollabClient;
import com.doc.documentservice.service.DocumentService;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * 文档内的唯一文本替换，改动即刻广播给所有协作者。
 *
 * <p>因为投影是 markdown，结构标记本身也是文本，所以改标题级别、把段落变成列表项、
 * 增删一段，与改一句话是同一个操作，不需要各自的工具。删除就是替换成空串。</p>
 *
 * <p>{@code old} 匹配不上就是文档已经变了，替换被拒——定位和并发校验是同一件事，
 * 于是既不需要版本号也不需要段落地址。</p>
 */
@Component
public class ReplaceTextTool implements AgentTool<ReplaceTextArgs> {

    @Autowired
    private CollabClient collab;

    @Autowired
    private DocumentService documentService;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("replace_text")
                .desc("把文档里的一段文本替换成新文本，new 为空字符串就是删除。old 必须逐字取自"
                        + " document_read 或 document_search 的输出且在全文中唯一，否则会被拒绝；可以跨好几段，一次改掉或删掉一整节，"
                        + "不唯一时带上前后相邻的段落。删掉整段的文字时该段落本身也会被移除。"
                        + "结构也是文本：'## 标题'→'### 标题' 改层级，'文字'→'- 文字' 变列表项，"
                        + "new 里写 '新段落\\n\\n原文' 即在原文前插入一段。")
                .args(ReplaceTextArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(ReplaceTextArgs args, AgentState state) {
        String documentId = args.documentId();
        documentService.assertCanWrite(documentId, state.getUserId());

        Map<String, Object> result = collab.replace(
                documentId, state.getUserId(), args.old(), args.newText());
        if (result.get("error") != null) {
            return AgentToolResult.error("replace_text", String.valueOf(result.get("error")));
        }

        // 不回显原文：调用参数里已经有了，整节替换时很长，之后每轮都要重发
        return AgentToolResult.success("replace_text", "文档已更新: " + documentId,
                Map.of("documentId", documentId));
    }
}

/** 参数名 new 是 Java 关键字，字段叫 newText，发给模型和收参数时仍叫 new。 */
record ReplaceTextArgs(
        @JsonPropertyDescription("业务文档ID") @NotBlank String documentId,
        @JsonPropertyDescription("要被替换的原文，必须唯一") @NotBlank String old,
        @JsonProperty("new") @JsonPropertyDescription("替换成的新文本；空字符串就是删掉这段原文")
        @NotNull String newText) {
}
