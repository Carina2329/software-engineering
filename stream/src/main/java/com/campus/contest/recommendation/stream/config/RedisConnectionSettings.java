package com.campus.contest.recommendation.stream.config;

import java.io.Serializable;
import java.util.Objects;

/**
 * Flink 访问 Redis 所需的不可变连接配置。
 *
 * <p>该对象会随作业图序列化到 TaskManager，因此只保存基本类型，不持有真实
 * 连接。构造阶段完成 host、端口和 database 校验，让错误配置在作业提交前失败。</p>
 */
public final class RedisConnectionSettings implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String host;
    private final int port;
    private final String password;
    private final int database;

    /** 空密码归一化为 null；数据库编号不能为负。 */
    public RedisConnectionSettings(String host, int port, String password, int database) {
        this.host = requireText(host, "redis host");
        this.port = requireValidPort(port);
        this.password = password == null || password.isBlank() ? null : password;
        if (database < 0) {
            throw new IllegalArgumentException("redis database must be >= 0");
        }
        this.database = database;
    }

    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    public String getPassword() {
        return password;
    }

    public int getDatabase() {
        return database;
    }

    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    private static int requireValidPort(int port) {
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("redis port must be between 1 and 65535");
        }
        return port;
    }

    /** 配置按值比较，便于测试验证参数解析结果。 */
    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof RedisConnectionSettings)) {
            return false;
        }
        RedisConnectionSettings that = (RedisConnectionSettings) other;
        return port == that.port
                && database == that.database
                && host.equals(that.host)
                && Objects.equals(password, that.password);
    }

    @Override
    public int hashCode() {
        return Objects.hash(host, port, password, database);
    }
}
