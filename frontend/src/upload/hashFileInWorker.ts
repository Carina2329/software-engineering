import { UploadAbortedError } from './uploadAbortedError'
import type { HashWorkerResponse } from './sha256.worker'

export interface HashWorkerLike {
  postMessage(message: unknown): void
  terminate(): void
  onmessage: ((event: MessageEvent<HashWorkerResponse>) => void) | null
  onerror: ((event: { message?: string }) => void) | null
}

export interface HashFileOptions {
  signal?: AbortSignal
  onProgress?: (percent: number) => void
  workerFactory?: () => HashWorkerLike
}

export function hashFileInWorker(
  file: File,
  options: HashFileOptions = {},
): Promise<string> {
  if (options.signal?.aborted) {
    return Promise.reject(new UploadAbortedError())
  }

  const worker = options.workerFactory?.() ?? createHashWorker()
  const requestId = crypto.randomUUID()

  return new Promise<string>((resolve, reject) => {
    let settled = false

    const cleanup = (): void => {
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
    const onAbort = (): void => {
      fail(new UploadAbortedError())
    }

    options.signal?.addEventListener('abort', onAbort, { once: true })
    worker.onmessage = (event) => {
      const message = event.data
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
      worker.postMessage({ id: requestId, file })
    } catch (error) {
      fail(error instanceof Error ? error : new Error('计算文件摘要失败'))
    }
  })
}

function createHashWorker(): HashWorkerLike {
  const worker = new Worker(new URL('./sha256.worker.ts', import.meta.url), {
    type: 'module',
  })
  return worker as unknown as HashWorkerLike
}
