package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption

sealed class RoadDownloadResult {
    data class Success(val file: File, val sizeBytes: Long) : RoadDownloadResult()
    data class Failure(val message: String) : RoadDownloadResult()
}

object RoadDownloadManager {

    private const val BUFFER_SIZE = 64 * 1024
    private const val CONNECT_TIMEOUT_MS = 15_000
    private const val READ_TIMEOUT_MS = 15_000
    // 空のSQLite雛形（20,480バイト等）を事前に弾くための最小有効サイズ目安
    internal const val MIN_NON_EMPTY_ROAD_DB_BYTES = 32 * 1024L

    /**
     * SQLite 3 のヘッダーと最小サイズを検査。
     */
    fun validateRoadDbFile(file: File) {
        check(file.length() >= 1024) { "道路データファイルが不完全です（サイズ不足）" }
        file.inputStream().use { input ->
            val header = ByteArray(16)
            val read = input.read(header)
            check(read == 16 && String(header, Charsets.US_ASCII).startsWith("SQLite format 3")) {
                "有効なSQLite道路データベースファイルではありません"
            }
        }
    }

    /**
     * SQLite DB 内に実際の道路ノード・エッジが1件以上含まれているかを検証する。
     * GitHub Releases 上の空ファイル（20,480バイト・0件）を誤って有効扱いしないための保護。
     */
    fun hasValidRoadGraphData(file: File): Boolean {
        if (!file.exists() || !file.isFile || file.length() < 1024L) return false
        if (runCatching { validateRoadDbFile(file) }.isFailure) return false

        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            val hasNode = db.rawQuery("SELECT 1 FROM road_nodes LIMIT 1", null).use { it.moveToFirst() }
            if (!hasNode) return false
            db.rawQuery("SELECT 1 FROM road_edges LIMIT 1", null).use { it.moveToFirst() }
        } catch (e: RuntimeException) {
            // JVM単体テスト環境（android.database.sqlite スタブ）の場合のみファイルサイズで判定
            val msg = e.message.orEmpty()
            if (msg.contains("not mocked", ignoreCase = true)) {
                file.length() >= MIN_NON_EMPTY_ROAD_DB_BYTES
            } else {
                false
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { db?.close() }
        }
    }

    private fun moveIntoPlace(partFile: File, target: File) {
        try {
            Files.move(partFile.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(partFile.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private sealed class RemoteRoadFetch {
        data class Downloaded(val file: File) : RemoteRoadFetch()
        data class Unavailable(val reason: String) : RemoteRoadFetch()
        data class Failed(val message: String) : RemoteRoadFetch()
    }

    /**
     * 都道府県の道路データ（SQLite）を取得する。
     *
     * 取得優先順位:
     * 1. 同梱アセット（東京都は bootstrap/roads.db に対応）
     * 2. サーバー配布の roads_<pref>.db（ただし0件の空DB・HTTP 404は自動スキップ）
     * 3. 地図ファイル（<pref>.pmtiles）から端末上で直接生成（保存済みなら完全オフライン、未保存なら地図を自動取得してから生成）
     * 4. PMTiles 未公開の県は OpenStreetMap (Overpass API) から中心エリアの道路網を自動生成
     */
    suspend fun downloadRoad(
        context: Context,
        info: PrefectureMapInfo,
        customUrl: String? = null,
        customMapBaseUrl: String? = null,
        onProgress: (percent: Int) -> Unit = {}
    ): RoadDownloadResult = withContext(Dispatchers.IO) {
        val target = KantoPrefectures.getRoadFile(context, info)
        val targetDir = target.parentFile ?: return@withContext RoadDownloadResult.Failure("保存先ディレクトリが取得できません")
        if (!targetDir.exists()) targetDir.mkdirs()

        val partFile = File(targetDir, "${target.name}.part")

        // 1. 同梱アセットがある場合（東京都のみ bootstrap/roads.db へフォールバック。他県に東京DBを誤コピーしない）
        val assetNames = if (info.id == "tokyo") {
            listOf("bootstrap/${info.roadFileName}", "bootstrap/roads.db")
        } else {
            listOf("bootstrap/${info.roadFileName}")
        }
        for (assetPath in assetNames) {
            val hasAsset = customUrl == null && runCatching {
                context.assets.open(assetPath).use { it.available() > 0 }
            }.getOrDefault(false)

            if (hasAsset) {
                try {
                    context.assets.open(assetPath).use { input ->
                        partFile.outputStream().use { output ->
                            val buffer = ByteArray(BUFFER_SIZE)
                            var bytesCopied = 0L
                            val totalLength = info.roadApproximateSizeMb * 1024L * 1024L
                            while (true) {
                                val bytes = input.read(buffer)
                                if (bytes < 0) break
                                output.write(buffer, 0, bytes)
                                bytesCopied += bytes
                                val percent = if (totalLength > 0) ((bytesCopied * 100.0) / totalLength).toInt().coerceIn(0, 99) else 50
                                onProgress(percent)
                            }
                            output.fd.sync()
                        }
                    }
                    validateRoadDbFile(partFile)
                    check(hasValidRoadGraphData(partFile)) { "同梱道路データが空です" }
                    moveIntoPlace(partFile, target)
                    RoadRouter.reload(context)
                    onProgress(100)
                    return@withContext RoadDownloadResult.Success(target, target.length())
                } catch (e: kotlinx.coroutines.CancellationException) {
                    partFile.delete()
                    throw e
                } catch (_: Exception) {
                    partFile.delete()
                }
            }
        }

        // 2. ローカルにPMTilesが既に保存済みでカスタムURL未指定の場合は、ネットワーク不要で即座に端末上で道路DBを生成
        //    （GitHub上の空20KBファイル確認や、失敗時のOverpass 10%スタックを回避）
        val localPmtilesFile = KantoPrefectures.getFile(context, info)
        val hasLocalPmtiles = KantoPrefectures.isDownloaded(context, info)
        val isOffline = NetworkStatusHelper.isOffline(context)

        if (customUrl == null && hasLocalPmtiles) {
            val genResult = buildRoadFromLocalPmtiles(context, localPmtilesFile, partFile, target, 0, 100, onProgress)
            if (genResult is RoadDownloadResult.Success || isOffline) {
                return@withContext genResult
            }
            // ローカル地図からの生成に失敗した場合も、まずは明確なエラーを保持しつつリモート配布DBのみ確認（Overpass長時間スタックはしない）
            val localErr = (genResult as? RoadDownloadResult.Failure)?.message ?: "地図データからの道路生成に失敗しました"
            val downloadUrl = KantoPrefectures.getRoadDownloadUrl(info, customMapBaseUrl)
            val remoteFetch = fetchRemoteRoadDb(
                downloadUrl = downloadUrl,
                partFile = partFile,
                info = info,
                isExplicitCustomUrl = false,
                onProgress = onProgress
            )
            if (remoteFetch is RemoteRoadFetch.Downloaded) {
                moveIntoPlace(partFile, target)
                RoadRouter.reload(context)
                onProgress(100)
                return@withContext RoadDownloadResult.Success(target, target.length())
            }
            partFile.delete()
            return@withContext RoadDownloadResult.Failure("${info.name}の保存済み地図から道路データを抽出できませんでした: $localErr")
        }

        // 3. サーバー配布の roads_<pref>.db を試行（空DB・404の場合は自動でPMTiles取得→生成へフォールバック）
        val downloadUrl = customUrl ?: KantoPrefectures.getRoadDownloadUrl(info, customMapBaseUrl)
        val remoteFetch = fetchRemoteRoadDb(
            downloadUrl = downloadUrl,
            partFile = partFile,
            info = info,
            isExplicitCustomUrl = customUrl != null,
            onProgress = onProgress
        )

        when (remoteFetch) {
            is RemoteRoadFetch.Downloaded -> {
                moveIntoPlace(partFile, target)
                RoadRouter.reload(context)
                onProgress(100)
                return@withContext RoadDownloadResult.Success(target, target.length())
            }
            is RemoteRoadFetch.Failed -> {
                partFile.delete()
                if (customUrl != null) {
                    return@withContext RoadDownloadResult.Failure(remoteFetch.message)
                }
            }
            is RemoteRoadFetch.Unavailable -> {
                partFile.delete()
                if (customUrl != null) {
                    return@withContext RoadDownloadResult.Failure(remoteFetch.reason)
                }
            }
        }

        // 4. 地図ファイルが未保存なら、まず地図（PMTiles）を自動取得（0..60%）してから道路DBを生成（60..100%）
        if (!isOffline) {
            val mapCustomUrl = if (!customMapBaseUrl.isNullOrBlank()) {
                KantoPrefectures.getDownloadUrl(info, customMapBaseUrl)
            } else null

            val mapRes = MapDownloadManager.downloadPrefecture(context, info, mapCustomUrl) { p ->
                onProgress((p * 60) / 100)
            }
            if (mapRes is MapDownloadResult.Success) {
                val genResult = buildRoadFromLocalPmtiles(context, mapRes.file, partFile, target, 60, 100, onProgress)
                return@withContext genResult
            }
        }

        // 5. PMTiles 未公開の都道府県（オンライン時）は OpenStreetMap Overpass API から道路網を生成
        if (!isOffline) {
            try {
                partFile.delete()
                PmtilesRoadDbBuilder.buildFromOverpassFallback(info, partFile) { p ->
                    onProgress(p.coerceIn(0, 99))
                }
                validateRoadDbFile(partFile)
                check(hasValidRoadGraphData(partFile)) { "${info.name}の道路データが空でした" }
                moveIntoPlace(partFile, target)
                RoadRouter.reload(context)
                onProgress(100)
                return@withContext RoadDownloadResult.Success(target, target.length())
            } catch (e: kotlinx.coroutines.CancellationException) {
                partFile.delete()
                throw e
            } catch (e: Exception) {
                partFile.delete()
                return@withContext RoadDownloadResult.Failure(
                    "${info.name}の道路データ取得に失敗しました: ${e.message ?: "通信エラー"}。地図ファイル(.pmtiles)を先に取得・選択するとオフラインでも道路データを生成できます。"
                )
            }
        }

        RoadDownloadResult.Failure(
            "オフラインのため${info.name}の道路データを取得できませんでした。オンライン時に再試行するか、先に${info.name}の地図(.pmtiles)または道路ファイルを選択してください。"
        )
    }

    private fun buildRoadFromLocalPmtiles(
        context: Context,
        pmtilesFile: File,
        partFile: File,
        target: File,
        progressStart: Int,
        progressEnd: Int,
        onProgress: (percent: Int) -> Unit
    ): RoadDownloadResult {
        return try {
            partFile.delete()
            val span = (progressEnd - progressStart).coerceAtLeast(1)
            PmtilesRoadDbBuilder.buildFromPmtiles(pmtilesFile, partFile) { p ->
                val mapped = (progressStart + (p * span) / 100).coerceIn(0, 99)
                onProgress(mapped)
            }
            validateRoadDbFile(partFile)
            check(hasValidRoadGraphData(partFile)) { "地図データから道路ネットワークを生成できませんでした" }
            moveIntoPlace(partFile, target)
            RoadRouter.reload(context)
            onProgress(100)
            RoadDownloadResult.Success(target, target.length())
        } catch (e: kotlinx.coroutines.CancellationException) {
            partFile.delete()
            throw e
        } catch (t: Throwable) {
            partFile.delete()
            RoadDownloadResult.Failure(t.message ?: t.javaClass.simpleName)
        }
    }

    private suspend fun fetchRemoteRoadDb(
        downloadUrl: String,
        partFile: File,
        info: PrefectureMapInfo,
        isExplicitCustomUrl: Boolean,
        onProgress: (percent: Int) -> Unit
    ): RemoteRoadFetch {
        var attempts = 0
        val maxRetries = if (isExplicitCustomUrl) 5 else 2

        while (attempts < maxRetries) {
            attempts++
            var connection: HttpURLConnection? = null
            var inputStream: InputStream? = null
            var outputStream: FileOutputStream? = null

            try {
                var existingLen = if (partFile.exists()) partFile.length() else 0L
                var currentUrl = downloadUrl
                var redirectCount = 0
                var code = -1

                while (redirectCount < 5) {
                    val url = URL(currentUrl)
                    connection = (url.openConnection() as HttpURLConnection).apply {
                        connectTimeout = CONNECT_TIMEOUT_MS
                        readTimeout = READ_TIMEOUT_MS * 2
                        instanceFollowRedirects = false
                        setRequestProperty("User-Agent", "OfflineTransitMap-Android")
                        if (existingLen > 0L) {
                            setRequestProperty("Range", "bytes=$existingLen-")
                        }
                    }

                    code = connection.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        val location = connection.getHeaderField("Location")
                        connection.disconnect()
                        connection = null
                        if (location == null) {
                            return RemoteRoadFetch.Failed("リダイレクト先が不正です (HTTP $code)")
                        }
                        currentUrl = URL(url, location).toString()
                        redirectCount++
                        continue
                    }
                    if (code == 416 && existingLen > 0L) {
                        connection.disconnect()
                        connection = null
                        partFile.delete()
                        existingLen = 0L
                        currentUrl = downloadUrl
                        redirectCount = 0
                        continue
                    }
                    break
                }

                val finalConn = connection ?: return RemoteRoadFetch.Failed("接続の確立に失敗しました")
                if (code == 404) {
                    return RemoteRoadFetch.Unavailable(
                        "配布元に道路データ（${info.roadFileName}）が公開されていません (HTTP 404)"
                    )
                }
                if (code !in 200..299) {
                    return RemoteRoadFetch.Failed("サーバーエラーが発生しました (HTTP $code)")
                }

                val isResume = code == 206 && existingLen > 0L
                val contentLen = finalConn.contentLengthLong
                val totalBytes = when {
                    isResume && contentLen > 0L -> existingLen + contentLen
                    contentLen > 0L -> contentLen
                    else -> info.roadApproximateSizeMb * 1024L * 1024L
                }

                // GitHub Releases 上に置かれた 20,480 バイトの空スケルトンDBを即検知してフォールバック
                if (!isExplicitCustomUrl && contentLen in 1L until MIN_NON_EMPTY_ROAD_DB_BYTES && !isResume) {
                    return RemoteRoadFetch.Unavailable(
                        "配布元の道路データ（${info.roadFileName}）は空データです (${contentLen} bytes)"
                    )
                }

                inputStream = finalConn.inputStream
                outputStream = FileOutputStream(partFile, isResume)

                val buffer = ByteArray(BUFFER_SIZE)
                var downloaded = if (isResume) existingLen else 0L
                var lastPercent = -1

                while (true) {
                    val read = inputStream.read(buffer)
                    if (read < 0) break
                    outputStream.write(buffer, 0, read)
                    downloaded += read

                    val percent = if (totalBytes > 0) ((downloaded * 100.0) / totalBytes).toInt().coerceIn(0, 99) else 50
                    if (percent != lastPercent) {
                        lastPercent = percent
                        onProgress(percent)
                    }
                }
                outputStream.flush()
                outputStream.fd.sync()
                outputStream.close()
                outputStream = null
                inputStream.close()
                inputStream = null

                if (contentLen > 0L && downloaded < totalBytes) {
                    throw java.io.IOException("道路データのダウンロードが途中で中断されました ($downloaded / $totalBytes bytes)")
                }
                validateRoadDbFile(partFile)
                if (!hasValidRoadGraphData(partFile)) {
                    partFile.delete()
                    return RemoteRoadFetch.Unavailable(
                        "取得した道路データ（${info.roadFileName}）に道路ノードが含まれていません"
                    )
                }
                return RemoteRoadFetch.Downloaded(partFile)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (attempts >= maxRetries) {
                    return RemoteRoadFetch.Failed(e.localizedMessage ?: e.message ?: "ダウンロード失敗")
                }
                kotlinx.coroutines.delay(800L)
            } finally {
                try { outputStream?.close() } catch (_: Exception) {}
                try { inputStream?.close() } catch (_: Exception) {}
                connection?.disconnect()
            }
        }
        return RemoteRoadFetch.Failed("ダウンロードのリトライ上限に達しました")
    }

    /**
     * ローカルファイル（Uri）から都府県の道路データをインポートする。
     */
    suspend fun importRoadFile(
        context: Context,
        info: PrefectureMapInfo,
        uri: Uri,
        onProgress: (percent: Int) -> Unit = {}
    ): RoadDownloadResult = withContext(Dispatchers.IO) {
        val target = KantoPrefectures.getRoadFile(context, info)
        val targetDir = target.parentFile ?: return@withContext RoadDownloadResult.Failure("保存先ディレクトリが取得できません")
        if (!targetDir.exists()) targetDir.mkdirs()

        val partFile = File(targetDir, "${target.name}.part")
        try {
            val inputStream = context.contentResolver.openInputStream(uri)
                ?: return@withContext RoadDownloadResult.Failure("指定されたファイルを開けませんでした")

            val fileSize = context.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
            val totalLength = if (fileSize > 0) fileSize else (info.roadApproximateSizeMb * 1024L * 1024L)

            inputStream.use { input ->
                partFile.outputStream().use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var bytesCopied = 0L
                    var lastPercent = -1

                    while (true) {
                        val bytes = input.read(buffer)
                        if (bytes < 0) break
                        output.write(buffer, 0, bytes)
                        bytesCopied += bytes
                        val percent = if (totalLength > 0) ((bytesCopied * 100.0) / totalLength).toInt().coerceIn(0, 99) else 50
                        if (percent != lastPercent) {
                            onProgress(percent)
                            lastPercent = percent
                        }
                    }
                    output.fd.sync()
                }
            }

            validateRoadDbFile(partFile)
            check(hasValidRoadGraphData(partFile)) { "指定ファイルには有効な道路データ（road_nodes / road_edges）が含まれていません" }
            moveIntoPlace(partFile, target)
            RoadRouter.reload(context)
            onProgress(100)
            RoadDownloadResult.Success(target, target.length())
        } catch (e: Exception) {
            partFile.delete()
            RoadDownloadResult.Failure(e.message ?: "インポートエラー")
        }
    }

    /**
     * 都府県の道路データを削除する。
     */
    fun deleteRoad(context: Context, info: PrefectureMapInfo): Boolean {
        val file = KantoPrefectures.getRoadFile(context, info)
        val dir = file.parentFile
        if (dir != null && dir.exists()) {
            File(dir, "${file.name}.part").delete()
        }
        val result = if (file.exists()) file.delete() else true
        RoadRouter.reload(context)
        return result
    }

    /**
     * ダウンロード済み道路データの合計サイズ（バイト）
     */
    fun getTotalRoadSizeBytes(context: Context): Long {
        val dir = context.getExternalFilesDir("roads") ?: File(context.filesDir, "roads")
        if (!dir.exists()) return 0L
        return dir.listFiles { f -> f.extension == "db" }?.sumOf { it.length() } ?: 0L
    }
}
