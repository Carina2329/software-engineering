<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { createTeam, createTeamIdempotencyKey, getTeamErrorMessage, listTeams } from '../../api/team'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import { TEAM_STATUS_LABELS, TEAM_STATUS_TAG_TYPES } from '../../types/team'
import type { TeamPageItem, TeamStatus } from '../../types/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
const route = useRoute(); const router = useRouter(); const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const editionId = computed(() => String(route.query.edition_id ?? ''))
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
function backToEdition(): void {
  if (editionId.value) void router.push(`/contests/${editionId.value}`)
}
onMounted(async () => { await ensureCurrentMenus(); await load() })
</script>
<template>
  <div class="team-center-page">
    <PageHeader
      title="我的参赛队伍"
      subtitle="管理成员、报名状态和指导教师确认流程。"
      back-label="返回届次详情"
      :show-back="Boolean(editionId)"
      @back="backToEdition"
    >
      <template #actions>
        <el-button v-if="canCreate && editionId" type="primary" @click="openCreate">创建队伍</el-button>
      </template>
    </PageHeader>
    <PageState
      v-if="!editionId"
      state="empty"
      title="请先选择竞赛届次"
      description="队伍与作品属于具体届次。请从竞赛中心进入一个届次后继续。"
    >
      <template #actions>
        <el-button type="primary" @click="router.push('/contests')">选择竞赛</el-button>
      </template>
    </PageState>
    <el-card v-else>
      <el-form inline class="filter-row">
        <el-form-item label="状态"><el-select v-model="filter.status" clearable placeholder="全部状态" class="status-select"><el-option v-for="(label, value) in TEAM_STATUS_LABELS" :key="value" :value="value" :label="label" /></el-select></el-form-item>
        <el-form-item label="队伍"><el-input v-model="filter.keyword" clearable placeholder="队伍名称或编码" @keyup.enter="search" /></el-form-item>
        <el-form-item><el-button type="primary" @click="search">查询</el-button></el-form-item>
      </el-form>
      <el-table v-loading="loading" :data="teams" border row-key="id">
        <el-table-column prop="team_name" label="队伍名称" min-width="220" /><el-table-column prop="team_code" label="队伍编码" width="150"><template #default="{ row }"><code>{{ row.team_code }}</code></template></el-table-column>
        <el-table-column prop="member_count" label="人数" width="80" /><el-table-column label="状态" width="130"><template #default="{ row }"><el-tag :type="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]" effect="plain">{{ TEAM_STATUS_LABELS[row.status as TeamStatus] }}</el-tag></template></el-table-column>
        <el-table-column label="操作" width="100"><template #default="{ row }"><el-button link type="primary" @click="openTeam(row.id)">查看</el-button></template></el-table-column>
      </el-table>
      <div class="pagination"><el-pagination v-model:current-page="page" v-model:page-size="size" :total="total" :page-sizes="[10, 20, 50]" layout="total, sizes, prev, pager, next" background @current-change="load" @size-change="search" /></div>
    </el-card>
    <el-dialog v-model="dialogVisible" title="创建队伍" width="480px" destroy-on-close>
      <el-form label-position="top"><el-form-item label="队伍名称" required><el-input v-model="teamName" maxlength="64" show-word-limit placeholder="请输入队伍名称" /></el-form-item></el-form>
      <template #footer><el-button @click="dialogVisible = false">取消</el-button><el-button type="primary" :loading="creating" @click="submitCreate">创建 DRAFT 队伍</el-button></template>
    </el-dialog>
  </div>
</template>
<style scoped>
.team-center-page { display: grid; gap: 16px; width: min(1120px, 100%); margin: 0 auto; padding: clamp(24px, 4vw, 44px) var(--space-4) 80px; }
.filter-row { margin-bottom: 4px; }.status-select { width: 150px; }.pagination { display: flex; justify-content: flex-end; margin-top: 18px; } code { color: #47665c; font-family: Consolas, monospace; }
</style>
