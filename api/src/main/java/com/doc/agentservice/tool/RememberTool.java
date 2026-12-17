package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.memory.AgentMemory;
import com.doc.agentservice.memory.AgentMemoryStore;
import com.doc.agentservice.memory.MemoryType;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 记住一条跨会话的用户事实。
 *
 * <p>不走审批：写记忆不销毁任何东西，工具日志里可见，写错了有 forget。</p>
 */
@Component
public class RememberTool implements AgentTool<RememberArgs> {

    @Autowired
    private AgentMemoryStore memoryStore;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("remember")
                .desc("记住一条会改变以后行为的用户事实，跨会话有效。"
                        + "判据：删掉它下次行为会不会变？不会变就别记。"
                        + "不要记发生过什么、任务结果、文档正文——这些别处已有。"
                        + "name 用稳定的 kebab-case，同名会覆盖：改一条偏好请沿用原 name，不要新造。")
                .args(RememberArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(RememberArgs args, AgentState state) {
        AgentMemory memory = new AgentMemory();
        memory.setUserId(state.getUserId());
        memory.setName(args.name());
        memory.setType(args.type().name());
        memory.setContent(args.content());
        memory.setDocumentId(args.documentId());
        memory.setSourceTaskId(state.getTaskId());

        AgentMemory saved = memoryStore.remember(memory);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", saved.getName());
        data.put("type", saved.getType());
        data.put("content", saved.getContent());
        return AgentToolResult.success("remember", "已记住: " + saved.getName(), data);
    }
}

record RememberArgs(
        @JsonPropertyDescription("kebab-case 标识，如 summary-length") @NotBlank @Size(max = 64) String name,
        @JsonPropertyDescription("记忆类型") @NotNull MemoryType type,
        @JsonPropertyDescription("一句祈使句，如“摘要一律控制在 100 字内”") @NotBlank @Size(max = 500) String content,
        @JsonPropertyDescription("只对某篇文档成立时填它；对所有文档都成立就留空") String documentId) {
}
