<script setup lang="ts">
/**
 * 用户管理页（RBAC 权限 → 用户账号状态与全局基础角色维护）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>路由位置：管理端“系统管理 → 用户管理”（/admin/users），外层使用 AdminListPage 统一列表骨架。</li>
 *   <li>调用的后端接口：
 *       <ul>
 *         <li>`link` → EP-005 GET /api/v1/users（需权限 system:user:list），按 page/size/username/user_type/status 分页查询；</li>
 *         <li>`link` → EP-073 GET /api/v1/roles（需权限 system:role:list），用于把用户的 role_codes 翻译成角色名称并渲染角色下拉项；</li>
 *         <li>`link` → EP-007 PATCH /api/v1/users/{user_id}（需权限 system:user:update，必带 Idempotency-Key），提交 status/role_codes/version；</li>
 *         <li>`code` → EP-008 GET /api/v1/menus/current（经 useCurrentMenus，用于 hasPermission 读取按钮权限）。</li>
 *       </ul>
 *   </li>
 *   <li>按钮级权限：canUpdate（system:user:update）控制“编辑用户”；canAssignScope（organization:role:assign）控制“权限范围”抽屉；
 *       两者都无时操作列显示“只读”（前端隐藏仅用于展示，最终以后端 @PreAuthorize 为准）。</li>
 *   <li>状态：users/total/page/size（列表与分页）、filters（查询条件）、roles（角色字典）、
 *       editForm（编辑弹窗表单 status/role_codes/version）与 idempotencyKey（每次打开弹窗生成的幂等键）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>列表加载 loadUsers</b>：并发保护（loading 时直接返回）→ 组装 UserListQuery（空筛选项不传）→
 *       call EP-005 → 写入 items/total；异常用 getUserFacingError 转成中文文案写入 loadError，展示 PageState 错误态并可重试。</li>
 *   <li><b>查询/重置/分页</b>：查询、重置、切换每页条数都会把 page 重置为 1 再请求；切页只改 page；
 *       通过 el-pagination 的 current-change / size-change 驱动。</li>
 *   <li><b>编辑用户 openEdit → handleSave</b>：打开弹窗时记录触发元素以便关闭后归还焦点；
 *       表单的 role_codes 会过滤掉 SCOPED_ROLE_CODES（SCHOOL_ADMIN/PROVINCE_ADMIN/NATIONAL_ADMIN/EVENT_MANAGER），
 *       因为这些带组织/省份/赛事范围的角色由“权限范围”抽屉（EP-090/EP-091）维护，EP-007 只替换 GLOBAL 基础角色；
 *       同时生成新的幂等键并带上 row.version。</li>
 *   <li><b>EP-007 提交</b>：请求体只包含 status、非空时的 role_codes（空数组不提交，避免误清空）以及 version；
 *       成功后用返回的 {id, version} 就地更新列表行（保留 SCOPED 角色 + 新的基础角色，版本号更新），关闭弹窗并提示；
 *       409 版本冲突/角色冲突时把错误文案展示在弹窗内（含“角色”的归到角色字段错误，其余归到顶部 alert）。</li>
 *   <li><b>幂等键</b>：每次打开编辑弹窗调用 createIdempotencyKey（crypto.randomUUID）生成一个新的 Idempotency-Key，
 *       保存时作为请求头提交，防止网络重试造成重复修改。</li>
 *   <li><b>可访问性</b>：弹窗打开后 focusEditDialog 聚焦第一个可交互元素；关闭后 handleEditClosed 把焦点还给触发按钮；
 *       保存中禁止点击遮罩/Esc/关闭按钮关闭弹窗。</li>
 *   <li><b>响应式布局</b>：>900px 显示 el-table 桌面表格，≤900px 显示移动端卡片列表，两者数据源均为 users。</li>
 * </ol>
 */
import { computed, nextTick, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import {
  createIdempotencyKey,
  listRoles,
  listUsers,
  updateUser,
} from '../../api/adminRbac'
import { USER_STATUS_LABELS, USER_TYPE_OPTIONS } from '../../types/rbac'
import type { Role, UserItem, UserListQuery, UserStatusValue } from '../../types/rbac'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { getUserFacingError } from '../../utils/userFacingError'
import ScopeAssignmentDrawer from '../../components/admin/ScopeAssignmentDrawer.vue'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'

/** 当前用户菜单/按钮权限上下文：ensureCurrentMenus 首次拉取 EP-008 菜单树，hasPermission 判断按钮权限码。 */
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
/** 是否有 system:user:update 权限（决定是否显示“编辑用户”→ EP-007）。 */
const canUpdate = computed(() => hasPermission('system:user:update'))
/** 是否有 organization:role:assign 权限（决定是否显示“权限范围”抽屉）。 */
const canAssignScope = computed(() => hasPermission('organization:role:assign'))
/**
 * 需要通过组织/省份/赛事范围授权（EP-090/EP-091）维护的角色编码。
 * 这些角色不允许在 EP-007 弹窗中勾选或清除：打开弹窗时从 role_codes 中过滤掉，保存成功后再原样保留。
 */
const SCOPED_ROLE_CODES = new Set([
  'SCHOOL_ADMIN',
  'PROVINCE_ADMIN',
  'NATIONAL_ADMIN',
  'EVENT_MANAGER',
])

/** 用户列表请求中。 */
const loading = ref(false)
/** 是否已完成过一次列表请求（区分“首次加载中”和“刷新中”的骨架展示）。 */
const loaded = ref(false)
/** 用户列表加载失败文案（非空时模板展示错误 PageState）。 */
const loadError = ref('')
/** 角色列表请求中（编辑弹窗下拉框 loading）。 */
const rolesLoading = ref(false)
/** 角色列表加载失败文案（弹窗内显示告警并提供“重新加载角色”）。 */
const rolesError = ref('')
/** 是否正在提交 EP-007（保存中禁用弹窗所有关闭途径与按钮）。 */
const saving = ref(false)
/** 当前页用户列表（EP-005 返回的 items）。 */
const users = ref<UserItem[]>([])
/** 全部角色列表（EP-073 返回，用于 roleLabel 映射与角色多选下拉）。 */
const roles = ref<Role[]>([])
/** 当前筛选条件下的用户总数（分页组件 total）。 */
const total = ref(0)
/** 当前页码（从 1 开始）。 */
const page = ref(1)
/** 每页条数（默认 10，可选 10/20/50）。 */
const size = ref(10)
/** 编辑用户弹窗是否可见。 */
const editVisible = ref(false)
/** 权限范围抽屉是否可见。 */
const scopeVisible = ref(false)
/** 正在编辑的用户行（null 表示未打开编辑）。 */
const editingUser = ref<UserItem | null>(null)
/** 正在为其分配权限范围的用户行。 */
const scopeUser = ref<UserItem | null>(null)
/** 编辑表单实例（用于 validate / clearValidate）。 */
const editFormRef = ref<FormInstance>()
/** 本次编辑会话的幂等键（打开弹窗时生成一次，保存时放入 Idempotency-Key）。 */
const idempotencyKey = ref('')
/** 编辑弹窗顶部错误文案（如 409 版本冲突）。 */
const editError = ref('')
/** 角色字段错误文案（后端错误消息含“角色”时归类到这里）。 */
const roleError = ref('')
/** 打开编辑弹窗前聚焦的元素，弹窗关闭后焦点归还给它（无障碍）。 */
const lastEditTrigger = ref<HTMLElement | null>(null)
/** 编辑表单模型：status=1 启用/0 禁用；role_codes 仅包含全局基础角色；version 为行上的乐观锁版本。 */
const editForm = reactive<{ status: UserStatusValue; role_codes: string[]; version: number }>({
  status: 1,
  role_codes: [],
  version: 0,
})

/** 列表筛选条件：status 用 '' 表示“全部”，避免与 0（禁用）混淆。 */
const filters = reactive<{ username: string; user_type: string; status: number | '' }>({
  username: '',
  user_type: '',
  status: '',
})

/** 编辑表单校验规则（当前仅依赖后端校验与 el-select 多选，留空对象）。 */
const editRules: FormRules = {}
/** 是否处于“首次加载且尚无数据”的状态（模板用它显示整页 loading，而非表格局部 v-loading）。 */
const initialLoading = computed(() => loading.value && !loaded.value)

/** 把后端 user_type 枚举值翻译成中文标签（取不到时原样显示）。 */
const userTypeLabel = (value: string): string =>
  USER_TYPE_OPTIONS.find((option) => option.value === value)?.label ?? value

/** 把后端 status 数值翻译成“启用/禁用/未知”。 */
const statusLabel = (value: number): string => USER_STATUS_LABELS[value] ?? '未知'
/** 状态标签色调：启用=success，其他=info。 */
const statusTone = (value: number): 'success' | 'info' => value === 1 ? 'success' : 'info'
/** role_code → role_name 映射表（由 EP-073 返回的角色列表派生）。 */
const roleNameByCode = computed(
  () => new Map(roles.value.map((role) => [role.role_code, role.role_name])),
)
/** 把 role_code 翻译成角色名称，找不到时回退缩写编码。 */
const roleLabel = (code: string): string => roleNameByCode.value.get(code) ?? code

/**
 * 加载用户列表（调用 EP-005 GET /api/v1/users）。
 * 实现：防重入 → 组装分页参数 page/size → 仅把非空的 username（trim）、user_type、status 放进查询参数 →
 * await listUsers(query) → 写入 users/total；失败时把 getUserFacingError 的结果写入 loadError（页面显示错误态）；
 * finally 关闭 loading 并标记 loaded=true（无论成败都不再显示首次 loading 骨架）。
 */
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
    loadError.value = getUserFacingError(error, '用户列表加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

/**
 * 加载全部角色（调用 EP-073 GET /api/v1/roles）。
 * 实现：防重入 → await listRoles() 写入 roles；失败写 rolesError（弹窗内提示并可点击“重新加载角色”再次调用）。
 */
const loadRoles = async (): Promise<void> => {
  if (rolesLoading.value) return
  rolesLoading.value = true
  rolesError.value = ''
  try {
    roles.value = await listRoles()
  } catch (error) {
    rolesError.value = getUserFacingError(error, '角色列表加载失败，请稍后重试')
  } finally {
    rolesLoading.value = false
  }
}

/** 点击“查询”：请求中防重入，回到第 1 页后按当前筛选条件重新调用 EP-005。 */
const handleSearch = (): void => {
  if (loading.value) return
  page.value = 1
  void loadUsers()
}

/** 点击“重置”/“清空筛选”：清空账号、类型、状态三个条件，回到第 1 页后重新调用 EP-005。 */
const handleReset = (): void => {
  if (loading.value) return
  filters.username = ''
  filters.user_type = ''
  filters.status = ''
  page.value = 1
  void loadUsers()
}

/** 错误态“重试”：重置首次加载标记后重新调用 EP-005。 */
const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadUsers()
}

/** 分页 current-change：更新页码后重新调用 EP-005。 */
const handlePageChange = (value: number): void => {
  if (loading.value) return
  page.value = value
  void loadUsers()
}

/** 分页 size-change：更新每页条数，页码归 1 后重新调用 EP-005。 */
const handleSizeChange = (value: number): void => {
  if (loading.value) return
  size.value = value
  page.value = 1
  void loadUsers()
}

/**
 * 打开“编辑用户”弹窗（准备 EP-007 的请求数据）。
 * 实现：记录当前焦点元素；清空上次错误；用行数据初始化 editForm：
 *  status 归一为 1/0；role_codes 过滤掉 SCOPED_ROLE_CODES（范围角色不在此处维护）；version 取行上的乐观锁版本；
 * 调用 createIdempotencyKey 生成本次会话的幂等键；显示弹窗并在 nextTick 清除残留校验状态。
 */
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

/** 打开“权限范围”抽屉（组织/省份/赛事范围授权，由 ScopeAssignmentDrawer 内部调用 EP-090/EP-091，不属于 EP-007）。 */
const openScope = (row: UserItem): void => {
  if (saving.value) return
  scopeUser.value = row
  scopeVisible.value = true
}

/**
 * 保存编辑用户（调用 EP-007 PATCH /api/v1/users/{user_id}）。
 * 实现：① 校验表单（当前 rules 为空，实际校验在后端）→ ② saving=true 防重复提交 →
 * ③ 组装请求体：{status, role_codes(仅当非空时带上，避免空数组把基础角色清空), version}，
 *    并把 openEdit 生成的幂等键作为第三个参数（→ 请求头 Idempotency-Key）→
 * ④ 成功：用返回的 {id, version} 就地更新 users 中的对应行——version 换成新值、status 换成新状态、
 *    role_codes = 原有 SCOPED 角色 ∪ 表单中的基础角色（去重）；关闭弹窗并 ElMessage 成功提示 →
 * ⑤ 失败：getUserFacingError 转文案，含“角色”的显示到角色字段，其余显示到弹窗顶部 alert。
 * 注意：后端在事务提交后会撤销该用户全部 Redis 会话（角色/状态变化），前端不主动登出该用户。
 */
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
    const message = getUserFacingError(error, '更新用户失败，请稍后重试')
    if (message.includes('角色')) {
      roleError.value = message
    } else {
      editError.value = message
    }
  } finally {
    saving.value = false
  }
}

/** 弹窗打开动画结束后，把焦点移到弹窗内第一个可交互控件（或弹窗容器），方便键盘操作。 */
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

/** 弹窗关闭后清理错误文案，并把焦点归还给打开弹窗前的触发元素。 */
function handleEditClosed(): void {
  editError.value = ''
  roleError.value = ''
  void nextTick(() => {
    lastEditTrigger.value?.focus()
    lastEditTrigger.value = null
  })
}

/**
 * 页面挂载：并行触发三个请求——EP-005 用户列表、EP-073 角色列表、EP-008 当前用户菜单（ensureCurrentMenus，失败静默）。
 */
onMounted(() => {
  void loadUsers()
  void loadRoles()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <AdminListPage
    title="用户管理"
    subtitle="管理用户账号状态、角色和权限范围。"
  >
    <template #filters>
      <FilterPanel
        embedded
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
            <el-input
              v-model="filters.username"
              placeholder="请输入账号"
              clearable
              @keyup.enter="handleSearch"
            />
          </el-form-item>
          <el-form-item label="用户类型">
            <el-select v-model="filters.user_type" placeholder="全部" clearable class="filter-select">
              <el-option
                v-for="option in USER_TYPE_OPTIONS"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              />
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
    </template>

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
      description="当前筛选条件下没有匹配用户，可以清空筛选后重试。"
    >
      <template #actions>
        <el-button :disabled="loading" @click="handleReset">清空筛选</el-button>
      </template>
    </PageState>
    <template v-else>
      <div class="desktop-table table-wrap">
        <el-table v-loading="loading" :data="users" border row-key="id">
          <el-table-column label="用户" min-width="150">
            <template #default="{ row }">
              <div class="user-cell">
                <strong>{{ row.real_name || row.username }}</strong>
                <span>{{ row.username }}</span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="用户类型" min-width="90">
            <template #default="{ row }">{{ userTypeLabel(row.user_type) }}</template>
          </el-table-column>
          <el-table-column label="状态" width="72">
            <template #default="{ row }">
              <StatusTag :label="statusLabel(row.status)" :tone="statusTone(row.status)" />
            </template>
          </el-table-column>
          <el-table-column label="角色" min-width="180">
            <template #default="{ row }">
              <div class="role-list">
                <span v-for="code in row.role_codes" :key="code" class="role-chip">
                  <strong>{{ roleLabel(code) }}</strong>
                  <small>{{ code }}</small>
                </span>
              </div>
            </template>
          </el-table-column>
          <el-table-column label="操作" width="190" fixed="right">
            <template #default="{ row }">
              <template v-if="canUpdate || canAssignScope">
                <el-button v-if="canUpdate" link type="primary" @click="openEdit(row)">
                  编辑用户
                </el-button>
                <el-button v-if="canAssignScope" link type="primary" @click="openScope(row)">
                  权限范围
                </el-button>
              </template>
              <span v-else class="readonly-text">只读</span>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-card-list" aria-label="用户列表">
        <li v-for="row in users" :key="row.id" class="mobile-card">
          <div class="mobile-card__heading">
            <div>
              <strong>{{ row.real_name || row.username }}</strong>
              <span>{{ row.username }} · {{ userTypeLabel(row.user_type) }}</span>
            </div>
            <StatusTag :label="statusLabel(row.status)" :tone="statusTone(row.status)" />
          </div>
          <div class="role-list">
            <span v-for="code in row.role_codes" :key="code" class="role-chip">
              <strong>{{ roleLabel(code) }}</strong>
              <small>{{ code }}</small>
            </span>
          </div>
          <div v-if="canUpdate || canAssignScope" class="mobile-card__actions">
            <el-button v-if="canUpdate" type="primary" plain @click="openEdit(row)">
              编辑用户
            </el-button>
            <el-button v-if="canAssignScope" plain @click="openScope(row)">
              权限范围
            </el-button>
          </div>
          <span v-else class="readonly-text">只读</span>
        </li>
      </ul>
    </template>

    <template v-if="!initialLoading && !loadError && users.length > 0" #footer>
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
    </template>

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
  </AdminListPage>
</template>

<style scoped>
.filter-form { width: 100%; min-width: 0; margin: 0; }
.filter-select { width: 150px; }
.table-wrap { max-width: 100%; overflow-x: auto; }
.table-wrap :deep(.el-table) { min-width: 720px; }
.table-wrap :deep(.el-table .el-button.is-link) { min-width: 44px; min-height: 44px; }
.user-cell { display: grid; min-width: 0; gap: 2px; }
.user-cell strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.user-cell span { color: var(--color-text-muted); font-size: var(--font-size-xs); overflow-wrap: anywhere; }
.role-select { width: 100%; }
.role-hint { margin-top: 6px; color: var(--color-text-muted); font-size: var(--font-size-xs); }
.role-list { display: flex; min-width: 0; flex-wrap: wrap; gap: var(--space-2); }
.role-chip { display: inline-grid; gap: 1px; padding: 4px 8px; border: 1px solid var(--color-border-light); border-radius: var(--radius-sm); background: var(--color-bg-subtle); }
.role-chip strong { color: var(--color-text-primary); font-size: var(--font-size-xs); font-weight: var(--font-weight-medium); }
.role-chip small { color: var(--color-text-muted); font-size: 10px; line-height: 1.2; }
.readonly-text { color: var(--color-text-disabled); font-size: var(--font-size-xs); }
.readonly-value { color: var(--color-text-secondary); font-size: var(--font-size-sm); }
.form-alert { margin-bottom: var(--space-4); }
.mobile-card-list { display: none; gap: var(--space-3); padding: 0; margin: 0; list-style: none; }
.mobile-card { display: grid; min-width: 0; gap: var(--space-3); padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-surface); }
.mobile-card__heading { display: flex; min-width: 0; align-items: flex-start; justify-content: space-between; gap: var(--space-3); }
.mobile-card__heading > div { display: grid; min-width: 0; gap: var(--space-1); }
.mobile-card__heading strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
.mobile-card__heading span { color: var(--color-text-secondary); font-size: var(--font-size-xs); overflow-wrap: anywhere; }
.mobile-card__actions { display: flex; gap: var(--space-2); padding-top: var(--space-3); border-top: 1px solid var(--color-border-light); }
.mobile-card__actions .el-button { flex: 1 1 0; }
:deep(.user-edit-dialog .el-dialog__body) { max-height: calc(100vh - 220px); overflow-y: auto; }
@media (max-width: 900px) {
  .desktop-table { display: none; }
  .mobile-card-list { display: grid; }
}
@media (max-width: 640px) {
  .filter-form :deep(.el-form-item) { width: 100%; margin-right: 0; }
  .filter-select { width: 100%; }
  .el-pagination { flex-wrap: wrap; justify-content: flex-start; }
  .el-pagination :deep(.el-pagination__sizes) { display: none; }
}
</style>
