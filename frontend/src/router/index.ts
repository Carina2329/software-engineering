import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '../stores/auth'

declare module 'vue-router' {
  interface RouteMeta {
    requiresAuth?: boolean
    guestOnly?: boolean
    permissions?: string[]
    anyPermissions?: string[]
    title?: string
  }
}

const router = createRouter({
  history: createWebHashHistory(),
  routes: [
    {
      path: '/',
      component: () => import('../layouts/WorkspaceLayout.vue'),
      meta: {
        requiresAuth: true,
        title: '学科竞赛平台',
      },
      children: [
        {
          path: '',
          name: 'home',
          component: () => import('../views/common/RoleHomePage.vue'),
          meta: {
            requiresAuth: true,
            title: '首页',
          },
        },
        {
          path: 'profile',
          name: 'profile',
          component: () => import('../views/common/ProfilePage.vue'),
          meta: {
            requiresAuth: true,
            title: '个人资料',
          },
        },
        {
          path: 'contests',
          name: 'contest-list',
          component: () => import('../views/common/ContestListPage.vue'),
          meta: {
            requiresAuth: true,
            title: '竞赛中心',
          },
        },
        {
          path: 'contests/:editionId',
          name: 'edition-detail',
          component: () => import('../views/common/EditionDetailPage.vue'),
          meta: {
            requiresAuth: true,
            title: '届次详情',
          },
        },
        {
          path: 'teams',
          name: 'teams',
          component: () => import('../views/team/TeamCenterPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['team:list'],
            title: '我的参赛队伍',
          },
        },
        {
          path: 'teams/:teamId/work',
          name: 'team-work',
          component: () => import('../views/team/TeamWorkPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['submission:create'],
            title: '作品提交',
          },
        },
        {
          path: 'teams/:teamId/work-history',
          name: 'team-work-history',
          component: () => import('../views/team/TeamWorkReadonlyPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['submission:list', 'submission:view'],
            title: '作品版本',
          },
        },
        {
          path: 'teams/:teamId',
          name: 'team-detail',
          component: () => import('../views/team/TeamDetailPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['team:view'],
            title: '队伍详情',
          },
        },
        {
          path: 'team-approvals',
          name: 'team-approvals',
          component: () => import('../views/team/TeacherApprovalPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['team:approve'],
            title: '教师确认',
          },
        },
        {
          path: 'schools',
          name: 'schools',
          component: () => import('../views/common/SchoolDirectoryPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['school:list'],
            title: '学校目录',
          },
        },
      ],
    },
    {
      path: '/login',
      name: 'login',
      component: () => import('../views/common/LoginPage.vue'),
      meta: {
        guestOnly: true,
        title: '登录',
      },
    },
    {
      path: '/register',
      name: 'register',
      component: () => import('../views/common/RegisterPage.vue'),
      meta: {
        guestOnly: true,
        title: '注册',
      },
    },
    {
      path: '/password-reset',
      name: 'password-reset',
      component: () => import('../views/common/PasswordResetPage.vue'),
      meta: {
        guestOnly: true,
        title: '找回密码',
      },
    },
    {
      path: '/admin',
      component: () => import('../layouts/AdminLayout.vue'),
      meta: {
        requiresAuth: true,
        title: '权限管理',
      },
      children: [
        {
          path: '',
          name: 'admin-entry',
          component: () => import('../views/admin/AdminEntryPage.vue'),
          meta: {
            requiresAuth: true,
            title: '管理后台',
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
          path: 'organizations',
          name: 'admin-organizations',
          component: () => import('../views/admin/OrganizationManagementPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['organization:list'],
            title: '组织与学校',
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
          component: () => import('../views/admin/team/TeamApprovalPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['team:approve'],
            title: '报名终审',
          },
        },
        {
          path: 'team-registration',
          name: 'admin-team-registration',
          component: () => import('../views/admin/team/TeamRegistrationEntryPage.vue'),
          meta: {
            requiresAuth: true,
            anyPermissions: ['team:approve', 'team:eligibility:manage'],
            title: '报名组织',
          },
        },
        {
          path: 'editions/:editionId/entry-grants',
          name: 'admin-entry-grants',
          component: () => import('../views/admin/team/EntryGrantManagementPage.vue'),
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
            ],
            title: '届次配置',
          },
        },
      ],
    },
    {
      path: '/dashboard',
      name: 'dashboard',
      component: () => import('../views/admin/DashboardPage.vue'),
      meta: {
        requiresAuth: true,
        permissions: ['dashboard:view'],
        title: '平台运行总览',
      },
    },
    {
      path: '/403',
      name: 'forbidden',
      component: () => import('../views/common/ForbiddenPage.vue'),
      meta: {
        requiresAuth: true,
        title: '无权访问',
      },
    },
    {
      path: '/:pathMatch(.*)*',
      redirect: '/',
    },
  ],
  scrollBehavior: () => ({ top: 0 }),
})

router.beforeEach(async (to) => {
  const auth = useAuthStore()

  // 登录、注册、找回密码等公开页面不主动恢复旧会话。
  // 否则用户明确打开登录页时，会被 Refresh Cookie 再次送回旧账号页面。
  if (!to.meta.guestOnly) {
    await auth.ensureInitialized()
  }

  if (to.meta.requiresAuth && !auth.isAuthenticated) {
    return {
      name: 'login',
      query: {
        redirect: to.fullPath,
      },
    }
  }

  if (to.meta.guestOnly && auth.isAuthenticated) {
    return { name: 'home' }
  }

  const requiredPermissions = to.meta.permissions ?? []
  if (requiredPermissions.some((permission) => !auth.can(permission))) {
    return {
      name: 'forbidden',
      query: {
        from: to.fullPath,
      },
    }
  }

  const anyPermissions = to.meta.anyPermissions ?? []
  if (anyPermissions.length > 0 && !anyPermissions.some((permission) => auth.can(permission))) {
    return {
      name: 'forbidden',
      query: {
        from: to.fullPath,
      },
    }
  }

  return true
})

router.afterEach((to) => {
  document.title = to.meta.title
    ? `${to.meta.title} · 学科竞赛平台`
    : '学科竞赛平台'
})

export default router
