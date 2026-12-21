/**
 * 管理员平台运行总览（大屏）类型定义。
 *
 * 覆盖 HTTP 总览快照、WebSocket 一次性票据与推送消息协议。字段与后端
 * `/dashboard/overview` 返回结构一一对应，前端只负责展示与轻量结构校验，
 * 不重复定义或改写服务端的统计口径。
 */

/** 竞赛级别：校级、省级、国家级。 */
export type ContestLevel = 'SCHOOL' | 'PROVINCE' | 'NATIONAL'

/**
 * 大屏数据连接状态机。
 *
 * - idle：尚未启动或已停止；
 * - loading：首次通过 HTTP 加载快照；
 * - connecting：正在申请票据并建立 WebSocket；
 * - connected：连接可用，已收到通过协议校验的消息；
 * - reconnecting：断线或超时后等待重连，页面保留最近一次快照；
 * - disconnected：断开状态保留值，当前组合式函数以 reconnecting 表示重试中；
 * - forbidden：无访问权限（HTTP 403 或 WebSocket 关闭码 4403），不再重连；
 * - error：首次加载失败且尚无任何可展示快照。
 */
export type DashboardConnectionState =
  | 'idle'
  | 'loading'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'disconnected'
  | 'forbidden'
  | 'error'

/** 大屏顶部四张核心指标卡的数据。 */
export interface DashboardSummary {
  /** 有效学校数：已启用且学校信息完整。 */
  effective_school_count: number
  /** 有效用户数：已启用的有效账号。 */
  active_user_count: number
  /** 当前开放报名届次数：正在报名且尚未截止。 */
  registering_edition_count: number
  /** 待审核学校归属申请数。 */
  pending_affiliation_count: number
}

/** 按竞赛级别统计的已发布届次数量。 */
export interface DashboardLevelDistribution {
  // 竞赛级别：SCHOOL/PROVINCE/NATIONAL 之一。
  level: ContestLevel
  // 该级别下已发布的届次数量。
  count: number
}

/** 赛事运行摘要，对应赛事运行面板。 */
export interface DashboardContestOperations {
  /** 竞赛系列总数。 */
  contest_series_count: number
  /** 已发布届次总数，同时作为各级别占比条的分母。 */
  published_edition_count: number
  /** 各级别已发布届次分布。 */
  level_distribution: DashboardLevelDistribution[]
}

/** 省份学校分布项，用于横向条形图。 */
export interface DashboardProvinceSchool {
  // 省份行政区划代码，用于唯一标识省份。
  province_code: string
  // 省份中文名称，横向条形图类目轴展示用。
  province_name: string
  /** 该省份下的有效学校数量。 */
  school_count: number
}

/** 角色用户分布项，用于环形图。 */
export interface DashboardUserRole {
  // 角色编码，后端角色的唯一标识。
  role_code: string
  // 角色中文名称，环形图图例与提示框展示用。
  role_name: string
  /** 拥有该角色的用户数量。 */
  user_count: number
}

/** 近期报名截止届次项。 */
export interface DashboardDeadline {
  // 届次 ID，列表渲染 key 与排查定位使用。
  edition_id: string
  // 届次名称。
  edition_name: string
  // 所属竞赛系列名称。
  contest_name: string
  // 竞赛级别，模板中映射为中文标签。
  level: ContestLevel
  /** 报名截止时间，后端返回的时间字符串，展示时统一按 Asia/Shanghai 格式化。 */
  register_deadline: string
}

/** 一次完整的平台运行总览快照。 */
export interface DashboardOverview {
  /** 服务端生成快照的时间，展示时统一转换为 Asia/Shanghai 时区。 */
  generated_at: string
  /** 数据来源标识，原样透传展示或排查使用。 */
  data_source: string
  // 顶部四张核心指标卡的数据。
  summary: DashboardSummary
  // 赛事运行摘要，赛事运行面板数据源。
  contest_operations: DashboardContestOperations
  // 省份学校分布，横向条形图数据源。
  province_schools: DashboardProvinceSchool[]
  // 用户角色分布，环形图数据源。
  user_roles: DashboardUserRole[]
  // 近期报名截止届次，列表数据源。
  upcoming_deadlines: DashboardDeadline[]
}

/** WebSocket 握手票据，由 `POST /dashboard/ws-ticket` 签发。 */
export interface DashboardTicket {
  // 一次性 WebSocket 握手票据，拼到 `/ws/dashboard?ticket=...` 查询参数中。
  ticket: string
  /** 票据过期时间，过期后需重新申请。 */
  expires_at: string
}

/** 服务端在连接建立后下发的确认消息，`data` 固定为 null。 */
export interface DashboardConnectedMessage {
  // 消息类型固定为连接确认。
  type: 'CONNECTED'
  // 协议版本固定为 1，前端只接受该版本。
  version: 1
  // 服务端下发该确认消息的时间。
  generated_at: string
  // 连接确认消息不携带业务数据，固定为 null。
  data: null
}

/** 服务端推送的完整总览快照消息，会整体替换前端当前快照。 */
export interface DashboardOverviewMessage {
  // 消息类型固定为总览快照推送。
  type: 'DASHBOARD_OVERVIEW'
  // 协议版本固定为 1。
  version: 1
  // 服务端生成该快照消息的时间。
  generated_at: string
  // 完整的平台运行总览快照。
  data: DashboardOverview
}

/** 服务端推送消息联合类型；仅 `version === 1` 的消息会被接受。 */
export type DashboardWebSocketMessage =
  // 连接确认消息。
  | DashboardConnectedMessage
  // 总览快照推送消息。
  | DashboardOverviewMessage
