package com.doc.user.controller;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.exception.GlobalExceptionHandler;
import com.doc.user.dto.RegisterDTO;
import com.doc.user.service.UserService;
import com.doc.user.vo.UserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class UserControllerValidationTest {

    private final UserService users = mock(UserService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        UserController controller = new UserController();
        ReflectionTestUtils.setField(controller, "userService", users);
        mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler()).build();
    }

    @ParameterizedTest
    @ValueSource(strings = {"login", "register"})
    void usernameIsCheckedBeforePassword(String action) throws Exception {
        String path = "/api/users/" + action;
        expectError(post(path).contentType(MediaType.APPLICATION_JSON).content("{}"), "用户名不能为空");
        expectError(post(path).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"alice\",\"password\":\"\"}"), "密码不能为空");
    }

    @Test
    void validRegistrationReturnsTheNewUser() throws Exception {
        RegisterDTO request = new RegisterDTO();
        request.setUsername("alice");
        request.setPassword("example-password");
        UserVO created = new UserVO();
        created.setUsername("alice");
        when(users.register(request)).thenReturn(created);

        mvc.perform(post("/api/users/register").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"alice\",\"password\":\"example-password\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.SUCCESS.getCode()))
                .andExpect(jsonPath("$.data.username").value("alice"));
    }

    @Test
    void emptyQueryParametersKeepTheirBusinessErrors() throws Exception {
        expectError(get("/api/users/lookup").param("username", ""), "用户名不能为空");
        expectError(post("/api/users/refresh").param("refreshToken", ""), "刷新令牌不能为空");
    }

    @Test
    void whitespaceIsNotTrimmedByValidation() throws Exception {
        mvc.perform(post("/api/users/refresh").param("refreshToken", " "))
                .andExpect(status().isOk());
        verify(users).refreshToken(" ");
    }

    private void expectError(RequestBuilder request, String message) throws Exception {
        mvc.perform(request).andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(ErrorCodeEnum.BUSINESS_ERROR.getCode()))
                .andExpect(jsonPath("$.message").value(message));
    }
}
