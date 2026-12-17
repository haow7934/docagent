package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.client.CollabClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentReadToolTest {

    private final CollabClient collab = mock(CollabClient.class);
    private final DocumentReadTool tool = new DocumentReadTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "collab", collab);
        ReflectionTestUtils.setField(tool, "maxChars", 100);
    }

    @Test
    void handsBackMarkdown() {
        stored("# 标题\n\n正文。");

        AgentToolResult result = read(new DocumentReadArgs("doc-1", null, null));

        assertThat(result.getData())
                .containsEntry("markdown", "# 标题\n\n正文。")
                .containsEntry("documentId", "doc-1")
                .containsEntry("truncated", false)
                .containsEntry("total", 9);
    }

    @Test
    void windowsByCharacterSoLaterPagesAreReachable() {
        stored("A".repeat(250));

        AgentToolResult first = read(new DocumentReadArgs("doc-1", null, null));
        assertThat(first.getData())
                .containsEntry("from", 1).containsEntry("to", 100)
                .containsEntry("total", 250).containsEntry("truncated", true);

        AgentToolResult second = read(new DocumentReadArgs("doc-1", 101, null));
        assertThat(second.getData())
                .containsEntry("from", 101).containsEntry("to", 200)
                .containsEntry("truncated", true);
        assertThat(second.getData().get("markdown").toString()).hasSize(100);

        AgentToolResult last = read(new DocumentReadArgs("doc-1", 201, null));
        assertThat(last.getData())
                .containsEntry("to", 250).containsEntry("truncated", false);
    }

    @Test
    void putsTheCursorAheadOfTheBody() {
        stored("A".repeat(250));

        assertThat(read(new DocumentReadArgs("doc-1", null, null)).getData().keySet())
                .containsSubsequence("from", "to", "total", "truncated", "markdown");
    }

    @Test
    void capsTheWindowAtItsOwnLimit() {
        stored("A".repeat(250));

        assertThat(read(new DocumentReadArgs("doc-1", null, 9999)).getData())
                .containsEntry("to", 100);
    }

    @Test
    void neverCutsASurrogatePairInHalf() {
        stored("A".repeat(99) + "𝑎" + "B".repeat(99));

        AgentToolResult result = read(new DocumentReadArgs("doc-1", null, null));

        assertThat(result.getData()).containsEntry("to", 99);
        assertThat(result.getData().get("markdown").toString()).doesNotContain("\ud835");
    }

    @Test
    void passesTheCollabServersRefusalStraightThrough() {
        when(collab.read(eq("doc-2"), eq(7L), anyInt(), anyInt()))
                .thenReturn(Map.of("error", "无权访问该文档，或文档不存在"));

        AgentToolResult result = read(new DocumentReadArgs("doc-2", null, null));

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("无权访问");
    }

    private void stored(String markdown) {
        when(collab.read(eq("doc-1"), eq(7L), anyInt(), anyInt()))
                .thenReturn(Map.of("markdown", markdown, "title", "文档"));
    }

    private AgentToolResult read(DocumentReadArgs args) {
        return tool.execute(args, state());
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "读一下文档", "test-model", "system prompt",
                        List.of("document_read"), "doc-1", "all", 6),
                0L);
    }
}
