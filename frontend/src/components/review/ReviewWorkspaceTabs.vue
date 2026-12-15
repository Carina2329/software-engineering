<script setup lang="ts">
import { computed } from 'vue'

type ReviewTab = 'overview' | 'assignments' | 'progress'

const props = withDefaults(defineProps<{
  editionId: string
  contestId?: string
  active: ReviewTab
  showAssignments?: boolean
  showProgress?: boolean
}>(), {
  contestId: '',
  showAssignments: true,
  showProgress: true,
})

const overviewTarget = computed(() => ({
  name: 'admin-reviews',
  query: {
    ...(props.contestId ? { contest_id: props.contestId } : {}),
    edition_id: props.editionId,
  },
}))

const tabs = computed(() => {
  const items: Array<{
    key: ReviewTab
    label: string
    to: string | Record<string, unknown>
  }> = [
    { key: 'overview', label: '准备状态', to: overviewTarget.value },
  ]
  if (props.showAssignments) {
    items.push({
      key: 'assignments',
      label: '评委分配',
      to: `/admin/reviews/${encodeURIComponent(props.editionId)}/assignments`,
    })
  }
  if (props.showProgress) {
    items.push({
      key: 'progress',
      label: '评审进度',
      to: `/admin/reviews/${encodeURIComponent(props.editionId)}/progress`,
    })
  }
  return items
})
</script>

<template>
  <nav class="review-workspace-tabs" aria-label="作品与评审">
    <router-link
      v-for="tab in tabs"
      :key="tab.key"
      :to="tab.to"
      class="review-workspace-tabs__item"
      :class="{ 'is-active': tab.key === active }"
      :aria-current="tab.key === active ? 'page' : undefined"
    >
      {{ tab.label }}
    </router-link>
  </nav>
</template>

<style scoped>
.review-workspace-tabs {
  display: flex;
  min-width: 0;
  max-width: 100%;
  gap: var(--space-1);
  padding: 0 var(--space-4);
  overflow-x: auto;
  border-top: 1px solid rgb(33 87 72 / 0.1);
  background: rgb(255 255 255 / 0.72);
  scrollbar-width: thin;
}

.review-workspace-tabs__item {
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

.review-workspace-tabs__item::after {
  position: absolute;
  right: var(--space-4);
  bottom: 0;
  left: var(--space-4);
  height: 2px;
  border-radius: var(--radius-pill);
  background: transparent;
  content: "";
}

.review-workspace-tabs__item:hover {
  color: var(--color-primary);
  background: rgb(255 255 255 / 0.85);
}

.review-workspace-tabs__item.is-active {
  color: var(--color-primary);
  font-weight: var(--font-weight-semibold);
}

.review-workspace-tabs__item.is-active::after {
  background: var(--color-primary);
}

.review-workspace-tabs__item:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: -2px;
}

@media (max-width: 640px) {
  .review-workspace-tabs {
    flex-wrap: wrap;
    padding-inline: var(--space-2);
    overflow-x: visible;
  }

  .review-workspace-tabs__item {
    min-height: 44px;
    padding-inline: var(--space-2);
  }
}
</style>
