import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '../../src/api/request'
import { getWorkErrorMessage } from '../../src/api/work'
import type { UploadProgressResponse, UploadTaskStatus } from '../../src/types/work'
import {
  UploadAbortedError,
  UploadStillMergingError,
  type UploadApi,
} from '../../src/upload/contracts'
import {
  DEFAULT_UPLOAD_CHUNK_SIZE,
  FileUploadCoordinator,
  type FileUploadCoordinatorDependencies,
} from '../../src/upload/fileUploadCoordinator'
import {
  UploadResumeStore,
  type UploadResumeRecord,
  type UploadStorage,
} from '../../src/upload/uploadResumeStore'

const USER_ID = 'user-1'
const SHA = 'a'.repeat(64)
const NOW = Date.parse('2026-12-17T04:00:00.000Z')
const FILE_BYTES = new Uint8Array(DEFAULT_UPLOAD_CHUNK_SIZE + 5)

describe('FileUploadCoordinator', () => {
  it('preserves user-facing progress state messages through the shared error mapper', () => {
    expect(getWorkErrorMessage(new UploadAbortedError())).toBe('文件上传已暂停')
    expect(getWorkErrorMessage(new UploadStillMergingError())).toBe(
      '文件仍在处理中，请稍后继续上传',
    )
  })

  it('persists INIT_PENDING before initialization and uploads only missing chunks', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    let pendingBeforeRequest: UploadResumeRecord | null = null
    let mergeStateBeforeRequest: UploadResumeRecord | null = null
    const uploaded: number[] = []
    const mergeKeys: string[] = []

    const api: UploadApi = {
      async initUpload(_payload, key) {
        pendingBeforeRequest = store.read(SHA)
        expect(key).toBe('id-1')
        return {
          upload_id: '10',
          total_chunks: 2,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: false,
          file_id: null,
        }
      },
      async getUploadProgress() {
        return uploadProgress({
          status: 'UPLOADING',
          uploaded_chunks: 1,
          missing_chunks: [1],
        })
      },
      async uploadChunk(_uploadId, chunkIndex) {
        uploaded.push(chunkIndex)
        return {
          upload_id: '10',
          chunk_index: chunkIndex,
          uploaded_chunks: 2,
          missing_chunks: [],
        }
      },
      async mergeUpload(_uploadId, key) {
        mergeStateBeforeRequest = store.read(SHA)
        mergeKeys.push(key)
        return { upload_id: '10', file_id: '88', status: 'COMPLETED' }
      },
      async abortUpload() {},
    }
    const coordinator = createCoordinator(api, () => store, ['id-1', 'id-2'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(pendingBeforeRequest?.state).toBe('INIT_PENDING')
    expect(pendingBeforeRequest?.initIdempotencyKey).toBe('id-1')
    expect(uploaded).toEqual([1])
    expect(mergeStateBeforeRequest?.state).toBe('MERGING')
    expect(mergeStateBeforeRequest?.mergeIdempotencyKey).toBe('id-2')
    expect(mergeKeys).toEqual(['id-2'])
    expect(result).toEqual({ fileId: '88', resumed: false, deduplicated: false })
    expect(store.read(SHA)?.state).toBe('COMPLETED')
  })

  it('reuses the original initialization key after a lost initialization response', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(pendingRecord('paper.pdf', 'original-init-key'))
    const api = baseApi({
      initUpload: async (_payload, key) => {
        expect(key).toBe('original-init-key')
        return {
          upload_id: null,
          total_chunks: 0,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: true,
          file_id: '99',
        }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['must-not-be-used'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result).toEqual({ fileId: '99', resumed: true, deduplicated: true })
    expect(store.read(SHA)?.fileId).toBe('99')
  })

  it('revalidates a locally completed file before trusting its old file id', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write({
      ...taskRecord('old-init-key'),
      state: 'COMPLETED',
      fileId: 'stale-file-id',
    })
    const uploaded: number[] = []
    let lookupRecord: UploadResumeRecord | null = null
    const api = baseApi({
      initUpload: async (_payload, key) => {
        expect(key).toBe('recheck-key')
        lookupRecord = store.read(SHA)
        return {
          upload_id: '20',
          total_chunks: 2,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: false,
          file_id: null,
        }
      },
      getUploadProgress: async () => uploadProgress({
        id: '20',
        status: 'UPLOADING',
        uploaded_chunks: 1,
        missing_chunks: [1],
      }),
      uploadChunk: async (_uploadId, chunkIndex) => {
        uploaded.push(chunkIndex)
        return {
          upload_id: '20',
          chunk_index: chunkIndex,
          uploaded_chunks: 2,
          missing_chunks: [],
        }
      },
      mergeUpload: async () => ({
        upload_id: '20',
        file_id: '107',
        status: 'COMPLETED',
      }),
    })
    const coordinator = createCoordinator(api, () => store, ['recheck-key', 'merge-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('107')
    expect(lookupRecord?.state).toBe('INIT_PENDING')
    expect(lookupRecord?.uploadId).toBeNull()
    expect(lookupRecord?.fileId).toBeNull()
    expect(uploaded).toEqual([1])
    expect(store.read(SHA)?.fileId).toBe('107')
  })

  it('does not reuse an INIT_PENDING key when the selected file fingerprint changed', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(pendingRecord('old-name.pdf', 'old-key'))
    const api = baseApi({
      initUpload: async (_payload, key) => {
        expect(key).toBe('new-key')
        return {
          upload_id: null,
          total_chunks: 0,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: true,
          file_id: '100',
        }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['new-key'])

    const result = await coordinator.upload({
      file: largeFile('renamed.pdf'),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('100')
  })

  it('discards a FAILED task and starts with a new idempotency key', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(taskRecord('failed-old-key'))
    const api = baseApi({
      getUploadProgress: async () => uploadProgress({ status: 'FAILED' }),
      initUpload: async (_payload, key) => {
        expect(key).toBe('fresh-key')
        return {
          upload_id: null,
          total_chunks: 0,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: true,
          file_id: '101',
        }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['fresh-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('101')
    expect(store.read(SHA)?.initIdempotencyKey).toBe('fresh-key')
  })

  it('cancels the persisted backend task and clears the local checkpoint', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(taskRecord('init-key'))
    const aborted: string[] = []
    const api = baseApi({
      abortUpload: async (uploadId) => {
        aborted.push(uploadId)
      },
    })
    const coordinator = createCoordinator(api, () => store, [])

    await coordinator.cancel({ userId: USER_ID, sha256: SHA })

    expect(aborted).toEqual(['10'])
    expect(store.read(SHA)).toBeNull()
  })

  it('does not clear the checkpoint when cancellation races with merging', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write({
      ...taskRecord('init-key'),
      state: 'MERGING',
      mergeIdempotencyKey: 'merge-key',
    })
    let abortCalled = false
    const api = baseApi({
      abortUpload: async () => {
        abortCalled = true
      },
    })
    const coordinator = createCoordinator(api, () => store, [])

    await expect(coordinator.cancel({
      userId: USER_ID,
      sha256: SHA,
    })).rejects.toBeInstanceOf(UploadStillMergingError)

    expect(abortCalled).toBe(false)
    expect(store.read(SHA)?.state).toBe('MERGING')
  })

  it('rebuilds a task after a 404 without replaying the old initialization key', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(taskRecord('stale-init-key'))
    const api = baseApi({
      getUploadProgress: async () => {
        throw new ApiError('资源不存在', {
          status: 404,
          code: 40404,
        })
      },
      initUpload: async (_payload, key) => {
        expect(key).toBe('replacement-key')
        return {
          upload_id: null,
          total_chunks: 0,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: true,
          file_id: '105',
        }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['replacement-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('105')
    expect(store.read(SHA)?.initIdempotencyKey).toBe('replacement-key')
  })

  it('keeps the merge key after a lost merge response and polls until completion', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write({
      ...taskRecord('init-key'),
      mergeIdempotencyKey: 'merge-key-from-before-reload',
    })
    const statuses: UploadTaskStatus[] = [
      'UPLOADING',
      'MERGING',
      'COMPLETED',
      'COMPLETED',
    ]
    const api = baseApi({
      getUploadProgress: async () => {
        const status = statuses.shift() ?? 'COMPLETED'
        return uploadProgress({
          status,
          uploaded_chunks: status === 'COMPLETED' ? 2 : 2,
          missing_chunks: [],
        })
      },
      mergeUpload: async (_uploadId, key) => {
        expect(key).toBe('merge-key-from-before-reload')
        throw new ApiError('网络响应丢失', { status: null })
      },
      initUpload: async (_payload, key) => {
        expect(key).toBe('lookup-key')
        return {
          upload_id: null,
          total_chunks: 0,
          chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
          already_exists: true,
          file_id: '102',
        }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['lookup-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('102')
    expect(store.read(SHA)?.state).toBe('COMPLETED')
  })

  it('refreshes progress and retries with the same merge key after upload-state-changed', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(pendingRecord('paper.pdf', 'init-key'))
    let progressCalls = 0
    let mergeCalls = 0
    const uploaded: number[] = []
    const api = baseApi({
      initUpload: async () => ({
        upload_id: '10',
        total_chunks: 2,
        chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
        already_exists: false,
        file_id: null,
      }),
      getUploadProgress: async () => {
        progressCalls += 1
        return uploadProgress({
          status: 'UPLOADING',
          uploaded_chunks: progressCalls >= 2 ? 2 : 1,
          missing_chunks: progressCalls >= 2 ? [] : [1],
        })
      },
      uploadChunk: async (_uploadId, chunkIndex) => {
        uploaded.push(chunkIndex)
        return {
          upload_id: '10',
          chunk_index: chunkIndex,
          uploaded_chunks: 2,
          missing_chunks: [],
        }
      },
      mergeUpload: async () => {
        mergeCalls += 1
        if (mergeCalls === 1) {
          throw new ApiError('上传状态已变化', {
            status: 409,
            details: { reason: 'upload-state-changed' },
          })
        }
        return { upload_id: '10', file_id: '103', status: 'COMPLETED' }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['merge-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('103')
    expect(uploaded).toEqual([1])
    expect(mergeCalls).toBe(2)
    expect(store.read(SHA)?.mergeIdempotencyKey).toBe('merge-key')
  })

  it('reuploads only merge retryChunks and keeps the same merge key', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    store.write(pendingRecord('paper.pdf', 'init-key'))
    const uploaded: number[] = []
    let mergeCalls = 0
    const api = baseApi({
      initUpload: async () => ({
        upload_id: '10',
        total_chunks: 2,
        chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
        already_exists: false,
        file_id: null,
      }),
      getUploadProgress: async () => uploadProgress({
        status: 'UPLOADING',
        uploaded_chunks: 2,
        missing_chunks: [],
      }),
      uploadChunk: async (_uploadId, chunkIndex) => {
        uploaded.push(chunkIndex)
        return {
          upload_id: '10',
          chunk_index: chunkIndex,
          uploaded_chunks: 2,
          missing_chunks: [],
        }
      },
      mergeUpload: async () => {
        mergeCalls += 1
        if (mergeCalls === 1) {
          throw new ApiError('分片校验失败', {
            status: 409,
            details: { retryChunks: [1] },
          })
        }
        return { upload_id: '10', file_id: '106', status: 'COMPLETED' }
      },
    })
    const coordinator = createCoordinator(api, () => store, ['merge-key'])

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('106')
    expect(uploaded).toEqual([1])
    expect(mergeCalls).toBe(2)
    expect(store.read(SHA)?.mergeIdempotencyKey).toBe('merge-key')
  })

  it('keeps the checkpoint when paused and continues the same task on the next attempt', async () => {
    const storage = new MemoryStorage()
    const store = new UploadResumeStore(USER_ID, storage, () => NOW)
    const controller = new AbortController()
    let paused = false
    const api = baseApi({
      initUpload: async () => ({
        upload_id: '10',
        total_chunks: 2,
        chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
        already_exists: false,
        file_id: null,
      }),
      getUploadProgress: async () => uploadProgress({
        status: 'UPLOADING',
        uploaded_chunks: 1,
        missing_chunks: [1],
      }),
      uploadChunk: async (_uploadId, chunkIndex, _chunk, _sha, signal) => {
        if (!paused) {
          paused = true
          controller.abort()
          await waitForAbort(signal)
        }
        return {
          upload_id: '10',
          chunk_index: chunkIndex,
          uploaded_chunks: 2,
          missing_chunks: [],
        }
      },
      mergeUpload: async () => ({
        upload_id: '10',
        file_id: '104',
        status: 'COMPLETED',
      }),
    })
    const coordinator = createCoordinator(api, () => store, ['init-key', 'merge-key'])

    const firstAttempt = coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
      signal: controller.signal,
    })
    await expect(firstAttempt).rejects.toBeInstanceOf(UploadAbortedError)
    expect(store.read(SHA)?.uploadId).toBe('10')

    const result = await coordinator.upload({
      file: largeFile(),
      userId: USER_ID,
    })

    expect(result.fileId).toBe('104')
    expect(result.resumed).toBe(true)
  })
})

function createCoordinator(
  api: UploadApi,
  storeFactory: (userId: string) => UploadResumeStore,
  keys: string[],
): FileUploadCoordinator {
  let keyIndex = 0
  const dependencies: FileUploadCoordinatorDependencies = {
    api,
    storeFactory,
    hashFile: async () => SHA,
    createIdempotencyKey: () => keys[keyIndex++] ?? `generated-${keyIndex}`,
    sleep: async () => {},
    now: () => NOW,
    chunkConcurrency: 2,
    chunkAttempts: 1,
    pollIntervalMs: 0,
    maxMergePolls: 4,
  }
  return new FileUploadCoordinator(dependencies)
}

function baseApi(overrides: Partial<UploadApi> = {}): UploadApi {
  return {
    initUpload: vi.fn(async () => ({
      upload_id: '10',
      total_chunks: 2,
      chunk_size: DEFAULT_UPLOAD_CHUNK_SIZE,
      already_exists: false,
      file_id: null,
    })),
    getUploadProgress: vi.fn(async () => uploadProgress()),
    uploadChunk: vi.fn(async (_uploadId, chunkIndex) => ({
      upload_id: '10',
      chunk_index: chunkIndex,
      uploaded_chunks: 2,
      missing_chunks: [],
    })),
    mergeUpload: vi.fn(async () => ({
      upload_id: '10',
      file_id: '88',
      status: 'COMPLETED',
    })),
    abortUpload: vi.fn(async () => {}),
    ...overrides,
  }
}

function uploadProgress(
  overrides: Partial<UploadProgressResponse> = {},
): UploadProgressResponse {
  return {
    id: '10',
    status: 'UPLOADING',
    total_chunks: 2,
    uploaded_chunks: 1,
    missing_chunks: [1],
    expire_at: '2026-12-18T04:00:00.000Z',
    ...overrides,
  }
}

function pendingRecord(fileName: string, initKey: string): UploadResumeRecord {
  const now = new Date(NOW).toISOString()
  return {
    version: 1,
    state: 'INIT_PENDING',
    fingerprint: {
      fileName,
      totalSize: FILE_BYTES.byteLength,
      chunkSize: DEFAULT_UPLOAD_CHUNK_SIZE,
      sha256: SHA,
    },
    initIdempotencyKey: initKey,
    uploadId: null,
    totalChunks: null,
    expireAt: null,
    mergeIdempotencyKey: null,
    fileId: null,
    createdAt: now,
    updatedAt: now,
  }
}

function taskRecord(initKey: string): UploadResumeRecord {
  const now = new Date(NOW).toISOString()
  return {
    ...pendingRecord('paper.pdf', initKey),
    state: 'UPLOADING',
    uploadId: '10',
    totalChunks: 2,
    expireAt: '2026-12-18T04:00:00.000Z',
    createdAt: now,
    updatedAt: now,
  }
}

function largeFile(name = 'paper.pdf'): File {
  return new File([FILE_BYTES], name, { lastModified: NOW })
}

async function waitForAbort(signal?: AbortSignal): Promise<never> {
  return new Promise<never>((_resolve, reject) => {
    if (signal?.aborted) {
      reject(new UploadAbortedError())
      return
    }
    signal?.addEventListener('abort', () => reject(new UploadAbortedError()), {
      once: true,
    })
  })
}

class MemoryStorage implements UploadStorage {
  private readonly values = new Map<string, string>()

  getItem(key: string): string | null {
    return this.values.get(key) ?? null
  }

  setItem(key: string, value: string): void {
    this.values.set(key, value)
  }

  removeItem(key: string): void {
    this.values.delete(key)
  }
}
