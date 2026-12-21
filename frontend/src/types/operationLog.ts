/**
 * 操作日志前端类型定义。
 * 字段以 docs/api/openapi-v1.json（EP-010 / EP-122）为唯一事实源。
 */

/**
 * EP-010 操作日志分页查询参数。
 *
 * 所有字段都是可选过滤条件；created_from/created_to 必须成对提供，时间值由页面转换成
 * 带时区的 ISO 字符串。result 既可以是 SUCCESS/0，也可以是 1～999999 的错误码文本。
 */
export interface OperationLogListQuery {
  /** 页码，默认 1。 */
  page?: number
  /** 每页条数，默认 20，最大 100。 */
  size?: number
  /** 排序表达式，例如 -created_at,-id。 */
  sort?: string
  /** 操作人 ID。 */
  user_id?: string
  /** 业务模块编码。 */
  module?: string
  /** 操作编码或名称。 */
  operation?: string
  /** 执行结果：SUCCESS、0 或业务错误码。 */
  result?: string
  /** 服务端请求追踪号。 */
  trace_id?: string
  /** 查询开始时刻 ISO 字符串，包含。 */
  created_from?: string
  /** 查询结束时刻 ISO 字符串，不包含。 */
  created_to?: string
}

/** EP-010 操作日志列表项，不包含大字段 params。 */
export interface OperationLogItem {
  /** 日志主键，字符串传输避免大整数精度问题。 */
  id: string
  /** 操作人 ID，匿名操作为 null。 */
  user_id: string | null
  /** 业务模块编码。 */
  module: string
  /** 操作编码。 */
  operation: string
  /** SUCCESS 或数字错误码。 */
  result: string
  /** 不含查询参数的请求路径。 */
  request_uri: string | null
  /** 追踪号，可直接用于复制排查。 */
  trace_id: string | null
  /** 请求耗时毫秒。 */
  duration_ms: number | null
  /** 服务端返回的创建时间。 */
  created_at: string
}

/** EP-010 操作日志分页结果。 */
export interface OperationLogPage {
  /** 当前页日志摘要。 */
  items: OperationLogItem[]
  /** 符合条件的总记录数。 */
  total: number
  /** 当前页码。 */
  page: number
  /** 当前每页条数。 */
  size: number
  /** 是否存在下一页。 */
  has_more: boolean
}

/**
 * EP-122 操作日志详情。
 *
 * params 是服务端已脱敏的 JSON 文本，仅用于只读展示；前端不会把它作为配置或脚本执行。
 */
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
