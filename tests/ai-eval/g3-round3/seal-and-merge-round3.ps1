# G3 第三轮 · 封存 + 合并 + κ 计算
#
# 做三件事：
#   1. 先校验两份表是否都按 20 行 × 4 列填满（空值只允许显式写“留空”）；
#   2. 把两份原始表的 SHA256 写入 07-seal.json（已封存则拒绝任何改动）；
#   3. 合并成 40 行并调用 cohen-kappa.ps1，输出 08-merged-kappa.csv 与 09-报告.md。
#
# 用法：
#   pwsh -File seal-and-merge-round3.ps1 -A '...\04-rubric-raterA-已填.csv' -B '...\05-rubric-raterB-已填.csv' -OutDir '...\g3-round3-2026-12-21'
param(
    [Parameter(Mandatory = $true)][string]$A,
    [Parameter(Mandatory = $true)][string]$B,
    [Parameter(Mandatory = $true)][string]$OutDir,
    [string]$KappaScript = 'C:\project\contest-agent-platform\tests\ai-eval\evidence-g1g3-2026-12-19\g3-handoff\cohen-kappa.ps1'
)

$ErrorActionPreference = 'Stop'
foreach ($f in @($A, $B, $KappaScript)) {
    if (-not (Test-Path -LiteralPath $f)) { throw "缺少文件: $f" }
}

$dims = @('fact_ok', 'cite_ok', 'refusal_ok', 'scope_ok')
$rowsA = Import-Csv -LiteralPath $A
$rowsB = Import-Csv -LiteralPath $B

function Test-Sheet($rows, $name) {
    if ($rows.Count -lt 20) { throw "$name 只有 $($rows.Count) 行，必须整份填写 20 行" }
    $pending = @()
    foreach ($row in $rows) {
        foreach ($dim in $dims) {
            $cell = "$($row.$dim)".Trim()
            if ($cell -eq '') { $pending += "$($row.case_id)/$dim" ; continue }
            if ($cell -notin @('0', '1', '留空')) { throw "$name 非法取值 $($row.case_id)/$dim=$cell" }
        }
    }
    if ($pending.Count -gt 0) {
        "「$name」还有 $($pending.Count) 格未填（空值必须写 0/1/留空）："
        $pending | ForEach-Object { "  - $_" }
        exit 2
    }
}

Test-Sheet $rowsA 'A'
Test-Sheet $rowsB 'B'

$idsA = $rowsA | Select-Object -ExpandProperty case_id | Sort-Object
$idsB = $rowsB | Select-Object -ExpandProperty case_id | Sort-Object
if (($idsA -join ',') -ne ($idsB -join ',')) { throw 'A/B 两份表 case 集合不一致' }

$sealPath = Join-Path $OutDir '07-seal.json'
$hashA = (Get-FileHash -LiteralPath $A -Algorithm SHA256).Hash
$hashB = (Get-FileHash -LiteralPath $B -Algorithm SHA256).Hash
if (Test-Path -LiteralPath $sealPath) {
    $seal = Get-Content -LiteralPath $sealPath -Raw -Encoding UTF8 | ConvertFrom-Json
    if ($seal.raterA.sha256 -ne $hashA -or $seal.raterB.sha256 -ne $hashB) {
        throw "两份原始表在封存后被改动过：`n  A 期望 $($seal.raterA.sha256) 实际 $hashA`n  B 期望 $($seal.raterB.sha256) 实际 $hashB"
    }
    "封存校验通过（与 07-seal.json 一致）"
} else {
    [pscustomobject]@{
        sealedAt = (Get-Date).ToString('yyyy-MM-dd HH:mm:ss zzz')
        raterA   = [pscustomobject]@{ file = (Split-Path $A -Leaf); rows = $rowsA.Count; sha256 = $hashA }
        raterB   = [pscustomobject]@{ file = (Split-Path $B -Leaf); rows = $rowsB.Count; sha256 = $hashB }
    } | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath $sealPath -Encoding UTF8
    "已封存: $sealPath"
}

$merged = @($rowsA) + @($rowsB)
$mergedPath = Join-Path $OutDir '08-merged.csv'
$merged | Export-Csv -LiteralPath $mergedPath -NoTypeInformation -Encoding UTF8BOM
"已合并: $mergedPath（$($merged.Count) 行）"

& pwsh -NoProfile -File $KappaScript -Csv $mergedPath
$kappaPath = $mergedPath -replace '\.csv$', '-kappa.csv'
if (-not (Test-Path -LiteralPath $kappaPath)) { throw "κ 计算脚本没有输出 $kappaPath" }
$kappa = Import-Csv -LiteralPath $kappaPath

$disputes = @()
foreach ($dim in $dims) {
    foreach ($id in $idsA) {
        $rowA = $rowsA | Where-Object { $_.case_id -eq $id } | Select-Object -First 1
        $rowB = $rowsB | Where-Object { $_.case_id -eq $id } | Select-Object -First 1
        $va = "$($rowA.$dim)".Trim(); $vb = "$($rowB.$dim)".Trim()
        if ($va -in @('0', '1') -and $vb -in @('0', '1') -and $va -ne $vb) {
            $disputes += [pscustomobject]@{
                case_id = $id; dim = $dim; A = $va; B = $vb
                question = $rowA.question
            }
        }
    }
}

$seal = Get-Content -LiteralPath $sealPath -Raw -Encoding UTF8 | ConvertFrom-Json
$all = $kappa | Where-Object { $_.维度 -eq 'ALL(合并)' }
$verdictText = if ($all -and $all.Kappa -ne 'NA' -and [double]$all.Kappa -ge 0.8) {
    '本轮独立 κ ≥ 0.8，达到门槛'
} else {
    '本轮独立 κ < 0.8 或不可计算，未达门槛'
}

$lines = @()
$lines += "# G3 第三轮独立标注 · κ 报告"
$lines += ''
$lines += "- 封存时间：$($seal.sealedAt)"
$lines += "- A：``$($seal.raterA.file)``（$($seal.raterA.rows) 行，SHA256 ``$($seal.raterA.sha256)``）"
$lines += "- B：``$($seal.raterB.file)``（$($seal.raterB.rows) 行，SHA256 ``$($seal.raterB.sha256)``）"
$lines += "- 判定基准：``01-冻结口径-06-v2.md``（本轮未新增或修改条款）"
$lines += "- 结论：$verdictText"
$lines += ''
$lines += '## 各维度一致性'
$lines += ''
$lines += '| 维度 | 有效对数 N | Po | Pe | κ |'
$lines += '| --- | --- | --- | --- | --- |'
foreach ($row in $kappa) {
    $lines += "| $($row.维度) | $($row.有效对数) | $($row.Po) | $($row.Pe) | $($row.Kappa) |"
}
$lines += ''
$lines += "## 争议项（$($disputes.Count) 条）"
$lines += ''
if ($disputes.Count -eq 0) {
    $lines += '无：所有可计算格子两人判定一致。'
} else {
    $lines += '| case | 维度 | A | B | 问题 |'
    $lines += '| --- | --- | --- | --- | --- |'
    foreach ($d in $disputes) {
        $lines += "| $($d.case_id) | $($d.dim) | $($d.A) | $($d.B) | $($d.question) |"
    }
}
$lines += ''
$lines += '> 说明：κ 只表示两人一致性，不代表答案正确；一致判 0 的条目仍需按缺陷处理，'
$lines += '> 不能用 κ 高来抵消回答质量问题。'

$reportPath = Join-Path $OutDir '09-报告.md'
$lines | Set-Content -LiteralPath $reportPath -Encoding UTF8
"已生成报告: $reportPath"
