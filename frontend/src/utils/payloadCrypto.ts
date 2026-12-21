/**
 * 前端队伍成员学号字段加密工具。
 *
 * 使用 Web Crypto API（AES-256-GCM，12 字节随机 IV，128 位认证标签）把 student_no 加密为
 * {iv, ciphertext}；密钥只从 VITE_PAYLOAD_CRYPTO_KEY 读取并缓存，解码后必须为 32 字节；
 * encryptTeamUpdateRequest 只加密成员学号，不修改其他请求字段。
 */
import type {
  EncryptedPayload,
  TeamMemberEncryptedInput,
  TeamUpdateRequest,
  TeamUpdateWireRequest,
} from '../types/team'

const KEY_BYTES = 32
const IV_BYTES = 12
const GCM_TAG_BITS = 128
let cachedKey: { encoded: string; key: CryptoKey } | null = null

function decodeBase64(value: string, name: string): Uint8Array {
  try {
    const binary = atob(value)
    const bytes = new Uint8Array(binary.length)
    for (let index = 0; index < binary.length; index += 1) {
      bytes[index] = binary.charCodeAt(index)
    }
    return bytes
  } catch {
    throw new Error(`${name} 必须是合法的 Base64 字符串`)
  }
}

function encodeBase64(bytes: Uint8Array): string {
  let binary = ''
  for (const byte of bytes) {
    binary += String.fromCharCode(byte)
  }
  return btoa(binary)
}

function configuredDemoKey(): string {
  const value = import.meta.env.VITE_PAYLOAD_CRYPTO_KEY
  if (typeof value !== 'string' || value.trim() === '') {
    throw new Error('未配置 VITE_PAYLOAD_CRYPTO_KEY，无法加密团队学号字段')
  }
  return value.trim()
}

async function loadDemoKey(encodedKey: string): Promise<CryptoKey> {
  if (cachedKey?.encoded === encodedKey) return cachedKey.key
  const rawKey = decodeBase64(encodedKey, 'VITE_PAYLOAD_CRYPTO_KEY')
  if (rawKey.byteLength !== KEY_BYTES) {
    throw new Error('VITE_PAYLOAD_CRYPTO_KEY 解码后必须为 32 字节')
  }
  const rawKeyBuffer = new ArrayBuffer(rawKey.byteLength)
  new Uint8Array(rawKeyBuffer).set(rawKey)
  const key = await crypto.subtle.importKey(
    'raw',
    rawKeyBuffer,
    { name: 'AES-GCM' },
    false,
    ['encrypt'],
  )
  cachedKey = { encoded: encodedKey, key }
  return key
}

export async function encryptPayloadWithKey(
  plaintext: string,
  encodedKey: string,
): Promise<EncryptedPayload> {
  const key = await loadDemoKey(encodedKey)
  const iv = crypto.getRandomValues(new Uint8Array(IV_BYTES))
  const encrypted = await crypto.subtle.encrypt(
    { name: 'AES-GCM', iv, tagLength: GCM_TAG_BITS },
    key,
    new TextEncoder().encode(plaintext),
  )
  return {
    iv: encodeBase64(iv),
    ciphertext: encodeBase64(new Uint8Array(encrypted)),
  }
}

export async function encryptPayload(plaintext: string): Promise<EncryptedPayload> {
  return encryptPayloadWithKey(plaintext, configuredDemoKey())
}

export async function encryptTeamUpdateRequest(
  payload: TeamUpdateRequest,
  encodedKey: string = configuredDemoKey(),
): Promise<TeamUpdateWireRequest> {
  const members = payload.members
    ? await Promise.all(
        payload.members.map(async (member): Promise<TeamMemberEncryptedInput> => ({
          ...member,
          student_no: await encryptPayloadWithKey(member.student_no, encodedKey),
        })),
      )
    : undefined
  return {
    ...(payload.team_name === undefined ? {} : { team_name: payload.team_name }),
    version: payload.version,
    ...(members === undefined ? {} : { members }),
  }
}
