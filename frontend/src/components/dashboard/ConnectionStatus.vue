<script setup lang="ts">
/**
 * 大屏连接状态徽标（纯展示组件）。
 *
 * 把 `DashboardConnectionState` 状态机值映射为中文状态文案，并通过根节点
 * `state-*` 类名切换圆点颜色与动画。本组件不发起任何请求、不持有连接逻辑，
 * 真实连接状态由父级通过 `state` 属性传入。
 */
// 引入 Vue 计算属性 API。
import { computed } from 'vue'
// 仅引入连接状态类型，编译后会被擦除。
import type { DashboardConnectionState } from '../../types/dashboard'

/** 当前连接状态，由父页面/头部组件透传。 */
const props = defineProps<{
  state: DashboardConnectionState
}>()

/** 状态到中文文案的完整映射；每种状态均有对应文案，避免界面出现空白。 */
const status = computed(() => {
  // 状态到中文文案的映射表，键必须覆盖 DashboardConnectionState 的全部取值。
  const labels: Record<DashboardConnectionState, string> = {
    // 尚未启动或已停止。
    idle: '准备更新数据',
    // 首次 HTTP 快照加载中。
    loading: '数据加载中',
    // 正在申请票据并建立 WebSocket。
    connecting: '数据正在更新',
    // 连接可用且已收到合法消息。
    connected: '数据已更新',
    // 断线后等待重连，页面保留旧快照。
    reconnecting: '正在重试更新',
    // 断开状态保留值。
    disconnected: '数据暂时无法更新',
    // 无访问权限终态。
    forbidden: '无访问权限',
    // 首次加载失败且无快照可展示。
    error: '数据加载失败',
  }

  // 根据父组件传入的当前状态取对应中文文案。
  return labels[props.state]
})
</script>

<template>
  <!-- 根节点附带 state-* 类名，由样式决定圆点颜色与脉冲动画 -->
  <div class="connection-status" :class="`state-${state}`">
    <!-- 状态圆点：颜色与动画由根节点的 state-* 类名控制 -->
    <span class="status-dot" aria-hidden="true"></span>
    <!-- 状态中文文案 -->
    <span>{{ status }}</span>
  </div>
</template>

<style scoped>
.connection-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  min-height: 30px;
  padding: 0 12px;
  border: 1px solid rgba(223, 195, 122, 0.3);
  border-radius: 999px;
  color: #d5ddda;
  font-size: 13px;
  white-space: nowrap;
}

.status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #899691;
}

.state-connected {
  color: #b7e3ca;
  border-color: rgba(101, 189, 139, 0.4);
}

.state-connected .status-dot {
  background: #65bd8b;
  box-shadow: 0 0 10px rgba(101, 189, 139, 0.8);
}

.state-connecting .status-dot,
.state-reconnecting .status-dot,
.state-loading .status-dot {
  background: #dfc37a;
  animation: pulse 1.2s ease-in-out infinite;
}

.state-error,
.state-forbidden {
  color: #f0b5a8;
  border-color: rgba(220, 116, 94, 0.45);
}

.state-error .status-dot,
.state-forbidden .status-dot {
  background: #dc745e;
}

@keyframes pulse {
  0%,
  100% {
    opacity: 0.45;
  }

  50% {
    opacity: 1;
  }
}
</style>
