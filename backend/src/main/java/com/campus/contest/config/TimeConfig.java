package com.campus.contest.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;
import java.time.ZoneId;

/**
 * 全项目统一业务时钟：数据库业务时间按 Asia/Shanghai 解释。
 */
@Configuration(proxyBeanMethods = false)
public class TimeConfig {

    public static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    @Bean
    public Clock applicationClock() {
        return Clock.system(BUSINESS_ZONE);
    }
}
