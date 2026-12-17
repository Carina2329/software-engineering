<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkMaterialSnapshot from '../../components/work/WorkMaterialSnapshot.vue'
import WorkSubmissionEditor from '../../components/work/WorkSubmissionEditor.vue'
import { WORK_MATERIAL_COPY } from '../../components/work/workMaterialCopy'
import WorkVersionHistory from '../../components/work/WorkVersionHistory.vue'
import { getContestEdition } from '../../api/contest'
import { getTeam } from '../../api/team'
import {
  createWorkSubmissionPayload,
  createWorkIdempotencyKey,
  createWorkSubmission,
  downloadWorkFile,
  getStudentWorkPolicy,
  getWorkErrorMessage,
  getWorkSubmission,
  listWorkSubmissions,
  listWorkTopics,
  removeWorkSubmissionMaterialFile,
  setWorkSubmissionMaterialFiles,
  submitWorkSubmission,
  updateWorkSubmissionPayload,
  updateWorkSubmission,
  uploadWorkFile,
  withdrawWorkSubmission,
} from '../../api/work'
import type { ContestTopicItem, EditionDetail } from '../../types/contest'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type { TeamDetail } from '../../types/team'
import type {
  StudentWorkPolicy,
  WorkSubmissionDetail,
  WorkSubmissionForm,
  WorkSubmissionItem,
} from '../../types/work'
import {
  WORK_SUBMISSION_STATUS_LABELS,
  WORK_SUBMISSION_STATUS_TONES,
} from '../../types/work'
import { useCurrentMenus } from '../../layouts/useCurrentMenus'

const route = useRoute()
const router = useRouter()
const { ensureCurrentMenus, hasPermission } = useCurrentMenus()
const teamId = computed(() => String(route.params.teamId ?? ''))

const loading = ref(false)
const loadError = ref('')
const actionError = ref('')
const saving = ref(false)
const submitting = ref(false)
const withdrawing = ref(false)
const creating = ref(false)
const fileOperationBusy = ref(false)
const team = ref<TeamDetail | null>(null)
const edition = ref<EditionDetail | null>(null)
const policy = ref<StudentWorkPolicy | null>(null)
const versions = ref<WorkSubmissionItem[]>([])
const submission = ref<WorkSubmissionDetail | null>(null)
const topics = ref<ContestTopicItem[]>([])
const form = reactive<WorkSubmissionForm>(emptyForm())
const savedSnapshot = ref('')
const editorRef = ref<{ validateForSave: () => boolean; validateForSubmit: () => boolean }>()
const viewedVisible = ref(false)
const viewedId = ref('')
const viewedLoading = ref(false)
const viewedError = ref('')
const viewedVersion = ref<WorkSubmissionDetail | null>(null)

const activeDraft = computed(() =>
  versions.value.find((item) => item.status === 'DRAFT') ?? null,
)
const activeSubmitted = computed(() =>
  versions.value.find((item) => item.status === 'SUBMITTED') ?? null,
)
const latestWithdrawn = computed(() =>
  versions.value.find((item) => item.status === 'WITHDRAWN') ?? null,
)
const registrationApproved = computed(() =>
  team.value?.status === 'APPROVED'
  && team.value.current_registration_status === 'APPROVED',
)
const canCreateDraft = computed(() =>
  registrationApproved.value
  && Boolean(edition.value?.submission_open)
  && !activeDraft.value
  && !activeSubmitted.value
  && hasPermission('submission:create'),
)
const canEdit = computed(() =>
  Boolean(
    submission.value?.status === 'DRAFT'
    && submission.value.can_edit
    && hasPermission('submission:update'),
  ),
)
const dirty = computed(() =>
  Boolean(submission.value && serialize(form) !== savedSnapshot.value),
)
const canSubmit = computed(() =>
  canEdit.value
  && Boolean(submission.value?.can_submit)
  && hasPermission('submission:submit'),
)
const canWithdraw = computed(() =>
  Boolean(
    submission.value?.status === 'SUBMITTED'
    && submission.value.can_withdraw
    && hasPermission('submission:submit'),
  ),
)
const showStartAction = computed(() =>
  canCreateDraft.value && versions.value.length === 0,
)
const showNewVersionAction = computed(() =>
  canCreateDraft.value && Boolean(latestWithdrawn.value),
)
const historicalOnly = computed(() =>
  Boolean(
    submission.value?.status === 'WITHDRAWN'
    && !activeDraft.value
    && !activeSubmitted.value,
  ),
)

onMounted(async () => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  await ensureCurrentMenus()
  await loadAll()
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
})

onBeforeRouteLeave(async () => {
  if (fileOperationBusy.value) {
    ElMessage.warning('请等待文件操作完成后再离开')
    return false
  }
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      '当前作品有未保存修改，离开后这些修改会丢失。是否继续？',
      '离开作品工作区',
      { type: 'warning', confirmButtonText: '仍然离开', cancelButtonText: '继续编辑' },
    )
    return true
  } catch {
    return false
  }
})

watch(form, () => {
  actionError.value = ''
}, { deep: true })

async function loadAll(resetForm = true): Promise<void> {
  if (!teamId.value) return
  loading.value = true
  loadError.value = ''
  actionError.value = ''
  try {
    const teamData = await getTeam(teamId.value)
    team.value = teamData
    const [editionData, policyData] = await Promise.all([
      getContestEdition(teamData.edition_id),
      getStudentWorkPolicy(teamData.edition_id),
    ])
    edition.value = editionData
    policy.value = policyData
    await refreshVersions(teamData.edition_id)
    const target = activeDraft.value ?? activeSubmitted.value ?? versions.value[0] ?? null
    if (target) {
      const detail = await getWorkSubmission(target.id)
      submission.value = detail
      await loadTopics(detail)
      if (resetForm) {
        applyForm(detail)
      }
    } else {
      submission.value = null
      topics.value = []
      if (resetForm) {
        Object.assign(form, emptyForm())
        savedSnapshot.value = serialize(form)
      }
    }
  } catch (error) {
    loadError.value = getWorkErrorMessage(error, '作品工作区加载失败')
  } finally {
    loading.value = false
  }
}

async function refreshVersions(editionId: string): Promise<void> {
  const page = await listWorkSubmissions(editionId, { page: 1, size: 100 })
  versions.value = page.items
    .filter((item) => item.team_id === teamId.value)
    .sort((left, right) => right.version_no - left.version_no)
}

async function loadTopics(detail: WorkSubmissionDetail): Promise<void> {
  const trackId = detail.track_id_snapshot ?? team.value?.current_track_id
  if (detail.topic_mode_snapshot !== 'PRESET_TOPICS' || !trackId) {
    topics.value = []
    return
  }
  try {
    topics.value = await listWorkTopics(trackId)
  } catch {
    topics.value = []
  }
}

function applyForm(detail: WorkSubmissionDetail): void {
  Object.assign(form, detailToForm(detail))
  savedSnapshot.value = serialize(form)
}

async function saveDraft(showSuccess = true): Promise<number | null> {
  if (!submission.value || !canEdit.value || saving.value) return null
  if (fileOperationBusy.value) {
    ElMessage.warning('请等待文件上传完成后再保存')
    return null
  }
  if (!editorRef.value?.validateForSave()) return null
  saving.value = true
  actionError.value = ''
  try {
    await updateWorkSubmission(
      submission.value.id,
      updateWorkSubmissionPayload(form, submission.value.version),
      createWorkIdempotencyKey(),
    )
    const refreshed = await getWorkSubmission(submission.value.id)
    submission.value = refreshed
    applyForm(refreshed)
    await refreshVersions(refreshed.edition_id)
    if (showSuccess) ElMessage.success('草稿已保存')
    return refreshed.version
  } catch (error) {
    actionError.value = getWorkErrorMessage(error, '保存草稿失败')
    return null
  } finally {
    saving.value = false
  }
}

async function submit(): Promise<void> {
  if (!submission.value || !canSubmit.value || submitting.value) return
  if (fileOperationBusy.value) {
    ElMessage.warning('请等待文件操作完成后再提交')
    return
  }
  if (!editorRef.value?.validateForSubmit()) return
  try {
    await ElMessageBox.confirm(
      dirty.value
        ? '系统会先保存当前修改，再正式提交并锁定当前版本。提交后如需修改必须先撤回，是否继续？'
        : '正式提交后当前版本将锁定。如需修改必须先撤回，是否继续？',
      '正式提交作品',
      { type: 'warning', confirmButtonText: '保存并提交', cancelButtonText: '取消' },
    )
  } catch {
    return
  }

  submitting.value = true
  actionError.value = ''
  try {
    let version = submission.value.version
    if (dirty.value) {
      const savedVersion = await saveDraft(false)
      if (savedVersion === null) return
      version = savedVersion
    }
    await submitWorkSubmission(
      submission.value.id,
      version,
      createWorkIdempotencyKey(),
    )
    ElMessage.success('作品已正式提交')
    await loadAll()
  } catch (error) {
    actionError.value = getWorkErrorMessage(error, '正式提交失败')
  } finally {
    submitting.value = false
  }
}

async function withdraw(): Promise<void> {
  if (!submission.value || !canWithdraw.value || withdrawing.value) return
  try {
    await ElMessageBox.confirm(
      '撤回后当前提交版本会转为历史版本，可以修改并重新提交。是否继续？',
      '撤回作品',
      { type: 'warning', confirmButtonText: '撤回作品', cancelButtonText: '取消' },
    )
  } catch {
    return
  }
  withdrawing.value = true
  actionError.value = ''
  try {
    await withdrawWorkSubmission(
      submission.value.id,
      submission.value.version,
      createWorkIdempotencyKey(),
    )
    ElMessage.success('作品已撤回')
    await loadAll()
  } catch (error) {
    actionError.value = getWorkErrorMessage(error, '撤回作品失败')
  } finally {
    withdrawing.value = false
  }
}

async function startDraft(): Promise<void> {
  if (!canCreateDraft.value || creating.value) return
  creating.value = true
  actionError.value = ''
  try {
    const seed = submission.value?.status === 'WITHDRAWN'
      ? submission.value
      : null
    const payload = seed
      ? createWorkSubmissionPayload(detailToForm(seed))
      : createWorkSubmissionPayload(emptyForm())
    await createWorkSubmission(teamId.value, payload, createWorkIdempotencyKey())
    ElMessage.success('作品草稿已创建')
    await loadAll()
  } catch (error) {
    actionError.value = getWorkErrorMessage(error, '创建作品草稿失败')
  } finally {
    creating.value = false
  }
}

async function uploadFile(
  submissionMaterialId: string,
  file: File,
  onProgress: (percent: number) => void,
): Promise<void> {
  if (!submission.value || !canEdit.value) throw new Error('当前草稿不可编辑')
  const material = submission.value.materials.find(
    (item) => item.submission_material_id === submissionMaterialId,
  )
  if (!material || material.material_type !== 'FILE') {
    throw new Error('当前材料不支持上传文件，请刷新页面后重试')
  }
  if (material.files.length >= 20) {
    throw new Error('每项材料最多上传 20 个文件')
  }
  if (saving.value || submitting.value) {
    throw new Error('其他作品操作正在进行中，请稍后再上传')
  }
  let fileId: string
  try {
    fileId = await uploadWorkFile(file, onProgress)
  } catch (error) {
    throw new Error(getWorkErrorMessage(error, '文件上传失败'))
  }
  const existingFileIds = material.files.map((item) => item.file_id)
  if (existingFileIds.includes(fileId)) {
    ElMessage.info('该文件已在当前材料中')
    return
  }
  try {
    await setWorkSubmissionMaterialFiles(
      submission.value.id,
      submissionMaterialId,
      {
        file_ids: [...existingFileIds, fileId],
        version: submission.value.version,
      },
      createWorkIdempotencyKey(),
    )
    const refreshed = await getWorkSubmission(submission.value.id)
    submission.value = refreshed
    await refreshVersions(refreshed.edition_id)
    ElMessage.success(WORK_MATERIAL_COPY.savedToDraft)
  } catch (error) {
    throw new Error(`文件已上传，但保存到当前草稿失败：${getWorkErrorMessage(error, '请重试')}`)
  }
}

async function removeFile(
  submissionMaterialId: string,
  fileId: string,
): Promise<void> {
  if (!submission.value || !canEdit.value) throw new Error('当前草稿不可编辑')
  if (saving.value || submitting.value) {
    throw new Error('其他作品操作正在进行中，请稍后再移除文件')
  }
  await removeWorkSubmissionMaterialFile(
    submission.value.id,
    submissionMaterialId,
    fileId,
    submission.value.version,
    createWorkIdempotencyKey(),
  )
  const refreshed = await getWorkSubmission(submission.value.id)
  submission.value = refreshed
  await refreshVersions(refreshed.edition_id)
  ElMessage.success(WORK_MATERIAL_COPY.removedFromMaterial)
}

async function downloadFile(fileId: string, fileName: string): Promise<void> {
  await downloadWorkFile(fileId, fileName)
}

async function viewVersion(id: string): Promise<void> {
  viewedId.value = id
  viewedVisible.value = true
  viewedLoading.value = true
  viewedError.value = ''
  viewedVersion.value = null
  try {
    viewedVersion.value = await getWorkSubmission(id)
  } catch (error) {
    viewedError.value = getWorkErrorMessage(error, '作品版本加载失败')
  } finally {
    viewedLoading.value = false
  }
}

function back(): void {
  void router.push(`/teams/${encodeURIComponent(teamId.value)}`)
}

function handleFileOperationBusy(value: boolean): void {
  fileOperationBusy.value = value
}

function updateForm(value: WorkSubmissionForm): void {
  Object.assign(form, value)
}

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (!dirty.value && !fileOperationBusy.value) return
  event.preventDefault()
  event.returnValue = ''
}

function emptyForm(): WorkSubmissionForm {
  return {
    work_title: '',
    summary: '',
    topic_id: '',
    project_name: '',
    project_direction: '',
    project_description: '',
    tech_keywords: '',
    innovation_summary: '',
    material_urls: {},
  }
}

function detailToForm(detail: WorkSubmissionDetail): WorkSubmissionForm {
  return {
    work_title: detail.work_title ?? '',
    summary: detail.summary ?? '',
    topic_id: detail.topic_id ?? '',
    project_name: detail.project_name ?? '',
    project_direction: detail.project_direction ?? '',
    project_description: detail.project_description ?? '',
    tech_keywords: detail.tech_keywords ?? '',
    innovation_summary: detail.innovation_summary ?? '',
    material_urls: Object.fromEntries(
      detail.materials
        .filter((material) => material.material_type === 'URL')
        .map((material) => [
          material.submission_material_id,
          material.url_value ?? '',
        ]),
    ),
  }
}

function serialize(value: WorkSubmissionForm): string {
  return JSON.stringify(value)
}

function formatTime(value: string | null | undefined): string {
  if (!value) return '未记录'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}

function topicModeLabel(value: keyof typeof CONTEST_TRACK_TOPIC_MODE_LABELS): string {
  return CONTEST_TRACK_TOPIC_MODE_LABELS[value] ?? value
}
</script>

<template>
  <div class="team-work-page">
    <PageHeader
      title="作品提交"
      :subtitle="team ? `${team.team_name} · ${team.team_code}` : '加载队伍作品信息'"
      back-label="返回队伍详情"
      show-back
      sticky
      @back="back"
    >
      <div v-if="submission" class="header-status">
        <StatusTag
          :label="WORK_SUBMISSION_STATUS_LABELS[submission.status]"
          :tone="WORK_SUBMISSION_STATUS_TONES[submission.status]"
        />
        <StatusTag :label="`V${submission.version_no}`" tone="info" />
      </div>
      <template #actions>
        <el-button
          v-if="canWithdraw"
          type="danger"
          plain
          :loading="withdrawing"
          @click="withdraw"
        >
          撤回作品
        </el-button>
        <el-button
          v-if="activeDraft && canSubmit"
          type="primary"
          :loading="submitting"
          :disabled="fileOperationBusy"
          @click="submit"
        >
          正式提交
        </el-button>
        <el-button
          v-if="showStartAction"
          type="primary"
          :loading="creating"
          @click="startDraft"
        >
          开始填写作品
        </el-button>
        <el-button
          v-if="showNewVersionAction"
          type="primary"
          :loading="creating"
          @click="startDraft"
        >
          创建新版本草稿
        </el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading"
      state="loading"
      loading-text="正在加载队伍和作品信息"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="作品工作区加载失败"
      :description="loadError"
      @retry="loadAll()"
    />

    <template v-else>
      <el-alert
        v-if="actionError"
        type="error"
        :title="actionError"
        :closable="false"
        show-icon
      />

      <PageState
        v-if="!registrationApproved"
        state="empty"
        title="报名终审通过后才能提交作品"
        description="请先在队伍详情中完成教师确认和管理员终审。"
      />

      <PageState
        v-else-if="!edition?.submission_open && !submission"
        state="empty"
        title="当前不在作品提交阶段"
        description="请在作品提交开放期间完成填写和提交。"
      />

      <PageState
        v-else-if="!submission && !canCreateDraft"
        state="empty"
        title="当前没有可编辑的作品"
        description="请确认报名已通过，并留意作品提交截止时间。"
      />

      <div v-else-if="!submission && canCreateDraft" class="start-card">
        <div>
          <p class="start-eyebrow">开始填写</p>
          <h2>开始准备参赛作品</h2>
          <p>创建草稿后，可以分多次保存内容和材料。正式提交前不会向教师或管理员公开。</p>
        </div>
        <el-button type="primary" :loading="creating" @click="startDraft">
          创建第一版草稿
        </el-button>
      </div>

      <template v-if="submission">
        <el-alert
          v-if="submission.status === 'SUBMITTED'"
          type="success"
          :closable="false"
          show-icon
          title="作品已正式提交"
          :description="`提交时间：${formatTime(submission.submit_time)}。如需修改，请在截止前撤回。`"
        />
        <el-alert
          v-else-if="historicalOnly"
          type="warning"
          :closable="false"
          show-icon
          title="当前没有进行中的草稿"
          :description="edition?.submission_open
            ? '可以基于上一版本创建新草稿，旧版本内容和材料不会改变。'
            : '作品提交已截止，只能查看历史版本。'"
        />

        <WorkSubmissionEditor
          v-if="submission.status === 'DRAFT'"
          ref="editorRef"
          :model-value="form"
          :submission="submission"
          :policy="policy"
          :topics="topics"
          :read-only="!canEdit"
          :saving="saving"
          :submitting="submitting"
          :dirty="dirty"
          :save-error="actionError"
          :upload-action="uploadFile"
          :remove-file-action="removeFile"
          :download-file-action="downloadFile"
          @update:model-value="updateForm"
          @file-operation-busy="handleFileOperationBusy"
          @save="saveDraft()"
        />

        <section v-else class="readonly-card">
          <div class="readonly-heading">
            <div>
              <p class="start-eyebrow">{{ historicalOnly ? '历史版本' : '已提交版本' }}</p>
              <h2>{{ submission.work_title || '未填写作品标题' }}</h2>
              <p>{{ submission.track_name_snapshot }} · V{{ submission.version_no }}</p>
            </div>
            <StatusTag
              :label="WORK_SUBMISSION_STATUS_LABELS[submission.status]"
              :tone="WORK_SUBMISSION_STATUS_TONES[submission.status]"
            />
          </div>
          <dl class="readonly-facts">
            <div>
              <dt>作品说明</dt>
              <dd>{{ submission.summary || '未填写' }}</dd>
            </div>
            <div>
              <dt>提交时间</dt>
              <dd>{{ formatTime(submission.submit_time) }}</dd>
            </div>
            <div>
              <dt>撤回时间</dt>
              <dd>{{ formatTime(submission.withdrawn_at) }}</dd>
            </div>
            <div>
              <dt>作品材料</dt>
              <dd>
                <WorkMaterialSnapshot
                  :materials="submission.materials"
                  @download="downloadFile"
                />
              </dd>
            </div>
          </dl>
          <div class="readonly-actions">
            <el-button @click="viewVersion(submission.id)">查看完整内容</el-button>
            <el-button
              v-if="showNewVersionAction"
              type="primary"
              :loading="creating"
              @click="startDraft"
            >
              基于此版本创建新草稿
            </el-button>
          </div>
        </section>
      </template>

      <WorkVersionHistory
        :items="versions"
        :current-id="submission?.id ?? null"
        @view="viewVersion"
      />
    </template>

    <el-drawer
      v-model="viewedVisible"
      title="作品版本详情"
      size="min(720px, 100vw)"
      destroy-on-close
    >
      <PageState
        v-if="viewedLoading"
        state="loading"
        loading-text="正在加载版本详情"
      />
      <PageState
        v-else-if="viewedError"
        state="error"
        title="版本详情加载失败"
        :description="viewedError"
        @retry="viewedId && viewVersion(viewedId)"
      />
      <div v-else-if="viewedVersion" class="version-detail">
        <StatusTag
          :label="WORK_SUBMISSION_STATUS_LABELS[viewedVersion.status]"
          :tone="WORK_SUBMISSION_STATUS_TONES[viewedVersion.status]"
        />
        <h2>{{ viewedVersion.work_title || '未填写标题' }} · V{{ viewedVersion.version_no }}</h2>
        <p>{{ viewedVersion.track_name_snapshot }} · {{ topicModeLabel(viewedVersion.topic_mode_snapshot) }}</p>
        <el-descriptions :column="1" border>
          <el-descriptions-item label="作品说明">{{ viewedVersion.summary || '未填写' }}</el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.single_topic_title_snapshot" label="统一主题">
            {{ viewedVersion.single_topic_title_snapshot }}
          </el-descriptions-item>
          <el-descriptions-item
            v-if="viewedVersion.single_topic_description_snapshot"
            label="统一主题说明"
          >
            {{ viewedVersion.single_topic_description_snapshot }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.topic_name_snapshot" label="固定赛题">
            {{ viewedVersion.topic_code_snapshot }} · {{ viewedVersion.topic_name_snapshot }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.topic_description_snapshot" label="固定赛题说明">
            {{ viewedVersion.topic_description_snapshot }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.project_name" label="自拟项目">
            {{ viewedVersion.project_name }} · {{ viewedVersion.project_direction }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.project_description" label="项目简介">
            {{ viewedVersion.project_description }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.tech_keywords" label="技术关键字">
            {{ viewedVersion.tech_keywords }}
          </el-descriptions-item>
          <el-descriptions-item v-if="viewedVersion.innovation_summary" label="创新点简述">
            {{ viewedVersion.innovation_summary }}
          </el-descriptions-item>
          <el-descriptions-item label="作品材料">
            <WorkMaterialSnapshot
              :materials="viewedVersion.materials"
              @download="downloadFile"
            />
          </el-descriptions-item>
        </el-descriptions>
      </div>
    </el-drawer>
  </div>
</template>

<style scoped>
.team-work-page {
  display: grid;
  gap: var(--space-6);
  max-width: 1180px;
  margin: 0 auto;
  padding: var(--space-6);
}

.header-status {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-3);
}

.start-card,
.readonly-card {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.start-card {
  grid-template-columns: 1fr auto;
  align-items: center;
}

.start-card h2,
.readonly-card h2 {
  margin: 0;
  color: var(--color-text-primary);
}

.start-card p,
.readonly-card p {
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-relaxed);
}

.start-eyebrow {
  margin: 0 0 var(--space-1) !important;
  color: var(--color-primary) !important;
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: .14em;
}

.readonly-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.readonly-facts {
  display: grid;
  margin: 0;
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
}

.readonly-facts > div {
  display: grid;
  grid-template-columns: 112px minmax(0, 1fr);
  gap: var(--space-4);
  padding: var(--space-3) var(--space-4);
}

.readonly-facts > div + div {
  border-top: 1px solid var(--color-border);
}

.readonly-facts dt {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.readonly-facts dd {
  min-width: 0;
  margin: 0;
  overflow-wrap: anywhere;
}

.readonly-actions,
.readonly-files {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.readonly-files {
  min-width: 0;
  max-width: 100%;
}

.readonly-files :deep(.el-button.is-link) {
  max-width: 100%;
  height: auto;
  padding-block: var(--space-1);
  white-space: normal;
  overflow-wrap: anywhere;
  text-align: left;
}

.readonly-actions {
  justify-content: flex-end;
}

.version-detail {
  display: grid;
  gap: var(--space-4);
}

.version-detail h2 {
  margin: 0;
  color: var(--color-text-primary);
}

.version-detail > p {
  margin: calc(-1 * var(--space-2)) 0 0;
  color: var(--color-text-secondary);
}

@media (max-width: 760px) {
  .team-work-page {
    padding: var(--space-4);
  }

  .start-card {
    grid-template-columns: 1fr;
  }

  .readonly-heading {
    flex-direction: column;
  }

  .readonly-facts > div {
    grid-template-columns: 1fr;
    gap: var(--space-1);
  }

  .readonly-actions :deep(.el-button),
  .start-card :deep(.el-button) {
    width: 100%;
    min-height: 44px;
  }
}
</style>
