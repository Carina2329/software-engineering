<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createReviewAssignments,
  createReviewIdempotencyKey,
  getReviewConfigErrorMessage,
  listAvailableReviewers,
} from '../../api/review'
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'
import type {
  AvailableReviewer,
  ReviewAssignmentCreateResult,
} from '../../types/review'

export interface ReviewAssignmentTarget {
  id: string
  title: string
  versionNo: number | null
  trackName: string | null
  existingEffective: number
}

const props = defineProps<{
  modelValue: boolean
  editionId: string
  target: ReviewAssignmentTarget | null
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  assigned: [result: ReviewAssignmentCreateResult]
  closed: []
}>()

const keyword = ref('')
const available = ref<AvailableReviewer[]>([])
const selected = ref<AvailableReviewer[]>([])
const loading = ref(false)
const loadError = ref('')
const submitting = ref(false)
const submitError = ref('')
const idempotencyKey = ref(createReviewIdempotencyKey())
let searchTimer: ReturnType<typeof setTimeout> | null = null
let requestSequence = 0

const firstAssignment = computed(() => (props.target?.existingEffective ?? 0) === 0)
const maxSelect = computed(() => (firstAssignment.value ? 3 : 1))
const minSelect = computed(() => (firstAssignment.value ? 2 : 1))
const selectedIds = computed(() => new Set(selected.value.map((item) => item.reviewer_id)))
const selectionReady = computed(() => (
  selected.value.length >= minSelect.value && selected.value.length <= maxSelect.value
))
const drawerTitle = computed(() => (firstAssignment.value ? '分配评委' : '补分配评委'))
const selectionHint = computed(() => {
  if (firstAssignment.value) return '请选择 2～3 名评委；首次分配成功后评分维度将锁定。'
  return `当前已有 ${props.target?.existingEffective ?? 0} 名有效评委，只能再补充 1 名，累计不超过 3 名。`
})
const selectionProgress = computed(() => {
  if (firstAssignment.value) return `已选择 ${selected.value.length} / 3 名`
  return `已选择 ${selected.value.length} / 1 名`
})
const submitLabel = computed(() => (firstAssignment.value ? '确认分配' : '确认补分配'))
const showEmpty = computed(() => (
  !loading.value && !loadError.value && available.value.length === 0
))

watch(
  () => [props.modelValue, props.target?.id] as const,
  ([visible]) => {
    if (!visible || !props.target) return
    keyword.value = ''
    selected.value = []
    submitError.value = ''
    idempotencyKey.value = createReviewIdempotencyKey()
    void loadAvailableReviewers()
  },
)

watch(keyword, () => {
  if (!props.modelValue) return
  if (searchTimer) clearTimeout(searchTimer)
  searchTimer = setTimeout(() => {
    void loadAvailableReviewers()
  }, 250)
})

onBeforeUnmount(() => {
  if (searchTimer) clearTimeout(searchTimer)
})

async function loadAvailableReviewers(): Promise<void> {
  if (!props.target) return
  const sequence = ++requestSequence
  loading.value = true
  loadError.value = ''
  try {
    const data = await listAvailableReviewers(props.target.id, {
      q: keyword.value.trim() || undefined,
      size: 100,
    })
    if (sequence !== requestSequence) return
    available.value = data.items
  } catch (error) {
    if (sequence !== requestSequence) return
    available.value = []
    loadError.value = getReviewConfigErrorMessage(error, '可分配评委暂时加载失败，请稍后重试。')
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

function toggleReviewer(reviewer: AvailableReviewer): void {
  if (submitting.value) return
  const exists = selectedIds.value.has(reviewer.reviewer_id)
  if (exists) {
    selected.value = selected.value.filter((item) => item.reviewer_id !== reviewer.reviewer_id)
  } else if (selected.value.length >= maxSelect.value) {
    ElMessage.warning(`最多选择 ${maxSelect.value} 名评委`)
    return
  } else {
    selected.value = [...selected.value, reviewer]
  }
  submitError.value = ''
  idempotencyKey.value = createReviewIdempotencyKey()
}

function removeSelected(reviewerId: string): void {
  if (submitting.value) return
  selected.value = selected.value.filter((item) => item.reviewer_id !== reviewerId)
  submitError.value = ''
  idempotencyKey.value = createReviewIdempotencyKey()
}

function requestClose(): void {
  if (submitting.value) return
  emit('update:modelValue', false)
}

function beforeClose(done: () => void): void {
  if (!submitting.value) done()
}

function afterClosed(): void {
  if (searchTimer) clearTimeout(searchTimer)
  requestSequence += 1
  loading.value = false
  emit('closed')
}

async function submit(): Promise<void> {
  if (!props.target || submitting.value || !selectionReady.value) return
  submitting.value = true
  submitError.value = ''
  try {
    const result = await createReviewAssignments(
      {
        edition_id: props.editionId,
        items: [{
          submission_id: props.target.id,
          reviewer_ids: selected.value.map((item) => item.reviewer_id),
        }],
      },
      idempotencyKey.value,
    )
    ElMessage.success(firstAssignment.value ? '评委已分配' : '评委已补充')
    emit('assigned', result)
    emit('update:modelValue', false)
  } catch (error) {
    submitError.value = getReviewConfigErrorMessage(error, '评委分配失败，请稍后重试。')
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    append-to-body
    class="review-assignment-drawer"
    size="min(620px, 100vw)"
    :with-header="false"
    :close-on-click-modal="!submitting"
    :close-on-press-escape="!submitting"
    :before-close="beforeClose"
    @closed="afterClosed"
  >
    <div class="assignment-shell">
      <header class="assignment-header">
        <div>
          <h2>{{ drawerTitle }}</h2>
          <p>{{ selectionHint }}</p>
        </div>
        <el-button text :disabled="submitting" aria-label="关闭评委分配" @click="requestClose">
          ×
        </el-button>
      </header>

      <div v-if="target" class="assignment-body">
        <section class="target-card" aria-label="当前作品">
          <div>
            <p>当前作品</p>
            <h3>{{ target.title }}</h3>
          </div>
          <div class="target-card__meta">
            <StatusTag
              v-if="target.versionNo !== null"
              :label="`第 ${target.versionNo} 版`"
              tone="info"
              effect="plain"
            />
            <span v-if="target.trackName">{{ target.trackName }}</span>
          </div>
        </section>

        <el-alert
          v-if="submitError"
          :title="submitError"
          type="error"
          show-icon
          :closable="false"
          description="当前筛选和已选评委均已保留，请检查后重试。"
        />

        <section class="selection-panel">
          <div class="selection-panel__heading">
            <div>
              <h3>选择评委</h3>
              <p>仅显示当前可分配且与本队无冲突的评委。</p>
            </div>
            <strong>{{ selectionProgress }}</strong>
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

          <div class="reviewer-list" :aria-busy="loading">
            <PageState
              v-if="loading && available.length === 0"
              state="loading"
              title="正在加载可分配评委"
            />
            <PageState
              v-else-if="loadError"
              state="error"
              title="可分配评委加载失败"
              :description="loadError"
              @retry="loadAvailableReviewers"
            />
            <PageState
              v-else-if="showEmpty"
              state="empty"
              :title="keyword.trim() ? '没有匹配的评委' : '暂无可分配评委'"
              :description="keyword.trim() ? '请更换关键词后重试。' : '当前没有符合条件且未分配过的评委。'"
            />
            <template v-else>
              <button
                v-for="reviewer in available"
                :key="reviewer.reviewer_id"
                type="button"
                class="reviewer-option"
                :class="{ 'is-selected': selectedIds.has(reviewer.reviewer_id) }"
                :aria-pressed="selectedIds.has(reviewer.reviewer_id)"
                :disabled="submitting"
                @click="toggleReviewer(reviewer)"
              >
                <span class="reviewer-option__avatar" aria-hidden="true">
                  {{ reviewer.reviewer_name.trim().slice(0, 1) || '评' }}
                </span>
                <span class="reviewer-option__name">{{ reviewer.reviewer_name }}</span>
                <span class="reviewer-option__action">
                  {{ selectedIds.has(reviewer.reviewer_id) ? '已选择' : '选择' }}
                </span>
              </button>
            </template>
          </div>
        </section>
      </div>

      <footer class="assignment-footer">
        <el-button :disabled="submitting" @click="requestClose">取消</el-button>
        <el-button
          type="primary"
          :loading="submitting"
          :disabled="submitting || loading || !selectionReady || !target"
          @click="submit"
        >
          {{ submitLabel }}
        </el-button>
      </footer>
    </div>
  </el-drawer>
</template>

<style scoped>
.assignment-shell {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
  background: var(--color-bg-page);
}

.assignment-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.assignment-header h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  font-weight: var(--font-weight-semibold);
}

.assignment-header p {
  max-width: 56ch;
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.assignment-header :deep(.el-button) {
  width: 44px;
  height: 44px;
  flex: 0 0 auto;
  padding: 0;
  font-size: var(--font-size-xl);
}

.assignment-body {
  display: grid;
  flex: 1 1 auto;
  min-height: 0;
  align-content: start;
  gap: var(--space-4);
  padding: var(--space-5);
  overflow-y: auto;
}

.target-card,
.selection-panel {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.target-card {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.target-card p,
.target-card h3 {
  margin: 0;
}

.target-card p {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.target-card h3 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  overflow-wrap: anywhere;
}

.target-card__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.selection-panel {
  display: grid;
  gap: var(--space-3);
}

.selection-panel__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.selection-panel__heading h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.selection-panel__heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.selection-panel__heading strong {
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

.reviewer-list {
  display: grid;
  max-height: 360px;
  min-height: 88px;
  gap: var(--space-2);
  overflow-y: auto;
}

.reviewer-option {
  display: flex;
  min-width: 0;
  min-height: 54px;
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

.reviewer-option:hover {
  border-color: var(--color-primary);
  background: var(--color-bg-subtle);
}

.reviewer-option.is-selected {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.reviewer-option:disabled {
  cursor: not-allowed;
  opacity: 0.7;
}

.reviewer-option:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.reviewer-option__avatar {
  display: grid;
  width: 34px;
  height: 34px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: 50%;
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
}

.reviewer-option__name {
  min-width: 0;
  flex: 1 1 auto;
  overflow-wrap: anywhere;
}

.reviewer-option__action {
  flex: 0 0 auto;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.assignment-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.assignment-footer :deep(.el-button) {
  min-width: 104px;
}

@media (max-width: 640px) {
  .assignment-header,
  .assignment-body,
  .assignment-footer {
    padding-inline: var(--space-4);
  }

  .selection-panel__heading {
    flex-direction: column;
  }

  .reviewer-list {
    max-height: none;
  }

  .assignment-footer :deep(.el-button) {
    flex: 1 1 0;
    min-width: 0;
  }
}
</style>
