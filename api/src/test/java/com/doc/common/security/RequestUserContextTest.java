package com.doc.common.security;

import com.doc.common.exception.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RequestUserContextTest {

    private final RequestUserContext requestUserContext = new RequestUserContext();

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void anonymousAuthenticationIsNotATenantUser() {
        SecurityContextHolder.getContext().setAuthentication(new AnonymousAuthenticationToken(
                "key",
                "anonymousUser",
                List.of(new SimpleGrantedAuthority("ROLE_ANONYMOUS"))));

        assertThat(requestUserContext.getCurrentUserId()).isEmpty();
        assertThat(requestUserContext.isAdmin()).isFalse();
        assertThatThrownBy(requestUserContext::getRequiredUserId)
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("未授权");
    }

    @Test
    void roleComesFromTheTokensRoleClaim() {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "1", null, List.of(new SimpleGrantedAuthority("ROLE_user"))));
        assertThat(requestUserContext.getRequiredUserId()).isEqualTo(1L);
        assertThat(requestUserContext.isAdmin()).isFalse();

        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "2", null, List.of(new SimpleGrantedAuthority("ROLE_admin"))));
        assertThat(requestUserContext.isAdmin()).isTrue();
    }
}
