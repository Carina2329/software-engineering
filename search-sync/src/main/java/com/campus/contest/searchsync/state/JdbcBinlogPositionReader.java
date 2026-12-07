package com.campus.contest.searchsync.state;

import com.campus.contest.searchsync.config.SyncSettings;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashSet;
import java.util.Set;

public final class JdbcBinlogPositionReader implements BinlogPositionReader {

    private final String jdbcUrl;
    private final String username;
    private final String password;

    public JdbcBinlogPositionReader(SyncSettings settings) {
        this.jdbcUrl = settings.getMysqlUrl();
        this.username = settings.getMysqlUsername();
        this.password = settings.getMysqlPassword();
    }

    @Override
    /**
     * 读取 SHOW MASTER STATUS。
     * 没有结果通常表示 MySQL binary logging 未开启，直接失败而不是继续运行。
     */
    public BinlogPosition current() {
        try (Connection connection = connection();
             Statement statement = connection.createStatement()) {
            try (ResultSet resultSet = statement.executeQuery("SHOW MASTER STATUS")) {
                if (!resultSet.next()) {
                    throw new IllegalStateException(
                            "MySQL binary logging is disabled or MASTER STATUS is unavailable"
                    );
                }
                return new BinlogPosition(
                        resultSet.getString("File"),
                        resultSet.getLong("Position")
                );
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to read MySQL binlog position", exception);
        }
    }

    @Override
    /**
     * 读取 SHOW BINARY LOGS 并检查 checkpoint 文件是否仍存在。
     * 文件被 binlog 过期策略删除时只能重新全量。
     */
    public void requireAvailable(BinlogPosition position) {
        Set<String> availableFiles = new HashSet<>();
        try (Connection connection = connection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SHOW BINARY LOGS")) {
            while (resultSet.next()) {
                availableFiles.add(resultSet.getString("Log_name"));
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("Failed to list MySQL binary logs", exception);
        }
        if (!availableFiles.contains(position.file())) {
            throw new IllegalStateException(
                    "Checkpoint binlog file is no longer available: " + position.file()
                            + ". A full rebuild is required."
            );
        }
    }

    private Connection connection() throws SQLException {
        return DriverManager.getConnection(jdbcUrl, username, password);
    }
}
