package com.doc.documentservice.controller;

import com.doc.common.exception.BusinessException;
import com.doc.common.exception.GlobalExceptionHandler;
import com.doc.common.security.RequestUserContext;
import com.doc.documentservice.service.DocumentService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.hamcrest.Matchers.containsString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

class DocumentControllerYdocTest {

    /**
     * 协同服务读协同状态时，靠响应是不是 JSON 认出业务错误（无权访问、还在导入、存储出错），
     * 认出来就不打开文档。错误要是被当成二进制，协同服务会把文档当空文档打开。
     */
    @Test
    void businessErrorsComeBackAsJsonNotAsState() throws Exception {
        DocumentService documentService = mock(DocumentService.class);
        RequestUserContext userContext = mock(RequestUserContext.class);
        when(userContext.getRequiredUserId()).thenReturn(1L);
        when(documentService.getYdocState("doc-1", 1L)).thenThrow(new BusinessException("文档还在导入，稍后再打开"));

        DocumentController controller = new DocumentController();
        ReflectionTestUtils.setField(controller, "documentService", documentService);
        ReflectionTestUtils.setField(controller, "requestUserContext", userContext);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();

        mvc.perform(get("/api/documents/doc-1/ydoc"))
                .andExpect(content().contentTypeCompatibleWith("application/json"))
                .andExpect(jsonPath("$.message", containsString("还在导入")));
    }
}
