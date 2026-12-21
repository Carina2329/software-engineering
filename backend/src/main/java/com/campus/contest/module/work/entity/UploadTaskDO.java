package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 大文件分片上传任务实体，对应 upload_task 表。
 *
 * <p>一条任务记录承载断点续传的全部状态：文件指纹、总分片、已接收分片、任务状态、过期时间和
 * 乐观锁版本。status 固定为 1 UPLOADING、2 MERGING、3 COMPLETED、4 FAILED；版本号在每次
 * 分片写入、合并认领、心跳之外的状态变化和最终提交时递增。合并期间 updated_at 由心跳刷新但
 * version 不递增，从而区分“认领版本”和“活动租约”。</p>
 *
 * <p>所有分片写入和合并认领都必须通过行锁或带 status/version/deleted 的条件更新，
 * 防止分片覆盖与 MERGING 合并并发。</p>
 */
@Data
@TableName("upload_task")
public class UploadTaskDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 合并完成后对应的 file 主键；UPLOADING/MERGING 阶段为空。 */
    private Long fileId;
    /** 经 StorageFileNames 校验后的展示文件名。 */
    private String fileName;
    /** 文件总字节数，合并与大小校验使用。 */
    private Long totalSize;
    /** 初始化确定、整个任务不可变更的分片大小。 */
    private Integer chunkSize;
    /** ceil(totalSize / chunkSize)，初始化后固定。 */
    private Integer totalChunks;
    /** 当前状态为有效的分片数量，写入分片时在同一事务内重算。 */
    private Integer uploadedChunks;
    /** 客户端提供的整文件 SHA-256，合并完成后服务端必须重新计算并与之比较。 */
    private String expectedSha256;

    /** 任务状态：1 UPLOADING、2 MERGING、3 COMPLETED、4 FAILED。 */
    private Integer status;

    /** 任务过期时间；过期后不允许上传新分片或触发合并。 */
    private LocalDateTime expireAt;
    /** 任务所有者；除上传人本人外，仅管理员/ALL 范围可执行维护性操作。 */
    private Long uploaderId;
    /** 审计时间字段，业务时间统一使用 Asia/Shanghai。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除标记；取消任务时置 1，之后查询任务按不存在处理。 */
    private Integer deleted;
    private LocalDateTime deletedAt;
    /** 乐观锁/认领版本；最终事务必须匹配合并认领时读取的版本。 */
    private Integer version;
}
