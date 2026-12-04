<script setup lang="ts">
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createIdempotencyKey,
  getErrorMessage,
  listRoles,
  listUsers,
  updateUser,
} from '../../api/adminRbac'
import { USER_STATUS_LABELS, USER_TYPE_OPTIONS } from '../../types/rbac'
import type { Role, UserItem, UserListQuery, UserStatusValue } from '../../types/rbac'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import ScopeAssignmentDrawer from '../../components/admin/ScopeAssignmentDrawer.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'

const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const canUpdate = computed(() => hasPermission('system:user:update'))
const canAssignScope = computed(() => hasPermission('organization:role:assign'))
const SCOPED_ROLE_CODES = new Set([
  'SCHOOL_ADMIN',
  'PROVINCE_ADMIN',
  'NATIONAL_ADMIN',
  'EVENT_MANAGER',
])

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const rolesLoading = ref(false)
const rolesError = ref('')
const saving = ref(false)
const users = ref<UserItem[]>([])
const roles = ref<Role[]>([])
const total = ref(0)
const page = ref(1)
const size = ref(10)
const editVisible = ref(false)
const scopeVisible = ref(false)
const editingUser = ref<UserItem | null>(null)
const scopeUser = ref<UserItem | null>(null)
const editFormRef = ref<FormInstance>()
const idempotencyKey = ref('')
const editError = ref('')
const roleError = ref('')
const lastEditTrigger = ref<HTMLElement | null>(null)
const editForm = reactive<{ status: UserStatusValue; role_codes: string[]; version: number }>({
  status: 1,
  role_codes: [],
  version: 0,
})

const filters = reactive<{ username: string; user_type: string; status: number | '' }>({
  username: '',
  user_type: '',
  status: '',
})

const editRules: FormRules = {}
const initialLoading = computed(() => loading.value && !loaded.value)

const userTypeLabel = (value: string): string =>
  USER_TYPE_OPTIONS.find((option) => option.value === value)?.label ?? value

const statusLabel = (value: number): string => USER_STATUS_LABELS[value] ?? '未知'
const statusTone = (value: number): 'success' | 'info' => value === 1 ? 'success' : 'info'

const loadUsers = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    const query: UserListQuery = { page: page.value, size: size.value }
    if (filters.username.trim()) query.username = filters.username.trim()
    if (filters.user_type) query.user_type = filters.user_type
    if (filters.status !== '') query.status = filters.status
    const data = await listUsers(query)
    users.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    loadError.value = getErrorMessage(error, '用户列表加载失败')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const loadRoles = async (): Promise<void> => {
  if (rolesLoading.value) return
  rolesLoading.value = true
  rolesError.value = ''
  try {
    roles.value = await listRoles()
  } catch (error) {
    rolesError.value = getErrorMessage(error, '角色列表加载失败')
  } finally {
    rolesLoading.value = false
  }
}

const handleSearch = (): void => {
  if (loading.value) return
  page.value = 1
  void loadUsers()
}

const handleReset = (): void => {
  if (loading.value) return
  filters.username = ''
  filters.user_type = ''
  filters.status = ''
  page.value = 1
  void loadUsers()
}

const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadUsers()
}

const handlePageChange = (value: number): void => {
  if (loading.value) return
  page.value = value
  void loadUsers()
}

const handleSizeChange = (value: number): void => {
  if (loading.value) return
  size.value = value
  page.value = 1
  void loadUsers()
}

const openEdit = (row: UserItem): void => {
  if (saving.value) return
  lastEditTrigger.value =
    document.activeElement instanceof HTMLElement ? document.activeElement : null
  editError.value = ''
  roleError.value = ''
  editingUser.value = row
  editForm.status = row.status === 1 ? 1 : 0
  editForm.role_codes = row.role_codes.filter((code) => !SCOPED_ROLE_CODES.has(code))
  editForm.version = row.version
  idempotencyKey.value = createIdempotencyKey()
  editVisible.value = true
  void nextTick(() => editFormRef.value?.clearValidate())
}

const openScope = (row: UserItem): void => {
  if (saving.value) return
  scopeUser.value = row
  scopeVisible.value = true
}

const handleSave = async (): Promise<void> => {
  if (!editingUser.value || !editFormRef.value || saving.value) return
  editError.value = ''
  roleError.value = ''
  const valid = await editFormRef.value.validate().catch(() => false)
  if (!valid) return
  saving.value = true
  try {
    const result = await updateUser(
      editingUser.value.id,
      {
        status: editForm.status,
        ...(editForm.role_codes.length > 0
          ? { role_codes: [...editForm.role_codes] }
          : {}),
        version: editForm.version,
      },
      idempotencyKey.value,
    )
    const row = users.value.find((item) => item.id === result.id)
    if (row) {
      row.version = result.version
      row.status = editForm.status
      row.role_codes = Array.from(
        new Set([
          ...row.role_codes.filter((code) => SCOPED_ROLE_CODES.has(code)),
          ...editForm.role_codes,
        ]),
      )
    }
    editVisible.value = false
    ElMessage.success('用户信息已更新')
  } catch (error) {
    const message = getErrorMessage(error, '更新用户失败')
    if (message.includes('角色')) {
      roleError.value = message
    } else {
      editError.value = message
    }
  } finally {
    saving.value = false
  }
}

function focusEditDialog(): void {
  void nextTick(() => {
    const dialog = Array.from(document.querySelectorAll<HTMLElement>('.user-edit-dialog'))
      .find((element) => element.offsetParent !== null)
    const body = dialog?.querySelector<HTMLElement>('.el-dialog__body')
    const first = body?.querySelector<HTMLElement>(
      '.el-switch__input, .el-select__wrapper, input:not([disabled]), button:not([disabled])',
    )
    ;(first ?? dialog)?.focus()
  })
}

function handleEditClosed(): void {
  editError.value = ''
  roleError.value = ''
  void nextTick(() => {
    lastEditTrigger.value?.focus()
    lastEditTrigger.value = null
  })
}

onMounted(() => {
  void loadUsers()
  void loadRoles()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <main class="user-page">
    <PageHeader
      class="user-header"
      eyebrow="Identity & access"
      title="用户管理"
      subtitle="管理账号状态、角色和范围授权；真实权限仍由后端校验。"
    />

    <FilterPanel
      title="筛选条件"
      aria-label="用户管理筛选"
      :loading="loading"
      :disabled="loading"
    >
      <template #actions>
        <el-button type="primary" :disabled="loading" @click="handleSearch">查询</el-button>
        <el-button :disabled="loading" @click="handleReset">重置</el-button>
      </template>
      <el-form :inline="true" class="filter-form" @submit.prevent>
        <el-form-item label="账号">
          <el-input v-model="filters.username" placeholder="请输入账号" clearable @keyup.enter="handleSearch" />
        </el-form-item>
        <el-form-item label="用户类型">
          <el-select v-model="filters.user_type" placeholder="全部" clearable class="filter-select">
            <el-option v-for="option in USER_TYPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
        <el-form-item label="状态">
          <el-select v-model="filters.status" placeholder="全部" clearable class="filter-select">
            <el-option label="启用" :value="1" />
            <el-option label="禁用" :value="0" />
          </el-select>
        </el-form-item>
      </el-form>
    </FilterPanel>

    <el-card class="result-card" shadow="never">
      <PageState v-if="initialLoading" state="loading" title="正在加载用户列表" />
      <PageState
        v-else-if="loadError"
        state="error"
        title="用户列表加载失败"
        :description="loadError"
        @retry="retryLoad"
      />
      <PageState
        v-else-if="users.length === 0"
        state="empty"
        title="暂无用户数据"
        description="当前筛选条件下没有匹配用户。可以清空筛选后重试。"
      >
        <template #actions>
          <el-button :disabled="loading" @click="handleReset">清空筛选</el-button>
        </template>
      </PageState>
      <template v-else>
        <div class="table-wrap">
          <el-table v-loading="loading" :data="users" border row-key="id">
            <el-table-column prop="username" label="账号" min-width="140" />
            <el-table-column prop="real_name" label="姓名" min-width="110" />
            <el-table-column label="用户类型" min-width="110">
              <template #default="{ row }">{{ userTypeLabel(row.user_type) }}</template>
            </el-table-column>
            <el-table-column label="状态" width="90">
              <template #default="{ row }">
                <StatusTag
                  :label="statusLabel(row.status)"
                  :tone="statusTone(row.status)"
                />
              </template>
            </el-table-column>
            <el-table-column label="角色" min-width="200">
              <template #default="{ row }">
                <el-tag v-for="code in row.role_codes" :key="code" class="role-tag" type="primary" effect="plain">
                  {{ code }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column label="版本" prop="version" width="80" />
            <el-table-column label="操作" width="190" fixed="right">
              <template #default="{ row }">
                <template v-if="canUpdate || canAssignScope">
                  <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">编辑</el-button>
                  <el-button v-if="canAssignScope" link type="primary" @click="openScope(row)">范围授权</el-button>
                </template>
                <span v-else class="readonly-text">只读</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
        <div class="pagination-bar">
          <el-pagination
            :current-page="page"
            :page-size="size"
            :page-sizes="[10, 20, 50]"
            :total="total"
            :disabled="loading"
            layout="total, sizes, prev, pager, next"
            background
            @current-change="handlePageChange"
            @size-change="handleSizeChange"
          />
        </div>
      </template>
    </el-card>

    <el-dialog
      v-model="editVisible"
      class="user-edit-dialog"
      title="编辑用户"
      width="min(480px, 94vw)"
      top="6vh"
      destroy-on-close
      :close-on-click-modal="!saving"
      :close-on-press-escape="!saving"
      :show-close="!saving"
      @opened="focusEditDialog"
      @closed="handleEditClosed"
    >
      <el-alert
        v-if="editError"
        :title="editError"
        type="error"
        show-icon
        :closable="false"
        class="form-alert"
      />
      <el-alert
        v-if="rolesError"
        :title="rolesError"
        type="warning"
        show-icon
        :closable="false"
        class="form-alert"
      >
        <el-button link type="primary" @click="loadRoles">重新加载角色</el-button>
      </el-alert>
      <el-form ref="editFormRef" :model="editForm" :rules="editRules" label-position="top" @submit.prevent>
        <el-form-item label="账号">
          <span class="readonly-value">{{ editingUser?.username }}</span>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="editForm.status" :active-value="1" :inactive-value="0" active-text="启用" inactive-text="禁用" />
        </el-form-item>
        <el-form-item label="角色" prop="role_codes" :error="roleError || undefined">
          <el-select v-model="editForm.role_codes" multiple placeholder="请选择角色" class="role-select" :loading="rolesLoading">
            <el-option
              v-for="role in roles"
              :key="role.id"
              :label="`${role.role_name}（${role.role_code}）`"
              :value="role.role_code"
              :disabled="SCOPED_ROLE_CODES.has(role.role_code)"
            />
          </el-select>
          <div class="role-hint">带组织、省份或赛事范围的角色请使用“范围授权”</div>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="saving" @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="saving" @click="handleSave">保存</el-button>
      </template>
    </el-dialog>

    <ScopeAssignmentDrawer
      v-model="scopeVisible"
      :user-id="scopeUser?.id"
      :user-label="scopeUser ? `${scopeUser.real_name}（${scopeUser.username}）` : ''"
      @saved="loadUsers"
    />
  </main>
</template>

<style scoped>
.user-page { display: grid; gap: var(--space-4); min-width: 0; padding: var(--space-4); }
.user-header, .filter-panel, .result-card { width: 100%; min-width: 0; max-width: 1180px; margin: 0 auto; }
.result-card { border-color: var(--color-border); border-radius: var(--radius-lg); }
.filter-form { width: 100%; min-width: 0; margin: 0; }
.filter-select { width: 150px; }
.table-wrap { max-width: 100%; overflow-x: auto; }
.table-wrap :deep(.el-table) { min-width: 960px; }
.table-wrap :deep(.el-table .el-button.is-link) { min-width: 44px; min-height: 44px; }
.pagination-bar { display: flex; justify-content: flex-end; margin-top: var(--space-4); }
.role-select { width: 100%; }
.role-hint { margin-top: 6px; color: var(--color-text-muted); font-size: var(--font-size-xs); }
.role-tag { margin-right: 6px; margin-bottom: 4px; }
.readonly-text { color: var(--color-text-disabled); font-size: var(--font-size-xs); }
.readonly-value { color: var(--color-text-secondary); font-size: var(--font-size-sm); }
.form-alert { margin-bottom: var(--space-4); }
.user-page :deep(.el-dialog__footer .el-button),
.result-card :deep(.page-state .el-button) { min-width: 44px; min-height: 44px; }
:deep(.user-edit-dialog .el-dialog__body) { max-height: calc(100vh - 220px); overflow-y: auto; }
@media (max-width: 640px) {
  .user-page { padding: var(--space-3); }
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .filter-select { width: 100%; }
  .pagination-bar { justify-content: flex-start; overflow-x: auto; }
}
</style>