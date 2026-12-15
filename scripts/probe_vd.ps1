<#
.SYNOPSIS
Trigger Phase 0 VirtualDisplay probe on Pixel 8 and print FFDECOR logcat output.
Use -RestartSystemUI to restart SystemUI first, or -LaunchPkg <pkg> to run the launch round-trip test.
#>
param(
    [switch]$RestartSystemUI,
    [string]$LaunchPkg = ""
)

$adb = (Get-Command adb -ErrorAction SilentlyContinue | Select-Object -ExpandProperty Source)
if (-not $adb -and $env:ANDROID_HOME) {
    $adb = Join-Path $env:ANDROID_HOME "platform-tools\adb.exe"
}
if (-not $adb) { throw "adb not found on PATH or ANDROID_HOME" }

if ($RestartSystemUI) {
    Write-Host "=== Clearing logcat and restarting com.android.systemui ==="
    & $adb logcat -c
    & $adb shell "su -c 'pkill -f com.android.systemui'"
    Start-Sleep -Seconds 5
} elseif ($LaunchPkg -ne "") {
    Write-Host "=== Running VD launch round-trip test for $LaunchPkg ==="
    & $adb logcat -c
    & $adb shell "am broadcast -a com.wb.ffdecor.DUMP --es vd_test $LaunchPkg"
    Start-Sleep -Seconds 4
} else {
    Write-Host "=== Triggering FFDECOR DUMP broadcast ==="
    & $adb logcat -c
    & $adb shell "am broadcast -a com.wb.ffdecor.DUMP"
    Start-Sleep -Seconds 2
}

Write-Host "`n=== FFDECOR Logcat ==="
& $adb logcat -d -v time -s FFDECOR:* FFDECOR_SYS:*
