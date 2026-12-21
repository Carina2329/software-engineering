<script setup lang="ts">
/**
 * 队伍成员编辑组件。
 *
 * 维护除队长外的普通成员列表，限制最多 4 人；校验姓名、学校与学号非空和重复成员，
 * 通过 v-model 回传 TeamMemberInput，供详情页统一执行字段加密和保存。
 */
import { computed, ref, watch } from 'vue'
import StatusTag from '../common/StatusTag.vue'
import type { TeamMember, TeamMemberInput } from '../../types/team'

interface MemberRow extends TeamMemberInput {
  member_id?: string
  persisted: boolean
}

interface SchoolOption {
  id: string
  school_name: string
  province_name?: string
}

const props = withDefaults(defineProps<{
  members: TeamMember[]
  schools?: SchoolOption[]
  disabled?: boolean
  maxNormalMembers?: number
}>(), {
  schools: () => [],
  disabled: false,
  maxNormalMembers: 4,
})

const emit = defineEmits<{
  'update:members': [members: TeamMemberInput[]]
  remove: [memberId: string]
}>()

const rows = ref<MemberRow[]>([])
const validationError = ref('')
const leader = computed(() => props.members.find((member) => member.is_leader) ?? null)
const normalLimit = computed(() => Math.max(0, props.maxNormalMembers))
const canAdd = computed(() => rows.value.length < normalLimit.value && !props.disabled)
const maxTeamSize = computed(() => normalLimit.value + 1)

watch(() => props.members, (members) => {
  rows.value = members
    .filter((member) => !member.is_leader)
    .map((member) => ({
      member_id: member.member_id,
      member_name: member.member_name,
      school_id: member.school_id,
      student_no: member.student_no,
      persisted: true,
    }))
  validationError.value = ''
  emitMembers()
}, { immediate: true, deep: true })

function emitMembers(): void {
  emit('update:members', rows.value.map((row) => ({
    member_id: row.member_id,
    member_name: row.member_name.trim(),
    school_id: row.school_id.trim(),
    student_no: row.student_no.trim().toUpperCase(),
  })))
}

function clearValidation(): void {
  validationError.value = ''
}

function onRowChange(): void {
  clearValidation()
  emitMembers()
}

function addMember(): void {
  if (!canAdd.value) return
  clearValidation()
  rows.value.push({
    member_name: '',
    school_id: '',
    student_no: '',
    persisted: false,
  })
  emitMembers()
}

function removeRow(row: MemberRow, index: number): void {
  if (props.disabled) return
  clearValidation()
  if (row.persisted && row.member_id) {
    emit('remove', row.member_id)
    return
  }
  rows.value.splice(index, 1)
  emitMembers()
}

function memberKey(schoolId: string, studentNo: string): string {
  return `${schoolId.trim()}:${studentNo.trim().toUpperCase()}`
}

function validate(): boolean {
  clearValidation()
  if (rows.value.length > normalLimit.value) {
    validationError.value = `普通队员最多 ${normalLimit.value} 人`
    return false
  }
  const seen = new Set<string>()
  if (leader.value) {
    seen.add(memberKey(leader.value.school_id, leader.value.student_no))
  }
  for (const row of rows.value) {
    if (!row.member_name.trim() || !row.school_id.trim() || !row.student_no.trim()) {
      validationError.value = '请补全普通队员的姓名、学校和学号'
      return false
    }
    const key = memberKey(row.school_id, row.student_no)
    if (seen.has(key)) {
      validationError.value = '同一届次内学校和学号不能重复'
      return false
    }
    seen.add(key)
  }
  return true
}

function schoolName(schoolId: string): string {
  return props.schools.find((school) => school.id === schoolId)?.school_name
    || '学校名称暂不可用'
}

defineExpose({ validate })
</script>

<template>
  <section class="member-editor">
    <div class="member-heading">
      <div>
        <h3>队伍成员</h3>
        <p>当前 {{ rows.length + (leader ? 1 : 0) }} / {{ maxTeamSize }} 人</p>
      </div>
      <el-button
        v-if="!disabled && normalLimit > 0"
        type="primary"
        plain
        :disabled="!canAdd"
        @click="addMember"
      >
        {{ rows.length >= normalLimit ? '成员已满' : '添加普通队员' }}
      </el-button>
    </div>

    <div v-if="leader" class="leader-row">
      <div class="member-identity">
        <strong>{{ leader.member_name }}</strong>
        <StatusTag label="队长" tone="warning" effect="plain" />
      </div>
      <span data-label="学校">{{ schoolName(leader.school_id) }}</span>
      <span data-label="学号">{{ leader.student_no }}</span>
      <span class="member-role">队长</span>
    </div>

    <template v-if="rows.length">
      <div v-if="!disabled" class="member-list">
        <div class="member-list-heading" aria-hidden="true">
          <span>姓名</span>
          <span>学校</span>
          <span>学号</span>
          <span></span>
        </div>
        <div
          v-for="(row, index) in rows"
          :key="row.member_id || index"
          class="member-row"
        >
          <el-input
            v-model="row.member_name"
            maxlength="32"
            placeholder="姓名"
            aria-label="普通队员姓名"
            :disabled="disabled"
            @input="onRowChange"
          />
          <el-select
            v-model="row.school_id"
            filterable
            placeholder="选择学校"
            aria-label="普通队员学校"
            :disabled="disabled"
            @change="onRowChange"
          >
            <el-option
              v-for="school in schools"
              :key="school.id"
              :value="school.id"
              :label="`${school.school_name}${school.province_name ? `（${school.province_name}）` : ''}`"
            />
          </el-select>
          <el-input
            v-model="row.student_no"
            maxlength="20"
            placeholder="学号"
            aria-label="普通队员学号"
            :disabled="disabled"
            @input="onRowChange"
          />
          <el-button
            link
            type="danger"
            :disabled="disabled"
            @click="removeRow(row, index)"
          >
            移出
          </el-button>
        </div>
      </div>

      <div v-else class="readonly-member-list">
        <div class="member-list-heading" aria-hidden="true">
          <span>普通队员</span>
          <span>学校</span>
          <span>学号</span>
          <span>身份</span>
        </div>
        <div
          v-for="row in rows"
          :key="row.member_id || row.student_no"
          class="readonly-member-row"
        >
          <strong>{{ row.member_name }}</strong>
          <span data-label="学校">{{ schoolName(row.school_id) }}</span>
          <span data-label="学号">{{ row.student_no }}</span>
          <StatusTag label="队员" tone="info" effect="plain" />
        </div>
      </div>
    </template>

    <p v-else class="member-empty">
      {{ disabled
        ? '暂无普通队员。'
        : normalLimit > 0
          ? `暂无普通队员，可添加最多 ${normalLimit} 人。`
          : '本届次仅需队长参加，无需添加普通队员。' }}
    </p>

    <p v-if="validationError" class="member-error" role="alert">
      {{ validationError }}
    </p>
    <p class="member-tip">
      队伍最多 {{ maxTeamSize }} 人；同一届次同校同学号不能重复。普通队员无需平台账号。
    </p>
  </section>
</template>

<style scoped>
.member-editor {
  display: grid;
  gap: var(--space-3);
  min-width: 0;
}

.member-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.member-heading h3,
.member-heading p {
  margin: 0;
}

.member-heading h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.member-heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.member-list,
.readonly-member-list {
  display: grid;
  min-width: 0;
}

.member-list-heading,
.leader-row,
.member-row,
.readonly-member-row {
  display: grid;
  grid-template-columns: minmax(0, 0.9fr) minmax(0, 1.25fr) minmax(0, 1fr) auto;
  align-items: center;
  gap: var(--space-3);
  min-width: 0;
  padding: var(--space-3) 0;
  border-bottom: 1px solid var(--color-border-light);
}

.member-list-heading {
  padding-top: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.leader-row {
  border-top: 1px solid var(--color-border);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.member-identity {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  min-width: 0;
}

.member-identity strong,
.readonly-member-row strong {
  color: var(--color-text-primary);
  font-weight: var(--font-weight-medium);
  overflow-wrap: anywhere;
}

.leader-row > span,
.readonly-member-row > span {
  min-width: 0;
  overflow-wrap: anywhere;
}

.member-role {
  color: var(--color-text-secondary);
  white-space: nowrap;
}

.member-row {
  padding: var(--space-2) 0;
}

.member-row :deep(.el-input__wrapper),
.member-row :deep(.el-select__wrapper) {
  min-height: 44px;
}

.member-empty {
  margin: 0;
  padding: var(--space-4);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-sm);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  text-align: center;
}

.member-error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--font-size-sm);
}

.member-tip {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
}

@media (max-width: 720px) {
  .member-heading {
    align-items: stretch;
    flex-direction: column;
  }

  .member-list-heading {
    display: none;
  }

  .leader-row,
  .readonly-member-row {
    grid-template-columns: 1fr;
    gap: var(--space-1);
    padding: var(--space-3) 0;
  }

  .leader-row > span[data-label]::before,
  .readonly-member-row > span[data-label]::before {
    display: inline-block;
    min-width: 44px;
    color: var(--color-text-muted);
    content: attr(data-label);
  }

  .member-row {
    grid-template-columns: 1fr;
    gap: var(--space-2);
    padding: var(--space-3) 0;
  }

  .member-role {
    display: none;
  }
}
</style>
