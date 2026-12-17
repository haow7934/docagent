package com.doc.common.security;

import com.doc.common.constant.ErrorCodeEnum;
import com.doc.common.exception.BusinessException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
public class RequestUserContext {

    public Long getRequiredUserId() {
        return getCurrentUserId()
                .orElseThrow(() -> new BusinessException(ErrorCodeEnum.UNAUTHORIZED));
    }

    public Optional<Long> getCurrentUserId() {
        Authentication authentication = currentAuthentication();
        if (authentication == null || authentication.getPrincipal() == null) {
            return Optional.empty();
        }
        return parseUserId(authentication.getPrincipal().toString());
    }

    public boolean isAdmin() {
        Authentication authentication = currentAuthentication();
        return authentication != null && authentication.getAuthorities().stream()
                .map(GrantedAuthority::getAuthority)
                .anyMatch("ROLE_admin"::equalsIgnoreCase);
    }

    private Authentication currentAuthentication() {
        Authentication authentication =
                SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null
                || !authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken) {
            return null;
        }
        return authentication;
    }

    private Optional<Long> parseUserId(String raw) {
        if (raw == null || raw.isBlank()
                || "anonymousUser".equalsIgnoreCase(raw)
                || "anonymous".equalsIgnoreCase(raw)) {
            return Optional.empty();
        }
        try {
            return Optional.of(Long.parseLong(raw.trim()));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }
}
