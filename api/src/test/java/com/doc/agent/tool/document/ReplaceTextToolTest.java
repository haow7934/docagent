package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.common.exception.BusinessException;
import com.doc.document.client.CollabClient;
import com.doc.document.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReplaceTextToolTest {

    private final CollabClient collab = mock(CollabClient.class);
    private final DocumentService documentService = mock(DocumentService.class);
    private final ReplaceTextTool tool = new ReplaceTextTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "collab", collab);
        ReflectionTestUtils.setField(tool, "documentService", documentService);
    }

    @Test
    void writesThroughTheCollabServerSoOpenEditorsSeeIt() {
        when(collab.replace("doc-1", "下滑 3%", "小幅回调 3%"))
                .thenReturn(Map.of("ok", true, "blocks", 1));

        AgentToolResult result = replace("下滑 3%", "小幅回调 3%");

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsOnlyKeys("documentId");
    }

    // 删除就是替换成空串，不用审批。
    @Test
    void deletesWhenTheNewTextIsEmpty() {
        when(collab.replace("doc-1", "- 华南区下滑 3%", ""))
                .thenReturn(Map.of("ok", true, "removed", true));

        assertThat(replace("- 华南区下滑 3%", "").getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(tool.definition().isRequiresApproval()).isFalse();
    }

    // 协同服务只认密钥、不查用户权限，写权限要在调它之前查。
    @Test
    void checksWriteAccessBeforeTouchingTheDocument() {
        doThrow(new BusinessException("无权修改该文档"))
                .when(documentService).assertCanWrite(eq("doc-1"), eq(7L));

        assertThatThrownBy(() -> replace("下滑 3%", "小幅回调 3%"))
                .isInstanceOf(BusinessException.class);
        verify(collab, never()).replace(anyString(), anyString(), anyString());
    }

    // old 匹配不上就是文档变了，拒绝原样交给模型，让它重读。
    @Test
    void surfacesAStaleMatchAsAToolError() {
        when(collab.replace(any(), any(), any()))
                .thenReturn(Map.of("error", "未找到该段文本，文档可能已被修改，请重新读取"));

        AgentToolResult result = replace("已经不在了", "新文本");

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("重新读取");
    }

    @Test
    void surfacesAnAmbiguousMatchAsAToolError() {
        when(collab.replace(any(), any(), any()))
                .thenReturn(Map.of("error", "该段文本出现 5 次，请包含前后相邻的文字以确保唯一"));

        assertThat(replace("季度", "月度").getMessage()).contains("前后相邻的文字");
    }

    private AgentToolResult replace(String oldText, String newText) {
        return tool.execute(new ReplaceTextArgs("doc-1", oldText, newText), state());
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "改个错别字", "test-model", "system prompt",
                        List.of("replace_text"), "doc-1", "all", 6),
                0L);
    }
}
