package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 修改固定赛题的请求体；version 必填，用于乐观锁；未传字段保持原值。 */
@Data
public class ContestTopicUpdateRequest {

    /** 客户端持有的题目版本号。 */
    @NotNull
    @JsonProperty("version")
    private Integer version;

    /** 新题目编码。 */
    @Size(max = 32)
    @JsonProperty("topic_code")
    private String topicCode;

    /** 新题目标题。 */
    @Size(max = 128)
    @JsonProperty("topic_name")
    private String topicName;

    /** 新题目说明；空字符串可按更新语义清空。 */
    @Size(max = 512)
    @JsonProperty("topic_description")
    private String topicDescription;

    /** 启用状态：1 启用，0 停用。 */
    @Min(0)
    @Max(1)
    @JsonProperty("status")
    private Integer status;

    /** 新展示顺序。 */
    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;
}
