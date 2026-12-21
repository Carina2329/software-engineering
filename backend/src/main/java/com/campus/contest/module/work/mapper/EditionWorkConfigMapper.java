package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.EditionWorkConfigDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface EditionWorkConfigMapper extends BaseMapper<EditionWorkConfigDO> {

    @Select("""
            SELECT *
              FROM edition_work_config
             WHERE edition_id = #{editionId}
             LIMIT 1
            """)
    EditionWorkConfigDO selectByEditionId(@Param("editionId") Long editionId);

    @Select("""
            SELECT *
              FROM edition_work_config
             WHERE edition_id = #{editionId}
             LIMIT 1
             FOR UPDATE
            """)
    EditionWorkConfigDO selectByEditionIdForUpdate(@Param("editionId") Long editionId);
}
