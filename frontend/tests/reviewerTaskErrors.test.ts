import { describe, expect, it } from 'vitest'
import { getReviewerTaskErrorMessage } from '../src/api/review'
import { ApiError } from '../src/api/request'

describe('reviewer task error messages', () => {
  it('distinguishes an unfrozen rubric configuration from missing scores', () => {
    const error = new ApiError('评分维度尚未冻结', { code: 20001, status: 409 })

    expect(getReviewerTaskErrorMessage(error)).toBe('评分维度尚未完成冻结，请联系管理员处理。')
  })

  it('keeps the incomplete-dimensions message for an incomplete submission', () => {
    const error = new ApiError('全部有效评分维度完成后才能提交', { code: 20001, status: 409 })

    expect(getReviewerTaskErrorMessage(error)).toBe(
      '还有评分维度未填写完整，请检查全部维度后再确认。',
    )
  })
})
