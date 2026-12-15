import { listReviewAssignments, listReviewProgress } from '../../../api/review'
import { listWorkSubmissions } from '../../../api/work'
import type { EditionDetail } from '../../../types/contest'
import type {
  ReviewAssignmentItem,
  ReviewAssignmentStatus,
  ReviewSubmissionProgress,
} from '../../../types/review'
import type { WorkSubmissionItem } from '../../../types/work'

export type AssignmentWorkflowState =
  | 'UNASSIGNED'
  | 'INCOMPLETE'
  | 'IN_PROGRESS'
  | 'COMPLETED'
  | 'ABNORMAL'

export interface AssignmentSummary {
  effective: number
  confirmed: number
  pending: number
  inProgress: number
  cancelled: number
  assignments: ReviewAssignmentItem[]
}

export interface AssignmentWindow {
  allowed: boolean
  reason: string
}

export interface CancelWindow {
  allowed: boolean
  reason: string
}

export const ASSIGNMENT_WORKFLOW_LABELS: Record<AssignmentWorkflowState, string> = {
  UNASSIGNED: '未分配',
  INCOMPLETE: '待补足',
  IN_PROGRESS: '进行中',
  COMPLETED: '已完成',
  ABNORMAL: '任务数异常',
}

export const ASSIGNMENT_WORKFLOW_TONES: Record<
  AssignmentWorkflowState,
  'info' | 'warning' | 'success' | 'danger' | 'primary'
> = {
  UNASSIGNED: 'info',
  INCOMPLETE: 'warning',
  IN_PROGRESS: 'primary',
  COMPLETED: 'success',
  ABNORMAL: 'danger',
}

export const REVIEW_PROGRESS_FILTER_OPTIONS: Array<{
  value: '' | AssignmentWorkflowState
  label: string
}> = [
  { value: '', label: '全部状态' },
  { value: 'UNASSIGNED', label: '未分配' },
  { value: 'INCOMPLETE', label: '待补足' },
  { value: 'IN_PROGRESS', label: '进行中' },
  { value: 'COMPLETED', label: '已完成' },
  { value: 'ABNORMAL', label: '任务数异常' },
]

export function summarizeAssignments(
  assignments: ReviewAssignmentItem[],
): AssignmentSummary {
  const effectiveItems = assignments.filter((item) => item.status !== 'CANCELLED')
  const confirmed = effectiveItems.filter((item) => item.status === 'SUBMITTED').length
  return {
    effective: effectiveItems.length,
    confirmed,
    pending: effectiveItems.length - confirmed,
    inProgress: effectiveItems.filter((item) => item.status === 'IN_PROGRESS').length,
    cancelled: assignments.filter((item) => item.status === 'CANCELLED').length,
    assignments,
  }
}

export function emptyAssignmentSummary(): AssignmentSummary {
  return {
    effective: 0,
    confirmed: 0,
    pending: 0,
    inProgress: 0,
    cancelled: 0,
    assignments: [],
  }
}

export function assignmentWorkflowState(summary: AssignmentSummary): AssignmentWorkflowState {
  if (summary.effective === 0) return 'UNASSIGNED'
  if (summary.effective < 2) return 'INCOMPLETE'
  if (summary.effective > 3) return 'ABNORMAL'
  return summary.confirmed === summary.effective ? 'COMPLETED' : 'IN_PROGRESS'
}

export function progressWorkflowState(
  progress: ReviewSubmissionProgress,
): AssignmentWorkflowState {
  if (progress.results_released) return 'COMPLETED'
  if (progress.effective_assignment_count === 0) return 'UNASSIGNED'
  if (
    progress.effective_assignment_count < 2
    || progress.effective_assignment_count > 3
  ) {
    return progress.effective_assignment_count > 3 ? 'ABNORMAL' : 'INCOMPLETE'
  }
  return 'IN_PROGRESS'
}

export function getAssignmentWindow(edition: EditionDetail | null): AssignmentWindow {
  if (!edition) {
    return { allowed: false, reason: '届次信息尚未加载完成。' }
  }
  if (!edition.work_deadline || !edition.review_start || !edition.publish_start) {
    return {
      allowed: false,
      reason: '请先完善作品截止、评审开始和公示开始时间，再分配评委。',
    }
  }
  const workDeadline = new Date(edition.work_deadline).getTime()
  const reviewStart = new Date(edition.review_start).getTime()
  const publishStart = new Date(edition.publish_start).getTime()
  if (!(workDeadline < reviewStart && reviewStart < publishStart)) {
    return {
      allowed: false,
      reason: '作品截止、评审开始和公示开始的先后顺序不正确，请先调整赛程时间。',
    }
  }
  const now = Date.now()
  if (now < workDeadline) {
    return {
      allowed: false,
      reason: '作品尚未截止，作品截止后才能开始分配评委。',
    }
  }
  if (now >= publishStart) {
    return {
      allowed: false,
      reason: '公示已经开始，不能再新增评委任务。',
    }
  }
  return { allowed: true, reason: '' }
}

export function getCancelWindow(edition: EditionDetail | null): CancelWindow {
  if (!edition?.publish_start) {
    return { allowed: false, reason: '公示开始时间未配置，暂时不能取消评审任务。' }
  }
  if (Date.now() >= new Date(edition.publish_start).getTime()) {
    return { allowed: false, reason: '公示已经开始，不能再取消评审任务。' }
  }
  return { allowed: true, reason: '' }
}

export function groupAssignmentsBySubmission(
  items: ReviewAssignmentItem[],
): Map<string, ReviewAssignmentItem[]> {
  const grouped = new Map<string, ReviewAssignmentItem[]>()
  for (const item of items) {
    const list = grouped.get(item.submission_id)
    if (list) list.push(item)
    else grouped.set(item.submission_id, [item])
  }
  return grouped
}

export function isAssignmentCancelable(status: ReviewAssignmentStatus): boolean {
  return status === 'PENDING' || status === 'IN_PROGRESS'
}

export async function fetchAllReviewAssignments(
  editionId: string,
): Promise<ReviewAssignmentItem[]> {
  const rows: ReviewAssignmentItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listReviewAssignments({
      edition_id: editionId,
      page,
      size: 100,
      sort: '-created_at',
    })
    rows.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return rows
}

export async function fetchAllSubmittedWorks(
  editionId: string,
): Promise<WorkSubmissionItem[]> {
  const rows: WorkSubmissionItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listWorkSubmissions(editionId, {
      status: 'SUBMITTED',
      page,
      size: 100,
    })
    rows.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return rows
}

export async function fetchAllReviewProgress(
  editionId: string,
): Promise<ReviewSubmissionProgress[]> {
  const rows: ReviewSubmissionProgress[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listReviewProgress(editionId, { page, size: 100 })
    rows.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return rows
}

export function workDisplayTitle(title: string | null | undefined): string {
  const value = title?.trim()
  return value || '未命名作品'
}

export function reviewerDisplayName(reviewerId: string): string {
  return `评委 ${reviewerId}`
}
