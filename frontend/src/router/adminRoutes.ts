import type { RouteRecordRaw } from 'vue-router'

export const adminChildRoutes: RouteRecordRaw[] = [
  {
    path: '',
    name: 'admin-entry',
    component: () => import('../views/admin/AdminEntryPage.vue'),
    meta: {
      requiresAuth: true,
      title: '组织与权限',
    },
  },
  {
    path: 'users',
    name: 'admin-users',
    component: () => import('../views/admin/UserManagementPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['system:user:list'],
      title: '用户管理',
    },
  },
  {
    path: 'roles',
    name: 'admin-roles',
    component: () => import('../views/admin/RoleManagementPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['system:role:list'],
      title: '角色管理',
    },
  },
  {
    path: 'menus',
    name: 'admin-menus',
    component: () => import('../views/admin/PermissionResourcePage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['system:menu:list'],
      title: '权限资源',
    },
  },
  {
    path: 'operation-logs',
    name: 'admin-operation-logs',
    component: () => import('../views/admin/OperationLogPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['system:log:list'],
      title: '日志审计',
    },
  },
  {
    path: 'organizations',
    name: 'admin-organizations',
    component: () => import('../views/admin/OrganizationManagementPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['organization:list'],
      title: '组织列表',
    },
  },
  {
    path: 'schools',
    name: 'admin-schools',
    component: () => import('../views/common/SchoolDirectoryPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['school:list'],
      title: '学校目录',
    },
  },
  {
    path: 'school-affiliations',
    name: 'admin-school-affiliations',
    component: () => import('../views/admin/SchoolAffiliationReviewPage.vue'),
    meta: {
      requiresAuth: true,
      permissions: ['school:affiliation:list'],
      title: '学校归属审核',
    },
  },
  {
    path: 'contests',
    name: 'admin-contests',
    component: () => import('../views/admin/ContestManagementPage.vue'),
    meta: {
      requiresAuth: true,
      anyPermissions: [
        'contest:create',
        'contest:update',
        'edition:create',
        'edition:update',
        'edition:publish',
        'edition:milestone:create',
        'edition:milestone:update',
      ],
      title: '竞赛管理',
    },
  },
  {
    path: 'team-approvals',
    name: 'admin-team-approvals',
    redirect: (to) => {
      const editionId = typeof to.query.edition_id === 'string'
        ? to.query.edition_id
        : ''
      return editionId
        ? {
            name: 'admin-team-registration',
            query: { edition_id: editionId, tab: 'approval' },
          }
        : { name: 'admin-team-registration' }
    },
    meta: {
      requiresAuth: true,
      permissions: ['team:approve'],
      title: '报名终审',
    },
  },
  {
    path: 'team-registration',
    name: 'admin-team-registration',
    component: () => import('../views/admin/team/TeamRegistrationWorkspacePage.vue'),
    meta: {
      requiresAuth: true,
      anyPermissions: ['team:approve', 'team:eligibility:manage'],
      title: '报名与队伍',
    },
  },
  {
    path: 'reviews',
    name: 'admin-reviews',
    component: () => import('../views/admin/review/AdminReviewWorkspacePage.vue'),
    meta: {
      requiresAuth: true,
      anyPermissions: [
        'review:rubric:list',
        'review:assignment:list',
        'review:assignment:create',
        'review:progress:view',
        'review:result:view',
      ],
      title: '作品与评审',
    },
  },
  {
    path: 'reviews/:editionId/assignments',
    name: 'admin-review-assignments',
    redirect: (to) => ({
      name: 'admin-reviews',
      query: { edition_id: to.params.editionId, tab: 'assignments' },
    }),
    meta: {
      requiresAuth: true,
      title: '评委分配',
    },
  },
  {
    path: 'reviews/:editionId/progress',
    name: 'admin-review-progress',
    redirect: (to) => ({
      name: 'admin-reviews',
      query: { edition_id: to.params.editionId, tab: 'progress' },
    }),
    meta: {
      requiresAuth: true,
      title: '评审进度',
    },
  },
  {
    path: 'editions/:editionId/entry-grants',
    name: 'admin-entry-grants',
    redirect: (to) => ({
      name: 'admin-team-registration',
      query: {
        edition_id: String(to.params.editionId ?? ''),
        tab: 'grants',
      },
    }),
    meta: {
      requiresAuth: true,
      permissions: ['team:eligibility:manage'],
      title: '比赛资格名单',
    },
  },
  {
    path: 'contests/:contestId/editions',
    name: 'admin-contest-editions',
    component: () => import('../views/admin/EditionEditorPage.vue'),
    meta: {
      requiresAuth: true,
      anyPermissions: [
        'edition:create',
        'edition:update',
        'edition:publish',
        'edition:milestone:create',
        'edition:milestone:update',
        'review:rubric:list',
      ],
      title: '届次配置',
    },
  },
  {
    path: 'contests/:contestId/editions/:editionId/materials',
    name: 'admin-edition-materials',
    redirect: (to) => ({
      name: 'admin-contest-editions',
      params: { contestId: to.params.contestId },
      query: { edition_id: to.params.editionId, tab: 'materials' },
    }),
    meta: {
      requiresAuth: true,
      permissions: ['edition:update'],
      title: '作品材料',
    },
  },
  {
    path: 'contests/:contestId/editions/:editionId/rubrics',
    name: 'admin-edition-rubrics',
    redirect: (to) => ({
      name: 'admin-contest-editions',
      params: { contestId: to.params.contestId },
      query: { edition_id: to.params.editionId, tab: 'rubrics' },
    }),
    meta: {
      requiresAuth: true,
      permissions: ['review:rubric:list'],
      title: '评分维度',
    },
  },
]
