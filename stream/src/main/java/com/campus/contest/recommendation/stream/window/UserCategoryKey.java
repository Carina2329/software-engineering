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

    /** Flink 序列化版本号。 */
    private static final long serialVersionUID = 1L;

    /** 用户 ID，第一版直接使用登录用户 ID。 */
    private String userId;
    /** 竞赛分类编码，同一用户不同分类分属不同窗口。 */
    private String category;

    /** Flink 反序列化可能先调用无参构造，再通过 setter 恢复字段。 */
    public UserCategoryKey() {
    }

    /** 使用完整业务键创建分组键。 */
    public UserCategoryKey(String userId, String category) {
        this.userId = userId;
        this.category = category;
    }

    /** 返回用户 ID。 */
    public String getUserId() {
        return userId;
    }

    /** 设置用户 ID，供 Flink POJO 反序列化恢复状态。 */
    public void setUserId(String userId) {
        this.userId = userId;
    }

    /** 返回分类编码。 */
    public String getCategory() {
        return category;
    }

    /** 设置分类编码。 */
    public void setCategory(String category) {
        this.category = category;
    }

    /** 只有 userId 和 category 都相等才视为同一个 Flink key。 */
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
