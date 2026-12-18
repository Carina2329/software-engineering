/**
 * 前端统一 API 前缀。
 *
 * 所有访问后端的入口都必须复用这里的常量：
 * - Axios 公共实例 request.http 的 baseURL 与刷新令牌请求；
 * - review.ts 的评审成绩排名导出下载（fetch）；
 * - work.ts 的作品附件下载（fetch）。
 *
 * 默认走同源 `/api/v1`（由 Vite 开发代理或 Nginx 转发到后端）；
 * 如部署在子路径或独立域名，可通过构建期环境变量 `VITE_API_BASE_URL` 覆盖，
 * 例如 `VITE_API_BASE_URL=/contest-api/api/v1`。末尾斜杠会被去掉，避免出现双斜杠。
 */
const configured = import.meta.env.VITE_API_BASE_URL

export const API_BASE_URL: string = (configured?.trim() || '/api/v1').replace(/\/+$/, '')