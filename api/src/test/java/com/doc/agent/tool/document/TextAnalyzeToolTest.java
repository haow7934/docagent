package com.doc.agent.tool.document;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentStatsVO;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TextAnalyzeToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final TextAnalyzeTool tool = new TextAnalyzeTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
        ReflectionTestUtils.setField(tool, "objectMapper", new ObjectMapper());
    }

    // 统计的是已保存的正文，且以发起 run 的用户身份去读。
    @Test
    void countsTheDocumentAsTheUserWhoStartedTheRun() {
        DocumentStatsVO counts = new DocumentStatsVO();
        counts.setTotalCharacters(5);
        counts.setLines(1);
        when(documentService.getStats(eq("doc-1"), eq(7L))).thenReturn(counts);

        AgentToolResult result = tool.execute(new TextAnalyzeArgs("doc-1"), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getToolName()).isEqualTo("text_analyze");
        assertThat(result.getData())
                .containsEntry("totalCharacters", 5)
                .containsEntry("lines", 1);
    }

    @SuppressWarnings("unchecked")
    @Test
    void declaresDocumentIdAsItsOnlyParameterAndCarriesNoRisk() {
        Map<String, Object> schema = new AgentToolRegistry(List.of(tool)).modelTools(List.of("text_analyze")).get(0).parameters();

        assertThat((Map<String, Object>) schema.get("properties")).containsOnlyKeys("documentId");
        assertThat(schema).containsEntry("required", List.of("documentId"));
        assertThat(tool.definition().isRequiresApproval()).isFalse();
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("text_analyze"), "doc-1", "all", 6),
                0L);
    }
}
