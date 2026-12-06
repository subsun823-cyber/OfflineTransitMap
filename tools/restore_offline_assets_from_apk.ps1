<#
.SYNOPSIS
  GitHub Releases の配布 APK から、Git管理外の大容量オフラインアセット4ファイルを
  app\src\main\assets\bootstrap\ へ自動復元するスクリプト（Windows PowerShell標準機能のみ使用）。

.EXAMPLE
  .\tools\restore_offline_assets_from_apk.ps1 "$env:USERPROFILE\Downloads\OfflineTransitMap-v1.2.apk"
#>
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$ApkPath
)

$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent $PSScriptRoot
$bootstrapDir = Join-Path $repoRoot "app\src\main\assets\bootstrap"

if (-not (Test-Path -LiteralPath $ApkPath -PathType Leaf)) {
    Write-Error "APKファイルが見つかりません: $ApkPath"
    exit 1
}

if (-not (Test-Path -LiteralPath $bootstrapDir -PathType Container)) {
    New-Item -ItemType Directory -Path $bootstrapDir -Force | Out-Null
}

Add-Type -AssemblyName System.IO.Compression.FileSystem

$targets = @(
    "timetable.db",
    "tokyo.pmtiles",
    "keio-bus.bundle",
    "roads_kanto.db"
)

Write-Host "APKを開いています: $ApkPath" -ForegroundColor Cyan
$zip = [System.IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $ApkPath).Path)
try {
    foreach ($name in $targets) {
        $entryPath = "assets/bootstrap/$name"
        $entry = $zip.GetEntry($entryPath)
        if ($null -eq $entry) {
            Write-Warning "APK内に見つかりませんでした（スキップ）: $entryPath"
            continue
        }
        $destPath = Join-Path $bootstrapDir $name
        Write-Host ("展開中: {0} ({1:N1} MB) ..." -f $name, ($entry.Length / 1MB))
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $destPath, $true)
    }
}
finally {
    $zip.Dispose()
}

# data-files.json とのサイズ整合チェック
$dataFilesJsonPath = Join-Path $bootstrapDir "data-files.json"
if (Test-Path -LiteralPath $dataFilesJsonPath) {
    $meta = Get-Content -LiteralPath $dataFilesJsonPath -Raw -Encoding UTF8 | ConvertFrom-Json
    $allOk = $true
    foreach ($f in $meta.files) {
        $rel = $f.asset -replace "^bootstrap/", ""
        $localPath = Join-Path $bootstrapDir $rel
        if (-not (Test-Path -LiteralPath $localPath)) {
            Write-Warning "必須ファイルが不足しています: $rel"
            $allOk = $false
        } else {
            $actualSize = (Get-Item -LiteralPath $localPath).Length
            if ($actualSize -ne [long]$f.size) {
                Write-Warning ("サイズ不一致: {0} (実測={1}, 期待={2})" -f $rel, $actualSize, $f.size)
                $allOk = $false
            } else {
                Write-Host ("OK: {0} ({1:N1} MB)" -f $rel, ($actualSize / 1MB)) -ForegroundColor Green
            }
        }
    }
    if ($allOk) {
        Write-Host "`nすべてのオフラインアセット復元が完了しました！ '.\gradlew.bat assembleDebug' でビルドできます。" -ForegroundColor Green
    } else {
        Write-Warning "`n一部ファイルに不一致があります。最新のRelease APKを使用しているか確認してください。"
    }
}
