package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface ContestEditionMapper extends BaseMapper<ContestEditionDO> {
    @Select("""
            SELECT c.contest_name
              FROM contest c
              JOIN contest_edition e ON e.contest_id = c.id
             WHERE e.id = #{editionId} AND c.deleted = 0
             LIMIT 1
            """)
    String selectContestNameByEditionId(@Param("editionId") Long editionId);
}
