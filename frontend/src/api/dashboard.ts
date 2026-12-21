/**
 * 管理员平台运行总览（大屏）接口封装。
 *
 * 仅封装总览页使用的两个 HTTP 端点：获取统计快照、签发 WebSocket 一次性票据。
 * 认证、Token 刷新、统一响应解包与错误码映射全部复用 `./request` 共享实例，
 * 不另建 Axios 实例；WebSocket 建连、心跳与重连由 `useDashboardSocket` 负责。
 */
// 复用全项目统一的 Axios 实例，自动携带 Token、处理刷新与响应解包。
import request from './request'
// 仅引入类型定义，编译后会被擦除，不产生运行时代码。
import type { DashboardOverview, DashboardTicket } from '../types/dashboard'

/**
 * 获取平台运行总览统计快照，对应后端 `GET /dashboard/overview`。
 *
 * 返回服务端最近一次聚合结果，包含核心指标、赛事运行摘要、省份学校分布、
 * 用户角色分布和近期报名截止届次。请求失败时异常原样抛出，由调用方根据
 * HTTP 状态（如 403 无权限）决定降级展示，本函数不做吞错处理。
 */
export function getDashboardOverview(): Promise<DashboardOverview> {
  // 通过共享请求实例发起 GET，拿到后端聚合好的总览快照；失败时异常原样抛给调用方。
  return request.get<DashboardOverview>('/dashboard/overview')
}

/**
 * 申请 WebSocket 连接票据，对应后端 `POST /dashboard/ws-ticket`。
 *
 * 票据是一次性短期凭证，仅用于 `/ws/dashboard?ticket=...` 握手鉴权，避免把
 * Access Token 暴露在 WebSocket URL 中。每次建立或重建连接前都应重新申请；
 * 失败时异常原样抛出，由 `useDashboardSocket` 转入重连或错误状态。
 */
export function createDashboardTicket(): Promise<DashboardTicket> {
  // 通过共享请求实例 POST 申请一次性握手票据，供随后拼进 WebSocket URL 查询参数。
  return request.post<DashboardTicket>('/dashboard/ws-ticket')
}
