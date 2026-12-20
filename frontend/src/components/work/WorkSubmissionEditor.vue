<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { UploadRequestOptions } from 'element-plus'
import {
  getWorkErrorMessage,
  SMALL_FILE_UPLOAD_THRESHOLD,
  uploadWorkFile,
} from '../../api/work'
import { authTokenData } from '../../auth/tokenManager'
import type { ContestTopicItem } from '../../types/contest'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type {
  EditionWorkMaterialDefinition,
  StudentWorkPolicy,
  SubmittedWorkMaterial,
  WorkSubmissionDetail,
  WorkSubmissionForm,
} from '../../types/work'
import type { FileUploadResult } from '../../upload/contracts'
import {
  FileUploadSession,
  type FileUploadSessionSnapshot,
} from '../../upload/fileUploadSession'
import MaterialUploadStatus from './MaterialUploadStatus.vue'
import StatusTag from '../common/StatusTag.vue'
import {
  WORK_MATERIAL_COPY,
  workMaterialModeLabel,
  workMaterialTypeLabel,
} from './workMaterialCopy'

/** 与后端 EP-046 大文件上限一致；前端先做提示，最终仍以后端校验为准。 */
const MAX_FILE_BYTES = 5 * 1024 * 1024 * 1024
/** 与 EP-041/后端材料约束一致，单个动态材料最多 20 个文件。 */
const MAX_FILES_PER_MATERIAL = 20

/**
 * 作品编辑器的上传状态容器。
 *
 * uploadStates 是 Vue 可响应的展示快照，uploadSessions 保存真正的 FileUploadSession 实例，
 * uploadUnsubscribers 保存每个会话的取消订阅函数。三者按 submission_material_id 隔离，
 * 因此一个材料正在上传/暂停不会覆盖另一个材料的状态。
 */
const props = defineProps<{
  modelValue: WorkSubmissionForm
  submission: WorkSubmissionDetail
  policy: StudentWorkPolicy | null
  topics: ContestTopicItem[]
  readOnly: boolean
  saving: boolean
  submitting: boolean
  dirty: boolean
  saveError: string
  attachFileAction: (
    submissionMaterialId: string,
    fileId: string,
  ) => Promise<void>
  removeFileAction: (submissionMaterialId: string, fileId: string) => Promise<void>
  downloadFileAction: (fileId: string, fileName: string) => Promise<void>
}>()

const emit = defineEmits<{
  'update:modelValue': [value: WorkSubmissionForm]
  save: []
  'file-operation-busy': [busy: boolean]
}>()

const draft = reactive<WorkSubmissionForm>(cloneForm(props.modelValue))
const errors = reactive<Record<string, string>>({
  work_title: '',
  topic_id: '',
  project_name: '',
  project_direction: '',
  project_description: '',
})
const materialErrors = reactive<Record<string, string>>({})
const materialError = ref('')
const uploadStates = reactive<Record<string, FileUploadSessionSnapshot>>({})
const uploadSessions = new Map<string, FileUploadSession>()
const uploadUnsubscribers = new Map<string, () => void>()
/** 当前正在把已上传 fileId 关联到草稿的材料 ID，用于显示保存中状态和阻止并发修改。 */
const attachingMaterialId = ref<string | null>(null)
/** 当前正在移除的文件 ID，仅用于按钮 loading，避免重复点击。 */
const removingFileId = ref<string | null>(null)

watch(() => props.modelValue, (value) => {
  const incoming = cloneForm(value)
  if (JSON.stringify(incoming) !== JSON.stringify(draft)) {
    Object.assign(draft, incoming)
  }
}, { deep: true })

watch(() => props.submission.materials, () => {
  ensureMaterialUrlFields()
}, { deep: true, immediate: true })

watch(draft, () => {
  emit('update:modelValue', cloneForm(draft))
}, { deep: true })

watch(draft, () => {
  clearErrors()
}, { deep: true })

const mode = computed(() => props.submission.topic_mode_snapshot)
const modeLabel = computed(() => CONTEST_TRACK_TOPIC_MODE_LABELS[mode.value] ?? mode.value)
const topicLocked = computed(() => props.submission.version_no > 1)
const materials = computed(() =>
  [...props.submission.materials]
    .filter((material) => material.material_mode !== 'DISABLED')
    .sort((left, right) => left.sort_no - right.sort_no),
)
const definitionsByName = computed(() =>
  new Map(
    (props.policy?.materials ?? []).map((definition) => [
      definition.material_name,
      definition,
    ]),
  ),
)
const uploadingMaterialId = computed<string | null>(() =>
  Object.entries(uploadStates)
    .find(([, state]) => isUploadActive(state.status))?.[0] ?? null,
)
const operationBusy = computed(() =>
  props.saving
  || props.submitting
  || uploadingMaterialId.value !== null
  || attachingMaterialId.value !== null
  || removingFileId.value !== null,
)
/** 任一上传或文件关联/移除进行中时锁定材料操作，防止同一草稿被并发修改。 */
const controlsDisabled = computed(() =>
  props.readOnly || operationBusy.value,
)
const fileOperationBusy = computed(() =>
  uploadingMaterialId.value !== null
  || attachingMaterialId.value !== null
  || removingFileId.value !== null,
)

defineExpose({ validateForSave, validateForSubmit })

onBeforeUnmount(() => {
  // 离开页面前必须解除快照监听并暂停仍可暂停的会话；断点记录已持久化，下次可恢复。
  for (const unsubscribe of uploadUnsubscribers.values()) {
    unsubscribe()
  }
  uploadUnsubscribers.clear()
  for (const session of uploadSessions.values()) {
    if (session.snapshot.canPause) {
      session.pause()
    }
  }
  uploadSessions.clear()
  if (fileOperationBusy.value) emit('file-operation-busy', false)
})

watch(fileOperationBusy, (busy) => {
  emit('file-operation-busy', busy)
})

function validateForSave(): boolean {
  clearErrors()
  for (const material of materials.value) {
    if (material.material_type === 'URL') {
      validateMaterialUrl(material, false)
    }
  }
  return Object.values(errors).every((value) => !value)
    && Object.values(materialErrors).every((value) => !value)
    && !materialError.value
}

function validateForSubmit(): boolean {
  if (!validateForSave()) return false
  if (!draft.work_title.trim()) {
    errors.work_title = '请填写作品标题'
  }
  if (mode.value === 'PRESET_TOPICS' && !draft.topic_id) {
    errors.topic_id = '请选择固定赛题'
  }
  if (mode.value === 'SELF_PROPOSED') {
    if (!draft.project_name.trim()) errors.project_name = '请填写项目名称'
    if (!draft.project_direction.trim()) errors.project_direction = '请填写项目方向'
    if (!draft.project_description.trim()) errors.project_description = '请填写项目简介'
  }

  const missingMaterials: string[] = []
  for (const material of materials.value) {
    if (material.material_mode !== 'REQUIRED') continue
    if (material.material_type === 'URL') {
      validateMaterialUrl(material, true)
      if (materialErrors[material.submission_material_id]) {
        missingMaterials.push(material.material_name)
      }
    } else if (material.files.length === 0) {
      missingMaterials.push(material.material_name)
    }
  }
  if (missingMaterials.length > 0) {
    materialError.value = `正式提交前还需完成：${missingMaterials.join('、')}`
  }
  return Object.values(errors).every((value) => !value)
    && Object.values(materialErrors).every((value) => !value)
    && !materialError.value
}

function clearErrors(): void {
  for (const key of Object.keys(errors)) errors[key] = ''
  for (const key of Object.keys(materialErrors)) materialErrors[key] = ''
  materialError.value = ''
}

function clearMaterialErrors(): void {
  for (const key of Object.keys(materialErrors)) materialErrors[key] = ''
}

function validateMaterialUrl(material: SubmittedWorkMaterial, required: boolean): void {
  const value = (draft.material_urls[material.submission_material_id] ?? '').trim()
  const definition = definitionFor(material)
  const maxLength = definition?.max_length ?? 1000
  if (!value) {
    if (required) {
      materialErrors[material.submission_material_id] = `请填写${material.material_name}`
    }
    return
  }
  if (value.length > maxLength) {
    materialErrors[material.submission_material_id] =
      `${material.material_name}不能超过 ${maxLength} 个字符`
    return
  }
  try {
    const parsed = new URL(value)
    if (!['http:', 'https:'].includes(parsed.protocol) || !parsed.hostname) {
      throw new Error()
    }
  } catch {
    materialErrors[material.submission_material_id] =
      `${material.material_name}需填写以 http:// 或 https:// 开头的链接`
  }
}

/**
 * 上传前的前端快速校验。
 *
 * 只做低成本、立即反馈的检查：只读/忙碌、文件数、允许扩展名、大小；真正的 MIME、魔数和
 * 跨用户内容冲突仍由后端校验，前端校验不能被当作安全边界。
 */
async function beforeUpload(material: SubmittedWorkMaterial, file: File): Promise<boolean> {
  if (props.readOnly || operationBusy.value) return false
  if (material.files.length >= MAX_FILES_PER_MATERIAL) {
    ElMessage.warning(`每项材料最多上传 ${MAX_FILES_PER_MATERIAL} 个文件`)
    return false
  }
  const definition = definitionFor(material)
  const extensions = allowedExtensions(material)
  if (extensions.length === 0) {
    ElMessage.warning('当前材料暂不支持上传文件，请联系赛事管理员')
    return false
  }
  const extension = file.name.includes('.')
    ? file.name.split('.').pop()?.toLowerCase() ?? ''
    : ''
  if (!extensions.includes(extension)) {
    ElMessage.warning(`文件格式不符合要求，允许：${extensions.join(', ')}`)
    return false
  }
  const maxBytes = Math.min(
    definition?.max_file_size_bytes ?? MAX_FILE_BYTES,
    MAX_FILE_BYTES,
  )
  if (file.size > maxBytes) {
    ElMessage.warning(`文件大小不能超过 ${formatLimit(maxBytes)}`)
    return false
  }
  return true
}

/**
 * el-upload 的自定义 http-request 入口。
 *
 * 小文件立即调用 EP-045；大文件为当前材料创建独立 FileUploadSession 并订阅快照。
 * 调用 options.onSuccess({}) 只表示“上传流程已交给会话”，真正完成由 session 结果决定，
 * 因此错误不会让浏览器原生文件列表误显示为成功。
 */
async function handleUpload(
  material: SubmittedWorkMaterial,
  options: UploadRequestOptions,
): Promise<void> {
  const file = options.file as File
  if (!(await beforeUpload(material, file))) {
    options.onError(new Error('文件不符合要求') as never)
    return
  }
  materialError.value = ''
  clearMaterialErrors()
  options.onSuccess({})

  if (file.size <= SMALL_FILE_UPLOAD_THRESHOLD) {
    void runSmallUpload(material, file)
    return
  }

  const userId = authTokenData.value?.user.id
  if (!userId) {
    materialError.value = '登录状态已失效，请重新登录'
    return
  }
  cleanupUploadSession(material.submission_material_id)
  const session = new FileUploadSession({ file, userId })
  uploadSessions.set(material.submission_material_id, session)
  uploadStates[material.submission_material_id] = session.snapshot
  uploadUnsubscribers.set(
    material.submission_material_id,
    session.subscribe((snapshot) => {
      uploadStates[material.submission_material_id] = snapshot
    }),
  )
  void runSessionUpload(material, session)
}

function uploadHandler(
  material: SubmittedWorkMaterial,
): (options: UploadRequestOptions) => Promise<void> {
  return (options) => handleUpload(material, options)
}

/** 小文件上传：沿用一条 multipart 请求，上传成功后立即把 file_id 绑定到当前材料。 */
async function runSmallUpload(
  material: SubmittedWorkMaterial,
  file: File,
): Promise<void> {
  const materialId = material.submission_material_id
  uploadStates[materialId] = uploadingState(file)
  try {
    const fileId = await uploadWorkFile(file, (percent) => {
      const current = uploadStates[materialId]
      if (!current || current.status !== 'UPLOADING') return
      uploadStates[materialId] = { ...current, percent }
    })
    await attachUploadedFile(materialId, fileId)
  } catch (error) {
    materialError.value = getWorkErrorMessage(error, '文件上传失败')
  } finally {
    delete uploadStates[materialId]
  }
}

/**
 * 运行或恢复一个上传会话。
 *
 * 会话成功后才把 fileId 关联到当前材料；PAUSED/CANCELLING/CANCELLED 不显示为错误，
 * 其他异常保留可重试提示。关联失败时文件已上传，但必须明确提示草稿保存失败而不是重复上传。
 */
async function runSessionUpload(
  material: SubmittedWorkMaterial,
  session: FileUploadSession,
): Promise<void> {
  let result: FileUploadResult
  try {
    result = await session.start()
  } catch (error) {
    const status = session.snapshot.status
    if (status === 'PAUSED' || status === 'CANCELLING' || status === 'CANCELLED') {
      return
    }
    materialError.value = getWorkErrorMessage(error, '文件上传失败')
    return
  }
  if (session.snapshot.status === 'CANCELLED') return

  await attachUploadedFile(material.submission_material_id, result.fileId)
  cleanupUploadSession(material.submission_material_id)
  delete uploadStates[material.submission_material_id]
}

/**
 * 把已上传 fileId 绑定到当前材料。
 *
 * 上传本身与业务关联是两个独立步骤：只有这里的保存请求成功，用户才会在草稿中看到附件；
 * 失败时保留已生成的 fileId 不重复上传，提示用户稍后重试保存。
 */
async function attachUploadedFile(
  materialId: string,
  fileId: string,
): Promise<boolean> {
  attachingMaterialId.value = materialId
  try {
    await props.attachFileAction(materialId, fileId)
    return true
  } catch (error) {
    materialError.value = error instanceof Error
      ? error.message
      : '文件已上传，但保存到当前草稿失败，请稍后重试'
    return false
  } finally {
    if (attachingMaterialId.value === materialId) {
      attachingMaterialId.value = null
    }
  }
}

/** 暂停指定材料的上传会话；不会删除本地断点，页面可继续。 */
function pauseUpload(materialId: string): void {
  uploadSessions.get(materialId)?.pause()
}

/** 恢复同一个会话并用已算好的 SHA-256 跳过摘要阶段。 */
function resumeUpload(materialId: string): void {
  const session = uploadSessions.get(materialId)
  const material = materials.value.find(
    (item) => item.submission_material_id === materialId,
  )
  if (!session?.snapshot.canResume || !material) return
  materialError.value = ''
  void runSessionUpload(material, session)
}

/** 取消并清理会话；只有服务端取消和本地清理都成功后才移除页面状态。 */
async function cancelUpload(materialId: string): Promise<void> {
  const session = uploadSessions.get(materialId)
  if (!session) return
  try {
    await session.cancel()
    cleanupUploadSession(materialId)
    delete uploadStates[materialId]
    materialError.value = ''
  } catch (error) {
    materialError.value = getWorkErrorMessage(error, '取消上传失败')
  }
}

/** 移除一个材料的会话订阅和实例；上传完成后调用，避免页面长期持有闭包。 */
function cleanupUploadSession(materialId: string): void {
  uploadUnsubscribers.get(materialId)?.()
  uploadUnsubscribers.delete(materialId)
  uploadSessions.delete(materialId)
}

/** 只要材料正在准备、恢复、上传、合并或最终关联，按钮就显示 busy，防止重复选择文件。 */
function uploadButtonLoading(materialId: string): boolean {
  if (attachingMaterialId.value === materialId) return true
  const status = uploadStates[materialId]?.status
  return status === 'PREPARING'
    || status === 'RECOVERING'
    || status === 'UPLOADING'
    || status === 'MERGING'
    || status === 'COMPLETING'
}

async function removeFile(material: SubmittedWorkMaterial, fileId: string): Promise<void> {
  if (props.readOnly || removingFileId.value || operationBusy.value) return
  removingFileId.value = fileId
  materialError.value = ''
  clearMaterialErrors()
  try {
    await props.removeFileAction(material.submission_material_id, fileId)
  } catch (error) {
    materialError.value = error instanceof Error ? error.message : '文件移除失败，请稍后重试'
  } finally {
    removingFileId.value = null
  }
}

async function downloadFile(fileId: string, fileName: string): Promise<void> {
  try {
    await props.downloadFileAction(fileId, fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '文件下载失败，请稍后重试')
  }
}

function definitionFor(material: SubmittedWorkMaterial): EditionWorkMaterialDefinition | null {
  return definitionsByName.value.get(material.material_name) ?? null
}

function allowedExtensions(material: SubmittedWorkMaterial): string[] {
  return (definitionFor(material)?.allowed_extensions ?? '')
    .split(',')
    .map((value) => value.trim().toLowerCase())
    .filter(Boolean)
}

function extensionAccept(material: SubmittedWorkMaterial): string {
  return allowedExtensions(material).map((value) => `.${value}`).join(',')
}

function materialHint(material: SubmittedWorkMaterial): string {
  const definition = definitionFor(material)
  if (material.material_type === 'URL') {
    return `${workMaterialTypeLabel(material.material_type)} · 最多 ${definition?.max_length ?? 1000} 个字符`
  }
  const extensions = allowedExtensions(material)
  const format = extensions.length > 0 ? extensions.join(' / ') : '以材料要求为准'
  const maxBytes = Math.min(
    definition?.max_file_size_bytes ?? MAX_FILE_BYTES,
    MAX_FILE_BYTES,
  )
  return `${workMaterialTypeLabel(material.material_type)} · ${format} · 单个不超过 ${formatLimit(maxBytes)} · 最多 ${MAX_FILES_PER_MATERIAL} 个`
}

function materialModeLabel(material: SubmittedWorkMaterial): string {
  return workMaterialModeLabel(material.material_mode)
}

function materialModeTone(material: SubmittedWorkMaterial): 'warning' | 'info' {
  return material.material_mode === 'REQUIRED' ? 'warning' : 'info'
}

function formatLimit(size: number): string {
  if (size >= 1024 * 1024 * 1024) return `${(size / 1024 / 1024 / 1024).toFixed(1)} GB`
  if (size >= 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  if (size >= 1024) return `${(size / 1024).toFixed(0)} KB`
  return `${size} B`
}

function formatSize(size: number): string {
  if (size >= 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  if (size >= 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${size} B`
}

/** 获取材料当前上传快照；没有活动会话时返回不可操作的空态对象。 */
function materialUploadState(materialId: string): FileUploadSessionSnapshot {
  return uploadStates[materialId] ?? idleUploadState()
}

function idleUploadState(): FileUploadSessionSnapshot {
  return {
    status: 'IDLE',
    percent: 0,
    uploadedChunks: 0,
    totalChunks: 0,
    resumed: false,
    fileName: '',
    fileSize: 0,
    error: null,
    canPause: false,
    canResume: false,
    canCancel: false,
  }
}

function uploadingState(file: File): FileUploadSessionSnapshot {
  return {
    ...idleUploadState(),
    status: 'UPLOADING',
    fileName: file.name,
    fileSize: file.size,
  }
}

function isUploadActive(status: FileUploadSessionSnapshot['status']): boolean {
  return status !== 'IDLE' && status !== 'COMPLETED' && status !== 'CANCELLED'
}

function cloneForm(value: WorkSubmissionForm): WorkSubmissionForm {
  return {
    ...value,
    material_urls: { ...(value.material_urls ?? {}) },
  }
}

function ensureMaterialUrlFields(): void {
  for (const material of props.submission.materials) {
    if (material.material_type !== 'URL') continue
    if (draft.material_urls[material.submission_material_id] === undefined) {
      draft.material_urls[material.submission_material_id] = material.url_value ?? ''
    }
  }
}
</script>

<template>
  <section class="submission-editor">
    <section class="editor-section">
      <div class="section-heading">
        <div>
          <h2>作品内容</h2>
          <p>{{ submission.track_name_snapshot }} · {{ modeLabel }}</p>
        </div>
        <StatusTag
          :label="saveError ? '保存失败' : saving ? '保存中' : dirty ? '有未保存修改' : '已保存'"
          :tone="saveError ? 'danger' : dirty || saving ? 'warning' : 'success'"
        />
      </div>

      <el-alert
        v-if="saveError"
        type="error"
        :title="saveError"
        :closable="false"
        show-icon
      />

      <el-form label-position="top">
        <el-form-item label="作品标题" required :error="errors.work_title">
          <el-input
            v-model="draft.work_title"
            maxlength="128"
            show-word-limit
            :disabled="controlsDisabled"
          />
        </el-form-item>
        <el-form-item label="作品说明">
          <el-input
            v-model="draft.summary"
            type="textarea"
            :rows="4"
            maxlength="500"
            show-word-limit
            :disabled="controlsDisabled"
          />
        </el-form-item>

        <template v-if="mode === 'SINGLE_TOPIC'">
          <section class="content-callout">
            <strong>{{ submission.single_topic_title_snapshot }}</strong>
            <p>{{ submission.single_topic_description_snapshot || '该赛道使用统一主题。' }}</p>
          </section>
        </template>

        <el-form-item
          v-if="mode === 'PRESET_TOPICS'"
          label="固定赛题"
          required
          :error="errors.topic_id"
        >
          <el-select
            v-model="draft.topic_id"
            class="full-width"
            filterable
            placeholder="请选择固定赛题"
            :disabled="controlsDisabled || topicLocked"
          >
            <el-option
              v-for="topic in topics"
              :key="topic.id"
              :label="`${topic.topic_code} · ${topic.topic_name}`"
              :value="topic.id"
            />
          </el-select>
          <p class="field-hint">
            {{ topicLocked ? '固定赛题已在正式提交后锁定，新版本不能更换。' : '草稿阶段可以修改，首次正式提交后锁定。' }}
          </p>
        </el-form-item>

        <template v-if="mode === 'SELF_PROPOSED'">
          <div class="two-column">
            <el-form-item label="项目名称" required :error="errors.project_name">
              <el-input
                v-model="draft.project_name"
                maxlength="128"
                :disabled="controlsDisabled"
              />
            </el-form-item>
            <el-form-item label="项目方向" required :error="errors.project_direction">
              <el-input
                v-model="draft.project_direction"
                maxlength="64"
                :disabled="controlsDisabled"
              />
            </el-form-item>
          </div>
          <el-form-item label="项目简介" required :error="errors.project_description">
            <el-input
              v-model="draft.project_description"
              type="textarea"
              :rows="4"
              maxlength="1000"
              show-word-limit
              :disabled="controlsDisabled"
            />
          </el-form-item>
          <div class="two-column">
            <el-form-item label="技术关键字">
              <el-input
                v-model="draft.tech_keywords"
                maxlength="512"
                :disabled="controlsDisabled"
              />
            </el-form-item>
            <el-form-item label="创新点简述">
              <el-input
                v-model="draft.innovation_summary"
                maxlength="500"
                :disabled="controlsDisabled"
              />
            </el-form-item>
          </div>
        </template>
      </el-form>
    </section>

    <section class="editor-section">
      <div class="section-heading">
        <div>
          <h2>作品材料</h2>
          <p>{{ WORK_MATERIAL_COPY.saveHint }}</p>
        </div>
      </div>
      <el-alert
        v-if="materialError"
        type="error"
        :title="materialError"
        :closable="false"
        show-icon
      />

      <div v-if="materials.length" class="material-grid">
        <article
          v-for="material in materials"
          :key="material.submission_material_id"
          class="material-card"
        >
          <div class="material-heading">
            <div>
              <h3>{{ material.material_name }}</h3>
              <p>{{ materialHint(material) }}</p>
            </div>
            <StatusTag
              :label="materialModeLabel(material)"
              :tone="materialModeTone(material)"
            />
          </div>

          <template v-if="material.material_type === 'URL'">
            <el-form-item
              :error="materialErrors[material.submission_material_id]"
              class="material-url-field"
            >
              <el-input
                v-model="draft.material_urls[material.submission_material_id]"
                :maxlength="definitionFor(material)?.max_length ?? 1000"
                placeholder="https://"
                :disabled="controlsDisabled"
              />
            </el-form-item>
            <p
              v-if="material.material_mode === 'REQUIRED'
                && !(draft.material_urls[material.submission_material_id] || '').trim()"
              class="field-hint"
            >
              {{ WORK_MATERIAL_COPY.requiredUrlHint }}
            </p>
          </template>

          <template v-else>
            <div v-if="material.files.length" class="material-file-list">
              <div
                v-for="file in material.files"
                :key="file.file_id"
                class="file-row"
              >
                <div>
                  <strong>{{ file.file_name }}</strong>
                  <span>{{ formatSize(file.file_size) }}</span>
                </div>
                <div class="file-actions">
                  <el-button
                    @click="downloadFile(file.file_id, file.file_name)"
                  >
                    {{ WORK_MATERIAL_COPY.downloadAttachment }}
                  </el-button>
                  <el-button
                    v-if="!readOnly"
                    type="danger"
                    plain
                    :loading="removingFileId === file.file_id"
                    :disabled="operationBusy"
                    @click="removeFile(material, file.file_id)"
                  >
                    {{ WORK_MATERIAL_COPY.removeFile }}
                  </el-button>
                </div>
              </div>
            </div>

            <!--
              自定义 http-request 不把文件列表交给 el-upload 维护；上传状态、暂停、恢复和取消
              全部由当前材料对应的 FileUploadSession 管理。组件卸载时只暂停，不删除断点。
            -->
            <el-upload
              v-if="!readOnly"
              :show-file-list="false"
              :accept="extensionAccept(material)"
              :http-request="uploadHandler(material)"
              :disabled="operationBusy || material.files.length >= 20"
            >
              <el-button
                type="primary"
                plain
                :loading="uploadButtonLoading(material.submission_material_id)"
                :disabled="operationBusy || material.files.length >= 20"
              >
                {{ material.files.length
                  ? WORK_MATERIAL_COPY.addFile
                  : WORK_MATERIAL_COPY.uploadFile }}
              </el-button>
            </el-upload>
            <!-- 同一快照驱动状态文案、进度条和三个操作按钮，并转发为会话方法调用。 -->
            <MaterialUploadStatus
              :state="materialUploadState(material.submission_material_id)"
              @pause="pauseUpload(material.submission_material_id)"
              @resume="resumeUpload(material.submission_material_id)"
              @cancel="cancelUpload(material.submission_material_id)"
            />
            <p
              v-if="material.material_mode === 'REQUIRED' && material.files.length === 0"
              class="field-hint"
            >
              {{ WORK_MATERIAL_COPY.requiredFileHint }}
            </p>
          </template>
        </article>
      </div>
      <p v-else class="empty-materials">{{ WORK_MATERIAL_COPY.noStudentMaterials }}</p>
    </section>

    <div v-if="!readOnly" class="editor-actions">
      <div>
        <strong>保存草稿不会正式提交</strong>
        <span>确认内容和材料后，再点击页面顶部的“正式提交”。</span>
      </div>
      <el-button
        type="primary"
        :loading="saving"
        :disabled="operationBusy || !dirty"
        @click="emit('save')"
      >
        保存草稿
      </el-button>
    </div>
  </section>
</template>

<style scoped>
.submission-editor,
.editor-section {
  display: grid;
  gap: var(--space-4);
}

.editor-section {
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.section-heading,
.material-heading,
.editor-actions,
.file-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.section-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.section-heading p,
.material-heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.two-column,
.material-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
}

.material-card {
  display: grid;
  align-content: start;
  gap: var(--space-3);
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.material-heading h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.material-file-list {
  display: grid;
  gap: var(--space-2);
}

.file-row {
  align-items: center;
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-surface);
}

.file-row > div:first-child {
  display: grid;
  gap: var(--space-1);
  min-width: 0;
}

.file-row strong {
  overflow: hidden;
  color: var(--color-text-primary);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.file-row span,
.field-hint,
.empty-materials {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.file-actions {
  display: flex;
  gap: var(--space-2);
}

.file-actions :deep(.el-button),
.editor-actions :deep(.el-button),
.material-card :deep(.el-upload .el-button) {
  min-height: 44px;
}

.material-url-field {
  margin-bottom: 0;
}

.content-callout {
  padding: var(--space-4);
  border-left: 4px solid var(--color-primary);
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
}

.content-callout strong {
  color: var(--color-text-primary);
}

.content-callout p {
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  line-height: var(--line-height-relaxed);
}

.field-hint {
  margin: var(--space-2) 0 0;
}

.full-width {
  width: 100%;
}

.editor-actions {
  align-items: center;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.editor-actions > div {
  display: grid;
  gap: var(--space-1);
}

.editor-actions strong {
  color: var(--color-text-primary);
}

.editor-actions span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

@media (max-width: 760px) {
  .two-column,
  .material-grid {
    grid-template-columns: 1fr;
  }

  .section-heading,
  .editor-actions,
  .file-row {
    align-items: stretch;
    flex-direction: column;
  }

  .file-actions,
  .editor-actions :deep(.el-button) {
    width: 100%;
  }
}
</style>
