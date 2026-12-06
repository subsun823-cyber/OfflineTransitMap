package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * roads.db の road_class (1..8) に対応する道路環境種別
 */
enum class RoadEnvironmentType(
    val label: String,
    val shortLabel: String,
    val cautionHint: String?
) {
    MAJOR_ROAD("主要幹線", "幹線", "車通り多め・左側通行に注意"),
    MEDIUM_ROAD("都県道・中規模", "中規模", null),
    CYCLEWAY("専用自転車道", "自転車道", "サイクリングロード・走りやすい区間"),
    RESIDENTIAL("生活道路", "生活道路", "住宅街・見通しの悪い交差点と飛び出しに注意"),
    PEDESTRIAN_GREENWAY("歩行者道・緑道", "緑道", "歩行者優先・徐行して通行"),
    NARROW_ALLEY("細街路・路地", "細街路", "道幅狭め・一時停止と飛び出しに注意"),
    UNPAVED("未舗装路", "未舗装", "砂利や段差に注意"),
    STAIRS("階段（押し歩き）", "階段", "自転車から降りて押し歩きが必要"),
    UNKNOWN("一般道路", "一般道", null);

    companion object {
        fun fromRoadClass(rc: Int): RoadEnvironmentType = when (rc) {
            1 -> MAJOR_ROAD
            2 -> MEDIUM_ROAD
            3 -> CYCLEWAY
            4 -> RESIDENTIAL
            5 -> PEDESTRIAN_GREENWAY
            6 -> NARROW_ALLEY
            7 -> UNPAVED
            8 -> STAIRS
            else -> UNKNOWN
        }
    }
}

/**
 * 自転車走行時に重要な道路標識・注意ポイント
 */
enum class BicycleRoadSignKind(
    val icon: String,
    val label: String,
    val isWarning: Boolean
) {
    STOP_SIGN("🛑", "一時停止注意", true),
    LEVEL_CROSSING("🚂", "踏切あり", true),
    SCHOOL_ZONE("🚸", "スクールゾーン", true),
    STEEP_UPHILL("⛰️", "急な上り坂", true),
    STEEP_DOWNHILL("⚠️", "急な下り坂", true),
    DISMOUNT_STAIRS("🪜", "階段・押し歩き", true),
    UNPAVED_SURFACE("🪨", "未舗装・段差", true),
    PEDESTRIAN_PRIORITY("🚶", "歩行者優先", false),
    NARROW_RESIDENTIAL("🏘️", "生活道路・徐行", false),
    CYCLEWAY_PRIORITY("🚲", "自転車道", false)
}

data class BicycleRoadSign(
    val kind: BicycleRoadSignKind,
    val detail: String = ""
) {
    val displayText: String
        get() = if (detail.isNotBlank()) "${kind.icon} $detail" else "${kind.icon} ${kind.label}"
}

data class RouteElevationProfile(
    val totalAscentMeters: Int,
    val totalDescentMeters: Int,
    val minElevationMeters: Int,
    val maxElevationMeters: Int,
    val maxGradePercent: Double,
    val samples: List<Float>,
    val difficultyLabel: String
)

data class EnrichedBikeStep(
    val step: RoadNavStep,
    val roadEnv: RoadEnvironmentType,
    val elevationDeltaMeters: Int,
    val gradePercent: Double,
    val signs: List<BicycleRoadSign>,
    val guidanceHint: String?
)

data class BicycleRouteAnalysis(
    val elevation: RouteElevationProfile?,
    val steps: List<EnrichedBikeStep>,
    val roadClassSharePercent: Map<RoadEnvironmentType, Int>,
    val signCounts: Map<BicycleRoadSignKind, Int>
)

/**
 * 国土地理院 数値標高モデル (kanto_dem.bin.gz) の完全オフライン標高エンジン
 */
object OfflineElevationEngine {
    private class DemGrid(
        val rows: Int,
        val cols: Int,
        val minLat: Double,
        val maxLat: Double,
        val minLon: Double,
        val maxLon: Double,
        val scale: Double,
        val data: ShortArray
    ) {
        fun sample(lat: Double, lon: Double): Double? {
            if (lat < minLat || lat > maxLat || lon < minLon || lon > maxLon) return null
            val rFloat = (lat - minLat) / (maxLat - minLat) * (rows - 1)
            val cFloat = (lon - minLon) / (maxLon - minLon) * (cols - 1)
            val r0 = rFloat.toInt().coerceIn(0, rows - 1)
            val c0 = cFloat.toInt().coerceIn(0, cols - 1)
            val r1 = (r0 + 1).coerceAtMost(rows - 1)
            val c1 = (c0 + 1).coerceAtMost(cols - 1)
            val dr = (rFloat - r0).coerceIn(0.0, 1.0)
            val dc = (cFloat - c0).coerceIn(0.0, 1.0)

            val h00 = data[r0 * cols + c0].toDouble() / scale
            val h01 = data[r0 * cols + c1].toDouble() / scale
            val h10 = data[r1 * cols + c0].toDouble() / scale
            val h11 = data[r1 * cols + c1].toDouble() / scale

            val top = h00 * (1.0 - dc) + h01 * dc
            val bot = h10 * (1.0 - dc) + h11 * dc
            return top * (1.0 - dr) + bot * dr
        }
    }

    @Volatile
    private var cachedGrid: DemGrid? = null

    @Volatile
    private var loadAttempted: Boolean = false

    private fun ensureLoaded(context: Context): DemGrid? {
        cachedGrid?.let { return it }
        if (loadAttempted) return null
        synchronized(this) {
            cachedGrid?.let { return it }
            if (loadAttempted) return null
            loadAttempted = true
            try {
                context.assets.open("bootstrap/kanto_dem.bin.gz").use { raw ->
                    DataInputStream(BufferedInputStream(GZIPInputStream(raw), 32768)).use { dis ->
                        val magic = ByteArray(4)
                        dis.readFully(magic)
                        if (String(magic, Charsets.US_ASCII) != "KDEM") return null
                        val version = dis.readUnsignedShort()
                        if (version != 1) return null
                        val rows = dis.readUnsignedShort()
                        val cols = dis.readUnsignedShort()
                        val minLat = dis.readInt() / 1_000_000.0
                        val maxLat = dis.readInt() / 1_000_000.0
                        val minLon = dis.readInt() / 1_000_000.0
                        val maxLon = dis.readInt() / 1_000_000.0
                        val scale = dis.readUnsignedShort().coerceAtLeast(1).toDouble()
                        val total = rows * cols
                        val arr = ShortArray(total)
                        for (i in 0 until total) {
                            arr[i] = dis.readShort()
                        }
                        val grid = DemGrid(rows, cols, minLat, maxLat, minLon, maxLon, scale, arr)
                        cachedGrid = grid
                        return grid
                    }
                }
            } catch (e: Exception) {
                android.util.Log.w("OfflineElevationEngine", "Failed to load kanto_dem.bin.gz", e)
                return null
            }
        }
    }

    fun elevationMeters(context: Context, lat: Double, lon: Double): Double? {
        return ensureLoaded(context)?.sample(lat, lon)
    }

    /**
     * 標高サンプル列と区間距離列から起伏サマリーを計算（純粋Kotlin・単体テスト可能）
     */
    fun computeElevationProfile(
        elevations: List<Double>,
        segmentDistancesMeters: List<Int>
    ): RouteElevationProfile? {
        if (elevations.size < 2) return null

        // 小刻みなDEMノイズを抑えるため3点移動平均で平滑化
        val smoothed = DoubleArray(elevations.size) { i ->
            when (i) {
                0 -> elevations[0]
                elevations.lastIndex -> elevations[i]
                else -> (elevations[i - 1] + elevations[i] * 2.0 + elevations[i + 1]) * 0.25
            }
        }

        var totalAscent = 0.0
        var totalDescent = 0.0
        var minH = Double.MAX_VALUE
        var maxH = -Double.MAX_VALUE
        var maxGrade = 0.0

        for (h in smoothed) {
            if (h < minH) minH = h
            if (h > maxH) maxH = h
        }

        for (i in 1 until smoothed.size) {
            val dh = smoothed[i] - smoothed[i - 1]
            // 1.2m未満の微小な上下は無視してリアルな獲得標高を算出
            if (dh >= 1.2) totalAscent += dh
            else if (dh <= -1.2) totalDescent += -dh

            val distM = segmentDistancesMeters.getOrElse(i - 1) { 0 }
            if (distM >= 40) {
                val grade = (dh / distM.toDouble()) * 100.0
                if (abs(grade) > abs(maxGrade)) {
                    maxGrade = grade
                }
            }
        }

        val ascentInt = totalAscent.roundToInt()
        val descentInt = totalDescent.roundToInt()
        val difficulty = when {
            ascentInt >= 180 || maxGrade >= 8.0 -> "ヒルクライム"
            ascentInt >= 70 || maxGrade >= 5.0 -> "坂道あり"
            ascentInt >= 25 || maxGrade >= 3.0 -> "緩やかな起伏"
            else -> "ほぼ平坦"
        }

        // スパークライン用に最大48点にダウンサンプリング
        val targetPts = min(48, smoothed.size)
        val sparkSamples = ArrayList<Float>(targetPts)
        for (k in 0 until targetPts) {
            val idx = if (targetPts <= 1) 0 else ((k.toDouble() / (targetPts - 1)) * (smoothed.size - 1)).roundToInt()
            sparkSamples.add(smoothed[idx.coerceIn(0, smoothed.lastIndex)].toFloat())
        }

        return RouteElevationProfile(
            totalAscentMeters = ascentInt,
            totalDescentMeters = descentInt,
            minElevationMeters = minH.roundToInt(),
            maxElevationMeters = maxH.roundToInt(),
            maxGradePercent = (maxGrade * 10.0).roundToInt() / 10.0,
            samples = sparkSamples,
            difficultyLabel = difficulty
        )
    }
}

/**
 * 自転車ルートの「生活道路・道路種別」「標識・踏切・スクールゾーン」「起伏・勾配」を統合解析するエンリッチャー
 */
object BicycleRoadGuidanceEnricher {

    private data class HazardPoi(
        val name: String,
        val lat: Double,
        val lon: Double,
        val kind: String
    )

    fun analyzeRoute(
        context: Context,
        path: List<Pair<Double, Double>>,
        rawSteps: List<RoadNavStep>,
        roadRouter: RoadRouter?,
        poiDb: SQLiteDatabase?
    ): BicycleRouteAnalysis {
        if (path.size < 2 || rawSteps.isEmpty()) {
            return BicycleRouteAnalysis(
                elevation = null,
                steps = rawSteps.map {
                    EnrichedBikeStep(it, RoadEnvironmentType.UNKNOWN, 0, 0.0, emptyList(), null)
                },
                roadClassSharePercent = emptyMap(),
                signCounts = emptyMap()
            )
        }

        // 1. 経路上の実測標高を約120m間隔でサンプリングして起伏プロファイルを生成
        val profileElevations = ArrayList<Double>()
        val profileSegDists = ArrayList<Int>()
        var lastSamplePt = path.first()
        OfflineElevationEngine.elevationMeters(context, lastSamplePt.first, lastSamplePt.second)?.let {
            profileElevations.add(it)
        }
        var accDist = 0
        for (i in 1 until path.size) {
            val d = calcDistanceMeters(path[i - 1].first, path[i - 1].second, path[i].first, path[i].second)
            accDist += d
            if (accDist >= 120 || i == path.lastIndex) {
                val h = OfflineElevationEngine.elevationMeters(context, path[i].first, path[i].second)
                if (h != null) {
                    if (profileElevations.isNotEmpty()) {
                        profileSegDists.add(accDist.coerceAtLeast(1))
                    }
                    profileElevations.add(h)
                }
                accDist = 0
                lastSamplePt = path[i]
            }
        }
        val elevationProfile = OfflineElevationEngine.computeElevationProfile(profileElevations, profileSegDists)

        // 2. 各ステップ区間の中間点を roads.db で照合して生活道路・自転車道・細街路・階段等を特定
        val stepSamplePoints = rawSteps.mapIndexed { idx, step ->
            val startIdx = step.pathIndex.coerceIn(0, path.lastIndex)
            val endIdx = if (idx + 1 < rawSteps.size) {
                rawSteps[idx + 1].pathIndex.coerceIn(startIdx, path.lastIndex)
            } else {
                path.lastIndex
            }
            val midIdx = ((startIdx + endIdx) / 2).coerceIn(0, path.lastIndex)
            path[midIdx]
        }
        val sampledClasses = roadRouter?.sampleRoadClassesForPoints(stepSamplePoints)
            ?: IntArray(rawSteps.size) { 0 }

        // 3. pois.db からルート外接矩形内の踏切(level_crossing)・学校(school)をオフライン高速取得
        val hazardPois = queryNearbyHazards(poiDb, path)

        // 4. 各ステップに道路環境・勾配・標識/注意ポイントを付与
        val enrichedSteps = ArrayList<EnrichedBikeStep>(rawSteps.size)
        val envDistanceAccum = HashMap<RoadEnvironmentType, Int>()
        val signCounts = HashMap<BicycleRoadSignKind, Int>()

        for (i in rawSteps.indices) {
            val step = rawSteps[i]
            val startIdx = step.pathIndex.coerceIn(0, path.lastIndex)
            val endIdx = if (i + 1 < rawSteps.size) {
                rawSteps[i + 1].pathIndex.coerceIn(startIdx, path.lastIndex)
            } else {
                path.lastIndex
            }
            val env = RoadEnvironmentType.fromRoadClass(sampledClasses.getOrElse(i) { 0 })
            val prevEnv = if (i > 0) RoadEnvironmentType.fromRoadClass(sampledClasses.getOrElse(i - 1) { 0 }) else env

            if (step.segmentDistanceMeters > 0 && env != RoadEnvironmentType.UNKNOWN) {
                envDistanceAccum[env] = (envDistanceAccum[env] ?: 0) + step.segmentDistanceMeters
            }

            // ステップ区間の標高差と勾配(%)
            val hStart = OfflineElevationEngine.elevationMeters(context, path[startIdx].first, path[startIdx].second)
            val hEnd = OfflineElevationEngine.elevationMeters(context, path[endIdx].first, path[endIdx].second)
            val deltaM = if (hStart != null && hEnd != null) (hEnd - hStart).roundToInt() else 0
            val gradePct = if (hStart != null && hEnd != null && step.segmentDistanceMeters >= 35) {
                val rawGrade = ((hEnd - hStart) / step.segmentDistanceMeters.toDouble()) * 100.0
                ((rawGrade * 10.0).roundToInt() / 10.0).coerceIn(-20.0, 20.0)
            } else {
                0.0
            }

            val signs = buildSignsForStep(
                step = step,
                env = env,
                prevEnv = prevEnv,
                gradePct = gradePct,
                path = path,
                startIdx = startIdx,
                endIdx = endIdx,
                hazards = hazardPois
            )
            for (s in signs) {
                signCounts[s.kind] = (signCounts[s.kind] ?: 0) + 1
            }

            val hint = buildGuidanceHint(env, gradePct, deltaM, signs)
            enrichedSteps.add(
                EnrichedBikeStep(
                    step = step,
                    roadEnv = env,
                    elevationDeltaMeters = deltaM,
                    gradePercent = gradePct,
                    signs = signs,
                    guidanceHint = hint
                )
            )
        }

        // 道路種別シェア(%)を集計
        val totalClassifiedDist = envDistanceAccum.values.sum().coerceAtLeast(1)
        val shareMap = envDistanceAccum.entries
            .sortedByDescending { it.value }
            .associate { (k, v) -> k to ((v * 100.0) / totalClassifiedDist).roundToInt().coerceAtLeast(1) }

        return BicycleRouteAnalysis(
            elevation = elevationProfile,
            steps = enrichedSteps,
            roadClassSharePercent = shareMap,
            signCounts = signCounts
        )
    }

    private fun queryNearbyHazards(
        poiDb: SQLiteDatabase?,
        path: List<Pair<Double, Double>>
    ): List<HazardPoi> {
        if (poiDb == null || !poiDb.isOpen || path.isEmpty()) return emptyList()
        var minLat = Double.MAX_VALUE
        var maxLat = -Double.MAX_VALUE
        var minLon = Double.MAX_VALUE
        var maxLon = -Double.MAX_VALUE
        for ((lat, lon) in path) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lon < minLon) minLon = lon
            if (lon > maxLon) maxLon = lon
        }
        val pad = 0.0012 // 約120m余裕
        val out = ArrayList<HazardPoi>()
        try {
            poiDb.rawQuery(
                """
                SELECT name, lat, lon, kind FROM pois
                WHERE kind IN ('level_crossing', 'school')
                  AND lat BETWEEN ? AND ?
                  AND lon BETWEEN ? AND ?
                LIMIT 200
                """.trimIndent(),
                arrayOf(
                    (minLat - pad).toString(),
                    (maxLat + pad).toString(),
                    (minLon - pad).toString(),
                    (maxLon + pad).toString()
                )
            ).use { c ->
                while (c.moveToNext()) {
                    out.add(
                        HazardPoi(
                            name = c.getString(0).orEmpty().trim(),
                            lat = c.getDouble(1),
                            lon = c.getDouble(2),
                            kind = c.getString(3).orEmpty()
                        )
                    )
                }
            }
        } catch (_: Exception) {
            // pois.db が利用不可でも安全に継続
        }
        return out
    }

    private fun buildSignsForStep(
        step: RoadNavStep,
        env: RoadEnvironmentType,
        prevEnv: RoadEnvironmentType,
        gradePct: Double,
        path: List<Pair<Double, Double>>,
        startIdx: Int,
        endIdx: Int,
        hazards: List<HazardPoi>
    ): List<BicycleRoadSign> {
        val list = ArrayList<BicycleRoadSign>(4)
        val isTurn = step.maneuver == ManeuverType.TURN_LEFT ||
            step.maneuver == ManeuverType.TURN_RIGHT ||
            step.maneuver == ManeuverType.SLIGHT_LEFT ||
            step.maneuver == ManeuverType.SLIGHT_RIGHT

        // 1. 生活道路/細街路から幹線/中規模道路へ出る交差点、または細街路での右左折 → 一時停止標識注意
        val emergingToMajor = (prevEnv == RoadEnvironmentType.RESIDENTIAL || prevEnv == RoadEnvironmentType.NARROW_ALLEY) &&
            (env == RoadEnvironmentType.MAJOR_ROAD || env == RoadEnvironmentType.MEDIUM_ROAD)
        val narrowTurn = isTurn && (env == RoadEnvironmentType.NARROW_ALLEY || prevEnv == RoadEnvironmentType.NARROW_ALLEY)
        if (emergingToMajor || narrowTurn) {
            list.add(BicycleRoadSign(BicycleRoadSignKind.STOP_SIGN))
        }

        // 2. 実測踏切・スクールゾーン照合
        if (hazards.isNotEmpty() && startIdx <= endIdx) {
            var foundCrossing: String? = null
            var foundSchool = false
            val stride = max(1, (endIdx - startIdx) / 14)
            var pIdx = startIdx
            while (pIdx <= endIdx) {
                val pt = path[pIdx]
                for (hz in hazards) {
                    if (abs(hz.lat - pt.first) > 0.0008 || abs(hz.lon - pt.second) > 0.0009) continue
                    val dist = calcDistanceMeters(pt.first, pt.second, hz.lat, hz.lon)
                    if (hz.kind == "level_crossing" && dist <= 40 && foundCrossing == null) {
                        foundCrossing = hz.name.ifBlank { "踏切あり" }
                    } else if (hz.kind == "school" && dist <= 70 && !foundSchool &&
                        (env == RoadEnvironmentType.RESIDENTIAL || env == RoadEnvironmentType.NARROW_ALLEY || env == RoadEnvironmentType.MEDIUM_ROAD)
                    ) {
                        foundSchool = true
                    }
                }
                if (foundCrossing != null && foundSchool) break
                pIdx += stride
            }
            if (foundCrossing != null) {
                list.add(BicycleRoadSign(BicycleRoadSignKind.LEVEL_CROSSING, foundCrossing))
            }
            if (foundSchool) {
                list.add(BicycleRoadSign(BicycleRoadSignKind.SCHOOL_ZONE))
            }
        }

        // 3. 道路種別に基づく標識・走行ルール
        when (env) {
            RoadEnvironmentType.STAIRS -> list.add(BicycleRoadSign(BicycleRoadSignKind.DISMOUNT_STAIRS))
            RoadEnvironmentType.UNPAVED -> list.add(BicycleRoadSign(BicycleRoadSignKind.UNPAVED_SURFACE))
            RoadEnvironmentType.PEDESTRIAN_GREENWAY -> list.add(BicycleRoadSign(BicycleRoadSignKind.PEDESTRIAN_PRIORITY))
            RoadEnvironmentType.CYCLEWAY -> list.add(BicycleRoadSign(BicycleRoadSignKind.CYCLEWAY_PRIORITY))
            RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.NARROW_ALLEY -> {
                if (list.none { it.kind == BicycleRoadSignKind.STOP_SIGN }) {
                    list.add(BicycleRoadSign(BicycleRoadSignKind.NARROW_RESIDENTIAL))
                }
            }
            else -> {}
        }

        // 4. 実測勾配に基づく坂道警告
        if (gradePct >= 4.5) {
            list.add(BicycleRoadSign(BicycleRoadSignKind.STEEP_UPHILL, "上り坂 +%.1f%%".format(gradePct)))
        } else if (gradePct <= -4.5) {
            list.add(BicycleRoadSign(BicycleRoadSignKind.STEEP_DOWNHILL, "下り坂 %.1f%%".format(gradePct)))
        }

        return list.take(3)
    }

    private fun buildGuidanceHint(
        env: RoadEnvironmentType,
        gradePct: Double,
        deltaM: Int,
        signs: List<BicycleRoadSign>
    ): String? {
        val parts = ArrayList<String>(2)
        if (gradePct >= 4.5) {
            parts.add("急な上り（+${deltaM}m・軽めのギア推奨）")
        } else if (gradePct <= -4.5) {
            parts.add("急な下り（${deltaM}m・ブレーキ注意）")
        } else if (deltaM >= 8) {
            parts.add("緩やかな上り（+${deltaM}m）")
        } else if (deltaM <= -8) {
            parts.add("緩やかな下り（${deltaM}m）")
        }

        if (signs.any { it.kind == BicycleRoadSignKind.STOP_SIGN }) {
            parts.add("一時停止・左右確認")
        } else if (env.cautionHint != null && parts.isEmpty()) {
            parts.add(env.cautionHint)
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" / ")
    }
}
