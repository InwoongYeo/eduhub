# Register the EduHubBackend scheduled task on the staging PC (NFR-06, D-55).
# The task runs <Root>\current.jar with the staging profile (application-staging.yml, D-54); scripts\deploy-backend.ps1 swaps that jar.
#
# Usage (Windows PowerShell 5.1, run as Administrator, once per PC; safe to re-run):
#   .\scripts\register-backend-task.ps1 -Root D:\eduhub-staging\backend
#   .\scripts\register-backend-task.ps1 -Root D:\eduhub-staging\backend -RunnerAccount 'NT AUTHORITY\NETWORK SERVICE'
#
# What it does:
#   - creates <Root>\releases, <Root>\config, <Root>\logs
#   - registers task EduHubBackend: java -Dspring.profiles.active=staging -jar current.jar (working dir <Root>,
#     so Spring Boot reads <Root>\config\application.properties), starts at boot, runs as NETWORK SERVICE
#   - lets the runner account read, start and stop the task and write <Root>
#   - lets NETWORK SERVICE read <Root> and write <Root>\logs
# It does not start the task: the first deploy does.
#
# Keep this file ASCII only (Windows PowerShell 5.1 reads BOM-less UTF-8 as the ANSI code page).

param(
    [Parameter(Mandatory = $true)][string]$Root,
    # Account the GitHub Actions runner service runs as (config.cmd --runasservice default)
    [string]$RunnerAccount = 'NT AUTHORITY\NETWORK SERVICE',
    [string]$TaskName = 'EduHubBackend',
    [string]$JavaExe = ''
)

$ErrorActionPreference = 'Stop'

$principal = New-Object Security.Principal.WindowsPrincipal([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host 'Run this script from an Administrator PowerShell.' -ForegroundColor Red
    exit 1
}

if (-not $JavaExe) {
    $cmd = Get-Command java -ErrorAction SilentlyContinue
    if (-not $cmd) {
        Write-Host 'java not found on PATH. Install JDK 21 or pass -JavaExe <path to java.exe>.' -ForegroundColor Red
        exit 1
    }
    $JavaExe = $cmd.Source
}
$javaVersion = (& cmd /c "`"$JavaExe`" -version 2>&1") -join ' '
if ($javaVersion -notmatch 'version "(2[1-9]|[3-9][0-9])') {
    Write-Host "Java 21 or later is required: $javaVersion" -ForegroundColor Red
    exit 1
}

$Root = [IO.Path]::GetFullPath($Root)
foreach ($dir in @($Root, "$Root\releases", "$Root\config", "$Root\logs")) {
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
}

# --- task: run java directly (no cmd wrapper) so Stop-ScheduledTask ends the JVM itself ---
$javaArgs = '-Dspring.profiles.active=staging -Dlogging.file.name=logs\backend.log -jar current.jar'
$action = New-ScheduledTaskAction -Execute $JavaExe -Argument $javaArgs -WorkingDirectory $Root
$trigger = New-ScheduledTaskTrigger -AtStartup
$taskUser = New-ScheduledTaskPrincipal -UserId 'NT AUTHORITY\NETWORK SERVICE' -LogonType ServiceAccount
# ExecutionTimeLimit 0 = no limit; restart the JVM if it exits abnormally
$settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -MultipleInstances IgnoreNew `
    -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -StartWhenAvailable -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Principal $taskUser `
    -Settings $settings -Description 'EduHub backend (staging). Managed by scripts\deploy-backend.ps1.' -Force | Out-Null

# --- let the runner account read/run/stop the task (GR: read, GX: run and end) ---
$runnerSid = (New-Object Security.Principal.NTAccount($RunnerAccount)).Translate([Security.Principal.SecurityIdentifier]).Value
$service = New-Object -ComObject 'Schedule.Service'
$service.Connect()
$task = $service.GetFolder('\').GetTask($TaskName)
$sddl = $task.GetSecurityDescriptor(0xF)
$ace = "(A;;GRGX;;;$runnerSid)"
if ($sddl -notlike "*$ace*") {
    # insert after the DACL header so it lands in the DACL, not the SACL
    $sddl = $sddl -replace '(D:[A-Z]*)', "`$1$ace"
    $task.SetSecurityDescriptor($sddl, 0)
}

# --- folder rights ---
# runner: modify <Root> (swap jars, write config, keep releases)
& icacls $Root /grant "*${runnerSid}:(OI)(CI)M" /T /Q | Out-Null
# task account: read <Root>, write logs (config holds secrets, so no wider access)
& icacls $Root /grant '*S-1-5-20:(OI)(CI)RX' /T /Q | Out-Null
& icacls "$Root\logs" /grant '*S-1-5-20:(OI)(CI)M' /T /Q | Out-Null
# config: remove inherited access (e.g. Users) and keep only Administrators, SYSTEM, runner, task account.
# /grant:r replaces a SID's rights, so when the runner is also the task account (default, both NETWORK SERVICE)
# a later RX entry would overwrite the runner's M and the runner could not write config (D-63). Grant M only then.
$configGrants = @('*S-1-5-32-544:(OI)(CI)F', '*S-1-5-18:(OI)(CI)F', "*${runnerSid}:(OI)(CI)M")
if ($runnerSid -ne 'S-1-5-20') { $configGrants += '*S-1-5-20:(OI)(CI)RX' }
& icacls "$Root\config" /inheritance:r /grant:r @configGrants /Q | Out-Null

Write-Host "Registered task $TaskName"
Write-Host "  java:     $JavaExe"
Write-Host "  root:     $Root"
Write-Host "  runner:   $RunnerAccount ($runnerSid) may start/stop the task and write the root"
Write-Host 'Next: set the staging environment variable BACKEND_ROOT to the root above, then run the deploy workflow.'
