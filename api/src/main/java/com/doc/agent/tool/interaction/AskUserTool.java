package com.doc.agent.tool.interaction;

import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentTool;
import com.doc.agent.core.tool.AgentToolDefinition;
import com.doc.agent.core.tool.AgentToolResult;
import com.fasterxml.jackson.annotation.JsonPropertyDescription;
import jakarta.validation.constraints.NotBlank;
import org.springframework.stereotype.Component;

/**
 * 停下运行向用户提问。
 *
 * <p>返回 {@code needsAnswer} 而不是结果：这次调用记为待处理，运行暂停；任务继续时，用户的回答作为这次调用的工具结果写回。
 * 问题和候选项直接从调用参数里给到用户。</p>
 */
@Component
public class AskUserTool implements AgentTool<AskUserArgs> {

    @Override
    public AgentToolDefinition definition() {
        return AgentToolDefinition.tool("ask_user")
                .desc("向用户提问并暂停任务，用户回答后继续。仅用于两种情况："
                        + "缺少必需且无法推断的信息；几种理解差异很大且误判代价高（如删除对象无法唯一确定）。"
                        + "能按最合理的理解执行的，直接执行。问题一次提完，尽量给出候选项。")
                .args(AskUserArgs.class)
                .readOnly()
                .build();
    }

    @Override
    public AgentToolResult execute(AskUserArgs args, AgentState state) {
        return AgentToolResult.needsAnswer("ask_user");
    }
}

// 工具本身不读这些参数：前端从调用参数里取问题和候选项给用户看。
record AskUserArgs(
        @JsonPropertyDescription("需要向用户澄清的问题") @NotBlank String question,
        @JsonPropertyDescription("本次缺失的字段名，逗号分隔，可选") String missingFields,
        @JsonPropertyDescription("可供用户选择的候选项，分号分隔，可选") String options) {
}
