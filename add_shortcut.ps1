# Create or update the 'X1C Monitor' home screen shortcut on HTC Explorer A310e (CM9 Trebuchet)
param(
    [string]$Device = "192.168.1.120:5555",
    [string]$AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$VenvPy = Join-Path $ScriptDir ".venv\Scripts\python.exe"
$LocalDb = Join-Path $ScriptDir "_launcher.db"

if (-not (Test-Path $AdbPath)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $AdbPath = $cmd.Source }
    else { throw "adb.exe not found at $AdbPath" }
}

if ($Device -match ":") {
    & $AdbPath connect $Device 2>&1 | Out-Host
}

# Backup & pull launcher.db
& $AdbPath -s $Device shell "su -c 'cp -n /data/data/com.cyanogenmod.trebuchet/databases/launcher.db /data/data/com.cyanogenmod.trebuchet/databases/launcher.db.bak 2>/dev/null || true; am force-stop com.cyanogenmod.trebuchet; cp /data/data/com.cyanogenmod.trebuchet/databases/launcher.db /data/local/tmp/launcher.db && chmod 644 /data/local/tmp/launcher.db'" 2>&1 | Out-Host
& $AdbPath -s $Device pull /data/local/tmp/launcher.db $LocalDb 2>&1 | Out-Host

# Generate 48x48 icon & insert shortcut into launcher.db
& $VenvPy (Join-Path $ScriptDir "make_icon_and_patch_db.py") $LocalDb

# Push back with exact Trebuchet ownership (10017:10017) and reload launcher
& $AdbPath -s $Device push $LocalDb /data/local/tmp/launcher_patched.db 2>&1 | Out-Host
& $AdbPath -s $Device shell "su -c 'am force-stop com.cyanogenmod.trebuchet; cp /data/local/tmp/launcher_patched.db /data/data/com.cyanogenmod.trebuchet/databases/launcher.db && rm -f /data/data/com.cyanogenmod.trebuchet/databases/launcher.db-journal && busybox chown 10017:10017 /data/data/com.cyanogenmod.trebuchet/databases/launcher.db && chmod 660 /data/data/com.cyanogenmod.trebuchet/databases/launcher.db'" 2>&1 | Out-Host

Remove-Item $LocalDb -Force -ErrorAction SilentlyContinue

# Return to main home screen so Trebuchet reloads the new shortcut
& $AdbPath -s $Device shell input keyevent 3 2>&1 | Out-Host
Start-Sleep -Seconds 2
& $AdbPath -s $Device shell input keyevent 3 2>&1 | Out-Host
Write-Output "Done: 'X1C Monitor' shortcut installed on HTC A310e main home screen."
