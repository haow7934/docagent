package com.doc.documentservice.security;

import com.doc.common.security.JwtAuthenticationFilter;
import com.doc.common.security.RequestUserContext;
import com.doc.common.utils.JwtUtils;
import com.doc.config.SecurityConfig;
import com.doc.documentservice.controller.DocumentController;
import com.doc.documentservice.service.DocumentService;
import com.doc.documentservice.vo.DocumentVO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 端到端验证 {@code X-User-Id} 请求头在 {@code /api/documents/**} 上冒充不了身份。两道防线各自独立：
 * 过滤器链拒掉匿名请求；即使放进来，{@link RequestUserContext} 也不认这个请求头。本类测前者，
 * {@link RequestUserContextTest} 单独测后者，撤掉任何一道都会有测试失败。
 */
@WebMvcTest(controllers = DocumentController.class,
        properties = "custom.jwt.secret=document-endpoint-tests-only-signing-key-0123456789")
@Import({DocumentController.class, SecurityConfig.class,
        JwtAuthenticationFilter.class, RequestUserContext.class, JwtUtils.class})
class DocumentEndpointAuthenticationTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApp {
    }

    @Autowired
    private MockMvc mockMvc;

    @MockBean
    private DocumentService documentService;

    @Test
    void anXUserIdHeaderCannotStandInForAuthentication() throws Exception {
        mockMvc.perform(get("/api/documents/doc-1").header("X-User-Id", "7"))
                .andExpect(status().isUnauthorized());

        verify(documentService, never()).getById(any(), anyLong());
    }

    @Test
    void aValidTokenResolvesTheUserAndAnXUserIdHeaderDoesNotOverrideIt() throws Exception {
        when(documentService.getById("doc-1", 42L)).thenReturn(new DocumentVO());
        String token = JwtUtils.generateToken(42L, "alice", "user");

        mockMvc.perform(get("/api/documents/doc-1")
                        .header("Authorization", "Bearer " + token)
                        .header("X-User-Id", "7"))
                .andExpect(status().isOk());

        verify(documentService).getById("doc-1", 42L);
        verify(documentService, never()).getById("doc-1", 7L);
    }

    @Test
    void anonymousRequestNeverReachesTheService() throws Exception {
        mockMvc.perform(get("/api/documents/doc-1"))
                .andExpect(status().isUnauthorized());

        verify(documentService, never()).getById(any(), anyLong());
    }
}
