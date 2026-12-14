<script setup lang="ts">
defineOptions({ name: 'EditionMaterialsPanel' })

import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import { onBeforeRouteLeave, onBeforeRouteUpdate, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ApiError } from '../../api/request'
import {
  createReviewIdempotencyKey,
  getEditionWorkPolicyConfig,
  getReviewConfigErrorMessage,
  saveEditionWorkPolicyConfig,
} from '../../api/review'
import { getContest, getContestEdition } from '../../api/contest'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import EditionWorkspaceHeader from '../../components/contest/EditionWorkspaceHeader.vue'
import EditionWorkspaceTabs from '../../components/contest/EditionWorkspaceTabs.vue'
import MaterialEditorDrawer from '../../components/review/MaterialEditorDrawer.vue'
import type { ContestDetail, EditionDetail } from '../../types/contest'
import type {
  EditionWorkMaterial,
  EditionWorkPolicyConfig,
  WorkMaterialMode,
  WorkMaterialSaveItem,
  WorkMaterialType,
  WorkMaterialVisibility,
} from '../../types/review'
import {
  WORK_MATERIAL_MODE_OPTIONS,
  WORK_MATERIAL_VISIBILITY_OPTIONS,
} from '../../types/review'

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()

const props = withDefaults(defineProps<{
  embedded?: boolean
  contestId?: string
  editionId?: string
}>(), {
  embedded: false,
  contestId: '',
  editionId: '',
})

const contestId = computed(() => props.contestId || routeParam('contestId'))
const editionId = computed(() => props.editionId || routeParam('editionId'))

const loading = ref(true)
const loaded = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const saveError = ref('')
const conflict = ref(false)
const saving = ref(false)
const contest = ref<ContestDetail | null>(null)
const edition = ref<EditionDetail | null>(null)
const serverConfig = ref<EditionWorkPolicyConfig | null>(null)
const materials = ref<EditionWorkMaterial[]>([])
const savedSnapshot = ref('[]')
const materialSaveKey = ref(createReviewIdempotencyKey())

const drawerVisible = ref(false)
const drawerMode = ref<'create' | 'edit'>('create')
const editingIndex = ref(-1)
const editingMaterial = ref<EditionWorkMaterial | null>(null)
const drawerDirty = ref(false)
let drawerTrigger: HTMLElement | null = null

const canUpdate = computed(() => hasPermission('edition:update'))
const canViewRubrics = computed(() => hasPermission('review:rubric:list'))
const frozen = computed(() => Boolean(serverConfig.value?.material_frozen_at))
const readOnly = computed(() => !canUpdate.value || frozen.value)
const sortedMaterials = computed(() =>
  [...materials.value].sort((left, right) => left.sort_no - right.sort_no),
)
const usedNames = computed(() => materials.value
  .filter((item) => !editingMaterial.value
    || !editingMaterial.value.id
    || item.id !== editingMaterial.value.id)
  .map((item) => item.material_name))
const usedSorts = computed(() => materials.value
  .filter((item) => !editingMaterial.value
    || !editingMaterial.value.id
    || item.id !== editingMaterial.value.id)
  .map((item) => item.sort_no))
const dirty = computed(() => serializeMaterials(sortedMaterials.value) !== savedSnapshot.value)
const hasUnsavedChanges = computed(() =>
  dirty.value || (drawerVisible.value && drawerDirty.value))
const stateLabel = computed(() =>
  frozen.value ? '已冻结' : !canUpdate.value ? '只读' : dirty.value ? '有未保存修改' : '已保存')
const stateTone = computed<'success' | 'warning' | 'info'>(() =>
  frozen.value ? 'warning' : !canUpdate.value ? 'info' : dirty.value ? 'warning' : 'success')
onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  await ensureCurrentMenus().catch(() => undefined)
  await loadPage()
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
})

async function confirmLeave(): Promise<boolean> {
  if (saving.value) {
    ElMessage.warning('材料配置正在保存，请等待保存完成后再离开')
    return false
  }
  if (!hasUnsavedChanges.value) return true
  try {
    await ElMessageBox.confirm(
      '当前材料配置有未保存修改，离开后这些修改会丢失。是否继续？',
      '离开作品材料配置',
      {
        type: 'warning',
        confirmButtonText: '仍然离开',
        cancelButtonText: '继续编辑',
      },
    )
    return true
  } catch {
    return false
  }
}

onBeforeRouteLeave(confirmLeave)
onBeforeRouteUpdate(async (to, from) => {
  if (from.query.tab !== 'materials' || to.query.tab === 'materials') return true
  return confirmLeave()
})

async function loadPage(): Promise<void> {
  if (!contestId.value || !editionId.value) {
    loadError.value = '缺少竞赛或届次标识'
    loading.value = false
    loaded.value = true
    return
  }
  loading.value = true
  loadError.value = ''
  saveError.value = ''
  conflict.value = false
  forbidden.value = false
  try {
    const [contestData, editionData, policy] = await Promise.all([
      getContest(contestId.value),
      getContestEdition(editionId.value),
      getEditionWorkPolicyConfig(editionId.value),
    ])
    contest.value = contestData
    edition.value = editionData
    applyServerConfig(policy)
    loaded.value = true
  } catch (error) {
    if (error instanceof ApiError && error.status === 403) {
      forbidden.value = true
    } else {
      loadError.value = getReviewConfigErrorMessage(error, '作品材料配置加载失败')
    }
  } finally {
    loading.value = false
    loaded.value = true
  }
}

function applyServerConfig(policy: EditionWorkPolicyConfig): void {
  serverConfig.value = policy
  materials.value = policy.materials.map(cloneMaterial).sort(sortMaterial)
  savedSnapshot.value = serializeMaterials(materials.value)
  materialSaveKey.value = createReviewIdempotencyKey()
}

function rememberDrawerTrigger(): void {
  drawerTrigger = document.activeElement instanceof HTMLElement
    ? document.activeElement
    : null
}

function openCreate(): void {
  if (readOnly.value || saving.value || materials.value.length >= 20) return
  rememberDrawerTrigger()
  drawerMode.value = 'create'
  editingIndex.value = -1
  editingMaterial.value = {
    id: '',
    material_name: '',
    material_type: 'FILE',
    material_mode: 'OPTIONAL',
    visibility: 'BLIND_REVIEW',
    sort_no: nextAvailableSort(),
    allowed_extensions: 'pdf,doc,docx',
    max_file_size_bytes: 50 * 1024 * 1024,
    max_length: 500,
  }
  drawerVisible.value = true
}

function openEdit(index: number): void {
  if (readOnly.value || saving.value) return
  rememberDrawerTrigger()
  drawerMode.value = 'edit'
  editingIndex.value = index
  editingMaterial.value = cloneMaterial(sortedMaterials.value[index])
  drawerVisible.value = true
}

function applyMaterial(material: EditionWorkMaterial): void {
  if (editingIndex.value >= 0) {
    const current = sortedMaterials.value[editingIndex.value]
    const actualIndex = materials.value.findIndex((item) =>
      item.id ? item.id === current.id : item.material_name === current.material_name)
    if (actualIndex >= 0) materials.value.splice(actualIndex, 1, cloneMaterial(material))
  } else {
    materials.value.push(cloneMaterial(material))
  }
  materials.value.sort(sortMaterial)
  materialSaveKey.value = createReviewIdempotencyKey()
  saveError.value = ''
  conflict.value = false
}

async function removeMaterial(index: number): Promise<void> {
  if (readOnly.value || saving.value) return
  const material = sortedMaterials.value[index]
  try {
    await ElMessageBox.confirm(
      `确认从本地列表删除“${material.material_name}”？删除后仍需点击页面底部“保存材料配置”才会生效。`,
      '删除作品材料',
      {
        type: 'warning',
        confirmButtonText: '删除',
        cancelButtonText: '取消',
      },
    )
  } catch {
    return
  }
  const actualIndex = materials.value.findIndex((item) =>
    item.id ? item.id === material.id : item.material_name === material.material_name)
  if (actualIndex >= 0) materials.value.splice(actualIndex, 1)
  materialSaveKey.value = createReviewIdempotencyKey()
  saveError.value = ''
  conflict.value = false
}

function discardChanges(): void {
  if (!serverConfig.value || saving.value) return
  materials.value = serverConfig.value.materials.map(cloneMaterial).sort(sortMaterial)
  savedSnapshot.value = serializeMaterials(materials.value)
  materialSaveKey.value = createReviewIdempotencyKey()
  saveError.value = ''
  conflict.value = false
}

async function saveMaterials(): Promise<void> {
  if (!serverConfig.value || readOnly.value || saving.value || !dirty.value) return
  saving.value = true
  saveError.value = ''
  conflict.value = false
  try {
    const result = await saveEditionWorkPolicyConfig(
      editionId.value,
      {
        material_version: serverConfig.value.material_version,
        materials: sortedMaterials.value.map(toSaveItem),
      },
      materialSaveKey.value,
    )
    applyServerConfig(result)
    ElMessage.success('作品材料配置已保存')
  } catch (error) {
    saveError.value = getReviewConfigErrorMessage(error, '作品材料配置保存失败')
    conflict.value = error instanceof ApiError
      && (error.status === 409 || error.code === 20001)
  } finally {
    saving.value = false
  }
}

function restoreDrawerFocus(): void {
  drawerDirty.value = false
  void nextTick(() => {
    drawerTrigger?.focus()
    drawerTrigger = null
  })
}

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (!hasUnsavedChanges.value && !saving.value) return
  event.preventDefault()
  event.returnValue = ''
}

function goBack(): void {
  void router.push({
    name: 'admin-contest-editions',
    params: { contestId: contestId.value },
  })
}

function nextAvailableSort(): number {
  const used = new Set(materials.value.map((item) => item.sort_no))
  for (let value = 1; value <= 20; value += 1) {
    if (!used.has(value)) return value
  }
  return 20
}

function toSaveItem(material: EditionWorkMaterial): WorkMaterialSaveItem {
  const value: WorkMaterialSaveItem = {
    material_name: material.material_name,
    material_type: material.material_type,
    material_mode: material.material_mode,
    visibility: material.visibility,
    sort_no: material.sort_no,
  }
  if (material.material_type === 'FILE') {
    value.allowed_extensions = material.allowed_extensions ?? 'pdf,doc,docx'
    value.max_file_size_bytes = material.max_file_size_bytes ?? 50 * 1024 * 1024
  } else {
    value.max_length = material.max_length ?? 500
  }
  return value
}

function cloneMaterial(material: EditionWorkMaterial): EditionWorkMaterial {
  return { ...material }
}

function sortMaterial(left: EditionWorkMaterial, right: EditionWorkMaterial): number {
  return left.sort_no - right.sort_no || left.material_name.localeCompare(right.material_name)
}

function materialRowKey(material: EditionWorkMaterial): string {
  return material.id || `${material.material_name}-${material.sort_no}`
}

function serializeMaterials(items: EditionWorkMaterial[]): string {
  return JSON.stringify(items.map(toSaveItem))
}

function modeLabel(mode: WorkMaterialMode): string {
  return WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === mode)?.label ?? mode
}

function modeTone(mode: WorkMaterialMode): 'success' | 'warning' | 'info' {
  if (mode === 'REQUIRED') return 'success'
  if (mode === 'OPTIONAL') return 'warning'
  return 'info'
}

function visibilityLabel(visibility: WorkMaterialVisibility): string {
  return WORK_MATERIAL_VISIBILITY_OPTIONS.find((item) => item.value === visibility)?.label
    ?? visibility
}

function typeLabel(type: WorkMaterialType): string {
  return type === 'FILE' ? '文件' : '链接'
}

function detailText(material: EditionWorkMaterial): string {
  if (material.material_type === 'URL') {
    return `最长 ${material.max_length ?? 500} 个字符`
  }
  const extensions = material.allowed_extensions ?? 'pdf,doc,docx'
  const size = material.max_file_size_bytes
    ? Math.max(1, Math.round(material.max_file_size_bytes / 1024 / 1024))
    : 50
  return `${extensions} · 单文件 ${size} MiB`
}

function routeParam(name: 'contestId' | 'editionId'): string {
  const value = route.params[name]
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
}
</script>

<template>
  <div class="materials-page" :class="{ 'is-embedded': embedded }">
    <EditionWorkspaceHeader
      v-if="!embedded"
      class="page-width"
      :contest-name="contest?.contest_name || '当前竞赛'"
      :edition-name="edition?.edition_name || '当前届次'"
      :year="edition?.year"
      :status-label="stateLabel"
      :status-tone="stateTone"
      @back="goBack"
    />

    <EditionWorkspaceTabs
      v-if="!embedded"
      class="page-width"
      :contest-id="contestId"
      :edition-id="editionId"
      active="materials"
      :show-materials="canUpdate"
      :show-rubrics="canViewRubrics"
    />

    <el-alert
      v-if="frozen"
      class="page-width"
      type="warning"
      show-icon
      :closable="false"
      title="作品材料配置已冻结"
      description="已有作品快照使用当前配置。为避免历史材料定义漂移，本页只能查看。"
    />
    <el-alert
      v-else-if="loaded && !canUpdate"
      class="page-width"
      type="info"
      show-icon
      :closable="false"
      title="当前账号没有材料编辑权限"
      description="可以查看配置；真实授权仍由后端 edition:update 校验。"
    />
    <el-alert
      v-if="saveError"
      class="page-width"
      type="error"
      show-icon
      :closable="false"
      :title="saveError"
    >
      <template v-if="conflict">
        <el-button link type="primary" @click="loadPage">重新加载最新配置</el-button>
      </template>
    </el-alert>

    <el-card class="page-width result-card" shadow="never">
      <div class="toolbar">
        <div>
          <h2>动态材料列表</h2>
          <p>支持 0～20 项。单项编辑先应用到本页，再统一保存完整配置。</p>
        </div>
        <div class="toolbar__actions">
          <StatusTag :label="`${materials.length} / 20 项`" tone="info" />
          <el-button
            v-if="!readOnly"
            type="primary"
            :disabled="saving || materials.length >= 20"
            @click="openCreate"
          >
            新增材料
          </el-button>
        </div>
      </div>

      <PageState
        v-if="loading && !loaded"
        state="loading"
        title="正在加载作品材料配置"
      />
      <PageState
        v-else-if="forbidden"
        state="forbidden"
        title="无权查看作品材料"
        description="当前账号或数据范围不允许管理该届次的材料配置。"
      />
      <PageState
        v-else-if="loadError"
        state="error"
        title="作品材料配置加载失败"
        :description="loadError"
        @retry="loadPage"
      />
      <PageState
        v-else-if="sortedMaterials.length === 0"
        state="empty"
        title="尚未配置作品材料"
        description="当前届次允许 0 项材料。如需学生提交作品，请至少添加一项材料。"
      >
        <template #actions>
          <el-button v-if="!readOnly" type="primary" @click="openCreate">添加第一项材料</el-button>
        </template>
      </PageState>
      <template v-else>
        <div class="table-wrap desktop-material-table">
          <el-table
          v-loading="saving"
          :data="sortedMaterials"
          :row-key="materialRowKey"
          border
          :aria-busy="saving"
        >
          <el-table-column prop="material_name" label="材料名称" min-width="160" />
          <el-table-column label="类型" width="80">
            <template #default="{ row }">
              <StatusTag :label="typeLabel(row.material_type)" tone="info" effect="plain" />
            </template>
          </el-table-column>
          <el-table-column label="提交要求" width="90">
            <template #default="{ row }">
              <StatusTag
                :label="modeLabel(row.material_mode)"
                :tone="modeTone(row.material_mode)"
              />
            </template>
          </el-table-column>
          <el-table-column label="评委可见范围" min-width="120">
            <template #default="{ row }">
              {{ visibilityLabel(row.visibility) }}
            </template>
          </el-table-column>
          <el-table-column label="格式与上限" min-width="190">
            <template #default="{ row }">
              <span class="detail-text">{{ detailText(row) }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="sort_no" label="排序" width="64" />
          <el-table-column label="配置状态" width="100">
            <template #default>
              <StatusTag :label="stateLabel" :tone="stateTone" />
            </template>
          </el-table-column>
          <el-table-column v-if="!readOnly" label="操作" width="130" fixed="right">
            <template #default="{ $index }">
              <el-button link type="primary" @click="openEdit($index)">编辑</el-button>
              <el-button link type="danger" @click="removeMaterial($index)">删除</el-button>
            </template>
          </el-table-column>
          </el-table>
        </div>
        <ul class="mobile-material-list" aria-label="作品材料列表">
        <li v-for="(material, index) in sortedMaterials" :key="materialRowKey(material)" class="mobile-material-card">
          <div class="mobile-material-card__heading">
            <strong>{{ material.material_name }}</strong>
            <StatusTag :label="typeLabel(material.material_type)" tone="info" effect="plain" />
          </div>
          <dl>
            <div><dt>要求</dt><dd>{{ modeLabel(material.material_mode) }}</dd></div>
            <div><dt>可见范围</dt><dd>{{ visibilityLabel(material.visibility) }}</dd></div>
            <div><dt>排序</dt><dd>{{ material.sort_no }}</dd></div>
            <div><dt>格式与上限</dt><dd>{{ detailText(material) }}</dd></div>
          </dl>
          <div v-if="!readOnly" class="mobile-material-card__actions">
            <el-button
              type="primary"
              plain
              @click="openEdit(index)"
            >
              编辑
            </el-button>
            <el-button
              type="danger"
              plain
              @click="removeMaterial(index)"
            >
              删除
            </el-button>
          </div>
        </li>
        </ul>
      </template>
    </el-card>

    <div v-if="!readOnly && loaded && !forbidden && !loadError" class="page-width save-bar">
      <div>
        <strong>{{ dirty ? '存在未保存修改' : '材料配置已同步' }}</strong>
        <span>页面底部一次性提交完整材料数组和 material_version。</span>
      </div>
      <div class="save-bar__actions">
        <el-button :disabled="saving || !dirty" @click="discardChanges">放弃修改</el-button>
        <el-button
          type="primary"
          :loading="saving"
          :disabled="saving || !dirty"
          @click="saveMaterials"
        >
          保存材料配置
        </el-button>
      </div>
    </div>

    <MaterialEditorDrawer
      v-model="drawerVisible"
      :mode="drawerMode"
      :initial="editingMaterial"
      :used-names="usedNames"
      :used-sorts="usedSorts"
      @apply="applyMaterial"
      @dirty-change="drawerDirty = $event"
      @closed="restoreDrawerFocus"
    />
  </div>
</template>

<style scoped>
.materials-page {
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

.materials-page.is-embedded {
  gap: var(--space-4);
  padding: 0;
}

.materials-page.is-embedded .page-width {
  max-width: none;
  margin-inline: 0;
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

.toolbar__actions,
.save-bar__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.table-wrap {
  max-width: 100%;
  overflow-x: auto;
}

.table-wrap :deep(.el-table) {
  min-width: 920px;
}

.detail-text {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.mobile-material-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-material-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-material-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-material-card__heading strong {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-material-card dl {
  display: grid;
  gap: var(--space-2);
  margin: 0;
}

.mobile-material-card dl > div {
  display: grid;
  grid-template-columns: 78px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-material-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-material-card dd {
  min-width: 0;
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.mobile-material-card__actions {
  display: flex;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-border-light);
}

.mobile-material-card__actions .el-button {
  flex: 1 1 0;
}

.save-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.save-bar > div:first-child {
  display: grid;
  gap: var(--space-1);
}

.save-bar strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.save-bar span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

@media (max-width: 640px) {
  .materials-page {
    padding: var(--space-3);
  }

  .materials-page.is-embedded {
    padding: 0;
  }

  .toolbar,
  .save-bar {
    align-items: stretch;
    flex-direction: column;
  }

  .toolbar__actions,
  .save-bar__actions {
    justify-content: flex-start;
  }

  .save-bar__actions .el-button {
    flex: 1 1 0;
  }

  .desktop-material-table {
    display: none;
  }

  .mobile-material-list {
    display: grid;
  }
}
</style>
