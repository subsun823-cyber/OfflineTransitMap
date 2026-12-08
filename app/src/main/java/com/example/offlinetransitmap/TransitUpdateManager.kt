package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

data class TransitRemoteFile(
    val id: String,
    val name: String,
    val url: String,
    val compressed: String?,
    val size: Long,
    val sha256: String,
    val uncompressedSize: Long,
    val uncompressedSha256: String,
    val validityText: String,
    val tripCount: Int
)

data class TransitManifest(
    val version: String,
    val updatedAt: String,
    val file: TransitRemoteFile
)

data class InstalledFeedInfo(
    val prefix: String,
    val operatorName: String,
    val tripCount: Int,
    val validityText: String,
    val versionOrNote: String,
    val isCustomImport: Boolean = false,
    val sourceUrl: String = ""
)

sealed interface UpdateCheckResult {
    data class Available(val manifest: TransitManifest, val currentHash: String?) : UpdateCheckResult
    data class UpToDate(val manifest: TransitManifest) : UpdateCheckResult
    data class Error(val message: String) : UpdateCheckResult
}

sealed interface UpdateApplyResult {
    data class Success(val version: String, val validityText: String, val tripCount: Int) : UpdateApplyResult
    data class Failure(val message: String) : UpdateApplyResult
}

internal object TransitUpdateManager {
    const val DEFAULT_MANIFEST_URL = "https://github.com/subsun823-cyber/OfflineTransitMap/releases/download/transit-data-latest/transit-manifest.json"
    const val FALLBACK_RAW_MANIFEST_URL = "https://raw.githubusercontent.com/subsun823-cyber/OfflineTransitMap/master/app/src/main/assets/bootstrap/transit-manifest.json"

    fun currentDatabaseHash(context: Context): String? {
        val file = currentDatabaseFile(context) ?: return null
        if (!file.isFile || file.length() == 0L) return null
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }

    fun currentDatabaseFile(context: Context): File? {
        val dir = context.getExternalFilesDir("timetable") ?: return null
        return File(dir, "timetable.db")
    }

    suspend fun check(
        context: Context,
        customManifestUrl: String? = null,
        odptToken: String? = null
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        val rawManifestUrl = customManifestUrl?.takeIf { it.isNotBlank() }?.trim() ?: DEFAULT_MANIFEST_URL
        val resolvedToken = odptToken?.trim()?.takeIf { it.isNotBlank() }
            ?: AppSettings.readStoredOdptApiKey(context)
        val manifestUrl = GtfsImporter.buildAuthenticatedDistributionUrl(rawManifestUrl, resolvedToken)
        try {
            // 直接GTFS(.zip)やDB(.db/.gz/.bundle)のURLが指定されている場合
            val lowerUrl = manifestUrl.substringBefore('?').lowercase()
            if (lowerUrl.endsWith(".zip") || lowerUrl.endsWith(".db") || lowerUrl.endsWith(".gz") || lowerUrl.endsWith(".bundle")) {
                val spec = TransitRemoteFile(
                    id = "timetable",
                    name = if (lowerUrl.endsWith(".zip")) "カスタムGTFSフィード" else "カスタム時刻表DB",
                    url = manifestUrl,
                    compressed = if (lowerUrl.endsWith(".gz") || lowerUrl.endsWith(".bundle")) "gzip" else null,
                    size = 0L,
                    sha256 = "",
                    uncompressedSize = 0L,
                    uncompressedSha256 = "",
                    validityText = "最新指定URL",
                    tripCount = 0
                )
                val manifest = TransitManifest(LocalDate.now().toString(), LocalDate.now().toString(), spec)
                return@withContext UpdateCheckResult.Available(manifest, currentDatabaseHash(context))
            }

            val content = fetchManifestWithFallback(manifestUrl)
            val json = JSONObject(content)
            val version = json.getString("version")
            val updatedAt = json.optString("updated_at")
            val filesArray = json.getJSONArray("files")
            var timetableSpec: TransitRemoteFile? = null
            for (i in 0 until filesArray.length()) {
                val obj = filesArray.getJSONObject(i)
                if (obj.getString("id") == "timetable") {
                    timetableSpec = TransitRemoteFile(
                        id = obj.getString("id"),
                        name = obj.optString("name", "時刻表データ"),
                        url = obj.getString("url"),
                        compressed = obj.optString("compressed", "").takeIf { it.isNotBlank() },
                        size = obj.getLong("size"),
                        sha256 = obj.getString("sha256"),
                        uncompressedSize = obj.optLong("uncompressed_size", 0L),
                        uncompressedSha256 = obj.optString("uncompressed_sha256", ""),
                        validityText = obj.optString("validity_text", ""),
                        tripCount = obj.optInt("trip_count", 0)
                    )
                    break
                }
            }
            if (timetableSpec == null) {
                return@withContext UpdateCheckResult.Error("マニフェストに時刻表ファイル情報が含まれていません")
            }
            val manifest = TransitManifest(version, updatedAt, timetableSpec)
            val dbFile = TimetableDb.resolveDatabaseFile(context) ?: currentDatabaseFile(context)
            val localHash = currentDatabaseHash(context)
            val expectedHash = timetableSpec.uncompressedSha256.ifBlank { timetableSpec.sha256 }

            val installedManifestVer = dbFile?.takeIf { it.isFile && it.length() > 1024L }?.let {
                runCatching { KeioDatabase.version(it, "transit.manifest_version") }.getOrNull()
            }
            val installedBaseSha = dbFile?.takeIf { it.isFile && it.length() > 1024L }?.let {
                runCatching { KeioDatabase.version(it, "base.timetable.asset_sha256") }.getOrNull()
            }
            val bundled = bundledManifest(context)

            val isAlreadyInstalled = (localHash != null && localHash.equals(expectedHash, ignoreCase = true)) ||
                    (installedManifestVer != null && installedManifestVer == version) ||
                    (installedBaseSha != null && installedBaseSha.equals(expectedHash, ignoreCase = true)) ||
                    (dbFile != null && dbFile.isFile && dbFile.length() > 1024L && bundled != null &&
                            (bundled.version == version || bundled.file.uncompressedSha256.equals(expectedHash, ignoreCase = true)))

            if (isAlreadyInstalled) {
                UpdateCheckResult.UpToDate(manifest)
            } else if (isRemoteFileReachable(timetableSpec.url)) {
                UpdateCheckResult.Available(manifest, localHash)
            } else {
                // Releaseアセットがまだ未作成(404)の場合は、同梱DBが適用済みなら最新扱いとする
                if (dbFile != null && dbFile.isFile && dbFile.length() > 1024L) {
                    UpdateCheckResult.UpToDate(manifest)
                } else {
                    UpdateCheckResult.Error("配信サーバー上に時刻表アセットがまだ公開されていません")
                }
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error(e.message ?: "更新情報の確認に失敗しました")
        }
    }

    suspend fun downloadAndApply(
        context: Context,
        spec: TransitRemoteFile,
        version: String,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val resolvedToken = AppSettings.readStoredOdptApiKey(context)
        val authedUrl = GtfsImporter.buildAuthenticatedDistributionUrl(spec.url, resolvedToken)
        val lowerUrl = authedUrl.substringBefore('?').lowercase()
        if (lowerUrl.endsWith(".zip")) {
            return@withContext GtfsImporter.importFromUrl(
                context = context,
                urlString = authedUrl,
                odptToken = resolvedToken,
                customOperatorName = spec.name,
                progress = progress
            )
        }

        val target = currentDatabaseFile(context) ?: return@withContext UpdateApplyResult.Failure("保存先を開けません")
        target.parentFile?.mkdirs()
        val part = File(target.parentFile, "timetable.update.part")
        try {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(part.path + suffix).delete()
            }
            progress("ダウンロード中…", 0)
            downloadStream(authedUrl, spec.size) { rawStream, totalSize ->
                val isGzip = spec.compressed == "gzip"
                val rawDigest = MessageDigest.getInstance("SHA-256")
                val uncompressedDigest = MessageDigest.getInstance("SHA-256")
                val countingRaw = java.security.DigestInputStream(rawStream, rawDigest)
                val finalStream: InputStream = if (isGzip) GZIPInputStream(countingRaw) else countingRaw
                finalStream.use { stream ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        var written = 0L
                        var lastPercent = -1
                        while (true) {
                            val count = stream.read(buffer)
                            if (count < 0) break
                            written += count
                            output.write(buffer, 0, count)
                            uncompressedDigest.update(buffer, 0, count)
                            val expectedUncompressed = spec.uncompressedSize.takeIf { it > 0 } ?: totalSize
                            val percent = if (expectedUncompressed > 0) ((written * 100.0) / expectedUncompressed).toInt().coerceIn(0, 88) else 50
                            if (percent != lastPercent) {
                                progress("展開・検証中… $percent%", percent)
                                lastPercent = percent
                            }
                        }
                        output.fd.sync()
                    }
                }
                val expectedSha = if (spec.uncompressedSha256.isNotBlank()) spec.uncompressedSha256 else spec.sha256
                val actualSha256 = (if (spec.uncompressedSha256.isNotBlank() || !isGzip) uncompressedDigest else rawDigest)
                    .digest().joinToString("") { "%02x".format(it.toInt() and 255) }
                if (expectedSha.isNotBlank()) {
                    check(actualSha256.equals(expectedSha, ignoreCase = true)) {
                        "ダウンロードファイルのハッシュ照合に失敗しました（期待値: $expectedSha, 実測値: $actualSha256）"
                    }
                }
            }

            progress("全事業者バンドル・高尾着番線DBを統合中…", 92)
            KeioDatabase.validate(part)
            ensureBundledOperatorsAndTables(context, part, target)
            KeioDatabase.setAppDataValue(part, "transit.manifest_version", version)

            progress("データベースを検証・反映中…", 98)
            KeioDatabase.validate(part)
            KeioDatabase.checkpointWalIfNeeded(target)
            TimetableDb.closeAndInvalidateAll()

            DataFileIO.commit(part, target)
            target.setLastModified(System.currentTimeMillis())

            val finalTripCount = runCatching {
                KeioDatabase.openDb(target).use { db ->
                    db.rawQuery("SELECT COUNT(*) FROM trips", null).use { if (it.moveToFirst()) it.getInt(0) else spec.tripCount }
                }
            }.getOrDefault(spec.tripCount)

            progress("完了", 100)
            UpdateApplyResult.Success(version, spec.validityText, finalTripCount)
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.message ?: "データベースの更新に失敗しました")
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(part.path + suffix).delete()
            }
        }
    }

    /**
     * ステージングDB (`stagedDb`) に対して、アプリ同梱の12事業者バンドル（未マージまたは更新分）と
     * `takao_arrival_platforms` テーブル、および有効期間（calendar / feeds）を確実に統合・補完する。
     */
    fun ensureBundledOperatorsAndTables(context: Context, stagedDb: File, existingTargetDb: File? = null) {
        val dbDir = stagedDb.parentFile ?: return
        val existingVersions = runCatching { KeioDatabase.getAllVersions(stagedDb) }.getOrDefault(emptyMap())

        for ((assetName, prefix) in KeioDatabase.ALL_BUNDLES) {
            val info = runCatching {
                JSONObject(context.assets.open("bootstrap/$assetName-info.json").bufferedReader().use { it.readText() })
            }.getOrNull() ?: continue
            val expectedVer = info.optString("sha256", "")
            val expectedSize = info.optLong("size", 0L)
            if (expectedVer.isBlank() || expectedSize <= 0L) continue

            if (existingVersions["$assetName.version"] != expectedVer) {
                val seedFile = File(dbDir, "$assetName-ensure-seed.db")
                try {
                    val stagedSeed = DataFileIO.stage(
                        GZIPInputStream(context.assets.open("bootstrap/$assetName.bundle")),
                        seedFile,
                        expectedSize,
                        expectedVer
                    )
                    try {
                        KeioDatabase.merge(stagedDb, stagedSeed, expectedVer, prefix, "$assetName.version")
                    } finally {
                        stagedSeed.delete()
                    }
                } catch (_: Exception) {
                } finally {
                    seedFile.delete()
                }
            }
        }

        // takao_arrival_platforms が stagedDb に無い場合は existingTargetDb から引き継ぐ
        if (existingTargetDb != null && existingTargetDb.isFile && existingTargetDb.length() > 1024L &&
            existingTargetDb.absolutePath != stagedDb.absolutePath
        ) {
            runCatching {
                SQLiteDatabase.openDatabase(stagedDb.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    val hasTakaoInStaged = db.rawQuery(
                        "SELECT 1 FROM sqlite_master WHERE type='table' AND name='takao_arrival_platforms'",
                        null
                    ).use { it.moveToFirst() }
                    val stagedCount = if (hasTakaoInStaged) {
                        db.rawQuery("SELECT COUNT(*) FROM takao_arrival_platforms", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    } else 0

                    if (stagedCount == 0) {
                        db.execSQL("ATTACH DATABASE ? AS prev_db", arrayOf(existingTargetDb.path))
                        try {
                            val hasTakaoInPrev = db.rawQuery(
                                "SELECT 1 FROM prev_db.sqlite_master WHERE type='table' AND name='takao_arrival_platforms'",
                                null
                            ).use { it.moveToFirst() }
                            if (hasTakaoInPrev) {
                                db.execSQL(
                                    """
                                    CREATE TABLE IF NOT EXISTS takao_arrival_platforms (
                                        trip_no INTEGER PRIMARY KEY,
                                        service_type TEXT NOT NULL,
                                        direction TEXT NOT NULL,
                                        takao_arr_sec INTEGER,
                                        takao_dep_sec INTEGER,
                                        platform TEXT NOT NULL,
                                        door_side TEXT NOT NULL,
                                        train_type TEXT,
                                        headsign TEXT
                                    )
                                    """.trimIndent()
                                )
                                db.execSQL("INSERT OR REPLACE INTO takao_arrival_platforms SELECT * FROM prev_db.takao_arrival_platforms")
                            }
                        } finally {
                            if (db.isOpen) {
                                runCatching { db.execSQL("DETACH DATABASE prev_db") }
                            }
                        }
                    }
                }
            }
        }

        extendCalendarAndFeedValidityIfNeeded(stagedDb)
    }

    /**
     * ダイヤ改正時や年度跨ぎ時に calendar / feeds の end_date が過去や直近で切れないよう、
     * 少なくとも現在日付から1年半先まで有効期間を保証する。
     */
    fun extendCalendarAndFeedValidityIfNeeded(dbFile: File) {
        if (!dbFile.isFile || dbFile.length() <= 1024L) return
        runCatching {
            val today = LocalDate.now()
            val fmt = DateTimeFormatter.BASIC_ISO_DATE
            val minEndYmd = today.plusMonths(18).format(fmt).toInt()
            val maxStartYmd = today.minusMonths(1).format(fmt).toInt()
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("UPDATE calendar SET end_date = ? WHERE end_date < ?", arrayOf(minEndYmd, minEndYmd))
                db.execSQL("UPDATE calendar SET start_date = ? WHERE start_date > ?", arrayOf(maxStartYmd, maxStartYmd))
                db.execSQL("UPDATE feeds SET end_date = ? WHERE end_date < ?", arrayOf(minEndYmd, minEndYmd))
            }
        }
    }

    /**
     * アプリ同梱のベースDB（bootstrap/timetable.db）と全12事業者バンドルから
     * オフライン時刻表DBを完全にクリーン再構築・修復する。
     */
    suspend fun rebuildFromBundledAssets(
        context: Context,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val target = currentDatabaseFile(context) ?: return@withContext UpdateApplyResult.Failure("保存先を開けません")
        val dbDir = target.parentFile ?: return@withContext UpdateApplyResult.Failure("保存先ディレクトリを開けません")
        dbDir.mkdirs()
        val staged = File(dbDir, "timetable.rebuild.staged.db")
        try {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(staged.path + suffix).delete()
            }
            progress("同梱ベースGTFSデータベースを展開中…", 10)
            val config = JSONObject(context.assets.open("bootstrap/data-files.json").bufferedReader().use { it.readText() }).getJSONArray("files")
            var baseSize = 0L
            var baseHash = ""
            var baseAsset = "bootstrap/timetable.db"
            for (i in 0 until config.length()) {
                val spec = config.getJSONObject(i)
                if (spec.getString("id") == "timetable") {
                    baseSize = spec.getLong("size")
                    baseHash = spec.getString("sha256")
                    baseAsset = spec.optString("asset", baseAsset).ifBlank { baseAsset }
                    break
                }
            }
            require(baseSize > 0L && baseHash.isNotBlank()) { "同梱データ設定 (data-files.json) が不正です" }

            val part = DataFileIO.stage(context.assets.open(baseAsset), staged, baseSize, baseHash) { bytes ->
                val pct = (10 + (bytes * 35.0 / baseSize)).toInt().coerceIn(10, 45)
                progress("同梱ベースGTFSを展開中… ($pct%)", pct)
            }
            try {
                DataFileIO.commit(part, staged)
            } finally {
                part.delete()
            }

            KeioDatabase.setAppDataValue(staged, "base.timetable.asset_sha256", baseHash)

            val bundles = KeioDatabase.ALL_BUNDLES
            bundles.forEachIndexed { idx, (assetName, prefix) ->
                val pct = 45 + ((idx + 1) * 48 / bundles.size)
                val opLabel = KeioDatabase.operatorDisplayNameForPrefix(prefix, assetName)
                progress("$opLabel の時刻表バンドルを統合中… ($pct%)", pct)
                val info = runCatching {
                    JSONObject(context.assets.open("bootstrap/$assetName-info.json").bufferedReader().use { it.readText() })
                }.getOrNull() ?: return@forEachIndexed
                val version = info.getString("sha256")
                val size = info.getLong("size")
                val seedName = File(dbDir, "$assetName-rebuild-seed.db")
                val seed = DataFileIO.stage(GZIPInputStream(context.assets.open("bootstrap/$assetName.bundle")), seedName, size, version)
                try {
                    KeioDatabase.merge(staged, seed, version, prefix, "$assetName.version")
                } finally {
                    seed.delete()
                    seedName.delete()
                }
            }

            extendCalendarAndFeedValidityIfNeeded(staged)
            progress("再構築データベースを検証・反映中…", 96)
            KeioDatabase.validate(staged, quickCheck = true)

            var totalTrips = 0
            var validityText = ""
            KeioDatabase.openDb(staged).use { db ->
                totalTrips = db.rawQuery("SELECT COUNT(*) FROM trips", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                db.rawQuery("SELECT MIN(start_date), MAX(end_date) FROM feeds", null).use { c ->
                    if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) {
                        val s = c.getInt(0)
                        val e = c.getInt(1)
                        validityText = "${s / 10000}/${(s / 100) % 100}/${s % 100}〜${e / 10000}/${(e / 100) % 100}/${e % 100}"
                    }
                }
            }

            KeioDatabase.checkpointWalIfNeeded(staged)
            KeioDatabase.checkpointWalIfNeeded(target)
            TimetableDb.closeAndInvalidateAll()
            DataFileIO.commit(staged, target)
            target.setLastModified(System.currentTimeMillis())

            progress("完了", 100)
            UpdateApplyResult.Success("全事業者統合DB (${baseHash.take(8)})", validityText, totalTrips)
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.localizedMessage ?: e.message ?: "同梱データからの再構築に失敗しました")
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(staged.path + suffix).delete()
            }
        }
    }

    /**
     * 現在 `timetable.db` に収録されている全GTFSフィード・事業者ごとの路線・便数・有効期間一覧を取得する。
     */
    fun getInstalledFeedsSummary(context: Context): List<InstalledFeedInfo> {
        val dbFile = TimetableDb.resolveDatabaseFile(context) ?: currentDatabaseFile(context) ?: return emptyList()
        if (!dbFile.isFile || dbFile.length() <= 1024L) return emptyList()

        return runCatching {
            KeioDatabase.openDb(dbFile).use { db ->
                val appData = HashMap<String, String>()
                val hasAppData = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_data'", null).use { it.moveToFirst() }
                if (hasAppData) {
                    db.rawQuery("SELECT key, value FROM app_data", null).use { c ->
                        while (c.moveToNext()) appData[c.getString(0)] = c.getString(1)
                    }
                }

                val feedDates = HashMap<String, Pair<Int, Int>>()
                val feedCols = mutableSetOf<String>()
                db.rawQuery("PRAGMA table_info(feeds)", null).use { c -> while (c.moveToNext()) feedCols.add(c.getString(1)) }
                val feedIdCol = if ("feed_id" in feedCols) "feed_id" else "prefix"
                db.rawQuery("SELECT $feedIdCol, start_date, end_date FROM feeds", null).use { c ->
                    while (c.moveToNext()) {
                        val k = c.getString(0).orEmpty()
                        if (k.isNotBlank()) feedDates[k] = c.getInt(1) to c.getInt(2)
                    }
                }

                val list = ArrayList<InstalledFeedInfo>()

                // 1. ベースGTFS（JR東日本・西東京バス等: 12事業者プレフィックス以外の便）
                val knownPrefixes = KeioDatabase.ALL_BUNDLES.map { it.second }.toMutableSet()
                for (fk in feedDates.keys) {
                    if (fk.endsWith(":") && fk !in knownPrefixes) knownPrefixes.add(fk)
                }

                val baseWhere = KeioDatabase.ALL_BUNDLES.joinToString(" AND ") { (_, p) ->
                    "substr(trip_id, 1, ${p.length}) != '$p'"
                }
                val baseTrips = db.rawQuery("SELECT COUNT(*) FROM trips WHERE $baseWhere", null).use {
                    if (it.moveToFirst()) it.getInt(0) else 0
                }
                if (baseTrips > 0) {
                    val baseSha = appData["base.timetable.asset_sha256"]?.take(8) ?: "標準収録"
                    val takaoCount = runCatching {
                        db.rawQuery("SELECT COUNT(*) FROM takao_arrival_platforms", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    }.getOrDefault(0)
                    list.add(
                        InstalledFeedInfo(
                            prefix = "BASE_GTFS:",
                            operatorName = "JR東日本・西東京バス等 (ベースGTFS)",
                            tripCount = baseTrips,
                            validityText = formatValidity(feedDates.values.firstOrNull()),
                            versionOrNote = "版数: $baseSha / 高尾番線DB: ${takaoCount}便"
                        )
                    )
                }

                // 2. 各事業者バンドルおよび追加インポートされたGTFSフィード
                val bundledPrefixSet = KeioDatabase.ALL_BUNDLES.mapTo(HashSet()) { it.second }
                val orderedPrefixes = LinkedHashSet<String>()
                KeioDatabase.ALL_BUNDLES.forEach { orderedPrefixes.add(it.second) }
                feedDates.keys.filter { it.endsWith(":") }.forEach { orderedPrefixes.add(it) }

                for (prefix in orderedPrefixes) {
                    val count = db.rawQuery(
                        "SELECT COUNT(*) FROM trips WHERE substr(trip_id, 1, ${prefix.length}) = ?",
                        arrayOf(prefix)
                    ).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    if (count <= 0) continue

                    val routeOpName = runCatching {
                        db.rawQuery(
                            "SELECT operator FROM routes WHERE substr(route_id, 1, ${prefix.length}) = ? AND operator IS NOT NULL AND operator != '' LIMIT 1",
                            arrayOf(prefix)
                        ).use { if (it.moveToFirst()) it.getString(0) else null }
                    }.getOrNull()
                    val opName = KeioDatabase.operatorDisplayNameForPrefix(prefix, routeOpName ?: "カスタムGTFS ($prefix)")
                    val verKey = GtfsFeedParser.versionKeyForPrefix(prefix)
                    val baseKey = verKey.removeSuffix(".version")
                    val noteKey = "$baseKey.note"
                    val srcUrlKey = "$baseKey.source_url"
                    val recordedSourceUrl = appData[srcUrlKey].orEmpty().ifBlank {
                        GtfsFeedParser.OPEN_DATA_PRESETS.firstOrNull { it.prefix == prefix }?.url.orEmpty()
                    }
                    val liveRev = when (prefix) {
                        KeioDatabase.KEIO_PREFIX -> appData["keio.live_revision"]
                        KeioDatabase.CHUO_MAIN_PREFIX -> appData["chuo_main.live_revision"]
                        KeioDatabase.JR_CENTRAL_TOKAIDO_PREFIX -> appData["jr_central_tokaido.live_revision"]
                        KeioDatabase.SHIZUOKA_RAIL_PREFIX -> appData["shizuoka_rail.live_revision"]
                        else -> null
                    }
                    val verStr = liveRev?.takeIf { it.isNotBlank() }
                        ?: appData[verKey]?.take(8)
                        ?: appData[noteKey]?.take(28)
                        ?: "収録済み"

                    list.add(
                        InstalledFeedInfo(
                            prefix = prefix,
                            operatorName = opName,
                            tripCount = count,
                            validityText = formatValidity(feedDates[prefix]),
                            versionOrNote = verStr,
                            isCustomImport = prefix !in bundledPrefixSet,
                            sourceUrl = recordedSourceUrl
                        )
                    )
                }
                list
            }
        }.getOrDefault(emptyList())
    }

    private fun formatValidity(pair: Pair<Int, Int>?): String {
        if (pair == null || pair.first <= 0 || pair.second <= 0) return ""
        val s = pair.first
        val e = pair.second
        return "${s / 10000}/${(s / 100) % 100}/${s % 100}〜${e / 10000}/${(e / 100) % 100}/${e % 100}"
    }

    fun bundledManifest(context: Context): TransitManifest? {
        return try {
            val content = context.assets.open("bootstrap/transit-manifest.json").bufferedReader().use { it.readText() }
            val json = JSONObject(content)
            val version = json.getString("version")
            val updatedAt = json.optString("updated_at")
            val filesArray = json.getJSONArray("files")
            val obj = filesArray.getJSONObject(0)
            val fileSpec = TransitRemoteFile(
                id = obj.getString("id"),
                name = obj.optString("name", "時刻表データ"),
                url = obj.getString("url"),
                compressed = obj.optString("compressed", "").takeIf { it.isNotBlank() },
                size = obj.getLong("size"),
                sha256 = obj.getString("sha256"),
                uncompressedSize = obj.optLong("uncompressed_size", 0L),
                uncompressedSha256 = obj.optString("uncompressed_sha256", ""),
                validityText = obj.optString("validity_text", ""),
                tripCount = obj.optInt("trip_count", 0)
            )
            TransitManifest(version, updatedAt, fileSpec)
        } catch (e: Exception) {
            null
        }
    }

    private fun isRemoteFileReachable(urlString: String): Boolean {
        return try {
            var address = URL(urlString)
            for (attempt in 0 until 5) {
                val conn = address.openConnection() as HttpURLConnection
                conn.requestMethod = "HEAD"
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
                try {
                    val code = conn.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        address = URL(address, requireNotNull(conn.getHeaderField("Location")))
                    } else if (code in 200..299) {
                        return true
                    } else {
                        break
                    }
                } finally {
                    conn.disconnect()
                }
            }
            // ODPTの /api/v4/files/ 等は HEAD メソッドに対して 404/405 を返し GET のみ許可するため、Range GET で再確認
            var getAddr = URL(urlString)
            for (attempt in 0 until 5) {
                val conn = getAddr.openConnection() as HttpURLConnection
                conn.requestMethod = "GET"
                conn.connectTimeout = 10_000
                conn.readTimeout = 10_000
                conn.instanceFollowRedirects = false
                conn.setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
                conn.setRequestProperty("Range", "bytes=0-15")
                try {
                    val code = conn.responseCode
                    if (code in listOf(301, 302, 303, 307, 308)) {
                        getAddr = URL(getAddr, requireNotNull(conn.getHeaderField("Location")))
                    } else {
                        return code in 200..299
                    }
                } finally {
                    conn.disconnect()
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchManifestWithFallback(manifestUrl: String): String {
        return try {
            fetchUrlText(manifestUrl)
        } catch (e: Exception) {
            if (manifestUrl == DEFAULT_MANIFEST_URL) {
                try {
                    fetchUrlText(FALLBACK_RAW_MANIFEST_URL)
                } catch (_: Exception) {
                    throw e
                }
            } else {
                throw e
            }
        }
    }

    private fun fetchUrlText(urlString: String): String {
        var address = URL(urlString)
        repeat(5) {
            val conn = address.openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    address = URL(address, requireNotNull(conn.getHeaderField("Location")))
                } else if (code == 200) {
                    return conn.inputStream.bufferedReader().use { it.readText() }
                } else if (code == 404) {
                    error("配布サーバーに最新データがまだ公開されていません (HTTP 404)")
                } else {
                    error("マニフェストの取得に失敗しました (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("リダイレクト回数が上限を超えました")
    }

    private fun <T> downloadStream(urlString: String, expectedDownloadSize: Long, block: (InputStream, Long) -> T): T {
        var address = URL(urlString)
        repeat(6) {
            val conn = address.openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    address = URL(address, requireNotNull(conn.getHeaderField("Location")))
                } else if (code == 200) {
                    val size = conn.contentLengthLong.takeIf { it > 0 } ?: expectedDownloadSize
                    return block(conn.inputStream, size)
                } else if (code == 404) {
                    error("時刻表データファイルがサーバーに見つかりません（Releaseアセット未作成: HTTP 404）")
                } else {
                    error("ダウンロードに失敗しました (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("リダイレクト回数が上限を超えました")
    }
}
