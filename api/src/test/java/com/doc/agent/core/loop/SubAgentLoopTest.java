package com.doc.agent.core.loop;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.llm.LlmClient;
import com.doc.agent.core.llm.ModelToolDefinition;
import com.doc.agent.core.llm.TokenUsage;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SubAgentLoopTest {

    private final LlmClient modelClient = mock(LlmClient.class);
    private final ContextManager contextManager = mock(ContextManager.class);
    private final AgentToolGateway toolGateway = mock(AgentToolGateway.class);
    private final SubAgentLoop loop = new SubAgentLoop();

    @BeforeEach
    void inject() {
        PromptEngineeringService prompts = mock(PromptEngineeringService.class);
        when(prompts.subagentSystemPrompt()).thenReturn("sub system prompt");
        when(prompts.subagentBudgetSpent()).thenReturn("预算已用完");
        AgentToolRegistry toolRegistry = mock(AgentToolRegistry.class);
        when(toolRegistry.modelTools(any())).thenReturn(
                List.of(new ModelToolDefinition("document_read", "读文档", Map.of())));

        ReflectionTestUtils.setField(loop, "modelClient", modelClient);
        ReflectionTestUtils.setField(loop, "contextManager", contextManager);
        ReflectionTestUtils.setField(loop, "prompts", prompts);
        ReflectionTestUtils.setField(loop, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(loop, "toolGateway", toolGateway);
        ReflectionTestUtils.setField(loop, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(loop, "maxRounds", 100);
    }

    // 子 Agent 的用量记在发起它的运行上，那次运行的 token 用完了，子 Agent 也收尾。
    @Test
    void chargesTheParentAndWrapsUpOnceItsTokensRunOut() {
        reads("ok");
        when(modelClient.complete(any(), any(), any())).thenReturn(
                readCall("call-1", new TokenUsage(900L, 800L, 200L)),
                conclusion(new TokenUsage(950L, 900L, 50L)));
        AgentState parent = parent(1_000L);

        SubAgentLoop.Result result = run(parent);

        assertThat(toolsOfEachRound(2).get(1)).isEmpty();
        assertThat(result.answer()).isEqualTo("结论");
        assertThat(result.truncated()).isTrue();
        assertThat(parent.getBudget().usage().promptTokens()).isEqualTo(1_850L);
        assertThat(parent.getBudget().iterationsUsed()).isZero();
    }

    // 结论要引用原文，所以读过的每一段到最后一轮都还在。
    @Test
    void keepsEverythingItHasReadUntilTheConclusion() {
        reads("第一段原文", "第二段原文");
        when(modelClient.complete(any(), any(), any())).thenReturn(
                readCall("call-1", new TokenUsage(10L, 0L, 1L)),
                readCall("call-2", new TokenUsage(20L, 0L, 1L)),
                conclusion(new TokenUsage(30L, 0L, 1L)));

        SubAgentLoop.Result result = run(parent(1_000L));

        ArgumentCaptor<List<ChatMessage>> messages = ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(3)).complete(any(), messages.capture(), any());
        List<String> read = messages.getValue().stream()
                .filter(ToolMessage.class::isInstance)
                .map(ChatMessage::content)
                .toList();
        assertThat(read).hasSize(2);
        assertThat(read.get(0)).contains("第一段原文");
        assertThat(read.get(1)).contains("第二段原文");
        assertThat(result.truncated()).isFalse();
    }

    // 消息链快占满窗口时不再给工具，用已经读到的内容收尾。
    @Test
    void wrapsUpWhenItsContextIsNearlyFull() {
        reads("ok");
        when(contextManager.nearlyFull(any())).thenReturn(false, true);
        when(modelClient.complete(any(), any(), any())).thenReturn(
                readCall("call-1", new TokenUsage(10L, 0L, 1L)),
                conclusion(new TokenUsage(20L, 0L, 1L)));

        SubAgentLoop.Result result = run(parent(1_000L));

        assertThat(toolsOfEachRound(2).get(0)).isNotEmpty();
        assertThat(toolsOfEachRound(2).get(1)).isEmpty();
        assertThat(result.answer()).isEqualTo("结论");
        assertThat(result.truncated()).isTrue();
    }

    private void reads(String first, String... rest) {
        AgentToolResult[] following = new AgentToolResult[rest.length];
        for (int i = 0; i < rest.length; i++) {
            following[i] = readResult(rest[i]);
        }
        when(toolGateway.execute(any(), any(), anyBoolean())).thenReturn(readResult(first), following);
    }

    private AgentToolResult readResult(String text) {
        return AgentToolResult.success("document_read", "业务文档读取完成", Map.of("markdown", text));
    }

    private LlmClient.ModelResponse readCall(String callId, TokenUsage usage) {
        AssistantMessage.ToolCall call = new AssistantMessage.ToolCall(callId, "document_read", "{}");
        return new LlmClient.ModelResponse(
                new AssistantMessage("", "", List.of(call)), usage, LlmClient.End.COMPLETE);
    }

    private LlmClient.ModelResponse conclusion(TokenUsage usage) {
        return new LlmClient.ModelResponse(new AssistantMessage("结论"), usage, LlmClient.End.COMPLETE);
    }

    private AgentState parent(long maxTaskTokens) {
        return AgentState.create("task-1", "session-1", 1L, new AgentState.RunConfig(
                "goal", "test-model", "system prompt", "",
                List.of("subagent"), null, "all", 50, maxTaskTokens), 0L);
    }

    private SubAgentLoop.Result run(AgentState parent) {
        return loop.run(parent, "sub-1", "读完总结", List.of("document_read"));
    }

    private List<List<ModelToolDefinition>> toolsOfEachRound(int rounds) {
        ArgumentCaptor<List<ModelToolDefinition>> tools = ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(rounds)).complete(any(), any(), tools.capture());
        return tools.getAllValues();
    }
}
