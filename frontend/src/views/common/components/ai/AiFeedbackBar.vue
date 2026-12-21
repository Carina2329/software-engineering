<script setup lang="ts">
/**
 * AI 回答反馈条（赞/踩）。
 *
 * 仅在轮次成功完成且存在 message_id 时由父组件渲染。点赞直接提交；点踩先展开
 * 选填原因输入框（最多 200 字），再提交。提交中禁用操作防止重复；成功后锁定当前
 * 评价状态并提示“感谢反馈”，失败时通过统一错误文案提示且不改变已有评价状态。
 */
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { submitAiFeedback } from '../../../../api/ai'
import { getApiErrorMessage } from '../../../../api/request'

/** 对应 AI 消息的 message_id；为空时组件不渲染。 */
const props = defineProps<{
  messageId: string | number | null | undefined
}>()

// 已成功提交的评价（UP/DOWN），null 表示尚未评价；已评价的一侧按钮会禁用。
const rating = ref<'UP' | 'DOWN' | null>(null)
// 是否正在提交反馈，提交期间禁用按钮并展示加载态。
const submitting = ref(false)
// 点踩时是否展开原因输入区。
const showReason = ref(false)
// 点踩原因草稿，提交时去除首尾空白，空则不附带 reason 字段。
const reason = ref('')

/**
 * 提交反馈。
 *
 * @param nextRating 本次评价 UP 或 DOWN
 * @param withReason 是否附带原因文本（仅点踩流程为 true）
 * 失败时不抛出异常，通过 ElMessage 展示统一错误文案；finally 保证 submitting 复位。
 */
async function submit(nextRating: 'UP' | 'DOWN', withReason: boolean): Promise<void> {
  // 没有消息 ID 或正在提交时直接忽略，防止无效或重复请求。
  if (!props.messageId || submitting.value) return
  // 进入提交中状态，禁用按钮并展示加载态。
  submitting.value = true
  try {
    // 调用反馈接口提交赞/踩；点踩且填写了原因时才附带 reason。
    await submitAiFeedback(props.messageId, {
      // 本次评价方向：UP 或 DOWN。
      rating: nextRating,
      // 仅在需要原因且去空白后非空时传 reason，否则传 undefined 不发送该字段。
      reason: withReason && reason.value.trim() ? reason.value.trim() : undefined,
    })
    // 提交成功后记录已评价方向，用于高亮与禁用已选按钮。
    rating.value = nextRating
    // 收起点踩原因输入区。
    showReason.value = false
    // 清空原因草稿，便于下次使用。
    reason.value = ''
    // 弹出成功提示。
    ElMessage.success('感谢反馈')
  } catch (error) {
    // 提交失败时用统一错误文案提示，不改变已有评价状态。
    ElMessage.error(getApiErrorMessage(error, '反馈提交失败，请稍后再试'))
  } finally {
    // 无论成功失败都退出提交中状态，恢复按钮可操作。
    submitting.value = false
  }
}

/** 点赞：已点赞则忽略，否则直接提交（不带原因）。 */
function handleUp(): void {
  // 已经点过赞则忽略重复点击。
  if (rating.value === 'UP') return
  // 点赞直接提交，不附带文字原因。
  void submit('UP', false)
}

/** 点踩：已点踩则忽略，否则展开原因输入区等待用户确认提交。 */
function handleDown(): void {
  // 已经点过踩则忽略重复点击。
  if (rating.value === 'DOWN') return
  // 点踩先展开原因输入区，等待用户确认后再提交。
  showReason.value = true
}

/** 提交点踩反馈（附带已填写的原因，若为空则不带原因）。 */
function submitDown(): void {
  // 提交点踩反馈，若填写了原因则一并带上。
  void submit('DOWN', true)
}

/** 取消点踩原因输入：收起输入区并清空原因草稿，不提交任何反馈。 */
function cancelDown(): void {
  // 收起原因输入区。
  showReason.value = false
  // 清空已填写的原因草稿。
  reason.value = ''
}
</script>

<template>
  <!-- 无 message_id 时不展示反馈入口 -->
  <div v-if="messageId" class="ai-feedback">
    <!-- 赞/踩按钮行：已评价的一侧禁用并高亮，提交中两侧都禁用 -->
    <div class="ai-feedback-row">
      <span class="ai-feedback-label">对你有帮助吗？</span>
      <!-- 点赞按钮：点击直接提交 UP 评价 -->
      <el-button
        link
        size="small"
        :type="rating === 'UP' ? 'primary' : 'default'"
        :disabled="submitting || rating === 'UP'"
        @click="handleUp"
      >
        👍 有用
      </el-button>
      <!-- 点踩按钮：点击先展开原因输入区，不立即提交 -->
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
    <!-- 点踩后展开的选填原因输入区，取消不提交 -->
    <div v-if="showReason" class="ai-feedback-reason">
      <!-- 选填原因输入框：最多 200 字并显示字数统计 -->
      <el-input
        v-model="reason"
        type="textarea"
        :rows="2"
        :maxlength="200"
        show-word-limit
        resize="none"
        placeholder="哪里不对？（选填，最多 200 字）"
      />
      <!-- 取消与提交操作区 -->
      <div class="ai-feedback-reason-actions">
        <!-- 取消：收起输入区并清空原因草稿 -->
        <el-button size="small" :disabled="submitting" @click="cancelDown">取消</el-button>
        <!-- 提交反馈：提交 DOWN 评价，提交中展示加载态 -->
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
