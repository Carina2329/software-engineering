import type { AxiosRequestConfig } from 'axios'
import request, { ApiError, getApiErrorMessage } from './request'
import type {
  PermissionResource,
  Role,
  RoleCreateRequest,
  RolePermissionData,
  RolePermissionUpdateRequest,
  RolePermissionUpdateResult,
  RoleUpdateRequest,
  RoleUpdateResult,
  UserItem,
  UserListData,
  UserListQuery,
  UserPatchRequest,
  UserPatchResult,
} from '../types/rbac'

/**
 * RBAC 接口封装（角色管理、角色授权、权限资源树、用户管理）。
 * 全部真实请求复用公共 request 实例；Mock 仅由环境变量 VITE_USE_MOCK 控制。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属层次：前端 RBAC 权限 → API 封装层（被 views/admin/RoleManagementPage.vue、
 *       UserManagementPage.vue、PermissionResourcePage.vue 调用）。</li>
 *   <li>公共请求实例：`code`（Axios 实例 baseURL 已含 `code`，自动携带 Access Token，
 *       并统一把后端 `{code,message,data,trace_id}` 拆包成 data / 抛出 `link`）。</li>
 *   <li>本文件导出的 9 个接口函数与后端 EP 一一对应：
 *       <ol>
 *         <li>`link` → EP-005 GET /api/v1/users（权限 system:user:list）</li>
 *         <li>`link` → EP-007 PATCH /api/v1/users/{user_id}（权限 system:user:update，必带 Idempotency-Key）</li>
 *         <li>`link` → EP-073 GET /api/v1/roles（权限 system:role:list）</li>
 *         <li>`link` → EP-074 POST /api/v1/roles（权限 system:role:create，必带 Idempotency-Key）</li>
 *         <li>`link` → EP-075 PATCH /api/v1/roles/{role_id}（权限 system:role:update，必带 Idempotency-Key）</li>
 *         <li>`link` → EP-076 GET /api/v1/menus（权限 system:menu:list）</li>
 *         <li>`link` → EP-077 GET /api/v1/roles/{role_id}/menus（权限 system:role:list）</li>
 *         <li>`link` → EP-078 PUT /api/v1/roles/{role_id}/menus（权限 system:role:authorize，必带 Idempotency-Key）</li>
 *         <li>`link` → EP-008 GET /api/v1/menus/current（登录即可，返回当前用户菜单树）</li>
 *       </ol>
 *   </li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ul>
 *   <li>真实/Mock 双通道：每个导出函数都用 `code` 选择实现；
 *       USE_MOCK 在模块加载时由 VITE_USE_MOCK 一次性求值（见下），生产构建固定走真实后端。</li>
 *   <li>统一错误口径：所有导出函数都包在 `link` 内，`link`（后端业务码/HTTP 状态）原样上抛，
 *       其他异常转成带通用文案的 ApiError，保证页面只需要处理一种错误类型。</li>
 *   <li>幂等：4 个写接口（EP-007/074/075/078）通过 `link` 把客户端生成的 UUID
 *       （`link`，≤64 字符）放进请求头 Idempotency-Key；同键同内容重放返回首次结果，
 *       同键不同内容由后端返回冲突。</li>
 *   <li>乐观锁：updateUser / updateRole / updateRolePermissions 的请求体都携带 version，
 *       后端以此做 WHERE version=? 条件更新，版本落后返回 HTTP 409 + 业务码 20001。</li>
 *   <li>路径参数不在此处做 URL 编码（userId / roleId 来自后端数字 ID）。</li>
 * </ul>
 */
/** 是否启用前端 Mock：仅当环境变量 VITE_USE_MOCK 严格等于字符串 'true' 时为真（模块加载时求值一次）。 */
const USE_MOCK = import.meta.env.VITE_USE_MOCK === 'true'

/** 把任意异常转换为可直接展示的中文文案（复用公共工具 getApiErrorMessage）。 */
export const getErrorMessage = getApiErrorMessage

/** 对公共 request 实例 GET 的类型化薄封装：后端统一响应已由 request 拦截器拆包为 data。 */
const get = <T>(url: string, config?: AxiosRequestConfig): Promise<T> =>
  request.get(url, config) as unknown as Promise<T>

/** 对公共 request 实例 POST 的类型化薄封装（url 为去掉 /api/v1 前缀后的相对路径）。 */
const post = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.post(url, data, config) as unknown as Promise<T>

/** 对公共 request 实例 PATCH 的类型化薄封装（部分更新，如 EP-007 / EP-075）。 */
const patch = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.patch(url, data, config) as unknown as Promise<T>

/** 对公共 request 实例 PUT 的类型化薄封装（全量替换，如 EP-078 角色权限集合）。 */
const put = <T>(url: string, data: unknown, config?: AxiosRequestConfig): Promise<T> =>
  request.put(url, data, config) as unknown as Promise<T>

/**
 * 统一执行一次 API 调用并归一化错误。
 * 实现：await action()；若抛出的是 ApiError（已带 code/status/message）直接透传，
 * 否则包装成 ApiError(通用文案, { details: 原始异常 })，页面层只需判断 ApiError。
 */
const respond = async <T>(action: () => T | Promise<T>): Promise<T> => {
  try {
    return await action()
  } catch (error) {
    if (error instanceof ApiError) {
      throw error
    }
    throw new ApiError(getApiErrorMessage(error), { details: error })
  }
}

/** 客户端幂等键，满足 Idempotency-Key 最长 64 字符约束 */
export const createIdempotencyKey = (): string => crypto.randomUUID()

/** 把 Idempotency-Key 组装成 Axios 请求配置（后端约定请求头名 Idempotency-Key）。 */
const idempotencyConfig = (idempotencyKey: string): AxiosRequestConfig => ({
  headers: { 'Idempotency-Key': idempotencyKey },
})

/** Mock 专用：模拟后端乐观锁/唯一键冲突（HTTP 409 + 业务码 20001 BUSINESS_CONFLICT）。 */
const mockConflict = (message: string): never => {
  throw new ApiError(message, { code: 20001, status: 409 })
}

/** Mock 专用：模拟后端资源不存在（HTTP 404 + 业务码 30001 NOT_FOUND）。 */
const mockNotFound = (message: string): never => {
  throw new ApiError(message, { status: 404 })
}

// ---------------------------------------------------------------------------
// Mock 数据（仅 VITE_USE_MOCK=true 时使用，结构与后端 EP 响应字段一致）
// ---------------------------------------------------------------------------

/** 切换 Mock 当前登录角色：ADMIN 可见全部菜单，STUDENT 只能看到文件中心 */
const MOCK_CURRENT_ROLE_CODE = 'ADMIN'

const mockRoles: Role[] = [
  { id: 'r-admin', role_code: 'ADMIN', role_name: '系统管理员', data_scope: 'ALL', version: 1 },
  { id: 'r-student', role_code: 'STUDENT', role_name: '学生', data_scope: 'SELF', version: 1 },
  { id: 'r-teacher', role_code: 'TEACHER', role_name: '教师', data_scope: 'TEAM', version: 1 },
  { id: 'r-reviewer', role_code: 'REVIEWER', role_name: '评审专家', data_scope: 'ASSIGNED', version: 1 },
]

const mockUsers: UserItem[] = [
  { id: 'u-1', username: 'admin_demo', real_name: '演示管理员', user_type: 'ADMIN', status: 1, role_codes: ['ADMIN'], version: 1 },
  { id: 'u-2', username: 'student_a', real_name: '学生甲', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-3', username: 'student_b', real_name: '学生乙', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-4', username: 'student_c', real_name: '学生丙', user_type: 'STUDENT', status: 0, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-5', username: 'student_d', real_name: '学生丁', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-6', username: 'student_e', real_name: '学生戊', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-7', username: 'student_f', real_name: '学生己', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-8', username: 'student_g', real_name: '学生庚', user_type: 'STUDENT', status: 1, role_codes: ['STUDENT'], version: 1 },
  { id: 'u-9', username: 'teacher_a', real_name: '教师甲', user_type: 'TEACHER', status: 1, role_codes: ['TEACHER'], version: 1 },
  { id: 'u-10', username: 'teacher_b', real_name: '教师乙', user_type: 'TEACHER', status: 0, role_codes: ['TEACHER'], version: 1 },
  { id: 'u-11', username: 'reviewer_a', real_name: '评审甲', user_type: 'REVIEWER', status: 1, role_codes: ['REVIEWER'], version: 1 },
  { id: 'u-12', username: 'reviewer_b', real_name: '评审乙', user_type: 'REVIEWER', status: 1, role_codes: ['REVIEWER'], version: 1 },
]

const mockMenuTree: PermissionResource[] = [
  {
    id: 'm-system',
    parent_id: null,
    menu_name: '系统管理',
    menu_type: 'DIRECTORY',
    path: '/admin',
    perms: null,
    sort_no: 10,
    visible: 1,
    status: 1,
    children: [
      {
        id: 'm-user',
        parent_id: 'm-system',
        menu_name: '用户管理',
        menu_type: 'MENU',
        path: '/admin/users',
        perms: 'system:user:list',
        sort_no: 10,
        visible: 1,
        status: 1,
        children: [
          { id: 'm-user-create', parent_id: 'm-user', menu_name: '创建用户', menu_type: 'BUTTON', path: null, perms: 'system:user:create', sort_no: 5, visible: 0, status: 1 },
          { id: 'm-user-update', parent_id: 'm-user', menu_name: '修改用户角色', menu_type: 'BUTTON', path: null, perms: 'system:user:update', sort_no: 10, visible: 0, status: 1 },
        ],
      },
      {
        id: 'm-role',
        parent_id: 'm-system',
        menu_name: '角色管理',
        menu_type: 'MENU',
        path: '/admin/roles',
        perms: 'system:role:list',
        sort_no: 20,
        visible: 1,
        status: 1,
        children: [
          { id: 'm-role-create', parent_id: 'm-role', menu_name: '创建角色', menu_type: 'BUTTON', path: null, perms: 'system:role:create', sort_no: 10, visible: 0, status: 1 },
          { id: 'm-role-update', parent_id: 'm-role', menu_name: '修改角色', menu_type: 'BUTTON', path: null, perms: 'system:role:update', sort_no: 20, visible: 0, status: 1 },
          { id: 'm-role-authorize', parent_id: 'm-role', menu_name: '角色授权', menu_type: 'BUTTON', path: null, perms: 'system:role:authorize', sort_no: 30, visible: 0, status: 1 },
        ],
      },
      {
        id: 'm-menu',
        parent_id: 'm-system',
        menu_name: '权限资源',
        menu_type: 'MENU',
        path: '/admin/menus',
        perms: 'system:menu:list',
        sort_no: 30,
        visible: 1,
        status: 1,
        children: [],
      },
      {
        id: 'm-log',
        parent_id: 'm-system',
        menu_name: '日志审计',
        menu_type: 'MENU',
        path: '/admin/operation-logs',
        perms: 'system:log:list',
        sort_no: 40,
        visible: 1,
        status: 1,
        children: [],
      },
    ],
  },
  {
    id: 'm-file',
    parent_id: null,
    menu_name: '文件中心',
    menu_type: 'DIRECTORY',
    path: '/file-center',
    perms: null,
    sort_no: 20,
    visible: 1,
    status: 1,
    children: [
      {
        id: 'm-file-center',
        parent_id: 'm-file',
        menu_name: '文件管理',
        menu_type: 'MENU',
        path: '/file-center',
        perms: null,
        sort_no: 10,
        visible: 1,
        status: 1,
        children: [
          { id: 'm-file-upload', parent_id: 'm-file-center', menu_name: '上传文件', menu_type: 'BUTTON', path: null, perms: 'file:upload', sort_no: 10, visible: 0, status: 1 },
          { id: 'm-file-download', parent_id: 'm-file-center', menu_name: '下载文件', menu_type: 'BUTTON', path: null, perms: 'file:download', sort_no: 20, visible: 0, status: 1 },
        ],
      },
    ],
  },
]

const mockRoleMenuIds: Record<string, string[]> = {
  'r-admin': [
    'm-system', 'm-user', 'm-user-create', 'm-user-update', 'm-role', 'm-role-create', 'm-role-update', 'm-role-authorize', 'm-menu', 'm-log',
    'm-file', 'm-file-center', 'm-file-upload', 'm-file-download',
  ],
  'r-student': ['m-file', 'm-file-center', 'm-file-upload', 'm-file-download'],
  'r-teacher': ['m-file', 'm-file-center', 'm-file-upload', 'm-file-download'],
  'r-reviewer': ['m-file', 'm-file-center', 'm-file-download'],
}

let roleCounter = 100

/** Mock：浅拷贝角色对象，避免页面修改返回值时污染 mockRoles。 */
const cloneRole = (role: Role): Role => ({ ...role })

/** Mock：拷贝用户对象并复制 role_codes 数组（防止外部改数组引用）。 */
const cloneUser = (user: UserItem): UserItem => ({ ...user, role_codes: [...user.role_codes] })

/** Mock：递归拷贝权限资源树（含 children）。 */
const cloneResource = (resource: PermissionResource): PermissionResource => ({
  ...resource,
  children: resource.children?.map(cloneResource),
})

/** Mock：返回整棵权限资源树的深拷贝（对应 EP-076 / EP-077 响应中的 resources 字段）。 */
const cloneMenuTree = (): PermissionResource[] => mockMenuTree.map(cloneResource)

/** Mock：按“已授权资源 ID 集合”过滤权限树，并递归过滤子节点（对应后端按角色聚合菜单的逻辑）。 */
const filterAllowedTree = (nodes: PermissionResource[], allowed: Set<string>): PermissionResource[] =>
  nodes.flatMap((node) => {
    if (!allowed.has(node.id)) return []
    const children = filterAllowedTree(node.children ?? [], allowed)
    return [{ ...node, children }]
  })

/** Mock：按角色编码构造当前用户菜单树（对应 EP-008；找不到角色时回退到 student 角色）。 */
const buildCurrentMenus = (roleCode: string): PermissionResource[] => {
  const role = mockRoles.find((item) => item.role_code === roleCode) ?? mockRoles[1]
  const allowed = new Set(mockRoleMenuIds[role.id] ?? [])
  return filterAllowedTree(mockMenuTree, allowed)
}

/** Mock：EP-005 分页查询用户。支持 username 包含匹配、user_type 精确匹配、status 精确匹配；page 默认 1，size 默认 20。 */
const mockListUsers = (params: UserListQuery): UserListData => {
  const page = params.page && params.page > 0 ? params.page : 1
  const size = params.size && params.size > 0 ? params.size : 20
  const filtered = mockUsers.filter((user) => {
    if (params.username && !user.username.includes(params.username)) return false
    if (params.user_type && user.user_type !== params.user_type) return false
    if (params.status !== undefined && user.status !== params.status) return false
    return true
  })
  const start = (page - 1) * size
  const items = filtered.slice(start, start + size).map(cloneUser)
  return { items, total: filtered.length, page, size, has_more: start + items.length < filtered.length }
}

/** Mock：EP-007 修改用户状态/角色。校验 version 一致（否则 409+20001），自增 version 后返回 {id, version}。 */
const mockUpdateUser = (userId: string, payload: UserPatchRequest): UserPatchResult => {
  const user = mockUsers.find((item) => item.id === userId)
  if (!user) return mockNotFound('用户不存在')
  if (payload.version !== user.version) mockConflict('数据已被他人修改，请刷新后重试')
  if (payload.status !== undefined) user.status = payload.status
  if (payload.role_codes) user.role_codes = [...payload.role_codes]
  user.version += 1
  return { id: user.id, version: user.version }
}

/** Mock：EP-074 创建角色。校验 role_code 唯一（冲突 409+20001），新角色初始 version=0，并初始化空权限集合。 */
const mockCreateRole = (payload: RoleCreateRequest): Role => {
  if (mockRoles.some((role) => role.role_code === payload.role_code)) mockConflict('角色编码已存在')
  roleCounter += 1
  const role: Role = {
    id: `r-${roleCounter}`,
    role_code: payload.role_code,
    role_name: payload.role_name,
    data_scope: payload.data_scope,
    version: 0,
  }
  mockRoles.push(role)
  mockRoleMenuIds[role.id] = []
  return cloneRole(role)
}

/** Mock：EP-075 修改角色。校验存在性与 version（否则 404 / 409+20001），可改 role_name、data_scope，version+1。 */
const mockUpdateRole = (roleId: string, payload: RoleUpdateRequest): RoleUpdateResult => {
  const role = mockRoles.find((item) => item.id === roleId)
  if (!role) return mockNotFound('角色不存在')
  if (payload.version !== role.version) mockConflict('数据已被他人修改，请刷新后重试')
  if (payload.role_name !== undefined) role.role_name = payload.role_name
  if (payload.data_scope !== undefined) role.data_scope = payload.data_scope
  role.version += 1
  return { id: role.id, version: role.version }
}

/** Mock：EP-077 查询角色权限。返回 {role_id, version, menu_ids(当前已授权资源 ID), resources(全量资源树)}。 */
const mockGetRolePermissions = (roleId: string): RolePermissionData => {
  const role = mockRoles.find((item) => item.id === roleId)
  if (!role) return mockNotFound('角色不存在')
  return {
    role_id: role.id,
    version: role.version,
    menu_ids: [...(mockRoleMenuIds[role.id] ?? [])],
    resources: cloneMenuTree(),
  }
}

/** Mock：EP-078 替换角色权限。校验存在性与 version，整体覆盖角色权限集合 menu_ids，并 version+1 返回 {role_id, version}。 */
const mockUpdateRolePermissions = (roleId: string, payload: RolePermissionUpdateRequest): RolePermissionUpdateResult => {
  const role = mockRoles.find((item) => item.id === roleId)
  if (!role) return mockNotFound('角色不存在')
  if (payload.version !== role.version) mockConflict('数据已被他人修改，请刷新后重试')
  mockRoleMenuIds[role.id] = [...payload.menu_ids]
  role.version += 1
  return { role_id: role.id, version: role.version }
}

// ---------------------------------------------------------------------------
// 对外接口
// ---------------------------------------------------------------------------

/**
 * EP-005 分页查询用户。
 * 调用接口：GET /api/v1/users?page&size&username&user_type&status（后端 UserController#listUsers，需权限 system:user:list）。
 * 实现：真实模式把查询参数放进 Axios params，经公共 request 拆包后直接返回 UserPageVO 结构
 * {items, total, page, size, has_more}；Mock 模式走 mockListUsers 做内存筛选与分页。
 */
export const listUsers = (params: UserListQuery): Promise<UserListData> =>
  respond(() => (USE_MOCK ? mockListUsers(params) : get<UserListData>('/users', { params })))

/**
 * EP-007 修改用户状态和角色。
 * 调用接口：PATCH /api/v1/users/{user_id}（后端 UserController#updateUserAccess，需权限 system:user:update）。
 * 请求体 payload 携带 status/role_codes 与乐观锁 version；请求头 Idempotency-Key = idempotencyKey。
 * 实现：真实模式 patch(`/users/${userId}`, payload, 幂等头)；Mock 模式走 mockUpdateUser。
 * 返回 {id, version}（新版本号）；version 过期或角色编码重复时后端返回 409。
 */
export const updateUser = (userId: string, payload: UserPatchRequest, idempotencyKey: string): Promise<UserPatchResult> =>
  respond(() =>
    USE_MOCK
      ? mockUpdateUser(userId, payload)
      : patch<UserPatchResult>(`/users/${userId}`, payload, idempotencyConfig(idempotencyKey)),
  )

/**
 * EP-073 查询角色列表。
 * 调用接口：GET /api/v1/roles（后端 RoleController#listRoles，需权限 system:role:list）。
 * 实现：真实模式直接 GET '/roles'，返回 RoleVO[]（含 id/role_code/role_name/data_scope/version）；Mock 模式返回 mockRoles 拷贝。
 */
export const listRoles = (): Promise<Role[]> =>
  respond(() => (USE_MOCK ? mockRoles.map(cloneRole) : get<Role[]>('/roles')))

/**
 * EP-074 创建角色。
 * 调用接口：POST /api/v1/roles（后端 RoleController#createRole，需权限 system:role:create）。
 * 请求体 payload = {role_code, role_name, data_scope}；请求头 Idempotency-Key = idempotencyKey。
 * 返回新建 RoleVO；role_code 重复时后端返回 409 冲突。
 */
export const createRole = (payload: RoleCreateRequest, idempotencyKey: string): Promise<Role> =>
  respond(() =>
    USE_MOCK ? mockCreateRole(payload) : post<Role>('/roles', payload, idempotencyConfig(idempotencyKey)),
  )

/**
 * EP-075 修改角色。
 * 调用接口：PATCH /api/v1/roles/{role_id}（后端 RoleController#updateRole，需权限 system:role:update）。
 * 请求体 payload 含 role_name/data_scope/version；请求头 Idempotency-Key = idempotencyKey。
 * 返回 {id, version}；version 过期返回 409；数据范围变化时后端在提交后撤销该角色下全部用户会话。
 */
export const updateRole = (roleId: string, payload: RoleUpdateRequest, idempotencyKey: string): Promise<RoleUpdateResult> =>
  respond(() =>
    USE_MOCK
      ? mockUpdateRole(roleId, payload)
      : patch<RoleUpdateResult>(`/roles/${roleId}`, payload, idempotencyConfig(idempotencyKey)),
  )

/**
 * EP-076 查询全量权限资源树。
 * 调用接口：GET /api/v1/menus（后端 PermissionResourceController#listResources，需权限 system:menu:list）。
 * 实现：返回 PermissionResource[] 三级树（DIRECTORY 目录 → MENU 菜单 → BUTTON 按钮/API 权限），供管理端勾选授权。
 */
export const getMenuTree = (): Promise<PermissionResource[]> =>
  respond(() => (USE_MOCK ? cloneMenuTree() : get<PermissionResource[]>('/menus')))

/**
 * EP-077 查询角色权限。
 * 调用接口：GET /api/v1/roles/{role_id}/menus（后端 RoleController#getRolePermissions，需权限 system:role:list）。
 * 返回 RolePermissionData = {role_id, version, menu_ids(该角色已拥有的资源 ID 列表), resources(全量资源树)}；
 * 页面用 version 作为随后 EP-078 提交的乐观锁版本。
 */
export const getRolePermissions = (roleId: string): Promise<RolePermissionData> =>
  respond(() =>
    USE_MOCK ? mockGetRolePermissions(roleId) : get<RolePermissionData>(`/roles/${roleId}/menus`),
  )

/**
 * EP-078 替换角色权限（整体覆盖式授权）。
 * 调用接口：PUT /api/v1/roles/{role_id}/menus（后端 RoleController#replaceRolePermissions，需权限 system:role:authorize）。
 * 请求体 payload = {menu_ids, version}；请求头 Idempotency-Key = idempotencyKey。
 * 后端在一个 MySQL 事务中“更新角色版本 + 删除旧 sys_role_menu + 批量写入新关联”，提交后撤销该角色下所有用户会话；
 * 返回 {role_id, version}。
 */
export const updateRolePermissions = (
  roleId: string,
  payload: RolePermissionUpdateRequest,
  idempotencyKey: string,
): Promise<RolePermissionUpdateResult> =>
  respond(() =>
    USE_MOCK
      ? mockUpdateRolePermissions(roleId, payload)
      : put<RolePermissionUpdateResult>(`/roles/${roleId}/menus`, payload, idempotencyConfig(idempotencyKey)),
  )

/**
 * EP-008 查询当前登录用户的菜单树。
 * 调用接口：GET /api/v1/menus/current（后端 PermissionResourceController#currentMenus，登录即可）。
 * 实现：后端按当前用户角色合并 sys_role_menu 后返回目录/菜单/按钮树，前端据此渲染侧边导航与按钮权限；
 * Mock 模式按 MOCK_CURRENT_ROLE_CODE 返回过滤后的菜单树。
 */
export const getCurrentMenus = (): Promise<PermissionResource[]> =>
  respond(() => (USE_MOCK ? buildCurrentMenus(MOCK_CURRENT_ROLE_CODE) : get<PermissionResource[]>('/menus/current')))
