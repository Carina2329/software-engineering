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

/** 对共享 Axios 实例的轻量泛型包装，认证、刷新和错误码仍由 request 统一处理。 */
const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>

export const getRecommendationErrorMessage = getApiErrorMessage

/** 复用 EP-009 获取启用中的竞赛分类，不新增重复的字典查询接口。 */
export const listContestCategories = (): Promise<DictionaryItem[]> =>
  get(`/dicts/${CONTEST_CATEGORY_DICT_CODE}`)

/**
 * 上报一次竞赛详情浏览，对应后端 EP-100。
 *
 * 该函数不会吞掉异常；调用方决定是否影响页面。当前详情页按“埋点失败不阻塞
 * 正常浏览”的原则在调用处忽略错误。
 */
export const reportContestDetailViewed = (
  payload: ContestDetailViewedRequest,
): Promise<void> =>
  post('/behavior/contest-detail-viewed', payload)

/** 查询竞赛中心推荐，对应后端 EP-101。 */
export const listRecommendations = (): Promise<RecommendationResponse> =>
  get('/recommendations')

/**
 * 为一次新的详情页浏览创建 UUID。
 *
 * 如果以后增加同一次上报的自动重试，必须把首次生成的 ID 保存在调用上下文并
 * 在重试中复用，不能每次重试都重新调用本函数。
 */
export const createBehaviorEventId = (): string => crypto.randomUUID()
