<#
.SYNOPSIS
只读检查认证邮件 OTP 队列深度、未确认数和消费者数量。

.DESCRIPTION
本脚本只执行 rabbitmqctl list_queues，不包含 purge、delete、declare 或队列参数修改。
真实验收请只对隔离容器、独立 vhost 或专用只读监控账号使用，不要操作共享 contest 队列。
#>
[CmdletBinding()]
param(
    [string]$Container = '',
    [string]$RabbitMqCtl = 'rabbitmqctl',
    [string]$Vhost = '/',
    [string]$Queues = 'auth.otp.send.queue,auth.otp.retry.queue,auth.otp.dlq'
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($Vhost)) {
    throw 'Vhost 不能为空。'
}
$queueList = @(
    $Queues -split ',' |
        ForEach-Object { $_.Trim() } |
        Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
)
if ($queueList.Count -eq 0) {
    throw '至少需要指定一个队列。'
}

$ctlArgs = @(
    '-p', $Vhost,
    'list_queues',
    'name',
    'messages_ready',
    'messages_unacknowledged',
    'consumers'
)

$output = $null
$commandText = ''
if (-not [string]::IsNullOrWhiteSpace($Container)) {
    $docker = Get-Command docker -ErrorAction SilentlyContinue
    if (-not $docker) {
        throw '未找到 docker 命令。'
    }
    $output = & docker exec $Container rabbitmqctl @ctlArgs 2>&1
    $commandText = "docker exec $Container rabbitmqctl $($ctlArgs -join ' ')"
} else {
    $ctl = Get-Command $RabbitMqCtl -ErrorAction SilentlyContinue
    if (-not $ctl) {
        throw "未找到 rabbitmqctl：$RabbitMqCtl"
    }
    $output = & $ctl.Source @ctlArgs 2>&1
    $commandText = "$($ctl.Source) $($ctlArgs -join ' ')"
}

if ($LASTEXITCODE -ne 0) {
    $output | ForEach-Object { Write-Host ([string]$_) }
    throw "只读队列检查失败（exit=$LASTEXITCODE）：$commandText"
}

$rows = @()
foreach ($line in @($output)) {
    $text = [string]$line
    if ($text -match '^(?<name>\S+)\s+(?<ready>\d+)\s+(?<unacked>\d+)\s+(?<consumers>\d+)\s*$') {
        if ($queueList -contains $Matches.name) {
            $rows += [pscustomobject]@{
                Queue = $Matches.name
                Ready = [long]$Matches.ready
                Unacked = [long]$Matches.unacked
                Consumers = [int]$Matches.consumers
            }
        }
    }
}

$ordered = @()
foreach ($queue in $queueList) {
    $match = $rows | Where-Object { $_.Queue -eq $queue } | Select-Object -First 1
    if ($null -ne $match) {
        $ordered += $match
    }
}

Write-Host "只读队列检查（vhost=$Vhost）"
if ($ordered.Count -gt 0) {
    $ordered | Format-Table Queue, Ready, Unacked, Consumers -AutoSize |
        Out-String |
        Write-Host
} else {
    Write-Host '未读取到目标队列。'
}

$missing = @($queueList | Where-Object { $_ -notin $ordered.Queue })
if ($missing.Count -gt 0) {
    Write-Warning "未找到队列：$($missing -join ', ')"
    exit 2
}

Write-Host '只读检查完成：未执行 purge、delete、declare、重建或参数修改。'
exit 0
