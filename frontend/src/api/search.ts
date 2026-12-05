import type { AxiosRequestConfig } from 'axios'
import request, { getApiErrorMessage } from './request'
import type {
  SearchContestQuery,
  SearchContestResult,
  SearchSuggestionQuery,
  SearchSuggestionResult,
} from '../types/search'

const get = <T>(
  url: string,
  config?: AxiosRequestConfig,
): Promise<T> => request.get(url, config) as unknown as Promise<T>

const repeatedArrayParams: AxiosRequestConfig = {
  // EP-110 requires repeated `search_after` keys instead of `search_after[]`.
  paramsSerializer: {
    indexes: null,
  },
}

export const getSearchErrorMessage = getApiErrorMessage

export const listSearchSuggestions = (
  params: SearchSuggestionQuery,
  signal?: AbortSignal,
): Promise<SearchSuggestionResult> =>
  get('/search/contests/suggest', {
    params,
    signal,
  })

export const searchContests = (
  params: SearchContestQuery,
  signal?: AbortSignal,
): Promise<SearchContestResult> =>
  get('/search/contests', {
    ...repeatedArrayParams,
    params,
    signal,
  })
