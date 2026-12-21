<script setup lang="ts">
/**
 * 动态作品材料行的新增/编辑抽屉，只编辑本地草稿，点“应用”后把值 emit 给 EditionMaterialsPanel。
 *
 * 【表单】FILE 类型只展示扩展名与大小上限；URL 类型只展示最大长度；切换类型时保留的无关字段由
 * empty/materialToForm/apply 规范化，避免把两套限制混在一行。selectedExtensions 是扩展名多选模型。
 *
 * 【校验】validate 对名称、排序、扩展名、文件大小/链接长度逐项生成字段错误；未通过不 emit、不关闭。
 * 【离开保护】savedSnapshot 记录打开时的表单 JSON，dirty 表示用户是否真的改过。requestClose 在脏时
 * 二次确认；父级 beforeClose 再统一处理抽屉动画/上报 dirty。这里只负责表单体验，最终合法性仍由后端。
 */
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import type {
  EditionWorkMaterial,
  WorkMaterialMode,
  WorkMaterialType,
  WorkMaterialVisibility,
} from '../../types/review'
import {
  WORK_MATERIAL_MODE_OPTIONS,
  WORK_MATERIAL_TYPE_OPTIONS,
  WORK_MATERIAL_VISIBILITY_OPTIONS,
} from '../../types/review'

const props = defineProps<{
  modelValue: boolean
  mode: 'create' | 'edit'
  initial: EditionWorkMaterial | null
  usedNames: string[]
  usedSorts: number[]
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  apply: [material: EditionWorkMaterial]
  closed: []
  'dirty-change': [value: boolean]
}>()

interface MaterialForm {
  material_name: string
  material_type: WorkMaterialType
  material_mode: WorkMaterialMode
  visibility: WorkMaterialVisibility
  sort_no: number
  allowed_extensions: string
  max_file_size_mb: number
  max_length: number
}

const FILE_FORMAT_OPTIONS = [
  { value: 'pdf', label: 'PDF 文档（.pdf）' },
  { value: 'doc', label: 'Word 文档（.doc）' },
  { value: 'docx', label: 'Word 文档（.docx）' },
  { value: 'xls', label: 'Excel 表格（.xls）' },
  { value: 'xlsx', label: 'Excel 表格（.xlsx）' },
  { value: 'ppt', label: 'PowerPoint 演示文稿（.ppt）' },
  { value: 'pptx', label: 'PowerPoint 演示文稿（.pptx）' },
  { value: 'zip', label: 'ZIP 压缩包（.zip）' },
  { value: 'png', label: 'PNG 图片（.png）' },
  { value: 'jpg', label: 'JPG 图片（.jpg）' },
  { value: 'jpeg', label: 'JPEG 图片（.jpeg）' },
  { value: 'gif', label: 'GIF 图片（.gif）' },
  { value: 'mp4', label: 'MP4 视频（.mp4）' },
] as const

const SUPPORTED_FILE_EXTENSIONS = new Set<string>(
  FILE_FORMAT_OPTIONS.map((item) => item.value),
)

const form = ref<MaterialForm>(emptyForm())
const savedSnapshot = ref('')
const nameInput = ref<{ focus: () => void } | null>(null)
const errors = ref({ name: '', sort: '', extensions: '', size: '', length: '' })
const selectedExtensions = computed<string[]>({
  get: () => normalizeExtensions(form.value.allowed_extensions).split(',').filter(Boolean),
  set: (values) => {
    form.value.allowed_extensions = normalizeExtensions(values.join(','))
  },
})

// 通过稳定序列化比较判断是否有未应用修改，防止误关丢失输入。
const dirty = computed(() => serialize(form.value) !== savedSnapshot.value)
const title = computed(() => props.mode === 'create' ? '新增作品材料' : '编辑作品材料')

watch(
  [dirty, () => props.modelValue],
  ([value, visible]) => emit('dirty-change', visible && value),
  { immediate: true },
)

watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) return
    form.value = materialToForm(props.initial)
    savedSnapshot.value = serialize(form.value)
    errors.value = { name: '', sort: '', extensions: '', size: '', length: '' }
  },
)

watch(
  () => form.value.material_type,
  (type) => {
    if (type === 'FILE') {
      if (!form.value.allowed_extensions) form.value.allowed_extensions = 'pdf,doc,docx'
      if (form.value.max_file_size_mb < 1) form.value.max_file_size_mb = 50
    } else if (form.value.max_length < 1) {
      form.value.max_length = 500
    }
  },
)

/** 关闭前检查 dirty；有未应用修改先请用户确认，确认后才通过父级关闭流程。 */
async function requestClose(): Promise<void> {
  if (!dirty.value) {
    emit('update:modelValue', false)
    return
  }
  try {
    await ElMessageBox.confirm(
      '当前修改还没有加入材料清单，关闭后会丢失。是否继续？',
      '放弃未保存修改？',
      {
        type: 'warning',
        confirmButtonText: '放弃修改',
        cancelButtonText: '继续编辑',
      },
    )
    emit('update:modelValue', false)
  } catch {
    // 用户选择继续编辑。
  }
}

function beforeClose(done: () => void): void {
  if (!dirty.value) {
    done()
    return
  }
  void ElMessageBox.confirm(
    '当前修改还没有加入材料清单，关闭后会丢失。是否继续？',
    '放弃未保存修改？',
    {
      type: 'warning',
      confirmButtonText: '放弃修改',
      cancelButtonText: '继续编辑',
    },
  ).then(done).catch(() => undefined)
}

/** 校验名称/排序/扩展名/大小或长度，返回布尔值并把具体错误写入 errors；只做前端快速反馈。 */
function validate(): boolean {
  const nextErrors = { name: '', sort: '', extensions: '', size: '', length: '' }
  const name = form.value.material_name.trim()
  if (!name) nextErrors.name = '请输入材料名称'
  else if (name.length > 100) nextErrors.name = '材料名称不能超过 100 个字符'
  else if (props.usedNames.includes(name)) nextErrors.name = '材料名称不能重复'

  if (!Number.isInteger(form.value.sort_no)
    || form.value.sort_no < 1
    || form.value.sort_no > 20) {
    nextErrors.sort = '显示顺序必须为 1～20 的整数'
  } else if (props.usedSorts.includes(form.value.sort_no)) {
    nextErrors.sort = '显示顺序不能重复'
  }

  if (form.value.material_type === 'FILE') {
    const extensions = normalizeExtensions(form.value.allowed_extensions)
    const values = extensions.split(',').filter(Boolean)
    if (!values.length) nextErrors.extensions = '请至少选择一种允许上传的文件格式'
    else if (values.length > 20) nextErrors.extensions = '最多选择 20 种文件格式'
    else if (values.some((value) => !SUPPORTED_FILE_EXTENSIONS.has(value))) {
      nextErrors.extensions = '包含不支持的文件格式'
    } else if (extensions.length > 128) {
      nextErrors.extensions = '文件格式设置不能超过 128 个字符'
    }
    if (!Number.isFinite(form.value.max_file_size_mb)
      || form.value.max_file_size_mb <= 0
      || form.value.max_file_size_mb > 5120) {
      nextErrors.size = '单个文件大小需在 0～5120 MB 之间'
    }
  } else if (!Number.isInteger(form.value.max_length)
    || form.value.max_length < 1
    || form.value.max_length > 1000) {
    nextErrors.length = '链接长度必须为 1～1000 个字符'
  }

  errors.value = nextErrors
  return Object.values(nextErrors).every((value) => !value)
}

/** 校验通过后规范化扩展名和类型专属字段，emit 一份新 material；不直接修改父数组。 */
function apply(): void {
  if (!validate()) return
  const type = form.value.material_type
  emit('apply', {
    id: props.initial?.id ?? '',
    material_name: form.value.material_name.trim(),
    material_type: type,
    material_mode: form.value.material_mode,
    visibility: form.value.visibility,
    sort_no: form.value.sort_no,
    allowed_extensions: type === 'FILE'
      ? normalizeExtensions(form.value.allowed_extensions)
      : null,
    max_file_size_bytes: type === 'FILE'
      ? Math.round(form.value.max_file_size_mb * 1024 * 1024)
      : null,
    max_length: type === 'URL' ? form.value.max_length : null,
  })
  savedSnapshot.value = serialize(form.value)
  emit('update:modelValue', false)
}

function focusName(): void {
  void nextTick(() => nameInput.value?.focus())
}

function emptyForm(): MaterialForm {
  return {
    material_name: '',
    material_type: 'FILE',
    material_mode: 'OPTIONAL',
    visibility: 'BLIND_REVIEW',
    sort_no: 1,
    allowed_extensions: 'pdf,doc,docx',
    max_file_size_mb: 50,
    max_length: 500,
  }
}

function materialToForm(material: EditionWorkMaterial | null): MaterialForm {
  if (!material) return emptyForm()
  return {
    material_name: material.material_name,
    material_type: material.material_type,
    material_mode: material.material_mode,
    visibility: material.visibility,
    sort_no: material.sort_no,
    allowed_extensions: material.allowed_extensions ?? 'pdf,doc,docx',
    max_file_size_mb: material.max_file_size_bytes
      ? Math.max(1, Math.round(material.max_file_size_bytes / 1024 / 1024))
      : 50,
    max_length: material.max_length ?? 500,
  }
}

function normalizeExtensions(value: string): string {
  return [...new Set(
    value
      .split(',')
      .map((item) => item.trim().replace(/^\./, '').toLowerCase())
      .filter(Boolean),
  )].join(',')
}

function serialize(value: MaterialForm): string {
  return JSON.stringify({
    ...value,
    material_name: value.material_name.trim(),
    allowed_extensions: normalizeExtensions(value.allowed_extensions),
  })
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    append-to-body
    class="config-editor-drawer material-editor-drawer"
    size="min(560px, 100vw)"
    :with-header="false"
    :before-close="beforeClose"
    :close-on-click-modal="!dirty"
    :close-on-press-escape="true"
    @opened="focusName"
    @closed="emit('closed')"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="editor-shell">
      <header class="editor-header">
        <div>
          <h2>{{ title }}</h2>
          <p>确认后先加入材料清单；全部材料调整完后，请在页面底部保存。</p>
        </div>
        <el-button text aria-label="关闭材料编辑" @click="requestClose">×</el-button>
      </header>

      <div class="editor-body">
        <el-form label-position="top" @submit.prevent>
          <el-form-item label="材料名称" required :error="errors.name">
            <el-input
              ref="nameInput"
              v-model="form.material_name"
              maxlength="100"
              show-word-limit
              placeholder="例如：参赛论文"
              @input="errors.name = ''"
            />
          </el-form-item>

          <el-form-item label="材料类型" required>
            <el-radio-group v-model="form.material_type" class="choice-grid">
              <el-radio-button
                v-for="option in WORK_MATERIAL_TYPE_OPTIONS"
                :key="option.value"
                :value="option.value"
              >
                {{ option.label }}
              </el-radio-button>
            </el-radio-group>
            <p class="field-hint">
              {{ WORK_MATERIAL_TYPE_OPTIONS.find((item) => item.value === form.material_type)?.description }}
            </p>
          </el-form-item>

          <el-form-item label="提交要求" required>
            <el-radio-group v-model="form.material_mode" class="choice-grid">
              <el-radio-button
                v-for="option in WORK_MATERIAL_MODE_OPTIONS"
                :key="option.value"
                :value="option.value"
              >
                {{ option.label }}
              </el-radio-button>
            </el-radio-group>
          </el-form-item>

          <el-form-item label="评委可见范围" required>
            <el-select v-model="form.visibility" class="full-width">
              <el-option
                v-for="option in WORK_MATERIAL_VISIBILITY_OPTIONS"
                :key="option.value"
                :label="option.label"
                :value="option.value"
              >
                <div class="option-copy">
                  <strong>{{ option.label }}</strong>
                  <small>{{ option.description }}</small>
                </div>
              </el-option>
            </el-select>
          </el-form-item>

          <el-form-item label="显示顺序" required :error="errors.sort">
            <el-input-number
              v-model="form.sort_no"
              class="full-width"
              :min="1"
              :max="20"
              controls-position="right"
              @change="errors.sort = ''"
            />
          </el-form-item>

          <template v-if="form.material_type === 'FILE'">
            <el-form-item label="允许格式" required :error="errors.extensions">
              <el-select
                v-model="selectedExtensions"
                class="full-width"
                multiple
                placeholder="请选择允许的文件格式"
                @change="errors.extensions = ''"
              >
                <el-option
                  v-for="option in FILE_FORMAT_OPTIONS"
                  :key="option.value"
                  :label="option.label"
                  :value="option.value"
                />
              </el-select>
              <p class="field-hint">
                可同时选择多种格式；学生只能上传已选择的类型。
              </p>
            </el-form-item>
            <el-form-item label="单个文件最大大小（MB）" required :error="errors.size">
              <el-input-number
                v-model="form.max_file_size_mb"
                class="full-width"
                :min="1"
                :max="5120"
                controls-position="right"
                @change="errors.size = ''"
              />
            </el-form-item>
          </template>

          <el-form-item v-else label="链接最多可填写多少字" required :error="errors.length">
            <el-input-number
              v-model="form.max_length"
              class="full-width"
              :min="1"
              :max="1000"
              controls-position="right"
              @change="errors.length = ''"
            />
          </el-form-item>
        </el-form>
      </div>

      <footer class="editor-footer">
        <el-button @click="requestClose">取消</el-button>
        <el-button type="primary" @click="apply">
          {{ mode === 'create' ? '加入清单' : '更新清单' }}
        </el-button>
      </footer>
    </div>
  </el-drawer>
</template>

<style scoped>
.editor-shell {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
}

.editor-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.editor-header h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.editor-header p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.editor-header :deep(.el-button) {
  width: 44px;
  min-width: 44px;
  padding: 0;
  font-size: var(--font-size-xl);
}

.editor-body {
  min-height: 0;
  flex: 1 1 auto;
  overflow-y: auto;
  padding: var(--space-6);
}

.editor-footer {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
  padding: var(--space-4) var(--space-6);
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.choice-grid {
  display: grid;
  width: 100%;
  grid-template-columns: repeat(3, minmax(0, 1fr));
}

.choice-grid :deep(.el-radio-button__inner) {
  width: 100%;
  min-height: 44px;
  padding-inline: var(--space-2);
  line-height: 44px;
}

.full-width {
  width: 100%;
}

.field-hint {
  margin: var(--space-2) 0 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.option-copy {
  display: grid;
  gap: 2px;
  padding: var(--space-1) 0;
}

.option-copy small {
  color: var(--color-text-muted);
}

:global(.material-editor-drawer .el-drawer__body) {
  display: flex;
  height: 100%;
  min-height: 0;
  flex-direction: column;
  padding: 0;
  overflow: hidden;
}

@media (max-width: 640px) {
  .editor-header,
  .editor-body,
  .editor-footer {
    padding-inline: var(--space-4);
  }

  .editor-footer .el-button {
    flex: 1 1 0;
  }
}
</style>
