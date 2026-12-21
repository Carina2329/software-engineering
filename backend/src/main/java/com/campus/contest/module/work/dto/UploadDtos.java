package com.campus.contest.module.work.dto;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Data;

import java.time.Instant;
import java.util.List;

/**
 * 分片上传接口的请求与响应 DTO 容器。
 *
 * <p>字段名通过 {@link JsonProperty} 固定为 snake_case，与 OpenAPI EP-046～EP-049 一一对应。
 * 这些对象只承载 HTTP 契约，不包含业务行为；校验和状态转换在 UploadServiceImpl 中完成。</p>
 */
public class UploadDtos {

    /** EP-046 初始化上传请求。 */
    @Data
    public static class InitRequest {
        /** 原始文件名，用于展示和 MIME 推导，参与初始化幂等指纹，不能包含路径分隔符。 */
        @JsonProperty("file_name")
        private String fileName;
        /** 文件总字节数，范围 1～5 GiB。 */
        @JsonProperty("total_size")
        private Long totalSize;
        /** 客户端计算的整文件 SHA-256，64 位十六进制；用于秒传和最终合并校验。 */
        private String sha256;
        /** 客户端建议的分片大小；省略时服务端使用 5 MiB，允许范围 1 KiB～20 MiB。 */
        @JsonProperty("chunk_size")
        private Integer chunkSize;
    }

    /** EP-046 初始化/秒传响应。 */
    @Data
    public static class InitResponse {
        /** 新建任务 ID；秒传成功时可以为空。 */
        @JsonProperty("upload_id")
        private String uploadId;
        /** 总分片数；秒传时为 0。 */
        @JsonProperty("total_chunks")
        private Integer totalChunks;
        /** 服务端最终采用的分片大小，后续续传和合并必须沿用。 */
        @JsonProperty("chunk_size")
        private Integer chunkSize;
        /** 命中已存在文件，客户端可跳过后续分片上传。 */
        @JsonProperty("already_exists")
        private boolean instant;
        /** 秒传命中的已验证 file 主键，字符串形式返回。 */
        @JsonProperty("file_id")
        private String fileId;
    }

    /** EP-047 分片写入结果。 */
    @Data
    public static class ChunkResponse {
        /** 所属上传任务 ID。 */
        @JsonProperty("upload_id")
        private String uploadId;
        /** 本次写入的分片序号，从 0 开始。 */
        @JsonProperty("chunk_index")
        private Integer chunkIndex;
        /** 当前状态为有效的分片总数。 */
        @JsonProperty("uploaded_chunks")
        private Integer received;
        /** 尚未上传的分片序号，按升序排列。 */
        @JsonProperty("missing_chunks")
        private List<Integer> missingChunks;
    }

    /** EP-048 上传进度响应。 */
    @Data
    public static class ProgressResponse {
        /** 上传任务 ID。 */
        @JsonProperty("id")
        private String uploadId;
        /** 对外状态：UPLOADING、MERGING、COMPLETED 或 FAILED。 */
        private String status;
        /** 初始化确定的总分片数。 */
        @JsonProperty("total_chunks")
        private Integer totalChunks;
        /** 当前有效分片数。 */
        @JsonProperty("uploaded_chunks")
        private Integer uploadedChunks;
        /** 还需上传的分片序号，是断点续传的唯一权威列表。 */
        @JsonProperty("missing_chunks")
        private List<Integer> missingChunks;
        /** 任务过期时间，过期后不允许继续上传或合并。 */
        @JsonProperty("expire_at")
        @JsonFormat(shape = JsonFormat.Shape.STRING)
        private Instant expiresAt;
    }

    /** EP-049 合并请求。 */
    @Data
    public static class MergeRequest {
        /** 可选的客户端版本号；提供时必须与当前任务版本一致，否则返回 upload-state-changed。 */
        private Integer version;
    }

    /** EP-049 合并响应；异步受理时可能只返回 upload_id/status，最终文件 ID 在完成后可查。 */
    @Data
    public static class MergeResponse {
        /** 所属上传任务 ID。 */
        @JsonProperty("upload_id")
        private String uploadId;
        /** 合并完成后的文件元数据 ID；尚未完成时可为空。 */
        @JsonProperty("file_id")
        private String fileId;
        /** COMPLETED 或 MERGING 等当前状态。 */
        private String status;
    }
}
