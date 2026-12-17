package com.doc.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.tool.AgentTool;
import com.doc.agentservice.tool.AgentToolDefinition;
import com.doc.agentservice.tool.AgentToolRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.doc.agentservice.context.AssistantMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentToolGatewayScopeTest {

    private AgentToolGateway gateway;

    @BeforeEach
    void setUp() {
        gateway = new AgentToolGateway();
        ReflectionTestUtils.setField(gateway, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(gateway, "maxToolResultChars", 24000);
        ReflectionTestUtils.setField(gateway, "toolRegistry",
                new AgentToolRegistry(List.of(new ScopedTool(), new UnscopedTool())));
    }

    @Test
    void allowsAnyDocumentUnderAll() {
        assertThat(call(state("all", "doc-1"), "scoped_tool", "doc-9").getStatus())
                .isEqualTo(AgentToolResult.Status.SUCCESS);
    }

    @Test
    void refusesOtherDocumentsUnderCurrent() {
        assertThat(call(state("current", "doc-1"), "scoped_tool", "doc-1").getStatus())
                .isEqualTo(AgentToolResult.Status.SUCCESS);

        AgentToolResult refused =
                call(state("current", "doc-1"), "scoped_tool", "doc-9");
        assertThat(refused.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(refused.getMessage()).contains("doc-9").contains("doc-1");
    }

    @Test
    void allowsCallsWithoutDocumentId() {
        assertThat(call(state("current", "doc-1"), "unscoped_tool", null).getStatus())
                .isEqualTo(AgentToolResult.Status.SUCCESS);
    }

    @Test
    void rejectsCurrentWithoutDocumentId() {
        assertThatThrownBy(() -> state("current", null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("workspace current");
    }

    @Test
    void rejectsUnknownWorkspace() {
        assertThatThrownBy(() -> state("mine", "doc-1"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("all or current");
    }

    private AgentState state(String workspace, String documentId) {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("scoped_tool", "unscoped_tool"),
                        documentId, workspace, 6),
                0L);
    }

    private AgentToolResult call(AgentState state, String toolName, String documentId) {
        String arguments = documentId == null
                ? "{\"query\":\"缓存\"}"
                : "{\"documentId\":\"" + documentId + "\"}";
        return gateway.execute(
                new AssistantMessage.ToolCall("call-1", toolName, arguments),
                state, false);
    }

    record DocumentArgs(String documentId) {
    }

    record QueryArgs(String query) {
    }

    private static final class ScopedTool implements AgentTool<DocumentArgs> {

        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.tool("scoped_tool")
                    .desc("test tool")
                    .args(DocumentArgs.class)
                    .build();
        }

        @Override
        public AgentToolResult execute(DocumentArgs args, AgentState state) {
            return AgentToolResult.success("scoped_tool", "done", Map.of());
        }
    }

    private static final class UnscopedTool implements AgentTool<QueryArgs> {

        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.tool("unscoped_tool")
                    .desc("test tool")
                    .args(QueryArgs.class)
                    .build();
        }

        @Override
        public AgentToolResult execute(QueryArgs args, AgentState state) {
            return AgentToolResult.success("unscoped_tool", "done", Map.of());
        }
    }
}
