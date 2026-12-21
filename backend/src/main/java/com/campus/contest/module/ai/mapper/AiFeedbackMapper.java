package com.campus.contest.module.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.ai.entity.AiFeedbackDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 回答反馈的数据访问接口。
 *
 * <p>继承 MyBatis-Plus {@link BaseMapper} 获得单表 CRUD 与条件查询能力，
 * 当前没有自定义 SQL 方法。</p>
 */
@Mapper
public interface AiFeedbackMapper extends BaseMapper<AiFeedbackDO> {
}
