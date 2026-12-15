<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { reviewerDisplayName } from '../../views/admin/review/reviewHelpers'
import type { ReviewAssignmentItem } from '../../types/review'

const props = defineProps<{
  modelValue: boolean
  assignment: ReviewAssignmentItem | null
  workTitle: string
  submitting: boolean
  error: string
}>()

const emit = defineEmits<{
  'update:modelValue': [value: boolean]
  confirm: [reason: string]
  closed: []
}>()

const reason = ref('')
const trimmedReason = computed(() => reason.value.trim())
const canSubmit = computed(() => (
  !props.submitting && trimmedReason.value.length > 0 && trimmedReason.value.length <= 500
))

watch(
  () => [props.modelValue, props.assignment?.id] as const,
  ([visible, assignmentId], previous) => {
    if (!visible || !assignmentId) return
    if (!previous || previous[0] !== visible || previous[1] !== assignmentId) {
      reason.value = ''
    }
  },
)

function requestClose(): void {
  if (props.submitting) return
  emit('update:modelValue', false)
}

function beforeClose(done: () => void): void {
  if (!props.submitting) done()
}

function confirm(): void {
  if (!canSubmit.value) return
  emit('confirm', trimmedReason.value)
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="取消评审任务"
    width="min(520px, calc(100vw - 32px))"
    append-to-body
    :close-on-click-modal="!submitting"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    :before-close="beforeClose"
    @closed="emit('closed')"
  >
    <div class="cancel-dialog">
      <p v-if="assignment" class="cancel-dialog__summary">
        确认取消作品《{{ workTitle }}》的“{{ reviewerDisplayName(assignment.reviewer_id) }}”评审任务？
      </p>
      <p class="cancel-dialog__hint">
        取消后该任务会进入取消记录，不计入有效任务数和平均分，评委也将无法继续查看该作品。
      </p>
      <el-alert
        v-if="error"
        :title="error"
        type="error"
        show-icon
        :closable="false"
        description="取消原因已保留，请检查后重试。"
      />
      <label class="cancel-dialog__label" for="review-cancel-reason">取消原因</label>
      <el-input
        id="review-cancel-reason"
        v-model="reason"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        resize="vertical"
        :disabled="submitting"
        placeholder="请填写取消原因，例如：评委时间冲突，需要更换评委。"
      />
    </div>
    <template #footer>
      <el-button :disabled="submitting" @click="requestClose">保留任务</el-button>
      <el-button
        type="danger"
        :loading="submitting"
        :disabled="!canSubmit"
        @click="confirm"
      >
        确认取消
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.cancel-dialog {
  display: grid;
  gap: var(--space-3);
}

.cancel-dialog p {
  margin: 0;
}

.cancel-dialog__summary {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.cancel-dialog__hint {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
}

.cancel-dialog__label {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}
</style>
