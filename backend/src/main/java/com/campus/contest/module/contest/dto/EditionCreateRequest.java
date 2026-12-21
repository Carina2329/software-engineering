package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.OffsetDateTime;

/** 新建届次的请求体；一个届次属于某个竞赛系列，并保存范围、赛程和组队规则。 */
@Data
public class EditionCreateRequest {

    /** 届次名称，例如“2026 全国总决赛”。 */
    @NotBlank
    @Size(max = 128)
    @JsonProperty("edition_name")
    private String editionName;

    /** 举办年份，允许 2000 至 2100。 */
    @NotNull
    @Min(2000)
    @Max(2100)
    private Integer year;

    /** 主办组织 ID；服务层会结合当前管理员的组织范围校验能否使用该组织。 */
    @JsonProperty("owner_org_id")
    private String ownerOrgId;

    /** 这届比赛的实际级别。 */
    @NotBlank
    @JsonProperty("level")
    private String level;

    /** 校级比赛所属学校 ID；对应学校范围。 */
    @JsonProperty("school_id")
    private String schoolId;

    /** 省级比赛所属省份代码。 */
    @JsonProperty("province_code")
    private String provinceCode;

    /** 可见范围：PUBLIC、SCHOOL、PROVINCE 或 UNLISTED。 */
    @JsonProperty("visibility")
    private String visibility;

    /** 报名组织方式：个人、团队等。 */
    @JsonProperty("entry_mode")
    private String entryMode;

    /** 是否允许跨校组队，为空时服务层使用默认值。 */
    @JsonProperty("cross_school_team_allowed")
    private Boolean crossSchoolTeamAllowed;

    /** 报名截止时间。 */
    @JsonProperty("register_deadline")
    private OffsetDateTime registerDeadline;

    /** 作品提交截止时间。 */
    @JsonProperty("work_deadline")
    private OffsetDateTime workDeadline;

    /** 评审开始时间。 */
    @JsonProperty("review_start")
    private OffsetDateTime reviewStart;

    /** 公示开始时间。 */
    @JsonProperty("publish_start")
    private OffsetDateTime publishStart;

    /** 公示结束时间。 */
    @JsonProperty("publish_end")
    private OffsetDateTime publishEnd;

    /** 最小队伍人数。 */
    @NotNull
    @Min(1)
    @Max(5)
    @JsonProperty("min_team_size")
    private Integer minTeamSize;

    /** 最大队伍人数。 */
    @NotNull
    @Min(1)
    @Max(5)
    @JsonProperty("max_team_size")
    private Integer maxTeamSize;

    /** 队伍人数模式，例如 FIXED、RANGE；与 min/max 是否同时填写由服务层校验。 */
    @NotBlank
    @JsonProperty("team_size_mode")
    private String teamSizeMode;

    /** 每位教师最多指导的队伍数。 */
    @Min(1)
    @Max(10)
    @JsonProperty("max_teams_per_teacher")
    private Integer maxTeamsPerTeacher;
}
