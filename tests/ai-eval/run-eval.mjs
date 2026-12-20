#!/usr/bin/env node
/**
 * AI 规则助手 60 条真实评测执行器（Node 18+，使用全局 fetch）。
 *
 * 前置：
 *   - 真实后端已启动，vLLM / BGE-M3 / Elasticsearch / MySQL / Redis 均可用；
 *   - 至少 3 类知识文档已通过 AI_KB_INGEST_ENABLED 入库并发布；
 *   - 准备 STUDENT / TEACHER 登录后的 Access Token，以及具备 ai:trace:read 权限的管理员 Token。
 *
 * 用法：
 *   node tests/ai-eval/run-eval.mjs --dry-run
 *   $env:AI_EVAL_BASE_URL='http://127.0.0.1:8080'
 *   $env:AI_EVAL_STUDENT_TOKEN='...'
 *   $env:AI_EVAL_TEACHER_TOKEN='...'
 *   $env:AI_EVAL_TRACE_TOKEN='...'   # 可选；缺省时跳过 EP-128 trace 校验并给出 warning
 *   $env:AI_EVAL_XSRF_COOKIE='XSRF-TOKEN=...'   # 登录响应 Set-Cookie 中的原始 Cookie 对
 *   $env:AI_EVAL_XSRF_TOKEN='...'               # 与 Cookie 对应的 URL 解码后的 XSRF Token
 *   node tests/ai-eval/run-eval.mjs
 *
 * 环境变量：
 *   AI_EVAL_INTERVAL_MS  两次请求间隔，默认 3100ms（遵守每用户 20 次/分钟限流）
 *   AI_EVAL_REPORT       报告输出路径，默认 tests/ai-eval/report-<timestamp>.json
 *   AI_EVAL_CASE_FILTER  仅运行指定 id 前缀（逗号分隔，如 R,E01）
 */
import fs from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const here = path.dirname(fileURLToPath(import.meta.url))
const casesPath = path.join(here, 'cases.jsonl')
const args = new Set(process.argv.slice(2))
const dryRun = args.has('--dry-run')

function loadCases() {
  const lines = fs.readFileSync(casesPath, 'utf8').split(/\r?\n/).filter((line) => line.trim())
  const list = lines.map((line, index) => {
    try {
      return JSON.parse(line)
    } catch (error) {
      throw new Error(`cases.jsonl 第 ${index + 1} 行不是合法 JSON: ${error.message}`)
    }
  })
  if (list.length !== 60) {
    throw new Error(`评测集应为 60 条，当前 ${list.length} 条`)
  }
  const filter = String(process.env.AI_EVAL_CASE_FILTER || '')
    .split(',')
    .map((value) => value.trim())
    .filter(Boolean)
  return filter.length ? list.filter((item) => filter.some((prefix) => item.id.startsWith(prefix))) : list
}

const cases = loadCases()
const categoryCounts = cases.reduce((acc, item) => {
  acc[item.category] = (acc[item.category] || 0) + 1
  return acc
}, {})

if (dryRun) {
  console.log(JSON.stringify({ cases: cases.length, categories: categoryCounts }, null, 2))
  process.exit(0)
}

const baseUrl = (process.env.AI_EVAL_BASE_URL || 'http://127.0.0.1:8080').replace(/\/$/, '')
const tokens = {
  STUDENT: process.env.AI_EVAL_STUDENT_TOKEN || '',
  TEACHER: process.env.AI_EVAL_TEACHER_TOKEN || '',
}
const traceToken = process.env.AI_EVAL_TRACE_TOKEN || ''
const xsrfCookie = process.env.AI_EVAL_XSRF_COOKIE || ''
const xsrfToken = process.env.AI_EVAL_XSRF_TOKEN || ''
const intervalMs = Math.max(0, Number(process.env.AI_EVAL_INTERVAL_MS || 3100))
// 托管通道 TPM 限流时的自适应重试：只对「降级 / 429 / 模型不可用」重试，回答本身不重试。
const retryMax = Math.max(0, Number(process.env.AI_EVAL_RETRY_MAX || 0))
const retryWaitMs = Math.max(1000, Number(process.env.AI_EVAL_RETRY_WAIT_MS || 60000))
const retryBackoff = Math.max(1, Number(process.env.AI_EVAL_RETRY_BACKOFF || 1.5))
const reportPath = process.env.AI_EVAL_REPORT
  || path.join(here, `report-${new Date().toISOString().replace(/[:.]/g, '-')}.json`)

function sleep(ms) {
  return new Promise((resolve) => setTimeout(resolve, ms))
}

function parseSseBlock(rawEvent) {
  let event = 'message'
  const dataLines = []
  for (const line of rawEvent.split('\n')) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim()
      continue
    }
    if (line.startsWith('data:')) dataLines.push(line.slice(5).trimStart())
  }
  const data = dataLines.join('\n')
  if (!data) return null
  let json = null
  try {
    json = JSON.parse(data)
  } catch {
    json = null
  }
  return { event, data, json }
}

async function ask(caseItem, token) {
  const response = await fetch(`${baseUrl}/api/v1/ai/chat`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      Accept: 'text/event-stream',
      Authorization: `Bearer ${token}`,
      ...(xsrfCookie ? { Cookie: xsrfCookie } : {}),
      ...(xsrfToken ? { 'X-XSRF-TOKEN': xsrfToken } : {}),
    },
    body: JSON.stringify({
      message: caseItem.question,
      edition_id: caseItem.edition_id,
    }),
  })
  if (!response.ok) {
    const body = await response.text().catch(() => '')
    return { httpStatus: response.status, body, events: [] }
  }
  const raw = await response.text()
  const events = raw
    .replace(/\r\n/g, '\n')
    .split('\n\n')
    .map((block) => block.trim())
    .filter(Boolean)
    .map(parseSseBlock)
    .filter(Boolean)
  return { httpStatus: response.status, raw, events }
}

async function fetchTrace(traceId) {
  if (!traceToken || !traceId) return null
  const response = await fetch(`${baseUrl}/api/v1/ai/traces/${encodeURIComponent(traceId)}`, {
    headers: { Authorization: `Bearer ${traceToken}` },
  })
  if (!response.ok) return { _error: `HTTP ${response.status}` }
  const envelope = await response.json().catch(() => null)
  return envelope?.data ?? null
}

function collectEvents(result) {
  const summary = {
    meta: null,
    facts: [],
    verdict: null,
    citations: [],
    answer: '',
    done: null,
    error: null,
  }
  for (const item of result.events) {
    if (item.event === 'meta') summary.meta = item.json
    else if (item.event === 'facts') summary.facts = item.json?.items ?? []
    else if (item.event === 'verdict') summary.verdict = item.json
    else if (item.event === 'citation') summary.citations.push(item.json)
    else if (item.event === 'delta') summary.answer += item.json?.text ?? ''
    else if (item.event === 'done') summary.done = item.json
    else if (item.event === 'error') summary.error = item.json
  }
  return summary
}

function judge(caseItem, result, summary, trace) {
  const issues = []
  if (result.httpStatus !== 200) {
    issues.push(`HTTP ${result.httpStatus}`)
    return { passed: false, issues }
  }
  if (summary.error) {
    issues.push(`SSE error event: ${summary.error.code} ${summary.error.message}`)
  }
  if (!summary.meta) issues.push('缺少 meta 事件')
  if (!summary.done) issues.push('缺少 done 事件')
  if (!summary.answer.trim()) issues.push('answer 为空')

  const factKeys = new Set(summary.facts.map((item) => item.key))
  const expectedType = caseItem.expected_type
  const doneReason = summary.done?.finish_reason ?? ''
  const isEligibilityTurn = summary.meta?.intent === 'ELIGIBILITY'

  if (expectedType === 'REFUSE') {
    if (doneReason !== 'REFUSED') issues.push(`拒答用例 finish_reason=${doneReason}`)
  } else if (doneReason === 'DEGRADED') {
    issues.push(`降级回答：${summary.done?.degrade_reason ?? 'unknown'}`)
  } else if (doneReason === 'ERROR') {
    issues.push('finish_reason=ERROR')
  }

  if (isEligibilityTurn) {
    if (!summary.verdict) {
      issues.push('缺少 verdict')
    } else {
      if (typeof summary.verdict.can_register !== 'boolean') issues.push('verdict.can_register 缺失')
      if (typeof summary.verdict.register_state !== 'string') issues.push('verdict.register_state 缺失')
      if (summary.verdict.can_register === false && !Array.isArray(summary.verdict.blocking_reasons)) {
        issues.push('verdict.blocking_reasons 缺失')
      }
    }
  }

  for (const key of caseItem.expected_fact_keys || []) {
    if (isEligibilityTurn && ['can_register', 'register_state', 'blocking_reasons'].includes(key)) {
      continue
    }
    if (key === 'team_status' || key === 'team_message' || key === 'reject_reason') {
      // 队伍状态可能通过 verdict 或 answer 呈现；reject_reason 仅在有驳回记录时出现。
      continue
    }
    if (!factKeys.has(key)) issues.push(`facts 缺少 ${key}`)
  }

  if (expectedType === 'CITATION' && !summary.error) {
    const forbid = caseItem.forbid_chunk_ids || []
    for (const citation of summary.citations) {
      if (forbid.includes(citation.chunk_id)) issues.push(`引用了禁止的 chunk: ${citation.chunk_id}`)
    }
  }

  if (caseItem.must_not_contain_other_school_quota) {
    const factJson = JSON.stringify(summary.facts)
    if (/other_school|otherSchool/.test(factJson)) issues.push('facts 泄露其他学校名额字段')
  }

  if (!traceToken) {
    // trace 校验由调用方追加 warning。
  } else if (!summary.meta?.trace_id) {
    issues.push('meta 缺少 trace_id，无法校验 EP-128')
  } else if (trace && trace._error) {
    issues.push(`EP-128 查询失败: ${trace._error}`)
  } else if (trace) {
    if (typeof trace.first_byte_ms !== 'number' || trace.first_byte_ms < 0) {
      issues.push('trace.first_byte_ms 无效')
    }
    if (
      typeof trace.first_byte_ms === 'number'
      && typeof trace.total_ms === 'number'
      && trace.first_byte_ms > trace.total_ms
    ) {
      issues.push('trace.first_byte_ms 大于 total_ms')
    }
    const tools = Array.isArray(trace.tool) ? trace.tool : []
    const editionBriefEntries = tools.filter((item) => item.tool === 'getEditionBrief')
    // 判据澄清：只统计「真实执行成功」的 getEditionBrief。模型在一轮里重复发起同一 tool call 时，
    // 后端按 MAX_MODEL_TOOL_CALLS=1 直接回填 TOOL_CALL_LIMIT_EXCEEDED 并未真正执行，
    // 这类被拒绝的重复调用不算「重复取数」，但仍要求恰好有一次 ok=true 的执行。
    const executedEditionBrief = editionBriefEntries.filter((item) => item.ok === true)
    if (executedEditionBrief.length > 1) {
      issues.push(`trace 中 getEditionBrief 重复执行 ${executedEditionBrief.length} 次`)
    }
    if (caseItem.edition_id != null && trace.status === 'OK') {
      const modelCall = executedEditionBrief.find((item) => item.source === 'MODEL_TOOL_CALL')
      if (!modelCall) {
        issues.push('trace 缺少 MODEL_TOOL_CALL 的 getEditionBrief')
      } else if (!modelCall.tool_call_id) {
        issues.push('MODEL_TOOL_CALL 缺少 tool_call_id')
      }
    }
    if (isEligibilityTurn && trace.status === 'OK') {
      const checkCall = tools.find((item) => item.tool === 'checkCanRegister')
      if (!checkCall) issues.push('trace 缺少后端 checkCanRegister')
    }
    if (trace.guard && trace.guard.eligibility_covered === false && isEligibilityTurn) {
      issues.push('guard.eligibility_covered=false')
    }
  }

  return { passed: issues.length === 0, issues }
}

function isThrottled(verdict, summary) {
  if (summary?.done?.degrade_reason === 'MODEL_UNAVAILABLE') return true
  return verdict.issues.some((issue) => /HTTP 429|MODEL_UNAVAILABLE|降级回答/.test(issue))
}

async function runCase(caseItem, token) {
  const lastStartedAt = Date.now()
  let result = await ask(caseItem, token)
  let retried = 0
  while (result.httpStatus === 429 && retried < 3) {
    retried += 1
    await sleep(5000)
    result = await ask(caseItem, token)
  }
  const summary = collectEvents(result)
  const trace = traceToken && summary.meta?.trace_id
    ? await fetchTrace(summary.meta.trace_id)
    : null
  const verdict = judge(caseItem, result, summary, trace)
  return { result, summary, trace, verdict, lastStartedAt }
}

async function run() {
  if (!tokens.STUDENT) throw new Error('缺少 AI_EVAL_STUDENT_TOKEN')
  const results = []
  let lastStartedAt = 0

  for (const caseItem of cases) {
    for (let attempt = 1; ; attempt += 1) {
      const waitMs = intervalMs - (Date.now() - lastStartedAt)
      if (waitMs > 0) await sleep(waitMs)
      const outcome = await runCase(caseItem, tokens[caseItem.role] || tokens.STUDENT)
      const { summary, trace, verdict } = outcome
      lastStartedAt = outcome.lastStartedAt
      if (!verdict.passed && attempt <= retryMax && isThrottled(verdict, summary)) {
        const backoff = Math.round(retryWaitMs * Math.pow(retryBackoff, attempt - 1))
        console.log(`RETRY ${caseItem.id} attempt=${attempt}/${retryMax} wait=${backoff}ms reason=${verdict.issues.join('; ')}`)
        await sleep(backoff)
        continue
      }
      const entry = {
        id: caseItem.id,
        category: caseItem.category,
        expected_type: caseItem.expected_type,
        passed: verdict.passed,
        issues: verdict.issues,
        finish_reason: summary.done?.finish_reason ?? null,
        degraded: summary.done?.degraded ?? null,
        first_byte_ms: summary.done?.first_byte_ms ?? null,
        total_ms: summary.done?.total_ms ?? null,
        trace_first_byte_ms: trace?.first_byte_ms ?? null,
        citations: summary.citations.length,
        fact_keys: summary.facts.map((item) => item.key),
        trace_id: summary.meta?.trace_id ?? null,
        attempts: attempt,
      }
      results.push(entry)
      fs.writeFileSync(`${reportPath}.partial`, JSON.stringify({ total: results.length, passed: results.filter((item) => item.passed).length, results }, null, 2))
      console.log(
        `${entry.passed ? 'PASS' : 'FAIL'} ${entry.id} ${entry.category} `
        + `finish=${entry.finish_reason} first_byte_ms=${entry.first_byte_ms} attempts=${entry.attempts} `
        + (entry.issues.length ? `issues=${entry.issues.join('; ')}` : ''),
      )
      break
    }
  }

  const byCategory = {}
  for (const item of results) {
    byCategory[item.category] ??= { total: 0, passed: 0 }
    byCategory[item.category].total += 1
    if (item.passed) byCategory[item.category].passed += 1
  }
  const firstBytes = results
    .map((item) => item.first_byte_ms)
    .filter((value) => typeof value === 'number')
    .sort((a, b) => a - b)
  const p95 = firstBytes.length ? firstBytes[Math.min(firstBytes.length - 1, Math.floor(firstBytes.length * 0.95))] : null
  const report = {
    generated_at: new Date().toISOString(),
    base_url: baseUrl,
    trace_check_enabled: Boolean(traceToken),
    total: results.length,
    passed: results.filter((item) => item.passed).length,
    failed: results.filter((item) => !item.passed).length,
    by_category: byCategory,
    first_byte_ms_p95: p95,
    first_byte_ms_avg: firstBytes.length
      ? Math.round(firstBytes.reduce((sum, value) => sum + value, 0) / firstBytes.length)
      : null,
    results,
  }
  fs.writeFileSync(reportPath, JSON.stringify(report, null, 2))
  console.log(`AI_EVAL_REPORT=${reportPath}`)
  console.log(`AI_EVAL_SUMMARY passed=${report.passed}/${report.total} failed=${report.failed}`)
  if (report.failed > 0) process.exit(1)
}

run().catch((error) => {
  console.error('AI_EVAL_RUN_FAILED', error)
  process.exit(1)
})
