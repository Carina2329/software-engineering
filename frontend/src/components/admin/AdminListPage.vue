<script setup lang="ts">
withDefaults(defineProps<{
  title: string
  subtitle?: string
}>(), {
  subtitle: '',
})
</script>

<template>
  <div class="admin-list-page">
    <el-card class="admin-list-card" shadow="never">
      <template #header>
        <div class="admin-list-card__header">
          <div class="admin-list-card__heading">
            <h1>{{ title }}</h1>
            <p v-if="subtitle">{{ subtitle }}</p>
          </div>
          <div v-if="$slots.actions" class="admin-list-card__actions">
            <slot name="actions" />
          </div>
        </div>
      </template>

      <div v-if="$slots.toolbar" class="admin-list-card__toolbar">
        <slot name="toolbar" />
      </div>

      <div v-if="$slots.filters" class="admin-list-card__filters">
        <slot name="filters" />
      </div>

      <div class="admin-list-card__content">
        <slot />
      </div>

      <footer v-if="$slots.footer" class="admin-list-card__footer">
        <slot name="footer" />
      </footer>
    </el-card>
  </div>
</template>

<style scoped>
.admin-list-page {
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.admin-list-card {
  min-width: 0;
  overflow: hidden;
  border-color: var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 6px 20px rgb(23 53 46 / 0.04);
}

.admin-list-card :deep(.el-card__header) {
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.admin-list-card :deep(.el-card__body) {
  padding: 0;
}

.admin-list-card__header {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.admin-list-card__heading {
  min-width: 0;
}

.admin-list-card__heading h2,
.admin-list-card__heading p {
  margin: 0;
}

.admin-list-card__heading h1 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: clamp(24px, 2.2vw, 28px);
  font-weight: var(--font-weight-semibold);
  letter-spacing: -0.02em;
  line-height: var(--line-height-tight);
}

.admin-list-card__heading p {
  max-width: 64ch;
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.admin-list-card__actions {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.admin-list-card__toolbar {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-6) 0;
}

.admin-list-card__filters {
  min-width: 0;
  padding: var(--space-4) var(--space-6);
  border-bottom: 1px solid var(--color-border-light);
  background: var(--color-bg-surface);
}

.admin-list-card__content {
  min-width: 0;
  padding: var(--space-5) var(--space-6);
}

.admin-list-card__content :deep(.el-table th.el-table__header-cell) {
  height: 48px;
  padding-block: 10px;
}

.admin-list-card__content :deep(.el-table td.el-table__cell) {
  height: 64px;
  padding-block: 12px;
}

.admin-list-card__content :deep(.el-table--border .el-table__cell) {
  border-right: 0;
}

.admin-list-card__content :deep(.el-table--border::after),
.admin-list-card__content :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.admin-list-card__footer {
  display: flex;
  min-width: 0;
  align-items: center;
  justify-content: flex-end;
  padding: var(--space-3) var(--space-6);
  border-top: 1px solid var(--color-border-light);
}

@media (max-width: 640px) {
  .admin-list-page {
    padding: var(--space-3);
  }

  .admin-list-card :deep(.el-card__header) {
    padding: var(--space-4);
  }

  .admin-list-card__filters,
  .admin-list-card__content,
  .admin-list-card__toolbar {
    padding: var(--space-4);
  }

  .admin-list-card__header {
    align-items: stretch;
    flex-direction: column;
  }

  .admin-list-card__actions {
    justify-content: flex-start;
  }

  .admin-list-card__actions :deep(.el-button) {
    flex: 1 1 auto;
  }

  .admin-list-card__actions :deep(.el-input) {
    flex: 1 1 auto;
  }

  .admin-list-card__toolbar {
    flex-direction: column;
    align-items: stretch;
  }

  .admin-list-card__footer {
    align-items: stretch;
    padding: var(--space-3) var(--space-4);
  }
}
</style>
