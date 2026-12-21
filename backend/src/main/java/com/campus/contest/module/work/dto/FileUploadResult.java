package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

/**
 * 批量上传中单个文件的独立结果。
 *
 * <p>批次接口不会因为一个文件失败而回滚其他文件，因此每个元素同时携带成功标志、
 * 文件元数据和受控错误文案。错误文案不暴露数据库唯一键名称或底层异常。</p>
 */
@Data
public class FileUploadResult {

    /** 客户端提交的原始文件名，用于向用户对应结果。 */
    @JsonProperty("file_name")
    private String fileName;
    /** 成功创建、恢复或复用后的文件 ID。 */
    @JsonProperty("file_id")
    private String fileId;
    /** 文件字节数。 */
    private Long size;
    /** 文件存储路径；前端上传后通常只需 file_id，该字段用于审计/调试兼容。 */
    private String path;
    /** 当前文件是否成功完成。 */
    private boolean success;
    /** 是否命中本人已有文件（相同 SHA-256 与存储类型），本次没有新增对象。 */
    private boolean duplicated;
    /** 失败时面向用户的受控说明；成功时为空。 */
    private String error;
}
