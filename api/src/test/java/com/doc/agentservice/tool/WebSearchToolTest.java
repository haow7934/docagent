package com.doc.agentservice.tool;

import com.doc.agentservice.config.McpConnections;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebSearchToolTest {

    private final McpConnections connections = mock(McpConnections.class);
    private final McpSyncClient client = mock(McpSyncClient.class);
    private final WebSearchTool tool = new WebSearchTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "connections", connections);
    }

    @SuppressWarnings("unchecked")
    @Test
    void declaresQueryAndTopKAndCarriesNoRisk() {
        Map<String, Object> schema = new AgentToolRegistry(List.of(tool)).modelTools(List.of("web_search")).get(0).parameters();

        Map<String, Map<String, Object>> properties = (Map<String, Map<String, Object>>) schema.get("properties");
        assertThat(properties).containsOnlyKeys("query", "topK");
        assertThat(schema).containsEntry("required", List.of("query"));
        assertThat(properties.get("topK").get("minimum")).hasToString("1");
        assertThat(properties.get("topK").get("maximum")).hasToString("10");
        assertThat(new WebSearchArgs("q", null).topK()).isEqualTo(5);

        assertThat(tool.definition().isRequiresApproval()).isFalse();
    }

    @Test
    void forwardsTheQueryToTheRemoteToolAndReturnsItsText() {
        when(connections.search()).thenReturn(client);
        when(client.callTool(any())).thenReturn(result("第一条结果", false));

        AgentToolResult result = tool.execute(new WebSearchArgs("spring ai 版本", 3), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsEntry("results", "第一条结果");

        ArgumentCaptor<McpSchema.CallToolRequest> request =
                ArgumentCaptor.forClass(McpSchema.CallToolRequest.class);
        verify(client).callTool(request.capture());
        assertThat(request.getValue().name()).isEqualTo("tavily_search");
        assertThat(request.getValue().arguments())
                .containsEntry("query", "spring ai 版本")
                .containsEntry("max_results", 3);
    }

    @Test
    void reportsAServerSideFailureAsAnErrorResult() {
        when(connections.search()).thenReturn(client);
        when(client.callTool(any())).thenReturn(result("上游超时", true));

        AgentToolResult result = tool.execute(new WebSearchArgs("q", null), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("上游超时");
    }

    @Test
    void tellsTheModelWhenSearchIsNotConfigured() {
        when(connections.search()).thenThrow(
                new IllegalStateException("联网搜索未接入：需要配置 ai.mcp.search.url"));

        AgentToolResult result = tool.execute(new WebSearchArgs("q", null), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("未接入");
    }

    private McpSchema.CallToolResult result(String text, boolean error) {
        return new McpSchema.CallToolResult(List.of(new McpSchema.TextContent(text)), error);
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("web_search"), "doc-1", "all", 6),
                0L);
    }
}
