package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;

/**
 * 数字大屏“即将截止报名”列表项。
 *
 * <p>描述一个未来 7 天内报名截止的届次及其所属竞赛的基本信息。报名截止时间
 * 按 {@code yyyy-MM-dd'T'HH:mm:ssXXX} 格式输出，携带明确时区偏移量。</p>
 */
public record DashboardDeadlineVO(
        /** 届次 ID，按字符串输出避免前端精度问题。 */
        @JsonProperty("edition_id") String editionId,
        /** 届次名称。 */
        @JsonProperty("edition_name") String editionName,
        /** 所属竞赛系列名称。 */
        @JsonProperty("contest_name") String contestName,
        /** 届次级别（SCHOOL、PROVINCE 或 NATIONAL）。 */
        String level,
        /** 报名截止时间，带时区偏移量，格式为 yyyy-MM-dd'T'HH:mm:ssXXX。 */
        @JsonProperty("register_deadline")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime registerDeadline
) {
}
