package com.doc.agent.tool.internal;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.SessionMessage;
import com.doc.agent.service.SessionMessageService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ToolResultReadToolTest {

    private final SessionMessageService sessionMessageService = mock(SessionMessageService.class);
    private final ToolResultReadTool tool = new ToolResultReadTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "sessionMessageService", sessionMessageService);
        ReflectionTestUtils.setField(tool, "maxChars", 100);
    }

    // 压缩过的读存档里的原文，按窗口分段。
    @Test
    void readsTheArchivedOriginalInWindows() {
        SessionMessage result = new SessionMessage();
        result.setContent("{\"data\":{\"archived\":\"call-1\"}}");
        result.setArchivedContent("A".repeat(250));
        AgentState state = state();
        when(sessionMessageService.findToolResult("session-1", "call-1")).thenReturn(result);

        assertThat(tool.execute(new ToolResultReadArgs("call-1", null, null), state).getData())
                .containsEntry("from", 1).containsEntry("to", 100)
                .containsEntry("total", 250).containsEntry("truncated", true);
        assertThat(tool.execute(new ToolResultReadArgs("call-1", 201, null), state).getData())
                .containsEntry("to", 250).containsEntry("truncated", false);
    }

    @Test
    void readsAResultThatWasNeverCompactedAsItIs() {
        SessionMessage result = new SessionMessage();
        result.setContent("{\"data\":{}}");
        AgentState state = state();
        when(sessionMessageService.findToolResult("session-1", "call-1")).thenReturn(result);

        assertThat(tool.execute(new ToolResultReadArgs("call-1", null, null), state).getData())
                .containsEntry("content", "{\"data\":{}}");
    }

    // 只在本会话里找：别的会话的调用 id 查不到。
    @Test
    void findsNothingOutsideTheRunsOwnSession() {
        AgentToolResult missing = tool.execute(new ToolResultReadArgs("call-elsewhere", null, null), state());

        assertThat(missing.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(missing.getMessage()).contains("call-elsewhere");
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("tool_result_read"), null, "all", 6),
                0L);
    }
}
