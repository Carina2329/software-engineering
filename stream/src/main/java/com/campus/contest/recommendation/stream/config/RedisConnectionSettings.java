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

    /** Flink 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** Redis 主机名或容器服务名。 */
    private final String host;
    /** Redis 端口，范围 1-65535。 */
    private final int port;
    /** Redis 密码；本地无认证时为 null，不应打印到日志。 */
    private final String password;
    /** Redis 逻辑数据库编号，从 0 开始。 */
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

    /** 返回 Redis 主机地址。 */
    public String getHost() {
        return host;
    }

    /** 返回 Redis 端口。 */
    public int getPort() {
        return port;
    }

    /** 返回 Redis 密码，供 RedisClients 建立连接；调用方不得落盘或记录日志。 */
    public String getPassword() {
        return password;
    }

    /** 返回 Redis 逻辑数据库编号。 */
    public int getDatabase() {
        return database;
    }

    /** 校验并去除主机字符串两侧空白。 */
    private static String requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " must not be blank");
        }
        return value.trim();
    }

    /** 校验 TCP 端口合法范围。 */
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

    /** 生成包含连接参数的哈希值，用于值对象比较和测试。 */
    @Override
    public int hashCode() {
        return Objects.hash(host, port, password, database);
    }
}
