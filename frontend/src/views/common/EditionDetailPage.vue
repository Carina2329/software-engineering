<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '../../components/common/PageHeader.vue'
import AiAssistantDrawer from './components/ai/AiAssistantDrawer.vue'
import {
  getContest,
  getContestEdition,
  getContestErrorMessage,
  listEditionMilestones,
} from '../../api/contest'
import {
  EDITION_STATUS_LABELS,
  MILESTONE_NODE_OPTIONS,
  formatContestDateTime,
} from '../../types/contest'
import type { ContestDetail, EditionDetail, Milestone } from '../../types/contest'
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
const aiOpen = ref(false)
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
const canOpenTeacherApproval = computed(
  () => auth.hasRole('TEACHER') && hasPermission('team:approve'),
)
const canOpenAdminApproval = computed(
  () => auth.hasRole('ADMIN') && hasPermission('team:approve'),
)
const canManageEligibility = computed(
  () => auth.hasRole('ADMIN') && hasPermission('team:eligibility:manage'),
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
    ElMessage.error(getContestErrorMessage(error, '届次详情加载失败'))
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
  <div v-loading="loading" class="edition-detail-page">
    <PageHeader
      :title="edition?.edition_name || '届次详情'"
      :subtitle="contest?.contest_name || '查看届次时间、报名要求和参赛入口。'"
      :back-label="returnLabel"
      show-back
      @back="handleReturn"
    >
      <div v-if="edition" class="header-tags">
        <el-tag type="success">{{ EDITION_STATUS_LABELS[edition.status] }}</el-tag>
        <el-tag effect="plain">{{ edition.year }} 年</el-tag>
        <el-tag effect="plain" type="success">{{ contestCategoryLabel }}</el-tag>
        <el-tag v-if="edition.read_only" type="danger">只读</el-tag>
      </div>
      <template v-if="edition" #actions>
        <el-button plain @click="aiOpen = true">问规则</el-button>
        <el-button
          v-if="canOpenTeamCenter"
          type="primary"
          @click="router.push({ path: '/teams', query: { edition_id: edition.id } })"
        >
          报名组队
        </el-button>
        <el-button
          v-if="canOpenTeacherApproval"
          type="warning"
          plain
          @click="router.push({ path: '/team-approvals', query: { edition_id: edition.id } })"
        >
          待我确认
        </el-button>
        <el-button
          v-if="canOpenAdminApproval"
          type="warning"
          plain
          @click="router.push({ path: '/admin/team-approvals', query: { edition_id: edition.id } })"
        >
          报名终审
        </el-button>
        <el-button
          v-if="canManageEligibility"
          type="success"
          plain
          @click="router.push(`/admin/editions/${edition.id}/entry-grants`)"
        >
          资格名单
        </el-button>
      </template>
    </PageHeader>

    <template v-if="edition">
      <section class="window-grid">
        <article :class="['window-card', { open: edition.registration_open }]">
          <span class="window-index">01</span>
          <p>报名窗口</p>
          <h2>{{ edition.registration_open ? '正在报名' : '未开放或已截止' }}</h2>
          <dl>
            <div>
              <dt>报名截止</dt>
              <dd>{{ formatContestDateTime(edition.register_deadline) }}</dd>
            </div>
          </dl>
        </article>
        <article :class="['window-card', { open: edition.submission_open }]">
          <span class="window-index">02</span>
          <p>作品提交窗口</p>
          <h2>{{ edition.submission_open ? '可以提交或修改' : '未开放或已截止' }}</h2>
          <dl>
            <div>
              <dt>作品截止</dt>
              <dd>{{ formatContestDateTime(edition.work_deadline) }}</dd>
            </div>
          </dl>
        </article>
        <article class="window-card rule-card">
          <span class="window-index">03</span>
          <p>本届组队规则</p>
          <h2>{{ teamRuleText }}</h2>
          <dl>
            <div>
              <dt>教师指导上限</dt>
              <dd>每人最多 {{ edition.max_teams_per_teacher }} 支队伍</dd>
            </div>
          </dl>
        </article>
      </section>

      <section class="detail-grid">
        <el-card shadow="never" class="detail-card">
          <template #header>
            <h2>完整赛程</h2>
          </template>
          <div class="timeline">
            <div>
              <span>报名截止</span>
              <strong>{{ formatContestDateTime(edition.register_deadline) }}</strong>
            </div>
            <div>
              <span>作品截止</span>
              <strong>{{ formatContestDateTime(edition.work_deadline) }}</strong>
            </div>
            <div>
              <span>评审开始</span>
              <strong>{{ formatContestDateTime(edition.review_start) }}</strong>
            </div>
            <div>
              <span>公示开始</span>
              <strong>{{ formatContestDateTime(edition.publish_start) }}</strong>
            </div>
            <div>
              <span>公示结束</span>
              <strong>{{ formatContestDateTime(edition.publish_end) }}</strong>
            </div>
          </div>
        </el-card>

      </section>

      <el-card shadow="never" class="detail-card ownership-card">
        <template #header>
          <h2>比赛归属</h2>
        </template>
        <dl class="rule-list">
          <div>
            <dt>主办组织</dt>
            <dd>{{ edition.owner_org_name || edition.owner_org_id }}</dd>
          </div>
          <div>
            <dt>比赛级别</dt>
            <dd>{{ edition.level }}</dd>
          </div>
          <div>
            <dt>竞赛分类</dt>
            <dd>{{ contestCategoryLabel }}</dd>
          </div>
          <div>
            <dt>学校范围</dt>
            <dd>{{ edition.school_id || '不限学校' }}</dd>
          </div>
          <div>
            <dt>省份范围</dt>
            <dd>{{ edition.province_code || '不限省份' }}</dd>
          </div>
          <div>
            <dt>可见范围</dt>
            <dd>{{ edition.visibility }}</dd>
          </div>
          <div>
            <dt>参赛资格</dt>
            <dd>{{ edition.entry_mode }}</dd>
          </div>
          <div>
            <dt>跨校组队</dt>
            <dd>{{ edition.cross_school_team_allowed ? '允许' : '不允许' }}</dd>
          </div>
        </dl>
      </el-card>

      <el-card shadow="never" class="milestone-card">
        <template #header>
          <div class="milestone-heading">
            <h2>补充赛程</h2>
            <span>仅用于日程展示，不改变报名和作品资格</span>
          </div>
        </template>
        <div v-if="milestones.length" class="milestone-list">
          <div v-for="item in milestones" :key="item.id" class="milestone-item">
            <el-tag effect="plain">
              {{ MILESTONE_NODE_OPTIONS.find((option) => option.value === item.node_type)?.label }}
            </el-tag>
            <strong>{{ item.node_name }}</strong>
            <span>{{ formatContestDateTime(item.start_time) }}</span>
            <span>至</span>
            <span>{{ formatContestDateTime(item.end_time) }}</span>
            <el-tag v-if="!item.enabled" type="info">未启用</el-tag>
          </div>
        </div>
        <el-empty v-else description="暂无补充赛程节点" :image-size="72" />
      </el-card>

      <el-alert
        class="rule-note"
        type="info"
        :closable="false"
        show-icon
        title="报名截止后不能继续报名或加入队伍；作品截止后不能继续修改作品。"
        description="本页面展示的是届次公共动作窗口，队伍、作品和评审模块仍需叠加各自的业务前置条件。"
      />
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
  min-height: 100vh;
  padding: 30px max(24px, calc((100vw - 1120px) / 2));
  color: #183b32;
  background:
    radial-gradient(circle at 100% 0, rgba(216, 186, 112, 0.2), transparent 27rem),
    #f3f6f3;
}

.header-tags {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin-top: var(--space-3);
}

.window-grid {
  display: grid;
  grid-template-columns: 1fr 1fr 1fr;
  gap: 15px;
  margin-bottom: 16px;
}

.window-card {
  min-height: 190px;
  padding: 23px;
  border: 1px solid rgba(23, 63, 53, 0.1);
  border-radius: 16px 16px 16px 5px;
  background: #fff;
}

.window-card.open {
  color: #edf5ef;
  background: linear-gradient(145deg, #245b49, #397863);
}

.window-index {
  color: #c6a760;
  font-family: Georgia, serif;
  font-size: 12px;
}

.window-card p {
  margin: 18px 0 6px;
  color: #7a8983;
  font-size: 12px;
}

.window-card.open p {
  color: rgba(237, 245, 239, 0.62);
}

.window-card h2 {
  margin: 0 0 24px;
  font-family: inherit;
  font-variant-numeric: tabular-nums;
  font-size: 25px;
  font-weight: 500;
}

dl {
  margin: 0;
}

.window-card dl div,
.rule-list div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-top: 10px;
}

dt {
  color: #87948f;
  font-size: 11px;
}

.window-card.open dt {
  color: rgba(237, 245, 239, 0.56);
}

dd {
  margin: 0;
  font-size: 12px;
  font-weight: 600;
  text-align: right;
}

.detail-grid {
  display: grid;
  grid-template-columns: 1.15fr 0.85fr;
  gap: 16px;
}

.detail-card h2,
.milestone-card h2 {
  margin: 0;
  font-family: inherit;
  font-variant-numeric: tabular-nums;
  font-size: 21px;
  font-weight: 500;
}

.timeline {
  display: grid;
  gap: 0;
}

.timeline div {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 14px;
  padding: 14px 0;
  border-bottom: 1px solid #edf1ef;
}

.timeline div:last-child {
  border-bottom: 0;
}

.timeline span {
  color: #7f8d87;
  font-size: 12px;
}

.timeline strong {
  font-size: 13px;
  font-weight: 600;
}

.rule-list div {
  align-items: flex-start;
  padding: 12px 0;
  border-bottom: 1px solid #edf1ef;
}

.rule-list div:last-child {
  border-bottom: 0;
}

.milestone-card {
  margin-top: 16px;
}

.ownership-card {
  margin-top: 16px;
}

.milestone-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.milestone-heading span {
  color: #8c9994;
  font-size: 11px;
}

.milestone-list {
  display: grid;
  gap: 10px;
}

.milestone-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding: 12px;
  border-radius: 9px;
  background: #f7faf8;
  font-size: 12px;
}

.milestone-item strong {
  margin-right: auto;
}

.rule-note {
  margin-top: 16px;
}

@media (max-width: 820px) {
  .window-grid,
  .detail-grid {
    grid-template-columns: 1fr;
  }

  .milestone-heading,
  .milestone-item {
    align-items: flex-start;
    flex-direction: column;
  }
}
</style>
