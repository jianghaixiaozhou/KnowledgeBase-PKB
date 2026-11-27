param(
    [string]$UpdateWebDavUrl = "",
    [string]$Username = "",
    [string]$Changelog = "日迹 v3.6.2：修复荣耀运动健康常驻步数栏把目标步数误记为今日步数，以及卡片出现纯数字和重复原通知的问题。",
    [string]$ConfigPath = (Join-Path $env:LOCALAPPDATA "WeixinDigestState\config-v2.json"),
    [switch]$SkipBuild
)

$ErrorActionPreference = "Stop"
$androidDir = $PSScriptRoot
$projectRoot = Split-Path -Parent $androidDir
$apkPath = Join-Path $androidDir "output\日迹.apk"

if (-not $SkipBuild) {
    & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $androidDir "build.ps1") -Output $apkPath -Changelog $Changelog
    if ($LASTEXITCODE -ne 0) { throw "APK build failed." }
}
if (-not (Test-Path -LiteralPath $apkPath)) {
    throw "APK not found: $apkPath"
}

[xml]$manifestXml = Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $androidDir "app\src\main\AndroidManifest.xml")
$nsAndroid = "http://schemas.android.com/apk/res/android"
$versionCode = [int]$manifestXml.manifest.GetAttribute("versionCode", $nsAndroid)
$versionName = [string]$manifestXml.manifest.GetAttribute("versionName", $nsAndroid)
$sha256 = (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash.ToLowerInvariant()

$savedUrl = ""
$savedUser = ""
$savedPass = ""
if (Test-Path -LiteralPath $ConfigPath) {
    try {
        $cfg = Get-Content -Raw -Encoding UTF8 -LiteralPath $ConfigPath | ConvertFrom-Json
        if ($cfg.update -and $cfg.update.webdav_url) { $savedUrl = [string]$cfg.update.webdav_url }
        elseif ($cfg.webdav -and $cfg.webdav.url) {
            $u = [uri]([string]$cfg.webdav.url)
            $savedUrl = "https://$($u.Authority)/dav/日迹更新/"
        }
        if ($cfg.webdav -and $cfg.webdav.username) { $savedUser = [string]$cfg.webdav.username }
        if ($cfg.webdav -and $cfg.webdav.password) { $savedPass = [string]$cfg.webdav.password }
    } catch {
    }
}

if (-not $UpdateWebDavUrl) {
    $promptUrl = if ($savedUrl) { "请输入更新 WebDAV 目录地址（回车默认：$savedUrl）" } else { "请输入更新 WebDAV 目录地址（例如 https://dav.jianguoyun.com/dav/日迹更新/）" }
    $inUrl = Read-Host $promptUrl
    $UpdateWebDavUrl = if ([string]::IsNullOrWhiteSpace($inUrl)) { $savedUrl } else { $inUrl.Trim() }
}
if ([string]::IsNullOrWhiteSpace($UpdateWebDavUrl)) {
    throw "UpdateWebDavUrl 不能为空。"
}

if (-not $Username) {
    $promptUser = if ($savedUser) { "请输入 WebDAV 账号（回车沿用 $savedUser）" } else { "请输入 WebDAV 账号" }
    $inUser = Read-Host $promptUser
    $Username = if ([string]::IsNullOrWhiteSpace($inUser)) { $savedUser } else { $inUser.Trim() }
}
if ([string]::IsNullOrWhiteSpace($Username)) {
    throw "Username 不能为空。"
}

$plainPwd = $savedPass
if (-not $plainPwd) {
    $secPwd = Read-Host "请输入坚果云第三方应用密码" -AsSecureString
    $cred = [pscredential]::new("webdav", $secPwd)
    $plainPwd = $cred.GetNetworkCredential().Password
}
if ([string]::IsNullOrEmpty($plainPwd)) {
    throw "Password 不能为空。"
}

$venvPy = Join-Path $projectRoot ".venv\Scripts\python.exe"
$python = if (Test-Path -LiteralPath $venvPy) { $venvPy } else { "python" }
$remoteApkName = "riji-v$versionName.apk"

$pyScript = @'
import json, sys, urllib.parse
from pathlib import Path

project_root, dav_url, username, apk_path, remote_apk_name, vcode, vname, sha256, changelog = sys.argv[1:10]
sys.path.insert(0, project_root)
from notification_pc import service

password = sys.stdin.readline().rstrip("\r\n")
norm_url = service.normalize_webdav_url(dav_url)
service._ensure_webdav_collection(norm_url, username, password)

apk_bytes = Path(apk_path).read_bytes()
apk_target = urllib.parse.urljoin(norm_url, urllib.parse.quote(remote_apk_name))
st1, _, _ = service._webdav_request(
    apk_target, "PUT", username, password, data=apk_bytes,
    headers={"Content-Type": "application/vnd.android.package-archive"}, timeout=120
)
if not (200 <= st1 < 300):
    raise RuntimeError(f"Upload APK failed: HTTP {st1}")

latest = {
    "versionCode": int(vcode),
    "versionName": vname,
    "apkFile": remote_apk_name,
    "sha256": sha256,
    "changelog": changelog,
}
latest_bytes = (json.dumps(latest, ensure_ascii=False, indent=2) + "\n").encode("utf-8")
latest_target = urllib.parse.urljoin(norm_url, "latest.json")
st2, _, _ = service._webdav_request(
    latest_target, "PUT", username, password, data=latest_bytes,
    headers={"Content-Type": "application/json; charset=utf-8"}, timeout=30
)
if not (200 <= st2 < 300):
    raise RuntimeError(f"Upload latest.json failed: HTTP {st2}")

print(f"PUBLISHED:{norm_url} -> {remote_apk_name} (v{vname} Build {vcode})")
'@

$tmpPy = Join-Path ([IO.Path]::GetTempPath()) ("zb-pub-" + [guid]::NewGuid().ToString("N") + ".py")
try {
    [IO.File]::WriteAllText($tmpPy, $pyScript, [Text.UTF8Encoding]::new($false))
    "$plainPwd`n" | & $python $tmpPy $projectRoot $UpdateWebDavUrl $Username $apkPath $remoteApkName $versionCode $versionName $sha256 $Changelog
    if ($LASTEXITCODE -ne 0) { throw "WebDAV publish failed." }
} finally {
    $plainPwd = $null
    Remove-Item -LiteralPath $tmpPy -Force -ErrorAction SilentlyContinue
}
