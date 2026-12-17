<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '../../../api/request'
import {
  downloadReviewRanking,
  getReviewConfigErrorMessage,
  getReviewRanking,
} from '../../../api/review'
import PageState from '../../../components/common/PageState.vue'
import type { ReviewRankingData } from '../../../types/review'

type ExportScope = 'all' | 'top'
type RankingViewState =
  | 'loading'
  | 'ready'
  | 'missing-time'
  | 'unopened'
  | 'forbidden'
  | 'error'

const props = defineProps<{
  editionId: string
  publishStart: string | null
}>()

const selectionMode = ref<ExportScope>('all')
const topNInput = ref('')
const data = ref<ReviewRankingData | null>(null)
const viewState = ref<RankingViewState>('loading')
const loadingError = ref('')
const previewLoading = ref(false)
const exporting = ref(false)
const exportError = ref('')
const loadedScopeKey = ref('')

let requestSequence = 0
let reloadTimer: ReturnType<typeof setTimeout> | null = null

const topNValidation = computed<{
  valid: boolean
  value: number | null
  message: string
}>(() => {
  if (selectionMode.value === 'all') {
    return { valid: true, value: null, message: '' }
  }
  const raw = topNInput.value.trim()
  if (!/^[1-9]\d*$/.test(raw)) {
    return { valid: false, value: null, message: '请输入正整数。' }
  }
  const parsed = Number(raw)
  if (!Number.isSafeInteger(parsed) || parsed > 2_147_483_647) {
    return { valid: false, value: null, message: '请输入正整数。' }
  }
  return { valid: true, value: parsed, message: '' }
})

const requestedTopN = computed<number | undefined>(() => (
  selectionMode.value === 'top' && topNValidation.value.valid
    ? topNValidation.value.value ?? undefined
    : undefined
))

const requestedScopeKey = computed(() => {
  if (selectionMode.value === 'all') return 'all'
  return topNValidation.value.valid
    ? `top:${topNValidation.value.value}`
    : 'invalid'
})

const previewSynced = computed(() => (
  viewState.value === 'ready'
  && data.value !== null
  && !previewLoading.value
  && loadedScopeKey.value === requestedScopeKey.value
))

const canExport = computed(() => (
  previewSynced.value
  && !exporting.value
  && Boolean(data.value?.items.length)
))

const topNError = computed(() => (
  selectionMode.value === 'top' ? topNValidation.value.message : ''
))

const overLimitMessage = computed(() => {
  if (!previewSynced.value || selectionMode.value !== 'top' || !data.value) {
    return ''
  }
  const requested = topNValidation.value.value
  const completed = data.value.completed_count
  if (requested !== null && completed > 0 && requested > completed) {
    return `当前只有 ${completed} 队，将导出全部 ${completed} 队。`
  }
  return ''
})

watch(
  requestedScopeKey,
  (scopeKey) => {
    requestRanking(scopeKey, selectionMode.value === 'all')
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  requestSequence += 1
  cancelScheduledLoad()
})

function cancelScheduledLoad(): void {
  if (reloadTimer !== null) {
    clearTimeout(reloadTimer)
    reloadTimer = null
  }
}

function invalidatePendingLoad(): void {
  requestSequence += 1
  cancelScheduledLoad()
  previewLoading.value = false
}

function requestRanking(scopeKey: string, immediate: boolean): void {
  cancelScheduledLoad()
  exportError.value = ''

  if (!props.publishStart) {
    invalidatePendingLoad()
    data.value = null
    loadedScopeKey.value = ''
    loadingError.value = ''
    viewState.value = 'missing-time'
    return
  }
  if (scopeKey === 'invalid') {
    invalidatePendingLoad()
    return
  }

  const token = ++requestSequence
  previewLoading.value = true
  if (!data.value) {
    viewState.value = 'loading'
  }
  const topN = scopeKey === 'all' ? undefined : requestedTopN.value
  const execute = (): void => {
    reloadTimer = null
    void loadRanking(token, scopeKey, topN)
  }
  if (immediate) {
    execute()
  } else {
    reloadTimer = setTimeout(execute, 250)
  }
}

async function loadRanking(
  token: number,
  scopeKey: string,
  topN: number | undefined,
): Promise<void> {
  try {
    const result = await getReviewRanking(props.editionId, topN)
    if (token !== requestSequence) return
    data.value = result
    loadedScopeKey.value = scopeKey
    loadingError.value = ''
    viewState.value = 'ready'
  } catch (error) {
    if (token !== requestSequence) return
    data.value = null
    loadedScopeKey.value = ''
    applyLoadError(error)
  } finally {
    if (token === requestSequence) {
      previewLoading.value = false
    }
  }
}

function applyLoadError(error: unknown): void {
  loadingError.value = ''
  if (error instanceof ApiError) {
    if (error.status === 403) {
      viewState.value = 'forbidden'
      return
    }
    if (error.status === 409) {
      if (error.message.includes('评审成绩排名尚未开放')) {
        viewState.value = 'unopened'
      } else {
        viewState.value = 'error'
        loadingError.value = error.message || '排名数据存在异常，请重新加载。'
      }
      return
    }
    if (error.status === 404) {
      viewState.value = 'error'
      loadingError.value = error.message || '届次不存在或当前账号无权访问。'
      return
    }
  }
  viewState.value = 'error'
  loadingError.value = getReviewConfigErrorMessage(
    error,
    '成绩排名暂时无法加载，请稍后重试。',
  )
}

function retryLoad(): void {
  cancelScheduledLoad()
  exportError.value = ''
  const scopeKey = requestedScopeKey.value
  if (scopeKey === 'invalid' || !props.publishStart) return
  const token = ++requestSequence
  data.value = null
  loadedScopeKey.value = ''
  previewLoading.value = true
  viewState.value = 'loading'
  const topN = scopeKey === 'all' ? undefined : requestedTopN.value
  void loadRanking(token, scopeKey, topN)
}

async function exportRanking(): Promise<void> {
  if (!canExport.value || exporting.value) return
  exportError.value = ''
  exporting.value = true
  try {
    await downloadReviewRanking(props.editionId, requestedTopN.value)
    ElMessage.success('已开始下载 Excel')
  } catch {
    exportError.value = '导出失败，请重试'
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <section
    class="review-content-card review-ranking-panel"
    :aria-busy="previewLoading || exporting"
  >
    <div class="ranking-toolbar">
      <div class="ranking-heading">
        <h2>成绩排名</h2>
        <p>查看已完成评审队伍的最终平均分，并导出用于线下评奖。</p>
      </div>
      <div class="ranking-actions">
        <el-button
          type="primary"
          :loading="exporting"
          :disabled="!canExport"
          @click="exportRanking"
        >
          {{ exporting ? '正在生成 Excel…' : '导出 Excel' }}
        </el-button>
        <p v-if="exportError" class="export-error" role="alert">
          {{ exportError }}
        </p>
      </div>
    </div>

    <PageState
      v-if="viewState === 'missing-time'"
      class="ranking-state"
      state="empty"
      title="尚未设置排名开放时间"
      description="请先在赛事配置中补充相关时间。"
    />
    <PageState
      v-else-if="viewState === 'unopened'"
      class="ranking-state"
      state="empty"
      title="评审尚未截止"
      description="评审结束后且达到排名开放时间后，可在这里查看并导出成绩排名。"
    />
    <PageState
      v-else-if="viewState === 'forbidden'"
      class="ranking-state"
      state="forbidden"
      title="无权访问"
      description="当前账号没有访问该届次成绩排名的权限。"
    />
    <PageState
      v-else-if="viewState === 'error'"
      class="ranking-state"
      state="error"
      title="暂时无法生成完整排名"
      :description="loadingError || '排名数据暂时无法加载，请稍后重试。'"
      retry-text="重新加载"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="viewState === 'loading' && !data"
      class="ranking-state"
      state="loading"
      title="正在加载成绩排名"
    />

    <template v-else-if="viewState === 'ready' && data">
      <section class="ranking-summary" aria-label="成绩排名摘要">
        <div class="ranking-stat">
          <span>已完成评审</span>
          <strong>{{ data.completed_count }} 队</strong>
        </div>
        <div class="ranking-stat">
          <span>本次导出</span>
          <strong>{{ data.export_count }} 队</strong>
        </div>
        <p class="ranking-note">
          平均分保留两位小数；同分时按作品提交时间先后排序。
        </p>
      </section>

      <section
        v-if="data.completed_count > 0"
        class="ranking-scope"
        aria-labelledby="ranking-scope-title"
      >
        <h3 id="ranking-scope-title">导出范围</h3>
        <div class="scope-options">
          <el-radio
            v-model="selectionMode"
            value="all"
            :disabled="exporting"
          >
            全部队伍（{{ data.completed_count }} 队）
          </el-radio>
          <div class="scope-top-row">
            <el-radio
              v-model="selectionMode"
              value="top"
              :disabled="exporting"
            >
              仅前
            </el-radio>
            <el-input
              v-if="selectionMode === 'top'"
              v-model="topNInput"
              class="scope-number-input"
              type="number"
              min="1"
              step="1"
              inputmode="numeric"
              aria-label="仅导出前多少队"
              :disabled="exporting"
            />
            <span v-if="selectionMode === 'top'" class="scope-unit">队</span>
          </div>
        </div>
        <p v-if="topNError" class="scope-error" role="alert">{{ topNError }}</p>
        <p v-else-if="overLimitMessage" class="scope-note">{{ overLimitMessage }}</p>
        <p class="scope-description">排名预览与下载的 Excel 内容完全一致。</p>
      </section>

      <div
        v-loading="previewLoading"
        class="ranking-content"
      >
        <PageState
          v-if="data.items.length === 0"
          state="empty"
          title="暂无已完成评审的作品"
          description="作品需有 2～3 位有效评委且全部确认后，才会进入排名。"
        />
        <template v-else>
          <div class="desktop-ranking-table">
            <el-table
              class="ranking-table"
              :data="data.items"
              row-key="submission_id"
              border
            >
              <el-table-column prop="rank_no" label="序号" width="64" align="center" />
              <el-table-column prop="school_name" label="学校" min-width="120">
                <template #default="{ row }">
                  <span class="wrap-cell">{{ row.school_name }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="team_name" label="队伍名称" min-width="130">
                <template #default="{ row }">
                  <strong class="wrap-cell team-name">{{ row.team_name }}</strong>
                </template>
              </el-table-column>
              <el-table-column label="参赛成员" min-width="230">
                <template #default="{ row }">
                  <span class="wrap-cell">{{ row.member_names.join('、') }}</span>
                </template>
              </el-table-column>
              <el-table-column label="最终平均分" width="120" align="right">
                <template #default="{ row }">
                  <strong class="score-value">{{ row.average_score }}</strong>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <ul class="mobile-ranking-list" aria-label="成绩排名列表">
            <li
              v-for="item in data.items"
              :key="item.submission_id"
              class="ranking-card"
            >
              <div class="ranking-card__top">
                <span class="ranking-card__rank">#{{ item.rank_no }}</span>
                <strong class="ranking-card__score">{{ item.average_score }} 分</strong>
              </div>
              <h3>{{ item.team_name }}</h3>
              <p class="ranking-card__school">{{ item.school_name }}</p>
              <p class="ranking-card__members">{{ item.member_names.join('、') }}</p>
            </li>
          </ul>
        </template>
      </div>
    </template>
  </section>
</template>

<style scoped>
.review-ranking-panel {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-5);
}

.ranking-toolbar {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-5);
}

.ranking-heading {
  min-width: 0;
}

.ranking-heading h2,
.ranking-heading p,
.ranking-actions p,
.ranking-note,
.ranking-scope h3,
.ranking-scope p {
  margin: 0;
}

.ranking-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.ranking-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.ranking-actions {
  display: grid;
  flex: 0 0 auto;
  justify-items: end;
  gap: var(--space-2);
  min-width: 180px;
}

.ranking-actions :deep(.el-button) {
  min-width: 148px;
  min-height: 44px;
}

.export-error {
  color: var(--color-danger-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
  text-align: right;
}

.ranking-state {
  width: 100%;
  min-width: 0;
}

.ranking-summary {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 180px)) minmax(0, 1fr);
  align-items: center;
  gap: var(--space-3) var(--space-5);
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.ranking-stat {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.ranking-stat span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.ranking-stat strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-variant-numeric: lining-nums tabular-nums;
  line-height: var(--line-height-tight);
}

.ranking-note {
  min-width: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.ranking-scope {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ranking-scope h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
}

.scope-options {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-3) var(--space-5);
}

.scope-top-row {
  display: inline-flex;
  min-width: 0;
  align-items: center;
  gap: var(--space-2);
}

.scope-number-input {
  width: 112px;
}

.scope-number-input :deep(.el-input__inner) {
  font-variant-numeric: lining-nums tabular-nums;
  text-align: center;
}

.scope-unit {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.scope-error {
  color: var(--color-danger-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.scope-note {
  color: var(--color-warning-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.scope-description {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.ranking-content {
  min-width: 0;
}

.desktop-ranking-table {
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
}

.ranking-table {
  width: 100%;
}

.ranking-table :deep(.cell) {
  line-height: var(--line-height-normal);
}

.wrap-cell {
  display: block;
  min-width: 0;
  color: var(--color-text-primary);
  white-space: normal;
  overflow-wrap: anywhere;
}

.team-name {
  font-weight: var(--font-weight-semibold);
}

.score-value {
  color: var(--color-primary);
  font-size: var(--font-size-base);
  font-variant-numeric: lining-nums tabular-nums;
}

.mobile-ranking-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.ranking-card {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ranking-card__top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
}

.ranking-card__rank {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
  font-variant-numeric: lining-nums tabular-nums;
}

.ranking-card__score {
  color: var(--color-primary);
  font-size: var(--font-size-base);
  font-variant-numeric: lining-nums tabular-nums;
}

.ranking-card h3,
.ranking-card p {
  margin: 0;
}

.ranking-card h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  overflow-wrap: anywhere;
}

.ranking-card__school,
.ranking-card__members {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  white-space: normal;
  overflow-wrap: anywhere;
}

@media (max-width: 900px) {
  .desktop-ranking-table {
    display: none;
  }

  .mobile-ranking-list {
    display: grid;
  }

  .ranking-toolbar {
    display: contents;
  }

  .ranking-heading {
    order: 1;
  }

  .ranking-summary {
    order: 2;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--space-2) var(--space-3);
  }

  .ranking-note {
    grid-column: 1 / -1;
  }

  .ranking-scope {
    order: 3;
  }

  .scope-options {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--space-3);
  }

  .ranking-actions {
    order: 4;
    width: 100%;
    min-width: 0;
    justify-items: stretch;
  }

  .ranking-actions :deep(.el-button) {
    width: 100%;
  }

  .export-error {
    text-align: left;
  }

  .ranking-state,
  .ranking-content {
    order: 5;
    width: 100%;
  }
}

@media (max-width: 760px) {
  .review-ranking-panel {
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .ranking-card__members {
    line-height: var(--line-height-relaxed);
  }
}
</style>
