package com.doc.agentservice.model;

import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.TokenUsage;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentStateTest {

    @Test
    void pausingAndResumingMovesThePendingCallsInAndOut() {
        AgentState state = running();

        state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user")));
        assertThat(state.getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        state.validate();

        state.resume();
        assertThat(state.getStatus()).isEqualTo(AgentState.TaskStatus.RUNNING);
        assertThat(state.getPendingInteractions()).isEmpty();
        state.validate();
    }

    /** 一批只打断用户一次，不管有几个调用要用户处理。 */
    @Test
    void aPauseCarriesEveryCallOfTheBatchThatNeededTheUser() {
        AgentState state = running();
        state.pause(List.of(
                AgentState.Pending.approval("call-1", "document_delete"),
                AgentState.Pending.approval("call-2", "document_delete")));

        assertThat(state.getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-1", "call-2");
        state.validate();
    }

    @Test
    void onlyAPausedRunCanBeResumed() {
        assertThatThrownBy(() -> running().resume())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("RUNNING");
    }

    @Test
    void aFinishedRunCannotBeAdvancedAgain() {
        AgentState state = running();
        state.finish(StopReason.COMPLETED);

        assertThatThrownBy(() -> state.pause(List.of(AgentState.Pending.askUser("call-1", "ask_user"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SUCCEEDED");
        assertThatThrownBy(() -> state.finish(StopReason.RUN_FAILED))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void exhaustsTheBudgetOnRoundsOnly() {
        AgentState state = running(config(2));
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isFalse();

        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isTrue();
    }

    /**
     * token 只统计、展示，不设上限。累计总数说明不了下一次请求放不放得下：模型能正常读的链跑十轮，
     * 加起来也比一次会被拒的请求多，真正要限的从来不是这个数。
     */
    @Test
    void countsTokensWithoutStoppingTheRunOverThem() {
        AgentState state = running(config(99));
        state.chargeModelCall(new TokenUsage(1_000_000L, 0L, 1_000_000L));

        assertThat(state.budgetExhausted()).isFalse();
        assertThat(state.getBudget().usage().promptTokens()).isEqualTo(1_000_000L);
    }

    /** 同一个工具、同样的参数算同一个调用，不看调用 id；成功一次就删掉它的记录。 */
    @Test
    void tracksFailuresPerCallAndForgetsACallOnceItSucceeds() {
        AgentState state = running();
        AssistantMessage.ToolCall first = read("call-1", "a");
        AssistantMessage.ToolCall again = read("call-2", "a");
        AssistantMessage.ToolCall other = read("call-3", "b");

        state.recordToolResult(first, AgentToolResult.error("document_read", "文档不存在"));
        state.recordToolResult(again, AgentToolResult.error("document_read", "文档不存在"));
        state.recordToolResult(other, AgentToolResult.success("document_read", "ok", Map.of()));

        assertThat(state.failuresOf(first)).isEqualTo(2);
        assertThat(state.failuresOf(other)).isZero();

        state.recordToolResult(again, AgentToolResult.success("document_read", "ok", Map.of()));
        assertThat(state.failuresOf(first)).isZero();
    }

    @Test
    void aCopyDoesNotShareMutableState() {
        AgentState state = running();
        AgentState copy = state.copy();
        copy.recordArtifact(new AgentState.Artifact("documentId", "doc-1", "A"));
        copy.chargeToolCall();

        assertThat(state.getArtifacts()).isEmpty();
        assertThat(state.getBudget().toolCallsUsed()).isZero();
    }

    private AgentState running() {
        return running(config(6));
    }

    private AssistantMessage.ToolCall read(String id, String documentId) {
        return new AssistantMessage.ToolCall(id, "document_read", "{\"documentId\":\"" + documentId + "\"}");
    }

    private AgentState running(AgentState.RunConfig config) {
        return AgentState.create("task-1", "session-1", 1L, config, 0L);
    }

    private AgentState.RunConfig config(int maxIterations) {
        return new AgentState.RunConfig(
                "summarize", "test-model", "system prompt",
                List.of("text_analyze"), null, "all", maxIterations);
    }
}
