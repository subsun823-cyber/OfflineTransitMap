package com.example.offlinetransitmap

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

enum class OnboardingVisualKind {
    OFFLINE_MAP,
    TIMETABLE_SHEET,
    TRAIN_LCD,
    REALTIME_STATUS,
    DAILY_TOOLS
}

data class OnboardingSlide(
    val id: String,
    val title: String,
    val description: String,
    val visualKind: OnboardingVisualKind,
    val points: List<String>
)

internal fun shouldShowOnboarding(
    hasCompletedOnboarding: Boolean,
    isReplayRequested: Boolean
): Boolean = !hasCompletedOnboarding || isReplayRequested

internal fun nextOnboardingPageIndex(currentPage: Int, pageCount: Int): Int {
    if (pageCount <= 0) return 0
    return (currentPage + 1).coerceIn(0, pageCount - 1)
}

internal fun prevOnboardingPageIndex(currentPage: Int, pageCount: Int): Int {
    if (pageCount <= 0) return 0
    return (currentPage - 1).coerceIn(0, pageCount - 1)
}

object AppOnboardingSlides {
    val items: List<OnboardingSlide> = listOf(
        OnboardingSlide(
            id = "offline_map_routing",
            title = "圏外でも使える地図と乗換案内",
            description = "地図や時刻表を端末に保存して使えるため、地下鉄や山間部など電波の届きにくい場所でも経路を調べられます。",
            visualKind = OnboardingVisualKind.OFFLINE_MAP,
            points = listOf(
                "電車・バス・徒歩・自転車の経路をオフラインで検索できます",
                "関東〜静岡エリアの路線・バス停・周辺施設を収録しています",
                "必要な都道府県の地図や道路データは設定から追加できます"
            )
        ),
        OnboardingSlide(
            id = "timetable_departure_sheet",
            title = "駅やバス停の時刻表をすぐ確認",
            description = "地図上の駅やバス停をタップすると、次の発車時刻や停車駅をその場で確認できます。",
            visualKind = OnboardingVisualKind.TIMETABLE_SHEET,
            points = listOf(
                "地図を見ながら画面の下半分に時刻表を表示できます",
                "発車時刻を切り替えながら停車駅や到着時刻を見比べられます",
                "番線や両数、種別ごとの停車駅もあわせて確認できます"
            )
        ),
        OnboardingSlide(
            id = "train_lcd_navigation",
            title = "乗車中の案内表示とナビ",
            description = "ナビを開始すると、現在地に合わせて次の停車駅や乗換案内を車内の案内画面のように表示します。",
            visualKind = OnboardingVisualKind.TRAIN_LCD,
            points = listOf(
                "乗車中の路線に合わせた車内モニター風の表示に対応しています",
                "ルート上の現在地を地図で追従しながら進行状況を確認できます",
                "降車駅や乗換が近づくと画面と通知でお知らせします"
            )
        ),
        OnboardingSlide(
            id = "realtime_service_status",
            title = "各地の運行情報をまとめて確認",
            description = "通信できる環境では、JR東日本・JR東海・私鉄・バスの遅延や運転見合わせを一覧で確認できます。",
            visualKind = OnboardingVisualKind.REALTIME_STATUS,
            points = listOf(
                "在来線・東海道新幹線・路線バスの運行状況を一画面に集約",
                "遅延や運転見合わせがあるときは、そのまま迂回ルートを検索できます",
                "必要なデータだけを取得し、通信量を抑えて読み込めます"
            )
        ),
        OnboardingSlide(
            id = "daily_and_travel_tools",
            title = "日常や旅行に役立つ機能",
            description = "よく使う駅の登録や乗った路線の記録など、普段の移動から旅行まで使える機能を備えています。",
            visualKind = OnboardingVisualKind.DAILY_TOOLS,
            points = listOf(
                "自宅やよく使う駅を登録して、すばやく経路検索ができます",
                "移動したエリアや乗車した路線を自動で記録して振り返れます",
                "旅行の行程づくりや、防災情報・踏切の確認にも対応しています"
            )
        )
    )
}

@Composable
fun AppOnboardingScreen(
    isReplay: Boolean = false,
    onFinish: () -> Unit
) {
    val slides = AppOnboardingSlides.items
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { slides.size })
    val scope = rememberCoroutineScope()
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    val isLastPage = pagerState.currentPage >= slides.lastIndex

    BackHandler(enabled = pagerState.currentPage > 0 || isReplay) {
        if (pagerState.currentPage > 0) {
            scope.launch {
                pagerState.animateScrollToPage(
                    prevOnboardingPageIndex(pagerState.currentPage, slides.size)
                )
            }
        } else if (isReplay) {
            onFinish()
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // シンプルなトップバー
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${pagerState.currentPage + 1} / ${slides.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant
                )

                AnimatedVisibility(
                    visible = !isLastPage || isReplay,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(150))
                ) {
                    TextButton(
                        onClick = onFinish,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isReplay) "閉じる" else "スキップ",
                            style = MaterialTheme.typography.labelLarge,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }

            // スライド本体
            HorizontalPager(
                state = pagerState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { pageIndex ->
                OnboardingSlidePage(
                    slide = slides[pageIndex],
                    isDark = isDark
                )
            }

            // ボトムバー（ページインジケーター＋操作ボタン）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp)
                    .padding(top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    slides.forEachIndexed { index, _ ->
                        val isSelected = index == pagerState.currentPage
                        val width by animateDpAsState(
                            targetValue = if (isSelected) 22.dp else 7.dp,
                            animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                            label = "dotWidth_$index"
                        )
                        val dotColor by animateColorAsState(
                            targetValue = if (isSelected) cs.primary else cs.outlineVariant,
                            animationSpec = tween(200),
                            label = "dotColor_$index"
                        )
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 3.5.dp)
                                .height(7.dp)
                                .width(width)
                                .clip(CircleShape)
                                .background(dotColor)
                                .clickable {
                                    scope.launch { pagerState.animateScrollToPage(index) }
                                }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pagerState.currentPage > 0) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        prevOnboardingPageIndex(pagerState.currentPage, slides.size)
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, cs.outlineVariant),
                            contentPadding = PaddingValues(vertical = 13.dp),
                            modifier = Modifier.weight(0.35f)
                        ) {
                            Text(
                                text = "戻る",
                                style = MaterialTheme.typography.labelLarge,
                                color = cs.onSurface
                            )
                        }
                    }

                    Button(
                        onClick = {
                            if (isLastPage) {
                                onFinish()
                            } else {
                                scope.launch {
                                    pagerState.animateScrollToPage(
                                        nextOnboardingPageIndex(pagerState.currentPage, slides.size)
                                    )
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = cs.primary,
                            contentColor = cs.onPrimary
                        ),
                        contentPadding = PaddingValues(vertical = 13.dp),
                        modifier = Modifier.weight(if (pagerState.currentPage > 0) 0.65f else 1f)
                    ) {
                        Text(
                            text = when {
                                isLastPage && isReplay -> "閉じる"
                                isLastPage -> "はじめる"
                                else -> "次へ"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingSlidePage(
    slide: OnboardingSlide,
    isDark: Boolean
) {
    val cs = MaterialTheme.colorScheme
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp)
    ) {
        // 図解カード（控えめな単色フレーム）
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = cs.surfaceContainerLow,
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.7f)),
            modifier = Modifier
                .fillMaxWidth()
                .height(216.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(14.dp)
            ) {
                when (slide.visualKind) {
                    OnboardingVisualKind.OFFLINE_MAP -> OfflineMapDiagram(isDark)
                    OnboardingVisualKind.TIMETABLE_SHEET -> TimetableDiagram(isDark)
                    OnboardingVisualKind.TRAIN_LCD -> TrainLcdDiagram(isDark)
                    OnboardingVisualKind.REALTIME_STATUS -> RealtimeStatusDiagram(isDark)
                    OnboardingVisualKind.DAILY_TOOLS -> DailyToolsDiagram(isDark)
                }
            }
        }

        // 見出しと説明
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = slide.title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontWeight = FontWeight.Bold,
                    lineHeight = 31.sp
                ),
                color = cs.onSurface
            )

            Text(
                text = slide.description,
                style = MaterialTheme.typography.bodyMedium.copy(
                    lineHeight = 22.sp
                ),
                color = cs.onSurfaceVariant
            )
        }

        // 簡潔な要点リスト（装飾を抑えた箇条書き）
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            slide.points.forEach { point ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .padding(top = 7.dp)
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(cs.primary)
                    )
                    Text(
                        text = point,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                        color = cs.onSurface.copy(alpha = 0.9f),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

/**
 * 1. オフライン地図と経路検索の図解（実際の地図トーンに近い表現）
 */
@Composable
private fun OfflineMapDiagram(isDark: Boolean) {
    val landColor = if (isDark) Color(0xFF1A222E) else Color(0xFFF2EFE9)
    val parkColor = if (isDark) Color(0xFF1E322A) else Color(0xFFDCECD6)
    val riverColor = if (isDark) Color(0xFF1A334D) else Color(0xFFC5DFF2)
    val roadColor = if (isDark) Color(0xFF2B3646) else Color(0xFFFFFFFF)
    val railBase = if (isDark) Color(0xFF5D6B7D) else Color(0xFF8C97A4)
    val routeBlue = if (isDark) Color(0xFF64B5F6) else Color(0xFF1A73E8)
    val chipBg = if (isDark) Color(0xFF161E2B) else Color(0xFFFFFFFF)
    val chipText = if (isDark) Color(0xFFE5EAF2) else Color(0xFF1E293B)
    val mutedText = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = landColor,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // 公園エリア
                drawRoundRect(
                    color = parkColor,
                    topLeft = Offset(w * 0.06f, h * 0.10f),
                    size = Size(w * 0.28f, h * 0.30f),
                    cornerRadius = CornerRadius(14.dp.toPx(), 14.dp.toPx())
                )
                drawRoundRect(
                    color = parkColor,
                    topLeft = Offset(w * 0.68f, h * 0.56f),
                    size = Size(w * 0.25f, h * 0.28f),
                    cornerRadius = CornerRadius(12.dp.toPx(), 12.dp.toPx())
                )

                // 川
                val river = Path().apply {
                    moveTo(w * 0.52f, -10f)
                    cubicTo(w * 0.44f, h * 0.34f, w * 0.62f, h * 0.62f, w * 0.48f, h + 10f)
                }
                drawPath(
                    path = river,
                    color = riverColor,
                    style = Stroke(width = 16.dp.toPx(), cap = StrokeCap.Round)
                )

                // 幹線道路
                drawLine(roadColor, Offset(0f, h * 0.32f), Offset(w, h * 0.38f), strokeWidth = 5.dp.toPx())
                drawLine(roadColor, Offset(w * 0.28f, 0f), Offset(w * 0.36f, h), strokeWidth = 4.dp.toPx())
                drawLine(roadColor, Offset(w * 0.72f, 0f), Offset(w * 0.66f, h), strokeWidth = 4.dp.toPx())

                // 鉄道路線（実線＋白破線の地図表現）
                val rail = Path().apply {
                    moveTo(-10f, h * 0.78f)
                    lineTo(w * 0.38f, h * 0.58f)
                    lineTo(w * 0.76f, h * 0.28f)
                    lineTo(w + 10f, h * 0.14f)
                }
                drawPath(rail, color = railBase, style = Stroke(width = 4.5.dp.toPx()))
                drawPath(
                    rail,
                    color = landColor,
                    style = Stroke(
                        width = 2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(14f, 14f))
                    )
                )

                // 案内ルート（出発→乗換→到着）
                val route = Path().apply {
                    moveTo(w * 0.14f, h * 0.68f)
                    lineTo(w * 0.38f, h * 0.58f)
                    lineTo(w * 0.76f, h * 0.28f)
                }
                drawPath(
                    route,
                    color = Color.White.copy(alpha = if (isDark) 0.25f else 0.9f),
                    style = Stroke(width = 9.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    route,
                    color = routeBlue,
                    style = Stroke(width = 5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // 駅ポイント
                listOf(
                    Offset(w * 0.14f, h * 0.68f),
                    Offset(w * 0.38f, h * 0.58f),
                    Offset(w * 0.76f, h * 0.28f)
                ).forEachIndexed { idx, pt ->
                    val r = if (idx == 1) 5.5.dp.toPx() else 7.dp.toPx()
                    drawCircle(color = routeBlue, radius = r, center = pt)
                    drawCircle(color = Color.White, radius = r * 0.48f, center = pt)
                }
            }

            // 駅ラベル（シンプルに配置）
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = chipBg.copy(alpha = 0.94f),
                border = BorderStroke(0.8.dp, mutedText.copy(alpha = 0.25f)),
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 18.dp, end = 22.dp)
            ) {
                Text(
                    text = "八王子駅",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = chipText,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }

            // 下部経路バー
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = chipBg.copy(alpha = 0.96f),
                border = BorderStroke(0.8.dp, mutedText.copy(alpha = 0.22f)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(10.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.Train,
                            contentDescription = null,
                            tint = routeBlue,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "新宿 → 八王子（乗換1回）",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = chipText
                        )
                    }
                    Text(
                        text = "42分",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = routeBlue
                    )
                }
            }
        }
    }
}

/**
 * 2. 駅時刻表シートの図解（実際のアプリ画面に忠実な落ち着いた表現）
 */
@Composable
private fun TimetableDiagram(isDark: Boolean) {
    val sheetBg = if (isDark) Color(0xFF151C26) else Color(0xFFFFFFFF)
    val lineColor = Color(0xFFD97224)
    val primaryText = if (isDark) Color(0xFFE8EEF5) else Color(0xFF1C2430)
    val subText = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val divider = if (isDark) Color(0xFF263244) else Color(0xFFE5EAF0)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = sheetBg,
        border = BorderStroke(0.8.dp, divider),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(32.dp)
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(subText.copy(alpha = 0.35f))
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = lineColor
                    ) {
                        Text(
                            text = "御殿場線",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "国府津行",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = primaryText
                    )
                }
                Text(
                    text = "4両 · 2番線",
                    style = MaterialTheme.typography.labelSmall,
                    color = subText
                )
            }

            // 発車時刻タブ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("12:05", "12:34", "13:06", "13:38").forEachIndexed { idx, time ->
                    val active = idx == 0
                    Column(
                        modifier = Modifier.weight(1f),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                            color = if (active) primaryText else subText
                        )
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp)
                                .background(if (active) lineColor else divider)
                        )
                    }
                }
            }

            // 停車駅タイムライン
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf(
                    Triple("松田駅", "2番線発 · 小田急線乗換", "12:05"),
                    Triple("相模金子駅", "1番線", "12:08"),
                    Triple("国府津駅", "3番線着 · 東海道本線乗換", "12:19")
                ).forEachIndexed { idx, (station, detail, time) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (idx == 0 || idx == 2) 9.dp else 6.dp)
                                .clip(CircleShape)
                                .background(lineColor)
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = station,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = primaryText,
                                maxLines = 1
                            )
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = subText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText
                        )
                    }
                }
            }
        }
    }
}

/**
 * 3. 車内LCD案内表示の図解（装飾を省いた本物準拠の比率と配色）
 */
@Composable
private fun TrainLcdDiagram(isDark: Boolean) {
    val frameColor = if (isDark) Color(0xFF283446) else Color(0xFFD5DCE4)
    val screenBg = Color(0xFFF6F7F9)
    val headerBg = Color(0xFF232B35)
    val lineOrange = Color(0xFFE86F1A)
    val inkColor = Color(0xFF1A222D)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = screenBg,
        border = BorderStroke(1.5.dp, frameColor),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 上部ヘッダー（種別・行先・号車）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(3.dp),
                        color = Color(0xFF3E4A59)
                    ) {
                        Text(
                            text = "普通",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        text = "静岡 ゆき",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
                Text(
                    text = "3号車",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE2E8F0)
                )
            }

            // 次の停車駅エリア
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "つぎは",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color(0xFF475569)
                    )
                    Text(
                        text = "三 島",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = inkColor
                    )
                }
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    border = BorderStroke(1.5.dp, lineOrange),
                    color = Color.White
                ) {
                    Text(
                        text = "CA 02",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = lineOrange,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .background(lineOrange)
            )

            // 路線バー＋停車駅名＋所要時間
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                val stops = listOf("熱海" to "", "函南" to "", "三島" to "4", "沼津" to "9", "片浜" to "14")
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceAround
                ) {
                    stops.forEachIndexed { idx, (name, _) ->
                        Text(
                            text = name,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (idx == 2) FontWeight.Bold else FontWeight.Medium,
                            color = if (idx < 2) Color(0xFF94A3B8) else inkColor
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val barH = 14.dp.toPx()
                        val barY = (size.height - barH) / 2f
                        val count = stops.size
                        val currentX = size.width * (2.5f / count)

                        // 通過済み区間（グレー）
                        drawRoundRect(
                            color = Color(0xFFB8C0CC),
                            topLeft = Offset(0f, barY),
                            size = Size(currentX, barH),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                        // これからの区間（オレンジ）
                        drawRoundRect(
                            color = lineOrange,
                            topLeft = Offset(currentX - 4.dp.toPx(), barY),
                            size = Size(size.width - currentX + 4.dp.toPx(), barH),
                            cornerRadius = CornerRadius(4.dp.toPx(), 4.dp.toPx())
                        )
                        // 停車駅の白枠
                        for (i in 0 until count) {
                            val cx = size.width * ((i + 0.5f) / count)
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(cx - 10.dp.toPx(), barY + 2.dp.toPx()),
                                size = Size(20.dp.toPx(), barH - 4.dp.toPx()),
                                cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                            )
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxSize(),
                        horizontalArrangement = Arrangement.SpaceAround,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        stops.forEach { (_, min) ->
                            Text(
                                text = min,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                fontWeight = FontWeight.Bold,
                                color = inkColor
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "乗換：東海道新幹線・伊豆箱根鉄道",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = Color(0xFF475569),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "単位：分",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                        color = Color(0xFF64748B)
                    )
                }
            }
        }
    }
}

/**
 * 4. 運行情報一覧の図解
 */
@Composable
private fun RealtimeStatusDiagram(isDark: Boolean) {
    val cardBg = if (isDark) Color(0xFF151C26) else Color(0xFFFFFFFF)
    val primaryText = if (isDark) Color(0xFFE8EEF5) else Color(0xFF1C2430)
    val subText = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val divider = if (isDark) Color(0xFF263244) else Color(0xFFE5EAF0)

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.8.dp, divider),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "運行情報（JR東日本・JR東海・私鉄・バス）",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = subText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            StatusDiagramRow(
                lineName = "中央線快速",
                operator = "JR東日本",
                detail = "信号確認の影響で一部列車に遅れ",
                statusLabel = "遅延",
                statusColor = Color(0xFFD9651A),
                primaryText = primaryText,
                subText = subText
            )

            HorizontalDivider(color = divider)

            StatusDiagramRow(
                lineName = "東海道新幹線・東海道本線",
                operator = "JR東海",
                detail = "平常どおり運転しています",
                statusLabel = "平常運転",
                statusColor = Color(0xFF1E8E3E),
                primaryText = primaryText,
                subText = subText
            )

            HorizontalDivider(color = divider)

            StatusDiagramRow(
                lineName = "京王線・小田急線・路線バス",
                operator = "私鉄・バス各社",
                detail = "平常どおり運行しています",
                statusLabel = "平常運転",
                statusColor = Color(0xFF1E8E3E),
                primaryText = primaryText,
                subText = subText
            )
        }
    }
}

@Composable
private fun StatusDiagramRow(
    lineName: String,
    operator: String,
    detail: String,
    statusLabel: String,
    statusColor: Color,
    primaryText: Color,
    subText: Color
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = lineName,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = operator,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = subText,
                    maxLines = 1
                )
            }
            Text(
                text = detail,
                style = MaterialTheme.typography.labelSmall,
                color = subText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = statusColor.copy(alpha = 0.14f)
        ) {
            Text(
                text = statusLabel,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = statusColor,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

/**
 * 5. 日常・旅行機能のシンプルな一覧図解
 */
@Composable
private fun DailyToolsDiagram(isDark: Boolean) {
    val cardBg = if (isDark) Color(0xFF151C26) else Color(0xFFFFFFFF)
    val primaryText = if (isDark) Color(0xFFE8EEF5) else Color(0xFF1C2430)
    val subText = if (isDark) Color(0xFF94A3B8) else Color(0xFF64748B)
    val divider = if (isDark) Color(0xFF263244) else Color(0xFFE5EAF0)
    val iconTint = MaterialTheme.colorScheme.primary
    val iconBg = iconTint.copy(alpha = if (isDark) 0.18f else 0.10f)

    val rows = listOf(
        Triple(AppIcons.Home, "自宅・よく使う駅", "登録した駅や自宅までの経路をすぐ検索"),
        Triple(AppIcons.Map, "乗車路線・エリアの記録", "通った路線や市区町村を地図上で確認"),
        Triple(AppIcons.Itinerary, "旅行プラン・防災・踏切", "行程づくりや避難先・踏切位置の確認")
    )

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardBg,
        border = BorderStroke(0.8.dp, divider),
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            rows.forEachIndexed { idx, (icon, title, caption) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(iconBg),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.labelSmall,
                            color = subText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                if (idx < rows.lastIndex) {
                    HorizontalDivider(color = divider)
                }
            }
        }
    }
}
