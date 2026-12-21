<script setup lang="ts">
/**
 * 评审成绩排名与 Excel 导出面板（作品评审 → 管理端“成绩排名”页签）。
 *
 * <p><b>【结构注释】</b></p>
 * <ul>
 *   <li>所属位置：frontend/src/views/admin/review/ReviewRankingPanel.vue，由管理员评审工作区的页签容器挂载，
 *       父组件传入 editionId（届次 ID）与 publishStart（该届次的排名开放时间，null 表示未设置）。</li>
 *   <li>调用的后端接口（均在 api/review.ts 中封装）：
 *       <ul>
 *         <li>`link` → EP-120 GET /api/v1/editions/{edition_id}/review-ranking，权限 review:result:view；</li>
 *         <li>`link` → EP-121 GET /api/v1/editions/{edition_id}/review-ranking/export，权限 review:result:view。</li>
 *       </ul>
 *   </li>
 *   <li>响应式状态：selectionMode（全部/前 N）、topNInput（前 N 的文本输入）、data（EP-120 返回的排名数据）、
 *       viewState（界面状态机）、loadingError/exportError（错误文案）、previewLoading/exporting（加载/导出中）、
 *       loadedScopeKey（已完成预览对应的范围键）。</li>
 *   <li>函数分组：范围校验（topNValidation / requestedTopN / requestedScopeKey）→ 同步与可导出判定
 *       （previewSynced / canExport / overLimitMessage）→ 加载调度（requestRanking / loadRanking / applyLoadError /
 *       retryLoad / cancelScheduledLoad / invalidatePendingLoad）→ 导出（exportRanking）。</li>
 * </ul>
 *
 * <p><b>【功能实现说明】</b></p>
 * <ol>
 *   <li><b>预览与导出一致</b>：页面只维护“范围键” scopeKey（'all' 或 'top:N'）；watch(scopeKey) 立即加载预览
 *       EP-120，用户点“导出 Excel”时用同一 topN 调 EP-121，因此预览表格与下载的 xlsx 是同一份结果集、排序与范围。</li>
 *   <li><b>输入校验</b>：前 N 必须是十进制正整数（/^[1-9]\d*$/），且不超过 Java int 上限 2147483647；
 *       不合法时 scopeKey='invalid'，不发请求并显示“请输入正整数。”。后端同样限制 top_n ≤ 10000。</li>
 *   <li><b>防抖与防竞态</b>：范围变化时延迟 250ms 再请求（即时模式只用于首次 watch）；每次请求递增 requestSequence
 *       作为令牌，响应回来若 token 已过期则丢弃，避免慢请求覆盖新范围的结果；组件卸载时递增令牌并清定时器。</li>
 *   <li><b>状态机</b>：missing-time（父组件未提供 publishStart，不发请求）→ loading → ready；
 *       或按错误类型进入 forbidden(403) / unopened(409 且 message 含“评审成绩排名尚未开放”) / error（其他）并展示 PageState。</li>
 *   <li><b>导出按钮可用条件 canExport</b>：预览已与当前范围同步（previewSynced，避免旧范围数据被导出）、
 *       不在导出中、且 items 非空。导出失败只在本地面板显示“导出失败，请重试”。</li>
 *   <li><b>超限提示</b>：选择“仅前 N”且 N 大于已完成评审队伍数时，提示后端会实际导出全部 completed_count 队。</li>
 * </ol>
 */
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '../../../api/request'
import {
  downloadReviewRanking,
  getReviewConfigErrorMessage,
  getReviewRanking,
} from '../../../api/review'
import PageState from '../../../components/common/PageState.vue'
import type { ReviewRankingData } from '../../../types/review'
import { isReviewRankingOpen } from './reviewHelpers'

/** 导出范围：all=全部队伍；top=仅前 N 队（对应后端 top_n 参数）。 */
type ExportScope = 'all' | 'top'
/** 界面状态机：loading 加载中 / ready 就绪 / missing-time 未设置排名开放时间 / unopened 评审未截止 / forbidden 无权限 / error 其他错误。 */
type RankingViewState =
  | 'loading'
  | 'ready'
  | 'missing-time'
  | 'unopened'
  | 'forbidden'
  | 'error'

/** 父组件入参：editionId 届次 ID（拼进 EP-120/EP-121 的路径参数）；publishStart 排名开放时间（null 表示未设置）。 */
const props = defineProps<{
  editionId: string
  publishStart: string | null
}>()

/** 当前选择的范围：默认全部队伍。 */
const selectionMode = ref<ExportScope>('all')
/** “仅前 N 队”的原始文本输入（用文本保存，便于做严格正整数校验）。 */
const topNInput = ref('')
/** EP-120 返回的排名数据（ReviewRankingData），null 表示尚未成功加载。 */
const data = ref<ReviewRankingData | null>(null)
/** 当前界面状态（驱动模板中的 PageState 分支）。 */
const viewState = ref<RankingViewState>('loading')
/** 加载失败的展示文案（error 状态使用）。 */
const loadingError = ref('')
/** 是否正在加载 EP-120 预览（用于内容区 v-loading）。 */
const previewLoading = ref(false)
/** 是否正在导出 EP-121（用于按钮加载态并禁用范围切换）。 */
const exporting = ref(false)
/** 导出失败文案（显示在导出按钮下方）。 */
const exportError = ref('')
/** 当前 data 对应的范围键（'all' / 'top:N'），用于判断预览是否与当前选择同步。 */
const loadedScopeKey = ref('')

/** 请求序号令牌：每次发起或作废请求都会递增，响应回来时 token 不等则丢弃（防竞态）。 */
let requestSequence = 0
/** 范围切换的防抖定时器句柄（250ms 延迟加载），null 表示没有待执行的加载。 */
let reloadTimer: ReturnType<typeof setTimeout> | null = null

/**
 * “仅前 N 队”的输入校验计算属性。
 * 规则：全部范围恒有效（value=null）；前 N 范围要求 /^[1-9]\d*$/（正整数、不含前导 0），
 *      且为安全整数并 ≤ 2147483647（Java int 上限）。返回 {valid, value, message}。
 */
const topNValidation = computed<{
  valid: boolean
  value: number | null
  message: string
}>(() => {
  if (selectionMode.value === 'all') {
    return { valid: true, value: null, message: '' }
  }
  const raw = topNInput.value.trim()
  if (!/^[1-9]\d*$/.test(raw)) {
    return { valid: false, value: null, message: '请输入正整数。' }
  }
  const parsed = Number(raw)
  if (!Number.isSafeInteger(parsed) || parsed > 2_147_483_647) {
    return { valid: false, value: null, message: '请输入正整数。' }
  }
  return { valid: true, value: parsed, message: '' }
})

/**
 * 实际传给 EP-120 / EP-121 的 top_n 值。
 * 全部范围或输入非法时为 undefined（请求不带 top_n，等价于全部/不触发请求）；仅前 N 且校验通过时为该正整数。
 */
const requestedTopN = computed<number | undefined>(() => (
  selectionMode.value === 'top' && topNValidation.value.valid
    ? topNValidation.value.value ?? undefined
    : undefined
))

/** 当前范围键：'all' / 'top:<N>' / 'invalid'；它变化时 watch 会重新加载预览。 */
const requestedScopeKey = computed(() => {
  if (selectionMode.value === 'all') return 'all'
  return topNValidation.value.valid
    ? `top:${topNValidation.value.value}`
    : 'invalid'
})

/** 预览是否已与当前范围同步：就绪、有数据、不在加载中、且已加载数据的范围键等于当前请求的范围键。 */
const previewSynced = computed(() => (
  viewState.value === 'ready'
  && data.value !== null
  && !previewLoading.value
  && loadedScopeKey.value === requestedScopeKey.value
))

/** 导出按钮是否可用：预览同步完成 + 不在导出中 + 至少有一条排名数据（预览与导出共用同一范围参数）。 */
const canExport = computed(() => (
  previewSynced.value
  && !exporting.value
  && Boolean(data.value?.items.length)
))

/** “仅前 N”范围的校验错误文案（全部范围恒为空串）。 */
const topNError = computed(() => (
  selectionMode.value === 'top' ? topNValidation.value.message : ''
))

/** 前 N 大于实际已完成评审队伍数时的提示（后端会将 top_n 截断为实际队数，导出全部）。 */
const overLimitMessage = computed(() => {
  if (!previewSynced.value || selectionMode.value !== 'top' || !data.value) {
    return ''
  }
  const requested = topNValidation.value.value
  const completed = data.value.completed_count
  if (requested !== null && completed > 0 && requested > completed) {
    return `当前只有 ${completed} 队，将导出全部 ${completed} 队。`
  }
  return ''
})

/** 监听范围键变化：首次立即加载（immediate: true），之后 250ms 防抖加载 EP-120 预览。 */
watch(
  requestedScopeKey,
  (scopeKey) => {
    requestRanking(scopeKey, selectionMode.value === 'all')
  },
  { immediate: true },
)

/** 组件卸载时作废在途请求（递增令牌）并取消尚未触发的防抖定时器，避免卸载后写状态。 */
onBeforeUnmount(() => {
  requestSequence += 1
  cancelScheduledLoad()
})

/** 取消尚未触发的防抖加载定时器。 */
function cancelScheduledLoad(): void {
  if (reloadTimer !== null) {
    clearTimeout(reloadTimer)
    reloadTimer = null
  }
}

/** 作废在途请求并取消定时器，同时结束预览加载态（用于范围非法或缺少开放时间时立即收尾）。 */
function invalidatePendingLoad(): void {
  requestSequence += 1
  cancelScheduledLoad()
  previewLoading.value = false
}

/**
 * 按范围键安排一次 EP-120 预览加载。
 * 实现：① 清空待执行定时器和上次导出错误；② publishStart 为空 → 直接进入 missing-time，不发请求；
 * ③ scopeKey 为 'invalid'（前 N 输入非法）→ 只作废在途请求不加载；
 * ④ 递增令牌标记本次请求；已有数据时保留旧数据并只显示内容区 loading（避免闪烁），无数据时进入 loading；
 * ⑤ immediate=true 立即调用 loadRanking，否则 setTimeout 250ms 防抖后调用。
 */
function requestRanking(scopeKey: string, immediate: boolean): void {
  cancelScheduledLoad()
  exportError.value = ''

  if (!props.publishStart) {
    invalidatePendingLoad()
    data.value = null
    loadedScopeKey.value = ''
    loadingError.value = ''
    viewState.value = 'missing-time'
    return
  }
  // 排名开放时间未到时直接展示业务空状态，不再发送必然返回 409 的预览请求。
  if (!isReviewRankingOpen(props.publishStart)) {
    invalidatePendingLoad()
    data.value = null
    loadedScopeKey.value = ''
    loadingError.value = ''
    viewState.value = 'unopened'
    return
  }
  if (scopeKey === 'invalid') {
    invalidatePendingLoad()
    return
  }

  const token = ++requestSequence
  previewLoading.value = true
  if (!data.value) {
    viewState.value = 'loading'
  }
  const topN = scopeKey === 'all' ? undefined : requestedTopN.value
  const execute = (): void => {
    reloadTimer = null
    void loadRanking(token, scopeKey, topN)
  }
  if (immediate) {
    execute()
  } else {
    reloadTimer = setTimeout(execute, 250)
  }
}

/**
 * 执行 EP-120 预览请求并写回状态。
 * @param token   发起时的请求序号；响应返回时若 token !== requestSequence，说明已被更新的请求取代，直接丢弃。
 * @param scopeKey 本次请求对应的范围键，成功后写入 loadedScopeKey 用于判断预览是否同步。
 * @param topN    传给后端 top_n 的正整数；undefined 表示全部。
 * 实现：调用 getReviewRanking(editionId, topN) → 成功写 data/loadedScopeKey 并进入 ready；
 *      失败则清空 data/范围键并交给 applyLoadError 映射界面状态；finally 只在本次仍是最新请求时关闭 previewLoading。
 */
async function loadRanking(
  token: number,
  scopeKey: string,
  topN: number | undefined,
): Promise<void> {
  try {
    const result = await getReviewRanking(props.editionId, topN)
    if (token !== requestSequence) return
    data.value = result
    loadedScopeKey.value = scopeKey
    loadingError.value = ''
    viewState.value = 'ready'
  } catch (error) {
    if (token !== requestSequence) return
    data.value = null
    loadedScopeKey.value = ''
    applyLoadError(error)
  } finally {
    if (token === requestSequence) {
      previewLoading.value = false
    }
  }
}

/**
 * 把 EP-120 的错误映射为界面状态。
 * 规则：403 → forbidden（无 review:result:view 或不在届次管理范围）；
 *      409 且 message 含“评审成绩排名尚未开放” → unopened（评审未截止/未到 publish_start）；
 *      409 其他（如评分异常、成员/学校数据异常）与 404（届次不存在）→ error 并展示后端 message；
 *      其余错误统一 error，文案经 getReviewConfigErrorMessage 过滤内部错误后回退到兜底提示。
 */
function applyLoadError(error: unknown): void {
  loadingError.value = ''
  if (error instanceof ApiError) {
    if (error.status === 403) {
      viewState.value = 'forbidden'
      return
    }
    if (error.status === 409) {
      if (error.message.includes('评审成绩排名尚未开放')) {
        viewState.value = 'unopened'
      } else {
        viewState.value = 'error'
        loadingError.value = error.message || '排名数据存在异常，请重新加载。'
      }
      return
    }
    if (error.status === 404) {
      viewState.value = 'error'
      loadingError.value = error.message || '届次不存在或当前账号无权访问。'
      return
    }
  }
  viewState.value = 'error'
  loadingError.value = getReviewConfigErrorMessage(
    error,
    '成绩排名暂时无法加载，请稍后重试。',
  )
}

/** “重新加载”按钮：清空旧数据与导出错误，按当前范围键立即重新请求 EP-120（绕过 250ms 防抖）。 */
function retryLoad(): void {
  cancelScheduledLoad()
  exportError.value = ''
  const scopeKey = requestedScopeKey.value
  if (
    scopeKey === 'invalid'
    || !props.publishStart
    || !isReviewRankingOpen(props.publishStart)
  ) return
  const token = ++requestSequence
  data.value = null
  loadedScopeKey.value = ''
  previewLoading.value = true
  viewState.value = 'loading'
  const topN = scopeKey === 'all' ? undefined : requestedTopN.value
  void loadRanking(token, scopeKey, topN)
}

/**
 * 点击“导出 Excel”：调用 EP-121 下载排名 xlsx。
 * 实现：先用 canExport 守卫（预览必须已与当前范围同步且非空）并防重复点击 → exporting=true 禁用按钮
 * → await downloadReviewRanking(editionId, requestedTopN)（内部完成 401 刷新、错误解析、Blob 下载）
 * → 成功 ElMessage 提示；任何异常统一显示“导出失败，请重试”；finally 恢复按钮。
 */
async function exportRanking(): Promise<void> {
  if (!canExport.value || exporting.value) return
  exportError.value = ''
  exporting.value = true
  try {
    await downloadReviewRanking(props.editionId, requestedTopN.value)
    ElMessage.success('已开始下载 Excel')
  } catch {
    exportError.value = '导出失败，请重试'
  } finally {
    exporting.value = false
  }
}
</script>

<template>
  <!-- 面板根容器：aria-busy 在加载预览或导出 Excel 时为 true，提示读屏器当前区域正忙 -->
  <section
    class="review-content-card review-ranking-panel"
    :aria-busy="previewLoading || exporting"
  >
    <!-- 工具栏：标题说明 + “导出 Excel”按钮（调用 exportRanking → EP-121，不可导出时 disabled） -->
    <div class="ranking-toolbar">
      <div class="ranking-heading">
        <h2>成绩排名</h2>
        <p>查看已完成评审队伍的最终平均分，并导出用于线下评奖。</p>
      </div>
      <div class="ranking-actions">
        <el-button
          type="primary"
          :loading="exporting"
          :disabled="!canExport"
          @click="exportRanking"
        >
          {{ exporting ? '正在生成 Excel…' : '导出 Excel' }}
        </el-button>
        <p v-if="exportError" class="export-error" role="alert">
          {{ exportError }}
        </p>
      </div>
    </div>

    <!-- 非就绪状态：按 viewState 分支展示缺失开放时间 / 评审未截止 / 无权限 / 加载失败(可重试) / 首次加载中 -->
    <PageState
      v-if="viewState === 'missing-time'"
      class="ranking-state"
      state="empty"
      title="尚未设置排名开放时间"
      description="请先在赛事配置中补充相关时间。"
    />
    <PageState
      v-else-if="viewState === 'unopened'"
      class="ranking-state"
      state="empty"
      title="评审尚未截止"
      description="评审结束后且达到排名开放时间后，可在这里查看并导出成绩排名。"
    />
    <PageState
      v-else-if="viewState === 'forbidden'"
      class="ranking-state"
      state="forbidden"
      title="无权访问"
      description="当前账号没有访问该届次成绩排名的权限。"
    />
    <PageState
      v-else-if="viewState === 'error'"
      class="ranking-state"
      state="error"
      title="暂时无法生成完整排名"
      :description="loadingError || '排名数据暂时无法加载，请稍后重试。'"
      retry-text="重新加载"
      @retry="retryLoad"
    />
    <PageState
      v-else-if="viewState === 'loading' && !data"
      class="ranking-state"
      state="loading"
      title="正在加载成绩排名"
    />

    <!-- 就绪状态：data 为 EP-120 返回的排名数据 -->
    <template v-else-if="viewState === 'ready' && data">
      <!-- 摘要区：completed_count 已完成评审队伍数、export_count 当前范围本次导出的队伍数 -->
      <section class="ranking-summary" aria-label="成绩排名摘要">
        <div class="ranking-stat">
          <span>已完成评审</span>
          <strong>{{ data.completed_count }} 队</strong>
        </div>
        <div class="ranking-stat">
          <span>本次导出</span>
          <strong>{{ data.export_count }} 队</strong>
        </div>
        <p class="ranking-note">
          平均分保留两位小数；同分时按作品提交时间先后排序。
        </p>
      </section>

      <!-- 导出范围选择：radio 切换 selectionMode，变化会触发 watch → 重新请求 EP-120 预览（与导出同一范围参数） -->
      <section
        v-if="data.completed_count > 0"
        class="ranking-scope"
        aria-labelledby="ranking-scope-title"
      >
        <h3 id="ranking-scope-title">导出范围</h3>
        <div class="scope-options">
          <el-radio
            v-model="selectionMode"
            value="all"
            :disabled="exporting"
          >
            全部队伍（{{ data.completed_count }} 队）
          </el-radio>
          <div class="scope-top-row">
            <el-radio
              v-model="selectionMode"
              value="top"
              :disabled="exporting"
            >
              仅前
            </el-radio>
            <el-input
              v-if="selectionMode === 'top'"
              v-model="topNInput"
              class="scope-number-input"
              type="number"
              min="1"
              step="1"
              inputmode="numeric"
              aria-label="仅导出前多少队"
              :disabled="exporting"
            />
            <span v-if="selectionMode === 'top'" class="scope-unit">队</span>
          </div>
        </div>
        <p v-if="topNError" class="scope-error" role="alert">{{ topNError }}</p>
        <p v-else-if="overLimitMessage" class="scope-note">{{ overLimitMessage }}</p>
        <p class="scope-description">排名预览与下载的 Excel 内容完全一致。</p>
      </section>

      <div
        v-loading="previewLoading"
        class="ranking-content"
      >
        <PageState
          v-if="data.items.length === 0"
          state="empty"
          title="暂无已完成评审的作品"
          description="作品需有 2～3 位有效评委且全部确认后，才会进入排名。"
        />
        <!-- 排名列表：Desktop 用 el-table（五列：序号/学校/队伍名称/参赛成员/最终平均分），≤900px 切换为移动端卡片列表 -->
        <template v-else>
          <div class="desktop-ranking-table">
            <el-table
              class="ranking-table"
              :data="data.items"
              row-key="submission_id"
              border
            >
              <el-table-column prop="rank_no" label="序号" width="64" align="center" />
              <el-table-column prop="school_name" label="学校" min-width="120">
                <template #default="{ row }">
                  <span class="wrap-cell">{{ row.school_name }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="team_name" label="队伍名称" min-width="130">
                <template #default="{ row }">
                  <strong class="wrap-cell team-name">{{ row.team_name }}</strong>
                </template>
              </el-table-column>
              <el-table-column label="参赛成员" min-width="230">
                <template #default="{ row }">
                  <span class="wrap-cell">{{ row.member_names.join('、') }}</span>
                </template>
              </el-table-column>
              <el-table-column label="最终平均分" width="120" align="right">
                <template #default="{ row }">
                  <strong class="score-value">{{ row.average_score }}</strong>
                </template>
              </el-table-column>
            </el-table>
          </div>

          <ul class="mobile-ranking-list" aria-label="成绩排名列表">
            <li
              v-for="item in data.items"
              :key="item.submission_id"
              class="ranking-card"
            >
              <div class="ranking-card__top">
                <span class="ranking-card__rank">#{{ item.rank_no }}</span>
                <strong class="ranking-card__score">{{ item.average_score }} 分</strong>
              </div>
              <h3>{{ item.team_name }}</h3>
              <p class="ranking-card__school">{{ item.school_name }}</p>
              <p class="ranking-card__members">{{ item.member_names.join('、') }}</p>
            </li>
          </ul>
        </template>
      </div>
    </template>
  </section>
</template>

<style scoped>
.review-ranking-panel {
  display: flex;
  min-width: 0;
  flex-direction: column;
  gap: var(--space-4);
  padding: var(--space-5);
}

.ranking-toolbar {
  display: flex;
  min-width: 0;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-5);
}

.ranking-heading {
  min-width: 0;
}

.ranking-heading h2,
.ranking-heading p,
.ranking-actions p,
.ranking-note,
.ranking-scope h3,
.ranking-scope p {
  margin: 0;
}

.ranking-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.ranking-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.ranking-actions {
  display: grid;
  flex: 0 0 auto;
  justify-items: end;
  gap: var(--space-2);
  min-width: 180px;
}

.ranking-actions :deep(.el-button) {
  min-width: 148px;
  min-height: 44px;
}

.export-error {
  color: var(--color-danger-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
  text-align: right;
}

.ranking-state {
  width: 100%;
  min-width: 0;
}

.ranking-summary {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 180px)) minmax(0, 1fr);
  align-items: center;
  gap: var(--space-3) var(--space-5);
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.ranking-stat {
  display: grid;
  min-width: 0;
  gap: 2px;
}

.ranking-stat span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.ranking-stat strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-variant-numeric: lining-nums tabular-nums;
  line-height: var(--line-height-tight);
}

.ranking-note {
  min-width: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.ranking-scope {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ranking-scope h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
}

.scope-options {
  display: flex;
  min-width: 0;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-3) var(--space-5);
}

.scope-top-row {
  display: inline-flex;
  min-width: 0;
  align-items: center;
  gap: var(--space-2);
}

.scope-number-input {
  width: 112px;
}

.scope-number-input :deep(.el-input__inner) {
  font-variant-numeric: lining-nums tabular-nums;
  text-align: center;
}

.scope-unit {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.scope-error {
  color: var(--color-danger-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.scope-note {
  color: var(--color-warning-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.scope-description {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.ranking-content {
  min-width: 0;
}

.desktop-ranking-table {
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
}

.ranking-table {
  width: 100%;
}

.ranking-table :deep(.cell) {
  line-height: var(--line-height-normal);
}

.wrap-cell {
  display: block;
  min-width: 0;
  color: var(--color-text-primary);
  white-space: normal;
  overflow-wrap: anywhere;
}

.team-name {
  font-weight: var(--font-weight-semibold);
}

.score-value {
  color: var(--color-primary);
  font-size: var(--font-size-base);
  font-variant-numeric: lining-nums tabular-nums;
}

.mobile-ranking-list {
  display: none;
  gap: var(--space-3);
  padding: 0;
  margin: 0;
  list-style: none;
}

.ranking-card {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ranking-card__top {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-3);
}

.ranking-card__rank {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
  font-variant-numeric: lining-nums tabular-nums;
}

.ranking-card__score {
  color: var(--color-primary);
  font-size: var(--font-size-base);
  font-variant-numeric: lining-nums tabular-nums;
}

.ranking-card h3,
.ranking-card p {
  margin: 0;
}

.ranking-card h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  overflow-wrap: anywhere;
}

.ranking-card__school,
.ranking-card__members {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  white-space: normal;
  overflow-wrap: anywhere;
}

@media (max-width: 900px) {
  .desktop-ranking-table {
    display: none;
  }

  .mobile-ranking-list {
    display: grid;
  }

  .ranking-toolbar {
    display: contents;
  }

  .ranking-heading {
    order: 1;
  }

  .ranking-summary {
    order: 2;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--space-2) var(--space-3);
  }

  .ranking-note {
    grid-column: 1 / -1;
  }

  .ranking-scope {
    order: 3;
  }

  .scope-options {
    align-items: flex-start;
    flex-direction: column;
    gap: var(--space-3);
  }

  .ranking-actions {
    order: 4;
    width: 100%;
    min-width: 0;
    justify-items: stretch;
  }

  .ranking-actions :deep(.el-button) {
    width: 100%;
  }

  .export-error {
    text-align: left;
  }

  .ranking-state,
  .ranking-content {
    order: 5;
    width: 100%;
  }
}

@media (max-width: 760px) {
  .review-ranking-panel {
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .ranking-card__members {
    line-height: var(--line-height-relaxed);
  }
}
</style>
