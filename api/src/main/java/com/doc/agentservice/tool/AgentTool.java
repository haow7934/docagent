package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;

/**
 * Agent 能调用的一个工具。
 *
 * <p>每个实现都是 Spring bean，启动时由 {@link AgentToolRegistry} 发现，Schema 和策略标记自带，
 * 所以加工具只需新建一个类。</p>
 *
 * @param <A> 参数的 record，写在工具类所在的文件里、类的后面，如 {@code DocumentReadArgs}
 */
public interface AgentTool<A> {

    /** 工具的 Schema 和策略，构建注册表时读一次。 */
    AgentToolDefinition definition();

    /** 执行一次调用。网关已把模型给的参数转成 {@code A}，并按声明的 Schema 校验过。 */
    AgentToolResult execute(A args, AgentState state);
}
