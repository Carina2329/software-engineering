package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class WorkSubmissionUpdateRequest {

    @NotNull
    private Integer version;

    @Size(max = 128)
    @JsonProperty("work_title")
    private String workTitle;

    @Size(max = 500)
    private String summary;

    @JsonProperty("topic_id")
    private String topicId;

    @Size(max = 128)
    @JsonProperty("project_name")
    private String projectName;

    @Size(max = 64)
    @JsonProperty("project_direction")
    private String projectDirection;

    @Size(max = 1000)
    @JsonProperty("project_description")
    private String projectDescription;

    @Size(max = 512)
    @JsonProperty("tech_keywords")
    private String techKeywords;

    @Size(max = 500)
    @JsonProperty("innovation_summary")
    private String innovationSummary;

    @Size(max = 20)
    @Valid
    @JsonProperty("material_urls")
    private List<WorkMaterialUrlUpdateRequest> materialUrls;
}
