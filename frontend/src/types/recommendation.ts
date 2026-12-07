import type { ContestLevel } from './contest'

/** EP-009 返回的竞赛分类字典项。 */
export interface DictionaryItem {
  label: string
  value: string
  sort_no: number
}

/**
 * EP-100 行为上报请求。
 *
 * event_id 标识“一次逻辑浏览”，不是每次网络重试都重新生成；contest_id 指向竞赛
 * 系列，服务端会重新查询分类和访问权限，前端不能自行提交分类或 user_id。
 */
export interface ContestDetailViewedRequest {
  event_id: string
  contest_id: string
  client_ts?: string | null
}

/** EP-101 返回的当前偏好分类。 */
export interface PreferredCategory {
  category: string
  category_name: string
  /** 最近 7 天内已完成 Flink 窗口的浏览次数合计。 */
  view_count: number
  reason: string
}

/**
 * 一条具体届次推荐。
 *
 * preliminarily_eligible 只表示通过当前阶段可判断的初步条件，不代表正式报名
 * 一定成功；接口因此没有返回容易误导的 can_register。
 */
export interface RecommendedEdition {
  edition_id: string
  edition_name: string
  contest_id: string
  contest_name: string
  series_code: string
  level: ContestLevel
  category: string
  category_name: string
  register_deadline: string
  registration_open: boolean
  preliminarily_eligible: boolean
  reason: string
}

/** EP-101 完整响应；无偏好时 preferred_category 为 null、recommendations 为空。 */
export interface RecommendationResponse {
  preferred_category: PreferredCategory | null
  recommendations: RecommendedEdition[]
  generated_at: string
}

/** 竞赛分类字典编码，必须与后端字典定义保持一致。 */
export const CONTEST_CATEGORY_DICT_CODE = 'CONTEST_CATEGORY'
