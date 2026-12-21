package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class WorkFileSetRequest {

    @NotNull
    @Size(max = 20)
    @JsonProperty("file_ids")
    private List<@NotBlank String> fileIds;

    @NotNull
    private Integer version;
}
