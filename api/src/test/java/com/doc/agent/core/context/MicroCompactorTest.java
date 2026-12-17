package com.doc.agent.core.context;

import com.doc.agent.core.message.AssistantMessage.ToolCall;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.service.SessionMessageService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

// 小压缩按轮分三档：最近 5 轮不动，第 6 到 10 轮留首尾，更早的只留占位；短结果不动。
class MicroCompactorTest {

    private static final String LONG = result("x".repeat(400));

    private final MicroCompactor compactor = new MicroCompactor();
    private final SessionMessageService messages = mock(SessionMessageService.class);
    private final List<SessionMessage> history = new ArrayList<>();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(compactor, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(compactor, "sessionMessageService", messages);
        ReflectionTestUtils.setField(compactor, "minChars", 300);
        ReflectionTestUtils.setField(compactor, "keepRounds", 5);
        ReflectionTestUtils.setField(compactor, "excerptRounds", 10);
    }

    @Test
    void keepsTheLatestRoundsAndShrinksOlderOnesByHowOldTheyAre() {
        // 第 11 轮最早，第 1 轮最新；每轮一条模型回复加一个结果
        for (int round = 11; round >= 1; round--) {
            round(round, LONG);
        }

        compactor.compact(history);
        for (int i : List.of(1, 3, 5, 7, 9, 11)) {
            verify(messages).updateToolResult(history.get(i));
        }

        for (int round = 6; round <= 10; round++) {
            SessionMessage row = history.get(2 * (11 - round) + 1);
            assertThat(row.getContent()).contains("\"excerpt\":\"{", "……", "\"archived\":\"call-" + round + "\"",
                    "\"toolName\":\"document_read\"", "\"total\":");
            assertThat(row.getArchivedContent()).isEqualTo(LONG);
        }
        assertThat(history.get(1).getContent()).doesNotContain("excerpt").contains("\"archived\":\"call-11\"");
        compactor.compact(history);
        verifyNoMoreInteractions(messages);
    }

    @Test
    void leavesShortResultsAlone() {
        for (int round = 11; round >= 1; round--) {
            round(round, result("短"));
        }

        compactor.compact(history);
        verifyNoInteractions(messages);
    }

    // 留过首尾的，变得更早以后从存档重新生成，降成只留占位。
    @Test
    void shrinksAnExcerptToAPlaceholderOnceItGetsOlder() {
        for (int round = 11; round >= 1; round--) {
            round(round, LONG);
        }
        SessionMessage oldest = history.get(1);
        oldest.setContent("{\"data\":{\"excerpt\":\"……\",\"archived\":\"call-11\"}}");
        oldest.setArchivedContent(LONG);

        compactor.compact(history);

        assertThat(oldest.getArchivedContent()).isEqualTo(LONG);
        assertThat(oldest.getContent()).doesNotContain("excerpt");
    }

    private void round(int round, String content) {
        SessionMessage asked = new SessionMessage();
        asked.setRole("assistant");
        asked.setToolCalls(List.of(new ToolCall("call-" + round, "document_read", "{}")));
        history.add(asked);

        SessionMessage answered = new SessionMessage();
        answered.setRole("tool");
        answered.setToolCallId("call-" + round);
        answered.setContent(content);
        history.add(answered);
    }

    private static String result(String markdown) {
        return "{\"toolName\":\"document_read\",\"status\":\"success\",\"message\":\"ok\","
                + "\"data\":{\"markdown\":\"" + markdown + "\"}}";
    }
}
