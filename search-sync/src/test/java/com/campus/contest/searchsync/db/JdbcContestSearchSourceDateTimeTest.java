package com.campus.contest.searchsync.db;

import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证 JDBC 读取 MySQL DATETIME 时不会受 JVM 默认时区影响。
 *
 * <p>如果先把 DATETIME 转成 Timestamp 再转 LocalDateTime，服务器在 UTC 时区可能
 * 出现 8 小时偏移；这里强制用 {@code getObject(column, LocalDateTime.class)} 读取。</p>
 */
class JdbcContestSearchSourceDateTimeTest {

    /** 读取非空 DATETIME 应原样返回 LocalDateTime，不加减时区。 */
    @Test
    void readsDatetimeAsLocalDateTimeWithoutJvmTimezoneConversion() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        LocalDateTime expected = LocalDateTime.of(2026, 12, 4, 22, 14, 43);
        when(resultSet.getObject("updated_at", LocalDateTime.class))
                .thenReturn(expected);

        assertThat(JdbcContestSearchSource.readLocalDateTime(resultSet, "updated_at"))
                .isEqualTo(expected);
        verify(resultSet).getObject("updated_at", LocalDateTime.class);
    }

    /** 数据库 NULL 时间必须保持 null，不能变成当前时间或抛异常。 */
    @Test
    void preservesNullDatetime() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getObject("work_deadline", LocalDateTime.class))
                .thenReturn(null);

        assertThat(JdbcContestSearchSource.readLocalDateTime(resultSet, "work_deadline"))
                .isNull();
    }
}
