/**
 * AI 规则助手前端类型、文案映射与展示格式化工具。
 *
 * 本模块是 AI 助手相关组件共享的纯类型与纯函数集合：
 * - 定义流式问答协议（meta / facts / verdict / citation / delta / done / error）的数据结构；
 * - 维护阻断原因、下一步建议、事实字段、届次状态、名额状态的用户可读文案；
 * - 提供 Asia/Shanghai 时间格式化、事实值格式化与回答脚注拆分等展示规则。
 *
 * 边界：不包含任何网络请求与 Vue 响应式状态；业务错误码与接口字段以后端契约/OpenAPI 为准，
 * 前端不自行提交分类、用户 ID 等敏感字段。
 */

/** AI 助手入口场景：届次详情页或队伍详情页，用于选择快捷提问与请求上下文。 */
export type AiEntry = 'EDITION_DETAIL' | 'TEAM_DETAIL'

/** 流式问答请求体；conversation_id 用于延续后端会话，其余上下文可为空。 */
export interface AiChatRequestPayload {
  message: string
  conversation_id?: string | null
  edition_id?: number | string | null
  team_id?: number | string | null
  entry?: AiEntry
}

/** 流首帧 meta 事件：标识本次问答的追踪、会话、模型与意图等元信息。 */
export interface AiMeta {
  trace_id: string
  conversation_id: string
  message_id: number | string
  model: string
  prompt_version: string
  intent: string
  answer_mode: string
}

/** 单条已核验事实项；value 为后端返回的原始值，展示时由 formatFactValue 转换。 */
export interface AiFactItem {
  key: string
  value: unknown
  source: string
  as_of: string
}

/** facts 事件：一批事实项及其统一数据截止时间。 */
export interface AiFactsEvent {
  as_of: string
  items: AiFactItem[]
}

/**
 * 平台核验的报名资格结论。
 *
 * 结论由平台生成，AI 只负责解释；can_register 为 false 时 blocking_reasons 给出
 * 未满足条件的编码列表。
 */
export interface AiVerdict {
  can_register: boolean
  register_state: string
  headline: string
  blocking_reasons: string[]
  as_of: string
}

/** 回答引用的知识库片段；index 与正文中的 [n] 脚注对应。 */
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

/** 流式回答的增量文本分片。 */
export interface AiDeltaPayload {
  text: string
}

/** 回答生成后的守卫统计，用于观测事实/文档/状态机来源与丢弃情况。 */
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

/**
 * 流结束帧 done：给出结束原因、耗时与 token 统计，以及是否降级及降级原因。
 * degraded 为 true 时前端展示降级提示而非错误，并保留已核验信息。
 */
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

/** 流内 error 事件载荷；retryable 指示前端是否允许重试。 */
export interface AiErrorPayload {
  code: number
  message: string
  retryable: boolean
}

/** 流式问答事件回调集合，所有回调均可选；缺省事件会被忽略。 */
export interface AiStreamHandlers {
  onMeta?: (meta: AiMeta) => void
  onFacts?: (facts: AiFactsEvent) => void
  onVerdict?: (verdict: AiVerdict) => void
  onCitation?: (citation: AiCitation) => void
  onDelta?: (delta: AiDeltaPayload) => void
  onDone?: (done: AiDonePayload) => void
  onError?: (error: AiErrorPayload) => void
}

/**
 * 单轮问答的展示状态：
 * loading（已发出等待首帧）、streaming（已收到 meta）、ok（正常完成）、
 * degraded（降级完成）、refused（拒答）、error（失败）、ratelimited（限流）、auth（登录过期）。
 */
export type AiTurnStatus =
  | 'loading'
  | 'streaming'
  | 'ok'
  | 'degraded'
  | 'refused'
  | 'error'
  | 'ratelimited'
  | 'auth'

/** 一次问答轮次在前端的完整状态快照，供消息列表渲染与重试使用。 */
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

/** 报名资格阻断原因编码到中文标签的映射；未收录编码由 blockingReasonLabel 兜底。 */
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

/** 阻断原因编码到“下一步建议”文案的映射；部分编码（如 TEAM_NOT_FOUND）无建议项，由 nextStepLabel 兜底。 */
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

/** 事实项字段到中文标签的映射；不在该白名单中的事实项不会展示。 */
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

/**
 * 将阻断原因编码转换为中文标签。
 *
 * 未收录的编码统一回退为“未满足条件（以页面提示为准）”，避免把原始编码暴露给用户。
 */
export function blockingReasonLabel(code: string): string {
  // 优先取中文映射；未收录编码统一回退为通用提示，避免暴露原始枚举。
  return BLOCKING_REASON_LABELS[code] || '未满足条件（以页面提示为准）'
}

/**
 * 将阻断原因编码转换为下一步建议文案。
 *
 * 未收录或没有建议项的编码回退为“查看届次详情页或联系管理员”。
 */
export function nextStepLabel(code: string): string {
  // 优先取下一步建议映射；没有建议项或未收录编码时回退为通用引导。
  return NEXT_STEP_LABELS[code] || '查看届次详情页或联系管理员'
}

/** 届次状态编码到中文标签的映射，未收录状态由 formatFactValue 兜底。 */
const EDITION_STATUS_LABELS: Record<string, string> = {
  DRAFT: '筹备中',
  REGISTERING: '报名中',
  SUBMITTING: '作品提交中',
  REVIEWING: '评审中',
  PUBLISHING: '结果公示中',
  ARCHIVED: '已归档'
}

/** 学校名额状态编码到中文标签的映射。 */
const QUOTA_STATUS_LABELS: Record<string, string> = {
  LIMITED: '有限额',
  UNLIMITED: '不限名额',
  NO_VERIFIED_SCHOOL: '学校未完成认证',
  MANAGER: '管理员视图'
}

/** 判断字符串是否形如全大写下划线编码（如 TEAM_NOT_FOUND），用于隐藏未翻译的原始枚举。 */
function looksLikeCode(value: string): boolean {
  // 用正则判断是否由大写字母、数字、下划线组成，用来识别未翻译的原始枚举编码。
  return /^[A-Z][A-Z0-9_]*$/.test(value)
}

/**
 * 将后端降级原因编码转换为用户可读的降级提示。
 *
 * 区分解析失败、并发排队超时/队列已满、模型不可用/被守卫拒绝等情况；
 * 未知或空原因统一回退为“AI 暂时无法解释，以下为你展示已核验的信息。”。
 */
export function degradeNotice(reason: string | null): string {
  // 根据后端返回的降级原因编码选择对应的用户提示文案。
  switch (reason) {
    case 'PARSE_FAILED':
      // 模型输出解析失败：提示无法整理回答。
      return '规则助手暂时无法整理回答。'
    case 'CONCURRENCY_QUEUE_TIMEOUT':
      // 并发排队超时：提示当前提问人数较多，先展示已核验信息。
      return '当前提问人数较多，先为你展示已核验的规则信息。'
    case 'CONCURRENCY_QUEUE_FULL':
      // 并发队列已满：提示稍后再试。
      return '当前提问人数较多，请稍后再试。'
    case 'MODEL_DISABLED':
    case 'GUARD_REFUSED':
    case 'MODEL_UNAVAILABLE':
    default:
      // 模型关闭、被守卫拒绝、不可用或未知/空原因，统一兜底提示。
      return '规则助手暂时无法解释，以下为你展示已核验的信息。'
  }
}

/** 历史演示知识库的文件名到中文标题映射，兼容已经入库的英文标题。 */
const LEGACY_DOCUMENT_TITLES: Record<string, string> = {
  '01-registration-rules': '竞赛报名与审核规则',
  'registration-rules': '竞赛报名与审核规则',
  '02-team-and-eligibility': '队伍与参赛资格',
  'team-and-eligibility': '队伍与参赛资格',
  '03-work-and-review': '作品材料与评审规则',
  'work-and-review': '作品材料与评审规则'
}

/**
 * 将知识库文档标题转换成用户可读的中文名称。
 *
 * 新入库文档会直接使用 Markdown 一级标题；该函数同时兼容旧的英文文件名标题，
 * 未识别的技术型文件名统一显示为“平台规则”，避免把内部文件名暴露给用户。
 */
export function formatCitationTitle(value: string | null | undefined): string {
  const raw = String(value ?? '').trim()
  if (!raw) return '平台规则'
  const normalized = raw
    .split(/[\\/]/)
    .pop()
    ?.replace(/\.(md|txt)$/i, '')
    .toLowerCase() ?? ''
  if (LEGACY_DOCUMENT_TITLES[normalized]) {
    return LEGACY_DOCUMENT_TITLES[normalized]
  }
  if (/^\d+-[a-z0-9-]+$/i.test(raw) || /^[a-z0-9_-]+$/i.test(raw) || /\.(md|txt)$/i.test(raw)) {
    return '平台规则'
  }
  return raw
}

/**
 * 将引用片段的章节路径清理成简洁中文标题。
 *
 * 去掉 Markdown 标题井号和多余分隔符，但不改变实际章节文字。
 */
export function formatCitationSection(value: string | null | undefined): string {
  const raw = String(value ?? '').trim()
  if (!raw) return ''
  return raw
    .replace(/^#+\s*/, '')
    .replace(/\s*(?:>|\/)\s*/g, ' / ')
    .replace(/\s+/g, ' ')
    .trim()
}

/** 带时分的上海时区格式化器；hourCycle 固定 h23，避免出现“24:xx”。 */
const SHANGHAI_DATE_TIME = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric',
  hour: '2-digit',
  minute: '2-digit',
  hourCycle: 'h23'
})

/** 仅日期的上海时区格式化器。 */
const SHANGHAI_DATE = new Intl.DateTimeFormat('zh-CN', {
  timeZone: 'Asia/Shanghai',
  year: 'numeric',
  month: 'numeric',
  day: 'numeric'
})

/** 匹配以 ISO 日期（YYYY-MM-DD）开头的字符串，用于识别事实值中的时间字段。 */
const ISO_DATE_PATTERN = /^\d{4}-\d{2}-\d{2}(T|$)/

/** 将 Date 按 Asia/Shanghai 输出为“YYYY年M月D日 [HH:mm]”，月/日不补前导零。 */
function formatShanghai(date: Date, withTime: boolean): string {
  // 按是否需要时分选择格式化器，并拆出年/月/日/时/分各部分。
  const parts = (withTime ? SHANGHAI_DATE_TIME : SHANGHAI_DATE).formatToParts(date)
  // 小工具：从格式化结果中按类型取值，取不到时返回空串。
  const valueOf = (type: string): string => parts.find((part) => part.type === type)?.value ?? ''
  // 拼出“YYYY年M月D日”基础日期，月/日转数字去掉前导零。
  const base = `${valueOf('year')}年${Number(valueOf('month'))}月${Number(valueOf('day'))}日`
  // 需要时分时追加 HH:mm，否则只返回日期部分。
  return withTime ? `${base} ${valueOf('hour')}:${valueOf('minute')}` : base
}

/**
 * 统一按 Asia/Shanghai 输出用户可读时间，不使用 ISO T 格式，也不跟随浏览器本地时区。
 */
export function formatUserDate(value: string | null | undefined, withTime = true): string {
  // 空值不展示具体时间，统一显示“当前数据”。
  if (!value) return '当前数据'
  // 解析为 Date 对象，兼容带/不带时区偏移的日期字符串。
  const date = parseUserDate(value)
  // 非法日期无法格式化时，原样返回后端文本避免丢信息。
  if (Number.isNaN(date.getTime())) return value
  // 按 Asia/Shanghai 输出中文可读时间。
  return formatShanghai(date, withTime)
}

/**
 * 无时区偏移的日期时间先按 Asia/Shanghai 解析，避免浏览器先按本地时区解释再转换。
 */
function parseUserDate(value: string): Date {
  // 形如 YYYY-MM-DD HH:mm(:ss) 且无时区的字符串，补 +08:00 按上海时间解析。
  if (/^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}(:\d{2})?$/.test(value)) {
    return new Date(`${value.replace(' ', 'T')}+08:00`)
  }
  // 纯日期 YYYY-MM-DD 按上海时区当天零点解析。
  if (/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return new Date(`${value}T00:00:00+08:00`)
  }
  // 其他格式（已带时区或完整 ISO）交给原生 Date 解析。
  return new Date(value)
}

/** 格式化事实数据截止时间（as_of），始终带时分；空值回退为“当前数据”。 */
export function formatAsOf(value: string | null | undefined): string {
  // 事实截止时间始终带时分展示，空值由 formatUserDate 回退为“当前数据”。
  return formatUserDate(value, true)
}

/**
 * 将事实项的原始值转换为用户可读文本。
 *
 * 规则：
 * - 空值/空串统一显示“未配置”；
 * - materials / tracks 数组提取 material_name / track_name 后以顿号拼接，提取不到名称时
 *   回退为“N 项 / N 条”；
 * - my_school_quota 对象按 status 区分未认证/不限/管理员/限额（展示已用、上限、剩余）；
 * - edition_status 映射为中文状态；
 * - ISO 日期字符串按上海时区格式化，形似全大写编码的字符串不直接暴露，改为“以页面显示为准”；
 * - 其他数组/对象只展示数量或“已配置，具体以页面为准”，避免把原始结构直接渲染给用户。
 */
export function formatFactValue(key: string, value: unknown): string {
  // 空值、未定义或空串统一显示“未配置”。
  if (value === null || value === undefined || value === '') return '未配置'
  // 材料列表：需要从数组里提取每条材料的名称。
  if (key === 'materials' && Array.isArray(value)) {
    // 遍历数组，只有对象项才取 material_name，其他项返回空串。
    const names = value
      // 对每一项做安全取值：非对象或缺少名称时用空串占位。
      .map((item) => (item && typeof item === 'object' ? String((item as Record<string, unknown>).material_name ?? '') : ''))
      // 过滤掉取不到名称的空串。
      .filter(Boolean)
    // 有名称时用顿号拼接；一个名称都取不到时回退显示条目数。
    return names.length ? names.join('、') : `${value.length} 项`
  }
  // 赛道列表：与材料同理，需要提取每条赛道的名称。
  if (key === 'tracks' && Array.isArray(value)) {
    // 遍历数组，只有对象项才取 track_name，其他项返回空串。
    const names = value
      // 对每一项做安全取值：非对象或缺少名称时用空串占位。
      .map((item) => (item && typeof item === 'object' ? String((item as Record<string, unknown>).track_name ?? '') : ''))
      // 过滤掉取不到名称的空串。
      .filter(Boolean)
    // 有名称时用顿号拼接；取不到时回退显示条数。
    return names.length ? names.join('、') : `${value.length} 条`
  }
  // 本校名额对象：按 status 状态分支展示不同说明。
  if (key === 'my_school_quota' && value && typeof value === 'object') {
    // 把值当作键值对象处理，便于后续读取字段。
    const quota = value as Record<string, unknown>
    // 读取名额状态编码，缺失时归一为空串。
    const status = String(quota.status ?? '')
    // 学校未认证：直接说明原因。
    if (status === 'NO_VERIFIED_SCHOOL') return '学校未完成认证'
    // 不限名额：直接说明不占名额上限。
    if (status === 'UNLIMITED') return '不限名额'
    // 管理员视图：提示当前为管理员视角。
    if (status === 'MANAGER') return '管理员视图'
    // 有限额：展示已用/上限/剩余队伍数。
    if (status === 'LIMITED') {
      // 缺失的数值字段按 0 处理后再转成字符串拼接。
      return `已用 ${String(quota.used_teams ?? 0)}/${String(quota.max_teams ?? 0)}，剩余 ${String(quota.remaining_teams ?? 0)}`
    }
    // 其他未知状态：先查状态映射，查不到则提示以页面为准。
    return QUOTA_STATUS_LABELS[status] || '名额信息以页面为准'
  }
  // 届次状态：映射为中文状态，未收录状态提示以页面为准。
  if (key === 'edition_status' && typeof value === 'string') {
    return EDITION_STATUS_LABELS[value] || '状态以页面为准'
  }
  // 字符串值：区分 ISO 日期、原始编码与普通文本。
  if (typeof value === 'string') {
    // 形如 ISO 日期开头的字符串按上海时区格式化，含 T 才带时分。
    if (ISO_DATE_PATTERN.test(value)) {
      return formatUserDate(value, value.includes('T'))
    }
    // 形似全大写编码的原始枚举不直接展示，其他文本原样展示。
    return looksLikeCode(value) ? '以页面显示为准' : value
  }
  // 数字与布尔值直接转成字符串展示。
  if (typeof value === 'number' || typeof value === 'boolean') return String(value)
  // 其他数组只展示元素数量，不展开原始结构。
  if (Array.isArray(value)) return `${value.length} 项`
  // 剩余情况按普通对象处理，先断言成键值对象便于判空。
  const record = value as Record<string, unknown>
  // 非空对象统一提示已配置，具体内容引导用户以页面为准。
  if (typeof record === 'object' && record !== null) {
    return '已配置，具体以页面为准'
  }
  // 兜底分支：无法识别的类型提示以页面显示为准。
  return '以页面显示为准'
}

/** 回答正文拆分后的片段：普通文本或引用脚注。 */
export interface AiAnswerPart {
  type: 'text' | 'cite'
  text: string
  index?: number
}

/**
 * 将 AI 回答按 [n] 脚注标记拆分为文本片段与引用片段，供模板渲染可点击脚注。
 *
 * 仅识别方括号数字形式；连续或相邻脚注之间的空文本片段会被省略，
 * 返回片段按原文顺序排列，不改变原始文本内容。
 */
export function splitAnswerFootnotes(answer: string): AiAnswerPart[] {
  // 存放拆分后的文本与引用片段，保持原文顺序。
  const parts: AiAnswerPart[] = []
  // 全局匹配 [n] 形式的脚注标记，捕获其中的数字编号。
  const pattern = /\[(\d+)\]/g
  // 记录上一段文本结束位置，初始为字符串开头。
  let lastIndex = 0
  // 先执行一次匹配，拿到第一个脚注的位置。
  let match: RegExpExecArray | null = pattern.exec(answer)
  // 逐个处理匹配到的脚注，直到没有更多匹配。
  while (match) {
    // 脚注前还有普通文本时，先切出文本片段。
    if (match.index > lastIndex) {
      parts.push({ type: 'text', text: answer.slice(lastIndex, match.index) })
    }
    // 把脚注本身作为可点击引用片段，保留 [n] 原文并记录数字编号。
    parts.push({ type: 'cite', text: `[${match[1]}]`, index: Number(match[1]) })
    // 更新已处理位置到当前脚注末尾。
    lastIndex = match.index + match[0].length
    // 继续查找下一个脚注。
    match = pattern.exec(answer)
  }
  // 最后一个脚注之后还有剩余文本时，补上尾部文本片段。
  if (lastIndex < answer.length) {
    parts.push({ type: 'text', text: answer.slice(lastIndex) })
  }
  // 返回按原文顺序排列的片段列表。
  return parts
}
