import { createSHA256 } from 'hash-wasm'
import { UploadAbortedError } from './uploadAbortedError'

/**
 * 本地摘要计算每次读取的窗口大小（8 MiB）。
 *
 * 分窗口读取可以让浏览器在计算大文件摘要时持续处理取消信号并更新进度，不一次性占用整文件
 * 的 ArrayBuffer；该大小与上传分片大小保持接近，但不强制相同。
 */
export const HASH_READ_SIZE = 8 * 1024 * 1024

/** 增量摘要的参数，readSize 主要用于测试和不同设备的内存/速度折中。 */
export interface IncrementalSha256Options {
  signal?: AbortSignal
  onProgress?: (percent: number) => void
  readSize?: number
}

/**
 * 按固定窗口增量读取文件并计算 SHA-256。
 *
 * `hash-wasm` 在同一 hasher 实例上更新每个窗口；在窗口读取前后都检查 AbortSignal，
 * 因此用户暂停后不会继续读取下一块，也不会把半块内容误当完成摘要。函数既供 Web Worker 使用，
 * 也可在 Node 单元测试中直接运行，从而避免依赖浏览器专用 API。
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
    // 每轮读取前先检查取消，避免暂停后仍触发一次大块 slice/arrayBuffer。
    throwIfAborted(options.signal)
    const end = Math.min(offset + readSize, blob.size)
    const bytes = new Uint8Array(await blob.slice(offset, end).arrayBuffer())
    // await 期间用户可能点了暂停，读取完成后必须再次检查再喂给 hasher。
    throwIfAborted(options.signal)
    hasher.update(bytes)
    offset = end
    options.onProgress?.(Math.floor((offset / blob.size) * 100))
  }

  if (blob.size === 0) {
    // 空文件不会进入 while，也需要显式报告 100% 进度。
    options.onProgress?.(100)
  }
  return hasher.digest('hex')
}

/** 统一把浏览器 AbortSignal 的中断转换成上传领域异常。 */
function throwIfAborted(signal?: AbortSignal): void {
  if (signal?.aborted) {
    throw new UploadAbortedError()
  }
}
