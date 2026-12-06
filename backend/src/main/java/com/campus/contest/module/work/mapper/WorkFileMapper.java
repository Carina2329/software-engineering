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
             WHERE submission_id = #{submissionId}
             ORDER BY file_type, sort_no, id
            """)
    List<WorkFileDO> selectBySubmissionId(@Param("submissionId") Long submissionId);

    @Select("""
            SELECT *
              FROM work_file
             WHERE submission_id = #{submissionId}
               AND file_type = #{fileType}
             LIMIT 1
             FOR UPDATE
            """)
    WorkFileDO selectBySubmissionAndTypeForUpdate(
            @Param("submissionId") Long submissionId,
            @Param("fileType") int fileType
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
              JOIN work_submission ws ON ws.id = wf.submission_id AND ws.deleted = 0
             WHERE wf.file_id = #{fileId}
               AND ws.team_id <> #{teamId}
            """)
    long countOtherTeamReferences(
            @Param("fileId") Long fileId,
            @Param("teamId") Long teamId
    );
}
