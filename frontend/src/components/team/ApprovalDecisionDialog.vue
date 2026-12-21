<script setup lang="ts">
/**
 * 教师确认/管理员终审弹窗，收集通过或驳回决定与原因，校验必填后向父页面发出确认事件。
 */
import { computed, ref, watch } from 'vue'
import type { ApprovalDecision, ApprovalStage } from '../../types/team'
const props = withDefaults(defineProps<{
  modelValue: boolean
  stage: ApprovalStage
  decision: ApprovalDecision
  teamName: string
  version: number
  submitting?: boolean
  errorMessage?: string
}>(), {
  submitting: false,
  errorMessage: '',
})
const emit = defineEmits<{ 'update:modelValue': [value: boolean]; confirm: [reason: string] }>()
const reason = ref('')
const approved = computed(() => props.decision === 'APPROVE')
const isTeacher = computed(() => props.stage === 'TEACHER')
const title = computed(() => `${isTeacher.value ? '教师确认' : '管理员终审'} · ${approved.value ? '通过' : '驳回'}`)
watch(() => props.modelValue, (visible) => { if (visible) reason.value = '' })
function close(): void {
  if (props.submitting) return
  emit('update:modelValue', false)
}
function confirm(): void {
  if (props.submitting) return
  if (!approved.value && !reason.value.trim()) return
  emit('confirm', reason.value.trim())
}
</script>
<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="min(520px, 92vw)"
    destroy-on-close
    :close-on-click-modal="!submitting"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div class="summary">
      <span>队伍</span>
      <strong>{{ teamName }}</strong>
    </div>
    <el-alert
      v-if="approved"
      type="success"
      :closable="false"
      show-icon
      :title="isTeacher ? '确认后，报名将进入管理员终审' : '确认后，报名将正式生效'"
      :description="isTeacher
        ? '请确认成员信息无误后再通过。'
        : '请确认报名赛道、成员信息和学校名额无误。'"
    />
    <el-alert
      v-else
      type="warning"
      :closable="false"
      show-icon
      title="驳回后，队伍需要修改并重新提交"
      :description="isTeacher
        ? '驳回原因会展示给队伍成员。'
        : '驳回原因会展示给队伍成员和指导教师。'"
    />
    <el-alert
      v-if="errorMessage"
      class="error-alert"
      type="error"
      :closable="false"
      show-icon
      title="提交没有成功"
      :description="errorMessage"
    />
    <el-form label-position="top" class="reason-form">
      <el-form-item :label="approved ? '审核说明（可选）' : '驳回原因（必填）'" :required="!approved">
        <el-input v-model="reason" type="textarea" :rows="4" maxlength="500" show-word-limit :placeholder="approved ? '可填写审核说明' : '请说明具体驳回原因'" />
      </el-form-item>
    </el-form>
    <template #footer>
      <el-button :disabled="submitting" @click="close">取消</el-button>
      <el-button :type="approved ? 'primary' : 'danger'" :loading="submitting" :disabled="!approved && !reason.trim()" @click="confirm">{{ approved ? '确认通过' : '确认驳回' }}</el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
.summary { display: grid; grid-template-columns: 72px 1fr; gap: 10px 14px; margin-bottom: 16px; padding: 14px; border-radius: 12px; background: #f4f8f6; }
.summary span { color: #7b8d85; }.summary strong { color: #1c3a32; }.reason-form { margin-top: 18px; }
.error-alert { margin-top: 12px; }
</style>
