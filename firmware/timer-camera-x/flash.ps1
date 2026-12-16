param(
    [string]$Port = "",
    [switch]$BuildOnly,
    [switch]$Monitor
)

$ErrorActionPreference = 'Stop'
Set-Location -LiteralPath $PSScriptRoot

function Find-Pio {
    $cmd = Get-Command pio -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    $userScripts = Join-Path $env:APPDATA 'Python\Python313\Scripts\pio.exe'
    if (Test-Path -LiteralPath $userScripts) { return $userScripts }
    $pioHome = Join-Path $env:USERPROFILE '.platformio\penv\Scripts\pio.exe'
    if (Test-Path -LiteralPath $pioHome) { return $pioHome }
    return $null
}

$pio = Find-Pio
if (-not $pio) {
    Write-Host "PlatformIO CLI not found. Installing via python -m pip install --user platformio ..."
    python -m pip install --user --upgrade platformio
    if ($LASTEXITCODE -ne 0) { throw "Failed to install PlatformIO via pip." }
    $pio = Find-Pio
    if (-not $pio) {
        $pio = (python -c "import sysconfig, os; print(os.path.join(sysconfig.get_path('scripts'), 'pio.exe'))").Trim()
    }
}

Write-Host "Using PlatformIO: $pio"

if ($BuildOnly) {
    & $pio run
    if ($LASTEXITCODE -ne 0) { throw "Firmware build failed." }
    Write-Host "Build succeeded!"
    exit 0
}

$args = @('run', '-t', 'upload')
if ($Port) {
    $args += @('--upload-port', $Port)
}

Write-Host "Compiling & flashing M5Stack Timer Camera X..."
& $pio @args
if ($LASTEXITCODE -ne 0) { throw "Upload failed. Check USB data cable and CH9102/CP2104 driver." }

Write-Host "Flash complete! Connect your phone to Wi-Fi 'ArkMind-Cam-Setup' (http://192.168.4.1) to configure."

if ($Monitor) {
    $monArgs = @('device', 'monitor', '-b', '115200')
    if ($Port) { $monArgs += @('-p', $Port) }
    & $pio @monArgs
}
