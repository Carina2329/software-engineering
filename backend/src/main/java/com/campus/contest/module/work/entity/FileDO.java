package com.campus.contest.module.work.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 文件元数据实体，对应 file 表。
 *
 * <p>数据库只保存文件描述和存储定位，不保存文件二进制内容。SHA-256 与 storage_type
 * 构成内容唯一性判断的基础：相同内容只保留一条元数据和一个物理对象，从而支持秒传；
 * storage_path 永远由服务端生成，不能信任客户端文件名拼接。</p>
 *
 * <p>该实体没有使用 MyBatis-Plus @TableLogic，deleted 字段由 FileServiceImpl /
 * UploadServiceImpl 显式维护，以便在删除、恢复和冲突解析时使用条件更新。</p>
 */
@Data
@TableName("file")
public class FileDO {

    @TableId(type = IdType.AUTO)
    private Long id;

    /** 经过安全校验的原始文件名，只用于展示、下载名和 MIME 推导。 */
    private String originalName;

    /** 服务端按安全扩展名推导的 MIME；不直接信任浏览器上传的 Content-Type。 */
    private String mimeType;

    /** 文件大小（字节），最大值由上传契约限制为 5 GiB。 */
    private Long fileSize;

    /** 存储方式：1 本地磁盘，2 SeaweedFS/S3 兼容对象存储。 */
    private Integer storageType;

    /** 服务端生成且与原始文件名解耦的相对存储路径。 */
    private String storagePath;

    /** 整文件 SHA-256 摘要，用于秒传、去重和合并后完整性确认。 */
    private String sha256;

    /** 首次或最近一次恢复该文件的上传人 ID，是文件归属与越权判断的核心字段。 */
    private Long uploaderId;

    /** 创建、更新时间均按上海业务时区写入。 */
    private LocalDateTime createdAt;
    private Long createdBy;
    private LocalDateTime updatedAt;
    private Long updatedBy;
    /** 逻辑删除标记；1 表示不可再访问，但保留元数据用于本人重新上传时恢复。 */
    private Integer deleted;
    private LocalDateTime deletedAt;
    /** 乐观锁版本，恢复、删除和并发冲突处理时必须校验。 */
    private Integer version;
}
