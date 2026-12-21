package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestEditionDO;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 届次表 Mapper；继承 MyBatis-Plus BaseMapper，并补充一个按届次反查竞赛名称的只读查询。 */
@Mapper
public interface ContestEditionMapper extends BaseMapper<ContestEditionDO> {
    /** 通过 edition_id 找到其所属竞赛系列名称，用于组装响应或审计摘要。 */
    @Select("""
            SELECT c.contest_name
              FROM contest c
              JOIN contest_edition e ON e.contest_id = c.id
             WHERE e.id = #{editionId} AND c.deleted = 0
             LIMIT 1
            """)
    String selectContestNameByEditionId(@Param("editionId") Long editionId);
}
