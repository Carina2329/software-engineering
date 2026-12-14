<script setup lang="ts">
import { computed, nextTick, ref, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import type { ReviewRubric } from '../../types/review'

const props = withDefaults(defineProps<{
  modelValue: boolean
  mode: 'create' | 'edit'
  initial: ReviewRubric | null
  usedNames: string[]
  usedSorts: number[]
  submitting?: boolean
  submitError?: string
}>(), {
  submitting: false,
  submitError: '',
})

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  submit: [rubric: {
    dimension_name: string
    weight: string
    description: string | null
    sort_no: number
    version: number | null
  }]
  closed: []
  'dirty-change': [value: boolean]
}>()

interface RubricForm {
  dimension_name: string
  weight: string
  description: string
  sort_no: number
  version: number | null
}

const form = ref<RubricForm>(emptyForm())
const savedSnapshot = ref('')
const nameInput = ref<{ focus: () => void } | null>(null)
const errors = ref({ name: '', weight: '', sort: '' })

const title = computed(() => props.mode === 'create' ? '新增评分维度' : '编辑评分维度')
const dirty = computed(() => serialize(form.value) !== savedSnapshot.value)

watch(
  [dirty, () => props.modelValue],
  ([value, visible]) => emit('dirty-change', visible && value),
  { immediate: true },
)

watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) return
    form.value = rubricToForm(props.initial)
    savedSnapshot.value = serialize(form.value)
    errors.value = { name: '', weight: '', sort: '' }
  },
)

async function requestClose(): Promise<void> {
  if (props.submitting) return
  if (!dirty.value) {
    emit('update:modelValue', false)
    return
  }
  try {
    await ElMessageBox.confirm(
      '当前评分维度尚未提交，关闭后将丢失本次修改。',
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
  if (props.submitting) return
  if (!dirty.value) {
    done()
    return
  }
  void ElMessageBox.confirm(
    '当前评分维度尚未提交，关闭后将丢失本次修改。',
    '放弃未保存修改？',
    {
      type: 'warning',
      confirmButtonText: '放弃修改',
      cancelButtonText: '继续编辑',
    },
  ).then(done).catch(() => undefined)
}

function validate(): boolean {
  const nextErrors = { name: '', weight: '', sort: '' }
  const name = form.value.dimension_name.trim()
  if (!name) nextErrors.name = '请输入维度名称'
  else if (name.length > 64) nextErrors.name = '维度名称不能超过 64 个字符'
  else if (props.usedNames.includes(name)) nextErrors.name = '维度名称不能重复'

  const weight = Number(form.value.weight)
  if (!/^\d{1,3}(\.\d{1,2})?$/.test(form.value.weight.trim())
    || !Number.isFinite(weight)
    || weight < 0.01
    || weight > 100) {
    nextErrors.weight = '权重必须在 0.01～100 之间，最多两位小数'
  }

  if (!Number.isInteger(form.value.sort_no)
    || form.value.sort_no < 1
    || form.value.sort_no > 10) {
    nextErrors.sort = '排序号必须为 1～10 的整数'
  } else if (props.usedSorts.includes(form.value.sort_no)) {
    nextErrors.sort = '排序号不能重复'
  }

  errors.value = nextErrors
  return Object.values(nextErrors).every((value) => !value)
}

function submit(): void {
  if (props.submitting || !validate()) return
  emit('submit', {
    dimension_name: form.value.dimension_name.trim(),
    weight: Number(form.value.weight).toFixed(2),
    description: form.value.description.trim() || null,
    sort_no: form.value.sort_no,
    version: form.value.version,
  })
}

function focusName(): void {
  void nextTick(() => nameInput.value?.focus())
}

function emptyForm(): RubricForm {
  return {
    dimension_name: '',
    weight: '20.00',
    description: '',
    sort_no: 1,
    version: null,
  }
}

function rubricToForm(rubric: ReviewRubric | null): RubricForm {
  if (!rubric) return emptyForm()
  return {
    dimension_name: rubric.dimension_name,
    weight: rubric.weight,
    description: rubric.description ?? '',
    sort_no: rubric.sort_no,
    version: rubric.version,
  }
}

function serialize(value: RubricForm): string {
  return JSON.stringify({
    ...value,
    dimension_name: value.dimension_name.trim(),
    description: value.description.trim(),
  })
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    append-to-body
    class="config-editor-drawer rubric-editor-drawer"
    size="min(560px, 100vw)"
    :with-header="false"
    :before-close="beforeClose"
    :close-on-click-modal="!dirty && !submitting"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @opened="focusName"
    @closed="emit('closed')"
    @update:model-value="!submitting && emit('update:modelValue', $event)"
  >
    <div class="editor-shell">
      <header class="editor-header">
        <div>
          <h2>{{ title }}</h2>
          <p>分值范围固定为 0～100，评分步长 1。</p>
        </div>
        <el-button text :disabled="submitting" aria-label="关闭评分维度编辑" @click="requestClose">×</el-button>
      </header>

      <div class="editor-body">
        <el-alert
          v-if="submitError"
          :title="submitError"
          type="error"
          show-icon
          :closable="false"
          class="form-alert"
        />
        <el-form label-position="top" @submit.prevent>
          <el-form-item label="维度名称" required :error="errors.name">
            <el-input
              ref="nameInput"
              v-model="form.dimension_name"
              maxlength="64"
              show-word-limit
              placeholder="例如：创新性"
              :disabled="submitting"
              @input="errors.name = ''"
            />
          </el-form-item>

          <el-form-item label="权重（%）" required :error="errors.weight">
            <el-input
              v-model="form.weight"
              inputmode="decimal"
              placeholder="20.00"
              :disabled="submitting"
              @input="errors.weight = ''"
            >
              <template #append>%</template>
            </el-input>
          </el-form-item>

          <el-form-item label="排序号" required :error="errors.sort">
            <el-input-number
              v-model="form.sort_no"
              class="full-width"
              :min="1"
              :max="10"
              controls-position="right"
              :disabled="submitting"
              @change="errors.sort = ''"
            />
          </el-form-item>

          <el-form-item label="评分说明">
            <el-input
              v-model="form.description"
              type="textarea"
              :rows="5"
              maxlength="500"
              show-word-limit
              placeholder="说明该维度的评分关注点，可留空。"
              :disabled="submitting"
            />
          </el-form-item>

          <div class="fixed-range" aria-label="固定分值配置">
            <span>分值范围</span>
            <strong>0～100 分</strong>
            <span>步长</span>
            <strong>1 分</strong>
          </div>
        </el-form>
      </div>

      <footer class="editor-footer">
        <el-button :disabled="submitting" @click="requestClose">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="submitting" @click="submit">
          {{ mode === 'create' ? '创建维度' : '保存修改' }}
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
}

.form-alert {
  margin-bottom: var(--space-4);
}

.full-width {
  width: 100%;
}

.fixed-range {
  display: grid;
  grid-template-columns: max-content 1fr;
  gap: var(--space-2) var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.fixed-range strong {
  color: var(--color-text-primary);
}

:global(.rubric-editor-drawer .el-drawer__body) {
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
