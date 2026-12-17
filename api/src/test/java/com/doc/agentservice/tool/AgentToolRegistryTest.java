package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentToolRegistryTest {

    /** bean 的发现顺序不固定，而注册表的顺序就是发给模型的工具顺序，排序后每次启动都一样。 */
    @Test
    void ordersTheCatalogByNameWhateverOrderBeansArriveIn() {
        AgentToolRegistry registry = new AgentToolRegistry(
                List.of(stub("zulu"), stub("alpha"), stub("mike")));

        assertThat(registry.selectableToolNames()).containsExactly("alpha", "mike", "zulu");
    }

    @Test
    void resolvesBothTheDefinitionAndTheBeanThatRunsIt() {
        AgentTool<NoArgs> alpha = stub("alpha");
        AgentToolRegistry registry = new AgentToolRegistry(List.of(alpha));

        assertThat(registry.get("alpha").getName()).isEqualTo("alpha");
        assertThat(registry.tool("alpha")).isSameAs(alpha);

        assertThat(registry.get("nope")).isNull();
        assertThat(registry.tool("nope")).isNull();
    }

    /** 两个 bean 同名时执行哪个取决于发现顺序，所以直接启动失败。 */
    @Test
    void aNameDeclaredTwiceFailsStartup() {
        assertThatThrownBy(() -> new AgentToolRegistry(List.of(stub("alpha"), stub("alpha"))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("alpha");
    }

    record NoArgs() {
    }

    private AgentTool<NoArgs> stub(String name) {
        return new AgentTool<>() {
            @Override
            public AgentToolDefinition definition() {
                return AgentToolDefinition.tool(name).desc("test tool").args(NoArgs.class).build();
            }

            @Override
            public AgentToolResult execute(NoArgs args, AgentState state) {
                return AgentToolResult.success(name, "done", Map.of());
            }
        };
    }
}
