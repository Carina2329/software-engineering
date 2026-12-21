import type { AxiosRequestConfig } from 'axios'
import request from './request'
import type {
  OperationLogDetail,
  OperationLogListQuery,
  OperationLogPage,
} from '../types/operationLog'

/** 只读 GET 包装，响应已经由 request.ts 解包为业务数据。 */
const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

/**
 * EP-010 分页查询操作日志。
 *
 * 页面只把已校验的条件对象传入这里，不在 API 层拼接 URL，也不直接拼接查询字符串。
 */
export const listOperationLogs = (
  params: OperationLogListQuery,
): Promise<OperationLogPage> =>
  get<OperationLogPage>('/operation-logs', { params })

/**
 * EP-122 查询操作日志详情。
 *
 * logId 在拼接路径前做 URI 编码；返回的 params 已是服务端二次脱敏后的只读 JSON 文本。
 */
export const getOperationLogDetail = (
  logId: string,
): Promise<OperationLogDetail> =>
  get<OperationLogDetail>(`/operation-logs/${encodeURIComponent(logId)}`)
