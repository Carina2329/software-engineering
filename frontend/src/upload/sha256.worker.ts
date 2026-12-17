import { incrementalSha256 } from './incrementalSha256'

interface HashWorkerRequest {
  id: string
  file: File
}

export type HashWorkerResponse =
  | { id: string; type: 'progress'; percent: number }
  | { id: string; type: 'complete'; sha256: string }
  | { id: string; type: 'error'; message: string }

interface WorkerScope {
  onmessage: ((event: MessageEvent<HashWorkerRequest>) => void) | null
  postMessage(message: HashWorkerResponse): void
}

const scope = globalThis as unknown as WorkerScope

scope.onmessage = (event) => {
  const { id, file } = event.data
  void incrementalSha256(file, {
    onProgress: (percent) => {
      scope.postMessage({ id, type: 'progress', percent })
    },
  }).then(
    (sha256) => {
      scope.postMessage({ id, type: 'complete', sha256 })
    },
    (error: unknown) => {
      scope.postMessage({
        id,
        type: 'error',
        message: error instanceof Error ? error.message : '计算文件摘要失败',
      })
    },
  )
}
