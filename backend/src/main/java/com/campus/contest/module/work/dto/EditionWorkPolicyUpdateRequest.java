package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class EditionWorkPolicyUpdateRequest {

    @NotNull
    private Integer version;

    @JsonProperty("main_material_mode")
    private String mainMaterialMode;

    @Size(max = 64)
    @JsonProperty("main_material_name")
    private String mainMaterialName;

    @Size(max = 128)
    @JsonProperty("main_material_extensions")
    private String mainMaterialExtensions;

    @Min(1)
    @JsonProperty("main_material_max_mb")
    private Integer mainMaterialMaxMb;

    @JsonProperty("code_archive_mode")
    private String codeArchiveMode;

    @Size(max = 128)
    @JsonProperty("code_archive_extensions")
    private String codeArchiveExtensions;

    @Min(1)
    @JsonProperty("code_archive_max_mb")
    private Integer codeArchiveMaxMb;

    @JsonProperty("demo_video_mode")
    private String demoVideoMode;

    @Min(1)
    @JsonProperty("demo_video_max_length")
    private Integer demoVideoMaxLength;

    @JsonProperty("git_repo_mode")
    private String gitRepoMode;

    @Min(1)
    @JsonProperty("git_repo_max_length")
    private Integer gitRepoMaxLength;
}
