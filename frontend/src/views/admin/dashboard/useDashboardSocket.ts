/**
 * 管理员平台运行总览大屏的实时数据组合式函数。
 *
 * 职责与边界：
 * 1. 先通过 `getDashboardOverview` 拉取一次 HTTP 快照，再申请一次性票据
 *    (`createDashboardTicket`) 建立 `/ws/dashboard?ticket=...` WebSocket 连接；
 *    票据只放在查询参数中，Access Token 不进入 URL。
 * 2. 只接受通过协议结构校验（`version === 1` 且字段类型匹配）的推送消息，
 *    非法消息直接忽略且不续心跳，防止伪造或残缺数据污染当前快照。
 * 3. 心跳超时 75 秒（每 5 秒检查一次）、建连首消息超时 12 秒；断线后按
 *    1 秒为基数、上限 30 秒的指数退避重连，重连时先刷新 HTTP 快照再重建连接。
 * 4. HTTP 403 或 WebSocket 关闭码 4403 进入 `forbidden` 终态，停止一切重连；
 *    已持有快照时失败只把状态切到 `reconnecting`，页面继续展示旧数据。
 * 5. 浏览器后台标签页定时器可能被节流，切回前台时立即补检心跳与重连状态。
 * 6. 组件卸载时自动调用 `stop()` 清理定时器、监听器和连接，避免泄漏。
 */
// 引入组件卸载钩子与响应式引用。
import { onBeforeUnmount, ref } from 'vue'
// 引入统一 API 错误类型与错误文案提取函数。
import { ApiError, getApiErrorMessage } from '../../../api/request'
// 引入总览快照与 WebSocket 票据接口封装。
import { createDashboardTicket, getDashboardOverview } from '../../../api/dashboard'
// 仅引入大屏相关类型，编译后会被擦除。
import type {
  // 连接状态机取值类型。
  DashboardConnectionState,
  // 总览快照类型。
  DashboardOverview,
  // WebSocket 推送消息联合类型。
  DashboardWebSocketMessage,
} from '../../../types/dashboard'

/** 超过该时长未收到任何通过协议校验的消息，即判定当前连接已失活。 */
const HEARTBEAT_TIMEOUT_MS = 75_000
/** 建立 WebSocket 后等待首条合法消息的最长时间，超时会主动关闭并重连。 */
const CONNECT_TIMEOUT_MS = 12_000
/** 重连指数退避的起始延迟。 */
const RECONNECT_BASE_DELAY_MS = 1_000
/** 重连指数退避的最大延迟。 */
const RECONNECT_MAX_DELAY_MS = 30_000

/** 运行时类型守卫：判断未知值是否为非 null 的普通对象，用于安全读取 JSON 字段。 */
function isRecord(value: unknown): value is Record<string, unknown> {
  // 只有非 null 的对象才能安全地按属性名读取字段。
  return typeof value === 'object' && value !== null
}

/**
 * 对总览快照做轻量结构校验。
 *
 * 只检查顶层字段是否存在且类型正确，不逐项校验数组元素与嵌套对象的每个字段；
 * 目的是拒绝结构明显残缺的推送，避免半成品数据整体替换现有快照。
 */
function isDashboardOverview(value: unknown): value is DashboardOverview {
  // 先确认是对象，避免对 null 或原始类型读取属性。
  if (!isRecord(value)) {
    // 不是对象，直接判定为不合法的总览快照。
    return false
  }

  // 顶层字段类型全部符合才通过，任一字段缺失或类型错误都拒绝。
  return (
    // 快照生成时间必须是字符串。
    typeof value.generated_at === 'string' &&
    // 数据来源标识必须是字符串。
    typeof value.data_source === 'string' &&
    // 核心指标必须是对象。
    isRecord(value.summary) &&
    // 赛事运行摘要必须是对象。
    isRecord(value.contest_operations) &&
    // 省份学校分布必须是数组。
    Array.isArray(value.province_schools) &&
    // 用户角色分布必须是数组。
    Array.isArray(value.user_roles) &&
    // 近期报名截止列表必须是数组。
    Array.isArray(value.upcoming_deadlines)
  )
}

/**
 * 校验 WebSocket 推送消息是否符合当前协议（`version === 1`）。
 *
 * - `CONNECTED`：要求 `data` 严格为 null 且 `generated_at` 为字符串；
 * - `DASHBOARD_OVERVIEW`：要求 `generated_at` 为字符串且 `data` 通过总览结构校验；
 * - 其他类型或版本不匹配一律返回 false，调用方会静默忽略该消息。
 */
function isDashboardWebSocketMessage(
  value: unknown,
): value is DashboardWebSocketMessage {
  // 必须是对象且协议版本为 1，否则视为不兼容消息直接拒绝。
  if (!isRecord(value) || value.version !== 1) {
    // 不是对象或协议版本不匹配，判定为不合法消息。
    return false
  }

  // 连接确认消息：data 必须严格为 null，且 generated_at 为字符串。
  if (value.type === 'CONNECTED') {
    return value.data === null && typeof value.generated_at === 'string'
  }

  // 总览快照消息：generated_at 为字符串且 data 通过总览结构校验。
  if (value.type === 'DASHBOARD_OVERVIEW') {
    return (
      // 生成时间必须是字符串。
      typeof value.generated_at === 'string' &&
      // data 必须是结构合法的总览快照。
      isDashboardOverview(value.data)
    )
  }

  // 其他消息类型一律不接受。
  return false
}

/**
 * 创建大屏实时数据订阅状态。
 *
 * 首次加载由调用方在挂载时调用 `start()`；组件卸载时内部注册的
 * `onBeforeUnmount(stop)` 会自动清理连接、定时器和可见性监听。
 *
 * @returns 响应式状态与生命周期控制方法：
 * - `snapshot`：最近一次合法的总览快照，失败重连期间保留旧值；
 * - `connectionState`：当前连接状态机状态；
 * - `errorMessage`：最近一次加载或刷新失败的可展示文案；
 * - `lastValidAt`：最近一次有效数据到达的本地时间戳（毫秒）；
 * - `start`：启动首次加载并建立连接，幂等；
 * - `retry`：手动重试，重新拉取快照并在成功后重建连接；
 * - `stop`：停止订阅并清理所有资源，状态回到 `idle`。
 */
export function useDashboardSocket() {
  /** 最近一次合法快照；重连或刷新失败时不清空，供页面降级展示旧数据。 */
  const snapshot = ref<DashboardOverview | null>(null)
  /** 连接状态机当前状态，驱动页面加载态、错误态与降级提示。 */
  const connectionState = ref<DashboardConnectionState>('idle')
  /** 最近一次失败的用户可读文案，成功加载或收到合法消息后清空。 */
  const errorMessage = ref<string | null>(null)
  /** 最近一次有效数据时间戳（毫秒）：HTTP 快照成功或合法推送到达时更新。 */
  const lastValidAt = ref<number | null>(null)

  /** 生命周期开关；`stop()` 后置为 false，使所有异步回调不再写入状态。 */
  let active = false
  /** 当前 WebSocket 实例；每次重建前会解绑回调并关闭旧实例。 */
  let socket: WebSocket | null = null
  /** 重连定时器句柄，同一时刻最多存在一个待触发的重连任务。 */
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  /** 心跳检查定时器句柄，每 5 秒检查一次是否超时。 */
  let heartbeatTimer: ReturnType<typeof setInterval> | null = null
  /** 建连首消息超时定时器句柄。 */
  let connectTimer: ReturnType<typeof setTimeout> | null = null
  /** 当前连续重连次数，用于计算指数退避延迟；收到合法消息后归零。 */
  let reconnectAttempt = 0
  /** 最近一次收到合法消息（或创建连接）的本地时间戳，用于心跳超时判断。 */
  let lastMessageAt = 0
  /** 是否已注册 `visibilitychange` 监听，避免重复绑定。 */
  let visibilityListening = false
  /** 重连流程重入锁：防止 HTTP 刷新与建连尚未结束时被重复触发。 */
  let reconnectRunning = false

  /** 取消尚未触发的重连定时器（若存在）。 */
  function clearReconnectTimer() {
    // 只有确实存在待执行定时器时才清理。
    if (reconnectTimer !== null) {
      // 取消 setTimeout，避免旧的重连任务继续触发。
      clearTimeout(reconnectTimer)
      // 清空句柄，表示当前没有待执行的重连。
      reconnectTimer = null
    }
  }

  /** 停止心跳检查定时器（若存在）。 */
  function stopHeartbeat() {
    // 只有存在心跳定时器时才需要停止。
    if (heartbeatTimer !== null) {
      // 清除 setInterval，停止周期性心跳检查。
      clearInterval(heartbeatTimer)
      // 清空句柄，表示当前没有心跳检查任务。
      heartbeatTimer = null
    }
  }

  /** 取消建连首消息超时定时器（若存在）。 */
  function clearConnectTimer() {
    // 只有存在建连超时定时器时才需要清理。
    if (connectTimer !== null) {
      // 取消 setTimeout，避免建连成功后仍触发超时重连。
      clearTimeout(connectTimer)
      // 清空句柄，表示当前没有建连超时任务。
      connectTimer = null
    }
  }

  /**
   * 安全关闭当前 WebSocket 并清空引用。
   *
   * 先解绑所有事件回调再调用 `close(1000, ...)`，确保旧连接关闭时不会再次
   * 触发 `onclose` 里的重连调度；仅在 CONNECTING 或 OPEN 状态下才主动关闭，
   * 避免对已关闭实例重复 close 产生异常。同时清理建连超时定时器。
   */
  function closeSocket() {
    // 先取消建连超时定时器，防止关闭后旧超时回调再触发重连。
    clearConnectTimer()
    // 没有活动连接时无需继续关闭。
    if (!socket) {
      // 没有活动连接可关闭，直接返回。
      return
    }

    // 暂存当前连接，后续先把模块级引用置空再解绑回调。
    const current = socket
    // 先清空引用，让旧连接的回调不再被当作当前连接。
    socket = null
    // 解绑 onopen，避免旧连接打开事件影响新状态。
    current.onopen = null
    // 解绑 onmessage，避免旧连接消息继续写入快照。
    current.onmessage = null
    // 解绑 onerror，避免旧连接错误触发重连。
    current.onerror = null
    // 解绑 onclose，避免主动关闭时再次进入断线重连逻辑。
    current.onclose = null

    // 仅在连接中或已打开状态才主动关闭，已关闭实例重复 close 可能抛错。
    if (
      // 正在建立连接。
      current.readyState === WebSocket.CONNECTING ||
      // 已成功打开连接。
      current.readyState === WebSocket.OPEN
    ) {
      // 以正常关闭码 1000 关闭，并附带仅用于调试的原因文案。
      current.close(1000, '页面已关闭')
    }
  }

  /**
   * 统一处理 HTTP 请求失败（总览快照或票据申请）。
   *
   * - HTTP 403：进入 `forbidden` 终态，后续不再调度重连；
   * - 其他错误：生成可展示文案；尚无快照时置为 `error`（页面显示错误态），
   *   已有快照时置为 `reconnecting`（保留旧数据并提示降级）。
   *
   * @param error 捕获到的异常
   * @param initial 是否为首次加载，仅影响兜底错误文案
   * @returns 固定返回 false，表示本次加载未成功
   */
  function handleApiFailure(error: unknown, initial: boolean): boolean {
    // 403 表示后端拒绝访问：进入无权限终态，后续不再自动重连。
    if (error instanceof ApiError && error.status === 403) {
      // 记录无权限状态，页面据此隐藏重试按钮。
      connectionState.value = 'forbidden'
      // 给出明确的无权限提示文案。
      errorMessage.value = '当前账号没有平台大屏访问权限'
      // 本次加载失败，通知调用方不要继续建连或重连。
      return false
    }

    // 其他错误统一提取可展示文案，按首次加载或刷新区分兜底提示。
    errorMessage.value = getApiErrorMessage(
      // 原始异常对象。
      error,
      // 首次加载失败与刷新失败使用不同默认文案。
      initial ? '大屏数据加载失败' : '大屏数据刷新失败',
    )

    // 尚无任何快照可展示时进入错误态，页面显示整屏错误。
    if (!snapshot.value) {
      connectionState.value = 'error'
    } else {
      // 已有旧快照时保留数据并标记重连中，页面展示降级提示。
      connectionState.value = 'reconnecting'
    }

    // 本次加载失败，通知调用方不要继续建连或重连。
    return false
  }

  /**
   * 通过 HTTP 加载一次总览快照。
   *
   * 请求返回后会检查 `active`，若页面已停止则丢弃结果，避免异步回调在停止后
   * 继续修改状态。成功时更新快照与有效时间并清空错误；失败时交由
   * `handleApiFailure` 决定状态。
   *
   * @param initial 为 true 时先把状态置为 `loading`（首次加载/手动重试）
   * @returns 是否成功拿到快照；已停止或失败时返回 false
   */
  async function loadSnapshot(initial: boolean): Promise<boolean> {
    // 首次加载或手动重试时先切到 loading，让页面显示加载动画。
    if (initial) {
      connectionState.value = 'loading'
    }

    try {
      // 调用 HTTP 接口获取服务端聚合的总览快照。
      const data = await getDashboardOverview()
      // 请求返回期间若已 stop()，丢弃结果，避免停止后仍改写状态。
      if (!active) {
        // 页面已停止，丢弃本次快照结果。
        return false
      }

      // 用新快照整体替换当前数据。
      snapshot.value = data
      // 记录本次有效数据到达时间，供页面判断数据新鲜度。
      lastValidAt.value = Date.now()
      // 加载成功，清空之前的错误提示。
      errorMessage.value = null
      // 返回成功，调用方据此决定是否建立 WebSocket。
      return true
    } catch (error) {
      // 请求失败且期间已停止时同样直接丢弃，不更新任何状态。
      if (!active) {
        // 页面已停止，不再更新错误状态。
        return false
      }

      // 交由统一失败处理决定 forbidden/error/reconnecting 状态并生成文案。
      return handleApiFailure(error, initial)
    }
  }

  /**
   * 调度下一次重连。
   *
   * 已停止、处于 `forbidden` 或已有待执行定时器时不重复调度。延迟按
   * `min(30s, 1s * 2^min(attempt, 5))` 指数增长，最多放大到第 5 次尝试，
   * 同时自增重连计数并先把状态置为 `reconnecting`。
   */
  function scheduleReconnect() {
    // 已停止、无权限终态或已有待执行定时器时不再重复调度。
    if (!active || connectionState.value === 'forbidden' || reconnectTimer) {
      // 不满足调度条件，直接返回。
      return
    }

    // 指数退避延迟：以 1 秒为基数，每次重试翻倍，最多按第 5 次尝试计算并封顶 30 秒。
    const delay = Math.min(
      // 最大延迟上限 30 秒。
      RECONNECT_MAX_DELAY_MS,
      // 1s * 2^(min(attempt, 5))，attempt 超过 5 后不再继续翻倍。
      RECONNECT_BASE_DELAY_MS * 2 ** Math.min(reconnectAttempt, 5),
    )
    // 记录本次重连尝试，下一次延迟会继续增大。
    reconnectAttempt += 1
    // 先把状态切到重连中，让界面提示正在恢复。
    connectionState.value = 'reconnecting'

    // 延迟结束后执行一次重连。
    reconnectTimer = setTimeout(() => {
      // 定时器已触发，先清空句柄，允许后续再次调度。
      reconnectTimer = null
      // 调用重连流程（返回 Promise，这里不等待，用 void 表明有意忽略）。
      void reconnect()
    }, delay)
  }

  /**
   * 执行一次重连：先刷新 HTTP 快照，成功后再重建 WebSocket。
   *
   * 使用 `reconnectRunning` 防止并发重入；若刷新失败则继续按退避策略调度。
   * 中途若已停止或进入 `forbidden` 则直接退出，不再建立连接。
   * `finally` 保证重入锁在任何分支都会释放。
   */
  async function reconnect() {
    // 已停止、无权限终态或已有重连流程进行中时直接退出，防止并发重入。
    if (!active || connectionState.value === 'forbidden' || reconnectRunning) {
      // 不满足重连条件，直接返回。
      return
    }

    // 上锁，避免重连期间的异步等待被再次触发。
    reconnectRunning = true
    try {
      // 先通过 HTTP 刷新一次快照（不切 loading，保留旧数据展示）。
      const loaded = await loadSnapshot(false)
      // 读取刷新后的最新状态，供后续判断是否已进入终态。
      const currentState = connectionState.value as DashboardConnectionState
      // 刷新期间若已停止或进入无权限终态，则不再继续建连。
      if (!active || currentState === 'forbidden') {
        // 已停止或无权限，放弃本次重连。
        return
      }

      // 快照刷新失败时继续按退避策略安排下一次重连。
      if (!loaded) {
        scheduleReconnect()
        // 刷新失败，不再继续建立连接。
        return
      }

      // 刷新成功后重新申请票据并建立 WebSocket 连接。
      await openSocket()
    } finally {
      // 无论成功、失败还是提前返回，都释放重入锁。
      reconnectRunning = false
    }
  }

  /**
   * 心跳超时检查：仅在 `connected` 或 `connecting` 状态下生效。
   *
   * 若距离最近一次合法消息（或建连时刻）已超过 75 秒，则判定连接失活：
   * 置为 `reconnecting`、关闭当前连接并调度重连。
   */
  function checkHeartbeatTimeout() {
    if (
      // 已停止时不做心跳检查。
      !active ||
      // 仅在已连接或连接中状态下检查心跳，其余状态由各自流程处理。
      (connectionState.value !== 'connected' && connectionState.value !== 'connecting') ||
      // 距最近一次合法消息未超过 75 秒，连接仍然健康。
      Date.now() - lastMessageAt <= HEARTBEAT_TIMEOUT_MS
    ) {
      // 连接仍健康或状态不适用，无需处理超时。
      return
    }

    // 超时判定连接失活，先标记为重连中并保留旧快照。
    connectionState.value = 'reconnecting'
    // 关闭当前失活连接，避免僵尸连接继续占用。
    closeSocket()
    // 按退避策略调度下一次重连。
    scheduleReconnect()
  }

  /** 启动心跳检查定时器，每 5 秒调用一次 `checkHeartbeatTimeout`（会先清掉旧定时器）。 */
  function startHeartbeat() {
    // 先清掉可能存在的旧定时器，保证同一时刻只有一个心跳检查任务。
    stopHeartbeat()
    // 每 5 秒检查一次心跳是否超时。
    heartbeatTimer = setInterval(checkHeartbeatTimeout, 5_000)
  }

  /**
   * 页面可见性变化处理：仅在页面切回可见且订阅仍处于激活状态时执行。
   *
   * 后台标签页的定时器可能被浏览器节流，切回前台时立即检查一次心跳，
   * 若处于 `reconnecting` 且既无待执行重连定时器也无进行中的重连流程，
   * 则补一次重连调度。
   */
  function handleVisibilityChange() {
    // 非激活状态、非浏览器环境或页面仍不可见时不做处理。
    if (!active || typeof document === 'undefined' || document.visibilityState !== 'visible') {
      // 不满足可见性处理条件，直接返回。
      return
    }

    // 后台标签页的定时器可能被浏览器节流，切回前台时立即检查一次心跳和重连状态。
    checkHeartbeatTimeout()
    // 处于重连中且没有待执行定时器、也没有进行中的重连流程时，补一次重连调度。
    if (connectionState.value === 'reconnecting' && !reconnectTimer && !reconnectRunning) {
      scheduleReconnect()
    }
  }

  /** 注册 `visibilitychange` 监听（非浏览器环境或已注册时跳过）。 */
  function attachVisibilityListener() {
    // 已注册过或非浏览器环境时跳过，避免重复绑定。
    if (visibilityListening || typeof document === 'undefined') {
      // 无需重复注册监听。
      return
    }
    // 监听标签页可见性变化，切回前台时补检心跳与重连。
    document.addEventListener('visibilitychange', handleVisibilityChange)
    // 标记已注册，防止后续重复绑定。
    visibilityListening = true
  }

  /** 移除 `visibilitychange` 监听并重置标记，避免卸载后残留监听器。 */
  function detachVisibilityListener() {
    // 未注册或非浏览器环境时无需移除。
    if (!visibilityListening || typeof document === 'undefined') {
      // 没有已注册的监听需要移除。
      return
    }
    // 移除可见性监听，避免组件卸载后仍被回调。
    document.removeEventListener('visibilitychange', handleVisibilityChange)
    // 重置标记，允许重新挂载时再次注册。
    visibilityListening = false
  }

  /**
   * 处理 WebSocket 消息事件。
   *
   * 非激活状态、非字符串消息、JSON 解析失败或未通过协议校验的消息都会被
   * 静默忽略，且不会续期心跳。通过校验后：刷新 `lastMessageAt` 并清除建连
   * 超时定时器、更新 `lastValidAt`、置为 `connected`、重置重连计数并清空错误；
   * 若为 `DASHBOARD_OVERVIEW` 则整体替换当前快照，`CONNECTED` 仅用于确认连接。
   */
  function handleSocketMessage(event: MessageEvent<unknown>) {
    // 已停止或消息内容不是字符串时直接忽略。
    if (!active || typeof event.data !== 'string') {
      // 忽略本次消息事件。
      return
    }

    // 声明解析结果变量，后续由 JSON.parse 赋值。
    let payload: unknown
    try {
      // 尝试把推送文本解析为 JSON 对象。
      payload = JSON.parse(event.data)
    } catch {
      // JSON 解析失败（非法消息）直接忽略，不续期心跳。
      return
    }

    // 未通过协议结构校验的消息一律忽略，防止污染当前快照。
    if (!isDashboardWebSocketMessage(payload)) {
      // 协议校验不通过，忽略该消息。
      return
    }

    // 只有通过协议校验的消息才续心跳，非法消息不能让页面误以为连接仍然存活。
    lastMessageAt = Date.now()
    // 收到合法消息说明连接已建立成功，取消建连首消息超时定时器。
    clearConnectTimer()
    // 记录有效数据到达时间，供页面展示数据新鲜度。
    lastValidAt.value = Date.now()
    // 连接已确认可用，状态切到 connected。
    connectionState.value = 'connected'
    // 连接恢复正常，重连计数归零，下次断线重新从 1 秒开始退避。
    reconnectAttempt = 0
    // 清空之前的错误提示。
    errorMessage.value = null

    // 仅总览快照消息需要替换页面数据；CONNECTED 只用于确认连接。
    if (payload.type === 'DASHBOARD_OVERVIEW') {
      // 用推送的完整快照整体替换当前数据。
      snapshot.value = payload.data
    }
  }

  /**
   * 申请票据并建立新的 WebSocket 连接。
   *
   * 流程：清理旧的重连定时器与旧连接 -> 置为 `connecting` -> 申请一次性票据
   * -> 根据当前页面协议选择 `ws:` 或 `wss:`，把 `encodeURIComponent` 后的
   * 票据拼入 `/ws/dashboard?ticket=...` -> 创建连接并启动 12 秒首消息超时。
   *
   * - `onopen`：记录时间并启动心跳（仅当仍是当前连接）；
   * - `onmessage`：统一交由 `handleSocketMessage` 校验处理；
   * - `onclose`：清理定时器；关闭码 4403 表示无权限，进入 `forbidden` 且不重连；
   *   其他情况进入 `reconnecting` 并按退避调度重连；
   * - 票据申请或建连抛错：交给 `handleApiFailure` 更新状态并调度重连。
   */
  async function openSocket() {
    // 已停止时不再发起新连接。
    if (!active) {
      // 页面已停止，放弃建连。
      return
    }

    // 建连前清掉待执行的重连定时器，避免重复触发。
    clearReconnectTimer()
    // 关闭可能仍存在的旧连接，保证同一时刻只有一个活动 WebSocket。
    closeSocket()
    // 进入连接中状态，界面提示正在更新数据。
    connectionState.value = 'connecting'
    // 清理上一次的错误提示。
    errorMessage.value = null

    try {
      // 先向后端申请一次性 WebSocket 握手票据。
      const ticket = await createDashboardTicket()
      // 票据申请期间若已停止，则直接放弃建连。
      if (!active) {
        // 已停止，不再使用刚申请的票据建立连接。
        return
      }

      // HTTPS 页面用 wss，本地 HTTP 开发用 ws。
      const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
      // 拼接 WebSocket 地址：票据经 URL 编码后放在查询参数，Access Token 不进入 URL。
      const url = `${protocol}//${window.location.host}/ws/dashboard?ticket=${encodeURIComponent(ticket.ticket)}`
      // 创建新的 WebSocket 连接实例。
      const nextSocket = new WebSocket(url)
      // 记录为当前连接，供各回调判断是否仍是同一条连接。
      socket = nextSocket
      // 以当前时刻作为心跳计时起点，直到收到首条合法消息。
      lastMessageAt = Date.now()

      // 建连首消息超时：若超时前仍未进入 connected 且连接未被替换，则关闭并重连。
      clearConnectTimer()
      // 启动 12 秒首消息超时定时器。
      connectTimer = setTimeout(() => {
        // 定时器已触发，清空句柄。
        connectTimer = null
        if (
          // 页面已停止。
          !active ||
          // 当前连接已被新连接替换。
          socket !== nextSocket ||
          // 已经成功收到合法消息进入 connected。
          connectionState.value === 'connected'
        ) {
          // 页面已停止、连接已替换或已连接成功，无需做超时处理。
          return
        }
        // 超时未收到合法消息，标记为重连中。
        connectionState.value = 'reconnecting'
        // 关闭这条超时的连接。
        closeSocket()
        // 按退避策略安排下一次重连。
        scheduleReconnect()
      }, CONNECT_TIMEOUT_MS)

      // 连接打开回调：仅在页面激活且仍是当前连接时启动心跳。
      nextSocket.onopen = () => {
        if (active && socket === nextSocket) {
          // 以连接成功时刻作为心跳起点。
          lastMessageAt = Date.now()
          // 启动每 5 秒一次的心跳超时检查。
          startHeartbeat()
        }
      }

      // 消息回调：统一交给 handleSocketMessage 做 JSON 解析与协议校验。
      nextSocket.onmessage = handleSocketMessage

      // 连接关闭回调：清理定时器并按关闭码决定是否重连。
      nextSocket.onclose = (event) => {
        // 如果关闭的正是当前连接，则清空引用。
        if (socket === nextSocket) {
          socket = null
        }
        // 关闭建连首消息超时定时器。
        clearConnectTimer()
        // 停止心跳检查定时器。
        stopHeartbeat()

        // 页面已停止时不再处理重连。
        if (!active) {
          // 已停止，忽略本次关闭事件。
          return
        }

        // 关闭码 4403 表示后端判定无权限：进入终态且不再重连。
        if (event.code === 4403) {
          // 进入无权限终态，页面据此隐藏重试入口。
          connectionState.value = 'forbidden'
          // 给出明确的无权限提示文案。
          errorMessage.value = '当前账号没有平台大屏访问权限'
          // 无权限终态，不调度重连。
          return
        }

        // 其他关闭原因视为临时断线，标记重连中并调度重连。
        connectionState.value = 'reconnecting'
        scheduleReconnect()
      }
    } catch (error) {
      // 票据申请失败或创建连接抛错，且页面已停止时直接忽略。
      if (!active) {
        // 已停止，忽略异常且不再调度重连。
        return
      }

      // 统一处理失败状态：无快照时按首次加载兜底文案，否则按刷新失败处理。
      handleApiFailure(error, snapshot.value === null)
      // 失败后按退避策略安排下一次重连。
      scheduleReconnect()
    }
  }

  /**
   * 启动大屏订阅：幂等，重复调用不会重复建连。
   *
   * 挂载可见性监听并重置重连计数与错误后，先加载首次快照；只有加载成功才会
   * 建立 WebSocket。首次加载失败时状态由 `loadSnapshot`/`handleApiFailure`
   * 决定（`error` 或 `forbidden`），页面通过错误态的重试按钮调用 `retry()`。
   */
  async function start() {
    // 已处于激活状态时直接返回，保证 start 幂等。
    if (active) {
      // 已经启动过，不重复初始化。
      return
    }

    // 标记生命周期激活，后续异步回调才会写入状态。
    active = true
    // 挂载页面可见性监听，切回前台时可补检心跳。
    attachVisibilityListener()
    // 重置重连计数，从初始退避延迟开始。
    reconnectAttempt = 0
    // 清空历史错误提示。
    errorMessage.value = null
    // 首次通过 HTTP 加载快照（会先把状态置为 loading）。
    const loaded = await loadSnapshot(true)

    // 加载期间若已停止或加载失败，则不建立 WebSocket。
    if (!active || !loaded) {
      // 已停止或快照加载失败，不继续建立实时连接。
      return
    }

    // 首次快照加载成功后申请票据并建立实时连接。
    await openSocket()
  }

  /**
   * 手动重试：重新加载快照，成功后再建立 WebSocket。
   *
   * 若此前已 `stop()`，会重新激活生命周期并补挂可见性监听。与 `start` 不同，
   * 本方法允许在已有状态下再次调用；加载失败时不会主动调度重连，由页面继续
   * 提供重试入口。
   */
  async function retry() {
    // 若之前调用过 stop()，这里重新激活生命周期。
    if (!active) {
      active = true
    }

    // 确保可见性监听已挂载。
    attachVisibilityListener()
    // 手动重试视为重新开始，重置重连计数。
    reconnectAttempt = 0
    // 清空旧错误提示。
    errorMessage.value = null
    // 重新通过 HTTP 加载快照（状态切回 loading）。
    const loaded = await loadSnapshot(true)

    // 只有加载成功才建立 WebSocket；失败时由页面继续提供重试按钮。
    if (loaded) {
      await openSocket()
    }
  }

  /**
   * 停止订阅并释放全部资源：标记失活、移除可见性监听、清理重连/建连/心跳
   * 定时器并关闭当前连接，最后把状态复位为 `idle`。已注册为组件卸载钩子。
   */
  function stop() {
    // 标记失活，让所有异步回调不再写入状态。
    active = false
    // 移除页面可见性监听，避免卸载后残留。
    detachVisibilityListener()
    // 取消待执行的重连定时器。
    clearReconnectTimer()
    // 取消建连首消息超时定时器。
    clearConnectTimer()
    // 停止心跳检查定时器。
    stopHeartbeat()
    // 关闭当前 WebSocket 连接。
    closeSocket()
    // 状态复位为 idle。
    connectionState.value = 'idle'
  }

  // 组件卸载时自动执行 stop，清理定时器、监听器与连接。
  onBeforeUnmount(stop)

  return {
    // 最近一次合法总览快照。
    snapshot,
    // 当前连接状态机状态。
    connectionState,
    // 最近一次失败文案。
    errorMessage,
    // 最近一次有效数据时间戳。
    lastValidAt,
    // 启动首次加载与连接。
    start,
    // 手动重试。
    retry,
    // 停止订阅并清理资源。
    stop,
  }
}
