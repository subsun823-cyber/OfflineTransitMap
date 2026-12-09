package com.example.offlinetransitmap

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * JR東日本「どこトレ」(doko-train.jp) リアルタイム列車位置・遅延エンジン（APIキー不要）
 *
 * ODPT チャレンジAPIキー未設定時や、ODPT に在線位置が出にくい首都圏郊外・地方路線
 * （八高線・相模線・青梅線・伊東線・中央本線・鶴見線・南武線支線・房総各線・北関東各線など）の
 * リアルタイム列車位置と便別遅延分数を補完する。
 *
 * 2段階省通信フェッチ:
 * 1. `lines_status.json`（約6.8KB・ETag/304対応）で全対象路線の在線本数・最大遅延を取得
 * 2. 現在列車が走行中（`LINE_STAT_TOTAL > 0`）の路線のみ `{lineId}.json`（各1〜4KB）を取得
 */
object DokoTrainRealtimeManager {

    private const val TAG = "DokoTrainRT"
    private val TOKYO_ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

    internal const val URL_LINES_STATUS = "https://doko-train.jp/json/trainstatus/lines_status.json"
    internal const val URL_LINE_STATUS_PREFIX = "https://doko-train.jp/json/trainstatus/"
    private const val ASSET_STATIONS_JSON = "gtfs_rt/dokotrain_stations.json"

    private const val LIVE_POSITION_MAX_AGE_SECONDS = 600L  // 10分
    private const val LINE_SUMMARY_MAX_AGE_SECONDS = 900L   // 15分
    private const val MIN_FETCH_INTERVAL_MS = 45_000L

    data class DokoStationMeta(
        val stationId: String,
        val name: String,
        val lat: Double,
        val lon: Double
    )

    data class DokoLineDef(
        val dokotrainId: String,
        val lineNameJa: String,
        val centerLat: Double,
        val centerLon: Double,
        val suburbanPriority: Boolean = false
    )

    data class DokoLineOverview(
        val dokotrainId: String,
        val lineNameJa: String,
        val runningTotal: Int,
        val runningUp: Int,
        val runningDown: Int,
        val maxDelayMinutes: Int,
        val updatedEpochSec: Long
    )

    data class DokoLiveTrain(
        val id: String,
        val dokotrainLineId: String,
        val lineNameJa: String,
        val trainNumber: String,
        val trainTypeJa: String,
        val trainName: String,
        val delayMinutes: Int,
        val bound: Int, // 1=上り, 2=下り
        val isRunningBetweenStations: Boolean,
        val curStationId: String,
        val preStationId: String,
        val posStationId: String,
        val endStationId: String,
        val fromStationName: String,
        val toStationName: String,
        val destinationName: String,
        val fromLat: Double?,
        val fromLon: Double?,
        val toLat: Double?,
        val toLon: Double?,
        val updatedEpochSec: Long
    )

    // 首都圏郊外・房総・北関東・甲信接続のどこトレ対象30線区
    val TARGET_LINES: List<DokoLineDef> = listOf(
        // 首都圏郊外・多摩・神奈川・静岡接続（優先度高）
        DokoLineDef("129", "八高線", 35.95, 139.32, suburbanPriority = true),
        DokoLineDef("147", "相模線", 35.46, 139.38, suburbanPriority = true),
        DokoLineDef("145", "青梅線", 35.78, 139.25, suburbanPriority = true),
        DokoLineDef("148", "伊東線", 35.03, 139.09, suburbanPriority = true),
        DokoLineDef("1421", "中央本線", 35.66, 138.80, suburbanPriority = true),
        DokoLineDef("1422", "中央本線（辰野支線）", 35.98, 137.99, suburbanPriority = false),
        DokoLineDef("158", "南武線", 35.51, 139.71, suburbanPriority = true),
        DokoLineDef("1591", "鶴見線", 35.50, 139.71, suburbanPriority = true),
        DokoLineDef("1592", "鶴見線（海芝浦支線）", 35.49, 139.70, suburbanPriority = true),
        DokoLineDef("1593", "鶴見線（大川支線）", 35.50, 139.72, suburbanPriority = true),
        // 房総・千葉エリア
        DokoLineDef("149", "総武本線", 35.66, 140.48),
        DokoLineDef("150", "外房線", 35.33, 140.34),
        DokoLineDef("151", "内房線", 35.24, 139.90),
        DokoLineDef("152", "成田線", 35.84, 140.55),
        DokoLineDef("153", "成田線", 35.78, 140.31),
        DokoLineDef("154", "成田線（我孫子支線）", 35.84, 140.16),
        DokoLineDef("155", "鹿島線", 35.93, 140.59),
        DokoLineDef("156", "東金線", 35.56, 140.36),
        DokoLineDef("157", "久留里線", 35.31, 140.06),
        // 北関東・群馬・栃木・茨城エリア
        DokoLineDef("131", "高崎線", 36.15, 139.32),
        DokoLineDef("130", "両毛線", 36.34, 139.46),
        DokoLineDef("132", "吾妻線", 36.56, 138.80),
        DokoLineDef("1351", "上越線", 36.60, 139.01),
        DokoLineDef("143", "信越本線", 36.33, 138.85),
        DokoLineDef("140", "烏山線", 36.65, 140.08),
        DokoLineDef("141", "日光線", 36.66, 139.75),
        DokoLineDef("202", "水戸線", 36.33, 140.06),
        DokoLineDef("2031", "水郡線", 36.68, 140.38),
        DokoLineDef("2032", "水郡線（常陸太田支線）", 36.52, 140.50),
        DokoLineDef("9041", "常磐線", 36.60, 140.66)
    )

    val TARGET_LINE_BY_ID: Map<String, DokoLineDef> = TARGET_LINES.associateBy { it.dokotrainId }

    val LINE_ID_TO_JA: Map<String, String> = buildMap {
        for (def in TARGET_LINES) put(def.dokotrainId, def.lineNameJa)
        put("142", "中央本線")
        put("904", "常磐線")
        put("9042", "常磐線")
        put("135", "上越線")
        put("203", "水郡線")
        put("159", "鶴見線")
    }

    @Volatile
    private var initialized = false

    @Volatile
    private var lastFetchMs = 0L

    @Volatile
    private var stationMaster: Map<String, DokoStationMeta> = emptyMap()

    @Volatile
    private var lineOverviews: Map<String, DokoLineOverview> = emptyMap()

    @Volatile
    private var linesStatusTimestampEpochSec: Long = 0L

    private val trainsByLineId = ConcurrentHashMap<String, List<DokoLiveTrain>>()

    @Volatile
    private var latestTrainPositionEpochSec: Long = 0L

    @Volatile
    private var allLiveTrainsSnapshot: List<DokoLiveTrain> = emptyList()

    @Volatile
    private var liveTrainsByNumber: Map<String, List<DokoLiveTrain>> = emptyMap()

    @Volatile
    private var liveTrainsByDigits: Map<String, List<DokoLiveTrain>> = emptyMap()

    private val lowBwRotationCursor = AtomicInteger(0)

    private fun cacheDir(context: Context): File = File(context.filesDir, "dokotrain_realtime")

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        initialized = true
        runCatching {
            val json = context.assets.open(ASSET_STATIONS_JSON).bufferedReader(Charsets.UTF_8).use { it.readText() }
            stationMaster = parseStationMasterJson(json)
        }.onFailure {
            Log.w(TAG, "Failed to load $ASSET_STATIONS_JSON: ${it.message}")
        }
        runCatching {
            loadCachedFiles(context)
        }.onFailure {
            Log.w(TAG, "Failed to load dokotrain cache: ${it.message}")
        }
    }

    private fun loadCachedFiles(context: Context) {
        val dir = cacheDir(context)
        if (!dir.isDirectory) return
        val nowEpoch = System.currentTimeMillis() / 1000L
        val overviewFile = File(dir, "lines_status.json")
        if (overviewFile.isFile) {
            val fileEpoch = overviewFile.lastModified() / 1000L
            if (nowEpoch - fileEpoch <= LINE_SUMMARY_MAX_AGE_SECONDS) {
                val parsed = parseLinesStatusJson(overviewFile.readText(Charsets.UTF_8), fileEpoch)
                if (parsed.isNotEmpty()) {
                    lineOverviews = parsed
                    linesStatusTimestampEpochSec = fileEpoch
                }
            }
        }
        var maxPosEpoch = 0L
        for (def in TARGET_LINES) {
            val f = File(dir, "line_${def.dokotrainId}.json")
            if (!f.isFile) continue
            val fileEpoch = f.lastModified() / 1000L
            if (nowEpoch - fileEpoch > LIVE_POSITION_MAX_AGE_SECONDS) continue
            val trains = parseLineTrainStatusJson(def.dokotrainId, f.readText(Charsets.UTF_8), fileEpoch, stationMaster)
            trainsByLineId[def.dokotrainId] = trains
            if (fileEpoch > maxPosEpoch) maxPosEpoch = fileEpoch
        }
        if (maxPosEpoch > 0L) {
            latestTrainPositionEpochSec = maxPosEpoch
            rebuildTrainIndexes()
        }
    }

    private fun rebuildTrainIndexes() {
        val flat = ArrayList<DokoLiveTrain>(128)
        for (list in trainsByLineId.values) {
            flat.addAll(list)
        }
        val byNo = HashMap<String, MutableList<DokoLiveTrain>>(flat.size * 2)
        val byDigits = HashMap<String, MutableList<DokoLiveTrain>>(flat.size * 2)
        for (t in flat) {
            val no = t.trainNumber.uppercase()
            if (no.isNotEmpty()) {
                byNo.getOrPut(no) { ArrayList(2) }.add(t)
                val digits = no.filter { it.isDigit() }.trimStart('0')
                if (digits.isNotEmpty()) {
                    byDigits.getOrPut(digits) { ArrayList(2) }.add(t)
                }
            }
        }
        allLiveTrainsSnapshot = flat
        liveTrainsByNumber = byNo
        liveTrainsByDigits = byDigits
    }

    /**
     * どこトレの運行概要 (`lines_status.json`) および走行中路線の列車位置 (`{lineId}.json`) を取得する。
     */
    fun fetchLiveFeeds(
        context: Context,
        centerLat: Double? = null,
        centerLon: Double? = null,
        forceRefresh: Boolean = false
    ): Boolean {
        ensureInitialized(context)
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh && nowMs - lastFetchMs < MIN_FETCH_INTERVAL_MS && linesStatusTimestampEpochSec > 0L) {
            return true
        }
        if (NetworkStatusHelper.isOffline(context)) return false
        lastFetchMs = nowMs

        val dir = cacheDir(context).apply { mkdirs() }
        val nowEpoch = nowMs / 1000L

        // 1. lines_status.json（約6.8KB）で全対象路線の在線本数・最大遅延を取得
        val overviewFile = File(dir, "lines_status.json")
        val overviewJson = when (
            val res = LowBandwidthHttpHelper.fetchBytes(
                context = context,
                url = URL_LINES_STATUS,
                cacheKey = if (forceRefresh) null else "dokotrain_lines_status"
            )
        ) {
            is LowBandwidthHttpHelper.FetchResult.Success -> {
                if (res.bytes.size > 20) {
                    runCatching { overviewFile.writeBytes(res.bytes) }
                    String(res.bytes, Charsets.UTF_8)
                } else null
            }
            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                if (overviewFile.isFile) {
                    runCatching { overviewFile.setLastModified(nowMs) }
                    runCatching { overviewFile.readText(Charsets.UTF_8) }.getOrNull()
                } else null
            }
            is LowBandwidthHttpHelper.FetchResult.Failure -> null
        } ?: return false

        val parsedOverview = parseLinesStatusJson(overviewJson, nowEpoch)
        if (parsedOverview.isEmpty()) return false
        lineOverviews = parsedOverview
        linesStatusTimestampEpochSec = nowEpoch

        // 在線0本の路線はキャッシュを空にクリア（深夜帯や運休時に古い列車を残さない）
        val activeLineDefs = ArrayList<DokoLineDef>()
        for (def in TARGET_LINES) {
            val ov = parsedOverview[def.dokotrainId]
            if (ov != null && ov.runningTotal > 0) {
                activeLineDefs.add(def)
            } else {
                trainsByLineId.remove(def.dokotrainId)
            }
        }

        if (activeLineDefs.isEmpty()) {
            latestTrainPositionEpochSec = nowEpoch
            rebuildTrainIndexes()
            return true
        }

        // 2. 在線ありの路線だけ列車位置JSONを並列取得（低帯域時は近傍＋郊外優先でバッチ分割）
        val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(context)
        val linesToFetch = selectLinesToFetch(
            activeLines = activeLineDefs,
            centerLat = centerLat,
            centerLon = centerLon,
            isLowBandwidth = lowBw,
            rotationOffset = lowBwRotationCursor.getAndIncrement()
        )

        val maxThreads = if (lowBw) 2 else 4
        val pool = Executors.newFixedThreadPool(minOf(maxThreads, linesToFetch.size.coerceAtLeast(1)))
        var fetchedPosAny = false
        try {
            val tasks = linesToFetch.map { def ->
                Callable {
                    val lineUrl = "$URL_LINE_STATUS_PREFIX${def.dokotrainId}.json"
                    val lineFile = File(dir, "line_${def.dokotrainId}.json")
                    val text = when (
                        val res = LowBandwidthHttpHelper.fetchBytes(
                            context = context,
                            url = lineUrl,
                            cacheKey = if (forceRefresh) null else "dokotrain_line_${def.dokotrainId}"
                        )
                    ) {
                        is LowBandwidthHttpHelper.FetchResult.Success -> {
                            if (res.bytes.size > 20) {
                                runCatching { lineFile.writeBytes(res.bytes) }
                                String(res.bytes, Charsets.UTF_8)
                            } else null
                        }
                        is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                            if (lineFile.isFile) {
                                runCatching { lineFile.setLastModified(nowMs) }
                                runCatching { lineFile.readText(Charsets.UTF_8) }.getOrNull()
                            } else null
                        }
                        is LowBandwidthHttpHelper.FetchResult.Failure -> null
                    }
                    if (text != null) {
                        val trains = parseLineTrainStatusJson(def.dokotrainId, text, nowEpoch, stationMaster)
                        trainsByLineId[def.dokotrainId] = trains
                        true
                    } else {
                        false
                    }
                }
            }
            for (future in pool.invokeAll(tasks)) {
                if (runCatching { future.get() }.getOrDefault(false)) {
                    fetchedPosAny = true
                }
            }
        } finally {
            pool.shutdownNow()
        }

        if (fetchedPosAny) {
            latestTrainPositionEpochSec = nowEpoch
        }
        rebuildTrainIndexes()
        return true
    }

    internal fun selectLinesToFetch(
        activeLines: List<DokoLineDef>,
        centerLat: Double?,
        centerLon: Double?,
        isLowBandwidth: Boolean,
        rotationOffset: Int
    ): List<DokoLineDef> {
        if (!isLowBandwidth || activeLines.size <= 8) return activeLines
        val sorted = activeLines.sortedWith(
            compareBy<DokoLineDef> { def ->
                if (centerLat != null && centerLon != null && centerLat.isFinite() && centerLon.isFinite()) {
                    val dLat = def.centerLat - centerLat
                    val dLon = def.centerLon - centerLon
                    dLat * dLat + dLon * dLon
                } else {
                    if (def.suburbanPriority) 0.0 else 1.0
                }
            }.thenBy { if (it.suburbanPriority) 0 else 1 }
        )
        // 近傍上位5路線は毎サイクル取得＋残りを3路線ずつローテーション
        val head = sorted.take(5)
        val tail = sorted.drop(5)
        if (tail.isEmpty()) return head
        val start = ((rotationOffset * 3) % tail.size + tail.size) % tail.size
        val rotated = ArrayList<DokoLineDef>(head.size + 3)
        rotated.addAll(head)
        for (i in 0 until minOf(3, tail.size)) {
            rotated.add(tail[(start + i) % tail.size])
        }
        return rotated
    }

    fun isPositionFresh(now: LocalDateTime = LocalDateTime.now()): Boolean {
        if (latestTrainPositionEpochSec <= 0L) return false
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()
        return abs(nowEpoch - latestTrainPositionEpochSec) <= LIVE_POSITION_MAX_AGE_SECONDS
    }

    fun isOverviewFresh(now: LocalDateTime = LocalDateTime.now()): Boolean {
        if (linesStatusTimestampEpochSec <= 0L) return false
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()
        return abs(nowEpoch - linesStatusTimestampEpochSec) <= LINE_SUMMARY_MAX_AGE_SECONDS
    }

    fun getActiveLiveTrains(
        lineFilter: String = "",
        now: LocalDateTime = LocalDateTime.now()
    ): List<DokoLiveTrain> {
        if (!isPositionFresh(now)) return emptyList()
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()
        return allLiveTrainsSnapshot.filter { t ->
            abs(nowEpoch - t.updatedEpochSec) <= LIVE_POSITION_MAX_AGE_SECONDS &&
                (lineFilter.isBlank() || t.lineNameJa == lineFilter)
        }
    }

    fun getFreshLineOverviews(now: LocalDateTime = LocalDateTime.now()): Collection<DokoLineOverview> {
        if (!isOverviewFresh(now)) return emptyList()
        return lineOverviews.values
    }

    /**
     * 列車番号＋路線系統から、どこトレの現在在線列車（定刻含む）を厳密照合して返す。
     */
    fun findLiveTrain(
        trainNumber: String,
        lineNameJa: String,
        now: LocalDateTime = LocalDateTime.now(),
        lineMatcher: (String, String) -> Boolean
    ): DokoLiveTrain? {
        if (!isPositionFresh(now)) return null
        val cleanNo = trainNumber.trim().uppercase()
        if (cleanNo.isEmpty()) return null
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()

        liveTrainsByNumber[cleanNo]
            ?.firstOrNull {
                abs(nowEpoch - it.updatedEpochSec) <= LIVE_POSITION_MAX_AGE_SECONDS &&
                    lineMatcher(it.lineNameJa, lineNameJa)
            }
            ?.let { return it }

        val digits = cleanNo.filter { it.isDigit() }.trimStart('0')
        if (digits.length >= 2) {
            liveTrainsByDigits[digits]
                ?.firstOrNull {
                    abs(nowEpoch - it.updatedEpochSec) <= LIVE_POSITION_MAX_AGE_SECONDS &&
                        lineMatcher(it.lineNameJa, lineNameJa)
                }
                ?.let { return it }
        }
        return null
    }

    // =========================================================================
    // Pure-Kotlin JSON パーサー群（JVM単体テストでも外部依存なしで動作）
    // =========================================================================

    internal fun parseStationMasterJson(jsonText: String): Map<String, DokoStationMeta> {
        val root = MiniJson.parse(jsonText) as? Map<*, *> ?: return emptyMap()
        val out = HashMap<String, DokoStationMeta>(root.size * 2)
        for ((k, v) in root) {
            val id = k?.toString()?.trim().orEmpty()
            val arr = v as? List<*> ?: continue
            if (id.isEmpty() || arr.size < 3) continue
            val name = arr[0]?.toString()?.trim().orEmpty()
            val lat = (arr[1] as? Number)?.toDouble() ?: arr[1]?.toString()?.toDoubleOrNull() ?: continue
            val lon = (arr[2] as? Number)?.toDouble() ?: arr[2]?.toString()?.toDoubleOrNull() ?: continue
            if (name.isNotEmpty() && lat in 20.0..50.0 && lon in 120.0..155.0) {
                out[id] = DokoStationMeta(id, name, lat, lon)
            }
        }
        return out
    }

    internal fun parseLinesStatusJson(
        jsonText: String,
        fetchedEpochSec: Long
    ): Map<String, DokoLineOverview> {
        val root = MiniJson.parse(jsonText) as? Map<*, *> ?: return emptyMap()
        val lineStatusObj = root["LINE_STATUS"] as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, DokoLineOverview>(TARGET_LINES.size)
        for ((k, v) in lineStatusObj) {
            val lid = k?.toString()?.trim().orEmpty()
            val lineDef = TARGET_LINE_BY_ID[lid] ?: continue
            val obj = v as? Map<*, *> ?: continue
            val total = asInt(obj["LINE_STAT_TOTAL"]).coerceAtLeast(0)
            val up = asInt(obj["LINE_STAT_UP"]).coerceAtLeast(0)
            val down = asInt(obj["LINE_STAT_DOWN"]).coerceAtLeast(0)
            val rawMaxDelay = asInt(obj["MAX_DELAY_MINUTES"])
            val maxDelay = if (rawMaxDelay in 1..599) rawMaxDelay else 0
            out[lid] = DokoLineOverview(
                dokotrainId = lid,
                lineNameJa = lineDef.lineNameJa,
                runningTotal = total,
                runningUp = up,
                runningDown = down,
                maxDelayMinutes = maxDelay,
                updatedEpochSec = fetchedEpochSec
            )
        }
        return out
    }

    internal fun parseLineTrainStatusJson(
        dokotrainLineId: String,
        jsonText: String,
        fetchedEpochSec: Long,
        stations: Map<String, DokoStationMeta>
    ): List<DokoLiveTrain> {
        val lineNameJa = LINE_ID_TO_JA[dokotrainLineId] ?: return emptyList()
        val root = MiniJson.parse(jsonText) as? Map<*, *> ?: return emptyList()
        val lineStatusObj = root["LINE_STATUS"] as? Map<*, *> ?: return emptyList()
        val out = ArrayList<DokoLiveTrain>()
        val seenTrainNos = HashSet<String>()

        for ((_, sectionVal) in lineStatusObj) {
            val trainMap = sectionVal as? Map<*, *> ?: continue
            for ((trainKey, trainVal) in trainMap) {
                val trainNo = trainKey?.toString()?.trim().orEmpty()
                if (trainNo.isEmpty()) continue
                val obj = trainVal as? Map<*, *> ?: continue

                // 乗入れ前列車 (RUNNING_IN_FLAG == "1")・運行終了列車 (STATUS == "2") を除外
                if (asTrimmedString(obj["RUNNING_IN_FLAG"]) == "1") continue
                if (asTrimmedString(obj["STATUS"]) == "2") continue

                val bound = asInt(obj["BOUND"])
                if (bound != 1 && bound != 2) continue

                val curId = normalizeStationId(obj["CUR_STATION"])
                val preId = normalizeStationId(obj["PRE_STATION"])
                val posId = normalizeStationId(obj["POS_STATION"])
                val endId = normalizeStationId(obj["END_STATION"])

                val isBetween = curId.isEmpty()
                val fromMeta = if (isBetween) stations[preId] else stations[curId]
                val toMeta = if (isBetween) stations[posId] else stations[posId]
                if (fromMeta == null && toMeta == null) continue

                val rawDelay = asInt(obj["LATENCY"])
                val delayMin = if (rawDelay in 1..599) rawDelay else 0
                val trainNName = asTrimmedString(obj["TRAIN_NNAME"])
                val trainNNo = asTrimmedString(obj["TRAIN_NNO"])
                val runType = asTrimmedString(obj["RUN_TYPE"])
                val fullTrainName = if (trainNName.isNotEmpty() && trainNNo.isNotEmpty()) {
                    "${trainNName}${trainNNo}号"
                } else {
                    trainNName
                }
                val trainTypeJa = resolveTrainTypeJa(trainNName, runType)

                val dedupKey = "$dokotrainLineId|$trainNo"
                if (!seenTrainNos.add(dedupKey)) continue

                val endMeta = stations[endId]
                val fromName = fromMeta?.name ?: toMeta?.name.orEmpty()
                val toName = if (isBetween) toMeta?.name.orEmpty() else toMeta?.name.orEmpty()
                val destName = endMeta?.name.orEmpty()

                out.add(
                    DokoLiveTrain(
                        id = "doko:$dokotrainLineId:$trainNo",
                        dokotrainLineId = dokotrainLineId,
                        lineNameJa = lineNameJa,
                        trainNumber = trainNo,
                        trainTypeJa = trainTypeJa,
                        trainName = fullTrainName,
                        delayMinutes = delayMin,
                        bound = bound,
                        isRunningBetweenStations = isBetween,
                        curStationId = curId,
                        preStationId = preId,
                        posStationId = posId,
                        endStationId = endId,
                        fromStationName = fromName,
                        toStationName = toName,
                        destinationName = destName,
                        fromLat = fromMeta?.lat,
                        fromLon = fromMeta?.lon,
                        toLat = if (isBetween) toMeta?.lat else null,
                        toLon = if (isBetween) toMeta?.lon else null,
                        updatedEpochSec = fetchedEpochSec
                    )
                )
            }
        }
        return out
    }

    internal fun resolveTrainTypeJa(trainNName: String, runType: String): String {
        if (runType == "6") return "臨時"
        if (trainNName.isNotEmpty()) {
            return when {
                trainNName.contains("快速") -> "快速"
                trainNName.contains("ライナー") -> "快速"
                trainNName.contains("普通") -> "普通"
                else -> "特急"
            }
        }
        return "普通"
    }

    private fun normalizeStationId(raw: Any?): String {
        val s = asTrimmedString(raw)
        return if (s.isEmpty() || s == "0") "" else s
    }

    private fun asTrimmedString(raw: Any?): String = when (raw) {
        null -> ""
        is String -> raw.trim()
        is Number -> {
            val d = raw.toDouble()
            if (d == d.toLong().toDouble()) d.toLong().toString() else raw.toString()
        }
        else -> raw.toString().trim()
    }

    private fun asInt(raw: Any?): Int = when (raw) {
        is Number -> raw.toInt()
        is String -> raw.trim().toIntOrNull() ?: 0
        else -> 0
    }

    // テスト用インジェクション
    internal fun injectForTest(
        stations: Map<String, DokoStationMeta> = emptyMap(),
        overviews: Map<String, DokoLineOverview> = emptyMap(),
        trains: List<DokoLiveTrain> = emptyList(),
        timestampEpochSec: Long
    ) {
        stationMaster = stations
        lineOverviews = overviews
        linesStatusTimestampEpochSec = timestampEpochSec
        trainsByLineId.clear()
        for (group in trains.groupBy { it.dokotrainLineId }) {
            trainsByLineId[group.key] = group.value
        }
        latestTrainPositionEpochSec = timestampEpochSec
        rebuildTrainIndexes()
    }

    /**
     * 超軽量・ゼロ依存の純Kotlin JSONパーサー（JVM単体テスト対応）
     */
    private object MiniJson {
        fun parse(text: String): Any? {
            var pos = 0
            val len = text.length

            fun skipWs() {
                while (pos < len && text[pos] <= ' ') pos++
            }

            fun parseString(): String {
                pos++ // '"'
                val sb = StringBuilder()
                while (pos < len) {
                    val ch = text[pos++]
                    if (ch == '"') return sb.toString()
                    if (ch == '\\' && pos < len) {
                        when (val esc = text[pos++]) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 <= len) {
                                    val hex = text.substring(pos, pos + 4)
                                    hex.toIntOrNull(16)?.let { sb.append(it.toChar()) }
                                    pos += 4
                                }
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }

            fun parseValue(): Any? {
                skipWs()
                if (pos >= len) return null
                return when (text[pos]) {
                    '{' -> {
                        pos++
                        val map = LinkedHashMap<String, Any?>()
                        skipWs()
                        if (pos < len && text[pos] == '}') {
                            pos++
                            return map
                        }
                        while (pos < len) {
                            skipWs()
                            if (pos >= len || text[pos] != '"') break
                            val key = parseString()
                            skipWs()
                            if (pos < len && text[pos] == ':') pos++
                            map[key] = parseValue()
                            skipWs()
                            if (pos < len && text[pos] == ',') {
                                pos++
                            } else {
                                if (pos < len && text[pos] == '}') pos++
                                break
                            }
                        }
                        map
                    }
                    '[' -> {
                        pos++
                        val list = ArrayList<Any?>()
                        skipWs()
                        if (pos < len && text[pos] == ']') {
                            pos++
                            return list
                        }
                        while (pos < len) {
                            list.add(parseValue())
                            skipWs()
                            if (pos < len && text[pos] == ',') {
                                pos++
                            } else {
                                if (pos < len && text[pos] == ']') pos++
                                break
                            }
                        }
                        list
                    }
                    '"' -> parseString()
                    't' -> {
                        pos += 4
                        true
                    }
                    'f' -> {
                        pos += 5
                        false
                    }
                    'n' -> {
                        pos += 4
                        null
                    }
                    else -> {
                        val start = pos
                        while (pos < len && text[pos] !in charArrayOf(',', '}', ']', ' ', '\t', '\r', '\n')) {
                            pos++
                        }
                        val token = text.substring(start, pos)
                        token.toLongOrNull() ?: token.toDoubleOrNull() ?: token
                    }
                }
            }

            return runCatching { parseValue() }.getOrNull()
        }
    }
}
