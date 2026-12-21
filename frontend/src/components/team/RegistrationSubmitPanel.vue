<script setup lang="ts">
/**
 * 报名提交面板。
 *
 * 负责加载并分页选择指导教师、加载当前届次赛道、填写备注和执行提交校验；支持教师搜索
 * 分页、选项加载/空/错状态与失败重试，提交期间禁用交互并提示未保存队伍变更。
 */
import { computed, onMounted, ref, watch } from 'vue'
import { listStudentTracks } from '../../api/contest'
import { getTeamErrorMessage, listAvailableTeachers } from '../../api/team'
import { CONTEST_TRACK_TOPIC_MODE_LABELS } from '../../types/contest'
import type { ContestTrackItem } from '../../types/contest'
import type { AvailableTeacher } from '../../types/team'

const props = withDefaults(defineProps<{
  editionId: string
  initialTeacherId?: string | null
  initialTrackId?: string | null
  disabled?: boolean
  canSubmit?: boolean
  canRegister?: boolean
  registerState?: string | null
  registerReason?: string | null
  registrationOpen?: boolean
  submitting?: boolean
  submitError?: string
  hasUnsavedTeamChanges?: boolean
}>(), {
  initialTeacherId: null,
  initialTrackId: null,
  disabled: false,
  canSubmit: false,
  canRegister: false,
  registerState: null,
  registerReason: null,
  registrationOpen: true,
  submitting: false,
  submitError: '',
  hasUnsavedTeamChanges: false,
})

const emit = defineEmits<{
  submit: [payload: { teacherId: string; trackId: string | null; remark: string }]
}>()

const REGISTER_STATE_LABELS: Record<string, string> = {
  OPEN: '可报名',
  INVITED_ONLY: '已获邀请',
  QUALIFIED_ONLY: '已获晋级资格',
  MEMBERS_INVALID: '队伍成员待完善',
  SCHOOL_QUOTA_FULL: '学校名额已满',
  DEADLINE_PASSED: '报名已截止',
  ALREADY_REGISTERED: '已提交报名',
  NOT_INVITED: '不在邀请名单',
  NOT_QUALIFIED: '不在晋级名单',
  NOT_VISIBLE: '当前不可报名',
  REGISTRATION_STATE_INVALID: '当前不可报名',
}

const teacherKeyword = ref('')
const teachers = ref<AvailableTeacher[]>([])
const teacherLoading = ref(false)
const teacherError = ref('')
const teachersLoaded = ref(false)
const teacherPage = ref(1)
const teacherTotal = ref(0)
const teacherId = ref(props.initialTeacherId ?? '')
const tracks = ref<ContestTrackItem[]>([])
const trackId = ref('')
const trackLoading = ref(false)
const trackError = ref('')
const tracksLoaded = ref(false)
const remark = ref('')
const localError = ref('')

const optionReady = computed(() => Boolean(
  props.registrationOpen
  && props.canSubmit
  && !props.disabled
))
const canChoose = computed(() => optionReady.value && !props.submitting)
const blockedByUnsavedTeamChanges = computed(() => Boolean(
  props.hasUnsavedTeamChanges,
))
const statusLabel = computed(() => {
  if (!props.registrationOpen) return '报名已截止'
  if (props.canRegister) return '可以提交报名'
  return REGISTER_STATE_LABELS[props.registerState ?? ''] || '暂不可提交'
})
const statusTone = computed<'success' | 'warning'>(() => (
  props.canRegister && props.registrationOpen ? 'success' : 'warning'
))
const showTeacherPagination = computed(() => teacherTotal.value > 20)

function safeError(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  return /系统内部错误|50000|系统异常/.test(message) ? fallback : message
}

async function loadTeachers(reset = false): Promise<void> {
  if (!optionReady.value || !props.editionId) return
  if (reset) teacherPage.value = 1
  teacherLoading.value = true
  teacherError.value = ''
  try {
    const data = await listAvailableTeachers(props.editionId, {
      keyword: teacherKeyword.value.trim() || undefined,
      page: teacherPage.value,
      size: 20,
    })
    teachers.value = data.items
    teacherTotal.value = data.total
    teachersLoaded.value = true
  } catch (error) {
    teachers.value = []
    teacherTotal.value = 0
    teachersLoaded.value = true
    teacherError.value = safeError(
      error,
      '可选教师暂时加载失败，请稍后重试。',
    )
  } finally {
    teacherLoading.value = false
  }
}

async function loadTracks(): Promise<void> {
  if (!optionReady.value || !props.editionId) return
  trackLoading.value = true
  trackError.value = ''
  try {
    tracks.value = await listStudentTracks(props.editionId)
    if (tracks.value.length === 1) {
      trackId.value = tracks.value[0].id
    } else if (
      props.initialTrackId
      && tracks.value.some((track) => track.id === props.initialTrackId)
    ) {
      trackId.value = props.initialTrackId
    } else {
      trackId.value = ''
    }
    tracksLoaded.value = true
  } catch (error) {
    tracks.value = []
    tracksLoaded.value = true
    trackError.value = safeError(
      error,
      '报名赛道暂时加载失败，请稍后重试。',
    )
  } finally {
    trackLoading.value = false
  }
}

function loadOptions(): void {
  if (!optionReady.value) return
  void Promise.all([loadTeachers(true), loadTracks()])
}

function submit(): void {
  localError.value = ''
  if (!canChoose.value) return
  if (blockedByUnsavedTeamChanges.value) {
    localError.value = '请先保存上方修改的队伍资料，再提交报名。'
    return
  }
  if (tracks.value.length > 1 && !trackId.value) {
    localError.value = '请选择报名赛道'
    return
  }
  if (!teacherId.value) {
    localError.value = '请选择指导教师'
    return
  }
  emit('submit', {
    teacherId: teacherId.value,
    trackId: trackId.value || null,
    remark: remark.value.trim(),
  })
}

function clearLocalError(): void {
  localError.value = ''
}

watch(() => props.initialTeacherId, (value) => {
  teacherId.value = value ?? ''
})
watch(() => props.initialTrackId, (value) => {
  trackId.value = value && tracks.value.some((track) => track.id === value)
    ? value
    : ''
})
watch(optionReady, (value, previous) => {
  if (value && !previous) loadOptions()
})

onMounted(() => {
  if (optionReady.value) loadOptions()
})
</script>

<template>
  <section class="submit-panel">
    <header class="heading">
      <div>
        <h3>提交报名</h3>
        <p>确认报名赛道和指导教师信息后提交。</p>
      </div>
      <el-tag :type="statusTone" effect="plain">{{ statusLabel }}</el-tag>
    </header>

    <el-alert
      v-if="!registrationOpen"
      type="warning"
      :closable="false"
      show-icon
      title="报名已截止"
      description="本届次已不能再提交报名，可返回竞赛中心查看其他届次。"
    />

    <template v-else>
      <el-alert
        :type="canRegister ? 'success' : 'warning'"
        :closable="false"
        show-icon
        :title="canRegister ? '队伍资料已符合报名条件' : '还需要完善队伍资料'"
        :description="canRegister
          ? '选择报名赛道和指导教师后，即可提交报名。'
          : registerReason || '请根据上方提示完善队伍成员信息。'"
      />

      <template v-if="canSubmit">
        <div class="track-picker">
          <label>报名赛道</label>
          <el-skeleton v-if="trackLoading" :rows="1" animated />
          <div v-else-if="trackError" class="inline-error">
            <span>{{ trackError }}</span>
            <el-button link type="primary" @click="loadTracks">重试</el-button>
          </div>
          <p v-else-if="tracksLoaded && tracks.length === 0" class="field-note">
            无需选择赛道，将自动归入本届次默认赛道。
          </p>
          <el-tag v-else-if="tracks.length === 1" type="success" effect="plain">
            {{ tracks[0].track_name }}
          </el-tag>
          <el-select
            v-else
            v-model="trackId"
            class="full-width"
            :disabled="!canChoose"
            placeholder="请选择报名赛道"
            @change="clearLocalError"
          >
            <el-option
              v-for="track in tracks"
              :key="track.id"
              :label="track.track_name"
              :value="track.id"
            >
              <span>{{ track.track_name }}</span>
              <small>
                {{ track.track_description || CONTEST_TRACK_TOPIC_MODE_LABELS[track.topic_mode] }}
              </small>
            </el-option>
          </el-select>
        </div>

        <div class="teacher-picker">
          <label>指导教师</label>
          <div class="teacher-tools">
            <el-input
              v-model="teacherKeyword"
              clearable
              placeholder="输入教师姓名搜索"
              :disabled="!canChoose"
              @keyup.enter="loadTeachers(true)"
            />
            <el-button
              :loading="teacherLoading"
              :disabled="!canChoose"
              @click="loadTeachers(true)"
            >
              搜索
            </el-button>
          </div>
          <div v-if="teacherError" class="inline-error">
            <span>{{ teacherError }}</span>
            <el-button link type="primary" @click="loadTeachers(true)">
              重试
            </el-button>
          </div>
          <el-select
            v-model="teacherId"
            class="full-width"
            filterable
            :loading="teacherLoading"
            :disabled="!canChoose"
            placeholder="选择指导教师"
            @change="clearLocalError"
          >
            <el-option
              v-for="teacher in teachers"
              :key="teacher.id"
              :label="`${teacher.real_name} · ${teacher.school_name}`"
              :value="teacher.id"
            >
              <span>{{ teacher.real_name }}</span>
              <small>{{ teacher.school_name }} {{ teacher.title || '' }}</small>
            </el-option>
          </el-select>
          <div class="teacher-footer">
            <span v-if="teachersLoaded && !teacherError">
              {{ teacherTotal > 0 ? `共 ${teacherTotal} 位可选教师` : '没有找到可选教师' }}
            </span>
            <el-pagination
              v-if="showTeacherPagination"
              v-model:current-page="teacherPage"
              small
              layout="prev, pager, next"
              :page-size="20"
              :total="teacherTotal"
              :disabled="!canChoose"
              @current-change="loadTeachers(false)"
            />
          </div>
        </div>

        <div class="remark-row">
          <label>报名说明</label>
          <el-input
            v-model="remark"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            :disabled="!canChoose"
            placeholder="可补充项目背景或说明（选填）"
          />
        </div>

        <el-alert
          v-if="blockedByUnsavedTeamChanges"
          type="warning"
          :closable="false"
          show-icon
          title="队伍资料有未保存修改"
          description="请先点击上方“保存资料”，再提交报名，避免提交旧资料。"
        />

        <el-alert
          v-if="submitError || localError"
          type="error"
          :closable="false"
          show-icon
          :title="submitError || localError"
        />

        <div class="actions">
          <el-button
            type="primary"
            size="large"
            :loading="submitting"
            :disabled="!canChoose || blockedByUnsavedTeamChanges || trackLoading || teacherLoading || Boolean(trackError || teacherError)"
            @click="submit"
          >
            提交报名
          </el-button>
          <span>提交成功后成员信息会冻结；被驳回或撤回后可修改重提。</span>
        </div>
      </template>

      <p v-else class="blocked-hint">
        先完善上方队伍资料并保存，满足报名条件后再选择赛道和指导教师。
      </p>
    </template>
  </section>
</template>

<style scoped>
.submit-panel {
  display: grid;
  gap: var(--space-5);
  padding: var(--space-5) var(--space-6);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-lg);
  background: var(--color-bg-surface);
}

.heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.heading h3,
.heading p {
  margin: 0;
}

.heading h3 {
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
}

.heading p {
  margin-top: var(--space-1);
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
}

.track-picker,
.teacher-picker,
.remark-row {
  display: grid;
  gap: var(--space-2);
  min-width: 0;
}

.track-picker > label,
.teacher-picker > label,
.remark-row > label {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.teacher-tools {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  gap: var(--space-2);
}

.teacher-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-height: 28px;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.teacher-footer :deep(.el-pagination) {
  margin-left: auto;
}

.full-width {
  width: 100%;
}

.field-note {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.inline-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: var(--space-2);
  color: var(--color-danger-text);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.inline-error :deep(.el-button) {
  min-height: 36px;
  padding-inline: 0;
}

.blocked-hint {
  margin: 0;
  padding: var(--space-4);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-md);
  color: var(--color-text-secondary);
  background: var(--color-bg-subtle);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.actions {
  display: flex;
  align-items: center;
  gap: var(--space-4);
}

.actions > span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-relaxed);
}

@media (max-width: 700px) {
  .submit-panel {
    padding: var(--space-4);
  }

  .heading,
  .actions {
    align-items: stretch;
    flex-direction: column;
  }

  .teacher-tools {
    grid-template-columns: 1fr;
  }

  .teacher-tools :deep(.el-button),
  .actions :deep(.el-button) {
    width: 100%;
  }
}
</style>
