package com.doc.agentservice.agentloop;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.context.AssistantMessage;
import com.doc.agentservice.context.ChatMessage;
import com.doc.agentservice.llm.LlmClient;
import com.doc.agentservice.context.SystemMessage;
import com.doc.agentservice.context.ToolMessage;
import com.doc.agentservice.context.UserMessage;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.agentservice.prompt.PromptEngineeringService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class SubAgentLoop {

    private static final Logger log = LoggerFactory.getLogger(SubAgentLoop.class);

    private static final String DROPPED = "[已读取，要点见后续回复]";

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
        int latestBatchStart = messages.size();

        for (int round = 1; round <= maxRounds; round++) {
            boolean lastRound = round == maxRounds;
            if (lastRound) {
                messages.add(new UserMessage(prompts.subagentBudgetSpent()));
            }
            dropConsumedToolResults(messages, latestBatchStart);

            AssistantMessage assistant = modelClient.complete(
                    state.getConfig().model(), messages,
                    lastRound ? List.of() : toolRegistry.modelTools(tools)).message();
            messages.add(assistant);

            if (!assistant.content().isBlank()) {
                lastText = assistant.content();
            }
            if (!assistant.hasToolCalls()) {
                return new Result(lastText, round, lastRound);
            }

            // 一批调用全部回应：协议要求每个调用都有结果
            latestBatchStart = messages.size();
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

    private void dropConsumedToolResults(List<ChatMessage> messages, int latestBatchStart) {
        for (int i = 0; i < latestBatchStart; i++) {
            if (messages.get(i) instanceof ToolMessage consumed) {
                messages.set(i, new ToolMessage(consumed.toolCallId(), DROPPED));
            }
        }
    }
}
