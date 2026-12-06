package com.example.offlinetransitmap

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DestinationCard(
    point: Pair<Double, Double>,
    title: String = "選択した地点",
    categoryLabel: String? = null,
    iconEmoji: String = "📍",
    currentLocationDistanceMeters: Int? = null,
    currentLocationDurationMinutes: Int? = null,
    currentLocationBicycleDurationMinutes: Int? = null,
    currentLocationTransitDurationMinutes: Int? = null,
    selectedTravelMode: TravelMode = TravelMode.WALK,
    onTravelModeChange: (TravelMode) -> Unit = {},
    targetTime: LocalDateTime = LocalDateTime.now(),
    timeType: TimeTargetType = TimeTargetType.DEPART,
    onTimeChanged: (LocalDateTime, TimeTargetType) -> Unit = { _, _ -> },
    avoidPaidTrains: Boolean = false,
    onAvoidPaidTrainsChanged: (Boolean) -> Unit = {},
    nearestStation: StationEntry? = null,
    nearestDistanceMeters: Int? = null,
    isSearching: Boolean,
    onStartNavigation: () -> Unit,
    onViewRoute: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDateDialog by remember { mutableStateOf(false) }
    var showTimeDialog by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val hairline = cs.outlineVariant.copy(alpha = 0.7f)
    Card(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surface),
        border = BorderStroke(0.8.dp, hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
    ) {
        Column {
            // ブランドグラデーションヘッダー（コバルト→ティール）
            BrandHeaderBanner(
                title = title,
                subtitle = categoryLabel?.takeIf { it.isNotBlank() },
                icon = AppIcons.Pin,
                trailing = {
                    Surface(
                        onClick = onClose,
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.2f),
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "閉じる",
                                tint = androidx.compose.ui.graphics.Color.White,
                                modifier = Modifier.size(17.dp)
                            )
                        }
                    }
                }
            )

            Column(
                modifier = Modifier
                    .animateContentSize(animationSpec = tween(190, easing = FastOutSlowInEasing))
                    .padding(horizontal = 18.dp, vertical = 12.dp)
            ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = cs.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(3.dp)
                ) {
                    val isWalkSelected = selectedTravelMode == TravelMode.WALK
                    val isBikeSelected = selectedTravelMode == TravelMode.BICYCLE
                    val isTransitSelected = selectedTravelMode == TravelMode.TRANSIT

                    val modes = listOf(
                        Triple(TravelMode.WALK, "徒歩" to AppIcons.Walk, isWalkSelected),
                        Triple(TravelMode.BICYCLE, "自転車" to AppIcons.Bicycle, isBikeSelected),
                        Triple(TravelMode.TRANSIT, "電車・バス" to AppIcons.Train, isTransitSelected)
                    )
                    for ((mode, labelAndIcon, selected) in modes) {
                        val (label, modeIcon) = labelAndIcon
                        val pillBg by animateColorAsState(
                            targetValue = if (selected) cs.primary else androidx.compose.ui.graphics.Color.Transparent,
                            animationSpec = tween(160, easing = FastOutSlowInEasing),
                            label = "mode_pill_bg"
                        )
                        val pillFg by animateColorAsState(
                            targetValue = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                            animationSpec = tween(160, easing = FastOutSlowInEasing),
                            label = "mode_pill_fg"
                        )
                        Surface(
                            onClick = { onTravelModeChange(mode) },
                            shape = RoundedCornerShape(11.dp),
                            color = pillBg,
                            shadowElevation = if (selected) 2.dp else 0.dp,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = modeIcon,
                                    contentDescription = null,
                                    tint = pillFg,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = pillFg
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (currentLocationDistanceMeters != null) {
                val distText = formatDistance(currentLocationDistanceMeters)
                val walkMin = currentLocationDurationMinutes ?: walkDurationMinutes(currentLocationDistanceMeters)
                val bikeMin = currentLocationBicycleDurationMinutes ?: bicycleDurationMinutes(currentLocationDistanceMeters)
                val transitMin = currentLocationTransitDurationMinutes

                val (modePrefix, durText) = when (selectedTravelMode) {
                    TravelMode.BICYCLE -> "自転車 約" to formatDurationHoursMinutes(bikeMin.toLong())
                    TravelMode.TRANSIT -> {
                        if (transitMin != null) {
                            "電車・バス 約" to formatDurationHoursMinutes(transitMin.toLong())
                        } else {
                            "電車・バス" to ""
                        }
                    }
                    TravelMode.WALK -> "徒歩 約" to formatDurationHoursMinutes(walkMin.toLong())
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f),
                            shape = RoundedCornerShape(8.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "現在地から",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = distText,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "($modePrefix$durText)",
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.height(6.dp))
            }

            // 最寄り駅情報
            if (nearestStation != null && nearestDistanceMeters != null) {
                val walkMin = walkDurationMinutes(nearestDistanceMeters)
                Text(
                    text = "最寄り駅: ${nearestStation.name} (約${nearestDistanceMeters}m · 徒歩約${formatDurationHoursMinutes(walkMin.toLong())})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f)
                )
            } else if (currentLocationDistanceMeters == null) {
                Text(
                    text = "指定地点: ${"%.4f".format(point.first)}, ${"%.4f".format(point.second)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                )
            }

            Spacer(Modifier.height(10.dp))

            // 電車・バス選択時: 検索前に日時（出発/到着）および有料特急の利用有無を指定可能にする
            AnimatedVisibility(
                visible = selectedTravelMode == TravelMode.TRANSIT,
                enter = expandVertically(tween(190, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
                exit = shrinkVertically(tween(150, easing = FastOutSlowInEasing)) + fadeOut(tween(120))
            ) {
                Column {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.75f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 1. 日付・時刻・出発/到着指定行
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            val curDate = targetTime.toLocalDate()
                            val dow = "月火水木金土日"[curDate.dayOfWeek.value - 1]
                            val dateLabel = "${curDate.monthValue}/${curDate.dayOfMonth}($dow)"
                            Surface(
                                onClick = { showDateDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                color = cs.surfaceVariant.copy(alpha = 0.6f),
                                border = BorderStroke(0.75.dp, hairline)
                            ) {
                                Text(
                                    text = dateLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            val typeLabel = if (timeType == TimeTargetType.DEPART) "出発" else "到着"
                            val timeLabel = "%02d:%02d %s".format(targetTime.hour, targetTime.minute, typeLabel)
                            Surface(
                                onClick = { showTimeDialog = true },
                                shape = RoundedCornerShape(10.dp),
                                color = cs.surfaceVariant.copy(alpha = 0.6f),
                                border = BorderStroke(0.75.dp, hairline)
                            ) {
                                Text(
                                    text = timeLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.primary,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                )
                            }

                            OutlinedButton(
                                onClick = {
                                    onTimeChanged(LocalDateTime.now(), TimeTargetType.DEPART)
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp)
                            ) {
                                Text("現在", style = MaterialTheme.typography.labelSmall)
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                onClick = { onAvoidPaidTrainsChanged(false) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (!avoidPaidTrains) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(
                                    0.8.dp,
                                    if (!avoidPaidTrains) cs.primary else hairline
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "有料特急を使う",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (!avoidPaidTrains) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (!avoidPaidTrains) cs.onPrimaryContainer else cs.onSurfaceVariant
                                    )
                                }
                            }

                            Surface(
                                onClick = { onAvoidPaidTrainsChanged(true) },
                                shape = RoundedCornerShape(10.dp),
                                color = if (avoidPaidTrains) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f),
                                border = BorderStroke(
                                    0.8.dp,
                                    if (avoidPaidTrains) cs.primary else hairline
                                ),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 6.dp, horizontal = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "有料特急を使わない",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (avoidPaidTrains) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (avoidPaidTrains) cs.onPrimaryContainer else cs.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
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
                                    val newDateTime = LocalDateTime.of(d, targetTime.toLocalTime())
                                    onTimeChanged(newDateTime, timeType)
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

            // アクションボタン
            if (selectedTravelMode == TravelMode.TRANSIT) {
                // 公共交通機関 (電車・バス): 最初にルート・経由地を確認して、詳細パネルからナビを開始する
                Button(
                    onClick = onViewRoute,
                    enabled = !isSearching,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    if (isSearching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("ルート検索中…", fontWeight = FontWeight.Bold)
                    } else {
                        Text("経路を確認", fontWeight = FontWeight.SemiBold)
                    }
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Button(
                        onClick = onStartNavigation,
                        enabled = !isSearching,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        if (isSearching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("検索中…", fontWeight = FontWeight.Bold)
                        } else {
                            Text("ナビ開始", fontWeight = FontWeight.Bold)
                        }
                    }

                    OutlinedButton(
                        onClick = onViewRoute,
                        enabled = !isSearching,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                    ) {
                        Text("ルート確認", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
            }
        }
    }
}
