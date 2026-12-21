<script setup lang="ts">
/**
 * 管理员评审工作台的共享作品详情/分配/进度抽屉，一个作品从查看到分配再到取消都在这里完成。
 *
 * 【任务口径】effectiveTasks 排除 CANCELLED，cancelledTasks 单独展示历史；firstAssignment 判断是否
 * 首次分配：首次 minSelect=2、maxSelect=3，补分配 minSelect=1、maxSelect=1 且后端要求有效总数不超 3。
 * selectionReady/hasUnsavedSelection 控制确认按钮与关闭提醒；releasedResults 只按后端返回的
 * released 标志展示平均分/评分，前端不自行用取消评委补 0 计算。
 *
 * 【异步与安全】available 是服务端按冲突回避/授权筛过的候选；keyword 查询用请求序号防旧响应覆盖新结果。
 * 分配与取消各自使用独立幂等键，成功后才换新键；提交中 submitting/cancelSubmitting 防重复点击。
 * version 随取消提交给后端做乐观锁；冲突提示刷新。所有按钮可用性只是体验，服务端会再次鉴权校验。
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  cancelReviewAssignment,
  createReviewAssignments,
  createReviewIdempotencyKey,
  getReviewConfigErrorMessage,
  listAvailableReviewers,
} from '../../api/review'
import type { AvailableReviewer, ReviewAssignmentItem } from '../../types/review'
import {
  REVIEW_ASSIGNMENT_STATUS_LABELS,
  REVIEW_ASSIGNMENT_STATUS_TONES,
} from '../../types/review'
import { formatContestDateTime } from '../../types/contest'
import {
  isAssignmentCancelable,
  reviewerDisplayName,
  type AssignmentWindow,
  type CancelWindow,
  type ReviewWorkRow,
} from '../../views/admin/review/reviewHelpers'
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'
import ReviewCancelDialog from './ReviewCancelDialog.vue'

const props = defineProps<{
  modelValue: boolean
  editionId: string
  work: ReviewWorkRow | null
  initialAssign: boolean
  canCreateAssignment: boolean
  assignmentBlockReason: string
  canCancelAssignment: boolean
  canViewAssignments: boolean
  canViewProgress: boolean
  assignmentWindow: AssignmentWindow
  cancelWindow: CancelWindow
  rubricNames: Map<string, string>
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  changed: []
  closed: []
}>()

const assigning = ref(false)
const keyword = ref('')
const available = ref<AvailableReviewer[]>([])
const selected = ref<AvailableReviewer[]>([])
const loading = ref(false)
const candidatesError = ref('')
const submitting = ref(false)
const submitError = ref('')
const actionKey = ref(createReviewIdempotencyKey())
let searchTimer: ReturnType<typeof setTimeout> | null = null
let requestSequence = 0

const cancelDialogVisible = ref(false)
const cancelTarget = ref<ReviewAssignmentItem | null>(null)
const cancelSubmitting = ref(false)
const cancelError = ref('')
const cancelKey = ref(createReviewIdempotencyKey())

// 口径与后端 progressVO 对齐：有效任务不包含 CANCELLED；取消记录单独留存，不混入候选计数。
const effectiveTasks = computed(() => (
  props.work?.summary.assignments.filter((item) => item.status !== 'CANCELLED') ?? []
))
const cancelledTasks = computed(() => (
  props.work?.summary.assignments.filter((item) => item.status === 'CANCELLED') ?? []
))
const firstAssignment = computed(() => (props.work?.summary.effective ?? 0) === 0)
const increaseMode = computed(() => (
  props.work?.state === 'COMPLETED' && props.work.summary.effective === 2
))
// 首次最多 3 人、之后每次只能补 1 人；具体是否允许提交还要看窗口/冲突与后端规则。
const maxSelect = computed(() => (firstAssignment.value ? 3 : 1))
const minSelect = computed(() => (firstAssignment.value ? 2 : 1))
const selectedIds = computed(() => new Set(selected.value.map((item) => item.reviewer_id)))
const selectionReady = computed(() => (
  selected.value.length >= minSelect.value && selected.value.length <= maxSelect.value
))
const hasUnsavedSelection = computed(() => (
  assigning.value && selected.value.length > 0
))
const releasedResults = computed(() => {
  const progress = props.work?.progress
  if (!progress?.results_released || !props.canViewProgress) return []
  return progress.assignment_results ?? []
})
const workMetaText = computed(() => {
  const work = props.work
  if (!work) return ''
  const parts: string[] = []
  if (work.versionNo !== null) parts.push(`第 ${work.versionNo} 版`)
  if (work.trackName) parts.push(work.trackName)
  if (work.submitTime) parts.push(`提交于 ${formatContestDateTime(work.submitTime)}`)
  return parts.join(' · ') || '作品评审详情'
})
const actionLabel = computed(() => {
  const work = props.work
  if (!work || !props.canCreateAssignment || work.summary.effective >= 3) return ''
  if (work.summary.effective === 0) return '分配评委'
  if (increaseMode.value) return '增加评委'
  return '补分配 1 名评委'
})
const canStartAssigning = computed(() => (
  Boolean(actionLabel.value)
  && !props.assignmentBlockReason
  && props.assignmentWindow.allowed
))
const selectionHint = computed(() => {
  if (firstAssignment.value) return '请选择 2～3 名评委，首次分配后评分维度将锁定。'
  if (increaseMode.value) return '再增加 1 名评委；确认后作品会重新进入评审中。'
  return `当前已有 ${props.work?.summary.effective ?? 0} 名评委，可再补充 1 名，累计不超过 3 名。`
})
const confirmLabel = computed(() => {
  if (firstAssignment.value) return '确认分配'
  if (increaseMode.value) return '确认增加'
  return '确认补分配'
})
const progressSummary = computed(() => (
  `${props.work?.summary.effective ?? 0} 名评委，${props.work?.summary.confirmed ?? 0} 名已确认`
))
const hasEffectiveTasks = computed(() => effectiveTasks.value.length > 0)
const showNoAssignableLimit = computed(() => {
  const work = props.work
  return Boolean(work && props.canCreateAssignment && work.summary.effective >= 3)
})
const emptyTaskText = computed(() => {
  const work = props.work
  if (!work) return ''
  if (work.summary.effective > 0) return '暂无当前评审任务。'
  if (!props.canCreateAssignment) return '尚未分配评委。'
  if (props.assignmentBlockReason || !props.assignmentWindow.allowed) {
    return '尚未分配评委，需先解决上方限制后才能继续。'
  }
  return '尚未分配评委，请先选择 2～3 名评委。'
})

watch(
  () => [props.modelValue, props.work?.id, props.initialAssign] as const,
  ([visible, workId, initialAssign], previous) => {
    if (!visible || !workId) return
    const switched = !previous
      || previous[0] !== visible
      || previous[1] !== workId
      || previous[2] !== initialAssign
    if (!switched) return
    resetForWork()
    if (initialAssign && canStartAssigning.value) {
      beginAssigning()
    }
  },
)

watch(keyword, () => {
  if (!assigning.value || submitting.value) return
  if (searchTimer) clearTimeout(searchTimer)
  requestSequence += 1
  available.value = []
  candidatesError.value = ''
  loading.value = true
  searchTimer = setTimeout(() => {
    void loadCandidates()
  }, 250)
})

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
})

function resetForWork(): void {
  if (searchTimer) clearTimeout(searchTimer)
  requestSequence += 1
  assigning.value = false
  keyword.value = ''
  available.value = []
  selected.value = []
  loading.value = false
  candidatesError.value = ''
  submitting.value = false
  submitError.value = ''
  actionKey.value = createReviewIdempotencyKey()
  cancelDialogVisible.value = false
  cancelTarget.value = null
  cancelError.value = ''
}

function beginAssigning(): void {
  if (!props.work || !canStartAssigning.value) return
  assigning.value = true
  keyword.value = ''
  selected.value = []
  submitError.value = ''
  actionKey.value = createReviewIdempotencyKey()
  void loadCandidates()
}

function stopAssigning(): void {
  if (submitting.value) return
  if (searchTimer) clearTimeout(searchTimer)
  requestSequence += 1
  assigning.value = false
  keyword.value = ''
  available.value = []
  selected.value = []
  loading.value = false
  candidatesError.value = ''
  submitError.value = ''
}

/** 按关键字向服务端查询当前作品可用评委；只展示后端筛过的可授权且无冲突候选人。 */
async function loadCandidates(): Promise<void> {
  if (!props.work || !assigning.value) return
  const sequence = ++requestSequence
  available.value = []
  loading.value = true
  candidatesError.value = ''
  try {
    const data = await listAvailableReviewers(props.work.id, {
      q: keyword.value.trim() || undefined,
      size: 100,
    })
    if (sequence !== requestSequence) return
    available.value = data.items
  } catch (error) {
    if (sequence !== requestSequence) return
    candidatesError.value = getReviewConfigErrorMessage(
      error,
      '可分配评委暂时加载失败，请稍后重试。',
    )
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

function toggleReviewer(reviewer: AvailableReviewer): void {
  if (loading.value || submitting.value) return
  if (selectedIds.value.has(reviewer.reviewer_id)) {
    selected.value = selected.value.filter((item) => item.reviewer_id !== reviewer.reviewer_id)
  } else if (selected.value.length >= maxSelect.value) {
    ElMessage.warning(`最多选择 ${maxSelect.value} 名评委`)
    return
  } else {
    selected.value = [...selected.value, reviewer]
  }
  submitError.value = ''
  actionKey.value = createReviewIdempotencyKey()
}

function removeSelected(reviewerId: string): void {
  if (submitting.value) return
  selected.value = selected.value.filter((item) => item.reviewer_id !== reviewerId)
  submitError.value = ''
  actionKey.value = createReviewIdempotencyKey()
}

async function submitAssignment(): Promise<void> {
  const work = props.work
  if (!work || submitting.value || !selectionReady.value) return
  if (increaseMode.value) {
    try {
      await ElMessageBox.confirm(
        '增加评委后，作品将重新进入评审中，新增评委确认前平均分暂不展示。',
        '增加评委',
        {
          type: 'warning',
          confirmButtonText: '确认增加',
          cancelButtonText: '取消',
        },
      )
    } catch {
      return
    }
  }
  submitting.value = true
  submitError.value = ''
  try {
    await createReviewAssignments(
      {
        edition_id: props.editionId,
        items: [{
          submission_id: work.id,
          reviewer_ids: selected.value.map((item) => item.reviewer_id),
        }],
      },
      actionKey.value,
    )
    ElMessage.success(
      firstAssignment.value ? '评委已分配' : increaseMode.value ? '已增加评委' : '已补分配 1 名评委',
    )
    assigning.value = false
    keyword.value = ''
    available.value = []
    selected.value = []
    actionKey.value = createReviewIdempotencyKey()
    emit('changed')
  } catch (error) {
    submitError.value = getReviewConfigErrorMessage(error, '评委分配失败，请稍后重试。')
  } finally {
    submitting.value = false
  }
}

function rubricName(rubricId: string): string {
  return props.rubricNames.get(rubricId) || `评分项 ${rubricId}`
}

function openCancelDialog(task: ReviewAssignmentItem): void {
  if (!props.canCancelAssignment || !isAssignmentCancelable(task.status)) return
  if (!props.cancelWindow.allowed) return
  cancelTarget.value = task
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
    emit('changed')
  } catch (error) {
    cancelError.value = getReviewConfigErrorMessage(error, '取消评审任务失败，请稍后重试。')
    cancelKey.value = createReviewIdempotencyKey()
  } finally {
    cancelSubmitting.value = false
  }
}

function afterCancelClosed(): void {
  cancelTarget.value = null
  cancelError.value = ''
  cancelKey.value = createReviewIdempotencyKey()
}

async function confirmDiscardSelection(): Promise<boolean> {
  if (!hasUnsavedSelection.value) return true
  try {
    await ElMessageBox.confirm(
      '已选择的评委尚未提交，关闭后会丢失。是否继续？',
      '放弃已选评委？',
      {
        type: 'warning',
        confirmButtonText: '仍然关闭',
        cancelButtonText: '继续选择',
      },
    )
    return true
  } catch {
    return false
  }
}

async function requestClose(): Promise<void> {
  if (submitting.value || cancelSubmitting.value) return
  if (!await confirmDiscardSelection()) return
  emit('update:modelValue', false)
}

async function beforeClose(done: () => void): Promise<void> {
  if (submitting.value || cancelSubmitting.value) return
  if (await confirmDiscardSelection()) done()
}

function afterClosed(): void {
  resetForWork()
  emit('closed')
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    append-to-body
    class="review-work-detail-drawer"
    size="min(680px, 100vw)"
    :with-header="false"
    :close-on-click-modal="!submitting && !cancelSubmitting && !hasUnsavedSelection"
    :close-on-press-escape="!submitting && !cancelSubmitting && !hasUnsavedSelection"
    :before-close="beforeClose"
    @closed="afterClosed"
  >
    <div class="work-detail-shell">
      <header class="work-detail-header">
        <div>
          <h2>{{ work?.title || '作品评审详情' }}</h2>
          <p v-if="work">{{ workMetaText }}</p>
        </div>
        <el-button
          text
          :disabled="submitting || cancelSubmitting"
          aria-label="关闭作品评审详情"
          @click="requestClose"
        >
          ×
        </el-button>
      </header>

      <div v-if="work" class="work-detail-body">
        <section class="detail-section">
          <div class="detail-section__heading">
            <div>
              <h3>当前评审任务</h3>
              <p>{{ progressSummary }}</p>
            </div>
            <el-button
              v-if="actionLabel"
              type="primary"
              plain
              :disabled="!canStartAssigning || submitting || cancelSubmitting"
              @click="beginAssigning"
            >
              {{ actionLabel }}
            </el-button>
            <span v-else-if="showNoAssignableLimit" class="limit-note">
              已分配 3 名评委，已达上限
            </span>
          </div>
          <p
            v-if="props.canCreateAssignment && (props.assignmentBlockReason || !assignmentWindow.allowed)"
            class="disabled-reason"
          >
            {{ props.assignmentBlockReason || assignmentWindow.reason }}
          </p>
          <p v-if="!props.canCreateAssignment" class="readonly-note">
            当前账号只能查看评审任务，不能新增或调整评委。
          </p>

          <div v-if="assigning" class="assignment-picker">
            <div class="assignment-picker__heading">
              <div>
                <h4>选择评委</h4>
                <p>{{ selectionHint }}</p>
              </div>
              <strong>{{ selected.length }} / {{ maxSelect }} 名已选择</strong>
            </div>
            <el-input
              v-model="keyword"
              clearable
              placeholder="搜索评委姓名或用户名"
              :disabled="submitting"
              aria-label="搜索可分配评委"
            />
            <div v-if="selected.length" class="selected-reviewers" aria-label="已选评委">
              <el-tag
                v-for="reviewer in selected"
                :key="reviewer.reviewer_id"
                closable
                :disable-transitions="true"
                @close="removeSelected(reviewer.reviewer_id)"
              >
                {{ reviewer.reviewer_name }}
              </el-tag>
            </div>
            <el-alert
              v-if="submitError"
              :title="submitError"
              type="error"
              show-icon
              :closable="false"
              description="当前已选评委和搜索条件均已保留，请检查后重试。"
            />
            <div class="candidate-list" :aria-busy="loading">
              <PageState
                v-if="loading"
                state="loading"
                title="正在加载可分配评委"
              />
              <div v-else-if="candidatesError" class="candidate-error" role="alert">
                <span>{{ candidatesError }}</span>
                <el-button type="primary" plain @click="loadCandidates">重新加载</el-button>
              </div>
              <PageState
                v-else-if="available.length === 0"
                state="empty"
                :title="keyword.trim() ? '没有匹配的评委' : '暂无可分配评委'"
                :description="keyword.trim() ? '请更换关键词后重试。' : '当前没有符合条件且未分配过的评委。'"
              />
              <template v-else>
                <button
                  v-for="reviewer in available"
                  :key="reviewer.reviewer_id"
                  type="button"
                  class="candidate-option"
                  :class="{ 'is-selected': selectedIds.has(reviewer.reviewer_id) }"
                  :aria-pressed="selectedIds.has(reviewer.reviewer_id)"
                  :disabled="loading || submitting"
                  @click="toggleReviewer(reviewer)"
                >
                  <span class="candidate-option__avatar" aria-hidden="true">
                    {{ reviewer.reviewer_name.trim().slice(0, 1) || '评' }}
                  </span>
                  <span class="candidate-option__name">{{ reviewer.reviewer_name }}</span>
                  <span class="candidate-option__action">
                    {{ selectedIds.has(reviewer.reviewer_id) ? '已选择' : '选择' }}
                  </span>
                </button>
              </template>
            </div>
            <div class="assignment-picker__actions">
              <el-button :disabled="submitting" @click="stopAssigning">取消</el-button>
              <el-button
                type="primary"
                :loading="submitting"
                :disabled="submitting || loading || !selectionReady"
                @click="submitAssignment"
              >
                {{ confirmLabel }}
              </el-button>
            </div>
          </div>

          <el-alert
            v-if="!props.canViewAssignments"
            type="info"
            show-icon
            :closable="false"
            title="当前账号无法查看评委任务明细"
            description="仍可查看确认进度与已完成的评分结果。"
          />
          <p v-else-if="!hasEffectiveTasks" class="empty-note">
            {{ emptyTaskText }}
          </p>
          <ul v-else class="task-list">
            <li v-for="task in effectiveTasks" :key="task.id" class="task-row">
              <span class="task-row__avatar" aria-hidden="true">评</span>
              <div class="task-row__copy">
                <strong>{{ reviewerDisplayName(task.reviewer_id) }}</strong>
                <span v-if="task.submitted_at">确认时间：{{ formatContestDateTime(task.submitted_at) }}</span>
                <span v-else>尚未确认评分</span>
              </div>
              <StatusTag
                :label="REVIEW_ASSIGNMENT_STATUS_LABELS[task.status]"
                :tone="REVIEW_ASSIGNMENT_STATUS_TONES[task.status]"
                effect="plain"
              />
              <el-button
                v-if="canCancelAssignment && isAssignmentCancelable(task.status)"
                link
                type="danger"
                :disabled="!cancelWindow.allowed || cancelSubmitting || submitting"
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

        <section class="detail-section">
          <div class="detail-section__heading">
            <div>
              <h3>评分结果</h3>
              <p v-if="work.progress?.results_released">
                全部评委已确认，当前评分结果已完整。
              </p>
            </div>
          </div>
          <template v-if="work.progress?.results_released && props.canViewProgress">
            <div class="result-average">
              <span>当前平均分</span>
              <strong>{{ work.progress.average_score ? `${work.progress.average_score} 分` : '—' }}</strong>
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
          </template>
          <div v-else class="result-pending">
            {{ props.canViewProgress ? '评审尚未完成，全部评委确认后显示评分' : '当前账号无法查看评分结果' }}
          </div>
        </section>

        <details
          v-if="cancelledTasks.length"
          :key="`cancelled-${work.id}`"
          class="cancelled-section"
        >
          <summary>已取消任务（{{ cancelledTasks.length }}）</summary>
          <p>以下任务保留历史记录，不计入当前评审任务和平均分。</p>
          <ul class="task-list">
            <li v-for="task in cancelledTasks" :key="task.id" class="task-row">
              <span class="task-row__avatar is-cancelled" aria-hidden="true">评</span>
              <div class="task-row__copy">
                <strong>{{ reviewerDisplayName(task.reviewer_id) }}</strong>
                <span>已取消，不再计入评审完成度</span>
              </div>
              <StatusTag
                :label="REVIEW_ASSIGNMENT_STATUS_LABELS[task.status]"
                :tone="REVIEW_ASSIGNMENT_STATUS_TONES[task.status]"
                effect="plain"
              />
            </li>
          </ul>
        </details>
      </div>

      <footer class="work-detail-footer">
        <el-button :disabled="submitting || cancelSubmitting" @click="requestClose">关闭</el-button>
      </footer>
    </div>
  </el-drawer>

  <ReviewCancelDialog
    v-model="cancelDialogVisible"
    :assignment="cancelTarget"
    :work-title="work?.title || '当前作品'"
    :submitting="cancelSubmitting"
    :error="cancelError"
    @confirm="confirmCancel"
    @closed="afterCancelClosed"
  />
</template>

<style scoped>
.work-detail-shell {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
  background: var(--color-bg-page);
}

.work-detail-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.work-detail-header h2,
.work-detail-header p {
  margin: 0;
}

.work-detail-header h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  overflow-wrap: anywhere;
}

.work-detail-header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.work-detail-header :deep(.el-button) {
  width: 44px;
  height: 44px;
  flex: 0 0 auto;
  padding: 0;
  font-size: var(--font-size-xl);
}

.work-detail-body {
  display: grid;
  flex: 1 1 auto;
  min-height: 0;
  align-content: start;
  gap: var(--space-4);
  padding: var(--space-5);
  overflow-y: auto;
}

.detail-section,
.cancelled-section {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.detail-section__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.detail-section__heading h3,
.detail-section__heading p {
  margin: 0;
}

.detail-section__heading h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.detail-section__heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
}

.limit-note,
.readonly-note,
.empty-note,
.disabled-reason {
  margin: 0;
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.limit-note,
.readonly-note,
.empty-note {
  color: var(--color-text-muted);
}

.disabled-reason {
  color: var(--color-warning);
}

.assignment-picker {
  display: grid;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-primary);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.assignment-picker__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.assignment-picker__heading h4,
.assignment-picker__heading p {
  margin: 0;
}

.assignment-picker__heading h4 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.assignment-picker__heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.assignment-picker__heading > strong {
  flex: 0 0 auto;
  color: var(--color-primary);
  font-size: var(--font-size-sm);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.selected-reviewers {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.candidate-list {
  display: grid;
  max-height: 320px;
  min-height: 96px;
  gap: var(--space-2);
  overflow-y: auto;
}

.candidate-error {
  display: flex;
  min-height: 96px;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-3);
  color: var(--color-danger-text, var(--color-text-secondary));
  font-size: var(--font-size-sm);
  text-align: center;
}

.candidate-option {
  display: flex;
  min-width: 0;
  min-height: 52px;
  align-items: center;
  gap: var(--space-3);
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-primary);
  background: var(--color-bg-surface);
  font: inherit;
  text-align: left;
  cursor: pointer;
}

.candidate-option:hover {
  border-color: var(--color-primary);
  background: var(--color-bg-subtle);
}

.candidate-option.is-selected {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.candidate-option:disabled {
  cursor: not-allowed;
  opacity: 0.65;
}

.candidate-option:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.candidate-option__avatar,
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

.candidate-option__name {
  min-width: 0;
  flex: 1 1 auto;
  overflow-wrap: anywhere;
}

.candidate-option__action {
  flex: 0 0 auto;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.assignment-picker__actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
}

.assignment-picker__actions :deep(.el-button) {
  min-width: 104px;
}

.task-list {
  display: grid;
  gap: var(--space-2);
  padding: 0;
  margin: 0;
  list-style: none;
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

.result-card {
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

.result-card ul {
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

.result-pending {
  padding: var(--space-4);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.cancelled-section summary {
  min-height: 32px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  cursor: pointer;
}

.cancelled-section > p {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.work-detail-footer {
  display: flex;
  justify-content: flex-end;
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.work-detail-footer :deep(.el-button) {
  min-width: 96px;
}

@media (max-width: 640px) {
  .work-detail-header,
  .work-detail-body,
  .work-detail-footer {
    padding-inline: var(--space-4);
  }

  .work-detail-header h2 {
    font-size: var(--font-size-lg);
  }

  .detail-section__heading,
  .assignment-picker__heading {
    flex-direction: column;
  }

  .detail-section__heading :deep(.el-button) {
    width: 100%;
  }

  .candidate-list {
    max-height: none;
  }

  .assignment-picker__actions :deep(.el-button) {
    flex: 1 1 0;
    min-width: 0;
  }

  .task-row {
    flex-wrap: wrap;
  }

  .task-row :deep(.el-button.is-link) {
    margin-left: auto;
  }

  .work-detail-footer :deep(.el-button) {
    width: 100%;
  }
}
</style>
