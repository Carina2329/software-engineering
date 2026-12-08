param(
    [string]$Database = "contest_search_it_20261204",
    [string]$MysqlContainer = "contest-mysql",
    [string]$RootPassword = $env:MYSQL_ROOT_PASSWORD,
    [string]$DockerExecutable = "docker",
    [switch]$Recreate
)

$ErrorActionPreference = "Stop"

if ($Database -notmatch '^[a-zA-Z0-9_]+$') {
    throw "Database contains unsupported characters."
}
if ([string]::IsNullOrWhiteSpace($RootPassword)) {
    throw "Set MYSQL_ROOT_PASSWORD or pass -RootPassword."
}

$docker = Get-Command $DockerExecutable -ErrorAction SilentlyContinue
if ($null -eq $docker -and -not (Test-Path -LiteralPath $DockerExecutable)) {
    throw "Docker executable not found: $DockerExecutable"
}
$dockerPath = if ($null -ne $docker) { $docker.Source } else { $DockerExecutable }

$containerState = & $dockerPath inspect --format '{{.State.Running}}' $MysqlContainer 2>$null
if ($LASTEXITCODE -ne 0 -or $containerState.Trim() -ne "true") {
    throw "MySQL container is not running: $MysqlContainer"
}

$repoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$mysql = Join-Path $repoRoot "docs/sql"
$files = @(
    "2026-11-08-contest-db-base.sql",
    "2026-11-20-auth-dev-seed.sql",
    "2026-11-15-business-core-permissions-seed.sql",
    "2026-11-19-cn-province-dictionary-seed.sql",
    "2026-11-18-multitenant-permissions-seed.sql",
    "2026-11-18-multitenant-dev-seed.sql",
    "2026-11-24-team-registration-foundation.sql",
    "2026-11-24-team-registration-permissions-seed.sql",
    "2026-11-28-contest-category-foundation.sql"
)

function Invoke-MysqlCommand {
    param([string]$Sql, [string]$DatabaseName)
    $arguments = @(
        "exec", "-i", "-e", "MYSQL_PWD=$RootPassword",
        $MysqlContainer, "mysql", "-uroot",
        "--default-character-set=utf8mb4",
        "-e", $Sql
    )
    if (-not [string]::IsNullOrWhiteSpace($DatabaseName)) {
        $arguments += $DatabaseName
    }
    & $dockerPath @arguments
    if ($LASTEXITCODE -ne 0) {
        throw "MySQL command failed: $Sql"
    }
}

function Invoke-MysqlFile {
    param([string]$Path, [string]$DatabaseName)
    $remotePath = "/tmp/search-sync-$([guid]::NewGuid().ToString('N')).sql"
    & $dockerPath cp $Path "${MysqlContainer}:$remotePath"
    if ($LASTEXITCODE -ne 0) {
        throw "Failed to copy MySQL script into container: $Path"
    }
    try {
        $arguments = @(
            "exec", "-i", "-e", "MYSQL_PWD=$RootPassword",
            $MysqlContainer, "mysql", "-uroot",
            "--default-character-set=utf8mb4", $DatabaseName,
            "-e", "source $remotePath"
        )
        & $dockerPath @arguments
        if ($LASTEXITCODE -ne 0) {
            throw "MySQL script failed: $Path"
        }
    } finally {
        & $dockerPath exec $MysqlContainer rm -f $remotePath | Out-Null
    }
}

$exists = (& $dockerPath exec -i -e "MYSQL_PWD=$RootPassword" $MysqlContainer `
    mysql -uroot -N -e "SELECT SCHEMA_NAME FROM information_schema.SCHEMATA WHERE SCHEMA_NAME='$Database'")
if ($LASTEXITCODE -ne 0) {
    throw "Failed to inspect MySQL schemas."
}

if (-not [string]::IsNullOrWhiteSpace($exists)) {
    if (-not $Recreate) {
        throw "Database already exists: $Database. Use -Recreate to rebuild it."
    }
    Invoke-MysqlCommand -Sql "DROP DATABASE ``$Database``" -DatabaseName ""
}

Invoke-MysqlCommand `
    -Sql "CREATE DATABASE ``$Database`` CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci" `
    -DatabaseName ""

foreach ($file in $files) {
    Invoke-MysqlFile -Path (Join-Path $mysql $file) -DatabaseName $Database
}

Invoke-MysqlFile `
    -Path (Join-Path $repoRoot "search-sync/integration/prepare-search-it.sql") `
    -DatabaseName $Database

Write-Host "Prepared search integration database: $Database"
Write-Host "Permission profiles:"
Write-Host "  student_a        school=SCHOOL, province=510000"
Write-Host "  student_b        school=SC-SCHOOL-B, province=510000"
Write-Host "  school_admin_a   ORGANIZATION=SC-SCHOOL-A"
Write-Host "  province_admin_sc PROVINCE=510000"
Write-Host "  national_admin   ORGANIZATION=NATIONAL-ORG"
Write-Host "  search_reviewer  EVENT=<UNLISTED edition>"
