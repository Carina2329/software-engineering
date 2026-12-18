import type { AxiosRequestConfig } from 'axios'
import request, {
  ApiError,
  getApiErrorMessage,
  refreshAccessToken,
} from './request'
import { API_BASE_URL } from './base'
import { getAccessToken } from '../auth/tokenManager'
import type {
  AvailableReviewerPage,
  BlindSubmissionDetail,
  EditionWorkPolicyConfig,
  ReviewAssignmentCancelRequest,
  ReviewAssignmentCancelResult,
  ReviewAssignmentCreateRequest,
  ReviewAssignmentCreateResult,
  ReviewAssignmentPage,
  ReviewAssignmentQuery,
  ReviewProgressPage,
  ReviewProgressQuery,
  ReviewRankingData,
  ReviewRubricCreateRequest,
  ReviewRubricDeleteResult,
  ReviewRubricMutationResult,
  ReviewRubricPage,
  ReviewRubricUpdateRequest,
  ReviewScoreSaveRequest,
  ReviewScoreSaveResult,
  ReviewSubmitRequest,
  ReviewSubmitResult,
  WorkMaterialSaveRequest,
} from '../types/review'

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>

const put = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.put(url, data, config) as unknown as Promise<T>

const patch = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.patch(url, data, config) as unknown as Promise<T>

const del = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.delete(url, config) as unknown as Promise<T>

const idempotencyConfig = (
  idempotencyKey: string,
  params?: Record<string, string | number>,
): AxiosRequestConfig => ({
  headers: { 'Idempotency-Key': idempotencyKey },
  params,
})

export const createReviewIdempotencyKey = (): string => crypto.randomUUID()

export function getReviewConfigErrorMessage(
  error: unknown,
  fallback = '操作失败，请稍后重试。',
): string {
  const message = getApiErrorMessage(error, fallback)
  const internal = message.includes('系统内部错误')
    || message.includes('无法识别的响应')
    || /^请求失败（HTTP 5\d\d）$/.test(message)
    || (error instanceof ApiError && error.code === 50000)
  return internal ? fallback : message
}

export function getReviewerTaskErrorMessage(
  error: unknown,
  fallback = '评审任务操作失败，请稍后重试。',
): string {
  const raw = error instanceof Error ? error.message : getApiErrorMessage(error, fallback)
  if (error instanceof ApiError) {
    if (error.status === 404 || error.code === 40404) {
      return '评审任务不存在、已取消，或当前账号无权查看。'
    }
    if (error.status === 403) {
      return '当前账号无权处理该评审任务。'
    }
    if (error.status === 429) {
      return '操作过于频繁，请稍后再试。'
    }
    if (error.status === 503 || error.code === 50003) {
      return '服务暂时不可用，请稍后重试。'
    }
    if (error.code === 20001 || error.status === 409) {
      if (raw.includes('版本') || raw.includes('已变化')) {
        return '评分已在其他页面更新，请重新加载最新内容后再继续。'
      }
      if (raw.includes('窗口') || raw.includes('截止') || raw.includes('评审开始')) {
        return '当前不在评分时间内，暂时不能修改评分。'
      }
      if (raw.includes('有效评分维度') || raw.includes('评分维度')) {
        return '还有评分维度未填写完整，请检查全部维度后再确认。'
      }
      if (raw.includes('取消')) {
        return '评审任务已取消，不能再修改评分。'
      }
      if (raw.includes('不可修改') || raw.includes('锁定')) {
        return '评分任务已锁定或不可修改，请重新加载确认最新状态。'
      }
      return '当前评分状态不允许此操作，请重新加载确认后重试。'
    }
  }
  const internal = raw.includes('系统内部错误')
    || raw.includes('无法识别的响应')
    || /^请求失败（HTTP 5\d\d）$/.test(raw)
    || (error instanceof ApiError && error.code === 50000)
  return internal ? fallback : raw
}

export const getEditionWorkPolicyConfig = (
  editionId: string,
): Promise<EditionWorkPolicyConfig> =>
  get(`/editions/${encodeURIComponent(editionId)}/work-policy/manage`)

export const saveEditionWorkPolicyConfig = (
  editionId: string,
  payload: WorkMaterialSaveRequest,
  idempotencyKey: string,
): Promise<EditionWorkPolicyConfig> =>
  patch(
    `/editions/${encodeURIComponent(editionId)}/work-policy`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const listEditionRubrics = (editionId: string): Promise<ReviewRubricPage> =>
  get(`/editions/${encodeURIComponent(editionId)}/rubrics`)

export const createEditionRubric = (
  editionId: string,
  payload: ReviewRubricCreateRequest,
  idempotencyKey: string,
): Promise<ReviewRubricMutationResult> =>
  post(
    `/editions/${encodeURIComponent(editionId)}/rubrics`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const updateEditionRubric = (
  rubricId: string,
  payload: ReviewRubricUpdateRequest,
  idempotencyKey: string,
): Promise<ReviewRubricMutationResult> =>
  patch(
    `/rubrics/${encodeURIComponent(rubricId)}`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const deleteEditionRubric = (
  rubricId: string,
  rubricVersion: number,
  idempotencyKey: string,
): Promise<ReviewRubricDeleteResult> =>
  del(
    `/rubrics/${encodeURIComponent(rubricId)}`,
    idempotencyConfig(idempotencyKey, { rubric_version: rubricVersion }),
  )

export const listReviewAssignments = (
  params: ReviewAssignmentQuery = {},
): Promise<ReviewAssignmentPage> =>
  get('/review-assignments', { params })

export const createReviewAssignments = (
  payload: ReviewAssignmentCreateRequest,
  idempotencyKey: string,
): Promise<ReviewAssignmentCreateResult> =>
  post('/review-assignments', payload, idempotencyConfig(idempotencyKey))

export const listAvailableReviewers = (
  submissionId: string,
  params: { q?: string; size?: number } = {},
): Promise<AvailableReviewerPage> =>
  get(`/submissions/${encodeURIComponent(submissionId)}/available-reviewers`, { params })

export const cancelReviewAssignment = (
  assignmentId: string,
  payload: ReviewAssignmentCancelRequest,
  idempotencyKey: string,
): Promise<ReviewAssignmentCancelResult> =>
  post(
    `/review-assignments/${encodeURIComponent(assignmentId)}/cancel`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const getBlindSubmission = (
  assignmentId: string,
): Promise<BlindSubmissionDetail> =>
  get(`/review-assignments/${encodeURIComponent(assignmentId)}`)

export const saveReviewScores = (
  assignmentId: string,
  payload: ReviewScoreSaveRequest,
  idempotencyKey: string,
): Promise<ReviewScoreSaveResult> =>
  put(
    `/review-assignments/${encodeURIComponent(assignmentId)}/scores`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const submitReviewAssignment = (
  assignmentId: string,
  payload: ReviewSubmitRequest,
  idempotencyKey: string,
): Promise<ReviewSubmitResult> =>
  post(
    `/review-assignments/${encodeURIComponent(assignmentId)}/submit`,
    payload,
    idempotencyConfig(idempotencyKey),
  )

export const listReviewProgress = (
  editionId: string,
  params: ReviewProgressQuery = {},
): Promise<ReviewProgressPage> =>
  get(`/editions/${encodeURIComponent(editionId)}/review-progress`, { params })

export const getReviewRanking = (
  editionId: string,
  topN?: number,
): Promise<ReviewRankingData> => {
  const url = `/editions/${encodeURIComponent(editionId)}/review-ranking`
  return topN === undefined
    ? get(url)
    : get(url, { params: { top_n: topN } })
}

export async function downloadReviewRanking(
  editionId: string,
  topN?: number,
): Promise<void> {
  const url = reviewRankingExportUrl(editionId, topN)
  let response = await requestReviewRankingFile(url)
  if (response.status === 401) {
    await refreshAccessToken()
    response = await requestReviewRankingFile(url)
  }
  if (!response.ok) {
    throw await rankingFileError(response, '评审成绩排名导出失败，请稍后重试。')
  }
  const contentType = response.headers.get('content-type')?.toLowerCase() ?? ''
  if (contentType.includes('application/json')) {
    throw await rankingFileError(response, '评审成绩排名导出响应格式异常。')
  }
  const filename = filenameFromContentDisposition(
    response.headers.get('content-disposition'),
  ) ?? fallbackRankingFilename(topN)
  const blob = await response.blob()
  triggerBrowserDownload(blob, filename)
}

function reviewRankingExportUrl(editionId: string, topN?: number): string {
  const path = `${API_BASE_URL}/editions/${encodeURIComponent(editionId)}/review-ranking/export`
  return topN === undefined ? path : `${path}?top_n=${encodeURIComponent(String(topN))}`
}

function requestReviewRankingFile(url: string): Promise<Response> {
  const token = getAccessToken()
  return fetch(url, {
    method: 'GET',
    headers: token ? { Authorization: `Bearer ${token}` } : undefined,
    credentials: 'same-origin',
    cache: 'no-store',
  })
}

async function rankingFileError(
  response: Response,
  fallback: string,
): Promise<ApiError> {
  let text = ''
  try {
    text = await response.text()
  } catch {
    // The response body may already be closed by the browser.
  }
  const envelope = parseErrorRecord(text)
  if (envelope && envelope.code !== null && envelope.message !== null) {
    return new ApiError(envelope.message, {
      code: envelope.code,
      status: response.status,
      traceId: envelope.traceId,
      details: envelope.details,
    })
  }
  if (response.status === 401) {
    return new ApiError('登录状态已失效，请重新登录', { status: response.status })
  }
  if (response.status === 403) {
    return new ApiError('当前账号无权导出评审成绩排名', { status: response.status })
  }
  if (response.status === 404) {
    return new ApiError('届次不存在或当前账号无权访问', { status: response.status })
  }
  if (response.status === 429) {
    return new ApiError('操作过于频繁，请稍后再试', {
      code: 40001,
      status: response.status,
    })
  }
  if (response.status >= 500) {
    return new ApiError('服务暂时不可用，请稍后重试', { status: response.status })
  }
  return new ApiError(fallback, { status: response.status })
}

function parseErrorRecord(text: string): {
  code: number | null
  message: string | null
  traceId: string | null
  details: unknown
} | null {
  if (!text) return null
  try {
    const parsed: unknown = JSON.parse(text)
    if (!parsed || typeof parsed !== 'object') return null
    const record = parsed as Record<string, unknown>
    return {
      code: typeof record.code === 'number' ? record.code : null,
      message: typeof record.message === 'string' ? record.message : null,
      traceId: typeof record.trace_id === 'string' ? record.trace_id : null,
      details: record.data,
    }
  } catch {
    return null
  }
}

function filenameFromContentDisposition(header: string | null): string | null {
  if (!header) return null
  const extended = header.match(/filename\*\s*=\s*(?:UTF-8'')?([^;]+)/i)
  if (extended?.[1]) {
    const decoded = decodeDownloadFilename(extended[1])
    if (decoded) return decoded
  }
  const quoted = header.match(/filename\s*=\s*"([^"]+)"/i)
  if (quoted?.[1]) {
    const decoded = decodeDownloadFilename(quoted[1])
    if (decoded) return decoded
  }
  const plain = header.match(/filename\s*=\s*([^;]+)/i)
  return plain?.[1] ? decodeDownloadFilename(plain[1]) : null
}

function decodeDownloadFilename(value: string): string {
  const raw = value.trim().replace(/^"(.*)"$/, '$1')
  let decoded = raw
  try {
    decoded = decodeURIComponent(raw)
  } catch {
    decoded = raw
  }
  return decoded.replace(/[\\/\r\n\u0000-\u001f\u2028\u2029]/g, '').trim()
}

function fallbackRankingFilename(topN?: number): string {
  return topN === undefined
    ? '评审成绩排名-全部.xlsx'
    : `评审成绩排名-前${topN}.xlsx`
}

function triggerBrowserDownload(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = filename
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}
