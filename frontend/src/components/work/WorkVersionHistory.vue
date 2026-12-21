<script setup lang="ts">
import type { WorkSubmissionItem } from '../../types/work'
import {
  WORK_SUBMISSION_STATUS_LABELS,
  WORK_SUBMISSION_STATUS_TONES,
} from '../../types/work'
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'

withDefaults(defineProps<{
  items: WorkSubmissionItem[]
  currentId: string | null
  eyebrow?: string
  title?: string
  description?: string
  emptyTitle?: string
  emptyDescription?: string
  currentLabel?: string
  showUpdatedAt?: boolean
}>(), {
  eyebrow: '历史版本',
  title: '作品版本',
  description: '旧版本内容不会因新草稿修改而变化。',
  emptyTitle: '还没有作品版本',
  emptyDescription: '开始填写作品并保存后，这里会出现草稿和提交记录。',
  currentLabel: '当前',
  showUpdatedAt: true,
})

const emit = defineEmits<{
  view: [id: string]
}>()

function formatTime(value: string | null): string {
  if (!value) return '未提交'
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
  <section class="version-history">
    <div class="history-heading">
      <div>
        <p v-if="eyebrow" class="eyebrow">{{ eyebrow }}</p>
        <h2>{{ title }}</h2>
        <p>{{ description }}</p>
      </div>
    </div>

    <PageState
      v-if="items.length === 0"
      state="empty"
      :title="emptyTitle"
      :description="emptyDescription"
    />
    <div v-else class="history-table table-wrap">
      <el-table :data="items" row-key="id">
        <el-table-column label="版本" width="90">
          <template #default="{ row }">V{{ row.version_no }}</template>
        </el-table-column>
        <el-table-column label="状态" width="110">
          <template #default="{ row }">
            <StatusTag
              :label="WORK_SUBMISSION_STATUS_LABELS[row.status as keyof typeof WORK_SUBMISSION_STATUS_LABELS]"
              :tone="WORK_SUBMISSION_STATUS_TONES[row.status as keyof typeof WORK_SUBMISSION_STATUS_TONES]"
            />
          </template>
        </el-table-column>
        <el-table-column label="作品标题" min-width="180">
          <template #default="{ row }">{{ row.work_title || '未填写标题' }}</template>
        </el-table-column>
        <el-table-column label="赛道" min-width="140">
          <template #default="{ row }">{{ row.track_name || '未记录' }}</template>
        </el-table-column>
        <el-table-column label="提交时间" min-width="170">
          <template #default="{ row }">{{ formatTime(row.submit_time) }}</template>
        </el-table-column>
        <el-table-column v-if="showUpdatedAt" label="最近更新" min-width="170">
          <template #default="{ row }">{{ formatTime(row.updated_at) }}</template>
        </el-table-column>
        <el-table-column label="操作" width="90" fixed="right">
          <template #default="{ row }">
            <el-button
              link
              type="primary"
              :disabled="row.id === currentId"
              @click="emit('view', row.id)"
            >
              {{ row.id === currentId ? currentLabel : '查看' }}
            </el-button>
          </template>
        </el-table-column>
      </el-table>
    </div>
    <div v-if="items.length" class="history-mobile-list">
      <article v-for="row in items" :key="row.id" class="history-mobile-item">
        <div class="history-mobile-item__heading">
          <div>
            <strong>{{ row.work_title || '未填写标题' }}</strong>
            <span>版本 V{{ row.version_no }}</span>
          </div>
          <StatusTag
            :label="WORK_SUBMISSION_STATUS_LABELS[row.status as keyof typeof WORK_SUBMISSION_STATUS_LABELS]"
            :tone="WORK_SUBMISSION_STATUS_TONES[row.status as keyof typeof WORK_SUBMISSION_STATUS_TONES]"
          />
        </div>
        <dl>
          <div><dt>赛道</dt><dd>{{ row.track_name || '未记录' }}</dd></div>
          <div><dt>提交时间</dt><dd>{{ formatTime(row.submit_time) }}</dd></div>
          <div v-if="showUpdatedAt"><dt>最近更新</dt><dd>{{ formatTime(row.updated_at) }}</dd></div>
        </dl>
        <el-button
          plain
          :disabled="row.id === currentId"
          @click="emit('view', row.id)"
        >
          {{ row.id === currentId ? currentLabel : '查看版本' }}
        </el-button>
      </article>
    </div>
  </section>
</template>

<style scoped>
.version-history {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.history-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.history-heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.history-heading .eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: .14em;
}

.table-wrap {
  min-width: 0;
  overflow-x: auto;
}

.table-wrap :deep(.el-table .el-button.is-link) {
  min-width: 44px;
  min-height: 44px;
}

.history-mobile-list {
  display: none;
}

@media (max-width: 760px) {
  .history-table {
    display: none;
  }

  .history-mobile-list {
    display: grid;
    gap: var(--space-3);
  }

  .history-mobile-item {
    display: grid;
    gap: var(--space-3);
    padding: var(--space-4);
    border: 1px solid var(--color-border);
    border-radius: var(--radius-md);
    background: var(--color-bg-subtle);
  }

  .history-mobile-item__heading {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--space-3);
  }

  .history-mobile-item__heading > div {
    display: grid;
    min-width: 0;
    gap: var(--space-1);
  }

  .history-mobile-item__heading strong {
    color: var(--color-text-primary);
    overflow-wrap: anywhere;
  }

  .history-mobile-item__heading span {
    color: var(--color-text-muted);
    font-size: var(--font-size-xs);
  }

  .history-mobile-item dl {
    display: grid;
    gap: var(--space-2);
    margin: 0;
  }

  .history-mobile-item dl > div {
    display: grid;
    grid-template-columns: 72px minmax(0, 1fr);
    gap: var(--space-3);
  }

  .history-mobile-item dt {
    color: var(--color-text-muted);
    font-size: var(--font-size-xs);
  }

  .history-mobile-item dd {
    min-width: 0;
    margin: 0;
    color: var(--color-text-primary);
    font-size: var(--font-size-sm);
    overflow-wrap: anywhere;
  }

  .history-mobile-item :deep(.el-button) {
    width: 100%;
    min-height: 44px;
    margin-left: 0;
  }
}
</style>
