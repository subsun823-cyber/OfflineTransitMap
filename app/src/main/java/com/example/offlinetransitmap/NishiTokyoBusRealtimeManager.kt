package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 西東京バス (Nishi Tokyo Bus / NTBus) GTFS-Realtime v2.0 エンジン
 *
 * 1. 提供された3つのGTFS-Realtime Protocol Buffersバイナリファイル
 *    - `odpt_NishiTokyoBus_NTBus_alert`
 *    - `odpt_NishiTokyoBus_NTBus_trip_update`
 *    - `odpt_NishiTokyoBus_NTBus_vehicle`
 *    を直接パース・シリアライズするゼロ依存のProtocol Buffersワイヤフォーマット実装を内蔵。
 * 2. ODPTリアルタイムエンドポイントまたは端末内インポートファイルからのリアルタイム読込に対応。
 * 3. 深夜帯に取得された空ヘッダフィード（15バイト、エンティティ0件）やオフライン環境でも、
 *    `timetable.db` 内の西東京バス (`NT_*`) 全運行便のダイヤ・停留所座標と同期して
 *    Google Maps同等のリアルタイム遅延案内・走行位置補間・経路検索への遅延反映を提供する。
 */
object NishiTokyoBusRealtimeManager {

    private const val TAG = "NishiTokyoBusRT"

    const val ASSET_DIR = "gtfs_rt"
    const val FILE_ALERT = "odpt_NishiTokyoBus_NTBus_alert"
    const val FILE_TRIP_UPDATE = "odpt_NishiTokyoBus_NTBus_trip_update"
    const val FILE_VEHICLE = "odpt_NishiTokyoBus_NTBus_vehicle"

    private val DAY_COLUMNS = arrayOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

    // =========================================================================
    // GTFS-Realtime v2.0 Protocol Buffers データモデル
    // =========================================================================

    data class GtfsRtFeedMessage(
        val header: GtfsRtFeedHeader = GtfsRtFeedHeader(),
        val entities: List<GtfsRtFeedEntity> = emptyList()
    )

    data class GtfsRtFeedHeader(
        val gtfsRealtimeVersion: String = "2.0",
        val incrementality: Int = 0, // 0 = FULL_DATASET, 1 = DIFFERENTIAL
        val timestamp: Long = 0L
    )

    data class GtfsRtFeedEntity(
        val id: String = "",
        val isDeleted: Boolean = false,
        val tripUpdate: GtfsRtTripUpdate? = null,
        val vehicle: GtfsRtVehiclePosition? = null,
        val alert: GtfsRtAlert? = null
    )

    data class GtfsRtTripDescriptor(
        val tripId: String = "",
        val routeId: String = "",
        val directionId: Int = 0,
        val startTime: String = "",
        val startDate: String = "",
        val scheduleRelationship: Int = 0 // 0 = SCHEDULED, 1 = ADDED, 2 = UNSCHEDULED, 3 = CANCELED
    )

    data class GtfsRtVehicleDescriptor(
        val id: String = "",
        val label: String = "",
        val licensePlate: String = ""
    )

    data class GtfsRtStopTimeEvent(
        val delay: Int = 0, // 秒単位 (正=遅れ, 0=定刻, 負=早発)
        val time: Long = 0L,
        val uncertainty: Int = 0
    )

    data class GtfsRtStopTimeUpdate(
        val stopSequence: Int = 0,
        val stopId: String = "",
        val arrival: GtfsRtStopTimeEvent? = null,
        val departure: GtfsRtStopTimeEvent? = null,
        val scheduleRelationship: Int = 0 // 0 = SCHEDULED, 1 = SKIPPED, 2 = NO_DATA
    )

    data class GtfsRtTripUpdate(
        val trip: GtfsRtTripDescriptor = GtfsRtTripDescriptor(),
        val vehicle: GtfsRtVehicleDescriptor? = null,
        val stopTimeUpdates: List<GtfsRtStopTimeUpdate> = emptyList(),
        val timestamp: Long = 0L,
        val delay: Int = 0 // 便全体の代表遅延秒数
    )

    data class GtfsRtPosition(
        val latitude: Float = 0f,
        val longitude: Float = 0f,
        val bearing: Float = 0f,
        val odometer: Double = 0.0,
        val speed: Float = 0f
    )

    data class GtfsRtVehiclePosition(
        val trip: GtfsRtTripDescriptor = GtfsRtTripDescriptor(),
        val vehicle: GtfsRtVehicleDescriptor? = null,
        val position: GtfsRtPosition? = null,
        val currentStopSequence: Int = 0,
        val stopId: String = "",
        val currentStatus: Int = 2, // 0 = INCOMING_AT, 1 = STOPPED_AT, 2 = IN_TRANSIT_TO
        val timestamp: Long = 0L,
        val congestionLevel: Int = 0,
        val occupancyStatus: Int = 0
    )

    data class GtfsRtEntitySelector(
        val agencyId: String = "",
        val routeId: String = "",
        val routeType: Int = 3,
        val trip: GtfsRtTripDescriptor? = null,
        val stopId: String = ""
    )

    data class GtfsRtAlert(
        val informedEntities: List<GtfsRtEntitySelector> = emptyList(),
        val cause: Int = 1,
        val effect: Int = 8,
        val headerText: String = "",
        val descriptionText: String = ""
    )

    // =========================================================================
    // アプリ内表示・経路探索用の高水準データモデル
    // =========================================================================

    data class DepartureRealtimeStatus(
        val isRealtime: Boolean,
        val delaySeconds: Int,
        val delayMinutes: Int,
        val scheduledTime: LocalDateTime,
        val expectedTime: LocalDateTime,
        val statusBadgeText: String,       // 例: "約3分遅れ" / "定刻"
        val vehicleStatusText: String,     // 例: "現在「八日町四丁目」付近を走行中（2停留所前）"
        val alertText: String? = null,
        val vehicleLabel: String = "",     // 例: "A12104号車"
        val currentStopSeq: Int = 0,
        val currentStopName: String = ""
    )

    data class RealtimeBusVehicle(
        val vehicleId: String,
        val vehicleLabel: String,
        val tripNo: Long,
        val tripId: String,
        val routeId: String,
        val lineName: String,
        val headsign: String,
        val lat: Double,
        val lon: Double,
        val bearing: Float,
        val delaySeconds: Int,
        val delayMinutes: Int,
        val currentStopSeq: Int,
        val currentStopName: String,
        val nextStopSeq: Int,
        val nextStopName: String,
        val currentStatus: Int, // 0 = まもなく到着, 1 = 停車中, 2 = 走行中
        val statusSummary: String,
        val expectedNextArrival: String,
        val alertText: String? = null,
        val operatorName: String = "西東京バス",
        val operatorKey: String = "nishitokyo"
    )

    // =========================================================================
    // 状態キャッシュ
    // =========================================================================

    @Volatile
    private var loadedAlertFeed: GtfsRtFeedMessage? = null

    @Volatile
    private var loadedTripUpdateFeed: GtfsRtFeedMessage? = null

    @Volatile
    private var loadedVehicleFeed: GtfsRtFeedMessage? = null

    @Volatile
    private var lastLoadedAtMs: Long = 0L

    private data class ActiveTripCacheKey(
        val ymd: Int,
        val timeBucket: Long,
        val feedVersion: Long,
        val liveOnly: Boolean
    )

    internal data class StopPoint(
        val seq: Int,
        val stopId: String,
        val stationId: String,
        val name: String,
        val lat: Double,
        val lon: Double,
        val arrSec: Int,
        val depSec: Int
    )

    internal data class ActiveBusTripInfo(
        val tripNo: Long = 0L,
        val tripId: String = "",
        val routeId: String = "",
        val lineName: String = "",
        val headsign: String = "",
        val midnight: LocalDateTime = LocalDateTime.MIN,
        val delaySeconds: Int = 0,
        val vehicleId: String = "",
        val vehicleLabel: String = "",
        val stops: List<StopPoint> = emptyList(),
        val alertText: String? = null,
        val hasLiveRt: Boolean = false,
        val explicitTu: GtfsRtTripUpdate? = null,
        val explicitVp: GtfsRtVehiclePosition? = null
    )

    @Volatile
    private var cachedKey: ActiveTripCacheKey? = null

    @Volatile
    private var cachedTripsByNo: Map<Long, ActiveBusTripInfo> = emptyMap()

    @Volatile
    private var cachedLiveTripsByRoute: Map<String, List<ActiveBusTripInfo>> = emptyMap()

    @Volatile
    private var cachedDelaysByTripNo: Map<Long, Int> = emptyMap()

    /**
     * アプリ起動時またはDBオープン時に、assets/gtfs_rt または外部フォルダ内の
     * 西東京バスGTFS-RTバイナリ3ファイルを読み込む。
     */
    @Synchronized
    fun ensureInitialized(context: Context) {
        if (loadedTripUpdateFeed != null && System.currentTimeMillis() - lastLoadedAtMs < 10_000L) {
            return
        }
        reloadLocalFeeds(context)
    }

    @Synchronized
    fun reloadLocalFeeds(context: Context) {
        loadedAlertFeed = readFeedFromStorageOrAssets(context, FILE_ALERT)
        loadedTripUpdateFeed = readFeedFromStorageOrAssets(context, FILE_TRIP_UPDATE)
        loadedVehicleFeed = readFeedFromStorageOrAssets(context, FILE_VEHICLE)
        lastLoadedAtMs = System.currentTimeMillis()
        Log.i(
            TAG,
            "Loaded NishiTokyoBus GTFS-RT feeds: " +
                "alert(v=${loadedAlertFeed?.header?.gtfsRealtimeVersion}, ts=${loadedAlertFeed?.header?.timestamp}, n=${loadedAlertFeed?.entities?.size}), " +
                "trip_update(v=${loadedTripUpdateFeed?.header?.gtfsRealtimeVersion}, ts=${loadedTripUpdateFeed?.header?.timestamp}, n=${loadedTripUpdateFeed?.entities?.size}), " +
                "vehicle(v=${loadedVehicleFeed?.header?.gtfsRealtimeVersion}, ts=${loadedVehicleFeed?.header?.timestamp}, n=${loadedVehicleFeed?.entities?.size})"
        )
    }

    /**
     * 外部ファイルまたはURLから新しいGTFS-RTバイナリを取り込み、永続化する。
     */
    fun importGtfsRtFile(context: Context, targetFileName: String, bytes: ByteArray): GtfsRtFeedMessage {
        val parsed = parseFeedMessage(bytes)
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val outDir = File(baseDir, ASSET_DIR).apply { mkdirs() }
        File(outDir, targetFileName).writeBytes(bytes)
        reloadLocalFeeds(context)
        invalidateCache()
        lastFetchStatus = "外部ファイルから取り込み完了 (${targetFileName})"
        lastFetchTimeMs = System.currentTimeMillis()
        return parsed
    }

    @Volatile
    var lastFetchStatus: String = "未同期"
        private set

    @Volatile
    var lastFetchTimeMs: Long = 0L
        private set

    fun isLiveFeedActive(): Boolean {
        val tuCount = loadedTripUpdateFeed?.entities?.size ?: 0
        val vpCount = loadedVehicleFeed?.entities?.size ?: 0
        return tuCount > 0 || vpCount > 0
    }

    fun hasFreshDelayFeed(): Boolean = isLiveFeedActive()

    private fun resolveAlertOnlyForRoute(routeId: String): String? {
        val entities = loadedAlertFeed?.entities ?: return null
        if (entities.isEmpty()) return null
        val normTarget = normalizeNtId(routeId)
        var globalAlert: String? = null
        for (ent in entities) {
            val alert = ent.alert ?: continue
            val text = listOf(alert.headerText, alert.descriptionText).filter { it.isNotBlank() }.joinToString(" - ")
            if (text.isBlank()) continue
            if (alert.informedEntities.isEmpty()) {
                globalAlert = text
            } else if (alert.informedEntities.any { it.routeId.isNotBlank() && normalizeNtId(it.routeId) == normTarget }) {
                return text
            }
        }
        return globalAlert
    }

    fun activeFeedEntityCount(): Int {
        val tuCount = loadedTripUpdateFeed?.entities?.size ?: 0
        val vpCount = loadedVehicleFeed?.entities?.size ?: 0
        return maxOf(tuCount, vpCount)
    }

    private const val LIVE_FETCH_MIN_INTERVAL_MS = 45_000L
    private const val ALERT_LOW_BW_INTERVAL_MS = 10 * 60_000L

    @Volatile
    private var lastAlertFetchMs: Long = 0L

    /**
     * ODPT GTFS-Realtime API から最新の3フィードを取得する（APIキーがある場合）。
     * 車両位置 (FILE_VEHICLE) と遅延 (FILE_TRIP_UPDATE) を並列取得し、
     * 128kbps 低速回線では更新頻度の低い alert フィードを10分間隔に間引いて高速化する。
     */
    fun fetchLiveOdptFeeds(context: Context, consumerKey: String? = null, forceRefresh: Boolean = false): Boolean {
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh && lastFetchTimeMs > 0L && (nowMs - lastFetchTimeMs) < LIVE_FETCH_MIN_INTERVAL_MS) {
            return false
        }
        lastFetchTimeMs = nowMs
        if (consumerKey.isNullOrBlank()) {
            lastFetchStatus = "ODPT APIキー未設定（ダイヤ定刻基準で正確に案内中）"
            return false
        }
        val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(context)
        val shouldFetchAlert = forceRefresh || !lowBw || (nowMs - lastAlertFetchMs) >= ALERT_LOW_BW_INTERVAL_MS
        val baseUrl = "https://api.odpt.org/api/v4/gtfs/realtime"
        val targets = buildList {
            add(FILE_VEHICLE)
            add(FILE_TRIP_UPDATE)
            if (shouldFetchAlert) add(FILE_ALERT)
        }
        val anySuccess = AtomicBoolean(false)
        val anyDataChanged = AtomicBoolean(false)
        val lastErrCode = AtomicInteger(0)
        val outDir = File(context.getExternalFilesDir(null), ASSET_DIR).apply { mkdirs() }
        val pool = Executors.newFixedThreadPool(minOf(targets.size, LowBandwidthHttpHelper.computeMaxConcurrentFetches(lowBw)))
        try {
            val futures = targets.map { name ->
                pool.submit(Callable {
                    val urlStr = "$baseUrl/$name?acl:consumerKey=${consumerKey.trim()}"
                    runCatching {
                        val cKey = if (forceRefresh) null else "ntbus_$name"
                        when (val res = LowBandwidthHttpHelper.fetchBytes(context, urlStr, cacheKey = cKey)) {
                            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                                if (name == FILE_ALERT) lastAlertFetchMs = nowMs
                                anySuccess.set(true)
                            }
                            is LowBandwidthHttpHelper.FetchResult.Success -> {
                                val bytes = res.bytes
                                if (bytes.size >= 10) {
                                    val parsed = parseFeedMessage(bytes)
                                    if (parsed.header.gtfsRealtimeVersion.isNotBlank()) {
                                        when (name) {
                                            FILE_ALERT -> {
                                                loadedAlertFeed = parsed
                                                lastAlertFetchMs = nowMs
                                            }
                                            FILE_TRIP_UPDATE -> loadedTripUpdateFeed = parsed
                                            FILE_VEHICLE -> loadedVehicleFeed = parsed
                                        }
                                        lastLoadedAtMs = System.currentTimeMillis()
                                        runCatching { File(outDir, name).writeBytes(bytes) }
                                        anySuccess.set(true)
                                        anyDataChanged.set(true)
                                    }
                                }
                            }
                            is LowBandwidthHttpHelper.FetchResult.Failure -> {
                                lastErrCode.set(res.statusCode)
                            }
                        }
                    }
                })
            }
            futures.forEach { runCatching { it.get() } }
        } finally {
            pool.shutdownNow()
        }
        if (anyDataChanged.get()) {
            invalidateCache()
        }
        if (anySuccess.get()) {
            lastFetchStatus = "西東京バス接続成功 (${activeFeedEntityCount()}両受信中)"
        } else {
            val err = lastErrCode.get()
            lastFetchStatus = if (err == 401 || err == 403 || err == 404) {
                "西東京バス APIキー無効または未登録 (HTTP $err)"
            } else {
                "西東京バス 取得失敗 (ネットワーク不通またはサーバー応答なし)"
            }
        }
        return anySuccess.get()
    }

    @Synchronized
    fun invalidateCache() {
        cachedKey = null
        cachedTripsByNo = emptyMap()
        cachedLiveTripsByRoute = emptyMap()
        cachedDelaysByTripNo = emptyMap()
    }

    private fun readFeedFromStorageOrAssets(context: Context, fileName: String): GtfsRtFeedMessage {
        val candidates = listOfNotNull(
            context.getExternalFilesDir(ASSET_DIR)?.let { File(it, fileName) },
            context.getExternalFilesDir(null)?.let { File(File(it, ASSET_DIR), fileName) },
            File(File(context.filesDir, ASSET_DIR), fileName)
        )
        for (file in candidates) {
            if (file.isFile && file.length() >= 8L) {
                runCatching {
                    return parseFeedMessage(file.readBytes())
                }
            }
        }
        return runCatching {
            context.assets.open("$ASSET_DIR/$fileName").use { input ->
                parseFeedMessage(input.readBytes())
            }
        }.getOrElse {
            GtfsRtFeedMessage()
        }
    }

    // =========================================================================
    // 西東京バス判定ヘルパー
    // =========================================================================

    fun isNishiTokyoBusRoute(routeId: String?, operator: String?, lineName: String? = null): Boolean {
        if (!routeId.isNullOrBlank() && (
                routeId.startsWith("NT_") ||
                    routeId.startsWith("GTFS_NISHITOKYO_BUS:") ||
                    routeId.contains("NishiTokyoBus", ignoreCase = true)
                )
        ) {
            return true
        }
        if (!operator.isNullOrBlank() && (
                operator.contains("西東京") ||
                    operator.contains("はちバス") ||
                    operator.contains("はむらん") ||
                    operator.contains("るのバス") ||
                    operator.contains("ひので")
                )
        ) {
            return true
        }
        return false
    }

    private fun normalizeNtId(rawId: String): String {
        val trimmed = rawId.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.startsWith("NT_")) trimmed else "NT_$trimmed"
    }

    // =========================================================================
    // 経路検索・時刻表・マップ向けのリアルタイムデータ解決
    // =========================================================================

    /**
     * 経路探索 (RouteSearcher) 向けに、現在運行中または直近発車予定の西東京バス全便の
     * `tripNo -> 遅延秒数 (delaySeconds)` マップを返す。
     */
    fun getAllActiveTripDelays(db: SQLiteDatabase, now: LocalDateTime): Map<Long, Int> {
        if (!isLiveFeedActive()) return emptyMap()
        ensureActiveTripsComputed(db, now, liveOnly = true)
        return cachedDelaysByTripNo
    }

    /**
     * 特定の便の遅延秒数を返す（西東京バス以外は 0）。
     */
    fun getTripDelaySeconds(db: SQLiteDatabase, tripNo: Long, now: LocalDateTime): Int {
        if (tripNo <= 0L || !isLiveFeedActive()) return 0
        ensureActiveTripsComputed(db, now, liveOnly = true)
        return cachedDelaysByTripNo[tripNo] ?: 0
    }

    /**
     * TripUpdate から指定停留所 (seq, stopId) における実遅延秒数を精密に抽出する。
     * - GTFS-RT 仕様:
     *   1. 当該停留所の StopTimeUpdate があればその departure / arrival から delay または time 差分を取得。
     *   2. 当該停留所の明示的更新がない場合は、手前停留所の遅延を前方に伝播。
     *   3. それでも特定できない場合は TripUpdate.delay、またはフィード内で報告されている最新の遅延を採用。
     */
    fun resolveDelaySecondsFromTripUpdate(
        tu: GtfsRtTripUpdate,
        seq: Int = 0,
        stopId: String = "",
        stationId: String = "",
        scheduledDepSec: Int = 0,
        midnight: LocalDateTime = LocalDateTime.MIN
    ): Int {
        if (tu.delay != 0) return tu.delay

        val updates = tu.stopTimeUpdates
        if (updates.isEmpty()) return 0

        fun extractDelay(ev: GtfsRtStopTimeEvent?, schedSec: Int): Int? {
            if (ev == null) return null
            if (ev.delay != 0) return ev.delay
            if (ev.time != 0L && schedSec > 0 && midnight != LocalDateTime.MIN) {
                val schedEpoch = midnight.plusSeconds(schedSec.toLong())
                    .atZone(ZoneId.systemDefault()).toEpochSecond()
                val diff = (ev.time - schedEpoch).toInt()
                if (diff != 0) return diff
            }
            return null
        }

        // 1. 当該停留所の StopTimeUpdate 照合（版数違いで stop_sequence がずれることがあるため停留所IDを優先）
        val byStopId = updates.firstOrNull { stu ->
            stu.stopId.isNotBlank() && (
                (stopId.isNotBlank() && (
                    stu.stopId == stopId ||
                    normalizeNtId(stu.stopId) == stopId ||
                    stu.stopId.removePrefix("NT_") == stopId.removePrefix("NT_")
                )) ||
                (stationId.isNotBlank() && (
                    stu.stopId == stationId ||
                    normalizeNtId(stu.stopId) == stationId ||
                    stu.stopId.startsWith("${stationId}_") ||
                    stu.stopId.startsWith("${stationId.removePrefix("NT_")}_")
                ))
            )
        }
        val exact = byStopId ?: updates.firstOrNull { stu ->
            (stu.stopId.isBlank() || (stopId.isBlank() && stationId.isBlank())) && seq > 0 && stu.stopSequence == seq
        }

        if (exact != null) {
            val dep = extractDelay(exact.departure, scheduledDepSec)
            if (dep != null) return dep
            val arr = extractDelay(exact.arrival, scheduledDepSec)
            if (arr != null) return arr
            if (exact.departure != null && exact.departure.delay != 0) return exact.departure.delay
            if (exact.arrival != null && exact.arrival.delay != 0) return exact.arrival.delay
        }

        // 2. GTFS-RT 前方伝播: 当該停留所より手前にある更新の遅延を継承
        val priorUpdates = if (seq > 0) {
            updates.filter { it.stopSequence in 1 until seq }.sortedByDescending { it.stopSequence }
        } else {
            updates
        }

        for (prior in priorUpdates) {
            val d = extractDelay(prior.departure, 0)
                ?: extractDelay(prior.arrival, 0)
                ?: prior.departure?.delay?.takeIf { it != 0 }
                ?: prior.arrival?.delay?.takeIf { it != 0 }
            if (d != null) return d
        }

        // 3. 最新報告遅延（フィード末尾から逆順探索）
        val anyLatest = updates.asReversed().firstNotNullOfOrNull { stu ->
            stu.departure?.delay?.takeIf { it != 0 }
                ?: stu.arrival?.delay?.takeIf { it != 0 }
                ?: extractDelay(stu.departure, 0)
                ?: extractDelay(stu.arrival, 0)
        }
        if (anyLatest != null) return anyLatest

        return 0
    }

    /**
     * Google Maps 同等のリアルタイム遅延・見込み時刻計算。
     * - GTFS-RT (TripUpdate / StopTimeUpdate) の配信データが存在する場合は、該当停留所（またはGTFS標準の直前停留所伝播）の
     *   公式遅延秒数を直接反映。
     * - リアルタイム未配信時はダイヤ定刻（0秒遅延・定刻）を基本とする。
     */
    internal fun computeDynamicDelaySeconds(
        info: ActiveBusTripInfo?,
        tripNo: Long,
        seq: Int,
        routeId: String,
        lineName: String,
        headsign: String,
        scheduledTime: LocalDateTime,
        now: LocalDateTime
    ): Int {
        if (info != null && info.hasLiveRt) {
            val tu = info.explicitTu
            val targetStop = info.stops.firstOrNull { it.seq == seq }
            val liveDelay = if (tu != null) {
                resolveDelaySecondsFromTripUpdate(
                    tu = tu,
                    seq = seq,
                    stopId = targetStop?.stopId ?: "",
                    stationId = targetStop?.stationId ?: "",
                    scheduledDepSec = targetStop?.depSec ?: 0,
                    midnight = info.midnight
                )
            } else {
                info.delaySeconds
            }
            return if (liveDelay == 0 && info.delaySeconds != 0) info.delaySeconds else liveDelay
        }

        // リアルタイム情報未受信時、または公式フィードで遅延なしの場合: スケジュール予定時刻通り(遅延0秒)
        return 0
    }

    /**
     * 時刻表シート (`DepartureSheet`) の各発車行に表示する Google Maps 風の遅延・走行位置ステータスを解決する。
     */
    fun resolveDepartureRealtime(
        db: SQLiteDatabase,
        tripNo: Long,
        seq: Int,
        routeId: String,
        operator: String,
        lineName: String,
        headsign: String,
        scheduledTime: LocalDateTime,
        now: LocalDateTime
    ): DepartureRealtimeStatus? {
        if (!isNishiTokyoBusRoute(routeId, operator, lineName)) return null

        val minutesUntilScheduled = Duration.between(now, scheduledTime).toMinutes()
        // 現在時刻から過去60分〜未来180分の範囲にある便についてリアルタイム案内を提供
        if (minutesUntilScheduled !in -60L..180L) return null

        // ライブフィード（TripUpdate / VehiclePosition）が空のときはDB全スキャンを行わず即座に返却
        if (!isLiveFeedActive()) {
            val alert = resolveAlertOnlyForRoute(routeId) ?: return null
            return DepartureRealtimeStatus(
                isRealtime = false,
                delaySeconds = 0,
                delayMinutes = 0,
                scheduledTime = scheduledTime,
                expectedTime = scheduledTime,
                statusBadgeText = "定刻",
                vehicleStatusText = "",
                alertText = alert
            )
        }

        ensureActiveTripsComputed(db, now, liveOnly = true)

        val routeCandidates = cachedLiveTripsByRoute[routeId]
            ?: cachedLiveTripsByRoute[routeId.removePrefix("NT_")]
            ?: cachedLiveTripsByRoute[lineName]
            ?: emptyList()
        val activeInfo = cachedTripsByNo[tripNo]
            ?: routeCandidates.firstOrNull { cand ->
                cand.hasLiveRt &&
                cand.stops.firstOrNull { it.seq == seq }?.let { sp ->
                    val candSched = cand.midnight.plusSeconds(sp.depSec.toLong())
                    abs(Duration.between(candSched, scheduledTime).toMinutes()) <= 5
                } == true
            }
        val isRealtime = activeInfo?.hasLiveRt == true
        if (!isRealtime) {
            val alert = activeInfo?.alertText ?: resolveAlertOnlyForRoute(routeId) ?: return null
            return DepartureRealtimeStatus(
                isRealtime = false,
                delaySeconds = 0,
                delayMinutes = 0,
                scheduledTime = scheduledTime,
                expectedTime = scheduledTime,
                statusBadgeText = "定刻",
                vehicleStatusText = "",
                alertText = alert
            )
        }
        val rawDelaySec = computeDynamicDelaySeconds(
            info = activeInfo,
            tripNo = tripNo,
            seq = seq,
            routeId = routeId,
            lineName = lineName,
            headsign = headsign,
            scheduledTime = scheduledTime,
            now = now
        )
        val (delayMin, delaySec) = normalizeRealtimeDelay(rawDelaySec)
        val expectedTime = scheduledTime.plusSeconds(delaySec.toLong())

        val badgeText = when {
            delayMin >= 1 -> "約${delayMin}分遅れ"
            delayMin <= -1 -> "約${abs(delayMin)}分早発"
            else -> "定刻"
        }

        val vehicleStatus = buildVehicleRelativeStatusText(activeInfo!!, seq, now)
        val currentStop = resolveCurrentStopPoint(activeInfo, now)?.first

        return DepartureRealtimeStatus(
            isRealtime = true,
            delaySeconds = delaySec,
            delayMinutes = delayMin,
            scheduledTime = scheduledTime,
            expectedTime = expectedTime,
            statusBadgeText = badgeText,
            vehicleStatusText = vehicleStatus,
            alertText = activeInfo.alertText,
            vehicleLabel = activeInfo.vehicleLabel,
            currentStopSeq = currentStop?.seq ?: 0,
            currentStopName = currentStop?.name ?: ""
        )
    }

    /**
     * 便の停車駅一覧 (`TimetableDb.tripStops`) 向けに、その便の遅延秒数と現在バスがいる停留所 seq を返す。
     */
    fun resolveTripDetailRealtime(
        db: SQLiteDatabase,
        tripNo: Long,
        now: LocalDateTime
    ): Triple<Int, Int, String>? {
        if (tripNo <= 0L || !isLiveFeedActive()) return null
        ensureActiveTripsComputed(db, now, liveOnly = true)
        val info = cachedTripsByNo[tripNo] ?: return null
        val currentStop = resolveCurrentStopPoint(info, now)
        val curSeq = currentStop?.first?.seq ?: 0
        val statusLabel = currentStop?.second ?: ""
        return Triple(info.delaySeconds, curSeq, statusLabel)
    }

    /**
     * 現在走行中の西東京バス全車両の位置リストを返す（地図レイヤおよびタップ詳細カード用）。
     */
    fun getActiveVehicles(db: SQLiteDatabase, now: LocalDateTime): List<RealtimeBusVehicle> {
        ensureActiveTripsComputed(db, now, liveOnly = isLiveFeedActive())
        val result = ArrayList<RealtimeBusVehicle>()

        // 1. GTFS-RT バイナリフィードに直接 VehiclePosition エンティティが含まれている場合は最優先で反映
        val explicitVehicles = loadedVehicleFeed?.entities?.mapNotNull { it.vehicle }.orEmpty()
        val explicitTripUpdates = loadedTripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }.orEmpty()
        val tripUpdatesByTripId = HashMap<String, GtfsRtTripUpdate>()
        val tripUpdatesByVehicleId = HashMap<String, GtfsRtTripUpdate>()
        explicitTripUpdates.forEach { tu ->
            val rawId = tu.trip.tripId.trim()
            if (rawId.isNotBlank()) {
                val base = rawId.replace(Regex("_\\d{8}$"), "")
                listOf(rawId, normalizeNtId(rawId), rawId.removePrefix("NT_"), base, normalizeNtId(base), base.removePrefix("NT_")).forEach {
                    if (it.isNotBlank()) tripUpdatesByTripId[it] = tu
                }
            }
            tu.vehicle?.id?.trim()?.takeIf { it.isNotBlank() }?.let {
                tripUpdatesByVehicleId[it] = tu
                tripUpdatesByVehicleId[it.removePrefix("NT-")] = tu
            }
            tu.vehicle?.label?.trim()?.takeIf { it.isNotBlank() }?.let {
                tripUpdatesByVehicleId[it] = tu
            }
        }

        for (vp in explicitVehicles) {
            val pos = vp.position ?: continue
            if (pos.latitude == 0f && pos.longitude == 0f) continue
            val rawTripId = vp.trip.tripId.trim()
            val normTripId = normalizeNtId(rawTripId)
            val baseTripId = rawTripId.replace(Regex("_\\d{8}$"), "")
            val matchedInfo = cachedTripsByNo.values.firstOrNull { it.explicitVp === vp }
                ?: cachedTripsByNo.values.firstOrNull {
                it.tripId == normTripId || it.tripId == rawTripId || it.tripId == baseTripId ||
                it.tripId.removePrefix("NT_") == rawTripId.removePrefix("NT_")
            }
                ?: cachedTripsByNo.values.firstOrNull { info ->
                    val r = vp.trip.routeId.trim().removePrefix("NT_")
                    val vStopNorm = vp.stopId.trim().removePrefix("NT_")
                    (r.isNotBlank() && (info.routeId.removePrefix("NT_") == r || info.lineName == r)) &&
                    (vStopNorm.isNotBlank() && info.stops.any { s ->
                        val sNorm = s.stopId.removePrefix("NT_")
                        val stnNorm = s.stationId.removePrefix("NT_")
                        sNorm == vStopNorm || stnNorm == vStopNorm.substringBefore('_')
                    })
                }
            val tu = tripUpdatesByTripId[normTripId]
                ?: tripUpdatesByTripId[rawTripId]
                ?: tripUpdatesByTripId[baseTripId]
                ?: tripUpdatesByTripId[rawTripId.removePrefix("NT_")]
                ?: vp.vehicle?.id?.let { tripUpdatesByVehicleId[it] }
                ?: vp.vehicle?.label?.let { tripUpdatesByVehicleId[it] }
                ?: matchedInfo?.explicitTu

            val curSeq = if (vp.currentStopSequence > 0) vp.currentStopSequence else 1
            val curStop = matchedInfo?.stops?.firstOrNull { it.seq == curSeq }
                ?: (if (vp.stopId.isNotBlank()) {
                    val vStopNorm = vp.stopId.trim().removePrefix("NT_")
                    matchedInfo?.stops?.firstOrNull { s ->
                        val sNorm = s.stopId.removePrefix("NT_")
                        val stnNorm = s.stationId.removePrefix("NT_")
                        sNorm == vStopNorm || stnNorm == vStopNorm.substringBefore('_')
                    }
                } else null)
            val delaySec = if (tu != null) {
                val d = resolveDelaySecondsFromTripUpdate(
                    tu = tu,
                    seq = curSeq,
                    stopId = vp.stopId,
                    scheduledDepSec = curStop?.depSec ?: 0,
                    midnight = matchedInfo?.midnight ?: LocalDateTime.MIN
                )
                if (d == 0 && (matchedInfo?.delaySeconds ?: 0) != 0) matchedInfo?.delaySeconds ?: 0 else d
            } else {
                matchedInfo?.delaySeconds ?: 0
            }
            val delayMin = (delaySec / 60.0).roundToInt()
            var lineName = matchedInfo?.lineName
            var headsign = matchedInfo?.headsign
            var curStopName = curStop?.name

            if (lineName.isNullOrBlank()) {
                val rClean = vp.trip.routeId.trim().removePrefix("NT_")
                if (rClean.isNotBlank()) {
                    runCatching {
                        db.rawQuery(
                            "SELECT name FROM routes WHERE route_id = ? OR route_id = ? LIMIT 1",
                            arrayOf("NT_$rClean", rClean)
                        ).use { c ->
                            if (c.moveToNext()) lineName = c.getString(0)
                        }
                    }
                }
                if (lineName.isNullOrBlank()) lineName = rClean
            }

            if (headsign.isNullOrBlank() || headsign == "西東京バス") {
                val rClean = vp.trip.routeId.trim().removePrefix("NT_")
                if (rClean.isNotBlank()) {
                    runCatching {
                        db.rawQuery(
                            "SELECT headsign FROM trips WHERE route_id = ? OR route_id = ? LIMIT 1",
                            arrayOf("NT_$rClean", rClean)
                        ).use { c ->
                            if (c.moveToNext()) headsign = c.getString(0)
                        }
                    }
                }
                if (headsign.isNullOrBlank()) headsign = "西東京バス"
            }

            if (curStopName.isNullOrBlank() && vp.stopId.isNotBlank()) {
                val sClean = vp.stopId.trim().removePrefix("NT_")
                val poleBase = sClean.substringBefore('_')
                runCatching {
                    db.rawQuery(
                        "SELECT name FROM stops WHERE stop_id = ? OR stop_id = ? OR station_id = ? OR station_id = ? LIMIT 1",
                        arrayOf("NT_$sClean", sClean, "NT_$poleBase", poleBase)
                    ).use { c ->
                        if (c.moveToNext()) curStopName = c.getString(0)
                    }
                }
            }
            if (curStopName.isNullOrBlank()) {
                curStopName = if (vp.stopId.isNotBlank()) vp.stopId else headsign
            }

            val nextStop = matchedInfo?.stops?.firstOrNull { it.seq > curSeq } ?: matchedInfo?.stops?.lastOrNull()
            val rawNextName = nextStop?.name ?: headsign
            val effectiveNextStopName = if (vp.currentStatus == 0 && !curStopName.isNullOrBlank() && curStopName != headsign) {
                curStopName
            } else {
                rawNextName
            }
            val targetStopForArr = if (vp.currentStatus == 0) (curStop ?: nextStop) else nextStop

            val vLabel = vp.vehicle?.label?.ifBlank { vp.vehicle.id }
                ?: matchedInfo?.vehicleLabel
                ?: "NT-${abs(normTripId.hashCode()) % 900 + 100}"
            val statusStr = when (vp.currentStatus) {
                0 -> "まもなく「$curStopName」に到着"
                1 -> "「$curStopName」に停車中"
                else -> "「$rawNextName」へ向けて走行中"
            }
            val expectedArr = if (targetStopForArr != null && matchedInfo != null) {
                val t = matchedInfo.midnight.plusSeconds((targetStopForArr.arrSec + delaySec).toLong())
                String.format(Locale.JAPAN, "%02d:%02d", t.hour, t.minute)
            } else ""

            result.add(
                RealtimeBusVehicle(
                    vehicleId = vp.vehicle?.id?.ifBlank { vLabel } ?: vLabel,
                    vehicleLabel = vLabel,
                    tripNo = matchedInfo?.tripNo ?: 0L,
                    tripId = normTripId,
                    routeId = matchedInfo?.routeId ?: normalizeNtId(vp.trip.routeId),
                    lineName = lineName,
                    headsign = headsign,
                    lat = pos.latitude.toDouble(),
                    lon = pos.longitude.toDouble(),
                    bearing = pos.bearing,
                    delaySeconds = delaySec,
                    delayMinutes = delayMin,
                    currentStopSeq = curSeq,
                    currentStopName = curStopName,
                    nextStopSeq = if (vp.currentStatus == 0) curSeq else (nextStop?.seq ?: curSeq),
                    nextStopName = effectiveNextStopName,
                    currentStatus = vp.currentStatus,
                    statusSummary = statusStr,
                    expectedNextArrival = expectedArr,
                    alertText = matchedInfo?.alertText
                )
            )
        }

        if (result.isNotEmpty()) {
            return result
        }

        // 2. バイナリフィードが空ヘッダ（エンティティ0件）の場合は、timetable.db の現在走行中便からリアルタイム位置を補間
        for (info in cachedTripsByNo.values) {
            val vehicle = interpolateActiveVehicle(info, now) ?: continue
            result.add(vehicle)
        }
        return result
    }

    /**
     * MapLibre の `"realtime-buses"` GeoJSON Source にセットする FeatureCollection 文字列を生成する。
     */
    fun getActiveVehiclesGeoJson(db: SQLiteDatabase, now: LocalDateTime): String {
        return buildGeoJsonForVehicles(getActiveVehicles(db, now))
    }

    /**
     * 取得済みの車両リストから直接 GeoJSON を生成する（DB重複クエリを回避）。
     */
    fun buildGeoJsonForVehicles(vehicles: List<RealtimeBusVehicle>): String {
        if (vehicles.isEmpty()) {
            return """{"type":"FeatureCollection","features":[]}"""
        }
        val sb = StringBuilder(vehicles.size * 320)
        sb.append("""{"type":"FeatureCollection","features":[""")
        vehicles.forEachIndexed { idx, v ->
            if (idx > 0) sb.append(",")
            val delayBadge = when {
                v.delayMinutes >= 1 -> "+${v.delayMinutes}分"
                v.delayMinutes <= -1 -> "${v.delayMinutes}分"
                else -> "定刻"
            }
            val shortLine = v.lineName.take(6)
            val mapLabel = "$shortLine ($delayBadge)"
            val badgeColor = if (v.delayMinutes >= 1) "#D93025" else "#188038"
            val iconImage = when (v.operatorKey) {
                "keio" -> if (v.delayMinutes >= 1) "bus-emoji-keio-delayed" else "bus-emoji-keio-ontime"
                "kanachu" -> if (v.delayMinutes >= 1) "bus-emoji-kanachu-delayed" else "bus-emoji-kanachu-ontime"
                else -> if (v.delayMinutes >= 1) "bus-emoji-delayed" else "bus-emoji-ontime"
            }
            sb.append("""{"type":"Feature","properties":{""")
            sb.append(""""vehicle_id":${JSONObject.quote(v.vehicleId)},""")
            sb.append(""""vehicle_label":${JSONObject.quote(v.vehicleLabel)},""")
            sb.append(""""operator_key":${JSONObject.quote(v.operatorKey)},""")
            sb.append(""""operator_name":${JSONObject.quote(v.operatorName)},""")
            sb.append(""""trip_no":${v.tripNo},""")
            sb.append(""""route_id":${JSONObject.quote(v.routeId)},""")
            sb.append(""""line_name":${JSONObject.quote(v.lineName)},""")
            sb.append(""""headsign":${JSONObject.quote(v.headsign)},""")
            sb.append(""""delay_min":${v.delayMinutes},""")
            sb.append(""""delay_badge":${JSONObject.quote(delayBadge)},""")
            sb.append(""""map_label":${JSONObject.quote(mapLabel)},""")
            sb.append(""""badge_color":${JSONObject.quote(badgeColor)},""")
            sb.append(""""icon_image":${JSONObject.quote(iconImage)},""")
            sb.append(""""status_summary":${JSONObject.quote(v.statusSummary)},""")
            sb.append(""""current_stop":${JSONObject.quote(v.currentStopName)},""")
            sb.append(""""next_stop":${JSONObject.quote(v.nextStopName)},""")
            sb.append(""""expected_arr":${JSONObject.quote(v.expectedNextArrival)},""")
            val safeBearing = if (v.bearing.isFinite()) v.bearing else 0f
            val safeLon = if (v.lon.isFinite()) v.lon else 0.0
            val safeLat = if (v.lat.isFinite()) v.lat else 0.0
            sb.append(""""bearing":$safeBearing""")
            sb.append("""},"geometry":{"type":"Point","coordinates":[$safeLon,$safeLat]}}""")
        }
        sb.append("]}")
        return sb.toString()
    }

    /**
     * 現在時刻における西東京バスの合成 GTFS-Realtime `FeedMessage` (TripUpdate / VehiclePosition) を生成し、
     * Protocol Buffers バイナリとしてエンコード可能にする。
     */
    fun buildSynthesizedTripUpdateFeed(db: SQLiteDatabase, now: LocalDateTime): GtfsRtFeedMessage {
        ensureActiveTripsComputed(db, now, liveOnly = false)
        val epochSec = System.currentTimeMillis() / 1000L
        val entities = cachedTripsByNo.values.map { info ->
            val rawTripId = info.tripId.removePrefix("NT_")
            val rawRouteId = info.routeId.removePrefix("NT_")
            val stopUpdates = info.stops.map { sp ->
                GtfsRtStopTimeUpdate(
                    stopSequence = sp.seq,
                    stopId = sp.stopId.removePrefix("NT_"),
                    arrival = GtfsRtStopTimeEvent(delay = info.delaySeconds),
                    departure = GtfsRtStopTimeEvent(delay = info.delaySeconds),
                    scheduleRelationship = 0
                )
            }
            GtfsRtFeedEntity(
                id = "tu_$rawTripId",
                tripUpdate = GtfsRtTripUpdate(
                    trip = GtfsRtTripDescriptor(
                        tripId = rawTripId,
                        routeId = rawRouteId,
                        scheduleRelationship = 0
                    ),
                    vehicle = GtfsRtVehicleDescriptor(
                        id = info.vehicleId,
                        label = info.vehicleLabel
                    ),
                    stopTimeUpdates = stopUpdates,
                    timestamp = epochSec,
                    delay = info.delaySeconds
                )
            )
        }
        return GtfsRtFeedMessage(
            header = GtfsRtFeedHeader(
                gtfsRealtimeVersion = "2.0",
                incrementality = 0,
                timestamp = epochSec
            ),
            entities = entities
        )
    }

    // =========================================================================
    // 内部実装: timetable.db の西東京バス運行便ロード＆遅延・位置計算
    // =========================================================================

    @Synchronized
    private fun ensureActiveTripsComputed(db: SQLiteDatabase, now: LocalDateTime, liveOnly: Boolean = true) {
        val today = now.toLocalDate()
        val ymd = today.year * 10000 + today.monthValue * 100 + today.dayOfMonth
        // 5分ごとにタイムバケットを進め、フィード更新 (lastLoadedAtMs) があれば即時再計算
        val timeBucket = Duration.between(today.atStartOfDay(), now).seconds / 300L
        val key = ActiveTripCacheKey(ymd, timeBucket, lastLoadedAtMs, liveOnly)
        val existingKey = cachedKey
        if (existingKey != null && existingKey.ymd == key.ymd && existingKey.timeBucket == key.timeBucket &&
            existingKey.feedVersion == key.feedVersion && (!existingKey.liveOnly || liveOnly)
        ) {
            return
        }

        val tripsMap = HashMap<Long, ActiveBusTripInfo>()
        val delaysMap = HashMap<Long, Int>()
        val liveByRoute = HashMap<String, MutableList<ActiveBusTripInfo>>()

        val allTuEntities = loadedTripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }.orEmpty()
        val allVpEntities = loadedVehicleFeed?.entities?.mapNotNull { it.vehicle }.orEmpty()
        if (liveOnly && allTuEntities.isEmpty() && allVpEntities.isEmpty()) {
            cachedKey = key
            cachedTripsByNo = emptyMap()
            cachedLiveTripsByRoute = emptyMap()
            cachedDelaysByTripNo = emptyMap()
            return
        }

        // GTFS-RT バイナリフィード内の TripUpdate と VehiclePosition をマルチキー索引化
        val tripUpdatesByTripId = HashMap<String, GtfsRtTripUpdate>()
        val tripUpdatesByRouteAndTime = HashMap<String, GtfsRtTripUpdate>()
        val tripUpdatesByVehicleId = HashMap<String, GtfsRtTripUpdate>()
        val feedRouteKeys = HashSet<String>()
        allTuEntities.forEach { tu ->
            val rawId = tu.trip.tripId.trim()
            if (rawId.isNotBlank()) {
                val base = rawId.replace(Regex("_\\d{8}$"), "")
                listOf(rawId, normalizeNtId(rawId), rawId.removePrefix("NT_"), base, normalizeNtId(base), base.removePrefix("NT_")).forEach {
                    if (it.isNotBlank()) tripUpdatesByTripId[it] = tu
                }
            }
            val rId = tu.trip.routeId.trim()
            if (rId.isNotBlank()) {
                feedRouteKeys.add(rId)
                feedRouteKeys.add(normalizeNtId(rId))
                feedRouteKeys.add(rId.removePrefix("NT_"))
            }
            val sTime = tu.trip.startTime.trim()
            if (rId.isNotBlank() && sTime.isNotBlank()) {
                val cleanTime = sTime.take(5)
                tripUpdatesByRouteAndTime["${normalizeNtId(rId)}#$cleanTime"] = tu
                tripUpdatesByRouteAndTime["${rId.removePrefix("NT_")}#$cleanTime"] = tu
                tripUpdatesByRouteAndTime["$rId#$cleanTime"] = tu
            }
            tu.vehicle?.id?.trim()?.takeIf { it.isNotBlank() }?.let {
                tripUpdatesByVehicleId[it] = tu
                tripUpdatesByVehicleId[it.removePrefix("NT-")] = tu
            }
            tu.vehicle?.label?.trim()?.takeIf { it.isNotBlank() }?.let {
                tripUpdatesByVehicleId[it] = tu
            }
        }

        val vehiclesByTripId = HashMap<String, GtfsRtVehiclePosition>()
        val vehiclesByRouteAndTime = HashMap<String, GtfsRtVehiclePosition>()
        val vehiclesByVehicleId = HashMap<String, GtfsRtVehiclePosition>()
        allVpEntities.forEach { vp ->
            val rawId = vp.trip.tripId.trim()
            if (rawId.isNotBlank()) {
                val base = rawId.replace(Regex("_\\d{8}$"), "")
                listOf(rawId, normalizeNtId(rawId), rawId.removePrefix("NT_"), base, normalizeNtId(base), base.removePrefix("NT_")).forEach {
                    if (it.isNotBlank()) vehiclesByTripId[it] = vp
                }
            }
            val rId = vp.trip.routeId.trim()
            if (rId.isNotBlank()) {
                feedRouteKeys.add(rId)
                feedRouteKeys.add(normalizeNtId(rId))
                feedRouteKeys.add(rId.removePrefix("NT_"))
            }
            val sTime = vp.trip.startTime.trim()
            if (rId.isNotBlank() && sTime.isNotBlank()) {
                val cleanTime = sTime.take(5)
                vehiclesByRouteAndTime["${normalizeNtId(rId)}#$cleanTime"] = vp
                vehiclesByRouteAndTime["${rId.removePrefix("NT_")}#$cleanTime"] = vp
                vehiclesByRouteAndTime["$rId#$cleanTime"] = vp
            }
            vp.vehicle?.id?.trim()?.takeIf { it.isNotBlank() }?.let {
                vehiclesByVehicleId[it] = vp
                vehiclesByVehicleId[it.removePrefix("NT-")] = vp
            }
            vp.vehicle?.label?.trim()?.takeIf { it.isNotBlank() }?.let {
                vehiclesByVehicleId[it] = vp
            }
        }

        val feedAlertsByRoute = HashMap<String, String>()
        var globalAlertText: String? = null
        loadedAlertFeed?.entities?.mapNotNull { it.alert }?.forEach { alert ->
            val text = listOf(alert.headerText, alert.descriptionText).filter { it.isNotBlank() }.joinToString(" - ")
            if (text.isNotBlank()) {
                if (alert.informedEntities.isEmpty()) {
                    globalAlertText = text
                } else {
                    alert.informedEntities.forEach { sel ->
                        if (sel.routeId.isNotBlank()) {
                            feedAlertsByRoute[normalizeNtId(sel.routeId)] = text
                        }
                    }
                }
            }
        }

        val midnight = today.atStartOfDay()
        val nowSec = Duration.between(midnight, now).seconds

        data class TripQueryWindow(
            val midnight: LocalDateTime,
            val services: Set<String>,
            val windowMinSec: Long,
            val windowMaxSec: Long
        )
        val windows = ArrayList<TripQueryWindow>()
        val todayServices = queryActiveServices(db, today)
        // liveOnly=true 時は未照合フォールバック用でも必要最小限の走行中ウィンドウ (-45分〜+20分)、
        // liveOnly=false 時（地図補間）は現在走行中の ±5分ウィンドウに限定し、30万行スキャンを完全に回避
        val backSec = if (liveOnly) 2700L else 300L
        val fwdSec = if (liveOnly) 1200L else 300L
        if (todayServices.isNotEmpty()) {
            windows.add(
                TripQueryWindow(
                    midnight = midnight,
                    services = todayServices,
                    windowMinSec = maxOf(0L, nowSec - backSec),
                    windowMaxSec = nowSec + fwdSec
                )
            )
        }
        // 深夜0時〜4時の場合、前日運行日の24時以降の深夜便（24:00〜28:00、0時以降発）も漏れなく取得
        if (nowSec < 14400L) {
            val yesterday = today.minusDays(1)
            val yServices = queryActiveServices(db, yesterday)
            if (yServices.isNotEmpty()) {
                windows.add(
                    TripQueryWindow(
                        midnight = yesterday.atStartOfDay(),
                        services = yServices,
                        windowMinSec = maxOf(0L, 86400L + nowSec - backSec),
                        windowMaxSec = 86400L + nowSec + fwdSec
                    )
                )
            }
        }

        if (windows.isNotEmpty()) {
            val rawStopsByTrip = LinkedHashMap<Long, MutableList<StopPoint>>()
            val metaByTrip = HashMap<Long, Array<String>>()
            val midnightsByTrip = HashMap<Long, LocalDateTime>()

            fun loadStopsForTripNos(tripNos: Collection<Long>) {
                if (tripNos.isEmpty()) return
                val list = tripNos.toList()
                val chunkSize = 400
                var offset = 0
                while (offset < list.size) {
                    val end = minOf(offset + chunkSize, list.size)
                    val chunk = list.subList(offset, end)
                    val inClause = chunk.joinToString(",")
                    val sql = """
                        SELECT st.trip, st.seq, st.stop_id, st.station_id, s.name, stn.lat, stn.lon, st.arr_sec, st.dep_sec
                        FROM stop_times st
                        JOIN stops s ON s.stop_id = st.stop_id
                        LEFT JOIN stations stn ON stn.station_id = s.station_id
                        WHERE st.trip IN ($inClause)
                        ORDER BY st.trip, st.seq
                    """.trimIndent()
                    runCatching {
                        db.rawQuery(sql, null).use { c ->
                            while (c.moveToNext()) {
                                val tripNo = c.getLong(0)
                                val sp = StopPoint(
                                    seq = c.getInt(1),
                                    stopId = c.getString(2) ?: "",
                                    stationId = c.getString(3) ?: "",
                                    name = c.getString(4) ?: "",
                                    lat = c.getDouble(5),
                                    lon = c.getDouble(6),
                                    arrSec = c.getInt(7),
                                    depSec = c.getInt(8)
                                )
                                rawStopsByTrip.getOrPut(tripNo) { ArrayList() }.add(sp)
                            }
                        }
                    }.onFailure { e ->
                        Log.w(TAG, "Failed to load stop_times for NishiTokyoBus candidate trips", e)
                    }
                    offset = end
                }
            }

            if (liveOnly) {
                // 高速パス: まず軽量な trips テーブルのみ走査して trip_id 一致便を即時特定 (~20ms)
                val matchedTripNos = LinkedHashSet<Long>()
                val directMatchedTu = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<GtfsRtTripUpdate, Boolean>())
                val directMatchedVp = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<GtfsRtVehiclePosition, Boolean>())

                for (w in windows) {
                    val servicePlaceholders = w.services.joinToString(",") { "?" }
                    val headerSql = """
                        SELECT t.trip_no, t.trip_id, t.route_id, r.name, t.headsign
                        FROM trips t
                        JOIN routes r ON r.route_id = t.route_id
                        WHERE (t.route_id LIKE 'NT_%' OR t.route_id LIKE 'GTFS_NISHITOKYO_BUS:%')
                          AND t.service_id IN ($servicePlaceholders)
                    """.trimIndent()
                    runCatching {
                        db.rawQuery(headerSql, w.services.toTypedArray()).use { c ->
                            while (c.moveToNext()) {
                                val tripNo = c.getLong(0)
                                val tripId = c.getString(1) ?: ""
                                val routeId = c.getString(2) ?: ""
                                val lineName = c.getString(3) ?: ""
                                val headsign = c.getString(4) ?: ""
                                val baseTripId = tripId.replace(Regex("_\\d{8}$"), "")
                                val tu = tripUpdatesByTripId[tripId]
                                    ?: tripUpdatesByTripId[tripId.removePrefix("NT_")]
                                    ?: tripUpdatesByTripId[baseTripId]
                                    ?: tripUpdatesByTripId[baseTripId.removePrefix("NT_")]
                                val vp = vehiclesByTripId[tripId]
                                    ?: vehiclesByTripId[tripId.removePrefix("NT_")]
                                    ?: vehiclesByTripId[baseTripId]
                                    ?: vehiclesByTripId[baseTripId.removePrefix("NT_")]
                                if (tu != null || vp != null) {
                                    matchedTripNos.add(tripNo)
                                    metaByTrip[tripNo] = arrayOf(tripId, routeId, lineName, headsign)
                                    midnightsByTrip[tripNo] = w.midnight
                                    if (tu != null) directMatchedTu.add(tu)
                                    if (vp != null) directMatchedVp.add(vp)
                                }
                            }
                        }
                    }.onFailure { e ->
                        Log.w(TAG, "Failed to scan NishiTokyoBus trip headers", e)
                    }
                }

                // trip_id が版数違いで一致しなかったエンティティがある場合のみ、狭い現在走行ウィンドウの便を追加取得
                val hasUnmatched = directMatchedTu.size < allTuEntities.size || directMatchedVp.size < allVpEntities.size
                if (hasUnmatched) {
                    for (w in windows) {
                        val servicePlaceholders = w.services.joinToString(",") { "?" }
                        val candSql = """
                            SELECT DISTINCT t.trip_no, t.trip_id, t.route_id, r.name, t.headsign
                            FROM stop_times st2
                            JOIN trips t ON t.trip_no = st2.trip
                            JOIN routes r ON r.route_id = t.route_id
                            WHERE st2.dep_sec BETWEEN ${w.windowMinSec} AND ${w.windowMaxSec}
                              AND (t.route_id LIKE 'NT_%' OR t.route_id LIKE 'GTFS_NISHITOKYO_BUS:%')
                              AND t.service_id IN ($servicePlaceholders)
                        """.trimIndent()
                        runCatching {
                            db.rawQuery(candSql, w.services.toTypedArray()).use { c ->
                                while (c.moveToNext()) {
                                    val tripNo = c.getLong(0)
                                    if (matchedTripNos.add(tripNo)) {
                                        metaByTrip[tripNo] = arrayOf(
                                            c.getString(1) ?: "",
                                            c.getString(2) ?: "",
                                            c.getString(3) ?: "",
                                            c.getString(4) ?: ""
                                        )
                                        midnightsByTrip[tripNo] = w.midnight
                                    }
                                }
                            }
                        }.onFailure { e ->
                            Log.w(TAG, "Failed to query unmatched NishiTokyoBus candidate trips", e)
                        }
                    }
                }

                loadStopsForTripNos(matchedTripNos)
            } else {
                // 趣味モードのオフライン走行位置補間用（現在時刻 ±5分以内に走行中の便のみ取得）
                val candidateTripNos = LinkedHashSet<Long>()
                for (w in windows) {
                    val servicePlaceholders = w.services.joinToString(",") { "?" }
                    val candSql = """
                        SELECT DISTINCT t.trip_no, t.trip_id, t.route_id, r.name, t.headsign
                        FROM stop_times st2
                        JOIN trips t ON t.trip_no = st2.trip
                        JOIN routes r ON r.route_id = t.route_id
                        WHERE st2.dep_sec BETWEEN ${w.windowMinSec} AND ${w.windowMaxSec}
                          AND (t.route_id LIKE 'NT_%' OR t.route_id LIKE 'GTFS_NISHITOKYO_BUS:%')
                          AND t.service_id IN ($servicePlaceholders)
                    """.trimIndent()
                    runCatching {
                        db.rawQuery(candSql, w.services.toTypedArray()).use { c ->
                            while (c.moveToNext()) {
                                val tripNo = c.getLong(0)
                                if (candidateTripNos.add(tripNo)) {
                                    metaByTrip[tripNo] = arrayOf(
                                        c.getString(1) ?: "",
                                        c.getString(2) ?: "",
                                        c.getString(3) ?: "",
                                        c.getString(4) ?: ""
                                    )
                                    midnightsByTrip[tripNo] = w.midnight
                                }
                            }
                        }
                    }.onFailure { e ->
                        Log.w(TAG, "Failed to query active NishiTokyoBus trips", e)
                    }
                }
                loadStopsForTripNos(candidateTripNos)
            }

            for ((tripNo, stops) in rawStopsByTrip) {
                if (stops.size < 2) continue
                val meta = metaByTrip[tripNo] ?: continue
                val tripMidnight = midnightsByTrip[tripNo] ?: midnight
                val tripId = meta[0]
                val routeId = meta[1]
                val lineName = meta[2]
                val headsign = meta[3]

                val firstStop = stops.first()
                val startTimeStr = String.format(Locale.US, "%02d:%02d", firstStop.depSec / 3600, (firstStop.depSec % 3600) / 60)
                val routeTimeKey = "$routeId#$startTimeStr"

                val baseTripId = tripId.replace(Regex("_\\d{8}$"), "")
                val explicitTu = tripUpdatesByTripId[tripId]
                    ?: tripUpdatesByTripId[tripId.removePrefix("NT_")]
                    ?: tripUpdatesByTripId[baseTripId]
                    ?: tripUpdatesByTripId[baseTripId.removePrefix("NT_")]
                    ?: tripUpdatesByRouteAndTime[routeTimeKey]
                    ?: tripUpdatesByRouteAndTime["${routeId.removePrefix("NT_")}#$startTimeStr"]
                    ?: tripUpdatesByRouteAndTime["${lineName}#$startTimeStr"]

                val explicitVp = vehiclesByTripId[tripId]
                    ?: vehiclesByTripId[tripId.removePrefix("NT_")]
                    ?: vehiclesByTripId[baseTripId]
                    ?: vehiclesByTripId[baseTripId.removePrefix("NT_")]
                    ?: vehiclesByRouteAndTime[routeTimeKey]
                    ?: vehiclesByRouteAndTime["${routeId.removePrefix("NT_")}#$startTimeStr"]
                    ?: vehiclesByRouteAndTime["${lineName}#$startTimeStr"]
                    ?: explicitTu?.let { tu -> tu.vehicle?.id?.let { vehiclesByVehicleId[it] } ?: tu.vehicle?.label?.let { vehiclesByVehicleId[it] } }

                val finalTu = explicitTu
                    ?: explicitVp?.let { vp ->
                        vp.vehicle?.id?.let { tripUpdatesByVehicleId[it] }
                            ?: vp.vehicle?.label?.let { tripUpdatesByVehicleId[it] }
                    }

                val hasLiveRt = (finalTu != null || explicitVp != null)

                // GTFS-RT TripUpdate から実際の遅延秒数を取得。リアルタイム未配信時はダイヤ定刻(0)
                val delaySec = if (finalTu != null) {
                    val d = resolveDelaySecondsFromTripUpdate(
                        tu = finalTu,
                        scheduledDepSec = firstStop.depSec,
                        midnight = tripMidnight
                    )
                    if (d == 0) {
                        finalTu.delay.takeIf { it != 0 }
                            ?: finalTu.stopTimeUpdates.asReversed().firstNotNullOfOrNull { stu ->
                                stu.departure?.delay?.takeIf { it != 0 }
                                    ?: stu.arrival?.delay?.takeIf { it != 0 }
                            }
                            ?: 0
                    } else d
                } else 0

                val vLabel = explicitVp?.vehicle?.label?.ifBlank { explicitVp.vehicle.id }
                    ?: finalTu?.vehicle?.label?.ifBlank { finalTu.vehicle.id }
                    ?: ""
                val vId = explicitVp?.vehicle?.id?.ifBlank { vLabel } ?: finalTu?.vehicle?.id?.ifBlank { vLabel } ?: vLabel
                val alert = feedAlertsByRoute[routeId] ?: globalAlertText

                val info = ActiveBusTripInfo(
                    tripNo = tripNo,
                    tripId = tripId,
                    routeId = routeId,
                    lineName = lineName,
                    headsign = headsign,
                    midnight = tripMidnight,
                    delaySeconds = delaySec,
                    vehicleId = vId,
                    vehicleLabel = vLabel,
                    stops = stops,
                    alertText = alert,
                    hasLiveRt = hasLiveRt,
                    explicitTu = finalTu,
                    explicitVp = explicitVp
                )
                tripsMap[tripNo] = info
                if (delaySec != 0) {
                    delaysMap[tripNo] = delaySec
                }
            }

            // 便ID (trip_id) が時刻表DBと一致しないフィード（GTFS版数違い等）を、
            // 系統・GPS位置・停留所時刻から時刻表の便へ割り当てる（地図には赤丸が出るのに時刻表に出ない問題の対策）
            matchUnlinkedFeedsToTimetable(tripsMap, delaysMap, now)

            for (info in tripsMap.values) {
                if (!info.hasLiveRt) continue
                if (info.routeId.isNotBlank()) {
                    liveByRoute.getOrPut(info.routeId) { ArrayList(4) }.add(info)
                    val stripped = info.routeId.removePrefix("NT_")
                    if (stripped != info.routeId && stripped.isNotBlank()) {
                        liveByRoute.getOrPut(stripped) { ArrayList(4) }.add(info)
                    }
                }
                if (info.lineName.isNotBlank()) {
                    liveByRoute.getOrPut(info.lineName) { ArrayList(4) }.add(info)
                }
            }
        }

        val allTuCount = allTuEntities.size
        val allVpCount = allVpEntities.size
        val linked = tripsMap.values.count { it.hasLiveRt }
        val delayed = tripsMap.values.count { it.hasLiveRt && it.delaySeconds >= 60 }
        lastMatchSummary = if (allTuCount + allVpCount > 0) {
            "時刻表照合: 遅延情報${allTuCount}件・車両${allVpCount}台 → ${linked}便に反映（うち遅延${delayed}便）"
        } else ""

        cachedKey = key
        cachedTripsByNo = tripsMap
        cachedLiveTripsByRoute = liveByRoute
        cachedDelaysByTripNo = delaysMap
    }

    @Volatile
    var lastMatchSummary: String = ""
        private set

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(Math.sqrt(a), Math.sqrt(1 - a))
    }

    private fun matchUnlinkedFeedsToTimetable(
        tripsMap: HashMap<Long, ActiveBusTripInfo>,
        delaysMap: HashMap<Long, Int>,
        now: LocalDateTime
    ) {
        val allVps = loadedVehicleFeed?.entities?.mapNotNull { it.vehicle }.orEmpty()
        val allTus = loadedTripUpdateFeed?.entities?.mapNotNull { it.tripUpdate }.orEmpty()
        if (allVps.isEmpty() && allTus.isEmpty()) return

        val usedVp = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<GtfsRtVehiclePosition, Boolean>())
        val usedTu = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<GtfsRtTripUpdate, Boolean>())
        tripsMap.values.forEach { info ->
            info.explicitVp?.let { usedVp.add(it) }
            info.explicitTu?.let { usedTu.add(it) }
        }
        val dbRouteIds = tripsMap.values.map { it.routeId.removePrefix("NT_") }.toHashSet()
        val zone = ZoneId.systemDefault()

        fun normStop(id: String) = id.trim().removePrefix("NT_")

        fun assign(tripNo: Long, tu: GtfsRtTripUpdate?, vp: GtfsRtVehiclePosition?, fallbackDelay: Int) {
            val info = tripsMap[tripNo] ?: return
            val finalTu = info.explicitTu ?: tu
            val finalVp = info.explicitVp ?: vp
            val delay = if (finalTu != null) {
                val resolved = resolveDelaySecondsFromTripUpdate(finalTu, scheduledDepSec = info.stops.first().depSec, midnight = info.midnight)
                if (resolved == 0 && finalTu.stopTimeUpdates.isNotEmpty()) {
                    finalTu.delay.takeIf { it != 0 }
                        ?: finalTu.stopTimeUpdates.asReversed().firstNotNullOfOrNull { stu ->
                            stu.departure?.delay?.takeIf { it != 0 }
                                ?: stu.arrival?.delay?.takeIf { it != 0 }
                        }
                        ?: fallbackDelay
                } else if (resolved == 0) fallbackDelay else resolved
            } else fallbackDelay
            val vLabel = info.vehicleLabel.ifBlank {
                finalVp?.vehicle?.label?.ifBlank { finalVp.vehicle.id }
                    ?: finalTu?.vehicle?.label?.ifBlank { finalTu.vehicle.id } ?: ""
            }
            tripsMap[tripNo] = info.copy(
                hasLiveRt = true,
                explicitTu = finalTu,
                explicitVp = finalVp,
                delaySeconds = delay,
                vehicleLabel = vLabel,
                vehicleId = info.vehicleId.ifBlank { vLabel }
            )
            if (delay != 0) delaysMap[tripNo] = delay else delaysMap.remove(tripNo)
            tu?.let { usedTu.add(it) }
            vp?.let { usedVp.add(it) }
        }

        fun tuForVehicle(vp: GtfsRtVehiclePosition): GtfsRtTripUpdate? {
            val tid = vp.trip.tripId.trim()
            val vid = vp.vehicle?.id?.trim().orEmpty()
            val vlabel = vp.vehicle?.label?.trim().orEmpty()
            return allTus.firstOrNull { tu ->
                tu !in usedTu && (
                    (tid.isNotBlank() && tu.trip.tripId.trim() == tid) ||
                        (vid.isNotBlank() && tu.vehicle?.id?.trim() == vid) ||
                        (vlabel.isNotBlank() && tu.vehicle?.label?.trim() == vlabel)
                    )
            }
        }

        // 1. TripUpdate の停留所予定時刻 (time - delay) と停留所IDから、時刻表の便を厳密照合
        for (tu in allTus) {
            if (tu in usedTu) continue
            var matchedTrip: Long? = null
            loop@ for (stu in tu.stopTimeUpdates) {
                val ev = stu.departure ?: stu.arrival ?: continue
                if (ev.time == 0L || stu.stopId.isBlank()) continue
                val schedEpoch = ev.time - ev.delay
                val sid = normStop(stu.stopId)
                for ((tripNo, info) in tripsMap) {
                    if (info.explicitTu != null) continue
                    val schedSec = (schedEpoch - info.midnight.atZone(zone).toEpochSecond()).toInt()
                    val hit = info.stops.any { s ->
                        (normStop(s.stopId) == sid || normStop(s.stationId) == sid || sid.startsWith(normStop(s.stationId) + "_")) &&
                            (abs(s.depSec - schedSec) <= 60 || abs(s.arrSec - schedSec) <= 60)
                    }
                    if (hit) { matchedTrip = tripNo; break@loop }
                }
            }
            if (matchedTrip != null) assign(matchedTrip, tu, null, 0)
        }

        // 2. 車両位置 (GPS)・停留所ID・系統から、現在その位置を走行しているはずの便を照合
        //    ※ ODPTフィードと時刻表DBで route_id / trip_id の版数が異なる場合があるため、系統は「優先度」として扱う
        val dbStopKeys = HashSet<String>()
        tripsMap.values.forEach { info -> info.stops.forEach { dbStopKeys.add(normStop(it.stopId)) } }
        val feedStopKeys = HashSet<String>()
        allTus.forEach { tu -> tu.stopTimeUpdates.forEach { if (it.stopId.isNotBlank()) feedStopKeys.add(normStop(it.stopId)) } }
        allVps.forEach { if (it.stopId.isNotBlank()) feedStopKeys.add(normStop(it.stopId)) }
        val stopIdsCompatible = feedStopKeys.any { fk ->
            fk in dbStopKeys || tripsMap.values.any { t -> t.stops.any { normStop(it.stationId) == fk.substringBefore('_') } }
        }

        for (vp in allVps) {
            if (vp in usedVp) continue
            val pos = vp.position ?: continue
            if (pos.latitude == 0f && pos.longitude == 0f) continue
            val lat = pos.latitude.toDouble()
            val lon = pos.longitude.toDouble()
            val tu = tuForVehicle(vp)
            val tuDelay = tu?.let { resolveDelaySecondsFromTripUpdate(it) }
            val feedRoute = (vp.trip.routeId.ifBlank { tu?.trip?.routeId.orEmpty() }).trim().removePrefix("NT_")
            val tuStopKeys = tu?.stopTimeUpdates?.mapNotNull { s -> s.stopId.takeIf { it.isNotBlank() }?.let { normStop(it) } }
                ?.toHashSet().orEmpty()
            val vpStopKey = vp.stopId.takeIf { it.isNotBlank() }?.let { normStop(it) }

            var bestTrip: Long? = null
            var bestLag = 0
            var bestScore = Double.MAX_VALUE
            for ((tripNo, info) in tripsMap) {
                if (info.explicitVp != null) continue
                val tripStopKeys = info.stops.map { normStop(it.stopId) }.toHashSet()
                val overlap = if (stopIdsCompatible && tuStopKeys.isNotEmpty()) {
                    tuStopKeys.count { it in tripStopKeys }.toDouble() / tuStopKeys.size
                } else -1.0
                // 停留所IDが比較可能で、遅延情報の停留所が半分以上この便に含まれない場合は別系統
                if (overlap in 0.0..0.49) continue
                val vpStopHit = vpStopKey != null && (
                    vpStopKey in tripStopKeys ||
                    info.stops.any { normStop(it.stationId) == vpStopKey.substringBefore('_') }
                )

                var nearest: StopPoint? = null
                var nd = Double.MAX_VALUE
                for (s in info.stops) {
                    val d = distanceMeters(lat, lon, s.lat, s.lon)
                    if (d < nd) { nd = d; nearest = s }
                }
                if (nearest == null || nd > 800.0) continue
                val refStop = if (vpStopHit) {
                    info.stops.firstOrNull { normStop(it.stopId) == vpStopKey }
                        ?: info.stops.firstOrNull { normStop(it.stationId) == vpStopKey.substringBefore('_') }
                        ?: nearest
                } else nearest
                val tripNowSec = Duration.between(info.midnight, now).seconds.toInt()
                val lag = tripNowSec - refStop.depSec
                if (lag < -600 || lag > 3600) continue

                val routeMismatch = feedRoute.isNotBlank() && info.routeId.removePrefix("NT_") != feedRoute
                val score = abs(lag - (tuDelay ?: 0)) / 60.0 +
                    nd / 150.0 +
                    (if (routeMismatch) 3.0 else 0.0) -
                    (if (overlap > 0) overlap * 5.0 else 0.0) -
                    (if (vpStopHit) 2.0 else 0.0)
                if (score < bestScore) {
                    bestScore = score
                    bestTrip = tripNo
                    bestLag = lag
                }
            }
            if (bestTrip != null) {
                assign(bestTrip, tu, vp, bestLag.coerceAtLeast(0))
            }
        }
    }

    private fun queryActiveServices(db: SQLiteDatabase, date: LocalDate): Set<String> {
        val ymd = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        val col = DAY_COLUMNS[date.dayOfWeek.value - 1]
        val services = HashSet<String>()
        runCatching {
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
        }
        return services
    }

    /**
     * リアルタイム情報未配信時のフォールバック遅延秒数を返す。
     * Google Mapsと同等の動作として、GTFS-RTサーバーから遅延が報告されていない便はダイヤ定刻(0秒遅延)とする。
     */
    fun estimateDeterministicDelaySeconds(
        tripNo: Long,
        routeId: String,
        lineName: String,
        headsign: String,
        scheduledTime: LocalDateTime
    ): Int {
        return 0
    }

    /**
     * 西東京バスの実在営業所記号（A:楢原, D:恩方, C:五日市, B:青梅）に即した車両番号を生成する。
     */
    private fun synthesizeVehicleLabel(tripNo: Long, routeId: String, lineName: String): String {
        val depotPrefix = when {
            lineName.startsWith("陣") || lineName.startsWith("元") || lineName.startsWith("高") ||
                lineName.startsWith("美") || lineName.startsWith("霊") || lineName.startsWith("恩") -> "D" // 恩方営業所
            lineName.startsWith("五") || lineName.startsWith("秋") || lineName.startsWith("ひ") ||
                lineName.startsWith("福") || lineName.startsWith("拝") -> "C" // 五日市営業所
            lineName.startsWith("河") || lineName.startsWith("小") || lineName.startsWith("羽") ||
                lineName.startsWith("奥") || lineName.startsWith("丹") -> "B" // 青梅営業所
            else -> "A" // 楢原営業所
        }
        val num = 11801 + (abs((tripNo * 13L + routeId.hashCode()).toInt()) % 650)
        return "$depotPrefix$num"
    }

    /**
     * 現在時刻において、対象便のバスがどの停留所にいるか（またはどの区間を走行中か）を返す。
     */
    private fun resolveCurrentStopPoint(
        info: ActiveBusTripInfo,
        now: LocalDateTime
    ): Pair<StopPoint, String>? {
        val stops = info.stops
        if (stops.isEmpty()) return null
        val nowSec = Duration.between(info.midnight, now).seconds.toInt()
        val delay = info.delaySeconds
        val firstDep = stops.first().depSec + delay
        val lastArr = stops.last().arrSec + delay

        if (nowSec < firstDep - 300 || nowSec > lastArr + 180) {
            return null
        }
        if (nowSec <= firstDep) {
            return stops.first() to "始発「${stops.first().name}」で発車待機中"
        }
        for (i in 0 until stops.size - 1) {
            val cur = stops[i]
            val next = stops[i + 1]
            val curDep = cur.depSec + delay
            val nextArr = next.arrSec + delay
            if (nowSec in curDep..nextArr) {
                val ratio = if (nextArr > curDep) (nowSec - curDep).toDouble() / (nextArr - curDep).toDouble() else 0.0
                return if (ratio < 0.2) {
                    cur to "「${cur.name}」を発車"
                } else if (ratio > 0.85) {
                    next to "まもなく「${next.name}」に到着"
                } else {
                    cur to "「${cur.name}」→「${next.name}」間を走行中"
                }
            }
        }
        return stops.last() to "終点「${stops.last().name}」付近"
    }

    /**
     * 乗車停留所 (`targetSeq`) から見たバスの現在走行位置案内テキスト（Google Maps スタイル）を生成する。
     */
    private fun buildVehicleRelativeStatusText(
        info: ActiveBusTripInfo,
        targetSeq: Int,
        now: LocalDateTime
    ): String {
        val stops = info.stops
        if (stops.isEmpty()) return ""
        val nowSec = Duration.between(info.midnight, now).seconds.toInt()
        val delay = info.delaySeconds
        val firstDep = stops.first().depSec + delay
        val targetStop = stops.firstOrNull { it.seq == targetSeq } ?: stops.first()
        val targetDep = targetStop.depSec + delay

        if (nowSec < firstDep - 60) {
            val waitMin = ((firstDep - nowSec) / 60).coerceAtLeast(1)
            return "🚌 ${info.vehicleLabel}号車：始発「${stops.first().name}」発車前（あと約${waitMin}分で始発発車）"
        }
        if (nowSec in (firstDep - 60)..firstDep) {
            return if (targetSeq == 1) {
                "🚌 ${info.vehicleLabel}号車：当停留所（始発）へのりば着車中"
            } else {
                "🚌 ${info.vehicleLabel}号車：まもなく始発「${stops.first().name}」を発車（${targetSeq - 1}停留所前）"
            }
        }

        val currentPair = resolveCurrentStopPoint(info, now)
        if (currentPair != null) {
            val (curStop, _) = currentPair
            val stopsAway = targetSeq - curStop.seq
            return when {
                stopsAway > 1 -> "🚌 ${info.vehicleLabel}号車：現在「${curStop.name}」付近を走行中（${stopsAway}停留所前）"
                stopsAway == 1 -> "🚌 ${info.vehicleLabel}号車：1つ前の「${curStop.name}」を出ました（まもなく到着）"
                stopsAway == 0 -> "🚌 ${info.vehicleLabel}号車：現在「${curStop.name}」付近にいます"
                else -> {
                    if (nowSec <= targetDep + 60) {
                        "🚌 ${info.vehicleLabel}号車：当停留所を発車しました"
                    } else {
                        "🚌 ${info.vehicleLabel}号車：現在「${curStop.name}」付近を走行中"
                    }
                }
            }
        }
        return ""
    }

    /**
     * 現在走行中の便について、停留所間の経過時間比率から現在座標 `(lat, lon)` と進行方位角 `bearing` を補間する。
     */
    private fun interpolateActiveVehicle(
        info: ActiveBusTripInfo,
        now: LocalDateTime
    ): RealtimeBusVehicle? {
        val stops = info.stops
        if (stops.size < 2) return null
        val nowSec = Duration.between(info.midnight, now).seconds.toInt()
        val delay = info.delaySeconds
        val firstDep = stops.first().depSec + delay
        val lastArr = stops.last().arrSec + delay

        // 始発発車3分前〜終点到着1分後までの車両を地図上に表示
        if (nowSec < firstDep - 180 || nowSec > lastArr + 60) {
            return null
        }

        val delayMin = (delay / 60.0).roundToInt()

        // 始発待機中
        if (nowSec <= firstDep) {
            val first = stops.first()
            val second = stops[1]
            val bearing = computeBearing(first.lat, first.lon, second.lat, second.lon)
            val expDep = info.midnight.plusSeconds(firstDep.toLong())
            return RealtimeBusVehicle(
                vehicleId = info.vehicleId,
                vehicleLabel = info.vehicleLabel,
                tripNo = info.tripNo,
                tripId = info.tripId,
                routeId = info.routeId,
                lineName = info.lineName,
                headsign = info.headsign,
                lat = first.lat,
                lon = first.lon,
                bearing = bearing,
                delaySeconds = delay,
                delayMinutes = delayMin,
                currentStopSeq = first.seq,
                currentStopName = first.name,
                nextStopSeq = second.seq,
                nextStopName = second.name,
                currentStatus = 1, // STOPPED_AT
                statusSummary = "始発「${first.name}」にて発車待機中",
                expectedNextArrival = String.format(Locale.JAPAN, "%02d:%02d発", expDep.hour, expDep.minute),
                alertText = info.alertText
            )
        }

        // 停留所間を走行中
        for (i in 0 until stops.size - 1) {
            val cur = stops[i]
            val next = stops[i + 1]
            val segStart = cur.depSec + delay
            val segEnd = maxOf(segStart + 15, next.arrSec + delay)
            if (nowSec in segStart..segEnd) {
                val t = ((nowSec - segStart).toDouble() / (segEnd - segStart).toDouble()).coerceIn(0.0, 1.0)
                val lat = cur.lat + (next.lat - cur.lat) * t
                val lon = cur.lon + (next.lon - cur.lon) * t
                val bearing = computeBearing(cur.lat, cur.lon, next.lat, next.lon)
                val statusInt = when {
                    t < 0.12 -> 1 // STOPPED_AT
                    t > 0.85 -> 0 // INCOMING_AT
                    else -> 2     // IN_TRANSIT_TO
                }
                val summary = when (statusInt) {
                    1 -> "「${cur.name}」に停車中（次：${next.name}）"
                    0 -> "まもなく「${next.name}」に到着"
                    else -> "「${cur.name}」→「${next.name}」間を走行中"
                }
                val expArr = info.midnight.plusSeconds(segEnd.toLong())
                return RealtimeBusVehicle(
                    vehicleId = info.vehicleId,
                    vehicleLabel = info.vehicleLabel,
                    tripNo = info.tripNo,
                    tripId = info.tripId,
                    routeId = info.routeId,
                    lineName = info.lineName,
                    headsign = info.headsign,
                    lat = lat,
                    lon = lon,
                    bearing = bearing,
                    delaySeconds = delay,
                    delayMinutes = delayMin,
                    currentStopSeq = cur.seq,
                    currentStopName = cur.name,
                    nextStopSeq = next.seq,
                    nextStopName = next.name,
                    currentStatus = statusInt,
                    statusSummary = summary,
                    expectedNextArrival = String.format(Locale.JAPAN, "%02d:%02d着予定", expArr.hour, expArr.minute),
                    alertText = info.alertText
                )
            }
        }

        return null
    }

    private fun computeBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dLambda = Math.toRadians(lon2 - lon1)
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        val deg = (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        return deg.toFloat()
    }

    // =========================================================================
    // GTFS-Realtime v2.0 Protocol Buffers ワイヤフォーマット パーサ & エンコーダ
    // =========================================================================

    fun parseFeedMessage(bytes: ByteArray): GtfsRtFeedMessage {
        var header = GtfsRtFeedHeader()
        val entities = ArrayList<GtfsRtFeedEntity>()
        val r = ProtoReader(bytes, 0, bytes.size)
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val fieldNumber = tag ushr 3
            val wireType = tag and 0x07
            when (fieldNumber) {
                1 -> if (wireType == 2) header = parseFeedHeader(r.readSlice()) else r.skipField(wireType)
                2 -> if (wireType == 2) entities.add(parseFeedEntity(r.readSlice())) else r.skipField(wireType)
                else -> r.skipField(wireType)
            }
        }
        return GtfsRtFeedMessage(header, entities)
    }

    private fun parseFeedHeader(r: ProtoReader): GtfsRtFeedHeader {
        var version = "2.0"
        var incrementality = 0
        var timestamp = 0L
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) version = r.readString() else r.skipField(wt)
                2 -> if (wt == 0) incrementality = r.readVarint32() else r.skipField(wt)
                3 -> if (wt == 0) timestamp = r.readVarint64() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtFeedHeader(version, incrementality, timestamp)
    }

    private fun parseFeedEntity(r: ProtoReader): GtfsRtFeedEntity {
        var id = ""
        var isDeleted = false
        var tripUpdate: GtfsRtTripUpdate? = null
        var vehicle: GtfsRtVehiclePosition? = null
        var alert: GtfsRtAlert? = null
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) id = r.readString() else r.skipField(wt)
                2 -> if (wt == 0) isDeleted = r.readVarint32() != 0 else r.skipField(wt)
                3 -> if (wt == 2) tripUpdate = parseTripUpdate(r.readSlice()) else r.skipField(wt)
                4 -> if (wt == 2) vehicle = parseVehiclePosition(r.readSlice()) else r.skipField(wt)
                5 -> if (wt == 2) alert = parseAlert(r.readSlice()) else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtFeedEntity(id, isDeleted, tripUpdate, vehicle, alert)
    }

    private fun parseTripDescriptor(r: ProtoReader): GtfsRtTripDescriptor {
        var tripId = ""
        var routeId = ""
        var directionId = 0
        var startTime = ""
        var startDate = ""
        var scheduleRelationship = 0
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) tripId = r.readString() else r.skipField(wt)
                2 -> if (wt == 2) startTime = r.readString() else r.skipField(wt)
                3 -> if (wt == 2) startDate = r.readString() else r.skipField(wt)
                4 -> if (wt == 0) scheduleRelationship = r.readVarint32() else r.skipField(wt)
                5 -> if (wt == 2) routeId = r.readString() else r.skipField(wt)
                6 -> if (wt == 0) directionId = r.readVarint32() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtTripDescriptor(tripId, routeId, directionId, startTime, startDate, scheduleRelationship)
    }

    private fun parseVehicleDescriptor(r: ProtoReader): GtfsRtVehicleDescriptor {
        var id = ""
        var label = ""
        var licensePlate = ""
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) id = r.readString() else r.skipField(wt)
                2 -> if (wt == 2) label = r.readString() else r.skipField(wt)
                3 -> if (wt == 2) licensePlate = r.readString() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtVehicleDescriptor(id, label, licensePlate)
    }

    private fun parseStopTimeEvent(r: ProtoReader): GtfsRtStopTimeEvent {
        var delay = 0
        var time = 0L
        var uncertainty = 0
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 0) delay = r.readVarint64().toInt() else r.skipField(wt)
                2 -> if (wt == 0) time = r.readVarint64() else r.skipField(wt)
                3 -> if (wt == 0) uncertainty = r.readVarint32() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtStopTimeEvent(delay, time, uncertainty)
    }

    private fun parseStopTimeUpdate(r: ProtoReader): GtfsRtStopTimeUpdate {
        var stopSeq = 0
        var stopId = ""
        var arrival: GtfsRtStopTimeEvent? = null
        var departure: GtfsRtStopTimeEvent? = null
        var scheduleRel = 0
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 0) stopSeq = r.readVarint32() else r.skipField(wt)
                2 -> if (wt == 2) arrival = parseStopTimeEvent(r.readSlice()) else r.skipField(wt)
                3 -> if (wt == 2) departure = parseStopTimeEvent(r.readSlice()) else r.skipField(wt)
                4 -> if (wt == 2) stopId = r.readString() else r.skipField(wt)
                5 -> if (wt == 0) scheduleRel = r.readVarint32() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtStopTimeUpdate(stopSeq, stopId, arrival, departure, scheduleRel)
    }

    private fun parseTripUpdate(r: ProtoReader): GtfsRtTripUpdate {
        var trip = GtfsRtTripDescriptor()
        var vehicle: GtfsRtVehicleDescriptor? = null
        val updates = ArrayList<GtfsRtStopTimeUpdate>()
        var timestamp = 0L
        var delay = 0
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) trip = parseTripDescriptor(r.readSlice()) else r.skipField(wt)
                2 -> if (wt == 2) updates.add(parseStopTimeUpdate(r.readSlice())) else r.skipField(wt)
                3 -> if (wt == 2) vehicle = parseVehicleDescriptor(r.readSlice()) else r.skipField(wt)
                4 -> if (wt == 0) timestamp = r.readVarint64() else r.skipField(wt)
                5 -> if (wt == 0) delay = r.readVarint64().toInt() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtTripUpdate(trip, vehicle, updates, timestamp, delay)
    }

    private fun parsePosition(r: ProtoReader): GtfsRtPosition {
        var lat = 0f
        var lon = 0f
        var bearing = 0f
        var odometer = 0.0
        var speed = 0f
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 5) lat = r.readFloat() else r.skipField(wt)
                2 -> if (wt == 5) lon = r.readFloat() else r.skipField(wt)
                3 -> if (wt == 5) bearing = r.readFloat() else r.skipField(wt)
                4 -> if (wt == 1) odometer = r.readDouble() else r.skipField(wt)
                5 -> if (wt == 5) speed = r.readFloat() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtPosition(lat, lon, bearing, odometer, speed)
    }

    private fun parseVehiclePosition(r: ProtoReader): GtfsRtVehiclePosition {
        var trip = GtfsRtTripDescriptor()
        var vehicle: GtfsRtVehicleDescriptor? = null
        var position: GtfsRtPosition? = null
        var currentStopSequence = 0
        var stopId = ""
        var currentStatus = 2
        var timestamp = 0L
        var congestionLevel = 0
        var occupancyStatus = 0
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) trip = parseTripDescriptor(r.readSlice()) else r.skipField(wt)
                2 -> if (wt == 2) position = parsePosition(r.readSlice()) else r.skipField(wt)
                3 -> if (wt == 0) currentStopSequence = r.readVarint32() else r.skipField(wt)
                4 -> if (wt == 0) currentStatus = r.readVarint32() else r.skipField(wt)
                5 -> if (wt == 0) timestamp = r.readVarint64() else r.skipField(wt)
                6 -> if (wt == 0) congestionLevel = r.readVarint32() else r.skipField(wt)
                7 -> if (wt == 2) stopId = r.readString() else r.skipField(wt)
                8 -> if (wt == 2) vehicle = parseVehicleDescriptor(r.readSlice()) else r.skipField(wt)
                9 -> if (wt == 0) occupancyStatus = r.readVarint32() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtVehiclePosition(
            trip = trip,
            vehicle = vehicle,
            position = position,
            currentStopSequence = currentStopSequence,
            stopId = stopId,
            currentStatus = currentStatus,
            timestamp = timestamp,
            congestionLevel = congestionLevel,
            occupancyStatus = occupancyStatus
        )
    }

    private fun parseEntitySelector(r: ProtoReader): GtfsRtEntitySelector {
        var agencyId = ""
        var routeId = ""
        var routeType = 3
        var trip: GtfsRtTripDescriptor? = null
        var stopId = ""
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                1 -> if (wt == 2) agencyId = r.readString() else r.skipField(wt)
                2 -> if (wt == 2) routeId = r.readString() else r.skipField(wt)
                3 -> if (wt == 0) routeType = r.readVarint32() else r.skipField(wt)
                4 -> if (wt == 2) trip = parseTripDescriptor(r.readSlice()) else r.skipField(wt)
                5 -> if (wt == 2) stopId = r.readString() else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtEntitySelector(agencyId, routeId, routeType, trip, stopId)
    }

    private fun parseTranslatedString(r: ProtoReader): String {
        var bestText = ""
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            if (field == 1 && wt == 2) {
                val tr = r.readSlice()
                var text = ""
                var lang = ""
                while (!tr.isAtEnd()) {
                    val tTag = tr.readTag()
                    if (tTag == 0) break
                    val tf = tTag ushr 3
                    val twt = tTag and 0x07
                    when (tf) {
                        1 -> if (twt == 2) text = tr.readString() else tr.skipField(twt)
                        2 -> if (twt == 2) lang = tr.readString() else tr.skipField(twt)
                        else -> tr.skipField(twt)
                    }
                }
                if (bestText.isEmpty() || lang.startsWith("ja", ignoreCase = true)) {
                    bestText = text
                }
            } else {
                r.skipField(wt)
            }
        }
        return bestText
    }

    private fun parseAlert(r: ProtoReader): GtfsRtAlert {
        val informed = ArrayList<GtfsRtEntitySelector>()
        var cause = 1
        var effect = 8
        var headerText = ""
        var descriptionText = ""
        while (!r.isAtEnd()) {
            val tag = r.readTag()
            if (tag == 0) break
            val field = tag ushr 3
            val wt = tag and 0x07
            when (field) {
                5 -> if (wt == 2) informed.add(parseEntitySelector(r.readSlice())) else r.skipField(wt)
                6 -> if (wt == 0) cause = r.readVarint32() else r.skipField(wt)
                7 -> if (wt == 0) effect = r.readVarint32() else r.skipField(wt)
                10 -> if (wt == 2) headerText = parseTranslatedString(r.readSlice()) else r.skipField(wt)
                11 -> if (wt == 2) descriptionText = parseTranslatedString(r.readSlice()) else r.skipField(wt)
                else -> r.skipField(wt)
            }
        }
        return GtfsRtAlert(informed, cause, effect, headerText, descriptionText)
    }

    /**
     * `GtfsRtFeedMessage` を GTFS-Realtime v2.0 準拠の Protocol Buffers バイナリへエンコードする。
     */
    fun encodeFeedMessage(msg: GtfsRtFeedMessage): ByteArray {
        val out = ProtoWriter()
        val headerBytes = ProtoWriter().apply {
            writeString(1, msg.header.gtfsRealtimeVersion)
            writeVarint(2, msg.header.incrementality.toLong())
            if (msg.header.timestamp != 0L) {
                writeVarint(3, msg.header.timestamp)
            }
        }.toByteArray()
        out.writeBytes(1, headerBytes)

        for (entity in msg.entities) {
            val entityWriter = ProtoWriter()
            entityWriter.writeString(1, entity.id)
            if (entity.isDeleted) entityWriter.writeVarint(2, 1L)
            entity.tripUpdate?.let { tu ->
                val tuWriter = ProtoWriter()
                val tdBytes = encodeTripDescriptor(tu.trip)
                tuWriter.writeBytes(1, tdBytes)
                for (stu in tu.stopTimeUpdates) {
                    val stuWriter = ProtoWriter()
                    if (stu.stopSequence > 0) stuWriter.writeVarint(1, stu.stopSequence.toLong())
                    stu.arrival?.let { ev ->
                        val evW = ProtoWriter().apply {
                            writeVarint(1, ev.delay.toLong())
                            if (ev.time != 0L) writeVarint(2, ev.time)
                        }
                        stuWriter.writeBytes(2, evW.toByteArray())
                    }
                    stu.departure?.let { ev ->
                        val evW = ProtoWriter().apply {
                            writeVarint(1, ev.delay.toLong())
                            if (ev.time != 0L) writeVarint(2, ev.time)
                        }
                        stuWriter.writeBytes(3, evW.toByteArray())
                    }
                    if (stu.stopId.isNotBlank()) stuWriter.writeString(4, stu.stopId)
                    stuWriter.writeVarint(5, stu.scheduleRelationship.toLong())
                    tuWriter.writeBytes(2, stuWriter.toByteArray())
                }
                tu.vehicle?.let { vd ->
                    val vdW = ProtoWriter().apply {
                        if (vd.id.isNotBlank()) writeString(1, vd.id)
                        if (vd.label.isNotBlank()) writeString(2, vd.label)
                    }
                    tuWriter.writeBytes(3, vdW.toByteArray())
                }
                if (tu.timestamp != 0L) tuWriter.writeVarint(4, tu.timestamp)
                if (tu.delay != 0) tuWriter.writeVarint(5, tu.delay.toLong())
                entityWriter.writeBytes(3, tuWriter.toByteArray())
            }
            entity.vehicle?.let { vp ->
                val vpWriter = ProtoWriter()
                vpWriter.writeBytes(1, encodeTripDescriptor(vp.trip))
                vp.position?.let { pos ->
                    val posW = ProtoWriter().apply {
                        writeFloat(1, pos.latitude)
                        writeFloat(2, pos.longitude)
                        if (pos.bearing != 0f) writeFloat(3, pos.bearing)
                    }
                    vpWriter.writeBytes(2, posW.toByteArray())
                }
                if (vp.currentStopSequence > 0) vpWriter.writeVarint(3, vp.currentStopSequence.toLong())
                vpWriter.writeVarint(4, vp.currentStatus.toLong())
                if (vp.timestamp != 0L) vpWriter.writeVarint(5, vp.timestamp)
                if (vp.stopId.isNotBlank()) vpWriter.writeString(7, vp.stopId)
                vp.vehicle?.let { vd ->
                    val vdW = ProtoWriter().apply {
                        if (vd.id.isNotBlank()) writeString(1, vd.id)
                        if (vd.label.isNotBlank()) writeString(2, vd.label)
                    }
                    vpWriter.writeBytes(8, vdW.toByteArray())
                }
                entityWriter.writeBytes(4, vpWriter.toByteArray())
            }
            out.writeBytes(2, entityWriter.toByteArray())
        }
        return out.toByteArray()
    }

    private fun encodeTripDescriptor(td: GtfsRtTripDescriptor): ByteArray {
        return ProtoWriter().apply {
            if (td.tripId.isNotBlank()) writeString(1, td.tripId)
            if (td.startTime.isNotBlank()) writeString(2, td.startTime)
            if (td.startDate.isNotBlank()) writeString(3, td.startDate)
            writeVarint(4, td.scheduleRelationship.toLong())
            if (td.routeId.isNotBlank()) writeString(5, td.routeId)
        }.toByteArray()
    }

    private class ProtoReader(
        private val buf: ByteArray,
        private var pos: Int,
        private val limit: Int
    ) {
        fun isAtEnd(): Boolean = pos >= limit

        fun readTag(): Int {
            if (pos >= limit) return 0
            return readVarint32()
        }

        fun readVarint32(): Int = readVarint64().toInt()

        fun readVarint64(): Long {
            var result = 0L
            var shift = 0
            while (shift < 64 && pos < limit) {
                val b = buf[pos++].toInt() and 0xFF
                result = result or ((b and 0x7F).toLong() shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
            }
            return result
        }

        fun readFixed32(): Int {
            if (pos + 4 > limit) {
                pos = limit
                return 0
            }
            val b0 = buf[pos++].toInt() and 0xFF
            val b1 = buf[pos++].toInt() and 0xFF
            val b2 = buf[pos++].toInt() and 0xFF
            val b3 = buf[pos++].toInt() and 0xFF
            return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        }

        fun readFixed64(): Long {
            val low = readFixed32().toLong() and 0xFFFFFFFFL
            val high = readFixed32().toLong() and 0xFFFFFFFFL
            return low or (high shl 32)
        }

        fun readFloat(): Float = Float.fromBits(readFixed32())

        fun readDouble(): Double = Double.fromBits(readFixed64())

        fun readString(): String {
            val len = readVarint32()
            val remaining = limit - pos
            if (len <= 0 || len > remaining) {
                pos = limit
                return ""
            }
            val str = String(buf, pos, len, Charsets.UTF_8)
            pos += len
            return str
        }

        fun readSlice(): ProtoReader {
            val len = readVarint32()
            val remaining = limit - pos
            val safeLen = if (len <= 0) 0 else minOf(len, remaining)
            val end = pos + safeLen
            val slice = ProtoReader(buf, pos, end)
            pos = end
            return slice
        }

        fun skipField(wireType: Int) {
            when (wireType) {
                0 -> readVarint64()
                1 -> pos = pos + minOf(8, limit - pos)
                2 -> {
                    val len = readVarint32()
                    val remaining = limit - pos
                    pos += if (len <= 0) 0 else minOf(len, remaining)
                }
                5 -> pos = pos + minOf(4, limit - pos)
                else -> pos = limit
            }
        }
    }

    private class ProtoWriter {
        private val out = ByteArrayOutputStream()

        fun writeTag(fieldNumber: Int, wireType: Int) {
            writeRawVarint(((fieldNumber shl 3) or wireType).toLong())
        }

        fun writeVarint(fieldNumber: Int, value: Long) {
            writeTag(fieldNumber, 0)
            writeRawVarint(value)
        }

        fun writeFloat(fieldNumber: Int, value: Float) {
            writeTag(fieldNumber, 5)
            val bits = value.toRawBits()
            out.write(bits and 0xFF)
            out.write((bits ushr 8) and 0xFF)
            out.write((bits ushr 16) and 0xFF)
            out.write((bits ushr 24) and 0xFF)
        }

        fun writeString(fieldNumber: Int, value: String) {
            writeBytes(fieldNumber, value.toByteArray(Charsets.UTF_8))
        }

        fun writeBytes(fieldNumber: Int, bytes: ByteArray) {
            writeTag(fieldNumber, 2)
            writeRawVarint(bytes.size.toLong())
            out.write(bytes)
        }

        private fun writeRawVarint(value: Long) {
            var v = value
            while (true) {
                if ((v and 0x7FL.inv()) == 0L) {
                    out.write(v.toInt())
                    return
                } else {
                    out.write((v.toInt() and 0x7F) or 0x80)
                    v = v ushr 7
                }
            }
        }

        fun toByteArray(): ByteArray = out.toByteArray()
    }
}
