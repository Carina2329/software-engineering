import type { AxiosRequestConfig } from 'axios'
import request, { getApiErrorMessage } from './request'
import {
  CONTEST_CATEGORY_DICT_CODE,
} from '../types/recommendation'
import type {
  ContestDetailViewedRequest,
  DictionaryItem,
  RecommendationResponse,
} from '../types/recommendation'

const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>

export const getRecommendationErrorMessage = getApiErrorMessage

export const listContestCategories = (): Promise<DictionaryItem[]> =>
  get(`/dicts/${CONTEST_CATEGORY_DICT_CODE}`)

export const reportContestDetailViewed = (
  payload: ContestDetailViewedRequest,
): Promise<void> =>
  post('/behavior/contest-detail-viewed', payload)

export const listRecommendations = (): Promise<RecommendationResponse> =>
  get('/recommendations')

export const createBehaviorEventId = (): string => crypto.randomUUID()
