param(
    [string]$AndroidJar,
    [string]$BuildTools,
    [string]$Jdk,
    [string]$Output = (Join-Path $PSScriptRoot 'output\日迹.apk'),
    [string]$Changelog = '日迹 v3.6.2：修复荣耀运动健康常驻步数栏把目标步数误记为今日步数，以及卡片出现纯数字和重复原通知的问题。'
)

$ErrorActionPreference = 'Stop'
$sdkCache = Join-Path $env:LOCALAPPDATA 'WeixinDigestBuild'
if (-not $AndroidJar -and $env:ANDROID_HOME) { $AndroidJar = Join-Path $env:ANDROID_HOME 'platforms\android-35\android.jar' }
if (-not $BuildTools -and $env:ANDROID_HOME) { $BuildTools = Join-Path $env:ANDROID_HOME 'build-tools\35.0.0' }
if (-not $AndroidJar) { $AndroidJar = (Get-ChildItem (Join-Path $sdkCache 'platform35') -Recurse -Filter android.jar | Select-Object -First 1).FullName }
if (-not $BuildTools) { $BuildTools = (Get-ChildItem (Join-Path $sdkCache 'tools35') -Recurse -Filter aapt2.exe | Select-Object -First 1).DirectoryName }
if (-not $Jdk) { $Jdk = if ($env:JAVA_HOME21) { $env:JAVA_HOME21 } else { $env:JAVA_HOME } }
if (-not $AndroidJar -or -not (Test-Path -LiteralPath $AndroidJar)) { throw 'Set -AndroidJar to Android SDK platform 35 android.jar.' }
if (-not $BuildTools -or -not (Test-Path -LiteralPath (Join-Path $BuildTools 'apksigner.bat'))) { throw 'Set -BuildTools to Android SDK Build Tools 35.0.0.' }
if (-not $Jdk -or -not (Test-Path -LiteralPath (Join-Path $Jdk 'bin\javac.exe'))) { throw 'Set -Jdk to an installed JDK (17 or later).' }

function Invoke-BuildTool([string]$Program, [string[]]$Arguments) {
    & $Program @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build tool failed ($LASTEXITCODE): $Program" }
}

$tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
$work = Join-Path $tempRoot ('wxnotify-build-' + [guid]::NewGuid().ToString('N'))
$source = Join-Path $PSScriptRoot 'app\src\main'
$classes = Join-Path $work 'classes'
$dexOut = Join-Path $work 'dex'
$unsigned = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$signed = Join-Path $work 'signed.apk'
$javaHomeBefore = $env:JAVA_HOME
$env:JAVA_HOME = $Jdk
$keyDir = Join-Path $env:LOCALAPPDATA 'WeixinDigestSigning'
$keyStore = Join-Path $keyDir 'local-release.p12'
$protectedPassword = Join-Path $keyDir 'password.dpapi'
try {
    $null = New-Item -ItemType Directory -Path $work,$classes,$dexOut -Force
    $javaFiles = @(Get-ChildItem (Join-Path $source 'java') -Filter '*.java' -Recurse | ForEach-Object FullName)
    if ($javaFiles.Count -eq 0) { throw 'No Java sources found.' }
    Invoke-BuildTool (Join-Path $Jdk 'bin\javac.exe') (@('-encoding','UTF-8','-Xlint:-options','-source','8','-target','8','-bootclasspath',$AndroidJar,'-d',$classes) + $javaFiles)
    $classesJar = Join-Path $work 'classes.jar'
    Invoke-BuildTool (Join-Path $Jdk 'bin\jar.exe') @('cf',$classesJar,'-C',$classes,'.')
    Invoke-BuildTool (Join-Path $BuildTools 'd8.bat') @('--min-api','26','--lib',$AndroidJar,'--output',$dexOut,$classesJar)
    $manifestPath = Join-Path $source 'AndroidManifest.xml'
    $linkArgs = @('link','-I',$AndroidJar,'--manifest',$manifestPath,'-o',$unsigned)
    $resDir = Join-Path $source 'res'
    if (Test-Path -LiteralPath $resDir) {
        $resZip = Join-Path $work 'resources.zip'
        Invoke-BuildTool (Join-Path $BuildTools 'aapt2.exe') @('compile','--dir',$resDir,'-o',$resZip)
        $linkArgs += $resZip
    }
    Invoke-BuildTool (Join-Path $BuildTools 'aapt2.exe') $linkArgs
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    Add-Type -AssemblyName System.IO.Compression
    $archive = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
    try {
        foreach ($dex in Get-ChildItem $dexOut -Filter '*.dex') {
            $null = [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,$dex.FullName,$dex.Name,[IO.Compression.CompressionLevel]::Optimal)
        }
    } finally { $archive.Dispose() }
    Invoke-BuildTool (Join-Path $BuildTools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
    $null = New-Item -ItemType Directory -Path $keyDir -Force
    if (-not (Test-Path -LiteralPath $protectedPassword)) {
        if (Test-Path -LiteralPath $keyStore) { throw 'Existing signing keystore is missing its DPAPI password.' }
        $randomBytes = New-Object byte[] 32
        $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
        try { $rng.GetBytes($randomBytes) } finally { $rng.Dispose() }
        $secure = ConvertTo-SecureString ([Convert]::ToBase64String($randomBytes)) -AsPlainText -Force
        $secure | ConvertFrom-SecureString | Set-Content -LiteralPath $protectedPassword -Encoding Ascii
    }
    $pass = Get-Content -Raw -LiteralPath $protectedPassword
    $credential = [pscredential]::new('build',(ConvertTo-SecureString $pass.Trim()))
    $env:WX_DIGEST_KEYSTORE_PASS = $credential.GetNetworkCredential().Password
    if (-not (Test-Path -LiteralPath $keyStore)) {
        Invoke-BuildTool (Join-Path $Jdk 'bin\keytool.exe') @('-genkeypair','-alias','digest','-keystore',$keyStore,'-storetype','PKCS12','-storepass:env','WX_DIGEST_KEYSTORE_PASS','-keyalg','RSA','-keysize','3072','-sigalg','SHA256withRSA','-validity','10000','-dname','CN=Local Notification Digest')
    }
    Invoke-BuildTool (Join-Path $BuildTools 'apksigner.bat') @('sign','--ks',$keyStore,'--ks-key-alias','digest','--ks-pass','env:WX_DIGEST_KEYSTORE_PASS','--v4-signing-enabled','false','--out',$signed,$aligned)
    Invoke-BuildTool (Join-Path $BuildTools 'apksigner.bat') @('verify','--verbose',$signed)
    Invoke-BuildTool (Join-Path $BuildTools 'zipalign.exe') @('-c','4',$signed)
    $fullOutput = [IO.Path]::GetFullPath($Output)
    $outDir = [IO.Path]::GetDirectoryName($fullOutput)
    $null = New-Item -ItemType Directory -Path $outDir -Force
    Copy-Item -LiteralPath $signed -Destination $fullOutput -Force
    $hashInfo = Get-FileHash -LiteralPath $fullOutput -Algorithm SHA256
    $hashInfo

    # Emit latest.json alongside APK for in-app auto-updater
    [xml]$manifestXml = Get-Content -Raw -Encoding UTF8 -LiteralPath $manifestPath
    $nsAndroid = 'http://schemas.android.com/apk/res/android'
    $vCodeStr = $manifestXml.manifest.GetAttribute('versionCode', $nsAndroid)
    $vNameStr = $manifestXml.manifest.GetAttribute('versionName', $nsAndroid)
    $vCode = 1
    if ($vCodeStr) { $vCode = [int]$vCodeStr }
    if (-not $vNameStr) { $vNameStr = '1.0' }
    $latestObj = [ordered]@{
        versionCode = $vCode
        versionName = $vNameStr
        apkFile = [IO.Path]::GetFileName($fullOutput)
        sha256 = $hashInfo.Hash.ToLowerInvariant()
        changelog = $Changelog
    }
    $latestPath = Join-Path $outDir 'latest.json'
    $latestJson = $latestObj | ConvertTo-Json -Depth 4
    [IO.File]::WriteAllText($latestPath, $latestJson + "`n", [Text.UTF8Encoding]::new($false))
    Write-Output "Generated manifest: $latestPath (v$vNameStr Build $vCode)"
} finally {
    Remove-Item Env:WX_DIGEST_KEYSTORE_PASS -ErrorAction SilentlyContinue
    $env:JAVA_HOME = $javaHomeBefore
    $target = [IO.Path]::GetFullPath($work)
    if (([IO.Path]::GetDirectoryName($target) -eq $tempRoot.TrimEnd('\')) -and ([IO.Path]::GetFileName($target) -match '^wxnotify-build-[0-9a-f]{32}$') -and (Test-Path -LiteralPath $target)) {
        Remove-Item -LiteralPath $target -Recurse -Force
    }
}
