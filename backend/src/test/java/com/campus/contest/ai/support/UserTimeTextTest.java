package com.campus.contest.ai.support;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class UserTimeTextTest {

    @Test
    void normalize_rewrites_iso_with_offset_to_readable_text() {
        assertThat(UserTimeText.normalize("报名截止时间是2027-01-15T23:59+08:00。"))
                .isEqualTo("报名截止时间是2027年1月15日 23:59。");
    }

    @Test
    void normalize_keeps_wall_time_for_shanghai_offset() {
        assertThat(UserTimeText.normalize("2027-01-15T23:59:00+08:00"))
                .isEqualTo("2027年1月15日 23:59");
    }

    @Test
    void normalize_converts_utc_to_shanghai_time() {
        assertThat(UserTimeText.normalize("2027-01-15T15:59Z"))
                .isEqualTo("2027年1月15日 23:59");
    }

    @Test
    void normalize_handles_plain_local_date_time_without_offset() {
        assertThat(UserTimeText.normalize("截止 2027-01-15T23:59"))
                .isEqualTo("截止 2027年1月15日 23:59");
    }

    @Test
    void normalize_leaves_plain_text_untouched() {
        String text = "每队 3 到 5 人，报名已截止。";
        assertThat(UserTimeText.normalize(text)).isSameAs(text);
        assertThat(UserTimeText.normalize(null)).isNull();
    }

    @Test
    void readable_formats_java_time_values() {
        assertThat(UserTimeText.readable(OffsetDateTime.of(
                2027, 1, 15, 23, 59, 0, 0, ZoneOffset.ofHours(8))))
                .isEqualTo("2027年1月15日 23:59");
        assertThat(UserTimeText.readable(LocalDateTime.of(2027, 3, 1, 23, 59)))
                .isEqualTo("2027年3月1日 23:59");
        assertThat(UserTimeText.readable(null)).isNull();
    }
}
