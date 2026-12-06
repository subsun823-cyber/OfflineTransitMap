package com.example.offlinetransitmap

import android.location.Location
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

// ============================================================================
// バス判定・事業者テーマ・進行状態エンジン（純粋Kotlin・単体テスト対応）
// ============================================================================

private val BUS_OPERATOR_KEYWORDS = listOf(
    "バス", "西東京", "神奈中", "神奈川中央", "国際興業", "立川バス", "関東バス",
    "都営バス", "京王バス", "京王電鉄バス", "東急バス", "小田急バス", "西武バス",
    "東武バス", "京急バス", "京成バス", "臨港バス", "横浜市営バス", "川崎市バス",
    "コミュニティ", "はちバス", "ちゅうバス", "ムーバス", "ぶんバス", "くるりんバス"
)

/**
 * 公共交通レグが路線バスかどうかを全事業者網羅で判定する。
 */
internal fun isBusTransitLeg(leg: RouteLeg?): Boolean {
    if (leg == null || leg.isWalk || leg.lineName == "自転車") return false
    val combined = "${leg.operatorLabel} ${leg.lineName} ${leg.trainType}"
    return BUS_OPERATOR_KEYWORDS.any { combined.contains(it) }
}

internal data class BusOperatorTheme(
    val operatorName: String,
    val primaryAccent: Color,
    val secondaryAccent: Color,
    val headerBg: Color,
    val headerText: Color,
    val ribbonTop: Color,
    val ribbonBottom: Color,
    val isFlatFareDefault: Boolean
)

internal fun resolveBusOperatorTheme(
    operatorLabel: String,
    lineName: String,
    rawColor: Long = 0L
): BusOperatorTheme {
    val key = "$operatorLabel $lineName"
    return when {
        key.contains("西東京") -> BusOperatorTheme(
            operatorName = "西東京バス",
            primaryAccent = Color(0xFFC0262D),
            secondaryAccent = Color(0xFFD9C79E),
            headerBg = Color(0xFFFAF6EE),
            headerText = Color(0xFF14181F),
            ribbonTop = Color(0xFFE5D7B7),
            ribbonBottom = Color(0xFFC5B184),
            isFlatFareDefault = false
        )
        key.contains("京王") -> BusOperatorTheme(
            operatorName = "京王バス",
            primaryAccent = Color(0xFFDD0077),
            secondaryAccent = Color(0xFF00388B),
            headerBg = Color(0xFFF8FAFC),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF93C5FD),
            ribbonBottom = Color(0xFF3B82F6),
            isFlatFareDefault = false
        )
        key.contains("都営") -> BusOperatorTheme(
            operatorName = "都営バス",
            primaryAccent = Color(0xFF009E49),
            secondaryAccent = Color(0xFFF39800),
            headerBg = Color(0xFFF7FDF9),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF86EFAC),
            ribbonBottom = Color(0xFF16A34A),
            isFlatFareDefault = true
        )
        key.contains("東急") -> BusOperatorTheme(
            operatorName = "東急バス",
            primaryAccent = Color(0xFFDA0442),
            secondaryAccent = Color(0xFF64748B),
            headerBg = Color(0xFFF8FAFC),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFFFDA4AF),
            ribbonBottom = Color(0xFFE11D48),
            isFlatFareDefault = true
        )
        key.contains("小田急") -> BusOperatorTheme(
            operatorName = "小田急バス",
            primaryAccent = Color(0xFF007ED5),
            secondaryAccent = Color(0xFFDC2626),
            headerBg = Color(0xFFF4F9FF),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF93C5FD),
            ribbonBottom = Color(0xFF2563EB),
            isFlatFareDefault = true
        )
        key.contains("神奈中") || key.contains("神奈川中央") -> BusOperatorTheme(
            operatorName = "神奈中バス",
            primaryAccent = Color(0xFFD97706),
            secondaryAccent = Color(0xFFDC2626),
            headerBg = Color(0xFFFFFBEB),
            headerText = Color(0xFF1E1B18),
            ribbonTop = Color(0xFFFDE68A),
            ribbonBottom = Color(0xFFD97706),
            isFlatFareDefault = false
        )
        key.contains("関東") -> BusOperatorTheme(
            operatorName = "関東バス",
            primaryAccent = Color(0xFFB91C1C),
            secondaryAccent = Color(0xFF1E3A8A),
            headerBg = Color(0xFFFAF6EE),
            headerText = Color(0xFF14181F),
            ribbonTop = Color(0xFFFCA5A5),
            ribbonBottom = Color(0xFFB91C1C),
            isFlatFareDefault = true
        )
        key.contains("立川") -> BusOperatorTheme(
            operatorName = "立川バス",
            primaryAccent = Color(0xFF0284C7),
            secondaryAccent = Color(0xFF1D4ED8),
            headerBg = Color(0xFFF0F9FF),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF7DD3FC),
            ribbonBottom = Color(0xFF0284C7),
            isFlatFareDefault = false
        )
        key.contains("西武") -> BusOperatorTheme(
            operatorName = "西武バス",
            primaryAccent = Color(0xFF0080C6),
            secondaryAccent = Color(0xFF16A34A),
            headerBg = Color(0xFFF0F9FF),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF7DD3FC),
            ribbonBottom = Color(0xFF0080C6),
            isFlatFareDefault = false
        )
        key.contains("国際興業") -> BusOperatorTheme(
            operatorName = "国際興業バス",
            primaryAccent = Color(0xFF15803D),
            secondaryAccent = Color(0xFF84CC16),
            headerBg = Color(0xFFF0FDF4),
            headerText = Color(0xFF0F172A),
            ribbonTop = Color(0xFF86EFAC),
            ribbonBottom = Color(0xFF15803D),
            isFlatFareDefault = true
        )
        else -> {
            val accent = if (rawColor != 0L) Color(rawColor) else Color(0xFF0284C7)
            BusOperatorTheme(
                operatorName = operatorLabel.ifBlank { "路線バス" },
                primaryAccent = accent,
                secondaryAccent = Color(0xFF94A3B8),
                headerBg = Color(0xFFF8FAFC),
                headerText = Color(0xFF0F172A),
                ribbonTop = Color(0xFFCBD5E1),
                ribbonBottom = accent,
                isFlatFareDefault = false
            )
        }
    }
}

internal enum class BusLcdPhase {
    BEFORE_BOARDING,       // 乗車前・のりば案内
    RUNNING_BETWEEN_STOPS, // 停留所間を走行中（「次は 〇〇」）
    APPROACHING_STOP,      // 次停留所に接近中（「まもなく 〇〇」）
    STOPPING_AT            // 停留所に停車中（「ただいま 〇〇」）
}

internal enum class BusLcdPage {
    ROUTE_STOPS, // 次停留所・路線進行モニター（最優先）
    FARE_TABLE,  // 実車LECIP風 整理券・運賃表モニター
    ROUTE_INFO   // 系統・経由・行先・乗換接続案内
}

internal data class BusLcdStopItem(
    val index: Int,
    val name: String,
    val hiragana: String,
    val romaji: String,
    val etaMinutesFromNow: Int,
    val isPassed: Boolean,
    val isNext: Boolean,
    val isAlightStop: Boolean,
    val isTerminus: Boolean
)

internal data class BusFareZone(
    val ticketNumber: Int,
    val icFareYen: Int,
    val cashFareYen: Int,
    val isUserBoardingZone: Boolean
)

internal data class BusMonitorResolvedState(
    val phase: BusLcdPhase,
    val operatorTheme: BusOperatorTheme,
    val routeNumber: String,
    val viaName: String,
    val destinationName: String,
    val boardingStopName: String,
    val boardingPlatform: String,
    val alightingStopName: String,
    val stops: List<BusLcdStopItem>,
    val nextStopIndex: Int,
    val alightStopIndex: Int,
    val stopsUntilAlight: Int,
    val isAlightNext: Boolean,
    val segmentProgress: Float,
    val distanceToNextStopMeters: Int?,
    val etaToNextStopMinutes: Int,
    val distanceToAlightMeters: Int?,
    val etaToAlightMinutes: Int,
    val estimatedAlightTime: LocalDateTime,
    val delayMinutes: Int,
    val isRealtime: Boolean,
    val icFareYen: Int?,
    val cashFareYen: Int?,
    val isFlatFare: Boolean,
    val fareZones: List<BusFareZone>
) {
    val nextStopName: String
        get() = stops.getOrNull(nextStopIndex)?.name ?: alightingStopName

    val nextStopRomaji: String
        get() = stops.getOrNull(nextStopIndex)?.romaji ?: ""

    val nextStopHiragana: String
        get() = stops.getOrNull(nextStopIndex)?.hiragana ?: ""
}

internal fun cleanBusStopDisplayName(raw: String): String {
    return raw
        .replace("（バス）", "")
        .replace("(バス)", "")
        .replace("停留所", "")
        .trim()
        .ifBlank { raw.trim() }
}

internal fun extractBusRouteNumber(busLeg: RouteLeg): String {
    val combined = "${busLeg.lineName} ${busLeg.headsign} ${busLeg.trainType}"
    // 例: 陣04, 高24, 渋66, 八01, 福30, 王78, 都01, 宿91, 急行05, 準急01 等
    val jpPrefixNum = Regex("""([一-龥ぁ-んァ-ヶ]{1,3}\s*\d{1,3}(?:[-‐][A-Za-z0-9]+)?)""").find(combined)
    if (jpPrefixNum != null) {
        val candidate = jpPrefixNum.groupValues[1].replace(" ", "").replace("　", "")
        if (candidate.isNotBlank() && !candidate.startsWith("番") && !candidate.endsWith("分")) {
            return candidate
        }
    }
    val alphaNum = Regex("""\b([A-Za-z]{1,3}\d{1,3}(?:-[A-Za-z0-9]+)?)\b""").find(combined)
    if (alphaNum != null) return alphaNum.groupValues[1]

    val cleaned = busLeg.lineName
        .replace(Regex("""(西東京|京王|都営|東急|小田急|神奈中|神奈川中央|関東|立川|西武|国際興業|路線)バス"""), "")
        .replace("バス", "")
        .replace("系統", "")
        .trim()
    return cleaned.take(7)
}

internal fun extractBusViaName(busLeg: RouteLeg, stopNames: List<String>): String {
    val viaMatch = Regex("""([^\s（(・]+(?:・[^\s（(]+)?)\s*経由""").find(busLeg.headsign)
    if (viaMatch != null) {
        val v = cleanBusStopDisplayName(viaMatch.groupValues[1])
        if (v.isNotBlank()) return v
    }
    val midStops = stopNames.drop(1).dropLast(1)
    if (midStops.isEmpty()) return "直行"
    val majorStop = midStops.firstOrNull {
        it.contains("駅") || it.contains("役場") || it.contains("市役所") ||
            it.contains("病院") || it.contains("大学") || it.contains("団地") ||
            it.contains("大橋") || it.contains("交差点") || it.contains("通り")
    } ?: midStops[midStops.size / 2]
    return cleanBusStopDisplayName(majorStop)
}

internal fun extractBusDestinationName(busLeg: RouteLeg, stopNames: List<String>): String {
    val raw = busLeg.headsign.ifBlank { stopNames.lastOrNull() ?: busLeg.toName }
    val cleaned = raw
        .replace(Regex("""[（(].*?[）)]"""), "")
        .replace(Regex("""[^\s]+経由"""), "")
        .replace("行き", "")
        .replace("行", "")
        .replace("方面", "")
        .let(::cleanBusStopDisplayName)
    return cleaned.ifBlank { cleanBusStopDisplayName(stopNames.lastOrNull() ?: busLeg.toName) }
}

/**
 * バス停留所名の英語表記（駅名辞書＋バス停固有語尾変換）
 */
internal fun resolveBusStopRomaji(name: String, hiragana: String = ""): String {
    val clean = cleanBusStopDisplayName(name)
    val exact = mapOf(
        "美山町" to "Miyama-cho",
        "萩園" to "Hagizono",
        "縄切" to "Nagire",
        "恩方ターミナル" to "Ongata Bus Terminal",
        "恩方営業所" to "Ongata Bus Office",
        "恩方上宿" to "Ongata-uejuku",
        "川原宿大橋" to "Kawarajuku-ohashi",
        "川原宿" to "Kawarajuku",
        "陣馬高原下" to "Jimba-kogen-shita",
        "羽村駅西" to "Hamura Sta. West",
        "福生駅" to "Fussa Station",
        "八王子駅北口" to "Hachioji Sta. North",
        "八王子駅南口" to "Hachioji Sta. South",
        "高尾駅北口" to "Takao Sta. North",
        "高尾駅南口" to "Takao Sta. South",
        "楢原町" to "Narahara-cho",
        "追分" to "Oiwake"
    )
    exact[clean]?.let { return it }

    val prefixes = listOf(
        "新宿" to "Shinjuku", "東京" to "Tokyo", "渋谷" to "Shibuya", "池袋" to "Ikebukuro",
        "立川" to "Tachikawa", "八王子" to "Hachioji", "高尾山口" to "Takaosanguchi", "高尾" to "Takao",
        "福生" to "Fussa", "羽村" to "Hamura", "小作" to "Ozaku", "河辺" to "Kabe", "青梅" to "Ome",
        "拝島" to "Haijima", "昭島" to "Akishima", "秋川" to "Akigawa", "武蔵五日市" to "Musashi-Itsukaichi",
        "恩方" to "Ongata", "戸吹" to "Tobuki", "楢原" to "Narahara", "追分" to "Oiwake",
        "町田" to "Machida", "橋本" to "Hashimoto", "府中" to "Fuchu", "調布" to "Chofu",
        "吉祥寺" to "Kichijoji", "三鷹" to "Mitaka", "国分寺" to "Kokubunji", "国立" to "Kunitachi",
        "日野" to "Hino", "豊田" to "Toyoda", "創価大学" to "Soka Univ.", "工学院大学" to "Kogakuin Univ.",
        "中央大学" to "Chuo Univ.", "帝京大学" to "Teikyo Univ."
    )
    for ((jp, en) in prefixes) {
        if (clean.startsWith(jp)) {
            val rest = clean.removePrefix(jp).trim()
            val suffix = when {
                rest.isEmpty() -> ""
                rest.contains("ターミナル") -> " Bus Terminal"
                rest.contains("営業所") -> " Bus Office"
                rest.contains("駅北口") -> " Sta. North"
                rest.contains("駅南口") -> " Sta. South"
                rest.contains("駅東口") -> " Sta. East"
                rest.contains("駅西口") -> " Sta. West"
                rest.contains("駅西") -> " Sta. West"
                rest.contains("駅東") -> " Sta. East"
                rest.contains("北口") -> " North"
                rest.contains("南口") -> " South"
                rest.contains("東口") -> " East"
                rest.contains("西口") -> " West"
                rest.contains("駅") -> " Station"
                rest.contains("大橋") -> "-ohashi"
                rest.contains("橋") -> " Bridge"
                rest.contains("入口") -> "-iriguchi"
                rest.contains("上宿") -> "-uejuku"
                rest.contains("前") -> "-mae"
                rest.contains("町") -> "-cho"
                else -> ""
            }
            if (suffix.isNotEmpty() || rest.isEmpty()) return "$en$suffix"
        }
    }
    return resolveStationRomaji(clean, hiragana)
}

/**
 * バス運賃表（整理券番号 1〜6 または 均一運賃）を実際の運賃データから生成する。
 */
internal fun buildBusFareZones(
    fareYen: Int?,
    theme: BusOperatorTheme,
    totalStops: Int,
    currentStopIdx: Int
): Pair<Boolean, List<BusFareZone>> {
    val ic = fareYen?.takeIf { it > 0 } ?: if (theme.isFlatFareDefault) 210 else 220
    val cash = ((ic + 9) / 10) * 10
    val isFlat = theme.isFlatFareDefault && ic <= 240
    if (isFlat) {
        return true to listOf(
            BusFareZone(ticketNumber = 0, icFareYen = ic, cashFareYen = cash, isUserBoardingZone = true)
        )
    }

    // 対キロ区間制バス（西東京・神奈中・京王多摩等）：乗車停留所=整理券1番、初乗り180〜200円から段階生成
    val baseIc = ic.coerceAtMost(190)
    val zoneCount = when {
        totalStops <= 3 || ic <= 210 -> 2
        ic <= 260 -> 3
        ic <= 340 -> 4
        ic <= 420 -> 5
        else -> 6
    }
    val progressFrac = if (totalStops > 1) (currentStopIdx.toFloat() / (totalStops - 1).toFloat()).coerceIn(0f, 1f) else 1f
    val currentMaxIc = (baseIc + ((ic - baseIc) * progressFrac).roundToInt()).coerceIn(baseIc, ic)

    val zones = ArrayList<BusFareZone>(zoneCount)
    for (z in 1..zoneCount) {
        val zoneIc = if (z == 1) {
            ic // ユーザーの乗車区間（整理券1番）には実際の降車時運賃を明示
        } else {
            val stepFrac = (zoneCount - z).toFloat() / (zoneCount - 1).coerceAtLeast(1).toFloat()
            val raw = baseIc + ((currentMaxIc - baseIc) * stepFrac).roundToInt()
            ((raw + 5) / 10) * 10
        }.coerceAtLeast(baseIc)
        val zoneCash = ((zoneIc + 9) / 10) * 10
        zones.add(
            BusFareZone(
                ticketNumber = z,
                icFareYen = zoneIc,
                cashFareYen = zoneCash,
                isUserBoardingZone = (z == 1)
            )
        )
    }
    return false to zones
}

/**
 * 進行方向を考慮したバス現在位置・次停留所・フェーズ解決エンジン。
 * - GPS座標がある場合は停留所ポリラインの各区間 (i -> i+1) へ正射影し、通過済み停留所へ逆戻りせず「本当の次の停留所」を特定する。
 * - GPSが無い／路線から大きく離れている場合は stopArrMinutes（停留所別時刻表分数）を使って正確に補間する。
 */
internal fun resolveBusMonitorState(
    busLeg: RouteLeg,
    location: Location?,
    now: LocalDateTime,
    isRiding: Boolean,
    testPhaseOverride: TrainLcdPhase? = null,
    testStopIndexOverride: Int? = null
): BusMonitorResolvedState {
    val theme = resolveBusOperatorTheme(busLeg.operatorLabel, busLeg.lineName, busLeg.lineColor)

    // 1. 停留所リスト構築（降車停留所より先の終点まで tripRemainingStops があれば優先活用）
    val alightClean = cleanBusStopDisplayName(busLeg.toName)
    val boardClean = cleanBusStopDisplayName(busLeg.fromName)

    val rawStops = when {
        busLeg.tripRemainingStops.size >= busLeg.intermediateStops.size &&
            busLeg.tripRemainingStops.isNotEmpty() &&
            busLeg.tripRemainingStops.any { cleanBusStopDisplayName(it) == alightClean } ->
            busLeg.tripRemainingStops
        busLeg.intermediateStops.isNotEmpty() -> busLeg.intermediateStops
        else -> listOf(busLeg.fromName, busLeg.toName)
    }
    val rawKanas = when {
        rawStops === busLeg.tripRemainingStops && busLeg.tripRemainingKanas.size == rawStops.size -> busLeg.tripRemainingKanas
        busLeg.stopKanas.size == rawStops.size -> busLeg.stopKanas
        else -> emptyList()
    }
    val rawMins = when {
        rawStops === busLeg.tripRemainingStops && busLeg.tripRemainingMinutes.size == rawStops.size -> busLeg.tripRemainingMinutes
        busLeg.stopArrMinutes.size == rawStops.size -> busLeg.stopArrMinutes
        else -> emptyList()
    }

    // 隣接重複の除去（座標・分数・かなも同期除去）
    val cleanNames = ArrayList<String>(rawStops.size)
    val cleanKanas = ArrayList<String>(rawStops.size)
    val cleanMins = ArrayList<Int>(rawStops.size)
    val cleanCoords = ArrayList<Pair<Double, Double>>(rawStops.size)
    val hasCoordsForRaw = busLeg.stopCoords.size >= 2

    for (i in rawStops.indices) {
        val nm = cleanBusStopDisplayName(rawStops[i])
        if (cleanNames.isEmpty() || cleanNames.last() != nm) {
            cleanNames.add(nm)
            cleanKanas.add(rawKanas.getOrElse(i) { "" })
            if (rawMins.isNotEmpty()) cleanMins.add(rawMins.getOrElse(i) { 0 })
            if (hasCoordsForRaw && i < busLeg.stopCoords.size) cleanCoords.add(busLeg.stopCoords[i])
        }
    }
    if (cleanNames.isEmpty()) {
        cleanNames.add(boardClean.ifBlank { "乗車停留所" })
        cleanNames.add(alightClean.ifBlank { "降車停留所" })
    }

    val alightIdx = cleanNames.indexOfLast { it == alightClean }
        .takeIf { it >= 0 }
        ?: (busLeg.intermediateStops.size - 1).coerceIn(0, cleanNames.lastIndex)

    val totalLegMin = if (busLeg.depTime != null && busLeg.arrTime != null) {
        Duration.between(busLeg.depTime, busLeg.arrTime).toMinutes().toInt().coerceAtLeast(1)
    } else {
        (alightIdx * 2).coerceAtLeast(2)
    }

    // 各停留所の出発からの累計所要分数（実績配列がなければ線形補間）
    val cumMinutes: List<Int> = if (cleanMins.size == cleanNames.size && cleanMins.last() > cleanMins.first()) {
        val base = cleanMins.first()
        cleanMins.map { (it - base).coerceAtLeast(0) }
    } else {
        val denom = alightIdx.coerceAtLeast(1).toFloat()
        cleanNames.indices.map { idx -> ((idx / denom) * totalLegMin).roundToInt() }
    }

    // 2. GPSポリライン正射影 or 時刻表ベースの現在位置・次停留所・フェーズ判定
    var resolvedPhase: BusLcdPhase
    var nextIdx: Int
    var segProgress: Float
    var distToNextM: Int? = null
    var distToAlightM: Int? = null

    val hasValidCoords = cleanCoords.size >= 2
    if (location != null && hasValidCoords && alightIdx < cleanCoords.size) {
        distToAlightM = busDistanceMeters(
            location.latitude, location.longitude,
            cleanCoords[alightIdx].first, cleanCoords[alightIdx].second
        ).roundToInt()
    }

    if (testPhaseOverride != null) {
        val maxIdx = cleanNames.lastIndex.coerceAtLeast(0)
        nextIdx = (testStopIndexOverride ?: 1).coerceIn(if (maxIdx >= 1) 1 else 0, maxIdx)
        when (testPhaseOverride) {
            TrainLcdPhase.BEFORE_DEPARTURE -> {
                resolvedPhase = BusLcdPhase.BEFORE_BOARDING
                nextIdx = if (maxIdx >= 1) 1 else 0
                segProgress = 0f
                distToNextM = 450
            }
            TrainLcdPhase.ARRIVING_AT -> {
                resolvedPhase = BusLcdPhase.APPROACHING_STOP
                segProgress = 0.85f
                distToNextM = 110
            }
            TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> {
                resolvedPhase = BusLcdPhase.STOPPING_AT
                segProgress = 1f
                distToNextM = 15
            }
            TrainLcdPhase.NEXT_STATION -> {
                resolvedPhase = BusLcdPhase.RUNNING_BETWEEN_STOPS
                segProgress = 0.42f
                distToNextM = 340
            }
        }
    } else if (!isRiding && busLeg.depTime != null && now.isBefore(busLeg.depTime)) {
        resolvedPhase = BusLcdPhase.BEFORE_BOARDING
        nextIdx = if (cleanNames.size > 1) 1 else 0
        segProgress = 0f
        if (location != null && hasValidCoords) {
            distToNextM = busDistanceMeters(
                location.latitude, location.longitude,
                cleanCoords[0].first, cleanCoords[0].second
            ).roundToInt()
        }
    } else if (location != null && hasValidCoords && cleanNames.size > 1) {
        // 進行方向考慮のセグメント正射影：各区間 (i -> i+1) への垂線距離と進行率 t ∈ [0, 1] を計算
        var bestSeg = 0
        var bestT = 0f
        var bestPerpDist = Double.MAX_VALUE
        val lastSeg = (cleanCoords.size - 2).coerceAtLeast(0)
        for (i in 0..lastSeg) {
            val (t, perpM) = projectPointOnBusSegment(
                lat = location.latitude,
                lon = location.longitude,
                aLat = cleanCoords[i].first,
                aLon = cleanCoords[i].second,
                bLat = cleanCoords[i + 1].first,
                bLon = cleanCoords[i + 1].second
            )
            if (perpM < bestPerpDist) {
                bestPerpDist = perpM
                bestSeg = i
                bestT = t
            }
        }

        if (bestPerpDist <= 650.0) {
            // 停留所 (bestSeg) に極めて近く低速なら停車中、発車後(t >= 0.08)は次停留所 (bestSeg + 1) へ進行
            val distFromStartOfSeg = busDistanceMeters(
                location.latitude, location.longitude,
                cleanCoords[bestSeg].first, cleanCoords[bestSeg].second
            )
            val distToEndOfSeg = busDistanceMeters(
                location.latitude, location.longitude,
                cleanCoords[bestSeg + 1].first, cleanCoords[bestSeg + 1].second
            )
            val speedMs = if (location.hasSpeed()) location.speed else 6f

            when {
                distToEndOfSeg <= 45.0 && speedMs < 2.5f -> {
                    nextIdx = (bestSeg + 1).coerceAtMost(cleanNames.lastIndex)
                    segProgress = 1f
                    distToNextM = distToEndOfSeg.roundToInt()
                    resolvedPhase = BusLcdPhase.STOPPING_AT
                }
                distFromStartOfSeg <= 45.0 && bestT < 0.12f && speedMs < 2.5f && bestSeg > 0 -> {
                    nextIdx = bestSeg
                    segProgress = 1f
                    distToNextM = distFromStartOfSeg.roundToInt()
                    resolvedPhase = BusLcdPhase.STOPPING_AT
                }
                else -> {
                    nextIdx = (bestSeg + 1).coerceAtMost(cleanNames.lastIndex)
                    segProgress = bestT.coerceIn(0.08f, 0.96f)
                    distToNextM = distToEndOfSeg.roundToInt()
                    resolvedPhase = if (distToEndOfSeg <= 165.0) {
                        BusLcdPhase.APPROACHING_STOP
                    } else {
                        BusLcdPhase.RUNNING_BETWEEN_STOPS
                    }
                }
            }
        } else {
            // GPSが路線から大きく外れている場合（テスト・屋内等）は時刻表分数で進行推定
            val (tIdx, tFrac, tPhase) = estimateBusStopBySchedule(busLeg, cumMinutes, now, cleanNames.lastIndex)
            nextIdx = tIdx
            segProgress = tFrac
            resolvedPhase = tPhase
        }
    } else {
        // GPSなし：停留所別時刻表分数ベース
        val (tIdx, tFrac, tPhase) = estimateBusStopBySchedule(busLeg, cumMinutes, now, cleanNames.lastIndex)
        nextIdx = tIdx
        segProgress = tFrac
        resolvedPhase = tPhase
    }

    // 3. 所要分数・到着予定時刻・残り停留所数の算出
    val prevIdx = (nextIdx - 1).coerceAtLeast(0)
    val prevCumMin = cumMinutes.getOrElse(prevIdx) { 0 }
    val nextCumMin = cumMinutes.getOrElse(nextIdx) { prevCumMin + 2 }
    val currentElapsedEstMin = prevCumMin + (nextCumMin - prevCumMin) * segProgress

    val etaToNextMin = when {
        resolvedPhase == BusLcdPhase.STOPPING_AT -> 0
        distToNextM != null -> ((distToNextM / 280.0).roundToInt()).coerceIn(1, 8)
        else -> (nextCumMin - currentElapsedEstMin).roundToInt().coerceAtLeast(1)
    }

    val alightCumMin = cumMinutes.getOrElse(alightIdx) { totalLegMin }
    val etaToAlightMin = when {
        resolvedPhase == BusLcdPhase.STOPPING_AT && nextIdx >= alightIdx -> 0
        busLeg.arrTime != null && testPhaseOverride == null -> {
            val byArr = Duration.between(now, busLeg.arrTime).toMinutes().toInt()
            if (byArr in 1..180) byArr else (alightCumMin - currentElapsedEstMin).roundToInt().coerceAtLeast(1)
        }
        else -> (alightCumMin - currentElapsedEstMin).roundToInt().coerceAtLeast(1)
    }
    val estAlightTime = if (busLeg.arrTime != null && testPhaseOverride == null) {
        busLeg.arrTime
    } else {
        now.plusMinutes(etaToAlightMin.toLong())
    }

    val stopsUntilAlight = when {
        resolvedPhase == BusLcdPhase.BEFORE_BOARDING -> alightIdx.coerceAtLeast(1)
        resolvedPhase == BusLcdPhase.STOPPING_AT && nextIdx >= alightIdx -> 0
        nextIdx > alightIdx -> 0
        else -> (alightIdx - nextIdx + 1).coerceAtLeast(1)
    }
    val isAlightNext = (resolvedPhase != BusLcdPhase.BEFORE_BOARDING && stopsUntilAlight == 1)

    // 4. 全停留所UIアイテム構築
    val stopItems = cleanNames.indices.map { idx ->
        val nm = cleanNames[idx]
        val kana = cleanKanas.getOrElse(idx) { "" }.ifBlank { resolveStationHiragana(nm, "") }
        val etaFromNow = when {
            idx < nextIdx -> 0
            idx == nextIdx -> etaToNextMin
            else -> (cumMinutes.getOrElse(idx) { nextCumMin } - currentElapsedEstMin).roundToInt().coerceAtLeast(etaToNextMin + 1)
        }
        BusLcdStopItem(
            index = idx,
            name = nm,
            hiragana = kana,
            romaji = resolveBusStopRomaji(nm, kana),
            etaMinutesFromNow = etaFromNow,
            isPassed = idx < nextIdx && resolvedPhase != BusLcdPhase.BEFORE_BOARDING,
            isNext = idx == nextIdx,
            isAlightStop = idx == alightIdx,
            isTerminus = idx == cleanNames.lastIndex
        )
    }

    val (isFlatFare, fareZones) = buildBusFareZones(
        fareYen = busLeg.fare,
        theme = theme,
        totalStops = cleanNames.size,
        currentStopIdx = nextIdx
    )
    val icFare = busLeg.fare?.takeIf { it > 0 } ?: fareZones.firstOrNull()?.icFareYen
    val cashFare = icFare?.let { ((it + 9) / 10) * 10 }

    return BusMonitorResolvedState(
        phase = resolvedPhase,
        operatorTheme = theme,
        routeNumber = extractBusRouteNumber(busLeg),
        viaName = extractBusViaName(busLeg, cleanNames),
        destinationName = extractBusDestinationName(busLeg, cleanNames),
        boardingStopName = boardClean,
        boardingPlatform = busLeg.platform.trim(),
        alightingStopName = alightClean,
        stops = stopItems,
        nextStopIndex = nextIdx,
        alightStopIndex = alightIdx,
        stopsUntilAlight = stopsUntilAlight,
        isAlightNext = isAlightNext,
        segmentProgress = segProgress,
        distanceToNextStopMeters = distToNextM,
        etaToNextStopMinutes = etaToNextMin,
        distanceToAlightMeters = distToAlightM,
        etaToAlightMinutes = etaToAlightMin,
        estimatedAlightTime = estAlightTime,
        delayMinutes = busLeg.delayMinutes,
        isRealtime = busLeg.isRealtime,
        icFareYen = icFare,
        cashFareYen = cashFare,
        isFlatFare = isFlatFare,
        fareZones = fareZones
    )
}

private fun estimateBusStopBySchedule(
    busLeg: RouteLeg,
    cumMinutes: List<Int>,
    now: LocalDateTime,
    lastIdx: Int
): Triple<Int, Float, BusLcdPhase> {
    if (lastIdx <= 0) return Triple(0, 0f, BusLcdPhase.STOPPING_AT)
    val dep = busLeg.depTime ?: return Triple(1.coerceAtMost(lastIdx), 0.35f, BusLcdPhase.RUNNING_BETWEEN_STOPS)
    if (now.isBefore(dep)) return Triple(1.coerceAtMost(lastIdx), 0f, BusLcdPhase.BEFORE_BOARDING)
    val elapsedMin = Duration.between(dep, now).seconds.coerceAtLeast(0L) / 60f
    for (i in 0 until lastIdx) {
        val m0 = cumMinutes.getOrElse(i) { i * 2 }.toFloat()
        val m1 = cumMinutes.getOrElse(i + 1) { (i + 1) * 2 }.toFloat().coerceAtLeast(m0 + 0.5f)
        if (elapsedMin <= m1) {
            val frac = ((elapsedMin - m0) / (m1 - m0)).coerceIn(0f, 1f)
            val phase = when {
                frac >= 0.94f -> BusLcdPhase.STOPPING_AT
                frac >= 0.78f -> BusLcdPhase.APPROACHING_STOP
                else -> BusLcdPhase.RUNNING_BETWEEN_STOPS
            }
            return Triple(i + 1, frac, phase)
        }
    }
    return Triple(lastIdx, 1f, BusLcdPhase.STOPPING_AT)
}

private fun busDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val radLat = Math.toRadians((lat1 + lat2) * 0.5)
    val dy = (lat2 - lat1) * 111_320.0
    val dx = (lon2 - lon1) * 111_320.0 * cos(radLat)
    return hypot(dx, dy)
}

/**
 * 点 (lat, lon) を線分 A(aLat, aLon) → B(bLat, bLon) へ正射影し、(進行率 t ∈ [0,1], 垂線距離 m) を返す。
 */
internal fun projectPointOnBusSegment(
    lat: Double,
    lon: Double,
    aLat: Double,
    aLon: Double,
    bLat: Double,
    bLon: Double
): Pair<Float, Double> {
    val radLat = Math.toRadians((aLat + bLat) * 0.5)
    val mPerDegLat = 111_320.0
    val mPerDegLon = 111_320.0 * cos(radLat)
    val ax = 0.0
    val ay = 0.0
    val bx = (bLon - aLon) * mPerDegLon
    val by = (bLat - aLat) * mPerDegLat
    val px = (lon - aLon) * mPerDegLon
    val py = (lat - aLat) * mPerDegLat
    val ab2 = bx * bx + by * by
    val t = if (ab2 < 1e-6) 0.0 else ((px * bx + py * by) / ab2).coerceIn(0.0, 1.0)
    val projX = ax + bx * t
    val projY = ay + by * t
    val distM = hypot(px - projX, py - projY)
    return t.toFloat() to distM
}

/**
 * バス車内LCDの表示ページ自動巡回（切り替わり直後 0ms は必ず次停留所・路線図を表示）。
 * 次が降車停留所のときは降車ミス防止のため路線図を長めに保持する。
 */
internal fun resolveBusLcdPage(elapsedMs: Long, isAlightNext: Boolean): BusLcdPage {
    if (isAlightNext) {
        val slot = ((elapsedMs % 15_000L) + 15_000L) % 15_000L
        return if (slot < 10_000L) BusLcdPage.ROUTE_STOPS else BusLcdPage.FARE_TABLE
    }
    val slot = ((elapsedMs % 18_000L) + 18_000L) % 18_000L
    return when {
        slot < 8_000L -> BusLcdPage.ROUTE_STOPS
        slot < 13_000L -> BusLcdPage.FARE_TABLE
        else -> BusLcdPage.ROUTE_INFO
    }
}

// ============================================================================
// バス車内LCDモニター UI（実車LECIP OBV準拠＋実用的ナビ機能）
// ============================================================================

private val busLcdJpFont: FontFamily by lazy {
    FontFamily(
        Font(R.font.biz_udp_gothic_regular, FontWeight.Normal),
        Font(R.font.biz_udp_gothic_regular, FontWeight.Medium),
        Font(R.font.biz_udp_gothic_bold, FontWeight.SemiBold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.Bold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.ExtraBold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.Black)
    )
}

private val busLcdLatinFont: FontFamily by lazy {
    FontFamily(
        Font(R.font.lcd_helvetica_regular, FontWeight.Normal),
        Font(R.font.lcd_helvetica_regular, FontWeight.Medium),
        Font(R.font.lcd_helvetica_bold, FontWeight.SemiBold),
        Font(R.font.lcd_helvetica_bold, FontWeight.Bold),
        Font(R.font.lcd_helvetica_bold, FontWeight.ExtraBold),
        Font(R.font.lcd_helvetica_bold, FontWeight.Black)
    )
}

@Composable
internal fun BusLcdMonitorCard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location?,
    modifier: Modifier = Modifier,
    testPhaseOverride: TrainLcdPhase? = null,
    testStopIndexOverride: Int? = null
) {
    // 1秒ごとの現在時刻・コロン点滅・フェーズ経過時間ティック
    var tickMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(500L)
            tickMillis = System.currentTimeMillis()
        }
    }
    val now = remember(tickMillis / 1000L) { LocalDateTime.now() }
    val colonVisible = ((tickMillis / 500L) % 2L) == 0L

    val legs = itinerary?.legs ?: emptyList()
    val busLegIndex = remember(legs, tickMillis / 5000L) {
        val activeIdx = legs.indexOfFirst { leg ->
            isBusTransitLeg(leg) && (leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(5)))
        }
        if (activeIdx >= 0) activeIdx else legs.indexOfFirst { isBusTransitLeg(it) }
    }
    val busLeg = legs.getOrNull(busLegIndex) ?: legs.firstOrNull { !it.isWalk && it.lineName != "自転車" }
    if (busLeg == null) return

    // バス降車後の次の電車・バス乗換レグ（存在すれば実用的な乗換案内を表示）
    val nextTransitLeg = remember(legs, busLegIndex) {
        if (busLegIndex >= 0 && busLegIndex + 1 < legs.size) {
            legs.drop(busLegIndex + 1).firstOrNull { !it.isWalk && it.lineName != "自転車" }
        } else null
    }

    val isRiding = guidance?.kind == GuidanceKind.RIDE || (busLeg.depTime != null && !now.isBefore(busLeg.depTime))

    val busState = remember(
        busLeg,
        location?.latitude,
        location?.longitude,
        location?.speed,
        tickMillis / 3000L,
        isRiding,
        testPhaseOverride,
        testStopIndexOverride
    ) {
        resolveBusMonitorState(
            busLeg = busLeg,
            location = location,
            now = now,
            isRiding = isRiding,
            testPhaseOverride = testPhaseOverride,
            testStopIndexOverride = testStopIndexOverride
        )
    }

    // 停留所・フェーズ切替時に 0ms リセット（切替直後は必ず「次停留所・路線図」から開始）
    val stopKey = "${busState.phase.name}_${busState.nextStopIndex}"
    val pageStartMs = remember(stopKey) { tickMillis }
    val pageElapsedMs = (tickMillis - pageStartMs).coerceAtLeast(0L)

    var manualPage by remember(stopKey) { mutableStateOf<BusLcdPage?>(null) }
    var manualPageUntilMs by remember(stopKey) { mutableLongStateOf(0L) }
    var userBuzzerRequested by remember(busLeg.fromName, busLeg.toName) { mutableStateOf(false) }
    var showAllStopsDrawer by remember(busLeg.fromName, busLeg.toName) { mutableStateOf(false) }

    val activePage = if (manualPage != null && tickMillis < manualPageUntilMs) {
        manualPage!!
    } else {
        resolveBusLcdPage(pageElapsedMs, isAlightNext = busState.isAlightNext)
    }

    // 次が降車停留所、またはユーザー手動タップで「つぎ とまります」ランプを点灯
    val isStopLampLit = userBuzzerRequested ||
        busState.isAlightNext ||
        (busState.phase == BusLcdPhase.APPROACHING_STOP && busState.nextStopIndex == busState.alightStopIndex)

    // 3秒周期の日英同期切替（「次は / NEXT」「まもなく / APPROACHING」）
    val isEnglishLabel = ((pageElapsedMs / 3500L) % 2L) == 1L

    val baseDensity = LocalDensity.current
    val fixedDensity = remember(baseDensity.density) { Density(baseDensity.density, fontScale = 1f) }
    val theme = busState.operatorTheme

    CompositionLocalProvider(LocalDensity provides fixedDensity) {
        ProvideTextStyle(
            TextStyle(
                fontFamily = busLcdJpFont,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF101318)),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.8.dp, Color(0xFF2B3442)),
                elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
                modifier = modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // =========================================================================
                    // 1. 最上段ヘッダー: 系統プレート ＋ 行先 ＋ 降車カウントダウン ＋ 遅延/時刻
                    // =========================================================================
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(theme.headerBg)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            // 系統番号プレート（例: 陣04 / 高24 / 渋66）
                            if (busState.routeNumber.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(theme.primaryAccent)
                                        .padding(horizontal = 7.dp, vertical = 3.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = busState.routeNumber,
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = busLcdJpFont,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${busState.destinationName} 行",
                                    color = theme.headerText,
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${theme.operatorName}${if (busState.viaName != "直行") " · ${busState.viaName}経由" else ""}",
                                    color = theme.headerText.copy(alpha = 0.68f),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(Modifier.width(6.dp))

                        // 右側: 降車まで残り停留所数 ＋ 遅延バッジ ＋ 現在時刻
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            val remBg = when {
                                busState.stopsUntilAlight <= 1 && busState.phase != BusLcdPhase.BEFORE_BOARDING -> Color(0xFFDC2626)
                                busState.stopsUntilAlight <= 2 -> Color(0xFFEA580C)
                                else -> Color(0xFF1E293B)
                            }
                            val remLabel = when {
                                busState.phase == BusLcdPhase.BEFORE_BOARDING -> "乗車前"
                                busState.stopsUntilAlight == 0 -> "降車停留所"
                                busState.stopsUntilAlight == 1 -> "次で降車"
                                else -> "あと${busState.stopsUntilAlight}停"
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(remBg)
                                    .padding(horizontal = 6.dp, vertical = 2.5.dp)
                            ) {
                                Text(
                                    text = remLabel,
                                    color = Color.White,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            if (busState.isRealtime && busState.delayMinutes >= 1) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(Color(0xFFFEE2E2))
                                        .border(0.8.dp, Color(0xFFDC2626), RoundedCornerShape(4.dp))
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = "+${busState.delayMinutes}分",
                                        color = Color(0xFFB91C1C),
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            // 現在時刻 (HH:mm コロン点滅・1行固定)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = String.format("%02d", now.hour),
                                    color = theme.headerText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = busLcdLatinFont,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = ":",
                                    color = if (colonVisible) theme.headerText else Color.Transparent,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = busLcdLatinFont,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = String.format("%02d", now.minute),
                                    color = theme.headerText,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = busLcdLatinFont,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // 事業者カラー区切りライン
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp)
                            .background(theme.primaryAccent)
                    )

                    // =========================================================================
                    // 2. 実車「つぎ とまります」点灯ランプ（次が降車停留所または手動点灯時に発光）
                    // =========================================================================
                    AnimatedVisibility(
                        visible = isStopLampLit,
                        enter = expandVertically(tween(220)) + fadeIn(tween(180)),
                        exit = shrinkVertically(tween(200)) + fadeOut(tween(150))
                    ) {
                        val pulse = rememberInfiniteTransition(label = "busStopLampPulse")
                        val glowAlpha by pulse.animateFloat(
                            initialValue = 0.78f,
                            targetValue = 1.0f,
                            animationSpec = infiniteRepeatable(
                                animation = tween(650, easing = LinearEasing),
                                repeatMode = RepeatMode.Reverse
                            ),
                            label = "busStopLampGlow"
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color(0xFF991B1B),
                                            Color(0xFFDC2626).copy(alpha = glowAlpha),
                                            Color(0xFF991B1B)
                                        )
                                    )
                                )
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.White)
                                        .padding(horizontal = 6.dp, vertical = 1.5.dp)
                                ) {
                                    Text(
                                        text = "つぎ とまります",
                                        color = Color(0xFFB91C1C),
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                                Text(
                                    text = if (busState.isAlightNext) {
                                        "次が降車停留所です・降車ボタンを押してください"
                                    } else {
                                        "まもなく ${busState.nextStopName} に停車します"
                                    },
                                    color = Color.White,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    // =========================================================================
                    // 3. メインLCDモニター領域（高さ196dp固定・3画面クロスフェード）
                    // =========================================================================
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(196.dp)
                            .clickable {
                                val next = when (activePage) {
                                    BusLcdPage.ROUTE_STOPS -> BusLcdPage.FARE_TABLE
                                    BusLcdPage.FARE_TABLE -> BusLcdPage.ROUTE_INFO
                                    BusLcdPage.ROUTE_INFO -> BusLcdPage.ROUTE_STOPS
                                }
                                manualPage = next
                                manualPageUntilMs = System.currentTimeMillis() + 12_000L
                            }
                    ) {
                        Crossfade(
                            targetState = activePage,
                            animationSpec = tween(durationMillis = 420),
                            label = "busLcdPageCrossfade"
                        ) { page ->
                            when (page) {
                                BusLcdPage.ROUTE_STOPS -> BusLcdRouteStopsScreen(
                                    state = busState,
                                    isEnglishLabel = isEnglishLabel
                                )
                                BusLcdPage.FARE_TABLE -> BusLcdFareTableScreen(
                                    state = busState
                                )
                                BusLcdPage.ROUTE_INFO -> BusLcdRouteInfoScreen(
                                    state = busState,
                                    nextTransitLeg = nextTransitLeg
                                )
                            }
                        }
                    }

                    // =========================================================================
                    // 4. 実用ボトム操作バー（3画面タブ ＋ とまりますランプ切替 ＋ 全停留所展開）
                    // =========================================================================
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0A0D12))
                            .padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            BusLcdTabChip(
                                label = "路線図",
                                selected = activePage == BusLcdPage.ROUTE_STOPS,
                                accent = theme.primaryAccent
                            ) {
                                manualPage = BusLcdPage.ROUTE_STOPS
                                manualPageUntilMs = System.currentTimeMillis() + 14_000L
                            }
                            BusLcdTabChip(
                                label = "運賃表",
                                selected = activePage == BusLcdPage.FARE_TABLE,
                                accent = theme.primaryAccent
                            ) {
                                manualPage = BusLcdPage.FARE_TABLE
                                manualPageUntilMs = System.currentTimeMillis() + 14_000L
                            }
                            BusLcdTabChip(
                                label = if (nextTransitLeg != null) "系統・乗換" else "系統案内",
                                selected = activePage == BusLcdPage.ROUTE_INFO,
                                accent = theme.primaryAccent
                            ) {
                                manualPage = BusLcdPage.ROUTE_INFO
                                manualPageUntilMs = System.currentTimeMillis() + 14_000L
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 降車ブザーリマインダー切替
                            Surface(
                                onClick = { userBuzzerRequested = !userBuzzerRequested },
                                shape = RoundedCornerShape(4.dp),
                                color = if (isStopLampLit) Color(0xFFDC2626) else Color(0xFF1E2530),
                                border = BorderStroke(
                                    0.8.dp,
                                    if (isStopLampLit) Color(0xFFFCA5A5) else Color(0xFF334155)
                                )
                            ) {
                                Text(
                                    text = if (isStopLampLit) "とまります ON" else "とまります",
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }

                            // 全停留所ドロワー展開ボタン
                            Surface(
                                onClick = { showAllStopsDrawer = !showAllStopsDrawer },
                                shape = RoundedCornerShape(4.dp),
                                color = if (showAllStopsDrawer) Color(0xFF1D4ED8) else Color(0xFF1E2530),
                                border = BorderStroke(0.8.dp, Color(0xFF475569))
                            ) {
                                Text(
                                    text = if (showAllStopsDrawer) "閉じる ▲" else "全${busState.stops.size}停 ▼",
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    // =========================================================================
                    // 5. ワンタップ展開「全停留所一覧」ドロワー（通過済／次／降車停留所＋所要分数）
                    // =========================================================================
                    AnimatedVisibility(
                        visible = showAllStopsDrawer,
                        enter = expandVertically(tween(200)) + fadeIn(tween(150)),
                        exit = shrinkVertically(tween(180)) + fadeOut(tween(120))
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 180.dp)
                                .background(Color(0xFF12161E))
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            busState.stops.forEach { stop ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(5.dp))
                                        .background(
                                            when {
                                                stop.isNext -> theme.primaryAccent.copy(alpha = 0.24f)
                                                stop.isAlightStop -> Color(0x28DC2626)
                                                else -> Color.Transparent
                                            }
                                        )
                                        .padding(horizontal = 8.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(if (stop.isNext || stop.isAlightStop) 9.dp else 7.dp)
                                                .background(
                                                    when {
                                                        stop.isAlightStop -> Color(0xFFEF4444)
                                                        stop.isNext -> theme.primaryAccent
                                                        stop.isPassed -> Color(0xFF475569)
                                                        else -> Color(0xFF94A3B8)
                                                    },
                                                    CircleShape
                                                )
                                        )
                                        Text(
                                            text = stop.name,
                                            color = when {
                                                stop.isAlightStop -> Color(0xFFF87171)
                                                stop.isNext -> Color.White
                                                stop.isPassed -> Color(0xFF64748B)
                                                else -> Color(0xFFE2E8F0)
                                            },
                                            fontSize = 12.sp,
                                            fontWeight = if (stop.isNext || stop.isAlightStop) FontWeight.Black else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f, fill = false)
                                        )
                                        if (stop.isNext) {
                                            Text(
                                                text = "次",
                                                color = Color(0xFFFACC15),
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Black
                                            )
                                        }
                                        if (stop.isAlightStop) {
                                            Text(
                                                text = "降車",
                                                color = Color(0xFFF87171),
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Black
                                            )
                                        }
                                    }
                                    Text(
                                        text = when {
                                            stop.isPassed -> "通過"
                                            stop.etaMinutesFromNow <= 0 -> "到着"
                                            else -> "約${stop.etaMinutesFromNow}分"
                                        },
                                        color = if (stop.isPassed) Color(0xFF64748B) else Color(0xFFCBD5E1),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BusLcdTabChip(
    label: String,
    selected: Boolean,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(4.dp),
        color = if (selected) accent else Color(0xFF1A202B),
        border = BorderStroke(0.8.dp, if (selected) Color.White.copy(alpha = 0.55f) else Color(0xFF334155))
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else Color(0xFFCBD5E1),
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            maxLines = 1,
            softWrap = false
        )
    }
}

/**
 * 画面1: 実車LECIP OBV準拠「次停留所・路線進行モニター」（高さ196dp）
 * 上段：大きく見やすい次停留所ヒーロー帯（次は/まもなく/停車中 + 停留所名 + 読み仮名/英語 + 実距離・所要分）
 * 下段：手前から奥へ流れる実車パースペクティブ路線リボン＋4停留所進行表示（降車停留所は赤文字強調）
 */
@Composable
private fun BusLcdRouteStopsScreen(
    state: BusMonitorResolvedState,
    isEnglishLabel: Boolean
) {
    val theme = state.operatorTheme
    val statusJp = when (state.phase) {
        BusLcdPhase.BEFORE_BOARDING -> "乗車前"
        BusLcdPhase.APPROACHING_STOP -> "まもなく"
        BusLcdPhase.STOPPING_AT -> "停車中"
        BusLcdPhase.RUNNING_BETWEEN_STOPS -> "次は"
    }
    val statusEn = when (state.phase) {
        BusLcdPhase.BEFORE_BOARDING -> "BOARDING"
        BusLcdPhase.APPROACHING_STOP -> "ARRIVING"
        BusLcdPhase.STOPPING_AT -> "STOPPING"
        BusLcdPhase.RUNNING_BETWEEN_STOPS -> "NEXT"
    }

    // 表示対象4停留所：次停留所 + 次の2停留所 + 降車停留所（または終点）
    val visibleStops = remember(state.stops, state.nextStopIndex, state.alightStopIndex) {
        val out = ArrayList<BusLcdStopItem>(4)
        val next = state.stops.getOrNull(state.nextStopIndex)
        if (next != null) out.add(next)
        var cursor = state.nextStopIndex + 1
        while (cursor < state.stops.size && out.size < 3) {
            val s = state.stops[cursor]
            if (!s.isTerminus) out.add(s) else break
            cursor++
        }
        val anchorLast = state.stops.getOrNull(state.alightStopIndex)?.takeIf { it.index > (out.lastOrNull()?.index ?: -1) }
            ?: state.stops.lastOrNull()?.takeIf { it.index > (out.lastOrNull()?.index ?: -1) }
        if (anchorLast != null && out.none { it.index == anchorLast.index }) {
            out.add(anchorLast)
        }
        out
    }
    val stopsReversed = remember(visibleStops) { visibleStops.reversed() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0E1218))
    ) {
        // 1. 次停留所ヒーロー帯（実車の大型「つぎは 〇〇」表示）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1A2230), Color(0xFF121822))
                    )
                )
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                // 状態ラベル（日英クロスフェード）
                Box(
                    modifier = Modifier
                        .width(56.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            if (state.isAlightNext) Color(0xFFDC2626) else theme.primaryAccent
                        )
                        .padding(vertical = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Crossfade(
                        targetState = isEnglishLabel,
                        animationSpec = tween(320),
                        label = "busStatusLang"
                    ) { en ->
                        Text(
                            text = if (en) statusEn else statusJp,
                            color = Color.White,
                            fontSize = if (en) 9.sp else 11.5.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = if (en) busLcdLatinFont else busLcdJpFont,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    val isHeroAlight = state.nextStopIndex == state.alightStopIndex
                    Text(
                        text = state.nextStopName,
                        color = if (isHeroAlight) Color(0xFFF87171) else Color.White,
                        fontSize = when {
                            state.nextStopName.length >= 11 -> 16.sp
                            state.nextStopName.length >= 8 -> 18.sp
                            else -> 20.sp
                        },
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    val subReading = if (isEnglishLabel) {
                        state.nextStopRomaji.ifBlank { state.nextStopHiragana }
                    } else {
                        state.nextStopHiragana.ifBlank { state.nextStopRomaji }
                    }
                    if (subReading.isNotBlank()) {
                        Spacer(Modifier.height(1.dp))
                        Text(
                            text = subReading,
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            fontFamily = if (isEnglishLabel) busLcdLatinFont else busLcdJpFont,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // 右側：次停留所までの実距離＆所要分
            Column(horizontalAlignment = Alignment.End) {
                val distStr = state.distanceToNextStopMeters?.let { m ->
                    if (m >= 1000) String.format("%.1fkm", m / 1000.0) else "約${m}m"
                } ?: ""
                Text(
                    text = if (state.etaToNextStopMinutes <= 0) "まもなく" else "約${state.etaToNextStopMinutes}分",
                    color = Color(0xFFFACC15),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    softWrap = false
                )
                if (distStr.isNotBlank()) {
                    Text(
                        text = distStr,
                        color = Color(0xFF94A3B8),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = busLcdLatinFont,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFF2B3544))
        )

        // 2. パースペクティブ路線進行エリア（手前=次停留所 → 奥=降車/終点）
        val nStops = stopsReversed.size.coerceAtLeast(1)
        val chevAnim = rememberInfiniteTransition(label = "busChevFlow")
        val chevPhase by chevAnim.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "busChevPhase"
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val itemH = h / nStops

                val p0 = Offset(28.dp.toPx(), (nStops - 1 + 0.52f) * itemH)
                val c1 = Offset(26.dp.toPx(), h * 0.60f)
                val c2 = Offset(38.dp.toPx(), h * 0.28f)
                val p1 = Offset(50.dp.toPx(), 0.52f * itemH)

                fun bezier(t: Float): Offset {
                    val u = 1f - t
                    val x = u * u * u * p0.x + 3 * u * u * t * c1.x + 3 * u * t * t * c2.x + t * t * t * p1.x
                    val y = u * u * u * p0.y + 3 * u * u * t * c1.y + 3 * u * t * t * c2.y + t * t * t * p1.y
                    return Offset(x, y)
                }

                fun tangent(t: Float): Offset {
                    val u = 1f - t
                    val dx = 3 * u * u * (c1.x - p0.x) + 6 * u * t * (c2.x - c1.x) + 3 * t * t * (p1.x - c2.x)
                    val dy = 3 * u * u * (c1.y - p0.y) + 6 * u * t * (c2.y - c1.y) + 3 * t * t * (p1.y - c2.y)
                    val len = hypot(dx, dy).coerceAtLeast(0.001f)
                    return Offset(dx / len, dy / len)
                }

                // パースペクティブリボン本体
                val leftEdge = ArrayList<Offset>(25)
                val rightEdge = ArrayList<Offset>(25)
                val startW = 19.dp.toPx()
                val endW = 13.dp.toPx()
                for (s in 0..24) {
                    val t = s / 24f
                    val c = bezier(t)
                    val tan = tangent(t)
                    val norm = Offset(-tan.y, tan.x)
                    val hw = (startW + (endW - startW) * t) * 0.5f
                    leftEdge.add(c + norm * hw)
                    rightEdge.add(c - norm * hw)
                }
                val ribbonPath = Path().apply {
                    moveTo(leftEdge.first().x, leftEdge.first().y)
                    for (k in 1 until leftEdge.size) lineTo(leftEdge[k].x, leftEdge[k].y)
                    for (k in rightEdge.indices.reversed()) lineTo(rightEdge[k].x, rightEdge[k].y)
                    close()
                }
                drawPath(
                    path = ribbonPath,
                    brush = Brush.verticalGradient(listOf(theme.ribbonTop, theme.ribbonBottom))
                )

                // 上向き進行アニメーション黄色シェブロン（実車LECIP風）
                val tBase = (0.22f + chevPhase * 0.55f).coerceIn(0.15f, 0.85f)
                for (delta in listOf(0f, -0.09f)) {
                    val tt = (tBase + delta).coerceIn(0.10f, 0.90f)
                    val cPt = bezier(tt)
                    val tan = tangent(tt)
                    val norm = Offset(-tan.y, tan.x)
                    val tip = cPt + tan * 3.4.dp.toPx()
                    val fl = cPt - tan * 2.2.dp.toPx() - norm * 4.5.dp.toPx()
                    val fr = cPt - tan * 2.2.dp.toPx() + norm * 4.5.dp.toPx()
                    val cp = Path().apply {
                        moveTo(fl.x, fl.y)
                        lineTo(tip.x, tip.y)
                        lineTo(fr.x, fr.y)
                    }
                    drawPath(
                        cp,
                        color = Color(0xFFFACC15),
                        style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                }

                // 各停留所のリング＆水平ライン
                val rightEnd = w - 12.dp.toPx()
                stopsReversed.forEachIndexed { idx, stop ->
                    val lineY = (idx + 0.52f) * itemH
                    var lo = 0f
                    var hi = 1f
                    repeat(10) {
                        val mid = (lo + hi) * 0.5f
                        if (bezier(mid).y > lineY) lo = mid else hi = mid
                    }
                    val c = bezier((lo + hi) * 0.5f)
                    val lineColor = when {
                        stop.isAlightStop -> Color(0xFFEF4444)
                        stop.isNext -> theme.primaryAccent
                        else -> Color(0xFF475569)
                    }
                    val ringR = if (stop.isNext) 7.dp.toPx() else 5.2.dp.toPx()
                    drawLine(
                        color = lineColor,
                        start = Offset(c.x + ringR + 2.dp.toPx(), lineY),
                        end = Offset(rightEnd, lineY),
                        strokeWidth = if (stop.isNext || stop.isAlightStop) 2.dp.toPx() else 1.1.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    if (idx == 0 && stop.isTerminus) {
                        val ow = 13.dp.toPx()
                        val oh = 7.5.dp.toPx()
                        drawOval(
                            color = if (stop.isAlightStop) Color(0xFFEF4444) else Color.White,
                            topLeft = Offset(c.x - ow / 2f, lineY - oh / 2f),
                            size = Size(ow, oh),
                            style = Stroke(width = 2.dp.toPx())
                        )
                    } else {
                        drawCircle(
                            color = Color(0xFF0E1218),
                            radius = ringR,
                            center = c
                        )
                        drawCircle(
                            color = if (stop.isAlightStop) Color(0xFFEF4444) else if (stop.isNext) theme.primaryAccent else Color.White,
                            radius = ringR,
                            center = c,
                            style = Stroke(width = if (stop.isNext) 2.8.dp.toPx() else 1.8.dp.toPx())
                        )
                    }
                }
            }

            // 停留所名＋所要分数テキストレイヤー
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 62.dp, end = 12.dp)
            ) {
                stopsReversed.forEach { stop ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.56f),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.Bottom,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(
                                    text = stop.name,
                                    color = when {
                                        stop.isAlightStop -> Color(0xFFF87171)
                                        stop.isNext -> Color.White
                                        else -> Color(0xFFE2E8F0)
                                    },
                                    fontSize = if (stop.isNext) 14.5.sp else 13.sp,
                                    fontWeight = if (stop.isNext || stop.isAlightStop) FontWeight.Black else FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false)
                                )
                                if (stop.isAlightStop) {
                                    Text(
                                        text = "降車予定",
                                        color = Color(0xFFF87171),
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                } else if (stop.isTerminus) {
                                    Text(
                                        text = "終点",
                                        color = Color(0xFF94A3B8),
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                            Text(
                                text = if (stop.etaMinutesFromNow <= 0) "到着" else "約${stop.etaMinutesFromNow}分",
                                color = if (stop.isAlightStop) Color(0xFFFCA5A5) else Color(0xFFCBD5E1),
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(0.44f)
                                .padding(top = 1.dp),
                            contentAlignment = Alignment.TopStart
                        ) {
                            Text(
                                text = stop.romaji,
                                color = Color(0xFF94A3B8),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Medium,
                                fontFamily = busLcdLatinFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 画面2: 実車LECIPデジタル運賃表モニター（高さ196dp）
 * - 対キロ区間制：整理券番号 1〜6 のLED風アンバー／ホワイト運賃グリッド（乗車区間1番を強調）
 * - 均一運賃制：大型の均一運賃表示（IC / 現金）
 */
@Composable
private fun BusLcdFareTableScreen(
    state: BusMonitorResolvedState
) {
    val theme = state.operatorTheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0C1016))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 見出しバー
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(4.dp)
                        .height(14.dp)
                        .background(theme.primaryAccent)
                )
                Text(
                    text = if (state.isFlatFare) "運賃のご案内" else "運賃表（整理券番号別）",
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Black
                )
                Text(
                    text = "FARE",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = busLcdLatinFont
                )
            }
            Text(
                text = "降車: ${state.alightingStopName}",
                color = Color(0xFFF87171),
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (state.isFlatFare) {
            // 均一運賃バス（都営バス・23区系など）
            val ic = state.icFareYen ?: 210
            val cash = state.cashFareYen ?: 210
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF151C27))
                        .border(1.5.dp, Color(0xFFF59E0B), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("IC運賃（Suica / PASMO）", color = Color(0xFFFDE68A), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${ic}円",
                            color = Color(0xFFFACC15),
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = busLcdLatinFont
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF151C27))
                        .border(1.dp, Color(0xFF334155), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("現金運賃（大人均一）", color = Color(0xFFCBD5E1), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "${cash}円",
                            color = Color.White,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = busLcdLatinFont
                        )
                    }
                }
            }
        } else {
            // 対キロ区間制運賃グリッド（実車LECIP整理券番号 1〜6）
            val rows = state.fareZones.chunked(3)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                rows.forEach { rowZones ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowZones.forEach { zone ->
                            val isMine = zone.isUserBoardingZone
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (isMine) Color(0xFF231D12) else Color(0xFF151B24))
                                    .border(
                                        width = if (isMine) 1.5.dp else 1.dp,
                                        color = if (isMine) Color(0xFFF59E0B) else Color(0xFF2B3544),
                                        shape = RoundedCornerShape(6.dp)
                                    )
                                    .padding(horizontal = 7.dp, vertical = 4.dp)
                            ) {
                                // 左上: 整理券番号バッジ
                                Row(
                                    modifier = Modifier.align(Alignment.TopStart),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(if (isMine) Color(0xFFF59E0B) else Color(0xFF334155)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${zone.ticketNumber}",
                                            color = if (isMine) Color.Black else Color.White,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = busLcdLatinFont
                                        )
                                    }
                                    if (isMine) {
                                        Text(
                                            text = "ご乗車",
                                            color = Color(0xFFFDE68A),
                                            fontSize = 8.5.sp,
                                            fontWeight = FontWeight.Black
                                        )
                                    }
                                }
                                // 右下: LED風デジタル運賃金額
                                Text(
                                    text = "${zone.icFareYen}",
                                    color = if (isMine) Color(0xFFFACC15) else Color(0xFFE2E8F0),
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = busLcdLatinFont,
                                    modifier = Modifier.align(Alignment.BottomEnd)
                                )
                            }
                        }
                        repeat(3 - rowZones.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // 下段：IC / 現金サマリー＆両替案内
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(5.dp))
                .background(Color(0xFF151B24))
                .padding(horizontal = 9.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val icStr = state.icFareYen?.let { "IC ${it}円" } ?: "IC対応"
            val cashStr = state.cashFareYen?.let { "現金 ${it}円" } ?: ""
            Text(
                text = listOf(icStr, cashStr).filter { it.isNotBlank() }.joinToString(" / "),
                color = Color(0xFFFACC15),
                fontSize = 11.sp,
                fontWeight = FontWeight.Black
            )
            Text(
                text = "両替・チャージは停車中にお願いします",
                color = Color(0xFF94A3B8),
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * 画面3: 実車LECIP「系統・経由・行先」＋ 乗換接続・到着予定案内（高さ196dp）
 */
@Composable
private fun BusLcdRouteInfoScreen(
    state: BusMonitorResolvedState,
    nextTransitLeg: RouteLeg?
) {
    val theme = state.operatorTheme
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF12161E))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 1. [系 統 ▶] [経 由 ▶] [行 先 ▶]（実車LECIP準拠・事業者カラー矢印）
        BusLecipInfoRow(label = "系 統", value = state.routeNumber.ifBlank { state.operatorTheme.operatorName }, accent = theme.primaryAccent)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF242D3B)))
        BusLecipInfoRow(label = "経 由", value = state.viaName, accent = theme.primaryAccent)
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF242D3B)))
        BusLecipInfoRow(label = "行 先", value = "${state.destinationName} 行", accent = theme.primaryAccent)

        // 2. 実用フッター：降車到着予定 または 次の電車・バス乗換接続案内
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF1A2230))
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(6.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp)
        ) {
            if (nextTransitLeg != null) {
                val nextDep = nextTransitLeg.depTime
                val marginMin = if (nextDep != null) {
                    Duration.between(state.estimatedAlightTime, nextDep).toMinutes().toInt()
                } else null
                val nextHead = YamanoteHeadsignResolver.formatHeadsignForDisplay(nextTransitLeg.headsign, isBus = isBusTransitLeg(nextTransitLeg))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "降車後の乗換: ${nextTransitLeg.lineName}",
                            color = Color(0xFF38BDF8),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (marginMin != null) {
                            Text(
                                text = if (marginMin >= 0) "乗換余裕 ${marginMin}分" else "接続注意",
                                color = if (marginMin >= 5) Color(0xFF4ADE80) else Color(0xFFF87171),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Black
                            )
                        }
                    }
                    Text(
                        text = listOfNotNull(
                            nextDep?.let { "${hm(it)}発" },
                            nextHead.takeIf { it.isNotBlank() },
                            nextTransitLeg.platform.takeIf { it.isNotBlank() }
                        ).joinToString(" · "),
                        color = Color(0xFFE2E8F0),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "乗車: ${state.boardingStopName}${if (state.boardingPlatform.isNotBlank()) " (${state.boardingPlatform})" else ""}",
                            color = Color(0xFF94A3B8),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "降車: ${state.alightingStopName}",
                            color = Color(0xFFF87171),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = "${hm(state.estimatedAlightTime)}着予定",
                            color = Color(0xFF4ADE80),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Black
                        )
                        Text(
                            text = "あと${state.etaToAlightMinutes}分（${state.stopsUntilAlight}停）",
                            color = Color(0xFFCBD5E1),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BusLecipInfoRow(
    label: String,
    value: String,
    accent: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = Modifier.height(24.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .fillMaxHeight()
                    .background(Color(0xFFFAF6EE), RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = Color(0xFF14181F),
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 12.sp,
                    letterSpacing = 1.5.sp
                )
            }
            Canvas(
                modifier = Modifier
                    .width(9.dp)
                    .fillMaxHeight()
            ) {
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(size.width, size.height / 2f)
                    lineTo(0f, size.height)
                    close()
                }
                drawPath(path, color = accent)
            }
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            color = Color.White,
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
