package com.doc.agentservice.tool;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import com.doc.agentservice.memory.AgentMemoryStore;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 删掉一条记忆。过时的记忆比没有记忆更糟——它会污染此后每一个会话。
 */
@Component
public class ForgetTool implements AgentTool<ForgetArgs> {

    @Autowired
    private AgentMemoryStore memoryStore;

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("forget")
                .desc("删掉一条不再成立的记忆。记忆过时或被用户推翻时用它，"
                        + "name 取自 <memory> 里列出的记忆。")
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
                removed ? "已忘记: " + name : "没有这条记忆: " + name, data);
    }
}

record ForgetArgs(
        @JsonPropertyDescription("要删除的记忆的 name") @NotBlank String name) {
}
