<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createTeam, createTeamIdempotencyKey, getTeamErrorMessage, listTeams } from '../../api/team'
import PageHeader from '../../components/common/PageHeader.vue'
import EditionContextPicker from '../../components/common/EditionContextPicker.vue'
import { TEAM_STATUS_LABELS, TEAM_STATUS_TAG_TYPES } from '../../types/team'
import type { TeamPageItem, TeamStatus } from '../../types/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { useWorkspaceRole } from '../../composables/useWorkspaceRole'
const route = useRoute(); const router = useRouter(); const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const { role } = useWorkspaceRole()
const editionId = computed(() => String(route.query.edition_id ?? ''))
const pageTitle = computed(() => role.value === 'TEACHER' ? '指导队伍' : '我的参赛队伍')
const pageSubtitle = computed(() => role.value === 'TEACHER'
  ? '查看自己指导的队伍、报名进度和作品入口。'
  : '管理成员、报名状态和指导教师确认流程。')
const loading = ref(false); const creating = ref(false); const teams = ref<TeamPageItem[]>([]); const total = ref(0); const page = ref(1); const size = ref(10)
const filter = reactive<{ keyword: string; status: TeamStatus | '' }>({ keyword: '', status: '' })
const dialogVisible = ref(false); const teamName = ref(''); const idempotencyKey = ref('')
const canCreate = computed(() => hasPermission('team:create'))
async function load(): Promise<void> {
  if (!editionId.value) return
  loading.value = true
  try {
    const data = await listTeams(editionId.value, { page: page.value, size: size.value, sort: '-created_at', status: filter.status, keyword: filter.keyword.trim() || undefined })
    teams.value = data.items; total.value = data.total
  } catch (error) { ElMessage.error(getTeamErrorMessage(error, '队伍列表加载失败')) } finally { loading.value = false }
}
function openCreate(): void { teamName.value = ''; idempotencyKey.value = createTeamIdempotencyKey(); dialogVisible.value = true }
async function submitCreate(): Promise<void> {
  if (!teamName.value.trim()) { ElMessage.warning('请输入队伍名称'); return }
  creating.value = true
  try { const result = await createTeam(editionId.value, { team_name: teamName.value.trim() }, idempotencyKey.value); ElMessage.success(`队伍已创建：${result.team_code}`); dialogVisible.value = false; await router.push(`/teams/${result.id}`) }
  catch (error) { ElMessage.error(getTeamErrorMessage(error, '创建队伍失败')) } finally { creating.value = false }
}
function search(): void { page.value = 1; void load() }
function openTeam(id: string): void { void router.push(`/teams/${id}`) }
function enterEdition(id: string): void {
  void router.push({ path: '/teams', query: { edition_id: id } })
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
  if (editionId.value) await load()
})
</script>
<template>
  <div class="team-center-page">
    <PageHeader
      :title="pageTitle"
      :subtitle="pageSubtitle"
      back-label="返回届次详情"
      :show-back="Boolean(editionId)"
      @back="backToEdition"
    >
      <template #actions>
        <el-button v-if="canCreate && editionId" type="primary" @click="openCreate">创建队伍</el-button>
      </template>
    </PageHeader>
    <EditionContextPicker
      v-if="!editionId"
      :title="role === 'TEACHER' ? '选择要查看的指导届次' : '选择要查看的参赛届次'"
      :description="role === 'TEACHER'
        ? '指导队伍属于具体届次，请选择后再继续。'
        : '队伍与报名状态属于具体届次，请选择后再继续。'"
      @select="enterEdition"
    />
    <el-card v-else>
      <el-form inline class="filter-row">
        <el-form-item label="状态"><el-select v-model="filter.status" clearable placeholder="全部状态" class="status-select"><el-option v-for="(label, value) in TEAM_STATUS_LABELS" :key="value" :value="value" :label="label" /></el-select></el-form-item>
        <el-form-item label="队伍"><el-input v-model="filter.keyword" clearable placeholder="队伍名称或编码" @keyup.enter="search" /></el-form-item>
        <el-form-item><el-button type="primary" @click="search">查询</el-button></el-form-item>
      </el-form>
      <el-table v-loading="loading" :data="teams" border row-key="id" class="team-table">
        <el-table-column prop="team_name" label="队伍名称" min-width="220" /><el-table-column prop="team_code" label="队伍编码" width="150"><template #default="{ row }"><code>{{ row.team_code }}</code></template></el-table-column>
        <el-table-column prop="member_count" label="人数" width="80" /><el-table-column label="状态" width="130"><template #default="{ row }"><el-tag :type="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]" effect="plain">{{ TEAM_STATUS_LABELS[row.status as TeamStatus] }}</el-tag></template></el-table-column>
        <el-table-column label="操作" width="100"><template #default="{ row }"><el-button link type="primary" @click="openTeam(row.id)">查看</el-button></template></el-table-column>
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
            <el-button link type="primary" @click="openTeam(team.id)">查看队伍</el-button>
          </div>
        </article>
      </div>
      <el-empty v-else-if="!loading" description="当前筛选下没有队伍" :image-size="72" />
      <div class="pagination"><el-pagination v-model:current-page="page" v-model:page-size="size" :total="total" :page-sizes="[10, 20, 50]" layout="total, sizes, prev, pager, next" background @current-change="load" @size-change="search" /></div>
    </el-card>
    <el-dialog v-model="dialogVisible" title="创建队伍" width="min(480px, 92vw)" destroy-on-close>
      <el-form label-position="top"><el-form-item label="队伍名称" required><el-input v-model="teamName" maxlength="64" show-word-limit placeholder="请输入队伍名称" /></el-form-item></el-form>
      <template #footer><el-button @click="dialogVisible = false">取消</el-button><el-button type="primary" :loading="creating" @click="submitCreate">创建队伍</el-button></template>
    </el-dialog>
  </div>
</template>
<style scoped>
.team-center-page { display: grid; gap: 16px; width: min(1120px, 100%); margin: 0 auto; padding: clamp(24px, 4vw, 44px) var(--space-4) 80px; }
.filter-row { margin-bottom: 4px; }.status-select { width: 150px; }.pagination { display: flex; justify-content: flex-end; margin-top: 18px; } code { color: #47665c; font-family: Consolas, monospace; }
.team-mobile-list { display: none; }
@media (max-width: 720px) {
  .filter-row { display: grid; }
  .filter-row :deep(.el-form-item) { display: grid; margin-right: 0; }
  .filter-row :deep(.el-form-item__content),
  .filter-row :deep(.el-input),
  .filter-row :deep(.el-select),
  .status-select { width: 100%; }
  .team-table { display: none; }
  .team-mobile-list { display: grid; }
  .team-mobile-item { display: grid; gap: var(--space-3); padding: var(--space-4) 0; border-bottom: 1px solid var(--color-border); }
  .team-mobile-item__heading,
  .team-mobile-item__footer { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
  .team-mobile-item__heading > div { display: grid; min-width: 0; gap: 2px; }
  .team-mobile-item__heading strong { overflow-wrap: anywhere; color: var(--color-text-primary); }
  .team-mobile-item__heading span,
  .team-mobile-item__footer > span { color: var(--color-text-muted); font-size: var(--font-size-xs); }
  .team-mobile-item :deep(.el-button.is-link) { min-height: 44px; padding: 0; }
  .pagination { justify-content: flex-start; }
  .pagination :deep(.el-pagination) { flex-wrap: wrap; justify-content: flex-start; row-gap: var(--space-2); }
  .pagination :deep(.el-pagination__sizes) { display: none; }
}
</style>
