<script setup lang="ts">
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { getMenuTree } from '../../api/adminRbac'
import { MENU_TYPE_LABELS } from '../../types/rbac'
import type { PermissionMenuType, PermissionResource } from '../../types/rbac'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { getUserFacingError } from '../../utils/userFacingError'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'

const { ensureCurrentMenus } = useCurrentMenus()
const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const resources = ref<PermissionResource[]>([])
const searchKeyword = ref('')
const allExpanded = ref(false)
const treeRef = ref<{
  store: {
    nodesMap: Record<string, {
      childNodes?: unknown[]
      expand: () => void
      collapse: () => void
    }>
  }
} | null>(null)
const treeProps = { label: 'menu_name', children: 'children' }
const initialLoading = computed(() => loading.value && !loaded.value)

const menuTypeLabel = (value: PermissionMenuType): string => MENU_TYPE_LABELS[value] ?? '未知'

const menuTypeTag = (value: PermissionMenuType): 'info' | 'primary' | 'warning' => {
  if (value === 'DIRECTORY') return 'info'
  if (value === 'BUTTON') return 'warning'
  return 'primary'
}

const nodeCount = computed(() => {
  const count = (nodes: PermissionResource[]): number =>
    nodes.reduce((total, node) => total + 1 + count(node.children ?? []), 0)
  return count(resources.value)
})

const filteredResources = computed(() => {
  const keyword = searchKeyword.value.trim().toLowerCase()
  if (!keyword) return resources.value
  return filterTree(resources.value, keyword)
})

const hasSearch = computed(() => searchKeyword.value.trim().length > 0)

function filterTree(nodes: PermissionResource[], keyword: string): PermissionResource[] {
  const result: PermissionResource[] = []
  for (const node of nodes) {
    const matches = node.menu_name.toLowerCase().includes(keyword)
      || (node.perms?.toLowerCase().includes(keyword) ?? false)
    const children = matches
      ? node.children
      : filterTree(node.children ?? [], keyword)
    if (matches || (children?.length ?? 0) > 0) {
      result.push({ ...node, children })
    }
  }
  return result
}

function setAllExpanded(expanded: boolean): void {
  const nodes = Object.values(treeRef.value?.store.nodesMap ?? {})
  for (const node of nodes) {
    if (!node.childNodes?.length) continue
    if (expanded) node.expand()
    else node.collapse()
  }
  allExpanded.value = expanded
}

function toggleAll(): void {
  setAllExpanded(!allExpanded.value)
}

const loadResources = async (): Promise<void> => {
  if (loading.value) return
  loading.value = true
  loadError.value = ''
  try {
    resources.value = await getMenuTree()
    loaded.value = true
  } catch (error) {
    loadError.value = getUserFacingError(error, '权限资源加载失败，请稍后重试')
  } finally {
    loading.value = false
    loaded.value = true
  }
}

const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadResources()
}

watch(searchKeyword, async (value) => {
  await nextTick()
  setAllExpanded(Boolean(value.trim()))
})

onMounted(() => {
  void loadResources()
  void ensureCurrentMenus().catch(() => undefined)
})
</script>

<template>
  <AdminListPage
    title="权限资源"
    subtitle="查看平台中的功能目录、菜单和操作权限。"
  >
    <template #toolbar>
      <span class="permission-count">共 {{ nodeCount }} 项</span>
      <div class="permission-tools">
        <el-input
          v-model="searchKeyword"
          class="permission-search"
          placeholder="搜索权限名称或权限码"
          clearable
          aria-label="搜索权限"
        />
        <el-button
          v-if="resources.length > 0 && !hasSearch"
          class="permission-expand-button"
          plain
          @click="toggleAll"
        >
          {{ allExpanded ? '全部收起' : '全部展开' }}
        </el-button>
      </div>
    </template>

    <PageState
      v-if="initialLoading"
      state="loading"
      title="正在加载权限资源"
    />
    <PageState
      v-else-if="loadError"
      state="error"
      title="权限资源加载失败"
      :description="loadError"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="resources.length === 0"
      state="empty"
      title="暂无权限资源"
      description="系统权限资源加载后会显示在这里。"
    />
    <PageState
      v-else-if="filteredResources.length === 0"
      state="empty"
      title="没有匹配的权限"
      description="请更换关键词后重新搜索。"
    />
    <el-tree
      v-else
      ref="treeRef"
      v-loading="loading"
      class="permission-tree"
      :data="filteredResources"
      node-key="id"
      :props="treeProps"
      :default-expand-all="false"
      :expand-on-click-node="false"
    >
        <template #default="{ data }">
          <div class="tree-node">
            <div class="tree-node__main">
              <span class="tree-name">{{ data.menu_name }}</span>
              <el-tag size="small" :type="menuTypeTag(data.menu_type)">
                {{ menuTypeLabel(data.menu_type) }}
              </el-tag>
              <el-tag v-if="data.visible === 0" size="small" type="info" effect="plain">
                隐藏
              </el-tag>
              <el-tag v-if="data.status === 0" size="small" type="danger" effect="plain">
                停用
              </el-tag>
            </div>
            <code v-if="data.perms" class="tree-perms">{{ data.perms }}</code>
          </div>
        </template>
    </el-tree>
  </AdminListPage>
</template>

<style scoped>
.permission-search {
  width: 240px;
}

.permission-count {
  margin-right: auto;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.permission-tools {
  display: flex;
  min-width: 0;
  align-items: center;
  gap: var(--space-2);
}

.permission-tree {
  min-width: 0;
}

.permission-tree :deep(.el-tree-node__content) {
  min-width: 0;
  height: auto;
  min-height: 40px;
  align-items: flex-start;
  padding: 6px 0;
}

.permission-tree :deep(.el-tree-node__children) {
  min-width: 0;
}

.tree-node {
  display: flex;
  min-width: 0;
  flex: 1 1 auto;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 12px;
  padding-right: var(--space-2);
}

.tree-node__main {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-1) var(--space-2);
}

.tree-name {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.tree-perms {
  min-width: 0;
  color: var(--color-text-muted);
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 11px;
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
  white-space: normal;
}

@media (max-width: 640px) {
  .permission-count {
    margin-right: 0;
  }

  .permission-tools {
    width: 100%;
    flex-wrap: nowrap;
  }

  .permission-search {
    width: auto;
    min-width: 0;
    flex: 1 1 auto;
  }

  .permission-expand-button {
    padding-inline: var(--space-3);
    flex: 0 0 auto;
    white-space: nowrap;
  }

  .tree-node {
    align-items: flex-start;
    flex-direction: column;
  }

  .tree-perms {
    flex-basis: 100%;
  }
}
</style>
