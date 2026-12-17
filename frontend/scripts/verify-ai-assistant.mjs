import { spawn } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

/**
 * AI 规则助手真实浏览器验收（无后端依赖，CDP 网络拦截提供契约一致的 mock 响应）。
 *
 * 覆盖：届次详情入口、队伍详情入口、抽屉默认态、资格阻断/允许、普通规则回答、降级态，
 * 以及 375 / 768 / 1024 / 1280 四个宽度的截图与横向溢出检查。
 *
 * 用法：
 *   1. 在 frontend 下启动 dev server（关闭 adminRbac 本地 mock 以便拦截 /menus/current）：
 *      $env:VITE_USE_MOCK='false'; npm run dev -- --host 127.0.0.1 --port 5173
 *   2. node scripts/verify-ai-assistant.mjs
 */

const chromePath = process.env.CHROME_PATH
  || [
    'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe',
    'C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe',
    `${os.homedir()}\\AppData\\Local\\Google\\Chrome\\Application\\chrome.exe`,
    'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe',
    'C:\\Program Files\\Microsoft\\Edge\\Application\\msedge.exe',
  ].find((candidate) => fs.existsSync(candidate))
if (!chromePath) {
  throw new Error('未找到可用的 Chrome/Edge 浏览器，请设置 CHROME_PATH')
}
const origin = process.env.AI_AUDIT_ORIGIN || 'http://127.0.0.1:5173'
const evidenceRoot = path.resolve(process.env.AI_EVIDENCE_DIR || 'evidence/ai-assistant-v1')

fs.mkdirSync(evidenceRoot, { recursive: true })

const PERMISSIONS = [
  'contest:list',
  'team:list',
  'team:view',
  'team:create',
  'team:update',
  'team:registration:submit',
  'submission:create',
  'submission:list',
  'submission:view',
]

const PROFILE = {
  id: '1001',
  username: 'student_a',
  real_name: '学生甲',
  user_type: 'STUDENT',
  email: 'student_a@example.com',
  phone: null,
  school_id: '1001',
  school_name: '示例大学',
  student_no: '2026001',
  college: '计算机学院',
  major: '软件工程',
  grade: '2024',
  title: null,
  skill_tags: [],
  roles: ['STUDENT'],
  data_scopes: [],
  permissions: PERMISSIONS,
  status: 1,
  school_affiliation_status: 'VERIFIED',
}

const MENUS = [
  {
    id: '1',
    parent_id: null,
    menu_name: '首页',
    menu_type: 'MENU',
    path: '/',
    perms: null,
    sort_no: 1,
    visible: 1,
    status: 1,
    children: [],
  },
  {
    id: '2',
    parent_id: null,
    menu_name: '竞赛中心',
    menu_type: 'MENU',
    path: '/contests',
    perms: 'contest:list',
    sort_no: 2,
    visible: 1,
    status: 1,
    children: [],
  },
  {
    id: '3',
    parent_id: null,
    menu_name: '我的队伍',
    menu_type: 'MENU',
    path: '/teams',
    perms: 'team:list',
    sort_no: 3,
    visible: 1,
    status: 1,
    children: PERMISSIONS.filter((perm) => perm.startsWith('team:') || perm.startsWith('submission:')).map(
      (perm, index) => ({
        id: `31${index}`,
        parent_id: '3',
        menu_name: perm,
        menu_type: 'BUTTON',
        path: null,
        perms: perm,
        sort_no: index + 1,
        visible: 0,
        status: 1,
        children: [],
      }),
    ),
  },
]

const CONTEST = {
  id: '501',
  contest_name: '2026 全国大学生统计建模大赛',
  level: 'NATIONAL',
  organizer: '中国统计教育学会',
  intro: '面向全国高校学生的统计建模与数据分析竞赛。',
  version: 1,
  editions: ['12'],
  series_code: 'STAT-2026',
  category: 'STAT',
  category_name: '统计学类',
}

const EDITION = {
  id: '12',
  contest_id: '501',
  edition_name: '2027 赛季规则验收测试届次',
  year: 2027,
  status: 'REGISTERING',
  register_deadline: '2027-01-14T23:59:00',
  work_deadline: '2027-03-01T23:59:00',
  min_team_size: 2,
  max_team_size: 5,
  version: 1,
  team_size_mode: 'RANGE',
  max_teams_per_teacher: 5,
  review_start: '2027-03-05T09:00:00',
  publish_start: '2027-03-20T09:00:00',
  publish_end: '2027-03-30T18:00:00',
  registration_open: true,
  submission_open: false,
  read_only: false,
  owner_org_id: '9001',
  owner_org_name: '全国组委会',
  level: 'NATIONAL',
  school_id: null,
  province_code: null,
  visibility: 'PUBLIC',
  entry_mode: 'OPEN',
  cross_school_team_allowed: true,
  school_quotas: [],
}

const MILESTONES = [
  {
    id: '1',
    version: 1,
    node_type: 'REGISTER_END',
    node_name: '报名截止',
    start_time: '2027-01-01T00:00:00',
    end_time: '2027-01-14T23:59:00',
    enabled: true,
  },
  {
    id: '2',
    version: 1,
    node_type: 'WORK_END',
    node_name: '作品提交截止',
    start_time: '2027-02-01T00:00:00',
    end_time: '2027-03-01T23:59:00',
    enabled: true,
  },
]

const TRACKS = [
  {
    id: '41',
    edition_id: '12',
    track_name: '常规赛道',
    track_description: '默认赛道',
    topic_mode: 'NO_TOPIC',
    single_topic_title: null,
    single_topic_description: null,
    max_teams: null,
    occupied_count: 0,
    status: 1,
    is_default: true,
    visible: true,
    sort_order: 1,
    version: 1,
  },
]

const TEACHERS = {
  items: [
    {
      id: '2001',
      real_name: '王老师',
      school_id: '1001',
      school_name: '示例大学',
      college: '计算机学院',
      title: '副教授',
    },
  ],
  total: 1,
  page: 1,
  size: 20,
  has_more: false,
}

const SCHOOLS = {
  items: [
    {
      id: '1001',
      school_code: '1001',
      school_name: '示例大学',
      province_code: '510000',
      province_name: '四川省',
    },
  ],
  total: 1,
  page: 1,
  size: 100,
  has_more: false,
}

const TEAM = {
  id: '7',
  edition_id: '12',
  team_name: '数据建模小队',
  team_code: 'TM-2027-0007',
  leader_id: '1001',
  teacher_id: '2001',
  status: 'PENDING_ADMIN',
  member_count: 3,
  members: ['1', '2', '3'],
  version: 3,
  current_registration_id: '301',
  current_registration_version: 1,
  current_registration_status: 'PENDING_ADMIN',
  current_track_id: '41',
  current_track_name: '常规赛道',
  current_reject_stage: null,
  current_reject_reason: null,
  current_teacher_id: '2001',
  current_teacher_name: '王老师',
  current_teacher_application_status: 'ACCEPTED',
  can_register: true,
  register_state: 'OK',
  register_reason: null,
}

const TEAM_MEMBERS = [
  {
    member_id: '1',
    user_id: '1001',
    member_name: '学生甲',
    school_id: '1001',
    student_no: '2026001',
    is_leader: true,
    join_time: '2026-12-01T10:00:00',
    status: 'ACTIVE',
  },
  {
    member_id: '2',
    user_id: '1002',
    member_name: '学生乙',
    school_id: '1001',
    student_no: '2026002',
    is_leader: false,
    join_time: '2026-12-01T10:05:00',
    status: 'ACTIVE',
  },
  {
    member_id: '3',
    user_id: '1003',
    member_name: '学生丙',
    school_id: '1001',
    student_no: '2026003',
    is_leader: false,
    join_time: '2026-12-01T10:08:00',
    status: 'ACTIVE',
  },
]

const HEALTH = {
  enabled: true,
  model: 'Qwen2.5-7B-Instruct',
  embedding_model: 'bge-m3',
  knowledge_index: 'contest_kb_chunks_v1',
  knowledge_alias: 'kb_chunk_live',
  knowledge_available: true,
  prompt_version: 'ai-rules-v1',
}

const AS_OF = '2026-12-17T16:00:00+08:00'

const CITATION = {
  index: 1,
  chunk_id: 'd1#v2#1',
  doc_title: '全国大学生统计建模大赛报名管理办法',
  doc_version: 2,
  section_path: '第三章 报名组织 > 学校名额',
  page_no: 3,
  snippet: '各校可报名队伍数量以管理员设置的学校名额上限为准，名额用满后不再接受新的报名提交。',
  effective_from: '2026-09-01',
}

const GUARD_OK = {
  doc: 1,
  db: 2,
  transition: 1,
  dropped: 0,
  total_fact_segments: 4,
  refused: false,
  eligibility_covered: true,
  missing_fact_keys: [],
  conflict_dropped: 0,
}

function envelope(data, traceId = 'ai-audit-trace') {
  return JSON.stringify({ code: 0, message: 'ok', data, trace_id: traceId })
}

function sse(events) {
  return events
    .map(([event, data]) => `event: ${event}\ndata: ${JSON.stringify(data)}\n\n`)
    .join('')
}

function buildChatEvents(body) {
  const message = String(body?.message ?? '')
  const baseMeta = {
    trace_id: 'trace-ai-0001',
    conversation_id: 'conv-20261217-0001',
    message_id: 9001,
    model: 'Qwen2.5-7B-Instruct',
    prompt_version: 'ai-rules-v1',
    answer_mode: 'post_validated_stream',
  }
  const factsCommon = [
    { key: 'edition_name', value: '2027 赛季规则验收测试届次', source: 'DB', as_of: AS_OF },
    { key: 'register_deadline', value: '2027-01-14T23:59:00', source: 'DB', as_of: AS_OF },
    { key: 'min_team_size', value: 2, source: 'DB', as_of: AS_OF },
    { key: 'max_team_size', value: 5, source: 'DB', as_of: AS_OF },
    { key: 'max_teams_per_teacher', value: 5, source: 'DB', as_of: AS_OF },
  ]

  if (message.includes('能不能报')) {
    return sse([
      ['meta', { ...baseMeta, trace_id: 'trace-ai-block-0001', intent: 'ELIGIBILITY' }],
      ['facts', { as_of: AS_OF, items: factsCommon }],
      [
        'verdict',
        {
          canRegister: false,
          registerState: 'SCHOOL_QUOTA_FULL',
          headline: '当前不能报名：学校名额已满',
          blockingReasons: ['SCHOOL_QUOTA_FULL'],
          asOf: AS_OF,
        },
      ],
      ['citation', CITATION],
      ['delta', { text: '根据后端预检，你所在学校当前报名名额已满。' }],
      ['delta', { text: '学校名额用满后不再接受新的报名提交[1]。' }],
      ['delta', { text: '建议关注学校是否追加名额，或联系管理员确认。' }],
      [
        'done',
        {
          finish_reason: 'OK',
          tokens_in: 1520,
          tokens_out: 96,
          model_first_token_ms: 860,
          first_byte_ms: 912,
          total_ms: 1450,
          degraded: false,
          degrade_reason: null,
          guard: GUARD_OK,
        },
      ],
    ])
  }

  if (message.includes('还差什么')) {
    return sse([
      ['meta', { ...baseMeta, trace_id: 'trace-ai-allow-0001', intent: 'ELIGIBILITY' }],
      ['facts', { as_of: AS_OF, items: factsCommon }],
      [
        'verdict',
        {
          canRegister: true,
          registerState: 'OK',
          headline: '当前可以报名：报名条件已满足',
          blockingReasons: [],
          asOf: AS_OF,
        },
      ],
      ['citation', CITATION],
      ['delta', { text: '后端预检显示你所在队伍当前满足报名条件。' }],
      ['delta', { text: '请留意报名截止时间为 2027 年 1 月 14 日 23:59[1]。' }],
      [
        'done',
        {
          finish_reason: 'OK',
          tokens_in: 1488,
          tokens_out: 84,
          model_first_token_ms: 790,
          first_byte_ms: 838,
          total_ms: 1320,
          degraded: false,
          degrade_reason: null,
          guard: GUARD_OK,
        },
      ],
    ])
  }

  if (message.includes('降级')) {
    return sse([
      ['meta', { ...baseMeta, trace_id: 'trace-ai-degrade-0001', intent: 'TIME_SCHEDULE' }],
      ['facts', { as_of: AS_OF, items: factsCommon }],
      ['delta', { text: '本年度报名截止时间为 2027 年 1 月 14 日 23:59。' }],
      ['delta', { text: '每支队伍 2 至 5 人，指导教师最多指导 5 支队伍。' }],
      [
        'done',
        {
          finish_reason: 'DEGRADED',
          tokens_in: 0,
          tokens_out: 0,
          model_first_token_ms: 0,
          first_byte_ms: 286,
          total_ms: 318,
          degraded: true,
          degrade_reason: 'MODEL_UNAVAILABLE',
          guard: {
            doc: 0,
            db: 2,
            transition: 0,
            dropped: 0,
            total_fact_segments: 2,
            refused: false,
            eligibility_covered: false,
            missing_fact_keys: [],
            conflict_dropped: 0,
          },
        },
      ],
    ])
  }

  return sse([
    ['meta', { ...baseMeta, trace_id: 'trace-ai-rule-0001', intent: 'TIME_SCHEDULE' }],
    ['facts', { as_of: AS_OF, items: factsCommon }],
    ['citation', CITATION],
    ['delta', { text: '本届报名截止时间为 2027 年 1 月 14 日 23:59[1]。' }],
    ['delta', { text: '每支队伍 2 至 5 人，跨校组队允许。' }],
    [
      'done',
      {
        finish_reason: 'OK',
        tokens_in: 1360,
        tokens_out: 72,
        model_first_token_ms: 705,
        first_byte_ms: 748,
        total_ms: 1180,
        degraded: false,
        degrade_reason: null,
        guard: GUARD_OK,
      },
    ],
  ])
}

const apiRequestLog = []

async function handleApiRequest(request) {
  const url = new URL(request.url)
  const pathname = url.pathname
  const method = request.method
  apiRequestLog.push(`${method} ${pathname}`)

  const json = (data, status = 200) => ({
    status,
    contentType: 'application/json; charset=utf-8',
    body: data,
  })
  const text = (body, contentType = 'application/json; charset=utf-8', status = 200) => ({
    status,
    contentType,
    body,
  })

  if (pathname.endsWith('/auth/refresh') || pathname.endsWith('/auth/login')) {
    return json(
      envelope({
        access_token: 'mock-access-token',
        token_type: 'Bearer',
        expires_at: new Date(Date.now() + 3600_000).toISOString(),
        user: PROFILE,
        roles: PROFILE.roles,
        permissions: PROFILE.permissions,
      }),
    )
  }
  if (pathname.endsWith('/users/me')) {
    return json(envelope(PROFILE))
  }
  if (pathname.endsWith('/menus/current')) {
    return json(envelope(MENUS))
  }
  if (pathname.endsWith('/ai/health')) {
    return json(envelope(HEALTH))
  }
  if (pathname.endsWith('/ai/chat')) {
    let body = {}
    try {
      body = request.postData ? JSON.parse(request.postData) : {}
    } catch {
      body = {}
    }
    return text(buildChatEvents(body), 'text/event-stream; charset=utf-8')
  }
  if (/\/ai\/messages\/[^/]+\/feedback$/.test(pathname)) {
    const messageId = pathname.split('/')[4] || '9001'
    return json(envelope({ id: '1', message_id: messageId, rating: 'UP' }))
  }
  if (pathname.endsWith('/contests/501')) {
    return json(envelope(CONTEST))
  }
  if (pathname.endsWith('/editions/12')) {
    return json(envelope(EDITION))
  }
  if (pathname.endsWith('/editions/12/milestones')) {
    return json(envelope(MILESTONES))
  }
  if (pathname.endsWith('/editions/12/tracks')) {
    return json(envelope(TRACKS))
  }
  if (pathname.endsWith('/editions/12/available-teachers')) {
    return json(envelope(TEACHERS))
  }
  if (pathname.endsWith('/schools')) {
    return json(envelope(SCHOOLS))
  }
  if (pathname.endsWith('/teams/7')) {
    return json(envelope(TEAM))
  }
  if (pathname.endsWith('/teams/7/members')) {
    return json(envelope(TEAM_MEMBERS))
  }
  if (pathname.includes('/behavior/')) {
    return json(envelope(null))
  }
  return json(envelope(null))
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

async function launchBrowser(port) {
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'ai-assistant-audit-'))
  const chrome = spawn(
    chromePath,
    [
      '--headless=new',
      '--disable-gpu',
      '--hide-scrollbars',
      '--no-first-run',
      '--no-default-browser-check',
      `--remote-debugging-port=${port}`,
      `--user-data-dir=${userDataDir}`,
      'about:blank',
    ],
    { stdio: 'ignore' },
  )

  for (let attempt = 0; attempt < 80; attempt += 1) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/json/list`)
      const pages = await response.json()
      const page = pages.find((item) => item.type === 'page')
      if (page) return { chrome, page }
    } catch {
      // Chrome is starting.
    }
    await sleep(100)
  }
  chrome.kill()
  throw new Error('Chrome DevTools endpoint did not become ready')
}

const WIDTHS = [
  { name: '375', width: 375, height: 812, mobile: true },
  { name: '768', width: 768, height: 1100, mobile: false },
  { name: '1024', width: 1024, height: 1100, mobile: false },
  { name: '1280', width: 1280, height: 1100, mobile: false },
]

async function main() {
  const { chrome, page } = await launchBrowser(9560)
  const socket = new WebSocket(page.webSocketDebuggerUrl)
  const pending = new Map()
  const runtimeErrors = []
  const consoleErrors = []
  let nextId = 1

  await new Promise((resolve, reject) => {
    socket.addEventListener('open', resolve, { once: true })
    socket.addEventListener('error', reject, { once: true })
  })

  function send(method, params = {}) {
    const id = nextId
    nextId += 1
    socket.send(JSON.stringify({ id, method, params }))
    return new Promise((resolve, reject) => pending.set(id, { resolve, reject }))
  }

  async function fulfill(requestId, response) {
    await send('Fetch.fulfillRequest', {
      requestId,
      responseCode: response.status,
      responseHeaders: [
        { name: 'Content-Type', value: response.contentType },
        { name: 'Cache-Control', value: 'no-store' },
      ],
      body: Buffer.from(response.body, 'utf8').toString('base64'),
    })
  }

  socket.addEventListener('message', (event) => {
    const message = JSON.parse(event.data)
    if (message.id && pending.has(message.id)) {
      const { resolve, reject } = pending.get(message.id)
      pending.delete(message.id)
      if (message.error) reject(new Error(message.error.message))
      else resolve(message.result)
    }
    if (message.method === 'Runtime.exceptionThrown') {
      const details = message.params.exceptionDetails
      runtimeErrors.push({
        text: details.text,
        url: details.url ?? '',
        line: details.lineNumber ?? null,
        description: details.exception?.description ?? '',
      })
    }
    if (message.method === 'Runtime.consoleAPICalled' && message.params.type === 'error') {
      consoleErrors.push(
        message.params.args.map((arg) => arg.value ?? arg.description ?? '').join(' '),
      )
    }
    if (message.method === 'Fetch.requestPaused') {
      const { requestId, request } = message.params
      if (request.url.includes('/api/v1/')) {
        handleApiRequest(request)
          .then((response) => fulfill(requestId, response))
          .catch(async (error) => {
            runtimeErrors.push({ text: 'mock handler error', description: String(error) })
            try {
              await send('Fetch.failRequest', { requestId, errorReason: 'Failed' })
            } catch {
              // Ignore.
            }
          })
      } else {
        send('Fetch.continueRequest', { requestId }).catch(() => undefined)
      }
    }
  })

  async function evaluate(expression) {
    const result = await send('Runtime.evaluate', {
      expression,
      awaitPromise: true,
      returnByValue: true,
    })
    if (result.exceptionDetails) {
      throw new Error(
        result.exceptionDetails.exception?.description ||
          result.exceptionDetails.text ||
          'evaluate failed',
      )
    }
    return result.result.value
  }

  async function waitFor(expression, label, timeoutMs = 8000) {
    const startedAt = Date.now()
    while (Date.now() - startedAt < timeoutMs) {
      try {
        const value = await evaluate(expression)
        if (value) return value
      } catch {
        // Page may be navigating.
      }
      await sleep(80)
    }
    throw new Error(`Timed out waiting for: ${label}`)
  }

  async function setViewport(width) {
    await send('Emulation.setDeviceMetricsOverride', {
      width: width.width,
      height: width.height,
      deviceScaleFactor: 1,
      mobile: width.mobile,
    })
    await sleep(200)
  }

  const screenshots = []
  const layoutChecks = []
  const scenarioResults = []

  async function checkLayout(label) {
    const metrics = await evaluate(`(() => {
      const vw = window.innerWidth;
      const doc = document.documentElement;
      const body = document.body;
      const drawerRoot = document.querySelector('.ai-drawer-shell');
      const bodyEl = document.querySelector('.ai-drawer-body');
      const overflowElements = [];
      if (drawerRoot) {
        for (const el of drawerRoot.querySelectorAll('*')) {
          const style = getComputedStyle(el);
          if (style.display === 'none' || style.visibility === 'hidden') continue;
          const rect = el.getBoundingClientRect();
          if (rect.width > 0 && rect.height > 0 && rect.right > vw + 1) {
            overflowElements.push({
              tag: el.tagName,
              cls: String(el.className || '').slice(0, 80),
              right: Math.round(rect.right),
            });
          }
        }
      }
      let drawerRect = null;
      if (drawerRoot) {
        const rect = drawerRoot.getBoundingClientRect();
        drawerRect = { left: Math.round(rect.left), width: Math.round(rect.width) };
      }
      return {
        viewport: vw,
        docScrollWidth: doc.scrollWidth,
        bodyScrollWidth: body.scrollWidth,
        shellScrollWidth: drawerRoot ? drawerRoot.scrollWidth : null,
        shellClientWidth: drawerRoot ? drawerRoot.clientWidth : null,
        drawerBodyScrollWidth: bodyEl ? bodyEl.scrollWidth : null,
        drawerBodyClientWidth: bodyEl ? bodyEl.clientWidth : null,
        drawerRect,
        overflowElements: overflowElements.slice(0, 6),
      };
    })()`)
    const passed =
      metrics.docScrollWidth <= metrics.viewport + 1 &&
      metrics.bodyScrollWidth <= metrics.viewport + 1 &&
      (metrics.shellScrollWidth === null ||
        metrics.shellScrollWidth <= metrics.shellClientWidth + 1) &&
      (metrics.drawerBodyScrollWidth === null ||
        metrics.drawerBodyScrollWidth <= metrics.drawerBodyClientWidth + 1) &&
      metrics.overflowElements.length === 0
    const check = { label, passed, ...metrics }
    layoutChecks.push(check)
    return check
  }

  async function capture(name) {
    const { data } = await send('Page.captureScreenshot', {
      format: 'png',
      fromSurface: true,
      captureBeyondViewport: false,
    })
    const file = path.join(evidenceRoot, `${name}.png`)
    fs.writeFileSync(file, Buffer.from(data, 'base64'))
    screenshots.push(`${name}.png`)
  }

  async function openRoute(route) {
    const nonce = `${Date.now()}-${Math.random().toString(16).slice(2, 8)}`
    await send('Page.navigate', { url: `${origin}/?audit=${nonce}#${route}` })
    await waitFor(
      `(() => {
        const loading = document.querySelector('.el-loading-mask');
        if (loading && loading.offsetParent !== null) return false;
        return document.body.innerText.includes('2027 赛季规则验收测试届次') || document.body.innerText.includes('数据建模小队');
      })()`,
      `route ${route}`,
      10000,
    )
    await sleep(350)
  }

  async function clickButton(text) {
    const clicked = await evaluate(`(() => {
      const buttons = [...document.querySelectorAll('button')];
      const target = buttons.find((button) => button.textContent.trim() === ${JSON.stringify(text)});
      if (!target) return false;
      target.click();
      return true;
    })()`)
    if (!clicked) throw new Error(`Button not found: ${text}`)
  }

  async function clickQuick(question) {
    const clicked = await evaluate(`(() => {
      const chip = [...document.querySelectorAll('.ai-quick-chip')]
        .find((button) => button.textContent.trim() === ${JSON.stringify(question)});
      if (!chip) return false;
      chip.click();
      return true;
    })()`)
    if (!clicked) throw new Error(`Quick question not found: ${question}`)
  }

  async function typeQuestion(question) {
    const typed = await evaluate(`(() => {
      const textarea = document.querySelector('.ai-composer textarea');
      if (!textarea) return false;
      const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;
      setter.call(textarea, ${JSON.stringify(question)});
      textarea.dispatchEvent(new Event('input', { bubbles: true }));
      return true;
    })()`)
    if (!typed) throw new Error('Composer textarea not found')
    await sleep(80)
    const sent = await evaluate(`(() => {
      const button = [...document.querySelectorAll('.ai-composer button')]
        .find((item) => item.textContent.trim() === '发送');
      if (!button || button.disabled) return false;
      button.click();
      return true;
    })()`)
    if (!sent) throw new Error('Send button not found or disabled')
  }

  async function waitAssistantDone() {
    await waitFor(
      `(() => {
        const cards = [...document.querySelectorAll('.ai-assistant-card')];
        const last = cards[cards.length - 1];
        if (!last) return false;
        return !last.querySelector('.ai-loading')
          && !last.querySelector('.ai-cursor')
          && !!last.querySelector('.ai-answer')
          && !!last.querySelector('.ai-feedback');
      })()`,
      'assistant turn done',
      8000,
    )
    await sleep(250)
  }

  async function openDrawer(pageName, entryButton) {
    await clickButton(entryButton)
    // el-drawer 通过 transform 过渡滑入，等待其完全进入视口后再做布局检查，避免过渡中的
    // 中间帧被误判为横向溢出。
    await waitFor(
      `(() => {
        const shell = document.querySelector('.ai-drawer-shell');
        if (!shell) return false;
        const rect = shell.getBoundingClientRect();
        return rect.width > 0 && rect.left >= -1 && rect.right <= window.innerWidth + 1;
      })()`,
      `drawer open on ${pageName}`,
      10000,
    )
    await sleep(350)
  }

  try {
    await send('Page.enable')
    await send('Runtime.enable')
    await send('Fetch.enable', {
      patterns: [{ urlPattern: '*api/v1/*', requestStage: 'Request' }],
    })

    for (const width of WIDTHS) {
      await setViewport(width)
      const suffix = width.name

      // 1) 届次详情入口 + 抽屉默认态
      await openRoute('/contests/12')
      await waitFor(`!!document.querySelector('.edition-detail-page')`, 'edition detail page')
      await waitFor(
        `[...document.querySelectorAll('button')].some((button) => button.textContent.trim() === '问规则')`,
        'edition ask-rules button',
      )
      const entryOverflow = await checkLayout(`edition-entry-${suffix}`)
      if (!entryOverflow.passed) {
        throw new Error(`Horizontal overflow on edition-entry-${suffix}: ${JSON.stringify(entryOverflow)}`)
      }
      await capture(`edition-entry-${suffix}`)

      await openDrawer('edition', '问规则')
      await waitFor(`!!document.querySelector('.ai-welcome')`, 'drawer default welcome')
      const defaultOverflow = await checkLayout(`drawer-default-${suffix}`)
      if (!defaultOverflow.passed) {
        throw new Error(`Horizontal overflow on drawer-default-${suffix}: ${JSON.stringify(defaultOverflow)}`)
      }
      await capture(`drawer-default-${suffix}`)

      // 2) 资格阻断
      await clickQuick('我能不能报名？')
      await waitAssistantDone()
      const blocked = await evaluate(`(() => {
        const card = document.querySelector('.ai-verdict-card');
        return {
          blocked: !!card && card.classList.contains('is-blocked'),
          headline: card ? card.querySelector('.ai-verdict-head strong')?.textContent?.trim() : '',
          reason: card ? card.querySelector('.ai-verdict-reasons')?.innerText?.trim() : '',
          answer: document.querySelector('.ai-answer')?.innerText?.trim() ?? '',
        };
      })()`)
      if (!blocked.blocked || !blocked.headline.includes('当前不能报名') || !blocked.reason.includes('学校名额已满')) {
        throw new Error(`Blocked verdict render failed on ${suffix}: ${JSON.stringify(blocked)}`)
      }
      const blockedOverflow = await checkLayout(`eligibility-blocked-${suffix}`)
      if (!blockedOverflow.passed) {
        throw new Error(`Horizontal overflow on eligibility-blocked-${suffix}: ${JSON.stringify(blockedOverflow)}`)
      }
      await capture(`eligibility-blocked-${suffix}`)
      scenarioResults.push({ width: suffix, scenario: 'eligibility-blocked', passed: true, detail: blocked })

      // 3) 普通规则回答（含引用与事实卡）
      await openRoute('/contests/12')
      await openDrawer('edition', '问规则')
      await clickQuick('什么时候截止？')
      await waitAssistantDone()
      const rule = await evaluate(`(() => ({
        answer: document.querySelector('.ai-answer')?.innerText?.trim() ?? '',
        citationTitle: document.querySelector('.ai-citation-title')?.textContent?.trim() ?? '',
        citationCount: document.querySelectorAll('.ai-citation-card').length,
        factCount: document.querySelectorAll('.ai-fact-item').length,
      }))()`)
      if (!rule.answer.includes('2027 年 1 月 14 日 23:59') || rule.citationCount < 1 || rule.factCount < 1) {
        throw new Error(`Rule answer render failed on ${suffix}: ${JSON.stringify(rule)}`)
      }
      const ruleOverflow = await checkLayout(`rule-answer-${suffix}`)
      if (!ruleOverflow.passed) {
        throw new Error(`Horizontal overflow on rule-answer-${suffix}: ${JSON.stringify(ruleOverflow)}`)
      }
      await capture(`rule-answer-${suffix}`)
      scenarioResults.push({ width: suffix, scenario: 'rule-answer', passed: true, detail: rule })

      // 4) 队伍详情入口 + 资格允许
      await openRoute('/teams/7')
      await waitFor(`!!document.querySelector('.team-detail-page')`, 'team detail page')
      await waitFor(
        `[...document.querySelectorAll('button')].some((button) => button.textContent.trim() === '我的报名状态')`,
        'team ai entry button',
      )
      const teamEntryOverflow = await checkLayout(`team-entry-${suffix}`)
      if (!teamEntryOverflow.passed) {
        throw new Error(`Horizontal overflow on team-entry-${suffix}: ${JSON.stringify(teamEntryOverflow)}`)
      }
      await capture(`team-entry-${suffix}`)
      await openDrawer('team', '我的报名状态')
      await clickQuick('我们队还差什么？')
      await waitAssistantDone()
      const allowed = await evaluate(`(() => {
        const card = document.querySelector('.ai-verdict-card');
        return {
          allowed: !!card && card.classList.contains('is-allowed'),
          headline: card ? card.querySelector('.ai-verdict-head strong')?.textContent?.trim() : '',
          answer: document.querySelector('.ai-answer')?.innerText?.trim() ?? '',
        };
      })()`)
      if (!allowed.allowed || !allowed.headline.includes('当前可以报名')) {
        throw new Error(`Allowed verdict render failed on ${suffix}: ${JSON.stringify(allowed)}`)
      }
      const allowedOverflow = await checkLayout(`eligibility-allowed-${suffix}`)
      if (!allowedOverflow.passed) {
        throw new Error(`Horizontal overflow on eligibility-allowed-${suffix}: ${JSON.stringify(allowedOverflow)}`)
      }
      await capture(`eligibility-allowed-${suffix}`)
      scenarioResults.push({ width: suffix, scenario: 'eligibility-allowed', passed: true, detail: allowed })

      // 5) 降级态
      await openRoute('/teams/7')
      await openDrawer('team', '我的报名状态')
      await typeQuestion('降级态：我的报名状态怎么样？')
      await waitAssistantDone()
      const degraded = await evaluate(`(() => ({
        notice: document.querySelector('.ai-notice')?.textContent?.trim() ?? '',
        answer: document.querySelector('.ai-answer')?.innerText?.trim() ?? '',
        alert: document.querySelector('.ai-alert')?.innerText?.trim() ?? '',
      }))()`)
      if (!degraded.notice.includes('AI 解释暂不可用') || !degraded.answer.includes('2027 年 1 月 14 日 23:59') || degraded.alert) {
        throw new Error(`Degraded render failed on ${suffix}: ${JSON.stringify(degraded)}`)
      }
      const degradedOverflow = await checkLayout(`degraded-${suffix}`)
      if (!degradedOverflow.passed) {
        throw new Error(`Horizontal overflow on degraded-${suffix}: ${JSON.stringify(degradedOverflow)}`)
      }
      await capture(`degraded-${suffix}`)
      scenarioResults.push({ width: suffix, scenario: 'degraded', passed: true, detail: degraded })
    }

    if (runtimeErrors.length || consoleErrors.length) {
      throw new Error(
        `Runtime errors detected: ${JSON.stringify({ runtimeErrors, consoleErrors })}`,
      )
    }

    const report = {
      generated_at: new Date().toISOString(),
      origin,
      widths: WIDTHS.map((width) => width.name),
      scenarios: scenarioResults,
      layout_checks: layoutChecks,
      screenshots,
      runtime_errors: runtimeErrors,
      console_errors: consoleErrors,
      api_request_log: [...new Set(apiRequestLog)],
      passed: true,
    }
    fs.writeFileSync(path.join(evidenceRoot, 'report.json'), JSON.stringify(report, null, 2))
    console.log(`AI_ASSISTANT_ACCEPTANCE_PASS screenshots=${screenshots.length} checks=${layoutChecks.length}`)
  } finally {
    try {
      socket.close()
    } catch {
      // Ignore.
    }
    chrome.kill()
  }
}

main().catch((error) => {
  fs.writeFileSync(
    path.join(evidenceRoot, 'failure.json'),
    JSON.stringify(
      {
        generated_at: new Date().toISOString(),
        message: error?.message ?? String(error),
        stack: error?.stack ?? '',
        api_request_log: [...new Set(apiRequestLog)],
      },
      null,
      2,
    ),
  )
  console.error('AI_ASSISTANT_ACCEPTANCE_FAIL', error)
  process.exit(1)
})
