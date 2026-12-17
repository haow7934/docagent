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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 所有工具结果的长度兜底，也管以后新加的工具。
 *
 * <p>工具结果进了消息链就一直在，之后每轮都重发，不设上限就是每轮都多付一次。</p>
 */
class AgentToolGatewayCapTest {

    private static final int CAP = 1000;

    private AgentToolGateway gateway;
    private AgentState state;
    private Map<String, Object> toolData;

    @BeforeEach
    void setUp() {
        gateway = new AgentToolGateway();
        ReflectionTestUtils.setField(gateway, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(gateway, "maxToolResultChars", CAP);

        toolData = new LinkedHashMap<>();
        ReflectionTestUtils.setField(gateway, "toolRegistry",
                new AgentToolRegistry(List.of(new StubTool())));

        state = AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("stub_tool"), null, "all", 6),
                0L);
    }

    /** 放得下的结果原样返回。 */
    @Test
    void leavesAResultThatFitsAlone() {
        toolData.put("content", "短结果");

        Map<String, Object> data = execute();

        assertThat(data).containsEntry("content", "短结果")
                .doesNotContainKey("truncated");
    }

    @Test
    void cutsASingleOversizedValueAndSaysSo() {
        toolData.put("content", "字".repeat(5000));

        Map<String, Object> data = execute();

        assertThat((String) data.get("content")).hasSizeLessThanOrEqualTo(CAP + 16);
        assertThat((String) data.get("content")).endsWith("…[truncated]");
        assertThat(data).containsEntry("truncated", true);
    }

    /**
     * 整条结果共用一份预算，不按单个值限制：二十段各在上限内还是二十倍，搜索正是一次返回二十条的工具。
     */
    @Test
    void spendsOneBudgetAcrossACollectionRatherThanCappingEachEntry() {
        List<Map<String, Object>> passages = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            passages.add(Map.of("segmentId", "seg-" + i, "content", "字".repeat(400)));
        }
        toolData.put("results", passages);

        Map<String, Object> data = execute();

        assertThat(totalChars(data)).isLessThanOrEqualTo(CAP + 64);
        assertThat(data).containsEntry("truncated", true);
    }

    /**
     * 读文档返回的那一段比这个上限小，工具量好的一段不会被再截一次。再截一次，内容的结尾变了，
     * 模型接着读用的位置却没变，中间那部分就被跳过了。
     */
    @Test
    void doesNotCutAWindowTheToolAlreadySized() {
        toolData.put("content", "字".repeat(CAP - 200));

        Map<String, Object> data = execute();

        assertThat((String) data.get("content")).doesNotContain("truncated");
        assertThat(data).doesNotContainKey("truncated");
    }

    @SuppressWarnings("unchecked")
    private int totalChars(Object value) {
        if (value instanceof String text) {
            return text.length();
        }
        if (value instanceof Map<?, ?> map) {
            return map.values().stream().mapToInt(this::totalChars).sum();
        }
        if (value instanceof List<?> list) {
            return list.stream().mapToInt(this::totalChars).sum();
        }
        return 0;
    }

    private Map<String, Object> execute() {
        AgentToolResult result = gateway.execute(
                new AssistantMessage.ToolCall("call-1", "stub_tool", "{}"),
                state, false);
        return result.getData();
    }

    record StubArgs(String content) {
    }

    private final class StubTool implements AgentTool<StubArgs> {

        @Override
        public AgentToolDefinition definition() {
            return AgentToolDefinition.tool("stub_tool")
                    .desc("test tool")
                    .args(StubArgs.class)
                    .build();
        }

        @Override
        public AgentToolResult execute(StubArgs args, AgentState state) {
            return AgentToolResult.success("stub_tool", "done", toolData);
        }
    }
}
