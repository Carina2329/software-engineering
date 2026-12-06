<script setup lang="ts">
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createContestIdempotencyKey,
  getContestErrorMessage,
  getEditionWorkPolicyForManage,
  updateEditionWorkPolicy,
} from '../../api/contest'
import {
  WORK_MATERIAL_MODE_OPTIONS,
} from '../../types/contest'
import type {
  EditionWorkPolicy,
  WorkMaterialMode,
} from '../../types/contest'
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'

interface PolicyForm {
  version: number
  mainMaterialMode: WorkMaterialMode
  mainMaterialName: string
  mainMaterialExtensions: string
  mainMaterialMaxMb: number
  codeArchiveMode: WorkMaterialMode
  codeArchiveMaxMb: number
  demoVideoMode: WorkMaterialMode
  demoVideoMaxLength: number
  gitRepoMode: WorkMaterialMode
  gitRepoMaxLength: number
}

interface PolicyErrors {
  mainMaterialName: string
  mainMaterialExtensions: string
  mainMaterialMaxMb: string
  codeArchiveMaxMb: string
  demoVideoMaxLength: string
  gitRepoMaxLength: string
}

const props = withDefaults(defineProps<{
  editionId: string
  readOnly?: boolean
}>(), {
  readOnly: false,
})

const emit = defineEmits<{
  saved: [policy: EditionWorkPolicy]
}>()

const loading = ref(false)
const loadError = ref('')
const saveError = ref('')
const saving = ref(false)
const policy = ref<EditionWorkPolicy | null>(null)
const savedSnapshot = ref('')
const form = reactive<PolicyForm>(emptyForm())
const errors = reactive<PolicyErrors>(emptyErrors())

const editable = computed(() =>
  Boolean(policy.value && !policy.value.config_frozen && !props.readOnly),
)
const controlsDisabled = computed(() => !editable.value || saving.value)
const dirty = computed(() =>
  Boolean(policy.value && serialize(form) !== savedSnapshot.value),
)
const policyStateLabel = computed(() => {
  if (policy.value?.config_frozen) return '已冻结'
  if (props.readOnly) return '只读'
  return '可编辑'
})
const policyStateTone = computed<'success' | 'warning' | 'info'>(() => {
  if (policy.value?.config_frozen) return 'warning'
  if (props.readOnly) return 'info'
  return 'success'
})
const activeMainMode = computed(() =>
  WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === form.mainMaterialMode),
)
const activeCodeMode = computed(() =>
  WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === form.codeArchiveMode),
)
const activeVideoMode = computed(() =>
  WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === form.demoVideoMode),
)
const activeRepoMode = computed(() =>
  WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === form.gitRepoMode),
)

onMounted(load)

watch(form, () => {
  saveError.value = ''
}, { deep: true })

watch(() => form.mainMaterialMode, () => {
  errors.mainMaterialName = ''
  errors.mainMaterialExtensions = ''
  errors.mainMaterialMaxMb = ''
})
watch(() => form.mainMaterialName, () => { errors.mainMaterialName = '' })
watch(() => form.mainMaterialExtensions, () => { errors.mainMaterialExtensions = '' })
watch(() => form.mainMaterialMaxMb, () => { errors.mainMaterialMaxMb = '' })
watch(() => form.codeArchiveMode, () => { errors.codeArchiveMaxMb = '' })
watch(() => form.codeArchiveMaxMb, () => { errors.codeArchiveMaxMb = '' })
watch(() => form.demoVideoMode, () => { errors.demoVideoMaxLength = '' })
watch(() => form.demoVideoMaxLength, () => { errors.demoVideoMaxLength = '' })
watch(() => form.gitRepoMode, () => { errors.gitRepoMaxLength = '' })
watch(() => form.gitRepoMaxLength, () => { errors.gitRepoMaxLength = '' })

async function load(): Promise<void> {
  if (!props.editionId) return
  loading.value = true
  loadError.value = ''
  saveError.value = ''
  try {
    const data = await getEditionWorkPolicyForManage(props.editionId)
    policy.value = data
    Object.assign(form, policyToForm(data))
    savedSnapshot.value = serialize(form)
  } catch (error) {
    loadError.value = getContestErrorMessage(error, '作品材料要求加载失败')
  } finally {
    loading.value = false
  }
}

async function save(): Promise<void> {
  if (!policy.value || !editable.value || saving.value) return
  clearErrors()
  saveError.value = ''
  if (!validate()) return

  saving.value = true
  try {
    const updated = await updateEditionWorkPolicy(
      props.editionId,
      {
        version: form.version,
        main_material_mode: form.mainMaterialMode,
        main_material_name: form.mainMaterialMode === 'DISABLED'
          ? null : form.mainMaterialName.trim(),
        main_material_extensions: form.mainMaterialMode === 'DISABLED'
          ? null : normalizeExtensions(form.mainMaterialExtensions),
        main_material_max_mb: form.mainMaterialMode === 'DISABLED'
          ? null : form.mainMaterialMaxMb,
        code_archive_mode: form.codeArchiveMode,
        code_archive_extensions: form.codeArchiveMode === 'DISABLED' ? null : 'zip',
        code_archive_max_mb: form.codeArchiveMode === 'DISABLED'
          ? null : form.codeArchiveMaxMb,
        demo_video_mode: form.demoVideoMode,
        demo_video_max_length: form.demoVideoMode === 'DISABLED'
          ? null : form.demoVideoMaxLength,
        git_repo_mode: form.gitRepoMode,
        git_repo_max_length: form.gitRepoMode === 'DISABLED'
          ? null : form.gitRepoMaxLength,
      },
      createContestIdempotencyKey(),
    )
    policy.value = updated
    Object.assign(form, policyToForm(updated))
    savedSnapshot.value = serialize(form)
    ElMessage.success('作品材料要求已保存')
    emit('saved', updated)
  } catch (error) {
    saveError.value = getContestErrorMessage(error, '作品材料要求保存失败')
  } finally {
    saving.value = false
  }
}

function validate(): boolean {
  if (form.mainMaterialMode !== 'DISABLED') {
    const name = form.mainMaterialName.trim()
    if (!name) errors.mainMaterialName = '请输入作品主文件名称'
    else if (name.length > 64) errors.mainMaterialName = '名称不能超过 64 个字符'

    const extensions = normalizeExtensions(form.mainMaterialExtensions)
    const values = extensions.split(',').filter(Boolean)
    if (!values.length) {
      errors.mainMaterialExtensions = '请至少配置一种文件格式'
    } else if (values.some((value) => !['pdf', 'doc', 'docx'].includes(value))) {
      errors.mainMaterialExtensions = '一期仅支持 PDF、DOC、DOCX'
    }
    if (!validRange(form.mainMaterialMaxMb, 1, 5000)) {
      errors.mainMaterialMaxMb = '文件大小必须在 1 到 5000 MB 之间'
    }
  }
  if (form.codeArchiveMode !== 'DISABLED' && !validRange(form.codeArchiveMaxMb, 1, 5000)) {
    errors.codeArchiveMaxMb = '代码包大小必须在 1 到 5000 MB 之间'
  }
  if (form.demoVideoMode !== 'DISABLED' && !validRange(form.demoVideoMaxLength, 1, 1000)) {
    errors.demoVideoMaxLength = '链接长度必须在 1 到 1000 个字符之间'
  }
  if (form.gitRepoMode !== 'DISABLED' && !validRange(form.gitRepoMaxLength, 1, 1000)) {
    errors.gitRepoMaxLength = '链接长度必须在 1 到 1000 个字符之间'
  }
  return Object.values(errors).every((value) => !value)
}

function validRange(value: number, minimum: number, maximum: number): boolean {
  return Number.isInteger(value) && value >= minimum && value <= maximum
}

function normalizeExtensions(value: string): string {
  return [...new Set(
    value
      .split(',')
      .map((item) => item.trim().replace(/^\./, '').toLowerCase())
      .filter(Boolean),
  )].join(',')
}

function modeTone(mode: WorkMaterialMode): 'info' | 'warning' | 'success' {
  if (mode === 'DISABLED') return 'info'
  if (mode === 'OPTIONAL') return 'warning'
  return 'success'
}

function modeLabel(mode: WorkMaterialMode): string {
  return WORK_MATERIAL_MODE_OPTIONS.find((item) => item.value === mode)?.label ?? mode
}

function clearErrors(): void {
  Object.assign(errors, emptyErrors())
}

function policyToForm(value: EditionWorkPolicy): PolicyForm {
  return {
    version: value.version,
    mainMaterialMode: value.main_material_mode,
    mainMaterialName: value.main_material_name ?? '作品主文件',
    mainMaterialExtensions: value.main_material_extensions ?? 'pdf,doc,docx',
    mainMaterialMaxMb: value.main_material_max_mb ?? 50,
    codeArchiveMode: value.code_archive_mode,
    codeArchiveMaxMb: value.code_archive_max_mb ?? 500,
    demoVideoMode: value.demo_video_mode,
    demoVideoMaxLength: value.demo_video_max_length ?? 1000,
    gitRepoMode: value.git_repo_mode,
    gitRepoMaxLength: value.git_repo_max_length ?? 500,
  }
}

function emptyForm(): PolicyForm {
  return {
    version: 0,
    mainMaterialMode: 'OPTIONAL',
    mainMaterialName: '作品主文件',
    mainMaterialExtensions: 'pdf,doc,docx',
    mainMaterialMaxMb: 50,
    codeArchiveMode: 'OPTIONAL',
    codeArchiveMaxMb: 500,
    demoVideoMode: 'OPTIONAL',
    demoVideoMaxLength: 1000,
    gitRepoMode: 'OPTIONAL',
    gitRepoMaxLength: 500,
  }
}

function emptyErrors(): PolicyErrors {
  return {
    mainMaterialName: '',
    mainMaterialExtensions: '',
    mainMaterialMaxMb: '',
    codeArchiveMaxMb: '',
    demoVideoMaxLength: '',
    gitRepoMaxLength: '',
  }
}

function serialize(value: PolicyForm): string {
  return JSON.stringify({
    ...value,
    mainMaterialName: value.mainMaterialName.trim(),
    mainMaterialExtensions: normalizeExtensions(value.mainMaterialExtensions),
  })
}
</script>

<template>
  <section class="work-policy-editor" aria-labelledby="work-policy-title">
    <PageState
      v-if="loading"
      state="loading"
      loading-text="正在加载作品材料要求"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="作品材料要求加载失败"
      :description="loadError"
      @retry="load"
    />

    <template v-else-if="policy">
      <header class="policy-heading">
        <div class="policy-heading__copy">
          <p class="policy-eyebrow">WORK MATERIALS</p>
          <h2 id="work-policy-title">作品材料要求</h2>
          <p>
            报名表在报名阶段在线填写，不在这里配置。这里只设置正式提交作品时需要上传或填写的材料。
          </p>
        </div>
        <div class="policy-heading__actions">
          <StatusTag
            :label="policyStateLabel"
            :tone="policyStateTone"
          />
        </div>
      </header>

      <el-alert
        v-if="policy.config_frozen"
        type="warning"
        show-icon
        :closable="false"
        title="该届次已有作品数据，作品材料配置已冻结"
        description="如需纠正错误配置，请走专项管理员更正流程；本页面不能直接修改。"
      />
      <el-alert
        v-else-if="readOnly"
        type="info"
        show-icon
        :closable="false"
        title="当前届次为只读状态"
        description="仍可查看材料要求，但不能再保存修改。"
      />
      <el-alert
        v-if="saveError"
        type="error"
        show-icon
        :closable="false"
        :title="saveError"
      />

      <el-form label-position="top" class="policy-form" :aria-busy="saving">
        <div class="material-grid">
          <section class="material-card">
            <div class="material-card__heading">
              <div>
                <h3>主作品文件</h3>
                <p>例如参赛论文、项目申报书、作品说明书或设计方案。</p>
              </div>
              <StatusTag
                :label="modeLabel(form.mainMaterialMode)"
                :tone="modeTone(form.mainMaterialMode)"
              />
            </div>
            <el-form-item label="材料模式" required>
              <el-radio-group v-model="form.mainMaterialMode" class="mode-options" :disabled="controlsDisabled">
                <el-radio-button
                  v-for="option in WORK_MATERIAL_MODE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </el-radio-button>
              </el-radio-group>
              <p class="mode-description">{{ activeMainMode?.description }}</p>
            </el-form-item>
            <template v-if="form.mainMaterialMode !== 'DISABLED'">
              <el-form-item label="材料名称" required :error="errors.mainMaterialName">
                <el-input
                  v-model="form.mainMaterialName"
                  maxlength="64"
                  show-word-limit
                  placeholder="例如：参赛论文"
                  :disabled="controlsDisabled"
                />
              </el-form-item>
              <div class="field-grid">
                <el-form-item label="允许格式" required :error="errors.mainMaterialExtensions">
                  <el-input
                    v-model="form.mainMaterialExtensions"
                    placeholder="pdf,doc,docx"
                    :disabled="controlsDisabled"
                  />
                  <p class="field-hint">一期支持 PDF、DOC、DOCX，用英文逗号分隔。</p>
                </el-form-item>
                <el-form-item label="文件大小上限（MB）" required :error="errors.mainMaterialMaxMb">
                  <el-input-number
                    v-model="form.mainMaterialMaxMb"
                    :min="1"
                    :max="5000"
                    controls-position="right"
                    :disabled="controlsDisabled"
                  />
                </el-form-item>
              </div>
            </template>
          </section>

          <section class="material-card">
            <div class="material-card__heading">
              <div>
                <h3>代码 / 作品压缩包</h3>
                <p>用于需要提交完整代码、工程或可运行成果的比赛。</p>
              </div>
              <StatusTag
                :label="modeLabel(form.codeArchiveMode)"
                :tone="modeTone(form.codeArchiveMode)"
              />
            </div>
            <el-form-item label="材料模式" required>
              <el-radio-group v-model="form.codeArchiveMode" class="mode-options" :disabled="controlsDisabled">
                <el-radio-button
                  v-for="option in WORK_MATERIAL_MODE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </el-radio-button>
              </el-radio-group>
              <p class="mode-description">{{ activeCodeMode?.description }}</p>
            </el-form-item>
            <div v-if="form.codeArchiveMode !== 'DISABLED'" class="field-grid">
              <el-form-item label="允许格式">
                <el-tag type="info" effect="plain">ZIP</el-tag>
                <p class="field-hint">一期代码包只接受 ZIP。</p>
              </el-form-item>
              <el-form-item label="文件大小上限（MB）" required :error="errors.codeArchiveMaxMb">
                <el-input-number
                  v-model="form.codeArchiveMaxMb"
                  :min="1"
                  :max="5000"
                  controls-position="right"
                  :disabled="controlsDisabled"
                />
              </el-form-item>
            </div>
          </section>

          <section class="material-card">
            <div class="material-card__heading">
              <div>
                <h3>演示视频链接</h3>
                <p>学生填写 HTTP/HTTPS 链接，不把视频文件上传到平台。</p>
              </div>
              <StatusTag
                :label="modeLabel(form.demoVideoMode)"
                :tone="modeTone(form.demoVideoMode)"
              />
            </div>
            <el-form-item label="材料模式" required>
              <el-radio-group v-model="form.demoVideoMode" class="mode-options" :disabled="controlsDisabled">
                <el-radio-button
                  v-for="option in WORK_MATERIAL_MODE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </el-radio-button>
              </el-radio-group>
              <p class="mode-description">{{ activeVideoMode?.description }}</p>
            </el-form-item>
            <el-form-item
              v-if="form.demoVideoMode !== 'DISABLED'"
              label="链接最大长度"
              required
              :error="errors.demoVideoMaxLength"
            >
              <el-input-number
                v-model="form.demoVideoMaxLength"
                :min="1"
                :max="1000"
                controls-position="right"
                :disabled="controlsDisabled"
              />
              <p class="field-hint">限制学生填写 URL 的字符数。</p>
            </el-form-item>
          </section>

          <section class="material-card">
            <div class="material-card__heading">
              <div>
                <h3>Git 仓库地址</h3>
                <p>学生填写可访问的 HTTP/HTTPS 仓库地址，由队长负责提交。</p>
              </div>
              <StatusTag
                :label="modeLabel(form.gitRepoMode)"
                :tone="modeTone(form.gitRepoMode)"
              />
            </div>
            <el-form-item label="材料模式" required>
              <el-radio-group v-model="form.gitRepoMode" class="mode-options" :disabled="controlsDisabled">
                <el-radio-button
                  v-for="option in WORK_MATERIAL_MODE_OPTIONS"
                  :key="option.value"
                  :value="option.value"
                >
                  {{ option.label }}
                </el-radio-button>
              </el-radio-group>
              <p class="mode-description">{{ activeRepoMode?.description }}</p>
            </el-form-item>
            <el-form-item
              v-if="form.gitRepoMode !== 'DISABLED'"
              label="链接最大长度"
              required
              :error="errors.gitRepoMaxLength"
            >
              <el-input-number
                v-model="form.gitRepoMaxLength"
                :min="1"
                :max="1000"
                controls-position="right"
                :disabled="controlsDisabled"
              />
              <p class="field-hint">限制学生填写仓库 URL 的字符数。</p>
            </el-form-item>
          </section>
        </div>
      </el-form>

      <div v-if="editable" class="policy-form-actions">
        <div class="policy-form-actions__copy">
          <strong>只保存作品材料要求</strong>
          <span>这里不会保存抽屉中的届次时间、人数或赛道配置。</span>
        </div>
        <div class="policy-form-actions__buttons">
          <StatusTag
            :label="dirty ? '有未保存修改' : '已保存'"
            :tone="dirty ? 'warning' : 'info'"
          />
          <el-button
            type="primary"
            :loading="saving"
            :disabled="saving || !dirty"
            @click="save"
          >
            保存材料要求
          </el-button>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.work-policy-editor {
  display: grid;
  gap: var(--space-4);
  min-width: 0;
}

.policy-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.policy-heading__copy {
  min-width: 0;
}

.policy-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.policy-heading p {
  max-width: 64ch;
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.policy-heading .policy-eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: .14em;
}

.policy-heading__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.policy-heading__actions :deep(.el-button) {
  min-height: 44px;
}

.policy-form-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.policy-form-actions__copy {
  display: grid;
  gap: var(--space-1);
}

.policy-form-actions__copy strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.policy-form-actions__copy span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.policy-form-actions__buttons {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.policy-form-actions__buttons :deep(.el-button) {
  min-height: 44px;
}

.policy-form {
  min-width: 0;
}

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
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.material-card__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  padding-bottom: var(--space-3);
  border-bottom: 1px solid var(--color-border-light);
}

.material-card h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.material-card__heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.policy-form :deep(.el-form-item) {
  margin-bottom: 0;
}

.policy-form :deep(.el-form-item__label) {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
}

.mode-options {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  width: 100%;
}

.mode-options :deep(.el-radio-button) {
  min-width: 0;
}

.mode-options :deep(.el-radio-button__inner) {
  width: 100%;
  min-height: 44px;
  padding-inline: var(--space-2);
  line-height: 44px;
}

.mode-options :deep(.el-radio-button__original-radio:focus-visible + .el-radio-button__inner) {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.mode-description,
.field-hint {
  margin: var(--space-2) 0 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.field-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
}

.work-policy-editor :deep(.el-input-number) {
  width: 100%;
}

.work-policy-editor :deep(.page-state .el-button) {
  min-height: 44px;
}

@media (max-width: 960px) {
  .material-grid {
    grid-template-columns: 1fr;
  }
}

@media (max-width: 640px) {
  .policy-heading {
    flex-direction: column;
  }

  .policy-heading__actions {
    width: 100%;
    justify-content: flex-start;
  }

  .policy-heading__actions :deep(.el-button) {
    flex: 1 1 100%;
  }

  .policy-form-actions {
    align-items: stretch;
    flex-direction: column;
  }

  .policy-form-actions__buttons {
    justify-content: flex-start;
  }

  .policy-form-actions__buttons :deep(.el-button) {
    flex: 1 1 100%;
  }

  .mode-options,
  .field-grid {
    grid-template-columns: 1fr;
  }
}
</style>
