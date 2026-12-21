<script setup lang="ts">
/**
 * 学生队伍详情页。
 *
 * 读取队伍、成员、学校、届次与竞赛信息，维护队名和成员草稿；支持保存队伍、移除成员、
 * 提交/撤回报名，并在离开前提示未保存变更。所有写操作携带 version 与幂等键，提交期间
 * 防重复提交，并按状态和权限控制可执行动作。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import MemberEditor from '../../components/team/MemberEditor.vue'
import RegistrationSubmitPanel from '../../components/team/RegistrationSubmitPanel.vue'
import RegistrationTimeline from '../../components/team/RegistrationTimeline.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import { getContest, getContestEdition } from '../../api/contest'
import { listSchools } from '../../api/organization'
import {
  createTeamIdempotencyKey,
  getTeam,
  getTeamErrorMessage,
  listTeamMembers,
  removeTeamMember,
  submitTeamRegistration,
  updateTeam,
  withdrawTeamRegistration,
} from '../../api/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import type { ContestDetail, EditionDetail } from '../../types/contest'
import type { SchoolItem } from '../../types/organization'
import type {
  TeamDetail,
  TeamMember,
  TeamMemberInput,
} from '../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
  editableTeamStatuses,
} from '../../types/team'

const props = defineProps<{
  teamId: string
}>()

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const detail = ref<TeamDetail | null>(null)
const members = ref<TeamMember[]>([])
const memberDraft = ref<TeamMemberInput[]>([])
const schools = ref<SchoolItem[]>([])
const edition = ref<EditionDetail | null>(null)
const contest = ref<ContestDetail | null>(null)
const teamName = ref('')
const teamNameError = ref('')
const saveError = ref('')
const submitError = ref('')
const actionError = ref('')
const saving = ref(false)
const submitting = ref(false)
const withdrawing = ref(false)
const memberEditorRef = ref<{ validate: () => boolean }>()
let requestSequence = 0

const canEdit = computed(() => Boolean(
  detail.value
  && editableTeamStatuses.includes(detail.value.status)
  && hasPermission('team:update'),
))
const canSubmit = computed(() => Boolean(
  detail.value?.can_register
  && canEdit.value
  && hasPermission('team:registration:submit'),
))
const canWithdraw = computed(() => Boolean(
  detail.value
  && ['PENDING_TEACHER', 'PENDING_ADMIN'].includes(detail.value.status)
  && detail.value.current_registration_version !== null
  && hasPermission('team:registration:submit'),
))
const canOpenWork = computed(() => Boolean(
  detail.value?.status === 'APPROVED'
  && detail.value.current_registration_status === 'APPROVED'
  && hasPermission('submission:create'),
))
const registrationOpen = computed(() => Boolean(edition.value?.registration_open))
const maxNormalMembers = computed(() => (
  Math.max(0, (edition.value?.max_team_size ?? 5) - 1)
))
const pageEyebrow = computed(() => {
  if (!edition.value) return ''
  return contest.value?.contest_name
    ? `${contest.value.contest_name} · ${edition.value.edition_name}`
    : edition.value.edition_name
})
const pageSubtitle = computed(() => (
  detail.value
    ? `${detail.value.team_code} · ${detail.value.member_count} 名成员`
    : ''
))
const returnToEdition = computed(() => (
  routeText(route.query.from) === 'edition'
  && Boolean(routeText(route.query.edition_id) || detail.value?.edition_id)
))
const backLabel = computed(() => (
  returnToEdition.value ? '返回本届队伍' : '返回我的队伍'
))
const originalMemberSnapshot = computed(() => JSON.stringify(
  members.value
    .filter((member) => !member.is_leader)
    .map((member) => normalizeMember({
      member_id: member.member_id,
      member_name: member.member_name,
      school_id: member.school_id,
      student_no: member.student_no,
    })),
))
const currentMemberSnapshot = computed(() => JSON.stringify(
  memberDraft.value.map(normalizeMember),
))
const dirty = computed(() => Boolean(
  canEdit.value
  && detail.value
  && (
    teamName.value.trim() !== detail.value.team_name
    || originalMemberSnapshot.value !== currentMemberSnapshot.value
  ),
))

function safeError(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  return /系统内部错误|50000|系统异常/.test(message) ? fallback : message
}

function routeText(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function normalizeMember(member: TeamMemberInput): TeamMemberInput {
  return {
    member_id: member.member_id ?? '',
    member_name: member.member_name.trim(),
    school_id: member.school_id.trim(),
    student_no: member.student_no.trim().toUpperCase(),
  }
}

function memberInputFrom(member: TeamMember): TeamMemberInput {
  return {
    member_id: member.member_id,
    member_name: member.member_name,
    school_id: member.school_id,
    student_no: member.student_no,
  }
}

async function loadSchools(): Promise<void> {
  try {
    schools.value = (await listSchools({ page: 1, size: 100 })).items
  } catch {
    schools.value = []
  }
}

async function loadAll(initial = false): Promise<void> {
  if (!props.teamId) return
  const sequence = ++requestSequence
  loading.value = true
  if (initial) {
    loaded.value = false
    loadError.value = ''
  }
  try {
    const teamData = await getTeam(props.teamId)
    const [memberData, editionData] = await Promise.all([
      listTeamMembers(props.teamId),
      getContestEdition(teamData.edition_id),
    ])
    let contestData: ContestDetail | null = null
    try {
      contestData = await getContest(editionData.contest_id)
    } catch {
      contestData = null
    }
    if (sequence !== requestSequence) return
    detail.value = teamData
    members.value = memberData
    edition.value = editionData
    contest.value = contestData
    teamName.value = teamData.team_name
    teamNameError.value = ''
    saveError.value = ''
    submitError.value = ''
    actionError.value = ''
    memberDraft.value = memberData
      .filter((member) => !member.is_leader)
      .map(memberInputFrom)
    loaded.value = true
  } catch (error) {
    if (sequence !== requestSequence) return
    if (initial || !detail.value) {
      detail.value = null
      members.value = []
      edition.value = null
      loadError.value = safeError(
        error,
        '队伍详情暂时加载失败，请稍后重试。',
      )
    } else {
      actionError.value = safeError(
        error,
        '队伍最新状态刷新失败，请稍后重试。',
      )
    }
    loaded.value = true
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

async function saveTeam(): Promise<void> {
  if (!detail.value || !canEdit.value || saving.value) return
  saveError.value = ''
  teamNameError.value = ''
  const name = teamName.value.trim()
  if (!name) {
    teamNameError.value = '请输入队伍名称'
    return
  }
  if (!memberEditorRef.value?.validate()) return
  saving.value = true
  try {
    await updateTeam(
      detail.value.id,
      {
        team_name: name,
        version: detail.value.version,
        members: memberDraft.value.map(normalizeMember),
      },
      createTeamIdempotencyKey(),
    )
    ElMessage.success('队伍资料已保存')
    await loadAll()
  } catch (error) {
    saveError.value = safeError(error, '保存队伍资料失败，请稍后重试。')
  } finally {
    saving.value = false
  }
}

async function removeMember(memberId: string): Promise<void> {
  if (!detail.value || saving.value) return
  try {
    await ElMessageBox.confirm(
      '确认将这名普通队员移出队伍？',
      '移出成员',
      {
        type: 'warning',
        confirmButtonText: '移出',
        cancelButtonText: '取消',
      },
    )
  } catch {
    return
  }
  saving.value = true
  saveError.value = ''
  try {
    await removeTeamMember(
      detail.value.id,
      memberId,
      detail.value.version,
      createTeamIdempotencyKey(),
    )
    ElMessage.success('成员已移出')
    await loadAll()
  } catch (error) {
    saveError.value = safeError(error, '移出成员失败，请稍后重试。')
  } finally {
    saving.value = false
  }
}

async function submitRegistration(payload: {
  teacherId: string
  trackId: string | null
  remark: string
}): Promise<void> {
  if (!detail.value || !canSubmit.value || submitting.value) return
  submitting.value = true
  submitError.value = ''
  try {
    await submitTeamRegistration(
      detail.value.id,
      {
        version: detail.value.version,
        teacher_id: payload.teacherId,
        track_id: payload.trackId,
        remark: payload.remark || undefined,
      },
      createTeamIdempotencyKey(),
    )
    ElMessage.closeAll()
    ElMessage.success('报名已提交，等待指导教师确认')
    await loadAll()
    await scrollToPageTop()
  } catch (error) {
    submitError.value = safeError(error, '提交报名失败，请稍后重试。')
  } finally {
    submitting.value = false
  }
}

async function withdraw(): Promise<void> {
  if (
    !detail.value
    || !canWithdraw.value
    || detail.value.current_registration_version === null
    || withdrawing.value
  ) return
  try {
    await ElMessageBox.confirm(
      '撤回后需要修改队伍资料并重新提交，确认继续？',
      '撤回报名',
      {
        type: 'warning',
        confirmButtonText: '撤回报名',
        cancelButtonText: '取消',
      },
    )
  } catch {
    return
  }
  withdrawing.value = true
  actionError.value = ''
  try {
    await withdrawTeamRegistration(
      detail.value.id,
      detail.value.current_registration_version,
      createTeamIdempotencyKey(),
    )
    ElMessage.closeAll()
    ElMessage.success('报名已撤回')
    await loadAll()
    await scrollToPageTop()
  } catch (error) {
    actionError.value = safeError(error, '撤回报名失败，请稍后重试。')
  } finally {
    withdrawing.value = false
  }
}

function handleMembersUpdate(value: TeamMemberInput[]): void {
  memberDraft.value = value
  saveError.value = ''
}

async function scrollToPageTop(): Promise<void> {
  await nextTick()
  window.scrollTo({ top: 0, left: 0, behavior: 'auto' })
}

function openWork(): void {
  if (!detail.value) return
  void router.push({
    name: 'team-work',
    params: { teamId: detail.value.id },
    query: returnToEdition.value
      ? {
          from: 'edition',
          edition_id: routeText(route.query.edition_id) || detail.value.edition_id,
        }
      : { from: 'teams' },
  })
}

function backToTeams(): void {
  if (returnToEdition.value) {
    const editionId = routeText(route.query.edition_id) || detail.value?.edition_id
    if (editionId) {
      void router.push({
        name: 'teams',
        query: { edition_id: editionId },
      })
      return
    }
  }
  void router.push({ name: 'teams' })
}

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

onBeforeRouteLeave(async () => {
  if (saving.value || submitting.value || withdrawing.value) {
    ElMessage.warning('当前操作正在进行中，请稍候')
    return false
  }
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      '当前队伍资料有未保存修改，离开后这些修改会丢失。是否继续？',
      '离开队伍详情',
      {
        type: 'warning',
        confirmButtonText: '仍然离开',
        cancelButtonText: '继续编辑',
      },
    )
    return true
  } catch {
    return false
  }
})

watch(() => props.teamId, () => {
  detail.value = null
  members.value = []
  edition.value = null
  contest.value = null
  void loadAll(true)
})

onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  await ensureCurrentMenus()
  await Promise.all([loadAll(true), loadSchools()])
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
})
</script>

<template>
  <div class="student-team-detail-page">
    <PageHeader
      :eyebrow="pageEyebrow"
      :title="detail?.team_name || '队伍详情'"
      :subtitle="pageSubtitle"
    >
      <StatusTag
        v-if="detail"
        :label="TEAM_STATUS_LABELS[detail.status]"
        :tone="TEAM_STATUS_TAG_TYPES[detail.status]"
        effect="plain"
      />
      <template v-if="detail" #actions>
        <el-button
          v-if="canOpenWork"
          type="primary"
          @click="openWork"
        >
          作品工作区
        </el-button>
        <el-button
          v-if="canWithdraw"
          type="danger"
          plain
          :loading="withdrawing"
          @click="withdraw"
        >
          撤回报名
        </el-button>
        <el-button plain @click="backToTeams">{{ backLabel }}</el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading && !detail"
      state="loading"
      loading-text="正在加载队伍详情"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="队伍详情暂时无法加载"
      :description="loadError"
      retry-text="重新加载"
      @retry="loadAll(true)"
    />

    <PageState
      v-else-if="loaded && !detail"
      state="empty"
      title="未找到队伍"
      description="队伍可能已不存在，或当前账号无权查看。"
    >
      <template #actions>
        <el-button @click="backToTeams">{{ backLabel }}</el-button>
      </template>
    </PageState>

    <template v-else-if="detail">
      <el-alert
        v-if="actionError"
        type="error"
        :closable="false"
        show-icon
        :title="actionError"
      />

      <RegistrationTimeline
        :detail="detail"
        :registration-open="registrationOpen"
      />

      <WorkspaceSurface class="team-info-card">
        <section v-if="canEdit" class="detail-section">
          <div class="section-heading">
            <div>
              <h2>队伍资料</h2>
              <p>修改队名或成员后，请点击保存资料。</p>
            </div>
            <el-button
              type="primary"
              :loading="saving"
              @click="saveTeam"
            >
              保存资料
            </el-button>
          </div>

          <el-alert
            v-if="saveError"
            class="inline-alert"
            type="error"
            :closable="false"
            show-icon
            :title="saveError"
          />

          <el-form
            class="team-name-form"
            label-position="top"
            @submit.prevent="saveTeam"
          >
            <el-form-item
              label="队伍名称"
              required
              :error="teamNameError"
            >
              <el-input
                v-model="teamName"
                maxlength="64"
                show-word-limit
                placeholder="请输入队伍名称"
                :disabled="saving"
                @input="teamNameError = ''; saveError = ''"
              />
            </el-form-item>
          </el-form>

          <MemberEditor
            ref="memberEditorRef"
            :members="members"
            :schools="schools"
            :disabled="saving"
            :max-normal-members="maxNormalMembers"
            @update:members="handleMembersUpdate"
            @remove="removeMember"
          />
        </section>

        <template v-else>
          <section class="detail-section">
            <div class="section-heading">
              <h2>报名信息</h2>
            </div>
            <dl class="info-grid">
              <div>
                <dt>报名赛道</dt>
                <dd>{{ detail.current_track_name || '暂未选择赛道' }}</dd>
              </div>
              <div>
                <dt>指导教师</dt>
                <dd>{{ detail.current_teacher_name || '未确认' }}</dd>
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
          <section class="detail-section">
            <MemberEditor
              :members="members"
              :schools="schools"
              disabled
              :max-normal-members="maxNormalMembers"
            />
          </section>
        </template>
      </WorkspaceSurface>

      <RegistrationSubmitPanel
        v-if="canEdit && registrationOpen"
        :edition-id="detail.edition_id"
        :initial-teacher-id="detail.current_teacher_id"
        :initial-track-id="detail.current_track_id"
        :can-submit="canSubmit"
        :can-register="detail.can_register"
        :register-state="detail.register_state"
        :register-reason="detail.register_reason"
        :registration-open="registrationOpen"
        :submitting="submitting"
        :submit-error="submitError"
        :has-unsaved-team-changes="dirty"
        @submit="submitRegistration"
      />
    </template>
  </div>
</template>

<style scoped>
.student-team-detail-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.team-info-card {
  min-width: 0;
}

.detail-section {
  padding: var(--space-5) var(--space-6);
}

.detail-section + .detail-section {
  border-top: 1px solid var(--color-border);
}

.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-4);
}

.section-heading h2,
.section-heading p {
  margin: 0;
}

.section-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.section-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.inline-alert {
  margin-bottom: var(--space-4);
}

.team-name-form {
  margin-bottom: var(--space-2);
}

.info-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4) var(--space-8);
  margin: 0;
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

@media (max-width: 720px) {
  .student-team-detail-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .detail-section {
    padding: var(--space-4);
  }

  .section-heading {
    align-items: stretch;
    flex-direction: column;
  }

  .section-heading :deep(.el-button) {
    width: 100%;
  }

  .info-grid {
    grid-template-columns: 1fr;
    gap: var(--space-3);
  }
}
</style>
