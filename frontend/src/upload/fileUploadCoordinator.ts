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

/** 与服务端默认分片一致的 5 MiB；写入本地指纹，修改后旧断点会因指纹不一致而失效。 */
export const DEFAULT_UPLOAD_CHUNK_SIZE = 5 * 1024 * 1024
/** 默认并发上传 3 片，限制浏览器连接和内存压力，同时保持一定吞吐。 */
const DEFAULT_CHUNK_CONCURRENCY = 3
/** 单个分片遇到可重试网络/5xx 错误时的最大尝试次数。 */
const DEFAULT_CHUNK_ATTEMPTS = 3
/** 合并异步执行时，每 2 秒查询一次进度。 */
const DEFAULT_POLL_INTERVAL_MS = 2_000
/** 最多轮询 900 次（30 分钟），超过后提示用户稍后继续而不是无限等待。 */
const DEFAULT_MAX_MERGE_POLLS = 900
/** 单次 upload 调用中，恢复循环最多重读 8 轮，防止异常状态导致忙循环。 */
const MAX_RECOVERY_LOOPS = 8
/** 已过期/文件摘要不符等需要重建任务时，最多自动重启任务一次；再失败交回用户处理。 */
const MAX_RESTARTS = 1

/**
 * 协调器依赖注入项。
 *
 * 生产默认值连接真实 uploadApi/hash worker/localStorage；测试可替换为内存对象、确定性时钟和
 * 假 sleep，从而验证断点恢复、并发分片、重试和取消而不依赖外部服务。
 */
export interface FileUploadCoordinatorDependencies {
  /** 上传 API 实现；默认使用 uploadApi，测试可注入内存实现。 */
  api?: UploadApi
  /** 文件摘要函数工厂；默认在 Web Worker 中计算。 */
  hashFile?: typeof hashFileInWorker
  /** 按用户创建断点存储，用于测试 localStorage 降级和隔离不同用户。 */
  storeFactory?: (userId: string) => UploadResumeStore
  /** 幂等键生成器；默认 crypto.randomUUID，测试可使用稳定序列。 */
  createIdempotencyKey?: () => string
  /** 可取消 sleep；用于测试不用真实等待轮询/退避。 */
  sleep?: (delayMs: number, signal?: AbortSignal) => Promise<void>
  /** 时钟；用于断点 TTL 和记录时间的确定性测试。 */
  now?: () => number
  /** 最大并行分片数，生产会被夹在 1～4。 */
  chunkConcurrency?: number
  /** 单片最大尝试次数。 */
  chunkAttempts?: number
  /** 合并异步轮询间隔。 */
  pollIntervalMs?: number
  /** 等待合并完成的最大轮询次数。 */
  maxMergePolls?: number
}

/** 按本地 SHA-256 取消当前用户断点的输入。 */
export interface FileUploadCancelInput {
  userId: string
  sha256: string
  signal?: AbortSignal
}

/**
 * 大文件分片上传协调器。
 *
 * <p>它把底层三个能力组合成可恢复流程：Web Worker 计算摘要、UploadResumeStore 持久化断点、
 * UploadApi 调用 EP-046～EP-049。关键不变量：</p>
 * <ol>
 *   <li><b>先写本地再发请求</b>：INIT_PENDING 在 EP-046 前写入，MERGING 在 EP-049 前写入，
 *       网络响应丢失后用同一幂等键重试；</li>
 *   <li><b>完整指纹</b>：fileName/totalSize/chunkSize/sha256 任一变化都不恢复旧任务；</li>
 *   <li><b>服务端进度为权威</b>：每次都先 GET 进度，只上传 missing_chunks，不能只依赖本地记录；</li>
 *   <li><b>有限并发与重试</b>：默认 3 个分片 worker，单片最多 3 次，5xx/429/408 可重试，
 *       状态变化可重新读取，404/过期/摘要不符则重启；</li>
 *   <li><b>暂停可恢复、取消可清理</b>：AbortSignal 终止在途 I/O 但保留本地记录；
 *       显式 cancel 才请求删除服务端任务并移除记录。</li>
 * </ol>
 */
export class FileUploadCoordinator {
  // 依赖全部在构造时归一化，业务方法只使用固定策略，避免运行时配置漂移。
  /** HTTP 协议适配层，负责 EP-046～EP-049 的单次请求。 */
  private readonly api: UploadApi
  /** 文件摘要实现，默认走独立 Web Worker。 */
  private readonly hashFile: typeof hashFileInWorker
  /** 按 userId 构造断点存储。 */
  private readonly storeFactory: (userId: string) => UploadResumeStore
  /** 幂等键生成器。 */
  private readonly createIdempotencyKey: () => string
  /** 可中断 sleep，供分片退避和合并轮询使用。 */
  private readonly sleep: (delayMs: number, signal?: AbortSignal) => Promise<void>
  /** 业务当前时间来源，仅用于本地记录 TTL。 */
  private readonly now: () => number
  /** 同时上传的分片 worker 上限。 */
  private readonly chunkConcurrency: number
  /** 每片最多尝试次数。 */
  private readonly chunkAttempts: number
  /** 等待 MERGING 状态的轮询间隔。 */
  private readonly pollIntervalMs: number
  /** 等待合并完成的最大轮询次数。 */
  private readonly maxMergePolls: number

  /** 构造时把并发限制夹在 1～4，批量分片不会无限打开连接；其余数值做下界保护。 */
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

  /**
   * 执行一次完整或可恢复上传。
   *
   * <p>流程：校验输入 -> 计算/复用整文件摘要 -> 读取本地断点并校验指纹 -> 处理已完成记录 ->
   * 初始化或继续已有任务。首次初始化前写入 INIT_PENDING；遇到可重启错误时清理本地记录并最多
   * 重试一次；用户暂停时转换为 UploadAbortedError 并保留断点，用户真正取消由 cancel 处理。</p>
   */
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

    // 存储和进度报告器都按本次用户/监听器创建；同一用户不同文件的 key 由 SHA-256 区分。
    const store = this.storeFactory(userId)
    const report = createProgressReporter(onProgress)
    let sha256: string
    if (input.knownSha256) {
      // 会话暂停后继续：已知摘要，直接从恢复阶段开始，避免重复读取 GiB 文件。
      sha256 = input.knownSha256.toLowerCase()
      report({
        phase: 'RECOVERING',
        percent: 15,
        uploadedChunks: 0,
        totalChunks: 0,
        resumed: true,
      })
    } else {
      // 首次上传：在 Worker 中计算摘要，前 15% 进度映射给 HASHING，避免后续上传进度跳变。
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
    // 把摘要交给会话保存；即使后续暂停，下次 resume 也不用重新计算。
    input.onHashReady?.(sha256)

    // 本地断点指纹必须覆盖服务端幂等指纹的全部字段，并由 SHA-256 作为本地存储键。
    const fingerprint: UploadFileFingerprint = {
      fileName: file.name,
      totalSize: file.size,
      chunkSize: DEFAULT_UPLOAD_CHUNK_SIZE,
      sha256: sha256.toLowerCase(),
    }

    let record = store.read(fingerprint.sha256)
    let resumed = record !== null
    // FAILED 记录不作恢复依据；它可能来自服务端明确失败，下一次必须重新开始。
    if (record && record.state === 'FAILED') {
      store.remove(fingerprint.sha256)
      record = null
      resumed = false
    }
    // 安全防线：即使本地记录损坏或被篡改，只要指纹不一致就删除，不能拿旧 uploadId 续传不同文件。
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
      // 本地完成记录只作为“同内容曾上传成功”的提示。文件可能已被软删除或状态发生变化，
      // 必须由后端重新判定秒传或新任务，所以 completeFinishedTask 会重新调用 EP-046。
      return this.completeFinishedTask(store, record, input, true, report)
    }

    let restarts = 0
    while (true) {
      throwIfAborted(signal)
      try {
        if (!record) {
          record = this.newPendingRecord(fingerprint)
          // 先持久化幂等键，再发出可能丢失响应的初始化请求；这是 response-loss 重试的保证。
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
            // 服务端初始化接口不返回过期时间，后续以 progress 返回值为准。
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
        // 仅允许一次自动重启；重启会丢弃本地记录，下一次从 INIT_PENDING 重新建任务。
        if (error instanceof UploadTaskRestartError && restarts < MAX_RESTARTS) {
          store.remove(fingerprint.sha256)
          record = null
          resumed = false
          restarts += 1
          continue
        }
        // 400/内容冲突说明本地记录已无恢复价值，清理以免下次继续携带坏状态。
        if (error instanceof ApiError && error.status === 400) {
          store.remove(fingerprint.sha256)
        }
        if (isFileConflict(error)) {
          store.remove(fingerprint.sha256)
        }
        // 暂停/取消导致的 AbortSignal 统一映射为 UploadAbortedError，会话据此展示 PAUSED。
        if (signal?.aborted) {
          throw new UploadAbortedError()
        }
        throw error
      }
    }
  }

  /**
   * 取消一个本地记录对应的上传任务。
   *
   * <p>MERGING 状态禁止取消，与服务端限制一致；INIT_PENDING 下如果服务端任务已创建而响应丢失，
   * 先用原幂等键重查明细，确保能拿到 uploadId 再调用 DELETE abort，而不是只删本地记录留下孤儿任务。
   * 服务端已不存在或发生内容冲突时视为已无可取消任务；只有确认清理后才删除本地记录。</p>
   */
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
        // 重新使用原幂等键初始化，不会创建第二个任务；目的是恢复丢失响应中的 uploadId。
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
        // 服务端 abort 可能在合并刚开始时返回 merge-in-progress，此处转换成页面可理解的提示。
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

  /** 调用 EP-046，传入持久化在断点记录中的原始幂等键与完整指纹。 */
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

  /**
   * 继续一个已经初始化过的上传任务。
   *
   * 循环以服务端 GET progress 为起点：拿到缺失分片后只传缺口，全部完成后生成/复用
   * mergeIdempotencyKey 并触发合并；MERGING 时轮询直到 COMPLETED/FAILED 或可恢复变化。
   * 状态持续变化最多执行 MAX_RECOVERY_LOOPS 轮，避免竞态导致无限循环。
   */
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
      // 缺少 uploadId 的本地记录无法恢复，触发上层清理并重新初始化一次。
      if (!record.uploadId) {
        throw new UploadTaskRestartError()
      }

      let progress: UploadProgressResponse
      try {
        // 不依赖本地“可能已经传完”的推测，服务端 missing_chunks 才是断点续传权威。
        progress = await this.api.getUploadProgress(record.uploadId, input.signal)
      } catch (error) {
        if (isAborted(error, input.signal)) throw new UploadAbortedError()
        if (isTaskMissing(error)) throw new UploadTaskRestartError()
        throw error
      }
      reportProgressFromTask(progress, resumed, report)
      // 每次拿到服务端进度都回写本地记录，页面刷新后可继续从最新状态恢复。
      record = this.applyProgress(record, progress)
      store.write(record)

      if (progress.status === 'FAILED') {
        throw new UploadTaskRestartError()
      }
      if (progress.status === 'COMPLETED') {
        return this.completeFinishedTask(store, record, input, resumed, report)
      }
      if (progress.status === 'MERGING') {
        // 合并已由其他请求/标签页触发时不再重复 merge，只等待任务收敛后重新进入循环。
        await this.waitUntilMergeSettles(progress, resumed, report, input.signal)
        continue
      }

      try {
        // 分片上传只使用 missing_chunks；已存在且摘要通过服务端复核的分片绝不重复覆盖。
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
          // 状态变化等可恢复错误回到循环顶部重新查询服务端，不直接把旧 missing 列表当真相。
          continue
        }
        throw error
      }

      // 合并幂等键必须在发出 EP-049 前生成并持久化，保证响应丢失或刷新后重试得到同一结果。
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
        // 合并请求可能同步返回 file_id，也可能只返回 MERGING；后端 I/O 较慢时由下面的轮询接管。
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
          // 幂等锁/状态变化/网络抖动时不重复创建新任务，改为轮询服务端最终进度。
          await this.waitUntilMergeSettles(progress, resumed, report, input.signal, true)
          continue
        }
        if (action === 'RETRY_CHUNKS') {
          // 服务端明确返回 invalid/missing chunks 时只重传这些分片，然后回到服务端重新校验。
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
        // 服务端已完成合并时直接保存终态记录并返回，不再发起额外轮询。
        return this.markCompleted(
          store,
          record,
          merged.file_id,
          resumed,
          false,
          report,
        )
      }
      // 响应只含 MERGING 或空 file_id 时持续查询，直到状态离开 MERGING 或达到轮询上限。
      await this.waitUntilMergeSettles(progress, resumed, report, input.signal)
    }

    throw new Error('上传状态持续变化，请稍后继续上传')
  }

  /**
   * 并发上传指定分片序号。
   *
   * 默认 3 个 worker 共享一个队列和 cursor；每个 worker 只消费一个序号，因此不会重复上传
   * 同一片。每个 worker 内部使用独立 AbortController；任一分片发生不可恢复错误会 abort 其他 worker，
   * 但 finally 仍等待所有 worker 退出，最后优先抛出用户取消或第一失败原因。
   */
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

    // 去重并升序排序，确定性队列便于测试；服务端允许任意顺序到达分片。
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
        // JavaScript 单线程让 cursor 自增天然互斥，每个序号只会分给一个 worker。
        const queueIndex = cursor
        cursor += 1
        if (queueIndex >= queue.length) return
        const chunkIndex = queue[queueIndex]
        const start = chunkIndex * chunkSize
        // 末片通过 Math.min 截到文件真实长度；总大小必须 > 0，不会生成空末片。
        const end = Math.min(start + chunkSize, input.file.size)
        const chunk = input.file.slice(start, end)

        try {
          // 每片独立摘要，服务端既校验 X-Chunk-SHA256，也会在合并前重新读取对象核对。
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
          // 保留“第一个根因”，后续因 abort 产生的错误不能覆盖它。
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
      // 无论正常完成还是失败都要解除父 signal 监听，防止上传会话长期持有回调引用。
      input.signal?.removeEventListener('abort', abortFromParent)
    }
    if (input.signal?.aborted) throw new UploadAbortedError()
    if (firstFailure) throw firstFailure
  }

  /**
   * 带有限重试的分片上传。
   *
   * 404/过期需要重建任务，409/状态变化需要重新查询服务端，网络/5xx/422 才按退避重新上传当前片；
   * 用户取消立即抛出 UploadAbortedError，不会在退避中继续重试。
   */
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
        // 退避上限 2 秒，避免三个 worker 同时失败后集中冲击服务端。
        await this.sleep(Math.min(500 * attempt, 2_000), signal)
      }
    }
  }

  /**
   * 轮询合并任务直到状态离开 MERGING。
   *
   * immediate=true 时第一轮不等待，适用于 merge 请求刚返回、任务可能已完成的场景；之后按
   * pollInterval 轮询。超出上限抛 UploadStillMergingError，本地断点和 mergeIdempotencyKey 保留，
   * 用户可以稍后继续。
   */
  private async waitUntilMergeSettles(
    initial: UploadProgressResponse,
    resumed: boolean,
    report: ReturnType<typeof createProgressReporter>,
    signal?: AbortSignal,
    immediate = false,
  ): Promise<UploadProgressResponse> {
    for (let attempt = 0; attempt < this.maxMergePolls; attempt += 1) {
      // 第一次 immediate 查询可直接进行；其余轮次先等待，避免紧循环压数据库和 HTTP 接口。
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
      // 一旦状态不是 MERGING，交回 continueTask 做 COMPLETED/FAILED/UPLOADING 分支。
      if (progress.status !== 'MERGING') {
        return progress
      }
    }
    throw new UploadStillMergingError()
  }

  /**
   * 复验本地“已完成”记录。
   *
   * 文件可能已在其他设备被删除，因此不能仅凭本地 fileId 向业务层报告完成。
   * 使用一个全新的幂等键调用 EP-046：服务端若仍存在会返回 already_exists；若已软删除则创建新任务。
   * 新幂等键同样必须在请求前以 INIT_PENDING 持久化，防止响应丢失后无法安全重试。
   */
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

  /** 保存 COMPLETED 记录、报告 100% 并返回业务结果；completed 记录只用于提示，下次仍会向服务端复核。 */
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

  /** 将服务端进度写回本地记录，状态枚举映射见 taskStatusToResumeState。 */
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

  /**
   * 创建新的 INIT_PENDING 断点记录。
   *
   * initIdempotencyKey 在写记录前生成，确保第一次初始化请求无论成功/超时都可在后续使用同一个 key。
   */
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

  /** 使用注入的 now() 生成 ISO 时间，便于测试和浏览器时间偏差控制。 */
  private timestamp(): string {
    return new Date(this.now()).toISOString()
  }
}

/** 应用共用的协调器单例；每次 upload 都从输入创建独立 store/report，不会把两个文件的状态混在一起。 */
export const defaultFileUploadCoordinator = new FileUploadCoordinator()

/** 把已校验指纹映射为 EP-046 请求体；chunk_size 也是幂等指纹的一部分。 */
function initPayload(fingerprint: UploadFileFingerprint): UploadInitRequest {
  return {
    file_name: fingerprint.fileName,
    total_size: fingerprint.totalSize,
    sha256: fingerprint.sha256,
    chunk_size: fingerprint.chunkSize,
  }
}

/** 把服务端进度映射为统一 UI 进度阶段，并维持摘要/初始化/上传/合并的固定百分比区间。 */
function reportProgressFromTask(
  progress: UploadProgressResponse,
  resumed: boolean,
  report: ReturnType<typeof createProgressReporter>,
): void {
  // MERGING 固定显示 90%，直到服务端返回 COMPLETED；具体合并内部进度对客户端不可见。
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
  // COMPLETED 表示服务器已确认最终 file 行，不再展示“正在完成”的不确定状态。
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
  // 分片阶段占 20%～88%；只对 total_chunks>0 计算比例，未知分片数时停在上传起点。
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

/**
 * 创建进度节流器。
 *
 * 进度值先四舍五入并夹在 0～100；相邻回调若百分比未变化则跳过，避免同百分比重复触发 Vue 渲染。
 * 百分比只是展示值，真正的任务状态和缺失分片由服务端返回决定。
 */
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

/** 把后端任务状态缩窄为本地断点状态；未知状态按 UPLOADING 处理，服务端后续 poll 会纠正。 */
function taskStatusToResumeState(status: UploadTaskStatus): UploadResumeState {
  if (status === 'COMPLETED') return 'COMPLETED'
  if (status === 'MERGING') return 'MERGING'
  if (status === 'FAILED') return 'FAILED'
  return 'UPLOADING'
}

/** 把 0～100 的局部进度线性映射到全局百分比区间，例如摘要 0～100 -> 0～15。 */
function scalePercent(percent: number, start: number, end: number): number {
  return start + ((Math.max(0, Math.min(100, percent)) / 100) * (end - start))
}

/**
 * 计算单片摘要。
 *
 * 单片最大 5 MiB，当前实现可使用 Web Crypto 一次读取该 Blob；整文件摘要仍使用 Worker 增量算法，
 * 避免把 5 GiB 文件整体加载到主线程。返回值统一为 64 位小写十六进制。
 */
async function sha256Blob(blob: Blob): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', await blob.arrayBuffer())
  return [...new Uint8Array(digest)]
    .map((value) => value.toString(16).padStart(2, '0'))
    .join('')
}

/** 合并失败后的客户端动作分类，决定是清理、重启、轮询还是交由上层报错。 */
type MergeFailureAction =
  | 'ABORT'
  | 'CONFLICT'
  | 'RESTART'
  | 'POLL'
  | 'RETRY_CHUNKS'
  | 'THROW'

/**
 * 把合并 API 错误归类为恢复动作。
 *
 * 例如 upload-state-changed 意味着另一进程推进了任务，应轮询而不是重试同一合并请求；
 * invalid/missing chunk 错误应只重传指定分片；文件摘要不符或任务过期则需要重建任务。
 */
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

/**
 * 把单个分片错误归类为：重试当前片、回到服务端重新读取进度、重建任务，或直接抛出。
 */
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

/**
 * 从服务端结构化错误中提取应重传的分片序号。
 *
 * 兼容 retryChunks、invalidChunks、missingChunks 三个字段并去重排序；字段缺失或格式非法时不猜，
 * 返回空数组让调用方继续按普通错误/进度查询处理。
 */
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

/** 读取 ApiError.details.reason，服务端以稳定 reason 驱动前后端状态机分支。 */
function errorReason(error: ApiError): string | null {
  if (!isObject(error.details)) return null
  return typeof error.details.reason === 'string' ? error.details.reason : null
}

/** 识别跨用户/内容冲突，避免把“相同内容已属于别人”当网络错误重试。 */
function isFileConflict(error: unknown): boolean {
  return error instanceof ApiError
    && errorReason(error) === 'file-content-conflict'
}

/** 404 表示服务端任务已不存在或已清理，需要重建上传任务。 */
function isTaskMissing(error: unknown): boolean {
  return error instanceof ApiError && error.status === 404
}

/**
 * 判断异常是否由用户暂停/取消引起。
 *
 * 同时兼容 AbortSignal 已标记、领域 UploadAbortedError 和浏览器 fetch 抛出的 DOMException AbortError。
 */
function isAborted(error: unknown, signal?: AbortSignal): boolean {
  return Boolean(signal?.aborted)
    || error instanceof UploadAbortedError
    || (error instanceof DOMException && error.name === 'AbortError')
}

/** 过滤数组和 null，只接受普通对象；用于解析后端 details 和本地记录。 */
function isObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value)
}

/** 已触发 AbortSignal 时抛统一的 UploadAbortedError，确保调用栈能识别为可恢复暂停。 */
function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new UploadAbortedError()
  }
}

/**
 * 可取消的等待函数。
 *
 * 等待分片退避或合并轮询时，如果用户暂停/取消，会立即清除 timer 并 reject，
 * 不依赖 setTimeout 自然到期后才响应取消。
 */
async function abortableSleep(delayMs: number, signal?: AbortSignal): Promise<void> {
  // 先检查已取消状态，避免创建一个永远等不到 abort 事件的睡眠。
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

/** 内部可恢复信号：分片状态已变化，回到 continueTask 顶部重新 GET 进度。 */
class UploadRecoverableError extends Error {}

/** 内部重启信号：任务过期/不存在/摘要失效，清理本地记录并最多重启一次。 */
class UploadTaskRestartError extends Error {}
