import { createSHA256 } from 'hash-wasm'
import { UploadAbortedError } from './uploadAbortedError'

export const HASH_READ_SIZE = 8 * 1024 * 1024

export interface IncrementalSha256Options {
  signal?: AbortSignal
  onProgress?: (percent: number) => void
  readSize?: number
}

/**
 * 按固定窗口增量读取文件并计算 SHA-256。
 * 该函数既供 Web Worker 使用，也可在 Node 单元测试中直接运行。
 */
export async function incrementalSha256(
  blob: Blob,
  options: IncrementalSha256Options = {},
): Promise<string> {
  const readSize = Math.max(1, options.readSize ?? HASH_READ_SIZE)
  const hasher = await createSHA256()
  hasher.init()
  options.onProgress?.(0)

  let offset = 0
  while (offset < blob.size) {
    throwIfAborted(options.signal)
    const end = Math.min(offset + readSize, blob.size)
    const bytes = new Uint8Array(await blob.slice(offset, end).arrayBuffer())
    throwIfAborted(options.signal)
    hasher.update(bytes)
    offset = end
    options.onProgress?.(Math.floor((offset / blob.size) * 100))
  }

  if (blob.size === 0) {
    options.onProgress?.(100)
  }
  return hasher.digest('hex')
}

function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new UploadAbortedError()
  }
}
