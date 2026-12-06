package com.example.offlinetransitmap

import android.database.sqlite.SQLiteDatabase
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 自転車経路探索プロファイル（3種類を自動生成して比較選択可能）
 */
enum class BicycleRouteProfile(
    val label: String,
    val badge: String,
    val speedKmh: Double,
    val description: String
) {
    BALANCED(
        label = "おすすめ",
        badge = "🚲 標準",
        speedKmh = 15.0,
        description = "走りやすさと距離のバランス重視"
    ),
    FAST_MAIN_ROAD(
        label = "幹線・速達",
        badge = "⚡ 速達",
        speedKmh = 18.0,
        description = "大通り・自転車道優先でスピード重視"
    ),
    SAFE_BACKSTREET(
        label = "裏道・安全",
        badge = "🛡️ 安全",
        speedKmh = 13.5,
        description = "幹線道路を避けて生活道路・自転車道優先"
    )
}

/**
 * 自転車ナビ中の巡航ペース設定（残り時間・到着予定時刻をリアルタイム調整）
 */
enum class BicyclePacePreset(val label: String, val speedKmh: Double) {
    RELAXED("ゆっくり", 12.0),
    STANDARD("標準", 15.0),
    SPORT("スポーツ", 20.0);

    fun next(): BicyclePacePreset = when (this) {
        RELAXED -> STANDARD
        STANDARD -> SPORT
        SPORT -> RELAXED
    }
}

object BicycleMetricsHelper {
    /**
     * 距離(m)と巡航速度(km/h)から所要時間(分)を計算
     */
    fun estimateDurationMinutes(distanceMeters: Int, speedKmh: Double): Int {
        if (distanceMeters <= 0) return 1
        val metersPerMin = (speedKmh.coerceIn(6.0, 35.0) * 1000.0) / 60.0
        return (distanceMeters / metersPerMin).roundToInt().coerceAtLeast(1)
    }

    /**
     * METs法に基づく推定消費カロリー（kcal / 体重62kg基準）
     */
    fun estimateCaloriesKcal(distanceMeters: Int, speedKmh: Double = 15.0): Int {
        if (distanceMeters <= 0) return 0
        val hours = (distanceMeters / 1000.0) / speedKmh.coerceIn(8.0, 35.0)
        val mets = when {
            speedKmh < 13.0 -> 4.2
            speedKmh < 17.5 -> 6.0
            else -> 8.2
        }
        return (mets * 62.0 * hours * 1.05).roundToInt().coerceAtLeast(1)
    }

    /**
     * 自動車比での推定CO2削減量（g / 約130g/km）
     */
    fun estimateCo2SavedGrams(distanceMeters: Int): Int {
        if (distanceMeters <= 0) return 0
        return ((distanceMeters / 1000.0) * 130.0).roundToInt()
    }

    /**
     * ルート詳細パネル用の自転車ルート要約ラベル
     */
    fun formatBikeRouteSummary(profile: BicycleRouteProfile, distanceMeters: Int): String {
        val kcal = estimateCaloriesKcal(distanceMeters, profile.speedKmh)
        val co2 = estimateCo2SavedGrams(distanceMeters)
        val co2Text = if (co2 >= 1000) "%.1fkg".format(co2 / 1000.0) else "${co2}g"
        return "${profile.badge}（${profile.description}） · 約${kcal}kcal · CO2 -${co2Text}"
    }
}

/**
 * 自転車ナビ専用のサイクルコンピュータ・テレメトリバー
 * リアルタイム速度・走行距離・推定消費カロリー・巡航ペース切替をオブシディアン＆シャンパンゴールド調で表示
 */
@Composable
fun BicycleCycleComputerBar(
    currentSpeedKmh: Float,
    tripMeters: Int,
    remainingMeters: Int,
    pacePreset: BicyclePacePreset,
    onTogglePace: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val emerald = Color(0xFF16A34A)
    val speedColor = when {
        currentSpeedKmh >= 22f -> Color(0xFFD97706)
        currentSpeedKmh >= 8f -> emerald
        else -> cs.onSurface
    }
    val burnedKcal = BicycleMetricsHelper.estimateCaloriesKcal(tripMeters.coerceAtLeast(0), pacePreset.speedKmh)
    val etaMin = BicycleMetricsHelper.estimateDurationMinutes(remainingMeters.coerceAtLeast(0), pacePreset.speedKmh)
    val etaTime = LocalDateTime.now().plusMinutes(etaMin.toLong())

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = cs.surface,
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.7f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1.1f)) {
                Text(
                    text = "速度",
                    color = cs.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "%.1f".format(currentSpeedKmh.coerceIn(0f, 99.9f)),
                        color = speedColor,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "km/h",
                        color = cs.onSurfaceVariant,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .padding(horizontal = 6.dp)
                    .size(width = 0.7.dp, height = 30.dp)
                    .background(cs.outlineVariant)
            )

            Column(modifier = Modifier.weight(1.05f)) {
                Text(
                    text = "走行・消費",
                    color = cs.onSurfaceVariant,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium
                )
                val tripText = if (tripMeters >= 1000) "%.1fkm".format(tripMeters / 1000.0) else "${tripMeters}m"
                Text(
                    text = "$tripText · ${burnedKcal}kcal",
                    color = cs.onSurface,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
                Text(
                    text = "%02d:%02d 到着予定".format(etaTime.hour, etaTime.minute),
                    color = cs.onSurfaceVariant,
                    fontSize = 10.sp
                )
            }

            Surface(
                onClick = onTogglePace,
                shape = RoundedCornerShape(10.dp),
                color = cs.primaryContainer
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = pacePreset.label,
                        color = cs.onPrimaryContainer,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "${pacePreset.speedKmh.toInt()}km/h",
                        color = cs.onPrimaryContainer.copy(alpha = 0.8f),
                        fontSize = 9.5.sp
                    )
                }
            }
        }
    }
}

/**
 * Itinerary から自転車ルートプロファイルを判定する
 */
fun resolveBicycleProfile(itin: Itinerary): BicycleRouteProfile {
    val key = itin.routeKey.lowercase()
    return when {
        key.contains("fast_main_road") -> BicycleRouteProfile.FAST_MAIN_ROAD
        key.contains("safe_backstreet") -> BicycleRouteProfile.SAFE_BACKSTREET
        key.contains("balanced") -> BicycleRouteProfile.BALANCED
        else -> {
            val typeLabel = itin.legs.firstOrNull()?.trainType.orEmpty()
            BicycleRouteProfile.entries.firstOrNull { it.label == typeLabel }
                ?: BicycleRouteProfile.BALANCED
        }
    }
}

/**
 * 距離(m)を自転車向けの読みやすい文字列に整形する
 */
fun formatBicycleDistance(meters: Int): String {
    val safe = meters.coerceAtLeast(0)
    return if (safe >= 1000) "%.1f km".format(safe / 1000.0) else "${safe} m"
}

/**
 * 自転車専用のルート確認画面（ボトムシート）
 * 電車向けUI（運賃・乗換・特急回避・1本前/後）を完全に排除し、
 * 3プロファイル比較・巡航ペース別所要時間・カロリー/CO2・ターンバイターン道案内を直感的に表示する。
 */
@Composable
fun BicycleRoutePreviewPanel(
    itin: Itinerary?,
    candidates: List<Itinerary>?,
    onSelectCandidate: (Itinerary) -> Unit,
    originName: String,
    destName: String,
    isSearching: Boolean = false,
    onSwapOriginDest: (() -> Unit)? = null,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    navigating: Boolean = false,
    onStartNavigation: (() -> Unit)? = null,
    onStopNavigation: (() -> Unit)? = null,
    roadRouter: RoadRouter? = null,
    poiDb: SQLiteDatabase? = null
) {
    val context = LocalContext.current
    val baseBg = MaterialTheme.colorScheme.background
    val isDark = (0.299f * baseBg.red + 0.587f * baseBg.green + 0.114f * baseBg.blue) < 0.5f
    val screenHeightDp = LocalConfiguration.current.screenHeightDp

    val cs = MaterialTheme.colorScheme
    val sheetBg = cs.background
    val cardBg = cs.surface
    val textPrimary = cs.onSurface
    val textSecondary = cs.onSurfaceVariant
    val subtleBorder = cs.outlineVariant
    val accentPrimary = cs.primary
    val emerald = Color(0xFF0F766E)

    var pacePreset by remember { mutableStateOf(BicyclePacePreset.STANDARD) }
    var isStepsExpanded by remember { mutableStateOf(true) }
    var isRouteSavedOffline by remember(itin, originName, destName) {
        mutableStateOf(
            if (itin != null) OfflineRouteBookmarkRepository.isItinerarySaved(context, originName, destName, itin)
            else false
        )
    }

    val bikeCandidates = remember(candidates) {
        candidates.orEmpty().filter { c ->
            c.routeKey.startsWith("bike_direct") || c.legs.any { it.lineName == "自転車" }
        }
    }

    val activeLeg = itin?.legs?.firstOrNull()
    val totalDistanceMeters = remember(itin) {
        itin?.legs?.sumOf { it.walkMeters }?.coerceAtLeast(0) ?: 0
    }
    val activeProfile = remember(itin) {
        itin?.let { resolveBicycleProfile(it) } ?: BicycleRouteProfile.BALANCED
    }

    // ペース設定に応じた所要時間・到着目安・消費カロリーを算出
    val effectiveSpeedKmh = remember(pacePreset, activeProfile) {
        when (pacePreset) {
            BicyclePacePreset.STANDARD -> activeProfile.speedKmh
            else -> pacePreset.speedKmh
        }
    }
    val estimatedMinutes = remember(totalDistanceMeters, effectiveSpeedKmh, itin) {
        if (totalDistanceMeters > 0) {
            BicycleMetricsHelper.estimateDurationMinutes(totalDistanceMeters, effectiveSpeedKmh)
        } else {
            itin?.let {
                java.time.Duration.between(it.departure, it.arrival).toMinutes().toInt().coerceAtLeast(1)
            } ?: 1
        }
    }
    val estimatedKcal = remember(totalDistanceMeters, effectiveSpeedKmh) {
        BicycleMetricsHelper.estimateCaloriesKcal(totalDistanceMeters, effectiveSpeedKmh)
    }
    val co2SavedGrams = remember(totalDistanceMeters) {
        BicycleMetricsHelper.estimateCo2SavedGrams(totalDistanceMeters)
    }
    val co2SavedLabel = remember(co2SavedGrams) {
        if (co2SavedGrams >= 1000) "-%.1fkg".format(co2SavedGrams / 1000.0) else "-${co2SavedGrams}g"
    }
    val etaTime = remember(estimatedMinutes) {
        LocalDateTime.now().plusMinutes(estimatedMinutes.toLong())
    }

    // ターンバイターン道路案内ステップを生成（ルート切替時のみ計算）
    val roadSteps = remember(itin, originName, destName) {
        val path = activeLeg?.path.orEmpty()
        if (path.size >= 2) {
            RoadTurnByTurnEngine.generateSteps(
                path = path,
                mode = TravelMode.BICYCLE,
                originName = originName,
                destName = destName
            )
        } else {
            emptyList()
        }
    }

    // 生活道路・標識・踏切・スクールゾーン・実測起伏（GSI DEM）をバックグラウンドで統合解析
    var routeAnalysis by remember(itin, roadSteps) { mutableStateOf<BicycleRouteAnalysis?>(null) }
    LaunchedEffect(itin, roadSteps, roadRouter, poiDb) {
        val path = activeLeg?.path.orEmpty()
        if (path.size >= 2 && roadSteps.isNotEmpty()) {
            routeAnalysis = withContext(Dispatchers.IO) {
                BicycleRoadGuidanceEnricher.analyzeRoute(
                    context = context,
                    path = path,
                    rawSteps = roadSteps,
                    roadRouter = roadRouter,
                    poiDb = poiDb
                )
            }
        } else {
            routeAnalysis = null
        }
    }
    val turnCount = remember(roadSteps) {
        roadSteps.count {
            it.maneuver == ManeuverType.TURN_LEFT ||
                it.maneuver == ManeuverType.TURN_RIGHT ||
                it.maneuver == ManeuverType.SLIGHT_LEFT ||
                it.maneuver == ManeuverType.SLIGHT_RIGHT ||
                it.maneuver == ManeuverType.UTURN
        }
    }

    val maxSheetHeight = if (isStepsExpanded) (screenHeightDp * 0.72f).dp else (screenHeightDp * 0.44f).dp

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = maxSheetHeight),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = sheetBg,
        shadowElevation = 14.dp,
        border = BorderStroke(0.8.dp, subtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            // ドラッグハンドル（タップでコンパクト/展開切替）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { isStepsExpanded = !isStepsExpanded }
                    .padding(top = 10.dp, bottom = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(width = 40.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(if (isDark) Color(0xFF475569) else Color(0xFFCBD5E1))
                )
            }

            // ヘッダー：アイブロウ + 出発地→目的地 + 閉じる
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .background(emerald, CircleShape)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = "自転車ルート",
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = originName,
                            color = textSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "  →  ",
                            color = emerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = destName,
                            color = textPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1.3f, fill = false)
                        )
                    }
                }

                if (onSwapOriginDest != null) {
                    Spacer(Modifier.width(6.dp))
                    Surface(
                        onClick = onSwapOriginDest,
                        shape = CircleShape,
                        color = cardBg,
                        border = BorderStroke(0.8.dp, subtleBorder),
                        modifier = Modifier.size(34.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = "⇄",
                                color = textSecondary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(Modifier.width(6.dp))
                Surface(
                    onClick = onClose,
                    shape = CircleShape,
                    color = cardBg,
                    border = BorderStroke(0.8.dp, subtleBorder),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "閉じる",
                            tint = textPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (isSearching && itin == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 28.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.5.dp,
                        color = emerald
                    )
                    Spacer(Modifier.width(12.dp))
                    Text(
                        text = "自転車ルートを探索中…",
                        color = textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            } else if (itin != null) {
                // 1. 3プロファイル比較セレクター（複数候補がある場合）
                if (bikeCandidates.size > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        bikeCandidates.take(3).forEach { candidate ->
                            val profile = resolveBicycleProfile(candidate)
                            val isSelected = candidate === itin || candidate.routeKey == itin.routeKey
                            val candDist = candidate.legs.sumOf { it.walkMeters }
                            val candSpeed = if (pacePreset == BicyclePacePreset.STANDARD) profile.speedKmh else pacePreset.speedKmh
                            val candMin = BicycleMetricsHelper.estimateDurationMinutes(candDist, candSpeed)

                            Surface(
                                onClick = { onSelectCandidate(candidate) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) {
                                    if (isDark) Color(0xFF132A24) else Color(0xFFEAFBF4)
                                } else {
                                    cardBg
                                },
                                border = BorderStroke(
                                    width = if (isSelected) 1.5.dp else 0.8.dp,
                                    color = if (isSelected) emerald else subtleBorder
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp)
                                ) {
                                    Text(
                                        text = profile.badge,
                                        color = if (isSelected) emerald else textSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = profile.label,
                                        color = textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        text = "${candMin}分 · ${formatBicycleDistance(candDist)}",
                                        color = if (isSelected) (if (isDark) Color(0xFF34D399) else Color(0xFF047857)) else textSecondary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                }

                // 2. ルートサマリーカード（テーマ連動）
                val csBike = MaterialTheme.colorScheme
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = csBike.surface,
                    border = BorderStroke(0.85.dp, csBike.outlineVariant.copy(alpha = 0.7f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "約${estimatedMinutes}",
                                    color = csBike.onSurface,
                                    fontSize = 28.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 30.sp
                                )
                                Spacer(Modifier.width(3.dp))
                                Text(
                                    text = "分",
                                    color = csBike.onSurfaceVariant,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(bottom = 3.dp)
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.padding(bottom = 2.dp)) {
                                    Text(
                                        text = formatBicycleDistance(totalDistanceMeters),
                                        color = emerald,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "%02d:%02d 到着予定".format(etaTime.hour, etaTime.minute),
                                        color = csBike.onSurfaceVariant,
                                        fontSize = 11.sp
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = csBike.primaryContainer
                            ) {
                                Text(
                                    text = activeProfile.label,
                                    color = csBike.onPrimaryContainer,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = activeProfile.description,
                            color = csBike.onSurfaceVariant,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        Spacer(Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            BicycleMetricChip(
                                label = "消費カロリー",
                                value = "${estimatedKcal}kcal",
                                modifier = Modifier.weight(1f)
                            )
                            BicycleMetricChip(
                                label = "CO2削減",
                                value = co2SavedLabel,
                                modifier = Modifier.weight(1f)
                            )
                            Surface(
                                onClick = { pacePreset = pacePreset.next() },
                                modifier = Modifier.weight(1.15f),
                                shape = RoundedCornerShape(10.dp),
                                color = csBike.primaryContainer.copy(alpha = 0.7f)
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                ) {
                                    Text(
                                        text = "ペース切替",
                                        color = csBike.primary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1
                                    )
                                    Text(
                                        text = "${pacePreset.label} ${effectiveSpeedKmh.roundToInt()}km/h",
                                        color = csBike.onPrimaryContainer,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(12.dp))

                        // CTA行：自転車ナビ開始（または終了） + オフライン保存
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val ctaBg = if (navigating) Color(0xFFDC2626) else emerald
                            Surface(
                                onClick = {
                                    if (navigating) onStopNavigation?.invoke()
                                    else onStartNavigation?.invoke()
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = ctaBg
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (navigating) {
                                        Text(
                                            text = "■",
                                            color = Color.White,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.PlayArrow,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(7.dp))
                                    Text(
                                        text = if (navigating) "ナビを終了" else "自転車ナビを開始",
                                        color = Color.White,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            Surface(
                                onClick = {
                                    isRouteSavedOffline = OfflineRouteBookmarkRepository.toggleSaveItinerary(
                                        context = context,
                                        originName = originName,
                                        destName = destName,
                                        itin = itin
                                    )
                                },
                                modifier = Modifier.height(44.dp),
                                shape = RoundedCornerShape(14.dp),
                                color = if (isRouteSavedOffline) csBike.primaryContainer else csBike.surfaceVariant.copy(alpha = 0.65f),
                                border = BorderStroke(
                                    0.8.dp,
                                    if (isRouteSavedOffline) csBike.primary else csBike.outlineVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (isRouteSavedOffline) AppIcons.Bookmark else AppIcons.BookmarkOutline,
                                        contentDescription = null,
                                        tint = if (isRouteSavedOffline) csBike.onPrimaryContainer else csBike.onSurfaceVariant,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        text = if (isRouteSavedOffline) "保存済" else "保存",
                                        color = if (isRouteSavedOffline) csBike.onPrimaryContainer else csBike.onSurface,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                // 3. ターンバイターン案内ヘッダー（折りたたみ切替付き）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { isStepsExpanded = !isStepsExpanded }
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (roadSteps.isNotEmpty()) {
                            "道順案内（全${roadSteps.size}区間 · 曲がり角${turnCount}回）"
                        } else {
                            "道順案内"
                        },
                        color = textPrimary,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val chevronRotation by animateFloatAsState(
                            targetValue = if (isStepsExpanded) 180f else 0f,
                            animationSpec = tween(180, easing = FastOutSlowInEasing),
                            label = "bike_steps_chevron"
                        )
                        Text(
                            text = if (isStepsExpanded) "地図を広く" else "道順を見る",
                            color = emerald,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Icon(
                            imageVector = Icons.Default.KeyboardArrowUp,
                            contentDescription = null,
                            tint = emerald,
                            modifier = Modifier
                                .size(18.dp)
                                .rotate(chevronRotation)
                        )
                    }
                }

                // 4. 起伏・道路環境・標識サマリー ＋ ターンバイターン道順リスト（軽量LazyColumn）
                AnimatedVisibility(
                    visible = isStepsExpanded,
                    enter = expandVertically(tween(200, easing = FastOutSlowInEasing)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(160, easing = FastOutSlowInEasing)) + fadeOut(tween(120)),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    val enrichedList = routeAnalysis?.steps
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val analysis = routeAnalysis
                        if (analysis != null && (analysis.elevation != null || analysis.roadClassSharePercent.isNotEmpty() || analysis.signCounts.isNotEmpty())) {
                            item(key = "bike_route_profile_card", contentType = "bike_elevation_summary") {
                                BicycleElevationAndRoadCard(
                                    analysis = analysis,
                                    isDark = isDark,
                                    cardBg = cardBg,
                                    subtleBorder = subtleBorder,
                                    textPrimary = textPrimary,
                                    textSecondary = textSecondary,
                                    emerald = emerald
                                )
                            }
                        }

                        itemsIndexed(
                            items = roadSteps,
                            key = { idx, step -> "${step.stepIndex}_${step.pathIndex}_$idx" },
                            contentType = { _, _ -> "bike_road_step" }
                        ) { index, step ->
                            BicycleRoadStepRow(
                                step = step,
                                enriched = enrichedList?.getOrNull(index),
                                isFirst = index == 0,
                                isLast = index == roadSteps.lastIndex,
                                speedKmh = effectiveSpeedKmh,
                                isDark = isDark,
                                cardBg = cardBg,
                                subtleBorder = subtleBorder,
                                textPrimary = textPrimary,
                                textSecondary = textSecondary,
                                emerald = emerald,
                                accentPrimary = accentPrimary
                            )
                        }
                    }
                }
                if (!isStepsExpanded) {
                    Spacer(Modifier.height(10.dp))
                }
            }
        }
    }
}

@Composable
private fun BicycleMetricChip(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = cs.surfaceVariant.copy(alpha = 0.55f)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        ) {
            Text(
                text = label,
                color = cs.onSurfaceVariant,
                fontSize = 9.5.sp,
                maxLines = 1
            )
            Text(
                text = value,
                color = cs.onSurface,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun BicycleElevationAndRoadCard(
    analysis: BicycleRouteAnalysis,
    isDark: Boolean,
    cardBg: Color,
    subtleBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    emerald: Color
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        border = BorderStroke(0.8.dp, subtleBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 1. 起伏（標高）プロファイル + スパークライン
            val elev = analysis.elevation
            if (elev != null && elev.samples.size >= 2) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(
                            imageVector = AppIcons.Elevation,
                            contentDescription = null,
                            tint = emerald,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "起伏・標高",
                            color = textPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (elev.totalAscentMeters >= 70 || elev.maxGradePercent >= 5.0) {
                                Color(0x22F59E0B)
                            } else {
                                Color(0x2010B981)
                            }
                        ) {
                            Text(
                                text = elev.difficultyLabel,
                                color = if (elev.totalAscentMeters >= 70 || elev.maxGradePercent >= 5.0) {
                                    Color(0xFFD97706)
                                } else {
                                    emerald
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Text(
                        text = "↑${elev.totalAscentMeters}m · ↓${elev.totalDescentMeters}m · 最大${"%.1f".format(abs(elev.maxGradePercent))}%",
                        color = textSecondary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // 標高グラフ（Canvas）
                val lineColor = emerald
                val fillTop = emerald.copy(alpha = if (isDark) 0.35f else 0.24f)
                val fillBot = emerald.copy(alpha = 0.02f)
                val gridColor = subtleBorder.copy(alpha = 0.7f)
                Box(modifier = Modifier.fillMaxWidth()) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp)
                    ) {
                        val samples = elev.samples
                        val minV = samples.minOrNull() ?: 0f
                        val maxV = samples.maxOrNull() ?: 1f
                        val span = (maxV - minV).coerceAtLeast(12f)
                        val w = size.width
                        val h = size.height
                        val padY = 4.dp.toPx()
                        val usableH = (h - padY * 2f).coerceAtLeast(1f)

                        // 基準線
                        drawLine(
                            color = gridColor,
                            start = androidx.compose.ui.geometry.Offset(0f, h - padY),
                            end = androidx.compose.ui.geometry.Offset(w, h - padY),
                            strokeWidth = 1.dp.toPx()
                        )

                        val strokePath = Path()
                        val fillPath = Path()
                        for (i in samples.indices) {
                            val x = if (samples.size <= 1) 0f else (i.toFloat() / (samples.size - 1)) * w
                            val norm = ((samples[i] - minV) / span).coerceIn(0f, 1f)
                            val y = (h - padY) - norm * usableH
                            if (i == 0) {
                                strokePath.moveTo(x, y)
                                fillPath.moveTo(x, h - padY)
                                fillPath.lineTo(x, y)
                            } else {
                                strokePath.lineTo(x, y)
                                fillPath.lineTo(x, y)
                            }
                        }
                        fillPath.lineTo(w, h - padY)
                        fillPath.close()

                        drawPath(
                            path = fillPath,
                            brush = Brush.verticalGradient(listOf(fillTop, fillBot))
                        )
                        drawPath(
                            path = strokePath,
                            color = lineColor,
                            style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                    Text(
                        text = "${elev.minElevationMeters}m〜${elev.maxElevationMeters}m",
                        color = textSecondary,
                        fontSize = 9.sp,
                        modifier = Modifier.align(Alignment.TopEnd)
                    )
                }
            }

            // 2. 道路種別構成（幹線・生活道路・自転車道・細街路など）
            if (analysis.roadClassSharePercent.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    analysis.roadClassSharePercent.entries.take(4).forEach { (env, pct) ->
                        val pillBg = when (env) {
                            RoadEnvironmentType.CYCLEWAY -> Color(0x2010B981)
                            RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.NARROW_ALLEY -> Color(0x203B82F6)
                            RoadEnvironmentType.STAIRS, RoadEnvironmentType.UNPAVED -> Color(0x24F59E0B)
                            else -> if (isDark) Color(0xFF232C3E) else Color(0xFFF1F5F9)
                        }
                        val pillFg = when (env) {
                            RoadEnvironmentType.CYCLEWAY -> emerald
                            RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.NARROW_ALLEY -> if (isDark) Color(0xFF93C5FD) else Color(0xFF1D4ED8)
                            RoadEnvironmentType.STAIRS, RoadEnvironmentType.UNPAVED -> Color(0xFFD97706)
                            else -> textSecondary
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = pillBg
                        ) {
                            Text(
                                text = "${env.shortLabel} ${pct}%",
                                color = pillFg,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // 3. ルート上の標識・注意ポイント集計
            val warningSigns = analysis.signCounts.entries
                .filter { it.key.isWarning }
                .sortedByDescending { it.value }
            if (warningSigns.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    warningSigns.forEach { (kind, count) ->
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isDark) Color(0x26EF4444) else Color(0xFFFEF2F2),
                            border = BorderStroke(0.6.dp, Color(0x55EF4444))
                        ) {
                            Text(
                                text = "${kind.icon} ${kind.label} ×$count",
                                color = if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BicycleRoadStepRow(
    step: RoadNavStep,
    enriched: EnrichedBikeStep?,
    isFirst: Boolean,
    isLast: Boolean,
    speedKmh: Double,
    isDark: Boolean,
    cardBg: Color,
    subtleBorder: Color,
    textPrimary: Color,
    textSecondary: Color,
    emerald: Color,
    accentPrimary: Color
) {
    val (glyph, badgeBg, badgeFg) = when (step.maneuver) {
        ManeuverType.ARRIVE -> Triple("着", accentPrimary.copy(alpha = 0.14f), accentPrimary)
        ManeuverType.TURN_LEFT -> Triple("↰", emerald.copy(alpha = 0.14f), emerald)
        ManeuverType.TURN_RIGHT -> Triple("↱", emerald.copy(alpha = 0.14f), emerald)
        ManeuverType.SLIGHT_LEFT -> Triple("↖", emerald.copy(alpha = 0.12f), emerald)
        ManeuverType.SLIGHT_RIGHT -> Triple("↗", emerald.copy(alpha = 0.12f), emerald)
        ManeuverType.UTURN -> Triple("↶", Color(0x24F59E0B), Color(0xFFD97706))
        ManeuverType.STRAIGHT -> Triple(
            if (isFirst) "発" else "↑",
            if (isDark) Color(0xFF232C3E) else Color(0xFFF1F5F9),
            textSecondary
        )
    }

    val stepTitle = step.instructionTitle.ifBlank { step.headline }.ifBlank { step.turnVerb }
    val stepMin = if (step.segmentDistanceMeters > 0) {
        BicycleMetricsHelper.estimateDurationMinutes(step.segmentDistanceMeters, speedKmh)
    } else {
        0
    }
    val roadEnv = enriched?.roadEnv ?: RoadEnvironmentType.UNKNOWN
    val gradePct = enriched?.gradePercent ?: 0.0
    val signs = enriched?.signs.orEmpty()

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.7.dp, subtleBorder)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(badgeBg),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = glyph,
                    color = badgeFg,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Spacer(Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                val showMetaRow = !step.routeNumber.isNullOrBlank() ||
                    step.roadName.isNotBlank() ||
                    roadEnv != RoadEnvironmentType.UNKNOWN ||
                    abs(gradePct) >= 1.8
                if (showMetaRow) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (!step.routeNumber.isNullOrBlank()) {
                            val badgeColor = if (step.isNationalHighway) Color(0xFF1D4ED8) else Color(0xFF047857)
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = badgeColor
                            ) {
                                Text(
                                    text = step.routeNumber,
                                    color = Color.White,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (roadEnv != RoadEnvironmentType.UNKNOWN && !isLast) {
                            val envColor = when (roadEnv) {
                                RoadEnvironmentType.CYCLEWAY -> Color(0xFF059669)
                                RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.NARROW_ALLEY -> Color(0xFF2563EB)
                                RoadEnvironmentType.STAIRS, RoadEnvironmentType.UNPAVED -> Color(0xFFD97706)
                                RoadEnvironmentType.PEDESTRIAN_GREENWAY -> Color(0xFF0D9488)
                                else -> if (isDark) Color(0xFF475569) else Color(0xFF64748B)
                            }
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = envColor.copy(alpha = 0.16f)
                            ) {
                                Text(
                                    text = roadEnv.shortLabel,
                                    color = if (isDark) envColor.copy(alpha = 0.95f) else envColor,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (abs(gradePct) >= 1.8 && !isLast) {
                            val isUp = gradePct > 0
                            val slopeColor = when {
                                gradePct >= 4.5 -> Color(0xFFDC2626)
                                isUp -> Color(0xFFD97706)
                                gradePct <= -4.5 -> Color(0xFF2563EB)
                                else -> emerald
                            }
                            Surface(
                                shape = RoundedCornerShape(5.dp),
                                color = slopeColor.copy(alpha = 0.15f)
                            ) {
                                Text(
                                    text = if (isUp) "↗ +%.1f%%".format(gradePct) else "↘ %.1f%%".format(gradePct),
                                    color = slopeColor,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                                )
                            }
                        }
                        if (step.roadName.isNotBlank()) {
                            Text(
                                text = step.roadName,
                                color = textSecondary,
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                        }
                    }
                    Spacer(Modifier.height(2.dp))
                }

                Text(
                    text = stepTitle,
                    color = textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (isLast || step.maneuver != ManeuverType.STRAIGHT) FontWeight.Bold else FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                val subHint = enriched?.guidanceHint ?: step.roadDestinationLabel.takeIf { it.isNotBlank() && !isLast }
                if (!subHint.isNullOrBlank() && !isLast) {
                    Text(
                        text = subHint,
                        color = textSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (signs.isNotEmpty() && !isLast) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        signs.forEach { sign ->
                            val isWarn = sign.kind.isWarning
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (isWarn) {
                                    if (isDark) Color(0x28EF4444) else Color(0xFFFEF2F2)
                                } else {
                                    if (isDark) Color(0xFF222B3B) else Color(0xFFF1F5F9)
                                },
                                border = if (isWarn) BorderStroke(0.5.dp, Color(0x55EF4444)) else null
                            ) {
                                Text(
                                    text = sign.displayText,
                                    color = if (isWarn) {
                                        if (isDark) Color(0xFFFCA5A5) else Color(0xFFB91C1C)
                                    } else {
                                        textSecondary
                                    },
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }

            if (step.segmentDistanceMeters > 0) {
                Spacer(Modifier.width(8.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = formatBicycleDistance(step.segmentDistanceMeters),
                        color = textPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (stepMin > 0) {
                        Text(
                            text = "約${stepMin}分",
                            color = textSecondary,
                            fontSize = 10.sp
                        )
                    }
                }
            }
        }
    }
}

/**
 * 自転車ナビ実行中のリアルタイム道路環境・勾配・標識アラートストリップ
 * 現在の走行区間（生活道路・自転車道・細街路・階段）や急勾配、一時停止・踏切・スクールゾーンを即時表示する
 */
@Composable
fun BicycleLiveRoadAlertStrip(
    activeStep: EnrichedBikeStep,
    modifier: Modifier = Modifier
) {
    val hasEnv = activeStep.roadEnv != RoadEnvironmentType.UNKNOWN
    val hasGrade = abs(activeStep.gradePercent) >= 1.8
    val hasSigns = activeStep.signs.isNotEmpty()
    if (!hasEnv && !hasGrade && !hasSigns) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasEnv) {
            val envBg = when (activeStep.roadEnv) {
                RoadEnvironmentType.CYCLEWAY -> Color(0xFF065F46)
                RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.NARROW_ALLEY -> Color(0xFF1E3A8A)
                RoadEnvironmentType.STAIRS, RoadEnvironmentType.UNPAVED -> Color(0xFF92400E)
                else -> Color(0xFF1F2937)
            }
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = envBg,
                border = BorderStroke(0.7.dp, Color.White.copy(alpha = 0.18f))
            ) {
                Text(
                    text = activeStep.roadEnv.label,
                    color = Color(0xFFF8FAFC),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        if (hasGrade) {
            val isUp = activeStep.gradePercent > 0
            val slopeBg = when {
                activeStep.gradePercent >= 4.5 -> Color(0xFF991B1B)
                isUp -> Color(0xFF92400E)
                activeStep.gradePercent <= -4.5 -> Color(0xFF1D4ED8)
                else -> Color(0xFF065F46)
            }
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = slopeBg
            ) {
                Text(
                    text = if (isUp) "↗ 上り +%.1f%%".format(activeStep.gradePercent) else "↘ 下り %.1f%%".format(activeStep.gradePercent),
                    color = Color.White,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }

        activeStep.signs.forEach { sign ->
            val bg = if (sign.kind.isWarning) Color(0xFF7F1D1D) else Color(0xFF1E293B)
            val border = if (sign.kind.isWarning) Color(0xFFF87171) else Color(0xFF475569)
            Surface(
                shape = RoundedCornerShape(9.dp),
                color = bg,
                border = BorderStroke(0.7.dp, border)
            ) {
                Text(
                    text = sign.displayText,
                    color = Color(0xFFFEF2F2),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
        }
    }
}
