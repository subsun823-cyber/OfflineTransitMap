package com.example.offlinetransitmap

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.rememberSplineBasedDecay
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

// 一覧に並べるもの:日付の見出し、または出発1件
private sealed interface SheetItem {
    data class Header(val label: String) : SheetItem
    data class Entry(val departure: Departure) : SheetItem
}

enum class TimetableViewTab(val label: String) {
    UPCOMING("直近の発車"),
    FULL_DIAGRAM("時刻表")
}

enum class TimetableDayFilter(val label: String) {
    TODAY("今日"),
    WEEKDAY("平日"),
    SATURDAY("土曜"),
    SUNDAY("日曜・休日");

    fun resolveTargetDate(baseToday: LocalDate): LocalDate {
        return when (this) {
            TODAY -> baseToday
            WEEKDAY -> {
                var d = baseToday
                while (d.dayOfWeek.value in 6..7) d = d.plusDays(1)
                d
            }
            SATURDAY -> {
                var d = baseToday
                while (d.dayOfWeek.value != 6) d = d.plusDays(1)
                d
            }
            SUNDAY -> {
                var d = baseToday
                while (d.dayOfWeek.value != 7) d = d.plusDays(1)
                d
            }
        }
    }
}

private fun dateLabel(date: LocalDate, today: LocalDate): String {
    val md = "${date.monthValue}月${date.dayOfMonth}日"
    return if (ChronoUnit.DAYS.between(today, date) == 1L) {
        "明日 $md"
    } else {
        val w = "月火水木金土日"[date.dayOfWeek.value - 1]
        "$md($w)"
    }
}

// 時刻順に並べ、同一時刻・同一路線・同一行先の重複便を排除して最大26本まで見出し付きで構築する
private fun buildItems(departures: List<Departure>, now: LocalDateTime): List<SheetItem> {
    val today = now.toLocalDate()
    val result = mutableListOf<SheetItem>()
    var lastDate = today
    val uniqueDepartures = departures
        // シートを開いたまま分が切り替わった場合も、すでに発車時刻を過ぎた列車が「今すぐ」のまま残らないよう除外する
        .filter { dep ->
            dep.isBus || !dep.time.truncatedTo(ChronoUnit.MINUTES).isBefore(now)
        }
        .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
        .sortedBy { it.time }
        .take(26)

    for (d in uniqueDepartures) {
        val date = d.time.toLocalDate()
        if (date != lastDate) {
            result.add(SheetItem.Header(dateLabel(date, today)))
            lastDate = date
        }
        result.add(SheetItem.Entry(d))
    }
    return result
}

private fun formatTime(t: LocalDateTime): String =
    "${t.hour}:${"%02d".format(t.minute)}"

private fun stripLeadingVehicleEmoji(text: String): String =
    text.trim()
        .removePrefix("🚃")
        .removePrefix("🚆")
        .removePrefix("🚇")
        .removePrefix("🚌")
        .removePrefix("📡")
        .trim()

/** フィルターチップ用に長すぎる括弧付き路線名をすっきり短縮（「御殿場線特急（ふじさん）」→「特急ふじさん」等） */
internal fun formatShortLineChipName(rawName: String): String {
    val trimmed = rawName.trim()
    val parenMatch = Regex("（([^）]+)）|\\(([^)]+)\\)").find(trimmed)
    if (trimmed.length > 10 && parenMatch != null) {
        val inner = (parenMatch.groupValues[1].ifBlank { parenMatch.groupValues[2] }).trim()
        val before = trimmed.substring(0, parenMatch.range.first).trim()
        if (before.contains("特急") && inner.isNotBlank() && inner.length <= 8) {
            return "特急$inner"
        }
        if (before.isNotBlank() && before.length <= 10) {
            return before
        }
    }
    return trimmed
}

// 実車・駅サインの駅ナンバリングに近い Helvetica Bold フォント
private val StationNumberingFontFamily = FontFamily(
    Font(R.font.lcd_helvetica_bold, FontWeight.Bold)
)

// スクロール中の毎フレーム割り当てを防ぐ共通スタイル・シェイプ定数
private val NoPadTextStyle = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
private val SquareBadgeShape = RoundedCornerShape(4.dp)
private val LinePillShape = RoundedCornerShape(6.dp)
private val FullNumberSquareShape = RoundedCornerShape(4.dp)
private val PillShape = RoundedCornerShape(100.dp)
private val OriginBadgeShape = RoundedCornerShape(4.dp)
private val MinuteCellShape = RoundedCornerShape(6.dp)
private val HourBadgeShape = RoundedCornerShape(8.dp)
private val SheetTopRoundedShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

internal enum class SheetSnapTarget {
    EXPANDED,
    HALF,
    DISMISS
}

/**
 * Googleマップ風の3段階ボトムシート（全画面展開 / ハーフ表示 / 閉じる）の吸着先を
 * 現在のドラッグ位置とスワイプ速度から決定する純粋関数。
 */
internal fun resolveSheetSnapTarget(
    currentOffsetPx: Float,
    halfOffsetPx: Float,
    sheetHeightPx: Float,
    velocityYPxPerSec: Float
): SheetSnapTarget {
    val dismissThreshold = halfOffsetPx + (sheetHeightPx - halfOffsetPx) * 0.34f
    val expandThreshold = halfOffsetPx * 0.52f
    return when {
        // 素早い上フリック → 全画面展開
        velocityYPxPerSec < -650f -> SheetSnapTarget.EXPANDED
        // ハーフ付近以降での強い下フリック → そのまま閉じる
        velocityYPxPerSec > 1550f && currentOffsetPx > halfOffsetPx * 0.55f -> SheetSnapTarget.DISMISS
        // 通常の下フリック → 全画面側ならまずハーフへ、ハーフ側なら閉じる
        velocityYPxPerSec > 650f -> {
            if (currentOffsetPx < halfOffsetPx * 0.85f) SheetSnapTarget.HALF
            else SheetSnapTarget.DISMISS
        }
        // ゆっくり離したときは距離で判定
        currentOffsetPx <= expandThreshold -> SheetSnapTarget.EXPANDED
        currentOffsetPx >= dismissThreshold -> SheetSnapTarget.DISMISS
        else -> SheetSnapTarget.HALF
    }
}

@Immutable
private data class LineCodeBadgeSpec(
    val code: String,
    val isSquare: Boolean,
    val isJrLogo: Boolean = false,
    val isJrLine: Boolean = false,
    val isJrCentral: Boolean = false
)

@Immutable
private data class StopNumberBadgeData(
    val prefix: String,
    val digits: String,
    val color: Color,
    val isSquare: Boolean
)

@Immutable
private data class DepartureRowUi(
    val key: String,
    val departure: Departure,
    val lineColor: Color,
    val badgeTextColor: Color,
    val lineCodeSpec: LineCodeBadgeSpec?,
    val displayHeadsign: String,
    val subInfoText: AnnotatedString,
    val expectedTimeText: String,
    val cleanVehicleStatus: String,
    val minutesDelta: Long
)

@Immutable
private sealed interface UpcomingListRow {
    val key: String
    val contentType: String

    @Immutable
    data class DateDivider(override val key: String, val label: String) : UpcomingListRow {
        override val contentType: String get() = "date_header"
    }

    @Immutable
    data class DepartureEntry(val ui: DepartureRowUi) : UpcomingListRow {
        override val key: String get() = ui.key
        override val contentType: String get() = "departure_row"
    }
}

@Immutable
private data class StopRowUi(
    val key: String,
    val stop: TripStop,
    val displayStationName: String,
    val statusLine: String,
    val isBoarding: Boolean,
    val isBefore: Boolean,
    val hasDeparted: Boolean,
    val isOriginStop: Boolean,
    val isTerminal: Boolean,
    val isFirstShown: Boolean,
    val isLastShown: Boolean,
    val hasHiddenBefore: Boolean,
    val stopNumberBadge: StopNumberBadgeData?,
    val schedText: String?,
    val dispText: String,
    val showChangedTime: Boolean,
    val cleanVehicleStatus: String
)

/**
 * 便詳細タイムラインの各停車駅・バス停が「実際に出発（通過）済みか」を判定する純粋関数。
 *
 * 開いた駅／バス停より手前か（`stop.seq < departure.seq`）だけで出発済みと決めつけず、
 * 1) リアルタイム在線位置（`vehicleSeq`）がある場合は `stop.seq < vehicleSeq`、
 * 2) 在線位置がない場合は現在時刻 `now`（分単位）と予定時刻 `stop.time`（遅延反映済み）を比較する。
 */
internal fun isTripStopDeparted(
    stop: TripStop,
    now: LocalDateTime,
    vehicleSeq: Int?
): Boolean {
    if (vehicleSeq != null && vehicleSeq > 0) {
        return stop.seq < vehicleSeq
    }
    return stop.time.truncatedTo(ChronoUnit.MINUTES).isBefore(now.truncatedTo(ChronoUnit.MINUTES))
}

internal fun formatTripStopBaseStatus(
    stop: TripStop,
    now: LocalDateTime,
    vehicleSeq: Int?,
    isTerminal: Boolean
): String {
    val departed = isTripStopDeparted(stop, now, vehicleSeq)
    return when {
        departed && stop.isRealtime && stop.delayMinutes >= 1 ->
            if (isTerminal) "約${stop.delayMinutes}分遅れで到着" else "約${stop.delayMinutes}分遅れで出発"
        departed && stop.isRealtime && stop.delayMinutes <= -1 ->
            if (isTerminal) "約${kotlin.math.abs(stop.delayMinutes)}分早着" else "約${kotlin.math.abs(stop.delayMinutes)}分早発で出発"
        departed ->
            if (isTerminal) "定刻に到着済み" else "定刻に出発済み"
        stop.isRealtime && stop.delayMinutes >= 1 ->
            "約${stop.delayMinutes}分遅れ"
        stop.isRealtime && stop.delayMinutes <= -1 ->
            "約${kotlin.math.abs(stop.delayMinutes)}分早発"
        isTerminal ->
            "定刻到着予定"
        else ->
            "定刻出発予定"
    }
}

@Immutable
internal data class FullDayMinuteCell(
    val key: String,
    val departure: Departure,
    val minuteText: String,
    val subLabel: String,
    val isSpecial: Boolean,
    val isOrigin: Boolean
)

@Immutable
internal data class FullDayHourChunkRow(
    val key: String,
    val hourKey: Int,
    val displayHour: String,
    val chunkIndex: Int,
    val isFirstChunkOfHour: Boolean,
    val isLastChunkOfHour: Boolean,
    val cells: List<FullDayMinuteCell>
)

private fun isSpecialTrainType(cleanType: String): Boolean {
    if (cleanType.isBlank()) return false
    return cleanType.contains("特急") || cleanType.contains("特快") || cleanType.contains("快速") ||
        cleanType.contains("急行") || cleanType.contains("準急") || cleanType.contains("ライナー") ||
        cleanType.contains("寝台") || cleanType.contains("快特") || cleanType.contains("あずさ") ||
        cleanType.contains("かいじ") || cleanType.contains("富士回遊") ||
        cleanType.contains("ロマンスカー") || cleanType.contains("ラピッド")
}

private fun buildDepartureSubInfoAnnotatedString(
    status: String,
    platform: String,
    carCount: Int?,
    isBus: Boolean,
    cleanType: String,
    isSpecialType: Boolean,
    isRealtime: Boolean,
    delayMinutes: Int,
    scheduledTimeText: String?,
    expectedTimeText: String,
    isDark: Boolean,
    metaColor: Color
): AnnotatedString {
    val statusColor = when {
        !isRealtime -> metaColor
        delayMinutes >= 1 -> if (isDark) Color(0xFFF28B82) else Color(0xFFD93025)
        delayMinutes <= -1 -> if (isDark) Color(0xFFFDD663) else Color(0xFFE37400)
        else -> if (isDark) Color(0xFF81C995) else Color(0xFF188038)
    }
    val typeColor = if (isSpecialType) {
        if (isDark) Color(0xFF66D4E0) else Color(0xFF006B77)
    } else {
        metaColor
    }
    val hasType = cleanType.isNotBlank() && !isBus

    return buildAnnotatedString {
        if (isRealtime) {
            val rtLabel = when {
                delayMinutes >= 1 -> "${delayMinutes}分遅れ"
                delayMinutes <= -1 -> "${kotlin.math.abs(delayMinutes)}分早着"
                else -> "定刻"
            }
            withStyle(SpanStyle(color = statusColor)) {
                append(rtLabel)
            }
            if (delayMinutes != 0 && !scheduledTimeText.isNullOrBlank() && scheduledTimeText != expectedTimeText) {
                withStyle(SpanStyle(color = metaColor)) { append(" · ") }
                withStyle(SpanStyle(color = metaColor, textDecoration = TextDecoration.LineThrough)) {
                    append(scheduledTimeText)
                }
            }
            val restDetail = buildList {
                if (platform.isNotBlank()) add(platform)
                if (!isBus && carCount != null && carCount > 0) add("${carCount}両")
            }.joinToString(" · ")
            if (restDetail.isNotBlank()) {
                withStyle(SpanStyle(color = metaColor)) {
                    append(" · ")
                    append(restDetail)
                }
            }
        } else {
            val parts = buildList {
                if (status.isNotBlank()) add(status)
                if (platform.isNotBlank()) add(platform)
                if (!isBus && carCount != null && carCount > 0) add("${carCount}両")
            }.joinToString(" · ")
            withStyle(SpanStyle(color = metaColor)) {
                append(parts)
            }
        }
        if (hasType) {
            withStyle(SpanStyle(color = metaColor)) { append(" · ") }
            withStyle(SpanStyle(color = typeColor)) { append(cleanType) }
        }
    }
}

private fun buildDepartureRowUi(
    d: Departure,
    key: String,
    stationName: String,
    minutesDelta: Long,
    isPast: Boolean,
    isDark: Boolean,
    metaColor: Color
): DepartureRowUi {
    val lineColor = Color(d.lineColor)
    val badgeTextColor = if (lineColor.luminance() > 0.55f) Color(0xFF1F1F1F) else Color.White
    val lineCodeSpec = if (d.isBus) null else resolveLineCodeSpec(d.lineName, d.operatorLabel, stationName)
    val cleanType = cleanTrainType(d.trainType)
    val isSpecialType = isSpecialTrainType(cleanType)
    val carCount = resolveEffectiveCarCount(d, stationName)
    val scheduledTimeText = d.scheduledTime?.let { formatTime(it) }
    val expectedTimeText = formatTime(d.time)
    val status = if (isPast) {
        if (d.isRealtime && d.delayMinutes >= 1) "約${d.delayMinutes}分遅れで出発" else "出発済み"
    } else {
        "定刻出発予定"
    }
    return DepartureRowUi(
        key = key,
        departure = d,
        lineColor = lineColor,
        badgeTextColor = badgeTextColor,
        lineCodeSpec = lineCodeSpec,
        displayHeadsign = YamanoteHeadsignResolver.formatHeadsignForDisplay(
            headsign = d.headsign,
            isBus = d.isBus,
            hasTrip = d.tripNo != 0L
        ),
        subInfoText = buildDepartureSubInfoAnnotatedString(
            status = status,
            platform = d.platform,
            carCount = carCount,
            isBus = d.isBus,
            cleanType = cleanType,
            isSpecialType = isSpecialType,
            isRealtime = d.isRealtime,
            delayMinutes = d.delayMinutes,
            scheduledTimeText = scheduledTimeText,
            expectedTimeText = expectedTimeText,
            isDark = isDark,
            metaColor = metaColor
        ),
        expectedTimeText = expectedTimeText,
        cleanVehicleStatus = stripLeadingVehicleEmoji(d.realtimeVehicleStatus),
        minutesDelta = minutesDelta
    )
}

/**
 * 全時間帯時刻表を、1時間あたり1巨大FlowRowではなく「固定列数の均一な小行」へ事前分割する。
 * これにより、ラッシュ時間帯（1時間あたり50〜120本）が画面に入る瞬間のフレーム落ちと
 * スクロール速度の急変（カクツキ）を根本的に解消する。
 */
internal fun buildFullDayHourChunkRows(
    departures: List<Departure>,
    columnsPerRow: Int
): List<FullDayHourChunkRow> {
    if (departures.isEmpty()) return emptyList()
    val cols = columnsPerRow.coerceAtLeast(1)
    val baseDate = departures.first().time.toLocalDate()
    val byHour = departures.groupBy { dep ->
        val h = dep.time.hour
        val isNextDay = dep.time.toLocalDate() > baseDate
        if (isNextDay && h < 4) h + 24 else h
    }.toSortedMap()

    val rows = ArrayList<FullDayHourChunkRow>(byHour.size * 2)
    for ((hourKey, hourDeps) in byHour) {
        val displayHour = if (hourKey >= 24) "翌${hourKey - 24}" else "$hourKey"
        val cells = hourDeps.mapIndexed { idx, dep ->
            val cleanType = cleanTrainType(dep.trainType)
            val isSpecial = isSpecialTrainType(cleanType)
            val shortHead = dep.headsign.take(2)
            val subLabel = if (cleanType.isNotBlank() && cleanType != "普通" && cleanType != "各停" && cleanType != "各駅停車") {
                "${cleanType.take(2)}·$shortHead"
            } else {
                shortHead
            }
            FullDayMinuteCell(
                key = "c_${hourKey}_${idx}_${dep.tripNo}_${dep.time.minute}",
                departure = dep,
                minuteText = "%02d".format(dep.time.minute),
                subLabel = subLabel,
                isSpecial = isSpecial,
                isOrigin = dep.isOrigin
            )
        }
        val chunks = cells.chunked(cols)
        val lastChunkIdx = chunks.lastIndex
        chunks.forEachIndexed { chunkIdx, chunkCells ->
            rows.add(
                FullDayHourChunkRow(
                    key = "h_${hourKey}_$chunkIdx",
                    hourKey = hourKey,
                    displayHour = displayHour,
                    chunkIndex = chunkIdx,
                    isFirstChunkOfHour = chunkIdx == 0,
                    isLastChunkOfHour = chunkIdx == lastChunkIdx,
                    cells = chunkCells
                )
            )
        }
    }
    return rows
}

/**
 * 路線名・事業者・駅名から公式の路線記号または JR マークを解決する。
 * - JR ナンバリング路線（山手 JY / 中央快速 JC / 横浜 JH 等）＝角丸四角枠（ただしナンバリング区間外の駅では JR マーク）
 * - JR 非ナンバリング路線（中央線特急 / 八高線 / 相模線 / 新幹線 等）＝公式の緑 JR マーク
 * - 東急・東武・つくばエクスプレス＝角丸四角枠、京王・小田急・メトロ・都営・西武・京急・京成・相鉄等＝丸枠
 */
private fun resolveLineCodeSpec(
    lineName: String,
    operatorLabel: String,
    stationName: String = ""
): LineCodeBadgeSpec? {
    val ln = lineName.trim()
    val op = operatorLabel.trim()
    val isJrCentralOp = op.contains("JR東海") || op.contains("ＪＲ東海") || op.contains("東海旅客") ||
        ln.contains("ホームライナー") || ln.contains("ふじかわ") || ln.contains("サンライズ") ||
        (stationName.isNotBlank() && resolveStationNumberDigits("CA", stationName, 0).isNotBlank() && stationName.removeSuffix("駅") != "熱海")
    val isJrOp = isJrCentralOp || op.contains("JR") || op.contains("ＪＲ") || ln.startsWith("JR") || ln.startsWith("ＪＲ")

    // 1. JR 特急・新幹線・ライナー（八王子・新宿等でも JR マーク表示、JR東海区間はオレンジJRマーク）
    val isJrLimitedOrShinkansen = (
        ln.contains("特急") || ln.contains("新幹線") || ln.contains("ライナー") ||
            ln.contains("あずさ") || ln.contains("かいじ") || ln.contains("富士回遊") ||
            ln.contains("ふじかわ") || ln.contains("サンライズ") ||
            ln.contains("成田エクスプレス") || ln.contains("踊り子") || ln.contains("ひたち") || ln.contains("ときわ")
        ) && (
        isJrOp || ln.contains("中央") || ln.contains("新幹線") || ln.contains("常磐") ||
            ln.contains("東海道") || ln.contains("総武") || ln.contains("成田") || ln.contains("湘南")
        )
    if (isJrLimitedOrShinkansen) {
        return LineCodeBadgeSpec("", isSquare = false, isJrLogo = true, isJrLine = true, isJrCentral = isJrCentralOp)
    }

    // 2. JR 非ナンバリング路線（八高線・相模線・房総各線・地方本線など）→ 公式 JR マーク
    val isNonNumberedJr = ln.contains("八高") || ln.contains("相模線") ||
        ln.contains("内房") || ln.contains("外房") || ln.contains("東金") ||
        ln.contains("久留里") || ln.contains("鹿島") || ln.contains("水戸線") ||
        ln.contains("水郡") || ln.contains("両毛") || (ln.contains("日光線") && !ln.contains("東武")) ||
        ln.contains("烏山") || ln.contains("吾妻") || ln.contains("上越線") ||
        ln.contains("信越") || ln.contains("篠ノ井") || ln.contains("大糸") ||
        ln.contains("飯田線") ||
        ln.contains("伊東線") || ln.contains("小海") || ln.contains("成田線")
    if (isNonNumberedJr) {
        val jrCentralNonNum = isJrCentralOp || ln.contains("飯田線")
        return LineCodeBadgeSpec("", isSquare = false, isJrLogo = true, isJrLine = true, isJrCentral = jrCentralNonNum)
    }

    // 3. JR ナンバリング路線（ただし当該駅がナンバリング対象外区間なら緑 JR マークへフォールバック）
    val jrNumberedCode: String? = when {
        ln.contains("御殿場") -> "CB"
        ln.contains("身延") -> "CC"
        ln.contains("山手") -> "JY"
        ln.contains("中央・総武") || ln.contains("中央総武") || ln.contains("総武緩行") || ln.contains("中央緩行") -> "JB"
        ln.contains("中央線") || ln.contains("中央本線") || ln.contains("中央快速") || ln.contains("青梅") || ln.contains("五日市") -> "JC"
        ln.contains("京浜東北") || ln.contains("根岸") -> "JK"
        ln.contains("埼京") || ln.contains("川越") -> "JA"
        ln.contains("湘南新宿") -> "JS"
        ln.contains("東海道") && (op.contains("JR東海") || op.contains("東海") || (stationName.isNotBlank() && resolveStationNumberDigits("CA", stationName, 0).isNotBlank() && stationName.removeSuffix("駅") != "熱海")) -> "CA"
        ln.contains("東海道") -> "JT"
        ln.contains("宇都宮") && !ln.contains("東武") -> "JU"
        ln.contains("高崎") || ln.contains("東北") || ln.contains("上野東京") -> "JU"
        ln.contains("横須賀") || ln.contains("総武快速") || ln.contains("総武本") -> "JO"
        ln.contains("京葉") -> "JE"
        ln.contains("常磐線各") || ln.contains("常磐緩行") -> "JL"
        ln.contains("常磐") -> "JJ"
        ln.contains("武蔵野") -> "JM"
        ln.contains("南武") -> "JN"
        ln.contains("横浜線") -> "JH"
        ln.contains("鶴見") -> "JI"
        else -> null
    }
    if (jrNumberedCode != null) {
        val isCentralCode = jrNumberedCode == "CA" || jrNumberedCode == "CB" || jrNumberedCode == "CC" || isJrCentralOp
        if (stationName.isNotBlank() && jrNumberedCode != "CB" && jrNumberedCode != "CC") {
            val digits = resolveStationNumberDigits(jrNumberedCode, stationName, fallbackNum = 0)
            if (digits.isBlank()) {
                return LineCodeBadgeSpec("", isSquare = false, isJrLogo = true, isJrLine = true, isJrCentral = isCentralCode)
            }
        }
        return LineCodeBadgeSpec(jrNumberedCode, isSquare = true, isJrLogo = false, isJrLine = true, isJrCentral = isCentralCode)
    }
    if (isJrOp) {
        return LineCodeBadgeSpec("", isSquare = false, isJrLogo = true, isJrLine = true, isJrCentral = isJrCentralOp)
    }

    // 4. 私鉄・地下鉄（実際の路線記号の枠形状に合わせる）
    return when {
        // 京王電鉄（丸枠 KO / IN）
        ln.contains("井の頭") -> LineCodeBadgeSpec("IN", isSquare = false)
        ln.contains("京王") || ln.contains("高尾線") || ln.contains("相模原線") || ln.contains("競馬場線") || ln.contains("動物園線") || op.contains("京王") -> LineCodeBadgeSpec("KO", isSquare = false)

        // 小田急電鉄（丸枠 OH / OE / OT）
        ln.contains("江ノ島") && (op.contains("小田急") || ln.contains("小田急")) -> LineCodeBadgeSpec("OE", isSquare = false)
        ln.contains("多摩線") && (op.contains("小田急") || ln.contains("小田急")) -> LineCodeBadgeSpec("OT", isSquare = false)
        ln.contains("小田急") || op.contains("小田急") -> LineCodeBadgeSpec("OH", isSquare = false)

        // 東京メトロ（丸枠）
        ln.contains("銀座") -> LineCodeBadgeSpec("G", isSquare = false)
        ln.contains("丸ノ内") -> LineCodeBadgeSpec("M", isSquare = false)
        ln.contains("日比谷") -> LineCodeBadgeSpec("H", isSquare = false)
        ln.contains("東西") -> LineCodeBadgeSpec("T", isSquare = false)
        ln.contains("千代田") -> LineCodeBadgeSpec("C", isSquare = false)
        ln.contains("有楽町") && !ln.contains("西武") -> LineCodeBadgeSpec("Y", isSquare = false)
        ln.contains("半蔵門") -> LineCodeBadgeSpec("Z", isSquare = false)
        ln.contains("南北") -> LineCodeBadgeSpec("N", isSquare = false)
        ln.contains("副都心") -> LineCodeBadgeSpec("F", isSquare = false)

        // 都営地下鉄（丸枠）
        ln.contains("浅草") -> LineCodeBadgeSpec("A", isSquare = false)
        ln.contains("三田") -> LineCodeBadgeSpec("I", isSquare = false)
        ln.contains("新宿線") && (op.contains("都営") || ln.contains("都営")) -> LineCodeBadgeSpec("S", isSquare = false)
        ln.contains("大江戸") -> LineCodeBadgeSpec("E", isSquare = false)

        // 東急電鉄（角丸四角枠）
        ln.contains("東横") -> LineCodeBadgeSpec("TY", isSquare = true)
        ln.contains("目黒") -> LineCodeBadgeSpec("MG", isSquare = true)
        ln.contains("田園都市") -> LineCodeBadgeSpec("DT", isSquare = true)
        ln.contains("大井町") -> LineCodeBadgeSpec("OM", isSquare = true)
        ln.contains("池上") -> LineCodeBadgeSpec("IK", isSquare = true)
        ln.contains("多摩川") && (op.contains("東急") || ln.contains("東急")) -> LineCodeBadgeSpec("TM", isSquare = true)
        ln.contains("世田谷") -> LineCodeBadgeSpec("SG", isSquare = true)
        ln.contains("こどもの国") -> LineCodeBadgeSpec("KD", isSquare = true)
        ln.contains("東急新横浜") -> LineCodeBadgeSpec("SH", isSquare = true)

        // 西武鉄道（丸枠）
        ln.contains("西武池袋") || ln.contains("西武秩父") || ln.contains("西武有楽町") || ln.contains("狭山") || ln.contains("豊島") -> LineCodeBadgeSpec("SI", isSquare = false)
        ln.contains("西武新宿") || ln.contains("拝島") || ln.contains("西武園") -> LineCodeBadgeSpec("SS", isSquare = false)
        ln.contains("国分寺") -> LineCodeBadgeSpec("SK", isSquare = false)
        ln.contains("多摩湖") -> LineCodeBadgeSpec("ST", isSquare = false)
        ln.contains("西武多摩川") -> LineCodeBadgeSpec("SW", isSquare = false)
        ln.contains("山口線") -> LineCodeBadgeSpec("SY", isSquare = false)

        // 東武鉄道（角丸四角枠）
        ln.contains("東上") || ln.contains("越生") -> LineCodeBadgeSpec("TJ", isSquare = true)
        ln.contains("スカイツリー") || ln.contains("亀戸") || ln.contains("大師") -> LineCodeBadgeSpec("TS", isSquare = true)
        ln.contains("伊勢崎") -> LineCodeBadgeSpec("TI", isSquare = true)
        ln.contains("日光") || ln.contains("宇都宮") -> LineCodeBadgeSpec("TN", isSquare = true)
        ln.contains("野田") || ln.contains("アーバンパーク") -> LineCodeBadgeSpec("TD", isSquare = true)

        // 京急・京成・相鉄・その他
        ln.contains("京急") || ln.contains("京浜急行") || op.contains("京急") -> LineCodeBadgeSpec("KK", isSquare = false)
        ln.contains("北総") -> LineCodeBadgeSpec("HS", isSquare = false)
        ln.contains("京成") || op.contains("京成") -> LineCodeBadgeSpec("KS", isSquare = false)
        ln.contains("相鉄") || ln.contains("相模鉄道") || op.contains("相鉄") -> LineCodeBadgeSpec("SO", isSquare = false)
        ln.contains("つくば") -> LineCodeBadgeSpec("TX", isSquare = true)
        ln.contains("りんかい") -> LineCodeBadgeSpec("R", isSquare = false)
        ln.contains("ゆりかもめ") -> LineCodeBadgeSpec("U", isSquare = false)
        ln.contains("多摩") && ln.contains("モノレール") -> LineCodeBadgeSpec("TT", isSquare = false)
        ln.contains("東京モノレール") -> LineCodeBadgeSpec("MO", isSquare = false)
        // 静岡・伊豆・富士急・箱根 私鉄路線記号
        ln.contains("伊豆急") || op.contains("伊豆急") -> LineCodeBadgeSpec("IZ", isSquare = false)
        ln.contains("駿豆") -> LineCodeBadgeSpec("IS", isSquare = true)
        ln.contains("大雄山") -> LineCodeBadgeSpec("ID", isSquare = true)
        ln.contains("静岡清水") || ln.contains("静岡鉄道") || op.contains("静岡鉄道") -> LineCodeBadgeSpec("S", isSquare = false)
        ln.contains("岳南") || op.contains("岳南") -> LineCodeBadgeSpec("GD", isSquare = true)
        ln.contains("遠州鉄道") || op.contains("遠州鉄道") -> LineCodeBadgeSpec("ET", isSquare = true)
        ln.contains("富士急") || op.contains("富士急") -> LineCodeBadgeSpec("FJ", isSquare = true)
        ln.contains("箱根登山") || op.contains("小田急箱根") || op.contains("箱根登山") -> LineCodeBadgeSpec("OH", isSquare = false)
        else -> null
    }
}

private fun defaultPrefixColor(prefix: String, fallback: Color): Color = when (prefix) {
    "R" -> Color(0xFF003894)
    "KO" -> Color(0xFFDD0077)
    "OH" -> Color(0xFF007ED5)
    "TY" -> Color(0xFFDA0442)
    "DT" -> Color(0xFF20A288)
    "MG" -> Color(0xFF009CD2)
    "SH" -> Color(0xFF890D84)
    "SI" -> Color(0xFF003399)
    "TJ" -> Color(0xFF004098)
    "TS" -> Color(0xFF0F6CC3)
    "KK" -> Color(0xFFE8334A)
    "KS" -> Color(0xFF005AAA)
    "SO" -> Color(0xFF004E9A)
    "CA" -> Color(0xFFF5761A)
    "CB" -> Color(0xFF3E7B3A)
    "CC" -> Color(0xFF7E22CE)
    else -> fallback
}

private fun isSquarePrefix(prefix: String): Boolean = prefix in setOf(
    "JY", "JB", "JC", "JK", "JA", "JS", "JT", "JU", "JO", "JE", "JL", "JJ", "JM", "JN", "JH", "JI", "CA", "CB", "CC",
    "TY", "MG", "DT", "OM", "IK", "TM", "SG", "KD", "SH",
    "TJ", "TS", "TI", "TN", "TD", "TX", "IS", "ID", "GD", "ET", "FJ"
)

/**
 * 停車駅一覧（列車時刻表）の各駅に対する公式駅ナンバリング（例: JC 22 / KO 52）を解決する。
 * 直通運転（埼京⇔りんかい、都営新宿⇔京王、千代田⇔小田急、副都心⇔東横/西武/東上 等）にも対応。
 */
private fun resolveStopNumberBadge(
    departure: Departure,
    stopName: String
): StopNumberBadgeData? {
    if (departure.isBus) return null
    val baseSpec = resolveLineCodeSpec(departure.lineName, departure.operatorLabel) ?: return null
    if (baseSpec.isJrLogo || baseSpec.code.isBlank()) return null

    val baseColor = Color(departure.lineColor)
    val primaryDigits = resolveStationNumberDigits(baseSpec.code, stopName, fallbackNum = 0)
    if (primaryDigits.isNotBlank()) {
        return StopNumberBadgeData(
            prefix = baseSpec.code,
            digits = primaryDigits,
            color = baseColor,
            isSquare = baseSpec.isSquare
        )
    }

    val throughCandidates = when (baseSpec.code) {
        "JA" -> listOf("R")
        "R" -> listOf("JA")
        "S" -> listOf("KO")
        "KO" -> listOf("S")
        "C" -> listOf("OH", "JL")
        "OH" -> listOf("C")
        "F" -> listOf("TY", "SI", "TJ")
        "TY" -> listOf("F", "SI", "TJ")
        "Z" -> listOf("DT", "TS")
        "DT" -> listOf("Z", "TS")
        "I", "N" -> listOf("MG", "SH", "SO")
        "MG" -> listOf("I", "N", "SH", "SO")
        "A" -> listOf("KK", "KS")
        "KK", "KS" -> listOf("A")
        "H" -> listOf("TS")
        "TS" -> listOf("H", "Z")
        else -> emptyList()
    }
    for (altPrefix in throughCandidates) {
        val altDigits = resolveStationNumberDigits(altPrefix, stopName, fallbackNum = 0)
        if (altDigits.isNotBlank()) {
            return StopNumberBadgeData(
                prefix = altPrefix,
                digits = altDigits,
                color = defaultPrefixColor(altPrefix, baseColor),
                isSquare = isSquarePrefix(altPrefix)
            )
        }
    }
    return null
}

// Google Maps の「経路」ダイヤ型右折矢印アイコン
@Composable
private fun DirectionsDiamondGlyph(
    tint: Color,
    cutoutColor: Color,
    modifier: Modifier = Modifier,
    size: Dp = 18.dp
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = w * 0.48f
        val diamond = Path().apply {
            moveTo(cx, cy - r)
            lineTo(cx + r, cy)
            lineTo(cx, cy + r)
            lineTo(cx - r, cy)
            close()
        }
        drawPath(diamond, color = tint)

        // 中央の右折矢印
        val sw = w * 0.105f
        val arrowPath = Path().apply {
            moveTo(cx - w * 0.14f, cy + h * 0.18f)
            lineTo(cx - w * 0.14f, cy - h * 0.04f)
            lineTo(cx + w * 0.16f, cy - h * 0.04f)
        }
        drawPath(
            arrowPath,
            color = cutoutColor,
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
        val head = Path().apply {
            moveTo(cx + w * 0.06f, cy - h * 0.16f)
            lineTo(cx + w * 0.19f, cy - h * 0.04f)
            lineTo(cx + w * 0.06f, cy + h * 0.08f)
        }
        drawPath(
            head,
            color = cutoutColor,
            style = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

// Google Maps のリアルタイム運行電波マーク（右上に広がる2本の波紋アーク、drawWithCache で割り当てゼロ化）
@Composable
private fun RealtimeSignalGlyph(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 11.dp
) {
    Spacer(
        modifier = modifier
            .size(size)
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val stroke = Stroke(width = w * 0.14f, cap = StrokeCap.Round)
                val dotCenter = Offset(w * 0.22f, h * 0.78f)
                val dotRadius = w * 0.12f
                val innerR = w * 0.38f
                val innerTopLeft = Offset(dotCenter.x - innerR, dotCenter.y - innerR)
                val innerSize = Size(innerR * 2f, innerR * 2f)
                val outerR = w * 0.66f
                val outerTopLeft = Offset(dotCenter.x - outerR, dotCenter.y - outerR)
                val outerSize = Size(outerR * 2f, outerR * 2f)
                onDrawBehind {
                    drawCircle(color = color, radius = dotRadius, center = dotCenter)
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = innerTopLeft,
                        size = innerSize,
                        style = stroke
                    )
                    drawArc(
                        color = color,
                        startAngle = -90f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = outerTopLeft,
                        size = outerSize,
                        style = stroke
                    )
                }
            }
    )
}

// 公式の駅ナンバリング2段バッジ（例: [JC / 22]、(KO / 52)）— 実サイン準拠の Helvetica Bold フォント
@Composable
private fun StationNumberFullBadge(
    prefix: String,
    digits: String,
    lineColor: Color,
    isSquare: Boolean,
    size: Dp = 27.dp,
    modifier: Modifier = Modifier
) {
    val shape = if (isSquare) FullNumberSquareShape else CircleShape
    val strokeWidth = if (isSquare) 2.2.dp else 2.0.dp
    val textColor = remember(isSquare, lineColor) {
        if (isSquare || lineColor.luminance() > 0.42f) Color(0xFF111317) else lineColor
    }
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(Color.White)
            .border(width = strokeWidth, color = lineColor, shape = shape),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy((-0.5).dp)
        ) {
            Text(
                text = prefix,
                fontFamily = StationNumberingFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = if (prefix.length >= 2) 7.5.sp else 8.5.sp,
                lineHeight = 8.sp,
                letterSpacing = (-0.3).sp,
                color = textColor,
                maxLines = 1,
                style = NoPadTextStyle
            )
            Text(
                text = digits,
                fontFamily = StationNumberingFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 11.sp,
                lineHeight = 11.sp,
                letterSpacing = (-0.5).sp,
                color = textColor,
                maxLines = 1,
                style = NoPadTextStyle
            )
        }
    }
}

// JR非ナンバリング路線用の公式緑JRマーク（背景透過・JRロゴのみ）
@Composable
private fun JrEastLogoMark(
    modifier: Modifier = Modifier,
    width: Dp = 21.dp,
    height: Dp = 13.dp
) {
    Image(
        painter = painterResource(id = R.drawable.ic_jr_east_mark),
        contentDescription = "JR",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(width = width, height = height)
    )
}

// JR東海 非ナンバリング・特急・ライナー用の公式オレンジJRマーク（背景透過・JRロゴのみ）
@Composable
private fun JrCentralLogoMark(
    modifier: Modifier = Modifier,
    width: Dp = 21.dp,
    height: Dp = 13.dp
) {
    Image(
        painter = painterResource(id = R.drawable.ic_jr_central_mark),
        contentDescription = "JR東海",
        contentScale = ContentScale.Fit,
        modifier = modifier.size(width = width, height = height)
    )
}

// Google Maps 風の路線記号バッジ（事前解決済み LineCodeBadgeSpec を受け取る高速版）
@Composable
private fun LineSymbolBadgeResolved(
    spec: LineCodeBadgeSpec?,
    lineColor: Color,
    isBus: Boolean,
    badgeSize: Dp = 23.dp,
    modifier: Modifier = Modifier
) {
    if (spec?.isJrLogo == true) {
        val w = badgeSize
        val h = badgeSize * 0.62f
        if (spec.isJrCentral) {
            JrCentralLogoMark(modifier = modifier, width = w, height = h)
        } else {
            JrEastLogoMark(modifier = modifier, width = w, height = h)
        }
        return
    }
    val shape = if (spec?.isSquare == true) SquareBadgeShape else CircleShape
    val scale = (badgeSize.value / 21f).coerceIn(0.95f, 1.45f)
    Box(
        modifier = modifier
            .size(badgeSize)
            .clip(shape)
            .background(Color.White)
            .border(width = if (spec?.isSquare == true) (2.1f * scale).dp else (1.9f * scale).dp, color = lineColor, shape = shape),
        contentAlignment = Alignment.Center
    ) {
        if (spec != null && spec.code.isNotBlank()) {
            val codeColor = remember(spec.isSquare, lineColor) {
                if (spec.isSquare || lineColor.luminance() > 0.42f) Color(0xFF111317) else lineColor
            }
            Text(
                text = spec.code,
                fontFamily = StationNumberingFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = ((if (spec.code.length >= 2) 9.8f else 11.8f) * scale).sp,
                lineHeight = (11.5f * scale).sp,
                letterSpacing = (-0.4).sp,
                color = codeColor,
                maxLines = 1,
                style = NoPadTextStyle
            )
        } else {
            Icon(
                imageVector = if (isBus) AppIcons.Bus else AppIcons.Train,
                contentDescription = null,
                tint = lineColor,
                modifier = Modifier.size((13f * scale).dp)
            )
        }
    }
}

// Google Maps 風の路線記号バッジ（JRナンバリング＝角丸四角枠 [JC]/[CA]、JR非ナンバリング＝緑/オレンジJRマーク、私鉄・地下鉄＝丸枠 (KO)）
@Composable
private fun LineSymbolBadge(
    lineName: String,
    operatorLabel: String,
    lineColor: Color,
    isBus: Boolean,
    stationName: String = "",
    modifier: Modifier = Modifier
) {
    val spec = remember(lineName, operatorLabel, isBus, stationName) {
        if (isBus) null else resolveLineCodeSpec(lineName, operatorLabel, stationName)
    }
    LineSymbolBadgeResolved(
        spec = spec,
        lineColor = lineColor,
        isBus = isBus,
        modifier = modifier
    )
}

@Composable
fun DepartureSheet(
    stationName: String,
    departures: List<Departure>,
    pastDepartures: List<Departure> = emptyList(),
    railLines: List<StationLine> = emptyList(),
    isLoading: Boolean = false,
    selectedLine: String? = null,
    onSelectLine: (String?) -> Unit = {},
    note: String? = null,
    loadTripStops: (Departure) -> List<TripStop> = { emptyList() },
    loadFullDayDepartures: (suspend (LocalDate, String?) -> List<Departure>)? = null,
    onNavigateToStation: (() -> Unit)? = null,
    onUpdateStationTimetable: (() -> Unit)? = null,
    isUpdatingStationTimetable: Boolean = false,
    stationUpdateMessage: String? = null,
    onDismiss: () -> Unit
) {
    // 分が変わった瞬間のみ状態更新し、全時間帯時刻表や詳細表示中の無駄な再コンポーズを抑止
    var now by remember { mutableStateOf(LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)) }
    var showPastDepartures by remember { mutableStateOf(false) }
    var activeTab by remember { mutableStateOf(TimetableViewTab.UPCOMING) }
    var selectedDayFilter by remember { mutableStateOf(TimetableDayFilter.TODAY) }
    var fullDayDeps by remember(stationName, selectedLine, selectedDayFilter) {
        mutableStateOf<List<Departure>?>(null)
    }
    var selectedFullDayDirection by remember(stationName, selectedLine) {
        mutableStateOf<String?>(null)
    }
    // タップされた出発(null のときは出発一覧を表示)
    var selected by remember { mutableStateOf<Departure?>(null) }

    LaunchedEffect(activeTab, selected == null) {
        if (activeTab == TimetableViewTab.UPCOMING && selected == null) {
            while (true) {
                val current = LocalDateTime.now().truncatedTo(ChronoUnit.MINUTES)
                if (current != now) now = current
                kotlinx.coroutines.delay(10_000L)
            }
        }
    }

    // 親画面の再コンポーズで lambda 参照が変わっても全時間帯クエリを再実行しない
    val latestLoadFullDay by rememberUpdatedState(loadFullDayDepartures)
    val latestLoadTripStops by rememberUpdatedState(loadTripStops)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val hasFullDayLoader = loadFullDayDepartures != null

    LaunchedEffect(activeTab, stationName, selectedLine, selectedDayFilter, hasFullDayLoader) {
        val loader = latestLoadFullDay
        if (activeTab == TimetableViewTab.FULL_DIAGRAM && loader != null) {
            val targetDate = selectedDayFilter.resolveTargetDate(now.toLocalDate())
            fullDayDeps = withContext(Dispatchers.IO) {
                runCatching { loader(targetDate, selectedLine) }.getOrDefault(emptyList())
            }
        }
    }

    val baseSurface = MaterialTheme.colorScheme.surface
    val onSurfaceVariantColor = MaterialTheme.colorScheme.onSurfaceVariant
    val isDark = remember(baseSurface) { baseSurface.luminance() < 0.5f }
    // Google Maps 2025/2026 ティール＆アクアパレット
    val gmTealPrimary = if (isDark) Color(0xFF4DD0E1) else Color(0xFF006B77)
    val gmOnTealPrimary = if (isDark) Color(0xFF00363D) else Color.White
    val gmAquaPillBg = if (isDark) Color(0xFF163B42) else Color(0xFFD4F1F6)
    val gmOnAquaPill = if (isDark) Color(0xFFA2E8F2) else Color(0xFF004F58)
    val chipSurface = baseSurface.copy(alpha = if (isDark) 0.80f else 0.88f)
    val closeBtnBg = if (isDark) Color(0xFF2B3139).copy(alpha = 0.86f) else Color(0xFFEDF0F2).copy(alpha = 0.90f)
    val hairlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.36f else 0.55f)

    // 1時間以内(0〜60分前)の便のみを重複なく確実に抽出（事前UIモデル＋単一AnnotatedString化でスクロール中の計算をゼロ化）
    val pastUiItems = remember(pastDepartures, departures, now, stationName, isDark, onSurfaceVariantColor) {
        val newlyDeparted = departures.filter { dep ->
            !dep.isBus && dep.time.truncatedTo(ChronoUnit.MINUTES).isBefore(now)
        }
        (pastDepartures + newlyDeparted)
            .filter { dep ->
                val diff = ChronoUnit.MINUTES.between(dep.time, now)
                diff in 0..60
            }
            .distinctBy { "${it.time}|${it.lineName}|${it.headsign}|${it.trainType}" }
            .sortedBy { it.time }
            .mapIndexed { idx, dep ->
                buildDepartureRowUi(
                    d = dep,
                    key = "past_${idx}_${dep.tripNo}_${dep.time}_${dep.lineName}",
                    stationName = stationName,
                    minutesDelta = ChronoUnit.MINUTES.between(dep.time, now).coerceAtLeast(0),
                    isPast = true,
                    isDark = isDark,
                    metaColor = onSurfaceVariantColor
                )
            }
    }

    val upcomingUiItems = remember(departures, now, stationName, isDark, onSurfaceVariantColor) {
        val raw = buildItems(departures, now)
        raw.mapIndexed { idx, item ->
            when (item) {
                is SheetItem.Header -> UpcomingListRow.DateDivider(
                    key = "hdr_${idx}_${item.label}",
                    label = item.label
                )
                is SheetItem.Entry -> {
                    val dep = item.departure
                    UpcomingListRow.DepartureEntry(
                        buildDepartureRowUi(
                            d = dep,
                            key = "dep_${idx}_${dep.tripNo}_${dep.time}_${dep.lineName}",
                            stationName = stationName,
                            minutesDelta = ChronoUnit.MINUTES.between(now, dep.time),
                            isPast = false,
                            isDark = isDark,
                            metaColor = onSurfaceVariantColor
                        )
                    )
                }
            }
        }
    }

    val onSelectDeparture = remember {
        { dep: Departure -> if (dep.tripNo != 0L) selected = dep }
    }

    val photoKey = remember(stationName, railLines, selectedLine, departures, selected) {
        TrainPhotoResolver.resolvePhotoKey(stationName, railLines, selectedLine, departures, selected)
    }

    // 選択中または代表路線のカラーを取得
    val targetLineColor = remember(selectedLine, railLines, departures, selected) {
        selected?.lineColor
            ?: railLines.find { it.name == selectedLine }?.color
            ?: departures.firstOrNull()?.lineColor
            ?: railLines.firstOrNull()?.color
    }

    // 路線カラーが存在する場合、ほんの少し路線カラーに寄せる（不透明サーフェスにして背面GLSurfaceViewとの毎フレーム合成を回避）
    val tintedSurface = if (photoKey != null && targetLineColor != null && targetLineColor != 0L) {
        val tintFactor = if (isDark) 0.06f else 0.08f
        lerp(baseSurface, Color(targetLineColor), tintFactor)
    } else {
        baseSurface
    }

    // =========================================================================
    // Google マップ準拠：同一 Activity ウィンドウ内・3段階（ハーフ ⇄ 全画面 ⇄ 閉じる）
    // graphicsLayer 同期トラッキング＋NestedScroll シート（別Dialogウィンドウを廃止し120Hz VSync完全同期）
    // =========================================================================
    val density = LocalDensity.current
    val fallbackHeightPx = with(density) { LocalConfiguration.current.screenHeightDp.dp.toPx() }
    val statusBarTopPx = WindowInsets.statusBars.getTop(density).toFloat()
    var containerHeightPx by remember { mutableFloatStateOf(fallbackHeightPx) }
    val sheetHeightPx = (containerHeightPx - statusBarTopPx).coerceAtLeast(1f)
    val sheetHeightDp = with(density) { sheetHeightPx.toDp() }
    val halfOffsetPx = sheetHeightPx * 0.42f

    // 同期 Float state（graphicsLayer 内のみで読み取るため、スワイプ中の再コンポーズ・再レイアウトは完全に 0 回）
    val sheetOffsetPx = remember { mutableFloatStateOf(sheetHeightPx) }
    val animScope = rememberCoroutineScope()
    var settleJob by remember { mutableStateOf<Job?>(null) }
    var isDismissing by remember { mutableStateOf(false) }

    val latestHalfOffset by rememberUpdatedState(halfOffsetPx)
    val latestSheetHeight by rememberUpdatedState(sheetHeightPx)
    val latestStatusBarTop by rememberUpdatedState(statusBarTopPx)

    val upcomingListState = remember(stationName, selectedLine) { LazyListState() }
    val diagramListState = remember(stationName, selectedDayFilter, selectedFullDayDirection) { LazyListState() }
    val stopsListState = remember(selected?.tripNo, selected?.time) { LazyListState() }
    val railLinesListState = remember(stationName) { LazyListState() }
    val activeListState = when {
        selected != null -> stopsListState
        activeTab == TimetableViewTab.FULL_DIAGRAM -> diagramListState
        else -> upcomingListState
    }
    val latestActiveListState by rememberUpdatedState(activeListState)
    val flingDecay = rememberSplineBasedDecay<Float>()
    val headerZonePx = with(density) { 82.dp.toPx() }

    // 初回表示時に下端からハーフ位置へ滑らかに立ち上げ
    LaunchedEffect(Unit) {
        sheetOffsetPx.floatValue = latestSheetHeight
        animate(
            initialValue = latestSheetHeight,
            targetValue = latestHalfOffset,
            animationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        ) { value, _ ->
            sheetOffsetPx.floatValue = value
        }
    }

    val animateSheetTo: (Float) -> Unit = remember {
        { targetPx ->
            if (!isDismissing) {
                settleJob?.cancel()
                val clamped = targetPx.coerceIn(0f, latestSheetHeight)
                settleJob = animScope.launch {
                    animate(
                        initialValue = sheetOffsetPx.floatValue,
                        targetValue = clamped,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    ) { value, _ ->
                        sheetOffsetPx.floatValue = value
                    }
                }
            }
        }
    }

    val animateDismiss: () -> Unit = remember {
        {
            if (!isDismissing) {
                isDismissing = true
                settleJob?.cancel()
                settleJob = animScope.launch {
                    animate(
                        initialValue = sheetOffsetPx.floatValue,
                        targetValue = latestSheetHeight,
                        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing)
                    ) { value, _ ->
                        sheetOffsetPx.floatValue = value
                    }
                    latestOnDismiss()
                }
            }
        }
    }

    val settleSheet: (Float) -> Unit = remember {
        { velocityY ->
            if (!isDismissing) {
                settleJob?.cancel()
                val target = resolveSheetSnapTarget(
                    currentOffsetPx = sheetOffsetPx.floatValue,
                    halfOffsetPx = latestHalfOffset,
                    sheetHeightPx = latestSheetHeight,
                    velocityYPxPerSec = velocityY
                )
                if (target == SheetSnapTarget.DISMISS) {
                    isDismissing = true
                    settleJob = animScope.launch {
                        animate(
                            initialValue = sheetOffsetPx.floatValue,
                            targetValue = latestSheetHeight,
                            initialVelocity = velocityY.coerceAtLeast(0f),
                            animationSpec = tween(durationMillis = 170, easing = FastOutSlowInEasing)
                        ) { value, _ ->
                            sheetOffsetPx.floatValue = value
                        }
                        latestOnDismiss()
                    }
                } else {
                    val targetPx = if (target == SheetSnapTarget.EXPANDED) 0f else latestHalfOffset
                    settleJob = animScope.launch {
                        animate(
                            initialValue = sheetOffsetPx.floatValue,
                            targetValue = targetPx,
                            initialVelocity = velocityY,
                            animationSpec = spring(
                                dampingRatio = Spring.DampingRatioNoBouncy,
                                stiffness = Spring.StiffnessMedium
                            )
                        ) { value, _ ->
                            sheetOffsetPx.floatValue = value
                        }
                    }
                }
            }
        }
    }

    // 戻る操作：便の詳細表示中は一覧へ戻り、一覧表示中はシートを滑らかに閉じる
    BackHandler(enabled = true) {
        if (selected != null) {
            selected = null
        } else {
            animateDismiss()
        }
    }

    // =========================================================================
    // 静止した外側 Box のスクリーン絶対座標（PointerEventPass.Initial）でシートドラッグを処理する。
    // 移動する Surface 内の nestedScroll / draggable と違い、graphicsLayer.translationY による
    // ローカル座標ズレ（1フレームおきに delta=0 になるガクツキ振動・VelocityTracker汚染）が数学的に 0 になる。
    // =========================================================================
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(30f)
            .onSizeChanged { size ->
                if (size.height > 0) {
                    val newH = size.height.toFloat()
                    if (kotlin.math.abs(newH - containerHeightPx) > 1f) {
                        containerHeightPx = newH
                    }
                }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val downSheetTopY = latestStatusBarTop + sheetOffsetPx.floatValue
                    // シートより上の地図エリア（スクリム）へのタッチはそのまま背面クリックへ通す
                    if (down.position.y < downSheetTopY || isDismissing) return@awaitEachGesture

                    val isHeaderTouch = down.position.y < downSheetTopY + headerZonePx
                    val touchSlop = viewConfiguration.touchSlop
                    val velocityTracker = VelocityTracker()
                    velocityTracker.addPosition(down.uptimeMillis, down.position)

                    var draggingSheet = false
                    var lockedHorizontal = false
                    var scrolledListDuringDrag = false
                    var lastY = down.position.y
                    val downX = down.position.x
                    val downY = down.position.y

                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (draggingSheet) {
                                change.consume()
                                val vy = velocityTracker.calculateVelocity().y
                                val curOffset = sheetOffsetPx.floatValue
                                if (curOffset > 0f) {
                                    settleSheet(vy)
                                } else if (scrolledListDuringDrag && vy < -250f) {
                                    // ハーフから一気に全画面まで振り抜いた場合、そのままリストへ自然な慣性スクロールを引き継ぐ
                                    val listState = latestActiveListState
                                    settleJob?.cancel()
                                    settleJob = animScope.launch {
                                        var prev = 0f
                                        listState.scroll {
                                            AnimationState(
                                                initialValue = 0f,
                                                initialVelocity = -vy
                                            ).animateDecay(flingDecay) {
                                                val delta = value - prev
                                                prev = value
                                                scrollBy(delta)
                                            }
                                        }
                                    }
                                }
                            }
                            break
                        }

                        val curX = change.position.x
                        val curY = change.position.y
                        val stepDy = curY - lastY
                        lastY = curY
                        velocityTracker.addPosition(change.uptimeMillis, change.position)

                        if (lockedHorizontal) continue

                        if (!draggingSheet) {
                            val totalDx = curX - downX
                            val totalDy = curY - downY
                            val absDx = kotlin.math.abs(totalDx)
                            val absDy = kotlin.math.abs(totalDy)
                            if (absDx > touchSlop && absDx > absDy * 1.15f) {
                                lockedHorizontal = true
                                continue
                            }
                            if (absDy > touchSlop) {
                                val curOffset = sheetOffsetPx.floatValue
                                val listSt = latestActiveListState
                                val isListAtTop = listSt.firstVisibleItemIndex == 0 && listSt.firstVisibleItemScrollOffset == 0
                                val shouldTakeSheet = isHeaderTouch || curOffset > 0.5f || (totalDy > 0f && isListAtTop)
                                if (shouldTakeSheet) {
                                    draggingSheet = true
                                    settleJob?.cancel()
                                    change.consume()
                                    val rawNext = curOffset + stepDy
                                    if (rawNext < 0f && !isHeaderTouch) {
                                        sheetOffsetPx.floatValue = 0f
                                        scrolledListDuringDrag = true
                                        listSt.dispatchRawDelta(-rawNext)
                                    } else {
                                        sheetOffsetPx.floatValue = rawNext.coerceIn(0f, latestSheetHeight)
                                    }
                                }
                            }
                        } else {
                            change.consume()
                            val curOffset = sheetOffsetPx.floatValue
                            if (isHeaderTouch) {
                                sheetOffsetPx.floatValue = (curOffset + stepDy).coerceIn(0f, latestSheetHeight)
                            } else if (curOffset > 0f) {
                                val rawNext = curOffset + stepDy
                                if (rawNext < 0f) {
                                    sheetOffsetPx.floatValue = 0f
                                    scrolledListDuringDrag = true
                                    latestActiveListState.dispatchRawDelta(-rawNext)
                                } else {
                                    sheetOffsetPx.floatValue = rawNext.coerceAtMost(latestSheetHeight)
                                }
                            } else {
                                // curOffset == 0f（全画面）
                                if (stepDy < 0f) {
                                    scrolledListDuringDrag = true
                                    latestActiveListState.dispatchRawDelta(-stepDy)
                                } else if (stepDy > 0f) {
                                    val listSt = latestActiveListState
                                    val isListAtTop = listSt.firstVisibleItemIndex == 0 && listSt.firstVisibleItemScrollOffset == 0
                                    if (isListAtTop) {
                                        sheetOffsetPx.floatValue = stepDy.coerceIn(0f, latestSheetHeight)
                                    } else {
                                        val consumedByList = listSt.dispatchRawDelta(-stepDy)
                                        val leftoverDown = stepDy + consumedByList
                                        if (leftoverDown > 0.5f) {
                                            sheetOffsetPx.floatValue = leftoverDown.coerceIn(0f, latestSheetHeight)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
    ) {
        // 背面スクリム：二層式（ハーフ表示）時は地図を100%クリアに見せ、全画面側へ引き上げた時のみ穏やかに暗転（Google Maps準拠）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val half = latestHalfOffset.coerceAtLeast(1f)
                    val overHalfProgress = ((half - sheetOffsetPx.floatValue) / half).coerceIn(0f, 1f)
                    alpha = overHalfProgress * 0.34f
                }
                .background(Color.Black)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = animateDismiss
                )
        )

        val headerTierBg = remember(baseSurface, isDark) {
            if (isDark) Color(0xFF1A1D21).copy(alpha = 0.94f) else baseSurface.copy(alpha = 0.96f)
        }
        val bodyScrimOverlay = remember(isDark) {
            if (isDark) Color(0xFF121518).copy(alpha = 0.34f) else Color.White.copy(alpha = 0.28f)
        }

        // フル高さで1回だけレイアウトし、graphicsLayer { translationY } のみで 120fps 移動する不透明シート
        Surface(
            shape = SheetTopRoundedShape,
            color = tintedSurface,
            contentColor = MaterialTheme.colorScheme.onSurface,
            border = BorderStroke(0.8.dp, hairlineColor),
            shadowElevation = 0.dp,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(sheetHeightDp)
                .graphicsLayer {
                    translationY = sheetOffsetPx.floatValue.coerceAtLeast(0f)
                }
        ) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                Box(modifier = Modifier.fillMaxSize()) {
                    // 背景の電車写真ウォーターマーク＋文字可読性を高める穏やかなオーバーレイ
                    TrainPhotoWatermark(
                        photoKey = photoKey,
                        modifier = Modifier.matchParentSize()
                    )
                    if (photoKey != null) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(bodyScrimOverlay)
                        )
                    }
                    if (photoKey != null && targetLineColor != null && targetLineColor != 0L) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(Color(targetLineColor).copy(alpha = 0.04f))
                        )
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        val detail = selected
                        if (detail == null) {
                            // ── 上層（固定ヘッダー層）：背景を整理して駅名・アクション・路線フィルタをクッキリ分離 ──
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(headerTierBg)
                            ) {
                                // Google Maps 風のミニマルな中央ドラッグバー
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp, bottom = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(38.dp)
                                            .height(4.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f))
                                    )
                                }

                                // 1. Google Maps 風 駅名ヘッダー（左にクリーンな駅名、右に丸型閉じるボタン）
                                val displayStationTitle = if (railLines.isNotEmpty() && !stationName.endsWith("駅")) {
                                    "${stationName}駅"
                                } else {
                                    stationName
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = displayStationTitle,
                                        fontSize = 25.sp,
                                        lineHeight = 31.sp,
                                        fontWeight = FontWeight.Normal,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        onClick = animateDismiss,
                                        shape = CircleShape,
                                        color = closeBtnBg,
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "閉じる",
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(21.dp)
                                            )
                                        }
                                    }
                                }

                            // 2. Google Maps 風 アクションピルバー（固定3件なので軽量な horizontalScroll Row を使用）
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(start = 20.dp, end = 20.dp, bottom = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (onNavigateToStation != null) {
                                    Surface(
                                        onClick = onNavigateToStation,
                                        shape = PillShape,
                                        color = gmTealPrimary,
                                        modifier = Modifier.height(40.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 18.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            DirectionsDiamondGlyph(
                                                tint = gmOnTealPrimary,
                                                cutoutColor = gmTealPrimary,
                                                size = 18.dp
                                            )
                                            Text(
                                                text = "経路",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = gmOnTealPrimary
                                            )
                                        }
                                    }
                                }
                                if (hasFullDayLoader) {
                                    val isFullDiagram = activeTab == TimetableViewTab.FULL_DIAGRAM
                                    Surface(
                                        onClick = {
                                            activeTab = if (isFullDiagram) {
                                                TimetableViewTab.UPCOMING
                                            } else {
                                                TimetableViewTab.FULL_DIAGRAM
                                            }
                                        },
                                        shape = PillShape,
                                        color = if (isFullDiagram) gmTealPrimary else gmAquaPillBg,
                                        modifier = Modifier.height(40.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            Icon(
                                                imageVector = if (isFullDiagram) AppIcons.Clock else AppIcons.Calendar,
                                                contentDescription = null,
                                                tint = if (isFullDiagram) gmOnTealPrimary else gmOnAquaPill,
                                                modifier = Modifier.size(17.dp)
                                            )
                                            Text(
                                                text = if (isFullDiagram) "直近の発車" else "時刻表",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = if (isFullDiagram) gmOnTealPrimary else gmOnAquaPill
                                            )
                                        }
                                    }
                                }
                                if (onUpdateStationTimetable != null) {
                                    Surface(
                                        onClick = { if (!isUpdatingStationTimetable) onUpdateStationTimetable() },
                                        shape = PillShape,
                                        color = gmAquaPillBg,
                                        modifier = Modifier.height(40.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 16.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                                        ) {
                                            if (isUpdatingStationTimetable) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(15.dp),
                                                    strokeWidth = 2.dp,
                                                    color = gmOnAquaPill
                                                )
                                            } else {
                                                Icon(
                                                    imageVector = Icons.Default.Refresh,
                                                    contentDescription = null,
                                                    tint = gmOnAquaPill,
                                                    modifier = Modifier.size(17.dp)
                                                )
                                            }
                                            Text(
                                                text = if (isUpdatingStationTimetable) "更新中…" else "ダイヤ更新",
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = gmOnAquaPill
                                            )
                                        }
                                    }
                                }
                            }

                            if (!stationUpdateMessage.isNullOrBlank()) {
                                Text(
                                    text = stationUpdateMessage,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = gmTealPrimary,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp)
                                )
                            }

                            // 3. 複数路線駅のみコンパクトな路線フィルターチップ行を表示（key・state付与で横スワイプ安定化）
                            if (railLines.size >= 2) {
                                LazyRow(
                                    state = railLinesListState,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = 8.dp),
                                    contentPadding = PaddingValues(horizontal = 20.dp),
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    item(key = "all_lines", contentType = "rail_line_chip") {
                                        val allSelected = selectedLine == null
                                        Surface(
                                            onClick = { onSelectLine(null) },
                                            shape = PillShape,
                                            color = if (allSelected) gmAquaPillBg else chipSurface,
                                            border = BorderStroke(
                                                width = if (allSelected) 1.dp else 0.8.dp,
                                                color = if (allSelected) gmTealPrimary else hairlineColor
                                            )
                                        ) {
                                            Text(
                                                text = "すべて",
                                                fontSize = 13.sp,
                                                fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                                                color = if (allSelected) gmOnAquaPill else MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.5.dp)
                                            )
                                        }
                                    }
                                    items(
                                        items = railLines,
                                        key = { line -> "line_${line.name}_${line.color}" },
                                        contentType = { "rail_line_chip" }
                                    ) { line ->
                                        val isSelected = selectedLine == line.name
                                        val lineColor = remember(line.color) { Color(line.color) }
                                        val onLineColor = remember(lineColor) {
                                            if (lineColor.luminance() > 0.55f) Color(0xFF1F1F1F) else Color.White
                                        }
                                        val chipLabel = remember(line.name) { formatShortLineChipName(line.name) }
                                        Surface(
                                            onClick = { onSelectLine(if (isSelected) null else line.name) },
                                            shape = PillShape,
                                            color = if (isSelected) lineColor else chipSurface,
                                            border = if (isSelected) null else BorderStroke(0.8.dp, hairlineColor)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.5.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                if (!isSelected) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(8.dp)
                                                            .clip(CircleShape)
                                                            .background(lineColor)
                                                    )
                                                }
                                                Text(
                                                    text = chipLabel,
                                                    color = if (isSelected) onLineColor else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                                    fontSize = 13.sp,
                                                    maxLines = 1
                                                )
                                                if (isSelected) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "選択解除",
                                                        tint = onLineColor,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = hairlineColor)
                            } // 上層（固定ヘッダー層）終了

                            if (activeTab == TimetableViewTab.FULL_DIAGRAM && hasFullDayLoader) {
                                OfflineFullDayTimetableView(
                                    stationName = stationName,
                                    allDayDepartures = fullDayDeps,
                                    selectedDayFilter = selectedDayFilter,
                                    onSelectDayFilter = { selectedDayFilter = it },
                                    selectedDirection = selectedFullDayDirection,
                                    onSelectDirection = { selectedFullDayDirection = it },
                                    currentHour = now.hour,
                                    isDark = isDark,
                                    diagramListState = diagramListState,
                                    onSelectDeparture = onSelectDeparture,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f)
                                )
                            } else {
                                if (isLoading && upcomingUiItems.isEmpty() && pastUiItems.isEmpty()) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f),
                                        contentAlignment = Alignment.TopCenter
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier
                                                .padding(top = 48.dp)
                                                .size(26.dp),
                                            strokeWidth = 2.5.dp,
                                            color = gmTealPrimary
                                        )
                                    }
                                } else if (upcomingUiItems.isEmpty() && pastUiItems.isEmpty()) {
                                    val targetLabel = if (railLines.isNotEmpty()) "駅" else "停留所・駅"
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                    ) {
                                        Text(
                                            text = "この${targetLabel}の出発情報がありません（時刻表データ未収録または有効期間外の可能性があります）",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 20.dp)
                                        )
                                    }
                                } else {
                                    LazyColumn(
                                        state = upcomingListState,
                                        contentPadding = PaddingValues(bottom = 28.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .weight(1f)
                                            .navigationBarsPadding()
                                    ) {
                                        // 前に出発した便(アコーディオン展開・折りたたみ)
                                        if (pastUiItems.isNotEmpty()) {
                                            item(key = "past_toggle", contentType = "past_toggle") {
                                                PastDeparturesToggleRow(
                                                    isExpanded = showPastDepartures,
                                                    count = pastUiItems.size,
                                                    onClick = { showPastDepartures = !showPastDepartures }
                                                )
                                                HorizontalDivider(color = hairlineColor)
                                            }
                                            if (showPastDepartures) {
                                                items(
                                                    items = pastUiItems,
                                                    key = { it.key },
                                                    contentType = { "past_departure" }
                                                ) { ui ->
                                                    PastDepartureRowContent(
                                                        ui = ui,
                                                        isDark = isDark,
                                                        onSelect = onSelectDeparture
                                                    )
                                                    HorizontalDivider(color = hairlineColor)
                                                }
                                            }
                                        }

                                        items(
                                            items = upcomingUiItems,
                                            key = { it.key },
                                            contentType = { it.contentType }
                                        ) { item ->
                                            when (item) {
                                                is UpcomingListRow.DateDivider -> DateHeader(item.label, isDark = isDark)
                                                is UpcomingListRow.DepartureEntry -> {
                                                    DepartureRowContent(
                                                        ui = item.ui,
                                                        isDark = isDark,
                                                        onSelect = onSelectDeparture
                                                    )
                                                    HorizontalDivider(color = hairlineColor)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            var tripStops by remember(detail.tripNo, detail.time) { mutableStateOf<List<TripStop>?>(null) }
                            LaunchedEffect(detail.tripNo, detail.time) {
                                tripStops = runCatching {
                                    withContext(Dispatchers.IO) {
                                        latestLoadTripStops(detail)
                                    }
                                }.getOrElse { emptyList() }
                            }
                            if (tripStops == null) {
                                // ローディング中も上層ヘッダーのドラッグバーを維持
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(headerTierBg)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 10.dp, bottom = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .width(38.dp)
                                                .height(4.dp)
                                                .clip(RoundedCornerShape(2.dp))
                                                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f))
                                        )
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                    contentAlignment = Alignment.TopCenter
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier
                                            .padding(top = 64.dp)
                                            .size(26.dp),
                                        strokeWidth = 2.5.dp,
                                        color = gmTealPrimary
                                    )
                                }
                            } else {
                                val siblingDepartures = remember(departures, detail) {
                                    val sameDir = departures
                                        .filter {
                                            it.tripNo != 0L &&
                                                it.lineName == detail.lineName &&
                                                it.headsign == detail.headsign
                                        }
                                        .distinctBy { "${it.time}|${it.tripNo}" }
                                        .sortedBy { it.time }
                                    val idx = sameDir.indexOfFirst { it.tripNo == detail.tripNo && it.time == detail.time }
                                    if (idx >= 0) {
                                        val startIdx = (idx - 1).coerceAtLeast(0)
                                        sameDir.subList(startIdx, (startIdx + 10).coerceAtMost(sameDir.size))
                                    } else {
                                        (listOf(detail) + sameDir.filter { !it.time.isBefore(detail.time) })
                                            .distinctBy { "${it.time}|${it.tripNo}" }
                                            .take(10)
                                    }
                                }
                                val isCurrentlyExpanded by remember {
                                    derivedStateOf { sheetOffsetPx.floatValue < latestHalfOffset * 0.5f }
                                }
                                TripDetailContent(
                                    departure = detail,
                                    stationName = stationName,
                                    stops = tripStops ?: emptyList(),
                                    now = now,
                                    siblingDepartures = siblingDepartures,
                                    headerTierBg = headerTierBg,
                                    closeBtnBg = closeBtnBg,
                                    gmAquaPillBg = gmAquaPillBg,
                                    gmOnAquaPill = gmOnAquaPill,
                                    isDark = isDark,
                                    isSheetExpanded = isCurrentlyExpanded,
                                    stopsListState = stopsListState,
                                    onSelectSibling = { dep -> selected = dep },
                                    onRequestTwoLayerHalf = { animateSheetTo(latestHalfOffset) },
                                    onRequestFullExpand = { animateSheetTo(0f) },
                                    onNavigateToStation = onNavigateToStation,
                                    onBack = { selected = null }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DateHeader(label: String, isDark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.42f else 0.55f)
            )
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(
            text = label,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

private fun cleanTrainType(type: String): String {
    val base = type.substringBefore("（").substringBefore("(").trim()
    return if (base.length > 8) base.take(7) + "…" else base
}

// 路線・種別・行先・現在駅から実車準拠の正確な編成両数を判別する
internal fun resolveEffectiveCarCount(d: Departure, stationName: String = ""): Int? {
    if (d.isBus) return null
    return PlatformAndCarResolver.resolveCarCount(
        lineName = d.lineName,
        trainType = d.trainType,
        isBus = d.isBus,
        stationName = stationName,
        headsign = d.headsign,
        operatorLabel = d.operatorLabel
    ) ?: d.carCount
}

// Google Maps 準拠のインライン種別表示（特急・中央特快・快速・ライナー等はティール文字、各停・普通はグレー文字）
@Composable
private fun TrainTypeText(
    trainType: String,
    isDark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    precomputedSpecial: Boolean? = null
) {
    val clean = if (precomputedSpecial != null) trainType else cleanTrainType(trainType)
    if (clean.isBlank()) return
    val isSpecial = precomputedSpecial ?: isSpecialTrainType(clean)
    val color = if (isSpecial) {
        if (isDark) Color(0xFF66D4E0) else Color(0xFF006B77)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = clean,
        fontSize = 12.5.sp,
        lineHeight = 16.sp,
        fontWeight = FontWeight.Normal,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

// 当駅始発の控えめなバッジ
@Composable
private fun OriginStationBadge(
    isDark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    modifier: Modifier = Modifier
) {
    Text(
        text = "始発",
        fontSize = 9.5.sp,
        lineHeight = 11.sp,
        fontWeight = FontWeight.Medium,
        color = if (isDark) Color(0xFFA2E8F2) else Color(0xFF006B77),
        maxLines = 1,
        modifier = modifier
            .background(
                if (isDark) Color(0xFF163B42) else Color(0xFFD4F1F6),
                OriginBadgeShape
            )
            .padding(horizontal = 4.5.dp, vertical = 1.dp)
    )
}

// Google Maps 準拠の1行目（事前解決済みUIモデルを使用するスクロール高速版）
@Composable
private fun LineTitleResolved(
    lineName: String,
    lineColor: Color,
    badgeTextColor: Color,
    lineCodeSpec: LineCodeBadgeSpec?,
    displayHeadsign: String,
    isBus: Boolean,
    isOrigin: Boolean,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        LineSymbolBadgeResolved(
            spec = lineCodeSpec,
            lineColor = lineColor,
            isBus = isBus,
            badgeSize = 23.dp
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = lineName,
            color = badgeTextColor,
            fontWeight = FontWeight.SemiBold,
            fontSize = 13.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .widthIn(max = 148.dp)
                .background(lineColor, LinePillShape)
                .padding(horizontal = 8.dp, vertical = 2.5.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = displayHeadsign,
            fontSize = 16.5.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (isOrigin) {
            Spacer(Modifier.width(6.dp))
            OriginStationBadge(isDark = isDark)
        }
    }
}

// Google Maps 準拠の1行目：「[路線記号 (KO)/[JC]/JR] [丸ピル路線名] ◯◯行き / ◯◯方面 [始発]」
@Composable
private fun LineTitle(
    d: Departure,
    stationName: String = "",
    isDark: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    modifier: Modifier = Modifier
) {
    val lineColor = remember(d.lineColor) { Color(d.lineColor) }
    val badgeTextColor = remember(lineColor) {
        if (lineColor.luminance() > 0.55f) Color(0xFF1F1F1F) else Color.White
    }
    val spec = remember(d.lineName, d.operatorLabel, d.isBus, stationName) {
        if (d.isBus) null else resolveLineCodeSpec(d.lineName, d.operatorLabel, stationName)
    }
    val displayHeadsign = remember(d.headsign, d.isBus, d.tripNo) {
        YamanoteHeadsignResolver.formatHeadsignForDisplay(
            headsign = d.headsign,
            isBus = d.isBus,
            hasTrip = d.tripNo != 0L
        )
    }
    LineTitleResolved(
        lineName = d.lineName,
        lineColor = lineColor,
        badgeTextColor = badgeTextColor,
        lineCodeSpec = spec,
        displayHeadsign = displayHeadsign,
        isBus = d.isBus,
        isOrigin = d.isOrigin,
        isDark = isDark,
        modifier = modifier
    )
}

@Composable
private fun PastDeparturesToggleRow(
    isExpanded: Boolean,
    count: Int = 0,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = if (isExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(21.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (isExpanded) {
                "前に出発した便を非表示"
            } else if (count > 0) {
                "前に出発した便 ($count)"
            } else {
                "前に出発した便"
            },
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Normal,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PastDepartureRowContent(
    ui: DepartureRowUi,
    isDark: Boolean,
    onSelect: ((Departure) -> Unit)?
) {
    val d = ui.departure
    val minutesAgo = ui.minutesDelta
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(0.62f)
            .then(
                if (onSelect != null && d.tripNo != 0L) {
                    Modifier.clickable { onSelect(d) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LineTitleResolved(
                lineName = d.lineName,
                lineColor = ui.lineColor,
                badgeTextColor = ui.badgeTextColor,
                lineCodeSpec = ui.lineCodeSpec,
                displayHeadsign = ui.displayHeadsign,
                isBus = d.isBus,
                isOrigin = d.isOrigin,
                isDark = isDark
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = ui.subInfoText,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(10.dp))
        Column(horizontalAlignment = Alignment.End) {
            if (minutesAgo <= 0) {
                Text(
                    text = "たった今",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = "$minutesAgo",
                        fontSize = 22.sp,
                        lineHeight = 25.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "分前",
                        fontSize = 12.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
fun PastDepartureRow(d: Departure, minutesAgo: Long, stationName: String = "", onClick: (() -> Unit)? = null) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
    val ui = remember(d, minutesAgo, stationName, isDark, metaColor) {
        buildDepartureRowUi(
            d = d,
            key = "${d.tripNo}_${d.time}",
            stationName = stationName,
            minutesDelta = minutesAgo,
            isPast = true,
            isDark = isDark,
            metaColor = metaColor
        )
    }
    PastDepartureRowContent(
        ui = ui,
        isDark = isDark,
        onSelect = if (onClick != null) ({ onClick() }) else null
    )
}

@Composable
private fun DepartureRowContent(
    ui: DepartureRowUi,
    isDark: Boolean,
    onSelect: ((Departure) -> Unit)?
) {
    val d = ui.departure
    val minutes = ui.minutesDelta
    // 1分繰り上げて表示（1分後なら「まもなく」、2分後なら「1 分後」、3分後なら「2 分後」）。
    // 「0分後」は絶対に表示しない。
    val remainingMinutes = minutes - 1L
    val within1Hour = minutes in Long.MIN_VALUE..59L
    val gmGreen = if (isDark) Color(0xFF81C995) else Color(0xFF188038)
    val gmRed = if (isDark) Color(0xFFF28B82) else Color(0xFFD93025)
    val timeColor = when {
        !d.isRealtime -> MaterialTheme.colorScheme.onSurface
        d.delayMinutes >= 1 -> gmRed
        else -> gmGreen
    }
    val subTimeColor = when {
        !d.isRealtime -> MaterialTheme.colorScheme.onSurfaceVariant
        d.delayMinutes >= 1 -> gmRed
        else -> gmGreen
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onSelect != null && d.tripNo != 0L) {
                    Modifier.clickable { onSelect(d) }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            LineTitleResolved(
                lineName = d.lineName,
                lineColor = ui.lineColor,
                badgeTextColor = ui.badgeTextColor,
                lineCodeSpec = ui.lineCodeSpec,
                displayHeadsign = ui.displayHeadsign,
                isBus = d.isBus,
                isOrigin = d.isOrigin,
                isDark = isDark
            )
            Spacer(Modifier.height(5.dp))
            Text(
                text = ui.subInfoText,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (d.isRealtime && ui.cleanVehicleStatus.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.5.dp)
                            .clip(CircleShape)
                            .background(if (d.delayMinutes >= 1) gmRed else gmGreen)
                    )
                    Text(
                        text = ui.cleanVehicleStatus,
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (!d.realtimeAlertText.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = null,
                        tint = gmRed,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = d.realtimeAlertText,
                        style = MaterialTheme.typography.labelSmall,
                        color = gmRed,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        // Google Maps 準拠の右端揃え時刻表示（見やすいGoogle Mapsサイズ感＆「今すぐ」統一）
        Column(horizontalAlignment = Alignment.End) {
            if (within1Hour) {
                if (remainingMinutes <= 0L) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (d.isRealtime) {
                            RealtimeSignalGlyph(color = timeColor, size = 12.dp)
                        }
                        Text(
                            text = "今すぐ",
                            fontSize = 16.5.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = timeColor,
                            maxLines = 1
                        )
                    }
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            if (d.isRealtime) {
                                RealtimeSignalGlyph(color = timeColor, size = 12.dp)
                            }
                            Text(
                                text = "$remainingMinutes",
                                fontSize = 24.sp,
                                lineHeight = 26.sp,
                                fontWeight = FontWeight.Medium,
                                color = timeColor
                            )
                        }
                        Text(
                            text = "分後",
                            fontSize = 12.5.sp,
                            lineHeight = 15.sp,
                            fontWeight = FontWeight.Medium,
                            color = subTimeColor
                        )
                    }
                }
            } else {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (d.isRealtime) {
                        RealtimeSignalGlyph(color = timeColor, size = 12.dp)
                    }
                    Text(
                        text = ui.expectedTimeText,
                        fontSize = 22.sp,
                        lineHeight = 26.sp,
                        fontWeight = FontWeight.Medium,
                        color = timeColor
                    )
                }
            }
        }
    }
}

@Composable
fun DepartureRow(d: Departure, minutes: Long, stationName: String = "", onClick: (() -> Unit)? = null) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val metaColor = MaterialTheme.colorScheme.onSurfaceVariant
    val ui = remember(d, minutes, stationName, isDark, metaColor) {
        buildDepartureRowUi(
            d = d,
            key = "${d.tripNo}_${d.time}",
            stationName = stationName,
            minutesDelta = minutes,
            isPast = false,
            isDark = isDark,
            metaColor = metaColor
        )
    }
    DepartureRowContent(
        ui = ui,
        isDark = isDark,
        onSelect = if (onClick != null) ({ onClick() }) else null
    )
}

// Google Maps 準拠の二層式便詳細ビュー（上層：固定ヘッダー＋時刻切替タブ / 中層：太めカプセル縦線タイムライン / 下層：固定アクションバー）
@Composable
private fun ColumnScope.TripDetailContent(
    departure: Departure,
    stationName: String,
    stops: List<TripStop>,
    now: LocalDateTime,
    siblingDepartures: List<Departure>,
    headerTierBg: Color,
    closeBtnBg: Color,
    gmAquaPillBg: Color,
    gmOnAquaPill: Color,
    isDark: Boolean,
    isSheetExpanded: Boolean,
    stopsListState: LazyListState,
    onSelectSibling: (Departure) -> Unit,
    onRequestTwoLayerHalf: () -> Unit,
    onRequestFullExpand: () -> Unit,
    onNavigateToStation: (() -> Unit)?,
    onBack: () -> Unit
) {
    var showPrevious by remember(departure.tripNo, departure.time) { mutableStateOf(false) }
    val boardIndex = remember(stops, departure.seq) {
        stops.indexOfFirst { it.seq == departure.seq }.coerceAtLeast(0)
    }
    val remainingStopCount = (stops.size - boardIndex).coerceAtLeast(0)

    // 停車駅数が少なく全画面だと下に大きな余白が出る場合（例: 6駅以下）、自動で Google Maps 風の二層式（地図＋ハーフシート）へ整える
    LaunchedEffect(departure.tripNo, departure.time, remainingStopCount) {
        if (remainingStopCount in 1..6 && !showPrevious) {
            onRequestTwoLayerHalf()
        }
    }
    val stopRowUis = remember(stops, showPrevious, boardIndex, departure, now) {
        val shown = if (showPrevious) stops else stops.drop(boardIndex)
        val firstStop = stops.firstOrNull()
        val lastStop = stops.lastOrNull()
        val vehicleSeq = stops.firstOrNull { it.isVehicleHere }?.seq
        shown.mapIndexed { idx, stop ->
            val schedText = stop.scheduledTime?.let { formatTime(it) }
            val dispText = formatTime(stop.time)
            val isTerminal = stop == lastStop && stops.size >= 2
            val isBefore = stop.seq < departure.seq
            val hasDeparted = isTripStopDeparted(stop, now, vehicleSeq)
            val displayStName = if (!departure.isBus && !stop.name.endsWith("駅")) "${stop.name}駅" else stop.name
            val resolvedPlatform = stop.platform.ifBlank {
                if (departure.isBus) "" else PlatformAndCarResolver.resolvePlatform(
                    stationName = stop.name,
                    lineName = departure.lineName,
                    headsign = departure.headsign,
                    rawPlatform = null,
                    isBus = false,
                    seq = stop.seq,
                    tripNo = departure.tripNo,
                    time = stop.time,
                    trainType = departure.trainType,
                    fromName = firstStop?.name.orEmpty(),
                    toName = lastStop?.name.orEmpty()
                )
            }
            val baseStatus = formatTripStopBaseStatus(
                stop = stop,
                now = now,
                vehicleSeq = vehicleSeq,
                isTerminal = isTerminal
            )
            val statusLine = if (resolvedPlatform.isNotBlank()) {
                "$baseStatus · $resolvedPlatform"
            } else {
                baseStatus
            }
            StopRowUi(
                key = "stop_${stop.seq}_${idx}_${stop.name}",
                stop = stop,
                displayStationName = displayStName,
                statusLine = statusLine,
                isBoarding = stop.seq == departure.seq,
                isBefore = isBefore,
                hasDeparted = hasDeparted,
                isOriginStop = stop == firstStop && (stop.seq != departure.seq || departure.isOrigin),
                isTerminal = isTerminal,
                isFirstShown = idx == 0,
                isLastShown = idx == shown.lastIndex,
                hasHiddenBefore = !showPrevious && boardIndex > 0,
                stopNumberBadge = resolveStopNumberBadge(departure, stop.name),
                schedText = schedText,
                dispText = dispText,
                showChangedTime = stop.isRealtime && schedText != null && stop.delayMinutes != 0 && schedText != dispText,
                cleanVehicleStatus = stripLeadingVehicleEmoji(stop.vehicleStatusLabel)
            )
        }
    }

    val lineColor = remember(departure.lineColor) { Color(departure.lineColor) }
    val badgeTextColor = remember(lineColor) {
        if (lineColor.luminance() > 0.55f) Color(0xFF1F1F1F) else Color.White
    }
    val lineCodeSpec = remember(departure.lineName, departure.operatorLabel, departure.isBus, stationName) {
        if (departure.isBus) null else resolveLineCodeSpec(departure.lineName, departure.operatorLabel, stationName)
    }
    val displayHeadsign = remember(departure.headsign, departure.isBus, departure.tripNo) {
        YamanoteHeadsignResolver.formatHeadsignForDisplay(
            headsign = departure.headsign,
            isBus = departure.isBus,
            hasTrip = departure.tripNo != 0L
        )
    }
    val gmTeal = if (isDark) Color(0xFF4DD0E1) else Color(0xFF006B77)
    val gmGreen = if (isDark) Color(0xFF81C995) else Color(0xFF188038)
    val gmRed = if (isDark) Color(0xFFF28B82) else Color(0xFFD93025)
    val hairlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.42f else 0.55f)

    // ── 上層（固定ヘッダー層）：背景を整理してヘッダー・時刻切替タブをタイムライン本体とクッキリ二層分離 ──
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(headerTierBg)
    ) {
        // 中央ドラッグバー
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 10.dp, bottom = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(38.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f))
            )
        }

        // 1. Google Maps 風 ゆったりヘッダー（左：[CB][御殿場線] 国府津行 / 右：丸型 × ボタンで一覧へ戻る）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LineSymbolBadgeResolved(
                    spec = lineCodeSpec,
                    lineColor = lineColor,
                    isBus = departure.isBus,
                    badgeSize = 28.dp
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = departure.lineName,
                    color = badgeTextColor,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = 156.dp)
                        .background(lineColor, LinePillShape)
                        .padding(horizontal = 10.dp, vertical = 3.5.dp)
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = displayHeadsign,
                    fontSize = 21.sp,
                    lineHeight = 26.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
            Spacer(Modifier.width(10.dp))
            Surface(
                onClick = onBack,
                shape = CircleShape,
                color = closeBtnBg,
                modifier = Modifier.size(40.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "発車一覧に戻る",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }

        // 2. 「松田駅 発 · 4両編成 · 普通」サブタイトル行
        val displayBoardStation = if (!departure.isBus && !stationName.endsWith("駅")) "${stationName}駅" else stationName
        val trainMeta = remember(departure, stationName) {
            buildList {
                if (departure.platform.isNotBlank()) add(departure.platform)
                val effectiveCars = resolveEffectiveCarCount(departure, stationName)
                if (effectiveCars != null && effectiveCars > 0 && !departure.isBus) add("${effectiveCars}両編成")
                if (departure.vehicleLabel.isNotBlank()) {
                    add(if (departure.isBus) "${departure.vehicleLabel}号車" else "列車 ${departure.vehicleLabel}")
                }
            }.joinToString(" · ")
        }
        val subText = if (trainMeta.isNotBlank()) "$displayBoardStation 発 · $trainMeta" else "$displayBoardStation 発"
        val cleanType = remember(departure.trainType) { cleanTrainType(departure.trainType) }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 2.dp, bottom = 10.dp)
        ) {
            Text(
                text = subText,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (cleanType.isNotBlank() && !departure.isBus) {
                Text(
                    text = " · ",
                    fontSize = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                TrainTypeText(trainType = cleanType, isDark = isDark)
            }
        }

        // 3. Google Maps 風 発車時刻切替タブバー（同一路線・同一行先の直近便を横並びタブでワンタップ切替）
        if (siblingDepartures.size >= 2) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 4.dp)
            ) {
                items(
                    items = siblingDepartures,
                    key = { "tab_${it.tripNo}_${it.time}" }
                ) { sib ->
                    val isSelectedTab = sib.tripNo == departure.tripNo && sib.time == departure.time
                    val tabTime = remember(sib.time) { formatTime(sib.time) }
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier
                            .widthIn(min = 96.dp)
                            .clickable { if (!isSelectedTab) onSelectSibling(sib) }
                    ) {
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .padding(horizontal = 16.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = tabTime,
                                fontSize = 15.5.sp,
                                fontWeight = if (isSelectedTab) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelectedTab) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(88.dp)
                                .height(3.dp)
                                .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                                .background(if (isSelectedTab) gmTeal else Color.Transparent)
                        )
                    }
                }
            }
        }

        // リアルタイム運行状況バナー（Google Maps スタイル）
        if (departure.isRealtime) {
            val effectiveDelayMin = stops.firstOrNull { it.seq == departure.seq }?.delayMinutes ?: departure.delayMinutes
            val isDelayed = effectiveDelayMin >= 1
            val hasAlert = !departure.realtimeAlertText.isNullOrBlank()
            val isWarning = isDelayed || hasAlert
            val badgeBg = if (isWarning) {
                if (isDark) Color(0xFF471B19) else Color(0xFFFCE8E6)
            } else {
                if (isDark) Color(0xFF143521) else Color(0xFFE6F4EA)
            }
            val badgeFg = if (isWarning) gmRed else gmGreen
            val statusHeadline = when {
                effectiveDelayMin >= 1 -> "リアルタイム運行情報 · 約${effectiveDelayMin}分遅れ"
                effectiveDelayMin <= -1 -> "リアルタイム運行情報 · 約${kotlin.math.abs(effectiveDelayMin)}分早発"
                hasAlert -> "リアルタイム運行情報 · 遅れ・運行情報あり"
                else -> "リアルタイム運行情報 · 定刻通り運行中"
            }
            val cleanStatus = remember(departure.realtimeVehicleStatus) {
                stripLeadingVehicleEmoji(departure.realtimeVehicleStatus)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp)
                    .background(badgeBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    RealtimeSignalGlyph(color = badgeFg, size = 13.dp)
                    Text(
                        text = statusHeadline,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        color = badgeFg
                    )
                }
                if (cleanStatus.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = cleanStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (!departure.realtimeAlertText.isNullOrBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = gmRed,
                            modifier = Modifier.size(13.dp)
                        )
                        Text(
                            text = departure.realtimeAlertText,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            color = gmRed
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = hairlineColor)
    } // 上層（固定ヘッダー層）終了

    if (stops.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Text(
                text = "この便の詳細情報がありません",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 24.dp)
            )
        }
    } else {
        LazyColumn(
            state = stopsListState,
            contentPadding = PaddingValues(bottom = 16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            // Google Maps 風「∨ 前の経由地を表示」行（展開時は全画面、折りたたみ時は少数駅なら二層式ハーフへ自動調整）
            if (boardIndex > 0) {
                item(key = "prev_stops_toggle", contentType = "prev_toggle") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                val nextShow = !showPrevious
                                showPrevious = nextShow
                                if (nextShow && stops.size > 6) {
                                    onRequestFullExpand()
                                } else if (!nextShow && remainingStopCount <= 6) {
                                    onRequestTwoLayerHalf()
                                }
                            }
                            .padding(horizontal = 20.dp, vertical = 15.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier.width(20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (showPrevious) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        Spacer(Modifier.width(18.dp))
                        Text(
                            text = if (showPrevious) "前の経由地を非表示" else "前の経由地を表示（${boardIndex}か所）",
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            items(
                items = stopRowUis,
                key = { it.key },
                contentType = { "stop_row" }
            ) { ui ->
                StopRow(
                    ui = ui,
                    isBus = departure.isBus,
                    isDark = isDark,
                    color = lineColor,
                    hairlineColor = hairlineColor
                )
            }

            // Google Maps 風の事業者フッター（下線＋中央揃え事業者名）
            if (departure.operatorLabel.isNotBlank()) {
                item(key = "operator_footer", contentType = "operator_footer") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        HorizontalDivider(
                            color = hairlineColor,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                        Text(
                            text = departure.operatorLabel,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = gmTeal,
                            modifier = Modifier.padding(vertical = 18.dp)
                        )
                    }
                }
            }
        }
    }

    // ── 下層（Google Maps 準拠 固定ボトムアクションバー）：画面下部に余白があっても締まった二層UIを維持 ──
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(headerTierBg)
            .navigationBarsPadding()
    ) {
        HorizontalDivider(color = hairlineColor)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = onBack,
                shape = PillShape,
                color = gmAquaPillBg,
                modifier = Modifier.height(38.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = null,
                        tint = gmOnAquaPill,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "発車一覧",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = gmOnAquaPill
                    )
                }
            }
            Surface(
                onClick = {
                    if (isSheetExpanded) onRequestTwoLayerHalf() else onRequestFullExpand()
                },
                shape = PillShape,
                color = gmAquaPillBg,
                modifier = Modifier.height(38.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 15.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = if (isSheetExpanded) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                        contentDescription = null,
                        tint = gmOnAquaPill,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = if (isSheetExpanded) "地図と並べる" else "全画面で見る",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = gmOnAquaPill
                    )
                }
            }
            if (onNavigateToStation != null) {
                Surface(
                    onClick = onNavigateToStation,
                    shape = PillShape,
                    color = gmAquaPillBg,
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 15.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DirectionsDiamondGlyph(
                            tint = gmOnAquaPill,
                            cutoutColor = gmAquaPillBg,
                            size = 16.dp
                        )
                        Text(
                            text = "経路",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = gmOnAquaPill
                        )
                    }
                }
            }
        }
    }
}

// Google Maps 準拠の経由地1行：太め16dpカプセル縦路線バー＋白ドット＋ゆとりある駅名・定刻/番線サブテキスト・大きめ時刻＋右寄せ区切り線
@Composable
private fun StopRow(
    ui: StopRowUi,
    isBus: Boolean,
    isDark: Boolean,
    color: Color,
    hairlineColor: Color
) {
    val stop = ui.stop
    val barColor = if (ui.isBefore) color.copy(alpha = 0.42f) else color
    val fadedTopColor = color.copy(alpha = 0.42f)
    val gmTeal = if (isDark) Color(0xFF4DD0E1) else Color(0xFF006B77)
    val gmGreen = if (isDark) Color(0xFF81C995) else Color(0xFF188038)
    val gmRed = if (isDark) Color(0xFFF28B82) else Color(0xFFD93025)
    val isProminentStop = ui.isBoarding || ui.isTerminal

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (stop.isVehicleHere) {
                    Modifier.background(color.copy(alpha = 0.12f))
                } else {
                    Modifier
                }
            )
            .drawBehind {
                // Google Maps 準拠の太め 16dp 路線バーを cx = 28.dp に1パス描画
                val cx = 28.dp.toPx()
                val cy = size.height / 2f
                val halfW = 8.dp.toPx()
                val barW = halfW * 2f

                // 上半分の路線バー
                if (ui.isFirstShown) {
                    if (ui.hasHiddenBefore) {
                        // 前の経由地が折りたたまれて存在する場合は半透明の接続バーを上から伸ばす（Google Maps再現）
                        drawRect(
                            color = fadedTopColor,
                            topLeft = Offset(cx - halfW, 0f),
                            size = Size(barW, cy)
                        )
                    } else {
                        // 始発駅の場合は上端を丸カプセルに
                        drawCircle(color = barColor, radius = halfW, center = Offset(cx, cy))
                    }
                } else {
                    drawRect(
                        color = barColor,
                        topLeft = Offset(cx - halfW, 0f),
                        size = Size(barW, cy)
                    )
                }

                // 下半分の路線バー
                if (ui.isLastShown) {
                    // 終着駅は下端を丸カプセルで綺麗に止める
                    drawCircle(color = barColor, radius = halfW, center = Offset(cx, cy))
                } else {
                    drawRect(
                        color = barColor,
                        topLeft = Offset(cx - halfW, cy),
                        size = Size(barW, size.height - cy)
                    )
                }

                // 路線バー中央の白ドット（乗車駅・終着駅は大ドット、途中駅は小ドット）
                if (!stop.isVehicleHere) {
                    val dotRadius = (if (isProminentStop) 5.5.dp else 3.5.dp).toPx()
                    val dotColor = if (isProminentStop) Color.White else Color.White.copy(alpha = 0.82f)
                    drawCircle(color = dotColor, radius = dotRadius, center = Offset(cx, cy))
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 78.dp)
                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (stop.isVehicleHere) {
                Box(
                    modifier = Modifier.width(16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .background(gmTeal, CircleShape)
                            .border(2.dp, Color.White, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (isBus) AppIcons.Bus else AppIcons.Train,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            } else {
                Spacer(Modifier.width(16.dp))
            }
            Spacer(Modifier.width(20.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = ui.displayStationName,
                        fontSize = 17.5.sp,
                        lineHeight = 23.sp,
                        fontWeight = if (isProminentStop || stop.isVehicleHere) FontWeight.Medium else FontWeight.Normal,
                        color = if (ui.isBefore) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    val badge = ui.stopNumberBadge
                    if (badge != null) {
                        Spacer(Modifier.width(8.dp))
                        StationNumberFullBadge(
                            prefix = badge.prefix,
                            digits = badge.digits,
                            lineColor = if (ui.isBefore) badge.color.copy(alpha = 0.50f) else badge.color,
                            isSquare = badge.isSquare,
                            size = 24.dp,
                            modifier = Modifier.alpha(if (ui.isBefore) 0.65f else 1f)
                        )
                    }
                    if (ui.isOriginStop) {
                        Spacer(Modifier.width(6.dp))
                        OriginStationBadge(isDark = isDark)
                    }
                    if (stop.isVehicleHere) {
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "現在位置",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = Color.White,
                            modifier = Modifier
                                .background(gmTeal, OriginBadgeShape)
                                .padding(horizontal = 6.dp, vertical = 1.5.dp)
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = ui.statusLine,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    color = when {
                        ui.hasDeparted && stop.isRealtime && stop.delayMinutes >= 1 -> gmRed.copy(alpha = 0.78f)
                        ui.hasDeparted -> MaterialTheme.colorScheme.onSurfaceVariant
                        stop.isRealtime && stop.delayMinutes >= 1 -> gmRed
                        stop.isRealtime -> gmGreen
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (ui.cleanVehicleStatus.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = ui.cleanVehicleStatus,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        color = gmTeal,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(horizontalAlignment = Alignment.End) {
                if (ui.showChangedTime && ui.schedText != null) {
                    Text(
                        text = ui.schedText,
                        fontSize = 12.sp,
                        style = MaterialTheme.typography.labelSmall.copy(textDecoration = TextDecoration.LineThrough),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = ui.dispText,
                        fontSize = if (isProminentStop) 22.sp else 15.5.sp,
                        lineHeight = if (isProminentStop) 26.sp else 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (stop.delayMinutes >= 1) gmRed else gmGreen
                    )
                } else {
                    Text(
                        text = ui.dispText,
                        fontSize = if (isProminentStop) 22.sp else 15.5.sp,
                        lineHeight = if (isProminentStop) 26.sp else 20.sp,
                        fontWeight = if (isProminentStop) FontWeight.Normal else FontWeight.Normal,
                        color = when {
                            stop.isRealtime -> gmGreen
                            ui.isBefore -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }
        // 駅間の区切り線（太め縦路線バーをまたがないよう左56dpから描画：Google Maps再現）
        if (!ui.isLastShown) {
            HorizontalDivider(
                color = hairlineColor,
                thickness = 0.7.dp,
                modifier = Modifier.padding(start = 56.dp, end = 20.dp)
            )
        }
    }
}

/**
 * 電波のない場所でも駅の掲出時刻表（時・分マトリクス）として始発〜終電の全列車を確認できるオフライン全時間帯時刻表ビュー。
 * 1時間=1巨大FlowRow構成を廃止し、固定列数の均一な小行へチャンク分割することで
 * ラッシュ時（1時間あたり50〜120本）でも 120Hz で滑らかなスワイプ挙動を実現する。
 */
@Composable
private fun OfflineFullDayTimetableView(
    stationName: String,
    allDayDepartures: List<Departure>?,
    selectedDayFilter: TimetableDayFilter,
    onSelectDayFilter: (TimetableDayFilter) -> Unit,
    selectedDirection: String?,
    onSelectDirection: (String?) -> Unit,
    currentHour: Int,
    isDark: Boolean,
    diagramListState: LazyListState,
    onSelectDeparture: (Departure) -> Unit,
    modifier: Modifier = Modifier
) {
    val gmTeal = if (isDark) Color(0xFF4DD0E1) else Color(0xFF006B77)
    val gmOnTeal = if (isDark) Color(0xFF00363D) else Color.White
    val gmAquaBg = if (isDark) Color(0xFF163B42) else Color(0xFFD4F1F6)
    val gmOnAqua = if (isDark) Color(0xFFA2E8F2) else Color(0xFF004F58)
    val chipSurface = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.80f else 0.88f)
    val hairlineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.36f else 0.55f)
    val specialCellBg = remember(gmAquaBg) { gmAquaBg.copy(alpha = 0.78f) }
    val specialCellBorder = remember(gmTeal) { gmTeal.copy(alpha = 0.55f) }
    val currentHourBg = remember(gmAquaBg) { gmAquaBg.copy(alpha = 0.40f) }

    Column(modifier = modifier) {
        // 1. Google Maps 風 ダイヤ曜日切り替えピル（今日 / 平日 / 土曜 / 日曜・休日）
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            for (dayFilter in TimetableDayFilter.entries) {
                val isSelected = selectedDayFilter == dayFilter
                Surface(
                    onClick = { onSelectDayFilter(dayFilter) },
                    shape = PillShape,
                    color = if (isSelected) gmAquaBg else chipSurface,
                    border = BorderStroke(
                        width = if (isSelected) 1.dp else 0.8.dp,
                        color = if (isSelected) gmTeal else hairlineColor
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 6.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dayFilter.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSelected) gmOnAqua else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        if (allDayDepartures == null) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(26.dp),
                    strokeWidth = 2.5.dp,
                    color = gmTeal
                )
            }
            return
        }

        if (allDayDepartures.isEmpty()) {
            Text(
                text = "指定されたダイヤ曜日の時刻表データがありません",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp)
            )
            return
        }

        // 2. 方面（主要行先・路線）フィルターチップ（key・state付与で横スワイプ安定化）
        val directionGroups = remember(allDayDepartures) {
            allDayDepartures
                .groupBy { YamanoteHeadsignResolver.formatDirectionFilterLabel(it.lineName, it.headsign) }
                .entries
                .sortedByDescending { it.value.size }
                .map { it.key to it.value.size }
        }
        val dirRowState = remember(stationName, selectedDayFilter) { LazyListState() }

        if (directionGroups.size >= 2) {
            LazyRow(
                state = dirRowState,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 6.dp),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "all_dirs", contentType = "dir_chip") {
                    val allSelected = selectedDirection == null
                    Surface(
                        onClick = { onSelectDirection(null) },
                        shape = PillShape,
                        color = if (allSelected) gmAquaBg else chipSurface,
                        border = BorderStroke(
                            width = if (allSelected) 1.dp else 0.8.dp,
                            color = if (allSelected) gmTeal else hairlineColor
                        )
                    ) {
                        Text(
                            text = "全方面 (${allDayDepartures.size})",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (allSelected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (allSelected) gmOnAqua else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
                items(
                    items = directionGroups,
                    key = { (dirKey, _) -> "dir_$dirKey" },
                    contentType = { "dir_chip" }
                ) { (dirKey, count) ->
                    val isSel = selectedDirection == dirKey
                    Surface(
                        onClick = { onSelectDirection(if (isSel) null else dirKey) },
                        shape = PillShape,
                        color = if (isSel) gmAquaBg else chipSurface,
                        border = BorderStroke(
                            width = if (isSel) 1.dp else 0.8.dp,
                            color = if (isSel) gmTeal else hairlineColor
                        )
                    ) {
                        Text(
                            text = "$dirKey ($count)",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (isSel) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (isSel) gmOnAqua else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        val filteredDeps = remember(allDayDepartures, selectedDirection) {
            if (selectedDirection == null) {
                allDayDepartures
            } else {
                allDayDepartures.filter { YamanoteHeadsignResolver.formatDirectionFilterLabel(it.lineName, it.headsign) == selectedDirection }
            }
        }

        // 画面幅から1行あたりの分セル列数を算出し、1時間分を軽量な固定列チャンクへ事前分割
        val screenWidthDp = LocalConfiguration.current.screenWidthDp
        val columnsPerRow = remember(screenWidthDp) {
            ((screenWidthDp - 92) / 56).coerceIn(4, 7)
        }
        val hourChunkRows = remember(filteredDeps, columnsPerRow) {
            buildFullDayHourChunkRows(filteredDeps, columnsPerRow)
        }

        Text(
            text = "分をタップすると全停車駅・着時刻を確認できます · 計${filteredDeps.size}便",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
        )

        Spacer(Modifier.height(4.dp))
        HorizontalDivider(color = hairlineColor)

        LazyColumn(
            state = diagramListState,
            contentPadding = PaddingValues(bottom = 28.dp),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .navigationBarsPadding()
        ) {
            items(
                items = hourChunkRows,
                key = { it.key },
                contentType = { "hour_chunk" }
            ) { row ->
                val isCurrentHourRow = (row.hourKey % 24) == currentHour
                val topPad = if (row.isFirstChunkOfHour) 8.dp else 3.dp
                val bottomPad = if (row.isLastChunkOfHour) 8.dp else 3.dp

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isCurrentHourRow) currentHourBg else Color.Transparent)
                        .padding(start = 20.dp, end = 20.dp, top = topPad, bottom = bottomPad),
                    verticalAlignment = Alignment.Top
                ) {
                    if (row.isFirstChunkOfHour) {
                        Box(
                            modifier = Modifier
                                .width(40.dp)
                                .background(
                                    if (isCurrentHourRow) gmTeal else chipSurface,
                                    HourBadgeShape
                                )
                                .then(
                                    if (!isCurrentHourRow) Modifier.border(0.8.dp, hairlineColor, HourBadgeShape)
                                    else Modifier
                                )
                                .padding(vertical = 5.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = row.displayHour,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isCurrentHourRow) gmOnTeal else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    } else {
                        Spacer(Modifier.width(40.dp))
                    }

                    Spacer(Modifier.width(12.dp))

                    // Material3 Surface の重いオーバーヘッドを排し、軽量 Box セルを固定列で均等配置
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        for (colIndex in 0 until columnsPerRow) {
                            val cell = row.cells.getOrNull(colIndex)
                            if (cell != null) {
                                val cellBg = if (cell.isSpecial) specialCellBg else chipSurface
                                val cellBorder = if (cell.isSpecial) specialCellBorder else hairlineColor
                                val cellMainText = if (cell.isSpecial) gmOnAqua else MaterialTheme.colorScheme.onSurface
                                val cellSubText = if (cell.isSpecial) gmOnAqua.copy(alpha = 0.9f) else MaterialTheme.colorScheme.onSurfaceVariant
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(MinuteCellShape)
                                        .background(cellBg)
                                        .border(0.8.dp, cellBorder, MinuteCellShape)
                                        .clickable { onSelectDeparture(cell.departure) }
                                        .padding(horizontal = 3.dp, vertical = 3.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (cell.isOrigin) {
                                            Box(
                                                modifier = Modifier
                                                    .padding(end = 2.dp)
                                                    .size(4.5.dp)
                                                    .clip(CircleShape)
                                                    .background(gmTeal)
                                            )
                                        }
                                        Text(
                                            text = cell.minuteText,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = cellMainText,
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = cell.subLabel,
                                        fontSize = 8.5.sp,
                                        color = cellSubText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Clip
                                    )
                                }
                            } else {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
                if (row.isLastChunkOfHour) {
                    HorizontalDivider(color = hairlineColor)
                }
            }
        }
    }
}
