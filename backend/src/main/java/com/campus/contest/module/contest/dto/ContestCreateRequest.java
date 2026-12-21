package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/** 新建竞赛系列接口的请求体；字段名通过 Jackson 映射为 OpenAPI 中的下划线参数。 */
@Data
public class ContestCreateRequest {

    /** 竞赛系列名称，必填且最长 128 个字符。 */
    @NotBlank
    @Size(max = 128)
    @JsonProperty("contest_name")
    private String contestName;

    /** 竞赛级别：SCHOOL、PROVINCE 或 NATIONAL；留空时由服务层按默认规则处理。 */
    @JsonProperty("level")
    private String level;

    /** 竞赛系列编码，创建后用于业务识别；格式和唯一性由服务层再次校验。 */
    @NotBlank
    @Size(max = 32)
    @JsonProperty("series_code")
    private String seriesCode;

    /** 竞赛分类编码；必须属于启用的 CONTEST_CATEGORY 字典，供推荐和搜索使用。 */
    @NotBlank
    @Size(max = 32)
    @JsonProperty("category")
    private String category;

    /** 主办方名称，可选。 */
    @Size(max = 128)
    @JsonProperty("organizer")
    private String organizer;

    /** 竞赛简介，可选，最长 1000 个字符。 */
    @Size(max = 1000)
    @JsonProperty("intro")
    private String intro;
}
