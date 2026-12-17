import { ApiError } from '../api/request'
import { uploadApi } from '../api/uploads'
import type {
  UploadInitRequest,
  UploadInitResponse,
  UploadMergeResponse,
  UploadProgressResponse,
  UploadTaskStatus,
} from '../types/work'
import {
  UploadStillMergingError,
  type FileUploadInput,
  type FileUploadProgress,
  type FileUploadResult,
  type UploadApi,
} from './contracts'
import { hashFileInWorker } from './hashFileInWorker'
import { UploadAbortedError } from './uploadAbortedError'
import {
  UploadResumeStore,
  resumeFingerprintMatches,
  type UploadFileFingerprint,
  type UploadResumeRecord,
  type UploadResumeState,
} from './uploadResumeStore'

export const DEFAULT_UPLOAD_CHUNK_SIZE = 5 * 1024 * 1024
const DEFAULT_CHUNK_CONCURRENCY = 3
const DEFAULT_CHUNK_ATTEMPTS = 3
const DEFAULT_POLL_INTERVAL_MS = 2_000
const DEFAULT_MAX_MERGE_POLLS = 900
const MAX_RECOVERY_LOOPS = 8
const MAX_RESTARTS = 1

export interface FileUploadCoordinatorDependencies {
  api?: UploadApi
  hashFile?: typeof hashFileInWorker
  storeFactory?: (userId: string) => UploadResumeStore
  createIdempotencyKey?: () => string
  sleep?: (delayMs: number, signal?: AbortSignal) => Promise<void>
  now?: () => number
  chunkConcurrency?: number
  chunkAttempts?: number
  pollIntervalMs?: number
  maxMergePolls?: number
}

export interface FileUploadCancelInput {
  userId: string
  sha256: string
  signal?: AbortSignal
}

export class FileUploadCoordinator {
  private readonly api: UploadApi
  private readonly hashFile: typeof hashFileInWorker
  private readonly storeFactory: (userId: string) => UploadResumeStore
  private readonly createIdempotencyKey: () => string
  private readonly sleep: (delayMs: number, signal?: AbortSignal) => Promise<void>
  private readonly now: () => number
  private readonly chunkConcurrency: number
  private readonly chunkAttempts: number
  private readonly pollIntervalMs: number
  private readonly maxMergePolls: number

  constructor(dependencies: FileUploadCoordinatorDependencies = {}) {
    this.api = dependencies.api ?? uploadApi
    this.hashFile = dependencies.hashFile ?? hashFileInWorker
    this.storeFactory = dependencies.storeFactory ?? ((userId) => new UploadResumeStore(userId))
    this.createIdempotencyKey = dependencies.createIdempotencyKey ?? (() => crypto.randomUUID())
    this.sleep = dependencies.sleep ?? abortableSleep
    this.now = dependencies.now ?? Date.now
    this.chunkConcurrency = Math.max(
      1,
      Math.min(4, dependencies.chunkConcurrency ?? DEFAULT_CHUNK_CONCURRENCY),
    )
    this.chunkAttempts = Math.max(1, dependencies.chunkAttempts ?? DEFAULT_CHUNK_ATTEMPTS)
    this.pollIntervalMs = Math.max(0, dependencies.pollIntervalMs ?? DEFAULT_POLL_INTERVAL_MS)
    this.maxMergePolls = Math.max(1, dependencies.maxMergePolls ?? DEFAULT_MAX_MERGE_POLLS)
  }

  async upload(input: FileUploadInput): Promise<FileUploadResult> {
    const { file, onProgress, signal } = input
    const userId = input.userId.trim()
    if (!userId) {
      throw new Error('登录状态已失效，请重新登录')
    }
    if (!file || file.size <= 0) {
      throw new Error('文件为空')
    }
    throwIfAborted(signal)

    const store = this.storeFactory(userId)
    const report = createProgressReporter(onProgress)
    let sha256: string
    if (input.knownSha256) {
      sha256 = input.knownSha256.toLowerCase()
      report({
        phase: 'RECOVERING',
        percent: 15,
        uploadedChunks: 0,
        totalChunks: 0,
        resumed: true,
      })
    } else {
      report({
        phase: 'HASHING',
        percent: 0,
        uploadedChunks: 0,
        totalChunks: 0,
        resumed: false,
      })
      sha256 = await this.hashFile(file, {
        signal,
        onProgress: (percent) => {
          report({
            phase: 'HASHING',
            percent: scalePercent(percent, 0, 15),
            uploadedChunks: 0,
            totalChunks: 0,
            resumed: false,
          })
        },
      })
    }
    throwIfAborted(signal)
    input.onHashReady?.(sha256)

    const fingerprint: UploadFileFingerprint = {
      fileName: file.name,
      totalSize: file.size,
      chunkSize: DEFAULT_UPLOAD_CHUNK_SIZE,
      sha256: sha256.toLowerCase(),
    }

    let record = store.read(fingerprint.sha256)
    let resumed = record !== null
    if (record && record.state === 'FAILED') {
      store.remove(fingerprint.sha256)
      record = null
      resumed = false
    }
    if (
      record
      && record.state !== 'COMPLETED'
      && !resumeFingerprintMatches(record, fingerprint)
    ) {
      store.remove(fingerprint.sha256)
      record = null
      resumed = false
    }
    if (record?.state === 'COMPLETED' && record.fileId) {
      // 本地完成记录只作为“同内容曾上传成功”的提示。
      // 文件可能已被软删除或状态发生变化，必须由后端重新判定秒传或新任务。
      return this.completeFinishedTask(store, record, input, true, report)
    }

    let restarts = 0
    while (true) {
      throwIfAborted(signal)
      try {
        if (!record) {
          record = this.newPendingRecord(fingerprint)
          // 先持久化幂等键，再发出可能丢失响应的初始化请求。
          store.write(record)
          resumed = false
        }

        if (record.state === 'INIT_PENDING') {
          report({
            phase: 'INITIALIZING',
            percent: 15,
            uploadedChunks: 0,
            totalChunks: 0,
            resumed,
          })
          const initialized = await this.initialize(record, signal)
          if (initialized.already_exists && initialized.file_id) {
            return this.markCompleted(
              store,
              record,
              initialized.file_id,
              resumed,
              true,
              report,
            )
          }
          if (!initialized.upload_id) {
            throw new Error('上传初始化未返回任务编号')
          }
          record = {
            ...record,
            state: 'INITIALIZED',
            uploadId: initialized.upload_id,
            totalChunks: initialized.total_chunks,
            expireAt: null,
            updatedAt: this.timestamp(),
          }
          store.write(record)
        }

        if (record.state === 'COMPLETED') {
          return await this.completeFinishedTask(
            store,
            record,
            input,
            resumed,
            report,
          )
        }
        return await this.continueTask(store, record, input, resumed, report)
      } catch (error) {
        if (error instanceof UploadTaskRestartError && restarts < MAX_RESTARTS) {
          store.remove(fingerprint.sha256)
          record = null
          resumed = false
          restarts += 1
          continue
        }
        if (error instanceof ApiError && error.status === 400) {
          store.remove(fingerprint.sha256)
        }
        if (isFileConflict(error)) {
          store.remove(fingerprint.sha256)
        }
        if (signal?.aborted) {
          throw new UploadAbortedError()
        }
        throw error
      }
    }
  }

  async cancel(input: FileUploadCancelInput): Promise<void> {
    const userId = input.userId.trim()
    const sha256 = input.sha256.trim().toLowerCase()
    if (!userId || !/^[0-9a-f]{64}$/.test(sha256)) {
      return
    }
    throwIfAborted(input.signal)

    const store = this.storeFactory(userId)
    const record = store.read(sha256)
    if (!record) return
    if (record.state === 'MERGING') {
      throw new UploadStillMergingError('文件正在完成上传，暂时不能取消')
    }

    let uploadId = record.uploadId
    if (!uploadId && record.state === 'INIT_PENDING') {
      try {
        const initialized = await this.api.initUpload(
          initPayload(record.fingerprint),
          record.initIdempotencyKey,
          input.signal,
        )
        uploadId = initialized.upload_id
      } catch (error) {
        if (isFileConflict(error)) {
          store.remove(sha256)
          return
        }
        if (!(error instanceof ApiError && error.status === 404)) {
          throw error
        }
      }
    }

    if (uploadId) {
      try {
        await this.api.abortUpload(uploadId, input.signal)
      } catch (error) {
        if (error instanceof ApiError) {
          const reason = errorReason(error)
          if (reason === 'upload-merge-in-progress') {
            throw new UploadStillMergingError('文件正在完成上传，暂时不能取消')
          }
          if (error.status !== 404) {
            throw error
          }
        } else {
          throw error
        }
      }
    }
    store.remove(sha256)
  }

  private async initialize(
    record: UploadResumeRecord,
    signal?: AbortSignal,
  ): Promise<UploadInitResponse> {
    return this.api.initUpload(
      initPayload(record.fingerprint),
      record.initIdempotencyKey,
      signal,
    )
  }

  private async continueTask(
    store: UploadResumeStore,
    initialRecord: UploadResumeRecord,
    input: FileUploadInput,
    resumed: boolean,
    report: ReturnType<typeof createProgressReporter>,
  ): Promise<FileUploadResult> {
    let record = initialRecord
    let loop = 0

    while (loop < MAX_RECOVERY_LOOPS) {
      loop += 1
      throwIfAborted(input.signal)
      if (!record.uploadId) {
        throw new UploadTaskRestartError()
      }

      let progress: UploadProgressResponse
      try {
        progress = await this.api.getUploadProgress(record.uploadId, input.signal)
      } catch (error) {
        if (isAborted(error, input.signal)) throw new UploadAbortedError()
        if (isTaskMissing(error)) throw new UploadTaskRestartError()
        throw error
      }
      reportProgressFromTask(progress, resumed, report)
      record = this.applyProgress(record, progress)
      store.write(record)

      if (progress.status === 'FAILED') {
        throw new UploadTaskRestartError()
      }
      if (progress.status === 'COMPLETED') {
        return this.completeFinishedTask(store, record, input, resumed, report)
      }
      if (progress.status === 'MERGING') {
        await this.waitUntilMergeSettles(progress, resumed, report, input.signal)
        continue
      }

      try {
        await this.uploadChunks(
          record,
          progress.missing_chunks,
          progress.uploaded_chunks,
          input,
          resumed,
          report,
        )
      } catch (error) {
        if (error instanceof UploadRecoverableError) {
          continue
        }
        throw error
      }

      if (!record.mergeIdempotencyKey) {
        record = {
          ...record,
          state: 'MERGING',
          mergeIdempotencyKey: this.createIdempotencyKey(),
          updatedAt: this.timestamp(),
        }
      } else {
        record = {
          ...record,
          state: 'MERGING',
          updatedAt: this.timestamp(),
        }
      }
      store.write(record)
      const mergeKey = record.mergeIdempotencyKey
      const uploadId = record.uploadId
      if (!mergeKey || !uploadId) {
        throw new UploadTaskRestartError()
      }
      report({
        phase: 'MERGING',
        percent: 90,
        uploadedChunks: Math.max(progress.uploaded_chunks, progress.total_chunks),
        totalChunks: progress.total_chunks,
        resumed,
      })

      let merged: UploadMergeResponse
      try {
        merged = await this.api.mergeUpload(
          uploadId,
          mergeKey,
          input.signal,
        )
      } catch (error) {
        const action = classifyMergeFailure(error, input.signal)
        if (action === 'ABORT') throw new UploadAbortedError()
        if (action === 'CONFLICT') {
          store.remove(record.fingerprint.sha256)
          throw error
        }
        if (action === 'RESTART') throw new UploadTaskRestartError()
        if (action === 'POLL') {
          await this.waitUntilMergeSettles(progress, resumed, report, input.signal, true)
          continue
        }
        if (action === 'RETRY_CHUNKS') {
          const retryChunks = extractRetryChunks(error)
          if (retryChunks.length > 0) {
            await this.uploadChunks(
              record,
              retryChunks,
              progress.uploaded_chunks,
              input,
              resumed,
              report,
            )
          }
          record = {
            ...record,
            state: 'UPLOADING',
            updatedAt: this.timestamp(),
          }
          store.write(record)
          continue
        }
        throw error
      }
      throwIfAborted(input.signal)

      if (merged.file_id) {
        return this.markCompleted(
          store,
          record,
          merged.file_id,
          resumed,
          false,
          report,
        )
      }
      await this.waitUntilMergeSettles(progress, resumed, report, input.signal)
    }

    throw new Error('上传状态持续变化，请稍后继续上传')
  }

  private async uploadChunks(
    record: UploadResumeRecord,
    indexes: number[],
    loadedChunks: number,
    input: FileUploadInput,
    resumed: boolean,
    report: ReturnType<typeof createProgressReporter>,
  ): Promise<void> {
    if (indexes.length === 0) return
    if (!record.uploadId || !record.totalChunks) {
      throw new UploadTaskRestartError()
    }

    const queue = [...new Set(indexes)].sort((left, right) => left - right)
    const uploadId = record.uploadId
    const totalChunks = record.totalChunks
    const chunkSize = record.fingerprint.chunkSize
    let cursor = 0
    let completed = loadedChunks
    let firstFailure: unknown = null

    const controller = new AbortController()
    const abortFromParent = (): void => controller.abort()
    input.signal?.addEventListener('abort', abortFromParent, { once: true })

    const workerCount = Math.min(this.chunkConcurrency, queue.length)
    const workers = Array.from({ length: workerCount }, async () => {
      while (!controller.signal.aborted) {
        const queueIndex = cursor
        cursor += 1
        if (queueIndex >= queue.length) return
        const chunkIndex = queue[queueIndex]
        const start = chunkIndex * chunkSize
        const end = Math.min(start + chunkSize, input.file.size)
        const chunk = input.file.slice(start, end)

        try {
          const chunkSha = await sha256Blob(chunk)
          await this.uploadChunkWithRetry(
            uploadId,
            chunkIndex,
            chunk,
            chunkSha,
            controller.signal,
          )
          completed = Math.min(totalChunks, completed + 1)
          report({
            phase: 'UPLOADING',
            percent: 20 + Math.floor((completed / totalChunks) * 68),
            uploadedChunks: completed,
            totalChunks,
            resumed,
          })
        } catch (error) {
          if (input.signal?.aborted) {
            if (!firstFailure) firstFailure = new UploadAbortedError()
          } else if (!firstFailure) {
            firstFailure = error
          }
          controller.abort()
          return
        }
      }
    })

    try {
      await Promise.all(workers)
    } finally {
      input.signal?.removeEventListener('abort', abortFromParent)
    }
    if (input.signal?.aborted) throw new UploadAbortedError()
    if (firstFailure) throw firstFailure
  }

  private async uploadChunkWithRetry(
    uploadId: string,
    chunkIndex: number,
    chunk: Blob,
    sha256: string,
    signal: AbortSignal,
  ): Promise<void> {
    for (let attempt = 1; attempt <= this.chunkAttempts; attempt += 1) {
      throwIfAborted(signal)
      try {
        await this.api.uploadChunk(uploadId, chunkIndex, chunk, sha256, signal)
        return
      } catch (error) {
        if (isAborted(error, signal)) throw new UploadAbortedError()
        const action = classifyChunkFailure(error)
        if (action === 'RESTART') throw new UploadTaskRestartError()
        if (action === 'RECOVER') throw new UploadRecoverableError()
        if (action !== 'RETRY' || attempt >= this.chunkAttempts) {
          throw error
        }
        await this.sleep(Math.min(500 * attempt, 2_000), signal)
      }
    }
  }

  private async waitUntilMergeSettles(
    initial: UploadProgressResponse,
    resumed: boolean,
    report: ReturnType<typeof createProgressReporter>,
    signal?: AbortSignal,
    immediate = false,
  ): Promise<UploadProgressResponse> {
    for (let attempt = 0; attempt < this.maxMergePolls; attempt += 1) {
      if (attempt > 0 || !immediate) {
        await this.sleep(this.pollIntervalMs, signal)
      }
      throwIfAborted(signal)
      let progress: UploadProgressResponse
      try {
        progress = await this.api.getUploadProgress(initial.id, signal)
      } catch (error) {
        if (isAborted(error, signal)) throw new UploadAbortedError()
        if (isTaskMissing(error)) throw new UploadTaskRestartError()
        throw error
      }
      reportProgressFromTask(progress, resumed, report)
      if (progress.status !== 'MERGING') {
        return progress
      }
    }
    throw new UploadStillMergingError()
  }

  private async completeFinishedTask(
    store: UploadResumeStore,
    record: UploadResumeRecord,
    input: FileUploadInput,
    resumed: boolean,
    report: ReturnType<typeof createProgressReporter>,
  ): Promise<FileUploadResult> {
    report({
      phase: 'COMPLETING',
      percent: 97,
      uploadedChunks: record.totalChunks ?? 0,
      totalChunks: record.totalChunks ?? 0,
      resumed,
    })

    const initKey = this.createIdempotencyKey()
    const lookupRecord: UploadResumeRecord = {
      ...record,
      state: 'INIT_PENDING',
      initIdempotencyKey: initKey,
      uploadId: null,
      totalChunks: null,
      expireAt: null,
      mergeIdempotencyKey: null,
      fileId: null,
      updatedAt: this.timestamp(),
    }
    // 复核也调用 EP-046；若后端判定原文件已删除，会创建新任务。
    // 因而必须在请求前保存 INIT_PENDING，不能只在普通初始化路径保存。
    store.write(lookupRecord)
    let initialized: UploadInitResponse
    try {
      initialized = await this.api.initUpload(
        initPayload(record.fingerprint),
        initKey,
        input.signal,
      )
    } catch (error) {
      if (isAborted(error, input.signal)) throw new UploadAbortedError()
      if (isFileConflict(error)) {
        store.remove(record.fingerprint.sha256)
      }
      throw error
    }
    if (initialized.already_exists && initialized.file_id) {
      return this.markCompleted(
        store,
        lookupRecord,
        initialized.file_id,
        resumed,
        true,
        report,
      )
    }
    if (initialized.upload_id) {
      const nextRecord: UploadResumeRecord = {
        ...lookupRecord,
        state: 'INITIALIZED',
        uploadId: initialized.upload_id,
        totalChunks: initialized.total_chunks,
        updatedAt: this.timestamp(),
      }
      store.write(nextRecord)
      return this.continueTask(store, nextRecord, input, resumed, report)
    }
    throw new Error('上传已完成但未返回文件编号')
  }

  private markCompleted(
    store: UploadResumeStore,
    record: UploadResumeRecord,
    fileId: string,
    resumed: boolean,
    deduplicated: boolean,
    report: ReturnType<typeof createProgressReporter>,
  ): FileUploadResult {
    const completed: UploadResumeRecord = {
      ...record,
      state: 'COMPLETED',
      fileId,
      updatedAt: this.timestamp(),
    }
    store.write(completed)
    report({
      phase: 'COMPLETED',
      percent: 100,
      uploadedChunks: completed.totalChunks ?? 0,
      totalChunks: completed.totalChunks ?? 0,
      resumed,
    })
    return { fileId, resumed, deduplicated }
  }

  private applyProgress(
    record: UploadResumeRecord,
    progress: UploadProgressResponse,
  ): UploadResumeRecord {
    return {
      ...record,
      state: taskStatusToResumeState(progress.status),
      totalChunks: progress.total_chunks,
      expireAt: progress.expire_at,
      updatedAt: this.timestamp(),
    }
  }

  private newPendingRecord(fingerprint: UploadFileFingerprint): UploadResumeRecord {
    const now = this.timestamp()
    return {
      version: 1,
      state: 'INIT_PENDING',
      fingerprint,
      initIdempotencyKey: this.createIdempotencyKey(),
      uploadId: null,
      totalChunks: null,
      expireAt: null,
      mergeIdempotencyKey: null,
      fileId: null,
      createdAt: now,
      updatedAt: now,
    }
  }

  private timestamp(): string {
    return new Date(this.now()).toISOString()
  }
}

export const defaultFileUploadCoordinator = new FileUploadCoordinator()

function initPayload(fingerprint: UploadFileFingerprint): UploadInitRequest {
  return {
    file_name: fingerprint.fileName,
    total_size: fingerprint.totalSize,
    sha256: fingerprint.sha256,
    chunk_size: fingerprint.chunkSize,
  }
}

function reportProgressFromTask(
  progress: UploadProgressResponse,
  resumed: boolean,
  report: ReturnType<typeof createProgressReporter>,
): void {
  if (progress.status === 'MERGING') {
    report({
      phase: 'MERGING',
      percent: 90,
      uploadedChunks: progress.uploaded_chunks,
      totalChunks: progress.total_chunks,
      resumed,
    })
    return
  }
  if (progress.status === 'COMPLETED') {
    report({
      phase: 'COMPLETING',
      percent: 97,
      uploadedChunks: progress.uploaded_chunks,
      totalChunks: progress.total_chunks,
      resumed,
    })
    return
  }
  const ratio = progress.total_chunks > 0
    ? progress.uploaded_chunks / progress.total_chunks
    : 0
  report({
    phase: resumed ? 'RECOVERING' : 'UPLOADING',
    percent: 20 + Math.min(68, Math.floor(ratio * 68)),
    uploadedChunks: progress.uploaded_chunks,
    totalChunks: progress.total_chunks,
    resumed,
  })
}

function createProgressReporter(
  listener?: (progress: FileUploadProgress) => void,
): (progress: FileUploadProgress) => void {
  let lastPercent = -1
  return (progress) => {
    const normalized = {
      ...progress,
      percent: Math.max(0, Math.min(100, Math.round(progress.percent))),
    }
    if (normalized.percent === lastPercent) return
    lastPercent = normalized.percent
    listener?.(normalized)
  }
}

function taskStatusToResumeState(status: UploadTaskStatus): UploadResumeState {
  if (status === 'COMPLETED') return 'COMPLETED'
  if (status === 'MERGING') return 'MERGING'
  if (status === 'FAILED') return 'FAILED'
  return 'UPLOADING'
}

function scalePercent(percent: number, start: number, end: number): number {
  return start + ((Math.max(0, Math.min(100, percent)) / 100) * (end - start))
}

async function sha256Blob(blob: Blob): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer())
  return [...new Uint8Array(digest)]
    .map((value) => value.toString(16).padStart(2, '0'))
    .join('')
}

type MergeFailureAction =
  | 'ABORT'
  | 'CONFLICT'
  | 'RESTART'
  | 'POLL'
  | 'RETRY_CHUNKS'
  | 'THROW'

function classifyMergeFailure(
  error: unknown,
  signal?: AbortSignal,
): MergeFailureAction {
  if (signal?.aborted || error instanceof UploadAbortedError) return 'ABORT'
  if (isFileConflict(error)) return 'CONFLICT'
  if (!(error instanceof ApiError)) return 'POLL'

  const reason = errorReason(error)
  if (error.status === 404 || reason === 'upload-expired') return 'RESTART'
  if (reason === 'file-sha256-mismatch') return 'RESTART'
  if (reason === 'file-content-conflict') return 'CONFLICT'
  if (extractRetryChunks(error).length > 0) return 'RETRY_CHUNKS'
  if (reason === 'upload-merge-in-progress' || reason === 'upload-state-changed') {
    return 'POLL'
  }
  if (error.code === 40002 || error.status === 409) return 'POLL'
  if (
    error.status === null
    || error.status === 408
    || error.status === 429
    || (error.status !== null && error.status >= 500)
  ) {
    return 'POLL'
  }
  return 'THROW'
}

function classifyChunkFailure(error: unknown): 'RETRY' | 'RECOVER' | 'RESTART' | 'THROW' {
  if (!(error instanceof ApiError)) return 'RETRY'
  const reason = errorReason(error)
  if (error.status === 404 || reason === 'upload-expired') return 'RESTART'
  if (error.status === 409 || reason === 'upload-state-changed') return 'RECOVER'
  if (
    error.status === null
    || error.status === 408
    || error.status === 422
    || error.status === 429
    || (error.status !== null && error.status >= 500)
  ) {
    return 'RETRY'
  }
  return 'THROW'
}

function extractRetryChunks(error: unknown): number[] {
  if (!(error instanceof ApiError) || !isObject(error.details)) return []
  const candidates = [
    error.details.retryChunks,
    error.details.invalidChunks,
    error.details.missingChunks,
  ]
  const indexes = new Set<number>()
  for (const candidate of candidates) {
    if (!Array.isArray(candidate)) continue
    for (const item of candidate) {
      const value = typeof item === 'number' ? item : Number(item)
      if (Number.isInteger(value) && value >= 0) indexes.add(value)
    }
  }
  return [...indexes].sort((left, right) => left - right)
}

function errorReason(error: ApiError): string | null {
  if (!isObject(error.details)) return null
  return typeof error.details.reason === 'string' ? error.details.reason : null
}

function isFileConflict(error: unknown): boolean {
  return error instanceof ApiError
    && errorReason(error) === 'file-content-conflict'
}

function isTaskMissing(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404
}

function isAborted(error: unknown, signal?: AbortSignal): boolean {
  return Boolean(signal?.aborted)
    || error instanceof UploadAbortedError
    || (error instanceof DOMException && error.name === 'AbortError')
}

function isObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value)
}

function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new UploadAbortedError()
  }
}

async function abortableSleep(delayMs: number, signal?: AbortSignal): Promise<void> {
  throwIfAborted(signal)
  if (delayMs <= 0) return
  await new Promise<void>((resolve, reject) => {
    const timer = setTimeout(() => {
      signal?.removeEventListener('abort', onAbort)
      resolve()
    }, delayMs)
    const onAbort = (): void => {
      clearTimeout(timer)
      reject(new UploadAbortedError())
    }
    signal?.addEventListener('abort', onAbort, { once: true })
  })
}

class UploadRecoverableError extends Error {}

class UploadTaskRestartError extends Error {}
