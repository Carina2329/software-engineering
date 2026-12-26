[CmdletBinding()]
param(
    [string]$Tag = 'local',
    [string]$OutputRoot = ''
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($OutputRoot)) {
    $OutputRoot = Join-Path $repoRoot "dist\contest-docker-deploy-$Tag"
}
if (Test-Path -LiteralPath $OutputRoot) {
    throw "Output directory already exists. Choose a new OutputRoot: $OutputRoot"
}

$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $dockerCommand) {
    throw 'docker command was not found.'
}
$docker = $dockerCommand.Source

$images = @(
    "contest-agent-platform/backend:$Tag",
    "contest-agent-platform/gateway:$Tag",
    "contest-agent-platform/search-sync:$Tag",
    "contest-agent-platform/recommendation-stream:$Tag",
    'contest-agent-platform/elasticsearch:8.13.4-ik',
    'mysql:8.0',
    'canal/canal-server:v1.1.8',
    'redis:7',
    'axllent/mailpit:v1.21',
    'chrislusf/seaweedfs:4.51',
    'rabbitmq:3.13-management',
    'apache/kafka:3.7.2',
    'flink:1.18.1-scala_2.12-java11',
    'nginx:1.27-alpine'
)

foreach ($image in $images) {
    & $docker image inspect $image *> $null
    if ($LASTEXITCODE -ne 0) {
        throw "Required image is missing locally: $image"
    }
}

$imagesDir = Join-Path $OutputRoot 'images'
$appDir = Join-Path $OutputRoot 'app'
New-Item -ItemType Directory -Path $imagesDir -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $appDir 'scripts') -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $appDir 'docker') -Force | Out-Null
New-Item -ItemType Directory -Path (Join-Path $appDir 'docs\sql') -Force | Out-Null

$archive = Join-Path $imagesDir 'contest-images.tar'
Write-Host "[export] Saving $($images.Count) images to $archive"
& $docker save -o $archive @images
if ($LASTEXITCODE -ne 0) {
    throw 'docker save failed.'
}
$hash = (Get-FileHash -LiteralPath $archive -Algorithm SHA256).Hash.ToLowerInvariant()
Set-Content -LiteralPath (Join-Path $imagesDir 'contest-images.tar.sha256') -Value "$hash  contest-images.tar" -Encoding ASCII

# Copy Docker assets explicitly and never include the local untracked .env.
Get-ChildItem -LiteralPath (Join-Path $repoRoot 'docker') -Force |
    Where-Object { $_.Name -ne '.env' } |
    ForEach-Object { Copy-Item -LiteralPath $_.FullName -Destination (Join-Path $appDir 'docker') -Recurse -Force }

Copy-Item -LiteralPath (Join-Path $repoRoot 'docs\sql') -Destination (Join-Path $appDir 'docs') -Recurse -Force
foreach ($script in @('deploy-docker.ps1', 'verify-docker-deploy.ps1')) {
    Copy-Item -LiteralPath (Join-Path $repoRoot "scripts\$script") -Destination (Join-Path $appDir 'scripts') -Force
}
foreach ($guide in @('DOCKER_DEPLOY.md', 'DEMO_RUNBOOK.md')) {
    $sourceGuide = Join-Path $repoRoot "docs\deploy\$guide"
    if (Test-Path -LiteralPath $sourceGuide) {
        Copy-Item -LiteralPath $sourceGuide -Destination $OutputRoot -Force
    }
}

$startCmd = @"
@echo off
setlocal
set "PACKAGE_ROOT=%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%PACKAGE_ROOT%app\scripts\deploy-docker.ps1" -FromImages -PackageRoot "%PACKAGE_ROOT%." -Tag $Tag -OpenBrowser
if errorlevel 1 (
    pause
    endlocal
    exit /b 1
)
endlocal
"@
Set-Content -LiteralPath (Join-Path $OutputRoot 'Start-Contest.cmd') -Value $startCmd -Encoding ASCII
Set-Content -LiteralPath (Join-Path $OutputRoot 'START_HERE.txt') -Value @(
    'Docker Desktop must be running.',
    'Before the first start, place the separately prepared app\docker\.env from secure storage into this package. The package intentionally does not contain it.',
    'Start-Contest.cmd does not prompt for the five team keys; a missing .env or missing team key stops before startup.',
    'MYSQL_APP_PASSWORD must match the plaintext encrypted in application-secure.yml.',
    'Double-click Start-Contest.cmd after app\docker\.env is ready.',
    'Placeholder MySQL root, RabbitMQ and Canal passwords are replaced automatically with local random values on first deployment.',
    'AI_ENABLED defaults to false; real AI requires an accessible Qwen3-8B-AWQ vLLM service and bge-m3 embedding service.',
    'The defense business dataset is enabled by default; set INIT_DEMO_DATA=false before first start if it is not wanted. Baseline auth development accounts still come from the public auth seed.',
    'Demo administrator: admin_demo / Admin#2026Demo (synthetic demonstration credential).',
    'After deployment and automatic verification succeed, the default browser opens http://localhost:8088.',
    'If the browser does not open, visit http://localhost:8088 manually.',
    'Never copy app\docker\.env into a shared package, chat, screenshot or Git commit.'
) -Encoding ASCII

if (Test-Path -LiteralPath (Join-Path $OutputRoot 'app\docker\.env')) {
    throw 'Secret check failed: app\docker\.env must not exist in the exported package.'
}

$zipPath = "$OutputRoot.zip"
if (Test-Path -LiteralPath $zipPath) {
    throw "Zip already exists: $zipPath"
}
$outputParent = Split-Path -Parent $OutputRoot
$outputLeaf = Split-Path -Leaf $OutputRoot
& tar.exe -a -c -f $zipPath -C $outputParent $outputLeaf
if ($LASTEXITCODE -ne 0) {
    throw 'Failed to create the delivery zip archive.'
}
$zipHash = (Get-FileHash -LiteralPath $zipPath -Algorithm SHA256).Hash.ToLowerInvariant()
Set-Content -LiteralPath "$zipPath.sha256" -Value "$zipHash  $(Split-Path -Leaf $zipPath)" -Encoding ASCII

Write-Host "[export] Offline package created: $OutputRoot"
Write-Host "[export] Image archive SHA256: $hash"
Write-Host "[export] Delivery zip: $zipPath"
Write-Host "[export] Delivery zip SHA256: $zipHash"
