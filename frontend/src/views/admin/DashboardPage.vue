<script setup lang="ts">
/**
 * 管理员「平台运行总览」大屏页面。
 *
 * 职责与边界：
 * - 数据订阅完全委托给 `useDashboardSocket`：挂载时调用 `start()`，由组合式函数
 *   负责 HTTP 快照、一次性票据、WebSocket 心跳与指数退避重连，并在卸载时自动清理；
 * - 页面只消费 `snapshot` 与 `connectionState`：无快照时展示首次加载/错误态，
 *   有快照但连接非 `connected` 时保留旧数据并展示降级提示（stale alert）；
 * - 所有后端时间通过 `formatShanghaiTime` 按 `Asia/Shanghai` 展示；
 * - 各区块（指标卡、省份学校图、用户角色图、赛事运行面板、近期截止列表）
 *   均为纯展示组件，数据来自同一份快照，缺失字段在计算属性中给出空结构兜底。
 */
// 引入 Vue 计算属性与挂载生命周期钩子。
import { computed, onMounted } from 'vue'
// 赛事运行摘要面板组件。
import ContestOperationsPanel from '../../components/dashboard/ContestOperationsPanel.vue'
// 连接状态徽标组件。
import ConnectionStatus from '../../components/dashboard/ConnectionStatus.vue'
// 顶部标题与操作区组件。
import DashboardHeader from '../../components/dashboard/DashboardHeader.vue'
// 核心指标卡片组件。
import MetricCard from '../../components/dashboard/MetricCard.vue'
// 省份学校分布横向条形图组件。
import ProvinceSchoolChart from '../../components/dashboard/ProvinceSchoolChart.vue'
// 近期报名截止届次列表组件。
import UpcomingDeadlineList from '../../components/dashboard/UpcomingDeadlineList.vue'
// 用户角色构成环形图组件。
import UserRoleChart from '../../components/dashboard/UserRoleChart.vue'
// 仅引入赛事运行摘要类型，编译后会被擦除。
import type { DashboardContestOperations } from '../../types/dashboard'
// 引入上海时区时间格式化函数。
import { formatShanghaiTime } from './dashboard/formatShanghaiTime'
// 引入大屏实时数据订阅组合式函数。
import { useDashboardSocket } from './dashboard/useDashboardSocket'
// 引入上下文返回组合式函数，统一决定返回按钮文案与回退目标。
import { useContextualReturn } from '../../composables/useContextualReturn'

// 实时数据订阅：组合式函数内部先拉 HTTP 快照再建 WebSocket，并负责心跳、重连与卸载清理。
const { snapshot, connectionState, start, retry } = useDashboardSocket()
// 返回按钮的文案与回退目标由上下文返回组合式函数统一决定，默认回首页。
const { returnLabel, handleReturn } = useContextualReturn({
  // 返回按钮默认文案。
  defaultLabel: '返回首页',
  // 没有可回退历史时默认跳回首页路径。
  defaultFallback: '/',
  // 上一页路径为首页时也视为可回退到首页。
  matchesPrevious: (path) => path === '/',
})

// 以下计算属性均从同一份快照派生；未拿到快照时给出空值/空结构兜底，避免子组件空引用。
// 核心指标：快照未就绪时为 undefined，模板中用可选链并回退到 `—`。
const summary = computed(() => snapshot.value?.summary)
/** 赛事运行摘要：快照缺失时返回零值结构，保证面板仍可正常渲染。 */
const contestOperations = computed<DashboardContestOperations>(
  () =>
    // 优先取快照里的赛事运行摘要；快照未就绪时回退到零值结构。
    snapshot.value?.contest_operations ?? {
      // 竞赛系列总数默认 0。
      contest_series_count: 0,
      // 已发布届次总数默认 0。
      published_edition_count: 0,
      // 级别分布默认空数组。
      level_distribution: [],
    },
)
// 快照生成时间；空字符串会被 formatShanghaiTime 降级为占位符 `—`。
const generatedAt = computed(() => snapshot.value?.generated_at ?? '')
// 图表与列表数据源：缺失时返回空数组，由子组件展示各自的空态。
// 省份学校分布；缺失时返回空数组，图表展示空态。
const provinceSchools = computed(() => snapshot.value?.province_schools ?? [])
// 用户角色分布；缺失时返回空数组，环形图展示空态。
const userRoles = computed(() => snapshot.value?.user_roles ?? [])
// 近期报名截止届次；缺失时返回空数组，列表展示空态。
const upcomingDeadlines = computed(() => snapshot.value?.upcoming_deadlines ?? [])
/** 首次加载态：尚无任何快照且处于未启动或加载中。 */
const initialLoading = computed(
  // 尚无快照，且连接状态为 idle（尚未启动）或 loading（首次请求中）。
  () => !snapshot.value && (connectionState.value === 'idle' || connectionState.value === 'loading'),
)
/** 首次错误态：尚无快照且已不在加载中（如 error/forbidden），页面显示整屏错误提示。 */
const showInitialError = computed(() => !snapshot.value && connectionState.value !== 'loading')
/** 是否为无权限终态（HTTP 403 或 WebSocket 4403）；无权限时不展示重试按钮。 */
const isForbidden = computed(() => connectionState.value === 'forbidden')

/**
 * 是否展示降级提示条：已有可展示快照但实时连接不在 `connected` 状态，
 * 此时页面继续展示最近一次统计结果，并提示数据可能不是最新。
 */
const showStaleAlert = computed(
  // 已有快照且连接状态不是 connected 时才需要展示降级提示。
  () => snapshot.value !== null && connectionState.value !== 'connected',
)
/** 降级提示文案：按无权限、正在更新、其他重连中三种情况区分。 */
const staleAlertText = computed(() => {
  // 无权限终态：明确告知没有访问权限。
  if (connectionState.value === 'forbidden') {
    return '当前账号没有平台运行总览访问权限'
  }
  // 正在建立或更新连接：仅说明当前展示的是最近一次统计结果。
  if (connectionState.value === 'connecting') {
    return '当前展示最近一次统计结果'
  }
  // 其他非 connected 状态（重连中、错误等）：提示正在尝试重新获取。
  return '当前展示最近一次统计结果，正在尝试重新获取…'
})
/** 页脚更新时间文本：降级且非连接中/无权限时追加“数据暂时无法自动更新”。 */
const footerUpdateText = computed(() => {
  // 基础文案：把快照生成时间按上海时区格式化后拼到前缀后面。
  const base = `数据更新时间：${formatShanghaiTime(generatedAt.value)}`
  if (
    // 当前处于降级提示状态。
    showStaleAlert.value &&
    // 且不是连接中（连接中已有单独的更新提示）。
    connectionState.value !== 'connecting' &&
    // 也不是无权限终态（无权限不提示自动更新）。
    connectionState.value !== 'forbidden'
  ) {
    // 追加“数据暂时无法自动更新”的提示。
    return `${base} · 数据暂时无法自动更新`
  }
  // 正常或连接中/无权限时只展示基础更新时间。
  return base
})

/** 手动重试入口：忽略 `retry()` 返回的 Promise，由组合式函数内部更新状态。 */
function handleRetry() {
  // 触发组合式函数的手动重试；返回的 Promise 用 void 忽略，状态由其内部更新。
  void retry()
}

// 挂载后启动首次加载与 WebSocket 订阅；停止与资源清理由 useDashboardSocket 的卸载钩子负责。
onMounted(() => {
  // 页面挂载后启动首次 HTTP 加载与 WebSocket 订阅。
  void start()
})
</script>

<template>
  <div class="dashboard-shell">
    <div class="ambient ambient-one"></div>
    <div class="ambient ambient-two"></div>

    <main class="dashboard-frame">
      <!-- 顶部标题栏：连接状态徽标、返回按钮文案与点击事件都来自页面脚本 -->
      <DashboardHeader
        :connection-state="connectionState"
        :return-label="returnLabel"
        @return="handleReturn"
      />

      <!-- 已有快照但实时连接异常时的降级提示；无权限终态不提供重试按钮 -->
      <div
        v-if="showStaleAlert"
        class="stale-alert"
        :class="{ 'is-forbidden': isForbidden }"
        role="alert"
      >
        <!-- 当前连接状态徽标 -->
        <ConnectionStatus :state="connectionState" />
        <!-- 按连接状态给出的降级说明文案 -->
        <span class="stale-message">{{ staleAlertText }}</span>
        <!-- 非无权限终态时提供手动重试入口 -->
        <el-button v-if="!isForbidden" link type="warning" @click="handleRetry">重试</el-button>
      </div>

      <!-- 首次加载：尚无快照且处于 idle/loading -->
      <section v-if="initialLoading" class="initial-state" aria-live="polite">
        <!-- 三点循环加载动画 -->
        <div class="loading-orbit"><span></span><span></span><span></span></div>
        <!-- 加载主提示 -->
        <p>正在加载平台运行数据</p>
        <!-- 加载补充说明 -->
        <small>加载完成后会显示最新统计结果</small>
      </section>

      <!-- 首次加载失败或无权限：整屏错误态，无权限时不展示重试入口 -->
      <section v-else-if="showInitialError" class="initial-state error-state" aria-live="polite">
        <!-- 错误状态标记 -->
        <div class="state-mark">!</div>
        <!-- 按是否无权限区分错误文案 -->
        <p>{{ isForbidden ? '当前账号无权查看平台运行总览' : '平台运行数据暂时无法加载' }}</p>
        <!-- 非无权限时提示可以重试 -->
        <small v-if="!isForbidden">请稍后重试。</small>
        <!-- 非无权限时提供重新加载按钮 -->
        <el-button v-if="!isForbidden" class="retry-button" plain @click="handleRetry">
          重新加载
        </el-button>
      </section>

      <!-- 正常内容区：所有区块共享同一份快照，缺失指标以 `—` 占位 -->
      <template v-else>
        <!-- 四张核心指标卡：值来自 summary，无快照字段时回退为 `—` -->
        <section class="metrics-grid" aria-label="核心指标">
          <!-- 有效学校数：已启用且学校信息完整 -->
          <MetricCard
            label="有效学校数"
            :value="summary?.effective_school_count ?? '—'"
            hint="已启用且学校信息完整"
            tone="gold"
          />
          <!-- 有效用户数：已启用的有效账号 -->
          <MetricCard
            label="有效用户数"
            :value="summary?.active_user_count ?? '—'"
            hint="已启用的有效账号"
            tone="green"
          />
          <!-- 当前开放报名届次：正在报名且尚未截止 -->
          <MetricCard
            label="当前开放报名届次"
            :value="summary?.registering_edition_count ?? '—'"
            hint="正在报名且尚未截止"
            tone="blue"
          />
          <!-- 待审核学校归属：等待管理员审核 -->
          <MetricCard
            label="待审核学校归属"
            :value="summary?.pending_affiliation_count ?? '—'"
            hint="等待管理员审核"
            tone="red"
          />
        </section>

        <!-- 两张分布图：省份学校横向条形图 + 用户角色环形图 -->
        <section class="charts-grid" aria-label="分布图表">
          <!-- 省份学校分布，数据来自 provinceSchools -->
          <ProvinceSchoolChart :data="provinceSchools" />
          <!-- 用户角色分布，数据来自 userRoles -->
          <UserRoleChart :data="userRoles" />
        </section>

        <!-- 赛事运行区：赛事运行摘要 + 近期报名截止列表 -->
        <section class="operations-grid" aria-label="赛事运行">
          <!-- 赛事运行摘要，数据来自 contestOperations -->
          <ContestOperationsPanel :data="contestOperations" />
          <!-- 近期报名截止列表，数据来自 upcomingDeadlines -->
          <UpcomingDeadlineList :data="upcomingDeadlines" />
        </section>

        <!-- 页脚展示上海时区下的数据生成时间，降级时高亮提示 -->
        <footer class="dashboard-footer" :class="{ 'is-stale': showStaleAlert }">
          <span>{{ footerUpdateText }}</span>
        </footer>
      </template>
    </main>
  </div>
</template>

<style scoped>
.dashboard-shell {
  position: relative;
  min-height: 100dvh;
  overflow: hidden;
  color: #e7efeb;
  background:
    radial-gradient(circle at 8% 0%, rgba(68, 127, 105, 0.2), transparent 32rem),
    radial-gradient(circle at 92% 100%, rgba(189, 145, 62, 0.14), transparent 30rem),
    #081c19;
}

.ambient {
  position: absolute;
  pointer-events: none;
  border: 1px solid rgba(223, 195, 122, 0.1);
  border-radius: 50%;
}

.ambient-one {
  top: -22rem;
  right: 8%;
  width: 42rem;
  height: 42rem;
}

.ambient-two {
  bottom: -27rem;
  left: 20%;
  width: 50rem;
  height: 50rem;
}

.dashboard-frame {
  position: relative;
  width: min(100%, 2400px);
  min-height: 100dvh;
  margin: 0 auto;
  padding: clamp(24px, 2vw, 44px) clamp(20px, 2.2vw, 48px) 20px;
}

.metrics-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: clamp(12px, 1vw, 18px);
  margin-top: 20px;
}

.charts-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.45fr) minmax(320px, 0.85fr);
  gap: clamp(12px, 1vw, 18px);
  margin-top: 16px;
}

.operations-grid {
  display: grid;
  grid-template-columns: minmax(300px, 0.75fr) minmax(0, 1.25fr);
  gap: clamp(12px, 1vw, 18px);
  margin-top: 16px;
}

.initial-state {
  display: grid;
  min-height: calc(100vh - 190px);
  place-content: center;
  justify-items: center;
  gap: 12px;
  color: #b5c6be;
  text-align: center;
}

.initial-state p {
  margin: 0;
  color: #e8efe9;
  font-size: 17px;
}

.initial-state small {
  color: #7f958b;
  font-size: 12px;
}

.loading-orbit {
  display: flex;
  gap: 8px;
  align-items: center;
  height: 24px;
}

.loading-orbit span {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: #dfc37a;
  animation: orbit 1.1s ease-in-out infinite;
}

.loading-orbit span:nth-child(2) {
  animation-delay: 0.12s;
}

.loading-orbit span:nth-child(3) {
  animation-delay: 0.24s;
}

.state-mark {
  display: grid;
  width: 42px;
  height: 42px;
  place-items: center;
  border: 1px solid rgba(220, 116, 94, 0.6);
  border-radius: 50%;
  color: #edb4a6;
  font-family: Georgia, 'Times New Roman', serif;
  font-size: 24px;
}

.retry-button {
  margin-top: 8px;
  color: #dfc37a;
  border-color: rgba(223, 195, 122, 0.5);
  background: transparent;
}

.stale-alert {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
  padding: 10px 14px;
  border: 1px solid rgba(220, 116, 94, 0.45);
  border-radius: 10px;
  color: #f0c3b8;
  background: rgba(95, 38, 31, 0.72);
  font-size: 13px;
  box-shadow: 0 10px 28px rgba(0, 0, 0, 0.24);
}

.stale-alert :deep(.connection-status) {
  flex: 0 0 auto;
}

.stale-alert.is-forbidden {
  border-color: rgba(220, 116, 94, 0.6);
  background: rgba(75, 26, 22, 0.86);
}

.stale-message {
  font-weight: 600;
}

.dashboard-footer {
  display: flex;
  justify-content: space-between;
  gap: 16px;
  margin-top: 20px;
  padding-top: 14px;
  border-top: 1px solid rgba(223, 195, 122, 0.14);
  color: #788e85;
  font-size: 12px;
}

.dashboard-footer.is-stale {
  color: #e3a99b;
  border-top-color: rgba(220, 116, 94, 0.4);
}

@keyframes orbit {
  0%,
  100% {
    opacity: 0.35;
    transform: translateY(0);
  }

  50% {
    opacity: 1;
    transform: translateY(-5px);
  }
}

@media (max-width: 1300px) {
  .metrics-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .charts-grid,
  .operations-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}

@media (max-height: 1120px) {
  .dashboard-frame {
    padding-top: 24px;
    padding-bottom: 14px;
  }

  .metrics-grid {
    margin-top: 14px;
  }

  .charts-grid,
  .operations-grid {
    margin-top: 12px;
  }

  .dashboard-footer {
    margin-top: 12px;
    padding-top: 10px;
  }
}

@media (max-height: 820px) {
  .dashboard-frame {
    padding-top: 16px;
    padding-bottom: 14px;
  }

  .metrics-grid,
  .charts-grid,
  .operations-grid {
    margin-top: 12px;
  }

  .dashboard-footer {
    margin-top: 12px;
    padding-top: 10px;
  }

  .stale-alert {
    margin-top: 10px;
    padding: 8px 12px;
  }
}

@media (max-height: 720px) {
  .dashboard-frame {
    padding-top: 10px;
    padding-bottom: 10px;
  }

  .metrics-grid,
  .charts-grid,
  .operations-grid {
    gap: 10px;
    margin-top: 10px;
  }

  .dashboard-footer {
    margin-top: 10px;
    padding-top: 8px;
  }
}

@media (max-width: 720px) {
  .dashboard-frame {
    padding: 18px 14px;
  }

  .metrics-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .dashboard-footer {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
