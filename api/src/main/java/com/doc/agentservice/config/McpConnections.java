package com.doc.agentservice.config;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.time.Duration;

/**
 * 联网搜索和网页读取用的 MCP 连接：线上是 Tavily 的远程 MCP，也可以换成本地 stdio 启动的
 * MCP 服务，只要它提供同名的 tavily_search 和 tavily_extract。
 */
@Component
public class McpConnections {

    @Value("${ai.mcp.search.streamable-url}")
    private String searchStreamableUrl;

    @Value("${ai.mcp.search.command}")
    private String searchCommand;

    @Value("${ai.mcp.search.args}")
    private String searchArgs;

    @Value("${ai.mcp.request-timeout-seconds}")
    private long requestTimeoutSeconds;

    private McpSyncClient search;

    public synchronized McpSyncClient search() {
        if (search == null) {
            search = connect(searchTransport());
        }
        return search;
    }

    private McpClientTransport searchTransport() {
        if (!isBlank(searchStreamableUrl)) {
            String[] parts = splitUrl(searchStreamableUrl);
            return HttpClientStreamableHttpTransport.builder(parts[0])
                    .endpoint(parts[1])
                    .build();
        }
        if (!isBlank(searchCommand)) {
            return stdio(searchCommand, searchArgs);
        }
        throw new IllegalStateException(
                "联网搜索和网页读取未接入：配置 ai.mcp.search.streamable-url（Tavily 远程 MCP），"
                        + "或 ai.mcp.search.command（本地 stdio 启动的 MCP 服务）");
    }

    private StdioClientTransport stdio(String command, String args) {
        ServerParameters.Builder server = ServerParameters.builder(command);
        if (!isBlank(args)) {
            server.args(args.split(","));
        }
        return new StdioClientTransport(server.build());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    static String[] splitUrl(String url) {
        URI uri = URI.create(url.trim());
        String base = uri.getScheme() + "://" + uri.getRawAuthority();
        String endpoint = uri.getRawPath() == null || uri.getRawPath().isBlank()
                ? "/mcp"
                : uri.getRawPath();
        if (uri.getRawQuery() != null) {
            endpoint = endpoint + "?" + uri.getRawQuery();
        }
        return new String[]{base, endpoint};
    }

    public static String text(McpSchema.CallToolResult result) {
        StringBuilder joined = new StringBuilder();
        for (McpSchema.Content content : result.content()) {
            if (content instanceof McpSchema.TextContent textContent) {
                if (!joined.isEmpty()) {
                    joined.append("\n");
                }
                joined.append(textContent.text());
            }
        }
        return joined.toString();
    }

    private McpSyncClient connect(McpClientTransport transport) {
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(Duration.ofSeconds(Math.max(1, requestTimeoutSeconds)))
                .build();
        client.initialize();
        return client;
    }

    @PreDestroy
    void shutdown() {
        if (search != null) {
            try {
                search.close();
            } catch (Exception ignored) {
            }
        }
    }
}
