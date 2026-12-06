package com.campus.contest.module.work.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import lombok.Data;

@Data
public class WorkSubmissionVersionRequest {

    @NotNull
    @PositiveOrZero
    private Integer version;
}
