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

/**
 * 评审管理前端 API 封装。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>公共依赖：`code`（baseURL 已含 /api/v1，统一拆包 {code,message,data,trace_id}，401 时可调用 refreshAccessToken 刷新 Access Token）。</li>
 *   <li>本文件覆盖评审管理各子功能；其中“评审成绩排名与 Excel 导出”（EP-120 / EP-121）相关函数：
 *       <ul>
 *         <li>`link` —— EP-120 GET /api/v1/editions/{edition_id}/review-ranking（权限 review:result:view）</li>
 *         <li>`link` —— EP-121 GET /api/v1/editions/{edition_id}/review-ranking/export（权限 review:result:view）</li>
 *         <li>私有辅助：`link`、`link`、`link`、
 *             `link`、`link`、`link`、
 *             `link`、`link`</li>
 *       </ul>
 *   </li>
 *   <li>其余函数（评分维度、评审指派、盲评打分、进度等）属于评审打分模块，不在这四个功能的注释范围内。</li>
 * </ul>
 *
 * <p><b>【功能实现说明（排名/导出部分）】</b></p>
 * <ul>
 *   <li>为什么导出不走公共 request 拦截器：xlsx 是二进制流，成功响应不是统一 JSON 信封，因此用原生 fetch
 *       直接拿 Response，手动加 Authorization 头；同时手动关闭浏览器缓存（cache: 'no-store'）。</li>
 *   <li>401 重试：先请求一次，若返回 401 则调用 refreshAccessToken() 刷新后再请求一次，避免导出时 Token 恰好过期失败。</li>
 *   <li>错误响应仍是统一 JSON 信封（如 409 评分异常 / 403 无权限 / 404 届次不存在），所以失败分支读取 text 解析 code/message/trace_id。</li>
 *   <li>文件名：优先解析后端 Content-Disposition 的 filename*（UTF-8 中文原名，RFC 5987），其次 filename="..."，
 *       最后回退到前端拼装名；解码后过滤路径分隔符与控制字符，防止响应头注入。</li>
 *   <li>下载方式：把 Blob 转成 Object URL，创建一个隐藏的 a[download] 触发浏览器下载，随后立即 revokeObjectURL。</li>
 * </ul>
 */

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
      if (raw.includes('尚未冻结') || raw.includes('未冻结')) {
        return '评分维度尚未完成冻结，请联系管理员处理。'
      }
      if (raw.includes('配置不存在') || raw.includes('配置尚未')) {
        return '评分维度配置尚未完成，请联系管理员处理。'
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

/**
 * EP-120 查询评审成绩排名预览。
 * 调用接口：GET /api/v1/editions/{edition_id}/review-ranking（后端 ReviewRankingController#ranking，权限 review:result:view）。
 * 参数：editionId 做 encodeURIComponent 编码；topN 未传（“全部”范围）时不带查询参数，
 *      传入时序列化为 ?top_n=<正整数>（后端要求 1～10000）。
 * 实现：走公共 request 实例，返回拆包后的 ReviewRankingData
 *      {edition_id, edition_name?, completed_count, export_count, items[{rank_no, school_name, team_name, member_names, average_score, submission_id}]}。
 */
export const getReviewRanking = (
  editionId: string,
  topN?: number,
): Promise<ReviewRankingData> => {
  const url = `/editions/${encodeURIComponent(editionId)}/review-ranking`
  return topN === undefined
    ? get(url)
    : get(url, { params: { top_n: topN } })
}

/**
 * EP-121 下载评审成绩排名 Excel。
 * 调用接口：GET /api/v1/editions/{edition_id}/review-ranking/export（后端 ReviewRankingController#export，权限 review:result:view）。
 * 流程：① 拼 URL（reviewRankingExportUrl）→ ② 带 Bearer 头原生 fetch（requestReviewRankingFile）
 *      → ③ 若 401 则刷新 Access Token 后重试一次 → ④ 非 2xx 或响应 Content-Type 是 application/json（说明后端返回了统一错误信封）
 *      时抛 ApiError（rankingFileError）→ ⑤ 从 Content-Disposition 解析文件名（失败时用 fallbackRankingFilename）
 *      → ⑥ response.blob() 后由 triggerBrowserDownload 触发浏览器“另存为”。
 * 注意：后端在同一事务里生成 Excel 并写成功审计，409 表示无完成作品/评分或成员数据异常，不会输出损坏文件。
 */
export async function downloadReviewRanking(
  editionId: string,
  topN?: number,
): Promise<void> {
  const url = reviewRankingExportUrl(editionId, topN)
  let response = await requestReviewRankingFile(url)
  if (response.status === 401) {
    // Access Token 过期：刷新后重放一次（Refresh Token 失效时 refreshAccessToken 内部会按未登录处理）
    await refreshAccessToken()
    response = await requestReviewRankingFile(url)
  }
  if (!response.ok) {
    // 后端错误仍是统一 JSON 信封 {code,message,data,trace_id}，解析成 ApiError 供页面区分 403/409/404
    throw await rankingFileError(response, '评审成绩排名导出失败，请稍后重试。')
  }
  const contentType = response.headers.get('content-type')?.toLowerCase() ?? ''
  if (contentType.includes('application/json')) {
    // 防御：HTTP 200 但返回 JSON 说明不是 xlsx 文件，按格式异常处理，避免把错误 JSON 当 Excel 保存
    throw await rankingFileError(response, '评审成绩排名导出响应格式异常。')
  }
  const filename = filenameFromContentDisposition(
    response.headers.get('content-disposition'),
  ) ?? fallbackRankingFilename(topN)
  const blob = await response.blob()
  triggerBrowserDownload(blob, filename)
}

/**
 * 拼接 EP-121 导出的绝对 URL。
 * 实现：API_BASE_URL（默认 /api/v1） + /editions/{editionId}/review-ranking/export；
 * topN 为 undefined 时不带查询参数（导出全部），否则追加 ?top_n=<encodeURIComponent(topN)>。
 */
function reviewRankingExportUrl(editionId: string, topN?: number): string {
  const path = `${API_BASE_URL}/editions/${encodeURIComponent(editionId)}/review-ranking/export`
  return topN === undefined ? path : `${path}?top_n=${encodeURIComponent(String(topN))}`
}

/**
 * 用原生 fetch 请求导出接口（不走公共 Axios 实例，原因见文件头：响应体是二进制流）。
 * 实现：读取内存中的 Access Token，存在则加 Authorization: Bearer <token>；
 * credentials: 'same-origin' 携带同源 Cookie；cache: 'no-store' 禁止缓存带权限的结果文件。
 */
function requestReviewRankingFile(url: string): Promise<Response> {
  const token = getAccessToken()
  return fetch(url, {
    method: 'GET',
    headers: token ? { Authorization: `Bearer ${token}` } : undefined,
    credentials: 'same-origin',
    cache: 'no-store',
  })
}

/**
 * 把导出接口的非成功响应转换为 ApiError。
 * 实现：先读取响应文本；若能解析出统一信封（code 与 message 均为非空）则原样保留 code/status/trace_id/data；
 * 否则按 HTTP 状态码映射兜底文案（401 未登录 / 403 无导出权限 / 404 届次不存在或无权 / 429 限流 code=40001 / 5xx 服务不可用）。
 */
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

/**
 * 把响应文本解析为统一错误信封 {code, message, trace_id, data}。
 * 实现：JSON.parse 失败或不是对象时返回 null；逐字段做类型校验，缺失字段用 null 占位，data 作为 details 透传。
 */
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

/**
 * 从 Content-Disposition 响应头解析下载文件名。
 * 实现顺序与后端 ReviewRankingController#contentDisposition 的写法对应：
 * ① 优先 filename*=UTF-8''<URL 编码的中文名>（RFC 5987，现代浏览器与后端均会给出）；
 * ② 其次 filename="<值>"（引号包裹的 ASCII 回退名）；
 * ③ 最后 filename=<值>（无引号形式）。每个分支都经过 decodeDownloadFilename 解码与清洗。
 */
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

/**
 * 解码并清洗文件名：去空白与首尾双引号 → decodeURIComponent（失败则保持原文，如把 %20 还原为空格后的中文名）
 * → 删除路径分隔符 \ /、回车换行、控制字符和 Unicode 行分隔符，防止目录穿越或响应头注入。
 */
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

/** 后端未给出 Content-Disposition 时的兜底文件名：全部 → “评审成绩排名-全部.xlsx”，前 N → “评审成绩排名-前N.xlsx”。 */
function fallbackRankingFilename(topN?: number): string {
  return topN === undefined
    ? '评审成绩排名-全部.xlsx'
    : `评审成绩排名-前${topN}.xlsx`
}

/**
 * 触发浏览器下载 Blob。
 * 实现：URL.createObjectURL(blob) 生成临时地址 → 动态创建 <a download=filename> → 插入 body 并 click()
 * → 移除节点 → setTimeout(0) 后 revokeObjectURL 释放内存。
 */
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
