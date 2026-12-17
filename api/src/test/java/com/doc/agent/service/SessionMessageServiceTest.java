package com.doc.agent.service;

import com.doc.agent.entity.SessionMessage;
import com.doc.agent.mapper.SessionMapper;
import com.doc.agent.mapper.SessionMessageMapper;
import com.doc.agent.mapper.SessionSummaryMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SessionMessageServiceTest {

    private SessionMapper sessionMapper;
    private SessionMessageMapper messageMapper;
    private SessionSummaryMapper summaryMapper;
    private SessionMessageService sessionMessageService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(SessionMapper.class);
        messageMapper = mock(SessionMessageMapper.class);
        summaryMapper = mock(SessionSummaryMapper.class);
        sessionMessageService = new SessionMessageService();
        ReflectionTestUtils.setField(sessionMessageService, "sessionMapper", sessionMapper);
        ReflectionTestUtils.setField(sessionMessageService, "messageMapper", messageMapper);
        ReflectionTestUtils.setField(sessionMessageService, "summaryMapper", summaryMapper);

        doAnswer(call -> {
            List<SessionMessage> messages = call.getArgument(0);
            messages.get(0).setId(7L);
            return 1;
        }).when(messageMapper).insertMessages(any());
        when(sessionMapper.updateLastMessage(anyString(), any(), any())).thenReturn(1);
    }

    // 更新了 0 行就说明会话已不在，不用每次追加前单独查一次库。
    @Test
    void appendFailsWhenTheSessionIsGone() {
        when(sessionMapper.updateLastMessage(anyString(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> sessionMessageService.appendUser("session-1", "task-1", "q"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("session-1");
    }

    @Test
    void appendRecordsTheTaskThatProducedTheMessage() {
        sessionMessageService.appendUser("session-1", "task-9", "question");

        verify(sessionMapper).updateLastMessage("session-1", 7L, "task-9");
    }

    @Test
    void missingGeneratedIdsAbortTheBatch() {
        List<SessionMessage> rows = List.of(new SessionMessage());
        doReturn(1).when(messageMapper).insertMessages(rows);
        assertThatThrownBy(() -> sessionMessageService.appendBatch(rows)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(sessionMapper);
    }

    @Test
    void deletesMessagesAndSummaryTogether() {
        sessionMessageService.deleteHistory("session-1");

        verify(messageMapper).delete(any());
        verify(summaryMapper).deleteById("session-1");
    }
}
