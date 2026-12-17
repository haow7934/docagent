package com.doc.config;

import com.doc.common.security.JwtAuthenticationFilter;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 钉住匿名访问白名单。没注册任何 Controller，过了过滤器链的请求会在派发时 404，
 * 所以 401 表示过滤器链拦下了，404 表示放行了。
 */
@WebMvcTest(properties = "ai.collab.secret=unit-test-secret")
@Import({SecurityConfig.class, JwtAuthenticationFilter.class})
class SecurityConfigTest {

    @SpringBootConfiguration
    @EnableAutoConfiguration
    static class TestApp {
    }

    @Autowired
    private MockMvc mockMvc;

    @Test
    void businessApisRejectAnonymousCallers() throws Exception {
        mockMvc.perform(get("/api/documents/doc-1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/files/download/file-1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/agent/tools")).andExpect(status().isUnauthorized());
    }

    @Test
    void recoveringSomeoneElsesTaskIsNoLongerAnonymous() throws Exception {
        mockMvc.perform(post("/api/agent/tasks/task-1/recover"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void userLookupIsNoLongerAnonymousButSigningInStillIs() throws Exception {
        mockMvc.perform(get("/api/users/1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/users/lookup").param("username", "alice"))
                .andExpect(status().isUnauthorized());

        mockMvc.perform(post("/api/users/login")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/users/register")).andExpect(status().isNotFound());
        mockMvc.perform(post("/api/users/refresh")).andExpect(status().isNotFound());
    }

    @Test
    void loginPathsAreOpenedByMethodNotByPrefix() throws Exception {
        mockMvc.perform(get("/api/users/login")).andExpect(status().isUnauthorized());
    }

    // 内部接口能读写任何文档，只认协同服务的密钥。
    @Test
    void internalApisNeedTheCollabSecret() throws Exception {
        String path = "/internal/collab/documents/doc-1";
        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("X-AI-Secret", "wrong")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(path).header("X-AI-Secret", "unit-test-secret")).andExpect(status().isNotFound());
    }

    @Test
    void healthIsOpenButTheRestOfActuatorIsNot() throws Exception {
        mockMvc.perform(get("/actuator/health")).andExpect(status().isNotFound());
        mockMvc.perform(get("/actuator/env")).andExpect(status().isUnauthorized());
    }
}
