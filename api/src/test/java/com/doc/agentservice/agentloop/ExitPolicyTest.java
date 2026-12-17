package com.doc.agentservice.agentloop;

import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.context.TokenUsage;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.model.StopReason;
import com.doc.agentservice.context.ContextManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.doc.agentservice.context.AssistantMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ExitPolicyTest {

    private final ExitPolicy policy = new ExitPolicy();
    private AgentState state;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(policy, "maxSameCallFailures", 2);
        state = AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "goal", "test-model", "system prompt", List.of("web_search"),
                null, "all", 6), 0L);
    }

    @Test
    void keepsGoingWhileTheModelAsksForTools() {
        assertThat(policy.check(state, context(false), response(searching(), LlmClient.End.COMPLETE))).isEmpty();
    }

    @Test
    void endsAsCompletedWhenTheModelAnswersWithoutTools() {
        assertThat(policy.check(state, context(false), response(new AssistantMessage("答案"), LlmClient.End.COMPLETE)))
                .contains(StopReason.COMPLETED);
    }

    @Test
    void endsAsBudgetExhaustedWhenTheWrapUpCallAnswers() {
        assertThat(policy.check(state, context(true),
                response(new AssistantMessage("目前只能说到这里"), LlmClient.End.COMPLETE)))
                .contains(StopReason.BUDGET_EXHAUSTED);
    }

    /** 截断的回答不能当成正常答复交出去。 */
    @Test
    void endsAsTruncatedWhenTheAnswerHitTheOutputLimit() {
        assertThat(policy.check(state, context(false), response(new AssistantMessage("写到一半"), LlmClient.End.TRUNCATED)))
                .contains(StopReason.OUTPUT_TRUNCATED);
    }

    /** 截断时正在收的调用已经丢掉了，收完整的那些照常执行，接着下一轮。 */
    @Test
    void keepsGoingWhenATruncatedReplyStillHasCompleteCalls() {
        assertThat(policy.check(state, context(false), response(searching(), LlmClient.End.TRUNCATED))).isEmpty();
    }

    /** 流断开了：收完整的调用照常执行、记下，然后结束，哪怕回复里有调用。 */
    @Test
    void endsAsInterruptedWhenTheStreamBrokeEvenWithCalls() {
        assertThat(policy.check(state, context(false), response(searching(), LlmClient.End.INTERRUPTED)))
                .contains(StopReason.MODEL_STREAM_INTERRUPTED);
    }

    /**
     * 同样的调用失败一次还能再试；失败两次以后再发就不执行、提示换方法，运行继续；
     * 被拦下过（拦下的那次也记一次失败）还原样再发，这一轮跑完就停。
     */
    @Test
    void refusesACallThatKeptFailingThenStopsWhenItComesBackAgain() {
        AssistantMessage.ToolCall call = searching().toolCalls().get(0);
        recordFailures(call, 1);
        assertThat(policy.refuses(state, call)).isFalse();

        recordFailures(call, 1);
        assertThat(policy.refuses(state, call)).isTrue();
        assertThat(policy.check(state, context(false), response(searching(), LlmClient.End.COMPLETE))).isEmpty();

        recordFailures(call, 1);
        assertThat(policy.refuses(state, call)).isTrue();
        assertThat(policy.check(state, context(false), response(searching(), LlmClient.End.COMPLETE)))
                .contains(StopReason.REPEATED_TOOL_FAILURE);
    }

    /** 换了参数就是另一个调用，之前的失败不算在它头上。 */
    @Test
    void runsTheSameToolWithOtherArguments() {
        recordFailures(searching().toolCalls().get(0), 3);

        AssistantMessage.ToolCall other = new AssistantMessage.ToolCall("call-2", "web_search", "{\"query\":\"b\"}");
        assertThat(policy.refuses(state, other)).isFalse();
    }

    private void recordFailures(AssistantMessage.ToolCall call, int times) {
        for (int i = 0; i < times; i++) {
            state.recordToolResult(call, AgentToolResult.error("web_search", "没有结果"));
        }
    }

    private AssistantMessage searching() {
        return new AssistantMessage("先查一下", "", List.of(
                new AssistantMessage.ToolCall("call-1", "web_search", "{}")));
    }

    private LlmClient.ModelResponse response(AssistantMessage reply, LlmClient.End end) {
        return new LlmClient.ModelResponse(reply, TokenUsage.zero(), end);
    }

    private ContextManager.Context context(boolean wrapUp) {
        return new ContextManager.Context(List.of(), List.of(), wrapUp);
    }
}
