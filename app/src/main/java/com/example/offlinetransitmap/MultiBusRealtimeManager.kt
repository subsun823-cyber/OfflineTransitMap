package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 西東京バス・京王バス・神奈中バスの3社を統合管理するマルチバス リアルタイムエンジン。
 *
 * - 京王バス: ODPT GTFS-Realtime (`odpt_KeioBus_AllLines_vehicle` / `trip_update` / `alert`)
 *   ＋ `timetable.db` (`GTFS_KEIO_BUS:`) の系統名・行先・停留所名照合
 * - 神奈中バス: ODPT バスロケーション (`odpt:Bus?odpt:operator=odpt.Operator:Kanachu`)
 *   ＋ GTFS-RT フォールバック ＋ `timetable.db` (`ODPT_KANACHU_BUS:`) の系統・停留所照合
 * - 128kbps 低速回線最適化:
 *   1) 地図表示位置／現在地が含まれる運行エリアの事業者のみを自動選択して取得
 *   2) 成功エンドポイントキャッシュ＋401/403/404バックオフで無駄な往復を排除
 *   3) 帯域に応じた並列数（128kbps時は2並列）＋ alert フィード10分間引きで高速同期
 */
object MultiBusRealtimeManager {

    private const val TAG = "MultiBusRT"
    private const val CACHE_SUBDIR = "gtfs_rt_multi_bus"
    private const val LIVE_FETCH_MIN_INTERVAL_MS = 45_000L
    private const val ALERT_LOW_BW_INTERVAL_MS = 10 * 60_000L
    private const val ENDPOINT_FAILURE_BACKOFF_MS = 15 * 60_000L
    private const val LIVE_FEED_MAX_AGE_SECONDS = 900L // 15分

    const val OP_NISHITOKYO = "nishitokyo"
    const val OP_KEIO = "keio"
    const val OP_KANACHU = "kanachu"
    val ALL_OPERATORS: Set<String> = setOf(OP_NISHITOKYO, OP_KEIO, OP_KANACHU)

    data class BusAreaBounds(
        val operatorKey: String,
        val south: Double,
        val north: Double,
        val west: Double,
        val east: Double
    ) {
        fun contains(lat: Double, lon: Double, marginDeg: Double = 0.02): Boolean =
            lat in (south - marginDeg)..(north + marginDeg) &&
                lon in (west - marginDeg)..(east + marginDeg)
    }

    val OPERATOR_BOUNDS: List<BusAreaBounds> = listOf(
        // 西東京バス（八王子・高尾・青梅・あきる野・五日市・奥多摩）
        BusAreaBounds(OP_NISHITOKYO, south = 35.56, north = 35.88, west = 138.96, east = 139.44),
        // 京王バス（新宿・渋谷・中野・調布・府中・多摩・日野・八王子・高尾）
        BusAreaBounds(OP_KEIO, south = 35.54, north = 35.75, west = 139.22, east = 139.74),
        // 神奈中バス（町田・八王子南部・橋本・相模原・厚木・横浜・湘南・平塚・小田原）
        BusAreaBounds(OP_KANACHU, south = 35.20, north = 35.655, west = 139.08, east = 139.68)
    )

    data class BusOperatorStatusSummary(
        val operatorKey: String,
        val operatorName: String,
        val areaLabel: String,
        val accentColorHex: String,
        val focusLatLon: Pair<Double, Double>,
        val focusLabel: String,
        val activeCount: Int,
        val delayedCount: Int,
        val alertText: String? = null
    )

    internal data class KanachuOdptBusRecord(
        val vehicleId: String,
        val vehicleLabel: String,
        val routeId: String,
        val routePatternId: String,
        val fromStopPoleId: String,
        val toStopPoleId: String,
        val lat: Double,
        val lon: Double,
        val bearing: Float,
        val progress: Double, // 0.0..1.0
        val delaySeconds: Int,
        val updatedEpochSec: Long
    )

    internal data class BusDbMetadata(
        val routesByCleanId: Map<String, String> = emptyMap(),
        val routeNameByCleanTripId: Map<String, String> = emptyMap(),
        val routeNameByTripTail: Map<String, String> = emptyMap(),
        val headsignByCleanRouteId: Map<String, String> = emptyMap(),
        val headsignByCleanTripId: Map<String, String> = emptyMap(),
        val headsignByTripTail: Map<String, String> = emptyMap(),
        val stopsByCleanId: Map<String, String> = emptyMap()
    )

    // フィード状態キャッシュ
    @Volatile
    private var initialized = false

    @Volatile
    private var keioVehicleFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage? = null

    @Volatile
    private var keioTripUpdateFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage? = null

    @Volatile
    private var keioAlertFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage? = null

    @Volatile
    private var keioFeedUpdatedAtMs: Long = 0L

    @Volatile
    private var kanachuOdptBuses: List<KanachuOdptBusRecord> = emptyList()

    @Volatile
    private var kanachuVehicleFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage? = null

    @Volatile
    private var kanachuTripUpdateFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage? = null

    @Volatile
    private var kanachuFeedUpdatedAtMs: Long = 0L

    @Volatile
    private var lastFetchMs: Long = 0L

    @Volatile
    private var lastKeioAlertFetchMs: Long = 0L

    @Volatile
    var lastFetchStatus: String = ""
        private set

    @Volatile
    private var keioDbMeta: BusDbMetadata? = null

    @Volatile
    private var kanachuDbMeta: BusDbMetadata? = null

    private val preferredEndpoints = ConcurrentHashMap<String, Pair<String, String>>()
    private val failedBackoffUntilMs = ConcurrentHashMap<String, Long>()
    private val lock = Any()

    // =========================================================================
    // 1. 128kbps 向け 運行エリア自動選択（Pure Kotlin）
    // =========================================================================

    /**
     * 帯域と地図表示位置／現在地から、今回リアルタイム受信すべきバス事業者を決定する。
     * - 通常回線: 3社すべて（西東京・京王・神奈中）
     * - 128kbps 低速回線: 表示位置が含まれる運行エリアの事業者のみを受信（通信量を最大 1/3 に削減）
     */
    internal fun resolveActiveBusOperatorsForViewport(
        centerLat: Double?,
        centerLon: Double?,
        isLowBandwidth: Boolean
    ): Set<String> {
        if (!isLowBandwidth) {
            return setOf(OP_NISHITOKYO, OP_KEIO, OP_KANACHU)
        }
        if (centerLat == null || centerLon == null || !centerLat.isFinite() || !centerLon.isFinite()) {
            return setOf(OP_NISHITOKYO, OP_KEIO)
        }
        val matched = LinkedHashSet<String>(3)
        for (b in OPERATOR_BOUNDS) {
            if (b.contains(centerLat, centerLon)) {
                matched.add(b.operatorKey)
            }
        }
        return matched
    }

    // =========================================================================
    // 2. キャッシュ初期化 & ライブ並列取得
    // =========================================================================

    private fun cacheDir(context: Context): File = File(context.filesDir, CACHE_SUBDIR)

    fun ensureInitialized(context: Context) {
        NishiTokyoBusRealtimeManager.ensureInitialized(context)
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            loadLocalCaches(context)
            initialized = true
        }
    }

    fun invalidateCache() {
        synchronized(lock) {
            keioDbMeta = null
            kanachuDbMeta = null
        }
        NishiTokyoBusRealtimeManager.invalidateCache()
    }

    private fun loadLocalCaches(context: Context) {
        val dir = cacheDir(context)
        if (!dir.exists()) return
        runCatching {
            val f = File(dir, "keio_vehicle.pb")
            if (f.isFile && f.length() >= 10) {
                keioVehicleFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(f.readBytes())
                keioFeedUpdatedAtMs = f.lastModified()
            }
        }
        runCatching {
            val f = File(dir, "keio_trip_update.pb")
            if (f.isFile && f.length() >= 10) {
                keioTripUpdateFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(f.readBytes())
            }
        }
        runCatching {
            val f = File(dir, "keio_alert.pb")
            if (f.isFile && f.length() >= 10) {
                keioAlertFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(f.readBytes())
            }
        }
        runCatching {
            val f = File(dir, "kanachu_bus.json")
            if (f.isFile && f.length() >= 10) {
                kanachuOdptBuses = parseKanachuOdptBusJson(f.readText(Charsets.UTF_8))
                kanachuFeedUpdatedAtMs = f.lastModified()
            }
        }
        runCatching {
            val f = File(dir, "kanachu_vehicle.pb")
            if (f.isFile && f.length() >= 10) {
                kanachuVehicleFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(f.readBytes())
                kanachuFeedUpdatedAtMs = maxOf(kanachuFeedUpdatedAtMs, f.lastModified())
            }
        }
        runCatching {
            val f = File(dir, "kanachu_trip_update.pb")
            if (f.isFile && f.length() >= 10) {
                kanachuTripUpdateFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(f.readBytes())
            }
        }
    }

    /**
     * 西東京バス・京王バス・神奈中バスのライブデータを帯域制御付き並列で取得する。
     */
    fun fetchLiveFeeds(
        context: Context,
        standardApiKey: String? = null,
        challengeApiKey: String? = null,
        centerLat: Double? = null,
        centerLon: Double? = null,
        forceRefresh: Boolean = false,
        enabledOperators: Set<String> = ALL_OPERATORS
    ): Boolean {
        ensureInitialized(context)
        if (enabledOperators.isEmpty()) {
            lastFetchStatus = "バス表示OFF（全事業者非表示）"
            return false
        }
        val stdKey = standardApiKey?.trim().orEmpty()
        val chKey = challengeApiKey?.trim().orEmpty()
        if (stdKey.isEmpty() && chKey.isEmpty()) {
            lastFetchStatus = "バスライブ未取得（ODPT APIキー設定で自動受信）"
            return false
        }

        val nowMs = System.currentTimeMillis()
        if (forceRefresh) {
            failedBackoffUntilMs.clear()
        } else if (lastFetchMs > 0L && (nowMs - lastFetchMs) < LIVE_FETCH_MIN_INTERVAL_MS) {
            return false
        }
        lastFetchMs = nowMs

        val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(context)
        val viewportOps = if (forceRefresh) {
            ALL_OPERATORS
        } else {
            resolveActiveBusOperatorsForViewport(centerLat, centerLon, lowBw)
        }
        val activeOps = viewportOps.intersect(enabledOperators)
        if (activeOps.isEmpty()) {
            return false
        }

        val dir = cacheDir(context).apply { mkdirs() }
        val anySuccess = AtomicBoolean(false)
        val maxWorkers = LowBandwidthHttpHelper.computeMaxConcurrentFetches(lowBw)
        val pool = Executors.newFixedThreadPool(minOf(activeOps.size, maxWorkers).coerceAtLeast(1))
        try {
            val tasks = ArrayList<Callable<Boolean>>(3)
            if (OP_NISHITOKYO in activeOps && stdKey.isNotEmpty()) {
                tasks.add(Callable {
                    val ok = NishiTokyoBusRealtimeManager.fetchLiveOdptFeeds(context, stdKey, forceRefresh)
                    if (ok) anySuccess.set(true)
                    ok
                })
            }
            if (OP_KEIO in activeOps) {
                tasks.add(Callable {
                    val ok = fetchKeioBusFeeds(context, dir, stdKey, chKey, lowBw, forceRefresh, nowMs)
                    if (ok) anySuccess.set(true)
                    ok
                })
            }
            if (OP_KANACHU in activeOps) {
                tasks.add(Callable {
                    val ok = fetchKanachuBusFeeds(context, dir, stdKey, chKey, forceRefresh, nowMs)
                    if (ok) anySuccess.set(true)
                    ok
                })
            }
            val futures = tasks.map { pool.submit(it) }
            futures.forEach { runCatching { it.get() } }
        } finally {
            pool.shutdownNow()
        }

        val ntCnt = NishiTokyoBusRealtimeManager.activeFeedEntityCount()
        val keioCnt = keioActiveCount()
        val kanaCnt = kanachuActiveCount()
        val parts = buildList {
            if (ntCnt > 0) add("西東京${ntCnt}両")
            if (keioCnt > 0) add("京王${keioCnt}両")
            if (kanaCnt > 0) add("神奈中${kanaCnt}両")
        }
        lastFetchStatus = if (parts.isNotEmpty()) {
            "🟢 バスライブ受信中（${parts.joinToString("・")}）"
        } else if (anySuccess.get()) {
            "バスライブ接続済（運行中車両なし）"
        } else {
            NishiTokyoBusRealtimeManager.lastFetchStatus
        }
        return anySuccess.get()
    }

    private fun buildEndpointCandidates(
        prefKey: String,
        preferChallenge: Boolean,
        stdKey: String,
        chKey: String
    ): List<Pair<String, String>> {
        val out = LinkedHashSet<Pair<String, String>>()
        preferredEndpoints[prefKey]?.let { cached ->
            if (cached.second == stdKey || cached.second == chKey) {
                out.add(cached)
            }
        }
        if (preferChallenge) {
            if (chKey.isNotEmpty()) {
                out.add("https://api-challenge.odpt.org/api/v4" to chKey)
                out.add("https://api.odpt.org/api/v4" to chKey)
            }
            if (stdKey.isNotEmpty()) {
                out.add("https://api.odpt.org/api/v4" to stdKey)
                out.add("https://api-challenge.odpt.org/api/v4" to stdKey)
            }
        } else {
            if (stdKey.isNotEmpty()) {
                out.add("https://api.odpt.org/api/v4" to stdKey)
                out.add("https://api-challenge.odpt.org/api/v4" to stdKey)
            }
            if (chKey.isNotEmpty()) {
                out.add("https://api-challenge.odpt.org/api/v4" to chKey)
                out.add("https://api.odpt.org/api/v4" to chKey)
            }
        }
        return out.toList()
    }

    private fun fetchGtfsRtBinaryWithFallback(
        context: Context,
        prefKey: String,
        feedName: String,
        outFile: File,
        preferChallenge: Boolean,
        stdKey: String,
        chKey: String,
        forceRefresh: Boolean,
        nowMs: Long
    ): Pair<Boolean, NishiTokyoBusRealtimeManager.GtfsRtFeedMessage?> {
        val candidates = buildEndpointCandidates(prefKey, preferChallenge, stdKey, chKey)
        for ((idx, pair) in candidates.withIndex()) {
            val (base, token) = pair
            val backoffKey = "$prefKey|$feedName|$base|${token.takeLast(6)}"
            if (!forceRefresh) {
                val until = failedBackoffUntilMs[backoffKey] ?: 0L
                if (nowMs < until) continue
            }
            val url = "$base/gtfs/realtime/$feedName?acl:consumerKey=$token"
            val cKey = if (forceRefresh) null else "mbus_${prefKey}_${feedName}_${idx}_${token.takeLast(6)}"
            when (val res = LowBandwidthHttpHelper.fetchBytes(context, url, cacheKey = cKey)) {
                is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                    preferredEndpoints[prefKey] = pair
                    return Pair(true, null)
                }
                is LowBandwidthHttpHelper.FetchResult.Success -> {
                    if (res.bytes.size >= 10) {
                        val parsed = NishiTokyoBusRealtimeManager.parseFeedMessage(res.bytes)
                        if (parsed.header.gtfsRealtimeVersion.isNotBlank()) {
                            failedBackoffUntilMs.remove(backoffKey)
                            preferredEndpoints[prefKey] = pair
                            runCatching { outFile.writeBytes(res.bytes) }
                            return Pair(true, parsed)
                        }
                    }
                }
                is LowBandwidthHttpHelper.FetchResult.Failure -> {
                    if (res.statusCode == 401 || res.statusCode == 403 || res.statusCode == 404) {
                        failedBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                    }
                }
            }
        }
        return Pair(false, null)
    }

    private fun fetchKeioBusFeeds(
        context: Context,
        dir: File,
        stdKey: String,
        chKey: String,
        lowBw: Boolean,
        forceRefresh: Boolean,
        nowMs: Long
    ): Boolean {
        val shouldAlert = forceRefresh || !lowBw || (nowMs - lastKeioAlertFetchMs) >= ALERT_LOW_BW_INTERVAL_MS
        val anyOk = AtomicBoolean(false)
        val subPool = Executors.newFixedThreadPool(2)
        try {
            val fVeh = subPool.submit(Callable {
                val (ok, msg) = fetchGtfsRtBinaryWithFallback(
                    context = context,
                    prefKey = "keio_gtfs",
                    feedName = "odpt_KeioBus_AllLines_vehicle",
                    outFile = File(dir, "keio_vehicle.pb"),
                    preferChallenge = false,
                    stdKey = stdKey,
                    chKey = chKey,
                    forceRefresh = forceRefresh,
                    nowMs = nowMs
                )
                if (msg != null) {
                    keioVehicleFeed = msg
                    keioFeedUpdatedAtMs = System.currentTimeMillis()
                }
                if (ok) anyOk.set(true)
                ok
            })
            val fTu = subPool.submit(Callable {
                val (ok, msg) = fetchGtfsRtBinaryWithFallback(
                    context = context,
                    prefKey = "keio_gtfs",
                    feedName = "odpt_KeioBus_AllLines_trip_update",
                    outFile = File(dir, "keio_trip_update.pb"),
                    preferChallenge = false,
                    stdKey = stdKey,
                    chKey = chKey,
                    forceRefresh = forceRefresh,
                    nowMs = nowMs
                )
                if (msg != null) {
                    keioTripUpdateFeed = msg
                    keioFeedUpdatedAtMs = System.currentTimeMillis()
                }
                if (ok) anyOk.set(true)
                ok
            })
            val fAlert = if (shouldAlert) {
                subPool.submit(Callable {
                    val (ok, msg) = fetchGtfsRtBinaryWithFallback(
                        context = context,
                        prefKey = "keio_gtfs",
                        feedName = "odpt_KeioBus_AllLines_alert",
                        outFile = File(dir, "keio_alert.pb"),
                        preferChallenge = false,
                        stdKey = stdKey,
                        chKey = chKey,
                        forceRefresh = forceRefresh,
                        nowMs = nowMs
                    )
                    if (ok) {
                        lastKeioAlertFetchMs = nowMs
                        if (msg != null) keioAlertFeed = msg
                        anyOk.set(true)
                    }
                    ok
                })
            } else null

            runCatching { fVeh.get() }
            runCatching { fTu.get() }
            fAlert?.let { runCatching { it.get() } }
        } finally {
            subPool.shutdownNow()
        }
        return anyOk.get()
    }

    private fun fetchKanachuBusFeeds(
        context: Context,
        dir: File,
        stdKey: String,
        chKey: String,
        forceRefresh: Boolean,
        nowMs: Long
    ): Boolean {
        // 1. ODPT バスロケーション JSON (`odpt:Bus?odpt:operator=odpt.Operator:Kanachu`) を優先取得
        val candidates = buildEndpointCandidates("kanachu_odpt", preferChallenge = true, stdKey = stdKey, chKey = chKey)
        for ((idx, pair) in candidates.withIndex()) {
            val (base, token) = pair
            val backoffKey = "kanachu_odpt|$base|${token.takeLast(6)}"
            if (!forceRefresh) {
                val until = failedBackoffUntilMs[backoffKey] ?: 0L
                if (nowMs < until) continue
            }
            val url = "$base/odpt:Bus?odpt:operator=odpt.Operator:Kanachu&acl:consumerKey=$token"
            val cKey = if (forceRefresh) null else "mbus_kanachu_json_${idx}_${token.takeLast(6)}"
            when (val res = LowBandwidthHttpHelper.fetchBytes(context, url, cacheKey = cKey)) {
                is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                    preferredEndpoints["kanachu_odpt"] = pair
                    return true
                }
                is LowBandwidthHttpHelper.FetchResult.Success -> {
                    if (res.bytes.size >= 4 && res.bytes[0] == '['.code.toByte()) {
                        val txt = String(res.bytes, Charsets.UTF_8).trim()
                        if (txt.length > 5) {
                            val parsed = parseKanachuOdptBusJson(txt)
                            failedBackoffUntilMs.remove(backoffKey)
                            preferredEndpoints["kanachu_odpt"] = pair
                            kanachuOdptBuses = parsed
                            kanachuFeedUpdatedAtMs = System.currentTimeMillis()
                            runCatching { File(dir, "kanachu_bus.json").writeBytes(res.bytes) }
                            return true
                        } else {
                            failedBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                        }
                    }
                }
                is LowBandwidthHttpHelper.FetchResult.Failure -> {
                    if (res.statusCode == 401 || res.statusCode == 403 || res.statusCode == 404) {
                        failedBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                    }
                }
            }
        }

        // 2. ODPT JSON が未提供の場合は GTFS-RT フォールバックを試行
        val (vehOk, vehMsg) = fetchGtfsRtBinaryWithFallback(
            context = context,
            prefKey = "kanachu_gtfs",
            feedName = "odpt_Kanachu_AllLines_vehicle",
            outFile = File(dir, "kanachu_vehicle.pb"),
            preferChallenge = false,
            stdKey = stdKey,
            chKey = chKey,
            forceRefresh = forceRefresh,
            nowMs = nowMs
        )
        if (vehMsg != null) {
            kanachuVehicleFeed = vehMsg
            kanachuFeedUpdatedAtMs = System.currentTimeMillis()
        }
        val (tuOk, tuMsg) = fetchGtfsRtBinaryWithFallback(
            context = context,
            prefKey = "kanachu_gtfs",
            feedName = "odpt_Kanachu_AllLines_trip_update",
            outFile = File(dir, "kanachu_trip_update.pb"),
            preferChallenge = false,
            stdKey = stdKey,
            chKey = chKey,
            forceRefresh = forceRefresh,
            nowMs = nowMs
        )
        if (tuMsg != null) {
            kanachuTripUpdateFeed = tuMsg
        }
        return vehOk || tuOk
    }

    // =========================================================================
    // 3. Pure-Kotlin パーサー & 車両モデル構築（JVM単体テスト対応）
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
    internal fun parseKanachuOdptBusJson(jsonText: String): List<KanachuOdptBusRecord> {
        if (jsonText.isBlank()) return emptyList()
        val parsed = runCatching { MiniJsonParser(jsonText).parse() }.getOrNull() as? List<*> ?: return emptyList()
        val out = ArrayList<KanachuOdptBusRecord>(parsed.size)
        for (item in parsed) {
            val obj = item as? Map<String, Any?> ?: continue
            val lat = (obj["geo:lat"] as? Number)?.toDouble() ?: continue
            val lon = (obj["geo:long"] as? Number)?.toDouble() ?: continue
            if (lat == 0.0 && lon == 0.0) continue
            val sameAs = (obj["owl:sameAs"] as? String)?.trim().orEmpty()
            val busNo = (obj["odpt:busNumber"] as? String)?.trim().orEmpty()
            val vId = sameAs.ifBlank { "kanachu_${busNo.ifBlank { out.size.toString() }}" }
            val vLabel = busNo.ifBlank { sameAs.substringAfterLast('.') }
            val routePattern = (obj["odpt:busroutePattern"] as? String)?.trim().orEmpty()
            val routeId = (obj["odpt:busroute"] as? String)?.trim().orEmpty().ifBlank { routePattern }
            val fromPole = (obj["odpt:fromBusstopPole"] as? String)?.trim().orEmpty()
            val toPole = (obj["odpt:toBusstopPole"] as? String)?.trim().orEmpty()
            val azimuth = ((obj["odpt:azimuth"] as? Number)?.toFloat() ?: 0f)
            val progress = ((obj["odpt:progress"] as? Number)?.toDouble() ?: 0.5).coerceIn(0.0, 1.0)
            val delaySec = ((obj["odpt:delay"] as? Number)?.toInt() ?: 0)
            val updatedSec = OdptPrivateRailRealtimeManager.parseIsoEpochSeconds((obj["dc:date"] as? String).orEmpty())
            out.add(
                KanachuOdptBusRecord(
                    vehicleId = vId,
                    vehicleLabel = vLabel,
                    routeId = routeId,
                    routePatternId = routePattern,
                    fromStopPoleId = fromPole,
                    toStopPoleId = toPole,
                    lat = lat,
                    lon = lon,
                    bearing = azimuth,
                    progress = progress,
                    delaySeconds = delaySec,
                    updatedEpochSec = updatedSec
                )
            )
        }
        return out
    }

    /**
     * 全角英数字（西５５・調３９等）を半角へ正規化し、不要な事業者名プレフィックスを除去して
     * 地図ラベル・詳細カードで見やすい系統表記に整える。
     */
    internal fun normalizeBusRouteDisplayName(raw: String): String {
        val trimmed = raw.trim()
            .removePrefix("京王電鉄バス")
            .removePrefix("京王バス")
            .removePrefix("神奈中バス")
            .removePrefix("西東京バス")
            .trim()
        if (trimmed.isEmpty()) return ""
        val sb = StringBuilder(trimmed.length)
        for (ch in trimmed) {
            val mapped = when (ch) {
                in '\uFF10'..'\uFF19' -> ('0'.code + (ch.code - '\uFF10'.code)).toChar()
                in '\uFF21'..'\uFF3A' -> ('A'.code + (ch.code - '\uFF21'.code)).toChar()
                in '\uFF41'..'\uFF5A' -> ('a'.code + (ch.code - '\uFF41'.code)).toChar()
                '\u3000' -> ' '
                else -> ch
            }
            sb.append(mapped)
        }
        return sb.toString().trim()
    }

    internal fun resolveRouteNameFromDbMeta(meta: BusDbMetadata, rawRouteId: String, rawTripId: String): String {
        fun lookupRouteId(ridRaw: String): String? {
            val rid = ridRaw.trim()
            if (rid.isEmpty()) return null
            meta.routesByCleanId[rid]?.let { return it }
            val afterColon = rid.substringAfterLast(':')
            if (afterColon != rid) {
                meta.routesByCleanId[afterColon]?.let { return it }
            }
            val beforeUnderscore = afterColon.substringBefore('_')
            if (beforeUnderscore.isNotEmpty()) {
                meta.routesByCleanId[beforeUnderscore]?.let { return it }
                val unpadded = beforeUnderscore.trimStart('0')
                if (unpadded.isNotEmpty()) {
                    meta.routesByCleanId[unpadded]?.let { return it }
                }
                if (beforeUnderscore.length >= 5 && beforeUnderscore.all { it.isDigit() }) {
                    val dirStripped = beforeUnderscore.dropLast(1).trimStart('0')
                    if (dirStripped.isNotEmpty()) {
                        meta.routesByCleanId[dirStripped]?.let { return it }
                    }
                }
            }
            return null
        }

        // 1. route_id から直接解決
        lookupRouteId(rawRouteId)?.let { return normalizeBusRouteDisplayName(it) }

        // 2. trip_id（完全一致 → 日付除去 → 末尾の京王6桁系統パターン一致 → 6桁末尾の系統番号抽出）で解決
        val tid = rawTripId.trim()
        if (tid.isNotEmpty()) {
            val cleanTid = tid.substringAfterLast(':')
            val strippedDate = cleanTid.replace(Regex("(^\\d{8}_|_\\d{8}$)"), "")
            for (cand in listOf(tid, cleanTid, strippedDate)) {
                if (cand.isNotEmpty()) {
                    meta.routeNameByCleanTripId[cand]?.let { return normalizeBusRouteDisplayName(it) }
                }
            }
            // 京王バス GTFS trip_id 例: "05_01_0092_04_014391" -> 末尾 "014391" が route_id "1439" + 方向 "1"
            val segments = strippedDate.split('_').filter { it.isNotBlank() }
            for (seg in segments.asReversed()) {
                meta.routeNameByTripTail[seg]?.let { return normalizeBusRouteDisplayName(it) }
                if (seg.length >= 5 && seg.all { it.isDigit() }) {
                    val core = seg.dropLast(1).trimStart('0')
                    if (core.isNotEmpty()) {
                        meta.routesByCleanId[core]?.let { return normalizeBusRouteDisplayName(it) }
                    }
                    val fullUnpadded = seg.trimStart('0')
                    if (fullUnpadded.isNotEmpty()) {
                        meta.routesByCleanId[fullUnpadded]?.let { return normalizeBusRouteDisplayName(it) }
                    }
                }
            }
        }
        return ""
    }

    internal fun resolveHeadsignFromDbMeta(meta: BusDbMetadata, rawRouteId: String, rawTripId: String): String {
        val tid = rawTripId.trim()
        if (tid.isNotEmpty()) {
            val cleanTid = tid.substringAfterLast(':')
            val strippedDate = cleanTid.replace(Regex("(^\\d{8}_|_\\d{8}$)"), "")
            for (cand in listOf(tid, cleanTid, strippedDate)) {
                if (cand.isNotEmpty()) {
                    meta.headsignByCleanTripId[cand]?.let { return it }
                }
            }
            val segments = strippedDate.split('_').filter { it.isNotBlank() }
            for (seg in segments.asReversed()) {
                meta.headsignByTripTail[seg]?.let { return it }
                if (seg.length >= 5 && seg.all { it.isDigit() }) {
                    val core = seg.dropLast(1).trimStart('0')
                    if (core.isNotEmpty()) {
                        meta.headsignByCleanRouteId[core]?.let { return it }
                    }
                }
            }
        }
        val rid = rawRouteId.trim()
        if (rid.isNotEmpty()) {
            val afterColon = rid.substringAfterLast(':')
            val beforeUnderscore = afterColon.substringBefore('_')
            for (cand in listOf(rid, afterColon, beforeUnderscore, beforeUnderscore.trimStart('0'))) {
                if (cand.isNotEmpty()) {
                    meta.headsignByCleanRouteId[cand]?.let { return it }
                }
            }
        }
        return ""
    }

    internal fun buildVehiclesFromGtfsRtFeed(
        operatorKey: String,
        operatorName: String,
        vehicleFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage?,
        tripUpdateFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage?,
        alertFeed: NishiTokyoBusRealtimeManager.GtfsRtFeedMessage?,
        routeNameResolver: (String) -> String = { it },
        headsignResolver: (tripId: String, routeId: String) -> String = { _, _ -> "" },
        stopNameResolver: (String) -> String = { it },
        tripRouteNameResolver: ((tripId: String, routeId: String) -> String)? = null
    ): List<NishiTokyoBusRealtimeManager.RealtimeBusVehicle> {
        val vpList = vehicleFeed?.entities?.mapNotNull { it.vehicle }.orEmpty()
        if (vpList.isEmpty()) return emptyList()

        val tuByTrip = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>()
        val tuByVehicle = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>()
        tripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }?.forEach { tu ->
            val tid = tu.trip.tripId.trim()
            if (tid.isNotBlank()) tuByTrip[tid] = tu
            tu.vehicle?.id?.trim()?.takeIf { it.isNotBlank() }?.let { tuByVehicle[it] = tu }
            tu.vehicle?.label?.trim()?.takeIf { it.isNotBlank() }?.let { tuByVehicle[it] = tu }
        }

        val alertsByRoute = HashMap<String, String>()
        var globalAlert: String? = null
        alertFeed?.entities?.mapNotNull { it.alert }?.forEach { al ->
            val text = listOf(al.headerText, al.descriptionText).filter { it.isNotBlank() }.joinToString(" - ")
            if (text.isNotBlank()) {
                if (al.informedEntities.isEmpty()) {
                    globalAlert = text
                } else {
                    al.informedEntities.forEach { sel ->
                        if (sel.routeId.isNotBlank()) alertsByRoute[sel.routeId.trim()] = text
                    }
                }
            }
        }

        val out = ArrayList<NishiTokyoBusRealtimeManager.RealtimeBusVehicle>(vpList.size)
        for (vp in vpList) {
            val pos = vp.position ?: continue
            if (pos.latitude == 0f && pos.longitude == 0f) continue
            val rawTripId = vp.trip.tripId.trim()
            val tu = tuByTrip[rawTripId]
                ?: vp.vehicle?.id?.trim()?.let { tuByVehicle[it] }
                ?: vp.vehicle?.label?.trim()?.let { tuByVehicle[it] }
            val effectiveTripId = rawTripId.ifBlank { tu?.trip?.tripId?.trim().orEmpty() }
            val effectiveRouteId = vp.trip.routeId.trim().ifBlank { tu?.trip?.routeId?.trim().orEmpty() }

            val curSeq = if (vp.currentStopSequence > 0) vp.currentStopSequence else 1
            val delaySec = if (tu != null) {
                NishiTokyoBusRealtimeManager.resolveDelaySecondsFromTripUpdate(
                    tu = tu,
                    seq = curSeq,
                    stopId = vp.stopId
                )
            } else 0
            val delayMin = (delaySec / 60.0).roundToInt()

            val resolvedLineRaw = (tripRouteNameResolver?.invoke(effectiveTripId, effectiveRouteId).orEmpty())
                .ifBlank { routeNameResolver(effectiveRouteId) }
                .ifBlank { effectiveRouteId }
                .ifBlank { operatorName }
            val resolvedLine = normalizeBusRouteDisplayName(resolvedLineRaw).ifBlank { operatorName }
            val resolvedHead = headsignResolver(effectiveTripId, effectiveRouteId).ifBlank { operatorName }
            val resolvedStop = if (vp.stopId.isNotBlank()) {
                stopNameResolver(vp.stopId.trim()).ifBlank { vp.stopId.trim() }
            } else {
                ""
            }
            val curStopName = resolvedStop.ifBlank { "走行中" }
            val nextStopName = if (vp.currentStatus == 0 && resolvedStop.isNotBlank()) {
                resolvedStop
            } else {
                resolvedHead
            }
            val statusStr = when (vp.currentStatus) {
                0 -> "まもなく「$curStopName」に到着"
                1 -> "「$curStopName」に停車中"
                else -> if (resolvedStop.isNotBlank()) "「$curStopName」付近を走行中" else "「$resolvedHead」へ向けて走行中"
            }
            val rawVid = vp.vehicle?.id?.trim().orEmpty()
            val vLabel = vp.vehicle?.label?.trim().orEmpty()
                .ifBlank { rawVid }
                .ifBlank { "${operatorKey.uppercase(Locale.US)}-${abs(effectiveTripId.hashCode()) % 900 + 100}" }
            val vId = "${operatorKey}_${rawVid.ifBlank { vLabel }}"

            out.add(
                NishiTokyoBusRealtimeManager.RealtimeBusVehicle(
                    vehicleId = vId,
                    vehicleLabel = vLabel,
                    tripNo = 0L,
                    tripId = effectiveTripId,
                    routeId = effectiveRouteId,
                    lineName = resolvedLine,
                    headsign = resolvedHead,
                    lat = pos.latitude.toDouble(),
                    lon = pos.longitude.toDouble(),
                    bearing = pos.bearing,
                    delaySeconds = delaySec,
                    delayMinutes = delayMin,
                    currentStopSeq = curSeq,
                    currentStopName = curStopName,
                    nextStopSeq = curSeq + 1,
                    nextStopName = nextStopName,
                    currentStatus = vp.currentStatus,
                    statusSummary = statusStr,
                    expectedNextArrival = "",
                    alertText = alertsByRoute[effectiveRouteId] ?: globalAlert,
                    operatorName = operatorName,
                    operatorKey = operatorKey
                )
            )
        }
        return out
    }

    internal fun buildKanachuVehiclesFromOdpt(
        records: List<KanachuOdptBusRecord>,
        routeNameResolver: (String) -> String = { it.substringAfterLast('.') },
        headsignResolver: (String) -> String = { "" },
        stopNameResolver: (String) -> String = { it.substringAfterLast('.') }
    ): List<NishiTokyoBusRealtimeManager.RealtimeBusVehicle> {
        if (records.isEmpty()) return emptyList()
        return records.map { rec ->
            val lineName = routeNameResolver(rec.routeId).ifBlank {
                routeNameResolver(rec.routePatternId)
            }.ifBlank {
                rec.routeId.substringAfterLast('.').ifBlank { "神奈中バス" }
            }
            val fromStop = if (rec.fromStopPoleId.isNotBlank()) {
                stopNameResolver(rec.fromStopPoleId).ifBlank { rec.fromStopPoleId.substringAfterLast('.') }
            } else ""
            val toStop = if (rec.toStopPoleId.isNotBlank()) {
                stopNameResolver(rec.toStopPoleId).ifBlank { rec.toStopPoleId.substringAfterLast('.') }
            } else ""
            val headsign = headsignResolver(rec.routeId).ifBlank {
                headsignResolver(rec.routePatternId)
            }.ifBlank { toStop.ifBlank { "神奈中バス" } }

            val curStatus = when {
                rec.progress <= 0.15 -> 1 // 停車中/発車直後
                rec.progress >= 0.85 -> 0 // まもなく到着
                else -> 2 // 走行中
            }
            val delayMin = (rec.delaySeconds / 60.0).roundToInt()
            val curName = fromStop.ifBlank { toStop.ifBlank { "走行中" } }
            val nextName = toStop.ifBlank { headsign }
            val summary = when (curStatus) {
                0 -> "まもなく「$nextName」に到着"
                1 -> "「$curName」を発車・停車中"
                else -> if (toStop.isNotBlank()) "「$toStop」へ向けて走行中" else "「$curName」付近を走行中"
            }

            NishiTokyoBusRealtimeManager.RealtimeBusVehicle(
                vehicleId = "kanachu_${rec.vehicleId}",
                vehicleLabel = rec.vehicleLabel.ifBlank { "神奈中" },
                tripNo = 0L,
                tripId = rec.routePatternId,
                routeId = rec.routeId,
                lineName = lineName,
                headsign = headsign,
                lat = rec.lat,
                lon = rec.lon,
                bearing = rec.bearing,
                delaySeconds = rec.delaySeconds,
                delayMinutes = delayMin,
                currentStopSeq = 1,
                currentStopName = curName,
                nextStopSeq = 2,
                nextStopName = nextName,
                currentStatus = curStatus,
                statusSummary = summary,
                expectedNextArrival = "",
                alertText = null,
                operatorName = "神奈中バス",
                operatorKey = OP_KANACHU
            )
        }
    }

    // =========================================================================
    // 4. timetable.db メタデータキャッシュ & 統合車両リスト取得
    // =========================================================================

    private fun ensureDbMetadata(db: SQLiteDatabase?, prefix: String, isKeio: Boolean): BusDbMetadata {
        val existing = if (isKeio) keioDbMeta else kanachuDbMeta
        if (existing != null && existing.routesByCleanId.isNotEmpty()) return existing
        if (db == null || !db.isOpen) {
            return BusDbMetadata()
        }
        synchronized(lock) {
            val recheck = if (isKeio) keioDbMeta else kanachuDbMeta
            if (recheck != null && recheck.routesByCleanId.isNotEmpty()) return recheck

            val routesMap = HashMap<String, String>(512)
            val routeByTrip = HashMap<String, String>(32768)
            val routeByTail = HashMap<String, String>(1024)
            val headByRoute = HashMap<String, String>(512)
            val headByTrip = HashMap<String, String>(32768)
            val headByTail = HashMap<String, String>(1024)
            val stopsMap = HashMap<String, String>(4096)

            runCatching {
                db.rawQuery(
                    "SELECT route_id, name FROM routes WHERE route_id LIKE ?",
                    arrayOf("$prefix%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val rid = c.getString(0)?.trim().orEmpty()
                        val rawName = c.getString(1)?.trim().orEmpty()
                        val name = normalizeBusRouteDisplayName(rawName).ifBlank { rawName }
                        if (rid.isNotEmpty() && name.isNotEmpty()) {
                            val clean = rid.removePrefix(prefix)
                            routesMap[clean] = name
                            routesMap[rid] = name
                            if (clean.contains(':')) {
                                routesMap[clean.substringAfterLast(':')] = name
                            }
                        }
                    }
                }
            }
            runCatching {
                db.rawQuery(
                    "SELECT route_id, trip_id, headsign FROM trips WHERE route_id LIKE ?",
                    arrayOf("$prefix%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val rid = c.getString(0)?.trim().orEmpty()
                        val tid = c.getString(1)?.trim().orEmpty()
                        val hs = c.getString(2)?.trim().orEmpty()
                        val cleanR = rid.removePrefix(prefix)
                        val routeName = routesMap[cleanR] ?: routesMap[rid]
                        if (hs.isNotEmpty()) {
                            headByRoute.putIfAbsent(cleanR, hs)
                            headByRoute.putIfAbsent(rid, hs)
                        }
                        if (tid.isNotEmpty()) {
                            val cleanT = tid.removePrefix(prefix)
                            if (!routeName.isNullOrBlank()) {
                                routeByTrip[cleanT] = routeName
                                routeByTrip[tid] = routeName
                            }
                            if (hs.isNotEmpty()) {
                                headByTrip[cleanT] = hs
                                headByTrip[tid] = hs
                            }
                            val tail = cleanT.substringAfterLast('_', "")
                            if (tail.length >= 5) {
                                if (!routeName.isNullOrBlank()) routeByTail.putIfAbsent(tail, routeName)
                                if (hs.isNotEmpty()) headByTail.putIfAbsent(tail, hs)
                            }
                        }
                    }
                }
            }
            runCatching {
                db.rawQuery(
                    "SELECT stop_id, station_id, name FROM stops WHERE stop_id LIKE ? OR station_id LIKE ?",
                    arrayOf("$prefix%", "$prefix%")
                ).use { c ->
                    while (c.moveToNext()) {
                        val sid = c.getString(0)?.trim().orEmpty()
                        val stnId = c.getString(1)?.trim().orEmpty()
                        val name = c.getString(2)?.trim().orEmpty()
                        if (name.isNotEmpty()) {
                            if (sid.isNotEmpty()) {
                                val cleanS = sid.removePrefix(prefix)
                                stopsMap[cleanS] = name
                                stopsMap[sid] = name
                                val baseS = cleanS.substringBefore('_')
                                if (baseS.isNotEmpty()) stopsMap.putIfAbsent(baseS, name)
                            }
                            if (stnId.isNotEmpty()) {
                                val cleanStn = stnId.removePrefix(prefix)
                                stopsMap.putIfAbsent(cleanStn, name)
                                stopsMap.putIfAbsent(stnId, name)
                            }
                        }
                    }
                }
            }

            val meta = BusDbMetadata(
                routesByCleanId = routesMap,
                routeNameByCleanTripId = routeByTrip,
                routeNameByTripTail = routeByTail,
                headsignByCleanRouteId = headByRoute,
                headsignByCleanTripId = headByTrip,
                headsignByTripTail = headByTail,
                stopsByCleanId = stopsMap
            )
            // バンドル未投入の空メタデータはキャッシュしない（後でダウンロードされた際に即解決できるようにする）
            if (routesMap.isNotEmpty()) {
                if (isKeio) keioDbMeta = meta else kanachuDbMeta = meta
            }
            return meta
        }
    }

    private fun isFreshEpochMs(updatedMs: Long): Boolean {
        if (updatedMs <= 0L) return false
        return abs(System.currentTimeMillis() - updatedMs) <= LIVE_FEED_MAX_AGE_SECONDS * 1000L
    }

    fun keioActiveCount(): Int =
        if (isFreshEpochMs(keioFeedUpdatedAtMs)) keioVehicleFeed?.entities?.count { it.vehicle?.position != null } ?: 0 else 0

    fun kanachuActiveCount(): Int {
        if (!isFreshEpochMs(kanachuFeedUpdatedAtMs)) return 0
        if (kanachuOdptBuses.isNotEmpty()) return kanachuOdptBuses.size
        return kanachuVehicleFeed?.entities?.count { it.vehicle?.position != null } ?: 0
    }

    /**
     * 選択されたバス事業者（西東京バス・京王バス・神奈中バス）の走行車両を統合して返す。
     */
    fun getAllActiveVehicles(
        db: SQLiteDatabase,
        now: LocalDateTime,
        enabledOperators: Set<String> = ALL_OPERATORS
    ): List<NishiTokyoBusRealtimeManager.RealtimeBusVehicle> {
        if (enabledOperators.isEmpty()) return emptyList()
        val combined = ArrayList<NishiTokyoBusRealtimeManager.RealtimeBusVehicle>(128)

        // 1. 西東京バス
        if (OP_NISHITOKYO in enabledOperators) {
            runCatching {
                combined.addAll(NishiTokyoBusRealtimeManager.getActiveVehicles(db, now))
            }.onFailure {
                Log.w(TAG, "Failed to read NishiTokyoBus vehicles", it)
            }
        }

        // 2. 京王バス (GTFS-RT + GTFS_KEIO_BUS:)
        if (OP_KEIO in enabledOperators && isFreshEpochMs(keioFeedUpdatedAtMs) && keioVehicleFeed != null) {
            runCatching {
                val meta = ensureDbMetadata(db, "GTFS_KEIO_BUS:", isKeio = true)
                val keioVehicles = buildVehiclesFromGtfsRtFeed(
                    operatorKey = OP_KEIO,
                    operatorName = "京王バス",
                    vehicleFeed = keioVehicleFeed,
                    tripUpdateFeed = keioTripUpdateFeed,
                    alertFeed = keioAlertFeed,
                    tripRouteNameResolver = { tid, rid ->
                        resolveRouteNameFromDbMeta(meta, rid, tid)
                    },
                    headsignResolver = { tid, rid ->
                        resolveHeadsignFromDbMeta(meta, rid, tid)
                    },
                    stopNameResolver = { sid ->
                        meta.stopsByCleanId[sid]
                            ?: meta.stopsByCleanId[sid.substringBefore('_')]
                            ?: meta.stopsByCleanId[sid.trimStart('0')]
                            ?: ""
                    }
                )
                combined.addAll(keioVehicles)
            }.onFailure {
                Log.w(TAG, "Failed to build KeioBus vehicles", it)
            }
        }

        // 3. 神奈中バス (ODPT odpt:Bus JSON または GTFS-RT + ODPT_KANACHU_BUS:)
        if (OP_KANACHU in enabledOperators && isFreshEpochMs(kanachuFeedUpdatedAtMs)) {
            runCatching {
                val meta = ensureDbMetadata(db, "ODPT_KANACHU_BUS:", isKeio = false)
                if (kanachuOdptBuses.isNotEmpty()) {
                    val kanaVehicles = buildKanachuVehiclesFromOdpt(
                        records = kanachuOdptBuses,
                        routeNameResolver = { rid ->
                            resolveRouteNameFromDbMeta(meta, rid, "")
                                .ifBlank { rid.substringAfterLast('.').substringBefore('_') }
                        },
                        headsignResolver = { rid ->
                            resolveHeadsignFromDbMeta(meta, rid, "")
                        },
                        stopNameResolver = { poleId ->
                            meta.stopsByCleanId[poleId]
                                ?: meta.stopsByCleanId[poleId.substringBeforeLast('.')]
                                ?: ""
                        }
                    )
                    combined.addAll(kanaVehicles)
                } else if (kanachuVehicleFeed != null) {
                    val kanaVehicles = buildVehiclesFromGtfsRtFeed(
                        operatorKey = OP_KANACHU,
                        operatorName = "神奈中バス",
                        vehicleFeed = kanachuVehicleFeed,
                        tripUpdateFeed = kanachuTripUpdateFeed,
                        alertFeed = null,
                        tripRouteNameResolver = { tid, rid ->
                            resolveRouteNameFromDbMeta(meta, rid, tid)
                        },
                        headsignResolver = { tid, rid ->
                            resolveHeadsignFromDbMeta(meta, rid, tid)
                        },
                        stopNameResolver = { sid -> meta.stopsByCleanId[sid] ?: "" }
                    )
                    combined.addAll(kanaVehicles)
                }
            }.onFailure {
                Log.w(TAG, "Failed to build KanachuBus vehicles", it)
            }
        }

        return combined
    }

    /**
     * 運行情報ボード（MetroServiceStatusBoardDialog）向けに各バス事業者の稼働・遅延サマリーを返す。
     */
    fun getOperatorStatusSummaries(): List<BusOperatorStatusSummary> {
        val list = ArrayList<BusOperatorStatusSummary>(3)
        val ntCount = NishiTokyoBusRealtimeManager.activeFeedEntityCount()
        if (ntCount > 0) {
            list.add(
                BusOperatorStatusSummary(
                    operatorKey = OP_NISHITOKYO,
                    operatorName = "西東京バス",
                    areaLabel = "西東京バス（八王子・高尾・青梅エリア）",
                    accentColorHex = "#D61C26",
                    focusLatLon = 35.6565 to 139.3389,
                    focusLabel = "八王子駅北口",
                    activeCount = ntCount,
                    delayedCount = 0
                )
            )
        }
        val keioCount = keioActiveCount()
        if (keioCount > 0) {
            val keioDelayed = keioTripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }
                ?.count { tu -> NishiTokyoBusRealtimeManager.resolveDelaySecondsFromTripUpdate(tu) >= 180 } ?: 0
            val keioAlert = keioAlertFeed?.entities?.mapNotNull { it.alert }?.firstOrNull()?.let { al ->
                listOf(al.headerText, al.descriptionText).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { null }
            }
            list.add(
                BusOperatorStatusSummary(
                    operatorKey = OP_KEIO,
                    operatorName = "京王バス",
                    areaLabel = "京王バス（新宿・調布・府中・多摩・八王子）",
                    accentColorHex = "#0052A5",
                    focusLatLon = 35.6519 to 139.5446,
                    focusLabel = "調布駅",
                    activeCount = keioCount,
                    delayedCount = keioDelayed,
                    alertText = keioAlert
                )
            )
        }
        val kanaCount = kanachuActiveCount()
        if (kanaCount > 0) {
            val kanaDelayed = if (kanachuOdptBuses.isNotEmpty()) {
                kanachuOdptBuses.count { it.delaySeconds >= 180 }
            } else {
                kanachuTripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }
                    ?.count { tu -> NishiTokyoBusRealtimeManager.resolveDelaySecondsFromTripUpdate(tu) >= 180 } ?: 0
            }
            list.add(
                BusOperatorStatusSummary(
                    operatorKey = OP_KANACHU,
                    operatorName = "神奈中バス",
                    areaLabel = "神奈中バス（町田・相模原・厚木・横浜・湘南）",
                    accentColorHex = "#EA580C",
                    focusLatLon = 35.5422 to 139.4455,
                    focusLabel = "町田バスセンター",
                    activeCount = kanaCount,
                    delayedCount = kanaDelayed
                )
            )
        }
        return list
    }
}
