package com.doc.agentservice.tool;

import com.doc.agentservice.model.AgentState;
import com.doc.agentservice.model.AgentToolResult;
import com.doc.documentservice.dto.DocumentCreateDTO;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DocumentCreateToolTest {

    private final DocumentService documentService = mock(DocumentService.class);
    private final DocumentCreateTool tool = new DocumentCreateTool();

    @BeforeEach
    void inject() {
        ReflectionTestUtils.setField(tool, "documentService", documentService);
        when(documentService.create(any(), anyLong())).thenReturn(vo("doc-1"));
    }

    /** 产出的是正式文档，所以给回去的是 documentId——document_read 认的就是它。 */
    @Test
    void createsARealDocumentAndHandsBackItsId() {
        AgentToolResult result = tool.execute(
                new DocumentCreateArgs("周报", "# 本周\n\n做完了。", null), state());

        assertThat(result.getStatus()).isEqualTo(AgentToolResult.Status.SUCCESS);
        assertThat(result.getData())
                .containsEntry("title", "周报")
                .containsEntry("persisted", true)
                .containsEntry("documentId", "doc-1");

        ArgumentCaptor<DocumentCreateDTO> dto =
                ArgumentCaptor.forClass(DocumentCreateDTO.class);
        verify(documentService).create(dto.capture(), anyLong());
        assertThat(dto.getValue().getContent()).isEqualTo("# 本周\n\n做完了。");
    }

    /** 标题落在文档列表和标签页里，换行会把那一行显示撑坏。 */
    @Test
    void flattensTheTitleOntoOneLine() {
        AgentToolResult result = tool.execute(
                new DocumentCreateArgs("第一行\n第二行", "正文", null), state());

        assertThat(result.getData()).containsEntry("title", "第一行 第二行");
    }

    private DocumentVO vo(String id) {
        DocumentVO created = new DocumentVO();
        created.setId(id);
        return created;
    }

    private AgentState state() {
        return AgentState.create("task-1", "session-1", 7L,
                new AgentState.RunConfig(
                        "写份周报", "test-model", "system prompt",
                        List.of("document_create"), null, "all", 6),
                0L);
    }
}
