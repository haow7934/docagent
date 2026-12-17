package com.doc.agentservice.session;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.doc.agentservice.context.AssistantMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * 会话和会话记录。
 *
 * <p>追加一条消息和移动会话的最后一条消息指针在同一个事务里；调用方已有事务就加入它，
 * StateUpdater 靠这个让一轮要么整轮写进会话记录，要么一条都不写。</p>
 */
@Component
public class SessionManager {

    private static final Logger log = LoggerFactory.getLogger(SessionManager.class);
    private static final int LIST_LIMIT = 200;
    private static final int TITLE_LIMIT = 40;

    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private SessionMessageMapper messageMapper;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    /**
     * 空→新建；存在→验主；不存在→同 id 建出来（前端存着的 id 比会话活得久，
     * 报错会把 resume 和隔了很久回来的第一条消息打死）。
     */
    public String ensureSession(String sessionId, Long userId, String documentId, String title) {
        if (sessionId == null || sessionId.isBlank()) {
            return insertSession(UUID.randomUUID().toString(), userId, documentId, title);
        }
        Session session = sessionMapper.selectById(sessionId);
        if (session == null) {
            return insertSession(sessionId, userId, documentId, title);
        }
        assertOwner(session, userId);
        if (documentId != null) {
            sessionMapper.setDocumentIdIfAbsent(sessionId, documentId);
        }
        sessionMapper.setTitleIfAbsent(sessionId, title(title));
        return sessionId;
    }

    private String insertSession(String sessionId, Long userId, String documentId, String title) {
        Session session = new Session();
        session.setId(sessionId);
        session.setUserId(userId);
        session.setDocumentId(documentId);
        session.setTitle(title(title));
        session.setLastMessageId(0L);
        sessionMapper.insert(session);
        log.info("Created session: userId={}, sessionId={}", userId, sessionId);
        return sessionId;
    }

    @Transactional
    public void appendUser(String sessionId, String taskId, String content) {
        SessionMessage message = new SessionMessage();
        message.setSessionId(sessionId);
        message.setTaskId(taskId);
        message.setRole("user");
        message.setContent(content);
        append(message);
    }

    @Transactional
    public void appendAssistant(String sessionId,
                                String taskId,
                                String content,
                                String reasoning,
                                List<AssistantMessage.ToolCall> toolCalls) {
        SessionMessage message = new SessionMessage();
        message.setSessionId(sessionId);
        message.setTaskId(taskId);
        message.setRole("assistant");
        message.setContent(content);
        message.setReasoning(reasoning.isEmpty() ? null : reasoning);
        message.setToolCalls(toolCalls.isEmpty() ? null : toolCalls);
        append(message);
    }

    @Transactional
    public void appendTool(String sessionId,
                           String taskId,
                           String toolCallId,
                           String toolName,
                           String content) {
        SessionMessage message = new SessionMessage();
        message.setSessionId(sessionId);
        message.setTaskId(taskId);
        message.setRole("tool");
        message.setToolCallId(toolCallId);
        message.setToolName(toolName);
        message.setContent(content);
        append(message);
    }

    private void append(SessionMessage message) {
        messageMapper.insert(message);
        int updated = sessionMapper.updateLastMessage(
                message.getSessionId(), message.getId(), message.getTaskId());
        if (updated == 0) {
            throw new IllegalArgumentException(
                    "Session does not exist: " + message.getSessionId());
        }
    }

    /**
     * 从 {@code fromId} 到最后的消息，按时间正序。
     *
     * @param fromId 下界（含），为 null 时取整个会话
     */
    public List<SessionMessage> getHistoryFrom(String sessionId, Long fromId) {
        return messageMapper.selectList(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId)
                .ge(fromId != null, SessionMessage::getId, fromId)
                .orderByAsc(SessionMessage::getId));
    }

    /** 这个会话里某次工具调用的结果，没有就是 null。 */
    public SessionMessage findToolResult(String sessionId, String toolCallId) {
        return messageMapper.selectOne(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId)
                .eq(SessionMessage::getRole, "tool")
                .eq(SessionMessage::getToolCallId, toolCallId));
    }

    /** 这个会话里别的任务写的最后一条消息的时间，没有就是 null。 */
    public LocalDateTime lastMessageTimeBefore(String sessionId, String taskId) {
        SessionMessage last = messageMapper.selectOne(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId)
                .ne(SessionMessage::getTaskId, taskId)
                .orderByDesc(SessionMessage::getId)
                .last("LIMIT 1"));
        return last == null ? null : last.getCreateTime();
    }

    /** 小压缩改写一条工具结果：发给模型的内容换成压缩后的，原文存进存档列。 */
    public void compactToolResult(Long messageId, String content, String archivedContent) {
        SessionMessage message = new SessionMessage();
        message.setId(messageId);
        message.setContent(content);
        message.setArchivedContent(archivedContent);
        messageMapper.updateById(message);
    }

    public List<Map<String, Object>> getHistoryForUser(String sessionId, Long userId) {
        assertOwner(sessionId, userId);
        return getHistoryFrom(sessionId, null).stream().map(this::toChatItem).toList();
    }

    @Transactional
    public void deleteSession(String sessionId, Long userId) {
        assertOwner(sessionId, userId);
        messageMapper.delete(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId));
        summaryMapper.deleteById(sessionId);
        sessionMapper.deleteById(sessionId);
        log.info("Deleted session: sessionId={}", sessionId);
    }

    /** 最近用过的在前。 */
    public List<Map<String, Object>> listUserSessions(Long userId) {
        return sessionMapper.selectList(new LambdaQueryWrapper<Session>()
                        .eq(Session::getUserId, userId)
                        .orderByDesc(Session::getUpdateTime)
                        .last("LIMIT " + LIST_LIMIT))
                .stream().map(this::toSessionInfo).toList();
    }

    /** 会话不存在抛 {@link IllegalArgumentException}，不是这个用户的抛 {@link SecurityException}。 */
    public void assertOwner(String sessionId, Long userId) {
        assertOwner(sessionMapper.selectById(sessionId), userId);
    }

    private void assertOwner(Session session, Long userId) {
        if (session == null) {
            throw new IllegalArgumentException("Session does not exist");
        }
        if (!Objects.equals(session.getUserId(), userId)) {
            throw new SecurityException("No permission to access this session");
        }
    }

    private Map<String, Object> toSessionInfo(Session session) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("sessionId", session.getId());
        info.put("userId", session.getUserId());
        info.put("createdAt", millisOf(session.getCreateTime()));
        info.put("updatedAt", millisOf(session.getUpdateTime()));
        putIfPresent(info, "documentId", session.getDocumentId());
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

    private String title(String content) {
        String oneLine = content.strip().replaceAll("\\s+", " ");
        return oneLine.length() <= TITLE_LIMIT
                ? oneLine
                : oneLine.substring(0, TITLE_LIMIT) + "…";
    }
}
