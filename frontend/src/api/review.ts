import type { AxiosRequestConfig } from 'axios'
import request, { ApiError, getApiErrorMessage } from './request'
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
