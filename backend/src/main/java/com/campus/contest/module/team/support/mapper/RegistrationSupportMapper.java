package com.campus.contest.module.team.support.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 报名支撑 Mapper：报名/名额/赛道占用相关的持久化查询与并发控制语句（持久化事务重点示例）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：队伍报名 → team.support 模块持久化层，全部为 MyBatis 注解 SQL（无 XML）。</li>
 *   <li>内部 record 投影：{@code TeamRow}、{@code EditionRow}、{@code MemberRow}、{@code GrantRow}、
 *       {@code QuotaRow}、{@code RegistrationRow}、{@code TrackRegistrationRow}、{@code TrackRow} ——
 *       只映射各 SQL 用到的列，避免整表实体携带无关字段。</li>
 *   <li>方法分组：
 *       <ol>
 *         <li>基础读取：{@link #selectTeam}、{@link #selectEdition}、{@link #selectActiveMembers}、
 *             {@link #selectActiveGrant}、{@link #selectQuota}、{@link #countLiveRegistration}、
 *             {@link #selectRegistration}；</li>
 *         <li>加锁读取（SELECT ... FOR UPDATE）：{@link #selectQuotaForUpdate}、
 *             {@link #selectRegistrationForUpdate}、{@link #selectTrackRegistrationForUpdate}、
 *             {@link #selectTrackForUpdate}；</li>
 *         <li>名额/赛道占用的原子增减：{@link #incrementQuota}、{@link #decrementQuota}、
 *             {@link #incrementTrackQuota}、{@link #decrementTrackQuota}；</li>
 *         <li>占用状态回写：{@link #updateQuotaSnapshot}、{@link #clearQuotaHeld}、
 *             {@link #updateTrackQuotaHeld}。</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>两层并发控制</b>：外层由 Service 用事务包住整个“校验 → 占名额 → 写报名”流程；
 *       内层先对名额行/赛道行/报名行做 {@code SELECT ... FOR UPDATE} 加行锁，
 *       再用带条件的原子 UPDATE（如 {@code used_teams < max_teams}）做最后一道防超卖。</li>
 *   <li><b>原子增减</b>：incrementQuota 的 WHERE 同时带 {@code used_teams < max_teams}（max_teams 为 NULL 表示不限），
 *       返回 0 就说明名额已满，不需要额外读再判断；decrementQuota 带 {@code used_teams > 0} 防止减成负数；
 *       两者都 version + 1。赛道占用 incrementTrackQuota 同理，额外要求 status = 1 且 max_teams 非空。</li>
 *   <li><b>故意绕过逻辑删除的两处</b>（配额行与赛道行在调用方已按 deleted = 0 查询并锁定）：
 *       incrementQuota / decrementQuota 按主键操作并注明“quotaId 来自当前事务中已校验且加锁的有效名额行”，
 *       因此不再重复拼 deleted 条件；其余 SQL 均显式写出 deleted = 0 或依赖 @TableLogic。</li>
 *   <li><b>名额快照</b>：updateQuotaSnapshot 把占用快照以 JSON 写入 team_registration.quota_snapshot，
 *       同时维护 quota_held / quota_school_id；报名取消时 clearQuotaHeld 仅在 quota_held = 1 时清 0，
 *       保证幂等（重复取消不会多次释放）。</li>
 *   <li><b>软删口径</b>：所有读取均过滤 deleted = 0；team_member 还要求 status = 1（在队）；
 *       team_registration 的“活跃报名”限定 PENDING_TEACHER / PENDING_ADMIN / APPROVED 三种状态。</li>
 * </ol>
 */
@Mapper
public interface RegistrationSupportMapper {

    /** 队伍最小投影：报名流程校验队伍归属、状态与当前报名 ID。 */
    record TeamRow(
            Long id,
            Long editionId,
            Long leaderId,
            Integer status,
            Long currentRegistrationId
    ) {
    }

    /** 届次最小投影：报名窗口、队伍人数上下限、跨校设置等报名规则字段。 */
    record EditionRow(
            Long id,
            Integer status,
            String visibility,
            Long schoolId,
            String provinceCode,
            String entryMode,
            LocalDateTime registerDeadline,
            Integer minTeamSize,
            Integer maxTeamSize,
            Integer crossSchoolTeamAllowed
    ) {
    }

    /** 在队成员投影：用于生成 members_snapshot 与校验人数。 */
    record MemberRow(
            Long id,
            Long userId,
            Long editionId,
            String memberName,
            Long schoolId,
            String studentNo,
            Integer isLeader,
            Integer status
    ) {
    }

    /** 报名资格减免/直通授权投影（edition_entry_grant）。 */
    record GrantRow(
            Long id,
            String grantType,
            Long targetTeamId
    ) {
    }

    /** 学校名额行投影：max_teams 为 NULL 表示不限，used_teams 为已占数。 */
    record QuotaRow(
            Long id,
            Integer maxTeams,
            Integer usedTeams
    ) {
    }

    /** 普通报名行投影（不含赛道名额列）。 */
    record RegistrationRow(
            Long id,
            Long teamId,
            Long editionId,
            String status,
            String membersSnapshot,
            Integer quotaHeld,
            Long quotaSchoolId
    ) {
    }

    /** 报名行赛道名额投影：track_id 与 track_quota_held。 */
    record TrackRegistrationRow(
            Long id,
            Long teamId,
            Long editionId,
            Long trackId,
            Integer trackQuotaHeld
    ) {
    }

    /** 赛道行投影：名额上限、已占数与启停状态。 */
    record TrackRow(
            Long id,
            Long editionId,
            String trackName,
            Integer maxTeams,
            Integer occupiedCount,
            Integer status
    ) {
    }

    /** 按主键查询未删除队伍（报名流程第一步：确认队伍存在且属于目标届次）。 */
    @Select("""
            SELECT id, edition_id, leader_id, status, current_registration_id
            FROM team
            WHERE id = #{teamId} AND deleted = 0
            """)
    TeamRow selectTeam(@Param("teamId") Long teamId);

    /** 按主键查询未删除届次（报名规则：状态、截止时间、队伍规模与跨校设置）。 */
    @Select("""
            SELECT id, status, visibility, school_id, province_code, entry_mode,
                   register_deadline, min_team_size, max_team_size,
                   cross_school_team_allowed
            FROM contest_edition
            WHERE id = #{editionId} AND deleted = 0
            """)
    EditionRow selectEdition(@Param("editionId") Long editionId);

    /** 查询队伍当前在队成员（status = 1 且未删除），队长排在最前（is_leader DESC, id ASC）。 */
    @Select("""
            SELECT id, user_id, edition_id, member_name, school_id, student_no,
                   is_leader, status
            FROM team_member
            WHERE team_id = #{teamId}
              AND status = 1
              AND deleted = 0
            ORDER BY is_leader DESC, id ASC
            """)
    List<MemberRow> selectActiveMembers(@Param("teamId") Long teamId);

    /**
     * 查询当前队伍/队长可用的报名资格授权（直通/减免），返回最匹配的一条。
     *
     * <p>匹配条件：授权针对该届次且 ACTIVE、未删除；按队长用户 ID 或（学校 + 学号）匹配；
     * target_team_id 为空表示通用授权，否则必须是本队伍；优先本队伍专属授权，再按 id 倒序取最新一条。</p>
     */
    @Select("""
            SELECT id, grant_type, target_team_id
            FROM edition_entry_grant
            WHERE target_edition_id = #{editionId}
              AND status = 'ACTIVE'
              AND deleted = 0
              AND (
                (#{leaderUserId} IS NOT NULL AND leader_user_id = #{leaderUserId})
                OR (school_id = #{schoolId} AND student_no = #{studentNo})
              )
              AND (target_team_id IS NULL OR target_team_id = #{teamId})
            ORDER BY CASE WHEN target_team_id = #{teamId} THEN 0 ELSE 1 END, id DESC
            LIMIT 1
            """)
    GrantRow selectActiveGrant(
            @Param("editionId") Long editionId,
            @Param("teamId") Long teamId,
            @Param("leaderUserId") Long leaderUserId,
            @Param("schoolId") Long schoolId,
            @Param("studentNo") String studentNo
    );

    /** 读取学校名额行（未加锁，仅用于展示/预检）；enabled 条件 deleted = 0。 */
    @Select("""
            SELECT id, max_teams, used_teams
            FROM edition_school_quota
            WHERE edition_id = #{editionId}
              AND school_id = #{schoolId}
              AND deleted = 0
            LIMIT 1
            """)
    QuotaRow selectQuota(
            @Param("editionId") Long editionId,
            @Param("schoolId") Long schoolId
    );

    /** 读取并锁定学校名额行（SELECT ... FOR UPDATE），用于报名事务中先锁后占。 */
    @Select("""
            SELECT id, max_teams, used_teams
            FROM edition_school_quota
            WHERE edition_id = #{editionId}
              AND school_id = #{schoolId}
              AND deleted = 0
            LIMIT 1
            FOR UPDATE
            """)
    QuotaRow selectQuotaForUpdate(
            @Param("editionId") Long editionId,
            @Param("schoolId") Long schoolId
    );

    /** 统计某队伍在某届次下仍“存续”的报名数：PENDING_TEACHER / PENDING_ADMIN / APPROVED 且未删除。 */
    @Select("""
            SELECT COUNT(1)
            FROM team_registration
            WHERE team_id = #{teamId}
              AND edition_id = #{editionId}
              AND deleted = 0
              AND status IN ('PENDING_TEACHER', 'PENDING_ADMIN', 'APPROVED')
            """)
    long countLiveRegistration(
            @Param("teamId") Long teamId,
            @Param("editionId") Long editionId
    );

    /** 读取未删除的报名行（不加锁，用于只读校验）。 */
    @Select("""
            SELECT id, team_id, edition_id, status, members_snapshot,
                   quota_held, quota_school_id
            FROM team_registration
            WHERE id = #{registrationId} AND deleted = 0
            """)
    RegistrationRow selectRegistration(@Param("registrationId") Long registrationId);

    /** 读取并锁定报名行（SELECT ... FOR UPDATE），用于审核/取消等写事务。 */
    @Select("""
            SELECT id, team_id, edition_id, status, members_snapshot,
                   quota_held, quota_school_id
            FROM team_registration
            WHERE id = #{registrationId} AND deleted = 0
            FOR UPDATE
            """)
    RegistrationRow selectRegistrationForUpdate(
            @Param("registrationId") Long registrationId
    );

    /** 读取并锁定报名行的赛道名额字段（track_id / track_quota_held）。 */
    @Select("""
            SELECT id, team_id, edition_id, track_id, track_quota_held
            FROM team_registration
            WHERE id = #{registrationId} AND deleted = 0
            FOR UPDATE
            """)
    TrackRegistrationRow selectTrackRegistrationForUpdate(
            @Param("registrationId") Long registrationId
    );

    /** 读取并锁定某届次的赛道行（校验赛道属于该届次且未删除）。 */
    @Select("""
            SELECT id, edition_id, track_name, max_teams, occupied_count, status
            FROM contest_track
            WHERE id = #{trackId}
              AND edition_id = #{editionId}
              AND deleted = 0
            FOR UPDATE
            """)
    TrackRow selectTrackForUpdate(
            @Param("trackId") Long trackId,
            @Param("editionId") Long editionId
    );

    /**
     * quotaId 来自当前事务中已校验且加锁的有效名额行（调用方先按 deleted = 0 查询），
     * 这里按主键原子增减占用数，不再重复拼接 deleted 条件。
     */
    @Update("""
            UPDATE edition_school_quota
            SET used_teams = used_teams + 1,
                version = version + 1
            WHERE id = #{quotaId}
              AND (max_teams IS NULL OR used_teams < max_teams)
            """)
    int incrementQuota(@Param("quotaId") Long quotaId);

    /** 同上：quotaId 已在调用方校验有效并加锁，释放占用时按主键递减。 */
    @Update("""
            UPDATE edition_school_quota
            SET used_teams = used_teams - 1,
                version = version + 1
            WHERE id = #{quotaId}
              AND used_teams > 0
            """)
    int decrementQuota(@Param("quotaId") Long quotaId);

    /** 把本次占用的名额快照（JSON）与占用标记写回报名行；version + 1。 */
    @Update("""
            UPDATE team_registration
            SET quota_snapshot = CAST(#{snapshotJson} AS JSON),
                quota_held = #{held},
                quota_school_id = #{schoolId},
                version = version + 1
            WHERE id = #{registrationId}
              AND deleted = 0
            """)
    int updateQuotaSnapshot(
            @Param("registrationId") Long registrationId,
            @Param("schoolId") Long schoolId,
            @Param("snapshotJson") String snapshotJson,
            @Param("held") int held
    );

    /** 释放报名占用的学校名额标记：仅当 quota_held = 1 时置 0（幂等，重复释放不会多次生效）。 */
    @Update("""
            UPDATE team_registration
            SET quota_held = 0,
                version = version + 1
            WHERE id = #{registrationId}
              AND deleted = 0
              AND quota_held = 1
            """)
    int clearQuotaHeld(@Param("registrationId") Long registrationId);

    /**
     * 原子占用一个赛道名额：仅当赛道未删除、启用（status = 1）、设了上限（max_teams NOT NULL）
     * 且 occupied_count &lt; max_teams 时才 +1；返回 0 表示赛道已满或不可用。
     */
    @Update("""
            UPDATE contest_track
            SET occupied_count = occupied_count + 1,
                version = version + 1
            WHERE id = #{trackId}
              AND deleted = 0
              AND status = 1
              AND max_teams IS NOT NULL
              AND occupied_count < max_teams
            """)
    int incrementTrackQuota(@Param("trackId") Long trackId);

    /** 原子释放一个赛道名额：未删除且 occupied_count &gt; 0 时 -1，防止减成负数。 */
    @Update("""
            UPDATE contest_track
            SET occupied_count = occupied_count - 1,
                version = version + 1
            WHERE id = #{trackId}
              AND deleted = 0
              AND occupied_count > 0
            """)
    int decrementTrackQuota(@Param("trackId") Long trackId);

    /** 回写报名行的赛道名额占用标记（track_quota_held）；version + 1。 */
    @Update("""
            UPDATE team_registration
            SET track_quota_held = #{held},
                version = version + 1
            WHERE id = #{registrationId}
              AND deleted = 0
            """)
    int updateTrackQuotaHeld(
            @Param("registrationId") Long registrationId,
            @Param("held") int held
    );
}