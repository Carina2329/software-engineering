package com.campus.contest.module.team.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 学生工作台队伍查询 Mapper。
 *
 * <p>用注解 SQL 关联 team、contest_edition、contest 和当前报名，按队长 ID 返回队伍及
 * 届次/赛道摘要，并将进行中的状态排在历史状态之前。</p>
 */
@Mapper
public interface StudentTeamMapper {

    record StudentTeamRow(
            Long teamId,
            String teamName,
            String teamCode,
            Integer teamStatus,
            Integer memberCount,
            Long editionId,
            String editionName,
            Integer year,
            Integer editionStatus,
            Long contestId,
            String contestName,
            String trackName
    ) {
    }

    @Select("""
            SELECT t.id AS team_id,
                   t.team_name,
                   t.team_code,
                   t.status AS team_status,
                   COALESCE(t.member_count, 0) AS member_count,
                   ce.id AS edition_id,
                   ce.edition_name,
                   ce.year,
                   ce.status AS edition_status,
                   c.id AS contest_id,
                   c.contest_name,
                   tr.track_name_snapshot AS track_name
              FROM team t
              JOIN contest_edition ce
                ON ce.id = t.edition_id
               AND ce.deleted = 0
              JOIN contest c
                ON c.id = ce.contest_id
               AND c.deleted = 0
              LEFT JOIN team_registration tr
                ON tr.id = t.current_registration_id
               AND tr.deleted = 0
             WHERE t.leader_id = #{studentId}
               AND t.deleted = 0
             ORDER BY CASE WHEN t.status IN (0, 1, 2, 3) THEN 0 ELSE 1 END,
                      COALESCE(t.updated_at, t.created_at) DESC,
                      t.id DESC
            """)
    List<StudentTeamRow> selectByLeaderId(@Param("studentId") Long studentId);
}
