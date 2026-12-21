package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record EditionWorkMaterialVO(
        String id,
        @JsonProperty("material_name") String materialName,
        @JsonProperty("material_type") String materialType,
        @JsonProperty("material_mode") String materialMode,
        String visibility,
        @JsonProperty("sort_no") int sortNo,
        @JsonProperty("allowed_extensions") String allowedExtensions,
        @JsonProperty("max_file_size_bytes") Long maxFileSizeBytes,
        @JsonProperty("max_length") Integer maxLength
) {
}
