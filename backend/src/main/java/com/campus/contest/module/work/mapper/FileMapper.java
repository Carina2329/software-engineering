package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.FileDO;

/**
 * file 元数据表 Mapper。
 *
 * <p>文件上传和秒传逻辑通过 LambdaQueryWrapper 组合 sha256 + storage_type 精确查询，
 * 不在 Mapper 中暴露按文件名或任意排序拼接 SQL 的方法。</p>
 */
public interface FileMapper extends BaseMapper<FileDO> {
}
