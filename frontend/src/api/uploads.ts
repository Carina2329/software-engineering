import type { AxiosRequestConfig } from 'axios'
import request from './request'
import type {
  UploadChunkResponse,
  UploadInitResponse,
  UploadMergeResponse,
  UploadProgressResponse,
} from '../types/work'
import type { UploadApi } from '../upload/contracts'

/**
 * 分片请求的长超时时间。
 *
 * 单片通常为 5 MiB，但弱网或对象存储波动可能超过普通接口的 15 秒，因此单独放宽到 5 分钟；
 * 真正取消仍由 AbortSignal 控制，不依靠超时来终止用户主动暂停。
 */
const UPLOAD_CHUNK_TIMEOUT_MS = 5 * 60 * 1000
/** 合并可能读取数 GiB 分片并上传对象存储，允许最长 30 分钟等待同步/异步受理。 */
const UPLOAD_MERGE_TIMEOUT_MS = 30 * 60 * 1000

/** 带类型的薄包装：request.ts 已完成统一响应解包，因此这里返回业务类型而不是 AxiosResponse。 */
const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>
const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>
const put = <T>(url: string, data: Blob, config?: AxiosRequestConfig): Promise<T> =>
  request.put(url, data, config) as unknown as Promise<T>

/**
 * UploadApi 的浏览器实现。
 *
 * 这里只负责 HTTP 协议适配，不负责分片、重试、断点或合并轮询；这些编排全部在
 * FileUploadCoordinator 中，便于单元测试替换本对象。
 */
export const uploadApi: UploadApi = {
  /** EP-046：Idempotency-Key 必须由调用方生成并在响应丢失时复用。 */
  initUpload(payload, idempotencyKey, signal) {
    return post<UploadInitResponse>('/uploads', payload, {
      headers: { 'Idempotency-Key': idempotencyKey },
      signal,
    })
  },

  /**
   * EP-048：查询上传进度。
   *
   * 接口可能返回字符串数字或非数组 missing_chunks，这里统一归一化为有序非负整数数组，
   * 避免 UI 和协调器收到不一致数据结构。
   */
  async getUploadProgress(uploadId, signal) {
    const response = await get<Omit<UploadProgressResponse, 'missing_chunks'> & {
      missing_chunks: unknown
    }>(`/uploads/${encodeURIComponent(uploadId)}`, { signal })
    return {
      ...response,
      missing_chunks: normalizeChunkIndexes(response.missing_chunks),
      expire_at: response.expire_at ?? null,
    }
  },

  /**
   * EP-047：上传单个分片。
   *
   * chunk 以 Blob 原样 PUT，不构造 FormData；Content-Type 固定为 application/octet-stream，
   * 分片摘要放 X-Chunk-SHA256，避免大文件 multipart 的内存复制和边界开销。
   */
  async uploadChunk(uploadId, chunkIndex, chunk, sha256, signal) {
    const response = await put<Omit<UploadChunkResponse, 'missing_chunks'> & {
      missing_chunks: unknown
    }>(
      `/uploads/${encodeURIComponent(uploadId)}/chunks/${chunkIndex}`,
      chunk,
      {
        headers: {
          'Content-Type': 'application/octet-stream',
          'X-Chunk-SHA256': sha256,
        },
        timeout: UPLOAD_CHUNK_TIMEOUT_MS,
        signal,
      },
    )
    return {
      ...response,
      missing_chunks: normalizeChunkIndexes(response.missing_chunks),
    }
  },

  /** EP-049：触发合并；服务端可在已完成时直接返回 file_id，也可返回 MERGING 状态等待轮询。 */
  mergeUpload(uploadId, idempotencyKey, signal) {
    return post<UploadMergeResponse>(
      `/uploads/${encodeURIComponent(uploadId)}/merge`,
      {},
      {
        headers: { 'Idempotency-Key': idempotencyKey },
        timeout: UPLOAD_MERGE_TIMEOUT_MS,
        signal,
      },
    )
  },

  /** 删除/放弃上传任务；调用方必须先确认任务不在 MERGING/COMPLETED。 */
  async abortUpload(uploadId, signal) {
    await request.delete(`/uploads/${encodeURIComponent(uploadId)}`, { signal })
  },
}

/**
 * 规范化分片序号列表。
 *
 * 过滤重复、负数、小数和非数组输入，并升序排序；这是前端防御，不改变服务端返回的语义。
 */
function normalizeChunkIndexes(value: unknown): number[] {
  if (!Array.isArray(value)) return []
  const indexes: number[] = []
  for (const item of value) {
    const parsed = typeof item === 'number' ? item : Number(item)
    if (Number.isInteger(parsed) && parsed >= 0 && !indexes.includes(parsed)) {
      indexes.push(parsed)
    }
  }
  return indexes.sort((left, right) => left - right)
}
