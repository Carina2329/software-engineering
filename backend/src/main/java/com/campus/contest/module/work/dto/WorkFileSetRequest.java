package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

@Data
public class WorkFileSetRequest {

    @NotBlank
    @JsonProperty("file_id")
    private String fileId;

    @NotNull
    private Integer version;
}
