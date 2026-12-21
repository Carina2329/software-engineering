<script setup lang="ts">
/**
 * 评分维度配置面板（届次编辑工作区“评分维度”页签）。
 *
 * 【业务规则的前端镜像】管理员可增删改维度名、权重、排序和说明；权重总和必须恰好 100.00，
 * weightBalanced 用 0.005 容差判断两位小数合计，weightDelta 显示还差/超出多少，帮助在保存前
 * 发现不可冻结的配置。维度只在未冻结时可改；rubricFrozenAt 一旦有值，readOnly=true，
 * 因为已有评委分配，背后评分表不能偷换。
 *
 * 【弹窗草稿与离开保护】编辑在 RubricEditorDrawer 内完成，提交前有校验；drawerDirty 上报给
 * 抽屉关闭与工作区切换逻辑，未保存时确认放弃。actionIdempotencyKey 防重复点击/重试造成多次
 * 创建或删除；删除逐个串行 deletingId 防并发重复操作，失败后保留权限/冲突/一般错误提示。
 */
defineOptions({ name: 'EditionRubricsPanel' })

import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ApiError } from '../../api/request'
import {
  createEditionRubric,
  createReviewIdempotencyKey,
  deleteEditionRubric,
  getReviewConfigErrorMessage,
  listEditionRubrics,
  updateEditionRubric,
} from '../../api/review'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import RubricEditorDrawer from '../../components/review/RubricEditorDrawer.vue'
import type { ReviewRubric } from '../../types/review'

interface RubricSubmitValue {
  dimension_name: string
  weight: string
  description: string | null
  sort_no: number
  version: number | null
}

const props = defineProps<{
  editionId: string
  canCreate: boolean
  canUpdate: boolean
  canDelete: boolean
}>()

const emit = defineEmits<{
  'dirty-change': [value: boolean]
  'saving-change': [value: boolean]
}>()

const loading = ref(true)
const loaded = ref(false)
const refreshing = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const rubricVersion = ref(0)
const rubricFrozenAt = ref<string | null>(null)
const rubrics = ref<ReviewRubric[]>([])

const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit'>('create')
const editingRubric = ref<ReviewRubric | null>(null)
const submitting = ref(false)
const submitError = ref('')
const actionIdempotencyKey = ref(createReviewIdempotencyKey())
const deletingId = ref('')
const drawerDirty = ref(false)
let drawerTrigger: HTMLElement | null = null

const canCreate = computed(() => props.canCreate)
const canUpdate = computed(() => props.canUpdate)
const canDelete = computed(() => props.canDelete)
const frozen = computed(() => Boolean(rubricFrozenAt.value))
const readOnly = computed(() => frozen.value)
const canCreateNow = computed(() =>
  canCreate.value && !readOnly.value && rubrics.value.length < 10)
const canUpdateNow = computed(() => canUpdate.value && !readOnly.value)
const canDeleteNow = computed(() => canDelete.value && !readOnly.value)
const canAnyWrite = computed(() => canCreate.value || canUpdate.value || canDelete.value)
const hasUnsavedChanges = computed(() => drawerVisible.value && drawerDirty.value)
const busy = computed(() => submitting.value || deletingId.value !== '')
const seenRubrics = computed(() =>
  [...rubrics.value].sort((left, right) =>
    left.sort_no - right.sort_no || left.dimension_name.localeCompare(right.dimension_name)),
)
const usedNames = computed(() => rubrics.value
  .filter((item) => item.id !== editingRubric.value?.id)
  .map((item) => item.dimension_name))
const usedSorts = computed(() => rubrics.value
  .filter((item) => item.id !== editingRubric.value?.id)
  .map((item) => item.sort_no))
// 权重展示为百分制占比：逐项转 Number 只用于界面合计提示，最终合法性由后端 BigDecimal 精确判定。
const weightTotal = computed(() => rubrics.value.reduce(
  (total, item) => total + (Number(item.weight) || 0),
  0,
))
const weightDelta = computed(() => Number((100 - weightTotal.value).toFixed(2)))
const weightBalanced = computed(() => Math.abs(weightTotal.value - 100) < 0.005)
onMounted(() => loadPage(true))
onBeforeUnmount(() => {
  emit('dirty-change', false)
  emit('saving-change', false)
})

watch(
  [hasUnsavedChanges, busy],
  ([dirtyValue, busyValue]) => {
    emit('dirty-change', dirtyValue)
    emit('saving-change', busyValue)
  },
  { immediate: true },
)

/** 加载当前维度与冻结/版本信息；initial=false 表示保存后的轻量刷新，不清空整个页面。 */
async function loadPage(initial: boolean): Promise<void> {
  if (!props.editionId) {
    loadError.value = '未找到要编辑的届次，请返回届次列表后重新进入。'
    loading.value = false
    loaded.value = true
    return
  }
  if (initial) loading.value = true
  else refreshing.value = true
  loadError.value = ''
  forbidden.value = false
  try {
    const rubricData = await listEditionRubrics(props.editionId)
    rubrics.value = rubricData.items
    rubricVersion.value = rubricData.rubric_version
    rubricFrozenAt.value = rubricData.rubric_frozen_at
    loaded.value = true
  } catch (error) {
    if (error instanceof ApiError && error.status === 403) {
      forbidden.value = true
    } else {
      loadError.value = '评分维度暂时加载失败，请稍后重试。'
    }
  } finally {
    loading.value = false
    refreshing.value = false
    loaded.value = true
  }
}

function rememberDrawerTrigger(): void {
  drawerTrigger = document.activeElement instanceof HTMLElement
    ? document.activeElement
    : null
}

function openCreate(): void {
  if (!canCreateNow.value) return
  rememberDrawerTrigger()
  drawerMode.value = 'create'
  editingRubric.value = null
  submitError.value = ''
  actionIdempotencyKey.value = createReviewIdempotencyKey()
  drawerVisible.value = true
}

function openEdit(rubric: ReviewRubric): void {
  if (!canUpdateNow.value) return
  rememberDrawerTrigger()
  drawerMode.value = 'edit'
  editingRubric.value = { ...rubric }
  submitError.value = ''
  actionIdempotencyKey.value = createReviewIdempotencyKey()
  drawerVisible.value = true
}

/** 新增/编辑提交：阻止重复提交，按版本调用后端；成功后关抽屉、换幂等键并刷新，失败保留输入并定位错误。 */
async function submitRubric(value: RubricSubmitValue): Promise<void> {
  if (submitting.value || readOnly.value) return
  submitting.value = true
  submitError.value = ''
  try {
    if (drawerMode.value === 'create') {
      await createEditionRubric(
        props.editionId,
        {
          dimension_name: value.dimension_name,
          weight: value.weight,
          description: value.description,
          sort_no: value.sort_no,
        },
        actionIdempotencyKey.value,
      )
      ElMessage.success('评分维度已创建')
    } else {
      if (!editingRubric.value || value.version === null) {
        submitError.value = '评分维度暂时没有加载完整，请刷新页面后重试'
        return
      }
      await updateEditionRubric(
        editingRubric.value.id,
        {
          dimension_name: value.dimension_name,
          weight: value.weight,
          description: value.description ?? '',
          sort_no: value.sort_no,
          version: value.version,
        },
        actionIdempotencyKey.value,
      )
      ElMessage.success('评分维度已更新')
    }
    drawerVisible.value = false
    await loadPage(false)
  } catch (error) {
    if (error instanceof ApiError && (error.status === 409 || error.code === 20001)) {
      submitError.value = '数据已被他人修改，请刷新页面后重试。'
      actionIdempotencyKey.value = createReviewIdempotencyKey()
    } else {
      submitError.value = getReviewConfigErrorMessage(error, '评分维度保存失败，请稍后重试。')
    }
  } finally {
    submitting.value = false
  }
}

/** 确认后删除单个维度；删除期间锁住其他写操作，失败显示原因，不让旧页面继续覆盖新配置。 */
async function removeRubric(rubric: ReviewRubric): Promise<void> {
  if (!canDeleteNow.value || deletingId.value || rubrics.value.length <= 1) return
  try {
    await ElMessageBox.confirm(
      `确认删除评分维度“${rubric.dimension_name}”？已产生的评分记录不会受影响。`,
      '删除评分维度',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      },
    )
  } catch {
    return
  }

  deletingId.value = rubric.id
  try {
    await deleteEditionRubric(
      rubric.id,
      rubricVersion.value,
      createReviewIdempotencyKey(),
    )
    ElMessage.success('评分维度已删除')
    await loadPage(false)
  } catch (error) {
    ElMessage.error(getReviewConfigErrorMessage(error, '评分维度删除失败，请稍后重试。'))
  } finally {
    deletingId.value = ''
  }
}

function restoreDrawerFocus(): void {
  drawerDirty.value = false
  void nextTick(() => {
    drawerTrigger?.focus()
    drawerTrigger = null
  })
}

function formatWeight(value: number): string {
  return `${Number(value.toFixed(2))}%`
}

function weightDeltaText(): string {
  if (weightDelta.value > 0) return `还差 ${formatWeight(Math.abs(weightDelta.value))}`
  return `超出 ${formatWeight(Math.abs(weightDelta.value))}`
}

</script>

<template>
  <div class="rubrics-panel">
    <el-alert
      v-if="frozen"
      type="warning"
      show-icon
      :closable="false"
      title="评分维度已锁定"
      description="评委已开始使用当前评分标准，现在不能修改。如需调整，请联系平台管理员。"
    />
    <el-alert
      v-else-if="loaded && !canAnyWrite"
      type="info"
      show-icon
      :closable="false"
      title="当前只能查看评分维度"
      description="如需修改评分维度，请联系赛事管理员。"
    />

    <section
      class="weight-strip"
      :class="{ 'is-complete': weightBalanced, 'has-result': !weightBalanced }"
    >
      <div>
        <span>评分维度：</span>
        <strong>{{ rubrics.length }} / 10</strong>
      </div>
      <div>
        <span>权重合计：</span>
        <strong>{{ formatWeight(weightTotal) }}</strong>
      </div>
      <div v-if="!weightBalanced">
        <span>当前情况：</span>
        <strong>{{ weightDeltaText() }}</strong>
      </div>
    </section>

    <div v-loading="refreshing" class="rubric-content">
      <div class="toolbar">
        <div>
          <h2>维度清单</h2>
          <p>删除后至少保留 1 个评分维度。</p>
        </div>
        <el-button
          v-if="canCreateNow"
          type="primary"
          :disabled="submitting || deletingId !== '' || rubrics.length >= 10"
          @click="openCreate"
        >
          新增维度
        </el-button>
      </div>

      <PageState
        v-if="loading && !loaded"
        state="loading"
        title="正在加载评分维度"
      />
      <PageState
        v-else-if="forbidden"
        state="forbidden"
        title="无权查看评分维度"
        description="您当前无法查看该届次的评分维度。如需查看，请联系赛事管理员。"
      />
      <PageState
        v-else-if="loadError"
        state="error"
        title="加载失败"
        :description="loadError"
        @retry="loadPage(true)"
      />
      <PageState
        v-else-if="seenRubrics.length === 0"
        state="empty"
        title="尚未设置评分维度"
        description="还没有评分维度，添加后会在这里显示。"
      >
        <template #actions>
          <el-button v-if="canCreateNow" type="primary" @click="openCreate">
            添加第一个维度
          </el-button>
        </template>
      </PageState>
      <template v-else>
        <div class="table-wrap desktop-rubric-table">
          <el-table :data="seenRubrics" row-key="id" border :aria-busy="refreshing">
          <el-table-column prop="dimension_name" label="维度名称" min-width="160" />
          <el-table-column label="说明" min-width="250">
            <template #default="{ row }">
              <span class="description-text">{{ row.description || '未填写说明' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="权重" width="110">
            <template #default="{ row }">
              <strong class="weight-value">{{ formatWeight(Number(row.weight)) }}</strong>
            </template>
          </el-table-column>
          <el-table-column prop="sort_no" label="排序" width="80" />
          <el-table-column
            v-if="canUpdateNow || canDeleteNow"
            label="操作"
            width="150"
            fixed="right"
          >
            <template #default="{ row }">
              <el-button v-if="canUpdateNow" link type="primary" @click="openEdit(row)">
                编辑
              </el-button>
              <el-button
                v-if="canDeleteNow"
                link
                type="danger"
                :loading="deletingId === row.id"
                :disabled="deletingId !== '' || seenRubrics.length <= 1"
                @click="removeRubric(row)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
          </el-table>
        </div>
        <ul class="mobile-rubric-list" aria-label="评分维度列表">
        <li v-for="rubric in seenRubrics" :key="rubric.id" class="mobile-rubric-card">
          <div class="mobile-rubric-card__heading">
            <strong>{{ rubric.dimension_name }}</strong>
            <StatusTag :label="formatWeight(Number(rubric.weight))" tone="primary" />
          </div>
          <p>{{ rubric.description || '未填写说明' }}</p>
          <dl>
            <div><dt>排序</dt><dd>{{ rubric.sort_no }}</dd></div>
          </dl>
          <div v-if="canUpdateNow || canDeleteNow" class="mobile-rubric-card__actions">
            <el-button v-if="canUpdateNow" type="primary" plain @click="openEdit(rubric)">
              编辑
            </el-button>
            <el-button
              v-if="canDeleteNow"
              type="danger"
              plain
              :loading="deletingId === rubric.id"
              :disabled="deletingId !== '' || seenRubrics.length <= 1"
              @click="removeRubric(rubric)"
            >
              删除
            </el-button>
          </div>
        </li>
        </ul>
      </template>
    </div>

    <RubricEditorDrawer
      v-model="drawerVisible"
      :mode="drawerMode"
      :initial="editingRubric"
      :used-names="usedNames"
      :used-sorts="usedSorts"
      :submitting="submitting"
      :submit-error="submitError"
      @submit="submitRubric"
      @dirty-change="drawerDirty = $event"
      @closed="restoreDrawerFocus"
    />
  </div>
</template>

<style scoped>
.rubrics-panel {
  display: grid;
  min-width: 0;
  gap: var(--space-4);
  padding: 0;
}

.rubric-content {
  min-width: 0;
}

.weight-strip {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-5);
  align-items: center;
  padding: var(--space-4) var(--space-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.weight-strip.has-result {
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.weight-strip.is-complete {
  border-color: var(--color-success);
}

.weight-strip > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
  align-content: center;
}

.weight-strip span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.weight-strip strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.toolbar {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.toolbar h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.toolbar p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.table-wrap {
  max-width: 100%;
  overflow-x: auto;
}

.table-wrap :deep(.el-table) {
  min-width: 880px;
}

.description-text {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.weight-value {
  color: var(--color-primary);
  font-variant-numeric: tabular-nums;
}

.mobile-rubric-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-rubric-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-rubric-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-rubric-card__heading strong {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-rubric-card p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.mobile-rubric-card dl {
  display: grid;
  gap: var(--space-2);
  margin: 0;
}

.mobile-rubric-card dl > div {
  display: grid;
  grid-template-columns: 64px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-rubric-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-rubric-card dd {
  min-width: 0;
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.mobile-rubric-card__actions {
  display: flex;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-border-light);
}

.mobile-rubric-card__actions .el-button {
  flex: 1 1 0;
}

@media (max-width: 900px) {
  .weight-strip {
    gap: var(--space-2);
    padding: var(--space-3) var(--space-4);
  }

  .weight-strip strong {
    font-size: var(--font-size-sm);
  }

  .toolbar {
    align-items: stretch;
    flex-direction: column;
  }

  .desktop-rubric-table {
    display: none;
  }

  .mobile-rubric-list {
    display: grid;
  }
}
</style>
