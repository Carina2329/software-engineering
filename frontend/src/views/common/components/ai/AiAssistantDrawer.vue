<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { getAiHealth } from '../../../../api/ai'
import { streamAiChat } from '../../../../api/aiStream'
import { ApiError } from '../../../../api/request'
import AiComposer from './AiComposer.vue'
import AiMessageList from './AiMessageList.vue'
import { degradeNotice } from './aiTypes'
import type {
  AiAssistantTurn,
  AiChatRequestPayload,
  AiDonePayload,
  AiEntry,
  AiTurnStatus,
} from './aiTypes'

const props = defineProps<{
  modelValue: boolean
  editionId?: number | string | null
  teamId?: number | string | null
  editionName?: string | null
  entry: AiEntry
}>()

const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
}>()

const QUICK_BY_ENTRY: Record<AiEntry, string[]> = {
  EDITION_DETAIL: ['我能不能报名？', '什么时候截止？', '要交哪些材料？', '每队最多几人？'],
  TEAM_DETAIL: ['我们队还差什么？', '我的报名状态怎么样？', '为什么被驳回？', '教师确认了吗？'],
}

const viewportWidth = ref(typeof window === 'undefined' ? 1280 : window.innerWidth)
const turns = ref<AiAssistantTurn[]>([])
const conversationId = ref<string | null>(null)
const sending = ref(false)
const activeCitation = ref<number | null>(null)
const aiDisabled = ref(false)
const bodyRef = ref<HTMLElement | null>(null)
let turnSequence = 0
let chatAbortController: AbortController | null = null

function abortActiveRequest(): void {
  if (chatAbortController) {
    chatAbortController.abort()
    chatAbortController = null
  }
}

const drawerSize = computed(() => {
  if (viewportWidth.value < 640) return '100%'
  if (viewportWidth.value < 1024) return 'min(420px, 88vw)'
  return '480px'
})

const quickQuestions = computed(() => QUICK_BY_ENTRY[props.entry] || QUICK_BY_ENTRY.EDITION_DETAIL)

function handleResize(): void {
  viewportWidth.value = window.innerWidth
}

onMounted(() => {
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  window.removeEventListener('resize', handleResize)
  abortActiveRequest()
})

watch(
  () => [props.entry, props.editionId, props.teamId],
  () => {
    abortActiveRequest()
  },
)

watch(
  () => props.modelValue,
  async (open) => {
    if (!open) return
    await loadHealth()
    await nextTick()
    scrollToBottom()
  },
)

async function loadHealth(): Promise<void> {
  try {
    const health = await getAiHealth()
    aiDisabled.value = !health.enabled
  } catch {
    aiDisabled.value = false
  }
}

function close(): void {
  emit('update:modelValue', false)
  abortActiveRequest()
}

function normalizeId(value: number | string | null | undefined): number | string | null {
  if (value === null || value === undefined || value === '') return null
  return value
}

function createTurn(question: string): AiAssistantTurn {
  return {
    id: `turn-${++turnSequence}`,
    question,
    status: 'loading',
    meta: null,
    facts: [],
    factsAsOf: null,
    verdict: null,
    citations: [],
    answer: '',
    done: null,
    degradedNotice: null,
    errorMessage: null,
    retryable: false,
  }
}

function resolveDoneStatus(done: AiDonePayload): AiTurnStatus {
  if (done.degraded) return 'degraded'
  if (done.finish_reason === 'REFUSED') return 'refused'
  return 'ok'
}

function applyError(turn: AiAssistantTurn, error: unknown): void {
  if (error instanceof ApiError) {
    const isRateLimited = error.status === 429 || error.code === 40001
    if (isRateLimited) {
      turn.status = 'ratelimited'
      turn.errorMessage = '提问太频繁了，请稍后再试'
      turn.retryable = true
      return
    }
    if (error.status === 401) {
      turn.status = 'auth'
      turn.errorMessage = '登录已过期，请重新登录'
      turn.retryable = false
      return
    }
    if (error.status === 400) {
      turn.status = 'error'
      turn.errorMessage = '提问内容有误，请修改后重试'
      turn.retryable = false
      return
    }
    turn.status = 'error'
    turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
    turn.retryable = true
    return
  }
  turn.status = 'error'
  turn.errorMessage = '网络连接失败，请检查网络后重试'
  turn.retryable = true
}

async function sendMessage(text: string): Promise<void> {
  const question = text.trim()
  if (!question || sending.value || aiDisabled.value) return
  sending.value = true
  activeCitation.value = null
  abortActiveRequest()
  const controller = new AbortController()
  chatAbortController = controller

  const turn = reactive(createTurn(question))
  // v1 为单轮问答：新提问替换上一轮，不暗示支持连续追问。
  turns.value.splice(0, turns.value.length)
  turns.value.push(turn)
  await nextTick()
  scrollToBottom()

  const payload: AiChatRequestPayload = {
    message: question,
    conversation_id: conversationId.value,
    edition_id: normalizeId(props.editionId),
    team_id: normalizeId(props.teamId),
    entry: props.entry,
  }

  try {
    await streamAiChat(payload, {
      onMeta(meta) {
        turn.meta = meta
        turn.status = 'streaming'
        conversationId.value = meta.conversation_id
      },
      onFacts(facts) {
        turn.facts = facts.items || []
        turn.factsAsOf = facts.as_of
      },
      onVerdict(verdict) {
        turn.verdict = verdict
      },
      onCitation(citation) {
        turn.citations = [...turn.citations, citation]
      },
      onDelta(delta) {
        turn.answer = turn.answer ? `${turn.answer}\n${delta.text}` : delta.text
        scrollToBottomIfNear()
      },
      onDone(done) {
        turn.done = done
        turn.status = resolveDoneStatus(done)
        if (done.degraded) {
          turn.degradedNotice = degradeNotice(done.degrade_reason)
        }
        scrollToBottomIfNear()
      },
      onError() {
        turn.status = 'error'
        turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
        turn.retryable = true
      },
    }, controller.signal)

    if (!turn.meta && !turn.errorMessage) {
      turn.status = 'error'
      turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
      turn.retryable = true
    } else if (turn.meta && !turn.done && !turn.errorMessage) {
      turn.errorMessage = '连接中断，回答可能不完整'
      turn.retryable = true
    }
  } catch (error) {
    if (controller.signal.aborted) {
      turn.status = 'error'
      turn.errorMessage = '已取消本次提问'
      turn.retryable = true
      return
    }
    applyError(turn, error)
  } finally {
    if (chatAbortController === controller) {
      chatAbortController = null
    }
    sending.value = false
    scrollToBottomIfNear()
  }
}

function retryTurn(turnId: string): void {
  const index = turns.value.findIndex((item) => item.id === turnId)
  if (index < 0) return
  const question = turns.value[index].question
  turns.value.splice(index, 1)
  void sendMessage(question)
}

function selectCitation(index: number): void {
  activeCitation.value = activeCitation.value === index ? null : index
}

function scrollToBottom(): void {
  const element = bodyRef.value
  if (!element) return
  element.scrollTop = element.scrollHeight
}

function scrollToBottomIfNear(): void {
  const element = bodyRef.value
  if (!element) return
  const distance = element.scrollHeight - element.scrollTop - element.clientHeight
  if (distance < 120) {
    void nextTick(scrollToBottom)
  }
}
</script>

<template>
  <el-drawer
    :model-value="modelValue"
    :size="drawerSize"
    :with-header="false"
    :close-on-click-modal="true"
    class="ai-assistant-drawer"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="ai-drawer-shell">
      <header class="ai-drawer-header">
        <div class="ai-drawer-title">
          <strong>AI 规则助手</strong>
          <span v-if="editionName" class="ai-drawer-subtitle">{{ editionName }}</span>
        </div>
        <button type="button" class="ai-drawer-close" aria-label="关闭" @click="close">×</button>
      </header>

      <div v-if="aiDisabled" class="ai-disabled-banner">
        当前未开启 AI 助手，原有规则与报名流程不受影响。
      </div>

      <div ref="bodyRef" class="ai-drawer-body">
        <section v-if="!turns.length" class="ai-welcome">
          <div class="ai-welcome-badge">AI</div>
          <p class="ai-welcome-title">我可以帮你查这个届次的规则与报名信息</p>
          <p class="ai-welcome-desc">
            报名资格、截止时间、队伍人数、赛道和材料要求都可以问。回答会带依据；没有依据时会明确说无法确认。
          </p>
          <p class="ai-welcome-caveat">
            资格结论以平台核验结果为准，AI 只负责解释原因和下一步。
          </p>
        </section>

        <AiMessageList
          v-else
          :turns="turns"
          :active-citation="activeCitation"
          @select-citation="selectCitation"
          @retry="retryTurn"
        />
      </div>

      <footer class="ai-drawer-footer">
        <AiComposer
          :disabled="sending || aiDisabled"
          :sending="sending"
          :show-quick="!turns.length"
          :quick-questions="quickQuestions"
          @send="sendMessage"
        />
      </footer>
    </div>
  </el-drawer>
</template>

<style scoped>
.ai-drawer-shell {
  display: flex;
  flex-direction: column;
  height: 100%;
  min-height: 0;
  background: var(--color-bg-page);
}

.ai-drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-4) var(--space-5);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.ai-drawer-title {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.ai-drawer-title strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  line-height: var(--line-height-tight);
}

.ai-drawer-subtitle {
  overflow: hidden;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-drawer-close {
  width: 44px;
  height: 44px;
  border: 0;
  border-radius: var(--radius-md);
  background: transparent;
  color: var(--color-text-secondary);
  font-size: 24px;
  line-height: 1;
  cursor: pointer;
}

.ai-drawer-close:hover {
  background: var(--color-bg-subtle);
}

.ai-disabled-banner {
  padding: var(--space-2) var(--space-5);
  border-bottom: 1px solid var(--color-border);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
}

.ai-drawer-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding: var(--space-4) var(--space-5);
  overscroll-behavior: contain;
}

.ai-welcome {
  display: grid;
  justify-items: start;
  gap: var(--space-2);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.ai-welcome-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: var(--radius-pill);
  background: var(--color-primary-soft);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.ai-welcome-title {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
}

.ai-welcome-desc,
.ai-welcome-caveat {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
}

.ai-welcome-caveat {
  color: var(--color-text-muted);
}

.ai-drawer-footer {
  padding: var(--space-3) var(--space-5) calc(var(--space-3) + env(safe-area-inset-bottom));
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

@media (max-width: 640px) {
  .ai-drawer-header {
    padding: var(--space-3) var(--space-4);
  }

  .ai-drawer-body {
    padding: var(--space-3) var(--space-4);
  }

  .ai-drawer-footer {
    padding: var(--space-3) var(--space-4) calc(var(--space-3) + env(safe-area-inset-bottom));
  }
}
</style>
