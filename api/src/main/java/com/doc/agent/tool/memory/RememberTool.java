package com.doc.agent.tool.memory;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.entity.Memory;
import com.doc.agent.entity.MemoryType;
import com.doc.agent.store.MemoryStore;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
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
    private MemoryStore memoryStore;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("remember")
                .desc("记录一条会影响后续行为的用户事实，跨会话有效。"
                        + "判断标准：删除这条记忆后，后续行为是否会改变？不会改变则不记录。"
                        + "不记录事件经过、任务结果、文档正文，这些已有其他记录。"
                        + "name 使用稳定的 kebab-case，同名会覆盖：修改已有记忆时沿用原 name，不新建。")
                .args(RememberArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(RememberArgs args, AgentState state) {
        Memory memory = new Memory();
        memory.setUserId(state.getUserId());
        memory.setName(args.name());
        memory.setType(args.type().name());
        memory.setContent(args.content());
        memory.setDocumentId(args.documentId());
        memory.setSourceTaskId(state.getTaskId());

        Memory saved = memoryStore.remember(memory);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", saved.getName());
        data.put("type", saved.getType());
        data.put("content", saved.getContent());
        return AgentToolResult.success("remember", "已写入记忆: " + saved.getName(), data);
    }
}

record RememberArgs(
        @JsonPropertyDescription("kebab-case 标识，如 summary-length") @NotBlank @Size(max = 64) String name,
        @JsonPropertyDescription("记忆类型：preference 希望怎么做；constraint 不允许做什么；"
                + "profile 用户是谁，如岗位、部门、文档的读者；"
                + "background 用户提到的项目、代号、资料指什么") @NotNull MemoryType type,
        @JsonPropertyDescription("一句话。偏好和约束写成祈使句，如“摘要一律控制在 100 字内”；"
                + "身份和背景写成陈述句，如“用户是产品经理”") @NotBlank @Size(max = 500) String content,
        @JsonPropertyDescription("仅对某篇文档成立时填写；对所有文档成立时留空") String documentId) {
}
