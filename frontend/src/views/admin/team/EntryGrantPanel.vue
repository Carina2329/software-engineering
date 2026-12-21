<script setup lang="ts">
/**
 * 管理员资格名单维护面板。
 *
 * 按届次加载资格名单、学校和来源届次，支持 ACTIVE/REVOKED 状态筛选、URL 查询同步、
 * 列表加载/空/错重试；通过 EntryGrantMaintenanceEditor 收集批量操作并以幂等键提交，
 * 同时防止重复点击和关闭时的未提交数据丢失。
 */
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import PageState from '../../../components/common/PageState.vue'
import StatusTag from '../../../components/common/StatusTag.vue'
import EntryGrantMaintenanceEditor from '../../../components/team/EntryGrantMaintenanceEditor.vue'
import {
  batchEntryGrants,
  createTeamIdempotencyKey,
  getTeamErrorMessage,
  listEntryGrants,
} from '../../../api/team'
import { listContestEditions } from '../../../api/contest'
import { listSchools } from '../../../api/organization'
import type { EditionDetail, EditionItem } from '../../../types/contest'
import type { SchoolItem } from '../../../types/organization'
import type {
  EntryGrant,
  EntryGrantBatchItem,
  EntryGrantStatus,
  EntryGrantType,
} from '../../../types/team'
import {
  ENTRY_GRANT_STATUS_LABELS,
  ENTRY_GRANT_TYPE_LABELS,
} from '../../../types/team'

const props = defineProps<{
  editionId: string
  edition: EditionDetail
}>()

const route = useRoute()
const router = useRouter()

const grants = ref<EntryGrant[]>([])
const schools = ref<SchoolItem[]>([])
const sourceEditions = ref<EditionItem[]>([])
const status = ref<EntryGrantStatus | ''>('')
const loading = ref(false)
const loadError = ref('')
const optionsError = ref('')
const editorOpen = ref(false)
const submitting = ref(false)
const batchError = ref('')
const batchNotice = ref('')
const editorRef = ref<{
  clearQueue: () => void
  hasPending: () => boolean
} | null>(null)

const archived = computed(
  () => props.edition.status === 'ARCHIVED' || props.edition.read_only,
)
const activeCount = computed(
  () => grants.value.filter((grant) => grant.status === 'ACTIVE').length,
)
const revokedCount = computed(
  () => grants.value.filter((grant) => grant.status === 'REVOKED').length,
)
const listSummary = computed(() => {
  if (status.value === 'ACTIVE') return `共 ${activeCount.value} 条有效资格`
  if (status.value === 'REVOKED') return `共 ${revokedCount.value} 条已撤销记录`
  return `共 ${grants.value.length} 条记录`
})

function safeErrorMessage(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  if (/系统内部错误|50000|系统异常/.test(message)) return fallback
  return message
}

function schoolName(schoolId: string): string {
  return schools.value.find((school) => school.id === schoolId)?.school_name
    || '学校名称暂不可用'
}

function reasonText(grant: EntryGrant): string {
  if (grant.reason) return grant.reason
  return grant.status === 'REVOKED' ? '未填写撤销原因' : '—'
}

async function writeStatusQuery(): Promise<void> {
  const query = { ...route.query }
  if (status.value) {
    query.grant_status = status.value
  } else {
    delete query.grant_status
  }
  await router.replace({ query })
}

async function loadGrants(): Promise<void> {
  loading.value = true
  loadError.value = ''
  try {
    const data = await listEntryGrants(
      props.editionId,
      status.value || undefined,
    )
    grants.value = data.items
  } catch (error) {
    grants.value = []
    loadError.value = safeErrorMessage(
      error,
      '资格名单暂时加载失败，请稍后重试。',
    )
  } finally {
    loading.value = false
  }
}

async function loadOptions(): Promise<void> {
  optionsError.value = ''
  const [schoolResult, editionResult] = await Promise.allSettled([
    listSchools({ page: 1, size: 100 }),
    listContestEditions(props.edition.contest_id, {
      page: 1,
      size: 100,
      sort: '-year',
    }),
  ])
  const failures: string[] = []
  if (schoolResult.status === 'fulfilled') {
    schools.value = schoolResult.value.items
  } else {
    failures.push('学校目录')
  }
  if (editionResult.status === 'fulfilled') {
    sourceEditions.value = editionResult.value.items.filter(
      (edition) => edition.id !== props.editionId,
    )
  } else {
    failures.push('历史届次')
  }
  if (failures.length > 0) {
    optionsError.value = `${failures.join('和')}暂时无法读取，维护资格时可能缺少可选项。`
  }
}

async function changeStatus(): Promise<void> {
  batchNotice.value = ''
  await writeStatusQuery()
  await loadGrants()
}

async function reload(): Promise<void> {
  batchNotice.value = ''
  await loadGrants()
}

function openEditor(): void {
  batchError.value = ''
  batchNotice.value = ''
  editorOpen.value = true
}

async function closeEditor(): Promise<void> {
  if (editorRef.value?.hasPending()) {
    try {
      await ElMessageBox.confirm(
        '待提交的资格变更还没有保存，关闭后将丢失。确定关闭吗？',
        '关闭资格维护',
        {
          confirmButtonText: '关闭并丢弃',
          cancelButtonText: '继续维护',
          type: 'warning',
        },
      )
    } catch {
      return
    }
  }
  editorRef.value?.clearQueue()
  editorOpen.value = false
  batchError.value = ''
}

async function toggleEditor(): Promise<void> {
  if (editorOpen.value) {
    await closeEditor()
  } else {
    openEditor()
  }
}

async function submitBatch(items: EntryGrantBatchItem[]): Promise<void> {
  if (archived.value || submitting.value) return
  submitting.value = true
  batchError.value = ''
  batchNotice.value = ''
  try {
    const result = await batchEntryGrants(
      props.editionId,
      { items },
      createTeamIdempotencyKey(),
    )
    editorRef.value?.clearQueue()
    editorOpen.value = false
    const parts: string[] = []
    if (result.upserted_count > 0) parts.push(`新增或更新 ${result.upserted_count} 条`)
    if (result.revoked_count > 0) parts.push(`撤销 ${result.revoked_count} 条`)
    batchNotice.value = `资格名单已更新${parts.length ? `：${parts.join('，')}` : ''}。`
    await loadGrants()
  } catch (error) {
    batchError.value = safeErrorMessage(
      error,
      '资格名单提交失败，请检查变更后重试。',
    )
  } finally {
    submitting.value = false
  }
}

onMounted(async () => {
  const requestedStatus = typeof route.query.grant_status === 'string'
    ? route.query.grant_status
    : ''
  if (requestedStatus === 'ACTIVE' || requestedStatus === 'REVOKED') {
    status.value = requestedStatus
  }
  await Promise.all([loadGrants(), loadOptions()])
})
</script>

<template>
  <section class="grant-panel">
    <header class="panel-toolbar">
      <div>
        <h2>资格名单</h2>
        <p>{{ listSummary }}</p>
      </div>
      <div class="toolbar-actions">
        <el-select
          v-model="status"
          clearable
          placeholder="全部状态"
          aria-label="资格状态"
          @change="changeStatus"
        >
          <el-option value="ACTIVE" label="有效" />
          <el-option value="REVOKED" label="已撤销" />
        </el-select>
        <el-button plain :loading="loading" @click="reload">刷新列表</el-button>
        <el-button
          v-if="!archived"
          :type="editorOpen ? 'default' : 'primary'"
          :disabled="submitting"
          @click="toggleEditor"
        >
          {{ editorOpen ? '收起维护' : '维护资格名单' }}
        </el-button>
      </div>
    </header>

    <el-alert
      v-if="archived"
      type="warning"
      :closable="false"
      show-icon
      title="当前届次已归档"
      description="资格名单仅供查看，不能再新增、更新或撤销资格。"
    />

    <el-alert
      v-if="batchNotice"
      type="success"
      :closable="false"
      show-icon
      :title="batchNotice"
    />

    <el-alert
      v-if="batchError"
      type="error"
      :closable="false"
      show-icon
      title="资格变更没有保存"
      :description="batchError"
    />

    <template v-if="editorOpen && !archived">
      <el-alert
        v-if="optionsError"
        type="warning"
        :closable="false"
        show-icon
        :title="optionsError"
      />
      <EntryGrantMaintenanceEditor
        ref="editorRef"
        :grants="grants"
        :schools="schools"
        :source-editions="sourceEditions"
        :read-only="archived"
        :submitting="submitting"
        @submit="submitBatch"
        @cancel="closeEditor"
      />
    </template>

    <PageState
      v-if="loading && grants.length === 0"
      state="loading"
      loading-text="正在加载资格名单"
    />

    <PageState
      v-else-if="loadError"
      state="error"
      title="资格名单暂时无法加载"
      :description="loadError"
      @retry="loadGrants"
    />

    <PageState
      v-else-if="!loading && grants.length === 0"
      state="empty"
      :title="status ? '当前状态下没有资格记录' : '还没有资格名单记录'"
      :description="archived
        ? '这个届次归档前没有保存资格名单。'
        : '添加邀请或晋级资格后，名单会显示在这里。'"
    />

    <template v-else>
      <div v-loading="loading" class="results-wrap">
        <div class="desktop-results">
          <el-table :data="grants" row-key="id" class="grant-table">
            <el-table-column label="队长" min-width="130">
              <template #default="{ row }">
                <strong class="leader-name">{{ row.leader_name }}</strong>
              </template>
            </el-table-column>
            <el-table-column label="学校" min-width="180">
              <template #default="{ row }">{{ schoolName(row.school_id) }}</template>
            </el-table-column>
            <el-table-column prop="student_no" label="学号" min-width="140" />
            <el-table-column label="资格类型" width="120">
              <template #default="{ row }">
                {{ ENTRY_GRANT_TYPE_LABELS[row.grant_type as EntryGrantType] }}
              </template>
            </el-table-column>
            <el-table-column label="状态" width="104">
              <template #default="{ row }">
                <StatusTag
                  :label="ENTRY_GRANT_STATUS_LABELS[row.status as EntryGrantStatus]"
                  :tone="row.status === 'ACTIVE' ? 'success' : 'info'"
                />
              </template>
            </el-table-column>
            <el-table-column label="说明" min-width="190">
              <template #default="{ row }">
                <span class="reason-cell">{{ reasonText(row) }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="mobile-results">
          <article v-for="grant in grants" :key="grant.id" class="grant-card">
            <div class="grant-card__top">
              <div>
                <h3>{{ grant.leader_name }}</h3>
                <p>{{ grant.student_no }}</p>
              </div>
              <StatusTag
                :label="ENTRY_GRANT_STATUS_LABELS[grant.status]"
                :tone="grant.status === 'ACTIVE' ? 'success' : 'info'"
              />
            </div>
            <dl>
              <div>
                <dt>学校</dt>
                <dd>{{ schoolName(grant.school_id) }}</dd>
              </div>
              <div>
                <dt>资格类型</dt>
                <dd>{{ ENTRY_GRANT_TYPE_LABELS[grant.grant_type] }}</dd>
              </div>
              <div>
                <dt>说明</dt>
                <dd>{{ reasonText(grant) }}</dd>
              </div>
            </dl>
          </article>
        </div>
      </div>
    </template>
  </section>
</template>

<style scoped>
.grant-panel {
  display: grid;
  gap: var(--space-4);
  min-width: 0;
  padding: var(--space-5);
}

.panel-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
}

.panel-toolbar h2,
.panel-toolbar p {
  margin: 0;
}

.panel-toolbar h2 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
}

.panel-toolbar p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.toolbar-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.toolbar-actions :deep(.el-select) {
  width: 144px;
}

.toolbar-actions :deep(.el-button) {
  min-height: 44px;
}

.results-wrap {
  min-width: 0;
}

.desktop-results {
  min-width: 0;
}

.mobile-results {
  display: none;
}

.grant-table {
  width: 100%;
  --el-table-border-color: var(--color-border-light);
  --el-table-header-bg-color: var(--color-bg-subtle);
  --el-table-row-hover-bg-color: var(--color-bg-subtle);
  --el-table-header-text-color: var(--color-text-secondary);
  --el-table-text-color: var(--color-text-primary);
}

.grant-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.grant-table :deep(th.el-table__cell) {
  height: 48px;
  font-weight: var(--font-weight-semibold);
}

.grant-table :deep(td.el-table__cell) {
  height: 64px;
  vertical-align: middle;
}

.leader-name {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-semibold);
}

.reason-cell {
  color: var(--color-text-secondary);
  overflow-wrap: anywhere;
}

@media (max-width: 820px) {
  .grant-panel {
    gap: var(--space-3);
    padding: var(--space-4);
  }

  .panel-toolbar {
    align-items: stretch;
    flex-direction: column;
  }

  .toolbar-actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    justify-content: stretch;
  }

  .toolbar-actions :deep(.el-select) {
    grid-column: 1 / -1;
  }

  .toolbar-actions :deep(.el-select),
  .toolbar-actions :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }

  .desktop-results {
    display: none;
  }

  .mobile-results {
    display: grid;
    gap: var(--space-3);
  }

  .grant-card {
    display: grid;
    gap: var(--space-4);
    padding: var(--space-4);
    border: 1px solid var(--color-border);
    border-radius: var(--radius-md);
    background: var(--color-bg-surface);
  }

  .grant-card__top {
    display: flex;
    align-items: flex-start;
    justify-content: space-between;
    gap: var(--space-3);
  }

  .grant-card__top > div {
    min-width: 0;
  }

  .grant-card h3,
  .grant-card p {
    margin: 0;
  }

  .grant-card h3 {
    color: var(--color-text-primary);
    font-size: var(--font-size-base);
    overflow-wrap: anywhere;
  }

  .grant-card p {
    margin-top: var(--space-1);
    color: var(--color-text-secondary);
    font-size: var(--font-size-xs);
  }

  .grant-card dl {
    display: grid;
    gap: var(--space-3);
    margin: 0;
  }

  .grant-card dl div {
    display: grid;
    gap: var(--space-1);
  }

  .grant-card dt {
    color: var(--color-text-muted);
    font-size: var(--font-size-xs);
  }

  .grant-card dd {
    margin: 0;
    color: var(--color-text-primary);
    font-size: var(--font-size-sm);
    overflow-wrap: anywhere;
  }
}
</style>
