package com.campus.contest.module.dashboard.config;

import com.campus.contest.module.dashboard.websocket.DashboardWebSocketHandler;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.util.Arrays;

/**
 * 数字大屏 WebSocket 端点注册与独立安全过滤链配置。
 *
 * <p>负责两件事：把 {@link DashboardWebSocketHandler} 注册到 {@code /ws/dashboard}
 * 并限定允许的跨域来源；为 WebSocket 路径提供一条独立的 Spring Security 过滤链，
 * 避免握手请求落入默认的 HTTP 认证链被拒绝。</p>
 *
 * <p>为什么握手阶段放行：浏览器原生 WebSocket 无法自定义 Authorization 请求头，
 * 因此不能依赖常规 JWT 过滤器完成握手认证。真正的身份与权限校验在连接建立后由
 * 处理器消费一次性票据完成，这条过滤链只负责放行握手并关闭无关的 Web 安全特性。
 * {@code @EnableScheduling} 用于启用处理器的定时广播任务。</p>
 */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
@EnableScheduling
@RequiredArgsConstructor
public class DashboardWebSocketConfig implements WebSocketConfigurer {

    private final DashboardWebSocketHandler dashboardWebSocketHandler;

    /** 允许的 WebSocket 握手来源，来自 {@code app.cors.allowed-origins}，逗号分隔。 */
    @Value("${app.cors.allowed-origins:}")
    private String allowedOrigins;

    /**
     * 注册数字大屏 WebSocket 处理器。
     *
     * <p>把逗号分隔的允许来源配置拆分为数组，去除首尾空白并忽略空项，然后注册到
     * {@code /ws/dashboard}。来源为空数组时按 Spring 默认规则不允许跨域来源。</p>
     */
    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // 把逗号分隔的允许来源拆成数组，并逐个去除首尾空白、过滤空项。
        String[] origins = Arrays.stream(allowedOrigins.split(","))
                // 去除每个来源地址首尾的空白字符。
                .map(String::trim)
                // 过滤掉配置中多余逗号产生的空字符串。
                .filter(value -> !value.isEmpty())
                // 收集为字符串数组，供 WebSocket 处理器注册使用。
                .toArray(String[]::new);
        // 注册数字大屏处理器到 /ws/dashboard，并限定允许的跨域来源。
        registry.addHandler(dashboardWebSocketHandler, "/ws/dashboard")
                // 应用允许来源白名单，来源为空时不允许跨域握手。
                .setAllowedOrigins(origins);
    }

    /**
     * 仅匹配 {@code /ws/dashboard} 的独立安全过滤链。
     *
     * <p>优先级最高（{@code @Order(1)}），只拦截 WebSocket 握手路径，不影响其他
     * HTTP 接口的安全规则。该链使用无状态会话策略、关闭 CSRF、HTTP Basic、
     * 表单登录与退出，并对所有请求放行，使握手能够进入处理器后再由票据完成鉴权。
     * 保留 CORS 默认配置，使跨域来源按全局 CORS 规则校验。</p>
     */
    @Bean
    @Order(1)
    public SecurityFilterChain dashboardWebSocketSecurityFilterChain(HttpSecurity http) throws Exception {
        // 仅匹配 /ws/dashboard 握手路径，构建独立的安全过滤链。
        http
                // 只拦截数字大屏 WebSocket 握手请求，不影响其他 HTTP 接口。
                .securityMatcher("/ws/dashboard")
                // 保留全局 CORS 配置，按统一规则校验跨域来源。
                .cors(Customizer.withDefaults())
                // WebSocket 握手不依赖 Cookie CSRF 令牌，关闭 CSRF 校验。
                .csrf(AbstractHttpConfigurer::disable)
                // 该路径不创建 HTTP 会话，使用无状态策略。
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 关闭 HTTP Basic 认证，握手阶段不做常规认证。
                .httpBasic(AbstractHttpConfigurer::disable)
                // 关闭表单登录，避免重定向到登录页。
                .formLogin(AbstractHttpConfigurer::disable)
                // 关闭默认退出端点，WebSocket 路径不处理退出。
                .logout(AbstractHttpConfigurer::disable)
                // 放行握手请求，真正的身份与权限校验由处理器消费票据完成。
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());
        // 构建并返回该路径专属的安全过滤链。
        return http.build();
    }
}
