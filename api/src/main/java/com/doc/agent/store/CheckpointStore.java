package com.doc.agent.store;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.entity.AgentTask;
import com.doc.agent.mapper.AgentTaskMapper;
import com.doc.agent.stream.TaskEventStream;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Agent 任务唯一的持久化存储：每个任务一行 {@code agent_task}。
 *
 * <p>只有库里的序号还是写入方读到的那个，写入才成功：任务被删除后，运行在下一次提交时停下；
 * 拒绝审批不会覆盖已续接的任务。同一任务同时只有一次运行，这由 {@link TaskEventStream#beginRun} 保证，不在这里。</p>
 *
 * <p>任务指向会话记录里的一段，所以和会话同生同灭，不会自己过期。</p>
 */
@Component
public class CheckpointStore {

    @Autowired
    private AgentTaskMapper taskMapper;

    @Autowired
    private ObjectMapper objectMapper;

    // 写任务的第一个 checkpoint。已存在就失败：生成 id 的幂等键之前提交过。
    public boolean create(Checkpoint checkpoint) {
        try {
            taskMapper.insert(toAgentTask(checkpoint));
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    public Checkpoint load(String taskId) {
        AgentTask task = taskMapper.selectById(taskId);
        return task == null ? null : toCheckpoint(task);
    }

    /**
     * 推进任务。任务已不在，或读到 {@code checkpoint} 的上一个之后序号被别人推进过，就写不进去。
     *
     * @return 写入成功为 true
     */
    public boolean save(Checkpoint checkpoint) {
        return taskMapper.update(toAgentTask(checkpoint),new LambdaUpdateWrapper<AgentTask>()
                .eq(AgentTask::getId, checkpoint.taskId())
                .eq(AgentTask::getSeq, checkpoint.seq() - 1)) == 1;
    }

    // 启动时要找出全部还停在运行中的任务。
    public List<Checkpoint> listRunning() {
        return taskMapper.selectList(new LambdaQueryWrapper<AgentTask>()
                        .eq(AgentTask::getStatus, AgentState.TaskStatus.RUNNING.name()))
                .stream().map(this::toCheckpoint).toList();
    }

    public boolean delete(String taskId) {
        return taskMapper.deleteById(taskId) == 1;
    }

    public void deleteBySession(String sessionId) {
        taskMapper.delete(new LambdaQueryWrapper<AgentTask>().eq(AgentTask::getSessionId, sessionId));
    }

    private AgentTask toAgentTask(Checkpoint checkpoint) {
        AgentState state = checkpoint.state();
        AgentTask task = new AgentTask();
        task.setId(state.getTaskId());
        task.setSessionId(state.getSessionId());
        task.setStatus(state.getStatus().name());
        task.setSeq(checkpoint.seq());
        task.setUpdatedAt(checkpoint.updatedAt());
        try {
            task.setState(objectMapper.writeValueAsString(state));
        } catch (Exception e) {
            throw new IllegalStateException("failed to serialize state for task " + state.getTaskId(), e);
        }
        return task;
    }

    private Checkpoint toCheckpoint(AgentTask task) {
        try {
            return new Checkpoint(task.getSeq(), task.getUpdatedAt(),
                    objectMapper.readValue(task.getState(), AgentState.class));
        } catch (Exception e) {
            throw new IllegalStateException("failed to read the state of task " + task.getId(), e);
        }
    }
}
