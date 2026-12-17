package com.doc.document.controller;

import com.doc.common.exception.BusinessException;
import com.doc.common.exception.GlobalExceptionHandler;
import com.doc.document.service.DocumentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

// 协同服务只看状态码：错误要是返回成 200 或 404，它会把文档当空文档打开，再把真实内容盖掉。
class CollabStorageControllerTest {

    private static final String PATH = "/internal/collab/documents/doc-1";

    private final DocumentService documentService = mock(DocumentService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        CollabStorageController controller = new CollabStorageController();
        ReflectionTestUtils.setField(controller, "documentService", documentService);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @Test
    void returnsTheStoredState() throws Exception {
        when(documentService.getYdocState("doc-1")).thenReturn(new byte[]{1, 2, 3});

        mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(content().bytes(new byte[]{1, 2, 3}));
    }

    @Test
    void aDocumentNeverStoredIsNotFound() throws Exception {
        when(documentService.getYdocState("doc-1")).thenReturn(null);

        mvc.perform(get(PATH)).andExpect(status().isNotFound());
    }

    @Test
    void anythingElseIsAServerErrorWithTheReason() throws Exception {
        when(documentService.getYdocState("doc-1")).thenThrow(new BusinessException("文档正在导入，请稍后再试"));

        mvc.perform(get(PATH))
                .andExpect(status().isInternalServerError())
                .andExpect(content().string(containsString("正在导入")));
    }

    @Test
    void savesTheStateAndTheTextTogether() throws Exception {
        when(documentService.saveCollabContent("doc-1", new byte[]{1, 2, 3}, "正文")).thenReturn(true);

        mvc.perform(save()).andExpect(status().isOk());

        verify(documentService).saveCollabContent("doc-1", new byte[]{1, 2, 3}, "正文");
    }

    @Test
    void savingADeletedDocumentIsNotFound() throws Exception {
        when(documentService.saveCollabContent("doc-1", new byte[]{1, 2, 3}, "正文")).thenReturn(false);

        mvc.perform(save()).andExpect(status().isNotFound());
    }

    private static MockHttpServletRequestBuilder save() {
        return put(PATH).contentType(MediaType.APPLICATION_JSON)
                .content("{\"state\":\"AQID\",\"markdown\":\"正文\"}");
    }
}
