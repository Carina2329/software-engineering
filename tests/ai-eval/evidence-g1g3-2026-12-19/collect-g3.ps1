param([Parameter(Mandatory = $true)][string]$SessionsPath, [string]$OutPath = './g3-answers.md')
$ErrorActionPreference = 'Continue'
$dir = Split-Path -Parent $OutPath
$acc = Get-Content $SessionsPath -Raw | ConvertFrom-Json
$cases = Get-Content "$PSScriptRoot\..\cases.jsonl" | ForEach-Object { $_ | ConvertFrom-Json }
$ids = @('R01','R02','R05','R11','R12','R13','R18','E01','E05','E09','E11','X01','X02','A01','A02','T01','T03','H01','C01','C02')
$out = @()
$out += "# G3 人工标注用答案快照（20 条，Qwen3-8B 托管通道）"
$out += ""
$out += "生成时间：$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')　聊天模型：Qwen/Qwen3-8B（SiliconFlow 托管，enable_thinking=false）　嵌入：BAAI/bge-m3（SiliconFlow）"
$out += ""
$out += "> 说明：本文件只放模型原始回答与 guard 统计，供两位标注者独立打分；文件内不含任何评分。"
$out += ""
foreach ($id in $ids) {
    $c = $cases | Where-Object { $_.id -eq $id } | Select-Object -First 1
    if (-not $c) { continue }
    $entry = if ($c.category -eq 'archived') { 'EDITION' } else { 'DRAWER' }
    $payload = @{ message = $c.question; edition_id = $c.edition_id; entry = $entry } | ConvertTo-Json -Compress
    $tmp = "$env:TEMP\g3_$id.json"
    Set-Content $tmp $payload -Encoding utf8
    $res = "$env:TEMP\g3_$id.sse"
    curl.exe -s -N -m 120 "http://127.0.0.1:8080/api/v1/ai/chat" `
        -H "Authorization: Bearer $($acc.student_a.token)" `
        -H "Content-Type: application/json" `
        -H "Accept: text/event-stream" `
        -H "X-XSRF-TOKEN: $($acc.student_a.xsrf)" `
        -H "Cookie: XSRF-TOKEN=$($acc.student_a.xsrf)" `
        --data-binary "@$tmp" -o $res
    $raw = Get-Content $res -Raw
    $answer = ([regex]::Matches($raw, '"text":"((?:[^"\\]|\\.)*)"') | ForEach-Object { $_.Groups[1].Value }) -join ''
    $done = [regex]::Match($raw, '"finish_reason":"([^"]+)"').Groups[1].Value
    $guard = [regex]::Match($raw, '"guard":\{[^}]*\}').Value
    $out += "## $id ｜ $($c.category) ｜ $($c.expected_type)"
    $out += ""
    $out += "**问题**：$($c.question)"
    $out += ""
    $out += "**回答**：$answer"
    $out += ""
    $out += "**结束状态**：finish_reason=$done"
    $out += ""
    $out += "**guard**：``$guard``"
    $out += ""
    Start-Sleep -Seconds 3
}
Set-Content $OutPath $out -Encoding utf8
"G3_ANSWERS_DONE"

