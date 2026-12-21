<script setup lang="ts">
/**
 * 管理员报名与资格名单工作台页面。
 *
 * 负责拉取竞赛/届次并生成可选届次列表，根据权限和 URL 参数在“报名审批”和“资格名单”两个
 * Tab 间切换；处理列表/详情加载、无权限 403、空态、错误重试及查询参数同步。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ApiError } from '../../../api/request'
import {
  getContest,
  getContestEdition,
  getContestErrorMessage,
  listContestEditions,
  listContests,
} from '../../../api/contest'
import AdminWorkspaceHeader from '../../../components/common/AdminWorkspaceHeader.vue'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../../components/common/WorkspaceSurface.vue'
import EditionWorkspaceHeader from '../../../components/contest/EditionWorkspaceHeader.vue'
import { useCurrentMenus } from '../../../layouts/useCurrentMenus'
import type {
  ContestItem,
  EditionDetail,
  EditionItem,
  EditionStatus,
} from '../../../types/contest'
import {
  EDITION_STATUS_LABELS,
  formatContestDateTime,
} from '../../../types/contest'
import EntryGrantPanel from './EntryGrantPanel.vue'
import TeamRegistrationApprovalPanel from './TeamRegistrationApprovalPanel.vue'

type RegistrationTab = 'approval' | 'grants'

interface RegistrationEditionItem {
  id: string
  contestId: string
  contestName: string
  editionName: string
  year: number
  status: EditionStatus
}

interface RegistrationWorkspace {
  edition: EditionDetail
  contestName: string
}

const route = useRoute()
const router = useRouter()
const {
  ensureCurrentMenus,
  hasPermission,
} = useCurrentMenus()

const menusReady = ref(false)
const loading = ref(true)
const listLoading = ref(false)
const listItems = ref<RegistrationEditionItem[]>([])
const listNotice = ref('')
const workspace = ref<RegistrationWorkspace | null>(null)
const loadError = ref('')
const loadErrorForbidden = ref(false)
let routeRequest = 0

const canApprove = computed(() => hasPermission('team:approve'))
const canManageGrants = computed(() => hasPermission('team:eligibility:manage'))
const allowedTabs = computed<RegistrationTab[]>(() => {
  const tabs: RegistrationTab[] = []
  if (canApprove.value) tabs.push('approval')
  if (canManageGrants.value) tabs.push('grants')
  return tabs
})
const rawEditionId = computed(() => String(route.query.edition_id ?? ''))
const rawTab = computed(() => String(route.query.tab ?? ''))
const forceList = computed(() => String(route.query.list ?? '') === '1')
const activeTab = computed<RegistrationTab | ''>(() => {
  if (allowedTabs.value.length === 0) return ''
  if (rawTab.value === 'grants' && canManageGrants.value) return 'grants'
  if (rawTab.value === 'approval' && canApprove.value) return 'approval'
  return canApprove.value ? 'approval' : 'grants'
})

function safeErrorMessage(error: unknown, fallback: string): string {
  const message = getContestErrorMessage(error, fallback)
  if (/系统内部错误|50000|系统异常/.test(message)) return fallback
  return message
}

function statusTone(
  status: EditionStatus,
): 'primary' | 'success' | 'warning' | 'info' {
  if (status === 'REGISTERING' || status === 'SUBMITTING') return 'success'
  if (status === 'REVIEWING' || status === 'PUBLISHING') return 'warning'
  return 'info'
}

async function fetchAllContests(): Promise<ContestItem[]> {
  const items: ContestItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listContests({
      page,
      size: 100,
      sort: '-created_at',
    })
    items.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return items
}

async function fetchAllEditions(contestId: string): Promise<EditionItem[]> {
  const items: EditionItem[] = []
  let page = 1
  while (page <= 1000) {
    const data = await listContestEditions(contestId, {
      page,
      size: 100,
      sort: '-year',
    })
    items.push(...data.items)
    if (!data.has_more || data.items.length === 0) break
    page += 1
  }
  return items
}

async function fetchRegistrationEditions(): Promise<RegistrationEditionItem[]> {
  const contests = await fetchAllContests()
  const results = await Promise.allSettled(
    contests.map(async (contest) => ({
      contest,
      editions: await fetchAllEditions(contest.id),
    })),
  )
  const loaded = results.flatMap((result) => (
    result.status === 'fulfilled' ? [result.value] : []
  ))
  const failedCount = results.length - loaded.length
  if (contests.length > 0 && loaded.length === 0) {
    const firstFailure = results.find(
      (result): result is PromiseRejectedResult => result.status === 'rejected',
    )
    throw firstFailure?.reason ?? new Error('届次列表加载失败')
  }
  listNotice.value = failedCount > 0
    ? `有 ${failedCount} 个竞赛的届次暂时无法读取，已展示其余可处理届次。`
    : ''
  return loaded
    .flatMap(({ contest, editions }) => editions.map((edition) => ({
      id: edition.id,
      contestId: contest.id,
      contestName: contest.contest_name,
      editionName: edition.edition_name,
      year: edition.year,
      status: edition.status,
    })))
    .sort((left, right) => {
      if (left.year !== right.year) return right.year - left.year
      return left.editionName.localeCompare(right.editionName, 'zh-CN')
    })
}

function routeToEdition(
  item: RegistrationEditionItem,
  tab?: RegistrationTab,
): void {
  const targetTab = tab ?? (canApprove.value ? 'approval' : 'grants')
  void router.push({
    name: 'admin-team-registration',
    query: {
      edition_id: item.id,
      tab: targetTab,
    },
  })
}

async function loadWorkList(
  showListEvenForOne: boolean,
  requestId: number,
): Promise<void> {
  listLoading.value = true
  listNotice.value = ''
  loadError.value = ''
  loadErrorForbidden.value = false
  try {
    const items = await fetchRegistrationEditions()
    if (requestId !== routeRequest) return
    listItems.value = items
    if (!showListEvenForOne && items.length === 1) {
      routeToEdition(items[0], canApprove.value ? 'approval' : 'grants')
      return
    }
  } catch (error) {
    if (requestId !== routeRequest) return
    listItems.value = []
    loadError.value = safeErrorMessage(
      error,
      '报名与队伍数据暂时无法加载，请稍后重试。',
    )
    if (error instanceof ApiError && error.status === 403) {
      loadErrorForbidden.value = true
    }
  } finally {
    if (requestId === routeRequest) {
      listLoading.value = false
    }
  }
}

async function loadWorkspace(
  editionId: string,
  requestId: number,
): Promise<void> {
  loadError.value = ''
  loadErrorForbidden.value = false
  try {
    const edition = await getContestEdition(editionId)
    const contest = await getContest(edition.contest_id)
    if (requestId !== routeRequest) return
    workspace.value = {
      edition,
      contestName: contest.contest_name,
    }
    const targetTab = activeTab.value
    if (targetTab && rawTab.value !== targetTab) {
      await router.replace({
        name: 'admin-team-registration',
        query: {
          edition_id: editionId,
          tab: targetTab,
        },
      })
    }
  } catch (error) {
    if (requestId !== routeRequest) return
    workspace.value = null
    if (error instanceof ApiError && error.status === 403) {
      loadErrorForbidden.value = true
      loadError.value = '当前账号无权查看这个届次的报名与队伍数据。'
      return
    }
    if (error instanceof ApiError && error.status === 404) {
      loadError.value = '这个届次不存在，或不在当前账号的可见范围内。'
      return
    }
    loadError.value = safeErrorMessage(
      error,
      '这个届次的报名与队伍数据暂时无法加载，请稍后重试。',
    )
  }
}

async function handleRoute(): Promise<void> {
  if (!menusReady.value) return
  const requestId = ++routeRequest
  loadError.value = ''
  loadErrorForbidden.value = false
  if (allowedTabs.value.length === 0) {
    workspace.value = null
    listItems.value = []
    loading.value = false
    return
  }

  if (!rawEditionId.value) {
    workspace.value = null
    loading.value = true
    await loadWorkList(forceList.value, requestId)
    if (requestId === routeRequest) loading.value = false
    return
  }

  const editionId = rawEditionId.value
  if (workspace.value?.edition.id === editionId) {
    const targetTab = activeTab.value
    if (targetTab && rawTab.value !== targetTab) {
      await router.replace({
        name: 'admin-team-registration',
        query: {
          edition_id: editionId,
          tab: targetTab,
        },
      })
    }
    loading.value = false
    return
  }

  loading.value = true
  workspace.value = null
  await loadWorkspace(editionId, requestId)
  if (requestId === routeRequest) loading.value = false
}

function retryPage(): void {
  void handleRoute()
}

function openWorkList(): void {
  workspace.value = null
  void router.push({
    name: 'admin-team-registration',
    query: { list: '1' },
  })
}

function openTab(tab: RegistrationTab): void {
  if (!workspace.value) return
  void router.push({
    name: 'admin-team-registration',
    query: {
      edition_id: workspace.value.edition.id,
      tab,
    },
  })
}

function openFromList(item: RegistrationEditionItem): void {
  routeToEdition(item)
}

watch(
  () => [route.query.edition_id, route.query.tab, route.query.list],
  () => {
    if (menusReady.value) void handleRoute()
  },
)

onMounted(async () => {
  await ensureCurrentMenus().catch(() => undefined)
  menusReady.value = true
  await handleRoute()
})
</script>

<template>
  <div class="registration-page">
    <PageState
      v-if="loading && !workspace && rawEditionId"
      state="loading"
      title="正在加载报名与队伍"
    />

    <PageState
      v-else-if="!allowedTabs.length"
      state="forbidden"
      title="无权查看报名与队伍"
      description="当前账号没有报名终审或资格名单的管理权限。"
    />

    <PageState
      v-else-if="loadError && rawEditionId"
      :state="loadErrorForbidden ? 'forbidden' : 'error'"
      :title="loadErrorForbidden ? '无权查看' : '报名与队伍暂时无法加载'"
      :description="loadError"
      @retry="retryPage"
    />

    <template v-else-if="workspace">
      <section class="registration-masthead">
        <EditionWorkspaceHeader
          variant="brand"
          :contest-name="workspace.contestName"
          :edition-name="workspace.edition.edition_name"
          :year="workspace.edition.year"
          :status-label="EDITION_STATUS_LABELS[workspace.edition.status]"
          :status-tone="statusTone(workspace.edition.status)"
          :read-only="workspace.edition.read_only"
          back-label="切换届次"
          @back="openWorkList"
        >
          <template #meta>
            <span v-if="workspace.edition.register_deadline">
              报名截止 {{ formatContestDateTime(workspace.edition.register_deadline) }}
            </span>
          </template>
        </EditionWorkspaceHeader>

        <nav class="registration-tabs" aria-label="报名与队伍工作区">
          <button
            v-if="canApprove"
            type="button"
            class="registration-tab"
            :class="{ 'is-active': activeTab === 'approval' }"
            :aria-current="activeTab === 'approval' ? 'page' : undefined"
            @click="openTab('approval')"
          >
            报名终审
          </button>
          <button
            v-if="canManageGrants"
            type="button"
            class="registration-tab"
            :class="{ 'is-active': activeTab === 'grants' }"
            :aria-current="activeTab === 'grants' ? 'page' : undefined"
            @click="openTab('grants')"
          >
            资格名单
          </button>
        </nav>
      </section>

      <WorkspaceSurface class="registration-workspace-surface">
        <TeamRegistrationApprovalPanel
          v-if="activeTab === 'approval' && canApprove"
          :key="`approval:${workspace.edition.id}`"
          :edition-id="workspace.edition.id"
          :edition="workspace.edition"
        />
        <EntryGrantPanel
          v-else-if="activeTab === 'grants' && canManageGrants"
          :key="`grants:${workspace.edition.id}`"
          :edition-id="workspace.edition.id"
          :edition="workspace.edition"
        />
        <PageState
          v-else
          state="forbidden"
          title="当前账号暂无可查看的页签"
          description="如有疑问，请联系赛事管理员。"
        />
      </WorkspaceSurface>
    </template>

    <template v-else>
      <AdminWorkspaceHeader
        rounded
        title="报名与队伍"
        description="选择竞赛届次，处理报名终审和参赛资格。"
      />

      <WorkspaceSurface aria-label="可处理的竞赛届次">
        <header class="registration-entry-heading">
          <div>
            <h2>选择要处理的届次</h2>
            <p v-if="listLoading">正在整理可处理的届次</p>
            <p v-else-if="loadError">报名与队伍数据暂时无法加载</p>
            <p v-else>共 {{ listItems.length }} 个可进入的竞赛届次</p>
          </div>
        </header>

        <el-alert
          v-if="listNotice"
          class="registration-list-notice"
          type="warning"
          :closable="false"
          show-icon
          :title="listNotice"
        />

        <PageState
          v-if="loadError"
          state="error"
          title="报名与队伍暂时无法加载"
          :description="loadError"
          @retry="retryPage"
        />

        <PageState
          v-else-if="listLoading"
          state="loading"
          loading-text="正在整理可处理的届次"
        />

        <div
          v-else-if="listItems.length > 0"
          class="registration-edition-list__body"
        >
          <article
            v-for="item in listItems"
            :key="item.id"
            class="registration-edition-row"
          >
            <div class="registration-edition-row__copy">
              <p>{{ item.contestName }}</p>
              <h3>{{ item.editionName }}</h3>
              <div class="registration-edition-row__meta">
                <span>{{ item.year }} 年</span>
                <StatusTag
                  :label="EDITION_STATUS_LABELS[item.status]"
                  :tone="statusTone(item.status)"
                  effect="plain"
                />
              </div>
            </div>
            <el-button type="primary" @click="openFromList(item)">
              进入报名管理
            </el-button>
          </article>
        </div>

        <PageState
          v-else
          state="empty"
          title="暂无可处理的竞赛届次"
          description="当前账号还没有可见的竞赛届次。请先在赛事配置中创建或发布届次。"
        />
      </WorkspaceSurface>
    </template>
  </div>
</template>

<style scoped>
.registration-page {
  display: grid;
  gap: var(--space-4);
  width: min(1320px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-4) var(--space-5) var(--space-6);
  box-sizing: border-box;
}

.registration-masthead {
  min-width: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: 0 10px 28px rgb(23 53 46 / 0.06);
}

.registration-tabs {
  display: flex;
  align-items: center;
  gap: var(--space-1);
  padding: 0 var(--space-4);
  overflow-x: auto;
  border-top: 1px solid rgb(33 87 72 / 0.1);
  background: rgb(255 255 255 / 0.86);
  scrollbar-width: thin;
}

.registration-tab {
  position: relative;
  display: inline-flex;
  min-height: 46px;
  flex: 0 0 auto;
  align-items: center;
  padding: 0 var(--space-4);
  border: 0;
  color: var(--color-text-secondary);
  background: transparent;
  font: inherit;
  font-size: var(--font-size-sm);
  cursor: pointer;
  white-space: nowrap;
}

.registration-tab::after {
  position: absolute;
  right: var(--space-4);
  bottom: 0;
  left: var(--space-4);
  height: 2px;
  border-radius: var(--radius-pill);
  background: transparent;
  content: "";
}

.registration-tab:hover {
  color: var(--color-primary);
  background: rgb(255 255 255 / 0.85);
}

.registration-tab.is-active {
  color: var(--color-primary);
  font-weight: var(--font-weight-semibold);
}

.registration-tab.is-active::after {
  background: var(--color-primary);
}

.registration-tab:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.registration-list-notice {
  width: auto;
  margin: 0 var(--space-5) var(--space-4);
}

.registration-entry-heading {
  padding: var(--space-5) var(--space-5) var(--space-4);
}

.registration-entry-heading h2,
.registration-entry-heading p {
  margin: 0;
}

.registration-entry-heading h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.registration-entry-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.registration-edition-list__body {
  border-top: 1px solid var(--color-border-light);
}

.registration-edition-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-5);
  min-width: 0;
  min-height: 96px;
  padding: var(--space-4) var(--space-5);
  box-sizing: border-box;
}

.registration-edition-row + .registration-edition-row {
  border-top: 1px solid var(--color-border);
}

.registration-edition-row__copy {
  min-width: 0;
}

.registration-edition-row__copy p,
.registration-edition-row__copy h3 {
  margin: 0;
}

.registration-edition-row__copy p {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-regular);
  overflow-wrap: anywhere;
}

.registration-edition-row__copy h3 {
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-tight);
  overflow-wrap: anywhere;
}

.registration-edition-row__meta {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  margin-top: 6px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-regular);
}

.registration-edition-row > .el-button {
  min-width: 140px;
  min-height: 44px;
}

@media (max-width: 760px) {
  .registration-page {
    gap: var(--space-3);
    padding: var(--space-3);
  }

  .registration-tabs {
    padding: 0 var(--space-2);
  }

  .registration-tab {
    flex: 1 1 0;
    min-width: 0;
    min-height: 42px;
    padding: 0 var(--space-3);
  }

  .registration-edition-row {
    grid-template-columns: 1fr;
    gap: var(--space-4);
    min-height: 0;
    padding: var(--space-4);
  }

  .registration-edition-row > .el-button {
    width: 100%;
    min-width: 0;
  }

  .registration-entry-heading {
    padding: var(--space-4) var(--space-4) var(--space-3);
  }

  .registration-list-notice {
    margin: 0 var(--space-4) var(--space-3);
  }
}
</style>
