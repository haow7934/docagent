package com.doc.agentservice.session;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SessionManagerTest {

    private SessionMapper sessionMapper;
    private SessionMessageMapper messageMapper;
    private SessionSummaryMapper summaryMapper;
    private SessionManager sessionManager;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(SessionMapper.class);
        messageMapper = mock(SessionMessageMapper.class);
        summaryMapper = mock(SessionSummaryMapper.class);

        sessionManager = new SessionManager();
        ReflectionTestUtils.setField(sessionManager, "sessionMapper", sessionMapper);
        ReflectionTestUtils.setField(sessionManager, "messageMapper", messageMapper);
        ReflectionTestUtils.setField(sessionManager, "summaryMapper", summaryMapper);

        generatesId(7L);
        when(sessionMapper.updateLastMessage(anyString(), any(), any())).thenReturn(1);
    }

    /** 更新了 0 行就说明会话已不在，不用每次追加前单独查一次库。 */
    @Test
    void appendFailsWhenTheSessionIsGone() {
        when(sessionMapper.updateLastMessage(anyString(), any(), any())).thenReturn(0);

        assertThatThrownBy(() -> sessionManager.appendUser("session-1", "task-1", "q"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("session-1");
    }

    @Test
    void appendRecordsTheTaskThatProducedTheMessage() {
        sessionManager.appendUser("session-1", "task-9", "question");

        verify(sessionMapper).updateLastMessage("session-1", 7L, "task-9");
    }

    @Test
    void storesWhichToolAnsweredSoAssemblyNeedNotLookItUp() {
        sessionManager.appendTool("session-1", "task-1", "call-a", "document_read", "{}");

        verify(messageMapper).insert(argThatMessage(message -> {
            assertThat(message.getRole()).isEqualTo("tool");
            assertThat(message.getToolCallId()).isEqualTo("call-a");
            assertThat(message.getToolName()).isEqualTo("document_read");
        }));
    }

    /** 会话标题取第一个问题，之后的不改。 */
    @Test
    void titlesANewSessionWithItsFirstQuestionOnOneLine() {
        sessionManager.ensureSession(null, 1L, null, "  帮我总结\n这份文档  ");

        verify(sessionMapper).insert(argThatSession(session ->
                assertThat(session.getTitle()).isEqualTo("帮我总结 这份文档")));
    }

    @Test
    void leavesTheTitleOfAnExistingSessionToTheDatabase() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(1L));

        sessionManager.ensureSession("session-1", 1L, null, "后来的问题");

        verify(sessionMapper).setTitleIfAbsent("session-1", "后来的问题");
    }

    @Test
    void refusesASessionOwnedBySomeoneElse() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(2L));

        assertThatThrownBy(() -> sessionManager.ensureSession("session-1", 1L, null, null))
                .isInstanceOf(SecurityException.class);
    }

    /** 刷新页面后要显示和实时一样的推理，所以会话记录里带上它。 */
    @Test
    void historyCarriesTheReasoningOfEachReply() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(1L));
        SessionMessage thought = new SessionMessage();
        thought.setRole("assistant");
        thought.setContent("我查一下");
        thought.setReasoning("先搜资料");
        SessionMessage asked = new SessionMessage();
        asked.setRole("user");
        asked.setContent("查资料");
        when(messageMapper.selectList(any())).thenReturn(java.util.List.of(asked, thought));

        java.util.List<java.util.Map<String, Object>> history =
                sessionManager.getHistoryForUser("session-1", 1L);

        assertThat(history.get(0)).doesNotContainKey("reasoning");
        assertThat(history.get(1)).containsEntry("reasoning", "先搜资料");
    }

    @Test
    void deletingASessionTakesItsMessagesAndFoldWithIt() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(1L));

        sessionManager.deleteSession("session-1", 1L);

        verify(messageMapper).delete(any());
        verify(summaryMapper).deleteById("session-1");
        verify(sessionMapper).deleteById(eq("session-1"));
    }

    private void generatesId(long id) {
        doAnswer(call -> {
            call.<SessionMessage>getArgument(0).setId(id);
            return 1;
        }).when(messageMapper).insert(any(SessionMessage.class));
    }

    private Session session(Long ownerId) {
        Session session = new Session();
        session.setId("session-1");
        session.setUserId(ownerId);
        return session;
    }

    private SessionMessage argThatMessage(java.util.function.Consumer<SessionMessage> check) {
        return org.mockito.ArgumentMatchers.argThat(message -> {
            check.accept(message);
            return true;
        });
    }

    private Session argThatSession(java.util.function.Consumer<Session> check) {
        return org.mockito.ArgumentMatchers.argThat(session -> {
            check.accept(session);
            return true;
        });
    }
}
