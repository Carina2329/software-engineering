<script setup lang="ts">
/**
 * 教师工作台届次选择器。
 *
 * 加载教师待审批和已指导届次，展示待审批/指导队伍数量与状态，自动在有唯一待办届次时
 * 提供快捷进入入口，并处理加载、空态和错误重试。
 */
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'
import WorkspaceSurface from '../common/WorkspaceSurface.vue'
import { listTeacherWorkEditions } from '../../api/team'
import { useAuthStore } from '../../stores/auth'
import {
  EDITION_STATUS_LABELS,
} from '../../types/contest'
import type { TeacherWorkEditionItem } from '../../types/team'
import { getTeacherErrorMessage } from '../../views/teacher/teacherUi'

const props = defineProps<{
  mode: 'approval' | 'teams'
}>()

const emit = defineEmits<{
  select: [editionId: string]
}>()

const router = useRouter()
const auth = useAuthStore()
const loading = ref(false)
const loaded = ref(false)
const error = ref('')
const items = ref<TeacherWorkEditionItem[]>([])
let requestSequence = 0

const actionableItems = computed(() => items.value.filter((item) => (
  props.mode === 'approval'
    ? item.pending_approval_count > 0
    : item.guided_team_count > 0
)))

const heading = computed(() => (
  props.mode === 'approval' ? '待确认报名' : '指导届次'
))

const description = computed(() => (
  props.mode === 'approval'
    ? '选择一个届次，处理等待你确认的报名。'
    : '选择一个届次，查看你指导的队伍和报名进度。'
))

const emptyTitle = computed(() => (
  props.mode === 'approval' ? '当前没有待确认报名' : '当前没有指导队伍'
))

const emptyDescription = computed(() => (
  props.mode === 'approval'
    ? '学生提交报名并选择你为指导教师后，会显示在这里。'
    : '你确认指导的队伍会显示在这里。'
))

const buttonLabel = computed(() => (
  props.mode === 'approval' ? '处理报名确认' : '查看队伍'
))

function itemSummary(item: TeacherWorkEditionItem): string {
  if (props.mode === 'approval') {
    return item.guided_team_count > 0
      ? `待确认 ${item.pending_approval_count} 支 · 指导 ${item.guided_team_count} 支`
      : `待确认 ${item.pending_approval_count} 支`
  }
  return item.pending_approval_count > 0
    ? `指导 ${item.guided_team_count} 支 · 待确认 ${item.pending_approval_count} 支`
    : `指导 ${item.guided_team_count} 支`
}

async function load(): Promise<void> {
  const sequence = ++requestSequence
  loading.value = true
  error.value = ''
  try {
    const result = await listTeacherWorkEditions()
    if (sequence !== requestSequence) return
    items.value = result.items
    loaded.value = true
  } catch (loadError) {
    if (sequence !== requestSequence) return
    items.value = []
    error.value = getTeacherErrorMessage(
      loadError,
      '教师工作届次暂时加载失败，请稍后重试。',
    )
    loaded.value = true
  } finally {
    if (sequence === requestSequence) loading.value = false
  }
}

function openAlternative(): void {
  if (props.mode === 'approval' && auth.can('team:list')) {
    void router.push('/teams')
    return
  }
  if (props.mode === 'teams' && auth.can('team:approve')) {
    void router.push('/team-approvals')
    return
  }
  void router.push('/contests')
}

onMounted(load)
</script>

<template>
  <PageState
    v-if="loading && !loaded"
    state="loading"
    loading-text="正在整理教师工作届次"
  />

  <PageState
    v-else-if="error"
    state="error"
    title="工作届次暂时无法加载"
    :description="error"
    retry-text="重新加载"
    @retry="load"
  />

  <PageState
    v-else-if="loaded && actionableItems.length === 0"
    state="empty"
    :title="emptyTitle"
    :description="emptyDescription"
  >
    <template #actions>
      <el-button
        v-if="mode === 'approval' && auth.can('team:list')"
        type="primary"
        @click="openAlternative"
      >
        查看指导队伍
      </el-button>
      <el-button
        v-else-if="mode === 'teams' && auth.can('team:approve')"
        type="primary"
        @click="openAlternative"
      >
        查看待确认报名
      </el-button>
      <el-button v-else @click="openAlternative">浏览竞赛中心</el-button>
    </template>
  </PageState>

  <WorkspaceSurface
    v-else-if="loaded"
    class="teacher-work-picker"
    aria-label="教师工作届次"
  >
    <header class="picker-header">
      <div>
        <h2>{{ heading }}</h2>
        <p>{{ description }}</p>
      </div>
      <StatusTag
        :label="`${actionableItems.length} 个届次`"
        tone="info"
        effect="plain"
      />
    </header>

    <div class="picker-list">
      <article
        v-for="item in actionableItems"
        :key="item.edition_id"
        class="picker-row"
      >
        <div class="picker-row__main">
          <p class="picker-row__context">
            {{ item.contest_name }} · {{ EDITION_STATUS_LABELS[item.edition_status] }}
          </p>
          <h3>{{ item.edition_name }}</h3>
          <p class="picker-row__summary">{{ itemSummary(item) }}</p>
        </div>
        <div class="picker-row__action">
          <el-button
            type="primary"
            plain
            @click="emit('select', item.edition_id)"
          >
            {{ buttonLabel }}
          </el-button>
        </div>
      </article>
    </div>
  </WorkspaceSurface>
</template>

<style scoped>
.teacher-work-picker {
  min-width: 0;
}

.picker-header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-5) var(--space-6);
  border-bottom: 1px solid var(--color-border);
}

.picker-header h2,
.picker-header p {
  margin: 0;
}

.picker-header h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.picker-header p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.picker-list {
  min-width: 0;
}

.picker-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-5);
  min-height: 96px;
  padding: var(--space-4) var(--space-6);
}

.picker-row + .picker-row {
  border-top: 1px solid var(--color-border);
}

.picker-row__main {
  min-width: 0;
}

.picker-row__context {
  margin: 0 0 3px;
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.picker-row h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.picker-row__summary {
  margin: 4px 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.picker-row__action {
  display: flex;
  justify-content: flex-end;
}

.picker-row__action :deep(.el-button) {
  min-width: 112px;
}

@media (max-width: 640px) {
  .picker-header {
    padding: var(--space-4);
  }

  .picker-row {
    grid-template-columns: 1fr;
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .picker-row__action,
  .picker-row__action :deep(.el-button) {
    width: 100%;
  }
}
</style>
