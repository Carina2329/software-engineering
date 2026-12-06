package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.EditionWorkPolicyDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

public interface EditionWorkPolicyMapper extends BaseMapper<EditionWorkPolicyDO> {

    @Select("""
            SELECT *
              FROM edition_work_policy
             WHERE edition_id = #{editionId}
             LIMIT 1
            """)
    EditionWorkPolicyDO selectByEditionId(@Param("editionId") Long editionId);

    @Select("""
            SELECT *
              FROM edition_work_policy
             WHERE edition_id = #{editionId}
             LIMIT 1
             FOR UPDATE
            """)
    EditionWorkPolicyDO selectByEditionIdForUpdate(@Param("editionId") Long editionId);
}
