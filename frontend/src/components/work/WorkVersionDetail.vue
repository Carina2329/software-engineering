<script setup lang="ts">
import { computed } from 'vue'
import type { WorkSubmissionDetail } from '../../types/work'
import {
  WORK_SUBMISSION_STATUS_LABELS,
  WORK_SUBMISSION_STATUS_TONES,
} from '../../types/work'
import StatusTag from '../common/StatusTag.vue'
import WorkMaterialSnapshot from './WorkMaterialSnapshot.vue'

const props = defineProps<{
  detail: WorkSubmissionDetail
  downloadingFileId?: string | null
}>()

const emit = defineEmits<{
  download: [fileId: string, fileName: string]
}>()

const hasContent = computed(() => Boolean(
  props.detail.summary
  || props.detail.single_topic_title_snapshot
  || props.detail.single_topic_description_snapshot
  || props.detail.topic_name_snapshot
  || props.detail.topic_description_snapshot
  || props.detail.project_name
  || props.detail.project_direction
  || props.detail.project_description
  || props.detail.tech_keywords
  || props.detail.innovation_summary
))

const hasMaterials = computed(() => props.detail.materials.length > 0)

function downloadFile(fileId: string, fileName: string): void {
  emit('download', fileId, fileName)
}

function formatTime(value: string | null | undefined): string {
  if (!value) return '未记录'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return value
  return new Intl.DateTimeFormat('zh-CN', {
    timeZone: 'Asia/Shanghai',
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hour12: false,
  }).format(date)
}
</script>

<template>
  <article class="version-detail">
    <header class="version-detail__heading">
      <div>
        <h2>{{ detail.work_title || '未填写作品标题' }}</h2>
        <p>{{ detail.track_name_snapshot || '未记录赛道' }}</p>
      </div>
      <StatusTag
        :label="WORK_SUBMISSION_STATUS_LABELS[detail.status]"
        :tone="WORK_SUBMISSION_STATUS_TONES[detail.status]"
      />
    </header>

    <dl class="version-meta">
      <div>
        <dt>提交时间</dt>
        <dd>{{ formatTime(detail.submit_time) }}</dd>
      </div>
      <div v-if="detail.status === 'WITHDRAWN'">
        <dt>撤回时间</dt>
        <dd>{{ formatTime(detail.withdrawn_at) }}</dd>
      </div>
    </dl>

    <section v-if="hasContent" class="detail-section">
      <h3>作品内容</h3>
      <dl class="content-list">
        <div v-if="detail.summary">
          <dt>作品说明</dt>
          <dd>{{ detail.summary }}</dd>
        </div>
        <div v-if="detail.single_topic_title_snapshot">
          <dt>统一主题</dt>
          <dd>{{ detail.single_topic_title_snapshot }}</dd>
        </div>
        <div v-if="detail.single_topic_description_snapshot">
          <dt>主题说明</dt>
          <dd>{{ detail.single_topic_description_snapshot }}</dd>
        </div>
        <div v-if="detail.topic_name_snapshot">
          <dt>固定赛题</dt>
          <dd>
            {{ detail.topic_code_snapshot || '未记录编码' }} · {{ detail.topic_name_snapshot }}
          </dd>
        </div>
        <div v-if="detail.topic_description_snapshot">
          <dt>赛题说明</dt>
          <dd>{{ detail.topic_description_snapshot }}</dd>
        </div>
        <div v-if="detail.project_name">
          <dt>项目名称</dt>
          <dd>{{ detail.project_name }}</dd>
        </div>
        <div v-if="detail.project_direction">
          <dt>项目方向</dt>
          <dd>{{ detail.project_direction }}</dd>
        </div>
        <div v-if="detail.project_description">
          <dt>项目简介</dt>
          <dd>{{ detail.project_description }}</dd>
        </div>
        <div v-if="detail.tech_keywords">
          <dt>技术关键字</dt>
          <dd>{{ detail.tech_keywords }}</dd>
        </div>
        <div v-if="detail.innovation_summary">
          <dt>创新点简述</dt>
          <dd>{{ detail.innovation_summary }}</dd>
        </div>
      </dl>
    </section>

    <section v-if="hasMaterials" class="detail-section">
      <h3>作品材料</h3>
      <WorkMaterialSnapshot
        :materials="detail.materials"
        :downloading-file-id="downloadingFileId"
        :show-mode="false"
        @download="downloadFile"
      />
    </section>

    <p v-if="!hasContent && !hasMaterials" class="empty-version">
      当前版本没有可查看的作品说明或材料。
    </p>
  </article>
</template>

<style scoped>
.version-detail {
  display: grid;
  gap: var(--space-6);
  min-width: 0;
}

.version-detail__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.version-detail__heading > div {
  min-width: 0;
}

.version-detail__heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
  overflow-wrap: anywhere;
}

.version-detail__heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.version-meta {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(180px, 240px));
  gap: var(--space-3);
  margin: 0;
}

.version-meta div {
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border: 1px solid var(--color-border-light);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.version-meta dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.version-meta dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.detail-section {
  display: grid;
  gap: var(--space-3);
  min-width: 0;
}

.detail-section h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.content-list {
  display: grid;
  margin: 0;
  border-top: 1px solid var(--color-border-light);
}

.content-list > div {
  display: grid;
  grid-template-columns: 112px minmax(0, 1fr);
  gap: var(--space-4);
  padding: var(--space-3) 0;
  border-bottom: 1px solid var(--color-border-light);
}

.content-list dt {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.content-list dd {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.empty-version {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

@media (max-width: 640px) {
  .version-detail__heading {
    flex-direction: column;
  }

  .version-meta {
    grid-template-columns: 1fr;
  }

  .content-list > div {
    grid-template-columns: 1fr;
    gap: var(--space-1);
  }
}
</style>
