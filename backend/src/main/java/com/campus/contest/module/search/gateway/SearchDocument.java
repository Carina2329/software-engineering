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

    @JsonProperty("edition_id")
    private String editionId;
    @JsonProperty("contest_id")
    private String contestId;
    @JsonProperty("contest_name")
    private String contestName;
    @JsonProperty("series_code")
    private String seriesCode;
    @JsonProperty("category")
    private String category;
    @JsonProperty("category_name")
    private String categoryName;
    @JsonProperty("level")
    private String level;
    @JsonProperty("organizer")
    private String organizer;
    @JsonProperty("intro")
    private String intro;
    @JsonProperty("edition_name")
    private String editionName;
    @JsonProperty("year")
    private Integer year;
    @JsonProperty("status")
    private String status;
    @JsonProperty("visibility")
    private String visibility;
    @JsonProperty("owner_org_id")
    private String ownerOrgId;
    @JsonProperty("school_id")
    private String schoolId;
    @JsonProperty("province_code")
    private String provinceCode;
    @JsonProperty("register_deadline")
    private String registerDeadline;
    @JsonProperty("work_deadline")
    private String workDeadline;
    @JsonProperty("updated_at")
    private String updatedAt;
}
