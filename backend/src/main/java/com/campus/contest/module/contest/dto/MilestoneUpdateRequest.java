package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.OffsetDateTime;

/** 修改赛程节点的请求体；未提交的字段保持原值，version 防止并发覆盖。 */
@Data
public class MilestoneUpdateRequest {

    /** 新节点名称。 */
    @Size(min = 1, max = 64)
    @JsonProperty("node_name")
    private String nodeName;

    /** 新开始时间。 */
    @JsonProperty("start_time")
    private OffsetDateTime startTime;

    /** 新结束时间。 */
    @JsonProperty("end_time")
    private OffsetDateTime endTime;

    /** 新启用状态。 */
    @JsonProperty("enabled")
    private Boolean enabled;

    @NotNull
    @JsonProperty("version")
    private Integer version;
}
