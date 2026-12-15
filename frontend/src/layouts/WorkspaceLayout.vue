<script setup lang="ts">
import { computed, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getApiErrorMessage } from '../api/request'
import { useWorkspaceRole } from '../composables/useWorkspaceRole'
import {
  buildWorkspaceNavItems,
  isWorkspaceNavItemActive,
} from './workspaceNavigation'
import type { WorkspaceNavItem } from './workspaceNavigation'

const router = useRouter()
const route = useRoute()
const { auth, role, roleLabel } = useWorkspaceRole()
const loggingOut = ref(false)

// 管理员跨首页、业务页和个人资料时始终使用同一宽版应用壳。
// 公共导航不能因为进入某个非业务路由而突然缩窄。
const isAdminArea = computed(() => role.value === 'ADMIN')

const navItems = computed(() => buildWorkspaceNavItems(
  role.value,
  auth.can,
  (routeName) => router.hasRoute(routeName),
))

const avatarText = computed(
  () => auth.displayName.trim().slice(0, 1).toUpperCase() || '用',
)

function isActive(item: WorkspaceNavItem): boolean {
  return isWorkspaceNavItemActive(route.path, item)
}

async function handleUserCommand(command: string): Promise<void> {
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
  <div class="workspace-shell" :class="{ 'is-admin-area': isAdminArea }">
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
            :class="{ 'is-active': isActive(item) }"
            :to="item.to"
            :data-label="item.label"
            :aria-current="isActive(item) ? 'page' : undefined"
          >
            <span class="workspace-nav__label">{{ item.label }}</span>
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

.workspace-shell.is-admin-area .workspace-header__inner {
  width: min(1680px, 100%);
}

.workspace-shell.is-admin-area :deep(.role-home) {
  width: min(1680px, 100%);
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
  display: inline-grid;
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

.workspace-nav__item::before {
  grid-area: 1 / 1;
  height: 0;
  overflow: hidden;
  visibility: hidden;
  content: attr(data-label);
  font-weight: var(--font-weight-semibold);
  pointer-events: none;
  user-select: none;
}

.workspace-nav__label {
  grid-area: 1 / 1;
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
}

.workspace-nav__item.is-active .workspace-nav__label {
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
    padding: 0 var(--space-2);
  }
}
</style>
