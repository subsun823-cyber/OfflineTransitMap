package com.example.offlinetransitmap

import android.database.sqlite.SQLiteDatabase
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

// 駅1件。group は「同じ名前でまとまっている駅」のグループ
data class StationEntry(
    val id: String,
    val name: String,
    val kana: String,
    val lat: Double,
    val lon: Double,
    val group: String
)

// 出発地・経由地・目的地の地点定義
data class RouteWaypoint(
    val name: String,
    val lat: Double,
    val lon: Double,
    val stationId: String? = null
)

// 経路の1区間(バス・電車1本、または徒歩)
data class RouteLeg(
    val isWalk: Boolean,
    val fromName: String,
    val toName: String,
    val depTime: LocalDateTime? = null,
    val arrTime: LocalDateTime? = null,
    val walkMinutes: Int = 0,
    val walkMeters: Int = 0,
    val operatorLabel: String = "",
    val lineName: String = "",
    val lineColor: Long = 0L,
    val headsign: String = "",
    val platform: String = "",
    val fare: Int? = null,
    val path: List<Pair<Double, Double>> = emptyList(),
    val trainType: String = "",
    val fareNote: String? = null,
    val intermediateStops: List<String> = emptyList(),
    val stopCoords: List<Pair<Double, Double>> = emptyList(),
    val stopKanas: List<String> = emptyList(),
    val stopArrMinutes: List<Int> = emptyList(),
    val headsignKana: String = "",
    val tripRemainingStops: List<String> = emptyList(),
    val tripRemainingKanas: List<String> = emptyList(),
    val tripRemainingMinutes: List<Int> = emptyList(),
    val arrivalPlatform: String = "",
    val tripNo: Long = 0L,
    val isRealtime: Boolean = false,
    val delayMinutes: Int = 0,
    val scheduledDepTime: LocalDateTime? = null,
    val scheduledArrTime: LocalDateTime? = null,
    val realtimeStatusText: String = ""
)

enum class SortMode(val label: String) {
    FASTEST("早い"),
    CHEAPEST("安い"),
    FEWEST_TRANSFERS("乗換少")
}

data class CandidateBadges(
    val isFastest: Boolean = false,
    val isCheapest: Boolean = false,
    val isFewestTransfers: Boolean = false
)

internal const val OP_OTHER = 0
internal const val OP_JR = 1
internal const val OP_KEIO = 2
internal const val OP_ODAKYU = 3
internal const val OP_TOKYU = 4
internal const val OP_SEIBU = 5
internal const val OP_TOBU = 6
internal const val OP_KEIKYU = 7
internal const val OP_METRO = 8
internal const val OP_TOEI = 9
internal const val OP_TX = 10
internal const val OP_BUS = 11

internal fun resolveOperatorBucket(routeId: String, operator: String, lineName: String = ""): Int {
    val op = operator.trim()
    val rid = routeId.trim()
    val ln = lineName.trim()
    if (BusRouter.isBusTransitLeg(lineName = ln, operatorLabel = op, routeId = rid)) {
        return OP_BUS
    }
    return when {
        JrFareCalculator.isJrRoute(rid, op) || ln.startsWith("JR") -> OP_JR
        op.contains("京王") || rid.contains("Keio", ignoreCase = true) || ln.contains("京王") || ln.contains("井の頭") -> OP_KEIO
        op.contains("小田急") || rid.contains("Odakyu", ignoreCase = true) || ln.contains("小田急") -> OP_ODAKYU
        op.contains("東急") || rid.contains("Tokyu", ignoreCase = true) || ln.contains("東急") || ln.contains("東横") || ln.contains("田園都市") -> OP_TOKYU
        op.contains("西武") || rid.contains("Seibu", ignoreCase = true) || ln.contains("西武") -> OP_SEIBU
        op.contains("東武") || rid.contains("Tobu", ignoreCase = true) || ln.contains("東武") -> OP_TOBU
        op.contains("京急") || op.contains("京浜急行") || rid.contains("Keikyu", ignoreCase = true) || ln.contains("京急") -> OP_KEIKYU
        op.contains("メトロ") || rid.contains("TokyoMetro", ignoreCase = true) -> OP_METRO
        op.contains("都営") || op.contains("東京都交通局") || rid.contains("Toei", ignoreCase = true) -> OP_TOEI
        op.contains("つくば") || rid.contains("MIR", ignoreCase = true) || ln.contains("つくばエクスプレス") -> OP_TX
        else -> OP_OTHER
    }
}

internal fun operatorBucketShortLabel(bucket: Int): String = when (bucket) {
    OP_JR -> "JR"
    OP_KEIO -> "京王"
    OP_ODAKYU -> "小田急"
    OP_TOKYU -> "東急"
    OP_SEIBU -> "西武"
    OP_TOBU -> "東武"
    OP_KEIKYU -> "京急"
    OP_METRO -> "メトロ"
    OP_TOEI -> "都営"
    OP_TX -> "TX"
    else -> ""
}

// 1つの経路。fare が null のときは、運賃データが無い区間を含む(knownFare は分かる分の合計)
enum class TimeTargetType {
    DEPART,  // 出発時刻指定
    ARRIVE   // 到着時刻指定(何時までにつくかの指定)
}

data class Itinerary(
    val legs: List<RouteLeg>,
    val departure: LocalDateTime,
    val arrival: LocalDateTime,
    val transfers: Int,
    val fare: Int?,
    val knownFare: Int,
    val routeKey: String,
    val isDestStation: Boolean = false,
    val isNextDayFirstTrain: Boolean = false
)

private const val INF = 1_000_000_000
private const val KIND_START = 1
private const val KIND_TRIP = 2
private const val KIND_WALK = 3
private const val MAX_TRIPS = 6                 // 長距離の多段乗換にも対応できるよう最大6本(乗換5回)まで拡張
private const val BUF_AFTER_BUS = 180           // 降りてから次に乗るまでの余裕(秒)
private const val BUF_AFTER_WALK = 60           // 歩いたあとの余裕(秒)
private const val MAX_TRANSFER_WAIT = 120 * 60  // 乗換の待ちは120分まで許容
private const val WALK_MAX_M = 800              // 大型ターミナル(東京駅の京葉線ホーム連絡等)や隣接駅乗換を考慮し800mに拡張
private const val SAME_STATION_WALK_M = 250     // 同一駅扱いとする徒歩距離の閾値(m)
private const val HORIZON_SEC = 5 * 3600        // 高尾〜古河・蘇我などの長距離移動(2〜4時間超)を完全網羅するため5時間分を読み込む
private const val EXTRA_MAX_MIN = 240L          // 最速より4時間以上遅い経路は出さない
private val RUN_OFFSETS_MIN = intArrayOf(0, 15, 30) // 0分・15分・30分後スキャンで長距離の乗換接続を確実に捕捉
private const val GRID_CELL_DEG = 0.01          // 空間インデックス用グリッドサイズ(約1.1km)

// ボクシング(Integer/Long/Booleanオブジェクト大量生成によるOOM)を完全排除するプリミティブ動的配列
private class FastIntList(initialCapacity: Int = 1024) {
    var buf = IntArray(initialCapacity)
    var size = 0
    fun add(v: Int) {
        if (size == buf.size) buf = buf.copyOf(buf.size * 2)
        buf[size++] = v
    }
    fun toIntArray(): IntArray = buf.copyOf(size)
}

private class FastLongList(initialCapacity: Int = 1024) {
    var buf = LongArray(initialCapacity)
    var size = 0
    fun add(v: Long) {
        if (size == buf.size) buf = buf.copyOf(buf.size * 2)
        buf[size++] = v
    }
    fun toLongArray(): LongArray = buf.copyOf(size)
}

private class FastBooleanList(initialCapacity: Int = 1024) {
    var buf = BooleanArray(initialCapacity)
    var size = 0
    fun add(v: Boolean) {
        if (size == buf.size) buf = buf.copyOf(buf.size * 2)
        buf[size++] = v
    }
    fun toBooleanArray(): BooleanArray = buf.copyOf(size)
}

private fun gridCellKey(lat: Double, lon: Double): Long {
    val y = (lat / GRID_CELL_DEG).toInt()
    val x = (lon / GRID_CELL_DEG).toInt()
    return (y.toLong() shl 32) or (x.toLong() and 0xFFFFFFFFL)
}

fun calcDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Int {
    val dy = (lat2 - lat1) * 110540.0
    val dx = (lon2 - lon1) * cos(Math.toRadians(lat1)) * 111320.0
    return hypot(dx, dy).toInt()
}

fun walkDurationMinutes(meters: Int): Int =
    (meters * 0.9375 / 60.0).roundToInt().coerceAtLeast(1)

private fun walkSec(meters: Int): Int = (meters * 0.9375).toInt()

private fun toHiragana(s: String): String {
    val sb = StringBuilder()
    for (ch in s) {
        sb.append(if (ch in 'ァ'..'ヶ') (ch.code - 0x60).toChar() else ch)
    }
    return sb.toString()
}

private fun normalizeStationTitle(raw: String): String =
    raw.trim()
        .removeSuffix("駅")
        .removeSuffix("停留所")
        .removeSuffix("のりば")
        .substringBefore("(")
        .substringBefore("（")
        .trim()

private fun shortenLabel(s: String, max: Int): String =
    if (s.length > max) s.take(max - 1) + "…" else s

private fun tidyHeadsignText(h: String): String {
    val open = h.indexOf('(')
    if (open > 0 && h.endsWith(")")) {
        val base = h.substring(0, open)
        if (base == h.substring(open + 1, h.length - 1)) return base
    }
    return h
}

class RouteSearcher(private val db: SQLiteDatabase) {

    companion object {
        @Volatile
        private var cachedInstance: RouteSearcher? = null
        @Volatile
        private var cachedDbPath: String? = null

        fun getInstance(db: SQLiteDatabase): RouteSearcher {
            val current = cachedInstance
            if (current != null && current.db === db && cachedDbPath == db.path && current.db.isOpen) {
                return current
            }
            synchronized(this) {
                val again = cachedInstance
                if (again != null && again.db === db && cachedDbPath == db.path && again.db.isOpen) {
                    return again
                }
                val created = RouteSearcher(db)
                cachedInstance = created
                cachedDbPath = db.path
                return created
            }
        }

        fun invalidateCache() {
            synchronized(this) {
                cachedInstance = null
                cachedDbPath = null
                busSegmentCache.clear()
            }
        }

        // 停留所間の補間結果キャッシュ (上限2000件のLRUキャッシュで西東京バス等の長距離系統も高速化)
        private val busSegmentCache = java.util.Collections.synchronizedMap(
            object : java.util.LinkedHashMap<Long, List<Pair<Double, Double>>>(128, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Pair<Double, Double>>>?): Boolean {
                    return size > 2000
                }
            }
        )

        private fun coordPairKey(p1: Pair<Double, Double>, p2: Pair<Double, Double>): Long {
            val h1 = ((p1.first * 10000).toInt() and 0xFFFF) or (((p1.second * 10000).toInt() and 0xFFFF) shl 16)
            val h2 = ((p2.first * 10000).toInt() and 0xFFFF) or (((p2.second * 10000).toInt() and 0xFFFF) shl 16)
            return (h1.toLong() shl 32) or (h2.toLong() and 0xFFFFFFFFL)
        }

        // 鉄道区間の駅間を Catmull-Rom スプライン曲線で補間し、滑らかな線路パスを生成(直線結びを解消)
        fun smoothRailPath(rawStations: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            if (rawStations.size < 2) return rawStations
            if (rawStations.size == 2) {
                val dist = calcDistanceMeters(rawStations[0].first, rawStations[0].second, rawStations[1].first, rawStations[1].second)
                if (dist <= 300) return rawStations
                val p0 = rawStations[0]
                val p1 = rawStations[1]
                val steps = (dist / 350).coerceIn(2, 6)
                val result = ArrayList<Pair<Double, Double>>(steps + 1)
                for (i in 0..steps) {
                    val t = i.toDouble() / steps
                    result.add(Pair(p0.first + t * (p1.first - p0.first), p0.second + t * (p1.second - p0.second)))
                }
                return result
            }

            val pts = ArrayList<Pair<Double, Double>>()
            val n = rawStations.size
            for (i in 0 until n - 1) {
                val p0 = if (i > 0) rawStations[i - 1] else Pair(2 * rawStations[0].first - rawStations[1].first, 2 * rawStations[0].second - rawStations[1].second)
                val p1 = rawStations[i]
                val p2 = rawStations[i + 1]
                val p3 = if (i + 2 < n) rawStations[i + 2] else Pair(2 * rawStations[n - 1].first - rawStations[n - 2].first, 2 * rawStations[n - 1].second - rawStations[n - 2].second)

                val dist = calcDistanceMeters(p1.first, p1.second, p2.first, p2.second)
                val steps = (dist / 250).coerceIn(2, 8)
                for (step in 0 until steps) {
                    val t = step.toDouble() / steps
                    val t2 = t * t
                    val t3 = t2 * t
                    val lat = 0.5 * ((2 * p1.first) + (-p0.first + p2.first) * t + (2 * p0.first - 5 * p1.first + 4 * p2.first - p3.first) * t2 + (-p0.first + 3 * p1.first - 3 * p2.first + p3.first) * t3)
                    val lon = 0.5 * ((2 * p1.second) + (-p0.second + p2.second) * t + (2 * p0.second - 5 * p1.second + 4 * p2.second - p3.second) * t2 + (-p0.second + 3 * p1.second - 3 * p2.second + p3.second) * t3)
                    pts.add(Pair(lat, lon))
                }
            }
            pts.add(rawStations.last())
            return pts
        }

        // 候補から、指定の順で上位3件を選ぶ(同じ路線の組み合わせは1件にまとめる)
        // 公共交通機関を含むルートを最優先とし、徒歩ルートで上書きされないようにする
        fun rank(all: List<Itinerary>, mode: SortMode): List<Itinerary> {
            return rankWithLimit(all, mode, limit = 3)
        }

        private fun sortComparator(mode: SortMode): Comparator<Itinerary> = when (mode) {
            SortMode.FASTEST -> compareBy<Itinerary>(
                { it.arrival },
                { java.time.Duration.between(it.departure, it.arrival).toMinutes() },
                { it.transfers },
                { it.fare ?: Int.MAX_VALUE }
            )
            SortMode.FEWEST_TRANSFERS -> compareBy<Itinerary>(
                { it.transfers },
                { it.arrival },
                { it.fare ?: Int.MAX_VALUE }
            )
            SortMode.CHEAPEST -> compareBy<Itinerary>(
                { it.fare ?: (if (it.knownFare > 0) it.knownFare else Int.MAX_VALUE) },
                { it.arrival },
                { it.transfers }
            )
        }

        private fun effectiveFare(itin: Itinerary): Int =
            itin.fare ?: if (itin.knownFare > 0) itin.knownFare else Int.MAX_VALUE

        private fun rankWithLimit(all: List<Itinerary>, mode: SortMode, limit: Int): List<Itinerary> {
            if (all.isEmpty()) return all
            val transitOnly = all.filter { itin -> itin.legs.any { !it.isWalk } }
            val pool = if (transitOnly.isNotEmpty()) transitOnly else all

            var earliest = pool[0].arrival
            for (i in pool) if (i.arrival.isBefore(earliest)) earliest = i.arrival
            val limitTime = earliest.plusMinutes(EXTRA_MAX_MIN)
            val ok = pool.filter { !it.arrival.isAfter(limitTime) }
            val comparator = sortComparator(mode)
            return ok.groupBy { it.routeKey }.values
                .map { group -> group.minWithOrNull(comparator)!! }
                .sortedWith(comparator)
                .take(limit)
        }

        /**
         * 早い(早)・安い(安)・乗換少ない(楽)の各代表ルートと異なる事業者ルート（例: JR中央線 vs 京王線）を
         * 漏れなく残した上で、指定の優先順 [mode] で最大 [maxCount] 件を返す。
         */
        fun selectDiverseCandidates(
            all: List<Itinerary>,
            mode: SortMode = SortMode.FASTEST,
            maxCount: Int = 5
        ): List<Itinerary> {
            if (all.isEmpty()) return all
            val transitOnly = all.filter { itin -> itin.legs.any { !it.isWalk } }
            val pool = if (transitOnly.isNotEmpty()) transitOnly else all

            var earliest = pool[0].arrival
            for (i in pool) if (i.arrival.isBefore(earliest)) earliest = i.arrival
            val maxAllowed = earliest.plusMinutes(EXTRA_MAX_MIN)
            val reasonableMax = earliest.plusMinutes(75L)
            val ok = pool.filter { !it.arrival.isAfter(maxAllowed) }
            if (ok.isEmpty()) return emptyList()

            val modeComp = sortComparator(mode)
            val fastComp = sortComparator(SortMode.FASTEST)
            val cheapComp = sortComparator(SortMode.CHEAPEST)
            val fewComp = sortComparator(SortMode.FEWEST_TRANSFERS)

            // 同一routeKey内では現在のソート順で最良の便を残す
            val uniqueCorridors = ok.groupBy { it.routeKey }.values.map { group ->
                group.minWithOrNull(modeComp)!!
            }
            val reasonable = uniqueCorridors.filter { !it.arrival.isAfter(reasonableMax) }.ifEmpty { uniqueCorridors }

            val chosen = LinkedHashMap<String, Itinerary>()
            fun addIfPresent(it: Itinerary?) {
                if (it != null && chosen.size < maxCount) {
                    chosen.putIfAbsent(it.routeKey, it)
                }
            }

            // 1. 「早」「安」「楽」の3代表を必ず候補プールに含める（例: JR最速＋京王最安が両方残る）
            addIfPresent(reasonable.minWithOrNull(fastComp))
            addIfPresent(reasonable.filter { effectiveFare(it) < Int.MAX_VALUE }.minWithOrNull(cheapComp))
            addIfPresent(reasonable.minWithOrNull(fewComp))

            // 2. まだ枠があれば、未選出の事業者系ルートを優先しつつ mode 順で補充
            fun opSignature(itin: Itinerary): String =
                itin.legs.filter { !it.isWalk }
                    .map { resolveOperatorBucket("", it.operatorLabel, it.lineName) }
                    .distinct()
                    .joinToString("-")

            val seenOpSigs = chosen.values.map { opSignature(it) }.toMutableSet()
            for (cand in uniqueCorridors.sortedWith(modeComp)) {
                if (chosen.size >= maxCount) break
                if (chosen.containsKey(cand.routeKey)) continue
                val sig = opSignature(cand)
                if (seenOpSigs.add(sig)) {
                    chosen[cand.routeKey] = cand
                }
            }
            for (cand in uniqueCorridors.sortedWith(modeComp)) {
                if (chosen.size >= maxCount) break
                chosen.putIfAbsent(cand.routeKey, cand)
            }

            return chosen.values.sortedWith(modeComp)
        }

        /**
         * 候補リスト内での「早」「安」「楽」バッジを各ルートに対して算出する。
         */
        fun computeCandidateBadges(candidates: List<Itinerary>): List<CandidateBadges> {
            if (candidates.isEmpty()) return emptyList()
            val transit = candidates.filter { itin -> itin.legs.any { !it.isWalk } }
            if (transit.isEmpty()) return candidates.map { CandidateBadges() }

            val minArrival = transit.minOf { it.arrival }
            val minDuration = transit.minOf { java.time.Duration.between(it.departure, it.arrival).toMinutes() }
            val minTransfers = transit.minOf { it.transfers }
            val knownFares = transit.map { effectiveFare(it) }.filter { it < Int.MAX_VALUE }
            val minFare = knownFares.minOrNull()
            val hasFareVariation = knownFares.distinct().size >= 2
            val hasTransferVariation = transit.map { it.transfers }.distinct().size >= 2

            return candidates.map { c ->
                val isTransit = c.legs.any { !it.isWalk }
                if (!isTransit) {
                    CandidateBadges()
                } else {
                    val dur = java.time.Duration.between(c.departure, c.arrival).toMinutes()
                    val fareVal = effectiveFare(c)
                    val fastest = (c.arrival == minArrival) || (dur == minDuration && !c.arrival.isAfter(minArrival.plusMinutes(2)))
                    val cheapest = minFare != null && fareVal == minFare && (hasFareVariation || candidates.size == 1)
                    val fewest = c.transfers == minTransfers && (hasTransferVariation || minTransfers == 0)
                    CandidateBadges(
                        isFastest = fastest,
                        isCheapest = cheapest,
                        isFewestTransfers = fewest
                    )
                }
            }
        }
    }

    private class Network(
        val stations: List<StationEntry>,
        val stationNameHira: Array<String>,
        val index: HashMap<String, Int>,
        val members: HashMap<String, IntArray>,
        val nbIdx: Array<IntArray>,
        val nbMeters: Array<IntArray>,
        val grid: HashMap<Long, IntArray>
    )

    // 探索に使う時刻データ(便ごとに停車行が連続して並ぶ。時刻は「今日の0時からの秒」)
    private class SearchData(
        val tripFirst: IntArray,
        val tripNo: LongArray,
        val tripOpBucket: IntArray,
        val tripRouteIdx: IntArray,
        val rowStation: IntArray,
        val rowSeq: IntArray,
        val rowArr: IntArray,
        val rowDep: IntArray,
        val rowBoard: BooleanArray,
        val rowAlight: BooleanArray,
        val stationTrips: Array<IntArray>
    )

    private class Labels(val n: Int) {
        val arr = Array(MAX_TRIPS + 1) { IntArray(n) { INF } }
        val kind = Array(MAX_TRIPS + 1) { IntArray(n) }
        val labRound = Array(MAX_TRIPS + 1) { IntArray(n) }
        val walkFrom = Array(MAX_TRIPS + 1) { IntArray(n) { -1 } }
        val tArr = Array(MAX_TRIPS + 1) { IntArray(n) { INF } }
        val tTrip = Array(MAX_TRIPS + 1) { IntArray(n) { -1 } }
        val tBoard = Array(MAX_TRIPS + 1) { IntArray(n) { -1 } }
        val tAlight = Array(MAX_TRIPS + 1) { IntArray(n) { -1 } }

        fun reset() {
            for (k in 0..MAX_TRIPS) {
                arr[k].fill(INF)
                kind[k].fill(0)
                labRound[k].fill(0)
                walkFrom[k].fill(-1)
                tArr[k].fill(INF)
                tTrip[k].fill(-1)
                tBoard[k].fill(-1)
                tAlight[k].fill(-1)
            }
        }
    }

    // 乗り物の区間: a=便の番号, b=乗る行, c=降りる行 / 徒歩: a=出発駅, b=到着駅, c=到着時刻(秒)
    private class RawLeg(val isWalk: Boolean, val a: Int, val b: Int, val c: Int)

    private class LegInfo(
        val routeId: String,
        val operatorLabel: String,
        val lineName: String,
        val lineColor: Long,
        val headsign: String,
        val platform: String,
        val trainType: String
    )

    private val net: Network by lazy { loadNetwork() }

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

    // DB が経路検索に対応した形式(GTFSベース)か
    fun isSupported(): Boolean {
        return try {
            val schemaVer = runCatching {
                db.rawQuery("SELECT value FROM meta WHERE key = 'schema_version'", null).use { c ->
                    if (c.moveToFirst()) c.getString(0)?.toIntOrNull() else null
                }
            }.getOrNull()
            if (schemaVer != null && schemaVer >= 1) return true

            // meta テーブルが無い場合でも、中核テーブル群が存在すれば対応とみなす
            val required = setOf("stations", "trips", "stop_times", "routes")
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                val tables = HashSet<String>()
                while (c.moveToNext()) tables.add(c.getString(0).lowercase())
                required.all { tables.contains(it) }
            }
        } catch (e: Exception) {
            false
        }
    }

    // 駅データの読み込み(少し時間がかかるので、先に呼んでおく)
    fun warmUp(): Int = net.stations.size

    private fun loadNetwork(): Network {
        val rawList = ArrayList<StationEntry>()
        db.rawQuery(
            "SELECT station_id, name, COALESCE(kana, ''), lat, lon, COALESCE(grp, station_id) " +
                    "FROM stations ORDER BY station_id",
            null
        ).use { c ->
            while (c.moveToNext()) {
                rawList.add(
                    StationEntry(
                        c.getString(0), c.getString(1), c.getString(2),
                        c.getDouble(3), c.getDouble(4), c.getString(5)
                    )
                )
            }
        }
        val n = rawList.size

        // 異なるデータソース（例: JR_CHUO_EXT と ベースGTFS、路線別テーブル）間で同じ駅名の駅が別 group に分断されている場合、
        // 正規化駅名が一致し、かつ直線距離が 1,200m 以内の駅同士を同じ代表 group へ統合する
        val byNormName = HashMap<String, ArrayList<Int>>()
        for (i in 0 until n) {
            val norm = normalizeStationTitle(rawList[i].name)
            if (norm.isNotEmpty()) {
                byNormName.getOrPut(norm) { ArrayList() }.add(i)
            }
        }
        val unifiedGroupOfIdx = Array(n) { rawList[it].group }
        val groupAlias = HashMap<String, String>()
        for ((_, indices) in byNormName) {
            if (indices.size <= 1) continue
            val primaryIdx = indices[0]
            val primarySt = rawList[primaryIdx]
            val canonicalGroup = primarySt.group
            for (k in 1 until indices.size) {
                val idx = indices[k]
                val st = rawList[idx]
                if (calcDistanceMeters(primarySt.lat, primarySt.lon, st.lat, st.lon) <= 1200) {
                    groupAlias[st.group] = canonicalGroup
                    unifiedGroupOfIdx[idx] = canonicalGroup
                }
            }
        }

        val list = ArrayList<StationEntry>(n)
        for (i in 0 until n) {
            val st = rawList[i]
            val resolvedGrp = groupAlias[st.group] ?: unifiedGroupOfIdx[i]
            list.add(st.copy(group = resolvedGrp))
        }

        val index = HashMap<String, Int>(n * 2)
        for (i in 0 until n) index[list[i].id] = i

        val memberLists = HashMap<String, ArrayList<Int>>()
        for (i in 0 until n) memberLists.getOrPut(list[i].group) { ArrayList() }.add(i)
        val members = HashMap<String, IntArray>()
        for ((g, l) in memberLists) members[g] = l.toIntArray()

        // 空間グリッドインデックスの構築(約1.1km四方のバケット)
        val gridBuckets = HashMap<Long, ArrayList<Int>>()
        for (i in 0 until n) {
            val key = gridCellKey(list[i].lat, list[i].lon)
            gridBuckets.getOrPut(key) { ArrayList() }.add(i)
        }
        val grid = HashMap<Long, IntArray>(gridBuckets.size * 2)
        for ((k, v) in gridBuckets) grid[k] = v.toIntArray()

        // 徒歩で乗り換えられる駅(WALK_MAX_M 以内、または同じグループの駅)
        val nbIdx = Array(n) { IntArray(0) }
        val nbMeters = Array(n) { IntArray(0) }
        for (i in 0 until n) {
            val a = list[i]
            val cy = (a.lat / GRID_CELL_DEG).toInt()
            val cx = (a.lon / GRID_CELL_DEG).toInt()
            val cosLat = cos(Math.toRadians(a.lat))
            val js = ArrayList<Int>()
            val ms = ArrayList<Int>()
            val seen = HashSet<Int>()

            for (dyCell in -1..1) {
                for (dxCell in -1..1) {
                    val k = ((cy + dyCell).toLong() shl 32) or ((cx + dxCell).toLong() and 0xFFFFFFFFL)
                    val candidates = grid[k] ?: continue
                    for (j in candidates) {
                        if (i == j || !seen.add(j)) continue
                        val b = list[j]
                        val dy = (b.lat - a.lat) * 110540.0
                        if (dy > WALK_MAX_M || dy < -WALK_MAX_M) continue
                        val dx = (b.lon - a.lon) * cosLat * 111320.0
                        val m = hypot(dx, dy)
                        if (m <= WALK_MAX_M) {
                            js.add(j)
                            ms.add(m.toInt())
                        }
                    }
                }
            }

            // 同一グループの駅(同じ駅内の移動: 東京駅の京葉線ホーム等、座標が離れていても確実に構内乗換として結ぶ)
            val sameGroup = members[a.group]
            if (sameGroup != null) {
                for (j in sameGroup) {
                    if (i == j || !seen.add(j)) continue
                    val b = list[j]
                    val dy = (b.lat - a.lat) * 110540.0
                    val dx = (b.lon - a.lon) * cosLat * 111320.0
                    val m = hypot(dx, dy).toInt().coerceAtMost(350)
                    js.add(j)
                    ms.add(m)
                }
            }

            nbIdx[i] = js.toIntArray()
            nbMeters[i] = ms.toIntArray()
        }
        val stationNameHira = Array(n) { toHiragana(list[it].name) }
        return Network(list, stationNameHira, index, members, nbIdx, nbMeters, grid)
    }

    private fun distanceMeters(a: StationEntry, b: StationEntry): Int =
        calcDistanceMeters(a.lat, a.lon, b.lat, b.lon)

    // 時刻表の有効期間(開始日, 終了日)
    fun validityRange(): Pair<LocalDate, LocalDate>? {
        db.rawQuery("SELECT MIN(start_date), MAX(end_date) FROM feeds", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0) && !c.isNull(1)) {
                return Pair(ymdToDate(c.getInt(0)), ymdToDate(c.getInt(1)))
            }
        }
        return null
    }

    private fun ymdToDate(v: Int): LocalDate = LocalDate.of(v / 10000, v / 100 % 100, v % 100)

    // 駅名・読みで駅を探す(ひらがな・カタカナ・漢字で入力できる。同じ名前の駅は1件にまとめる)
    fun searchStations(query: String, limit: Int = 8): List<StationEntry> {
        val cleanedQuery = query.trim().removeSuffix("駅")
        val q = toHiragana(cleanedQuery.ifEmpty { query.trim() })
        if (q.isEmpty()) return emptyList()
        val exact = ArrayList<StationEntry>(limit)
        val starts = ArrayList<StationEntry>(limit)
        val contains = ArrayList<StationEntry>(limit)
        val seen = HashSet<String>(limit * 2)
        val stations = net.stations
        val nameHiraArr = net.stationNameHira
        for (i in stations.indices) {
            val s = stations[i]
            if (seen.contains(s.group)) continue
            val name = nameHiraArr[i]
            val normKanji = normalizeStationTitle(s.name)
            if (normKanji == cleanedQuery || name == q || s.kana == q) {
                exact.add(s)
                seen.add(s.group)
            } else if (name.startsWith(q) || s.kana.startsWith(q) || normKanji.startsWith(cleanedQuery)) {
                starts.add(s)
                seen.add(s.group)
            } else if (contains.size < limit && (name.contains(q) || s.kana.contains(q) || normKanji.contains(cleanedQuery))) {
                contains.add(s)
                seen.add(s.group)
            }
        }
        return (exact + starts + contains).take(limit)
    }

    // 緯度経度に最も近い駅(空間グリッドを活用して高速化)
    fun nearestStation(lat: Double, lon: Double): StationEntry? {
        val cy = (lat / GRID_CELL_DEG).toInt()
        val cx = (lon / GRID_CELL_DEG).toInt()
        val cosLat = cos(Math.toRadians(lat))

        var best: StationEntry? = null
        var bestD = Double.MAX_VALUE

        fun checkRadius(r: Int) {
            for (dyCell in -r..r) {
                for (dxCell in -r..r) {
                    if (r > 0 && kotlin.math.abs(dyCell) < r && kotlin.math.abs(dxCell) < r) continue
                    val k = ((cy + dyCell).toLong() shl 32) or ((cx + dxCell).toLong() and 0xFFFFFFFFL)
                    val candidates = net.grid[k] ?: continue
                    for (idx in candidates) {
                        val s = net.stations[idx]
                        val dy = (s.lat - lat) * 110540.0
                        val dx = (s.lon - lon) * cosLat * 111320.0
                        val d = dx * dx + dy * dy
                        if (d < bestD) {
                            bestD = d
                            best = s
                        }
                    }
                }
            }
        }

        checkRadius(0)
        checkRadius(1)

        val cellMeters = GRID_CELL_DEG * 110540.0
        if (best == null || bestD > cellMeters * cellMeters) {
            for (r in 2..5) {
                checkRadius(r)
                if (best != null && bestD <= (r * cellMeters) * (r * cellMeters)) break
            }
        }

        if (best == null) {
            for (s in net.stations) {
                val dy = (s.lat - lat) * 110540.0
                val dx = (s.lon - lon) * cosLat * 111320.0
                val d = dx * dx + dy * dy
                if (d < bestD) {
                    bestD = d
                    best = s
                }
            }
        }
        return best
    }

    // 緯度経度に近い周辺駅候補を距離順に取得(同一駅グループは最も近い1駅に集約)
    fun nearestStations(lat: Double, lon: Double, limit: Int = 3, maxDistanceMeters: Double = 4000.0): List<StationEntry> {
        val cy = (lat / GRID_CELL_DEG).toInt()
        val cx = (lon / GRID_CELL_DEG).toInt()
        val cosLat = cos(Math.toRadians(lat))
        val maxDistSq = maxDistanceMeters * maxDistanceMeters

        val candidatesWithDist = ArrayList<Pair<StationEntry, Double>>()
        val seenIndices = HashSet<Int>()

        val cellRadius = (maxDistanceMeters / (GRID_CELL_DEG * 110540.0)).toInt() + 1
        for (dyCell in -cellRadius..cellRadius) {
            for (dxCell in -cellRadius..cellRadius) {
                val k = ((cy + dyCell).toLong() shl 32) or ((cx + dxCell).toLong() and 0xFFFFFFFFL)
                val candidates = net.grid[k] ?: continue
                for (idx in candidates) {
                    if (!seenIndices.add(idx)) continue
                    val s = net.stations[idx]
                    val dy = (s.lat - lat) * 110540.0
                    val dx = (s.lon - lon) * cosLat * 111320.0
                    val d = dx * dx + dy * dy
                    if (d <= maxDistSq) {
                        candidatesWithDist.add(Pair(s, d))
                    }
                }
            }
        }

        if (candidatesWithDist.isEmpty()) {
            val single = nearestStation(lat, lon)
            return if (single != null) listOf(single) else emptyList()
        }

        candidatesWithDist.sortBy { it.second }

        val result = ArrayList<StationEntry>()
        val seenGroups = HashSet<String>()
        for ((st, _) in candidatesWithDist) {
            if (seenGroups.add(st.group)) {
                result.add(st)
                if (result.size >= limit) break
            }
        }
        return result
    }

    private val activeServicesCache = java.util.Collections.synchronizedMap(HashMap<LocalDate, Set<String>>())

    // 複数バンドル（JR_CHUO_EXT 等とベースGTFS）で有効期間(start_date/end_date)が異なっていても、
    // 特定の路線だけがヒットして他路線（宇都宮線・京葉線・総武線など）が脱落するのを完全に防止するサービス解決
    private fun activeServices(date: LocalDate): Set<String> {
        activeServicesCache[date]?.let { return it }
        val ymd = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        val dowValue = date.dayOfWeek.value // 1=Mon .. 7=Sun
        val col = arrayOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")[dowValue - 1]
        val isWeekend = dowValue >= 6
        val services = HashSet<String>()
        val excludedServices = HashSet<String>()

        runCatching {
            // 1. 当該曜日に運行するすべてのカレンダーサービスを取得（フィードごとの有効期限切れによる路線欠落を完全防止）
            db.rawQuery(
                "SELECT service_id FROM calendar WHERE $col = 1",
                null
            ).use { c ->
                while (c.moveToNext()) services.add(c.getString(0))
            }

            // 2. 当日が期間内の calendar_dates 例外適用
            db.rawQuery(
                "SELECT service_id, exception_type FROM calendar_dates WHERE date = $ymd",
                null
            ).use { c ->
                while (c.moveToNext()) {
                    val sid = c.getString(0)
                    when (c.getInt(1)) {
                        1 -> services.add(sid)
                        2 -> {
                            excludedServices.add(sid)
                            if (services.size > 1) services.remove(sid)
                        }
                    }
                }
            }
            // 祝日（JR_1 が有効かつ JR_0 が除外されている日）は JR_CHUO_EXT / JR_CENTRAL_TOKAIDO も土休日ダイヤへ確実に同期
            val isWeekdayHoliday = !isWeekend && services.contains("JR_1") && !services.contains("JR_0")
            if (isWeekdayHoliday && services.contains("JR_CHUO_EXT:WEEKDAY")) {
                services.remove("JR_CHUO_EXT:WEEKDAY")
                excludedServices.add("JR_CHUO_EXT:WEEKDAY")
                services.add("JR_CHUO_EXT:HOLIDAY")
            }
            if (isWeekdayHoliday && services.contains("JR_CENTRAL_TOKAIDO:WEEKDAY")) {
                services.remove("JR_CENTRAL_TOKAIDO:WEEKDAY")
                excludedServices.add("JR_CENTRAL_TOKAIDO:WEEKDAY")
                services.add("JR_CENTRAL_TOKAIDO:HOLIDAY")
            }
            if (isWeekdayHoliday && services.contains("SHIZUOKA_RAIL:WEEKDAY")) {
                services.remove("SHIZUOKA_RAIL:WEEKDAY")
                excludedServices.add("SHIZUOKA_RAIL:WEEKDAY")
                services.add("SHIZUOKA_RAIL:HOLIDAY")
            }

            // 3. trips テーブルにのみ存在する拡張 service_id がある場合の曜日別救済（祝日に除外された平日サービスは復活させない）
            val useHolidayMode = isWeekend || isWeekdayHoliday
            db.rawQuery("SELECT DISTINCT service_id FROM trips", null).use { c ->
                while (c.moveToNext()) {
                    val sid = c.getString(0) ?: continue
                    if (sid in excludedServices) continue
                    val u = sid.uppercase()
                    val matchesDay = if (useHolidayMode) {
                        u.contains("HOL") || u.contains("SAT") || u.contains("SUN") || u.contains("WEEKEND") || sid.contains("土休") || sid.contains("休日")
                    } else {
                        u.contains("WKD") || u.contains("WEEKDAY") || sid.contains("平日")
                    }
                    if (matchesDay) {
                        services.add(sid)
                    }
                }
            }
        }

        // 万が一それでも空の場合は全 service_id を採用
        if (services.isEmpty()) {
            runCatching {
                db.rawQuery("SELECT DISTINCT service_id FROM trips LIMIT 200", null).use { c ->
                    while (c.moveToNext()) services.add(c.getString(0))
                }
            }
        }

        activeServicesCache[date] = services
        return services
    }

    private data class CachedSearchEntry(
        val cachedTime: LocalDateTime,
        val startSec: Int,
        val endSec: Int,
        val avoidPaidTrains: Boolean,
        val data: SearchData
    )
    @Volatile
    private var cachedSearchData: CachedSearchEntry? = null
    private val legInfoCache = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<Long, LegInfo?>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, LegInfo?>?): Boolean = size > 300
        }
    )
    private val fareCache = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, Int?>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int?>?): Boolean = size > 300
        }
    )

    private fun isPaidExtraFareTrain(
        routeId: String,
        routeName: String,
        operator: String,
        trainType: String
    ): Boolean {
        if (routeId.endsWith(":extra-fare") ||
            routeId.endsWith("_LTD_EXP") ||
            routeId == "JR_CHUO_EXT:CHUO_LTD_EXP" ||
            routeId == "JR_CENTRAL_TOKAIDO:TOKAIDO_LTD_EXP" ||
            routeId == "JR_CENTRAL_TOKAIDO:TOKAIDO_LINER" ||
            routeId == "JR_CENTRAL_TOKAIDO:SUNRISE"
        ) return true
        if (routeName.contains("有料") || routeName.contains("指定席") || routeName.contains("新幹線") || routeName.contains("ロマンスカー") || routeName.contains("ホームライナー") || routeName.contains("サンライズ")) return true
        if (trainType.contains("別途料金") || trainType.contains("座席指定") || trainType.contains("指定席") || trainType.contains("有料") || trainType.contains("寝台")) return true
        if (
            trainType.contains("あずさ") || trainType.contains("かいじ") || trainType.contains("富士回遊") ||
            trainType.contains("ふじかわ") || trainType.contains("サンライズ") || trainType.contains("ホームライナー") ||
            trainType.contains("ひたち") || trainType.contains("ときわ") || trainType.contains("踊り子") ||
            trainType.contains("成田エクスプレス") || trainType.contains("わかしお") || trainType.contains("さざなみ") ||
            trainType.contains("しおさい") || trainType.contains("草津") || trainType.contains("あかぎ") ||
            trainType.contains("おうめ") || trainType.contains("はちおうじ") || trainType.contains("ロマンスカー") ||
            trainType.contains("スカイライナー") || trainType.contains("イブニングライナー") || trainType.contains("モーニングライナー") ||
            trainType.contains("スペーシア") || trainType.contains("リバティ") || trainType.contains("りょうもう") ||
            trainType.contains("ラビュー") || trainType.contains("小江戸") || trainType.contains("ウィング") ||
            trainType.contains("京王ライナー") || trainType.contains("拝島ライナー") ||
            trainType.contains("TJライナー") || trainType.contains("THライナー") || trainType.contains("S-TRAIN")
        ) return true
        if (JrFareCalculator.isJrRoute(routeId, operator) && (trainType.contains("特急") || routeName.contains("特急"))) {
            return true
        }
        return false
    }

    private fun stopIdOf(trip: Long, seq: Int): String? {
        return try {
            db.rawQuery("SELECT stop_id FROM stop_times WHERE trip = $trip AND seq = $seq", null).use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    // 有料列車・西東京バス・事業者バケット・路線インデックスの事前キャッシュ（追加クエリゼロで多ルート探索を実現）
    private data class TripMetaFlags(
        val paidTrips: HashSet<Long>,
        val ntBusTrips: HashSet<Long>,
        val tripOpBucket: HashMap<Long, Int>,
        val tripRouteIdx: HashMap<Long, Int>
    )

    private val tripMetaFlags: TripMetaFlags by lazy {
        val paid = HashSet<Long>()
        val ntBus = HashSet<Long>()
        val opBucket = HashMap<Long, Int>(65536)
        val routeIdxMap = HashMap<Long, Int>(65536)
        val routeIdToIdx = HashMap<String, Int>(512)
        runCatching {
            val sql = "SELECT t.trip_no, t.route_id, r.name, r.operator, $trainTypeColumn " +
                    "FROM trips t JOIN routes r ON r.route_id = t.route_id"
            db.rawQuery(sql, null).use { c ->
                while (c.moveToNext()) {
                    val tNo = c.getLong(0)
                    val rId = c.getString(1) ?: ""
                    val rName = c.getString(2) ?: ""
                    val rOp = c.getString(3) ?: ""
                    val tType = c.getString(4) ?: ""
                    if (isPaidExtraFareTrain(rId, rName, rOp, tType)) {
                        paid.add(tNo)
                    }
                    if (NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute(rId, rOp, rName)) {
                        ntBus.add(tNo)
                    }
                    opBucket[tNo] = resolveOperatorBucket(rId, rOp, rName)
                    val rIdx = routeIdToIdx.getOrPut(rId) { routeIdToIdx.size + 1 }
                    routeIdxMap[tNo] = rIdx
                }
            }
        }
        TripMetaFlags(paid, ntBus, opBucket, routeIdxMap)
    }

    private val searchLock = Any()
    private val reusableLabels: Labels by lazy { Labels(net.stations.size) }

    // いまから HORIZON_SEC (5時間) 先までの停車時刻を読み込む(プリミティブ配列でOOMを完全根絶)
    private fun loadData(now: LocalDateTime, avoidPaidTrains: Boolean = false): SearchData {
        val today = now.toLocalDate()
        val lo = now.toLocalTime().toSecondOfDay()
        val hi = lo + HORIZON_SEC

        val cached = cachedSearchData
        if (cached != null && cached.avoidPaidTrains == avoidPaidTrains) {
            val (cachedTime, cStart, cEnd, _, data) = cached
            val diffSec = java.time.Duration.between(cachedTime, now).seconds
            if (diffSec in 0..300 && cachedTime.toLocalDate() == today && lo >= cStart && hi <= cEnd + 600) {
                return data
            }
        }
        val tripFirst = FastIntList(8192)
        val tripNo = FastLongList(8192)
        val tripOpBucket = FastIntList(8192)
        val tripRouteIdx = FastIntList(8192)
        val rs = FastIntList(131072)
        val rseq = FastIntList(131072)
        val rarr = FastIntList(131072)
        val rdep = FastIntList(131072)
        val rb = FastBooleanList(131072)
        val ra = FastBooleanList(131072)

        val offs = when {
            lo < 4 * 3600 -> intArrayOf(-1, 0)
            hi >= 86400 -> intArrayOf(0, 1)
            else -> intArrayOf(0)
        }

        val meta = tripMetaFlags
        val activeBusDelays = HashMap<Long, Int>().apply {
            putAll(NishiTokyoBusRealtimeManager.getAllActiveTripDelays(db, now))
            putAll(JrEastRealtimeManager.getAllActiveTripDelays(db, now))
        }

        for (off in offs) {
            // バスが遅れて定刻を過ぎている場合も乗車候補として拾えるよう、開始時刻より20分(1200秒)手前から読み込む
            val a = maxOf(lo - off * 86400 - 1200, 0)
            // 乗車した長距離列車が終着駅（古河・蘇我など）に着くまで途切れないよう、終端側に+3600秒(1時間)のバッファを持たせる
            val b = (hi - off * 86400) + 3600
            if (b < 0) continue
            val services = activeServices(today.plusDays(off.toLong()))
            if (services.isEmpty()) continue
            val placeholders = services.joinToString(",") { "?" }
            val sql = "SELECT st.trip, st.seq, st.station_id, st.arr_sec, st.dep_sec, " +
                    "st.can_board, st.can_alight FROM stop_times st " +
                    "JOIN trips t ON t.trip_no = st.trip " +
                    "WHERE st.dep_sec >= $a AND st.arr_sec <= $b AND t.service_id IN ($placeholders) " +
                    "ORDER BY st.trip, st.seq"
            var last = -1L
            var skipCurrentTrip = false
            var currentTripDelaySec = 0
            db.rawQuery(sql, services.toTypedArray()).use { c ->
                while (c.moveToNext()) {
                    val trip = c.getLong(0)
                    if (trip != last) {
                        last = trip
                        skipCurrentTrip = avoidPaidTrains && meta.paidTrips.contains(trip)
                        currentTripDelaySec = if (!skipCurrentTrip) {
                            activeBusDelays[trip] ?: 0
                        } else {
                            0
                        }
                        if (!skipCurrentTrip) {
                            tripFirst.add(rs.size)
                            tripNo.add(trip)
                            tripOpBucket.add(meta.tripOpBucket[trip] ?: OP_OTHER)
                            tripRouteIdx.add(meta.tripRouteIdx[trip] ?: 0)
                        }
                    }
                    if (skipCurrentTrip) continue
                    val stationId = c.getString(2)
                    val si = net.index[stationId] ?: continue
                    val arrSec = c.getInt(3) + currentTripDelaySec
                    val depSec = c.getInt(4) + currentTripDelaySec
                    val canBoard = c.getInt(5) == 1
                    val canAlight = c.getInt(6) == 1
                    rs.add(si)
                    rseq.add(c.getInt(1))
                    rarr.add(arrSec + off * 86400)
                    rdep.add(maxOf(depSec, arrSec) + off * 86400)
                    rb.add(canBoard)
                    ra.add(canAlight)
                }
            }
        }
        tripFirst.add(rs.size)

        val tripCount = tripNo.size
        val nStations = net.stations.size
        val counts = IntArray(nStations)
        val tfBuf = tripFirst.buf
        val rsBuf = rs.buf
        for (t in 0 until tripCount) {
            var prevSt = -1
            val startR = tfBuf[t]
            val endR = tfBuf[t + 1]
            for (r in startR until endR) {
                val st = rsBuf[r]
                if (st != prevSt) {
                    counts[st]++
                    prevSt = st
                }
            }
        }
        val stationTrips = Array(nStations) { IntArray(counts[it]) }
        val writePos = IntArray(nStations)
        for (t in 0 until tripCount) {
            var prevSt = -1
            val startR = tfBuf[t]
            val endR = tfBuf[t + 1]
            for (r in startR until endR) {
                val st = rsBuf[r]
                if (st != prevSt) {
                    stationTrips[st][writePos[st]++] = t
                    prevSt = st
                }
            }
        }

        val data = SearchData(
            tripFirst.toIntArray(), tripNo.toLongArray(),
            tripOpBucket.toIntArray(), tripRouteIdx.toIntArray(),
            rs.toIntArray(), rseq.toIntArray(),
            rarr.toIntArray(), rdep.toIntArray(),
            rb.toBooleanArray(), ra.toBooleanArray(), stationTrips
        )
        cachedSearchData = CachedSearchEntry(now, lo, hi, avoidPaidTrains, data)
        return data
    }

    // 出発時刻 startSec(今日の0時からの秒)で探し、乗る便の本数ごとの最速経路を返す
    // origins / dests は、出発地・目的地のグループに属する駅(の番号)すべて
    private fun search(
        data: SearchData,
        origins: IntArray,
        dests: IntArray,
        startSec: Int,
        excludedTrips: BooleanArray? = null
    ): List<List<RawLeg>> = synchronized(searchLock) {
        val n = net.stations.size
        val tripCount = data.tripNo.size
        val L = reusableLabels
        L.reset()
        val isDest = BooleanArray(n)
        for (d in dests) isDest[d] = true

        val marked = BooleanArray(n)
        for (o in origins) {
            L.arr[0][o] = startSec
            L.kind[0][o] = KIND_START
            marked[o] = true
        }
        for (o in origins) {
            val nb = net.nbIdx[o]
            for (x in nb.indices) {
                val j = nb[x]
                val a = startSec + walkSec(net.nbMeters[o][x])
                if (a < L.arr[0][j]) {
                    L.arr[0][j] = a
                    L.kind[0][j] = KIND_WALK
                    L.walkFrom[0][j] = o
                    marked[j] = true
                }
            }
        }

        val found = ArrayList<List<RawLeg>>()
        // Round 0 の直接徒歩で乗換/乗車候補を枝刈りして空結果（偽の終電後表示）にならないよう、交通利用ラウンド以降のみで枝刈り基準を更新
        var bestDest = INF
        var destBest = INF

        val tripsToScan = BooleanArray(tripCount)
        val nextMarked = BooleanArray(n)

        for (k in 1..MAX_TRIPS) {
            val prev = L.arr[k - 1]
            val cur = L.arr[k]
            System.arraycopy(prev, 0, cur, 0, n)
            System.arraycopy(L.kind[k - 1], 0, L.kind[k], 0, n)
            System.arraycopy(L.labRound[k - 1], 0, L.labRound[k], 0, n)
            System.arraycopy(L.walkFrom[k - 1], 0, L.walkFrom[k], 0, n)

            tripsToScan.fill(false)
            var hasTrips = false
            for (s in 0 until n) {
                if (!marked[s]) continue
                val ts = data.stationTrips[s]
                for (x in ts.indices) {
                    val t = ts[x]
                    if (!tripsToScan[t]) {
                        tripsToScan[t] = true
                        hasTrips = true
                    }
                }
            }
            if (!hasTrips) break

            nextMarked.fill(false)

            val prevKind = L.kind[k - 1]
            val ready = IntArray(n) { s ->
                if (prev[s] >= INF) {
                    INF
                } else {
                    prev[s] + when (prevKind[s]) {
                        KIND_START -> 0
                        KIND_WALK -> BUF_AFTER_WALK
                        else -> BUF_AFTER_BUS
                    }
                }
            }

            for (t in 0 until tripCount) {
                if (!tripsToScan[t]) continue
                if (excludedTrips != null && excludedTrips[t]) continue
                var board = -1
                for (r in data.tripFirst[t] until data.tripFirst[t + 1]) {
                    val s = data.rowStation[r]
                    if (board >= 0 && data.rowAlight[r]) {
                        val a = data.rowArr[r]
                        if (a < cur[s] && a < destBest) {
                            cur[s] = a
                            L.kind[k][s] = KIND_TRIP
                            L.labRound[k][s] = k
                            L.tArr[k][s] = a
                            L.tTrip[k][s] = t
                            L.tBoard[k][s] = board
                            L.tAlight[k][s] = r
                            nextMarked[s] = true
                            if (isDest[s]) destBest = a
                        }
                    }
                    // まだ乗車していない、または下流の乗換駅でより短い待ち時間で乗車可能な場合は乗車位置を更新
                    if (data.rowBoard[r] && ready[s] <= data.rowDep[r] &&
                        (k == 1 || data.rowDep[r] - ready[s] <= MAX_TRANSFER_WAIT)
                    ) {
                        if (board < 0) {
                            board = r
                        }
                    }
                }
            }

            // 降りた駅から、近くの駅(同じ名前の駅・ターミナルの別路線ホームを含む)へ歩く
            for (s in 0 until n) {
                if (!nextMarked[s] || L.kind[k][s] != KIND_TRIP) continue
                val base = L.tArr[k][s]
                if (base >= INF) continue
                val nb = net.nbIdx[s]
                val nm = net.nbMeters[s]
                for (x in nb.indices) {
                    val j = nb[x]
                    val a = base + walkSec(nm[x])
                    if (a < cur[j] && a < destBest) {
                        cur[j] = a
                        L.kind[k][j] = KIND_WALK
                        L.labRound[k][j] = k
                        L.walkFrom[k][j] = s
                        nextMarked[j] = true
                        if (isDest[j]) destBest = a
                    }
                }
            }

            System.arraycopy(nextMarked, 0, marked, 0, n)

            var bd = INF
            var bdNode = -1
            for (d in dests) {
                if (cur[d] < bd) {
                    bd = cur[d]
                    bdNode = d
                }
            }
            if (bdNode >= 0 && bd < bestDest) {
                bestDest = bd
                val rec = reconstruct(data, L, k, bdNode)
                if (rec.isNotEmpty()) {
                    found.add(rec)
                }
            }
        }
        return found
    }

    // 目的地から逆にたどって、区間の並びを作る(不正参照防止ガードつき)
    private fun reconstruct(data: SearchData, L: Labels, k: Int, dest: Int): List<RawLeg> {
        val legs = ArrayList<RawLeg>()
        var s = dest
        var kk = k
        var guard = 0
        while (kk >= 0 && s >= 0 && guard++ < 32) {
            val r0 = L.labRound[kk][s]
            val kd = L.kind[kk][s]
            if (kd == KIND_TRIP) {
                val trip = L.tTrip[r0][s]
                val bRow = L.tBoard[r0][s]
                val aRow = L.tAlight[r0][s]
                if (trip < 0 || bRow < 0 || aRow < 0) break
                legs.add(RawLeg(false, trip, bRow, aRow))
                s = data.rowStation[bRow]
                kk = r0 - 1
            } else if (kd == KIND_WALK) {
                val f = L.walkFrom[r0][s]
                if (f < 0) break
                legs.add(RawLeg(true, f, s, L.arr[r0][s]))
                if (r0 == 0) break
                val trip = L.tTrip[r0][f]
                val bRow = L.tBoard[r0][f]
                val aRow = L.tAlight[r0][f]
                if (trip < 0 || bRow < 0 || aRow < 0) break
                legs.add(RawLeg(false, trip, bRow, aRow))
                s = data.rowStation[bRow]
                kk = r0 - 1
            } else {
                break
            }
        }
        legs.reverse()
        return legs
    }

    private fun signature(data: SearchData, raw: List<RawLeg>): String {
        val sb = StringBuilder()
        for (leg in raw) {
            if (leg.isWalk) {
                sb.append('w').append(leg.a).append('-').append(leg.b).append(';')
            } else {
                sb.append('b').append(data.tripNo[leg.a]).append(':').append(data.rowDep[leg.b]).append(';')
            }
        }
        return sb.toString()
    }

    private fun legInfo(tripNo: Long, seq: Int): LegInfo? {
        val key = (tripNo shl 16) or (seq.toLong() and 0xFFFFL)
        if (legInfoCache.containsKey(key)) return legInfoCache[key]

        var info: LegInfo? = null
        // stops テーブルに一部 stop_id が未登録でもレコードが消えないよう LEFT JOIN stops に変更
        db.rawQuery(
            "SELECT t.route_id, r.operator, r.name, r.color, COALESCE(st.headsign, t.headsign), s.platform, $trainTypeColumn " +
                    "FROM stop_times st JOIN trips t ON t.trip_no = st.trip " +
                    "JOIN routes r ON r.route_id = t.route_id LEFT JOIN stops s ON s.stop_id = st.stop_id " +
                    "WHERE st.trip = $tripNo AND st.seq = $seq",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                val routeId = c.getString(0) ?: ""
                val rawLineName = c.getString(2) ?: ""
                val platform: String? = c.getString(5)
                val rawColor = c.getInt(3)
                val opLabel = shortenLabel(c.getString(1) ?: "", 6)
                val lColor = when {
                    routeId == "JR_CHUO_EXT:CHUO_LTD_EXP" || (rawLineName.contains("中央") && rawLineName.contains("特急")) -> 0xFF7E22CEL
                    rawColor != 0 -> 0xFF000000L or rawColor.toLong()
                    opLabel.contains("バス") -> 0xFF0284C7L
                    else -> 0xFF2563EBL
                }
                info = LegInfo(
                    routeId = routeId,
                    operatorLabel = opLabel,
                    lineName = shortenLabel(rawLineName, 8),
                    lineColor = lColor,
                    headsign = tidyHeadsignText(c.getString(4) ?: ""),
                    platform = if (platform.isNullOrBlank() || platform == "0") "" else "${platform}番のりば",
                    trainType = c.getString(6) ?: ""
                )
            }
        }
        legInfoCache[key] = info
        return info
    }

    // 運賃(路線 × 乗る乗り場 × 降りる乗り場)。データが無いとき(JRなど)は null
    private fun fareOf(routeId: String, fromStop: String, toStop: String): Int? {
        val key = "$routeId|$fromStop|$toStop"
        if (fareCache.containsKey(key)) return fareCache[key]

        var price: Int? = null
        runCatching {
            db.rawQuery(
                "SELECT f.price FROM fares f WHERE f.route_id = ? " +
                        "AND f.from_zone = (SELECT zone FROM stops WHERE stop_id = ?) " +
                        "AND f.to_zone = (SELECT zone FROM stops WHERE stop_id = ?)",
                arrayOf(routeId, fromStop, toStop)
            ).use { c ->
                if (c.moveToFirst()) price = c.getInt(0)
            }
        }
        fareCache[key] = price
        return price
    }

    private fun buildItinerary(data: SearchData, raw: List<RawLeg>, base: LocalDateTime): Itinerary? {
        val legs = ArrayList<RouteLeg>()
        val keyParts = ArrayList<String>()
        var rideCount = 0
        var firstRideDep: LocalDateTime? = null
        var lastRideArr: LocalDateTime? = null
        var firstWalkMin = 0

        // 乗車レグごとの運賃・営業キロ・特急料金・事業者通算用メタ情報
        data class LegFareMeta(
            val legIndex: Int,
            val isJr: Boolean,
            val jrKmDouble: Double,
            val isYamanote: Boolean,
            val isTrunk: Boolean,
            val individualFare: Int?,
            val ltdExpSurcharge: Int = 0,
            val opBucket: Int = OP_OTHER,
            val routeId: String = "",
            val boardStopId: String? = null,
            val alightStopId: String? = null
        )
        val rideFareMetas = ArrayList<LegFareMeta>()

        for ((i, leg) in raw.withIndex()) {
            if (leg.isWalk) {
                val from = net.stations[leg.a]
                val to = net.stations[leg.b]
                val m = distanceMeters(from, to)
                // 同じ駅の中(同じグループまたは同名駅)での構内移動は、徒歩の区間として出さない
                if ((from.group == to.group || normalizeStationTitle(from.name) == normalizeStationTitle(to.name)) && m < SAME_STATION_WALK_M) continue
                val min = (walkSec(m) / 60.0).roundToInt().coerceAtLeast(1)
                if (i == 0) firstWalkMin = min
                legs.add(
                    RouteLeg(
                        isWalk = true, fromName = from.name, toName = to.name,
                        walkMinutes = min, walkMeters = m,
                        path = listOf(Pair(from.lat, from.lon), Pair(to.lat, to.lon))
                    )
                )
                keyParts.add("w")
            } else {
                val info = legInfo(data.tripNo[leg.a], data.rowSeq[leg.b]) ?: return null
                val fromSt = data.rowStation[leg.b]
                val toSt = data.rowStation[leg.c]
                val fromStName = net.stations[fromSt].name
                val toStName = net.stations[toSt].name
                val legStations = (leg.b..leg.c).map { r -> net.stations[data.rowStation[r]] }
                val fromStop = stopIdOf(data.tripNo[leg.a], data.rowSeq[leg.b])
                val toStop = stopIdOf(data.tripNo[leg.a], data.rowSeq[leg.c])
                var fare = if (fromStop != null && toStop != null) fareOf(info.routeId, fromStop, toStop) else null
                val isJr = JrFareCalculator.isJrRoute(info.routeId, info.operatorLabel)
                var jrKmDouble = 0.0
                var isYm = false
                var isTrunk = false
                var surcharge = 0
                var legFareNote: String? = null

                if (isJr) {
                    jrKmDouble = JrFareCalculator.resolveKilo(fromStName, toStName, info.lineName)
                        ?: JrFareCalculator.estimateOperatingKmDouble(legStations)
                    val jrKmCeil = ceil(jrKmDouble).toInt().coerceAtLeast(1)
                    isYm = JrFareCalculator.isAllYamanote(legStations)
                    isTrunk = JrFareCalculator.includesTrunkSection(legStations)

                    val combinedType = "${info.lineName} ${info.trainType}"
                    val ltdExp = JrFareCalculator.calculateLimitedExpressSurcharge(fromStName, toStName, combinedType)
                    if (ltdExp != null) {
                        surcharge = ltdExp.reservedSeatFare
                        legFareNote = "指定席特急券+${ltdExp.reservedSeatFare}円(チケレス${ltdExp.ticketlessFare}円)"
                    }

                    val baseJrFare = JrFareCalculator.calculateFare(jrKmCeil, isYm, isTrunk)
                    fare = baseJrFare + surcharge
                }

                val dep = base.plusSeconds(data.rowDep[leg.b].toLong())
                val arr = base.plusSeconds(data.rowArr[leg.c].toLong())
                if (firstRideDep == null) firstRideDep = dep
                lastRideArr = arr
                rideCount++

                val legIdx = legs.size
                val opBucket = resolveOperatorBucket(info.routeId, info.operatorLabel, info.lineName)
                rideFareMetas.add(
                    LegFareMeta(
                        legIndex = legIdx,
                        isJr = isJr,
                        jrKmDouble = jrKmDouble,
                        isYamanote = isYm,
                        isTrunk = isTrunk,
                        individualFare = fare,
                        ltdExpSurcharge = surcharge,
                        opBucket = opBucket,
                        routeId = info.routeId,
                        boardStopId = fromStop,
                        alightStopId = toStop
                    )
                )

                val baseDepSec = data.rowDep[leg.b]
                val stopArrMins = (leg.b..leg.c).mapIndexed { idx, r ->
                    if (idx == 0) 0 else ((data.rowArr[r] - baseDepSec) / 60.0).roundToInt().coerceAtLeast(idx)
                }
                val tripEndRow = (data.tripFirst[leg.a + 1] - 1).coerceAtLeast(leg.c)
                val fullTripRows = (leg.b..tripEndRow).toList()
                val fullTripStations = fullTripRows.map { r -> net.stations[data.rowStation[r]] }
                val fullTripMins = fullTripRows.mapIndexed { idx, r ->
                    if (idx == 0) 0 else ((data.rowArr[r] - baseDepSec) / 60.0).roundToInt().coerceAtLeast(idx)
                }
                val nextStopOnLeg = legStations.getOrNull(1)?.name ?: toStName
                val effectiveHeadsign = YamanoteHeadsignResolver.resolveHeadsign(
                    lineName = info.lineName,
                    routeId = info.routeId,
                    rawHeadsign = info.headsign,
                    currentStation = fromStName,
                    nextStation = nextStopOnLeg
                )
                val cleanHs = effectiveHeadsign.removeSuffix("行").removeSuffix("ゆき").removeSuffix("方面").trim()
                val hsKana = YamanoteHeadsignResolver.aspectBodyHiragana(effectiveHeadsign) ?: if (cleanHs.isNotEmpty()) {
                    net.stations.firstOrNull { it.name == cleanHs }?.kana
                        ?: fullTripStations.lastOrNull()?.takeIf { it.name == cleanHs || cleanHs.contains(it.name) }?.kana
                        ?: net.stations.firstOrNull { it.name.isNotEmpty() && cleanHs.startsWith(it.name) }?.kana
                        ?: ""
                } else ""

                val currentTripNo = data.tripNo[leg.a]
                val isNtBus = NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute(info.routeId, info.operatorLabel, info.lineName)
                val isJrEast = !isNtBus && JrEastRealtimeManager.isJrEastRoute(info.routeId, info.operatorLabel, info.lineName)
                val isPrivateOdpt = !isNtBus && !isJrEast && OdptPrivateRailRealtimeManager.isPrivateOdptRoute(info.routeId, info.operatorLabel)
                val isBusLeg = isNtBus || info.operatorLabel.contains("バス") || info.lineName.contains("バス")
                val currentNow = LocalDateTime.now()
                val rawSchedDep = base.plusSeconds(data.rowDep[leg.b].toLong())
                val rt = when {
                    isNtBus -> NishiTokyoBusRealtimeManager.resolveDepartureRealtime(
                        db = db,
                        tripNo = currentTripNo,
                        seq = data.rowSeq[leg.b],
                        routeId = info.routeId,
                        operator = info.operatorLabel,
                        lineName = info.lineName,
                        headsign = info.headsign,
                        scheduledTime = rawSchedDep,
                        now = currentNow
                    )
                    isJrEast -> JrEastRealtimeManager.resolveDepartureRealtime(
                        db = db,
                        tripNo = currentTripNo,
                        seq = data.rowSeq[leg.b],
                        routeId = info.routeId,
                        operator = info.operatorLabel,
                        lineName = info.lineName,
                        headsign = info.headsign,
                        scheduledTime = rawSchedDep,
                        now = currentNow
                    )
                    isPrivateOdpt -> OdptPrivateRailRealtimeManager.resolveDepartureRealtime(
                        db = db,
                        tripNo = currentTripNo,
                        seq = data.rowSeq[leg.b],
                        routeId = info.routeId,
                        operator = info.operatorLabel,
                        lineName = info.lineName,
                        headsign = info.headsign,
                        trainType = info.trainType,
                        scheduledTime = rawSchedDep,
                        now = currentNow
                    )
                    else -> null
                }
                val ntDelaySec = rt?.delaySeconds ?: when {
                    isNtBus -> NishiTokyoBusRealtimeManager.getTripDelaySeconds(db, currentTripNo, currentNow)
                    isJrEast -> JrEastRealtimeManager.getTripDelaySeconds(db, currentTripNo, currentNow)
                    isPrivateOdpt -> OdptPrivateRailRealtimeManager.getTripDelaySeconds(db, currentTripNo, currentNow, data.rowSeq[leg.b], rawSchedDep)
                    else -> 0
                }
                val ntDelayMin = (ntDelaySec / 60.0).roundToInt()
                val isRtLeg = isNtBus || ((isJrEast || isPrivateOdpt) && rt != null)
                val schedDep = if (isRtLeg) dep.minusSeconds(ntDelaySec.toLong()) else null
                val schedArr = if (isRtLeg) arr.minusSeconds(ntDelaySec.toLong()) else null
                val rtStatus = rt?.vehicleStatusText.orEmpty()

                val resolvedBoardPlatform = PlatformAndCarResolver.resolvePlatform(
                    stationName = fromStName,
                    lineName = info.lineName,
                    headsign = effectiveHeadsign,
                    rawPlatform = info.platform,
                    isBus = isBusLeg,
                    seq = data.rowSeq[leg.b],
                    tripNo = currentTripNo,
                    time = dep,
                    trainType = info.trainType,
                    fromName = fromStName,
                    toName = toStName
                )
                val resolvedAlightPlatform = PlatformAndCarResolver.resolvePlatform(
                    stationName = toStName,
                    lineName = info.lineName,
                    headsign = effectiveHeadsign,
                    rawPlatform = null,
                    isBus = isBusLeg,
                    seq = data.rowSeq[leg.c],
                    tripNo = currentTripNo,
                    time = arr,
                    trainType = info.trainType,
                    fromName = fromStName,
                    toName = toStName
                )

                legs.add(
                    RouteLeg(
                        isWalk = false,
                        fromName = fromStName,
                        toName = toStName,
                        depTime = dep,
                        arrTime = arr,
                        operatorLabel = info.operatorLabel,
                        lineName = info.lineName,
                        lineColor = info.lineColor,
                        headsign = effectiveHeadsign,
                        platform = resolvedBoardPlatform,
                        trainType = info.trainType,
                        fare = fare,
                        fareNote = legFareNote,
                        path = (leg.b..leg.c).map { r ->
                            val st = net.stations[data.rowStation[r]]
                            Pair(st.lat, st.lon)
                        },
                        intermediateStops = legStations.map { it.name },
                        stopCoords = legStations.map { Pair(it.lat, it.lon) },
                        stopKanas = legStations.map { it.kana },
                        stopArrMinutes = stopArrMins,
                        headsignKana = hsKana,
                        tripRemainingStops = fullTripStations.map { it.name },
                        tripRemainingKanas = fullTripStations.map { it.kana },
                        tripRemainingMinutes = fullTripMins,
                        arrivalPlatform = resolvedAlightPlatform,
                        tripNo = currentTripNo,
                        isRealtime = isRtLeg,
                        delayMinutes = ntDelayMin,
                        scheduledDepTime = schedDep,
                        scheduledArrTime = schedArr,
                        realtimeStatusText = rtStatus
                    )
                )
                keyParts.add("${info.routeId}>$fromSt>$toSt")
            }
        }
        val dep0 = firstRideDep ?: return null
        val lastArr = lastRideArr ?: return null
        val tail = raw.last()
        val arrival = if (tail.isWalk) base.plusSeconds(tail.c.toLong()) else lastArr

        // 旅程全体の運賃計算（JR連続乗車時の通算運賃 ＋ 同一私鉄・地下鉄内の乗換通算運賃を適用）
        var totalFare = 0
        var fareUnknown = false
        val currentJrGroup = ArrayList<LegFareMeta>()
        val currentPrivateGroup = ArrayList<LegFareMeta>()

        fun flushJrGroup() {
            if (currentJrGroup.isEmpty()) return
            if (currentJrGroup.size == 1) {
                val single = currentJrGroup[0]
                if (single.individualFare != null) {
                    totalFare += single.individualFare
                } else {
                    fareUnknown = true
                }
            } else {
                val totalKmExact = currentJrGroup.sumOf { it.jrKmDouble }
                val totalKmCeil = ceil(totalKmExact).toInt().coerceAtLeast(1)
                val allYm = currentJrGroup.all { it.isYamanote }
                val anyTrunk = currentJrGroup.any { it.isTrunk }
                val totalSurcharge = currentJrGroup.sumOf { it.ltdExpSurcharge }
                val throughFare = JrFareCalculator.calculateFare(totalKmCeil, allYm, anyTrunk) + totalSurcharge
                totalFare += throughFare
                for (item in currentJrGroup) {
                    val original = legs[item.legIndex]
                    val note = if (original.fareNote != null) "${original.fareNote} · JR通算" else "JR通算"
                    legs[item.legIndex] = original.copy(fareNote = note)
                }
            }
            currentJrGroup.clear()
        }

        fun flushPrivateGroup() {
            if (currentPrivateGroup.isEmpty()) return
            if (currentPrivateGroup.size == 1) {
                val single = currentPrivateGroup[0]
                if (single.individualFare != null) {
                    totalFare += single.individualFare
                } else {
                    fareUnknown = true
                }
            } else {
                val first = currentPrivateGroup.first()
                val last = currentPrivateGroup.last()
                val bStop = first.boardStopId
                val aStop = last.alightStopId
                // 同一私鉄・地下鉄（例: 京王高尾線 高尾→北野 ＋ 京王線 北野→新宿）の通し運賃を fares テーブルから解決
                val throughFare = if (bStop != null && aStop != null) {
                    fareOf(first.routeId, bStop, aStop) ?: fareOf(last.routeId, bStop, aStop)
                } else null
                if (throughFare != null && throughFare > 0) {
                    totalFare += throughFare
                    val opShort = operatorBucketShortLabel(first.opBucket).ifBlank { "同一社局" }
                    for (item in currentPrivateGroup) {
                        val original = legs[item.legIndex]
                        val note = if (original.fareNote != null) "${original.fareNote} · ${opShort}通算" else "${opShort}通算"
                        legs[item.legIndex] = original.copy(fareNote = note)
                    }
                } else {
                    for (item in currentPrivateGroup) {
                        if (item.individualFare != null) {
                            totalFare += item.individualFare
                        } else {
                            fareUnknown = true
                        }
                    }
                }
            }
            currentPrivateGroup.clear()
        }

        var prevRideLegIdx: Int? = null
        for (meta in rideFareMetas) {
            val isDirectConsecutive = prevRideLegIdx != null && (meta.legIndex == prevRideLegIdx + 1)
            val isInStationWalkTransfer = prevRideLegIdx != null &&
                    meta.legIndex == prevRideLegIdx + 2 &&
                    legs.getOrNull(prevRideLegIdx + 1)?.let { it.isWalk && it.walkMeters <= 600 } == true
            val isConsecutive = isDirectConsecutive || isInStationWalkTransfer
            if (meta.isJr) {
                flushPrivateGroup()
                if (currentJrGroup.isNotEmpty() && !isConsecutive) {
                    flushJrGroup()
                }
                currentJrGroup.add(meta)
            } else if (meta.opBucket != OP_OTHER && meta.opBucket != OP_BUS) {
                flushJrGroup()
                val samePrivateOp = currentPrivateGroup.isNotEmpty() &&
                        currentPrivateGroup.last().opBucket == meta.opBucket &&
                        isConsecutive
                if (currentPrivateGroup.isNotEmpty() && !samePrivateOp) {
                    flushPrivateGroup()
                }
                currentPrivateGroup.add(meta)
            } else {
                flushJrGroup()
                flushPrivateGroup()
                if (meta.individualFare != null) {
                    totalFare += meta.individualFare
                } else {
                    fareUnknown = true
                }
            }
            prevRideLegIdx = meta.legIndex
        }
        flushJrGroup()
        flushPrivateGroup()

        return Itinerary(
            legs = legs,
            departure = dep0.minusMinutes(firstWalkMin.toLong()),
            arrival = arrival,
            transfers = rideCount - 1,
            fare = if (fareUnknown) null else totalFare,
            knownFare = totalFare,
            routeKey = keyParts.joinToString("|")
        )
    }

    private val transitRouteQueryCache = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, List<Itinerary>>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Itinerary>>?): Boolean = size > 20
        }
    )

    // 出発地→目的地の経路の候補を集める(並べ替えは rank で行う)。時間のかかる処理なので裏のスレッドで呼ぶこと
    fun findRoutes(originId: String, destId: String, now: LocalDateTime, avoidPaidTrains: Boolean = false): List<Itinerary> {
        val o = net.index[originId] ?: return emptyList()
        val d = net.index[destId] ?: return emptyList()
        val originSt = net.stations[o]
        val destSt = net.stations[d]
        val originGroup = originSt.group
        val destGroup = destSt.group
        if (originGroup == destGroup) return emptyList()

        // 1分単位のキャッシュキー（「1本後 ▶」操作で同じキャッシュに当たらないようにする）
        val cacheKey = "$originGroup>$destGroup@${now.toLocalDate()}T${now.hour}:${now.minute}|$avoidPaidTrains"
        transitRouteQueryCache[cacheKey]?.let { return it }

        // グループ所属駅に加え、正規化駅名が同じで近接している全ホーム・全事業者駅も出発・到着候補に含める
        val originNorm = normalizeStationTitle(originSt.name)
        val destNorm = normalizeStationTitle(destSt.name)
        val originSet = LinkedHashSet<Int>()
        val destSet = LinkedHashSet<Int>()
        (net.members[originGroup] ?: intArrayOf(o)).forEach { originSet.add(it) }
        (net.members[destGroup] ?: intArrayOf(d)).forEach { destSet.add(it) }
        for (idx in net.stations.indices) {
            val st = net.stations[idx]
            val stNorm = normalizeStationTitle(st.name)
            if (stNorm == originNorm && calcDistanceMeters(st.lat, st.lon, originSt.lat, originSt.lon) <= 1200) {
                originSet.add(idx)
            }
            if (stNorm == destNorm && calcDistanceMeters(st.lat, st.lon, destSt.lat, destSt.lon) <= 1200) {
                destSet.add(idx)
            }
        }
        val origins = originSet.toIntArray()
        val dests = destSet.toIntArray()

        val data = loadData(now, avoidPaidTrains)
        val base = now.toLocalDate().atStartOfDay()
        val startBase = now.toLocalTime().toSecondOfDay()
        val seen = HashSet<String>()
        val result = ArrayList<Itinerary>()
        val tripCount = data.tripNo.size

        fun collectFromPass(offsets: IntArray, excluded: BooleanArray?): List<List<RawLeg>> {
            val collectedRaw = ArrayList<List<RawLeg>>()
            for (offMin in offsets) {
                for (raw in search(data, origins, dests, startBase + offMin * 60, excluded)) {
                    collectedRaw.add(raw)
                    if (!seen.add(signature(data, raw))) continue
                    buildItinerary(data, raw, base)?.let { result.add(it) }
                }
            }
            return collectedRaw
        }

        fun dominantOpBucketOf(rawList: List<List<RawLeg>>): Int {
            val bestRaw = rawList.firstOrNull { legs -> legs.any { !it.isWalk } } ?: return OP_OTHER
            val durationByOp = HashMap<Int, Int>()
            for (leg in bestRaw) {
                if (leg.isWalk) continue
                val op = data.tripOpBucket[leg.a]
                if (op != OP_OTHER && op != OP_BUS) {
                    val dur = (data.rowArr[leg.c] - data.rowDep[leg.b]).coerceAtLeast(60)
                    durationByOp[op] = (durationByOp[op] ?: 0) + dur
                }
            }
            return durationByOp.maxByOrNull { it.value }?.key ?: OP_OTHER
        }

        fun dominantRouteIdxOf(rawList: List<List<RawLeg>>): Int {
            val bestRaw = rawList.firstOrNull { legs -> legs.any { !it.isWalk } } ?: return 0
            var bestRoute = 0
            var bestDur = -1
            for (leg in bestRaw) {
                if (leg.isWalk) continue
                val dur = (data.rowArr[leg.c] - data.rowDep[leg.b]).coerceAtLeast(0)
                if (dur > bestDur) {
                    bestDur = dur
                    bestRoute = data.tripRouteIdx[leg.a]
                }
            }
            return bestRoute
        }

        // 1. 標準最速パス（全路線・全事業者対象）
        val pass1Raw = collectFromPass(RUN_OFFSETS_MIN, excluded = null)

        // 2. 別事業者・代替ルート探索パス（例: 高尾〜新宿でJR中央線が最速のとき、JRを除外して京王線410円ルートを自動発見）
        val primaryOp = dominantOpBucketOf(pass1Raw)
        var secondOp = OP_OTHER
        if (primaryOp != OP_OTHER && tripCount > 0) {
            val excludeOp1 = BooleanArray(tripCount) { data.tripOpBucket[it] == primaryOp }
            val pass2Raw = collectFromPass(intArrayOf(0, 15), excluded = excludeOp1)
            secondOp = dominantOpBucketOf(pass2Raw)

            // 3. 第3事業者探索パス（例: 新宿〜横浜でJR・東急以外の小田急/相鉄、渋谷〜上野でJR・メトロ以外の都営等）
            if (secondOp != OP_OTHER && secondOp != primaryOp) {
                val excludeOp12 = BooleanArray(tripCount) {
                    val b = data.tripOpBucket[it]
                    b == primaryOp || b == secondOp
                }
                collectFromPass(intArrayOf(0), excluded = excludeOp12)
            }
        }

        // 4. 同一事業者内の別路線・乗換代替パス（例: 埼京線 vs 山手線、中央線快速 vs 途中から京王線乗換）
        val primaryRouteIdx = dominantRouteIdxOf(pass1Raw)
        if (primaryRouteIdx > 0 && tripCount > 0) {
            val excludeRoute1 = BooleanArray(tripCount) { data.tripRouteIdx[it] == primaryRouteIdx }
            collectFromPass(intArrayOf(0), excluded = excludeRoute1)
        }

        transitRouteQueryCache[cacheKey] = result
        return result
    }

    // 候補から、指定の順で上位3件を選ぶ(同じ路線の組み合わせは1件にまとめる)
    fun rank(all: List<Itinerary>, mode: SortMode): List<Itinerary> = RouteSearcher.rank(all, mode)

    // 鉄道区間の駅間を Catmull-Rom スプライン曲線で補間し、滑らかな線路パスを生成(直線結びを解消)
    fun smoothRailPath(rawStations: List<Pair<Double, Double>>): List<Pair<Double, Double>> =
        RouteSearcher.smoothRailPath(rawStations)

    // バス路線区間の停留所間を道路ネットワークに沿って補間し、道なりの折れ線を生成
    fun interpolateBusLegPath(
        rawPath: List<Pair<Double, Double>>,
        roadRouter: RoadRouter
    ): List<Pair<Double, Double>> {
        if (rawPath.size < 2) return rawPath
        val result = ArrayList<Pair<Double, Double>>(rawPath.size * 4)
        var uncachedCalls = 0
        for (i in 0 until rawPath.size - 1) {
            val p1 = rawPath[i]
            val p2 = rawPath[i + 1]
            val key = coordPairKey(p1, p2)
            val cached = busSegmentCache[key]
            val segPoints = if (cached != null) {
                cached
            } else if (uncachedCalls < 120) {
                uncachedCalls++
                val roadRes = runCatching {
                    roadRouter.route(p1.first, p1.second, p2.first, p2.second, TravelMode.TRANSIT)
                }.getOrNull()
                val pts = if (roadRes != null && roadRes.path.size >= 2) roadRes.path else listOf(p1, p2)
                busSegmentCache[key] = pts
                pts
            } else {
                listOf(p1, p2)
            }

            if (result.isEmpty()) {
                result.addAll(segPoints)
            } else {
                for (k in 1 until segPoints.size) {
                    result.add(segPoints[k])
                }
            }
        }
        return result
    }

    // 駅名と座標から最も適切な StationEntry を解決（「古河駅」→「古河」などの正規化一致を優先し、バス停への誤マッチを防止）
    private fun resolveBestStation(
        targetName: String,
        targetLat: Double,
        targetLon: Double,
        explicitStationId: String? = null
    ): StationEntry? {
        if (!explicitStationId.isNullOrBlank()) {
            net.index[explicitStationId]?.let { return net.stations[it] }
        }
        if (targetName.isNotEmpty() && targetName != "現在地" && targetName != "目的地") {
            val normTarget = normalizeStationTitle(targetName)
            // 1. 正規化駅名が完全一致し、かつ座標が2.5km以内の駅を最優先（遠方の同名・類似駅への誤吸着を防止）
            val exactMatches = net.stations.filter {
                (it.name == targetName || normalizeStationTitle(it.name) == normTarget) &&
                        calcDistanceMeters(it.lat, it.lon, targetLat, targetLon) <= 2500
            }
            if (exactMatches.isNotEmpty()) {
                return exactMatches.minByOrNull { calcDistanceMeters(it.lat, it.lon, targetLat, targetLon) }
            }
            // 2. 1.5km以内の部分一致駅
            val nearPartial = net.stations.filter {
                val normSt = normalizeStationTitle(it.name)
                normSt.isNotEmpty() && (normTarget.contains(normSt) || normSt.contains(normTarget)) &&
                        calcDistanceMeters(it.lat, it.lon, targetLat, targetLon) <= 1500
            }.minByOrNull { calcDistanceMeters(it.lat, it.lon, targetLat, targetLon) }
            if (nearPartial != null) return nearPartial
        }
        return nearestStation(targetLat, targetLon)
    }

    // 任意の座標（現在地など）から任意の座標（長押し地点など）への経路を探す。
    fun findRoutesBetweenCoordinates(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        now: LocalDateTime,
        destName: String = "目的地",
        originName: String = "現在地",
        travelMode: TravelMode = TravelMode.WALK,
        timeType: TimeTargetType = TimeTargetType.DEPART,
        roadRouter: RoadRouter? = null,
        railRouter: RailRouter? = null,
        avoidPaidTrains: Boolean = false,
        originStationId: String? = null,
        destStationId: String? = null,
        sortMode: SortMode = SortMode.FASTEST
    ): List<Itinerary> {
        val crowDistM = calcDistanceMeters(originLat, originLon, destLat, destLon)

        fun directFallback(mode: TravelMode = travelMode): Itinerary {
            val isBike = mode == TravelMode.BICYCLE
            val modeLabel = if (isBike) "自転車" else "徒歩"
            val roadResult = runCatching {
                roadRouter?.route(originLat, originLon, destLat, destLon, mode)
            }.getOrNull()
            val directMeters = roadResult?.distanceMeters ?: crowDistM
            val directDurationMin = roadResult?.durationMinutes ?: travelDurationMinutes(directMeters, mode)
            val directPath = roadResult?.path ?: listOf(Pair(originLat, originLon), Pair(destLat, destLon))
            val directLeg = RouteLeg(
                isWalk = true,
                fromName = originName,
                toName = destName,
                walkMinutes = directDurationMin,
                walkMeters = directMeters,
                lineName = modeLabel,
                trainType = modeLabel,
                path = directPath
            )
            return Itinerary(
                legs = listOf(directLeg),
                departure = now,
                arrival = now.plusMinutes(directDurationMin.toLong()),
                transfers = 0,
                fare = 0,
                knownFare = 0,
                routeKey = if (isBike) "bike_direct" else "walk_direct",
                isDestStation = false
            )
        }

        if (travelMode == TravelMode.WALK || travelMode == TravelMode.BICYCLE) {
            return listOf(directFallback(travelMode))
        }

        return try {
            val originSt = resolveBestStation(originName, originLat, originLon, originStationId)
            val destSt = resolveBestStation(destName, destLat, destLon, destStationId)

            if (originSt == null || destSt == null) {
                return emptyList()
            }

            val normOriginName = normalizeStationTitle(originName)
            val normOriginSt = normalizeStationTitle(originSt.name)
            val isOriginStation = originStationId != null || (originName.isNotEmpty() && originName != "現在地" && (
                normOriginSt == normOriginName ||
                originName.endsWith("駅") ||
                originName.endsWith("停留所") ||
                originName.endsWith("のりば")
            ))
            val normDestName = normalizeStationTitle(destName)
            val normDestSt = normalizeStationTitle(destSt.name)
            val isDestStation = destStationId != null || (destName.isNotEmpty() && (
                normDestSt == normDestName ||
                destName.endsWith("駅") ||
                destName.endsWith("停留所") ||
                destName.endsWith("のりば")
            ))

            val rawOriginWalkM = calcDistanceMeters(originLat, originLon, originSt.lat, originSt.lon)
            val originWalkMeters = if (isOriginStation || rawOriginWalkM <= 40) 0 else rawOriginWalkM
            val originWalkMin = if (originWalkMeters > 40) walkDurationMinutes(originWalkMeters) else 0

            val rawDestWalkM = calcDistanceMeters(destSt.lat, destSt.lon, destLat, destLon)
            val destWalkMeters = if (isDestStation || rawDestWalkM <= 40) 0 else rawDestWalkM
            val destWalkMin = if (destWalkMeters > 40) walkDurationMinutes(destWalkMeters) else 0

            val transitSearchTime = now.plusMinutes(originWalkMin.toLong())

            val transitRoutes = if (originSt.group != destSt.group) {
                val found = if (timeType == TimeTargetType.ARRIVE) {
                    // 到着時刻指定: 降車後徒歩時間を差し引いた駅到着期限に対し、複数オフセットから直前に間に合う便を網羅探索
                    val targetStationArr = now.minusMinutes(destWalkMin.toLong())
                    val estRideMin = ((crowDistM / 1000.0) * 2.5).toLong().coerceIn(20L, 180L)
                    val probeOffsets = listOf(
                        estRideMin + 90L,
                        estRideMin + 45L,
                        estRideMin + 15L,
                        (estRideMin - 10L).coerceAtLeast(15L),
                        15L
                    ).distinct().sortedDescending()
                    val pool = LinkedHashMap<String, Itinerary>()
                    for (offMin in probeOffsets) {
                        val probeStart = targetStationArr.minusMinutes(offMin)
                        for (cand in findRoutes(originSt.id, destSt.id, probeStart, avoidPaidTrains)) {
                            val key = "${cand.routeKey}@${cand.departure}@${cand.arrival}"
                            pool.putIfAbsent(key, cand)
                        }
                    }
                    val allCandidates = pool.values.toList()
                    val onTime = allCandidates.filter { !it.arrival.isAfter(targetStationArr.plusSeconds(30)) }
                    if (onTime.isNotEmpty()) {
                        onTime.sortedWith(compareByDescending<Itinerary> { it.arrival }.thenByDescending { it.departure })
                    } else {
                        allCandidates.sortedBy { it.arrival }.take(3)
                    }
                } else {
                    findRoutes(originSt.id, destSt.id, transitSearchTime, avoidPaidTrains)
                }

                // 終電後などの時間帯で便が見つからない場合: 翌朝の始発時間帯(04:30〜)から自動探索
                if (found.isEmpty() && timeType == TimeTargetType.DEPART) {
                    val baseDate = if (transitSearchTime.hour < 4) transitSearchTime.toLocalDate() else transitSearchTime.toLocalDate().plusDays(1)
                    var morningCandidates = findRoutes(originSt.id, destSt.id, baseDate.atTime(4, 30), avoidPaidTrains)
                    if (morningCandidates.isEmpty()) {
                        morningCandidates = findRoutes(originSt.id, destSt.id, baseDate.atTime(6, 0), avoidPaidTrains)
                    }
                    morningCandidates.map { it.copy(isNextDayFirstTrain = true) }
                } else {
                    found
                }
            } else {
                emptyList()
            }

            val results = ArrayList<Itinerary>()
            val seenKeys = HashSet<String>()

            val originBoardCoord = Pair(originSt.lat, originSt.lon)
            val originWalkRoad = if (originWalkMeters > 40 && roadRouter != null) {
                runCatching {
                    roadRouter.route(originLat, originLon, originBoardCoord.first, originBoardCoord.second, TravelMode.WALK)
                }.getOrNull()
            } else null
            val actualOriginWalkPath = originWalkRoad?.path ?: listOf(Pair(originLat, originLon), originBoardCoord)
            val actualOriginWalkMeters = originWalkRoad?.distanceMeters ?: originWalkMeters
            val actualOriginWalkMin = originWalkRoad?.durationMinutes ?: originWalkMin

            val destAlightCoord = Pair(destSt.lat, destSt.lon)
            val destWalkRoad = if (destWalkMeters > 40 && roadRouter != null) {
                runCatching {
                    roadRouter.route(destAlightCoord.first, destAlightCoord.second, destLat, destLon, TravelMode.WALK)
                }.getOrNull()
            } else null
            val actualDestWalkPath = destWalkRoad?.path ?: listOf(destAlightCoord, Pair(destLat, destLon))
            val actualDestWalkMeters = destWalkRoad?.distanceMeters ?: destWalkMeters
            val actualDestWalkMin = destWalkRoad?.durationMinutes ?: destWalkMin

            for (itin in transitRoutes) {
                val newLegs = ArrayList<RouteLeg>()

                val firstLeg = itin.legs.firstOrNull()
                if (originWalkMeters > 40 && firstLeg != null) {
                    val boardStationName = firstLeg.fromName
                    newLegs.add(
                        RouteLeg(
                            isWalk = true,
                            fromName = originName,
                            toName = boardStationName,
                            walkMinutes = actualOriginWalkMin,
                            walkMeters = actualOriginWalkMeters,
                            path = actualOriginWalkPath
                        )
                    )
                }

                val rawTransitLegs = ArrayList(itin.legs)
                if (isDestStation && rawTransitLegs.isNotEmpty()) {
                    val lastL = rawTransitLegs.last()
                    if (lastL.isWalk && (lastL.toName == destSt.name || lastL.fromName == destSt.name || lastL.walkMeters < 350)) {
                        rawTransitLegs.removeAt(rawTransitLegs.lastIndex)
                    }
                }
                newLegs.addAll(rawTransitLegs)

                val lastLeg = rawTransitLegs.lastOrNull()
                if (destWalkMeters > 40 && lastLeg != null) {
                    val alightStationName = lastLeg.toName
                    newLegs.add(
                        RouteLeg(
                            isWalk = true,
                            fromName = alightStationName,
                            toName = destName,
                            walkMinutes = actualDestWalkMin,
                            walkMeters = actualDestWalkMeters,
                            path = actualDestWalkPath
                        )
                    )
                }

                val dep = if (originWalkMeters > 40 && actualOriginWalkMin > 0) itin.departure.minusMinutes(actualOriginWalkMin.toLong()) else itin.departure
                val arr = if (destWalkMeters > 40 && actualDestWalkMin > 0) itin.arrival.plusMinutes(actualDestWalkMin.toLong()) else itin.arrival

                val combined = itin.copy(
                    legs = newLegs,
                    departure = dep,
                    arrival = arr,
                    isDestStation = isDestStation
                )
                val dedupKey = if (timeType == TimeTargetType.ARRIVE) "${combined.routeKey}@${combined.departure}" else combined.routeKey
                if (seenKeys.add(dedupKey)) {
                    results.add(combined)
                }
            }

            val candidatesToInterpolate = if (timeType == TimeTargetType.ARRIVE) {
                // 到着指定では各ルート系統ごとの「指定時刻に最も近い遅い便」を残しつつ、早/安/楽の多様性とsortModeを反映
                val latestByCorridor = results.groupBy { it.routeKey }.values.map { grp ->
                    grp.maxWithOrNull(compareBy<Itinerary> { it.arrival }.thenBy { it.departure })!!
                }
                val diverseArrive = selectDiverseCandidates(latestByCorridor, sortMode, maxCount = 5)
                if (sortMode == SortMode.FASTEST) {
                    diverseArrive.sortedWith(compareByDescending<Itinerary> { it.arrival }.thenByDescending { it.departure })
                } else {
                    diverseArrive
                }
            } else {
                val diverse = selectDiverseCandidates(results, sortMode, maxCount = 5)
                if (diverse.isNotEmpty()) diverse else results.take(5)
            }

            val finalizedResults = candidatesToInterpolate.map { itin ->
                val interpolatedLegs = itin.legs.map { leg ->
                    if (leg.isWalk || leg.path.size < 2) {
                        leg
                    } else {
                        val isBus = BusRouter.isBusTransitLeg(
                            lineName = leg.lineName,
                            operatorLabel = leg.operatorLabel,
                            trainType = leg.trainType
                        )
                        if (isBus && roadRouter != null) {
                            val newPath = interpolateBusLegPath(leg.path, roadRouter)
                            leg.copy(path = newPath)
                        } else if (!isBus) {
                            val railPath = railRouter?.interpolateRailLegPath(leg.path, leg.lineName, leg.operatorLabel) ?: smoothRailPath(leg.path)
                            leg.copy(path = railPath)
                        } else {
                            leg
                        }
                    }
                }
                itin.copy(legs = interpolatedLegs)
            }

            finalizedResults
        } catch (e: Throwable) {
            android.util.Log.e("RouteSearch", "findRoutesBetweenCoordinates failed gracefully", e)
            emptyList()
        }
    }

    // 経由地を含む地点リスト間のルート探索 (例: [出発地, 経由地1, ..., 目的地])
    fun findRoutesWithWaypoints(
        waypoints: List<RouteWaypoint>,
        now: LocalDateTime,
        timeType: TimeTargetType = TimeTargetType.DEPART,
        roadRouter: RoadRouter? = null,
        railRouter: RailRouter? = null,
        avoidPaidTrains: Boolean = false,
        sortMode: SortMode = SortMode.FASTEST
    ): List<Itinerary> {
        if (waypoints.size < 2) return emptyList()
        if (waypoints.size == 2) {
            return findRoutesBetweenCoordinates(
                originLat = waypoints[0].lat,
                originLon = waypoints[0].lon,
                destLat = waypoints[1].lat,
                destLon = waypoints[1].lon,
                now = now,
                originName = waypoints[0].name,
                destName = waypoints[1].name,
                travelMode = TravelMode.TRANSIT,
                timeType = timeType,
                roadRouter = roadRouter,
                railRouter = railRouter,
                avoidPaidTrains = avoidPaidTrains,
                originStationId = waypoints[0].stationId,
                destStationId = waypoints[1].stationId,
                sortMode = sortMode
            )
        }

        return try {
            val segments = ArrayList<Itinerary>()
            var curTime = now
            for (i in 0 until waypoints.size - 1) {
                val pFrom = waypoints[i]
                val pTo = waypoints[i + 1]
                val segRoutes = findRoutesBetweenCoordinates(
                    originLat = pFrom.lat,
                    originLon = pFrom.lon,
                    destLat = pTo.lat,
                    destLon = pTo.lon,
                    now = curTime,
                    originName = pFrom.name,
                    destName = pTo.name,
                    travelMode = TravelMode.TRANSIT,
                    timeType = if (i == waypoints.size - 2) timeType else TimeTargetType.DEPART,
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    avoidPaidTrains = avoidPaidTrains,
                    originStationId = pFrom.stationId,
                    destStationId = pTo.stationId,
                    sortMode = sortMode
                )
                val best = selectDiverseCandidates(segRoutes, sortMode, maxCount = 1).firstOrNull() ?: segRoutes.firstOrNull()
                if (best == null) return emptyList()
                segments.add(best)
                curTime = best.arrival.plusMinutes(2)
            }

            val mergedLegs = ArrayList<RouteLeg>()
            var totalFare: Int? = 0
            var knownFare = 0
            var totalTransfers = 0
            val keyParts = ArrayList<String>()

            for ((idx, seg) in segments.withIndex()) {
                mergedLegs.addAll(seg.legs)
                totalTransfers += seg.transfers
                if (idx > 0) totalTransfers += 1
                if (seg.fare != null && totalFare != null) {
                    totalFare += seg.fare
                } else {
                    totalFare = null
                }
                knownFare += seg.knownFare
                keyParts.add(seg.routeKey)
            }

            val dep = segments.first().departure
            val arr = segments.last().arrival
            val isDestStation = segments.last().isDestStation

            listOf(
                Itinerary(
                    legs = mergedLegs,
                    departure = dep,
                    arrival = arr,
                    transfers = totalTransfers,
                    fare = totalFare,
                    knownFare = knownFare,
                    routeKey = keyParts.joinToString("||"),
                    isDestStation = isDestStation,
                    isNextDayFirstTrain = segments.any { it.isNextDayFirstTrain }
                )
            )
        } catch (e: Throwable) {
            android.util.Log.e("RouteSearch", "findRoutesWithWaypoints failed", e)
            emptyList()
        }
    }
}
