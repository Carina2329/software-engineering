<script setup lang="ts">
/**
 * 报名流程时间线组件，按当前队伍/报名状态计算步骤进度和提示文案，并自适应窄屏布局。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import WorkspaceSurface from '../common/WorkspaceSurface.vue'
import type { TeamDetail } from '../../types/team'

interface StatusNotice {
  type: 'success' | 'info' | 'warning' | 'error'
  title: string
  description: string
}

const props = withDefaults(defineProps<{
  detail: TeamDetail
  registrationOpen?: boolean
}>(), {
  registrationOpen: true,
})

const compact = ref(false)
let mediaQuery: MediaQueryList | null = null

function syncViewport(event?: MediaQueryListEvent): void {
  compact.value = event ? event.matches : Boolean(mediaQuery?.matches)
}

onMounted(() => {
  mediaQuery = window.matchMedia('(max-width: 640px)')
  syncViewport()
  mediaQuery.addEventListener('change', syncViewport)
})

onBeforeUnmount(() => {
  mediaQuery?.removeEventListener('change', syncViewport)
})

const activeStep = computed(() => {
  if (props.detail.status === 'APPROVED') return 4
  if (props.detail.status === 'PENDING_ADMIN') return 2
  if (props.detail.status === 'PENDING_TEACHER') return 1
  if (props.detail.status === 'REJECTED') {
    return props.detail.current_reject_stage === 'ADMIN' ? 2 : 1
  }
  return 0
})

const processStatus = computed(() => (
  props.detail.status === 'REJECTED' ? 'error' : 'process'
))

const statusNotice = computed<StatusNotice | null>(() => {
  const detail = props.detail
  if (detail.status === 'PENDING_TEACHER') {
    return {
      type: 'info',
      title: '等待指导教师确认',
      description: '指导教师确认后，报名会进入管理员终审。',
    }
  }
  if (detail.status === 'PENDING_ADMIN') {
    return {
      type: 'info',
      title: '教师已确认，等待管理员终审',
      description: '管理员审核通过后，报名正式生效。',
    }
  }
  if (!props.registrationOpen) {
    const rejectedReason = detail.status === 'REJECTED' && detail.current_reject_reason
      ? `驳回原因：${detail.current_reject_reason}。`
      : ''
    return {
      type: 'warning',
      title: '报名已截止',
      description: `${rejectedReason}本次报名已结束，不能继续提交或修改报名。`,
    }
  }
  if (detail.status === 'REJECTED') {
    return {
      type: 'error',
      title: detail.current_reject_stage === 'ADMIN'
        ? '管理员已驳回报名'
        : '指导教师已驳回报名',
      description: detail.current_reject_reason || '请修改队伍资料后重新提交。',
    }
  }
  if (detail.status === 'WITHDRAWN') {
    return {
      type: 'warning',
      title: '报名已撤回',
      description: '修改队伍资料并保存后，可以重新提交报名。',
    }
  }
  return null
})
</script>

<template>
  <el-alert
    v-if="detail.status === 'APPROVED'"
    class="approved-notice"
    type="success"
    :closable="false"
    show-icon
    title="报名已通过"
    description="成员和指导教师信息已冻结，无需再次提交。"
  />

  <WorkspaceSurface
    v-else
    class="progress-card"
    padded
    aria-label="报名进度"
  >
    <section class="timeline-panel">
      <h2>报名进度</h2>
      <el-steps
        :active="activeStep"
        :process-status="processStatus"
        finish-status="success"
        :align-center="!compact"
        :direction="compact ? 'vertical' : 'horizontal'"
      >
        <el-step title="填写队伍" />
        <el-step title="教师确认" />
        <el-step title="管理员终审" />
        <el-step title="报名通过" />
      </el-steps>
      <el-alert
        v-if="statusNotice"
        :type="statusNotice.type"
        :closable="false"
        show-icon
        :title="statusNotice.title"
        :description="statusNotice.description"
      />
    </section>
  </WorkspaceSurface>
</template>

<style scoped>
.approved-notice {
  width: 100%;
}

.progress-card {
  min-width: 0;
}

.timeline-panel {
  display: grid;
  gap: var(--space-5);
}

.timeline-panel h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.timeline-panel :deep(.el-step__title) {
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

@media (max-width: 640px) {
  .timeline-panel :deep(.el-step__main) {
    text-align: left;
  }

  .timeline-panel :deep(.el-step__title) {
    padding-bottom: var(--space-3);
  }
}
</style>
