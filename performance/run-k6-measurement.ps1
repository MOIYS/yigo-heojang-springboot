[CmdletBinding()]
param(
    [string]$ResultPrefix = 'boot4-authenticated-read'
)

$ErrorActionPreference = 'Stop'

if ($ResultPrefix -notmatch '^[A-Za-z0-9][A-Za-z0-9._-]*$') {
    throw 'ResultPrefix must be a file-name prefix containing only letters, numbers, dots, underscores, and hyphens.'
}

function Add-ArgumentBackslashes {
    param(
        [Parameter(Mandatory)]
        [System.Text.StringBuilder]$Builder,

        [Parameter(Mandatory)]
        [int]$Count
    )

    for ($index = 0; $index -lt $Count; $index++) {
        [void]$Builder.Append('\')
    }
}

function ConvertTo-ProcessArgument {
    param(
        [Parameter(Mandatory)]
        [AllowEmptyString()]
        [string]$Value
    )

    if ($Value.Length -gt 0 -and $Value -notmatch '[\s"]') {
        return $Value
    }

    $builder = New-Object System.Text.StringBuilder
    [void]$builder.Append('"')
    $backslashCount = 0

    foreach ($character in $Value.ToCharArray()) {
        if ($character -eq '\') {
            $backslashCount++
            continue
        }

        if ($character -eq '"') {
            Add-ArgumentBackslashes -Builder $builder -Count (($backslashCount * 2) + 1)
            [void]$builder.Append('"')
            $backslashCount = 0
            continue
        }

        Add-ArgumentBackslashes -Builder $builder -Count $backslashCount
        $backslashCount = 0
        [void]$builder.Append($character)
    }

    Add-ArgumentBackslashes -Builder $builder -Count ($backslashCount * 2)
    [void]$builder.Append('"')
    return $builder.ToString()
}

function Invoke-K6 {
    param(
        [Parameter(Mandatory)]
        [string]$ExecutablePath,

        [Parameter(Mandatory)]
        [string[]]$Arguments,

        [string]$OutputPath
    )

    $startInfo = New-Object System.Diagnostics.ProcessStartInfo
    $startInfo.FileName = $ExecutablePath
    $startInfo.Arguments = (($Arguments | ForEach-Object { ConvertTo-ProcessArgument -Value $_ }) -join ' ')
    $startInfo.UseShellExecute = $false
    $startInfo.CreateNoWindow = $true
    $startInfo.RedirectStandardOutput = $true
    $startInfo.RedirectStandardError = $true
    $startInfo.StandardOutputEncoding = New-Object System.Text.UTF8Encoding($false)
    $startInfo.StandardErrorEncoding = New-Object System.Text.UTF8Encoding($false)

    $process = New-Object System.Diagnostics.Process
    $process.StartInfo = $startInfo

    try {
        if (-not $process.Start()) {
            throw 'Failed to start k6.'
        }

        $standardOutputTask = $process.StandardOutput.ReadToEndAsync()
        $standardErrorTask = $process.StandardError.ReadToEndAsync()
        $process.WaitForExit()
        $standardOutput = $standardOutputTask.GetAwaiter().GetResult()
        $standardError = $standardErrorTask.GetAwaiter().GetResult()
        $exitCode = $process.ExitCode
    }
    finally {
        $process.Dispose()
    }

    if (-not [string]::IsNullOrEmpty($standardOutput)) {
        Write-Host -NoNewline $standardOutput
    }
    if (-not [string]::IsNullOrEmpty($standardError)) {
        [Console]::Error.Write($standardError)
    }

    if (-not [string]::IsNullOrWhiteSpace($OutputPath)) {
        $combinedOutput = $standardOutput
        if (-not [string]::IsNullOrEmpty($standardError)) {
            if ($combinedOutput.Length -gt 0 -and -not $combinedOutput.EndsWith("`n")) {
                $combinedOutput += [Environment]::NewLine
            }
            $combinedOutput += $standardError
        }

        $utf8WithoutBom = New-Object System.Text.UTF8Encoding($false)
        [System.IO.File]::WriteAllText($OutputPath, $combinedOutput, $utf8WithoutBom)
    }

    return $exitCode
}

$performanceDirectory = $PSScriptRoot
$resultsDirectory = Join-Path $performanceDirectory 'results/raw'
$resetScriptPath = (Resolve-Path -LiteralPath (Join-Path $performanceDirectory 'reset-perf-data.ps1')).Path
$smokeScriptPath = (Resolve-Path -LiteralPath (Join-Path $performanceDirectory 'k6/smoke.js')).Path
$measurementScriptPath = (Resolve-Path -LiteralPath (Join-Path $performanceDirectory 'k6/authenticated-read.js')).Path

$resultPaths = @()
foreach ($runNumber in 1..3) {
    $run = $runNumber.ToString('00')
    $basePath = Join-Path $resultsDirectory "$ResultPrefix-$run"
    $resultPaths += [pscustomobject]@{
        Run = $run
        Json = "$basePath.json"
        Text = "$basePath.txt"
    }
}

$existingResult = $resultPaths |
    ForEach-Object { @($_.Json, $_.Text) } |
    Where-Object { Test-Path -LiteralPath $_ } |
    Select-Object -First 1
if ($existingResult) {
    throw "Existing measurement result prevents execution: $existingResult"
}

foreach ($requiredEnvironmentVariable in @('DB_USER', 'DB_PASSWORD', 'PERF_PASSWORD_HASH', 'PERF_PASSWORD')) {
    if ([string]::IsNullOrWhiteSpace([Environment]::GetEnvironmentVariable($requiredEnvironmentVariable, 'Process'))) {
        throw "$requiredEnvironmentVariable is required."
    }
}

$k6Command = Get-Command k6 -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $k6Command) {
    throw 'k6 was not found on PATH.'
}

[void](New-Item -ItemType Directory -Path $resultsDirectory -Force)

Write-Host 'Resetting performance data before Smoke...'
& $resetScriptPath

Write-Host 'Running k6 Smoke test...'
$smokeExitCode = Invoke-K6 `
    -ExecutablePath $k6Command.Source `
    -Arguments @('run', $smokeScriptPath)
if ($smokeExitCode -ne 0) {
    throw "k6 Smoke test failed (exit code: $smokeExitCode)"
}

foreach ($resultPath in $resultPaths) {
    Write-Host "Resetting performance data before run $($resultPath.Run)..."
    & $resetScriptPath

    Write-Host "Running authenticated read measurement $($resultPath.Run)..."
    $measurementExitCode = Invoke-K6 `
        -ExecutablePath $k6Command.Source `
        -Arguments @('run', '--summary-export', $resultPath.Json, $measurementScriptPath) `
        -OutputPath $resultPath.Text

    if ($measurementExitCode -ne 0) {
        throw "k6 measurement run $($resultPath.Run) failed (exit code: $measurementExitCode)"
    }

    if (-not (Test-Path -LiteralPath $resultPath.Json -PathType Leaf)) {
        throw "k6 measurement run $($resultPath.Run) did not create a summary export: $($resultPath.Json)"
    }
}

Write-Host "Three k6 measurement runs completed. Results: $resultsDirectory"
