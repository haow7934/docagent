package com.doc.common.utils;

import com.doc.common.constant.CommonConstant;
import com.doc.common.exception.TokenException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import io.jsonwebtoken.security.WeakKeyException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.nio.charset.StandardCharsets;
import java.util.Date;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class JwtUtilsTest {
    private static final String TEST_SECRET = "jwt-unit-tests-only-signing-key-0123456789";

    @Test
    void springConfigurationSuppliesTheSigningKey() {
        new ApplicationContextRunner()
                .withUserConfiguration(JwtUtils.class)
                .withPropertyValues("custom.jwt.secret=" + TEST_SECRET)
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    String token = JwtUtils.generateToken(42L, "alice", "user");
                    var claims = Jwts.parserBuilder()
                            .setSigningKey(Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8)))
                            .build().parseClaimsJws(token).getBody();
                    assertThat(claims.get(CommonConstant.TOKEN_CLAIM_USER_ID, Long.class)).isEqualTo(42L);
                    assertThat(claims.get(CommonConstant.TOKEN_CLAIM_ROLE, String.class)).isEqualTo("user");
                });
    }

    @Test
    void existingTokensRemainValidWhenTheConfiguredKeyIsUnchanged() {
        String existingToken = Jwts.builder()
                .claim(CommonConstant.TOKEN_CLAIM_USER_ID, 7L)
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        new JwtUtils(TEST_SECRET);

        assertThat(JwtUtils.getUserId(existingToken)).isEqualTo(7L);
    }

    /** 访问令牌只能调接口，刷新令牌只能换新的访问令牌，互相顶替不了。 */
    @Test
    void accessAndRefreshTokensCannotStandInForEachOther() {
        new JwtUtils(TEST_SECRET);
        String access = JwtUtils.generateToken(42L, "alice", "user");
        String refresh = JwtUtils.generateRefreshToken(42L);

        assertThat(JwtUtils.parseAccessToken(access).get(CommonConstant.TOKEN_CLAIM_USER_ID, Long.class)).isEqualTo(42L);
        assertThat(JwtUtils.parseRefreshToken(refresh).get(CommonConstant.TOKEN_CLAIM_USER_ID, Long.class)).isEqualTo(42L);
        assertThatThrownBy(() -> JwtUtils.parseAccessToken(refresh)).isInstanceOf(TokenException.class);
        assertThatThrownBy(() -> JwtUtils.parseRefreshToken(access)).isInstanceOf(TokenException.class);
    }

    /** 没有类型的旧令牌两边都不认，重新登录一次即可。 */
    @Test
    void tokensWithoutATypeAreRejected() {
        new JwtUtils(TEST_SECRET);
        String untyped = Jwts.builder()
                .claim(CommonConstant.TOKEN_CLAIM_USER_ID, 7L)
                .setExpiration(new Date(System.currentTimeMillis() + 60_000))
                .signWith(Keys.hmacShaKeyFor(TEST_SECRET.getBytes(StandardCharsets.UTF_8)))
                .compact();

        assertThatThrownBy(() -> JwtUtils.parseAccessToken(untyped)).isInstanceOf(TokenException.class);
        assertThatThrownBy(() -> JwtUtils.parseRefreshToken(untyped)).isInstanceOf(TokenException.class);
    }

    @Test
    void blankSigningKeyIsRejected() {
        assertThatThrownBy(() -> new JwtUtils(" "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("JWT_SECRET");
    }

    @Test
    void weakSigningKeyIsRejected() {
        assertThatThrownBy(() -> new JwtUtils("too-short"))
                .isInstanceOf(WeakKeyException.class);
    }
}
