package com.campus.contest.module.recommendation.mapper;

import com.campus.contest.module.recommendation.dto.RecommendationCandidateRow;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface RecommendationCandidateMapper {

    /**
     * 按偏好分类召回初步符合推荐条件的届次。
     *
     * 只做当前阶段能确定的初步判断：可见性、正在报名、学校范围、
     * 邀请或晋级资格、没有已存在的有效报名；最终报名资格仍由正式报名服务校验。
     *
     * <p>排序顺序固定为报名截止时间、届次 ID 升序，保证同一条 Redis 偏好在
     * 多次查询时得到稳定结果。{@code excludedContestId} 排除的是学生刚浏览过的
     * 整个竞赛系列，不是排除同系列其他届次后继续从同系列推荐。</p>
     *
     * <p>邀请/晋级资格只检查直接授予当前用户或当前学校学号的资格名单。队伍尚未
     * 创建时没有队伍上下文，因此这里不能调用需要完整队伍信息的
     * {@code RegistrationEligibilityService.checkCanRegister}。</p>
     */
    @Select("""
            <script>
            SELECT e.id AS edition_id,
                   c.id AS contest_id,
                   e.edition_name,
                   c.contest_name,
                   c.series_code,
                   e.level,
                   c.category,
                   e.register_deadline
            FROM contest_edition e
            JOIN contest c ON c.id = e.contest_id AND c.deleted = 0
            WHERE e.deleted = 0
              AND e.status = 1
              AND e.register_deadline IS NOT NULL
              AND e.register_deadline >= #{now}
              AND c.category = #{category}
              <if test="excludedContestId != null">
                AND c.id != #{excludedContestId}
              </if>
              AND (
                e.visibility = 'PUBLIC'
                <if test="viewerSchoolId != null">
                  OR (e.visibility = 'SCHOOL' AND e.school_id = #{viewerSchoolId})
                </if>
                <if test="viewerProvinceCode != null">
                  OR (e.visibility = 'PROVINCE' AND e.province_code = #{viewerProvinceCode})
                </if>
                <if test="eventIds != null and eventIds.size() > 0">
                  OR (e.visibility = 'UNLISTED' AND e.id IN
                    <foreach collection="eventIds" item="eventId" open="(" separator="," close=")">
                      #{eventId}
                    </foreach>)
                </if>
              )
              AND (e.level != 'SCHOOL'
                <if test="viewerSchoolId != null">
                  OR e.school_id = #{viewerSchoolId}
                </if>
              )
              AND (e.level != 'PROVINCE' OR e.province_code IS NULL
                <if test="viewerProvinceCode != null">
                  OR e.province_code = #{viewerProvinceCode}
                </if>
              )
              AND (
                UPPER(e.entry_mode) = 'OPEN'
                OR (
                  UPPER(e.entry_mode) IN ('INVITED', 'QUALIFIED')
                  AND EXISTS (
                    SELECT 1
                    FROM edition_entry_grant g
                    WHERE g.target_edition_id = e.id
                      AND g.deleted = 0
                      AND g.status = 'ACTIVE'
                      AND g.target_team_id IS NULL
                      AND (g.leader_user_id = #{userId}
                        <if test="studentNo != null">
                          OR (g.school_id = #{viewerSchoolId} AND g.student_no = #{studentNo})
                        </if>
                      )
                  )
                )
              )
              AND NOT EXISTS (
                SELECT 1
                FROM team_registration tr
                JOIN team_member tm ON tm.team_id = tr.team_id AND tm.deleted = 0
                WHERE tr.edition_id = e.id
                  AND tr.deleted = 0
                  AND tr.status IN ('PENDING_TEACHER', 'PENDING_ADMIN', 'APPROVED')
                  AND tm.user_id = #{userId}
              )
            ORDER BY e.register_deadline ASC, e.id ASC
            LIMIT #{limit}
            </script>
            """)
    List<RecommendationCandidateRow> selectCandidates(
            @Param("category") String category,
            @Param("excludedContestId") Long excludedContestId,
            @Param("now") LocalDateTime now,
            @Param("limit") int limit,
            @Param("viewerSchoolId") Long viewerSchoolId,
            @Param("viewerProvinceCode") String viewerProvinceCode,
            @Param("eventIds") List<Long> eventIds,
            @Param("userId") Long userId,
            @Param("studentNo") String studentNo
    );
}
