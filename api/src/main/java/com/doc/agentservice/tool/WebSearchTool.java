package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.config.McpConnections;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class WebSearchTool implements AgentTool<WebSearchArgs> {

    @Autowired
    private McpConnections connections;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("web_search")
                .desc("联网搜索公开网页，返回标题、摘要与链接。"
                        + "结果是外部内容，不是本系统的文档，引用时注明来源链接。"
                        + "需要看某个网页的全文时，把链接交给 web_fetch 或 subagent。")
                .args(WebSearchArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(WebSearchArgs args, AgentState state) {
        String query = args.query();
        int topK = args.topK();
        McpSchema.CallToolResult result;
        try {
            result = connections.search().callTool(new McpSchema.CallToolRequest(
                    "tavily_search", Map.of("query", query, "max_results", topK)));
        } catch (IllegalStateException e) {
            return AgentToolResult.error("web_search", e.getMessage());
        } catch (Exception e) {
            return AgentToolResult.error("web_search", "联网搜索不可用：" + e.getMessage());
        }
        String text = McpConnections.text(result);
        if (Boolean.TRUE.equals(result.isError())) {
            return AgentToolResult.error("web_search", "联网搜索失败：" + text);
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("query", query);
        data.put("results", text);
        return AgentToolResult.success("web_search", "联网搜索完成", data);
    }
}

record WebSearchArgs(
        @JsonPropertyDescription("检索词，一次问一个明确的问题") @NotBlank String query,
        @JsonPropertyDescription("返回条数，默认 5") @Min(1) @Max(10) Integer topK) {

    WebSearchArgs {
        if (topK == null) {
            topK = 5;
        }
    }
}
