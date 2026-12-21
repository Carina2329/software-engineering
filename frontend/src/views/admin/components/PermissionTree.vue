<script setup lang="ts">
/**
 * 权限资源勾选树（被 RoleManagementPage.vue 的角色授权抽屉使用，数据来自 EP-077 返回的 resources）。
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>数据来源</b>：props.resources 是后端 EP-077 GET /api/v1/roles/{role_id}/menus 返回的
 *       sys_menu 三级资源树（DIRECTORY 目录 → MENU 菜单 → BUTTON 按钮），props.modelValue 是该角色已授权的资源 ID 列表。</li>
 *   <li><b>回显与联动分离</b>：el-tree 的 :check-strictly 由本地 checkStrictly 控制。回显（syncChecked）时先置为 true，
 *       直接 setCheckedKeys(safeCheckedKeys(keys))，避免“只保存了父节点或部分子节点时，父节点 ID 把未授权子节点自动勾上”；
 *       回显完成后再置回 false，恢复用户交互时的父子联动（勾父带子、子项未全选时父节点呈半选）。</li>
 *   <li><b>safeCheckedKeys</b>：把资源树拍平成 id→节点 Map，过滤规则——叶子节点保留；
 *       非叶子节点只有在它的所有后代节点都在 granted 集合里时才回显为选中，否则不直接勾选（交由联动决定半选状态）。</li>
 *   <li><b>提交集合 getSubmitKeys</b>：返回 el-tree 的“全选节点 getCheckedKeys(false) ∪ 半选节点 getHalfCheckedKeys()”，
 *       并用 Set 去重。这样半选的父级目录也会写入 sys_role_menu，父菜单才能出现在菜单树里；
 *       父组件 RoleManagementPage 保存授权时调用该方法取 menu_ids 提交 EP-078。</li>
 *   <li><b>对象失效兼容</b>：isFullyGranted 通过 map 取最新节点（map.get(child.id) ?? child），
 *       因为 el-tree 内部会对 data 做拷贝，避免引用不一致导致误判。</li>
 * </ol>
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue'
import { MENU_TYPE_LABELS } from '../../../types/rbac'
import type { PermissionMenuType, PermissionResource } from '../../../types/rbac'

/** 入参：modelValue 已授权资源 ID；resources 全量资源树；readonly 为 true 时所有节点 disabled（只读查看授权）。 */
const props = defineProps<{ modelValue: string[]; resources: PermissionResource[]; readonly?: boolean }>()

/** 本组件实际使用的 el-tree 实例方法子集（避免依赖 el-tree 完整类型）。 */
interface TreeInstance {
  setCheckedKeys: (keys: string[]) => void
  getCheckedKeys: (leafOnly?: boolean) => string[]
  getHalfCheckedKeys: () => string[]
}

/** el-tree 实例引用。 */
const treeRef = ref<TreeInstance | null>(null)
/** 是否严格模式（父子不联动）：回显期间为 true，回显完成后为 false 恢复联动。 */
const checkStrictly = ref(true)

/** el-tree 的字段映射：label 取 menu_name，children 取 children；readonly 时 disabled() 恒为 true。 */
const treeProps = computed(() => ({
  label: 'menu_name',
  children: 'children',
  disabled: () => props.readonly === true,
}))

/** 把后端 menu_type 枚举（DIRECTORY/MENU/BUTTON）翻译为中文标签。 */
const menuTypeLabel = (value: PermissionMenuType): string => MENU_TYPE_LABELS[value] ?? '未知'

/** 递归把资源树拍平成 id → 节点 的 Map（供 safeCheckedKeys / isFullyGranted 查询）。 */
const collectResourceMap = (nodes: PermissionResource[], map: Map<string, PermissionResource>): void => {
  for (const node of nodes) {
    map.set(node.id, node)
    collectResourceMap(node.children ?? [], map)
  }
}

/** 判断节点是否“整棵子树都已授权”：自身在 granted 中，且所有子节点递归满足同一条件。 */
const isFullyGranted = (node: PermissionResource, granted: Set<string>, map: Map<string, PermissionResource>): boolean => {
  if (!granted.has(node.id)) return false
  return (node.children ?? []).every((child) => isFullyGranted(map.get(child.id) ?? child, granted, map))
}

/**
 * 回显时只设置叶子节点或整棵子树都授权的父节点，避免父节点 ID 自动勾选未授权子节点。
 * 用户交互时恢复父子联动。保存时提交“选中 + 半选”节点。
 */
const safeCheckedKeys = (keys: string[]): string[] => {
  const map = new Map<string, PermissionResource>()
  collectResourceMap(props.resources, map)
  const granted = new Set(keys)
  return keys.filter((id) => {
    const node = map.get(id)
    if (!node) return true
    const children = node.children ?? []
    if (children.length === 0) return true
    return children.every((child) => isFullyGranted(child, granted, map))
  })
}

/**
 * 把外部传入的已授权 ID 列表安全地回显到树上。
 * 实现：先置 checkStrictly=true（关闭父子联动）并 await nextTick 让 el-tree 应用该配置 →
 * setCheckedKeys(safeCheckedKeys(keys)) 只勾选“安全”的节点 → 再 await nextTick → 置回 false 恢复联动。
 */
const syncChecked = async (keys: string[]): Promise<void> => {
  if (!treeRef.value) return
  checkStrictly.value = true
  await nextTick()
  treeRef.value.setCheckedKeys(safeCheckedKeys(keys))
  await nextTick()
  checkStrictly.value = false
}

/** 返回应提交给 EP-078 的资源 ID：全选节点（含所有已勾选父节点，leafOnly=false）+ 半选父节点，去重。 */
const getSubmitKeys = (): string[] => {
  const checked = treeRef.value?.getCheckedKeys(false) ?? []
  const halfChecked = treeRef.value?.getHalfCheckedKeys() ?? []
  return Array.from(new Set([...checked, ...halfChecked]))
}

/** 向父组件（RoleManagementPage）暴露 getSubmitKeys，供保存授权时组装 menu_ids。 */
defineExpose({ getSubmitKeys })

/** 挂载后按初始 modelValue 回显勾选状态。 */
onMounted(() => {
  void syncChecked(props.modelValue)
})

/** 父组件更新 modelValue（如切换授权角色）时重新回显。 */
watch(
  () => props.modelValue,
  (value) => {
    void syncChecked(value)
  },
)

/** 资源树本身变化时同样重新回显（deep 监听，因为后端返回的是整棵新树对象）。 */
watch(
  () => props.resources,
  () => {
    void syncChecked(props.modelValue)
  },
  { deep: true },
)
</script>

<template>
  <el-tree
    ref="treeRef"
    :data="resources"
    node-key="id"
    :props="treeProps"
    show-checkbox
    :check-strictly="checkStrictly"
    :default-expand-all="true"
  >
    <template #default="{ data }">
      <div class="tree-node">
        <div class="tree-node__main">
          <span class="tree-name">{{ data.menu_name }}</span>
          <el-tag size="small" type="info">{{ menuTypeLabel(data.menu_type) }}</el-tag>
        </div>
        <code v-if="data.perms" class="tree-perms">{{ data.perms }}</code>
      </div>
    </template>
  </el-tree>
</template>

<style scoped>
:deep(.el-tree-node__content) {
  height: auto;
  min-height: 40px;
  align-items: flex-start;
  padding-block: 6px;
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
  .tree-node {
    align-items: flex-start;
    flex-direction: column;
  }

  .tree-perms {
    flex-basis: 100%;
  }
}
</style>
