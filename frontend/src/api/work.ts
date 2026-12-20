import type { AxiosRequestConfig } from 'axios'
import request, { ApiError, getApiErrorMessage, refreshAccessToken } from './request'
import { authTokenData, getAccessToken } from '../auth/tokenManager'
import { defaultFileUploadCoordinator } from '../upload/fileUploadCoordinator'
import {
  UploadAbortedError,
  UploadStillMergingError,
} from '../upload/contracts'
import { API_BASE_URL } from './base'
import type { ContestTopicItem } from '../types/contest'
import type {
  BatchUploadResponse,
  StudentWorkPolicy,
  WorkFileSetRequest,
  WorkMaterialFilesResponse,
  WorkSubmissionForm,
  WorkSubmissionContentRequest,
  WorkSubmissionCreateRequest,
  WorkSubmissionDetail,
  WorkSubmissionPage,
  WorkSubmissionPageQuery,
  WorkSubmissionUpdateRequest,
  WorkSubmissionVersionResult,
} from '../types/work'

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>
const post = <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>
const put = <T>(url: string, data?: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.put(url, data, config) as unknown as Promise<T>
const patch = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.patch(url, data, config) as unknown as Promise<T>
const remove = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.delete(url, config) as unknown as Promise<T>

const idempotencyConfig = (key: string): AxiosRequestConfig => ({
  headers: { 'Idempotency-Key': key },
})

/**
 * 小文件批量上传与大文件分片上传的分界。
 *
 * 小于等于 20 MiB 时使用 EP-045 multipart 一次请求，减少小文件的任务开销；大于该阈值时
 * 交给 FileUploadCoordinator 走 EP-046～EP-049，从而支持大文件摘要、并发分片、暂停和刷新恢复。
 */
export const SMALL_FILE_UPLOAD_THRESHOLD = 20 * 1024 * 1024

/** 创建新幂等键；正常写操作和上传初始化/合并都使用随机 UUID，不在网络重试时重新生成。 */
export const createWorkIdempotencyKey = (): string => crypto.randomUUID()

/**
 * 统一把作品/上传错误转换为用户可读文案。
 *
 * 优先读取后端统一业务码：401、403、404、429、503 和 409 按场景映射；上传暂停和合并中异常
 * 保留领域文案；没有响应或底层运行时错误统一回退，避免把系统内部错误展示给学生。
 */
export const getWorkErrorMessage = (error: unknown, fallback = '作品操作失败'): string => {
  const sanitize = (message: string): string => (
    /系统内部错误|50000|系统异常|internal server error|request failed|network error/i.test(message)
      ? fallback
      : message
  )
  if (error instanceof ApiError) {
    if (error.status === 401) return '登录状态已失效，请重新登录'
    if (error.status === 403) return sanitize(error.message || '当前账号无权执行该操作')
    if (error.status === 404) return sanitize(error.message || '作品或附件不存在，或不在可见范围内')
    if (error.status === 429) return '操作过于频繁，请稍后再试'
    if (error.status === 503) return '服务暂时不可用，请稍后重试'
    if (error.status === 409) {
      if (error.code === 40002) return '请求正在处理中，请勿重复提交'
      return sanitize(error.message || '作品状态或数据版本已变化，请刷新后重试')
    }
    if (error.status === 400) return sanitize(error.message || '请检查作品填写内容')
  }
  if (error instanceof UploadAbortedError || error instanceof UploadStillMergingError) {
    return error.message
  }
  return sanitize(getApiErrorMessage(error, fallback))
}

export const getStudentWorkPolicy = (editionId: string): Promise<StudentWorkPolicy> =>
  get(`/editions/${encodeURIComponent(editionId)}/work-policy`)

export const listWorkSubmissions = (
  editionId: string,
  params: WorkSubmissionPageQuery = {},
): Promise<WorkSubmissionPage> =>
  get(`/editions/${encodeURIComponent(editionId)}/submissions`, { params })

export const getWorkSubmission = (submissionId: string): Promise<WorkSubmissionDetail> =>
  get(`/submissions/${encodeURIComponent(submissionId)}`)

export const createWorkSubmission = (
  teamId: string,
  payload: WorkSubmissionCreateRequest,
  key: string,
): Promise<WorkSubmissionVersionResult> =>
  post(`/teams/${encodeURIComponent(teamId)}/submissions`, payload, idempotencyConfig(key))

export const updateWorkSubmission = (
  submissionId: string,
  payload: WorkSubmissionUpdateRequest,
  key: string,
): Promise<WorkSubmissionVersionResult> =>
  patch(`/submissions/${encodeURIComponent(submissionId)}`, payload, idempotencyConfig(key))

export const submitWorkSubmission = (
  submissionId: string,
  version: number,
  key: string,
): Promise<WorkSubmissionVersionResult> =>
  post(`/submissions/${encodeURIComponent(submissionId)}/submit`, { version }, idempotencyConfig(key))

export const withdrawWorkSubmission = (
  submissionId: string,
  version: number,
  key: string,
): Promise<WorkSubmissionVersionResult> =>
  post(`/submissions/${encodeURIComponent(submissionId)}/withdraw`, { version }, idempotencyConfig(key))

export const setWorkSubmissionMaterialFiles = (
  submissionId: string,
  submissionMaterialId: string,
  payload: WorkFileSetRequest,
  key: string,
): Promise<WorkMaterialFilesResponse> =>
  put(
    `/submissions/${encodeURIComponent(submissionId)}/materials/${encodeURIComponent(submissionMaterialId)}/files`,
    payload,
    idempotencyConfig(key),
  )

export const removeWorkSubmissionMaterialFile = (
  submissionId: string,
  submissionMaterialId: string,
  fileId: string,
  version: number,
  key: string,
): Promise<WorkMaterialFilesResponse> =>
  remove(
    `/submissions/${encodeURIComponent(submissionId)}/materials/${encodeURIComponent(submissionMaterialId)}/files/${encodeURIComponent(fileId)}`,
    {
      params: { version },
      headers: { 'Idempotency-Key': key },
    },
  )

export const listWorkTopics = (trackId: string): Promise<ContestTopicItem[]> =>
  get(`/tracks/${encodeURIComponent(trackId)}/topics`)

export function createWorkSubmissionPayload(
  values: WorkSubmissionForm,
): WorkSubmissionCreateRequest {
  return contentFields(values)
}

export function updateWorkSubmissionPayload(
  values: WorkSubmissionForm,
  version: number,
): WorkSubmissionUpdateRequest {
  return {
    ...contentFields(values),
    version,
    material_urls: Object.entries(values.material_urls).map(
      ([submissionMaterialId, value]) => ({
        submission_material_id: submissionMaterialId,
        url_value: value.trim() || null,
      }),
    ),
  }
}

function contentFields(
  values: WorkSubmissionForm,
): WorkSubmissionContentRequest {
  return {
    work_title: values.work_title?.trim() || '',
    summary: values.summary?.trim() || '',
    topic_id: values.topic_id || null,
    project_name: values.project_name?.trim() || null,
    project_direction: values.project_direction?.trim() || null,
    project_description: values.project_description?.trim() || null,
    tech_keywords: values.tech_keywords?.trim() || null,
    innovation_summary: values.innovation_summary?.trim() || null,
  }
}

export async function uploadWorkFile(
  file: File,
  onProgress?: (percent: number) => void,
  options: { signal?: AbortSignal; userId?: string } = {},
): Promise<string> {
  // 小文件走单请求 multipart；每个文件独立失败，取 results[0] 作为本次单文件结果。
  if (file.size <= SMALL_FILE_UPLOAD_THRESHOLD) {
    const formData = new FormData()
    formData.append('files', file)
    formData.append('purpose', 'WORK')
    const response = await request.post<BatchUploadResponse>('/files/batch', formData)
    const result = response.results?.[0]
    if (!result?.success || !result.file_id) {
      throw new Error(result?.error || '文件上传失败')
    }
    onProgress?.(100)
    return result.file_id
  }

  // 大文件必须知道当前用户才能在 localStorage 中隔离断点；令牌失效时让调用方重新登录。
  const userId = options.userId ?? authTokenData.value?.user.id
  if (!userId) {
    throw new Error('登录状态已失效，请重新登录')
  }
  // 大文件不在这里拼分片，统一由协调器处理摘要、持久化断点、并发上传、合并轮询和取消。
  const result = await defaultFileUploadCoordinator.upload({
    file,
    userId,
    signal: options.signal,
    onProgress: (progress) => onProgress?.(progress.percent),
  })
  return result.fileId
}

/**
 * 下载作品文件。
 *
 * 使用原生 fetch 以便接收二进制流并正确利用后端 EP-050 的 Authorization 头；
 * 若 Access Token 返回 401，按认证契约刷新一次后重试。下载结束后释放 Object URL，避免内存泄漏。
 */
export async function downloadWorkFile(fileId: string, fileName: string): Promise<void> {
  let response = await requestFile(fileId)
  if (response.status === 401) {
    await refreshAccessToken()
    response = await requestFile(fileId)
  }
  if (!response.ok) {
    throw new Error(response.status === 404 ? '文件不存在或无权下载' : '文件下载失败')
  }
  const blob = await response.blob()
  const url = URL.createObjectURL(blob)
  const anchor = document.createElement('a')
  anchor.href = url
  anchor.download = fileName
  document.body.appendChild(anchor)
  anchor.click()
  anchor.remove()
  setTimeout(() => URL.revokeObjectURL(url), 0)
}

/** 通过 API 基地址拼接下载路径，并对 fileId 做 URI 编码，不把存储路径暴露给前端。 */
function requestFile(fileId: string): Promise<Response> {
  const token = getAccessToken()
  return fetch(`${API_BASE_URL}/files/${encodeURIComponent(fileId)}/content`, {
    headers: token ? { Authorization: `Bearer ${token}` } : undefined,
  })
}
