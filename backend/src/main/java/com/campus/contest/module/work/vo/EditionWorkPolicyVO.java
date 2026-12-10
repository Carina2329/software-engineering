package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

public record EditionWorkPolicyVO(
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("material_version") int materialVersion,
        @JsonProperty("material_frozen_at") OffsetDateTime materialFrozenAt,
        @JsonProperty("rubric_version") int rubricVersion,
        @JsonProperty("rubric_frozen_at") OffsetDateTime rubricFrozenAt,
        List<EditionWorkMaterialVO> materials
) {
}
