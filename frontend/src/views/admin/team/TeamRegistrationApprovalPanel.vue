<script setup lang="ts">
/**
 * 管理员报名审批面板。
 *
 * 支持按状态/教师/关键字筛选和分页加载待审队伍；打开详情抽屉读取队伍、成员和名额信息，
 * 调用审批弹窗执行通过/驳回并携带 version 与幂等键；包含加载、空、错、分页保护和审批后
 * 队列刷新。
 */
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import ApprovalDecisionDialog from '../../../components/team/ApprovalDecisionDialog.vue'
import FilterPanel from '../../../components/common/FilterPanel.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import {
  approveTeamRegistration,
  createTeamIdempotencyKey,
  getTeam,
  getTeamErrorMessage,
  listApprovalTeachers,
  listTeamMembers,
  listTeams,
} from '../../../api/team'
import { listSchools } from '../../../api/organization'
import type { EditionDetail } from '../../../types/contest'
import type {
  ApprovalDecision,
  AvailableTeacher,
  TeamDetail,
  TeamMember,
  TeamPageItem,
  TeamStatus,
} from '../../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../../types/team'
import type { SchoolItem } from '../../../types/organization'

const props = defineProps<{
  editionId: string
  edition: EditionDetail
}>()

const route = useRoute()
const router = useRouter()
const PAGE_SIZE = 10

interface DecisionNotice {
  title: string
  description: string
}

const teams = ref<TeamPageItem[]>([])
const teachers = ref<AvailableTeacher[]>([])
const schools = ref<SchoolItem[]>([])
const total = ref(0)
const page = ref(1)
const loading = ref(false)
const loadError = ref('')
const filters = reactive<{
  status: TeamStatus | ''
  keyword: string
  teacherId: string
}>({
  status: 'PENDING_ADMIN',
  keyword: '',
  teacherId: '',
})

const drawerVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<TeamDetail | null>(null)
const members = ref<TeamMember[]>([])
const selectedTeamId = ref('')

const dialogVisible = ref(false)
const decision = ref<ApprovalDecision>('APPROVE')
const submitting = ref(false)
const decisionError = ref('')
const decisionNotice = ref<DecisionNotice | null>(null)

const canAct = computed(() => detail.value?.status === 'PENDING_ADMIN')
const canViewWorkHistory = computed(() => detail.value?.status === 'APPROVED')
const panelTitle = computed(() => (
  filters.status === 'PENDING_ADMIN' ? '待处理报名' : '报名队伍'
))
const nextPendingTeam = computed(() => teams.value.find(
  (team) => team.id !== selectedTeamId.value && team.status === 'PENDING_ADMIN',
) ?? null)
const activeFilterCount = computed(() => {
  let count = 0
  if (filters.status !== 'PENDING_ADMIN') count += 1
  if (filters.keyword.trim()) count += 1
  if (filters.teacherId) count += 1
  return count
})
const leaderSchoolId = computed(
  () => members.value.find((member) => member.is_leader)?.school_id ?? null,
)
const leaderSchoolQuota = computed(() => {
  if (!leaderSchoolId.value) return null
  return props.edition.school_quotas.find(
    (quota) => quota.school_id === leaderSchoolId.value,
  ) ?? null
})
const quotaText = computed(() => {
  if (!leaderSchoolId.value) return '正在确认学校名额'
  if (!leaderSchoolQuota.value) return '不受学校名额限制'
  if (leaderSchoolQuota.value.max_teams === null) {
    return `不限量，已报名 ${leaderSchoolQuota.value.used_teams} 支`
  }
  return `已使用 ${leaderSchoolQuota.value.used_teams} 支，上限 ${leaderSchoolQuota.value.max_teams} 支`
})
const reviewBanner = computed<{
  type: 'success' | 'warning' | 'info' | 'error'
  title: string
  description: string
} | null>(() => {
  const value = detail.value
  if (!value) return null
  if (value.status === 'PENDING_TEACHER') {
    return {
      type: 'warning',
      title: '等待指导教师确认',
      description: '教师确认后，这支队伍会进入终审列表。',
    }
  }
  if (value.status === 'PENDING_ADMIN') {
    return {
      type: 'info',
      title: '指导教师已确认，等待终审',
      description: '请核对报名赛道、成员信息和学校名额。',
    }
  }
  if (value.status === 'REJECTED') {
    return {
      type: 'error',
      title: value.current_reject_stage === 'TEACHER'
        ? '指导教师已驳回报名'
        : '管理员已驳回报名',
      description: value.current_reject_reason || '未填写驳回原因。',
    }
  }
  if (value.status === 'APPROVED') {
    return {
      type: 'success',
      title: '报名已通过终审',
      description: '报名已生效，可以继续查看这支队伍的作品版本。',
    }
  }
  if (value.status === 'WITHDRAWN') {
    return {
      type: 'info',
      title: '报名已撤回',
      description: '队伍修改后可以重新提交报名。',
    }
  }
  return {
    type: 'info',
    title: '队伍尚未提交报名',
    description: '完成成员填写并提交后，报名会进入审核流程。',
  }
})

function safeErrorMessage(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  if (/系统内部错误|50000|系统异常/.test(message)) return fallback
  return message
}

function queryText(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

function defaultApprovalStatus(): TeamStatus | '' {
  return props.edition.status === 'DRAFT'
    || props.edition.status === 'REGISTERING'
    || props.edition.status === 'SUBMITTING'
    ? 'PENDING_ADMIN'
    : ''
}

function normalizeStatus(): TeamStatus | '' {
  const value = queryText(route.query.approval_status)
  if (!value) return defaultApprovalStatus()
  if (value === 'ALL') return ''
  if (value in TEAM_STATUS_LABELS) return value as TeamStatus
  return defaultApprovalStatus()
}

function applyQueryFilters(): void {
  filters.status = normalizeStatus()
  filters.keyword = queryText(route.query.approval_keyword)
  filters.teacherId = queryText(route.query.approval_teacher)
  const requestedPage = Number(queryText(route.query.approval_page))
  page.value = Number.isInteger(requestedPage) && requestedPage > 0
    ? requestedPage
    : 1
}

async function writeQuery(): Promise<void> {
  const query = { ...route.query }
  query.approval_status = filters.status || 'ALL'
  if (filters.keyword.trim()) {
    query.approval_keyword = filters.keyword.trim()
  } else {
    delete query.approval_keyword
  }
  if (filters.teacherId) {
    query.approval_teacher = filters.teacherId
  } else {
    delete query.approval_teacher
  }
  if (page.value > 1) {
    query.approval_page = String(page.value)
  } else {
    delete query.approval_page
  }
  await router.replace({ query })
}

async function load(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const data = await listTeams(props.editionId, {
      page: page.value,
      size: PAGE_SIZE,
      status: filters.status || undefined,
      keyword: filters.keyword.trim() || undefined,
      teacher_id: filters.teacherId || undefined,
      sort: '-created_at',
    })
    teams.value = data.items
    total.value = data.total
  } catch (error) {
    loadError.value = safeErrorMessage(
      error,
      '报名队伍暂时加载失败，请稍后重试。',
    )
  } finally {
    loading.value = false
  }
}

async function loadFilterOptions(): Promise<void> {
  const [teacherResult, schoolResult] = await Promise.allSettled([
    listApprovalTeachers(props.editionId, { page: 1, size: 50 }),
    listSchools({ page: 1, size: 100 }),
  ])
  if (teacherResult.status === 'fulfilled') {
    teachers.value = teacherResult.value.items
  }
  if (schoolResult.status === 'fulfilled') {
    schools.value = schoolResult.value.items
  }
}

async function search(): Promise<void> {
  page.value = 1
  decisionNotice.value = null
  await writeQuery()
  await load()
}

async function resetFilters(): Promise<void> {
  filters.status = defaultApprovalStatus()
  filters.keyword = ''
  filters.teacherId = ''
  await search()
}

async function reloadList(): Promise<void> {
  decisionNotice.value = null
  await load()
}

async function changePage(nextPage: number): Promise<void> {
  page.value = nextPage
  await writeQuery()
  await load()
}

function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name
    || '学校名称暂不可用'
}

async function loadDetail(teamId: string): Promise<void> {
  detailLoading.value = true
  detailError.value = ''
  try {
    const [teamData, memberData] = await Promise.all([
      getTeam(teamId),
      listTeamMembers(teamId),
    ])
    detail.value = teamData
    members.value = memberData
  } catch (error) {
    detail.value = null
    members.value = []
    detailError.value = safeErrorMessage(
      error,
      '队伍详情暂时加载失败，请稍后重试。',
    )
  } finally {
    detailLoading.value = false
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
      from: 'admin-team-approval',
      edition_id: props.editionId,
    },
  })
}

async function refreshAfterDecision(): Promise<void> {
  if (teams.value.length === 1 && page.value > 1) {
    page.value -= 1
    await writeQuery()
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
        stage: 'ADMIN',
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
          title: `“${currentTeam.team_name}”已通过终审`,
          description: '名单已更新，可以继续处理下一支队伍。',
        }
      : {
          title: `“${currentTeam.team_name}”已驳回`,
          description: '驳回原因已记录，可以继续处理下一支队伍。',
        }
    await refreshAfterDecision()
  } catch (error) {
    decisionError.value = safeErrorMessage(
      error,
      '终审提交失败，请稍后重试。',
    )
    await load()
    if (selectedTeamId.value) {
      await loadDetail(selectedTeamId.value)
    }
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

function beforeDrawerClose(done: () => void): void {
  if (submitting.value) return
  done()
}

onMounted(async () => {
  applyQueryFilters()
  await Promise.all([load(), loadFilterOptions()])
})
</script>

<template>
  <section class="approval-panel">
    <header class="panel-toolbar">
      <div>
        <h2>{{ panelTitle }}</h2>
        <p>共 {{ total }} 支队伍{{ activeFilterCount > 0 ? '符合当前条件' : '' }}</p>
      </div>
      <el-button plain :loading="loading" @click="reloadList">刷新列表</el-button>
    </header>

    <FilterPanel embedded aria-label="筛选报名队伍">
      <div class="filter-field filter-field--status">
        <label class="filter-label" for="approval-status">审核状态</label>
        <el-select
          id="approval-status"
          v-model="filters.status"
          placeholder="全部状态"
          @change="search"
        >
          <el-option value="" label="全部状态" />
          <el-option
            v-for="(label, value) in TEAM_STATUS_LABELS"
            :key="value"
            :value="value"
            :label="label"
          />
        </el-select>
      </div>
      <div class="filter-field filter-field--keyword">
        <label class="filter-label" for="approval-keyword">队伍名称或编码</label>
        <el-input
          id="approval-keyword"
          v-model="filters.keyword"
          clearable
          placeholder="输入队伍名称或编码"
          @keyup.enter="search"
        />
      </div>
      <div class="filter-field filter-field--teacher">
        <label class="filter-label" for="approval-teacher">指导教师</label>
        <el-select
          id="approval-teacher"
          v-model="filters.teacherId"
          clearable
          filterable
          placeholder="全部教师"
          @change="search"
        >
          <el-option
            v-for="teacher in teachers"
            :key="teacher.id"
            :value="teacher.id"
            :label="`${teacher.real_name} · ${teacher.school_name}`"
          />
        </el-select>
      </div>
      <template #actions>
        <el-button type="primary" :loading="loading" @click="search">查询</el-button>
        <el-button @click="resetFilters">重置</el-button>
      </template>
    </FilterPanel>

    <el-alert
      v-if="decisionNotice"
      class="decision-notice"
      type="success"
      :closable="false"
      show-icon
      :title="decisionNotice.title"
      :description="decisionNotice.description"
    >
      <el-button
        v-if="nextPendingTeam"
        type="primary"
        plain
        @click="continueNext"
      >
        继续处理下一支
      </el-button>
    </el-alert>

    <PageState
      v-if="loading && teams.length === 0"
      state="loading"
      loading-text="正在加载报名队伍"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="报名队伍暂时无法加载"
      :description="loadError"
      @retry="load"
    />

    <PageState
      v-else-if="!loading && teams.length === 0"
      state="empty"
      :title="activeFilterCount > 0 ? '没有符合条件的队伍' : '当前没有待处理报名'"
      :description="activeFilterCount > 0
        ? '可以调整筛选条件，或查看全部审核状态。'
        : '教师确认新报名后，队伍会出现在这里。'"
    >
      <template v-if="activeFilterCount > 0" #actions>
        <el-button @click="resetFilters">重置筛选</el-button>
      </template>
    </PageState>

    <template v-else>
      <div v-loading="loading" class="results-wrap">
        <div class="desktop-results">
          <el-table :data="teams" row-key="id" class="team-table">
            <el-table-column label="队伍" min-width="260">
              <template #default="{ row }">
                <div class="team-cell">
                  <strong>{{ row.team_name }}</strong>
                  <span>{{ row.team_code }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="member_count" label="人数" width="90">
              <template #default="{ row }">{{ row.member_count }} 人</template>
            </el-table-column>
            <el-table-column label="审核状态" width="144">
              <template #default="{ row }">
                <StatusTag
                  :label="TEAM_STATUS_LABELS[row.status as TeamStatus]"
                  :tone="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="190" align="right">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button
                    :type="row.status === 'PENDING_ADMIN' ? 'primary' : 'default'"
                    link
                    @click="openReview(row)"
                  >
                    {{ row.status === 'PENDING_ADMIN' ? '终审' : '查看' }}
                  </el-button>
                  <el-button
                    v-if="row.status === 'APPROVED'"
                    link
                    type="primary"
                    @click="openWorkHistory(row.id)"
                  >
                    作品版本
                  </el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="mobile-results">
          <article v-for="row in teams" :key="row.id" class="team-card">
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
                :type="row.status === 'PENDING_ADMIN' ? 'primary' : 'default'"
                @click="openReview(row)"
              >
                {{ row.status === 'PENDING_ADMIN' ? '终审' : '查看' }}
              </el-button>
              <el-button
                v-if="row.status === 'APPROVED'"
                plain
                @click="openWorkHistory(row.id)"
              >
                作品版本
              </el-button>
            </div>
          </article>
        </div>
      </div>

      <div v-if="total > PAGE_SIZE" class="pagination-wrap">
        <el-pagination
          :current-page="page"
          :page-size="PAGE_SIZE"
          :total="total"
          :pager-count="5"
          layout="total, prev, pager, next"
          background
          @current-change="changePage"
        />
      </div>
    </template>

    <el-drawer
      v-model="drawerVisible"
      title="队伍报名详情"
      size="min(760px, 94vw)"
      destroy-on-close
      :before-close="beforeDrawerClose"
      class="team-review-drawer"
    >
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
        @retry="retryDetail"
      />

      <template v-else-if="detail">
        <div class="drawer-summary">
          <div>
            <p>{{ detail.team_code }}</p>
            <h2>{{ detail.team_name }}</h2>
            <span>{{ detail.member_count }} 名成员</span>
          </div>
          <StatusTag
            :label="TEAM_STATUS_LABELS[detail.status]"
            :tone="TEAM_STATUS_TAG_TYPES[detail.status]"
          />
        </div>

        <el-alert
          v-if="reviewBanner"
          class="review-banner"
          :type="reviewBanner.type"
          :closable="false"
          show-icon
          :title="reviewBanner.title"
          :description="reviewBanner.description"
        />

        <section class="drawer-section" aria-labelledby="approval-overview-title">
          <h3 id="approval-overview-title">报名概况</h3>
          <dl class="fact-grid">
            <div>
              <dt>报名赛道</dt>
              <dd>{{ detail.current_track_name || '暂未选择赛道' }}</dd>
            </div>
            <div>
              <dt>指导教师</dt>
              <dd>{{ detail.current_teacher_name || '未确认' }}</dd>
            </div>
            <div>
              <dt>学校名额</dt>
              <dd>{{ quotaText }}</dd>
            </div>
            <div>
              <dt>当前阶段</dt>
              <dd>{{ TEAM_STATUS_LABELS[detail.status] }}</dd>
            </div>
          </dl>
        </section>

        <section class="drawer-section" aria-labelledby="approval-members-title">
          <h3 id="approval-members-title">队伍成员</h3>
          <div class="member-list">
            <article v-for="member in members" :key="member.member_id" class="member-row">
              <div class="member-row__identity">
                <strong>{{ member.member_name }}</strong>
                <StatusTag
                  v-if="member.is_leader"
                  label="队长"
                  tone="warning"
                  effect="plain"
                />
              </div>
              <span>{{ member.student_no }}</span>
              <span>{{ schoolName(member.school_id) }}</span>
            </article>
            <p v-if="members.length === 0" class="section-empty">暂无成员信息</p>
          </div>
        </section>
      </template>

      <template #footer>
        <div class="drawer-footer">
          <el-button :disabled="submitting" @click="drawerVisible = false">关闭</el-button>
          <div v-if="detail" class="drawer-footer__actions">
            <el-button
              v-if="canViewWorkHistory"
              plain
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
              通过终审
            </el-button>
          </div>
        </div>
      </template>
    </el-drawer>

    <ApprovalDecisionDialog
      v-if="detail"
      v-model="dialogVisible"
      stage="ADMIN"
      :decision="decision"
      :team-name="detail.team_name"
      :version="detail.current_registration_version ?? 0"
      :submitting="submitting"
      :error-message="decisionError"
      @confirm="confirmDecision"
    />
  </section>
</template>

<style scoped>
.approval-panel {
  display: grid;
  gap: var(--space-4);
  min-width: 0;
  padding: var(--space-5);
}

.panel-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.panel-toolbar h2,
.panel-toolbar p {
  margin: 0;
}

.panel-toolbar h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.panel-toolbar p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.panel-toolbar :deep(.el-button) {
  min-height: 44px;
}

.filter-field {
  display: grid;
  min-width: 160px;
  gap: var(--space-2);
}

.filter-field--status {
  width: 170px;
}

.filter-field--keyword {
  width: min(280px, 100%);
}

.filter-field--teacher {
  width: min(260px, 100%);
}

.filter-label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.filter-field :deep(.el-input__wrapper),
.filter-field :deep(.el-select__wrapper) {
  min-height: 44px;
}

.decision-notice {
  width: 100%;
}

.decision-notice :deep(.el-alert__content) {
  display: flex;
  flex: 1 1 auto;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.decision-notice :deep(.el-button) {
  flex: 0 0 auto;
  min-height: 40px;
}

.results-wrap {
  min-width: 0;
}

.desktop-results {
  min-width: 0;
}

.mobile-results {
  display: none;
}

.team-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.team-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.team-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-semibold);
}

.team-table :deep(td.el-table__cell) {
  height: 66px;
  vertical-align: middle;
}

.team-cell {
  display: grid;
  min-width: 0;
  gap: 3px;
}

.team-cell strong {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-semibold);
  overflow-wrap: anywhere;
}

.team-cell span {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.row-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-1);
}

.row-actions :deep(.el-button) {
  min-height: 44px;
  margin-left: 0;
}

.pagination-wrap {
  display: flex;
  justify-content: flex-end;
  padding-top: var(--space-2);
}

.drawer-summary {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.drawer-summary p,
.drawer-summary h2,
.drawer-summary span {
  margin: 0;
}

.drawer-summary p {
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.drawer-summary h2 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-xl);
  overflow-wrap: anywhere;
}

.drawer-summary span {
  display: block;
  margin-top: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.review-banner {
  margin-top: var(--space-4);
}

.drawer-section {
  margin-top: var(--space-6);
}

.drawer-section h3 {
  margin: 0 0 var(--space-3);
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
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
  background: var(--color-bg-subtle);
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
}

.member-row {
  display: grid;
  grid-template-columns: minmax(130px, 0.8fr) minmax(100px, 0.7fr) minmax(0, 1.3fr);
  align-items: center;
  gap: var(--space-3);
  min-height: 56px;
  padding: var(--space-3) var(--space-4);
  box-sizing: border-box;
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
  font-weight: var(--font-weight-semibold);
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

.drawer-footer__actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.drawer-footer :deep(.el-button) {
  min-height: 44px;
}

@media (max-width: 640px) {
  :global(.team-review-drawer) {
    width: 100vw !important;
  }
}

@media (max-width: 820px) {
  .approval-panel {
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .panel-toolbar {
    align-items: flex-start;
  }

  .panel-toolbar :deep(.el-button) {
    min-width: 0;
    padding-inline: var(--space-3);
  }

  .filter-field,
  .filter-field--status,
  .filter-field--keyword,
  .filter-field--teacher {
    width: 100%;
  }

  .approval-panel :deep(.filter-panel__content) {
    grid-template-columns: 1fr;
  }

  .approval-panel :deep(.filter-panel__actions) {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }

  .approval-panel :deep(.filter-panel__actions .el-button) {
    width: 100%;
    margin-left: 0;
  }

  .decision-notice :deep(.el-alert__content) {
    align-items: flex-start;
    flex-direction: column;
  }

  .decision-notice :deep(.el-button) {
    width: 100%;
  }

  .desktop-results {
    display: none;
  }

  .mobile-results {
    display: grid;
    gap: var(--space-3);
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
  }

  .team-card__actions {
    display: grid;
    grid-template-columns: 1fr;
    gap: var(--space-2);
  }

  .team-card__actions :deep(.el-button) {
    width: 100%;
    min-height: 44px;
    margin-left: 0;
  }

  .pagination-wrap {
    justify-content: center;
  }

  .pagination-wrap :deep(.el-pagination__total) {
    display: none;
  }

  .fact-grid {
    grid-template-columns: 1fr;
  }

  .member-row {
    grid-template-columns: 1fr;
    gap: var(--space-1);
    padding: var(--space-3);
  }

  .drawer-footer {
    align-items: stretch;
    flex-direction: column-reverse;
  }

  .drawer-footer > :deep(.el-button) {
    width: 100%;
  }

  .drawer-footer__actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }

  .drawer-footer__actions :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }

  .drawer-footer__actions :deep(.el-button:only-child) {
    grid-column: 1 / -1;
  }
}

@media (max-width: 420px) {
  .drawer-footer__actions :deep(.el-button) {
    padding-inline: var(--space-3);
  }
}
</style>
