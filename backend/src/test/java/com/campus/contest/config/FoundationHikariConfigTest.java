package com.campus.contest.config;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Configuration;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * HikariCP 显式参数与真实连接验证。
 *
 * <p>Spring Boot 默认已经使用 HikariCP；本测试不引入新连接池，只验证文档中
 * 建议的固定池参数能够创建 HikariCP 并完成一次真实 MySQL 查询。本测试不代表
 * 当前 application.yml 已经应用这些参数，公共配置仍由组长统一修改并验证。</p>
 */
@EnabledIfEnvironmentVariable(named = "RUN_FOUNDATION_HIKARI_TESTS", matches = "true")
@SpringBootTest(
        classes = FoundationHikariConfigTest.TestApplication.class,
        properties = {
                "spring.main.web-application-type=none",
                "spring.datasource.url=${FOUNDATION_MYSQL_URL:jdbc:mysql://localhost:3306/contest_db?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true&useSSL=false}",
                "spring.datasource.username=${FOUNDATION_MYSQL_USERNAME:root}",
                "spring.datasource.password=${FOUNDATION_MYSQL_PASSWORD:}",
                "spring.datasource.hikari.pool-name=contest-hikari",
                "spring.datasource.hikari.minimum-idle=2",
                "spring.datasource.hikari.maximum-pool-size=10",
                "spring.datasource.hikari.connection-timeout=30000",
                "spring.datasource.hikari.idle-timeout=600000",
                "spring.datasource.hikari.max-lifetime=1800000",
                "spring.datasource.hikari.validation-timeout=5000",
                "spring.datasource.hikari.leak-detection-threshold=60000",
                "spring.datasource.hikari.register-mbeans=true"
        }
)
class FoundationHikariConfigTest {

    @Autowired
    private DataSource dataSource;

    @Test
    void hikariPoolIsExplicitAndServesRealMysqlQuery() throws Exception {
        assertThat(dataSource).isInstanceOf(HikariDataSource.class);
        HikariDataSource hikari = (HikariDataSource) dataSource;

        assertThat(hikari.getPoolName()).isEqualTo("contest-hikari");
        assertThat(hikari.getMinimumIdle()).isEqualTo(2);
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(10);
        assertThat(hikari.getConnectionTimeout()).isEqualTo(30_000L);
        assertThat(hikari.getIdleTimeout()).isEqualTo(600_000L);
        assertThat(hikari.getMaxLifetime()).isEqualTo(1_800_000L);
        assertThat(hikari.getValidationTimeout()).isEqualTo(5_000L);
        assertThat(hikari.getLeakDetectionThreshold()).isEqualTo(60_000L);
        assertThat(hikari.isRegisterMbeans()).isTrue();

        try (Connection connection = dataSource.getConnection();
             PreparedStatement statement = connection.prepareStatement("SELECT 1");
             ResultSet result = statement.executeQuery()) {
            assertThat(result.next()).isTrue();
            assertThat(result.getInt(1)).isEqualTo(1);
        }

        HikariPoolMXBean pool = hikari.getHikariPoolMXBean();
        assertThat(pool).isNotNull();
        assertThat(pool.getTotalConnections()).isGreaterThanOrEqualTo(1);
        assertThat(pool.getActiveConnections()).isGreaterThanOrEqualTo(0);
    }

    @Configuration(proxyBeanMethods = false)
    @EnableAutoConfiguration
    static class TestApplication {
    }
}
