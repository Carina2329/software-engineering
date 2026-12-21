package com.campus.contest.module.review.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

@Mapper
public interface AvailableReviewerMapper {
    @Select("""
            SELECT DISTINCT u.id AS reviewer_id,
                   COALESCE(u.real_name, u.username) AS reviewer_name
              FROM sys_user u
              JOIN sys_user_role ur
                ON ur.user_id = u.id
               AND ur.deleted = 0 AND ur.status = 1
               AND (ur.valid_from IS NULL OR ur.valid_from <= NOW())
               AND (ur.valid_to IS NULL OR ur.valid_to > NOW())
              JOIN sys_role r
                ON r.id = ur.role_id AND r.deleted = 0
               AND r.role_code = 'REVIEWER'
              JOIN work_submission ws
                ON ws.id = #{submissionId} AND ws.deleted = 0
              JOIN team t
                ON t.id = ws.team_id AND t.deleted = 0
             WHERE u.deleted = 0 AND u.status = 1
               AND u.id <> t.leader_id
               AND (t.teacher_id IS NULL OR u.id <> t.teacher_id)
               AND NOT EXISTS (
                 SELECT 1 FROM review_assignment ra
                  WHERE ra.submission_id = ws.id AND ra.reviewer_id = u.id
               )
               AND NOT EXISTS (
                 SELECT 1 FROM team_member tm
                  WHERE tm.team_id = t.id AND tm.deleted = 0
                    AND (
                      (tm.user_id IS NOT NULL AND tm.user_id = u.id)
                      OR (
                        u.school_id IS NOT NULL AND u.student_no IS NOT NULL
                        AND tm.school_id = u.school_id
                        AND tm.student_no = u.student_no
                      )
                    )
               )
               AND (#{q} IS NULL OR u.username LIKE CONCAT('%', #{q}, '%')
                    OR u.real_name LIKE CONCAT('%', #{q}, '%'))
             ORDER BY reviewer_name, u.id
             LIMIT #{limit}
            """)
    List<AvailableReviewerRow> selectAvailable(
            @Param("submissionId") Long submissionId,
            @Param("q") String q,
            @Param("limit") int limit
    );
}
