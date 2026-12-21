import type {
  UploadChunkResponse,
  UploadInitRequest,
  UploadInitResponse,
  UploadMergeResponse,
  UploadProgressResponse,
} from '../types/work'
export { UploadAbortedError } from './uploadAbortedError'

/**
 * 上传协调器向外暴露的阶段。
 *
 * 该状态机把“大文件计算摘要、初始化任务、恢复已有任务、传分片、服务器合并、最终确认”
 * 拆成可观察阶段，页面只根据 phase 展示进度，不直接猜测 upload_task 的数据库数值状态。
 */
export type UploadPhase =
  | 'HASHING'
  | 'INITIALIZING'
  | 'RECOVERING'
  | 'UPLOADING'
  | 'MERGING'
  | 'COMPLETING'
  | 'COMPLETED'

/** 一次上传进度快照；percent 是 0～100 的整体进度，uploadedChunks/totalChunks 用于分片文案。 */
export interface FileUploadProgress {
  /** 当前协调器阶段，决定按钮是否可暂停/取消以及进度条文案。 */
  phase: UploadPhase
  /** 0～100 的展示百分比；100 只在服务端最终确认后才出现。 */
  percent: number
  /** 服务端当前认定有效的分片数。 */
  uploadedChunks: number
  /** 服务端初始化确定的总分片数；尚未初始化时为 0。 */
  totalChunks: number
  /** 本次调用是否从已有断点恢复。 */
  resumed: boolean
}

/**
 * 协调器执行一次上传所需的上下文。
 *
 * knownSha256 来自已经开始的会话重试，避免暂停后再次计算大文件摘要；
 * onHashReady 会在摘要计算完成后通知会话保存，后续恢复无需重新读整个文件。
 */
export interface FileUploadInput {
  /** 用户选择的浏览器 File；不会被序列化到 localStorage，只保存其指纹和任务 ID。 */
  file: File
  /** 当前登录用户 ID，用于隔离浏览器断点存储 key。 */
  userId: string
  /** 暂停/取消信号；不改变服务端状态，只终止当前浏览器 I/O。 */
  signal?: AbortSignal
  /** 进度回调；协调器会先节流但不会修改业务状态语义。 */
  onProgress?: (progress: FileUploadProgress) => void
  /** 会话已经算过摘要时直接复用，避免恢复时重新扫描整个大文件。 */
  knownSha256?: string
  /** 摘要就绪后回调，会话保存该值用于本次暂停后的再次 resume。 */
  onHashReady?: (sha256: string) => void
}

/** 上传成功后的最小结果；deduplicated 表示服务端命中已有文件而没有新建元数据。 */
export interface FileUploadResult {
  /** 服务端最终 file 表主键。 */
  fileId: string
  /** 是否从本地断点恢复。 */
  resumed: boolean
  /** 是否由服务端秒传/同内容复用，没有新建物理对象。 */
  deduplicated: boolean
}

/**
 * 上传协调器依赖的接口集合。
 *
 * 单独抽成接口是为了允许单元测试替换网络、哈希、存储和时钟，不需要真实浏览器、
 * 真实数据库或真实大文件。生产实现是 frontend/src/api/uploads.ts 中的 uploadApi。
 */
export interface UploadApi {
  /** EP-046：初始化或秒传；idempotencyKey 对应文件指纹，不能在网络重试时更换。 */
  initUpload(
    payload: UploadInitRequest,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<UploadInitResponse>
  /** EP-048：读取服务端权威进度和 missing_chunks。 */
  getUploadProgress(
    uploadId: string,
    signal?: AbortSignal,
  ): Promise<UploadProgressResponse>
  /** EP-047：上传单片原始字节，并在 X-Chunk-SHA256 中提交摘要。 */
  uploadChunk(
    uploadId: string,
    chunkIndex: number,
    chunk: Blob,
    sha256: string,
    signal?: AbortSignal,
  ): Promise<UploadChunkResponse>
  /** EP-049：使用持久化的合并幂等键触发或重查合并。 */
  mergeUpload(
    uploadId: string,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<UploadMergeResponse>
  /** 取消服务端任务并清理分片；MERGING/COMPLETED 由服务端拒绝。 */
  abortUpload(uploadId: string, signal?: AbortSignal): Promise<void>
}

/** 服务器仍在合并时抛出的可恢复提示，页面应提示用户稍后继续，而不是当作上传失败。 */
export class UploadStillMergingError extends Error {
  constructor(message = '文件仍在处理中，请稍后继续上传') {
    super(message)
    this.name = 'UploadStillMergingError'
  }
}
