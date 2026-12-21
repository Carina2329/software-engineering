package com.campus.contest.module.ai.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.ai.entity.AiMessageDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * AI 对话消息的数据访问接口。
 *
 * <p>继承 MyBatis-Plus {@link BaseMapper} 获得单表 CRUD 与条件查询能力，
 * 实体带逻辑删除标记，删除与查询会自动附带 deleted 条件；当前没有自定义 SQL 方法。</p>
 */
@Mapper
public interface AiMessageMapper extends BaseMapper<AiMessageDO> {
}
