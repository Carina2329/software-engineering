[CmdletBinding()]
param(
    [string]$Tag = 'local',
    [switch]$FromImages,
    [string]$PackageRoot = '',
    [string]$EnvFile = '',
    [switch]$Clean,
    [switch]$ConfigOnly,
    [switch]$SkipVerify,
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
    $pattern = '(?m)^' + [regex]::Escape($Name) + '=.*$'
    return [regex]::Replace($Content, $pattern, "$Name=$Value")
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
            $secureValue = Read-Host 'Enter MYSQL_APP_PASSWORD matching application-secure ENC(...) (input hidden)' -AsSecureString
            $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secureValue)
            try {
                $mysqlAppPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer)
            }
            finally {
                [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer)
            }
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
    $value = [Environment]::GetEnvironmentVariable($name, 'Process')
    if ([string]::IsNullOrWhiteSpace($value)) {
        $value = Get-EnvFileValue $EnvFile $name
    }
    if ($ConfigOnly) {
        if ([string]::IsNullOrWhiteSpace($value)) {
            $value = 'config-only-placeholder'
        }
    }
    elseif ([string]::IsNullOrWhiteSpace($value)) {
        throw "$name must be set in the process environment or $EnvFile. The deployment script never generates or prints this team key."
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

if ($Clean) {
    Write-Host '[deploy] -Clean was explicitly requested. Removing this Compose project containers and named volumes.'
    & $docker @composePrefix 'down' '-v' '--remove-orphans'
    if ($LASTEXITCODE -ne 0) {
        throw 'Failed to clean the Compose project.'
    }
}

if ($FromImages) {
    $archive = Join-Path $PackageRoot 'images\contest-images.tar'
    if (-not (Test-Path -LiteralPath $archive)) {
        throw "Offline image archive is missing: $archive"
    }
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

if (-not $SkipVerify) {
    & (Join-Path $PSScriptRoot 'verify-docker-deploy.ps1') -TimeoutSeconds $VerifyTimeoutSeconds
    if ($LASTEXITCODE -ne 0) {
        throw 'Deployment started, but automatic verification failed.'
    }
}

Write-Host '[deploy] Deployment completed.'
