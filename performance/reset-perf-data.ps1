[CmdletBinding()]
param(
    [string]$ContainerName = $(if ($env:DB_CONTAINER) { $env:DB_CONTAINER } else { 'yigo-mysql' }),
    [string]$Database = $(if ($env:DB_NAME) { $env:DB_NAME } else { 'wallet_perf' }),
    [string]$MySqlUser = $env:DB_USER,
    [string]$MySqlPassword = $env:DB_PASSWORD,
    [string]$PerfPasswordHash = $env:PERF_PASSWORD_HASH
)

$ErrorActionPreference = 'Stop'

if ($Database -cne 'wallet_perf') {
    throw 'DB_NAME must be exactly wallet_perf.'
}

if ([string]::IsNullOrWhiteSpace($MySqlUser)) {
    throw 'DB_USER is required.'
}

if ([string]::IsNullOrWhiteSpace($MySqlPassword)) {
    throw 'DB_PASSWORD is required.'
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

if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
    throw 'docker was not found on PATH.'
}

if ([string]::IsNullOrWhiteSpace($PerfPasswordHash)) {
    throw 'PERF_PASSWORD_HASH is required. Set it to the BCrypt hash of PERF_PASSWORD.'
}

if ($PerfPasswordHash.Length -ne 60 -or $PerfPasswordHash -notmatch '^\$2[aby]\$') {
    throw 'PERF_PASSWORD_HASH must be a 60-character BCrypt hash beginning with $2a$, $2b$, or $2y$.'
}

$performanceDirectory = $PSScriptRoot
$seedPath = (Resolve-Path -LiteralPath (Join-Path $performanceDirectory 'perf_seed.sql')).Path
$cleanupScriptPath = (Resolve-Path -LiteralPath (Join-Path $performanceDirectory 'cleanup-perf-data.ps1')).Path

& $cleanupScriptPath `
    -ContainerName $ContainerName `
    -Database $Database `
    -MySqlUser $MySqlUser `
    -MySqlPassword $MySqlPassword

Write-Host "Copying performance seed SQL to $ContainerName..."
Invoke-DockerCommand `
    -Arguments @('cp', $seedPath, "${ContainerName}:/tmp/perf_seed.sql") `
    -FailureMessage 'Failed to copy perf_seed.sql'

$escapedPerfPasswordHash = $PerfPasswordHash.Replace("'", "''")
$seedInput = "SET @perf_password_hash = '$escapedPerfPasswordHash';`nsource /tmp/perf_seed.sql;`n"
$previousMySqlPassword = [Environment]::GetEnvironmentVariable('MYSQL_PWD', 'Process')
Write-Host 'Seeding deterministic performance data...'
try {
    $env:MYSQL_PWD = $MySqlPassword
    $seedInput | & docker exec -i -e MYSQL_PWD $ContainerName `
        mysql "-u$MySqlUser" --default-character-set=utf8mb4 $Database
    $seedExitCode = $LASTEXITCODE
}
finally {
    if ($null -eq $previousMySqlPassword) {
        Remove-Item Env:MYSQL_PWD -ErrorAction SilentlyContinue
    }
    else {
        $env:MYSQL_PWD = $previousMySqlPassword
    }
}

if ($seedExitCode -ne 0) {
    throw "perf_seed.sql failed (docker exit code: $seedExitCode)"
}

Write-Host 'Performance data reset completed successfully.'
