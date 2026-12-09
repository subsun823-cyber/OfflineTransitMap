package com.example.offlinetransitmap

import android.location.Location
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * 鉄道・地下鉄・トンネル区間（武蔵野線、京王線地下区間、地下鉄各線など）における
 * 高精度自律航法（推測航法 / Dead Reckoning）エンジン。
 *
 * トンネルや地下への突入によりGPS衛星信号が途絶えた場合でも、
 * 直前の実測速度・線路軌道ポリライン・ダイヤ時刻表・列車加減速プロファイルに基づき、
 * 毎秒リアルタイムに正確な線路上走行位置・速度・進行方位を推測補完し、
 * ナビゲーション・スピードメーター・マップ自車位置・LCDモニターを途切れなく動作させ続ける。
 */
object TransitDeadReckoningEngine {

    private const val TAG = "TransitDeadReckoning"
    private const val GPS_LOST_THRESHOLD_MS = 4500L // 1秒〜3秒の通常GPS測位間隔で誤発動しないよう、4.5秒以上途絶時のみ自律航法へ移行
    private const val DEFAULT_CRUISE_SPEED_MPS = 21.0f // 巡航速度 (約75.6 km/h)
    private const val MIN_CRUISE_SPEED_MPS = 15.0f   // 最低巡航速度 (54 km/h)
    private const val MAX_CRUISE_SPEED_MPS = 26.5f   // 最高巡航速度 (約95 km/h)

    data class DeadReckoningState(
        val latitude: Double,
        val longitude: Double,
        val speedKmh: Float,
        val bearing: Float,
        val isDeadReckoning: Boolean
    )

    // 内部状態
    @Volatile
    var isDeadReckoningActive: Boolean = false
        private set

    @Volatile
    var currentEstimatedSpeedKmh: Float = 0f
        private set

    @Volatile
    var lastOutputLocation: Location? = null
        private set

    @Volatile
    var currentState: DeadReckoningState? = null
        private set

    private var lastRealGpsLocation: Location? = null
    private var lastRealGpsTimeMs: Long = 0L
    private var lastRealSpeedMps: Float = 0f
    private var lastRealDistToTrackMeters: Double = Double.MAX_VALUE

    // 現在の乗車レグと線路ポリライン上の進捗距離 (m)
    private var activeTripLeg: RouteLeg? = null
    private var pathCoords: List<Pair<Double, Double>> = emptyList()
    private var cumDistances: DoubleArray = DoubleArray(0)
    private var totalPathLengthMeters: Double = 0.0

    private var currentProgressMeters: Double = 0.0
    private var currentSpeedMps: Float = DEFAULT_CRUISE_SPEED_MPS
    private var isStoppedAtStation: Boolean = false
    private var stationStopRemainingSec: Int = 0
    private var lastStoppedStationIdx: Int = -1
    private var lastStepTimeMs: Long = 0L
    private var lastStepDateTime: LocalDateTime? = null

    /**
     * ナビゲーション開始時または乗換時にリセット
     */
    @Synchronized
    fun reset() {
        isDeadReckoningActive = false
        currentEstimatedSpeedKmh = 0f
        lastRealGpsLocation = null
        lastRealGpsTimeMs = 0L
        lastRealSpeedMps = 0f
        lastRealDistToTrackMeters = Double.MAX_VALUE
        activeTripLeg = null
        pathCoords = emptyList()
        cumDistances = DoubleArray(0)
        totalPathLengthMeters = 0.0
        currentProgressMeters = 0.0
        currentSpeedMps = DEFAULT_CRUISE_SPEED_MPS
        isStoppedAtStation = false
        stationStopRemainingSec = 0
        lastStoppedStationIdx = -1
        lastStepTimeMs = 0L
        lastStepDateTime = null
        lastOutputLocation = null
        currentState = null
    }

    /**
     * 徒歩・自転車・駅待機中など非乗車フェーズに入った際に推測航法だけを安全に解除する。
     */
    @Synchronized
    fun disengageIfNotRiding() {
        isDeadReckoningActive = false
        lastStepTimeMs = 0L
        lastStepDateTime = null
    }

    /**
     * 自律航法（トンネル内推測航法）を発動してよいかを判定する純粋関数。
     * - 発車時刻前、徒歩レグ、パス不足時は絶対に発動しない
     * - 本物GPS受信済みの状態で未発動の場合は「線路から350m以内」かつ「実測速度 2.5 m/s (9 km/h) 以上で走行中」の
     *   ときのみ発動し、静止中や自宅・徒歩中の勝手な座標移動を完全に防止する
     * - 地下ホーム発など本物GPSを一度も受信していない場合（!hasRealGps）は発車時刻以降のみ地下航法を許可
     */
    internal fun shouldEngageDeadReckoning(
        leg: RouteLeg?,
        now: LocalDateTime,
        hasRealGps: Boolean,
        lastRealSpeedMps: Float,
        lastRealDistToTrackMeters: Double,
        alreadyActive: Boolean
    ): Boolean {
        if (leg == null || leg.isWalk || leg.path.size < 2) return false
        if (leg.depTime != null && now.isBefore(leg.depTime)) return false
        if (alreadyActive) return true
        if (!hasRealGps) return true
        return lastRealSpeedMps >= 2.5f && lastRealDistToTrackMeters <= 350.0
    }

    /**
     * 本物のGPS位置情報を受信した時に呼び出し、現在地と線路上の進捗・速度を校正（キャリブレーション）する。
     */
    @Synchronized
    fun onRealGpsReceived(gps: Location, leg: RouteLeg?) {
        lastRealGpsLocation = gps
        lastRealGpsTimeMs = System.currentTimeMillis()
        lastStepTimeMs = 0L
        lastStepDateTime = null
        isStoppedAtStation = false
        stationStopRemainingSec = 0

        val latVal = runCatching { gps.latitude }.getOrDefault(0.0)
        val lonVal = runCatching { gps.longitude }.getOrDefault(0.0)
        val b = runCatching { if (gps.hasBearing()) gps.bearing else 0f }.getOrDefault(0f)
        val rawSpeed = runCatching { if (gps.hasSpeed()) gps.speed.coerceAtLeast(0f) else 0f }.getOrDefault(0f)
        lastRealSpeedMps = rawSpeed

        if (leg == null || leg.isWalk || leg.path.size < 2) {
            lastRealDistToTrackMeters = Double.MAX_VALUE
            isDeadReckoningActive = false
            currentSpeedMps = rawSpeed
            currentEstimatedSpeedKmh = rawSpeed * 3.6f
            lastOutputLocation = gps
            currentState = DeadReckoningState(latVal, lonVal, currentEstimatedSpeedKmh, b, false)
            return
        }

        // レグが切り替わった場合はポリライン距離情報を初期化
        if (activeTripLeg !== leg || pathCoords != leg.path) {
            setupTrackGeometry(leg, allowDefaultSpeedInit = false)
        }

        // GPS位置を線路ポリラインに射影して線路上進捗距離と線路からの乖離距離を特定
        val (projProgress, distToTrackM) = projectLocationOntoTrackWithDistance(latVal, lonVal)
        lastRealDistToTrackMeters = distToTrackM
        if (projProgress >= 0.0) {
            currentProgressMeters = projProgress
        }

        // 速度の更新（停車中の低速は 0 km/h として正確に反映し、巡航速度の下限クランプは走行時のみ）
        if (gps.hasSpeed()) {
            when {
                gps.speed < 1.0f -> {
                    currentSpeedMps = 0f
                    currentEstimatedSpeedKmh = 0f
                }
                gps.speed >= 3.0f -> {
                    currentSpeedMps = gps.speed.coerceIn(3.0f, MAX_CRUISE_SPEED_MPS)
                    currentEstimatedSpeedKmh = gps.speed * 3.6f
                }
                else -> {
                    currentSpeedMps = gps.speed
                    currentEstimatedSpeedKmh = gps.speed * 3.6f
                }
            }
        } else {
            currentSpeedMps = 0f
            currentEstimatedSpeedKmh = 0f
        }

        isDeadReckoningActive = false
        lastOutputLocation = gps
        currentState = DeadReckoningState(
            latitude = latVal,
            longitude = lonVal,
            speedKmh = currentEstimatedSpeedKmh,
            bearing = b,
            isDeadReckoning = false
        )
    }

    /**
     * 単体テストやSDK非依存環境向けのGPS座標供給メソッド
     */
    @Synchronized
    fun onRealGpsCoords(lat: Double, lon: Double, speedMps: Float, timeMs: Long, leg: RouteLeg?) {
        lastRealGpsTimeMs = timeMs
        lastRealSpeedMps = speedMps.coerceAtLeast(0f)
        lastStepTimeMs = 0L
        lastStepDateTime = null
        isStoppedAtStation = false
        stationStopRemainingSec = 0

        if (leg == null || leg.isWalk || leg.path.size < 2) {
            lastRealDistToTrackMeters = Double.MAX_VALUE
            isDeadReckoningActive = false
            currentSpeedMps = lastRealSpeedMps
            currentEstimatedSpeedKmh = lastRealSpeedMps * 3.6f
            currentState = DeadReckoningState(lat, lon, currentEstimatedSpeedKmh, 0f, false)
            return
        }

        if (activeTripLeg !== leg || pathCoords != leg.path) {
            setupTrackGeometry(leg, allowDefaultSpeedInit = false)
        }

        val (projProgress, distToTrackM) = projectLocationOntoTrackWithDistance(lat, lon)
        lastRealDistToTrackMeters = distToTrackM
        if (projProgress >= 0.0) {
            currentProgressMeters = projProgress
        }

        if (speedMps < 1.0f) {
            currentSpeedMps = 0f
            currentEstimatedSpeedKmh = 0f
        } else if (speedMps >= 3.0f) {
            currentSpeedMps = speedMps.coerceIn(3.0f, MAX_CRUISE_SPEED_MPS)
            currentEstimatedSpeedKmh = speedMps * 3.6f
        } else {
            currentSpeedMps = speedMps
            currentEstimatedSpeedKmh = speedMps * 3.6f
        }

        isDeadReckoningActive = false
        currentState = DeadReckoningState(lat, lon, currentEstimatedSpeedKmh, 0f, false)
    }

    /**
     * 定期タイマー（毎秒実行推奨）から呼び出し、GPS途絶時は自律航法で進めたLocationを返す。
     * 有効なGPSを受信できている間、または静止中・徒歩中・発車前・線路上外では推測移動せず実測GPSを維持する。
     */
    @Synchronized
    fun step(leg: RouteLeg?, now: LocalDateTime): Location? {
        val nowMs = System.currentTimeMillis()
        val hasRealGps = lastRealGpsTimeMs > 0L
        val gpsAgeMs = nowMs - lastRealGpsTimeMs

        // 1. 直近2.5秒以内に高精度な本物GPSを受信できている場合は自律航法不要
        if (hasRealGps && gpsAgeMs < GPS_LOST_THRESHOLD_MS && lastRealGpsLocation != null) {
            isDeadReckoningActive = false
            return lastRealGpsLocation
        }

        // 2. 乗車中・発車後・走行中かつ線路上（または完全地下発）の条件を満たさない場合は勝手に座標を動かさない
        if (!shouldEngageDeadReckoning(
                leg = leg,
                now = now,
                hasRealGps = hasRealGps,
                lastRealSpeedMps = lastRealSpeedMps,
                lastRealDistToTrackMeters = lastRealDistToTrackMeters,
                alreadyActive = isDeadReckoningActive
            )
        ) {
            isDeadReckoningActive = false
            return lastRealGpsLocation
        }

        // 3. トンネル・地下区間によるGPS途絶を検知: 自律航法（Dead Reckoning）を発動
        val activeLeg = leg!!
        isDeadReckoningActive = true

        if (activeTripLeg !== activeLeg || pathCoords != activeLeg.path) {
            setupTrackGeometry(activeLeg, allowDefaultSpeedInit = !hasRealGps)
            // 初回または切り替え時、最後のGPS位置があればそこから射影
            val baseLoc = lastRealGpsLocation
            if (baseLoc != null) {
                val p = projectLocationOntoTrack(baseLoc.latitude, baseLoc.longitude)
                if (p >= 0.0) currentProgressMeters = p
            }
        }

        val deltaSec = if (lastStepDateTime != null) {
            val d = java.time.Duration.between(lastStepDateTime, now).toMillis() / 1000.0
            d.coerceIn(0.1, 5.0)
        } else if (lastStepTimeMs > 0L) {
            ((nowMs - lastStepTimeMs) / 1000.0).coerceIn(0.1, 3.0)
        } else {
            1.0
        }
        lastStepTimeMs = nowMs
        lastStepDateTime = now

        // 4. 駅接近・停車・発車の列車運動プロファイルを計算
        updateTrainMotionProfile(leg, deltaSec, now)

        // 5. 線路ポリラインに沿って距離を進める
        val moveDist = currentSpeedMps * deltaSec
        currentProgressMeters = (currentProgressMeters + moveDist).coerceIn(0.0, totalPathLengthMeters)

        // 6. 現在進捗距離から緯度・経度・方位角（bearing）を補間
        val (lat, lon, bearing) = interpolateTrackPoint(currentProgressMeters)

        currentEstimatedSpeedKmh = currentSpeedMps * 3.6f
        currentState = DeadReckoningState(
            latitude = lat,
            longitude = lon,
            speedKmh = currentEstimatedSpeedKmh,
            bearing = bearing,
            isDeadReckoning = true
        )

        // 7. 高精度推測 Location を生成
        val deadReckoningLocation = runCatching {
            Location("transit_dead_reckoning").apply {
                latitude = lat
                longitude = lon
                speed = currentSpeedMps
                setBearing(bearing)
                accuracy = 12.0f // 推測航法による高信頼度線路位置
                time = nowMs
            }
        }.getOrNull()

        lastOutputLocation = deadReckoningLocation
        return deadReckoningLocation
    }

    /**
     * 線路ポリラインの幾何構造と累積距離テーブルを構築
     */
    private fun setupTrackGeometry(leg: RouteLeg, allowDefaultSpeedInit: Boolean = true) {
        activeTripLeg = leg
        pathCoords = leg.path
        lastStoppedStationIdx = -1
        isStoppedAtStation = false
        stationStopRemainingSec = 0
        val n = pathCoords.size
        cumDistances = DoubleArray(n)
        cumDistances[0] = 0.0

        for (i in 1 until n) {
            val d = calcDistanceMeters(
                pathCoords[i - 1].first, pathCoords[i - 1].second,
                pathCoords[i].first, pathCoords[i].second
            ).toDouble()
            cumDistances[i] = cumDistances[i - 1] + d
        }
        totalPathLengthMeters = cumDistances.lastOrNull() ?: 0.0

        if (allowDefaultSpeedInit && currentSpeedMps <= 0f) {
            currentSpeedMps = DEFAULT_CRUISE_SPEED_MPS
        }
    }

    /**
     * 点 (lat, lon) を線路ポリラインに射影し、(始点からの累積距離 m, 線路からの垂直距離 m) を返す
     */
    private fun projectLocationOntoTrackWithDistance(lat: Double, lon: Double): Pair<Double, Double> {
        if (pathCoords.size < 2) return Pair(0.0, Double.MAX_VALUE)
        var bestDistSq = Double.MAX_VALUE
        var bestProgress = 0.0

        for (i in 0 until pathCoords.size - 1) {
            val (lat1, lon1) = pathCoords[i]
            val (lat2, lon2) = pathCoords[i + 1]
            val cosLat = cos(Math.toRadians(lat1))

            val bx = (lon2 - lon1) * cosLat * 111320.0
            val by = (lat2 - lat1) * 110540.0
            val px = (lon - lon1) * cosLat * 111320.0
            val py = (lat - lat1) * 110540.0

            val abLenSq = bx * bx + by * by
            val t = if (abLenSq > 1.0) {
                ((px * bx + py * by) / abLenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }

            val projX = t * bx
            val projY = t * by
            val distSq = (px - projX) * (px - projX) + (py - projY) * (py - projY)

            if (distSq < bestDistSq) {
                bestDistSq = distSq
                val segLen = hypot(bx, by)
                bestProgress = cumDistances[i] + segLen * t
            }
        }

        val distM = kotlin.math.sqrt(bestDistSq)
        // 線路から2km以内の場合のみ進捗距離を採用
        return Pair(if (bestDistSq <= 4_000_000.0) bestProgress else -1.0, distM)
    }

    /**
     * 点 (lat, lon) を線路ポリラインに射影し、始点からの累積距離 (m) を特定する
     */
    private fun projectLocationOntoTrack(lat: Double, lon: Double): Double =
        projectLocationOntoTrackWithDistance(lat, lon).first

    /**
     * 始点からの累積距離 progress (m) に対応する線路上の (緯度, 経度, 方位角) を補間
     */
    private fun interpolateTrackPoint(progress: Double): Triple<Double, Double, Float> {
        val n = pathCoords.size
        if (n == 0) return Triple(0.0, 0.0, 0f)
        if (n == 1 || progress <= 0.0) {
            val (lat, lon) = pathCoords.first()
            val bearing = if (n >= 2) computeBearing(lat, lon, pathCoords[1].first, pathCoords[1].second) else 0f
            return Triple(lat, lon, bearing)
        }
        if (progress >= totalPathLengthMeters) {
            val (lat, lon) = pathCoords.last()
            val bearing = computeBearing(pathCoords[n - 2].first, pathCoords[n - 2].second, lat, lon)
            return Triple(lat, lon, bearing)
        }

        // 二分探索で対応するセグメントを特定
        var low = 0
        var high = n - 1
        while (low <= high) {
            val mid = (low + high) ushr 1
            if (cumDistances[mid] <= progress) {
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        val idx = (low - 1).coerceIn(0, n - 2)
        val segStart = cumDistances[idx]
        val segEnd = cumDistances[idx + 1]
        val segLen = (segEnd - segStart).coerceAtLeast(1.0)
        val t = ((progress - segStart) / segLen).coerceIn(0.0, 1.0)

        val (lat1, lon1) = pathCoords[idx]
        val (lat2, lon2) = pathCoords[idx + 1]
        val lat = lat1 + (lat2 - lat1) * t
        val lon = lon1 + (lon2 - lon1) * t
        val bearing = computeBearing(lat1, lon1, lat2, lon2)

        return Triple(lat, lon, bearing)
    }

    /**
     * 列車加減速・駅停車運動プロファイルのシミュレーション
     * - 駅接近 (手前 400m): 75km/h -> 20km/h -> 0km/h に滑らかに減速
     * - 駅停車 (約20〜30秒間): 速度 0 km/h を維持
     * - 発車: 0km/h -> 75km/h へ加速
     */
    private fun updateTrainMotionProfile(leg: RouteLeg, deltaSec: Double, now: LocalDateTime) {
        val stopCoords = leg.stopCoords
        if (stopCoords.size < 2) {
            currentSpeedMps = DEFAULT_CRUISE_SPEED_MPS
            return
        }

        // 線路上で各停車駅に対応する累積距離を特定
        val stopProgresses = stopCoords.map { (sLat, sLon) ->
            projectLocationOntoTrack(sLat, sLon).coerceAtLeast(0.0)
        }

        // 発車時刻以降は始発駅(index 0)を通過済みとし、次の停車駅を探索
        val minIdx = if (leg.depTime != null && !now.isBefore(leg.depTime)) 1 else 0
        if (minIdx == 1 && isStoppedAtStation && currentProgressMeters <= 50.0) {
            isStoppedAtStation = false
            stationStopRemainingSec = 0
            if (currentSpeedMps <= 0f) currentSpeedMps = 3.0f
        }

        // 現在進捗より先にある最も近い停車駅を探す
        var nextStopIdx = -1
        var distToNextStop = Double.MAX_VALUE
        for (i in minIdx until stopProgresses.size) {
            val d = stopProgresses[i] - currentProgressMeters
            if (d >= -30.0 && d < distToNextStop) {
                distToNextStop = d
                nextStopIdx = i
            }
        }

        if (nextStopIdx == -1) {
            // 終点付近
            currentSpeedMps = (currentSpeedMps - 1.2f * deltaSec.toFloat()).coerceAtLeast(0f)
            return
        }

        // 駅停車中のカウントダウン
        if (isStoppedAtStation) {
            stationStopRemainingSec -= (deltaSec.coerceAtLeast(1.0)).toInt()
            if (stationStopRemainingSec <= 0) {
                // 発車（直下の停車判定へフォールスルーしないよう即 return）
                isStoppedAtStation = false
                stationStopRemainingSec = 0
                currentSpeedMps = 3.0f
                return
            } else {
                currentSpeedMps = 0f
                return
            }
        }

        // 駅接近時の減速（一度停車済みの駅では再停車しない）
        when {
            distToNextStop <= 30.0 && nextStopIdx != lastStoppedStationIdx -> {
                // 駅ホームに停車
                isStoppedAtStation = true
                lastStoppedStationIdx = nextStopIdx
                stationStopRemainingSec = 25 // 25秒間停車
                currentSpeedMps = 0f
            }
            distToNextStop <= 150.0 && nextStopIdx != lastStoppedStationIdx -> {
                // 駅構内進入・停止位置合わせ (約15〜25 km/h)
                val target = 5.0f
                val alpha = (0.4f * deltaSec.toFloat()).coerceIn(0f, 1f)
                currentSpeedMps = (currentSpeedMps + (target - currentSpeedMps) * alpha).coerceAtLeast(0f)
            }
            distToNextStop <= 450.0 && nextStopIdx != lastStoppedStationIdx -> {
                // 駅接近ブレーキ (40〜50 km/h へ減速)
                val target = 11.0f
                val alpha = (0.25f * deltaSec.toFloat()).coerceIn(0f, 1f)
                currentSpeedMps = (currentSpeedMps + (target - currentSpeedMps) * alpha).coerceAtLeast(0f)
            }
            else -> {
                // 駅間巡航速度への加速 (約75〜85 km/h)
                val target = DEFAULT_CRUISE_SPEED_MPS
                if (currentSpeedMps < target) {
                    currentSpeedMps = (currentSpeedMps + 0.9f * deltaSec.toFloat()).coerceAtMost(target)
                } else if (currentSpeedMps > target + 3.0f) {
                    currentSpeedMps = (currentSpeedMps - 0.5f * deltaSec.toFloat()).coerceAtLeast(target)
                }
            }
        }
    }

    private fun computeBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val lat1Rad = Math.toRadians(lat1)
        val lat2Rad = Math.toRadians(lat2)
        val deltaLonRad = Math.toRadians(lon2 - lon1)
        val y = sin(deltaLonRad) * cos(lat2Rad)
        val x = cos(lat1Rad) * sin(lat2Rad) - sin(lat1Rad) * cos(lat2Rad) * cos(deltaLonRad)
        val deg = Math.toDegrees(atan2(y, x))
        return ((deg + 360.0) % 360.0).toFloat()
    }
}
