package com.campus.contest.recommendation.stream.window;

import java.io.Serializable;

/**
 * 一个完成窗口的只读计算结果。
 *
 * <p>该对象既用于窗口算子向下游 NoOpSink 输出，也表示一次已完成的用户分类
 * 统计。偏好事实本身保存在 Redis 窗口桶中，不直接写入 MySQL。</p>
 */
public class PreferenceWindowResult implements Serializable {

    private static final long serialVersionUID = 1L;

    private final String userId;
    private final String category;
    private final long windowStartEpochSecond;
    private final long windowEndEpochSecond;
    private final long viewCount;

    /** 保存用户、分类、窗口边界和最终次数，所有时间字段都是 UTC epoch 秒。 */
    public PreferenceWindowResult(
            String userId,
            String category,
            long windowStartEpochSecond,
            long windowEndEpochSecond,
            long viewCount
    ) {
        this.userId = userId;
        this.category = category;
        this.windowStartEpochSecond = windowStartEpochSecond;
        this.windowEndEpochSecond = windowEndEpochSecond;
        this.viewCount = viewCount;
    }

    public String getUserId() {
        return userId;
    }

    public String getCategory() {
        return category;
    }

    public long getWindowStartEpochSecond() {
        return windowStartEpochSecond;
    }

    public long getWindowEndEpochSecond() {
        return windowEndEpochSecond;
    }

    public long getViewCount() {
        return viewCount;
    }
}
