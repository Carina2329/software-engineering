package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.FileChunkDO;

/**
 * file_chunk 分片记录 Mapper。
 *
 * <p>分片业务由 Service 使用 MyBatis-Plus 参数化条件访问；分片唯一键
 * (upload_id, chunk_index) 是数据库层防止同一序号重复插入的最后防线。</p>
 */
public interface FileChunkMapper extends BaseMapper<FileChunkDO> {
}
