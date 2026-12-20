package com.campus.contest.storage;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * 按真实数据消费进度触发回调的包装输入流。
 *
 * <p>SeaweedFS 合并阶段的最终 putObject 由 SDK 读取临时文件完成。这里把 S3 SDK 对输入流的
 * read 调用转换成 {@code onProgress} 回调：只有 SDK 真正消费了字节，才按固定节流间隔刷新
 * upload_task.updated_at，从而让合并心跳反映事实上传进度，而不是独立的“定时续命”线程。</p>
 *
 * <p>读返回 EOF 或异常时不触发进展通知，避免把长期阻塞误判为活跃。</p>
 */
final class ProgressInputStream extends FilterInputStream {

    /** 两次进展回调之间的最小时间间隔，默认 30 秒。 */
    private static final long DEFAULT_INTERVAL_NANOS = TimeUnit.SECONDS.toNanos(30);

    /** 进展回调，通常调用 heartbeatMerging；失败由上层 S3 调用链传播。 */
    private final Runnable onProgress;
    /** 节流间隔，便于单元测试使用更短值。 */
    private final long intervalNanos;
    /** 上一次触发回调的单调时钟时间，使用 nanoTime 避免系统时间调整影响。 */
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

    /**
     * 批量读取后按已读取字节数判断是否需要回调。
     *
     * @param read 实际读取字节数；-1 表示 EOF，不触发进度
     */
    @Override
    public int read(byte[] buffer, int offset, int length) throws IOException {
        int read = super.read(buffer, offset, length);
        notifyProgress(read);
        return read;
    }

    /** 对真实读取做节流，只有跨过 intervalNanos 才执行回调，避免每个 buffer 都访问数据库。 */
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
