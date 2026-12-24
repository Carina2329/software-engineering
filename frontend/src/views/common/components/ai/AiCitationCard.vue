<script setup lang="ts">
/**
 * AI 回答引用来源卡片。
 *
 * 展示知识库引用片段（中文文档标题、章节名称、摘要与适用日期），
 * 点击可展开/收起摘要并通知父组件切换当前高亮引用编号。
 * 摘要默认两行截断，展开后完整展示；日期按 Asia/Shanghai 仅显示日期部分。
 */
import { computed, ref } from 'vue'
import { formatCitationSection, formatCitationTitle, formatUserDate } from './aiTypes'
import type { AiCitation } from './aiTypes'

/** citation 为引用数据；active 表示该引用当前是否被选中高亮（由父组件控制）。 */
const props = defineProps<{
  citation: AiCitation
  active?: boolean
}>()

/** 点击卡片时触发，携带引用编号 index，供父组件联动正文脚注与卡片高亮。 */
const emit = defineEmits<{
  (event: 'select', index: number): void
}>()

// 控制摘要是否展开；仅影响本卡片的文本截断展示。
const expanded = ref(false)
const displayTitle = computed(() => formatCitationTitle(props.citation.doc_title))
const displaySection = computed(() => formatCitationSection(props.citation.section_path))

/** 切换摘要展开状态，并通知父组件当前选中的引用编号。 */
function toggle(): void {
  // 取反展开状态：收起变展开，展开变收起。
  expanded.value = !expanded.value
  // 把当前引用编号通知父组件，用于正文脚注与卡片高亮联动。
  emit('select', props.citation.index)
}
</script>

<template>
  <!-- 整张卡片作为按钮，点击切换展开并同步高亮；aria-expanded 反映展开状态 -->
  <button
    type="button"
    :class="['ai-citation-card', { 'is-active': active }]"
    :aria-expanded="expanded"
    @click="toggle"
  >
    <!-- 引用编号：与回答正文中的 [n] 脚注编号一一对应 -->
    <span class="ai-citation-index">[{{ citation.index }}]</span>
    <!-- 卡片主体：依次展示文档标题、摘要与生效日期 -->
    <span class="ai-citation-body">
      <!-- 只展示中文文档标题与章节名称，不把文件名、版本号和页码暴露给用户 -->
      <span class="ai-citation-title">
        《{{ displayTitle }}》
        <template v-if="displaySection"> · {{ displaySection }}</template>
      </span>
      <!-- 摘要默认两行截断，展开后完整显示 -->
      <span :class="['ai-citation-snippet', { 'is-expanded': expanded }]">
        {{ citation.snippet }}
      </span>
      <!-- 生效日期仅显示日期，不显示时分 -->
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
