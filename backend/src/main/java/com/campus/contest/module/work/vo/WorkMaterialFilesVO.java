package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

public record WorkMaterialFilesVO(
        String id,
        @JsonProperty("submission_material_id") String submissionMaterialId,
        @JsonProperty("file_ids") List<String> fileIds,
        int version
) {
}
