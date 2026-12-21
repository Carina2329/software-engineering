<script setup lang="ts">
/**
 * 教师队伍详情页。
 *
 * 读取队伍、成员、学校和教师工作台届次上下文，展示队伍状态、成员名单与可执行操作；
 * 根据队伍状态决定是否进入作品历史或审批页，并处理加载、无数据与错误重试。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import {
  getTeam,
  listTeamMembers,
  listTeacherWorkEditions,
} from '../../api/team'
import { listSchools } from '../../api/organization'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import type { SchoolItem } from '../../types/organization'
import type {
  TeacherWorkEditionItem,
  TeamDetail,
  TeamMember,
} from '../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../types/team'
import { getTeacherErrorMessage } from './teacherUi'

interface StatusNotice {
  type: 'success' | 'info' | 'warning' | 'error'
  title: string
  actionLabel?: string
}

const props = defineProps<{
  teamId: string
}>()

const router = useRouter()
const { hasPermission } = useCurrentMenus()

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const detail = ref<TeamDetail | null>(null)
const members = ref<TeamMember[]>([])
const schools = ref<SchoolItem[]>([])
const editionContext = ref<TeacherWorkEditionItem | null>(null)
let requestSequence = 0

const pageEyebrow = computed(() => (
  editionContext.value
    ? `${editionContext.value.contest_name} · ${editionContext.value.edition_name}`
    : ''
))

const canViewWorkHistory = computed(() => Boolean(
  detail.value?.status === 'APPROVED'
  && detail.value.current_registration_status === 'APPROVED'
  && hasPermission('submission:list')
  && hasPermission('submission:view'),
))

const statusNotice = computed<StatusNotice | null>(() => {
  const team = detail.value
  if (!team) return null
  if (team.status === 'PENDING_TEACHER') {
    return {
      type: 'warning',
      title: '该报名正在等待你确认。',
      actionLabel: '去确认报名',
    }
  }
  if (team.status === 'PENDING_ADMIN') {
    return {
      type: 'info',
      title: '你已确认指导，报名正在等待管理员终审。',
    }
  }
  if (team.status === 'APPROVED') {
    return {
      type: 'success',
      title: '成员和指导教师信息已冻结，无需再次操作。',
    }
  }
  if (team.status === 'REJECTED') {
    return {
      type: 'error',
      title: `报名已驳回：${team.current_reject_reason || '未填写驳回原因。'}`,
    }
  }
  if (team.status === 'WITHDRAWN') {
    return {
      type: 'warning',
      title: '队伍已撤回报名。',
    }
  }
  return {
    type: 'info',
    title: '队伍尚未提交报名。',
  }
})

function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name
    || '学校名称暂不可用'
}

async function loadSchools(): Promise<void> {
  try {
    schools.value = (await listSchools({ page: 1, size: 100 })).items
  } catch {
    schools.value = []
  }
}

async function load(): Promise<void> {
  if (!props.teamId) return
  const sequence = ++requestSequence
  loading.value = true
  loadError.value = ''
  try {
    const [teamData, memberData] = await Promise.all([
      getTeam(props.teamId),
      listTeamMembers(props.teamId),
    ])
    if (sequence !== requestSequence) return
    detail.value = teamData
    members.value = memberData
    loaded.value = true
    void loadEditionContext(teamData.edition_id)
  } catch (error) {
    if (sequence !== requestSequence) return
    detail.value = null
    members.value = []
    loadError.value = getTeacherErrorMessage(
      error,
      '队伍详情暂时加载失败，请稍后重试。',
    )
    loaded.value = true
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

async function loadEditionContext(editionId: string): Promise<void> {
  try {
    const result = await listTeacherWorkEditions()
    if (detail.value?.edition_id !== editionId) return
    editionContext.value = result.items.find(
      (item) => item.edition_id === editionId,
    ) ?? null
  } catch {
    editionContext.value = null
  }
}

function openWorkHistory(): void {
  if (!detail.value) return
  void router.push({
    name: 'team-work-history',
    params: { teamId: detail.value.id },
    query: {
      from: 'teacher-team-detail',
      edition_id: detail.value.edition_id,
    },
  })
}

function goToApproval(): void {
  if (!detail.value) return
  void router.push({
    name: 'team-approvals',
    query: { edition_id: detail.value.edition_id },
  })
}

function backToTeams(): void {
  void router.push({
    name: 'teams',
    query: detail.value
      ? { edition_id: detail.value.edition_id }
      : undefined,
  })
}

watch(
  () => props.teamId,
  () => {
    editionContext.value = null
    void load()
  },
  { immediate: true },
)

onMounted(loadSchools)
</script>

<template>
  <div class="teacher-team-detail-page">
    <PageHeader
      :eyebrow="pageEyebrow"
      :title="detail?.team_name || '队伍详情'"
      :subtitle="detail
        ? `${detail.team_code} · ${detail.member_count} 名成员`
        : ''"
    >
      <StatusTag
        v-if="detail"
        :label="TEAM_STATUS_LABELS[detail.status]"
        :tone="TEAM_STATUS_TAG_TYPES[detail.status]"
        effect="plain"
      />
      <template v-if="detail" #actions>
        <el-button
          v-if="canViewWorkHistory"
          type="primary"
          @click="openWorkHistory"
        >
          查看作品版本
        </el-button>
        <el-button plain @click="backToTeams">返回队伍列表</el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading && !loaded"
      state="loading"
      loading-text="正在加载队伍详情"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="队伍详情暂时无法加载"
      :description="loadError"
      retry-text="重新加载"
      @retry="load"
    />

    <PageState
      v-else-if="loaded && !detail"
      state="empty"
      title="未找到队伍"
      description="队伍可能已不存在，或当前账号无权查看。"
    >
      <template #actions>
        <el-button @click="backToTeams">返回队伍列表</el-button>
      </template>
    </PageState>

    <template v-else-if="detail">
      <el-alert
        v-if="statusNotice"
        class="status-notice"
        :type="statusNotice.type"
        :closable="false"
        show-icon
        :title="statusNotice.title"
      >
        <el-button
          v-if="statusNotice.actionLabel"
          link
          type="primary"
          @click="goToApproval"
        >
          {{ statusNotice.actionLabel }}
        </el-button>
      </el-alert>

      <WorkspaceSurface class="detail-card" aria-label="队伍只读详情">
        <section class="detail-section" aria-labelledby="teacher-team-info-title">
          <div class="detail-section__heading">
            <h2 id="teacher-team-info-title">报名信息</h2>
          </div>
          <dl class="info-grid">
            <div>
              <dt>报名赛道</dt>
              <dd>{{ detail.current_track_name || '暂未选择赛道' }}</dd>
            </div>
            <div>
              <dt>指导教师</dt>
              <dd>{{ detail.current_teacher_name || '暂未记录' }}</dd>
            </div>
            <div>
              <dt>队伍编码</dt>
              <dd>{{ detail.team_code }}</dd>
            </div>
            <div>
              <dt>队伍人数</dt>
              <dd>{{ detail.member_count }} 人</dd>
            </div>
          </dl>
        </section>

        <section class="detail-section" aria-labelledby="teacher-team-members-title">
          <div class="detail-section__heading">
            <h2 id="teacher-team-members-title">队伍成员</h2>
            <span>{{ members.length }} 人</span>
          </div>

          <el-table
            :data="members"
            row-key="member_id"
            class="member-table"
          >
            <el-table-column label="姓名" min-width="160">
              <template #default="{ row }">
                <div class="member-name">
                  <strong>{{ row.member_name }}</strong>
                  <StatusTag
                    v-if="row.is_leader"
                    label="队长"
                    tone="warning"
                    effect="plain"
                  />
                </div>
              </template>
            </el-table-column>
            <el-table-column label="学校" min-width="220">
              <template #default="{ row }">
                {{ schoolName(row.school_id) }}
              </template>
            </el-table-column>
            <el-table-column label="学号" min-width="150">
              <template #default="{ row }">{{ row.student_no }}</template>
            </el-table-column>
            <el-table-column label="身份" width="96">
              <template #default="{ row }">
                {{ row.is_leader ? '队长' : '队员' }}
              </template>
            </el-table-column>
          </el-table>

          <div class="member-mobile-list">
            <article
              v-for="member in members"
              :key="member.member_id"
              class="member-mobile-row"
            >
              <div class="member-mobile-row__top">
                <strong>{{ member.member_name }}</strong>
                <StatusTag
                  :label="member.is_leader ? '队长' : '队员'"
                  :tone="member.is_leader ? 'warning' : 'info'"
                  effect="plain"
                />
              </div>
              <p>{{ schoolName(member.school_id) }}</p>
              <p>{{ member.student_no }}</p>
            </article>
            <p v-if="members.length === 0" class="member-empty">
              暂无成员信息
            </p>
          </div>
        </section>
      </WorkspaceSurface>
    </template>
  </div>
</template>

<style scoped>
.teacher-team-detail-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.status-notice {
  width: 100%;
}

.status-notice :deep(.el-alert__content) {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.detail-card {
  min-width: 0;
}

.detail-section {
  padding: var(--space-5) var(--space-6);
}

.detail-section + .detail-section {
  border-top: 1px solid var(--color-border);
}

.detail-section__heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  margin-bottom: var(--space-4);
}

.detail-section__heading h2,
.detail-section__heading span {
  margin: 0;
}

.detail-section__heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.detail-section__heading span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4) var(--space-8);
  margin: 0;
}

.info-grid > div {
  min-width: 0;
}

.info-grid dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.info-grid dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.member-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.member-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.member-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-medium);
}

.member-table :deep(td.el-table__cell) {
  height: 64px;
  vertical-align: middle;
}

.member-name {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.member-name strong {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.member-mobile-list {
  display: none;
}

.member-empty {
  margin: 0;
  padding: var(--space-5);
  color: var(--color-text-secondary);
  text-align: center;
}

@media (max-width: 720px) {
  .teacher-team-detail-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .detail-section {
    padding: var(--space-4);
  }

  .info-grid {
    grid-template-columns: 1fr;
    gap: var(--space-3);
  }

  .member-table {
    display: none;
  }

  .member-mobile-list {
    display: grid;
    gap: var(--space-3);
  }

  .member-mobile-row {
    display: grid;
    gap: var(--space-2);
    padding: var(--space-3);
    border: 1px solid var(--color-border);
    border-radius: var(--radius-md);
    background: var(--color-bg-subtle);
  }

  .member-mobile-row__top {
    display: flex;
    align-items: center;
    justify-content: space-between;
    gap: var(--space-3);
  }

  .member-mobile-row__top strong {
    color: var(--color-text-primary);
    font-weight: var(--font-weight-medium);
    overflow-wrap: anywhere;
  }

  .member-mobile-row p {
    margin: 0;
    color: var(--color-text-secondary);
    font-size: var(--font-size-sm);
    overflow-wrap: anywhere;
  }
}
</style>
