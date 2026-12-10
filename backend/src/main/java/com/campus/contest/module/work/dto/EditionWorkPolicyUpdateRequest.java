package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.util.List;

@Data
public class EditionWorkPolicyUpdateRequest {

    @NotNull
    @JsonProperty("material_version")
    private Integer materialVersion;

    @NotNull
    @Size(max = 20)
    @Valid
    private List<MaterialRequest> materials;

    @Data
    public static class MaterialRequest {

        @NotBlank
        @Size(max = 100)
        @JsonProperty("material_name")
        private String materialName;

        @NotBlank
        @JsonProperty("material_type")
        private String materialType;

        @NotBlank
        @JsonProperty("material_mode")
        private String materialMode;

        @NotBlank
        private String visibility;

        @NotNull
        @Min(1)
        @Max(20)
        @JsonProperty("sort_no")
        private Integer sortNo;

        @Size(max = 128)
        @JsonProperty("allowed_extensions")
        private String allowedExtensions;

        @Min(1)
        @Max(5368709120L)
        @JsonProperty("max_file_size_bytes")
        private Long maxFileSizeBytes;

        @Min(1)
        @Max(1000)
        @JsonProperty("max_length")
        private Integer maxLength;
    }
}
