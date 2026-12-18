package com.campus.contest.module.system.dto;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * EP-010 操作日志分页查询条件。
 */
@Data
public class OperationLogPageQuery {

    private Integer page;

    private Integer size;

    private String sort;

    private Long userId;

    private String module;

    private String operation;

    private String result;

    private String traceId;

    private OffsetDateTime createdFrom;

    private OffsetDateTime createdTo;
}
