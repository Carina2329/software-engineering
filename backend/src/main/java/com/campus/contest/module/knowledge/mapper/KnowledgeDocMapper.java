package com.campus.contest.module.knowledge.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.knowledge.entity.KnowledgeDocDO;
import org.apache.ibatis.annotations.Mapper;

/**
 * 知识库文档表 {@code knowledge_doc} 的数据访问接口。
 *
 * <p>继承 MyBatis-Plus 通用 CRUD，当前没有自定义 SQL。</p>
 */
@Mapper
public interface KnowledgeDocMapper extends BaseMapper<KnowledgeDocDO> {
}
