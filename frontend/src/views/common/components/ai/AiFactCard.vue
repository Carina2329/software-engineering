<script setup lang="ts">
import { computed, ref } from 'vue'
import { FACT_LABELS, formatAsOf, formatFactValue } from './aiTypes'
import type { AiFactItem } from './aiTypes'

const props = defineProps<{
  items: AiFactItem[]
  asOf?: string | null
}>()

const expanded = ref(false)

const visibleItems = computed(() =>
  props.items.filter((item) => Object.prototype.hasOwnProperty.call(FACT_LABELS, item.key)),
)

const shownItems = computed(() => {
  if (expanded.value || visibleItems.value.length <= 4) return visibleItems.value
  return visibleItems.value.slice(0, 4)
})

const hasMore = computed(() => visibleItems.value.length > 4)
</script>

<template>
  <section v-if="visibleItems.length" class="ai-fact-card">
    <header class="ai-card-title">
      <span>当前报名信息</span>
      <span class="ai-card-meta">{{ formatAsOf(asOf) }}</span>
    </header>
    <dl class="ai-fact-grid">
      <div v-for="item in shownItems" :key="item.key" class="ai-fact-item">
        <dt>{{ FACT_LABELS[item.key] }}</dt>
        <dd>{{ formatFactValue(item.key, item.value) }}</dd>
      </div>
    </dl>
    <button
      v-if="hasMore"
      type="button"
      class="ai-text-button"
      @click="expanded = !expanded"
    >
      {{ expanded ? '收起' : '展开全部' }}
    </button>
  </section>
</template>

<style scoped>
.ai-fact-card {
  display: grid;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ai-card-title {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  color: var(--color-text-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.ai-card-meta {
  color: var(--color-text-muted);
  font-weight: var(--font-weight-regular);
}

.ai-fact-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-2) var(--space-4);
  margin: 0;
}

.ai-fact-item {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.ai-fact-item dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.ai-fact-item dd {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  word-break: break-word;
}

.ai-text-button {
  justify-self: start;
  padding: 0;
  border: 0;
  background: transparent;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  cursor: pointer;
}

@media (max-width: 640px) {
  .ai-fact-grid {
    grid-template-columns: 1fr;
  }
}
</style>
