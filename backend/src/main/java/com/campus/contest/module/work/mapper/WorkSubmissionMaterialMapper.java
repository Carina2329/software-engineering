package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.WorkSubmissionMaterialDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface WorkSubmissionMaterialMapper extends BaseMapper<WorkSubmissionMaterialDO> {

    @Select("""
            SELECT *
              FROM work_submission_material
             WHERE submission_id = #{submissionId}
               AND deleted = 0
             ORDER BY sort_no_snapshot, id
            """)
    List<WorkSubmissionMaterialDO> selectBySubmissionId(
            @Param("submissionId") Long submissionId
    );

    @Select("""
            SELECT *
              FROM work_submission_material
             WHERE submission_id = #{submissionId}
               AND deleted = 0
             ORDER BY sort_no_snapshot, id
             FOR UPDATE
            """)
    List<WorkSubmissionMaterialDO> selectBySubmissionIdForUpdate(
            @Param("submissionId") Long submissionId
    );

    @Select("""
            SELECT *
              FROM work_submission_material
             WHERE id = #{id}
               AND submission_id = #{submissionId}
               AND deleted = 0
             LIMIT 1
             FOR UPDATE
            """)
    WorkSubmissionMaterialDO selectBySubmissionAndIdForUpdate(
            @Param("submissionId") Long submissionId,
            @Param("id") Long id
    );
}
