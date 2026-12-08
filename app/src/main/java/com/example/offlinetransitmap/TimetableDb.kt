package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

class TimetableDb private constructor(val db: SQLiteDatabase) {

    private val activeServicesCache = ConcurrentHashMap<LocalDate, Set<String>>()
    private val stationKindCache = ConcurrentHashMap<String, String>()
    private val stationGroupCache = ConcurrentHashMap<String, List<String>>()
    private val stationRailLinesCache = ConcurrentHashMap<String, List<StationLine>>()

    companion object {
        private val DAY_COLUMNS = arrayOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        private var cachedStationsGeoJson: String? = null
        private var cachedDbLastModified: Long = 0L

        // 端末内にある Timetable.db / timetable.db を大文字小文字無視で自動探索し、最も新しい健全なファイルを標準配置場所に同期・解決する
        fun resolveDatabaseFile(context: Context): File? {
            val standardDir = context.getExternalFilesDir("timetable")
            val standardFile = standardDir?.let { File(it, "timetable.db") }

            // 探索候補ディレクトリ一覧 (大文字小文字や配置場所の違い、外部ストレージ群を包括カバー)
            val searchDirs = LinkedHashSet<File>()
            standardDir?.let { searchDirs.add(it) }
            context.getExternalFilesDir(null)?.let {
                searchDirs.add(it)
                searchDirs.add(File(it, "timetable"))
                searchDirs.add(File(it, "databases"))
            }
            try {
                context.getExternalFilesDirs(null)?.filterNotNull()?.forEach {
                    searchDirs.add(it)
                    searchDirs.add(File(it, "timetable"))
                }
            } catch (_: Exception) {}
            searchDirs.add(context.filesDir)
            searchDirs.add(File(context.filesDir, "timetable"))
            context.getDatabasePath("timetable.db")?.parentFile?.let { searchDirs.add(it) }
            context.getExternalFilesDir("database")?.let { searchDirs.add(it) }
            context.getExternalFilesDir("databases")?.let { searchDirs.add(it) }

            val candidateFiles = ArrayList<File>()
            for (dir in searchDirs) {
                if (!dir.exists() || !dir.isDirectory) continue
                val files = dir.listFiles() ?: continue
                for (f in files) {
                    if (f.isFile && f.length() > 1024) {
                        val nameLower = f.name.lowercase()
                        if (nameLower == "timetable.db" || (nameLower.contains("timetable") && nameLower.endsWith(".db"))) {
                            candidateFiles.add(f)
                        }
                    }
                }
            }

            if (candidateFiles.isEmpty()) {
                return if (standardFile != null && standardFile.isFile && standardFile.length() > 1024) standardFile else null
            }

            // 完全一致 (timetable.db) を優先し、その中で最終更新日時が最も新しいものを選択
            val bestFile = candidateFiles.maxWithOrNull(
                compareBy<File> { it.name.equals("timetable.db", ignoreCase = true) }
                    .thenBy { it.lastModified() }
            ) ?: candidateFiles.first()

            if (standardFile != null && bestFile.absolutePath != standardFile.absolutePath) {
                // bestFile の方が新しいか、standardFile が存在しない場合に同期
                if (!standardFile.exists() || bestFile.lastModified() > standardFile.lastModified() || standardFile.length() <= 1024) {
                    try {
                        standardDir?.mkdirs()
                        for (suffix in listOf("-wal", "-shm", "-journal")) {
                            runCatching { File(standardFile.path + suffix).delete() }
                        }
                        bestFile.copyTo(standardFile, overwrite = true)
                        return standardFile
                    } catch (e: Exception) {
                        Log.w("TimetableDb", "Failed to sync ${bestFile.name} to standard path", e)
                        return bestFile
                    }
                }
            }

            return if (standardFile != null && standardFile.exists() && standardFile.length() > 1024) standardFile else bestFile
        }

        private var instance: TimetableDb? = null
        private var instanceFilePath: String? = null

        // データベース接続をシングルトンキャッシュし、無駄な再オープンとメモリリークを完全防止
        @Synchronized
        fun open(context: Context): TimetableDb? {
            val file = resolveDatabaseFile(context) ?: return null
            val path = file.absolutePath
            val lm = file.lastModified()
            val existing = instance
            if (existing != null && instanceFilePath == path && lm == cachedDbLastModified && existing.db.isOpen) {
                return existing
            }
            runCatching { existing?.db?.close() }
            instance = null
            instanceFilePath = null
            cachedStationsGeoJson = null
            cachedDbLastModified = lm

            return try {
                NishiTokyoBusRealtimeManager.ensureInitialized(context)
                JrEastRealtimeManager.ensureInitialized(context)
                OdptPrivateRailRealtimeManager.ensureInitialized(context)
                val db = KeioDatabase.openDb(file)
                TakaoPlatformDoorResolver.attachDatabase(db)
                val newInstance = TimetableDb(db)
                instance = newInstance
                instanceFilePath = path
                newInstance
            } catch (e: Exception) {
                Log.e("TimetableDb", "Failed to open timetable database: $path", e)
                null
            }
        }

        /**
         * GTFS・時刻表DBファイルの置換やインプレース更新の前後で呼び出し、
         * オープン中のSQLite接続とメモリ上の全経路探索・駅・番線キャッシュを確実に破棄する。
         */
        @Synchronized
        fun closeAndInvalidateAll() {
            runCatching { instance?.db?.close() }
            instance = null
            instanceFilePath = null
            cachedStationsGeoJson = null
            cachedDbLastModified = 0L
            RouteSearcher.invalidateCache()
            TakaoPlatformDoorResolver.invalidateCache()
            NishiTokyoBusRealtimeManager.invalidateCache()
            MultiBusRealtimeManager.invalidateCache()
            JrEastRealtimeManager.invalidateCache()
            OdptPrivateRailRealtimeManager.invalidateCache()
        }
    }

    // 地図に出す駅・バス停の点(GeoJSON)。同じグループ(同一駅・同一停留所)を1点に集約
    fun stationsGeoJson(): String {
        cachedStationsGeoJson?.let { return it }
        val kindExpr = if (hasStationKind) "MAX(CASE WHEN kind = 'rail' THEN 1 ELSE 0 END)" else "1"
        val groupKindExpr = if (hasStationKind) ", (CASE WHEN kind = 'rail' THEN 1 ELSE 0 END)" else ""
        val railOperators = railOperatorsByGroup()
        val sb = StringBuilder(262144)
        sb.append("""{"type":"FeatureCollection","features":[""")
        var first = true
        db.rawQuery(
            "SELECT MIN(station_id), MIN(name), AVG(lat), AVG(lon), COALESCE(grp, station_id), $kindExpr FROM stations " +
                    "GROUP BY COALESCE(grp, station_id)$groupKindExpr",
            null
        ).use { c ->
            while (c.moveToNext()) {
                if (!first) sb.append(",")
                first = false
                val id = c.getString(0) ?: ""
                val name = c.getString(1) ?: ""
                val lat = c.getDouble(2)
                val lon = c.getDouble(3)
                val grp = c.getString(4) ?: id
                val isRail = c.getInt(5) == 1
                val kind = if (isRail) "rail" else "bus"
                val icon = if (isRail) railStationIcon(railOperators[grp].orEmpty()) else ""
                sb.append("""{"type":"Feature","properties":{"id":""")
                sb.append(JSONObject.quote(id))
                sb.append(""","name":""")
                sb.append(JSONObject.quote(name))
                sb.append(""","kind":""")
                sb.append(JSONObject.quote(kind))
                sb.append(""","rail_icon":""")
                sb.append(JSONObject.quote(icon))
                sb.append("""},"geometry":{"type":"Point","coordinates":[""")
                sb.append(lon).append(",").append(lat)
                sb.append("""]}}""")
            }
        }
        sb.append("]}")
        val result = sb.toString()
        cachedStationsGeoJson = result
        return result
    }

    private fun railOperatorsByGroup(): Map<String, Set<String>> {
        if (!hasStationKind) return emptyMap()
        val operators = mutableMapOf<String, MutableSet<String>>()
        if (hasTable("station_operators")) {
            runCatching {
                db.rawQuery("SELECT DISTINCT COALESCE(s.grp,s.station_id),o.operator FROM stations s JOIN station_operators o ON o.station_id=s.station_id WHERE s.kind='rail'", null).use { c ->
                    while (c.moveToNext()) operators.getOrPut(c.getString(0)) { mutableSetOf() }.add(c.getString(1) ?: "")
                }
            }
        }
        // station_operators に無い場合やベースDB(JR東日本等)の駅について、station_id / grp から瞬時に事業者を追加判定
        runCatching {
            db.rawQuery("SELECT station_id, COALESCE(grp, station_id) FROM stations WHERE kind='rail'", null).use { c ->
                while (c.moveToNext()) {
                    val sId = c.getString(0) ?: ""
                    val grp = c.getString(1) ?: sId
                    inferOperatorFromStationId(sId)?.let { op ->
                        operators.getOrPut(grp) { mutableSetOf() }.add(op)
                    }
                }
            }
        }
        return operators
    }

    private fun hasTable(name: String): Boolean = db.rawQuery(
        "SELECT 1 FROM sqlite_master WHERE type='table' AND name=?", arrayOf(name)
    ).use { it.moveToFirst() }

    fun stationDataNote(stationId: String): String? {
        val ids = groupStationIds(stationId)
        if (ids.isEmpty()) return null
        val placeholders = ids.joinToString(",") { "?" }
        val args = ids.toTypedArray()

        fun hasOperatorPrefix(prefix: String): Boolean {
            if (ids.any { it.startsWith(prefix) }) return true
            if (!hasTable("station_operators")) return false
            return runCatching {
                db.rawQuery(
                    "SELECT 1 FROM station_operators WHERE station_id IN ($placeholders) AND operator_id LIKE '$prefix%' LIMIT 1",
                    args
                ).use { it.moveToFirst() }
            }.getOrDefault(false)
        }

        fun readAppDataNote(noteKey: String): String? {
            if (!hasTable("app_data")) return null
            return runCatching {
                db.rawQuery(
                    "SELECT value FROM app_data WHERE `key` = ? LIMIT 1",
                    arrayOf(noteKey)
                ).use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
        }

        val notes = mutableListOf<String>()

        val keio = hasOperatorPrefix("ODPT_KEIO:") || runCatching {
            db.rawQuery(
                "SELECT 1 FROM station_operators WHERE station_id IN ($placeholders) AND operator_id LIKE '%Keio%' LIMIT 1",
                args
            ).use { it.moveToFirst() }
        }.getOrDefault(false)

        if (keio) {
            notes.add("京王電鉄：一部の便のみ収録・適用終了日未確認。未収録の時刻表・運賃は設定画面をご確認ください。")
        }

        val noteTargets = listOf(
            "GTFS_KEIO_BUS:" to "keio-bus.note",
            "ODPT_ODAKYU:" to "odakyu.note",
            "ODPT_TOKYO_METRO:" to "tokyometro.note",
            "ODPT_TOEI:" to "toei.note",
            "ODPT_SEIBU:" to "seibu.note",
            "ODPT_TOBU:" to "tobu.note"
        )

        for ((prefix, keyName) in noteTargets) {
            if (hasOperatorPrefix(prefix)) {
                readAppDataNote(keyName)?.takeIf { it.isNotBlank() }?.let { notes.add(it) }
            }
        }

        return notes.distinct().joinToString("\n").ifBlank { null }
    }

    // 時刻表の有効期間(例: 2026/10/1〜2026/12/31)
    fun validityText(): String? {
        db.rawQuery("SELECT MIN(start_date), MAX(end_date) FROM feeds", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) {
                return "${formatYmd(c.getInt(0))}〜${formatYmd(c.getInt(1))}"
            }
        }
        return null
    }

    private fun formatYmd(v: Int): String = "${v / 10000}/${v / 100 % 100}/${v % 100}"

    // その日に運行しているサービスID(曜日 + 例外日の追加・除外)
    private fun activeServices(date: LocalDate): Set<String> {
        activeServicesCache[date]?.let { return it }
        val ymd = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        val col = DAY_COLUMNS[date.dayOfWeek.value - 1]
        val services = HashSet<String>()
        db.rawQuery(
            "SELECT service_id FROM calendar WHERE $col = 1 AND start_date <= $ymd AND end_date >= $ymd",
            null
        ).use { c ->
            while (c.moveToNext()) services.add(c.getString(0))
        }
        db.rawQuery(
            "SELECT service_id, exception_type FROM calendar_dates WHERE date = $ymd",
            null
        ).use { c ->
            while (c.moveToNext()) {
                when (c.getInt(1)) {
                    1 -> services.add(c.getString(0))
                    2 -> services.remove(c.getString(0))
                }
            }
        }
        // 祝日（JR_1 が有効かつ JR_0 が除外されている日）は JR_CHUO_EXT / JR_CENTRAL_TOKAIDO も土休日ダイヤへ確実に同期
        if (services.contains("JR_1") && !services.contains("JR_0")) {
            if (services.contains("JR_CHUO_EXT:WEEKDAY")) {
                services.remove("JR_CHUO_EXT:WEEKDAY")
                services.add("JR_CHUO_EXT:HOLIDAY")
            }
            if (services.contains("JR_CENTRAL_TOKAIDO:WEEKDAY")) {
                services.remove("JR_CENTRAL_TOKAIDO:WEEKDAY")
                services.add("JR_CENTRAL_TOKAIDO:HOLIDAY")
            }
            if (services.contains("SHIZUOKA_RAIL:WEEKDAY")) {
                services.remove("SHIZUOKA_RAIL:WEEKDAY")
                services.add("SHIZUOKA_RAIL:HOLIDAY")
            }
        }
        val frozen = services.toSet()
        if (activeServicesCache.size > 32) activeServicesCache.clear()
        activeServicesCache[date] = frozen
        return frozen
    }

    // 種別の列(trips.train_type)があるDBなら、その列名。古いDBでは NULL を返す
    private val trainTypeColumn: String by lazy {
        var has = false
        try {
            db.rawQuery("PRAGMA table_info(trips)", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == "train_type") has = true
                }
            }
        } catch (e: Exception) {
            // 何もしない
        }
        if (has) "t.train_type" else "NULL"
    }

    // 駅の種類の列(stations.kind)があるDB(バージョン5以降)か
    private val hasStationKind: Boolean by lazy {
        var has = false
        try {
            db.rawQuery("PRAGMA table_info(stations)", null).use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == "kind") has = true
                }
            }
        } catch (e: Exception) {
            // 何もしない
        }
        has
    }

    // ベースDB(GTFS)側にJR中央線快速(東京〜高尾)が収録されているか
    private val hasGtfsChuoRapid: Boolean by lazy {
        try {
            db.rawQuery(
                "SELECT 1 FROM routes WHERE substr(route_id, 1, 12) != 'JR_CHUO_EXT:' " +
                        "AND (name LIKE '%中央線%' OR name LIKE '%中央快速%' OR name LIKE '%中央特快%') " +
                        "AND name NOT LIKE '%総武%' LIMIT 1",
                null
            ).use { it.moveToFirst() }
        } catch (_: Exception) {
            false
        }
    }

    // GTFS(東京〜高尾)が存在する場合、JR_CHUO_EXT:CHUO_MAIN の直通便(東京〜高尾区間)が重複表示されないよう除外
    private val chuoConflictFilterSql: String
        get() = if (hasGtfsChuoRapid) {
            "AND NOT (t.route_id = 'JR_CHUO_EXT:CHUO_MAIN' AND (" +
                    "(st.station_id >= 'JR_CHUO_EXT:ST_01' AND st.station_id <= 'JR_CHUO_EXT:ST_23') " +
                    "OR (st.station_id = 'JR_CHUO_EXT:ST_24' AND COALESCE(st.headsign, t.headsign) = '東京')" +
                    "))"
        } else {
            ""
        }

    fun getStationKind(stationId: String, stationName: String? = null): String? {
        val cacheKey = "$stationId|${stationName.orEmpty()}"
        stationKindCache[cacheKey]?.let { return it.ifEmpty { null } }
        var resolved: String? = null
        if (stationId.isNotBlank()) {
            if (hasStationKind) {
                try {
                    db.rawQuery("SELECT kind FROM stations WHERE station_id = ? LIMIT 1", arrayOf(stationId)).use { c ->
                        if (c.moveToFirst()) {
                            val k = c.getString(0)
                            if (!k.isNullOrBlank()) resolved = k
                        }
                    }
                } catch (_: Exception) {}
            }
            // Fallback: check route_type from stop_times & trips & routes
            if (resolved == null) {
                try {
                    db.rawQuery(
                        "SELECT r.route_type FROM stop_times st JOIN trips t ON t.trip_no = st.trip JOIN routes r ON r.route_id = t.route_id WHERE st.station_id = ? LIMIT 1",
                        arrayOf(stationId)
                    ).use { c ->
                        if (c.moveToFirst()) {
                            val rt = c.getInt(0)
                            resolved = if (rt == 3) "bus" else "rail"
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        if (resolved == null && !stationName.isNullOrBlank()) {
            val cleanName = stationName.trim().removeSuffix("駅").trim()
            if (hasStationKind) {
                try {
                    db.rawQuery("SELECT kind FROM stations WHERE name = ? OR name = ? LIMIT 1", arrayOf(stationName, cleanName)).use { c ->
                        if (c.moveToFirst()) {
                            val k = c.getString(0)
                            if (!k.isNullOrBlank()) resolved = k
                        }
                    }
                } catch (_: Exception) {}
            }
        }
        if (stationKindCache.size > 512) stationKindCache.clear()
        stationKindCache[cacheKey] = resolved.orEmpty()
        return resolved
    }

    // その駅と同じグループ(同じ名前かつ近接座標でまとまっている駅)の station_id の一覧
    private fun groupStationIds(
        stationId: String,
        stationName: String? = null,
        expectedKind: String? = null
    ): List<String> {
        val cacheKey = "$stationId|${stationName.orEmpty()}|${expectedKind.orEmpty()}"
        stationGroupCache[cacheKey]?.let { return it }
        val targetKind = expectedKind ?: getStationKind(stationId, stationName)
        val ids = LinkedHashSet<String>()
        var anchorCoord: Pair<Double, Double>? = null
        if (stationId.isNotBlank()) {
            try {
                db.rawQuery("SELECT lat, lon FROM stations WHERE station_id = ? LIMIT 1", arrayOf(stationId)).use { c ->
                    if (c.moveToFirst()) {
                        val la = c.getDouble(0)
                        val lo = c.getDouble(1)
                        if (la != 0.0 || lo != 0.0) anchorCoord = la to lo
                    }
                }
                if (hasStationKind && targetKind != null) {
                    db.rawQuery(
                        "SELECT station_id FROM stations WHERE (grp = " +
                                "(SELECT COALESCE(grp, station_id) FROM stations WHERE station_id = ?) OR station_id = ?) " +
                                "AND kind = ?",
                        arrayOf(stationId, stationId, targetKind)
                    ).use { c ->
                        while (c.moveToNext()) ids.add(c.getString(0))
                    }
                } else {
                    db.rawQuery(
                        "SELECT station_id FROM stations WHERE (grp = " +
                                "(SELECT COALESCE(grp, station_id) FROM stations WHERE station_id = ?) OR station_id = ?)",
                        arrayOf(stationId, stationId)
                    ).use { c ->
                        while (c.moveToNext()) ids.add(c.getString(0))
                    }
                }
            } catch (e: Exception) {
                // 何もしない
            }
        }
        // stationName が指定されている場合、同じ駅名（池袋、新宿など事業者間でgrpが分かれている駅）の station_id も統合
        // ただし、鉄道とバスで同名の停留所・駅が混ざらないよう kind を一致させ、さらに座標が1km以内の同一駅のみ統合する
        // （都営新宿線「菊川」とJR東海道本線「菊川」のような遠方の同名異駅を絶対に混同しない）
        if (!stationName.isNullOrBlank()) {
            val cleanName = stationName.trim().removeSuffix("駅").trim()
            val withSuffix = "${cleanName}駅"
            try {
                val sql = if (hasStationKind && targetKind != null) {
                    "SELECT station_id, lat, lon FROM stations WHERE name IN (?, ?, ?) AND kind = ?"
                } else {
                    "SELECT station_id, lat, lon FROM stations WHERE name IN (?, ?, ?)"
                }
                val args = if (hasStationKind && targetKind != null) {
                    arrayOf(stationName, cleanName, withSuffix, targetKind)
                } else {
                    arrayOf(stationName, cleanName, withSuffix)
                }
                db.rawQuery(sql, args).use { c ->
                    while (c.moveToNext()) {
                        val candId = c.getString(0)
                        val candLat = c.getDouble(1)
                        val candLon = c.getDouble(2)
                        val anchor = anchorCoord
                        if (anchor == null || isSameStationProximity(anchor.first, anchor.second, candLat, candLon)) {
                            ids.add(candId)
                        }
                    }
                }
            } catch (e: Exception) {
                // 何もしない
            }
        }
        if (ids.isEmpty() && stationId.isNotBlank()) ids.add(stationId)
        val result = ids.toList()
        if (stationGroupCache.size > 512) stationGroupCache.clear()
        stationGroupCache[cacheKey] = result
        return result
    }

    // 駅の出発を、現在時刻以降で時刻順に最大 limit 件返す(同じ名前の駅の分もまとめる)
    fun departures(
        stationId: String,
        now: LocalDateTime,
        limit: Int = 26,
        daysAhead: Int = 7,
        lineName: String? = null,
        stationName: String? = null,
        kind: String? = null
    ): List<Departure> {
        val targetKind = kind ?: getStationKind(stationId, stationName)
        val ids = groupStationIds(stationId, stationName, targetKind)
        if (ids.isEmpty()) return emptyList()
        val result = ArrayList<Departure>()
        val today = now.toLocalDate()
        val nowSec = (now.hour * 3600 + now.minute * 60 + now.second).toLong()

        // 1. 深夜0時〜3時59分の場合、前日運行日(yesterday)の24時以降(dep_sec >= 86400)の便を先に取得
        if (nowSec < 14400L) {
            val yesterday = today.minusDays(1)
            val yServices = activeServices(yesterday)
            if (yServices.isNotEmpty()) {
                val yMidnight = yesterday.atStartOfDay()
                val yMinSec = 86400L + nowSec
                val yDepartures = queryDay(
                    stationIds = ids,
                    midnight = yMidnight,
                    minSec = yMinSec,
                    services = yServices,
                    limit = limit,
                    lineName = lineName,
                    now = now,
                    isYesterdayLateNight = true,
                    kind = targetKind,
                    includeDelayedLookback = true,
                    applyNowCutoff = true
                )
                result.addAll(yDepartures)
                result.sortBy { it.time }
            }
        }

        // 2. 当日(offset=0)および翌日以降の便を取得
        // 当日の便で limit 件集まっている場合は翌日(始発)は検索しない
        val maxDays = if (result.size >= limit) 0 else daysAhead
        for (offset in 0..maxDays) {
            val day = today.plusDays(offset.toLong())
            val services = activeServices(day)
            if (services.isNotEmpty()) {
                val midnight = day.atStartOfDay()
                val minSec = if (offset == 0) nowSec else 0L
                val dedupCount = deduplicateChuoDepartures(result)
                    .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
                    .size
                val needed = limit - dedupCount
                if (needed > 0 || offset == 0) {
                    val dayDepartures = queryDay(
                        stationIds = ids,
                        midnight = midnight,
                        minSec = minSec,
                        services = services,
                        limit = maxOf(needed, limit),
                        lineName = lineName,
                        now = now,
                        isYesterdayLateNight = false,
                        kind = targetKind,
                        includeDelayedLookback = (offset == 0),
                        applyNowCutoff = true
                    )
                    result.addAll(dayDepartures)
                    result.sortBy { it.time }
                }
            }
            // 重複統合後に必要な件数が集まり、当日中に収まっていれば翌日の始発電車は取得せず打ち切る
            val uniqueSoFar = deduplicateChuoDepartures(result)
                .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
                .sortedBy { it.time }
            if (uniqueSoFar.size >= limit && uniqueSoFar[limit - 1].time < day.plusDays(1).atStartOfDay()) {
                break
            }
        }
        return deduplicateChuoDepartures(result)
            .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
            .sortedBy { it.time }
            .take(limit)
    }

    // 駅の直前に出発した便(1時間以内)を時系列昇順(古い順: 10分前 -> 6分前 -> 1分前)で最大 limit 件返す
    fun pastDepartures(
        stationId: String,
        now: LocalDateTime,
        limit: Int = 25,
        windowMinutes: Long = 60,
        lineName: String? = null,
        stationName: String? = null,
        kind: String? = null
    ): List<Departure> {
        val targetKind = kind ?: getStationKind(stationId, stationName)
        val ids = groupStationIds(stationId, stationName, targetKind)
        if (ids.isEmpty()) return emptyList()
        val result = ArrayList<Departure>()
        val today = now.toLocalDate()
        val midnight = today.atStartOfDay()
        val nowSec = Duration.between(midnight, now).seconds
        val safeWindow = windowMinutes.coerceAtMost(60L) // 1時間以内を保証
        val minSec = maxOf(0L, nowSec - safeWindow * 60)
        val maxSec = nowSec

        val services = activeServices(today)
        if (services.isNotEmpty() && minSec < maxSec) {
            result.addAll(queryPastDay(ids, midnight, minSec, maxSec, services, limit, lineName, now, kind = targetKind))
        }

        // 深夜0時〜4時の場合、前日運行日(yesterday)の過去便を取得
        // (24時前の23:xx便、および24時以降〜現在時刻までの0:xx便を漏れなく網羅)
        if (nowSec < 14400L) {
            val yesterday = today.minusDays(1)
            val yServices = activeServices(yesterday)
            if (yServices.isNotEmpty()) {
                val yMidnight = yesterday.atStartOfDay()
                val yMinSec = maxOf(0L, 86400L + nowSec - safeWindow * 60)
                val yMaxSec = 86400L + nowSec
                result.addAll(queryPastDay(ids, yMidnight, yMinSec, yMaxSec, yServices, limit, lineName, now, kind = targetKind))
            }
        }

        result.sortBy { it.time }
        return deduplicateChuoDepartures(result).takeLast(limit)
    }

    /**
     * 指定された運行日 (`targetDate`) の1日分（04:00〜翌03:59）の全発車時刻表をオフラインで返す。
     * 電波のない場所でも駅の時刻表掲出板（平日・土曜・休日ダイヤ）として全列車を確認できる。
     */
    fun fullDayDepartures(
        stationId: String,
        targetDate: LocalDate,
        lineName: String? = null,
        stationName: String? = null,
        kind: String? = null
    ): List<Departure> {
        val targetKind = kind ?: getStationKind(stationId, stationName)
        val ids = groupStationIds(stationId, stationName, targetKind)
        if (ids.isEmpty()) return emptyList()
        val services = activeServices(targetDate)
        if (services.isEmpty()) return emptyList()
        val midnight = targetDate.atStartOfDay()
        // 新宿・池袋・東京等の大規模駅でも始発〜終電の全便を取りこぼさないよう十分大きな上限で一括取得
        val raw = queryDay(
            stationIds = ids,
            midnight = midnight,
            minSec = 14400L,
            services = services,
            limit = 10_000,
            lineName = lineName,
            now = LocalDateTime.now(),
            isYesterdayLateNight = false,
            kind = targetKind,
            includeDelayedLookback = false,
            applyNowCutoff = false
        )
        return deduplicateChuoDepartures(raw)
            .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
            .sortedBy { it.time }
    }

    // 中央本線(直通シード)とGTFS(中央線快速等)で同一列車が重複した場合に1本へ統合する
    private fun deduplicateChuoDepartures(list: List<Departure>): List<Departure> {
        if (list.size <= 1) return list
        val result = ArrayList<Departure>(list.size)
        for (cand in list) {
            val candIsChuo = !cand.isBus && cand.lineName.contains("中央") && !cand.lineName.contains("総武")
            if (!candIsChuo) {
                result.add(cand)
                continue
            }
            val candBaseType = cand.trainType.substringBefore("(").substringBefore("（").trim()
            val dupIdx = result.indexOfFirst { existing ->
                !existing.isBus &&
                        existing.lineName.contains("中央") &&
                        !existing.lineName.contains("総武") &&
                        existing.headsign == cand.headsign &&
                        existing.trainType.substringBefore("(").substringBefore("（").trim() == candBaseType &&
                        abs(Duration.between(existing.time, cand.time).seconds) <= 240L &&
                        (existing.lineName != cand.lineName || existing.time == cand.time)
            }
            if (dupIdx < 0) {
                result.add(cand)
            } else {
                val existing = result[dupIdx]
                // 中央線快速(GTFSの正確な発車時刻)を優先して残す。ただし片方が直通途中駅(isOrigin=false)なら非始発を維持
                val mergedOrigin = existing.isOrigin && cand.isOrigin
                if (existing.lineName == "中央本線" && cand.lineName != "中央本線") {
                    result[dupIdx] = cand.copy(isOrigin = mergedOrigin)
                } else {
                    result[dupIdx] = existing.copy(isOrigin = mergedOrigin)
                }
            }
        }
        return result
    }

    private val hasLiveOriginOverrides: Boolean by lazy {
        hasTable("live_origin_overrides")
    }

    private data class RowOriginMeta(
        val depSec: Long,
        val routeId: String,
        val rawHeadsign: String,
        val stName: String,
        val rawPlatform: String?,
        val rawLine: String,
        val tripId: String = ""
    )

    /**
     * 山手線などの環状路線で次停車駅名（seq + 1）を一括取得する（idx_trip を利用するため <1ms）。
     */
    private fun loadNextStopNamesBatch(tripSeqPairs: List<Pair<Long, Int>>): Map<Pair<Long, Int>, String> {
        if (tripSeqPairs.isEmpty()) return emptyMap()
        val uniqueTrips = tripSeqPairs.map { it.first }.filter { it > 0L }.distinct()
        if (uniqueTrips.isEmpty()) return emptyMap()
        val targetSeqsByTrip = HashMap<Long, MutableSet<Int>>()
        for ((t, s) in tripSeqPairs) {
            targetSeqsByTrip.getOrPut(t) { HashSet() }.add(s + 1)
        }
        val result = HashMap<Pair<Long, Int>, String>(tripSeqPairs.size)
        val chunkSize = 250
        var offset = 0
        while (offset < uniqueTrips.size) {
            val end = minOf(offset + chunkSize, uniqueTrips.size)
            val inClause = uniqueTrips.subList(offset, end).joinToString(",")
            runCatching {
                db.rawQuery(
                    """
                    SELECT st.trip, st.seq, s.name
                    FROM stop_times st
                    JOIN stops s ON s.stop_id = st.stop_id
                    WHERE st.trip IN ($inClause)
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val t = c.getLong(0)
                        val seqVal = c.getInt(1)
                        val wanted = targetSeqsByTrip[t] ?: continue
                        if (seqVal in wanted) {
                            val stName = c.getString(2).orEmpty()
                            if (stName.isNotEmpty()) {
                                result[t to (seqVal - 1)] = stName
                            }
                        }
                    }
                }
            }
            offset = end
        }
        return result
    }

    private fun loadLiveOriginOverrides(tripNos: Collection<Long>): Map<Pair<Long, Int>, Boolean> {
        if (!hasLiveOriginOverrides || tripNos.isEmpty()) return emptyMap()
        val uniqueTrips = tripNos.filter { it > 0L }.distinct()
        if (uniqueTrips.isEmpty()) return emptyMap()
        val result = HashMap<Pair<Long, Int>, Boolean>()
        val chunkSize = 400
        var offset = 0
        while (offset < uniqueTrips.size) {
            val end = minOf(offset + chunkSize, uniqueTrips.size)
            val inClause = uniqueTrips.subList(offset, end).joinToString(",")
            runCatching {
                db.rawQuery(
                    "SELECT trip, seq, is_origin FROM live_origin_overrides WHERE trip IN ($inClause)",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        result[c.getLong(0) to c.getInt(1)] = (c.getInt(2) == 1)
                    }
                }
            }
            offset = end
        }
        return result
    }

    /**
     * 最終表示する便一覧に対してのみ、始発判定（live_origin_overrides + 路線境界の上流直通照合）と
     * 番線解決を一括バッチで適用する。
     * - 従来の1行あたり N+1 全件スキャン（新宿・高尾等で1便5秒）を完全に排除。
     * - can_board = 1 は idx_board(station_id, dep_sec) を使用（<1ms）。
     * - can_board = 0 は trips(service_id, headsign) + idx_trip(trip, seq) で対象行先のみ照合（~25ms）。
     */
    private fun finalizeDeparturesBatch(
        departures: List<Departure>,
        metaByKey: Map<Pair<Long, Int>, RowOriginMeta>,
        stationIds: List<String>,
        services: Set<String>,
        boundTimeWindow: Boolean
    ): List<Departure> {
        if (departures.isEmpty()) return departures
        val overrides = loadLiveOriginOverrides(departures.map { it.tripNo })

        // 上流直通チェックが必要な鉄道 seq==1 便のみを抽出
        var minDep = Long.MAX_VALUE
        var maxDep = Long.MIN_VALUE
        val targetHeadsigns = HashSet<String>()
        for (d in departures) {
            val ov = overrides[d.tripNo to d.seq]
            if (ov != null) continue
            if (!d.isBus && d.seq == 1 && d.isOrigin) {
                val meta = metaByKey[d.tripNo to d.seq] ?: continue
                if (meta.rawHeadsign.isNotBlank()) targetHeadsigns.add(meta.rawHeadsign)
                if (meta.depSec < minDep) minDep = meta.depSec
                if (meta.depSec > maxDep) maxDep = meta.depSec
            }
        }

        val upstreamByHeadsign: Map<String, List<UpstreamArrival>> =
            if (targetHeadsigns.isNotEmpty() && stationIds.isNotEmpty() && services.isNotEmpty()) {
                loadUpstreamArrivalsByHeadsign(
                    stationIds = stationIds,
                    services = services,
                    targetHeadsigns = targetHeadsigns,
                    minArrSec = if (boundTimeWindow && minDep != Long.MAX_VALUE) maxOf(0L, minDep - 300L) else null,
                    maxArrSec = if (boundTimeWindow && maxDep != Long.MIN_VALUE) maxDep + 300L else null
                )
            } else emptyMap()

        // 山手線などの環状運転便（headsign="大崎" 等）について、次停車駅を一括取得して「〇〇・〇〇方面」へ解決
        val yamanoteKeys = ArrayList<Pair<Long, Int>>()
        for (d in departures) {
            if (d.isBus) continue
            val meta = metaByKey[d.tripNo to d.seq] ?: continue
            if (YamanoteHeadsignResolver.isYamanoteLine(meta.rawLine.ifBlank { d.lineName }, meta.routeId) &&
                YamanoteHeadsignResolver.shouldRewriteToLoopAspect(d.headsign)
            ) {
                yamanoteKeys.add(d.tripNo to d.seq)
            }
        }
        val nextStopByTripSeq = if (yamanoteKeys.isNotEmpty()) {
            loadNextStopNamesBatch(yamanoteKeys)
        } else emptyMap()

        return departures.map { d ->
            val meta = metaByKey[d.tripNo to d.seq]
            val resolvedHeadsign = if (!d.isBus && meta != null &&
                YamanoteHeadsignResolver.isYamanoteLine(meta.rawLine.ifBlank { d.lineName }, meta.routeId)
            ) {
                YamanoteHeadsignResolver.resolveHeadsign(
                    lineName = meta.rawLine.ifBlank { d.lineName },
                    routeId = meta.routeId,
                    rawHeadsign = d.headsign,
                    currentStation = meta.stName,
                    nextStation = nextStopByTripSeq[d.tripNo to d.seq],
                    tripIdOrTrainNo = meta.tripId
                )
            } else {
                d.headsign
            }
            val resolvedOrigin = when {
                overrides.containsKey(d.tripNo to d.seq) -> overrides[d.tripNo to d.seq] == true
                d.seq != 1 -> false
                d.isBus -> true
                !d.isOrigin -> false
                meta == null -> true
                else -> {
                    val arrivals = upstreamByHeadsign[meta.rawHeadsign].orEmpty()
                    arrivals.none { it.routeId != meta.routeId && it.arrSec in (meta.depSec - 150L)..(meta.depSec + 60L) }
                }
            }
            val resolvedPlat = if (d.platform.isNotEmpty() || meta == null) {
                d.platform
            } else {
                PlatformAndCarResolver.resolvePlatform(
                    meta.stName, meta.rawLine.ifBlank { d.lineName }, resolvedHeadsign, meta.rawPlatform, d.isBus, d.seq, d.tripNo
                )
            }
            if (resolvedHeadsign == d.headsign && resolvedOrigin == d.isOrigin && resolvedPlat == d.platform) {
                d
            } else {
                d.copy(headsign = resolvedHeadsign, isOrigin = resolvedOrigin, platform = resolvedPlat)
            }
        }
    }

    private fun queryPastDay(
        stationIds: List<String>,
        midnight: LocalDateTime,
        minSec: Long,
        maxSec: Long,
        services: Set<String>,
        limit: Int,
        lineName: String? = null,
        now: LocalDateTime = LocalDateTime.now(),
        kind: String? = null
    ): List<Departure> {
        val stationPlaceholders = stationIds.joinToString(",") { "?" }
        val placeholders = services.joinToString(",") { "?" }
        val lineCondition = if (!lineName.isNullOrBlank()) "AND (r.name = ? OR r.name LIKE ?)" else ""
        val kindFilterSql = when (kind?.lowercase()) {
            "bus" -> "AND r.route_type = 3"
            "rail" -> "AND r.route_type IN (0, 1, 2)"
            else -> ""
        }
        val pastQueryLimit = maxOf(limit * 2, 60)
        val sql = """
            SELECT st.dep_sec, r.operator, r.name, r.color, r.route_type,
                   COALESCE(st.headsign, t.headsign), s.platform,
                   st.trip, st.seq, $trainTypeColumn, s.name, t.route_id, t.trip_id
            FROM stop_times st
            JOIN trips t ON t.trip_no = st.trip
            JOIN routes r ON r.route_id = t.route_id
            JOIN stops s ON s.stop_id = st.stop_id
            WHERE st.station_id IN ($stationPlaceholders) AND st.can_board = 1
              AND st.dep_sec >= $minSec AND st.dep_sec < $maxSec
              $kindFilterSql
              AND t.service_id IN ($placeholders)
              $chuoConflictFilterSql
              $lineCondition
            ORDER BY st.dep_sec DESC
            LIMIT $pastQueryLimit
        """.trimIndent()
        val lineArgs = if (!lineName.isNullOrBlank()) {
            val clean = lineName.trimEnd('…')
            arrayOf(clean, "$clean%")
        } else emptyArray()
        val args = stationIds.toTypedArray() + services.toTypedArray() + lineArgs

        val hasBusRt = NishiTokyoBusRealtimeManager.hasFreshDelayFeed()
        val hasJrRt = JrEastRealtimeManager.hasFreshDelayFeed(now)
        val hasPrivRt = OdptPrivateRailRealtimeManager.hasFreshDelayFeed(now)

        val list = ArrayList<Departure>()
        val metaByKey = HashMap<Pair<Long, Int>, RowOriginMeta>()
        db.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) {
                val depSec = c.getLong(0)
                val rawOp = c.getString(1) ?: ""
                val rawLine = c.getString(2) ?: ""
                val isBus = c.getInt(4) == 3
                val rawHeadsign = c.getString(5) ?: ""
                val rawPlatform: String? = c.getString(6)
                val lineNameStr = shorten(rawLine, 10)
                val headsignStr = tidyHeadsign(rawHeadsign)
                val tripNo = c.getLong(7)
                val seq = c.getInt(8)
                val trainType = c.getString(9) ?: ""
                val stName = c.getString(10) ?: ""
                val routeId = c.getString(11) ?: ""
                val tripId = c.getString(12) ?: ""
                val schedTime = midnight.plusSeconds(depSec)
                val rt = if (isBus) {
                    if (hasBusRt) {
                        NishiTokyoBusRealtimeManager.resolveDepartureRealtime(
                            db = db,
                            tripNo = tripNo,
                            seq = seq,
                            routeId = routeId,
                            operator = rawOp,
                            lineName = rawLine,
                            headsign = headsignStr,
                            scheduledTime = schedTime,
                            now = now
                        )
                    } else null
                } else if (hasJrRt && JrEastRealtimeManager.isJrEastRoute(routeId, rawOp, rawLine)) {
                    JrEastRealtimeManager.resolveDepartureRealtime(
                        db = db,
                        tripNo = tripNo,
                        seq = seq,
                        routeId = routeId,
                        operator = rawOp,
                        lineName = rawLine,
                        headsign = headsignStr,
                        scheduledTime = schedTime,
                        now = now,
                        tripIdHint = tripId
                    )
                } else if (hasPrivRt && OdptPrivateRailRealtimeManager.isPrivateOdptRoute(routeId, rawOp)) {
                    OdptPrivateRailRealtimeManager.resolveDepartureRealtime(
                        db = db,
                        tripNo = tripNo,
                        seq = seq,
                        routeId = routeId,
                        operator = rawOp,
                        lineName = rawLine,
                        headsign = headsignStr,
                        trainType = trainType,
                        scheduledTime = schedTime,
                        now = now,
                        tripIdHint = tripId
                    )
                } else null
                val effectiveTime = rt?.expectedTime ?: schedTime
                // 今後の発車側と完全一致する判定を使用し、発車済み・案内中の重複や取りこぼしを防止
                if (isDepartureStillUpcoming(effectiveTime, now, isBus, seq, rt)) continue

                val resolvedCars = PlatformAndCarResolver.resolveCarCount(rawLine.ifBlank { lineNameStr }, trainType, isBus, stName, headsignStr)
                metaByKey[tripNo to seq] = RowOriginMeta(depSec, routeId, rawHeadsign, stName, rawPlatform, rawLine, tripId)

                list.add(
                    Departure(
                        operatorLabel = shorten(rawOp, 6),
                        lineName = lineNameStr,
                        lineColor = resolveRouteColor(lineNameStr, c.getInt(3)),
                        headsign = headsignStr,
                        detail = platformText(rawPlatform, isBus),
                        time = effectiveTime,
                        isBus = isBus,
                        tripNo = tripNo,
                        seq = seq,
                        trainType = trainType,
                        platform = "",
                        carCount = resolvedCars,
                        isOrigin = (seq == 1),
                        isRealtime = rt?.isRealtime == true,
                        delayMinutes = rt?.delayMinutes ?: 0,
                        scheduledTime = if (rt != null) schedTime else null,
                        realtimeVehicleStatus = rt?.vehicleStatusText ?: "",
                        realtimeAlertText = rt?.alertText,
                        vehicleLabel = rt?.vehicleLabel ?: ""
                    )
                )
            }
        }
        val merged = mergeCoupledChuoDepartures(list)
        return finalizeDeparturesBatch(merged, metaByKey, stationIds, services, boundTimeWindow = true)
    }

    /**
     * 大月駅で増解結する併結特急（かいじ/あずさ 9両 ＋ 富士回遊 3両 ＝ 12両）が
     * 同時刻発車として2行に分かれている場合、1本の12両併結列車として統合する。
     */
    private fun mergeCoupledChuoDepartures(list: List<Departure>): List<Departure> {
        if (list.size < 2) return list
        val fujiIndices = ArrayList<Int>()
        val mainIndices = ArrayList<Int>()
        for (i in list.indices) {
            val d = list[i]
            if (d.isBus) continue
            val t = d.trainType
            when {
                t.contains("富士回遊") && !t.contains("かいじ") && !t.contains("あずさ") -> fujiIndices.add(i)
                (t.contains("かいじ") || t.contains("あずさ")) && !t.contains("富士回遊") -> mainIndices.add(i)
            }
        }
        if (fujiIndices.isEmpty() || mainIndices.isEmpty()) return list

        val consumed = BooleanArray(list.size)
        val merged = HashMap<Int, Departure>()
        for (fi in fujiIndices) {
            if (consumed[fi]) continue
            val fuji = list[fi]
            val matchMi = mainIndices.firstOrNull { mi ->
                if (consumed[mi]) return@firstOrNull false
                val m = list[mi]
                val mBase = m.scheduledTime ?: m.time
                val fBase = fuji.scheduledTime ?: fuji.time
                mBase.hour == fBase.hour && mBase.minute == fBase.minute
            }
            if (matchMi != null) {
                val main = list[matchMi]
                val fujiShort = fuji.trainType.removePrefix("特急").trim()
                val combinedType = "${main.trainType}・$fujiShort"
                val combinedHeadsign = when {
                    main.headsign == fuji.headsign -> main.headsign
                    main.headsign.contains(fuji.headsign) -> main.headsign
                    else -> "${main.headsign}・${fuji.headsign}"
                }
                val combinedCars = ((main.carCount ?: 9) + (fuji.carCount ?: 3)).coerceAtMost(12)
                consumed[fi] = true
                consumed[matchMi] = true
                merged[matchMi] = main.copy(
                    trainType = combinedType,
                    headsign = combinedHeadsign,
                    carCount = combinedCars
                )
            }
        }
        if (merged.isEmpty()) return list
        val out = ArrayList<Departure>(list.size - merged.size)
        for (i in list.indices) {
            val rep = merged[i]
            if (rep != null) out.add(rep) else if (!consumed[i]) out.add(list[i])
        }
        return out
    }
    private fun resolveRouteColor(lineName: String, rawColor: Int): Long {
        if (lineName.contains("中央") && lineName.contains("特急")) {
            return 0xFF7E22CEL
        }
        return 0xFF000000L or rawColor.toLong()
    }

    // 鉄道駅に乗り入れている路線一覧(重複なし)
    fun stationRailLines(
        stationId: String,
        stationName: String? = null,
        kind: String? = null
    ): List<StationLine> {
        val cacheKey = "$stationId|${stationName.orEmpty()}|${kind.orEmpty()}"
        stationRailLinesCache[cacheKey]?.let { return it }
        val targetKind = kind ?: getStationKind(stationId, stationName)
        if (targetKind == "bus") {
            stationRailLinesCache[cacheKey] = emptyList()
            return emptyList()
        }
        val ids = groupStationIds(stationId, stationName, targetKind)
        if (ids.isEmpty()) return emptyList()
        val stationPlaceholders = ids.joinToString(",") { "?" }
        val kindCondition = if (hasStationKind) "AND s.kind = 'rail'" else ""
        val chuoLineFilter = if (hasGtfsChuoRapid) {
            "AND NOT (r.route_id = 'JR_CHUO_EXT:CHUO_MAIN' AND s.station_id >= 'JR_CHUO_EXT:ST_01' AND s.station_id <= 'JR_CHUO_EXT:ST_23')"
        } else ""
        val sql = """
            SELECT DISTINCT r.name, r.color, r.operator
            FROM stations s
            JOIN stop_times st ON st.station_id = s.station_id
            JOIN trips t ON t.trip_no = st.trip
            JOIN routes r ON r.route_id = t.route_id
            WHERE s.station_id IN ($stationPlaceholders)
              AND st.can_board = 1
              AND r.route_type IN (0, 1, 2)
              $kindCondition
              $chuoLineFilter
            ORDER BY r.operator, r.name
        """.trimIndent()
        val lines = ArrayList<StationLine>()
        try {
            db.rawQuery(sql, ids.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(0) ?: ""
                    if (name.isNotBlank()) {
                        val shortName = shorten(name, 10)
                        lines.add(
                            StationLine(
                                name = shortName,
                                color = resolveRouteColor(shortName, c.getInt(1)),
                                operator = shorten(c.getString(2) ?: "", 8)
                            )
                        )
                    }
                }
            }
        } catch (e: Exception) {
            Log.w("TimetableDb", "stationRailLines failed", e)
        }
        val distinct = lines.distinctBy { it.name }
        if (stationRailLinesCache.size > 512) stationRailLinesCache.clear()
        stationRailLinesCache[cacheKey] = distinct
        return distinct
    }

    private data class UpstreamArrival(val routeId: String, val arrSec: Long)

    /**
     * 路線境界駅の上流到着便 (seq > 1) をインデックス活用の2段階クエリで高速先読みする。
     * - Step 1 (`can_board = 1`): `idx_board(station_id, dep_sec)` に直接ヒット（<1ms）
     * - Step 2 (`can_board = 0`): `trips(service_id)` + `t2.headsign IN (...)` + `idx_trip(trip, seq)` で
     *   対象行先の便のみ照合（従来の190万行全件スキャンを完全回避）
     */
    private fun loadUpstreamArrivalsByHeadsign(
        stationIds: List<String>,
        services: Set<String>,
        targetHeadsigns: Set<String>,
        minArrSec: Long? = null,
        maxArrSec: Long? = null
    ): Map<String, List<UpstreamArrival>> {
        if (stationIds.isEmpty() || services.isEmpty() || targetHeadsigns.isEmpty()) return emptyMap()
        val stationPlaceholders = stationIds.joinToString(",") { "?" }
        val servicePlaceholders = services.joinToString(",") { "?" }
        val map = HashMap<String, MutableList<UpstreamArrival>>()

        // 1. can_board = 1 の途中駅・直通通過便（idx_board を直接利用）
        val depBoundSql = if (minArrSec != null && maxArrSec != null) {
            "AND st2.dep_sec BETWEEN $minArrSec AND $maxArrSec"
        } else ""
        val cb1Sql = """
            SELECT COALESCE(st2.headsign, t2.headsign), t2.route_id, st2.arr_sec
            FROM stop_times st2
            JOIN trips t2 ON t2.trip_no = st2.trip
            WHERE st2.station_id IN ($stationPlaceholders)
              AND st2.can_board = 1
              $depBoundSql
              AND st2.seq > 1
              AND t2.service_id IN ($servicePlaceholders)
        """.trimIndent()
        val cb1Args = stationIds.toTypedArray() + services.toTypedArray()
        runCatching {
            db.rawQuery(cb1Sql, cb1Args).use { c ->
                while (c.moveToNext()) {
                    val hs = c.getString(0) ?: continue
                    val rid = c.getString(1) ?: ""
                    val arrSec = c.getLong(2)
                    map.getOrPut(hs) { ArrayList() }.add(UpstreamArrival(rid, arrSec))
                }
            }
        }

        // 2. can_board = 0 の終着→別路線直通便（対象行先の trips から idx_trip 経由でピンポイント照合）
        val arrBoundSql = if (minArrSec != null && maxArrSec != null) {
            "AND st2.arr_sec BETWEEN $minArrSec AND $maxArrSec"
        } else ""
        val hsList = targetHeadsigns.toList()
        val hsPlaceholders = hsList.joinToString(",") { "?" }
        val cb0Sql = """
            SELECT COALESCE(st2.headsign, t2.headsign), t2.headsign, t2.route_id, st2.arr_sec
            FROM trips t2
            JOIN stop_times st2 ON st2.trip = t2.trip_no
            WHERE t2.service_id IN ($servicePlaceholders)
              AND t2.headsign IN ($hsPlaceholders)
              AND st2.station_id IN ($stationPlaceholders)
              AND st2.can_board = 0
              AND st2.seq > 1
              $arrBoundSql
        """.trimIndent()
        val cb0Args = services.toTypedArray() + hsList.toTypedArray() + stationIds.toTypedArray()
        runCatching {
            db.rawQuery(cb0Sql, cb0Args).use { c ->
                while (c.moveToNext()) {
                    val hsCoalesced = c.getString(0)
                    val hsTrip = c.getString(1)
                    val rid = c.getString(2) ?: ""
                    val arrSec = c.getLong(3)
                    val ua = UpstreamArrival(rid, arrSec)
                    if (!hsCoalesced.isNullOrBlank()) {
                        map.getOrPut(hsCoalesced) { ArrayList() }.add(ua)
                    }
                    if (!hsTrip.isNullOrBlank() && hsTrip != hsCoalesced) {
                        map.getOrPut(hsTrip) { ArrayList() }.add(ua)
                    }
                }
            }
        }
        return map
    }

    private fun queryDay(
        stationIds: List<String>,
        midnight: LocalDateTime,
        minSec: Long,
        services: Set<String>,
        limit: Int,
        lineName: String? = null,
        now: LocalDateTime = LocalDateTime.now(),
        isYesterdayLateNight: Boolean = false,
        kind: String? = null,
        includeDelayedLookback: Boolean = true,
        applyNowCutoff: Boolean = true
    ): List<Departure> {
        val stationPlaceholders = stationIds.joinToString(",") { "?" }
        val placeholders = services.joinToString(",") { "?" }
        val lineCondition = if (!lineName.isNullOrBlank()) "AND (r.name = ? OR r.name LIKE ?)" else ""
        val kindFilterSql = when (kind?.lowercase()) {
            "bus" -> "AND r.route_type = 3"
            "rail" -> "AND r.route_type IN (0, 1, 2)"
            else -> ""
        }
        val lineArgs = if (!lineName.isNullOrBlank()) {
            val clean = lineName.trimEnd('…')
            arrayOf(clean, "$clean%")
        } else emptyArray()
        val args = stationIds.toTypedArray() + services.toTypedArray() + lineArgs
        val isTodayFullDay = !applyNowCutoff && midnight.toLocalDate() == now.toLocalDate()

        val list = ArrayList<Departure>()
        val seenKeys = HashSet<String>()
        val metaByKey = HashMap<Pair<Long, Int>, RowOriginMeta>()

        fun processCursor(sql: String, queryArgs: Array<String>, maxAccepted: Int = Int.MAX_VALUE): Int {
            var accepted = 0
            db.rawQuery(sql, queryArgs).use { c ->
                while (c.moveToNext()) {
                    val depSec = c.getLong(0)
                    val rawOp = c.getString(1) ?: ""
                    val rawLine = c.getString(2) ?: ""
                    val isBus = c.getInt(4) == 3
                    val rawHeadsign = c.getString(5) ?: ""
                    val rawPlatform: String? = c.getString(6)
                    val lineNameStr = shorten(rawLine, 10)
                    val headsignStr = tidyHeadsign(rawHeadsign)
                    val tripNo = c.getLong(7)
                    val seq = c.getInt(8)
                    val rowKey = "$tripNo:$seq:$depSec"
                    if (!seenKeys.add(rowKey)) continue

                    val trainType = c.getString(9) ?: ""
                    val stName = c.getString(10) ?: ""
                    val routeId = c.getString(11) ?: ""
                    val tripId = c.getString(12) ?: ""
                    val schedTime = midnight.plusSeconds(depSec)

                    // リアルタイム照会は直近便または当日全日表の現在時刻前後90分のみに限定（大規模駅でも高速）
                    val shouldResolveRt = applyNowCutoff || (
                        isTodayFullDay && abs(Duration.between(now, schedTime).toMinutes()) <= 90L
                    )
                    val rt = if (!shouldResolveRt) {
                        null
                    } else if (isBus) {
                        NishiTokyoBusRealtimeManager.resolveDepartureRealtime(
                            db = db,
                            tripNo = tripNo,
                            seq = seq,
                            routeId = routeId,
                            operator = rawOp,
                            lineName = rawLine,
                            headsign = headsignStr,
                            scheduledTime = schedTime,
                            now = now
                        )
                    } else if (JrEastRealtimeManager.isJrEastRoute(routeId, rawOp, rawLine)) {
                        JrEastRealtimeManager.resolveDepartureRealtime(
                            db = db,
                            tripNo = tripNo,
                            seq = seq,
                            routeId = routeId,
                            operator = rawOp,
                            lineName = rawLine,
                            headsign = headsignStr,
                            scheduledTime = schedTime,
                            now = now,
                            tripIdHint = tripId
                        )
                    } else if (OdptPrivateRailRealtimeManager.isPrivateOdptRoute(routeId, rawOp)) {
                        OdptPrivateRailRealtimeManager.resolveDepartureRealtime(
                            db = db,
                            tripNo = tripNo,
                            seq = seq,
                            routeId = routeId,
                            operator = rawOp,
                            lineName = rawLine,
                            headsign = headsignStr,
                            trainType = trainType,
                            scheduledTime = schedTime,
                            now = now,
                            tripIdHint = tripId
                        )
                    } else null

                    val effectiveTime = rt?.expectedTime ?: schedTime
                    if (applyNowCutoff) {
                        if (!isDepartureStillUpcoming(effectiveTime, now, isBus, seq, rt)) continue
                    }

                    val resolvedCars = PlatformAndCarResolver.resolveCarCount(rawLine.ifBlank { lineNameStr }, trainType, isBus, stName, headsignStr)
                    metaByKey[tripNo to seq] = RowOriginMeta(depSec, routeId, rawHeadsign, stName, rawPlatform, rawLine, tripId)

                    list.add(
                        Departure(
                            operatorLabel = shorten(rawOp, 6),
                            lineName = lineNameStr,
                            lineColor = resolveRouteColor(lineNameStr, c.getInt(3)),
                            headsign = headsignStr,
                            detail = platformText(rawPlatform, isBus),
                            time = effectiveTime,
                            isBus = isBus,
                            tripNo = tripNo,
                            seq = seq,
                            trainType = trainType,
                            platform = "",
                            carCount = resolvedCars,
                            isOrigin = (seq == 1),
                            isRealtime = rt?.isRealtime == true,
                            delayMinutes = rt?.delayMinutes ?: 0,
                            scheduledTime = if (rt != null) schedTime else null,
                            realtimeVehicleStatus = rt?.vehicleStatusText ?: "",
                            realtimeAlertText = rt?.alertText,
                            vehicleLabel = rt?.vehicleLabel ?: ""
                        )
                    )
                    accepted++
                    if (accepted >= maxAccepted) break
                }
            }
            return accepted
        }

        // 1. 現在時刻以降の本命クエリ
        //    大規模複数ID駅（新宿12ID・渋谷9ID等）で IN(...) + ORDER BY による全時間帯スキャン＆TEMP B-TREEを避けるため、
        //    直近発車表示ではまず2時間ウィンドウを高速取得（新宿: 840ms -> 8ms）し、不足時のみ駅ID別インデックス順で後続を補完する。
        if (!applyNowCutoff) {
            val fullDaySql = """
                SELECT st.dep_sec, r.operator, r.name, r.color, r.route_type,
                       COALESCE(st.headsign, t.headsign), s.platform,
                       st.trip, st.seq, $trainTypeColumn, s.name, t.route_id, t.trip_id
                FROM stop_times st
                JOIN trips t ON t.trip_no = st.trip
                JOIN routes r ON r.route_id = t.route_id
                JOIN stops s ON s.stop_id = st.stop_id
                WHERE st.station_id IN ($stationPlaceholders) AND st.can_board = 1
                  AND st.dep_sec >= $minSec
                  $kindFilterSql
                  AND t.service_id IN ($placeholders)
                  $chuoConflictFilterSql
                  $lineCondition
                ORDER BY st.dep_sec
                LIMIT $limit
            """.trimIndent()
            processCursor(fullDaySql, args)
        } else {
            val targetBuffer = limit + 16
            val fastWindowEnd = minSec + 7200L
            val fastSqlLimit = maxOf(limit * 2 + 24, 80)
            val fastUpcomingSql = """
                SELECT st.dep_sec, r.operator, r.name, r.color, r.route_type,
                       COALESCE(st.headsign, t.headsign), s.platform,
                       st.trip, st.seq, $trainTypeColumn, s.name, t.route_id, t.trip_id
                FROM stop_times st
                JOIN trips t ON t.trip_no = st.trip
                JOIN routes r ON r.route_id = t.route_id
                JOIN stops s ON s.stop_id = st.stop_id
                WHERE st.station_id IN ($stationPlaceholders) AND st.can_board = 1
                  AND st.dep_sec >= $minSec AND st.dep_sec < $fastWindowEnd
                  $kindFilterSql
                  AND t.service_id IN ($placeholders)
                  $chuoConflictFilterSql
                  $lineCondition
                ORDER BY st.dep_sec
                LIMIT $fastSqlLimit
            """.trimIndent()
            val fastAccepted = processCursor(fastUpcomingSql, args, maxAccepted = targetBuffer)

            // 閑散路線・深夜帯などで2時間以内に十分集まらなかった場合のみ後続を取得
            // station_id = ? の個別クエリで idx_board(station_id, dep_sec) をソート無しで直読する
            if (fastAccepted < limit + 8) {
                val perStationLimit = maxOf((limit - fastAccepted) * 2 + 20, 60)
                val singleStationSql = """
                    SELECT st.dep_sec, r.operator, r.name, r.color, r.route_type,
                           COALESCE(st.headsign, t.headsign), s.platform,
                           st.trip, st.seq, $trainTypeColumn, s.name, t.route_id, t.trip_id
                    FROM stop_times st
                    JOIN trips t ON t.trip_no = st.trip
                    JOIN routes r ON r.route_id = t.route_id
                    JOIN stops s ON s.stop_id = st.stop_id
                    WHERE st.station_id = ? AND st.can_board = 1
                      AND st.dep_sec >= $fastWindowEnd
                      $kindFilterSql
                      AND t.service_id IN ($placeholders)
                      $chuoConflictFilterSql
                      $lineCondition
                    ORDER BY st.dep_sec
                    LIMIT $perStationLimit
                """.trimIndent()
                val tailBaseArgs = services.toTypedArray() + lineArgs
                for (sid in stationIds) {
                    processCursor(singleStationSql, arrayOf(sid) + tailBaseArgs, maxAccepted = perStationLimit)
                }
            }
        }

        // 2. 遅延列車・発車直後便のルックバッククエリ（新鮮な遅延フィードがある時のみ長距離ルックバックを実行）
        if (includeDelayedLookback && applyNowCutoff) {
            val hasBusDelayFeed = (kind?.lowercase() != "rail") && NishiTokyoBusRealtimeManager.hasFreshDelayFeed()
            val hasRailDelayFeed = (kind?.lowercase() != "bus") && (
                JrEastRealtimeManager.hasFreshDelayFeed(now) ||
                    OdptPrivateRailRealtimeManager.hasFreshDelayFeed(now)
                )
            val lookbackSpec = resolveLookbackWindowsSec(
                kind = kind,
                hasBusDelayFeed = hasBusDelayFeed,
                hasRailDelayFeed = hasRailDelayFeed
            )
            val floorSec = if (isYesterdayLateNight) 82800L else 0L
            val busMinSec = maxOf(floorSec, minSec - lookbackSpec.busLookbackSec)
            val railMinSec = maxOf(floorSec, minSec - lookbackSpec.railLookbackSec)
            val lookbackSql = """
                SELECT st.dep_sec, r.operator, r.name, r.color, r.route_type,
                       COALESCE(st.headsign, t.headsign), s.platform,
                       st.trip, st.seq, $trainTypeColumn, s.name, t.route_id, t.trip_id
                FROM stop_times st
                JOIN trips t ON t.trip_no = st.trip
                JOIN routes r ON r.route_id = t.route_id
                JOIN stops s ON s.stop_id = st.stop_id
                WHERE st.station_id IN ($stationPlaceholders) AND st.can_board = 1
                  AND st.dep_sec < $minSec
                  AND (st.dep_sec >= $railMinSec OR (r.route_type = 3 AND st.dep_sec >= $busMinSec))
                  $kindFilterSql
                  AND t.service_id IN ($placeholders)
                  $chuoConflictFilterSql
                  $lineCondition
                ORDER BY st.dep_sec DESC
                LIMIT ${lookbackSpec.sqlLimit}
            """.trimIndent()
            processCursor(lookbackSql, args)
        }

        // 重複統合（中央線直通・併結特急・同一発車）を先に行ってから limit 件を切り出し、
        // 最終表示する便に対してのみ始発判定・番線解決を一括実行する
        val merged = deduplicateChuoDepartures(mergeCoupledChuoDepartures(list))
            .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
            .sortedBy { it.time }
        val sliced = if (applyNowCutoff) merged.take(limit) else merged
        return finalizeDeparturesBatch(
            departures = sliced,
            metaByKey = metaByKey,
            stationIds = stationIds,
            services = services,
            boundTimeWindow = applyNowCutoff
        )
    }

    // 便の全停留所(経由地)と時刻。乗る停留所までは出発時刻、それ以降は到着時刻
    fun tripStops(d: Departure): List<TripStop> {
        val rows = ArrayList<RawStop>()
        db.rawQuery(
            """
            SELECT st.seq, s.name, s.platform, st.arr_sec, st.dep_sec
            FROM stop_times st
            JOIN stops s ON s.stop_id = st.stop_id
            WHERE st.trip = ${d.tripNo}
            ORDER BY st.seq
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                rows.add(
                    RawStop(c.getInt(0), c.getString(1) ?: "", c.getString(2), c.getInt(3), c.getInt(4))
                )
            }
        }
        val boardDep = rows.firstOrNull { it.seq == d.seq }?.dep ?: return emptyList()
        val baseBoardTime = d.scheduledTime ?: d.time
        val midnight = baseBoardTime.minusSeconds(boardDep.toLong())

        // GTFS(東京〜高尾)とJR中央本線シード(大月〜高尾〜東京)の直通列車について、高尾を跨ぐ停車駅リストを結合
        if (hasGtfsChuoRapid && !d.isBus && d.lineName.contains("中央") && !d.lineName.contains("総武") && !d.lineName.contains("特急")) {
            runCatching {
                stitchChuoThroughStops(d, rows, midnight.toLocalDate())
            }
        }

        val rtDetail = if (d.isBus) {
            NishiTokyoBusRealtimeManager.resolveTripDetailRealtime(db, d.tripNo, LocalDateTime.now())
        } else if (OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", d.operatorLabel)) {
            OdptPrivateRailRealtimeManager.resolveTripDetailRealtime(
                db = db,
                tripNo = d.tripNo,
                now = LocalDateTime.now(),
                boardSeq = d.seq,
                boardScheduledTime = baseBoardTime
            )
        } else {
            JrEastRealtimeManager.resolveTripDetailRealtime(
                db = db,
                tripNo = d.tripNo,
                now = LocalDateTime.now(),
                lineNameHint = d.lineName,
                boardSeq = d.seq,
                boardScheduledTime = baseBoardTime
            )
        }
        // 発車標の遅延分数と詳細停車時刻の遅延秒数が食い違って「22:50(打消) 22:50(赤)」になる不具合を防止
        val rawDelaySec = when {
            rtDetail != null && kotlin.math.abs(rtDetail.first) >= 60 -> rtDetail.first
            d.isRealtime && d.delayMinutes != 0 -> d.delayMinutes * 60
            else -> 0
        }
        val (delayMin, delaySec) = normalizeRealtimeDelay(rawDelaySec)
        val currentVehicleSeq = rtDetail?.second ?: 0
        val currentVehicleStatus = rtDetail?.third ?: ""
        val isRt = d.isRealtime || rtDetail != null

        val firstStopName = rows.firstOrNull()?.name.orEmpty()
        val lastStopName = rows.lastOrNull()?.name.orEmpty()
        return rows.map { r ->
            val sec = if (r.seq <= d.seq) r.dep else r.arr
            val plat = PlatformAndCarResolver.resolvePlatform(
                stationName = r.name,
                lineName = d.lineName,
                headsign = d.headsign,
                rawPlatform = r.platform,
                isBus = d.isBus,
                seq = r.seq,
                tripNo = d.tripNo,
                fromName = firstStopName,
                toName = lastStopName
            )
            val schedTime = midnight.plusSeconds(sec.toLong())
            val expectedTime = if (isRt && delaySec != 0) schedTime.plusSeconds(delaySec.toLong()) else schedTime
            TripStop(
                seq = r.seq,
                name = r.name,
                platform = plat,
                time = expectedTime,
                scheduledTime = if (isRt) schedTime else null,
                delayMinutes = delayMin,
                isRealtime = isRt,
                isVehicleHere = isRt && currentVehicleSeq == r.seq && currentVehicleSeq > 0,
                vehicleStatusLabel = if (isRt && currentVehicleSeq == r.seq) currentVehicleStatus else ""
            )
        }
    }

    /**
     * GTFS（東京〜高尾）の便と中央本線直通データ（大月〜高尾〜東京）が同一列車の場合、
     * 高尾以西（大月〜相模湖）の経由駅を先頭または末尾にシームレスに結合する。
     */
    private fun stitchChuoThroughStops(d: Departure, rows: ArrayList<RawStop>, serviceDate: LocalDate) {
        if (rows.size < 2) return
        val services = activeServices(serviceDate)
        if (services.isEmpty()) return
        val servicePlaceholders = services.joinToString(",") { "?" }
        val serviceArgs = services.toTypedArray()

        val firstStop = rows.first()
        val lastStop = rows.last()

        // 1. 上り直通便: GTFS側で高尾始発として収録されている東京方面行きの便に、大月〜相模湖の前経由地を結合
        if (firstStop.name == "高尾" && lastStop.name != "高尾") {
            val takaoDep = firstStop.dep
            val endName = lastStop.name
            val endArr = lastStop.arr

            val sql = """
                SELECT st_takao.trip, st_takao.seq, st_takao.arr_sec, st_takao.dep_sec, st_end.arr_sec
                FROM trips t
                JOIN stop_times st_takao ON st_takao.trip = t.trip_no AND st_takao.station_id = 'JR_CHUO_EXT:ST_24'
                JOIN stop_times st_end ON st_end.trip = t.trip_no
                JOIN stops s_end ON s_end.stop_id = st_end.stop_id AND s_end.name = ?
                WHERE t.route_id = 'JR_CHUO_EXT:CHUO_MAIN'
                  AND t.service_id IN ($servicePlaceholders)
                  AND st_takao.seq > 1
                  AND st_end.seq > st_takao.seq
            """.trimIndent()

            var matchedExtTrip = -1L
            var matchedTakaoSeq = -1
            var bestScore = Int.MAX_VALUE

            db.rawQuery(sql, arrayOf(endName) + serviceArgs).use { c ->
                while (c.moveToNext()) {
                    val extTrip = c.getLong(0)
                    val extTakaoSeq = c.getInt(1)
                    val extTakaoArr = c.getInt(2)
                    val extTakaoDep = c.getInt(3)
                    val extEndArr = c.getInt(4)
                    if (takaoDep in (extTakaoArr - 180)..(extTakaoDep + 480) && abs(endArr - extEndArr) <= 360) {
                        val score = abs(endArr - extEndArr) * 2 + abs(takaoDep - extTakaoDep)
                        if (score < bestScore && !hasCloserGtfsUpTrip(d.tripNo, endName, extTakaoArr, extTakaoDep, extEndArr, score, servicePlaceholders, serviceArgs)) {
                            bestScore = score
                            matchedExtTrip = extTrip
                            matchedTakaoSeq = extTakaoSeq
                        }
                    }
                }
            }

            if (matchedExtTrip != -1L && matchedTakaoSeq > 1) {
                val preStops = ArrayList<RawStop>()
                db.rawQuery(
                    """
                    SELECT st.seq, s.name, s.platform, st.arr_sec, st.dep_sec
                    FROM stop_times st
                    JOIN stops s ON s.stop_id = st.stop_id
                    WHERE st.trip = $matchedExtTrip AND st.seq < $matchedTakaoSeq
                    ORDER BY st.seq
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        preStops.add(RawStop(c.getInt(0), c.getString(1) ?: "", c.getString(2), c.getInt(3), c.getInt(4)))
                    }
                }
                if (preStops.isNotEmpty()) {
                    val baseSeq = firstStop.seq - preStops.size
                    val remapped = preStops.mapIndexed { idx, r ->
                        RawStop(baseSeq + idx, r.name, r.platform, r.arr, r.dep)
                    }
                    rows.addAll(0, remapped)
                }
            }
            return
        }

        // 2. 下り直通便: GTFS側で高尾終着となっている大月・河口湖方面行きの便に、相模湖〜大月の後続駅を結合
        if (lastStop.name == "高尾" && firstStop.name != "高尾") {
            val startName = firstStop.name
            val startDep = firstStop.dep
            val takaoArr = lastStop.arr
            val isExplicitThroughDest = d.headsign.contains("大月") || d.headsign.contains("河口湖") || d.headsign.contains("甲府")

            val sql = """
                SELECT st_takao.trip, st_takao.seq, st_start.dep_sec, st_takao.arr_sec, st_takao.dep_sec
                FROM trips t
                JOIN stop_times st_takao ON st_takao.trip = t.trip_no AND st_takao.station_id = 'JR_CHUO_EXT:ST_24'
                JOIN stop_times st_start ON st_start.trip = t.trip_no
                JOIN stops s_start ON s_start.stop_id = st_start.stop_id AND s_start.name = ?
                WHERE t.route_id = 'JR_CHUO_EXT:CHUO_MAIN'
                  AND t.service_id IN ($servicePlaceholders)
                  AND st_takao.seq > st_start.seq
            """.trimIndent()

            var matchedExtTrip = -1L
            var matchedTakaoSeq = -1
            var bestScore = Int.MAX_VALUE
            val maxDiff = if (isExplicitThroughDest) 600 else 240

            db.rawQuery(sql, arrayOf(startName) + serviceArgs).use { c ->
                while (c.moveToNext()) {
                    val extTrip = c.getLong(0)
                    val extTakaoSeq = c.getInt(1)
                    val extStartDep = c.getInt(2)
                    val extTakaoArr = c.getInt(3)
                    if (abs(takaoArr - extTakaoArr) <= maxDiff && abs(startDep - extStartDep) <= maxDiff) {
                        val score = abs(startDep - extStartDep) * 2 + abs(takaoArr - extTakaoArr)
                        if (score < bestScore) {
                            bestScore = score
                            matchedExtTrip = extTrip
                            matchedTakaoSeq = extTakaoSeq
                        }
                    }
                }
            }

            if (matchedExtTrip != -1L && matchedTakaoSeq > 0) {
                val postStops = ArrayList<RawStop>()
                db.rawQuery(
                    """
                    SELECT st.seq, s.name, s.platform, st.arr_sec, st.dep_sec
                    FROM stop_times st
                    JOIN stops s ON s.stop_id = st.stop_id
                    WHERE st.trip = $matchedExtTrip AND st.seq > $matchedTakaoSeq
                    ORDER BY st.seq
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        postStops.add(RawStop(c.getInt(0), c.getString(1) ?: "", c.getString(2), c.getInt(3), c.getInt(4)))
                    }
                }
                if (postStops.isNotEmpty()) {
                    val baseSeq = lastStop.seq + 1
                    for (idx in postStops.indices) {
                        val r = postStops[idx]
                        rows.add(RawStop(baseSeq + idx, r.name, r.platform, r.arr, r.dep))
                    }
                }
            }
            return
        }

        // 3. 大月〜相模湖から乗車した東京行き直通便(JR_CHUO_EXT:CHUO_MAIN)について、高尾以東の時刻をGTFSの正確な時刻に同期
        val takaoIdx = rows.indexOfFirst { it.name == "高尾" }
        if (d.lineName == "中央本線" && takaoIdx > 0 && lastStop.name == "東京" && d.seq <= rows[takaoIdx].seq) {
            val extTakaoArr = rows[takaoIdx].arr
            val extTakaoDep = rows[takaoIdx].dep
            val extTokyoArr = lastStop.arr
            val sql = """
                SELECT t.trip_no, st_takao.dep_sec, st_end.arr_sec
                FROM trips t
                JOIN routes r ON r.route_id = t.route_id
                JOIN stop_times st_takao ON st_takao.trip = t.trip_no AND st_takao.seq = 1
                JOIN stops s_takao ON s_takao.stop_id = st_takao.stop_id AND s_takao.name = '高尾'
                JOIN stop_times st_end ON st_end.trip = t.trip_no
                JOIN stops s_end ON s_end.stop_id = st_end.stop_id AND s_end.name = '東京'
                WHERE substr(t.route_id, 1, 12) != 'JR_CHUO_EXT:'
                  AND (r.name LIKE '%中央線%' OR r.name LIKE '%中央快速%')
                  AND r.name NOT LIKE '%総武%'
                  AND t.service_id IN ($servicePlaceholders)
            """.trimIndent()
            var bestGtfsTrip = -1L
            var bestScore = Int.MAX_VALUE
            db.rawQuery(sql, serviceArgs).use { c ->
                while (c.moveToNext()) {
                    val gTrip = c.getLong(0)
                    val gTakaoDep = c.getInt(1)
                    val gTokyoArr = c.getInt(2)
                    if (gTakaoDep in (extTakaoArr - 180)..(extTakaoDep + 480) && abs(gTokyoArr - extTokyoArr) <= 360) {
                        val score = abs(gTokyoArr - extTokyoArr) * 2 + abs(gTakaoDep - extTakaoDep)
                        if (score < bestScore) {
                            bestScore = score
                            bestGtfsTrip = gTrip
                        }
                    }
                }
            }
            if (bestGtfsTrip != -1L) {
                val gtfsStops = ArrayList<RawStop>()
                db.rawQuery(
                    """
                    SELECT st.seq, s.name, s.platform, st.arr_sec, st.dep_sec
                    FROM stop_times st
                    JOIN stops s ON s.stop_id = st.stop_id
                    WHERE st.trip = $bestGtfsTrip
                    ORDER BY st.seq
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        gtfsStops.add(RawStop(c.getInt(0), c.getString(1) ?: "", c.getString(2), c.getInt(3), c.getInt(4)))
                    }
                }
                if (gtfsStops.size >= 2 && gtfsStops.first().name == "高尾") {
                    val takaoRow = rows[takaoIdx]
                    while (rows.size > takaoIdx) {
                        rows.removeAt(rows.size - 1)
                    }
                    val baseSeq = takaoRow.seq
                    rows.add(RawStop(baseSeq, "高尾", gtfsStops.first().platform ?: takaoRow.platform, takaoRow.arr, gtfsStops.first().dep))
                    for (i in 1 until gtfsStops.size) {
                        val g = gtfsStops[i]
                        rows.add(RawStop(baseSeq + i, g.name, g.platform, g.arr, g.dep))
                    }
                }
            }
        }
    }

    // 同じ直通列車に対して、より時刻が近い別のGTFS便が存在するか判定(高尾始発列車への誤結合を防止)
    private fun hasCloserGtfsUpTrip(
        currentTripNo: Long,
        endName: String,
        extTakaoArr: Int,
        extTakaoDep: Int,
        extEndArr: Int,
        currentScore: Int,
        servicePlaceholders: String,
        serviceArgs: Array<String>
    ): Boolean {
        val sql = """
            SELECT t.trip_no, st_takao.dep_sec, st_end.arr_sec
            FROM trips t
            JOIN routes r ON r.route_id = t.route_id
            JOIN stop_times st_takao ON st_takao.trip = t.trip_no AND st_takao.seq = 1
            JOIN stops s_takao ON s_takao.stop_id = st_takao.stop_id AND s_takao.name = '高尾'
            JOIN stop_times st_end ON st_end.trip = t.trip_no
            JOIN stops s_end ON s_end.stop_id = st_end.stop_id AND s_end.name = ?
            WHERE substr(t.route_id, 1, 12) != 'JR_CHUO_EXT:'
              AND t.trip_no != $currentTripNo
              AND (r.name LIKE '%中央線%' OR r.name LIKE '%中央快速%')
              AND r.name NOT LIKE '%総武%'
              AND t.service_id IN ($servicePlaceholders)
              AND st_takao.dep_sec BETWEEN ${extTakaoArr - 180} AND ${extTakaoDep + 480}
        """.trimIndent()
        db.rawQuery(sql, arrayOf(endName) + serviceArgs).use { c ->
            while (c.moveToNext()) {
                val otherTakaoDep = c.getInt(1)
                val otherEndArr = c.getInt(2)
                if (abs(otherEndArr - extEndArr) <= 360) {
                    val otherScore = abs(otherEndArr - extEndArr) * 2 + abs(otherTakaoDep - extTakaoDep)
                    if (otherScore < currentScore) return true
                }
            }
        }
        return false
    }

    private class RawStop(
        val seq: Int,
        val name: String,
        val platform: String?,
        val arr: Int,
        val dep: Int
    )
    // 長い名前を「…」で切る
    private fun shorten(s: String, max: Int): String =
        if (s.length > max) s.take(max - 1) + "…" else s

    // 「市街地循環(市街地循環)」のように同じ語が重なっているときは1つにする
    private fun tidyHeadsign(h: String): String {
        val open = h.indexOf('(')
        if (open > 0 && h.endsWith(")")) {
            val base = h.substring(0, open)
            val inner = h.substring(open + 1, h.length - 1)
            if (base == inner) return base
        }
        return h
    }

    // のりば番号(空と「0」は表示しない)
    private fun platformText(platform: String?, isBus: Boolean): String {
        if (platform.isNullOrBlank() || platform == "0") return ""
        return if (isBus) "${platform}番のりば" else "${platform}番線"
    }
}

/**
 * 遅延秒数を表示用の (delayMinutes, effectiveDelaySeconds) に正規化する。
 * - ±59秒以内の微小なズレは「定刻 (0分, 0秒)」とし、「定刻通り運行中」なのに
 *   同じ時刻へ打ち消し線＋赤文字（例: 22:50打消 → 22:50赤）が表示されるのを防ぐ。
 * - ±60秒以上は表示分数と HH:mm 時刻変化が必ず一致するよう分単位へ揃える。
 */
internal fun normalizeRealtimeDelay(delaySeconds: Int): Pair<Int, Int> {
    if (kotlin.math.abs(delaySeconds) < 60) return 0 to 0
    val delayMin = kotlin.math.round(delaySeconds / 60.0).toInt()
    if (delayMin == 0) return 0 to 0
    return delayMin to (delayMin * 60)
}

internal data class LookbackWindowSpec(
    val railLookbackSec: Long,
    val busLookbackSec: Long,
    val sqlLimit: Int
)

/**
 * 遅延列車・バス探索用ルックバック幅を決定する。
 * - 新鮮な遅延フィードがある場合は鉄道30分・バス60分まで遡り遅延便を取りこぼさない。
 * - オフラインまたは遅延フィード非アクティブ時は発車猶予枠（鉄道60秒・バス120秒、上限24件）のみに絞り、
 *   最大350行の不要スキャン＆リアルタイム照合を完全に回避する。
 */
internal fun resolveLookbackWindowsSec(
    kind: String?,
    hasBusDelayFeed: Boolean,
    hasRailDelayFeed: Boolean
): LookbackWindowSpec {
    val effectiveBus = (kind?.lowercase() != "rail") && hasBusDelayFeed
    val effectiveRail = (kind?.lowercase() != "bus") && hasRailDelayFeed
    return LookbackWindowSpec(
        railLookbackSec = if (effectiveRail) 1800L else 60L,
        busLookbackSec = if (effectiveBus) 3600L else 120L,
        sqlLimit = if (effectiveBus || effectiveRail) 350 else 24
    )
}

internal fun isDepartureStillUpcoming(
    effectiveTime: LocalDateTime,
    now: LocalDateTime,
    isBus: Boolean,
    seq: Int,
    rt: NishiTokyoBusRealtimeManager.DepartureRealtimeStatus?
): Boolean {
    // 鉄道（列車）は定刻・遅延反映後いずれの場合も、発車予定時刻の分を過ぎた時点（59秒超経過）で出発済みとする。
    // ODPT / GTFS-RT のポーリング遅延で「当該駅停車中（currentStopSeq == seq）」等が残っていても、
    // 定刻発車済みの列車を2〜3分間「今すぐ」と誤表示し続けないようにする。
    // （実際に遅延している列車は effectiveTime = scheduledTime + delaySeconds 自体が未来側へ動くため問題なく残る）
    if (!isBus) {
        return !effectiveTime.isBefore(now.minusSeconds(59L))
    }
    // バスのみ、GTFS-RT実測で明らかに手前の停留所を走行中（currentStopSeq < seq）かつ120秒以内の場合のみ猶予を残す
    val busStrictlyApproaching = rt != null &&
        rt.currentStopSeq in 1 until seq &&
        !effectiveTime.isBefore(now.minusSeconds(120L))
    if (busStrictlyApproaching) return true
    return !effectiveTime.isBefore(now.minusSeconds(59L))
}

internal fun isSameStationProximity(
    anchorLat: Double,
    anchorLon: Double,
    candLat: Double,
    candLon: Double,
    maxMeters: Int = 1000
): Boolean {
    if ((anchorLat == 0.0 && anchorLon == 0.0) || (candLat == 0.0 && candLon == 0.0)) return true
    return calcDistanceMeters(anchorLat, anchorLon, candLat, candLon) <= maxMeters
}

internal fun inferOperatorFromStationId(stationId: String): String? {
    val lower = stationId.lowercase(Locale.ROOT)
    return when {
        lower.startsWith("jr_central") || lower.contains("jr-central") || lower.contains("jrcentral") ||
                lower.contains("centraljapanrailway") -> "JR東海"
        lower.startsWith("jr_") || lower.contains("jr-east") || lower.contains("jreast") ||
                lower.startsWith("jr:") || lower.contains(":jr") || lower.contains("eastjapanrailway") -> "JR東日本"
        lower.contains("tokyometro") || lower.contains("tokyo_metro") -> "東京メトロ"
        lower.contains("toei") -> "東京都交通局"
        lower.contains("seibu") -> "西武鉄道"
        lower.contains("tobu") -> "東武鉄道"
        lower.contains("tokyu") -> "東急電鉄"
        lower.contains("odakyu") -> "小田急電鉄"
        lower.contains("keio") -> "京王電鉄"
        lower.contains("keikyu") -> "京浜急行電鉄"
        lower.contains("keisei") -> "京成電鉄"
        lower.contains("sotetsu") -> "相模鉄道"
        else -> null
    }
}
