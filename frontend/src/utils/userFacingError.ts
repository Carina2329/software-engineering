import { getApiErrorMessage } from '../api/request'

const TECHNICAL_ERROR_PATTERN = /系统内部错误|internal server error|request failed|network error/i

export function getUserFacingError(error: unknown, fallback: string): string {
  const message = getApiErrorMessage(error, fallback).trim()
  if (!message || TECHNICAL_ERROR_PATTERN.test(message)) return fallback
  if (message.includes('CN_PROVINCE') || message.includes('province_code')) {
    return '省份选项无效，请重新选择'
  }
  if (message.includes('data_scope')) {
    return '数据范围无效，请重新选择'
  }
  return message
}
