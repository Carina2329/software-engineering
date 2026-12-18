<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ApiError } from '../../api/request'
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
import PageState from '../common/PageState.vue'
import StatusTag from '../common/StatusTag.vue'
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
const loaded = ref(false)
const forbidden = ref(false)
const loadError = ref('')
const saving = ref(false)
const tracks = ref<ContestTrackItem[]>([])
const trackTopics = ref<Record<string, ContestTopicItem[]>>({})
const topicState = ref<Record<string, { loading: boolean; error: string }>>({})
const mobileTopicsOpen = ref<Record<string, boolean>>({})
const dialogVisible = ref(false)
const dialogMode = ref<'create' | 'edit'>('create')
const formError = ref('')
const form = reactive<TrackForm>(emptyForm())
const topicDialogVisible = ref(false)
const topicDialogMode = ref<'create' | 'edit'>('create')
const topicSaving = ref(false)
const topicError = ref('')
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
  loaded.value = false
  forbidden.value = false
  loadError.value = ''
  try {
    tracks.value = await listManageTracks(props.editionId)
  } catch (error) {
    tracks.value = []
    if (error instanceof ApiError && error.status === 403) {
      forbidden.value = true
    } else {
      loadError.value = getContestErrorMessage(
        error,
        '赛道列表暂时加载失败，请稍后重试。',
      )
    }
  } finally {
    loading.value = false
    loaded.value = true
  }
}

function openCreate(): void {
  Object.assign(form, emptyForm())
  dialogMode.value = 'create'
  formError.value = ''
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
  formError.value = ''
  dialogVisible.value = true
}

async function save(): Promise<void> {
  if (!canSubmit.value || props.readOnly) return
  saving.value = true
  formError.value = ''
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
    formError.value = getContestErrorMessage(error, '赛道保存失败，请稍后重试。')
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
  topicState.value = {
    ...topicState.value,
    [track.id]: { loading: true, error: '' },
  }
  if (!track.is_default && track.topic_mode !== 'PRESET_TOPICS') {
    trackTopics.value = { ...trackTopics.value, [track.id]: [] }
    topicState.value = {
      ...topicState.value,
      [track.id]: { loading: false, error: '' },
    }
    return
  }
  try {
    const topics = await listTrackTopics(track.id)
    trackTopics.value = { ...trackTopics.value, [track.id]: topics }
    topicState.value = {
      ...topicState.value,
      [track.id]: { loading: false, error: '' },
    }
  } catch (error) {
    const message = getContestErrorMessage(error, '固定赛题暂时加载失败，请稍后重试。')
    topicState.value = {
      ...topicState.value,
      [track.id]: { loading: false, error: message },
    }
  }
}

function openTopicCreate(track: ContestTrackItem): void {
  topicTrack.value = track
  Object.assign(topicForm, emptyTopicForm())
  topicDialogMode.value = 'create'
  topicError.value = ''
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
  topicError.value = ''
  topicDialogVisible.value = true
}

async function saveTopic(): Promise<void> {
  if (!topicTrack.value || !canSaveTopic.value || props.readOnly) return
  topicSaving.value = true
  topicError.value = ''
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
    topicError.value = getContestErrorMessage(error, '固定赛题保存失败，请稍后重试。')
  } finally {
    topicSaving.value = false
  }
}

function toggleMobileTopics(track: ContestTrackItem): void {
  const next = !mobileTopicsOpen.value[track.id]
  mobileTopicsOpen.value = {
    ...mobileTopicsOpen.value,
    [track.id]: next,
  }
  if (next && !trackTopics.value[track.id]) {
    void loadTopics(track)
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
    <div class="panel-heading">
      <div>
        <h2>报名赛道</h2>
        <p>每支队伍报名时选择一个赛道；不同赛道对应不同的作品内容要求。</p>
      </div>
      <div class="panel-heading__actions">
        <span class="panel-count">{{ tracks.length }} 项</span>
        <el-button v-if="!readOnly" type="primary" @click="openCreate">
          新增赛道
        </el-button>
      </div>
    </div>

    <PageState
      v-if="loading && !loaded"
      state="loading"
      title="正在加载赛道列表"
    />
    <PageState
      v-else-if="forbidden"
      state="forbidden"
      title="无权查看赛道列表"
      description="当前账号暂时不能查看本页赛道，请联系赛事管理员。"
    />
    <PageState
      v-else-if="loadError"
      state="error"
      title="赛道列表暂时加载失败"
      :description="loadError"
      @retry="load"
    />
    <PageState
      v-else-if="tracks.length === 0"
      state="empty"
      title="尚未添加报名赛道"
      description="添加赛道后，学生在报名时可以选择对应赛道。"
    >
      <template #actions>
        <el-button v-if="!readOnly" type="primary" @click="openCreate">
          添加第一条赛道
        </el-button>
      </template>
    </PageState>
    <template v-else>
      <div class="table-wrap desktop-track-table">
        <el-table :data="tracks" border :aria-busy="loading" @expand-change="handleExpand">
          <el-table-column type="expand">
            <template #default="{ row }">
              <div class="topic-block">
                <div class="topic-heading">
                  <div>
                    <strong>固定赛题</strong>
                    <span v-if="row.topic_mode !== 'PRESET_TOPICS'">
                      该赛道不需要选择固定赛题
                    </span>
                    <span v-else>只有启用的赛题会展示给学生，并参与发布前检查</span>
                  </div>
                  <el-button
                    v-if="!readOnly && row.topic_mode === 'PRESET_TOPICS' && row.status === 1"
                    type="primary"
                    plain
                    @click="openTopicCreate(row)"
                  >
                    新增固定赛题
                  </el-button>
                </div>
                <p v-if="topicState[row.id]?.loading" class="topic-state">正在加载固定赛题…</p>
                <p v-else-if="topicState[row.id]?.error" class="topic-state is-error">
                  {{ topicState[row.id]?.error }}
                </p>
                <el-table
                  v-else-if="row.topic_mode === 'PRESET_TOPICS'"
                  :data="trackTopics[row.id] || []"
                  border
                >
                  <el-table-column prop="topic_code" label="编号" width="130" />
                  <el-table-column prop="topic_name" label="赛题名称" min-width="180" />
                  <el-table-column prop="topic_description" label="说明" min-width="180" />
                  <el-table-column label="状态" width="90">
                    <template #default="{ row: topic }">
                      <StatusTag
                        :label="topic.status === 1 ? '已启用' : '未启用'"
                        :tone="topic.status === 1 ? 'success' : 'info'"
                        effect="plain"
                      />
                    </template>
                  </el-table-column>
                  <el-table-column label="操作" width="90">
                    <template #default="{ row: topic }">
                      <el-button v-if="!readOnly" link type="primary" @click="openTopicEdit(row, topic)">
                        编辑
                      </el-button>
                    </template>
                  </el-table-column>
                </el-table>
              </div>
            </template>
          </el-table-column>
          <el-table-column prop="track_name" label="赛道" min-width="180" />
          <el-table-column label="作品内容要求" width="150">
            <template #default="{ row }">
              {{ CONTEST_TRACK_TOPIC_MODE_LABELS[row.topic_mode as ContestTrackTopicMode] }}
            </template>
          </el-table-column>
          <el-table-column label="队伍上限" width="110">
            <template #default="{ row }">{{ row.max_teams === null ? '不限量' : row.max_teams }}</template>
          </el-table-column>
          <el-table-column label="学生可见" width="100">
            <template #default="{ row }">
              <StatusTag
                :label="row.visible ? '可见' : '隐藏'"
                :tone="row.visible ? 'success' : 'info'"
                effect="plain"
              />
            </template>
          </el-table-column>
          <el-table-column label="状态" width="100">
            <template #default="{ row }">
              <StatusTag
                :label="row.status === 1 ? '已启用' : '未启用'"
                :tone="row.status === 1 ? 'success' : 'info'"
                effect="plain"
              />
            </template>
          </el-table-column>
          <el-table-column label="操作" width="90" fixed="right">
            <template #default="{ row }">
              <el-button v-if="!readOnly" link type="primary" @click="openEdit(row)">编辑</el-button>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <ul class="mobile-track-list" aria-label="赛道列表">
        <li v-for="track in tracks" :key="track.id" class="mobile-track-card">
          <div class="mobile-track-card__heading">
            <strong>{{ track.track_name }}</strong>
            <StatusTag
              :label="track.status === 1 ? '已启用' : '未启用'"
              :tone="track.status === 1 ? 'success' : 'info'"
              effect="plain"
            />
          </div>
          <dl>
            <div>
              <dt>作品内容要求</dt>
              <dd>{{ CONTEST_TRACK_TOPIC_MODE_LABELS[track.topic_mode as ContestTrackTopicMode] }}</dd>
            </div>
            <div>
              <dt>队伍上限</dt>
              <dd>{{ track.max_teams === null ? '不限量' : `${track.max_teams} 支` }}</dd>
            </div>
            <div>
              <dt>学生可见</dt>
              <dd>{{ track.visible ? '可见' : '隐藏' }}</dd>
            </div>
          </dl>
          <div class="mobile-track-card__actions">
            <el-button v-if="!readOnly" type="primary" plain @click="openEdit(track)">
              编辑赛道
            </el-button>
            <el-button
              v-if="track.topic_mode === 'PRESET_TOPICS'"
              plain
              @click="toggleMobileTopics(track)"
            >
              {{ mobileTopicsOpen[track.id] ? '收起固定赛题' : '查看固定赛题' }}
            </el-button>
          </div>
          <div
            v-if="track.topic_mode === 'PRESET_TOPICS' && mobileTopicsOpen[track.id]"
            class="mobile-topic-block"
          >
            <div class="mobile-topic-heading">
              <strong>固定赛题</strong>
              <el-button
                v-if="!readOnly && track.status === 1"
                type="primary"
                plain
                @click="openTopicCreate(track)"
              >
                新增固定赛题
              </el-button>
            </div>
            <p v-if="topicState[track.id]?.loading" class="topic-state">正在加载固定赛题…</p>
            <p v-else-if="topicState[track.id]?.error" class="topic-state is-error">
              {{ topicState[track.id]?.error }}
            </p>
            <ul v-else-if="(trackTopics[track.id] || []).length" class="mobile-topic-list">
              <li v-for="topic in trackTopics[track.id]" :key="topic.id">
                <div>
                  <strong>{{ topic.topic_name }}</strong>
                  <span>{{ topic.topic_code }} · {{ topic.status === 1 ? '已启用' : '未启用' }}</span>
                </div>
                <el-button v-if="!readOnly" link type="primary" @click="openTopicEdit(track, topic)">
                  编辑
                </el-button>
              </li>
            </ul>
            <p v-else class="topic-state">该赛道尚未设置固定赛题。</p>
          </div>
        </li>
      </ul>
    </template>

    <el-drawer
      v-model="dialogVisible"
      class="config-form-drawer"
      :title="dialogMode === 'create' ? '新增赛道' : '编辑赛道'"
      size="min(560px, 100vw)"
      destroy-on-close
    >
      <el-alert
        v-if="formError"
        :title="formError"
        type="error"
        show-icon
        :closable="false"
        class="drawer-alert"
      />
      <el-form label-position="top">
        <el-form-item label="赛道名称" required>
          <el-input v-model="form.track_name" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item label="作品内容要求" required>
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
        <el-form-item label="队伍上限">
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
    </el-drawer>

    <el-drawer
      v-model="topicDialogVisible"
      class="config-form-drawer"
      :title="topicDialogMode === 'create' ? '新增固定赛题' : '编辑固定赛题'"
      size="min(560px, 100vw)"
      destroy-on-close
    >
      <el-alert
        v-if="topicError"
        :title="topicError"
        type="error"
        show-icon
        :closable="false"
        class="drawer-alert"
      />
      <el-form label-position="top">
        <el-form-item label="赛题编号" required>
          <el-input v-model="topicForm.topic_code" maxlength="32" show-word-limit />
        </el-form-item>
        <el-form-item label="赛题名称" required>
          <el-input v-model="topicForm.topic_name" maxlength="128" show-word-limit />
        </el-form-item>
        <el-form-item label="赛题说明">
          <el-input v-model="topicForm.topic_description" type="textarea" :rows="3" maxlength="512" />
        </el-form-item>
        <div class="topic-meta">
          <el-form-item label="显示顺序">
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
    </el-drawer>
  </section>
</template>

<style scoped>
.track-editor {
  display: grid;
  gap: var(--space-4);
  min-width: 0;
}

.panel-heading {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: var(--space-4);
}

.panel-heading > div:first-child {
  min-width: 0;
}

.panel-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  font-weight: var(--font-weight-semibold);
  line-height: var(--line-height-normal);
}

.panel-heading p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.panel-heading__actions {
  display: flex;
  flex: 0 0 auto;
  flex-wrap: wrap;
  align-items: center;
  justify-content: flex-end;
  gap: var(--space-2);
}

.panel-count {
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  line-height: 1.5;
}

.table-wrap {
  max-width: 100%;
  min-width: 0;
  overflow-x: auto;
}

.table-wrap :deep(.el-table) {
  min-width: 900px;
}

.desktop-track-table :deep(.el-button.is-link) {
  min-height: 44px;
}

.topic-block {
  padding: var(--space-4);
  border-top: 1px solid var(--color-border-light);
  background: var(--color-bg-subtle);
}

.topic-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
  margin-bottom: var(--space-3);
}

.topic-heading > div {
  display: grid;
  gap: var(--space-1);
  min-width: 0;
}

.topic-heading strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
}

.topic-heading span,
.topic-state {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.topic-state {
  padding: var(--space-3);
  text-align: center;
}

.topic-state.is-error {
  color: var(--color-danger-text);
}

.mobile-track-list,
.mobile-topic-list {
  display: none;
  gap: var(--space-3);
  margin: 0;
  padding: 0;
  list-style: none;
}

.mobile-track-card {
  display: grid;
  min-width: 0;
  gap: var(--space-3);
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.mobile-track-card__heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.mobile-track-card__heading strong {
  min-width: 0;
  color: var(--color-text-primary);
  overflow-wrap: anywhere;
}

.mobile-track-card__heading :deep(.el-tag) {
  flex: 0 0 auto;
}

.mobile-track-card dl,
.mobile-track-card dd {
  margin: 0;
}

.mobile-track-card dl {
  display: grid;
  gap: var(--space-2);
}

.mobile-track-card dl > div {
  display: grid;
  grid-template-columns: 88px minmax(0, 1fr);
  gap: var(--space-3);
}

.mobile-track-card dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.mobile-track-card dd {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.mobile-track-card__actions {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  padding-top: var(--space-2);
  border-top: 1px solid var(--color-border-light);
}

.mobile-track-card__actions .el-button {
  flex: 1 1 130px;
  min-height: 44px;
}

.mobile-topic-block {
  display: grid;
  gap: var(--space-3);
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.mobile-topic-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-2);
}

.mobile-topic-heading strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.mobile-topic-list {
  display: grid;
}

.mobile-topic-list li {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  padding: var(--space-3) 0;
  border-top: 1px solid var(--color-border-light);
}

.mobile-topic-list li > div {
  display: grid;
  min-width: 0;
  gap: var(--space-1);
}

.mobile-topic-list strong,
.mobile-topic-list span {
  overflow-wrap: anywhere;
}

.mobile-topic-list strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.mobile-topic-list span {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
}

.full-width {
  width: 100%;
}

.quota-row,
.switch-row {
  display: flex;
  align-items: center;
  gap: var(--space-4);
}

.topic-meta {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: var(--space-4);
}

.drawer-alert {
  margin-bottom: var(--space-4);
}

@media (max-width: 900px) {
  .desktop-track-table {
    display: none;
  }

  .mobile-track-list {
    display: grid;
  }
}

@media (max-width: 640px) {
  .panel-heading {
    align-items: stretch;
    flex-direction: column;
  }

  .panel-heading__actions {
    justify-content: flex-start;
  }

  .topic-meta {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
