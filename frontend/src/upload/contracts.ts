import type {
  UploadChunkResponse,
  UploadInitRequest,
  UploadInitResponse,
  UploadMergeResponse,
  UploadProgressResponse,
} from '../types/work'
export { UploadAbortedError } from './uploadAbortedError'

export type UploadPhase =
  | 'HASHING'
  | 'INITIALIZING'
  | 'RECOVERING'
  | 'UPLOADING'
  | 'MERGING'
  | 'COMPLETING'
  | 'COMPLETED'

export interface FileUploadProgress {
  phase: UploadPhase
  percent: number
  uploadedChunks: number
  totalChunks: number
  resumed: boolean
}

export interface FileUploadInput {
  file: File
  userId: string
  signal?: AbortSignal
  onProgress?: (progress: FileUploadProgress) => void
  knownSha256?: string
  onHashReady?: (sha256: string) => void
}

export interface FileUploadResult {
  fileId: string
  resumed: boolean
  deduplicated: boolean
}

export interface UploadApi {
  initUpload(
    payload: UploadInitRequest,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<UploadInitResponse>
  getUploadProgress(
    uploadId: string,
    signal?: AbortSignal,
  ): Promise<UploadProgressResponse>
  uploadChunk(
    uploadId: string,
    chunkIndex: number,
    chunk: Blob,
    sha256: string,
    signal?: AbortSignal,
  ): Promise<UploadChunkResponse>
  mergeUpload(
    uploadId: string,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<UploadMergeResponse>
  abortUpload(uploadId: string, signal?: AbortSignal): Promise<void>
}

export class UploadStillMergingError extends Error {
  constructor(message = '文件仍在处理中，请稍后继续上传') {
    super(message)
    this.name = 'UploadStillMergingError'
  }
}
