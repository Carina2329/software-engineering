package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.util.List;

/**
 * EP-045 批量小文件上传响应的聚合结果。
 *
 * <p>results 保留输入顺序中每个文件的独立结果，successCount/failureCount 只是便于页面摘要的
 * 派生计数，不改变 Service 的逐文件事务语义。</p>
 */
@Data
public class BatchUploadResponse {

    /** 每个文件的独立上传结果，单文件失败不会使整个批次返回 4xx/5xx。 */
    private List<FileUploadResult> results;

    /** 成功文件数量。 */
    @JsonProperty("success_count")
    private Integer successCount;

    /** 失败文件数量。 */
    @JsonProperty("failure_count")
    private Integer failureCount;
}
