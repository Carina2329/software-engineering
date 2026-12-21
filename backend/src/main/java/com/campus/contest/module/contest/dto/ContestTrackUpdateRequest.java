package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 编辑报名赛道的请求体；maxTeamsPresent 用来区分“未传 max_teams”和“显式传 null”。 */
@Data
public class ContestTrackUpdateRequest {

    /** 客户端读取到的赛道版本号，必须与数据库当前版本一致。 */
    @NotNull
    @JsonProperty("version")
    private Integer version;

    /** 新赛道名称。 */
    @Size(max = 128)
    @JsonProperty("track_name")
    private String trackName;

    /** 新赛道说明。 */
    @Size(max = 500)
    @JsonProperty("track_description")
    private String trackDescription;

    /** 新赛题模式；模式切换前服务层会检查已有题目是否允许迁移。 */
    @JsonProperty("topic_mode")
    private String topicMode;

    /** 单赛题标题。 */
    @Size(max = 128)
    @JsonProperty("single_topic_title")
    private String singleTopicTitle;

    /** 单赛题说明。 */
    @Size(max = 512)
    @JsonProperty("single_topic_description")
    private String singleTopicDescription;

    /** 新队伍名额上限；显式传 null 表示取消上限。 */
    @Min(1)
    private Integer maxTeams;

    /** 仅用于服务层判断 JSON 中是否真的出现了 max_teams，不参与序列化。 */
    @JsonIgnore
    private boolean maxTeamsPresent;

    /** 新启用状态：1 启用，0 停用。 */
    @Min(0)
    @Max(1)
    @JsonProperty("status")
    private Integer status;

    /** 新可见状态：1 可见，0 隐藏。 */
    @Min(0)
    @Max(1)
    @JsonProperty("visible")
    private Integer visible;

    /** 新展示顺序。 */
    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;

    /**
     * Jackson 在读到 max_teams 字段时调用此 setter。
     *
     * <p>即使 JSON 值为 null 也会执行，因此能保留“显式清空名额上限”的语义。</p>
     */
    @JsonSetter("max_teams")
    public void setMaxTeams(Integer maxTeams) {
        this.maxTeams = maxTeams;
        this.maxTeamsPresent = true;
    }
}
