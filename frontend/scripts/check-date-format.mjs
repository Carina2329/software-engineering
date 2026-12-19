#!/usr/bin/env node
/**
 * 跨时区日期格式化检查。
 *
 * 运行前把进程时区设为 UTC，验证无时区偏移的时间字符串仍按 Asia/Shanghai 解释，
 * 不会因为浏览器/进程时区不同而显示错时间。
 */
import assert from 'node:assert/strict'

const { formatUserDate } = await import(
  '../src/views/common/components/ai/aiTypes.ts'
)

const cases = [
  { input: '2027-01-14T23:59:00', expected: '2027年1月14日 23:59' },
  { input: '2027-01-14T23:59:00+08:00', expected: '2027年1月14日 23:59' },
  { input: '2027-01-14T15:59:00Z', expected: '2027年1月14日 23:59' },
  { input: '2027-01-14', expected: '2027年1月14日', withTime: false }
]

let passed = 0
for (const item of cases) {
  const actual = formatUserDate(item.input, item.withTime !== false)
  assert.equal(actual, item.expected, `${item.input} -> ${actual}`)
  assert.ok(!actual.includes('T'), `${item.input} 不应包含 ISO T`)
  passed += 1
}

console.log(`DATE_FORMAT_CHECK_PASS tz=${process.env.TZ || 'system'} cases=${passed}`)
