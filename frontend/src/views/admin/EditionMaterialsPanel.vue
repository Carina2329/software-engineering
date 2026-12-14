<script setup lang="ts">
defineOptions({ name: 'EditionMaterialsPanel' })

import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ApiError } from '../../api/request'
import {
  createReviewIdempotencyKey,
  getEditionWorkPolicyConfig,
  getReviewConfigErrorMessage,
  saveEditionWorkPolicyConfig,
} from '../../api/review'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import MaterialEditorDrawer from '../../components/review/MaterialEditorDrawer.vue'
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

const props = defineProps<{
  editionId: string
  canUpdate: boolean
}>()

const emit = defineEmits<{
  'dirty-change': [value: boolean]
  'saving-change': [value: boolean]
}>()

const loading = ref(true)
const loaded = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const saveError = ref('')
const conflict = ref(false)
const saving = ref(false)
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

const canUpdate = computed(() => props.canUpdate)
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
  frozen.value ? '已冻结' : !canUpdate.value ? '只读' : '可编辑')
const stateTone = computed<'success' | 'warning' | 'info'>(() =>
  frozen.value ? 'warning' : !canUpdate.value ? 'info' : 'success')
onMounted(loadPage)
onBeforeUnmount(() => {
  emit('dirty-change', false)
  emit('saving-change', false)
})

watch(
  [hasUnsavedChanges, saving],
  ([dirtyValue, savingValue]) => {
    emit('dirty-change', dirtyValue)
    emit('saving-change', savingValue)
  },
  { immediate: true },
)

async function loadPage(): Promise<void> {
  if (!props.editionId) {
    loadError.value = '未找到要编辑的届次，请返回届次列表后重新进入。'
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
    const policy = await getEditionWorkPolicyConfig(props.editionId)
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
      props.editionId,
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

</script>

<template>
  <div class="materials-panel">
    <el-alert
      v-if="frozen"
      type="warning"
      show-icon
      :closable="false"
      title="作品材料配置已冻结"
      description="已有作品使用当前材料要求，为避免影响已提交内容，现在只能查看；如需纠正，请联系平台管理员。"
    />
    <el-alert
      v-else-if="loaded && !canUpdate"
      type="info"
      show-icon
      :closable="false"
      title="当前账号没有材料编辑权限"
      description="可以查看材料要求；如需修改，请联系赛事管理员开通配置权限。"
    />
    <el-alert
      v-if="saveError"
      type="error"
      show-icon
      :closable="false"
      :title="saveError"
      description="当前修改仍保留在页面中，请根据提示处理后重试。"
    >
      <template v-if="conflict">
        <el-button link type="primary" @click="loadPage">重新加载最新配置</el-button>
      </template>
    </el-alert>

    <div v-loading="saving" class="material-content" :aria-busy="saving">
      <div class="toolbar">
        <div>
          <h2>材料清单</h2>
          <p>最多配置 20 项。单项修改后，请在本页底部统一保存。</p>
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
    </div>

    <div v-if="!readOnly && loaded && !forbidden && !loadError" class="save-bar">
      <div>
        <strong>{{ dirty ? '材料要求尚未保存' : '材料要求已保存' }}</strong>
        <span>{{ dirty ? '保存后，学生将按最新要求提交作品。' : '当前材料要求已生效。' }}</span>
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
.materials-panel {
  display: grid;
  min-width: 0;
  gap: var(--space-4);
  padding: 0;
}

.material-content {
  min-width: 0;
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

@media (max-width: 900px) {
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
