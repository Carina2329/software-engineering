package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.WorkFileDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * 作品材料与 file 的关联查询 Mapper。
 *
 * <p>work_file 是作品动态材料快照与文件元数据之间的物理关系表。该接口除了普通的按材料读取，
 * 还提供带 {@code FOR UPDATE} 的锁定查询，供绑定/移除文件时避免并发操作丢失更新；
 * 删除文件前使用 countByFileId 判断是否仍被任何作品版本引用。</p>
 */
public interface WorkFileMapper extends BaseMapper<WorkFileDO> {

    /** 按材料 ID 读取关联文件，按排序号、主键稳定排序。 */
    @Select("""
            SELECT *
              FROM work_file
             WHERE submission_material_id = #{submissionMaterialId}
             ORDER BY sort_no, id
            """)
    List<WorkFileDO> selectBySubmissionMaterialId(
            @Param("submissionMaterialId") Long submissionMaterialId
    );

    /** 与上一个查询相同，但对结果行加写锁，用于在事务内修改材料文件集合。 */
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

    /** 锁定指定材料与文件的单条关联，供幂等移除或重复绑定判定使用。 */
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

    /** 统计 file_id 在所有作品材料中的引用数；大于 0 时文件不可删除。 */
    @Select("""
            SELECT COUNT(*)
              FROM work_file
             WHERE file_id = #{fileId}
            """)
    long countByFileId(@Param("fileId") Long fileId);

    /** 统计同一文件在“其他队伍”的未删除提交材料中的引用，供跨队伍复用安全边界判断。 */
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

    /** 统计一个作品版本已关联的文件数，用于材料数量上限校验。 */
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

    /** 汇总一个作品版本所有有效文件大小，用于大小上限校验或展示。 */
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
