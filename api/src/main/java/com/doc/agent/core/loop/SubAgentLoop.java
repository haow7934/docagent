package com.doc.agent.core.loop;

import com.doc.agent.core.context.ContextManager;
import com.doc.agent.core.llm.LlmClient;
import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.message.ChatMessage;
import com.doc.agent.core.message.SystemMessage;
import com.doc.agent.core.message.ToolMessage;
import com.doc.agent.core.message.UserMessage;
import com.doc.agent.core.prompt.PromptEngineeringService;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * 子 Agent 的循环。消息链只在内存里，读过的原文留到子任务结束，写结论时直接引用；
 * 结束后整条链丢弃，只把结论交回主 Agent。
 */
@Component
public class SubAgentLoop {

    private static final Logger log = LoggerFactory.getLogger(SubAgentLoop.class);

    @Autowired
    private ContextManager contextManager;
    @Autowired
    private LlmClient modelClient;
    @Autowired
    private PromptEngineeringService prompts;
    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private AgentToolGateway toolGateway;
    @Autowired
    private ObjectMapper objectMapper;

    @Value("${ai.agent.subagent.max-rounds}")
    private int maxRounds;

    public record Result(String answer, int rounds, boolean truncated) {
    }

    public Result run(AgentState parent,
                      String subRunId,
                      String instruction,
                      List<String> tools) {
        AgentState state = subState(parent, subRunId, instruction, tools);
        List<ChatMessage> messages = new ArrayList<>();
        messages.add(new SystemMessage(prompts.subagentSystemPrompt()));
        messages.add(new UserMessage(instruction));

        String lastText = "";

        for (int round = 1; round <= maxRounds; round++) {
            // 用量记在发起它的运行上，那次运行的 token 用完了，子 Agent 也收尾；
            // 消息链快占满窗口时同样收尾，不压缩：这条链不入库，压缩掉的原文取不回来
            boolean lastRound = round == maxRounds
                    || parent.tokensExhausted()
                    || contextManager.nearlyFull(messages);
            if (lastRound) {
                messages.add(new UserMessage(prompts.subagentBudgetSpent()));
            }

            LlmClient.ModelResponse response = modelClient.complete(
                    state.getConfig().model(), messages,
                    lastRound ? List.of() : toolRegistry.modelTools(tools));
            parent.chargeSubAgentCall(response.usage());
            AssistantMessage assistant = response.message();
            messages.add(assistant);

            if (!assistant.content().isBlank()) {
                lastText = assistant.content();
            }
            if (!assistant.hasToolCalls()) {
                return new Result(lastText, round, lastRound);
            }

            // 一批调用全部回应：协议要求每个调用都有结果
            for (AssistantMessage.ToolCall call : assistant.toolCalls()) {
                AgentToolResult result = toolGateway.execute(call, state, false);
                messages.add(new ToolMessage(call.id(), objectMapper.valueToTree(result).toString()));
            }
        }

        log.warn("子检索未在 {} 轮内收敛: subRunId={}", maxRounds, subRunId);
        return new Result(lastText, maxRounds, true);
    }

    private AgentState subState(AgentState parent,
                                String subRunId,
                                String goal,
                                List<String> tools) {
        AgentState.RunConfig parentConfig = parent.getConfig();
        AgentState.RunConfig config = new AgentState.RunConfig(
                goal,
                parentConfig.model(),
                prompts.subagentSystemPrompt(),
                tools,
                parentConfig.documentId(),
                parentConfig.workspace(),
                maxRounds);
        return AgentState.create(
                parent.getTaskId() + "#" + subRunId,
                parent.getSessionId(),
                parent.getUserId(),
                config,
                System.currentTimeMillis());
    }
}
