package com.campus.contest.module.work.controller;

import com.campus.contest.common.Result;
import com.campus.contest.common.log.OperationLog;
import com.campus.contest.module.work.dto.UploadDtos;
import com.campus.contest.module.work.service.UploadService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 大文件分片上传：EP-046 ~ EP-049，以及放弃上传（清理分片）。
 *
 * <p>四个正式接口都只要求 file:upload 权限，HTTP 层只负责接收请求和把幂等键原样传到
 * Service。幂等键是否缺失、是否超过长度、同一键是否用于不同请求指纹，统一由
 * UploadServiceImpl + 公共幂等服务判定，返回 400 + 10001，避免 Controller 和 Service
 * 出现两套错误口径。</p>
 *
 * <p>EP-047 分片请求体是原始二进制字节，不经过 JSON 转换；分片摘要通过 X-Chunk-SHA256
 * 单独传递，便于在数据库事务前快速拒绝损坏内容。EP-046/EP-049 带持久化操作日志注解，
 * EP-047 每次写入已有完整分片表可审计，不再额外生成大量 sys_oper_log 行。</p>
 */
@RestController
@RequestMapping("/api/v1/uploads")
public class UploadController {

    private final UploadService uploadService;

    /** 构造器注入上传领域服务；鉴权由方法注解完成，业务状态转换全部留在 Service。 */
    public UploadController(UploadService uploadService) {
        this.uploadService = uploadService;
    }

    /**
     * EP-046 初始化大文件分片上传。
     *
     * <p>成功返回 201。相同幂等键、相同文件指纹重试时返回原结果；相同内容已存在且属于本人时
     * 响应 already_exists=true，前端可直接完成秒传，不创建新的 upload_task。</p>
     */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('file:upload')")
    @OperationLog(module = "FILE", operation = "UPLOAD_INIT", persistDb = true)
    public Result<UploadDtos.InitResponse> init(
            @RequestBody UploadDtos.InitRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(uploadService.init(request, idempotencyKey));
    }

    /**
     * EP-047 上传单个分片。
     *
     * <p>串行化由 Service 中的 upload_task 行锁保证：请求完成时任务必须仍是 UPLOADING；
     * 若合并已先认领为 MERGING，本请求会失败且不能覆盖已被合并读取的分片。</p>
     */
    @PutMapping("/{uploadId}/chunks/{chunkIndex}")
    @PreAuthorize("hasAuthority('file:upload')")
    public Result<UploadDtos.ChunkResponse> uploadChunk(
            @PathVariable Long uploadId,
            @PathVariable Integer chunkIndex,
            @RequestHeader("X-Chunk-SHA256") String expectedSha256,
            @RequestBody byte[] body) {
        return Result.ok(uploadService.uploadChunk(uploadId, chunkIndex, expectedSha256, body));
    }

    /**
     * EP-048 查询上传进度。
     *
     * <p>除普通进度外还返回 missing_chunks。若任务停留在超时的 MERGING，Service 会先在
     * 条件更新下恢复为 UPLOADING 再重新读取，所以响应不会返回过期快照。</p>
     */
    @GetMapping("/{uploadId}")
    @PreAuthorize("hasAuthority('file:upload')")
    public Result<UploadDtos.ProgressResponse> progress(@PathVariable Long uploadId) {
        return Result.ok(uploadService.progress(uploadId));
    }

    /**
     * EP-049 触发后台合并。
     *
     * <p>成功受理返回 202。Service 使用 claimVersion 租约，真正的文件合并 I/O 在数据库事务外
     * 分块读取；最终事务只在状态仍为 MERGING 且 claimVersion 未变化时提交，旧合并进程不能
     * 覆盖后来恢复或重新认领的上传结果。</p>
     */
    @PostMapping("/{uploadId}/merge")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @PreAuthorize("hasAuthority('file:upload')")
    @OperationLog(module = "FILE", operation = "UPLOAD_MERGE", persistDb = true)
    public Result<UploadDtos.MergeResponse> merge(
            @PathVariable Long uploadId,
            @RequestBody(required = false) UploadDtos.MergeRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        return Result.ok(uploadService.merge(uploadId, request, idempotencyKey));
    }

    /**
     * 放弃上传并清理分片。
     *
     * <p>只允许任务处于 UPLOADING，MERGING 和 COMPLETED 均由 Service 返回 409，
     * 从而避免删除正在读取的分片或把已完成任务误改为失败。数据库状态更新成功后，
     * 才按有限次数清理物理分片。</p>
     */
    @DeleteMapping("/{uploadId}")
    @PreAuthorize("hasAuthority('file:upload')")
    public Result<Void> abort(@PathVariable Long uploadId) {
        uploadService.abort(uploadId);
        return Result.ok();
    }
}
