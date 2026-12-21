package com.campus.contest.module.work.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 文件数据范围判定 Mapper（只读 SQL，RBAC 数据范围在文件域的持久化层）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：RBAC 数据范围控制 → work 模块的 Mapper 层，全部是 MyBatis 注解 SQL（无 XML）。</li>
 *   <li>调用方：{@code FileAccessGuardImpl}。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>引用统计：{@link #countDraftReferences}（草稿引用数）、{@link #countFormalReferences}（正式/撤回引用数）；</li>
 *         <li>届次归属：{@link #selectFormalEditionIds}（文件关联的正式届次列表，用于赛事管理范围判断）；</li>
 *         <li>数据范围判定：{@link #countTeamAccess}（TEAM）、{@link #countGuidedAccess}（GUIDED）、
 *             {@link #countAssignedAccess}（ASSIGNED）。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <p>FileAccessGuard 在“上传人本人 / 管理员”之外，还要回答三个数据范围问题：</p>
 * <ul>
 *   <li><b>TEAM</b>：当前用户是不是该文件所属作品版本的<b>有效在队</b>队员；</li>
 *   <li><b>GUIDED</b>：当前用户是不是该文件所属队伍的指导教师；</li>
 *   <li><b>ASSIGNED</b>：当前用户是不是该文件所属作品版本的指派评委。</li>
 * </ul>
 *
 * <p>关联链路固定为 file → work_file → work_submission_material → work_submission
 * → team / team_member / review_assignment，不新增表，只读既有业务表。
 * 所有业务表都带逻辑删除标志，一律过滤 deleted = 0。</p>
 *
 * <p>TEAM 判定必须同时满足三个条件，缺一都会造成越权：
 * 1. team_member.deleted = 0：成员关系记录未被逻辑删除；
 * 2. team_member.status = 1：成员处于在队状态（status 取值与 OpenAPI 一致，1 = IN 在队，0 = LEFT 离队）；
 * 3. team.deleted = 0：队伍本身未被逻辑删除（已解散/删除的队伍不能凭旧成员记录继续访问文件）。</p>
 *
 * <p>状态口径：work_submission.status 取值 0 = 草稿、1 = 正式提交、2 = 撤回；
 * review_assignment.status = 4 表示已取消指派，其余（1/2/3）为有效指派。
 * 所有方法返回 long 计数或列表，由 FileAccessGuardImpl 判断是否 &gt; 0 / 非空。</p>
 */
@Mapper
public interface FileAccessScopeMapper {

    /** 文件是否被正式提交或撤回后的作品版本引用。 */
    @Select("""
            SELECT COUNT(1)
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            WHERE wf.file_id = #{fileId}
              AND ws.status IN (1, 2)
            """)
    long countFormalReferences(@Param("fileId") Long fileId);

    /** 文件关联的所有正式/撤回版本所属届次，用于管理员赛事范围判断。 */
    @Select("""
            SELECT DISTINCT ws.edition_id
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            WHERE wf.file_id = #{fileId}
              AND ws.status IN (1, 2)
            ORDER BY ws.edition_id
            """)
    List<Long> selectFormalEditionIds(@Param("fileId") Long fileId);

    /**
     * 文件是否被当前仍在编辑的作品草稿引用。草稿只有上传队长可见。
     */
    @Select("""
            SELECT COUNT(1)
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            WHERE wf.file_id = #{fileId}
              AND ws.status = 0
            """)
    long countDraftReferences(@Param("fileId") Long fileId);

    /**
     * TEAM：文件所属作品版本对应的队伍里是否有当前用户的“有效在队”记录。
     *
     * <p>先 join team 判队伍未删除，再要求成员记录未删除且 status = 1，
     * 这样离队成员（status = 0）和已删除队伍的旧成员都会被过滤掉。</p>
     */
    @Select("""
            SELECT COUNT(1)
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            JOIN team t ON t.id = ws.team_id AND t.deleted = 0
            JOIN team_member tm ON tm.team_id = t.id AND tm.deleted = 0 AND tm.status = 1
            WHERE wf.file_id = #{fileId}
              AND tm.user_id = #{userId}
              AND ws.status IN (1, 2)
            """)
    long countTeamAccess(@Param("fileId") Long fileId, @Param("userId") Long userId);

    /** GUIDED：文件所属作品版本对应的队伍，其指导教师是否为当前用户（队伍须未删除） */
    @Select("""
            SELECT COUNT(1)
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            JOIN team t ON t.id = ws.team_id AND t.deleted = 0
            WHERE wf.file_id = #{fileId}
              AND t.teacher_id = #{userId}
              AND ws.status IN (1, 2)
              AND material.visibility_snapshot = 'BLIND_REVIEW'
            """)
    long countGuidedAccess(@Param("fileId") Long fileId, @Param("userId") Long userId);

    /** ASSIGNED：文件的所属作品版本上是否指派了当前用户为评委（指派记录须未删除） */
    @Select("""
            SELECT COUNT(1)
            FROM work_file wf
            JOIN work_submission_material material
              ON material.id = wf.submission_material_id
             AND material.deleted = 0
            JOIN work_submission ws
              ON ws.id = material.submission_id
             AND ws.deleted = 0
            JOIN review_assignment ra
              ON ra.submission_id = material.submission_id
             AND ra.deleted = 0
            WHERE wf.file_id = #{fileId}
              AND ra.reviewer_id = #{userId}
              AND ra.status <> 4
              AND ws.status = 1
              AND material.visibility_snapshot = 'BLIND_REVIEW'
            """)
    long countAssignedAccess(@Param("fileId") Long fileId, @Param("userId") Long userId);
}