[CmdletBinding()]
param(
    [string]$ContainerName = $(if ($env:DB_CONTAINER) { $env:DB_CONTAINER } else { 'yigo-mysql' }),
    [string]$Database = $(if ($env:DB_NAME) { $env:DB_NAME } else { 'wallet' }),
    [string]$MySqlUser = $env:DB_USER,
    [string]$MySqlPassword = $env:DB_PASSWORD
)

$ErrorActionPreference = 'Stop'

if ([string]::IsNullOrWhiteSpace($MySqlUser)) {
    throw 'DB_USER is required.'
}

if ([string]::IsNullOrWhiteSpace($MySqlPassword)) {
    throw 'DB_PASSWORD is required.'
}

if ($ContainerName -notmatch '^[A-Za-z0-9_.-]+$') {
    throw 'DB_CONTAINER contains unsupported characters.'
}

if ($Database -notmatch '^[A-Za-z0-9_]+$') {
    throw 'DB_NAME contains unsupported characters.'
}

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'docker was not found on PATH.'
}

function Invoke-DockerCommand {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments,

        [Parameter(Mandatory)]
        [string]$FailureMessage
    )

    & docker @Arguments
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) {
        throw "$FailureMessage (docker exit code: $exitCode)"
    }
}

function Invoke-DockerMySql {
    param(
        [Parameter(Mandatory)]
        [string[]]$Arguments,

        [Parameter(Mandatory)]
        [string]$FailureMessage
    )

    $previousMySqlPassword = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
    try {
        $env:MYSQL_PWD = $MySqlPassword
        & docker exec -i -e MYSQL_PWD $ContainerName `
            mysql "-u$MySqlUser" --default-character-set=utf8mb4 $Database @Arguments
        $exitCode = $LASTEXITCODE
    }
    finally {
        if ($null -eq $previousMySqlPassword) {
            Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
        }
        else {
            $env:MYSQL_PWD = $previousMySqlPassword
        }
    }

    if ($exitCode -ne 0) {
        throw "$FailureMessage (docker exit code: $exitCode)"
    }
}

$cleanupPath = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'perf_cleanup.sql')).Path

$containerState = & docker inspect --format '{{.State.Running}}' $ContainerName 2>$null
if ($LASTEXITCODE -ne 0 -or $containerState -ne 'true') {
    throw "Docker container '$ContainerName' was not found or is not running."
}

Write-Host "Copying performance cleanup SQL to $ContainerName..."
Invoke-DockerCommand `
    -Arguments @('cp', $cleanupPath, "${ContainerName}:/tmp/perf_cleanup.sql") `
    -FailureMessage 'Failed to copy perf_cleanup.sql'

Write-Host 'Cleaning the 20 performance accounts...'
Invoke-DockerMySql `
    -Arguments @('-e', 'source /tmp/perf_cleanup.sql') `
    -FailureMessage 'perf_cleanup.sql failed'

Write-Host 'Performance data cleanup completed successfully.'
