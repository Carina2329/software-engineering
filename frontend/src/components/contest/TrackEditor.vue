<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  createContestIdempotencyKey,
  createContestTopic,
  createContestTrack,
  getContestErrorMessage,
  listManageTracks,
  listTrackTopics,
  updateContestTopic,
  updateContestTrack,
} from '../../api/contest'
import {
  CONTEST_TRACK_TOPIC_MODE_LABELS,
} from '../../types/contest'
import type {
  ContestTrackCreateRequest,
  ContestTrackItem,
  ContestTrackTopicMode,
  ContestTrackUpdateRequest,
  ContestTopicCreateRequest,
  ContestTopicItem,
  ContestTopicUpdateRequest,
} from '../../types/contest'

const props = defineProps<{
  editionId: string
  readOnly: boolean
}>()

interface TrackForm {
  id: string
  track_name: string
  track_description: string
  topic_mode: ContestTrackTopicMode
  single_topic_title: string
  single_topic_description: string
  unlimited: boolean
  max_teams: number
  visible: boolean
  status: number
  version: number
}

interface TopicForm {
  id: string
  topic_code: string
  topic_name: string
  topic_description: string
  sort_order: number
  status: number
  version: number
}

const loading = ref(false)
const saving = ref(false)
const tracks = ref<ContestTrackItem[]>([])
const trackTopics = ref<Record<string, ContestTopicItem[]>>({})
const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const form = reactive<TrackForm>(emptyForm())
const topicDialogVisible = ref(false)
const topicDialogMode = ref<'create' | 'edit'>('create')
const topicSaving = ref(false)
const topicTrack = ref<ContestTrackItem | null>(null)
const topicForm = reactive<TopicForm>(emptyTopicForm())
const canSubmit = computed(() =>
  Boolean(form.track_name.trim())
  && (form.topic_mode !== 'SINGLE_TOPIC' || Boolean(form.single_topic_title.trim())),
)
const canSaveTopic = computed(() =>
  Boolean(topicForm.topic_code.trim() && topicForm.topic_name.trim()),
)

onMounted(load)

async function load(): Promise<void> {
  if (!props.editionId) return
  loading.value = true
  try {
    tracks.value = await listManageTracks(props.editionId)
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '赛道列表加载失败'))
  } finally {
    loading.value = false
  }
}

function openCreate(): void {
  Object.assign(form, emptyForm())
  dialogMode.value = 'create'
  dialogVisible.value = true
}

function openEdit(track: ContestTrackItem): void {
  Object.assign(form, {
    id: track.id,
    track_name: track.track_name,
    track_description: track.track_description ?? '',
    topic_mode: track.topic_mode,
    single_topic_title: track.single_topic_title ?? '',
    single_topic_description: track.single_topic_description ?? '',
    unlimited: track.max_teams === null,
    max_teams: track.max_teams ?? 1,
    visible: track.visible,
    status: track.status,
    version: track.version,
  })
  dialogMode.value = 'edit'
  dialogVisible.value = true
}

async function save(): Promise<void> {
  if (!canSubmit.value || props.readOnly) return
  saving.value = true
  try {
    const payload: ContestTrackCreateRequest = {
      track_name: form.track_name.trim(),
      track_description: form.track_description.trim() || null,
      topic_mode: form.topic_mode,
      single_topic_title: form.topic_mode === 'SINGLE_TOPIC'
        ? form.single_topic_title.trim() : '',
      single_topic_description: form.topic_mode === 'SINGLE_TOPIC'
        ? form.single_topic_description.trim() || '' : '',
      max_teams: form.unlimited ? null : form.max_teams,
      visible: form.visible ? 1 : 0,
    }
    if (dialogMode.value === 'create') {
      await createContestTrack(props.editionId, payload, createContestIdempotencyKey())
    } else {
      const update: ContestTrackUpdateRequest = {
        ...payload,
        version: form.version,
        status: form.status,
      }
      await updateContestTrack(form.id, update)
    }
    ElMessage.success(dialogMode.value === 'create' ? '赛道已创建' : '赛道已更新')
    dialogVisible.value = false
    await load()
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '赛道保存失败'))
  } finally {
    saving.value = false
  }
}

async function handleExpand(row: ContestTrackItem, expandedRows: ContestTrackItem[]): Promise<void> {
  if (expandedRows.some((item) => item.id === row.id)) {
    await loadTopics(row)
  }
}

async function loadTopics(track: ContestTrackItem): Promise<void> {
  if (!track.is_default && track.topic_mode !== 'PRESET_TOPICS') {
    trackTopics.value = { ...trackTopics.value, [track.id]: [] }
    return
  }
  try {
    const topics = await listTrackTopics(track.id)
    trackTopics.value = { ...trackTopics.value, [track.id]: topics }
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '固定赛题加载失败'))
  }
}

function openTopicCreate(track: ContestTrackItem): void {
  topicTrack.value = track
  Object.assign(topicForm, emptyTopicForm())
  topicDialogMode.value = 'create'
  topicDialogVisible.value = true
}

function openTopicEdit(track: ContestTrackItem, topic: ContestTopicItem): void {
  topicTrack.value = track
  Object.assign(topicForm, {
    id: topic.id,
    topic_code: topic.topic_code,
    topic_name: topic.topic_name,
    topic_description: topic.topic_description ?? '',
    sort_order: topic.sort_order,
    status: topic.status,
    version: topic.version,
  })
  topicDialogMode.value = 'edit'
  topicDialogVisible.value = true
}

async function saveTopic(): Promise<void> {
  if (!topicTrack.value || !canSaveTopic.value || props.readOnly) return
  topicSaving.value = true
  try {
    const payload: ContestTopicCreateRequest = {
      topic_code: topicForm.topic_code.trim(),
      topic_name: topicForm.topic_name.trim(),
      topic_description: topicForm.topic_description.trim() || null,
      sort_order: topicForm.sort_order,
    }
    if (topicDialogMode.value === 'create') {
      await createContestTopic(
        topicTrack.value.id,
        payload,
        createContestIdempotencyKey(),
      )
    } else {
      const update: ContestTopicUpdateRequest = {
        ...payload,
        version: topicForm.version,
        status: topicForm.status,
      }
      await updateContestTopic(topicForm.id, update)
    }
    ElMessage.success(topicDialogMode.value === 'create' ? '固定赛题已创建' : '固定赛题已更新')
    topicDialogVisible.value = false
    await loadTopics(topicTrack.value)
  } catch (error) {
    ElMessage.error(getContestErrorMessage(error, '固定赛题保存失败'))
  } finally {
    topicSaving.value = false
  }
}

function emptyForm(): TrackForm {
  return {
    id: '',
    track_name: '',
    track_description: '',
    topic_mode: 'NO_TOPIC',
    single_topic_title: '',
    single_topic_description: '',
    unlimited: true,
    max_teams: 1,
    visible: true,
    status: 1,
    version: 0,
  }
}

function emptyTopicForm(): TopicForm {
  return {
    id: '',
    topic_code: '',
    topic_name: '',
    topic_description: '',
    sort_order: 0,
    status: 1,
    version: 0,
  }
}
</script>

<template>
  <section class="track-editor">
    <div class="track-heading">
      <div>
        <h2>报名赛道</h2>
        <p>每支队伍在报名时选择赛道；固定赛题或自拟项目在作品阶段再确定。</p>
      </div>
      <el-button v-if="!readOnly" type="primary" plain @click="openCreate">新增赛道</el-button>
    </div>
    <el-table v-loading="loading" :data="tracks" border size="small" @expand-change="handleExpand">
      <el-table-column type="expand">
        <template #default="{ row }">
          <div class="topic-block">
            <div class="topic-heading">
              <div>
                <strong>固定赛题</strong>
                <span v-if="row.topic_mode !== 'PRESET_TOPICS'">当前赛道内容模式不使用固定赛题目录</span>
                <span v-else>仅启用固定赛题参与发布校验</span>
              </div>
              <el-button
                v-if="!readOnly && row.topic_mode === 'PRESET_TOPICS' && row.status === 1"
                size="small"
                type="primary"
                plain
                @click="openTopicCreate(row)"
              >
                新增固定赛题
              </el-button>
            </div>
            <el-table v-if="row.topic_mode === 'PRESET_TOPICS'" :data="trackTopics[row.id] || []" size="small">
              <el-table-column prop="topic_code" label="编码" width="130" />
              <el-table-column prop="topic_name" label="赛题名称" min-width="180" />
              <el-table-column prop="topic_description" label="说明" min-width="180" />
              <el-table-column label="状态" width="80">
                <template #default="{ row: topic }">
                  <el-tag :type="topic.status === 1 ? 'success' : 'info'">
                    {{ topic.status === 1 ? '启用' : '停用' }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column label="操作" width="80">
                <template #default="{ row: topic }">
                  <el-button v-if="!readOnly" link type="primary" @click="openTopicEdit(row, topic)">编辑</el-button>
                </template>
              </el-table-column>
            </el-table>
          </div>
        </template>
      </el-table-column>
      <el-table-column prop="track_name" label="赛道" min-width="180" />
      <el-table-column label="内容模式" width="130">
        <template #default="{ row }">{{ CONTEST_TRACK_TOPIC_MODE_LABELS[row.topic_mode as ContestTrackTopicMode] }}</template>
      </el-table-column>
      <el-table-column label="名额" width="100">
        <template #default="{ row }">{{ row.max_teams === null ? '不限量' : row.max_teams }}</template>
      </el-table-column>
      <el-table-column label="可见" width="110">
        <template #default="{ row }">
          <el-tag :type="row.visible ? 'success' : 'info'">{{ row.visible ? '可见' : '隐藏' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="110">
        <template #default="{ row }">
          <el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="90">
        <template #default="{ row }">
          <el-button v-if="!readOnly" link type="primary" @click="openEdit(row)">编辑</el-button>
        </template>
      </el-table-column>
    </el-table>

    <el-dialog
      v-model="dialogVisible"
      :title="dialogMode === 'create' ? '新增赛道' : '编辑赛道'"
      width="560px"
      destroy-on-close
    >
      <el-form label-position="top">
        <el-form-item label="赛道名称" required>
          <el-input v-model="form.track_name" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item label="内容模式" required>
          <el-select v-model="form.topic_mode" class="full-width">
            <el-option
              v-for="(label, value) in CONTEST_TRACK_TOPIC_MODE_LABELS"
              :key="value"
              :label="label"
              :value="value"
            />
          </el-select>
        </el-form-item>
        <el-form-item v-if="form.topic_mode === 'SINGLE_TOPIC'" label="统一主题" required>
          <el-input v-model="form.single_topic_title" maxlength="128" />
        </el-form-item>
        <el-form-item label="赛道名额">
          <div class="quota-row">
            <el-checkbox v-model="form.unlimited">不限量</el-checkbox>
            <el-input-number v-model="form.max_teams" :min="1" :disabled="form.unlimited" />
          </div>
        </el-form-item>
        <el-form-item label="赛道说明">
          <el-input v-model="form.track_description" type="textarea" :rows="3" maxlength="500" />
        </el-form-item>
        <div class="switch-row">
          <el-checkbox v-model="form.visible">学生可见</el-checkbox>
          <el-checkbox v-if="dialogMode === 'edit'" v-model="form.status" :true-value="1" :false-value="0">启用</el-checkbox>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="saving" :disabled="!canSubmit" @click="save">保存</el-button>
      </template>
    </el-dialog>

    <el-dialog
      v-model="topicDialogVisible"
      :title="topicDialogMode === 'create' ? '新增固定赛题' : '编辑固定赛题'"
      width="520px"
      destroy-on-close
    >
      <el-form label-position="top">
        <el-form-item label="赛题编码" required>
          <el-input v-model="topicForm.topic_code" maxlength="32" show-word-limit />
        </el-form-item>
        <el-form-item label="赛题名称" required>
          <el-input v-model="topicForm.topic_name" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item label="赛题说明">
          <el-input v-model="topicForm.topic_description" type="textarea" :rows="3" maxlength="512" />
        </el-form-item>
        <div class="topic-meta">
          <el-form-item label="排序">
            <el-input-number v-model="topicForm.sort_order" :min="0" />
          </el-form-item>
          <el-form-item v-if="topicDialogMode === 'edit'" label="状态">
            <el-switch v-model="topicForm.status" :active-value="1" :inactive-value="0" />
          </el-form-item>
        </div>
      </el-form>
      <template #footer>
        <el-button @click="topicDialogVisible = false">取消</el-button>
        <el-button type="primary" :loading="topicSaving" :disabled="!canSaveTopic" @click="saveTopic">保存</el-button>
      </template>
    </el-dialog>
  </section>
</template>

<style scoped>
.track-editor { display: grid; gap: 14px; }
.track-heading { display: flex; align-items: flex-start; justify-content: space-between; gap: 18px; }
.track-heading h2 { margin: 0 0 5px; color: #183f35; font-size: 19px; }
.track-heading p { margin: 0; color: #8a9792; font-size: 12px; }
.full-width { width: 100%; }
.quota-row, .switch-row { display: flex; align-items: center; gap: 16px; }
.topic-block { padding: 10px 18px 18px; background: #f8fbf9; }
.topic-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; margin-bottom: 10px; color: #61746c; font-size: 12px; }
.topic-heading div { display: grid; gap: 3px; }
.topic-meta { display: flex; gap: 18px; }
</style>
