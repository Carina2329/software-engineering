import type { ReviewAssignmentItem } from '../../types/review'

export function anonymousWorkTitle(
  workTitle: string | null | undefined,
  submissionId: string,
): string {
  const title = workTitle?.trim()
  return title || `匿名作品 #${submissionId}`
}

export function reviewTaskActionLabel(
  task: ReviewAssignmentItem,
  now = Date.now(),
): string {
  if (task.status === 'SUBMITTED') return '查看结果'
  if (task.status === 'CANCELLED') return '已取消'
  const reviewStart = task.review_start ? new Date(task.review_start).getTime() : null
  const publishStart = task.publish_start ? new Date(task.publish_start).getTime() : null
  if (reviewStart !== null && now < reviewStart) return '查看材料'
  if (publishStart !== null && now >= publishStart) return '查看任务'
  return task.status === 'IN_PROGRESS' ? '继续评分' : '开始评分'
}

export function sanitizeReviewReturnPath(value: unknown): string {
  const raw = Array.isArray(value) ? value[0] : value
  if (typeof raw !== 'string') return '/reviews'
  if (raw === '/reviews' || raw.startsWith('/reviews?')) return raw
  return '/reviews'
}
