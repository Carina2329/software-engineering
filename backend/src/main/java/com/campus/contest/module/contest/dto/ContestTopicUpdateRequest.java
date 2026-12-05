package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ContestTopicUpdateRequest {

    @NotNull
    @JsonProperty("version")
    private Integer version;

    @Size(max = 32)
    @JsonProperty("topic_code")
    private String topicCode;

    @Size(max = 128)
    @JsonProperty("topic_name")
    private String topicName;

    @Size(max = 512)
    @JsonProperty("topic_description")
    private String topicDescription;

    @Min(0)
    @Max(1)
    @JsonProperty("status")
    private Integer status;

    @Min(0)
    @JsonProperty("sort_order")
    private Integer sortOrder;
}
