# G2 60 条评测启动脚本（脱敏版，供复核者按本机路径运行）
# 用法：pwsh -File run-g2.ps1 -SessionsPath <本机 sessions.json> -ReportPath <输出报告路径> -LogPath <日志路径>
# 说明：sessions.json 含评测账号 access token，属本机私有文件，不入库。
#      仓库内不保存任何 token / API Key；复核者请用登录脚本自取。
param(
    [Parameter(Mandatory = $true)][string]$SessionsPath,
    [string]$ReportPath = './g2-report.json',
    [string]$LogPath = './g2-run.log',
    [string]$BaseUrl = 'http://127.0.0.1:8080',
    [string]$IntervalMs = '3100',
    [string]$RepoRoot = (Resolve-Path "$PSScriptRoot\..\..\..").Path
)

$ErrorActionPreference = 'Continue'
$acc = Get-Content $SessionsPath -Raw | ConvertFrom-Json

$env:AI_EVAL_BASE_URL = $BaseUrl
$env:AI_EVAL_STUDENT_TOKEN = $acc.student_a.token
$env:AI_EVAL_TEACHER_TOKEN = $acc.teacher_a.token
$env:AI_EVAL_TRACE_TOKEN = $acc.admin_demo.token
$env:AI_EVAL_XSRF_COOKIE = "XSRF-TOKEN=$($acc.student_a.xsrf)"
$env:AI_EVAL_XSRF_TOKEN = $acc.student_a.xsrf
$env:AI_EVAL_INTERVAL_MS = $IntervalMs
$env:AI_EVAL_REPORT = $ReportPath

Set-Location $RepoRoot
node tests/ai-eval/run-eval.mjs *>&1 | Tee-Object -FilePath $LogPath
"EXIT_CODE=$LASTEXITCODE" | Add-Content $LogPath
