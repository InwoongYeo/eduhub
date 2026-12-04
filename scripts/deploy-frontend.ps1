# Deploy, roll back or switch the EduHub frontend (static files) on the staging PC (NFR-06, D-56).
# Called by .github/workflows/deploy-frontend.yml on the self-hosted runner; can also be run by hand.
#
# Usage (Windows PowerShell 5.1):
#   .\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Zip .\web-0123456789ab.zip     # new build
#   .\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Version web-0123456789ab       # kept release
#   .\scripts\deploy-frontend.ps1 -Root D:\eduhub-staging\backend -Rollback                       # previous one
#
# Layout under <Root> (the same <Root> as deploy-backend.ps1; scripts\register-backend-task.ps1 creates
# <Root> and <Root>\releases, which must exist; web and web\releases are created here if missing):
#   web\current                 junction to web\releases\<version>; this is what the backend serves
#   web\current.version         e.g. web-0123456789ab
#   web\previous.version        version before the last deploy; empty after a rollback (one step only)
#   web\releases\<version>\     the newest $Keep releases (current and previous are never pruned)
#
# The backend serves the files only when it was deployed with EDUHUB_WEB_ROOT=<Root>\web\current
# (deploy-backend.ps1 writes it to eduhub.web-root). Swapping the junction is the whole switch:
# the backend is NOT restarted, it reads the files on every request.
# The swap is delete-then-create, so for a very short moment there is no web\current link and a
# request in that moment may get 404.
#
# After the swap <AppUrl> must answer: / and /courses (200, body has <div id="root">), both
# mfe\...\remoteEntry.js (200) and /version.txt (body = the target version) within -CheckTimeoutSec.
# If not, the previous junction is restored and the script exits 1. A new zip (-Zip) that failed is
# removed from releases so it cannot be picked later. Version files are not touched on failure,
# except that current.version is cleared when a failed first deploy leaves no junction.
#
# Only one run at a time (exclusive lock file web\.lock, left in place).
#
# Keep this file ASCII only (Windows PowerShell 5.1 reads BOM-less UTF-8 as the ANSI code page).

[CmdletBinding(DefaultParameterSetName = 'Zip')]
param(
    [Parameter(Mandatory = $true)][string]$Root,
    [Parameter(Mandatory = $true, ParameterSetName = 'Zip')][string]$Zip,
    [Parameter(Mandatory = $true, ParameterSetName = 'Version')][string]$Version,
    [Parameter(Mandatory = $true, ParameterSetName = 'Rollback')][switch]$Rollback,
    [string]$AppUrl = 'http://localhost:8080',
    [int]$CheckTimeoutSec = 30,
    [int]$Keep = 5
)

$ErrorActionPreference = 'Stop'
$VersionPattern = '^web-[0-9a-f]{12}$'

# Every exit goes through Stop-Script / Fail, which release the lock first (explicit, so it does not
# depend on how `exit` interacts with try/finally). If the process dies anyway, Windows closes the
# lock file handle when the process ends.
$script:lock = $null
function Unlock-Deploy {
    if ($script:lock) {
        $script:lock.Dispose()
        $script:lock = $null
    }
}
function Stop-Script([int]$code) { Unlock-Deploy; exit $code }
function Write-Step([string]$msg) { Write-Host "[deploy] $msg" }
function Write-Warn([string]$msg) { Write-Host "[deploy] WARNING: $msg" -ForegroundColor Yellow }
function Fail([string]$msg) { Write-Host "[deploy] ERROR: $msg" -ForegroundColor Red; Stop-Script 1 }

function Clean-Text([string]$s) { return $s.TrimStart([char]0xFEFF).Trim() }
function Read-Text([string]$path) {
    if (Test-Path -LiteralPath $path) { return (Clean-Text ([IO.File]::ReadAllText($path))) }
    return ''
}
# A version file with a bad value is treated as empty
function Read-Version([string]$path) {
    $v = Read-Text $path
    if ($v -and $v -notmatch $VersionPattern) {
        Write-Warn "ignoring invalid value '$v' in $path"
        return ''
    }
    return $v
}
function Write-Text([string]$path, [string]$value) {
    [IO.File]::WriteAllText($path, $value, (New-Object Text.UTF8Encoding($false)))
}

# Deletes a folder without following links: a link is removed itself, a real folder recursively.
function Remove-Dir([string]$path) {
    $item = Get-Item -LiteralPath $path -Force -ErrorAction SilentlyContinue
    if (-not $item) { return }
    if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { [IO.Directory]::Delete($path) }
    else { [IO.Directory]::Delete($path, $true) }
}

# Returns the response, or $null when the request failed or the status is not 200
function Get-Page([string]$path) {
    try {
        $r = Invoke-WebRequest -Uri ($AppUrl.TrimEnd('/') + $path) -UseBasicParsing -TimeoutSec 5
        if ($r.StatusCode -eq 200) { return $r }
    } catch { }
    return $null
}
function Test-Web([string]$expectedVersion) {
    foreach ($p in @('/', '/courses')) {
        $r = Get-Page $p
        if (-not $r -or ([string]$r.Content) -notlike '*<div id="root">*') { return $false }
    }
    foreach ($p in @('/mfe/course/remoteEntry.js', '/mfe/enrollment/remoteEntry.js')) {
        if (-not (Get-Page $p)) { return $false }
    }
    $v = Get-Page '/version.txt'
    return ($v -and ((Clean-Text ([string]$v.Content)) -eq $expectedVersion))
}
function Wait-Web([string]$expectedVersion, [int]$timeoutSec) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ($true) {
        if (Test-Web $expectedVersion) { return $true }
        if ((Get-Date) -ge $deadline) { return $false }
        Start-Sleep -Seconds 2
    }
}

function Get-LinkItem {
    return (Get-Item -LiteralPath $currentLink -Force -ErrorAction SilentlyContinue)
}
function Test-IsLink($item) {
    return [bool]($item.Attributes -band [IO.FileAttributes]::ReparsePoint)
}
# Full path the junction points to ('' when there is no junction)
function Get-LinkTarget {
    $item = Get-LinkItem
    if (-not $item -or -not (Test-IsLink $item)) { return '' }
    $t = @($item.Target)[0]
    if (-not $t) { return '' }
    try { return ([IO.Path]::GetFullPath([string]$t)).TrimEnd('\') } catch { return '' }
}
function Test-LinkPointsTo([string]$dir) {
    $t = Get-LinkTarget
    return ($t -and ($t -ieq $dir.TrimEnd('\')) -and (Test-Path -LiteralPath $dir))
}
# Removes only the link itself (never the files it points to). Refuses anything that is not a junction.
function Remove-CurrentLink {
    $item = Get-LinkItem
    if (-not $item) { return }
    if (-not (Test-IsLink $item)) {
        Fail "$currentLink exists and is not a junction; nothing was removed. Move it away by hand."
    }
    [IO.Directory]::Delete($currentLink)
}
function Set-CurrentLink([string]$releaseDir) {
    Remove-CurrentLink
    New-Item -ItemType Junction -Path $currentLink -Target $releaseDir | Out-Null
}

# Unpacks the zip into a temp folder, checks it, then moves it to releases\<version>.
# Returns an error message, or '' on success. The temp folder never stays behind.
function Expand-Release([string]$zipPath, [string]$ver, [string]$dest) {
    $tmp = Join-Path $webDir ('.tmp-' + [guid]::NewGuid().ToString('N'))
    try {
        try { Expand-Archive -LiteralPath $zipPath -DestinationPath $tmp -Force }
        catch { return "cannot unpack the zip: $($_.Exception.Message)" }
        $stamp = Read-Text (Join-Path $tmp 'version.txt')
        if ($stamp -ne $ver) { return "version.txt says '$stamp' but the zip is named $ver" }
        foreach ($f in @('index.html', 'mfe\course\remoteEntry.js', 'mfe\enrollment\remoteEntry.js')) {
            if (-not (Test-Path -LiteralPath (Join-Path $tmp $f))) { return "zip is missing $f" }
        }
        # Directory.Move throws when $dest exists (Move-Item would nest the folder inside it)
        try { [IO.Directory]::Move($tmp, $dest) }
        catch { return "cannot move the unpacked folder to $dest : $($_.Exception.Message)" }
        return ''
    } finally {
        if (Test-Path -LiteralPath $tmp) { try { Remove-Dir $tmp } catch { Write-Warn "could not remove $tmp" } }
    }
}

# ---------------------------------------------------------------- inputs
$Root = [IO.Path]::GetFullPath($Root)
if (-not (Test-Path -LiteralPath $Root)) { Fail "$Root not found. Run scripts\register-backend-task.ps1 first." }
if (-not (Test-Path -LiteralPath (Join-Path $Root 'releases'))) {
    Fail "$Root\releases not found, so $Root is not the backend root. Run scripts\register-backend-task.ps1 first."
}

$webDir = Join-Path $Root 'web'
$releases = Join-Path $webDir 'releases'
$currentLink = Join-Path $webDir 'current'
$currentVersionFile = Join-Path $webDir 'current.version'
$previousVersionFile = Join-Path $webDir 'previous.version'
try { New-Item -ItemType Directory -Force -Path $releases | Out-Null }   # also creates web
catch { Fail "cannot create $releases : $($_.Exception.Message)" }

# one deploy at a time: an exclusive lock file (works for any account that can write to web\).
# The file is never deleted (deleting would race with a waiting run); the OS closes the handle when
# the process ends.
try { $script:lock = [IO.File]::Open((Join-Path $webDir '.lock'), 'OpenOrCreate', 'ReadWrite', 'None') }
catch [UnauthorizedAccessException] { Fail "no permission to use $webDir\.lock; run as the account that owns $webDir" }
catch [IO.IOException] { Fail 'another deploy-frontend run is in progress (web\.lock is held)' }
catch { Fail "cannot open $webDir\.lock : $($_.Exception.Message)" }

# an unhandled error must not leave the lock held in an interactive console
# (Fail and Stop-Script call exit themselves, so they do not reach this trap)
trap { Write-Host "[deploy] ERROR: $($_.Exception.Message)" -ForegroundColor Red; Unlock-Deploy; exit 1 }

# leftovers of a run that was killed while unpacking
Get-ChildItem -LiteralPath $webDir -Directory -Force -Filter '.tmp-*' | ForEach-Object {
    Write-Step "removing leftover $($_.Name)"
    try { Remove-Dir $_.FullName } catch { Write-Warn "could not remove $($_.FullName): $($_.Exception.Message)" }
}

$oldVersion = Read-Version $currentVersionFile
$oldPrevious = Read-Version $previousVersionFile
$oldDir = if ($oldVersion) { Join-Path $releases $oldVersion } else { '' }
$mode = $PSCmdlet.ParameterSetName
$newRelease = $false   # true when this run unpacked releases\<target>

switch ($mode) {
    'Zip' {
        $Zip = [IO.Path]::GetFullPath($Zip)
        if (-not (Test-Path -LiteralPath $Zip)) { Fail "zip not found: $Zip" }
        $target = [IO.Path]::GetFileNameWithoutExtension($Zip)
        if ($target -notmatch $VersionPattern) { Fail "zip name must look like web-<12 hex>.zip: $target" }
        $targetDir = Join-Path $releases $target
        if (Test-Path -LiteralPath $targetDir) { Fail "release $target already exists; it is not overwritten. Use -Version $target" }
        $err = Expand-Release $Zip $target $targetDir
        if ($err) { Fail "bad zip $Zip : $err" }
        $newRelease = $true
    }
    'Version' {
        if ($Version -notmatch $VersionPattern) { Fail "version must look like web-<12 hex>: $Version" }
        $target = $Version
        $targetDir = Join-Path $releases $target
    }
    'Rollback' {
        if (-not $oldPrevious) { Fail 'no previous version to roll back to (rollback goes back one step only)' }
        $target = $oldPrevious
        $targetDir = Join-Path $releases $target
    }
}
if (-not (Test-Path -LiteralPath $targetDir)) {
    $kept = (Get-ChildItem -LiteralPath $releases -Directory | Where-Object { $_.Name -match $VersionPattern } | ForEach-Object Name) -join ', '
    Fail "release $target is not kept on this PC. Kept: $kept"
}

# failed new builds are not kept, so -Version cannot pick them later
$dropFailed = ($newRelease -and $target -ne $oldVersion -and $target -ne $oldPrevious)
function Remove-FailedRelease {
    if ($dropFailed) {
        Write-Step "removing failed release $target"
        try { Remove-Dir $targetDir } catch { Write-Warn "could not remove $targetDir : $($_.Exception.Message)" }
    }
}

if ($target -eq $oldVersion -and $mode -ne 'Zip') {
    if (Test-LinkPointsTo $targetDir) { Fail "$target is already the current version" }
    Write-Warn "current.version says $target but web\current does not point at it; re-pointing"
}

Write-Step "current: $(if ($oldVersion) { $oldVersion } else { '(none)' }) -> target: $target ($mode)"

# ---------------------------------------------------------------- swap
# Refuses (and removes nothing) when web\current is a real folder.
$item = Get-LinkItem
if ($item -and -not (Test-IsLink $item)) {
    Remove-FailedRelease
    Fail "$currentLink exists and is not a junction; nothing was removed. Move it away by hand."
}
try {
    Set-CurrentLink $targetDir
} catch {
    $why = $_.Exception.Message
    try {
        if ($oldDir -and (Test-Path -LiteralPath $oldDir)) { Set-CurrentLink $oldDir }
        else { Remove-CurrentLink }
    } catch { Write-Warn "could not restore the junction: $($_.Exception.Message)" }
    # if the junction still points at the new folder, keep the folder (do not delete what is being served)
    if (Test-LinkPointsTo $targetDir) { Write-Warn "web\current still points at $target; the folder is kept" }
    else { Remove-FailedRelease }
    Fail "could not switch the junction to $target : $why. Check that web\current points at the right release."
}
Write-Step "junction current -> $targetDir"

if (Wait-Web $target $CheckTimeoutSec) {
    Write-Text $currentVersionFile $target
    if ($mode -eq 'Rollback') {
        Write-Text $previousVersionFile ''          # one step only
    } elseif ($oldVersion -and $oldVersion -ne $target) {
        Write-Text $previousVersionFile $oldVersion
    }
    # keep this release from being pruned as "old"
    (Get-Item -LiteralPath $targetDir).LastWriteTime = Get-Date
    $linkTarget = Get-LinkTarget
    $protect = @($target, (Read-Version $previousVersionFile), $(if ($linkTarget) { Split-Path -Leaf $linkTarget })) | Where-Object { $_ }
    Get-ChildItem -LiteralPath $releases -Directory |
        Where-Object { $_.Name -match $VersionPattern -and -not (Test-IsLink $_) } |
        Sort-Object LastWriteTime -Descending |
        Select-Object -Skip $Keep |
        Where-Object { $protect -notcontains $_.Name } |
        ForEach-Object {
            Write-Step "pruning $($_.Name)"
            try { [IO.Directory]::Delete($_.FullName, $true) }
            catch { Write-Warn "could not prune $($_.Name): $($_.Exception.Message)" }
        }
    Write-Step "OK: $target is served ($AppUrl)"
    Stop-Script 0
}

# ---------------------------------------------------------------- automatic recovery
Write-Host "[deploy] $target did not pass the checks within $CheckTimeoutSec s; restoring the previous state" -ForegroundColor Yellow
if (-not $oldDir -or -not (Test-Path -LiteralPath $oldDir)) {
    try { Remove-CurrentLink } catch { Write-Warn "could not remove the junction: $($_.Exception.Message)" }
    Remove-FailedRelease
    Write-Text $currentVersionFile ''   # nothing is served now; keep the file true
    Fail "deploy of $target failed and there is no previous release; the junction was removed, nothing is served. On a first deploy, check that the backend runs with eduhub.web-root=<Root>\web\current (deploy-backend.ps1 writes EDUHUB_WEB_ROOT to its config only when the 4 secrets are given together)"
}
try {
    Set-CurrentLink $oldDir
} catch {
    # if the junction still points at the failed folder, keep the folder (do not delete what is being served)
    if (-not (Test-LinkPointsTo $targetDir)) { Remove-FailedRelease }
    Fail "deploy of $target failed and the junction could not be restored to $oldVersion : $($_.Exception.Message)"
}
Remove-FailedRelease
# version files were not touched, so current/previous still describe the restored state
if (Wait-Web $oldVersion $CheckTimeoutSec) {
    Fail "deploy of $target failed; restored $oldVersion (healthy)"
}
Fail "deploy of $target failed and $oldVersion did not come back either. Check the backend and EDUHUB_WEB_ROOT."
