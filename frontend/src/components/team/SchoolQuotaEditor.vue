<script setup lang="ts">
/**
 * 学校名额编辑组件，支持添加/删除学校名额行、设置上限或不限，并校验数量非负后回传 v-model。
 */
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import type { SchoolQuotaItem } from '../../types/team'
interface SchoolOption { id: string; school_name: string; province_name: string }
const props = withDefaults(defineProps<{
  modelValue: SchoolQuotaItem[]
  schools?: SchoolOption[]
  readOnly?: boolean
}>(), { schools: () => [], readOnly: false })
const emit = defineEmits<{ 'update:modelValue': [value: SchoolQuotaItem[]] }>()
const rows = ref<SchoolQuotaItem[]>([])
watch(() => props.modelValue, (value) => { rows.value = value.map((item) => ({ ...item })) }, { immediate: true, deep: true })
function emitRows(): void { emit('update:modelValue', rows.value.map((item) => ({ ...item }))) }
function addRow(): void { if (props.readOnly) return; rows.value.push({ school_id: '', max_teams: null, used_teams: 0 }); emitRows() }
function removeRow(index: number): void { if (props.readOnly) return; rows.value.splice(index, 1); emitRows() }
function toggleUnlimited(row: SchoolQuotaItem, unlimited: boolean): void { row.max_teams = unlimited ? null : Math.max(row.used_teams ?? 0, 1); emitRows() }
function validate(): boolean {
  const ids = new Set<string>()
  for (const row of rows.value) {
    if (!row.school_id.trim()) { ElMessage.warning('请选择学校'); return false }
    if (ids.has(row.school_id.trim())) { ElMessage.warning('同一所学校只能填写一次'); return false }
    ids.add(row.school_id.trim())
    const used = row.used_teams ?? 0
    const schoolName = props.schools.find((school) => school.id === row.school_id)?.school_name
      || `学校 ${row.school_id}`
    if (row.max_teams !== null && row.max_teams < used) { ElMessage.warning(`${schoolName} 的名额不能少于当前已报名的 ${used} 支队伍`); return false }
    if (row.max_teams !== null && row.max_teams < 1) { ElMessage.warning('设置具体名额时至少为 1'); return false }
  }
  return true
}
function clearAll(): void { if (props.readOnly) return; rows.value = []; emitRows() }
defineExpose({ validate })
</script>
<template>
  <section class="quota-editor">
    <div class="heading">
      <div>
        <h4>学校报名名额</h4>
        <p>按学校设置报名队伍上限；未设置学校时不单独限制报名队伍数。</p>
      </div>
      <div class="heading-actions">
        <el-button
          v-if="rows.length"
          plain
          :disabled="readOnly"
          @click="clearAll"
        >
          清空名额
        </el-button>
        <el-button type="primary" plain :disabled="readOnly" @click="addRow">
          添加学校名额
        </el-button>
      </div>
    </div>
    <div v-if="rows.length" class="quota-list">
      <div v-for="(row, index) in rows" :key="index" class="quota-row">
        <el-select v-model="row.school_id" filterable placeholder="选择学校" :disabled="readOnly" @change="emitRows">
          <el-option
            v-for="school in schools"
            :key="school.id"
            :value="school.id"
            :label="`${school.school_name}（${school.province_name}）`"
          />
        </el-select>
        <el-checkbox :model-value="row.max_teams === null" :disabled="readOnly" @change="toggleUnlimited(row, Boolean($event))">不限量</el-checkbox>
        <el-input-number v-model="row.max_teams" :min="Math.max(row.used_teams ?? 0, 1)" :disabled="readOnly || row.max_teams === null" @change="emitRows" />
        <span class="used">已占用 {{ row.used_teams ?? 0 }}</span>
        <el-button link type="danger" :disabled="readOnly" @click="removeRow(index)">删除</el-button>
      </div>
    </div>
    <div v-else class="quota-empty">
      <strong>暂未设置学校名额</strong>
      <span>未设置学校名额时，不单独限制各校报名队伍数。</span>
    </div>
    <p class="tip">选择“不限量”表示该校不限制名额；设置具体名额时，不能少于当前已报名的队伍数。</p>
  </section>
</template>
<style scoped>
.quota-editor {
  display: grid;
  gap: var(--space-3);
  min-width: 0;
  padding: 0;
  border: 0;
  background: transparent;
}

.heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.heading > div:first-child {
  min-width: 0;
}

.heading h4 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  font-weight: var(--font-weight-semibold);
}

.heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.heading-actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.quota-list {
  display: grid;
  min-width: 0;
}

.quota-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto 160px auto auto;
  gap: var(--space-3);
  align-items: center;
  min-width: 0;
  padding: var(--space-3) 0;
  border-top: 1px solid var(--color-border-light);
  background: transparent;
}

.quota-row :deep(.el-input-number) {
  width: 100%;
}

.used {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  white-space: nowrap;
}

.quota-empty {
  display: grid;
  gap: var(--space-1);
  padding: var(--space-4) 0;
  border-top: 1px solid var(--color-border-light);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.quota-empty strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.tip {
  margin: 0;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

@media (max-width: 760px) {
  .heading {
    align-items: stretch;
    flex-direction: column;
  }

  .heading-actions {
    justify-content: flex-start;
  }

  .quota-row {
    grid-template-columns: 1fr;
    align-items: stretch;
  }
}
</style>
