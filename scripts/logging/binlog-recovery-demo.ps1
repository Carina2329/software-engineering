[CmdletBinding()]
param(
    [string]$BaseSqlPath = '',
    [string]$OutputDirectory = '',
    [string]$MysqlImage = 'percona:8.0',
    [ValidatePattern('^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$')]
    [string]$TraceId = 'trace-binlog-recovery-demo',
    [switch]$KeepContainers
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$OutputEncoding = [System.Text.UTF8Encoding]::new($false)

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
if ([string]::IsNullOrWhiteSpace($BaseSqlPath)) {
    $BaseSqlPath = Join-Path $repoRoot 'docs/sql/2026-11-08-contest-db-base.sql'
}
$BaseSqlPath = (Resolve-Path -LiteralPath $BaseSqlPath).Path

$runKey = [Guid]::NewGuid().ToString('N').Substring(0, 10)
$sourceContainer = "contest-log-recovery-a-$runKey"
$targetContainer = "contest-log-recovery-b-$runKey"
$volumeName = "contest-log-recovery-$runKey"
$databaseName = 'contest_db'
$seriesCode = 'RECOVERY-DEMO-20261217'
$legitimateTraceId = "trace-legit-$runKey"
$originalIntro = '恢复前原始简介'
$legitimateIntro = '正常业务更新：必须通过 binlog 回放保留'
$mistakenIntro = '误操作覆盖：恢复时不应保留'

$randomBytes = New-Object byte[] 24
$random = [System.Security.Cryptography.RandomNumberGenerator]::Create()
try {
    $random.GetBytes($randomBytes)
}
finally {
    $random.Dispose()
}
$rootPassword = [Convert]::ToBase64String($randomBytes) -replace '[^A-Za-z0-9]', ''

function Invoke-Docker {
    param(
        [Parameter(Mandatory = $true)]
        [string[]]$Arguments,
        [AllowNull()]
        [string]$InputText,
        [switch]$AllowFailure
    )

    if ($PSBoundParameters.ContainsKey('InputText')) {
        $rawOutput = @($InputText | & docker @Arguments 2>&1)
    }
    else {
        $rawOutput = @(& docker @Arguments 2>&1)
    }
    $exitCode = $LASTEXITCODE
    $text = ($rawOutput | ForEach-Object { $_.ToString() }) -join "`n"
    if (-not $AllowFailure -and $exitCode -ne 0) {
        throw "docker 命令执行失败（exit=$exitCode）。`n$text"
    }
    return [pscustomobject]@{
        ExitCode = $exitCode
        Text     = $text
    }
}

function Invoke-MySql {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ContainerName,
        [Parameter(Mandatory = $true)]
        [string]$Sql
    )

    $shell = "MYSQL_PWD=`"`$MYSQL_ROOT_PASSWORD`" mysql --batch --raw --skip-column-names -uroot $databaseName"
    return (Invoke-Docker -Arguments @('exec', '-i', $ContainerName, 'sh', '-lc', $shell) -InputText $Sql).Text.Trim()
}

function Wait-MySqlReady {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ContainerName
    )

    $deadline = (Get-Date).AddSeconds(90)
    while ((Get-Date) -lt $deadline) {
        $probe = Invoke-Docker -AllowFailure -Arguments @(
            'exec', $ContainerName, 'sh', '-lc',
            'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql --batch --skip-column-names -uroot -e "SELECT 1;"'
        )
        if ($probe.ExitCode -eq 0 -and $probe.Text.Trim() -eq '1') {
            return
        }
        $state = Invoke-Docker -AllowFailure -Arguments @(
            'inspect', '-f', '{{.State.Running}}', $ContainerName
        )
        if ($state.ExitCode -ne 0 -or $state.Text.Trim() -ne 'true') {
            throw "MySQL 容器 $ContainerName 未进入就绪状态。`n$($probe.Text)"
        }
        Start-Sleep -Seconds 1
    }
    throw "等待 MySQL 容器 $ContainerName 就绪超时。"
}

function Start-IsolatedMySql {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ContainerName,
        [Parameter(Mandatory = $true)]
        [int]$ServerId,
        [switch]$EnableBinlog
    )

    $arguments = @(
        'run', '--rm', '-d',
        '--name', $ContainerName,
        '--network', 'none',
        '--label', "contest.log-recovery.run=$runKey",
        '--mount', "type=volume,source=$volumeName,target=/recovery",
        '--env', "MYSQL_ROOT_PASSWORD=$rootPassword",
        '--env', "MYSQL_DATABASE=$databaseName",
        '--env', 'TZ=Asia/Shanghai',
        $MysqlImage,
        "--server-id=$ServerId",
        '--character-set-server=utf8mb4',
        '--collation-server=utf8mb4_unicode_ci'
    )
    if ($EnableBinlog) {
        $arguments += @(
            '--log-bin=mysql-bin',
            '--binlog-format=ROW',
            '--binlog-row-image=FULL',
            '--binlog-expire-logs-seconds=86400'
        )
    }

    $result = Invoke-Docker -Arguments $arguments
    Write-Host "已启动隔离 MySQL：$ContainerName（未发布宿主机端口）"
    return $result.Text.Trim()
}

function Read-ContestState {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ContainerName
    )

    $row = Invoke-MySql -ContainerName $ContainerName -Sql @"
SELECT intro, version
FROM contest
WHERE series_code = '$seriesCode' AND deleted = 0
LIMIT 1;
"@
    $fields = $row -split "`t", 2
    if ($fields.Count -ne 2) {
        throw "容器 $ContainerName 中未读到演示竞赛状态：$row"
    }
    return [pscustomobject]@{
        Intro   = $fields[0]
        Version = [int]$fields[1]
    }
}

function Read-TraceCount {
    param(
        [Parameter(Mandatory = $true)]
        [string]$ContainerName,
        [Parameter(Mandatory = $true)]
        [string]$Trace
    )

    return [int]((Invoke-MySql -ContainerName $ContainerName -Sql @"
SELECT COUNT(*) FROM sys_oper_log
WHERE trace_id = '$Trace' AND deleted = 0;
"@).Trim())
}

$report = $null
$failure = $null
$cleanupSucceeded = $true

try {
    if ($MysqlImage -notmatch '^[A-Za-z0-9._/-]+(?::[A-Za-z0-9._-]+)?$') {
        throw 'MysqlImage 参数格式无效。'
    }
    $dockerVersion = Invoke-Docker -Arguments @('version', '--format', '{{.Server.Version}}')
    Write-Host "Docker 可用，引擎版本 $($dockerVersion.Text.Trim())。"

    Invoke-Docker -Arguments @('volume', 'create', $volumeName) | Out-Null
    Start-IsolatedMySql -ContainerName $sourceContainer -ServerId 9101 -EnableBinlog | Out-Null
    Start-IsolatedMySql -ContainerName $targetContainer -ServerId 9201 | Out-Null
    Wait-MySqlReady -ContainerName $sourceContainer
    Wait-MySqlReady -ContainerName $targetContainer
    $binlogTool = Invoke-Docker -AllowFailure -Arguments @(
        'exec', $targetContainer, 'sh', '-lc', 'command -v mysqlbinlog'
    )
    if ($binlogTool.ExitCode -ne 0) {
        throw "MySQL 镜像 $MysqlImage 不包含 mysqlbinlog；请使用自带该工具的镜像（默认 percona:8.0）。"
    }

    $baseSql = [System.IO.File]::ReadAllText($BaseSqlPath, [System.Text.Encoding]::UTF8)
    Invoke-MySql -ContainerName $sourceContainer -Sql $baseSql | Out-Null
    Write-Host '已在源演示容器 A 导入项目基础表结构。'

    $baselineTraceId = "trace-baseline-$runKey"
    $baselineSql = @"
SET NAMES utf8mb4;
START TRANSACTION;
INSERT INTO contest
    (contest_name, series_code, level, organizer, intro, created_by, version)
VALUES
    ('binlog 恢复验收演示竞赛', '$seriesCode', 'NATIONAL', '验收演示组委会', '$originalIntro', 0, 0);
INSERT INTO sys_oper_log
    (user_id, module, operation, request_uri, request_method, params, ip, duration_ms,
     result, trace_id, created_at, created_by)
VALUES
    (1, 'CONTEST', 'CONTEST_CREATE', '/api/v1/contests/recovery-demo', 'POST',
     '{"series_code":"$seriesCode"}', '203.0.113.20', 18, 0,
     '$baselineTraceId', NOW(), 1);
COMMIT;
"@
    Invoke-MySql -ContainerName $sourceContainer -Sql $baselineSql | Out-Null

    $sourceDumpHelp = Invoke-Docker -Arguments @(
        'exec', $sourceContainer, 'sh', '-lc',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysqldump --help'
    )
    $usesSourcePositionNames = $sourceDumpHelp.Text -match '(?m)^\s*--source-data'
    $positionOption = if ($usesSourcePositionNames) { '--source-data=2' } else { '--master-data=2' }
    $positionMarker = if ($usesSourcePositionNames) { 'SOURCE_LOG' } else { 'MASTER_LOG' }

    $backupShell = @"
set -e
mkdir -p /recovery/backup /recovery/binlog
MYSQL_PWD="`$MYSQL_ROOT_PASSWORD" mysqldump -uroot --single-transaction --routines --triggers $positionOption $databaseName > /recovery/backup/contest_db.sql
"@
    Invoke-Docker -Arguments @('exec', '-u', 'root', $sourceContainer, 'sh', '-lc', $backupShell) | Out-Null
    $backupText = (Invoke-Docker -Arguments @(
        'exec', '-u', 'root', $sourceContainer, 'cat', '/recovery/backup/contest_db.sql'
    )).Text
    $positionMatch = [regex]::Match(
        $backupText,
        "(?m)^-- CHANGE .*?(?<kind>SOURCE|MASTER)_LOG_FILE='(?<file>[^']+)',\s*(?:SOURCE|MASTER)_LOG_POS=(?<position>\d+)"
    )
    if (-not $positionMatch.Success) {
        throw '未能从逻辑备份中解析 SOURCE_LOG_* 或 MASTER_LOG_* 回放起点。'
    }
    $startFile = $positionMatch.Groups['file'].Value
    $startPosition = [long]$positionMatch.Groups['position'].Value
    $positionMarker = "$($positionMatch.Groups['kind'].Value)_LOG"
    Write-Host "逻辑备份内嵌起点：$startFile @ $startPosition（唯一回放起点）。"

    # 主动制造一次轮转，确保自动演示实际覆盖“备份起点与误操作不在同一 binlog 文件”的场景。
    Invoke-MySql -ContainerName $sourceContainer -Sql 'FLUSH BINARY LOGS;' | Out-Null
    Write-Host '已在备份后主动轮转 binlog，多文件解码与回放区间将通过本次运行验证。'

    $legitimateSql = @"
SET NAMES utf8mb4;
START TRANSACTION;
UPDATE contest
SET intro = '$legitimateIntro', version = version + 1, updated_by = 1
WHERE series_code = '$seriesCode' AND deleted = 0;
INSERT INTO sys_oper_log
    (user_id, module, operation, request_uri, request_method, params, ip, duration_ms,
     result, trace_id, created_at, created_by)
VALUES
    (1, 'CONTEST', 'CONTEST_UPDATE', '/api/v1/contests/recovery-demo', 'PATCH',
     '{"intro":"正常业务更新"}', '203.0.113.21', 24, 0,
     '$legitimateTraceId', NOW(), 1);
COMMIT;
"@
    Invoke-MySql -ContainerName $sourceContainer -Sql $legitimateSql | Out-Null

    $stopStatus = Invoke-MySql -ContainerName $sourceContainer -Sql 'SHOW MASTER STATUS;'
    $stopFields = $stopStatus -split "`t"
    if ($stopFields.Count -lt 2) {
        throw "无法记录误操作前的安全停止位点：$stopStatus"
    }
    $stopFile = $stopFields[0]
    $stopPosition = [long]$stopFields[1]

    $mistakeSql = @"
SET NAMES utf8mb4;
START TRANSACTION;
UPDATE contest
SET intro = '$mistakenIntro', version = version + 1, updated_by = 99
WHERE series_code = '$seriesCode' AND deleted = 0;
INSERT INTO sys_oper_log
    (user_id, module, operation, request_uri, request_method, params, ip, duration_ms,
     result, trace_id, created_at, created_by)
VALUES
    (1, 'CONTEST', 'CONTEST_UPDATE', '/api/v1/contests/recovery-demo', 'PATCH',
     '{"intro":"误操作覆盖"}', '203.0.113.99', 31, 0,
     '$TraceId', NOW(), 99);
COMMIT;
"@
    Invoke-MySql -ContainerName $sourceContainer -Sql $mistakeSql | Out-Null

    $lookupRow = Invoke-MySql -ContainerName $sourceContainer -Sql @"
SELECT trace_id, DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s'), module,
       operation, request_uri, params
FROM sys_oper_log
WHERE trace_id = '$TraceId' AND deleted = 0
LIMIT 1;
"@
    $lookupFields = $lookupRow -split "`t"
    if ($lookupFields.Count -ne 6 -or $lookupFields[0] -ne $TraceId) {
        throw "未能根据 trace_id 从 sys_oper_log 定位误操作：$lookupRow"
    }
    $sourceAfterMistake = Read-ContestState -ContainerName $sourceContainer

    Invoke-MySql -ContainerName $sourceContainer -Sql 'FLUSH BINARY LOGS;' | Out-Null
    Invoke-Docker -Arguments @(
        'exec', '-u', 'root', $sourceContainer, 'sh', '-lc',
        'set -e; mkdir -p /recovery/binlog; cp /var/lib/mysql/mysql-bin.[0-9]* /recovery/binlog/'
    ) | Out-Null

    $binlogListText = (Invoke-Docker -Arguments @(
        'exec', '-u', 'root', $targetContainer, 'sh', '-lc',
        'for f in /recovery/binlog/mysql-bin.[0-9]*; do basename "$f"; done | sort -V'
    )).Text.Trim()
    $binlogFiles = @($binlogListText -split "`r?`n" | Where-Object { $_ })
    if ($binlogFiles.Count -eq 0 -or
        $binlogFiles -notcontains $startFile -or
        $binlogFiles -notcontains $stopFile) {
        throw "复制到共享目录的 binlog 文件不完整：$binlogListText"
    }

    $startIndex = [Array]::IndexOf($binlogFiles, $startFile)
    $stopIndex = [Array]::IndexOf($binlogFiles, $stopFile)
    if ($startIndex -lt 0 -or $stopIndex -lt $startIndex) {
        throw "回放边界无效：start=$startFile@$startPosition stop=$stopFile@$stopPosition"
    }
    $replayFiles = @($binlogFiles[$startIndex..$stopIndex])
    $decodedCommands = [System.Collections.Generic.List[string]]::new()
    foreach ($file in $replayFiles) {
        $arguments = @('mysqlbinlog', '--base64-output=DECODE-ROWS', '-vv')
        if ($file -eq $startFile) {
            $arguments += "--start-position=$startPosition"
        }
        $arguments += "/recovery/binlog/$file"
        $decodedCommands.Add(($arguments -join ' '))
    }
    $decodeShell = "{`n$($decodedCommands -join "`n")`n}"
    $decoded = (Invoke-Docker -Arguments @(
        'exec', '-u', 'root', $targetContainer, 'bash', '-lc', $decodeShell
    )).Text
    $decodedHasTrace = $decoded.Contains($TraceId)
    $decodedHasMistake = $decoded.Contains($mistakenIntro)
    if (-not $decodedHasTrace -or -not $decodedHasMistake) {
        throw '解码后的 binlog 中未同时找到 trace_id 与误操作内容。'
    }

    Invoke-Docker -Arguments @(
        'exec', '-u', 'root', $targetContainer, 'sh', '-lc',
        'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" mysql -uroot contest_db < /recovery/backup/contest_db.sql'
    ) | Out-Null
    $targetAfterBackup = Read-ContestState -ContainerName $targetContainer
    $legitBeforeReplay = Read-TraceCount -ContainerName $targetContainer -Trace $legitimateTraceId
    if ($targetAfterBackup.Intro -ne $originalIntro -or
        $targetAfterBackup.Version -ne 0 -or
        $legitBeforeReplay -ne 0) {
        throw '逻辑备份还原后的目标库基线状态不符合预期。'
    }

    $replayCommands = [System.Collections.Generic.List[string]]::new()
    foreach ($file in $replayFiles) {
        # DECODE-ROWS/-vv 只用于人工阅读；实际回放必须保留可执行的 BINLOG 行事件。
        $arguments = @('mysqlbinlog')
        if ($file -eq $startFile) {
            $arguments += "--start-position=$startPosition"
        }
        if ($file -eq $stopFile) {
            $arguments += "--stop-position=$stopPosition"
        }
        $arguments += "/recovery/binlog/$file"
        $replayCommands.Add(($arguments -join ' '))
    }
    $replayShell = "set -o pipefail`n{`n$($replayCommands -join "`n")`n} | MYSQL_PWD=`"`$MYSQL_ROOT_PASSWORD`" mysql --binary-mode=1 -uroot $databaseName"
    Invoke-Docker -Arguments @('exec', '-u', 'root', $targetContainer, 'bash', '-lc', $replayShell) | Out-Null

    $targetAfterRecovery = Read-ContestState -ContainerName $targetContainer
    $legitAfterRecovery = Read-TraceCount -ContainerName $targetContainer -Trace $legitimateTraceId
    $mistakeAfterRecovery = Read-TraceCount -ContainerName $targetContainer -Trace $TraceId
    if ($sourceAfterMistake.Intro -ne $mistakenIntro -or $sourceAfterMistake.Version -ne 2) {
        throw '源演示容器未呈现预期误操作结果。'
    }
    if ($targetAfterRecovery.Intro -ne $legitimateIntro -or
        $targetAfterRecovery.Version -ne 1 -or
        $legitAfterRecovery -ne 1 -or
        $mistakeAfterRecovery -ne 0) {
        throw (
            "目标库恢复到误操作前时点后的校验失败：" +
            "intro=$($targetAfterRecovery.Intro), version=$($targetAfterRecovery.Version), " +
            "legitimate_traces=$legitAfterRecovery, mistake_traces=$mistakeAfterRecovery"
        )
    }

    $decodedLines = $decoded -split "`r?`n"
    $traceLineIndex = [Array]::IndexOf($decodedLines, ($decodedLines | Where-Object { $_ -like "*$TraceId*" } | Select-Object -First 1))
    if ($traceLineIndex -lt 0) {
        $traceLineIndex = 0
    }
    $excerptStart = [Math]::Max(0, $traceLineIndex - 8)
    $excerptEnd = [Math]::Min($decodedLines.Count - 1, $traceLineIndex + 18)
    $decodedExcerpt = ($decodedLines[$excerptStart..$excerptEnd] -join "`n")

    $report = [ordered]@{
        generated_at = (Get-Date).ToString('o')
        success      = $true
        mysql_image  = $MysqlImage
        isolation    = [ordered]@{
            mode                         = '两个独立 MySQL 容器，共用临时文件卷，不发布宿主机端口'
            source_container             = 'A（演示源库）'
            target_container             = 'B（恢复目标库）'
            published_host_ports         = 0
            formal_or_dev_database_used  = $false
            database_name_preserved      = $databaseName
        }
        backup = [ordered]@{
            dump_option                   = $positionOption
            embedded_position_marker      = $positionMarker
            start_file                    = $startFile
            start_position                = $startPosition
            start_position_source         = '逻辑备份内嵌 SOURCE_LOG_* / MASTER_LOG_*'
        }
        trace_mapping = [ordered]@{
            trace_id        = $lookupFields[0]
            created_at      = $lookupFields[1]
            module          = $lookupFields[2]
            operation       = $lookupFields[3]
            request_uri     = $lookupFields[4]
            params          = $lookupFields[5]
            target_table    = 'contest'
            target_series   = $seriesCode
        }
        binlog = [ordered]@{
            files                  = $binlogFiles
            stop_file              = $stopFile
            stop_position          = $stopPosition
            stop_position_source   = '源演示库在最后一个误操作事务前记录的位点'
            replay_files           = $replayFiles
            multi_file_demo        = $startFile -ne $stopFile
            decoded_has_trace_id   = $decodedHasTrace
            decoded_has_mistake    = $decodedHasMistake
        }
        source_after_mistake = [ordered]@{
            intro   = $sourceAfterMistake.Intro
            version = $sourceAfterMistake.Version
        }
        target_after_backup_before_binlog = [ordered]@{
            intro             = $targetAfterBackup.Intro
            version           = $targetAfterBackup.Version
            legitimate_traces = $legitBeforeReplay
        }
        target_after_recovery = [ordered]@{
            intro             = $targetAfterRecovery.Intro
            version           = $targetAfterRecovery.Version
            legitimate_traces = $legitAfterRecovery
            mistake_traces    = $mistakeAfterRecovery
        }
        checks = [ordered]@{
            backup_position_parsed      = $true
            trace_located_in_sys_oper_log = $true
            trace_located_in_decoded_binlog = $true
            backup_alone_lacks_legitimate_change = $true
            legitimate_transaction_preserved = $true
            mistaken_transaction_excluded    = $true
            original_database_name_preserved = $true
            multi_file_decode_and_replay_covered = ($startFile -ne $stopFile -and $replayFiles.Count -gt 1)
        }
        note = '本演示把误操作作为源演示库最后一个事务。生产恢复仍需由 DBA 结合 trace_id、时间和业务范围确认精确边界。'
    }
}
catch {
    $failure = $_
}
finally {
    if (-not $KeepContainers) {
        foreach ($container in @($targetContainer, $sourceContainer)) {
            & docker rm -f $container *> $null
            if ($LASTEXITCODE -ne 0) {
                $cleanupSucceeded = $false
            }
        }
        & docker volume rm $volumeName *> $null
        if ($LASTEXITCODE -ne 0) {
            $cleanupSucceeded = $false
        }
    }
}

if ($null -ne $failure) {
    throw $failure
}

$report.cleanup = [ordered]@{
    containers_removed = (-not $KeepContainers) -and $cleanupSucceeded
    retained_for_debug = [bool]$KeepContainers
}
if (-not $KeepContainers -and -not $cleanupSucceeded) {
    throw '恢复演示成功，但临时容器或卷未完全清理，请执行 docker ps -a 和 docker volume ls 检查。'
}

$json = $report | ConvertTo-Json -Depth 10
if (-not [string]::IsNullOrWhiteSpace($OutputDirectory)) {
    $resolvedOutput = [System.IO.Path]::GetFullPath($OutputDirectory)
    [System.IO.Directory]::CreateDirectory($resolvedOutput) | Out-Null
    $utf8NoBom = [System.Text.UTF8Encoding]::new($false)
    [System.IO.File]::WriteAllText(
        (Join-Path $resolvedOutput 'report.json'),
        $json + [Environment]::NewLine,
        $utf8NoBom
    )
    [System.IO.File]::WriteAllText(
        (Join-Path $resolvedOutput 'decoded-trace-excerpt.txt'),
        $decodedExcerpt + [Environment]::NewLine,
        $utf8NoBom
    )
    Write-Host "证据已写入：$resolvedOutput"
}

Write-Output $json
