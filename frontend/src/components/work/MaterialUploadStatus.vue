<script setup lang="ts">
import { computed } from 'vue'
import type { FileUploadSessionSnapshot } from '../../upload/fileUploadSession'

const props = defineProps<{
  state: FileUploadSessionSnapshot
}>()

const emit = defineEmits<{
  pause: []
  resume: []
  cancel: []
}>()

const visible = computed(() =>
  props.state.status !== 'IDLE'
  && props.state.status !== 'COMPLETED'
  && props.state.status !== 'CANCELLED',
)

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

const showChunkProgress = computed(() =>
  props.state.totalChunks > 0
  && (props.state.status === 'UPLOADING' || props.state.status === 'RECOVERING'),
)
</script>

<template>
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
