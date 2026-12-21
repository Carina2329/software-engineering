<script setup lang="ts">
/**
 * 赛事运行摘要面板（纯展示组件）。
 *
 * 展示竞赛系列总数、已发布届次总数，以及按校级/省级/国家级拆分的届次分布条。
 * 数据直接来自总览快照的 `contest_operations`，组件不做排序或截断；缺失时由
 * 父页面传入零值空结构兜底。
 */
// 引入 Vue 计算属性 API。
import { computed } from 'vue'
// 仅引入竞赛级别与赛事运行摘要类型，编译后会被擦除。
import type { ContestLevel, DashboardContestOperations } from '../../types/dashboard'

/** 赛事运行摘要数据，包含系列数、已发布届次数与各级别分布。 */
const props = defineProps<{
  data: DashboardContestOperations
}>()

/** 竞赛级别到中文标签的固定映射。 */
const levelLabels: Record<ContestLevel, string> = {
  // 校级竞赛。
  SCHOOL: '校级',
  // 省级竞赛。
  PROVINCE: '省级',
  // 国家级竞赛。
  NATIONAL: '国家级',
}

/** 为每个级别分布项附加中文标签，模板据此渲染每一行进度条。 */
const levelRows = computed(() =>
  // 遍历各级别分布项，为每项追加中文标签供模板渲染。
  props.data.level_distribution.map((item) => ({
    // 保留原始 level 与 count 字段。
    ...item,
    // 根据 level 映射出中文标签（校级/省级/国家级）。
    label: levelLabels[item.level],
  })),
)
</script>

<template>
  <section class="operation-panel">
    <header class="panel-heading">
      <div>
        <span class="eyebrow">赛事概况</span>
        <h2>赛事运行摘要</h2>
      </div>
      <span class="panel-meta">全部届次（含草稿）</span>
    </header>

    <div class="operation-summary">
      <!-- 竞赛系列总数 -->
      <div class="operation-number">
        <span>竞赛系列</span>
        <strong>{{ data.contest_series_count }}</strong>
      </div>
      <!-- 已发布届次总数 -->
      <div class="operation-number">
        <span>已发布届次</span>
        <strong>{{ data.published_edition_count }}</strong>
      </div>
    </div>

    <!-- 按级别逐行展示：级别标签、占比进度条、该级别届次数 -->
    <div class="level-list">
      <div v-for="item in levelRows" :key="item.level" class="level-row">
        <!-- 级别中文标签 -->
        <span>{{ item.label }}</span>
        <!-- 进度条轨道 -->
        <div class="level-track">
          <!-- 进度条宽度 = 该级别届次数 / 已发布届次总数；分母为 0 时宽度按 0% 处理 -->
          <span
            class="level-fill"
            :style="{ width: `${data.published_edition_count > 0 ? (item.count / data.published_edition_count) * 100 : 0}%` }"
          ></span>
        </div>
        <!-- 该级别已发布届次数 -->
        <strong>{{ item.count }}</strong>
      </div>
    </div>
  </section>
</template>

<style scoped>
.operation-panel {
  min-width: 0;
  padding: clamp(16px, 1.3vw, 24px);
  border: 1px solid rgba(223, 195, 122, 0.18);
  border-radius: 18px;
  background: rgba(10, 30, 27, 0.7);
}

.panel-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
}

.eyebrow {
  color: #8aa99c;
  font-size: 10px;
  letter-spacing: 0.16em;
}

h2 {
  margin: 5px 0 0;
  color: #f5f0e4;
  font-size: clamp(16px, 1.15vw, 21px);
  font-weight: 600;
}

.panel-meta {
  color: #91a19a;
  font-size: 12px;
  white-space: nowrap;
}

.operation-summary {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  margin-top: 18px;
}

.operation-number {
  padding: 14px;
  border: 1px solid rgba(223, 195, 122, 0.14);
  border-radius: 12px;
  background: rgba(255, 255, 255, 0.035);
}

.operation-number span {
  display: block;
  color: #aebdb6;
  font-size: 12px;
}

.operation-number strong {
  display: block;
  margin-top: 8px;
  color: #dfc37a;
  font-family: Georgia, 'Times New Roman', serif;
  font-size: clamp(26px, 2vw, 38px);
  line-height: 1;
}

.level-list {
  display: grid;
  gap: 15px;
  margin-top: 22px;
}

.level-row {
  display: grid;
  grid-template-columns: 48px minmax(0, 1fr) 24px;
  align-items: center;
  gap: 10px;
  color: #b9c6c1;
  font-size: 13px;
}

.level-track {
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.08);
}

.level-fill {
  display: block;
  height: 100%;
  border-radius: inherit;
  background: linear-gradient(90deg, #6d9f8a, #dfc37a);
}

.level-row strong {
  color: #f1eadb;
  text-align: right;
}
</style>
