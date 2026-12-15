<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ApiError } from '../../../api/request'
import { getContest, getContestEdition } from '../../../api/contest'
import {
  cancelReviewAssignment,
  createReviewIdempotencyKey,
  getReviewConfigErrorMessage,
  listEditionRubrics,
} from '../../../api/review'
import EditionWorkspaceHeader from '../../../components/contest/EditionWorkspaceHeader.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import ReviewAssignmentDrawer from '../../../components/review/ReviewAssignmentDrawer.vue'
import type { ReviewAssignmentTarget } from '../../../components/review/ReviewAssignmentDrawer.vue'
import ReviewCancelDialog from '../../../components/review/ReviewCancelDialog.vue'
import ReviewWorkspaceTabs from '../../../components/review/ReviewWorkspaceTabs.vue'
import { useCurrentMenus } from '../../../layouts/useCurrentMenus'
import type { EditionDetail } from '../../../types/contest'
import {
  EDITION_STATUS_LABELS,
  formatContestDateTime,
} from '../../../types/contest'
import type {
  ReviewAssignmentItem,
  ReviewAssignmentResult,
  ReviewAssignmentStatus,
  ReviewSubmissionProgress,
} from '../../../types/review'
import {
  REVIEW_ASSIGNMENT_STATUS_LABELS,
  REVIEW_ASSIGNMENT_STATUS_TONES,
} from '../../../types/review'
import type { WorkSubmissionItem } from '../../../types/work'
import {
  ASSIGNMENT_WORKFLOW_LABELS,
  ASSIGNMENT_WORKFLOW_TONES,
  fetchAllReviewAssignments,
  fetchAllReviewProgress,
  fetchAllSubmittedWorks,
  getAssignmentWindow,
  getCancelWindow,
  groupAssignmentsBySubmission,
  isAssignmentCancelable,
  progressWorkflowState,
  REVIEW_PROGRESS_FILTER_OPTIONS,
  reviewerDisplayName,
  summarizeAssignments,
  workDisplayTitle,
  type AssignmentSummary,
  type AssignmentWorkflowState,
} from './reviewHelpers'

interface ProgressRow {
  progress: ReviewSubmissionProgress
  summary: AssignmentSummary
  state: AssignmentWorkflowState
}

const route = useRoute()
const router = useRouter()
const {
  ensureCurrentMenus,
  hasPermission,
} = useCurrentMenus()

const editionId = computed(() => String(route.params.editionId ?? ''))
const canViewAssignments = computed(() => hasPermission('review:assignment:list'))
const canListSubmissions = computed(() => hasPermission('submission:list'))
const canCreateAssignment = computed(() => hasPermission('review:assignment:create'))
const canCancelAssignment = computed(() => hasPermission('review:assignment:cancel'))
const canViewRubrics = computed(() => hasPermission('review:rubric:list'))

const edition = ref<EditionDetail | null>(null)
const contestName = ref('')
const progressItems = ref<ReviewSubmissionProgress[]>([])
const assignments = ref<ReviewAssignmentItem[]>([])
const works = ref<WorkSubmissionItem[]>([])
const rubricNames = ref<Map<string, string>>(new Map())
const initialLoading = ref(true)
const refreshing = ref(false)
const forbidden = ref(false)
const loadError = ref('')

const keyword = ref(String(route.query.keyword ?? ''))
const stateFilter = ref<'' | AssignmentWorkflowState>(
  normalizeStateFilter(route.query.state),
)
const page = ref(normalizePage(route.query.page))
const size = ref(10)

const detailVisible = ref(false)
const selectedSubmissionId = ref('')
const assignmentDrawerVisible = ref(false)
const assignmentTarget = ref<ReviewAssignmentTarget | null>(null)
const cancelDialogVisible = ref(false)
const cancelTarget = ref<ReviewAssignmentItem | null>(null)
const cancelSubmitting = ref(false)
const cancelError = ref('')
const cancelKey = ref(createReviewIdempotencyKey())

const assignmentWindow = computed(() => getAssignmentWindow(edition.value))
const cancelWindow = computed(() => getCancelWindow(edition.value))
const workMeta = computed(() => new Map(works.value.map((work) => [work.id, work])))
const assignmentsBySubmission = computed(() => (
  groupAssignmentsBySubmission(assignments.value)
))
const rows = computed<ProgressRow[]>(() => progressItems.value.map((progress) => {
  const summary = summarizeAssignments(
    assignmentsBySubmission.value.get(progress.submission_id) ?? [],
  )
  return {
    progress,
    summary,
    state: progressWorkflowState(progress),
  }
}))
const counts = computed(() => {
  const result = { total: rows.value.length, inProgress: 0, completed: 0, attention: 0 }
  for (const row of rows.value) {
    if (row.state === 'COMPLETED') result.completed += 1
    else if (row.state === 'IN_PROGRESS') result.inProgress += 1
    else result.attention += 1
  }
  return result
})
const filteredRows = computed(() => {
  const term = keyword.value.trim().toLowerCase()
  return rows.value.filter((row) => {
    if (stateFilter.value && row.state !== stateFilter.value) return false
    if (!term) return true
    const meta = workMeta.value.get(row.progress.submission_id)
    return [
      displayTitle(row.progress),
      meta?.track_name || '',
      meta?.content_summary || '',
    ].join(' ').toLowerCase().includes(term)
  })
})
const pagedRows = computed(() => {
  const start = (page.value - 1) * size.value
  return filteredRows.value.slice(start, start + size.value)
})
const selectedRow = computed(
  () => rows.value.find((row) => row.progress.submission_id === selectedSubmissionId.value)
    ?? null,
)
const effectiveTasks = computed(() => (
  selectedRow.value?.summary.assignments.filter((item) => item.status !== 'CANCELLED') ?? []
))
const cancelledTasks = computed(() => (
  selectedRow.value?.summary.assignments.filter((item) => item.status === 'CANCELLED') ?? []
))
const releasedResults = computed<ReviewAssignmentResult[]>(() => {
  const progress = selectedRow.value?.progress
  if (!progress?.results_released) return []
  return progress.assignment_results ?? []
})
const selectedAssignmentLabel = computed(() => (
  selectedRow.value
    ? displayTitle(selectedRow.value.progress)
    : '当前作品'
))
const supplementLabel = computed(() => (
  (selectedRow.value?.summary.effective ?? 0) === 0 ? '分配评委' : '补分配评委'
))

function normalizeStateFilter(value: unknown): '' | AssignmentWorkflowState {
  const text = String(value ?? '')
  return ['UNASSIGNED', 'INCOMPLETE', 'IN_PROGRESS', 'COMPLETED', 'ABNORMAL']
    .includes(text)
    ? text as AssignmentWorkflowState
    : ''
}

function normalizePage(value: unknown): number {
  const parsed = Number(value)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : 1
}

function displayTitle(progress: ReviewSubmissionProgress): string {
  return workDisplayTitle(
    progress.work_title
      || workMeta.value.get(progress.submission_id)?.work_title,
  )
}

function statusTone(status: EditionDetail['status']): 'info' | 'success' | 'warning' | 'danger' {
  if (status === 'REGISTERING' || status === 'SUBMITTING') return 'success'
  if (status === 'REVIEWING' || status === 'PUBLISHING') return 'warning'
  return 'info'
}

function formatScore(value: string | null | undefined): string {
  if (value === null || value === undefined) return '—'
  return `${value} 分`
}

function rubricName(rubricId: string): string {
  return rubricNames.value.get(rubricId) || `评分项 ${rubricId}`
}

function completionPercent(row: ProgressRow): number {
  if (row.progress.effective_assignment_count <= 0) return 0
  return Math.min(
    100,
    Math.round(
      row.progress.submitted_count / row.progress.effective_assignment_count * 100,
    ),
  )
}

function progressBarStatus(row: ProgressRow): 'success' | undefined {
  return row.progress.results_released ? 'success' : undefined
}

function workflowLabel(state: AssignmentWorkflowState): string {
  return ASSIGNMENT_WORKFLOW_LABELS[state]
}

function workflowTone(state: AssignmentWorkflowState) {
  return ASSIGNMENT_WORKFLOW_TONES[state]
}

function assignmentStatusLabel(status: ReviewAssignmentStatus): string {
  return REVIEW_ASSIGNMENT_STATUS_LABELS[status]
}

function assignmentStatusTone(status: ReviewAssignmentStatus) {
  return REVIEW_ASSIGNMENT_STATUS_TONES[status]
}

function syncQuery(): void {
  void router.replace({
    name: 'admin-review-progress',
    params: { editionId: editionId.value },
    query: {
      ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
      ...(stateFilter.value ? { state: stateFilter.value } : {}),
      ...(page.value > 1 ? { page: String(page.value) } : {}),
    },
  })
}

function applyFilters(): void {
  page.value = 1
  syncQuery()
}

function resetFilters(): void {
  keyword.value = ''
  stateFilter.value = ''
  page.value = 1
  syncQuery()
}

function handlePageChange(value: number): void {
  page.value = value
  syncQuery()
}

function handleSizeChange(value: number): void {
  size.value = value
  page.value = 1
  syncQuery()
}

async function loadData(background = false): Promise<void> {
  if (!editionId.value) {
    loadError.value = '未找到要查看的届次，请返回作品与评审重新选择。'
    initialLoading.value = false
    return
  }
  if (background) refreshing.value = true
  else initialLoading.value = true
  forbidden.value = false
  loadError.value = ''
  try {
    const editionDetail = await getContestEdition(editionId.value)
    const [
      contest,
      progressData,
      assignmentData,
      workData,
      rubricData,
    ] = await Promise.all([
      getContest(editionDetail.contest_id),
      fetchAllReviewProgress(editionId.value),
      canViewAssignments.value
        ? fetchAllReviewAssignments(editionId.value)
        : Promise.resolve([]),
      canListSubmissions.value
        ? fetchAllSubmittedWorks(editionId.value).catch(() => [])
        : Promise.resolve([]),
      canViewRubrics.value
        ? listEditionRubrics(editionId.value).catch(() => null)
        : Promise.resolve(null),
    ])
    edition.value = editionDetail
    contestName.value = contest.contest_name
    progressItems.value = progressData
    assignments.value = assignmentData
    works.value = workData
    rubricNames.value = new Map(
      (rubricData?.items ?? []).map((item) => [item.id, item.dimension_name]),
    )
    const maxPage = Math.max(1, Math.ceil(filteredRows.value.length / size.value))
    if (page.value > maxPage) {
      page.value = maxPage
      syncQuery()
    }
  } catch (error) {
    if (error instanceof ApiError && error.status === 403) {
      forbidden.value = true
    } else {
      loadError.value = getReviewConfigErrorMessage(
        error,
        '评审进度暂时加载失败，请稍后重试。',
      )
    }
  } finally {
    initialLoading.value = false
    refreshing.value = false
  }
}

function backToOverview(): void {
  void router.push({
    name: 'admin-reviews',
    query: {
      ...(edition.value?.contest_id ? { contest_id: edition.value.contest_id } : {}),
      edition_id: editionId.value,
    },
  })
}

function goToAssignments(): void {
  void router.push({
    name: 'admin-review-assignments',
    params: { editionId: editionId.value },
  })
}

function openDetail(row: ProgressRow): void {
  selectedSubmissionId.value = row.progress.submission_id
  detailVisible.value = true
}

function openSupplement(): void {
  if (!selectedRow.value || !canCreateAssignment.value) return
  if (!assignmentWindow.value.allowed || selectedRow.value.summary.effective >= 3) return
  const meta = workMeta.value.get(selectedRow.value.progress.submission_id)
  assignmentTarget.value = {
    id: selectedRow.value.progress.submission_id,
    title: displayTitle(selectedRow.value.progress),
    versionNo: meta?.version_no ?? null,
    trackName: meta?.track_name ?? null,
    existingEffective: selectedRow.value.summary.effective,
  }
  assignmentDrawerVisible.value = true
}

async function handleAssigned(): Promise<void> {
  await loadData(true)
}

function openCancelDialog(assignment: ReviewAssignmentItem): void {
  if (!canCancelAssignment.value || !isAssignmentCancelable(assignment.status)) return
  if (!cancelWindow.value.allowed) return
  cancelTarget.value = assignment
  cancelError.value = ''
  cancelKey.value = createReviewIdempotencyKey()
  cancelDialogVisible.value = true
}

async function confirmCancel(reason: string): Promise<void> {
  if (!cancelTarget.value || cancelSubmitting.value) return
  cancelSubmitting.value = true
  cancelError.value = ''
  try {
    await cancelReviewAssignment(
      cancelTarget.value.id,
      { version: cancelTarget.value.version, cancel_reason: reason },
      cancelKey.value,
    )
    ElMessage.success('评审任务已取消')
    cancelDialogVisible.value = false
    await loadData(true)
  } catch (error) {
    cancelError.value = getReviewConfigErrorMessage(error, '取消评审任务失败，请稍后重试。')
    cancelKey.value = createReviewIdempotencyKey()
  } finally {
    cancelSubmitting.value = false
  }
}

function handleCancelClosed(): void {
  cancelTarget.value = null
  cancelError.value = ''
  cancelKey.value = createReviewIdempotencyKey()
}

onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  await loadData()
})
</script>

<template>
  <div class="review-workspace-page">
    <section class="review-workspace-shell">
      <EditionWorkspaceHeader
        variant="brand"
        :contest-name="contestName || '作品与评审'"
        :edition-name="edition?.edition_name || '评审进度'"
        :year="edition?.year"
        :status-label="edition ? EDITION_STATUS_LABELS[edition.status] : ''"
        :status-tone="edition ? statusTone(edition.status) : 'info'"
        back-label="返回作品与评审"
        @back="backToOverview"
      >
        <template v-if="edition" #meta>
          <span class="header-fact">
            <span>评审开始</span>
            <strong>{{ formatContestDateTime(edition.review_start) }}</strong>
          </span>
          <span class="header-fact">
            <span>公示开始</span>
            <strong>{{ formatContestDateTime(edition.publish_start) }}</strong>
          </span>
        </template>
      </EditionWorkspaceHeader>
      <ReviewWorkspaceTabs
        v-if="editionId"
        :edition-id="editionId"
        :contest-id="edition?.contest_id"
        active="progress"
        :show-assignments="canViewAssignments"
        :show-progress="true"
      />
    </section>

    <PageState
      v-if="initialLoading"
      state="loading"
      title="正在加载评审进度"
    />
    <PageState
      v-else-if="forbidden"
      state="forbidden"
      title="无权查看评审进度"
      description="当前账号无法查看该届次的评审进度与结果。如需查看，请联系赛事管理员。"
    />
    <PageState
      v-else-if="loadError"
      state="error"
      title="评审进度加载失败"
      :description="loadError"
      @retry="loadData()"
    />
    <template v-else-if="edition">
      <section class="review-content-card">
        <div class="review-toolbar">
          <div>
            <h2>评审进度</h2>
            <p>查看每件作品的评委确认进度；全部有效评委确认后才会显示个人评分与平均分。</p>
          </div>
          <div class="summary-pills" aria-label="评审进度概览">
            <span><b>{{ counts.total }}</b> 件已分配作品</span>
            <span><b>{{ counts.inProgress }}</b> 进行中</span>
            <span><b>{{ counts.attention }}</b> 待处理</span>
            <span><b>{{ counts.completed }}</b> 已完成</span>
          </div>
        </div>

        <div class="filter-row">
          <el-input
            v-model="keyword"
            clearable
            placeholder="搜索作品名称、赛道或摘要"
            aria-label="搜索作品"
            @keyup.enter="applyFilters"
            @clear="applyFilters"
          />
          <el-select
            v-model="stateFilter"
            placeholder="全部评审状态"
            aria-label="评审状态"
            @change="applyFilters"
          >
            <el-option
              v-for="option in REVIEW_PROGRESS_FILTER_OPTIONS"
              :key="option.value"
              :value="option.value"
              :label="option.label"
            />
          </el-select>
          <el-button type="primary" @click="applyFilters">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </div>

        <PageState
          v-if="rows.length === 0"
          state="empty"
          title="暂无评审任务"
          description="完成评委分配后，这里会显示每件作品的确认进度和评审结果。"
        >
          <template v-if="canViewAssignments" #actions>
            <el-button type="primary" @click="goToAssignments">前往评委分配</el-button>
          </template>
        </PageState>
        <PageState
          v-else-if="filteredRows.length === 0"
          state="empty"
          title="没有符合条件的评审任务"
          description="请调整关键词或评审状态后重试。"
        >
          <template #actions>
            <el-button type="primary" @click="resetFilters">清空筛选</el-button>
          </template>
        </PageState>

        <template v-else>
          <div class="desktop-progress-table">
            <el-table
              v-loading="refreshing"
              :data="pagedRows"
              row-key="progress.submission_id"
              border
            >
              <el-table-column label="作品" min-width="240">
                <template #default="{ row }">
                  <div class="work-cell">
                    <strong>{{ displayTitle(row.progress) }}</strong>
                    <span>
                      第 {{ workMeta.get(row.progress.submission_id)?.version_no ?? '—' }} 版
                      · {{ workMeta.get(row.progress.submission_id)?.track_name || '未记录赛道' }}
                    </span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="评审状态" width="122">
                <template #default="{ row }">
                  <StatusTag
                    :label="workflowLabel(row.state)"
                    :tone="workflowTone(row.state)"
                    effect="plain"
                  />
                </template>
              </el-table-column>
              <el-table-column label="确认进度" min-width="230">
                <template #default="{ row }">
                  <div class="progress-cell">
                    <div>
                      <strong>{{ row.progress.submitted_count }} / {{ row.progress.effective_assignment_count }}</strong>
                      <span>已确认 / 有效任务</span>
                    </div>
                    <el-progress
                      :percentage="completionPercent(row)"
                      :status="progressBarStatus(row)"
                      :stroke-width="7"
                      :show-text="false"
                    />
                    <small v-if="row.progress.effective_assignment_count - row.progress.submitted_count > 0">
                      还有 {{ row.progress.effective_assignment_count - row.progress.submitted_count }} 个任务待确认
                    </small>
                    <small v-else>全部有效任务已确认</small>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="已取消" width="86">
                <template #default="{ row }">
                  {{ row.progress.cancelled_count }}
                </template>
              </el-table-column>
              <el-table-column label="平均分" width="128">
                <template #default="{ row }">
                  <strong v-if="row.progress.results_released && row.progress.average_score !== null" class="score-value">
                    {{ row.progress.average_score }} 分
                  </strong>
                  <span v-else class="table-muted">完成后显示</span>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="116" fixed="right">
                <template #default="{ row }">
                  <el-button link type="primary" @click="openDetail(row)">查看</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <ul class="mobile-progress-list" aria-label="评审进度作品列表">
            <li v-for="row in pagedRows" :key="row.progress.submission_id" class="mobile-progress-card">
              <div class="mobile-progress-card__heading">
                <div>
                  <strong>{{ displayTitle(row.progress) }}</strong>
                  <span>
                    第 {{ workMeta.get(row.progress.submission_id)?.version_no ?? '—' }} 版
                    · {{ workMeta.get(row.progress.submission_id)?.track_name || '未记录赛道' }}
                  </span>
                </div>
                <StatusTag
                  :label="workflowLabel(row.state)"
                  :tone="workflowTone(row.state)"
                  effect="plain"
                />
              </div>
              <el-progress
                :percentage="completionPercent(row)"
                :status="progressBarStatus(row)"
                :stroke-width="8"
                :show-text="false"
              />
              <dl>
                <div>
                  <dt>确认进度</dt>
                  <dd>{{ row.progress.submitted_count }} / {{ row.progress.effective_assignment_count }}（已确认 / 有效任务）</dd>
                </div>
                <div>
                  <dt>取消任务</dt>
                  <dd>{{ row.progress.cancelled_count }} 个，不计入有效任务</dd>
                </div>
                <div>
                  <dt>平均分</dt>
                  <dd v-if="row.progress.results_released && row.progress.average_score !== null">
                    {{ row.progress.average_score }} 分
                  </dd>
                  <dd v-else>全部有效任务确认后显示</dd>
                </div>
              </dl>
              <el-button type="primary" plain @click="openDetail(row)">查看任务与结果</el-button>
            </li>
          </ul>

          <div class="pagination-row">
            <el-pagination
              v-model:current-page="page"
              v-model:page-size="size"
              :total="filteredRows.length"
              :page-sizes="[10, 20, 50]"
              layout="total, sizes, prev, pager, next"
              background
              @current-change="handlePageChange"
              @size-change="handleSizeChange"
            />
          </div>
        </template>
      </section>
    </template>

    <el-drawer
      v-model="detailVisible"
      append-to-body
      class="review-progress-detail-drawer"
      size="min(680px, 100vw)"
      :with-header="false"
      :close-on-click-modal="!cancelSubmitting"
    >
      <div class="detail-shell">
        <header class="detail-header">
          <div>
            <h2>{{ selectedAssignmentLabel }}</h2>
            <p v-if="selectedRow">评审任务与结果</p>
          </div>
          <el-button text aria-label="关闭评审详情" @click="detailVisible = false">×</el-button>
        </header>

        <div v-if="selectedRow" class="detail-body">
          <section class="detail-summary">
            <div>
              <span>当前状态</span>
              <StatusTag
                :label="workflowLabel(selectedRow.state)"
                :tone="workflowTone(selectedRow.state)"
              />
            </div>
            <div>
              <span>确认进度</span>
              <strong>{{ selectedRow.progress.submitted_count }} / {{ selectedRow.progress.effective_assignment_count }}</strong>
            </div>
            <div>
              <span>已取消任务</span>
              <strong>{{ selectedRow.progress.cancelled_count }}</strong>
            </div>
          </section>

          <el-alert
            v-if="!selectedRow.progress.results_released"
            type="info"
            show-icon
            :closable="false"
            title="评分结果尚未公布"
            :description="`全部有效评委确认后才会显示个人评分和平均分。当前已确认 ${selectedRow.progress.submitted_count} / ${selectedRow.progress.effective_assignment_count}。`"
          />

          <section v-if="selectedRow.progress.results_released" class="result-section">
            <div class="result-average">
              <span>最终平均分</span>
              <strong>{{ formatScore(selectedRow.progress.average_score) }}</strong>
            </div>
            <article
              v-for="result in releasedResults"
              :key="result.assignment_id"
              class="result-card"
            >
              <header>
                <strong>{{ reviewerDisplayName(result.reviewer_id) }}</strong>
                <span>总分 <b>{{ result.total_score }}</b> 分</span>
              </header>
              <ul>
                <li v-for="score in result.scores" :key="score.rubric_id">
                  <div>
                    <span>{{ rubricName(score.rubric_id) }}</span>
                    <strong>{{ score.score }} 分</strong>
                  </div>
                  <p v-if="score.comment">{{ score.comment }}</p>
                </li>
              </ul>
            </article>
          </section>

          <section class="task-section">
            <div class="task-section__heading">
              <div>
                <h3>有效评委任务</h3>
                <p>已确认 {{ selectedRow.summary.confirmed }}，待处理 {{ selectedRow.summary.pending }}。</p>
              </div>
              <el-button
                v-if="canCreateAssignment && selectedRow.summary.effective < 3"
                type="primary"
                plain
                :disabled="!assignmentWindow.allowed || refreshing"
                :title="!assignmentWindow.allowed ? assignmentWindow.reason : undefined"
                @click="openSupplement"
              >
                {{ supplementLabel }}
              </el-button>
            </div>
            <p v-if="canCreateAssignment && !assignmentWindow.allowed" class="disabled-reason">
              {{ assignmentWindow.reason }}
            </p>

            <el-alert
              v-if="!canViewAssignments"
              type="info"
              show-icon
              :closable="false"
              title="当前账号无法查看评委任务明细"
              description="仍可查看当前作品的确认进度与已完成后的评审结果。"
            />
            <PageState
              v-else-if="effectiveTasks.length === 0"
              state="empty"
              title="暂无有效评委任务"
              description="当前作品的有效评委为 0 名，需要重新分配 2～3 名评委。"
            />
            <ul v-else class="task-list">
              <li v-for="task in effectiveTasks" :key="task.id" class="task-row">
                <span class="task-row__avatar" aria-hidden="true">评</span>
                <div class="task-row__copy">
                  <strong>{{ reviewerDisplayName(task.reviewer_id) }}</strong>
                  <span v-if="task.submitted_at">确认时间：{{ formatContestDateTime(task.submitted_at) }}</span>
                  <span v-else>尚未确认评分</span>
                </div>
                <StatusTag
                  :label="assignmentStatusLabel(task.status)"
                  :tone="assignmentStatusTone(task.status)"
                  effect="plain"
                />
                <el-button
                  v-if="canCancelAssignment && isAssignmentCancelable(task.status)"
                  link
                  type="danger"
                  :disabled="!cancelWindow.allowed || cancelSubmitting"
                  :title="!cancelWindow.allowed ? cancelWindow.reason : undefined"
                  @click="openCancelDialog(task)"
                >
                  取消任务
                </el-button>
              </li>
            </ul>
            <p
              v-if="canCancelAssignment && !cancelWindow.allowed && effectiveTasks.some((task) => isAssignmentCancelable(task.status))"
              class="disabled-reason"
            >
              {{ cancelWindow.reason }}
            </p>
          </section>

          <section v-if="cancelledTasks.length" class="task-section cancelled-section">
            <div class="task-section__heading">
              <div>
                <h3>已取消任务</h3>
                <p>以下任务保留历史记录，不计入有效任务数和平均分。</p>
              </div>
            </div>
            <ul class="task-list">
              <li v-for="task in cancelledTasks" :key="task.id" class="task-row">
                <span class="task-row__avatar is-cancelled" aria-hidden="true">评</span>
                <div class="task-row__copy">
                  <strong>{{ reviewerDisplayName(task.reviewer_id) }}</strong>
                  <span>已取消，不再计入评审完成度</span>
                </div>
                <StatusTag
                  :label="assignmentStatusLabel(task.status)"
                  :tone="assignmentStatusTone(task.status)"
                  effect="plain"
                />
              </li>
            </ul>
          </section>
        </div>

        <footer class="detail-footer">
          <el-button @click="detailVisible = false">关闭</el-button>
        </footer>
      </div>
    </el-drawer>

    <ReviewAssignmentDrawer
      v-model="assignmentDrawerVisible"
      :edition-id="editionId"
      :target="assignmentTarget"
      @assigned="handleAssigned"
    />

    <ReviewCancelDialog
      v-model="cancelDialogVisible"
      :assignment="cancelTarget"
      :work-title="selectedAssignmentLabel"
      :submitting="cancelSubmitting"
      :error="cancelError"
      @confirm="confirmCancel"
      @closed="handleCancelClosed"
    />
  </div>
</template>

<style scoped>
.review-workspace-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.review-workspace-shell,
.review-content-card {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.header-fact {
  display: inline-flex;
  align-items: baseline;
  gap: var(--space-1);
  padding-left: var(--space-3);
  border-left: 1px solid rgb(255 255 255 / 0.18);
}

.header-fact > span {
  color: rgb(255 255 255 / 0.58);
  font-size: var(--font-size-xs);
}

.header-fact strong {
  color: rgb(255 255 255 / 0.9);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.review-content-card {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-5);
}

.review-toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.review-toolbar h2,
.review-toolbar p {
  margin: 0;
}

.review-toolbar h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.review-toolbar p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.summary-pills {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.summary-pills span {
  display: inline-flex;
  min-height: 30px;
  align-items: center;
  gap: var(--space-1);
  padding: 0 var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.summary-pills b {
  color: var(--color-text-primary);
}

.filter-row {
  display: grid;
  grid-template-columns: minmax(220px, 1fr) 190px auto auto;
  gap: var(--space-2);
  align-items: center;
}

.filter-row :deep(.el-select) {
  width: 100%;
}

.work-cell {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.work-cell strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.work-cell span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.progress-cell {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
}

.progress-cell > div {
  display: flex;
  align-items: baseline;
  gap: var(--space-2);
}

.progress-cell strong {
  color: var(--color-text-primary);
  font-variant-numeric: tabular-nums;
}

.progress-cell span,
.progress-cell small {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.score-value {
  color: var(--color-primary);
  font-variant-numeric: tabular-nums;
}

.table-muted {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.desktop-progress-table :deep(.el-button.is-link) {
  min-height: 44px;
}

.mobile-progress-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-progress-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-progress-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-progress-card__heading > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.mobile-progress-card__heading strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-progress-card__heading span,
.mobile-progress-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-progress-card dl,
.mobile-progress-card dd {
  margin: 0;
}

.mobile-progress-card dl {
  display: grid;
  gap: var(--space-2);
}

.mobile-progress-card dl > div {
  display: grid;
  grid-template-columns: 72px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-progress-card dd {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
}

.detail-shell {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
  background: var(--color-bg-page);
}

.detail-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.detail-header h2,
.detail-header p {
  margin: 0;
}

.detail-header h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  overflow-wrap: anywhere;
}

.detail-header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.detail-header :deep(.el-button) {
  width: 44px;
  height: 44px;
  flex: 0 0 auto;
  padding: 0;
  font-size: var(--font-size-xl);
}

.detail-body {
  display: grid;
  flex: 1 1 auto;
  min-height: 0;
  align-content: start;
  gap: var(--space-4);
  padding: var(--space-5);
  overflow-y: auto;
}

.detail-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-3);
}

.detail-summary > div {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.detail-summary span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.detail-summary strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-variant-numeric: tabular-nums;
}

.result-section,
.task-section {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
}

.result-average {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-success);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.result-average span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.result-average strong {
  color: var(--color-primary);
  font-size: var(--font-size-xl);
  font-variant-numeric: tabular-nums;
}

.result-card,
.task-section {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.result-card header {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--color-border-light);
}

.result-card header strong {
  color: var(--color-text-primary);
}

.result-card header span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-variant-numeric: tabular-nums;
}

.result-card header b {
  color: var(--color-primary);
}

.result-card ul,
.task-list {
  display: grid;
  gap: var(--space-2);
  padding: 0;
  margin: var(--space-3) 0 0;
  list-style: none;
}

.result-card li {
  display: grid;
  gap: var(--space-1);
  padding: var(--space-2) 0;
  border-bottom: 1px solid var(--color-border-light);
}

.result-card li:last-child {
  border-bottom: 0;
}

.result-card li > div {
  display: flex;
  justify-content: space-between;
  gap: var(--space-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.result-card li strong {
  color: var(--color-text-primary);
  font-variant-numeric: tabular-nums;
}

.result-card li p {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.task-section__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.task-section__heading h3,
.task-section__heading p {
  margin: 0;
}

.task-section__heading h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.task-section__heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.disabled-reason {
  margin: 0;
  color: var(--color-warning);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.task-list {
  margin-top: 0;
}

.task-row {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2) 0;
  border-bottom: 1px solid var(--color-border-light);
}

.task-row:last-child {
  border-bottom: 0;
}

.task-row__avatar {
  display: grid;
  width: 34px;
  height: 34px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: 50%;
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.task-row__avatar.is-cancelled {
  color: var(--color-text-muted);
  background: var(--color-bg-subtle);
}

.task-row__copy {
  display: grid;
  min-width: 0;
  flex: 1 1 auto;
  gap: 2px;
}

.task-row__copy strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.task-row__copy span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.task-row :deep(.el-button.is-link) {
  min-height: 44px;
}

.detail-footer {
  display: flex;
  justify-content: flex-end;
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.detail-footer :deep(.el-button) {
  min-width: 96px;
}

@media (max-width: 1000px) {
  .review-toolbar {
    flex-direction: column;
  }

  .summary-pills {
    justify-content: flex-start;
  }
}

@media (max-width: 900px) {
  .desktop-progress-table {
    display: none;
  }

  .mobile-progress-list {
    display: grid;
  }
}

@media (max-width: 760px) {
  .review-workspace-page {
    padding: var(--space-3);
  }

  .review-content-card {
    padding: var(--space-4);
  }

  .filter-row {
    grid-template-columns: 1fr 1fr;
  }

  .filter-row > :first-child {
    grid-column: 1 / -1;
  }

  .filter-row > :nth-child(2) {
    grid-column: 1 / -1;
  }

  .filter-row :deep(.el-button) {
    width: 100%;
  }

  .header-fact {
    padding-left: 0;
    border-left: 0;
  }

  .pagination-row {
    justify-content: flex-start;
    overflow-x: auto;
  }

  .detail-header,
  .detail-body,
  .detail-footer {
    padding-inline: var(--space-4);
  }

  .detail-summary {
    grid-template-columns: 1fr;
  }

  .task-row {
    flex-wrap: wrap;
  }

  .task-row :deep(.el-button.is-link) {
    margin-left: auto;
  }

  .detail-footer :deep(.el-button) {
    width: 100%;
  }
}
</style>
