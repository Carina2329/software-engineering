[CmdletBinding()]
param(
    [string]$Tag = 'local',
    [switch]$FromImages,
    [string]$PackageRoot = '',
    [string]$EnvFile = '',
    [switch]$Clean,
    [switch]$ForceClean,
    [switch]$ConfigOnly,
    [switch]$SkipVerify,
    [switch]$OpenBrowser,
    [int]$VerifyTimeoutSeconds = 240
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$composeFile = Join-Path $repoRoot 'docker\docker-compose.yml'
$templateFile = Join-Path $repoRoot 'docker\.env.example'
if ([string]::IsNullOrWhiteSpace($EnvFile)) {
    $EnvFile = Join-Path $repoRoot 'docker\.env'
}
if ([string]::IsNullOrWhiteSpace($PackageRoot)) {
    $PackageRoot = $repoRoot
}

$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $dockerCommand) {
    throw 'docker command was not found. Open a new terminal after installing Docker Desktop.'
}
$docker = $dockerCommand.Source

function New-RandomSecret {
    param([int]$ByteCount = 32)
    $bytes = New-Object byte[] $ByteCount
    $generator = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $generator.GetBytes($bytes)
    }
    finally {
        $generator.Dispose()
    }
    return (($bytes | ForEach-Object { $_.ToString('x2') }) -join '')
}

function Set-DotEnvValue {
    param(
        [string]$Content,
        [string]$Name,
        [string]$Value
    )
    $pattern = '(?m)^' + [regex]::Escape($Name) + '=[^\r\n]*'
    $replacement = ("$Name=$Value").Replace('$', '$$')
    return [regex]::Replace($Content, $pattern, $replacement)
}

function Get-EnvFileValue {
    param([string]$Path, [string]$Name)
    if (-not (Test-Path -LiteralPath $Path)) {
        return ''
    }
    foreach ($line in (Get-Content -LiteralPath $Path)) {
        if ($line -match ('^\s*' + [regex]::Escape($Name) + '=(.*)$')) {
            return $Matches[1].Trim()
        }
    }
    return ''
}

function Get-EffectiveValue {
    param([string]$Name)
    $processValue = [Environment]::GetEnvironmentVariable($Name, 'Process')
    if (-not [string]::IsNullOrWhiteSpace($processValue)) {
        return $processValue
    }
    return Get-EnvFileValue $EnvFile $Name
}

function Read-HiddenSecret {
    param([string]$Prompt)
    if ([Console]::IsInputRedirected) {
        throw 'Interactive secret input is required, but standard input is redirected.'
    }
    $secureValue = Read-Host $Prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureValue)
    try {
        return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
    }
    finally {
        [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
    }
}

$createdConfigOnlyEnv = $false
if (-not (Test-Path -LiteralPath $EnvFile)) {
    if (-not (Test-Path -LiteralPath $templateFile)) {
        throw "Environment template is missing: $templateFile"
    }
    $content = Get-Content -LiteralPath $templateFile -Raw -Encoding UTF8
    $content = Set-DotEnvValue $content 'APP_TAG' $Tag
    $content = Set-DotEnvValue $content 'MYSQL_ROOT_PASSWORD' (New-RandomSecret 24)
    $content = Set-DotEnvValue $content 'RABBITMQ_PASSWORD' (New-RandomSecret 24)
    $content = Set-DotEnvValue $content 'CANAL_DB_PASSWORD' (New-RandomSecret 24)

    $mysqlAppPassword = $env:MYSQL_APP_PASSWORD
    if ([string]::IsNullOrWhiteSpace($mysqlAppPassword)) {
        if ($ConfigOnly) {
            $mysqlAppPassword = 'config-only-placeholder'
            $createdConfigOnlyEnv = $true
        }
        else {
            if ([Console]::IsInputRedirected) {
                throw 'MYSQL_APP_PASSWORD is required in the process environment for non-interactive deployment.'
            }
            $mysqlAppPassword = Read-HiddenSecret 'Enter MYSQL_APP_PASSWORD matching application-secure ENC(...) (input hidden)'
            if ([string]::IsNullOrWhiteSpace($mysqlAppPassword)) {
                throw 'MYSQL_APP_PASSWORD must not be empty.'
            }
        }
    }
    $env:MYSQL_APP_PASSWORD = $mysqlAppPassword
    $content = Set-DotEnvValue $content 'MYSQL_APP_PASSWORD' $mysqlAppPassword
    Set-Content -LiteralPath $EnvFile -Value $content -Encoding ASCII
    if ($createdConfigOnlyEnv) {
        Write-Host "[deploy] Created temporary environment file for ConfigOnly validation: $EnvFile"
    }
    else {
        Write-Host "[deploy] Created persistent environment file: $EnvFile"
    }
}
else {
    Write-Host "[deploy] Reusing persistent environment file: $EnvFile"
    if (-not $ConfigOnly) {
        $content = Get-Content -LiteralPath $EnvFile -Raw -Encoding UTF8
        $contentChanged = $false

        # A manually copied template can still contain placeholder passwords.
        # Replace them with local random secrets before Compose starts.
        foreach ($secretName in @('MYSQL_ROOT_PASSWORD', 'RABBITMQ_PASSWORD', 'CANAL_DB_PASSWORD')) {
            $fileValue = Get-EnvFileValue $EnvFile $secretName
            if ([string]::IsNullOrWhiteSpace($fileValue) -or $fileValue -eq 'replace-with-local-secret') {
                $content = Set-DotEnvValue $content $secretName (New-RandomSecret 24)
                $contentChanged = $true
            }
        }

        $mysqlAppPassword = [Environment]::GetEnvironmentVariable('MYSQL_APP_PASSWORD', 'Process')
        $fileMysqlAppPassword = Get-EnvFileValue $EnvFile 'MYSQL_APP_PASSWORD'
        if ([string]::IsNullOrWhiteSpace($mysqlAppPassword)) {
            $mysqlAppPassword = $fileMysqlAppPassword
        }
        if ([string]::IsNullOrWhiteSpace($mysqlAppPassword)) {
            $mysqlAppPassword = Read-HiddenSecret 'Enter MYSQL_APP_PASSWORD matching application-secure ENC(...) (input hidden)'
            if ([string]::IsNullOrWhiteSpace($mysqlAppPassword)) {
                throw 'MYSQL_APP_PASSWORD must not be empty.'
            }
        }
        if ([string]::IsNullOrWhiteSpace($fileMysqlAppPassword)) {
            $content = Set-DotEnvValue $content 'MYSQL_APP_PASSWORD' $mysqlAppPassword
            $contentChanged = $true
        }
        $env:MYSQL_APP_PASSWORD = $mysqlAppPassword

        if ($contentChanged) {
            Set-Content -LiteralPath $EnvFile -Value $content -Encoding ASCII
            Write-Host "[deploy] Replaced local placeholder secrets in $EnvFile"
        }
    }
}

$env:APP_TAG = $Tag
if ([string]::IsNullOrWhiteSpace($env:COMPOSE_PROJECT_NAME)) {
    $env:COMPOSE_PROJECT_NAME = 'contestdeploy'
}

$teamVariableNames = @(
    'JASYPT_ENCRYPTOR_PASSWORD',
    'PAYLOAD_CRYPTO_KEY',
    'DB_FIELD_EMAIL_ENCRYPT_KEY',
    'DB_FIELD_EMAIL_INDEX_KEY',
    'AUTH_JWT_SECRET'
)

foreach ($name in $teamVariableNames) {
    $value = Get-EffectiveValue $name
    if ($ConfigOnly) {
        if ([string]::IsNullOrWhiteSpace($value)) {
            $value = 'config-only-placeholder'
        }
    }
    elseif ([string]::IsNullOrWhiteSpace($value)) {
        throw "$name must be set in the process environment or $EnvFile. Prepare app\docker\.env before starting; the offline package never includes team keys."
    }
    [Environment]::SetEnvironmentVariable($name, $value, 'Process')
}

$composePrefix = @(
    'compose',
    '-f', $composeFile,
    '--env-file', $EnvFile,
    '--profile', 'deploy'
)

if ($ConfigOnly) {
    & $docker @composePrefix 'config' '--quiet'
    if ($LASTEXITCODE -ne 0) {
        throw 'Docker Compose configuration validation failed.'
    }
    if ($createdConfigOnlyEnv -and (Test-Path -LiteralPath $EnvFile)) {
        Remove-Item -LiteralPath $EnvFile -Force
    }
    Write-Host '[deploy] Compose configuration is valid.'
    exit 0
}

$expectedContainers = @(
    'contest-mysql','contest-elasticsearch','contest-canal','contest-redis',
    'contest-mailpit','contest-seaweedfs','contest-rabbitmq','contest-kafka',
    'contest-flink-jobmanager','contest-flink-taskmanager','contest-backend-a',
    'contest-backend-b','contest-gateway','contest-search-sync'
)
$conflicts = New-Object System.Collections.Generic.List[string]
foreach ($containerName in $expectedContainers) {
    $existing = & $docker ps -a --filter "name=^/${containerName}$" --format '{{.Names}}'
    if ($LASTEXITCODE -eq 0 -and -not [string]::IsNullOrWhiteSpace(($existing -join ''))) {
        $labelsJson = & $docker inspect $containerName --format '{{json .Config.Labels}}'
        $labels = ($labelsJson -join '') | ConvertFrom-Json
        $projectProperty = $labels.PSObject.Properties['com.docker.compose.project']
        $project = if ($null -eq $projectProperty) { '' } else { [string]$projectProperty.Value }
        if ([string]::IsNullOrWhiteSpace($project) -or $project.Trim() -ne $env:COMPOSE_PROJECT_NAME) {
            $conflicts.Add("$containerName (project=$($project.Trim()))")
        }
    }
}
if ($conflicts.Count -gt 0) {
    throw "Container name conflicts with project $($env:COMPOSE_PROJECT_NAME): $($conflicts -join ', '). Stop or rename the other project before deployment."
}

$gatewayPort = 8088
$gatewayPortText = Get-EffectiveValue 'GATEWAY_HTTP_PORT'
if (-not [string]::IsNullOrWhiteSpace($gatewayPortText)) {
    $parsedGatewayPort = 0
    if (-not [int]::TryParse($gatewayPortText, [ref]$parsedGatewayPort) -or $parsedGatewayPort -le 0) {
        throw "GATEWAY_HTTP_PORT must be a positive integer: $gatewayPortText"
    }
    $gatewayPort = $parsedGatewayPort
}
$listeners = @(Get-NetTCPConnection -LocalPort $gatewayPort -State Listen -ErrorAction SilentlyContinue)
if ($listeners.Count -gt 0) {
    $gatewayRunning = & $docker ps --filter 'name=^/contest-gateway$' --filter 'status=running' --format '{{.Names}}'
    if ([string]::IsNullOrWhiteSpace(($gatewayRunning -join ''))) {
        throw "Host port $gatewayPort is already in use by another process. Stop that process or set GATEWAY_HTTP_PORT."
    }
}

if ($Clean) {
    if (-not $ForceClean) {
        if ([Console]::IsInputRedirected) {
            throw 'Clean requires interactive confirmation. Use -ForceClean only for automation after verifying the target project.'
        }
        $answer = Read-Host "Type DELETE to remove ALL named volumes of Compose project '$($env:COMPOSE_PROJECT_NAME)'"
        if ($answer -cne 'DELETE') {
            throw 'Clean cancelled.'
        }
    }
    Write-Host "[deploy] Confirmed clean of Compose project '$($env:COMPOSE_PROJECT_NAME)'. Removing its containers and named volumes."
    & $docker @composePrefix 'down' '-v' '--remove-orphans'
    if ($LASTEXITCODE -ne 0) {
        throw 'Failed to clean the Compose project.'
    }
}

if ($FromImages) {
    $archive = Join-Path $PackageRoot 'images\contest-images.tar'
    $checksumFile = Join-Path $PackageRoot 'images\contest-images.tar.sha256'
    if (-not (Test-Path -LiteralPath $archive)) {
        throw "Offline image archive is missing: $archive"
    }
    if (-not (Test-Path -LiteralPath $checksumFile)) {
        throw "Offline image checksum is missing: $checksumFile"
    }
    $expectedHash = ((Get-Content -LiteralPath $checksumFile -TotalCount 1) -split '\s+')[0].ToLowerInvariant()
    $actualHash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($actualHash -ne $expectedHash) {
        throw "Offline image SHA-256 mismatch. Expected $expectedHash, got $actualHash."
    }
    Write-Host '[deploy] Offline image SHA-256 verified.'
    Write-Host "[deploy] Loading offline images from $archive"
    & $docker 'load' '-i' $archive
    if ($LASTEXITCODE -ne 0) {
        throw 'Failed to load offline images.'
    }
}

$upArguments = @($composePrefix) + @('up', '-d')
if (-not $FromImages) {
    $upArguments += '--build'
}

Write-Host '[deploy] Starting the deployment profile.'
& $docker @upArguments
if ($LASTEXITCODE -ne 0) {
    throw 'Docker Compose failed to start the deployment.'
}

& $docker exec contest-gateway nginx -s reload
if ($LASTEXITCODE -ne 0) {
    throw 'Deployment started, but gateway reload failed.'
}
Write-Host '[deploy] Gateway reloaded after backend startup/recreation.'

if (-not $SkipVerify) {
    & (Join-Path $PSScriptRoot 'verify-docker-deploy.ps1') `
        -TimeoutSeconds $VerifyTimeoutSeconds `
        -EnvFile $EnvFile `
        -BaseUri "http://127.0.0.1:$gatewayPort"
    if ($LASTEXITCODE -ne 0) {
        throw 'Deployment started, but automatic verification failed.'
    }
}

Write-Host '[deploy] Deployment completed.'

if ($OpenBrowser) {
    $browserUrl = "http://localhost:$gatewayPort"
    Write-Host "[deploy] Opening $browserUrl in the default browser."
    try {
        Start-Process -FilePath $browserUrl -ErrorAction Stop
    }
    catch {
        Write-Warning "Deployment completed, but the browser could not be opened automatically. Open $browserUrl manually. $($_.Exception.Message)"
    }
}
