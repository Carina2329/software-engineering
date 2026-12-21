/**
 * RBAC 前端类型定义。
 * 字段以 docs/api/openapi-v1.json（EP-005/007/008/073~078）为唯一事实源。
 */

/** 角色数据范围枚举（角色表 sys_role.data_scope，决定该角色默认可见的数据范围；与后端校验的 8 个枚举值一致）。 */
export type DataScope =
  | 'ALL'
  | 'SELF'
  | 'TEAM'
  | 'GUIDED'
  | 'ASSIGNED'
  | 'ORGANIZATION'
  | 'PROVINCE'
  | 'EVENT'

/** 契约统一后的用户状态：整数 0=禁用，1=启用 */
export type UserStatusValue = 0 | 1

/** EP-005 用户列表项 */
export interface UserItem {
  id: string
  username: string
  real_name: string
  user_type: string
  status: number
  role_codes: string[]
  version: number
}

/** EP-005 查询参数 */
export interface UserListQuery {
  page?: number
  size?: number
  sort?: string
  username?: string
  user_type?: string
  status?: number
}

/** EP-005 分页结果 */
export interface UserListData {
  items: UserItem[]
  total: number
  page: number
  size: number
  has_more: boolean
}

/** EP-007 修改用户状态和角色 */
export interface UserPatchRequest {
  status?: UserStatusValue
  role_codes?: string[]
  version: number
}

/** EP-007 修改用户状态和角色 的响应：修改后的用户 ID 与新版本号（用于更新列表行的乐观锁版本）。 */
export interface UserPatchResult {
  id: string
  version: number
}

/** EP-073 角色列表项 / EP-074 创建结果 */
export interface Role {
  id: string
  role_code: string
  role_name: string
  data_scope: DataScope
  version: number
}

/** EP-074 创建角色 */
export interface RoleCreateRequest {
  role_code: string
  role_name: string
  data_scope: DataScope
}

/** EP-075 修改角色 */
export interface RoleUpdateRequest {
  role_name?: string
  data_scope?: DataScope
  version: number
}

/** EP-075 修改角色 的响应：角色 ID 与新版本号（提交时的 version+1）。 */
export interface RoleUpdateResult {
  id: string
  version: number
}

/** EP-008 与 EP-076 统一后的菜单类型 */
export type PermissionMenuType = 'DIRECTORY' | 'MENU' | 'BUTTON'

/** EP-008 / EP-076 权限资源节点，children 统一为嵌套结构 */
export interface PermissionResource {
  id: string
  parent_id: string | null
  menu_name: string
  menu_type: PermissionMenuType
  path: string | null
  perms: string | null
  sort_no: number
  visible: number
  status: number
  children?: PermissionResource[]
}

/** EP-077 角色权限 */
export interface RolePermissionData {
  role_id: string
  version: number
  menu_ids: string[]
  resources: PermissionResource[]
}

/** EP-078 替换角色权限 */
export interface RolePermissionUpdateRequest {
  menu_ids: string[]
  version: number
}

/** EP-078 替换角色权限 的响应：角色 ID 与替换后的新版本号。 */
export interface RolePermissionUpdateResult {
  role_id: string
  version: number
}

/** 数据范围枚举值 → 中文标签（角色管理页表格与授权抽屉展示用）。 */
export const DATA_SCOPE_LABELS: Record<DataScope, string> = {
  ALL: '全部数据',
  SELF: '本人数据',
  TEAM: '团队数据',
  GUIDED: '指导范围',
  ASSIGNED: '指派范围',
  ORGANIZATION: '指定组织',
  PROVINCE: '指定省份',
  EVENT: '指定比赛',
}

/** 数据范围下拉选项（角色创建/编辑弹窗的 el-select 数据源，顺序与枚举定义一致）。 */
export const DATA_SCOPE_OPTIONS: Array<{ value: DataScope; label: string }> = [
  { value: 'ALL', label: DATA_SCOPE_LABELS.ALL },
  { value: 'SELF', label: DATA_SCOPE_LABELS.SELF },
  { value: 'TEAM', label: DATA_SCOPE_LABELS.TEAM },
  { value: 'GUIDED', label: DATA_SCOPE_LABELS.GUIDED },
  { value: 'ASSIGNED', label: DATA_SCOPE_LABELS.ASSIGNED },
  { value: 'ORGANIZATION', label: DATA_SCOPE_LABELS.ORGANIZATION },
  { value: 'PROVINCE', label: DATA_SCOPE_LABELS.PROVINCE },
  { value: 'EVENT', label: DATA_SCOPE_LABELS.EVENT },
]

/** 用户类型下拉选项（EP-005 查询条件的 user_type 筛选项，同时用于列表展示翻译）。 */
export const USER_TYPE_OPTIONS: Array<{ value: string; label: string }> = [
  { value: 'STUDENT', label: '学生' },
  { value: 'TEACHER', label: '教师' },
  { value: 'REVIEWER', label: '评审专家' },
  { value: 'ADMIN', label: '管理员' },
]

/** 用户状态数值 → 中文标签（0=禁用，1=启用）。 */
export const USER_STATUS_LABELS: Record<number, string> = {
  0: '禁用',
  1: '启用',
}

/** 权限资源类型 → 中文标签（目录/菜单/按钮，用于权限树与资源页的标签展示）。 */
export const MENU_TYPE_LABELS: Record<PermissionMenuType, string> = {
  DIRECTORY: '目录',
  MENU: '菜单',
  BUTTON: '按钮',
}
