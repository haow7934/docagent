package com.doc.agentservice.context;

import java.util.Map;

/**
 * 与模型服务无关的工具定义。
 *
 * @param parameters 工具参数，JSON Schema 对象
 */
public record ModelToolDefinition(
        String name,
        String description,
        Map<String, Object> parameters
) {
}
