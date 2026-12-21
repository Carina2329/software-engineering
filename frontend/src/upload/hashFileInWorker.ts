import { UploadAbortedError } from './uploadAbortedError'
import type { HashWorkerResponse } from './sha256.worker'

/**
 * Web Worker 的最小接口。
 *
 * 只声明协调器真正使用的方法，便于单元测试传入 fake worker；生产环境由浏览器原生 Worker 实现。
 */
export interface HashWorkerLike {
  postMessage(message: unknown): void
  terminate(): void
  onmessage: ((event: MessageEvent<HashWorkerResponse>) => void) | null
  onerror: ((event: { message?: string }) => void) | null
}

/** 计算文件摘要的选项；workerFactory 仅用于测试替换浏览器 Worker。 */
export interface HashFileOptions {
  signal?: AbortSignal
  onProgress?: (percent: number) => void
  workerFactory?: () => HashWorkerLike
}

/**
 * 在独立 Web Worker 中计算文件 SHA-256。
 *
 * 大文件摘要计算可能持续数秒到数十秒，放到 Worker 可以避免阻塞主线程的输入、进度条和取消按钮。
 * 每个请求生成唯一 requestId，worker 返回的 progress/complete/error 只有 id 匹配时才处理；
 * 无论成功、失败还是取消，cleanup 都会移除监听并 terminate worker，防止泄漏。
 */
export function hashFileInWorker(
  file: File,
  options: HashFileOptions = {},
): Promise<string> {
  // 调用前已取消时不再创建 Worker，直接以统一领域异常拒绝。
  if (options.signal?.aborted) {
    return Promise.reject(new UploadAbortedError())
  }

  const worker = options.workerFactory?.() ?? createHashWorker()
  const requestId = crypto.randomUUID()

  return new Promise<string>((resolve, reject) => {
    // settled 防止 Worker 同时发出 message 和 error 时重复 resolve/reject，并确保 cleanup 只执行一次。
    let settled = false

    const cleanup = (): void => {
      // 清理必须同时覆盖 AbortSignal、worker 回调和 worker 线程本身。
      options.signal?.removeEventListener('abort', onAbort)
      worker.onmessage = null
      worker.onerror = null
      worker.terminate()
    }
    const succeed = (sha256: string): void => {
      if (settled) return
      settled = true
      cleanup()
      resolve(sha256)
    }
    const fail = (error: Error): void => {
      if (settled) return
      settled = true
      cleanup()
      reject(error)
    }
    // Abort 是用户可见的“暂停”，与系统计算失败分开处理。
    const onAbort = (): void => {
      fail(new UploadAbortedError())
    }

    options.signal?.addEventListener('abort', onAbort, { once: true })
    worker.onmessage = (event) => {
      const message = event.data
      // Worker 可能收到旧消息，requestId 不匹配时必须忽略，避免串到当前上传会话。
      if (message.id !== requestId) return
      if (message.type === 'progress') {
        options.onProgress?.(message.percent)
        return
      }
      if (message.type === 'complete') {
        succeed(message.sha256)
        return
      }
      fail(new Error(message.message || '计算文件摘要失败'))
    }
    worker.onerror = (event) => {
      fail(new Error(event.message || '计算文件摘要失败'))
    }

    try {
      // postMessage 传 File 引用而非文件字节，浏览器使用结构化克隆，避免主线程复制整个文件。
      worker.postMessage({ id: requestId, file })
    } catch (error) {
      fail(error instanceof Error ? error : new Error('计算文件摘要失败'))
    }
  })
}

/** 创建 Vite 识别的模块 Worker；URL 形式让打包器生成独立 worker 文件。 */
function createHashWorker(): HashWorkerLike {
  const worker = new Worker(new URL('./sha256.worker.ts', import.meta.url), {
    type: 'module',
  })
  return worker as unknown as HashWorkerLike
}
