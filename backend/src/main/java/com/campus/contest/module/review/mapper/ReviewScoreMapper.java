package com.campus.contest.module.review.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.review.entity.ReviewScoreDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

/**
 * 评审评分明细 Mapper（持久化事务 / 并发控制相关示例）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：作品评审 → review 模块持久化层，继承 MyBatis-Plus BaseMapper 获得基础 CRUD。</li>
 *   <li>方法分组：
 *       <ul>
 *         <li>含软删行的全量查询：{@link #selectAllByAssignmentId}、{@link #selectAllByAssignmentIdForUpdate}（加行锁）；</li>
 *         <li>只查有效行的查询：{@link #selectActiveByAssignmentId}；</li>
 *         <li>带乐观锁的更新：{@link #updateSnapshot}（恢复/覆盖评分快照）、{@link #softDelete}（逻辑删除）。</li>
 *       </ul>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>评分维度（rubric）调整后需要复用历史评分行：因此提供“故意不过滤 deleted = 0”的查询来取全部历史行，
 *       再用 updateSnapshot 把 deleted 置回 0、version + 1 完成原地恢复。</li>
 *   <li><b>并发控制</b>：恢复/覆盖前用 {@code FOR UPDATE} 锁定该 assignment 下的全部历史行（包括已软删行），
 *       避免并发的维度调整或教师提交同时修改同一批评分；updateSnapshot / softDelete 都带
 *       {@code WHERE id = ? AND version = ?} 乐观锁条件，返回影响行数由调用方判断是否冲突。</li>
 *   <li><b>软删口径</b>：review_score 表带 deleted 字段且实体标了 @TableLogic，
 *       因此通过 BaseMapper 的默认方法会自动拼 deleted = 0；本接口里的自定义 SQL 必须自己写清条件，
 *       两个“绕过逻辑删除”的方法已逐一注释原因。</li>
 * </ul>
 */
public interface ReviewScoreMapper extends BaseMapper<ReviewScoreDO> {
    /**
     * 故意包含已软删除的评分行：评分维度调整后按 assignment_id 恢复历史行，
     * 与 selectActiveByAssignmentId（只取 deleted = 0）区分使用。
     */
    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId}
             ORDER BY id
            """)
    List<ReviewScoreDO> selectAllByAssignmentId(@Param("assignmentId") Long assignmentId);

    /** 只查询未删除的有效评分行（deleted = 0），用于正常评分计算与展示。 */
    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId} AND deleted = 0
             ORDER BY id
            """)
    List<ReviewScoreDO> selectActiveByAssignmentId(@Param("assignmentId") Long assignmentId);

    /** 同上，故意不加 deleted = 0：恢复/覆盖评分前需要锁定该任务下的全部历史行。 */
    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId}
             ORDER BY id
             FOR UPDATE
            """)
    List<ReviewScoreDO> selectAllByAssignmentIdForUpdate(@Param("assignmentId") Long assignmentId);

    /**
     * 恢复或覆盖一条评分快照。
     *
     * <p>关键点：deleted 置回 0、deleted_at 置 NULL（原地恢复软删行），version = version + 1，
     * WHERE 带 id 与 version 做乐观锁；返回影响行数。</p>
     */
    @Update("""
            UPDATE review_score
               SET dimension_name = #{dimensionName},
                   weight = #{weight},
                   score = #{score},
                   comment = #{comment},
                   updated_at = #{updatedAt},
                   updated_by = #{updatedBy},
                   deleted = 0,
                   deleted_at = NULL,
                   version = version + 1
             WHERE id = #{id} AND version = #{version}
            """)
    int updateSnapshot(
            @Param("id") Long id,
            @Param("version") Integer version,
            @Param("dimensionName") String dimensionName,
            @Param("weight") BigDecimal weight,
            @Param("score") BigDecimal score,
            @Param("comment") String comment,
            @Param("updatedAt") LocalDateTime updatedAt,
            @Param("updatedBy") Long updatedBy
    );

    /**
     * 逻辑删除一条评分：deleted 置 1、记录 deleted_at，version = version + 1，
     * WHERE 带 id 与 version 做乐观锁；返回影响行数。
     */
    @Update("""
            UPDATE review_score
               SET deleted = 1,
                   deleted_at = #{deletedAt},
                   updated_at = #{deletedAt},
                   updated_by = #{updatedBy},
                   version = version + 1
             WHERE id = #{id} AND version = #{version}
            """)
    int softDelete(
            @Param("id") Long id,
            @Param("version") Integer version,
            @Param("deletedAt") LocalDateTime deletedAt,
            @Param("updatedBy") Long updatedBy
    );
}