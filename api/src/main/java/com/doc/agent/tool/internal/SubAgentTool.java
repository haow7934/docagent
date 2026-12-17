package com.doc.agent.tool.internal;

import com.doc.agent.core.loop.SubAgentLoop;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.annotation.PostConstruct;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;

@Component
public class SubAgentTool implements AgentTool<SubAgentArgs> {

    private static final List<String> SUB_TOOLS =
            List.of("document_list", "document_read", "document_search", "web_fetch");

    @Autowired
    private ObjectProvider<SubAgentLoop> subAgentLoop;

    @Value("${ai.agent.subagent.max-concurrent}")
    private int maxConcurrent;

    private Semaphore slots;

    @PostConstruct
    void initialize() {
        slots = new Semaphore(Math.max(1, maxConcurrent));
    }

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("subagent")
                .desc("将一项子任务委派给独立运行的 agent 执行。"
                        + "该 agent 拥有独立上下文，其执行过程不进入本次对话，仅返回结论与依据。"
                        + "可在同一轮中发起多个，彼此并行执行，同时最多 " + maxConcurrent + " 个；"
                        + "任务可按文档或按子问题拆分后分别委派。"
                        + "待处理的内容越多，委派的收益越高。"
                        + "该 agent 可列出并读取当前用户的业务文档和公开网页，无法修改任何内容。"
                        + "task 需完整描述任务目标、判断标准，以及结论中必须包含的内容。")
                .args(SubAgentArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(SubAgentArgs args, AgentState state) {
        String task = args.task();
        List<String> documentIds = documentIds(args.documentIds(), state);
        if (!slots.tryAcquire()) {
            return AgentToolResult.error("subagent",
                    "并行子任务已达上限，请减少同时委派的数量");
        }
        try {
            SubAgentLoop.Result result = subAgentLoop.getObject().run(
                    state,
                    UUID.randomUUID().toString(),
                    instruction(task, documentIds),
                    SUB_TOOLS);

            Map<String, Object> data = new LinkedHashMap<>();
            data.put("task", task);
            data.put("documentIds", documentIds);
            data.put("result", result.answer());
            data.put("rounds", result.rounds());
            if (result.truncated()) {
                data.put("budgetExhausted", true);
            }
            return AgentToolResult.success("subagent",
                    result.answer().isBlank() ? "子任务未得出结论" : "子任务完成", data);
        } finally {
            slots.release();
        }
    }

    private List<String> documentIds(String raw, AgentState state) {
        if (raw != null && !raw.isBlank()) {
            return Arrays.stream(raw.split(","))
                    .map(String::trim)
                    .filter(id -> !id.isEmpty())
                    .distinct()
                    .toList();
        }
        String current = state.getConfig().documentId();
        return current == null || current.isBlank() ? List.of() : List.of(current);
    }


    private String instruction(String task, List<String> documentIds) {
        return documentIds.isEmpty()
                ? task + "\n先用 document_list 找出相关文档，再读取。"
                : task + "\n可读取的文档ID：" + String.join("、", documentIds);
    }
}

record SubAgentArgs(
        @JsonPropertyDescription("子任务的完整描述：目标、判断标准、结论要求") @NotBlank String task,
        @JsonPropertyDescription("限定其可读取的文档范围，业务文档ID以英文逗号分隔；"
                + "缺省时由该 agent 自行检索需要读取的文档") String documentIds) {
}
