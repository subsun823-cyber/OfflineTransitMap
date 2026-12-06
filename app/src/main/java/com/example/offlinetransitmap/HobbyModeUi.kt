package com.example.offlinetransitmap

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 刷新された「趣味モード（鉄道ライブ＆撮影）」用フローティング・レーダーバー
 * リアルタイム列車レーダーON/OFF、路線フィルタ、踏切強調、撮影構図枠を1か所から即座に操作できる。
 */
@Composable
fun HobbyModeRadarDock(
    visibleTrainCount: Int,
    delayedTrainCount: Int,
    availableLines: List<String>,
    selectedLineFilter: String,
    liveTrainsEnabled: Boolean,
    highlightCrossingsEnabled: Boolean,
    compositionGridEnabled: Boolean,
    onToggleLiveTrains: () -> Unit,
    onSelectLineFilter: (String) -> Unit,
    onToggleHighlightCrossings: () -> Unit,
    onToggleCompositionGrid: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val hairline = cs.outlineVariant.copy(alpha = 0.7f)
    val emerald = Color(0xFF16A34A)
    var expanded by remember { mutableStateOf(false) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = cs.surface.copy(alpha = 0.96f),
        border = BorderStroke(0.75.dp, hairline),
        shadowElevation = 3.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(if (liveTrainsEnabled) emerald else cs.outline)
                    )
                    Spacer(Modifier.width(8.dp))
                    Column {
                        val filterSuffix = if (selectedLineFilter.isNotBlank()) " · $selectedLineFilter" else ""
                        val statusText = if (liveTrainsEnabled) {
                            "走行列車 ${visibleTrainCount}本（遅延${delayedTrainCount}本）$filterSuffix"
                        } else {
                            "列車位置の表示を停止中"
                        }
                        Text(
                            text = statusText,
                            color = cs.onSurface,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Surface(
                        onClick = onToggleLiveTrains,
                        shape = RoundedCornerShape(8.dp),
                        color = if (liveTrainsEnabled) cs.primaryContainer else cs.surfaceVariant
                    ) {
                        Text(
                            text = if (liveTrainsEnabled) "表示中" else "停止",
                            color = if (liveTrainsEnabled) cs.onPrimaryContainer else cs.onSurfaceVariant,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }

                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = "操作を展開",
                        tint = cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (expanded) {
                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HobbyQuickTogglePill(
                        label = "踏切強調",
                        active = highlightCrossingsEnabled,
                        onClick = onToggleHighlightCrossings,
                        modifier = Modifier.weight(1f)
                    )
                    HobbyQuickTogglePill(
                        label = "構図グリッド",
                        active = compositionGridEnabled,
                        onClick = onToggleCompositionGrid,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (availableLines.isNotEmpty() && liveTrainsEnabled) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HobbyLineFilterChip(
                            label = "全路線",
                            selected = selectedLineFilter.isBlank(),
                            onClick = { onSelectLineFilter("") }
                        )
                        availableLines.take(16).forEach { line ->
                            HobbyLineFilterChip(
                                label = line,
                                selected = selectedLineFilter == line,
                                onClick = {
                                    onSelectLineFilter(if (selectedLineFilter == line) "" else line)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HobbyQuickTogglePill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = if (active) cs.primary else cs.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (active) cs.onPrimary else cs.onSurfaceVariant,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun HobbyLineFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) cs.primary else cs.surfaceVariant.copy(alpha = 0.6f)
    ) {
        Text(
            text = label,
            color = if (selected) cs.onPrimary else cs.onSurface,
            fontSize = 11.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
            maxLines = 1
        )
    }
}

/**
 * 地図上のJR東日本リアルタイム列車をタップした時に表示する詳細カード
 */
@Composable
fun RealtimeJrTrainDetailCard(
    train: JrEastRealtimeManager.RealtimeJrTrain,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val lineColor = remember(train.lineColorHex) {
        runCatching { Color(android.graphics.Color.parseColor(train.lineColorHex)) }
            .getOrDefault(Color(0xFF16A34A))
    }
    val isDelayed = train.delayMinutes >= 1

    val context = LocalContext.current
    val trainFrontBitmap = remember(train.iconKey) {
        TrainFrontIconResolver.loadBitmap(context, train.iconKey)?.asImageBitmap()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        shape = RoundedCornerShape(18.dp),
        color = cs.surface,
        shadowElevation = 8.dp,
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .height(56.dp)
                        .clip(CircleShape)
                        .background(lineColor)
                )
                Spacer(Modifier.width(10.dp))
                if (trainFrontBitmap != null) {
                    Image(
                        bitmap = trainFrontBitmap,
                        contentDescription = train.lineName,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(width = 40.dp, height = 48.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = train.lineName,
                            color = cs.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (isDelayed) Color(0xFFFEE2E2) else Color(0xFFDCFCE7)
                        ) {
                            Text(
                                text = if (isDelayed) "約${train.delayMinutes}分遅れ" else "定刻",
                                color = if (isDelayed) Color(0xFFB91C1C) else Color(0xFF15803D),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    val metaText = buildString {
                        append("列車番号 ${train.trainNumber}")
                        if (train.cars > 0) append(" · ${train.cars}両編成")
                        if (train.destinationName.isNotBlank()) append(" · ${train.destinationName} 行き")
                    }
                    Text(
                        text = metaText,
                        color = cs.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(Modifier.height(3.dp))

                    Text(
                        text = train.positionDetailText.ifBlank { train.sectionText },
                        color = cs.onSurface,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(8.dp))
                Surface(
                    onClick = onClose,
                    shape = CircleShape,
                    color = cs.surfaceVariant,
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            tint = cs.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // 駅間ポジション・プログレスバー（ダイヤ・駅間所要時間からの自動分析表示）
            val leftStation = train.fromStationName
            val rightStation = train.nextStationName.ifBlank { train.toStationName }
            if (leftStation.isNotBlank() && rightStation.isNotBlank() && train.sectionProgress >= 0f) {
                val prog = train.sectionProgress.coerceIn(0f, 1f)
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C2332))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (train.prevDepTimeText.isNotBlank()) "$leftStation ${train.prevDepTimeText}" else leftStation,
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                        Text(
                            text = if (train.nextArrTimeText.isNotBlank()) "$rightStation ${train.nextArrTimeText}" else rightStation,
                            color = Color(0xFFF8F6F0),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        // 背景レールトラック
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        )
                        // 走行済み区間バー
                        if (prog > 0.01f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(prog)
                                    .height(4.dp)
                                    .clip(CircleShape)
                                    .background(lineColor)
                            )
                        }
                        // 左右の駅ドット
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF94A3B8))
                                .align(Alignment.CenterStart)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .align(Alignment.CenterEnd)
                        )
                        // 現在の列車位置インジケーター（比例配置）
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (prog > 0.01f) {
                                Spacer(Modifier.weight(prog))
                            }
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(if (isDelayed) Color(0xFFEF4444) else lineColor)
                            )
                            if (prog < 0.99f) {
                                Spacer(Modifier.weight(1f - prog))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 地図上の路線バス（西東京バス・京王バス・神奈中バス）リアルタイム車両をタップした時に表示する詳細カード。
 * 電車の位置確認カード（RealtimeJrTrainDetailCard）と統一されたデザインに、
 * 事業者別の正面ドット絵アイコン（nishitokyo_bus / keio_bus / kanachu_bus）と停留所間プログレスバーを搭載。
 */
@Composable
fun RealtimeNishiTokyoBusDetailCard(
    bus: NishiTokyoBusRealtimeManager.RealtimeBusVehicle,
    onOpenNextStopTimetable: () -> Unit,
    onFocusBus: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val operatorTitle = bus.operatorName.ifBlank { "西東京バス" }
    val busIconKey = remember(bus.operatorKey, bus.operatorName) {
        TrainFrontIconResolver.resolveBusIconKey(bus.operatorKey, bus.operatorName)
    }
    val (brandTop, brandBottom, brandAccent) = when (busIconKey) {
        TrainFrontIconResolver.BUS_KEIO_KEY -> Triple(Color(0xFF0073CF), Color(0xFFC70075), Color(0xFF0052A5))
        TrainFrontIconResolver.BUS_KANACHU_KEY -> Triple(Color(0xFFF97316), Color(0xFFD61C26), Color(0xFFEA580C))
        else -> Triple(Color(0xFF1A44A8), Color(0xFFD61C26), Color(0xFFD61C26))
    }
    val isDelayed = bus.delayMinutes >= 1
    val isEarly = bus.delayMinutes <= -1
    val delayLabel = when {
        isDelayed -> "約${bus.delayMinutes}分遅れ"
        isEarly -> "約${kotlin.math.abs(bus.delayMinutes)}分早発"
        else -> "定刻"
    }
    val delayBg = when {
        isDelayed -> Color(0xFFFEE2E2)
        isEarly -> Color(0xFFDBEAFE)
        else -> Color(0xFFDCFCE7)
    }
    val delayFg = when {
        isDelayed -> Color(0xFFB91C1C)
        isEarly -> Color(0xFF1D4ED8)
        else -> Color(0xFF15803D)
    }
    val statusBadgeLabel = when (bus.currentStatus) {
        0 -> "まもなく到着"
        1 -> "停車中"
        else -> "走行中"
    }
    val sectionProgress = when (bus.currentStatus) {
        1 -> 0.08f
        0 -> 0.86f
        else -> 0.50f
    }

    val context = LocalContext.current
    val busFrontBitmap = remember(busIconKey) {
        TrainFrontIconResolver.loadBitmap(context, busIconKey)?.asImageBitmap()
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        shape = RoundedCornerShape(18.dp),
        color = cs.surface,
        shadowElevation = 8.dp,
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.7f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左端 事業者カラー ツートン縦アクセント
                Column(
                    modifier = Modifier
                        .width(5.dp)
                        .height(56.dp)
                        .clip(CircleShape)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.42f)
                            .background(brandTop)
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(0.58f)
                            .background(brandBottom)
                    )
                }
                Spacer(Modifier.width(10.dp))
                if (busFrontBitmap != null) {
                    Image(
                        bitmap = busFrontBitmap,
                        contentDescription = operatorTitle,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(width = 40.dp, height = 48.dp)
                    )
                    Spacer(Modifier.width(10.dp))
                }

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        if (bus.lineName.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = brandAccent
                            ) {
                                Text(
                                    text = bus.lineName,
                                    color = Color.White,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = operatorTitle,
                            color = cs.onSurface,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = delayBg
                        ) {
                            Text(
                                text = delayLabel,
                                color = delayFg,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(4.dp))

                    val metaText = buildString {
                        if (bus.headsign.isNotBlank()) append("${bus.headsign} 行き")
                        if (bus.vehicleLabel.isNotBlank()) {
                            if (isNotEmpty()) append(" · ")
                            append("車両 ${bus.vehicleLabel}")
                        }
                        if (isNotEmpty()) append(" · ")
                        append(statusBadgeLabel)
                    }
                    Text(
                        text = metaText,
                        color = cs.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    if (bus.statusSummary.isNotBlank()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = bus.statusSummary,
                            color = cs.onSurface,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(Modifier.width(8.dp))
                Surface(
                    onClick = onClose,
                    shape = CircleShape,
                    color = cs.surfaceVariant,
                    modifier = Modifier.size(32.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            tint = cs.onSurface,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            // 停留所間ポジション・プログレスバー（電車の位置確認カードと同テイストのダークパネル）
            val leftStop = bus.currentStopName.ifBlank { "現在地付近" }
            val rightStop = bus.nextStopName
            if (rightStop.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF1C2332))
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = leftStop,
                            color = Color(0xFFCBD5E1),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Spacer(Modifier.width(8.dp))
                        val rightLabel = if (bus.expectedNextArrival.isNotBlank()) {
                            "次: $rightStop (${bus.expectedNextArrival})"
                        } else {
                            "次: $rightStop"
                        }
                        Text(
                            text = rightLabel,
                            color = Color(0xFFF8F6F0),
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(12.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.14f))
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(sectionProgress)
                                .height(4.dp)
                                .clip(CircleShape)
                                .background(brandAccent)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF94A3B8))
                                .align(Alignment.CenterStart)
                        )
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(Color(0xFF60A5FA))
                                .align(Alignment.CenterEnd)
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Spacer(Modifier.weight(sectionProgress))
                            Box(
                                modifier = Modifier
                                    .size(11.dp)
                                    .clip(CircleShape)
                                    .background(Color.White)
                                    .padding(2.dp)
                                    .clip(CircleShape)
                                    .background(if (isDelayed) Color(0xFFEF4444) else brandAccent)
                            )
                            Spacer(Modifier.weight((1f - sectionProgress).coerceAtLeast(0.01f)))
                        }
                    }
                }
            }

            if (!bus.alertText.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFFFEF3C7),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bus.alertText,
                        color = Color(0xFF92400E),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                    )
                }
            }

            // 下部アクション行（次停留所の時刻表を開く＋バス位置へフォーカス）
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (bus.nextStopName.isNotBlank()) {
                    Button(
                        onClick = onOpenNextStopTimetable,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = brandAccent),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                    ) {
                        Text(
                            text = "「${bus.nextStopName}」の時刻表を見る",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                OutlinedButton(
                    onClick = onFocusBus,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                    modifier = Modifier.height(36.dp)
                ) {
                    Text(
                        text = "追従表示",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * 地図上に表示するリアルタイムバス会社（西東京バス・京王バス・神奈中バス）および
 * リアルタイム列車・施設表示をワンタップで切り替えられるフィルタダイアログ。
 */
@Composable
fun MapRealtimeFilterDialog(
    preferences: AppPreferences,
    onUpdatePreferences: (AppPreferences) -> Unit,
    onDismiss: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val ntCount = remember { NishiTokyoBusRealtimeManager.activeFeedEntityCount() }
    val keioCount = remember { MultiBusRealtimeManager.keioActiveCount() }
    val kanaCount = remember { MultiBusRealtimeManager.kanachuActiveCount() }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = cs.surfaceContainerLowest,
            border = BorderStroke(1.dp, cs.outlineVariant),
            shadowElevation = 10.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "地図の表示・バス会社選択",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        Text(
                            text = "表示するバス会社・リアルタイムレイヤを選択",
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = cs.surfaceContainerHigh,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "閉じる",
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "リアルタイムバス位置",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.primary
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                onUpdatePreferences(
                                    preferences.copy(
                                        showRealtimeNishiTokyoBus = true,
                                        showRealtimeKeioBus = true,
                                        showRealtimeKanachuBus = true
                                    )
                                )
                            }
                        ) {
                            Text("すべてON", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                        TextButton(
                            onClick = {
                                onUpdatePreferences(
                                    preferences.copy(
                                        showRealtimeNishiTokyoBus = false,
                                        showRealtimeKeioBus = false,
                                        showRealtimeKanachuBus = false
                                    )
                                )
                            }
                        ) {
                            Text("すべてOFF", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                BusOperatorFilterRow(
                    name = "西東京バス",
                    area = "八王子・高尾・青梅・あきる野",
                    accentColor = Color(0xFFC0262D),
                    activeCount = ntCount,
                    checked = preferences.showRealtimeNishiTokyoBus,
                    onCheckedChange = { onUpdatePreferences(preferences.copy(showRealtimeNishiTokyoBus = it)) }
                )
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                BusOperatorFilterRow(
                    name = "京王バス",
                    area = "新宿・渋谷・調布・府中・多摩・八王子",
                    accentColor = Color(0xFF0052A5),
                    activeCount = keioCount,
                    checked = preferences.showRealtimeKeioBus,
                    onCheckedChange = { onUpdatePreferences(preferences.copy(showRealtimeKeioBus = it)) }
                )
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                BusOperatorFilterRow(
                    name = "神奈中バス",
                    area = "町田・相模原・厚木・横浜・湘南",
                    accentColor = Color(0xFFEA580C),
                    activeCount = kanaCount,
                    checked = preferences.showRealtimeKanachuBus,
                    onCheckedChange = { onUpdatePreferences(preferences.copy(showRealtimeKanachuBus = it)) }
                )

                Spacer(Modifier.height(10.dp))
                Text(
                    text = "鉄道・その他マップレイヤ",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary
                )
                Spacer(Modifier.height(4.dp))

                val liveRailEnabled = preferences.hobbyCrossingMode && preferences.hobbyLiveTrains
                BusOperatorFilterRow(
                    name = "リアルタイム列車位置",
                    area = "JR東日本・私鉄・地下鉄（列車レーダー）",
                    accentColor = Color(0xFF16A34A),
                    activeCount = 0,
                    checked = liveRailEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences(
                            if (enabled) {
                                preferences.copy(hobbyCrossingMode = true, hobbyLiveTrains = true)
                            } else {
                                preferences.copy(hobbyLiveTrains = false)
                            }
                        )
                    }
                )
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                BusOperatorFilterRow(
                    name = "施設のアイコン・名称",
                    area = "コンビニ・病院・スーパーなどの表示",
                    accentColor = Color(0xFF64748B),
                    activeCount = 0,
                    checked = preferences.showPoiIcons || preferences.showPoiNames,
                    onCheckedChange = { enabled ->
                        onUpdatePreferences(preferences.copy(showPoiIcons = enabled, showPoiNames = enabled))
                    }
                )

                Spacer(Modifier.height(8.dp))
                Text(
                    text = "※ OFFにしたバス会社は通信も停止されるため、128kbps環境での受信がさらに速くなります。",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    fontSize = 11.sp
                )
            }
        }
    }
}

@Composable
private fun BusOperatorFilterRow(
    name: String,
    area: String,
    accentColor: Color,
    activeCount: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f)
        ) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .clip(CircleShape)
                    .background(accentColor)
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface
                    )
                    if (activeCount > 0) {
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = accentColor.copy(alpha = 0.14f)
                        ) {
                            Text(
                                text = "${activeCount}両",
                                color = accentColor,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                            )
                        }
                    }
                }
                Text(
                    text = area,
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
