export type AiEntry = 'EDITION_DETAIL' | 'TEAM_DETAIL'

export interface AiChatRequestPayload {
  message: string
  conversation_id?: string | null
  edition_id?: number | string | null
  team_id?: number | string | null
  entry?: AiEntry
}

export interface AiMeta {
  trace_id: string
  conversation_id: string
  message_id: number | string
  model: string
  prompt_version: string
  intent: string
  answer_mode: string
}

export interface AiFactItem {
  key: string
  value: unknown
  source: string
  as_of: string
}

export interface AiFactsEvent {
  as_of: string
  items: AiFactItem[]
}

export interface AiVerdict {
  can_register: boolean
  register_state: string
  headline: string
  blocking_reasons: string[]
  as_of: string
}

export interface AiCitation {
  index: number
  chunk_id: string
  doc_title: string
  doc_version: number
  section_path: string | null
  page_no: number | null
  snippet: string
  effective_from: string | null
}

export interface AiDeltaPayload {
  text: string
}

export interface AiGuardStats {
  doc: number
  db: number
  transition: number
  dropped: number
  total_fact_segments: number
  refused: boolean
  eligibility_covered: boolean
  missing_fact_keys: string[]
  conflict_dropped: number
}

export interface AiDonePayload {
  finish_reason: string
  tokens_in: number
  tokens_out: number
  model_first_token_ms: number
  first_byte_ms: number
  total_ms: number
  degraded: boolean
  degrade_reason: string | null
  guard: AiGuardStats | null
}

export interface AiErrorPayload {
  code: number
  message: string
  retryable: boolean
}

export interface AiStreamHandlers {
  onMeta?: (meta: AiMeta) => void
  onFacts?: (facts: AiFactsEvent) => void
  onVerdict?: (verdict: AiVerdict) => void
  onCitation?: (citation: AiCitation) => void
  onDelta?: (delta: AiDeltaPayload) => void
  onDone?: (done: AiDonePayload) => void
  onError?: (error: AiErrorPayload) => void
}

export type AiTurnStatus =
  | 'loading'
  | 'streaming'
  | 'ok'
  | 'degraded'
  | 'refused'
  | 'error'
  | 'ratelimited'
  | 'auth'

export interface AiAssistantTurn {
  id: string
  question: string
  status: AiTurnStatus
  meta: AiMeta | null
  facts: AiFactItem[]
  factsAsOf: string | null
  verdict: AiVerdict | null
  citations: AiCitation[]
  answer: string
  done: AiDonePayload | null
  degradedNotice: string | null
  errorMessage: string | null
  retryable: boolean
}

export const BLOCKING_REASON_LABELS: Record<string, string> = {
  SCHOOL_QUOTA_FULL: '学校名额已满',
  SCHOOL_QUOTA_EXHAUSTED: '学校名额已用完',
  DEADLINE_PASSED: '报名已截止',
  REGISTRATION_NOT_OPEN: '报名尚未开始',
  TEAM_SIZE_INVALID: '队伍人数不符合要求',
  TEAM_NOT_FOUND: '尚未创建队伍',
  NO_TEAM: '尚未创建队伍',
  TEAM_AMBIGUOUS: '存在多支队伍，需要指定队伍',
  NEED_EDITION: '尚未指定比赛届次',
  SCHOOL_NOT_VERIFIED: '学校未完成认证',
  SCHOOL_REQUIRED: '未关联学校',
  TEACHER_NOT_CONFIRMED: '指导教师尚未确认',
  TEACHER_REQUIRED: '尚未选择指导教师',
  TRACK_REQUIRED: '尚未选择报名赛道',
  NOT_VISIBLE: '当前账号无权查看该届次或队伍',
  UNKNOWN: '暂时无法确认报名资格'
}

export const NEXT_STEP_LABELS: Record<string, string> = {
  SCHOOL_QUOTA_FULL: '关注学校是否追加名额，或联系管理员确认',
  SCHOOL_QUOTA_EXHAUSTED: '关注学校是否追加名额，或联系管理员确认',
  DEADLINE_PASSED: '等待下一届报名或查看届次详情',
  REGISTRATION_NOT_OPEN: '留意届次详情页的报名开放时间',
  TEAM_SIZE_INVALID: '到队伍详情页调整队伍人数后重试',
  NO_TEAM: '先到队伍页创建队伍并维护成员信息',
  SCHOOL_NOT_VERIFIED: '先完善学校认证信息，或联系管理员',
  TEACHER_NOT_CONFIRMED: '提醒指导教师完成确认',
  TRACK_REQUIRED: '在报名面板中选择赛道后重新提交'
}

export const FACT_LABELS: Record<string, string> = {
  edition_name: '比赛届次',
  edition_status: '届次状态',
  register_deadline: '报名截止',
  work_deadline: '作品截止',
  review_start: '评审开始',
  publish_start: '公示开始',
  min_team_size: '最少人数',
  max_team_size: '最多人数',
  max_teams_per_teacher: '教师指导上限',
  my_school_quota: '本校名额',
  materials: '材料要求',
  tracks: '赛道'
}

export function blockingReasonLabel(code: string): string {
  return BLOCKING_REASON_LABELS[code] || '未满足条件（以页面提示为准）'
}

export function nextStepLabel(code: string): string {
  return NEXT_STEP_LABELS[code] || '查看届次详情页或联系管理员'
}

const EDITION_STATUS_LABELS: Record<string, string> = {
  DRAFT: '筹备中',
  REGISTERING: '报名中',
  SUBMITTING: '作品提交中',
  REVIEWING: '评审中',
  PUBLISHING: '结果公示中',
  ARCHIVED: '已归档'
}

const QUOTA_STATUS_LABELS: Record<string, string> = {
  LIMITED: '有限额',
  UNLIMITED: '不限名额',
  NO_VERIFIED_SCHOOL: '学校未完成认证',
  MANAGER: '管理员视图'
}

function looksLikeCode(value: string): boolean {
  return /^[A-Z][A-Z0-9_]*$/.test(value)
}

export function degradeNotice(reason: string | null): string {
  switch (reason) {
    case 'PARSE_FAILED':
      return 'AI 暂时无法整理回答。'
    case 'CONCURRENCY_QUEUE_TIMEOUT':
      return '当前提问人数较多，先为你展示已核验的规则信息。'
    case 'CONCURRENCY_QUEUE_FULL':
      return '当前提问人数较多，请稍后再试。'
    case 'MODEL_DISABLED':
    case 'GUARD_REFUSED':
    case 'MODEL_UNAVAILABLE':
    default:
      return 'AI 暂时无法解释，以下为你展示已核验的信息。'
  }
}

const SHANGHAI_DATE_TIME = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23'
})

const SHANGHAI_DATE = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric'
})

const ISO_DATE_PATTERN = /^\d{4}-\d{2}-\d{2}(T|$)/

function formatShanghai(date: Date, withTime: boolean): string {
  const parts = (withTime ? SHANGHAI_DATE_TIME : SHANGHAI_DATE).formatToParts(date)
  const valueOf = (type: string): string => parts.find((part) => part.type === type)?.value ?? ''
  const base = `${valueOf('year')}年${Number(valueOf('month'))}月${Number(valueOf('day'))}日`
  return withTime ? `${base} ${valueOf('hour')}:${valueOf('minute')}` : base
}

/**
 * 统一按 Asia/Shanghai 输出用户可读时间，不使用 ISO T 格式，也不跟随浏览器本地时区。
 */
export function formatUserDate(value: string | null | undefined, withTime = true): string {
  if (!value) return '当前数据'
  const date = parseUserDate(value)
  if (Number.isNaN(date.getTime())) return value
  return formatShanghai(date, withTime)
}

/**
 * 无时区偏移的日期时间先按 Asia/Shanghai 解析，避免浏览器先按本地时区解释再转换。
 */
function parseUserDate(value: string): Date {
  if (/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}(:\d{2})?$/.test(value)) {
    return new Date(`${value.replace(' ', 'T')}+08:00`)
  }
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return new Date(`${value}T00:00:00+08:00`)
  }
  return new Date(value)
}

export function formatAsOf(value: string | null | undefined): string {
  return formatUserDate(value, true)
}

export function formatFactValue(key: string, value: unknown): string {
  if (value === null || value === undefined || value === '') return '未配置'
  if (key === 'materials' && Array.isArray(value)) {
    const names = value
      .map((item) => (item && typeof item === 'object' ? String((item as Record<string, unknown>).material_name ?? '') : ''))
      .filter(Boolean)
    return names.length ? names.join('、') : `${value.length} 项`
  }
  if (key === 'tracks' && Array.isArray(value)) {
    const names = value
      .map((item) => (item && typeof item === 'object' ? String((item as Record<string, unknown>).track_name ?? '') : ''))
      .filter(Boolean)
    return names.length ? names.join('、') : `${value.length} 条`
  }
  if (key === 'my_school_quota' && value && typeof value === 'object') {
    const quota = value as Record<string, unknown>
    const status = String(quota.status ?? '')
    if (status === 'NO_VERIFIED_SCHOOL') return '学校未完成认证'
    if (status === 'UNLIMITED') return '不限名额'
    if (status === 'MANAGER') return '管理员视图'
    if (status === 'LIMITED') {
      return `已用 ${String(quota.used_teams ?? 0)}/${String(quota.max_teams ?? 0)}，剩余 ${String(quota.remaining_teams ?? 0)}`
    }
    return QUOTA_STATUS_LABELS[status] || '名额信息以页面为准'
  }
  if (key === 'edition_status' && typeof value === 'string') {
    return EDITION_STATUS_LABELS[value] || '状态以页面为准'
  }
  if (typeof value === 'string') {
    if (ISO_DATE_PATTERN.test(value)) {
      return formatUserDate(value, value.includes('T'))
    }
    return looksLikeCode(value) ? '以页面显示为准' : value
  }
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  if (Array.isArray(value)) return `${value.length} 项`
  const record = value as Record<string, unknown>
  if (typeof record === 'object' && record !== null) {
    return '已配置，具体以页面为准'
  }
  return '以页面显示为准'
}

export interface AiAnswerPart {
  type: 'text' | 'cite'
  text: string
  index?: number
}

export function splitAnswerFootnotes(answer: string): AiAnswerPart[] {
  const parts: AiAnswerPart[] = []
  const pattern = /\[(\d+)\]/g
  let lastIndex = 0
  let match: RegExpExecArray | null = pattern.exec(answer)
  while (match) {
    if (match.index > lastIndex) {
      parts.push({ type: 'text', text: answer.slice(lastIndex, match.index) })
    }
    parts.push({ type: 'cite', text: `[${match[1]}]`, index: Number(match[1]) })
    lastIndex = match.index + match[0].length
    match = pattern.exec(answer)
  }
  if (lastIndex < answer.length) {
    parts.push({ type: 'text', text: answer.slice(lastIndex) })
  }
  return parts
}
