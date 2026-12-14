<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import ApprovalDecisionDialog from '../../../components/team/ApprovalDecisionDialog.vue'
import RegistrationWorkspaceHeader from '../../../components/team/RegistrationWorkspaceHeader.vue'
import { approveTeamRegistration, createTeamIdempotencyKey, getTeam, getTeamErrorMessage, listApprovalTeachers, listTeamMembers, listTeams } from '../../../api/team'
import { getContest, getContestEdition, getContestErrorMessage } from '../../../api/contest'
import { listSchools } from '../../../api/organization'
import type { ApprovalDecision, AvailableTeacher, TeamDetail, TeamMember, TeamPageItem, TeamStatus } from '../../../types/team'
import { TEAM_STATUS_LABELS, TEAM_STATUS_TAG_TYPES } from '../../../types/team'
import { EDITION_STATUS_LABELS } from '../../../types/contest'
import type { EditionDetail } from '../../../types/contest'
import type { SchoolItem } from '../../../types/organization'
const route = useRoute(); const router = useRouter()
const editionId = computed(() => String(route.query.edition_id ?? ''))
const loading = ref(false); const teams = ref<TeamPageItem[]>([]); const total = ref(0); const page = ref(1); const size = ref(10); const filters = reactive<{ keyword: string; teacher_id: string; status: TeamStatus | '' }>({ keyword: '', teacher_id: '', status: 'PENDING_ADMIN' }); const edition = ref<EditionDetail | null>(null)
const teachers = ref<AvailableTeacher[]>([])
const schools = ref<SchoolItem[]>([])
const drawerVisible = ref(false); const detailLoading = ref(false); const detail = ref<TeamDetail | null>(null); const members = ref<TeamMember[]>([])
const contestName = ref('')
const dialogVisible = ref(false); const decision = ref<ApprovalDecision>('APPROVE'); const submitting = ref(false); const canAct = computed(() => detail.value?.status === 'PENDING_ADMIN')
const canViewWorkHistory = computed(() => Boolean(detail.value?.status === 'APPROVED' && detail.value.current_registration_status === 'APPROVED'))
const statusSummary = computed(
  () => filters.status ? TEAM_STATUS_LABELS[filters.status] : '全部队伍',
)
const leaderSchoolId = computed(() => members.value.find((member) => member.is_leader)?.school_id ?? null)
const leaderSchoolQuota = computed(() => {
  if (!edition.value || !leaderSchoolId.value) return null
  return edition.value.school_quotas.find((quota) => quota.school_id === leaderSchoolId.value) ?? null
})
const quotaText = computed(() => {
  if (!edition.value) return '名额信息加载中'
  if (!leaderSchoolQuota.value) return '未配置（不限量）'
  if (leaderSchoolQuota.value.max_teams === null) return `不限量（已占用 ${leaderSchoolQuota.value.used_teams}）`
  return `${leaderSchoolQuota.value.used_teams} / ${leaderSchoolQuota.value.max_teams}（已用 / 上限）`
})
const reviewBanner = computed((): { type: 'success' | 'warning' | 'info' | 'error'; title: string; description: string } | null => {
  const d = detail.value
  if (!d) return null
  switch (d.status) {
    case 'PENDING_TEACHER':
      return { type: 'warning', title: '等待指导教师确认', description: '当前报名轮次尚未获得指导教师确认，确认后进入管理员终审。' }
    case 'PENDING_ADMIN':
      return { type: 'info', title: '教师已确认，等待管理员终审', description: '指导教师已确认报名，请复核报名赛道、成员快照与学校名额后完成终审。' }
    case 'REJECTED':
      return {
        type: 'error',
        title: d.current_reject_stage === 'TEACHER' ? '指导教师已驳回报名' : '管理员已驳回报名',
        description: d.current_reject_reason || '未填写驳回原因',
      }
    case 'APPROVED':
      return { type: 'success', title: '报名已通过终审', description: '成员已冻结，报名流程完成。' }
    case 'WITHDRAWN':
      return { type: 'info', title: '报名已撤回', description: '队长已撤回当前报名轮次，可修改后重新提交。' }
    default:
      return { type: 'info', title: '队伍尚未提交报名', description: '完成成员填写后由队长提交报名。' }
  }
})
async function load(): Promise<void> { if (!editionId.value) return; loading.value = true; try { const data = await listTeams(editionId.value, { page: page.value, size: size.value, status: filters.status || undefined, keyword: filters.keyword.trim() || undefined, teacher_id: filters.teacher_id.trim() || undefined, sort: '-created_at' }); teams.value = data.items; total.value = data.total } catch (error) { ElMessage.error(getTeamErrorMessage(error, '报名队伍加载失败')) } finally { loading.value = false } }
async function loadEdition(): Promise<void> {
  if (!editionId.value) return
  try {
    const editionData = await getContestEdition(editionId.value)
    const contestData = await getContest(editionData.contest_id)
    edition.value = editionData
    contestName.value = contestData.contest_name
  }
  catch (error) { ElMessage.error(getContestErrorMessage(error, '届次名额信息加载失败')) }
}
async function loadTeachers(): Promise<void> {
  if (!editionId.value) return
  try {
    const data = await listApprovalTeachers(editionId.value, { page: 1, size: 50 })
    teachers.value = data.items
  } catch (error) { ElMessage.error(getContestErrorMessage(error, '教师选项加载失败')) }
}
async function loadSchools(): Promise<void> {
  try { schools.value = (await listSchools({ page: 1, size: 100 })).items }
  catch { /* Keep the team details usable if the school directory is unavailable. */ }
}
function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name || `学校 ${schoolId}`
}
async function openReview(row: TeamPageItem): Promise<void> { drawerVisible.value = true; detailLoading.value = true; detail.value = null; members.value = []; try { const [team, memberList] = await Promise.all([getTeam(row.id), listTeamMembers(row.id)]); detail.value = team; members.value = memberList } catch (error) { ElMessage.error(getTeamErrorMessage(error, '队伍详情加载失败')); drawerVisible.value = false } finally { detailLoading.value = false } }
async function reloadDetail(): Promise<void> { if (!detail.value) return; const currentId = detail.value.id; try { const [team, memberList] = await Promise.all([getTeam(currentId), listTeamMembers(currentId)]); detail.value = team; members.value = memberList } catch (error) { ElMessage.error(getTeamErrorMessage(error, '队伍详情刷新失败')); drawerVisible.value = false } }
function openDecision(value: ApprovalDecision): void { if (!canAct.value) { ElMessage.warning('队伍状态已变化，请刷新后重试'); return } decision.value = value; dialogVisible.value = true }
function openWorkHistory(teamId: string): void { if (!editionId.value) { ElMessage.warning('缺少届次参数'); return } void router.push({ name: 'team-work-history', params: { teamId }, query: { from: 'admin-team-approval', edition_id: editionId.value } }) }
async function confirmDecision(reason: string): Promise<void> { if (!detail.value || detail.value.current_registration_version === null) { ElMessage.warning('当前报名轮次版本缺失，请刷新'); return } submitting.value = true; try { await approveTeamRegistration(detail.value.id, { stage: 'ADMIN', decision: decision.value, reason: reason || undefined, version: detail.value.current_registration_version }, createTeamIdempotencyKey()); ElMessage.success(decision.value === 'APPROVE' ? '终审已通过，可切换状态查看' : '报名已驳回，可切换状态查看'); dialogVisible.value = false; drawerVisible.value = false; await load() } catch (error) { ElMessage.error(getTeamErrorMessage(error, '管理员终审失败')); await load(); await reloadDetail() } finally { submitting.value = false } }
function search(): void { page.value = 1; void load() }
onMounted(() => { void Promise.all([load(), loadEdition(), loadTeachers(), loadSchools()]) })
</script>
<template>
  <div class="admin-team-page">
    <RegistrationWorkspaceHeader
      :contest-name="contestName || '报名与队伍'"
      :edition-name="edition?.edition_name || '报名终审'"
      :year="edition?.year"
      :status-label="edition ? EDITION_STATUS_LABELS[edition.status] : ''"
      :status-tone="edition ? 'success' : 'info'"
      back-label="返回报名与队伍"
      @back="router.push('/admin/team-registration')"
    >
      <el-tag effect="plain">{{ total }} 支 · {{ statusSummary }}</el-tag>
    </RegistrationWorkspaceHeader>
    <div class="workspace-section-heading">
      <div>
        <h2>报名终审</h2>
        <p>复核教师已确认的队伍、成员快照与学校名额。</p>
      </div>
    </div>
    <el-alert v-if="!editionId" type="warning" :closable="false" show-icon title="缺少届次参数" description="请携带 edition_id 进入管理员终审页。" />
    <el-card v-else>
      <el-form inline class="filters"><el-form-item label="状态"><el-select v-model="filters.status" class="status-filter" @change="search"><el-option value="" label="全部状态" /><el-option v-for="(label, value) in TEAM_STATUS_LABELS" :key="value" :value="value" :label="label" /></el-select></el-form-item><el-form-item label="队伍"><el-input v-model="filters.keyword" clearable placeholder="队伍名称或编码" @keyup.enter="search" /></el-form-item><el-form-item label="指导教师"><el-select v-model="filters.teacher_id" clearable filterable placeholder="按教师筛选" @change="search"><el-option v-for="teacher in teachers" :key="teacher.id" :value="teacher.id" :label="`${teacher.real_name} · ${teacher.school_name}`" /></el-select></el-form-item><el-form-item><el-button type="primary" @click="search">查询</el-button></el-form-item></el-form>
      <el-table v-loading="loading" :data="teams" border row-key="id"><el-table-column prop="team_name" label="队伍名称" min-width="220" /><el-table-column prop="team_code" label="队伍编码" width="150" /><el-table-column prop="member_count" label="人数" width="80" /><el-table-column label="状态" width="130"><template #default="{ row }"><el-tag :type="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]" effect="plain">{{ TEAM_STATUS_LABELS[row.status as TeamStatus] }}</el-tag></template></el-table-column><el-table-column label="操作" width="200"><template #default="{ row }"><div class="row-actions"><el-button link type="primary" @click="openReview(row)">{{ row.status === 'PENDING_ADMIN' ? '终审' : '查看' }}</el-button><el-button v-if="row.status === 'APPROVED'" link type="primary" @click="openWorkHistory(row.id)">作品版本</el-button></div></template></el-table-column></el-table>
      <div class="pagination"><el-pagination v-model:current-page="page" v-model:page-size="size" :total="total" layout="total, prev, pager, next" background @current-change="load" /></div>
    </el-card>
    <el-drawer v-model="drawerVisible" title="管理员终审" size="min(760px, 94vw)" destroy-on-close><div v-loading="detailLoading" class="drawer-body"><template v-if="detail"><div class="team-summary"><div><h2>{{ detail.team_name }}</h2><p>{{ detail.team_code }} · {{ detail.member_count }} 人</p></div><el-tag :type="TEAM_STATUS_TAG_TYPES[detail.status]">{{ TEAM_STATUS_LABELS[detail.status] }}</el-tag></div><el-alert v-if="reviewBanner" :type="reviewBanner.type" :closable="false" show-icon :title="reviewBanner.title" :description="reviewBanner.description" /><p class="action-note">{{ detail.can_register ? '当前满足提交新报名轮次的条件' : '当前状态不可再次提交报名操作' }}</p><el-descriptions :column="2" border class="facts"><el-descriptions-item label="报名赛道">{{ detail.current_track_name || '未记录' }}</el-descriptions-item><el-descriptions-item label="指导教师">{{ detail.current_teacher_name || '未确认' }}</el-descriptions-item><el-descriptions-item label="轮次版本">{{ detail.current_registration_version }}</el-descriptions-item><el-descriptions-item label="教师申请">{{ detail.current_teacher_application_status || '无' }}</el-descriptions-item><el-descriptions-item label="队长学校名额">{{ quotaText }}</el-descriptions-item></el-descriptions><el-table :data="members" border class="member-table"><el-table-column prop="member_name" label="姓名" /><el-table-column label="学校"><template #default="{ row }">{{ schoolName(row.school_id) }}</template></el-table-column><el-table-column prop="student_no" label="学号" /><el-table-column label="身份" width="90"><template #default="{ row }"><el-tag v-if="row.is_leader" type="warning">队长</el-tag><span v-else>队员</span></template></el-table-column></el-table><div v-if="canAct || canViewWorkHistory" class="drawer-actions"><el-button v-if="canViewWorkHistory" plain @click="openWorkHistory(detail.id)">查看作品版本</el-button><el-button v-if="canAct" type="danger" plain @click="openDecision('REJECT')">驳回</el-button><el-button v-if="canAct" type="primary" @click="openDecision('APPROVE')">通过终审</el-button></div></template></div></el-drawer>
    <ApprovalDecisionDialog v-if="detail" v-model="dialogVisible" stage="ADMIN" :decision="decision" :team-name="detail.team_name" :version="detail.current_registration_version ?? 0" :submitting="submitting" @confirm="confirmDecision" />
  </div>
</template>
<style scoped>
.admin-team-page { display: grid; gap: 16px; padding: 18px; }.hero-card { display: flex; align-items: center; justify-content: space-between; gap: 24px; padding: 28px 30px; border-radius: 18px 18px 18px 5px; color: #f0f5f1; background: radial-gradient(circle at 90% 10%, rgba(216,186,112,.34), transparent 16rem), linear-gradient(135deg, #143b31, #275b4b); }.hero-card h1 { margin: 7px 0 8px; font-family: inherit; font-variant-numeric: tabular-nums; font-size: 32px; font-weight: 600; }.hero-card p { margin: 0; color: rgba(240,245,241,.72); }.hero-actions { display: flex; flex-wrap: wrap; align-items: center; justify-content: flex-end; gap: 10px; }.eyebrow { color: #d8ba70; font-size: 11px; font-weight: 700; letter-spacing: .16em; }.filters { margin-bottom: 4px; }.pagination { display: flex; justify-content: flex-end; margin-top: 18px; }.facts, .member-table { margin-top: 16px; }.team-summary { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 16px; }.team-summary h2 { margin: 0 0 5px; }.team-summary p { margin: 0; color: #74877f; }.action-note { margin: 8px 0 0; color: #74877f; font-size: 12px; }.drawer-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 22px; }.row-actions { display: flex; flex-wrap: wrap; align-items: center; gap: 4px; }.row-actions :deep(.el-button) { min-height: 44px; }
.status-filter { width: 170px; }
.workspace-section-heading { display: flex; align-items: flex-end; justify-content: space-between; gap: 16px; }
.workspace-section-heading h2 { margin: 0; color: var(--color-text-primary); font-size: var(--font-size-lg); }
.workspace-section-heading p { margin: 4px 0 0; color: var(--color-text-secondary); font-size: var(--font-size-sm); }
</style>
