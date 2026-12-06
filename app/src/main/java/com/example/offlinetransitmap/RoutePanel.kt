package com.example.offlinetransitmap

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset

private val WALK_GRAY = Color(0xFF9E9E9E)

@Composable
private fun CandidateTagBadge(text: String, bg: Color, fg: Color) {
    Surface(
        shape = RoundedCornerShape(5.dp),
        color = bg
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
            fontWeight = FontWeight.ExtraBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 4.5.dp, vertical = 0.5.dp)
        )
    }
}

// 縦の流れに並べるもの:停留所、乗車区間、徒歩区間
private sealed interface TlItem {
    data class Stop(
        val time: String,
        val name: String,
        val sub: String,
        val color: Color,
        val isTerminal: Boolean
    ) : TlItem

    data class Ride(val leg: RouteLeg, val nextTransitLineName: String? = null) : TlItem
    data class Walk(val text: String) : TlItem
}

/**
 * 乗車区間の降車・乗換に便利な推奨号車案内テキストを解決する（バス・徒歩は対象外）。
 */
internal fun buildRecommendedCarSummaryForLeg(
    leg: RouteLeg,
    nextTransitLineName: String?
): String? {
    if (leg.isWalk || isBusTransitLeg(leg) || leg.lineName == "自転車") return null
    val carCount = resolveRealisticCarCount(leg)
    val layout = resolveStationPlatformLayout(
        stationKanji = leg.toName,
        lineName = leg.lineName,
        totalCars = carCount,
        nextLegLineName = nextTransitLineName ?: ""
    )
    val hasNextTransfer = !nextTransitLineName.isNullOrBlank()
    val cars = if (hasNextTransfer && layout.transferRecommendedCars.isNotEmpty()) {
        layout.transferRecommendedCars
    } else if (layout.stairsEscalatorCars.isNotEmpty()) {
        layout.stairsEscalatorCars
    } else {
        emptyList()
    }
    if (cars.isEmpty()) return null
    val carsLabel = cars.distinct().sorted().take(3).joinToString("・") { "${it}号車" }
    val hint = if (hasNextTransfer) {
        layout.transferSummaryJp.ifBlank { "${nextTransitLineName}乗換" }
    } else {
        layout.exitSummaryJp.ifBlank { "階段・ES付近" }
    }
    val prefix = if (hasNextTransfer) "乗換推奨" else "降車推奨"
    val cleanHint = if (hint.length > 22) hint.take(21) + "…" else hint
    return "$prefix: $carsLabel（$cleanHint）"
}

/**
 * 乗車区間の途中停車駅リスト（乗車駅・降車駅を除いた途中停車駅＋到着予定時刻）を構築する。
 */
internal fun buildIntermediateStopRows(leg: RouteLeg): List<Pair<String, String>> {
    if (leg.intermediateStops.size <= 2) return emptyList()
    val dep = leg.depTime
    val arr = leg.arrTime
    val totalStops = leg.intermediateStops.size
    val totalMin = if (dep != null && arr != null) {
        Duration.between(dep, arr).toMinutes().coerceAtLeast(1L)
    } else {
        0L
    }
    val baseMin = leg.stopArrMinutes.firstOrNull() ?: 0
    val hasExactMins = leg.stopArrMinutes.size == totalStops && leg.stopArrMinutes.last() > baseMin
    val out = ArrayList<Pair<String, String>>(totalStops - 2)
    for (idx in 1 until (totalStops - 1)) {
        val stopName = leg.intermediateStops[idx].trim()
        if (stopName.isEmpty()) continue
        val timeText = when {
            dep != null && hasExactMins -> {
                val delta = (leg.stopArrMinutes[idx] - baseMin).coerceAtLeast(0).toLong()
                hm(dep.plusMinutes(delta))
            }
            dep != null && totalMin > 0L -> {
                val est = ((idx.toDouble() / (totalStops - 1).toDouble()) * totalMin).toLong().coerceAtLeast(1L)
                hm(dep.plusMinutes(est))
            }
            else -> ""
        }
        out.add(stopName to timeText)
    }
    return out
}

private fun buildTimeline(itin: Itinerary): List<TlItem> {
    val out = ArrayList<TlItem>()
    val last = itin.legs.size - 1
    for ((i, leg) in itin.legs.withIndex()) {
        if (leg.isWalk) {
            val isBike = leg.lineName == "自転車" || itin.routeKey.startsWith("bike_direct")
            val mode = if (isBike) TravelMode.BICYCLE else TravelMode.WALK
            val modeLabel = if (isBike) "自転車" else "徒歩"
            val legStartTime = when {
                i == 0 -> itin.departure
                else -> itin.legs.getOrNull(i - 1)?.arrTime
                    ?: itin.arrival.minusMinutes(leg.walkMinutes.toLong().coerceAtLeast(0L))
            }

            if (leg.path.size >= 3 && (itin.legs.size == 1 || leg.walkMeters >= 400)) {
                // Googleマップ風の交差点・県道番号・街道名ステップ一覧に展開
                val roadSteps = RoadTurnByTurnEngine.generateSteps(
                    path = leg.path,
                    mode = mode,
                    originName = leg.fromName,
                    destName = leg.toName
                )
                var accMinutes = 0L
                for ((sIdx, step) in roadSteps.withIndex()) {
                    val stepTime = legStartTime.plusMinutes(accMinutes)
                    val routeBadge = step.routeNumber?.let { num ->
                        if (step.isNationalHighway) "国道${num}号" else "都県道${num}号"
                    } ?: ""
                    val subLabel = when {
                        sIdx == 0 -> "出発 · ${ listOf(routeBadge, step.roadName).filter { it.isNotBlank() }.joinToString(" ") }"
                        step.maneuver == ManeuverType.ARRIVE -> "到着"
                        else -> "${step.turnVerb} · ${ listOf(routeBadge, step.roadDestinationLabel).filter { it.isNotBlank() }.joinToString(" ") }"
                    }
                    val dotColor = if (isBike) Color(0xFF00B0FF) else WALK_GRAY
                    out.add(
                        TlItem.Stop(
                            time = hm(stepTime),
                            name = if (sIdx == 0) leg.fromName else if (step.maneuver == ManeuverType.ARRIVE) leg.toName else step.headline,
                            sub = subLabel,
                            color = dotColor,
                            isTerminal = (sIdx == 0 || step.maneuver == ManeuverType.ARRIVE)
                        )
                    )
                    if (step.segmentDistanceMeters > 0 && step.maneuver != ManeuverType.ARRIVE) {
                        val distStr = if (step.segmentDistanceMeters >= 1000) {
                            String.format("%.1f km", step.segmentDistanceMeters / 1000.0)
                        } else {
                            "${step.segmentDistanceMeters} m"
                        }
                        val roadTitle = listOf(routeBadge, step.roadName).filter { it.isNotBlank() }.joinToString(" ")
                        out.add(
                            TlItem.Walk("$modeLabel: $roadTitle を $distStr (約${step.segmentDurationMinutes}分)")
                        )
                        accMinutes += step.segmentDurationMinutes.toLong()
                    }
                }
            } else {
                if (i == 0) out.add(TlItem.Stop(hm(itin.departure), leg.fromName, "出発", WALK_GRAY, true))
                out.add(TlItem.Walk("$modeLabel 約${formatDurationHoursMinutes(leg.walkMinutes.toLong())} (${leg.walkMeters}m)"))
                if (i == last) out.add(TlItem.Stop(hm(itin.arrival), leg.toName, "到着", WALK_GRAY, true))
            }
        } else {
            val color = Color(leg.lineColor)
            val dep = leg.depTime ?: itin.departure
            val arr = leg.arrTime ?: itin.arrival
            val prev = out.lastOrNull()
            if (i > 0 && prev is TlItem.Stop && prev.name == leg.fromName) {
                val sub = if (leg.platform.isBlank()) "乗換" else "乗換 · ${leg.platform}"
                out[out.lastIndex] = prev.copy(
                    time = "${prev.time} → ${hm(dep)}",
                    sub = sub,
                    color = color,
                    isTerminal = false
                )
            } else {
                out.add(TlItem.Stop(hm(dep), leg.fromName, leg.platform, color, i == 0))
            }
            val nextTransitLine = itin.legs
                .drop(i + 1)
                .firstOrNull { !it.isWalk && it.lineName != "自転車" }
                ?.lineName
            out.add(TlItem.Ride(leg, nextTransitLineName = nextTransitLine))
            out.add(TlItem.Stop(hm(arr), leg.toName, if (i == last) "到着" else "", color, i == last))
        }
    }
    return out
}

// 左に縦の線と丸、右に内容を並べる1行 (モダンなタイムライン)
@Composable
private fun TimelineRow(
    lineColor: Color,
    isWalk: Boolean = false,
    dotContent: (@Composable () -> Unit)? = null,
    content: @Composable RowScope.() -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Min)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .width(28.dp)
                .fillMaxHeight(),
            contentAlignment = Alignment.Center
        ) {
            if (isWalk) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(WALK_GRAY.copy(alpha = 0.5f))
                )
            } else {
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(2.5.dp))
                        .background(lineColor)
                )
            }
            dotContent?.invoke()
        }
        Spacer(Modifier.width(12.dp))
        content()
    }
}

// 画面下に出す、経路の詳細パネル (洗練されたデザイン & 運行なし時の案内対応)
@Composable
fun RouteDetailPanel(
    itin: Itinerary?,
    candidates: List<Itinerary>? = null,
    onSelectCandidate: ((Itinerary) -> Unit)? = null,
    originName: String = "出発地",
    destName: String = "目的地",
    viaNames: List<String> = emptyList(),
    targetTime: LocalDateTime = LocalDateTime.now(),
    timeType: TimeTargetType = TimeTargetType.DEPART,
    onTimeChanged: ((LocalDateTime, TimeTargetType) -> Unit)? = null,
    avoidPaidTrains: Boolean = false,
    onAvoidPaidTrainsChanged: ((Boolean) -> Unit)? = null,
    sortMode: SortMode = SortMode.FASTEST,
    onSortModeChanged: ((SortMode) -> Unit)? = null,
    onSearchTomorrowMorning: (() -> Unit)? = null,
    onSwapOriginDest: (() -> Unit)? = null,
    onAddVia: (() -> Unit)? = null,
    onRemoveVia: ((Int) -> Unit)? = null,
    onClickOrigin: (() -> Unit)? = null,
    onClickDest: (() -> Unit)? = null,
    onClickVia: ((Int) -> Unit)? = null,
    onBackToResults: () -> Unit = {},
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    isSearching: Boolean = false,
    navigating: Boolean = false,
    onStartNavigation: (() -> Unit)? = null,
    onStopNavigation: (() -> Unit)? = null
) {
    val screenHeightDp = LocalConfiguration.current.screenHeightDp.toFloat().coerceAtLeast(560f)
    val densityPxPerDp = LocalDensity.current.density
    val compactHeightDp = screenHeightDp * 0.42f
    val defaultHeightDp = screenHeightDp * 0.76f
    val expandedHeightDp = screenHeightDp * 0.92f

    var targetSheetHeightDp by remember(screenHeightDp) { mutableFloatStateOf(defaultHeightDp) }
    var isDraggingSheet by remember { mutableStateOf(false) }
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val animatedSheetHeight by animateDpAsState(
        targetValue = targetSheetHeightDp.dp,
        animationSpec = if (isDraggingSheet) tween(0) else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "route_detail_sheet_height"
    )
    val isExpandedSheet = targetSheetHeightDp >= (defaultHeightDp + expandedHeightDp) * 0.5f

    val timeline = remember(itin) { if (itin != null) buildTimeline(itin) else emptyList() }
    val listState = rememberLazyListState()
    val isHeaderScrolledAway by remember {
        derivedStateOf { listState.firstVisibleItemIndex >= 4 }
    }
    var showTimeDialog by remember { mutableStateOf(false) }
    var showDateDialog by remember { mutableStateOf(false) }
    var showTicketFare by remember { mutableStateOf(false) } // false = IC運賃, true = 切符運賃
    var expandedRideKeys by remember(itin) { mutableStateOf(emptySet<String>()) }
    val context = LocalContext.current
    var isRouteSavedOffline by remember(itin, originName, destName) {
        mutableStateOf(
            if (itin != null) OfflineRouteBookmarkRepository.isItinerarySaved(context, originName, destName, itin) else false
        )
    }

    // 日付ダイアログ
    if (showDateDialog) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = targetTime.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDateDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { ms ->
                            val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                            val newDateTime = LocalDateTime.of(d, targetTime.toLocalTime())
                            onTimeChanged?.invoke(newDateTime, timeType)
                        }
                        showDateDialog = false
                    }
                ) {
                    Text("決定")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDateDialog = false }) {
                    Text("キャンセル")
                }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    // 時刻ダイアログ
    if (showTimeDialog) {
        RouteTimePickerDialog(
            initialTime = targetTime,
            initialType = timeType,
            onConfirm = { newTime, newType ->
                onTimeChanged?.invoke(newTime, newType)
                showTimeDialog = false
            },
            onDismiss = { showTimeDialog = false }
        )
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        colors = androidx.compose.material3.CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest
        ),
        elevation = androidx.compose.material3.CardDefaults.cardElevation(defaultElevation = 10.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = if (itin != null) {
                Modifier
                    .fillMaxWidth()
                    .height(animatedSheetHeight)
            } else {
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = animatedSheetHeight)
            }
        ) {
            // 最上部固定バー: ドラッグで3段階高さ切替（42% ⇄ 76% ⇄ 92%）＆ 拡大/閉じるボタン
            // タイムラインへスクロール時は左側に時刻サマリー、右側に「ナビ開始」をコンパクト表示
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { handleCoords = it }
                    .pointerInput(compactHeightDp, defaultHeightDp, expandedHeightDp) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var lastWindowY = handleCoords?.localToWindow(down.position)?.y ?: down.position.y
                            var totalMovePx = 0f
                            var dragging = false
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    if (dragging) {
                                        isDraggingSheet = false
                                        val h = targetSheetHeightDp
                                        targetSheetHeightDp = when {
                                            h >= (defaultHeightDp + expandedHeightDp) * 0.5f -> expandedHeightDp
                                            h <= (compactHeightDp + defaultHeightDp) * 0.5f -> compactHeightDp
                                            else -> defaultHeightDp
                                        }
                                    }
                                    break
                                }
                                val curWindowY = handleCoords?.localToWindow(change.position)?.y ?: change.position.y
                                val dyPx = curWindowY - lastWindowY
                                lastWindowY = curWindowY
                                totalMovePx += abs(dyPx)
                                if (!dragging && totalMovePx > 12f) {
                                    dragging = true
                                    isDraggingSheet = true
                                }
                                if (dragging && dyPx != 0f) {
                                    change.consume()
                                    targetSheetHeightDp = (targetSheetHeightDp - dyPx / densityPxPerDp)
                                        .coerceIn(compactHeightDp, expandedHeightDp)
                                }
                            }
                        }
                    }
                    .padding(top = 8.dp, start = 16.dp, end = 14.dp, bottom = 6.dp)
            ) {
                // スクロール時のコンパクト時刻サマリー（左端）
                androidx.compose.animation.AnimatedVisibility(
                    visible = isHeaderScrolledAway && itin != null,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(120)),
                    modifier = Modifier.align(Alignment.CenterStart)
                ) {
                    if (itin != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "${hm(itin.departure)}→${hm(itin.arrival)}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val quickFare = itin.fare ?: itin.knownFare.takeIf { it > 0 }
                            if (quickFare != null) {
                                Text(
                                    text = "${quickFare}円",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }

                // 中央ドラッグハンドル（タップでも標準 ⇄ 全画面切替）
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            targetSheetHeightDp = if (isExpandedSheet) defaultHeightDp else expandedHeightDp
                        }
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (!(isHeaderScrolledAway && itin != null)) {
                        Box(
                            modifier = Modifier
                                .size(width = 40.dp, height = 4.dp)
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.outlineVariant)
                        )
                    }
                }

                // 右端: スクロール時のクイックナビ開始 ＋ 拡大/縮小ボタン ＋ 閉じるボタン
                Row(
                    modifier = Modifier.align(Alignment.CenterEnd),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    androidx.compose.animation.AnimatedVisibility(
                        visible = isHeaderScrolledAway && itin != null && (onStartNavigation != null || onStopNavigation != null),
                        enter = fadeIn(tween(150)),
                        exit = fadeOut(tween(120))
                    ) {
                        if (navigating) {
                            OutlinedButton(
                                onClick = { onStopNavigation?.invoke() },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("終了", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        } else if (onStartNavigation != null) {
                            Button(
                                onClick = onStartNavigation,
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("ナビ開始", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    Surface(
                        onClick = {
                            targetSheetHeightDp = if (isExpandedSheet) defaultHeightDp else expandedHeightDp
                        },
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isExpandedSheet) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                                contentDescription = if (isExpandedSheet) "縮小" else "拡大",
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Surface(
                        onClick = onClose,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(30.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "閉じる",
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 再検索中プログレスバー
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
            ) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = isSearching,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.5.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                    )
                }
            }

            // 検索条件・候補タブ・サマリー・経路タイムラインをすべて1本の LazyColumn へ統合し、
            // 下へスクロールすると画面全体を使って快適にルート詳細を確認できるようにする
            LazyColumn(
                state = listState,
                modifier = if (itin != null) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                } else {
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                }
            ) {
                // 1. 出発地・経由地・目的地 コネクタボックス（コンパクト余白）
                item(key = "route_od_box", contentType = "od_box") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 3.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            // 左側: コネクタ表示 (🟢 ─ 🟡 ─ 🔴)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp, end = 9.dp)
                            ) {
                                Box(modifier = Modifier.size(9.dp).background(Color(0xFF2E7D32), CircleShape))
                                Box(modifier = Modifier.width(2.dp).height(18.dp).background(MaterialTheme.colorScheme.outlineVariant))
                                if (viaNames.isNotEmpty()) {
                                    viaNames.forEach { _ ->
                                        Box(modifier = Modifier.size(7.dp).background(Color(0xFFF57C00), CircleShape))
                                        Box(modifier = Modifier.width(2.dp).height(18.dp).background(MaterialTheme.colorScheme.outlineVariant))
                                    }
                                }
                                Box(modifier = Modifier.size(9.dp).background(Color(0xFFD32F2F), CircleShape))
                            }

                            // 中央: 出発・経由・目的地 テキスト
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                // 出発地
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = onClickOrigin != null) { onClickOrigin?.invoke() }
                                ) {
                                    Text(
                                        text = "発: ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = originName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (onClickOrigin != null) {
                                        Text(
                                            text = "変更",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                // 経由地
                                viaNames.forEachIndexed { index, viaName ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(enabled = onClickVia != null) { onClickVia?.invoke(index) }
                                    ) {
                                        Text(
                                            text = "経由${if (viaNames.size > 1) "${index + 1}" else ""}: ",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = viaName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (onRemoveVia != null) {
                                            IconButton(
                                                onClick = { onRemoveVia(index) },
                                                modifier = Modifier.size(22.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "経由地を削除",
                                                    modifier = Modifier.size(14.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }

                                // 目的地
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(enabled = onClickDest != null) { onClickDest?.invoke() }
                                ) {
                                    Text(
                                        text = "着: ",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = destName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    if (onClickDest != null) {
                                        Text(
                                            text = "変更",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }

                                // 経由地追加リンク
                                if (onAddVia != null && viaNames.size < 2) {
                                    Text(
                                        text = "＋ 経由地を追加",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.clickable { onAddVia() }
                                    )
                                }
                            }

                            // 右側: 出発・目的地スワップボタン
                            if (onSwapOriginDest != null) {
                                Spacer(Modifier.width(8.dp))
                                FilledTonalIconButton(
                                    onClick = onSwapOriginDest,
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Text(
                                        text = "⇅",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }

                // 2. 出発日・時刻設定バー
                item(key = "route_time_bar", contentType = "time_bar") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 3.dp)
                            .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val curDate = targetTime.toLocalDate()
                        val dow = "月火水木金土日"[curDate.dayOfWeek.value - 1]
                        val dateLabel = "${curDate.monthValue}/${curDate.dayOfMonth}($dow)"
                        Surface(
                            onClick = { showDateDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "📅", style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = dateLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "▼",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        val typeLabel = if (timeType == TimeTargetType.DEPART) "出発" else "到着"
                        val timeLabel = "${hm(targetTime)} $typeLabel"
                        Surface(
                            onClick = { showTimeDialog = true },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = "🕒", style = MaterialTheme.typography.bodySmall)
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = timeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "▼",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                onTimeChanged?.invoke(LocalDateTime.now(), TimeTargetType.DEPART)
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp)
                        ) {
                            Text("現在", style = MaterialTheme.typography.labelSmall)
                        }

                        if (onAvoidPaidTrainsChanged != null) {
                            val paidBg = if (avoidPaidTrains) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f)
                            }
                            val paidBorder = if (avoidPaidTrains) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            }
                            Surface(
                                onClick = { onAvoidPaidTrainsChanged(!avoidPaidTrains) },
                                shape = RoundedCornerShape(14.dp),
                                color = paidBg,
                                border = BorderStroke(1.dp, paidBorder)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (avoidPaidTrains) "🚃 有料特急を使わない" else "🚄 有料特急を使う",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = if (avoidPaidTrains) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }

                // 再検索中案内バナー
                if (isSearching) {
                    item(key = "route_searching_banner", contentType = "banner") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 3.dp),
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(15.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "経路を再検索しています…",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                            }
                        }
                    }
                }

                if (itin != null) {
                    // 終電後の翌朝始発案内カード
                    if (itin.isNextDayFirstTrain) {
                        item(key = "route_next_day", contentType = "next_day") {
                            val depDate = itin.departure.toLocalDate()
                            val dayOfWeekStr = arrayOf("月", "火", "水", "木", "金", "土", "日")[depDate.dayOfWeek.value - 1]
                            val dateText = "${depDate.monthValue}/${depDate.dayOfMonth}($dayOfWeekStr)"
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 3.dp),
                                shape = RoundedCornerShape(12.dp),
                                color = Color(0xFFFFF3E0),
                                border = BorderStroke(1.dp, Color(0xFFFFB74D))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 7.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    VectorIconTile(
                                        icon = AppIcons.Clock,
                                        accent = Color(0xFFD97706),
                                        size = 30.dp,
                                        iconSize = 16.dp
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "終電後のため、翌朝の始発ルートを表示しています",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = Color(0xFFE65100)
                                        )
                                        Text(
                                            text = "始発: $dateText ${hm(itin.departure)}発の最も早い便",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFFBF360C)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // 優先条件切替バー（早い / 安い / 乗換少）
                    val hasTransitCandidates = candidates != null && candidates.any { c -> c.legs.any { !it.isWalk } }
                    if (hasTransitCandidates && onSortModeChanged != null) {
                        item(key = "route_sort_bar", contentType = "sort_bar") {
                            Surface(
                                shape = RoundedCornerShape(11.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 3.dp)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    for (mode in SortMode.entries) {
                                        val selected = sortMode == mode
                                        val pillBg by animateColorAsState(
                                            targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
                                            animationSpec = tween(150),
                                            label = "sort_pill_bg"
                                        )
                                        val pillFg by animateColorAsState(
                                            targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            animationSpec = tween(150),
                                            label = "sort_pill_fg"
                                        )
                                        Surface(
                                            onClick = { if (!selected) onSortModeChanged(mode) },
                                            shape = RoundedCornerShape(8.dp),
                                            color = pillBg,
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(30.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = when (mode) {
                                                        SortMode.FASTEST -> "早い順"
                                                        SortMode.CHEAPEST -> "安い順"
                                                        SortMode.FEWEST_TRANSFERS -> "乗換少"
                                                    },
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = pillFg,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // 候補ルートタブ
                    if (candidates != null && candidates.size > 1 && onSelectCandidate != null) {
                        item(key = "route_candidates", contentType = "candidates") {
                            val candidateBadges = remember(candidates) { RouteSearcher.computeCandidateBadges(candidates) }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .alpha(if (isSearching) 0.55f else 1.0f)
                                    .padding(horizontal = 16.dp, vertical = 3.dp)
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                candidates.forEachIndexed { index, candidate ->
                                    val isSelected = candidate === itin || (candidate.departure == itin.departure && candidate.arrival == itin.arrival && candidate.routeKey == itin.routeKey)
                                    val durMin = java.time.temporal.ChronoUnit.MINUTES.between(candidate.departure, candidate.arrival)
                                    val badges = candidateBadges.getOrElse(index) { CandidateBadges() }
                                    val isBikeCand = candidate.routeKey.startsWith("bike_direct")
                                    val tabBg by animateColorAsState(
                                        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                                        animationSpec = tween(160, easing = FastOutSlowInEasing),
                                        label = "route_cand_bg"
                                    )
                                    Surface(
                                        onClick = { onSelectCandidate(candidate) },
                                        shape = RoundedCornerShape(14.dp),
                                        color = tabBg,
                                        shadowElevation = if (isSelected) 3.dp else 0.dp,
                                        border = if (isSelected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                                            verticalArrangement = Arrangement.spacedBy(1.dp)
                                        ) {
                                            val rideLines = candidate.legs
                                                .filter { !it.isWalk && it.lineName.isNotBlank() }
                                                .map { it.lineName }
                                                .distinct()
                                            val tabTitle = when {
                                                isBikeCand -> candidate.legs.firstOrNull()?.trainType.orEmpty().ifBlank { "自転車" }
                                                rideLines.isNotEmpty() -> rideLines.take(2).joinToString("→")
                                                else -> "ルート${index + 1}"
                                            }
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                if (isBikeCand) {
                                                    Icon(
                                                        imageVector = AppIcons.Bicycle,
                                                        contentDescription = null,
                                                        tint = if (isSelected) Color.White else MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                                Text(
                                                    text = if (tabTitle.length > 13) tabTitle.take(12) + "…" else tabTitle,
                                                    style = MaterialTheme.typography.labelLarge,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = if (isSelected) Color.White else MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1
                                                )
                                                if (badges.isFastest) {
                                                    CandidateTagBadge(text = "早", bg = if (isSelected) Color.White else Color(0xFF1A73E8), fg = if (isSelected) Color(0xFF1A73E8) else Color.White)
                                                }
                                                if (badges.isCheapest) {
                                                    CandidateTagBadge(text = "安", bg = if (isSelected) Color.White else Color(0xFF059669), fg = if (isSelected) Color(0xFF059669) else Color.White)
                                                }
                                                if (badges.isFewestTransfers && !badges.isFastest) {
                                                    CandidateTagBadge(text = "楽", bg = if (isSelected) Color.White else Color(0xFF7C3AED), fg = if (isSelected) Color(0xFF7C3AED) else Color.White)
                                                }
                                            }
                                            Text(
                                                text = "${hm(candidate.departure)}→${hm(candidate.arrival)} (${formatDurationHoursMinutes(durMin)})",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (isSelected) Color.White.copy(alpha = 0.92f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1
                                            )
                                            if (!isBikeCand) {
                                                val rawFare = candidate.fare ?: candidate.knownFare.takeIf { it > 0 }
                                                val fareStr = rawFare?.let { ic ->
                                                    val disp = if (showTicketFare) ((ic + 9) / 10) * 10 else ic
                                                    "${disp}円"
                                                }
                                                val transferStr = if (candidate.transfers == 0) "乗換なし" else "乗換${candidate.transfers}回"
                                                val metaLine = listOfNotNull(fareStr, transferStr).joinToString(" · ")
                                                Text(
                                                    text = metaLine,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isSelected) Color.White.copy(alpha = 0.85f) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // サマリーヘッダー (コバルト→ティールのブランドグラデーション・スリム化)
                    item(key = "route_summary_card", contentType = "summary") {
                        val durMin = Duration.between(itin.departure, itin.arrival).toMinutes()
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.Transparent,
                            shadowElevation = 4.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(brandGradient())
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Text(
                                            text = hm(itin.departure),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                        Text(
                                            text = " → ",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White.copy(alpha = 0.8f)
                                        )
                                        Text(
                                            text = hm(itin.arrival),
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = Color.White
                                        )
                                    }

                                    if (onStartNavigation != null || onStopNavigation != null) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                onClick = {
                                                    isRouteSavedOffline = OfflineRouteBookmarkRepository.toggleSaveItinerary(
                                                        context = context,
                                                        originName = originName,
                                                        destName = destName,
                                                        itin = itin
                                                    )
                                                },
                                                shape = RoundedCornerShape(10.dp),
                                                color = if (isRouteSavedOffline) Color.White else Color.White.copy(alpha = 0.16f),
                                                border = BorderStroke(
                                                    0.8.dp,
                                                    Color.White.copy(alpha = if (isRouteSavedOffline) 1f else 0.45f)
                                                ),
                                                modifier = Modifier.height(32.dp)
                                            ) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = if (isRouteSavedOffline) AppIcons.Bookmark else AppIcons.BookmarkOutline,
                                                        contentDescription = null,
                                                        tint = if (isRouteSavedOffline) Color(0xFF1B4F9C) else Color.White,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                    Text(
                                                        text = if (isRouteSavedOffline) "保存済" else "保存",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = if (isRouteSavedOffline) Color(0xFF1B4F9C) else Color.White
                                                    )
                                                }
                                            }

                                            if (navigating) {
                                                OutlinedButton(
                                                    onClick = { onStopNavigation?.invoke() },
                                                    border = BorderStroke(1.dp, Color.White),
                                                    colors = androidx.compose.material3.ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                                    modifier = Modifier.height(32.dp)
                                                ) {
                                                    Text("案内終了", style = MaterialTheme.typography.labelMedium)
                                                }
                                            } else if (onStartNavigation != null) {
                                                Button(
                                                    onClick = onStartNavigation,
                                                    colors = androidx.compose.material3.ButtonDefaults.buttonColors(
                                                        containerColor = Color.White,
                                                        contentColor = Color(0xFF1B4F9C)
                                                    ),
                                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp),
                                                    modifier = Modifier.height(32.dp)
                                                ) {
                                                    Text("ナビ開始", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(6.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = Color.White.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = "約${formatDurationHoursMinutes(durMin)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                    Surface(
                                        shape = RoundedCornerShape(9.dp),
                                        color = Color.White.copy(alpha = 0.18f)
                                    ) {
                                        Text(
                                            text = if (itin.transfers == 0) "乗換なし" else "乗換 ${itin.transfers}回",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                        )
                                    }
                                    val rtLegs = itin.legs.filter { it.isRealtime }
                                    if (rtLegs.isNotEmpty()) {
                                        val maxDelay = rtLegs.maxOf { it.delayMinutes }
                                        val isDelayed = maxDelay >= 1
                                        val rtBg = if (isDelayed) Color(0xFFFCE8E6) else Color(0xFFE6F4EA)
                                        val rtFg = if (isDelayed) Color(0xFFD93025) else Color(0xFF188038)
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = rtBg
                                        ) {
                                            Text(
                                                text = if (isDelayed) "遅れ +${maxDelay}分" else "定刻運行",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = rtFg,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    if (itin.fare != null || itin.knownFare > 0) {
                                        val ic = itin.fare ?: itin.knownFare
                                        val ticket = ((ic + 9) / 10) * 10
                                        val displayFare = if (showTicketFare) ticket else ic
                                        val fareTypeLabel = if (showTicketFare) "切符" else "IC"
                                        Surface(
                                            onClick = { showTicketFare = !showTicketFare },
                                            shape = RoundedCornerShape(6.dp),
                                            color = Color.White,
                                            border = null
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "$fareTypeLabel ",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Black,
                                                    color = Color(0xFF1B4F9C)
                                                )
                                                Text(
                                                    text = "${displayFare}円",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    color = Color(0xFF1B4F9C)
                                                )
                                            }
                                        }
                                    }
                                }

                                val bikeNote = itin.legs.firstOrNull { it.lineName == "自転車" }?.fareNote
                                if (!bikeNote.isNullOrBlank()) {
                                    Spacer(Modifier.height(5.dp))
                                    Text(
                                        text = bikeNote,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.92f)
                                    )
                                }

                                // 「◀ 1本前」「1本後 ▶」ワンタップスライドバー
                                if (onTimeChanged != null && itin.legs.any { !it.isWalk }) {
                                    Spacer(Modifier.height(7.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            onClick = {
                                                if (!isSearching) {
                                                    val prevArrLimit = itin.arrival.minusMinutes(1)
                                                    onTimeChanged(prevArrLimit, TimeTargetType.ARRIVE)
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = Color.White.copy(alpha = 0.95f),
                                            border = null,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "◀ 1本前",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }

                                        Surface(
                                            onClick = {
                                                if (!isSearching) {
                                                    val firstWalkMin = itin.legs.firstOrNull()?.takeIf { it.isWalk }?.walkMinutes ?: 0
                                                    val firstRideDep = itin.legs.firstOrNull { !it.isWalk }?.depTime ?: itin.departure
                                                    val nextBase = firstRideDep.plusMinutes(1).minusMinutes(firstWalkMin.toLong())
                                                    onTimeChanged(nextBase, TimeTargetType.DEPART)
                                                }
                                            },
                                            shape = RoundedCornerShape(12.dp),
                                            color = Color.White.copy(alpha = 0.95f),
                                            border = null,
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Row(
                                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = "1本後 ▶",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // タイムライン一覧（画面全体を活かしてスムーズにスクロール閲覧）
                    items(
                        count = timeline.size,
                        key = { idx ->
                            when (val it = timeline[idx]) {
                                is TlItem.Stop -> "stop_${idx}_${it.name}_${it.time}"
                                is TlItem.Ride -> "ride_${idx}_${it.leg.lineName}_${it.leg.fromName}"
                                is TlItem.Walk -> "walk_${idx}_${it.text.hashCode()}"
                            }
                        },
                        contentType = { idx ->
                            when (timeline[idx]) {
                                is TlItem.Stop -> "stop"
                                is TlItem.Ride -> "ride"
                                is TlItem.Walk -> "walk"
                            }
                        }
                    ) { idx ->
                        val item = timeline[idx]
                        Box(modifier = Modifier.alpha(if (isSearching) 0.55f else 1.0f)) {
                        when (item) {
                            is TlItem.Stop -> TimelineRow(
                                lineColor = item.color,
                                dotContent = {
                                    if (item.isTerminal) {
                                        Box(
                                            modifier = Modifier
                                                .size(18.dp)
                                                .background(MaterialTheme.colorScheme.surface, CircleShape)
                                                .border(3.dp, item.color, CircleShape),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Box(
                                                modifier = Modifier
                                                    .size(6.dp)
                                                    .background(item.color, CircleShape)
                                            )
                                        }
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(14.dp)
                                                .background(item.color, CircleShape)
                                                .border(2.dp, MaterialTheme.colorScheme.surface, CircleShape)
                                        )
                                    }
                                }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(
                                                text = item.name,
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (item.sub.isNotBlank()) {
                                                Spacer(Modifier.width(8.dp))
                                                Surface(
                                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                                    shape = RoundedCornerShape(4.dp)
                                                ) {
                                                    Text(
                                                        text = item.sub,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                    Surface(
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                        shape = RoundedCornerShape(6.dp)
                                    ) {
                                        Text(
                                            text = item.time,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                }
                            }

                            is TlItem.Ride -> {
                                val leg = item.leg
                                val minutes = if (leg.depTime != null && leg.arrTime != null) {
                                    Duration.between(leg.depTime, leg.arrTime).toMinutes()
                                } else {
                                    0L
                                }
                                TimelineRow(lineColor = Color(leg.lineColor)) {
                                    Surface(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(vertical = 4.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                        ) {
                                            val isBus = isBusTransitLeg(leg) || leg.operatorLabel.contains("西東京") || leg.operatorLabel.contains("バス") || leg.trainType.contains("バス") || leg.lineName.contains("バス")
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                Text(if (isBus) "🚌" else "🚆", fontSize = 16.sp)
                                                Spacer(Modifier.width(6.dp))
                                                LineBadge(leg.lineName, leg.lineColor)
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = (if (leg.trainType.isBlank()) "" else "${leg.trainType} ") +
                                                        YamanoteHeadsignResolver.formatHeadsignForDisplay(leg.headsign),
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            if (leg.isRealtime) {
                                                Spacer(Modifier.height(4.dp))
                                                val isDelayed = leg.delayMinutes >= 1
                                                val rtColor = if (isDelayed) Color(0xFFD93025) else Color(0xFF188038)
                                                val rtText = if (isDelayed) {
                                                    val schedStr = leg.scheduledDepTime?.let { hm(it) } ?: ""
                                                    val expStr = leg.depTime?.let { hm(it) } ?: ""
                                                    if (schedStr.isNotBlank() && expStr.isNotBlank()) {
                                                        "約${leg.delayMinutes}分遅れ（定刻 ${schedStr}発 → ${expStr}発予定）"
                                                    } else {
                                                        "約${leg.delayMinutes}分遅れ"
                                                    }
                                                } else {
                                                    "定刻通り運行中"
                                                }
                                                Text(
                                                    text = rtText,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = rtColor
                                                )
                                                if (leg.realtimeStatusText.isNotBlank()) {
                                                    Text(
                                                        text = leg.realtimeStatusText,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Spacer(Modifier.height(4.dp))
                                            val fareText = leg.fare?.let {
                                                val note = if (!leg.fareNote.isNullOrBlank()) " (${leg.fareNote})" else ""
                                                "${it}円$note"
                                            } ?: "運賃不明"
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(
                                                    text = "約${formatDurationHoursMinutes(minutes)}",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = "·",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Text(
                                                    text = fareText,
                                                    style = MaterialTheme.typography.labelMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (leg.intermediateStops.size >= 2) {
                                                    val stopCountLabel = if (isBus) "${leg.intermediateStops.size - 1}停" else "${leg.intermediateStops.size - 1}駅"
                                                    Text(
                                                        text = "· $stopCountLabel",
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }

                                            // 乗換・降車に便利な推奨号車表示（電車区間のみ）
                                            val recommendedCarText = remember(leg, item.nextTransitLineName) {
                                                buildRecommendedCarSummaryForLeg(leg, item.nextTransitLineName)
                                            }
                                            if (recommendedCarText != null) {
                                                Spacer(Modifier.height(5.dp))
                                                Surface(
                                                    shape = RoundedCornerShape(6.dp),
                                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                                    border = BorderStroke(0.7.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f))
                                                ) {
                                                    Text(
                                                        text = "🚃 $recommendedCarText",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                    )
                                                }
                                            }

                                            // 途中停車駅リストのワンタップ展開（電車・バス両対応）
                                            val midStops = remember(leg) { buildIntermediateStopRows(leg) }
                                            if (midStops.isNotEmpty()) {
                                                val rideKey = "${idx}_${leg.lineName}_${leg.fromName}_${leg.toName}"
                                                val isExpandedStops = rideKey in expandedRideKeys
                                                Spacer(Modifier.height(6.dp))
                                                Surface(
                                                    onClick = {
                                                        expandedRideKeys = if (isExpandedStops) {
                                                            expandedRideKeys - rideKey
                                                        } else {
                                                            expandedRideKeys + rideKey
                                                        }
                                                    },
                                                    shape = RoundedCornerShape(7.dp),
                                                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.72f),
                                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f))
                                                ) {
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(horizontal = 9.dp, vertical = 5.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.SpaceBetween
                                                    ) {
                                                        Text(
                                                            text = if (isExpandedStops) {
                                                                "途中停車を閉じる"
                                                            } else {
                                                                if (isBus) "途中 ${midStops.size}停留所を表示" else "途中 ${midStops.size}駅を表示"
                                                            },
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold,
                                                            color = MaterialTheme.colorScheme.primary
                                                        )
                                                        Icon(
                                                            imageVector = if (isExpandedStops) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    }
                                                }

                                                AnimatedVisibility(
                                                    visible = isExpandedStops,
                                                    enter = expandVertically(tween(180)) + fadeIn(tween(140)),
                                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                                                ) {
                                                    Column(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(top = 6.dp, start = 4.dp, end = 2.dp),
                                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                                    ) {
                                                        val dotCol = Color(leg.lineColor)
                                                        midStops.forEach { (stName, stTime) ->
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                horizontalArrangement = Arrangement.SpaceBetween
                                                            ) {
                                                                Row(
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                                                    modifier = Modifier.weight(1f)
                                                                ) {
                                                                    Box(
                                                                        modifier = Modifier
                                                                            .size(6.dp)
                                                                            .background(dotCol.copy(alpha = 0.85f), CircleShape)
                                                                    )
                                                                    Text(
                                                                        text = stName,
                                                                        style = MaterialTheme.typography.bodySmall,
                                                                        color = MaterialTheme.colorScheme.onSurface,
                                                                        maxLines = 1,
                                                                        overflow = TextOverflow.Ellipsis
                                                                    )
                                                                }
                                                                if (stTime.isNotBlank()) {
                                                                    Text(
                                                                        text = stTime,
                                                                        style = MaterialTheme.typography.labelSmall,
                                                                        fontWeight = FontWeight.Medium,
                                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
                            }

                            is TlItem.Walk -> TimelineRow(lineColor = WALK_GRAY.copy(alpha = 0.6f), isWalk = true) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                        }
                    }
                    item(key = "route_bottom_spacer") { Spacer(Modifier.height(24.dp)) }
                } else {
                    item(key = "route_empty_or_searching") {
                        if (isSearching) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(32.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    strokeWidth = 3.dp
                                )
                                Text(
                                    text = "経路を検索しています…",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 28.dp, horizontal = 24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Text(
                                    text = "指定された日時に運行便がありません",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "終電後などの時間帯です。\n日時を変更するか、翌朝の便で再検索してください。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center
                                )
                                if (onSearchTomorrowMorning != null) {
                                    Button(
                                        onClick = onSearchTomorrowMorning,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.padding(top = 4.dp)
                                    ) {
                                        Text("翌朝 06:00 で再検索", fontWeight = FontWeight.Bold)
                                    }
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
fun StationSelectDialog(
    title: String,
    onSearch: (String) -> List<StationEntry>,
    currentLocationStation: StationEntry? = null,
    allowCurrentLocationOption: Boolean = false,
    onSelectCurrentLocation: (() -> Unit)? = null,
    onSelectStation: (StationEntry) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var favList by remember { mutableStateOf(FavoriteRepository.getFavorites(context)) }

    val results = remember(query) {
        if (query.isBlank()) emptyList() else onSearch(query)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text("駅名を入力 (ひらがな可)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "クリア")
                            }
                        }
                    }
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                    if (query.isBlank()) {
                        // 1. 「📍 現在地」オプション
                        if (allowCurrentLocationOption && onSelectCurrentLocation != null) {
                            item {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSelectCurrentLocation() }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    color = Color.Transparent
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("📍", style = MaterialTheme.typography.bodyMedium)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "現在地から出発",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            if (currentLocationStation != null) {
                                                Text(
                                                    text = "最寄り駅: ${currentLocationStation.name}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 2. 現在地最寄り駅
                        if (currentLocationStation != null) {
                            item {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { onSelectStation(currentLocationStation) }
                                        .padding(vertical = 8.dp, horizontal = 4.dp),
                                    color = Color.Transparent
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("🚉", style = MaterialTheme.typography.bodyMedium)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "現在地最寄り: ${currentLocationStation.name}",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (currentLocationStation.kana.isNotBlank()) {
                                                Text(
                                                    text = currentLocationStation.kana,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 3. ★ピン留め（お気に入り）登録済みの駅・スポット一覧
                        if (favList.isNotEmpty()) {
                            item {
                                Text(
                                    text = "★ ピン留め（お気に入り）",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp, start = 4.dp)
                                )
                            }
                            items(favList) { fav ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable {
                                            onSelectStation(
                                                StationEntry(
                                                    id = fav.stationId ?: "FAV_${fav.name}",
                                                    name = fav.name,
                                                    kana = "",
                                                    lat = fav.lat,
                                                    lon = fav.lon,
                                                    group = fav.stationId ?: fav.name
                                                )
                                            )
                                        }
                                        .padding(vertical = 6.dp, horizontal = 4.dp),
                                    color = Color.Transparent
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("⭐", style = MaterialTheme.typography.bodyMedium)
                                        Spacer(Modifier.width(8.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = fav.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold
                                            )
                                            if (fav.category.isNotBlank()) {
                                                Text(
                                                    text = fav.category,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = {
                                                FavoriteRepository.removeFavorite(context, fav.name)
                                                favList = FavoriteRepository.getFavorites(context)
                                            },
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Close,
                                                contentDescription = "ピン留め解除",
                                                modifier = Modifier.size(15.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        } else if (currentLocationStation == null && !allowCurrentLocationOption) {
                            item {
                                Text(
                                    text = "駅名を入力して検索してください",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(8.dp)
                                )
                            }
                        }
                    } else if (results.isEmpty()) {
                        item {
                            Text(
                                text = "「$query」に一致する駅が見つかりませんでした",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                    } else {
                        items(results) { st ->
                            val cleanStName = st.name.removeSuffix("駅").trim()
                            val isFav = favList.any { it.name.removeSuffix("駅").trim() == cleanStName }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { onSelectStation(st) }
                                    .padding(vertical = 6.dp, horizontal = 4.dp),
                                color = Color.Transparent
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("🚉", style = MaterialTheme.typography.bodyMedium)
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = st.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold
                                        )
                                        if (st.kana.isNotBlank()) {
                                            Text(
                                                text = st.kana,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            FavoriteRepository.toggleFavorite(
                                                context = context,
                                                PlaceFavoriteItem(
                                                    name = st.name,
                                                    lat = st.lat,
                                                    lon = st.lon,
                                                    stationId = st.id,
                                                    category = "駅・鉄道駅"
                                                )
                                            )
                                            favList = FavoriteRepository.getFavorites(context)
                                        },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                        modifier = Modifier.height(28.dp)
                                    ) {
                                        Text(
                                            text = if (isFav) "★ ピン留め中" else "☆ ピン留め",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("キャンセル") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RouteTimePickerDialog(
    initialTime: LocalDateTime,
    initialType: TimeTargetType,
    onConfirm: (LocalDateTime, TimeTargetType) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedType by remember { mutableStateOf(initialType) }
    val timeState = rememberTimePickerState(
        initialHour = initialTime.hour,
        initialMinute = initialTime.minute,
        is24Hour = true
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "日時の設定",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 出発 / 到着 切り替え
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    FilterChip(
                        selected = selectedType == TimeTargetType.DEPART,
                        onClick = { selectedType = TimeTargetType.DEPART },
                        label = { Text("出発時刻指定") },
                        modifier = Modifier.padding(end = 8.dp)
                    )
                    FilterChip(
                        selected = selectedType == TimeTargetType.ARRIVE,
                        onClick = { selectedType = TimeTargetType.ARRIVE },
                        label = { Text("到着時刻指定") }
                    )
                }

                // Material3 TimePicker
                TimePicker(state = timeState)
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val newTime = LocalDateTime.of(
                        initialTime.toLocalDate(),
                        LocalTime.of(timeState.hour, timeState.minute)
                    )
                    onConfirm(newTime, selectedType)
                }
            ) {
                Text("決定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("キャンセル")
            }
        }
    )
}

// ============================================================================
// ★ お気に入り・ピン留め管理 (駅・施設・よく使う出発地を SharedPreferences に永続化)
// ============================================================================

data class PlaceFavoriteItem(
    val name: String,
    val lat: Double,
    val lon: Double,
    val stationId: String? = null,
    val category: String = "駅・鉄道駅"
)

object FavoriteRepository {
    private const val PREF_NAME = "offline_transit_favorites"
    private const val KEY_ITEMS = "fav_places_v1"

    fun getFavorites(context: Context): List<PlaceFavoriteItem> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_ITEMS, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size >= 3) {
                val name = parts[0]
                val lat = parts[1].toDoubleOrNull() ?: return@mapNotNull null
                val lon = parts[2].toDoubleOrNull() ?: return@mapNotNull null
                val stId = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
                val cat = parts.getOrNull(4)?.takeIf { it.isNotBlank() } ?: "駅・スポット"
                PlaceFavoriteItem(name, lat, lon, stId, cat)
            } else null
        }
    }

    private fun saveFavorites(context: Context, list: List<PlaceFavoriteItem>) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val serialized = list.joinToString("\n") { item ->
            val cleanName = item.name.replace(Regex("[\t\r\n]+"), " ").trim()
            val cleanCat = item.category.replace(Regex("[\t\r\n]+"), " ").trim()
            "$cleanName\t${item.lat}\t${item.lon}\t${item.stationId ?: ""}\t$cleanCat"
        }
        sp.edit().putString(KEY_ITEMS, serialized).apply()
    }

    fun isFavorite(context: Context, name: String): Boolean {
        val clean = name.removeSuffix("駅").trim()
        return getFavorites(context).any { it.name.removeSuffix("駅").trim() == clean }
    }

    fun toggleFavorite(context: Context, item: PlaceFavoriteItem): Boolean {
        val current = getFavorites(context).toMutableList()
        val cleanTarget = item.name.removeSuffix("駅").trim()
        val existingIdx = current.indexOfFirst { it.name.removeSuffix("駅").trim() == cleanTarget }
        return if (existingIdx >= 0) {
            current.removeAt(existingIdx)
            saveFavorites(context, current)
            false
        } else {
            current.add(0, item)
            saveFavorites(context, current.take(25))
            true
        }
    }

    fun removeFavorite(context: Context, name: String) {
        val current = getFavorites(context).toMutableList()
        val cleanTarget = name.removeSuffix("駅").trim()
        current.removeAll { it.name.removeSuffix("駅").trim() == cleanTarget }
        saveFavorites(context, current)
    }
}

// ============================================================================
// 出発地（どこからナビするか）選択 ＆ ★ピン留め対応 目的地ボトムシート
// ============================================================================

@Composable
fun DestinationWithOriginCard(
    point: Pair<Double, Double>,
    title: String,
    categoryLabel: String?,
    iconEmoji: String,
    originWaypoint: RouteWaypoint?,
    onSelectOriginClick: () -> Unit,
    onResetOriginToCurrentLocation: () -> Unit,
    onQuickSelectFavoriteOrigin: (PlaceFavoriteItem) -> Unit,
    currentLocationDistanceMeters: Int?,
    currentLocationDurationMinutes: Int?,
    currentLocationBicycleDurationMinutes: Int?,
    currentLocationTransitDurationMinutes: Int?,
    selectedTravelMode: TravelMode,
    onTravelModeChange: (TravelMode) -> Unit,
    nearestStation: StationEntry?,
    nearestDistanceMeters: Int?,
    isSearching: Boolean,
    targetTime: LocalDateTime,
    timeType: TimeTargetType,
    onTimeChanged: (LocalDateTime, TimeTargetType) -> Unit,
    avoidPaidTrains: Boolean,
    onAvoidPaidTrainsChanged: (Boolean) -> Unit,
    onStartNavigation: () -> Unit,
    onViewRoute: () -> Unit,
    onClose: () -> Unit,
    onOpenTimetable: (() -> Unit)? = null,
    nearbyPlaces: List<PlaceSearchResult> = emptyList(),
    onSelectNearbyPlace: ((PlaceSearchResult) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var isFav by remember(title, point) {
        mutableStateOf(FavoriteRepository.isFavorite(context, title))
    }
    var favorites by remember(isFav) {
        mutableStateOf(FavoriteRepository.getFavorites(context))
    }

    var showDateDialog by remember { mutableStateOf(false) }
    var showTimeDialog by remember { mutableStateOf(false) }
    var showRouteOptions by remember(title, point) { mutableStateOf(false) }
    var wikiSummary by remember(title, point) { mutableStateOf<WikiSpotSummary?>(null) }

    LaunchedEffect(title, point) {
        wikiSummary = runCatching {
            OfflineWikiRepository.lookupSpotSummary(
                context = context,
                title = title,
                lat = point.first,
                lon = point.second,
                allowOnlineFallback = true
            )
        }.getOrNull()
    }

    // 出発地から目的地までの距離計算（カスタム出発地が設定されている場合はその地点からの距離に自動連動）
    val originLabel = originWaypoint?.name ?: "現在地"
    val effectiveDistanceMeters = remember(originWaypoint, point, currentLocationDistanceMeters) {
        if (originWaypoint != null) {
            calcDistanceMeters(originWaypoint.lat, originWaypoint.lon, point.first, point.second)
        } else {
            currentLocationDistanceMeters
        }
    }
    val distText = effectiveDistanceMeters?.let { m ->
        if (m >= 1000) String.format("約%.1fkm", m / 1000.0) else "約${m}m"
    }

    // 同名駅（例: 小竹向原駅を開いているときの「最寄り駅: 小竹向原」）の重複表示を抑止
    val isSameAsNearestStation = nearestStation != null &&
        (nearestDistanceMeters ?: Int.MAX_VALUE) <= 120 &&
        title.removeSuffix("駅").trim() == nearestStation.name.removeSuffix("駅").trim()

    val compactSubtitle = remember(categoryLabel, originLabel, distText, nearestStation, nearestDistanceMeters, isSameAsNearestStation) {
        buildList {
            if (!categoryLabel.isNullOrBlank()) add(categoryLabel)
            if (distText != null) add("${originLabel}から $distText")
            if (nearestStation != null && !isSameAsNearestStation) {
                val walkMin = walkDurationMinutes(nearestDistanceMeters ?: 0)
                add("最寄り: ${nearestStation.name} 徒歩${walkMin}分")
            }
        }.joinToString(" · ")
    }

    val modeShortLabel = when (selectedTravelMode) {
        TravelMode.WALK -> "🚶 徒歩"
        TravelMode.BICYCLE -> "🚲 自転車"
        TravelMode.TRANSIT -> "🚆 電車・バス"
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // ドラッグハンドル（Googleマップ風）
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(36.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f))
            )

            // 1. コンパクトなタイトル行 ＋ 丸アイコンボタン（ピン留め・閉じる）
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (compactSubtitle.isNotBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = compactSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))

                // ★ お気に入り保存（丸型コンパクトボタン）
                Surface(
                    onClick = {
                        val resolvedStationId = if (
                            nearestStation != null &&
                            (nearestDistanceMeters ?: Int.MAX_VALUE) <= 60 &&
                            (title.endsWith("駅") || title.removeSuffix("駅").trim() == nearestStation.name.removeSuffix("駅").trim())
                        ) nearestStation.id else null
                        val toggled = FavoriteRepository.toggleFavorite(
                            context = context,
                            item = PlaceFavoriteItem(
                                name = title,
                                lat = point.first,
                                lon = point.second,
                                stationId = resolvedStationId,
                                category = categoryLabel ?: "駅・スポット"
                            )
                        )
                        isFav = toggled
                        favorites = FavoriteRepository.getFavorites(context)
                    },
                    shape = CircleShape,
                    color = if (isFav) Color(0x33F59E0B) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    border = if (isFav) BorderStroke(1.dp, Color(0xFFF59E0B)) else null,
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (isFav) "★" else "☆",
                            fontSize = 16.sp,
                            color = if (isFav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                Spacer(Modifier.width(6.dp))

                Surface(
                    onClick = onClose,
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(36.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 2. Googleマップ準拠のコンパクト横スクロール・アクションピル列（経路 / ナビ開始 / 時刻表 / 移動手段 / 出発地）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 主アクション: 経路
                Surface(
                    onClick = { if (!isSearching) onViewRoute() },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(15.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Text(
                                text = "検索中…",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        } else {
                            Text(
                                text = "↱ 経路",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                        }
                    }
                }

                // サブアクション: ナビ開始
                Surface(
                    onClick = { if (!isSearching) onStartNavigation() },
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = "▲ ナビ開始",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                // 駅・バス停の場合はワンタップで時刻表へ
                if (onOpenTimetable != null) {
                    Surface(
                        onClick = onOpenTimetable,
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.8f),
                        border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.height(38.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 13.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "🕒 時刻表",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // 移動手段・条件の展開トグルピル
                Surface(
                    onClick = { showRouteOptions = !showRouteOptions },
                    shape = RoundedCornerShape(20.dp),
                    color = if (showRouteOptions) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    border = BorderStroke(
                        0.8.dp,
                        if (showRouteOptions) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "$modeShortLabel ${if (showRouteOptions) "▴" else "▾"}",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (showRouteOptions) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                        )
                    }
                }

                // 出発地変更ピル（カスタム出発地指定中もひと目で分かる）
                Surface(
                    onClick = onSelectOriginClick,
                    shape = RoundedCornerShape(20.dp),
                    color = if (originWaypoint != null) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
                    border = BorderStroke(
                        0.8.dp,
                        if (originWaypoint != null) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    modifier = Modifier.height(38.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (originWaypoint != null) "出発: ${originLabel.take(8)}" else "出発地を変更",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (originWaypoint != null) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                    }
                }
            }

            // 2.5 折りたたみ式の詳細条件（移動手段切替・出発地クイック選択・日時/有料特急）
            AnimatedVisibility(
                visible = showRouteOptions,
                enter = fadeIn(tween(150)) + expandVertically(tween(180, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(110)) + shrinkVertically(tween(140))
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 移動モード3択
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val modes = listOf(
                                TravelMode.WALK to "🚶 徒歩",
                                TravelMode.BICYCLE to "🚲 自転車",
                                TravelMode.TRANSIT to "🚆 電車・バス"
                            )
                            for ((mode, label) in modes) {
                                val selected = selectedTravelMode == mode
                                Surface(
                                    onClick = { onTravelModeChange(mode) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                }
                            }
                        }

                        // 出発地クイック選択チップ
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val isCurSelected = originWaypoint == null
                            Surface(
                                onClick = onResetOriginToCurrentLocation,
                                shape = RoundedCornerShape(10.dp),
                                color = if (isCurSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                border = BorderStroke(
                                    0.8.dp,
                                    if (isCurSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Text(
                                    text = "📍 現在地から",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isCurSelected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                            favorites.forEach { fav ->
                                if (fav.name != title) {
                                    val isThisOrig = originWaypoint?.name == fav.name
                                    Surface(
                                        onClick = { onQuickSelectFavoriteOrigin(fav) },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (isThisOrig) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                                        border = BorderStroke(
                                            0.8.dp,
                                            if (isThisOrig) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                        )
                                    ) {
                                        Text(
                                            text = "★ ${fav.name}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (isThisOrig) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                            Surface(
                                onClick = onSelectOriginClick,
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Text(
                                    text = "🔍 駅・場所を指定",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                                )
                            }
                        }

                        // 電車・バス選択時のみ日時・有料特急オプションを表示
                        if (selectedTravelMode == TravelMode.TRANSIT) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val curDate = targetTime.toLocalDate()
                                val dow = "月火水木金土日"[curDate.dayOfWeek.value - 1]
                                val dateLabel = "${curDate.monthValue}/${curDate.dayOfMonth}($dow)"
                                Surface(
                                    onClick = { showDateDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Text(
                                        text = dateLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                                val typeLabel = if (timeType == TimeTargetType.DEPART) "出発" else "到着"
                                Surface(
                                    onClick = { showTimeDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Text(
                                        text = "${hm(targetTime)} $typeLabel",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                                Surface(
                                    onClick = { onAvoidPaidTrainsChanged(!avoidPaidTrains) },
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (avoidPaidTrains) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
                                    border = BorderStroke(
                                        0.8.dp,
                                        if (avoidPaidTrains) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                                    )
                                ) {
                                    Text(
                                        text = if (avoidPaidTrains) "有料特急なし" else "有料特急あり",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. オフライン Wikipedia ミニ解説カード（そのまま維持）
            AnimatedVisibility(
                visible = wikiSummary != null,
                enter = fadeIn(tween(180)) + expandVertically(tween(200, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(120)) + shrinkVertically(tween(150))
            ) {
                wikiSummary?.let { wiki ->
                    WikiSpotSummaryCard(
                        wiki = wiki,
                        spotTitle = title
                    )
                }
            }

            // 4. 周辺スポット（Wikipediaが無い時やスポットがある時に1行コンパクト表示）
            if (nearbyPlaces.isNotEmpty() && onSelectNearbyPlace != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "周辺:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    for (near in nearbyPlaces.take(6)) {
                        Surface(
                            onClick = { onSelectNearbyPlace(near) },
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                            border = BorderStroke(0.75.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = near.place.name,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1
                                )
                                if (near.distanceText.isNotBlank()) {
                                    Text(
                                        text = near.distanceText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDateDialog) {
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = targetTime.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        )
        DatePickerDialog(
            onDismissRequest = { showDateDialog = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        pickerState.selectedDateMillis?.let { ms ->
                            val d = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
                            onTimeChanged(LocalDateTime.of(d, targetTime.toLocalTime()), timeType)
                        }
                        showDateDialog = false
                    }
                ) { Text("決定") }
            },
            dismissButton = {
                TextButton(onClick = { showDateDialog = false }) { Text("キャンセル") }
            }
        ) {
            DatePicker(state = pickerState)
        }
    }

    if (showTimeDialog) {
        RouteTimePickerDialog(
            initialTime = targetTime,
            initialType = timeType,
            onConfirm = { newTime, newType ->
                onTimeChanged(newTime, newType)
                showTimeDialog = false
            },
            onDismiss = { showTimeDialog = false }
        )
    }
}
