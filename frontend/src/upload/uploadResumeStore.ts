/**
 * 一次上传在浏览器本地保存的状态。
 *
 * INIT_PENDING 必须在真正发出 EP-046 之前写入，保证网络响应丢失后同一次初始化能用原
 * Idempotency-Key 重试；MERGING 状态则在发出 EP-049 前写入，刷新页面后继续轮询而不是重新合并。
 */
export type UploadResumeState =
  | 'INIT_PENDING'
  | 'INITIALIZED'
  | 'UPLOADING'
  | 'MERGING'
  | 'COMPLETED'
  | 'FAILED'

/**
 * 文件身份指纹。
 *
 * 四个字段都必须一致才允许恢复：只比文件名或大小可能把不同内容误认为同一任务，只比
 * SHA-256 则无法识别 chunkSize 变化；sha256 是本地存储键，chunkSize 会影响后端幂等指纹。
 */
export interface UploadFileFingerprint {
  fileName: string
  totalSize: number
  chunkSize: number
  sha256: string
}

/**
 * 本地断点记录。
 *
 * initIdempotencyKey 在初始化请求前生成并持久化；mergeIdempotencyKey 在进入 MERGING 前生成，
 * 刷新后复用它向服务端查询或重试同一合并结果。所有可选字段在初始化前后有明确的空值语义。
 */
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

/** 对浏览器存储的最小抽象，便于在隐私模式、配额异常和 Node 测试中替换。 */
export interface UploadStorage {
  /** 读取指定 key 的 JSON 文本；不存在时按浏览器 Storage 约定返回 null。 */
  getItem(key: string): string | null
  /** 写入文本，可能在隐私模式或配额不足时抛异常。 */
  setItem(key: string, value: string): void
  /** 删除指定 key；缺失时不报错。 */
  removeItem(key: string): void
}

/** 本地记录超过该时间视为过期，避免旧任务在服务端过期后仍被当作可恢复。 */
export const RESUME_RECORD_TTL_MS = 24 * 60 * 60 * 1000
/** 与服务端/接口契约一致的输入边界，用于防御本地记录被手工篡改或版本不兼容。 */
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
/**
 * localStorage 不可用或以 key 对象为单位时的内存降级。
 *
 * fallbackByStorage 按 Storage 实例隔离测试与不同浏览器环境，memoryOnlyFallback 服务无 storage
 * 的 Node 场景；这些降级只在当前页面有效，但仍能保证一次会话内的断点重试。
 */
const fallbackByStorage = new WeakMap<UploadStorage, Map<string, string>>()
const memoryOnlyFallback = new Map<string, string>()

/**
 * 按用户和文件 SHA-256 保存断点记录。
 *
 * 存储 key 包含 userId，防止同一浏览器多个账号共用记录；记录内容每次读取都完整校验版本、状态、
 * 指纹和可选字段，损坏或被篡改的数据会被当作不存在。
 */
export class UploadResumeStore {
  /** 当前登录用户 ID，拼入存储 key，避免多个账号共享断点。 */
  private readonly userId: string
  /** 浏览器持久存储；null 表示只能使用本页内存降级。 */
  private readonly storage: UploadStorage | null
  /** 可注入时钟，默认 Date.now。 */
  private readonly now: () => number

  /**
   * @param userId 当前登录用户 ID，必须非空，用于隔离不同账号的断点记录
   * @param storage 浏览器 localStorage 或测试替身；null 时仅使用内存
   * @param now 可注入时钟，用于验证 24 小时 TTL
   */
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

  /** 读取并校验当前用户的指定摘要记录；过期或非法记录会被清除后返回 null。 */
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

  /**
   * 写入断点记录。
   *
   * 总是先写内存副本，再尽力写 localStorage；隐私模式、配额不足或 Storage 抛异常时只降级，
   * 不阻断文件上传，因为服务端仍会通过幂等键保证同一请求不会重复创建结果。
   */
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

  /** 删除本地断点记录；真实清理失败也不会影响当前上传流程。 */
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

  /** 优先读持久存储，读失败或为空时回退到当前页面的内存副本。 */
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

  /** 取得当前 storage 对应的内存降级表；不直接创建全局共享 Map。 */
  private fallback(): Map<string, string> {
    if (!this.storage) return memoryOnlyFallback
    let values = fallbackByStorage.get(this.storage)
    if (!values) {
      values = new Map<string, string>()
      fallbackByStorage.set(this.storage, values)
    }
    return values
  }

  /**
   * 判断记录是否已超过本地 TTL 或服务端过期时间。
   *
   * createdAt 用于保留普通记录，updatedAt 决定闲置失效；expireAt 来自服务端任务，
   * 任一满足过期条件都拒绝恢复，避免拿已经失效的 uploadId 发请求。
   */
  private isExpired(record: UploadResumeRecord): boolean {
    const updatedAt = Date.parse(record.updatedAt)
    if (this.now() - updatedAt > RESUME_RECORD_TTL_MS) {
      return true
    }
    if (!record.expireAt) return false
    return Date.parse(record.expireAt) <= this.now()
  }
}

/** 生成稳定存储 key；sha256 统一小写、userId 做 URI 编码，避免特殊字符冲突。 */
export function resumeStorageKey(userId: string, sha256: string): string {
  return `upload-resume:v1:${encodeURIComponent(userId)}:${normalizeSha(sha256)}`
}

/** 只有文件名、大小、chunkSize 和摘要全部相同才允许复用断点任务。 */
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

/** 获取 localStorage；SSR 或浏览器禁用存储时安全返回 null。 */
function browserLocalStorage(): UploadStorage | null {
  try {
    return typeof window === 'undefined' ? null : window.localStorage
  } catch {
    return null
  }
}

/** 校验并规范化 SHA-256，任何非 64 位十六进制输入都拒绝，防止作为 key 注入任意内容。 */
function normalizeSha(value: string): string {
  const normalized = value.trim().toLowerCase()
  if (!SHA256_PATTERN.test(normalized)) {
    throw new Error('文件摘要格式不正确')
  }
  return normalized
}

/**
 * 反序列化并严格校验本地记录。
 *
 * 不直接 `as UploadResumeRecord` 信任 JSON：必须检查 version、状态枚举、指纹范围、幂等键格式、
 * 字符串长度和日期可解析性。任何一项不满足都返回 null，让调用方把它当成首次上传。
 */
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

/** 过滤数组和 null，只接受普通 JSON 对象。 */
function isObject(value: unknown): value is Record<string, unknown> {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value)
}

/** 只接受有限 number，拒绝 NaN、Infinity 和字符串数字。 */
function isFiniteNumber(value: unknown): value is number {
  return typeof value === 'number' && Number.isFinite(value)
}

/** 校验可选字符串字段：undefined/null 统一为 null，非法类型/空值/超长返回 undefined 表示记录损坏。 */
function nullableString(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !value || value.length > 255) return undefined
  return value
}

/** 校验可选非负整数（如总分片数）。 */
function nullableFiniteNumber(value: unknown): number | null | undefined {
  if (value === null || value === undefined) return null
  if (!isFiniteNumber(value) || !Number.isInteger(value) || value < 0) return undefined
  return value
}

/** 校验可选 ISO 时间字符串；Date.parse 必须得到有限时间戳。 */
function nullableDateString(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !Number.isFinite(Date.parse(value))) return undefined
  return value
}

/** 校验可选幂等键，与后端 1～64 位可见 ASCII 字符限制保持一致。 */
function nullableIdempotencyKey(value: unknown): string | null | undefined {
  if (value === null || value === undefined) return null
  if (typeof value !== 'string' || !IDEMPOTENCY_KEY_PATTERN.test(value)) return undefined
  return value
}
