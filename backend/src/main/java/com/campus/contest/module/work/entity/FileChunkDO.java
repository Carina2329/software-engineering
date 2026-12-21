package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件分片实体，对应 file_chunk 表。
 *
 * <p>每个 (upload_id, chunk_index) 只有一条有效记录。每次重新上传同一分片都先写入一个唯一新路径，
 * 在 upload_task 行锁内把本记录更新为新路径后再提交；事务失败时删除新路径，旧记录和旧对象仍然有效。
 * 因此断点续传以数据库记录为准，不能只根据存储中存在哪些文件猜测进度。</p>
 */
@Data
@TableName("file_chunk")
public class FileChunkDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 所属 upload_task.id。 */
    private Long uploadId;
    /** 分片序号，从 0 到 totalChunks-1；与 uploadId 联合唯一。 */
    private Integer chunkIndex;
    /** 本次有效分片的实际字节数。 */
    private Integer chunkSize;
    /** 服务端生成的唯一分片对象路径，通常包含 UUID，不能复用旧路径覆盖。 */
    private String chunkPath;
    /** 客户端声明并由服务端重算校验的 SHA-256；合并前还会再次读取对象复核。 */
    private String sha256;
    /** 分片有效状态；当前仅 status=1 参与进度和合并。 */
    private Integer status;
    /** 审计时间与创建人信息。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除标记；当前上传流程通常物理删除取消任务的分片行。 */
    private Integer deleted;
    private LocalDateTime deletedAt;
    /** 分片更新版本，每次覆盖同一分片时递增。 */
    private Integer version;
}
