<script setup lang="ts">
withDefaults(defineProps<{
  tone?: 'brand' | 'plain'
  context?: string
  title: string
  description?: string
  rounded?: boolean
}>(), {
  tone: 'brand',
  context: '',
  description: '',
  rounded: false,
})
</script>

<template>
  <header
    class="admin-workspace-header"
    :class="[
      `is-${tone}`,
      { 'is-rounded': rounded },
    ]"
  >
    <div class="admin-workspace-header__copy">
      <p v-if="context" class="admin-workspace-header__context">
        {{ context }}
      </p>
      <h1>{{ title }}</h1>
      <p v-if="description" class="admin-workspace-header__description">
        {{ description }}
      </p>
      <div v-if="$slots.meta" class="admin-workspace-header__meta">
        <slot name="meta" />
      </div>
    </div>

    <div
      v-if="$slots.actions || $slots.default"
      class="admin-workspace-header__actions"
    >
      <slot name="actions" />
      <slot />
    </div>
  </header>
</template>

<style scoped>
.admin-workspace-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-6);
  min-width: 0;
  padding: var(--space-6);
  box-sizing: border-box;
}

.admin-workspace-header.is-rounded {
  border-radius: var(--radius-lg);
}

.admin-workspace-header.is-brand {
  color: var(--color-text-inverse);
  background:
    radial-gradient(circle at 92% 8%, rgb(216 186 112 / 0.3), transparent 17rem),
    linear-gradient(135deg, #173f35, #2e6352);
}

.admin-workspace-header.is-plain {
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.admin-workspace-header__copy {
  min-width: 0;
}

.admin-workspace-header__context,
.admin-workspace-header h1,
.admin-workspace-header__description {
  margin: 0;
}

.admin-workspace-header__context {
  margin-bottom: var(--space-2);
  color: #d8ba70;
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  overflow-wrap: anywhere;
}

.admin-workspace-header h1 {
  color: var(--color-text-primary);
  font-size: clamp(26px, 2.4vw, 32px);
  font-weight: var(--font-weight-semibold);
  letter-spacing: -0.02em;
  line-height: var(--line-height-tight);
  overflow-wrap: anywhere;
}

.admin-workspace-header__description {
  max-width: 72ch;
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.admin-workspace-header__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.admin-workspace-header__actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.admin-workspace-header.is-brand h1 {
  color: var(--color-text-inverse);
}

.admin-workspace-header.is-brand .admin-workspace-header__description,
.admin-workspace-header.is-brand .admin-workspace-header__meta {
  color: rgb(255 255 255 / 0.72);
}

.admin-workspace-header.is-brand .admin-workspace-header__context {
  color: #d8ba70;
}

.admin-workspace-header.is-brand
  .admin-workspace-header__meta
  :deep(.status-tag) {
  --el-tag-bg-color: rgb(255 255 255 / 0.12);
  --el-tag-border-color: rgb(255 255 255 / 0.2);
  --el-tag-text-color: #f7fbf9;
}

.admin-workspace-header__actions :deep(.el-button) {
  min-height: 44px;
  margin-left: 0;
}

.admin-workspace-header.is-brand .admin-workspace-header__actions :deep(.el-button) {
  --el-button-text-color: var(--color-primary);
  --el-button-bg-color: var(--color-bg-surface);
  --el-button-border-color: var(--color-bg-surface);
  --el-button-hover-text-color: var(--color-text-primary);
  --el-button-hover-bg-color: var(--color-primary-soft);
  --el-button-hover-border-color: var(--color-primary-soft);
}

@media (max-width: 760px) {
  .admin-workspace-header {
    align-items: stretch;
    flex-direction: column;
    gap: var(--space-4);
    padding: var(--space-4);
  }

  .admin-workspace-header h1 {
    font-size: 24px;
  }

  .admin-workspace-header__description {
    margin-top: var(--space-1);
  }

  .admin-workspace-header__actions {
    justify-content: flex-start;
  }
}
</style>
