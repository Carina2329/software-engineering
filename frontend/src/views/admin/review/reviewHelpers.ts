import { listReviewAssignments, listReviewProgress } from '../../../api/review'
import { listWorkSubmissions } from '../../../api/work'
import type { EditionDetail, EditionStatus } from '../../../types/contest'
import type {
  ReviewAssignmentItem,
  ReviewAssignmentStatus,
  ReviewSubmissionProgress,
} from '../../../types/review'
import type { WorkSubmissionItem } from '../../../types/work'

export type ReviewWorkState =
  | 'UNASSIGNED'
  | 'INCOMPLETE'
  | 'PENDING_REVIEW'
  | 'IN_REVIEW'
  | 'COMPLETED'

export type ReviewWorkspaceTab = 'assignments' | 'progress' | 'ranking'

export interface AssignmentSummary {
  effective: number
  confirmed: number
  pending: number
  cancelled: number
  assignments: ReviewAssignmentItem[]
}

export interface ReviewWorkRow {
  id: string
  title: string
  versionNo: number | null
  trackName: string | null
  submitTime: string | null
  updatedAt: string | null
  summary: AssignmentSummary
  state: ReviewWorkState
  progress: ReviewSubmissionProgress | null
}

export interface ReviewStateCounts {
  total: number
  unassigned: number
  incomplete: number
  pendingReview: number
  inReview: number
  completed: number
  todo: number
}

export interface AssignmentWindow {
  allowed: boolean
  reason: string
}

export interface CancelWindow {
  allowed: boolean
  reason: string
}

export interface ReviewAction {
  label: string
  tab: ReviewWorkspaceTab
}

export const REVIEW_RUNTIME_STATUSES: EditionStatus[] = ['REVIEWING', 'PUBLISHING']

export const REVIEW_WORK_STATE_LABELS: Record<ReviewWorkState, string> = {
  UNASSIGNED: '待分配',
  INCOMPLETE: '待补足',
  PENDING_REVIEW: '待评审',
  IN_REVIEW: '评审中',
  COMPLETED: '评审完成',
}

export const REVIEW_WORK_STATE_TONES: Record<
  ReviewWorkState,
  'info' | 'warning' | 'success' | 'primary'
> = {
  UNASSIGNED: 'info',
  INCOMPLETE: 'warning',
  PENDING_REVIEW: 'info',
  IN_REVIEW: 'primary',
  COMPLETED: 'success',
}

export const REVIEW_WORK_STATE_FILTERS: Array<{
  value: '' | ReviewWorkState
  label: string
}> = [
  { value: '', label: '全部状态' },
  { value: 'UNASSIGNED', label: '待分配' },
  { value: 'INCOMPLETE', label: '待补足' },
  { value: 'PENDING_REVIEW', label: '待评审' },
  { value: 'IN_REVIEW', label: '评审中' },
  { value: 'COMPLETED', label: '评审完成' },
]

export function summarizeAssignments(
  assignments: ReviewAssignmentItem[],
): AssignmentSummary {
  const effective = assignments.filter((item) => item.status !== 'CANCELLED')
  const confirmed = effective.filter((item) => item.status === 'SUBMITTED').length
  return {
    effective: effective.length,
    confirmed,
    pending: effective.length - confirmed,
    cancelled: assignments.filter((item) => item.status === 'CANCELLED').length,
    assignments,
  }
}

export function emptyAssignmentSummary(): AssignmentSummary {
  return { effective: 0, confirmed: 0, pending: 0, cancelled: 0, assignments: [] }
}

export function reviewWorkState(summary: AssignmentSummary): ReviewWorkState {
  if (summary.effective === 0) return 'UNASSIGNED'
  if (summary.effective < 2) return 'INCOMPLETE'
  if (summary.effective > 3) return 'IN_REVIEW'
  if (summary.confirmed === 0) return 'PENDING_REVIEW'
  if (summary.confirmed < summary.effective) return 'IN_REVIEW'
  return 'COMPLETED'
}

export function summarizeReviewRows(rows: ReviewWorkRow[]): ReviewStateCounts {
  const counts: ReviewStateCounts = {
    total: rows.length,
    unassigned: 0,
    incomplete: 0,
    pendingReview: 0,
    inReview: 0,
    completed: 0,
    todo: 0,
  }
  for (const row of rows) {
    if (row.state === 'UNASSIGNED') counts.unassigned += 1
    else if (row.state === 'INCOMPLETE') counts.incomplete += 1
    else if (row.state === 'PENDING_REVIEW') counts.pendingReview += 1
    else if (row.state === 'IN_REVIEW') counts.inReview += 1
    else counts.completed += 1
  }
  counts.todo = counts.total - counts.completed
  return counts
}

export function getAssignmentWindow(edition: EditionDetail | null): AssignmentWindow {
  if (!edition) return { allowed: false, reason: '届次信息尚未加载完成。' }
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
    return { allowed: false, reason: '作品尚未截止，作品截止后才能开始分配评委。' }
  }
  if (now >= publishStart) {
    return { allowed: false, reason: '公示已经开始，不能再新增评委。' }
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

export function buildReviewWorkRows(
  works: WorkSubmissionItem[],
  assignments: ReviewAssignmentItem[],
  progressItems: ReviewSubmissionProgress[],
  assignmentDetailsAvailable: boolean,
): ReviewWorkRow[] {
  const grouped = groupAssignmentsBySubmission(assignments)
  const progressById = new Map(progressItems.map((item) => [item.submission_id, item]))
  const seen = new Set<string>()
  const rows: ReviewWorkRow[] = works.map((work) => {
    seen.add(work.id)
    const progress = progressById.get(work.id) ?? null
    const summary = assignmentDetailsAvailable
      ? summarizeAssignments(grouped.get(work.id) ?? [])
      : summaryFromProgress(progress)
    return {
      id: work.id,
      title: workDisplayTitle(work.work_title),
      versionNo: work.version_no,
      trackName: work.track_name,
      submitTime: work.submit_time,
      updatedAt: work.updated_at,
      summary,
      state: reviewWorkState(summary),
      progress,
    }
  })
  for (const progress of progressItems) {
    if (seen.has(progress.submission_id)) continue
    seen.add(progress.submission_id)
    const summary = assignmentDetailsAvailable
      ? summarizeAssignments(grouped.get(progress.submission_id) ?? [])
      : summaryFromProgress(progress)
    rows.push({
      id: progress.submission_id,
      title: workDisplayTitle(progress.work_title),
      versionNo: null,
      trackName: null,
      submitTime: null,
      updatedAt: null,
      summary,
      state: reviewWorkState(summary),
      progress,
    })
  }
  if (assignmentDetailsAvailable) {
    for (const [submissionId, items] of grouped) {
      if (seen.has(submissionId)) continue
      seen.add(submissionId)
      const summary = summarizeAssignments(items)
      const progress = progressById.get(submissionId) ?? null
      rows.push({
        id: submissionId,
        title: progress?.work_title
          ? workDisplayTitle(progress.work_title)
          : '已分配的评审任务',
        versionNo: null,
        trackName: null,
        submitTime: null,
        updatedAt: null,
        summary,
        state: reviewWorkState(summary),
        progress,
      })
    }
  }
  return rows
}

function summaryFromProgress(progress: ReviewSubmissionProgress | null): AssignmentSummary {
  if (!progress) return emptyAssignmentSummary()
  return {
    effective: progress.effective_assignment_count,
    confirmed: progress.submitted_count,
    pending: Math.max(0, progress.effective_assignment_count - progress.submitted_count),
    cancelled: progress.cancelled_count,
    assignments: [],
  }
}

export function latestWorkTimestamp(rows: ReviewWorkRow[]): number {
  let latest = 0
  for (const row of rows) {
    for (const value of [row.updatedAt, row.submitTime]) {
      if (!value) continue
      const time = new Date(value).getTime()
      if (!Number.isNaN(time) && time > latest) latest = time
    }
    for (const task of row.summary.assignments) {
      if (!task.submitted_at) continue
      const time = new Date(task.submitted_at).getTime()
      if (!Number.isNaN(time) && time > latest) latest = time
    }
  }
  return latest
}

export function reviewNextAction(
  counts: ReviewStateCounts,
  canViewAssignments: boolean,
  canViewProgress: boolean,
  canViewRanking = false,
  publishStart: string | null | undefined = null,
  now = Date.now(),
): ReviewAction | null {
  if (canViewRanking && isReviewRankingOpen(publishStart, now)) {
    return { label: '查看成绩排名', tab: 'ranking' }
  }
  if (counts.total === 0) return null
  if (counts.unassigned + counts.incomplete > 0) {
    if (canViewAssignments) return { label: '继续分配评委', tab: 'assignments' }
    if (canViewProgress) return { label: '查看评审进度', tab: 'progress' }
  }
  if (counts.completed === counts.total) {
    if (canViewProgress) return { label: '查看结果', tab: 'progress' }
    if (canViewAssignments) return { label: '继续分配评委', tab: 'assignments' }
  }
  if (canViewProgress) return { label: '查看评审进度', tab: 'progress' }
  if (canViewAssignments) return { label: '继续分配评委', tab: 'assignments' }
  return null
}

export function isReviewRankingOpen(
  publishStart: string | null | undefined,
  now = Date.now(),
): boolean {
  if (!publishStart) return false
  const time = new Date(publishStart).getTime()
  return Number.isFinite(time) && now >= time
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
