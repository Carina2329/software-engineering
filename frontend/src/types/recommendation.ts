import type { ContestLevel } from './contest'

export interface DictionaryItem {
  label: string
  value: string
  sort_no: number
}

export interface ContestDetailViewedRequest {
  event_id: string
  contest_id: string
  client_ts?: string | null
}

export interface PreferredCategory {
  category: string
  category_name: string
  view_count: number
  reason: string
}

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

export interface RecommendationResponse {
  preferred_category: PreferredCategory | null
  recommendations: RecommendedEdition[]
  generated_at: string
}

export const CONTEST_CATEGORY_DICT_CODE = 'CONTEST_CATEGORY'
