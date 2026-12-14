# Startup script for Bambu Lab X1C MQTT-to-HTTP Bridge (Windows PowerShell)
param(
    [switch]$Background
)

$ErrorActionPreference = "Stop"
$ScriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $ScriptDir

$EnvFile = Join-Path $ScriptDir ".env"
if (Test-Path $EnvFile) {
    Get-Content $EnvFile | ForEach-Object {
        $line = $_.Trim()
        if ($line -and -not $line.StartsWith("#") -and $line.Contains("=")) {
            $parts = $line.Split("=", 2)
            $k = $parts[0].Trim()
            $v = $parts[1].Trim().Trim('"').Trim("'")
            if (-not [Environment]::GetEnvironmentVariable($k)) {
                [Environment]::SetEnvironmentVariable($k, $v, "Process")
            }
        }
    }
}

if (-not $env:X1C_IP)          { $env:X1C_IP = "192.168.1.100" }
if (-not $env:X1C_ACCESS_CODE) { $env:X1C_ACCESS_CODE = "YOUR_ACCESS_CODE" }
if (-not $env:X1C_SERIAL)      { $env:X1C_SERIAL = "00M09XXXXXXXXXX" }
if (-not $env:BRIDGE_PORT)     { $env:BRIDGE_PORT = "8080" }

$VenvPy  = Join-Path $ScriptDir ".venv\Scripts\python.exe"
$VenvPyW = Join-Path $ScriptDir ".venv\Scripts\pythonw.exe"
$Server  = Join-Path $ScriptDir "server.py"

# Stop any existing X1C bridge instance cleanly
Get-CimInstance Win32_Process -Filter "Name='python.exe' OR Name='pythonw.exe'" -ErrorAction SilentlyContinue |
    Where-Object { ($_.CommandLine -match "server:app") -or ($_.CommandLine -match "x1c-htc-dashboard\\server\.py") } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }

Start-Sleep -Milliseconds 300

if ($Background) {
    $proc = Start-Process -FilePath $VenvPyW `
        -ArgumentList "`"$Server`"" `
        -WorkingDirectory $ScriptDir `
        -WindowStyle Hidden `
        -PassThru
    Write-Output "Started X1C bridge headlessly (PID $($proc.Id)) on port $($env:BRIDGE_PORT)"
} else {
    & $VenvPy $Server
}
