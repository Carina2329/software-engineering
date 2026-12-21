<script setup lang="ts">
/**
 * 动态作品材料快照的公共展示组件：教师只读页、管理端详情等复用同一套渲染。
 *
 * 它只接收冻结的 material 快照（名称、类型、模式、可见性、排序、URL 值、文件元数据），不读取当前
 * edition 模板，因此历史作品不会因为管理员后来改模板而变样，也不会回退旧的固定材料字段。
 * FILE 项渲染文件列表并请父级处理鉴权下载；URL 项经 externalUrl 白名单校验后才生成可点击外链；
 * 空/非法值不生成危险 href。纯展示组件，不直接调用后端、不改变数据。
 */
import type { SubmittedWorkMaterial } from '../../types/work'
import StatusTag from '../common/StatusTag.vue'
import {
  WORK_MATERIAL_COPY,
  workMaterialModeLabel,
} from './workMaterialCopy'

withDefaults(defineProps<{
  materials: SubmittedWorkMaterial[]
  downloadingFileId?: string | null
  showMode?: boolean
}>(), {
  downloadingFileId: null,
  showMode: true,
})

const emit = defineEmits<{
  download: [fileId: string, fileName: string]
}>()

/** 只允许能解析为 http/https 的外链；javascript/data 等协议返回 null，模板便不会渲染成可点击链接。 */
function externalUrl(value: string | null): string | null {
  if (!value) return null
  try {
    const url = new URL(value)
    return url.protocol === 'http:' || url.protocol === 'https:'
      ? url.toString()
      : null
  } catch {
    return null
  }
}

/** 把字节数格式化为 KB/MB/GB 可读文本，仅用于展示，真实大小校验在后端完成。 */
function formatSize(size: number): string {
  if (size >= 1024 * 1024 * 1024) return `${(size / 1024 / 1024 / 1024).toFixed(1)} GB`
  if (size >= 1024 * 1024) return `${(size / 1024 / 1024).toFixed(1)} MB`
  if (size >= 1024) return `${(size / 1024).toFixed(1)} KB`
  return `${size} B`
}

</script>

<template>
  <div v-if="materials.length" class="material-snapshot">
    <section
      v-for="material in materials"
      :key="material.submission_material_id"
      class="snapshot-item"
    >
      <div class="snapshot-heading">
        <strong>{{ material.material_name }}</strong>
        <StatusTag
          v-if="showMode"
          :label="workMaterialModeLabel(material.material_mode)"
          :tone="material.material_mode === 'REQUIRED' ? 'warning' : 'info'"
        />
      </div>
      <template v-if="material.material_type === 'URL'">
        <a
          v-if="externalUrl(material.url_value)"
          :href="externalUrl(material.url_value) || undefined"
          target="_blank"
          rel="noopener noreferrer"
        >
          {{ material.url_value }}
        </a>
        <span v-else class="empty-value">
          {{ material.url_value || WORK_MATERIAL_COPY.noUrl }}
        </span>
      </template>
      <template v-else>
        <div v-if="material.files.length" class="snapshot-files">
          <el-button
            v-for="file in material.files"
            :key="file.file_id"
            plain
            :loading="downloadingFileId === file.file_id"
            :disabled="Boolean(downloadingFileId)"
            @click="emit('download', file.file_id, file.file_name)"
          >
            {{ WORK_MATERIAL_COPY.downloadAttachment }}：{{ file.file_name }} · {{ formatSize(file.file_size) }}
          </el-button>
        </div>
        <span v-else class="empty-value">{{ WORK_MATERIAL_COPY.noFile }}</span>
      </template>
    </section>
  </div>
  <p v-else class="empty-value">{{ WORK_MATERIAL_COPY.noMaterialsInVersion }}</p>
</template>

<style scoped>
.material-snapshot {
  display: grid;
  gap: var(--space-3);
  min-width: 0;
}

.snapshot-item {
  display: grid;
  gap: var(--space-2);
  min-width: 0;
  padding: var(--space-3) 0;
  border-top: 1px solid var(--color-border-light);
}

.snapshot-item:first-child {
  padding-top: 0;
  border-top: 0;
}

.snapshot-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.snapshot-heading strong {
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.snapshot-item a,
.empty-value {
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.snapshot-item a {
  color: var(--color-primary);
}

.snapshot-files {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
}

.snapshot-files :deep(.el-button) {
  min-height: 44px;
  margin-left: 0;
  white-space: normal;
}
</style>
