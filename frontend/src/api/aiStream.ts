import { CSRF_HEADER_NAME, readCsrfToken } from '../auth/csrf'
import { getAccessToken } from '../auth/tokenManager'
import { ApiError, refreshAccessToken } from './request'
import type {
  AiChatRequestPayload,
  AiCitation,
  AiDeltaPayload,
  AiDonePayload,
  AiErrorPayload,
  AiFactsEvent,
  AiMeta,
  AiStreamHandlers,
  AiVerdict,
} from '../views/common/components/ai/aiTypes'

interface ErrorEnvelope {
  code?: number
  message?: string
  data?: unknown
  trace_id?: string
}

function buildHeaders(): HeadersInit {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream',
  }
  const token = getAccessToken()
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }
  const csrfToken = readCsrfToken()
  if (csrfToken) {
    headers[CSRF_HEADER_NAME] = csrfToken
  }
  return headers
}

function parseJson<T>(raw: string): T | null {
  try {
    return JSON.parse(raw) as T
  } catch {
    return null
  }
}

function dispatchEvent(rawEvent: string, handlers: AiStreamHandlers): void {
  let eventName = 'message'
  const dataLines: string[] = []
  for (const line of rawEvent.split('\n')) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      eventName = line.slice(6).trim()
      continue
    }
    if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  if (!dataLines.length) return
  const data = dataLines.join('\n')
  switch (eventName) {
    case 'meta': {
      const payload = parseJson<AiMeta>(data)
      if (payload) handlers.onMeta?.(payload)
      break
    }
    case 'facts': {
      const payload = parseJson<AiFactsEvent>(data)
      if (payload) handlers.onFacts?.(payload)
      break
    }
    case 'verdict': {
      const payload = parseJson<AiVerdict>(data)
      if (payload) handlers.onVerdict?.(payload)
      break
    }
    case 'citation': {
      const payload = parseJson<AiCitation>(data)
      if (payload) handlers.onCitation?.(payload)
      break
    }
    case 'delta': {
      const payload = parseJson<AiDeltaPayload>(data)
      if (payload) handlers.onDelta?.(payload)
      break
    }
    case 'done': {
      const payload = parseJson<AiDonePayload>(data)
      if (payload) handlers.onDone?.(payload)
      break
    }
    case 'error': {
      const payload = parseJson<AiErrorPayload>(data)
      handlers.onError?.(payload ?? { code: 50001, message: 'AI 助手暂时不可用', retryable: true })
      break
    }
    default:
      break
  }
}

async function parseErrorResponse(response: Response): Promise<ApiError> {
  const raw = await response.text().catch(() => '')
  const envelope = raw ? parseJson<ErrorEnvelope>(raw) : null
  if (envelope && typeof envelope.code === 'number') {
    return new ApiError(envelope.message || '请求失败', {
      code: envelope.code,
      status: response.status,
      traceId: envelope.trace_id,
    })
  }
  if (response.status === 429) {
    return new ApiError('提问太频繁了，请稍后再试', { code: 40001, status: 429 })
  }
  if (response.status === 401) {
    return new ApiError('登录已过期，请重新登录', { status: 401 })
  }
  return new ApiError(`AI 助手暂时不可用（HTTP ${response.status}）`, { status: response.status })
}

async function requestStream(
  payload: AiChatRequestPayload,
  signal: AbortSignal | undefined,
  retried: boolean,
): Promise<Response> {
  const response = await fetch('/api/v1/ai/chat', {
    method: 'POST',
    headers: buildHeaders(),
    credentials: 'include',
    body: JSON.stringify(payload),
    signal,
  })
  if (response.status === 401 && !retried) {
    await refreshAccessToken()
    return requestStream(payload, signal, true)
  }
  if (!response.ok) {
    throw await parseErrorResponse(response)
  }
  if (!response.body) {
    throw new ApiError('AI 助手暂时不可用，请稍后重试')
  }
  return response
}

export async function streamAiChat(
  payload: AiChatRequestPayload,
  handlers: AiStreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  const response = await requestStream(payload, signal, false)
  const reader = response.body?.getReader()
  if (!reader) {
    throw new ApiError('AI 助手暂时不可用，请稍后重试')
  }
  const decoder = new TextDecoder('utf-8')
  let buffer = ''
  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      buffer = buffer.replace(/\r\n/g, '\n')
      let boundary = buffer.indexOf('\n\n')
      while (boundary >= 0) {
        const rawEvent = buffer.slice(0, boundary)
        buffer = buffer.slice(boundary + 2)
        if (rawEvent.trim()) {
          dispatchEvent(rawEvent, handlers)
        }
        boundary = buffer.indexOf('\n\n')
      }
    }
    if (buffer.trim()) {
      dispatchEvent(buffer, handlers)
    }
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      return
    }
    throw error
  }
}
