import type { AxiosRequestConfig } from 'axios'
import request from './request'
import type {
  UploadChunkResponse,
  UploadInitResponse,
  UploadMergeResponse,
  UploadProgressResponse,
} from '../types/work'
import type { UploadApi } from '../upload/contracts'

const UPLOAD_CHUNK_TIMEOUT_MS = 5 * 60 * 1000
const UPLOAD_MERGE_TIMEOUT_MS = 30 * 60 * 1000

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>
const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>
const put = <T>(url: string, data: Blob, config?: AxiosRequestConfig): Promise<T> =>
  request.put(url, data, config) as unknown as Promise<T>

export const uploadApi: UploadApi = {
  initUpload(payload, idempotencyKey, signal) {
    return post<UploadInitResponse>('/uploads', payload, {
      headers: { 'Idempotency-Key': idempotencyKey },
      signal,
    })
  },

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

  async abortUpload(uploadId, signal) {
    await request.delete(`/uploads/${encodeURIComponent(uploadId)}`, { signal })
  },
}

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
