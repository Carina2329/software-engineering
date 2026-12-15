<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../../api/request'
import {
  getContest,
  getContestEdition,
  getContestErrorMessage,
  listContestEditions,
  listContests,
} from '../../../api/contest'
import { getEditionWorkPolicyConfig, listEditionRubrics } from '../../../api/review'
import { listWorkSubmissions } from '../../../api/work'
import PageHeader from '../../../components/common/PageHeader.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import ReviewWorkspaceTabs from '../../../components/review/ReviewWorkspaceTabs.vue'
import { useCurrentMenus } from '../../../layouts/useCurrentMenus'
import type { ContestItem, EditionDetail, EditionItem } from '../../../types/contest'
import { EDITION_STATUS_LABELS } from '../../../types/contest'
import {
  fetchAllReviewAssignments,
  fetchAllReviewProgress,
  groupAssignmentsBySubmission,
  summarizeAssignments,
} from './reviewHelpers'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'
type StepPhase = 'idle' | 'loading' | 'ready' | 'forbidden' | 'error'

interface ReadinessStep {
  key: 'materials' | 'rubrics' | 'assignments' | 'progress'
  title: string
  phase: StepPhase
  summary: string
  detail: string
  tone: Tone
  actionLabel: string
  actionTo: string
}

const route = useRoute()
const router = useRouter()
const {
  ensureCurrentMenus,
  hasPermission,
} = useCurrentMenus()

const contests = ref<ContestItem[]>([])
const editions = ref<EditionItem[]>([])
const contestId = ref('')
const editionId = ref('')
const selectedContest = ref<ContestItem | null>(null)
const selectedEdition = ref<EditionDetail | null>(null)
const loadingSelectors = ref(true)
const loadingEditions = ref(false)
const contextError = ref('')
const readinessError = ref('')
let contextRequest = 0
let readinessRequest = 0

function emptyStep(
  key: ReadinessStep['key'],
  title: string,
): ReadinessStep {
  return {
    key,
    title,
    phase: 'idle',
    summary: '等待选择届次',
    detail: '请选择竞赛与届次后查看准备状态。',
    tone: 'info',
    actionLabel: '',
    actionTo: '',
  }
}

const materialStep = ref<ReadinessStep>(emptyStep('materials', '材料配置'))
const rubricStep = ref<ReadinessStep>(emptyStep('rubrics', '评分维度'))
const assignmentStep = ref<ReadinessStep>(emptyStep('assignments', '评委分配'))
const progressStep = ref<ReadinessStep>(emptyStep('progress', '评审进度'))

const steps = computed<ReadinessStep[]>(() => [
  materialStep.value,
  rubricStep.value,
  assignmentStep.value,
  progressStep.value,
])

const canViewMaterials = computed(() => hasPermission('edition:update'))
const canViewRubrics = computed(() => hasPermission('review:rubric:list'))
const canViewAssignments = computed(() => hasPermission('review:assignment:list'))
const canListSubmissions = computed(() => hasPermission('submission:list'))
const canViewProgress = computed(() => (
  hasPermission('review:progress:view') && hasPermission('review:result:view')
))
const hasSelectedEdition = computed(() => Boolean(editionId.value && selectedEdition.value))

function queryValue(value: unknown): string {
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
}

function statusTone(status: EditionDetail['status']): Tone {
  if (status === 'REGISTERING' || status === 'SUBMITTING') return 'success'
  if (status === 'REVIEWING' || status === 'PUBLISHING') return 'warning'
  if (status === 'ARCHIVED') return 'info'
  return 'info'
}

function formatWeight(value: number): string {
  return `${Number(value.toFixed(2))}%`
}

function errorIsForbidden(error: unknown): boolean {
  return error instanceof ApiError && error.status === 403
}

function loadingStep(step: ReadinessStep): void {
  step.phase = 'loading'
  step.summary = '正在读取'
  step.detail = '请稍候，正在检查当前届次的准备情况。'
  step.tone = 'info'
  step.actionLabel = ''
  step.actionTo = ''
}

function forbiddenStep(step: ReadinessStep, detail: string): void {
  step.phase = 'forbidden'
  step.summary = '无权限查看'
  step.detail = detail
  step.tone = 'info'
  step.actionLabel = ''
  step.actionTo = ''
}

function failedStep(step: ReadinessStep, detail: string): void {
  step.phase = 'error'
  step.summary = '暂时无法读取'
  step.detail = detail
  step.tone = 'danger'
  step.actionLabel = ''
  step.actionTo = ''
}

async function syncQuery(): Promise<void> {
  await router.replace({
    name: 'admin-reviews',
    query: {
      ...(contestId.value ? { contest_id: contestId.value } : {}),
      ...(editionId.value ? { edition_id: editionId.value } : {}),
    },
  })
}

async function initialize(): Promise<void> {
  loadingSelectors.value = true
  contextError.value = ''
  try {
    const requestedEditionId = queryValue(route.query.edition_id)
    const requestedContestId = queryValue(route.query.contest_id)
    const contestPage = await listContests({ page: 1, size: 100, sort: '-created_at' })
    contests.value = contestPage.items

    let requestedEdition: EditionDetail | null = null
    if (requestedEditionId) {
      requestedEdition = await getContestEdition(requestedEditionId).catch(() => null)
    }

    const preferredContestId = requestedContestId || requestedEdition?.contest_id || ''
    const selected = contests.value.find((item) => item.id === preferredContestId)
      ?? contests.value[0]
      ?? null
    if (selected) {
      contestId.value = selected.id
      selectedContest.value = selected
      await loadEditions(selected.id, requestedEdition?.id ?? '')
    } else {
      contestId.value = ''
      editionId.value = ''
      editions.value = []
      selectedContest.value = null
      selectedEdition.value = null
      contextError.value = '当前没有可查看的竞赛与届次。'
    }
    await syncQuery()
    if (editionId.value) await loadSelectedEdition()
  } catch (error) {
    contextError.value = getContestErrorMessage(error, '评审工作台暂时加载失败，请稍后重试。')
  } finally {
    loadingSelectors.value = false
  }
}

async function loadEditions(selectedContestId: string, preferredEditionId = ''): Promise<void> {
  loadingEditions.value = true
  try {
    const data = await listContestEditions(selectedContestId, {
      page: 1,
      size: 100,
      sort: '-year',
    })
    editions.value = data.items
    const preferred = data.items.find((item) => item.id === preferredEditionId)
    editionId.value = preferred?.id ?? data.items[0]?.id ?? ''
  } catch (error) {
    editions.value = []
    editionId.value = ''
    contextError.value = getContestErrorMessage(error, '届次列表暂时加载失败，请稍后重试。')
  } finally {
    loadingEditions.value = false
  }
}

async function handleContestChange(): Promise<void> {
  const selected = contests.value.find((item) => item.id === contestId.value) ?? null
  selectedContest.value = selected
  contextError.value = ''
  await loadEditions(contestId.value)
  await syncQuery()
  await loadSelectedEdition()
}

async function handleEditionChange(): Promise<void> {
  await syncQuery()
  await loadSelectedEdition()
}

async function loadSelectedEdition(): Promise<void> {
  const requestId = ++contextRequest
  selectedEdition.value = null
  if (!editionId.value) {
    readinessError.value = ''
    return
  }
  readinessError.value = ''
  try {
    const detail = await getContestEdition(editionId.value)
    if (requestId !== contextRequest) return
    selectedEdition.value = detail
    if (!selectedContest.value || selectedContest.value.id !== detail.contest_id) {
      selectedContest.value = contests.value.find((item) => item.id === detail.contest_id)
        ?? await getContest(detail.contest_id)
    }
    await loadReadiness()
  } catch (error) {
    if (requestId !== contextRequest) return
    readinessError.value = getContestErrorMessage(
      error,
      '当前届次信息暂时加载失败，请稍后重试。',
    )
  }
}

async function loadReadiness(): Promise<void> {
  const requestId = ++readinessRequest
  const currentEditionId = editionId.value
  const currentContestId = selectedEdition.value?.contest_id || contestId.value
  if (!currentEditionId) return
  materialStep.value = { ...materialStep.value }
  loadingStep(materialStep.value)
  loadingStep(rubricStep.value)
  loadingStep(assignmentStep.value)
  loadingStep(progressStep.value)

  const workTotalPromise = canListSubmissions.value
    ? listWorkSubmissions(currentEditionId, { page: 1, size: 1, status: 'SUBMITTED' })
      .then((data) => data.total)
      .catch(() => null)
    : Promise.resolve(null)

  await Promise.all([
    loadMaterialReadiness(currentEditionId, currentContestId, requestId),
    loadRubricReadiness(currentEditionId, currentContestId, requestId),
    loadAssignmentReadiness(currentEditionId, currentContestId, workTotalPromise, requestId),
    loadProgressReadiness(currentEditionId, currentContestId, workTotalPromise, requestId),
  ])
}

async function loadMaterialReadiness(
  currentEditionId: string,
  currentContestId: string,
  requestId: number,
): Promise<void> {
  if (!canViewMaterials.value) {
    forbiddenStep(materialStep.value, '当前账号无法查看材料配置。')
    return
  }
  try {
    const policy = await getEditionWorkPolicyConfig(currentEditionId)
    if (requestId !== readinessRequest) return
    const count = policy.materials.length
    const frozen = Boolean(policy.material_frozen_at)
    materialStep.value = {
      key: 'materials',
      title: '材料配置',
      phase: 'ready',
      summary: count > 0 ? '已完成' : '待配置',
      detail: count > 0
        ? `已配置 ${count} 项材料${frozen ? ' · 已锁定' : ''}`
        : '当前届次尚未配置作品材料。',
      tone: count > 0 ? 'success' : 'warning',
      actionLabel: count > 0 ? '查看配置' : '去配置',
      actionTo: `/admin/contests/${encodeURIComponent(currentContestId)}/editions?edition_id=${encodeURIComponent(currentEditionId)}&tab=materials`,
    }
  } catch (error) {
    if (requestId !== readinessRequest) return
    if (errorIsForbidden(error)) {
      forbiddenStep(materialStep.value, '当前账号无法查看材料配置。')
    } else {
      failedStep(materialStep.value, '材料配置暂时无法读取，请稍后重试。')
    }
  }
}

async function loadRubricReadiness(
  currentEditionId: string,
  currentContestId: string,
  requestId: number,
): Promise<void> {
  if (!canViewRubrics.value) {
    forbiddenStep(rubricStep.value, '当前账号无法查看评分维度。')
    return
  }
  try {
    const data = await listEditionRubrics(currentEditionId)
    if (requestId !== readinessRequest) return
    const total = data.items.reduce((sum, item) => sum + (Number(item.weight) || 0), 0)
    const balanced = Math.abs(total - 100) < 0.005
    const frozen = Boolean(data.rubric_frozen_at)
    rubricStep.value = {
      key: 'rubrics',
      title: '评分维度',
      phase: 'ready',
      summary: data.items.length === 0 ? '待配置' : balanced ? '已完成' : '待调整',
      detail: data.items.length === 0
        ? '尚未添加评分维度。'
        : `共 ${data.items.length} 个维度 · 权重合计 ${formatWeight(total)}${frozen ? ' · 已锁定' : ''}`,
      tone: data.items.length === 0 ? 'warning' : balanced ? 'success' : 'warning',
      actionLabel: data.items.length > 0 && balanced ? '查看维度' : '去配置',
      actionTo: `/admin/contests/${encodeURIComponent(currentContestId)}/editions?edition_id=${encodeURIComponent(currentEditionId)}&tab=rubrics`,
    }
  } catch (error) {
    if (requestId !== readinessRequest) return
    if (errorIsForbidden(error)) {
      forbiddenStep(rubricStep.value, '当前账号无法查看评分维度。')
    } else {
      failedStep(rubricStep.value, '评分维度暂时无法读取，请稍后重试。')
    }
  }
}

async function loadAssignmentReadiness(
  currentEditionId: string,
  _currentContestId: string,
  workTotalPromise: Promise<number | null>,
  requestId: number,
): Promise<void> {
  if (!canViewAssignments.value) {
    forbiddenStep(assignmentStep.value, '当前账号无法查看评委分配。')
    return
  }
  try {
    const [assignments, workTotal] = await Promise.all([
      fetchAllReviewAssignments(currentEditionId),
      workTotalPromise,
    ])
    if (requestId !== readinessRequest) return
    const grouped = groupAssignmentsBySubmission(assignments)
    let assignedWorks = 0
    let completedWorks = 0
    let confirmedTasks = 0
    let effectiveTasks = 0
    for (const items of grouped.values()) {
      const summary = summarizeAssignments(items)
      confirmedTasks += summary.confirmed
      effectiveTasks += summary.effective
      if (summary.effective > 0) assignedWorks += 1
      if (
        summary.effective >= 2
        && summary.effective <= 3
        && summary.confirmed === summary.effective
      ) {
        completedWorks += 1
      }
    }
    const totalWorks = workTotal ?? assignedWorks
    let summary = '未开始'
    let tone: Tone = 'info'
    if (totalWorks === 0) {
      summary = '暂无作品'
    } else if (assignedWorks === 0) {
      summary = '未开始'
    } else if (completedWorks === totalWorks && assignedWorks === totalWorks) {
      summary = '已完成'
      tone = 'success'
    } else {
      summary = '进行中'
      tone = 'primary'
    }
    assignmentStep.value = {
      key: 'assignments',
      title: '评委分配',
      phase: 'ready',
      summary,
      detail: `已分配 ${assignedWorks}/${totalWorks} 件作品 · 已确认 ${confirmedTasks}/${effectiveTasks} 个任务`,
      tone,
      actionLabel: '进入',
      actionTo: `/admin/reviews/${encodeURIComponent(currentEditionId)}/assignments`,
    }
  } catch (error) {
    if (requestId !== readinessRequest) return
    if (errorIsForbidden(error)) {
      forbiddenStep(assignmentStep.value, '当前账号无法查看评委分配。')
    } else {
      failedStep(assignmentStep.value, '评委分配信息暂时无法读取，请稍后重试。')
    }
  }
}

async function loadProgressReadiness(
  currentEditionId: string,
  _currentContestId: string,
  workTotalPromise: Promise<number | null>,
  requestId: number,
): Promise<void> {
  if (!canViewProgress.value) {
    forbiddenStep(progressStep.value, '当前账号无法查看评审进度与结果。')
    return
  }
  try {
    const [progress, workTotal] = await Promise.all([
      fetchAllReviewProgress(currentEditionId),
      workTotalPromise,
    ])
    if (requestId !== readinessRequest) return
    const released = progress.filter((item) => item.results_released).length
    const totalWorks = workTotal ?? progress.length
    const submittedTasks = progress.reduce((sum, item) => sum + item.submitted_count, 0)
    const effectiveTasks = progress.reduce(
      (sum, item) => sum + item.effective_assignment_count,
      0,
    )
    progressStep.value = {
      key: 'progress',
      title: '评审进度',
      phase: 'ready',
      summary: `${released} / ${totalWorks}`,
      detail: totalWorks === 0
        ? '当前届次暂无可统计的已提交作品。'
        : `已完成 ${released} 件作品 · 已确认 ${submittedTasks}/${effectiveTasks} 个任务`,
      tone: totalWorks > 0 && released === totalWorks ? 'success' : 'primary',
      actionLabel: '查看',
      actionTo: `/admin/reviews/${encodeURIComponent(currentEditionId)}/progress`,
    }
  } catch (error) {
    if (requestId !== readinessRequest) return
    if (errorIsForbidden(error)) {
      forbiddenStep(progressStep.value, '当前账号无法查看评审进度与结果。')
    } else {
      failedStep(progressStep.value, '评审进度暂时无法读取，请稍后重试。')
    }
  }
}

function openStepAction(step: ReadinessStep): void {
  if (!step.actionTo) return
  void router.push(step.actionTo)
}

function stepNumber(key: ReadinessStep['key']): string {
  return {
    materials: '01',
    rubrics: '02',
    assignments: '03',
    progress: '04',
  }[key]
}

onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  await initialize()
})
</script>

<template>
  <div class="review-workspace-page">
    <PageHeader
      title="作品与评审"
      eyebrow="评审运行"
      subtitle="选择竞赛与届次，检查材料、评分维度、评委分配和评审进度，再进入对应步骤。"
    >
      <template #actions>
        <StatusTag label="评审运行工作台" tone="primary" effect="plain" />
      </template>
    </PageHeader>

    <section class="selection-card">
      <div class="selection-card__heading">
        <div>
          <h2>选择竞赛与届次</h2>
          <p>材料和维度用于赛前准备；评委分配、评审进度和结果归作品与评审。</p>
        </div>
      </div>
      <div class="selection-grid">
        <label>
          <span>竞赛</span>
          <el-select
            v-model="contestId"
            filterable
            :loading="loadingSelectors"
            :disabled="loadingSelectors || loadingEditions || !contests.length"
            placeholder="选择竞赛"
            @change="handleContestChange"
          >
            <el-option
              v-for="contest in contests"
              :key="contest.id"
              :value="contest.id"
              :label="contest.contest_name"
            />
          </el-select>
        </label>
        <label>
          <span>届次</span>
          <el-select
            v-model="editionId"
            filterable
            :loading="loadingEditions"
            :disabled="loadingEditions || !editions.length"
            placeholder="选择届次"
            @change="handleEditionChange"
          >
            <el-option
              v-for="edition in editions"
              :key="edition.id"
              :value="edition.id"
              :label="`${edition.edition_name}（${edition.year}）`"
            />
          </el-select>
        </label>
      </div>
      <el-alert
        v-if="contextError"
        :title="contextError"
        type="error"
        show-icon
        :closable="false"
      />
    </section>

    <PageState
      v-if="loadingSelectors"
      state="loading"
      title="正在加载竞赛与届次"
    />
    <PageState
      v-else-if="!loadingEditions && contests.length && !editions.length"
      state="empty"
      title="当前竞赛暂无可查看的届次"
      description="请切换其他竞赛，或确认当前账号是否拥有对应赛事范围。"
    />

    <template v-else-if="hasSelectedEdition && selectedEdition && selectedContest">
      <section class="edition-context">
        <div class="edition-context__masthead">
          <div class="edition-context__copy">
            <p>{{ selectedContest.contest_name }}</p>
            <h2>{{ selectedEdition.edition_name }}</h2>
            <div class="edition-context__meta">
              <span>{{ selectedEdition.year }} 年</span>
              <StatusTag
                :label="EDITION_STATUS_LABELS[selectedEdition.status]"
                :tone="statusTone(selectedEdition.status)"
              />
              <span v-if="selectedEdition.owner_org_name">
                {{ selectedEdition.owner_org_name }}
              </span>
            </div>
          </div>
        </div>
        <ReviewWorkspaceTabs
          :edition-id="selectedEdition.id"
          :contest-id="selectedEdition.contest_id"
          active="overview"
          :show-assignments="canViewAssignments"
          :show-progress="canViewProgress"
        />
      </section>

      <el-alert
        v-if="readinessError"
        :title="readinessError"
        type="error"
        show-icon
        :closable="false"
      >
        <el-button link type="primary" @click="loadSelectedEdition">重新加载</el-button>
      </el-alert>

      <section class="readiness-grid" aria-label="评审准备状态">
        <article
          v-for="step in steps"
          :key="step.key"
          class="readiness-card"
          :class="`is-${step.phase}`"
        >
          <div class="readiness-card__top">
            <span class="readiness-card__number">{{ stepNumber(step.key) }}</span>
            <StatusTag
              v-if="step.phase !== 'ready' && step.phase !== 'idle'"
              :label="step.phase === 'loading' ? '读取中' : step.summary"
              :tone="step.tone"
              effect="plain"
            />
          </div>
          <h3>{{ step.title }}</h3>
          <strong v-if="step.phase !== 'loading' && step.phase !== 'idle'">
            {{ step.summary }}
          </strong>
          <div v-else class="readiness-card__skeleton" aria-hidden="true" />
          <p>{{ step.detail }}</p>
          <div class="readiness-card__footer">
            <el-button
              v-if="step.phase === 'ready' && step.actionLabel"
              plain
              type="primary"
              @click="openStepAction(step)"
            >
              {{ step.actionLabel }}
            </el-button>
            <span v-else-if="step.phase === 'forbidden'">当前步骤不可用</span>
            <span v-else-if="step.phase === 'error'">请稍后刷新页面重试</span>
            <span v-else-if="step.phase === 'loading'">检查中…</span>
          </div>
        </article>
      </section>
    </template>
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

.selection-card,
.edition-context,
.readiness-card {
  min-width: 0;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.selection-card {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-5);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.selection-card__heading h2,
.selection-card__heading p {
  margin: 0;
}

.selection-card__heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.selection-card__heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.selection-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
}

.selection-grid label {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.selection-grid :deep(.el-select) {
  width: 100%;
}

.edition-context {
  overflow: hidden;
  box-shadow: 0 10px 28px rgb(23 53 46 / 0.06);
}

.edition-context__masthead {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-6);
  color: var(--color-text-inverse);
  background:
    radial-gradient(circle at 92% 8%, rgb(216 186 112 / 0.3), transparent 17rem),
    linear-gradient(135deg, #173f35, #2e6352);
}

.edition-context__copy {
  min-width: 0;
}

.edition-context__copy p,
.edition-context__copy h2 {
  margin: 0;
}

.edition-context__copy p {
  color: #d8ba70;
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.edition-context__copy h2 {
  margin-top: var(--space-2);
  font-size: clamp(24px, 2.3vw, 30px);
  line-height: var(--line-height-tight);
}

.edition-context__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-3);
  color: rgb(255 255 255 / 0.7);
  font-size: var(--font-size-sm);
}

.edition-context__meta :deep(.status-tag) {
  --el-tag-bg-color: rgb(255 255 255 / 0.12);
  --el-tag-border-color: rgb(255 255 255 / 0.2);
  --el-tag-text-color: #f7fbf9;
}

.readiness-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-4);
}

.readiness-card {
  display: grid;
  min-height: 232px;
  align-content: start;
  gap: var(--space-2);
  padding: var(--space-5);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.readiness-card__top {
  display: flex;
  min-height: 26px;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}

.readiness-card__number {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
  letter-spacing: 0.08em;
}

.readiness-card h3 {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.readiness-card strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-tight);
}

.readiness-card p {
  min-height: 38px;
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.readiness-card__skeleton {
  width: 58%;
  height: 28px;
  border-radius: var(--radius-sm);
  background: var(--color-bg-subtle);
}

.readiness-card__footer {
  display: flex;
  min-height: 44px;
  align-items: flex-end;
  margin-top: auto;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.readiness-card__footer :deep(.el-button) {
  min-width: 104px;
}

@media (max-width: 1100px) {
  .readiness-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 760px) {
  .review-workspace-page {
    padding: var(--space-3);
  }

  .selection-grid {
    grid-template-columns: 1fr;
  }

  .edition-context__masthead {
    align-items: stretch;
    flex-direction: column;
    padding: var(--space-4);
  }

  .readiness-grid {
    grid-template-columns: 1fr;
  }

  .readiness-card {
    min-height: 0;
  }
}
</style>
