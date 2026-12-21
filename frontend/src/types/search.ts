import type { ContestLevel, EditionStatus } from './contest'

export type SearchSuggestionType = 'CONTEST' | 'EDITION'

/** 竞赛名称联想项；business_id 是 contest_id。 */
export interface ContestSearchSuggestion {
  type: 'CONTEST'
  business_id: string
  text: string
}

/** 届次名称联想项；business_id 是 edition_id，并附带所属竞赛名。 */
export interface EditionSearchSuggestion {
  type: 'EDITION'
  business_id: string
  text: string
  contest_name: string
}

export type SearchSuggestion =
  | ContestSearchSuggestion
  | EditionSearchSuggestion

/** EP-109 请求参数。q 至少 2 个字符，limit 最多 8。 */
export interface SearchSuggestionQuery {
  q: string
  limit?: number
}

export interface SearchSuggestionResult {
  items: SearchSuggestion[]
}

/**
 * ES 高亮不能直接交给前端 HTML 渲染。
 * 后端把文本拆为普通片段和命中片段，前端只据此渲染 span/mark。
 */
export interface HighlightSegment {
  text: string
  highlighted: boolean
}

/** 三个固定字段即使无命中也会返回空数组。 */
export interface SearchHighlights {
  contest_name: HighlightSegment[]
  edition_name: HighlightSegment[]
  intro: HighlightSegment[]
}

/** 一张竞赛卡中实际命中的一个届次。 */
export interface MatchedEdition {
  edition_id: string
  edition_name: string
}

/** EP-110 的单张竞赛结果卡。 */
export interface SearchResultItem {
  contest_id: string
  contest_name: string
  edition_name: string
  category: string | null
  category_name: string | null
  organizer: string | null
  level: ContestLevel
  status: EditionStatus
  matched_editions: MatchedEdition[]
  highlights: SearchHighlights
}

/**
 * 稳定游标：[BM25 _score, edition_id]。
 * null 表示当前查询已经没有更多结果，不表示当前页为空。
 */
export type NextSearchAfter = [number, string] | null

/** EP-110 请求参数。修改 q/level/category 后必须丢弃旧游标。 */
export interface SearchContestQuery {
  q: string
  level?: ContestLevel
  category?: string
  size?: number
  search_after?: [number, string]
}

/** EP-110 返回结构。 */
export interface SearchContestResult {
  items: SearchResultItem[]
  next_search_after: NextSearchAfter
}
