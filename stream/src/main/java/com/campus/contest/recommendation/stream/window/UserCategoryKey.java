package com.campus.contest.recommendation.stream.window;

import java.io.Serializable;
import java.util.Objects;

/**
 * Flink 窗口的分组键：同一用户、同一竞赛分类。
 *
 * <p>必须同时实现稳定的 equals/hashCode，否则语义上相同的用户分类可能被
 * Flink 分到不同 key 组，导致同一个窗口被拆成多次统计。</p>
 */
public class UserCategoryKey implements Serializable {

    private static final long serialVersionUID = 1L;

    private String userId;
    private String category;

    /** Flink 反序列化可能先调用无参构造，再通过 setter 恢复字段。 */
    public UserCategoryKey() {
    }

    public UserCategoryKey(String userId, String category) {
        this.userId = userId;
        this.category = category;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof UserCategoryKey)) {
            return false;
        }
        UserCategoryKey that = (UserCategoryKey) other;
        return Objects.equals(userId, that.userId)
                && Objects.equals(category, that.category);
    }

    /** 根据业务 key 字段计算分组哈希，不包含对象身份。 */
    @Override
    public int hashCode() {
        return Objects.hash(userId, category);
    }
}
