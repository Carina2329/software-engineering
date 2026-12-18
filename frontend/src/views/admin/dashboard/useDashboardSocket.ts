import { onBeforeUnmount, ref } from 'vue'
import { ApiError, getApiErrorMessage } from '../../../api/request'
import { createDashboardTicket, getDashboardOverview } from '../../../api/dashboard'
import type {
  DashboardConnectionState,
  DashboardOverview,
  DashboardWebSocketMessage,
} from '../../../types/dashboard'

const HEARTBEAT_TIMEOUT_MS = 75_000
const CONNECT_TIMEOUT_MS = 12_000
const RECONNECT_BASE_DELAY_MS = 1_000
const RECONNECT_MAX_DELAY_MS = 30_000

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null
}

function isDashboardOverview(value: unknown): value is DashboardOverview {
  if (!isRecord(value)) {
    return false
  }

  return (
    typeof value.generated_at === 'string' &&
    typeof value.data_source === 'string' &&
    isRecord(value.summary) &&
    isRecord(value.contest_operations) &&
    Array.isArray(value.province_schools) &&
    Array.isArray(value.user_roles) &&
    Array.isArray(value.upcoming_deadlines)
  )
}

function isDashboardWebSocketMessage(
  value: unknown,
): value is DashboardWebSocketMessage {
  if (!isRecord(value) || value.version !== 1) {
    return false
  }

  if (value.type === 'CONNECTED') {
    return value.data === null && typeof value.generated_at === 'string'
  }

  if (value.type === 'DASHBOARD_OVERVIEW') {
    return (
      typeof value.generated_at === 'string' &&
      isDashboardOverview(value.data)
    )
  }

  return false
}

export function useDashboardSocket() {
  const snapshot = ref<DashboardOverview | null>(null)
  const connectionState = ref<DashboardConnectionState>('idle')
  const errorMessage = ref<string | null>(null)
  const lastValidAt = ref<number | null>(null)

  let active = false
  let socket: WebSocket | null = null
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null
  let heartbeatTimer: ReturnType<typeof setInterval> | null = null
  let connectTimer: ReturnType<typeof setTimeout> | null = null
  let reconnectAttempt = 0
  let lastMessageAt = 0
  let visibilityListening = false
  let reconnectRunning = false

  function clearReconnectTimer() {
    if (reconnectTimer !== null) {
      clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function stopHeartbeat() {
    if (heartbeatTimer !== null) {
      clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
  }

  function clearConnectTimer() {
    if (connectTimer !== null) {
      clearTimeout(connectTimer)
      connectTimer = null
    }
  }

  function closeSocket() {
    clearConnectTimer()
    if (!socket) {
      return
    }

    const current = socket
    socket = null
    current.onopen = null
    current.onmessage = null
    current.onerror = null
    current.onclose = null

    if (
      current.readyState === WebSocket.CONNECTING ||
      current.readyState === WebSocket.OPEN
    ) {
      current.close(1000, '页面已关闭')
    }
  }

  function handleApiFailure(error: unknown, initial: boolean): boolean {
    if (error instanceof ApiError && error.status === 403) {
      connectionState.value = 'forbidden'
      errorMessage.value = '当前账号没有平台大屏访问权限'
      return false
    }

    errorMessage.value = getApiErrorMessage(
      error,
      initial ? '大屏数据加载失败' : '大屏数据刷新失败',
    )

    if (!snapshot.value) {
      connectionState.value = 'error'
    } else {
      connectionState.value = 'reconnecting'
    }

    return false
  }

  async function loadSnapshot(initial: boolean): Promise<boolean> {
    if (initial) {
      connectionState.value = 'loading'
    }

    try {
      const data = await getDashboardOverview()
      if (!active) {
        return false
      }

      snapshot.value = data
      lastValidAt.value = Date.now()
      errorMessage.value = null
      return true
    } catch (error) {
      if (!active) {
        return false
      }

      return handleApiFailure(error, initial)
    }
  }

  function scheduleReconnect() {
    if (!active || connectionState.value === 'forbidden' || reconnectTimer) {
      return
    }

    const delay = Math.min(
      RECONNECT_MAX_DELAY_MS,
      RECONNECT_BASE_DELAY_MS * 2 ** Math.min(reconnectAttempt, 5),
    )
    reconnectAttempt += 1
    connectionState.value = 'reconnecting'

    reconnectTimer = setTimeout(() => {
      reconnectTimer = null
      void reconnect()
    }, delay)
  }

  async function reconnect() {
    if (!active || connectionState.value === 'forbidden' || reconnectRunning) {
      return
    }

    reconnectRunning = true
    try {
      const loaded = await loadSnapshot(false)
      const currentState = connectionState.value as DashboardConnectionState
      if (!active || currentState === 'forbidden') {
        return
      }

      if (!loaded) {
        scheduleReconnect()
        return
      }

      await openSocket()
    } finally {
      reconnectRunning = false
    }
  }

  function checkHeartbeatTimeout() {
    if (
      !active ||
      (connectionState.value !== 'connected' && connectionState.value !== 'connecting') ||
      Date.now() - lastMessageAt <= HEARTBEAT_TIMEOUT_MS
    ) {
      return
    }

    connectionState.value = 'reconnecting'
    closeSocket()
    scheduleReconnect()
  }

  function startHeartbeat() {
    stopHeartbeat()
    heartbeatTimer = setInterval(checkHeartbeatTimeout, 5_000)
  }

  function handleVisibilityChange() {
    if (!active || typeof document === 'undefined' || document.visibilityState !== 'visible') {
      return
    }

    // 后台标签页的定时器可能被浏览器节流，切回前台时立即检查一次心跳和重连状态。
    checkHeartbeatTimeout()
    if (connectionState.value === 'reconnecting' && !reconnectTimer && !reconnectRunning) {
      scheduleReconnect()
    }
  }

  function attachVisibilityListener() {
    if (visibilityListening || typeof document === 'undefined') {
      return
    }
    document.addEventListener('visibilitychange', handleVisibilityChange)
    visibilityListening = true
  }

  function detachVisibilityListener() {
    if (!visibilityListening || typeof document === 'undefined') {
      return
    }
    document.removeEventListener('visibilitychange', handleVisibilityChange)
    visibilityListening = false
  }

  function handleSocketMessage(event: MessageEvent<unknown>) {
    if (!active || typeof event.data !== 'string') {
      return
    }

    let payload: unknown
    try {
      payload = JSON.parse(event.data)
    } catch {
      return
    }

    if (!isDashboardWebSocketMessage(payload)) {
      return
    }

    // 只有通过协议校验的消息才续心跳，非法消息不能让页面误以为连接仍然存活。
    lastMessageAt = Date.now()
    clearConnectTimer()
    lastValidAt.value = Date.now()
    connectionState.value = 'connected'
    reconnectAttempt = 0
    errorMessage.value = null

    if (payload.type === 'DASHBOARD_OVERVIEW') {
      snapshot.value = payload.data
    }
  }

  async function openSocket() {
    if (!active) {
      return
    }

    clearReconnectTimer()
    closeSocket()
    connectionState.value = 'connecting'
    errorMessage.value = null

    try {
      const ticket = await createDashboardTicket()
      if (!active) {
        return
      }

      const protocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:'
      const url = `${protocol}//${window.location.host}/ws/dashboard?ticket=${encodeURIComponent(ticket.ticket)}`
      const nextSocket = new WebSocket(url)
      socket = nextSocket
      lastMessageAt = Date.now()

      clearConnectTimer()
      connectTimer = setTimeout(() => {
        connectTimer = null
        if (
          !active ||
          socket !== nextSocket ||
          connectionState.value === 'connected'
        ) {
          return
        }
        connectionState.value = 'reconnecting'
        closeSocket()
        scheduleReconnect()
      }, CONNECT_TIMEOUT_MS)

      nextSocket.onopen = () => {
        if (active && socket === nextSocket) {
          lastMessageAt = Date.now()
          startHeartbeat()
        }
      }

      nextSocket.onmessage = handleSocketMessage

      nextSocket.onclose = (event) => {
        if (socket === nextSocket) {
          socket = null
        }
        clearConnectTimer()
        stopHeartbeat()

        if (!active) {
          return
        }

        if (event.code === 4403) {
          connectionState.value = 'forbidden'
          errorMessage.value = '当前账号没有平台大屏访问权限'
          return
        }

        connectionState.value = 'reconnecting'
        scheduleReconnect()
      }
    } catch (error) {
      if (!active) {
        return
      }

      handleApiFailure(error, snapshot.value === null)
      scheduleReconnect()
    }
  }

  async function start() {
    if (active) {
      return
    }

    active = true
    attachVisibilityListener()
    reconnectAttempt = 0
    errorMessage.value = null
    const loaded = await loadSnapshot(true)

    if (!active || !loaded) {
      return
    }

    await openSocket()
  }

  async function retry() {
    if (!active) {
      active = true
    }

    attachVisibilityListener()
    reconnectAttempt = 0
    errorMessage.value = null
    const loaded = await loadSnapshot(true)

    if (loaded) {
      await openSocket()
    }
  }

  function stop() {
    active = false
    detachVisibilityListener()
    clearReconnectTimer()
    clearConnectTimer()
    stopHeartbeat()
    closeSocket()
    connectionState.value = 'idle'
  }

  onBeforeUnmount(stop)

  return {
    snapshot,
    connectionState,
    errorMessage,
    lastValidAt,
    start,
    retry,
    stop,
  }
}
