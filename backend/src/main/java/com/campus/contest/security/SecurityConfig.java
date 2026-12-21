package com.campus.contest.security;

import com.campus.contest.common.ErrorCode;
import jakarta.servlet.DispatcherType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.session.NullAuthenticatedSessionStrategy;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;

/**
 * 无状态 Spring Security 认证链。受保护请求必须同时通过 JWT 和 Redis 会话校验。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 权限的安全基础设施（security 包），对所有 /api/v1 业务接口生效。</li>
 *   <li>核心 Bean：
 *       <ul>
 *         <li>{@link #passwordEncoder()} —— BCrypt 强度 12 的密码哈希器（注册/登录/改密统一使用）；</li>
 *         <li>{@link #csrfTokenRepository()} —— Cookie 型 CSRF 令牌仓库（Cookie 名 XSRF-TOKEN，请求头 X-XSRF-TOKEN）；</li>
 *         <li>{@link #securityFilterChain} —— 过滤器链：关闭会话/表单/HTTP Basic/默认 logout，异常统一交给 {@link SecurityErrorWriter}。</li>
 *       </ul>
 *   </li>
 *   <li>鉴权方式：{@code @EnableMethodSecurity} 开启方法级鉴权，业务接口上的
 *       {@code @PreAuthorize("hasAuthority('xxx')")} 校验的权限码来自登录会话中的 permissionCodes
 *       （由 AuthorizationSnapshotServiceImpl 汇总 sys_menu.perms 得到）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>JWT + Redis 双校验</b>：{@link JwtAuthenticationFilter} 插在 UsernamePasswordAuthenticationFilter 之前，
 *       解析 Authorization: Bearer 的 Access JWT 后还必须按 sid 从 Redis 查到未过期的 AuthSession 才算认证通过。</li>
 *   <li><b>CSRF</b>：仅对携带 Cookie 的自动认证路径启用；登录、注册、验证码、找回密码申请/确认 5 个
 *       /api/v1/auth/** 入口免 CSRF；使用 NullAuthenticatedSessionStrategy 避免把 Bearer 认证当登录而清掉 XSRF Cookie。</li>
 *   <li><b>放行清单</b>：OPTIONS 预检、/api/v1/auth/**（自身做验证码/OTP/限流）、Swagger/OpenAPI 文档、静态资源，
 *       以及容器内部 ASYNC 派发（SSE 完成阶段）；其余请求全部要求 authenticated()。</li>
 *   <li><b>统一错误</b>：未认证 → ErrorCode.UNAUTHENTICATED（401）；方法级权限不足（AccessDeniedException）
 *       若未被模块专属 Advice 处理，则走 accessDeniedHandler → ErrorCode.FUNCTION_FORBIDDEN（403）。</li>
 * </ol>
 */
@Configuration
@EnableMethodSecurity
@RequiredArgsConstructor
public class SecurityConfig {

    /** 统一安全错误输出器：把认证/授权失败写成 {code,message,data,trace_id} 的统一响应。 */
    private final SecurityErrorWriter errorWriter;

    /** 密码哈希器：BCrypt（cost=12），禁止明文或弱哈希保存密码。 */
    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    /** CSRF 令牌仓库：XSRF-TOKEN Cookie（前端可读）对应 X-XSRF-TOKEN 请求头，路径 /。 */
    @Bean
    public CsrfTokenRepository csrfTokenRepository() {
        CookieCsrfTokenRepository repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookiePath("/");
        repository.setCookieName("XSRF-TOKEN");
        repository.setHeaderName("X-XSRF-TOKEN");
        return repository;
    }

    /**
     * 组装无状态安全过滤器链。
     * 顺序：CORS → CSRF（忽略 5 个认证入口，关闭会话轮换）→ STATELESS → 关闭 httpBasic/formLogin/logout
     * → URL 授权（ASYNC 派发、OPTIONS、/api/v1/auth/**、文档资源放行，其余 authenticated）
     * → 401/403 统一 JSON 错误 → 在 UsernamePasswordAuthenticationFilter 之前挂载 JwtAuthenticationFilter。
     */
    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            CsrfTokenRepository csrfTokenRepository,
            JwtService jwtService,
            AuthSessionService sessionService
    ) throws Exception {
        // 每次请求都用 JWT + Redis 会话重建 Authentication；过滤器实例直接 new，不注册为全局 Servlet Filter
        JwtAuthenticationFilter jwtAuthenticationFilter =
                new JwtAuthenticationFilter(jwtService, sessionService, errorWriter);
        CsrfTokenRequestAttributeHandler csrfRequestHandler = new CsrfTokenRequestAttributeHandler();
        http
                .cors(Customizer.withDefaults()) // 跨域规则由公共 CorsConfig 提供
                .csrf(csrf -> csrf
                        .csrfTokenRepository(csrfTokenRepository)
                        .csrfTokenRequestHandler(csrfRequestHandler)
                        // Bearer JWT 每个请求都会重新建立 Authentication。
                        // 默认策略会把它当成一次登录并删除 XSRF Cookie，导致下一次
                        // Refresh 请求缺少 CSRF Token。无状态 JWT 不需要这种轮换。
                        .sessionAuthenticationStrategy(new NullAuthenticatedSessionStrategy())
                        .ignoringRequestMatchers( // 认证入口自身不要求 CSRF（登录/验证码/注册/找回密码申请与确认）
                                "/api/v1/auth/login",
                                "/api/v1/auth/email-verification-codes",
                                "/api/v1/auth/register",
                                "/api/v1/auth/password-reset/request",
                                "/api/v1/auth/password-reset/confirm"
                        )
                )
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS)) // 不用 HttpSession
                .httpBasic(httpBasic -> httpBasic.disable())
                .formLogin(formLogin -> formLogin.disable())
                .logout(logout -> logout.disable()) // 退出登录由 /api/v1/auth/logout 自己实现（吊销 Redis 会话）
                .authorizeHttpRequests(authorize -> authorize
                        // 外部请求仍必须经过 JWT + Redis 会话校验；这里仅放行已完成鉴权的
                        // SseEmitter 等异步请求在完成阶段的容器内部 ASYNC 派发。
                        .dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .requestMatchers(
                                "/api/v1/auth/**", // 登录/注册/验证码/OTP/找回密码/退出（内部自行校验）
                                "/v3/api-docs/**",
                                "/swagger-ui/**",
                                "/swagger-ui.html",
                                "/doc.html",
                                "/webjars/**"
                        ).permitAll()
                        .anyRequest().authenticated() // 其余所有接口都要求已认证（方法级 @PreAuthorize 再做功能权限）
                )
                .exceptionHandling(exception -> exception
                        .authenticationEntryPoint((request, response, ex) -> // 未认证：401 + ErrorCode.UNAUTHENTICATED
                                errorWriter.writeSecurityError(
                                        request,
                                        response,
                                        ErrorCode.UNAUTHENTICATED,
                                        SecurityErrorReason.UNAUTHENTICATED,
                                        SecurityContextHolder.getContext().getAuthentication()
                                ))
                        .accessDeniedHandler((request, response, ex) -> // 已认证但无功能权限：403 + ErrorCode.FUNCTION_FORBIDDEN
                                errorWriter.writeSecurityError(
                                        request,
                                        response,
                                        ErrorCode.FUNCTION_FORBIDDEN,
                                        SecurityErrorReason.ACCESS_DENIED,
                                        SecurityContextHolder.getContext().getAuthentication()
                                ))
                )
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);
        return http.build();
    }
}
