package com.campus.contest.module.review.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.Collection;
import java.util.List;

/**
 * 评审成绩排名 Mapper（EP-120 / EP-121 只读查询，全部为注解 SQL）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块持久化层，调用方 ReviewRankingServiceImpl。</li>
 *   <li>方法结构：
 *       <ul>
 *         <li>{@link #selectCandidates} —— 查某届次全部候选评分行（每个作品 × 每位评委一行）；</li>
 *         <li>{@link #selectSchools} —— 按学校 ID 集合批量查学校名称。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <p><b>selectCandidates 的取数口径</b>（排名正确性的基础）：</p>
 * <ol>
 *   <li><b>只取最新有效作品版本</b>：ws.deleted = 0 且 ws.status = 1（正式提交），
 *       并用 NOT EXISTS 排除同一报名（registration_id）在同一届次下存在“更高版本号，或同版本号但 id 更大”的作品，
 *       保证一支队伍只贡献一条当前作品记录。</li>
 *   <li><b>队伍与报名必须仍有效</b>：team 未删除且 current_registration_id 等于作品报名 ID；
 *       team_registration 未删除、状态为 APPROVED（审核通过）、且属于同一届次。</li>
 *   <li><b>评审指派</b>：review_assignment 与作品、届次一致，未删除，status IN (1, 2, 3)（排除 4 已取消）。
 *       后续 Service 再要求每个作品有 2~3 条指派且全部为 3（已完成）。</li>
 *   <li><b>软删口径</b>：全部业务表显式写 deleted = 0；本行结果按 ws.id、ra.id 排序，保证分组顺序稳定。</li>
 * </ol>
 * <p><b>selectSchools</b>：按传入的 schoolIds 用 MyBatis 动态 foreach 生成 IN 条件，
 * 只查未删除（deleted = 0）的 organization 记录，返回 schoolId + orgName 投影。</p>
 */
@Mapper
public interface ReviewRankingMapper {

    /**
     * 查询某届次的排名候选行：每个“最新正式作品 × 有效评审指派”一行。
     *
     * @param editionId 届次 ID
     * @return 候选评分行列表（按作品 ID、指派 ID 升序）
     */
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

    /**
     * 按学校 ID 集合批量查询学校名称（organization.org_name）。
     *
     * @param schoolIds 学校 ID 集合（非空）
     * @return 学校 ID 与名称投影列表
     */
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