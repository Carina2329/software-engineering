<script setup lang="ts">
/**
 * AI 助手输入区组件。
 *
 * 负责问题草稿输入、字数统计、发送按钮可用性判断、快捷问题点击，以及键盘快捷发送：
 * Enter 发送，Shift+Enter 换行，输入法组合态（isComposing）下不拦截 Enter。
 * 发送成功后清空草稿；是否真正发出由父组件根据 sending/disabled 状态控制。
 */
import { computed, ref } from 'vue'

/** disabled 为外部禁用（如 AI 关闭或发送中）；sending 用于展示加载态；showQuick 控制快捷问题是否显示。 */
const props = defineProps<{
  disabled?: boolean
  sending?: boolean
  showQuick?: boolean
  quickQuestions?: string[]
}>()

/** 发送事件，携带去除首尾空白后的问题文本。 */
const emit = defineEmits<{
  (event: 'send', text: string): void
}>()

// 当前输入草稿；与 el-input 双向绑定。
const draft = ref('')
// 单次提问最大字符数，与后端校验和输入框 maxlength 保持一致。
const maxLength = 2000
// 剩余可输入字符数，用于底部计数展示。
const remaining = computed(() => maxLength - draft.value.length)
// 是否允许发送：未禁用、非发送中，且去除首尾空白后仍有内容。
const canSend = computed(
  () => !props.disabled && !props.sending && draft.value.trim().length > 0,
)

/** 提交当前草稿：校验可发送后发出 send 事件并清空草稿。 */
function submit(): void {
  // 取出去除首尾空白后的问题文本。
  const text = draft.value.trim()
  // 内容为空或当前不允许发送时直接忽略。
  if (!text || !canSend.value) return
  // 把清洗后的问题文本交给父组件发起问答。
  emit('send', text)
  // 发送后清空草稿，等待用户下一次输入。
  draft.value = ''
}

/** 点击快捷问题直接发送预设文案，不写入草稿；禁用或发送中时忽略。 */
function sendQuick(question: string): void {
  // 禁用或发送中时忽略快捷问题点击。
  if (props.disabled || props.sending) return
  // 直接把预设问题文本交给父组件发送，不经过草稿。
  emit('send', question)
}

/**
 * 输入框键盘处理：仅拦截无修饰键的 Enter 触发发送。
 * Shift+Enter 保留换行；中文输入法组合输入期间（isComposing）不触发发送。
 */
function handleKeydown(event: Event | KeyboardEvent): void {
  // el-input 传出的事件类型较宽，这里断言为键盘事件以读取按键信息。
  const keyboard = event as KeyboardEvent
  // 只处理 Enter 键，其他按键保持默认行为。
  if (keyboard.key !== 'Enter') return
  // Shift+Enter 保留换行，不触发发送。
  if (keyboard.shiftKey) return
  // 中文输入法组合输入期间不拦截 Enter，避免误发送。
  if (keyboard.isComposing) return
  // 阻止 Enter 默认换行，改由发送逻辑处理。
  keyboard.preventDefault()
  // 走统一的提交校验与发送流程。
  submit()
}
</script>

<template>
  <!-- 快捷问题仅在 showQuick 为 true 且有内容时显示，发送中/禁用时不可点击 -->
  <div class="ai-composer">
    <!-- 快捷问题列表：遍历当前入口的预设问题，每个按钮以问题文本为 key -->
    <div v-if="showQuick && quickQuestions?.length" class="ai-quick-list">
      <!-- 单个快捷问题按钮：禁用或发送中时置灰，点击直接发送该问题 -->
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

    <!-- 输入区：el-input 双向绑定草稿，maxlength 限制 2000 字，keydown 处理 Enter 发送 -->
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
      <!-- 字数计数与发送按钮；sending 时按钮展示加载态与“正在回答…” -->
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
