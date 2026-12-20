package com.campus.contest.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import java.util.Arrays;

/**
 * 跨域配置。
 *
 * <p>正常前端开发通过 Vite 代理，部署通过 Nginx 同源代理，本不会触发跨域；该配置用于
 * 前端直连 8080 调试时兜底。允许来源只来自配置，不允许任意 Origin 反射；携带 Cookie 时必须
 * 返回明确 Origin，因此不能使用通配符。</p>
 *
 * <p>日志关联方面，只有暴露 X-Trace-Id 响应头，浏览器才能从跨域响应读取服务端追踪号；
 * 后端同时返回的 X-Request-ID 仅供代理/运维修排使用，不作为浏览器业务协议。</p>
 */
@Configuration
public class CorsConfig implements WebMvcConfigurer {

    private final String[] allowedOrigins;

    /**
     * 解析逗号分隔的允许来源并 trim。显式 allowCredentials=true 时 Spring 要求精确 origin，
     * 因此这里无法配置 "*" 作为放任策略。
     */
    public CorsConfig(@Value("${app.cors.allowed-origins:http://localhost:5173}") String allowedOrigins) {
        this.allowedOrigins = Arrays.stream(allowedOrigins.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty())
                .toArray(String[]::new);
    }

    /**
     * 注册全接口的 CORS 规则。
     *
     * <p>exposedHeaders 必须包含 X-Trace-Id，否则跨域调试场景下前端拿到的错误对象只有 HTTP 状态，
     * 无法把用户反馈与服务端日志关联。</p>
     */
    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
                .allowedOrigins(allowedOrigins)
                .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
                .allowedHeaders("*")
                // 只暴露追踪响应头，不把认证 Cookie 或内部头暴露给浏览器脚本读取。
                .exposedHeaders("X-Trace-Id")
                .allowCredentials(true)
                .maxAge(3600);
    }
}
