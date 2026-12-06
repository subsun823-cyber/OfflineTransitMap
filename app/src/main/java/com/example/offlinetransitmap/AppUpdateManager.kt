package com.example.offlinetransitmap

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

data class GitHubReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val apkUrl: String,
    val apkFileName: String,
    val apkSize: Long,
    val isNewerThanCurrent: Boolean
)

sealed class AppUpdateCheckResult {
    data class UpdateAvailable(val info: GitHubReleaseInfo) : AppUpdateCheckResult()
    data class UpToDate(val currentVersion: String, val latestVersion: String) : AppUpdateCheckResult()
    data class Error(val message: String) : AppUpdateCheckResult()
}

sealed class AppDownloadResult {
    data class Success(val apkFile: File, val reusedCache: Boolean = false) : AppDownloadResult()
    data class Failure(val message: String) : AppDownloadResult()
}

enum class ApkInstallLaunchResult {
    INSTALLER_LAUNCHED,
    PERMISSION_SETTINGS_OPENED
}

data class DownloadProgressSnapshot(
    val phase: String,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val percent: Int = -1, // -1 = 不定（接続中・準備中）
    val speedBytesPerSec: Double = 0.0,
    val etaSeconds: Long? = null
)

object AppUpdateManager {
    private const val GITHUB_REPO_OWNER = "subsun823-cyber"
    private const val GITHUB_REPO_NAME = "OfflineTransitMap"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases/latest"
    const val RELEASES_LIST_API_URL = "https://api.github.com/repos/$GITHUB_REPO_OWNER/$GITHUB_REPO_NAME/releases?per_page=15"

    /**
     * 現在インストールされているアプリのバージョン名を取得
     */
    fun getCurrentVersionName(context: Context): String {
        return try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "1.2"
        } catch (_: Exception) {
            "1.2"
        }
    }

    /**
     * Android 8.0+ で「不明なアプリのインストール」権限が許可済みか確認する。
     */
    fun canRequestPackageInstalls(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    /**
     * GitHub Releases API を取得して最新リリース情報をチェックする。
     * - `/releases/latest` に `.apk` が含まれていれば 1 回の通信で完了。
     * - 時刻表データ用リリース（`transit-data-latest` 等）が Latest になっていて `.apk` が無い場合や
     *   404 の場合は、自動的に `/releases?per_page=15` から「APK添付済みの最新正式リリース」を探索する。
     */
    suspend fun checkUpdate(context: Context, customApiUrl: String? = null): AppUpdateCheckResult = withContext(Dispatchers.IO) {
        val currentVersion = getCurrentVersionName(context)
        val targetUrl = customApiUrl?.trim()?.takeIf { it.isNotBlank() } ?: LATEST_RELEASE_API_URL
        try {
            val primaryResp = fetchGitHubJson(targetUrl)
            var bestRelease: GitHubReleaseInfo? = null

            if (primaryResp.first in 200..299 && primaryResp.second.isNotBlank()) {
                bestRelease = selectBestApkReleaseFromJson(primaryResp.second, currentVersion)
            }

            // Latest に APK が無い（データ用リリースが Latest 等）場合はリリース一覧へ自動フォールバック
            if (bestRelease == null && customApiUrl.isNullOrBlank()) {
                val listResp = fetchGitHubJson(RELEASES_LIST_API_URL)
                if (listResp.first in 200..299 && listResp.second.isNotBlank()) {
                    bestRelease = selectBestApkReleaseFromJson(listResp.second, currentVersion)
                } else if (primaryResp.first !in 200..299) {
                    return@withContext AppUpdateCheckResult.Error("サーバーから応答コード ${primaryResp.first} を受信しました。")
                }
            } else if (primaryResp.first !in 200..299) {
                return@withContext AppUpdateCheckResult.Error("サーバーから応答コード ${primaryResp.first} を受信しました。")
            }

            val info = bestRelease
                ?: return@withContext AppUpdateCheckResult.Error("APKファイルを含むリリースが見つかりませんでした。")

            if (info.isNewerThanCurrent) {
                AppUpdateCheckResult.UpdateAvailable(info)
            } else {
                AppUpdateCheckResult.UpToDate(currentVersion, info.versionName)
            }
        } catch (e: Exception) {
            AppUpdateCheckResult.Error("更新確認に失敗しました: ${e.localizedMessage ?: e.message}")
        }
    }

    private fun fetchGitHubJson(urlStr: String): Pair<Int, String> {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                setRequestProperty("Accept", "application/vnd.github.v3+json")
                setRequestProperty("User-Agent", "OfflineTransitMap-AndroidApp")
            }
            val code = connection.responseCode
            val body = if (code in 200..299) {
                connection.inputStream.bufferedReader().use { it.readText() }
            } else {
                runCatching { connection.errorStream?.close() }
                ""
            }
            Pair(code, body)
        } finally {
            connection?.disconnect()
        }
    }

    // =========================================================================
    // Pure-Kotlin JSON パーサー＆APK付き最新リリース選定（JVM単体テスト対応）
    // =========================================================================

    private class MiniJsonParser(private val s: String) {
        private var i = 0
        private val n = s.length

        fun parse(): Any? {
            skipWs()
            if (i >= n) return null
            return parseValue()
        }

        private fun skipWs() {
            while (i < n && s[i] <= ' ') i++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (i >= n) return null
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            i++
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < n && s[i] == '}') { i++; return map }
            while (i < n) {
                skipWs()
                if (i >= n || s[i] != '"') break
                val key = parseString()
                skipWs()
                if (i < n && s[i] == ':') i++
                map[key] = parseValue()
                skipWs()
                if (i < n && s[i] == ',') {
                    i++
                } else {
                    if (i < n && s[i] == '}') i++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            i++
            val list = ArrayList<Any?>()
            skipWs()
            if (i < n && s[i] == ']') { i++; return list }
            while (i < n) {
                list.add(parseValue())
                skipWs()
                if (i < n && s[i] == ',') {
                    i++
                } else {
                    if (i < n && s[i] == ']') i++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            i++
            val sb = StringBuilder()
            while (i < n) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < n) {
                    when (val esc = s[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 <= n) {
                                s.substring(i, i + 4).toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                i += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = i
            while (i < n) {
                val c = s[i]
                if (c in '0'..'9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++ else break
            }
            val token = s.substring(start, i)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: 0L
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractReleaseFromObject(obj: Map<String, Any?>, currentVersion: String): GitHubReleaseInfo? {
        if ((obj["draft"] as? Boolean) == true) return null
        if ((obj["prerelease"] as? Boolean) == true) return null

        val tagName = (obj["tag_name"] as? String)?.trim().orEmpty()
        if (tagName.isEmpty()) return null
        val releaseTitle = (obj["name"] as? String)?.trim().orEmpty().ifBlank { tagName }
        val releaseNotes = (obj["body"] as? String).orEmpty()

        val assets = obj["assets"] as? List<*> ?: return null
        var apkUrl: String? = null
        var apkFileName = "OfflineTransitMap-latest.apk"
        var apkSize = 0L

        for (rawAsset in assets) {
            val asset = rawAsset as? Map<String, Any?> ?: continue
            val name = (asset["name"] as? String)?.trim().orEmpty()
            val url = (asset["browser_download_url"] as? String)?.trim().orEmpty()
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                apkUrl = url
                apkFileName = name
                apkSize = (asset["size"] as? Number)?.toLong() ?: 0L
                break
            }
        }
        if (apkUrl.isNullOrBlank()) return null

        val cleanTagName = tagName.removePrefix("v").removePrefix("V")
        return GitHubReleaseInfo(
            tagName = tagName,
            versionName = cleanTagName,
            releaseTitle = releaseTitle,
            releaseNotes = releaseNotes,
            apkUrl = apkUrl,
            apkFileName = apkFileName,
            apkSize = apkSize,
            isNewerThanCurrent = isVersionNewer(currentVersion, cleanTagName)
        )
    }

    /**
     * GitHub API の単一リリースJSON（`{...}`）またはリリース一覧JSON（`[...]`）から、
     * ドラフト・プレリリース・APK未添付リリースを除外した最新バージョンの APK リリースを返す。
     */
    @Suppress("UNCHECKED_CAST")
    internal fun selectBestApkReleaseFromJson(jsonText: String, currentVersion: String): GitHubReleaseInfo? {
        if (jsonText.isBlank()) return null
        val parsed = runCatching { MiniJsonParser(jsonText).parse() }.getOrNull() ?: return null
        return when (parsed) {
            is Map<*, *> -> extractReleaseFromObject(parsed as Map<String, Any?>, currentVersion)
            is List<*> -> {
                var best: GitHubReleaseInfo? = null
                for (item in parsed) {
                    val obj = item as? Map<String, Any?> ?: continue
                    val candidate = extractReleaseFromObject(obj, currentVersion) ?: continue
                    if (best == null || isVersionNewer(best.versionName, candidate.versionName)) {
                        best = candidate
                    }
                }
                best
            }
            else -> null
        }
    }

    /**
     * バージョン番号比較（例: 1.2 > 1.1, 1.10 > 1.2, 1.2.1 > 1.2）
     */
    fun isVersionNewer(current: String, latest: String): Boolean {
        try {
            fun parseParts(v: String): List<Int> =
                v.trim().removePrefix("v").removePrefix("V")
                    .split(".")
                    .mapNotNull { seg -> seg.takeWhile { it.isDigit() }.toIntOrNull() }

            val currParts = parseParts(current)
            val latestParts = parseParts(latest)
            if (currParts.isEmpty() || latestParts.isEmpty()) return current != latest

            val maxLen = maxOf(currParts.size, latestParts.size)
            for (i in 0 until maxLen) {
                val c = currParts.getOrElse(i) { 0 }
                val l = latestParts.getOrElse(i) { 0 }
                if (l > c) return true
                if (l < c) return false
            }
            return false
        } catch (_: Exception) {
            return current != latest
        }
    }

    /**
     * キャッシュ済みのAPKファイルが破損なくサイズ・ZIPヘッダ整合しているかを検証する純粋関数。
     */
    internal fun isValidCachedApkFile(file: File, expectedSize: Long): Boolean {
        if (!file.isFile || file.length() < 1024L) return false
        if (expectedSize > 0L && file.length() != expectedSize) return false
        return runCatching {
            val header = ByteArray(4)
            val read = file.inputStream().use { it.read(header) }
            read == 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
        }.getOrDefault(false)
    }

    /**
     * 指定リリースに対応するダウンロード済み有効APKキャッシュがあれば返す。
     */
    fun findCachedValidApk(context: Context, info: GitHubReleaseInfo): File? {
        val cacheDir = context.externalCacheDir ?: context.cacheDir
        val updatesDir = File(cacheDir, "updates")
        val safeApkName = File(info.apkFileName).name.ifBlank { "update.apk" }
        val candidate = File(updatesDir, safeApkName)
        return if (isValidCachedApkFile(candidate, info.apkSize)) candidate else null
    }

    /**
     * ダウンロード進捗を人間が読みやすい MB 表記へ整形する。
     */
    internal fun formatDownloadProgressMb(downloadedBytes: Long, totalBytes: Long, percent: Int): String {
        val dlMb = downloadedBytes / (1024.0 * 1024.0)
        return if (totalBytes > 0L) {
            val totMb = totalBytes / (1024.0 * 1024.0)
            String.format(Locale.US, "%.1f MB / %.1f MB (%d%%)", dlMb, totMb, percent.coerceIn(0, 100))
        } else {
            String.format(Locale.US, "%.1f MB ダウンロード済み", dlMb)
        }
    }

    /**
     * 経過時間と転送量からダウンロード速度 (bytes/sec) と残り推定秒数 (ETA) を算出する純粋関数。
     */
    internal fun computeSpeedAndEta(
        downloadedBytes: Long,
        totalBytes: Long,
        elapsedMs: Long
    ): Pair<Double, Long?> {
        if (downloadedBytes <= 0L || elapsedMs < 350L) return Pair(0.0, null)
        val speedBps = downloadedBytes * 1000.0 / elapsedMs.toDouble()
        val etaSec = if (totalBytes > downloadedBytes && speedBps >= 1024.0) {
            ((totalBytes - downloadedBytes) / speedBps).toLong().coerceAtLeast(1L)
        } else null
        return Pair(speedBps, etaSec)
    }

    /**
     * 速度と残り時間を読みやすい日本語表記（例: "8.4 MB/s · 残り約 1分05秒"）へ整形する。
     */
    internal fun formatSpeedAndEta(speedBytesPerSec: Double, etaSeconds: Long?): String {
        if (speedBytesPerSec < 1024.0) return ""
        val speedStr = if (speedBytesPerSec >= 1024.0 * 1024.0) {
            String.format(Locale.US, "%.1f MB/s", speedBytesPerSec / (1024.0 * 1024.0))
        } else {
            String.format(Locale.US, "%.0f KB/s", speedBytesPerSec / 1024.0)
        }
        val etaStr = when {
            etaSeconds == null || etaSeconds <= 0L -> ""
            etaSeconds < 60L -> " · 残り約 ${etaSeconds}秒"
            else -> {
                val m = etaSeconds / 60L
                val s = etaSeconds % 60L
                String.format(Locale.US, " · 残り約 %d分%02d秒", m, s)
            }
        }
        return "$speedStr$etaStr"
    }

    /**
     * APKをダウンロードする（すでに完全なキャッシュが存在する場合は再ダウンロードせず即再利用）。
     */
    suspend fun downloadApk(
        context: Context,
        info: GitHubReleaseInfo,
        onProgress: (percent: Int) -> Unit,
        onProgressDetail: ((downloadedBytes: Long, totalBytes: Long, percent: Int) -> Unit)? = null,
        onSnapshot: ((DownloadProgressSnapshot) -> Unit)? = null
    ): AppDownloadResult = withContext(Dispatchers.IO) {
        // 既存キャッシュがサイズ・APKマジックバイト共に完全なら 0 バイトで即再利用
        findCachedValidApk(context, info)?.let { cached ->
            val sz = cached.length()
            onProgress(100)
            onProgressDetail?.invoke(sz, sz, 100)
            onSnapshot?.invoke(
                DownloadProgressSnapshot(
                    phase = "キャッシュ済みAPKを検証完了",
                    downloadedBytes = sz,
                    totalBytes = sz,
                    percent = 100
                )
            )
            return@withContext AppDownloadResult.Success(cached, reusedCache = true)
        }

        onSnapshot?.invoke(
            DownloadProgressSnapshot(
                phase = "GitHub サーバーへ接続中…",
                downloadedBytes = 0L,
                totalBytes = info.apkSize,
                percent = -1
            )
        )

        val cacheDir = context.externalCacheDir ?: context.cacheDir
        val updatesDir = File(cacheDir, "updates")
        if (!updatesDir.exists()) updatesDir.mkdirs()

        val safeApkName = File(info.apkFileName).name.ifBlank { "update.apk" }
        val destFile = File(updatesDir, safeApkName)
        val tempFile = File(updatesDir, "$safeApkName.tmp")
        if (tempFile.exists()) tempFile.delete()

        var connection: HttpURLConnection? = null
        var inputStream: InputStream? = null
        var outputStream: FileOutputStream? = null

        try {
            var downloadUrl = info.apkUrl
            var redirectCount = 0
            var code = -1

            // GitHub Releases はリダイレクト（S3など）されるため手動追跡
            while (redirectCount < 5) {
                val url = URL(downloadUrl)
                connection = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 15000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "OfflineTransitMap-AndroidApp")
                }

                code = connection.responseCode
                if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP || code == 303 || code == 307 || code == 308) {
                    val location = connection.getHeaderField("Location")
                    connection.disconnect()
                    connection = null
                    if (location == null) {
                        return@withContext AppDownloadResult.Failure("リダイレクト先URLが取得できませんでした。")
                    }
                    downloadUrl = URL(url, location).toString()
                    redirectCount++
                    onSnapshot?.invoke(
                        DownloadProgressSnapshot(
                            phase = "配布サーバーへ接続中…",
                            downloadedBytes = 0L,
                            totalBytes = info.apkSize,
                            percent = -1
                        )
                    )
                    continue
                }
                break
            }

            val finalConn = connection ?: return@withContext AppDownloadResult.Failure("接続の初期化に失敗しました。")
            if (code !in 200..299) {
                return@withContext AppDownloadResult.Failure("ダウンロードサーバーの応答コード: $code")
            }

            val totalBytes = finalConn.contentLengthLong.let { if (it > 0) it else info.apkSize }
            inputStream = finalConn.inputStream
            outputStream = FileOutputStream(tempFile)

            val buffer = ByteArray(32 * 1024)
            var downloadedBytes = 0L
            var lastReportedPercent = -1
            var lastReportedAtMs = 0L
            val startedAtMs = System.currentTimeMillis()

            onSnapshot?.invoke(
                DownloadProgressSnapshot(
                    phase = "APKをダウンロード中",
                    downloadedBytes = 0L,
                    totalBytes = totalBytes,
                    percent = 0
                )
            )

            while (true) {
                val read = inputStream.read(buffer)
                if (read == -1) break
                outputStream.write(buffer, 0, read)
                downloadedBytes += read

                val nowMs = System.currentTimeMillis()
                val percent = if (totalBytes > 0) {
                    ((downloadedBytes * 100) / totalBytes).toInt().coerceIn(0, 99)
                } else 0

                if (percent != lastReportedPercent || (nowMs - lastReportedAtMs) >= 250L) {
                    lastReportedPercent = percent
                    lastReportedAtMs = nowMs
                    val (speedBps, etaSec) = computeSpeedAndEta(downloadedBytes, totalBytes, nowMs - startedAtMs)
                    onProgress(percent)
                    onProgressDetail?.invoke(downloadedBytes, totalBytes, percent)
                    onSnapshot?.invoke(
                        DownloadProgressSnapshot(
                            phase = "APKをダウンロード中",
                            downloadedBytes = downloadedBytes,
                            totalBytes = totalBytes,
                            percent = percent,
                            speedBytesPerSec = speedBps,
                            etaSeconds = etaSec
                        )
                    )
                }
            }
            onSnapshot?.invoke(
                DownloadProgressSnapshot(
                    phase = "APKファイルの整合性を検証中…",
                    downloadedBytes = downloadedBytes,
                    totalBytes = totalBytes,
                    percent = 99
                )
            )
            outputStream.flush()
            outputStream.fd.sync()
            outputStream.close()
            outputStream = null
            inputStream.close()
            inputStream = null

            if (totalBytes > 0 && downloadedBytes < totalBytes) {
                tempFile.delete()
                return@withContext AppDownloadResult.Failure("APKのダウンロードが途中で中断されました ($downloadedBytes / $totalBytes bytes)")
            }
            // APK (ZIP) マジックバイト検証
            if (!isValidCachedApkFile(tempFile, expectedSize = 0L)) {
                tempFile.delete()
                return@withContext AppDownloadResult.Failure("ダウンロードしたファイルが有効なAPKではありません。")
            }

            if (destFile.exists()) destFile.delete()
            if (!tempFile.renameTo(destFile)) {
                return@withContext AppDownloadResult.Failure("ダウンロードファイルの配置に失敗しました。")
            }

            // 古いバージョンのAPKキャッシュを掃除してストレージ圧迫を防止
            runCatching {
                updatesDir.listFiles()?.forEach { f ->
                    if (f.isFile && f.name != destFile.name && (f.name.endsWith(".apk", true) || f.name.endsWith(".tmp", true))) {
                        f.delete()
                    }
                }
            }

            onProgress(100)
            onProgressDetail?.invoke(destFile.length(), destFile.length(), 100)
            onSnapshot?.invoke(
                DownloadProgressSnapshot(
                    phase = "ダウンロード完了",
                    downloadedBytes = destFile.length(),
                    totalBytes = destFile.length(),
                    percent = 100
                )
            )
            AppDownloadResult.Success(destFile, reusedCache = false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            if (tempFile.exists()) tempFile.delete()
            throw e
        } catch (e: Exception) {
            if (tempFile.exists()) tempFile.delete()
            AppDownloadResult.Failure("ダウンロード中にエラーが発生しました: ${e.localizedMessage ?: e.message}")
        } finally {
            try { outputStream?.close() } catch (_: Exception) {}
            try { inputStream?.close() } catch (_: Exception) {}
            connection?.disconnect()
        }
    }

    /**
     * システムのパッケージインストーラーを起動する。
     * 権限未許可の場合は設定画面を開き、`PERMISSION_SETTINGS_OPENED` を返す（画面復帰時に自動再開可能）。
     */
    fun launchApkInstall(context: Context, apkFile: File): ApkInstallLaunchResult {
        if (!apkFile.exists() || !apkFile.isFile) {
            throw IllegalArgumentException("APKファイルが存在しません: ${apkFile.absolutePath}")
        }

        // Android 8.0 (API 26) 以上で不明なアプリのインストール権限があるか確認
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (!context.packageManager.canRequestPackageInstalls()) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                return ApkInstallLaunchResult.PERMISSION_SETTINGS_OPENED
            }
        }

        val apkUri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )

        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(apkUri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        context.startActivity(installIntent)
        return ApkInstallLaunchResult.INSTALLER_LAUNCHED
    }

    /**
     * 既存呼び出し元との互換用ラッパー
     */
    fun installApk(context: Context, apkFile: File) {
        launchApkInstall(context, apkFile)
    }
}
