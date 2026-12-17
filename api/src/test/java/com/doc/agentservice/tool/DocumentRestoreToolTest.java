package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentRestoreToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentRestoreTool tool = new DocumentRestoreTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
    }

    @Test
    void restoresTheVersionTheModelNamedAsTheUserWhoStartedTheRun() {
        when(documentService.restoreVersion(eq("doc-1"), eq(3), eq(7L)))
                .thenReturn(document("第三稿正文"));

        AgentToolResult result = tool.execute(new DocumentRestoreArgs("doc-1", 3), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData())
                .containsEntry("restoredFrom", 3)
                .containsEntry("contentLength", "第三稿正文".length());
    }

    private DocumentVO document(String content) {
        DocumentVO vo = new DocumentVO();
        vo.setId("doc-1");
        vo.setTitle("标题");
        vo.setContent(content);
        vo.setVersion(4);
        return vo;
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "回到第三版", "test-model", "system prompt",
                        List.of("document_restore"), "doc-1", "all", 6),
                0L);
    }
}
