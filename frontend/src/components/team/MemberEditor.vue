<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import type { TeamMember, TeamMemberInput } from '../../types/team'

interface MemberRow extends TeamMemberInput { member_id?: string; persisted: boolean }
interface SchoolOption { id: string; school_name: string; province_name?: string }

const props = withDefaults(defineProps<{
  members: TeamMember[]
  schools?: SchoolOption[]
  disabled?: boolean
}>(), { schools: () => [], disabled: false })
const emit = defineEmits<{ 'update:members': [members: TeamMemberInput[]]; remove: [memberId: string] }>()
const rows = ref<MemberRow[]>([])
const leader = computed(() => props.members.find((member) => member.is_leader) ?? null)
const canAdd = computed(() => rows.value.length < 4 && !props.disabled)

watch(() => props.members, (members) => {
  rows.value = members.filter((member) => !member.is_leader).map((member) => ({
    member_id: member.member_id,
    member_name: member.member_name,
    school_id: member.school_id,
    student_no: member.student_no,
    persisted: true,
  }))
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
function addMember(): void {
  if (!canAdd.value) return
  rows.value.push({ member_name: '', school_id: '', student_no: '', persisted: false })
  emitMembers()
}
function removeRow(row: MemberRow, index: number): void {
  if (props.disabled) return
  if (row.persisted && row.member_id) { emit('remove', row.member_id); return }
  rows.value.splice(index, 1)
  emitMembers()
}
function validate(): boolean {
  const keys = new Set<string>()
  for (const row of rows.value) {
    if (!row.member_name.trim() || !row.school_id.trim() || !row.student_no.trim()) return false
    const key = `${row.school_id.trim()}:${row.student_no.trim().toUpperCase()}`
    if (keys.has(key)) return false
    keys.add(key)
  }
  return rows.value.length <= 4
}
function schoolName(schoolId: string): string {
  return props.schools.find((school) => school.id === schoolId)?.school_name
    || `学校 ${schoolId}`
}
defineExpose({ validate })
</script>

<template>
  <section class="member-editor">
    <div class="section-title">
      <div><h3>队伍成员</h3></div>
      <el-button v-if="!disabled" type="primary" plain :disabled="!canAdd" @click="addMember">添加普通队员</el-button>
    </div>
    <div v-if="leader" class="member-mobile">
      <article class="member-mobile__item">
        <div class="member-mobile__heading">
          <strong>{{ leader.member_name }}</strong>
          <el-tag type="warning">队长</el-tag>
        </div>
        <dl>
          <div><dt>学校</dt><dd>{{ schoolName(leader.school_id) }}</dd></div>
          <div><dt>学号</dt><dd>{{ leader.student_no }}</dd></div>
        </dl>
      </article>
    </div>
    <el-table :data="leader ? [leader] : []" border class="leader-table">
      <el-table-column prop="member_name" label="队长" min-width="150" />
      <el-table-column label="学校" width="180"><template #default="{ row }">{{ schoolName(row.school_id) }}</template></el-table-column>
      <el-table-column prop="student_no" label="学号" min-width="150" />
      <el-table-column label="身份" width="90"><template #default><el-tag type="warning">队长</el-tag></template></el-table-column>
    </el-table>
    <el-table v-if="disabled && rows.length" :data="rows" border class="member-table">
      <el-table-column prop="member_name" label="姓名" />
      <el-table-column label="学校"><template #default="{ row }">{{ schoolName(row.school_id) }}</template></el-table-column>
      <el-table-column prop="student_no" label="学号" />
      <el-table-column label="身份" width="90"><template #default><el-tag type="info">队员</el-tag></template></el-table-column>
    </el-table>
    <div v-if="disabled && rows.length" class="member-mobile">
      <article v-for="row in rows" :key="row.member_id || row.student_no" class="member-mobile__item">
        <div class="member-mobile__heading">
          <strong>{{ row.member_name }}</strong>
          <el-tag type="info">队员</el-tag>
        </div>
        <dl>
          <div><dt>学校</dt><dd>{{ schoolName(row.school_id) }}</dd></div>
          <div><dt>学号</dt><dd>{{ row.student_no }}</dd></div>
        </dl>
      </article>
    </div>
    <div v-else-if="rows.length" class="member-list">
      <div v-for="(row, index) in rows" :key="row.member_id || index" class="member-row">
        <el-input v-model="row.member_name" maxlength="32" placeholder="姓名" :disabled="disabled" @input="emitMembers" />
        <el-select v-model="row.school_id" filterable placeholder="选择学校" :disabled="disabled" @change="emitMembers">
          <el-option
            v-for="school in schools"
            :key="school.id"
            :value="school.id"
            :label="`${school.school_name}${school.province_name ? `（${school.province_name}）` : ''}`"
          />
        </el-select>
        <el-input v-model="row.student_no" maxlength="20" placeholder="学号" :disabled="disabled" @input="emitMembers" />
        <el-button link type="danger" :disabled="disabled" @click="removeRow(row, index)">移出</el-button>
      </div>
    </div>
    <el-empty v-else :description="disabled ? '暂无普通队员' : '暂无普通队员，可添加最多 4 人'" :image-size="64" />
    <p class="member-tip">队伍最多 5 人；同一届次同校同学号不能重复。普通队员无需平台账号。</p>
  </section>
</template>

<style scoped>
.member-editor { display: grid; gap: 14px; }
.section-title { display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.eyebrow { color: #6d8f84; font-size: 10px; letter-spacing: .16em; }
h3 { margin: 4px 0 0; color: #18352e; font-size: 20px; }
.member-list { display: grid; gap: 10px; }
.member-row { display: grid; grid-template-columns: 1.1fr 1fr 1.15fr auto; gap: 10px; align-items: center; padding: 12px; border: 1px solid #e2e9e5; border-radius: 12px; background: #fbfdfc; }
.member-tip { margin: 0; color: #758880; font-size: 12px; line-height: 1.6; }
.member-mobile { display: none; }
@media (max-width: 760px) {
  .member-row { grid-template-columns: 1fr; }
  .leader-table,
  .member-table { display: none; }
  .member-mobile { display: grid; }
  .member-mobile__item { display: grid; gap: var(--space-3); padding: var(--space-4); border: 1px solid var(--color-border); border-radius: var(--radius-md); background: var(--color-bg-subtle); }
  .member-mobile__heading { display: flex; align-items: center; justify-content: space-between; gap: var(--space-3); }
  .member-mobile__heading strong { color: var(--color-text-primary); overflow-wrap: anywhere; }
  .member-mobile dl { display: grid; gap: var(--space-2); margin: 0; }
  .member-mobile dl > div { display: grid; grid-template-columns: 56px minmax(0, 1fr); gap: var(--space-3); }
  .member-mobile dt { color: var(--color-text-muted); font-size: var(--font-size-xs); }
  .member-mobile dd { min-width: 0; margin: 0; color: var(--color-text-primary); overflow-wrap: anywhere; }
}
</style>
