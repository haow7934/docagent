package com.doc.agentservice.context;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.session.SessionMessage;
import com.doc.agentservice.session.SessionSummaryMapper;
import com.doc.agentservice.context.AssistantMessage.ToolCall;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 小压缩按轮分三档：最近 5 轮不动，第 6 到 10 轮留首尾，更早的只留占位；短结果不动。 */
class MicroCompactorTest {

    private static final String LONG = result("x".repeat(400));

    private final SessionManager sessionManager = mock(SessionManager.class);
    private final MicroCompactor compactor = new MicroCompactor();
    private final List<SessionMessage> history = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(compactor, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(compactor, "summaryMapper", mock(SessionSummaryMapper.class));
        ReflectionTestUtils.setField(compactor, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(compactor, "minChars", 300);
        ReflectionTestUtils.setField(compactor, "keepRounds", 5);
        ReflectionTestUtils.setField(compactor, "excerptRounds", 10);
        when(sessionManager.getHistoryFrom(eq("session-1"), any())).thenReturn(history);
    }

    @Test
    void keepsTheLatestRoundsAndShrinksOlderOnesByHowOldTheyAre() {
        // 第 11 轮最早，第 1 轮最新；每轮一条模型回复加一个结果，结果的 id 是 100 + 轮次
        for (int round = 11; round >= 1; round--) {
            round(round, LONG);
        }

        compactor.compact(state());

        for (int round = 1; round <= 5; round++) {
            verify(sessionManager, never()).compactToolResult(eq(100L + round), anyString(), anyString());
        }
        for (int round = 6; round <= 10; round++) {
            assertThat(compactedContent(100L + round)).contains("\"excerpt\":\"{").contains("……")
                    .contains("\"archived\":\"call-" + round + "\"");
        }
        assertThat(compactedContent(111L)).doesNotContain("excerpt").contains("\"archived\":\"call-11\"");
    }

    /** 外壳不动，只换 data；原文原样存进存档列。 */
    @Test
    void keepsTheEnvelopeAndArchivesTheOriginal() {
        for (int round = 6; round >= 1; round--) {
            round(round, LONG);
        }

        compactor.compact(state());

        ArgumentCaptor<String> archived = ArgumentCaptor.forClass(String.class);
        verify(sessionManager).compactToolResult(eq(106L), anyString(), archived.capture());
        assertThat(archived.getValue()).isEqualTo(LONG);
        assertThat(compactedContent(106L)).contains("\"toolName\":\"document_read\"").contains("\"total\":");
    }

    @Test
    void leavesShortResultsAlone() {
        for (int round = 11; round >= 1; round--) {
            round(round, result("短"));
        }

        compactor.compact(state());

        verify(sessionManager, never()).compactToolResult(anyLong(), anyString(), anyString());
    }

    /** 留过首尾的，变得更早以后从存档重新生成，降成只留占位。 */
    @Test
    void shrinksAnExcerptToAPlaceholderOnceItGetsOlder() {
        for (int round = 11; round >= 1; round--) {
            round(round, LONG);
        }
        SessionMessage oldest = history.get(1);
        oldest.setContent("{\"data\":{\"excerpt\":\"……\",\"archived\":\"call-11\"}}");
        oldest.setArchivedContent(LONG);

        compactor.compact(state());

        ArgumentCaptor<String> archived = ArgumentCaptor.forClass(String.class);
        verify(sessionManager).compactToolResult(eq(111L), anyString(), archived.capture());
        assertThat(archived.getValue()).isEqualTo(LONG);
        assertThat(compactedContent(111L)).doesNotContain("excerpt");
    }

    /** 已经是这一档的样子就不再写库。 */
    @Test
    void doesNotRewriteAResultThatIsAlreadyInItsTier() {
        for (int round = 11; round >= 1; round--) {
            round(round, LONG);
        }
        compactor.compact(state());
        String placeholder = compactedContent(111L);

        SessionMessage oldest = history.get(1);
        oldest.setContent(placeholder);
        oldest.setArchivedContent(LONG);
        compactor.compact(state());

        verify(sessionManager).compactToolResult(eq(111L), anyString(), anyString());
    }

    private void round(int round, String content) {
        SessionMessage asked = row(round, "assistant");
        asked.setToolCalls(List.of(new ToolCall("call-" + round, "document_read", "{}")));
        history.add(asked);

        SessionMessage answered = row(100L + round, "tool");
        answered.setToolCallId("call-" + round);
        answered.setContent(content);
        history.add(answered);
    }

    private String compactedContent(long messageId) {
        ArgumentCaptor<String> content = ArgumentCaptor.forClass(String.class);
        verify(sessionManager).compactToolResult(eq(messageId), content.capture(), anyString());
        return content.getValue();
    }

    private static String result(String markdown) {
        return "{\"toolName\":\"document_read\",\"status\":\"success\",\"message\":\"ok\","
                + "\"data\":{\"markdown\":\"" + markdown + "\"}}";
    }

    private SessionMessage row(long id, String role) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setSessionId("session-1");
        message.setTaskId("task-1");
        message.setRole(role);
        return message;
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "goal", "test-model", "system prompt", List.of("document_read"), null, "all", 6), 0L);
    }
}
