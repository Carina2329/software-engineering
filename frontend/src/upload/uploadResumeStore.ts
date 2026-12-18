export type UploadResumeState =
  | 'INIT_PENDING'
  | 'INITIALIZED'
  | 'UPLOADING'
  | 'MERGING'
  | 'COMPLETED'
  | 'FAILED'

export interface UploadFileFingerprint {
  fileName: string
  totalSize: number
  chunkSize: number
  sha256: string
}

export interface UploadResumeRecord {
  version: 1
  state: UploadResumeState
  fingerprint: UploadFileFingerprint
  initIdempotencyKey: string
  uploadId: string | null
  totalChunks: number | null
  expireAt: string | null
  mergeIdempotencyKey: string | null
  fileId: string | null
  createdAt: string
  updatedAt: string
}

export interface UploadStorage {
  getItem(key: string): string | null
  setItem(key: string, value: string): void
  removeItem(key: string): void
}

export const RESUME_RECORD_TTL_MS = 24 * 60 * 60 * 1000
const MAX_FILE_SIZE = 5 * 1024 * 1024 * 1024
const MAX_CHUNK_SIZE = 20 * 1024 * 1024
const MIN_CHUNK_SIZE = 1024
const IDEMPOTENCY_KEY_PATTERN = /^[\x21-\x7E]{1,64}$/
const SHA256_PATTERN = /^[0-9a-f]{64}$/

const RESUME_STATES = new Set<UploadResumeState>([
  'INIT_PENDING',
  'INITIALIZED',
  'UPLOADING',
  'MERGING',
  'COMPLETED',
  'FAILED',
])
const fallbackByStorage = new WeakMap<UploadStorage, Map<string, string>>()
const memoryOnlyFallback = new Map<string, string>()

export class UploadResumeStore {
  private readonly userId: string
  private readonly storage: UploadStorage | null
  private readonly now: () => number

  constructor(
    userId: string,
    storage: UploadStorage | null = browserLocalStorage(),
    now: () => number = Date.now,
  ) {
    this.userId = userId
    this.storage = storage
    this.now = now
    if (!userId.trim()) {
      throw new Error('缺少当前用户标识')
    }
  }

  read(sha256: string): UploadResumeRecord | null {
    const normalizedSha = normalizeSha(sha256)
    const key = resumeStorageKey(this.userId, normalizedSha)
    const raw = this.readRaw(key)
    if (!raw) return null

    const record = parseResumeRecord(raw, normalizedSha)
    if (!record || this.isExpired(record)) {
      this.remove(normalizedSha)
      return null
    }
    return record
  }

  write(record: UploadResumeRecord): void {
    const key = resumeStorageKey(this.userId, record.fingerprint.sha256)
    const raw = JSON.stringify(record)
    this.fallback().set(key, raw)
    if (!this.storage) return
    try {
      this.storage.setItem(key, raw)
    } catch {
      // 隐私模式或配额不足时退回当前页面内存，不阻断上传。
    }
  }

  remove(sha256: string): void {
    const key = resumeStorageKey(this.userId, normalizeSha(sha256))
    this.fallback().delete(key)
    if (!this.storage) return
    try {
      this.storage.removeItem(key)
    } catch {
      // 清理失败不影响本次上传；损坏记录仍会在下次读取时被校验拒绝。
    }
  }

  private readRaw(key: string): string | null {
    if (this.storage) {
      try {
        const stored = this.storage.getItem(key)
        if (stored !== null) return stored
      } catch {
        // 存储不可读时使用当前页面内存副本。
      }
    }
    return this.fallback().get(key) ?? null
  }

  private fallback(): Map<string, string> {
    if (!this.storage) return memoryOnlyFallback
    let values = fallbackByStorage.get(this.storage)
    if (!values) {
      values = new Map<string, string>()
      fallbackByStorage.set(this.storage, values)
    }
    return values
  }

  private isExpired(record: UploadResumeRecord): boolean {
    const updatedAt = Date.parse(record.updatedAt)
    if (this.now() - updatedAt > RESUME_RECORD_TTL_MS) {
      return true
    }
    if (!record.expireAt) return false
    return Date.parse(record.expireAt) <= this.now()
  }
}

export function resumeStorageKey(userId: string, sha256: string): string {
  return `upload-resume:v1:${encodeURIComponent(userId)}:${normalizeSha(sha256)}`
}

export function resumeFingerprintMatches(
  record: UploadResumeRecord,
  fingerprint: UploadFileFingerprint,
): boolean {
  const saved = record.fingerprint
  return saved.fileName === fingerprint.fileName
    && saved.totalSize === fingerprint.totalSize
    && saved.chunkSize === fingerprint.chunkSize
    && saved.sha256 === fingerprint.sha256
}

function browserLocalStorage(): UploadStorage | null {
  try {
    return typeof window === 'undefined' ? null : window.localStorage
  } catch {
    return null
  }
}

function normalizeSha(value: string): string {
  const normalized = value.trim().toLowerCase()
  if (!SHA256_PATTERN.test(normalized)) {
    throw new Error('文件摘要格式不正确')
  }
  return normalized
}

function parseResumeRecord(raw: string, expectedSha: string): UploadResumeRecord | null {
  let value: unknown
  try {
    value = JSON.parse(raw)
  } catch {
    return null
  }
  if (!isObject(value)) return null
  if (value.version !== 1) return null

  const fingerprintValue = value.fingerprint
  if (!isObject(fingerprintValue)) return null
  const state = value.state
  if (typeof state !== 'string' || !RESUME_STATES.has(state as UploadResumeState)) {
    return null
  }

  const fileName = fingerprintValue.fileName
  const totalSize = fingerprintValue.totalSize
  const chunkSize = fingerprintValue.chunkSize
  const sha256 = fingerprintValue.sha256
  if (
    typeof fileName !== 'string'
    || !fileName
    || fileName.length > 255
    || !isFiniteNumber(totalSize)
    || totalSize <= 0
    || totalSize > MAX_FILE_SIZE
    || !isFiniteNumber(chunkSize)
    || chunkSize < MIN_CHUNK_SIZE
    || chunkSize > MAX_CHUNK_SIZE
    || typeof sha256 !== 'string'
    || sha256 !== expectedSha
  ) {
    return null
  }

  const initKey = value.initIdempotencyKey
  const uploadId = nullableString(value.uploadId)
  const totalChunks = nullableFiniteNumber(value.totalChunks)
  const expireAt = nullableDateString(value.expireAt)
  const mergeKey = nullableIdempotencyKey(value.mergeIdempotencyKey)
  const fileId = nullableString(value.fileId)
  const createdAt = value.createdAt
  const updatedAt = value.updatedAt
  if (
    typeof initKey !== 'string'
    || !IDEMPOTENCY_KEY_PATTERN.test(initKey)
    || uploadId === undefined
    || totalChunks === undefined
    || expireAt === undefined
    || mergeKey === undefined
    || fileId === undefined
    || typeof createdAt !== 'string'
    || !Number.isFinite(Date.parse(createdAt))
    || typeof updatedAt !== 'string'
    || !Number.isFinite(Date.parse(updatedAt))
  ) {
    return null
  }

  return {
    version: 1,
    state: state as UploadResumeState,
    fingerprint: {
      fileName,
      totalSize,
      chunkSize,
      sha256,
    },
    initIdempotencyKey: initKey,
    uploadId,
    totalChunks,
    expireAt,
    mergeIdempotencyKey: mergeKey,
    fileId,
    createdAt,
    updatedAt,
  }
}

function isObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value)
}

function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value)
}

function nullableString(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !value || value.length > 255) return undefined
  return value
}

function nullableFiniteNumber(value: unknown): number | null | undefined {
  if (value === null || value === undefined) return null
  if (!isFiniteNumber(value) || !Number.isInteger(value) || value < 0) return undefined
  return value
}

function nullableDateString(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !Number.isFinite(Date.parse(value))) return undefined
  return value
}

function nullableIdempotencyKey(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !IDEMPOTENCY_KEY_PATTERN.test(value)) return undefined
  return value
}
