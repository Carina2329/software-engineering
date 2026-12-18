<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import ApprovalDecisionDialog from '../../components/team/ApprovalDecisionDialog.vue'
import EditionContextPicker from '../../components/common/EditionContextPicker.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import { approveTeamRegistration, createTeamIdempotencyKey, getTeam, getTeamErrorMessage, listTeamMembers, listTeams } from '../../api/team'
import { listSchools } from '../../api/organization'
import type { ApprovalDecision, ApprovalStage, TeamDetail, TeamMember, TeamPageItem, TeamStatus } from '../../types/team'
import type { SchoolItem } from '../../types/organization'
import {
  TEACHER_APPLICATION_STATUS_LABELS,
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../types/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
const route = useRoute(); const router = useRouter(); const { ensureCurrentMenus } = useCurrentMenus()
const editionId = computed(() => String(route.query.edition_id ?? ''))
const loading = ref(false); const teams = ref<TeamPageItem[]>([]); const total = ref(0); const page = ref(1); const size = ref(10); const filter = reactive<{ keyword: string; status: TeamStatus | '' }>({ keyword: '', status: 'PENDING_TEACHER' })
const drawerVisible = ref(false); const detailLoading = ref(false); const detail = ref<TeamDetail | null>(null); const members = ref<TeamMember[]>([])
const schools = ref<SchoolItem[]>([])
const dialogVisible = ref(false); const decision = ref<ApprovalDecision>('APPROVE'); const submitting = ref(false); const canAct = computed(() => detail.value?.status === 'PENDING_TEACHER')
const statusSummary = computed(
  () => filter.status ? TEAM_STATUS_LABELS[filter.status] : '全部队伍',
)
const teacherApplicationLabel = computed(() => {
  const status = detail.value?.current_teacher_application_status
  return status ? TEACHER_APPLICATION_STATUS_LABELS[status] : '无'
})
const approvalStageLabel = computed(() => {
  const stage = detail.value?.current_reject_stage as ApprovalStage | null | undefined
  if (stage === 'TEACHER') return '教师确认'
  if (stage === 'ADMIN') return '管理员终审'
  return '无'
})
const registrationRoundLabel = computed(() => (
  detail.value?.current_registration_version === null
    || detail.value?.current_registration_version === undefined
    ? '尚未提交'
    : `第 ${detail.value.current_registration_version} 次`
))
async function load(): Promise<void> { if (!editionId.value) return; loading.value = true; try { const data = await listTeams(editionId.value, { page: page.value, size: size.value, status: filter.status || undefined, keyword: filter.keyword.trim() || undefined, sort: '-created_at' }); teams.value = data.items; total.value = data.total } catch (error) { ElMessage.error(getTeamErrorMessage(error, '报名队伍加载失败')) } finally { loading.value = false } }
async function openReview(row: TeamPageItem): Promise<void> { drawerVisible.value = true; detailLoading.value = true; detail.value = null; members.value = []; try { const [team, memberList] = await Promise.all([getTeam(row.id), listTeamMembers(row.id)]); detail.value = team; members.value = memberList } catch (error) { ElMessage.error(getTeamErrorMessage(error, '队伍详情加载失败')); drawerVisible.value = false } finally { detailLoading.value = false } }
async function reloadDetail(): Promise<void> { if (!detail.value) return; const currentId = detail.value.id; try { const [team, memberList] = await Promise.all([getTeam(currentId), listTeamMembers(currentId)]); detail.value = team; members.value = memberList } catch (error) { ElMessage.error(getTeamErrorMessage(error, '队伍详情刷新失败')); drawerVisible.value = false } }
async function loadSchools(): Promise<void> {
  try { schools.value = (await listSchools({ page: 1, size: 100 })).items }
  catch { /* Keep the review details usable without the school directory. */ }
}
function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name || `学校 ${schoolId}`
}
function openDecision(value: ApprovalDecision): void { if (!canAct.value) { ElMessage.warning('队伍状态已变化，请刷新后重试'); return } decision.value = value; dialogVisible.value = true }
async function confirmDecision(reason: string): Promise<void> { if (!detail.value || detail.value.current_registration_version === null) { ElMessage.warning('当前报名轮次版本缺失，请刷新'); return } submitting.value = true; try { await approveTeamRegistration(detail.value.id, { stage: 'TEACHER', decision: decision.value, reason: reason || undefined, version: detail.value.current_registration_version }, createTeamIdempotencyKey()); ElMessage.success(decision.value === 'APPROVE' ? '已确认通过，可切换状态查看' : '已驳回报名，可切换状态查看'); dialogVisible.value = false; drawerVisible.value = false; await load() } catch (error) { ElMessage.error(getTeamErrorMessage(error, '教师确认失败')); await load(); await reloadDetail() } finally { submitting.value = false } }
function search(): void { page.value = 1; void load() }
function enterEdition(id: string): void {
  void router.push({ path: '/team-approvals', query: { edition_id: id } })
}
function backToEdition(): void {
  if (editionId.value) void router.push(`/contests/${editionId.value}`)
}
watch(editionId, (id) => {
  if (id) {
    page.value = 1
    void load()
  } else {
    teams.value = []
    total.value = 0
  }
})
onMounted(async () => {
  await ensureCurrentMenus()
  await Promise.all([
    editionId.value ? load() : Promise.resolve(),
    loadSchools(),
  ])
})
</script>
<template>
  <div class="teacher-page">
    <PageHeader
      title="报名确认"
      subtitle="查看成员信息后确认通过，或填写原因驳回。"
    >
      <template #actions>
        <el-tag v-if="editionId" effect="plain">{{ total }} 支 · {{ statusSummary }}</el-tag>
        <el-button v-if="editionId" plain @click="backToEdition">
          返回届次详情
        </el-button>
      </template>
    </PageHeader>
    <EditionContextPicker
      v-if="!editionId"
      title="选择要确认报名的届次"
      description="报名确认属于具体届次，请选择后再继续。"
      @select="enterEdition"
    />
    <el-card v-else>
      <el-form inline class="filters"><el-form-item label="状态"><el-select v-model="filter.status" class="status-filter" @change="search"><el-option value="" label="全部状态" /><el-option v-for="(label, value) in TEAM_STATUS_LABELS" :key="value" :value="value" :label="label" /></el-select></el-form-item><el-form-item label="队伍"><el-input v-model="filter.keyword" clearable placeholder="队伍名称或编码" @keyup.enter="search" /></el-form-item><el-form-item><el-button type="primary" @click="search">查询</el-button></el-form-item></el-form>
      <el-table v-loading="loading" :data="teams" border row-key="id" class="team-table">
        <el-table-column prop="team_name" label="队伍名称" min-width="220" />
        <el-table-column prop="team_code" label="队伍编码" width="150" />
        <el-table-column prop="member_count" label="人数" width="80" />
        <el-table-column label="状态" width="130">
          <template #default="{ row }">
            <el-tag :type="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]" effect="plain">
              {{ TEAM_STATUS_LABELS[row.status as TeamStatus] }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="操作" width="120">
          <template #default="{ row }">
            <el-button link type="primary" @click="openReview(row)">
              {{ row.status === 'PENDING_TEACHER' ? '审核队伍' : '查看' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <div v-if="teams.length" class="team-mobile-list">
        <article v-for="team in teams" :key="team.id" class="team-mobile-item">
          <div class="team-mobile-item__heading">
            <div>
              <strong>{{ team.team_name }}</strong>
              <span>{{ team.team_code }}</span>
            </div>
            <el-tag :type="TEAM_STATUS_TAG_TYPES[team.status]" effect="plain">
              {{ TEAM_STATUS_LABELS[team.status] }}
            </el-tag>
          </div>
          <div class="team-mobile-item__footer">
            <span>{{ team.member_count }} 人</span>
            <el-button link type="primary" @click="openReview(team)">
              {{ team.status === 'PENDING_TEACHER' ? '审核队伍' : '查看' }}
            </el-button>
          </div>
        </article>
      </div>
      <div class="pagination"><el-pagination v-model:current-page="page" v-model:page-size="size" :total="total" layout="total, prev, pager, next" background @current-change="load" /></div>
    </el-card>
    <el-drawer
      v-model="drawerVisible"
      title="队伍审核详情"
      size="min(720px, 92vw)"
      destroy-on-close
    >
      <div v-loading="detailLoading" class="drawer-body">
        <template v-if="detail">
          <div class="team-summary">
            <div>
              <h2>{{ detail.team_name }}</h2>
              <p>{{ detail.team_code }} · {{ detail.member_count }} 人</p>
            </div>
            <el-tag :type="TEAM_STATUS_TAG_TYPES[detail.status]">
              {{ TEAM_STATUS_LABELS[detail.status] }}
            </el-tag>
          </div>
          <el-descriptions :column="2" border>
            <el-descriptions-item label="指导教师">
              {{ detail.current_teacher_name || '待确认' }}
            </el-descriptions-item>
            <el-descriptions-item label="教师申请">
              {{ teacherApplicationLabel }}
            </el-descriptions-item>
            <el-descriptions-item label="报名轮次">
              {{ registrationRoundLabel }}
            </el-descriptions-item>
            <el-descriptions-item label="驳回阶段">
              {{ approvalStageLabel }}
            </el-descriptions-item>
          </el-descriptions>
          <el-table :data="members" border class="member-table member-table--desktop">
            <el-table-column prop="member_name" label="姓名" />
            <el-table-column label="学校">
              <template #default="{ row }">{{ schoolName(row.school_id) }}</template>
            </el-table-column>
            <el-table-column prop="student_no" label="学号" />
            <el-table-column label="身份" width="90">
              <template #default="{ row }">
                <el-tag v-if="row.is_leader" type="warning">队长</el-tag>
                <span v-else>队员</span>
              </template>
            </el-table-column>
          </el-table>
          <div class="drawer-mobile-members">
            <article v-for="member in members" :key="member.member_id" class="drawer-mobile-member">
              <div>
                <strong>{{ member.member_name }}</strong>
                <el-tag v-if="member.is_leader" type="warning">队长</el-tag>
                <el-tag v-else type="info">队员</el-tag>
              </div>
              <p>{{ schoolName(member.school_id) }} · {{ member.student_no }}</p>
            </article>
          </div>
          <div v-if="canAct" class="drawer-actions">
            <el-button type="danger" plain @click="openDecision('REJECT')">驳回</el-button>
            <el-button type="primary" @click="openDecision('APPROVE')">确认通过</el-button>
          </div>
        </template>
      </div>
    </el-drawer>
    <ApprovalDecisionDialog v-if="detail" v-model="dialogVisible" stage="TEACHER" :decision="decision" :team-name="detail.team_name" :version="detail.current_registration_version ?? 0" :submitting="submitting" @confirm="confirmDecision" />
  </div>
</template>
<style scoped>
.teacher-page { display: grid; gap: 16px; width: min(1120px, 100%); margin: 0 auto; padding: clamp(24px, 4vw, 44px) var(--space-4) 80px; }.filters { margin-bottom: 4px; }.status-filter { width: 170px; }.pagination { display: flex; justify-content: flex-end; margin-top: 18px; }.drawer-body { min-height: 300px; }.team-summary { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 16px; }.team-summary h2 { margin: 0 0 5px; }.team-summary p { margin: 0; color: #74877f; }.member-table { margin-top: 16px; }.drawer-actions { display: flex; justify-content: flex-end; gap: 10px; margin-top: 22px; }
.team-mobile-list,
.drawer-mobile-members { display: none; }
@media (max-width: 720px) {
  .filters { display: grid; }
  .filters :deep(.el-form-item) { display: grid; margin-right: 0; }
  .filters :deep(.el-form-item__content),
  .filters :deep(.el-input),
  .filters :deep(.el-select),
  .status-filter { width: 100%; }
  .team-table,
  .member-table--desktop { display: none; }
  .team-mobile-list,
  .drawer-mobile-members { display: grid; }
  .team-mobile-item { display: grid; gap: var(--space-3); padding: var(--space-4) 0; border-bottom: 1px solid var(--color-border); }
  .team-mobile-item__heading,
  .team-mobile-item__footer { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
  .team-mobile-item__heading > div { display: grid; min-width: 0; gap: 2px; }
  .team-mobile-item__heading strong { overflow-wrap: anywhere; }
  .team-mobile-item__heading span,
  .team-mobile-item__footer > span { color: var(--color-text-muted); font-size: var(--font-size-xs); }
  .team-mobile-item :deep(.el-button.is-link) { min-height: 44px; padding: 0; }
  .drawer-mobile-members { gap: var(--space-3); margin-top: var(--space-4); }
  .drawer-mobile-member { display: grid; gap: var(--space-2); padding: var(--space-3); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-subtle); }
  .drawer-mobile-member > div { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
  .drawer-mobile-member p { margin: 0; color: var(--color-text-secondary); font-size: var(--font-size-sm); overflow-wrap: anywhere; }
  .drawer-actions :deep(.el-button) { flex: 1 1 0; min-height: 44px; margin-left: 0; }
}
</style>
