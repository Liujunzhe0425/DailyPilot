[CmdletBinding()]
param(
    [string]$Serial,
    [string]$AdbPath = 'adb'
)

$ErrorActionPreference = 'Stop'
$component = 'com.local.dailyautomation/org.autojs.autojs.core.accessibility.AccessibilityServiceUsher'
$deviceArgs = @()
if ($Serial) { $deviceArgs = @('-s', $Serial) }

function Invoke-Device([string[]]$Arguments) {
    $result = & $AdbPath @deviceArgs shell @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed: $($Arguments[0])" }
    return ($result -join "`n").Trim()
}

$userId = Invoke-Device @('am','get-current-user')
if ($userId -notmatch '^\d+$') { throw 'Unable to identify the active Android user.' }
$installed = Invoke-Device @('pm','path','--user',$userId,'com.local.dailyautomation')
if ($installed -notmatch '^package:') { throw 'DailyPilot is not installed for the active user.' }
function Get-Enabled {
    $value = Invoke-Device @('settings','--user',$userId,'get','secure','enabled_accessibility_services')
    if ($value -and $value -ne 'null') { $value.Split(':') | Where-Object { $_ } }
}
function Test-Running {
    $details = Invoke-Device @('dumpsys','activity','services',$component)
    return $details -match ("(?s)ServiceRecord\{[^}]* u" + $userId + " " + [regex]::Escape($component) + "[^}]*\}.*?app=ProcessRecord\{[^}]*:com\.local\.dailyautomation/")
}
if ($component -in @(Get-Enabled) -and (Test-Running)) { Write-Output 'DailyPilot accessibility is already running.'; return }

# Opening the dashboard clears the stopped state after a manufacturer force-stop.
Invoke-Device @('am','start','--user',$userId,'-n','com.local.dailyautomation/.ui.DashboardActivity') | Out-Null
if ($component -in @(Get-Enabled)) {
    Start-Sleep -Seconds 2
    if (Test-Running) { Write-Output 'DailyPilot accessibility is running.'; return }
    # Rebind only this service if the OS lists it as enabled but disconnected.
    $others = @(Get-Enabled | Where-Object { $_ -ne $component })
    if ($others.Count) {
        Invoke-Device @('settings','--user',$userId,'put','secure','enabled_accessibility_services',($others -join ':')) | Out-Null
    } else {
        Invoke-Device @('settings','--user',$userId,'delete','secure','enabled_accessibility_services') | Out-Null
    }
    Start-Sleep -Milliseconds 500
}
$enabled = @(Get-Enabled)
if ($component -notin $enabled) {
    Invoke-Device @('settings','--user',$userId,'put','secure','enabled_accessibility_services',(($enabled + $component) -join ':')) | Out-Null
}
foreach ($attempt in 1..10) {
    Start-Sleep -Milliseconds 500
    if ($component -in @(Get-Enabled) -and (Test-Running)) { Write-Output 'DailyPilot accessibility is running.'; return }
}
throw 'DailyPilot did not bind. Check USB debugging authorization and the system accessibility settings.'
