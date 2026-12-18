/**
 * 操作日志前端类型定义。
 * 字段以 docs/api/openapi-v1.json（EP-010 / EP-122）为唯一事实源。
 */

/** EP-010 操作日志分页查询参数 */
export interface OperationLogListQuery {
  page?: number
  size?: number
  sort?: string
  user_id?: string
  module?: string
  operation?: string
  result?: string
  trace_id?: string
  created_from?: string
  created_to?: string
}

/** EP-010 操作日志列表项 */
export interface OperationLogItem {
  id: string
  user_id: string | null
  module: string
  operation: string
  result: string
  request_uri: string | null
  trace_id: string | null
  duration_ms: number | null
  created_at: string
}

/** EP-010 操作日志分页结果 */
export interface OperationLogPage {
  items: OperationLogItem[]
  total: number
  page: number
  size: number
  has_more: boolean
}

/** EP-122 操作日志详情 */
export interface OperationLogDetail {
  id: string
  user_id: string | null
  module: string
  operation: string
  result: string
  request_uri: string | null
  request_method: string | null
  ip: string | null
  duration_ms: number | null
  trace_id: string | null
  params: string | null
  created_at: string
}
