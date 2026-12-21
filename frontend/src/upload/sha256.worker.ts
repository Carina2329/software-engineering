import { incrementalSha256 } from './incrementalSha256'

/** 主线程发给 Worker 的请求；id 用于把异步响应与对应上传会话匹配。 */
interface HashWorkerRequest {
  id: string
  file: File
}

/**
 * Worker 回传的三类消息：
 * - progress：当前摘要进度百分比；
 * - complete：最终 64 位小写十六进制 SHA-256；
 * - error：受控错误文本，不包含原始文件内容。
 */
export type HashWorkerResponse =
  | { id: string; type: 'progress'; percent: number }
  | { id: string; type: 'complete'; sha256: string }
  | { id: string; type: 'error'; message: string }

/** Worker 中只用到 onmessage/postMessage，使用最小接口，便于跨环境类型检查。 */
interface WorkerScope {
  onmessage: ((event: MessageEvent<HashWorkerRequest>) => void) | null
  postMessage(message: HashWorkerResponse): void
}

/**
 * 将全局 Worker 作用域收窄到本协议需要的字段。
 *
 * 该模块在 Worker 线程执行，不能访问 document/window；只通过 postMessage 把阶段消息回传主线程。
 */
const scope = globalThis as unknown as WorkerScope

scope.onmessage = (event) => {
  const { id, file } = event.data
  // 使用 incrementalSha256 而不是一次性 crypto.subtle.digest，避免大文件占用整块内存且支持进度。
  void incrementalSha256(file, {
    onProgress: (percent) => {
      scope.postMessage({ id, type: 'progress', percent })
    },
  }).then(
    (sha256) => {
      scope.postMessage({ id, type: 'complete', sha256 })
    },
    (error: unknown) => {
      // Worker 只回传 Error.message，不把任意异常对象或文件内容结构化克隆回主线程。
      scope.postMessage({
        id,
        type: 'error',
        message: error instanceof Error ? error.message : '计算文件摘要失败',
      })
    },
  )
}
