import { describe, expect, it } from 'vitest'
import {
  RESUME_RECORD_TTL_MS,
  UploadResumeStore,
  resumeStorageKey,
  type UploadResumeRecord,
  type UploadStorage,
} from '../../src/upload/uploadResumeStore'

const SHA = 'a'.repeat(64)

describe('UploadResumeStore', () => {
  it('isolates checkpoints by user and SHA-256', () => {
    const storage = new MemoryStorage()
    const first = new UploadResumeStore('user-a', storage)
    const second = new UploadResumeStore('user-b', storage)
    const record = resumeRecord('user-a.pdf')

    first.write(record)

    expect(first.read(SHA)?.fingerprint.fileName).toBe('user-a.pdf')
    expect(second.read(SHA)).toBeNull()
    expect(storage.getItem(resumeStorageKey('user-a', SHA))).not.toBeNull()
  })

  it('removes malformed records instead of trusting local storage', () => {
    const storage = new MemoryStorage()
    const expectedKey = resumeStorageKey('user-a', SHA)
    storage.setItem(expectedKey, '{not-json')
    const store = new UploadResumeStore('user-a', storage)

    expect(store.read(SHA)).toBeNull()
    expect(storage.getItem(expectedKey)).toBeNull()
  })

  it('removes checkpoints beyond the backend idempotency retention window', () => {
    const storage = new MemoryStorage()
    const createdAt = Date.parse('2026-12-17T00:00:00Z')
    const store = new UploadResumeStore(
      'user-a',
      storage,
      () => createdAt + RESUME_RECORD_TTL_MS + 1,
    )
    store.write({
      ...resumeRecord('expired.pdf'),
      createdAt: new Date(createdAt).toISOString(),
      updatedAt: new Date(createdAt).toISOString(),
    })

    expect(store.read(SHA)).toBeNull()
  })

  it('shares an in-memory fallback when browser storage rejects writes', () => {
    const storage = new FailingStorage()
    const first = new UploadResumeStore('user-a', storage, () => Date.parse(
      '2026-12-17T04:00:00.000Z',
    ))
    first.write(resumeRecord('fallback.pdf'))

    const continued = new UploadResumeStore('user-a', storage, () => Date.parse(
      '2026-12-17T04:00:00.000Z',
    ))

    expect(continued.read(SHA)?.fingerprint.fileName).toBe('fallback.pdf')
  })
})

function resumeRecord(fileName: string): UploadResumeRecord {
  const now = '2026-12-17T04:00:00.000Z'
  return {
    version: 1,
    state: 'INIT_PENDING',
    fingerprint: {
      fileName,
      totalSize: 1024,
      chunkSize: 5 * 1024 * 1024,
      sha256: SHA,
    },
    initIdempotencyKey: 'init-key-1',
    uploadId: null,
    totalChunks: null,
    expireAt: null,
    mergeIdempotencyKey: null,
    fileId: null,
    createdAt: now,
    updatedAt: now,
  }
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

class FailingStorage implements UploadStorage {
  getItem(): string | null {
    return null
  }

  setItem(): void {
    throw new Error('quota exceeded')
  }

  removeItem(): void {}
}
