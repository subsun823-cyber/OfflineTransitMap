package com.example.offlinetransitmap

import android.location.Location
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import java.time.Duration
import java.time.LocalDateTime

// 現在地から目標までの、地図に引く点線(GeoJSON)
fun navLineGeoJson(loc: Location?, g: Guidance?): String? {
    val lat = g?.targetLat ?: return null
    val lon = g.targetLon ?: return null
    if (loc == null) return null
    return "{\"type\":\"Feature\",\"properties\":{},\"geometry\":{\"type\":\"LineString\"," +
            "\"coordinates\":[[${loc.longitude},${loc.latitude}],[$lon,$lat]]}}"
}

private fun distLabel(m: Int): String =
    if (m >= 1000) String.format("%.1f km", m / 1000.0) else "$m m"

// Google Maps / カーナビ風のターンバイターン案内アイコン
@Composable
fun ManeuverIcon(maneuver: ManeuverType, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(56.dp)) {
        val w = size.width
        val h = size.height
        val strokeW = 6.5.dp.toPx()
        val arrowSize = 13.dp.toPx()

        when (maneuver) {
            ManeuverType.STRAIGHT -> {
                drawLine(
                    color = Color.White,
                    start = Offset(w * 0.5f, h * 0.88f),
                    end = Offset(w * 0.5f, h * 0.28f),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
                val head = Path().apply {
                    moveTo(w * 0.5f, h * 0.12f)
                    lineTo(w * 0.5f - arrowSize, h * 0.12f + arrowSize * 1.3f)
                    lineTo(w * 0.5f + arrowSize, h * 0.12f + arrowSize * 1.3f)
                    close()
                }
                drawPath(head, Color.White)
            }
            ManeuverType.TURN_RIGHT -> {
                val path = Path().apply {
                    moveTo(w * 0.32f, h * 0.85f)
                    lineTo(w * 0.32f, h * 0.48f)
                    quadraticTo(w * 0.32f, h * 0.35f, w * 0.46f, h * 0.35f)
                    lineTo(w * 0.70f, h * 0.35f)
                }
                drawPath(path, Color.White, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                val head = Path().apply {
                    moveTo(w * 0.88f, h * 0.35f)
                    lineTo(w * 0.88f - arrowSize * 1.3f, h * 0.35f - arrowSize)
                    lineTo(w * 0.88f - arrowSize * 1.3f, h * 0.35f + arrowSize)
                    close()
                }
                drawPath(head, Color.White)
            }
            ManeuverType.TURN_LEFT -> {
                val path = Path().apply {
                    moveTo(w * 0.68f, h * 0.85f)
                    lineTo(w * 0.68f, h * 0.48f)
                    quadraticTo(w * 0.68f, h * 0.35f, w * 0.54f, h * 0.35f)
                    lineTo(w * 0.30f, h * 0.35f)
                }
                drawPath(path, Color.White, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                val head = Path().apply {
                    moveTo(w * 0.12f, h * 0.35f)
                    lineTo(w * 0.12f + arrowSize * 1.3f, h * 0.35f - arrowSize)
                    lineTo(w * 0.12f + arrowSize * 1.3f, h * 0.35f + arrowSize)
                    close()
                }
                drawPath(head, Color.White)
            }
            ManeuverType.SLIGHT_RIGHT -> {
                val path = Path().apply {
                    moveTo(w * 0.36f, h * 0.85f)
                    lineTo(w * 0.36f, h * 0.58f)
                    quadraticTo(w * 0.38f, h * 0.46f, w * 0.50f, h * 0.40f)
                    lineTo(w * 0.68f, h * 0.30f)
                }
                drawPath(path, Color.White, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                rotate(degrees = 50f, pivot = Offset(w * 0.78f, h * 0.22f)) {
                    val head = Path().apply {
                        val px = w * 0.78f
                        val py = h * 0.22f
                        moveTo(px, py - arrowSize * 0.8f)
                        lineTo(px - arrowSize, py + arrowSize)
                        lineTo(px + arrowSize, py + arrowSize)
                        close()
                    }
                    drawPath(head, Color.White)
                }
            }
            ManeuverType.SLIGHT_LEFT -> {
                val path = Path().apply {
                    moveTo(w * 0.64f, h * 0.85f)
                    lineTo(w * 0.64f, h * 0.58f)
                    quadraticTo(w * 0.62f, h * 0.46f, w * 0.50f, h * 0.40f)
                    lineTo(w * 0.32f, h * 0.30f)
                }
                drawPath(path, Color.White, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                rotate(degrees = -50f, pivot = Offset(w * 0.22f, h * 0.22f)) {
                    val head = Path().apply {
                        val px = w * 0.22f
                        val py = h * 0.22f
                        moveTo(px, py - arrowSize * 0.8f)
                        lineTo(px - arrowSize, py + arrowSize)
                        lineTo(px + arrowSize, py + arrowSize)
                        close()
                    }
                    drawPath(head, Color.White)
                }
            }
            ManeuverType.UTURN -> {
                val path = Path().apply {
                    moveTo(w * 0.68f, h * 0.85f)
                    lineTo(w * 0.68f, h * 0.45f)
                    quadraticTo(w * 0.68f, h * 0.22f, w * 0.50f, h * 0.22f)
                    quadraticTo(w * 0.32f, h * 0.22f, w * 0.32f, h * 0.45f)
                    lineTo(w * 0.32f, h * 0.60f)
                }
                drawPath(path, Color.White, style = Stroke(width = strokeW, cap = StrokeCap.Round, join = StrokeJoin.Round))
                val head = Path().apply {
                    moveTo(w * 0.32f, h * 0.76f)
                    lineTo(w * 0.32f - arrowSize, h * 0.76f - arrowSize * 1.3f)
                    lineTo(w * 0.32f + arrowSize, h * 0.76f - arrowSize * 1.3f)
                    close()
                }
                drawPath(head, Color.White)
            }
            ManeuverType.ARRIVE -> {
                drawCircle(Color.White, radius = w * 0.32f, center = Offset(w * 0.5f, h * 0.5f), style = Stroke(width = strokeW))
                drawCircle(Color(0xFF00E5FF), radius = w * 0.14f, center = Offset(w * 0.5f, h * 0.5f))
            }
        }
    }
}

// 車のナビを彷彿とさせるデジタル＋アナログ円形速度計
@Composable
fun CarSpeedometer(
    speedKmh: Float,
    hasGps: Boolean,
    modifier: Modifier = Modifier
) {
    val animatedSpeed by animateFloatAsState(
        targetValue = if (speedKmh < 0.8f) 0f else speedKmh.coerceAtLeast(0f),
        animationSpec = tween(durationMillis = 950, easing = LinearOutSlowInEasing),
        label = "SpeedometerAnim"
    )

    // スピードに応じた最大スケール (通常時は45km/h、速度が上がると100km/hへ自動拡大)
    val maxScale = if (animatedSpeed > 40f) 100f else 45f
    val fraction = (animatedSpeed / maxScale).coerceIn(0f, 1f)

    Card(
        modifier = modifier.size(92.dp),
        shape = CircleShape,
        colors = CardDefaults.cardColors(containerColor = Color(0xF2080E1A)),
        border = BorderStroke(
            1.5.dp,
            Brush.sweepGradient(
                listOf(
                    Color(0x3300E5FF),
                    Color(0x5500E676),
                    Color(0x3300E5FF),
                    Color(0x2238BDF8)
                )
            )
        )
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val center = Offset(w / 2f, h / 2f)
                val strokeWidth = 5.5.dp.toPx()
                val radius = (w / 2f) - strokeWidth / 2f - 5.dp.toPx()

                // メーター背景円弧 (150°から240°のスイープ = 390°/30°)
                drawArc(
                    color = Color(0x2238BDF8),
                    startAngle = 150f,
                    sweepAngle = 240f,
                    useCenter = false,
                    topLeft = Offset(center.x - radius, center.y - radius),
                    size = Size(radius * 2, radius * 2),
                    style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                )

                // 目盛り線 (8分割)
                val tickCount = 8
                val tickInnerR = radius - 4.dp.toPx()
                val tickOuterR = radius + 2.dp.toPx()
                for (i in 0..tickCount) {
                    val deg = 150.0 + (i.toDouble() / tickCount.toDouble()) * 240.0
                    val rad = Math.toRadians(deg)
                    val p1 = Offset(
                        (center.x + tickInnerR * cos(rad)).toFloat(),
                        (center.y + tickInnerR * sin(rad)).toFloat()
                    )
                    val p2 = Offset(
                        (center.x + tickOuterR * cos(rad)).toFloat(),
                        (center.y + tickOuterR * sin(rad)).toFloat()
                    )
                    val isMajor = (i == 0 || i == tickCount / 2 || i == tickCount)
                    drawLine(
                        color = if (isMajor) Color(0x6600E5FF) else Color(0x3394A3B8),
                        start = p1,
                        end = p2,
                        strokeWidth = if (isMajor) 1.5.dp.toPx() else 1.dp.toPx()
                    )
                }

                // アクティブ速度円弧
                val activeSweep = fraction * 240f
                if (activeSweep > 0.5f) {
                    val arcBrush = Brush.sweepGradient(
                        0.0f to Color(0xFF00E5FF),
                        0.5f to Color(0xFF00E676),
                        0.85f to Color(0xFFFF9100),
                        1.0f to Color(0xFFFF1744),
                        center = center
                    )
                    drawArc(
                        brush = arcBrush,
                        startAngle = 150f,
                        sweepAngle = activeSweep,
                        useCenter = false,
                        topLeft = Offset(center.x - radius, center.y - radius),
                        size = Size(radius * 2, radius * 2),
                        style = Stroke(width = strokeWidth, cap = StrokeCap.Round)
                    )

                    // 先端のネオン発光ポインタ
                    val tipRad = Math.toRadians((150f + activeSweep).toDouble())
                    val tipX = (center.x + radius * cos(tipRad)).toFloat()
                    val tipY = (center.y + radius * sin(tipRad)).toFloat()
                    drawCircle(
                        color = Color(0x8800E5FF),
                        radius = 5.dp.toPx(),
                        center = Offset(tipX, tipY)
                    )
                    drawCircle(
                        color = Color.White,
                        radius = 2.dp.toPx(),
                        center = Offset(tipX, tipY)
                    )
                }
            }

            // 中央のデジタル数値と単位
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                // GPS状態
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(bottom = 1.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .background(
                                color = if (hasGps) Color(0xFF00E676) else Color(0xFF64748B),
                                shape = CircleShape
                            )
                    )
                    Spacer(Modifier.width(3.dp))
                    Text(
                        text = if (hasGps) "GPS" else "--",
                        color = Color(0xFF80D8FF),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                // 速度数字
                val displaySpeed = animatedSpeed.roundToInt()
                Text(
                    text = "$displaySpeed",
                    color = Color.White,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Black,
                    lineHeight = 28.sp
                )

                // 単位
                Text(
                    text = "km/h",
                    color = Color(0xFF00E5FF),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.5.sp
                )
            }
        }
    }
}

// 車のナビを彷彿とさせる方位コンパスバッジ
@Composable
fun CompassBadge(bearing: Double, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.size(44.dp),
        shape = CircleShape,
        colors = CardDefaults.cardColors(containerColor = Color(0xF2080E1A)),
        border = BorderStroke(1.dp, Color(0x3338BDF8))
    ) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.size(32.dp)) {
                val w = size.width
                val h = size.height
                val center = Offset(w / 2f, h / 2f)

                // 外周サークル
                drawCircle(color = Color(0x2238BDF8), radius = w / 2f, style = Stroke(width = 1.dp.toPx()))

                // 地図方位に応じて回転する羅針盤ニードル
                rotate(degrees = -bearing.toFloat(), pivot = center) {
                    // 北(赤)
                    val northPath = Path().apply {
                        moveTo(center.x, center.y - h * 0.42f)
                        lineTo(center.x + w * 0.16f, center.y)
                        lineTo(center.x - w * 0.16f, center.y)
                        close()
                    }
                    drawPath(northPath, Color(0xFFEF4444))

                    // 南(白/銀)
                    val southPath = Path().apply {
                        moveTo(center.x, center.y + h * 0.42f)
                        lineTo(center.x + w * 0.16f, center.y)
                        lineTo(center.x - w * 0.16f, center.y)
                        close()
                    }
                    drawPath(southPath, Color(0xFFCBD5E1))

                    // センターピン
                    drawCircle(Color.White, radius = 2.dp.toPx(), center = center)
                }
            }
        }
    }
}

// Googleマップ風の都道府県道（青六角形）・国道（青おにぎり型）番号バッジ
@Composable
fun RoadRouteNumberShield(
    routeNumber: String,
    isNational: Boolean = false,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(23.dp)
            .widthIn(min = 30.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                if (isNational) {
                    // 国道のおにぎり型シールド
                    moveTo(w * 0.12f, h * 0.10f)
                    lineTo(w * 0.88f, h * 0.10f)
                    quadraticTo(w * 0.98f, h * 0.12f, w * 0.92f, h * 0.45f)
                    lineTo(w * 0.58f, h * 0.92f)
                    quadraticTo(w * 0.50f, h * 1.00f, w * 0.42f, h * 0.92f)
                    lineTo(w * 0.08f, h * 0.45f)
                    quadraticTo(w * 0.02f, h * 0.12f, w * 0.12f, h * 0.10f)
                    close()
                } else {
                    // 都道府県道の六角形ヘキサゴン（Googleマップ完全準拠）
                    val sideInset = w * 0.20f
                    moveTo(sideInset, 1.dp.toPx())
                    lineTo(w - sideInset, 1.dp.toPx())
                    lineTo(w - 1.dp.toPx(), h * 0.5f)
                    lineTo(w - sideInset, h - 1.dp.toPx())
                    lineTo(sideInset, h - 1.dp.toPx())
                    lineTo(1.dp.toPx(), h * 0.5f)
                    close()
                }
            }
            drawPath(
                path = path,
                color = if (isNational) Color(0xFF1E40AF) else Color(0xFF2563EB)
            )
            drawPath(
                path = path,
                color = Color.White.copy(alpha = 0.92f),
                style = Stroke(width = 1.4.dp.toPx(), join = StrokeJoin.Round)
            )
        }
        Text(
            text = routeNumber,
            color = Color.White,
            fontSize = 11.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp),
            style = TextStyle(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

// 上部ターンバイターン案内カード (Googleマップ風: 距離 / 交差点名 / [521] 陣馬街道へ)
@Composable
internal fun TopManeuverCard(
    guidance: Guidance?,
    itinerary: Itinerary? = NavigationState.itinerary,
    location: Location? = NavigationState.location,
    remainingPath: List<Pair<Double, Double>>? = NavigationState.remainingPath,
    modifier: Modifier = Modifier
) {
    val isRoadMode = guidance == null || guidance.kind == GuidanceKind.WALK || guidance.kind == GuidanceKind.BICYCLE
    val liveRoad = remember(itinerary, location?.latitude, location?.longitude, remainingPath, guidance?.kind) {
        if (isRoadMode) {
            val m = if (guidance?.kind == GuidanceKind.BICYCLE) TravelMode.BICYCLE else TravelMode.WALK
            RoadTurnByTurnEngine.resolveLiveState(itinerary, location, remainingPath, m)
        } else null
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xF21B222C)),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(0.8.dp, Color(0x33CBD5E1)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val isRerouting = NavigationState.isRerouting

                Box(
                    modifier = Modifier.size(54.dp),
                    contentAlignment = Alignment.Center
                ) {
                    if (isRerouting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = Color.White,
                            strokeWidth = 2.5.dp
                        )
                    } else if (liveRoad != null) {
                        ManeuverIcon(liveRoad.primaryManeuver, modifier = Modifier.size(50.dp))
                    } else {
                        when (guidance?.kind) {
                            GuidanceKind.WALK, GuidanceKind.BICYCLE -> {
                                ManeuverIcon(guidance.maneuver, modifier = Modifier.size(48.dp))
                            }
                            GuidanceKind.WAIT -> Text("待", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            GuidanceKind.RIDE -> Text("乗", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                            else -> Text("着", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    if (isRerouting) {
                        Text(
                            text = "ルートを再計算中…",
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "現在地から経路を更新しています",
                            color = Color(0xFFCBD5E1),
                            fontSize = 12.5.sp
                        )
                    } else if (liveRoad != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = distLabel(liveRoad.distanceToNextTurnMeters),
                                color = Color(0xFFE2E8F0),
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Surface(
                                color = Color(0xFF283548),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Text(
                                    text = liveRoad.primaryTurnVerb,
                                    color = Color(0xFF93C5FD),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Spacer(Modifier.height(3.dp))

                        // 2段目: 交差点名・ランドマーク名 (例: 川原宿)
                        Text(
                            text = liveRoad.primaryHeadline,
                            color = Color.White,
                            fontSize = 25.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 28.sp
                        )

                        Spacer(Modifier.height(5.dp))

                        // 3段目: 六角形道路番号バッジ [521] ＋ 進む道路名 (例: 陣馬街道へ)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp)
                        ) {
                            if (!liveRoad.targetRouteNumber.isNullOrBlank()) {
                                RoadRouteNumberShield(
                                    routeNumber = liveRoad.targetRouteNumber,
                                    isNational = liveRoad.targetIsNational
                                )
                            }
                            Text(
                                text = liveRoad.targetRoadName,
                                color = Color(0xFFE2E8F0),
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = guidance?.title ?: "案内を準備しています",
                            color = Color.White,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        )
                        if (guidance != null && guidance.subtitle.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = guidance.subtitle,
                                color = Color(0xFF94A3B8),
                                fontSize = 13.sp
                            )
                        }
                    }
                }
            }
        }

        // 下段の「その先」予告カプセル
        val nextCapsuleText = liveRoad?.secondaryNextStepText ?: guidance?.next.orEmpty()
        if (nextCapsuleText.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Surface(
                color = Color(0xE60F172A),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, Color(0x3338BDF8)),
                modifier = Modifier.padding(start = 4.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "➜",
                        color = Color(0xFF00E5FF),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = nextCapsuleText,
                        color = Color(0xFFE2E8F0),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

// 現在地から最終目的地までの残り総距離(m)をリアルタイム計算
fun calcRealtimeRemainingMeters(
    location: Location?,
    remainingPath: List<Pair<Double, Double>>?,
    itinerary: Itinerary?,
    guidance: Guidance?
): Int {
    guidance?.remainingRoadMeters?.takeIf { it > 0 }?.let { return it }

    if (!remainingPath.isNullOrEmpty() && remainingPath.size >= 2) {
        var sum = 0
        for (i in 0 until remainingPath.size - 1) {
            sum += calcDistanceMeters(
                remainingPath[i].first, remainingPath[i].second,
                remainingPath[i + 1].first, remainingPath[i + 1].second
            )
        }
        if (sum > 0) return sum
    }

    val legs = itinerary?.legs ?: return guidance?.distanceMeters ?: 0
    val allPts = legs.flatMap { it.path }
    if (allPts.size >= 2) {
        val startIdx = if (location != null) {
            findClosestSegment(location.latitude, location.longitude, allPts).first
        } else 0
        var sum = 0
        if (location != null && startIdx < allPts.size) {
            sum += calcDistanceMeters(
                location.latitude, location.longitude,
                allPts[startIdx].first, allPts[startIdx].second
            )
        }
        for (i in startIdx until allPts.size - 1) {
            sum += calcDistanceMeters(
                allPts[i].first, allPts[i].second,
                allPts[i + 1].first, allPts[i + 1].second
            )
        }
        return sum
    }
    return guidance?.distanceMeters ?: 0
}

// 下部ナビゲーションダッシュボード (Googleマップ風の上スワイプ展開対応)
@Composable
private fun BottomNavigationDashboard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location?,
    remainingPath: List<Pair<Double, Double>>?,
    mapBearing: Double,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    var dragAccumulated by remember { mutableFloatStateOf(0f) }
    val remainingMeters = remember(location?.latitude, location?.longitude, remainingPath, itinerary, guidance) {
        calcRealtimeRemainingMeters(location, remainingPath, itinerary, guidance)
    }

    BackHandler(enabled = isExpanded) {
        onExpandedChange(false)
    }

    Surface(
        color = Color(0xF5111827),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        border = BorderStroke(0.8.dp, Color(0x2E94A3B8)),
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulated = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulated += dragAmount
                    },
                    onDragEnd = {
                        if (dragAccumulated < -35f) {
                            onExpandedChange(true)
                        } else if (dragAccumulated > 35f) {
                            onExpandedChange(false)
                        }
                        dragAccumulated = 0f
                    }
                )
            }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // スワイプハンドルバー
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!isExpanded) }
                    .padding(top = 6.dp, bottom = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!isExpanded) }
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左: 終了ボタン
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(Color(0x2AEF4444), CircleShape)
                        .border(1.2.dp, Color(0x66EF4444), CircleShape)
                        .clickable(onClick = onStop),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = Color(0xFFFF6B6B), fontSize = 20.sp, fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.weight(1f))

                // 中央: 所要時間・残り距離・到着予定時刻
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (guidance != null) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            if (guidance.remainingMinutes >= 60) {
                                val h = guidance.remainingMinutes / 60
                                val m = guidance.remainingMinutes % 60
                                Text(
                                    text = "$h",
                                    color = Color(0xFF00E676),
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Black,
                                    lineHeight = 34.sp
                                )
                                Text(
                                    text = " 時間",
                                    color = Color(0xFF00E676),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 4.dp, end = 2.dp)
                                )
                                if (m > 0) {
                                    Text(
                                        text = "$m",
                                        color = Color(0xFF00E676),
                                        fontSize = 34.sp,
                                        fontWeight = FontWeight.Black,
                                        lineHeight = 34.sp
                                    )
                                    Text(
                                        text = " 分",
                                        color = Color(0xFF00E676),
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(bottom = 4.dp)
                                    )
                                }
                            } else {
                                Text(
                                    text = "${guidance.remainingMinutes}",
                                    color = Color(0xFF00E676),
                                    fontSize = 34.sp,
                                    fontWeight = FontWeight.Black,
                                    lineHeight = 34.sp
                                )
                                Text(
                                    text = " 分",
                                    color = Color(0xFF00E676),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                            if (remainingMeters > 0) {
                                Text(
                                    text = " · ${distLabel(remainingMeters)}",
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 4.dp, start = 4.dp)
                                )
                            }
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "到着 ${hm(guidance.arrival)}",
                                color = Color(0xFF94A3B8),
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            val modeIcon = if (guidance.kind == GuidanceKind.BICYCLE) " 🚲" else " 🚶"
                            Text(
                                text = modeIcon,
                                fontSize = 13.sp
                            )
                        }
                    } else {
                        Text("案内を準備中…", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Spacer(Modifier.weight(1f))

                // 右: デジタルコンパス
                CompassBadge(bearing = mapBearing)
            }

            // 自転車ナビ専用: リアルタイム・サイクルコンピュータ（速度計・走行距離・消費カロリー・巡航ペース切替）
            val isBikeNav = guidance?.kind == GuidanceKind.BICYCLE ||
                itinerary?.routeKey?.startsWith("bike_direct") == true ||
                itinerary?.legs?.any { it.lineName == "自転車" } == true
            if (isBikeNav) {
                val navContext = LocalContext.current
                var bikePacePreset by remember { mutableStateOf(BicyclePacePreset.STANDARD) }
                val liveSpeedKmh = if (location != null && location.hasSpeed()) {
                    (location.speed * 3.6f).coerceIn(0f, 99.9f)
                } else 0f
                val totalPlannedMeters = remember(itinerary) {
                    itinerary?.legs?.sumOf { it.walkMeters } ?: 0
                }
                val tripMeters = (totalPlannedMeters - remainingMeters).coerceAtLeast(0)

                // 自転車ナビ中の生活道路・標識・起伏リアルタイム解析（ルート開始時にバックグラウンドで1回だけ計算）
                var bikeAnalysis by remember(itinerary) { mutableStateOf<BicycleRouteAnalysis?>(null) }
                LaunchedEffect(itinerary) {
                    val leg = itinerary?.legs?.firstOrNull()
                    val path = leg?.path.orEmpty()
                    if (path.size >= 2) {
                        bikeAnalysis = withContext(Dispatchers.IO) {
                            val steps = RoadTurnByTurnEngine.generateSteps(
                                path = path,
                                mode = TravelMode.BICYCLE,
                                originName = "出発地",
                                destName = "目的地"
                            )
                            BicycleRoadGuidanceEnricher.analyzeRoute(
                                context = navContext,
                                path = path,
                                rawSteps = steps,
                                roadRouter = RoadRouter.open(navContext),
                                poiDb = PoiDatabase.open(navContext)?.db
                            )
                        }
                    } else {
                        bikeAnalysis = null
                    }
                }

                val activeBikeStep = remember(bikeAnalysis, tripMeters) {
                    val steps = bikeAnalysis?.steps.orEmpty()
                    if (steps.isEmpty()) null
                    else steps.lastOrNull { it.step.distanceFromStartMeters <= tripMeters + 40 } ?: steps.first()
                }
                if (activeBikeStep != null) {
                    Spacer(Modifier.height(8.dp))
                    BicycleLiveRoadAlertStrip(activeStep = activeBikeStep)
                }

                Spacer(Modifier.height(10.dp))
                BicycleCycleComputerBar(
                    currentSpeedKmh = liveSpeedKmh,
                    tripMeters = tripMeters,
                    remainingMeters = remainingMeters,
                    pacePreset = bikePacePreset,
                    onTogglePace = { bikePacePreset = bikePacePreset.next() }
                )
            }

            // 上スワイプ展開時の経路＆距離詳細シート
            AnimatedVisibility(
                visible = isExpanded && itinerary != null,
                enter = expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
                exit = shrinkVertically(animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(150))
            ) {
                if (itinerary != null) {
                    NavExpandedRouteSheetContent(
                        itinerary = itinerary,
                        guidance = guidance,
                        location = location,
                        remainingMeters = remainingMeters,
                        onCloseSheet = { onExpandedChange(false) }
                    )
                }
            }
        }
    }
}

// 駅名から英語表記を生成
private fun stationNameToRomaji(name: String): String {
    val clean = name.removeSuffix("駅").trim()
    val dict = mapOf(
        "新宿" to "Shinjuku", "東京" to "Tokyo", "渋谷" to "Shibuya", "池袋" to "Ikebukuro",
        "上野" to "Ueno", "品川" to "Shinagawa", "秋葉原" to "Akihabara", "立川" to "Tachikawa",
        "八王子" to "Hachioji", "高尾" to "Takao", "吉祥寺" to "Kichijoji", "三鷹" to "Mitaka",
        "中野" to "Nakano", "荻窪" to "Ogikubo", "国分寺" to "Kokubunji", "武蔵小金井" to "Musashi-Koganei",
        "横浜" to "Yokohama", "大宮" to "Omiya", "川崎" to "Kawasaki", "町田" to "Machida",
        "高尾山口" to "Takaosanguchi", "調布" to "Chofu", "府中" to "Fuchu", "橋本" to "Hashimoto"
    )
    return dict[clean] ?: clean
}

// 路線バス車内LCDモニター風案内表示トップカード（BusLcdMonitorCard へ委譲）
@Composable
internal fun BusMonitorTopCard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location?,
    modifier: Modifier = Modifier,
    testPhaseOverride: TrainLcdPhase? = null,
    testStopIndexOverride: Int? = null
) {
    BusLcdMonitorCard(
        guidance = guidance,
        itinerary = itinerary,
        location = location,
        modifier = modifier,
        testPhaseOverride = testPhaseOverride,
        testStopIndexOverride = testStopIndexOverride
    )
}

// 電車の車内LCD案内表示（トレインビジョン / LCD Studio準拠）トップカード
@Composable
private fun TrainLcdTopCard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location? = null,
    introAnimationEnabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    TrainLcdMonitorCard(
        guidance = guidance,
        itinerary = itinerary,
        location = location,
        introAnimationEnabled = introAnimationEnabled,
        modifier = modifier
    )
}

// 電車の運転台風・デジタルATC速度計＆マスコン計器
@Composable
private fun TrainCabSpeedometer(
    speedKmh: Float,
    hasGps: Boolean,
    guidance: Guidance?,
    itinerary: Itinerary?,
    modifier: Modifier = Modifier
) {
    val legs = itinerary?.legs ?: emptyList()
    val now = LocalDateTime.now()
    val trainLeg = legs.firstOrNull { leg ->
        !leg.isWalk && leg.lineName != "自転車" &&
        (leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(2)))
    } ?: legs.firstOrNull { !it.isWalk && it.lineName != "自転車" }
    val isBus = isBusTransitLeg(trainLeg)
    val trainType = trainLeg?.trainType?.ifBlank { if (isBus) "路線バス" else "快速" } ?: (if (isBus) "路線バス" else "快速")

    val targetCleanSpeed = if (speedKmh < 0.8f) 0f else speedKmh.coerceAtLeast(0f)

    // 前回の目標速度との差分から加減速トレンド（力行・定速・惰行・制動ブレーキ）を判定
    var prevTargetSpeed by remember { mutableFloatStateOf(targetCleanSpeed) }
    var speedDeltaKmh by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(targetCleanSpeed) {
        val diff = targetCleanSpeed - prevTargetSpeed
        if (kotlin.math.abs(diff) >= 0.3f || targetCleanSpeed == 0f) {
            speedDeltaKmh = diff
            prevTargetSpeed = targetCleanSpeed
        }
    }

    // GPSの更新間隔(約1秒)を切れ目なく繋ぎ、実車のTIMS/MON運転台モニターのように1km/h刻みで滑らかに追従させる
    val animatedSpeed by animateFloatAsState(
        targetValue = targetCleanSpeed,
        animationSpec = tween(durationMillis = 950, easing = LinearOutSlowInEasing),
        label = "trainSpeedAnimation"
    )

    // ノッチ・運転ステータス判定 (加減速トレンド連動のリアルな力行・定速・惰行・制動表示)
    val notchText: String
    val notchColor: Color
    if (isBus) {
        when {
            animatedSpeed < 2.0f -> {
                notchText = "停車中"
                notchColor = Color(0xFF94A3B8)
            }
            speedDeltaKmh <= -2.5f -> {
                notchText = "減速・制動"
                notchColor = Color(0xFFFFB74D)
            }
            animatedSpeed in 2.0f..45f -> {
                notchText = "一般走行"
                notchColor = Color(0xFF00E676)
            }
            else -> {
                notchText = "定速走行"
                notchColor = Color(0xFF00E5FF)
            }
        }
    } else {
        when {
            animatedSpeed < 1.5f -> {
                notchText = "停車"
                notchColor = Color(0xFF94A3B8)
            }
            speedDeltaKmh <= -4.5f -> {
                notchText = "制動 B4"
                notchColor = Color(0xFFFF5252)
            }
            speedDeltaKmh <= -1.5f -> {
                notchText = "制動 B2"
                notchColor = Color(0xFFFFB74D)
            }
            speedDeltaKmh >= 3.0f -> {
                notchText = if (animatedSpeed < 35f) "力行 P2" else "力行 P4"
                notchColor = Color(0xFF00E676)
            }
            speedDeltaKmh >= 0.8f -> {
                notchText = if (animatedSpeed < 45f) "力行 P2" else "力行 P3"
                notchColor = Color(0xFF00E676)
            }
            animatedSpeed >= 95f -> {
                notchText = "高速巡航"
                notchColor = Color(0xFFFF9100)
            }
            animatedSpeed >= 65f -> {
                notchText = "定速"
                notchColor = Color(0xFF00E5FF)
            }
            else -> {
                notchText = "惰行"
                notchColor = Color(0xFF38BDF8)
            }
        }
    }

    Card(
        modifier = modifier.size(width = 120.dp, height = 108.dp),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xF218202E)),
        border = BorderStroke(0.8.dp, Color(0xFF384350))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(8.dp),
            verticalArrangement = Arrangement.SpaceBetween,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 上部: ATC / 信号現示バー
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(if (hasGps) Color(0xFF34D399) else Color.Gray, CircleShape)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(text = if (isBus) "GPS速度" else "ATC 100", color = Color(0xFF94A3B8), fontSize = 9.sp, fontWeight = FontWeight.Medium)
                }

                val badgeAccent = if (isBus) Color(0xFF0EA5E9) else Color(0xFFF15A22)
                Surface(
                    color = badgeAccent.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(3.dp),
                    border = BorderStroke(0.6.dp, badgeAccent.copy(alpha = 0.65f))
                ) {
                    Text(
                        text = trainType,
                        color = if (isBus) Color(0xFFBAE6FD) else Color(0xFFFFCCBC),
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 0.dp)
                    )
                }
            }

            // 中央: 速度計 (デジタル数字)
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val displaySpeed = animatedSpeed.roundToInt()
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "$displaySpeed",
                        color = Color(0xFFF1F5F9),
                        fontSize = 28.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 28.sp
                    )
                    Spacer(Modifier.width(2.dp))
                    Text(
                        text = "km/h",
                        color = Color(0xFF94A3B8),
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }

                // スピードバーインジケーター (バスは0〜60km/h、電車は0〜120km/h)
                val fraction = (animatedSpeed / if (isBus) 60f else 120f).coerceIn(0f, 1f)
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.9f)
                        .height(3.5.dp)
                        .background(Color(0xFF242C38), RoundedCornerShape(2.dp))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(fraction)
                            .height(3.5.dp)
                            .background(
                                Color(0xFF38BDF8),
                                RoundedCornerShape(2.dp)
                            )
                    )
                }
            }

            // 下部: ノッチ / マスコンステータス
            Surface(
                color = Color(0xFF222B38),
                shape = RoundedCornerShape(5.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "⚡ $notchText",
                        color = notchColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}

// 電車の運行情報・スタフ風ダッシュボードバー (Googleマップ風の上スワイプ展開対応)
@Composable
private fun TrainBottomDashboard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location?,
    remainingPath: List<Pair<Double, Double>>?,
    isExpanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onStop: () -> Unit,
    onOpenRecovery: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val legs = itinerary?.legs ?: emptyList()
    val finalDest = legs.lastOrNull { !it.isWalk }?.toName ?: legs.lastOrNull()?.toName ?: "目的地"
    var dragAccumulated by remember { mutableFloatStateOf(0f) }

    val remainingMeters = remember(location?.latitude, location?.longitude, remainingPath, itinerary, guidance) {
        calcRealtimeRemainingMeters(location, remainingPath, itinerary, guidance)
    }

    BackHandler(enabled = isExpanded) {
        onExpandedChange(false)
    }

    Surface(
        color = Color(0xF50F141C),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        border = BorderStroke(1.dp, Color(0xFF334155)),
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { dragAccumulated = 0f },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        dragAccumulated += dragAmount
                    },
                    onDragEnd = {
                        // 上スワイプで展開、下スワイプで閉じる
                        if (dragAccumulated < -35f) {
                            onExpandedChange(true)
                        } else if (dragAccumulated > 35f) {
                            onExpandedChange(false)
                        }
                        dragAccumulated = 0f
                    }
                )
            }
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // 最上部: 鉄道信号風アクセントバー
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                Color(0xFF0288D1),
                                Color(0xFF00E676),
                                Color(0xFF0288D1)
                            )
                        )
                    )
            )

            // Googleマップ風スワイプハンドル
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!isExpanded) }
                    .padding(top = 6.dp, bottom = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .width(36.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.28f))
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onExpandedChange(!isExpanded) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 左: ナビ終了ボタン
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(Color(0xFF242C38), CircleShape)
                        .border(0.8.dp, Color(0xFF475569), CircleShape)
                        .clickable(onClick = onStop),
                    contentAlignment = Alignment.Center
                ) {
                    Text("✕", color = Color(0xFFE2E8F0), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                }

                Spacer(Modifier.width(10.dp))

                // 中央: ダイヤ運行ステータス & 到着予定 & 残り距離(km)
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (guidance != null) {
                        Row(
                            verticalAlignment = Alignment.Bottom,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            val timeColor = Color(0xFF34D399) // 落ち着いたエメラルドミント
                            if (guidance.remainingMinutes >= 60) {
                                val h = guidance.remainingMinutes / 60
                                val m = guidance.remainingMinutes % 60
                                Text(
                                    text = "$h",
                                    color = timeColor,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 26.sp
                                )
                                Text(
                                    text = " 時間",
                                    color = timeColor,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(bottom = 2.dp, end = 2.dp)
                                )
                                if (m > 0) {
                                    Text(
                                        text = "$m",
                                        color = timeColor,
                                        fontSize = 24.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 26.sp
                                    )
                                    Text(
                                        text = " 分",
                                        color = timeColor,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(bottom = 2.dp)
                                    )
                                }
                            } else {
                                Text(
                                    text = "${guidance.remainingMinutes}",
                                    color = timeColor,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 26.sp
                                )
                                Text(
                                    text = " 分",
                                    color = timeColor,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.padding(bottom = 2.dp)
                                )
                            }
                            Text(
                                text = " · 終着 ${finalDest}",
                                color = Color(0xFFF1F5F9),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(bottom = 2.dp, start = 4.dp)
                            )
                        }
                        Spacer(Modifier.height(2.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "終着 ${hm(guidance.arrival)} 着予定",
                                color = Color(0xFF94A3B8),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Normal
                            )
                            if (remainingMeters > 0) {
                                Text(
                                    text = "· 残り ${distLabel(remainingMeters)}",
                                    color = Color(0xFF7DD3FC),
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                            val isRoadOnlyDashboard = itinerary?.legs?.all { it.isWalk } == true
                            val anyDelayedLeg = itinerary?.legs?.firstOrNull { !it.isWalk && it.delayMinutes >= 1 }
                            val statusText = when {
                                isRoadOnlyDashboard -> if (itinerary?.routeKey?.startsWith("bike_direct") == true || itinerary?.legs?.any { it.lineName == "自転車" } == true) "自転車案内中" else "徒歩案内中"
                                anyDelayedLeg != null -> "約${anyDelayedLeg.delayMinutes}分遅れ"
                                else -> "定刻運行中"
                            }
                            val statusColor = when {
                                anyDelayedLeg != null -> Color(0xFFFBBF24)
                                isRoadOnlyDashboard -> Color(0xFF93C5FD)
                                else -> Color(0xFF86EFAC)
                            }
                            Text(
                                text = statusText,
                                color = statusColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    } else {
                        Text("運行情報を確認中…", color = Color(0xFFE2E8F0), fontSize = 14.sp)
                    }
                }

                Spacer(Modifier.width(8.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (onOpenRecovery != null) {
                        val hasAnyDelay = itinerary?.legs?.any { !it.isWalk && it.delayMinutes >= 1 } == true
                        Surface(
                            color = if (hasAnyDelay) Color(0xFF451A03) else Color(0xFF1E293B),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                0.9.dp,
                                if (hasAnyDelay) Color(0xFFF59E0B) else Color(0xFF38BDF8).copy(alpha = 0.65f)
                            ),
                            modifier = Modifier.clickable(onClick = onOpenRecovery)
                        ) {
                            Box(
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "再検索",
                                    color = if (hasAnyDelay) Color(0xFFFDE68A) else Color(0xFF7DD3FC),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Surface(
                        color = if (isExpanded) Color(0xFF2A3649) else Color(0xFF242C38),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            0.8.dp,
                            if (isExpanded) Color(0xFF64748B) else Color(0xFF384350)
                        ),
                        modifier = Modifier.clickable { onExpandedChange(!isExpanded) }
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (isExpanded) "閉じる" else "詳細",
                                color = Color(0xFFE2E8F0),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            // 上スワイプ展開時の経路＆距離詳細シート
            AnimatedVisibility(
                visible = isExpanded && itinerary != null,
                enter = expandVertically(animationSpec = tween(280, easing = FastOutSlowInEasing)) + fadeIn(tween(200)),
                exit = shrinkVertically(animationSpec = tween(240, easing = FastOutSlowInEasing)) + fadeOut(tween(150))
            ) {
                if (itinerary != null) {
                    NavExpandedRouteSheetContent(
                        itinerary = itinerary,
                        guidance = guidance,
                        location = location,
                        remainingMeters = remainingMeters,
                        onCloseSheet = { onExpandedChange(false) }
                    )
                }
            }
        }
    }
}

// 上スワイプ展開時に表示されるGoogleマップ風の経路・残り時間・残り距離(km)詳細シート
@Composable
private fun NavExpandedRouteSheetContent(
    itinerary: Itinerary,
    guidance: Guidance?,
    location: Location?,
    remainingMeters: Int,
    onCloseSheet: () -> Unit
) {
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp * 0.52f).dp
    val now = LocalDateTime.now()
    val remMinutes = guidance?.remainingMinutes
        ?: Duration.between(now, itinerary.arrival).toMinutes().coerceAtLeast(0)
    val arrivalTime = guidance?.arrival ?: itinerary.arrival
    val arrivalStr = hm(arrivalTime)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = maxSheetHeight)
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 14.dp)
    ) {
        HorizontalDivider(color = Color.White.copy(alpha = 0.10f))
        Spacer(Modifier.height(10.dp))

        // 1. 3大指標サマリーカード（残り時間 / 残り距離(km) / 到着時刻・運賃）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val isRoadOnlySheet = itinerary.legs.all { it.isWalk }
            val sheetDelayLeg = itinerary.legs.firstOrNull { !it.isWalk && it.delayMinutes >= 1 }
            val sheetStatusSub = when {
                isRoadOnlySheet -> if (itinerary.routeKey.startsWith("bike_direct") || itinerary.legs.any { it.lineName == "自転車" }) "自転車ルート" else "徒歩ルート"
                sheetDelayLeg != null -> "約${sheetDelayLeg.delayMinutes}分遅れ"
                else -> "定刻運行中"
            }
            SummaryMetricCard(
                label = "残り時間",
                value = formatDurationHoursMinutes(remMinutes),
                subValue = sheetStatusSub,
                accentColor = if (sheetDelayLeg != null) Color(0xFFFBBF24) else Color(0xFF00E676),
                modifier = Modifier.weight(1f)
            )
            SummaryMetricCard(
                label = "残り距離",
                value = distLabel(remainingMeters),
                subValue = if (guidance?.distanceMeters != null && guidance.distanceMeters > 0) {
                    "次まで ${distLabel(guidance.distanceMeters)}"
                } else {
                    "ルート沿い距離"
                },
                accentColor = Color(0xFF38BDF8),
                modifier = Modifier.weight(1f)
            )
            val fareOrTransfer = when {
                itinerary.fare != null && itinerary.fare > 0 -> "IC ${itinerary.fare}円"
                itinerary.knownFare > 0 -> "IC ${itinerary.knownFare}円"
                else -> "乗換 ${itinerary.transfers}回"
            }
            SummaryMetricCard(
                label = "到着予定",
                value = "$arrivalStr 着",
                subValue = fareOrTransfer,
                accentColor = Color(0xFFFBBF24),
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(10.dp))

        val isRoadOnly = itinerary.legs.all { it.isWalk }
        val liveRoad = remember(itinerary, location?.latitude, location?.longitude, remainingMeters) {
            if (isRoadOnly) {
                val m = if (guidance?.kind == GuidanceKind.BICYCLE || itinerary.routeKey.startsWith("bike_direct") || itinerary.legs.any { it.lineName == "自転車" }) {
                    TravelMode.BICYCLE
                } else TravelMode.WALK
                RoadTurnByTurnEngine.resolveLiveState(itinerary, location, NavigationState.remainingPath, m)
            } else null
        }

        // 2. 現在の走行道路・次の右左折バナー
        if (liveRoad != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A2332))
                    .border(0.8.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ManeuverIcon(liveRoad.primaryManeuver, modifier = Modifier.size(34.dp))
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${liveRoad.primaryHeadline} を${liveRoad.primaryTurnVerb}",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        modifier = Modifier.padding(top = 2.dp)
                    ) {
                        if (!liveRoad.targetRouteNumber.isNullOrBlank()) {
                            RoadRouteNumberShield(
                                routeNumber = liveRoad.targetRouteNumber,
                                isNational = liveRoad.targetIsNational
                            )
                        }
                        Text(
                            text = "${liveRoad.targetRoadName} · 現在: ${liveRoad.currentRoadLabel}",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF0284C7).copy(alpha = 0.25f))
                        .border(0.8.dp, Color(0xFF38BDF8).copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "あと ${distLabel(liveRoad.distanceToNextTurnMeters)}",
                        color = Color(0xFF38BDF8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
        } else if (guidance != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF1A2332))
                    .border(0.8.dp, Color(0xFF334155), RoundedCornerShape(12.dp))
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = guidance.title,
                        color = Color.White,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                    if (guidance.subtitle.isNotBlank()) {
                        Text(
                            text = guidance.subtitle,
                            color = Color(0xFF94A3B8),
                            fontSize = 11.5.sp
                        )
                    }
                }
                if (guidance.distanceMeters != null && guidance.distanceMeters > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0284C7).copy(alpha = 0.25f))
                            .border(0.8.dp, Color(0xFF38BDF8).copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "あと ${distLabel(guidance.distanceMeters)}",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        // 3. 見出し
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (liveRoad != null) "経路と通過する道路・交差点の案内" else "経路と通過予定の駅・停留所",
                color = Color(0xFFE2E8F0),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "▼ 下スワイプで閉じる",
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                modifier = Modifier.clickable(onClick = onCloseSheet)
            )
        }

        Spacer(Modifier.height(6.dp))

        // 4. 自転車・徒歩時はGoogleマップ風の全交差点・道路ステップ一覧、電車・バス時は乗車レグ一覧を表示
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (liveRoad != null && liveRoad.steps.isNotEmpty()) {
                items(liveRoad.steps.size) { idx ->
                    val step = liveRoad.steps[idx]
                    val isPassed = idx < liveRoad.activeStepIndex
                    val isCurrent = idx == liveRoad.activeStepIndex
                    val isNextTurn = idx == liveRoad.activeStepIndex + 1

                    RoadStepTimelineCard(
                        step = step,
                        isPassed = isPassed,
                        isCurrent = isCurrent,
                        isNextTurn = isNextTurn
                    )
                }
            } else {
                items(itinerary.legs.size) { idx ->
                    val leg = itinerary.legs[idx]
                    val isPassed = leg.arrTime != null && now.isAfter(leg.arrTime.plusMinutes(1))
                    val isCurrent = !isPassed && (leg.depTime == null || now.isAfter(leg.depTime.minusMinutes(2)))

                    NavLegTimelineCard(
                        leg = leg,
                        isPassed = isPassed,
                        isCurrent = isCurrent,
                        location = location
                    )
                }
            }
        }
    }
}

@Composable
private fun RoadStepTimelineCard(
    step: RoadNavStep,
    isPassed: Boolean,
    isCurrent: Boolean,
    isNextTurn: Boolean
) {
    val borderColor = when {
        isNextTurn -> Color(0xFF38BDF8)
        isCurrent -> Color(0xFF00E676)
        else -> Color.White.copy(alpha = 0.08f)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (isPassed) 0.45f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent || isNextTurn) Color(0xFF1E293B) else Color(0xFF151C28))
            .border(if (isCurrent || isNextTurn) 1.2.dp else 0.7.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(Color(0xFF0F172A), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            ManeuverIcon(step.maneuver, modifier = Modifier.size(26.dp))
        }

        Spacer(Modifier.width(10.dp))

        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = step.instructionTitle,
                    color = Color.White,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isCurrent) {
                    Text(
                        text = "● 走行中",
                        color = Color(0xFF00E676),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else if (isNextTurn) {
                    Text(
                        text = "次",
                        color = Color(0xFF38BDF8),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(3.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!step.routeNumber.isNullOrBlank()) {
                    RoadRouteNumberShield(
                        routeNumber = step.routeNumber,
                        isNational = step.isNationalHighway
                    )
                }
                Text(
                    text = step.roadDestinationLabel,
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (step.segmentDistanceMeters > 0) {
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = distLabel(step.segmentDistanceMeters),
                    color = Color(0xFF38BDF8),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "約${step.segmentDurationMinutes}分",
                    color = Color(0xFF94A3B8),
                    fontSize = 10.5.sp
                )
            }
        }
    }
}

@Composable
private fun SummaryMetricCard(
    label: String,
    value: String,
    subValue: String,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF18202F))
            .border(0.8.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp))
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = label,
            color = Color(0xFF94A3B8),
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = value,
            color = accentColor,
            fontSize = 17.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = subValue,
            color = Color(0xFFCBD5E1),
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun NavLegTimelineCard(
    leg: RouteLeg,
    isPassed: Boolean,
    isCurrent: Boolean,
    location: Location?
) {
    val lineColor = if (leg.isWalk) Color(0xFF38BDF8) else Color(if (leg.lineColor != 0L) leg.lineColor else 0xFF00E676L)
    val cardAlpha = if (isPassed) 0.48f else 1f
    val legDistMeters = remember(leg.walkMeters, leg.path) {
        if (leg.walkMeters > 0) {
            leg.walkMeters
        } else if (leg.path.size >= 2) {
            var d = 0
            for (i in 0 until leg.path.size - 1) {
                d += calcDistanceMeters(
                    leg.path[i].first, leg.path[i].second,
                    leg.path[i + 1].first, leg.path[i + 1].second
                )
            }
            d
        } else 0
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(cardAlpha)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isCurrent) Color(0xFF1E293B) else Color(0xFF151C28))
            .border(
                width = if (isCurrent) 1.2.dp else 0.7.dp,
                color = if (isCurrent) lineColor.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.07f),
                shape = RoundedCornerShape(12.dp)
            )
            .padding(10.dp)
    ) {
        if (leg.isWalk) {
            val modeName = if (leg.lineName == "自転車") "🚲 自転車" else "🚶 徒歩"
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$modeName: ${leg.fromName} ➔ ${leg.toName}",
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "約${leg.walkMinutes}分 (${distLabel(legDistMeters)})",
                    color = Color(0xFF38BDF8),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        } else {
            val depStr = leg.depTime?.let { hm(it) } ?: ""
            val arrStr = leg.arrTime?.let { hm(it) } ?: ""

            // 1行目: 路線名バッジ・種別行先・区間距離・乗車中ステータス
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(lineColor)
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                ) {
                    Text(
                        text = leg.lineName,
                        color = if (lineColor.luminance() > 0.6f) Color.Black else Color.White,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "${leg.trainType} ${YamanoteHeadsignResolver.formatHeadsignForDisplay(leg.headsign)}".trim(),
                    color = Color(0xFFE2E8F0),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (legDistMeters > 0) {
                    Text(
                        text = distLabel(legDistMeters),
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (isCurrent) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "● 乗車中",
                        color = Color(0xFF00E676),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(Modifier.height(5.dp))

            // 2行目: 発着駅と時刻
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "$depStr ${leg.fromName} 発" + (if (leg.platform.isNotBlank()) " (${leg.platform})" else ""),
                    color = Color.White,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "$arrStr ${leg.toName} 着" + (if (leg.arrivalPlatform.isNotBlank()) " (${leg.arrivalPlatform})" else ""),
                    color = Color(0xFF00E676),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // 3行目: 途中停車駅・停留所のプレビュー（現在地以降の残り停留所を表示）
            if (leg.intermediateStops.size > 2) {
                Spacer(Modifier.height(5.dp))
                val currentStopIdx = remember(location?.latitude, location?.longitude, leg.stopCoords) {
                    if (location != null && leg.stopCoords.size == leg.intermediateStops.size) {
                        leg.stopCoords.indices.minByOrNull { i ->
                            calcDistanceMeters(
                                location.latitude, location.longitude,
                                leg.stopCoords[i].first, leg.stopCoords[i].second
                            )
                        } ?: 0
                    } else 0
                }

                val upcomingStops = if (isCurrent && currentStopIdx > 0) {
                    leg.intermediateStops.drop(currentStopIdx)
                } else {
                    leg.intermediateStops
                }
                val remCount = (upcomingStops.size - 1).coerceAtLeast(1)

                Text(
                    text = "残り${remCount}区間: " + upcomingStops.joinToString(" ➔ "),
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

// ナビ中に、地図の上に重ねる表示(上の案内バナー、下の速度計とダッシュボード)
@Composable
fun NavigationOverlay(
    guidance: Guidance?,
    location: Location?,
    mapBearing: Double,
    followLost: Boolean,
    onRecenter: () -> Unit,
    onStop: () -> Unit,
    onOpenRecovery: (() -> Unit)? = null,
    nearbyCrossing: LevelCrossingItem? = null,
    lcdTestMode: Boolean = false,
    lcdIntroAnimationEnabled: Boolean = true,
    onViewportMetricsChanged: (topInsetPx: Int, bottomInsetPx: Int, effectiveLoc: Location?, isTrainLcd: Boolean) -> Unit = { _, _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val itin = NavigationState.itinerary
    val legs = itin?.legs ?: emptyList()
    val now = LocalDateTime.now()
    val activeTransitLeg = legs.firstOrNull { leg ->
        !leg.isWalk && leg.lineName != "自転車" &&
        (leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(2)))
    } ?: legs.firstOrNull { !it.isWalk && it.lineName != "自転車" }

    val effectiveLocation = if (lcdTestMode && activeTransitLeg != null &&
        (LcdTestController.phaseOverride != null || LcdTestController.autoDemo || location == null)
    ) {
        val coords = activeTransitLeg.stopCoords
        val idx = LcdTestController.stopIndexOverride.coerceIn(0, (coords.size - 1).coerceAtLeast(0))
        val prevCoord = coords.getOrElse((idx - 1).coerceAtLeast(0)) { Pair(35.6896, 139.7006) }
        val nextCoord = coords.getOrElse(idx) { prevCoord }
        val ratio = when (LcdTestController.phaseOverride) {
            TrainLcdPhase.BEFORE_DEPARTURE -> 0.0
            TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 1.0
            TrainLcdPhase.ARRIVING_AT -> 0.85
            else -> 0.45
        }
        Location("lcd_test").apply {
            latitude = prevCoord.first + (nextCoord.first - prevCoord.first) * ratio
            longitude = prevCoord.second + (nextCoord.second - prevCoord.second) * ratio
            speed = when (LcdTestController.phaseOverride) {
                TrainLcdPhase.BEFORE_DEPARTURE, TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
                TrainLcdPhase.ARRIVING_AT -> 10.5f
                else -> 21.0f
            }
        }
    } else {
        location
    }

    // GPSのドップラー速度(hasSpeed)に加え、一部端末やトンネル前後でspeedが欠落した場合も2点間移動距離/経過時間から実速度を算出し、
    // さらにカルマン風の指数移動平均(EMA)フィルタを通して電車・車ともに滑らかで途切れない速度推移を生成する
    var prevFixLat by remember { androidx.compose.runtime.mutableDoubleStateOf(Double.NaN) }
    var prevFixLon by remember { androidx.compose.runtime.mutableDoubleStateOf(Double.NaN) }
    var prevFixTimeMs by remember { mutableLongStateOf(0L) }
    var filteredSpeedKmh by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(
        effectiveLocation?.latitude,
        effectiveLocation?.longitude,
        effectiveLocation?.speed,
        effectiveLocation?.time
    ) {
        val loc = effectiveLocation
        if (loc == null) {
            filteredSpeedKmh = 0f
            return@LaunchedEffect
        }
        val fixTime = if (loc.time > 0L) loc.time else System.currentTimeMillis()
        val rawDopplerKmh = if (loc.hasSpeed()) (loc.speed * 3.6f).coerceAtLeast(0f) else -1f

        var derivedKmh = -1f
        if (!prevFixLat.isNaN() && !prevFixLon.isNaN() && prevFixTimeMs > 0L) {
            val dtSec = ((fixTime - prevFixTimeMs).coerceAtLeast(0L)) / 1000.0
            if (dtSec in 0.4..12.0) {
                val distM = calcDistanceMeters(
                    prevFixLat,
                    prevFixLon,
                    loc.latitude,
                    loc.longitude
                )
                derivedKmh = ((distM / dtSec) * 3.6).toFloat().coerceIn(0f, 160f)
            }
        }
        prevFixLat = loc.latitude
        prevFixLon = loc.longitude
        prevFixTimeMs = fixTime

        val chosenRawKmh = when {
            rawDopplerKmh >= 0.5f -> rawDopplerKmh
            derivedKmh >= 1.5f -> derivedKmh
            rawDopplerKmh >= 0f -> rawDopplerKmh
            else -> 0f
        }

        // 停車直前(1.2km/h未満)はピタッと0に落とし、走行中は前回の速度とブレンドしてGPS特有の瞬間的なスパイクやカクつきを吸収
        filteredSpeedKmh = if (chosenRawKmh < 1.2f) {
            0f
        } else if (filteredSpeedKmh < 1.0f) {
            chosenRawKmh
        } else {
            filteredSpeedKmh * 0.32f + chosenRawKmh * 0.68f
        }
    }

    val speedKmh = filteredSpeedKmh
    val hasGps = effectiveLocation != null

    val isBus = isBusTransitLeg(activeTransitLeg)

    // 電車・バス乗車中または駅で待機中かどうか判定（テストモードON時は現地に行かなくても強制的にLCDを表示）
    val isTrainLcdMode = guidance?.kind == GuidanceKind.RIDE ||
        guidance?.kind == GuidanceKind.WAIT ||
        (lcdTestMode && activeTransitLeg != null)

    var topOverlayHeightPx by remember { mutableStateOf(0) }
    var bottomDashboardHeightPx by remember { mutableStateOf(0) }

    LaunchedEffect(
        topOverlayHeightPx,
        bottomDashboardHeightPx,
        effectiveLocation?.latitude,
        effectiveLocation?.longitude,
        isTrainLcdMode
    ) {
        onViewportMetricsChanged(topOverlayHeightPx, bottomDashboardHeightPx, effectiveLocation, isTrainLcdMode)
    }

    Box(modifier = modifier.fillMaxSize()) {
        // 上部: 案内カード (バス乗車時は西東京バス風モニター表示、電車時はトレインビジョン/発車標、徒歩・自転車はターンバイターン案内)
        Column(
            modifier = Modifier
                .align(Alignment.TopStart)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    topOverlayHeightPx = coords.size.height
                }
                .then(
                    if (isTrainLcdMode) {
                        Modifier
                            .background(Color(0xF5080E1A))
                            .padding(horizontal = 8.dp, vertical = 6.dp)
                    } else {
                        Modifier.padding(12.dp)
                    }
                ),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (isTrainLcdMode) {
                if (isBus) {
                    BusMonitorTopCard(
                        guidance = guidance,
                        itinerary = NavigationState.itinerary,
                        location = effectiveLocation
                    )
                } else {
                    TrainLcdTopCard(
                        guidance = guidance,
                        itinerary = NavigationState.itinerary,
                        location = effectiveLocation,
                        introAnimationEnabled = lcdIntroAnimationEnabled
                    )
                }
                if (lcdTestMode && activeTransitLeg != null) {
                    LcdTestNavOverlayBar(activeLeg = activeTransitLeg)
                }
            } else {
                TopManeuverCard(guidance = guidance)
            }

            // 趣味モード: 踏切接近アラートバナー
            if (nearbyCrossing != null) {
                Surface(
                    color = Color(0xF21A1608),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.2.dp, Color(0xFFFFB300)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("⚠️", fontSize = 22.sp)
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = "まもなく踏切: ${nearbyCrossing.name}",
                                    color = Color(0xFFFFD54F),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                                nearbyCrossing.distanceMeters?.let { d ->
                                    Text(
                                        text = "（あと${d}m）",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            nearbyCrossing.sunPosition?.let { sun ->
                                Text(
                                    text = "☀️ 光線: ${sun.azimuthDirectionName} (${"%.0f".format(sun.azimuthDegrees)}°) · ${sun.lightCondition}",
                                    color = Color(0xFFE0E0E0),
                                    fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        var isBottomSheetExpanded by remember { mutableStateOf(false) }

        // 下部エリア (速度計 + 再センタリング + スワイプ展開対応ダッシュボード)
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
        ) {
            // フローティング計器行 (下部シート展開中は自動で折りたたんで画面を広く使う)
            AnimatedVisibility(
                visible = !isBottomSheetExpanded,
                enter = fadeIn(tween(200)),
                exit = fadeOut(tween(150))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // 左下: 電車乗車・待機中なら鉄道運転台計器、徒歩・自転車移動中はナビ風速度計
                    if (isTrainLcdMode) {
                        TrainCabSpeedometer(
                            speedKmh = speedKmh,
                            hasGps = hasGps,
                            guidance = guidance,
                            itinerary = NavigationState.itinerary
                        )
                    } else {
                        CarSpeedometer(
                            speedKmh = speedKmh,
                            hasGps = hasGps
                        )
                    }

                    // 右下: 追従が外れた場合の「現在地に戻る」ボタン
                    if (followLost) {
                        Surface(
                            color = Color(0xF218202E),
                            shape = RoundedCornerShape(24.dp),
                            border = BorderStroke(0.8.dp, Color(0xFF475569)),
                            shadowElevation = 3.dp,
                            modifier = Modifier.clickable(onClick = onRecenter)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "➤",
                                    color = Color(0xFF38BDF8),
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "現在地に戻る",
                                    color = Color(0xFFF1F5F9),
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.5.sp
                                )
                            }
                        }
                    }
                }
            }

            // 最下部: 電車・バス乗車時は鉄道ダッシュボード、徒歩・自転車移動中はナビゲーションダッシュボード (どちらも上スワイプ展開対応)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        bottomDashboardHeightPx = coords.size.height
                    }
            ) {
                if (isTrainLcdMode) {
                    TrainBottomDashboard(
                        guidance = guidance,
                        itinerary = NavigationState.itinerary,
                        location = effectiveLocation,
                        remainingPath = NavigationState.remainingPath,
                        isExpanded = isBottomSheetExpanded,
                        onExpandedChange = { isBottomSheetExpanded = it },
                        onStop = onStop,
                        onOpenRecovery = onOpenRecovery
                    )
                } else {
                    BottomNavigationDashboard(
                        guidance = guidance,
                        itinerary = NavigationState.itinerary,
                        location = effectiveLocation,
                        remainingPath = NavigationState.remainingPath,
                        mapBearing = mapBearing,
                        isExpanded = isBottomSheetExpanded,
                        onExpandedChange = { isBottomSheetExpanded = it },
                        onStop = onStop
                    )
                }
            }
        }
    }
}
