package com.campus.contest.recommendation.stream.window;

import java.io.Serializable;

/**
 * 一个完成窗口的只读计算结果。
 *
 * <p>该对象既用于窗口算子向下游 NoOpSink 输出，也表示一次已完成的用户分类
 * 统计。偏好事实本身保存在 Redis 窗口桶中，不直接写入 MySQL。</p>
 */
public class PreferenceWindowResult implements Serializable {

    /** Flink POJO 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 浏览行为所属用户 ID。 */
    private final String userId;
    /** 被浏览竞赛的分类编码。 */
    private final String category;
    /** 5 分钟滚动窗口起点，UTC epoch 秒。 */
    private final long windowStartEpochSecond;
    /** 窗口结束时间，UTC epoch 秒；滚动窗口通常为起点 + 300。 */
    private final long windowEndEpochSecond;
    /** 去重后属于该窗口的有效浏览次数。 */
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

    /** 返回用户 ID。 */
    public String getUserId() {
        return userId;
    }

    /** 返回竞赛分类编码。 */
    public String getCategory() {
        return category;
    }

    /** 返回窗口起点 UTC epoch 秒。 */
    public long getWindowStartEpochSecond() {
        return windowStartEpochSecond;
    }

    /** 返回窗口结束 UTC epoch 秒。 */
    public long getWindowEndEpochSecond() {
        return windowEndEpochSecond;
    }

    /** 返回窗口内有效浏览次数。 */
    public long getViewCount() {
        return viewCount;
    }
}
