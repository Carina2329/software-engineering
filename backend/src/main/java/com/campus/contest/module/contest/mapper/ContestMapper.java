package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestDO;
import org.apache.ibatis.annotations.Mapper;

/** 竞赛系列表的 MyBatis-Plus Mapper，提供增删改查与乐观锁更新所需的基础能力。 */
@Mapper
public interface ContestMapper extends BaseMapper<ContestDO> {
}
