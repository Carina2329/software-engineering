import { spawn } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

const origin = process.env.UX_AUDIT_ORIGIN || 'http://127.0.0.1:5173'
const appBase = `${origin}/#`
const browserPath = process.env.UX_BROWSER_PATH
  || 'C:\\Program Files (x86)\\Microsoft\\Edge\\Application\\msedge.exe'
const evidenceRoot = path.resolve(
  process.env.UX_EVIDENCE_DIR || 'evidence/review-result-export',
)
const mockXlsx = Buffer.from([0x50, 0x4b, 0x03, 0x04, 0x6d, 0x6f, 0x63, 0x6b])

fs.mkdirSync(evidenceRoot, { recursive: true })

const checks = []
const failures = []

function check(name, condition, details = null) {
  const pass = Boolean(condition)
  checks.push({ name, pass, details })
  if (!pass) failures.push({ name, details })
}

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

function buildRankingItems() {
  const schools = ['四川演示学校', '成都演示学校', '西南演示学校']
  const memberGroups = [
    ['张三', '李四', '王五'],
    ['阿依古丽·买买提', '赵六', '钱七'],
    ['周明', '吴桐', '郑好'],
    ['孙悦', '陈晨', '林溪'],
  ]
  const scores = [
    '92.50', '90.25', '88.75', '87.00', '85.50', '84.25',
    '82.50', '81.00', '79.75', '78.50', '77.25', '76.00',
  ]
  return scores.map((score, index) => ({
    rank_no: index + 1,
    submission_id: String(9_700_001 + index),
    school_name: schools[index % schools.length],
    team_name: `${index + 1}队`,
    member_names: memberGroups[index % memberGroups.length],
    average_score: score,
  }))
}

const rankingItems = buildRankingItems()

function createBackend(options) {
  const permissions = options.permissions
  const profile = {
    id: 'u-ranking-admin',
    username: 'ranking_admin',
    real_name: '评审管理员',
    email: 'ranking@example.edu',
    user_type: 'ADMIN',
    roles: ['ADMIN'],
    data_scopes: ['ALL'],
    permissions,
    skill_tags: [],
  }

  const editions = {
    37: {
      id: '37',
      contest_id: '7',
      edition_name: '2026年四川省统计建模省赛',
      year: 2026,
      status: 'REVIEWING',
      publish_start: '2026-12-01T09:00:00+08:00',
      publish_start_raw: '2026-12-01T09:00:00+08:00',
    },
    38: {
      id: '38',
      contest_id: '7',
      edition_name: '尚未开放评审届次',
      year: 2026,
      status: 'PUBLISHING',
      publish_start: '2099-12-31T18:00:00+08:00',
      publish_start_raw: '2099-12-31T18:00:00+08:00',
    },
    39: {
      id: '39',
      contest_id: '7',
      edition_name: '2025年历史归档',
      year: 2025,
      status: 'ARCHIVED',
      publish_start: '2026-11-01T09:00:00+08:00',
      publish_start_raw: '2026-11-01T09:00:00+08:00',
    },
    40: {
      id: '40',
      contest_id: '7',
      edition_name: '无开放时间归档',
      year: 2024,
      status: 'ARCHIVED',
      publish_start: null,
      publish_start_raw: null,
    },
    41: {
      id: '41',
      contest_id: '7',
      edition_name: '未设置开放时间届次',
      year: 2026,
      status: 'REVIEWING',
      publish_start: null,
      publish_start_raw: null,
    },
  }

  function editionDetail(edition, omitPublishStart = false) {
    return {
      id: edition.id,
      contest_id: edition.contest_id,
      edition_name: edition.edition_name,
      year: edition.year,
      status: edition.status,
      register_deadline: '2026-10-01T18:00:00+08:00',
      work_deadline: '2026-11-01T18:00:00+08:00',
      min_team_size: 1,
      max_team_size: 5,
      version: 1,
      team_size_mode: 'RANGE',
      max_teams_per_teacher: 3,
      review_start: '2026-11-02T09:00:00+08:00',
      publish_start: omitPublishStart ? null : edition.publish_start,
      publish_end: '2027-01-01T18:00:00+08:00',
      registration_open: false,
      submission_open: false,
      read_only: edition.status === 'ARCHIVED',
      owner_org_id: '91',
      owner_org_name: '四川演示学校',
      level: 'PROVINCE',
      school_id: null,
      province_code: '510000',
      visibility: 'PROVINCE',
      entry_mode: 'OPEN',
      cross_school_team_allowed: false,
      school_quotas: [],
    }
  }

  function editionItem(edition) {
    return {
      id: edition.id,
      edition_name: edition.edition_name,
      year: edition.year,
      status: edition.status,
      owner_org_id: '91',
      owner_org_name: '四川演示学校',
      level: 'PROVINCE',
      school_id: null,
      province_code: '510000',
      visibility: 'PROVINCE',
    }
  }

  function envelope(data, code = 0, message = 'ok') {
    return JSON.stringify({
      code,
      message,
      data,
      trace_id: 'review-ranking-ui-verify',
    })
  }

  function jsonResponse(status, data, code = 0, message = 'ok') {
    return {
      status,
      headers: [{ name: 'Content-Type', value: 'application/json; charset=utf-8' }],
      body: envelope(data, code, message),
    }
  }

  const state = {
    rankingMode: 'ready',
    exportQueue: [],
    previewDelayMs: 0,
    exportDelayMs: 0,
    refreshCount: 0,
    requests: [],
    clearRequests() {
      this.requests.length = 0
    },
  }

  function handleRequest(url, method) {
    const parsed = new URL(url)
    const requestPath = parsed.pathname
    state.requests.push({
      method,
      path: requestPath,
      search: parsed.search,
    })

    if (requestPath === '/api/v1/auth/refresh') {
      state.refreshCount += 1
      return jsonResponse(200, {
        access_token: `verify-token-${state.refreshCount}`,
        token_type: 'Bearer',
        expires_at: new Date(Date.now() + 3_600_000).toISOString(),
        user: {
          id: profile.id,
          username: profile.username,
          real_name: profile.real_name,
        },
        roles: profile.roles,
        permissions: profile.permissions,
      })
    }
    if (requestPath === '/api/v1/users/me') {
      return jsonResponse(200, profile)
    }
    if (requestPath === '/api/v1/menus/current') {
      return jsonResponse(200, [{
        id: 'm-review',
        parent_id: null,
        menu_name: '作品与评审',
        menu_type: 'MENU',
        path: '/admin/reviews',
        perms: null,
        sort_no: 10,
        visible: 1,
        status: 1,
        children: permissions.map((permission, index) => ({
          id: `m-review-${index}`,
          parent_id: 'm-review',
          menu_name: permission,
          menu_type: 'BUTTON',
          path: null,
          perms: permission,
          sort_no: index + 1,
          visible: 0,
          status: 1,
          children: [],
        })),
      }])
    }
    if (requestPath === '/api/v1/contests') {
      return jsonResponse(200, {
        items: [{
          id: '7',
          contest_name: '四川省统计建模大赛',
          level: 'PROVINCE',
          organizer: '四川省统计学会',
          series_code: 'SICHUAN_STATS_2026',
          category: 'STATISTICS',
          category_name: '统计学',
        }],
        total: 1,
        page: 1,
        size: 100,
        has_more: false,
      })
    }
    if (requestPath === '/api/v1/contests/7') {
      return jsonResponse(200, {
        id: '7',
        contest_name: '四川省统计建模大赛',
        level: 'PROVINCE',
        organizer: '四川省统计学会',
        intro: '用于评审成绩排名页面验收',
        version: 1,
        editions: Object.keys(editions),
        series_code: 'SICHUAN_STATS_2026',
        category: 'STATISTICS',
        category_name: '统计学',
      })
    }
    if (requestPath === '/api/v1/contests/7/editions') {
      return jsonResponse(200, {
        items: Object.values(editions).map(editionItem),
        total: Object.keys(editions).length,
        page: 1,
        size: 100,
        has_more: false,
      })
    }
    const editionMatch = requestPath.match(/^\/api\/v1\/editions\/(\d+)$/)
    if (editionMatch) {
      const edition = editions[editionMatch[1]]
      if (!edition) return jsonResponse(404, null, 40404, '届次不存在')
      const omitPublishStart = edition.id === '38' && options.omitPublishStartFor38
      return jsonResponse(200, editionDetail(edition, omitPublishStart))
    }
    if (requestPath === '/api/v1/review-assignments') {
      return jsonResponse(200, {
        items: [],
        total: 0,
        page: 1,
        size: 100,
        has_more: false,
      })
    }
    const progressMatch = requestPath.match(/^\/api\/v1\/editions\/(\d+)\/review-progress$/)
    if (progressMatch) {
      const editionId = progressMatch[1]
      const items = editionId === '38'
        ? [{
            submission_id: 'submission-38',
            work_title: '未开放评审作品',
            effective_assignment_count: 2,
            submitted_count: 2,
            cancelled_count: 0,
            results_released: true,
            average_score: '88.00',
            assignment_results: null,
          }]
        : []
      return jsonResponse(200, {
        items,
        total: items.length,
        page: 1,
        size: 100,
        has_more: false,
      })
    }
    const rankingMatch = requestPath.match(
      /^\/api\/v1\/editions\/(\d+)\/review-ranking$/,
    )
    if (rankingMatch) {
      if (rankingMatch[1] !== '37') {
        return jsonResponse(404, null, 40404, '届次不存在')
      }
      if (state.rankingMode === 'unopened') {
        return jsonResponse(409, null, 20001, '评审成绩排名尚未开放')
      }
      if (state.rankingMode === 'data-error') {
        return jsonResponse(409, null, 20001, '已完成评审作品缺少提交时间')
      }
      if (state.rankingMode === 'empty') {
        return jsonResponse(200, {
          items: [],
          completed_count: 0,
          export_count: 0,
        })
      }
      const rawTopN = parsed.searchParams.get('top_n')
      let selected = rankingItems
      if (rawTopN !== null && rawTopN.trim() !== '') {
        const value = rawTopN.trim()
        if (!/^[1-9]\d*$/.test(value) || Number(value) > 2_147_483_647) {
          return jsonResponse(400, null, 10001, 'top_n 必须为正整数')
        }
        selected = rankingItems.slice(0, Math.min(Number(value), rankingItems.length))
      }
      const response = jsonResponse(200, {
        items: selected,
        completed_count: rankingItems.length,
        export_count: selected.length,
      })
      if (state.previewDelayMs > 0) {
        const delay = state.previewDelayMs
        return new Promise((resolve) => setTimeout(() => resolve(response), delay))
      }
      return response
    }
    const exportMatch = requestPath.match(
      /^\/api\/v1\/editions\/(\d+)\/review-ranking\/export$/,
    )
    if (exportMatch) {
      const behavior = state.exportQueue.shift() || 'success'
      if (behavior === 'unauthorized') {
        return jsonResponse(401, null, 30002, '令牌过期或已吊销')
      }
      if (behavior === 'json-error') {
        return jsonResponse(409, null, 20001, '已完成评审作品缺少提交时间')
      }
      const rawTopN = parsed.searchParams.get('top_n')
      const scope = rawTopN ? `前${rawTopN}` : '全部'
      const fileName = `2026年四川省统计建模省赛-评审成绩排名-${scope}.xlsx`
      const response = {
        status: 200,
        headers: [
          {
            name: 'Content-Type',
            value: 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet',
          },
          {
            name: 'Content-Disposition',
            value: `attachment; filename*=UTF-8''${encodeURIComponent(fileName)}`,
          },
          { name: 'Content-Length', value: String(mockXlsx.length) },
        ],
        body: mockXlsx,
      }
      if (state.exportDelayMs > 0) {
        const delay = state.exportDelayMs
        return new Promise((resolve) => setTimeout(() => resolve(response), delay))
      }
      return response
    }
    return jsonResponse(404, null, 40404, `未模拟的接口：${requestPath}`)
  }

  return { state, handleRequest }
}

async function openBrowser(backend, port, downloadPath) {
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'review-ranking-profile-'))
  const browser = spawn(browserPath, [
    '--headless=new',
    '--disable-gpu',
    '--hide-scrollbars',
    '--no-first-run',
    '--no-default-browser-check',
    `--remote-debugging-port=${port}`,
    `--user-data-dir=${userDataDir}`,
    'about:blank',
  ], { stdio: 'ignore' })

  let page = null
  for (let attempt = 0; attempt < 60; attempt += 1) {
    try {
      const response = await fetch(`http://127.0.0.1:${port}/json/list`)
      const pages = await response.json()
      page = pages.find((item) => item.type === 'page')
      if (page) break
    } catch {
      // Browser is starting.
    }
    await sleep(100)
  }
  if (!page) {
    browser.kill()
    throw new Error('Browser DevTools endpoint did not become ready')
  }

  const socket = new WebSocket(page.webSocketDebuggerUrl)
  const pending = new Map()
  const runtimeErrors = []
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

  socket.addEventListener('message', (event) => {
    const message = JSON.parse(event.data)
    if (message.id && pending.has(message.id)) {
      const { resolve, reject } = pending.get(message.id)
      pending.delete(message.id)
      if (message.error) reject(new Error(message.error.message))
      else resolve(message.result)
      return
    }
    if (message.method === 'Runtime.exceptionThrown') {
      runtimeErrors.push(
        message.params.exceptionDetails?.exception?.description
        || message.params.exceptionDetails?.text
        || 'unknown runtime exception',
      )
    }
    if (message.method === 'Fetch.requestPaused') {
      void handlePaused(message.params)
    }
  })

  async function handlePaused(params) {
    try {
      const response = await backend.handleRequest(
        params.request.url,
        params.request.method,
      )
      const body = Buffer.isBuffer(response.body)
        ? response.body
        : Buffer.from(response.body, 'utf8')
      await send('Fetch.fulfillRequest', {
        requestId: params.requestId,
        responseCode: response.status,
        responseHeaders: response.headers,
        body: body.toString('base64'),
      })
    } catch (error) {
      await send('Fetch.continueRequest', { requestId: params.requestId })
        .catch(() => undefined)
      runtimeErrors.push(`mock handler failed: ${String(error)}`)
    }
  }

  async function evaluate(expression) {
    const result = await send('Runtime.evaluate', {
      expression,
      returnByValue: true,
      awaitPromise: true,
    })
    if (result.exceptionDetails) {
      throw new Error(result.exceptionDetails.text)
    }
    return result.result.value
  }

  async function waitFor(expression, timeout = 15_000) {
    const started = Date.now()
    while (Date.now() - started < timeout) {
      try {
        if (await evaluate(expression)) return true
      } catch {
        // The page may be navigating.
      }
      await sleep(100)
    }
    throw new Error(`Timed out waiting for: ${expression}`)
  }

  async function setViewport(width, height = 900) {
    await send('Emulation.setDeviceMetricsOverride', {
      width,
      height,
      deviceScaleFactor: 1,
      mobile: width <= 720,
    })
  }

  async function navigate(url, readyExpression) {
    await send('Page.navigate', { url })
    await waitFor(readyExpression)
    await sleep(250)
  }

  async function screenshot(filePath) {
    const result = await send('Page.captureScreenshot', {
      format: 'png',
      captureBeyondViewport: false,
    })
    fs.writeFileSync(filePath, Buffer.from(result.data, 'base64'))
  }

  async function close() {
    try {
      socket.close()
    } catch {
      // Ignore socket close failures.
    }
    browser.kill()
    await sleep(150)
    try {
      fs.rmSync(userDataDir, { recursive: true, force: true })
    } catch {
      // Temp profile cleanup is best effort.
    }
  }

  await send('Page.enable')
  await send('Runtime.enable')
  await send('Fetch.enable', {
    patterns: [{ urlPattern: '*api/v1/*', requestStage: 'Request' }],
  })
  try {
    await send('Page.setDownloadBehavior', {
      behavior: 'allow',
      downloadPath,
    })
  } catch {
    await send('Browser.setDownloadBehavior', {
      behavior: 'allow',
      downloadPath,
      eventsEnabled: true,
    })
  }

  return {
    send,
    evaluate,
    waitFor,
    setViewport,
    navigate,
    screenshot,
    close,
    runtimeErrors,
  }
}

const metricsExpression = `(() => {
  const isVisible = (element) => {
    if (!element) return false
    const rect = element.getBoundingClientRect()
    return rect.width > 0 && rect.height > 0
  }
  const compactText = (selector) =>
    document.querySelector(selector)?.textContent?.replace(/\\s+/g, ' ').trim() ?? ''
  const buttons = Array.from(document.querySelectorAll('button')).filter(isVisible)
  const clippedButtons = buttons.flatMap((button) => {
    const buttonRect = button.getBoundingClientRect()
    const range = document.createRange()
    range.selectNodeContents(button)
    const clipped = Array.from(range.getClientRects()).some((rect) => (
      rect.left < buttonRect.left - 1
      || rect.right > buttonRect.right + 1
      || rect.top < buttonRect.top - 1
      || rect.bottom > buttonRect.bottom + 1
    ))
    return clipped
      ? [{ text: button.textContent.trim(), className: button.className }]
      : []
  })
  const shortButtons = buttons
    .filter((button) => button.getBoundingClientRect().height < 44)
    .map((button) => ({
      text: button.textContent.trim(),
      height: button.getBoundingClientRect().height,
    }))
  const maskedOverflow = Array.from(document.querySelectorAll('*'))
    .filter((element) => {
      if (
        element === document.documentElement
        || element === document.body
        || element.classList.contains('el-table__header-wrapper')
        || element.classList.contains('el-table__body-wrapper')
        || element.classList.contains('el-scrollbar__wrap')
        || element.classList.contains('el-select__selected-item')
      ) {
        return false
      }
      return getComputedStyle(element).overflowX === 'hidden'
        && element.scrollWidth > element.clientWidth + 1
    })
    .map((element) => ({
      tag: element.tagName,
      className: element.className,
      clientWidth: element.clientWidth,
      scrollWidth: element.scrollWidth,
    }))
  const panel = document.querySelector('.review-ranking-panel')
  const panelText = panel?.innerText ?? ''
  const surface = document.querySelector('.review-workspace-surface')
  const panelRect = panel?.getBoundingClientRect()
  const surfaceRect = surface?.getBoundingClientRect()
  const tabItems = Array.from(document.querySelectorAll('.review-workspace-tabs__item'))
  const tableWrap = document.querySelector('.desktop-ranking-table')
  const tableVisible = tableWrap ? getComputedStyle(tableWrap).display !== 'none' : false
  const cards = Array.from(document.querySelectorAll('.ranking-card')).filter(isVisible)
  const tableRows = Array.from(
    document.querySelectorAll('.ranking-table .el-table__body-wrapper tbody tr'),
  ).map((row) => Array.from(row.querySelectorAll('td .cell'))
    .map((cell) => cell.textContent.replace(/\\s+/g, ' ').trim()))
  const tableHeaders = Array.from(
    document.querySelectorAll('.ranking-table .el-table__header-wrapper th .cell'),
  ).map((cell) => cell.textContent.trim())
  const exportButton = Array.from(
    document.querySelectorAll('.ranking-actions button'),
  ).find(isVisible)
  const summaryBand = document.querySelector('.review-summary-band')
  const taskOnly = document.querySelector('.task-only-notice')
  const cardRows = cards.map((card) => ({
    rank: card.querySelector('.ranking-card__rank')?.textContent.trim() ?? '',
    score: card.querySelector('.ranking-card__score')?.textContent.trim() ?? '',
    team: card.querySelector('h3')?.textContent.trim() ?? '',
    school: card.querySelector('.ranking-card__school')?.textContent.trim() ?? '',
    members: card.querySelector('.ranking-card__members')?.textContent.trim() ?? '',
  }))
  return {
    role: compactText('.workspace-user__role'),
    nav: Array.from(document.querySelectorAll('.workspace-nav__item'))
      .map((item) => item.textContent.trim()),
    tabLabels: tabItems.map((item) => item.textContent.trim()),
    activeTab: tabItems.find((item) => item.classList.contains('is-active'))?.textContent.trim() ?? '',
    summaryBandVisible: isVisible(summaryBand),
    taskOnlyNoticeVisible: isVisible(taskOnly),
    panelCount: document.querySelectorAll('.review-ranking-panel').length,
    panelText,
    panelFitsSurface: Boolean(
      panelRect && surfaceRect
      && panelRect.left >= surfaceRect.left - 1
      && panelRect.right <= surfaceRect.right + 1
    ),
    pageOverflow: document.documentElement.scrollWidth > window.innerWidth,
    shortButtons,
    clippedButtons,
    maskedOverflow,
    tableVisible,
    cardsVisible: cards.length > 0,
    tableOverflow: tableVisible
      ? Boolean(tableWrap && tableWrap.scrollWidth > tableWrap.clientWidth + 1)
      : false,
    tableHeaders,
    tableRows,
    cardRows,
    rankingStats: Array.from(document.querySelectorAll('.ranking-stat'))
      .map((item) => Array.from(item.children)
        .map((child) => child.textContent.trim())
        .join(' ')),
    exportDisabled: exportButton?.disabled === true,
    exportError: compactText('.export-error'),
    scopeError: compactText('.scope-error'),
    scopeNote: compactText('.scope-note'),
    stateTitle: compactText(
      '.ranking-state .el-result__title, .ranking-state .el-empty__description, .ranking-content .el-empty__description',
    ),
    stateDescription: compactText('.ranking-state .el-result__subtitle'),
    forbiddenCopy: [
      'top_n', 'export_count', 'average_score', 'EP-120', 'EP-121',
      '导出批次', '系统内部错误', '队长',
    ].filter((word) => panelText.includes(word)),
    runtimeTitle: document.title,
  }
})()`

function waitForDownloadFile(downloadPath) {
  return new Promise((resolve) => {
    const started = Date.now()
    const timer = setInterval(() => {
      const files = fs.existsSync(downloadPath)
        ? fs.readdirSync(downloadPath).filter((name) => (
          name.endsWith('.xlsx') && !name.endsWith('.crdownload')
        ))
        : []
      if (files.length > 0 || Date.now() - started > 12_000) {
        clearInterval(timer)
        resolve(files[0] ?? null)
      }
    }, 100)
  })
}

function clearDownloadDirectory(downloadPath) {
  fs.rmSync(downloadPath, { recursive: true, force: true })
  fs.mkdirSync(downloadPath, { recursive: true })
}

async function verifyRankingOnly(port, downloadPath) {
  const backend = createBackend({
    permissions: ['review:result:view'],
  })
  const session = await openBrowser(backend, port, downloadPath)
  try {
    await session.setViewport(1280, 900)
    await session.navigate(
      `${appBase}/admin/reviews?list=1`,
      "document.querySelectorAll('.edition-work-card').length >= 3",
    )
    const list = await session.evaluate(`(() => ({
      nav: Array.from(document.querySelectorAll('.workspace-nav__item'))
        .map((item) => item.textContent.trim()),
      subtitle: document.querySelector('.page-header__subtitle')?.textContent?.trim() ?? '',
      visibleStats: Array.from(document.querySelectorAll('.edition-work-card__stats'))
        .filter((item) => {
          const rect = item.getBoundingClientRect()
          return rect.width > 0 && rect.height > 0
        })
        .map((item) => item.textContent.replace(/\\s+/g, ' ').trim()),
      cards: Array.from(document.querySelectorAll('.edition-work-card')).map((card) => ({
        title: card.querySelector('h3')?.textContent.trim() ?? '',
        button: card.querySelector('button')?.textContent.trim() ?? '',
      })),
    }))()`)
    const earlyRankingRequests = backend.state.requests.filter((request) => (
      request.path.includes('/review-ranking')
    ))
    const byTitle = new Map(list.cards.map((card) => [card.title, card]))

    check('仅有成绩查看权限时显示作品与评审入口', list.nav.includes('作品与评审'), list.nav)
    check(
      '仅有成绩查看权限且无评审行数据时仍保留评审中届次',
      byTitle.has('2026年四川省统计建模省赛'),
      list.cards,
    )
    check(
      '开放后的评审中届次动作是查看成绩排名',
      byTitle.get('2026年四川省统计建模省赛')?.button === '查看成绩排名',
      byTitle.get('2026年四川省统计建模省赛'),
    )
    check(
      '有 publish_start 的归档届次进入列表且动作是查看成绩排名',
      byTitle.get('2025年历史归档')?.button === '查看成绩排名',
      byTitle.get('2025年历史归档'),
    )
    check(
      '无 publish_start 的归档届次不进入列表',
      !byTitle.has('无开放时间归档'),
      [...byTitle.keys()],
    )
    const listTitles = list.cards.map((card) => card.title)
    check(
      '无待办的归档届次排在当前评审工作之后',
      listTitles.indexOf('2025年历史归档') > listTitles.indexOf('2026年四川省统计建模省赛'),
      listTitles,
    )
    check(
      '工作列表加载阶段不提前请求 EP-120',
      earlyRankingRequests.length === 0,
      earlyRankingRequests,
    )
    check(
      '仅有排名权限时工作列表不显示全 0 评审统计',
      list.visibleStats.length === 0,
      list.visibleStats,
    )
    check(
      '工作列表页头副标题覆盖评审运行、成绩排名与归档届次',
      list.subtitle.includes('评审运行')
        && list.subtitle.includes('成绩排名')
        && list.subtitle.includes('归档'),
      list.subtitle,
    )
    await session.navigate(
      `${appBase}/admin/reviews?edition_id=37&tab=ranking`,
      "document.querySelectorAll('.ranking-table .el-table__row').length === 12",
    )
    const workspaceMetrics = await session.evaluate(metricsExpression)
    check(
      '仅有成绩查看权限的用户可直接进入成绩排名页签',
      JSON.stringify(workspaceMetrics.tabLabels) === JSON.stringify(['成绩排名'])
        && workspaceMetrics.activeTab === '成绩排名'
        && workspaceMetrics.panelCount === 1,
      {
        tabLabels: workspaceMetrics.tabLabels,
        activeTab: workspaceMetrics.activeTab,
        panelCount: workspaceMetrics.panelCount,
      },
    )
    check(
      '仅有成绩查看权限时排名页仍隐藏准备摘要与任务提示',
      !workspaceMetrics.summaryBandVisible && !workspaceMetrics.taskOnlyNoticeVisible,
      {
        summaryBandVisible: workspaceMetrics.summaryBandVisible,
        taskOnlyNoticeVisible: workspaceMetrics.taskOnlyNoticeVisible,
      },
    )
    check(
      '仅有成绩查看权限进入排名页时无页面溢出',
      !workspaceMetrics.pageOverflow,
      workspaceMetrics.pageOverflow,
    )
    return {
      scenario: 'ranking_only',
      list,
      earlyRankingRequests,
      workspace: {
        tabLabels: workspaceMetrics.tabLabels,
        activeTab: workspaceMetrics.activeTab,
        panelCount: workspaceMetrics.panelCount,
      },
    }
  } finally {
    await session.close()
  }
}

async function verifyFullAdmin(port, downloadPath) {
  const backend = createBackend({
    permissions: [
      'review:result:view',
      'review:progress:view',
      'review:assignment:list',
    ],
  })
  const session = await openBrowser(backend, port, downloadPath)
  const mainUrl = `${appBase}/admin/reviews?edition_id=37&tab=ranking`
  const screenshots = []
  try {
    await session.setViewport(1280, 900)
    await session.navigate(
      `${appBase}/admin/reviews?list=1`,
      "document.querySelectorAll('.edition-work-card').length >= 3",
    )
    const listOverview = await session.evaluate(`(() => ({
      cards: Array.from(document.querySelectorAll('.edition-work-card')).map((card) => ({
        title: card.querySelector('h3')?.textContent.trim() ?? '',
        button: card.querySelector('button')?.textContent.trim() ?? '',
      })),
      statsCardCount: Array.from(document.querySelectorAll('.edition-work-card__stats'))
        .filter((item) => item.getBoundingClientRect().height > 0)
        .length,
    }))()`)
    const listCards = listOverview.cards
    const listByTitle = new Map(listCards.map((card) => [card.title, card]))
    check(
      '具备评委分配或评审进度权限时工作列表保留评审统计',
      listOverview.statsCardCount === listCards.length,
      listOverview,
    )
    check(
      '未到 publish_start 时仍返回现有评审进度动作',
      ['查看结果', '查看评审进度'].includes(
        listByTitle.get('尚未开放评审届次')?.button,
      ),
      listByTitle.get('尚未开放评审届次'),
    )
    check(
      '已开放届次在完整权限下列表动作仍为查看成绩排名',
      listByTitle.get('2026年四川省统计建模省赛')?.button === '查看成绩排名',
      listByTitle.get('2026年四川省统计建模省赛'),
    )

    for (const width of [1280, 1024, 768, 375]) {
      backend.state.rankingMode = 'ready'
      backend.state.exportQueue = []
      await session.setViewport(width, 900)
      const ready = width > 900
        ? "document.querySelectorAll('.ranking-table .el-table__row').length === 12"
        : "document.querySelectorAll('.ranking-card').length === 12"
      await session.navigate(mainUrl, ready)
      const filePath = path.join(evidenceRoot, `review-ranking-${width}.png`)
      await session.screenshot(filePath)
      screenshots.push(path.basename(filePath))
      const metrics = await session.evaluate(metricsExpression)
      check(
        `${width}px 显示三个工作区页签并激活成绩排名`,
        JSON.stringify(metrics.tabLabels) === JSON.stringify(['评委分配', '评审进度', '成绩排名'])
          && metrics.activeTab === '成绩排名',
        { tabLabels: metrics.tabLabels, activeTab: metrics.activeTab },
      )
      check(
        `${width}px 成绩排名页签隐藏准备摘要和任务提示`,
        !metrics.summaryBandVisible && !metrics.taskOnlyNoticeVisible,
        {
          summaryBandVisible: metrics.summaryBandVisible,
          taskOnlyNoticeVisible: metrics.taskOnlyNoticeVisible,
        },
      )
      check(`${width}px 无页面级横向溢出`, !metrics.pageOverflow, metrics.pageOverflow)
      check(
        `${width}px 无按钮裁切或短于 44px`,
        metrics.clippedButtons.length === 0 && metrics.shortButtons.length === 0,
        {
          clippedButtons: metrics.clippedButtons,
          shortButtons: metrics.shortButtons,
        },
      )
      check(
        `${width}px 无隐藏溢出掩盖裁切`,
        metrics.maskedOverflow.length === 0,
        metrics.maskedOverflow,
      )
      check(
        `${width}px 排名面板完整位于白色工作区内`,
        metrics.panelFitsSurface && metrics.panelCount === 1,
        {
          panelFitsSurface: metrics.panelFitsSurface,
          panelCount: metrics.panelCount,
        },
      )
      check(
        `${width}px 表格与移动端卡片按断点切换`,
        width > 900
          ? metrics.tableVisible && !metrics.cardsVisible
          : !metrics.tableVisible && metrics.cardsVisible,
        { tableVisible: metrics.tableVisible, cardsVisible: metrics.cardsVisible },
      )
      check(
        `${width}px 固定五列且表格无内部横向溢出`,
        JSON.stringify(metrics.tableHeaders)
          === JSON.stringify(['序号', '学校', '队伍名称', '参赛成员', '最终平均分'])
          && !metrics.tableOverflow,
        { headers: metrics.tableHeaders, tableOverflow: metrics.tableOverflow },
      )
      check(
        `${width}px 页面不展示接口字段名或禁用内容`,
        metrics.forbiddenCopy.length === 0,
        metrics.forbiddenCopy,
      )
      check(
        `${width}px 摘要与首条数据符合接口结果`,
        metrics.rankingStats.join('|').includes('已完成评审 12 队')
          && metrics.rankingStats.join('|').includes('本次导出 12 队')
          && metrics.tableRows[0]?.[0] === '1'
          && metrics.tableRows[0]?.[2] === '1队'
          && metrics.tableRows[0]?.[3] === '张三、李四、王五'
          && metrics.tableRows[0]?.[4] === '92.50',
        {
          stats: metrics.rankingStats,
          firstRow: metrics.tableRows[0],
          firstCard: metrics.cardRows[0],
        },
      )
    }

    await session.setViewport(1280, 900)
    backend.state.rankingMode = 'ready'
    backend.state.exportQueue = []
    backend.state.clearRequests()
    clearDownloadDirectory(downloadPath)
    await session.navigate(
      `${appBase}/admin/reviews?list=1`,
      "document.querySelectorAll('.edition-work-card').length >= 3",
    )
    await session.navigate(mainUrl, "document.querySelectorAll('.ranking-table .el-table__row').length === 12")
    const initialRankingRequest = backend.state.requests.find((request) => (
      request.path.endsWith('/review-ranking')
    ))
    check(
      '默认导出全部时 EP-120 请求省略 top_n',
      Boolean(initialRankingRequest) && initialRankingRequest.search === '',
      initialRankingRequest,
    )

    await session.evaluate(`(() => {
      const radios = Array.from(document.querySelectorAll('.ranking-scope .el-radio'))
      const target = radios.find((item) => item.textContent.includes('仅前'))
      target?.click()
      return Boolean(target)
    })()`)
    await session.waitFor("Boolean(document.querySelector('.scope-number-input input'))")
    const invalidEmpty = await session.evaluate(`(() => ({
      error: document.querySelector('.scope-error')?.textContent.trim() ?? '',
      disabled: document.querySelector('.ranking-actions button')?.disabled === true,
    }))()`)
    check(
      '选择仅前 N 队但未填写时明确提示并禁用导出',
      invalidEmpty.error === '请输入正整数。' && invalidEmpty.disabled,
      invalidEmpty,
    )

    async function setTopN(value) {
      await session.evaluate(`(() => {
        const input = document.querySelector('.scope-number-input input')
        if (!input) return false
        const setter = Object.getOwnPropertyDescriptor(
          HTMLInputElement.prototype,
          'value',
        )?.set
        setter?.call(input, ${JSON.stringify(value)})
        input.dispatchEvent(new Event('input', { bubbles: true }))
        input.dispatchEvent(new Event('change', { bubbles: true }))
        return true
      })()`)
    }

    backend.state.previewDelayMs = 600
    await setTopN('10')
    await session.waitFor("document.querySelector('.ranking-actions button')?.disabled === true")
    const pendingPreview = await session.evaluate(`(() => ({
      disabled: document.querySelector('.ranking-actions button')?.disabled === true,
      loadingMask: Boolean(document.querySelector('.ranking-content .el-loading-mask')),
    }))()`)
    check(
      '新的 EP-120 预览完成前禁用导出',
      pendingPreview.disabled && pendingPreview.loadingMask,
      pendingPreview,
    )
    await session.waitFor(`(
      document.querySelectorAll('.ranking-table .el-table__row').length === 10
      && document.querySelector('.ranking-actions button')?.disabled === false
    )`)
    backend.state.previewDelayMs = 0
    const topTenRequest = [...backend.state.requests]
      .reverse()
      .find((request) => request.path.endsWith('/review-ranking'))
    check(
      '输入 10 后重新请求 EP-120 并传入 top_n=10',
      Boolean(topTenRequest) && topTenRequest.search === '?top_n=10',
      topTenRequest,
    )

    await setTopN('99')
    await session.waitFor(`(
      document.querySelectorAll('.ranking-table .el-table__row').length === 12
      && (document.querySelector('.scope-note')?.textContent ?? '').includes('当前只有 12 队')
    )`)
    const overLimit = await session.evaluate(metricsExpression)
    check(
      '输入大于总队伍数时展示将导出全部且不禁用导出',
      overLimit.scopeNote === '当前只有 12 队，将导出全部 12 队。'
        && !overLimit.exportDisabled,
      { scopeNote: overLimit.scopeNote, exportDisabled: overLimit.exportDisabled },
    )

    backend.state.clearRequests()
    await setTopN('0')
    await session.waitFor("document.querySelector('.scope-error')?.textContent.trim() === '请输入正整数。'")
    const zeroInput = await session.evaluate(`(() => ({
      disabled: document.querySelector('.ranking-actions button')?.disabled === true,
      rankingRequests: ${JSON.stringify(null)},
    }))()`)
    const zeroRankingRequests = backend.state.requests.filter((request) => (
      request.path.endsWith('/review-ranking')
    ))
    check(
      'top_n=0 展示校验错误、禁用导出且不请求 EP-120',
      zeroInput.disabled && zeroRankingRequests.length === 0,
      zeroInput,
    )

    for (const invalidValue of ['-1', '1.5', 'abc']) {
      backend.state.clearRequests()
      await setTopN(invalidValue)
      await session.waitFor(
        "document.querySelector('.scope-error')?.textContent.trim() === '请输入正整数。'",
      )
      const invalidState = await session.evaluate(`(() => ({
        disabled: document.querySelector('.ranking-actions button')?.disabled === true,
      }))()`)
      const invalidRequests = backend.state.requests.filter((request) => (
        request.path.endsWith('/review-ranking')
      ))
      check(
        `非法输入 ${invalidValue} 禁用导出且不请求 EP-120`,
        invalidState.disabled && invalidRequests.length === 0,
        { invalidState, invalidRequests },
      )
    }

    await setTopN('10')
    await session.waitFor(`(
      document.querySelectorAll('.ranking-table .el-table__row').length === 10
      && document.querySelector('.ranking-actions button')?.disabled === false
    )`)

    backend.state.clearRequests()
    backend.state.exportQueue = ['unauthorized', 'success']
    backend.state.exportDelayMs = 600
    clearDownloadDirectory(downloadPath)
    const refreshesBefore = backend.state.refreshCount
    await session.evaluate("document.querySelector('.ranking-actions button')?.click()")
    await session.waitFor("document.querySelector('.ranking-actions button')?.classList.contains('is-loading') === true")
    const exportingState = await session.evaluate(`(() => ({
      buttonDisabled: document.querySelector('.ranking-actions button')?.disabled === true,
      inputDisabled: document.querySelector('.scope-number-input input')?.disabled === true,
      radiosDisabled: Array.from(document.querySelectorAll('.ranking-scope input[type="radio"]'))
        .every((input) => input.disabled === true),
    }))()`)
    check(
      '导出过程中锁定范围、数量和导出按钮',
      exportingState.buttonDisabled
        && exportingState.inputDisabled
        && exportingState.radiosDisabled,
      exportingState,
    )
    const downloadedName = await waitForDownloadFile(downloadPath)
    await session.waitFor("document.querySelector('.ranking-actions button')?.disabled === false")
    backend.state.exportDelayMs = 0
    const exportRequests = backend.state.requests.filter((request) => (
      request.path.endsWith('/review-ranking/export')
    ))
    const downloadedPath = downloadedName ? path.join(downloadPath, downloadedName) : ''
    const downloadedBytes = downloadedName ? fs.readFileSync(downloadedPath) : null
    const refreshDelta = backend.state.refreshCount - refreshesBefore
    const toast = await session.evaluate(`(
      Array.from(document.querySelectorAll('.el-message__content'))
        .map((item) => item.textContent.trim())
        .find((text) => text === '已开始下载 Excel') ?? ''
    )`)
    check(
      'EP-121 遇到 401 后刷新令牌并重试一次',
      exportRequests.length === 2 && refreshDelta === 1,
      { exportRequests, refreshDelta },
    )
    check(
      'EP-121 使用 Content-Disposition 的 UTF-8 文件名下载',
      downloadedName === '2026年四川省统计建模省赛-评审成绩排名-前10.xlsx',
      { downloadedName },
    )
    check(
      '下载文件内容与二进制响应一致',
      Boolean(downloadedBytes) && Buffer.compare(downloadedBytes, mockXlsx) === 0,
      { bytes: downloadedBytes?.length ?? 0 },
    )
    check('导出成功显示轻提示', toast === '已开始下载 Excel', { toast })

    backend.state.clearRequests()
    backend.state.exportQueue = ['json-error']
    clearDownloadDirectory(downloadPath)
    await session.evaluate("document.querySelector('.ranking-actions button')?.click()")
    await session.waitFor("document.querySelector('.export-error')?.textContent.trim() === '导出失败，请重试'")
    await session.waitFor("document.querySelector('.ranking-actions button')?.disabled === false")
    const exportFailure = await session.evaluate(`(() => ({
      error: document.querySelector('.export-error')?.textContent.trim() ?? '',
      rows: document.querySelectorAll('.ranking-table .el-table__row').length,
      input: document.querySelector('.scope-number-input input')?.value ?? '',
      topChecked: document.querySelector('.ranking-scope input[type="radio"][value="top"]')?.checked === true,
    }))()`)
    const failedFiles = fs.readdirSync(downloadPath).filter((name) => name.endsWith('.xlsx'))
    check(
      'JSON 导出失败保留范围与预览并显示重试提示',
      exportFailure.error === '导出失败，请重试'
        && exportFailure.rows === 10
        && exportFailure.input === '10'
        && exportFailure.topChecked
        && failedFiles.length === 0,
      { exportFailure, failedFiles },
    )
    await session.evaluate(
      "document.querySelectorAll('.el-message').forEach((item) => item.remove())",
    )
    const exportErrorShot = path.join(evidenceRoot, 'review-ranking-export-error-1280.png')
    await session.screenshot(exportErrorShot)
    screenshots.push(path.basename(exportErrorShot))

    clearDownloadDirectory(downloadPath)
    backend.state.exportQueue = ['success']
    await session.evaluate("document.querySelector('.ranking-actions button')?.click()")
    const retryDownload = await waitForDownloadFile(downloadPath)
    check(
      '导出失败后可直接重试并得到完整文件',
      retryDownload === '2026年四川省统计建模省赛-评审成绩排名-前10.xlsx',
      { retryDownload },
    )

    async function reloadState(mode, editionId = '37', expectedTitle) {
      backend.state.rankingMode = mode
      await session.navigate(
        `${appBase}/admin/reviews?list=1`,
        "document.querySelectorAll('.edition-work-card').length >= 3",
      )
      await session.navigate(
        `${appBase}/admin/reviews?edition_id=${editionId}&tab=ranking`,
        `document.querySelector('.review-ranking-panel')?.textContent.includes(${JSON.stringify(expectedTitle)}) === true`,
      )
      await session.evaluate(
        "document.querySelectorAll('.el-message').forEach((item) => item.remove())",
      )
      await sleep(100)
      return session.evaluate(metricsExpression)
    }

    let stateMetrics = await reloadState('empty', '37', '暂无已完成评审的作品')
    check(
      '零完成作品状态显示空说明并禁用导出',
      stateMetrics.stateTitle === '暂无已完成评审的作品'
        && stateMetrics.exportDisabled
        && stateMetrics.tableRows.length === 0
        && stateMetrics.cardRows.length === 0,
      {
        stateTitle: stateMetrics.stateTitle,
        exportDisabled: stateMetrics.exportDisabled,
        rows: stateMetrics.tableRows.length,
        cards: stateMetrics.cardRows.length,
      },
    )
    const emptyShot = path.join(evidenceRoot, 'review-ranking-empty-1280.png')
    await session.screenshot(emptyShot)
    screenshots.push(path.basename(emptyShot))

    stateMetrics = await reloadState('unopened', '37', '评审尚未截止')
    check(
      '后端返回评审未开放时展示专属未开放状态',
      stateMetrics.stateTitle === '评审尚未截止'
        && stateMetrics.exportDisabled
        && stateMetrics.panelCount === 1,
      { stateTitle: stateMetrics.stateTitle, exportDisabled: stateMetrics.exportDisabled },
    )
    const unopenedShot = path.join(evidenceRoot, 'review-ranking-unopened-1280.png')
    await session.screenshot(unopenedShot)
    screenshots.push(path.basename(unopenedShot))

    stateMetrics = await reloadState('data-error', '37', '暂时无法生成完整排名')
    check(
      '其他 409 展示数据异常标题与后端业务原因',
      stateMetrics.stateTitle === '暂时无法生成完整排名'
        && stateMetrics.stateDescription.includes('已完成评审作品缺少提交时间')
        && stateMetrics.exportDisabled,
      {
        stateTitle: stateMetrics.stateTitle,
        stateDescription: stateMetrics.stateDescription,
        exportDisabled: stateMetrics.exportDisabled,
      },
    )
    const errorShot = path.join(evidenceRoot, 'review-ranking-error-1280.png')
    await session.screenshot(errorShot)
    screenshots.push(path.basename(errorShot))

    backend.state.clearRequests()
    await session.navigate(
      `${appBase}/admin/reviews?edition_id=41&tab=ranking`,
      "document.querySelector('.ranking-state')?.textContent.includes('尚未设置排名开放时间') === true",
    )
    stateMetrics = await session.evaluate(metricsExpression)
    const edition41RankingRequests = backend.state.requests.filter((request) => (
      request.path.includes('/editions/41/review-ranking')
    ))
    check(
      'publish_start 为空时显示未设置时间且不请求 EP-120',
      stateMetrics.stateTitle === '尚未设置排名开放时间'
        && stateMetrics.exportDisabled
        && edition41RankingRequests.length === 0,
      { stateTitle: stateMetrics.stateTitle, edition41RankingRequests },
    )

    check('页面运行无 JavaScript 异常', session.runtimeErrors.length === 0, session.runtimeErrors)
    return {
      scenario: 'full_admin',
      listCards,
      screenshots,
      finalMetrics: stateMetrics,
    }
  } finally {
    await session.close()
  }
}

async function verifyNoPermission(port, downloadPath) {
  const backend = createBackend({
    permissions: ['review:assignment:list'],
  })
  const session = await openBrowser(backend, port, downloadPath)
  try {
    await session.setViewport(1280, 900)
    await session.navigate(
      `${appBase}/admin/reviews?edition_id=37&tab=ranking`,
      "window.location.hash.startsWith('#/403') && Boolean(document.querySelector('.forbidden-page'))",
    )
    const forbidden = await session.evaluate(`(() => ({
      hash: window.location.hash,
      title: document.querySelector('.el-result__title')?.textContent.trim() ?? '',
    }))()`)
    check(
      '无成绩查看权限直接访问 ranking 地址时展示标准无权限页',
      forbidden.hash.startsWith('#/403') && forbidden.title === '403',
      forbidden,
    )

    await session.navigate(
      `${appBase}/admin/reviews?edition_id=37&tab=assignments`,
      "document.querySelectorAll('.review-workspace-tabs__item').length > 0",
    )
    const tabs = await session.evaluate(`(
      Array.from(document.querySelectorAll('.review-workspace-tabs__item'))
        .map((item) => item.textContent.trim())
    )`)
    check(
      '无 review:result:view 时工作区不显示成绩排名页签',
      !tabs.includes('成绩排名') && tabs.includes('评委分配'),
      tabs,
    )
    return { scenario: 'no_permission', forbidden, tabs }
  } finally {
    await session.close()
  }
}

const downloadPath = fs.mkdtempSync(path.join(os.tmpdir(), 'review-ranking-downloads-'))
const report = {
  appBase,
  generatedAt: new Date().toISOString(),
  scenarios: [],
  checks,
  failures,
}

try {
  report.scenarios.push(await verifyRankingOnly(9601, downloadPath))
  report.scenarios.push(await verifyFullAdmin(9602, downloadPath))
  report.scenarios.push(await verifyNoPermission(9603, downloadPath))
} catch (error) {
  failures.push({
    name: '验证脚本执行异常',
    details: String(error?.stack || error),
  })
} finally {
  try {
    fs.rmSync(downloadPath, { recursive: true, force: true })
  } catch {
    // Temp downloads cleanup is best effort.
  }
}

const reportPath = path.join(evidenceRoot, 'report.json')
fs.writeFileSync(reportPath, `${JSON.stringify(report, null, 2)}\n`)
console.log(JSON.stringify({
  reportPath,
  scenarios: report.scenarios.map((item) => item.scenario),
  checks: checks.length,
  failures: failures.length,
}, null, 2))

if (failures.length > 0) {
  process.exitCode = 1
}
