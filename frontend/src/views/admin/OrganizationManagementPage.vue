<script setup lang="ts">
/**
 * 组织主档管理页：按编码/名称、类型、省份查询组织，支持新建、编辑名称/省份/启用状态，并打开范围授权抽屉。
 *
 * 【权限】canCreate/canUpdate 来自菜单按钮权限，只控制界面入口；后端 EP-089 还要求 global 数据范围，
 * 因此组织范围管理员即使看到按钮也可能收到 DATA_FORBIDDEN。canAssignRole 控制是否显示范围分配入口。
 *
 * 【表单与并发】createForm/editForm 是独立对话框草稿，提交前用 Element Plus 规则校验；服务器返回的
 * 字段级错误映射到 createFieldErrors/editFieldErrors，网络/冲突错误进 formError。编辑提交携带 reading
 * version，若别人已修改则后端乐观锁冲突，页面提示刷新而不是覆盖。保存中 saving 阻止重复提交。
 *
 * 【可访问性】对话框记录触发按钮 lastDialogTrigger，关闭后把焦点还回；Tab 在可见对话框内循环，
 * 防止键盘焦点跑到被遮罩的背景。这只是交互质量，不改变后端数据范围。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { createOrganization, listOrganizations, updateOrganization } from '../../api/organization'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { getUserFacingError } from '../../utils/userFacingError'
import { CHINA_PROVINCE_OPTIONS, provinceLabel } from '../../utils/chinaProvinces'
import ScopeAssignmentDrawer from '../../components/admin/ScopeAssignmentDrawer.vue'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import { ORGANIZATION_STATUS_LABELS, ORGANIZATION_TYPE_OPTIONS } from '../../types/organization'
import type { OrganizationItem, OrganizationListQuery, OrganizationStatus, OrganizationType } from '../../types/organization'

const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
// 前端权限只决定按钮可见性；真正的“必须 global 范围”仍由组织服务端强制校验。
const canCreate = computed(() => hasPermission('organization:create'))
const canUpdate = computed(() => hasPermission('organization:update'))
const canAssignRole = computed(() => hasPermission('organization:role:assign'))

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const formError = ref('')
const saving = ref(false)
const organizations = ref<OrganizationItem[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(20)
const createVisible = ref(false)
const editVisible = ref(false)
const scopeVisible = ref(false)
const editing = ref<OrganizationItem | null>(null)
const createFormRef = ref<FormInstance>()
const editFormRef = ref<FormInstance>()
const lastDialogTrigger = ref<HTMLElement | null>(null)
const createFieldErrors = reactive({ org_code: '', org_name: '', province_code: '' })
const editFieldErrors = reactive({ org_name: '', province_code: '' })

const filters = reactive<{ org_type: OrganizationType | ''; province_code: string; keyword: string }>({
  org_type: '',
  province_code: '',
  keyword: '',
})

const createForm = reactive({
  org_code: '',
  org_name: '',
  org_type: 'SCHOOL' as OrganizationType,
  province_code: '',
})

const editForm = reactive({
  org_name: '',
  province_code: '',
  status: 1 as OrganizationStatus,
  version: 0,
})

const typeLabel = (value: OrganizationType): string =>
  ORGANIZATION_TYPE_OPTIONS.find((option) => option.value === value)?.label ?? value

const requiresProvince = (type: OrganizationType): boolean =>
  type === 'SCHOOL' || type === 'PROVINCE_ORGANIZER'

const createRules = computed<FormRules>(() => ({
  org_code: [{ required: true, message: '请输入组织编码', trigger: 'blur' }],
  org_name: [{ required: true, message: '请输入组织名称', trigger: 'blur' }],
  org_type: [{ required: true, message: '请选择组织类型', trigger: 'change' }],
  province_code: [{
    validator: (_rule, value, callback) => {
      if (requiresProvince(createForm.org_type) && !String(value ?? '').trim()) {
        callback(new Error('学校和省级主办方必须选择省份'))
        return
      }
      callback()
    },
    trigger: ['blur', 'change'],
  }],
}))

const editRules = computed<FormRules>(() => ({
  org_name: [{ required: true, message: '请输入组织名称', trigger: 'blur' }],
  province_code: [{
    validator: (_rule, value, callback) => {
      if (editing.value && requiresProvince(editing.value.org_type) && !String(value ?? '').trim()) {
        callback(new Error('学校和省级主办方必须选择省份'))
        return
      }
      callback()
    },
    trigger: ['blur', 'change'],
  }],
}))

const initialLoading = computed(() => loading.value && !loaded.value)

const statusTone = (status: OrganizationStatus): 'success' | 'info' =>
  status === 1 ? 'success' : 'info'

function clearCreateFieldErrors(): void {
  createFieldErrors.org_code = ''
  createFieldErrors.org_name = ''
  createFieldErrors.province_code = ''
}

function clearEditFieldErrors(): void {
  editFieldErrors.org_name = ''
  editFieldErrors.province_code = ''
}

/** 把创建失败的后端提示定位到具体字段（编码/名称/省份）；无法归类的错误由调用方显示为表单总错误。 */
function mapCreateError(message: string): void {
  if (message.includes('编码') || message.toLowerCase().includes('code')) {
    createFieldErrors.org_code = message
  } else if (message.includes('名称')) {
    createFieldErrors.org_name = message
  } else if (message.includes('省份')) {
    createFieldErrors.province_code = message
  } else {
    formError.value = message
  }
}

/** 把编辑失败映射到名称/省份字段，其余（版本冲突、无权限）作为对话框级错误展示。 */
function mapEditError(message: string): void {
  if (message.includes('名称')) {
    editFieldErrors.org_name = message
  } else if (message.includes('省份')) {
    editFieldErrors.province_code = message
  } else {
    formError.value = message
  }
}
const loadOrganizations = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const query: OrganizationListQuery = { page: page.value, size: size.value }
    if (filters.org_type) query.org_type = filters.org_type
    if (filters.province_code.trim()) query.province_code = filters.province_code.trim()
    if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
    const data = await listOrganizations(query)
    organizations.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    loadError.value = getUserFacingError(error, '组织列表加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const handleSearch = (): void => {
  if (loading.value) return
  page.value = 1
  void loadOrganizations()
}

const handleReset = (): void => {
  if (loading.value) return
  filters.org_type = ''
  filters.province_code = ''
  filters.keyword = ''
  page.value = 1
  void loadOrganizations()
}

const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadOrganizations()
}

function rememberDialogTrigger(): void {
  lastDialogTrigger.value =
    document.activeElement instanceof HTMLElement ? document.activeElement : null
}

const openCreate = (): void => {
  if (saving.value) return
  rememberDialogTrigger()
  formError.value = ''
  clearCreateFieldErrors()
  createForm.org_code = ''
  createForm.org_name = ''
  createForm.org_type = 'SCHOOL'
  createForm.province_code = ''
  createVisible.value = true
  void nextTick(() => createFormRef.value?.clearValidate())
}

const handleCreate = async (): Promise<void> => {
  if (saving.value) return
  formError.value = ''
  clearCreateFieldErrors()
  const valid = await createFormRef.value?.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    await createOrganization({
      org_code: createForm.org_code.trim(),
      org_name: createForm.org_name.trim(),
      org_type: createForm.org_type,
      province_code: requiresProvince(createForm.org_type) ? createForm.province_code.trim() : null,
    })
    createVisible.value = false
    ElMessage.success('组织已创建')
    await loadOrganizations()
  } catch (error) {
    mapCreateError(getUserFacingError(error, '创建组织失败，请稍后重试'))
  } finally {
    saving.value = false
  }
}

const openEdit = (row: OrganizationItem): void => {
  if (saving.value) return
  rememberDialogTrigger()
  formError.value = ''
  clearEditFieldErrors()
  editing.value = row
  editForm.org_name = row.org_name
  editForm.province_code = row.province_code ?? ''
  editForm.status = row.status
  editForm.version = row.version
  editVisible.value = true
  void nextTick(() => editFormRef.value?.clearValidate())
}

const handleEdit = async (): Promise<void> => {
  if (!editing.value || saving.value) return
  formError.value = ''
  clearEditFieldErrors()
  const valid = await editFormRef.value?.validate().catch(() => false)
  if (!valid) return

  saving.value = true
  try {
    const result = await updateOrganization(editing.value.id, {
      org_name: editForm.org_name.trim(),
      province_code: requiresProvince(editing.value.org_type) ? editForm.province_code.trim() : null,
      status: editForm.status,
      version: editForm.version,
    })
    const row = organizations.value.find((item) => item.id === editing.value?.id)
    if (row) {
      row.org_name = editForm.org_name.trim()
      row.province_code = requiresProvince(editing.value.org_type) ? editForm.province_code.trim() : null
      row.status = editForm.status
      row.version = result.version
    }
    editVisible.value = false
    ElMessage.success('组织已更新')
  } catch (error) {
    mapEditError(getUserFacingError(error, '更新组织失败，请稍后重试'))
  } finally {
    saving.value = false
  }
}

/** 对话框完全关闭动画结束后恢复焦点到打开它的按钮，保证键盘/读屏用户不丢失位置。 */
function handleDialogClosed(): void {
  formError.value = ''
  clearCreateFieldErrors()
  clearEditFieldErrors()
  void nextTick(() => {
    lastDialogTrigger.value?.focus()
    lastDialogTrigger.value = null
  })
}
function visibleDialog(): HTMLElement | null {
  return Array.from(document.querySelectorAll<HTMLElement>('.el-dialog'))
    .find((element) => element.offsetParent !== null) ?? null
}

function dialogFocusables(dialog: HTMLElement): HTMLElement[] {
  return Array.from(dialog.querySelectorAll<HTMLElement>(
    'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])',
  )).filter((element) => element.offsetParent !== null)
}

function focusFirstDialogControl(): void {
  void nextTick(() => {
    const dialog = visibleDialog()
    if (!dialog) return
    const body = dialog.querySelector<HTMLElement>('.el-dialog__body')
    const first = body?.querySelector<HTMLElement>(
      'input:not([disabled]), textarea:not([disabled]), select:not([disabled]), .el-select__wrapper[tabindex], button:not([disabled])',
    ) ?? (body ? dialogFocusables(body)[0] : dialogFocusables(dialog)[0])
    ;(first ?? dialog).focus()
  })
}
function handleCreateOpened(): void {
  createFormRef.value?.clearValidate()
  focusFirstDialogControl()
}

function handleEditOpened(): void {
  editFormRef.value?.clearValidate()
  focusFirstDialogControl()
}
/** 拦截 Tab/Shift+Tab 在对话框内循环，临时把焦点锁在当前可见的弹层中。 */
function handleDialogTab(event: KeyboardEvent): void {
  if (event.key !== 'Tab') return
  const dialog = visibleDialog()
  if (!dialog) return
  const focusable = dialogFocusables(dialog)
  if (focusable.length === 0) {
    event.preventDefault()
    return
  }
  const first = focusable[0]
  const last = focusable[focusable.length - 1]
  const active = document.activeElement as HTMLElement | null
  if (event.shiftKey) {
    if (!active || active === first || !dialog.contains(active)) {
      event.preventDefault()
      last.focus()
    }
    return
  }
  if (active === last || !dialog.contains(active)) {
    event.preventDefault()
    first.focus()
  }
}

onMounted(() => {
  window.addEventListener('keydown', handleDialogTab)
  void loadOrganizations()
  void ensureCurrentMenus().catch(() => undefined)
})

onBeforeUnmount(() => {
  window.removeEventListener('keydown', handleDialogTab)
})
</script>

<template>
  <AdminListPage
    title="组织列表"
    subtitle="管理学校、主办方和平台组织。"
  >
    <template #actions>
      <el-button v-if="canAssignRole" plain @click="scopeVisible = true">范围授权</el-button>
      <el-button v-if="canCreate" type="primary" @click="openCreate">创建组织</el-button>
    </template>

    <template #filters>
      <FilterPanel
        embedded
        aria-label="组织列表筛选"
        :loading="loading"
        :disabled="loading"
      >
        <template #actions>
          <el-button type="primary" :disabled="loading" @click="handleSearch">查询</el-button>
          <el-button :disabled="loading" @click="handleReset">重置</el-button>
        </template>
        <el-form :inline="true" class="filter-form" @submit.prevent>
          <el-form-item label="组织类型">
            <el-select v-model="filters.org_type" placeholder="全部" clearable class="filter-select">
              <el-option
                v-for="option in ORGANIZATION_TYPE_OPTIONS"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="省份">
            <el-select
              v-model="filters.province_code"
              placeholder="全部省份"
              clearable
              filterable
              class="province-select"
            >
              <el-option
                v-for="province in CHINA_PROVINCE_OPTIONS"
                :key="province.value"
                :label="province.label"
                :value="province.value"
              />
            </el-select>
          </el-form-item>
          <el-form-item label="关键字">
            <el-input
              v-model="filters.keyword"
              placeholder="组织名称或编码"
              clearable
              @keyup.enter="handleSearch"
            />
          </el-form-item>
        </el-form>
      </FilterPanel>
    </template>

    <PageState v-if="initialLoading" state="loading" title="正在加载组织列表" />
    <PageState
      v-else-if="loadError"
      state="error"
      title="组织列表加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="organizations.length === 0"
      state="empty"
      title="暂无组织数据"
      description="当前筛选条件下没有匹配组织，可以清空筛选后重试。"
    >
      <template #actions>
        <el-button :disabled="loading" @click="handleReset">清空筛选</el-button>
      </template>
    </PageState>
    <template v-else>
      <div class="desktop-table table-wrap">
        <el-table v-loading="loading" :data="organizations" border row-key="id">
          <el-table-column prop="org_name" label="组织名称" min-width="150" />
          <el-table-column prop="org_code" label="组织编码" min-width="130" />
          <el-table-column label="类型" min-width="110">
            <template #default="{ row }">
              <el-tag effect="plain">{{ typeLabel(row.org_type) }}</el-tag>
            </template>
          </el-table-column>
          <el-table-column label="所属省份" min-width="110">
            <template #default="{ row }">{{ provinceLabel(row.province_code) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="72">
            <template #default="{ row }">
              <StatusTag
                :label="ORGANIZATION_STATUS_LABELS[row.status as OrganizationStatus]"
                :tone="statusTone(row.status as OrganizationStatus)"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="86" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">
                编辑
              </el-button>
              <span v-else class="readonly-text">只读</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-card-list" aria-label="组织列表">
        <li v-for="row in organizations" :key="row.id" class="mobile-card">
          <div class="mobile-card__heading">
            <div>
              <strong>{{ row.org_name }}</strong>
              <span>{{ row.org_code }}</span>
            </div>
            <StatusTag
              :label="ORGANIZATION_STATUS_LABELS[row.status as OrganizationStatus]"
              :tone="statusTone(row.status as OrganizationStatus)"
            />
          </div>
          <dl>
            <div><dt>类型</dt><dd>{{ typeLabel(row.org_type) }}</dd></div>
            <div><dt>所属省份</dt><dd>{{ provinceLabel(row.province_code) }}</dd></div>
          </dl>
          <div v-if="canUpdate" class="mobile-card__actions">
            <el-button type="primary" plain @click="openEdit(row)">编辑组织</el-button>
          </div>
          <span v-else class="readonly-text">只读</span>
        </li>
      </ul>
    </template>

    <template v-if="!initialLoading && !loadError && organizations.length > 0" #footer>
      <el-pagination
        v-model:current-page="page"
        v-model:page-size="size"
        :page-sizes="[20, 50, 100]"
        :total="total"
        :disabled="loading"
        layout="total, sizes, prev, pager, next"
        background
        @current-change="loadOrganizations"
        @size-change="handleSearch"
      />
    </template>

        <el-dialog
      v-model="createVisible"
      class="organization-dialog"
      title="创建组织"
      width="min(560px, 94vw)"
      top="6vh"
      destroy-on-close
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      @opened="handleCreateOpened"
      @closed="handleDialogClosed"
    >
      <el-alert v-if="formError" :title="formError" type="error" show-icon :closable="false" class="form-alert" />
      <el-form ref="createFormRef" :model="createForm" :rules="createRules" label-position="top" @submit.prevent>
        <el-form-item label="组织编码" prop="org_code" :error="createFieldErrors.org_code || undefined">
          <el-input v-model="createForm.org_code" maxlength="32" show-word-limit @input="createFieldErrors.org_code = ''" />
        </el-form-item>
        <el-form-item label="组织名称" prop="org_name" :error="createFieldErrors.org_name || undefined">
          <el-input v-model="createForm.org_name" maxlength="128" show-word-limit @input="createFieldErrors.org_name = ''" />
        </el-form-item>
        <el-form-item label="组织类型" prop="org_type">
          <el-select v-model="createForm.org_type" class="full-width">
            <el-option v-for="option in ORGANIZATION_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item
          v-if="requiresProvince(createForm.org_type)"
          label="所属省份"
          prop="province_code"
          :error="createFieldErrors.province_code || undefined"
        >
          <el-select
            v-model="createForm.province_code"
            class="full-width"
            filterable
            placeholder="请选择省份"
            @change="createFieldErrors.province_code = ''"
          >
            <el-option
              v-for="province in CHINA_PROVINCE_OPTIONS"
              :key="province.value"
              :label="province.label"
              :value="province.value"
            />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="saving" @click="handleCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="editVisible"
      class="organization-dialog"
      title="编辑组织"
      width="min(560px, 94vw)"
      top="6vh"
      destroy-on-close
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      @opened="handleEditOpened"
      @closed="handleDialogClosed"
    >
      <el-alert v-if="formError" :title="formError" type="error" show-icon :closable="false" class="form-alert" />
      <el-form ref="editFormRef" :model="editForm" :rules="editRules" label-position="top" @submit.prevent>
        <el-form-item label="组织编码"><span class="readonly-value">{{ editing?.org_code }}</span></el-form-item>
        <el-form-item label="组织类型"><span class="readonly-value">{{ editing ? typeLabel(editing.org_type) : '-' }}</span></el-form-item>
        <el-form-item label="组织名称" prop="org_name" :error="editFieldErrors.org_name || undefined">
          <el-input v-model="editForm.org_name" maxlength="128" show-word-limit @input="editFieldErrors.org_name = ''" />
        </el-form-item>
        <el-form-item
          v-if="editing && requiresProvince(editing.org_type)"
          label="所属省份"
          prop="province_code"
          :error="editFieldErrors.province_code || undefined"
        >
          <el-select
            v-model="editForm.province_code"
            class="full-width"
            filterable
            placeholder="请选择省份"
            @change="editFieldErrors.province_code = ''"
          >
            <el-option
              v-for="province in CHINA_PROVINCE_OPTIONS"
              :key="province.value"
              :label="province.label"
              :value="province.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="editForm.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="停用" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="saving" @click="handleEdit">保存</el-button>
      </template>
    </el-dialog>
    <ScopeAssignmentDrawer v-model="scopeVisible" @saved="loadOrganizations" />
  </AdminListPage>
</template>

<style scoped>
.filter-form { width: 100%; min-width: 0; margin: 0; }
.filter-select { width: 150px; }
.province-select { width: 180px; }
.table-wrap { max-width: 100%; overflow-x: auto; }
.table-wrap :deep(.el-table) { min-width: 660px; }
.table-wrap :deep(.el-table .el-button.is-link) { min-width: 44px; min-height: 44px; }
.readonly-text { color: var(--color-text-muted); font-size: var(--font-size-xs); }
.readonly-value { color: var(--color-text-secondary); font-size: var(--font-size-sm); }
.full-width { width: 100%; }
.form-alert { margin-bottom: var(--space-4); }
.mobile-card-list { display: none; gap: var(--space-3); padding: 0; margin: 0; list-style: none; }
.mobile-card { display: grid; min-width: 0; gap: var(--space-3); padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-surface); }
.mobile-card__heading { display: flex; min-width: 0; align-items: flex-start; justify-content: space-between; gap: var(--space-3); }
.mobile-card__heading > div { display: grid; min-width: 0; gap: var(--space-1); }
.mobile-card__heading strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.mobile-card__heading span { color: var(--color-text-muted); font-size: var(--font-size-xs); overflow-wrap: anywhere; }
.mobile-card dl { display: grid; gap: var(--space-2); margin: 0; }
.mobile-card dl > div { display: grid; grid-template-columns: 78px minmax(0, 1fr); gap: var(--space-3); }
.mobile-card dt { color: var(--color-text-muted); font-size: var(--font-size-xs); }
.mobile-card dd { min-width: 0; margin: 0; color: var(--color-text-primary); font-size: var(--font-size-sm); overflow-wrap: anywhere; }
.mobile-card__actions { display: flex; gap: var(--space-2); padding-top: var(--space-3); border-top: 1px solid var(--color-border-light); }
.mobile-card__actions .el-button { flex: 1 1 0; }
:deep(.organization-dialog .el-dialog__body) { max-height: calc(100vh - 220px); overflow-y: auto; }
@media (max-width: 900px) {
  .desktop-table { display: none; }
  .mobile-card-list { display: grid; }
}
@media (max-width: 640px) {
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .filter-select, .province-select { width: 100%; }
  .el-pagination { flex-wrap: wrap; justify-content: flex-start; }
  .el-pagination :deep(.el-pagination__sizes) { display: none; }
}
</style>
