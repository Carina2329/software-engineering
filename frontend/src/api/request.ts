import axios, {
  type AxiosError,
  type AxiosRequestConfig,
  type AxiosResponse,
  type InternalAxiosRequestConfig,
} from 'axios'
import { CSRF_HEADER_NAME, readCsrfToken } from '../auth/csrf'
import { notifyAuthExpired } from '../auth/events'
import { clearAuthToken, getAccessToken, setAuthToken } from '../auth/tokenManager'
import type { AuthTokenData } from '../types/auth'
import { API_BASE_URL } from './base'

/**
 * 后端统一响应结构。
 *
 * trace_id 是排查操作日志、错误日志和服务端异常的主关联键，不能在这里被丢弃。
 */
interface ApiEnvelope<T> {
  code: number
  message: string
  data: T
  trace_id: string
}

/** 为一次请求附加内部重试标记，防止 401 刷新后再次触发无限刷新循环。 */
interface RetryableRequestConfig extends InternalAxiosRequestConfig {
  _retry?: boolean
}

/**
 * 对业务代码暴露的 Axios 接口。
 *
 * 响应拦截器已经把统一 Response 解包成 data，所以业务调用方拿到的是业务数据，而不是 axios response。
 */
interface ApiRequest {
  request<T = unknown>(config: AxiosRequestConfig): Promise<T>
  get<T = unknown>(url: string, config?: AxiosRequestConfig): Promise<T>
  delete<T = unknown>(url: string, config?: AxiosRequestConfig): Promise<T>
  post<T = unknown, D = unknown>(
    url: string,
    data?: D,
    config?: AxiosRequestConfig<D>,
  ): Promise<T>
  put<T = unknown, D = unknown>(
    url: string,
    data?: D,
    config?: AxiosRequestConfig<D>,
  ): Promise<T>
  patch<T = unknown, D = unknown>(
    url: string,
    data?: D,
    config?: AxiosRequestConfig<D>,
  ): Promise<T>
}

/**
 * 前端统一业务异常。
 *
 * 除了用户可见 message，还保留后端业务码、HTTP 状态、traceId 和结构化 details。
 * 上传协调器会根据 details.reason、retryChunks 等字段决定重试、轮询或重新建任务。
 */
export class ApiError extends Error {
  /** 后端统一业务码；网络异常或没有 JSON 响应时为 null。 */
  readonly code: number | null
  /** HTTP 状态码；请求未收到响应时为 null。 */
  readonly status: number | null
  /** 与服务端日志、操作日志、响应头一致的请求追踪号。 */
  readonly traceId: string | null
  /** 后端返回的 data 详情，用于重试分片、冲突原因等机器可读分支。 */
  readonly details: unknown

  constructor(
    message: string,
    options: {
      code?: number | null
      status?: number | null
      traceId?: string | null
      details?: unknown
    } = {},
  ) {
    super(message)
    this.name = 'ApiError'
    this.code = options.code ?? null
    this.status = options.status ?? null
    this.traceId = options.traceId ?? null
    this.details = options.details
  }
}

const http = axios.create({
  baseURL: API_BASE_URL,
  timeout: 15000,
  // Refresh Token 和 CSRF Cookie 依赖同源 Cookie，因此所有业务请求都携带凭据。
  withCredentials: true,
})

const REFRESH_LOCK_NAME = 'contest-agent-platform:auth-refresh'

interface CrossTabLockManager {
  request<T>(
    name: string,
    options: { mode: 'exclusive' },
    callback: () => Promise<T>,
  ): Promise<T>
}

let refreshPromise: Promise<AuthTokenData> | null = null

/** 这些方法会改变服务端状态，必须按认证契约附带 CSRF 请求头。 */
const UNSAFE_METHODS = new Set(['post', 'put', 'patch', 'delete'])

/** 判断原始响应是否至少具备 code/message，避免把网关 HTML 或其他 JSON 误认为业务响应。 */
function isEnvelope(value: unknown): value is ApiEnvelope<unknown> {
  if (!value || typeof value !== 'object') {
    return false
  }

  const candidate = value as Partial<ApiEnvelope<unknown>>
  return typeof candidate.code === 'number' && typeof candidate.message === 'string'
}

function isAuthTokenData(value: unknown): value is AuthTokenData {
  if (!value || typeof value !== 'object') {
    return false
  }

  const candidate = value as Partial<AuthTokenData>
  return (
    typeof candidate.access_token === 'string' &&
    typeof candidate.expires_at === 'string' &&
    Array.isArray(candidate.roles) &&
    Array.isArray(candidate.permissions)
  )
}

/**
 * 解包统一响应。
 *
 * code=0 返回 data；非 0 统一转 ApiError 并保留 trace_id/details，让调用方能够按原因重试，
 * 也方便用户反馈问题时复制日志中对应的 traceId。
 */
function unwrapEnvelope<T>(value: unknown): T {
  if (!isEnvelope(value)) {
    throw new ApiError('服务端返回了无法识别的响应')
  }

  if (value.code !== 0) {
    throw new ApiError(value.message || '请求失败', {
      code: value.code,
      traceId: value.trace_id,
      details: value.data,
    })
  }

  return value.data as T
}

/** 登录和刷新响应中携带新的短期 Access Token，解包后立即同步到内存令牌管理器。 */
function rememberTokenFromResponse(url: string | undefined, value: unknown): void {
  if (
    (url === '/auth/login' || url === '/auth/refresh') &&
    isAuthTokenData(value)
  ) {
    setAuthToken(value.access_token, value.expires_at, value)
  }
}

/**
 * 敏感认证入口失败时不能自动刷新并重放，否则可能放大登录/OTP/验证码请求或产生重复消费。
 * 只有普通受保护业务接口的 401 才进入 refresh 流程。
 */
function shouldRefreshRequest(url: string | undefined): boolean {
  if (!url) {
    return false
  }

  return ![
    '/auth/login',
    '/auth/refresh',
    '/auth/logout',
    '/auth/captcha',
    '/auth/email-verification-codes',
    '/auth/register',
    '/auth/password-reset/request',
    '/auth/password-reset/confirm',
  ].some((publicPath) => url.endsWith(publicPath))
}

/**
 * 把 Axios 错误归一化为业务 ApiError。
 *
 * 优先保留服务端真实业务码和 trace_id；没有统一响应时再按 HTTP 状态给出受控文案。
 * 该函数绝不把底层堆栈或敏感响应直接暴露给页面。
 */
function normalizeError(error: unknown): ApiError {
  if (error instanceof ApiError) {
    return error
  }

  const axiosError = error as AxiosError<ApiEnvelope<unknown>>
  const response = axiosError.response
  const envelope = response?.data

  if (isEnvelope(envelope)) {
    return new ApiError(envelope.message || '请求失败', {
      code: envelope.code,
      status: response?.status,
      traceId: envelope.trace_id,
      details: envelope.data,
    })
  }

  if (response?.status === 403) {
    return new ApiError('安全校验已失效，请刷新页面后重试', {
      code: null,
      status: response.status,
    })
  }

  if (response?.status === 429) {
    return new ApiError('操作过于频繁，请稍后再试', {
      code: 40001,
      status: response.status,
    })
  }

  if (!response) {
    return new ApiError('网络连接失败，请检查网络后重试')
  }

  return new ApiError(`请求失败（HTTP ${response.status}）`, {
    status: response.status,
  })
}

async function performRefresh(): Promise<AuthTokenData> {
  // 刷新接口只依赖 HttpOnly Refresh Cookie 和读出的 CSRF Token，不使用当前 Access Token。
  const csrfToken = readCsrfToken()
  const response = await axios.post<ApiEnvelope<AuthTokenData>>(
    `${API_BASE_URL}/auth/refresh`,
    undefined,
    {
      timeout: 15000,
      withCredentials: true,
      headers: csrfToken ? { [CSRF_HEADER_NAME]: csrfToken } : undefined,
    },
  )

  const tokenData = unwrapEnvelope<AuthTokenData>(response.data)
  if (!isAuthTokenData(tokenData)) {
    throw new ApiError('刷新响应缺少访问令牌')
  }

  setAuthToken(tokenData.access_token, tokenData.expires_at, tokenData)
  return tokenData
}

function withCrossTabRefreshLock<T>(action: () => Promise<T>): Promise<T> {
  if (typeof navigator === 'undefined') {
    return action()
  }

  const lockManager = (navigator as Navigator & {
    locks?: CrossTabLockManager
  }).locks

  if (!lockManager) {
    return action()
  }

  return lockManager.request(
    REFRESH_LOCK_NAME,
    { mode: 'exclusive' },
    action,
  )
}

/**
 * 刷新 Access Token。
 *
 * 同一页面内复用 refreshPromise；多个浏览器标签页通过 Web Locks 串行刷新，避免 Refresh Token
 * 轮换时多个页面同时使用同一个一次性凭证。刷新失败会清理本地令牌并通知认证过期。
 */
export async function refreshAccessToken(notifyOnFailure = true): Promise<AuthTokenData> {
  if (!refreshPromise) {
    // Refresh Token 会在服务端轮换。Web Locks 让多个标签页串行刷新，
    // 避免它们同时消费同一个旧 Refresh Token。
    refreshPromise = withCrossTabRefreshLock(performRefresh).finally(() => {
      refreshPromise = null
    })
  }

  try {
    return await refreshPromise
  } catch (error) {
    clearAuthToken()
    if (notifyOnFailure) {
      notifyAuthExpired()
    }
    throw normalizeError(error)
  }
}

/** 根据业务码把已归一化错误转换为适合页面展示的受控文案。 */
export function getApiErrorMessage(error: unknown, fallback = '操作失败'): string {
  try {
    const normalized = normalizeError(error)
    if (normalized.code === 20001) {
      return '数据已被他人修改，请刷新后重试'
    }
    if (normalized.code === 40002) {
      return '请求正在处理中，请勿重复提交'
    }
    return normalized.message || fallback
  } catch {
    return fallback
  }
}

/**
 * 请求拦截器。
 *
 * - 从内存令牌管理器附加 Bearer Access Token；
 * - 对写方法附加 CSRF 头；
 * - 不在这里记录请求体，避免密码、令牌和上传内容进入浏览器日志。
 */
http.interceptors.request.use((config) => {
  const token = getAccessToken()
  if (token) {
    config.headers.set('Authorization', `Bearer ${token}`)
  }

  const method = config.method?.toLowerCase()
  if (method && UNSAFE_METHODS.has(method)) {
    const csrfToken = readCsrfToken()
    if (csrfToken) {
      config.headers.set(CSRF_HEADER_NAME, csrfToken)
    }
  }

  return config
})

/**
 * 响应拦截器。
 *
 * 成功响应先统一解包；401 只在允许刷新的受保护接口上尝试一次令牌刷新并重放原请求。
 * 任何重放都会保留原请求配置和幂等键，避免把一次写操作变成两个不同请求。
 */
http.interceptors.response.use(
  (response) => {
    const unwrapped = unwrapEnvelope<unknown>(response.data)
    rememberTokenFromResponse(response.config.url, unwrapped)
    return unwrapped as AxiosResponse
  },
  async (error: unknown) => {
    const axiosError = error as AxiosError<ApiEnvelope<unknown>>
    const config = axiosError.config as RetryableRequestConfig | undefined

    if (
      axiosError.response?.status === 401 &&
      config &&
      !config._retry &&
      shouldRefreshRequest(config.url)
    ) {
      config._retry = true
      try {
        await refreshAccessToken()
      } catch {
        return Promise.reject(normalizeError(error))
      }

      try {
        return await http.request(config)
      } catch (replayError) {
        return Promise.reject(normalizeError(replayError))
      }
    }

    return Promise.reject(normalizeError(error))
  },
)

const request = http as unknown as ApiRequest

export default request
