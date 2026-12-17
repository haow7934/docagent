package com.doc.agent.core.loop;

import com.doc.agent.core.message.AssistantMessage;
import com.doc.agent.core.state.AgentState;
import com.doc.agent.core.tool.AgentToolRegistry;
import com.doc.agent.core.tool.AgentToolResult;
import com.doc.agent.tool.document.DocumentReadTool;
import com.doc.document.service.DocumentService;
import com.doc.document.vo.DocumentMarkdown;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// record 参数的工具：网关把模型给的 JSON 转成 Args，按注解校验，不合格的不执行。
class AgentToolGatewayArgsTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private AgentToolGateway gateway;
    private AgentState state;

    @BeforeEach
    void setUp() {
        DocumentReadTool tool = new DocumentReadTool();
        ReflectionTestUtils.setField(tool, "documentService", documentService);
        ReflectionTestUtils.setField(tool, "maxChars", 100);

        gateway = new AgentToolGateway();
        ReflectionTestUtils.setField(gateway, "objectMapper", new ObjectMapper());
        ReflectionTestUtils.setField(gateway, "maxToolResultChars", 24000);
        ReflectionTestUtils.setField(gateway, "toolRegistry", new AgentToolRegistry(List.of(tool)));

        state = AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig("goal", "test-model", "system prompt",
                        List.of("document_read"), "doc-1", "all", 6),
                0L);
        when(documentService.readContent("doc-1", 7L))
                .thenReturn(new DocumentMarkdown("文档", "A".repeat(250)));
    }

    @Test
    void turnsTheModelsArgumentsIntoTheToolsRecord() {
        // 模型把数字写成字符串也认；没给的 offset 取 record 里的默认值
        assertThat(call("{\"documentId\":\"doc-1\",\"offset\":\"101\"}").getData())
                .containsEntry("from", 101).containsEntry("to", 200);
        assertThat(call("{\"documentId\":\"doc-1\"}").getData())
                .containsEntry("from", 1);
    }

    // 报错固定是中文，不随运行环境的语言变。
    @Test
    void refusesArgumentsTheAnnotationsRuleOut() {
        Locale before = Locale.getDefault();
        Locale.setDefault(Locale.US);
        try {
            AgentToolResult missing = call("{}");
            assertThat(missing.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
            assertThat(missing.getMessage()).isEqualTo("参数错误：documentId 不能为空");

            AgentToolResult outOfRange = call("{\"documentId\":\"doc-1\",\"offset\":0}");
            assertThat(outOfRange.getMessage()).isEqualTo("参数错误：offset 最小不能小于1");
        } finally {
            Locale.setDefault(before);
        }
    }

    @Test
    void namesTheArgumentWhoseTypeIsWrong() {
        AgentToolResult wrongType = call("{\"documentId\":\"doc-1\",\"offset\":\"第一页\"}");

        assertThat(wrongType.getStatus()).isEqualTo(AgentToolResult.Status.ERROR);
        assertThat(wrongType.getMessage()).isEqualTo("参数错误：offset 的类型或取值无效");
    }

    private AgentToolResult call(String arguments) {
        return gateway.execute(
                new AssistantMessage.ToolCall("call-1", "document_read", arguments), state, false);
    }
}
