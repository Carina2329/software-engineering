package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class WorkMaterialUrlUpdateRequest {

    @NotBlank
    @JsonProperty("submission_material_id")
    private String submissionMaterialId;

    @Size(max = 1000)
    @JsonProperty("url_value")
    private String urlValue;
}
