<script setup lang="ts">
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getErrorMessage } from '../api/adminRbac'
import MenuTree from './MenuTree.vue'
import { useCurrentMenus } from './useCurrentMenus'

const route = useRoute()
const router = useRouter()
const { menuTree, loading, ensureCurrentMenus } = useCurrentMenus()
const isNarrow = ref(false)
const mobileMenuVisible = ref(false)
const mobileMenuButton = ref<HTMLButtonElement | null>(null)
let narrowQuery: MediaQueryList | null = null

function syncViewport(event?: MediaQueryListEvent): void {
  isNarrow.value = event ? event.matches : Boolean(narrowQuery?.matches)
  if (!isNarrow.value) {
    mobileMenuVisible.value = false
  }
}

function handleMenuSelect(): void {
  if (isNarrow.value) {
    mobileMenuVisible.value = false
  }
}

function openMobileMenu(): void {
  mobileMenuVisible.value = true
}

function closeMobileMenu(): void {
  mobileMenuVisible.value = false
}

function focusMobileMenuButton(): void {
  if (!isNarrow.value) return
  void nextTick(() => {
    mobileMenuButton.value?.focus()
  })
}

watch(() => route.fullPath, () => {
  mobileMenuVisible.value = false
})

onMounted(() => {
  narrowQuery = window.matchMedia('(max-width: 1023px)')
  syncViewport()
  narrowQuery.addEventListener('change', syncViewport)
  ensureCurrentMenus().catch((error: unknown) => {
    ElMessage.error(getErrorMessage(error, '菜单加载失败'))
  })
})

onBeforeUnmount(() => {
  narrowQuery?.removeEventListener('change', syncViewport)
})
</script>

<template>
  <div class="admin-layout" :class="{ 'is-narrow': isNarrow }">
    <aside v-if="!isNarrow" class="admin-aside">
      <div class="admin-brand">学科竞赛管理后台</div>
      <el-menu :default-active="route.path" router class="admin-menu" @select="handleMenuSelect">
        <MenuTree :nodes="menuTree" />
      </el-menu>
    </aside>

    <div class="admin-content">
      <header v-if="isNarrow" class="admin-mobile-header">
        <button
          ref="mobileMenuButton"
          type="button"
          class="mobile-menu-button"
          :aria-label="mobileMenuVisible ? '关闭管理菜单' : '打开管理菜单'"
          :aria-expanded="mobileMenuVisible"
          @click="openMobileMenu"
        >
          菜单
        </button>
        <strong>学科竞赛管理后台</strong>
        <el-button plain @click="router.push('/')">返回</el-button>
      </header>

      <main v-loading="loading" class="admin-main">
        <div v-if="!isNarrow" class="admin-toolbar">
          <el-button plain @click="router.push('/')">返回首页</el-button>
        </div>
        <router-view />
      </main>
    </div>

    <el-drawer
      v-model="mobileMenuVisible"
      direction="ltr"
      size="min(280px, 86vw)"
      :with-header="false"
      :close-on-click-modal="true"
      :close-on-press-escape="true"
      class="mobile-nav-drawer"
      aria-label="管理菜单"
      @closed="focusMobileMenuButton"
    >
      <div class="mobile-nav-header">
        <strong>学科竞赛管理后台</strong>
        <el-button
          class="mobile-nav-close"
          text
          aria-label="关闭管理菜单"
          @click="closeMobileMenu"
        >
          ×
        </el-button>
      </div>
      <el-menu :default-active="route.path" router class="mobile-menu" @select="handleMenuSelect">
        <MenuTree :nodes="menuTree" />
      </el-menu>
    </el-drawer>
  </div>
</template>

<style scoped>
.admin-layout {
  display: flex;
  min-width: 0;
  min-height: 100vh;
}

.admin-aside {
  flex: 0 0 220px;
  width: 220px;
  min-width: 0;
  background: var(--color-bg-surface);
  border-right: 1px solid var(--color-border);
}

.admin-brand {
  height: 56px;
  padding: 0 var(--space-4);
  line-height: 56px;
  color: var(--color-text-primary);
  border-bottom: 1px solid var(--color-border);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.admin-menu,
.mobile-menu {
  border-right: none;
}

.admin-content {
  display: flex;
  flex: 1 1 auto;
  flex-direction: column;
  min-width: 0;
}

.admin-main {
  flex: 1 1 auto;
  min-width: 0;
  padding: var(--space-4);
  overflow-x: hidden;
  background: var(--color-bg-page);
}

.admin-toolbar {
  display: flex;
  justify-content: flex-end;
  margin-bottom: var(--space-3);
}

.admin-toolbar :deep(.el-button) {
  min-height: 44px;
}

.admin-mobile-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-height: 56px;
  padding: 0 var(--space-3);
  background: var(--color-bg-surface);
  border-bottom: 1px solid var(--color-border);
}

.admin-mobile-header strong {
  overflow: hidden;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mobile-menu-button {
  padding: 0 var(--space-3);
  border: 1px solid var(--color-control-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-surface);
  color: var(--color-text-primary);
  font: inherit;
  cursor: pointer;
}

.mobile-menu-button:hover {
  border-color: var(--color-primary);
  color: var(--color-primary);
}

.mobile-menu-button,
.admin-mobile-header :deep(.el-button) {
  min-height: 44px;
  min-width: 44px;
}

.mobile-nav-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 56px;
  padding: 0 var(--space-4);
  border-bottom: 1px solid var(--color-border);
}

.mobile-nav-header strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.mobile-nav-close {
  width: 44px;
  height: 44px;
  padding: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
}

:deep(.mobile-nav-drawer .el-drawer__body) {
  padding: 0;
}

.mobile-menu-button:focus-visible,
.mobile-nav-close:focus-visible,
.admin-mobile-header :deep(.el-button:focus-visible) {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}
</style>
