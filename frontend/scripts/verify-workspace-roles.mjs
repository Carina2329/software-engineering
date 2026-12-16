import { spawn } from 'node:child_process'
import fs from 'node:fs'
import os from 'node:os'
import path from 'node:path'

const chromePath = 'C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe'
const appBase = `${process.env.UX_AUDIT_ORIGIN || 'http://127.0.0.1:5173'}/#`
const appUrl = `${appBase}/`
const evidenceRoot = path.resolve(process.env.UX_EVIDENCE_DIR || 'evidence/ux-role-home-v1')
const routeFilters = String(process.env.UX_ROUTE_FILTER || '')
  .split(',')
  .map((value) => value.trim())
  .filter(Boolean)
const sessionArgIndex = process.argv.indexOf('--session-dir')
const sessionDir = sessionArgIndex >= 0
  ? path.resolve(process.argv[sessionArgIndex + 1])
  : ''
const accounts = [
  { id: 'student_a', role: '学生', nav: ['首页', '竞赛中心', '我的队伍'] },
  { id: 'it_teacher', role: '教师', nav: ['首页', '报名确认', '指导队伍'] },
  { id: 'admin_demo', role: '管理员', nav: ['首页', '赛事配置', '报名与队伍', '组织与权限'] },
  { id: 'school_admin', role: '管理员', nav: ['首页', '赛事配置', '报名与队伍', '组织与权限'] },
  { id: 'it_reviewer', role: '评委', nav: ['首页'] },
]
const accountFilter = String(process.env.UX_ACCOUNT_FILTER || '')
  .split(',')
  .map((value) => value.trim())
  .filter(Boolean)
const selectedAccounts = accountFilter.length > 0
  ? accounts.filter((account) => accountFilter.includes(account.id))
  : accounts
const expectedAdminSections = new Map([
  ['admin-users-1280', '用户管理'],
  ['admin-users-375', '用户管理'],
  ['admin-organizations-1280', '组织列表'],
  ['admin-organizations-375', '组织列表'],
  ['admin-schools-1024', '学校目录'],
  ['admin-schools-1280', '学校目录'],
  ['admin-schools-375', '学校目录'],
  ['admin-school-affiliations-1280', '学校归属审核'],
  ['admin-school-affiliations-375', '学校归属审核'],
])
const adminManagementGroups = ['组织管理', '账号与权限']
const adminManagementItems = [
  '组织列表',
  '学校目录',
  '学校归属审核',
  '用户管理',
  '角色管理',
  '权限资源',
]
const groupedAdminScreenshotSuffixes = [
  'admin-users-1280',
  'admin-organizations-1280',
  'admin-schools-1024',
  'admin-schools-1280',
  'admin-school-affiliations-1280',
]
const expectedGroupedDrawerSuffixes = ['admin-users-375', 'admin-schools-375']
const expectedEditionWorkspaceTabs = new Map([
  ['admin-edition-basic-1280', '基础与名额'],
  ['admin-edition-tracks-1280', '赛道与赛题'],
  ['admin-edition-materials-1280', '作品材料'],
  ['admin-edition-rubrics-1280', '评分维度'],
  ['admin-edition-milestones-1280', '赛程节点'],
  ['admin-edition-materials-375', '作品材料'],
  ['admin-edition-rubrics-375', '评分维度'],
])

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

  async function capture(width, height, suffix, url = appUrl, afterReady = null) {
    if (routeFilters.length > 0 && !routeFilters.some((filter) => suffix.includes(filter))) {
      return null
    }
    const expectedHash = new URL(url).hash
    const isRedirectedEditionWorkspace = (
      suffix.startsWith('admin-edition-materials-')
      || suffix.startsWith('admin-edition-rubrics-')
    )
    await send('Emulation.setDeviceMetricsOverride', {
      width,
      height,
      deviceScaleFactor: 1,
      mobile: width <= 720,
    })
    await send('Page.navigate', { url })
    const readySelector = suffix.includes('picker')
      ? '.edition-picker, .page-state.is-error, .page-state.is-empty'
      : suffix.includes('org-')
        ? '.admin-list-card'
      : suffix.startsWith('contests')
        ? '.contest-list-page'
        : suffix.startsWith('edition-detail')
          ? '.edition-detail-page'
          : suffix.startsWith('team-work-history')
            ? '.readonly-work-page'
            : suffix.startsWith('team-work')
              ? '.team-work-page'
              : suffix.startsWith('admin-edition-materials')
                || suffix.startsWith('admin-edition-rubrics')
                ? '.edition-workspace'
                : suffix.startsWith('admin-edition-')
                  ? '.edition-admin-page, .edition-workspace'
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
        (${isRedirectedEditionWorkspace ? 'true' : `window.location.hash === ${JSON.stringify(expectedHash)}`})
        && Boolean(document.querySelector(${JSON.stringify(readySelector)}))
      )`)
      if (ready) break
      await sleep(100)
    }
    await sleep(250)
    if (afterReady) {
      await evaluate(`(${afterReady})()`)
      await sleep(450)
    }
    const metrics = await evaluate(`(() => {
      const buttons = Array.from(document.querySelectorAll('button')).filter((button) => {
        const rect = button.getBoundingClientRect()
        return rect.width > 0
          && rect.height > 0
          && !button.classList.contains('el-tag__close')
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
            || element.closest('.el-table__expand-column')
          ) {
            return false
          }
          if (element.classList.contains('cell')) {
            const tag = element.querySelector('.el-tag')
            if (tag) {
              const cellRect = element.getBoundingClientRect()
              const tagRect = tag.getBoundingClientRect()
              if (
                tagRect.left >= cellRect.left - 1
                && tagRect.right <= cellRect.right + 1
              ) {
                return false
              }
            }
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
      const navActivationShift = (() => {
        const items = Array.from(document.querySelectorAll('.workspace-nav__item'))
        if (items.length < 2) return 0
        const originalActive = items.map((item) => item.classList.contains('is-active'))
        const states = items.map((_, activeIndex) => {
          items.forEach((item, itemIndex) => {
            item.classList.toggle('is-active', itemIndex === activeIndex)
          })
          return items.map((item) => item.getBoundingClientRect().left)
        })
        items.forEach((item, itemIndex) => {
          item.classList.toggle('is-active', originalActive[itemIndex])
        })
        let maxShift = 0
        for (const state of states) {
          state.forEach((left, itemIndex) => {
            maxShift = Math.max(maxShift, Math.abs(left - states[0][itemIndex]))
          })
        }
        return Math.round(maxShift * 10) / 10
      })()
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
        workspaceHeaderWidth: (() => {
          const header = document.querySelector('.workspace-header__inner')
          return header ? Math.round(header.getBoundingClientRect().width) : null
        })(),
        redundantHomeReturns: Array.from(document.querySelectorAll('.page-header__back'))
          .filter((item) => item.textContent.replace(/\s+/g, ' ').trim() === '← 返回首页')
          .length,
        navActivationShift,
        role: document.querySelector('.workspace-user__role')?.textContent.trim() ?? '',
        nav: Array.from(document.querySelectorAll('.workspace-nav__item')).map((item) => item.textContent.trim()),
        adminLocalSection: document.querySelector(
          '.admin-local-nav__heading h2, .admin-local-mobile-bar strong',
        )?.textContent.trim()
          ?? document.querySelector('.admin-local-nav__item.is-active')?.textContent.trim()
          ?? '',
        adminLocalGroups: Array.from(document.querySelectorAll('.admin-local-section__title'))
          .filter((item) => item.getBoundingClientRect().width > 0)
          .map((item) => item.textContent.trim()),
        editionWorkspaceTab: document.querySelector(
          '.edition-workspace-tabs__item.is-active',
        )?.textContent.trim() ?? '',
        adminLocalNav: Array.from(document.querySelectorAll('.admin-local-nav__item'))
          .filter((item) => {
            const rect = item.getBoundingClientRect()
            return rect.width > 0 && rect.height > 0
          })
          .map((item) => item.textContent.trim()),
        adminNavOverlap: (() => {
          const top = Array.from(document.querySelectorAll('.workspace-nav__item'))
            .map((item) => item.textContent.trim())
          const local = Array.from(document.querySelectorAll('.admin-local-nav__item'))
            .filter((item) => {
              const rect = item.getBoundingClientRect()
              return rect.width > 0 && rect.height > 0
            })
            .map((item) => item.textContent.trim())
          return top.filter((label) => local.includes(label))
        })(),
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
          editionWorkspace: summarizeRect(document.querySelector('.edition-workspace')),
          editionWorkspaceHeader: summarizeRect(
            document.querySelector('.edition-workspace .edition-workspace-header'),
          ),
          editionWorkspaceTabs: summarizeRect(
            document.querySelector('.edition-workspace .edition-workspace-tabs'),
          ),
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
      || suffix === 'admin-profile-375'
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
    if (
      suffix === 'admin-contests-375'
      || suffix === 'admin-users-375'
      || suffix === 'admin-schools-375'
    ) {
      await evaluate(`document.querySelector('.admin-local-mobile-bar__menu')?.click()`)
      await sleep(400)
      metrics.adminDrawer = await evaluate(`(() => {
        const drawer = document.querySelector('.admin-local-drawer')
        const items = Array.from(document.querySelectorAll(
          '.admin-local-drawer .admin-local-nav__item',
        ))
        if (!drawer) return null
        const rect = drawer.getBoundingClientRect()
        return {
          width: Math.round(rect.width),
          fitsViewport: rect.left >= -1 && rect.right <= window.innerWidth + 1,
          itemCount: items.length,
          groups: Array.from(drawer.querySelectorAll('.admin-local-section__title'))
            .map((item) => item.textContent.trim()),
        }
      })()`)
      const drawerScreenshot = await send('Page.captureScreenshot', {
        format: 'png',
        captureBeyondViewport: false,
      })
      fs.writeFileSync(
        path.join(evidenceRoot, `${account.id}-${suffix}-menu-open.png`),
        Buffer.from(drawerScreenshot.data, 'base64'),
      )
      await evaluate(`
        Array.from(document.querySelectorAll('.admin-local-drawer .el-button'))
          .find((button) => button.getAttribute('aria-label') === '关闭当前模块菜单')
          ?.click()
      `)
      await sleep(120)
    }
    if (suffix === 'admin-profile-1920') {
      await evaluate(`(async () => {
        const { ElMessage } = await import('/node_modules/.vite/deps/element-plus.js')
        ElMessage.info('没有需要保存的修改')
      })()`)
      await sleep(350)
      metrics.messageStyle = await evaluate(`(() => {
        const message = document.querySelector('.el-message--info')
        if (!message) return null
        const content = message.querySelector('.el-message__content')
        const icon = message.querySelector('.el-message-icon--info')
        return {
          text: content?.textContent.trim() ?? '',
          background: getComputedStyle(message).backgroundColor,
          border: getComputedStyle(message).borderColor,
          contentColor: content ? getComputedStyle(content).color : '',
          iconColor: icon ? getComputedStyle(icon).color : '',
        }
      })()`)
      const messageScreenshot = await send('Page.captureScreenshot', {
        format: 'png',
        captureBeyondViewport: false,
      })
      const messageScreenshotPath = path.join(
        evidenceRoot,
        `${account.id}-${suffix}-message.png`,
      )
      fs.writeFileSync(messageScreenshotPath, Buffer.from(messageScreenshot.data, 'base64'))
      metrics.messageScreenshotPath = messageScreenshotPath
      await evaluate(`(async () => {
        document.querySelectorAll('.el-message').forEach((message) => message.remove())
        const { ElMessage } = await import('/node_modules/.vite/deps/element-plus.js')
        ElMessage.success('资料已保存')
        ElMessage.info('没有需要保存的修改')
        ElMessage.warning('请先填写必填项')
        ElMessage.error('保存失败，请重试')
      })()`)
      await sleep(350)
      const paletteScreenshot = await send('Page.captureScreenshot', {
        format: 'png',
        captureBeyondViewport: false,
      })
      const paletteScreenshotPath = path.join(
        evidenceRoot,
        `${account.id}-${suffix}-message-palette.png`,
      )
      fs.writeFileSync(paletteScreenshotPath, Buffer.from(paletteScreenshot.data, 'base64'))
      metrics.messagePaletteScreenshotPath = paletteScreenshotPath
      await evaluate(`document.querySelectorAll('.el-message').forEach((message) => message.remove())`)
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
    routes.push(await capture(1920, 1080, 'admin-profile-1920', `${appBase}/profile`))
    routes.push(await capture(375, 900, 'admin-profile-375', `${appBase}/profile`))
    routes.push(await capture(1280, 1000, 'admin-contests-1280', `${appBase}/admin/contests`))
    routes.push(await capture(1440, 900, 'admin-contests-1440', `${appBase}/admin/contests`))
    routes.push(await capture(1920, 1080, 'admin-contests-1920', `${appBase}/admin/contests`))
    routes.push(await capture(1024, 900, 'admin-contests-1024', `${appBase}/admin/contests`))
    routes.push(await capture(768, 900, 'admin-contests-768', `${appBase}/admin/contests`))
    routes.push(await capture(375, 900, 'admin-contests-375', `${appBase}/admin/contests`))
    routes.push(await capture(1280, 1000, 'admin-registration-1280', `${appBase}/admin/team-registration`))
    routes.push(await capture(1024, 900, 'admin-registration-1024', `${appBase}/admin/team-registration`))
    routes.push(await capture(768, 900, 'admin-registration-768', `${appBase}/admin/team-registration`))
    routes.push(await capture(375, 900, 'admin-registration-375', `${appBase}/admin/team-registration`))
    routes.push(await capture(1280, 1000, 'admin-users-1280', `${appBase}/admin/users`))
    routes.push(await capture(375, 900, 'admin-users-375', `${appBase}/admin/users`))
    routes.push(await capture(1280, 1000, 'admin-edition-list-1280', `${appBase}/admin/contests/7/editions`))
    routes.push(await capture(375, 900, 'admin-edition-list-375', `${appBase}/admin/contests/7/editions`))
    routes.push(await capture(
      1280,
      1000,
      'admin-edition-basic-1280',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=basic`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-edition-tracks-1280',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=tracks`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-edition-materials-1280',
      `${appBase}/admin/contests/7/editions/37/materials`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-edition-rubrics-1280',
      `${appBase}/admin/contests/7/editions/37/rubrics`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-edition-milestones-1280',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=milestones`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-edition-basic-375',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=basic`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-edition-tracks-375',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=tracks`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-edition-materials-375',
      `${appBase}/admin/contests/7/editions/37/materials`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-edition-rubrics-375',
      `${appBase}/admin/contests/7/editions/37/rubrics`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-edition-milestones-375',
      `${appBase}/admin/contests/7/editions?edition_id=37&tab=milestones`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-registration-approval-1280',
      `${appBase}/admin/team-approvals?edition_id=37`,
    ))
    routes.push(await capture(
      375,
      900,
      'admin-registration-approval-375',
      `${appBase}/admin/team-approvals?edition_id=37`,
    ))
    routes.push(await capture(
      1280,
      1000,
      'admin-registration-grants-1280',
      `${appBase}/admin/editions/37/entry-grants`,
    ))
    routes.push(await capture(1280, 1000, 'admin-organizations-1280', `${appBase}/admin/organizations`))
    routes.push(await capture(375, 900, 'admin-organizations-375', `${appBase}/admin/organizations`))
    routes.push(await capture(1024, 900, 'admin-schools-1024', `${appBase}/admin/schools`))
    routes.push(await capture(1280, 1000, 'admin-schools-1280', `${appBase}/admin/schools`))
    routes.push(await capture(375, 900, 'admin-schools-375', `${appBase}/admin/schools`))
    routes.push(await capture(1280, 1000, 'admin-school-affiliations-1280', `${appBase}/admin/school-affiliations`))
    routes.push(await capture(375, 900, 'admin-school-affiliations-375', `${appBase}/admin/school-affiliations`))

    const orgPermissionRoutes = [
      ['org-users', '/admin/users'],
      ['org-roles', '/admin/roles'],
      ['org-menus', '/admin/menus'],
      ['org-organizations', '/admin/organizations'],
      ['org-schools', '/admin/schools'],
      ['org-school-affiliations', '/admin/school-affiliations'],
    ]
    for (const [suffix, routePath] of orgPermissionRoutes) {
      for (const width of [1280, 1024, 768, 375]) {
        routes.push(await capture(
          width,
          900,
          `${suffix}-${width}`,
          `${appBase}${routePath}`,
        ))
      }
    }
    routes.push(await capture(
      1280,
      900,
      'org-menus-search-1280',
      `${appBase}/admin/menus`,
      `() => {
        const input = document.querySelector('.permission-search input')
        if (!input) return
        input.value = '角色'
        input.dispatchEvent(new Event('input', { bubbles: true }))
      }`,
    ))
    routes.push(await capture(
      375,
      900,
      'org-roles-create-375',
      `${appBase}/admin/roles`,
      `() => document.querySelector('.page-header__actions .el-button')?.click()`,
    ))
    routes.push(await capture(
      375,
      900,
      'org-roles-auth-375',
      `${appBase}/admin/roles`,
      `() => {
        const button = Array.from(document.querySelectorAll('.mobile-card__actions .el-button'))
          .find((item) => item.textContent.includes('授权'))
        button?.click()
      }`,
    ))
    routes.push(await capture(
      375,
      900,
      'org-organizations-create-375',
      `${appBase}/admin/organizations`,
      `() => document.querySelector('.page-header__actions .el-button--primary')?.click()`,
    ))
    routes.push(await capture(
      375,
      900,
      'org-users-edit-375',
      `${appBase}/admin/users`,
      `() => document.querySelector('.mobile-card__actions .el-button')?.click()`,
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
    routes: routes.filter(Boolean),
    runtimeErrors,
  }
}

const results = []
for (let index = 0; index < selectedAccounts.length; index += 1) {
  results.push(await verifyAccount(selectedAccounts[index], index))
}

for (const result of results) {
  const workspaceRoutes = result.routes.filter((item) =>
    /admin-edition-(basic|tracks|materials|rubrics|milestones)-\d+\.png$/.test(
      item.screenshotPath,
    ))
  const grouped = new Map()
  for (const item of workspaceRoutes) {
    const viewport = item.geometry?.viewport
    if (!viewport) continue
    const current = grouped.get(viewport) ?? []
    current.push(item)
    grouped.set(viewport, current)
  }
  for (const items of grouped.values()) {
    const reference = items[0]?.geometry
    if (!reference) continue
    for (const item of items) {
      const mismatches = []
      for (const key of [
        'editionWorkspace',
        'editionWorkspaceHeader',
        'editionWorkspaceTabs',
      ]) {
        const expected = reference[key]
        const actual = item.geometry[key]
        if (!expected || !actual) {
          mismatches.push(`${key}:missing`)
          continue
        }
        for (const edge of ['left', 'right', 'width']) {
          if (Math.abs(expected[edge] - actual[edge]) > 0.5) {
            mismatches.push(`${key}.${edge}:${expected[edge]}!=${actual[edge]}`)
          }
        }
      }
      item.editionWorkspaceGeometryMismatch = mismatches
    }
  }
}

const failures = results.flatMap((result) =>
  [result.desktop, result.wide, result.ultrawide, result.midDesktop, result.tablet, result.mobile, ...result.routes]
    .filter(Boolean)
    .filter((item) =>
      item.pageOverflow
      || item.shortButtons.length > 0
      || item.clippedButtons.length > 0
      || item.maskedOverflow.length > 0
      || item.redundantHomeReturns > 0
      || item.navActivationShift > 0.5
      || item.activeNavHasCurrent === false
      || item.mainLandmarkCount > 1
      || item.stickyHeaderOverlap === true
      || (item.editionWorkspaceGeometryMismatch?.length ?? 0) > 0
      || (
        Array.from(expectedAdminSections.entries()).some(([suffix, title]) => (
          item.screenshotPath.endsWith(`${suffix}.png`)
          && item.adminLocalSection !== title
        ))
      )
      || (
        item.viewportWidth >= 1024
        && Array.from(expectedAdminSections.keys()).some((suffix) => (
          item.screenshotPath.endsWith(`${suffix}.png`)
        ))
        && item.adminLocalNav.length === 0
      )
      || item.adminNavOverlap.length > 0
      || (
        Array.from(expectedEditionWorkspaceTabs.entries()).some(([suffix, label]) => (
          item.screenshotPath.endsWith(`${suffix}.png`)
          && item.editionWorkspaceTab !== label
        ))
      )
      || (
        item.viewportWidth >= 1024
        && groupedAdminScreenshotSuffixes.some((suffix) => (
          item.screenshotPath.endsWith(`${suffix}.png`)
        ))
        && (
          JSON.stringify(item.adminLocalGroups) !== JSON.stringify(adminManagementGroups)
          || JSON.stringify(item.adminLocalNav) !== JSON.stringify(adminManagementItems)
        )
      )
      || (
        item.screenshotPath.endsWith('admin_demo-admin-profile-1920.png')
        && item.workspaceHeaderWidth !== 1680
      )
      || (
        item.screenshotPath.endsWith('admin_demo-admin-profile-1920.png')
        && item.messageStyle?.text !== '没有需要保存的修改'
      )
      || (
        item.adminDrawer !== null
        && item.adminDrawer !== undefined
        && (
          !item.adminDrawer.fitsViewport
          || item.adminDrawer.itemCount === 0
        )
      )
      || (
        item.adminDrawer !== null
        && item.adminDrawer !== undefined
        && expectedGroupedDrawerSuffixes.some((suffix) => (
          item.screenshotPath.endsWith(`${suffix}.png`)
        ))
        && (
          JSON.stringify(item.adminDrawer.groups) !== JSON.stringify(adminManagementGroups)
          || item.adminDrawer.itemCount !== adminManagementItems.length
        )
      )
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
      screenshotPath: item.screenshotPath,
      width: item.viewportWidth,
      workspaceShell: item.workspaceShell,
      workspaceHeaderWidth: item.workspaceHeaderWidth,
      redundantHomeReturns: item.redundantHomeReturns,
      navActivationShift: item.navActivationShift,
      messageStyle: item.messageStyle ?? null,
      messageScreenshotPath: item.messageScreenshotPath ?? null,
      pageOverflow: item.pageOverflow,
      shortButtons: item.shortButtons,
      role: item.role,
      nav: item.nav,
      adminLocalSection: item.adminLocalSection,
      adminLocalGroups: item.adminLocalGroups,
      editionWorkspaceTab: item.editionWorkspaceTab,
      editionWorkspaceGeometryMismatch: item.editionWorkspaceGeometryMismatch ?? [],
      adminLocalNav: item.adminLocalNav,
      adminNavOverlap: item.adminNavOverlap,
      adminDrawer: item.adminDrawer ?? null,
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
