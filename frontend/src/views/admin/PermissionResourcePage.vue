<script setup lang="ts">
/**
 * 权限资源页（RBAC 权限 → 只读查看 sys_menu 权限资源树）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>路由位置：管理端“系统管理 → 权限资源”（/admin/menus），外层使用 AdminListPage 骨架（只读页，无新增/修改接口）。</li>
 *   <li>调用的后端接口：
 *       <ul>
 *         <li>`link` → EP-076 GET /api/v1/menus（需权限 system:menu:list），返回 sys_menu 三级树；</li>
 *         <li>`code` → EP-008 GET /api/v1/menus/current（经 useCurrentMenus，刷新当前用户菜单缓存）。</li>
 *       </ul>
 *   </li>
 *   <li>页面状态：resources（完整资源树）、loading/loaded/loadError（加载状态）、searchKeyword（搜索关键字）、
 *       allExpanded（当前是否已全部展开）、treeRef（el-tree 实例，用于展开/收起全部节点）。</li>
 *   <li>模板分支顺序：首次加载中 → 加载失败(可重试) → 无资源(空) → 搜索无匹配(空) → 资源树。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>loadResources</b>：防重入 → await getMenuTree()（EP-076）→ 写 resources；失败写 loadError；
 *       finally 关闭 loading 并置 loaded=true。</li>
 *   <li><b>搜索 filterTree</b>：按 menu_name 或 perms（权限码）小写包含匹配；命中的节点保留完整 children，
 *       未命中的节点递归过滤子节点，只要后代有命中就保留该节点（保留目录层级）；搜索词变化时自动展开全部匹配节点。</li>
 *   <li><b>展开/收起全部</b>：直接遍历 el-tree 内部 store.nodesMap，对其中有 childNodes 的节点调用 expand()/collapse()，
 *       并用 allExpanded 记录当前状态；搜索状态下隐藏该按钮（模板 v-if="!hasSearch"）。</li>
 *   <li><b>展示信息</b>：nodeCount 递归统计资源总数；每个节点展示名称、类型标签（DIRECTORY=info/MENU=primary/BUTTON=warning）、
 *       visible=0 的“隐藏”标签、status=0 的“停用”标签，以及可选的权限码 perms。</li>
 * </ol>
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { getMenuTree } from '../../api/adminRbac'
import { MENU_TYPE_LABELS } from '../../types/rbac'
import type { PermissionMenuType, PermissionResource } from '../../types/rbac'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { getUserFacingError } from '../../utils/userFacingError'
import AdminListPage from '../../components/admin/AdminListPage.vue'
import PageState from '../../components/common/PageState.vue'

/** 当前用户菜单上下文（EP-008），本页只用来刷新当前用户菜单缓存，不做按钮权限控制。 */
const { ensureCurrentMenus } = useCurrentMenus()
/** EP-076 请求中。 */
const loading = ref(false)
/** 是否已完成过一次请求（区分首次加载骨架）。 */
const loaded = ref(false)
/** 加载失败文案（展示在错误 PageState）。 */
const loadError = ref('')
/** 完整权限资源树（EP-076 返回的 PermissionResource[]）。 */
const resources = ref<PermissionResource[]>([])
/** 搜索框关键字（匹配 menu_name 或 perms）。 */
const searchKeyword = ref('')
/** 当前是否处于“全部展开”状态（控制按钮文案“全部展开/全部收起”）。 */
const allExpanded = ref(false)
/** el-tree 实例（只用到内部 store.nodesMap 来批量 expand/collapse）。 */
const treeRef = ref<{
  store: {
    nodesMap: Record<string, {
      childNodes?: unknown[]
      expand: () => void
      collapse: () => void
    }>
  }
} | null>(null)
/** el-tree 字段映射：label=menu_name，children=children，node-key 为 id。 */
const treeProps = { label: 'menu_name', children: 'children' }
/** 首次加载中（模板显示整页 loading）。 */
const initialLoading = computed(() => loading.value && !loaded.value)

/** 资源类型中文标签（未知类型回退“未知”）。 */
const menuTypeLabel = (value: PermissionMenuType): string => MENU_TYPE_LABELS[value] ?? '未知'

/** 资源类型对应的 el-tag 颜色：目录 info / 按钮 warning / 菜单 primary。 */
const menuTypeTag = (value: PermissionMenuType): 'info' | 'primary' | 'warning' => {
  if (value === 'DIRECTORY') return 'info'
  if (value === 'BUTTON') return 'warning'
  return 'primary'
}

/** 递归统计资源树节点总数（工具栏“共 N 项”）。 */
const nodeCount = computed(() => {
  const count = (nodes: PermissionResource[]): number =>
    nodes.reduce((total, node) => total + 1 + count(node.children ?? []), 0)
  return count(resources.value)
})

/** 过滤后的资源树：关键字为空时为完整树，否则为 filterTree 的结果。 */
const filteredResources = computed(() => {
  const keyword = searchKeyword.value.trim().toLowerCase()
  if (!keyword) return resources.value
  return filterTree(resources.value, keyword)
})

/** 是否正在搜索（决定是否隐藏“全部展开/收起”按钮）。 */
const hasSearch = computed(() => searchKeyword.value.trim().length > 0)

/**
 * 递归过滤权限树。
 * 规则：节点匹配条件为 menu_name 或 perms 包含关键字；命中节点保留原 children（不截断其子树）；
 *      未命中节点只保留过滤后仍有子节点的分支；节点自身命中或有命中后代时加入结果。
 */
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

/** 展开或收起全部节点：遍历 el-tree store.nodesMap，对有子节点的节点调用 expand()/collapse()，并记录 allExpanded。 */
function setAllExpanded(expanded: boolean): void {
  const nodes = Object.values(treeRef.value?.store.nodesMap ?? {})
  for (const node of nodes) {
    if (!node.childNodes?.length) continue
    if (expanded) node.expand()
    else node.collapse()
  }
  allExpanded.value = expanded
}

/** 工具栏“全部展开/全部收起”按钮：切换当前展开状态。 */
function toggleAll(): void {
  setAllExpanded(!allExpanded.value)
}

/**
 * 加载权限资源树（调用 EP-076 GET /api/v1/menus）。
 * 实现：防重入 → await getMenuTree() → 写 resources；失败写 loadError；finally 关闭 loading 并标记 loaded。
 */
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

/** 错误态“重试”：重置 loaded 后重新调用 EP-076。 */
const retryLoad = (): void => {
  if (loading.value) return
  loaded.value = false
  void loadResources()
}

/** 搜索关键字变化：等 DOM 树按过滤结果重新渲染（nextTick）后，有搜索词时自动展开全部节点，清空时全部收起。 */
watch(searchKeyword, async (value) => {
  await nextTick()
  setAllExpanded(Boolean(value.trim()))
})

/** 页面挂载：加载 EP-076 权限资源树，并刷新 EP-008 当前用户菜单（失败静默）。 */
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
