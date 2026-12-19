import request from './request'

export interface AiHealthData {
  enabled: boolean
  model: string
  embedding_model: string
  knowledge_index: string
  knowledge_alias: string
  knowledge_available: boolean
  prompt_version: string
}

export interface AiFeedbackPayload {
  rating: 'UP' | 'DOWN'
  reason?: string
}

export interface AiFeedbackResult {
  id: number | string
  message_id: number | string
  rating: string
}

export type AiTraceData = Record<string, unknown>

export function getAiHealth(): Promise<AiHealthData> {
  return request.get<AiHealthData>('/ai/health')
}

export function submitAiFeedback(
  messageId: string | number,
  payload: AiFeedbackPayload,
): Promise<AiFeedbackResult> {
  return request.post<AiFeedbackResult, AiFeedbackPayload>(
    `/ai/messages/${String(messageId)}/feedback`,
    payload,
  )
}

export function getAiTrace(traceId: string): Promise<AiTraceData> {
  return request.get<AiTraceData>(`/ai/traces/${encodeURIComponent(traceId)}`)
}
