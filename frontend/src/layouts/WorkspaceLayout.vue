<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getApiErrorMessage } from '../api/request'
import { useWorkspaceRole } from '../composables/useWorkspaceRole'

interface WorkspaceNavItem {
  label: string
  to: string
}

const router = useRouter()
const route = useRoute()
const { auth, role, roleLabel } = useWorkspaceRole()
const loggingOut = ref(false)

const adminManagePermissions = [
  'system:user:list',
  'system:role:list',
  'system:menu:list',
  'organization:list',
  'school:affiliation:list',
  'contest:create',
  'contest:update',
  'edition:create',
  'edition:update',
  'edition:publish',
  'team:approve',
  'team:eligibility:manage',
]

const contestManagePermissions = [
  'contest:create',
  'contest:update',
  'edition:create',
  'edition:update',
  'edition:publish',
  'edition:milestone:create',
  'edition:milestone:update',
]

const canManageContest = computed(
  () => contestManagePermissions.some((permission) => auth.can(permission)),
)
const canManageRegistration = computed(
  () => auth.can('team:approve') || auth.can('team:eligibility:manage'),
)
const canManageAdminBackend = computed(
  () => role.value === 'ADMIN'
    && adminManagePermissions.some((permission) => auth.can(permission)),
)

const navItems = computed<WorkspaceNavItem[]>(() => {
  const items: WorkspaceNavItem[] = [{ label: '首页', to: '/' }]

  if (role.value === 'STUDENT' || role.value === 'TEACHER') {
    items.push({ label: '竞赛中心', to: '/contests' })
  }

  if (role.value === 'STUDENT' && auth.can('team:list')) {
    items.push({ label: '我的队伍', to: '/teams' })
  }

  if (role.value === 'TEACHER' && auth.can('team:approve')) {
    items.push({ label: '报名确认', to: '/team-approvals' })
  }

  if (role.value === 'TEACHER' && auth.can('team:list')) {
    items.push({ label: '指导队伍', to: '/teams' })
  }

  if (role.value === 'ADMIN' && canManageContest.value) {
    items.push({ label: '赛事配置', to: '/admin/contests' })
  }

  if (role.value === 'ADMIN' && canManageRegistration.value) {
    items.push({ label: '报名审核', to: '/admin/team-registration' })
  }

  return items
})

const avatarText = computed(
  () => auth.displayName.trim().slice(0, 1).toUpperCase() || '用',
)

function isActive(to: string): boolean {
  if (to === '/') return route.path === '/'
  return route.path === to || route.path.startsWith(`${to}/`)
}

async function handleUserCommand(command: string): Promise<void> {
  if (command === 'admin') {
    await router.push('/admin')
    return
  }
  if (command === 'profile') {
    await router.push({ name: 'profile' })
    return
  }
  if (command !== 'logout' || loggingOut.value) return

  loggingOut.value = true
  try {
    await auth.logout()
    ElMessage.success('已安全退出')
  } catch (error) {
    ElMessage.warning(`本地会话已清除；${getApiErrorMessage(error)}`)
  } finally {
    loggingOut.value = false
    await router.replace({ name: 'login' })
  }
}
</script>

<template>
  <div class="workspace-shell">
    <header class="workspace-header">
      <div class="workspace-header__inner">
        <button class="workspace-brand" type="button" aria-label="返回首页" @click="router.push('/')">
          <span class="workspace-brand__mark" aria-hidden="true">竞</span>
          <span class="workspace-brand__text">
            <strong>学科竞赛平台</strong>
            <small>报名、队伍与作品</small>
          </span>
        </button>

        <nav class="workspace-nav" aria-label="主导航">
          <router-link
            v-for="item in navItems"
            :key="item.to"
            class="workspace-nav__item"
            :class="{ 'is-active': isActive(item.to) }"
            :to="item.to"
            :aria-current="isActive(item.to) ? 'page' : undefined"
          >
            {{ item.label }}
          </router-link>
        </nav>

        <div class="workspace-user">
          <span class="workspace-user__role">{{ roleLabel }}</span>
          <el-dropdown trigger="click" @command="handleUserCommand">
            <button class="workspace-avatar" type="button" :aria-label="`${auth.displayName}的用户菜单`">
              {{ avatarText }}
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item v-if="canManageAdminBackend" command="admin">
                  管理后台
                </el-dropdown-item>
                <el-dropdown-item command="profile">个人资料</el-dropdown-item>
                <el-dropdown-item command="logout" divided>退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </div>
    </header>

    <main class="workspace-main">
      <router-view />
    </main>
  </div>
</template>

<style scoped>
.workspace-shell {
  --workspace-header-offset: 68px;
  min-height: 100vh;
  background:
    radial-gradient(circle at 92% 0, rgb(216 186 112 / 0.16), transparent 24rem),
    var(--color-bg-page);
}

.workspace-header {
  position: sticky;
  top: 0;
  z-index: var(--z-sticky);
  border-bottom: 1px solid var(--color-border);
  background: rgb(255 255 255 / 0.95);
  backdrop-filter: blur(12px);
}

.workspace-header__inner {
  display: flex;
  align-items: center;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-height: 68px;
  margin: 0 auto;
  padding: 0 var(--space-6);
}

.workspace-brand {
  display: flex;
  align-items: center;
  flex: 0 0 auto;
  gap: 10px;
  min-height: 44px;
  padding: 0;
  border: 0;
  color: var(--color-text-primary);
  background: transparent;
  cursor: pointer;
}

.workspace-brand__mark {
  display: grid;
  width: 36px;
  height: 36px;
  place-items: center;
  border-radius: 12px 12px 12px 4px;
  color: var(--color-text-primary);
  background: #d8ba70;
  font-family: Georgia, "Songti SC", serif;
  font-size: 19px;
  font-weight: 700;
}

.workspace-brand__text {
  text-align: left;
}

.workspace-brand__text strong,
.workspace-brand__text small {
  display: block;
}

.workspace-brand__text strong {
  font-size: var(--font-size-sm);
}

.workspace-brand__text small {
  margin-top: 1px;
  color: var(--color-text-muted);
  font-size: 11px;
}

.workspace-nav {
  display: flex;
  align-items: center;
  flex: 1 1 auto;
  gap: var(--space-1);
  min-width: 0;
  overflow-x: auto;
  scrollbar-width: none;
}

.workspace-nav::-webkit-scrollbar {
  display: none;
}

.workspace-nav__item {
  position: relative;
  display: inline-flex;
  align-items: center;
  flex: 0 0 auto;
  min-height: 44px;
  padding: 0 var(--space-4);
  border: 0;
  color: var(--color-text-secondary);
  background: transparent;
  text-decoration: none;
  cursor: pointer;
}

.workspace-nav__item::after {
  position: absolute;
  right: var(--space-4);
  bottom: 2px;
  left: var(--space-4);
  height: 2px;
  border-radius: 2px;
  background: transparent;
  content: "";
}

.workspace-nav__item:hover {
  color: var(--color-primary);
  background: var(--color-bg-subtle);
}

.workspace-nav__item.is-active {
  color: var(--color-primary);
  font-weight: var(--font-weight-semibold);
}

.workspace-nav__item.is-active::after {
  background: var(--color-primary);
}

.workspace-user {
  display: flex;
  align-items: center;
  flex: 0 0 auto;
  gap: var(--space-3);
}

.workspace-user__role {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.workspace-avatar {
  display: grid;
  width: 44px;
  height: 44px;
  place-items: center;
  border: 1px solid var(--color-border);
  border-radius: 50%;
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font: inherit;
  font-weight: var(--font-weight-semibold);
  cursor: pointer;
}

.workspace-main {
  min-width: 0;
}

@media (max-width: 720px) {
  .workspace-shell {
    --workspace-header-offset: 0px;
  }

  .workspace-header {
    position: static;
  }

  .workspace-header__inner {
    flex-wrap: wrap;
    gap: 0;
    padding: 8px var(--space-4) 0;
  }

  .workspace-brand {
    margin-right: auto;
  }

  .workspace-brand__text small,
  .workspace-user__role {
    display: none;
  }

  .workspace-nav {
    order: 3;
    width: 100%;
  }

  .workspace-nav__item {
    padding: 0 var(--space-3);
  }
}
</style>
