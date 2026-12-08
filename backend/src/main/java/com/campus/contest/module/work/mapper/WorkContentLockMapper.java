package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.WorkContentLockDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface WorkContentLockMapper extends BaseMapper<WorkContentLockDO> {

    @Select("""
            SELECT *
              FROM work_content_lock
             WHERE registration_id = #{registrationId}
             LIMIT 1
             FOR UPDATE
            """)
    WorkContentLockDO selectByRegistrationForUpdate(@Param("registrationId") Long registrationId);
}
