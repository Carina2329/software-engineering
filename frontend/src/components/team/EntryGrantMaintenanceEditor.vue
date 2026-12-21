<script setup lang="ts">
/**
 * 届次资格名单批量维护编辑器。
 *
 * 支持 UPSERT/REVOKE 两种操作，校验学校、学号、资格类型和重复项后加入待提交队列；
 * 计算新增/撤销数量并展示操作摘要，最终把批量项交给父页面调用带幂等键的提交接口。
 */
import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import StatusTag from '../common/StatusTag.vue'
import type {
  EntryGrant,
  EntryGrantBatchItem,
  EntryGrantType,
} from '../../types/team'
import { ENTRY_GRANT_TYPE_LABELS } from '../../types/team'

interface SchoolOption {
  id: string
  school_name: string
}

interface EditionOption {
  id: string
  edition_name: string
  year: number
}

interface QueueEntry {
  key: string
  label: string
  summary: string
  item: EntryGrantBatchItem
}

const props = withDefaults(defineProps<{
  grants: EntryGrant[]
  schools?: SchoolOption[]
  sourceEditions?: EditionOption[]
  readOnly?: boolean
  submitting?: boolean
}>(), {
  schools: () => [],
  sourceEditions: () => [],
  readOnly: false,
  submitting: false,
})

const emit = defineEmits<{
  submit: [items: EntryGrantBatchItem[]]
  cancel: []
}>()

const mode = ref<'UPSERT' | 'REVOKE'>('UPSERT')
const queue = ref<QueueEntry[]>([])
const activeGrants = computed(
  () => props.grants.filter((grant) => grant.status === 'ACTIVE'),
)
const upsert = reactive({
  grant_type: 'QUALIFIED' as EntryGrantType,
  leader_name: '',
  school_id: '',
  student_no: '',
  source_edition_id: '',
  reason: '',
})
const revoke = reactive({
  grant_id: '',
  reason: '',
})
const upsertCount = computed(
  () => queue.value.filter((entry) => entry.item.action === 'UPSERT').length,
)
const revokeCount = computed(
  () => queue.value.filter((entry) => entry.item.action === 'REVOKE').length,
)
const queueSummary = computed(() => {
  const parts: string[] = []
  if (upsertCount.value > 0) parts.push(`新增或更新 ${upsertCount.value} 项`)
  if (revokeCount.value > 0) parts.push(`撤销 ${revokeCount.value} 项`)
  return parts.join('、')
})

function schoolName(schoolId: string): string {
  return props.schools.find((school) => school.id === schoolId)?.school_name
    || '未识别学校'
}

function existingGrantFor(schoolId: string, studentNo: string): EntryGrant | null {
  const normalized = studentNo.trim().toUpperCase()
  return activeGrants.value.find(
    (grant) => grant.school_id === schoolId
      && grant.student_no.toUpperCase() === normalized,
  ) ?? null
}

function addUpsert(): void {
  const leaderName = upsert.leader_name.trim()
  const studentNo = upsert.student_no.trim().toUpperCase()
  if (!leaderName || !upsert.school_id || !studentNo) {
    ElMessage.warning('请填写队长姓名、学校和学号')
    return
  }
  const existing = existingGrantFor(upsert.school_id, studentNo)
  const entry: QueueEntry = {
    key: `upsert:${upsert.school_id}:${studentNo}`,
    label: existing ? '更新资格' : '新增资格',
    summary: `${leaderName} · ${studentNo} · ${schoolName(upsert.school_id)}`,
    item: {
      action: 'UPSERT',
      grant_type: upsert.grant_type,
      leader_user_id: null,
      leader_name: leaderName,
      school_id: upsert.school_id,
      student_no: studentNo,
      source_edition_id: upsert.source_edition_id || null,
      source_team_code: null,
      reason: upsert.reason.trim() || null,
    },
  }
  const existingIndex = queue.value.findIndex((value) => value.key === entry.key)
  if (existingIndex >= 0) {
    queue.value.splice(existingIndex, 1, entry)
  } else {
    queue.value.push(entry)
  }
  Object.assign(upsert, {
    leader_name: '',
    school_id: '',
    student_no: '',
    source_edition_id: '',
    reason: '',
  })
}

function addRevoke(): void {
  const grant = activeGrants.value.find((item) => item.id === revoke.grant_id)
  if (!grant) {
    ElMessage.warning('请选择要撤销的有效资格')
    return
  }
  const entry: QueueEntry = {
    key: `revoke:${grant.id}`,
    label: '撤销资格',
    summary: `${grant.leader_name} · ${grant.student_no} · ${schoolName(grant.school_id)}`,
    item: {
      action: 'REVOKE',
      grant_id: grant.id,
      version: grant.version,
      reason: revoke.reason.trim() || null,
    },
  }
  const existingIndex = queue.value.findIndex((value) => value.key === entry.key)
  if (existingIndex >= 0) {
    queue.value.splice(existingIndex, 1, entry)
  } else {
    queue.value.push(entry)
  }
  revoke.grant_id = ''
  revoke.reason = ''
}

function removeFromQueue(index: number): void {
  queue.value.splice(index, 1)
}

function clearQueue(): void {
  queue.value = []
}

function submit(): void {
  if (queue.value.length === 0) {
    ElMessage.warning('请先添加至少一项资格变更')
    return
  }
  emit('submit', queue.value.map((entry) => ({ ...entry.item })))
}

function hasPending(): boolean {
  return queue.value.length > 0
}

defineExpose({ clearQueue, hasPending })
</script>

<template>
  <section class="grant-editor" aria-label="维护资格名单">
    <header class="grant-editor__heading">
      <div>
        <h3>维护资格名单</h3>
        <p>先添加变更，确认无误后统一提交。</p>
      </div>
    </header>

    <div class="mode-switch" role="tablist" aria-label="资格维护方式">
      <button
        type="button"
        class="mode-button"
        :class="{ 'is-active': mode === 'UPSERT' }"
        :disabled="readOnly || submitting"
        role="tab"
        :aria-selected="mode === 'UPSERT'"
        @click="mode = 'UPSERT'"
      >
        新增或更新
      </button>
      <button
        type="button"
        class="mode-button"
        :class="{ 'is-active': mode === 'REVOKE' }"
        :disabled="readOnly || submitting"
        role="tab"
        :aria-selected="mode === 'REVOKE'"
        @click="mode = 'REVOKE'"
      >
        撤销资格
      </button>
    </div>

    <div v-if="mode === 'UPSERT'" class="form-grid">
      <label class="form-field">
        <span>资格类型</span>
        <el-select v-model="upsert.grant_type" :disabled="readOnly || submitting">
          <el-option
            v-for="(label, value) in ENTRY_GRANT_TYPE_LABELS"
            :key="value"
            :value="value"
            :label="label"
          />
        </el-select>
      </label>
      <label class="form-field">
        <span>队长姓名</span>
        <el-input
          v-model="upsert.leader_name"
          maxlength="32"
          placeholder="输入队长姓名"
          :disabled="readOnly || submitting"
        />
      </label>
      <label class="form-field">
        <span>学校</span>
        <el-select
          v-model="upsert.school_id"
          filterable
          placeholder="选择学校"
          :disabled="readOnly || submitting"
        >
          <el-option
            v-for="school in schools"
            :key="school.id"
            :value="school.id"
            :label="school.school_name"
          />
        </el-select>
      </label>
      <label class="form-field">
        <span>学号</span>
        <el-input
          v-model="upsert.student_no"
          maxlength="20"
          placeholder="输入学号"
          :disabled="readOnly || submitting"
        />
      </label>
      <label class="form-field form-field--wide">
        <span>原参赛届次（可选）</span>
        <el-select
          v-model="upsert.source_edition_id"
          clearable
          filterable
          placeholder="如为晋级资格，可选择来源届次"
          :disabled="readOnly || submitting"
        >
          <el-option
            v-for="item in sourceEditions"
            :key="item.id"
            :value="item.id"
            :label="`${item.edition_name}（${item.year}）`"
          />
        </el-select>
      </label>
      <label class="form-field form-field--wide">
        <span>说明（可选）</span>
        <el-input
          v-model="upsert.reason"
          maxlength="500"
          placeholder="填写资格依据或补充说明"
          :disabled="readOnly || submitting"
        />
      </label>
      <div class="form-action">
        <el-button
          type="primary"
          plain
          :disabled="readOnly || submitting"
          @click="addUpsert"
        >
          加入待提交列表
        </el-button>
      </div>
    </div>

    <div v-else class="form-grid">
      <label class="form-field form-field--wide">
        <span>选择要撤销的资格</span>
        <el-select
          v-model="revoke.grant_id"
          filterable
          placeholder="选择有效资格"
          :disabled="readOnly || submitting"
        >
          <el-option
            v-for="grant in activeGrants"
            :key="grant.id"
            :value="grant.id"
            :label="`${grant.leader_name} · ${grant.student_no} · ${schoolName(grant.school_id)}`"
          />
        </el-select>
      </label>
      <label class="form-field form-field--wide">
        <span>撤销原因（可选）</span>
        <el-input
          v-model="revoke.reason"
          maxlength="500"
          placeholder="填写撤销依据或补充说明"
          :disabled="readOnly || submitting"
        />
      </label>
      <div class="form-action">
        <el-button
          type="danger"
          plain
          :disabled="readOnly || submitting"
          @click="addRevoke"
        >
          加入待提交列表
        </el-button>
      </div>
    </div>

    <section class="pending-section" aria-labelledby="pending-grant-title">
      <div class="pending-section__heading">
        <h4 id="pending-grant-title">待提交变更</h4>
        <span v-if="queue.length > 0">共 {{ queue.length }} 项</span>
      </div>

      <div v-if="queue.length > 0" class="pending-list">
        <article
          v-for="(entry, index) in queue"
          :key="entry.key"
          class="pending-row"
        >
          <StatusTag
            :label="entry.label"
            :tone="entry.item.action === 'REVOKE' ? 'danger' : 'success'"
            effect="plain"
          />
          <span>{{ entry.summary }}</span>
          <el-button
            link
            type="danger"
            :disabled="submitting"
            @click="removeFromQueue(index)"
          >
            移除
          </el-button>
        </article>
      </div>
      <p v-else class="pending-empty">还没有待提交变更。</p>
    </section>

    <footer class="grant-editor__footer">
      <span v-if="queue.length > 0">{{ queueSummary }}</span>
      <div>
        <el-button :disabled="submitting" @click="emit('cancel')">取消</el-button>
        <el-button
          type="primary"
          :loading="submitting"
          :disabled="readOnly || queue.length === 0"
          @click="submit"
        >
          提交 {{ queue.length }} 项变更
        </el-button>
      </div>
    </footer>
  </section>
</template>

<style scoped>
.grant-editor {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
}

.grant-editor__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.grant-editor__heading h3,
.grant-editor__heading p {
  margin: 0;
}

.grant-editor__heading :deep(.el-button) {
  flex: 0 0 auto;
  min-width: fit-content;
  white-space: nowrap;
}

.grant-editor__heading h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.grant-editor__heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.mode-switch {
  display: inline-flex;
  width: fit-content;
  max-width: 100%;
  padding: 3px;
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mode-button {
  min-height: 40px;
  padding: 0 var(--space-4);
  border: 0;
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: transparent;
  font: inherit;
  font-size: var(--font-size-sm);
  cursor: pointer;
}

.mode-button.is-active {
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-weight: var(--font-weight-semibold);
}

.mode-button:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.mode-button:focus-visible {
  outline: 2px solid var(--color-primary);
  outline-offset: 2px;
}

.form-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: var(--space-3);
}

.form-field {
  display: grid;
  min-width: 0;
  gap: var(--space-2);
}

.form-field--wide {
  grid-column: span 2;
}

.form-field > span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.form-field :deep(.el-select),
.form-field :deep(.el-input) {
  width: 100%;
}

.form-field :deep(.el-input__wrapper),
.form-field :deep(.el-select__wrapper) {
  min-height: 44px;
}

.form-action {
  display: flex;
  grid-column: 1 / -1;
  justify-content: flex-end;
}

.form-action :deep(.el-button) {
  min-height: 44px;
}

.pending-section {
  display: grid;
  gap: var(--space-2);
}

.pending-section__heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
}

.pending-section__heading h4 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.pending-section__heading span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.pending-list {
  overflow: hidden;
  border: 1px solid var(--color-border);
  border-radius: var(--radius-sm);
  background: var(--color-bg-surface);
}

.pending-row {
  display: grid;
  grid-template-columns: auto minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-3);
  min-height: 52px;
  padding: var(--space-2) var(--space-3);
}

.pending-row + .pending-row {
  border-top: 1px solid var(--color-border-light);
}

.pending-row > span {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.pending-row :deep(.el-button) {
  min-height: 40px;
}

.pending-empty {
  margin: 0;
  padding: var(--space-4);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  background: var(--color-bg-surface);
  font-size: var(--font-size-sm);
  text-align: center;
}

.grant-editor__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding-top: var(--space-2);
}

.grant-editor__footer > span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.grant-editor__footer > div {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.grant-editor__footer :deep(.el-button) {
  min-height: 44px;
}

@media (max-width: 900px) {
  .form-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}

@media (max-width: 640px) {
  .grant-editor {
    padding: var(--space-3);
  }

  .mode-switch {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
    width: 100%;
  }

  .form-grid {
    grid-template-columns: 1fr;
  }

  .form-field--wide {
    grid-column: auto;
  }

  .form-action {
    grid-column: auto;
  }

  .form-action :deep(.el-button) {
    width: 100%;
  }

  .pending-row {
    grid-template-columns: minmax(0, 1fr) auto;
  }

  .pending-row > span {
    grid-column: 1 / -1;
    grid-row: 2;
  }

  .grant-editor__footer {
    align-items: stretch;
    flex-direction: column;
  }

  .grant-editor__footer > div {
    display: grid;
    grid-template-columns: 1fr 1fr;
  }

  .grant-editor__footer :deep(.el-button) {
    width: 100%;
    margin-left: 0;
  }
}
</style>
