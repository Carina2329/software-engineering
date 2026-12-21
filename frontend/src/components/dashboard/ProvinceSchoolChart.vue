<script setup lang="ts">
/**
 * 省份学校分布横向条形图（ECharts 按需引入）。
 *
 * 数据装配规则：
 * - `data` 直接来自总览快照的 `province_schools`，后端已按学校数量排序；
 * - ECharts 类目轴自下而上绘制，因此渲染前对数组做 `reverse()`，让数量最多的
 *   省份显示在最上方；
 * - 以 `JSON.stringify(data)` 作为渲染 key，内容未变化时跳过 `setOption`；
 * - 通过 `ResizeObserver` + `requestAnimationFrame` 合并容器尺寸变化后的重绘；
 * - 空数组时仅叠加空态遮罩，不销毁图表实例；卸载时清理 RAF、观察器与实例。
 */
// 引入 Vue 生命周期、响应式引用与数据侦听 API。
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
// ECharts 核心入口，后续按需注册所需图表与组件。
import * as echarts from 'echarts/core'
// 按需引入柱状图。
import { BarChart } from 'echarts/charts'
// 按需引入直角坐标系网格与提示框组件。
import { GridComponent, TooltipComponent } from 'echarts/components'
// 按需引入 Canvas 渲染器。
import { CanvasRenderer } from 'echarts/renderers'
// 仅引入 ECharts 类型，编译后会被擦除。
import type { ECharts, EChartsCoreOption } from 'echarts/core'
// 仅引入省份学校分布项类型，编译后会被擦除。
import type { DashboardProvinceSchool } from '../../types/dashboard'

// 按需注册柱状图、坐标系网格、提示框与 Canvas 渲染器，减小打包体积。
echarts.use([BarChart, GridComponent, TooltipComponent, CanvasRenderer])

/** 省份学校分布数据，来自总览快照 `province_schools`。 */
const props = defineProps<{
  data: DashboardProvinceSchool[]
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
 * 根据当前 `props.data` 重绘图表。
 *
 * - 实例未初始化或数据 key 与上次一致时直接返回；
 * - 复制数据并反转顺序，使数量最多的省份位于类目轴顶部；
 * - 关闭动画、透明背景，使用横向柱状图展示各省学校数量；
 * - `setOption(option, true)` 以全量替换方式更新配置，避免旧系列残留。
 */
function renderChart() {
  // 实例尚未初始化时无法渲染，直接返回。
  if (!chart) {
    // 没有 ECharts 实例，跳过本次渲染。
    return
  }

  // 把当前数据序列化为字符串作为渲染 key，用于判断数据是否真的变化。
  const dataKey = JSON.stringify(props.data)
  // 与上次渲染 key 相同说明数据未变，跳过 setOption 避免重复绘制。
  if (dataKey === lastRenderedKey) {
    // 数据未变化，无需重绘。
    return
  }
  // 记录本次渲染 key，供下次比较。
  lastRenderedKey = dataKey

  // 反转副本：后端按数量排序后，类目轴自下而上渲染，反转后最大项在顶部。
  const rows = [...props.data].reverse()
  // 组装 ECharts 配置对象。
  const option: EChartsCoreOption = {
    // 关闭动画，实时大屏刷新时避免柱条跳动。
    animation: false,
    // 透明背景，透出卡片自身的深色背景。
    backgroundColor: 'transparent',
    // 绘图区边距：给左侧省份名称与底部坐标轴留出空间。
    grid: { top: 16, right: 22, bottom: 24, left: 74 },
    // 提示框配置。
    tooltip: {
      // 按坐标轴触发提示，悬浮柱条时显示该省份数据。
      trigger: 'axis',
      // 使用阴影指示器高亮当前类目。
      axisPointer: { type: 'shadow' },
    },
    // X 轴为数值轴，表示学校数量。
    xAxis: {
      // 数值轴类型。
      type: 'value',
      // 学校数量为整数，最小刻度间隔设为 1，避免出现小数刻度。
      minInterval: 1,
      // 隐藏 X 轴轴线。
      axisLine: { show: false },
      // 隐藏 X 轴刻度线。
      axisTick: { show: false },
      // X 轴刻度文字颜色与字号。
      axisLabel: { color: '#95a69f', fontSize: 12 },
      // X 轴网格分隔线使用低透明度金色。
      splitLine: { lineStyle: { color: 'rgba(223, 195, 122, 0.1)' } },
    },
    // Y 轴为类目轴，展示省份名称。
    yAxis: {
      // 类目轴类型。
      type: 'category',
      // 类目数据：按 rows 顺序取省份名称。
      data: rows.map((item) => item.province_name),
      // 隐藏 Y 轴轴线。
      axisLine: { show: false },
      // 隐藏 Y 轴刻度线。
      axisTick: { show: false },
      // Y 轴省份名称文字颜色与字号。
      axisLabel: { color: '#d7dfdc', fontSize: 13 },
    },
    // 系列配置：只有一个横向柱状图系列。
    series: [
      {
        // 系列名称，出现在提示框标题中。
        name: '学校数量',
        // 柱状图类型。
        type: 'bar',
        // 每个省份对应的学校数量。
        data: rows.map((item) => item.school_count),
        // 柱条宽度 14 像素。
        barWidth: 14,
        // 柱条样式。
        itemStyle: {
          // 右侧两个圆角，左侧贴合 Y 轴保持直角。
          borderRadius: [0, 8, 8, 0],
          // 横向线性渐变填充。
          color: {
            // 线性渐变类型。
            type: 'linear',
            // 渐变起点坐标（柱条左端）。
            x: 0,
            y: 0,
            // 渐变终点坐标（柱条右端）。
            x2: 1,
            y2: 0,
            // 渐变色标：从左到右由青绿过渡到金色。
            colorStops: [
              // 起点颜色。
              { offset: 0, color: '#6d9f8a' },
              // 终点颜色。
              { offset: 1, color: '#dfc37a' },
            ],
          },
        },
      },
    ],
  }

  // 以 notMerge=true 全量替换配置，避免旧系列或旧类目残留。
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
        <span class="eyebrow">地区分布</span>
        <h2>省份学校分布</h2>
      </div>
      <span class="panel-meta">按学校数量排序</span>
    </header>
    <div class="chart-body">
      <!-- 图表画布容器：ref 绑定到 chartElement，供 ECharts 初始化 -->
      <div ref="chartElement" class="chart-canvas"></div>
      <!-- 空数据时在画布上方叠加空态提示，不销毁图表实例 -->
      <div v-if="data.length === 0" class="empty-state">暂无学校分布数据</div>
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
