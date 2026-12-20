package com.campus.contest.module.system.dto;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * EP-010 操作日志分页查询条件。
 *
 * <p>这里保留字符串形式的 sort/result，是为了在 Service 层统一做格式解释和错误文案；
 * 所有条件在进入 Mapper 前都会转换成参数化查询，不作为 SQL 片段直接拼接。</p>
 */
@Data
public class OperationLogPageQuery {

    /** 页码，默认 1，必须为正整数。 */
    private Integer page;

    /** 每页数量，默认 20，最大 100。 */
    private Integer size;

    /** 排序表达式，如 "-created_at,-id"；最多两个白名单字段。 */
    private String sort;

    /** 操作人用户 ID 精确过滤。 */
    private Long userId;

    /** 业务模块编码精确过滤，最大 64 字符。 */
    private String module;

    /** 操作编码或操作名称精确过滤，最大 128 字符。 */
    private String operation;

    /** SUCCESS、0 或 1～999999 的错误码。 */
    private String result;

    /** 请求级追踪号，最大 64 字符。 */
    private String traceId;

    /** 查询开始时刻，包含；必须与 createdTo 同时出现。 */
    private OffsetDateTime createdFrom;

    /** 查询结束时刻，不包含；与 createdFrom 的跨度不能超过 90 天。 */
    private OffsetDateTime createdTo;
}
