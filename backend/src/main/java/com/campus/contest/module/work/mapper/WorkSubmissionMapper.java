package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.WorkSubmissionDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

public interface WorkSubmissionMapper extends BaseMapper<WorkSubmissionDO> {

    @Select("""
            SELECT *
              FROM work_submission
             WHERE id = #{id} AND deleted = 0
             FOR UPDATE
            """)
    WorkSubmissionDO selectByIdForUpdate(@Param("id") Long id);

    @Select("""
            SELECT *
              FROM work_submission
             WHERE registration_id = #{registrationId}
               AND deleted = 0
               AND status = #{status}
             ORDER BY version_no DESC
             LIMIT 1
             FOR UPDATE
            """)
    WorkSubmissionDO selectByRegistrationAndStatusForUpdate(
            @Param("registrationId") Long registrationId,
            @Param("status") int status
    );

    @Select("""
            SELECT COALESCE(MAX(version_no), 0)
              FROM work_submission
             WHERE registration_id = #{registrationId}
            """)
    int selectMaxVersionNo(@Param("registrationId") Long registrationId);

    @Select("""
            SELECT COUNT(*)
              FROM work_submission
             WHERE edition_id = #{editionId}
               AND deleted = 0
            """)
    long countByEdition(@Param("editionId") Long editionId);

    @Select("""
            SELECT *
              FROM work_submission
             WHERE edition_id = #{editionId}
               AND deleted = 0
             ORDER BY created_at DESC, id DESC
            """)
    List<WorkSubmissionDO> selectByEdition(@Param("editionId") Long editionId);

    @Update("""
            UPDATE work_submission
               SET version = version + 1,
                   updated_at = #{updatedAt},
                   updated_by = #{operatorId}
             WHERE id = #{id}
               AND version = #{expectedVersion}
               AND deleted = 0
            """)
    int touch(
            @Param("id") Long id,
            @Param("expectedVersion") Integer expectedVersion,
            @Param("operatorId") Long operatorId,
            @Param("updatedAt") java.time.LocalDateTime updatedAt
    );
}
