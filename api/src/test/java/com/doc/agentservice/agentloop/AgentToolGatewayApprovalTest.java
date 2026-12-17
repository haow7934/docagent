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

/** 要审批的工具：没批准就停下等用户，批准了就执行。 */
class AgentToolGatewayApprovalTest {

    private AgentToolGateway gateway;
    private AgentState state;

    @BeforeEach
    void setUp() {
        gateway = new AgentToolGateway();
        ReflectionTestUtils.setField(gateway, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(gateway, "maxToolResultChars", 24000);
        ReflectionTestUtils.setField(gateway, "toolRegistry",
                new AgentToolRegistry(List.of(new DestructiveTool())));

        state = AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("destructive_tool"), "doc-1", "all", 6),
                0L);
    }

    @Test
    void challengesACallNobodyApproved() {
        AgentToolResult result = call(false);

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.NEEDS_APPROVAL);
    }

    @Test
    void runsAnApprovedCall() {
        assertThat(call(true).getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
    }

    private AgentToolResult call(boolean approved) {
        return gateway.execute(
                new AssistantMessage.ToolCall("call-1", "destructive_tool", "{\"documentId\":\"doc-1\"}"),
                state, approved);
    }

    record DocumentArgs(String documentId) {
    }

    private static final class DestructiveTool implements AgentTool<DocumentArgs> {

        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.tool("destructive_tool")
                    .desc("test tool")
                    .args(DocumentArgs.class)
                    .requiresApproval()
                    .build();
        }

        @Override
        public AgentToolResult execute(DocumentArgs args, AgentState state) {
            return AgentToolResult.success("destructive_tool", "done", Map.of());
        }
    }
}
