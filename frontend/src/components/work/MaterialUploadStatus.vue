<script setup lang="ts">
import { computed } from 'vue'
import type { FileUploadSessionSnapshot } from '../../upload/fileUploadSession'

/**
 * 单个作品材料上传状态组件。
 *
 * 组件只接收会话快照并通过事件上报用户意图，不直接调用上传 API；这样上传状态、断点恢复和取消
 * 仍由 FileUploadSession/FileUploadCoordinator 统一管理，组件可以独立测试。
 */
const props = defineProps<{
  state: FileUploadSessionSnapshot
}>()

const emit = defineEmits<{
  pause: []
  resume: []
  cancel: []
}>()

/**
 * IDLE、COMPLETED、CANCELLED 时不展示状态条；其余状态（包括错误和暂停）保留操作入口，
 * 让用户可以继续重试、取消或等待合并完成。
 */
const visible = computed(() =>
  props.state.status !== 'IDLE'
  && props.state.status !== 'COMPLETED'
  && props.state.status !== 'CANCELLED',
)

/** 把状态机转换成用户能理解的文案；不显示内部 phase、HTTP 状态或技术错误码。 */
const statusText = computed(() => {
  switch (props.state.status) {
    case 'PREPARING':
      return '正在准备文件…'
    case 'RECOVERING':
      return '正在恢复上次上传…'
    case 'UPLOADING':
      return props.state.totalChunks > 0
        ? `已上传 ${props.state.uploadedChunks} / ${props.state.totalChunks}`
        : '正在上传文件…'
    case 'MERGING':
      return '正在完成上传，请稍候…'
    case 'COMPLETING':
      return '正在确认上传结果…'
    case 'CANCELLING':
      return '正在取消上传…'
    case 'PAUSED':
      return '上传已暂停，可继续上传'
    case 'ERROR':
      return '上传暂时中断，可重试或取消'
    default:
      return ''
  }
})

/**
 * 仅在上传/恢复且已有总分片数时显示“已上传/总数”，初始化或准备阶段不显示 0/0。
 */
const showChunkProgress = computed(() =>
  props.state.totalChunks > 0
  && (props.state.status === 'UPLOADING' || props.state.status === 'RECOVERING'),
)
</script>

<template>
  <!--
    状态区域使用 role=status 与 aria-live=polite，进度变化会以非打断方式播报给辅助技术。
    文件名、状态文案、进度条和操作按钮共享同一份快照，避免不同步。
  -->
  <div
    v-if="visible"
    class="material-upload-status"
    role="status"
    aria-live="polite"
  >
    <div class="upload-status-heading">
      <div>
        <strong>{{ state.fileName }}</strong>
        <span>{{ statusText }}</span>
      </div>
      <span v-if="showChunkProgress" class="upload-count">
        {{ state.uploadedChunks }} / {{ state.totalChunks }}
      </span>
    </div>
    <el-progress
      :percentage="state.percent"
      :stroke-width="8"
      :show-text="false"
    />
    <div class="upload-status-actions">
      <!-- 只有活动上传阶段可暂停；暂停后切换为继续上传，错误时文案改为重试上传。 -->
      <el-button
        v-if="state.canPause"
        plain
        @click="emit('pause')"
      >
        暂停上传
      </el-button>
      <el-button
        v-if="state.canResume"
        type="primary"
        plain
        @click="emit('resume')"
      >
        {{ state.status === 'ERROR' ? '重试上传' : '继续上传' }}
      </el-button>
      <el-button
        v-if="state.canCancel"
        type="danger"
        plain
        @click="emit('cancel')"
      >
        取消上传
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.material-upload-status {
  display: grid;
  gap: var(--space-3);
  min-width: 0;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.upload-status-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
  min-width: 0;
}

.upload-status-heading > div {
  display: grid;
  gap: var(--space-1);
  min-width: 0;
}

.upload-status-heading strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.upload-status-heading span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.upload-status-heading .upload-count {
  flex: 0 0 auto;
  color: var(--color-primary);
  font-variant-numeric: lining-nums tabular-nums;
  white-space: nowrap;
}

.upload-status-actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.upload-status-actions :deep(.el-button) {
  min-height: 44px;
}

@media (max-width: 520px) {
  .upload-status-heading {
    flex-direction: column;
  }

  .upload-status-actions :deep(.el-button) {
    flex: 1 1 120px;
    margin-left: 0;
  }
}
</style>
