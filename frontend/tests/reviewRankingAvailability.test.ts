import { describe, expect, it } from 'vitest'
import { isReviewRankingOpen } from '../src/views/admin/review/reviewHelpers'

describe('isReviewRankingOpen', () => {
  const publishStart = '2026-12-22T12:00:00+08:00'
  const openAt = Date.parse(publishStart)

  it('未到公示开始时间时保持未开放', () => {
    expect(isReviewRankingOpen(publishStart, openAt - 1)).toBe(false)
  })

  it('到达公示开始时间时开放', () => {
    expect(isReviewRankingOpen(publishStart, openAt)).toBe(true)
  })

  it('缺少或非法时间时保持未开放', () => {
    expect(isReviewRankingOpen(null)).toBe(false)
    expect(isReviewRankingOpen('not-a-time')).toBe(false)
  })
})
