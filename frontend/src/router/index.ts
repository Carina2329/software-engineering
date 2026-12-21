import { createRouter, createWebHashHistory } from 'vue-router'
import { useAuthStore } from '../stores/auth'
import { adminChildRoutes } from './adminRoutes'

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
          path: 'reviews',
          name: 'reviewer-tasks',
          component: () => import('../views/reviewer/ReviewTaskListPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['review:assignment:list'],
            title: '评审任务',
          },
        },
        {
          path: 'reviews/:assignmentId',
          name: 'reviewer-task-detail',
          component: () => import('../views/reviewer/ReviewTaskDetailPage.vue'),
          meta: {
            requiresAuth: true,
            permissions: ['review:assignment:view'],
            title: '盲评任务',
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
        {
          path: 'admin',
          component: () => import('../layouts/AdminSectionLayout.vue'),
          meta: {
            requiresAuth: true,
            title: '组织与权限',
          },
          children: adminChildRoutes,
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
