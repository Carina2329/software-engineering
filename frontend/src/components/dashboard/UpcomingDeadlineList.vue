<script setup lang="ts">
/**
 * 近期报名截止届次列表（纯展示组件）。
 *
 * 数据来自总览快照的 `upcoming_deadlines`：后端已限定“最近 7 天”并截取最近
 * 5 项，前端不再排序或截断，按返回顺序渲染。截止时间通过 `formatShanghaiTime`
 * 统一按 `Asia/Shanghai` 展示，同时 `<time :datetime>` 保留后端原始时间字符串。
 */
// 仅引入类型定义，编译后会被擦除，不产生运行时代码。
import type { ContestLevel, DashboardDeadline } from '../../types/dashboard'
// 引入上海时区格式化函数，统一展示报名截止时间。
import { formatShanghaiTime } from '../../views/admin/dashboard/formatShanghaiTime'

/** 近期截止届次列表；空数组时模板展示空态文案。 */
defineProps<{
  data: DashboardDeadline[]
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
</script>

<template>
  <section class="deadline-panel">
    <header class="panel-heading">
      <div>
        <span class="eyebrow">近期截止</span>
        <h2>最近 7 天报名截止</h2>
      </div>
      <span class="panel-meta">展示最近 5 项</span>
    </header>

    <div v-if="data.length > 0" class="deadline-list">
      <!-- datetime 保留后端原始时间，展示文本统一转换为上海时区 -->
      <article v-for="item in data" :key="item.edition_id" class="deadline-item">
        <!-- 左侧：届次名称与所属竞赛系列 -->
        <div class="deadline-main">
          <!-- 届次名称 -->
          <strong>{{ item.edition_name }}</strong>
          <!-- 所属竞赛系列名称 -->
          <span>{{ item.contest_name }}</span>
        </div>
        <!-- 右侧：级别标签与截止时间 -->
        <div class="deadline-side">
          <!-- 级别中文标签，由 level 映射得到 -->
          <span class="level-tag">{{ levelLabels[item.level] }}</span>
          <!-- 截止时间：datetime 属性保留原始值，展示文本按上海时区格式化 -->
          <time :datetime="item.register_deadline">
            {{ formatShanghaiTime(item.register_deadline) }}
          </time>
        </div>
      </article>
    </div>
    <!-- 空数组时展示空态提示 -->
    <div v-else class="empty-state">最近 7 天没有报名截止的届次</div>
  </section>
</template>

<style scoped>
.deadline-panel {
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

.deadline-list {
  display: grid;
  gap: 10px;
  margin-top: 18px;
}

.deadline-item {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 18px;
  min-width: 0;
  padding: 12px 0;
  border-bottom: 1px solid rgba(255, 255, 255, 0.07);
}

.deadline-item:last-child {
  border-bottom: 0;
}

.deadline-main {
  min-width: 0;
}

.deadline-main strong,
.deadline-main span {
  display: block;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.deadline-main strong {
  color: #e8eee9;
  font-size: 14px;
  font-weight: 500;
}

.deadline-main span {
  margin-top: 5px;
  color: #91a19a;
  font-size: 12px;
}

.deadline-side {
  display: flex;
  flex: 0 0 auto;
  flex-direction: column;
  align-items: flex-end;
  gap: 6px;
}

.level-tag {
  padding: 3px 7px;
  border: 1px solid rgba(223, 195, 122, 0.24);
  border-radius: 4px;
  color: #dfc37a;
  font-size: 11px;
}

.deadline-side time {
  color: #d4ded9;
  font-size: 12px;
  white-space: nowrap;
}

.empty-state {
  display: grid;
  min-height: 160px;
  place-items: center;
  color: #91a19a;
  font-size: 14px;
}
</style>
