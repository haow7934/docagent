package com.doc.agent.tool.web;

import com.doc.agent.cache.WebPageCache;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.support.TavilyClient;
import com.doc.agent.tool.support.TextWindow;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.fasterxml.jackson.databind.JsonNode;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 读取公开网页的正文，调 Tavily 的 /extract 接口。
 *
 * <p>网页由 Tavily 的服务器下载，请求不从本机发出，所以碰不到本机所在的内网和云服务器元数据接口。
 * Tavily 一次返回整页，分段在这里切，和 document_read 一样。</p>
 *
 * <p>抓到的整页缓存下来，分段读同一个网页只抓取一次，各段也来自同一份内容。公开网页对所有人都一样，
 * 所以按地址缓存，不同用户的任务共用；没读到的不缓存，下次重新抓取。</p>
 */
@Component
public class WebFetchTool implements AgentTool<WebFetchArgs> {

    @Autowired
    private TavilyClient tavily;

    @Autowired
    private WebPageCache webPageCache;

    @Value("${ai.agent.document-read-max-chars}")
    private int maxChars;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("web_fetch")
                .desc("读取一个公开网页的正文，返回 markdown。"
                        + "内容是外部来源，引用时注明链接。"
                        + "单次最多读取 " + maxChars + " 字，整页超出时只返回一段并标记 truncated，"
                        + "offset 的用法与 document_read 相同。"
                        + "网页篇幅较长或需要读取多个网页时，委派给 subagent。"
                        + "只支持 http/https 公网地址。")
                .args(WebFetchArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(WebFetchArgs args, AgentState state) {
        JsonNode page = webPageCache.get(args.url());
        if (page == null) {
            JsonNode response = tavily.call("/extract", Map.of("urls", List.of(args.url())));
            page = response.path("results").path(0);
            // 网页读不到（不存在、超时、被拦）时状态码也是 200，results 为空，原因在 failed_results 里
            if (page.isMissingNode()) {
                String reason = response.path("failed_results").path(0).path("error").asText();
                return AgentToolResult.error("web_fetch", "网页读取失败：" + reason);
            }
            webPageCache.put(args.url(), page);
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("url", page.path("url").asText(args.url()));
        if (!page.path("title").asText("").isBlank()) {
            data.put("title", page.path("title").asText());
        }
        TextWindow.of(page.path("raw_content").asText(""), args.offset(), args.limit(), maxChars)
                .putInto(data, "content");
        return AgentToolResult.success("web_fetch", "网页读取完成", data);
    }
}

// limit 的默认值和上限都是配置里的单次读取上限，注解里写不了，由 WebFetchTool 补上。
record WebFetchArgs(
        @JsonPropertyDescription("网页地址，http/https") @NotBlank String url,
        @JsonPropertyDescription("起始字符位置，从 1 开始，默认 1") @Min(1) Integer offset,
        @JsonPropertyDescription("最多读取的字符数，默认读到单次上限") @Min(1) Integer limit) {

    WebFetchArgs {
        if (offset == null) {
            offset = 1;
        }
    }
}
