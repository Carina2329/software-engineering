[CmdletBinding()]
param(
    [string]$BaseUri = 'http://127.0.0.1:8088',
    [int]$TimeoutSeconds = 240
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http

$repoRoot = Split-Path -Parent $PSScriptRoot
$envFile = Join-Path $repoRoot 'docker\.env'
if (-not (Test-Path -LiteralPath $envFile)) {
    throw "Environment file is missing: $envFile"
}

$settings = @{}
Get-Content -LiteralPath $envFile | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
        $settings[$Matches[1]] = $Matches[2].Trim()
    }
}

$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $dockerCommand) {
    throw 'docker command was not found.'
}
$docker = $dockerCommand.Source
$baseUri = $BaseUri.TrimEnd('/')
$failures = New-Object System.Collections.Generic.List[string]

function Add-Failure {
    param([string]$Message)
    $script:failures.Add($Message)
    Write-Host "[verify] FAIL: $Message"
}

function Get-ContainerState {
    param([string]$Name)
    $json = & $script:docker inspect $Name 2>$null
    if ($LASTEXITCODE -ne 0 -or [string]::IsNullOrWhiteSpace(($json -join ''))) {
        return $null
    }
    return (($json -join "`n") | ConvertFrom-Json)[0].State
}

function Invoke-Probe {
    param([string]$Path)
    try {
        $response = Invoke-WebRequest -Uri ($script:baseUri + $Path) -UseBasicParsing -TimeoutSec 15
        return [pscustomobject]@{
            Status = [int]$response.StatusCode
            Body = [string]$response.Content
        }
    }
    catch {
        if ($null -ne $_.Exception.Response) {
            return [pscustomobject]@{
                Status = [int]$_.Exception.Response.StatusCode
                Body = ''
            }
        }
        throw
    }
}

$longRunning = @(
    'contest-mysql',
    'contest-elasticsearch',
    'contest-canal',
    'contest-redis',
    'contest-mailpit',
    'contest-seaweedfs',
    'contest-rabbitmq',
    'contest-kafka',
    'contest-flink-jobmanager',
    'contest-flink-taskmanager',
    'contest-backend-a',
    'contest-backend-b',
    'contest-gateway',
    'contest-search-sync'
)
$oneShot = @(
    'contest-kafka-init',
    'contest-flink-checkpoint-init',
    'contest-flink-job-submit'
)

$deadline = (Get-Date).AddSeconds($TimeoutSeconds)
do {
    $pending = New-Object System.Collections.Generic.List[string]
    foreach ($name in $longRunning) {
        $state = Get-ContainerState $name
        if ($null -eq $state -or $state.Status -ne 'running') {
            $pending.Add($name)
            continue
        }
        $hasHealth = ($null -ne $state.PSObject.Properties['Health']) -and ($null -ne $state.Health)
        if ($hasHealth -and $state.Health.Status -ne 'healthy') {
            $pending.Add($name)
        }
    }
    foreach ($name in $oneShot) {
        $state = Get-ContainerState $name
        if ($null -eq $state -or $state.Status -ne 'exited' -or [int]$state.ExitCode -ne 0) {
            $pending.Add($name)
        }
    }
    if ($pending.Count -eq 0) {
        break
    }
    if ((Get-Date) -ge $deadline) {
        Add-Failure ('Containers not ready: ' + ($pending -join ', '))
        break
    }
    Start-Sleep -Seconds 3
} while ($true)

if ($failures.Count -eq 0) {
    Write-Host '[verify] All long-running containers are ready and one-shot tasks exited successfully.'
}

try {
    $health = Invoke-Probe '/nginx-health'
    if ($health.Status -ne 200 -or $health.Body.Trim() -ne 'ok') {
        Add-Failure 'Gateway /nginx-health did not return 200 ok.'
    }

    $index = Invoke-Probe '/'
    if ($index.Status -ne 200 -or $index.Body -notmatch '<div id="app"></div>') {
        Add-Failure 'Gateway homepage did not return the built Vue application.'
    }

    $api = Invoke-Probe '/api/v1/contests'
    if ($api.Status -ne 401) {
        Add-Failure "Unauthenticated API probe returned HTTP $($api.Status), expected 401."
    }

    for ($attempt = 0; $attempt -lt 48; $attempt++) {
        $null = Invoke-Probe '/api/v1/contests'
    }
} catch {
    Add-Failure "HTTP verification failed: $($_.Exception.Message)"
}

$gatewayLogs = (& $docker logs contest-gateway 2>&1) -join "`n"
$upstreamMatches = [regex]::Matches($gatewayLogs, 'upstream_addr=([0-9.]+:8080)')
$upstreams = @($upstreamMatches | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
if ($upstreams.Count -lt 2) {
    Add-Failure "Expected both backends in gateway logs, observed $($upstreams.Count) upstream address(es)."
}
else {
    Write-Host "[verify] Both backends observed: $($upstreams -join ', ')"
}

$appUser = $settings['MYSQL_APP_USERNAME']
$appPassword = $settings['MYSQL_APP_PASSWORD']
try {
    $mysqlUserArgument = "-u$appUser"
    $tableCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='contest_db';"
    $userCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.sys_user;"
    if ($LASTEXITCODE -ne 0 -or [int]$tableCount -lt 30 -or [int]$userCount -lt 1) {
        Add-Failure "Database seed check failed: tables=$tableCount users=$userCount."
    }
    else {
        Write-Host "[verify] Database initialized: tables=$tableCount users=$userCount"
    }
} catch {
    Add-Failure "Database verification failed: $($_.Exception.Message)"
}

$esDeadline = (Get-Date).AddSeconds(60)
$esReady = $false
do {
    try {
        $esPort = if ($settings.ContainsKey('ELASTICSEARCH_PORT')) { $settings['ELASTICSEARCH_PORT'] } else { '9200' }
        $count = Invoke-RestMethod -Uri "http://127.0.0.1:$esPort/contest_search_live/_count" -TimeoutSec 10
        if ([int]$count.count -gt 0) {
            Write-Host "[verify] Search alias is ready: documents=$($count.count)"
            $esReady = $true
            break
        }
    }
    catch {
    }
    Start-Sleep -Seconds 3
} while ((Get-Date) -lt $esDeadline)
if (-not $esReady) {
    Add-Failure 'Elasticsearch alias contest_search_live is missing or empty.'
}

$previousErrorPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$flinkOutput = (& $docker exec contest-flink-jobmanager /opt/flink/bin/flink list -r -m flink-jobmanager:8081 2>&1) -join "`n"
$ErrorActionPreference = $previousErrorPreference
$jobMatches = [regex]::Matches($flinkOutput, 'recommendation-stream')
if ($jobMatches.Count -ne 1) {
    Add-Failure "Expected exactly one RUNNING recommendation-stream job, observed $($jobMatches.Count)."
}
else {
    Write-Host '[verify] Flink recommendation-stream job is RUNNING.'
}

if ($failures.Count -gt 0) {
    Write-Host "[verify] FAILED with $($failures.Count) issue(s)."
    exit 1
}

Write-Host '[verify] Deployment verification passed.'
