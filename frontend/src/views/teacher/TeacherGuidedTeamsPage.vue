<script setup lang="ts">
/**
 * 教师指导队伍列表页。
 *
 * 按届次加载教师指导/待确认队伍，支持状态和关键字筛选、分页保护及查询参数同步；显示各项
 * 状态标签，提供进入队伍详情或审批页的快捷入口，并处理加载、空、错和重试。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import FilterPanel from '../../components/common/FilterPanel.vue'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import TeacherWorkEditionPicker from '../../components/team/TeacherWorkEditionPicker.vue'
import {
  listTeacherWorkEditions,
  listTeams,
} from '../../api/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { useAuthStore } from '../../stores/auth'
import type {
  TeacherWorkEditionItem,
  TeamPageItem,
  TeamStatus,
} from '../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../types/team'
import { getTeacherErrorMessage } from './teacherUi'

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
  status: 'ALL',
  keyword: '',
})

let listRequestSequence = 0
let lastEditionId = ''

const canViewWorkHistory = computed(() => (
  hasPermission('submission:list')
  && hasPermission('submission:view')
))

const pageEyebrow = computed(() => (
  editionContext.value
    ? `${editionContext.value.contest_name} · ${editionContext.value.edition_name}`
    : ''
))

const pageSubtitle = computed(() => (
  editionId.value
    ? '查看你指导的队伍、报名进度和作品版本。'
    : '请选择要查看的指导届次。'
))

const activeFilterCount = computed(() => {
  let count = 0
  if (filters.status !== 'ALL') count += 1
  if (filters.keyword.trim()) count += 1
  return count
})

function routeText(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function parseStatus(): TeamStatus | 'ALL' {
  const raw = routeText(route.query.status)
  return raw && raw !== 'ALL' && raw in TEAM_STATUS_LABELS
    ? raw as TeamStatus
    : 'ALL'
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
  if (filters.status !== 'ALL') query.status = filters.status
  if (filters.keyword.trim()) query.keyword = filters.keyword.trim()
  if (page.value > 1) query.page = String(page.value)
  return query
}

async function commitQuery(forceReload = false): Promise<void> {
  if (!editionId.value) return
  const target = router.resolve({
    name: 'teams',
    query: buildQuery(),
  }).fullPath
  if (target === route.fullPath) {
    if (forceReload) await load()
    return
  }
  await router.replace({
    name: 'teams',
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
      '指导队伍暂时加载失败，请稍后重试。',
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

async function search(): Promise<void> {
  page.value = 1
  await commitQuery(true)
}

async function resetFilters(): Promise<void> {
  filters.status = 'ALL'
  filters.keyword = ''
  page.value = 1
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
    name: 'teams',
    query: { edition_id: id },
  })
}

function switchEdition(): void {
  void router.push({ name: 'teams' })
}

function openTeam(teamId: string): void {
  void router.push({
    name: 'team-detail',
    params: { teamId },
  })
}

function openWorkHistory(row: TeamPageItem): void {
  void router.push({
    name: 'team-work-history',
    params: { teamId: row.id },
    query: {
      from: 'teacher-guided-teams',
      edition_id: editionId.value,
    },
  })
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
})
</script>

<template>
  <div class="teacher-teams-page">
    <PageHeader
      :eyebrow="pageEyebrow"
      title="指导队伍"
      :subtitle="pageSubtitle"
    >
      <template v-if="editionId" #actions>
        <el-button plain @click="switchEdition">切换届次</el-button>
      </template>
    </PageHeader>

    <TeacherWorkEditionPicker
      v-if="!editionId"
      mode="teams"
      @select="enterEdition"
    />

    <WorkspaceSurface
      v-else
      class="teacher-list-card"
      aria-label="指导队伍列表"
    >
      <header class="teacher-list-header">
        <div class="teacher-list-heading">
          <div class="teacher-list-heading__title">
            <h2>我的队伍</h2>
            <StatusTag :label="`共 ${total} 支`" tone="info" effect="plain" />
          </div>
          <p>查看指导队伍，进入队伍详情或作品版本。</p>
        </div>

        <FilterPanel
          class="teacher-list-filter"
          embedded
          aria-label="筛选指导队伍"
          :loading="loading"
        >
          <div class="filter-field filter-field--keyword">
            <label for="teacher-teams-keyword">队伍名称或编码</label>
            <el-input
              id="teacher-teams-keyword"
              v-model="filters.keyword"
              clearable
              placeholder="输入队伍名称或编码"
              @keyup.enter="search"
            />
          </div>
          <div class="filter-field filter-field--status">
            <label for="teacher-teams-status">报名状态</label>
            <el-select
              id="teacher-teams-status"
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
          <template #actions>
            <el-button type="primary" :loading="loading" @click="search">
              查询
            </el-button>
            <el-button @click="resetFilters">重置</el-button>
          </template>
        </FilterPanel>
      </header>

      <PageState
        v-if="loading && !loaded"
        state="loading"
        loading-text="正在加载指导队伍"
      />

      <PageState
        v-else-if="loadError"
        state="error"
        title="指导队伍暂时无法加载"
        :description="loadError"
        retry-text="重新加载"
        @retry="load"
      />

      <PageState
        v-else-if="loaded && teams.length === 0"
        state="empty"
        :title="activeFilterCount > 0
          ? '没有符合条件的队伍'
          : '当前没有指导队伍'"
        :description="activeFilterCount > 0
          ? '可以调整筛选条件，或查看全部报名状态。'
          : '你确认指导的队伍会显示在这里。'"
      >
        <template v-if="activeFilterCount > 0" #actions>
          <el-button type="primary" @click="resetFilters">重置筛选</el-button>
        </template>
        <template
          v-else-if="auth.can('team:approve')"
          #actions
        >
          <el-button type="primary" @click="router.push('/team-approvals')">
            查看待确认报名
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
            <el-table-column label="报名状态" width="160">
              <template #default="{ row }">
                <StatusTag
                  :label="TEAM_STATUS_LABELS[row.status as TeamStatus]"
                  :tone="TEAM_STATUS_TAG_TYPES[row.status as TeamStatus]"
                />
              </template>
            </el-table-column>
            <el-table-column label="操作" width="220" align="right">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button
                    link
                    type="primary"
                    @click="openTeam(row.id)"
                  >
                    查看队伍
                  </el-button>
                  <el-button
                    v-if="row.status === 'APPROVED' && canViewWorkHistory"
                    link
                    type="primary"
                    @click="openWorkHistory(row)"
                  >
                    作品版本
                  </el-button>
                </div>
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
              <el-button @click="openTeam(row.id)">查看队伍</el-button>
              <el-button
                v-if="row.status === 'APPROVED' && canViewWorkHistory"
                type="primary"
                @click="openWorkHistory(row)"
              >
                作品版本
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
  </div>
</template>

<style scoped>
.teacher-teams-page {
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

.filter-field--keyword {
  width: min(240px, 100%);
}

.filter-field--status {
  width: 160px;
}

.filter-field :deep(.el-input__wrapper),
.filter-field :deep(.el-select__wrapper) {
  min-height: 44px;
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
  .teacher-teams-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .teacher-list-header {
    padding: var(--space-4);
  }

  .filter-field--keyword,
  .filter-field--status {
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

  .team-card__actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: var(--space-2);
  }

  .team-card__actions :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }

  .team-card__actions :deep(.el-button:only-child) {
    grid-column: 1 / -1;
  }

  .list-footer {
    align-items: stretch;
    flex-direction: column;
    padding: var(--space-4);
  }

  .list-footer :deep(.el-pagination) {
    justify-content: center;
  }
}
</style>
