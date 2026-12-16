<script setup lang="ts">
import { computed } from 'vue'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type {
  SubmittedWorkMaterial,
  WorkSubmissionDetail,
} from '../../types/work'
import {
  WORK_SUBMISSION_STATUS_LABELS,
  WORK_SUBMISSION_STATUS_TONES,
} from '../../types/work'
import StatusTag from '../common/StatusTag.vue'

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

function externalUrl(value: string | null | undefined): string | null {
  if (!value) return null
  try {
    const url = new URL(value)
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.toString() : null
  } catch {
    return null
  }
}

function materialModeLabel(material: SubmittedWorkMaterial): string {
  return material.material_mode === 'REQUIRED' ? '必填' : '选填'
}

function materialModeTone(material: SubmittedWorkMaterial): 'warning' | 'info' {
  return material.material_mode === 'REQUIRED' ? 'warning' : 'info'
}

function materialKindLabel(material: SubmittedWorkMaterial): string {
  return material.material_type === 'URL' ? '链接' : '文件'
}

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '大小未知'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10 * 1024 ? 1 : 0)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function mimeLabel(mimeType: string | null): string {
  const labels: Record<string, string> = {
    'application/pdf': 'PDF 文档',
    'application/msword': 'Word 文档',
    'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'Word 文档',
    'application/vnd.ms-excel': 'Excel 表格',
    'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'Excel 表格',
    'application/zip': '压缩包',
    'image/png': 'PNG 图片',
    'image/jpeg': 'JPG 图片',
    'text/plain': '文本文件',
  }
  return mimeType ? labels[mimeType] ?? mimeType : '文件'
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

      <div v-if="visibleMaterials.length === 0" class="materials-empty">
        <strong>当前版本没有可查看的材料</strong>
        <p>学生草稿和仅管理员材料不会在这里显示。</p>
      </div>

      <div v-else class="material-list">
        <article
          v-for="material in visibleMaterials"
          :key="material.submission_material_id"
          class="material-item"
        >
          <header class="material-item__header">
            <div>
              <span class="material-item__kind">{{ materialKindLabel(material) }}</span>
              <h4>{{ material.material_name }}</h4>
            </div>
            <StatusTag
              :label="materialModeLabel(material)"
              :tone="materialModeTone(material)"
              effect="plain"
            />
          </header>

          <template v-if="material.material_type === 'URL'">
            <a
              v-if="externalUrl(material.url_value)"
              class="material-url"
              :href="externalUrl(material.url_value) || undefined"
              target="_blank"
              rel="noopener noreferrer"
            >
              {{ material.url_value }}
            </a>
            <p v-else class="material-empty-value">
              {{ material.url_value || '未填写链接' }}
            </p>
          </template>

          <ul v-else-if="material.files.length > 0" class="material-files">
            <li
              v-for="file in material.files"
              :key="file.file_id"
              class="material-file"
            >
              <div class="material-file__copy">
                <strong>{{ file.file_name }}</strong>
                <span>{{ mimeLabel(file.mime_type) }} · {{ formatFileSize(file.file_size) }}</span>
              </div>
              <el-button
                plain
                :loading="downloadingFileId === file.file_id"
                :disabled="Boolean(downloadingFileId)"
                @click="emit('download', file.file_id, file.file_name)"
              >
                下载附件
              </el-button>
            </li>
          </ul>

          <p v-else class="material-empty-value">该材料尚未上传文件</p>
        </article>
      </div>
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

.detail-section h3,
.material-item h4 {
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

.materials-empty {
  padding: var(--space-5);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
  text-align: center;
}

.materials-empty strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.materials-empty p {
  margin: var(--space-1) 0 0;
  font-size: var(--font-size-sm);
}

.material-list {
  display: grid;
  gap: var(--space-3);
}

.material-item {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.material-item__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.material-item__header > div {
  min-width: 0;
}

.material-item__kind {
  display: inline-block;
  margin-bottom: var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.material-item h4 {
  font-size: var(--font-size-base);
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.material-item__header :deep(.status-tag) {
  flex: 0 0 auto;
}

.material-url {
  display: inline-block;
  margin-top: var(--space-3);
  color: var(--color-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.material-empty-value {
  margin: var(--space-3) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.material-files {
  display: grid;
  gap: var(--space-2);
  margin: var(--space-3) 0 0;
  padding: 0;
  list-style: none;
}

.material-file {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-width: 0;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.material-file__copy {
  min-width: 0;
}

.material-file__copy strong,
.material-file__copy span {
  display: block;
}

.material-file__copy strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.material-file__copy span {
  margin-top: 2px;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums lining-nums;
}

.material-file :deep(.el-button) {
  flex: 0 0 auto;
  min-height: 44px;
  margin: 0;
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

  .material-item__header,
  .material-file {
    align-items: stretch;
    flex-direction: column;
  }

  .material-item__header :deep(.status-tag) {
    align-self: flex-start;
  }

  .material-file :deep(.el-button) {
    width: 100%;
  }
}
</style>
