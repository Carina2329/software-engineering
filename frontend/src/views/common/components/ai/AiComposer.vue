<script setup lang="ts">
import { computed, ref } from 'vue'

const props = defineProps<{
  disabled?: boolean
  sending?: boolean
  showQuick?: boolean
  quickQuestions?: string[]
}>()

const emit = defineEmits<{
  (event: 'send', text: string): void
}>()

const draft = ref('')
const maxLength = 2000
const remaining = computed(() => maxLength - draft.value.length)
const canSend = computed(
  () => !props.disabled && !props.sending && draft.value.trim().length > 0,
)

function submit(): void {
  const text = draft.value.trim()
  if (!text || !canSend.value) return
  emit('send', text)
  draft.value = ''
}

function sendQuick(question: string): void {
  if (props.disabled || props.sending) return
  emit('send', question)
}

function handleKeydown(event: Event | KeyboardEvent): void {
  const keyboard = event as KeyboardEvent
  if (keyboard.key !== 'Enter') return
  if (keyboard.shiftKey) return
  if (keyboard.isComposing) return
  keyboard.preventDefault()
  submit()
}
</script>

<template>
  <div class="ai-composer">
    <div v-if="showQuick && quickQuestions?.length" class="ai-quick-list">
      <button
        v-for="question in quickQuestions"
        :key="question"
        type="button"
        class="ai-quick-chip"
        :disabled="disabled || sending"
        @click="sendQuick(question)"
      >
        {{ question }}
      </button>
    </div>

    <div class="ai-composer-box">
      <el-input
        v-model="draft"
        type="textarea"
        :rows="2"
        :maxlength="maxLength"
        :disabled="disabled"
        resize="none"
        placeholder="输入你的问题，例如：我们队能不能报名？"
        @keydown="handleKeydown"
      />
      <div class="ai-composer-actions">
        <span class="ai-composer-counter">{{ remaining }}/{{ maxLength }}</span>
        <el-button
          type="primary"
          size="small"
          :loading="sending"
          :disabled="!canSend"
          @click="submit"
        >
          {{ sending ? '正在回答…' : '发送' }}
        </el-button>
      </div>
    </div>
  </div>
</template>

<style scoped>
.ai-composer {
  display: grid;
  gap: var(--space-3);
}

.ai-quick-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.ai-quick-chip {
  padding: 8px 12px;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-pill);
  color: var(--color-text-primary);
  background: var(--color-bg-surface);
  font-size: var(--font-size-xs);
  line-height: 1.3;
  cursor: pointer;
  transition: background var(--duration-fast), border-color var(--duration-fast);
}

.ai-quick-chip:hover:not(:disabled) {
  border-color: var(--color-primary);
  background: var(--color-primary-soft);
}

.ai-quick-chip:disabled {
  color: var(--color-text-disabled);
  cursor: not-allowed;
}

.ai-composer-box {
  padding: var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.ai-composer-box :deep(.el-textarea__inner) {
  padding: 0;
  border: 0;
  box-shadow: none;
  color: var(--color-text-primary);
  font-family: inherit;
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.ai-composer-actions {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  margin-top: var(--space-2);
}

.ai-composer-counter {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

@media (max-width: 640px) {
  .ai-composer-box :deep(.el-textarea__inner),
  .ai-composer-box :deep(.el-input__inner) {
    font-size: 16px;
  }
}
</style>
