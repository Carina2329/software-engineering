package com.campus.contest.storage;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ProgressInputStreamTest {

    @Test
    void reportsProgressOnlyWhenConfiguredIntervalHasElapsed() throws Exception {
        byte[] content = "progress-data".getBytes(StandardCharsets.UTF_8);
        AtomicInteger callbacks = new AtomicInteger();

        try (ProgressInputStream input = new ProgressInputStream(
                new ByteArrayInputStream(content),
                callbacks::incrementAndGet,
                0
        )) {
            assertThat(input.readAllBytes()).isEqualTo(content);
        }

        assertThat(callbacks.get()).isPositive();
    }

    @Test
    void doesNotReportProgressBeforeTheIntervalElapses() throws Exception {
        byte[] content = "progress-data".getBytes(StandardCharsets.UTF_8);
        AtomicInteger callbacks = new AtomicInteger();

        try (ProgressInputStream input = new ProgressInputStream(
                new ByteArrayInputStream(content),
                callbacks::incrementAndGet,
                Long.MAX_VALUE
        )) {
            assertThat(input.readAllBytes()).isEqualTo(content);
        }

        assertThat(callbacks).hasValue(0);
    }
}
