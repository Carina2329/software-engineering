<script setup lang="ts">
withDefaults(defineProps<{
  title?: string
  description?: string
  ariaLabel?: string
  loading?: boolean
  disabled?: boolean
}>(), {
  title: '',
  description: '',
  ariaLabel: '筛选条件',
  loading: false,
  disabled: false,
})
</script>

<template>
  <section class="filter-panel" :aria-label="ariaLabel" :aria-busy="loading" :aria-disabled="disabled">
    <header v-if="title || description || $slots.actions" class="filter-panel__header">
      <div>
        <h2 v-if="title" class="filter-panel__title">{{ title }}</h2>
        <p v-if="description" class="filter-panel__description">{{ description }}</p>
      </div>
      <div v-if="$slots.actions" class="filter-panel__actions"><slot name="actions" /></div>
    </header>
    <fieldset
      class="filter-panel__body"
      :class="{ 'is-disabled': disabled }"
      :disabled="disabled"
      :inert="disabled || loading"
      :aria-disabled="disabled || loading"
    >
      <slot />
    </fieldset>
  </section>
</template>

<style scoped>
.filter-panel { padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-surface); }
.filter-panel__header { display: flex; align-items: flex-start; justify-content: space-between; gap: var(--space-4); margin-bottom: var(--space-4); }
.filter-panel__title { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-base); font-weight: var(--font-weight-semibold); }
.filter-panel__description { margin: var(--space-1) 0 0; color: var(--color-text-secondary); font-size: var(--font-size-xs); line-height: var(--line-height-normal); }
.filter-panel__actions { display: flex; flex-wrap: wrap; justify-content: flex-end; gap: var(--space-2); }
.filter-panel__body { display: flex; flex-wrap: wrap; align-items: flex-end; gap: var(--space-3); min-width: 0; margin: 0; padding: 0; border: 0; }
.filter-panel__body.is-disabled { pointer-events: none; opacity: .6; }
.filter-panel :deep(.el-button) { min-height: 44px; }
@media (max-width: 640px) { .filter-panel__header { flex-direction: column; } .filter-panel__actions, .filter-panel__body { width: 100%; } .filter-panel__body :deep(.el-form-item), .filter-panel__body :deep(.el-input), .filter-panel__body :deep(.el-select) { width: 100%; } }
</style>
