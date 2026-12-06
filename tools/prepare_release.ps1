<#
.SYNOPSIS
  OfflineTransitMap のリリース準備（versionCode 自動+1、versionName 更新、単体テスト、APKビルド、リネーム出力）を1コマンドで実行する。

.EXAMPLE
  .\tools\prepare_release.ps1 1.2.2
#>
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string]$VersionName,
    [switch]$SkipTests
)

$ErrorActionPreference = "Stop"

$cleanVersion = $VersionName.Trim().TrimStart("v", "V")
if ($cleanVersion -notmatch '^\d+\.\d+(\.\d+)?$') {
    Write-Error "バージョン番号は 1.2 や 1.2.1 のような数字形式で指定してください: $VersionName"
    exit 1
}

$repoRoot = Split-Path -Parent $PSScriptRoot
$gradlePath = Join-Path $repoRoot "app\build.gradle.kts"
$content = Get-Content -LiteralPath $gradlePath -Raw -Encoding UTF8

$vcMatch = [regex]::Match($content, 'versionCode\s*=\s*(\d+)')
if (-not $vcMatch.Success) {
    Write-Error "app/build.gradle.kts から versionCode を読み取れませんでした。"
    exit 1
}

$oldCode = [int]$vcMatch.Groups[1].Value
$newCode = $oldCode + 1

$updated = [regex]::Replace($content, 'versionCode\s*=\s*\d+', "versionCode = $newCode", 1)
$updated = [regex]::Replace($updated, 'versionName\s*=\s*"[^"]+"', "versionName = `"$cleanVersion`"", 1)
Set-Content -LiteralPath $gradlePath -Value $updated -Encoding UTF8 -NoNewline

Write-Host "app/build.gradle.kts を更新しました: versionCode $oldCode -> $newCode, versionName -> $cleanVersion" -ForegroundColor Cyan

Push-Location $repoRoot
try {
    $gradleTasks = if ($SkipTests) { @("assembleDebug", "--console=plain") } else { @("testDebugUnitTest", "assembleDebug", "--console=plain") }
    & .\gradlew.bat @gradleTasks
    if ($LASTEXITCODE -ne 0) {
        Write-Error "Gradle ビルドに失敗しました (exit $LASTEXITCODE)"
        exit $LASTEXITCODE
    }

    $srcApk = Join-Path $repoRoot "app\build\outputs\apk\debug\app-debug.apk"
    $destApk = Join-Path $repoRoot ("app\build\outputs\apk\debug\OfflineTransitMap-v{0}.apk" -f $cleanVersion)
    Copy-Item -LiteralPath $srcApk -Destination $destApk -Force

    $sizeMb = (Get-Item -LiteralPath $destApk).Length / 1MB
    Write-Host ""
    Write-Host ("リリース用APKの生成が完了しました: {0} ({1:N1} MB)" -f $destApk, $sizeMb) -ForegroundColor Green
    Write-Host "次のステップ:" -ForegroundColor Yellow
    Write-Host "  1. GitHub Releases でタグ v$cleanVersion を作成し、上記APKを添付（Latest Release ON）"
    Write-Host "  2. git add -A && git commit -m `"Release v$cleanVersion`" && git push origin master"
}
finally {
    Pop-Location
}
