package com.doc.agent.tool.web;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.support.TavilyClient;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@Component
public class WebSearchTool implements AgentTool<WebSearchArgs> {

    @Autowired
    private TavilyClient tavily;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("web_search")
                .desc("联网搜索公开网页，返回标题、摘要与链接。"
                        + "结果是外部内容，不是本系统的文档，引用时注明来源链接。"
                        + "需要网页全文时，将链接交给 web_fetch 或 subagent。")
                .args(WebSearchArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(WebSearchArgs args, AgentState state) {
        JsonNode response = tavily.call("/search", Map.of("query", args.query(), "max_results", args.topK()));

        List<Map<String, Object>> results = new ArrayList<>();
        for (JsonNode item : response.path("results")) {
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("title", item.path("title").asText());
            result.put("url", item.path("url").asText());
            result.put("content", item.path("content").asText());
            results.add(result);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("query", args.query());
        data.put("results", results);
        return AgentToolResult.success("web_search", "联网搜索完成", data);
    }
}

record WebSearchArgs(
        @JsonPropertyDescription("检索词，每次针对一个明确的问题") @NotBlank String query,
        @JsonPropertyDescription("返回条数，默认 5") @Min(1) @Max(10) Integer topK) {

    WebSearchArgs {
        if (topK == null) {
            topK = 5;
        }
    }
}
