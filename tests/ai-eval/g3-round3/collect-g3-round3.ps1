# G3 第三轮 · 答案快照采集（只读调用本机 /ai/chat，不写库、不改代码）
#
# 用法：
#   pwsh -File collect-g3-round3.ps1 `
#     -SessionsPath 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\g1g3\sessions.json' `
#     -OutPath '...\g3-round3-out\03-答案快照-r3-v5.md'
#
# 前置：后端已启动（127.0.0.1:8080）、AI_ENABLED=true、SiliconFlow 密钥已配、评测库已灌 fixture。
# 2026-12-20 补：托管通道 TPM 极低，降级（MODEL_UNAVAILABLE / 429）自动退避重试；每采完一条即落盘，中断可续。
param(
    [Parameter(Mandatory = $true)][string]$SessionsPath,
    [Parameter(Mandatory = $true)][string]$OutPath,
    [string]$CaseList = "$PSScriptRoot\cases-round3-20.jsonl",
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [int]$EditionId = 12,
    [int]$GapSeconds = 10,
    [int]$RetryMax = 6,
    [int]$RetryWaitSeconds = 40,
    [string]$PromptVersion = 'v5',
    [string]$OnlyIds = '',
    [int]$MaxConsecutiveFailures = 99
)

$ErrorActionPreference = 'Stop'
$acc = Get-Content -LiteralPath $SessionsPath -Raw -Encoding UTF8 | ConvertFrom-Json
$cases = Get-Content -LiteralPath $CaseList -Encoding UTF8 |
    Where-Object { $_.Trim() -ne '' } | ForEach-Object { $_ | ConvertFrom-Json }
if ($OnlyIds.Trim()) {
    $want = $OnlyIds.Split(',') | ForEach-Object { $_.Trim() } | Where-Object { $_ }
    $cases = @($cases | Where-Object { $want -contains $_.id })
    if (-not $cases.Count) { throw "OnlyIds 没有匹配到用例: $OnlyIds" }
}

# 断点续采：输出文件已存在时沿用其表头与已完成条目，只补缺的 case（每条采完即落盘）
$doneIds = @()
if (Test-Path -LiteralPath $OutPath) {
    $out = @(Get-Content -LiteralPath $OutPath -Encoding UTF8)
    $doneIds = @([regex]::Matches(($out -join "`n"), '(?m)^## ([^ ｜]+) ｜') | ForEach-Object { $_.Groups[1].Value })
} else {
    $out = @(
        '# G3 第三轮人工标注用答案快照（修复后新采集）'
        ''
        "生成时间：$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')　聊天模型：Qwen/Qwen3-8B（SiliconFlow 托管，enable_thinking=false）　嵌入：BAAI/bge-m3（SiliconFlow）"
        "提示词版本：$PromptVersion　样本：$($cases.Count) 条"
        ''
        '> 本文件只放模型原始回答与 guard 统计，供两位标注者独立打分；文件内不含任何评分。'
        "> 限流处理：遇 finish_reason=DEGRADED（MODEL_UNAVAILABLE）或空回答自动指数退避重试，单条最多重试 $RetryMax 次；尝试次数如实记录在每条下方。"
        ''
    )
}

function Save-Snapshot([string[]]$lines) {
    $dir = Split-Path -Parent $OutPath
    if ($dir -and -not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    Set-Content -LiteralPath $OutPath -Value $lines -Encoding UTF8
}

$consecutiveFails = 0
foreach ($c in $cases) {
    if ($doneIds -contains $c.id) { "SKIP $($c.id)（快照中已有）"; continue }
    $entry = if ($c.category -eq 'archived') { 'EDITION' } else { 'DRAWER' }
    $payload = @{ message = $c.question; edition_id = $EditionId; entry = $entry } | ConvertTo-Json -Compress
    $tmp = Join-Path $env:TEMP "g3r3_$($c.id).json"
    Set-Content -LiteralPath $tmp -Value $payload -Encoding utf8

    $attempt = 0
    $answer = ''
    $done = ''
    $guard = ''
    while ($attempt -lt ($RetryMax + 1)) {
        $attempt += 1
        $res = Join-Path $env:TEMP "g3r3_$($c.id).sse"
        curl.exe -s -N -m 240 "$BaseUrl/api/v1/ai/chat" `
            -H "Authorization: Bearer $($acc.student_a.token)" `
            -H 'Content-Type: application/json' `
            -H 'Accept: text/event-stream' `
            -H "X-XSRF-TOKEN: $($acc.student_a.xsrf)" `
            -H "Cookie: XSRF-TOKEN=$($acc.student_a.xsrf)" `
            --data-binary "@$tmp" -o $res
        $raw = Get-Content -LiteralPath $res -Raw -Encoding UTF8
        $answer = ([regex]::Matches($raw, '"text":"((?:[^"\\]|\\.)*)"') | ForEach-Object { $_.Groups[1].Value }) -join ''
        $done = [regex]::Match($raw, '"finish_reason":"([^"]+)"').Groups[1].Value
        $guard = [regex]::Match($raw, '"guard":\{[^}]*\}').Value
        if ($done -ne 'DEGRADED' -and -not [string]::IsNullOrWhiteSpace($answer)) { break }
        if ($attempt -le $RetryMax) {
            # 指数退避：托管通道按分钟计 TPM，固定 35s 不足以让额度回补
            $wait = [Math]::Min($RetryWaitSeconds * [Math]::Pow(1.5, $attempt - 1), 240)
            $wait = [int]$wait
            "RETRY $($c.id) attempt=$attempt/$RetryMax finish=$done wait=${wait}s"
            Start-Sleep -Seconds $wait
        }
    }

    # 通道被限流到答不出来时不写快照，留给下一轮续采，避免把 DEGRADED 答案混进标注样本
    if ($done -eq 'DEGRADED' -or [string]::IsNullOrWhiteSpace($answer)) {
        $consecutiveFails += 1
        "FAILED $($c.id)（finish=$done，尝试 $attempt 次，未写入，连续失败 $consecutiveFails 次）"
        if ($consecutiveFails -ge $MaxConsecutiveFailures) {
            "ABORT 连续 $consecutiveFails 条失败，本轮停止，避免空转"
            break
        }
        Start-Sleep -Seconds $GapSeconds
        continue
    }
    $consecutiveFails = 0

    $out += "## $($c.id) ｜ $($c.category) ｜ $($c.expected_type)"
    $out += ''
    $out += "**问题**：$($c.question)"
    $out += ''
    $out += "**回答**：$answer"
    $out += ''
    $out += "**结束状态**：finish_reason=$done　采集尝试次数：$attempt"
    $out += ''
    $out += "**guard**：``$guard``"
    $out += ''
    Save-Snapshot $out
    Start-Sleep -Seconds $GapSeconds
}

"G3R3_ANSWERS_DONE -> $OutPath"
