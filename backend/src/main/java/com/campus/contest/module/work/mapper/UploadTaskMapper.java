package com.campus.contest.module.work.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.campus.contest.module.work.entity.UploadTaskDO;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/**
 * upload_task 表 Mapper。
 *
 * <p>除通用 CRUD 外，额外提供带 {@code FOR UPDATE} 的查询：EP-047 分片写入、合并认领、
 * 超时恢复和最终提交都需要先锁住任务行，保证这些状态转换与物理对象路径更新严格串行。</p>
 */
public interface UploadTaskMapper extends BaseMapper<UploadTaskDO> {

    /**
     * 在当前事务中锁定未删除的上传任务。
     *
     * <p>{@code FOR UPDATE} 会让同一 upload_task 的并发请求排队；调用方必须在锁内重新校验
     * 归属、status、过期时间和 version，不能只依赖锁前的快照。</p>
     */
    @Select("""
            SELECT *
            FROM upload_task
            WHERE id = #{id} AND deleted = 0
            FOR UPDATE
            """)
    UploadTaskDO selectByIdForUpdate(@Param("id") Long id);
}
