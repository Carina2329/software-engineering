import type { ContestLevel, EditionStatus } from './contest'

export type SearchSuggestionType = 'CONTEST' | 'EDITION'

export interface ContestSearchSuggestion {
  type: 'CONTEST'
  business_id: string
  text: string
}

export interface EditionSearchSuggestion {
  type: 'EDITION'
  business_id: string
  text: string
  contest_name: string
}

export type SearchSuggestion =
  | ContestSearchSuggestion
  | EditionSearchSuggestion

export interface SearchSuggestionQuery {
  q: string
  limit?: number
}

export interface SearchSuggestionResult {
  items: SearchSuggestion[]
}

export interface HighlightSegment {
  text: string
  highlighted: boolean
}

export interface SearchHighlights {
  contest_name: HighlightSegment[]
  edition_name: HighlightSegment[]
  intro: HighlightSegment[]
}

export interface MatchedEdition {
  edition_id: string
  edition_name: string
}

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

export type NextSearchAfter = [number, string] | null

export interface SearchContestQuery {
  q: string
  level?: ContestLevel
  category?: string
  size?: number
  search_after?: [number, string]
}

export interface SearchContestResult {
  items: SearchResultItem[]
  next_search_after: NextSearchAfter
}
