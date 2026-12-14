# Build, V1-sign, and install native Android 4.0.4 (API 15) 'X1C App' APK on HTC Explorer A310e
param(
    [string]$Device = "192.168.1.120:5555",
    [switch]$BuildOnly
)

$ErrorActionPreference = "Continue"
$AppDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$ProjDir = Split-Path -Parent $AppDir
$VenvPy = Join-Path $ProjDir ".venv\Scripts\python.exe"
if (-not (Test-Path $VenvPy)) { $VenvPy = "python" }

$AndroidRoot = if ($env:ANDROID_HOME) { Split-Path -Parent $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android" }
$JdkBin = "$AndroidRoot\jdk-17\bin"
$SdkDir = "$AndroidRoot\Sdk"
$AndroidJar = "$SdkDir\platforms\android-15\android.jar"
$BuildTools = "$SdkDir\build-tools\34.0.0"
$Adb = "$SdkDir\platform-tools\adb.exe"

$Java = "$JdkBin\java.exe"
$Javac = "$JdkBin\javac.exe"
$Jar = "$JdkBin\jar.exe"
$Keytool = "$JdkBin\keytool.exe"
$Aapt2 = "$BuildTools\aapt2.exe"
$D8Jar = "$BuildTools\lib\d8.jar"
$Dexdump = "$BuildTools\dexdump.exe"
$Zipalign = "$BuildTools\zipalign.exe"
$Apksigner = "$BuildTools\apksigner.bat"

$LibsDir = Join-Path $AppDir "libs"
New-Item -ItemType Directory -Force -Path $LibsDir | Out-Null
foreach ($bcArtifact in @("bcprov-jdk15on", "bcutil-jdk15on", "bctls-jdk15on")) {
    $jarPath = Join-Path $LibsDir "$bcArtifact-1.70.jar"
    if (-not (Test-Path $jarPath)) {
        Write-Output "Downloading $bcArtifact-1.70.jar from Maven Central..."
        Invoke-WebRequest -Uri "https://repo1.maven.org/maven2/org/bouncycastle/$bcArtifact/1.70/$bcArtifact-1.70.jar" -OutFile $jarPath
    }
}
$BuildDir = Join-Path $AppDir "build"
$GenDir = Join-Path $BuildDir "gen"
$ObjDir = Join-Path $BuildDir "obj"
$ResFlatDir = Join-Path $BuildDir "res_flat"
$DexDir = Join-Path $BuildDir "dex"
$Keystore = Join-Path $AppDir "x1c_app.keystore"

$env:JAVA_HOME = "$AndroidRoot\jdk-17"
$env:PATH = "$JdkBin;$env:PATH"

Write-Output "=== 1. GENERATE DISTINCT NATIVE APP ICONS ==="
& $VenvPy (Join-Path $AppDir "generate_app_icon.py")

Write-Output "=== 2. CLEAN & COMPILE RESOURCES (aapt2) ==="
Remove-Item $BuildDir -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force -Path $GenDir, $ObjDir, $ResFlatDir, $DexDir | Out-Null

& $Aapt2 compile --dir (Join-Path $AppDir "res") -o "$ResFlatDir\res.zip"
& $Aapt2 link `
    -I $AndroidJar `
    --manifest (Join-Path $AppDir "AndroidManifest.xml") `
    --min-sdk-version 15 `
    --target-sdk-version 15 `
    --java $GenDir `
    -o "$BuildDir\unsigned.apk" `
    "$ResFlatDir\res.zip"

Write-Output "=== 3. COMPILE JAVA SOURCES (API 15 / Java 8 bytecode) ==="
$javaFiles = Get-ChildItem -Path (Join-Path $AppDir "src"), $GenDir -Filter "*.java" -Recurse | Select-Object -ExpandProperty FullName
$bcCp = "$LibsDir\bcprov-jdk15on-1.70.jar;$LibsDir\bcutil-jdk15on-1.70.jar;$LibsDir\bctls-jdk15on-1.70.jar"
$argFile = "$BuildDir\sources.txt"
($javaFiles | ForEach-Object { "`"$($_ -replace '\\', '/')`"" }) | Out-File -Encoding ascii $argFile

& $Javac -source 1.8 -target 1.8 -encoding UTF-8 `
    -bootclasspath $AndroidJar `
    -classpath $bcCp `
    -d $ObjDir `
    "@$argFile"
if ($LASTEXITCODE -ne 0) { throw "javac failed ($LASTEXITCODE)" }

& $Jar cf "$BuildDir\app-raw.jar" -C $ObjDir .

Write-Output "=== 4. R8 SHRINK + RELOCATE (org.bouncycastle.* -> x1c.bc.*) + DEX (min-api 15) ==="
& $Java -Xmx1024m -cp $D8Jar com.android.tools.r8.R8 `
    --release `
    --min-api 15 `
    --lib $AndroidJar `
    --pg-conf (Join-Path $AppDir "proguard-rules.pro") `
    --output $DexDir `
    "$BuildDir\app-raw.jar" `
    "$LibsDir\bctls-jdk15on-1.70.jar" `
    "$LibsDir\bcutil-jdk15on-1.70.jar" `
    "$LibsDir\bcprov-jdk15on-1.70.jar"
if ($LASTEXITCODE -ne 0) { throw "R8 failed ($LASTEXITCODE)" }

# Verify ZERO org/bouncycastle classes remain in DEX (avoids Android 4.0.4 BootClassLoader collision!)
$leakedBc = & $Dexdump -f "$DexDir\classes.dex" | Out-Null; & $Dexdump "$DexDir\classes.dex" | Select-String -Pattern "Class descriptor\s+:\s+'Lorg/bouncycastle/"
if ($leakedBc) {
    throw "ERROR: org/bouncycastle/ classes remained in classes.dex: $($leakedBc | Select-Object -First 5)"
}
Get-ChildItem $DexDir | Select-Object Name, Length | Format-Table -AutoSize
Write-Output "R8 relocation verified clean: 0 Lorg/bouncycastle/ classes in classes.dex!"

Write-Output "=== 6. PACKAGE, ZIPALIGN & V1+V2 SIGN APK ==="
# Add classes.dex to unsigned.apk using Python zipfile (clean, no zip CLI dependency)
@'
import sys, zipfile
apk_path, dex_path = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(apk_path, "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(dex_path, "classes.dex")
'@ | & $VenvPy - "$BuildDir\unsigned.apk" "$DexDir\classes.dex"

& $Zipalign -f -p 4 "$BuildDir\unsigned.apk" "$BuildDir\aligned.apk"

if (-not (Test-Path $Keystore)) {
    & $Keytool -genkeypair -keystore $Keystore -storepass x1cmonitor -keypass x1cmonitor `
        -alias x1capp -keyalg RSA -keysize 2048 -validity 10000 `
        -dname "CN=X1C App, O=Local, C=US" 2>&1 | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "keytool failed ($LASTEXITCODE)" }
}

$FinalApk = Join-Path $AppDir "x1c-app-release.apk"
& $Apksigner sign `
    --ks $Keystore --ks-pass pass:x1cmonitor --key-pass pass:x1cmonitor --ks-key-alias x1capp `
    --v1-signing-enabled true --v2-signing-enabled true `
    --out $FinalApk "$BuildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed ($LASTEXITCODE)" }

& $Apksigner verify --verbose $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed ($LASTEXITCODE)" }
$apkInfo = Get-Item $FinalApk
Write-Output "BUILT APK: $($apkInfo.FullName) ($([math]::Round($apkInfo.Length/1024, 1)) KB)"

if ($BuildOnly) { exit 0 }

Write-Output "=== 7. INSTALL ON HTC EXPLORER A310E ($Device) ==="
if ($Device -match ":") {
    $connOut = (& $Adb connect $Device 2>&1) -join " "
    Write-Output $connOut
    if ($connOut -notmatch "connected to") {
        throw "Failed to connect to ADB device $Device"
    }
    Start-Sleep -Seconds 1
}
& $Adb -s $Device install -r $FinalApk 2>&1 | Out-Host
if ($LASTEXITCODE -ne 0) {
    & $Adb disconnect $Device 2>&1 | Out-Null
    Start-Sleep -Seconds 1
    & $Adb connect $Device 2>&1 | Out-Host
    Start-Sleep -Seconds 1
    & $Adb -s $Device install -r $FinalApk 2>&1 | Out-Host
    if ($LASTEXITCODE -ne 0) { throw "adb install failed ($LASTEXITCODE)" }
}

Write-Output "=== 8. PLACE DISTINCT 'X1C App' ICON AT (2,3) ALONGSIDE BROWSER SHORTCUT ==="
$localDb = Join-Path $BuildDir "_launcher.db"
& $Adb -s $Device shell "su -c 'am force-stop com.cyanogenmod.trebuchet; cp /data/data/com.cyanogenmod.trebuchet/databases/launcher.db /data/local/tmp/launcher.db && chmod 644 /data/local/tmp/launcher.db'" 2>&1 | Out-Host
& $Adb -s $Device pull /data/local/tmp/launcher.db $localDb 2>&1 | Out-Host
& $VenvPy (Join-Path $AppDir "add_native_shortcut.py") $localDb
& $Adb -s $Device push $localDb /data/local/tmp/launcher_patched.db 2>&1 | Out-Host
& $Adb -s $Device shell "su -c 'am force-stop com.cyanogenmod.trebuchet; cp /data/local/tmp/launcher_patched.db /data/data/com.cyanogenmod.trebuchet/databases/launcher.db && rm -f /data/data/com.cyanogenmod.trebuchet/databases/launcher.db-journal && busybox chown 10017:10017 /data/data/com.cyanogenmod.trebuchet/databases/launcher.db && chmod 660 /data/data/com.cyanogenmod.trebuchet/databases/launcher.db'" 2>&1 | Out-Host

Write-Output "=== 9. LAUNCH NATIVE 'X1C App' ==="
& $Adb -s $Device logcat -c
& $Adb -s $Device shell "am start -n com.bambu.x1cmonitor/.MainActivity" 2>&1 | Out-Host
