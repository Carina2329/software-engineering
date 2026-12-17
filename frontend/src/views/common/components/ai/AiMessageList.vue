<script setup lang="ts">
import AiCitationCard from './AiCitationCard.vue'
import AiFactCard from './AiFactCard.vue'
import AiFeedbackBar from './AiFeedbackBar.vue'
import AiVerdictCard from './AiVerdictCard.vue'
import { splitAnswerFootnotes } from './aiTypes'
import type { AiAssistantTurn } from './aiTypes'

defineProps<{
  turns: AiAssistantTurn[]
  activeCitation: number | null
}>()

const emit = defineEmits<{
  (event: 'select-citation', index: number): void
  (event: 'retry', turnId: string): void
}>()

const showTrace = import.meta.env.DEV

function hasFeedback(turn: AiAssistantTurn): boolean {
  return Boolean(turn.meta?.message_id)
    && ['ok', 'degraded', 'refused'].includes(turn.status)
}
</script>

<template>
  <div class="ai-messages">
    <template v-for="turn in turns" :key="turn.id">
      <div class="ai-user-row">
        <div class="ai-user-bubble">{{ turn.question }}</div>
      </div>

      <article class="ai-assistant-card" aria-live="polite">
        <header class="ai-assistant-head">
          <span class="ai-avatar">AI</span>
          <span class="ai-assistant-name">规则助手</span>
          <span v-if="showTrace && turn.meta" class="ai-trace">
            trace: {{ turn.meta.trace_id }}
          </span>
        </header>

        <div v-if="turn.status === 'loading'" class="ai-loading">
          <span class="ai-loading-dots"><i></i><i></i><i></i></span>
          <span>正在查规则与你的报名信息…</span>
        </div>

        <template v-else>
          <AiVerdictCard v-if="turn.verdict" :verdict="turn.verdict" />

          <div v-if="turn.errorMessage" class="ai-alert" role="alert">
            <span>{{ turn.errorMessage }}</span>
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

          <div v-if="turn.degradedNotice" class="ai-notice">
            {{ turn.degradedNotice }}
          </div>

          <p v-if="turn.answer" class="ai-answer">
            <template
              v-for="(part, index) in splitAnswerFootnotes(turn.answer)"
              :key="index"
            >
              <button
                v-if="part.type === 'cite'"
                type="button"
                class="ai-footnote"
                :class="{ 'is-active': activeCitation === part.index }"
                @click="emit('select-citation', part.index ?? 0)"
              >
                {{ part.text }}
              </button>
              <span v-else>{{ part.text }}</span>
            </template>
            <span v-if="turn.status === 'streaming'" class="ai-cursor" />
          </p>

          <AiFactCard
            v-if="turn.facts.length"
            :items="turn.facts"
            :as-of="turn.factsAsOf"
          />

          <div v-if="turn.citations.length" class="ai-citations">
            <AiCitationCard
              v-for="citation in turn.citations"
              :key="citation.index"
              :citation="citation"
              :active="activeCitation === citation.index"
              @select="emit('select-citation', $event)"
            />
          </div>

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

.ai-trace {
  margin-left: auto;
  color: var(--color-text-muted);
  font-size: 11px;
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
