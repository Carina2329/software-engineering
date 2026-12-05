package com.campus.contest.module.search.vo;

import com.fasterxml.jackson.annotation.JsonProperty;

public record MatchedEditionVO(
        @JsonProperty("edition_id") String editionId,
        @JsonProperty("edition_name") String editionName
) {
}
