<script setup lang="ts">
import { computed } from 'vue'
import type { HighlightSegment } from '../../types/search'

const props = withDefaults(defineProps<{
  segments?: HighlightSegment[]
  fallback?: string
}>(), {
  segments: () => [],
  fallback: '',
})

const resolvedSegments = computed<HighlightSegment[]>(() => {
  if (props.segments.length > 0) return props.segments
  return props.fallback
    ? [{ text: props.fallback, highlighted: false }]
    : []
})
</script>

<template>
  <template v-for="(segment, index) in resolvedSegments" :key="`${index}-${segment.text}`">
    <mark v-if="segment.highlighted" class="highlight-mark">{{ segment.text }}</mark>
    <span v-else>{{ segment.text }}</span>
  </template>
</template>

<style scoped>
.highlight-mark {
  padding: 0 0.08em;
  color: var(--color-text-primary);
  background: #f4df9d;
  border-radius: 3px;
}
</style>
