package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.OffsetDateTime;

/** 为届次新增赛程节点的请求体。 */
@Data
public class MilestoneCreateRequest {

    /** 节点类型，例如报名开始、报名截止、作品提交等。 */
    @NotBlank
    @JsonProperty("node_type")
    private String nodeType;

    /** 前端展示的节点名称。 */
    @NotBlank
    @Size(max = 64)
    @JsonProperty("node_name")
    private String nodeName;

    /** 节点开始时间，接口用带时区偏移的 OffsetDateTime。 */
    @NotNull
    @JsonProperty("start_time")
    private OffsetDateTime startTime;

    /** 节点结束时间；必须不早于开始时间。 */
    @NotNull
    @JsonProperty("end_time")
    private OffsetDateTime endTime;

    /** 是否启用，为空时服务层按默认启用处理。 */
    @JsonProperty("enabled")
    private Boolean enabled;
}
