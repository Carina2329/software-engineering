[CmdletBinding()]
param([string]$Tag = 'local')

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $dockerCommand) {
    throw 'docker command was not found.'
}
$docker = $dockerCommand.Source
$envFile = Join-Path $repoRoot 'docker\.env'

function Get-PayloadKey {
    if (-not [string]::IsNullOrWhiteSpace($env:PAYLOAD_CRYPTO_KEY)) {
        return $env:PAYLOAD_CRYPTO_KEY
    }
    if (Test-Path -LiteralPath $envFile) {
        foreach ($line in (Get-Content -LiteralPath $envFile)) {
            if ($line -match '^\s*PAYLOAD_CRYPTO_KEY=(.*)$') {
                return $Matches[1].Trim()
            }
        }
    }
    return ''
}

$builds = @(
    @{ Context = 'backend'; Dockerfile = 'Dockerfile'; Image = "contest-agent-platform/backend:$Tag" },
    @{ Context = '.'; Dockerfile = 'frontend/Dockerfile'; Image = "contest-agent-platform/gateway:$Tag"; NeedsPayloadKey = $true },
    @{ Context = 'search-sync'; Dockerfile = 'Dockerfile'; Image = "contest-agent-platform/search-sync:$Tag" },
    @{ Context = 'stream'; Dockerfile = 'Dockerfile'; Image = "contest-agent-platform/recommendation-stream:$Tag" }
)

Push-Location $repoRoot
try {
    foreach ($item in $builds) {
        Write-Host "[build] Building $($item.Image)"
        $dockerfilePath = Join-Path $item.Context $item.Dockerfile
        $buildArguments = @('build', '-t', $item.Image, '-f', $dockerfilePath)
        if ($item.ContainsKey('NeedsPayloadKey') -and $item.NeedsPayloadKey) {
            $payloadKey = Get-PayloadKey
            if ([string]::IsNullOrWhiteSpace($payloadKey)) {
                throw 'PAYLOAD_CRYPTO_KEY must be set in the process environment or docker/.env for the gateway build.'
            }
            $buildArguments += @('--build-arg', "VITE_PAYLOAD_CRYPTO_KEY=$payloadKey")
        }
        $buildArguments += $item.Context
        & $docker @buildArguments
        if ($LASTEXITCODE -ne 0) {
            throw "Image build failed: $($item.Image)"
        }
    }
}
finally {
    Pop-Location
}

$esImage = 'contest-agent-platform/elasticsearch:8.13.4-ik'
& $docker image inspect $esImage *> $null
if ($LASTEXITCODE -ne 0) {
    throw "Required locally built Elasticsearch image is missing: $esImage"
}

Write-Host "[build] All application images are ready for tag $Tag."
