package com.doc.config;

import com.doc.common.security.JwtAuthenticationFilter;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;

@Configuration
@EnableWebSecurity
public class SecurityConfig {

    @Value("${ai.collab.secret}")
    private String collabSecret;

    @Bean
    public BCryptPasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            JwtAuthenticationFilter jwtAuthenticationFilter) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session ->
                        session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(
                        new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED)))
                .authorizeHttpRequests(authorize -> authorize
                        // SSE 的流结束时，Spring 会把请求异步地再派发一次，好写完响应。这次派发不再带令牌，
                        // 而原请求进来时已经鉴过权，所以直接放行；不放行的话，每个流结束时都会报一次 Access Denied。
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        // 拿不到 token 的入口，只有这三个。
                        .requestMatchers(HttpMethod.POST,
                                "/api/users/login",
                                "/api/users/register",
                                "/api/users/refresh"
                        ).permitAll()
                        // 编辑器图片：浏览器用 <img> 直接加载，请求带不上令牌。fileId 是随机 UUID，
                        // 拿到文档内容的人才知道地址，协作者也要能看到别人插入的图。
                        .requestMatchers(HttpMethod.GET, "/api/files/preview/*").permitAll()
                        // 错误页：出错时 Spring 转发到这里写响应，不放行的话真实的错误会被盖成 401。
                        .requestMatchers("/error").permitAll()
                        // 只放行健康检查；其余 actuator 端点（env/heapdump 等）需要认证。
                        .requestMatchers("/actuator/health").permitAll()
                        // TODO：swagger 应按 profile 开关，不该在生产环境无条件放行。
                        .requestMatchers(
                                "/swagger-ui.html",
                                "/swagger-ui/**",
                                "/api-docs/**"
                        ).permitAll()
                        // 协同服务存取文档内容，凭两个服务共用的密钥。nginx 不转发 /internal，公网访问不到。
                        .requestMatchers("/internal/**").access((authentication, context) -> new AuthorizationDecision(
                                !collabSecret.isBlank()
                                        && collabSecret.equals(context.getRequest().getHeader("X-AI-Secret"))))
                        // /api/users/** /api/files/** /api/documents/** /api/agent/** 全部落到这里。
                        .anyRequest().authenticated()
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
