package com.doc.agent.tool.memory;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.store.MemoryStore;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

// 删掉一条记忆。过时的记忆比没有记忆更糟——它会污染此后每一个会话。
@Component
public class ForgetTool implements AgentTool<ForgetArgs> {

    @Autowired
    private MemoryStore memoryStore;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("forget")
                .desc("删除一条不再成立的记忆，用于记忆过时或被用户否定时。"
                        + "name 取自 <memory> 中列出的记忆。")
                .args(ForgetArgs.class)
                .build();
    }

    @Override
    public AgentToolResult execute(ForgetArgs args, AgentState state) {
        String name = args.name();
        boolean removed = memoryStore.forget(state.getUserId(), name);

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("removed", removed);
        return AgentToolResult.success("forget",
                removed ? "已删除记忆: " + name : "记忆不存在: " + name, data);
    }
}

record ForgetArgs(
        @JsonPropertyDescription("要删除的记忆的 name") @NotBlank String name) {
}
