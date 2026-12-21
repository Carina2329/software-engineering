/**
 * AI 规则助手非流式接口封装。
 *
 * 本模块只覆盖 AI 助手的健康检查、回答反馈和链路追踪查询，统一复用
 * `./request` 的共享 Axios 实例，认证、令牌刷新和错误码转换仍由 request 处理；
 * 流式问答走 `./aiStream` 的 fetch + SSE 通道，不经过本文件。
 */
import request from './request'

/** AI 助手健康检查结果，用于判断服务是否启用及知识库索引是否可用。 */
export interface AiHealthData {
  /** AI 助手总开关，false 时前端展示禁用提示并阻止提问。 */
  enabled: boolean
  /** 当前使用的对话模型标识。 */
  model: string
  /** 当前使用的向量模型标识。 */
  embedding_model: string
  /** 知识库索引名。 */
  knowledge_index: string
  /** 知识库别名。 */
  knowledge_alias: string
  /** 知识库是否可检索，false 时回答可能降级为无依据说明。 */
  knowledge_available: boolean
  /** 当前提示词版本号。 */
  prompt_version: string
}

/** 提交回答反馈的请求体；DOWN 时可附带文字原因。 */
export interface AiFeedbackPayload {
  rating: 'UP' | 'DOWN'
  reason?: string
}

/** 反馈提交成功后的返回结构。 */
export interface AiFeedbackResult {
  id: number | string
  message_id: number | string
  rating: string
}

/** 追踪详情结构为后端透出的原始键值对象，字段随链路埋点变化，前端不做强约束。 */
export type AiTraceData = Record<string, unknown>

/**
 * 查询 AI 助手健康状态。
 *
 * 失败时异常直接抛出，由调用方决定降级策略；抽屉组件在失败时按“未禁用”处理，
 * 避免健康检查故障导致提问入口被误关闭。
 */
export function getAiHealth(): Promise<AiHealthData> {
  // 通过共享 Axios 实例发起 GET 请求，读取 AI 助手开关、模型与知识库状态。
  return request.get<AiHealthData>('/ai/health')
}

/**
 * 为某条 AI 回答提交赞/踩反馈。
 *
 * messageId 同时兼容数字与字符串，统一转为字符串后拼入路径；失败异常不在此吞掉，
 * 由反馈条组件转换为用户提示。
 */
export function submitAiFeedback(
  messageId: string | number,
  payload: AiFeedbackPayload,
): Promise<AiFeedbackResult> {
  // 向指定 AI 消息的反馈接口提交赞/踩结果，请求体与返回结构由泛型约束。
  return request.post<AiFeedbackResult, AiFeedbackPayload>(
    // 把数字或字符串消息 ID 统一转成字符串后拼进路径，避免类型差异影响拼接。
    `/ai/messages/${String(messageId)}/feedback`,
    // 原样提交评价内容（rating 与可选 reason）。
    payload,
  )
}

/**
 * 按 trace_id 查询一次 AI 问答的链路追踪数据。
 *
 * traceId 经过 encodeURIComponent 编码，避免特殊字符破坏路径；失败异常由调用方处理。
 */
export function getAiTrace(traceId: string): Promise<AiTraceData> {
  // 先对 traceId 做 URL 编码再拼入路径，避免特殊字符破坏请求地址。
  return request.get<AiTraceData>(`/ai/traces/${encodeURIComponent(traceId)}`)
}
