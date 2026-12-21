<script setup lang="ts">
/**
 * AI 问答消息列表。
 *
 * 按轮次渲染用户问题与助手回答：loading 阶段展示加载态；其余阶段依次展示
 * 平台核验结论（verdict）、错误提示与重试按钮、降级提示、带可点击脚注的回答正文、
 * 已核验事实卡片、引用来源卡片，以及满足条件时的反馈条。
 * 事件：select-citation 透传脚注/引用卡片的选中编号；retry 请求父组件重试指定轮次。
 */
import AiCitationCard from './AiCitationCard.vue'
import AiFactCard from './AiFactCard.vue'
import AiFeedbackBar from './AiFeedbackBar.vue'
import AiVerdictCard from './AiVerdictCard.vue'
import { splitAnswerFootnotes } from './aiTypes'
import type { AiAssistantTurn } from './aiTypes'

/** turns 为待渲染的问答轮次；activeCitation 为当前高亮的引用编号（无则 null）。 */
defineProps<{
  turns: AiAssistantTurn[]
  activeCitation: number | null
}>()

/** select-citation 联动引用高亮；retry 触发父组件按轮次 ID 重试。 */
const emit = defineEmits<{
  (event: 'select-citation', index: number): void
  (event: 'retry', turnId: string): void
}>()

/**
 * 判断某轮是否展示反馈条：必须已拿到 message_id，且状态为正常完成、降级或拒答；
 * 失败、限流、登录过期、加载中或连接中断时不展示反馈入口。
 */
function hasFeedback(turn: AiAssistantTurn): boolean {
  // 必须先拿到后端消息 ID，才能把反馈挂到对应消息上。
  return Boolean(turn.meta?.message_id)
    // 只有正常完成、降级完成或拒答才展示反馈，失败/限流/加载中不展示。
    && ['ok', 'degraded', 'refused'].includes(turn.status)
}
</script>

<template>
  <!-- 按轮次渲染：每条轮次包含用户问题气泡与助手回答卡片 -->
  <div class="ai-messages">
    <!-- 遍历所有问答轮次，turn.id 作为唯一 key -->
    <template v-for="turn in turns" :key="turn.id">
      <!-- 用户提问气泡靠右展示 -->
      <div class="ai-user-row">
        <div class="ai-user-bubble">{{ turn.question }}</div>
      </div>

      <!-- aria-live 使流式更新对读屏用户可感知 -->
      <article class="ai-assistant-card" aria-live="polite">
        <!-- 助手身份头部：头像与名称 -->
        <header class="ai-assistant-head">
          <span class="ai-avatar">AI</span>
          <span class="ai-assistant-name">规则助手</span>
        </header>

        <!-- 等待首帧期间只展示加载态，避免空白卡片 -->
        <div v-if="turn.status === 'loading'" class="ai-loading">
          <span class="ai-loading-dots"><i></i><i></i><i></i></span>
          <span>正在查规则与你的报名信息…</span>
        </div>

        <template v-else>
          <!-- 平台核验结论优先展示，即使回答降级或失败也保留 -->
          <AiVerdictCard v-if="turn.verdict" :verdict="turn.verdict" />

          <!-- 错误提示：仅 retryable 时提供重试按钮 -->
          <div v-if="turn.errorMessage" class="ai-alert" role="alert">
            <!-- 展示当前轮次的错误提示文案 -->
            <span>{{ turn.errorMessage }}</span>
            <!-- 仅当错误可重试时显示重试按钮，点击把轮次 ID 抛给父组件 -->
            <el-button
              v-if="turn.retryable"
              link
              size="small"
              type="primary"
              @click="emit('retry', turn.id)"
            >
              重试
            </el-button>
          </div>

          <!-- 降级说明：AI 无法完整解释时提示仍展示已核验信息 -->
          <div v-if="turn.degradedNotice" class="ai-notice">
            {{ turn.degradedNotice }}
          </div>

          <!-- 回答正文：按 [n] 脚注拆分为纯文本与可点击脚注按钮；流式期间末尾显示光标 -->
          <p v-if="turn.answer" class="ai-answer">
            <!-- 把回答按 [n] 脚注拆成文本与引用片段，按原文顺序渲染 -->
            <template
              v-for="(part, index) in splitAnswerFootnotes(turn.answer)"
              :key="index"
            >
              <!-- 引用片段渲染为可点击脚注按钮，高亮状态与 activeCitation 联动 -->
              <button
                v-if="part.type === 'cite'"
                type="button"
                class="ai-footnote"
                :class="{ 'is-active': activeCitation === part.index }"
                @click="emit('select-citation', part.index ?? 0)"
              >
                {{ part.text }}
              </button>
              <!-- 普通文本片段直接展示 -->
              <span v-else>{{ part.text }}</span>
            </template>
            <!-- 流式输出期间在回答末尾显示闪烁光标 -->
            <span v-if="turn.status === 'streaming'" class="ai-cursor" />
          </p>

          <!-- 已核验事实卡片，无事实时不渲染 -->
          <AiFactCard
            v-if="turn.facts.length"
            :items="turn.facts"
            :as-of="turn.factsAsOf"
          />

          <!-- 引用来源列表，高亮状态由 activeCitation 与引用 index 联动 -->
          <div v-if="turn.citations.length" class="ai-citations">
            <!-- 每条引用渲染一张卡片，选中事件向上透传引用编号 -->
            <AiCitationCard
              v-for="citation in turn.citations"
              :key="citation.index"
              :citation="citation"
              :active="activeCitation === citation.index"
              @select="emit('select-citation', $event)"
            />
          </div>

          <!-- 反馈条仅在已拿到 message_id 且为完成类状态时展示 -->
          <AiFeedbackBar
            v-if="hasFeedback(turn)"
            :message-id="turn.meta?.message_id"
          />
        </template>
      </article>
    </template>
  </div>
</template>

<style scoped>
.ai-messages {
  display: grid;
  gap: var(--space-4);
}

.ai-user-row {
  display: flex;
  justify-content: flex-end;
}

.ai-user-bubble {
  max-width: 88%;
  padding: var(--space-2) var(--space-4);
  border-radius: var(--radius-brand);
  background: var(--color-primary);
  color: var(--color-primary-contrast);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  word-break: break-word;
}

.ai-assistant-card {
  display: grid;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
  box-shadow: var(--shadow-sm);
}

.ai-assistant-head {
  display: flex;
  align-items: center;
  gap: var(--space-2);
}

.ai-avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 24px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: 11px;
  font-weight: var(--font-weight-semibold);
}

.ai-assistant-name {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.ai-loading {
  display: flex;
  align-items: center;
  gap: var(--space-2);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.ai-loading-dots {
  display: inline-flex;
  gap: 4px;
}

.ai-loading-dots i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: var(--color-primary);
  opacity: 0.4;
  animation: ai-blink 1.2s infinite ease-in-out;
}

.ai-loading-dots i:nth-child(2) {
  animation-delay: 0.2s;
}

.ai-loading-dots i:nth-child(3) {
  animation-delay: 0.4s;
}

@keyframes ai-blink {
  0%,
  100% {
    opacity: 0.25;
  }
  50% {
    opacity: 1;
  }
}

.ai-alert {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
  padding: var(--space-2) var(--space-3);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  color: var(--color-danger-text);
  font-size: var(--font-size-sm);
}

.ai-notice {
  padding: var(--space-2) var(--space-3);
  border-radius: var(--radius-md);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.ai-answer {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
  white-space: pre-wrap;
  word-break: break-word;
}

.ai-footnote {
  padding: 0 2px;
  border: 0;
  border-radius: var(--radius-sm);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: 0.85em;
  cursor: pointer;
}

.ai-footnote.is-active {
  background: var(--color-primary);
  color: var(--color-primary-contrast);
}

.ai-cursor {
  display: inline-block;
  width: 2px;
  height: 1em;
  margin-left: 2px;
  vertical-align: text-bottom;
  background: var(--color-primary);
  animation: ai-blink 1s infinite;
}

.ai-citations {
  display: grid;
  gap: var(--space-2);
}
</style>
