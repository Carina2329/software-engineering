package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 新建报名赛道的请求体；赛道归属由 URL 中的 edition 决定。 */
@Data
public class ContestTrackCreateRequest {

    /** 赛道名称，必填。 */
    @NotBlank
    @Size(max = 128)
    @JsonProperty("track_name")
    private String trackName;

    /** 赛道说明。 */
    @Size(max = 500)
    @JsonProperty("track_description")
    private String trackDescription;

    /** 赛题模式：NONE、SINGLE、MULTIPLE 等，具体枚举值由服务层解析校验。 */
    @NotBlank
    @JsonProperty("topic_mode")
    private String topicMode;

    /** 单赛题模式下的标题；是否必填取决于 topic_mode。 */
    @Size(max = 128)
    @JsonProperty("single_topic_title")
    private String singleTopicTitle;

    /** 单赛题模式下的说明。 */
    @Size(max = 512)
    @JsonProperty("single_topic_description")
    private String singleTopicDescription;

    /** 赛道最多承接的队伍数；为空表示不限制。 */
    @Min(1)
    @JsonProperty("max_teams")
    private Integer maxTeams;

    /** 展示排序，允许为 0。 */
    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;

    /** 是否对学生可见：1 可见，0 隐藏。 */
    @Min(0)
    @Max(1)
    @JsonProperty("visible")
    private Integer visible;
}
