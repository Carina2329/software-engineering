<script setup lang="ts">
/**
 * 大屏顶部标题与操作区（纯展示组件）。
 *
 * 左侧展示平台标识与页面标题；右侧展示返回按钮、统计范围说明与连接状态徽标。
 * 返回按钮文案 `returnLabel` 与跳转行为由父页面通过 `useContextualReturn`
 * 决定，本组件只在点击时向上抛出 `return` 事件，不直接操作路由。
 */
// 引入连接状态徽标组件。
import ConnectionStatus from './ConnectionStatus.vue'
// 仅引入连接状态类型，编译后会被擦除。
import type { DashboardConnectionState } from '../../types/dashboard'

/** 连接状态用于驱动内部 ConnectionStatus 徽标；返回文案用于按钮展示。 */
defineProps<{
  connectionState: DashboardConnectionState
  returnLabel: string
}>()

/** 点击返回按钮时向父组件发出的事件，由父组件执行实际回退逻辑。 */
defineEmits<{
  return: []
}>()
</script>

<template>
  <header class="dashboard-header">
    <!-- 左侧：平台品牌标识与页面标题 -->
    <div class="title-block">
      <div class="brand-line">
        <span class="brand-mark">竞</span>
        <span>学科竞赛平台</span>
      </div>
      <h1>平台运行总览</h1>
    </div>
    <!-- 右侧操作区：返回按钮、统计范围说明与连接状态徽标 -->
    <div class="header-side page-actions">
      <!-- 返回按钮仅透传事件，实际回退目标由父页面控制 -->
      <el-button class="return-button page-nav-button" plain @click="$emit('return')">
        {{ returnLabel }}
      </el-button>
      <!-- 统计范围固定为全平台 -->
      <span class="scope-label">统计范围：全平台</span>
      <!-- 连接状态徽标：透传父页面传入的连接状态 -->
      <ConnectionStatus :state="connectionState" />
    </div>
  </header>
</template>

<style scoped>
.dashboard-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 24px;
  padding-bottom: clamp(18px, 1.4vw, 28px);
  border-bottom: 1px solid rgba(223, 195, 122, 0.2);
}

.brand-line {
  display: flex;
  align-items: center;
  gap: 9px;
  color: #93a79f;
  font-size: 11px;
  letter-spacing: 0.16em;
  text-transform: uppercase;
}

.brand-mark {
  display: inline-grid;
  width: 24px;
  height: 24px;
  place-items: center;
  border: 1px solid rgba(223, 195, 122, 0.55);
  border-radius: 6px;
  color: #dfc37a;
  font-family: Georgia, 'Times New Roman', serif;
  font-size: 11px;
  letter-spacing: 0;
}

h1 {
  margin: 12px 0 0;
  color: #f8f2e5;
  font-family: Georgia, 'Times New Roman', 'Songti SC', serif;
  font-size: clamp(24px, 2.3vw, 42px);
  font-weight: 500;
  letter-spacing: 0.02em;
}

.header-side {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: 16px;
}

.return-button {
  color: #e7eee9;
  border-color: rgba(231, 238, 233, 0.3);
  background: rgba(255, 255, 255, 0.05);
}

.scope-label {
  color: #9aacA4;
  font-size: 13px;
  white-space: nowrap;
}

@media (max-height: 1120px) {
  .dashboard-header {
    padding-bottom: 18px;
  }
}

@media (max-height: 820px) {
  .dashboard-header {
    padding-bottom: 14px;
  }

  h1 {
    margin-top: 6px;
    font-size: clamp(22px, 1.9vw, 32px);
  }
}

@media (max-height: 720px) {
  .dashboard-header {
    padding-bottom: 10px;
  }

  h1 {
    margin-top: 4px;
    font-size: clamp(20px, 1.7vw, 28px);
  }
}

@media (max-width: 900px) {
  .dashboard-header,
  .header-side {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
