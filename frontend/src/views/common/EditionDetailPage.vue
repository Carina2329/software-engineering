<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
<<<<<<< HEAD
import { ElMessage } from 'element-plus'
import PageHeader from '../../components/common/PageHeader.vue'
import AiAssistantDrawer from './components/ai/AiAssistantDrawer.vue'
=======
import AdminWorkspaceHeader from '../../components/common/AdminWorkspaceHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
>>>>>>> origin/develop
import {
  getContest,
  getContestEdition,
  getContestErrorMessage,
  listEditionMilestones,
} from '../../api/contest'
import {
  CONTEST_LEVEL_LABELS,
  EDITION_STATUS_LABELS,
  EDITION_VISIBILITY_LABELS,
  ENTRY_MODE_LABELS,
  MILESTONE_NODE_OPTIONS,
  formatContestDateTime,
} from '../../types/contest'
import type {
  ContestDetail,
  EditionDetail,
  Milestone,
} from '../../types/contest'
import {
  createBehaviorEventId,
  reportContestDetailViewed,
} from '../../api/recommendation'
import { ApiError } from '../../api/request'
import { useContextualReturn } from '../../composables/useContextualReturn'
import { useAuthStore } from '../../stores/auth'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const { returnLabel, handleReturn } = useContextualReturn({
  defaultLabel: '返回竞赛中心',
  defaultFallback: '/contests',
  matchesPrevious: (path) => path.startsWith('/contests'),
})
const loading = ref(false)
<<<<<<< HEAD
const aiOpen = ref(false)
=======
const loadError = ref('')
>>>>>>> origin/develop
const edition = ref<EditionDetail | null>(null)
const contest = ref<ContestDetail | null>(null)
const milestones = ref<Milestone[]>([])
const editionId = computed(() => {
  const value = route.params.editionId
  return Array.isArray(value) ? String(value[0] ?? '') : String(value ?? '')
})
const canOpenTeamCenter = computed(
  () => auth.hasRole('STUDENT') && hasPermission('team:list'),
)

const BEHAVIOR_REPORT_MAX_RETRIES = 2
const BEHAVIOR_REPORT_RETRY_DELAYS_MS = [1_000, 2_000]
let pageDisposed = false

function delay(ms: number): Promise<void> {
  return new Promise((resolve) => {
    setTimeout(resolve, ms)
  })
}

function isRetryableBehaviorError(error: unknown): boolean {
  if (!(error instanceof ApiError)) {
    return true
  }
  // 网络异常 status 为 null；服务端 5xx（含 503 + 50004）可重试；4xx 不重试。
  if (error.status === null) {
    return true
  }
  return error.status >= 500
}

/**
 * 上报一次浏览行为；失败时用同一个 event_id 重试。
 *
 * 重试前会校验当前仍停留在发起上报的届次，阻止切届次后的后续重试，
 * 降低迟到请求覆盖 rec:user:{uid}:last_contest 的概率；
 * 已经在途的请求仍可能在切换后完成，整体仍是 best-effort。
 */
async function reportEditionViewed(
  contestId: string,
  editionIdAtStart: string,
): Promise<void> {
  const eventId = createBehaviorEventId()
  const clientTs = new Date().toISOString()

  for (let attempt = 0; attempt <= BEHAVIOR_REPORT_MAX_RETRIES; attempt += 1) {
    if (attempt > 0) {
      const wait =
        BEHAVIOR_REPORT_RETRY_DELAYS_MS[attempt - 1] ??
        BEHAVIOR_REPORT_RETRY_DELAYS_MS[BEHAVIOR_REPORT_RETRY_DELAYS_MS.length - 1]
      await delay(wait)
      if (pageDisposed || editionId.value !== editionIdAtStart) {
        return
      }
    }

    try {
      await reportContestDetailViewed({
        event_id: eventId,
        contest_id: contestId,
        client_ts: clientTs,
      })
      return
    } catch (error) {
      if (
        attempt >= BEHAVIOR_REPORT_MAX_RETRIES ||
        !isRetryableBehaviorError(error)
      ) {
        return
      }
    }
  }
}

/**
 * 加载届次详情，并在成功展示后上报一次浏览行为。
 *
 * 上报放在三个详情请求全部成功之后，避免用户打开失败页也产生“浏览偏好”。
 * 埋点使用 void，因此 Kafka 或 Flink 暂时不可用时不会影响正常竞赛浏览。
 */
const load = async (): Promise<void> => {
  const requestEditionId = editionId.value
  if (!requestEditionId) return
  loading.value = true
  loadError.value = ''
  edition.value = null
  contest.value = null
  milestones.value = []
  try {
    const detail = await getContestEdition(requestEditionId)
    edition.value = detail
    const [contestDetail, milestoneList] = await Promise.all([
      getContest(detail.contest_id),
      listEditionMilestones(detail.id),
    ])
    contest.value = contestDetail
    milestones.value = milestoneList
    if (auth.hasRole('STUDENT') && editionId.value === requestEditionId) {
      /*
       * 每次新的详情加载生成一个新的逻辑浏览，失败重试复用同一个 event_id；
       * client_ts 只是客户端参考时间，后端使用服务端时间生成 occurred_at。
       */
      void reportEditionViewed(contestDetail.id, requestEditionId)
    }
  } catch (error) {
    edition.value = null
    contest.value = null
    milestones.value = []
    loadError.value = getContestErrorMessage(
      error,
      '届次详情暂时无法加载，请稍后重试。',
    )
  } finally {
    loading.value = false
  }
}

const teamRuleText = computed(() => {
  if (!edition.value) return ''
  return edition.value.team_size_mode === 'FIXED'
    ? `固定 ${edition.value.min_team_size} 人`
    : `${edition.value.min_team_size}–${edition.value.max_team_size} 人`
})

const contestCategoryLabel = computed(() => contest.value?.category_name || '未分类')
const statusTone = computed<'primary' | 'success' | 'warning' | 'info'>(() => {
  const value = edition.value
  if (!value) return 'info'
  if (value.registration_open || value.submission_open) return 'success'
  if (value.status === 'REVIEWING' || value.status === 'PUBLISHING') {
    return 'warning'
  }
  return 'info'
})
const editionStatusLabel = computed(() => {
  const value = edition.value
  if (!value) return ''
  if (value.registration_open) return '报名中'
  if (value.submission_open) return '作品提交中'
  if (value.status === 'DRAFT') return '尚未发布'
  if (value.status === 'REGISTERING') return '报名已截止'
  if (value.status === 'SUBMITTING') return '作品提交已截止'
  if (value.status === 'ARCHIVED') return '已结束'
  return EDITION_STATUS_LABELS[value.status]
})
const pageDescription = computed(() => {
  const value = edition.value
  if (!value) return '查看届次时间、报名要求和参赛入口。'
  if (value.status === 'DRAFT') return '该届次尚未发布。'
  if (value.registration_open) {
    return `报名正在进行，${formatContestDateTime(value.register_deadline)} 截止。`
  }
  if (value.submission_open) {
    return `作品提交正在进行，${formatContestDateTime(value.work_deadline)} 截止。`
  }
  if (value.status === 'REVIEWING') return '作品提交已截止，当前正在评审。'
  if (value.status === 'PUBLISHING') return '成绩公示正在进行，请留意公示时间。'
  if (value.status === 'ARCHIVED') return '本届比赛已结束。'
  return '查看本届比赛的关键时间、参赛要求和组队规则。'
})
const registrationStateText = computed(() => {
  const value = edition.value
  if (!value) return ''
  if (value.registration_open) return '正在报名'
  if (value.status === 'DRAFT') return '尚未发布'
  const deadline = value.register_deadline
    ? new Date(value.register_deadline).getTime()
    : Number.NaN
  if (Number.isFinite(deadline) && deadline > Date.now()) return '报名尚未开放'
  return '报名已截止'
})
const submissionStateText = computed(() => {
  const value = edition.value
  if (!value) return ''
  if (value.submission_open) return '可以提交作品'
  if (value.status === 'DRAFT') return '尚未发布'
  const deadline = value.work_deadline
    ? new Date(value.work_deadline).getTime()
    : Number.NaN
  if (Number.isFinite(deadline) && deadline > Date.now()) return '提交尚未开放'
  return '作品提交已截止'
})
const studentActionLabel = computed(
  () => edition.value?.registration_open ? '报名组队' : '进入我的队伍',
)
const editionLevelLabel = computed(
  () => edition.value ? CONTEST_LEVEL_LABELS[edition.value.level] : '',
)
const editionVisibilityLabel = computed(
  () => edition.value ? EDITION_VISIBILITY_LABELS[edition.value.visibility] : '',
)
const entryModeLabel = computed(
  () => edition.value ? ENTRY_MODE_LABELS[edition.value.entry_mode] : '',
)

/**
 * 首次进入详情路由时加载菜单和详情。菜单失败不阻断详情加载，详情失败则由
 * load 统一提示错误，并保持普通的页面错误状态。
 */
onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  await load()
})

/**
 * Vue Router 在同一组件类型内切换参数时可能复用组件实例，因此必须监听届次 ID。
 * 只要 ID 真正变化，就把新届次当作一次新的详情加载和新浏览事件。
 */
watch(editionId, (current, previous) => {
  if (current && current !== previous) {
    void load()
  }
})

onBeforeUnmount(() => {
  pageDisposed = true
})
</script>

<template>
  <div class="edition-detail-page">
    <AdminWorkspaceHeader
      rounded
      :context="contest?.contest_name || ''"
      :title="edition?.edition_name || '届次详情'"
      :description="pageDescription"
    >
      <template v-if="edition" #meta>
        <StatusTag
          :label="editionStatusLabel"
          :tone="statusTone"
          effect="plain"
        />
        <StatusTag :label="`${edition.year} 年`" tone="info" effect="plain" />
        <StatusTag :label="contestCategoryLabel" tone="info" effect="plain" />
      </template>
      <template v-if="edition" #actions>
        <el-button plain @click="aiOpen = true">问规则</el-button>
        <el-button
          v-if="canOpenTeamCenter"
          type="primary"
          @click="router.push({ path: '/teams', query: { edition_id: edition.id } })"
        >
          {{ studentActionLabel }}
        </el-button>
        <el-button plain @click="handleReturn">{{ returnLabel }}</el-button>
      </template>
    </AdminWorkspaceHeader>

    <PageState
      v-if="loading && !edition"
      state="loading"
      title="正在加载届次详情"
    />

    <PageState
      v-else-if="loadError && !edition"
      state="error"
      title="届次详情暂时无法加载"
      :description="loadError"
      @retry="load"
    />

    <template v-else-if="edition">
      <WorkspaceSurface padded aria-label="当前参赛安排">
        <div class="summary-grid">
          <article
            class="summary-item"
            :class="{ 'is-open': edition.registration_open }"
          >
            <span>报名</span>
            <strong>{{ registrationStateText }}</strong>
            <p v-if="edition.status !== 'DRAFT'">
              报名截止 {{ formatContestDateTime(edition.register_deadline) }}
            </p>
            <p v-else>发布后开放报名</p>
          </article>
          <article
            class="summary-item"
            :class="{ 'is-open': edition.submission_open }"
          >
            <span>作品提交</span>
            <strong>{{ submissionStateText }}</strong>
            <p v-if="edition.status !== 'DRAFT'">
              作品截止 {{ formatContestDateTime(edition.work_deadline) }}
            </p>
            <p v-else>发布后开放作品提交</p>
          </article>
          <article class="summary-item">
            <span>组队要求</span>
            <strong>{{ teamRuleText }}</strong>
            <p>每位教师最多指导 {{ edition.max_teams_per_teacher }} 支队伍</p>
          </article>
        </div>
      </WorkspaceSurface>

      <section class="information-grid">
        <WorkspaceSurface padded aria-label="关键时间">
          <header class="section-heading">
            <h2>关键时间</h2>
            <p>按时间顺序查看报名、作品提交和公示安排。</p>
          </header>
          <dl class="timeline-list">
            <div>
              <dt>报名截止</dt>
              <dd>{{ formatContestDateTime(edition.register_deadline) }}</dd>
            </div>
            <div>
              <dt>作品提交截止</dt>
              <dd>{{ formatContestDateTime(edition.work_deadline) }}</dd>
            </div>
            <div>
              <dt>评审开始</dt>
              <dd>{{ formatContestDateTime(edition.review_start) }}</dd>
            </div>
            <div>
              <dt>公示开始</dt>
              <dd>{{ formatContestDateTime(edition.publish_start) }}</dd>
            </div>
            <div>
              <dt>公示结束</dt>
              <dd>{{ formatContestDateTime(edition.publish_end) }}</dd>
            </div>
          </dl>
        </WorkspaceSurface>

        <WorkspaceSurface padded aria-label="比赛信息">
          <header class="section-heading">
            <h2>比赛信息</h2>
            <p>确认主办单位、参赛范围和组队限制。</p>
          </header>
          <dl class="fact-list">
            <div>
              <dt>主办单位</dt>
              <dd>{{ edition.owner_org_name || '暂未填写' }}</dd>
            </div>
            <div>
              <dt>比赛级别</dt>
              <dd>{{ editionLevelLabel }}</dd>
            </div>
            <div>
              <dt>竞赛分类</dt>
              <dd>{{ contestCategoryLabel }}</dd>
            </div>
            <div>
              <dt>参赛范围</dt>
              <dd>{{ editionVisibilityLabel }}</dd>
            </div>
            <div>
              <dt>报名方式</dt>
              <dd>{{ entryModeLabel }}</dd>
            </div>
            <div>
              <dt>跨校组队</dt>
              <dd>{{ edition.cross_school_team_allowed ? '允许' : '不允许' }}</dd>
            </div>
          </dl>
          <p class="rule-tip">
            报名截止后不能继续报名或加入队伍；作品截止后不能继续提交或修改作品。
          </p>
        </WorkspaceSurface>
      </section>

      <WorkspaceSurface
        v-if="milestones.length > 0"
        padded
        aria-label="补充日程"
      >
        <header class="section-heading">
          <h2>补充日程</h2>
          <p>以下节点用于补充说明比赛期间的其他安排。</p>
        </header>
        <div class="milestone-list">
          <article
            v-for="item in milestones"
            :key="item.id"
            class="milestone-item"
          >
            <StatusTag
              :label="MILESTONE_NODE_OPTIONS.find((option) => option.value === item.node_type)?.label || '日程'"
              tone="info"
              effect="plain"
            />
            <strong>{{ item.node_name }}</strong>
            <span>
              {{ formatContestDateTime(item.start_time) }}
              至 {{ formatContestDateTime(item.end_time) }}
            </span>
            <StatusTag
              v-if="!item.enabled"
              label="未启用"
              tone="info"
              effect="plain"
            />
          </article>
        </div>
      </WorkspaceSurface>
    </template>

    <AiAssistantDrawer
      v-model="aiOpen"
      :edition-id="edition?.id ?? editionId"
      :edition-name="edition?.edition_name ?? null"
      entry="EDITION_DETAIL"
    />
  </div>
</template>

<style scoped>
.edition-detail-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 0;
}

.summary-item {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
  padding: var(--space-1) var(--space-5);
}

.summary-item:first-child {
  padding-left: 0;
}

.summary-item:last-child {
  padding-right: 0;
}

.summary-item + .summary-item {
  border-left: 1px solid var(--color-border-light);
}

.summary-item > span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.summary-item strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
  font-variant-numeric: tabular-nums;
  line-height: var(--line-height-tight);
}

.summary-item.is-open strong {
  color: var(--color-primary);
}

.summary-item p {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.information-grid {
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(0, 0.92fr);
  gap: var(--space-4);
  align-items: stretch;
}

.section-heading h2,
.section-heading p {
  margin: 0;
}

.section-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.section-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.timeline-list,
.fact-list {
  margin: var(--space-4) 0 0;
}

.timeline-list > div,
.fact-list > div {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  gap: var(--space-4);
  min-height: 48px;
  padding: var(--space-3) 0;
  border-bottom: 1px solid var(--color-border-light);
}

.timeline-list > div:last-child,
.fact-list > div:last-child {
  border-bottom: 0;
}

.timeline-list dt,
.fact-list dt {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.timeline-list dd,
.fact-list dd {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  font-variant-numeric: tabular-nums;
  text-align: right;
  overflow-wrap: anywhere;
}

.rule-tip {
  margin: var(--space-4) 0 0;
  padding: var(--space-3) var(--space-4);
  border-left: 3px solid var(--color-primary);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
}

.milestone-list {
  display: grid;
  gap: var(--space-2);
  margin-top: var(--space-4);
}

.milestone-item {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto auto;
  align-items: center;
  gap: var(--space-3);
  min-height: 56px;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.milestone-item strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.milestone-item > span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums;
  text-align: right;
}

@media (max-width: 900px) {
  .summary-grid,
  .information-grid {
    grid-template-columns: 1fr;
  }

  .summary-item {
    padding: var(--space-4) 0;
  }

  .summary-item:first-child {
    padding-top: 0;
  }

  .summary-item:last-child {
    padding-bottom: 0;
  }

  .summary-item + .summary-item {
    border-top: 1px solid var(--color-border-light);
    border-left: 0;
  }
}

@media (max-width: 760px) {
  .edition-detail-page {
    gap: var(--space-3);
    padding: var(--space-3);
  }

  .milestone-item {
    grid-template-columns: 1fr;
    align-items: start;
  }

  .milestone-item > span {
    text-align: left;
  }
}
</style>
