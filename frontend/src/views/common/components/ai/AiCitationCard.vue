<script setup lang="ts">
import { ref } from 'vue'
import { formatUserDate } from './aiTypes'
import type { AiCitation } from './aiTypes'

const props = defineProps<{
  citation: AiCitation
  active?: boolean
}>()

const emit = defineEmits<{
  (event: 'select', index: number): void
}>()

const expanded = ref(false)

function toggle(): void {
  expanded.value = !expanded.value
  emit('select', props.citation.index)
}
</script>

<template>
  <button
    type="button"
    :class="['ai-citation-card', { 'is-active': active }]"
    :aria-expanded="expanded"
    @click="toggle"
  >
    <span class="ai-citation-index">[{{ citation.index }}]</span>
    <span class="ai-citation-body">
      <span class="ai-citation-title">
        《{{ citation.doc_title }}》第 {{ citation.doc_version }} 版
        <template v-if="citation.section_path"> · {{ citation.section_path }}</template>
        <template v-if="citation.page_no"> · 第 {{ citation.page_no }} 页</template>
      </span>
      <span :class="['ai-citation-snippet', { 'is-expanded': expanded }]">
        {{ citation.snippet }}
      </span>
      <span v-if="citation.effective_from" class="ai-citation-date">
        自 {{ formatUserDate(citation.effective_from, false) }} 起适用
      </span>
    </span>
  </button>
</template>

<style scoped>
.ai-citation-card {
  display: flex;
  width: 100%;
  gap: var(--space-2);
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
  color: inherit;
  text-align: left;
  cursor: pointer;
  transition: border-color var(--duration-fast), background var(--duration-fast);
}

.ai-citation-card:hover,
.ai-citation-card.is-active {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.ai-citation-index {
  flex-shrink: 0;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.ai-citation-body {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.ai-citation-title {
  color: var(--color-text-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-normal);
}

.ai-citation-snippet {
  display: -webkit-box;
  overflow: hidden;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
}

.ai-citation-snippet.is-expanded {
  display: block;
  -webkit-line-clamp: unset;
}

.ai-citation-date {
  color: var(--color-text-muted);
  font-size: 11px;
}
</style>
