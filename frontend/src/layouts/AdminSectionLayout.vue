<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { useAuthStore } from '../stores/auth'
import {
  isAdminLocalNavItemActive,
  isAdminManagementPath,
  resolveAdminLocalSections,
} from './workspaceNavigation'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const isNarrow = ref(false)
const mobileMenuVisible = ref(false)
const mobileMenuButton = ref<HTMLButtonElement | null>(null)
let narrowQuery: MediaQueryList | null = null

const localSections = computed(() => resolveAdminLocalSections(
  route.path,
  auth.can,
  (routeName) => router.hasRoute(routeName),
))
const localItems = computed(() => localSections.value.flatMap((section) => section.items))
const showGroupTitles = computed(() => isAdminManagementPath(route.path))
const showLocalNavigation = computed(() => isAdminManagementPath(route.path))
const localContextLabel = computed(() => (
  localItems.value.find((item) => isLocalItemActive(item))?.label
  ?? localSections.value[0]?.title
  ?? '管理菜单'
))

function syncViewport(event?: MediaQueryListEvent): void {
  isNarrow.value = event ? event.matches : Boolean(narrowQuery?.matches)
  if (!isNarrow.value) {
    mobileMenuVisible.value = false
  }
}

function isLocalItemActive(item: { to: string; matchPrefixes?: string[] }): boolean {
  const localItem = localItems.value.find((candidate) => candidate.to === item.to)
  return localItem ? isAdminLocalNavItemActive(route.path, localItem) : false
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
})

onBeforeUnmount(() => {
  narrowQuery?.removeEventListener('change', syncViewport)
})
</script>

<template>
  <div class="admin-section-shell" :class="{ 'is-narrow': isNarrow }">
    <aside v-if="!isNarrow && showLocalNavigation" class="admin-local-nav">
      <nav :aria-label="showGroupTitles ? '组织与权限导航' : `${localContextLabel}导航`">
        <section
          v-for="section in localSections"
          :key="section.id"
          class="admin-local-section"
          :class="{ 'is-grouped': showGroupTitles }"
          :aria-labelledby="showGroupTitles ? `admin-local-${section.id}` : undefined"
        >
          <h2
            v-if="showGroupTitles"
            :id="`admin-local-${section.id}`"
            class="admin-local-section__title"
          >
            {{ section.title }}
          </h2>
          <div class="admin-local-section__items">
            <router-link
              v-for="item in section.items"
              :key="item.to"
              class="admin-local-nav__item"
              :class="{ 'is-active': isLocalItemActive(item) }"
              :to="item.to"
              :aria-current="isLocalItemActive(item) ? 'page' : undefined"
            >
              {{ item.label }}
            </router-link>
          </div>
        </section>
      </nav>
    </aside>

    <div class="admin-section-content">
      <header v-if="isNarrow && showLocalNavigation" class="admin-local-mobile-bar">
        <button
          ref="mobileMenuButton"
          type="button"
          class="admin-local-mobile-bar__menu"
          :aria-label="mobileMenuVisible ? '关闭当前模块菜单' : '打开当前模块菜单'"
          :aria-expanded="mobileMenuVisible"
          @click="openMobileMenu"
        >
          菜单
        </button>
        <div>
          <strong>{{ localContextLabel }}</strong>
        </div>
      </header>

      <div class="admin-section-main">
        <router-view />
      </div>
    </div>

    <el-drawer
      v-if="showLocalNavigation"
      v-model="mobileMenuVisible"
      direction="ltr"
      size="min(280px, 86vw)"
      :with-header="false"
      :close-on-click-modal="true"
      :close-on-press-escape="true"
      class="admin-local-drawer"
      aria-label="当前管理模块导航"
      @closed="focusMobileMenuButton"
    >
      <div class="admin-local-drawer__heading">
        <div>
          <strong>{{ localContextLabel }}</strong>
        </div>
        <el-button text aria-label="关闭当前模块菜单" @click="closeMobileMenu">×</el-button>
      </div>
      <nav :aria-label="showGroupTitles ? '组织与权限导航' : `${localContextLabel}导航`">
        <section
          v-for="section in localSections"
          :key="section.id"
          class="admin-local-section"
          :class="{ 'is-grouped': showGroupTitles }"
          :aria-labelledby="showGroupTitles ? `admin-local-drawer-${section.id}` : undefined"
        >
          <h2
            v-if="showGroupTitles"
            :id="`admin-local-drawer-${section.id}`"
            class="admin-local-section__title"
          >
            {{ section.title }}
          </h2>
          <div class="admin-local-section__items">
            <router-link
              v-for="item in section.items"
              :key="item.to"
              class="admin-local-nav__item"
              :class="{ 'is-active': isLocalItemActive(item) }"
              :to="item.to"
              :aria-current="isLocalItemActive(item) ? 'page' : undefined"
              @click="closeMobileMenu"
            >
              {{ item.label }}
            </router-link>
          </div>
        </section>
      </nav>
    </el-drawer>
  </div>
</template>

<style scoped>
.admin-section-shell {
  display: flex;
  width: min(1680px, 100%);
  min-height: calc(100vh - var(--workspace-header-offset, 68px));
  margin: 0 auto;
}

.admin-local-nav {
  position: sticky;
  top: var(--workspace-header-offset, 68px);
  display: grid;
  width: 216px;
  min-width: 216px;
  align-self: flex-start;
  align-content: start;
  padding: var(--space-6) var(--space-4);
  box-sizing: border-box;
}

.admin-local-nav nav,
.admin-local-drawer nav {
  display: grid;
  gap: var(--space-5);
  padding-top: 0;
}

.admin-local-section,
.admin-local-section__items {
  display: grid;
  gap: var(--space-1);
}

.admin-local-section + .admin-local-section {
  padding-top: var(--space-4);
  border-top: 1px solid var(--color-border);
}

.admin-local-section__title {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  margin: 0 0 var(--space-2);
  padding: 0 var(--space-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-normal);
}

.admin-local-section__title::before {
  width: 3px;
  height: 15px;
  flex: 0 0 auto;
  border-radius: var(--radius-pill);
  background: var(--color-primary);
  content: "";
}

.admin-local-section.is-grouped .admin-local-nav__item {
  padding-left: var(--space-6);
}

.admin-local-nav__item {
  display: flex;
  align-items: center;
  min-height: 44px;
  padding: 0 var(--space-3);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  text-decoration: none;
}

.admin-local-nav__item:hover {
  color: var(--color-primary);
  background: var(--color-bg-subtle);
}

.admin-local-nav__item.is-active {
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-weight: var(--font-weight-semibold);
}

.admin-section-content {
  min-width: 0;
  flex: 1 1 auto;
}

.admin-section-main {
  min-width: 0;
  padding: var(--space-4);
  background: var(--color-bg-page);
}

.admin-local-mobile-bar {
  display: flex;
  align-items: center;
  gap: var(--space-3);
  min-height: 56px;
  padding: var(--space-2) var(--space-4);
  border-bottom: 1px solid var(--color-border);
  background: rgb(255 255 255 / 0.84);
}

.admin-local-mobile-bar__menu {
  min-width: 44px;
  min-height: 44px;
  padding: 0 var(--space-3);
  border: 1px solid var(--color-control-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-primary);
  background: var(--color-bg-surface);
  font: inherit;
}

.admin-local-mobile-bar div,
.admin-local-drawer__heading div {
  display: grid;
  gap: 2px;
}

.admin-local-mobile-bar strong,
.admin-local-drawer__heading strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.admin-local-drawer__heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  min-height: 64px;
  padding: 0 var(--space-4);
  border-bottom: 1px solid var(--color-border);
}

.admin-local-drawer__heading :deep(.el-button) {
  width: 44px;
  height: 44px;
  padding: 0;
  font-size: var(--font-size-xl);
}

:deep(.admin-local-drawer .el-drawer__body) {
  padding: 0 var(--space-3) var(--space-4);
}

.admin-local-mobile-bar__menu:focus-visible,
.admin-local-nav__item:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

@media (max-width: 1023px) {
  .admin-section-shell {
    display: block;
  }

  .admin-section-main {
    padding: var(--space-3);
  }
}
</style>
