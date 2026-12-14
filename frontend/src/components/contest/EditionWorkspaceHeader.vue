<script setup lang="ts">
import StatusTag from '../common/StatusTag.vue'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'
type Variant = 'default' | 'brand'

withDefaults(defineProps<{
  variant?: Variant
  contestName?: string
  editionName?: string
  year?: number | null
  statusLabel?: string
  statusTone?: Tone
  readOnly?: boolean
  backLabel?: string
}>(), {
  variant: 'default',
  contestName: '当前竞赛',
  editionName: '当前届次',
  year: null,
  statusLabel: '',
  statusTone: 'info',
  readOnly: false,
  backLabel: '返回届次列表',
})

const emit = defineEmits<{
  back: []
}>()
</script>

<template>
  <header
    class="edition-workspace-header"
    :class="{ 'is-brand': variant === 'brand' }"
  >
    <div class="edition-workspace-header__copy">
      <p>{{ contestName }}</p>
      <h1>{{ editionName }}</h1>
      <div class="edition-workspace-header__meta">
        <span v-if="year">{{ year }} 年</span>
        <StatusTag v-if="statusLabel" :label="statusLabel" :tone="statusTone" />
        <StatusTag v-if="readOnly" label="只读" tone="danger" />
        <slot name="meta" />
      </div>
    </div>
    <div class="edition-workspace-header__actions">
      <slot />
      <el-button class="edition-workspace-header__back" plain @click="emit('back')">
        {{ backLabel }}
      </el-button>
    </div>
  </header>
</template>

<style scoped>
.edition-workspace-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-6);
  padding: var(--space-6);
}

.edition-workspace-header__copy {
  min-width: 0;
}

.edition-workspace-header__copy p,
.edition-workspace-header__copy h1 {
  margin: 0;
}

.edition-workspace-header__copy p {
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.edition-workspace-header__copy h1 {
  margin-top: var(--space-2);
  color: var(--color-text-primary);
  font-size: clamp(24px, 2.3vw, 30px);
  letter-spacing: -0.02em;
  line-height: var(--line-height-tight);
}

.edition-workspace-header__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-3);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.edition-workspace-header__actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.edition-workspace-header.is-brand {
  color: var(--color-text-inverse);
  background:
    radial-gradient(circle at 92% 8%, rgb(216 186 112 / 0.3), transparent 17rem),
    linear-gradient(135deg, #173f35, #2e6352);
}

.edition-workspace-header.is-brand .edition-workspace-header__copy p {
  color: #d8ba70;
}

.edition-workspace-header.is-brand .edition-workspace-header__copy h1 {
  color: var(--color-text-inverse);
}

.edition-workspace-header.is-brand .edition-workspace-header__meta {
  color: rgb(255 255 255 / 0.7);
}

.edition-workspace-header.is-brand :deep(.status-tag) {
  --el-tag-bg-color: rgb(255 255 255 / 0.12);
  --el-tag-border-color: rgb(255 255 255 / 0.2);
  --el-tag-text-color: #f7fbf9;
}

.edition-workspace-header.is-brand :deep(.edition-workspace-header__back) {
  --el-button-text-color: var(--color-primary);
  --el-button-bg-color: var(--color-bg-surface);
  --el-button-border-color: var(--color-bg-surface);
  --el-button-hover-text-color: var(--color-text-primary);
  --el-button-hover-bg-color: var(--color-primary-soft);
  --el-button-hover-border-color: var(--color-primary-soft);
}

@media (max-width: 760px) {
  .edition-workspace-header {
    align-items: stretch;
    flex-direction: column;
    padding: var(--space-4);
  }

  .edition-workspace-header__actions {
    justify-content: flex-start;
  }
}
</style>
