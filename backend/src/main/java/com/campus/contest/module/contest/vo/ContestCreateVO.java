package com.campus.contest.module.contest.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 创建竞赛系列成功后返回的最小结果：ID 与名称，供前端立即刷新列表或进入详情。 */
public record ContestCreateVO(
        String id,
        @JsonProperty("contest_name") String contestName
) {
}
