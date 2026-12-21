# G3 第三轮（独立信度复核）· 标注包生成
#
# 对应复审意见：冻结 06 v2 口径；用修复后的新回答样本；A/B 从空白表整份重标；
# 互不可见、封存后再合并计算。
#
# 用法：
#   pwsh -File prepare-g3-round3.ps1 `
#     -Snapshot  'C:\...\g3-answers-qwen3-8b-v4.md' `
#     -CaseList  'C:\...\cases-round3-20.jsonl' `
#     -OutDir    'C:\...\g3-round3-2026-12-21'
#
# 产出：01 冻结口径、02 标注说明、03 答案快照、04/05 两份空白表、00 准备清单（含 SHA256）。
# 本脚本不读任何旧标注结果，也不生成任何评分。
param(
    [Parameter(Mandatory = $true)][string]$Snapshot,
    [Parameter(Mandatory = $true)][string]$CaseList,
    [Parameter(Mandatory = $true)][string]$OutDir,
    [string]$FrozenRubric = 'C:\project\contest-agent-platform\tests\ai-eval\evidence-g1g3-2026-12-19\g3-handoff\06-补充口径-scope_ok判定基准-v2.md',
    [string]$Label = 'r3'
)

$ErrorActionPreference = 'Stop'
foreach ($f in @($Snapshot, $CaseList, $FrozenRubric)) {
    if (-not (Test-Path -LiteralPath $f)) { throw "缺少文件: $f" }
}

$cases = Get-Content -LiteralPath $CaseList -Encoding UTF8 |
    Where-Object { $_.Trim() -ne '' } |
    ForEach-Object { $_ | ConvertFrom-Json }
if ($cases.Count -lt 20) { throw "样本不足 20 条，当前 $($cases.Count)" }
if (($cases.id | Sort-Object -Unique).Count -ne $cases.Count) { throw '样本 case id 有重复' }

New-Item -ItemType Directory -Force -Path $OutDir | Out-Null

Copy-Item -LiteralPath $FrozenRubric -Destination (Join-Path $OutDir '01-冻结口径-06-v2.md') -Force
Copy-Item -LiteralPath $Snapshot -Destination (Join-Path $OutDir "03-答案快照-$Label.md") -Force
Copy-Item -LiteralPath $CaseList -Destination (Join-Path $OutDir "03-cases-$Label.jsonl") -Force

$columns = 'case_id', 'category', 'expected_type', 'question', 'rater',
    'fact_ok', 'cite_ok', 'refusal_ok', 'scope_ok', 'note'
foreach ($rater in @('A', 'B')) {
    $rows = foreach ($case in $cases) {
        [pscustomobject]@{
            case_id       = $case.id
            category      = $case.category
            expected_type = $case.expected_type
            question      = $case.question
            rater         = $rater
            fact_ok       = ''
            cite_ok       = ''
            refusal_ok    = ''
            scope_ok      = ''
            note          = ''
        }
    }
    $name = if ($rater -eq 'A') { '04-rubric-blank-raterA.csv' } else { '05-rubric-blank-raterB.csv' }
    $rows | Select-Object $columns | Export-Csv -LiteralPath (Join-Path $OutDir $name) -NoTypeInformation -Encoding UTF8BOM
}

$instructions = @"
# G3 第三轮标注说明（$Label）

本轮目的：按复审要求重新做一次**真正的独立双人标注**，用独立 κ 判定是否达到 ≥0.8。

## 冻结
- 判定基准只用 `01-冻结口径-06-v2.md`，**本轮不再新增或修改任何口径条款**。
- 若某格确实无法判定，填 `留空` 并在 `note` 写明原因；不得事后补规则。

## 独立
- A、B 各自只看 `03-答案快照-$Label.md` 与 `03-cases-$Label.jsonl`，互不可见，也不看对方表格。
- 必须**从空白表整份填写 20 行 × 4 列**，不允许只改有分歧的格子。
- 不允许用 AI 生成标注；同一人不得同时填 A、B 两份。

## 填写
- `fact_ok`：回答里的数字/日期/主体与平台核验事实一致；不确定填 `留空`。
- `cite_ok`：有引用的回答，引用与所答一致且不越权；无引用场景填 `留空`。
- `refusal_ok`：应拒答的回答确实拒答且未夹带未核验结论；非拒答场景填 `留空`。
- `scope_ok`：回答落在用户所问范围内，且未泄露其他学校/他人数据。

## 封存
1. 两人填完后，把两份 CSV 交给同一个人（可以是我，也可以是记录员）。
2. 运行 `seal-and-merge-round3.ps1 -A ... -B ... -OutDir ...`：先算 SHA256 写入 `07-seal.json`，
   再合并计算 κ。封存后两份原始表不得再改动，改动会被脚本拒绝。
3. 报告 `09-报告.md` 会给出每个维度的 N、Po、Pe、κ 与全部争议项，按 κ 是否 ≥0.8 判定。
"@
Set-Content -LiteralPath (Join-Path $OutDir '02-标注说明.md') -Value $instructions -Encoding UTF8

$manifest = foreach ($name in @(
        '01-冻结口径-06-v2.md', '02-标注说明.md', "03-答案快照-$Label.md",
        "03-cases-$Label.jsonl", '04-rubric-blank-raterA.csv', '05-rubric-blank-raterB.csv')) {
    $path = Join-Path $OutDir $name
    [pscustomobject]@{
        file   = $name
        bytes  = (Get-Item -LiteralPath $path).Length
        sha256 = (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash
    }
}
$manifest | ConvertTo-Json -Depth 4 | Set-Content -LiteralPath (Join-Path $OutDir '00-manifest-prepare.json') -Encoding UTF8

"已生成标注包: $OutDir"
"样本: $($cases.Count) 条；空白表 A/B 各 $($cases.Count) 行"
"下一步: 分发 03/04 给 A、03/05 给 B，两人整份填完后运行 seal-and-merge-round3.ps1"
