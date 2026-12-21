package com.campus.contest.module.team.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 教师工作台届次查询 Mapper。
 *
 * <p>用子查询聚合每位教师在各届次的待确认报名数和已指导队伍数，只返回存在待审批或
 * 指导记录的届次，供教师工作台按待办优先级展示。</p>
 */
@Mapper
public interface TeacherWorkEditionMapper {

    record TeacherWorkEditionRow(
            Long contestId,
            String contestName,
            Long editionId,
            String editionName,
            Integer year,
            Integer editionStatus,
            Integer pendingApprovalCount,
            Integer guidedTeamCount
    ) {
    }

    @Select("""
            SELECT ce.contest_id,
                   c.contest_name,
                   ce.id AS edition_id,
                   ce.edition_name,
                   ce.year,
                   ce.status AS edition_status,
                   COALESCE(pa.pending_approval_count, 0) AS pending_approval_count,
                   COALESCE(gt.guided_team_count, 0) AS guided_team_count
              FROM contest_edition ce
              JOIN contest c
                ON c.id = ce.contest_id
               AND c.deleted = 0
              LEFT JOIN (
                    SELECT reg.edition_id,
                           COUNT(DISTINCT t.id) AS pending_approval_count
                      FROM team_teacher_application app
                      JOIN team_registration reg
                        ON reg.id = app.registration_id
                       AND reg.deleted = 0
                       AND reg.status = 'PENDING_TEACHER'
                      JOIN team t
                        ON t.id = reg.team_id
                       AND t.current_registration_id = reg.id
                       AND t.deleted = 0
                       AND t.status = 1
                     WHERE app.teacher_id = #{teacherId}
                       AND app.status = 'PENDING'
                       AND app.deleted = 0
                     GROUP BY reg.edition_id
              ) pa ON pa.edition_id = ce.id
              LEFT JOIN (
                    SELECT t.edition_id,
                           COUNT(DISTINCT t.id) AS guided_team_count
                      FROM team t
                     WHERE t.teacher_id = #{teacherId}
                       AND t.deleted = 0
                       AND t.status IN (2, 3)
                     GROUP BY t.edition_id
              ) gt ON gt.edition_id = ce.id
             WHERE ce.deleted = 0
               AND (
                     COALESCE(pa.pending_approval_count, 0) > 0
                     OR COALESCE(gt.guided_team_count, 0) > 0
               )
             ORDER BY (COALESCE(pa.pending_approval_count, 0) > 0) DESC,
                      COALESCE(pa.pending_approval_count, 0) DESC,
                      ce.year DESC,
                      ce.updated_at DESC,
                      ce.id DESC
            """)
    List<TeacherWorkEditionRow> selectByTeacherId(@Param("teacherId") Long teacherId);
}
