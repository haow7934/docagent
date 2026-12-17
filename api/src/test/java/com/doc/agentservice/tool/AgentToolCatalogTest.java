package com.doc.agentservice.tool;

import com.doc.agentservice.context.ModelToolDefinition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 防止注册表里少了工具。
 *
 * <p>工具都是 bean，类上丢了或忘了加 {@code @Component}，工具就悄悄没了，注册表里也没有别处能对出来，靠这个测试发现。</p>
 */
@SpringBootTest
class AgentToolCatalogTest {

    @Autowired
    private AgentToolRegistry registry;

    @Test
    void discoversEveryToolAndGivesEachOneABean() {
        assertThat(registry.selectableToolNames())
                .containsExactly(
                        "ask_user",
                        "document_create",
                        "document_delete",
                        "document_list",
                        "document_read",
                        "document_restore",
                        "document_search",
                        "document_version_list",
                        "forget",
                        "remember",
                        "replace_text",
                        "subagent",
                        "text_analyze",
                        "tool_result_read",
                        "web_fetch",
                        "web_search");

        assertThat(registry.selectableToolNames())
                .allSatisfy(name -> assertThat(registry.tool(name)).isNotNull());
    }

    /**
     * 钉住整个需审批的集合，而不只是检查现有的两个：新工具漏了 {@code requiresApproval()} 会在这里失败，不会带上线。
     * 标记写在工具上让加工具只改一处，这个测试防止那一处改错了没人发现。
     */
    @Test
    void namesEveryToolTheServerWillStopAndAskAbout() {
        assertThat(definitions())
                .filteredOn(AgentToolDefinition::isRequiresApproval)
                .extracting(AgentToolDefinition::getName)
                .containsExactly("document_delete", "document_restore");
    }

    /**
     * 只读的工具同一轮里一起跑，其余按顺序一个一个跑。把整个集合钉住：一个会改动内容的工具
     * 被误标成只读，会和写操作同时执行。
     */
    @Test
    void namesEveryToolThatRunsAlongsideOtherReads() {
        assertThat(definitions())
                .filteredOn(AgentToolDefinition::isReadOnly)
                .extracting(AgentToolDefinition::getName)
                .containsExactly("ask_user", "document_list", "document_read", "document_search", "document_version_list",
                        "subagent", "text_analyze", "tool_result_read", "web_fetch", "web_search");
    }

    /** 参数的范围和枚举值来自各个工具自己的参数 record。 */
    @SuppressWarnings("unchecked")
    @Test
    void takesRangesAndEnumsFromEachToolsOwnRecord() {
        Map<String, Object> list = registry.modelTools(List.of("document_list")).get(0).parameters();
        Map<String, Object> limit =
                ((Map<String, Map<String, Object>>) list.get("properties")).get("limit");
        assertThat(limit.get("minimum")).hasToString("1");
        assertThat(limit.get("maximum")).hasToString("50");
        assertThat(list).doesNotContainKey("required");

        Map<String, Object> remember = registry.modelTools(List.of("remember")).get(0).parameters();
        assertThat(((Map<String, Map<String, Object>>) remember.get("properties")).get("type"))
                .containsEntry("enum", List.of("preference", "constraint", "project", "reference"));
    }

    /** 工具在各处同名：注册表里的名字直接作为函数名发给模型，不另做映射。 */
    @Test
    void offersEveryToolUnderTheNameTheCatalogGivesIt() {
        assertThat(registry.modelTools(registry.selectableToolNames())).extracting(ModelToolDefinition::name)
                .containsExactlyElementsOf(registry.selectableToolNames());
    }

    /** 只告诉模型工具做什么，不告诉它服务端怎么分类：风险等级和审批策略由服务端执行，与模型怎么想无关。 */
    @Test
    void keepsTheServersOwnClassificationOutOfWhatTheModelReads() {
        assertThat(registry.modelTools(registry.selectableToolNames())).extracting(ModelToolDefinition::description)
                .allSatisfy(description -> assertThat(description)
                        .doesNotContain("风险等级")
                        .doesNotContain("危险操作"));
    }

    /** record 参数的工具：Schema 从 record 生成，描述、必填和范围都来自字段上的注解。 */
    @SuppressWarnings("unchecked")
    @Test
    void generatesTheSchemaOfARecordToolFromItsAnnotations() {
        Map<String, Object> schema = registry.modelTools(List.of("document_read")).get(0).parameters();

        assertThat(schema).containsEntry("type", "object")
                .containsEntry("additionalProperties", false)
                .containsEntry("required", List.of("documentId"));
        Map<String, Map<String, Object>> properties =
                (Map<String, Map<String, Object>>) schema.get("properties");
        assertThat(properties).containsOnlyKeys("documentId", "offset", "limit");
        assertThat(properties.get("documentId"))
                .containsEntry("type", "string").containsEntry("description", "业务文档ID");
        assertThat(properties.get("offset")).containsEntry("type", "integer");
        assertThat(properties.get("offset").get("minimum")).hasToString("1");
    }

    @SuppressWarnings("unchecked")
    @Test
    void mapsTheCatalogToToolSchemasTheModelCanBeGiven() {
        List<ModelToolDefinition> tools = registry.modelTools(registry.selectableToolNames());

        assertThat(tools).extracting(ModelToolDefinition::name)
                .contains("replace_text", "document_create");

        ModelToolDefinition replaceText = tools.stream()
                .filter(tool -> "replace_text".equals(tool.name()))
                .findFirst()
                .orElseThrow();
        assertThat(replaceText.parameters()).containsEntry("type", "object")
                .containsEntry("additionalProperties", false);
        assertThat((List<String>) replaceText.parameters().get("required"))
                .contains("documentId", "old", "new");
        Map<String, Object> properties =
                (Map<String, Object>) replaceText.parameters().get("properties");
        assertThat(properties).containsKeys("documentId", "old", "new").doesNotContainKey("_plan");
    }

    private List<AgentToolDefinition> definitions() {
        return registry.selectableToolNames().stream().map(registry::get).toList();
    }
}
