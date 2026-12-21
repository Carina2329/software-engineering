<script setup lang="ts">
/**
 * 角色管理页（RBAC 权限 → 角色维护与角色授权）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>路由位置：管理端“系统管理 → 角色管理”（/admin/roles），外层使用 AdminListPage 统一列表骨架。</li>
 *   <li>调用的后端接口：
 *       <ul>
 *         <li>`link` → EP-073 GET /api/v1/roles（权限 system:role:list），加载角色表格；</li>
 *         <li>`link` → EP-074 POST /api/v1/roles（权限 system:role:create，必带 Idempotency-Key）；</li>
 *         <li>`link` → EP-075 PATCH /api/v1/roles/{role_id}（权限 system:role:update，必带 Idempotency-Key，携带 version 乐观锁）；</li>
 *         <li>`link` → EP-077 GET /api/v1/roles/{role_id}/menus（权限 system:role:list），
 *             返回角色已有 menu_ids + 角色 version + 全量资源树 resources；</li>
 *         <li>`link` → EP-078 PUT /api/v1/roles/{role_id}/menus（权限 system:role:authorize，必带 Idempotency-Key），整体替换角色权限；</li>
 *         <li>`code` → EP-008 GET /api/v1/menus/current（经 useCurrentMenus，用于按钮级权限判断）。</li>
 *       </ul>
 *   </li>
 *   <li>按钮级权限：canCreate（system:role:create）、canUpdate（system:role:update）、
 *       canViewAuthorize（system:role:list，可打开授权抽屉查看）、canAuthorize（system:role:authorize，可保存授权）。
 *       只有查看权限时抽屉内 PermissionTree 为只读、保存按钮隐藏（后端 @PreAuthorize 仍是最终防线）。</li>
 *   <li>四组状态：角色列表（roles/loading/loadError）、创建弹窗（createForm/createKey/createRules）、
 *       编辑弹窗（editForm/editKey/editRules/editingRole）、授权抽屉（authorizeRole/authorizeData/selectedMenuIds/authorizeKey/permissionTreeRef）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>列表 loadRoles</b>：防重入 → EP-073 → 写 roles；失败写 loadError 展示错误 PageState 并可重试；
 *       role 每行的 version 是后续 EP-075 / EP-078 的乐观锁版本号。</li>
 *   <li><b>创建角色 openCreate → handleCreate</b>：打开前重置表单为默认值（data_scope='SELF'）并生成幂等键；
 *       提交前用 Element Plus 表单规则校验：role_code 必填、2~16 位、^[A-Z][A-Z0-9_]*$；role_name 必填、≤32；data_scope 必选。
 *       校验通过后调 EP-074（请求体 {...createForm}，请求头 Idempotency-Key=createKey），成功后关闭弹窗、提示并重新拉取 EP-073。</li>
 *   <li><b>编辑角色 openEdit → handleEdit</b>：用行数据回填 role_name/data_scope/version 并生成新幂等键；
 *       校验同上（不含 role_code，角色编码不可改）；调 EP-075 提交 {role_name, data_scope, version}；
 *       成功后用返回的 {id, version} 就地更新列表行并关闭弹窗；409 版本冲突等错误用 ElMessage 提示。</li>
 *   <li><b>打开授权 openAuthorize</b>：生成新幂等键 → 调 EP-077 获取 {role_id, version, menu_ids, resources} →
 *       selectedMenuIds 初始化为后端返回的 menu_ids → 渲染 PermissionTree；
 *       若“选中父节点自动勾选子节点”，最终提交集合以 PermissionTree.getSubmitKeys() 为准（见 handleAuthorize）。</li>
 *   <li><b>保存授权 handleAuthorize</b>：先校验 canAuthorize + 数据就绪 → 取 menuIds（优先 PermissionTree.getSubmitKeys()，
 *       树组件未挂载时退回 selectedMenuIds）→ 调 EP-078 PUT {menu_ids, version: authorizeData.version} + Idempotency-Key →
 *       成功后用返回的 {role_id, version} 同步列表行与 authorizeData 的 version，关闭抽屉；
 *       后端在同一事务内更新角色版本、删除旧 sys_role_menu、批量插入新关联，并在提交后撤销该角色下所有用户会话。</li>
 *   <li><b>幂等键</b>：每次打开创建/编辑/授权弹层各生成一个新的幂等键（crypto.randomUUID），
 *       同一次弹层会话内重复点击“保存”复用同一个键，避免重复写入。</li>
 *   <li><b>挂载</b>：onMounted 并行加载 EP-073 角色列表与 EP-008 当前用户菜单（后者失败静默）。</li>
 * </ol>
 *
 * <p><b>【范围边界】</b>本页管理的是基础 RBAC；按学校/省份/赛事范围的角色分配在
 * ScopeAssignmentDrawer/组织管理入口。角色数据范围或权限变化成功后，后端会撤销该角色用户的旧会话，
 * 旧页面令牌不会继续带旧权限。</p>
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

/** PermissionTree 组件暴露的方法：返回最终应提交给 EP-078 的资源 ID 集合。 */
interface PermissionTreeInstance {
  getSubmitKeys: () => string[]
}

/** 当前用户菜单/按钮权限上下文（EP-008）。 */
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
// 以下 computed 只控制动作是否展示/可用；后端仍逐接口校验功能权限，并在授权/改范围后撤销受影响会话。
/** 是否显示“创建角色”按钮（EP-074 需要 system:role:create）。 */
const canCreate = computed(() => hasPermission('system:role:create'))
/** 是否显示“编辑”按钮（EP-075 需要 system:role:update）。 */
const canUpdate = computed(() => hasPermission('system:role:update'))
/** 只读查看授权依赖 system:role:list，保存授权依赖 system:role:authorize */
const canViewAuthorize = computed(() => hasPermission('system:role:list'))
/** 是否允许在授权抽屉内保存（EP-078 需要 system:role:authorize）。 */
const canAuthorize = computed(() => hasPermission('system:role:authorize'))

/** 角色列表（EP-073）加载中。 */
const loading = ref(false)
/** 是否已完成过一次列表请求（区分首次加载骨架与刷新）。 */
const loaded = ref(false)
/** 角色列表加载失败文案。 */
const loadError = ref('')
/** 角色列表数据（RoleVO[]，每项含 id/role_code/role_name/data_scope/version）。 */
const roles = ref<Role[]>([])
// 首次加载才显示整页骨架，刷新时保留已有角色表。
/** 首次加载中且尚无数据（显示整页 loading PageState）。 */
const initialLoading = computed(() => loading.value && !loaded.value)

/** 创建角色弹窗是否可见。 */
const createVisible = ref(false)
/** 创建请求进行中（按钮 loading）。 */
const createSaving = ref(false)
/** 创建表单实例（用于 validate）。 */
const createFormRef = ref<FormInstance>()
/** 本次创建会话的幂等键（EP-074 的 Idempotency-Key）。 */
const createKey = ref('')
/** 创建表单模型：role_code 角色编码、role_name 角色名称、data_scope 数据范围（默认 SELF）。 */
const createForm = reactive<RoleCreateRequest>({ role_code: '', role_name: '', data_scope: 'SELF' })
/** 创建表单校验规则（与后端 RoleCreateRequest 注解口径一致）。 */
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

/** 编辑角色弹窗是否可见。 */
const editVisible = ref(false)
/** 编辑请求进行中（按钮 loading）。 */
const editSaving = ref(false)
/** 编辑表单实例（用于 validate）。 */
const editFormRef = ref<FormInstance>()
/** 本次编辑会话的幂等键（EP-075 的 Idempotency-Key）。 */
const editKey = ref('')
/** 正在编辑的角色行（用于取 id 与只读展示 role_code）。 */
const editingRole = ref<Role | null>(null)
/** 编辑表单模型：role_name/data_scope 可改，version 来自行上的乐观锁版本。 */
const editForm = reactive<{ role_name: string; data_scope: DataScope; version: number }>({
  role_name: '',
  data_scope: 'SELF',
  version: 0,
})
/** 编辑表单校验规则（角色编码不可编辑，因此不含 role_code）。 */
const editRules: FormRules = {
  role_name: [
    { required: true, message: '请输入角色名称', trigger: 'blur' },
    { max: 32, message: '角色名称不能超过 32 个字符', trigger: 'blur' },
  ],
  data_scope: [{ required: true, message: '请选择数据范围', trigger: 'change' }],
}

/** 角色授权抽屉是否可见。 */
const authorizeVisible = ref(false)
/** EP-077 角色权限加载中（抽屉内 v-loading）。 */
const authorizeLoading = ref(false)
/** EP-078 保存授权进行中（按钮 loading）。 */
const authorizeSaving = ref(false)
/** 正在授权的角色行。 */
const authorizeRole = ref<Role | null>(null)
/** EP-077 返回的 {role_id, version, menu_ids, resources}，null 表示尚未加载完成。 */
const authorizeData = ref<RolePermissionData | null>(null)
/** 当前选中的权限资源 ID 列表（初始为后端 menu_ids，树组件未挂载时作为提交值兜底）。 */
const selectedMenuIds = ref<string[]>([])
/** 本次授权会话的幂等键（EP-078 的 Idempotency-Key）。 */
const authorizeKey = ref('')
/** 授权树组件实例（通过 getSubmitKeys() 取最终提交的权限 ID 集合）。 */
const permissionTreeRef = ref<PermissionTreeInstance | null>(null)

/** 把数据范围枚举翻译成中文标签（取不到时原样显示）。 */
const dataScopeLabel = (value: DataScope): string => DATA_SCOPE_LABELS[value] ?? value

/** 加载角色列表（调用 EP-073 GET /api/v1/roles）：防重入 → 写 roles / loadError，finally 结束 loading 并标记 loaded。 */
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

/** 错误态“重试”：重置 loaded 后重新调用 EP-073。 */
const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadRoles()
}

/** 打开“创建角色”弹窗：清空表单为默认值（role_code/role_name 空，data_scope='SELF'），并生成本次会话幂等键。 */
const openCreate = (): void => {
  createForm.role_code = ''
  createForm.role_name = ''
  createForm.data_scope = 'SELF'
  createKey.value = createIdempotencyKey()
  createVisible.value = true
}

/**
 * 提交创建角色（调用 EP-074 POST /api/v1/roles）。
 * 实现：表单校验（不通过直接返回）→ createSaving=true → createRole({...createForm}, createKey)（幂等键进请求头）
 * → 成功关闭弹窗、ElMessage 成功、重新调用 loadRoles() 刷新列表 → 失败 ElMessage 展示 getUserFacingError 文案 → finally 复位。
 */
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

/** 打开“编辑角色”弹窗：用行数据回填 role_name/data_scope/version，并生成新的幂等键。 */
const openEdit = (row: Role): void => {
  editingRole.value = row
  editForm.role_name = row.role_name
  editForm.data_scope = row.data_scope
  editForm.version = row.version
  editKey.value = createIdempotencyKey()
  editVisible.value = true
}

/**
 * 提交修改角色（调用 EP-075 PATCH /api/v1/roles/{role_id}）。
 * 实现：表单校验 → editSaving=true → updateRole(roleId, {role_name, data_scope, version}, editKey) →
 * 成功：按返回的 {id, version} 就地更新 roles 中的行（role_name/data_scope/version）并关闭弹窗；
 * 失败（含 409 版本冲突、角色编码重复等）：ElMessage 展示错误文案；finally 复位 editSaving。
 */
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

/**
 * 打开角色授权抽屉并加载数据（调用 EP-077 GET /api/v1/roles/{role_id}/menus）。
 * 实现：先显示抽屉与 loading、清空旧数据、生成新幂等键 → await getRolePermissions(role.id) →
 * 写入 authorizeData（含版本与全量资源树）并初始化 selectedMenuIds = data.menu_ids；
 * 加载失败提示错误并关闭抽屉；finally 关闭 loading。
 */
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

/**
 * 保存角色授权（调用 EP-078 PUT /api/v1/roles/{role_id}/menus）。
 * 实现：无 system:role:authorize 权限或数据未就绪直接返回 → menuIds 取 PermissionTree.getSubmitKeys()
 * （树组件会根据父子联动规则给出最终集合；树未挂载时用 selectedMenuIds 兜底）→ authorizeSaving=true →
 * updateRolePermissions(roleId, {menu_ids, version: authorizeData.version}, authorizeKey) →
 * 成功：用返回的 {role_id, version} 同步列表行版本与 authorizeData.version，回写 selectedMenuIds，提示并关闭抽屉；
 * 失败：ElMessage 展示错误（如 409 版本冲突、429 限流、503 会话撤销失败）；finally 复位 authorizeSaving。
 */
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

/** 页面挂载：加载 EP-073 角色列表，并拉取 EP-008 当前用户菜单以计算按钮级权限（失败静默）。 */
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
