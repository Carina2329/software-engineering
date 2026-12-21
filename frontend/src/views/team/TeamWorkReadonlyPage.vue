<script setup lang="ts">
/**
 * 队伍作品的教师/管理员只读查看页（路由参数 teamId）。
 *
 * 【谁能进】前端 canViewReadonly 只做入口提示：教师或管理端角色可进入；真正的数据裁剪在后端。
 * 页面先查队伍及所属届次，再只加载正式/撤回的作品版本（hasFormalVersion），草稿永远不会出现在
 * 这里。教师看的是自己指导队伍，管理员受赛事管理范围限制，越权详情统一表现为不存在。
 *
 * 【详情与文件】点击版本打开只读详情，材料来自动态快照且教师只拿 BLIND_REVIEW；
 * 下载文件通过统一鉴权 API 取 Blob，不在前端推断真实路径。页面只读，所以没有保存/提交按钮。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import TeacherWorkVersionDetail from '../../components/work/TeacherWorkVersionDetail.vue'
import WorkVersionDetail from '../../components/work/WorkVersionDetail.vue'
import WorkVersionHistory from '../../components/work/WorkVersionHistory.vue'
import { getTeam, getTeamErrorMessage } from '../../api/team'
import {
  downloadWorkFile,
  getWorkErrorMessage,
  getWorkSubmission,
  listWorkSubmissions,
} from '../../api/work'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'
import { useAuthStore } from '../../stores/auth'
import type { TeamDetail } from '../../types/team'
import type { WorkSubmissionDetail, WorkSubmissionItem } from '../../types/work'

const ADMIN_ROLES = [
  'ADMIN',
  'SCHOOL_ADMIN',
  'PROVINCE_ADMIN',
  'NATIONAL_ADMIN',
  'EVENT_MANAGER',
]
const FORMAL_STATUSES = new Set(['SUBMITTED', 'WITHDRAWN'])

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const teamId = computed(() => String(route.params.teamId ?? ''))
const isTeacher = computed(() => auth.hasRole('TEACHER'))
const isAdmin = computed(() => ADMIN_ROLES.some((role) => auth.hasRole(role)))
const canViewReadonly = computed(() =>
  isTeacher.value || isAdmin.value,
)
const fromAdminApproval = computed(() =>
  isAdmin.value && route.query.from === 'admin-team-approval',
)

const loading = ref(false)
const loadError = ref('')
const team = ref<TeamDetail | null>(null)
const versions = ref<WorkSubmissionItem[]>([])
const detailVisible = ref(false)
const detailLoading = ref(false)
const detailError = ref('')
const detail = ref<WorkSubmissionDetail | null>(null)
const selectedId = ref('')
const downloadingFileId = ref<string | null>(null)
let detailRequestSequence = 0

const hasFormalVersion = computed(() => versions.value.length > 0)
const drawerTitle = computed(() => (
  detail.value
    ? `版本 V${detail.value.version_no}`
    : '作品版本'
))

onMounted(async () => {
  await ensureCurrentMenus()
  if (!canViewReadonly.value || !hasPermission('submission:list') || !hasPermission('submission:view')) {
    return
  }
  await loadAll()
})

/** 先取队伍详情，再加载正式版本列表（以及页面所需的届次信息）；错误写入 loadError 供重试。 */
async function loadAll(): Promise<void> {
  if (!teamId.value || !canViewReadonly.value) return
  loading.value = true
  loadError.value = ''
  let teamData: TeamDetail
  try {
    teamData = await getTeam(teamId.value)
  } catch (error) {
    loadError.value = getTeamErrorMessage(error, '队伍详情加载失败')
    loading.value = false
    return
  }
  try {
    if (teamData.status !== 'APPROVED' || teamData.current_registration_status !== 'APPROVED') {
      team.value = teamData
      versions.value = []
      return
    }
    team.value = teamData
    versions.value = await loadTeamVersions(teamData.edition_id)
  } catch (error) {
    loadError.value = getWorkErrorMessage(error, '作品版本加载失败')
  } finally {
    loading.value = false
  }
}

async function loadTeamVersions(editionId: string): Promise<WorkSubmissionItem[]> {
  const items: WorkSubmissionItem[] = []
  let page = 1
  do {
    const result = await listWorkSubmissions(editionId, {
      page,
      size: 100,
      team_id: teamId.value,
    })
    items.push(...result.items)
    if (!result.has_more) break
    page += 1
  } while (true)

  const unique = new Map<string, WorkSubmissionItem>()
  items
    .filter((item) => item.team_id === teamId.value && FORMAL_STATUSES.has(item.status))
    .forEach((item) => unique.set(item.id, item))
  return [...unique.values()].sort((left, right) => right.version_no - left.version_no)
}

/** 打开某个版本的只读详情；请求期间单独维护 drawer 的 loading/error，失败不清空已显示列表。 */
async function viewVersion(id: string): Promise<void> {
  const requestSequence = ++detailRequestSequence
  selectedId.value = id
  detailVisible.value = true
  detailLoading.value = true
  detailError.value = ''
  detail.value = null
  try {
    const result = await getWorkSubmission(id)
    if (requestSequence !== detailRequestSequence) return
    if (result.team_id !== teamId.value || !FORMAL_STATUSES.has(result.status)) {
      detailError.value = '作品不存在或对当前用户不可见'
      return
    }
    detail.value = result
  } catch (error) {
    if (requestSequence !== detailRequestSequence) return
    detailError.value = getWorkErrorMessage(error, '作品版本详情加载失败')
  } finally {
    if (requestSequence === detailRequestSequence) {
      detailLoading.value = false
    }
  }
}

/** 通过共享 request 实例带认证下载文件 Blob，并临时创建 object URL 触发保存，最后释放 URL。 */
async function downloadFile(fileId: string, fileName: string): Promise<void> {
  if (downloadingFileId.value) return
  downloadingFileId.value = fileId
  try {
    await downloadWorkFile(fileId, fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '文件下载失败')
  } finally {
    downloadingFileId.value = null
  }
}

function back(): void {
  if (fromAdminApproval.value) {
    const editionId = String(route.query.edition_id ?? '')
    void router.push({
      name: 'admin-team-registration',
      query: editionId
        ? { edition_id: editionId, tab: 'approval' }
        : { list: '1' },
    })
    return
  }
  void router.push(`/teams/${encodeURIComponent(teamId.value)}`)
}
</script>

<template>
  <div class="readonly-work-page">
    <PageHeader
      class="readonly-work-header"
      title="作品版本"
      :subtitle="team ? `${team.team_name} · ${team.team_code}` : '查看正式提交和撤回的作品版本'"
    >
      <template #actions>
        <el-button plain @click="back">
          {{ fromAdminApproval ? '返回报名终审' : '返回队伍详情' }}
        </el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading"
      state="loading"
      loading-text="正在加载队伍作品版本"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="作品版本加载失败"
      :description="loadError"
      @retry="loadAll"
    />

    <PageState
      v-else-if="!canViewReadonly || !hasPermission('submission:list') || !hasPermission('submission:view')"
      state="forbidden"
      title="仅教师和管理员可查看"
      description="学生请从队伍详情进入作品工作区查看自己的草稿和历史版本。"
    >
      <template #actions>
        <el-button @click="back">{{ fromAdminApproval ? '返回报名终审' : '返回队伍详情' }}</el-button>
      </template>
    </PageState>

    <PageState
      v-else-if="team && (team.status !== 'APPROVED' || team.current_registration_status !== 'APPROVED')"
      state="empty"
      title="报名尚未终审通过"
      description="报名终审通过并进入作品阶段后，才能查看正式提交和撤回的作品版本。"
    />

    <template v-else>
      <WorkVersionHistory
        v-if="hasFormalVersion"
        :items="versions"
        :current-id="null"
        eyebrow=""
        title="版本记录"
        description="按提交顺序显示，可查看每个版本的说明和材料。"
        empty-title="暂无可查看的正式版本"
        empty-description="队伍尚未正式提交作品，提交后这里会出现版本记录。"
        :show-updated-at="false"
        @view="viewVersion"
      />

      <PageState
        v-else
        state="empty"
        title="暂无可查看的正式版本"
        description="队伍尚未正式提交作品，提交后这里会出现版本记录。"
      />
    </template>

    <el-drawer
      v-model="detailVisible"
      :title="drawerTitle"
      size="min(760px, 94vw)"
      destroy-on-close
    >
      <PageState
        v-if="detailLoading"
        state="loading"
        loading-text="正在加载作品版本详情"
      />
      <PageState
        v-else-if="detailError"
        state="error"
        title="作品版本不可见"
        :description="detailError"
        @retry="selectedId && viewVersion(selectedId)"
      />
      <template v-else-if="detail">
        <TeacherWorkVersionDetail
          v-if="isTeacher"
          :detail="detail"
          :downloading-file-id="downloadingFileId"
          @download="downloadFile"
        />
        <WorkVersionDetail
          v-else
          :detail="detail"
          :downloading-file-id="downloadingFileId"
          @download="downloadFile"
        />
      </template>
    </el-drawer>
  </div>
</template>

<style scoped>
.readonly-work-page {
  display: grid;
  gap: var(--space-6);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.readonly-work-header {
  align-items: flex-end;
}

.readonly-work-page .readonly-work-header :deep(.page-header__actions) {
  flex: 0 0 auto;
  width: auto;
  justify-content: flex-end;
  padding-right: var(--space-6);
}

.readonly-work-page .readonly-work-header :deep(.page-header__actions .el-button) {
  flex: 0 0 auto;
  width: auto;
  min-height: 44px;
}

@media (max-width: 760px) {
  .readonly-work-page {
    padding: var(--space-4);
  }
}

@media (max-width: 640px) {
  .readonly-work-header {
    flex-direction: column;
    align-items: stretch;
  }

  .readonly-work-page .readonly-work-header :deep(.page-header__actions) {
    width: 100%;
    justify-content: flex-start;
    padding-right: 0;
  }

  .readonly-work-page .readonly-work-header :deep(.page-header__actions .el-button) {
    flex: 0 0 auto;
    width: auto;
  }
}
</style>
