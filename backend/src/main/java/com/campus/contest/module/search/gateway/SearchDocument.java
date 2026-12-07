package com.campus.contest.module.search.gateway;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * contest_search_v1 文档的读取视图。只保留接口需要的字段，
 * 未登记字段由宽松反序列化忽略，mapping 仍由公共契约约束。
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class SearchDocument {

    /** ES 文档 _id，也是业务上的届次主键。 */
    @JsonProperty("edition_id")
    private String editionId;
    /** 所属竞赛 ID，用于正式结果按竞赛聚合。 */
    @JsonProperty("contest_id")
    private String contestId;
    /** 竞赛名称，正文搜索、联想和高亮都会使用。 */
    @JsonProperty("contest_name")
    private String contestName;
    /** 竞赛系列编码，保留给结果展示和后续业务扩展。 */
    @JsonProperty("series_code")
    private String seriesCode;
    /** 分类编码，keyword 精确筛选使用。 */
    @JsonProperty("category")
    private String category;
    /** 分类展示名称，text 搜索和结果展示使用。 */
    @JsonProperty("category_name")
    private String categoryName;
    /** SCHOOL、PROVINCE、NATIONAL。 */
    @JsonProperty("level")
    private String level;
    /** 主办方，正文可搜索，精确字段在 mapping 中另有 keyword 子字段。 */
    @JsonProperty("organizer")
    private String organizer;
    /** 竞赛简介，正文搜索和高亮字段。 */
    @JsonProperty("intro")
    private String intro;
    /** 届次名称，正文搜索、联想和高亮字段。 */
    @JsonProperty("edition_name")
    private String editionName;
    /** 届次年份。 */
    @JsonProperty("year")
    private Integer year;
    /** 真实 EditionStatus 枚举名，不是数据库数字。 */
    @JsonProperty("status")
    private String status;
    /** 真实可见范围枚举名。 */
    @JsonProperty("visibility")
    private String visibility;
    /** 管理范围字段：所属组织。 */
    @JsonProperty("owner_org_id")
    private String ownerOrgId;
    /** 普通用户本校可见字段。 */
    @JsonProperty("school_id")
    private String schoolId;
    /** 普通用户本省可见字段。 */
    @JsonProperty("province_code")
    private String provinceCode;
    /** 报名截止时间。 */
    @JsonProperty("register_deadline")
    private String registerDeadline;
    /** 作品截止时间。 */
    @JsonProperty("work_deadline")
    private String workDeadline;
    /** 文档更新时间。 */
    @JsonProperty("updated_at")
    private String updatedAt;
}
