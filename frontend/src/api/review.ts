import type { AxiosRequestConfig } from 'axios'
import request, { ApiError, getApiErrorMessage } from './request'
import type {
  AvailableReviewerPage,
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
  WorkMaterialSaveRequest,
} from '../types/review'

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>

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

export const listReviewProgress = (
  editionId: string,
  params: ReviewProgressQuery = {},
): Promise<ReviewProgressPage> =>
  get(`/editions/${encodeURIComponent(editionId)}/review-progress`, { params })
