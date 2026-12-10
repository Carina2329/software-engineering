import { spawn } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

const chromePath = 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe'
const appBase = `${process.env.UX_AUDIT_ORIGIN || 'http://127.0.0.1:5173'}/#`
const appUrl = `${appBase}/`
const evidenceRoot = path.resolve('evidence/ux-role-home-v1')
const sessionArgIndex = process.argv.indexOf('--session-dir')
const sessionDir = sessionArgIndex >= 0
  ? path.resolve(process.argv[sessionArgIndex + 1])
  : ''
const accounts = [
  { id: 'student_a', role: '学生', nav: ['首页', '竞赛中心', '我的队伍'] },
  { id: 'it_teacher', role: '教师', nav: ['首页', '报名确认', '指导队伍'] },
  { id: 'admin_demo', role: '管理员', nav: ['首页', '赛事配置', '报名审核'] },
  { id: 'school_admin', role: '管理员', nav: ['首页', '赛事配置', '报名审核'] },
  { id: 'it_reviewer', role: '评委', nav: ['首页'] },
]

if (!sessionDir) {
  throw new Error('Missing --session-dir argument with local role session JSON files')
}

fs.mkdirSync(evidenceRoot, { recursive: true })

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

async function launchBrowser(port) {
  const userDataDir = fs.mkdtempSync(path.join(os.tmpdir(), 'codex-role-home-'))
  const chrome = spawn(chromePath, [
    '--headless=new',
    '--disable-gpu',
    '--hide-scrollbars',
    '--no-first-run',
    '--no-default-browser-check',
    `--remote-debugging-port=${port}`,
    `--user-data-dir=${userDataDir}`,
    'about:blank',
  ], { stdio: 'ignore' })

  for (let attempt = 0; attempt < 50; attempt += 1) {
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

async function verifyAccount(account, index) {
  const sessionPath = path.join(sessionDir, `${account.id}-session.json`)
  const session = JSON.parse(fs.readFileSync(sessionPath, 'utf8'))
  const { chrome, page } = await launchBrowser(9460 + index)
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

  socket.addEventListener('message', async (event) => {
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
        column: details.columnNumber ?? null,
        description: details.exception?.description ?? '',
      })
    }
    if (message.method === 'Fetch.requestPaused') {
      const { requestId, request } = message.params
      if (
        request.url.includes('/api/v1/auth/refresh')
        || request.url.includes('/api/v1/users/me')
      ) {
        const isRefresh = request.url.includes('/api/v1/auth/refresh')
        const profile = {
          ...session.user,
          user_type: session.user.user_type ?? session.roles[0],
          skill_tags: session.user.skill_tags ?? [],
          roles: session.user.roles ?? session.roles,
          data_scopes: session.user.data_scopes ?? [],
          permissions: session.user.permissions ?? session.permissions,
        }
        const body = JSON.stringify({
          code: 0,
          message: 'ok',
          data: isRefresh
            ? {
                access_token: session.access_token,
                token_type: 'Bearer',
                expires_at: session.expires_at,
                user: session.user,
                roles: session.roles,
                permissions: session.permissions,
              }
            : profile,
          trace_id: 'ux-role-home-audit',
        })
        await send('Fetch.fulfillRequest', {
          requestId,
          responseCode: 200,
          responseHeaders: [
            { name: 'Content-Type', value: 'application/json' },
            { name: 'Cache-Control', value: 'no-store' },
          ],
          body: Buffer.from(body).toString('base64'),
        })
      } else {
        await send('Fetch.continueRequest', { requestId })
      }
    }
  })

  await send('Page.enable')
  await send('Runtime.enable')
  await send('Fetch.enable', {
    patterns: [
      { urlPattern: '*api/v1/auth/refresh*', requestStage: 'Request' },
      { urlPattern: '*api/v1/users/me*', requestStage: 'Request' },
    ],
  })

  async function evaluate(expression) {
    const result = await send('Runtime.evaluate', {
      expression,
      returnByValue: true,
      awaitPromise: true,
    })
    if (result.exceptionDetails) throw new Error(result.exceptionDetails.text)
    return result.result.value
  }

  async function capture(width, height, suffix, url = appUrl) {
    const expectedHash = new URL(url).hash
    await send('Emulation.setDeviceMetricsOverride', {
      width,
      height,
      deviceScaleFactor: 1,
      mobile: width <= 720,
    })
    await send('Page.navigate', { url })
    const readySelector = suffix.includes('picker')
      ? '.edition-picker, .page-state.is-error, .page-state.is-empty'
      : suffix.startsWith('contests')
        ? '.contest-list-page'
        : suffix.startsWith('edition-detail')
          ? '.edition-detail-page'
          : suffix.startsWith('team-work-history')
            ? '.readonly-work-page'
            : suffix.startsWith('team-work')
              ? '.team-work-page'
              : suffix.startsWith('team-detail')
                ? '.team-detail-page'
                : suffix.startsWith('teams')
                  ? '.team-center-page'
                  : suffix.startsWith('profile')
                    ? '.profile-page'
                    : suffix.startsWith('schools')
                      ? '.school-page'
                      : '.role-home h1, .page-header__title, .hero-card h1'
    for (let attempt = 0; attempt < 80; attempt += 1) {
      const ready = await evaluate(`(
        window.location.hash === ${JSON.stringify(expectedHash)}
        && Boolean(document.querySelector(${JSON.stringify(readySelector)}))
      )`)
      if (ready) break
      await sleep(100)
    }
    await sleep(250)
    const metrics = await evaluate(`(() => {
      const buttons = Array.from(document.querySelectorAll('button')).filter((button) => {
        const rect = button.getBoundingClientRect()
        return rect.width > 0 && rect.height > 0
      })
      const searchInput = document.querySelector('.search-native-input')
      const queryButton = document.querySelector('.filter-panel__actions .el-button--primary')
      const clippedButtons = buttons.flatMap((button) => {
        const buttonRect = button.getBoundingClientRect()
        const range = document.createRange()
        range.selectNodeContents(button)
        const textRects = Array.from(range.getClientRects())
        const clipped = textRects.some((rect) =>
          rect.left < buttonRect.left - 1
          || rect.right > buttonRect.right + 1
          || rect.top < buttonRect.top - 1
          || rect.bottom > buttonRect.bottom + 1
        )
        return clipped
          ? [{
              text: button.textContent.trim(),
              className: button.className,
            }]
          : []
      })
      const maskedOverflow = Array.from(document.querySelectorAll('*'))
        .filter((element) => {
          if (element === document.documentElement || element === document.body) return false
          if (
            element.classList.contains('el-table__header-wrapper')
            || element.classList.contains('el-table__body-wrapper')
            || element.classList.contains('el-select__selected-item')
          ) {
            return false
          }
          const style = getComputedStyle(element)
          return style.overflowX === 'hidden' && element.scrollWidth > element.clientWidth + 1
        })
        .map((element) => ({
          tag: element.tagName,
          className: element.className,
          clientWidth: element.clientWidth,
          scrollWidth: element.scrollWidth,
        }))
      const summarizeRect = (element) => {
        if (!element) return null
        const rect = element.getBoundingClientRect()
        const style = getComputedStyle(element)
        return {
          left: Math.round(rect.left * 10) / 10,
          right: Math.round(rect.right * 10) / 10,
          width: Math.round(rect.width * 10) / 10,
          clientWidth: element.clientWidth,
          scrollWidth: element.scrollWidth,
          paddingLeft: style.paddingLeft,
          paddingRight: style.paddingRight,
          minWidth: style.minWidth,
          maxWidth: style.maxWidth,
        }
      }
      const firstQuickRow = document.querySelector('.quick-row')
      const firstQuickButton = document.querySelector('.quick-row .el-button')
      const firstQuickRowStyle = firstQuickRow ? getComputedStyle(firstQuickRow) : null
      const firstQuickRowRect = firstQuickRow?.getBoundingClientRect()
      const firstQuickButtonRect = firstQuickButton?.getBoundingClientRect()
      let buttonWidthBeforeLongText = null
      let buttonWidthAfterLongText = null
      if (firstQuickButton && window.innerWidth > 640) {
        const label = firstQuickButton.querySelector('span') ?? firstQuickButton
        const originalText = label.textContent
        buttonWidthBeforeLongText = Math.round(firstQuickButton.getBoundingClientRect().width)
        label.textContent = '进入赛事配置并继续处理其他事项'
        buttonWidthAfterLongText = Math.round(firstQuickButton.getBoundingClientRect().width)
        label.textContent = originalText
      }
      const matchingQuickRowRules = []
      for (const sheet of Array.from(document.styleSheets)) {
        let rules = []
        try {
          rules = Array.from(sheet.cssRules)
        } catch {
          continue
        }
        for (const rule of rules) {
          if (rule.cssText?.includes('.quick-row')) {
            matchingQuickRowRules.push(rule.cssText)
          }
        }
      }
      return {
        heading: document.querySelector('.role-home h1')?.textContent.trim() ?? '',
        pageTitle: document.querySelector('.page-header__title')?.textContent.trim() ?? '',
        locationHash: window.location.hash,
        workspaceShell: Boolean(document.querySelector('.workspace-header')),
        role: document.querySelector('.workspace-user__role')?.textContent.trim() ?? '',
        nav: Array.from(document.querySelectorAll('.workspace-nav__item')).map((item) => item.textContent.trim()),
        activeNavHasCurrent: Array.from(document.querySelectorAll('.workspace-nav__item.is-active'))
          .every((item) => item.getAttribute('aria-current') === 'page'),
        mainLandmarkCount: document.querySelectorAll('main').length,
        viewportWidth: window.innerWidth,
        scrollWidth: document.documentElement.scrollWidth,
        pageOverflow: document.documentElement.scrollWidth > window.innerWidth,
        shortButtons: buttons
          .filter((button) => button.getBoundingClientRect().height < 44)
          .map((button) => ({
            text: button.textContent.trim(),
            ariaLabel: button.getAttribute('aria-label') ?? '',
            className: button.className,
          })),
        filterFieldBeforeAction: searchInput && queryButton
          ? searchInput.getBoundingClientRect().top < queryButton.getBoundingClientRect().top
          : null,
        clippedButtons,
        maskedOverflow,
        geometry: {
          viewport: window.innerWidth,
          roleHome: summarizeRect(document.querySelector('.role-home')),
          focusPanel: summarizeRect(document.querySelector('.focus-panel')),
          quickList: summarizeRect(document.querySelector('.quick-list')),
          quickRow: summarizeRect(document.querySelector('.quick-row')),
          quickButton: summarizeRect(document.querySelector('.quick-row .el-button')),
        },
        quickRowDebug: firstQuickRow ? {
          attributes: Array.from(firstQuickRow.attributes).map((attribute) => ({
            name: attribute.name,
            value: attribute.value,
          })),
          inlineStyle: firstQuickRow.getAttribute('style') ?? '',
          padding: getComputedStyle(firstQuickRow).padding,
          paddingTop: getComputedStyle(firstQuickRow).paddingTop,
          paddingRight: getComputedStyle(firstQuickRow).paddingRight,
          matchingRules: matchingQuickRowRules,
        } : null,
        quickRowPaddingRight: firstQuickRowStyle
          ? Number.parseFloat(firstQuickRowStyle.paddingRight)
          : null,
        quickButtonRightGap: firstQuickRowRect && firstQuickButtonRect && firstQuickRowStyle
          ? Math.round((
            firstQuickRowRect.right
            - Number.parseFloat(firstQuickRowStyle.paddingRight)
            - firstQuickButtonRect.right
          ) * 10) / 10
          : null,
        buttonWidthBeforeLongText,
        buttonWidthAfterLongText,
      }
    })()`)
    const screenshot = await send('Page.captureScreenshot', {
      format: 'png',
      captureBeyondViewport: false,
    })
    const screenshotPath = path.join(evidenceRoot, `${account.id}-${suffix}.png`)
    fs.writeFileSync(screenshotPath, Buffer.from(screenshot.data, 'base64'))
    if (
      suffix === 'teams-375'
      || suffix === 'team-detail-375'
      || suffix === 'team-work-375'
      || suffix === 'profile-375'
    ) {
      const layout = await send('Page.getLayoutMetrics')
      const fullPage = await send('Page.captureScreenshot', {
        format: 'png',
        captureBeyondViewport: true,
        clip: {
          x: 0,
          y: 0,
          width: Math.ceil(layout.cssContentSize.width),
          height: Math.ceil(layout.cssContentSize.height),
          scale: 1,
        },
      })
      fs.writeFileSync(
        path.join(evidenceRoot, `${account.id}-${suffix}-full.png`),
        Buffer.from(fullPage.data, 'base64'),
      )
    }
    if (suffix === 'team-work-1280' || suffix === 'team-work-375') {
      await evaluate('window.scrollTo(0, 600)')
      await sleep(80)
      metrics.stickyHeaderOverlap = await evaluate(`(() => {
        const workspaceHeader = document.querySelector('.workspace-header')?.getBoundingClientRect()
        const pageHeader = document.querySelector('.page-header.is-sticky')?.getBoundingClientRect()
        if (!workspaceHeader || !pageHeader) return null
        return pageHeader.top < workspaceHeader.bottom - 1
      })()`)
      await evaluate('window.scrollTo(0, 0)')
    }
    return { ...metrics, screenshotPath }
  }

  const desktop = await capture(1280, 1000, '1280')
  const wide = await capture(1440, 900, '1440')
  const ultrawide = await capture(1920, 1080, '1920')
  const midDesktop = await capture(1024, 900, '1024')
  const tablet = await capture(768, 900, '768')
  const mobile = await capture(375, 900, '375')
  const routes = []
  if (account.id === 'student_a') {
    routes.push(await capture(1280, 1000, 'contests-1280', `${appBase}/contests`))
    routes.push(await capture(375, 900, 'contests-375', `${appBase}/contests`))
    routes.push(await capture(1280, 1000, 'edition-detail-1280', `${appBase}/contests/37`))
    routes.push(await capture(375, 900, 'edition-detail-375', `${appBase}/contests/37`))
    routes.push(await capture(1280, 1000, 'teams-1280', `${appBase}/teams?edition_id=37`))
    routes.push(await capture(375, 900, 'teams-375', `${appBase}/teams?edition_id=37`))
    routes.push(await capture(1280, 1000, 'teams-picker-1280', `${appBase}/teams`))
    routes.push(await capture(375, 900, 'teams-picker-375', `${appBase}/teams`))
    routes.push(await capture(1280, 1000, 'team-detail-1280', `${appBase}/teams/4`))
    routes.push(await capture(375, 900, 'team-detail-375', `${appBase}/teams/4`))
    routes.push(await capture(1280, 1000, 'team-work-1280', `${appBase}/teams/4/work`))
    routes.push(await capture(375, 900, 'team-work-375', `${appBase}/teams/4/work`))
    routes.push(await capture(1280, 1000, 'team-work-history-1280', `${appBase}/teams/4/work-history`))
    routes.push(await capture(375, 900, 'team-work-history-375', `${appBase}/teams/4/work-history`))
    routes.push(await capture(1280, 1000, 'profile-1280', `${appBase}/profile`))
    routes.push(await capture(375, 900, 'profile-375', `${appBase}/profile`))
    routes.push(await capture(1280, 1000, 'schools-1280', `${appBase}/schools`))
    routes.push(await capture(375, 900, 'schools-375', `${appBase}/schools`))
  }
  if (account.id === 'it_teacher') {
    routes.push(await capture(1280, 1000, 'teams-1280', `${appBase}/teams?edition_id=37`))
    routes.push(await capture(375, 900, 'teams-375', `${appBase}/teams?edition_id=37`))
    routes.push(await capture(1280, 1000, 'approvals-1280', `${appBase}/team-approvals?edition_id=37`))
    routes.push(await capture(375, 900, 'approvals-375', `${appBase}/team-approvals?edition_id=37`))
    routes.push(await capture(375, 900, 'approvals-picker-375', `${appBase}/team-approvals`))
  }
  if (account.id === 'admin_demo') {
    routes.push(await capture(1280, 1000, 'admin-contests-1280', `${appBase}/admin/contests`))
    routes.push(await capture(375, 900, 'admin-contests-375', `${appBase}/admin/contests`))
    routes.push(await capture(1280, 1000, 'admin-registration-1280', `${appBase}/admin/team-registration`))
    routes.push(await capture(375, 900, 'admin-registration-375', `${appBase}/admin/team-registration`))
    routes.push(await capture(
      1280,
      1000,
      'team-work-history-1280',
      `${appBase}/teams/4/work-history?from=admin-team-approval&edition_id=37`,
    ))
    routes.push(await capture(
      375,
      900,
      'team-work-history-375',
      `${appBase}/teams/4/work-history?from=admin-team-approval&edition_id=37`,
    ))
  }

  socket.close()
  chrome.kill()

  return {
    account: account.id,
    expectedRole: session.user.user_type,
    expectedRoleLabel: account.role,
    expectedNav: account.nav,
    desktop,
    wide,
    ultrawide,
    midDesktop,
    tablet,
    mobile,
    routes,
    runtimeErrors,
  }
}

const results = []
for (let index = 0; index < accounts.length; index += 1) {
  results.push(await verifyAccount(accounts[index], index))
}

const failures = results.flatMap((result) =>
  [result.desktop, result.wide, result.ultrawide, result.midDesktop, result.tablet, result.mobile, ...result.routes]
    .filter((item) =>
      item.pageOverflow
      || item.shortButtons.length > 0
      || item.clippedButtons.length > 0
      || item.maskedOverflow.length > 0
      || item.activeNavHasCurrent === false
      || item.mainLandmarkCount > 1
      || item.stickyHeaderOverlap === true
      || (item.quickRowPaddingRight !== null && item.quickRowPaddingRight < 16)
      || (item.quickButtonRightGap !== null && Math.abs(item.quickButtonRightGap) > 1)
      || (
        item.buttonWidthAfterLongText !== null
        && item.buttonWidthAfterLongText <= item.buttonWidthBeforeLongText
      )
      || (
        item.workspaceShell
        && (
          item.role !== result.expectedRoleLabel
          || JSON.stringify(item.nav) !== JSON.stringify(result.expectedNav)
        )
      )
      || (
        item.screenshotPath.endsWith('student_a-contests-375.png')
        && item.filterFieldBeforeAction !== true
      )
    )
    .map((item) => ({
      account: result.account,
      width: item.viewportWidth,
      workspaceShell: item.workspaceShell,
      pageOverflow: item.pageOverflow,
      shortButtons: item.shortButtons,
      role: item.role,
      nav: item.nav,
      filterFieldBeforeAction: item.filterFieldBeforeAction,
      clippedButtons: item.clippedButtons,
      maskedOverflow: item.maskedOverflow,
      activeNavHasCurrent: item.activeNavHasCurrent,
      mainLandmarkCount: item.mainLandmarkCount,
      stickyHeaderOverlap: item.stickyHeaderOverlap ?? null,
      quickRowPaddingRight: item.quickRowPaddingRight,
      quickButtonRightGap: item.quickButtonRightGap,
      buttonWidthBeforeLongText: item.buttonWidthBeforeLongText,
      buttonWidthAfterLongText: item.buttonWidthAfterLongText,
    }))
)

const reportPath = path.join(evidenceRoot, 'report.json')
fs.writeFileSync(reportPath, JSON.stringify({
  appUrl,
  generatedAt: new Date().toISOString(),
  failures,
  results,
}, null, 2))

console.log(JSON.stringify({
  reportPath,
  accounts: results.length,
  failures: failures.length,
}, null, 2))

if (failures.length > 0 || results.some((result) => result.runtimeErrors.length > 0)) {
  process.exitCode = 1
}
