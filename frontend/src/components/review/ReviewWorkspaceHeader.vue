<script setup lang="ts">
import StatusTag from '../common/StatusTag.vue'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'

withDefaults(defineProps<{
  contestName?: string
  editionName?: string
  year?: number | null
  statusLabel?: string
  statusTone?: Tone
}>(), {
  contestName: '作品与评审',
  editionName: '评审工作区',
  year: null,
  statusLabel: '',
  statusTone: 'info',
})

const emit = defineEmits<{ switchEdition: [] }>()
</script>

<template>
  <header class="review-workspace-header">
    <div class="review-workspace-header__copy">
      <p>{{ contestName }}</p>
      <h1>{{ editionName }}</h1>
      <div class="review-workspace-header__meta">
        <span v-if="year" class="review-workspace-header__year">{{ year }} 年</span>
        <StatusTag v-if="statusLabel" :label="statusLabel" :tone="statusTone" />
      </div>
    </div>
    <el-button class="review-workspace-header__switch" plain @click="emit('switchEdition')">
      切换届次
    </el-button>
  </header>
</template>

<style scoped>
.review-workspace-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-5) var(--space-6);
  color: var(--color-text-inverse);
  background:
    radial-gradient(circle at 94% 12%, rgb(216 186 112 / 0.24), transparent 16rem),
    linear-gradient(135deg, #173f35, #2e6352);
}

.review-workspace-header__copy {
  min-width: 0;
}

.review-workspace-header__copy p,
.review-workspace-header__copy h1 {
  margin: 0;
}

.review-workspace-header__copy p {
  color: #d8ba70;
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  overflow-wrap: anywhere;
}

.review-workspace-header__copy h1 {
  margin-top: var(--space-1);
  color: var(--color-text-inverse);
  font-size: clamp(21px, 2vw, 28px);
  line-height: var(--line-height-tight);
  overflow-wrap: anywhere;
}

.review-workspace-header__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-2);
  color: rgb(255 255 255 / 0.7);
  font-size: var(--font-size-xs);
}

.review-workspace-header__meta :deep(.status-tag) {
  --el-tag-bg-color: rgb(255 255 255 / 0.12);
  --el-tag-border-color: rgb(255 255 255 / 0.2);
  --el-tag-text-color: #f7fbf9;
}

.review-workspace-header__switch {
  flex: 0 0 auto;
  --el-button-text-color: var(--color-primary);
  --el-button-bg-color: var(--color-bg-surface);
  --el-button-border-color: var(--color-bg-surface);
  --el-button-hover-text-color: var(--color-text-primary);
  --el-button-hover-bg-color: var(--color-primary-soft);
  --el-button-hover-border-color: var(--color-primary-soft);
}

@media (max-width: 760px) {
  .review-workspace-header {
    align-items: center;
    gap: var(--space-3);
    padding: var(--space-3) var(--space-4);
  }

  .review-workspace-header__copy h1 {
    margin-top: 2px;
    font-size: 20px;
  }

  .review-workspace-header__meta {
    margin-top: var(--space-1);
  }

  .review-workspace-header__year {
    display: none;
  }

  .review-workspace-header__switch {
    min-height: 44px;
    padding-inline: var(--space-3);
  }
}
</style>
