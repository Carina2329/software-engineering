<script setup lang="ts">
import { computed, nextTick, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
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
import { getContest, getContestEdition } from '../../api/contest'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import RubricEditorDrawer from '../../components/review/RubricEditorDrawer.vue'
import type { ContestDetail, EditionDetail } from '../../types/contest'
import type { ReviewRubric } from '../../types/review'

interface RubricSubmitValue {
  dimension_name: string
  weight: string
  description: string | null
  sort_no: number
  version: number | null
}

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()

const contestId = routeParam('contestId')
const editionId = routeParam('editionId')

const loading = ref(true)
const loaded = ref(false)
const refreshing = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const contest = ref<ContestDetail | null>(null)
const edition = ref<EditionDetail | null>(null)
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
let drawerTrigger: HTMLElement | null = null

const canConfigureMaterials = computed(() => hasPermission('edition:update'))
const canCreate = computed(() => hasPermission('review:rubric:create'))
const canUpdate = computed(() => hasPermission('review:rubric:update'))
const canDelete = computed(() => hasPermission('review:rubric:delete'))
const frozen = computed(() => Boolean(rubricFrozenAt.value))
const readOnly = computed(() => frozen.value)
const canCreateNow = computed(() =>
  canCreate.value && !readOnly.value && rubrics.value.length < 10)
const canUpdateNow = computed(() => canUpdate.value && !readOnly.value)
const canDeleteNow = computed(() => canDelete.value && !readOnly.value)
const canAnyWrite = computed(() => canCreate.value || canUpdate.value || canDelete.value)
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
const weightTotal = computed(() => rubrics.value.reduce(
  (total, item) => total + (Number(item.weight) || 0),
  0,
))
const weightDelta = computed(() => Number((100 - weightTotal.value).toFixed(2)))
const weightBalanced = computed(() => Math.abs(weightTotal.value - 100) < 0.005)
const stateLabel = computed(() => {
  if (frozen.value) return '已冻结'
  if (!canAnyWrite.value) return '只读'
  return '可编辑'
})
const stateTone = computed<'success' | 'warning' | 'info'>(() => {
  if (frozen.value) return 'warning'
  if (!canAnyWrite.value) return 'info'
  return 'success'
})
const subtitle = computed(() => {
  const contestName = contest.value?.contest_name || '当前竞赛'
  const editionName = edition.value?.edition_name || '当前届次'
  return `${contestName} / ${editionName}。首次成功分配评委后，评分维度将自动冻结。`
})

onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  await loadPage(true)
})

async function loadPage(initial: boolean): Promise<void> {
  if (!contestId.value || !editionId.value) {
    loadError.value = '缺少竞赛或届次标识'
    loading.value = false
    loaded.value = true
    return
  }
  if (initial) loading.value = true
  else refreshing.value = true
  loadError.value = ''
  forbidden.value = false
  try {
    const [contestData, editionData, rubricData] = await Promise.all([
      getContest(contestId.value),
      getContestEdition(editionId.value),
      listEditionRubrics(editionId.value),
    ]) as [
      ContestDetail,
      EditionDetail,
      Awaited<ReturnType<typeof listEditionRubrics>>,
    ]
    contest.value = contestData
    edition.value = editionData
    rubrics.value = rubricData.items
    rubricVersion.value = rubricData.rubric_version
    rubricFrozenAt.value = rubricData.rubric_frozen_at
    loaded.value = true
  } catch (error) {
    if (error instanceof ApiError && error.status === 403) {
      forbidden.value = true
    } else {
      loadError.value = getReviewConfigErrorMessage(error, '评分维度加载失败')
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

async function submitRubric(value: RubricSubmitValue): Promise<void> {
  if (submitting.value || readOnly.value) return
  submitting.value = true
  submitError.value = ''
  try {
    if (drawerMode.value === 'create') {
      await createEditionRubric(
        editionId.value,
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
        submitError.value = '缺少评分维度版本号，请刷新后重试'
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
    submitError.value = getReviewConfigErrorMessage(error, '评分维度保存失败')
    if (error instanceof ApiError && (error.status === 409 || error.code === 20001)) {
      submitError.value = `${submitError.value}。请刷新页面后重试。`
      actionIdempotencyKey.value = createReviewIdempotencyKey()
    }
  } finally {
    submitting.value = false
  }
}

async function removeRubric(rubric: ReviewRubric): Promise<void> {
  if (!canDeleteNow.value || deletingId.value || rubrics.value.length <= 1) return
  try {
    await ElMessageBox.confirm(
      `确认删除评分维度“${rubric.dimension_name}”？已有评分快照不会丢失。`,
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
    ElMessage.error(getReviewConfigErrorMessage(error, '评分维度删除失败'))
  } finally {
    deletingId.value = ''
  }
}

function restoreDrawerFocus(): void {
  void nextTick(() => {
    drawerTrigger?.focus()
    drawerTrigger = null
  })
}

function goBack(): void {
  void router.push({
    name: 'admin-contest-editions',
    params: { contestId: contestId.value },
  })
}

function openMaterials(): void {
  void router.push({
    name: 'admin-edition-materials',
    params: { contestId: contestId.value, editionId: editionId.value },
  })
}

function formatWeight(value: number): string {
  return `${value.toFixed(2)}%`
}

function weightNotice(): string {
  if (weightBalanced.value) return '权重合计已达到 100%'
  if (weightDelta.value > 0) return `距离 100% 还差 ${Math.abs(weightDelta.value).toFixed(2)}%`
  return `权重合计超出 100% 共 ${Math.abs(weightDelta.value).toFixed(2)}%`
}

function routeParam(name: 'contestId' | 'editionId') {
  const value = route.params[name]
  return ref(Array.isArray(value) ? String(value[0] ?? '') : String(value ?? ''))
}
</script>

<template>
  <div class="rubrics-page">
    <PageHeader
      class="page-width"
      title="评分维度"
      :subtitle="subtitle"
      eyebrow="赛事配置"
      show-back
      back-label="返回届次列表"
      @back="goBack"
    >
      <template #actions>
        <StatusTag :label="stateLabel" :tone="stateTone" />
        <el-button plain @click="goBack">切换届次</el-button>
        <el-button v-if="canConfigureMaterials" plain @click="openMaterials">配置作品材料</el-button>
      </template>
    </PageHeader>

    <div class="page-width current-context" aria-label="当前竞赛与届次">
      <span>当前届次</span>
      <strong>{{ contest?.contest_name || '加载中' }} / {{ edition?.edition_name || '加载中' }}</strong>
    </div>

    <el-alert
      v-if="frozen"
      class="page-width"
      type="warning"
      show-icon
      :closable="false"
      title="评分维度已冻结"
      description="首次成功分配评委后，当前维度配置已用于评审任务，不能再新增、修改或删除。"
    />
    <el-alert
      v-else-if="loaded && !canAnyWrite"
      class="page-width"
      type="info"
      show-icon
      :closable="false"
      title="当前账号只能查看评分维度"
      description="新增、修改和删除分别使用独立的评分维度权限。"
    />

    <section class="page-width weight-strip" :class="{ 'is-complete': weightBalanced }">
      <div>
        <span>有效维度</span>
        <strong>{{ rubrics.length }} / 10</strong>
      </div>
      <div>
        <span>权重合计</span>
        <strong>{{ formatWeight(weightTotal) }}</strong>
      </div>
      <div>
        <span>权重校验</span>
        <strong>{{ weightNotice() }}</strong>
      </div>
      <p>首次分配评委前允许合计暂时不足 100%；分配并冻结时必须刚好为 100%。</p>
    </section>

    <el-card v-loading="refreshing" class="page-width result-card" shadow="never">
      <div class="toolbar">
        <div>
          <h2>维度列表</h2>
          <p>维度固定使用 0～100 分、步长 1；删除后至少保留一个有效维度。</p>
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
        description="当前账号或数据范围不允许查看该届次的评分维度。"
      />
      <PageState
        v-else-if="loadError"
        state="error"
        title="评分维度加载失败"
        :description="loadError"
        @retry="loadPage(true)"
      />
      <PageState
        v-else-if="seenRubrics.length === 0"
        state="empty"
        title="尚未配置评分维度"
        description="至少添加 1 个评分维度，首次分配评委前需使权重合计达到 100%。"
      >
        <template #actions>
          <el-button v-if="canCreateNow" type="primary" @click="openCreate">
            添加第一个维度
          </el-button>
        </template>
      </PageState>
      <div v-else class="table-wrap desktop-rubric-table">
        <el-table :data="seenRubrics" row-key="id" border :aria-busy="refreshing">
          <el-table-column prop="dimension_name" label="维度名称" min-width="160" />
          <el-table-column label="说明" min-width="250">
            <template #default="{ row }">
              <span class="description-text">{{ row.description || '未填写说明' }}</span>
            </template>
          </el-table-column>
          <el-table-column label="权重" width="110">
            <template #default="{ row }">
              <strong class="weight-value">{{ row.weight }}%</strong>
            </template>
          </el-table-column>
          <el-table-column label="分值" width="130">
            <template #default="{ row }">{{ row.score_range }} · 步长 1</template>
          </el-table-column>
          <el-table-column prop="sort_no" label="排序" width="80" />
          <el-table-column label="配置状态" width="110">
            <template #default>
              <StatusTag :label="frozen ? '已冻结' : '可编辑'" :tone="frozen ? 'warning' : 'success'" />
            </template>
          </el-table-column>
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
      <ul v-if="seenRubrics.length > 0" class="mobile-rubric-list" aria-label="评分维度列表">
        <li v-for="rubric in seenRubrics" :key="rubric.id" class="mobile-rubric-card">
          <div class="mobile-rubric-card__heading">
            <strong>{{ rubric.dimension_name }}</strong>
            <StatusTag :label="`${rubric.weight}%`" tone="primary" />
          </div>
          <p>{{ rubric.description || '未填写说明' }}</p>
          <dl>
            <div><dt>排序</dt><dd>{{ rubric.sort_no }}</dd></div>
            <div><dt>分值</dt><dd>{{ rubric.score_range }} · 步长 1</dd></div>
            <div><dt>状态</dt><dd>{{ frozen ? '已冻结' : '可编辑' }}</dd></div>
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
    </el-card>

    <RubricEditorDrawer
      v-model="drawerVisible"
      :mode="drawerMode"
      :initial="editingRubric"
      :used-names="usedNames"
      :used-sorts="usedSorts"
      :submitting="submitting"
      :submit-error="submitError"
      @submit="submitRubric"
      @closed="restoreDrawerFocus"
    />
  </div>
</template>

<style scoped>
.rubrics-page {
  display: grid;
  min-width: 0;
  gap: var(--space-4);
  padding: var(--space-4);
}

.page-width {
  width: 100%;
  min-width: 0;
  max-width: 1180px;
  margin-inline: auto;
}

.current-context {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: baseline;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border-left: 3px solid var(--color-primary);
  background: var(--color-primary-soft);
}

.current-context span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.current-context strong {
  min-width: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.weight-strip {
  display: grid;
  grid-template-columns: repeat(3, minmax(150px, max-content)) minmax(260px, 1fr);
  gap: var(--space-5);
  align-items: center;
  padding: var(--space-4) var(--space-5);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.weight-strip.is-complete {
  border-color: var(--color-success);
}

.weight-strip > div {
  display: grid;
  gap: var(--space-1);
}

.weight-strip span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.weight-strip strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.weight-strip p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.result-card {
  border-color: var(--color-border);
  border-radius: var(--radius-lg);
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
  min-width: 900px;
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

@media (max-width: 1100px) {
  .weight-strip {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }

  .weight-strip p {
    grid-column: 1 / -1;
  }
}

@media (max-width: 640px) {
  .rubrics-page {
    padding: var(--space-3);
  }

  .weight-strip {
    grid-template-columns: 1fr;
  }

  .weight-strip p {
    grid-column: auto;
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
