package com.doc.agentservice.agentloop;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonMappingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.agentservice.tool.AgentToolDefinition;
import com.doc.agentservice.tool.AgentToolRegistry;
import com.doc.agentservice.context.AssistantMessage;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.hibernate.validator.HibernateValidator;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 网关：一次工具调用的校验、审批和分发，都在服务端做。
 *
 * <p>参数来自模型，按不可信输入对待：先转成工具的参数 record、按注解校验，再分发。</p>
 */
@Component
public class AgentToolGateway {

    @Autowired
    private AgentToolRegistry toolRegistry;
    @Autowired
    private ObjectMapper objectMapper;

    /** 报错固定用中文，和工具描述同一种语言，不随服务器的语言环境变 */
    private final Validator validator = Validation.byProvider(HibernateValidator.class)
            .configure()
            .defaultLocale(Locale.SIMPLIFIED_CHINESE)
            .buildValidatorFactory()
            .getValidator();

    @Value("${ai.agent.max-tool-result-chars}")
    private int maxToolResultChars;

    /** @param approved 用户批准过这次调用（按调用 id） */
    public AgentToolResult execute(AssistantMessage.ToolCall call,
                                   AgentState state,
                                   boolean approved) {
        String toolName = call.name();
        AgentToolDefinition definition = toolRegistry.get(toolName);
        if (definition == null) {
            return AgentToolResult.error(toolName, "没有这个工具：" + toolName);
        }
        if (!state.getConfig().availableTools().contains(toolName)) {
            return AgentToolResult.error(toolName, "这次任务不能用这个工具：" + toolName);
        }

        try {
            Map<String, Object> params;
            try {
                params = parseArguments(call.arguments());
            } catch (JsonProcessingException e) {
                // Jackson 的原文是英文、带位置信息，对模型没用
                return AgentToolResult.error(toolName, "参数不是合法的 JSON 对象");
            }

            // 转成工具的参数 record，再按字段上的注解校验
            Object args;
            try {
                args = objectMapper.convertValue(params, definition.getArgsType());
            } catch (IllegalArgumentException e) {
                // 类型对不上（数字写成了别的、不在枚举里的值）：Jackson 的原文太长，只告诉模型是哪个参数
                String field = e.getCause() instanceof JsonMappingException mapping && !mapping.getPath().isEmpty()
                        ? mapping.getPath().get(0).getFieldName()
                        : "参数";
                return AgentToolResult.error(toolName, "参数不对：" + field + " 的类型或取值不对");
            }
            Set<ConstraintViolation<Object>> violations = validator.validate(args);
            if (!violations.isEmpty()) {
                return AgentToolResult.error(toolName, "参数不对：" + violations.stream()
                        .map(violation -> violation.getPropertyPath() + " " + violation.getMessage())
                        .sorted()
                        .collect(Collectors.joining("；")));
            }

            AgentToolResult outOfScope = scopeError(toolName, params, state);
            if (outOfScope != null) {
                return outOfScope;
            }

            // 要审批而还没批准：不执行，运行停下等用户。批准按调用 id 认，
            // 续接时执行的就是停下时记在会话记录里的那次调用，参数不会变
            if (definition.isRequiresApproval() && !approved) {
                return AgentToolResult.needsApproval(toolName);
            }

            // 报错就作为结果交给模型，不在这里重跑：多数错误重跑一遍还是一样，模型看了错误自己改
            AgentToolResult result = toolRegistry.tool(toolName).execute(args, state);
            capResult(result);
            return result;
        } catch (Exception e) {
            return AgentToolResult.error(toolName, e.getMessage());
        }
    }

    /**
     * 把一条工具结果限制在一定字数内。
     *
     * <p>工具结果进了消息链就一直在，之后每轮都重发，不设上限就是每轮都多付一次。
     * 能产出大量文本的工具各自有限制（读文档、抓网页只返回一段），这里是兜底，
     * 也管以后新加的工具。</p>
     *
     * <p>整条结果按顺序共用一份预算，不按单个值分别截：二十段各截到上限还是二十倍。
     * 预算外的部分换成标记，让模型知道结果被截过，而不是以为它本来就这么短。</p>
     */
    private void capResult(AgentToolResult result) {
        Map<String, Object> data = result.getData();
        if (data.isEmpty()) {
            return;
        }
        CharBudget budget = new CharBudget(maxToolResultChars);
        Map<String, Object> capped = new LinkedHashMap<>();
        data.forEach((key, value) -> {
            Object kept = budget.keepWhatFits(value);
            if (kept != null) {
                capped.put(key, kept);
            }
        });
        if (budget.spent()) {
            capped.put("truncated", true);
        }
        result.setData(capped);
    }

    private Map<String, Object> parseArguments(String arguments) throws JsonProcessingException {
        if (arguments == null || arguments.isBlank()) {
            return new LinkedHashMap<>();
        }
        return objectMapper.readValue(
                arguments, new TypeReference<LinkedHashMap<String, Object>>() { });
    }

    private AgentToolResult scopeError(String toolName,
                                       Map<String, Object> params,
                                       AgentState state) {
        if (!"current".equals(state.getConfig().workspace())) {
            return null;
        }
        Object documentId = params.get("documentId");
        if (documentId == null
                || String.valueOf(documentId).equals(state.getConfig().documentId())) {
            return null;
        }
        return AgentToolResult.error(toolName, "这次任务只能操作文档 " + state.getConfig().documentId()
                + "，不能动文档 " + documentId + "。要操作它，先请用户把那篇文档挂到对话上。");
    }

    /**
     * 一条结果的字数预算，按遍历值的顺序扣。可变、一次性：每条结果新建一个，用完就扔。
     */
    private static final class CharBudget {

        /** 截断标记，模型能认出它不是内容本身 */
        private static final String CUT = "…[truncated]";

        private int remaining;

        CharBudget(int chars) {
            this.remaining = chars;
        }

        boolean spent() {
            return remaining <= 0;
        }

        /**
         * @return {@code value} 能放下的部分；预算用完返回 null，调用方直接不放这一项。
         *         不给每个丢掉的值都打标记：标记本身也占预算，二十段各两个字段就是
         *         四十个标记，小预算大半花在这上面
         */
        Object keepWhatFits(Object value) {
            if (spent()) {
                return null;
            }
            if (value instanceof String text) {
                return keepWhatFitsOf(text);
            }
            if (value instanceof Map<?, ?> map) {
                Map<String, Object> kept = new LinkedHashMap<>();
                map.forEach((key, item) -> {
                    Object entry = keepWhatFits(item);
                    if (entry != null) {
                        kept.put(String.valueOf(key), entry);
                    }
                });
                return kept;
            }
            if (value instanceof List<?> list) {
                List<Object> kept = new ArrayList<>(list.size());
                for (Object item : list) {
                    Object entry = keepWhatFits(item);
                    if (entry == null) {
                        break;
                    }
                    kept.add(entry);
                }
                return kept;
            }
            // 标量不计数：数字和布尔值撑不大结果
            return value;
        }

        private String keepWhatFitsOf(String text) {
            if (text.length() <= remaining) {
                remaining -= text.length();
                return text;
            }
            // 不从代理对中间截开
            int end = remaining;
            if (end > 0 && Character.isHighSurrogate(text.charAt(end - 1))) {
                end--;
            }
            String kept = text.substring(0, end);
            remaining = 0;
            return kept + CUT;
        }
    }
}
