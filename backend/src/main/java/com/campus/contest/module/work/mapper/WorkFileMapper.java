package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.WorkFileDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

public interface WorkFileMapper extends BaseMapper<WorkFileDO> {

    @Select("""
            SELECT *
              FROM work_file
             WHERE submission_material_id = #{submissionMaterialId}
             ORDER BY sort_no, id
            """)
    List<WorkFileDO> selectBySubmissionMaterialId(
            @Param("submissionMaterialId") Long submissionMaterialId
    );

    @Select("""
            SELECT *
              FROM work_file
             WHERE submission_material_id = #{submissionMaterialId}
             ORDER BY sort_no, id
             FOR UPDATE
            """)
    List<WorkFileDO> selectBySubmissionMaterialIdForUpdate(
            @Param("submissionMaterialId") Long submissionMaterialId
    );

    @Select("""
            SELECT *
              FROM work_file
             WHERE submission_material_id = #{submissionMaterialId}
               AND file_id = #{fileId}
             LIMIT 1
             FOR UPDATE
            """)
    WorkFileDO selectByMaterialAndFileForUpdate(
            @Param("submissionMaterialId") Long submissionMaterialId,
            @Param("fileId") Long fileId
    );

    @Select("""
            SELECT COUNT(*)
              FROM work_file
             WHERE file_id = #{fileId}
            """)
    long countByFileId(@Param("fileId") Long fileId);

    @Select("""
            SELECT COUNT(*)
              FROM work_file wf
              JOIN work_submission_material material
                ON material.id = wf.submission_material_id
               AND material.deleted = 0
              JOIN work_submission submission
                ON submission.id = material.submission_id
               AND submission.deleted = 0
             WHERE wf.file_id = #{fileId}
               AND submission.team_id <> #{teamId}
            """)
    long countOtherTeamReferences(
            @Param("fileId") Long fileId,
            @Param("teamId") Long teamId
    );

    @Select("""
            SELECT COUNT(*)
              FROM work_file wf
              JOIN work_submission_material material
                ON material.id = wf.submission_material_id
               AND material.deleted = 0
              JOIN work_submission submission
                ON submission.id = material.submission_id
               AND submission.deleted = 0
             WHERE submission.id = #{submissionId}
            """)
    long countBySubmission(@Param("submissionId") Long submissionId);

    @Select("""
            SELECT COALESCE(SUM(file.file_size), 0)
              FROM work_file wf
              JOIN file ON file.id = wf.file_id AND file.deleted = 0
              JOIN work_submission_material material
                ON material.id = wf.submission_material_id
               AND material.deleted = 0
             WHERE material.submission_id = #{submissionId}
            """)
    long sumFileSizeBySubmission(@Param("submissionId") Long submissionId);
}
