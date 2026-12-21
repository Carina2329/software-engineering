package com.campus.contest.module.team.vo;

/**
 * 团队或子资源更新后的 ID 与乐观锁版本响应。
 */
public record TeamVersionVO(
        String id,
        int version
) {
}
