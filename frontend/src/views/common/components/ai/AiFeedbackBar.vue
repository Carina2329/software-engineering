<script setup lang="ts">
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { submitAiFeedback } from '../../../../api/ai'
import { getApiErrorMessage } from '../../../../api/request'

const props = defineProps<{
  messageId: string | number | null | undefined
}>()

const rating = ref<'UP' | 'DOWN' | null>(null)
const submitting = ref(false)
const showReason = ref(false)
const reason = ref('')

async function submit(nextRating: 'UP' | 'DOWN', withReason: boolean): Promise<void> {
  if (!props.messageId || submitting.value) return
  submitting.value = true
  try {
    await submitAiFeedback(props.messageId, {
      rating: nextRating,
      reason: withReason && reason.value.trim() ? reason.value.trim() : undefined,
    })
    rating.value = nextRating
    showReason.value = false
    reason.value = ''
    ElMessage.success('感谢反馈')
  } catch (error) {
    ElMessage.error(getApiErrorMessage(error, '反馈提交失败，请稍后再试'))
  } finally {
    submitting.value = false
  }
}

function handleUp(): void {
  if (rating.value === 'UP') return
  void submit('UP', false)
}

function handleDown(): void {
  if (rating.value === 'DOWN') return
  showReason.value = true
}

function submitDown(): void {
  void submit('DOWN', true)
}

function cancelDown(): void {
  showReason.value = false
  reason.value = ''
}
</script>

<template>
  <div v-if="messageId" class="ai-feedback">
    <div class="ai-feedback-row">
      <span class="ai-feedback-label">对你有帮助吗？</span>
      <el-button
        link
        size="small"
        :type="rating === 'UP' ? 'primary' : 'default'"
        :disabled="submitting || rating === 'UP'"
        @click="handleUp"
      >
        👍 有用
      </el-button>
      <el-button
        link
        size="small"
        :type="rating === 'DOWN' ? 'danger' : 'default'"
        :disabled="submitting || rating === 'DOWN'"
        @click="handleDown"
      >
        👎 没用
      </el-button>
    </div>
    <div v-if="showReason" class="ai-feedback-reason">
      <el-input
        v-model="reason"
        type="textarea"
        :rows="2"
        :maxlength="200"
        show-word-limit
        resize="none"
        placeholder="哪里不对？（选填，最多 200 字）"
      />
      <div class="ai-feedback-reason-actions">
        <el-button size="small" :disabled="submitting" @click="cancelDown">取消</el-button>
        <el-button size="small" type="primary" :loading="submitting" @click="submitDown">
          提交反馈
        </el-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ai-feedback {
  display: grid;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-border-light);
}

.ai-feedback-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
}

.ai-feedback-label {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.ai-feedback-reason {
  display: grid;
  gap: var(--space-2);
}

.ai-feedback-reason-actions {
  display: flex;
  justify-content: flex-end;
  gap: var(--space-2);
}
</style>
