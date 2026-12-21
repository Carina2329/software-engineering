<script setup lang="ts">
/**
 * 评委“我的评审任务”列表页。
 *
 * 【数据边界】页面只请求后端返回给当前登录评委本人的任务；不提供切换 reviewer_id 的入口，
 * 服务端也会拒绝查别人的任务。因此评委不会在列表看到他人任务或被取消的任务。
 *
 * 【URL 驱动】status（PENDING/IN_PROGRESS/SUBMITTED）和 page 存在路由查询参数里；watch 路由
 * 重新拉取，切换状态会回到第 1 页。currentPage/totalPages/hasPrevious/hasNext 只做分页按钮状态，
 * 真正的边界由后端分页参数校验。点击任务按 assignmentId 进入独立盲评详情页。
 * 加载中/空列表/错误分别呈现，错误可重试，不会把请求失败误显示成“没有任务”。
 */
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import {
  getReviewerTaskErrorMessage,
  listReviewAssignments,
} from '../../api/review'
import { formatContestDateTime } from '../../types/contest'
import {
  REVIEW_ASSIGNMENT_STATUS_LABELS,
  REVIEW_ASSIGNMENT_STATUS_TONES,
} from '../../types/review'
import type {
  ReviewAssignmentItem,
  ReviewAssignmentStatus,
} from '../../types/review'
import {
  anonymousWorkTitle,
  reviewTaskActionLabel,
} from './reviewTaskHelpers'

const PAGE_SIZE = 10
const STATUS_VALUES: ReviewAssignmentStatus[] = [
  'PENDING',
  'IN_PROGRESS',
  'SUBMITTED',
]

const route = useRoute()
const router = useRouter()

const items = ref<ReviewAssignmentItem[]>([])
const total = ref(0)
const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
let requestSequence = 0

const currentStatus = computed<ReviewAssignmentStatus | ''>(() => {
  const value = routeValue(route.query.status)
  return isAssignmentStatus(value) ? value : ''
})
const currentPage = computed(() => {
  const value = Number(routeValue(route.query.page))
  return Number.isInteger(value) && value >= 1 ? value : 1
})
const totalPages = computed(() => Math.max(1, Math.ceil(total.value / PAGE_SIZE)))
const hasPrevious = computed(() => currentPage.value > 1)
const hasNext = computed(() => currentPage.value < totalPages.value)
const filterDescription = computed(() => (
  currentStatus.value
    ? `当前仅展示“${REVIEW_ASSIGNMENT_STATUS_LABELS[currentStatus.value]}”任务。`
    : '查看分配给当前账号的全部评审任务。'
))

watch(
  () => [currentStatus.value, currentPage.value] as const,
  () => {
    items.value = []
    total.value = 0
    loaded.value = false
    void loadTasks()
  },
  { immediate: true },
)

function routeValue(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function isAssignmentStatus(value: string): value is ReviewAssignmentStatus {
  return STATUS_VALUES.includes(value as ReviewAssignmentStatus)
}

/** 按当前路由 status/page 请求本人任务；记录 loading/loaded/loadError 与总数，过期请求不落状态。 */
async function loadTasks(): Promise<void> {
  const sequence = ++requestSequence
  loading.value = true
  loadError.value = ''
  try {
    const data = await listReviewAssignments({
      status: currentStatus.value || undefined,
      page: currentPage.value,
      size: PAGE_SIZE,
    })
    if (sequence !== requestSequence) return
    if (data.total > 0 && currentPage.value > Math.ceil(data.total / PAGE_SIZE)) {
      const lastPage = Math.ceil(data.total / PAGE_SIZE)
      await router.replace({
        name: 'reviewer-tasks',
        query: {
          ...(currentStatus.value ? { status: currentStatus.value } : {}),
          ...(lastPage > 1 ? { page: String(lastPage) } : {}),
        },
      })
      return
    }
    items.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    if (sequence !== requestSequence) return
    loadError.value = getReviewerTaskErrorMessage(
      error,
      '评审任务暂时加载失败，请稍后重试。',
    )
    loaded.value = true
  } finally {
    if (sequence === requestSequence) {
      loading.value = false
    }
  }
}

/** 切换状态筛选：合法状态写回 URL 并把页码重置为 1，由路由 watch 统一触发加载。 */
function applyStatus(value: unknown): void {
  const next = isAssignmentStatus(String(value ?? '')) ? String(value) : ''
  void router.push({
    name: 'reviewer-tasks',
    query: next ? { status: next } : {},
  })
}

/** 只允许跳到 [1,totalPages] 内的页码；分页变化写 URL，保持刷新/返回可恢复。 */
function goPage(page: number): void {
  const target = Math.min(Math.max(page, 1), totalPages.value)
  if (target === currentPage.value || loading.value) return
  void router.push({
    name: 'reviewer-tasks',
    query: {
      ...(currentStatus.value ? { status: currentStatus.value } : {}),
      ...(target > 1 ? { page: String(target) } : {}),
    },
  })
}

function openTask(task: ReviewAssignmentItem): void {
  if (task.status === 'CANCELLED') return
  void router.push({
    name: 'reviewer-task-detail',
    params: { assignmentId: task.id },
    query: { from: route.fullPath },
  })
}
</script>

<template>
  <div class="reviewer-task-page">
    <PageHeader
      title="评审任务"
      subtitle="查看分配给当前账号的匿名评审任务，在截止前完成评分并最终确认。"
    >
      <StatusTag v-if="loaded && !loadError" :label="`共 ${total} 项`" tone="info" effect="plain" />
    </PageHeader>

    <WorkspaceSurface class="task-list-card" aria-label="评审任务列表">
      <header class="task-list-card__header">
        <div class="task-list-card__heading">
          <h2 id="task-list-title">任务列表</h2>
          <p>{{ filterDescription }}</p>
          <span v-if="loading" class="task-list-card__busy" role="status">正在更新列表…</span>
        </div>
        <FilterPanel
          class="task-list-card__filters"
          embedded
          aria-label="任务筛选"
          :loading="loading"
        >
          <div class="status-field">
            <label for="review-task-status">任务状态</label>
            <el-select
              id="review-task-status"
              :model-value="currentStatus"
              clearable
              placeholder="全部状态"
              aria-label="任务状态"
              @change="applyStatus"
            >
              <el-option
                v-for="status in STATUS_VALUES"
                :key="status"
                :label="REVIEW_ASSIGNMENT_STATUS_LABELS[status]"
                :value="status"
              />
            </el-select>
          </div>
          <template #actions>
            <el-button :disabled="loading" @click="loadTasks">刷新列表</el-button>
          </template>
        </FilterPanel>
      </header>

      <PageState
        v-if="loading && !loaded"
        state="loading"
        loading-text="正在加载评审任务"
      />

      <PageState
        v-else-if="loadError"
        state="error"
        title="评审任务暂时加载失败"
        :description="loadError"
        retry-text="重新加载"
        @retry="loadTasks"
      />

      <PageState
        v-else-if="loaded && items.length === 0"
        state="empty"
        :title="currentStatus ? '当前状态下没有评审任务' : '暂无评审任务'"
        :description="currentStatus
          ? '可以清除筛选条件，查看其他状态的评审任务。'
          : '当前没有分配给你的评审任务，分配后会显示在这里。'"
      >
        <template #actions>
          <el-button
            v-if="currentStatus"
            type="primary"
            @click="applyStatus('')"
          >
            查看全部任务
          </el-button>
        </template>
      </PageState>

      <ul v-else-if="loaded" class="task-list">
        <li
          v-for="task in items"
          :key="task.id"
          class="task-row"
          :class="{ 'is-cancelled': task.status === 'CANCELLED' }"
        >
          <div class="task-row__main">
            <p class="task-row__context">
              {{ task.contest_name || '未记录竞赛' }}
              <span aria-hidden="true">/</span>
              {{ task.edition_name || '未记录届次' }}
            </p>
            <h3>{{ anonymousWorkTitle(task.work_title, task.submission_id) }}</h3>
            <div class="task-row__status">
              <StatusTag
                :label="REVIEW_ASSIGNMENT_STATUS_LABELS[task.status]"
                :tone="REVIEW_ASSIGNMENT_STATUS_TONES[task.status]"
                effect="plain"
              />
              <span v-if="task.status === 'SUBMITTED' && task.submitted_at">
                确认于 {{ formatContestDateTime(task.submitted_at) }}
              </span>
              <span v-else-if="task.status === 'CANCELLED'">
                已取消的任务不计入评审完成度
              </span>
            </div>
          </div>

          <dl class="task-row__meta">
            <div>
              <dt>评分进度</dt>
              <dd>{{ task.completed_dimensions }} / {{ task.total_dimensions }} 项</dd>
            </div>
            <div>
              <dt>评分截止</dt>
              <dd>{{ task.publish_start ? formatContestDateTime(task.publish_start) : '暂无截止时间' }}</dd>
            </div>
            <div v-if="task.total_score !== null">
              <dt>当前总分</dt>
              <dd>{{ task.total_score }} 分</dd>
            </div>
          </dl>

          <div v-if="task.status !== 'CANCELLED'" class="task-row__action">
            <el-button
              :type="task.status === 'PENDING' || task.status === 'IN_PROGRESS' ? 'primary' : 'default'"
              plain
              :disabled="loading"
              @click="openTask(task)"
            >
              {{ reviewTaskActionLabel(task) }}
            </el-button>
          </div>
        </li>
      </ul>

      <footer v-if="loaded && !loadError && items.length > 0" class="task-list-card__footer">
        <span>第 {{ currentPage }} / {{ totalPages }} 页 · 每页 {{ PAGE_SIZE }} 项</span>
        <div class="pager">
          <el-button :disabled="loading || !hasPrevious" @click="goPage(currentPage - 1)">
            上一页
          </el-button>
          <el-button :disabled="loading || !hasNext" @click="goPage(currentPage + 1)">
            下一页
          </el-button>
        </div>
      </footer>
    </WorkspaceSurface>
  </div>
</template>

<style scoped>
.reviewer-task-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.status-field {
  display: grid;
  gap: var(--space-2);
  min-width: 220px;
}

.status-field label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.status-field :deep(.el-select) {
  width: 220px;
}

.task-list-card {
  min-width: 0;
}

.task-list-card__header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.task-list-card__heading {
  min-width: 0;
}

.task-list-card__header h2,
.task-list-card__header p {
  margin: 0;
}

.task-list-card__header h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.task-list-card__header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.task-list-card__busy {
  display: inline-block;
  margin-top: var(--space-2);
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  white-space: nowrap;
}

.task-list-card__filters {
  flex: 0 1 360px;
  min-width: 0;
}

.task-list {
  margin: 0;
  padding: 0;
  list-style: none;
}

.task-row {
  display: grid;
  grid-template-columns: minmax(0, 1.25fr) minmax(300px, 0.9fr) auto;
  align-items: center;
  gap: var(--space-6);
  padding: var(--space-5);
}

.task-row.is-cancelled {
  grid-template-columns: minmax(0, 1.25fr) minmax(300px, 0.9fr);
}

.task-row + .task-row {
  border-top: 1px solid var(--color-border);
}

.task-row__main,
.task-row__meta,
.task-row__action {
  min-width: 0;
}

.task-row__context {
  margin: 0 0 var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-regular);
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.task-row__context span {
  margin: 0 4px;
  color: var(--color-text-muted);
}

.task-row__main h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-tight);
  overflow-wrap: anywhere;
}

.task-row__status {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-3);
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.task-row__meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
  margin: 0;
}

.task-row__meta div {
  min-width: 0;
  padding: var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-bg-subtle);
}

.task-row__meta div:first-child {
  grid-column: 1 / -1;
}

.task-row__meta dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.task-row__meta dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  font-variant-numeric: tabular-nums lining-nums;
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.task-row__action {
  display: flex;
  justify-content: flex-end;
}

.task-row__action :deep(.el-button) {
  min-width: 112px;
  min-height: 44px;
  margin: 0;
}

.task-list-card__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.pager {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.pager :deep(.el-button) {
  min-height: 44px;
  margin: 0;
}

@media (max-width: 1040px) {
  .task-row {
    grid-template-columns: minmax(0, 1fr) auto;
    align-items: start;
  }

  .task-row__meta {
    grid-column: 1 / -1;
    grid-row: 2;
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .task-row__meta div:first-child {
    grid-column: auto;
  }
}

@media (max-width: 820px) {
  .task-list-card__header {
    align-items: stretch;
    flex-direction: column;
  }

  .task-list-card__filters {
    flex: 1 1 auto;
    width: 100%;
  }
}

@media (max-width: 700px) {
  .reviewer-task-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .status-field,
  .status-field :deep(.el-select) {
    width: 100%;
  }

  .task-list-card__header,
  .task-list-card__footer {
    padding: var(--space-3) var(--space-4);
  }

  .task-row {
    grid-template-columns: 1fr;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .task-row.is-cancelled {
    grid-template-columns: 1fr;
  }

  .task-row__meta {
    grid-column: auto;
    grid-row: auto;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--space-2);
  }

  .task-row__meta div:first-child {
    grid-column: auto;
  }

  .task-row__meta div:nth-child(3):last-child {
    grid-column: 1 / -1;
  }

  .task-row__meta div {
    padding: var(--space-2) var(--space-3);
  }

  .task-row__context {
    margin-bottom: var(--space-1);
  }

  .task-row__main h3 {
    font-size: var(--font-size-base);
  }

  .task-row__status {
    margin-top: var(--space-2);
  }

  .task-row__action,
  .task-row__action :deep(.el-button) {
    width: 100%;
  }

  .task-list-card__footer {
    align-items: stretch;
    flex-direction: column;
  }

  .pager {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .pager :deep(.el-button) {
    width: 100%;
  }
}
</style>
