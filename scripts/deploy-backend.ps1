# Deploy, roll back or switch the EduHub backend on the staging PC (NFR-06, D-55).
# Called by .github/workflows/deploy-backend.yml on the self-hosted runner; can also be run by hand.
#
# Usage (Windows PowerShell 5.1):
#   .\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Jar .\eduhub-0123456789ab.jar   # new build
#   .\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Version eduhub-0123456789ab     # kept release
#   .\scripts\deploy-backend.ps1 -Root D:\eduhub-staging\backend -Rollback                        # previous one
#
# Layout under <Root> (scripts\register-backend-task.ps1 creates it and the task):
#   current.jar                 jar the EduHubBackend task runs
#   current.version             e.g. eduhub-0123456789ab
#   previous.version            version before the last deploy; empty after a rollback (one step only)
#   releases\<version>.jar      the newest $Keep releases (current and previous are never pruned)
#   config\application.properties (+ .prev)   written only when the secrets below are passed
#   logs\backend.log
#
# Optional environment variables -> config\application.properties (all four or none):
#   DB_URL, DB_USERNAME, DB_PASSWORD, EDUHUB_JWT_SECRET; plus EDUHUB_WEB_ROOT (optional, eduhub.web-root)
#   and SERVER_PORT (optional, server.port; e.g. 9080 when Windows reserves 8080 - match -HealthUrl).
#   None passed: the existing file stays as it is. EDUHUB_WEB_ROOT or SERVER_PORT without the four
#   secrets is refused before anything changes (they would be silently ignored otherwise).
#
# If <HealthUrl> does not answer 200 after the swap, the previous jar and previous config are restored
# and the script exits 1. A new jar (-Jar) that failed is removed from releases so it cannot be picked later.
# The same restore runs when the swap itself fails after the task was stopped (config write, jar copy,
# task start, D-64); that jar was never started, so it stays in releases. Input and environment checks
# fail before the task is stopped and leave the running backend alone.
#
# Keep this file ASCII only (Windows PowerShell 5.1 reads BOM-less UTF-8 as the ANSI code page).

[CmdletBinding(DefaultParameterSetName = 'Jar')]
param(
    [Parameter(Mandatory = $true)][string]$Root,
    [Parameter(Mandatory = $true, ParameterSetName = 'Jar')][string]$Jar,
    [Parameter(Mandatory = $true, ParameterSetName = 'Version')][string]$Version,
    [Parameter(Mandatory = $true, ParameterSetName = 'Rollback')][switch]$Rollback,
    [string]$HealthUrl = 'http://localhost:8080/api/v1/health',
    [int]$HealthTimeoutSec = 120,
    [string]$TaskName = 'EduHubBackend',
    [int]$Keep = 5
)

$ErrorActionPreference = 'Stop'
$VersionPattern = '^eduhub-[0-9a-f]{12}$'

function Write-Step([string]$msg) { Write-Host "[deploy] $msg" }
function Fail([string]$msg) { Write-Host "[deploy] ERROR: $msg" -ForegroundColor Red; exit 1 }

function Read-Text([string]$path) {
    if (Test-Path -LiteralPath $path) { return ([IO.File]::ReadAllText($path)).Trim() }
    return ''
}
function Write-Text([string]$path, [string]$value) {
    [IO.File]::WriteAllText($path, $value, (New-Object Text.UTF8Encoding($false)))
}

function Test-Health {
    try {
        $r = Invoke-WebRequest -Uri $HealthUrl -UseBasicParsing -TimeoutSec 5
        return ($r.StatusCode -eq 200)
    } catch { return $false }
}
function Wait-Health([bool]$up, [int]$timeoutSec) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        if ((Test-Health) -eq $up) { return $true }
        Start-Sleep -Seconds 3
    }
    return $false
}

function Stop-Backend {
    $task = Get-ScheduledTask -TaskName $TaskName
    if ($task.State -eq 'Running') {
        Write-Step "stopping task $TaskName"
        Stop-ScheduledTask -TaskName $TaskName
    }
    # wait until the task is no longer running and the port stops answering, so current.jar is unlocked
    $deadline = (Get-Date).AddSeconds(60)
    while ((Get-ScheduledTask -TaskName $TaskName).State -eq 'Running') {
        if ((Get-Date) -gt $deadline) { Fail "task $TaskName did not stop within 60 s" }
        Start-Sleep -Seconds 2
    }
    if (-not (Wait-Health $false 30)) { Fail "$HealthUrl still answers after the task stopped (another process?)" }
}
function Start-Backend {
    Write-Step "starting task $TaskName"
    Start-ScheduledTask -TaskName $TaskName
}

# Spring Boot reads .properties as ISO-8859-1: escape backslashes and non-ASCII characters
function ConvertTo-PropertyValue([string]$value) {
    $sb = New-Object Text.StringBuilder
    foreach ($ch in $value.ToCharArray()) {
        if ($ch -eq '\') { [void]$sb.Append('\\') }
        elseif ([int]$ch -gt 126 -or [int]$ch -lt 32) { [void]$sb.Append(('\u{0:x4}' -f [int]$ch)) }
        else { [void]$sb.Append($ch) }
    }
    $s = $sb.ToString()
    if ($s.StartsWith(' ')) { $s = '\' + $s }   # leading spaces are dropped otherwise
    return $s
}

# ---------------------------------------------------------------- inputs
$Root = [IO.Path]::GetFullPath($Root)
$releases = Join-Path $Root 'releases'
$configDir = Join-Path $Root 'config'
$configFile = Join-Path $configDir 'application.properties'
$configPrev = "$configFile.prev"
$currentJar = Join-Path $Root 'current.jar'
$currentVersionFile = Join-Path $Root 'current.version'
$previousVersionFile = Join-Path $Root 'previous.version'

if (-not (Test-Path -LiteralPath $releases)) { Fail "$releases not found. Run scripts\register-backend-task.ps1 first." }
New-Item -ItemType Directory -Force -Path $configDir | Out-Null
$null = Get-ScheduledTask -TaskName $TaskName   # fails early if the task is missing

$oldVersion = Read-Text $currentVersionFile
$oldPrevious = Read-Text $previousVersionFile

# config from environment: all four secrets or none. Checked before anything is copied or stopped.
$secretNames = @('DB_URL', 'DB_USERNAME', 'DB_PASSWORD', 'EDUHUB_JWT_SECRET')
$given = @($secretNames | Where-Object { [Environment]::GetEnvironmentVariable($_) })
$writeConfig = $given.Count -gt 0
if ($writeConfig -and $given.Count -ne $secretNames.Count) {
    $missing = ($secretNames | Where-Object { $given -notcontains $_ }) -join ', '
    Fail "secrets are partly set; missing: $missing (set all four or none)"
}
if (-not $writeConfig) {
    $orphans = @(@('EDUHUB_WEB_ROOT', 'SERVER_PORT') | Where-Object { [Environment]::GetEnvironmentVariable($_) })
    if ($orphans.Count -gt 0) {
        Fail "$($orphans -join ', ') set but no secrets were passed; they are written to config only together with $($secretNames -join ', ') (set all four, or unset $($orphans -join ', ') to keep the existing config)"
    }
}
if (-not $writeConfig -and -not (Test-Path -LiteralPath $configFile)) {
    Fail "$configFile does not exist and no secrets were passed"
}
if ($env:SERVER_PORT -and $env:SERVER_PORT -notmatch '^[0-9]{1,5}$') { Fail "SERVER_PORT must be a port number: $env:SERVER_PORT" }

switch ($PSCmdlet.ParameterSetName) {
    'Jar' {
        $Jar = [IO.Path]::GetFullPath($Jar)
        if (-not (Test-Path -LiteralPath $Jar)) { Fail "jar not found: $Jar" }
        $target = [IO.Path]::GetFileNameWithoutExtension($Jar)
        if ($target -notmatch $VersionPattern) { Fail "jar name must look like eduhub-<12 hex>.jar: $target" }
        Copy-Item -LiteralPath $Jar -Destination (Join-Path $releases "$target.jar") -Force
    }
    'Version' {
        if ($Version -notmatch $VersionPattern) { Fail "version must look like eduhub-<12 hex>: $Version" }
        $target = $Version
    }
    'Rollback' {
        if (-not $oldPrevious) { Fail 'no previous version to roll back to (rollback goes back one step only)' }
        $target = $oldPrevious
    }
}
$targetJar = Join-Path $releases "$target.jar"
if (-not (Test-Path -LiteralPath $targetJar)) {
    $kept = (Get-ChildItem -LiteralPath $releases -Filter 'eduhub-*.jar' | ForEach-Object BaseName) -join ', '
    Fail "release $target is not kept on this PC. Kept: $kept"
}
if ($target -eq $oldVersion -and $PSCmdlet.ParameterSetName -ne 'Jar') { Fail "$target is already the current version" }

Write-Step "current: $(if ($oldVersion) { $oldVersion } else { '(none)' }) -> target: $target ($($PSCmdlet.ParameterSetName))"

# ---------------------------------------------------------------- recovery (used by the swap and the health check)
# What this run changed, so a failure restores only that (a .prev left by an older deploy must not win)
$configBackedUp = $false   # .prev now holds the config this run replaces
$configTouched = $false    # config\application.properties may differ from before this run
$jarTouched = $false       # current.jar may differ from before this run
$oldJar = if ($oldVersion) { Join-Path $releases "$oldVersion.jar" } else { '' }

# Stops the task, puts back the previous config and jar, starts it again and always ends with Fail.
# $failure starts the ERROR line ("deploy of <target> failed ..."); the outcome is appended to it.
function Restore-Previous([string]$failure, [bool]$dropRelease) {
    try {
        $canRestart = $oldVersion -and ((-not $jarTouched) -or (Test-Path -LiteralPath $oldJar))
        Stop-Backend
        if ($dropRelease) {
            # a new build that failed is not kept, so -Version cannot pick it later
            Write-Step "removing failed release $target.jar"
            Remove-Item -LiteralPath $targetJar -Force
        }
        if (-not $canRestart) { Fail "$failure; no previous release to restore; the task is stopped. See $Root\logs\backend.log" }
        if ($configTouched) {
            if ($configBackedUp) { Copy-Item -LiteralPath $configPrev -Destination $configFile -Force }
            elseif (Test-Path -LiteralPath $configFile) { Remove-Item -LiteralPath $configFile -Force }
            Write-Step 'restored previous config'
        }
        if ($jarTouched) { Copy-Item -LiteralPath $oldJar -Destination $currentJar -Force }
        # version files were not touched, so current/previous still describe the restored state
        Start-Backend
    } catch {
        Fail "$failure; restoring $oldVersion failed too ($($_.Exception.Message)); the task may be stopped. See $Root\logs\backend.log"
    }
    if (Wait-Health $true $HealthTimeoutSec) {
        Fail "$failure; restored $oldVersion (healthy). See $Root\logs\backend.log"
    }
    Fail "$failure and $oldVersion did not come back either. See $Root\logs\backend.log"
}

# ---------------------------------------------------------------- swap
# Failures before this point leave the running backend alone; from here on the task is stopped,
# so any failure (config write, jar copy, task start) restores the previous state.
Stop-Backend

$hadConfig = Test-Path -LiteralPath $configFile
try {
    if ($writeConfig) {
        if ($hadConfig) {
            Copy-Item -LiteralPath $configFile -Destination $configPrev -Force
            $configBackedUp = $true
        }
        $lines = @(
            '# Written by scripts/deploy-backend.ps1 from the staging environment secrets. Do not edit by hand.',
            "spring.datasource.url=$(ConvertTo-PropertyValue $env:DB_URL)",
            "spring.datasource.username=$(ConvertTo-PropertyValue $env:DB_USERNAME)",
            "spring.datasource.password=$(ConvertTo-PropertyValue $env:DB_PASSWORD)",
            "eduhub.jwt.secret=$(ConvertTo-PropertyValue $env:EDUHUB_JWT_SECRET)"
        )
        if ($env:EDUHUB_WEB_ROOT) { $lines += "eduhub.web-root=$(ConvertTo-PropertyValue $env:EDUHUB_WEB_ROOT)" }
        if ($env:SERVER_PORT) { $lines += "server.port=$env:SERVER_PORT" }
        $configTouched = $true
        Write-Text $configFile (($lines -join "`n") + "`n")
        Write-Step 'wrote config\application.properties from secrets'
    }

    $jarTouched = $true
    Copy-Item -LiteralPath $targetJar -Destination $currentJar -Force
    Start-Backend
} catch {
    # the new jar was never started, so it stays in releases (it can be deployed with -Version once fixed)
    $swapError = $_.Exception.Message
    Write-Host "[deploy] swap to $target failed after the task was stopped: $swapError; restoring the previous state" -ForegroundColor Yellow
    Restore-Previous "deploy of $target failed before it was started ($swapError)" $false
}

if (Wait-Health $true $HealthTimeoutSec) {
    Write-Text $currentVersionFile $target
    if ($PSCmdlet.ParameterSetName -eq 'Rollback') {
        Write-Text $previousVersionFile ''          # one step only
    } elseif ($oldVersion -and $oldVersion -ne $target) {
        Write-Text $previousVersionFile $oldVersion
    }
    # keep this release from being pruned as "old"
    (Get-Item -LiteralPath $targetJar).LastWriteTime = Get-Date
    $protect = @($target, (Read-Text $previousVersionFile)) | Where-Object { $_ }
    Get-ChildItem -LiteralPath $releases -Filter 'eduhub-*.jar' |
        Sort-Object LastWriteTime -Descending |
        Select-Object -Skip $Keep |
        Where-Object { $protect -notcontains $_.BaseName } |
        ForEach-Object { Write-Step "pruning $($_.Name)"; Remove-Item -LiteralPath $_.FullName -Force }
    Write-Step "OK: $target is up ($HealthUrl)"
    exit 0
}

# ---------------------------------------------------------------- automatic recovery
Write-Host "[deploy] $target did not become healthy within $HealthTimeoutSec s; restoring the previous state" -ForegroundColor Yellow
# a new build that failed is not kept, so -Version cannot pick it later
$dropFailed = ($PSCmdlet.ParameterSetName -eq 'Jar' -and $target -ne $oldVersion -and $target -ne $oldPrevious)
Restore-Previous "deploy of $target failed" $dropFailed
