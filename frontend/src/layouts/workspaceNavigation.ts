import type { WorkspaceRole } from '../composables/useWorkspaceRole'

export interface WorkspaceNavItem {
  label: string
  to: string
  routeName: string
  matchPrefixes?: string[]
  exactPaths?: string[]
}

export interface AdminLocalNavItem {
  label: string
  to: string
  routeName: string
  anyPermissions: string[]
  matchPrefixes?: string[]
  exactPaths?: string[]
  pathPatterns?: RegExp[]
  exactOnly?: boolean
  editionTarget?: 'materials' | 'rubrics'
}

export interface AdminLocalSection {
  id: string
  title: string
  pathPrefixes: string[]
  items: AdminLocalNavItem[]
}

type CanFn = (permission: string) => boolean
type HasRouteFn = (routeName: string) => boolean
type HasRoleFn = (role: string) => boolean

const CONTEST_MANAGE_PERMISSIONS = [
  'contest:create',
  'contest:update',
  'edition:create',
  'edition:update',
  'edition:publish',
  'edition:milestone:create',
  'edition:milestone:update',
]

const TEAM_REVIEW_PERMISSIONS = [
  'team:approve',
  'team:eligibility:manage',
]

const REVIEW_MANAGE_PERMISSIONS = [
  'review:rubric:list',
  'review:rubric:create',
  'review:rubric:update',
  'review:rubric:delete',
  'review:assignment:list',
  'review:assignment:create',
  'review:assignment:view',
  'review:assignment:cancel',
  'review:progress:view',
  'review:result:view',
]

const ADMIN_BACKEND_PERMISSIONS = [
  'system:user:list',
  'system:role:list',
  'system:menu:list',
  'system:log:list',
  'organization:list',
  'school:list',
  'school:affiliation:list',
]

function canAny(can: CanFn, permissions: string[]): boolean {
  return permissions.some((permission) => can(permission))
}

export function canOpenAdminBackend(role: WorkspaceRole, can: CanFn): boolean {
  return role === 'ADMIN' && canAny(can, ADMIN_BACKEND_PERMISSIONS)
}

export function buildWorkspaceNavItems(
  role: WorkspaceRole,
  can: CanFn,
  hasRoute: HasRouteFn,
  hasRole: HasRoleFn = () => false,
): WorkspaceNavItem[] {
  const items: WorkspaceNavItem[] = [
    { label: '首页', to: '/', routeName: 'home' },
  ]

  if (role === 'STUDENT') {
    items.push({ label: '竞赛中心', to: '/contests', routeName: 'contest-list' })
    if (can('team:list')) {
      items.push({ label: '我的队伍', to: '/teams', routeName: 'teams' })
    }
    if (can('submission:list') && hasRoute('student-works')) {
      items.push({ label: '我的作品', to: '/works', routeName: 'student-works' })
    }
  }

  if (role === 'TEACHER') {
    if (can('team:approve')) {
      items.push({
        label: '报名确认',
        to: '/team-approvals',
        routeName: 'team-approvals',
      })
    }
    if (can('team:list')) {
      items.push({ label: '指导队伍', to: '/teams', routeName: 'teams' })
    }
  }

  if (role === 'ADMIN') {
    if (canAny(can, CONTEST_MANAGE_PERMISSIONS) && hasRoute('admin-contests')) {
      items.push({
        label: '赛事配置',
        to: '/admin/contests',
        routeName: 'admin-contests',
      })
    }
    if (canAny(can, TEAM_REVIEW_PERMISSIONS) && hasRoute('admin-team-registration')) {
      items.push({
        label: '报名与队伍',
        to: '/admin/team-registration',
        routeName: 'admin-team-registration',
        matchPrefixes: [
          '/admin/team-registration',
          '/admin/team-approvals',
          '/admin/editions/',
        ],
      })
    }
    if (canAny(can, REVIEW_MANAGE_PERMISSIONS) && hasRoute('admin-reviews')) {
      items.push({
        label: '作品与评审',
        to: '/admin/reviews',
        routeName: 'admin-reviews',
      })
    }
    if (canOpenAdminBackend(role, can) && hasRoute('admin-entry')) {
      items.push({
        label: '组织与权限',
        to: '/admin',
        routeName: 'admin-entry',
        exactPaths: ['/admin'],
        matchPrefixes: [
          '/admin/users',
          '/admin/roles',
          '/admin/menus',
          '/admin/operation-logs',
          '/admin/organizations',
          '/admin/schools',
          '/admin/school-affiliations',
        ],
      })
    }
  }

  if (
    role !== 'ADMIN'
    && (role === 'REVIEWER' || hasRole('REVIEWER'))
    && can('review:assignment:list')
    && hasRoute('reviewer-tasks')
  ) {
    items.push({ label: '评审任务', to: '/reviews', routeName: 'reviewer-tasks' })
  }

  return items
}

const ADMIN_LOCAL_SECTIONS: AdminLocalSection[] = [
  {
    id: 'contests',
    title: '赛事配置',
    pathPrefixes: ['/admin/contests'],
    items: [
      {
        label: '竞赛与届次',
        to: '/admin/contests',
        routeName: 'admin-contests',
        anyPermissions: CONTEST_MANAGE_PERMISSIONS,
        exactPaths: ['/admin/contests'],
        pathPatterns: [/^\/admin\/contests\/[^/]+\/editions$/],
        exactOnly: true,
      },
      {
        label: '作品材料',
        to: '/admin/contests',
        routeName: 'admin-edition-materials',
        anyPermissions: ['edition:update'],
        editionTarget: 'materials',
      },
      {
        label: '评分维度',
        to: '/admin/contests',
        routeName: 'admin-edition-rubrics',
        anyPermissions: ['review:rubric:list'],
        editionTarget: 'rubrics',
      },
    ],
  },
  {
    id: 'registration',
    title: '报名与队伍',
    pathPrefixes: [
      '/admin/team-registration',
      '/admin/team-approvals',
      '/admin/editions/',
    ],
    items: [
      {
        label: '报名与队伍',
        to: '/admin/team-registration',
        routeName: 'admin-team-registration',
        anyPermissions: TEAM_REVIEW_PERMISSIONS,
        matchPrefixes: [
          '/admin/team-registration',
          '/admin/team-approvals',
          '/admin/editions/',
        ],
      },
    ],
  },
  {
    id: 'reviews',
    title: '作品与评审',
    pathPrefixes: ['/admin/reviews'],
    items: [
      {
        label: '评审工作台',
        to: '/admin/reviews',
        routeName: 'admin-reviews',
        anyPermissions: REVIEW_MANAGE_PERMISSIONS,
      },
    ],
  },
  {
    id: 'organization',
    title: '组织管理',
    pathPrefixes: ['/admin/organizations', '/admin/schools', '/admin/school-affiliations'],
    items: [
      {
        label: '组织列表',
        to: '/admin/organizations',
        routeName: 'admin-organizations',
        anyPermissions: ['organization:list'],
      },
      {
        label: '学校目录',
        to: '/admin/schools',
        routeName: 'admin-schools',
        anyPermissions: ['school:list'],
      },
      {
        label: '学校归属审核',
        to: '/admin/school-affiliations',
        routeName: 'admin-school-affiliations',
        anyPermissions: ['school:affiliation:list'],
      },
    ],
  },
  {
    id: 'system',
    title: '账号与权限',
    pathPrefixes: ['/admin/users', '/admin/roles', '/admin/menus', '/admin/operation-logs'],
    items: [
      {
        label: '用户管理',
        to: '/admin/users',
        routeName: 'admin-users',
        anyPermissions: ['system:user:list'],
      },
      {
        label: '角色管理',
        to: '/admin/roles',
        routeName: 'admin-roles',
        anyPermissions: ['system:role:list'],
      },
      {
        label: '权限资源',
        to: '/admin/menus',
        routeName: 'admin-menus',
        anyPermissions: ['system:menu:list'],
      },
      {
        label: '日志审计',
        to: '/admin/operation-logs',
        routeName: 'admin-operation-logs',
        anyPermissions: ['system:log:list'],
      },
    ],
  },
]

const ADMIN_MANAGEMENT_PATH_PREFIXES = [
  '/admin/users',
  '/admin/roles',
  '/admin/menus',
  '/admin/operation-logs',
  '/admin/organizations',
  '/admin/schools',
  '/admin/school-affiliations',
]

function matchesPath(path: string, prefixes: string[] | undefined, fallback: string): boolean {
  const values = prefixes?.length ? prefixes : [fallback]
  return values.some((prefix) => path === prefix || path.startsWith(prefix))
}

export function isWorkspaceNavItemActive(
  path: string,
  item: WorkspaceNavItem,
): boolean {
  if (item.to === '/') return path === '/'
  if (item.exactPaths?.includes(path)) return true
  return matchesPath(path, item.matchPrefixes, item.to)
}

export function isAdminLocalNavItemActive(
  path: string,
  item: AdminLocalNavItem,
): boolean {
  if (item.exactOnly) {
    return item.exactPaths?.includes(path) === true
      || item.pathPatterns?.some((pattern) => pattern.test(path)) === true
  }
  return matchesPath(path, item.matchPrefixes, item.to)
}

export function isAdminManagementPath(path: string): boolean {
  return path === '/admin' || ADMIN_MANAGEMENT_PATH_PREFIXES.some(
    (prefix) => path === prefix || path.startsWith(`${prefix}/`),
  )
}

export function resolveAdminLocalSections(
  path: string,
  can: CanFn,
  hasRoute: HasRouteFn,
): AdminLocalSection[] {
  const sections = isAdminManagementPath(path)
    ? ADMIN_LOCAL_SECTIONS.filter((section) => (
      section.id === 'organization' || section.id === 'system'
    ))
    : ADMIN_LOCAL_SECTIONS.filter((candidate) => (
      candidate.pathPrefixes.some((prefix) => path === prefix || path.startsWith(prefix))
    ))

  return sections.map((section) => ({
    ...section,
    items: section.items.flatMap((item) => {
      if (!hasRoute(item.routeName) || !canAny(can, item.anyPermissions)) {
        return []
      }
      const contextualTarget = item.editionTarget
        ? resolveEditionTarget(path, item.editionTarget)
        : null
      if (item.editionTarget && !contextualTarget) return []
      const to = contextualTarget ?? item.to
      return [{
        ...item,
        to,
        matchPrefixes: contextualTarget ? [contextualTarget] : item.matchPrefixes,
      }]
    }),
  })).filter((section) => section.items.length > 0)
}

function resolveEditionTarget(
  path: string,
  target: 'materials' | 'rubrics',
): string | null {
  const match = path.match(
    /^\/admin\/contests\/([^/]+)\/editions\/([^/]+)(?:\/(?:materials|rubrics))?$/,
  )
  if (!match) return null
  const [, contestId, editionId] = match
  return `/admin/contests/${contestId}/editions/${editionId}/${target}`
}
