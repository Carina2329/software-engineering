import { describe, expect, it } from 'vitest'
import { encryptPayloadWithKey, encryptTeamUpdateRequest } from '../src/utils/payloadCrypto'

function bytesToBase64(bytes: Uint8Array): string {
  let binary = ''
  for (const byte of bytes) {
    binary += String.fromCharCode(byte)
  }
  return btoa(binary)
}

function base64ToBytes(value: string): Uint8Array {
  const binary = atob(value)
  const bytes = new Uint8Array(binary.length)
  for (let index = 0; index < binary.length; index += 1) {
    bytes[index] = binary.charCodeAt(index)
  }
  return bytes
}

const fixedKeyBytes = Uint8Array.from({ length: 32 }, (_, index) => index + 1)
const fixedKey = bytesToBase64(fixedKeyBytes)

describe('team payload field encryption', () => {
  it('encrypts with a random 12-byte IV and decrypts with AES-GCM', async () => {
    const plaintext = '20260001'
    const first = await encryptPayloadWithKey(plaintext, fixedKey)
    const second = await encryptPayloadWithKey(plaintext, fixedKey)

    expect(base64ToBytes(first.iv)).toHaveLength(12)
    expect(first.iv).not.toBe(second.iv)
    expect(first.ciphertext).not.toBe(second.ciphertext)

    const key = await crypto.subtle.importKey(
      'raw',
      fixedKeyBytes,
      { name: 'AES-GCM' },
      false,
      ['decrypt'],
    )
    const decrypted = await crypto.subtle.decrypt(
      {
        name: 'AES-GCM',
        iv: base64ToBytes(first.iv),
        tagLength: 128,
      },
      key,
      base64ToBytes(first.ciphertext),
    )
    expect(new TextDecoder().decode(decrypted)).toBe(plaintext)
  })

  it('rejects keys that do not decode to 32 bytes', async () => {
    await expect(
      encryptPayloadWithKey('20260001', bytesToBase64(new Uint8Array(16))),
    ).rejects.toThrow('32 字节')
  })

  it('encrypts every TeamMemberInput.student_no through the team update function', async () => {
    const encrypted = await encryptTeamUpdateRequest(
      {
        team_name: '算法队',
        version: 2,
        members: [
          { member_name: '张三', school_id: '10', student_no: '20260001' },
          { member_name: '李四', school_id: '10', student_no: '20260002' },
        ],
      },
      fixedKey,
    )

    expect(encrypted.members).toHaveLength(2)
    expect(encrypted.members?.[0].student_no).toMatchObject({
      iv: expect.any(String),
      ciphertext: expect.any(String),
    })
    expect(encrypted.members?.[0].student_no.iv).not.toBe(encrypted.members?.[1].student_no.iv)
    expect(encrypted.members?.[0].student_no.ciphertext).not.toContain('20260001')
  })
})
