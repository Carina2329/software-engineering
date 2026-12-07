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

// 后端契约要求 search_after 以两个重复 query key 传输：
//   search_after=12.34&search_after=2001
// Axios 默认数组格式可能生成 search_after[]=，因此这里必须关闭下标。
const repeatedArrayParams: AxiosRequestConfig = {
  // EP-110 requires repeated `search_after` keys instead of `search_after[]`.
  paramsSerializer: {
    indexes: null,
  },
}

export const getSearchErrorMessage = getApiErrorMessage

/**
 * EP-109：按用户输入获取竞赛/届次联想。
 *
 * signal 用于前端在输入继续变化时主动取消旧请求。组件仍会使用请求序号
 * 防止服务端在 abort 前已经返回的旧响应覆盖新状态。
 */
export const listSearchSuggestions = (
  params: SearchSuggestionQuery,
  signal?: AbortSignal,
): Promise<SearchSuggestionResult> =>
  get('/search/contests/suggest', {
    params,
    signal,
  })

/**
 * EP-110：执行正式全文检索。
 *
 * 首页不传 search_after；加载更多时原样回传 next_search_after。
 * 同样接收 AbortSignal，防止筛选条件变化后旧请求修改新结果。
 */
export const searchContests = (
  params: SearchContestQuery,
  signal?: AbortSignal,
): Promise<SearchContestResult> =>
  get('/search/contests', {
    ...repeatedArrayParams,
    params,
    signal,
  })
