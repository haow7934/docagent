package com.doc.agent.tool.web;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.support.TavilyClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WebSearchToolTest {

    private final TavilyClient tavily = mock(TavilyClient.class);
    private final WebSearchTool tool = new WebSearchTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "tavily", tavily);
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

    // 只留标题、链接和摘要，Tavily 返回的评分、编号这些对模型没用。
    @Test
    void returnsTitleUrlAndSummaryOfEachResult() throws Exception {
        when(tavily.call("/search", Map.of("query", "spring ai 版本", "max_results", 3)))
                .thenReturn(new ObjectMapper().readTree("""
                        {"query": "spring ai 版本", "results": [
                          {"title": "发布说明", "url": "https://example.com/a", "content": "1.0 已发布",
                           "score": 0.84, "raw_content": null, "id": "3bb725-00"}
                        ], "response_time": 0.8}
                        """));

        AgentToolResult result = tool.execute(new WebSearchArgs("spring ai 版本", 3), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsEntry("results", List.of(
                Map.of("title", "发布说明", "url", "https://example.com/a", "content", "1.0 已发布")));
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("web_search"), "doc-1", "all", 6),
                0L);
    }
}
