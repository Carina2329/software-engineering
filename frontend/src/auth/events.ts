/**
 * 认证失效事件常量与派发方法；请求层检测到会话失效时通知全局路由跳转登录页。
 */
export const AUTH_EXPIRED_EVENT = 'auth:expired'

export function notifyAuthExpired(): void {
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent(AUTH_EXPIRED_EVENT))
  }
}
