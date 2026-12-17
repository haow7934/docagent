package com.doc.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.task.TaskEventStream;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.model.Checkpoint;
import com.doc.agentservice.prompt.PromptEngineeringService;
import com.doc.agentservice.context.AutoCompactor;
import com.doc.agentservice.context.ContextManager;
import com.doc.agentservice.context.MicroCompactor;
import com.doc.agentservice.session.SessionManager;
import com.doc.agentservice.task.CheckpointStore;
import com.doc.agentservice.tool.AgentToolDefinition;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.context.ModelToolDefinition;
import com.doc.agentservice.context.TokenUsage;
import com.openai.core.http.Headers;
import com.openai.errors.UnexpectedStatusCodeException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.ChatMessage;
import com.doc.agentservice.context.UserMessage;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 一轮：模型流式回复，每个调用一收完整就开始执行，回复和结果在这一轮结束时一起记下。
 * 需要用户处理的调用收集起来，不结束这一轮，一轮只打断用户一次。
 *
 * <p>循环用真实的五步跑，只替换掉进程外的东西：模型、存储、工具。</p>
 */
class AgentLoopBatchTest {

    private AgentLoop runner;
    private AgentToolGateway toolGateway;
    private ContextManager contextManager;
    private SessionManager sessionManager;
    private CheckpointStore checkpointStore;
    private LlmClient modelClient;
    private AgentToolRegistry toolRegistry;
    private TaskEventStream events;

    @BeforeEach
    void setUp() {
        toolGateway = mock(AgentToolGateway.class);
        sessionManager = mock(SessionManager.class);
        checkpointStore = mock(CheckpointStore.class);
        modelClient = mock(LlmClient.class);
        toolRegistry = mock(AgentToolRegistry.class);
        events = mock(TaskEventStream.class);

        when(checkpointStore.save(any())).thenReturn(true);
        when(checkpointStore.commit(any(), any())).thenCallRealMethod();
        when(toolRegistry.modelTools(any())).thenReturn(List.of(
                new ModelToolDefinition("web_search", "search", Map.of())));
        // web_search、text_analyze 和真实的一样是只读的，同一轮里一起跑；其余的按写排队
        when(toolRegistry.get(anyString())).thenAnswer(invocation -> {
            String name = invocation.getArgument(0);
            AgentToolDefinition.Builder tool = AgentToolDefinition.tool(name);
            return List.of("web_search", "text_analyze").contains(name) ? tool.readOnly().build() : tool.build();
        });

        // 链本身来自会话记录，这里替换掉；prepare() 怎么处理它是真实的
        contextManager = spy(new ContextManager());
        doAnswer(invocation -> new ArrayList<>()).when(contextManager).buildMessages(any());
        ReflectionTestUtils.setField(contextManager, "autoCompactor", mock(AutoCompactor.class));
        ReflectionTestUtils.setField(contextManager, "microCompactor", mock(MicroCompactor.class));
        ReflectionTestUtils.setField(contextManager, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", 1_000_000L);
        ReflectionTestUtils.setField(contextManager, "charsPerToken", 1.5);
        ReflectionTestUtils.setField(contextManager, "compactAtRatio", 0.9);
        ReflectionTestUtils.setField(contextManager, "compactTargetRatio", 0.8);
        ReflectionTestUtils.setField(contextManager, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(
                contextManager, "promptEngineeringService", new PromptEngineeringService());

        ModelCaller modelCaller = new ModelCaller();
        ReflectionTestUtils.setField(modelCaller, "modelClient", modelClient);
        ReflectionTestUtils.setField(modelCaller, "contextManager", contextManager);
        ReflectionTestUtils.setField(modelCaller, "events", events);

        ToolExecutor toolExecutor = new ToolExecutor(4);
        ReflectionTestUtils.setField(toolExecutor, "toolGateway", toolGateway);
        ReflectionTestUtils.setField(toolExecutor, "toolRegistry", toolRegistry);
        ReflectionTestUtils.setField(toolExecutor, "events", events);

        StateUpdater stateUpdater = new StateUpdater();
        ReflectionTestUtils.setField(stateUpdater, "sessionManager", sessionManager);
        ReflectionTestUtils.setField(stateUpdater, "objectMapper", new ObjectMapper());

        ExitPolicy exitPolicy = new ExitPolicy();
        ReflectionTestUtils.setField(exitPolicy, "maxSameCallFailures", 2);

        runner = new AgentLoop();
        ReflectionTestUtils.setField(runner, "contextManager", contextManager);
        ReflectionTestUtils.setField(runner, "modelCaller", modelCaller);
        ReflectionTestUtils.setField(runner, "exitPolicy", exitPolicy);
        ReflectionTestUtils.setField(runner, "toolExecutor", toolExecutor);
        ReflectionTestUtils.setField(runner, "stateUpdater", stateUpdater);
        ReflectionTestUtils.setField(runner, "checkpointStore", checkpointStore);
    }

    /**
     * 需要用户处理的调用收集起来，不结束这一批：其余的照常记下，用户只被问一次。
     * 收集的调用不写记录，所以它在链上保持没有回应，留给续接。
     */
    @Test
    void recordsTheRestOfTheBatchWhenOneCallNeedsTheUser() {
        model(reply(call("call-ask", "ask_user"), call("call-search", "web_search")));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenAnswer(invocation -> {
                    AssistantMessage.ToolCall call = invocation.getArgument(0);
                    return "call-ask".equals(call.id())
                            ? AgentToolResult.needsAnswer("ask_user")
                            : AgentToolResult.success("web_search", "ok", Map.of());
                });

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager).appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getValue()).isEqualTo("call-search");
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-ask");
    }

    /**
     * 这一轮的调用跑完才记下：先回复，再结果。工具还在跑时，这一轮什么都没记。
     */
    @Test
    void recordsTheReplyAndItsResultsTogetherAtTheEndOfTheRound() {
        model(reply(call("call-1", "web_search")), new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        runner.run(checkpoint(running()), Map.of(), List.of());

        InOrder order = inOrder(toolGateway, sessionManager);
        order.verify(toolGateway).execute(any(), any(), anyBoolean());
        order.verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        order.verify(sessionManager).appendTool(any(), any(), eq("call-1"), any(), any());
        // 最终回答也记下，单独算一轮
        verify(sessionManager, times(2)).appendAssistant(any(), any(), any(), any(), any());
    }

    /**
     * 执行是并发的，记录不是。第一个调用等着时第二个已经在跑，latch 才放得开（串行执行永远到不了），
     * 记录仍按模型声明的顺序。
     */
    @Test
    void recordsInTheOrderTheModelDeclaredHoweverTheCallsInterleave() {
        model(reply(call("call-slow", "web_search"), call("call-fast", "text_analyze")),
                new AssistantMessage("done"));
        CountDownLatch fastStarted = new CountDownLatch(1);
        AtomicBoolean ranTogether = new AtomicBoolean();
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-slow".equals(call.id())) {
                ranTogether.set(fastStarted.await(5, TimeUnit.SECONDS));
            } else {
                fastStarted.countDown();
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(ranTogether).isTrue();
        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2))
                .appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-slow", "call-fast");
    }

    /**
     * 调用跑完马上推出去，不等整批。慢的调用要等快的结果推出去之后才返回。
     */
    @Test
    void publishesEachResultAsSoonAsItsCallFinishes() {
        model(reply(call("call-slow", "web_search"), call("call-fast", "text_analyze")),
                new AssistantMessage("done"));
        CountDownLatch fastPublished = new CountDownLatch(1);
        doAnswer(invocation -> {
            Map<String, Object> data = invocation.getArgument(2);
            if ("call-fast".equals(data.get("toolCallId"))) {
                fastPublished.countDown();
            }
            return null;
        }).when(events).publish(anyString(), eq("step_tool"), anyMap());
        AtomicBoolean sawItFirst = new AtomicBoolean();
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-slow".equals(call.id())) {
                sawItFirst.set(fastPublished.await(5, TimeUnit.SECONDS));
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(sawItFirst).isTrue();
    }

    /**
     * 调用一收完整就开始执行，模型还在说。第一个已经在跑，第二个才交出去：
     * 等整条回复的循环永远放不开 latch。
     */
    @Test
    void startsEachCallBeforeTheModelHasFinished() {
        AssistantMessage.ToolCall first = call("call-1", "web_search");
        AssistantMessage.ToolCall second = call("call-2", "web_search");
        CountDownLatch firstRunning = new CountDownLatch(1);
        AtomicBoolean startedEarly = new AtomicBoolean();
        when(modelClient.stream(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    LlmClient.StreamListener listener = invocation.getArgument(3);
                    listener.onToolCall(first);
                    startedEarly.set(firstRunning.await(5, TimeUnit.SECONDS));
                    listener.onToolCall(second);
                    return new LlmClient.ModelResponse(
                            reply(first, second), TokenUsage.zero(), LlmClient.End.COMPLETE);
                })
                .thenReturn(new LlmClient.ModelResponse(
                        new AssistantMessage("done"), TokenUsage.zero(), LlmClient.End.COMPLETE));
        when(toolGateway.execute(any(), any(), anyBoolean())).thenAnswer(invocation -> {
            AssistantMessage.ToolCall call = invocation.getArgument(0);
            if ("call-1".equals(call.id())) {
                firstRunning.countDown();
            }
            return AgentToolResult.success(call.name(), "ok", Map.of());
        });

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(startedEarly).isTrue();
        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2)).appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-1", "call-2");
        assertThat(result.state().getStoppedReason()).isEqualTo("completed");
    }

    /**
     * 模型的输出逐片推出去；调用先推，之后才有它的结果。
     */
    @Test
    void streamsTheOutputAndAnnouncesEachCallBeforeItsResult() {
        AssistantMessage.ToolCall search = call("call-1", "web_search");
        when(modelClient.stream(any(), any(), any(), any()))
                .thenAnswer(invocation -> {
                    LlmClient.StreamListener listener = invocation.getArgument(3);
                    listener.onReasoning("先查");
                    listener.onText("我查一下");
                    listener.onToolCall(search);
                    return new LlmClient.ModelResponse(
                            new AssistantMessage("我查一下", "先查", List.of(search)),
                            TokenUsage.zero(), LlmClient.End.COMPLETE);
                })
                .thenReturn(new LlmClient.ModelResponse(
                        new AssistantMessage("done"), TokenUsage.zero(), LlmClient.End.COMPLETE));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        runner.run(checkpoint(running()), Map.of(), List.of());

        InOrder order = inOrder(events);
        order.verify(events).publish("task-1", "model_delta", Map.of("kind", "reasoning", "text", "先查"));
        order.verify(events).publish("task-1", "model_delta", Map.of("kind", "text", "text", "我查一下"));
        order.verify(events).publish("task-1", "tool_call", Map.of(
                "toolCallId", "call-1", "toolName", "web_search", "arguments", "{}"));
        order.verify(events).publish(eq("task-1"), eq("step_tool"), anyMap());
    }

    /**
     * 调用交出去之后流断开了。这个调用已经跑过，运行结束前连同结果记下，链是完整的，下一条消息能接着用。
     */
    @Test
    void recordsTheCallsHandedOutBeforeTheStreamBroke() {
        model(new LlmClient.ModelResponse(
                reply(call("call-1", "web_search")), TokenUsage.zero(), LlmClient.End.INTERRUPTED));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), any(), any());
        verify(modelClient, times(1)).stream(any(), any(), any(), any());
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("model_stream_interrupted");
    }

    @Test
    void collectsEveryApprovalOfTheBatchIntoASinglePause() {
        model(reply(call("call-1", "document_delete"), call("call-2", "document_delete")));
        when(toolGateway.execute(any(), any(), anyBoolean())).thenReturn(AgentToolResult.needsApproval("document_delete"));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.WAITING_USER);
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::toolCallId)
                .containsExactly("call-1", "call-2");
        assertThat(result.state().getPendingInteractions())
                .extracting(AgentState.Pending::kind)
                .containsOnly(AgentState.Pending.Kind.APPROVAL);
        // 两个调用都没有回应，留在链上；也都不计费，续接时执行才计
        verify(sessionManager).appendAssistant(any(), any(), any(), any(), any());
        verify(sessionManager, never()).appendTool(any(), any(), any(), any(), any());
        assertThat(result.state().getBudget().toolCallsUsed()).isZero();
    }

    /** 批准只对它指定的那次调用有效。 */
    @Test
    void matchesGrantsBackToTheCallsTheyWereGivenFor() {
        pending(call("call-1", "document_delete"), call("call-2", "document_delete"));
        model(new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("document_delete", "deleted", Map.of()));

        AgentState paused = running();
        paused.pause(List.of(
                AgentState.Pending.approval("call-1", "document_delete"),
                AgentState.Pending.approval("call-2", "document_delete")));

        runner.run(checkpoint(paused), Map.of(), List.of("call-2"));

        ArgumentCaptor<AssistantMessage.ToolCall> calls = ArgumentCaptor.forClass(AssistantMessage.ToolCall.class);
        ArgumentCaptor<Boolean> granted = ArgumentCaptor.forClass(Boolean.class);
        verify(toolGateway, times(2)).execute(calls.capture(), any(), granted.capture());
        // call-1 没批，按未批准执行，会被重新要求审批。整批同时跑，谁先跑不说明问题
        Map<String, Boolean> byCall = new LinkedHashMap<>();
        for (int i = 0; i < 2; i++) {
            byCall.put(calls.getAllValues().get(i).id(), granted.getAllValues().get(i));
        }
        assertThat(byCall).containsEntry("call-1", false).containsEntry("call-2", true);
        // 停下的那条回复已经记过了，续接只补结果
        verify(sessionManager, times(1)).appendAssistant(any(), any(), any(), any(), any());
    }

    @Test
    void answersEveryQuestionOfAPausedBatchBeforeRebuildingTheChain() {
        pending();
        model(new AssistantMessage("done"));

        AgentState paused = running();
        paused.pause(List.of(
                AgentState.Pending.askUser("call-1", "ask_user"),
                AgentState.Pending.askUser("call-2", "ask_user")));

        Checkpoint result = runner.run(checkpoint(paused),
                Map.of("call-1", "第一个答案", "call-2", "第二个答案"), List.of());

        ArgumentCaptor<String> appended = ArgumentCaptor.forClass(String.class);
        verify(sessionManager, times(2))
                .appendTool(any(), any(), appended.capture(), any(), any());
        assertThat(appended.getAllValues()).containsExactly("call-1", "call-2");
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.SUCCEEDED);
    }

    /**
     * 用掉最后一轮的那一轮仍然跑完整批：跑一半会在链上留下没有回应的调用。下一轮不给工具，
     * 并告诉模型原因，运行以已有的回答结束，而不是报错。
     */
    @Test
    void overrunsBudgetThenAnswersWithoutTools() {
        model(reply(call("call-1", "web_search"), call("call-2", "web_search")),
                new AssistantMessage("目前只能说到这里"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running(1)), Map.of(), List.of());

        verify(toolGateway, times(2)).execute(any(), any(), anyBoolean());
        assertThat(result.state().getBudget().toolCallsUsed()).isEqualTo(2);

        ArgumentCaptor<List<ModelToolDefinition>> tools =
                ArgumentCaptor.forClass(List.class);
        ArgumentCaptor<List<ChatMessage>> sent = ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(2)).stream(any(), sent.capture(), tools.capture(), any());
        assertThat(tools.getValue()).isEmpty();
        // 系统提示词说有的工具悄悄撤掉，模型会当成故障，所以撤掉的那一轮要说明原因
        assertThat(sent.getValue()).extracting(ChatMessage::content)
                .anyMatch(text -> text != null && text.contains("轮数已用完"));

        assertThat(result.state().getStatus())
                .isEqualTo(AgentState.TaskStatus.SUCCEEDED);
        assertThat(result.state().getStoppedReason()).isEqualTo("budget_exhausted");
        assertThat(result.state().getAnswer()).isEqualTo("目前只能说到这里");
    }

    /** 预算还有，下一轮照常给工具。 */
    @Test
    void keepsToolsWhileBudgetRemains() {
        model(reply(call("call-1", "web_search"), call("call-2", "web_search")),
                new AssistantMessage("done"));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.success("web_search", "ok", Map.of()));

        Checkpoint result = runner.run(checkpoint(running(6)), Map.of(), List.of());

        ArgumentCaptor<List<ModelToolDefinition>> tools =
                ArgumentCaptor.forClass(List.class);
        verify(modelClient, times(2)).stream(any(), any(), tools.capture(), any());
        assertThat(tools.getValue()).isNotEmpty();
        assertThat(result.state().getBudget().toolCallsUsed()).isEqualTo(2);
        assertThat(result.state().getStoppedReason()).isEqualTo("completed");
    }

    /** 回答写到一半被截断：记下来，但不当成正常答复。 */
    @Test
    void endsAsTruncatedWhenTheAnswerHitTheOutputLimit() {
        model(new LlmClient.ModelResponse(
                new AssistantMessage("写到一半"), TokenUsage.zero(), LlmClient.End.TRUNCATED));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("output_truncated");
        verify(sessionManager).appendAssistant(any(), any(), eq("写到一半"), any(), any());
    }

    /**
     * 某一步做不下去，运行按它给的原因结束。这里链超出窗口、又没有更早的轮次可以大压缩，模型不会被调用。
     */
    @Test
    void endsWithTheReasonAStepStoppedOn() {
        doAnswer(invocation -> new ArrayList<>(List.of(new UserMessage("很长的文档".repeat(20)))))
                .when(contextManager).buildMessages(any());
        ReflectionTestUtils.setField(contextManager, "contextWindowTokens", 10L);

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(modelClient, never()).stream(any(), any(), any(), any());
        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo("context_exhausted");
    }

    /**
     * 模型一直原样发同一个失败的调用：前 2 次执行；第 3 次不执行，结果里提示换方法，运行继续；
     * 第 4 次还是原样发，不执行，这一轮跑完就停。
     */
    @Test
    void refusesACallThatKeptFailingThenStopsWhenItComesBackAgain() {
        model(reply(call("call-1", "web_search")));
        when(toolGateway.execute(any(), any(), anyBoolean()))
                .thenReturn(AgentToolResult.error("web_search", "搜索服务不可用"));

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        verify(toolGateway, times(2)).execute(any(), any(), anyBoolean());
        verify(modelClient, times(4)).stream(any(), any(), any(), any());
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), eq("web_search"),
                contains("未执行：同样的工具和参数已经连续失败 2 次，再发结果也一样。不要原样重发，换参数或换工具。"));
        verify(sessionManager).appendTool(any(), any(), eq("call-1"), eq("web_search"),
                contains("已经连续失败 3 次"));
        assertThat(result.state().getStoppedReason()).isEqualTo("repeated_tool_failure");
    }

    /**
     * 重发还是同一个结果的错误按原因结束；限流和服务端出错是 SDK 重试用完之后才到这里的，
     * 仍算运行失败。
     */
    @ParameterizedTest
    @CsvSource({
            "401, model_auth_failed",
            "403, model_auth_failed",
            "402, model_balance_insufficient",
            "400, model_request_rejected",
            "404, model_request_rejected",
            "422, model_request_rejected",
            "429, run_failed",
            "503, run_failed"
    })
    void endsWithTheReasonTheModelServiceGave(int status, String reason) {
        when(modelClient.stream(any(), any(), any(), any())).thenThrow(
                UnexpectedStatusCodeException.builder()
                        .statusCode(status)
                        .headers(Headers.builder().build())
                        .build());

        Checkpoint result = runner.run(checkpoint(running()), Map.of(), List.of());

        assertThat(result.state().getStatus()).isEqualTo(AgentState.TaskStatus.FAILED);
        assertThat(result.state().getStoppedReason()).isEqualTo(reason);
    }

    /** 模型每轮的回复，按顺序，每条都完整说完。 */
    private void model(AssistantMessage first, AssistantMessage... rest) {
        LlmClient.ModelResponse[] responses = new LlmClient.ModelResponse[rest.length + 1];
        responses[0] = new LlmClient.ModelResponse(first, TokenUsage.zero(), LlmClient.End.COMPLETE);
        for (int i = 0; i < rest.length; i++) {
            responses[i + 1] = new LlmClient.ModelResponse(rest[i], TokenUsage.zero(), LlmClient.End.COMPLETE);
        }
        model(responses);
    }

    /**
     * 模型每轮的响应，最后一条重复使用。按客户端的方式流式推出：先正文，再按顺序推每个调用。
     */
    private void model(LlmClient.ModelResponse... responses) {
        Deque<LlmClient.ModelResponse> queue = new ArrayDeque<>(List.of(responses));
        when(modelClient.stream(any(), any(), any(), any())).thenAnswer(invocation -> {
            LlmClient.StreamListener listener = invocation.getArgument(3);
            LlmClient.ModelResponse response = queue.size() > 1 ? queue.poll() : queue.peek();
            if (!response.message().content().isEmpty()) {
                listener.onText(response.message().content());
            }
            response.message().toolCalls().forEach(listener::onToolCall);
            return response;
        });
    }

    /** 暂停的运行在链上留下的、没有回应的调用。 */
    private void pending(AssistantMessage.ToolCall... calls) {
        doReturn(List.of(calls)).when(contextManager).pendingToolCalls(any(List.class));
    }

    private AssistantMessage reply(AssistantMessage.ToolCall... calls) {
        return new AssistantMessage("", "", List.of(calls));
    }

    private AssistantMessage.ToolCall call(String id, String name) {
        return new AssistantMessage.ToolCall(id, name, "{}");
    }

    private Checkpoint checkpoint(AgentState state) {
        return Checkpoint.initial(state, 1_000L);
    }

    private AgentState running() {
        return running(6);
    }

    private AgentState running(int maxIterations) {
        AgentState.RunConfig config = new AgentState.RunConfig(
                "delete them", "test-model", "system prompt",
                List.of("web_search", "ask_user", "document_delete"),
                null, "all", maxIterations);
        return AgentState.create(
                "task-1", "session-1", 1L, config, 0L);
    }
}
