package com.doc.agent.tool.web;

import com.doc.agent.cache.WebPageCache;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.support.TavilyClient;
import com.doc.common.redis.RedisUtils;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WebFetchToolTest {

    private static final String URL = "https://example.com/post";

    private final TavilyClient tavily = mock(TavilyClient.class);
    private final RedisUtils redisUtils = mock(RedisUtils.class);
    private final WebFetchTool tool = new WebFetchTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "tavily", tavily);
        ReflectionTestUtils.setField(tool, "webPageCache", new WebPageCache(redisUtils));
        ReflectionTestUtils.setField(tool, "maxChars", 8);
    }

    @SuppressWarnings("unchecked")
    @Test
    void declaresUrlAndPagingParamsAndCarriesNoRisk() {
        Map<String, Object> schema = new AgentToolRegistry(List.of(tool)).modelTools(List.of("web_fetch")).get(0).parameters();

        assertThat((Map<String, Object>) schema.get("properties"))
                .containsOnlyKeys("url", "offset", "limit");
        assertThat(schema).containsEntry("required", List.of("url"));
        assertThat(tool.definition().isRequiresApproval()).isFalse();
    }

    // 网页交给 Tavily 下载，本机不发请求；整页超出单次上限时分段返回，和 document_read 一样。
    @Test
    void asksTavilyForThePageAndReturnsItInPieces() throws Exception {
        extracts(page("0123456789abcdefghij"));

        Map<String, Object> first = fetch(null).getData();
        Map<String, Object> last = fetch(17).getData();

        assertThat(first)
                .containsEntry("title", "示例")
                .containsEntry("content", "01234567")
                .containsEntry("from", 1).containsEntry("to", 8)
                .containsEntry("total", 20).containsEntry("truncated", true);
        assertThat(last).containsEntry("content", "ghij").containsEntry("truncated", false);
    }

    // 分段读同一个网页只抓取一次：第一次抓到的整页缓存下来，后面几段从缓存里取。
    @Test
    void laterPiecesComeFromTheCachedPage() throws Exception {
        extracts(page("0123456789abcdefghij"));

        fetch(null);
        ArgumentCaptor<JsonNode> cached = ArgumentCaptor.forClass(JsonNode.class);
        verify(redisUtils).set(eq("web-page:" + URL), cached.capture(), eq(Duration.ofMinutes(30)));
        when(redisUtils.get("web-page:" + URL, JsonNode.class)).thenReturn(cached.getValue());
        Map<String, Object> second = fetch(9).getData();

        assertThat(second).containsEntry("content", "89abcdef").containsEntry("title", "示例");
        verify(tavily, times(1)).call(any(), any());
    }

    // 网页读不到时 Tavily 也返回 200：results 为空，原因在 failed_results 里。
    @Test
    void pagesTavilyCouldNotReadAreErrors() throws Exception {
        extracts("{\"results\":[],\"failed_results\":[{\"url\":\"" + URL + "\",\"error\":\"404 page not found\"}]}");

        AgentToolResult result = fetch(null);

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).isEqualTo("网页读取失败：404 page not found");
        // 没读到的不缓存，下次读还会重新抓取
        verify(redisUtils, never()).set(any(), any(), any());
    }

    private void extracts(String body) throws Exception {
        when(tavily.call("/extract", Map.of("urls", List.of(URL)))).thenReturn(new ObjectMapper().readTree(body));
    }

    private String page(String content) {
        return "{\"results\":[{\"url\":\"" + URL + "\",\"title\":\"示例\",\"raw_content\":\""
                + content + "\",\"images\":[]}],\"failed_results\":[]}";
    }

    private AgentToolResult fetch(Integer offset) {
        return tool.execute(new WebFetchArgs(URL, offset, null), AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("web_fetch"), "doc-1", "all", 6),
                0L));
    }
}
