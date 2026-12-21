<script setup lang="ts">
const props = withDefaults(defineProps<{
  title?: string
  description?: string
  ariaLabel?: string
  loading?: boolean
  disabled?: boolean
  embedded?: boolean
}>(), {
  title: '',
  description: '',
  ariaLabel: '筛选条件',
  loading: false,
  disabled: false,
  embedded: false,
})

function blockWhenBusy(event: Event): void {
  if (!props.disabled && !props.loading) return
  event.preventDefault()
  event.stopPropagation()
}
</script>

<template>
  <section
    class="filter-panel"
    :class="{ 'is-embedded': embedded }"
    :aria-label="ariaLabel"
    :aria-busy="loading"
    :aria-disabled="disabled || loading"
  >
    <fieldset
      v-loading="loading"
      class="filter-panel__fieldset"
      :disabled="disabled || loading"
      :inert="disabled || loading"
      :aria-busy="loading"
      :aria-disabled="disabled || loading"
      @click.capture="blockWhenBusy"
      @keydown.capture="blockWhenBusy"
    >
      <header v-if="title || description" class="filter-panel__header">
        <div>
          <h2 v-if="title" class="filter-panel__title">{{ title }}</h2>
          <p v-if="description" class="filter-panel__description">{{ description }}</p>
        </div>
      </header>
      <div class="filter-panel__content">
        <div class="filter-panel__body">
          <slot />
        </div>
        <div v-if="$slots.actions" class="filter-panel__actions">
          <slot name="actions" />
        </div>
      </div>
    </fieldset>
  </section>
</template>

<style scoped>
.filter-panel {
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.filter-panel.is-embedded {
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
}

.filter-panel__fieldset {
  position: relative;
  display: block;
  min-width: 0;
  margin: 0;
  padding: 0;
  border: 0;
}

.filter-panel__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.filter-panel__title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.filter-panel__description {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.filter-panel__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: var(--space-2);
}

.filter-panel__content {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: end;
  gap: var(--space-3);
}

.filter-panel__body {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-end;
  gap: var(--space-3);
  min-width: 0;
}

.filter-panel :deep(.el-button) {
  min-height: 44px;
}

@media (max-width: 640px) {
  .filter-panel__header {
    flex-direction: column;
  }

  .filter-panel__actions,
  .filter-panel__body {
    width: 100%;
  }

  .filter-panel__content {
    grid-template-columns: 1fr;
  }

  .filter-panel__body :deep(.el-form-item),
  .filter-panel__body :deep(.el-input),
  .filter-panel__body :deep(.el-select) {
    width: 100%;
  }
}
</style>
