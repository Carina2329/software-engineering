<script setup lang="ts">
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type { WorkSubmissionDetail } from '../../types/work'
import {
  WORK_MATERIAL_LABELS,
  WORK_SUBMISSION_STATUS_LABELS,
  WORK_SUBMISSION_STATUS_TONES,
} from '../../types/work'
import StatusTag from '../common/StatusTag.vue'

defineProps<{
  detail: WorkSubmissionDetail
  downloadingFileId?: string | null
}>()

const emit = defineEmits<{
  download: [fileId: string, fileName: string]
}>()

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

function externalUrl(value: string | null | undefined): string | null {
  if (!value) return null
  try {
    const url = new URL(value)
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.toString() : null
  } catch {
    return null
  }
}
</script>

<template>
  <article class="version-detail">
    <header class="version-detail__heading">
      <div>
        <p class="eyebrow">VERSION SNAPSHOT</p>
        <h2>{{ detail.work_title || '未填写作品标题' }}</h2>
        <p>{{ detail.track_name_snapshot || '未记录赛道' }} · V{{ detail.version_no }}</p>
      </div>
      <div class="version-detail__tags">
        <StatusTag
          :label="WORK_SUBMISSION_STATUS_LABELS[detail.status]"
          :tone="WORK_SUBMISSION_STATUS_TONES[detail.status]"
        />
        <StatusTag :label="`V${detail.version_no}`" tone="info" />
      </div>
    </header>

    <dl class="version-meta">
      <div>
        <dt>提交时间</dt>
        <dd>{{ formatTime(detail.submit_time) }}</dd>
      </div>
      <div>
        <dt>内容锁定时间</dt>
        <dd>{{ formatTime(detail.lock_time) }}</dd>
      </div>
      <div v-if="detail.status === 'WITHDRAWN'">
        <dt>撤回时间</dt>
        <dd>{{ formatTime(detail.withdrawn_at) }}</dd>
      </div>
      <div>
        <dt>内容模式</dt>
        <dd>{{ CONTEST_TRACK_TOPIC_MODE_LABELS[detail.topic_mode_snapshot] }}</dd>
      </div>
    </dl>

    <section class="detail-section">
      <h3>作品内容</h3>
      <el-descriptions :column="1" border>
        <el-descriptions-item label="作品说明">
          {{ detail.summary || '未填写' }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.single_topic_title_snapshot" label="统一主题">
          {{ detail.single_topic_title_snapshot }}
        </el-descriptions-item>
        <el-descriptions-item
          v-if="detail.single_topic_description_snapshot"
          label="统一主题说明"
        >
          {{ detail.single_topic_description_snapshot }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.topic_name_snapshot" label="固定赛题">
          {{ detail.topic_code_snapshot || '未记录编码' }} · {{ detail.topic_name_snapshot }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.topic_description_snapshot" label="固定赛题说明">
          {{ detail.topic_description_snapshot }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.project_name" label="自拟项目名称">
          {{ detail.project_name }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.project_direction" label="项目方向">
          {{ detail.project_direction }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.project_description" label="项目简介">
          {{ detail.project_description }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.tech_keywords" label="技术关键字">
          {{ detail.tech_keywords }}
        </el-descriptions-item>
        <el-descriptions-item v-if="detail.innovation_summary" label="创新点简述">
          {{ detail.innovation_summary }}
        </el-descriptions-item>
        <el-descriptions-item label="演示视频">
          <a
            v-if="externalUrl(detail.demo_video_url)"
            :href="externalUrl(detail.demo_video_url) || undefined"
            target="_blank"
            rel="noopener noreferrer"
          >
            {{ detail.demo_video_url }}
          </a>
          <span v-else>{{ detail.demo_video_url || '未填写' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="Git 仓库">
          <a
            v-if="externalUrl(detail.git_repo_url)"
            :href="externalUrl(detail.git_repo_url) || undefined"
            target="_blank"
            rel="noopener noreferrer"
          >
            {{ detail.git_repo_url }}
          </a>
          <span v-else>{{ detail.git_repo_url || '未填写' }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </section>

    <section class="detail-section">
      <h3>作品附件</h3>
      <div v-if="detail.files.length" class="file-list">
        <el-button
          v-for="file in detail.files"
          :key="file.file_id"
          plain
          :loading="downloadingFileId === file.file_id"
          :disabled="Boolean(downloadingFileId)"
          @click="emit('download', file.file_id, file.file_name)"
        >
          下载 {{ WORK_MATERIAL_LABELS[file.file_type] }}：{{ file.file_name }}
        </el-button>
      </div>
      <p v-else class="empty-files">本版本没有关联的作品附件</p>
    </section>
  </article>
</template>

<style scoped>
.version-detail {
  display: grid;
  gap: var(--space-6);
}

.version-detail__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.version-detail__heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.version-detail__heading p {
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.version-detail__heading .eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: .14em;
}

.version-detail__tags {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.version-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-3);
  margin: 0;
}

.version-meta div {
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border: var(--border-light);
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
}

.detail-section h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.detail-section :deep(.el-descriptions__label) {
  width: 128px;
  color: var(--color-text-secondary);
}

.detail-section :deep(.el-descriptions__content) {
  color: var(--color-text-primary);
  line-height: var(--line-height-relaxed);
  overflow-wrap: anywhere;
}

.file-list {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.file-list :deep(.el-button) {
  min-height: 44px;
  margin-left: 0;
}

.empty-files {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

a {
  color: var(--color-primary);
  overflow-wrap: anywhere;
}

@media (max-width: 640px) {
  .version-detail__heading {
    flex-direction: column;
  }

  .version-detail__tags {
    justify-content: flex-start;
  }

  .version-meta {
    grid-template-columns: 1fr;
  }

  .detail-section :deep(.el-descriptions__label) {
    width: auto;
  }

  .file-list,
  .file-list :deep(.el-button) {
    width: 100%;
  }
}
</style>
