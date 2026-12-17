import type { AxiosRequestConfig } from 'axios'
import request from './request'
import type {
  OperationLogDetail,
  OperationLogListQuery,
  OperationLogPage,
} from '../types/operationLog'

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

/** EP-010 分页查询操作日志 */
export const listOperationLogs = (
  params: OperationLogListQuery,
): Promise<OperationLogPage> =>
  get<OperationLogPage>('/operation-logs', { params })

/** EP-122 查询操作日志详情 */
export const getOperationLogDetail = (
  logId: string,
): Promise<OperationLogDetail> =>
  get<OperationLogDetail>(`/operation-logs/${encodeURIComponent(logId)}`)
