package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

public record WorkSubmissionVersionVO(
        String id,
        String status,
        int version,
        @JsonProperty("version_no") int versionNo,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        @JsonProperty("material_version") Integer materialVersion
) {

    public WorkSubmissionVersionVO(String id, String status, int version, int versionNo) {
        this(id, status, version, versionNo, null);
    }
}
