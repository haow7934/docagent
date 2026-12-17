package com.doc.agent.core.state;

import com.doc.agent.core.llm.TokenUsage;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.tool.AgentToolResult;
import com.fasterxml.jackson.databind.ObjectMapper;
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

    // 一批只打断用户一次，不管有几个调用要用户处理。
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
    void exhaustsTheBudgetOnRounds() {
        AgentState state = running(config(2));
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeToolCall();
        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isFalse();

        state.chargeModelCall(TokenUsage.zero());
        assertThat(state.budgetExhausted()).isTrue();
    }

    // token 上限算输入加输出；命中缓存的输入是输入的一部分，不重复算。
    @Test
    void exhaustsTheBudgetOnTokens() {
        AgentState state = running(tokenLimited(1_000L));
        state.chargeModelCall(new TokenUsage(600L, 500L, 300L));
        assertThat(state.budgetExhausted()).isFalse();

        state.chargeModelCall(new TokenUsage(90L, 0L, 10L));
        assertThat(state.tokensExhausted()).isTrue();
        assertThat(state.budgetExhausted()).isTrue();
    }

    // 上下文大小跟着最近一次调模型走；拿不到用量的那一轮、子 Agent 的调用都不改它。
    @Test
    void contextSizeFollowsTheLatestModelCall() {
        AgentState state = running(config(6));
        state.chargeModelCall(new TokenUsage(600L, 500L, 300L));
        state.chargeModelCall(new TokenUsage(950L, 900L, 50L));
        assertThat(state.getContextTokens()).isEqualTo(1_000L);

        state.chargeModelCall(TokenUsage.zero());
        state.chargeSubAgentCall(new TokenUsage(9_000L, 0L, 10L));
        assertThat(state.copy().getContextTokens()).isEqualTo(1_000L);
    }

    // 子 Agent 的用量记在发起它的运行上，但不占这次运行的轮数。
    @Test
    void subAgentCallsSpendTokensButNotRounds() {
        AgentState state = running(tokenLimited(1_000L));
        state.chargeSubAgentCall(new TokenUsage(900L, 0L, 100L));

        assertThat(state.getBudget().iterationsUsed()).isZero();
        assertThat(state.tokensExhausted()).isTrue();
    }

    // 早于 token 上限的任务记录里没有这个字段，读回来不限 token，按当初的配置跑完。
    @Test
    void aRecordWrittenBeforeTheTokenLimitHasNone() throws Exception {
        AgentState.RunConfig config = new ObjectMapper().readValue("""
                {"goal":"summarize","model":"test-model","systemPrompt":"system prompt",
                 "availableTools":[],"workspace":"all","maxIterations":6}""",
                AgentState.RunConfig.class);
        AgentState state = running(config);
        state.chargeModelCall(new TokenUsage(1_000_000L, 0L, 1_000_000L));

        assertThat(config.maxTokens()).isNull();
        assertThat(state.budgetExhausted()).isFalse();
    }

    // 同一个工具、同样的参数算同一个调用，不看调用 id；成功一次就删掉它的记录。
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

    private AgentState.RunConfig tokenLimited(long maxTokens) {
        return new AgentState.RunConfig(
                "summarize", "test-model", "system prompt", "",
                List.of("text_analyze"), null, "all", 99, maxTokens);
    }

    private AgentState.RunConfig config(int maxIterations) {
        return new AgentState.RunConfig(
                "summarize", "test-model", "system prompt",
                List.of("text_analyze"), null, "all", maxIterations);
    }
}
