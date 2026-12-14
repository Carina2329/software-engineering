<script setup lang="ts">
import { computed } from 'vue'

type WorkspaceTab = 'basic' | 'tracks' | 'materials' | 'rubrics' | 'milestones'
type Variant = 'card' | 'integrated'

const props = withDefaults(defineProps<{
  contestId: string
  editionId: string
  active: WorkspaceTab
  variant?: Variant
  showMaterials?: boolean
  showRubrics?: boolean
}>(), {
  variant: 'card',
  showMaterials: true,
  showRubrics: true,
})

const tabs = computed(() => {
  const items: Array<{
    key: WorkspaceTab
    label: string
    to: Record<string, unknown>
  }> = [
    {
      key: 'basic',
      label: '基础与名额',
      to: {
        name: 'admin-contest-editions',
        params: { contestId: props.contestId },
        query: { edition_id: props.editionId, tab: 'basic' },
      },
    },
    {
      key: 'tracks',
      label: '赛道与赛题',
      to: {
        name: 'admin-contest-editions',
        params: { contestId: props.contestId },
        query: { edition_id: props.editionId, tab: 'tracks' },
      },
    },
  ]

  if (props.showMaterials) {
    items.push({
      key: 'materials',
      label: '作品材料',
      to: {
        name: 'admin-contest-editions',
        params: { contestId: props.contestId },
        query: { edition_id: props.editionId, tab: 'materials' },
      },
    })
  }

  if (props.showRubrics) {
    items.push({
      key: 'rubrics',
      label: '评分维度',
      to: {
        name: 'admin-contest-editions',
        params: { contestId: props.contestId },
        query: { edition_id: props.editionId, tab: 'rubrics' },
      },
    })
  }

  items.push({
    key: 'milestones',
    label: '赛程节点',
    to: {
      name: 'admin-contest-editions',
      params: { contestId: props.contestId },
      query: { edition_id: props.editionId, tab: 'milestones' },
    },
  })
  return items
})
</script>

<template>
  <nav
    class="edition-workspace-tabs"
    :class="{ 'is-integrated': variant === 'integrated' }"
    aria-label="届次配置"
  >
    <router-link
      v-for="tab in tabs"
      :key="tab.key"
      :to="tab.to"
      class="edition-workspace-tabs__item"
      :class="{ 'is-active': tab.key === active }"
      :aria-current="tab.key === active ? 'page' : undefined"
    >
      {{ tab.label }}
    </router-link>
  </nav>
</template>

<style scoped>
.edition-workspace-tabs {
  display: flex;
  min-width: 0;
  max-width: 100%;
  gap: var(--space-1);
  padding: 0 var(--space-2);
  overflow-x: auto;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
  scrollbar-width: thin;
}

.edition-workspace-tabs__item {
  position: relative;
  display: inline-flex;
  min-height: 48px;
  flex: 0 0 auto;
  align-items: center;
  padding: 0 var(--space-4);
  color: var(--color-text-secondary);
  text-decoration: none;
  white-space: nowrap;
}

.edition-workspace-tabs__item::after {
  position: absolute;
  right: var(--space-4);
  bottom: 0;
  left: var(--space-4);
  height: 2px;
  border-radius: var(--radius-pill);
  background: transparent;
  content: "";
}

.edition-workspace-tabs__item:hover {
  color: var(--color-primary);
  background: var(--color-bg-subtle);
}

.edition-workspace-tabs__item.is-active {
  color: var(--color-primary);
  font-weight: var(--font-weight-semibold);
}

.edition-workspace-tabs__item.is-active::after {
  background: var(--color-primary);
}

.edition-workspace-tabs.is-integrated {
  padding-inline: var(--space-4);
  border: 0;
  border-top: 1px solid rgb(33 87 72 / 0.1);
  border-radius: 0;
  background: rgb(255 255 255 / 0.72);
}

.edition-workspace-tabs.is-integrated .edition-workspace-tabs__item:hover {
  background: rgb(255 255 255 / 0.85);
}

.edition-workspace-tabs__item:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: -2px;
}

@media (max-width: 640px) {
  .edition-workspace-tabs {
    flex-wrap: wrap;
    border-right: 0;
    border-left: 0;
    border-radius: 0;
    overflow-x: visible;
  }

  .edition-workspace-tabs.is-integrated {
    padding-inline: var(--space-2);
  }

  .edition-workspace-tabs__item {
    min-height: 44px;
    padding-inline: var(--space-2);
  }
}
</style>
