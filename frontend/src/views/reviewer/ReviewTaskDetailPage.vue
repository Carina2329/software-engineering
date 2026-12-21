<script setup lang="ts">
/**
 * 评委盲评任务详情与评分页（罗同学负责的评委核心交互）。
 *
 * 【盲评最小披露】detail 来自后端 BlindSubmission，只包含作品内容、BLIND_REVIEW 材料和匿名附件元数据；
 * 页面不展示作者、学校、成员、教师或原始文件名。下载走统一鉴权接口并用后端给出的匿名名；
 * URL 材料只接受安全 http/https 外链，避免把用户输入直接当可执行链接。
 *
 * 【表单模型】每个评分维度在 scoreEntries 里保存输入框文本、维度评论和触摸状态；字符串模型允许
 * 用户输入中间态（空、单个小数点），提交前才用 parseScore/isValidScore 校验 0.00～100.00 两位小数。
 * savedSnapshot 是最近一次服务端确认的整表序列化，dirty 通过与它比较判断是否有未保存内容。
 *
 * 【按钮状态机】writable 需要评分权限、任务未提交、后端 can_score/时间窗且当前不在提交中；
 * canSave 还要求 dirty 且所有已填分数合法；canConfirm 要求全部有效维度都有合法分数，并且要么没有
 * 未保存修改，要么先保存成功。只读/截止/已提交时输入禁用但仍能查看。阶段文案由本地时钟倒计时，
 * 最终写入是否成功始终由后端评分窗口决定。
 *
 * 【防重复与冲突】saveKey/submitKey 分别标识一次保存/提交逻辑操作，成功才换新键；保存与确认串行存在
 * saving/submitting 锁。409 冲突置 conflict 并引导加载最新版本；离开路由/关闭页签前用 dirty 提醒。
 */
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import {
  onBeforeRouteLeave,
  onBeforeRouteUpdate,
  useRoute,
  useRouter,
} from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import PageHeader from '../../components/common/PageHeader.vue'
import PageState from '../../components/common/PageState.vue'
import StatusTag from '../../components/common/StatusTag.vue'
import WorkspaceSurface from '../../components/common/WorkspaceSurface.vue'
import { ApiError } from '../../api/request'
import {
  createReviewIdempotencyKey,
  getBlindSubmission,
  getReviewerTaskErrorMessage,
  saveReviewScores,
  submitReviewAssignment,
} from '../../api/review'
import { downloadWorkFile } from '../../api/work'
import { useAuthStore } from '../../stores/auth'
import {
  CONTEST_TRACK_TOPIC_MODE_LABELS,
  formatContestDateTime,
} from '../../types/contest'
import type { ContestTrackTopicMode } from '../../types/contest'
import {
  REVIEW_ASSIGNMENT_STATUS_LABELS,
  REVIEW_ASSIGNMENT_STATUS_TONES,
} from '../../types/review'
import type {
  BlindReviewFile,
  BlindReviewMaterial,
  BlindSubmissionDetail,
  ReviewRubric,
} from '../../types/review'
import {
  anonymousWorkTitle,
  sanitizeReviewReturnPath,
} from './reviewTaskHelpers'

interface ScoreEntry {
  score: string
  comment: string
}

const MIME_LABELS: Record<string, string> = {
  'application/pdf': 'PDF 文档',
  'application/msword': 'Word 文档',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document': 'Word 文档',
  'application/vnd.ms-excel': 'Excel 表格',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': 'Excel 表格',
  'application/vnd.ms-powerpoint': 'PowerPoint 演示文稿',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation': 'PowerPoint 演示文稿',
  'application/zip': '压缩包',
  'image/png': 'PNG 图片',
  'image/jpeg': 'JPG 图片',
  'text/plain': '文本文件',
}

const MIME_EXTENSIONS: Record<string, string> = {
  'application/pdf': '.pdf',
  'application/msword': '.doc',
  'application/vnd.openxmlformats-officedocument.wordprocessingml.document': '.docx',
  'application/vnd.ms-excel': '.xls',
  'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet': '.xlsx',
  'application/vnd.ms-powerpoint': '.ppt',
  'application/vnd.openxmlformats-officedocument.presentationml.presentation': '.pptx',
  'application/zip': '.zip',
  'image/png': '.png',
  'image/jpeg': '.jpg',
  'text/plain': '.txt',
}

const route = useRoute()
const router = useRouter()
const auth = useAuthStore()

const assignmentId = computed(() => String(route.params.assignmentId ?? ''))
const detail = ref<BlindSubmissionDetail | null>(null)
const loading = ref(false)
const loaded = ref(false)
const loadError = ref('')
const actionError = ref('')
const actionErrorTitle = ref('评分操作未完成')
const conflict = ref(false)
const unavailable = ref(false)
const completionNotice = ref('')
const saving = ref(false)
const submitting = ref(false)
const downloadingFileId = ref<string | null>(null)
const scoreEntries = reactive<Record<string, ScoreEntry>>({})
const overallComment = ref('')
const savedSnapshot = ref('')
const saveKey = ref(createReviewIdempotencyKey())
const submitKey = ref(createReviewIdempotencyKey())
const nowMs = ref(Date.now())

let requestSequence = 0
let clockTimer: ReturnType<typeof setInterval> | null = null

const currentReviewStart = computed(() => parseDateTime(detail.value?.review_start))
const currentPublishStart = computed(() => parseDateTime(detail.value?.publish_start))
const beforeReviewStart = computed(() => (
  currentReviewStart.value !== null && nowMs.value < currentReviewStart.value
))
const afterPublishStart = computed(() => (
  currentPublishStart.value !== null && nowMs.value >= currentPublishStart.value
))
const withinScoringWindow = computed(() => !beforeReviewStart.value && !afterPublishStart.value)
const isSubmitted = computed(() => detail.value?.status === 'SUBMITTED')
const hasScorePermission = computed(() => auth.can('review:score:submit'))
const dimensions = computed<ReviewRubric[]>(() => (
  [...(detail.value?.dimensions ?? [])].sort((left, right) => left.sort_no - right.sort_no)
))
const materials = computed<BlindReviewMaterial[]>(() => (
  [...(detail.value?.materials ?? [])]
    .sort((left, right) => left.sort_no - right.sort_no)
    .map((material) => ({
      ...material,
      files: [...material.files].sort((left, right) => left.sort_no - right.sort_no),
    }))
))
// 可写必须同时满足：有权限、任务本人且未提交、后端返回在评分窗内、当前没有保存/提交进行中。
const writable = computed(() => (
  Boolean(detail.value)
  && !unavailable.value
  && !conflict.value
  && !isSubmitted.value
  && hasScorePermission.value
  && detail.value?.can_score === true
  && withinScoringWindow.value
))
// 比较规范化后的本地整表与最后一次服务端快照；分数文本、维度评论、总评任一变化都算脏。
const dirty = computed(() => (
  Boolean(detail.value)
  && serializeLocalForm() !== savedSnapshot.value
))
const completedDimensionCount = computed(() => (
  dimensions.value.filter((dimension) => isValidScore(scoreEntries[dimension.id]?.score)).length
))
const hasInvalidScores = computed(() => (
  dimensions.value.some((dimension) => scoreIsInvalid(scoreEntries[dimension.id]?.score))
))
const allDimensionsScored = computed(() => (
  dimensions.value.length > 0
  && completedDimensionCount.value === dimensions.value.length
))
const hasAnyLocalContent = computed(() => (
  dimensions.value.some((dimension) => {
    const entry = scoreEntries[dimension.id]
    return Boolean(entry?.score.trim() || entry?.comment.trim())
  }) || Boolean(overallComment.value.trim())
))
// 保存草稿：可写 + 已修改 + 所有已填值合法（允许空维度，空即不保存该项）。
const canSave = computed(() => (
  writable.value
  && dirty.value
  && !hasInvalidScores.value
  && !saving.value
  && !submitting.value
))
// 确认提交：可写 + 每个有效维度都已有合法分数 + 没有未保存的本地差异（需先保存）。
const canConfirm = computed(() => (
  writable.value
  && !dirty.value
  && allDimensionsScored.value
  && !hasInvalidScores.value
  && !saving.value
  && !submitting.value
))
const saveButtonType = computed(() => (canSave.value ? 'primary' : 'default'))
const confirmButtonType = computed(() => (canConfirm.value ? 'primary' : 'default'))
const detailTitle = computed(() => (
  detail.value
    ? anonymousWorkTitle(detail.value.work_title, detail.value.submission_id)
    : '盲评任务'
))
const detailSubtitle = computed(() => {
  if (!detail.value) {
    if (unavailable.value) return '该评审任务已取消或当前账号无权查看。'
    if (loadError.value) return '当前无法读取评审任务。'
    return '正在加载匿名作品与评分维度。'
  }
  const context = [
    detail.value.contest_name || '未记录竞赛',
    detail.value.edition_name || '未记录届次',
  ].join(' / ')
  return context
})
const readOnlyReason = computed(() => {
  if (!detail.value) return ''
  if (!hasScorePermission.value) {
    return '当前账号只能查看评审任务，不能保存或确认评分。'
  }
  if (isSubmitted.value) {
    return '评分已确认，当前仅可查看，不能修改。'
  }
  if (beforeReviewStart.value) {
    return '评分尚未开始，当前可以查看匿名材料；到达评审开始时间后才能填写。'
  }
  if (afterPublishStart.value || detail.value.read_only) {
    return dirty.value
      ? '评分已截止，未保存的修改无法再提交，当前仅可查看已保存内容。'
      : '评分已截止，当前仅可查看已保存的评分。'
  }
  if (!detail.value.can_score) {
    return '当前不在评分时间内，暂时不能修改评分。'
  }
  return ''
})
const hasSavedReviewContent = computed(() => Boolean(
  detail.value
  && (
    detail.value.scores.length > 0
    || Boolean(detail.value.comment?.trim())
  )
))
const readOnlyNoticeTitle = computed(() => {
  if (!detail.value) return ''
  if (isSubmitted.value) return '评分已确认'
  if (afterPublishStart.value) return '评分已截止'
  if (beforeReviewStart.value) return '评分尚未开始'
  return '只读查看'
})
const footerStateTitle = computed(() => {
  if (dirty.value) return '有未保存修改'
  if (isSubmitted.value) return '评分已确认'
  if (!hasSavedReviewContent.value) return '尚未填写评分'
  if (!writable.value) return '当前仅可查看'
  return '已保存'
})
const shouldWarnUnsavedDeadline = computed(() => (
  dirty.value && !isSubmitted.value && afterPublishStart.value
))

onMounted(() => {
  window.addEventListener('beforeunload', handleBeforeUnload)
  clockTimer = setInterval(() => {
    nowMs.value = Date.now()
  }, 15_000)
  void loadDetail()
})

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload)
  if (clockTimer) clearInterval(clockTimer)
})

async function canLeaveTaskPage(): Promise<boolean> {
  if (saving.value || submitting.value) {
    ElMessage.warning('评分正在保存或提交，请完成后再离开。')
    return false
  }
  if (!dirty.value) return true
  try {
    await ElMessageBox.confirm(
      '当前评分有未保存修改，离开后这些修改会丢失。是否继续？',
      '离开评分页面',
      {
        type: 'warning',
        confirmButtonText: '仍然离开',
        cancelButtonText: '继续评分',
        closeOnClickModal: false,
      },
    )
    return true
  } catch {
    return false
  }
}

onBeforeRouteLeave(canLeaveTaskPage)

onBeforeRouteUpdate(async (to, from) => {
  if (String(to.params.assignmentId ?? '') === String(from.params.assignmentId ?? '')) {
    return true
  }
  return canLeaveTaskPage()
})

watch(assignmentId, (nextId, previousId) => {
  if (!nextId || nextId === previousId) return
  detail.value = null
  loaded.value = false
  loadError.value = ''
  actionError.value = ''
  completionNotice.value = ''
  conflict.value = false
  unavailable.value = false
  void loadDetail()
})

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (!dirty.value) return
  event.preventDefault()
  event.returnValue = ''
}

/** 拉取当前 assignmentId 的盲评详情；处理加载失败/不可用，并用服务端结果重置整张评分表。 */
async function loadDetail(): Promise<void> {
  if (!assignmentId.value) return
  const sequence = ++requestSequence
  loading.value = true
  loadError.value = ''
  actionError.value = ''
  actionErrorTitle.value = '评分操作未完成'
  conflict.value = false
  unavailable.value = false
  completionNotice.value = ''
  try {
    const data = await getBlindSubmission(assignmentId.value)
    if (sequence !== requestSequence) return
    applyServerDetail(data)
  } catch (error) {
    if (sequence !== requestSequence) return
    unavailable.value = error instanceof ApiError
      && (error.status === 404 || error.code === 40404)
    loadError.value = getReviewerTaskErrorMessage(
      error,
      '评审任务暂时加载失败，请稍后重试。',
    )
  } finally {
    if (sequence === requestSequence) {
      loading.value = false
      loaded.value = true
    }
  }
}

/** 把服务端 detail 同步到表单与 savedSnapshot；服务端分数是唯一基线，不能被旧本地草稿覆盖。 */
function applyServerDetail(data: BlindSubmissionDetail): void {
  detail.value = data
  const scoreByRubric = new Map(data.scores.map((item) => [item.rubric_id, item]))
  clearScoreEntries()
  data.dimensions.forEach((dimension) => {
    const saved = scoreByRubric.get(dimension.id)
    scoreEntries[dimension.id] = {
      score: normalizeScoreText(saved?.score),
      comment: saved?.comment ?? '',
    }
  })
  overallComment.value = data.comment ?? ''
  savedSnapshot.value = serializeLocalForm(data)
  saveKey.value = createReviewIdempotencyKey()
  submitKey.value = createReviewIdempotencyKey()
  if (data.status === 'SUBMITTED') {
    completionNotice.value = '评分已确认，本次评分已锁定。'
  }
  nowMs.value = Date.now()
}

function clearScoreEntries(): void {
  Object.keys(scoreEntries).forEach((key) => {
    delete scoreEntries[key]
  })
}

function serializeLocalForm(data: BlindSubmissionDetail | null = detail.value): string {
  if (!data) return ''
  return JSON.stringify({
    scores: [...data.dimensions]
      .sort((left, right) => left.sort_no - right.sort_no)
      .map((dimension) => ({
        rubric_id: dimension.id,
        score: (scoreEntries[dimension.id]?.score ?? '').trim(),
        comment: (scoreEntries[dimension.id]?.comment ?? '').trim(),
      })),
    comment: overallComment.value.trim(),
  })
}

function updateScore(rubricId: string, value: string | number): void {
  const entry = scoreEntries[rubricId]
  if (!entry || !writable.value) return
  entry.score = String(value ?? '')
  if (!entry.score.trim()) {
    entry.comment = ''
  }
  onFormEdited()
}

function updateDimensionComment(rubricId: string, value: string): void {
  const entry = scoreEntries[rubricId]
  if (!entry || !writable.value) return
  entry.comment = value
  onFormEdited()
}

function onFormEdited(): void {
  if (!conflict.value && !unavailable.value) {
    actionError.value = ''
  }
  completionNotice.value = ''
  saveKey.value = createReviewIdempotencyKey()
}

function normalizeScoreText(value: string | null | undefined): string {
  if (!value) return ''
  const number = Number(value)
  if (!Number.isFinite(number)) return value
  return number.toFixed(2).replace(/\.?0+$/, '')
}

function parseScore(raw: string | undefined): number | null {
  const value = (raw ?? '').trim()
  if (!value) return null
  if (!/^\d+(?:\.\d{1,2})?$/.test(value)) return Number.NaN
  const number = Number(value)
  if (!Number.isFinite(number) || number < 0 || number > 100) return Number.NaN
  return number
}

function isValidScore(raw: string | undefined): boolean {
  const parsed = parseScore(raw)
  return parsed !== null && !Number.isNaN(parsed)
}

function scoreIsInvalid(raw: string | undefined): boolean {
  return Boolean((raw ?? '').trim()) && !isValidScore(raw)
}

function inputHasValidScore(rubricId: string): boolean {
  return isValidScore(scoreEntries[rubricId]?.score)
}

/** 只把当前已填写的合法分数组装为后端 scores[]，每个维度带 rubric_id/score/comment。 */
function buildScorePayload() {
  const scores = dimensions.value.flatMap((dimension) => {
    const entry = scoreEntries[dimension.id]
    const parsed = parseScore(entry?.score)
    if (parsed === null || Number.isNaN(parsed)) return []
    return [{
      rubric_id: dimension.id,
      score: parsed,
      comment: entry?.comment.trim() || null,
    }]
  })
  return {
    scores,
    comment: overallComment.value.trim() || null,
    version: detail.value?.version ?? 0,
  }
}

/**
 * 保存整张评分草稿：防重入 → 校验输入 → 携带任务 version 和幂等键提交 → 用返回总分/版本更新基线。
 * 成功后换新幂等键并清 dirty；冲突、只读/取消、网络错误分类提示，不清空用户输入。
 */
async function handleSave(): Promise<void> {
  if (!detail.value || saving.value || submitting.value) return
  if (!writable.value) {
    if (!actionError.value) {
      actionErrorTitle.value = '当前不能保存评分'
      actionError.value = readOnlyReason.value || '当前不能保存评分。'
    }
    return
  }
  if (hasInvalidScores.value) {
    actionErrorTitle.value = '评分格式需要检查'
    actionError.value = '有评分格式不正确，请按提示修正后再保存。'
    return
  }
  if (!dirty.value || !canSave.value) return
  saving.value = true
  actionError.value = ''
  actionErrorTitle.value = '评分操作未完成'
  completionNotice.value = ''
  try {
    const result = await saveReviewScores(
      assignmentId.value,
      buildScorePayload(),
      saveKey.value,
    )
    detail.value = {
      ...detail.value,
      version: result.version,
      status: result.status,
      total_score: result.total_score,
    }
    savedSnapshot.value = serializeLocalForm(detail.value)
    saveKey.value = createReviewIdempotencyKey()
    ElMessage.success('评分进度已保存')
  } catch (error) {
    handleActionError(error)
  } finally {
    saving.value = false
  }
}

async function clearScores(): Promise<void> {
  if (!writable.value || saving.value || submitting.value || !hasAnyLocalContent.value) return
  try {
    await ElMessageBox.confirm(
      '将清空当前页面填写的评分和说明。清空后仍需点击“保存进度”才会生效，是否继续？',
      '清空评分',
      {
        type: 'warning',
        confirmButtonText: '清空重填',
        cancelButtonText: '取消',
        closeOnClickModal: false,
      },
    )
  } catch {
    return
  }
  dimensions.value.forEach((dimension) => {
    const entry = scoreEntries[dimension.id]
    if (entry) {
      entry.score = ''
      entry.comment = ''
    }
  })
  overallComment.value = ''
  actionError.value = ''
  actionErrorTitle.value = '评分操作未完成'
  completionNotice.value = ''
  saveKey.value = createReviewIdempotencyKey()
  ElMessage.info('已清空当前填写内容，请点击“保存进度”保存清空结果')
}

/**
 * 确认提交评审：要求当前没有未保存修改且所有维度分数合法，再由用户二次确认不可逆提交；
 * 若有脏数据会提示“请先保存”，不会自动保存。成功后更新为 SUBMITTED 只读态并提示，
 * 冲突/截止/任务不可用则保留页面并给出重载入口。
 */
async function handleConfirm(): Promise<void> {
  if (!detail.value || submitting.value || saving.value) return
  if (!writable.value) {
    if (!actionError.value) {
      actionErrorTitle.value = '当前不能确认评分'
      actionError.value = readOnlyReason.value || '当前不能确认评分。'
    }
    return
  }
  if (dirty.value) {
    actionErrorTitle.value = '还不能确认评分'
    actionError.value = '请先保存当前修改，再确认评分。'
    return
  }
  if (!allDimensionsScored.value || hasInvalidScores.value || !canConfirm.value) {
    actionErrorTitle.value = '还不能确认评分'
    actionError.value = '请完成全部评分维度后再确认。'
    return
  }
  try {
    await ElMessageBox.confirm(
      '确认提交后，本次评分将锁定且不能修改。请确认全部维度和说明已检查无误。',
      '确认评分',
      {
        type: 'warning',
        confirmButtonText: '确认提交',
        cancelButtonText: '返回检查',
        closeOnClickModal: false,
      },
    )
  } catch {
    return
  }
  submitting.value = true
  actionError.value = ''
  actionErrorTitle.value = '评分操作未完成'
  completionNotice.value = ''
  try {
    await submitReviewAssignment(
      assignmentId.value,
      { version: detail.value.version },
      submitKey.value,
    )
    submitKey.value = createReviewIdempotencyKey()
    try {
      const latest = await getBlindSubmission(assignmentId.value)
      applyServerDetail(latest)
    } catch {
      detail.value = {
        ...detail.value,
        status: 'SUBMITTED',
        can_score: false,
        read_only: true,
        version: detail.value.version + 1,
      }
      savedSnapshot.value = serializeLocalForm(detail.value)
      completionNotice.value = '评分已确认，本次评分已锁定。'
    }
    ElMessage.success('评分已确认')
  } catch (error) {
    handleActionError(error)
  } finally {
    submitting.value = false
  }
}

function handleActionError(error: unknown): void {
  const rawMessage = error instanceof Error ? error.message : ''
  const versionConflict = error instanceof ApiError
    && error.code === 20001
    && (rawMessage.includes('版本') || rawMessage.includes('已变化'))
  if (versionConflict) {
    conflict.value = true
    actionErrorTitle.value = '评分已在其他页面更新'
    actionError.value = '评分已在其他页面更新，当前页面内容已过期。请重新加载最新内容后再继续。'
    return
  }
  if (error instanceof ApiError && (error.status === 404 || error.code === 40404)) {
    unavailable.value = true
    actionErrorTitle.value = '评审任务已不可用'
    actionError.value = '评审任务已取消或不再可用，当前不能再保存或提交评分。'
    return
  }
  actionErrorTitle.value = '评分操作未完成'
  actionError.value = getReviewerTaskErrorMessage(
    error,
    '评分暂时无法保存，请稍后重试，当前填写内容会保留。',
  )
}

async function reloadLatest(): Promise<void> {
  if (dirty.value) {
    try {
      await ElMessageBox.confirm(
        '重新加载会以服务器上的最新评分覆盖当前未保存内容，是否继续？',
        '重新加载评分',
        {
          type: 'warning',
          confirmButtonText: '重新加载',
          cancelButtonText: '取消',
          closeOnClickModal: false,
        },
      )
    } catch {
      return
    }
  }
  await loadDetail()
}

/** 通过鉴权 API 下载附件 Blob，再触发浏览器保存；界面文件名使用盲评匿名名，不拼真实文件名。 */
async function downloadAnonymousFile(
  material: BlindReviewMaterial,
  file: BlindReviewFile,
  index: number,
): Promise<void> {
  if (downloadingFileId.value) return
  downloadingFileId.value = file.file_id
  try {
    await downloadWorkFile(
      file.file_id,
      anonymousDownloadName(material.material_name, file.mime_type, index),
    )
  } catch (error) {
    ElMessage.error(error instanceof Error ? error.message : '文件暂时无法下载，请稍后重试。')
  } finally {
    downloadingFileId.value = null
  }
}

function anonymousDownloadName(
  materialName: string,
  mimeType: string | null,
  index: number,
): string {
  const safeName = materialName
    .trim()
    .replace(/[\\/:*?"<>|]+/g, '-')
    .replace(/\s+/g, '-')
    .slice(0, 60) || '盲评材料'
  const extension = mimeType ? MIME_EXTENSIONS[mimeType] ?? '.bin' : '.bin'
  return `${safeName}-附件${index + 1}${extension}`
}

function safeExternalUrl(value: string | null | undefined): string | null {
  if (!value) return null
  try {
    const url = new URL(value)
    return url.protocol === 'http:' || url.protocol === 'https:' ? url.toString() : null
  } catch {
    return null
  }
}

function formatWeight(value: string): string {
  const number = Number(value)
  if (!Number.isFinite(number)) return value
  return `${number.toFixed(2).replace(/\.?0+$/, '')}%`
}

function formatFileSize(bytes: number): string {
  if (!Number.isFinite(bytes) || bytes < 0) return '大小未知'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(bytes < 10 * 1024 ? 1 : 0)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

function mimeLabel(value: string | null): string {
  if (!value) return '文件'
  return MIME_LABELS[value] ?? '文件'
}

function topicModeLabel(value: string | null): string {
  if (!value) return '未记录'
  return CONTEST_TRACK_TOPIC_MODE_LABELS[value as ContestTrackTopicMode] ?? value
}

function parseDateTime(value: string | null | undefined): number | null {
  if (!value) return null
  const time = new Date(value).getTime()
  return Number.isNaN(time) ? null : time
}

function formatReviewTime(value: string | null | undefined): string {
  return value ? formatContestDateTime(value) : '待定'
}

function backToTasks(): void {
  void router.push(sanitizeReviewReturnPath(route.query.from))
}
</script>

<template>
  <div class="review-task-detail">
    <PageHeader
      class="review-task-header"
      eyebrow="盲评任务"
      :title="detailTitle"
      :subtitle="detailSubtitle"
    >
      <div v-if="detail" class="header-tags">
        <StatusTag
          :label="REVIEW_ASSIGNMENT_STATUS_LABELS[detail.status]"
          :tone="REVIEW_ASSIGNMENT_STATUS_TONES[detail.status]"
        />
      </div>
      <template #actions>
        <el-button plain @click="backToTasks">返回任务列表</el-button>
      </template>
    </PageHeader>

    <PageState
      v-if="loading && !loaded"
      state="loading"
      loading-text="正在加载匿名作品与评分维度"
    />

    <PageState
      v-else-if="unavailable && !detail"
      state="forbidden"
      title="评审任务不可用"
      :description="loadError || '评审任务可能已取消，或当前账号无权查看。'"
    >
      <template #actions>
        <el-button type="primary" @click="backToTasks">返回任务列表</el-button>
      </template>
    </PageState>

    <PageState
      v-else-if="loadError && !detail"
      state="error"
      title="盲评任务暂时加载失败"
      :description="loadError"
      retry-text="重新加载"
      @retry="loadDetail"
    />

    <template v-else-if="detail">
      <div
        v-if="conflict"
        class="action-banner is-error"
        role="alert"
      >
        <div>
          <strong>评分已在其他页面更新</strong>
          <p>{{ actionError }}</p>
        </div>
        <el-button type="primary" :loading="loading" @click="reloadLatest">
          重新加载
        </el-button>
      </div>

      <div
        v-else-if="unavailable"
        class="action-banner is-error"
        role="alert"
      >
        <div>
          <strong>评审任务已不可用</strong>
          <p>{{ actionError }}</p>
        </div>
        <el-button @click="backToTasks">返回任务列表</el-button>
      </div>

      <div
        v-else-if="actionError"
        class="action-banner is-error"
        role="alert"
      >
        <div>
          <strong>{{ actionErrorTitle }}</strong>
          <p>{{ actionError }}</p>
        </div>
        <el-button
          v-if="dirty && !hasInvalidScores"
          :loading="saving"
          :disabled="!canSave"
          @click="handleSave"
        >
          保留并重试
        </el-button>
      </div>

      <el-alert
        v-else-if="completionNotice"
        type="success"
        :closable="false"
        show-icon
        title="评分已确认"
        description="本次评分已锁定，当前页面仅支持查看。"
      />

      <el-alert
        v-else-if="readOnlyReason"
        :type="shouldWarnUnsavedDeadline ? 'warning' : 'info'"
        :closable="false"
        show-icon
        :title="readOnlyNoticeTitle"
        :description="readOnlyReason"
      />

      <WorkspaceSurface class="workspace-surface" aria-label="盲评任务工作区">
        <header class="workspace-summary">
          <div>
            <span>评分进度</span>
            <strong>{{ completedDimensionCount }} / {{ dimensions.length }} 项已评</strong>
          </div>
          <div>
            <span>评分开始</span>
            <strong>{{ formatReviewTime(detail.review_start) }}</strong>
          </div>
          <div>
            <span>评分截止</span>
            <strong>{{ formatReviewTime(detail.publish_start) }}</strong>
          </div>
        </header>

        <div class="workspace-columns">
          <div class="evidence-pane">
            <section class="detail-section" aria-labelledby="work-content-title">
              <div class="section-heading">
                <div>
                  <p class="section-heading__eyebrow">匿名内容</p>
                  <h2 id="work-content-title">作品信息</h2>
                </div>
                <span class="track-name">{{ detail.track_name_snapshot || '未记录赛道' }}</span>
              </div>
              <dl class="evidence-list">
                <div>
                  <dt>作品说明</dt>
                  <dd>{{ detail.summary || '未填写' }}</dd>
                </div>
                <div>
                  <dt>赛题方式</dt>
                  <dd>{{ topicModeLabel(detail.topic_mode_snapshot) }}</dd>
                </div>
                <div v-if="detail.single_topic_title_snapshot">
                  <dt>统一主题</dt>
                  <dd>{{ detail.single_topic_title_snapshot }}</dd>
                </div>
                <div v-if="detail.single_topic_description_snapshot">
                  <dt>主题说明</dt>
                  <dd>{{ detail.single_topic_description_snapshot }}</dd>
                </div>
                <div v-if="detail.topic_name_snapshot">
                  <dt>固定赛题</dt>
                  <dd>{{ detail.topic_name_snapshot }}</dd>
                </div>
                <div v-if="detail.topic_description_snapshot">
                  <dt>赛题说明</dt>
                  <dd>{{ detail.topic_description_snapshot }}</dd>
                </div>
                <div v-if="detail.project_name">
                  <dt>项目名称</dt>
                  <dd>{{ detail.project_name }}</dd>
                </div>
                <div v-if="detail.project_direction">
                  <dt>项目方向</dt>
                  <dd>{{ detail.project_direction }}</dd>
                </div>
                <div v-if="detail.project_description">
                  <dt>项目简介</dt>
                  <dd>{{ detail.project_description }}</dd>
                </div>
                <div v-if="detail.tech_keywords">
                  <dt>技术关键词</dt>
                  <dd>{{ detail.tech_keywords }}</dd>
                </div>
                <div v-if="detail.innovation_summary">
                  <dt>创新点简述</dt>
                  <dd>{{ detail.innovation_summary }}</dd>
                </div>
              </dl>
            </section>

            <section class="detail-section materials-section" aria-labelledby="blind-materials-title">
              <div class="section-heading">
                <div>
                  <p class="section-heading__eyebrow">盲评材料</p>
                  <h2 id="blind-materials-title">材料与附件</h2>
                </div>
                <span class="material-count">{{ materials.length }} 项</span>
              </div>

              <div v-if="materials.length === 0" class="materials-empty">
                <strong>本任务暂无盲评材料</strong>
                <p>可以继续查看作品信息；如材料缺失，请联系评审管理员核实。</p>
              </div>

              <div v-else class="material-list">
                <article
                  v-for="material in materials"
                  :key="material.submission_material_id"
                  class="material-item"
                >
                  <header class="material-item__header">
                    <div>
                      <span class="material-item__kind">
                        {{ material.material_type === 'URL' ? '链接' : '文件' }}
                      </span>
                      <h3>{{ material.material_name }}</h3>
                    </div>
                  </header>

                  <template v-if="material.material_type === 'URL'">
                    <a
                      v-if="safeExternalUrl(material.url_value)"
                      class="material-url"
                      :href="safeExternalUrl(material.url_value) || undefined"
                      target="_blank"
                      rel="noopener noreferrer"
                    >
                      {{ material.url_value }}
                    </a>
                    <p v-else class="material-empty-value">
                      {{ material.url_value || '未填写链接' }}
                    </p>
                  </template>

                  <ul v-else-if="material.files.length > 0" class="material-files">
                    <li
                      v-for="(file, index) in material.files"
                      :key="file.file_id"
                      class="material-file"
                    >
                      <div class="material-file__copy">
                        <strong>匿名附件 {{ index + 1 }}</strong>
                        <span>{{ mimeLabel(file.mime_type) }} · {{ formatFileSize(file.file_size) }}</span>
                      </div>
                      <el-button
                        plain
                        :loading="downloadingFileId === file.file_id"
                        :disabled="Boolean(downloadingFileId)"
                        @click="downloadAnonymousFile(material, file, index)"
                      >
                        下载附件
                      </el-button>
                    </li>
                  </ul>

                  <p v-else class="material-empty-value">该材料尚未上传文件</p>
                </article>
              </div>
            </section>
          </div>

          <aside class="score-pane" aria-labelledby="score-panel-title">
            <section class="detail-section scoring-section">
              <div class="section-heading">
                <div>
                  <p class="section-heading__eyebrow">评审评分</p>
                  <h2 id="score-panel-title">填写评分</h2>
                </div>
                <span class="score-count">{{ completedDimensionCount }} / {{ dimensions.length }} 项已评</span>
              </div>
              <p class="scoring-intro">
                按各维度填写 0～100 分，可先保存进度；全部维度填写并保存后再确认评分。
              </p>

              <div v-if="dimensions.length === 0" class="dimensions-empty" role="status">
                当前任务暂无可用评分维度，请联系评审管理员处理后再继续。
              </div>

              <div v-else class="dimension-list">
                <article
                  v-for="(dimension, index) in dimensions"
                  :key="dimension.id"
                  class="dimension-item"
                >
                  <header class="dimension-item__header">
                    <div class="dimension-item__name">
                      <span aria-hidden="true">{{ index + 1 }}</span>
                      <div>
                        <h3>{{ dimension.dimension_name }}</h3>
                        <p v-if="dimension.description">{{ dimension.description }}</p>
                      </div>
                    </div>
                    <StatusTag :label="`权重 ${formatWeight(dimension.weight)}`" tone="primary" effect="plain" />
                  </header>

                  <div class="score-field">
                    <label :for="`score-${dimension.id}`">评分（0～100）</label>
                    <el-input
                      :id="`score-${dimension.id}`"
                      :model-value="scoreEntries[dimension.id]?.score ?? ''"
                      type="text"
                      inputmode="decimal"
                      autocomplete="off"
                      maxlength="6"
                      placeholder="请输入分数"
                      :disabled="!writable"
                      :aria-invalid="scoreIsInvalid(scoreEntries[dimension.id]?.score)"
                      @update:model-value="updateScore(dimension.id, $event)"
                    >
                      <template #suffix>分</template>
                    </el-input>
                    <p
                      v-if="scoreIsInvalid(scoreEntries[dimension.id]?.score)"
                      class="field-error"
                      role="alert"
                    >
                      请输入 0～100 之间的分数，最多保留两位小数。
                    </p>
                  </div>

                  <div class="comment-field">
                    <label :for="`comment-${dimension.id}`">评分说明（选填）</label>
                    <el-input
                      :id="`comment-${dimension.id}`"
                      :model-value="scoreEntries[dimension.id]?.comment ?? ''"
                      type="textarea"
                      :rows="2"
                      maxlength="500"
                      resize="none"
                      placeholder="可填写该维度的评分依据"
                      :disabled="!writable || !inputHasValidScore(dimension.id)"
                      @update:model-value="updateDimensionComment(dimension.id, $event)"
                    />
                  </div>
                </article>
              </div>

              <div class="comment-field overall-comment">
                <label for="overall-review-comment">综合评语（选填）</label>
                <el-input
                  id="overall-review-comment"
                  v-model="overallComment"
                  type="textarea"
                  :rows="3"
                  maxlength="1000"
                  resize="none"
                  placeholder="可填写对匿名作品的整体建议"
                  :disabled="!writable"
                  @input="onFormEdited"
                />
              </div>
            </section>

            <footer class="score-footer">
              <div class="score-state" aria-live="polite">
                <strong>{{ footerStateTitle }}</strong>
                <p v-if="hasInvalidScores">
                  有评分格式不正确，请按提示修正后再保存。
                </p>
                <p v-else-if="writable && !allDimensionsScored && !hasSavedReviewContent && !hasAnyLocalContent">
                  尚未填写评分；可先完成一个或多个维度并保存进度。
                </p>
                <p v-else-if="writable && !allDimensionsScored">
                  还差 {{ Math.max(dimensions.length - completedDimensionCount, 0) }} 个维度；可先保存已填写内容。
                </p>
                <p v-else-if="writable && allDimensionsScored && dirty">
                  全部维度已填写，请先保存当前修改，再确认评分。
                </p>
                <p v-else-if="writable && allDimensionsScored">
                  全部维度已保存，检查无误后可以确认本次评分。
                </p>
                <p v-else-if="isSubmitted">
                  页面已转为只读，可返回任务列表继续查看其他评审。
                </p>
                <p v-else>
                  {{ readOnlyReason || '当前仅支持查看评分内容。' }}
                </p>
              </div>

              <div class="score-actions">
                <el-button
                  v-if="!isSubmitted"
                  class="score-clear-button"
                  :disabled="!writable || saving || submitting || !hasAnyLocalContent"
                  @click="clearScores"
                >
                  清空评分
                </el-button>
                <el-button
                  v-if="!isSubmitted"
                  class="score-save-button"
                  :type="saveButtonType"
                  :loading="saving"
                  :disabled="!canSave"
                  @click="handleSave"
                >
                  保存进度
                </el-button>
                <el-button
                  v-if="!isSubmitted"
                  class="score-confirm-button"
                  :type="confirmButtonType"
                  :loading="submitting"
                  :disabled="!canConfirm"
                  @click="handleConfirm"
                >
                  确认评分
                </el-button>
              </div>
            </footer>
          </aside>
        </div>
      </WorkspaceSurface>
    </template>
  </div>
</template>

<style scoped>
.review-task-detail {
  display: grid;
  gap: var(--space-5);
  width: min(1240px, 100%);
  min-width: 0;
  margin: 0 auto;
  padding: var(--space-6) var(--space-6) 64px;
  box-sizing: border-box;
}

.review-task-header {
  align-items: flex-end;
}

.review-task-detail .review-task-header :deep(.page-header__actions) {
  flex: 0 0 auto;
  width: auto;
  justify-content: flex-end;
  padding-right: var(--space-6);
}

.review-task-detail .review-task-header :deep(.page-header__actions .el-button) {
  flex: 0 0 auto;
  width: auto;
  min-height: 44px;
}

.header-tags {
  display: flex;
  flex-wrap: wrap;
  gap: var(--space-2);
  margin-top: var(--space-3);
}

.action-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-4);
  padding: var(--space-4) var(--space-5);
  border: 1px solid #e2b7b1;
  border-radius: var(--radius-md);
  background: #fbefed;
}

.action-banner > div {
  min-width: 0;
}

.action-banner strong {
  color: var(--color-danger-text);
  font-size: var(--font-size-sm);
}

.action-banner p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.action-banner :deep(.el-button) {
  flex: 0 0 auto;
  min-height: 44px;
}

.workspace-surface {
  min-width: 0;
}

.workspace-summary {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  border-bottom: 1px solid var(--color-border);
  background: var(--color-bg-subtle);
}

.workspace-summary > div {
  min-width: 0;
  padding: var(--space-4) var(--space-5);
}

.workspace-summary > div + div {
  border-left: 1px solid var(--color-border);
}

.workspace-summary span {
  display: block;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.workspace-summary strong {
  display: block;
  margin-top: var(--space-1);
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-semibold);
  font-variant-numeric: tabular-nums lining-nums;
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.workspace-columns {
  display: grid;
  grid-template-columns: minmax(0, 1.08fr) minmax(400px, 0.92fr);
  align-items: stretch;
}

.evidence-pane,
.score-pane {
  min-width: 0;
}

.score-pane {
  display: flex;
  flex-direction: column;
  border-left: 1px solid var(--color-border);
  background: #fcfdfc;
}

.detail-section {
  display: grid;
  gap: var(--space-4);
  padding: var(--space-6);
}

.evidence-pane .detail-section + .detail-section {
  border-top: 1px solid var(--color-border);
}

.section-heading {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-4);
}

.section-heading > div {
  min-width: 0;
}

.section-heading__eyebrow {
  margin: 0 0 var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
  letter-spacing: 0.08em;
}

.section-heading h2 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-lg);
  line-height: var(--line-height-normal);
}

.track-name,
.material-count,
.score-count {
  flex: 0 0 auto;
  padding: 4px 10px;
  border-radius: var(--radius-pill);
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums lining-nums;
  line-height: 1.5;
}

.evidence-list {
  display: grid;
  gap: var(--space-3);
  margin: 0;
}

.evidence-list > div {
  min-width: 0;
  padding: var(--space-3) var(--space-4);
  border-radius: var(--radius-sm);
  background: var(--color-bg-subtle);
}

.evidence-list dt {
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
}

.evidence-list dd {
  margin: var(--space-1) 0 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.materials-empty,
.dimensions-empty {
  padding: var(--space-5);
  border: 1px dashed var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-subtle);
  color: var(--color-text-secondary);
  text-align: center;
}

.materials-empty strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.materials-empty p,
.dimensions-empty {
  margin: var(--space-1) 0 0;
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
}

.material-list,
.dimension-list {
  display: grid;
  gap: var(--space-3);
}

.material-item,
.dimension-item {
  min-width: 0;
  padding: var(--space-4);
  border: 1px solid var(--color-border);
  border-radius: var(--radius-md);
  background: var(--color-bg-surface);
}

.material-item__header,
.dimension-item__header {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: var(--space-3);
}

.material-item__header > div,
.dimension-item__name {
  min-width: 0;
}

.material-item__kind {
  display: inline-block;
  margin-bottom: var(--space-1);
  color: var(--color-primary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.material-item h3,
.dimension-item h3 {
  margin: 0;
  color: var(--color-text-primary);
  font-size: var(--font-size-base);
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.material-url {
  display: inline-block;
  margin-top: var(--space-3);
  color: var(--color-primary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  overflow-wrap: anywhere;
}

.material-empty-value {
  margin: var(--space-3) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  overflow-wrap: anywhere;
}

.material-files {
  display: grid;
  gap: var(--space-2);
  margin: var(--space-3) 0 0;
  padding: 0;
  list-style: none;
}

.material-file {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: var(--space-3);
  min-width: 0;
  padding-top: var(--space-3);
  border-top: 1px solid var(--color-border-light);
}

.material-file__copy {
  min-width: 0;
}

.material-file__copy strong,
.material-file__copy span {
  display: block;
}

.material-file__copy strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
  font-weight: var(--font-weight-medium);
}

.material-file__copy span {
  margin-top: 2px;
  color: var(--color-text-muted);
  font-size: var(--font-size-xs);
  font-variant-numeric: tabular-nums lining-nums;
}

.material-file :deep(.el-button) {
  flex: 0 0 auto;
  min-height: 44px;
  margin: 0;
}

.scoring-section {
  padding-bottom: var(--space-5);
}

.scoring-intro {
  margin: 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-relaxed);
}

.dimension-item__header {
  margin-bottom: var(--space-4);
}

.dimension-item__name {
  display: flex;
  align-items: flex-start;
  gap: var(--space-3);
}

.dimension-item__name > span {
  display: grid;
  width: 28px;
  height: 28px;
  flex: 0 0 auto;
  place-items: center;
  border-radius: 50%;
  color: var(--color-primary);
  background: var(--color-primary-soft);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-semibold);
}

.dimension-item__name p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-sm);
  line-height: var(--line-height-normal);
  white-space: pre-wrap;
  overflow-wrap: anywhere;
}

.dimension-item__header :deep(.status-tag) {
  flex: 0 0 auto;
}

.score-field,
.comment-field {
  display: grid;
  gap: var(--space-2);
  min-width: 0;
}

.score-field + .comment-field {
  margin-top: var(--space-3);
}

.score-field label,
.comment-field label {
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  font-weight: var(--font-weight-medium);
}

.score-field :deep(.el-input) {
  width: min(220px, 100%);
}

.score-field :deep(.el-input__wrapper),
.comment-field :deep(.el-textarea__inner) {
  min-height: 44px;
}

.field-error {
  margin: 0;
  color: var(--color-danger-text);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.overall-comment {
  margin-top: var(--space-5);
  padding-top: var(--space-5);
  border-top: 1px solid var(--color-border);
}

.score-footer {
  display: grid;
  gap: var(--space-4);
  margin-top: auto;
  padding: var(--space-5) var(--space-6);
  border-top: 1px solid var(--color-border);
  background: var(--color-bg-surface);
}

.score-state strong {
  color: var(--color-text-primary);
  font-size: var(--font-size-sm);
}

.score-state p {
  margin: var(--space-1) 0 0;
  color: var(--color-text-secondary);
  font-size: var(--font-size-xs);
  line-height: var(--line-height-normal);
}

.score-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: var(--space-2);
}

.score-actions :deep(.el-button) {
  min-height: 44px;
  margin: 0;
}

@media (max-width: 1040px) {
  .workspace-columns {
    grid-template-columns: 1fr;
  }

  .score-pane {
    border-top: 1px solid var(--color-border);
    border-left: 0;
  }
}

@media (max-width: 760px) {
  .review-task-detail {
    padding: var(--space-4) var(--space-4) 48px;
  }

  .workspace-summary {
    grid-template-columns: 1fr;
  }

  .workspace-summary > div + div {
    border-top: 1px solid var(--color-border);
    border-left: 0;
  }

  .detail-section {
    padding: var(--space-5) var(--space-4);
  }

  .action-banner,
  .material-file {
    align-items: stretch;
    flex-direction: column;
  }

  .action-banner :deep(.el-button),
  .material-file :deep(.el-button) {
    width: 100%;
  }

  .section-heading {
    flex-direction: column;
    gap: var(--space-2);
  }

  .material-count,
  .score-count {
    align-self: flex-start;
  }

  .dimension-item__header {
    align-items: stretch;
    flex-direction: column;
  }

  .dimension-item__header :deep(.status-tag) {
    align-self: flex-start;
  }

  .score-field :deep(.el-input) {
    width: 100%;
  }

  .score-footer {
    padding: var(--space-4);
  }

  .score-actions {
    display: grid;
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }

  .score-actions :deep(.el-button) {
    width: 100%;
  }

  .score-actions :deep(.score-save-button) {
    order: 1;
  }

  .score-actions :deep(.score-confirm-button) {
    order: 2;
  }

  .score-actions :deep(.score-clear-button) {
    order: 3;
    grid-column: 1 / -1;
  }
}

@media (max-width: 640px) {
  .review-task-header {
    flex-direction: column;
    align-items: stretch;
  }

  .review-task-detail .review-task-header :deep(.page-header__actions) {
    width: 100%;
    justify-content: flex-start;
    padding-right: 0;
  }

  .review-task-detail .review-task-header :deep(.page-header__actions .el-button) {
    flex: 0 0 auto;
    width: auto;
  }
}

@media (max-width: 420px) {
  .score-actions {
    grid-template-columns: 1fr;
  }

  .score-actions :deep(.score-clear-button) {
    grid-column: auto;
  }
}
</style>
