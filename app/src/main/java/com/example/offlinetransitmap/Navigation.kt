package com.example.offlinetransitmap

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.LocalDateTime

enum class GuidanceKind { WALK, BICYCLE, WAIT, RIDE, ARRIVED }

/**
 * 到着所要時間のフォーマット
 * 60分未満: "〇分"
 * 60分以上: "〇時間〇分" または "〇時間" (分が0の場合)
 */
fun formatDurationHoursMinutes(minutes: Long): String {
    if (minutes <= 0) return "今すぐ"
    if (minutes < 60) return "${minutes}分"
    val h = minutes / 60
    val m = minutes % 60
    return if (m == 0L) "${h}時間" else "${h}時間${m}分"
}

fun formatDurationHoursMinutes(minutes: Int): String =
    formatDurationHoursMinutes(minutes.toLong())

enum class ManeuverType {
    STRAIGHT,       // 直進・道なり
    TURN_RIGHT,     // 右折
    TURN_LEFT,      // 左折
    SLIGHT_RIGHT,   // 斜め右
    SLIGHT_LEFT,    // 斜め左
    UTURN,          // Uターン
    ARRIVE          // 到着
}

// ナビ画面に出す、いまの案内
data class Guidance(
    val kind: GuidanceKind,
    val title: String,
    val subtitle: String,
    val distanceMeters: Int?,   // 次の目標・曲がり角までの距離(m)
    val targetLat: Double?,     // 目標(曲がり角や停留所)の位置
    val targetLon: Double?,
    val next: String,           // 「その後、…」の文
    val remainingMinutes: Long, // 最終の到着までの残り(分)
    val arrival: LocalDateTime, // 最終の到着予定
    val maneuver: ManeuverType = ManeuverType.STRAIGHT, // 次の曲がり角動作
    val remainingRoadMeters: Int? = null                // 目的地までの総残り道なり距離(m)
)

// ナビの状態(画面とサービスで共有する)
object NavigationState {
    var active by mutableStateOf(false)
    var itinerary by mutableStateOf<Itinerary?>(null)
    var travelMode by mutableStateOf(TravelMode.WALK)
    var location by mutableStateOf<Location?>(null)
    var guidance by mutableStateOf<Guidance?>(null)
    var remainingPath by mutableStateOf<List<Pair<Double, Double>>?>(null)
    var isRerouting by mutableStateOf(false) // ルート再探索中フラグ
    var batterySaverMode by mutableStateOf(false)
    var isAppForeground by mutableStateOf(true)
    var alertsMuted by mutableStateOf(false) // 通知シェードから切替可能な降車・曲がり角アラート消音
}

internal data class RichNavNotificationSpec(
    val subText: String,
    val expandedText: String,
    val progressPercent: Int?
)

internal fun buildRichNavNotificationSpec(
    title: String,
    baseText: String,
    guidance: Guidance?,
    itinerary: Itinerary?,
    alertsMuted: Boolean
): RichNavNotificationSpec {
    val destName = itinerary?.legs?.lastOrNull()?.toName?.takeIf { it.isNotBlank() }
    val etaText = guidance?.arrival?.let { "%02d:%02d着予定".format(it.hour, it.minute) }
    val remMin = guidance?.remainingMinutes?.coerceAtLeast(0L)

    val subParts = ArrayList<String>(4)
    if (!destName.isNullOrBlank()) subParts.add(destName)
    if (!etaText.isNullOrBlank()) subParts.add(etaText)
    if (remMin != null && remMin > 0L) subParts.add("残り${remMin}分")
    if (alertsMuted) subParts.add("アラート消音中")
    val subText = subParts.joinToString(" · ")

    val lines = ArrayList<String>(4)
    if (baseText.isNotBlank()) lines.add(baseText)
    val nextHint = guidance?.next?.trim().orEmpty()
    if (nextHint.isNotBlank() && !baseText.contains(nextHint)) {
        lines.add("次：$nextHint")
    }
    if (itinerary != null && guidance != null) {
        val transitLeg = itinerary.legs.firstOrNull { !it.isWalk && it.lineName.isNotBlank() }
        if (guidance.kind == GuidanceKind.RIDE && transitLeg != null) {
            val stopCount = (transitLeg.intermediateStops.size + 1).coerceAtLeast(1)
            val rideMeta = buildList {
                add(transitLeg.lineName)
                if (transitLeg.headsign.isNotBlank()) add("${transitLeg.headsign}方面")
                if (transitLeg.platform.isNotBlank()) add(transitLeg.platform)
                add("降車：${transitLeg.toName}（${stopCount}駅先）")
            }.joinToString(" · ")
            lines.add(rideMeta)
        }
    }
    val progressPct = if (itinerary != null && guidance != null) {
        val totalMin = java.time.Duration.between(itinerary.departure, itinerary.arrival).toMinutes().coerceAtLeast(1L)
        val done = (totalMin - guidance.remainingMinutes.coerceAtLeast(0L)).coerceIn(0L, totalMin)
        ((done * 100L) / totalMin).toInt().coerceIn(0, 100)
    } else null

    return RichNavNotificationSpec(
        subText = subText,
        expandedText = lines.joinToString("\n").ifBlank { title },
        progressPercent = progressPct
    )
}

/**
 * ナビ中の状態（徒歩/自転車/乗車待ち/電車バス乗車/静止/バックグラウンド/省電力モード）に応じた
 * 適応型 GPS 測位間隔・タイマー周期プロファイル。
 */
internal data class NavGpsProfile(
    val gpsMinTimeMs: Long,
    val gpsMinDistanceM: Float,
    val networkMinTimeMs: Long,
    val networkMinDistanceM: Float,
    val tickerIntervalMs: Long
)

internal fun resolveNavGpsProfile(
    kind: GuidanceKind?,
    isStationary: Boolean,
    isTrainOrBus: Boolean,
    batterySaverMode: Boolean,
    isAppForeground: Boolean = true
): NavGpsProfile {
    val base = when {
        kind == GuidanceKind.WAIT -> if (batterySaverMode) {
            NavGpsProfile(15_000L, 40f, 45_000L, 80f, 8_000L)
        } else {
            NavGpsProfile(10_000L, 25f, 30_000L, 50f, 5_000L)
        }
        kind == GuidanceKind.RIDE || isTrainOrBus -> if (batterySaverMode) {
            NavGpsProfile(3_000L, 15f, 45_000L, 80f, 2_000L)
        } else {
            NavGpsProfile(1_000L, 5f, 30_000L, 50f, 1_000L)
        }
        isStationary -> if (batterySaverMode) {
            NavGpsProfile(8_000L, 12f, 60_000L, 100f, 8_000L)
        } else {
            NavGpsProfile(5_000L, 8f, 30_000L, 50f, 5_000L)
        }
        kind == GuidanceKind.BICYCLE -> if (batterySaverMode) {
            NavGpsProfile(2_500L, 5f, 45_000L, 80f, 4_000L)
        } else {
            NavGpsProfile(1_000L, 2f, 30_000L, 50f, 2_000L)
        }
        else -> if (batterySaverMode) {
            NavGpsProfile(3_000L, 5f, 45_000L, 80f, 4_000L)
        } else {
            NavGpsProfile(1_000L, 1.5f, 30_000L, 50f, 2_000L)
        }
    }
    if (isAppForeground) return base
    return base.copy(
        gpsMinTimeMs = maxOf(base.gpsMinTimeMs, if (isTrainOrBus || kind == GuidanceKind.RIDE) 5_000L else 3_000L),
        gpsMinDistanceM = maxOf(base.gpsMinDistanceM, if (isTrainOrBus || kind == GuidanceKind.RIDE) 25f else 5f),
        tickerIntervalMs = maxOf(base.tickerIntervalMs, 4_000L)
    )
}

fun calcBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val deltaLambda = Math.toRadians(lon2 - lon1)
    val y = Math.sin(deltaLambda) * Math.cos(phi2)
    val x = Math.cos(phi1) * Math.sin(phi2) - Math.sin(phi1) * Math.cos(phi2) * Math.cos(deltaLambda)
    val deg = Math.toDegrees(Math.atan2(y, x))
    return (deg + 360.0) % 360.0
}

fun angleDiff(b1: Double, b2: Double): Double {
    var diff = (b2 - b1) % 360.0
    if (diff > 180.0) diff -= 360.0
    if (diff < -180.0) diff += 360.0
    return diff
}

fun distShortHelper(m: Int?): String = when {
    m == null -> ""
    m >= 1000 -> String.format("%.1fkm", m / 1000.0)
    else -> "${m}m"
}

// 点(pLat, pLon)から線分(aLat, aLon)-(bLat, bLon)への最短距離(m)を計算
fun distanceToSegmentMeters(
    pLat: Double, pLon: Double,
    aLat: Double, aLon: Double,
    bLat: Double, bLon: Double
): Double {
    val meanLatRad = Math.toRadians((aLat + bLat) * 0.5)
    val cosLat = kotlin.math.cos(meanLatRad)
    val dx = (bLon - aLon) * cosLat * 111320.0
    val dy = (bLat - aLat) * 110540.0
    val px = (pLon - aLon) * cosLat * 111320.0
    val py = (pLat - aLat) * 110540.0

    val segLenSq = dx * dx + dy * dy
    if (segLenSq < 1.0) {
        return kotlin.math.hypot(px, py)
    }

    val t = ((px * dx + py * dy) / segLenSq).coerceIn(0.0, 1.0)
    val projX = t * dx
    val projY = t * dy

    return kotlin.math.hypot(px - projX, py - projY)
}

// 点からパス全体の最短セグメントインデックスと距離(m)を検索
fun findClosestSegment(
    curLat: Double, curLon: Double,
    path: List<Pair<Double, Double>>
): Pair<Int, Double> {
    if (path.isEmpty()) return Pair(0, Double.MAX_VALUE)
    if (path.size == 1) {
        return Pair(0, calcDistanceMeters(curLat, curLon, path[0].first, path[0].second).toDouble())
    }

    var bestIdx = 0
    var bestDist = Double.MAX_VALUE
    for (i in 0 until path.size - 1) {
        val d = distanceToSegmentMeters(
            curLat, curLon,
            path[i].first, path[i].second,
            path[i + 1].first, path[i + 1].second
        )
        if (d < bestDist) {
            bestDist = d
            bestIdx = i
        }
    }
    return Pair(bestIdx, bestDist)
}

// 点からパスへの最短距離(m)
fun minDistanceToPathMeters(
    pLat: Double, pLon: Double,
    path: List<Pair<Double, Double>>
): Double = findClosestSegment(pLat, pLon, path).second

data class RoadGuidanceInfo(
    val maneuver: ManeuverType,
    val title: String,
    val subtitle: String,
    val distToManeuver: Int,
    val targetLat: Double,
    val targetLon: Double,
    val totalRemainingMeters: Int,
    val remainingMinutes: Long,
    val arrivalTime: LocalDateTime,
    val remainingPath: List<Pair<Double, Double>>,
    val isOffCourse: Boolean = false,
    val distToPathMeters: Double = 0.0
)

// 道路ルートに沿ったリアルタイムターンバイターン計算
fun evaluateRoadTurnByTurn(
    path: List<Pair<Double, Double>>,
    curLat: Double,
    curLon: Double,
    destName: String,
    isBike: Boolean,
    scheduledArrival: LocalDateTime
): RoadGuidanceInfo {
    if (path.isEmpty()) {
        return RoadGuidanceInfo(
            maneuver = ManeuverType.STRAIGHT,
            title = "道なりに進む",
            subtitle = "$destName · 目的地へ",
            distToManeuver = 0,
            targetLat = curLat,
            targetLon = curLon,
            totalRemainingMeters = 0,
            remainingMinutes = 0,
            arrivalTime = scheduledArrival,
            remainingPath = emptyList()
        )
    }

    val destPt = path.last()
    val distToDest = calcDistanceMeters(curLat, curLon, destPt.first, destPt.second)

    // セグメントに対する最短距離とオフコース判定
    val (closestSegIdx, distToPath) = findClosestSegment(curLat, curLon, path)
    val offCourseThreshold = if (isBike) 40.0 else 35.0
    val isOffCourse = distToDest > 50 && distToPath >= offCourseThreshold

    // セグメント closestSegIdx に対する射影パラメータ t を計算
    val a = path[closestSegIdx]
    val b = if (closestSegIdx + 1 < path.size) path[closestSegIdx + 1] else a
    val meanLatRad = Math.toRadians((a.first + b.first) * 0.5)
    val cosLat = kotlin.math.cos(meanLatRad)
    val dx = (b.second - a.second) * cosLat * 111320.0
    val dy = (b.first - a.first) * 110540.0
    val px = (curLon - a.second) * cosLat * 111320.0
    val py = (curLat - a.first) * 110540.0
    val segLenSq = dx * dx + dy * dy
    val t = if (segLenSq > 1.0) (px * dx + py * dy) / segLenSq else 0.0

    // t <= 0.05 (セグメント始点付近または手前) の場合は始点ノードも経由、それ以外は次ノードへ向かう
    val nextNodeIdx = if (t <= 0.05) {
        closestSegIdx
    } else if (closestSegIdx + 1 < path.size) {
        closestSegIdx + 1
    } else {
        path.size - 1
    }

    val curDistToNode = calcDistanceMeters(curLat, curLon, path[nextNodeIdx].first, path[nextNodeIdx].second)

    val remainingPath = ArrayList<Pair<Double, Double>>()
    remainingPath.add(Pair(curLat, curLon))
    if (nextNodeIdx < path.size) {
        remainingPath.addAll(path.subList(nextNodeIdx, path.size))
    } else {
        remainingPath.add(destPt)
    }

    var totalRemaining = curDistToNode
    for (i in nextNodeIdx until path.size - 1) {
        totalRemaining += calcDistanceMeters(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second)
    }

    val mode = if (isBike) TravelMode.BICYCLE else TravelMode.WALK
    val remMin = travelDurationMinutes(totalRemaining, mode).toLong()
    val now = LocalDateTime.now()
    val arrival = now.plusMinutes(remMin)

    if (totalRemaining <= 50 || distToDest <= 50) {
        return RoadGuidanceInfo(
            maneuver = ManeuverType.ARRIVE,
            title = "まもなく目的地に到着します",
            subtitle = "$destName · 残り約${totalRemaining}m",
            distToManeuver = totalRemaining,
            targetLat = destPt.first,
            targetLon = destPt.second,
            totalRemainingMeters = totalRemaining,
            remainingMinutes = remMin,
            arrivalTime = arrival,
            remainingPath = remainingPath,
            isOffCourse = false,
            distToPathMeters = distToPath
        )
    }

    var turnIdx = -1
    var turnManeuver = ManeuverType.STRAIGHT
    var distToTurn = curDistToNode

    for (i in closestSegIdx until path.size - 2) {
        val segDist = calcDistanceMeters(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second)
        if (i > closestSegIdx) {
            distToTurn += segDist
        }

        val b1 = calcBearing(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second)
        val b2 = calcBearing(path[i + 1].first, path[i + 1].second, path[i + 2].first, path[i + 2].second)
        val diff = angleDiff(b1, b2)

        if (diff in 35.0..140.0) {
            turnIdx = i + 1
            turnManeuver = ManeuverType.TURN_RIGHT
            break
        } else if (diff in -140.0..-35.0) {
            turnIdx = i + 1
            turnManeuver = ManeuverType.TURN_LEFT
            break
        } else if (diff in 15.0..35.0) {
            turnIdx = i + 1
            turnManeuver = ManeuverType.SLIGHT_RIGHT
            break
        } else if (diff in -35.0..-15.0) {
            turnIdx = i + 1
            turnManeuver = ManeuverType.SLIGHT_LEFT
            break
        } else if (Math.abs(diff) > 140.0) {
            turnIdx = i + 1
            turnManeuver = ManeuverType.UTURN
            break
        }
    }

    val actionName = when (turnManeuver) {
        ManeuverType.TURN_RIGHT -> "右折"
        ManeuverType.TURN_LEFT -> "左折"
        ManeuverType.SLIGHT_RIGHT -> "斜め右方向"
        ManeuverType.SLIGHT_LEFT -> "斜め左方向"
        ManeuverType.UTURN -> "Uターン"
        else -> "直進"
    }

    val targetPoint = if (turnIdx != -1 && turnIdx < path.size) path[turnIdx] else destPt

    val title: String
    val maneuverDist: Int

    if (turnIdx != -1 && distToTurn <= 3000) {
        maneuverDist = distToTurn
        title = when {
            distToTurn <= 30 -> "まもなく$actionName"
            distToTurn <= 100 -> "${distToTurn}m先、$actionName"
            distToTurn <= 1000 -> "${(distToTurn / 10) * 10}m先、$actionName"
            else -> "約${String.format("%.1f", distToTurn / 1000.0)}km先、$actionName"
        }
    } else {
        turnManeuver = ManeuverType.STRAIGHT
        maneuverDist = totalRemaining
        title = "道なりに進む"
    }

    val subtitle = "${destName}方面 · 残り${distShortHelper(totalRemaining)} · 約${formatDurationHoursMinutes(remMin)}"

    return RoadGuidanceInfo(
        maneuver = turnManeuver,
        title = title,
        subtitle = subtitle,
        distToManeuver = maneuverDist,
        targetLat = targetPoint.first,
        targetLon = targetPoint.second,
        totalRemainingMeters = totalRemaining,
        remainingMinutes = remMin,
        arrivalTime = arrival,
        remainingPath = remainingPath,
        isOffCourse = isOffCourse,
        distToPathMeters = distToPath
    )
}

// ナビ開始時などに即座に表示するための初期案内
fun computeInitialGuidance(itin: Itinerary, travelMode: TravelMode, location: Location?): Guidance {
    val legs = itin.legs
    val now = LocalDateTime.now()
    val sec = Duration.between(now, itin.arrival).seconds
    val remaining = if (sec <= 0) 0L else (sec + 59) / 60

    val busIdx = legs.indices.filter { !legs[it].isWalk && legs[it].depTime != null && legs[it].arrTime != null && legs[it].lineName != "自転車" }

    if (busIdx.isEmpty()) {
        val destPoint = legs.lastOrNull()?.path?.lastOrNull()
        val destName = legs.lastOrNull()?.toName ?: "目的地"
        val isBike = travelMode == TravelMode.BICYCLE || itin.routeKey.startsWith("bike_direct") || legs.any { it.lineName == "自転車" }
        val fullPath = legs.flatMap { it.path }

        if (location != null && fullPath.size >= 2) {
            val roadInfo = evaluateRoadTurnByTurn(
                path = fullPath,
                curLat = location.latitude,
                curLon = location.longitude,
                destName = destName,
                isBike = isBike,
                scheduledArrival = itin.arrival
            )
            return Guidance(
                kind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK,
                title = roadInfo.title,
                subtitle = roadInfo.subtitle,
                distanceMeters = roadInfo.distToManeuver,
                targetLat = roadInfo.targetLat,
                targetLon = roadInfo.targetLon,
                next = "目的地に到着",
                remainingMinutes = roadInfo.remainingMinutes,
                arrival = roadInfo.arrivalTime,
                maneuver = roadInfo.maneuver,
                remainingRoadMeters = roadInfo.totalRemainingMeters
            )
        }

        val totalMin = legs.sumOf { it.walkMinutes }
        val modeKind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK
        val modeVerb = if (isBike) "自転車で向かう" else "徒歩で向かう"
        val totalMeters = legs.sumOf { it.walkMeters }
        val d: Int? = if (location != null && destPoint != null) {
            val r = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, destPoint.first, destPoint.second, r)
            r[0].toInt()
        } else {
            totalMeters.takeIf { it > 0 }
        }
        return Guidance(
            kind = modeKind,
            title = "${destName}へ",
            subtitle = "$modeVerb · ${destName}方面 · 約${formatDurationHoursMinutes(totalMin)}",
            distanceMeters = d,
            targetLat = destPoint?.first,
            targetLon = destPoint?.second,
            next = "目的地に到着",
            remainingMinutes = remaining,
            arrival = itin.arrival,
            maneuver = ManeuverType.STRAIGHT,
            remainingRoadMeters = totalMeters
        )
    }

    val firstLeg = legs.firstOrNull()
    if (firstLeg != null && firstLeg.isWalk) {
        val nextIdx = busIdx.firstOrNull()
        val nextLeg = if (nextIdx != null) legs[nextIdx] else null
        val targetPoint = firstLeg.path.lastOrNull()
        val isBike = travelMode == TravelMode.BICYCLE || firstLeg.lineName == "自転車"
        val nextText = if (nextLeg != null && nextLeg.depTime != null) {
            "その後、${hm(nextLeg.depTime)}発 ${nextLeg.lineName} に乗車"
        } else {
            "その後、乗換"
        }

        if (location != null && firstLeg.path.size >= 2) {
            val roadInfo = evaluateRoadTurnByTurn(
                path = firstLeg.path,
                curLat = location.latitude,
                curLon = location.longitude,
                destName = firstLeg.toName,
                isBike = isBike,
                scheduledArrival = nextLeg?.depTime ?: itin.arrival
            )
            return Guidance(
                kind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK,
                title = roadInfo.title,
                subtitle = roadInfo.subtitle,
                distanceMeters = roadInfo.distToManeuver,
                targetLat = roadInfo.targetLat,
                targetLon = roadInfo.targetLon,
                next = nextText,
                remainingMinutes = remaining,
                arrival = itin.arrival,
                maneuver = roadInfo.maneuver,
                remainingRoadMeters = roadInfo.totalRemainingMeters
            )
        }

        val d: Int? = if (location != null && targetPoint != null) {
            val r = FloatArray(1)
            Location.distanceBetween(location.latitude, location.longitude, targetPoint.first, targetPoint.second, r)
            r[0].toInt()
        } else {
            firstLeg.walkMeters.takeIf { it > 0 }
        }
        val modeVerb = if (isBike) "自転車で向かう" else "徒歩で向かう"
        return Guidance(
            kind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK,
            title = "${firstLeg.toName}へ",
            subtitle = "$modeVerb · 約${formatDurationHoursMinutes(firstLeg.walkMinutes)}",
            distanceMeters = d,
            targetLat = targetPoint?.first,
            targetLon = targetPoint?.second,
            next = nextText,
            remainingMinutes = remaining,
            arrival = itin.arrival,
            maneuver = ManeuverType.STRAIGHT,
            remainingRoadMeters = firstLeg.walkMeters
        )
    }

    val activeTransitPos = busIdx.indexOfFirst { idx ->
        val l = legs[idx]
        l.arrTime == null || now.isBefore(l.arrTime)
    }.let { if (it >= 0) it else 0 }
    val curLeg = legs[busIdx[activeTransitPos]]
    val dep = curLeg.depTime ?: now
    val head = "${curLeg.lineName} ${if (curLeg.trainType.isBlank()) "" else curLeg.trainType + " "}${YamanoteHeadsignResolver.formatHeadsignForDisplay(curLeg.headsign)}"
    val boardPoint = curLeg.path.firstOrNull()
    val d: Int? = if (location != null && boardPoint != null) {
        val r = FloatArray(1)
        Location.distanceBetween(location.latitude, location.longitude, boardPoint.first, boardPoint.second, r)
        r[0].toInt()
    } else null

    val isTransferNow = activeTransitPos > 0 && now.isBefore(dep)
    val prevLeg = if (isTransferNow) legs[busIdx[activeTransitPos - 1]] else null

    return Guidance(
        kind = if (now.isBefore(dep)) GuidanceKind.WAIT else GuidanceKind.RIDE,
        title = if (isTransferNow && prevLeg != null) {
            "乗換: ${prevLeg.toName} ➔ ${curLeg.lineName}"
        } else if (now.isBefore(dep)) {
            "${curLeg.fromName}で乗車待ち"
        } else {
            "${curLeg.toName}で降車"
        },
        subtitle = "${hm(dep)}発 $head",
        distanceMeters = d,
        targetLat = boardPoint?.first,
        targetLon = boardPoint?.second,
        next = "その後、${curLeg.toName}で降車",
        remainingMinutes = remaining,
        arrival = itin.arrival
    )
}

// ナビの開始・終了
object NavigationController {
    fun start(context: Context, itin: Itinerary, travelMode: TravelMode = TravelMode.WALK) {
        val now = LocalDateTime.now()
        // 到着時刻が明らかに過去(30分以上前)の場合のみ警告
        if (itin.arrival.isBefore(now.minusMinutes(30))) {
            Toast.makeText(context, "過去の経路ではナビを開始できません", Toast.LENGTH_LONG).show()
            return
        }
        val effectiveMode = if (itin.routeKey.startsWith("bike_direct") || itin.legs.any { it.lineName == "自転車" }) {
            TravelMode.BICYCLE
        } else {
            travelMode
        }
        NavigationState.itinerary = itin
        NavigationState.travelMode = effectiveMode
        val initGuidance = runCatching {
            computeInitialGuidance(itin, effectiveMode, NavigationState.location)
        }.getOrNull() ?: Guidance(
            kind = if (effectiveMode == TravelMode.BICYCLE) GuidanceKind.BICYCLE else GuidanceKind.WALK,
            title = "案内を開始しました",
            subtitle = "目的地へ向かいます",
            distanceMeters = null,
            targetLat = null,
            targetLon = null,
            next = "目的地に到着",
            remainingMinutes = 0,
            arrival = itin.arrival,
            maneuver = ManeuverType.STRAIGHT
        )
        NavigationState.guidance = initGuidance
        NavigationState.remainingPath = itin.legs.flatMap { it.path }
        NavigationState.alertsMuted = false
        NavigationState.active = true
        TransitStatusWidgetProvider.requestUpdate(context)
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, NavigationService::class.java)
            )
        } catch (e: Exception) {
            // XiaomiなどのFGS制約でサービス起動が拒否されても、アプリ画面内ナビは継続できるようにする
        }
    }

    fun stop(context: Context) {
        runCatching { context.stopService(Intent(context, NavigationService::class.java)) }
        NavigationState.active = false
        NavigationState.guidance = null
        NavigationState.remainingPath = null
        NavigationState.alertsMuted = false
        TransitDeadReckoningEngine.reset()
        TransitStatusWidgetProvider.requestUpdate(context)
    }
}

// 位置情報を使い続けて、案内の更新と通知を行うサービス
class NavigationService : Service() {

    companion object {
        private const val CHANNEL_STATUS = "nav_status"
        private const val CHANNEL_ALERT = "nav_alert"
        private const val NOTIF_STATUS = 1001
        private const val NOTIF_ALERT = 1002 // お知らせ通知用ID（1件のみ保持して上書き・適宜消去）
        private const val ACTION_STOP = "com.example.offlinetransitmap.NAV_STOP"
        private const val ACTION_TOGGLE_ALERT_MUTE = "com.example.offlinetransitmap.NAV_TOGGLE_ALERT_MUTE"
        private const val TICK_MS = 10_000L
        private const val ARRIVE_M = 120      // 降りる停留所に着いたとみなす距離(m)
        private const val NEAR_M = 500        // 「まもなく」を知らせる距離(m)
        private const val APPROACH_M = 40     // これより離れていたら「徒歩で向かう」案内にする距離(m)
        private const val ARRIVE_WALK_M = 50  // 目的地に着いたとみなす距離(m)
    }

    private val handler = Handler(Looper.getMainLooper())
    private val bgExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    @Volatile private var isServiceDestroyed = false
    private var route: Itinerary? = null
    private var lastLocation: Location? = null
    private val firedAlerts = HashSet<String>()
    private val finished = HashSet<Int>()
    private var lastRerouteTimeMs = 0L
    private var isReroutingInProgress = false
    // 電力最適化: 適応型GPSプロファイル・通知IPC重複排除・パス再生成抑制
    private var activeGpsProfile: NavGpsProfile? = null
    private var lastGpsReconfigMs = 0L
    private var lastMoveLat = Double.NaN
    private var lastMoveLon = Double.NaN
    private var lastMoveTimeMs = 0L
    private var lastConquestLat = Double.NaN
    private var lastConquestLon = Double.NaN
    private var lastStatusTitle: String? = null
    private var lastStatusText: String? = null
    private var lastStatusNotifyMs = 0L
    private var cachedFullPathRoute: Itinerary? = null
    private var cachedFullPath: List<Pair<Double, Double>> = emptyList()
    private var lastRemainingHeadLat = Double.NaN
    private var lastRemainingHeadLon = Double.NaN
    private var lastRemainingSize = -1

    private fun getCachedFullPath(r: Itinerary): List<Pair<Double, Double>> {
        if (cachedFullPathRoute === r && cachedFullPath.isNotEmpty()) return cachedFullPath
        val built = r.legs.flatMap { it.path }
        cachedFullPathRoute = r
        cachedFullPath = built
        return built
    }

    private fun updateGuidanceIfChanged(g: Guidance) {
        if (NavigationState.guidance != g) {
            NavigationState.guidance = g
        }
    }

    private fun updateRemainingPathIfNeeded(path: List<Pair<Double, Double>>, force: Boolean = false) {
        if (force || NavigationState.remainingPath == null || path.isEmpty()) {
            NavigationState.remainingPath = path
            val h = path.firstOrNull()
            lastRemainingHeadLat = h?.first ?: Double.NaN
            lastRemainingHeadLon = h?.second ?: Double.NaN
            lastRemainingSize = path.size
            return
        }
        val head = path.first()
        val movedEnough = lastRemainingHeadLat.isNaN() ||
            calcDistanceMeters(lastRemainingHeadLat, lastRemainingHeadLon, head.first, head.second) >= 15
        val sizeChangedEnough = kotlin.math.abs(path.size - lastRemainingSize) >= 2
        if (movedEnough || sizeChangedEnough) {
            NavigationState.remainingPath = path
            lastRemainingHeadLat = head.first
            lastRemainingHeadLon = head.second
            lastRemainingSize = path.size
        }
    }

    private fun isCurrentlyStationary(nowMs: Long): Boolean {
        if (lastMoveTimeMs == 0L) return false
        return (nowMs - lastMoveTimeMs) >= 15_000L
    }

    // ルート離脱時のオートリルート（非同期で最短・最適ルートを再探索）
    private fun triggerReroute(
        curLat: Double,
        curLon: Double,
        destPoint: Pair<Double, Double>,
        destName: String,
        isBike: Boolean,
        currentItin: Itinerary,
        legIndexToUpdate: Int = 0
    ) {
        if (isReroutingInProgress || isServiceDestroyed) return
        val nowMs = System.currentTimeMillis()
        // 連続リルート防止（クールダウン 4秒）
        if (nowMs - lastRerouteTimeMs < 4000L) return

        isReroutingInProgress = true
        NavigationState.isRerouting = true

        bgExecutor.execute {
            try {
                if (isServiceDestroyed) return@execute
                val router = RoadRouter.open(applicationContext)
                val mode = if (isBike) TravelMode.BICYCLE else TravelMode.WALK
                val roadRes = router?.route(curLat, curLon, destPoint.first, destPoint.second, mode)

                handler.post {
                    isReroutingInProgress = false
                    NavigationState.isRerouting = false
                    lastRerouteTimeMs = System.currentTimeMillis()
                    if (isServiceDestroyed || !NavigationState.active || route !== currentItin) return@post

                    if (roadRes != null && roadRes.path.size >= 2) {
                        val modeLabel = if (isBike) "自転車" else "徒歩"
                        val updatedLeg = RouteLeg(
                            isWalk = true,
                            fromName = "現在地",
                            toName = destName,
                            walkMinutes = roadRes.durationMinutes,
                            walkMeters = roadRes.distanceMeters,
                            lineName = modeLabel,
                            trainType = modeLabel,
                            path = roadRes.path
                        )
                        val newLegs = currentItin.legs.toMutableList()
                        if (legIndexToUpdate in newLegs.indices) {
                            newLegs[legIndexToUpdate] = updatedLeg
                        } else {
                            newLegs.add(updatedLeg)
                        }
                        val now = LocalDateTime.now()
                        val preservedKey = if (newLegs.size == 1 && currentItin.routeKey.isBlank()) {
                            if (isBike) "bike_direct" else "walk_direct"
                        } else {
                            currentItin.routeKey
                        }
                        val updatedItin = currentItin.copy(
                            legs = newLegs,
                            arrival = if (newLegs.size == 1) now.plusMinutes(roadRes.durationMinutes.toLong()) else currentItin.arrival,
                            routeKey = preservedKey
                        )
                        route = updatedItin
                        NavigationState.itinerary = updatedItin
                        updateRemainingPathIfNeeded(roadRes.path, force = true)

                        // ユーザーへの通知とトースト
                        val alertKey = "reroute_${System.currentTimeMillis() / 15000L}"
                        alert(alertKey, "新しいルートを検索しました", "${destName}方面へのルートを再計算しました")
                        Toast.makeText(applicationContext, "ルートを再検索しました", Toast.LENGTH_SHORT).show()

                        // 新ルートで即座に案内を再評価
                        evaluate()
                    }
                }
            } catch (e: Exception) {
                handler.post {
                    isReroutingInProgress = false
                    NavigationState.isRerouting = false
                }
            }
        }
    }

    // 現在乗車中（または乗車案内中）の公共交通レグ（電車・バス）を取得
    private fun getCurrentActiveTransitLeg(): RouteLeg? {
        val r = route ?: return null
        val legs = r.legs
        val busIdx = legs.indices.filter { !legs[it].isWalk && legs[it].depTime != null && legs[it].arrTime != null && legs[it].lineName != "自転車" }
        for (i in busIdx) {
            if (!finished.contains(i)) {
                return legs[i]
            }
        }
        return null
    }

    // 状況を見直すタイマー（状態・省電力モード・フォアグラウンド有無に応じた適応周期）
    private val ticker = object : Runnable {
        override fun run() {
            val now = LocalDateTime.now()
            val curTransitLeg = getCurrentActiveTransitLeg()
            val currentGuidanceKind = NavigationState.guidance?.kind
            val isRidingTransit = curTransitLeg != null && !curTransitLeg.isWalk &&
                currentGuidanceKind == GuidanceKind.RIDE &&
                (curTransitLeg.depTime == null || !now.isBefore(curTransitLeg.depTime))
            if (isRidingTransit && curTransitLeg != null) {
                // 実際に電車・バスに乗車中（RIDE かつ発車時刻以降）のトンネル・地下区間のみ自律航法を実行
                val drLocation = TransitDeadReckoningEngine.step(curTransitLeg, now)
                if (drLocation != null && TransitDeadReckoningEngine.isDeadReckoningActive) {
                    lastLocation = drLocation
                    NavigationState.location = drLocation
                }
            } else {
                // 徒歩・自転車・駅待機中（WALK / BICYCLE / WAIT）は絶対に線路推測航法で座標を動かさない
                TransitDeadReckoningEngine.disengageIfNotRiding()
            }
            evaluate()
            val desiredProfile = resolveNavGpsProfile(
                kind = NavigationState.guidance?.kind,
                isStationary = isCurrentlyStationary(System.currentTimeMillis()),
                isTrainOrBus = isRidingTransit,
                batterySaverMode = NavigationState.batterySaverMode,
                isAppForeground = NavigationState.isAppForeground
            )
            maybeUpdateGpsProfile(desiredProfile)
            handler.postDelayed(this, desiredProfile.tickerIntervalMs)
        }
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val nowMs = System.currentTimeMillis()
            val lat = location.latitude
            val lon = location.longitude
            val acc = location.accuracy

            // 移動・静止判定を更新（8m以上移動または0.6m/s以上で移動中と判定）
            val movedFromAnchor = lastMoveLat.isNaN() ||
                calcDistanceMeters(lastMoveLat, lastMoveLon, lat, lon) >= 8
            if (movedFromAnchor || (location.hasSpeed() && location.speed >= 0.6f)) {
                lastMoveLat = lat
                lastMoveLon = lon
                lastMoveTimeMs = nowMs
            }

            val curTransitLeg = getCurrentActiveTransitLeg()
            val ridingLegForDr = if (NavigationState.guidance?.kind == GuidanceKind.RIDE) curTransitLeg else null
            TransitDeadReckoningEngine.onRealGpsReceived(location, ridingLegForDr)
            val lineHint = curTransitLeg?.lineName
            val typeHint = curTransitLeg?.trainType
            if (acc <= 120f && (lastConquestLat.isNaN() || calcDistanceMeters(lastConquestLat, lastConquestLon, lat, lon) >= 80)) {
                lastConquestLat = lat
                lastConquestLon = lon
                runCatching {
                    bgExecutor.execute {
                        runCatching {
                            ConquestRepository.recordGpsPoint(
                                context = applicationContext,
                                lat = lat,
                                lon = lon,
                                accuracyMeters = acc,
                                activeLineHint = lineHint,
                                activeTrainTypeHint = typeHint
                            )
                        }
                    }
                }
            }
            lastLocation = location
            NavigationState.location = location
            evaluate()
        }

        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            isServiceDestroyed = false
            runCatching { createChannels() }
            if (intent?.action == ACTION_TOGGLE_ALERT_MUTE && NavigationState.itinerary != null) {
                NavigationState.alertsMuted = !NavigationState.alertsMuted
                if (NavigationState.alertsMuted) dismissAlert()
                val curTitle = lastStatusTitle ?: NavigationState.guidance?.title ?: "ナビゲーション中"
                val curText = lastStatusText ?: NavigationState.guidance?.subtitle ?: ""
                runCatching {
                    getSystemService(NotificationManager::class.java)?.notify(NOTIF_STATUS, buildStatus(curTitle, curText))
                }
                return START_NOT_STICKY
            }
            if (intent?.action == ACTION_STOP || NavigationState.itinerary == null) {
                // startForegroundService で起動された直後の ForegroundServiceDidNotStartInTimeException を防止
                val stopNotif = runCatching { buildStatus("ナビゲーション終了", "案内を終了しています") }.getOrNull()
                if (stopNotif != null) startAsForeground(stopNotif)
                stopSelf()
                return START_NOT_STICKY
            }
            val itin = NavigationState.itinerary ?: run {
                stopSelf()
                return START_NOT_STICKY
            }
            route = itin
            firedAlerts.clear()
            finished.clear()
            activeGpsProfile = null
            lastGpsReconfigMs = 0L
            lastMoveLat = Double.NaN
            lastMoveLon = Double.NaN
            lastMoveTimeMs = System.currentTimeMillis()
            lastStatusTitle = null
            lastStatusText = null
            lastStatusNotifyMs = 0L
            cachedFullPathRoute = null
            cachedFullPath = emptyList()
            lastRemainingHeadLat = Double.NaN
            lastRemainingHeadLon = Double.NaN
            lastRemainingSize = -1
            val isBike = NavigationState.travelMode == TravelMode.BICYCLE || itin.routeKey.startsWith("bike_direct") || itin.legs.any { it.lineName == "自転車" }
            val destName = itin.legs.lastOrNull()?.toName ?: "目的地"
            val statusTitle = if (isBike) "自転車で${destName}へ" else "徒歩で${destName}へ"
            val initialNotif = runCatching { buildStatus(statusTitle, "案内を開始しました") }.getOrNull()
            if (initialNotif != null && !startAsForeground(initialNotif)) {
                stopSelf()
                return START_NOT_STICKY
            }
            requestLocation()
            runCatching { evaluate() }
            handler.removeCallbacks(ticker)
            handler.post(ticker)
        } catch (e: Throwable) {
            // プロセス強制終了を防止
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        handler.removeCallbacks(ticker)
        runCatching { bgExecutor.shutdownNow() }
        runCatching {
            (getSystemService(Context.LOCATION_SERVICE) as? LocationManager)?.removeUpdates(listener)
        }
        dismissAlert()
        TransitDeadReckoningEngine.reset()
        NavigationState.isRerouting = false
        NavigationState.active = false
        super.onDestroy()
    }

    private fun startAsForeground(n: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= 29) {
            val success = runCatching {
                startForeground(NOTIF_STATUS, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            }.isSuccess
            if (success) return true
            return runCatching {
                startForeground(NOTIF_STATUS, n)
            }.isSuccess
        }
        return runCatching {
            startForeground(NOTIF_STATUS, n)
        }.isSuccess
    }

    private fun createChannels() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_STATUS, "ナビ(案内中の表示)", NotificationManager.IMPORTANCE_LOW)
            )
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ALERT, "ナビ(お知らせ)", NotificationManager.IMPORTANCE_HIGH)
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun applyGpsProfile(profile: NavGpsProfile, seedLastKnown: Boolean) {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        val hasFine = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_FINE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, android.Manifest.permission.ACCESS_COARSE_LOCATION) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) return

        try {
            runCatching { lm.removeUpdates(listener) }
            if (hasFine && lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.GPS_PROVIDER,
                        profile.gpsMinTimeMs,
                        profile.gpsMinDistanceM,
                        listener,
                        Looper.getMainLooper()
                    )
                }
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                runCatching {
                    lm.requestLocationUpdates(
                        LocationManager.NETWORK_PROVIDER,
                        profile.networkMinTimeMs,
                        profile.networkMinDistanceM,
                        listener,
                        Looper.getMainLooper()
                    )
                }
            }
            activeGpsProfile = profile
            lastGpsReconfigMs = System.currentTimeMillis()
            if (seedLastKnown) {
                for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                    val l = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
                    if (l != null && (lastLocation == null || l.time > lastLocation!!.time)) lastLocation = l
                }
                NavigationState.location = lastLocation
            }
        } catch (e: Exception) {
            // プロバイダや権限の例外でサービス全体を落とさない
        }
    }

    private fun maybeUpdateGpsProfile(desired: NavGpsProfile) {
        val cur = activeGpsProfile
        if (cur != null &&
            cur.gpsMinTimeMs == desired.gpsMinTimeMs &&
            cur.gpsMinDistanceM == desired.gpsMinDistanceM &&
            cur.networkMinTimeMs == desired.networkMinTimeMs
        ) {
            return
        }
        val nowMs = System.currentTimeMillis()
        // 高頻度モードへ戻すときは即座に適用し、省電力モードへの降格は8秒のヒステリシスを設ける
        val isUpgrading = cur != null && desired.gpsMinTimeMs < cur.gpsMinTimeMs
        if (!isUpgrading && cur != null && (nowMs - lastGpsReconfigMs) < 8_000L) {
            return
        }
        applyGpsProfile(desired, seedLastKnown = false)
    }

    @SuppressLint("MissingPermission")
    private fun requestLocation() {
        val initProfile = resolveNavGpsProfile(
            kind = NavigationState.guidance?.kind,
            isStationary = false,
            isTrainOrBus = getCurrentActiveTransitLeg() != null,
            batterySaverMode = NavigationState.batterySaverMode,
            isAppForeground = NavigationState.isAppForeground
        )
        applyGpsProfile(initProfile, seedLastKnown = true)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun buildStatus(title: String, text: String): Notification {
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, NavigationService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleMute = PendingIntent.getService(
            this, 2,
            Intent(this, NavigationService::class.java).setAction(ACTION_TOGGLE_ALERT_MUTE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openStatus = AppShortcutIntent.buildPendingIntent(
            this, 3,
            AppShortcutIntent.buildActionIntent(this, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
        )
        val spec = buildRichNavNotificationSpec(
            title = title,
            baseText = text,
            guidance = NavigationState.guidance,
            itinerary = route ?: NavigationState.itinerary,
            alertsMuted = NavigationState.alertsMuted
        )
        val muteLabel = if (NavigationState.alertsMuted) "アラートON" else "消音"
        val builder = NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(spec.expandedText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setContentIntent(openAppIntent())
            .addAction(0, "運行情報", openStatus)
            .addAction(0, muteLabel, toggleMute)
            .addAction(0, "ナビ終了", stop)
        if (spec.subText.isNotBlank()) {
            builder.setSubText(spec.subText)
        }
        spec.progressPercent?.let { pct ->
            builder.setProgress(100, pct, false)
        }
        return builder.build()
    }

    private fun showStatus(title: String, text: String) {
        val nowMs = System.currentTimeMillis()
        // 同一内容の通知IPC連打を完全抑止（タイトル変更は即時、距離などの小変更は3秒以上あけて更新）
        if (title == lastStatusTitle && text == lastStatusText) return
        if (title == lastStatusTitle && (nowMs - lastStatusNotifyMs) < 3_000L) return
        val titleChanged = title != lastStatusTitle
        lastStatusTitle = title
        lastStatusText = text
        lastStatusNotifyMs = nowMs
        runCatching {
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_STATUS, buildStatus(title, text))
        }
        if (titleChanged) {
            TransitStatusWidgetProvider.requestUpdate(this)
        }
    }

    // 音や振動つきのお知らせ(同じ key では1回だけ、通知が溜まらないよう最新1件に上書き)
    private fun alert(key: String, title: String, text: String) {
        if (!firedAlerts.add(key)) return
        if (NavigationState.alertsMuted) return
        runCatching {
            val n = NotificationCompat.Builder(this, CHANNEL_ALERT)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setDefaults(NotificationCompat.DEFAULT_ALL)
                .setAutoCancel(true)
                .setContentIntent(openAppIntent())
                .build()
            getSystemService(NotificationManager::class.java)?.notify(NOTIF_ALERT, n)
        }
    }

    private fun dismissAlert() {
        runCatching {
            getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ALERT)
        }
    }

    private fun distanceTo(point: Pair<Double, Double>?): Int? {
        val l = lastLocation ?: return null
        if (point == null) return null
        val r = FloatArray(1)
        Location.distanceBetween(l.latitude, l.longitude, point.first, point.second, r)
        return r[0].toInt()
    }

    private fun distShort(m: Int?): String = when {
        m == null -> ""
        m >= 1000 -> String.format("%.1fkm", m / 1000.0)
        else -> "${m}m"
    }

    private fun minutesCeil(sec: Long): Long = if (sec <= 0) 0 else (sec + 59) / 60

    // 降りたあとの「その後、…」の文
    private fun afterRideText(pos: Int, busIdx: List<Int>, r: Itinerary): String {
        val i = busIdx[pos]
        if (pos < busIdx.lastIndex) {
            val nextIdx = busIdx[pos + 1]
            val next = r.legs[nextIdx]
            val walk = if (nextIdx > i + 1) r.legs[i + 1] else null
            val w = if (walk != null) "徒歩約${walk.walkMinutes}分で${next.fromName}へ、" else ""
            val d = next.depTime?.let { hm(it) } ?: ""
            return "その後、$w${d}発 ${next.lineName} に乗換"
        }
        val tail = r.legs.getOrNull(i + 1)
        return if (tail != null && tail.isWalk) {
            "その後、徒歩約${tail.walkMinutes}分で${tail.toName}へ"
        } else {
            "その後、目的地に到着"
        }
    }

    // バスの区間 pos(busIdx の何番目か)が終わったときの案内
    private fun onLegFinished(pos: Int, busIdx: List<Int>, r: Itinerary) {
        val i = busIdx[pos]
        val leg = r.legs[i]
        val finalDestName = r.legs.lastOrNull()?.toName ?: ""
        val isDestStation = r.isDestStation ||
                finalDestName.endsWith("駅") || finalDestName.endsWith("停留所") || finalDestName.endsWith("のりば") ||
                leg.toName == finalDestName

        if (pos == busIdx.lastIndex) {
            val tail = r.legs.getOrNull(i + 1)
            if (isDestStation || tail == null || !tail.isWalk) {
                // 目的地が駅の場合、到着時にお疲れ様でしたのアナウンスと共にナビを即座に終了
                alert("arrive", "お疲れ様でした。", "${leg.toName}に到着しました")
                stopSelf()
                return
            } else {
                alert(
                    "alight_last",
                    "${leg.toName}に着きました",
                    "${tail.toName}まで徒歩約${tail.walkMinutes}分です"
                )
            }
        } else {
            val nextIdx = busIdx[pos + 1]
            val next = r.legs[nextIdx]
            val walk = if (nextIdx > i + 1) r.legs[i + 1] else null
            val walkText = if (walk != null) "徒歩約${walk.walkMinutes}分で${next.fromName}へ。" else ""
            val platform = if (next.platform.isBlank()) "" else "(${next.platform})"
            val depText = next.depTime?.let { hm(it) } ?: ""
            alert(
                "transfer_$pos",
                "乗換: ${next.fromName}",
                "$walkText${depText}発 ${next.lineName} ${YamanoteHeadsignResolver.formatHeadsignForDisplay(next.headsign)}$platform に乗ります"
            )
        }
    }

    // 現在の状況を見直して、画面の案内と通知を更新する
    private fun evaluate() {
        val r = route ?: return
        val legs = r.legs
        val now = LocalDateTime.now()
        val busIdx = legs.indices.filter { !legs[it].isWalk && legs[it].depTime != null && legs[it].arrTime != null && legs[it].lineName != "自転車" }
        val remaining = minutesCeil(Duration.between(now, r.arrival).seconds)

        if (busIdx.isEmpty()) {
            val destPoint = legs.lastOrNull()?.path?.lastOrNull()
            val destName = legs.lastOrNull()?.toName ?: "目的地"
            if (destPoint == null) {
                stopSelf()
                return
            }
            val d = distanceTo(destPoint)
            val isBike = NavigationState.travelMode == TravelMode.BICYCLE || r.routeKey.startsWith("bike_direct") || legs.any { it.lineName == "自転車" }
            val modeKind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK
            val fullPath = getCachedFullPath(r)

            if (lastLocation != null && fullPath.size >= 2) {
                val curLat = lastLocation!!.latitude
                val curLon = lastLocation!!.longitude

                val roadInfo = evaluateRoadTurnByTurn(
                    path = fullPath,
                    curLat = curLat,
                    curLon = curLon,
                    destName = destName,
                    isBike = isBike,
                    scheduledArrival = r.arrival
                )
                updateRemainingPathIfNeeded(roadInfo.remainingPath)

                // 到着判定（GPS稼働中は距離ベースで判定し、予定時刻超過だけで勝手に終了しない）
                if (roadInfo.totalRemainingMeters <= ARRIVE_WALK_M || (d != null && d <= ARRIVE_WALK_M)) {
                    alert("arrive", "到着しました", "${destName}に到着しました")
                    stopSelf()
                    return
                }

                // ルート離脱（オフコース）検知時に自動リルート
                if (roadInfo.isOffCourse) {
                    triggerReroute(
                        curLat = curLat,
                        curLon = curLon,
                        destPoint = destPoint,
                        destName = destName,
                        isBike = isBike,
                        currentItin = r
                    )
                }

                // 曲がり角接近アラート（50m以内）
                if (roadInfo.maneuver != ManeuverType.STRAIGHT && roadInfo.maneuver != ManeuverType.ARRIVE && roadInfo.distToManeuver <= 50) {
                    val alertKey = "turn_${String.format("%.4f", roadInfo.targetLat)}_${String.format("%.4f", roadInfo.targetLon)}"
                    alert(alertKey, roadInfo.title, "${destName}方面へ")
                } else if (roadInfo.distToManeuver > 70 || roadInfo.maneuver == ManeuverType.STRAIGHT) {
                    // 曲がり角を通過して直進に入ったら古い曲がり角通知を自動消去
                    dismissAlert()
                }

                val title = if (NavigationState.isRerouting) "ルートを再探索中..." else roadInfo.title
                val subtitle = if (NavigationState.isRerouting) "最適なルートを計算しています" else roadInfo.subtitle

                updateGuidanceIfChanged(Guidance(
                    kind = modeKind,
                    title = title,
                    subtitle = subtitle,
                    distanceMeters = roadInfo.distToManeuver,
                    targetLat = roadInfo.targetLat,
                    targetLon = roadInfo.targetLon,
                    next = "目的地に到着",
                    remainingMinutes = roadInfo.remainingMinutes,
                    arrival = roadInfo.arrivalTime,
                    maneuver = if (NavigationState.isRerouting) ManeuverType.STRAIGHT else roadInfo.maneuver,
                    remainingRoadMeters = roadInfo.totalRemainingMeters
                ))
                showStatus(title, "$subtitle (残り${distShort(roadInfo.totalRemainingMeters)})")
                return
            }

            // 位置情報取得前等のフォールバック（大幅超過時のみ自動終了）
            if ((d != null && d <= ARRIVE_WALK_M) || (lastLocation == null && now.isAfter(r.arrival.plusMinutes(60)))) {
                alert("arrive", "到着しました", "${destName}に到着しました")
                stopSelf()
                return
            }
            val totalMin = legs.sumOf { it.walkMinutes }
            val modeVerb = if (isBike) "自転車で向かう" else "徒歩で向かう"
            val statusTitle = if (isBike) "自転車で${destName}へ" else "徒歩で${destName}へ"
            NavigationState.guidance = Guidance(
                kind = modeKind,
                title = "${destName}へ",
                subtitle = "$modeVerb · ${destName}方面 · 約${formatDurationHoursMinutes(totalMin)}",
                distanceMeters = d,
                targetLat = destPoint.first,
                targetLon = destPoint.second,
                next = "目的地に到着",
                remainingMinutes = remaining,
                arrival = r.arrival,
                maneuver = ManeuverType.STRAIGHT,
                remainingRoadMeters = legs.sumOf { it.walkMeters }
            )
            showStatus(statusTitle, "目的地まで${distShort(d)}")
            return
        }

        // 終わったバス区間を判定し、いま乗る(乗っている)区間を決める
        var cur = -1
        for (pos in busIdx.indices) {
            val i = busIdx[pos]
            if (finished.contains(i)) continue
            val leg = legs[i]
            val dep = leg.depTime
            val arr = leg.arrTime
            val isBus = isBusTransitLeg(leg)
            val near = dep != null && now.isAfter(dep) &&
                    (distanceTo(leg.path.lastOrNull()) ?: Int.MAX_VALUE) <= ARRIVE_M
            val delayAllowanceMin = if (isBus) 25L else 20L
            val timeOver = arr != null && now.isAfter(arr.plusMinutes(delayAllowanceMin))
            if (near || timeOver) {
                finished.add(i)
                onLegFinished(pos, busIdx, r)
                continue
            }
            cur = pos
            break
        }

        // すべてのバス・電車を降りたあと (降車駅から最終目的地への徒歩/自転車区間)
        if (cur == -1) {
            val lastRideLeg = busIdx.lastOrNull()?.let { legs[it] }
            val finalDestName = legs.lastOrNull()?.toName ?: ""
            val isDestStation = r.isDestStation ||
                    finalDestName.endsWith("駅") || finalDestName.endsWith("停留所") || finalDestName.endsWith("のりば") ||
                    (lastRideLeg != null && lastRideLeg.toName == finalDestName)

            if (isDestStation) {
                alert("arrive", "お疲れ様でした。", "${lastRideLeg?.toName ?: "目的地"}に到着しました")
                stopSelf()
                return
            }

            val tailIndex = busIdx.last() + 1
            val tail = legs.getOrNull(tailIndex)
            val dest = tail?.path?.lastOrNull()
            if (tail == null || dest == null) {
                stopSelf()
                return
            }
            val d = distanceTo(dest)
            val isBike = NavigationState.travelMode == TravelMode.BICYCLE || tail.lineName == "自転車"
            val modeKind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK

            // 目的地への道なりターンバイターン案内
            if (lastLocation != null && tail.path.size >= 2) {
                val curLat = lastLocation!!.latitude
                val curLon = lastLocation!!.longitude

                val roadInfo = evaluateRoadTurnByTurn(
                    path = tail.path,
                    curLat = curLat,
                    curLon = curLon,
                    destName = tail.toName,
                    isBike = isBike,
                    scheduledArrival = r.arrival
                )
                updateRemainingPathIfNeeded(roadInfo.remainingPath)

                // 到着判定（GPS稼働中は距離ベースで判定）
                if (roadInfo.totalRemainingMeters <= ARRIVE_WALK_M || (d != null && d <= ARRIVE_WALK_M)) {
                    alert("arrive", "到着しました", "${tail.toName}に到着しました")
                    stopSelf()
                    return
                }

                // ルート離脱（オフコース）検知時に自動リルート
                if (roadInfo.isOffCourse) {
                    triggerReroute(
                        curLat = curLat,
                        curLon = curLon,
                        destPoint = dest,
                        destName = tail.toName,
                        isBike = isBike,
                        currentItin = r,
                        legIndexToUpdate = tailIndex
                    )
                }

                // 曲がり角接近アラート（50m以内）
                if (roadInfo.maneuver != ManeuverType.STRAIGHT && roadInfo.maneuver != ManeuverType.ARRIVE && roadInfo.distToManeuver <= 50) {
                    val alertKey = "turn_${String.format("%.4f", roadInfo.targetLat)}_${String.format("%.4f", roadInfo.targetLon)}"
                    alert(alertKey, roadInfo.title, "${tail.toName}方面へ")
                } else if (roadInfo.distToManeuver > 70 || roadInfo.maneuver == ManeuverType.STRAIGHT) {
                    dismissAlert()
                }

                val title = if (NavigationState.isRerouting) "ルートを再探索中..." else roadInfo.title
                val subtitle = if (NavigationState.isRerouting) "最適なルートを計算しています" else roadInfo.subtitle

                updateGuidanceIfChanged(Guidance(
                    kind = modeKind,
                    title = title,
                    subtitle = subtitle,
                    distanceMeters = roadInfo.distToManeuver,
                    targetLat = roadInfo.targetLat,
                    targetLon = roadInfo.targetLon,
                    next = "目的地に到着",
                    remainingMinutes = roadInfo.remainingMinutes,
                    arrival = roadInfo.arrivalTime,
                    maneuver = if (NavigationState.isRerouting) ManeuverType.STRAIGHT else roadInfo.maneuver,
                    remainingRoadMeters = roadInfo.totalRemainingMeters
                ))
                showStatus(title, "$subtitle (残り${distShort(roadInfo.totalRemainingMeters)})")
                return
            }

            if ((d != null && d <= ARRIVE_WALK_M) || (lastLocation == null && now.isAfter(r.arrival.plusMinutes(60)))) {
                alert("arrive", "到着しました", "${tail.toName}(目的地)に到着しました")
                stopSelf()
                return
            }
            val modeVerb = if (isBike) "自転車で向かう" else "徒歩で向かう"
            NavigationState.guidance = Guidance(
                kind = modeKind,
                title = "${tail.toName}へ",
                subtitle = "$modeVerb · 約${formatDurationHoursMinutes(tail.walkMinutes)}",
                distanceMeters = d,
                targetLat = dest.first,
                targetLon = dest.second,
                next = "その後、目的地に到着",
                remainingMinutes = remaining,
                arrival = r.arrival,
                maneuver = ManeuverType.STRAIGHT,
                remainingRoadMeters = tail.walkMeters
            )
            showStatus(if (isBike) "自転車で${tail.toName}へ" else "徒歩で${tail.toName}へ", "目的地まで${distShort(d)}")
            return
        }

        val leg = legs[busIdx[cur]]
        val dep = leg.depTime ?: return
        val arr = leg.arrTime ?: return
        val head = "${leg.lineName} ${if (leg.trainType.isBlank()) "" else leg.trainType + " "}${YamanoteHeadsignResolver.formatHeadsignForDisplay(leg.headsign)}"
        val boardPoint = leg.path.firstOrNull()
        val alightPoint = leg.path.lastOrNull()

        if (now.isBefore(dep)) {
            // 乗る前 (乗車駅へ徒歩/自転車で向かう、または駅構内で乗車待ち)
            val sec = Duration.between(now, dep).seconds
            val platform = if (leg.platform.isBlank()) "" else "(${leg.platform})"
            val boardDist = distanceTo(boardPoint)
            if (sec <= 60) {
                firedAlerts.add("board5_$cur")
                alert("board1_$cur", "まもなく出発(あと1分以内)", "${hm(dep)}発 $head / ${leg.fromName}$platform")
            } else if (sec <= 300) {
                alert("board5_$cur", "乗車まであと${minutesCeil(sec)}分", "${hm(dep)}発 $head / ${leg.fromName}$platform")
            }

            val walkLegIndex = if (cur == 0) {
                if (legs.firstOrNull()?.isWalk == true) 0 else -1
            } else {
                val prevIdx = busIdx[cur] - 1
                if (prevIdx >= 0 && legs[prevIdx].isWalk) prevIdx else -1
            }
            val walkLeg = if (walkLegIndex >= 0) legs.getOrNull(walkLegIndex) else null
            val isBike = NavigationState.travelMode == TravelMode.BICYCLE || walkLeg?.lineName == "自転車"
            val modeKind = if (isBike) GuidanceKind.BICYCLE else GuidanceKind.WALK

            // 駅構内・隣接駅での乗換移動判定（cur > 0 かつ 徒歩移動が800m以内の駅乗換時は通常道路画面に戻さずLCD構内立体乗換モードを維持）
            val isStationTransfer = cur > 0 &&
                    (walkLeg == null || !walkLeg.isWalk || walkLeg.walkMeters <= 800) &&
                    (boardDist == null || boardDist <= 850)

            // 最初の乗車駅まで離れており（または800m超の長距離徒歩連絡で）、駅へのアクセスパスが存在する場合はターンバイターン道路案内
            if (!isStationTransfer && boardPoint != null && boardDist != null && boardDist > APPROACH_M) {
                if (lastLocation != null && walkLeg != null && walkLeg.isWalk && walkLeg.path.size >= 2) {
                    val curLat = lastLocation!!.latitude
                    val curLon = lastLocation!!.longitude

                    val roadInfo = evaluateRoadTurnByTurn(
                        path = walkLeg.path,
                        curLat = curLat,
                        curLon = curLon,
                        destName = leg.fromName,
                        isBike = isBike,
                        scheduledArrival = dep
                    )
                    val forwardTransitPaths = legs.subList(busIdx[cur], legs.size).flatMap { it.path }
                    updateRemainingPathIfNeeded(roadInfo.remainingPath + forwardTransitPaths)

                    // 駅へのアプローチ中に離脱した場合のリルート
                    if (roadInfo.isOffCourse) {
                        triggerReroute(
                            curLat = curLat,
                            curLon = curLon,
                            destPoint = boardPoint,
                            destName = leg.fromName,
                            isBike = isBike,
                            currentItin = r,
                            legIndexToUpdate = walkLegIndex
                        )
                    }

                    // 曲がり角接近アラート（50m以内）
                    if (roadInfo.maneuver != ManeuverType.STRAIGHT && roadInfo.maneuver != ManeuverType.ARRIVE && roadInfo.distToManeuver <= 50) {
                        val alertKey = "turn_${String.format("%.4f", roadInfo.targetLat)}_${String.format("%.4f", roadInfo.targetLon)}"
                        alert(alertKey, roadInfo.title, "${leg.fromName}方面へ")
                    } else if (roadInfo.distToManeuver > 70 || roadInfo.maneuver == ManeuverType.STRAIGHT) {
                        dismissAlert()
                    }

                    val title = if (NavigationState.isRerouting) "ルートを再探索中..." else roadInfo.title
                    val subtitle = if (NavigationState.isRerouting) "乗車駅へのルートを計算しています" else "${leg.fromName}方面 · ${hm(dep)}発 $head$platform"

                    NavigationState.guidance = Guidance(
                        kind = modeKind,
                        title = title,
                        subtitle = subtitle,
                        distanceMeters = roadInfo.distToManeuver,
                        targetLat = roadInfo.targetLat,
                        targetLon = roadInfo.targetLon,
                        next = "その後、${hm(dep)}発 ${leg.lineName} に乗車",
                        remainingMinutes = remaining,
                        arrival = r.arrival,
                        maneuver = if (NavigationState.isRerouting) ManeuverType.STRAIGHT else roadInfo.maneuver,
                        remainingRoadMeters = roadInfo.totalRemainingMeters
                    )
                    showStatus(
                        title,
                        "${hm(dep)}発 $head$platform (乗車駅まで残り${distShort(roadInfo.totalRemainingMeters)})"
                    )
                    return
                }

                // 道路パス未取得時などのフォールバック
                val modeVerb = if (isBike) "自転車で向かう" else "徒歩で向かう"
                NavigationState.remainingPath = legs.subList(if (walkLegIndex >= 0) walkLegIndex else busIdx[cur], legs.size).flatMap { it.path }
                NavigationState.guidance = Guidance(
                    kind = modeKind,
                    title = "${leg.fromName}へ",
                    subtitle = "$modeVerb · ${hm(dep)}発 $head$platform",
                    distanceMeters = boardDist,
                    targetLat = boardPoint.first,
                    targetLon = boardPoint.second,
                    next = "その後、${hm(dep)}発 ${leg.lineName} に乗車",
                    remainingMinutes = remaining,
                    arrival = r.arrival,
                    maneuver = ManeuverType.STRAIGHT,
                    remainingRoadMeters = boardDist
                )
            } else if (isStationTransfer) {
                // 駅構内・隣接駅での乗換移動＆乗車待ち（TrainLCDモニターで駅立体構造図＆乗換ルートを表示）
                val prevLeg = legs[busIdx[cur - 1]]
                NavigationState.remainingPath = legs.subList(if (walkLegIndex >= 0) walkLegIndex else busIdx[cur], legs.size).flatMap { it.path }
                NavigationState.guidance = Guidance(
                    kind = GuidanceKind.WAIT,
                    title = "乗換: ${prevLeg.toName} ➔ ${leg.lineName}",
                    subtitle = "${hm(dep)}発 $head$platform · あと${minutesCeil(sec)}分",
                    distanceMeters = boardDist,
                    targetLat = boardPoint?.first,
                    targetLon = boardPoint?.second,
                    next = "その後、${leg.toName}で降車(${hm(arr)}着)",
                    remainingMinutes = remaining,
                    arrival = r.arrival,
                    maneuver = ManeuverType.STRAIGHT,
                    remainingRoadMeters = walkLeg?.walkMeters ?: boardDist
                )
            } else {
                // 駅ホームまたは乗り場に到着（乗車待ち）
                NavigationState.remainingPath = legs.subList(busIdx[cur], legs.size).flatMap { it.path }
                NavigationState.guidance = Guidance(
                    kind = GuidanceKind.WAIT,
                    title = "${leg.fromName}で乗車待ち",
                    subtitle = "${hm(dep)}発 $head$platform · あと${minutesCeil(sec)}分",
                    distanceMeters = null,
                    targetLat = null,
                    targetLon = null,
                    next = "その後、${leg.toName}で降車(${hm(arr)}着)",
                    remainingMinutes = remaining,
                    arrival = r.arrival,
                    maneuver = ManeuverType.STRAIGHT
                )
            }
            showStatus(
                "あと${minutesCeil(sec)}分で乗車: ${leg.fromName}",
                "${hm(dep)}発 $head$platform" + (if (boardDist != null) " · 約${distShort(boardDist)}" else "")
            )
        } else {
            // 乗っている間
            val sec = Duration.between(now, arr).seconds
            val toDist = distanceTo(alightPoint)
            val isBusLeg = isBusTransitLeg(leg)
            val busState = if (isBusLeg) {
                resolveBusMonitorState(
                    busLeg = leg,
                    location = lastLocation,
                    now = now,
                    isRiding = true
                )
            } else null

            if (busState != null) {
                if (busState.isAlightNext) {
                    // バス最大の乗越し防止機能：1つ前の停留所を通過した直後に降車ボタン案内アラートを発火
                    val nextDistLabel = busState.distanceToNextStopMeters?.let { "約${distShort(it)}・" } ?: ""
                    alert(
                        "bus_buzzer_$cur",
                        "次で降車！降車ボタンを押してください",
                        "次は ${busState.alightingStopName} です（${nextDistLabel}${hm(busState.estimatedAlightTime)}着予定）"
                    )
                } else if ((toDist != null && toDist <= NEAR_M) || sec <= 120) {
                    alert("near_$cur", "まもなく${leg.toName}", "降りる準備をしてください(${hm(arr)}着予定)")
                }
            } else if ((toDist != null && toDist <= NEAR_M) || sec <= 120) {
                alert("near_$cur", "まもなく${leg.toName}", "降りる準備をしてください(${hm(arr)}着予定)")
            }

            // 乗車中も前方ルートを線路・道路ポリライン上の射影点からリアルタイム追従更新（線路外への斜め折れ・ズレを防止）
            if (lastLocation != null && leg.path.size >= 2) {
                val curLat = lastLocation!!.latitude
                val curLon = lastLocation!!.longitude
                val (closestSegIdx, distToSegM) = findClosestSegment(curLat, curLon, leg.path)
                val segStart = leg.path[closestSegIdx.coerceIn(0, leg.path.size - 2)]
                val segEnd = leg.path[(closestSegIdx + 1).coerceIn(1, leg.path.size - 1)]
                val snappedHead = if (distToSegM <= 800.0) {
                    val cosLat = kotlin.math.cos(Math.toRadians(curLat))
                    val bx = (segEnd.second - segStart.second) * cosLat
                    val by = segEnd.first - segStart.first
                    val px = (curLon - segStart.second) * cosLat
                    val py = curLat - segStart.first
                    val lenSq = bx * bx + by * by
                    val t = if (lenSq > 1e-12) ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0) else 0.0
                    Pair(segStart.first + (segEnd.first - segStart.first) * t, segStart.second + (segEnd.second - segStart.second) * t)
                } else {
                    Pair(curLat, curLon)
                }
                val nextIdx = (closestSegIdx + 1).coerceAtMost(leg.path.size - 1)
                val rideRemaining = ArrayList<Pair<Double, Double>>(leg.path.size - nextIdx + 1)
                rideRemaining.add(snappedHead)
                rideRemaining.addAll(leg.path.subList(nextIdx, leg.path.size))
                val afterRidePaths = legs.subList(busIdx[cur] + 1, legs.size).flatMap { it.path }
                updateRemainingPathIfNeeded(rideRemaining + afterRidePaths)
            } else {
                updateRemainingPathIfNeeded(legs.subList(busIdx[cur], legs.size).flatMap { it.path })
            }

            if (busState != null) {
                val busTitle = if (busState.isAlightNext) {
                    "次で降車: ${busState.alightingStopName}"
                } else {
                    "次は ${busState.nextStopName}（あと${busState.stopsUntilAlight}停）"
                }
                val busLabel = busState.routeNumber.ifBlank { leg.lineName }
                val busSubtitle = "降車: ${busState.alightingStopName} (${hm(busState.estimatedAlightTime)}着 · あと${busState.etaToAlightMinutes}分) · $busLabel"
                updateGuidanceIfChanged(Guidance(
                    GuidanceKind.RIDE, busTitle, busSubtitle,
                    busState.distanceToNextStopMeters ?: toDist,
                    alightPoint?.first, alightPoint?.second,
                    afterRideText(cur, busIdx, r), remaining, r.arrival
                ))
                showStatus(
                    if (busState.isAlightNext) "次で降車: ${busState.alightingStopName}（降車ボタンを押してください）"
                    else "バス乗車中: 次は${busState.nextStopName}（降車まであと${busState.stopsUntilAlight}停）",
                    "${hm(busState.estimatedAlightTime)}着予定(あと${busState.etaToAlightMinutes}分) · $busLabel"
                )
            } else {
                updateGuidanceIfChanged(Guidance(
                    GuidanceKind.RIDE, "${leg.toName}で降車",
                    "${hm(arr)}着予定 · あと${minutesCeil(sec)}分 · $head",
                    toDist, alightPoint?.first, alightPoint?.second,
                    afterRideText(cur, busIdx, r), remaining, r.arrival
                ))
                showStatus(
                    "乗車中: ${leg.toName}まで",
                    "${hm(arr)}着予定(あと${minutesCeil(sec)}分)" +
                            (if (toDist != null) " · 約${distShort(toDist)}" else "") + " · $head"
                )
            }
        }
    }
}