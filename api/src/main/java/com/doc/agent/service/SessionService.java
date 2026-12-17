package com.doc.agent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.entity.Session;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.mapper.SessionMapper;
import com.doc.agent.store.CheckpointStore;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentVO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

// 管理会话、文档关联和用户访问权限。
@Service
public class SessionService {

    private static final Logger log = LoggerFactory.getLogger(SessionService.class);
    private static final int LIST_LIMIT = 200;
    private static final int TITLE_LIMIT = 40;

    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private SessionMessageService sessionMessageService;

    @Autowired
    private DocumentService documentService;

    @Autowired
    private CheckpointStore checkpointStore;

    // 首次提问创建会话并关联当前文档。带会话 ID 的后续提问只复用本人已有的会话。
    public Session getOrCreateSession(String sessionId, Long userId, String documentId, String question) {
        if (sessionId == null || sessionId.isBlank()) {
            return createSession(userId, documentId, question);
        }

        Session session = lockOwnedSession(sessionId, userId);
        if (session.getTitle() == null) {
            sessionMapper.setTitleIfAbsent(sessionId, title(question));
        }
        return session;
    }

    private Session createSession(Long userId, String documentId, String question) {
        String sessionId = UUID.randomUUID().toString();
        Session session = new Session();
        session.setId(sessionId);
        session.setUserId(userId);
        session.setDocumentId(documentId);
        session.setTitle(title(question));
        session.setLastMessageId(0L);
        sessionMapper.insert(session);
        log.info("Created session: userId={}, sessionId={}", userId, sessionId);
        return session;
    }

    // 把会话改成关联这篇文档，documentId 为 null 是取消关联。
    public void linkDocument(String sessionId, Long userId, String documentId) {
        getSession(sessionId, userId);
        sessionMapper.setDocument(sessionId, documentId);
    }

    // 有任务正在跑时，它这次运行写下的消息不返回：前端会接上进度流，流从这次运行的开头补发，都返回就显示两遍。
    public List<Map<String, Object>> getHistoryForUser(String sessionId, Long userId) {
        String lastTaskId = getSession(sessionId, userId).getLastTaskId();
        Checkpoint last = lastTaskId == null ? null : checkpointStore.load(lastTaskId);
        boolean running = last != null && last.state().getStatus() == AgentState.TaskStatus.RUNNING;
        return sessionMessageService.getHistoryAfter(sessionId, null).stream()
                .filter(message -> !running || message.getId() <= last.state().getRunStartMessageId())
                .map(this::toChatItem).toList();
    }

    // 会话、消息、摘要和关联任务在同一事务内删除。
    @Transactional
    public void deleteSession(String sessionId, Long userId) {
        getSession(sessionId, userId);
        checkpointStore.deleteBySession(sessionId);
        sessionMessageService.deleteHistory(sessionId);
        sessionMapper.deleteById(sessionId);
        log.info("Deleted session: sessionId={}", sessionId);
    }

    // 最近使用的会话排在前面。关联文档已删除或用户不再有权访问时，省略 documentId。
    public List<Map<String, Object>> listSessions(Long userId) {
        Set<String> documentIds = documentService.getByUserId(userId).stream()
                .map(DocumentVO::getId)
                .collect(Collectors.toSet());
        return sessionMapper.selectList(new LambdaQueryWrapper<Session>()
                        .eq(Session::getUserId, userId)
                        .orderByDesc(Session::getUpdateTime)
                        .last("LIMIT " + LIST_LIMIT))
                .stream().map(session -> toSessionInfo(session, documentIds)).toList();
    }

    // 取用户自己的会话。不存在抛 IllegalArgumentException，不是这个用户的抛 SecurityException。
    public Session getSession(String sessionId, Long userId) {
        return requireOwner(sessionMapper.selectById(sessionId), userId);
    }

    // 创建任务时锁定会话行，同一会话的并发提交依次检查最新状态。
    private Session lockOwnedSession(String sessionId, Long userId) {
        Session session = sessionMapper.selectOne(new LambdaQueryWrapper<Session>()
                .eq(Session::getId, sessionId).last("FOR UPDATE"));
        return requireOwner(session, userId);
    }

    private Session requireOwner(Session session, Long userId) {
        if (session == null) {
            throw new IllegalArgumentException("会话不存在。如需继续提问，请点击「新会话」。");
        }
        if (!Objects.equals(session.getUserId(), userId)) {
            throw new SecurityException("No permission to access this session");
        }
        return session;
    }

    private Map<String, Object> toSessionInfo(Session session, Set<String> documentIds) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("sessionId", session.getId());
        info.put("userId", session.getUserId());
        info.put("createdAt", millisOf(session.getCreateTime()));
        info.put("updatedAt", millisOf(session.getUpdateTime()));
        if (documentIds.contains(session.getDocumentId())) {
            info.put("documentId", session.getDocumentId());
        }
        putIfPresent(info, "lastTaskId", session.getLastTaskId());
        putIfPresent(info, "title", session.getTitle());
        return info;
    }

    private Map<String, Object> toChatItem(SessionMessage message) {
        Map<String, Object> item = new LinkedHashMap<>();
        putIfPresent(item, "taskId", message.getTaskId());
        item.put("role", message.getRole());
        item.put("content", message.getContent());
        // 前端刷新后按历史重建时，推理要和实时推过来的一样显示
        putIfPresent(item, "reasoning", message.getReasoning());
        List<AssistantMessage.ToolCall> toolCalls = message.getToolCalls();
        if (toolCalls != null && !toolCalls.isEmpty()) {
            item.put("toolCalls", new ArrayList<>(toolCalls));
        }
        putIfPresent(item, "toolCallId", message.getToolCallId());
        return item;
    }

    private void putIfPresent(Map<String, Object> target, String field, String value) {
        if (value != null && !value.isBlank()) {
            target.put(field, value);
        }
    }

    private long millisOf(LocalDateTime time) {
        return time.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    // 标题只取用户输入的文字，不要后面引用的文档原文。
    private String title(String content) {
        String question = content.split("<quote>", 2)[0];
        String oneLine = question.strip().replaceAll("\\s+", " ");
        return oneLine.length() <= TITLE_LIMIT
                ? oneLine
                : oneLine.substring(0, TITLE_LIMIT) + "…";
    }
}
