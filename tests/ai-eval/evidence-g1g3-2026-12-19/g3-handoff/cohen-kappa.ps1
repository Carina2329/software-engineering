# 从填好的 g3-rubric-sheet.csv 计算 Cohen's kappa（四个维度分别 + 总体）
# 用法：pwsh -File cohen-kappa.ps1 -Csv '...\g3-rubric-sheet.csv'
param([string]$Csv = 'C:\Users\hexia\Doubao\chats\2026-12-16\new-chat-1\g1g3\g3-rubric-sheet.csv')

$rows = Import-Csv -LiteralPath $Csv
$dims = @('fact_ok','cite_ok','refusal_ok','scope_ok')

function Get-Kappa($pairs) {
    # $pairs: @(@(a,b),...) 只统计双方都填了 0/1 的条目
    $n = $pairs.Count
    if ($n -eq 0) { return $null }
    $po = ($pairs | Where-Object { $_[0] -eq $_[1] }).Count / $n
    $pA1 = ($pairs | Where-Object { $_[0] -eq 1 }).Count / $n
    $pB1 = ($pairs | Where-Object { $_[1] -eq 1 }).Count / $n
    $pe = $pA1 * $pB1 + (1 - $pA1) * (1 - $pB1)
    $k = if ($pe -eq 1) { $null } else { ($po - $pe) / (1 - $pe) }
    [pscustomobject]@{ N = $n; Po = [math]::Round($po, 4); Pe = [math]::Round($pe, 4); Kappa = if ($k -eq $null) { 'NA' } else { [math]::Round($k, 4) } }
}

$caseIds = $rows | Select-Object -ExpandProperty case_id -Unique
$summary = @()
$allPairs = @()
foreach ($d in $dims) {
    $pairs = @()
    foreach ($id in $caseIds) {
        $a = $rows | Where-Object { $_.case_id -eq $id -and $_.rater -eq 'A' } | Select-Object -First 1
        $b = $rows | Where-Object { $_.case_id -eq $id -and $_.rater -eq 'B' } | Select-Object -First 1
        if (-not $a -or -not $b) { continue }
        $va = $a.$d; $vb = $b.$d
        if ($va -in @('0','1') -and $vb -in @('0','1')) { $pairs += ,@([int]$va, [int]$vb) }
    }
    $allPairs += $pairs
    $r = Get-Kappa $pairs
    if ($r) { $summary += [pscustomobject]@{ 维度 = $d; 有效对数 = $r.N; Po = $r.Po; Pe = $r.Pe; Kappa = $r.Kappa } }
    else { $summary += [pscustomobject]@{ 维度 = $d; 有效对数 = 0; Po = ''; Pe = ''; Kappa = '' } }
}
$overall = Get-Kappa $allPairs
if ($overall) { $summary += [pscustomobject]@{ 维度 = 'ALL(合并)'; 有效对数 = $overall.N; Po = $overall.Po; Pe = $overall.Pe; Kappa = $overall.Kappa } }

$summary | Format-Table -AutoSize
$summary | Export-Csv -LiteralPath ($Csv -replace '\.csv$', '-kappa.csv') -NoTypeInformation -Encoding UTF8
"已写入: $($Csv -replace '\.csv$', '-kappa.csv')"
