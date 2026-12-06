<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { UploadRequestOptions } from 'element-plus'
import type { ContestTopicItem } from '../../types/contest'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type {
  StudentWorkPolicy,
  WorkFileType,
  WorkSubmissionDetail,
  WorkSubmissionForm,
} from '../../types/work'
import { WORK_MATERIAL_LABELS } from '../../types/work'
import StatusTag from '../common/StatusTag.vue'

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
  uploadAction: (
    type: WorkFileType,
    file: File,
    onProgress: (percent: number) => void,
  ) => Promise<void>
  removeFileAction: (type: WorkFileType) => Promise<void>
  downloadFileAction: (fileId: string, fileName: string) => Promise<void>
}>()

const emit = defineEmits<{
  'update:modelValue': [value: WorkSubmissionForm]
  save: []
  'file-operation-busy': [busy: boolean]
}>()

const draft = reactive<WorkSubmissionForm>({ ...props.modelValue })
const errors = reactive<Record<string, string>>({})
const materialError = ref('')
const uploadingType = ref<WorkFileType | null>(null)
const removingType = ref<WorkFileType | null>(null)
const uploadProgress = reactive<Record<WorkFileType, number>>({
  MAIN_DOCUMENT: 0,
  CODE_ARCHIVE: 0,
})

watch(() => props.modelValue, (value) => {
  Object.assign(draft, value)
}, { deep: true })

watch(draft, () => {
  emit('update:modelValue', { ...draft })
}, { deep: true })

watch(draft, () => {
  errors.work_title = ''
  errors.topic_id = ''
  errors.project_name = ''
  errors.project_direction = ''
  errors.project_description = ''
  errors.demo_video_url = ''
  errors.git_repo_url = ''
  materialError.value = ''
}, { deep: true })

const mode = computed(() => props.submission.topic_mode_snapshot)
const modeLabel = computed(() => CONTEST_TRACK_TOPIC_MODE_LABELS[mode.value] ?? mode.value)
const topicLocked = computed(() => props.submission.version_no > 1)
const mainPolicy = computed(() => enabledPolicy(
  props.policy?.main_material_mode,
  props.policy?.main_material_name,
))
const codePolicy = computed(() => enabledPolicy(
  props.policy?.code_archive_mode,
  '代码 / 作品压缩包',
))
const videoEnabled = computed(() => Boolean(props.policy?.demo_video_mode))
const repoEnabled = computed(() => Boolean(props.policy?.git_repo_mode))

const mainFile = computed(() => fileOf('MAIN_DOCUMENT'))
const codeFile = computed(() => fileOf('CODE_ARCHIVE'))
const operationBusy = computed(() =>
  props.saving
  || props.submitting
  || uploadingType.value !== null
  || removingType.value !== null,
)
const controlsDisabled = computed(() =>
  props.readOnly || operationBusy.value,
)
const fileOperationBusy = computed(() =>
  uploadingType.value !== null || removingType.value !== null,
)

defineExpose({ validateForSave, validateForSubmit })

onBeforeUnmount(() => {
  if (fileOperationBusy.value) emit('file-operation-busy', false)
})

watch(fileOperationBusy, (busy) => {
  emit('file-operation-busy', busy)
})

function fileOf(type: WorkFileType) {
  return props.submission.files.find((file) => file.file_type === type) ?? null
}

function enabledPolicy(mode: string | undefined, label: string | undefined) {
  if (!mode) return null
  return { mode, label: label || '作品材料' }
}

function validateForSave(): boolean {
  clearFieldErrors()
  validateUrl('demo_video_url')
  validateUrl('git_repo_url')
  return Object.values(errors).every((value) => !value)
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
  if (props.policy?.main_material_mode === 'REQUIRED' && !mainFile.value) {
    materialError.value = `正式提交前必须上传“${props.policy.main_material_name || '作品主文件'}”`
  }
  if (props.policy?.code_archive_mode === 'REQUIRED' && !codeFile.value) {
    materialError.value = '正式提交前必须上传代码 / 作品压缩包'
  }
  if (props.policy?.demo_video_mode === 'REQUIRED' && !draft.demo_video_url.trim()) {
    errors.demo_video_url = '请填写演示视频链接'
  }
  if (props.policy?.git_repo_mode === 'REQUIRED' && !draft.git_repo_url.trim()) {
    errors.git_repo_url = '请填写 Git 仓库地址'
  }
  return Object.values(errors).every((value) => !value) && !materialError.value
}

function validateUrl(field: 'demo_video_url' | 'git_repo_url'): void {
  const value = draft[field].trim()
  if (!value) return
  const maxLength = field === 'demo_video_url'
    ? props.policy?.demo_video_max_length ?? 1000
    : props.policy?.git_repo_max_length ?? 1000
  if (value.length > maxLength) {
    errors[field] = `链接不能超过 ${maxLength} 个字符`
    return
  }
  try {
    const parsed = new URL(value)
    if (!['http:', 'https:'].includes(parsed.protocol)) throw new Error()
  } catch {
    errors[field] = '请输入合法的 HTTP/HTTPS 链接'
  }
}

function clearFieldErrors(): void {
  for (const key of Object.keys(errors)) errors[key] = ''
  materialError.value = ''
}

async function beforeUpload(type: WorkFileType, file: File): Promise<boolean> {
  if (props.readOnly || operationBusy.value) return false
  const extension = file.name.split('.').pop()?.toLowerCase() ?? ''
  const extensions = type === 'MAIN_DOCUMENT'
    ? (props.policy?.main_material_extensions ?? 'pdf,doc,docx')
    : (props.policy?.code_archive_extensions ?? 'zip')
  if (!extensions.split(',').map((value) => value.trim()).includes(extension)) {
    ElMessage.warning(`文件格式不符合要求，允许：${extensions}`)
    return false
  }
  const maxMb = type === 'MAIN_DOCUMENT'
    ? (props.policy?.main_material_max_mb ?? 50)
    : (props.policy?.code_archive_max_mb ?? 500)
  if (file.size > maxMb * 1024 * 1024) {
    ElMessage.warning(`文件大小不能超过 ${maxMb} MB`)
    return false
  }
  return true
}

async function handleUpload(type: WorkFileType, options: UploadRequestOptions): Promise<void> {
  const file = options.file as File
  if (!(await beforeUpload(type, file))) {
    options.onError(new Error('文件校验未通过') as never)
    return
  }
  uploadingType.value = type
  uploadProgress[type] = 0
  materialError.value = ''
  try {
    await props.uploadAction(type, file, (percent) => {
      uploadProgress[type] = percent
    })
    options.onSuccess({})
  } catch (error) {
    const message = error instanceof Error ? error.message : '文件上传失败'
    materialError.value = message
    options.onError(error as never)
  } finally {
    uploadingType.value = null
  }
}

function handleMainUpload(options: UploadRequestOptions): Promise<void> {
  return handleUpload('MAIN_DOCUMENT', options)
}

function handleCodeUpload(options: UploadRequestOptions): Promise<void> {
  return handleUpload('CODE_ARCHIVE', options)
}

async function removeFile(type: WorkFileType): Promise<void> {
  if (props.readOnly || removingType.value || operationBusy.value) return
  removingType.value = type
  materialError.value = ''
  try {
    await props.removeFileAction(type)
  } catch (error) {
    materialError.value = error instanceof Error ? error.message : '移除附件失败'
  } finally {
    removingType.value = null
  }
}

async function downloadFile(fileId: string, fileName: string): Promise<void> {
  try {
    await props.downloadFileAction(fileId, fileName)
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '文件下载失败')
  }
}

function extensionAccept(type: WorkFileType): string {
  const extensions = type === 'MAIN_DOCUMENT'
    ? (props.policy?.main_material_extensions ?? 'pdf,doc,docx')
    : (props.policy?.code_archive_extensions ?? 'zip')
  return extensions.split(',').map((value) => `.${value.trim()}`).join(',')
}

function formatSize(size: number): string {
  if (size >= 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  if (size >= 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${size} B`
}
</script>

<template>
  <section class="submission-editor">
    <section class="editor-section">
      <div class="section-heading">
        <div>
          <p class="eyebrow">WORK CONTENT</p>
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
          <p class="eyebrow">MATERIALS</p>
          <h2>作品材料</h2>
          <p>文件上传成功后会立即关联到当前草稿，刷新后仍然保留。</p>
        </div>
      </div>
      <el-alert
        v-if="materialError"
        type="error"
        :title="materialError"
        :closable="false"
        show-icon
      />
      <div class="material-grid">
        <article v-if="mainPolicy" class="material-card">
          <div class="material-heading">
            <div>
              <h3>{{ mainPolicy.label }}</h3>
              <p>{{ policy?.main_material_extensions || 'pdf,doc,docx' }} · 最大 {{ policy?.main_material_max_mb || 50 }} MB</p>
            </div>
            <StatusTag :label="policy?.main_material_mode === 'REQUIRED' ? '必填' : '选填'" :tone="policy?.main_material_mode === 'REQUIRED' ? 'warning' : 'info'" />
          </div>
          <div v-if="mainFile" class="file-row">
            <div><strong>{{ mainFile.file_name }}</strong><span>{{ formatSize(mainFile.size) }}</span></div>
            <div class="file-actions">
              <el-button @click="downloadFile(mainFile.file_id, mainFile.file_name)">下载</el-button>
              <el-button v-if="!readOnly" type="danger" plain :loading="removingType === 'MAIN_DOCUMENT'" :disabled="operationBusy" @click="removeFile('MAIN_DOCUMENT')">移除</el-button>
            </div>
          </div>
          <el-upload
            v-if="!readOnly"
            :show-file-list="false"
            :accept="extensionAccept('MAIN_DOCUMENT')"
            :http-request="handleMainUpload"
            :disabled="operationBusy"
          >
            <el-button
              type="primary"
              plain
              :loading="uploadingType === 'MAIN_DOCUMENT'"
              :disabled="operationBusy"
            >
              {{ mainFile ? '替换文件' : '上传文件' }}
            </el-button>
          </el-upload>
          <el-progress
            v-if="uploadingType === 'MAIN_DOCUMENT'"
            :percentage="uploadProgress.MAIN_DOCUMENT"
          />
        </article>

        <article v-if="codePolicy" class="material-card">
          <div class="material-heading">
            <div>
              <h3>{{ WORK_MATERIAL_LABELS.CODE_ARCHIVE }}</h3>
              <p>ZIP · 最大 {{ policy?.code_archive_max_mb || 500 }} MB</p>
            </div>
            <StatusTag :label="policy?.code_archive_mode === 'REQUIRED' ? '必填' : '选填'" :tone="policy?.code_archive_mode === 'REQUIRED' ? 'warning' : 'info'" />
          </div>
          <div v-if="codeFile" class="file-row">
            <div><strong>{{ codeFile.file_name }}</strong><span>{{ formatSize(codeFile.size) }}</span></div>
            <div class="file-actions">
              <el-button @click="downloadFile(codeFile.file_id, codeFile.file_name)">下载</el-button>
              <el-button v-if="!readOnly" type="danger" plain :loading="removingType === 'CODE_ARCHIVE'" :disabled="operationBusy" @click="removeFile('CODE_ARCHIVE')">移除</el-button>
            </div>
          </div>
          <el-upload
            v-if="!readOnly"
            :show-file-list="false"
            :accept="extensionAccept('CODE_ARCHIVE')"
            :http-request="handleCodeUpload"
            :disabled="operationBusy"
          >
            <el-button
              type="primary"
              plain
              :loading="uploadingType === 'CODE_ARCHIVE'"
              :disabled="operationBusy"
            >
              {{ codeFile ? '替换文件' : '上传文件' }}
            </el-button>
          </el-upload>
          <el-progress
            v-if="uploadingType === 'CODE_ARCHIVE'"
            :percentage="uploadProgress.CODE_ARCHIVE"
          />
        </article>
      </div>
    </section>

    <section v-if="videoEnabled || repoEnabled" class="editor-section">
      <div class="section-heading">
        <div>
          <p class="eyebrow">LINKS</p>
          <h2>在线材料</h2>
          <p>平台只保存链接，不抓取视频或 Git 仓库内容。</p>
        </div>
      </div>
      <el-form label-position="top">
        <el-form-item
          v-if="videoEnabled"
          label="演示视频链接"
          :required="policy?.demo_video_mode === 'REQUIRED'"
          :error="errors.demo_video_url"
        >
          <el-input
            v-model="draft.demo_video_url"
            maxlength="1000"
            placeholder="https://"
            :disabled="controlsDisabled"
          />
        </el-form-item>
        <el-form-item
          v-if="repoEnabled"
          label="Git 仓库地址"
          :required="policy?.git_repo_mode === 'REQUIRED'"
          :error="errors.git_repo_url"
        >
          <el-input
            v-model="draft.git_repo_url"
            maxlength="1000"
            placeholder="https://github.com/..."
            :disabled="controlsDisabled"
          />
        </el-form-item>
      </el-form>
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

.section-heading .eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: .14em;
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
.field-hint {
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
