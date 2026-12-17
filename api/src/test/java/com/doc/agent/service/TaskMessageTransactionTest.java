package com.doc.agent.service;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.doc.agent.core.exception.StaleCheckpointException;
import com.doc.agent.core.loop.StateUpdater;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.state.Checkpoint;
import com.doc.agent.core.state.StopReason;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.entity.SessionSummary;
import com.doc.agent.store.CheckpointStore;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

// 使用真实的 Spring 事务代理和 MyBatis 映射。每个断言都在业务事务结束后重新查库。
@SpringJUnitConfig(TaskMessageTransactionTest.Config.class)
class TaskMessageTransactionTest {

    @TestConfiguration
    @EnableTransactionManagement
    @MapperScan("com.doc.agent.mapper")
    @Import({SessionMessageService.class, CheckpointStore.class, StateUpdater.class})
    static class Config {
        @Bean
        DataSource dataSource() {
            return new DriverManagerDataSource("jdbc:h2:mem:round;MODE=MySQL;DB_CLOSE_DELAY=-1", "sa", "");
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource dataSource) {
            return new DataSourceTransactionManager(dataSource);
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource dataSource) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(dataSource);
            factory.setMapperLocations(new PathMatchingResourcePatternResolver()
                    .getResources("classpath:mapper/Session*Mapper.xml"));
            return factory.getObject();
        }

        @Bean
        ObjectMapper objectMapper() {
            return new ObjectMapper();
        }
    }

    @Autowired
    private SessionMessageService messages;
    @Autowired
    private CheckpointStore checkpoints;
    @Autowired
    private StateUpdater updater;

    private JdbcTemplate jdbc;
    private AgentState state;
    private Checkpoint start;

    @BeforeEach
    void setUp(@Autowired DataSource dataSource) {
        jdbc = new JdbcTemplate(dataSource);
        jdbc.execute("DROP TABLE IF EXISTS agent_session_message, agent_session_summary, agent_session, agent_task");
        jdbc.execute("""
                CREATE TABLE agent_session_summary (session_id VARCHAR(64) PRIMARY KEY,
                    summary_text TEXT, covered_to BIGINT, update_time TIMESTAMP)
                """);
        jdbc.execute("CREATE TABLE agent_session (id VARCHAR(64) PRIMARY KEY, last_task_id VARCHAR(64), last_message_id BIGINT)");
        jdbc.execute("""
                CREATE TABLE agent_session_message (id BIGINT AUTO_INCREMENT PRIMARY KEY,
                    session_id VARCHAR(64), task_id VARCHAR(64), role VARCHAR(16), content TEXT,
                    reasoning TEXT, archived_content TEXT, tool_call_id VARCHAR(64), tool_name VARCHAR(64),
                    tool_calls TEXT, create_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP)
                """);
        jdbc.execute("""
                CREATE TABLE agent_task (id VARCHAR(64) PRIMARY KEY, session_id VARCHAR(64),
                    status VARCHAR(20), seq BIGINT, updated_at BIGINT, state TEXT)
                """);
        jdbc.update("INSERT INTO agent_session(id, last_message_id) VALUES ('s', 0)");
        state = AgentState.create("t", "s", 1L, new AgentState.RunConfig(
                "goal", "model", "prompt", List.of("read"), null, "all", 6), 0L);
        start = Checkpoint.initial(state, 0);
        checkpoints.create(start);
    }

    private List<SessionMessage> round() {
        SessionMessage reply = row("assistant", "检查");
        reply.setReasoning("推理");
        reply.setToolCalls(List.of(new AssistantMessage.ToolCall("a", "read", "{}"),
                new AssistantMessage.ToolCall("b", "read", "{}")));
        List<SessionMessage> rows = new ArrayList<>();
        rows.add(reply);
        for (AssistantMessage.ToolCall call : reply.getToolCalls()) {
            SessionMessage result = row("tool", "{\"status\":\"success\"}");
            result.setToolCallId(call.id());
            result.setToolName(call.name());
            rows.add(result);
        }
        return rows;
    }

    private SessionMessage row(String role, String content) {
        SessionMessage row = new SessionMessage();
        row.setTaskId(state.getTaskId());
        row.setSessionId(state.getSessionId());
        row.setRole(role);
        row.setContent(content);
        return row;
    }

    @Test
    void fifthStepPausesAndResumesWithoutRepeatingTheAssistantMessage() {
        List<AssistantMessage.ToolCall> calls = List.of(new AssistantMessage.ToolCall("a", "read", "{}"),
                new AssistantMessage.ToolCall("b", "ask_user", "{}"));
        Checkpoint paused = updater.record(start, state, new ArrayList<>(), new AssistantMessage("检查", "推理", calls),
                List.of(AgentToolResult.success("read", "成功", Map.of()), AgentToolResult.needsAnswer("ask_user")),
                Optional.empty());

        assertThat(paused.state().getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        assertThat(checkpoints.load("t").state().getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId).containsExactly("b");
        assertThat(messages.getHistoryAfter("s", null)).extracting(SessionMessage::getRole)
                .containsExactly("assistant", "tool");

        AgentState resumed = paused.state().copy();
        Checkpoint answered = updater.recordAnswers(paused, resumed, new ArrayList<>(), Map.of("b", "继续"));
        assertThat(answered.state().getStatus()).isEqualTo(AgentState.TaskStatus.RUNNING);
        assertThat(messages.getHistoryAfter("s", null)).hasSize(3);
        Checkpoint done = updater.record(answered, resumed, new ArrayList<>(), new AssistantMessage("完成"),
                List.of(), Optional.of(StopReason.COMPLETED));

        assertThat(done.state().getStatus()).isEqualTo(AgentState.TaskStatus.SUCCEEDED);
        assertThat(messages.getHistoryAfter("s", null)).extracting(SessionMessage::getRole)
                .containsExactly("assistant", "tool", "tool", "assistant");
    }

    @Test
    void failureKeepsOnlyTheLastCompleteRound() {
        AssistantMessage.ToolCall call = new AssistantMessage.ToolCall("a", "read", "{}");
        AssistantMessage reply = new AssistantMessage("检查", "推理", List.of(call));
        Checkpoint complete = updater.record(start, state, new ArrayList<>(), reply,
                List.of(AgentToolResult.success("read", "成功", Map.of())), Optional.empty());

        state.chargeToolCall();
        Checkpoint failed = updater.fail(complete, new IllegalStateException("本轮失败"));

        assertThat(failed.state().getStoppedReason()).isEqualTo(StopReason.RUN_FAILED.code());
        assertThat(failed.state().getLastError()).isEqualTo("本轮失败");
        assertThat(failed.state().getBudget().toolCallsUsed()).isEqualTo(1);
        assertThat(messages.getHistoryAfter("s", null)).extracting(SessionMessage::getRole)
                .containsExactly("assistant", "tool");
    }

    @Test
    void commitsOrderedRowsGeneratedIdsPointerAndVersion() {
        List<SessionMessage> rows = round();
        messages.commit(start, state, rows);

        List<SessionMessage> stored = messages.getHistoryAfter("s", null);
        assertThat(stored).extracting(SessionMessage::getRole).containsExactly("assistant", "tool", "tool");
        assertThat(stored.get(0).getReasoning()).isEqualTo("推理");
        assertThat(stored.get(0).getToolCalls()).isEqualTo(rows.get(0).getToolCalls());
        assertThat(stored.get(1).getToolCallId()).isEqualTo("a");
        assertThat(stored.get(2).getToolName()).isEqualTo("read");
        assertThat(stored.get(2).getToolCallId()).isEqualTo("b");
        assertThat(stored).extracting(SessionMessage::getId).containsExactlyElementsOf(
                rows.stream().map(SessionMessage::getId).toList());
        assertThat(pointer()).isEqualTo(stored.get(2).getId());
        assertThat(checkpoints.load("t").seq()).isEqualTo(1L);
    }

    // 会话已不在，消息写完才发现：快照和消息一起回滚。
    @Test
    void failureAfterWritingTheRowsRollsBackTheCheckpointToo() {
        jdbc.update("DELETE FROM agent_session");

        assertThatThrownBy(() -> messages.commit(start, state, round()))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(messages.getHistoryAfter("s", null)).isEmpty();
        assertThat(checkpoints.load("t").seq()).isZero();
    }

    @Test
    void versionConflictRollsBackMessagesAndPointer() {
        messages.appendUser("s", "t", "问题");
        long before = pointer();
        AgentState finished = state.copy();
        finished.finish(StopReason.COMPLETED);
        checkpoints.save(start.next(finished, 0));

        assertThatThrownBy(() -> messages.commit(start, state, round()))
                .isInstanceOf(StaleCheckpointException.class);
        assertThat(messages.getHistoryAfter("s", null)).extracting(SessionMessage::getRole).containsExactly("user");
        assertThat(pointer()).isEqualTo(before);
        assertThat(checkpoints.load("t").state().getStatus()).isEqualTo(AgentState.TaskStatus.SUCCEEDED);
    }

    @Test
    void deletedTaskCannotLeaveOrphanMessages() {
        checkpoints.delete("t");
        assertThatThrownBy(() -> messages.commit(start, state, round()))
                .isInstanceOf(StaleCheckpointException.class);
        assertThat(messages.getHistoryAfter("s", null)).isEmpty();
        assertThat(pointer()).isZero();
        assertThat(checkpoints.load("t")).isNull();
    }

    @Test
    void firstQuestionPointsTheSessionAtItsTask() {
        messages.appendUser("s", "t", "当前问题");
        String lastId = jdbc.queryForObject("SELECT last_task_id FROM agent_session WHERE id = 's'", String.class);
        assertThat(lastId).isEqualTo("t");
        assertThat(checkpoints.load(lastId).state().getStatus()).isEqualTo(AgentState.TaskStatus.RUNNING);
    }

    // 每轮写一次：消息、会话指针和任务快照当场就在库里，消息接在内存里的历史后面，下一轮不用重新读。
    @Test
    void everyRoundIsPersistedAndAppendedToTheHistoryInMemory() {
        messages.appendUser("s", "old", "以前的问题");
        messages.appendUser("s", "t", "当前问题");
        List<SessionMessage> history = new ArrayList<>(messages.getHistoryAfter("s", null));
        AssistantMessage reply = new AssistantMessage("检查", "推理",
                List.of(new AssistantMessage.ToolCall("a", "read", "{}")));
        List<AgentToolResult> results = List.of(AgentToolResult.success("read", "成功", Map.of()));

        Checkpoint first = updater.record(start, state, history, reply, results, Optional.empty());

        assertThat(messages.getHistoryAfter("s", null)).hasSize(4);
        assertThat(checkpoints.load("t").seq()).isOne();
        assertThat(pointer()).isEqualTo(history.get(3).getId());

        updater.record(first, state, history, reply, results, Optional.of(StopReason.COMPLETED));

        assertThat(checkpoints.load("t").seq()).isEqualTo(2L);
        assertThat(messages.getHistoryAfter("s", null)).extracting(SessionMessage::getId)
                .containsExactlyElementsOf(history.stream().map(SessionMessage::getId).toList());
        assertThat(messages.lastToolCalls("s", "t")).extracting(AssistantMessage.ToolCall::id).containsExactly("a");
    }

    // 刚写下的消息带着编号，小压缩改写它和改写以前的消息一样，都按编号更新。
    @Test
    void savesCompactedResultsOfTheCurrentRunAndPersistsSummary() {
        List<SessionMessage> rows = round();
        messages.commit(start, state, rows);
        SessionMessage tool = rows.get(1);
        String original = tool.getContent();
        tool.setArchivedContent(original);
        tool.setContent("摘录");

        messages.updateToolResult(tool);

        SessionMessage stored = messages.findToolResult("s", "a");
        assertThat(stored.getContent()).isEqualTo("摘录");
        assertThat(stored.getArchivedContent()).isEqualTo(original);

        SessionSummary summary = new SessionSummary();
        summary.setSessionId("s");
        summary.setCoveredTo(rows.get(2).getId());
        summary.setSummaryText("摘要");
        messages.saveSummary(summary);
        assertThat(messages.getSummary("s").getSummaryText()).isEqualTo("摘要");
        assertThat(messages.getHistoryAfter("s", messages.getSummary("s"))).isEmpty();
    }

    @Test
    void keepsUpdatedStateEvenWhenNoMessagesWereAdded() {
        state.chargeToolCall();
        messages.commit(start, state, List.of());

        assertThat(checkpoints.load("t").state().getBudget().toolCallsUsed()).isOne();
        assertThat(messages.getHistoryAfter("s", null)).isEmpty();
    }

    private long pointer() {
        return jdbc.queryForObject("SELECT last_message_id FROM agent_session WHERE id = 's'", Long.class);
    }
}
