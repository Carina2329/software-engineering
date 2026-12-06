package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record WorkSubmissionVersionVO(
        String id,
        String status,
        int version,
        @JsonProperty("version_no") int versionNo
) {
}
