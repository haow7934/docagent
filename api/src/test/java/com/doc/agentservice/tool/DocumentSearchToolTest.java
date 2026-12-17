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

class DocumentSearchToolTest {

    private static final String REPORT = """
            # 年度报告

            ## 第一章 收入

            全年收入待补充。

            ## 第二章 用户

            用户数也待补充一句。""";

    private final CollabClient collab = mock(CollabClient.class);
    private final DocumentSearchTool tool = new DocumentSearchTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "collab", collab);
    }

    /** 位置和 document_read 是同一套：从 offset 读，读到的就是命中的那段。 */
    @Test
    void givesEachMatchsPositionSectionAndText() {
        stored(REPORT);

        AgentToolResult result = search("待补充", null);

        assertThat(result.getData()).containsEntry("total", 2);
        List<Map<String, Object>> matches = matches(result);
        assertThat(matches.get(0))
                .containsEntry("heading", "## 第一章 收入")
                .containsEntry("text", "全年收入待补充。");
        assertThat(matches.get(1)).containsEntry("heading", "## 第二章 用户");
        int offset = (int) matches.get(0).get("offset");
        assertThat(REPORT.substring(offset - 1)).startsWith("待补充");
    }

    /** 列目录不另做工具：搜标题行。命中的就是标题时不再重复给 heading。 */
    @Test
    void listsTheHeadingsWhenAskedForLinesStartingWithHashes() {
        stored(REPORT);

        assertThat(matches(search("^#{1,6} ", null)))
                .extracting(match -> match.get("text"))
                .containsExactly("# 年度报告", "## 第一章 收入", "## 第二章 用户");
        assertThat(matches(search("^#{1,6} ", null))).allSatisfy(match ->
                assertThat(match).doesNotContainKey("heading"));
    }

    @Test
    void ignoresCase() {
        stored("Selected Essays");

        assertThat(search("selected", null).getData()).containsEntry("total", 1);
    }

    /** 原文只留命中前后各 40 字，不跨到别的行：一段很长时也只带回命中附近。 */
    @Test
    void keepsTheTextToTheMatchesNeighbourhoodOnItsOwnLine() {
        stored("上一行\n" + "前".repeat(100) + "待补充" + "后".repeat(100) + "\n下一行");

        assertThat(matches(search("待补充", null)).get(0))
                .containsEntry("text", "前".repeat(40) + "待补充" + "后".repeat(40));
    }

    @Test
    void neverCutsASurrogatePairInHalf() {
        stored("A" + "😀".repeat(45) + "待补充");

        assertThat(matches(search("待补充", null)).get(0))
                .containsEntry("text", "😀".repeat(40) + "待补充");
    }

    /** 一次最多带回 20 处，总数照实数；从最后一处往后接着搜，拿到剩下的。 */
    @Test
    void returnsTwentyAtATimeAndCarriesOnFromAnOffset() {
        stored("项\n".repeat(25));

        AgentToolResult first = search("项", null);
        assertThat(first.getData()).containsEntry("total", 25);
        List<Map<String, Object>> matches = matches(first);
        assertThat(matches).hasSize(20);

        int last = (int) matches.get(19).get("offset");
        AgentToolResult rest = search("项", last + 1);
        assertThat(rest.getData()).containsEntry("total", 5);
    }

    @Test
    void asksForAnotherPatternWhenThisOneDoesNotCompile() {
        stored(REPORT);

        AgentToolResult result = search("第一章(", null);

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("正则");
    }

    /** 嵌套的量词在长文本上回溯起来没完，到时限就报错，不把工具线程一直占着。 */
    @Test
    void givesUpOnAPatternThatBacktracksPastTheTimeLimit() {
        stored("a".repeat(5000) + "c");

        AgentToolResult result = search("(a+)+b", null);

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("没有搜完");
    }

    @Test
    void passesTheCollabServersRefusalStraightThrough() {
        when(collab.read(eq("doc-2"), eq(7L), anyInt(), anyInt()))
                .thenReturn(Map.of("error", "无权访问该文档，或文档不存在"));

        AgentToolResult result = tool.execute(new DocumentSearchArgs("doc-2", "待补充", null), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(result.getMessage()).contains("无权访问");
    }

    private void stored(String markdown) {
        when(collab.read(eq("doc-1"), eq(7L), anyInt(), anyInt()))
                .thenReturn(Map.of("markdown", markdown, "title", "文档"));
    }

    private AgentToolResult search(String pattern, Integer offset) {
        return tool.execute(new DocumentSearchArgs("doc-1", pattern, offset), state());
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> matches(AgentToolResult result) {
        return (List<Map<String, Object>>) result.getData().get("matches");
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "找一下待补充", "test-model", "system prompt",
                        List.of("document_search"), "doc-1", "all", 6),
                0L);
    }
}
