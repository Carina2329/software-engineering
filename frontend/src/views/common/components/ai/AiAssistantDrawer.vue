<script setup lang="ts">
/**
 * AI 规则助手抽屉组件。
 *
 * 职责：
 * - 承载届次详情/队伍详情页的 AI 问答入口，按入口场景提供快捷提问；
 * - 通过 `streamAiChat` 消费 SSE 流，维护单轮问答状态（meta/facts/verdict/citations/delta/done/error）；
 * - 在上下文变化、关闭抽屉或组件卸载时取消进行中的流式请求；
 * - 根据健康检查结果展示禁用提示，但健康检查失败时不误禁用提问。
 *
 * 边界：v1 为单轮问答，新提问会替换上一轮；资格结论以平台核验为准，AI 仅做解释。
 * 展示规则：错误按类型映射为限流、登录过期、参数错误、通用失败或网络失败；可重试状态
 * 交由消息列表的重试按钮触发；流中断且未收到 done 时提示回答可能不完整。
 */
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

/**
 * 组件属性：
 * - modelValue 控制抽屉显隐（v-model）；
 * - editionId / teamId 为问答上下文，变化时会取消进行中的请求；
 * - editionName 仅用于标题副文案展示；
 * - entry 决定快捷提问集合与请求体中的入口标识。
 */
const props = defineProps<{
  modelValue: boolean
  editionId?: number | string | null
  teamId?: number | string | null
  editionName?: string | null
  entry: AiEntry
}>()

/** 抽屉显隐变化事件，支持 v-model 双向绑定。 */
const emit = defineEmits<{
  (event: 'update:modelValue', value: boolean): void
}>()

/** 不同入口场景下的快捷提问文案；未知入口回退到届次详情集合。 */
const QUICK_BY_ENTRY: Record<AiEntry, string[]> = {
  EDITION_DETAIL: ['我能不能报名？', '什么时候截止？', '要交哪些材料？', '每队最多几人？'],
  TEAM_DETAIL: ['我们队还差什么？', '我的报名状态怎么样？', '为什么被驳回？', '教师确认了吗？'],
}

// 视口宽度用于计算抽屉响应式尺寸；SSR/无 window 环境默认按桌面宽度处理。
const viewportWidth = ref(typeof window === 'undefined' ? 1280 : window.innerWidth)
// 当前展示的问答轮次列表；v1 单轮模式下最多保留一条。
const turns = ref<AiAssistantTurn[]>([])
// 后端返回的会话 ID，随下一次请求回传以保持会话延续。
const conversationId = ref<string | null>(null)
// 是否正在等待或接收流式回答，用于禁用输入与重复发送。
const sending = ref(false)
// 当前高亮的引用脚注编号，null 表示无选中。
const activeCitation = ref<number | null>(null)
// 健康检查判定 AI 助手被关闭时为 true，展示禁用提示并禁用输入。
const aiDisabled = ref(false)
// 消息滚动容器引用，用于自动滚动到底部。
const bodyRef = ref<HTMLElement | null>(null)
// 轮次 ID 自增序列，保证同一组件实例内唯一。
let turnSequence = 0
// 当前进行中的流式请求控制器；同一时间只允许一个。
let chatAbortController: AbortController | null = null

/**
 * 取消当前进行中的流式请求并清空控制器引用。
 *
 * 重复调用安全；取消后流函数会正常返回，由 sendMessage 的 catch 分支标记为“已取消”。
 */
function abortActiveRequest(): void {
  // 只有存在进行中的控制器时才需要取消。
  if (chatAbortController) {
    // 触发 AbortSignal，中止底层 fetch 与流读取。
    chatAbortController.abort()
    // 清空引用，避免重复取消或误判仍有请求。
    chatAbortController = null
  }
}

/** 按视口宽度计算抽屉宽度：手机全宽、平板最大 420px、桌面固定 480px。 */
const drawerSize = computed(() => {
  // 手机宽度：抽屉占满整个视口宽度。
  if (viewportWidth.value < 640) return '100%'
  // 平板宽度：最多 420px，同时不超过视口宽度的 88%。
  if (viewportWidth.value < 1024) return 'min(420px, 88vw)'
  // 桌面宽度：固定 480px 侧边抽屉。
  return '480px'
})

/** 当前入口对应的快捷提问列表。 */
const quickQuestions = computed(() => QUICK_BY_ENTRY[props.entry] || QUICK_BY_ENTRY.EDITION_DETAIL)

/** 监听窗口尺寸变化，更新抽屉宽度计算依据。 */
function handleResize(): void {
  // 窗口尺寸变化时同步最新视口宽度，驱动抽屉宽度重新计算。
  viewportWidth.value = window.innerWidth
}

onMounted(() => {
  // 组件挂载后监听窗口 resize，保持抽屉尺寸响应式。
  window.addEventListener('resize', handleResize)
})

onBeforeUnmount(() => {
  // 卸载前移除 resize 监听，避免内存泄漏。
  window.removeEventListener('resize', handleResize)
  // 组件卸载时主动取消进行中的流，避免回调写入已销毁组件状态。
  abortActiveRequest()
})

// 入口或上下文 ID 变化时取消当前请求，防止旧上下文回答写入新上下文视图。
watch(
  // 同时观察入口场景与届次/队伍 ID，任一变化都视为上下文切换。
  () => [props.entry, props.editionId, props.teamId],
  () => {
    // 上下文变化时中止旧请求，防止旧上下文回答写入新上下文视图。
    abortActiveRequest()
  },
)

// 抽屉打开时刷新健康状态，并等待 DOM 更新后滚动到底部。
watch(
  // 监听抽屉显隐开关。
  () => props.modelValue,
  async (open) => {
    // 抽屉关闭时不做任何加载或滚动。
    if (!open) return
    // 打开时重新查询健康状态，决定是否展示禁用提示。
    await loadHealth()
    // 等待抽屉内容渲染到 DOM 后再执行滚动。
    await nextTick()
    // 打开后直接滚动到底部，便于查看最新消息或欢迎区。
    scrollToBottom()
  },
)

/**
 * 查询 AI 助手健康状态并更新禁用标记。
 *
 * 健康检查失败时按“未禁用”处理，避免后端健康接口故障导致提问入口被误关闭；
 * 真正的提问失败仍会在轮次中给出错误提示。
 */
async function loadHealth(): Promise<void> {
  try {
    // 请求健康检查接口，读取 AI 助手总开关。
    const health = await getAiHealth()
    // enabled 为 false 时标记禁用，模板据此展示提示并禁用输入。
    aiDisabled.value = !health.enabled
  } catch {
    // 健康检查失败时按“未禁用”处理，避免误关提问入口。
    aiDisabled.value = false
  }
}

/** 关闭抽屉并取消进行中的流式请求。 */
function close(): void {
  // 通知父组件把 v-model 置为 false 关闭抽屉。
  emit('update:modelValue', false)
  // 关闭同时取消尚未完成的流式请求。
  abortActiveRequest()
}

/** 将空字符串/空值归一为 null，避免把空串作为上下文 ID 发给后端。 */
function normalizeId(value: number | string | null | undefined): number | string | null {
  // 空串、null、undefined 都归一为 null，避免把空值当上下文发给后端。
  if (value === null || value === undefined || value === '') return null
  // 有效 ID 原样返回，保留数字或字符串类型。
  return value
}

/** 创建一轮处于 loading 初始状态的问答状态对象。 */
function createTurn(question: string): AiAssistantTurn {
  return {
    // 自增序号生成轮次唯一 ID，用于列表 key 与重试定位。
    id: `turn-${++turnSequence}`,
    // 保存用户问题文本，重试时复用。
    question,
    // 初始为 loading，等待首帧 meta 到达后切到 streaming。
    status: 'loading',
    // 首帧元信息（trace_id、message_id、会话 ID 等），收到前为 null。
    meta: null,
    // 已核验事实项列表，收到 facts 事件后填充。
    facts: [],
    // 事实数据截止时间，收到 facts 事件后填充。
    factsAsOf: null,
    // 平台核验结论，未收到 verdict 事件前为 null。
    verdict: null,
    // 已收集的引用来源列表，按到达顺序追加。
    citations: [],
    // 流式增量拼接后的回答正文。
    answer: '',
    // 流结束帧统计信息，未收到 done 前为 null。
    done: null,
    // 降级提示文案，仅降级完成时填写。
    degradedNotice: null,
    // 错误提示文案，失败或中断时填写。
    errorMessage: null,
    // 初始不可重试，只有失败或中断时才置为 true。
    retryable: false,
  }
}

/**
 * 根据 done 帧决定最终展示状态：降级优先于拒答，其余为正常完成。
 */
function resolveDoneStatus(done: AiDonePayload): AiTurnStatus {
  // 降级完成优先于拒答，前端展示降级提示但仍保留已核验信息。
  if (done.degraded) return 'degraded'
  // 正常结束但模型拒答时标记为 refused。
  if (done.finish_reason === 'REFUSED') return 'refused'
  // 其余情况视为正常完成。
  return 'ok'
}

/**
 * 将请求异常映射为轮次错误状态与用户提示。
 *
 * 分类规则：
 * - HTTP 429 或业务码 40001：限流，可重试；
 * - HTTP 401：登录过期，不可重试；
 * - HTTP 400：提问内容有误，不可重试；
 * - 其他 ApiError：AI 不可用，可重试；
 * - 非 ApiError（如网络中断）：网络连接失败，可重试。
 */
function applyError(turn: AiAssistantTurn, error: unknown): void {
  // 先判断是否为携带状态码/业务码的 ApiError。
  if (error instanceof ApiError) {
    // 429 或业务码 40001 都表示限流，可稍后重试。
    const isRateLimited = error.status === 429 || error.code === 40001
    if (isRateLimited) {
      // 标记为限流状态，消息列表据此展示限流提示。
      turn.status = 'ratelimited'
      // 写入用户可读的限流提示文案。
      turn.errorMessage = '提问太频繁了，请稍后再试'
      // 限流属于临时失败，允许用户点击重试。
      turn.retryable = true
      return
    }
    // 401 表示登录过期，需要重新登录。
    if (error.status === 401) {
      // 标记登录过期状态。
      turn.status = 'auth'
      // 提示用户重新登录。
      turn.errorMessage = '登录已过期，请重新登录'
      // 登录问题重试无效，不展示重试按钮。
      turn.retryable = false
      return
    }
    // 400 表示提问内容不合法，需要用户修改。
    if (error.status === 400) {
      // 标记为一般错误状态。
      turn.status = 'error'
      // 提示修改提问内容后重试。
      turn.errorMessage = '提问内容有误，请修改后重试'
      // 内容问题无法原样重试，不展示重试按钮。
      turn.retryable = false
      return
    }
    // 其他 ApiError 归为 AI 不可用。
    turn.status = 'error'
    // 写入通用 AI 不可用提示。
    turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
    // 服务暂时不可用允许稍后重试。
    turn.retryable = true
    return
  }
  // 非 ApiError（如网络中断、fetch 异常）按网络连接失败处理。
  turn.status = 'error'
  // 提示用户检查网络后重试。
  turn.errorMessage = '网络连接失败，请检查网络后重试'
  // 网络失败允许重试。
  turn.retryable = true
}

/**
 * 发送一次提问并消费 SSE 流，实时更新当前轮次状态。
 *
 * 流程：校验非空且未在发送/未禁用 → 中止旧请求并创建新 AbortController → 清空并写入
 * 新轮次 → 组装含届次/队伍上下文与入口的请求体 → 通过 `streamAiChat` 回调逐帧更新
 * meta/facts/verdict/citation/delta/done/error。
 *
 * 异常与中断：
 * - 收到 meta 前既无错误也无数据：判定为 AI 不可用；
 * - 收到 meta 但未收到 done 且无错误：提示连接中断、回答可能不完整（可重试）；
 * - 主动取消（signal.aborted）：标记“已取消本次提问”，可重试；
 * - 其他异常交给 applyError 分类。
 */
async function sendMessage(text: string): Promise<void> {
  // 先去掉用户输入的首尾空白，作为真正发送的问题。
  const question = text.trim()
  // 空问题、正在发送中或 AI 被禁用时直接忽略本次提交。
  if (!question || sending.value || aiDisabled.value) return
  // 进入发送中状态，禁用输入框与发送按钮，防止重复提交。
  sending.value = true
  // 新提问开始时清除上一次的引用高亮。
  activeCitation.value = null
  // 若上一轮还有未结束的流，先中止它，保证同一时间只有一个请求。
  abortActiveRequest()
  // 为本次请求创建独立的取消控制器。
  const controller = new AbortController()
  // 记录当前控制器，供关闭抽屉、切换上下文或新提问时取消。
  chatAbortController = controller

  // 基于问题创建响应式轮次对象，后续流事件直接修改它驱动视图更新。
  const turn = reactive(createTurn(question))
  // v1 为单轮问答：新提问替换上一轮，不暗示支持连续追问。
  turns.value.splice(0, turns.value.length)
  // 把新轮次放入列表，模板会渲染 loading 态。
  turns.value.push(turn)
  // 等待 DOM 更新，确保新轮次已经渲染。
  await nextTick()
  // 滚动到底部，让用户看到新提问与加载态。
  scrollToBottom()

  // 组装流式问答请求体。
  const payload: AiChatRequestPayload = {
    // 用户问题文本（已去除首尾空白）。
    message: question,
    // 回传后端会话 ID，便于延续同一会话；首次提问时为 null。
    conversation_id: conversationId.value,
    // 归一后的届次 ID，空值不传给后端。
    edition_id: normalizeId(props.editionId),
    // 归一后的队伍 ID，空值不传给后端。
    team_id: normalizeId(props.teamId),
    // 当前入口场景，供后端选择对应规则上下文。
    entry: props.entry,
  }

  try {
    // 发起 SSE 流式请求，通过回调逐帧更新轮次状态。
    await streamAiChat(payload, {
      // meta 帧：记录元信息、进入 streaming 状态并保存会话 ID 供后续请求复用。
      onMeta(meta) {
        // 保存 trace_id、message_id、模型、意图等元信息。
        turn.meta = meta
        // 已收到首帧，状态从 loading 切换为 streaming。
        turn.status = 'streaming'
        // 记住会话 ID，下一次提问随请求回传以延续会话。
        conversationId.value = meta.conversation_id
      },
      // facts 帧：写入已核验事实项与统一数据截止时间。
      onFacts(facts) {
        // 后端未返回 items 时按空数组处理。
        turn.facts = facts.items || []
        // 记录事实数据截止时间，供事实卡片展示。
        turn.factsAsOf = facts.as_of
      },
      // verdict 帧：写入平台核验的报名资格结论。
      onVerdict(verdict) {
        turn.verdict = verdict
      },
      // 引用帧可能多次到达，按到达顺序追加；索引由后端给出，与正文脚注对应。
      onCitation(citation) {
        // 用展开运算生成新数组，确保响应式更新被触发。
        turn.citations = [...turn.citations, citation]
      },
      // 增量文本：非首段时以换行拼接；仅当用户接近底部时才自动滚动，避免打断上翻阅读。
      onDelta(delta) {
        // 已有回答时用换行拼上本次增量，否则直接作为首段。
        turn.answer = turn.answer ? `${turn.answer}\n${delta.text}` : delta.text
        // 仅在用户接近底部时跟随滚动，避免打断上翻阅读。
        scrollToBottomIfNear()
      },
      // done 帧：记录统计信息并结算状态；降级时生成对应提示文案。
      onDone(done) {
        // 保存耗时、token、降级原因等结束统计信息。
        turn.done = done
        // 按降级/拒答/正常规则计算最终轮次状态。
        turn.status = resolveDoneStatus(done)
        // 降级完成时把降级原因编码转换为用户可读提示。
        if (done.degraded) {
          turn.degradedNotice = degradeNotice(done.degrade_reason)
        }
        // 回答结束时再按接近底部条件滚动一次。
        scrollToBottomIfNear()
      },
      // 流内 error 事件：统一按可重试的 AI 不可用处理（不覆盖已有 meta/facts 展示）。
      onError() {
        // 标记为错误状态，保留已收到的事实与结论卡片。
        turn.status = 'error'
        // 写入通用错误提示文案。
        turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
        // 标记允许用户重试本次提问。
        turn.retryable = true
      },
    // 传入取消信号，外部 abort 时流会正常结束而不是抛错。
    }, controller.signal)

    // 流正常结束后的兜底判定：既未收到 meta 也没有错误，说明服务端未产生有效响应。
    if (!turn.meta && !turn.errorMessage) {
      // 标记为错误状态，提示 AI 暂时不可用。
      turn.status = 'error'
      // 写入通用错误提示文案。
      turn.errorMessage = 'AI 助手暂时不可用，请稍后重试'
      // 允许用户重试。
      turn.retryable = true
    } else if (turn.meta && !turn.done && !turn.errorMessage) {
      // 已开始流式输出但缺少 done 帧，视为连接中断并保留已展示的部分内容。
      turn.errorMessage = '连接中断，回答可能不完整'
      // 标记可重试，让用户重新发起本次问题。
      turn.retryable = true
    }
  } catch (error) {
    // 主动取消（关闭抽屉、切换上下文或新提问）不按系统错误处理。
    if (controller.signal.aborted) {
      // 标记为错误样式，但文案说明是用户主动取消。
      turn.status = 'error'
      // 提示本次提问已取消。
      turn.errorMessage = '已取消本次提问'
      // 允许用户重新发起同一问题。
      turn.retryable = true
      return
    }
    // 其他异常按状态码/业务码分类映射为用户提示。
    applyError(turn, error)
  } finally {
    // 仅当当前控制器仍是本次请求时清空，避免误清后续请求的控制器。
    if (chatAbortController === controller) {
      chatAbortController = null
    }
    // 无论成功、失败还是取消都退出发送中状态，恢复输入区可用。
    sending.value = false
    // 收尾时若用户仍在底部附近，则跟随滚动到最新内容。
    scrollToBottomIfNear()
  }
}

/**
 * 重试指定轮次：移除旧轮次后以相同问题重新发送。
 * 找不到对应轮次时忽略。
 */
function retryTurn(turnId: string): void {
  // 在轮次列表中找到要重试的那一轮下标。
  const index = turns.value.findIndex((item) => item.id === turnId)
  // 找不到对应轮次时直接忽略，避免误操作。
  if (index < 0) return
  // 取出原问题文本，重试时沿用同一个问题。
  const question = turns.value[index].question
  // 先移除旧轮次，避免列表中出现重复问答。
  turns.value.splice(index, 1)
  // 重新发送原问题；忽略返回的 Promise，错误已在 sendMessage 内部处理。
  void sendMessage(question)
}

/** 点击脚注或引用卡片时切换高亮引用编号，再次点击同一编号则取消高亮。 */
function selectCitation(index: number): void {
  // 点击已高亮的编号则取消高亮，否则切换到新编号。
  activeCitation.value = activeCitation.value === index ? null : index
}

/** 将消息区域滚动到底部。 */
function scrollToBottom(): void {
  // 读取消息滚动容器，未挂载时无法滚动。
  const element = bodyRef.value
  // 容器尚未挂载时直接返回。
  if (!element) return
  // 把滚动位置设为内容总高度，实现滚动到底部。
  element.scrollTop = element.scrollHeight
}

/**
 * 仅当用户已接近底部（距底部小于 120px）时才自动滚动到底部，
 * 避免用户在流式输出期间向上翻看时被强制拉回。
 */
function scrollToBottomIfNear(): void {
  // 读取消息滚动容器，未挂载时无法计算距离。
  const element = bodyRef.value
  // 容器尚未挂载时直接返回。
  if (!element) return
  // 计算当前滚动位置距底部的距离（像素）。
  const distance = element.scrollHeight - element.scrollTop - element.clientHeight
  // 距离底部小于 120px 才视为“接近底部”，自动跟随滚动。
  if (distance < 120) {
    // 等 DOM 更新完成后再滚动，确保新内容高度已计算。
    void nextTick(scrollToBottom)
  }
}
</script>

<template>
  <!-- 抽屉外壳：显隐由父组件 v-model 控制，宽度由 drawerSize 按视口响应式计算 -->
  <el-drawer
    :model-value="modelValue"
    :size="drawerSize"
    :with-header="false"
    :close-on-click-modal="true"
    class="ai-assistant-drawer"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="ai-drawer-shell">
      <!-- 自定义头部：左侧标题区 + 右侧关闭按钮 -->
      <header class="ai-drawer-header">
        <div class="ai-drawer-title">
          <strong>AI 规则助手</strong>
          <!-- 仅当传入 editionName 时显示当前届次名称作为副标题 -->
          <span v-if="editionName" class="ai-drawer-subtitle">{{ editionName }}</span>
        </div>
        <!-- 关闭按钮调用 close()，同时收起抽屉并中止进行中的流式请求 -->
        <button type="button" class="ai-drawer-close" aria-label="关闭" @click="close">×</button>
      </header>

      <!-- 健康检查判定 AI 被关闭时提示用户，不影响页面其他规则与报名流程 -->
      <div v-if="aiDisabled" class="ai-disabled-banner">
        当前未开启 AI 助手，原有规则与报名流程不受影响。
      </div>

      <!-- 消息滚动容器：bodyRef 供自动滚动逻辑读取滚动位置与内容高度 -->
      <div ref="bodyRef" class="ai-drawer-body">
        <!-- 尚未提问时展示欢迎说明，明确资格结论以平台核验为准 -->
        <section v-if="!turns.length" class="ai-welcome">
          <!-- 助手徽标 -->
          <div class="ai-welcome-badge">AI</div>
          <!-- 欢迎标题：说明助手可查询当前届次的规则与报名信息 -->
          <p class="ai-welcome-title">我可以帮你查这个届次的规则与报名信息</p>
          <!-- 能力范围说明：回答会带依据，没有依据时会明确说无法确认 -->
          <p class="ai-welcome-desc">
            报名资格、截止时间、队伍人数、赛道和材料要求都可以问。回答会带依据；没有依据时会明确说无法确认。
          </p>
          <!-- 免责提示：资格结论以平台核验为准，AI 只负责解释 -->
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
        <!-- 发送中或 AI 被禁用时禁用输入；仅在首轮提问前展示快捷问题 -->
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
