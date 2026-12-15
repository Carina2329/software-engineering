<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../../api/request'
import { getContest, getContestEdition } from '../../../api/contest'
import { getReviewConfigErrorMessage } from '../../../api/review'
import EditionWorkspaceHeader from '../../../components/contest/EditionWorkspaceHeader.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import ReviewAssignmentDrawer from '../../../components/review/ReviewAssignmentDrawer.vue'
import type { ReviewAssignmentTarget } from '../../../components/review/ReviewAssignmentDrawer.vue'
import ReviewWorkspaceTabs from '../../../components/review/ReviewWorkspaceTabs.vue'
import { useCurrentMenus } from '../../../layouts/useCurrentMenus'
import type { EditionDetail } from '../../../types/contest'
import { EDITION_STATUS_LABELS, formatContestDateTime } from '../../../types/contest'
import type {
  ReviewAssignmentItem,
} from '../../../types/review'
import type { WorkSubmissionItem } from '../../../types/work'
import {
  ASSIGNMENT_WORKFLOW_LABELS,
  ASSIGNMENT_WORKFLOW_TONES,
  assignmentWorkflowState,
  fetchAllReviewAssignments,
  fetchAllSubmittedWorks,
  getAssignmentWindow,
  groupAssignmentsBySubmission,
  type AssignmentSummary,
  type AssignmentWorkflowState,
  summarizeAssignments,
  workDisplayTitle,
} from './reviewHelpers'

interface AssignmentWorkRow {
  work: WorkSubmissionItem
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
const canCreate = computed(() => hasPermission('review:assignment:create'))
const canViewProgress = computed(() => (
  hasPermission('review:progress:view') && hasPermission('review:result:view')
))
const assignmentWindow = computed(() => getAssignmentWindow(edition.value))
const canAssignNow = computed(() => canCreate.value && assignmentWindow.value.allowed)

const edition = ref<EditionDetail | null>(null)
const contestName = ref('')
const works = ref<WorkSubmissionItem[]>([])
const assignments = ref<ReviewAssignmentItem[]>([])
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
const drawerVisible = ref(false)
const assignmentTarget = ref<ReviewAssignmentTarget | null>(null)

const groupedAssignments = computed(() => groupAssignmentsBySubmission(assignments.value))
const workRows = computed<AssignmentWorkRow[]>(() => works.value.map((work) => {
  const summary = summarizeAssignments(groupedAssignments.value.get(work.id) ?? [])
  return {
    work,
    summary,
    state: assignmentWorkflowState(summary),
  }
}))
const counts = computed(() => {
  const result = {
    total: workRows.value.length,
    unassigned: 0,
    inProgress: 0,
    completed: 0,
    attention: 0,
  }
  for (const row of workRows.value) {
    if (row.state === 'UNASSIGNED') result.unassigned += 1
    else if (row.state === 'COMPLETED') result.completed += 1
    else if (row.state === 'IN_PROGRESS') result.inProgress += 1
    else result.attention += 1
  }
  return result
})
const filteredRows = computed(() => {
  const term = keyword.value.trim().toLowerCase()
  return workRows.value.filter((row) => {
    if (stateFilter.value && row.state !== stateFilter.value) return false
    if (!term) return true
    const haystack = [
      row.work.work_title || '',
      row.work.track_name || '',
      row.work.content_summary || '',
    ].join(' ').toLowerCase()
    return haystack.includes(term)
  })
})
const pagedRows = computed(() => {
  const start = (page.value - 1) * size.value
  return filteredRows.value.slice(start, start + size.value)
})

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

function statusTone(status: EditionDetail['status']): 'info' | 'success' | 'warning' | 'danger' {
  if (status === 'REGISTERING' || status === 'SUBMITTING') return 'success'
  if (status === 'REVIEWING' || status === 'PUBLISHING') return 'warning'
  return 'info'
}

function syncQuery(): void {
  void router.replace({
    name: 'admin-review-assignments',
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
    forbidden.value = false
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
    const [workData, assignmentData, contest] = await Promise.all([
      fetchAllSubmittedWorks(editionId.value),
      fetchAllReviewAssignments(editionId.value),
      getContest(editionDetail.contest_id),
    ])
    edition.value = editionDetail
    contestName.value = contest.contest_name
    works.value = workData
    assignments.value = assignmentData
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
        '评委分配数据暂时加载失败，请稍后重试。',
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

function openAssignment(row: AssignmentWorkRow): void {
  if (!canAssignNow.value || row.summary.effective >= 3) return
  assignmentTarget.value = {
    id: row.work.id,
    title: workDisplayTitle(row.work.work_title),
    versionNo: row.work.version_no,
    trackName: row.work.track_name,
    existingEffective: row.summary.effective,
  }
  drawerVisible.value = true
}

async function handleAssigned(): Promise<void> {
  await loadData(true)
}

function statusGroupSummary(state: AssignmentWorkflowState): string {
  return ASSIGNMENT_WORKFLOW_LABELS[state]
}

function statusGroupTone(state: AssignmentWorkflowState) {
  return ASSIGNMENT_WORKFLOW_TONES[state]
}

function rowActionLabel(row: AssignmentWorkRow): string {
  return row.summary.effective === 0 ? '分配评委' : '补分配'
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
        :edition-name="edition?.edition_name || '评委分配'"
        :year="edition?.year"
        :status-label="edition ? EDITION_STATUS_LABELS[edition.status] : ''"
        :status-tone="edition ? statusTone(edition.status) : 'info'"
        back-label="返回作品与评审"
        @back="backToOverview"
      >
        <template v-if="edition" #meta>
          <span class="header-fact">
            <span>作品截止</span>
            <strong>{{ formatContestDateTime(edition.work_deadline) }}</strong>
          </span>
          <span class="header-fact">
            <span>评审开始</span>
            <strong>{{ formatContestDateTime(edition.review_start) }}</strong>
          </span>
        </template>
      </EditionWorkspaceHeader>
      <ReviewWorkspaceTabs
        v-if="editionId"
        :edition-id="editionId"
        :contest-id="edition?.contest_id"
        active="assignments"
        :show-assignments="true"
        :show-progress="canViewProgress"
      />
    </section>

    <PageState
      v-if="initialLoading"
      state="loading"
      title="正在加载评委分配"
    />
    <PageState
      v-else-if="forbidden"
      state="forbidden"
      title="无权查看评委分配"
      description="当前账号无法查看该届次的评委分配。如需处理，请联系赛事管理员。"
    />
    <PageState
      v-else-if="loadError"
      state="error"
      title="评委分配加载失败"
      :description="loadError"
      @retry="loadData()"
    />
    <template v-else-if="edition">
      <el-alert
        v-if="!canCreate"
        type="info"
        show-icon
        :closable="false"
        title="当前账号只能查看评委分配"
        description="新增或补分配评委需要赛事管理权限；如需调整，请联系赛事管理员。"
      />
      <el-alert
        v-else-if="!assignmentWindow.allowed"
        type="warning"
        show-icon
        :closable="false"
        title="当前不能分配评委"
        :description="assignmentWindow.reason"
      />

      <section class="review-content-card">
        <div class="review-toolbar">
          <div>
            <h2>评委分配</h2>
            <p>为已提交作品分配 2～3 名有效评委；补分配每次增加 1 名，累计不超过 3 名。</p>
          </div>
          <div class="summary-pills" aria-label="分配概览">
            <span><b>{{ counts.total }}</b> 件作品</span>
            <span><b>{{ counts.unassigned }}</b> 未分配</span>
            <span><b>{{ counts.inProgress + counts.attention }}</b> 待处理</span>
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
            placeholder="全部分配状态"
            aria-label="分配状态"
            @change="applyFilters"
          >
            <el-option value="" label="全部分配状态" />
            <el-option
              v-for="(label, value) in ASSIGNMENT_WORKFLOW_LABELS"
              :key="value"
              :value="value"
              :label="label"
            />
          </el-select>
          <el-button type="primary" @click="applyFilters">查询</el-button>
          <el-button @click="resetFilters">重置</el-button>
        </div>

        <PageState
          v-if="works.length === 0"
          state="empty"
          title="暂无已提交作品"
          description="作品截止并完成正式提交后，会在这里进入评委分配。"
        />
        <PageState
          v-else-if="filteredRows.length === 0"
          state="empty"
          title="没有符合条件的作品"
          description="请调整关键词或分配状态后重试。"
        >
          <template #actions>
            <el-button type="primary" @click="resetFilters">清空筛选</el-button>
          </template>
        </PageState>

        <template v-else>
          <div class="desktop-assignment-table">
            <el-table
              v-loading="refreshing"
              :data="pagedRows"
              row-key="work.id"
              border
            >
              <el-table-column label="作品" min-width="240">
                <template #default="{ row }">
                  <div class="work-cell">
                    <strong>{{ workDisplayTitle(row.work.work_title) }}</strong>
                    <span>第 {{ row.work.version_no }} 版 · {{ row.work.track_name || '未记录赛道' }}</span>
                  </div>
                </template>
              </el-table-column>
              <el-table-column label="提交时间" width="168">
                <template #default="{ row }">
                  {{ formatContestDateTime(row.work.submit_time) }}
                </template>
              </el-table-column>
              <el-table-column label="分配状态" width="120">
                <template #default="{ row }">
                  <StatusTag
                    :label="statusGroupSummary(row.state)"
                    :tone="statusGroupTone(row.state)"
                    effect="plain"
                  />
                </template>
              </el-table-column>
              <el-table-column label="分配进度" min-width="250">
                <template #default="{ row }">
                  <div class="assignment-counts">
                    <span>已分配 <b>{{ row.summary.effective }}</b></span>
                    <span>已确认 <b>{{ row.summary.confirmed }}</b></span>
                    <span>待处理 <b>{{ row.summary.pending }}</b></span>
                  </div>
                  <small v-if="row.summary.cancelled">
                    另有 {{ row.summary.cancelled }} 个已取消任务
                  </small>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="142" fixed="right">
                <template #default="{ row }">
                  <el-button
                    v-if="canCreate && row.summary.effective < 3"
                    link
                    type="primary"
                    :disabled="!canAssignNow || refreshing"
                    :title="!assignmentWindow.allowed ? assignmentWindow.reason : undefined"
                    @click="openAssignment(row)"
                  >
                    {{ rowActionLabel(row) }}
                  </el-button>
                  <span v-else-if="row.summary.effective >= 3" class="table-muted">已满 3 人</span>
                  <span v-else class="table-muted">只读</span>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <ul class="mobile-assignment-list" aria-label="评委分配作品列表">
            <li v-for="row in pagedRows" :key="row.work.id" class="mobile-work-card">
              <div class="mobile-work-card__heading">
                <div>
                  <strong>{{ workDisplayTitle(row.work.work_title) }}</strong>
                  <span>第 {{ row.work.version_no }} 版 · {{ row.work.track_name || '未记录赛道' }}</span>
                </div>
                <StatusTag
                  :label="statusGroupSummary(row.state)"
                  :tone="statusGroupTone(row.state)"
                  effect="plain"
                />
              </div>
              <dl>
                <div>
                  <dt>提交时间</dt>
                  <dd>{{ formatContestDateTime(row.work.submit_time) }}</dd>
                </div>
                <div>
                  <dt>分配进度</dt>
                  <dd>已分配 {{ row.summary.effective }} · 已确认 {{ row.summary.confirmed }} · 待处理 {{ row.summary.pending }}</dd>
                </div>
                <div v-if="row.summary.cancelled">
                  <dt>取消记录</dt>
                  <dd>{{ row.summary.cancelled }} 个已取消任务，不计入有效任务</dd>
                </div>
              </dl>
              <div v-if="canCreate && row.summary.effective < 3" class="mobile-work-card__action">
                <el-button
                  type="primary"
                  plain
                  :disabled="!canAssignNow || refreshing"
                  @click="openAssignment(row)"
                >
                  {{ rowActionLabel(row) }}
                </el-button>
              </div>
              <p v-else-if="row.summary.effective >= 3" class="mobile-work-card__note">
                当前作品已有 3 名有效评委。
              </p>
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

    <ReviewAssignmentDrawer
      v-model="drawerVisible"
      :edition-id="editionId"
      :target="assignmentTarget"
      @assigned="handleAssigned"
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

.assignment-counts {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.assignment-counts b {
  color: var(--color-text-primary);
}

.desktop-assignment-table small {
  display: block;
  margin-top: var(--space-1);
  color: var(--color-text-muted);
  font-size: 11px;
}

.table-muted {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.desktop-assignment-table :deep(.el-button.is-link) {
  min-height: 44px;
}

.mobile-assignment-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-work-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-work-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-work-card__heading > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.mobile-work-card__heading strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-work-card__heading span,
.mobile-work-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-work-card dl,
.mobile-work-card dd {
  margin: 0;
}

.mobile-work-card dl {
  display: grid;
  gap: var(--space-2);
}

.mobile-work-card dl > div {
  display: grid;
  grid-template-columns: 76px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-work-card dd {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.mobile-work-card__action .el-button {
  width: 100%;
}

.mobile-work-card__note {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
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
  .desktop-assignment-table {
    display: none;
  }

  .mobile-assignment-list {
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
}
</style>
