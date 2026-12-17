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

/** 别人的邮箱、手机号不能被查到：否则按用户名一个个查就能拿到别人的联系方式。 */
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
        bob.setEmail("bob@example.com");
        bob.setPhone("13800000007");
        when(userService.getUserByUsername("bob")).thenReturn(bob);
    }

    @Test
    void othersSeeOnlyIdAndUsername() {
        when(context.getRequiredUserId()).thenReturn(1L);

        UserVO seen = controller.getUserByUsername("bob").getData();
        assertThat(seen.getId()).isEqualTo(7L);
        assertThat(seen.getUsername()).isEqualTo("bob");
        assertThat(seen.getEmail()).isNull();
        assertThat(seen.getPhone()).isNull();
    }

    @Test
    void usersSeeTheirOwnFullProfile() {
        when(context.getRequiredUserId()).thenReturn(7L);

        UserVO seen = controller.getUserByUsername("bob").getData();
        assertThat(seen.getEmail()).isEqualTo("bob@example.com");
        assertThat(seen.getPhone()).isEqualTo("13800000007");
    }

    @Test
    void adminsSeeFullProfiles() {
        when(context.getRequiredUserId()).thenReturn(1L);
        when(context.isAdmin()).thenReturn(true);

        assertThat(controller.getUserByUsername("bob").getData().getEmail()).isEqualTo("bob@example.com");
    }
}
