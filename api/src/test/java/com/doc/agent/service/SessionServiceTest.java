package com.doc.agent.service;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.entity.Session;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.mapper.SessionMapper;
import com.doc.agent.store.CheckpointStore;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class SessionServiceTest {

    private SessionMapper sessionMapper;
    private SessionMessageService sessionMessageService;
    private DocumentService documentService;
    private CheckpointStore checkpointStore;
    private SessionService sessionService;

    @BeforeEach
    void setUp() {
        sessionMapper = mock(SessionMapper.class);
        sessionMessageService = mock(SessionMessageService.class);

        documentService = mock(DocumentService.class);
        checkpointStore = mock(CheckpointStore.class);
        sessionService = new SessionService();
        ReflectionTestUtils.setField(sessionService, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(sessionService, "documentService", documentService);
        ReflectionTestUtils.setField(sessionService, "checkpointStore", checkpointStore);
        ReflectionTestUtils.setField(sessionService, "sessionMapper", sessionMapper);
    }

    // 会话标题取第一个问题，之后的不改。
    @Test
    void titlesANewSessionWithItsFirstQuestionOnOneLine() {
        sessionService.getOrCreateSession(null, 1L, null, "  帮我总结\n这份文档  ");

        verify(sessionMapper).insert(argThatSession(session ->
                assertThat(session.getTitle()).isEqualTo("帮我总结 这份文档")));
    }

    @Test
    void leavesTheQuotedPassageOutOfTheTitle() {
        sessionService.getOrCreateSession(null, 1L, null, "改短一点\n\n<quote>\nheading: 部署步骤\n选中的原文\n</quote>");

        verify(sessionMapper).insert(argThatSession(session ->
                assertThat(session.getTitle()).isEqualTo("改短一点")));
    }

    @Test
    void reusesAnExistingSessionWithoutInsertingAnother() {
        Session existing = session(1L);
        existing.setTitle("第一条提问");
        when(sessionMapper.selectOne(any())).thenReturn(existing);

        Session reused = sessionService.getOrCreateSession("session-1", 1L, null, "后来的问题");

        assertThat(reused).isSameAs(existing);
        verify(sessionMapper, never()).insert(any(Session.class));
        verify(sessionMapper, never()).setTitleIfAbsent(any(), any());
    }

    @Test
    void fillsInTheTitleOfAnUntitledSession() {
        when(sessionMapper.selectOne(any())).thenReturn(session(1L));

        sessionService.getOrCreateSession("session-1", 1L, null, "后来的问题");

        verify(sessionMapper).setTitleIfAbsent("session-1", "后来的问题");
    }

    @Test
    void doesNotRecreateADeletedSessionFromAStaleId() {
        assertThatThrownBy(() -> sessionService.getOrCreateSession("deleted", 1L, null, "继续"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("会话不存在").hasMessageContaining("新会话");
        verify(sessionMapper, never()).insert(any(Session.class));
    }

    @Test
    void linksANewSessionToTheOpenDocument() {
        String id = sessionService.getOrCreateSession(null, 1L, "doc-1", "问题").getId();
        assertThat(id).isNotBlank();
        verify(sessionMapper).insert(argThatSession(session ->
                assertThat(session.getDocumentId()).isEqualTo("doc-1")));
    }

    @Test
    void changesTheLinkedDocumentOfTheUsersOwnSessionOnly() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(1L));

        sessionService.linkDocument("session-1", 1L, "doc-1");

        verify(sessionMapper).setDocument("session-1", "doc-1");
        assertThatThrownBy(() -> sessionService.linkDocument("session-1", 2L, "doc-2"))
                .isInstanceOf(SecurityException.class);
        verify(sessionMapper, never()).setDocument("session-1", "doc-2");
    }

    // 文档删掉之后，会话还列得出来，只是没有关联的文档了。
    @Test
    void listsSessionsOfADeletedDocumentWithoutTheDocument() {
        Session kept = session(1L);
        kept.setDocumentId("doc-1");
        Session orphan = session(1L);
        orphan.setDocumentId("doc-deleted");
        when(sessionMapper.selectList(any())).thenReturn(List.of(kept, orphan));

        DocumentVO visible = new DocumentVO();
        visible.setId("doc-1");
        when(documentService.getByUserId(1L)).thenReturn(List.of(visible));

        List<Map<String, Object>> sessions = sessionService.listSessions(1L);

        assertThat(sessions.get(0)).containsEntry("documentId", "doc-1");
        assertThat(sessions.get(1)).doesNotContainKey("documentId");
    }

    @Test
    void refusesASessionOwnedBySomeoneElse() {
        when(sessionMapper.selectOne(any())).thenReturn(session(2L));

        assertThatThrownBy(() -> sessionService.getOrCreateSession("session-1", 1L, null, null))
                .isInstanceOf(SecurityException.class);
    }

    // 刷新页面后要显示和实时一样的推理，所以会话记录里带上它。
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
        when(sessionMessageService.getHistoryAfter("session-1", null)).thenReturn(List.of(asked, thought));

        List<Map<String, Object>> history =
                sessionService.getHistoryForUser("session-1", 1L);

        assertThat(history.get(0)).doesNotContainKey("reasoning");
        assertThat(history.get(1)).containsEntry("reasoning", "先搜资料");
    }

    // 任务正在跑：这次运行写下的由进度流补发，历史里不返回；停下以后全部返回。
    @Test
    void historyLeavesOutTheRunInProgress() {
        Session session = session(1L);
        session.setLastTaskId("task-1");
        when(sessionMapper.selectById("session-1")).thenReturn(session);
        when(sessionMessageService.getHistoryAfter("session-1", null))
                .thenReturn(List.of(message(1L, "问题"), message(2L, "这次运行写下的")));
        AgentState state = AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "问题", "test-model", "system", List.of(), null, "all", 5), 0L);
        state.claimRun("key", 1L);
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state, 0L));

        assertThat(sessionService.getHistoryForUser("session-1", 1L))
                .extracting(item -> item.get("content")).containsExactly("问题");

        state.finish(StopReason.COMPLETED);
        when(checkpointStore.load("task-1")).thenReturn(Checkpoint.initial(state, 0L));
        assertThat(sessionService.getHistoryForUser("session-1", 1L)).hasSize(2);
    }

    private SessionMessage message(long id, String content) {
        SessionMessage message = new SessionMessage();
        message.setId(id);
        message.setRole("assistant");
        message.setContent(content);
        return message;
    }

    @Test
    void deletingASessionRemovesItsMessagesSummaryAndTasks() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(1L));

        sessionService.deleteSession("session-1", 1L);

        verify(sessionMessageService).deleteHistory("session-1");
        verify(sessionMapper).deleteById(eq("session-1"));
        verify(checkpointStore).deleteBySession("session-1");
    }

    @Test
    void cannotDeleteAnotherUsersSessionOrTasks() {
        when(sessionMapper.selectById("session-1")).thenReturn(session(2L));

        assertThatThrownBy(() -> sessionService.deleteSession("session-1", 1L))
                .isInstanceOf(SecurityException.class);

        verify(sessionMapper, never()).deleteById(anyString());
        verifyNoInteractions(sessionMessageService, checkpointStore);
    }

    private Session session(Long ownerId) {
        Session session = new Session();
        session.setId("session-1");
        session.setUserId(ownerId);
        session.setCreateTime(LocalDateTime.now());
        session.setUpdateTime(LocalDateTime.now());
        return session;
    }

    private Session argThatSession(java.util.function.Consumer<Session> check) {
        return org.mockito.ArgumentMatchers.argThat(session -> {
            check.accept(session);
            return true;
        });
    }
}
