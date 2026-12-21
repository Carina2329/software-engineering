<script setup lang="ts">
/**
 * 学生队伍中心。
 *
 * 展示当前学生作为队长的全部队伍和届次内队伍，支持按权限创建队伍并携带幂等键提交；
 * 管理加载/空/错重试状态、创建弹窗校验、防重复提交及查询参数导航。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import { getContest, getContestEdition } from '../../api/contest'
import {
  createTeam,
  createTeamIdempotencyKey,
  getTeamErrorMessage,
  listStudentTeams,
  listTeams,
} from '../../api/team'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import type { ContestDetail, EditionDetail } from '../../types/contest'
import type {
  StudentTeamItem,
  TeamPageItem,
  TeamStatus,
} from '../../types/team'
import {
  TEAM_STATUS_LABELS,
  TEAM_STATUS_TAG_TYPES,
} from '../../types/team'

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()

const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const allTeams = ref<StudentTeamItem[]>([])
const editionTeams = ref<TeamPageItem[]>([])
const edition = ref<EditionDetail | null>(null)
const contest = ref<ContestDetail | null>(null)
const dialogVisible = ref(false)
const creating = ref(false)
const teamName = ref('')
const teamNameError = ref('')
const idempotencyKey = ref('')
let requestSequence = 0

const editionId = computed(() => routeText(route.query.edition_id))
const canCreate = computed(() => hasPermission('team:create'))
const pageTitle = computed(() => (
  editionId.value ? '我在本届的队伍' : '我的参赛队伍'
))
const pageEyebrow = computed(() => {
  if (!editionId.value || !edition.value) return ''
  const contestName = contest.value?.contest_name
  return contestName
    ? `${contestName} · ${edition.value.edition_name}`
    : edition.value.edition_name
})
const pageSubtitle = computed(() => (
  editionId.value
    ? '查看本届次中的队伍和报名进度。'
    : '查看你在各届次中的队伍和报名进度。'
))

function routeText(value: unknown): string {
  if (Array.isArray(value)) return String(value[0] ?? '')
  return typeof value === 'string' ? value : ''
}

function safeError(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  return /系统内部错误|50000|系统异常/.test(message) ? fallback : message
}

function teamActionLabel(status: TeamStatus): string {
  if (status === 'DRAFT') return '继续完善报名'
  if (status === 'REJECTED' || status === 'WITHDRAWN') return '修改并重新提交'
  if (status === 'APPROVED') return '查看队伍'
  return '查看进度'
}

function openTeam(teamId: string): void {
  void router.push(teamDetailRoute(teamId))
}

function teamDetailRoute(teamId: string) {
  return editionId.value
    ? {
        name: 'team-detail' as const,
        params: { teamId },
        query: { from: 'edition', edition_id: editionId.value },
      }
    : {
        name: 'team-detail' as const,
        params: { teamId },
        query: { from: 'teams' },
      }
}

function backToEdition(): void {
  if (editionId.value) void router.push(`/contests/${editionId.value}`)
}

function openCreate(): void {
  teamName.value = ''
  teamNameError.value = ''
  idempotencyKey.value = createTeamIdempotencyKey()
  dialogVisible.value = true
}

async function submitCreate(): Promise<void> {
  if (creating.value) return
  const name = teamName.value.trim()
  if (!name) {
    teamNameError.value = '请输入队伍名称'
    return
  }
  if (!editionId.value) return
  creating.value = true
  teamNameError.value = ''
  try {
    const result = await createTeam(
      editionId.value,
      { team_name: name },
      idempotencyKey.value,
    )
    dialogVisible.value = false
    await router.push(teamDetailRoute(result.id))
  } catch (error) {
    teamNameError.value = safeError(error, '创建队伍失败，请稍后重试。')
  } finally {
    creating.value = false
  }
}

async function load(): Promise<void> {
  const sequence = ++requestSequence
  loading.value = true
  loaded.value = false
  loadError.value = ''
  allTeams.value = []
  editionTeams.value = []
  edition.value = null
  contest.value = null
  try {
    if (!editionId.value) {
      const result = await listStudentTeams()
      if (sequence !== requestSequence) return
      allTeams.value = result.items
      loaded.value = true
      return
    }

    const [editionData, teamData] = await Promise.all([
      getContestEdition(editionId.value),
      listTeams(editionId.value, {
        page: 1,
        size: 100,
        sort: '-created_at',
      }),
    ])
    if (sequence !== requestSequence) return
    edition.value = editionData
    editionTeams.value = teamData.items
    try {
      contest.value = await getContest(editionData.contest_id)
    } catch {
      contest.value = null
    }
    if (sequence !== requestSequence) return
    loaded.value = true
  } catch (error) {
    if (sequence !== requestSequence) return
    loadError.value = safeError(
      error,
      '队伍信息暂时加载失败，请稍后重试。',
    )
    loaded.value = true
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

watch(editionId, () => {
  dialogVisible.value = false
  void load()
})

onMounted(async () => {
  await ensureCurrentMenus()
  await load()
})
</script>

<template>
  <div class="student-team-page">
    <PageHeader
      :eyebrow="pageEyebrow"
      :title="pageTitle"
      :subtitle="pageSubtitle"
    >
      <template #actions>
        <el-button
          v-if="editionId"
          plain
          @click="backToEdition"
        >
          返回届次详情
        </el-button>
        <el-button
          v-else
          plain
          @click="router.push('/contests')"
        >
          浏览竞赛
        </el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading && !loaded"
      state="loading"
      loading-text="正在加载你的参赛队伍"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="队伍信息暂时无法加载"
      :description="loadError"
      retry-text="重新加载"
      @retry="load"
    />

    <template v-else-if="editionId && edition">
      <PageState
        v-if="editionTeams.length === 0 && edition.registration_open && canCreate"
        state="empty"
        title="还没有在本届次创建队伍"
        description="创建队伍后，可以补充成员、选择指导教师并提交报名。"
      >
        <template #actions>
          <el-button type="primary" @click="openCreate">创建队伍</el-button>
        </template>
      </PageState>

      <PageState
        v-else-if="editionTeams.length === 0 && !edition.registration_open"
        state="empty"
        title="报名已截止，未创建队伍"
        description="本届次当前不在报名阶段，可以浏览其他仍开放报名的竞赛。"
      >
        <template #actions>
          <el-button type="primary" @click="router.push('/contests')">
            浏览竞赛
          </el-button>
        </template>
      </PageState>

      <PageState
        v-else-if="editionTeams.length === 0"
        state="empty"
        title="当前没有可创建的队伍"
        description="当前账号没有在本届次创建队伍的权限。"
      />

      <WorkspaceSurface
        v-else
        class="student-team-list-card"
        aria-label="本届次参赛队伍"
      >
        <header class="list-card-header">
          <div>
            <h2>我的队伍</h2>
            <p>每位学生每届次只能加入一支队伍，可直接进入查看报名和作品。</p>
          </div>
          <StatusTag
            :label="`${editionTeams.length} 支`"
            tone="info"
            effect="plain"
          />
        </header>
        <div class="team-list">
          <article
            v-for="team in editionTeams"
            :key="team.id"
            class="team-row"
          >
            <div class="team-row__main">
              <p class="team-row__context">{{ edition.edition_name }}</p>
              <h3>{{ team.team_name }}</h3>
              <p class="team-row__meta">
                {{ team.team_code }} · {{ team.member_count }} 人
              </p>
            </div>
            <div class="team-row__side">
              <StatusTag
                :label="TEAM_STATUS_LABELS[team.status]"
                :tone="TEAM_STATUS_TAG_TYPES[team.status]"
              />
              <el-button
                type="primary"
                @click="openTeam(team.id)"
              >
                {{ teamActionLabel(team.status) }}
              </el-button>
            </div>
          </article>
        </div>
      </WorkspaceSurface>
    </template>

    <PageState
      v-else-if="loaded && allTeams.length === 0"
      state="empty"
      title="还没有参赛队伍"
      description="先从竞赛中心选择开放报名的届次，再创建队伍并提交报名。"
    >
      <template #actions>
        <el-button type="primary" @click="router.push('/contests')">
          浏览竞赛
        </el-button>
      </template>
    </PageState>

    <WorkspaceSurface
      v-else-if="loaded"
      class="student-team-list-card"
      aria-label="我的全部参赛队伍"
    >
      <header class="list-card-header">
        <div>
          <h2>我的队伍</h2>
          <p>按当前报名进度展示你参与的全部届次。</p>
        </div>
        <StatusTag
          :label="`${allTeams.length} 支`"
          tone="info"
          effect="plain"
        />
      </header>
      <div class="team-list">
        <article
          v-for="team in allTeams"
          :key="team.team_id"
          class="team-row"
        >
          <div class="team-row__main">
            <p class="team-row__context">
              {{ team.contest_name }} · {{ team.edition_name }}
            </p>
            <h3>{{ team.team_name }}</h3>
            <p class="team-row__meta">
              {{ team.team_code }} · {{ team.member_count }} 人
              <span v-if="team.track_name"> · {{ team.track_name }}</span>
            </p>
          </div>
          <div class="team-row__side">
            <StatusTag
              :label="TEAM_STATUS_LABELS[team.status]"
              :tone="TEAM_STATUS_TAG_TYPES[team.status]"
            />
            <el-button
              type="primary"
              plain
              @click="openTeam(team.team_id)"
            >
              {{ teamActionLabel(team.status) }}
            </el-button>
          </div>
        </article>
      </div>
    </WorkspaceSurface>

    <el-dialog
      v-model="dialogVisible"
      title="创建队伍"
      width="min(480px, 92vw)"
      :close-on-click-modal="!creating"
      :close-on-press-escape="!creating"
      destroy-on-close
    >
      <el-form label-position="top" @submit.prevent="submitCreate">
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
            :disabled="creating"
            @input="teamNameError = ''"
            @keyup.enter="submitCreate"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button :disabled="creating" @click="dialogVisible = false">
          取消
        </el-button>
        <el-button type="primary" :loading="creating" @click="submitCreate">
          创建队伍
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.student-team-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.student-team-list-card {
  min-width: 0;
}

.list-card-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.list-card-header h2,
.list-card-header p {
  margin: 0;
}

.list-card-header h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.list-card-header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.team-list {
  min-width: 0;
}

.team-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-5);
  min-height: 108px;
  padding: var(--space-4) var(--space-6);
}

.team-row + .team-row {
  border-top: 1px solid var(--color-border);
}

.team-row__main {
  min-width: 0;
}

.team-row__context {
  margin: 0 0 3px;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.team-row h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.team-row__meta {
  margin: 4px 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.team-row__side {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-3);
}

.team-row__side :deep(.el-button) {
  min-width: 112px;
  margin: 0;
}

@media (max-width: 640px) {
  .student-team-page {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .list-card-header {
    padding: var(--space-4);
  }

  .team-row {
    grid-template-columns: 1fr;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .team-row__side {
    justify-content: space-between;
  }

  .team-row__side :deep(.el-button) {
    width: auto;
  }
}
</style>
