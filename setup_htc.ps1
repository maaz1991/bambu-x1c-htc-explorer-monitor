# Configure HTC Explorer A310e (Android 4.0.4 / CM9) via ADB as a dedicated X1C dashboard kiosk
param(
    [string]$Device = "192.168.1.120:5555",
    [string]$BridgeUrl = "http://192.168.1.50:8080",
    [string]$AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Continue"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$OutPng = Join-Path $ScriptDir "verify_ui.png"
$LocalSh = Join-Path $ScriptDir "_kiosk_setup.sh"

if (-not (Test-Path $AdbPath)) {
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { $AdbPath = $cmd.Source }
    else { throw "adb.exe not found at $AdbPath" }
}

Write-Output "=== CONNECTING ADB ($Device) ==="
if ($Device -match ":") {
    & $AdbPath connect $Device 2>&1 | Out-Host
}
& $AdbPath devices -l | Out-Host

$rel = (& $AdbPath -s $Device shell getprop ro.build.version.release).Trim()
$model = (& $AdbPath -s $Device shell getprop ro.product.model).Trim()
$suOut = (& $AdbPath -s $Device shell "su -c id" 2>&1) -join " "
Write-Output "Model: $model | Android: $rel | su: $suOut"

Write-Output "=== CONFIGURING KIOSK SETTINGS ==="
& $AdbPath -s $Device shell svc power stayon true 2>&1 | Out-Host

if ($suOut -match "uid=0") {
    $shContent = @'
#!/system/bin/sh
DB=/data/data/com.android.providers.settings/databases/settings.db

sqlite3 "$DB" "DELETE FROM system WHERE name IN ('stay_on_while_plugged_in','screen_brightness_mode','screen_brightness');"
sqlite3 "$DB" "INSERT INTO system (name, value) VALUES ('stay_on_while_plugged_in', '3');"
sqlite3 "$DB" "INSERT INTO system (name, value) VALUES ('screen_brightness_mode', '0');"
sqlite3 "$DB" "INSERT INTO system (name, value) VALUES ('screen_brightness', '90');"
sqlite3 "$DB" "DELETE FROM secure WHERE name='lockscreen.disabled';"
sqlite3 "$DB" "INSERT INTO secure (name, value) VALUES ('lockscreen.disabled', '1');"

# Apply backlight immediately (~35% = 90/255)
if [ -w /sys/class/leds/lcd-backlight/brightness ]; then
  echo 90 > /sys/class/leds/lcd-backlight/brightness
fi

# Enable Android 4.0.4 stock Browser fullscreen mode for clean 320x480 kiosk display
am force-stop com.android.browser
PREF=/data/data/com.android.browser/shared_prefs/com.android.browser_preferences.xml
if [ -f "$PREF" ]; then
  if ! grep -q 'name="fullscreen"' "$PREF"; then
    sed -i 's|</map>|<boolean name="fullscreen" value="true" />\n<boolean name="enable_javascript" value="true" />\n<string name="homepage">'"$1"'</string>\n</map>|' "$PREF"
  else
    sed -i 's|<boolean name="fullscreen" value="false" />|<boolean name="fullscreen" value="true" />|' "$PREF"
  fi
fi

echo "--- SETTINGS VERIFY ---"
sqlite3 "$DB" "SELECT 'system', name, value FROM system WHERE name IN ('stay_on_while_plugged_in','screen_brightness','screen_brightness_mode');"
sqlite3 "$DB" "SELECT 'secure', name, value FROM secure WHERE name='lockscreen.disabled';"
echo "backlight=$(cat /sys/class/leds/lcd-backlight/brightness)"
'@
    [System.IO.File]::WriteAllText($LocalSh, ($shContent -replace "`r`n", "`n"), (New-Object System.Text.UTF8Encoding($false)))
    & $AdbPath -s $Device push $LocalSh /data/local/tmp/kiosk_setup.sh 2>&1 | Out-Host
    & $AdbPath -s $Device shell "su -c 'sh /data/local/tmp/kiosk_setup.sh $BridgeUrl'" 2>&1 | Out-Host
    Remove-Item $LocalSh -Force -ErrorAction SilentlyContinue
} else {
    Write-Output "Root su not available; using shell-level svc only."
}

# Wake & dismiss lockscreen
& $AdbPath -s $Device shell input keyevent 82 2>&1 | Out-Host
& $AdbPath -s $Device logcat -c 2>&1 | Out-Null

Write-Output "=== LAUNCHING DASHBOARD ($BridgeUrl) ==="
& $AdbPath -s $Device shell am start -a android.intent.action.VIEW -d $BridgeUrl 2>&1 | Out-Host

Start-Sleep -Seconds 6

Write-Output "=== POWER & WINDOW FOCUS ==="
& $AdbPath -s $Device shell "dumpsys power | grep -E 'mPowerState|mStayOnConditions|mScreenBrightness'" | Out-Host
& $AdbPath -s $Device shell "dumpsys window | grep -E 'mCurrentFocus|mShowingLockscreen'" | Out-Host

Write-Output "=== BROWSER / JS LOGCAT ==="
& $AdbPath -s $Device logcat -d | Select-String -Pattern "browser|WebCore|Console|JavaScript|10\.0\.0\.200" | Select-Object -Last 25 | Out-Host

Write-Output "=== CAPTURING SCREENSHOT ==="
& $AdbPath -s $Device shell "su -c 'screencap -p /data/local/tmp/verify_ui.png && chmod 644 /data/local/tmp/verify_ui.png'" 2>&1 | Out-Host
& $AdbPath -s $Device pull /data/local/tmp/verify_ui.png $OutPng 2>&1 | Out-Host
if (Test-Path $OutPng) {
    Get-Item $OutPng | Select-Object FullName, Length, LastWriteTime | Format-Table -AutoSize
}
