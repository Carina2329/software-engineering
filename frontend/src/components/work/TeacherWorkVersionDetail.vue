<script setup lang="ts">
import { computed } from 'vue'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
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

const visibleMaterials = computed(() => (
  [...(props.detail.materials ?? [])]
    .filter((material) => (
      material.visibility === 'BLIND_REVIEW'
      && material.material_mode !== 'DISABLED'
    ))
    .sort((left, right) => left.sort_no - right.sort_no)
))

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

function downloadFile(fileId: string, fileName: string): void {
  emit('download', fileId, fileName)
}

function topicModeLabel(): string {
  const mode = props.detail.topic_mode_snapshot
  return mode ? CONTEST_TRACK_TOPIC_MODE_LABELS[mode] ?? mode : '未记录'
}
</script>

<template>
  <article class="teacher-version-detail">
    <header class="version-detail__heading">
      <div>
        <p class="eyebrow">版本快照</p>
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
        <dd>{{ topicModeLabel() }}</dd>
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
      </el-descriptions>
    </section>

    <section class="detail-section" aria-labelledby="teacher-materials-title">
      <div class="section-heading">
        <div>
          <h3 id="teacher-materials-title">教师可见材料</h3>
          <p>仅展示允许教师查看的材料，内容保持只读。</p>
        </div>
        <span class="material-count">{{ visibleMaterials.length }} 项</span>
      </div>

      <WorkMaterialSnapshot
        :materials="visibleMaterials"
        :downloading-file-id="downloadingFileId"
        @download="downloadFile"
      />
    </section>
  </article>
</template>

<style scoped>
.teacher-version-detail {
  display: grid;
  min-width: 0;
  gap: var(--space-6);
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
  overflow-wrap: anywhere;
}

.version-detail__heading p {
  margin: var(--space-2) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.version-detail__heading .eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: 0.14em;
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
  min-width: 0;
  gap: var(--space-3);
}

.detail-section h3 {
  margin: 0;
  color: var(--color-text-primary);
}

.detail-section h3 {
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

.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.section-heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.material-count {
  flex: 0 0 auto;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  line-height: 1.5;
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
}
</style>
