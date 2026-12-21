/**
 * 认证与账号接口封装。
 *
 * 统一复用 ./request 的 Axios 实例（自动携带 Access Token、处理刷新、解包 Result 和映射错误），
 * 暴露图片验证码、密码/邮箱 OTP 登录、发送邮箱验证码、注册、找回密码、当前用户和退出接口；
 * 所有路径对应后端 /api/v1/auth 与 /api/v1/users/me 契约。
 */
import request from './request'
import type {
  AuthTokenData,
  CaptchaChallenge,
  CaptchaScene,
  EmailVerificationChallenge,
  EmailVerificationCodePayload,
  LoginPayload,
  PasswordResetConfirmPayload,
  PasswordResetRequestPayload,
  RegisterPayload,
  RegisterResult,
  UserProfile,
} from '../types/auth'

export function fetchCaptcha(scene: CaptchaScene): Promise<CaptchaChallenge> {
  return request.get('/auth/captcha', { params: { scene } })
}

export function login(payload: LoginPayload): Promise<AuthTokenData> {
  return request.post('/auth/login', payload)
}

export function sendEmailVerificationCode(
  payload: EmailVerificationCodePayload,
): Promise<EmailVerificationChallenge> {
  return request.post('/auth/email-verification-codes', payload)
}

export function register(payload: RegisterPayload): Promise<RegisterResult> {
  return request.post('/auth/register', payload)
}

export function requestPasswordReset(
  payload: PasswordResetRequestPayload,
): Promise<EmailVerificationChallenge> {
  return request.post('/auth/password-reset/request', payload)
}

export function confirmPasswordReset(
  payload: PasswordResetConfirmPayload,
): Promise<void> {
  return request.post('/auth/password-reset/confirm', payload)
}

export function fetchCurrentUser(): Promise<UserProfile> {
  return request.get('/users/me')
}

export function logout(): Promise<void> {
  return request.post('/auth/logout', undefined, {
    headers: {
      'Idempotency-Key': crypto.randomUUID(),
    },
  })
}
