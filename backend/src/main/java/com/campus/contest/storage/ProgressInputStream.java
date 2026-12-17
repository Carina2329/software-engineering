package com.campus.contest.storage;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 仅在有真实字节读取时通知进度，供对象存储最终上传阶段刷新任务租约。
 */
final class ProgressInputStream extends FilterInputStream {

    private static final long DEFAULT_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    private final Runnable onProgress;
    private final long intervalNanos;
    private long lastProgressNanos = System.nanoTime();

    ProgressInputStream(InputStream in, Runnable onProgress) {
        this(in, onProgress, DEFAULT_INTERVAL_NANOS);
    }

    ProgressInputStream(InputStream in, Runnable onProgress, long intervalNanos) {
        super(Objects.requireNonNull(in, "in"));
        this.onProgress = Objects.requireNonNull(onProgress, "onProgress");
        this.intervalNanos = Math.max(0, intervalNanos);
    }

    @Override
    public int read() throws IOException {
        int value = super.read();
        notifyProgress(value >= 0 ? 1 : -1);
        return value;
    }

    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int read = super.read(buffer, offset, length);
        notifyProgress(read);
        return read;
    }

    private void notifyProgress(long bytesRead) {
        if (bytesRead <= 0) {
            return;
        }
        long now = System.nanoTime();
        if (now - lastProgressNanos >= intervalNanos) {
            lastProgressNanos = now;
            onProgress.run();
        }
    }
}
