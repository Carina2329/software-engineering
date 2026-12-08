package com.campus.contest.searchsync.db;

import org.junit.jupiter.api.Test;

import java.sql.ResultSet;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class JdbcContestSearchSourceDateTimeTest {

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

    @Test
    void preservesNullDatetime() throws Exception {
        ResultSet resultSet = mock(ResultSet.class);
        when(resultSet.getObject("work_deadline", LocalDateTime.class))
                .thenReturn(null);

        assertThat(JdbcContestSearchSource.readLocalDateTime(resultSet, "work_deadline"))
                .isNull();
    }
}
