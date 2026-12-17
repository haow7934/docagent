package com.doc.agentservice.tool;

import com.fasterxml.jackson.core.type.TypeReference;
import com.github.victools.jsonschema.generator.Option;
import com.github.victools.jsonschema.generator.OptionPreset;
import com.github.victools.jsonschema.generator.SchemaGenerator;
import com.github.victools.jsonschema.generator.SchemaGeneratorConfigBuilder;
import com.github.victools.jsonschema.generator.SchemaVersion;
import com.github.victools.jsonschema.generator.impl.PropertySortUtils;
import com.github.victools.jsonschema.module.jackson.JacksonModule;
import com.github.victools.jsonschema.module.jackson.JacksonOption;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationModule;
import com.github.victools.jsonschema.module.jakarta.validation.JakartaValidationOption;
import com.doc.agentservice.context.ModelToolDefinition;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工具注册表：Agent 能用的全部工具，也是唯一把它们转成发给模型的工具定义的地方。
 *
 * <p>不认识任何具体工具：Spring 把所有 {@link AgentTool} bean 交给它建索引，加工具只新建类，不改这里。</p>
 *
 * <p>按名字排序，发给模型的工具列表每次启动都一样；bean 的发现顺序不固定。</p>
 */
@Component
public class AgentToolRegistry {

    private final Map<String, AgentToolDefinition> definitions = new LinkedHashMap<>();
    private final Map<String, AgentTool<?>> tools = new LinkedHashMap<>();
    /** 发给模型的工具定义，注册时生成好：生成器不是线程安全的，并发生成会把它内部的缓存改坏 */
    private final Map<String, ModelToolDefinition> modelTools = new LinkedHashMap<>();

    public AgentToolRegistry(List<AgentTool<?>> discovered) {
        // 参数 record 的 Schema：描述取 @JsonPropertyDescription，参数名和枚举值取 @JsonProperty，必填和范围取校验注解
        SchemaGeneratorConfigBuilder config =
                new SchemaGeneratorConfigBuilder(SchemaVersion.DRAFT_2020_12, OptionPreset.PLAIN_JSON)
                        .with(new JacksonModule(JacksonOption.FLATTENED_ENUMS_FROM_JSONPROPERTY))
                        .with(new JakartaValidationModule(JakartaValidationOption.NOT_NULLABLE_FIELD_IS_REQUIRED))
                        .with(Option.FORBIDDEN_ADDITIONAL_PROPERTIES_BY_DEFAULT)
                        .without(Option.SCHEMA_VERSION_INDICATOR);
        // 参数按 record 里声明的顺序列出（默认按字母排），必填的写在前面
        config.forTypesInGeneral().withPropertySorter(PropertySortUtils.SORT_PROPERTIES_FIELDS_BEFORE_METHODS);
        SchemaGenerator schemas = new SchemaGenerator(config.build());

        List<AgentTool<?>> ordered = new ArrayList<>(discovered);
        ordered.sort(Comparator.comparing(tool -> tool.definition().getName()));
        for (AgentTool<?> tool : ordered) {
            AgentToolDefinition definition = tool.definition();
            String name = definition.getName();
            if (definitions.put(name, definition) != null) {
                throw new IllegalStateException("duplicate agent tool: " + name);
            }
            tools.put(name, tool);
            modelTools.put(name, new ModelToolDefinition(name, definition.getDescription(),
                    schemas.getConfig().getObjectMapper().convertValue(schemas.generateSchema(definition.getArgsType()),
                            new TypeReference<LinkedHashMap<String, Object>>() { })));
        }
    }

    public AgentToolDefinition get(String name) {
        return definitions.get(name);
    }

    /**
     * 执行这个工具的 bean，没有这个名字的工具时为 null。
     * 参数类型由网关按定义里的 {@code argsType} 转好再传入，所以这里按 Object 交出。
     */
    @SuppressWarnings("unchecked")
    public AgentTool<Object> tool(String name) {
        return (AgentTool<Object>) tools.get(name);
    }

    /**
     * 注册表里指定的那些工具发给模型的工具定义，按注册表顺序。
     *
     * <p>恢复的运行传入开始时定下的工具集：按注册表当前内容给，工具可能在运行中途消失，
     * 而链上已有对它的工具调用，模型就没有它的 Schema 了。</p>
     *
     * <p>只发模型要据此行动的内容。是否需要审批不发：服务端反正会执行，发给模型只是每个工具多一段 token，
     * 还可能让它多想。</p>
     *
     * @param names 要提供的工具
     */
    public List<ModelToolDefinition> modelTools(Collection<String> names) {
        return modelTools.values().stream()
                .filter(tool -> names.contains(tool.name()))
                .toList();
    }

    /** 一次运行可以拿到的全部工具名，按注册表顺序。 */
    public List<String> selectableToolNames() {
        return definitions.values().stream()
                .map(AgentToolDefinition::getName)
                .toList();
    }
}
