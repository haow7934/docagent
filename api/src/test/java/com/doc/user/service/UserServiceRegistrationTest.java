package com.doc.user.service;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.exception.BusinessException;
import com.doc.document.dto.DocumentCreateDTO;
import com.doc.document.service.DocumentService;
import com.doc.user.dto.RegisterDTO;
import com.doc.user.entity.User;
import com.doc.user.mapper.UserMapper;
import com.doc.user.vo.UserVO;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.core.io.ClassPathResource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class UserServiceRegistrationTest {

    private final UserMapper mapper = mock(UserMapper.class);
    private final DocumentService documentService = mock(DocumentService.class);

    @Test
    void duplicateUsernameDoesNotCreateAnotherAccount() {
        UserService service = service();
        when(mapper.selectByUsername("alice")).thenReturn(new User());

        assertThatThrownBy(() -> service.register(alice()))
                .isInstanceOfSatisfying(BusinessException.class, error ->
                        assertThat(error.getCode()).isEqualTo(ErrorCodeEnum.USER_EXISTED.getCode()));
        verify(mapper, never()).insert(any(User.class));
        verifyNoInteractions(documentService);
    }

    @Test
    void aNewUserStartsWithTheManual() {
        UserVO user = service().register(alice());

        ArgumentCaptor<DocumentCreateDTO> created = ArgumentCaptor.forClass(DocumentCreateDTO.class);
        verify(documentService).create(created.capture(), eq(7L));
        assertThat(user.getId()).isEqualTo(7L);
        assertThat(created.getValue().getTitle()).isEqualTo("DocAgent 使用手册");
        assertThat(created.getValue().getContent()).contains("## Agent 能力");
    }

    // 协同服务连不上时手册建不出来，账号照样注册成功。
    @Test
    void registrationSucceedsWhenTheManualCannotBeCreated() {
        when(documentService.create(any(), any())).thenThrow(new IllegalStateException("collab down"));

        UserVO user = service().register(alice());

        assertThat(user.getId()).isEqualTo(7L);
    }

    private UserService service() {
        when(mapper.insert(any(User.class))).thenAnswer(invocation -> {
            invocation.<User>getArgument(0).setId(7L);
            return 1;
        });
        UserService service = new UserService();
        ReflectionTestUtils.setField(service, "userMapper", mapper);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        ReflectionTestUtils.setField(service, "passwordEncoder", new BCryptPasswordEncoder());
        ReflectionTestUtils.setField(service, "documentService", documentService);
        ReflectionTestUtils.setField(service, "manual", new ClassPathResource("onboarding/manual.md"));
        return service;
    }

    private RegisterDTO alice() {
        RegisterDTO dto = new RegisterDTO();
        dto.setUsername("alice");
        dto.setPassword("secret-password");
        return dto;
    }
}
