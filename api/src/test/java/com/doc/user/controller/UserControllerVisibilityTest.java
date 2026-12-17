package com.doc.user.controller;

import com.doc.common.security.RequestUserContext;
import com.doc.user.entity.User;
import com.doc.user.service.UserService;
import com.doc.user.vo.UserVO;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

// 别人的角色、状态查不到：否则按用户名一个个查就能找出谁是管理员。
class UserControllerVisibilityTest {

    private final UserService userService = mock(UserService.class);
    private final RequestUserContext context = mock(RequestUserContext.class);
    private final UserController controller = new UserController();

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(controller, "userService", userService);
        ReflectionTestUtils.setField(controller, "requestUserContext", context);
        User bob = new User();
        bob.setId(7L);
        bob.setUsername("bob");
        bob.setRole("ADMIN");
        bob.setStatus(1);
        when(userService.getUserByUsername("bob")).thenReturn(bob);
    }

    @Test
    void othersSeeOnlyIdAndUsername() {
        when(context.getRequiredUserId()).thenReturn(1L);

        UserVO seen = controller.getUserByUsername("bob").getData();
        assertThat(seen.getId()).isEqualTo(7L);
        assertThat(seen.getUsername()).isEqualTo("bob");
        assertThat(seen.getRole()).isNull();
        assertThat(seen.getStatus()).isNull();
    }

    @Test
    void usersSeeTheirOwnFullProfile() {
        when(context.getRequiredUserId()).thenReturn(7L);

        UserVO seen = controller.getUserByUsername("bob").getData();
        assertThat(seen.getRole()).isEqualTo("ADMIN");
        assertThat(seen.getStatus()).isEqualTo(1);
    }

    @Test
    void adminsSeeFullProfiles() {
        when(context.getRequiredUserId()).thenReturn(1L);
        when(context.isAdmin()).thenReturn(true);

        assertThat(controller.getUserByUsername("bob").getData().getRole()).isEqualTo("ADMIN");
    }
}
