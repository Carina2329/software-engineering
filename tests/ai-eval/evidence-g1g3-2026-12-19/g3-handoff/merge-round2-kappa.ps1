# 把第 2 轮补填表覆盖回原 40 行合并表，再算 κ
# 用法: pwsh -File merge-round2-kappa.ps1
#   默认读 第2轮补填-Rater-A.csv / 第2轮补填-Rater-B.csv，输出 *_round2.csv 并调用 cohen-kappa.ps1
param(
    [string]$Base = 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\g3-rubric-merged-v3-2026-12-20.csv',
    [string]$A2 = 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\第2轮补填-Rater-A.csv',
    [string]$B2 = 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\第2轮补填-Rater-B.csv',
    [string]$Out = 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\g3-rubric-merged-v3-round2.csv',
    [string]$KappaScript = 'C:\project\contest-agent-platform\tests\ai-eval\evidence-g1g3-2026-12-19\g3-handoff\cohen-kappa.ps1'
)

$rows = Import-Csv -LiteralPath $Base
$fix = @()
foreach ($f in @($A2, $B2)) {
    if (-not (Test-Path -LiteralPath $f)) { throw "缺少补填表: $f" }
    $fix += Import-Csv -LiteralPath $f
}

$pending = @()
foreach ($x in $fix) {
    $cell = "$($x.'本轮填写')".Trim()
    if ($cell -eq '') { $pending += "$($x.case_id)/$($x.rater)/$($x.column)"; continue }
    if ($cell -eq '留空') { $cell = '' }
    if ($cell -notin @('0', '1', '')) { throw "非法填写 $($x.case_id)/$($x.column)=$cell" }

    $hit = $rows | Where-Object { $_.case_id -eq $x.case_id -and $_.rater -eq $x.rater }
    if (-not $hit) { throw "找不到行: $($x.case_id)/$($x.rater)" }
    if ($hit.PSObject.Properties.Name -notcontains $x.column) { throw "找不到列: $($x.column)" }
    $before = $hit.($x.column)
    $hit.($x.column) = $cell
    "覆盖 $($x.case_id)/$($x.rater)/$($x.column): '$before' -> '$cell'"
}

if ($pending.Count -gt 0) {
    "以下格尚未填写，未计算 κ："
    $pending | ForEach-Object { "  - $_" }
    exit 2
}

$rows | Export-Csv -LiteralPath $Out -NoTypeInformation -Encoding UTF8BOM
"已写出: $Out（$($rows.Count) 行）"
& pwsh -NoProfile -File $KappaScript -Csv $Out
