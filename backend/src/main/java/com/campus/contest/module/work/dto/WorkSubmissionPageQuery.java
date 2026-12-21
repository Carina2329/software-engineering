package com.campus.contest.module.work.dto;

import lombok.Data;

@Data
public class WorkSubmissionPageQuery {

    private Integer page;
    private Integer size;
    private String status;
    private String keyword;
    private String teamId;
}
