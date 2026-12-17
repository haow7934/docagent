package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class DocumentDeleteToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentDeleteTool tool = new DocumentDeleteTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
    }

    /**
     * 以发起这次 run 的用户身份删，而不是当前线程认证成谁就是谁——两者一致，
     * 但只有前者能活着传到批量执行的工作线程上。
     */
    @Test
    void deletesTheDocumentAsTheUserWhoStartedTheRun() {
        AgentToolResult result = tool.execute(new DocumentDeleteArgs("doc-1"), state());

        verify(documentService).delete("doc-1", 7L);
        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsEntry("documentId", "doc-1");
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "删掉这篇", "test-model", "system prompt",
                        List.of("document_delete"), "doc-1", "all", 6),
                0L);
    }
}
