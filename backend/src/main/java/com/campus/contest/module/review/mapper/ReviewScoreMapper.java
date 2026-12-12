package com.campus.contest.module.review.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.review.entity.ReviewScoreDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

public interface ReviewScoreMapper extends BaseMapper<ReviewScoreDO> {
    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId}
             ORDER BY id
            """)
    List<ReviewScoreDO> selectAllByAssignmentId(@Param("assignmentId") Long assignmentId);

    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId} AND deleted = 0
             ORDER BY id
            """)
    List<ReviewScoreDO> selectActiveByAssignmentId(@Param("assignmentId") Long assignmentId);

    @Select("""
            SELECT * FROM review_score
             WHERE assignment_id = #{assignmentId}
             ORDER BY id
             FOR UPDATE
            """)
    List<ReviewScoreDO> selectAllByAssignmentIdForUpdate(@Param("assignmentId") Long assignmentId);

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
