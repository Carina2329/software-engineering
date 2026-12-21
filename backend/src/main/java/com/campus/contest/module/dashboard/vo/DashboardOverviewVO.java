package com.campus.contest.module.dashboard.vo;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 数字大屏总览响应对象。
 *
 * <p>同时用于 HTTP 总览接口的响应体和 WebSocket 广播消息的数据载荷。包含生成
 * 时间、数据来源说明、基础汇总指标、竞赛运营指标、省份学校分布、用户角色分布
 * 以及即将截止报名列表。紧凑构造器把三个列表字段归一为空不可变列表，避免
 * 前端处理 null。</p>
 */
public record DashboardOverviewVO(
        /** 快照生成时间，按业务时区带偏移量输出，格式 yyyy-MM-dd'T'HH:mm:ssXXX。 */
        @JsonProperty("generated_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING, pattern = "yyyy-MM-dd'T'HH:mm:ssXXX")
        OffsetDateTime generatedAt,
        /** 数据来源说明文本。 */
        @JsonProperty("data_source") String dataSource,
        /** 基础汇总指标（有效学校、活跃用户、报名中届次、待审核归属）。 */
        DashboardSummaryVO summary,
        /** 竞赛运营指标及级别分布。 */
        @JsonProperty("contest_operations") DashboardContestOperationsVO contestOperations,
        /** 按省份统计的有效学校数量列表。 */
        @JsonProperty("province_schools") List<DashboardProvinceSchoolVO> provinceSchools,
        /** 按角色统计的有效用户数量列表。 */
        @JsonProperty("user_roles") List<DashboardUserRoleVO> userRoles,
        /** 未来 7 天内即将截止报名的届次列表。 */
        @JsonProperty("upcoming_deadlines") List<DashboardDeadlineVO> upcomingDeadlines
) {
    /** 归一化列表字段：为 null 时使用空列表，否则复制为不可变列表。 */
    public DashboardOverviewVO {
        provinceSchools = provinceSchools == null ? List.of() : List.copyOf(provinceSchools);
        userRoles = userRoles == null ? List.of() : List.copyOf(userRoles);
        upcomingDeadlines = upcomingDeadlines == null ? List.of() : List.copyOf(upcomingDeadlines);
    }
}
