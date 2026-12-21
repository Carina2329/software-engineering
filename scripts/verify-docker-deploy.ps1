[CmdletBinding()]
param(
    [string]$BaseUri = '',
    [int]$TimeoutSeconds = 240,
    [string]$EnvFile = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Net.Http

$repoRoot = Split-Path -Parent $PSScriptRoot
$environmentFile = if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    Join-Path $repoRoot 'docker\.env'
}
elseif ([System.IO.Path]::IsPathRooted($EnvFile)) {
    $EnvFile
}
else {
    Join-Path (Get-Location).Path $EnvFile
}
$environmentFile = [System.IO.Path]::GetFullPath($environmentFile)
if (-not (Test-Path -LiteralPath $environmentFile)) {
    throw "Environment file is missing: $environmentFile"
}

$settings = @{}
Get-Content -LiteralPath $environmentFile | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)=(.*)$') {
        $settings[$Matches[1]] = $Matches[2].Trim()
    }
}

function Get-EffectiveSetting {
    param(
        [string]$Name,
        [string]$DefaultValue = ''
    )
    $processValue = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if (-not [string]::IsNullOrWhiteSpace($processValue)) {
        return $processValue
    }
    if ($settings.ContainsKey($Name)) {
        return [string]$settings[$Name]
    }
    return $DefaultValue
}

$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $dockerCommand) {
    throw 'docker command was not found.'
}
$docker = $dockerCommand.Source

$gatewayPort = 8088
$gatewayPortText = Get-EffectiveSetting 'GATEWAY_HTTP_PORT' '8088'
$parsedGatewayPort = 0
if (-not [int]::TryParse($gatewayPortText, [ref]$parsedGatewayPort) -or $parsedGatewayPort -le 0) {
    throw "GATEWAY_HTTP_PORT must be a positive integer: $gatewayPortText"
}
$gatewayPort = $parsedGatewayPort
if ([string]::IsNullOrWhiteSpace($BaseUri)) {
    $BaseUri = "http://127.0.0.1:$gatewayPort"
}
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
    param(
        [string]$Path,
        [string]$Method = 'GET',
        [hashtable]$Headers = @{},
        [string]$Body = '',
        [string]$ContentType = ''
    )
    try {
        $request = @{
            Uri = $script:baseUri + $Path
            Method = $Method
            Headers = $Headers
            UseBasicParsing = $true
            TimeoutSec = 15
        }
        if ($PSBoundParameters.ContainsKey('Body')) {
            $request.Body = $Body
        }
        if (-not [string]::IsNullOrWhiteSpace($ContentType)) {
            $request.ContentType = $ContentType
        }
        $response = Invoke-WebRequest @request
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

    $origin = "http://localhost:$gatewayPort"
    $corsProbe = Invoke-Probe -Path '/api/v1/auth/login' -Method 'POST' `
        -Headers @{ Origin = $origin; Referer = "$origin/" } `
        -Body '{}' -ContentType 'application/json'
    if ($corsProbe.Status -eq 403) {
        Add-Failure "Gateway login rejected browser Origin $origin with HTTP 403 (CORS)."
    }
    elseif ($corsProbe.Status -notin 400, 401, 429) {
        Add-Failure "Gateway login CORS probe returned unexpected HTTP $($corsProbe.Status)."
    }
    else {
        Write-Host "[verify] Browser-origin login probe accepted by CORS: HTTP $($corsProbe.Status)"
    }

    for ($attempt = 0; $attempt -lt 48; $attempt++) {
        $null = Invoke-Probe '/api/v1/contests'
    }
} catch {
    Add-Failure "HTTP verification failed: $($_.Exception.Message)"
}

$previousErrorPreference = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
try {
    $gatewayLogs = (& $docker logs contest-gateway 2>&1 |
        ForEach-Object { $_.ToString() }) -join "`n"
    $gatewayLogExitCode = $LASTEXITCODE
}
finally {
    $ErrorActionPreference = $previousErrorPreference
}
if ($gatewayLogExitCode -ne 0) {
    Add-Failure "Unable to read gateway logs: exit code $gatewayLogExitCode."
}
$upstreamMatches = [regex]::Matches($gatewayLogs, 'upstream_addr=([0-9.]+:8080)')
$upstreams = @($upstreamMatches | ForEach-Object { $_.Groups[1].Value } | Sort-Object -Unique)
if ($upstreams.Count -lt 2) {
    Add-Failure "Expected both backends in gateway logs, observed $($upstreams.Count) upstream address(es)."
}
else {
    Write-Host "[verify] Both backends observed: $($upstreams -join ', ')"
}

$appUser = Get-EffectiveSetting 'MYSQL_APP_USERNAME' 'contest_app'
$appPassword = Get-EffectiveSetting 'MYSQL_APP_PASSWORD' ''
try {
    $mysqlUserArgument = "-u$appUser"
    $tableCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='contest_db';"
    $userCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.sys_user;"
    $aiTableCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='contest_db' AND table_name IN ('knowledge_doc','knowledge_chunk','ai_message','ai_call_log','ai_feedback');"
    $adminPermissionCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.sys_role_menu rm JOIN contest_db.sys_role r ON r.id=rm.role_id JOIN contest_db.sys_menu m ON m.id=rm.menu_id WHERE r.role_code='ADMIN' AND m.deleted=0 AND m.perms IN ('contest:create','edition:publish','team:approve','review:rubric:list','dashboard:view');"
    $businessRoleMenuCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.sys_role_menu rm JOIN contest_db.sys_role r ON r.id=rm.role_id WHERE r.role_code IN ('TEACHER','REVIEWER');"
    if ($LASTEXITCODE -ne 0 -or [int]$tableCount -lt 36 -or [int]$userCount -lt 1) {
        Add-Failure "Database seed check failed: tables=$tableCount users=$userCount."
    }
    elseif ([int]$aiTableCount -ne 5) {
        Add-Failure "AI foundation tables are incomplete: expected 5, observed $aiTableCount."
    }
    elseif ([int]$adminPermissionCount -lt 5) {
        Add-Failure "ADMIN is missing business permissions; key permissions observed=$adminPermissionCount/5. Check fresh-install seed order."
    }
    elseif ([int]$businessRoleMenuCount -le 0) {
        Add-Failure 'TEACHER/REVIEWER have no menu bindings. Check fresh-install seed order.'
    }
    else {
        Write-Host "[verify] Database initialized: tables=$tableCount users=$userCount ai_tables=$aiTableCount admin_key_permissions=$adminPermissionCount"
    }

    $initDemo = Get-EffectiveSetting 'INIT_DEMO_DATA' 'true'
    if ($initDemo -notin @('false', '0')) {
        $demoContestCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.contest WHERE deleted=0 AND category IS NOT NULL AND category<>'';"
        $demoOpenEditionCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.contest_edition WHERE deleted=0 AND status=1 AND visibility IN ('PUBLIC','PROVINCE','SCHOOL') AND register_deadline>=NOW();"
        $demoTeamCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.team WHERE deleted=0;"
        $demoSubmissionCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.work_submission WHERE deleted=0;"
        $demoScoreCount = & $docker exec -e "MYSQL_PWD=$appPassword" contest-mysql mysql $mysqlUserArgument -N -e "SELECT COUNT(*) FROM contest_db.review_score WHERE deleted=0;"
        if ([int]$demoContestCount -lt 10 -or [int]$demoOpenEditionCount -lt 8 -or
            [int]$demoTeamCount -lt 1 -or [int]$demoSubmissionCount -lt 1 -or [int]$demoScoreCount -lt 6) {
            Add-Failure "Defense demo data is incomplete: contests=$demoContestCount open_editions=$demoOpenEditionCount teams=$demoTeamCount submissions=$demoSubmissionCount scores=$demoScoreCount."
        }
        else {
            Write-Host "[verify] Defense demo data ready: contests=$demoContestCount open_editions=$demoOpenEditionCount teams=$demoTeamCount submissions=$demoSubmissionCount scores=$demoScoreCount"
        }

$demoStateSql = @"
SELECT 'publishing_ready', COUNT(*)
FROM contest_edition e
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=4 AND e.publish_start<=NOW()
UNION ALL
SELECT 'publishing_submissions', COUNT(*)
FROM work_submission w
JOIN contest_edition e ON e.id=w.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=4 AND w.deleted=0 AND w.status=1
UNION ALL
SELECT 'publishing_submitted_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=4 AND a.deleted=0 AND a.status=3
UNION ALL
SELECT 'publishing_unfinished_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=4 AND a.deleted=0 AND a.status IN (1,2)
UNION ALL
SELECT 'overdue_unfinished_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
WHERE a.deleted=0 AND a.status IN (1,2)
  AND e.deleted=0 AND e.publish_start IS NOT NULL AND e.publish_start<=NOW()
UNION ALL
SELECT 'reviewing_open', COUNT(*)
FROM contest_edition e
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=3 AND e.publish_start>NOW()
UNION ALL
SELECT 'reviewing_submissions', COUNT(*)
FROM work_submission w
JOIN contest_edition e ON e.id=w.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=3 AND w.deleted=0 AND w.status=1
UNION ALL
SELECT 'reviewing_submitted_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=3 AND a.deleted=0 AND a.status=3
UNION ALL
SELECT 'reviewing_in_progress_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=3 AND a.deleted=0 AND a.status=2
UNION ALL
SELECT 'reviewing_pending_assignments', COUNT(*)
FROM review_assignment a
JOIN contest_edition e ON e.id=a.edition_id
JOIN contest c ON c.id=e.contest_id
WHERE c.series_code='BIZ-CORE-DEMO-SERIES'
  AND e.deleted=0 AND e.status=3 AND a.deleted=0 AND a.status=1
UNION ALL
SELECT 'pending_teacher_apps', COUNT(*)
FROM team_teacher_application WHERE deleted=0 AND status='PENDING'
UNION ALL
SELECT 'pending_admin_registrations', COUNT(*)
FROM team_registration WHERE deleted=0 AND status='PENDING_ADMIN'
UNION ALL
SELECT 'approved_registrations', COUNT(*)
FROM team_registration WHERE deleted=0 AND status='APPROVED'
UNION ALL
SELECT 'pending_school_affiliations', COUNT(*)
FROM sys_user WHERE deleted=0 AND school_verification_status='PENDING'
UNION ALL
SELECT 'configured_materials', COUNT(DISTINCT cfg.edition_id)
FROM edition_work_config cfg
JOIN edition_work_material m ON m.config_id=cfg.id AND m.deleted=0
JOIN contest_edition e ON e.id=cfg.edition_id AND e.deleted=0 AND e.status IN (1,2,3,4)
JOIN contest c ON c.id=e.contest_id AND c.deleted=0
WHERE c.series_code IN ('BIZ-CORE-DEMO-SERIES','SERIES-STAT-MODEL','SERIES-SICHUAN-SOFT',
  'DEMO-STAT-ANALYSIS-SCHOOL','DEMO-MATH-MODELING-PROVINCE','DEMO-ALGORITHM-PROGRAMMING',
  'DEMO-ELECTRONIC-DESIGN-NATIONAL','DEMO-SMART-HARDWARE-SCHOOL','DEMO-INNOVATION-SCHOOL',
  'DEMO-DIGITAL-INNOVATION-PROVINCE')
UNION ALL
SELECT 'configured_rubrics', COUNT(DISTINCT r.edition_id)
FROM review_rubric r
JOIN contest_edition e ON e.id=r.edition_id AND e.deleted=0 AND e.status IN (1,2,3,4)
JOIN contest c ON c.id=e.contest_id AND c.deleted=0
WHERE r.deleted=0
  AND c.series_code IN ('BIZ-CORE-DEMO-SERIES','SERIES-STAT-MODEL','SERIES-SICHUAN-SOFT',
  'DEMO-STAT-ANALYSIS-SCHOOL','DEMO-MATH-MODELING-PROVINCE','DEMO-ALGORITHM-PROGRAMMING',
  'DEMO-ELECTRONIC-DESIGN-NATIONAL','DEMO-SMART-HARDWARE-SCHOOL','DEMO-INNOVATION-SCHOOL',
  'DEMO-DIGITAL-INNOVATION-PROVINCE')
UNION ALL
SELECT 'configured_milestones', COUNT(DISTINCT m.edition_id)
FROM contest_milestone m
JOIN contest_edition e ON e.id=m.edition_id AND e.deleted=0 AND e.status IN (1,2,3,4)
JOIN contest c ON c.id=e.contest_id AND c.deleted=0
WHERE m.deleted=0
  AND c.series_code IN ('BIZ-CORE-DEMO-SERIES','SERIES-STAT-MODEL','SERIES-SICHUAN-SOFT',
  'DEMO-STAT-ANALYSIS-SCHOOL','DEMO-MATH-MODELING-PROVINCE','DEMO-ALGORITHM-PROGRAMMING',
  'DEMO-ELECTRONIC-DESIGN-NATIONAL','DEMO-SMART-HARDWARE-SCHOOL','DEMO-INNOVATION-SCHOOL',
  'DEMO-DIGITAL-INNOVATION-PROVINCE')
UNION ALL
SELECT 'entry_grants', COUNT(*)
FROM edition_entry_grant
WHERE deleted=0
UNION ALL
SELECT 'cross_edition_review_scores', COUNT(*)
FROM review_score s
JOIN review_assignment a ON a.id=s.assignment_id AND a.deleted=0
JOIN review_rubric r ON r.id=s.rubric_id AND r.deleted=0
WHERE s.deleted=0 AND r.edition_id<>a.edition_id
UNION ALL
SELECT 'reviewing_in_progress_saved_dimensions', COUNT(DISTINCT s.rubric_id)
FROM review_score s
JOIN review_assignment a ON a.id=s.assignment_id AND a.deleted=0
JOIN review_rubric r ON r.id=s.rubric_id AND r.deleted=0 AND r.edition_id=a.edition_id
JOIN contest_edition e ON e.id=a.edition_id AND e.deleted=0
JOIN contest c ON c.id=e.contest_id AND c.deleted=0
WHERE s.deleted=0
  AND a.status=2
  AND e.status=3
  AND c.series_code='BIZ-CORE-DEMO-SERIES';
"@
        $demoStateRows = $demoStateSql |
            & $docker exec -i -e "MYSQL_PWD=$appPassword" contest-mysql `
                mysql $mysqlUserArgument -N contest_db
        if ($LASTEXITCODE -ne 0) {
            Add-Failure 'Multi-state demo data check query failed.'
        }
        else {
            $demoState = @{}
            foreach ($row in $demoStateRows) {
                $parts = ([string]$row).Trim() -split "`t"
                if ($parts.Length -eq 2) {
                    $demoState[$parts[0]] = [int]$parts[1]
                }
            }
            $demoStateIssues = New-Object System.Collections.Generic.List[string]
            $minimums = @{
                publishing_ready = 1
                publishing_submissions = 1
                publishing_submitted_assignments = 2
                reviewing_open = 1
                reviewing_submissions = 3
                reviewing_submitted_assignments = 3
                reviewing_in_progress_assignments = 1
                reviewing_pending_assignments = 2
                pending_teacher_apps = 1
                pending_admin_registrations = 1
                approved_registrations = 2
                pending_school_affiliations = 1
                configured_materials = 8
                configured_rubrics = 8
                configured_milestones = 8
                entry_grants = 3
                reviewing_in_progress_saved_dimensions = 1
            }
            foreach ($entry in $minimums.GetEnumerator()) {
                $actual = if ($demoState.ContainsKey($entry.Key)) { $demoState[$entry.Key] } else { -1 }
                if ($actual -lt $entry.Value) {
                    $demoStateIssues.Add("$($entry.Key)=$actual(expected>=$($entry.Value))")
                }
            }
            $publishingUnfinished = if ($demoState.ContainsKey('publishing_unfinished_assignments')) {
                $demoState['publishing_unfinished_assignments']
            }
            else {
                -1
            }
            if ($publishingUnfinished -ne 0) {
                $demoStateIssues.Add("publishing_unfinished_assignments=$publishingUnfinished(expected=0)")
            }
            $overdueUnfinished = if ($demoState.ContainsKey('overdue_unfinished_assignments')) {
                $demoState['overdue_unfinished_assignments']
            }
            else {
                -1
            }
            if ($overdueUnfinished -ne 0) {
                $demoStateIssues.Add("overdue_unfinished_assignments=$overdueUnfinished(expected=0)")
            }
            $crossEditionScores = if ($demoState.ContainsKey('cross_edition_review_scores')) {
                $demoState['cross_edition_review_scores']
            }
            else {
                -1
            }
            if ($crossEditionScores -ne 0) {
                $demoStateIssues.Add("cross_edition_review_scores=$crossEditionScores(expected=0)")
            }
            if ($demoStateIssues.Count -gt 0) {
                Add-Failure ('Multi-state demo data is incomplete: ' + ($demoStateIssues -join ', '))
            }
            else {
                Write-Host "[verify] Multi-state demo data ready: publishing_ready=$($demoState['publishing_ready']) publishing_unfinished=$publishingUnfinished overdue_unfinished=$overdueUnfinished reviewing_open=$($demoState['reviewing_open']) review_states=$($demoState['reviewing_submitted_assignments'])/$($demoState['reviewing_in_progress_assignments'])/$($demoState['reviewing_pending_assignments']) pending_teacher=$($demoState['pending_teacher_apps']) pending_admin=$($demoState['pending_admin_registrations'])."
            }
        }
    }
} catch {
    Add-Failure "Database verification failed: $($_.Exception.Message)"
}

$aiEnabled = (& $docker exec contest-backend-a printenv AI_ENABLED 2>$null | Select-Object -First 1)
if ($aiEnabled -eq 'true') {
    Write-Host '[verify] AI_ENABLED=true; external chat and embedding services must be verified separately.'
}
else {
    Write-Host '[verify] AI_ENABLED=false; AI tables are initialized but the assistant is intentionally disabled.'
}

$esDeadline = (Get-Date).AddSeconds(60)
$esReady = $false
do {
    try {
        $esPort = Get-EffectiveSetting 'ELASTICSEARCH_PORT' '9200'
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
