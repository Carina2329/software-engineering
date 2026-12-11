package com.campus.contest.module.review.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.review.entity.ReviewRubricDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

public interface ReviewRubricMapper extends BaseMapper<ReviewRubricDO> {
    @Select("""
            SELECT * FROM review_rubric
             WHERE id = #{id} AND deleted = 0
             LIMIT 1 FOR UPDATE
            """)
    ReviewRubricDO selectByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT * FROM review_rubric
             WHERE edition_id = #{editionId} AND deleted = 0
             ORDER BY sort_no, id
            """)
    List<ReviewRubricDO> selectActiveByEdition(@Param("editionId") Long editionId);

    @Select("""
            SELECT * FROM review_rubric
             WHERE edition_id = #{editionId} AND deleted = 0
             ORDER BY sort_no, id FOR UPDATE
            """)
    List<ReviewRubricDO> selectActiveByEditionForUpdate(@Param("editionId") Long editionId);
}
