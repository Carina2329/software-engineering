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
  // 后端正常会给出结构化片段；没有片段但提供了 fallback 时，仍按普通文本显示。
  if (props.segments.length > 0) return props.segments
  return props.fallback
    ? [{ text: props.fallback, highlighted: false }]
    : []
})
</script>

<template>
  <!-- 只输出 span 和 mark，不拼接 HTML 字符串，也不使用 v-html。 -->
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
