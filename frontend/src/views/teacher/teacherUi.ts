/**
 * 教师工作台错误文案与届次状态标签映射工具，复用队伍 API 错误并屏蔽内部 500 细节。
 */
import { getTeamErrorMessage } from '../../api/team'
import type { EditionStatus } from '../../types/contest'

export function getTeacherErrorMessage(error: unknown, fallback: string): string {
  const message = getTeamErrorMessage(error, fallback)
  if (/系统内部错误|50000|系统异常/.test(message)) return fallback
  return message
}

export function editionStatusTone(
  status: EditionStatus,
): 'success' | 'warning' | 'info' | 'primary' {
  if (status === 'REGISTERING') return 'success'
  if (status === 'SUBMITTING' || status === 'REVIEWING') return 'primary'
  if (status === 'PUBLISHING') return 'warning'
  return 'info'
}
