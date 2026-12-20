<script setup lang="ts">
import { computed } from 'vue'
import StatusTag from '../common/StatusTag.vue'
import HighlightedText from './HighlightedText.vue'
import {
  CONTEST_LEVEL_LABELS,
  EDITION_STATUS_LABELS,
  formatContestOrganizer,
} from '../../types/contest'
import type { EditionStatus } from '../../types/contest'
import type { HighlightSegment, SearchResultItem } from '../../types/search'

const props = defineProps<{
  item: SearchResultItem
}>()

const emit = defineEmits<{
  openEdition: [editionId: string]
}>()

const contestHighlight = computed<HighlightSegment[]>(() =>
  // ES 的高亮结果可能为空；比赛名称本身仍然必须展示。
  props.item.highlights.contest_name.length > 0
    ? props.item.highlights.contest_name
    : [{ text: props.item.contest_name, highlighted: false }],
)

const introHighlight = computed<HighlightSegment[]>(
  () => props.item.highlights.intro,
)

function statusTone(status: EditionStatus): 'success' | 'warning' | 'info' | 'primary' {
  // 这里只决定标签颜色，不改变真实状态值。
  if (status === 'REGISTERING') return 'success'
  if (status === 'SUBMITTING' || status === 'REVIEWING') return 'primary'
  if (status === 'PUBLISHING') return 'warning'
  return 'info'
}
</script>

<template>
  <article class="search-result-card">
    <header class="result-topline">
      <div class="result-tags">
        <el-tag effect="plain">{{ CONTEST_LEVEL_LABELS[item.level] }}</el-tag>
        <el-tag v-if="item.category_name" effect="plain" type="success">
          {{ item.category_name }}
        </el-tag>
        <StatusTag
          :label="EDITION_STATUS_LABELS[item.status]"
          :tone="statusTone(item.status)"
        />
      </div>
      <span v-if="formatContestOrganizer(item.organizer)" class="organizer">
        主办：{{ formatContestOrganizer(item.organizer) }}
      </span>
    </header>

    <h2 class="result-title">
      <HighlightedText :segments="contestHighlight" />
    </h2>
    <p class="result-edition">
      <HighlightedText
        :segments="item.highlights.edition_name"
        :fallback="item.edition_name"
      />
    </p>

    <p v-if="introHighlight.length" class="result-intro">
      <HighlightedText :segments="introHighlight" />
    </p>

    <!-- 一张竞赛卡可能命中多个届次，按钮只负责把 edition_id 交给父页面。 -->
    <div v-if="item.matched_editions.length" class="matched-editions">
      <p>命中届次</p>
      <div class="matched-edition-list">
        <el-button
          v-for="edition in item.matched_editions"
          :key="edition.edition_id"
          plain
          @click="emit('openEdition', edition.edition_id)"
        >
          {{ edition.edition_name }}
        </el-button>
      </div>
    </div>
  </article>
</template>

<style scoped>
.search-result-card {
  display: grid;
  gap: var(--space-3);
  padding: var(--space-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: var(--shadow-sm);
}

.result-topline {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.result-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.organizer {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  text-align: right;
}

.result-title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-tight);
}

.result-edition,
.result-intro {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.result-edition {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
}

.matched-editions {
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.matched-editions > p {
  margin: 0 0 var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.matched-edition-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.matched-edition-list :deep(.el-button) {
  min-height: 44px;
  max-width: 100%;
  height: auto;
  padding-top: var(--space-2);
  padding-bottom: var(--space-2);
  white-space: normal;
}

@media (max-width: 640px) {
  .search-result-card {
    padding: var(--space-4);
  }

  .result-topline {
    align-items: flex-start;
    flex-direction: column;
  }

  .organizer {
    text-align: left;
  }

  .result-title {
    font-size: var(--font-size-lg);
  }
}
</style>
