package com.campus.contest.module.review.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.review.entity.ReviewAssignmentDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface ReviewAssignmentMapper extends BaseMapper<ReviewAssignmentDO> {
    @Select("""
            SELECT * FROM review_assignment
             WHERE id = #{id} AND deleted = 0
             LIMIT 1 FOR UPDATE
            """)
    ReviewAssignmentDO selectByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT * FROM review_assignment
             WHERE submission_id = #{submissionId} AND deleted = 0
             ORDER BY id FOR UPDATE
            """)
    List<ReviewAssignmentDO> selectBySubmissionForUpdate(@Param("submissionId") Long submissionId);

    @Select("""
            SELECT COUNT(*) FROM review_assignment
             WHERE submission_id = #{submissionId}
               AND deleted = 0 AND status <> 4
            """)
    long countEffectiveBySubmission(@Param("submissionId") Long submissionId);

    @Select("""
            SELECT * FROM review_assignment
             WHERE deleted = 0 ORDER BY created_at DESC, id DESC
            """)
    List<ReviewAssignmentDO> selectAll();

    @Select("""
            SELECT * FROM review_assignment
             WHERE reviewer_id = #{reviewerId} AND deleted = 0
             ORDER BY created_at DESC, id DESC
            """)
    List<ReviewAssignmentDO> selectByReviewer(@Param("reviewerId") Long reviewerId);

    @Select("""
            SELECT * FROM review_assignment
             WHERE edition_id = #{editionId} AND deleted = 0
             ORDER BY submission_id, id
            """)
    List<ReviewAssignmentDO> selectByEdition(@Param("editionId") Long editionId);
}
