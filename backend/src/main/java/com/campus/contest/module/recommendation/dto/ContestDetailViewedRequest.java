package com.campus.contest.module.recommendation.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

@Data
public class ContestDetailViewedRequest {

    @NotBlank
    @Size(max = 64)
    @JsonProperty("event_id")
    private String eventId;

    @NotBlank
    @Size(max = 32)
    @JsonProperty("contest_id")
    private String contestId;

    @Size(max = 64)
    @JsonProperty("client_ts")
    private String clientTs;
}
