import {
  UploadAbortedError,
  UploadStillMergingError,
  type FileUploadInput,
  type FileUploadProgress,
  type FileUploadResult,
} from './contracts'
import {
  defaultFileUploadCoordinator,
  type FileUploadCancelInput,
  type FileUploadCoordinator,
} from './fileUploadCoordinator'

/**
 * 单个上传会话对页面暴露的状态。
 *
 * PREPARING/RECOVERING/UPLOADING/MERGING/COMPLETING 是活动态；IDLE 是未开始；PAUSED 保留
 * 本地断点可继续；ERROR 允许重试或取消；COMPLETED/CANCELLED 是终态，不能再次 start。
 * CANCELLING 是等待网络中止和本地清理完成的过渡态。
 */
export type FileUploadSessionStatus =
  | 'IDLE'
  | 'PREPARING'
  | 'RECOVERING'
  | 'UPLOADING'
  | 'MERGING'
  | 'COMPLETING'
  | 'CANCELLING'
  | 'PAUSED'
  | 'COMPLETED'
  | 'ERROR'
  | 'CANCELLED'

/**
 * 会话快照必须完全可复制，页面用不可变快照驱动按钮状态和进度条。
 *
 * can* 字段由会话统一计算，避免组件自己根据 status 猜按钮是否可用；fileSize/fileName 用于
 * 上传状态组件展示，error 保存最近一次可重试错误。
 */
export interface FileUploadSessionSnapshot {
  /** 当前会话 UI 状态，终态 COMPLETED/CANCELLED 不允许重新开始。 */
  status: FileUploadSessionStatus
  /** 0～100 的整体上传进度。 */
  percent: number
  /** 已上传分片数；初始化前为 0。 */
  uploadedChunks: number
  /** 总分片数；初始化前为 0。 */
  totalChunks: number
  /** 当前尝试是否恢复已有任务。 */
  resumed: boolean
  /** 文件展示名，只用于上传状态组件。 */
  fileName: string
  /** 文件字节数，用于辅助展示和调试。 */
  fileSize: number
  /** 最近一次失败原因；PAUSED/活动态通常为 null。 */
  error: unknown
  /** 是否允许暂停：只在当前存在可中断的活跃上传任务时为 true。 */
  canPause: boolean
  /** 是否允许继续：PAUSED 或可重试 ERROR 时为 true。 */
  canResume: boolean
  /** 是否允许取消：非终态且不在 MERGING/COMPLETING 时为 true。 */
  canCancel: boolean
}

/** 创建会话所需输入；coordinator 可注入，便于组件测试不依赖真实网络。 */
export interface FileUploadSessionInput {
  file: File
  userId: string
  coordinator?: Pick<FileUploadCoordinator, 'upload' | 'cancel'>
}

/** 订阅者每次收到新的浅拷贝快照；组件通过它同步 UI。 */
export type FileUploadSessionListener = (
  snapshot: FileUploadSessionSnapshot,
) => void

/**
 * 单个文件在一次页面容器中的上传会话。
 *
 * <p>该对象不保存服务端状态，只负责把协调器的阶段映射为可展示状态、合并进度/哈希回调、
 * 处理暂停/继续/取消的用户意图，并把同一任务的多次 start 复用为同一个 activeTask。
 * 真正断点记录、幂等键和分片重试仍在 FileUploadCoordinator 中。</p>
 *
 * <p>pause 只中止当前网络请求并保留本地记录；cancel 在暂停后还会删除断点记录并在后端已创建
 * 任务时调用 abort。MERGING/COMPLETING 阶段禁止取消，与服务端“取消不能破坏正在合并的分片”一致。</p>
 */
export class FileUploadSession {
  /** 本次会话绑定的不可变文件引用；暂停/继续始终操作同一个文件对象。 */
  readonly file: File
  /** 断点隔离所需的当前用户 ID。 */
  readonly userId: string

  /** 可注入的协调器；组件测试可替换，生产使用全局默认实例。 */
  private readonly coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'>
  /** 页面状态订阅者集合；取消订阅后不再接收快照。 */
  private readonly listeners = new Set<FileUploadSessionListener>()
  /** 当前尝试的取消控制器；pause/cancel 通过它终止网络和摘要 Worker。 */
  private controller: AbortController | null = null
  /** 当前正在执行的 upload Promise；重复 start 会复用，避免同一文件并发上传两遍。 */
  private activeTask: Promise<FileUploadResult> | null = null
  /** 用户是否请求暂停，用于把 Abort 错误映射为 PAUSED 而不是 ERROR。 */
  private pauseRequested = false
  /** 用户是否请求取消，用于中止后进入 CANCELLING 并触发服务端清理。 */
  private cancelRequested = false
  /** 已计算摘要；从暂停恢复时传给协调器跳过重复哈希。 */
  private sha256: string | null = null
  /** 对外快照的当前值，所有状态变化都通过 update 原子替换。 */
  private state: FileUploadSessionSnapshot

  /** 初始化 IDLE 快照；此时不创建 AbortController，也不生成任何幂等键。 */
  constructor(input: FileUploadSessionInput) {
    this.file = input.file
    this.userId = input.userId
    this.coordinator = input.coordinator ?? defaultFileUploadCoordinator
    this.state = {
      status: 'IDLE',
      percent: 0,
      uploadedChunks: 0,
      totalChunks: 0,
      resumed: false,
      fileName: input.file.name,
      fileSize: input.file.size,
      error: null,
      canPause: false,
      canResume: false,
      canCancel: false,
    }
  }

  /** 返回快照副本，防止调用方直接修改会话内部状态。 */
  get snapshot(): FileUploadSessionSnapshot {
    return { ...this.state }
  }

  /** 订阅状态变化；注册时立即推送当前快照，返回取消订阅函数。 */
  subscribe(listener: FileUploadSessionListener): () => void {
    this.listeners.add(listener)
    listener(this.snapshot)
    return () => {
      this.listeners.delete(listener)
    }
  }

  /**
   * 开始或继续上传。
   *
   * activeTask 存在时直接复用它，保证重复点击“开始/继续”不会并发创建两个协调器任务；
   * 终态不允许重启。新的 AbortController 只属于本次尝试，暂停或取消时会中止。
   */
  start(): Promise<FileUploadResult> {
    if (this.activeTask) {
      return this.activeTask
    }
    if (this.state.status === 'COMPLETED' || this.state.status === 'CANCELLED') {
      return Promise.reject(new Error('当前上传会话已结束，请重新选择文件'))
    }

    this.pauseRequested = false
    this.cancelRequested = false
    this.controller = new AbortController()
    this.update({
      status: this.sha256 ? 'RECOVERING' : 'PREPARING',
      error: null,
      canPause: true,
      canResume: false,
      canCancel: true,
    })

    const input: FileUploadInput = {
      file: this.file,
      userId: this.userId,
      signal: this.controller.signal,
      knownSha256: this.sha256 ?? undefined,
      // 记录已算出的摘要，暂停后继续时不必重新扫描整个大文件。
      onHashReady: (sha256) => {
        this.sha256 = sha256
      },
      onProgress: (progress) => this.applyProgress(progress),
    }

    const task = this.coordinator.upload(input).then(
      (result) => {
        this.activeTask = null
        this.update({
          status: 'COMPLETED',
          percent: 100,
          uploadedChunks: this.state.totalChunks,
          resumed: result.resumed,
          error: null,
          canPause: false,
          canResume: false,
          canCancel: false,
        })
        return result
      },
      (error: unknown) => {
        this.activeTask = null
        // pauseRequested 时的 AbortError 是预期暂停，不展示为错误；其他场景进入可重试 ERROR。
        if (this.cancelRequested) {
          this.update({
            status: 'CANCELLING',
            error: null,
            canPause: false,
            canResume: false,
            canCancel: false,
          })
        } else if (this.pauseRequested && error instanceof UploadAbortedError) {
          this.update({
            status: 'PAUSED',
            error: null,
            canPause: false,
            canResume: true,
            canCancel: true,
          })
        } else {
          this.update({
            status: 'ERROR',
            error,
            canPause: false,
            canResume: true,
            canCancel: true,
          })
        }
        throw error
      },
    )
    this.activeTask = task
    return task
  }

  /** 继续上传复用同一个 FileUploadSession 文件对象和已算好的摘要。 */
  resume(): Promise<FileUploadResult> {
    return this.start()
  }

  /**
   * 暂停上传。
   *
   * 先标记 pauseRequested，再 abort 当前网络/Worker；本地断点记录由协调器保留，页面立即显示 PAUSED。
   */
  pause(): void {
    if (!this.state.canPause) return
    this.pauseRequested = true
    this.controller?.abort()
    this.update({
      status: 'PAUSED',
      error: null,
      canPause: false,
      canResume: true,
      canCancel: true,
    })
  }

  /**
   * 取消上传。
   *
   * MERGING/COMPLETING 期间抛出 UploadStillMergingError，提示稍后继续；否则 abort 正在运行的
   * coordinator，等待其结束后调用 coordinator.cancel 删除后端任务和本地记录。清理失败则恢复
   * 到可重试 ERROR，不宣称取消成功。
   */
  async cancel(): Promise<void> {
    if (this.state.status === 'MERGING' || this.state.status === 'COMPLETING') {
      throw new UploadStillMergingError('文件正在完成上传，暂时不能取消')
    }
    if (!this.state.canCancel) return

    this.cancelRequested = true
    this.update({
      status: 'CANCELLING',
      error: null,
      canPause: false,
      canResume: false,
      canCancel: false,
    })
    this.controller?.abort()
    try {
      await this.activeTask
    } catch {
      // 主动取消产生的网络终止不作为失败展示。
    }
    if (this.sha256) {
      const input: FileUploadCancelInput = {
        userId: this.userId,
        sha256: this.sha256,
      }
      try {
        await this.coordinator.cancel(input)
      } catch (error) {
        this.cancelRequested = false
        this.update({
          status: 'ERROR',
          error,
          canPause: false,
          canResume: true,
          canCancel: true,
        })
        throw error
      }
    }
    this.update({
      status: 'CANCELLED',
      error: null,
      canPause: false,
      canResume: false,
      canCancel: false,
    })
  }

  /**
   * 把协调器细粒度进度映射到会话快照。
   *
   * 用户已请求暂停/取消时丢弃随后到达的进度，避免 UI 从 PAUSED/CANCELLING 又跳回 UPLOADING。
   * 按钮可用性也集中在这里计算，组件不需要理解每个 phase 的细节。
   */
  private applyProgress(progress: FileUploadProgress): void {
    if (this.cancelRequested || this.pauseRequested) return
    const status = progressStatus(progress)
    this.update({
      status,
      percent: progress.percent,
      uploadedChunks: progress.uploadedChunks,
      totalChunks: progress.totalChunks,
      resumed: progress.resumed,
      error: null,
      canPause: status === 'PREPARING'
        || status === 'RECOVERING'
        || status === 'UPLOADING',
      canResume: false,
      canCancel: status !== 'MERGING' && status !== 'COMPLETING',
    })
  }

  /** 写入补丁、生成新快照并通知所有订阅者；状态对象始终替换而不是原地修改。 */
  private update(patch: Partial<FileUploadSessionSnapshot>): void {
    this.state = { ...this.state, ...patch }
    const snapshot = this.snapshot
    for (const listener of this.listeners) {
      listener(snapshot)
    }
  }
}

/** coordinator phase 到 UI status 的纯函数映射；HASHING/INITIALIZING 都归入 PREPARING。 */
function progressStatus(progress: FileUploadProgress): FileUploadSessionStatus {
  if (progress.phase === 'HASHING' || progress.phase === 'INITIALIZING') {
    return 'PREPARING'
  }
  if (progress.phase === 'RECOVERING') return 'RECOVERING'
  if (progress.phase === 'UPLOADING') return 'UPLOADING'
  if (progress.phase === 'MERGING') return 'MERGING'
  if (progress.phase === 'COMPLETING') return 'COMPLETING'
  return 'COMPLETED'
}
