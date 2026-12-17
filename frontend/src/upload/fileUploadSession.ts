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

export interface FileUploadSessionSnapshot {
  status: FileUploadSessionStatus
  percent: number
  uploadedChunks: number
  totalChunks: number
  resumed: boolean
  fileName: string
  fileSize: number
  error: unknown
  canPause: boolean
  canResume: boolean
  canCancel: boolean
}

export interface FileUploadSessionInput {
  file: File
  userId: string
  coordinator?: Pick<FileUploadCoordinator, 'upload' | 'cancel'>
}

export type FileUploadSessionListener = (
  snapshot: FileUploadSessionSnapshot,
) => void

export class FileUploadSession {
  readonly file: File
  readonly userId: string

  private readonly coordinator: Pick<FileUploadCoordinator, 'upload' | 'cancel'>
  private readonly listeners = new Set<FileUploadSessionListener>()
  private controller: AbortController | null = null
  private activeTask: Promise<FileUploadResult> | null = null
  private pauseRequested = false
  private cancelRequested = false
  private sha256: string | null = null
  private state: FileUploadSessionSnapshot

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

  get snapshot(): FileUploadSessionSnapshot {
    return { ...this.state }
  }

  subscribe(listener: FileUploadSessionListener): () => void {
    this.listeners.add(listener)
    listener(this.snapshot)
    return () => {
      this.listeners.delete(listener)
    }
  }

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

  resume(): Promise<FileUploadResult> {
    return this.start()
  }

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

  private update(patch: Partial<FileUploadSessionSnapshot>): void {
    this.state = { ...this.state, ...patch }
    const snapshot = this.snapshot
    for (const listener of this.listeners) {
      listener(snapshot)
    }
  }
}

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
