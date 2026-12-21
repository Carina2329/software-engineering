/**
 * AI 规则助手流式问答通道（SSE over fetch）。
 *
 * 为什么不复用共享 Axios 实例：流式响应需要读取 `ReadableStream` 分块并逐事件回调，
 * 因此这里直接使用 fetch，但手动复用同一套认证信息（Access Token、CSRF Header）与
 * 刷新逻辑（401 时调用 `refreshAccessToken` 后仅重试一次）。
 *
 * 协议约定：请求 POST `/api/v1/ai/chat`，响应为 `text/event-stream`，以空行分隔事件；
 * 支持 meta / facts / verdict / citation / delta / done / error 七类事件，解析失败的
 * 载荷会被静默忽略，error 事件若无法解析则回退为可重试的 50001 错误。
 * 取消语义：外部 AbortSignal 触发时 `streamAiChat` 直接返回，不抛错；调用方通过
 * 自身状态标记“已取消”。本模块不负责自动重连。
 */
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

/** 后端统一响应信封的最小子集，用于从非 2xx 响应中提取业务码与 trace_id。 */
interface ErrorEnvelope {
  code?: number
  message?: string
  data?: unknown
  trace_id?: string
}

/**
 * 构造流式请求头。
 *
 * 固定声明 JSON 请求体与 SSE 期望响应；Access Token 与 CSRF Token 只在存在时附带，
 * 不覆盖调用方其他头，也不记录到日志。
 */
function buildHeaders(): HeadersInit {
  // 声明请求体为 JSON，并告诉服务端期望 SSE 事件流响应。
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    Accept: 'text/event-stream',
  }
  // 读取当前 Access Token，已登录时才附带 Authorization 头。
  const token = getAccessToken()
  if (token) {
    // 使用 Bearer 方案携带访问令牌，供后端识别当前用户。
    headers.Authorization = `Bearer ${token}`
  }
  // 读取当前 CSRF Token，存在时才附加到约定请求头。
  const csrfToken = readCsrfToken()
  if (csrfToken) {
    // 写接口需要回传 CSRF Token，满足服务端 CSRF 防护校验。
    headers[CSRF_HEADER_NAME] = csrfToken
  }
  // 返回组装好的请求头供 fetch 使用。
  return headers
}

/** 安全解析 JSON；解析失败返回 null，由调用方决定跳过还是使用兜底值。 */
function parseJson<T>(raw: string): T | null {
  try {
    // 尝试把原始文本按 JSON 解析，并按调用方指定的泛型返回。
    return JSON.parse(raw) as T
  } catch {
    // 解析失败（脏数据或空串）统一返回 null，由调用方决定忽略或兜底。
    return null
  }
}

/**
 * 解析并分发单个 SSE 事件块（已按空行切分）。
 *
 * 兼容标准 SSE 字段：`:` 开头为注释/心跳直接忽略，`event:` 指定事件名（缺省为
 * message），多行 `data:` 以换行拼接。没有 data 行的事件不触发回调；未知事件名忽略。
 * 除 error 外，JSON 解析失败的事件同样静默忽略，避免单条脏数据中断整条流。
 */
function dispatchEvent(rawEvent: string, handlers: AiStreamHandlers): void {
  // SSE 事件名缺省为 message，只有显式 event: 行才会覆盖。
  let eventName = 'message'
  // 收集同一事件中的所有 data: 行，标准 SSE 允许多行 data 拼接。
  const dataLines: string[] = []
  // 按行扫描事件块，识别 event 与 data 字段。
  for (const line of rawEvent.split('\n')) {
    // 空行或冒号开头的心跳/注释行直接跳过。
    if (!line || line.startsWith(':')) continue
    // event: 行指定事件类型，去掉前缀并裁剪首尾空白后保存。
    if (line.startsWith('event:')) {
      eventName = line.slice(6).trim()
      continue
    }
    // data: 行取出冒号后的内容，去掉左侧空白后暂存。
    if (line.startsWith('data:')) {
      dataLines.push(line.slice(5).trimStart())
    }
  }
  // 没有任何 data 行的事件不携带载荷，不触发回调。
  if (!dataLines.length) return
  // 多行 data 按 SSE 规范用换行拼接成完整载荷文本。
  const data = dataLines.join('\n')
  // 根据事件名分发到对应回调；未知事件静默忽略。
  switch (eventName) {
    case 'meta': {
      // 解析首帧元信息，解析成功才回调，避免脏数据写入状态。
      const payload = parseJson<AiMeta>(data)
      if (payload) handlers.onMeta?.(payload)
      break
    }
    case 'facts': {
      // 解析已核验事实批次，解析成功才交给上层展示。
      const payload = parseJson<AiFactsEvent>(data)
      if (payload) handlers.onFacts?.(payload)
      break
    }
    case 'verdict': {
      // 解析平台报名资格结论，解析成功才通知上层。
      const payload = parseJson<AiVerdict>(data)
      if (payload) handlers.onVerdict?.(payload)
      break
    }
    case 'citation': {
      // 解析单条知识库引用来源，解析成功才追加展示。
      const payload = parseJson<AiCitation>(data)
      if (payload) handlers.onCitation?.(payload)
      break
    }
    case 'delta': {
      // 解析增量回答文本分片，解析成功才拼接到回答正文。
      const payload = parseJson<AiDeltaPayload>(data)
      if (payload) handlers.onDelta?.(payload)
      break
    }
    case 'done': {
      // 解析流结束帧（耗时、token、降级信息），解析成功才结算轮次状态。
      const payload = parseJson<AiDonePayload>(data)
      if (payload) handlers.onDone?.(payload)
      break
    }
    case 'error': {
      // error 事件即使载荷无法解析也要通知上层，兜底为可重试的 AI 不可用错误。
      const payload = parseJson<AiErrorPayload>(data)
      // 载荷有效时按后端错误信息回调；解析失败则用 50001 可重试错误兜底。
      handlers.onError?.(payload ?? { code: 50001, message: 'AI 助手暂时不可用，请稍后重试', retryable: true })
      break
    }
    default:
      // 未识别的事件类型不处理，保持向前兼容。
      break
  }
}

/**
 * 将流式接口的非 2xx 响应转换为前端统一的 ApiError。
 *
 * 429 固定映射为业务码 40001（限流，可重试）；401 提示重新登录；其余状态尝试从
 * 响应体提取后端业务码与 trace_id，文本读取或 JSON 解析失败时回退为通用 AI 不可用。
 */
async function parseErrorResponse(response: Response): Promise<ApiError> {
  // 读取响应体文本；读取失败时退回空串，避免错误处理本身再次抛错。
  const raw = await response.text().catch(() => '')
  // 响应体非空时尝试解析统一响应信封，提取 code 与 trace_id。
  const envelope = raw ? parseJson<ErrorEnvelope>(raw) : null
  // 429 表示触发限流，统一映射为业务码 40001 并提示稍后再试。
  if (response.status === 429) {
    return new ApiError('提问太频繁了，请稍后再试', { code: 40001, status: 429 })
  }
  // 401 表示登录过期，提示重新登录且不携带业务码。
  if (response.status === 401) {
    return new ApiError('登录已过期，请重新登录', { status: 401 })
  }
  // 其他非 2xx 状态尽量透传后端业务码与 trace_id，并保留 HTTP 状态码。
  return new ApiError('AI 助手暂时不可用，请稍后重试', {
    // 后端业务错误码（解析不到时为 undefined，由 ApiError 兜底）。
    code: envelope?.code,
    // 保留原始 HTTP 状态码，供上层区分错误类型。
    status: response.status,
    // 透传后端 trace_id，便于排查链路问题。
    traceId: envelope?.trace_id,
  })
}

/**
 * 发起流式请求并在 401 时做一次令牌刷新重试。
 *
 * retried 标记用于防止刷新后仍 401 时无限递归；刷新后以相同 payload 与 signal 重发，
 * 不保留首次请求体状态。响应非 2xx 抛 ApiError；缺少响应体同样按 AI 不可用处理。
 */
async function requestStream(
  payload: AiChatRequestPayload,
  signal: AbortSignal | undefined,
  retried: boolean,
): Promise<Response> {
  // 直接使用 fetch 发送 POST 请求，因为流式响应需要读取原始 ReadableStream。
  const response = await fetch('/api/v1/ai/chat', {
    method: 'POST',
    // 复用 buildHeaders 生成的 JSON/SSE 头与认证、CSRF 信息。
    headers: buildHeaders(),
    // 携带 Cookie，保证会话与 CSRF 校验正常工作。
    credentials: 'include',
    // 把问答请求体序列化为 JSON 字符串。
    body: JSON.stringify(payload),
    // 传入外部取消信号，用户取消或切换上下文时中止请求。
    signal,
  })
  // 首次遇到 401 时尝试刷新令牌，并仅重试一次，避免无限递归。
  if (response.status === 401 && !retried) {
    // 调用共享刷新逻辑更新 Access Token，失败异常向上抛出。
    await refreshAccessToken()
    // 以相同请求体与取消信号重新发起请求，并标记已重试。
    return requestStream(payload, signal, true)
  }
  // 非 2xx 响应统一转换为前端 ApiError，交给上层映射提示。
  if (!response.ok) {
    throw await parseErrorResponse(response)
  }
  // 响应体为空（无法读取流）时按 AI 不可用处理。
  if (!response.body) {
    throw new ApiError('AI 助手暂时不可用，请稍后重试')
  }
  // 返回可读取流的原始响应对象。
  return response
}

/**
 * 以 SSE 方式发起一次 AI 问答并逐事件回调。
 *
 * 实现要点：
 * - 统一把 `\r\n` 归一为 `\n`，再按 `\n\n` 切分事件，兼容跨 chunk 的半个事件与
 *   流结束时残留缓冲区；
 * - 使用 `TextDecoder` 的 stream 模式避免多字节字符被分块截断；
 * - 外部 AbortSignal 触发的 AbortError 被吞掉并正常 resolve，表示用户主动取消；
 * - 其他网络/读取异常继续向上抛出，由调用方映射为错误状态。
 *
 * @param payload 问答请求体（问题、可选会话 ID、届次/队伍上下文与入口标识）
 * @param handlers 各 SSE 事件的回调集合，均可选；缺省时对应事件被忽略
 * @param signal 用于取消本次流式请求的信号
 */
export async function streamAiChat(
  payload: AiChatRequestPayload,
  handlers: AiStreamHandlers,
  signal?: AbortSignal,
): Promise<void> {
  // 先建立流式连接；401 会自动刷新令牌重试一次。
  const response = await requestStream(payload, signal, false)
  // 获取响应体的流读取器，用于逐块读取 SSE 数据。
  const reader = response.body?.getReader()
  // 没有可读流时无法消费事件，直接按 AI 不可用报错。
  if (!reader) {
    throw new ApiError('AI 助手暂时不可用，请稍后重试')
  }
  // 使用 UTF-8 解码器逐块解码，stream 模式可避免多字节字符被截断。
  const decoder = new TextDecoder('utf-8')
  // 跨 chunk 的事件缓冲，保存尚未凑成完整事件的文本。
  let buffer = ''
  try {
    // 持续读取直到服务端关闭流。
    while (true) {
      // 读取下一块字节；done 为 true 表示流已结束。
      const { value, done } = await reader.read()
      // 流结束时跳出循环，随后处理残留缓冲。
      if (done) break
      // 以 stream 模式解码本块字节并追加到缓冲区。
      buffer += decoder.decode(value, { stream: true })
      // 统一换行符，避免 \r\n 导致事件分隔符匹配失败。
      buffer = buffer.replace(/\r\n/g, '\n')
      // 循环处理同一 chunk 中可能包含的多个完整事件。
      let boundary = buffer.indexOf('\n\n')
      // 只要缓冲区里还有空行分隔的完整事件就逐个取出。
      while (boundary >= 0) {
        // 截取第一个空行之前的原始事件文本。
        const rawEvent = buffer.slice(0, boundary)
        // 从缓冲区移除该事件及其后的空行分隔符。
        buffer = buffer.slice(boundary + 2)
        // 跳过只有空白的无效事件块。
        if (rawEvent.trim()) {
          // 解析事件字段并分发给对应的回调。
          dispatchEvent(rawEvent, handlers)
        }
        // 继续查找缓冲区中下一个完整事件边界。
        boundary = buffer.indexOf('\n\n')
      }
    }
    // 流结束但未以空行收尾时，补发剩余缓冲区中的最后一个事件。
    if (buffer.trim()) {
      dispatchEvent(buffer, handlers)
    }
  } catch (error) {
    // 用户主动取消不视为错误，也不触发 onError；其余异常交给调用方处理。
    if (error instanceof DOMException && error.name === 'AbortError') {
      // 取消场景直接正常返回，由调用方依据自身状态标记“已取消”。
      return
    }
    // 其他网络或读取异常继续抛出，由调用方转换为错误状态。
    throw error
  }
}
