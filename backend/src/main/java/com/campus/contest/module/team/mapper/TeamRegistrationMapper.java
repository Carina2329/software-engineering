package com.campus.contest.module.team.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.team.entity.TeamRegistrationDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * 队伍报名 Mapper（持久化事务 / 行锁 / 软删口径相关示例）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：队伍报名 → team 模块持久化层，继承 BaseMapper。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>{@link #selectMaxRoundNo}：取队伍已用过的最大报名轮次号（故意不过滤软删）；</li>
 *         <li>{@link #countActiveTeacherLoad}：统计教师在某届次当前承担的活跃报名数；</li>
 *         <li>{@link #selectActiveByIdForUpdate}：按主键锁定一条未删除报名行。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li><b>软删与唯一约束</b>：team_registration 有唯一约束 uk_registration_team_round(team_id, round_no)，
 *       软删除的历史报名仍然占用历史轮次号，因此 selectMaxRoundNo 故意不过滤 deleted = 0，
 *       重新报名时新轮次必须在历史最大值上顺延，避免唯一约束冲突。</li>
 *   <li><b>行锁</b>：selectActiveByIdForUpdate 使用 {@code SELECT ... WHERE deleted = 0 FOR UPDATE}，
 *       在报名审核/取消等事务里先锁住报名行再修改状态与名额占用，防止并发重复操作。</li>
 *   <li><b>有效报名口径</b>：统计教师负荷时只计 PENDING_ADMIN / APPROVED 两类仍有效状态的报名，
 *       同时过滤 app.deleted = 0、reg.deleted = 0、team.deleted = 0，并排除当前正在编辑的报名本身。</li>
 * </ul>
 */
@Mapper
public interface TeamRegistrationMapper extends BaseMapper<TeamRegistrationDO> {

    /**
     * 取该队伍已用过的最大轮次号。
     * 故意不过滤 deleted = 0：软删除的历史报名仍占用轮次号，
     * 重新报名必须顺延，避免与 uk_registration_team_round 唯一约束冲突。
     */
    @Select("""
            SELECT COALESCE(MAX(round_no), 0)
              FROM team_registration
             WHERE team_id = #{teamId}
            """)
    int selectMaxRoundNo(@Param("teamId") Long teamId);

    /**
     * 统计某教师在某届次当前承担的活跃报名数。
     *
     * <p>链路：报名表 reg → 教师指导申请 app（ACCEPTED 已接受）→ 队伍 team；
     * 只统计未被删除且状态仍有效（PENDING_ADMIN / APPROVED）的报名，并排除指定报名 ID。</p>
     */
    @Select("""
            SELECT COUNT(DISTINCT reg.id)
              FROM team_registration reg
              JOIN team_teacher_application app ON app.registration_id = reg.id
              JOIN team t ON t.id = reg.team_id
             WHERE reg.edition_id = #{editionId}
               AND app.teacher_id = #{teacherId}
               AND app.status = 'ACCEPTED'
               AND app.deleted = 0
               AND reg.deleted = 0
               AND reg.status IN ('PENDING_ADMIN', 'APPROVED')
               AND reg.id <> #{excludeRegistrationId}
               AND t.deleted = 0
            """)
    long countActiveTeacherLoad(
            @Param("editionId") Long editionId,
            @Param("teacherId") Long teacherId,
            @Param("excludeRegistrationId") Long excludeRegistrationId
    );
    /** 按主键锁定一条未删除的报名行（SELECT ... FOR UPDATE），用于报名审核/取消等事务。 */
    @Select("SELECT * FROM team_registration WHERE id = #{id} AND deleted = 0 FOR UPDATE")
    TeamRegistrationDO selectActiveByIdForUpdate(@Param("id") Long id);
}