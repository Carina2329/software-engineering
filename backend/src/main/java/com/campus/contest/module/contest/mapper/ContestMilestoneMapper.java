package com.campus.contest.module.contest.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.contest.entity.ContestMilestoneDO;
import org.apache.ibatis.annotations.Mapper;

/** 赛程节点表的 MyBatis-Plus Mapper；节点增删改查都由该接口完成。 */
@Mapper
public interface ContestMilestoneMapper extends BaseMapper<ContestMilestoneDO> {
}
