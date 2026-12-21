<script setup lang="ts">
/**
 * 用户角色构成环形图（ECharts 按需引入）。
 *
 * 数据装配规则：
 * - `data` 来自总览快照的 `user_roles`，按 `{ name: role_name, value: user_count }`
 *   映射为饼图数据，顺序与后端返回保持一致；
 * - 环形半径固定为 `['48%', '70%']`，中心略偏上为底部图例留出空间；
 * - 提示框中的百分比由 ECharts 根据各项数值自动计算；
 * - 以 `JSON.stringify(data)` 作为渲染 key，内容未变化时跳过 `setOption`；
 * - 通过 `ResizeObserver` + `requestAnimationFrame` 合并尺寸变化后的重绘；
 * - 空数组时仅叠加空态遮罩，不销毁图表实例；卸载时清理全部资源。
 */
// 引入 Vue 生命周期、响应式引用与数据侦听 API。
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
// ECharts 核心入口，后续按需注册所需图表与组件。
import * as echarts from 'echarts/core'
// 按需引入饼图。
import { PieChart } from 'echarts/charts'
// 按需引入图例与提示框组件。
import { LegendComponent, TooltipComponent } from 'echarts/components'
// 按需引入 Canvas 渲染器。
import { CanvasRenderer } from 'echarts/renderers'
// 仅引入 ECharts 类型，编译后会被擦除。
import type { ECharts, EChartsCoreOption } from 'echarts/core'
// 仅引入用户角色分布项类型，编译后会被擦除。
import type { DashboardUserRole } from '../../types/dashboard'

// 按需注册饼图、图例、提示框与 Canvas 渲染器，减小打包体积。
echarts.use([PieChart, LegendComponent, TooltipComponent, CanvasRenderer])

/** 用户角色分布数据，来自总览快照 `user_roles`。 */
const props = defineProps<{
  data: DashboardUserRole[]
}>()

/** 图表容器 DOM 引用。 */
const chartElement = ref<HTMLDivElement | null>(null)
/** ECharts 实例；卸载时销毁并置空。 */
let chart: ECharts | null = null
/** 监听容器尺寸变化的观察器，用于响应式重绘。 */
let resizeObserver: ResizeObserver | null = null
/** 待执行的 resize 动画帧句柄，用于合并同一帧内的多次尺寸变化。 */
let resizeFrame: number | null = null
/** 上次渲染时的数据序列化 key，内容一致时跳过重复 setOption。 */
let lastRenderedKey = ''

/**
 * 调度一次 resize：同一帧内多次触发只保留一个 RAF 回调，
 * 回调中重置句柄并调用 `chart.resize()`（实例可能已销毁，故使用可选链）。
 */
function scheduleResize() {
  // 已有待执行的 RAF 时直接返回，合并同一帧内的多次尺寸变化。
  if (resizeFrame !== null) {
    // 跳过本次调度，等待已安排的动画帧统一执行。
    return
  }
  // 安排到下一帧统一执行一次重绘。
  resizeFrame = requestAnimationFrame(() => {
    // 回调开始执行，先清空句柄，允许后续再次调度。
    resizeFrame = null
    // 调用 ECharts 实例重新计算尺寸；实例可能已销毁，故用可选链。
    chart?.resize()
  })
}

/**
 * 根据当前 `props.data` 重绘环形图。
 *
 * - 实例未初始化或数据 key 与上次一致时直接返回；
 * - 关闭动画、透明背景，使用 5 色循环调色板；
 * - 系列数据由 `role_name` 与 `user_count` 映射得到，tooltip 百分比由 ECharts 计算；
 * - `setOption(option, true)` 以全量替换方式更新配置，避免旧数据残留。
 */
function renderChart() {
  // 实例尚未初始化时无法渲染，直接返回。
  if (!chart) {
    // 没有 ECharts 实例，跳过本次渲染。
    return
  }

  // 把当前数据序列化为字符串作为渲染 key，用于判断数据是否真的变化。
  const dataKey = JSON.stringify(props.data)
  // 数据未变化时跳过 setOption，避免重复绘制。
  if (dataKey === lastRenderedKey) {
    // 数据未变化，无需重绘。
    return
  }
  // 记录本次渲染 key，供下次比较。
  lastRenderedKey = dataKey

  // 组装 ECharts 配置对象。
  const option: EChartsCoreOption = {
    // 关闭动画，实时刷新时避免环形图跳动。
    animation: false,
    // 透明背景，透出卡片深色背景。
    backgroundColor: 'transparent',
    // 角色数量超过颜色数时循环复用配色。
    color: ['#dfc37a', '#6d9f8a', '#8fb6c8', '#d68c76', '#a69acb'],
    // 提示框配置。
    tooltip: {
      // 按扇区项触发提示。
      trigger: 'item',
      // {b} 系列项名称（角色名）、{c} 数值（用户数）、{d} ECharts 计算的百分比。
      formatter: '{b}<br/>用户数：{c}（{d}%）',
    },
    // 底部图例配置。
    legend: {
      // 图例贴底显示。
      bottom: 0,
      // 图例水平居中。
      left: 'center',
      // 图例图标宽度 10 像素。
      itemWidth: 10,
      // 图例图标高度 10 像素。
      itemHeight: 10,
      // 图例文字颜色与字号。
      textStyle: { color: '#b8c4bf', fontSize: 12 },
    },
    // 系列配置：只有一个环形饼图系列。
    series: [
      {
        // 系列名称。
        name: '用户角色',
        // 饼图类型。
        type: 'pie',
        // 内外半径形成环形图，中心略偏上为底部图例留出空间。
        radius: ['48%', '70%'],
        // 圆心位置：水平居中、垂直略偏上。
        center: ['50%', '45%'],
        // 开启标签防重叠。
        avoidLabelOverlap: true,
        // 扇区样式：深色描边与圆角，区分相邻扇区。
        itemStyle: {
          // 描边颜色与背景色接近，形成扇区间隔。
          borderColor: '#102b26',
          // 描边宽度 3 像素。
          borderWidth: 3,
          // 扇区圆角 4 像素。
          borderRadius: 4,
        },
        // 扇区外部标签样式。
        label: {
          // 标签文字颜色。
          color: '#d8e2de',
          // 标签字号。
          fontSize: 12,
          // 标签分两行显示：角色名称与用户数量。
          formatter: '{b}\n{c}',
        },
        // 标签引导线样式。
        labelLine: {
          // 引导线使用半透明金色。
          lineStyle: { color: 'rgba(223, 195, 122, 0.5)' },
        },
        // 把后端角色数据映射为饼图需要的 name/value 结构。
        data: props.data.map((item) => ({
          // 扇区名称取角色中文名。
          name: item.role_name,
          // 扇区数值取该角色用户数。
          value: item.user_count,
        })),
      },
    ],
  }

  // 以 notMerge=true 全量替换配置，避免旧数据残留。
  chart.setOption(option, true)
}

// 挂载后初始化 ECharts 实例、完成首屏渲染，并开始监听容器尺寸变化。
onMounted(() => {
  // 容器 DOM 尚未挂载时无法初始化，直接返回。
  if (!chartElement.value) {
    // 没有可用容器，跳过图表初始化。
    return
  }

  // 用容器 DOM 初始化 ECharts 实例。
  chart = echarts.init(chartElement.value)
  // 立即按当前数据完成首屏渲染。
  renderChart()
  // 创建尺寸观察器，容器尺寸变化时触发重绘。
  resizeObserver = new ResizeObserver(scheduleResize)
  // 开始观察图表容器。
  resizeObserver.observe(chartElement.value)
})

// 深度监听数据变化，快照更新时重新装配图表数据。
watch(() => props.data, renderChart, { deep: true })

// 卸载时取消未执行的 RAF、断开尺寸观察器、销毁图表实例并重置渲染 key。
onBeforeUnmount(() => {
  // 有尚未执行的 resize 动画帧时取消它，避免卸载后仍操作已销毁实例。
  if (resizeFrame !== null) {
    cancelAnimationFrame(resizeFrame)
    resizeFrame = null
  }
  // 断开尺寸观察器，停止后续 resize 回调。
  resizeObserver?.disconnect()
  // 清空观察器引用。
  resizeObserver = null
  // 销毁 ECharts 实例，释放 Canvas 与事件资源。
  chart?.dispose()
  // 清空实例引用。
  chart = null
  // 重置渲染 key，确保组件重新挂载时会重新绘制。
  lastRenderedKey = ''
})
</script>

<template>
  <section class="chart-panel">
    <header class="panel-heading">
      <div>
        <span class="eyebrow">用户构成</span>
        <h2>用户角色构成</h2>
      </div>
      <span class="panel-meta">按角色统计</span>
    </header>
    <div class="chart-body">
      <!-- 图表画布容器：ref 绑定到 chartElement，供 ECharts 初始化 -->
      <div ref="chartElement" class="chart-canvas"></div>
      <!-- 空数据时在画布上方叠加空态提示，不销毁图表实例 -->
      <div v-if="data.length === 0" class="empty-state">暂无用户角色数据</div>
    </div>
  </section>
</template>

<style scoped>
.chart-panel {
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

.chart-body {
  position: relative;
  height: clamp(240px, 24vh, 360px);
  margin-top: 12px;
}

.chart-canvas {
  width: 100%;
  height: 100%;
}

.empty-state {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  color: #91a19a;
  font-size: 14px;
}
</style>
