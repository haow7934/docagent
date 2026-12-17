package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.entity.DocumentVersion;
import com.doc.documentservice.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class DocumentVersionListToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentVersionListTool tool = new DocumentVersionListTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
    }

    /**
     * 每个版本都是整篇文档的副本，原样返回就是每个版本一篇文档进了消息链，这次运行裁不掉；
     * 模型只要选版本号，存下的摘要就够了。
     */
    @Test
    @SuppressWarnings("unchecked")
    void describesEachVersionByItsSummary() {
        when(documentService.getVersions(eq("doc-1"), eq(7L)))
                .thenReturn(List.of(version(1, "第一稿", "季度总结：营收增长 12%")));

        AgentToolResult result = tool.execute(new DocumentVersionListArgs("doc-1"), state());

        List<Map<String, Object>> versions =
                (List<Map<String, Object>>) result.getData().get("versions");
        assertThat(versions).singleElement().satisfies(described -> {
            assertThat(described).doesNotContainKey("content");
            assertThat(described).containsEntry("versionNumber", 1);
            assertThat(described).containsEntry("changeLog", "第一稿");
            assertThat(described).containsEntry("summary", "季度总结：营收增长 12%");
        });
    }

    /** 用户身份取自这次运行，所以在哪个线程上都能用。 */
    @Test
    void readsTheVersionsAsTheUserWhoStartedTheRun() {
        when(documentService.getVersions(eq("doc-1"), eq(7L))).thenReturn(List.of());

        AgentToolResult result = tool.execute(new DocumentVersionListArgs("doc-1"), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData()).containsEntry("versionCount", 0);
    }

    private DocumentVersion version(int number, String changeLog, String summary) {
        DocumentVersion version = new DocumentVersion();
        version.setVersionNumber(number);
        version.setChangeLog(changeLog);
        version.setSummary(summary);
        version.setTitle("标题");
        return version;
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "回到上一版", "test-model", "system prompt",
                        List.of("document_version_list"), "doc-1", "all", 6),
                0L);
    }
}
