package com.doc.user.service;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.exception.BusinessException;
import com.doc.common.utils.JwtUtils;
import com.doc.user.entity.User;
import com.doc.user.mapper.UserMapper;
import com.doc.user.service.impl.UserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** 刷新接口只认刷新令牌：拿一个访问令牌来，就能把 30 分钟的令牌无限续下去。 */
class UserServiceRefreshTokenTest {

    private final UserMapper mapper = mock(UserMapper.class);
    private final UserServiceImpl service = new UserServiceImpl();

    @BeforeEach
    void setUp() {
        new JwtUtils("jwt-unit-tests-only-signing-key-0123456789");
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
        User user = new User();
        user.setId(42L);
        user.setUsername("alice");
        user.setRole("user");
        when(mapper.selectById(42L)).thenReturn(user);
    }

    @Test
    void aRefreshTokenGetsANewAccessToken() {
        String access = service.refreshToken(JwtUtils.generateRefreshToken(42L));

        assertThat(JwtUtils.parseAccessToken(access).get("userId", Long.class)).isEqualTo(42L);
    }

    @Test
    void anAccessTokenCannotBeUsedToRefresh() {
        String access = JwtUtils.generateToken(42L, "alice", "user");

        assertThatThrownBy(() -> service.refreshToken(access))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ErrorCodeEnum.TOKEN_ERROR.getCode());
    }

    /** 令牌本身没问题，只是人已经不在了：报的是用户不存在，不是令牌错误。 */
    @Test
    void aDeletedUserIsReportedAsSuch() {
        assertThatThrownBy(() -> service.refreshToken(JwtUtils.generateRefreshToken(7L)))
                .isInstanceOf(BusinessException.class)
                .hasFieldOrPropertyWithValue("code", ErrorCodeEnum.USER_NOT_FOUND.getCode());
    }
}
