package com.campus.contest.module.work.service;

import com.campus.contest.module.work.dto.UploadDtos;

/**
 * 分片上传领域服务。
 *
 * <p>该接口把一次大文件上传拆成初始化、逐片写入、进度查询、合并和取消五个动作，
 * 每个动作的状态和失败语义由实现层统一控制。调用方不要自行拼接分片或修改 upload_task。</p>
 *
 * <p>init 与 merge 在契约中要求 Idempotency-Key，因此显式传入并由实现类校验；
 * 同一用户、同一操作、同一幂等键在 TTL 内只能对应一个请求指纹。uploadChunk、progress
 * 和 abort 以 uploadId 作为资源键，由实现层校验归属和状态。</p>
 */
public interface UploadService {

    /**
     * 初始化上传任务或判定秒传。
     *
     * <p>请求指纹必须同时包含文件名、总大小、整文件 SHA-256 和 chunkSize；任意字段变化都不能
     * 复用旧幂等结果。内容已存在时返回 already_exists/file_id，否则返回 uploadId 和分片总数。</p>
     */
    UploadDtos.InitResponse init(UploadDtos.InitRequest request, String idempotencyKey);

    /**
     * 上传单个分片。
     *
     * <p>expectedSha256 来自请求头，body 的摘要由服务端重算；二者不一致返回 422。
     * 成功时任务版本递增，并返回当前接收数和缺失分片列表，供客户端断点续传。</p>
     */
    UploadDtos.ChunkResponse uploadChunk(Long uploadId, Integer chunkIndex, String expectedSha256, byte[] body);

    /**
     * 查询任务进度。
     *
     * <p>观察到超时的 MERGING 时会先条件恢复为 UPLOADING 并重读最新状态；
     * missing_chunks 按升序返回，客户端只需要重传该列表中的分片。</p>
     */
    UploadDtos.ProgressResponse progress(Long uploadId);

    /**
     * 认领并合并所有已完成分片。
     *
     * <p>实现先校验分片完整性，再以条件更新把任务从 UPLOADING 推进到 MERGING；
     * 合并 I/O 在事务外进行，最终提交受 claimVersion、状态和删除标记共同保护。</p>
     */
    UploadDtos.MergeResponse merge(Long uploadId, UploadDtos.MergeRequest request, String idempotencyKey);

    /**
     * 取消上传并清理分片。
     *
     * <p>只有 UPLOADING 状态允许取消。数据库删除分片行和任务标记失败后，才尽力删除物理对象；
     * MERGING/COMPLETED 返回 409，防止与合并或已完成文件产生竞态。</p>
     */
    void abort(Long uploadId);
}
