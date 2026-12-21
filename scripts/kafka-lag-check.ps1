[CmdletBinding()]
param(
    [string]$KafkaContainer = "contest-kafka",
    [string]$BootstrapServer = "localhost:9092",
    [string]$Topic = "contest-behavior",
    [string]$ConsumerGroup = "recommendation-stream",
    [string]$FlinkUrl = "http://localhost:8081",
    [long]$LagThreshold = 1000,
    [int]$MaximumRecommendedParallelism = 3
)

<#
实时推荐 Kafka/Flink 只读巡检脚本。

检查顺序：Topic 分区/副本/保留配置 → Flink 作业状态与各算子反压 →
Consumer Group 各分区已提交位点及 LAG → 状态判断。
脚本只执行 docker exec 查看命令和 Flink REST GET，不提交位点、不改 Topic、
不重启容器、不清理消息。
#>

$ErrorActionPreference = "Stop"

<# 统一执行 docker 命令并收集退出码和输出行，避免某一行被 PowerShell 当成错误中断。 #>
function Invoke-DockerCommand {
    param([string[]]$Arguments)

    $lines = @(& docker @Arguments 2>&1 | ForEach-Object { "$_" })
    return [pscustomobject]@{
        ExitCode = $LASTEXITCODE
        Lines = $lines
    }
}

<# 从 kafka-topics.sh --describe 输出中提取分区数、副本数和 retention.ms。 #>
function Get-TopicSummary {
    param([string[]]$Lines)

    $text = $Lines -join "`n"
    $partitionMatch = [regex]::Match($text, "PartitionCount:\s*(\d+)")
    $replicationMatch = [regex]::Match($text, "ReplicationFactor:\s*(\d+)")
    $retentionMatch = [regex]::Match($text, "retention\.ms=(\d+)")
    $partitionCount = if ($partitionMatch.Success) { [int]$partitionMatch.Groups[1].Value } else { $null }
    $replicationFactor = if ($replicationMatch.Success) { [int]$replicationMatch.Groups[1].Value } else { $null }
    $retentionMs = if ($retentionMatch.Success) { [long]$retentionMatch.Groups[1].Value } else { $null }

    return [pscustomobject]@{
        PartitionCount = $partitionCount
        ReplicationFactor = $replicationFactor
        RetentionMs = $retentionMs
    }
}

<# 从 kafka-consumer-groups.sh --describe 的表格解析目标消费组/Topic 的各分区 LAG。 #>
function Get-LagRows {
    param([string[]]$Lines)

    $rows = @()
    foreach ($line in $Lines) {
        $columns = $line.Trim() -split "\s+"
        $isTargetRow = $columns.Count -ge 6 -and $columns[0] -eq $ConsumerGroup -and $columns[1] -eq $Topic -and $columns[2] -match "^\d+$"
        if ($isTargetRow) {
            $current = if ($columns[3] -match "^\d+$") { [long]$columns[3] } else { $null }
            $logEnd = if ($columns[4] -match "^\d+$") { [long]$columns[4] } else { $null }
            $lag = if ($columns[5] -match "^\d+$") { [long]$columns[5] } else { $null }
            $rows += [pscustomobject]@{
                Partition = [int]$columns[2]
                CurrentOffset = $current
                LogEndOffset = $logEnd
                Lag = $lag
            }
        }
    }
    return $rows
}

<#
读取 Flink REST 的作业总览与各顶点反压采样。
只要高反压成立，即便 LAG 尚未超过阈值也不能判健康；这里返回原始判断材料，
最终状态优先级在脚本末尾统一处理。
#>
function Get-FlinkState {
    param([string]$BaseUrl)

    try {
        $overview = Invoke-RestMethod -Uri "$BaseUrl/jobs/overview" -TimeoutSec 8
        $namedJobs = @($overview.jobs) |
            Where-Object { $_.name -eq "recommendation-stream" } |
            Sort-Object { [long]$_.'start-time' } -Descending
        $job = $namedJobs |
            Where-Object { $_.state -eq "RUNNING" } |
            Select-Object -First 1
        if ($null -eq $job) {
            $job = $namedJobs | Select-Object -First 1
        }

        if ($null -eq $job) {
            return [pscustomobject]@{
                Reachable = $true
                Job = $null
                Backpressure = @()
                MaxBackpressuredRatio = 0.0
                HighestBackpressureLevel = "NOT_AVAILABLE"
            }
        }

        $backpressure = @()
        try {
            $jobDetail = Invoke-RestMethod -Uri "$BaseUrl/jobs/$($job.jid)" -TimeoutSec 8
            foreach ($vertex in @($jobDetail.vertices)) {
                try {
                    $sample = Invoke-RestMethod `
                        -Uri "$BaseUrl/jobs/$($job.jid)/vertices/$($vertex.id)/backpressure" `
                        -TimeoutSec 10
                    $subtaskRatios = @(
                        $sample.subtasks |
                            Where-Object { $null -ne $_.ratio } |
                            ForEach-Object { [double]$_.ratio }
                    )
                    $subtaskIdleRatios = @(
                        $sample.subtasks |
                            Where-Object { $null -ne $_.idleRatio } |
                            ForEach-Object { [double]$_.idleRatio }
                    )
                    $ratio = if ($subtaskRatios.Count -gt 0) {
                        [double](($subtaskRatios | Measure-Object -Maximum).Maximum)
                    } elseif ($null -ne $sample.backPressuredRatio) {
                        [double]$sample.backPressuredRatio
                    } else {
                        0.0
                    }
                    $idleRatio = if ($subtaskIdleRatios.Count -gt 0) {
                        [double](($subtaskIdleRatios | Measure-Object -Maximum).Maximum)
                    } elseif ($null -ne $sample.idleRatio) {
                        [double]$sample.idleRatio
                    } else {
                        $null
                    }
                    $level = if ($sample.backpressureLevel) {
                        [string]$sample.backpressureLevel
                    } else {
                        [string]$sample.'backpressure-level'
                    }
                    $backpressure += [pscustomobject]@{
                        Vertex = $vertex.name
                        Level = $level
                        BackpressuredRatio = [math]::Round($ratio, 4)
                        IdleRatio = if ($null -ne $idleRatio) { [math]::Round($idleRatio, 4) } else { $null }
                    }
                } catch {
                    $backpressure += [pscustomobject]@{
                        Vertex = $vertex.name
                        Level = "UNAVAILABLE"
                        BackpressuredRatio = $null
                        IdleRatio = $null
                    }
                }
            }
        } catch {
            $backpressure += [pscustomobject]@{
                Vertex = "ALL"
                Level = "UNAVAILABLE"
                BackpressuredRatio = $null
                IdleRatio = $null
            }
        }

        $ratios = @($backpressure | Where-Object { $null -ne $_.BackpressuredRatio } | ForEach-Object { [double]$_.BackpressuredRatio })
        $maxRatio = if ($ratios.Count -gt 0) { ($ratios | Measure-Object -Maximum).Maximum } else { 0.0 }
        $levels = @($backpressure | Where-Object { $_.Level -notin "UNAVAILABLE", "UNKNOWN", "NOT_AVAILABLE" } | ForEach-Object { $_.Level })
        $highestLevel = if ($levels -contains "high") {
            "high"
        } elseif ($levels -contains "low") {
            "low"
        } elseif ($levels.Count -gt 0) {
            "ok"
        } else {
            "UNAVAILABLE"
        }

        return [pscustomobject]@{
            Reachable = $true
            Job = $job
            Backpressure = $backpressure
            MaxBackpressuredRatio = [math]::Round([double]$maxRatio, 4)
            HighestBackpressureLevel = $highestLevel
        }
    } catch {
        return [pscustomobject]@{
            Reachable = $false
            Job = $null
            Backpressure = @()
            MaxBackpressuredRatio = $null
            HighestBackpressureLevel = "UNAVAILABLE"
            Error = $_.Exception.Message
        }
    }
}

<# 先确认 Kafka 容器真的在运行，避免后续把“容器不存在”误报成“Topic 正常”。 #>
$running = & docker inspect --format "{{.State.Running}}" $KafkaContainer 2>$null
if ($LASTEXITCODE -ne 0 -or "$running".Trim() -ne "true") {
    throw "Kafka 容器 $KafkaContainer 未运行，无法执行只读检查"
}

Write-Host "=== Kafka Topic ==="
# 读取 Topic 配置，同时用于后续完整性判断：Topic 有几个分区就必须解析到几个分区。
$topicResult = Invoke-DockerCommand @(
    "exec", $KafkaContainer,
    "/opt/kafka/bin/kafka-topics.sh",
    "--bootstrap-server", $BootstrapServer,
    "--describe",
    "--topic", $Topic
)
$topicResult.Lines | ForEach-Object { Write-Host $_ }
if ($topicResult.ExitCode -ne 0) {
    throw "读取 Topic $Topic 失败"
}
$topicSummary = Get-TopicSummary -Lines $topicResult.Lines

Write-Host ""
Write-Host "=== Flink 作业状态与反压 ==="
# Flink REST 不可达和作业未运行是两种不同故障，后面会输出不同状态码。
$flink = Get-FlinkState -BaseUrl $FlinkUrl
if (-not $flink.Reachable) {
    Write-Host "Flink REST 不可达: $($flink.Error)"
} elseif ($null -eq $flink.Job) {
    Write-Host "未找到名为 recommendation-stream 的 Flink 作业"
} else {
    Write-Host "作业名称: $($flink.Job.name)"
    Write-Host "作业ID:   $($flink.Job.jid)"
    Write-Host "作业状态: $($flink.Job.state)"
    if ($flink.Backpressure.Count -eq 0) {
        Write-Host "反压采样: 暂无可解析数据"
    } else {
        $flink.Backpressure |
            Format-Table Vertex, Level, BackpressuredRatio, IdleRatio -AutoSize |
            Out-String |
            Write-Host
    }
    Write-Host "最高反压等级: $($flink.HighestBackpressureLevel)"
    Write-Host "最大反压比例: $($flink.MaxBackpressuredRatio)"
}
$jobRunning = $null -ne $flink.Job -and $flink.Job.state -eq "RUNNING"

Write-Host ""
Write-Host "=== Kafka Consumer LAG ==="
# 只读取消费组已提交位点；LAG = LogEndOffset - CurrentOffset。
$groupResult = Invoke-DockerCommand @(
    "exec", $KafkaContainer,
    "/opt/kafka/bin/kafka-consumer-groups.sh",
    "--bootstrap-server", $BootstrapServer,
    "--describe",
    "--group", $ConsumerGroup
)
$groupResult.Lines | ForEach-Object { Write-Host $_ }
if ($groupResult.ExitCode -ne 0) {
    Write-Host "Consumer Group $ConsumerGroup 暂无已提交位点或尚不存在"
}
if ($jobRunning -and ($groupResult.Lines -join "`n") -match "has no active members") {
    Write-Host "说明: Flink KafkaSource 可能使用直接分配分区的方式，因此 Consumer Group 不显示 active member；以作业状态和已提交 Offset 为准。"
}

$lagRows = @(Get-LagRows -Lines $groupResult.Lines)
$numericLagRows = @($lagRows | Where-Object { $null -ne $_.Lag })
$totalLag = if ($numericLagRows.Count -gt 0) {
    [long](($numericLagRows | Measure-Object -Property Lag -Sum).Sum)
} else {
    $null
}
$maximumPartitionLag = if ($numericLagRows.Count -gt 0) {
    [long](($numericLagRows | Measure-Object -Property Lag -Maximum).Maximum)
} else {
    $null
}

$partitionCountKnown = $null -ne $topicSummary.PartitionCount -and $topicSummary.PartitionCount -gt 0
$expectedPartitions = if ($partitionCountKnown) {
    @(0..($topicSummary.PartitionCount - 1))
} else {
    @()
}
$parsedPartitions = @(
    $lagRows |
        ForEach-Object { [int]$_.Partition } |
        Sort-Object -Unique
)
$numericLagPartitions = @(
    $numericLagRows |
        ForEach-Object { [int]$_.Partition } |
        Sort-Object -Unique
)
$missingPartitions = @($expectedPartitions | Where-Object { $parsedPartitions -notcontains $_ })
$nullLagPartitions = @(
    $lagRows |
        Where-Object { $null -eq $_.Lag } |
        ForEach-Object { [int]$_.Partition } |
        Sort-Object -Unique
)
$unexpectedPartitions = if ($partitionCountKnown) {
    @($parsedPartitions | Where-Object { $_ -lt 0 -or $_ -ge $topicSummary.PartitionCount })
} else {
    @()
}

# 只有所有预期分区都出现、每个分区 LAG 都是数字且没有额外分区时，才允许用总 LAG 判断健康。
$incompleteReasons = @()
if (-not $partitionCountKnown) {
    $incompleteReasons += "Topic 分区数未知"
}
if ($missingPartitions.Count -gt 0) {
    $incompleteReasons += "缺少分区 $($missingPartitions -join ', ')"
}
if ($nullLagPartitions.Count -gt 0) {
    $incompleteReasons += "分区 LAG 为 null：$($nullLagPartitions -join ', ')"
}
if ($unexpectedPartitions.Count -gt 0) {
    $incompleteReasons += "出现预期范围外分区 $($unexpectedPartitions -join ', ')"
}
$hasCompleteLag = $partitionCountKnown `
    -and $missingPartitions.Count -eq 0 `
    -and $nullLagPartitions.Count -eq 0 `
    -and $unexpectedPartitions.Count -eq 0 `
    -and $parsedPartitions.Count -eq $topicSummary.PartitionCount `
    -and $numericLagPartitions.Count -eq $topicSummary.PartitionCount
if (-not $hasCompleteLag -and $incompleteReasons.Count -eq 0) {
    $incompleteReasons += "已解析的分区集合存在重复或不满足完整分区要求"
}

Write-Host ""
Write-Host "=== LAG 汇总 ==="
if ($lagRows.Count -gt 0) {
    $lagRows | Sort-Object Partition | Format-Table Partition, CurrentOffset, LogEndOffset, Lag -AutoSize | Out-String | Write-Host
}
Write-Host "Topic 分区数: $(if ($null -ne $topicSummary.PartitionCount) { $topicSummary.PartitionCount } else { '未知' })"
Write-Host "已解析分区数: $($lagRows.Count)"
Write-Host "分区 LAG 解析: $(if ($hasCompleteLag) { '完整' } else { '不完整' })"
if (-not $hasCompleteLag) {
    Write-Host "不完整原因: $($incompleteReasons -join '；')"
}
Write-Host "总 LAG: $(if ($hasCompleteLag) { $totalLag } elseif ($null -ne $totalLag) { "$totalLag（仅已解析分区，不可用于健康判断）" } else { 'n/a' })"
Write-Host "最大分区 LAG: $(if ($null -ne $maximumPartitionLag) { $maximumPartitionLag } else { 'n/a' })"
Write-Host "阈值: $LagThreshold"

$hasLag = $numericLagRows.Count -gt 0
$hasBackpressure = $flink.HighestBackpressureLevel -eq "high" -or (
    $null -ne $flink.MaxBackpressuredRatio -and $flink.MaxBackpressuredRatio -ge 0.5
)
$recommendedParallelism = if ($null -ne $topicSummary.PartitionCount) {
    [math]::Min($MaximumRecommendedParallelism, $topicSummary.PartitionCount)
} else {
    $MaximumRecommendedParallelism
}

$status = "HEALTHY"
$advice = "全部分区 LAG 已完整解析且未超过阈值；继续连续观察，确认 LAG 不持续上升。"

# 判断优先级必须固定：Flink 不可达 → 作业未运行 → 无 LAG → 高反压 → LAG 不完整 → 超阈值。
if (-not $flink.Reachable) {
    $status = "FLINK_REST_UNREACHABLE"
    $advice = "先恢复 Flink 或检查 Flink REST 地址；Flink 不可访问时不能只看 Kafka LAG 判断消费是否正常。"
} elseif (-not $jobRunning) {
    $status = "FLINK_NOT_RUNNING"
    $advice = "先提交或恢复 recommendation-stream 作业并确认 Checkpoint；当前 LAG 不能说明实时消费正常。"
} elseif (-not $hasLag) {
    $status = "NO_COMMITTED_LAG"
    $advice = "暂无可用消费位点：确认作业已连接同一 Consumer Group、Topic 有数据，并等待首轮 Checkpoint 完成。"
} elseif ($hasBackpressure) {
    $status = "RUNNING_WITH_BACKPRESSURE"
    $advice = if ($hasCompleteLag) {
        "检测到高反压：先检查下游 Redis、网络和慢算子；反压未解除时不要先增加并行度，即使当前全部分区 LAG 未超过阈值也不能判定健康。"
    } else {
        "检测到高反压，先检查下游 Redis、网络和慢算子；反压未解除时不要先增加并行度。同时分区 LAG 解析不完整（$($incompleteReasons -join '；')），不要用部分 LAG 判断健康。"
    }
} elseif (-not $hasCompleteLag) {
    $status = "INCOMPLETE_LAG"
    $advice = "分区 LAG 解析不完整（$($incompleteReasons -join '；')）。不要把已解析分区相加后判断健康；请核对 Topic 分区数、Consumer Group 是否已为所有分区提交位点及 kafka-consumer-groups.sh 输出后重新运行。"
} elseif ($totalLag -gt $LagThreshold) {
    $status = "RUNNING_WITH_LAG"
    $advice = "Flink 作业正常且未发现高反压，但存在积压：连续确认 LAG 持续上升后，先增加 TaskManager Slot，再把 RECOMMENDATION_PARALLELISM 调到最多 $recommendedParallelism（Topic 当前 $($topicSummary.PartitionCount) 个分区）。"
}

Write-Host ""
Write-Host "=== 判断与处置提示 ==="
Write-Host "状态: $status"
Write-Host "建议: $advice"
