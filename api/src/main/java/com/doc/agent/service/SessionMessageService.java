package com.doc.agent.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.doc.agent.core.exception.StaleCheckpointException;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.entity.SessionSummary;
import com.doc.agent.mapper.SessionMapper;
import com.doc.agent.mapper.SessionMessageMapper;
import com.doc.agent.mapper.SessionSummaryMapper;
import com.doc.agent.store.CheckpointStore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

// 管理会话的消息和摘要。
@Service
public class SessionMessageService {

    @Autowired
    private SessionMapper sessionMapper;

    @Autowired
    private SessionMessageMapper messageMapper;

    @Autowired
    private SessionSummaryMapper summaryMapper;

    @Autowired
    private CheckpointStore checkpointStore;

    // 记下用户的提问，返回这条消息的编号。
    @Transactional
    public long appendUser(String sessionId, String taskId, String content) {
        SessionMessage message = new SessionMessage();
        message.setSessionId(sessionId);
        message.setTaskId(taskId);
        message.setRole("user");
        message.setContent(content);
        appendBatch(List.of(message));
        return message.getId();
    }

    // 等待用户处理的调用都来自当前任务最后一条助手消息。
    public List<AssistantMessage.ToolCall> lastToolCalls(String sessionId, String taskId) {
        SessionMessage last = messageMapper.selectOne(new LambdaQueryWrapper<SessionMessage>()
                .select(SessionMessage::getToolCalls)
                .eq(SessionMessage::getSessionId, sessionId)
                .eq(SessionMessage::getTaskId, taskId)
                .eq(SessionMessage::getRole, "assistant")
                .orderByDesc(SessionMessage::getId)
                .last("LIMIT 1"));
        return last == null ? List.of() : last.getToolCalls();
    }

    // 工具结果被小压缩改写后存回去，只更新压缩后的内容和原文两列。
    public void updateToolResult(SessionMessage message) {
        SessionMessage update = new SessionMessage();
        update.setId(message.getId());
        update.setContent(message.getContent());
        update.setArchivedContent(message.getArchivedContent());
        messageMapper.updateById(update);
    }

    public SessionMessage findToolResult(String sessionId, String callId) {
        return messageMapper.selectOne(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId)
                .eq(SessionMessage::getRole, "tool")
                .eq(SessionMessage::getToolCallId, callId));
    }

    /**
     * 提交一轮：任务快照、这一轮的消息和会话指针在同一个事务里写入，要么都有，要么都没有。
     *
     * @param messages 这一轮的新消息，可以为空；写入后带上数据库生成的编号
     * @throws StaleCheckpointException 任务在这期间已改变或删除，什么都没写
     */
    @Transactional
    public Checkpoint commit(Checkpoint previous, AgentState state, List<SessionMessage> messages) {
        Checkpoint next = previous.next(state, System.currentTimeMillis());
        if (!checkpointStore.save(next)) {
            throw new StaleCheckpointException("task changed under the run: " + state.getTaskId());
        }
        appendBatch(messages);
        return next;
    }

    // 一次调用对应同一任务的一批新消息，顺序与模型声明一致。
    void appendBatch(List<SessionMessage> messages) {
        if (messages.isEmpty()) {
            return;
        }
        int inserted = messageMapper.insertMessages(messages);
        SessionMessage last = messages.get(messages.size() - 1);
        if (inserted != messages.size() || last.getId() == null) {
            throw new IllegalStateException("批量写入消息不完整或未返回末条消息编号");
        }
        if (sessionMapper.updateLastMessage(last.getSessionId(), last.getId(), last.getTaskId()) == 0) {
            throw new IllegalArgumentException("Session does not exist: " + last.getSessionId());
        }
    }

    // 这个会话的摘要，还没做过大压缩时是 null。
    public SessionSummary getSummary(String sessionId) {
        return summaryMapper.selectById(sessionId);
    }

    public void saveSummary(SessionSummary summary) {
        summaryMapper.upsert(summary);
    }

    /**
     * 摘要覆盖位置之后的消息，按时间正序。折进摘要的消息仍留在表里供聊天历史展示，
     * 但不再发给模型，由摘要代替。
     *
     * @param summary 为 null 时取整个会话
     */
    public List<SessionMessage> getHistoryAfter(String sessionId, SessionSummary summary) {
        LambdaQueryWrapper<SessionMessage> query = new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId)
                .orderByAsc(SessionMessage::getId);
        if (summary != null) {
            query.gt(SessionMessage::getId, summary.getCoveredTo());
        }
        return messageMapper.selectList(query);
    }

    // 这个会话里别的任务写的最后一条消息的时间，没有就是 null。
    public LocalDateTime lastMessageTimeBefore(String sessionId, String taskId) {
        SessionMessage last = messageMapper.selectOne(new LambdaQueryWrapper<SessionMessage>()
                .select(SessionMessage::getCreateTime)
                .eq(SessionMessage::getSessionId, sessionId)
                .ne(SessionMessage::getTaskId, taskId)
                .orderByDesc(SessionMessage::getId)
                .last("LIMIT 1"));
        return last == null ? null : last.getCreateTime();
    }

    void deleteHistory(String sessionId) {
        messageMapper.delete(new LambdaQueryWrapper<SessionMessage>()
                .eq(SessionMessage::getSessionId, sessionId));
        summaryMapper.deleteById(sessionId);
    }
}
