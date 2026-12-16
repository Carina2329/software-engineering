package com.campus.contest.module.review.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

@Mapper
public interface ReviewRankingMapper {

    @Select("""
            SELECT ws.id AS submission_id,
                   ws.registration_id,
                   t.team_name,
                   tr.members_snapshot,
                   ws.submit_time,
                   ra.id AS assignment_id,
                   ra.status AS assignment_status,
                   ra.total_score
              FROM work_submission ws
              JOIN team t
                ON t.id = ws.team_id
               AND t.deleted = 0
               AND t.current_registration_id = ws.registration_id
              JOIN team_registration tr
                ON tr.id = ws.registration_id
               AND tr.team_id = t.id
               AND tr.deleted = 0
               AND tr.status = 'APPROVED'
               AND tr.edition_id = ws.edition_id
              JOIN review_assignment ra
                ON ra.submission_id = ws.id
               AND ra.edition_id = ws.edition_id
               AND ra.deleted = 0
               AND ra.status IN (1, 2, 3)
             WHERE ws.deleted = 0
               AND ws.status = 1
               AND ws.edition_id = #{editionId}
               AND NOT EXISTS (
                   SELECT 1
                     FROM work_submission newer
                    WHERE newer.registration_id = ws.registration_id
                      AND newer.edition_id = ws.edition_id
                      AND newer.deleted = 0
                      AND newer.status = 1
                      AND (
                          newer.version_no > ws.version_no
                          OR (newer.version_no = ws.version_no AND newer.id > ws.id)
                      )
               )
             ORDER BY ws.id, ra.id
            """)
    List<ReviewRankingRow> selectCandidates(@Param("editionId") Long editionId);

    @Select("""
            <script>
            SELECT id AS school_id,
                   org_name
              FROM organization
             WHERE deleted = 0
               AND id IN
               <foreach collection="schoolIds" item="schoolId"
                        open="(" separator="," close=")">
                   #{schoolId}
               </foreach>
            </script>
            """)
    List<ReviewRankingSchoolRow> selectSchools(
            @Param("schoolIds") Collection<Long> schoolIds);
}
