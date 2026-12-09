package com.example.offlinetransitmap

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.absoluteValue

enum class OnboardingVisualKind {
    OFFLINE_MAP,
    TRAIN_LCD,
    TIMETABLE_SHEET,
    REALTIME_STATUS,
    TRAVEL_TOOLS
}

data class OnboardingHighlight(
    val title: String,
    val caption: String
)

data class OnboardingSlide(
    val id: String,
    val stepLabel: String,
    val title: String,
    val subtitle: String,
    val accentColorArgb: Long,
    val secondaryColorArgb: Long,
    val visualKind: OnboardingVisualKind,
    val highlights: List<OnboardingHighlight>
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
            stepLabel = "01 · OFFLINE MAP",
            title = "圏外でも迷わない\nオフライン地図＆乗換案内",
            subtitle = "地下鉄・山間部・災害時でも通信ゼロで地図表示から乗換ルート検索・施設検索まで完結します。",
            accentColorArgb = 0xFF1A73E8,
            secondaryColorArgb = 0xFF00A896,
            visualKind = OnboardingVisualKind.OFFLINE_MAP,
            highlights = listOf(
                OnboardingHighlight(
                    title = "完全オフライン地図＆時刻表",
                    caption = "関東〜静岡エリアの路線・バス停・施設データを端末内に収録"
                ),
                OnboardingHighlight(
                    title = "マルチモーダル経路検索",
                    caption = "電車・路線バス・徒歩・自転車を組み合わせた最適ルートを提案"
                ),
                OnboardingHighlight(
                    title = "あいまい検索＆エリアダウンロード",
                    caption = "都道府県ごとの地図・道路データの追加保存にも対応"
                )
            )
        ),
        OnboardingSlide(
            id = "train_lcd_60fps_nav",
            stepLabel = "02 · REAL-TRAIN LCD & NAV",
            title = "実車再現の車内LCD＆\n60fps滑らか追従ナビ",
            subtitle = "乗車中の路線に合わせた本格的な車内LCDモニターと、60fpsの滑らかな現在地追従で移動をもっと快適に。",
            accentColorArgb = 0xFF00897B,
            secondaryColorArgb = 0xFFF27D16,
            visualKind = OnboardingVisualKind.TRAIN_LCD,
            highlights = listOf(
                OnboardingHighlight(
                    title = "路線別デザインを忠実に再現",
                    caption = "埼京線E233系・JR東海315系・路線バス風の車内LCD表示を搭載"
                ),
                OnboardingHighlight(
                    title = "60fps追従＆トンネル自律航法",
                    caption = "ルート線を滑らかに追従し、地下やトンネル内でも進行を予測"
                ),
                OnboardingHighlight(
                    title = "運転台速度計＆デモ走行モード",
                    caption = "設定画面から現地に行かずに車内LCDの動作を体験可能"
                )
            )
        ),
        OnboardingSlide(
            id = "timetable_departure_sheet",
            stepLabel = "03 · TIMETABLE",
            title = "ひと目でわかる\n駅時刻表＆発車案内",
            subtitle = "地図を見ながら次の電車・バスを素早くチェック。停車駅・番線・編成両数まで分かりやすく表示します。",
            accentColorArgb = 0xFFEF6C00,
            secondaryColorArgb = 0xFF3949AB,
            visualKind = OnboardingVisualKind.TIMETABLE_SHEET,
            highlights = listOf(
                OnboardingHighlight(
                    title = "二層式ハーフ表示＆タブ切替",
                    caption = "地図を確認しながら直近便の時刻や停車駅をワンタップで比較"
                ),
                OnboardingHighlight(
                    title = "番線・両数・車両ビジュアル",
                    caption = "種別カラー・編成両数・路線ごとの車両デザインを一覧表示"
                ),
                OnboardingHighlight(
                    title = "電車もバスもシームレス確認",
                    caption = "最寄り駅やバス停をタップするだけで次の発車時刻をすぐ確認"
                )
            )
        ),
        OnboardingSlide(
            id = "realtime_service_status",
            stepLabel = "04 · LIVE STATUS",
            title = "遅延・運転見合わせも\nリアルタイムで即座に把握",
            subtitle = "JR東日本・JR東海（在来線＆東海道新幹線）・私鉄・バスの運行情報をまとめて確認。迂回検索もワンタップです。",
            accentColorArgb = 0xFFD93025,
            secondaryColorArgb = 0xFF1A73E8,
            visualKind = OnboardingVisualKind.REALTIME_STATUS,
            highlights = listOf(
                OnboardingHighlight(
                    title = "広域の運行情報を一括表示",
                    caption = "JR東日本・JR東海・首都圏私鉄・路線バスの遅延や見合わせに対応"
                ),
                OnboardingHighlight(
                    title = "ワンタップ迂回ルート検索",
                    caption = "トラブル発生時は該当路線の影響を避けた別ルートをすぐ提案"
                ),
                OnboardingHighlight(
                    title = "低速回線でも軽快な省通信設計",
                    caption = "128kbps環境でも負担にならないキャッシュ＆差分取得に対応"
                )
            )
        ),
        OnboardingSlide(
            id = "travel_and_daily_tools",
            stepLabel = "05 · SMART TOOLS",
            title = "毎日の移動も旅の計画も\nこれひとつで",
            subtitle = "AI旅行プランナー・路線制覇トラッカー・マイ駅ワンタップ・防災オフラインツールまで幅広くサポートします。",
            accentColorArgb = 0xFF6C47D9,
            secondaryColorArgb = 0xFF00A896,
            visualKind = OnboardingVisualKind.TRAVEL_TOOLS,
            highlights = listOf(
                OnboardingHighlight(
                    title = "AI旅行プランナー＆制覇トラッカー",
                    caption = "乗り鉄・観光プランの自動作成や、訪れた駅・路線の達成記録に対応"
                ),
                OnboardingHighlight(
                    title = "自宅・マイ駅ワンタップ帰宅",
                    caption = "よく使う駅や自宅を登録しておけば、いつでも素早くルート検索"
                ),
                OnboardingHighlight(
                    title = "防災＆鉄道趣味モードも搭載",
                    caption = "オフライン避難支援や、踏切・太陽ガイド付きの趣味モードも利用可能"
                )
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

    val currentSlide = slides[pagerState.currentPage.coerceIn(0, slides.lastIndex)]
    val accentColor by animateColorAsState(
        targetValue = Color(currentSlide.accentColorArgb),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "onboardingAccent"
    )
    val secondaryColor by animateColorAsState(
        targetValue = Color(currentSlide.secondaryColorArgb),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = "onboardingSecondary"
    )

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

    val backdropBrush = Brush.verticalGradient(
        colors = if (isDark) {
            listOf(
                accentColor.copy(alpha = 0.22f),
                cs.background,
                cs.background
            )
        } else {
            listOf(
                accentColor.copy(alpha = 0.11f),
                cs.background,
                cs.surfaceContainerLowest
            )
        }
    )

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.background
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(backdropBrush)
        ) {
            // 背景の淡いアンビエント円装飾
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            accentColor.copy(alpha = if (isDark) 0.18f else 0.12f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.85f, size.height * 0.12f),
                        radius = size.width * 0.65f
                    ),
                    radius = size.width * 0.65f,
                    center = Offset(size.width * 0.85f, size.height * 0.12f)
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            secondaryColor.copy(alpha = if (isDark) 0.14f else 0.09f),
                            Color.Transparent
                        ),
                        center = Offset(size.width * 0.12f, size.height * 0.36f),
                        radius = size.width * 0.55f
                    ),
                    radius = size.width * 0.55f,
                    center = Offset(size.width * 0.12f, size.height * 0.36f)
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
            ) {
                // トップバー
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = cs.surfaceContainerLowest.copy(alpha = if (isDark) 0.78f else 0.90f),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.25f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(accentColor)
                            )
                            Text(
                                text = "OfflineTransitMap",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface
                            )
                            Text(
                                text = "${pagerState.currentPage + 1} / ${slides.size}",
                                style = MaterialTheme.typography.labelSmall,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = !isLastPage || isReplay,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(180))
                    ) {
                        TextButton(
                            onClick = onFinish,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (isReplay) "閉じる" else "スキップ",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                }

                // スライド本体（左右スワイプ対応）
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                ) { pageIndex ->
                    val slide = slides[pageIndex]
                    val pageOffset = (
                        (pagerState.currentPage - pageIndex) + pagerState.currentPageOffsetFraction
                    ).absoluteValue.coerceIn(0f, 1f)

                    OnboardingSlidePage(
                        slide = slide,
                        pageOffset = pageOffset,
                        isDark = isDark
                    )
                }

                // ボトムナビゲーション（ドットインジケーター＋戻る／次へ・はじめる）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(top = 8.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // ページインジケーター（タップで任意スライドへ移動可能）
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        slides.forEachIndexed { index, _ ->
                            val isSelected = index == pagerState.currentPage
                            val width by animateDpAsState(
                                targetValue = if (isSelected) 28.dp else 8.dp,
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                label = "indicatorWidth_$index"
                            )
                            val dotColor by animateColorAsState(
                                targetValue = if (isSelected) accentColor else cs.outlineVariant,
                                animationSpec = tween(220),
                                label = "indicatorColor_$index"
                            )
                            Box(
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .height(8.dp)
                                    .width(width)
                                    .clip(CircleShape)
                                    .background(dotColor)
                                    .clickable {
                                        scope.launch { pagerState.animateScrollToPage(index) }
                                    }
                            )
                        }
                    }

                    // アクションボタン行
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
                                shape = RoundedCornerShape(14.dp),
                                border = BorderStroke(1.dp, cs.outlineVariant),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                modifier = Modifier.weight(0.36f)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "戻る",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1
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
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = accentColor,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
                            modifier = Modifier.weight(if (pagerState.currentPage > 0) 0.64f else 1f)
                        ) {
                            Text(
                                text = when {
                                    isLastPage && isReplay -> "マップに戻る"
                                    isLastPage -> "はじめる"
                                    else -> "次へ"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = if (isLastPage) Icons.Filled.Check else Icons.AutoMirrored.Filled.ArrowForward,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingSlidePage(
    slide: OnboardingSlide,
    pageOffset: Float,
    isDark: Boolean
) {
    val cs = MaterialTheme.colorScheme
    val accent = Color(slide.accentColorArgb)
    val secondary = Color(slide.secondaryColorArgb)
    val scrollState = rememberScrollState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(horizontal = 20.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        // ヒーロープレビューカード（スワイプ連動の軽やかなスケール＆フェード）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    val scale = 1f - (pageOffset * 0.05f)
                    scaleX = scale
                    scaleY = scale
                    alpha = 1f - (pageOffset * 0.25f)
                }
        ) {
            OnboardingHeroPreview(
                visualKind = slide.visualKind,
                accent = accent,
                secondary = secondary,
                isDark = isDark
            )
        }

        // ステップバッジ＋タイトル＋サブタイトル
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = accent.copy(alpha = if (isDark) 0.22f else 0.12f)
            ) {
                Text(
                    text = slide.stepLabel,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                    color = if (isDark) accent.copy(alpha = 0.95f) else accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Text(
                text = slide.title,
                style = MaterialTheme.typography.headlineSmall.copy(
                    lineHeight = 32.sp,
                    fontWeight = FontWeight.ExtraBold
                ),
                color = cs.onSurface
            )

            Text(
                text = slide.subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                color = cs.onSurfaceVariant
            )
        }

        // 特徴ハイライトリスト
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = cs.surfaceContainerLowest.copy(alpha = if (isDark) 0.84f else 0.96f),
            border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.65f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                slide.highlights.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(accent.copy(alpha = if (isDark) 0.24f else 0.13f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = accent,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = cs.onSurface
                            )
                            Text(
                                text = item.caption,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                color = cs.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

@Composable
private fun OnboardingHeroPreview(
    visualKind: OnboardingVisualKind,
    accent: Color,
    secondary: Color,
    isDark: Boolean
) {
    val cardBg = if (isDark) Color(0xFF141D2C) else Color(0xFFFFFFFF)
    val frameBrush = Brush.linearGradient(
        colors = listOf(
            accent.copy(alpha = if (isDark) 0.34f else 0.16f),
            secondary.copy(alpha = if (isDark) 0.24f else 0.12f)
        )
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cardBg,
        border = BorderStroke(1.2.dp, accent.copy(alpha = if (isDark) 0.42f else 0.26f)),
        shadowElevation = if (isDark) 0.dp else 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(198.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(frameBrush)
                .padding(14.dp)
        ) {
            when (visualKind) {
                OnboardingVisualKind.OFFLINE_MAP -> OfflineMapPreviewContent(accent, secondary, isDark)
                OnboardingVisualKind.TRAIN_LCD -> TrainLcdPreviewContent(accent, secondary, isDark)
                OnboardingVisualKind.TIMETABLE_SHEET -> TimetablePreviewContent(accent, secondary, isDark)
                OnboardingVisualKind.REALTIME_STATUS -> RealtimeStatusPreviewContent(accent, secondary, isDark)
                OnboardingVisualKind.TRAVEL_TOOLS -> TravelToolsPreviewContent(accent, secondary, isDark)
            }
        }
    }
}

@Composable
private fun OfflineMapPreviewContent(accent: Color, secondary: Color, isDark: Boolean) {
    val mapBg = if (isDark) Color(0xFF0E1624) else Color(0xFFF3F6FA)
    val gridColor = if (isDark) Color(0xFF213047) else Color(0xFFDCE5F0)
    val textColor = if (isDark) Color(0xFFE8EEF8) else Color(0xFF1B2430)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = mapBg,
        modifier = Modifier.fillMaxSize()
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                // 道路グリッド
                for (i in 1..5) {
                    val y = h * (i / 6f)
                    drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 2f)
                }
                for (i in 1..6) {
                    val x = w * (i / 7f)
                    drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 2f)
                }
                // 鉄道路線（背景）
                drawLine(
                    color = secondary.copy(alpha = 0.55f),
                    start = Offset(w * 0.06f, h * 0.74f),
                    end = Offset(w * 0.94f, h * 0.24f),
                    strokeWidth = 7f,
                    cap = StrokeCap.Round
                )
                // メイン乗換ルート（青線＋白縁取り）
                val routePath = Path().apply {
                    moveTo(w * 0.14f, h * 0.72f)
                    lineTo(w * 0.42f, h * 0.54f)
                    lineTo(w * 0.62f, h * 0.46f)
                    lineTo(w * 0.84f, h * 0.28f)
                }
                drawPath(
                    path = routePath,
                    color = Color.White.copy(alpha = if (isDark) 0.35f else 0.92f),
                    style = Stroke(width = 16f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = routePath,
                    color = accent,
                    style = Stroke(width = 9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // 駅ノード
                val stops = listOf(
                    Offset(w * 0.14f, h * 0.72f),
                    Offset(w * 0.42f, h * 0.54f),
                    Offset(w * 0.62f, h * 0.46f),
                    Offset(w * 0.84f, h * 0.28f)
                )
                stops.forEachIndexed { idx, pt ->
                    val outerR = if (idx == 0 || idx == stops.lastIndex) 12f else 9f
                    drawCircle(color = accent, radius = outerR, center = pt)
                    drawCircle(color = Color.White, radius = outerR * 0.52f, center = pt)
                }
            }

            // 左上：OFFLINEバッジ
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = secondary,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(10.dp)
            ) {
                Text(
                    text = "OFFLINE READY",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    fontWeight = FontWeight.ExtraBold,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                )
            }

            // 下部：ミニルートカード
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isDark) Color(0xEE182336) else Color(0xF5FFFFFF),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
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
                            tint = accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "新宿 → 高尾",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                color = textColor
                            )
                            Text(
                                text = "電車＋バス · 乗換1回 · 通信なし",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = textColor.copy(alpha = 0.68f)
                            )
                        }
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = accent.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = "42分",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = accent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrainLcdPreviewContent(accent: Color, secondary: Color, isDark: Boolean) {
    val lcdBg = Color(0xFFF5F7FA)
    val headerText = Color(0xFF142130)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 本物風の車内LCDモニター枠
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = lcdBg,
            border = BorderStroke(1.5.dp, if (isDark) Color(0xFF3A4A63) else Color(0xFFCFD8E3)),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 上部ステータス帯
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF1A2533))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(4.dp),
                            color = secondary
                        ) {
                            Text(
                                text = "快速",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                            )
                        }
                        Text(
                            text = "静岡 ゆき",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color.White
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(4.dp),
                        color = Color.White.copy(alpha = 0.16f)
                    ) {
                        Text(
                            text = "3号車",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                        )
                    }
                }

                // 駅名ヘッダー
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "つぎは",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF475569)
                        )
                        Text(
                            text = "三 島",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.ExtraBold,
                            color = headerText
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        border = BorderStroke(1.5.dp, secondary),
                        color = Color.White
                    ) {
                        Text(
                            text = "CA 02",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = secondary,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                }

                // ライン色区切り帯
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .background(Brush.horizontalGradient(listOf(accent, secondary)))
                )

                // 停車駅バー＆所要分数
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    val stops = listOf("熱海" to "0", "函南" to "6", "三島" to "11", "沼津" to "16")
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(22.dp)
                            .align(Alignment.BottomCenter)
                    ) {
                        val barY = size.height * 0.5f
                        drawRoundRect(
                            color = secondary,
                            topLeft = Offset(0f, barY - 6.dp.toPx()),
                            size = Size(size.width, 12.dp.toPx()),
                            cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx())
                        )
                        val count = stops.size
                        for (i in 0 until count) {
                            val x = size.width * ((i + 0.5f) / count)
                            drawRoundRect(
                                color = Color.White,
                                topLeft = Offset(x - 10.dp.toPx(), barY - 4.dp.toPx()),
                                size = Size(20.dp.toPx(), 8.dp.toPx()),
                                cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx())
                            )
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .align(Alignment.TopCenter),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        stops.forEachIndexed { idx, (name, min) ->
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    fontWeight = if (idx == 2) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    color = if (idx == 2) secondary else headerText
                                )
                                Text(
                                    text = "${min}分",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                                    color = Color(0xFF64748B)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 下部：60fps追従ステータスバー
        Surface(
            shape = RoundedCornerShape(10.dp),
            color = if (isDark) Color(0xFF1B273A) else Color(0xFFFFFFFF),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.25f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "60fps追従ナビ · 自律航法スタンバイ",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "78 km/h",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.ExtraBold,
                    color = accent
                )
            }
        }
    }
}

@Composable
private fun TimetablePreviewContent(accent: Color, secondary: Color, isDark: Boolean) {
    val sheetBg = if (isDark) Color(0xFF161E2C) else Color(0xFFFFFFFF)
    val textColor = if (isDark) Color(0xFFEDF2F7) else Color(0xFF1B2430)
    val mutedColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF5F6B7A)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = sheetBg,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ハンドル＆路線ヘッダー
            Box(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .width(34.dp)
                    .height(3.5.dp)
                    .clip(CircleShape)
                    .background(mutedColor.copy(alpha = 0.35f))
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = Color(0xFF2E7D32)
                    ) {
                        Text(
                            text = "CB",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.ExtraBold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        color = accent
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
                        color = textColor
                    )
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = secondary.copy(alpha = if (isDark) 0.28f else 0.12f)
                ) {
                    Text(
                        text = "4両 · 2番線",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFA5B4FC) else secondary,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // 発車時刻タブ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("12:05", "12:34", "13:06", "13:38").forEachIndexed { idx, time ->
                    val active = idx == 0
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Medium,
                            color = if (active) accent else mutedColor
                        )
                        Spacer(Modifier.height(3.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.5.dp)
                                .background(if (active) accent else Color.Transparent, CircleShape)
                        )
                    }
                }
            }

            // 縦型タイムライン停車駅
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                listOf(
                    Triple("松田駅", "定刻出発予定 · 小田急線乗換", "12:05"),
                    Triple("相模金子駅", "定刻出発予定 · 1番線", "12:08"),
                    Triple("国府津駅", "終点 · 東海道本線乗換", "12:19")
                ).forEachIndexed { idx, (station, detail, time) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(if (idx == 0 || idx == 2) 10.dp else 7.dp)
                                .clip(CircleShape)
                                .background(if (idx == 0 || idx == 2) accent else accent.copy(alpha = 0.55f))
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = station,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = textColor,
                                maxLines = 1
                            )
                            Text(
                                text = detail,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                color = mutedColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = time,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RealtimeStatusPreviewContent(accent: Color, secondary: Color, isDark: Boolean) {
    val cardBg = if (isDark) Color(0xFF151E2E) else Color(0xFFFFFFFF)
    val textColor = if (isDark) Color(0xFFEDF2F7) else Color(0xFF1B2430)
    val mutedColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF5F6B7A)

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = cardBg,
        modifier = Modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // 事業者タブチップ
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf("すべて", "JR東日本", "JR東海", "私鉄・バス").forEachIndexed { idx, label ->
                    val selected = idx == 2
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (selected) secondary else mutedColor.copy(alpha = 0.14f)
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = if (selected) Color.White else textColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            // 遅延カード
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = if (isDark) 0.18f else 0.08f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.42f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "中央線快速",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFE65100)
                        ) {
                            Text(
                                text = "遅延",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "安全確認の影響で一部列車に遅れ",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = mutedColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(6.dp))
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = secondary
                        ) {
                            Text(
                                text = "迂回検索",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            // 平常運転カード
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = if (isDark) Color(0xFF1D293B) else Color(0xFFF6F8FB),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "東海道新幹線・御殿場線",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = textColor
                        )
                        Text(
                            text = "JR東海 公式フィード連携中",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = mutedColor
                        )
                    }
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = Color(0xFF1E8E3E)
                    ) {
                        Text(
                            text = "平常運転",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TravelToolsPreviewContent(accent: Color, secondary: Color, isDark: Boolean) {
    val tileBg = if (isDark) Color(0xFF172234) else Color(0xFFFFFFFF)
    val textColor = if (isDark) Color(0xFFEDF2F7) else Color(0xFF1B2430)
    val mutedColor = if (isDark) Color(0xFF94A3B8) else Color(0xFF5F6B7A)

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MiniToolTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                bg = tileBg,
                accent = accent,
                badge = "AI PLANNER",
                title = "AI旅行プラン",
                subtitle = "希望に合わせて行程作成",
                textColor = textColor,
                mutedColor = mutedColor
            )
            MiniToolTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                bg = tileBg,
                accent = secondary,
                badge = "CONQUEST",
                title = "路線制覇記録",
                subtitle = "乗車区間を自動でマップ塗り",
                textColor = textColor,
                mutedColor = mutedColor
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MiniToolTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                bg = tileBg,
                accent = Color(0xFF1A73E8),
                badge = "ONE-TAP",
                title = "自宅・マイ駅",
                subtitle = "ワンタップで帰宅ルート",
                textColor = textColor,
                mutedColor = mutedColor
            )
            MiniToolTile(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize(),
                bg = tileBg,
                accent = Color(0xFFEF6C00),
                badge = "SAFETY & HOBBY",
                title = "防災・趣味モード",
                subtitle = "避難支援＆踏切・太陽ガイド",
                textColor = textColor,
                mutedColor = mutedColor
            )
        }
    }
}

@Composable
private fun MiniToolTile(
    modifier: Modifier,
    bg: Color,
    accent: Color,
    badge: String,
    title: String,
    subtitle: String,
    textColor: Color,
    mutedColor: Color
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = bg,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 10.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = badge,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                fontWeight = FontWeight.ExtraBold,
                color = accent,
                maxLines = 1
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = mutedColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
