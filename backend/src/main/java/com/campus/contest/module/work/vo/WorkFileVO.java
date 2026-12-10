package com.campus.contest.module.work.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record WorkFileVO(
        @JsonProperty("file_id") String fileId,
        @JsonProperty("file_name") String fileName,
        @JsonProperty("mime_type") String mimeType,
        @JsonProperty("file_size") long fileSize
) {
}
