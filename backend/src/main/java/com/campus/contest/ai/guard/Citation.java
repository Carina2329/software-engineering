package com.campus.contest.ai.guard;

import com.fasterxml.jackson.annotation.JsonProperty;

public record Citation(
        int index,
        @JsonProperty("chunk_id") String chunkId,
        @JsonProperty("doc_title") String docTitle,
        @JsonProperty("doc_version") int docVersion,
        @JsonProperty("section_path") String sectionPath,
        @JsonProperty("page_no") Integer pageNo,
        String snippet,
        @JsonProperty("effective_from") String effectiveFrom
) {
}
