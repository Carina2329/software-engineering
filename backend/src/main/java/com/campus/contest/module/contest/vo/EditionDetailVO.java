package com.campus.contest.module.contest.vo;

import com.campus.contest.module.contest.entity.ContestEditionDO;
import com.campus.contest.module.contest.enums.EditionStatus;
import com.campus.contest.module.contest.enums.TeamSizeMode;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;

/** 届次详情响应，包含范围、赛程、组队规则、动态开关和学校名额。 */
public record EditionDetailVO(
        String id,
        @JsonProperty("contest_id") String contestId,
        @JsonProperty("edition_name") String editionName,
        int year,
        String status,
        @JsonProperty("register_deadline") OffsetDateTime registerDeadline,
        @JsonProperty("work_deadline") OffsetDateTime workDeadline,
        @JsonProperty("min_team_size") int minTeamSize,
        @JsonProperty("max_team_size") int maxTeamSize,
        int version,
        @JsonProperty("team_size_mode") String teamSizeMode,
        @JsonProperty("max_teams_per_teacher") int maxTeamsPerTeacher,
        @JsonProperty("review_start") OffsetDateTime reviewStart,
        @JsonProperty("publish_start") OffsetDateTime publishStart,
        @JsonProperty("publish_end") OffsetDateTime publishEnd,
        @JsonProperty("registration_open") boolean registrationOpen,
        @JsonProperty("submission_open") boolean submissionOpen,
        @JsonProperty("read_only") boolean readOnly,
        @JsonProperty("owner_org_id") String ownerOrgId,
        @JsonProperty("owner_org_name") String ownerOrgName,
        String level,
        @JsonProperty("school_id") String schoolId,
        @JsonProperty("province_code") String provinceCode,
        String visibility,
        @JsonProperty("entry_mode") String entryMode,
        @JsonProperty("cross_school_team_allowed") boolean crossSchoolTeamAllowed,
        @JsonProperty("school_quotas") List<EditionSchoolQuotaVO> schoolQuotas
) {
    /** 数据库保存的是中国标准时间 LocalDateTime，返回 JSON 时明确加上 +08:00，避免客户端误解时区。 */
    private static final ZoneOffset SHANGHAI_OFFSET = ZoneOffset.ofHours(8);

    /** 汇总实体字段和实时计算出的报名/提交/只读状态，形成一次详情响应。 */
    public static EditionDetailVO from(
            ContestEditionDO edition,
            boolean registrationOpen,
            boolean submissionOpen,
            boolean readOnly,
            String ownerOrgName,
            List<EditionSchoolQuotaVO> schoolQuotas
    ) {
        return new EditionDetailVO(
                String.valueOf(edition.getId()),
                String.valueOf(edition.getContestId()),
                edition.getEditionName(),
                edition.getYear(),
                EditionStatus.fromDatabaseValue(edition.getStatus()).name(),
                offset(edition.getRegisterDeadline()),
                offset(edition.getWorkDeadline()),
                edition.getMinTeamSize(),
                edition.getMaxTeamSize(),
                edition.getVersion(),
                TeamSizeMode.valueOf(edition.getTeamSizeMode()).name(),
                edition.getMaxTeamsPerTeacher(),
                offset(edition.getReviewStart()),
                offset(edition.getPublishStart()),
                offset(edition.getPublishEnd()),
                registrationOpen,
                submissionOpen,
                readOnly,
                edition.getOwnerOrgId() == null ? null : String.valueOf(edition.getOwnerOrgId()),
                ownerOrgName,
                edition.getLevel(),
                edition.getSchoolId() == null ? null : String.valueOf(edition.getSchoolId()),
                edition.getProvinceCode(),
                edition.getVisibility(),
                edition.getEntryMode(),
                Integer.valueOf(1).equals(edition.getCrossSchoolTeamAllowed()),
                schoolQuotas
        );
    }

    /** 把数据库无时区时间解释为 Asia/Shanghai 时间；空值仍保持空值。 */
    private static OffsetDateTime offset(LocalDateTime value) {
        return value == null ? null : value.atOffset(SHANGHAI_OFFSET);
    }
}
