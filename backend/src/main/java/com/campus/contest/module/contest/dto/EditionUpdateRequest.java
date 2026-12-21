package com.campus.contest.module.contest.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/** 编辑届次的请求体；只提交需要修改的字段，version 用于乐观锁。 */
@Data
public class EditionUpdateRequest {

    /** 新名称；发布后该字段通常不允许修改，服务层会检查结构冻结规则。 */
    @Size(min = 1, max = 128)
    @JsonProperty("edition_name")
    private String editionName;

    /** 新报名截止时间；发布后通常只能延长，不能缩短。 */
    @JsonProperty("register_deadline")
    private OffsetDateTime registerDeadline;

    /** 新作品截止时间。 */
    @JsonProperty("work_deadline")
    private OffsetDateTime workDeadline;

    /** 新评审开始时间。 */
    @JsonProperty("review_start")
    private OffsetDateTime reviewStart;

    /** 新公示开始时间。 */
    @JsonProperty("publish_start")
    private OffsetDateTime publishStart;

    /** 新公示结束时间。 */
    @JsonProperty("publish_end")
    private OffsetDateTime publishEnd;

    /** 新最小队伍人数。 */
    @JsonProperty("min_team_size")
    private Integer minTeamSize;

    /** 新最大队伍人数。 */
    @JsonProperty("max_team_size")
    private Integer maxTeamSize;

    /** 客户端持有的旧版本号。 */
    @NotNull
    @JsonProperty("version")
    private Integer version;

    /** 新队伍人数模式。 */
    @JsonProperty("team_size_mode")
    private String teamSizeMode;

    /** 新教师指导上限。 */
    @JsonProperty("max_teams_per_teacher")
    private Integer maxTeamsPerTeacher;

    /** 新主办组织；修改时会重新校验管理员组织范围。 */
    @JsonProperty("owner_org_id")
    private String ownerOrgId;

    /** 新比赛级别。 */
    @JsonProperty("level")
    private String level;

    /** 新学校范围。 */
    @JsonProperty("school_id")
    private String schoolId;

    /** 新省份范围。 */
    @JsonProperty("province_code")
    private String provinceCode;

    /** 新可见范围。 */
    @JsonProperty("visibility")
    private String visibility;

    /** 新报名方式。 */
    @JsonProperty("entry_mode")
    private String entryMode;

    /** 新跨校组队开关。 */
    @JsonProperty("cross_school_team_allowed")
    private Boolean crossSchoolTeamAllowed;

    /** 学校名额列表；传 null 保持原名单，传空列表表示清空。 */
    @Valid
    @JsonProperty("school_quotas")
    private List<EditionSchoolQuotaRequest> schoolQuotas;
}
