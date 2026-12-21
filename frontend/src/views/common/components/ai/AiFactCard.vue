<script setup lang="ts">
/**
 * AI 回答附带的“已核验事实”卡片。
 *
 * 只展示 FACT_LABELS 白名单内的字段，避免后端新增或内部字段直接暴露；
 * 字段值统一经 formatFactValue 脱敏/格式化，时间按 Asia/Shanghai 展示。
 * 超过 4 项时默认折叠，仅显示前 4 项，可点击展开全部或收起。
 */
import { computed, ref } from 'vue'
import { FACT_LABELS, formatAsOf, formatFactValue } from './aiTypes'
import type { AiFactItem } from './aiTypes'

/** items 为事实项列表；asOf 为事实数据截止时间，缺省时格式化为“当前数据”。 */
const props = defineProps<{
  items: AiFactItem[]
  asOf?: string | null
}>()

// 是否展开全部事实项；默认折叠。
const expanded = ref(false)

// 仅保留有中文标签白名单的字段，过滤掉未知或内部字段。
const visibleItems = computed(() =>
  props.items.filter((item) => Object.prototype.hasOwnProperty.call(FACT_LABELS, item.key)),
)

// 当前展示项：展开或总数不超过 4 时展示全部，否则只展示前 4 项。
const shownItems = computed(() => {
  // 已展开或总项数不超过 4 时，展示全部可见项。
  if (expanded.value || visibleItems.value.length <= 4) return visibleItems.value
  // 折叠状态下只截取前 4 项展示。
  return visibleItems.value.slice(0, 4)
})

// 是否存在被折叠的项，决定是否显示“展开全部/收起”按钮。
const hasMore = computed(() => visibleItems.value.length > 4)
</script>

<template>
  <!-- 没有可展示的白名单字段时整卡不渲染 -->
  <section v-if="visibleItems.length" class="ai-fact-card">
    <!-- 卡片标题：左侧固定文案，右侧为事实数据截止时间 -->
    <header class="ai-card-title">
      <span>当前报名信息</span>
      <!-- 事实数据截止时间，按 Asia/Shanghai 展示 -->
      <span class="ai-card-meta">{{ formatAsOf(asOf) }}</span>
    </header>
    <!-- 事实网格：每项展示中文标签与格式化后的值 -->
    <dl class="ai-fact-grid">
      <!-- 单个事实项：key 唯一，标签取自白名单映射，值经 formatFactValue 格式化 -->
      <div v-for="item in shownItems" :key="item.key" class="ai-fact-item">
        <dt>{{ FACT_LABELS[item.key] }}</dt>
        <dd>{{ formatFactValue(item.key, item.value) }}</dd>
      </div>
    </dl>
    <!-- 超过 4 项时提供展开全部/收起切换按钮 -->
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
