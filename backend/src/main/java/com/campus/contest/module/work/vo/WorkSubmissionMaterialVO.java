package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record WorkSubmissionMaterialVO(
        @JsonProperty("submission_material_id") String submissionMaterialId,
        @JsonProperty("material_name") String materialName,
        @JsonProperty("material_type") String materialType,
        @JsonProperty("material_mode") String materialMode,
        String visibility,
        @JsonProperty("sort_no") int sortNo,
        @JsonProperty("url_value") String urlValue,
        List<WorkFileVO> files
) {
}
