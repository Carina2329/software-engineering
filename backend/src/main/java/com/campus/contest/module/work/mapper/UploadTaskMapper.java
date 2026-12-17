package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.UploadTaskDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface UploadTaskMapper extends BaseMapper<UploadTaskDO> {

    @Select("""
            SELECT *
            FROM upload_task
            WHERE id = #{id} AND deleted = 0
            FOR UPDATE
            """)
    UploadTaskDO selectByIdForUpdate(@Param("id") Long id);
}
