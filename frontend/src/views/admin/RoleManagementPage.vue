<script setup lang="ts">
/**
 * 基础角色与菜单权限管理页（EP-007 的管理端界面）。
 *
 * 【三块职责】创建角色（编码/名称/默认数据范围）、编辑角色（名称/数据范围/version）、
 * 打开权限树给角色勾选资源并保存授权。权限树可能包含目录、菜单、按钮、API；勾选后的 ID 列表
 * 统一交给后端，由后端校验资源存在性并替换角色权限集合。
 *
 * 【并发与幂等】createKey/editKey/authorizeKey 每个对话框各自保存一次逻辑操作的幂等键，成功后才换新；
 * 编辑携带 version 乐观锁，权限树打开时先取角色最新权限再回填 selectedMenuIds，保存中也防止重复点击。
 * 注意：本页管理的是基础 RBAC；按学校/省份/赛事范围的角色分配在 ScopeAssignmentDrawer/组织管理入口。
 * 角色数据范围/权限变化成功后，后端会撤销该角色用户的旧会话，旧页面令牌不会继续带旧权限。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createIdempotencyKey,
  createRole,
  getRolePermissions,
  listRoles,
  updateRole,
  updateRolePermissions,
} from '../../api/adminRbac'
import { DATA_SCOPE_LABELS, DATA_SCOPE_OPTIONS } from '../../types/rbac'
import type { DataScope, Role, RoleCreateRequest, RolePermissionData } from '../../types/rbac'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { getUserFacingError } from '../../utils/userFacingError'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'
import PermissionTree from './components/PermissionTree.vue'

interface PermissionTreeInstance {
  getSubmitKeys: () => string[]
}

const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
// 以下 computed 只控制动作是否展示/可用；后端仍逐接口校验功能权限，并在授权/改范围后撤销受影响会话。
const canCreate = computed(() => hasPermission('system:role:create'))
const canUpdate = computed(() => hasPermission('system:role:update'))
/** 只读查看授权依赖 system:role:list，保存授权依赖 system:role:authorize */
const canViewAuthorize = computed(() => hasPermission('system:role:list'))
const canAuthorize = computed(() => hasPermission('system:role:authorize'))

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const roles = ref<Role[]>([])
// 首次加载才显示整页骨架，刷新时保留已有角色表。
const initialLoading = computed(() => loading.value && !loaded.value)

const createVisible = ref(false)
const createSaving = ref(false)
const createFormRef = ref<FormInstance>()
const createKey = ref('')
const createForm = reactive<RoleCreateRequest>({ role_code: '', role_name: '', data_scope: 'SELF' })
const createRules: FormRules = {
  role_code: [
    { required: true, message: '请输入角色编码', trigger: 'blur' },
    { min: 2, max: 16, message: '角色编码长度需为 2~16 个字符', trigger: 'blur' },
    { pattern: /^[A-Z][A-Z0-9_]*$/, message: '需以大写字母开头，仅包含大写字母、数字和下划线', trigger: 'blur' },
  ],
  role_name: [
    { required: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 32, message: '角色名称不能超过 32 个字符', trigger: 'blur' },
  ],
  data_scope: [{ required: true, message: '请选择数据范围', trigger: 'change' }],
}

const editVisible = ref(false)
const editSaving = ref(false)
const editFormRef = ref<FormInstance>()
const editKey = ref('')
const editingRole = ref<Role | null>(null)
const editForm = reactive<{ role_name: string; data_scope: DataScope; version: number }>({
  role_name: '',
  data_scope: 'SELF',
  version: 0,
})
const editRules: FormRules = {
  role_name: [
    { required: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 32, message: '角色名称不能超过 32 个字符', trigger: 'blur' },
  ],
  data_scope: [{ required: true, message: '请选择数据范围', trigger: 'change' }],
}

const authorizeVisible = ref(false)
const authorizeLoading = ref(false)
const authorizeSaving = ref(false)
const authorizeRole = ref<Role | null>(null)
const authorizeData = ref<RolePermissionData | null>(null)
const selectedMenuIds = ref<string[]>([])
const authorizeKey = ref('')
const permissionTreeRef = ref<PermissionTreeInstance | null>(null)

const dataScopeLabel = (value: DataScope): string => DATA_SCOPE_LABELS[value] ?? value

const loadRoles = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    roles.value = await listRoles()
    loaded.value = true
  } catch (error) {
    loadError.value = getUserFacingError(error, '角色列表加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadRoles()
}

const openCreate = (): void => {
  createForm.role_code = ''
  createForm.role_name = ''
  createForm.data_scope = 'SELF'
  createKey.value = createIdempotencyKey()
  createVisible.value = true
}

const handleCreate = async (): Promise<void> => {
  if (!createFormRef.value) return
  const valid = await createFormRef.value.validate().catch(() => false)
  if (!valid) return
  createSaving.value = true
  try {
    await createRole({ ...createForm }, createKey.value)
    createVisible.value = false
    ElMessage.success('角色已创建')
    await loadRoles()
  } catch (error) {
    ElMessage.error(getUserFacingError(error, '创建角色失败，请稍后重试'))
  } finally {
    createSaving.value = false
  }
}

const openEdit = (row: Role): void => {
  editingRole.value = row
  editForm.role_name = row.role_name
  editForm.data_scope = row.data_scope
  editForm.version = row.version
  editKey.value = createIdempotencyKey()
  editVisible.value = true
}

const handleEdit = async (): Promise<void> => {
  if (!editingRole.value || !editFormRef.value) return
  const valid = await editFormRef.value.validate().catch(() => false)
  if (!valid) return
  editSaving.value = true
  try {
    const result = await updateRole(
      editingRole.value.id,
      { role_name: editForm.role_name, data_scope: editForm.data_scope, version: editForm.version },
      editKey.value,
    )
    const row = roles.value.find((item) => item.id === result.id)
    if (row) {
      row.role_name = editForm.role_name
      row.data_scope = editForm.data_scope
      row.version = result.version
    }
    editVisible.value = false
    ElMessage.success('角色已更新')
  } catch (error) {
    ElMessage.error(getUserFacingError(error, '更新角色失败，请稍后重试'))
  } finally {
    editSaving.value = false
  }
}

const openAuthorize = async (row: Role): Promise<void> => {
  authorizeRole.value = row
  authorizeVisible.value = true
  authorizeLoading.value = true
  authorizeData.value = null
  selectedMenuIds.value = []
  authorizeKey.value = createIdempotencyKey()
  try {
    const data = await getRolePermissions(row.id)
    authorizeData.value = data
    selectedMenuIds.value = [...data.menu_ids]
  } catch (error) {
    ElMessage.error(getUserFacingError(error, '角色权限加载失败，请稍后重试'))
    authorizeVisible.value = false
  } finally {
    authorizeLoading.value = false
  }
}

const handleAuthorize = async (): Promise<void> => {
  if (!canAuthorize.value) return
  if (!authorizeRole.value || !authorizeData.value) return
  const menuIds = permissionTreeRef.value ? permissionTreeRef.value.getSubmitKeys() : selectedMenuIds.value
  authorizeSaving.value = true
  try {
    const result = await updateRolePermissions(
      authorizeRole.value.id,
      { menu_ids: menuIds, version: authorizeData.value.version },
      authorizeKey.value,
    )
    const row = roles.value.find((item) => item.id === result.role_id)
    if (row) row.version = result.version
    authorizeData.value.version = result.version
    selectedMenuIds.value = [...menuIds]
    ElMessage.success('角色授权已保存')
    authorizeVisible.value = false
  } catch (error) {
    ElMessage.error(getUserFacingError(error, '保存角色授权失败，请稍后重试'))
  } finally {
    authorizeSaving.value = false
  }
}

onMounted(() => {
  void loadRoles()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <AdminListPage
    title="角色管理"
    subtitle="管理系统角色以及角色可使用的数据范围。"
  >
    <template #actions>
      <el-button v-if="canCreate" type="primary" @click="openCreate">
        创建角色
      </el-button>
    </template>

    <PageState v-if="initialLoading" state="loading" title="正在加载角色列表" />
    <PageState
      v-else-if="loadError"
      state="error"
      title="角色列表加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="roles.length === 0"
      state="empty"
      title="暂无角色"
      description="创建角色后，可以为角色配置功能权限和数据范围。"
    />
    <template v-else>
      <div class="desktop-table">
        <el-table v-loading="loading" :data="roles" border row-key="id">
          <el-table-column prop="role_name" label="角色名称" min-width="160" />
          <el-table-column prop="role_code" label="角色编码" min-width="150" />
          <el-table-column label="数据范围" min-width="140">
            <template #default="{ row }">{{ dataScopeLabel(row.data_scope) }}</template>
          </el-table-column>
          <el-table-column label="操作" width="190" fixed="right">
            <template #default="{ row }">
              <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">
                编辑
              </el-button>
              <el-button v-if="canViewAuthorize" link type="primary" @click="openAuthorize(row)">
                {{ canAuthorize ? '授权' : '查看授权' }}
              </el-button>
              <span v-if="!canUpdate && !canViewAuthorize" class="readonly-text">只读</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-card-list" aria-label="角色列表">
        <li v-for="row in roles" :key="row.id" class="mobile-card">
          <div class="mobile-card__heading">
            <strong>{{ row.role_name }}</strong>
            <span>{{ row.role_code }}</span>
          </div>
          <p><span>数据范围</span>{{ dataScopeLabel(row.data_scope) }}</p>
          <div v-if="canUpdate || canViewAuthorize" class="mobile-card__actions">
            <el-button v-if="canUpdate" type="primary" plain @click="openEdit(row)">
              编辑角色
            </el-button>
            <el-button v-if="canViewAuthorize" plain @click="openAuthorize(row)">
              {{ canAuthorize ? '配置授权' : '查看授权' }}
            </el-button>
          </div>
          <span v-else class="readonly-text">只读</span>
        </li>
      </ul>
    </template>

    <el-dialog
      v-model="createVisible"
      class="role-dialog"
      title="创建角色"
      width="min(480px, 94vw)"
      top="6vh"
      destroy-on-close
    >
      <el-form
        ref="createFormRef"
        :model="createForm"
        :rules="createRules"
        label-position="top"
      >
        <el-form-item label="角色编码" prop="role_code">
          <el-input v-model="createForm.role_code" placeholder="如 OPERATOR" />
        </el-form-item>
        <el-form-item label="角色名称" prop="role_name">
          <el-input v-model="createForm.role_name" placeholder="请输入角色名称" />
        </el-form-item>
        <el-form-item label="数据范围" prop="data_scope">
          <el-select v-model="createForm.data_scope" class="full-width">
            <el-option v-for="option in DATA_SCOPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="createVisible = false">取消</el-button>
        <el-button type="primary" :loading="createSaving" @click="handleCreate">创建</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="editVisible"
      class="role-dialog"
      title="编辑角色"
      width="min(480px, 94vw)"
      top="6vh"
      destroy-on-close
    >
      <el-form
        ref="editFormRef"
        :model="editForm"
        :rules="editRules"
        label-position="top"
      >
        <el-form-item label="角色编码">
          <span class="readonly-value">{{ editingRole?.role_code }}</span>
        </el-form-item>
        <el-form-item label="角色名称" prop="role_name">
          <el-input v-model="editForm.role_name" placeholder="请输入角色名称" />
        </el-form-item>
        <el-form-item label="数据范围" prop="data_scope">
          <el-select v-model="editForm.data_scope" class="full-width">
            <el-option v-for="option in DATA_SCOPE_OPTIONS" :key="option.value" :label="option.label" :value="option.value" />
          </el-select>
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="editVisible = false">取消</el-button>
        <el-button type="primary" :loading="editSaving" @click="handleEdit">保存</el-button>
      </template>
    </el-dialog>

    <el-drawer
      v-model="authorizeVisible"
      title="角色授权"
      size="min(520px, 100vw)"
      destroy-on-close
    >
      <div v-loading="authorizeLoading" class="authorize-panel">
        <div class="authorize-summary">
          <div>
            <span>角色</span>
            <strong>{{ authorizeRole?.role_name }}</strong>
          </div>
          <div>
            <span>角色编码</span>
            <strong>{{ authorizeRole?.role_code }}</strong>
          </div>
          <div>
            <span>数据范围</span>
            <strong>{{ authorizeRole ? dataScopeLabel(authorizeRole.data_scope) : '' }}</strong>
          </div>
        </div>
        <el-alert
          class="authorize-alert"
          type="info"
          :closable="false"
          show-icon
          title="选择功能后，会同时选中它下面的操作权限。保存后立即生效。"
        />
        <el-alert
          v-if="!canAuthorize"
          class="authorize-alert"
          type="warning"
          :closable="false"
          show-icon
          title="当前账号只能查看授权，不能修改。"
        />
        <PermissionTree
          v-if="authorizeData"
          ref="permissionTreeRef"
          :readonly="!canAuthorize"
          :model-value="selectedMenuIds"
          :resources="authorizeData.resources"
        />
      </div>
      <template #footer>
        <el-button @click="authorizeVisible = false">{{ canAuthorize ? '取消' : '关闭' }}</el-button>
        <el-button v-if="canAuthorize" type="primary" :loading="authorizeSaving" @click="handleAuthorize">保存授权</el-button>
      </template>
    </el-drawer>
  </AdminListPage>
</template>

<style scoped>
.full-width {
  width: 100%;
}

.desktop-table {
  min-width: 0;
}

.desktop-table :deep(.el-button.is-link) {
  min-width: 44px;
  min-height: 44px;
}

.authorize-panel {
  min-height: 200px;
}

.authorize-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: var(--space-3);
  margin-bottom: var(--space-4);
}

.authorize-summary > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.authorize-summary span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.authorize-summary strong {
  min-width: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.authorize-alert {
  margin: 16px 0;
}

.readonly-value {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.readonly-text {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-card-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.mobile-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-card__heading {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-card__heading strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-card__heading span,
.mobile-card p span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-card p {
  display: grid;
  gap: var(--space-1);
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.mobile-card__actions {
  display: flex;
  gap: var(--space-2);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.mobile-card__actions .el-button {
  flex: 1 1 0;
}

@media (max-width: 900px) {
  .desktop-table {
    display: none;
  }

  .mobile-card-list {
    display: grid;
  }
}

@media (max-width: 640px) {
  .authorize-summary {
    grid-template-columns: 1fr;
  }
}
</style>
