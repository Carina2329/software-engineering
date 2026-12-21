/**
 * CSRF Token 读取工具。
 *
 * 从非 HttpOnly 的 XSRF-TOKEN Cookie 读取值，配合共享请求实例在写请求中写入
 * X-XSRF-TOKEN Header，供 Refresh/Logout 等需要 CSRF 校验的接口使用。
 */
export const CSRF_COOKIE_NAME = 'XSRF-TOKEN'
export const CSRF_HEADER_NAME = 'X-XSRF-TOKEN'

export function readCsrfToken(): string | null {
  if (typeof document === 'undefined') {
    return null
  }

  const prefix = `${CSRF_COOKIE_NAME}=`
  const cookie = document.cookie
    .split(';')
    .map((part) => part.trim())
    .find((part) => part.startsWith(prefix))

  return cookie ? decodeURIComponent(cookie.slice(prefix.length)) : null
}
