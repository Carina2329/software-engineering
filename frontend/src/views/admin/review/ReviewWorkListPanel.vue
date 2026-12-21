<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import {
  REVIEW_WORK_STATE_FILTERS,
  REVIEW_WORK_STATE_LABELS,
  REVIEW_WORK_STATE_TONES,
  type AssignmentWindow,
  type ReviewWorkRow,
  type ReviewWorkState,
  type ReviewWorkspaceTab,
} from './reviewHelpers'

const props = defineProps<{
  editionId: string
  mode: ReviewWorkspaceTab
  rows: ReviewWorkRow[]
  refreshing: boolean
  canCreateAssignment: boolean
  canViewProgress: boolean
  assignmentWindow: AssignmentWindow
}>()

const emit = defineEmits<{
  openWork: [work: ReviewWorkRow, startAssign: boolean]
}>()

const route = useRoute()
const router = useRouter()

const keyword = ref('')
const stateFilter = ref<'' | ReviewWorkState>('')
const page = ref(1)
const size = ref(10)
const mobileFiltersOpen = ref(false)

const activeFilterCount = computed(() => (
  (keyword.value.trim() ? 1 : 0) + (stateFilter.value ? 1 : 0)
))
const filteredRows = computed(() => {
  const term = keyword.value.trim().toLowerCase()
  return props.rows.filter((row) => {
    if (stateFilter.value && row.state !== stateFilter.value) return false
    if (!term) return true
    return row.title.toLowerCase().includes(term)
  })
})
const pagedRows = computed(() => {
  const start = (page.value - 1) * size.value
  return filteredRows.value.slice(start, start + size.value)
})

watch(
  () => route.query,
  (query) => {
    keyword.value = String(query.keyword ?? '')
    stateFilter.value = normalizeState(query.state)
    page.value = normalizePage(query.page)
  },
  { immediate: true },
)

watch(
  () => props.mode,
  () => {
    mobileFiltersOpen.value = false
  },
)

function normalizeState(value: unknown): '' | ReviewWorkState {
  const text = String(value ?? '')
  return ['UNASSIGNED', 'INCOMPLETE', 'PENDING_REVIEW', 'IN_REVIEW', 'COMPLETED']
    .includes(text)
    ? text as ReviewWorkState
    : ''
}

function normalizePage(value: unknown): number {
  const parsed = Number(value)
  return Number.isInteger(parsed) && parsed > 0 ? parsed : 1
}

function pushQuery(nextPage = 1): void {
  void router.push({
    name: 'admin-reviews',
    query: {
      edition_id: props.editionId,
      tab: props.mode,
      ...(keyword.value.trim() ? { keyword: keyword.value.trim() } : {}),
      ...(stateFilter.value ? { state: stateFilter.value } : {}),
      ...(nextPage > 1 ? { page: String(nextPage) } : {}),
    },
  })
}

function applyFilters(): void {
  page.value = 1
  pushQuery(1)
}

function resetFilters(): void {
  keyword.value = ''
  stateFilter.value = ''
  page.value = 1
  mobileFiltersOpen.value = false
  pushQuery(1)
}

function handlePageChange(value: number): void {
  page.value = value
  pushQuery(value)
}

function handleSizeChange(value: number): void {
  size.value = value
  page.value = 1
  pushQuery(1)
}

function progressPercent(row: ReviewWorkRow): number {
  if (row.summary.effective <= 0) return 0
  return Math.min(100, Math.round(row.summary.confirmed / row.summary.effective * 100))
}

function actionFor(row: ReviewWorkRow): { label: string; startAssign: boolean } {
  if (props.mode === 'progress') {
    if (props.canCreateAssignment && row.state === 'UNASSIGNED') {
      return { label: '去分配', startAssign: true }
    }
    if (props.canCreateAssignment && row.state === 'INCOMPLETE') {
      return { label: '补分配 1 名评委', startAssign: true }
    }
    return { label: '查看详情', startAssign: false }
  }
  if (!props.canCreateAssignment) return { label: '查看详情', startAssign: false }
  if (row.state === 'UNASSIGNED') return { label: '分配评委', startAssign: true }
  if (row.state === 'COMPLETED' && row.summary.effective === 2) {
    return { label: '增加评委', startAssign: true }
  }
  if (row.summary.effective < 3) {
    return { label: '补分配 1 名评委', startAssign: true }
  }
  return { label: '查看详情', startAssign: false }
}

function isActionDisabled(startAssign: boolean): boolean {
  return props.refreshing || (startAssign && !props.assignmentWindow.allowed)
}

function actionTitle(startAssign: boolean): string | undefined {
  return startAssign && !props.assignmentWindow.allowed
    ? props.assignmentWindow.reason
    : undefined
}

function openRow(row: ReviewWorkRow): void {
  const action = actionFor(row)
  if (isActionDisabled(action.startAssign)) return
  emit('openWork', row, action.startAssign)
}
</script>

<template>
  <section class="review-content-card" :aria-busy="refreshing">
    <div class="panel-toolbar">
      <div>
        <h2>作品列表</h2>
        <p v-if="mode === 'assignments'">在作品详情中分配、调整或取消评委。</p>
        <p v-else>查看每件作品的确认进度和评审完成后的评分结果。</p>
      </div>
      <div class="panel-toolbar__actions">
        <span class="work-total">共 {{ rows.length }} 件</span>
        <el-button
          class="mobile-filter-toggle"
          plain
          @click="mobileFiltersOpen = !mobileFiltersOpen"
        >
          {{ mobileFiltersOpen ? '收起筛选' : '筛选' }}
          <span v-if="activeFilterCount" class="filter-count">{{ activeFilterCount }}</span>
        </el-button>
      </div>
    </div>

    <div class="filter-row" :class="{ 'is-mobile-open': mobileFiltersOpen }">
      <el-input
        v-model="keyword"
        clearable
        placeholder="搜索作品名称"
        aria-label="搜索作品名称"
        @keyup.enter="applyFilters"
        @clear="applyFilters"
      />
      <el-select
        v-model="stateFilter"
        placeholder="全部状态"
        aria-label="作品状态"
        @change="applyFilters"
      >
        <el-option
          v-for="option in REVIEW_WORK_STATE_FILTERS"
          :key="option.value"
          :value="option.value"
          :label="option.label"
        />
      </el-select>
      <el-button type="primary" @click="applyFilters">查询</el-button>
      <el-button @click="resetFilters">重置</el-button>
    </div>

    <div v-loading="refreshing" class="list-content">
      <PageState
        v-if="rows.length === 0"
        state="empty"
        title="暂无可评审作品"
        description="当前届次尚无已提交作品，完成正式提交后会显示在这里。"
      />
      <PageState
        v-else-if="filteredRows.length === 0"
        state="empty"
        title="没有符合条件的作品"
        description="请调整搜索关键词或状态后重试。"
      >
        <template #actions>
          <el-button type="primary" @click="resetFilters">清空筛选</el-button>
        </template>
      </PageState>

      <template v-else>
        <div class="desktop-work-table">
          <el-table :data="pagedRows" row-key="id" border>
            <el-table-column prop="title" label="作品名称" min-width="210">
              <template #default="{ row }">
                <strong class="work-title">{{ row.title }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="状态" width="112">
              <template #default="{ row }">
                <StatusTag
                  :label="REVIEW_WORK_STATE_LABELS[row.state as ReviewWorkState]"
                  :tone="REVIEW_WORK_STATE_TONES[row.state as ReviewWorkState]"
                  effect="plain"
                />
              </template>
            </el-table-column>
            <el-table-column label="评委人数" width="104">
              <template #default="{ row }">
                <span class="numeric-text">{{ row.summary.effective }} 名</span>
              </template>
            </el-table-column>
            <el-table-column label="确认进度" min-width="210">
              <template #default="{ row }">
                <div class="progress-cell">
                  <span>{{ row.summary.effective }} 名评委，{{ row.summary.confirmed }} 名已确认</span>
                  <el-progress
                    :percentage="progressPercent(row)"
                    :status="row.state === 'COMPLETED' ? 'success' : undefined"
                    :stroke-width="7"
                    :show-text="false"
                  />
                </div>
              </template>
            </el-table-column>
            <el-table-column v-if="mode === 'progress'" label="得分" width="152">
              <template #default="{ row }">
                <strong
                  v-if="canViewProgress && row.progress?.results_released && row.progress.average_score"
                  class="score-value"
                >
                  {{ row.progress.average_score }} 分
                </strong>
                <span v-else class="muted-text">全部评委确认后显示</span>
              </template>
            </el-table-column>
            <el-table-column label="操作" width="176">
              <template #default="{ row }">
                <el-button
                  type="primary"
                  plain
                  size="small"
                  :disabled="isActionDisabled(actionFor(row).startAssign)"
                  :title="actionTitle(actionFor(row).startAssign)"
                  @click="openRow(row)"
                >
                  {{ actionFor(row).label }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <ul class="mobile-work-list" aria-label="评审作品列表">
          <li v-for="row in pagedRows" :key="row.id" class="mobile-work-card">
            <div class="mobile-work-card__heading">
              <strong>{{ row.title }}</strong>
              <StatusTag
                :label="REVIEW_WORK_STATE_LABELS[row.state]"
                :tone="REVIEW_WORK_STATE_TONES[row.state]"
                effect="plain"
              />
            </div>
            <div class="mobile-work-card__progress">
              <span>{{ row.summary.effective }} 名评委，{{ row.summary.confirmed }} 名已确认</span>
              <el-progress
                :percentage="progressPercent(row)"
                :status="row.state === 'COMPLETED' ? 'success' : undefined"
                :stroke-width="7"
                :show-text="false"
              />
            </div>
            <el-button
              type="primary"
              plain
              :disabled="isActionDisabled(actionFor(row).startAssign)"
              :title="actionTitle(actionFor(row).startAssign)"
              @click="openRow(row)"
            >
              {{ actionFor(row).label }}
            </el-button>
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
    </div>
  </section>
</template>

<style scoped>
.review-content-card {
  display: grid;
  min-width: 0;
  gap: var(--space-4);
  padding: var(--space-5);
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.panel-toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.panel-toolbar h2,
.panel-toolbar p {
  margin: 0;
}

.panel-toolbar h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.panel-toolbar p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.panel-toolbar__actions {
  display: flex;
  flex: 0 0 auto;
  align-items: center;
  gap: var(--space-2);
}

.work-total {
  display: inline-flex;
  min-height: 30px;
  align-items: center;
  padding: 0 var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-xs);
}

.mobile-filter-toggle {
  display: none;
}

.filter-count {
  display: inline-grid;
  min-width: 18px;
  height: 18px;
  margin-left: var(--space-1);
  place-items: center;
  border-radius: var(--radius-pill);
  color: var(--color-text-inverse);
  background: var(--color-primary);
  font-size: 11px;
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

.list-content {
  min-width: 0;
}

.desktop-work-table {
  max-width: 100%;
  overflow-x: auto;
}

.work-title {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.numeric-text {
  color: var(--color-text-primary);
  font-variant-numeric: tabular-nums;
}

.progress-cell {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.score-value {
  color: var(--color-primary);
  font-variant-numeric: tabular-nums;
}

.muted-text {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.desktop-work-table :deep(.el-button) {
  min-height: 40px;
}

.mobile-work-list {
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

.mobile-work-card__heading strong {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-work-card__progress {
  display: grid;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  margin-top: var(--space-4);
}

@media (max-width: 900px) {
  .desktop-work-table {
    display: none;
  }

  .mobile-work-list {
    display: grid;
  }
}

@media (max-width: 760px) {
  .review-content-card {
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .mobile-filter-toggle {
    display: inline-flex;
  }

  .filter-row {
    display: none;
    grid-template-columns: 1fr 1fr;
  }

  .filter-row.is-mobile-open {
    display: grid;
  }

  .filter-row > :first-child,
  .filter-row > :nth-child(2) {
    grid-column: 1 / -1;
  }

  .filter-row :deep(.el-button) {
    width: 100%;
  }

  .mobile-work-card .el-button {
    width: 100%;
  }

  .pagination-row {
    justify-content: flex-start;
    overflow-x: auto;
  }
}
</style>
