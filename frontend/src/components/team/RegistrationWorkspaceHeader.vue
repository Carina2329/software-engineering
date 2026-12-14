<script setup lang="ts">
import StatusTag from '../common/StatusTag.vue'

type Tone = 'primary' | 'success' | 'warning' | 'danger' | 'info'

withDefaults(defineProps<{
  contestName?: string
  editionName?: string
  year?: number | null
  statusLabel?: string
  statusTone?: Tone
  backLabel?: string
}>(), {
  contestName: '报名与队伍',
  editionName: '选择竞赛与届次',
  year: null,
  statusLabel: '',
  statusTone: 'info',
  backLabel: '',
})

const emit = defineEmits<{
  back: []
}>()
</script>

<template>
  <header class="registration-workspace-header">
    <div>
      <p>{{ contestName }}</p>
      <h1>{{ editionName }}</h1>
      <div class="registration-workspace-header__meta">
        <span v-if="year">{{ year }} 年</span>
        <StatusTag v-if="statusLabel" :label="statusLabel" :tone="statusTone" />
      </div>
    </div>
    <div class="registration-workspace-header__actions">
      <slot />
      <el-button v-if="backLabel" plain @click="emit('back')">{{ backLabel }}</el-button>
    </div>
  </header>
</template>

<style scoped>
.registration-workspace-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-6);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.registration-workspace-header > div {
  min-width: 0;
}

.registration-workspace-header p,
.registration-workspace-header h1 {
  margin: 0;
}

.registration-workspace-header p {
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.registration-workspace-header h1 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
}

.registration-workspace-header__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.registration-workspace-header__actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

@media (max-width: 760px) {
  .registration-workspace-header {
    align-items: stretch;
    flex-direction: column;
    padding: var(--space-4);
  }

  .registration-workspace-header__actions {
    justify-content: flex-start;
  }
}
</style>
