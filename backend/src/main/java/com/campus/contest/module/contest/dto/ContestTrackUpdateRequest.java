package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ContestTrackUpdateRequest {

    @NotNull
    @JsonProperty("version")
    private Integer version;

    @Size(max = 128)
    @JsonProperty("track_name")
    private String trackName;

    @Size(max = 500)
    @JsonProperty("track_description")
    private String trackDescription;

    @JsonProperty("topic_mode")
    private String topicMode;

    @Size(max = 128)
    @JsonProperty("single_topic_title")
    private String singleTopicTitle;

    @Size(max = 512)
    @JsonProperty("single_topic_description")
    private String singleTopicDescription;

    @Min(1)
    private Integer maxTeams;

    @JsonIgnore
    private boolean maxTeamsPresent;

    @Min(0)
    @Max(1)
    @JsonProperty("status")
    private Integer status;

    @Min(0)
    @Max(1)
    @JsonProperty("visible")
    private Integer visible;

    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;

    @JsonSetter("max_teams")
    public void setMaxTeams(Integer maxTeams) {
        this.maxTeams = maxTeams;
        this.maxTeamsPresent = true;
    }
}
