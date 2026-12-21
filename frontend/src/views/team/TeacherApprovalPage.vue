<script setup lang="ts">
/**
 * 教师报名确认页。
 *
 * 使用查询参数保持届次、状态、页码和关键字筛选；分页加载待确认队伍，打开详情抽屉读取
 * 队伍/成员后通过审批弹窗提交确认或驳回。包含加载、空、错、分页保护、防重复提交和审批后
 * 自动定位下一条待办队伍。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ApprovalDecisionDialog from '../../components/team/ApprovalDecisionDialog.vue'
import TeacherWorkEditionPicker from '../../components/team/TeacherWorkEditionPicker.vue'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import {
  approveTeamRegistration,
  createTeamIdempotencyKey,
  getTeam,
  listTeamMembers,
  listTeacherWorkEditions,
  listTeams,
} from '../../api/team'
import { listSchools } from '../../api/organization'
import type { SchoolItem } from '../../types/organization'
import type {
  ApprovalDecision,
  TeamDetail,
  TeamMember,
  TeamPageItem,
  TeamStatus,
  TeacherWorkEditionItem,
} from '../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../types/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { useAuthStore } from '../../stores/auth'
import { getTeacherErrorMessage } from '../teacher/teacherUi'

interface DecisionNotice {
  type: 'success' | 'warning'
  title: string
  description: string
}

const PAGE_SIZE = 10

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()

const editionId = computed(() => routeText(route.query.edition_id))
const editionContext = ref<TeacherWorkEditionItem | null>(null)
const teams = ref<TeamPageItem[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const filters = reactive<{
  status: TeamStatus | 'ALL'
  keyword: string
}>({
  status: 'PENDING_TEACHER',
  keyword: '',
})

const drawerVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<TeamDetail | null>(null)
const members = ref<TeamMember[]>([])
const schools = ref<SchoolItem[]>([])
const selectedTeamId = ref('')

const dialogVisible = ref(false)
const decision = ref<ApprovalDecision>('APPROVE')
const submitting = ref(false)
const decisionError = ref('')
const decisionNotice = ref<DecisionNotice | null>(null)

let listRequestSequence = 0
let detailRequestSequence = 0
let lastEditionId = ''

const pageEyebrow = computed(() => (
  editionContext.value
    ? `${editionContext.value.contest_name} · ${editionContext.value.edition_name}`
    : ''
))

const pageSubtitle = computed(() => (
  editionId.value
    ? '查看成员与报名信息，确认通过或填写原因驳回。'
    : '请选择需要处理报名确认的届次。'
))

const activeFilterCount = computed(() => {
  let count = 0
  if (filters.status !== 'PENDING_TEACHER') count += 1
  if (filters.keyword.trim()) count += 1
  return count
})

const listHeading = computed(() => (
  filters.status === 'PENDING_TEACHER' ? '待确认报名' : '报名队伍'
))

const listDescription = computed(() => (
  filters.status === 'PENDING_TEACHER'
    ? '等待你确认的报名会显示在这里。'
    : '查看当前筛选下的报名队伍。'
))

const pendingQueue = computed(() => teams.value.filter(
  (item) => item.status === 'PENDING_TEACHER',
))
const selectedQueueIndex = computed(() => pendingQueue.value.findIndex(
  (item) => item.id === selectedTeamId.value,
))
const nextPendingTeam = computed(() => pendingQueue.value.find(
  (item) => item.id !== selectedTeamId.value,
) ?? null)
const canAct = computed(() => detail.value?.status === 'PENDING_TEACHER')
const canViewWorkHistory = computed(() => Boolean(
  detail.value?.status === 'APPROVED'
  && detail.value.current_registration_status === 'APPROVED'
  && hasPermission('submission:list')
  && hasPermission('submission:view'),
))

function routeText(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function parseStatus(): TeamStatus | 'ALL' {
  const raw = routeText(route.query.status)
  if (!raw) return 'PENDING_TEACHER'
  if (raw === 'ALL') return 'ALL'
  return raw in TEAM_STATUS_LABELS ? raw as TeamStatus : 'PENDING_TEACHER'
}

function parsePage(): number {
  const value = Number(routeText(route.query.page))
  return Number.isInteger(value) && value > 0 ? value : 1
}

function applyQueryState(): void {
  filters.status = parseStatus()
  filters.keyword = routeText(route.query.keyword)
  page.value = parsePage()
}

function buildQuery(): Record<string, string> {
  const query: Record<string, string> = {
    edition_id: editionId.value,
  }
  query.status = filters.status
  if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
  if (page.value > 1) query.page = String(page.value)
  return query
}

async function commitQuery(forceReload = false): Promise<void> {
  if (!editionId.value) return
  const target = router.resolve({
    name: 'team-approvals',
    query: buildQuery(),
  }).fullPath
  if (target === route.fullPath) {
    if (forceReload) await load()
    return
  }
  await router.replace({
    name: 'team-approvals',
    query: buildQuery(),
  })
}

async function load(): Promise<void> {
  if (!editionId.value) return
  const sequence = ++listRequestSequence
  loading.value = true
  loadError.value = ''
  try {
    const data = await listTeams(editionId.value, {
      page: page.value,
      size: PAGE_SIZE,
      status: filters.status === 'ALL' ? undefined : filters.status,
      keyword: filters.keyword.trim() || undefined,
      sort: '-created_at',
    })
    if (sequence !== listRequestSequence) return
    if (data.total > 0 && page.value > Math.ceil(data.total / PAGE_SIZE)) {
      page.value = Math.ceil(data.total / PAGE_SIZE)
      await commitQuery()
      return
    }
    teams.value = data.items
    total.value = data.total
    loaded.value = true
  } catch (error) {
    if (sequence !== listRequestSequence) return
    teams.value = []
    total.value = 0
    loadError.value = getTeacherErrorMessage(
      error,
      '报名确认队伍暂时加载失败，请稍后重试。',
    )
    loaded.value = true
  } finally {
    if (sequence === listRequestSequence) loading.value = false
  }
}

async function loadEditionContext(): Promise<void> {
  const currentId = editionId.value
  if (!currentId) {
    editionContext.value = null
    return
  }
  try {
    const result = await listTeacherWorkEditions()
    if (editionId.value !== currentId) return
    editionContext.value = result.items.find(
      (item) => item.edition_id === currentId,
    ) ?? null
  } catch {
    editionContext.value = null
  }
}

async function loadSchools(): Promise<void> {
  try {
    schools.value = (await listSchools({ page: 1, size: 100 })).items
  } catch {
    schools.value = []
  }
}

function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name
    || '学校名称暂不可用'
}

async function search(): Promise<void> {
  page.value = 1
  decisionNotice.value = null
  await commitQuery(true)
}

async function resetFilters(): Promise<void> {
  filters.status = 'PENDING_TEACHER'
  filters.keyword = ''
  page.value = 1
  decisionNotice.value = null
  await commitQuery(true)
}

async function changePage(nextPage: number): Promise<void> {
  const lastPage = Math.max(1, Math.ceil(total.value / PAGE_SIZE))
  const target = Math.min(Math.max(nextPage, 1), lastPage)
  if (target === page.value || loading.value) return
  page.value = target
  await commitQuery()
}

function enterEdition(id: string): void {
  void router.push({
    name: 'team-approvals',
    query: { edition_id: id },
  })
}

function switchEdition(): void {
  void router.push({ name: 'team-approvals' })
}

async function loadDetail(teamId: string): Promise<void> {
  const sequence = ++detailRequestSequence
  detailLoading.value = true
  detailError.value = ''
  try {
    const [teamData, memberData] = await Promise.all([
      getTeam(teamId),
      listTeamMembers(teamId),
    ])
    if (sequence !== detailRequestSequence) return
    detail.value = teamData
    members.value = memberData
  } catch (error) {
    if (sequence !== detailRequestSequence) return
    detail.value = null
    members.value = []
    detailError.value = getTeacherErrorMessage(
      error,
      '队伍详情暂时加载失败，请稍后重试。',
    )
  } finally {
    if (sequence === detailRequestSequence) detailLoading.value = false
  }
}

async function openReview(row: TeamPageItem): Promise<void> {
  selectedTeamId.value = row.id
  drawerVisible.value = true
  detail.value = null
  members.value = []
  decisionNotice.value = null
  await loadDetail(row.id)
}

async function retryDetail(): Promise<void> {
  if (selectedTeamId.value) await loadDetail(selectedTeamId.value)
}

function openDecision(value: ApprovalDecision): void {
  if (!canAct.value) {
    detailError.value = '队伍状态已变化，请刷新后重试。'
    return
  }
  decision.value = value
  decisionError.value = ''
  dialogVisible.value = true
}

function openWorkHistory(teamId: string): void {
  void router.push({
    name: 'team-work-history',
    params: { teamId },
    query: {
      from: 'teacher-team-approval',
      edition_id: editionId.value,
    },
  })
}

async function refreshAfterDecision(): Promise<void> {
  if (teams.value.length === 1 && page.value > 1) {
    page.value -= 1
    await commitQuery()
    return
  }
  await load()
}

async function confirmDecision(reason: string): Promise<void> {
  const currentTeam = detail.value
  const currentVersion = currentTeam?.current_registration_version ?? null
  if (!currentTeam || currentVersion === null) {
    decisionError.value = '报名状态已更新，请关闭后刷新重试。'
    return
  }
  submitting.value = true
  decisionError.value = ''
  try {
    await approveTeamRegistration(
      currentTeam.id,
      {
        stage: 'TEACHER',
        decision: decision.value,
        reason: reason || undefined,
        version: currentVersion,
      },
      createTeamIdempotencyKey(),
    )
    dialogVisible.value = false
    drawerVisible.value = false
    decisionNotice.value = decision.value === 'APPROVE'
      ? {
          type: 'success',
          title: `“${currentTeam.team_name}”已通过教师确认`,
          description: '报名已进入管理员终审，可以继续处理下一支队伍。',
        }
      : {
          type: 'warning',
          title: `“${currentTeam.team_name}”已驳回`,
          description: '驳回原因已记录，可以继续处理下一支队伍。',
        }
    await refreshAfterDecision()
  } catch (error) {
    decisionError.value = getTeacherErrorMessage(
      error,
      '教师确认提交失败，请稍后重试。',
    )
    await load()
    if (selectedTeamId.value) await loadDetail(selectedTeamId.value)
  } finally {
    submitting.value = false
  }
}

function continueNext(): void {
  const next = nextPendingTeam.value
  if (!next) {
    decisionNotice.value = null
    return
  }
  void openReview(next)
}

function closeDrawer(): void {
  if (!submitting.value) drawerVisible.value = false
}

function beforeDrawerClose(done: () => void): void {
  if (submitting.value) return
  done()
}

watch(
  () => [
    routeText(route.query.edition_id),
    routeText(route.query.status),
    routeText(route.query.keyword),
    routeText(route.query.page),
  ].join('|'),
  () => {
    applyQueryState()
    const currentId = editionId.value
    if (!currentId) {
      lastEditionId = ''
      teams.value = []
      total.value = 0
      loaded.value = false
      editionContext.value = null
      return
    }
    if (currentId !== lastEditionId) {
      lastEditionId = currentId
      teams.value = []
      total.value = 0
      loaded.value = false
      decisionNotice.value = null
      editionContext.value = null
    }
    void load()
    if (editionContext.value?.edition_id !== currentId) {
      void loadEditionContext()
    }
  },
  { immediate: true },
)

onMounted(async () => {
  await ensureCurrentMenus()
  await loadSchools()
})
</script>

<template>
  <div class="teacher-approval-page">
    <PageHeader
      :eyebrow="pageEyebrow"
      title="报名确认"
      :subtitle="pageSubtitle"
    >
      <template v-if="editionId" #actions>
        <el-button plain @click="switchEdition">切换届次</el-button>
      </template>
    </PageHeader>

    <TeacherWorkEditionPicker
      v-if="!editionId"
      mode="approval"
      @select="enterEdition"
    />

    <WorkspaceSurface
      v-else
      class="teacher-list-card"
      aria-label="报名确认列表"
    >
      <header class="teacher-list-header">
        <div class="teacher-list-heading">
          <div class="teacher-list-heading__title">
            <h2>{{ listHeading }}</h2>
            <StatusTag
              :label="filters.status === 'PENDING_TEACHER'
                ? `待确认 ${total} 支`
                : `共 ${total} 支`"
              :tone="filters.status === 'PENDING_TEACHER' ? 'warning' : 'info'"
              effect="plain"
            />
          </div>
          <p>{{ listDescription }}</p>
        </div>

        <FilterPanel
          class="teacher-list-filter"
          embedded
          aria-label="筛选报名确认队伍"
          :loading="loading"
        >
          <div class="filter-field filter-field--status">
            <label for="teacher-approval-status">状态</label>
            <el-select
              id="teacher-approval-status"
              v-model="filters.status"
              aria-label="报名状态"
            >
              <el-option value="ALL" label="全部状态" />
              <el-option
                v-for="(label, value) in TEAM_STATUS_LABELS"
                :key="value"
                :value="value"
                :label="label"
              />
            </el-select>
          </div>
          <div class="filter-field filter-field--keyword">
            <label for="teacher-approval-keyword">队伍名称或编码</label>
            <el-input
              id="teacher-approval-keyword"
              v-model="filters.keyword"
              clearable
              placeholder="输入队伍名称或编码"
              @keyup.enter="search"
            />
          </div>
          <template #actions>
            <el-button type="primary" :loading="loading" @click="search">
              查询
            </el-button>
            <el-button @click="resetFilters">重置</el-button>
          </template>
        </FilterPanel>
      </header>

      <el-alert
        v-if="decisionNotice"
        class="decision-notice"
        :type="decisionNotice.type"
        :closable="false"
        show-icon
        :title="decisionNotice.title"
      >
        <div class="decision-notice__body">
          <span>{{ decisionNotice.description }}</span>
          <el-button
            v-if="nextPendingTeam"
            type="primary"
            plain
            @click="continueNext"
          >
            继续处理下一支
          </el-button>
        </div>
      </el-alert>

      <PageState
        v-if="loading && !loaded"
        state="loading"
        loading-text="正在加载报名确认队伍"
      />

      <PageState
        v-else-if="loadError"
        state="error"
        title="报名确认队伍暂时无法加载"
        :description="loadError"
        retry-text="重新加载"
        @retry="load"
      />

      <PageState
        v-else-if="loaded && teams.length === 0"
        state="empty"
        :title="activeFilterCount > 0
          ? '没有符合条件的队伍'
          : '当前没有待确认报名'"
        :description="activeFilterCount > 0
          ? '可以调整筛选条件，或查看全部报名状态。'
          : '学生提交报名并选择你为指导教师后，会显示在这里。'"
      >
        <template v-if="activeFilterCount > 0" #actions>
          <el-button type="primary" @click="resetFilters">重置筛选</el-button>
        </template>
        <template
          v-else-if="auth.can('team:list')"
          #actions
        >
          <el-button type="primary" @click="router.push('/teams')">
            查看指导队伍
          </el-button>
        </template>
      </PageState>

      <template v-else-if="loaded">
        <div v-loading="loading" class="desktop-results">
          <el-table
            :data="teams"
            row-key="id"
            class="teacher-table"
          >
            <el-table-column label="队伍" min-width="260">
              <template #default="{ row }">
                <div class="team-cell">
                  <strong>{{ row.team_name }}</strong>
                  <span>{{ row.team_code }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="成员" width="110">
              <template #default="{ row }">{{ row.member_count }} 人</template>
            </el-table-column>
            <el-table-column label="报名状态" width="150">
              <template #default="{ row }">
                <StatusTag
                  :label="TEAM_STATUS_LABELS[row.status as TeamStatus]"
                  :tone="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="140" align="right">
              <template #default="{ row }">
                <el-button
                  link
                  type="primary"
                  @click="openReview(row)"
                >
                  {{ row.status === 'PENDING_TEACHER' ? '审核' : '查看' }}
                </el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="mobile-results">
          <article
            v-for="row in teams"
            :key="row.id"
            class="team-card"
          >
            <div class="team-card__top">
              <div>
                <h3>{{ row.team_name }}</h3>
                <p>{{ row.team_code }} · {{ row.member_count }} 人</p>
              </div>
              <StatusTag
                :label="TEAM_STATUS_LABELS[row.status as TeamStatus]"
                :tone="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]"
              />
            </div>
            <div class="team-card__actions">
              <el-button
                :type="row.status === 'PENDING_TEACHER' ? 'primary' : 'default'"
                @click="openReview(row)"
              >
                {{ row.status === 'PENDING_TEACHER' ? '审核队伍' : '查看队伍' }}
              </el-button>
            </div>
          </article>
        </div>

        <footer class="list-footer">
          <span>共 {{ total }} 支队伍</span>
          <el-pagination
            :current-page="page"
            :page-size="PAGE_SIZE"
            :total="total"
            :pager-count="5"
            layout="prev, pager, next"
            background
            @current-change="changePage"
          />
        </footer>
      </template>
    </WorkspaceSurface>

    <el-drawer
      v-model="drawerVisible"
      class="team-review-drawer"
      size="min(680px, 94vw)"
      :with-header="false"
      destroy-on-close
      :before-close="beforeDrawerClose"
    >
      <div class="drawer-content">
        <header class="drawer-head">
          <div class="drawer-head__main">
            <p class="drawer-eyebrow">报名确认</p>
            <div class="drawer-title-row">
              <h2>{{ detail?.team_name || '队伍报名详情' }}</h2>
              <StatusTag
                v-if="detail"
                :label="TEAM_STATUS_LABELS[detail.status]"
                :tone="TEAM_STATUS_TAG_TYPES[detail.status]"
              />
            </div>
            <p v-if="editionContext" class="drawer-subtitle">
              {{ editionContext.contest_name }} · {{ editionContext.edition_name }}
            </p>
            <div
              v-if="selectedQueueIndex >= 0 && pendingQueue.length > 1"
              class="drawer-queue"
            >
              <span>待确认队伍 {{ selectedQueueIndex + 1 }} / {{ pendingQueue.length }}</span>
              <el-button
                v-if="nextPendingTeam"
                link
                type="primary"
                @click="continueNext"
              >
                下一支
              </el-button>
            </div>
          </div>
          <button
            class="drawer-close"
            type="button"
            aria-label="关闭"
            :disabled="submitting"
            @click="closeDrawer"
          >
            ×
          </button>
        </header>

        <div class="drawer-body">
          <PageState
            v-if="detailLoading"
            state="loading"
            loading-text="正在加载队伍详情"
          />

          <PageState
            v-else-if="detailError"
            state="error"
            title="队伍详情暂时无法加载"
            :description="detailError"
            retry-text="重试"
            @retry="retryDetail"
          />

          <template v-else-if="detail">
            <section class="drawer-section" aria-labelledby="teacher-facts-title">
              <h3 id="teacher-facts-title">报名信息</h3>
              <dl class="fact-grid">
                <div>
                  <dt>报名赛道</dt>
                  <dd>{{ detail.current_track_name || '暂未选择赛道' }}</dd>
                </div>
                <div>
                  <dt>指导教师</dt>
                  <dd>{{ detail.current_teacher_name || '暂未记录' }}</dd>
                </div>
                <div>
                  <dt>队伍人数</dt>
                  <dd>{{ detail.member_count }} 人</dd>
                </div>
                <div>
                  <dt>队伍编码</dt>
                  <dd>{{ detail.team_code }}</dd>
                </div>
              </dl>
            </section>

            <section class="drawer-section" aria-labelledby="teacher-members-title">
              <h3 id="teacher-members-title">队伍成员 · {{ members.length }} 人</h3>
              <div class="member-list">
                <article
                  v-for="member in members"
                  :key="member.member_id"
                  class="member-row"
                >
                  <div class="member-row__identity">
                    <strong>{{ member.member_name }}</strong>
                    <StatusTag
                      v-if="member.is_leader"
                      label="队长"
                      tone="warning"
                      effect="plain"
                    />
                  </div>
                  <span>{{ schoolName(member.school_id) }}</span>
                  <span>{{ member.student_no }}</span>
                </article>
                <p v-if="members.length === 0" class="section-empty">
                  暂无成员信息
                </p>
              </div>
            </section>
          </template>
        </div>
      </div>

      <template #footer>
        <div class="drawer-footer">
          <span class="drawer-footer__note">
            {{ canAct ? '确认后将进入管理员终审' : '当前队伍仅可查看' }}
          </span>
          <div class="drawer-footer__actions">
            <el-button
              v-if="!canAct && !canViewWorkHistory"
              :disabled="submitting"
              @click="closeDrawer"
            >
              关闭
            </el-button>
            <el-button
              v-if="canViewWorkHistory && detail"
              :disabled="submitting"
              @click="openWorkHistory(detail.id)"
            >
              查看作品版本
            </el-button>
            <el-button
              v-if="canAct"
              type="danger"
              plain
              :disabled="submitting"
              @click="openDecision('REJECT')"
            >
              驳回
            </el-button>
            <el-button
              v-if="canAct"
              type="primary"
              :disabled="submitting"
              @click="openDecision('APPROVE')"
            >
              确认通过
            </el-button>
          </div>
        </div>
      </template>
    </el-drawer>

    <ApprovalDecisionDialog
      v-if="detail"
      v-model="dialogVisible"
      stage="TEACHER"
      :decision="decision"
      :team-name="detail.team_name"
      :version="detail.current_registration_version ?? 0"
      :submitting="submitting"
      :error-message="decisionError"
      @confirm="confirmDecision"
    />
  </div>
</template>

<style scoped>
.teacher-approval-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.teacher-list-card {
  min-width: 0;
}

.teacher-list-header {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-5);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.teacher-list-heading {
  min-width: 0;
}

.teacher-list-heading__title {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.teacher-list-heading h2,
.teacher-list-heading p {
  margin: 0;
}

.teacher-list-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.teacher-list-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.teacher-list-filter {
  flex: 0 1 650px;
  min-width: 0;
}

.filter-field {
  display: grid;
  gap: var(--space-2);
  min-width: 0;
}

.filter-field label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.filter-field--status {
  width: 150px;
}

.filter-field--keyword {
  width: min(240px, 100%);
}

.filter-field :deep(.el-input__wrapper),
.filter-field :deep(.el-select__wrapper) {
  min-height: 44px;
}

.decision-notice {
  width: auto;
  margin: var(--space-4) var(--space-6) 0;
}

.decision-notice :deep(.el-alert__content) {
  width: 100%;
}

.decision-notice :deep(.el-alert__description) {
  width: 100%;
}

.decision-notice__body {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.decision-notice__body > span {
  line-height: var(--line-height-relaxed);
}

.decision-notice__body :deep(.el-button) {
  flex: 0 0 auto;
  min-height: 40px;
}

.desktop-results {
  min-width: 0;
}

.mobile-results {
  display: none;
}

.teacher-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.teacher-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.teacher-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-medium);
}

.teacher-table :deep(td.el-table__cell) {
  height: 68px;
  vertical-align: middle;
}

.team-cell {
  display: grid;
  min-width: 0;
  gap: 3px;
}

.team-cell strong {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.team-cell span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  overflow-wrap: anywhere;
}

.list-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.list-footer :deep(.el-pagination) {
  flex-wrap: wrap;
  justify-content: flex-end;
  row-gap: var(--space-2);
}

:global(.team-review-drawer .el-drawer__body) {
  padding: 0;
}

:global(.team-review-drawer .el-drawer__footer) {
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
}

.drawer-content {
  display: grid;
  min-height: 100%;
  grid-template-rows: auto 1fr;
}

.drawer-head {
  position: relative;
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6) var(--space-4);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.drawer-head__main {
  min-width: 0;
}

.drawer-eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.drawer-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  padding-right: 44px;
}

.drawer-title-row h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  font-weight: var(--font-weight-semibold);
  overflow-wrap: anywhere;
}

.drawer-subtitle {
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.drawer-queue {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: var(--space-3);
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.drawer-close {
  position: absolute;
  top: var(--space-4);
  right: var(--space-4);
  display: grid;
  width: 44px;
  height: 44px;
  place-items: center;
  border: 0;
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: transparent;
  font-size: 24px;
  line-height: 1;
  cursor: pointer;
}

.drawer-close:hover {
  background: var(--color-bg-subtle);
}

.drawer-close:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.drawer-close:disabled {
  color: var(--color-text-disabled);
  cursor: not-allowed;
}

.drawer-body {
  overflow-y: auto;
  padding: var(--space-5) var(--space-6) var(--space-6);
  background: var(--color-bg-subtle);
}

.drawer-section + .drawer-section {
  margin-top: var(--space-6);
  padding-top: var(--space-5);
  border-top: 1px solid var(--color-border);
}

.drawer-section h3 {
  margin: 0 0 var(--space-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.fact-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
  margin: 0;
}

.fact-grid div {
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.fact-grid dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.fact-grid dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.member-list {
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.member-row {
  display: grid;
  grid-template-columns: minmax(130px, 0.8fr) minmax(0, 1.3fr) minmax(100px, 0.7fr);
  align-items: center;
  gap: var(--space-3);
  min-height: 56px;
  padding: var(--space-3) var(--space-4);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.member-row + .member-row {
  border-top: 1px solid var(--color-border-light);
}

.member-row__identity {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
}

.member-row__identity strong {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.member-row > span {
  overflow-wrap: anywhere;
}

.section-empty {
  margin: 0;
  padding: var(--space-5);
  color: var(--color-text-secondary);
  text-align: center;
}

.drawer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  width: 100%;
}

.drawer-footer__note {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.drawer-footer__actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.drawer-footer__actions :deep(.el-button) {
  min-height: 44px;
  margin: 0;
}

@media (max-width: 1080px) {
  .teacher-list-header {
    align-items: stretch;
    flex-direction: column;
  }

  .teacher-list-filter {
    flex: 1 1 auto;
    width: 100%;
  }
}

@media (max-width: 820px) {
  .teacher-approval-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .teacher-list-header {
    padding: var(--space-4);
  }

  .filter-field--status,
  .filter-field--keyword {
    width: 100%;
  }

  .teacher-list-card :deep(.filter-panel__content) {
    grid-template-columns: 1fr;
  }

  .teacher-list-card :deep(.filter-panel__actions) {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }

  .teacher-list-card :deep(.filter-panel__actions .el-button) {
    width: 100%;
    margin-left: 0;
  }

  .decision-notice {
    margin-right: var(--space-4);
    margin-left: var(--space-4);
  }

  .decision-notice__body {
    align-items: flex-start;
    flex-direction: column;
  }

  .decision-notice__body :deep(.el-button) {
    width: 100%;
  }

  .desktop-results {
    display: none;
  }

  .mobile-results {
    display: grid;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .team-card {
    display: grid;
    gap: var(--space-4);
    padding: var(--space-4);
    border: 1px solid var(--color-border);
    border-radius: var(--radius-md);
    background: var(--color-bg-surface);
  }

  .team-card__top {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--space-3);
  }

  .team-card__top > div {
    min-width: 0;
  }

  .team-card h3,
  .team-card p {
    margin: 0;
  }

  .team-card h3 {
    color: var(--color-text-primary);
    font-size: var(--font-size-base);
    overflow-wrap: anywhere;
  }

  .team-card p {
    margin-top: var(--space-1);
    color: var(--color-text-secondary);
    font-size: var(--font-size-xs);
    overflow-wrap: anywhere;
  }

  .team-card__actions :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }

  .list-footer {
    align-items: stretch;
    flex-direction: column;
    padding: var(--space-4);
  }

  .list-footer :deep(.el-pagination) {
    justify-content: center;
  }

  :global(.team-review-drawer) {
    width: 100vw !important;
  }

  .drawer-head,
  .drawer-body {
    padding-right: var(--space-4);
    padding-left: var(--space-4);
  }

  .fact-grid {
    grid-template-columns: 1fr;
  }

  .member-row {
    grid-template-columns: 1fr;
    gap: var(--space-1);
    padding: var(--space-3) var(--space-4);
  }

  .drawer-footer {
    align-items: stretch;
    flex-direction: column;
  }

  .drawer-footer__actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }

  .drawer-footer__actions :deep(.el-button) {
    width: 100%;
  }
}
</style>
