package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/** 某一届次给指定学校设置名额上限的请求项。 */
@Data
public class EditionSchoolQuotaRequest {

    /** 学校 ID，字符串先接收再在服务层解析为 Long，以便返回统一参数错误。 */
    @NotBlank
    @JsonProperty("school_id")
    private String schoolId;

    /** 该校最多可报名的队伍数，必须大于 0。 */
    @Min(1)
    @JsonProperty("max_teams")
    private Integer maxTeams;
}
