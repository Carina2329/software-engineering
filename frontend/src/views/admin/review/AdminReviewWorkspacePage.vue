<script setup lang="ts">
/**
 * 管理员“作品与评审”统一工作台（罗同学负责的管理端主页面）。
 *
 * 【信息架构】先选一个届次进入工作区；工作区共享作品列表/分配与进度两个页签以及同一个
 * ReviewWorkDetailDrawer 详情抽屉。材料、评分维度、排名导出等入口按权限作为页签/扩展动作嵌入，
 * 不复制第二套作品详情。edition_id/tab 写 URL，刷新、深链、返回都能恢复。
 *
 * 【权限不只藏按钮】canViewAssignments/canCreateAssignment/canCancelAssignment/canViewProgress 等
 * 由菜单权限计算；allowedTabs 只保留看得见的页签。effectiveCanCreate 还要叠加当前作品/时间窗/
 * 冲突/冻结等业务条件，blockers 把“为什么现在不能分配”转成可读原因。后端仍会重新鉴权。
 *
 * 【时间与状态】assignmentWindow/cancelWindow 只负责展示和提前禁用，窗口以服务端时间为准；
 * 评委警告、有效/已提交/已取消计数、材料与维度准备状态都按统一口径显示，CANCELLED 不计有效评委。
 * 异步加载用 requestId 防旧请求晚到覆盖新选择，路由变化时先处理未保存抽屉再重新加载。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../../api/request'
import {
  getContest,
  getContestEdition,
  listContestEditions,
  listContests,
} from '../../../api/contest'
import {
  getEditionWorkPolicyConfig,
  listEditionRubrics,
} from '../../../api/review'
import AdminWorkspaceHeader from '../../../components/common/AdminWorkspaceHeader.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../../components/common/WorkspaceSurface.vue'
import ReviewWorkDetailDrawer from '../../../components/review/ReviewWorkDetailDrawer.vue'
import ReviewWorkspaceHeader from '../../../components/review/ReviewWorkspaceHeader.vue'
import ReviewWorkspaceTabs from '../../../components/review/ReviewWorkspaceTabs.vue'
import { useCurrentMenus } from '../../../layouts/useCurrentMenus'
import type {
  ContestItem,
  EditionDetail,
  EditionItem,
  EditionStatus,
} from '../../../types/contest'
import {
  EDITION_STATUS_LABELS,
  formatContestDateTime,
} from '../../../types/contest'
import type {
  EditionWorkPolicyConfig,
  ReviewRubricPage,
} from '../../../types/review'
import ReviewRankingPanel from './ReviewRankingPanel.vue'
import ReviewWorkListPanel from './ReviewWorkListPanel.vue'
import {
  REVIEW_RUNTIME_STATUSES,
  buildReviewWorkRows,
  fetchAllReviewAssignments,
  fetchAllReviewProgress,
  fetchAllSubmittedWorks,
  getAssignmentWindow,
  getCancelWindow,
  latestWorkTimestamp,
  reviewNextAction,
  summarizeReviewRows,
  type ReviewAction,
  type ReviewStateCounts,
  type ReviewWorkRow,
  type ReviewWorkspaceTab,
} from './reviewHelpers'

interface ReviewEditionSummary {
  id: string
  contestId: string
  contestName: string
  editionName: string
  year: number
  status: EditionStatus
  publishStart: string | null
  updatedAt: number
  todoCount: number
  hasTodo: boolean
  counts: ReviewStateCounts
  action: ReviewAction | null
}

interface ReviewWorkspaceData {
  edition: EditionDetail
  contestName: string
  rows: ReviewWorkRow[]
  counts: ReviewStateCounts
  policy: EditionWorkPolicyConfig | null
  rubrics: ReviewRubricPage | null
  rubricNames: Map<string, string>
  taskOnlyMode: boolean
}

interface PrepTagInfo {
  label: string
  tone: 'success' | 'warning' | 'info'
  missing: boolean
}

interface BlockerInfo {
  name: string
  to: string
}

const LOAD_ERROR_TITLE = '评审数据暂时无法加载'

const route = useRoute()
const router = useRouter()
const {
  ensureCurrentMenus,
  hasPermission,
} = useCurrentMenus()

const menusReady = ref(false)
const loading = ref(true)
const refreshing = ref(false)
const loadError = ref('')
const listItems = ref<ReviewEditionSummary[]>([])
const workspace = ref<ReviewWorkspaceData | null>(null)
let routeRequest = 0

const detailVisible = ref(false)
const detailInitialAssign = ref(false)
const selectedWorkId = ref('')
const emptyRubricNames = new Map<string, string>()

const rawEditionId = computed(() => String(route.query.edition_id ?? ''))
const rawTab = computed(() => String(route.query.tab ?? ''))
const canViewAssignments = computed(() => hasPermission('review:assignment:list'))
const canCreateAssignment = computed(() => hasPermission('review:assignment:create'))
const canCancelAssignment = computed(() => hasPermission('review:assignment:cancel'))
const canViewProgress = computed(() => (
  hasPermission('review:progress:view') && hasPermission('review:result:view')
))
const canViewRanking = computed(() => hasPermission('review:result:view'))
const canViewMaterials = computed(() => hasPermission('edition:update'))
const canEditMaterials = computed(() => hasPermission('edition:update'))
const canViewRubrics = computed(() => hasPermission('review:rubric:list'))
const canEditRubrics = computed(() => (
  hasPermission('review:rubric:create')
  || hasPermission('review:rubric:update')
  || hasPermission('review:rubric:delete')
))
const canListSubmissions = computed(() => hasPermission('submission:list'))
const canShowReviewListStats = computed(() => (
  canViewAssignments.value || canViewProgress.value
))
const canEnterWorkspace = computed(() => (
  canViewAssignments.value || canViewProgress.value || canViewRanking.value
))
// 页签白名单按权限动态生成；即使手动改 URL tab，resolveTab 也会回落到允许的首个页签。
const allowedTabs = computed<ReviewWorkspaceTab[]>(() => {
  const tabs: ReviewWorkspaceTab[] = []
  if (canViewAssignments.value) tabs.push('assignments')
  if (canViewProgress.value) tabs.push('progress')
  if (canViewRanking.value) tabs.push('ranking')
  return tabs
})
const activeTab = computed<ReviewWorkspaceTab>(() => {
  if (rawTab.value === 'assignments' && canViewAssignments.value) return 'assignments'
  if (rawTab.value === 'progress' && canViewProgress.value) return 'progress'
  if (rawTab.value === 'ranking' && canViewRanking.value) return 'ranking'
  if (workspace.value) {
    const next = reviewNextAction(
      workspace.value.counts,
      canCreateAssignment.value && canViewAssignments.value,
      canViewProgress.value,
      canViewRanking.value,
      workspace.value.edition.publish_start,
    )
    if (next) return next.tab
  }
  return allowedTabs.value[0] ?? 'ranking'
})
const selectedWork = computed(
  () => workspace.value?.rows.find((row) => row.id === selectedWorkId.value) ?? null,
)
const assignmentWindow = computed(
  () => getAssignmentWindow(workspace.value?.edition ?? null),
)
const cancelWindow = computed(
  () => getCancelWindow(workspace.value?.edition ?? null),
)
const materialInfo = computed<PrepTagInfo>(() => {
  if (!workspace.value) return { label: '作品材料：读取中', tone: 'info', missing: false }
  if (!canViewMaterials.value) {
    return { label: '作品材料：无权限查看', tone: 'info', missing: false }
  }
  const materials = workspace.value.policy?.materials ?? []
  if (materials.length === 0) {
    return { label: '作品材料：待配置', tone: 'warning', missing: true }
  }
  const frozen = Boolean(workspace.value.policy?.material_frozen_at)
  return {
    label: frozen ? '作品材料：已配置并锁定' : '作品材料：已配置',
    tone: 'success',
    missing: false,
  }
})
const rubricInfo = computed<PrepTagInfo>(() => {
  if (!workspace.value) return { label: '评分维度：读取中', tone: 'info', missing: false }
  if (!canViewRubrics.value) {
    return { label: '评分维度：无权限查看', tone: 'info', missing: false }
  }
  const items = workspace.value.rubrics?.items ?? []
  if (items.length === 0) {
    return { label: '评分维度：待配置', tone: 'warning', missing: true }
  }
  const total = items.reduce((sum, item) => sum + (Number(item.weight) || 0), 0)
  if (Math.abs(total - 100) >= 0.005) {
    return {
      label: `评分维度：权重未平衡（${Number(total.toFixed(2))}%）`,
      tone: 'warning',
      missing: true,
    }
  }
  return {
    label: workspace.value.rubrics?.rubric_frozen_at
      ? '评分维度：已锁定'
      : '评分维度：已配置',
    tone: 'success',
    missing: false,
  }
})
// 把不能开始首次分配/补分配的业务原因集中成列表，页面据此禁用主按钮并解释原因。
const blockers = computed<BlockerInfo[]>(() => {
  const items: BlockerInfo[] = []
  if (!workspace.value) return items
  const contestId = workspace.value.edition.contest_id
  const editionId = workspace.value.edition.id
  if (rubricInfo.value.missing && canEditRubrics.value) {
    items.push({
      name: '评分维度',
      to: `/admin/contests/${encodeURIComponent(contestId)}/editions?edition_id=${encodeURIComponent(editionId)}&tab=rubrics`,
    })
  }
  if (materialInfo.value.missing && canEditMaterials.value) {
    items.push({
      name: '作品材料',
      to: `/admin/contests/${encodeURIComponent(contestId)}/editions?edition_id=${encodeURIComponent(editionId)}&tab=materials`,
    })
  }
  return items
})
const blockingText = computed(() => {
  const missingNames = [
    rubricInfo.value.missing && canEditRubrics.value ? '评分维度' : '',
    materialInfo.value.missing && canEditMaterials.value ? '作品材料' : '',
  ].filter(Boolean)
  if (missingNames.length === 0) return ''
  return `${missingNames.join('、')}尚未完成，请先完善赛前准备后再继续分配评委。`
})
// 功能权限只是必要条件；还要满足页签、时间窗和 blockers 为空，才是真正的可分配状态。
const effectiveCanCreate = computed(() => (
  canCreateAssignment.value && blockers.value.length === 0
))
const assignmentWindowNotice = computed(() => {
  if (!workspace.value || !canCreateAssignment.value || assignmentWindow.value.allowed) return ''
  return assignmentWindow.value.reason
})
const statItems = computed(() => {
  const counts = workspace.value?.counts
  return [
    { label: '待安排', value: counts ? counts.unassigned + counts.incomplete : 0 },
    { label: '待评审', value: counts?.pendingReview ?? 0 },
    { label: '评审中', value: counts?.inReview ?? 0 },
    { label: '评审完成', value: counts?.completed ?? 0 },
  ]
})
function statusTone(status: EditionStatus): 'info' | 'success' | 'warning' | 'primary' {
  if (status === 'PUBLISHING') return 'warning'
  if (status === 'REVIEWING') return 'primary'
  return 'info'
}

function normalizeRequestedTab(value: string): ReviewWorkspaceTab | null {
  return value === 'assignments' || value === 'progress' || value === 'ranking'
    ? value
    : null
}

function resolveTab(
  rows: ReviewWorkRow[],
  requested: ReviewWorkspaceTab | null,
  publishStart: string | null,
): ReviewWorkspaceTab {
  if (requested === 'assignments' && canViewAssignments.value) return 'assignments'
  if (requested === 'progress' && canViewProgress.value) return 'progress'
  if (requested === 'ranking' && canViewRanking.value) return 'ranking'
  const counts = summarizeReviewRows(rows)
  const next = reviewNextAction(
    counts,
    canCreateAssignment.value && canViewAssignments.value,
    canViewProgress.value,
    canViewRanking.value,
    publishStart,
  )
  if (next) return next.tab
  return allowedTabs.value[0] ?? 'ranking'
}

async function fetchAllContests(): Promise<ContestItem[]> {
  const rows: ContestItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listContests({ page, size: 100, sort: '-created_at' })
    rows.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return rows
}

async function fetchAllEditions(contestId: string): Promise<EditionItem[]> {
  const rows: EditionItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listContestEditions(contestId, {
      page,
      size: 100,
      sort: '-year',
    })
    rows.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return rows
}

/** 并行加载作品行、分配任务、进度、维度、材料和权限相关数据，组装成当前届次工作区快照。 */
async function fetchWorkspaceData(editionId: string): Promise<ReviewWorkspaceData> {
  const edition = await getContestEdition(editionId)
  const [
    contest,
    works,
    assignments,
    progress,
    policy,
    rubrics,
  ] = await Promise.all([
    getContest(edition.contest_id),
    canListSubmissions.value
      ? fetchAllSubmittedWorks(editionId)
      : Promise.resolve([]),
    canViewAssignments.value
      ? fetchAllReviewAssignments(editionId)
      : Promise.resolve([]),
    canViewProgress.value
      ? fetchAllReviewProgress(editionId)
      : Promise.resolve([]),
    canViewMaterials.value
      ? getEditionWorkPolicyConfig(editionId)
      : Promise.resolve(null),
    canViewRubrics.value
      ? listEditionRubrics(editionId)
      : Promise.resolve(null),
  ])
  const rows = buildReviewWorkRows(works, assignments, progress, canViewAssignments.value)
  return {
    edition,
    contestName: contest.contest_name,
    rows,
    counts: summarizeReviewRows(rows),
    policy,
    rubrics,
    rubricNames: new Map(
      (rubrics?.items ?? []).map((item) => [item.id, item.dimension_name]),
    ),
    taskOnlyMode: !canListSubmissions.value,
  }
}

async function summarizeEdition(
  contest: ContestItem,
  editionItem: EditionItem,
): Promise<ReviewEditionSummary | null> {
  try {
    const edition = await getContestEdition(editionItem.id)
    if (
      edition.status === 'ARCHIVED'
      && (!canViewRanking.value || !edition.publish_start)
    ) {
      return null
    }
    const [works, assignments, progress] = await Promise.all([
      canListSubmissions.value
        ? fetchAllSubmittedWorks(edition.id)
        : Promise.resolve([]),
      canViewAssignments.value
        ? fetchAllReviewAssignments(edition.id)
        : Promise.resolve([]),
      canViewProgress.value
        ? fetchAllReviewProgress(edition.id)
        : Promise.resolve([]),
    ])
    const rows = buildReviewWorkRows(works, assignments, progress, canViewAssignments.value)
    if (rows.length === 0 && (edition.status === 'ARCHIVED' || !canViewRanking.value)) {
      return null
    }
    const counts = summarizeReviewRows(rows)
    return {
      id: edition.id,
      contestId: contest.id,
      contestName: contest.contest_name,
      editionName: edition.edition_name,
      year: edition.year,
      status: edition.status,
      publishStart: edition.publish_start,
      updatedAt: latestWorkTimestamp(rows),
      todoCount: counts.todo,
      hasTodo: counts.todo > 0,
      counts,
      action: reviewNextAction(
        counts,
        canCreateAssignment.value
          && canViewAssignments.value
          && getAssignmentWindow(edition).allowed,
        canViewProgress.value,
        canViewRanking.value,
        edition.publish_start,
      ),
    }
  } catch (error) {
    if (error instanceof ApiError && (error.status === 403 || error.status === 404)) {
      return null
    }
    throw error
  }
}

function publishDistance(value: string | null): number {
  if (!value) return Number.POSITIVE_INFINITY
  const time = new Date(value).getTime()
  return Number.isNaN(time) ? Number.POSITIVE_INFINITY : Math.abs(time - Date.now())
}

function sortEditionSummaries(items: ReviewEditionSummary[]): void {
  items.sort((left, right) => {
    if (left.hasTodo !== right.hasTodo) return left.hasTodo ? -1 : 1
    if (left.todoCount !== right.todoCount) return right.todoCount - left.todoCount
    const leftArchived = left.status === 'ARCHIVED'
    const rightArchived = right.status === 'ARCHIVED'
    if (leftArchived !== rightArchived) return leftArchived ? 1 : -1
    const publishDiff = publishDistance(left.publishStart) - publishDistance(right.publishStart)
    if (publishDiff !== 0) return publishDiff
    return right.updatedAt - left.updatedAt
  })
}

async function fetchWorkList(): Promise<ReviewEditionSummary[]> {
  if (!canEnterWorkspace.value) return []
  const contests = await fetchAllContests()
  const editionsByContest = await Promise.all(
    contests.map(async (contest) => ({
      contest,
      editions: (await fetchAllEditions(contest.id))
        .filter((edition) => (
          REVIEW_RUNTIME_STATUSES.includes(edition.status)
          || (canViewRanking.value && edition.status === 'ARCHIVED')
        )),
    })),
  )
  const candidates = editionsByContest.flatMap(({ contest, editions }) => (
    editions.map((edition) => ({ contest, edition }))
  ))
  const summarized = await Promise.all(
    candidates.map(({ contest, edition }) => summarizeEdition(contest, edition)),
  )
  const items = summarized.filter((item): item is ReviewEditionSummary => Boolean(item))
  sortEditionSummaries(items)
  return items
}

async function loadWorkList(forceList: boolean, requestId: number): Promise<void> {
  const items = await fetchWorkList()
  if (requestId !== routeRequest) return
  if (!forceList && items.length === 1) {
    const only = items[0]
    const tab = only.action?.tab ?? allowedTabs.value[0]
    if (tab) {
      loading.value = false
      await router.replace({
        name: 'admin-reviews',
        query: { edition_id: only.id, tab },
      })
      return
    }
  }
  listItems.value = items
}

/**
 * 进入/刷新一个届次工作区：记录 loading/refreshing 与错误，合并刚写入的路由参数，
 * 通过 requestId 丢弃过期响应，避免用户快速切换届次时 A 届次数据覆盖 B 届次界面。
 */
async function loadWorkspace(
  editionId: string,
  requested: ReviewWorkspaceTab | null,
  requestId: number,
): Promise<void> {
  const data = await fetchWorkspaceData(editionId)
  if (requestId !== routeRequest) return
  workspace.value = data
  const target = resolveTab(data.rows, requested, data.edition.publish_start)
  loading.value = false
  if (requested !== target) {
    await router.replace({
      name: 'admin-reviews',
      query: { edition_id: editionId, tab: target },
    })
  }
}

async function reloadWorkspace(): Promise<void> {
  const current = workspace.value
  if (!current) return
  refreshing.value = true
  loadError.value = ''
  try {
    const data = await fetchWorkspaceData(current.edition.id)
    workspace.value = data
    if (selectedWorkId.value && !data.rows.some((row) => row.id === selectedWorkId.value)) {
      detailVisible.value = false
      selectedWorkId.value = ''
    }
  } catch {
    loadError.value = LOAD_ERROR_TITLE
  } finally {
    refreshing.value = false
  }
}

/**
 * 路由查询参数的总调度：决定显示届次列表还是某届次工作区，校验 tab 是否允许；
 * 离开脏详情前先确认，然后并行加载工作区/列表，并处理无权限或加载失败。
 */
async function handleRoute(): Promise<void> {
  if (!menusReady.value) return
  const requestId = ++routeRequest
  loadError.value = ''
  if (rawTab.value === 'ranking' && !canViewRanking.value) {
    workspace.value = null
    listItems.value = []
    loading.value = false
    await router.replace({
      name: 'forbidden',
      query: { from: route.fullPath },
    })
    return
  }
  if (!canEnterWorkspace.value) {
    workspace.value = null
    listItems.value = []
    loading.value = false
    return
  }
  if (!rawEditionId.value) {
    workspace.value = null
    detailVisible.value = false
    selectedWorkId.value = ''
    loading.value = true
    try {
      await loadWorkList(String(route.query.list ?? '') === '1', requestId)
    } catch {
      if (requestId === routeRequest) listItems.value = []
      loadError.value = LOAD_ERROR_TITLE
    } finally {
      if (requestId === routeRequest) loading.value = false
    }
    return
  }
  const editionId = rawEditionId.value
  const requested = normalizeRequestedTab(rawTab.value)
  if (workspace.value?.edition.id === editionId) {
    const valid = requested === 'assignments'
      ? canViewAssignments.value
      : requested === 'progress'
        ? canViewProgress.value
        : requested === 'ranking'
          ? canViewRanking.value
          : false
    if (valid) return
    const target = resolveTab(
      workspace.value.rows,
      requested,
      workspace.value.edition.publish_start,
    )
    await router.replace({
      name: 'admin-reviews',
      query: { edition_id: editionId, tab: target },
    })
    return
  }
  loading.value = true
  workspace.value = null
  detailVisible.value = false
  selectedWorkId.value = ''
  try {
    await loadWorkspace(editionId, requested, requestId)
  } catch (error) {
    if (requestId === routeRequest) {
      workspace.value = null
      loadError.value = LOAD_ERROR_TITLE
    }
  } finally {
    if (requestId === routeRequest) loading.value = false
  }
}

function reloadPage(): void {
  void handleRoute()
}

function openWorkList(): void {
  workspace.value = null
  detailVisible.value = false
  loading.value = true
  void router.push({ name: 'admin-reviews', query: { list: '1' } })
}

function enterEdition(item: ReviewEditionSummary): void {
  const tab = item.action?.tab ?? allowedTabs.value[0]
  if (!tab) return
  void router.push({
    name: 'admin-reviews',
    query: { edition_id: item.id, tab },
  })
}

/** 打开共享详情抽屉；startAssign=true 表示从“分配评委”动作进入，否则是普通查看/进度钻取。 */
function openWork(work: ReviewWorkRow, startAssign: boolean): void {
  selectedWorkId.value = work.id
  detailInitialAssign.value = startAssign
  detailVisible.value = true
}

function onDetailClosed(): void {
  selectedWorkId.value = ''
  detailInitialAssign.value = false
}

function workListPendingCount(item: ReviewEditionSummary): number {
  return item.counts.unassigned + item.counts.incomplete
}

watch(
  () => [route.query.edition_id, route.query.tab, route.query.list],
  () => {
    if (menusReady.value) void handleRoute()
  },
)

onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  menusReady.value = true
  await handleRoute()
})
</script>

<template>
  <div class="review-page">
    <template v-if="workspace">
      <el-alert
        v-if="loadError"
        class="review-load-error"
        type="error"
        show-icon
        :closable="false"
        :title="LOAD_ERROR_TITLE"
      >
        <el-button type="primary" plain @click="reloadPage">重新加载</el-button>
      </el-alert>

      <section class="review-masthead">
        <ReviewWorkspaceHeader
          :contest-name="workspace.contestName"
          :edition-name="workspace.edition.edition_name"
          :year="workspace.edition.year"
          :status-label="EDITION_STATUS_LABELS[workspace.edition.status]"
          :status-tone="statusTone(workspace.edition.status)"
          @switch-edition="openWorkList"
        />
        <ReviewWorkspaceTabs
          :edition-id="workspace.edition.id"
          :active="activeTab"
          :show-assignments="canViewAssignments"
          :show-progress="canViewProgress"
          :show-ranking="canViewRanking"
        />
      </section>

      <WorkspaceSurface class="review-workspace-surface">
        <section
          v-if="activeTab !== 'ranking'"
          class="review-summary-band"
          aria-label="评审工作摘要"
        >
          <div class="prep-summary">
            <span class="summary-label">赛前准备</span>
            <div class="summary-tags">
              <StatusTag
                :label="materialInfo.label"
                :tone="materialInfo.tone"
                effect="plain"
              />
              <StatusTag
                :label="rubricInfo.label"
                :tone="rubricInfo.tone"
                effect="plain"
              />
            </div>
            <p v-if="blockingText" class="blocking-text">{{ blockingText }}</p>
          </div>
          <div class="stats-summary">
            <span class="summary-label">当前统计</span>
            <div class="stat-grid">
              <div v-for="stat in statItems" :key="stat.label" class="stat-item">
                <span>{{ stat.label }}</span>
                <strong>{{ stat.value }}</strong>
              </div>
            </div>
          </div>
          <p v-if="assignmentWindowNotice" class="window-notice">
            {{ assignmentWindowNotice }}
          </p>
        </section>

        <el-alert
          v-if="activeTab !== 'ranking' && workspace.taskOnlyMode"
          class="task-only-notice"
          type="info"
          show-icon
          :closable="false"
          title="当前仅展示已分配任务"
          description="当前账号暂时无法读取完整作品列表，本页根据评审任务展示已分配过的作品。"
        />

        <ReviewWorkListPanel
          v-if="activeTab === 'assignments' && canViewAssignments"
          :edition-id="workspace.edition.id"
          mode="assignments"
          :rows="workspace.rows"
          :refreshing="refreshing"
          :can-create-assignment="effectiveCanCreate"
          :can-view-progress="canViewProgress"
          :assignment-window="assignmentWindow"
          @open-work="openWork"
        />
        <ReviewWorkListPanel
          v-else-if="activeTab === 'progress' && canViewProgress"
          :edition-id="workspace.edition.id"
          mode="progress"
          :rows="workspace.rows"
          :refreshing="refreshing"
          :can-create-assignment="effectiveCanCreate"
          :can-view-progress="canViewProgress"
          :assignment-window="assignmentWindow"
          @open-work="openWork"
        />
        <ReviewRankingPanel
          v-else-if="activeTab === 'ranking' && canViewRanking"
          :key="workspace.edition.id + ':' + (workspace.edition.publish_start ?? '')"
          :edition-id="workspace.edition.id"
          :publish-start="workspace.edition.publish_start"
        />
        <PageState
          v-else
          state="empty"
          title="当前账号暂无可查看的评审页签"
          description="如有疑问，请联系赛事管理员。"
        />
      </WorkspaceSurface>
    </template>

    <template v-else>
      <AdminWorkspaceHeader
        rounded
        title="作品与评审"
        description="选择竞赛届次，安排评委并查看评审进度和成绩排名。"
      />

      <WorkspaceSurface class="review-entry-surface">
        <header class="review-entry-heading">
          <div>
            <h2>选择要处理的评审届次</h2>
            <p v-if="loading">正在整理可处理的评审届次</p>
            <p v-else-if="loadError">评审数据暂时无法加载</p>
            <p v-else>共 {{ listItems.length }} 个可进入的评审届次</p>
          </div>
        </header>

        <PageState
          v-if="loading"
          state="loading"
          title="正在加载评审数据"
        />

        <PageState
          v-else-if="loadError"
          state="error"
          :title="LOAD_ERROR_TITLE"
          description="请检查网络连接，或稍后重新加载。"
          retry-text="重新加载"
          @retry="reloadPage"
        />

        <template v-else-if="listItems.length">
          <div class="edition-work-list">
            <article
              v-for="item in listItems"
              :key="item.id"
              class="edition-work-card"
              :class="{ 'has-review-stats': canShowReviewListStats }"
            >
              <div class="edition-work-card__main">
                <p>{{ item.contestName }}</p>
                <h3>{{ item.editionName }}</h3>
                <div class="edition-work-card__meta">
                  <span>{{ item.year }} 年</span>
                  <StatusTag
                    :label="EDITION_STATUS_LABELS[item.status]"
                    :tone="statusTone(item.status)"
                    effect="plain"
                  />
                  <span v-if="item.publishStart">
                    公示开始 {{ formatContestDateTime(item.publishStart) }}
                  </span>
                </div>
              </div>
              <div v-if="canShowReviewListStats" class="edition-work-card__stats">
                <span>待安排 <b>{{ workListPendingCount(item) }}</b></span>
                <span>待评审 <b>{{ item.counts.pendingReview }}</b></span>
                <span>评审中 <b>{{ item.counts.inReview }}</b></span>
                <span>评审完成 <b>{{ item.counts.completed }}</b></span>
              </div>
              <el-button type="primary" @click="enterEdition(item)">
                {{ item.action?.label || '进入工作区' }}
              </el-button>
            </article>
          </div>
        </template>

        <PageState
          v-else
          state="empty"
          title="暂无可处理的评审届次"
          :description="canEnterWorkspace
            ? '当前没有可进入的评审运行或归档届次。'
            : '当前账号没有可用的评委分配、评审进度或成绩排名权限。'"
        />
      </WorkspaceSurface>
    </template>

    <ReviewWorkDetailDrawer
      v-model="detailVisible"
      :edition-id="workspace?.edition.id || ''"
      :work="selectedWork"
      :initial-assign="detailInitialAssign"
      :can-create-assignment="canCreateAssignment"
      :assignment-block-reason="blockingText"
      :can-cancel-assignment="canCancelAssignment"
      :can-view-assignments="canViewAssignments"
      :can-view-progress="canViewProgress"
      :assignment-window="assignmentWindow"
      :cancel-window="cancelWindow"
      :rubric-names="workspace?.rubricNames ?? emptyRubricNames"
      @changed="reloadWorkspace"
      @closed="onDetailClosed"
    />
  </div>
</template>

<style scoped>
.review-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.review-load-error {
  width: 100%;
}

.review-load-error :deep(.el-alert__content) {
  display: flex;
  width: 100%;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.review-masthead {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 10px 28px rgb(23 53 46 / 0.06);
}

.review-workspace-surface {
  display: grid;
}

.review-summary-band {
  display: grid;
  grid-template-columns: minmax(280px, 0.8fr) minmax(0, 1.5fr);
  gap: var(--space-5);
  align-items: center;
  min-width: 0;
  padding: var(--space-3) var(--space-5);
}

.prep-summary,
.stats-summary {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
}

.prep-summary {
  gap: 6px;
  align-content: center;
}

.summary-label {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: 0.04em;
}

.prep-summary .summary-label {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  letter-spacing: 0;
  line-height: var(--line-height-normal);
}

.summary-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.summary-tags :deep(.status-tag) {
  min-height: 30px;
  padding-inline: var(--space-3);
  font-size: var(--font-size-sm);
  line-height: 30px;
}

.blocking-text {
  margin: 0;
  color: var(--color-warning);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.window-notice {
  grid-column: 1 / -1;
  margin: 0;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  color: var(--color-warning-text);
  background: rgb(216 186 112 / 0.16);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.task-only-notice {
  width: 100%;
  border-radius: 0;
}

.stats-summary {
  grid-template-columns: auto minmax(0, 1fr);
  align-items: center;
  gap: var(--space-4);
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-2);
}

.stat-item {
  display: grid;
  min-width: 0;
  gap: 2px;
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-sm);
  background: var(--color-bg-subtle);
}

.stat-item span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  white-space: nowrap;
}

.stat-item strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-variant-numeric: tabular-nums;
}

.review-workspace-surface :deep(.review-content-card) {
  padding-top: var(--space-4);
  border: 0;
  border-radius: 0;
  box-shadow: none;
}

.review-entry-heading {
  padding: var(--space-5) var(--space-5) var(--space-4);
}

.review-entry-heading h2,
.review-entry-heading p {
  margin: 0;
}

.review-entry-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.review-entry-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.edition-work-list {
  display: grid;
  gap: 0;
  border-top: 1px solid var(--color-border-light);
}

.edition-work-card {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-5);
  min-width: 0;
  min-height: 96px;
  padding: var(--space-4) var(--space-5);
  box-sizing: border-box;
}

.edition-work-card + .edition-work-card {
  border-top: 1px solid var(--color-border-light);
}

.edition-work-card.has-review-stats {
  grid-template-columns: minmax(0, 1fr) auto auto;
}

.edition-work-card__main {
  min-width: 0;
}

.edition-work-card__main p,
.edition-work-card__main h3 {
  margin: 0;
}

.edition-work-card__main p {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-regular);
}

.edition-work-card__main h3 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-tight);
  overflow-wrap: anywhere;
}

.edition-work-card__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: 6px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-regular);
}

.edition-work-card__stats {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.edition-work-card__stats span {
  display: inline-flex;
  gap: var(--space-1);
  align-items: baseline;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.edition-work-card__stats b {
  color: var(--color-text-primary);
}

.edition-work-card > .el-button {
  min-width: 132px;
}

@media (max-width: 1060px) {
  .review-summary-band {
    grid-template-columns: 1fr;
    gap: var(--space-3);
  }

  .edition-work-card,
  .edition-work-card.has-review-stats {
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .edition-work-card__stats {
    grid-column: 1 / -1;
    grid-row: 2;
    justify-content: flex-start;
  }
}

@media (max-width: 760px) {
  .review-page {
    gap: var(--space-3);
    padding: var(--space-3);
  }

  .review-entry-heading {
    padding: var(--space-4) var(--space-4) var(--space-3);
  }

  .review-summary-band {
    gap: var(--space-2);
    padding: var(--space-3) var(--space-4);
  }

  .prep-summary {
    gap: var(--space-1);
  }

  .summary-tags :deep(.status-tag) {
    min-height: 22px;
    line-height: 22px;
  }

  .stats-summary {
    grid-template-columns: 1fr;
    gap: var(--space-2);
  }

  .stats-summary .summary-label {
    display: none;
  }

  .stat-grid {
    gap: var(--space-1);
  }

  .stat-item {
    padding: var(--space-1) var(--space-2);
    text-align: center;
  }

  .stat-item span {
    font-size: 11px;
  }

  .stat-item strong {
    font-size: var(--font-size-base);
  }

  .edition-work-card,
  .edition-work-card.has-review-stats {
    grid-template-columns: 1fr;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .edition-work-card__stats {
    grid-column: auto;
    grid-row: auto;
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .edition-work-card > .el-button {
    width: 100%;
  }
}
</style>
