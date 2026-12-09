package com.example.offlinetransitmap

import android.content.Context
import android.location.Location
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextGeometricTransform
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.LocalDateTime
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

// 車内LCDモニター専用フォントセット
// 日本語: assets/fonts に TBUDゴシック等を配置すれば自動採用、未配置時は同梱の BIZ UDPゴシック（SIL OFL）を使用
// 英語・数字: assets/fonts に Helvetica を配置すれば自動採用、未配置時は同梱の Helvetica準拠欧文フォント（URW Nimbus Sans / OTF）を使用
private data class TrainLcdFontSet(
    val jp: FontFamily,
    val latin: FontFamily
)

private val bundledLcdJpFontFamily: FontFamily by lazy {
    FontFamily(
        Font(R.font.biz_udp_gothic_regular, FontWeight.Normal),
        Font(R.font.biz_udp_gothic_regular, FontWeight.Medium),
        Font(R.font.biz_udp_gothic_bold, FontWeight.SemiBold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.Bold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.ExtraBold),
        Font(R.font.biz_udp_gothic_bold, FontWeight.Black)
    )
}

private val bundledLcdLatinFontFamily: FontFamily by lazy {
    FontFamily(
        Font(R.font.lcd_helvetica_regular, FontWeight.Normal),
        Font(R.font.lcd_helvetica_regular, FontWeight.Medium),
        Font(R.font.lcd_helvetica_bold, FontWeight.SemiBold),
        Font(R.font.lcd_helvetica_bold, FontWeight.Bold),
        Font(R.font.lcd_helvetica_bold, FontWeight.ExtraBold),
        Font(R.font.lcd_helvetica_bold, FontWeight.Black)
    )
}

private val LocalLcdFonts = staticCompositionLocalOf {
    TrainLcdFontSet(jp = bundledLcdJpFontFamily, latin = bundledLcdLatinFontFamily)
}

@Volatile
private var cachedTrainLcdFonts: TrainLcdFontSet? = null

private fun resolveTrainLcdFonts(context: Context): TrainLcdFontSet {
    cachedTrainLcdFonts?.let { return it }
    val am = context.assets
    val files = runCatching { am.list("fonts")?.toList().orEmpty() }.getOrDefault(emptyList())

    fun loadCustomFamily(keywords: List<String>): FontFamily? {
        val matched = files.filter { name ->
            val lower = name.lowercase()
            (lower.endsWith(".ttf") || lower.endsWith(".otf")) &&
                keywords.any { lower.contains(it) }
        }
        if (matched.isEmpty()) return null
        val regularFile = matched.firstOrNull {
            val l = it.lowercase()
            l.contains("regular") || l.contains("medium") || l.contains("_r.") || l.contains("-r.")
        } ?: matched.first()
        val boldFile = matched.firstOrNull {
            val l = it.lowercase()
            l.contains("bold") || l.contains("heavy") || l.contains("_b.") || l.contains("-b.")
        } ?: regularFile
        return runCatching {
            FontFamily(
                Font("fonts/$regularFile", am, FontWeight.Normal),
                Font("fonts/$regularFile", am, FontWeight.Medium),
                Font("fonts/$boldFile", am, FontWeight.SemiBold),
                Font("fonts/$boldFile", am, FontWeight.Bold),
                Font("fonts/$boldFile", am, FontWeight.ExtraBold),
                Font("fonts/$boldFile", am, FontWeight.Black)
            )
        }.getOrNull()
    }

    val jpFamily = loadCustomFamily(listOf("tbud", "shingo", "bizud")) ?: bundledLcdJpFontFamily
    val latinFamily = loadCustomFamily(listOf("helvetica")) ?: bundledLcdLatinFontFamily
    return TrainLcdFontSet(jp = jpFamily, latin = latinFamily).also { cachedTrainLcdFonts = it }
}

// 車内LCDモニター（JR東日本 E233系 トレインビジョン / LCD Studio準拠）の走行フェーズ
enum class TrainLcdPhase {
    BEFORE_DEPARTURE, // 「この電車は / This train is bound for / このでんしゃは」
    NEXT_STATION,     // 「次は / Next / つぎは」
    ARRIVING_AT,      // 「まもなく / Arriving at / まもなく」
    STOPPING_AT,      // 「ただいま / Now Stopping at / ただいま」
    STATION_TRANSFER  // 「のりかえ / Transfer Guide / のりかえ」（駅構内立体構造図＆乗換ルートナビ）
}

// 駅構内の立体乗換における階層移動パターン（1039_all.png 構内立体図準拠）
enum class TransferVerticalDirection {
    DOWN_TO_UNDERGROUND, // 高架/地上ホーム ➔ 下り階段・ES ➔ コンコース ➔ 地下ホーム (例: 東京駅 中央線3F➔京葉線B4F/総武快速B5F/丸ノ内線B2F)
    DOWN_THEN_UP,        // 高架ホーム ➔ 下り階段で1F通路 ➔ 上り階段で別ホーム (例: 東京駅 中央線3F➔中央通路1F➔山手・東海道・新幹線)
    UP_OVERBRIDGE,       // 地上ホーム ➔ 上り階段・ESで橋上改札/連絡通路(2F) ➔ 下り階段で乗換ホーム (例: 新宿・立川・八王子・高尾・大月・分倍河原)
    SAME_PLATFORM,       // 同一ホーム対面乗換・直結乗換 (例: 御茶ノ水 中央線⇄総武線, 北野 京王線⇄高尾線, 調布 B2F⇄B3F)
    UNDERGROUND_MULTI    // 地下/高架コンコース経由の多階層連絡 (例: 渋谷・池袋・明大前)
}

// 構内立体図上に配置する周辺番線・通路・改札ランドマーク (1039_all.png風)
data class StationLandmarkZone(
    val labelJp: String,
    val labelEn: String,
    val floorTag: String,
    val relX: Float,
    val relY: Float,
    val color: Color
)

// 駅構内立体構造図＆乗換ナビゲーション情報（目印・看板色・進行方向・初心者向け迷い防止ガイド付き）
data class StationTransferStructureInfo(
    val stationKanji: String,
    val stationRomaji: String,
    val fromLineName: String,
    val fromLineEn: String,
    val fromLineColor: Color,
    val fromPlatformJp: String,
    val fromPlatformEn: String,
    val fromFloorJp: String,
    val fromFloorEn: String,
    val recommendedCar: Int,
    val nearFacilityJp: String,
    val nearFacilityEn: String,
    val elevatorCar: Int,
    val concourseNameJp: String,
    val concourseNameEn: String,
    val concourseFloorJp: String,
    val concourseFloorEn: String,
    val hasTransferGate: Boolean,
    val transferGateNameJp: String,
    val transferGateNameEn: String,
    val toLineName: String,
    val toLineEn: String,
    val toLineColor: Color,
    val toLinePrefix: String,
    val toPlatformJp: String,
    val toPlatformEn: String,
    val toFloorJp: String,
    val toFloorEn: String,
    val toHeadsignJp: String,
    val toHeadsignEn: String,
    val nextDepTimeHm: String,
    val estWalkMinutes: Int,
    val verticalDir: TransferVerticalDirection,
    val step1Jp: String,
    val step2Jp: String,
    val step3Jp: String,
    val step1En: String,
    val step2En: String,
    val step3En: String,
    val contextZones: List<StationLandmarkZone>,
    // 初めての駅でも迷わないための具体的な目印・看板・方向ガイド
    val carPositionHintJp: String = "ホーム中ほど",
    val carPositionHintEn: String = "Middle of platform",
    val orientationBannerJp: String = "⬅ 丸の内・西口側 ｜ 八重洲・東口側 ➡",
    val orientationBannerEn: String = "⬅ West / Marunouchi ｜ East / Yaesu ➡",
    val signboardCueJp: String = "頭上の路線カラー案内板が目印",
    val signboardCueEn: String = "Follow overhead line-color signs",
    val keyLandmarkJp: String = "連絡通路・案内サインに沿って移動",
    val keyLandmarkEn: String = "Follow transfer passage signs",
    val concoursePinLabelJp: String = "📍目印",
    val concoursePinLabelEn: String = "📍Landmark",
    val beginnerTipJp: String = "改札口は出ずに構内の乗換案内サインに従って進んでください",
    val beginnerTipEn: String = "Stay inside the gates and follow transfer signs"
)

// 3言語サイクル表示モード（漢字 → 英語 → ひらがな）
enum class TrainLcdLangMode {
    KANJI,
    ENGLISH,
    HIRAGANA
}

// 現地に行かずに車内LCDの動作・フェーズを確認するためのテストコントローラー
object LcdTestController {
    var autoDemo by mutableStateOf(false)
    var phaseOverride by mutableStateOf<TrainLcdPhase?>(null)
    var stopIndexOverride by mutableIntStateOf(1)
    var twoRowOverride by mutableStateOf<Boolean?>(null)

    fun reset() {
        autoDemo = false
        phaseOverride = null
        stopIndexOverride = 1
        twoRowOverride = null
    }
}

// 路線テーマ・駅ナンバリング情報
data class TrainLineVisualTheme(
    val lineColor: Color,
    val linePrefix: String,
    val isCircleBadge: Boolean = false
)

// LCDモニター上の1駅分の表示データ
data class TrainLcdStopItem(
    val index: Int,
    val kanji: String,
    val hiragana: String,
    val romaji: String,
    val stationNumberCode: String, // 例: "JA-25"
    val stationNumberDigits: String, // 例: "25"
    val minutesFromNow: Int,
    val isAlightStation: Boolean,
    val isPassStation: Boolean = false, // 通過駅（快速・特快・特急等で停車しない駅）は true
    val transferLines: List<TrainTransferBadgeInfo>
)

data class TrainTransferBadgeInfo(
    val prefix: String,
    val nameJp: String,
    val nameEn: String,
    val color: Color
)

// ホーム構造図上の設備種別（階段・エスカレーター・エレベーター）
enum class PlatformFacilityKind {
    STAIRS_ESCALATOR, // 階段＋エスカレーター併設
    STAIRS_ONLY,      // 階段のみ
    ESCALATOR_ONLY,   // エスカレーターのみ
    ELEVATOR          // エレベーター
}

// ホーム上の1箇所分の構造物データ（号車位置・種別・出口/乗換案内ラベル）
data class PlatformFacilityItem(
    val carNo: Int,
    val kind: PlatformFacilityKind,
    val labelJp: String,
    val labelEn: String,
    val isTransfer: Boolean = false
)

// 駅ごとの実際のホーム構造図＆推奨号車（階段・エスカレーターに近い号車 / ターミナル乗換しやすい号車）
data class StationPlatformLayoutInfo(
    val stationKanji: String,
    val isTerminalOrTransfer: Boolean,
    val stairsEscalatorCars: List<Int>,
    val transferRecommendedCars: List<Int>,
    val elevatorCars: List<Int>,
    val facilities: List<PlatformFacilityItem>,
    val transferSummaryJp: String = "",
    val transferSummaryEn: String = "",
    val exitSummaryJp: String = "",
    val exitSummaryEn: String = ""
)

// GPSおよび時刻表から特定された現在のLCD状態
data class TrainLcdResolvedState(
    val phase: TrainLcdPhase,
    val prevStopIndex: Int,
    val targetStopIndex: Int,
    val segmentProgress: Float, // 0.0f (前駅) 〜 1.0f (次駅)
    val allStops: List<TrainLcdStopItem>,
    val alightStopIndex: Int
)

// 埼京線 E233-7000（三菱セサミクロ）1920x1080実車動画 33msコマ実測準拠の言語切替定数
// 順序: 漢字(3.0秒) -> 英語(3.0秒) -> ひらがな(3.0秒)
// 切替時間: 520ms、イージング: LinearEasing（実測で等速±0.4px一致）
internal const val LCD_LANG_HOLD_KANJI_MS = 3000L
internal const val LCD_LANG_HOLD_ENGLISH_MS = 3000L
internal const val LCD_LANG_HOLD_HIRAGANA_MS = 3000L
internal const val LCD_LANG_CYCLE_TOTAL_MS =
    LCD_LANG_HOLD_KANJI_MS + LCD_LANG_HOLD_ENGLISH_MS + LCD_LANG_HOLD_HIRAGANA_MS
internal const val LCD_LANG_TRANSITION_DURATION_MS = 520
internal const val LCD_STATION_ROLL_PIVOT_RATIO = 0.42f
internal val LcdLangTransitionEasing = LinearEasing

// 下部画面切替(580ms)・路線図フェード用の既存イージング
private val LcdSmoothEase = CubicBezierEasing(0.18f, 0.18f, 0.24f, 1.0f)

internal data class LcdLangCrossfadeFrame(
    val oldAlpha: Float,
    val newAlpha: Float
)

internal fun computeLcdLangCrossfadeFrame(
    progress: Float
): LcdLangCrossfadeFrame {
    val t = progress.coerceIn(0f, 1f)
    return LcdLangCrossfadeFrame(
        oldAlpha = 1f - t,
        newAlpha = t
    )
}

internal data class LcdStationRollFrame(
    val oldAlpha: Float,
    val oldScaleY: Float,
    val oldTranslationYPx: Float,
    val newAlpha: Float,
    val newScaleY: Float,
    val newTranslationYPx: Float
)

/**
 * 埼京線実車LCDの中央駅名（北与野 -> Kita-Yono -> きたよの）潰れロール＋同時クロスフェード。
 * - 等速520ms (LinearEasing) で、ヘッダー高さH基準のコンパクトな上下位置（±0.42H）へ線形スケール＆線形移動
 * - 旧駅名: scaleY 1→0、translationY 0→+0.42H（下端緑ラインの内側でコンパクトに潰れてフェードアウト）、alpha 1→0
 * - 新駅名: scaleY 0→1、translationY -0.42H→0（上端内側から平たく現れ縦に伸びながら中央へ降りる）、alpha 0→1
 * - graphicsLayer（alpha / scaleY / translationY）のみで描画し、レイアウト再計算を一切発生させない。
 */
internal fun computeLcdStationRollFrame(
    progress: Float,
    containerHeightPx: Float
): LcdStationRollFrame {
    val t = progress.coerceIn(0f, 1f)
    val pivotDist = containerHeightPx * LCD_STATION_ROLL_PIVOT_RATIO
    return LcdStationRollFrame(
        oldAlpha = 1f - t,
        oldScaleY = (1f - t).coerceAtLeast(0.001f),
        oldTranslationYPx = pivotDist * t,
        newAlpha = t,
        newScaleY = t.coerceAtLeast(0.001f),
        newTranslationYPx = -pivotDist * (1f - t)
    )
}

/**
 * 種別・行先・「次は/Next」・号車表示用の同時クロスフェード（実車埼京線LCD準拠）。
 * - 枠（種別バッジ・号車プレート・ナンバリング・線）は動かさず、内部テキストのみ同位置で同時クロスフェード。
 * - graphicsLayer（alpha）のみをアニメーションし、レイアウト再計算を行わない。
 */
@Composable
private fun <T> LcdLangCrossfade(
    previousState: T,
    currentState: T,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable (T) -> Unit
) {
    val isSame = (previousState == currentState)
    Box(
        modifier = modifier,
        contentAlignment = contentAlignment
    ) {
        if (!isSame) {
            Box(
                modifier = Modifier.graphicsLayer {
                    alpha = computeLcdLangCrossfadeFrame(progressProvider()).oldAlpha
                },
                contentAlignment = contentAlignment
            ) {
                content(previousState)
            }
        }
        Box(
            modifier = Modifier.graphicsLayer {
                val t = if (isSame) 1f else progressProvider()
                alpha = computeLcdLangCrossfadeFrame(t).newAlpha
            },
            contentAlignment = contentAlignment
        ) {
            content(currentState)
        }
    }
}

/**
 * 中央の特大駅名用 縦潰れロール＋同時クロスフェード（実車埼京線LCD 33ms実測準拠）。
 * - 内部Boxを fillMaxSize() にしてコンテナ高さ（中段ヘッダー高さ64dp）基準の ±0.67H 消失点ロールを実現。
 */
@Composable
private fun <T> LcdStationCylinderRoll(
    previousState: T,
    currentState: T,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable (T) -> Unit
) {
    val isSame = (previousState == currentState)
    Box(
        modifier = modifier,
        contentAlignment = contentAlignment
    ) {
        if (!isSame) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val frame = computeLcdStationRollFrame(progressProvider(), size.height)
                        alpha = frame.oldAlpha
                        scaleY = frame.oldScaleY
                        translationY = frame.oldTranslationYPx
                    },
                contentAlignment = contentAlignment
            ) {
                content(previousState)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = if (isSame) 1f else progressProvider()
                    val frame = computeLcdStationRollFrame(t, size.height)
                    alpha = frame.newAlpha
                    scaleY = frame.newScaleY
                    translationY = frame.newTranslationYPx
                },
            contentAlignment = contentAlignment
        ) {
            content(currentState)
        }
    }
}

/**
 * 電車の車内LCD案内モニター（トレインビジョン / LCD Studio 完全再現コンポーネント）
 */
@Composable
fun TrainLcdMonitorCard(
    guidance: Guidance?,
    itinerary: Itinerary?,
    location: Location?,
    modifier: Modifier = Modifier,
    testPhaseOverride: TrainLcdPhase? = LcdTestController.phaseOverride,
    testStopIndexOverride: Int? = if (LcdTestController.phaseOverride != null || LcdTestController.autoDemo) LcdTestController.stopIndexOverride else null,
    testProgressOverride: Float? = null,
    testTwoRowOverride: Boolean? = LcdTestController.twoRowOverride,
    introAnimationEnabled: Boolean = true,
    introReplayKey: Int = 0
) {
    val legs = itinerary?.legs ?: emptyList()

    // 新しいルートでナビを開始した際（routeKeyが変わった際）、テスト用プリセット("test_"始まり)でなければ
    // 前回のテストモード状態（STATION_TRANSFER や stopIndexOverride=13 で吉祥寺に固定される現象）を自動リセットする
    LaunchedEffect(itinerary?.routeKey) {
        val rk = itinerary?.routeKey.orEmpty()
        if (!rk.startsWith("test_")) {
            LcdTestController.reset()
        }
    }

    // 1秒周期で現在時刻・コロン点滅・多言語サイクルを更新（バックグラウンド・画面OFF時は停止して省電力化）
    var tickMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lcdForeground = NavigationState.isAppForeground
    LaunchedEffect(lcdForeground) {
        if (!lcdForeground) return@LaunchedEffect
        while (true) {
            tickMillis = System.currentTimeMillis()
            val sleepMs = (1000L - (tickMillis % 1000L)).coerceIn(250L, 1000L)
            delay(sleepMs)
        }
    }

    val now = LocalDateTime.now()
    val colonVisible = ((tickMillis / 1000L) % 2L) == 0L

    // 埼京線実車準拠の3言語サイクル: 漢字(3.0秒) -> 英語(3.0秒) -> ひらがな(3.0秒)
    val langCycleMs = tickMillis % LCD_LANG_CYCLE_TOTAL_MS
    val langMode = when {
        langCycleMs < LCD_LANG_HOLD_KANJI_MS -> TrainLcdLangMode.KANJI
        langCycleMs < LCD_LANG_HOLD_KANJI_MS + LCD_LANG_HOLD_ENGLISH_MS -> TrainLcdLangMode.ENGLISH
        else -> TrainLcdLangMode.HIRAGANA
    }

    // 種別・行先・駅名・「次は/Next」・号車表示の全5要素を完全同タイミングで動かす共有Animatable
    var prevLangMode by remember { mutableStateOf(langMode) }
    var activeLangMode by remember { mutableStateOf(langMode) }
    var langAnimToken by remember { mutableIntStateOf(0) }
    var langAnimStartedToken by remember { mutableIntStateOf(0) }
    val sharedLangProgress = remember { Animatable(1f) }

    if (langMode != activeLangMode) {
        prevLangMode = activeLangMode
        activeLangMode = langMode
        langAnimToken++
    }

    LaunchedEffect(langAnimToken) {
        if (langAnimToken > 0) {
            sharedLangProgress.snapTo(0f)
            langAnimStartedToken = langAnimToken
            sharedLangProgress.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = LCD_LANG_TRANSITION_DURATION_MS,
                    easing = LcdLangTransitionEasing
                )
            )
        }
    }

    val syncedLangProgressProvider: () -> Float = {
        if (langAnimStartedToken == langAnimToken) sharedLangProgress.value else 0f
    }
    val prevTopEnglish = (prevLangMode == TrainLcdLangMode.ENGLISH)
    val curTopEnglish = (activeLangMode == TrainLcdLangMode.ENGLISH)

    val transitIndices = remember(legs) {
        legs.indices.filter { !legs[it].isWalk && legs[it].lineName != "自転車" }
    }

    // 乗換移動中かどうか判定:
    //   - Navigation.kt の Guidance が「乗換: ...」を返している場合
    //   - または前の鉄道Legが到着済み（または到着15秒前以降）かつ次の鉄道Legの発車前の時間帯
    val transferPair = remember(legs, transitIndices, now, guidance?.title) {
        var found: Pair<Int, Int>? = null
        val isGuidanceTransfer = guidance?.title?.startsWith("乗換:") == true
        for (k in 1 until transitIndices.size) {
            val prevIdx = transitIndices[k - 1]
            val nextIdx = transitIndices[k]
            val prevL = legs[prevIdx]
            val nextL = legs[nextIdx]
            val afterPrevArr = prevL.arrTime != null && !now.isBefore(prevL.arrTime.minusSeconds(15))
            val beforeNextDep = nextL.depTime == null || now.isBefore(nextL.depTime)
            if ((afterPrevArr && beforeNextDep) || (isGuidanceTransfer && beforeNextDep)) {
                found = Pair(prevIdx, nextIdx)
                break
            }
        }
        found
    }

    val activeLegIndex = transferPair?.first ?: legs.indexOfFirst { leg ->
        !leg.isWalk && leg.lineName != "自転車" &&
            (leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(2)))
    }.let { idx ->
        if (idx >= 0) idx else legs.indexOfFirst { !it.isWalk && it.lineName != "自転車" }
    }

    val trainLeg = legs.getOrNull(activeLegIndex)
    if (trainLeg == null) {
        TopManeuverCard(guidance = guidance, modifier = modifier)
        return
    }

    // 乗換案内がある場合、次に乗る鉄道・バスLegを取得
    val nextTransitLeg = remember(legs, activeLegIndex, transferPair) {
        if (transferPair != null) {
            legs.getOrNull(transferPair.second)
        } else if (activeLegIndex >= 0 && activeLegIndex + 1 < legs.size) {
            legs.drop(activeLegIndex + 1).firstOrNull { !it.isWalk && it.lineName != "自転車" }
        } else null
    }

    val effectiveTestPhaseOverride = testPhaseOverride ?: if (transferPair != null) {
        TrainLcdPhase.STATION_TRANSFER
    } else null
    val effectiveTestStopIndexOverride = testStopIndexOverride ?: if (transferPair != null) {
        (trainLeg.intermediateStops.size - 1).coerceAtLeast(1)
    } else null

    // 1. 路線カラーと路線記号(JA, JC, CO, CA, JY, KO, OH等)を解決
    val inferredOperatorLabel = remember(trainLeg.operatorLabel, trainLeg.lineName, trainLeg.intermediateStops, trainLeg.fromName, trainLeg.toName) {
        if (trainLeg.operatorLabel.isNotBlank()) {
            trainLeg.operatorLabel
        } else {
            val allNames = (trainLeg.intermediateStops + listOf(trainLeg.fromName, trainLeg.toName))
                .map { cleanStationKanjiKey(it) }
            val hasJrCentralOnlyStop = allNames.any { st ->
                st != "熱海" && stationNumberExactMap["CA"]?.containsKey(st) == true
            }
            if (hasJrCentralOnlyStop && (trainLeg.lineName.contains("東海道") || trainLeg.lineName.contains("ライナー") || trainLeg.lineName.contains("サンライズ"))) {
                "JR東海"
            } else {
                ""
            }
        }
    }
    val lineTheme = remember(trainLeg.lineName, inferredOperatorLabel, trainLeg.lineColor) {
        resolveTrainLineTheme(trainLeg.lineName, inferredOperatorLabel, trainLeg.lineColor)
    }
    val lineColor = lineTheme.lineColor
    val isJrCentral315 = remember(
        trainLeg.lineName,
        inferredOperatorLabel,
        lineTheme.linePrefix,
        trainLeg.fromName,
        trainLeg.toName,
        trainLeg.intermediateStops
    ) {
        isJrCentral315LcdSection(
            lineName = trainLeg.lineName,
            operatorLabel = inferredOperatorLabel,
            linePrefix = lineTheme.linePrefix,
            stopNames = trainLeg.intermediateStops + listOf(trainLeg.fromName, trainLeg.toName)
        )
    }

    // 2. 種別・行先・編成両数の解決（事業者・路線ごとの実車三菱セサミクロ／JR東海315系種別カラー準拠）
    val rawTrainType = trainLeg.trainType.ifBlank { if (isJrCentral315) "普通" else "各駅停車" }
    val (typeJp, typeEn, typeBadgeColor) = remember(rawTrainType, lineColor, trainLeg.lineName, inferredOperatorLabel) {
        resolveTrainTypeDisplay(rawTrainType, lineColor, trainLeg.lineName, inferredOperatorLabel)
    }

    val resolvedTrainHeadsign = YamanoteHeadsignResolver.resolveHeadsign(
        lineName = trainLeg.lineName,
        rawHeadsign = trainLeg.headsign,
        currentStation = trainLeg.fromName,
        nextStation = trainLeg.intermediateStops.getOrNull(1) ?: trainLeg.toName
    )
    val isAspectHeadsign = resolvedTrainHeadsign.trim().endsWith("方面")
    val headsignSuffixKanji = if (isAspectHeadsign) "方面" else "行"
    val headsignSuffixHira = if (isAspectHeadsign) "ほうめん" else "ゆき"
    val rawHeadsign = resolvedTrainHeadsign
        .removeSuffix("行き")
        .removeSuffix("行")
        .removeSuffix("ゆき")
        .removeSuffix("方面")
        .trim()
        .ifBlank { trainLeg.toName.removeSuffix("駅").trim() }
    val headsignKanji = rawHeadsign.removeSuffix("駅").trim()
    val headsignHiragana = remember(resolvedTrainHeadsign, headsignKanji, trainLeg.headsignKana) {
        YamanoteHeadsignResolver.aspectBodyHiragana(resolvedTrainHeadsign)
            ?: resolveStationHiragana(headsignKanji, trainLeg.headsignKana)
    }
    val headsignRomaji = remember(resolvedTrainHeadsign, headsignKanji, headsignHiragana) {
        YamanoteHeadsignResolver.aspectRomaji(resolvedTrainHeadsign)
            ?: resolveStationRomaji(headsignKanji, headsignHiragana)
    }

    val carCount = remember(
        trainLeg.lineName,
        trainLeg.trainType,
        trainLeg.headsign,
        trainLeg.fromName,
        trainLeg.toName,
        trainLeg.intermediateStops,
        trainLeg.tripRemainingStops
    ) {
        resolveRealisticCarCount(trainLeg)
    }

    // 3. GPS位置と時刻表（およびテストモードオーバーライド）から現在の走行フェーズと各駅の所要分数を特定
    //    500ms毎の時計・言語切替tickで通過駅展開や辞書解決が毎回再実行されてアニメーションが引っかからないよう remember キャッシュ
    val stateTimeBucket = tickMillis / 5000L
    val lcdState = remember(
        trainLeg,
        guidance,
        location?.latitude,
        location?.longitude,
        location?.time,
        stateTimeBucket,
        lineTheme.linePrefix,
        effectiveTestPhaseOverride,
        effectiveTestStopIndexOverride,
        testProgressOverride
    ) {
        resolveTrainLcdState(
            trainLeg = trainLeg,
            guidance = guidance,
            location = location,
            now = now,
            linePrefix = lineTheme.linePrefix,
            testPhaseOverride = effectiveTestPhaseOverride,
            testStopIndexOverride = effectiveTestStopIndexOverride,
            testProgressOverride = testProgressOverride
        )
    }

    val phase = lcdState.phase
    val targetStop = lcdState.allStops.getOrElse(lcdState.targetStopIndex) {
        lcdState.allStops.lastOrNull() ?: TrainLcdStopItem(
            index = 0,
            kanji = trainLeg.toName,
            hiragana = resolveStationHiragana(trainLeg.toName, ""),
            romaji = resolveStationRomaji(trainLeg.toName, ""),
            stationNumberCode = "${lineTheme.linePrefix}-01",
            stationNumberDigits = "01",
            minutesFromNow = 2,
            isAlightStation = true,
            transferLines = emptyList()
        )
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val takaoArrivalGuidance = remember(
        targetStop.kanji,
        trainLeg.tripNo,
        trainLeg.lineName,
        trainLeg.trainType,
        headsignKanji,
        trainLeg.fromName,
        trainLeg.toName,
        trainLeg.depTime,
        trainLeg.arrTime,
        trainLeg.intermediateStops,
        trainLeg.tripRemainingStops,
        trainLeg.platform,
        trainLeg.arrivalPlatform
    ) {
        if (TakaoPlatformDoorResolver.isTakaoStation(targetStop.kanji)) {
            val db = TakaoPlatformDoorResolver.obtainDatabase(context)
            val estArrTime = TakaoPlatformDoorResolver.estimateTakaoArrivalTime(trainLeg)
            val allStopsForTakao = if (trainLeg.tripRemainingStops.isNotEmpty()) {
                trainLeg.tripRemainingStops
            } else {
                trainLeg.intermediateStops
            }
            val takaoHint = when {
                TakaoPlatformDoorResolver.isTakaoStation(trainLeg.toName) && trainLeg.arrivalPlatform.isNotBlank() -> trainLeg.arrivalPlatform
                TakaoPlatformDoorResolver.isTakaoStation(trainLeg.fromName) && trainLeg.platform.isNotBlank() -> trainLeg.platform
                else -> null
            }
            TakaoPlatformDoorResolver.resolveTakaoArrival(
                db = db,
                tripNo = trainLeg.tripNo,
                arrivalTime = estArrTime,
                lineName = trainLeg.lineName,
                trainType = trainLeg.trainType,
                headsign = headsignKanji,
                fromName = trainLeg.fromName,
                toName = trainLeg.toName,
                stops = allStopsForTakao,
                rawPlatformHint = takaoHint
            )
        } else null
    }

    // 対象駅のホーム構造図・階段/エスカレーター号車・ターミナル乗換推奨号車を解決
    val platformLayout = remember(targetStop.kanji, trainLeg.lineName, carCount, nextTransitLeg?.lineName, takaoArrivalGuidance) {
        val baseLayout = resolveStationPlatformLayout(
            stationKanji = targetStop.kanji,
            lineName = trainLeg.lineName,
            totalCars = carCount,
            nextLegLineName = nextTransitLeg?.lineName ?: ""
        )
        if (takaoArrivalGuidance != null) {
            baseLayout.copy(
                exitSummaryJp = "${takaoArrivalGuidance.platformText}着(${takaoArrivalGuidance.doorSideLabel}扉) · 3・6号車",
                exitSummaryEn = "Track ${takaoArrivalGuidance.platformNumber} (${if (takaoArrivalGuidance.isLeftDoor) "Left" else "Right"} Door) · Car 3, 6"
            )
        } else {
            baseLayout
        }
    }

    // 対象駅の構内立体構造図＆乗換ナビゲーション情報を解決（1039_all.png 構内立体図準拠）
    val transferStructure = remember(
        targetStop.kanji,
        trainLeg.lineName,
        trainLeg.platform,
        trainLeg.arrivalPlatform,
        takaoArrivalGuidance,
        carCount,
        nextTransitLeg?.lineName,
        nextTransitLeg?.platform,
        nextTransitLeg?.headsign,
        nextTransitLeg?.depTime
    ) {
        val targetClean = cleanStationKanjiKey(targetStop.kanji)
        val toClean = cleanStationKanjiKey(trainLeg.toName)
        val effectiveFromPlatform = when {
            takaoArrivalGuidance != null -> takaoArrivalGuidance.platformText
            targetClean == toClean && trainLeg.arrivalPlatform.isNotBlank() -> trainLeg.arrivalPlatform
            else -> trainLeg.platform
        }
        resolveStationTransferStructure(
            stationKanji = targetStop.kanji,
            fromLineName = trainLeg.lineName,
            fromPlatform = effectiveFromPlatform,
            fromTotalCars = carCount,
            nextTransitLeg = nextTransitLeg,
            fallbackTransferBadges = targetStop.transferLines
        )
    }

    // 右上の号車表示は乗換モード時は乗換推奨号車、通常時は階段・エスカレーター推奨号車を表示
    val displayCarNo = if (phase == TrainLcdPhase.STATION_TRANSFER) {
        transferStructure.recommendedCar
    } else {
        platformLayout.transferRecommendedCars.firstOrNull()
            ?: platformLayout.stairsEscalatorCars.firstOrNull()
            ?: carCount
    }

    // 始発停車中（BEFORE_DEPARTURE）のヘッダーバッジは行先駅の駅番号（例: 新木場 R-01 / 甲府 CO-43 / 静岡 CA-17）を表示
    val (headerBadgePrefix, headerBadgeColor, headerStationDigits) = if (phase == TrainLcdPhase.BEFORE_DEPARTURE) {
        if (lineTheme.linePrefix.isBlank()) {
            Triple("", lineColor, "")
        } else {
            resolveEffectiveLcdStopNumbering(
                linePrefix = lineTheme.linePrefix,
                lineColor = lineColor,
                stationKanji = headsignKanji
            )
        }
    } else {
        if (targetStop.stationNumberCode.isBlank() || targetStop.stationNumberDigits.isBlank()) {
            Triple("", lineColor, "")
        } else {
            val stopPrefix = targetStop.stationNumberCode.substringBefore("-", lineTheme.linePrefix)
            val stopColor = resolvePrefixOverrideBadgeColor(stopPrefix, lineColor)
            Triple(stopPrefix, stopColor, targetStop.stationNumberDigits)
        }
    }

    // フェーズ（この電車は / 次は / まもなく / ただいま）や案内対象駅が切り替わった瞬間を 0ms 基準とし、
    // 切り替わり直後は必ず先頭画面（次は・まもなくでは路線図）から開始する
    val phaseStartMs = remember(phase, targetStop.kanji) { tickMillis }
    val phaseElapsedMs = (tickMillis - phaseStartMs).coerceAtLeast(0L)

    // 下部エリアの2段全駅一覧切替（BEFORE_DEPARTURE かつ 駅数が8駅超のとき、またはテスト2段指定時）
    val showTwoRowAllStations = testTwoRowOverride ?: (
        phase == TrainLcdPhase.BEFORE_DEPARTURE &&
            lcdState.allStops.size > 8 &&
            ((phaseElapsedMs / 9600L) % 2L == 1L)
        )

    val lcdFonts = remember(context) { resolveTrainLcdFonts(context) }

    // 実車LCD準拠: 次の停車駅が列車の終点（終点1駅前発車後〜終点停車中）かどうかを判定
    val isTargetTrainTerminus = isLcdTargetTrainTerminus(
        targetStopKanji = targetStop.kanji,
        targetStopIndex = lcdState.targetStopIndex,
        allStops = lcdState.allStops,
        headsignKanji = headsignKanji
    )
    val hideTopTypeAndDest = shouldHideLcdTopTypeAndDestination(
        phase = phase,
        isTargetTerminus = isTargetTrainTerminus
    )

    // 外枠ベゼル（車内LCDディスプレイ筐体フレーム）
    // ※ 物理LCDモニター同様に fontScale=1f で固定し、端末の文字サイズ設定による192dp枠内の見切れを防止する。
    // ※ Material3の既定 lineHeight(24sp)・letterSpacing(0.5sp) が乗換バッジや小型枠へ漏れて崩れないよう
    //    fontFamily のみを持つクリーンな TextStyle を ProvideTextStyle で供給する
    val baseDensity = LocalDensity.current
    val lcdFixedDensity = remember(baseDensity.density) {
        Density(density = baseDensity.density, fontScale = 1f)
    }
    CompositionLocalProvider(
        LocalLcdFonts provides lcdFonts,
        LocalDensity provides lcdFixedDensity
    ) {
        ProvideTextStyle(
            TextStyle(
                fontFamily = lcdFonts.jp,
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        ) {
    // ナビ開始時（または路線切替・リプレイ時）の斜め側面図（中央線E233-0クハ等）→車内LCD導入アニメーション制御
    val introTriggerKey = "${itinerary?.routeKey.orEmpty()}|${trainLeg.lineName}|$introReplayKey"
    var showIntroOverlay by remember(introTriggerKey, introAnimationEnabled) {
        mutableStateOf(introAnimationEnabled)
    }
    var introProgress by remember(introTriggerKey, introAnimationEnabled) {
        mutableFloatStateOf(if (introAnimationEnabled) 0f else 1f)
    }
    val trainSideViewSpec = remember(trainLeg.lineName, trainLeg.operatorLabel, lineColor, rawTrainType, headsignKanji) {
        resolveTrainSideViewSpec(
            lineName = trainLeg.lineName,
            operatorLabel = trainLeg.operatorLabel,
            lineColor = lineColor,
            trainType = rawTrainType,
            headsign = headsignKanji
        )
    }
    // 終盤（0.76 -> 1.00）で本物のLCDが鴨居右画面枠から1:1にスムーズ着地
    val liveLcdScale = if (!showIntroOverlay) {
        1f
    } else {
        val t = ((introProgress - 0.76f) / 0.24f).coerceIn(0f, 1f)
        0.92f + 0.08f * FastOutSlowInEasing.transform(t)
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = Color(0xFF14181F)),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.5.dp, Color(0xFF2E3644)),
        elevation = CardDefaults.cardElevation(defaultElevation = 8.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        // 液晶パネル本体（白背景／JR東海315系は淡いブルーグレー）＋ 上部枠内完結の導入アニメーションオーバーレイ
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(3.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(if (isJrCentral315) JR315_LCD_BG_MID else Color.White)
        ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    scaleX = liveLcdScale
                    scaleY = liveLcdScale
                }
        ) {
            if (isJrCentral315) {
                JrCentral315LcdHeader(
                    phase = phase,
                    lineColor = lineColor,
                    typeJp = typeJp,
                    typeEn = typeEn,
                    typeBadgeColor = typeBadgeColor,
                    headsignKanji = headsignKanji,
                    headsignHiragana = headsignHiragana,
                    headsignRomaji = headsignRomaji,
                    headsignSuffixKanji = headsignSuffixKanji,
                    headsignSuffixHira = headsignSuffixHira,
                    targetStop = targetStop,
                    transferStructure = transferStructure,
                    displayCarNo = displayCarNo,
                    headerBadgePrefix = headerBadgePrefix,
                    headerBadgeColor = headerBadgeColor,
                    headerStationDigits = headerStationDigits,
                    isTargetTrainTerminus = isTargetTrainTerminus,
                    hideTopTypeAndDest = hideTopTypeAndDest,
                    prevLangMode = prevLangMode,
                    activeLangMode = activeLangMode,
                    prevTopEnglish = prevTopEnglish,
                    curTopEnglish = curTopEnglish,
                    syncedLangProgressProvider = syncedLangProgressProvider
                )
            } else {
            // =========================================================================
            // 1. 最上段: 三菱セサミクロ準拠メタリックヘッダー（光沢ベベル種別バッジ ＋ 行先 ＋ 号車プレート）
            // =========================================================================
            Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xFFB3BCC8),
                            0.18f to Color(0xFFD5DCE5),
                            0.52f to Color(0xFFEDF1F6),
                            1.0f to Color(0xFFFFFFFF)
                        )
                    )
                    .padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val isTransferMode = (phase == TrainLcdPhase.STATION_TRANSFER)

                // 左: [種別バッジ枠（固定）＋内テキスト切替] ＋ 行先テキスト切替（終点1駅前以降は種別・〇〇行を消去）
                if (hideTopTypeAndDest && !isTransferMode) {
                    Spacer(Modifier.weight(1f))
                } else {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        val effectiveBadgeColor = if (isTransferMode) {
                            transferStructure.toLineColor
                        } else {
                            typeBadgeColor
                        }
                        // 種別バッジ枠は固定し、内部テキストのみクロスフェード
                        Box(
                            modifier = Modifier
                                .height(26.dp)
                                .width(88.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    brush = Brush.verticalGradient(
                                        0.0f to lightenColor(effectiveBadgeColor, 0.22f),
                                        0.48f to effectiveBadgeColor,
                                        0.52f to darkenColor(effectiveBadgeColor, 0.08f),
                                        1.0f to darkenColor(effectiveBadgeColor, 0.24f)
                                    )
                                )
                                .border(1.2.dp, Color.White.copy(alpha = 0.88f), RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            // 上半分ガラス反射ハイライト（セサミクロ特有の立体光沢）
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .fillMaxHeight(0.46f)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.White.copy(alpha = 0.36f),
                                                Color.White.copy(alpha = 0.06f)
                                            )
                                        )
                                    )
                            )
                            LcdLangCrossfade(
                                previousState = prevTopEnglish,
                                currentState = curTopEnglish,
                                progressProvider = syncedLangProgressProvider,
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize()
                            ) { isEn ->
                                val badgeText = if (isTransferMode) {
                                    if (isEn) "Transfer" else "乗換ナビ"
                                } else {
                                    if (isEn) typeEn else typeJp
                                }
                                val badgeScaleX = if (badgeText.length >= 13) 0.82f else 1f
                                Text(
                                    text = badgeText,
                                    color = Color.White,
                                    fontSize = when {
                                        badgeText.length >= 14 -> 9.5.sp
                                        badgeText.length >= 11 -> 10.5.sp
                                        badgeText.length >= 6 -> 12.sp
                                        else -> 15.sp
                                    },
                                    fontWeight = FontWeight.Black,
                                    fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        textGeometricTransform = TextGeometricTransform(scaleX = badgeScaleX)
                                    )
                                )
                            }
                        }

                        // 行先 または 乗換先路線・番線案内（テキストのみ同期クロスフェード）
                        LcdLangCrossfade(
                            previousState = prevTopEnglish,
                            currentState = curTopEnglish,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) { isEn ->
                            if (isTransferMode) {
                                val trTitle = if (isEn) {
                                    "${transferStructure.toLineEn} (${transferStructure.toPlatformEn})"
                                } else {
                                    "${transferStructure.toLineName} (${transferStructure.toPlatformJp})"
                                }
                                Text(
                                    text = trTitle,
                                    color = Color(0xFF0F1217),
                                    fontSize = if (trTitle.length >= 18) 12.5.sp else 14.5.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        textGeometricTransform = TextGeometricTransform(
                                            scaleX = if (trTitle.length >= 18) 0.86f else 0.94f
                                        )
                                    )
                                )
                            } else if (isEn) {
                                val topRomajiSp = when {
                                    headsignRomaji.length >= 17 -> 13.5.sp
                                    headsignRomaji.length >= 13 -> 15.sp
                                    else -> 17.5.sp
                                }
                                val topRomajiScaleX = when {
                                    headsignRomaji.length >= 16 -> 0.84f
                                    headsignRomaji.length >= 12 -> 0.90f
                                    else -> 1f
                                }
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = "for ",
                                        color = Color(0xFF1E2228),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = lcdFonts.latin,
                                        modifier = Modifier.padding(bottom = 1.dp),
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                    Text(
                                        text = headsignRomaji,
                                        color = Color(0xFF0F1217),
                                        fontSize = topRomajiSp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = lcdFonts.latin,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                            textGeometricTransform = TextGeometricTransform(scaleX = topRomajiScaleX)
                                        )
                                    )
                                }
                            } else {
                                val topKanjiSp = when {
                                    headsignKanji.length >= 8 -> 13.5.sp
                                    headsignKanji.length >= 6 -> 15.5.sp
                                    else -> 18.sp
                                }
                                val topKanjiScaleX = if (headsignKanji.length >= 6) 0.88f else 1f
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = headsignKanji,
                                        color = Color(0xFF0F1217),
                                        fontSize = topKanjiSp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                            textGeometricTransform = TextGeometricTransform(scaleX = topKanjiScaleX)
                                        )
                                    )
                                    Spacer(Modifier.width(3.dp))
                                    Text(
                                        text = headsignSuffixKanji,
                                        color = Color(0xFF1E2228),
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(bottom = 1.dp),
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            }
                        }
                    }
                }

                // 右: 号車プレート枠（固定幅・移動なし）＋ 内部テキストのみ同期クロスフェード
                Box(
                    modifier = Modifier
                        .width(62.dp)
                        .height(26.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(
                            brush = Brush.verticalGradient(
                                0.0f to Color(0xFF4B5563),
                                0.46f to Color(0xFF272E38),
                                0.50f to Color(0xFF181D24),
                                1.0f to Color(0xFF0E1117)
                            )
                        )
                        .border(0.9.dp, Color(0xFF94A3B8), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    LcdLangCrossfade(
                        previousState = prevTopEnglish,
                        currentState = curTopEnglish,
                        progressProvider = syncedLangProgressProvider,
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.fillMaxSize()
                    ) { isEn ->
                        if (isEn) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.Start,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = "Car",
                                        color = Color.White,
                                        fontSize = 8.sp,
                                        lineHeight = 8.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = lcdFonts.latin,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                    Text(
                                        text = "No.",
                                        color = Color.White,
                                        fontSize = 8.sp,
                                        lineHeight = 8.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontFamily = lcdFonts.latin,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                                Text(
                                    text = "$displayCarNo",
                                    color = Color.White,
                                    fontSize = 18.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = lcdFonts.latin,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        } else {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "$displayCarNo",
                                    color = Color.White,
                                    fontSize = 18.5.sp,
                                    fontWeight = FontWeight.Black,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                                Spacer(Modifier.width(1.5.dp))
                                Text(
                                    text = "号車",
                                    color = Color.White,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(bottom = 1.5.dp),
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(0.8.dp)
                    .background(Color(0xFFCBD5E1))
            )
            }

            // =========================================================================
            // 2. 中段メインヘッダー: 状態ラベル ＋ 駅ナンバリング ＋ 特大駅名 ＋ 現在時刻
            //    （長い駅名も実車LCDと同様に縦の高さを大きく保ちつつ長体で自動収め）
            // =========================================================================
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(64.dp)
                    .clipToBounds()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color(0xFFFFFFFF),
                            0.78f to Color(0xFFFAFBFD),
                            1.0f to Color(0xFFF1F5F9)
                        )
                    )
                    .padding(horizontal = 6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // 左: 状態ラベル (この電車は / 次は / 次は終点 / まもなく / まもなく終点 / ただいま) — 同期クロスフェード
                    val statusBoxWidth = if (isTargetTrainTerminus && (phase == TrainLcdPhase.NEXT_STATION || phase == TrainLcdPhase.ARRIVING_AT)) {
                        62.dp
                    } else {
                        58.dp
                    }
                    Box(
                        modifier = Modifier
                            .width(statusBoxWidth)
                            .fillMaxHeight()
                            .padding(bottom = 5.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        val prevStatusText = resolveLcdStatusLabel(phase, prevLangMode, isTargetTrainTerminus)
                        val curStatusText = resolveLcdStatusLabel(phase, activeLangMode, isTargetTrainTerminus)
                        LcdLangCrossfade(
                            previousState = prevStatusText,
                            currentState = curStatusText,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.BottomStart,
                            modifier = Modifier.fillMaxSize()
                        ) { statusText ->
                            val curLg = when {
                                statusText == curStatusText -> activeLangMode
                                else -> prevLangMode
                            }
                            val isMultiLine = statusText.contains("\n")
                            val maxLineLen = if (isMultiLine) {
                                statusText.split('\n').maxOfOrNull { it.length } ?: statusText.length
                            } else {
                                statusText.length
                            }
                            val statusFontSize = when {
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 2 -> 15.sp
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 4 -> 13.5.sp
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA -> 11.sp
                                isMultiLine -> 10.5.sp
                                statusText.length >= 10 -> 11.sp
                                statusText.length >= 7 -> 9.5.sp
                                statusText.length == 5 -> 11.5.sp
                                statusText.length == 4 -> 14.sp
                                statusText.length == 3 -> 16.5.sp
                                else -> 18.5.sp
                            }
                            val statusLineHeight = when {
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 2 -> 17.sp
                                isMultiLine && curLg == TrainLcdLangMode.KANJI -> 15.5.sp
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA -> 13.sp
                                else -> 12.5.sp
                            }
                            val statusScaleX = when {
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA && maxLineLen >= 5 -> 0.90f
                                isMultiLine && curLg == TrainLcdLangMode.ENGLISH && maxLineLen >= 10 -> 0.90f
                                !isMultiLine && statusText.length >= 7 -> 0.86f
                                !isMultiLine && statusText.length == 5 -> 0.94f
                                else -> 1f
                            }
                            Text(
                                text = statusText,
                                color = Color(0xFF111317),
                                fontSize = statusFontSize,
                                lineHeight = statusLineHeight,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = if (curLg == TrainLcdLangMode.ENGLISH) lcdFonts.latin else lcdFonts.jp,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(scaleX = statusScaleX)
                                )
                            )
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    // 駅ナンバリング正方形/円形/東急塗り潰しバッジ（固定・移動なし）
                    if (headerBadgePrefix.isNotBlank() && headerStationDigits.isNotBlank()) {
                        val badgeStationKanji = if (phase == TrainLcdPhase.BEFORE_DEPARTURE) headsignKanji else targetStop.kanji
                        TrainStationNumberBadge(
                            linePrefix = headerBadgePrefix,
                            stationDigits = headerStationDigits,
                            lineColor = headerBadgeColor,
                            isCircle = lineTheme.isCircleBadge && headerBadgePrefix == lineTheme.linePrefix,
                            stationKanji = badgeStationKanji
                        )
                        Spacer(Modifier.width(8.dp))
                    }

                    // 中央: 特大駅名 / 行先名（ナンバリング・時計との適切な余白を確保しつつ大きく表示）
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val availWidthDp = (maxWidth.value - 6f).coerceAtLeast(112f)
                        val stationTextColor = if (targetStop.isAlightStation) LCD_ALIGHT_RED else Color(0xFF0B0E12)

                        LcdStationCylinderRoll(
                            previousState = prevLangMode,
                            currentState = activeLangMode,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) { curLang ->
                            if (phase == TrainLcdPhase.BEFORE_DEPARTURE) {
                                when (curLang) {
                                    TrainLcdLangMode.KANJI -> {
                                        val (mainSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = headsignKanji,
                                            isFullWidth = true,
                                            availWidthDp = availWidthDp - 24f,
                                            maxSp = 43f
                                        )
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            Text(
                                                text = headsignKanji,
                                                color = Color(0xFF0B0E12),
                                                fontSize = mainSp.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = spacingSp.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                text = headsignSuffixKanji,
                                                color = Color(0xFF0B0E12),
                                                fontSize = (mainSp * 0.56f).coerceIn(14f, 22f).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(bottom = 2.dp),
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                            )
                                        }
                                    }
                                    TrainLcdLangMode.ENGLISH -> {
                                        val (engSp, scaleX, _) = computeFittedMainHeaderStyle(
                                            text = headsignRomaji,
                                            isFullWidth = false,
                                            availWidthDp = availWidthDp,
                                            maxSp = 39f
                                        )
                                        Text(
                                            text = headsignRomaji,
                                            color = Color(0xFF0B0E12),
                                            fontSize = engSp.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.HIRAGANA -> {
                                        val (hiraSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = headsignHiragana,
                                            isFullWidth = true,
                                            isHiragana = true,
                                            availWidthDp = availWidthDp - 30f,
                                            maxSp = 38f
                                        )
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            Text(
                                                text = headsignHiragana,
                                                color = Color(0xFF0B0E12),
                                                fontSize = hiraSp.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = spacingSp.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                text = headsignSuffixHira,
                                                color = Color(0xFF0B0E12),
                                                fontSize = (hiraSp * 0.56f).coerceIn(13f, 18f).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(bottom = 2.dp),
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                        }
                                    }
                                }
                            } else {
                                // 次は / まもなく / ただいま 駅名表示（実車同様に縦サイズを大きく維持）
                                when (curLang) {
                                    TrainLcdLangMode.KANJI -> {
                                        val stKanji = targetStop.kanji
                                        val (mainSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = stKanji,
                                            isFullWidth = true,
                                            availWidthDp = availWidthDp,
                                            maxSp = 44f
                                        )
                                        Text(
                                            text = stKanji,
                                            color = stationTextColor,
                                            fontSize = mainSp.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = spacingSp.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.ENGLISH -> {
                                        val stRomaji = targetStop.romaji
                                        val (engSp, scaleX, _) = computeFittedMainHeaderStyle(
                                            text = stRomaji,
                                            isFullWidth = false,
                                            availWidthDp = availWidthDp,
                                            maxSp = 39f
                                        )
                                        Text(
                                            text = stRomaji,
                                            color = stationTextColor,
                                            fontSize = engSp.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.HIRAGANA -> {
                                        val stHira = targetStop.hiragana
                                        val (hiraSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = stHira,
                                            isFullWidth = true,
                                            isHiragana = true,
                                            availWidthDp = availWidthDp,
                                            maxSp = 39f
                                        )
                                        Text(
                                            text = stHira,
                                            color = stationTextColor,
                                            fontSize = hiraSp.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = spacingSp.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    // 右下: 現在時刻 (HH:mm コロン点滅・折り返しや見切れのないシングルライン表示)
                    Box(
                        modifier = Modifier
                            .width(48.dp)
                            .fillMaxHeight()
                            .padding(bottom = 5.dp),
                        contentAlignment = Alignment.BottomEnd
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.End
                        ) {
                            Text(
                                text = String.format("%02d", now.hour),
                                color = Color(0xFF111317),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                            Text(
                                text = ":",
                                color = if (colonVisible) Color(0xFF111317) else Color.Transparent,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 0.5.dp),
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                            Text(
                                text = String.format("%02d", now.minute),
                                color = Color(0xFF111317),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }
            }

            // 中段下端の三菱セサミクロ準拠 3D立体メタリック路線カラー帯（上光沢・立体色帯・下シャドウ）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(Color(0xFF334155))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.2.dp)
                    .background(
                        Brush.verticalGradient(
                            0.0f to lightenColor(lineColor, 0.36f),
                            0.28f to lineColor,
                            0.72f to lineColor,
                            1.0f to darkenColor(lineColor, 0.30f)
                        )
                    )
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.2.dp)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF94A3B8), Color(0xFFE2E8F0))
                        )
                    )
            )
            }

            // =========================================================================
            // 3. 下段メインコンテンツエリア（走行状態・サイクルに応じて4種類のビューを切替）
            //    - STATION_TRANSFER (または乗換駅停車時の交互サイクル): 駅構内3D立体構造図＆乗換ナビ (1039_all.png準拠)
            //    - STOPPING_AT: 立体ホーム構造図＆推奨号車（階段・エスカレーター・乗換）強調車両図
            //    - BEFORE_DEPARTURE (2段モード): 全駅2段バー一覧 (動画1 `2116.mp4` 後半)
            //    - 標準: 直近8駅進行バー + 所要分数 + 通過駅薄字表示 + 赤白シェブロン現在地
            // =========================================================================
            // 「まもなく(ARRIVING_AT)」になった直後は必ず最初の4.5秒間は路線図を表示し、その後ドア開閉案内へ切替
            val showDoorGuideAtArriving = phase == TrainLcdPhase.ARRIVING_AT && phaseElapsedMs >= 4_500L

            val doorOpenSide = remember(
                targetStop.kanji,
                takaoArrivalGuidance,
                trainLeg.lineName,
                trainLeg.fromName,
                trainLeg.toName,
                headsignKanji,
                trainLeg.platform,
                trainLeg.arrivalPlatform
            ) {
                if (takaoArrivalGuidance != null) {
                    takaoArrivalGuidance.doorSide
                } else {
                    val targetClean = cleanStationKanjiKey(targetStop.kanji)
                    val fromClean = cleanStationKanjiKey(trainLeg.fromName)
                    val toClean = cleanStationKanjiKey(trainLeg.toName)
                    val effectivePlat = when {
                        targetClean == toClean && trainLeg.arrivalPlatform.isNotBlank() -> trainLeg.arrivalPlatform
                        targetClean == fromClean -> trainLeg.platform
                        else -> ""
                    }
                    resolveStationDoorOpenSide(
                        stationKanji = targetStop.kanji,
                        lineName = trainLeg.lineName,
                        fromName = trainLeg.fromName,
                        toName = trainLeg.toName,
                        headsignKanji = headsignKanji,
                        platformText = effectivePlat
                    )
                }
            }

            val hasStationTransfers = targetStop.transferLines.isNotEmpty()

            // 運行情報スナップショット（15秒ごとに更新・UIスレッド非ブロッキング）
            val serviceInfoBucket = tickMillis / 15_000L
            val nextLegColor = remember(nextTransitLeg?.lineName, nextTransitLeg?.operatorLabel, nextTransitLeg?.lineColor) {
                nextTransitLeg?.let { nl ->
                    if (nl.lineColor != 0L) Color(nl.lineColor)
                    else resolveTrainLineTheme(nl.lineName, nl.operatorLabel, 0L).lineColor
                }
            }
            val serviceInfoSnapshot = remember(
                serviceInfoBucket,
                trainLeg.lineName,
                lineColor,
                nextTransitLeg?.lineName,
                nextLegColor,
                targetStop.kanji
            ) {
                buildLcdServiceInfoSnapshot(
                    jrStatuses = JrEastRealtimeManager.getServiceStatusSnapshot(now),
                    privateStatuses = OdptPrivateRailRealtimeManager.getServiceStatusSnapshot(now),
                    currentLineName = trainLeg.lineName,
                    currentLineColor = lineColor,
                    nextTransferLineName = nextTransitLeg?.lineName,
                    nextTransferLineColor = nextLegColor,
                    nextStationTransferLines = targetStop.transferLines,
                    now = now,
                    jrCentralStatuses = JrCentralRealtimeManager.getServiceStatusSnapshot(now)
                )
            }
            val serviceInfoPageCount = if (serviceInfoSnapshot.hasDisruption) {
                serviceInfoSnapshot.items.size.coerceAtLeast(1)
            } else {
                1
            }

            // 停車中（STOPPING_AT: ただいま 〇〇）の表示サイクル：
            // 乗換駅では「のりかえ / Transfer」を最優先（約6〜6.5秒）で表示し、ホーム図・構内乗換図と軽快に巡回する。
            // JR東海315系では実車同様「ただいま」でもまず8駅路線図（赤/青シェブロン現在駅表示）を優先表示し、続いて乗換・ホーム図へ巡回する。
            val isAlightTransferStation = targetStop.isAlightStation && nextTransitLeg != null
            val stoppingCycleModes = remember(isJrCentral315, hasStationTransfers, isAlightTransferStation) {
                buildList {
                    if (isJrCentral315) add(0)
                    if (hasStationTransfers) add(7)
                    if (isAlightTransferStation) add(3)
                    add(2)
                }
            }
            var stoppingManualIdx by remember(phase, targetStop.kanji) {
                mutableIntStateOf(-1)
            }
            var stoppingManualUntilMs by remember(phase, targetStop.kanji) {
                mutableLongStateOf(0L)
            }
            val activeStoppingMode = if (phase == TrainLcdPhase.STOPPING_AT) {
                if (stoppingManualIdx in stoppingCycleModes.indices && tickMillis < stoppingManualUntilMs) {
                    stoppingCycleModes[stoppingManualIdx]
                } else if (isJrCentral315) {
                    resolveJr315StoppingViewMode(
                        tickMillis = phaseElapsedMs,
                        hasStationTransfers = hasStationTransfers,
                        isAlightTransferStation = isAlightTransferStation
                    )
                } else {
                    resolveStoppingViewMode(
                        tickMillis = phaseElapsedMs,
                        hasStationTransfers = hasStationTransfers,
                        isAlightTransferStation = isAlightTransferStation
                    )
                }
            } else {
                2
            }

            // 駅間走行中（NEXT_STATION）の実車風情報サイクル：
            // 切り替わり直後（phaseElapsedMs = 0ms）は必ず路線図（6秒）から開始する。
            // - 乗換駅接近時：路線図(6s) → のりかえ/Transfer最優先(6s) → 路線図(5s) → 運行情報(平常4.5s / 遅延6〜12s)
            // - 非乗換駅接近時：路線図(6s) → 運行情報(平常4.5s / 遅延6〜12s) → 路線図(5s) → 車内からのご案内(5s)
            // 下段LCDをタップするとその場で即座に次ページへ切替可能（12秒間ホールド後に自動巡回復帰）
            var betweenStationManualPage by remember(phase, targetStop.kanji) {
                mutableStateOf<LcdBetweenStationPage?>(null)
            }
            var jr315ManualCorridorOverview by remember(phase, targetStop.kanji) {
                mutableStateOf(false)
            }
            var betweenStationManualUntilMs by remember(phase, targetStop.kanji) {
                mutableLongStateOf(0L)
            }
            // 運行情報のページ位置を画面切替をまたいで保持（途中中断しても次回は続きのページから再開し、全N枚を確実に閲覧可能にする）
            var serviceInfoPageCursor by remember(serviceInfoSnapshot.items) {
                mutableIntStateOf(0)
            }
            var serviceInfoManualFlipNonce by remember(serviceInfoSnapshot.items) {
                mutableIntStateOf(0)
            }
            val isManualBetweenActive = betweenStationManualPage != null && tickMillis < betweenStationManualUntilMs
            val activeBetweenStationPage = if (phase == TrainLcdPhase.NEXT_STATION) {
                if (isManualBetweenActive) {
                    betweenStationManualPage!!
                } else {
                    resolveBetweenStationPage(
                        tickMillis = phaseElapsedMs,
                        hasTransferLines = hasStationTransfers,
                        hasDisruption = serviceInfoSnapshot.hasDisruption,
                        serviceInfoPageCount = serviceInfoPageCount
                    )
                }
            } else {
                LcdBetweenStationPage.ROUTE_PROGRESS
            }

            val showJr315CorridorOverviewInNext = isJrCentral315 &&
                phase == TrainLcdPhase.NEXT_STATION &&
                lcdState.allStops.size > 8 &&
                activeBetweenStationPage == LcdBetweenStationPage.ROUTE_PROGRESS &&
                (
                    if (isManualBetweenActive) {
                        jr315ManualCorridorOverview
                    } else {
                        isJr315CorridorOverviewSlot(
                            tickMillis = phaseElapsedMs,
                            hasTransferLines = hasStationTransfers,
                            hasDisruption = serviceInfoSnapshot.hasDisruption,
                            serviceInfoPageCount = serviceInfoPageCount
                        )
                    }
                )

            val bottomViewMode = when {
                phase == TrainLcdPhase.STATION_TRANSFER -> 3
                phase == TrainLcdPhase.STOPPING_AT -> activeStoppingMode
                phase == TrainLcdPhase.ARRIVING_AT && showDoorGuideAtArriving -> 4
                showTwoRowAllStations -> 1
                showJr315CorridorOverviewInNext -> 1
                phase == TrainLcdPhase.NEXT_STATION && activeBetweenStationPage == LcdBetweenStationPage.SERVICE_INFO -> 5
                phase == TrainLcdPhase.NEXT_STATION && activeBetweenStationPage == LcdBetweenStationPage.TRANSFER_LIST && hasStationTransfers -> 7
                phase == TrainLcdPhase.NEXT_STATION && activeBetweenStationPage == LcdBetweenStationPage.ONBOARD_GUIDE -> 6
                else -> 0
            }

            val bottomTapModifier = when {
                phase == TrainLcdPhase.NEXT_STATION && !showTwoRowAllStations -> {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        val totalDisruptions = if (serviceInfoSnapshot.hasDisruption) serviceInfoSnapshot.items.size else 0
                        if (isJrCentral315 &&
                            lcdState.allStops.size > 8 &&
                            activeBetweenStationPage == LcdBetweenStationPage.ROUTE_PROGRESS &&
                            !showJr315CorridorOverviewInNext
                        ) {
                            // JR東海315系: 8駅拡大路線図の次は全区間俯瞰バー（資料2枚目）へ即切替
                            betweenStationManualPage = LcdBetweenStationPage.ROUTE_PROGRESS
                            jr315ManualCorridorOverview = true
                            betweenStationManualUntilMs = System.currentTimeMillis() + 12_000L
                        } else if (activeBetweenStationPage == LcdBetweenStationPage.SERVICE_INFO &&
                            totalDisruptions >= 2 &&
                            serviceInfoPageCursor < totalDisruptions - 1
                        ) {
                            // 運行情報の複数ページ閲覧中はタップで次ページ（2/n, 3/n…）へ即送り
                            serviceInfoPageCursor = (serviceInfoPageCursor + 1) % totalDisruptions
                            serviceInfoManualFlipNonce++
                            betweenStationManualPage = LcdBetweenStationPage.SERVICE_INFO
                            jr315ManualCorridorOverview = false
                            betweenStationManualUntilMs = System.currentTimeMillis() + 12_000L
                        } else {
                            if (activeBetweenStationPage == LcdBetweenStationPage.SERVICE_INFO && totalDisruptions >= 2) {
                                // 最終ページでタップしたら次回は1/nから開始
                                serviceInfoPageCursor = 0
                            }
                            val nextPage = if (hasStationTransfers) {
                                when (activeBetweenStationPage) {
                                    LcdBetweenStationPage.ROUTE_PROGRESS -> LcdBetweenStationPage.TRANSFER_LIST
                                    LcdBetweenStationPage.TRANSFER_LIST -> LcdBetweenStationPage.SERVICE_INFO
                                    LcdBetweenStationPage.SERVICE_INFO -> LcdBetweenStationPage.ONBOARD_GUIDE
                                    LcdBetweenStationPage.ONBOARD_GUIDE -> LcdBetweenStationPage.ROUTE_PROGRESS
                                }
                            } else {
                                when (activeBetweenStationPage) {
                                    LcdBetweenStationPage.ROUTE_PROGRESS -> LcdBetweenStationPage.SERVICE_INFO
                                    LcdBetweenStationPage.SERVICE_INFO -> LcdBetweenStationPage.ONBOARD_GUIDE
                                    else -> LcdBetweenStationPage.ROUTE_PROGRESS
                                }
                            }
                            betweenStationManualPage = nextPage
                            jr315ManualCorridorOverview = false
                            betweenStationManualUntilMs = System.currentTimeMillis() + 12_000L
                        }
                    }
                }
                phase == TrainLcdPhase.STOPPING_AT && stoppingCycleModes.size >= 2 -> {
                    Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        val currentPos = stoppingCycleModes.indexOf(activeStoppingMode).coerceAtLeast(0)
                        stoppingManualIdx = (currentPos + 1) % stoppingCycleModes.size
                        stoppingManualUntilMs = System.currentTimeMillis() + 10_000L
                    }
                }
                else -> Modifier
            }

            Box(modifier = Modifier.fillMaxWidth().then(bottomTapModifier)) {
                Crossfade(
                    targetState = bottomViewMode,
                    animationSpec = tween(durationMillis = 580, easing = LcdSmoothEase),
                    label = "bottomLcdContentCrossfade"
                ) { viewMode ->
                    when (viewMode) {
                        7 -> {
                            TrainLcdTransferListView(
                                transferLines = targetStop.transferLines,
                                nextTransitLeg = nextTransitLeg
                            )
                        }
                        6 -> {
                            TrainLcdOnboardNoticeView(
                                lcdState = lcdState,
                                trainLeg = trainLeg,
                                nextTransitLeg = nextTransitLeg,
                                nextLegColor = nextLegColor,
                                tickMillis = tickMillis
                            )
                        }
                        5 -> {
                            TrainLcdServiceInfoView(
                                snapshot = serviceInfoSnapshot,
                                currentLineName = trainLeg.lineName,
                                currentPageIndex = serviceInfoPageCursor,
                                manualFlipNonce = serviceInfoManualFlipNonce,
                                onPageIndexChanged = { nextIdx -> serviceInfoPageCursor = nextIdx }
                            )
                        }
                        4 -> {
                            TrainLcdDoorOpeningView(
                                doorSide = doorOpenSide,
                                lineColor = lineColor,
                                arrivalPlatformLabel = takaoArrivalGuidance?.let { "高尾 ${it.platformText}着" } ?: "",
                                isTerminus = isTargetTrainTerminus
                            )
                        }
                        3 -> {
                            TrainLcdStationTransferStructureView(
                                transferInfo = transferStructure,
                                langMode = langMode,
                                tickMillis = tickMillis
                            )
                        }
                        2 -> {
                            TrainLcdPlatformCarView(
                                currentStop = targetStop,
                                trainLeg = trainLeg,
                                platformLayout = platformLayout,
                                lineColor = lineColor,
                                carCount = carCount,
                                langMode = langMode,
                                isTerminus = isTargetTrainTerminus
                            )
                        }
                        1 -> {
                            if (isJrCentral315) {
                                TrainLcdJr315CorridorOverviewView(
                                    lcdState = lcdState,
                                    lineColor = lineColor,
                                    prevIsEnglish = prevTopEnglish,
                                    curIsEnglish = curTopEnglish,
                                    langProgressProvider = syncedLangProgressProvider
                                )
                            } else {
                                TrainLcdTwoRowAllStationsView(
                                    lcdState = lcdState,
                                    lineColor = lineColor,
                                    prevIsEnglish = prevTopEnglish,
                                    curIsEnglish = curTopEnglish,
                                    langProgressProvider = syncedLangProgressProvider
                                )
                            }
                        }
                        else -> {
                            if (isJrCentral315) {
                                TrainLcdJr315SingleRowProgressView(
                                    lcdState = lcdState,
                                    lineColor = lineColor,
                                    linePrefix = lineTheme.linePrefix,
                                    prevIsEnglish = prevTopEnglish,
                                    curIsEnglish = curTopEnglish,
                                    langProgressProvider = syncedLangProgressProvider
                                )
                            } else {
                                TrainLcdSingleRowProgressView(
                                    lcdState = lcdState,
                                    trainLeg = trainLeg,
                                    lineColor = lineColor,
                                    prevIsEnglish = prevTopEnglish,
                                    curIsEnglish = curTopEnglish,
                                    langProgressProvider = syncedLangProgressProvider,
                                    headsignKanji = headsignKanji
                                )
                            }
                        }
                    }
                }
            }
        }
            if (showIntroOverlay) {
                TrainLcdIntroOverlay(
                    spec = trainSideViewSpec,
                    replayNonce = introReplayKey,
                    onProgressChanged = { introProgress = it },
                    onFinished = {
                        introProgress = 1f
                        showIntroOverlay = false
                    },
                    modifier = Modifier.matchParentSize()
                )
            }
        }
    }
        }
    }
}

/**
 * 実車LCD（JR東日本VIS・私鉄トレインビジョン等）準拠:
 * 現在の案内対象駅が「列車の終点駅」かどうかを判定する。
 * 途中降車駅（例: 高尾行きの電車で立川下車）は終点ではないため false を返す。
 */
internal fun isLcdTargetTrainTerminus(
    targetStopKanji: String,
    targetStopIndex: Int,
    allStops: List<TrainLcdStopItem>,
    headsignKanji: String
): Boolean {
    val lastStoppingIdx = allStops.indexOfLast { !it.isPassStation }
    if (lastStoppingIdx <= 0 || targetStopIndex != lastStoppingIdx) return false
    val cleanTarget = cleanStationKanjiKey(targetStopKanji)
    if (cleanTarget.isEmpty()) return false
    val cleanHead = cleanStationKanjiKey(headsignKanji)
    if (cleanHead.isEmpty()) return true
    if (cleanTarget == cleanHead) return true
    val headTokens = cleanHead
        .split("・", "/", "／", " ")
        .map { cleanStationKanjiKey(it) }
        .filter { it.isNotEmpty() }
    return headTokens.any { it == cleanTarget }
}

/**
 * 終点1駅前発車後〜終点停車中は、実車と同様に最上段の種別バッジおよび「〇〇行 / for ...」を消去する。
 */
internal fun shouldHideLcdTopTypeAndDestination(
    phase: TrainLcdPhase,
    isTargetTerminus: Boolean
): Boolean {
    if (!isTargetTerminus) return false
    return phase == TrainLcdPhase.NEXT_STATION ||
        phase == TrainLcdPhase.ARRIVING_AT ||
        phase == TrainLcdPhase.STOPPING_AT
}

/**
 * 中段左のフェーズ状態ラベルを解決する。
 * 終点1駅前発車後（次が終点）は「次は終点」「まもなく終点」へ切り替える。
 */
internal fun resolveLcdStatusLabel(
    phase: TrainLcdPhase,
    langMode: TrainLcdLangMode,
    isTargetTerminus: Boolean
): String {
    return when (phase) {
        TrainLcdPhase.BEFORE_DEPARTURE -> when (langMode) {
            TrainLcdLangMode.KANJI -> "この電車は"
            TrainLcdLangMode.ENGLISH -> "This train\nis bound for"
            TrainLcdLangMode.HIRAGANA -> "このでんしゃは"
        }
        TrainLcdPhase.NEXT_STATION -> if (isTargetTerminus) {
            when (langMode) {
                TrainLcdLangMode.KANJI -> "次は\n終点"
                TrainLcdLangMode.ENGLISH -> "Next\nTerminus"
                TrainLcdLangMode.HIRAGANA -> "つぎは\nしゅうてん"
            }
        } else {
            when (langMode) {
                TrainLcdLangMode.KANJI -> "次は"
                TrainLcdLangMode.ENGLISH -> "Next"
                TrainLcdLangMode.HIRAGANA -> "つぎは"
            }
        }
        TrainLcdPhase.ARRIVING_AT -> if (isTargetTerminus) {
            when (langMode) {
                TrainLcdLangMode.KANJI -> "まもなく\n終点"
                TrainLcdLangMode.ENGLISH -> "Arriving at\nTerminus"
                TrainLcdLangMode.HIRAGANA -> "まもなく\nしゅうてん"
            }
        } else {
            when (langMode) {
                TrainLcdLangMode.KANJI -> "まもなく"
                TrainLcdLangMode.ENGLISH -> "Arriving at"
                TrainLcdLangMode.HIRAGANA -> "まもなく"
            }
        }
        TrainLcdPhase.STOPPING_AT -> when (langMode) {
            TrainLcdLangMode.KANJI -> "ただいま"
            TrainLcdLangMode.ENGLISH -> "Now\nStopping at"
            TrainLcdLangMode.HIRAGANA -> "ただいま"
        }
        TrainLcdPhase.STATION_TRANSFER -> when (langMode) {
            TrainLcdLangMode.KANJI -> "のりかえ"
            TrainLcdLangMode.ENGLISH -> "Transfer\nGuide"
            TrainLcdLangMode.HIRAGANA -> "のりかえ"
        }
    }
}

// 降車駅の強調用赤文字カラー（バッジ枠を使わず赤文字のみで視認性を確保）
private val LCD_ALIGHT_RED = Color(0xFFDC2626)

// ============================================================================
// 駅間走行中（NEXT_STATION）の実車風 運行情報・車内ご案内サイクル＆ビュー
// ============================================================================

internal enum class LcdBetweenStationPage {
    ROUTE_PROGRESS,
    SERVICE_INFO,
    TRANSFER_LIST,
    ONBOARD_GUIDE
}

internal const val LCD_BETWEEN_STATION_CYCLE_MS = 22_000L
internal const val LCD_SERVICE_INFO_PAGE_HOLD_MS = 5_000L

/**
 * 駅間走行中の実車LCDサイクルを解決する（軽快な実車テンポ＋乗換駅では乗換案内を最優先）：
 * - 乗換駅接近時（hasTransferLines=true）:
 *   0〜6秒: 路線図 → 6〜12秒: のりかえ / Transfer（最優先） → 12〜17秒: 路線図 → 運行情報（平常4.5秒 / 遅延は1枚5秒×全ページ数）
 * - 非乗換駅接近時（hasTransferLines=false）:
 *   0〜6秒: 路線図 → 運行情報（平常4.5秒 / 遅延は1枚5秒×全ページ数） → 5秒: 路線図 → 5秒: 車内からのご案内
 */
internal fun resolveBetweenStationPage(
    tickMillis: Long,
    hasTransferLines: Boolean = false,
    hasDisruption: Boolean = false,
    serviceInfoPageCount: Int = 1
): LcdBetweenStationPage {
    val visiblePages = if (hasDisruption) serviceInfoPageCount.coerceIn(1, 5) else 0
    val serviceWindowMs = if (hasDisruption) {
        LCD_SERVICE_INFO_PAGE_HOLD_MS * visiblePages.toLong()
    } else {
        4_500L
    }
    if (hasTransferLines) {
        val route1End = 6_000L
        val transferEnd = route1End + 6_000L
        val route2End = transferEnd + 5_000L
        val totalCycleMs = route2End + serviceWindowMs
        val slot = ((tickMillis % totalCycleMs) + totalCycleMs) % totalCycleMs
        return when {
            slot < route1End -> LcdBetweenStationPage.ROUTE_PROGRESS
            slot < transferEnd -> LcdBetweenStationPage.TRANSFER_LIST
            slot < route2End -> LcdBetweenStationPage.ROUTE_PROGRESS
            else -> LcdBetweenStationPage.SERVICE_INFO
        }
    } else {
        val route1End = 6_000L
        val serviceEnd = route1End + serviceWindowMs
        val route2End = serviceEnd + 5_000L
        val totalCycleMs = route2End + 5_000L
        val slot = ((tickMillis % totalCycleMs) + totalCycleMs) % totalCycleMs
        return when {
            slot < route1End -> LcdBetweenStationPage.ROUTE_PROGRESS
            slot < serviceEnd -> LcdBetweenStationPage.SERVICE_INFO
            slot < route2End -> LcdBetweenStationPage.ROUTE_PROGRESS
            else -> LcdBetweenStationPage.ONBOARD_GUIDE
        }
    }
}

/**
 * 停車中（ただいま 〇〇）の下段LCD表示モードを解決する（7=のりかえ一覧, 3=構内乗換図, 2=ホーム構造図）。
 * 乗換駅では「のりかえ / Transfer」を優先的に長めに表示する。
 */
internal fun resolveStoppingViewMode(
    tickMillis: Long,
    hasStationTransfers: Boolean,
    isAlightTransferStation: Boolean
): Int {
    return when {
        hasStationTransfers && isAlightTransferStation -> {
            val slot = ((tickMillis % 15_000L) + 15_000L) % 15_000L
            when {
                slot < 6_000L -> 7
                slot < 10_500L -> 3
                else -> 2
            }
        }
        hasStationTransfers -> {
            val slot = ((tickMillis % 10_000L) + 10_000L) % 10_000L
            if (slot < 6_500L) 7 else 2
        }
        isAlightTransferStation -> {
            val slot = ((tickMillis % 9_000L) + 9_000L) % 9_000L
            if (slot < 4_500L) 2 else 3
        }
        else -> 2
    }
}

/**
 * 実車埼京線E233-7000（三菱セサミクロ）準拠の運行情報見出し書式。
 * 例: 「【りんかい線　遅延】」 / "[Rinkai Line  Delayed]"
 */
internal fun formatLcdServiceInfoHeading(
    lineName: String,
    statusLabelJp: String,
    statusLabelEn: String,
    isEnglish: Boolean
): String {
    return if (isEnglish) {
        "[${lineName}  ${statusLabelEn}]"
    } else {
        "【${lineName}　${statusLabelJp}】"
    }
}

// 首都圏の車内LCD運行情報から除外する遠方ローカル路線（乗車路線・乗換路線に一致する場合は除外しない）
private val LCD_EXCLUDED_REGIONAL_LINE_KEYWORDS = listOf(
    "米坂", "津軽", "陸羽西", "陸羽東", "五能", "花輪", "北上", "山田", "釜石",
    "大船渡", "気仙沼", "石巻", "仙石", "仙山", "奥羽", "羽越", "磐越西", "磐越東",
    "只見", "白新", "越後", "弥彦", "信越", "飯山", "大糸", "篠ノ井", "小海",
    "左沢", "男鹿", "八戸", "大湊", "田沢湖", "水郡", "鹿島", "久留里", "吾妻",
    "烏山", "両毛", "上越線", "日光線", "しなの鉄道", "えちごトキめき"
)

// 被災・豪雨・代行バス・長期運休など当日の通常運行障害以外の長期情報を除外するキーワード
private val LCD_LONG_TERM_DISRUPTION_KEYWORDS = listOf(
    "代行輸送", "バス代行", "代行バス", "バスによる代行",
    "当面の間", "当分の間", "長期間", "長期にわたり", "長期にわた",
    "被災", "豪雨", "災害の影響", "土砂流入", "土砂崩れ", "橋りょう", "橋梁",
    "線路設備被害", "線路設備の被害", "線路流出", "路盤流出",
    "復旧の目途", "復旧には", "復旧工事", "全線再開", "運転再開は未定",
    "終日運休", "終日運転を見合わせ", "終日運転取りやめ", "全列車運休",
    "工事に伴い", "工事のため", "線路切換工事", "ホーム拡幅工事", "計画運休",
    "令和"
)

private val LCD_LONG_TERM_YEAR_MONTH_REGEX = Regex("""20\d{2}年\d{1,2}月""")

/**
 * 米坂線の豪雨被災・バス代行輸送のような長期災害／長期運休情報や、
 * 首都圏通勤LCDと無関係な遠方ローカル線の情報を運行情報表示から除外する。
 */
internal fun isExcludedFromLcdServiceInfo(
    lineName: String,
    statusLabel: String,
    detailText: String,
    isCurrentOrTransferLine: Boolean
): Boolean {
    val combined = "$statusLabel $detailText"
    // 長期災害・バス代行・過去年月の被災情報（米坂線など）は表示対象外
    if (LCD_LONG_TERM_DISRUPTION_KEYWORDS.any { combined.contains(it) } ||
        LCD_LONG_TERM_YEAR_MONTH_REGEX.containsMatchIn(combined)
    ) {
        return true
    }
    // 乗車中・乗換先の路線は遠方ローカル線フィルタの対象外
    if (isCurrentOrTransferLine) return false
    val cleanLine = lineName.replace(" ", "").replace("　", "")
    if (LCD_EXCLUDED_REGIONAL_LINE_KEYWORDS.any { cleanLine.contains(it) }) {
        return true
    }
    return false
}

/**
 * 運行情報本文の文字数に応じて192dp枠内へ見切れなく収まるフォントサイズ・行間・最大行数を返す。
 */
internal fun computeServiceInfoBodyTypography(bodyLength: Int): Triple<Float, Float, Int> {
    return when {
        bodyLength <= 55 -> Triple(13f, 18.5f, 5)
        bodyLength <= 85 -> Triple(12f, 16.5f, 6)
        bodyLength <= 120 -> Triple(11f, 15f, 7)
        else -> Triple(10f, 13.5f, 8)
    }
}

internal data class LcdServiceStatusItem(
    val lineName: String,
    val lineColor: Color,
    val statusKind: String,   // "suspend", "delay", "info", "normal"
    val statusLabelJp: String,
    val statusLabelEn: String,
    val detailText: String,
    val isCurrentOrTransferLine: Boolean
)

internal data class LcdServiceInfoSnapshot(
    val items: List<LcdServiceStatusItem>,
    val hasLiveFeed: Boolean,
    val hasDisruption: Boolean,
    val updatedTimeLabelJp: String,
    val updatedTimeLabelEn: String
)

private fun normalizeServiceLineMatchKey(name: String): String {
    var s = name
        .replace("JR", "", ignoreCase = true)
        .replace("ＪＲ", "")
        .replace(" ", "")
        .replace("　", "")
        .trim()
    val operatorPrefixes = listOf("東京メトロ", "都営", "東急", "西武", "東武", "京王", "小田急", "京急", "京成", "相鉄")
    for (prefix in operatorPrefixes) {
        if (s.startsWith(prefix)) {
            val stripped = s.removePrefix(prefix)
            if (stripped.removeSuffix("線").length >= 2) {
                s = stripped
                break
            }
        }
    }
    return s.removeSuffix("線").ifEmpty { s }
}

private fun isLineMatchForLcd(a: String, b: String): Boolean {
    if (a.isBlank() || b.isBlank()) return false
    val na = normalizeServiceLineMatchKey(a)
    val nb = normalizeServiceLineMatchKey(b)
    if (na.isEmpty() || nb.isEmpty()) return false
    if (na == nb) return true
    return na.length >= 2 && nb.length >= 2 && (na.contains(nb) || nb.contains(na))
}

/**
 * 遅延・運行情報の本文に「明確な原因・事象」（人身事故・車両点検・安全確認・影響・ため等）が
 * 記載されているかを判定する純粋関数。
 * 「一部列車に最大約3分の遅れ（2本）」のような理由記載のない軽微な列車遅延サマリーより、
 * 明確な事由のある公式遅延情報を LCD や運行情報ボードで優先表示するために使用する。
 */
internal fun hasExplicitDelayReason(detailText: String): Boolean {
    val t = detailText.replace(" ", "").replace("　", "").trim()
    if (t.isEmpty()) return false
    val reasonKeywords = listOf(
        "影響", "ため", "による", "より", "人身事故", "車両点検", "車両故障", "信号",
        "安全確認", "踏切", "混雑", "お客様", "急病人", "救護", "荷物", "ドア",
        "線路", "異音", "強風", "大雨", "大雪", "落雷", "停電", "倒木", "動物",
        "支障", "故障", "トラブル", "規制", "直通", "折返し", "折り返し",
        "事故", "点検", "確認", "見合わせ", "運休", "地震", "濃霧", "発煙", "火災",
        "非常停止", "線路内", "立入", "立ち入り", "接触", "衝突", "輸送障害"
    )
    return reasonKeywords.any { t.contains(it) }
}

/**
 * 運行情報の優先順位ランク（数値が小さいほど高優先）：
 * 0 = 運転見合わせ / 1 = 明確な理由のある遅延 / 2 = 理由のない一部列車遅延 / 3 = お知らせ / 4 = 平常運転
 */
internal fun computeServiceStatusPriorityRank(statusKind: String, detailText: String): Int = when (statusKind) {
    "suspend" -> 0
    "delay" -> if (hasExplicitDelayReason(detailText)) 1 else 2
    "info" -> 3
    else -> 4
}

internal fun buildLcdServiceInfoSnapshot(
    jrStatuses: List<JrEastRealtimeManager.PublicLineStatus>,
    privateStatuses: List<OdptPrivateRailRealtimeManager.PrivateTrainInfoEntry>,
    currentLineName: String,
    currentLineColor: Color,
    nextTransferLineName: String?,
    nextTransferLineColor: Color?,
    nextStationTransferLines: List<TrainTransferBadgeInfo>,
    now: LocalDateTime,
    jrCentralStatuses: List<JrCentralRealtimeManager.JrCentralLineStatus> = emptyList()
): LcdServiceInfoSnapshot {
    val hasLive = jrStatuses.isNotEmpty() || jrCentralStatuses.isNotEmpty() || privateStatuses.isNotEmpty()
    val hhmm = String.format("%02d:%02d", now.hour, now.minute)
    val isCurrentJrCentral = isJrCentral315LcdSection(currentLineName, "")

    val allLiveItems = ArrayList<LcdServiceStatusItem>()
    val seenKeys = HashSet<String>()

    fun isImportantLine(lineJa: String): Boolean {
        if (isLineMatchForLcd(lineJa, currentLineName)) return true
        if (!nextTransferLineName.isNullOrBlank() && isLineMatchForLcd(lineJa, nextTransferLineName)) return true
        return false
    }

    fun isTransferBadgeLine(lineJa: String): Boolean {
        return nextStationTransferLines.any { isLineMatchForLcd(lineJa, it.nameJp) }
    }

    fun resolveColor(lineJa: String, operatorHint: String): Color {
        if (isLineMatchForLcd(lineJa, currentLineName)) return currentLineColor
        if (!nextTransferLineName.isNullOrBlank() && nextTransferLineColor != null && isLineMatchForLcd(lineJa, nextTransferLineName)) {
            return nextTransferLineColor
        }
        nextStationTransferLines.firstOrNull { isLineMatchForLcd(lineJa, it.nameJp) }?.let { return it.color }
        return resolveTrainLineTheme(lineJa, operatorHint, 0L).lineColor
    }

    for (jrc in jrCentralStatuses) {
        val important = isImportantLine(jrc.lineNameJa) ||
            (isCurrentJrCentral && jrc.lineId == "tokaido_shizuoka" && currentLineName.contains("東海道"))
        if (!important && !isCurrentJrCentral && !JrCentralRealtimeManager.isJrCentralLineRelevantToKantoShizuoka(jrc.lineId, jrc.lineNameJa)) {
            continue
        }
        val normKey = normalizeServiceLineMatchKey(jrc.lineNameJa)
        if (normKey.isEmpty() || !seenKeys.add("jrc:${jrc.lineId}:$normKey")) continue
        val labelEn = when (jrc.statusKind) {
            "suspend" -> "Suspended"
            "delay" -> "Delayed"
            "info" -> "Notice"
            else -> "On Time"
        }
        val labelJp = jrc.statusLabel.ifBlank {
            when (jrc.statusKind) {
                "suspend" -> "運転見合わせ"
                "delay" -> "遅延"
                "info" -> "お知らせ"
                else -> "平常運転"
            }
        }
        val jrcColor = if (jrc.lineColorHex != 0L) Color(jrc.lineColorHex) else resolveColor(jrc.lineNameJa, "JR東海")
        allLiveItems.add(
            LcdServiceStatusItem(
                lineName = jrc.lineNameJa,
                lineColor = jrcColor,
                statusKind = jrc.statusKind,
                statusLabelJp = labelJp,
                statusLabelEn = labelEn,
                detailText = jrc.noteText.trim(),
                isCurrentOrTransferLine = important
            )
        )
    }

    for (jr in jrStatuses) {
        val normKey = normalizeServiceLineMatchKey(jr.lineNameJa)
        if (normKey.isEmpty() || !seenKeys.add("jr:$normKey")) continue
        val labelEn = when (jr.statusKind) {
            "suspend" -> "Suspended"
            "delay" -> "Delayed"
            "info" -> "Notice"
            else -> "On Time"
        }
        val labelJp = jr.statusLabel.ifBlank {
            when (jr.statusKind) {
                "suspend" -> "運転見合わせ"
                "delay" -> "遅延"
                "info" -> "お知らせ"
                else -> "平常運転"
            }
        }
        allLiveItems.add(
            LcdServiceStatusItem(
                lineName = jr.lineNameJa,
                lineColor = resolveColor(jr.lineNameJa, "JR東日本"),
                statusKind = jr.statusKind,
                statusLabelJp = labelJp,
                statusLabelEn = labelEn,
                detailText = jr.noteText.trim(),
                isCurrentOrTransferLine = isImportantLine(jr.lineNameJa)
            )
        )
    }

    for (pr in privateStatuses) {
        val normKey = normalizeServiceLineMatchKey(pr.lineNameJa)
        if (normKey.isEmpty() || !seenKeys.add("pr:$normKey")) continue
        val labelJp = when (pr.statusKind) {
            "suspend" -> "運転見合わせ"
            "delay" -> "遅延"
            "info" -> "お知らせ"
            else -> "平常運転"
        }
        val labelEn = when (pr.statusKind) {
            "suspend" -> "Suspended"
            "delay" -> "Delayed"
            "info" -> "Notice"
            else -> "On Time"
        }
        allLiveItems.add(
            LcdServiceStatusItem(
                lineName = pr.lineNameJa,
                lineColor = resolveColor(pr.lineNameJa, OdptPrivateRailRealtimeManager.resolveOperatorJa(pr.operatorId)),
                statusKind = pr.statusKind,
                statusLabelJp = labelJp,
                statusLabelEn = labelEn,
                detailText = pr.statusTextJa.trim(),
                isCurrentOrTransferLine = isImportantLine(pr.lineNameJa)
            )
        )
    }

    val disruptions = allLiveItems.filter { item ->
        (item.statusKind == "suspend" || item.statusKind == "delay" || item.statusKind == "info") &&
            !isExcludedFromLcdServiceInfo(
                lineName = item.lineName,
                statusLabel = item.statusLabelJp,
                detailText = item.detailText,
                isCurrentOrTransferLine = item.isCurrentOrTransferLine
            )
    }
    if (disruptions.isNotEmpty()) {
        val sorted = disruptions.sortedWith(
            compareByDescending<LcdServiceStatusItem> { it.isCurrentOrTransferLine }
                .thenBy { computeServiceStatusPriorityRank(it.statusKind, it.detailText) }
                .thenByDescending { isTransferBadgeLine(it.lineName) }
        ).take(3)
        return LcdServiceInfoSnapshot(
            items = sorted,
            hasLiveFeed = true,
            hasDisruption = true,
            updatedTimeLabelJp = "${hhmm}現在",
            updatedTimeLabelEn = "As of $hhmm"
        )
    }

    // 遅延・見合わせゼロ時（平常運転）またはオフライン時：乗車路線・乗換先・次駅乗換路線を中心に表示
    val normalItems = ArrayList<LcdServiceStatusItem>(4)
    val addedNames = HashSet<String>()
    fun addBaseline(name: String, color: Color, important: Boolean) {
        val clean = name.trim()
        val key = normalizeServiceLineMatchKey(clean)
        if (clean.isEmpty() || !addedNames.add(key)) return
        normalItems.add(
            LcdServiceStatusItem(
                lineName = clean,
                lineColor = color,
                statusKind = "normal",
                statusLabelJp = if (hasLive) "平常運転" else "定刻ダイヤ",
                statusLabelEn = if (hasLive) "On Time" else "Timetable",
                detailText = "",
                isCurrentOrTransferLine = important
            )
        )
    }

    addBaseline(currentLineName, currentLineColor, important = true)
    if (!nextTransferLineName.isNullOrBlank()) {
        addBaseline(
            nextTransferLineName,
            nextTransferLineColor ?: resolveTrainLineTheme(nextTransferLineName, "", 0L).lineColor,
            important = true
        )
    }
    for (tb in nextStationTransferLines) {
        if (normalItems.size >= 4) break
        addBaseline(tb.nameJp, tb.color, important = false)
    }
    if (hasLive) {
        for (live in allLiveItems) {
            if (normalItems.size >= 4) break
            addBaseline(live.lineName, live.lineColor, important = false)
        }
    }

    return LcdServiceInfoSnapshot(
        items = normalItems.take(4),
        hasLiveFeed = hasLive,
        hasDisruption = false,
        updatedTimeLabelJp = if (hasLive) "${hhmm}現在" else "オフライン",
        updatedTimeLabelEn = if (hasLive) "As of $hhmm" else "Offline"
    )
}

/**
 * 実車埼京線E233-7000（三菱セサミクロ）特有の左右フェード型グレー見出しリボン。
 * 日本語部分は BIZ UDPゴシック（lcdFonts.jp）、英語部分は Helvetica（lcdFonts.latin）で全画面統一する。
 */
@Composable
private fun LcdSesamiSectionRibbon(
    titleJp: String,
    titleEn: String,
    modifier: Modifier = Modifier
) {
    val lcdFonts = LocalLcdFonts.current
    val ribbonText = remember(titleJp, titleEn, lcdFonts) {
        buildAnnotatedString {
            withStyle(SpanStyle(fontFamily = lcdFonts.jp, fontWeight = FontWeight.Bold)) {
                append(titleJp)
            }
            if (titleEn.isNotBlank()) {
                withStyle(SpanStyle(fontFamily = lcdFonts.latin, fontWeight = FontWeight.Bold)) {
                    append(" / ")
                    append(titleEn)
                }
            }
        }
    }
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(21.dp)
            .background(
                Brush.horizontalGradient(
                    0.00f to Color(0x0099A3B0),
                    0.12f to Color(0xD899A3B0),
                    0.50f to Color(0xFF939DA9),
                    0.88f to Color(0xD899A3B0),
                    1.00f to Color(0x0099A3B0)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = ribbonText,
            color = Color(0xFF0E1116),
            fontSize = 12.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = LocalTextStyle.current.copy(
                platformStyle = PlatformTextStyle(includeFontPadding = false)
            )
        )
    }
}

/**
 * 乗換案内用の公式路線記号を解決する。
 * ナンバリング非導入路線（八高線・相模線・川越線・水戸線・水郡線・総武本線・新幹線など）では空文字を返し、
 * ナンバリング表示と同一サイズの路線カラー塗りつぶし正方形（■）で表示させる。
 */
internal fun resolveLcdTransferBadgePrefix(
    explicitPrefix: String,
    lineName: String
): String {
    val cleanLine = lineName.trim()
    if (cleanLine.contains("新幹線")) return ""
    val explicit = explicitPrefix.trim().uppercase()
    if (explicit.isNotEmpty()) {
        return if (explicit.matches(Regex("^[A-Z]{1,3}$"))) explicit else ""
    }
    val inferred = resolveTrainLineTheme(cleanLine, "", 0L).linePrefix.trim().uppercase()
    return if (inferred.matches(Regex("^[A-Z]{1,3}$"))) inferred else ""
}

/**
 * 実車埼京線E233-7000「のりかえ / Transfer」画面準拠の公式路線記号マーク。
 * - JR東日本等：白地に太めの路線カラー枠＋黒ゴシック路線記号（例: [JY], [JS]）
 * - 地下鉄・京急・京成等：丸枠（白地＋路線カラー枠）
 * - 東急各線：路線カラー塗りつぶし＋白抜き記号
 * - ナンバリング非導入路線：ナンバリング枠と同じサイズ（size × size）・角丸の路線カラー塗りつぶし四角（■）
 */
@Composable
private fun LcdTransferLineSymbolBadge(
    prefix: String,
    lineName: String,
    lineColor: Color,
    size: Dp = 30.dp
) {
    val theme = remember(lineName, lineColor) { resolveTrainLineTheme(lineName, "", 0L) }
    val displayPrefix = remember(prefix, lineName) { resolveLcdTransferBadgePrefix(prefix, lineName) }
    val lcdFonts = LocalLcdFonts.current
    val squareShape = RoundedCornerShape(3.5.dp)

    if (displayPrefix.isBlank()) {
        Box(
            modifier = Modifier
                .size(size)
                .clip(squareShape)
                .background(lineColor)
        )
        return
    }

    val isCircle = theme.isCircleBadge
    val shape = if (isCircle) CircleShape else squareShape
    val isFilled = !isCircle && displayPrefix in TOKYU_FILLED_BADGE_PREFIXES
    val borderW = (size.value * 0.095f).coerceIn(2.0f, 3.0f).dp

    Box(
        modifier = Modifier
            .size(size)
            .clip(shape)
            .background(if (isFilled) lineColor else Color.White)
            .then(
                if (!isFilled) Modifier.border(borderW, lineColor, shape)
                else Modifier
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = displayPrefix,
            color = if (isFilled) Color.White else Color(0xFF0E1116),
            fontSize = if (displayPrefix.length >= 2) (size.value * 0.45f).sp else (size.value * 0.54f).sp,
            fontWeight = FontWeight.Black,
            fontFamily = lcdFonts.latin,
            letterSpacing = if (displayPrefix.length >= 2) (-0.3).sp else 0.sp,
            maxLines = 1,
            softWrap = false,
            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

/**
 * 実車埼京線E233-7000（三菱セサミクロ）完全準拠「のりかえ / Transfer」画面（高さ192.dp固定）。
 * 白地オープンレイアウト＋左右フェードのグレー見出しリボン「のりかえ / Transfer」＋
 * 中央揃えの公式路線記号（[JY], [JS]等）＋日本語路線名＋英語路線名（例: 山手線 / Yamanote Line）。
 * 経路上の次の乗換路線に一致する行は、バッジを増やさず日本語路線名を赤文字で強調する。
 */
@Composable
private fun TrainLcdTransferListView(
    transferLines: List<TrainTransferBadgeInfo>,
    nextTransitLeg: RouteLeg?
) {
    val lcdFonts = LocalLcdFonts.current
    val nextLegName = nextTransitLeg?.lineName ?: ""
    val pages = remember(transferLines) {
        if (transferLines.isEmpty()) emptyList() else transferLines.chunked(6)
    }
    var pageIdx by remember(pages) { mutableIntStateOf(0) }
    LaunchedEffect(pages) {
        pageIdx = 0
        if (pages.size >= 2) {
            while (true) {
                delay(5_000L)
                pageIdx = (pageIdx + 1) % pages.size
            }
        }
    }
    val safePageIdx = pageIdx.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    val pageItems = pages.getOrNull(safePageIdx) ?: emptyList()

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(Color.White)
    ) {
        Spacer(Modifier.height(7.dp))
        LcdSesamiSectionRibbon(titleJp = "のりかえ", titleEn = "Transfer")

        BoxWithConstraints(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            val contentMaxW = maxWidth
            if (pageItems.size <= 3) {
                // 1〜3路線：大崎駅など実車写真そのままの1列中央配置（左揃えブロックを画面中央に配置・はみ出し防止）
                val badgeSize = if (pageItems.size <= 2) 30.dp else 25.dp
                val jpSize = if (pageItems.size <= 2) 16.sp else 14.sp
                val enSize = if (pageItems.size <= 2) 10.sp else 9.sp
                val rowGap = if (pageItems.size <= 2) 13.dp else 7.dp

                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .widthIn(max = contentMaxW)
                        .width(IntrinsicSize.Max),
                    verticalArrangement = Arrangement.spacedBy(rowGap)
                ) {
                    pageItems.forEach { badge ->
                        val isRouteNext = nextLegName.isNotBlank() && isLineMatchForLcd(badge.nameJp, nextLegName)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            LcdTransferLineSymbolBadge(
                                prefix = badge.prefix,
                                lineName = badge.nameJp,
                                lineColor = badge.color,
                                size = badgeSize
                            )
                            Column(
                                modifier = Modifier.widthIn(max = (contentMaxW - badgeSize - 14.dp).coerceAtLeast(100.dp)),
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = badge.nameJp,
                                    color = if (isRouteNext) LCD_ALIGHT_RED else Color(0xFF0E1116),
                                    fontSize = jpSize,
                                    lineHeight = (jpSize.value + 2.5f).sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = lcdFonts.jp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false)
                                    )
                                )
                                if (badge.nameEn.isNotBlank()) {
                                    Spacer(Modifier.height(1.dp))
                                    Text(
                                        text = badge.nameEn,
                                        color = Color(0xFF1A1F26),
                                        fontSize = enSize,
                                        lineHeight = (enSize.value + 2f).sp,
                                        fontWeight = FontWeight.Medium,
                                        fontFamily = lcdFonts.latin,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = LocalTextStyle.current.copy(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                // 4〜6路線：主要ターミナル（赤羽・大宮・新宿・東京等）向けの2列整列レイアウト
                val splitAt = (pageItems.size + 1) / 2
                val leftCol = pageItems.subList(0, splitAt)
                val rightCol = pageItems.subList(splitAt, pageItems.size)
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .fillMaxWidth()
                        .padding(bottom = if (pages.size >= 2) 14.dp else 0.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    listOf(leftCol, rightCol).forEach { colItems ->
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            colItems.forEach { badge ->
                                val isRouteNext = nextLegName.isNotBlank() && isLineMatchForLcd(badge.nameJp, nextLegName)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                ) {
                                    LcdTransferLineSymbolBadge(
                                        prefix = badge.prefix,
                                        lineName = badge.nameJp,
                                        lineColor = badge.color,
                                        size = 22.dp
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = badge.nameJp,
                                            color = if (isRouteNext) LCD_ALIGHT_RED else Color(0xFF0E1116),
                                            fontSize = 12.5.sp,
                                            lineHeight = 14.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = lcdFonts.jp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false)
                                            )
                                        )
                                        if (badge.nameEn.isNotBlank()) {
                                            Spacer(Modifier.height(1.dp))
                                            Text(
                                                text = badge.nameEn,
                                                color = Color(0xFF1A1F26),
                                                fontSize = 8.5.sp,
                                                lineHeight = 10.sp,
                                                fontWeight = FontWeight.Medium,
                                                fontFamily = lcdFonts.latin,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 7路線以上の大ターミナルは右下に実車同様のページ番号（例: 1/2）を表示
            if (pages.size >= 2) {
                Text(
                    text = "${safePageIdx + 1}/${pages.size}",
                    color = Color(0xFF0E1116),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = lcdFonts.latin,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(bottom = 1.dp)
                )
            }
        }
    }
}

/**
 * 駅間走行中の実車埼京線E233-7000（三菱セサミクロ）完全準拠「運行情報 / Train Information」画面（高さ192.dp固定）。
 * - 常に統一された BIZ UDPゴシック（lcdFonts.jp）で描画し、上段の3秒言語切替でフォントが化けたりチラついたりしない。
 * - 複数路線の遅延時は表示開始からちょうど8秒ごとに穏やかに切替（表示直後に1〜2秒で切り替わらない）。
 * - 本文文字数に応じてフォントサイズ・行間を自動最適化し、長文の運行情報でも192dp枠内で見切れを防止する。
 */
@Composable
private fun TrainLcdServiceInfoView(
    snapshot: LcdServiceInfoSnapshot,
    currentLineName: String,
    currentPageIndex: Int = 0,
    manualFlipNonce: Int = 0,
    onPageIndexChanged: (Int) -> Unit = {}
) {
    val lcdFonts = LocalLcdFonts.current
    val disruptionCount = if (snapshot.hasDisruption) snapshot.items.size else 0
    val safeFeaturedIdx = if (disruptionCount > 0) currentPageIndex.coerceIn(0, disruptionCount - 1) else 0
    val latestPageIdx by rememberUpdatedState(safeFeaturedIdx)
    val latestOnPageChanged by rememberUpdatedState(onPageIndexChanged)
    var lastPageChangedMs by remember(snapshot.items, manualFlipNonce) {
        mutableLongStateOf(System.currentTimeMillis())
    }

    LaunchedEffect(snapshot.items, manualFlipNonce) {
        lastPageChangedMs = System.currentTimeMillis()
        if (snapshot.hasDisruption && snapshot.items.size >= 2) {
            while (true) {
                delay(LCD_SERVICE_INFO_PAGE_HOLD_MS)
                val next = (latestPageIdx + 1) % snapshot.items.size
                lastPageChangedMs = System.currentTimeMillis()
                latestOnPageChanged(next)
            }
        }
    }
    DisposableEffect(snapshot.items) {
        onDispose {
            // 現在ページを1.5秒以上閲覧した後に画面が切り替わった場合は次ページへ進めておき、次回は続きから表示する
            if (snapshot.hasDisruption && snapshot.items.size >= 2 &&
                (System.currentTimeMillis() - lastPageChangedMs) >= 1_500L
            ) {
                latestOnPageChanged((latestPageIdx + 1) % snapshot.items.size)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(Color.White)
    ) {
        Spacer(Modifier.height(7.dp))
        LcdSesamiSectionRibbon(titleJp = "運行情報", titleEn = "Train Information")

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (snapshot.hasDisruption && snapshot.items.isNotEmpty()) {
                Crossfade(
                    targetState = safeFeaturedIdx,
                    animationSpec = tween(durationMillis = 420, easing = LcdSmoothEase),
                    label = "serviceInfoPageCrossfade",
                    modifier = Modifier.fillMaxSize()
                ) { pageIdx ->
                    val featured = snapshot.items[pageIdx.coerceIn(0, snapshot.items.lastIndex)]
                    val headingText = formatLcdServiceInfoHeading(
                        lineName = featured.lineName,
                        statusLabelJp = featured.statusLabelJp,
                        statusLabelEn = featured.statusLabelEn,
                        isEnglish = false
                    )
                    val headingSp = when {
                        headingText.length >= 20 -> 12f
                        headingText.length >= 16 -> 13f
                        else -> 13.5f
                    }
                    val bodyMessage = featured.detailText.ifBlank {
                        when (featured.statusKind) {
                            "suspend" -> "${featured.lineName}は、現在運転を見合わせています。"
                            "delay" -> "${featured.lineName}は、一部列車に遅れがでています。"
                            else -> "${featured.lineName}に運行情報が発表されています。"
                        }
                    }
                    val (bodySp, bodyLineHeightSp, bodyMaxLines) = computeServiceInfoBodyTypography(bodyMessage.length)

                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(start = 18.dp, end = 18.dp, top = 7.dp, bottom = 22.dp)
                        ) {
                            Text(
                                text = headingText,
                                color = Color(0xFF0E1116),
                                fontSize = headingSp.sp,
                                lineHeight = (headingSp + 4f).sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = lcdFonts.jp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                )
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = bodyMessage,
                                color = Color(0xFF0E1116),
                                fontSize = bodySp.sp,
                                lineHeight = bodyLineHeightSp.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = lcdFonts.jp,
                                maxLines = bodyMaxLines,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false)
                                )
                            )
                        }

                        Text(
                            text = "${pageIdx + 1}/${snapshot.items.size}",
                            color = Color(0xFF0E1116),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = lcdFonts.latin,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 14.dp, bottom = 7.dp)
                        )
                    }
                }
            } else {
                val headingText = if (snapshot.hasLiveFeed) {
                    formatLcdServiceInfoHeading("運行情報", "平常運転", "Normal Operation", isEnglish = false)
                } else {
                    formatLcdServiceInfoHeading("運行情報", "オフライン", "Offline", isEnglish = false)
                }
                val bodyMessage = if (snapshot.hasLiveFeed) {
                    "現在、${currentLineName}をはじめ首都圏の主な路線はおおむね平常通り運転しています。"
                } else {
                    "現在オフラインのため、最新の運行情報は取得できません。時刻表ダイヤをもとに案内しています。"
                }
                val (bodySp, bodyLineHeightSp, bodyMaxLines) = computeServiceInfoBodyTypography(bodyMessage.length)

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = 18.dp, end = 18.dp, top = 7.dp, bottom = 22.dp)
                ) {
                    Text(
                        text = headingText,
                        color = Color(0xFF0E1116),
                        fontSize = 13.5.sp,
                        lineHeight = 17.5.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        )
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = bodyMessage,
                        color = Color(0xFF0E1116),
                        fontSize = bodySp.sp,
                        lineHeight = bodyLineHeightSp.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp,
                        maxLines = bodyMaxLines,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false)
                        )
                    )
                }

                Text(
                    text = "1/1",
                    color = Color(0xFF0E1116),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = lcdFonts.latin,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 14.dp, bottom = 7.dp)
                )
            }
        }
    }
}

/**
 * 実車LCDおなじみの大型JIS鉄道マナー・安全啓発ピクトグラム（純ベクターCanvas描画）
 * - 0: 優先席・携帯電話電源OFF（赤禁止円＋斜線＋スマートフォン）
 * - 1: 駆け込み乗車禁止・閉まるドア注意（左右銀ドア＋黄色警戒線＋閉扉矢印＋赤注意マーク）
 * - 2: リュック前抱え・手荷物配慮（鉄道ブルーJIS人物＋前抱えバッグ＋緑OKリング）
 */
@Composable
private fun LcdRealTrainJisPictogram(
    noticeIndex: Int,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val cy = h / 2f
        val r = minOf(w, h) * 0.43f

        when (noticeIndex) {
            0 -> {
                // 優先席・携帯電話電源OFF（実車おなじみの赤禁止円＋スマホ＋電波）
                drawCircle(color = Color.White, radius = r, center = Offset(cx, cy))
                // スマホ本体
                val phoneW = r * 0.62f
                val phoneH = r * 1.05f
                val pLeft = cx - phoneW / 2f
                val pTop = cy - phoneH / 2f
                drawRoundRect(
                    color = Color(0xFF111827),
                    topLeft = Offset(pLeft, pTop),
                    size = Size(phoneW, phoneH),
                    cornerRadius = CornerRadius(phoneW * 0.16f, phoneW * 0.16f)
                )
                // 液晶画面
                drawRoundRect(
                    color = Color(0xFFDBEAFE),
                    topLeft = Offset(pLeft + phoneW * 0.12f, pTop + phoneH * 0.14f),
                    size = Size(phoneW * 0.76f, phoneH * 0.66f),
                    cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                )
                // ホームボタン
                drawCircle(
                    color = Color.White,
                    radius = phoneW * 0.08f,
                    center = Offset(cx, pTop + phoneH * 0.90f)
                )
                // 左上・右上の電波波紋
                val waveStroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round)
                drawArc(
                    color = Color(0xFF0284C7),
                    startAngle = -55f,
                    sweepAngle = 55f,
                    useCenter = false,
                    topLeft = Offset(cx + phoneW * 0.15f, cy - r * 0.58f),
                    size = Size(r * 0.65f, r * 0.65f),
                    style = waveStroke
                )
                // 赤の禁止リング＋斜線
                val red = Color(0xFFDC2626)
                val ringW = r * 0.18f
                drawCircle(color = red, radius = r, center = Offset(cx, cy), style = Stroke(width = ringW))
                val slashOff = r * 0.68f
                drawLine(
                    color = red,
                    start = Offset(cx - slashOff, cy - slashOff),
                    end = Offset(cx + slashOff, cy + slashOff),
                    strokeWidth = ringW * 0.92f
                )
            }
            1 -> {
                // 閉まるドア注意・駆け込み乗車防止ピクトグラム
                val doorTop = cy - r * 0.90f
                val doorH = r * 1.80f
                val doorW = r * 0.72f
                val gap = r * 0.34f
                // 背景（車内暗色）
                drawRect(
                    color = Color(0xFF1E293B),
                    topLeft = Offset(cx - gap, doorTop),
                    size = Size(gap * 2f, doorH)
                )
                // 左右の金属ドア
                val doorColor = Color(0xFFCBD5E1)
                val doorBorder = Color(0xFF475569)
                drawRect(color = doorColor, topLeft = Offset(cx - gap - doorW, doorTop), size = Size(doorW, doorH))
                drawRect(color = doorBorder, topLeft = Offset(cx - gap - doorW, doorTop), size = Size(doorW, doorH), style = Stroke(1.5.dp.toPx()))
                drawRect(color = doorColor, topLeft = Offset(cx + gap, doorTop), size = Size(doorW, doorH))
                drawRect(color = doorBorder, topLeft = Offset(cx + gap, doorTop), size = Size(doorW, doorH), style = Stroke(1.5.dp.toPx()))
                // ドア窓
                val winColor = Color(0xFFE0F2FE)
                drawRoundRect(color = winColor, topLeft = Offset(cx - gap - doorW * 0.78f, doorTop + doorH * 0.12f), size = Size(doorW * 0.56f, doorH * 0.42f), cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()))
                drawRoundRect(color = winColor, topLeft = Offset(cx + gap + doorW * 0.22f, doorTop + doorH * 0.12f), size = Size(doorW * 0.56f, doorH * 0.42f), cornerRadius = CornerRadius(3.dp.toPx(), 3.dp.toPx()))
                // 黄色戸挟み警戒縦ライン
                val yellow = Color(0xFFFACC15)
                drawRect(color = yellow, topLeft = Offset(cx - gap - 4.dp.toPx(), doorTop), size = Size(4.dp.toPx(), doorH))
                drawRect(color = yellow, topLeft = Offset(cx + gap, doorTop), size = Size(4.dp.toPx(), doorH))
                // 中央の赤い注意三角「!」
                val triR = r * 0.52f
                val triPath = Path().apply {
                    moveTo(cx, cy - triR * 0.92f)
                    lineTo(cx + triR, cy + triR * 0.78f)
                    lineTo(cx - triR, cy + triR * 0.78f)
                    close()
                }
                drawPath(triPath, color = Color(0xFFDC2626))
                drawLine(
                    color = Color.White,
                    start = Offset(cx, cy - triR * 0.34f),
                    end = Offset(cx, cy + triR * 0.20f),
                    strokeWidth = 3.2.dp.toPx(),
                    cap = StrokeCap.Round
                )
                drawCircle(color = Color.White, radius = 2.dp.toPx(), center = Offset(cx, cy + triR * 0.48f))
            }
            else -> {
                // リュック前抱え・手荷物配慮JISピクトグラム
                val blue = Color(0xFF0F4C81)
                val green = Color(0xFF008B45)
                drawCircle(color = Color(0xFFF0FDF4), radius = r, center = Offset(cx, cy))
                drawCircle(color = green, radius = r, center = Offset(cx, cy), style = Stroke(width = 3.dp.toPx()))
                // 人物頭部
                drawCircle(color = blue, radius = r * 0.22f, center = Offset(cx - r * 0.12f, cy - r * 0.46f))
                // 胴体
                drawRoundRect(
                    color = blue,
                    topLeft = Offset(cx - r * 0.34f, cy - r * 0.18f),
                    size = Size(r * 0.44f, r * 0.88f),
                    cornerRadius = CornerRadius(r * 0.16f, r * 0.16f)
                )
                // 前に抱えたリュック（オレンジ茶で視認性アップ）
                drawRoundRect(
                    color = Color(0xFFEA580C),
                    topLeft = Offset(cx + r * 0.04f, cy - r * 0.10f),
                    size = Size(r * 0.42f, r * 0.56f),
                    cornerRadius = CornerRadius(r * 0.12f, r * 0.12f)
                )
                // 抱える腕
                drawLine(
                    color = blue,
                    start = Offset(cx - r * 0.04f, cy - r * 0.06f),
                    end = Offset(cx + r * 0.26f, cy + r * 0.20f),
                    strokeWidth = 4.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * 駅間走行中の実車VIS／三菱セサミクロ準拠「のりかえのご案内 / 車内からのご案内」画面（高さ192.dp固定）。
 * - 乗換ありの偶数サイクル：実車風の「のりかえのご案内」スキーマ（路線記号・種別ベベルバッジ・発車時刻・番線・降車駅赤文字）
 * - 通常／奇数サイクル：実車おなじみの大型JIS鉄道ピクトグラム＋太ゴシック体マナー啓発＋下段到着案内バー
 */
@Composable
private fun TrainLcdOnboardNoticeView(
    lcdState: TrainLcdResolvedState,
    trainLeg: RouteLeg,
    nextTransitLeg: RouteLeg?,
    nextLegColor: Color?,
    tickMillis: Long
) {
    val lcdFonts = LocalLcdFonts.current
    val alightStop = lcdState.allStops.getOrNull(lcdState.alightStopIndex)
    val alightName = alightStop?.kanji?.ifBlank { trainLeg.toName } ?: trainLeg.toName
    val remainingStoppingStops = remember(lcdState.allStops, lcdState.prevStopIndex, lcdState.alightStopIndex) {
        val start = (lcdState.prevStopIndex + 1).coerceAtMost(lcdState.allStops.size)
        val end = (lcdState.alightStopIndex + 1).coerceAtMost(lcdState.allStops.size)
        if (start < end) {
            lcdState.allStops.subList(start, end).count { !it.isPassStation }.coerceAtLeast(1)
        } else {
            1
        }
    }
    val fallbackLegMin = if (trainLeg.depTime != null && trainLeg.arrTime != null) {
        Duration.between(trainLeg.depTime, trainLeg.arrTime).toMinutes().toInt()
    } else {
        1
    }
    val etaMin = (alightStop?.minutesFromNow ?: fallbackLegMin).coerceAtLeast(1)
    val arrTimeStr = trainLeg.arrTime?.let { String.format("%02d:%02d", it.hour, it.minute) } ?: ""

    val cycleStep = ((tickMillis / LCD_BETWEEN_STATION_CYCLE_MS) % 3L).toInt()
    val transferLeg = if (cycleStep == 0) nextTransitLeg else null

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(Color.White)
    ) {
        Spacer(Modifier.height(7.dp))
        if (transferLeg != null) {
            // =================================================================
            // 実車埼京線E233-7000準拠「のりかえのご案内 / Transfer Guide」画面
            // =================================================================
            LcdSesamiSectionRibbon(titleJp = "のりかえのご案内", titleEn = "Transfer Guide")

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 18.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.SpaceEvenly
            ) {
                // 上段：降車駅（赤文字強調）＋残り駅数・所要分
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "乗換駅",
                            color = Color(0xFF475569),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = lcdFonts.jp
                        )
                        Text(
                            text = alightName,
                            color = LCD_ALIGHT_RED,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Black,
                            fontFamily = lcdFonts.jp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "あと${remainingStoppingStops}駅 · 約${etaMin}分",
                        color = Color(0xFF0E1116),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp,
                        maxLines = 1
                    )
                }

                // 下段：乗換先列車（公式路線記号＋路線名＋発車時刻・行先・番線）
                val nextDep = transferLeg.depTime?.let { String.format("%02d:%02d", it.hour, it.minute) } ?: ""
                val nextColor = nextLegColor ?: Color(0xFF0284C7)
                val nextType = transferLeg.trainType.substringBefore("（").substringBefore("(").trim()
                val nextHead = YamanoteHeadsignResolver.formatHeadsignForDisplay(
                    headsign = transferLeg.headsign,
                    isBus = false,
                    hasTrip = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        LcdTransferLineSymbolBadge(
                            prefix = "",
                            lineName = transferLeg.lineName,
                            lineColor = nextColor,
                            size = 28.dp
                        )
                        Column(verticalArrangement = Arrangement.Center) {
                            Text(
                                text = listOfNotNull(
                                    transferLeg.lineName.takeIf { it.isNotBlank() },
                                    nextType.takeIf { it.isNotBlank() }
                                ).joinToString("　"),
                                color = Color(0xFF0E1116),
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = lcdFonts.jp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (nextHead.isNotBlank() || transferLeg.platform.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = listOfNotNull(
                                        nextHead.takeIf { it.isNotBlank() },
                                        transferLeg.platform.takeIf { it.isNotBlank() }
                                    ).joinToString(" · "),
                                    color = Color(0xFF334155),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = lcdFonts.jp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    if (nextDep.isNotBlank()) {
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = nextDep,
                                color = Color(0xFF0E1116),
                                fontSize = 18.5.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1
                            )
                            Text(
                                text = "発",
                                color = Color(0xFF475569),
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                fontFamily = lcdFonts.jp
                            )
                        }
                    }
                }
            }
        } else {
            // =================================================================
            // 実車おなじみの大型JISピクトグラム「車内からのご案内 / Information」画面
            // =================================================================
            val noticeIndex = if (nextTransitLeg != null) (cycleStep - 1).coerceIn(0, 2) else cycleStep
            val (noticeTitleJp, noticeBodyJp, noticeBodyEn) = when (noticeIndex) {
                0 -> Triple(
                    "優先席付近では携帯電話の電源をお切りください",
                    "混雑時には、優先席付近で携帯電話の電源をお切りくださいますようご協力をお願いします。",
                    "Please turn off mobile phones near priority seats when crowded."
                )
                1 -> Triple(
                    "駆け込み乗車はおやめください",
                    "ドアが閉まりかけてからのご乗車は大変危険です。次の電車をご利用ください。",
                    "Rushing onto the train as the doors are closing is dangerous."
                )
                else -> Triple(
                    "手荷物のご配慮をお願いします",
                    "リュックサックなどは前に抱えるか、網棚の上に置いてご利用ください。",
                    "Please hold backpacks in front of you or use overhead racks."
                )
            }

            LcdSesamiSectionRibbon(titleJp = "車内からのご案内", titleEn = "Information")

            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.White)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // 左: 実車サイズの大型JISピクトグラム
                LcdRealTrainJisPictogram(
                    noticeIndex = noticeIndex,
                    modifier = Modifier.size(72.dp)
                )
                // 右: 統一BIZ UDPゴシック体の日本語＆Helvetica英語併記
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = noticeTitleJp,
                        color = Color(0xFF0E1116),
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = noticeBodyJp,
                        color = Color(0xFF1F2937),
                        fontSize = 10.sp,
                        lineHeight = 14.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = lcdFonts.jp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = noticeBodyEn,
                        color = Color(0xFF475569),
                        fontSize = 8.5.sp,
                        lineHeight = 11.sp,
                        fontWeight = FontWeight.Medium,
                        fontFamily = lcdFonts.latin,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 下段: 控えめな降車駅到着案内（降車駅のみ赤文字強調）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = "降車駅",
                        color = Color(0xFF475569),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp
                    )
                    Text(
                        text = alightName,
                        color = LCD_ALIGHT_RED,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = lcdFonts.jp,
                        maxLines = 1
                    )
                }
                Text(
                    text = "あと${remainingStoppingStops}駅 · 約${etaMin}分${if (arrTimeStr.isNotBlank()) "（${arrTimeStr}着）" else ""}",
                    color = Color(0xFF1E293B),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = lcdFonts.jp,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * 中段メインヘッダーの駅名（「にしはちおうじ」「Nishi-Hachiōji」「せいせきさくらがおか」等）を
 * 実車LCD（三菱セサミクロ / E233・E235系）同様に可能な限り大きな縦サイズを保ったまま、
 * 長体（scaleX）を優先活用して利用可能幅 `availWidthDp` 内へ100%収める。
 */
internal fun computeFittedMainHeaderStyle(
    text: String,
    isFullWidth: Boolean,
    availWidthDp: Float,
    maxSp: Float,
    isHiragana: Boolean = false
): Triple<Float, Float, Float> {
    val len = text.length.coerceAtLeast(1)
    val safeAvail = (availWidthDp - 4f).coerceAtLeast(100f)

    if (isFullWidth) {
        val spacing = when {
            len == 2 -> 5f
            len == 3 -> 2f
            else -> 0f
        }
        // 実車準拠：長い駅名でも縦の高さを大きく保ち、まず長体（scaleX）で収める
        val baseSp = when {
            len <= 2 -> maxSp.coerceAtMost(44f)
            len == 3 -> maxSp.coerceAtMost(42f)
            len == 4 -> maxSp.coerceAtMost(40f)
            len == 5 -> maxSp.coerceAtMost(38f)
            len == 6 -> maxSp.coerceAtMost(36f)
            len == 7 -> maxSp.coerceAtMost(34f) // 例: にしはちおうじ (7文字)
            len == 8 -> maxSp.coerceAtMost(33f) // 例: むさしこがねい / きたあかばね
            len == 9 -> maxSp.coerceAtMost(31f)
            else -> maxSp.coerceAtMost(29f)     // 例: せいせきさくらがおか (10文字)
        }
        val charFactor = if (isHiragana) 0.96f else 1.02f
        val estWithSpacing = len * (baseSp * charFactor) + (len - 1).coerceAtLeast(0) * spacing
        if (estWithSpacing <= safeAvail) {
            return Triple(baseSp, 1f, spacing)
        }
        val estNoSpacing = len * (baseSp * charFactor)
        if (estNoSpacing <= safeAvail) {
            return Triple(baseSp, 1f, 0f)
        }
        val minScaleX = if (isHiragana) 0.56f else 0.58f
        val neededScaleX = (safeAvail / estNoSpacing).coerceIn(minScaleX, 1f)
        val widthAfterScale = estNoSpacing * neededScaleX
        val finalSp = if (widthAfterScale <= safeAvail) {
            baseSp
        } else {
            (baseSp * (safeAvail / widthAfterScale)).coerceIn(16f, baseSp)
        }
        return Triple(finalSp, neededScaleX, 0f)
    } else {
        // 英語ローマ字表記 (例: "Nishi-Hachiōji" 14文字, "Seiseki-Sakuragaoka" 19文字)
        val baseSp = when {
            len <= 8 -> maxSp.coerceAtMost(39f)
            len <= 11 -> maxSp.coerceAtMost(37f)
            len <= 14 -> maxSp.coerceAtMost(35f)
            len <= 17 -> maxSp.coerceAtMost(33f)
            else -> maxSp.coerceAtMost(31f)
        }
        val glyphFactor = 0.57f
        val estUnscaledWidth = len * (baseSp * glyphFactor)
        if (estUnscaledWidth <= safeAvail) {
            return Triple(baseSp, 1f, 0f)
        }
        val minScaleX = 0.58f
        val neededScaleX = (safeAvail / estUnscaledWidth).coerceIn(minScaleX, 1f)
        val widthAfterScale = estUnscaledWidth * neededScaleX
        val finalSp = if (widthAfterScale <= safeAvail) {
            baseSp
        } else {
            (baseSp * (safeAvail / widthAfterScale)).coerceIn(14f, baseSp)
        }
        return Triple(finalSp, neededScaleX, 0f)
    }
}

private val TOKYU_FILLED_BADGE_PREFIXES = setOf("TY", "DT", "MG", "OM", "IK", "TM", "SH", "SG", "KD")
private val JR_EAST_NUMBERING_PREFIXES = setOf(
    "JA", "JB", "JC", "JE", "JH", "JI", "JJ", "JK", "JL", "JM", "JN", "JO", "JS", "JT", "JU", "JY"
)

/**
 * JR東日本公式スリーレターコード（E233系7000番台・E235系セサミクロの駅ナンバリング下部黒帯に表示）
 */
internal fun resolveJrThreeLetterCode(stationKanji: String, linePrefix: String): String {
    if (linePrefix !in JR_EAST_NUMBERING_PREFIXES) return ""
    return when (cleanStationKanjiKey(stationKanji)) {
        "東京" -> "TYO"
        "神田" -> "KND"
        "秋葉原" -> "AKB"
        "上野" -> "UEN"
        "日暮里" -> "NPR"
        "池袋" -> "IKB"
        "新宿" -> "SJK"
        "渋谷" -> "SBY"
        "恵比寿" -> "EBS"
        "大崎" -> "OSK"
        "品川" -> "SGW"
        "高輪ゲートウェイ" -> "TGW"
        "浜松町" -> "HMC"
        "新橋" -> "SMB"
        "赤羽" -> "ABN"
        "浦和" -> "URW"
        "大宮" -> "OMY"
        "川崎" -> "KWS"
        "横浜" -> "YHM"
        "武蔵小杉" -> "MKG"
        "立川" -> "TCW"
        "八王子" -> "HCJ"
        "西船橋" -> "NFB"
        "船橋" -> "FNB"
        "千葉" -> "CHB"
        "柏" -> "KSW"
        "北千住" -> "KSJ"
        "錦糸町" -> "KSC"
        "大船" -> "OFN"
        "戸塚" -> "TTK"
        else -> ""
    }
}

/**
 * 駅ナンバリングバッジ（事業者別の実車三菱セサミクロ仕様完全準拠）
 * - JR東日本主要駅: 路線色太枠＋下部黒帯スリーレターコード（SJK / IKB / SBY / TYO / OMY 等）
 * - 東急電鉄 (TY/DT/MG/OM等): 路線カラー全面塗り＋白抜き文字
 * - 東京メトロ・都営・京王・小田急・京急: 正円リング
 * - 東武・西武・JR一般駅: 角丸正方形太枠
 */
@Composable
private fun TrainStationNumberBadge(
    linePrefix: String,
    stationDigits: String,
    lineColor: Color,
    isCircle: Boolean,
    stationKanji: String = ""
) {
    val latinFont = LocalLcdFonts.current.latin
    val isTokyuFilled = !isCircle && linePrefix in TOKYU_FILLED_BADGE_PREFIXES
    val threeLetter = remember(stationKanji, linePrefix) {
        resolveJrThreeLetterCode(stationKanji, linePrefix)
    }

    if (isTokyuFilled) {
        // 東急セサミクロ本物仕様: 路線カラー全面塗り＋上部微細ハイライト＋白抜き太字
        val shape = RoundedCornerShape(6.dp)
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(shape)
                .background(
                    Brush.verticalGradient(
                        0.0f to lightenColor(lineColor, 0.14f),
                        0.5f to lineColor,
                        1.0f to darkenColor(lineColor, 0.14f)
                    )
                )
                .border(1.5.dp, Color.White.copy(alpha = 0.85f), shape),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text(
                    text = linePrefix,
                    color = Color.White,
                    fontSize = 12.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = latinFont,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = stationDigits,
                    color = Color.White,
                    fontSize = 18.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = latinFont,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
        return
    }

    if (threeLetter.isNotEmpty() && !isCircle) {
        // JR東日本公式スリーレターコード付きナンバリングバッジ（E233-7000埼京線・E235系等）
        val outerShape = RoundedCornerShape(5.5.dp)
        Column(
            modifier = Modifier
                .width(44.dp)
                .height(48.dp)
                .clip(outerShape)
                .background(Color(0xFF111317)),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(35.dp)
                    .padding(1.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.White)
                    .border(3.2.dp, lineColor, RoundedCornerShape(4.dp)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = linePrefix,
                        color = Color(0xFF0F1217),
                        fontSize = 10.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = latinFont,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                    Text(
                        text = stationDigits,
                        color = Color(0xFF0F1217),
                        fontSize = 15.5.sp,
                        lineHeight = 15.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = latinFont,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = threeLetter,
                    color = Color.White,
                    fontSize = 9.sp,
                    lineHeight = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.6.sp,
                    fontFamily = latinFont,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
        return
    }

    val shape = if (isCircle) RoundedCornerShape(50) else RoundedCornerShape(5.dp)
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(Color.White, shape)
            .border(3.8.dp, lineColor, shape),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = linePrefix,
                color = Color(0xFF0F1217),
                fontSize = 12.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Text(
                text = stationDigits,
                color = Color(0xFF0F1217),
                fontSize = 17.5.sp,
                lineHeight = 17.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
    }
}

/**
 * ビュー1: 三菱セサミクロ準拠 直近8駅路線進行バー
 * - 埼京線E233-7000 / 東急5050系 / 東武60000・70000系準拠のメタリック立体バー＆ウェーブ発光3連シェブロン
 * - 終点駅付近でも実車通り左向き矢印先端＆「分 / min」ラベルを維持
 * - 各停車駅直下のミニ乗換路線カラードット＋最下段の次駅乗換詳細リスト
 */
/**
 * 種別・行先・号車と完全に同期した路線図用の日本語/英語 同時等速クロスフェード不透明度 (jpAlpha, enAlpha) を返す。
 */
internal fun computeSyncedJpEnAlphas(
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    progress: Float
): Pair<Float, Float> {
    if (prevIsEnglish == curIsEnglish) {
        return if (curIsEnglish) 0f to 1f else 1f to 0f
    }
    val cf = computeLcdLangCrossfadeFrame(progress)
    return if (curIsEnglish) {
        cf.oldAlpha to cf.newAlpha
    } else {
        cf.newAlpha to cf.oldAlpha
    }
}

@Composable
private fun TrainLcdSingleRowProgressView(
    lcdState: TrainLcdResolvedState,
    trainLeg: RouteLeg,
    lineColor: Color,
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    langProgressProvider: () -> Float,
    @Suppress("UNUSED_PARAMETER") headsignKanji: String = ""
) {
    // 連続する通過駅が多い区間（南武線快速・中央特快・京王特急など）でも、
    // 進行度(segmentProgress)に応じて8駅ウィンドウを滑らかに送り、次の停車駅と現在位置シェブロンが常に破綻せず表示されるようにする
    val rawStartIdx = lcdState.prevStopIndex.coerceIn(0, (lcdState.allStops.size - 1).coerceAtLeast(0))
    val spanToTarget = (lcdState.targetStopIndex - rawStartIdx).coerceAtLeast(1)

    val rawTrainOffsetInSpan: Float = when (lcdState.phase) {
        TrainLcdPhase.BEFORE_DEPARTURE, TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
        TrainLcdPhase.ARRIVING_AT -> (spanToTarget - 0.26f).coerceAtLeast(0.68f)
        TrainLcdPhase.NEXT_STATION -> {
            val baseFrac = lcdState.segmentProgress.coerceIn(0.18f, 0.78f)
            (spanToTarget * baseFrac).coerceIn(0.38f, (spanToTarget - 0.30f).coerceAtLeast(0.45f))
        }
    }

    val startIdx = when {
        lcdState.phase == TrainLcdPhase.BEFORE_DEPARTURE || lcdState.phase == TrainLcdPhase.STOPPING_AT || lcdState.phase == TrainLcdPhase.STATION_TRANSFER -> rawStartIdx
        spanToTarget > 7 -> {
            val followShift = (rawTrainOffsetInSpan - 1.2f).roundToInt().coerceIn(0, spanToTarget - 2)
            (rawStartIdx + followShift).coerceIn(0, (lcdState.allStops.size - 2).coerceAtLeast(0))
        }
        spanToTarget >= 4 && rawTrainOffsetInSpan >= 2.15f -> {
            val passSlide = (rawTrainOffsetInSpan - 1.35f).toInt().coerceIn(0, spanToTarget - 2)
            (rawStartIdx + passSlide).coerceIn(0, (lcdState.allStops.size - 2).coerceAtLeast(0))
        }
        else -> rawStartIdx
    }

    val windowStops = lcdState.allStops.drop(startIdx).take(8)
    val windowShift = (startIdx - rawStartIdx).coerceAtLeast(0)
    val targetSlotFromRight = (lcdState.targetStopIndex - startIdx).coerceIn(1, 7)

    val currentTrainSlotPos: Float = when (lcdState.phase) {
        TrainLcdPhase.BEFORE_DEPARTURE -> 0f
        TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
        TrainLcdPhase.ARRIVING_AT -> (targetSlotFromRight - 0.25f).coerceAtLeast(0.68f)
        TrainLcdPhase.NEXT_STATION -> {
            (rawTrainOffsetInSpan - windowShift.toFloat()).coerceIn(0.36f, (targetSlotFromRight - 0.28f).coerceAtLeast(0.42f))
        }
    }

    val lcdFonts = LocalLcdFonts.current
    val (jpStationAlpha, enStationAlpha) = computeSyncedJpEnAlphas(
        prevIsEnglish = prevIsEnglish,
        curIsEnglish = curIsEnglish,
        progress = langProgressProvider()
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(
                Brush.verticalGradient(
                    0.0f to Color(0xFFF6F8FB),
                    0.55f to Color(0xFFFFFFFF),
                    1.0f to Color(0xFFEDF1F6)
                )
            )
            .padding(top = 12.dp, bottom = 5.dp)
    ) {
        // 1. 駅名＆駅ナンバリング列（下部の乗換帯を廃し、駅名エリアをゆったり120dp確保して上端の見切れ・窮屈さを解消）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 28.dp, end = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                val displaySlots = (7 downTo 0).map { slotIdx -> windowStops.getOrNull(slotIdx) }
                for ((colPos, stop) in displaySlots.withIndex()) {
                    val slotIdxFromRight = 7 - colPos
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        if (stop != null) {
                            val isAlreadyPassed = (lcdState.phase == TrainLcdPhase.NEXT_STATION || lcdState.phase == TrainLcdPhase.ARRIVING_AT) &&
                                (slotIdxFromRight == 0 || slotIdxFromRight.toFloat() < currentTrainSlotPos)

                            // 通過駅（isPassStation）または既に出発・通過した駅は薄いグレーで表示、降車駅（目的地・乗換駅）は赤文字のみで強調
                            val isDimmed = stop.isPassStation || isAlreadyPassed
                            val isAlightHighlight = stop.isAlightStation && !stop.isPassStation && !isAlreadyPassed
                            val textColor = when {
                                stop.isPassStation -> Color(0xFFB4BECB)
                                isAlreadyPassed -> Color(0xFFA0AAB8)
                                isAlightHighlight -> LCD_ALIGHT_RED
                                else -> Color(0xFF0F141A)
                            }
                            val codeColor = when {
                                stop.isPassStation -> Color(0xFFB8C2CE)
                                isAlreadyPassed -> Color(0xFFA0AAB8)
                                isAlightHighlight -> LCD_ALIGHT_RED
                                else -> Color(0xFF111827)
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                // 駅名エリア（日本語縦書き ⇔ 英語斜め表記をクリップ・重なりゼロで滑らか切替）
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    // 日本語レイヤー
                                    if (jpStationAlpha > 0.005f) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .graphicsLayer { alpha = jpStationAlpha },
                                            contentAlignment = Alignment.BottomCenter
                                        ) {
                                            VerticalJapaneseStationName(
                                                name = stop.kanji,
                                                color = textColor,
                                                isHighlighted = isAlightHighlight,
                                                isDimmed = isDimmed,
                                                lineColor = lineColor,
                                                modifier = Modifier.padding(bottom = 2.dp)
                                            )
                                        }
                                    }
                                    // 英語レイヤー（親Columnにはalphaレイヤーを付けず、Textの色alphaのみで制御して1/8幅クリップを完全防止）
                                    run {
                                        val isRightEdgeSlot = slotIdxFromRight <= 1
                                        val formattedRomaji = remember(stop.romaji, isRightEdgeSlot) {
                                            when {
                                                stop.romaji.contains("-") && (stop.romaji.length >= 10 || (isRightEdgeSlot && stop.romaji.length >= 8)) ->
                                                    stop.romaji.replaceFirst("-", "-\n")
                                                stop.romaji.contains(" ") && stop.romaji.length >= 10 ->
                                                    stop.romaji.replaceFirst(" ", "\n")
                                                else -> stop.romaji
                                            }
                                        }
                                        val maxLineLen = remember(formattedRomaji) {
                                            formattedRomaji.split("\n").maxOfOrNull { it.length } ?: formattedRomaji.length
                                        }
                                        val diagSp = when {
                                            isRightEdgeSlot && maxLineLen >= 10 -> 9.2.sp
                                            maxLineLen >= 13 -> 9.5.sp
                                            maxLineLen >= 10 -> 10.5.sp
                                            else -> 11.5.sp
                                        }
                                        val diagScaleX = when {
                                            maxLineLen >= 12 -> 0.86f
                                            maxLineLen >= 9 -> 0.92f
                                            else -> 1f
                                        }
                                        val rotAngle = if (slotIdxFromRight == 0) -66f else -58f
                                        val xOff = if (slotIdxFromRight == 0) (-2).dp else 2.dp

                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(bottom = 2.dp),
                                            contentAlignment = Alignment.BottomCenter
                                        ) {
                                            // Text自身の色alphaで透過制御するため、斜め回転テキストが1/8スロット幅で切り抜かれる現象が一切起きない（降車駅は赤文字のみで強調）
                                            Text(
                                                text = formattedRomaji,
                                                color = textColor.copy(alpha = textColor.alpha * enStationAlpha),
                                                fontSize = diagSp,
                                                lineHeight = (diagSp.value + 0.5f).sp,
                                                fontWeight = if (isDimmed) FontWeight.Bold else FontWeight.Black,
                                                fontFamily = lcdFonts.latin,
                                                maxLines = 2,
                                                    softWrap = false,
                                                    modifier = Modifier
                                                        .wrapContentWidth(unbounded = true, align = Alignment.Start)
                                                        .offset(x = xOff, y = (-3).dp)
                                                        .graphicsLayer {
                                                            transformOrigin = TransformOrigin(0f, 0.85f)
                                                            rotationZ = rotAngle
                                                        },
                                                    style = LocalTextStyle.current.copy(
                                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                        textGeometricTransform = TextGeometricTransform(scaleX = diagScaleX)
                                                    )
                                                )
                                            }
                                        }
                                    }

                                // 駅ナンバリング (ナンバリング設定駅のみ表示)
                                if (stop.stationNumberCode.isNotBlank()) {
                                    Text(
                                        text = stop.stationNumberCode,
                                        color = codeColor,
                                        fontSize = 10.sp,
                                        fontWeight = if (isDimmed) FontWeight.Bold else FontWeight.Black,
                                        fontFamily = lcdFonts.latin,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                } else {
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // 2. 三菱セサミクロ準拠 3Dメタリック路線カラー進行バー（終点時も含め常に左向き矢印先端）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
                .padding(horizontal = 6.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val arrowTipW = 28.dp.toPx()
                val contentStart = 28.dp.toPx()
                val contentEnd = w - 4.dp.toPx()
                val slotW = (contentEnd - contentStart) / 8f
                val slot0CenterX = contentEnd - slotW * 0.5f

                val barPath = Path().apply {
                    moveTo(0f, h / 2f)
                    lineTo(arrowTipW, 0f)
                    lineTo(w, 0f)
                    lineTo(w, h)
                    lineTo(arrowTipW, h)
                    close()
                }

                // 3D円筒メタリックグラデーション（路線カラー＋上辺ガラス光沢）
                val metallicLineBrush = Brush.verticalGradient(
                    0.0f to darkenColor(lineColor, 0.28f),
                    0.18f to lightenColor(lineColor, 0.24f),
                    0.44f to lightenColor(lineColor, 0.42f),
                    0.68f to lineColor,
                    1.0f to darkenColor(lineColor, 0.36f)
                )
                drawPath(barPath, brush = metallicLineBrush)

                // 走行中（NEXT_STATION / ARRIVING_AT）は現在位置シェブロンより右側をメタリックシルバーグレーにする
                if (lcdState.phase == TrainLcdPhase.NEXT_STATION || lcdState.phase == TrainLcdPhase.ARRIVING_AT) {
                    val splitX = (slot0CenterX - slotW * currentTrainSlotPos).coerceIn(arrowTipW, w)
                    val grayBrush = Brush.verticalGradient(
                        0.0f to Color(0xFF7B838E),
                        0.25f to Color(0xFFAEB6C0),
                        0.50f to Color(0xFFE8ECF2),
                        0.75f to Color(0xFF9EA6B2),
                        1.0f to Color(0xFF6C737D)
                    )
                    drawRect(
                        brush = grayBrush,
                        topLeft = Offset(splitX, 0f),
                        size = Size(w - splitX, h)
                    )
                }

                drawPath(
                    barPath,
                    color = darkenColor(lineColor, 0.44f),
                    style = Stroke(width = 1.dp.toPx())
                )
            }

            // 左先端の「分 / min」ラベル（種別・行先と同じ同時等速クロスフェード）
            Box(
                modifier = Modifier
                    .width(36.dp)
                    .fillMaxHeight()
                    .padding(start = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                LcdLangCrossfade(
                    previousState = prevIsEnglish,
                    currentState = curIsEnglish,
                    progressProvider = langProgressProvider,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) { isEn ->
                    Text(
                        text = if (isEn) "min" else "分",
                        color = Color.White,
                        fontSize = if (isEn) 10.5.sp else 11.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }

            // 各停車駅の所要分数カプセル（通過駅は小ドット）と、ウェーブ発光3連シェブロン現在位置インジケーター
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 28.dp, end = 4.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val displaySlots = (7 downTo 0).map { slotIdx -> windowStops.getOrNull(slotIdx) }
                    for ((colPos, stop) in displaySlots.withIndex()) {
                        val slotIdxFromRight = 7 - colPos
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (stop != null) {
                                if (slotIdxFromRight == 0) {
                                    if (lcdState.phase == TrainLcdPhase.BEFORE_DEPARTURE) {
                                        Box(
                                            modifier = Modifier
                                                .width(30.dp)
                                                .height(22.dp)
                                                .background(darkenColor(lineColor, 0.18f), RoundedCornerShape(4.dp))
                                                .border(1.2.dp, Color.White.copy(alpha = 0.9f), RoundedCornerShape(4.dp)),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Canvas(modifier = Modifier.size(12.dp)) {
                                                val p = Path().apply {
                                                    moveTo(size.width * 0.18f, size.height * 0.5f)
                                                    lineTo(size.width * 0.82f, size.height * 0.12f)
                                                    lineTo(size.width * 0.82f, size.height * 0.88f)
                                                    close()
                                                }
                                                drawPath(p, color = Color.White)
                                            }
                                        }
                                    }
                                } else if (stop.isPassStation && slotIdxFromRight.toFloat() >= currentTrainSlotPos) {
                                    // 通過駅: バーを途切れさせず極小半透明ドットのみ表示（セサミクロ準拠）
                                    Box(
                                        modifier = Modifier
                                            .size(4.5.dp)
                                            .background(Color.White.copy(alpha = 0.55f), CircleShape)
                                    )
                                } else if (!stop.isPassStation && slotIdxFromRight.toFloat() >= currentTrainSlotPos) {
                                    // 停車駅: 三菱セサミクロ準拠 3D光沢白カプセル（降車駅もバッジ装飾せず赤文字のみで強調）
                                    val capsuleShape = RoundedCornerShape(6.dp)
                                    Box(
                                        modifier = Modifier
                                            .width(33.dp)
                                            .height(22.dp)
                                            .clip(capsuleShape)
                                            .background(
                                                brush = Brush.verticalGradient(
                                                    0.0f to Color(0xFFFFFFFF),
                                                    0.50f to Color(0xFFF1F5F9),
                                                    1.0f to Color(0xFFD8E0EA)
                                                )
                                            )
                                            .border(
                                                width = 1.0.dp,
                                                color = Color(0xFF475569).copy(alpha = 0.55f),
                                                shape = capsuleShape
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${stop.minutesFromNow}",
                                            color = if (stop.isAlightStation) LCD_ALIGHT_RED else Color(0xFF0B0E12),
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 走行中（NEXT_STATION / ARRIVING_AT）の三菱セサミクロ ウェーブ発光3連赤白シェブロン `<<<`
                // （専用の子Canvas内だけでアニメーション状態を読み取り、路線図全体の60〜120fps再コンポーズを防止）
                if (lcdState.phase == TrainLcdPhase.NEXT_STATION || lcdState.phase == TrainLcdPhase.ARRIVING_AT) {
                    SesamiWaveChevronOverlay(
                        currentTrainSlotPos = currentTrainSlotPos,
                        batterySaverMode = NavigationState.batterySaverMode,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // 3. 下部: 乗換一覧は専用の「のりかえ / Transfer」画面へ集約し、路線図下部は右下注記のみですっきり配置（同時等速クロスフェード）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
                .padding(horizontal = 10.dp),
            contentAlignment = Alignment.BottomEnd
        ) {
            LcdLangCrossfade(
                previousState = prevIsEnglish,
                currentState = curIsEnglish,
                progressProvider = langProgressProvider,
                contentAlignment = Alignment.BottomEnd,
                modifier = Modifier.fillMaxSize()
            ) { isEn ->
                Text(
                    text = if (isEn) {
                        "Time shown does not include transfer or waiting time."
                    } else {
                        "のりかえ、待ち合わせ時間は含まれません。電車により多少時間は異なります。"
                    },
                    color = Color(0xFF334155),
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

/**
 * ビュー2: 全駅2段バー一覧ビュー（動画1 `2116.mp4` 後半 00:20〜00:40 の左→右2段路線バー＆通過駅薄字表示を完全再現）
 */
@Composable
private fun TrainLcdTwoRowAllStationsView(
    lcdState: TrainLcdResolvedState,
    lineColor: Color,
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    langProgressProvider: () -> Float
) {
    val stops = lcdState.allStops
    val perRow = ((stops.size + 1) / 2).coerceIn(8, 14)
    val upperRowStops = stops.take(perRow)
    val lowerRowStops = stops.drop(perRow).take(perRow)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(188.dp)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFF6F8FB),
                        Color(0xFFFFFFFF),
                        Color(0xFFEDF1F6)
                    )
                )
            )
            .padding(horizontal = 6.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // 上段バー (左から右へ進行)
        CompactStationProgressRowLeftToRight(
            rowStops = upperRowStops,
            totalSlots = perRow,
            lineColor = lineColor,
            prevIsEnglish = prevIsEnglish,
            curIsEnglish = curIsEnglish,
            langProgressProvider = langProgressProvider,
            isFirstRow = true,
            modifier = Modifier.weight(1f)
        )

        // 下段バー (左から右へ進行)
        CompactStationProgressRowLeftToRight(
            rowStops = lowerRowStops,
            totalSlots = perRow,
            lineColor = lineColor,
            prevIsEnglish = prevIsEnglish,
            curIsEnglish = curIsEnglish,
            langProgressProvider = langProgressProvider,
            isFirstRow = false,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun CompactStationProgressRowLeftToRight(
    rowStops: List<TrainLcdStopItem>,
    totalSlots: Int,
    lineColor: Color,
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    langProgressProvider: () -> Float,
    isFirstRow: Boolean,
    modifier: Modifier = Modifier
) {
    val slotCount = totalSlots.coerceAtLeast(8)
    val lcdFonts = LocalLcdFonts.current
    Column(modifier = modifier.fillMaxWidth()) {
        // 駅名列（種別・行先と完全に同期した同時等速クロスフェード）
        val (twoRowJpAlpha, twoRowEnAlpha) = computeSyncedJpEnAlphas(
            prevIsEnglish = prevIsEnglish,
            curIsEnglish = curIsEnglish,
            progress = langProgressProvider()
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 10.dp, end = 28.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            for (idx in 0 until slotCount) {
                val stop = rowStops.getOrNull(idx)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    if (stop != null) {
                        val isAlightHighlight = stop.isAlightStation && !stop.isPassStation
                        val stColor = when {
                            stop.isPassStation -> Color(0xFFB4BECB)
                            isAlightHighlight -> LCD_ALIGHT_RED
                            else -> Color(0xFF0F141A)
                        }
                        if (twoRowJpAlpha > 0.005f) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer { alpha = twoRowJpAlpha },
                                contentAlignment = Alignment.BottomCenter
                            ) {
                                VerticalJapaneseStationName(
                                    name = stop.kanji,
                                    color = stColor,
                                    isHighlighted = stop.isAlightStation && !stop.isPassStation,
                                    isDimmed = stop.isPassStation,
                                    lineColor = lineColor,
                                    compact = true
                                )
                            }
                        }
                        val compactRomaji = remember(stop.romaji) {
                            if (stop.romaji.length >= 11 && stop.romaji.contains("-")) {
                                stop.romaji.replaceFirst("-", "-\n")
                            } else {
                                stop.romaji
                            }
                        }
                        Text(
                            text = compactRomaji,
                            color = stColor.copy(alpha = stColor.alpha * twoRowEnAlpha),
                            fontSize = if (stop.romaji.length >= 12) 8.2.sp else 9.sp,
                            lineHeight = 8.8.sp,
                            fontWeight = if (stop.isPassStation) FontWeight.Bold else FontWeight.Black,
                            fontFamily = LocalLcdFonts.current.latin,
                            maxLines = 2,
                            softWrap = false,
                            modifier = Modifier
                                .wrapContentWidth(unbounded = true, align = Alignment.Start)
                                .offset(x = 1.dp, y = (-4).dp)
                                .graphicsLayer {
                                    transformOrigin = TransformOrigin(0f, 0.85f)
                                    rotationZ = -58f
                                },
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                            )
                        )
                    }
                }
            }
        }

        // メタリックバー（左から右へ進行、右端に「分 ▶ / min ▶」）
        val activeStationsCount = rowStops.size.coerceAtLeast(1)
        val widthFraction = (activeStationsCount.toFloat() / slotCount.toFloat()).coerceIn(0.25f, 1f)
        Box(
            modifier = Modifier
                .fillMaxWidth(if (isFirstRow) 1f else widthFraction)
                .height(19.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val arrowW = 16.dp.toPx()
                val path = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w - arrowW, 0f)
                    lineTo(w, h / 2f)
                    lineTo(w - arrowW, h)
                    lineTo(0f, h)
                    close()
                }
                drawPath(
                    path = path,
                    brush = Brush.verticalGradient(
                        listOf(
                            darkenColor(lineColor, 0.28f),
                            lightenColor(lineColor, 0.34f),
                            lineColor,
                            darkenColor(lineColor, 0.32f)
                        )
                    )
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 28.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val slotsToRender = if (isFirstRow) slotCount else activeStationsCount
                for (idx in 0 until slotsToRender) {
                    val stop = rowStops.getOrNull(idx)
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.Center
                    ) {
                        if (stop != null) {
                            if (isFirstRow && idx == 0) {
                                // 始発駅の右向き白三角 `[>]`
                                Box(
                                    modifier = Modifier
                                        .width(20.dp)
                                        .height(15.dp)
                                        .border(1.dp, Color.White, RoundedCornerShape(2.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "▶",
                                        color = Color.White,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Black,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            } else if (!stop.isPassStation) {
                                Box(
                                    modifier = Modifier
                                        .width(22.dp)
                                        .height(15.dp)
                                        .background(
                                            brush = Brush.verticalGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF1F5F9), Color(0xFFE2E8F0))),
                                            shape = RoundedCornerShape(2.5.dp)
                                        )
                                        .border(
                                            width = 0.7.dp,
                                            color = Color(0xFF94A3B8).copy(alpha = 0.55f),
                                            shape = RoundedCornerShape(2.5.dp)
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${stop.minutesFromNow}",
                                        color = if (stop.isAlightStation) LCD_ALIGHT_RED else Color(0xFF0B0E12),
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Black,
                                        fontFamily = LocalLcdFonts.current.latin,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            } else {
                                // 通過駅の控えめな白ドット（セサミクロ準拠）
                                Box(
                                    modifier = Modifier
                                        .size(3.5.dp)
                                        .background(Color.White.copy(alpha = 0.45f), CircleShape)
                                )
                            }
                        }
                    }
                }
            }

            // 右端の「分 / min」ラベル（種別・行先と同じ同時等速クロスフェード）
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(28.dp)
                    .fillMaxHeight()
                    .padding(end = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                LcdLangCrossfade(
                    previousState = prevIsEnglish,
                    currentState = curIsEnglish,
                    progressProvider = langProgressProvider,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) { isEn ->
                    Text(
                        text = if (isEn) "min" else "分",
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

// ============================================================================
// JR東海 315系風 車内LCDモニター（埼京線LCDの言語切替アニメーションをそのまま継承）
// - 資料1〜3（実車315系 東海道本線 富士/富士川/由比 浜松行）準拠レイアウト
// - ヘッダー: 上端ライン帯 ＋ 黒光沢「普通/Local」バッジ ＋ 「浜松 行 / はままつ ゆき / Bound for Hamamatsu」
//             ＋ 右上「[3] 号車 / Car No. [3]」 ＋ 右中段 JR東海2色ナンバリング枠「CA / 08」 ＋ 下端ライン区切り帯
// - 下段1: 8駅拡大路線図（左→右ライン矢印バー・通過済グレー・白四角停車枠・赤/青白縁シェブロン・ミニCA枠・駅直下乗換表示）
// - 下段2: 全区間俯瞰路線バー（最大15駅＋波線省略「〜」＋終点駅、縦書き漢字＋CA-xx＋白丸ドット＋青シェブロン）
// ============================================================================

private val JR315_LCD_BG_TOP = Color(0xFFE4ECF4)
private val JR315_LCD_BG_MID = Color(0xFFD8E3EE)
private val JR315_LCD_BG_BOTTOM = Color(0xFFCCD9E6)
private val JR315_INK_DARK = Color(0xFF141920)
private val JR315_INK_DIM = Color(0xFF7B8794)

private val JR_CENTRAL_LINE_PREFIXES = setOf(
    "CA", "CB", "CC", "CD", "CE", "CF", "CG", "CH", "CI", "CJ"
)

/**
 * 現在の乗車区間が JR東海 在来線（315系風LCD適用対象）かどうかを判定する。
 * - JR東海の東海道本線（熱海〜豊橋）・御殿場線・身延線・飯田線・ホームライナー等で true。
 * - 東海道新幹線・JR東日本区間（東京〜熱海の東海道線、伊東線、埼京線等）・私鉄各線は false。
 */
internal fun isJrCentral315LcdSection(
    lineName: String,
    operatorLabel: String,
    linePrefix: String = "",
    stopNames: List<String> = emptyList()
): Boolean {
    val cleanLine = lineName.trim()
    val cleanOp = operatorLabel.trim()
    if (cleanLine.contains("新幹線")) return false
    if (cleanOp.contains("JR東海") || cleanOp.contains("ＪＲ東海") || cleanOp.contains("東海旅客")) {
        return true
    }
    if (linePrefix.trim().uppercase() in JR_CENTRAL_LINE_PREFIXES) {
        return true
    }
    if (cleanLine.contains("JR東海") || cleanLine.contains("ＪＲ東海") ||
        cleanLine.contains("御殿場") || cleanLine.contains("身延") ||
        cleanLine.contains("飯田線") || cleanLine.contains("ホームライナー") ||
        cleanLine.contains("ふじかわ")
    ) {
        return true
    }
    if (cleanLine.contains("東海道") && stopNames.isNotEmpty()) {
        val hasJrCentralOnlyStop = stopNames.any { st ->
            val key = cleanStationKanjiKey(st)
            key != "熱海" && stationNumberExactMap["CA"]?.containsKey(key) == true
        }
        if (hasJrCentralOnlyStop) return true
    }
    return false
}

/**
 * JR東海315系LCD 停車中（ただいま 〇〇）の下段表示サイクル。
 * 実車資料1・3と同様に、停車直後はまず「8駅拡大路線図（0）」を表示し、続いて乗換・構内・ホーム図へ巡回する。
 */
internal fun resolveJr315StoppingViewMode(
    tickMillis: Long,
    hasStationTransfers: Boolean,
    isAlightTransferStation: Boolean
): Int {
    return when {
        hasStationTransfers && isAlightTransferStation -> {
            val slot = ((tickMillis % 18_500L) + 18_500L) % 18_500L
            when {
                slot < 6_500L -> 0
                slot < 11_500L -> 7
                slot < 15_000L -> 3
                else -> 2
            }
        }
        hasStationTransfers -> {
            val slot = ((tickMillis % 15_500L) + 15_500L) % 15_500L
            when {
                slot < 6_500L -> 0
                slot < 11_500L -> 7
                else -> 2
            }
        }
        isAlightTransferStation -> {
            val slot = ((tickMillis % 14_500L) + 14_500L) % 14_500L
            when {
                slot < 6_500L -> 0
                slot < 10_500L -> 3
                else -> 2
            }
        }
        else -> {
            val slot = ((tickMillis % 11_500L) + 11_500L) % 11_500L
            if (slot < 7_000L) 0 else 2
        }
    }
}

/**
 * 駅間走行中（NEXT_STATION）の第2路線図スロット（route2）かどうかを判定し、
 * JR東海315系で8駅拡大路線図（資料1・3）と全区間俯瞰バー（資料2）を自然に交互表示する。
 */
internal fun isJr315CorridorOverviewSlot(
    tickMillis: Long,
    hasTransferLines: Boolean,
    hasDisruption: Boolean,
    serviceInfoPageCount: Int
): Boolean {
    val visiblePages = if (hasDisruption) serviceInfoPageCount.coerceIn(1, 5) else 0
    val serviceWindowMs = if (hasDisruption) {
        LCD_SERVICE_INFO_PAGE_HOLD_MS * visiblePages.toLong()
    } else {
        4_500L
    }
    return if (hasTransferLines) {
        val route1End = 6_000L
        val transferEnd = route1End + 6_000L
        val route2End = transferEnd + 5_000L
        val totalCycleMs = route2End + serviceWindowMs
        val slot = ((tickMillis % totalCycleMs) + totalCycleMs) % totalCycleMs
        slot in transferEnd until route2End
    } else {
        val route1End = 6_000L
        val serviceEnd = route1End + serviceWindowMs
        val route2End = serviceEnd + 5_000L
        val totalCycleMs = route2End + 5_000L
        val slot = ((tickMillis % totalCycleMs) + totalCycleMs) % totalCycleMs
        slot in serviceEnd until route2End
    }
}

internal data class Jr315CorridorLayout(
    val directStops: List<TrainLcdStopItem>,
    val terminusStop: TrainLcdStopItem?,
    val hasWaveBreak: Boolean
)

/**
 * JR東海315系 全区間俯瞰バー（資料2: 富士 CA-08 〜 菊川 CA-26 〜 浜松 CA-34）の駅スロット構成を生成する。
 * 残り駅数が maxDirectStops + 1 以下なら波線なしで全駅連続表示、超える場合は先頭 maxDirectStops 駅＋波線「〜」＋終点駅を表示する。
 */
internal fun buildJr315CorridorOverviewLayout(
    allStops: List<TrainLcdStopItem>,
    startIdx: Int,
    maxDirectStops: Int = 15
): Jr315CorridorLayout {
    if (allStops.isEmpty()) return Jr315CorridorLayout(emptyList(), null, false)
    val safeStart = startIdx.coerceIn(0, allStops.lastIndex)
    val remaining = allStops.drop(safeStart)
    val limit = maxDirectStops.coerceAtLeast(6)
    return if (remaining.size <= limit + 1) {
        Jr315CorridorLayout(
            directStops = remaining,
            terminusStop = null,
            hasWaveBreak = false
        )
    } else {
        Jr315CorridorLayout(
            directStops = remaining.take(limit),
            terminusStop = remaining.last(),
            hasWaveBreak = true
        )
    }
}

/**
 * JR東海315系公式 駅ナンバリング正方形バッジ（上部ラインカラー塗り白文字＋下部白地黒太字＋ラインカラー外枠）。
 */
@Composable
private fun JrCentral315StationNumberBadge(
    linePrefix: String,
    stationDigits: String,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    val latinFont = LocalLcdFonts.current.latin
    val shape = RoundedCornerShape(2.dp)
    Column(
        modifier = modifier
            .width(40.dp)
            .height(42.dp)
            .clip(shape)
            .background(Color(0xFFF3F6F9))
            .border(2.dp, lineColor, shape),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(15.dp)
                .background(lineColor),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = linePrefix,
                color = Color.White,
                fontSize = 11.sp,
                lineHeight = 11.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stationDigits,
                color = JR315_INK_DARK,
                fontSize = 18.5.sp,
                lineHeight = 18.5.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
    }
}

/**
 * JR東海315系 8駅路線図バー直上のミニ2色ナンバリング枠（例: [CA / 12]）。
 */
@Composable
private fun JrCentral315MiniStationBadge(
    linePrefix: String,
    stationDigits: String,
    lineColor: Color,
    isDimmed: Boolean,
    isAlightHighlight: Boolean
) {
    val latinFont = LocalLcdFonts.current.latin
    val effectiveAccent = when {
        isDimmed -> Color(0xFF9AA5B2)
        isAlightHighlight -> LCD_ALIGHT_RED
        else -> lineColor
    }
    val digitsColor = when {
        isDimmed -> JR315_INK_DIM
        isAlightHighlight -> LCD_ALIGHT_RED
        else -> JR315_INK_DARK
    }
    val shape = RoundedCornerShape(1.5.dp)
    Column(
        modifier = Modifier
            .width(19.dp)
            .height(20.dp)
            .clip(shape)
            .background(if (isDimmed) Color(0xFFE2E8F0) else Color(0xFFF4F7FA))
            .border(1.dp, effectiveAccent, shape),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(7.5.dp)
                .background(effectiveAccent),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = linePrefix,
                color = Color.White,
                fontSize = 6.sp,
                lineHeight = 6.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stationDigits,
                color = digitsColor,
                fontSize = 9.sp,
                lineHeight = 9.sp,
                fontWeight = FontWeight.Black,
                fontFamily = latinFont,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        }
    }
}

/**
 * JR東海 315系風 ヘッダー部。
 * 言語切替アニメーション（LcdLangCrossfade / LcdStationCylinderRoll）は埼京線LCDの実装を一切変更せずそのまま使用する。
 */
@Composable
private fun JrCentral315LcdHeader(
    phase: TrainLcdPhase,
    lineColor: Color,
    typeJp: String,
    typeEn: String,
    typeBadgeColor: Color,
    headsignKanji: String,
    headsignHiragana: String,
    headsignRomaji: String,
    headsignSuffixKanji: String,
    headsignSuffixHira: String,
    targetStop: TrainLcdStopItem,
    transferStructure: StationTransferStructureInfo,
    displayCarNo: Int,
    headerBadgePrefix: String,
    headerBadgeColor: Color,
    headerStationDigits: String,
    isTargetTrainTerminus: Boolean,
    hideTopTypeAndDest: Boolean,
    prevLangMode: TrainLcdLangMode,
    activeLangMode: TrainLcdLangMode,
    prevTopEnglish: Boolean,
    curTopEnglish: Boolean,
    syncedLangProgressProvider: () -> Float
) {
    val lcdFonts = LocalLcdFonts.current
    val isTransferMode = (phase == TrainLcdPhase.STATION_TRANSFER)

    Column(modifier = Modifier.fillMaxWidth()) {
        // 1. 画面最上端の細いJR東海ラインカラー帯（資料1〜3準拠）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.5.dp)
                .background(lineColor)
        )

        // 2. ヘッダー本体（淡いブルーグレー液晶地）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(94.dp)
                .clipToBounds()
                .background(
                    Brush.verticalGradient(
                        0.0f to JR315_LCD_BG_TOP,
                        1.0f to JR315_LCD_BG_MID
                    )
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 3.dp)
            ) {
                // 上段: 種別バッジ ＋ 行先（右上の号車領域を空ける）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .padding(end = 70.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!hideTopTypeAndDest || isTransferMode) {
                        val effectiveBadgeColor = if (isTransferMode) {
                            transferStructure.toLineColor
                        } else {
                            typeBadgeColor
                        }
                        // 黒光沢ベベル種別バッジ（普通 / Local 等）— 枠固定・内部テキストのみ埼京線同一クロスフェード
                        Box(
                            modifier = Modifier
                                .height(24.dp)
                                .width(78.dp)
                                .clip(RoundedCornerShape(3.5.dp))
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to lightenColor(effectiveBadgeColor, 0.28f),
                                        0.45f to effectiveBadgeColor,
                                        0.52f to darkenColor(effectiveBadgeColor, 0.14f),
                                        1.0f to darkenColor(effectiveBadgeColor, 0.34f)
                                    )
                                )
                                .border(0.9.dp, Color(0xFF0E1218), RoundedCornerShape(3.5.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .fillMaxHeight(0.45f)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.White.copy(alpha = 0.28f),
                                                Color.White.copy(alpha = 0.04f)
                                            )
                                        )
                                    )
                            )
                            LcdLangCrossfade(
                                previousState = prevTopEnglish,
                                currentState = curTopEnglish,
                                progressProvider = syncedLangProgressProvider,
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize()
                            ) { isEn ->
                                val badgeText = if (isTransferMode) {
                                    if (isEn) "Transfer" else "乗換案内"
                                } else {
                                    if (isEn) typeEn else typeJp
                                }
                                val badgeScaleX = if (badgeText.length >= 11) 0.80f else 1f
                                val spacedKanji = if (!isEn && badgeText.length == 2) 3.5.sp else 0.sp
                                Text(
                                    text = badgeText,
                                    color = Color.White,
                                    fontSize = when {
                                        badgeText.length >= 13 -> 9.5.sp
                                        badgeText.length >= 9 -> 11.sp
                                        badgeText.length >= 5 -> 12.5.sp
                                        else -> 14.5.sp
                                    },
                                    letterSpacing = spacedKanji,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        textGeometricTransform = TextGeometricTransform(scaleX = badgeScaleX)
                                    )
                                )
                            }
                        }

                        // 行先表示: 漢字「浜松 行」 / 英語「Bound for Hamamatsu」 / ひらがな「はままつ ゆき」（資料1〜3準拠）
                        LcdLangCrossfade(
                            previousState = prevLangMode,
                            currentState = activeLangMode,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.CenterStart,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                        ) { destLang ->
                            if (isTransferMode) {
                                val trTitle = if (destLang == TrainLcdLangMode.ENGLISH) {
                                    "${transferStructure.toLineEn} (${transferStructure.toPlatformEn})"
                                } else {
                                    "${transferStructure.toLineName} (${transferStructure.toPlatformJp})"
                                }
                                Text(
                                    text = trTitle,
                                    color = JR315_INK_DARK,
                                    fontSize = if (trTitle.length >= 16) 12.sp else 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        textGeometricTransform = TextGeometricTransform(
                                            scaleX = if (trTitle.length >= 16) 0.86f else 0.96f
                                        )
                                    )
                                )
                            } else {
                                when (destLang) {
                                    TrainLcdLangMode.ENGLISH -> {
                                        val engFull = "Bound for $headsignRomaji"
                                        val engSp = when {
                                            engFull.length >= 24 -> 12.5.sp
                                            engFull.length >= 19 -> 13.8.sp
                                            else -> 15.2.sp
                                        }
                                        val engScaleX = when {
                                            engFull.length >= 22 -> 0.84f
                                            engFull.length >= 17 -> 0.92f
                                            else -> 1f
                                        }
                                        Text(
                                            text = engFull,
                                            color = JR315_INK_DARK,
                                            fontSize = engSp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = engScaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.HIRAGANA -> {
                                        val hiraFull = "$headsignHiragana $headsignSuffixHira"
                                        val hiraSp = when {
                                            hiraFull.length >= 11 -> 13.sp
                                            hiraFull.length >= 9 -> 14.5.sp
                                            else -> 15.5.sp
                                        }
                                        val hiraScaleX = if (hiraFull.length >= 10) 0.88f else 1f
                                        Text(
                                            text = hiraFull,
                                            color = JR315_INK_DARK,
                                            fontSize = hiraSp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = hiraScaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.KANJI -> {
                                        val kanjiFull = "$headsignKanji $headsignSuffixKanji"
                                        val kanjiSp = when {
                                            headsignKanji.length >= 7 -> 13.5.sp
                                            headsignKanji.length >= 5 -> 15.sp
                                            else -> 16.5.sp
                                        }
                                        val kanjiScaleX = if (headsignKanji.length >= 6) 0.88f else 1f
                                        Text(
                                            text = kanjiFull,
                                            color = JR315_INK_DARK,
                                            fontSize = kanjiSp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = kanjiScaleX)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // 中段: 状態ラベル（「ただいま」「次は」「Next」） ＋ 特大駅名（埼京線同一ロールアニメ） ＋ 右側 JR東海2色ナンバリング枠
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .padding(end = 34.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val statusBoxWidth = if (isTargetTrainTerminus && (phase == TrainLcdPhase.NEXT_STATION || phase == TrainLcdPhase.ARRIVING_AT)) {
                        64.dp
                    } else {
                        62.dp
                    }
                    Box(
                        modifier = Modifier
                            .width(statusBoxWidth)
                            .fillMaxHeight()
                            .padding(bottom = 4.dp),
                        contentAlignment = Alignment.BottomStart
                    ) {
                        val prevStatusText = resolveLcdStatusLabel(phase, prevLangMode, isTargetTrainTerminus)
                        val curStatusText = resolveLcdStatusLabel(phase, activeLangMode, isTargetTrainTerminus)
                        LcdLangCrossfade(
                            previousState = prevStatusText,
                            currentState = curStatusText,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.BottomStart,
                            modifier = Modifier.fillMaxSize()
                        ) { statusText ->
                            val curLg = if (statusText == curStatusText) activeLangMode else prevLangMode
                            val isMultiLine = statusText.contains("\n")
                            val maxLineLen = if (isMultiLine) {
                                statusText.split('\n').maxOfOrNull { it.length } ?: statusText.length
                            } else {
                                statusText.length
                            }
                            val statusFontSize = when {
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 2 -> 14.5.sp
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 4 -> 13.sp
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA -> 10.5.sp
                                isMultiLine -> 10.sp
                                statusText.length >= 10 -> 10.5.sp
                                statusText.length >= 7 -> 9.5.sp
                                statusText.length == 5 -> 11.5.sp
                                statusText.length == 4 -> 13.5.sp
                                statusText.length == 3 -> 16.sp
                                else -> 17.5.sp
                            }
                            val statusLineHeight = when {
                                isMultiLine && curLg == TrainLcdLangMode.KANJI && maxLineLen <= 2 -> 16.5.sp
                                isMultiLine && curLg == TrainLcdLangMode.KANJI -> 15.sp
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA -> 12.5.sp
                                else -> 12.sp
                            }
                            val statusScaleX = when {
                                isMultiLine && curLg == TrainLcdLangMode.HIRAGANA && maxLineLen >= 5 -> 0.90f
                                isMultiLine && curLg == TrainLcdLangMode.ENGLISH && maxLineLen >= 10 -> 0.88f
                                !isMultiLine && statusText.length >= 7 -> 0.86f
                                !isMultiLine && statusText.length == 5 -> 0.94f
                                else -> 1f
                            }
                            Text(
                                text = statusText,
                                color = JR315_INK_DARK,
                                fontSize = statusFontSize,
                                lineHeight = statusLineHeight,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = if (curLg == TrainLcdLangMode.ENGLISH) lcdFonts.latin else lcdFonts.jp,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(scaleX = statusScaleX)
                                )
                            )
                        }
                    }

                    Spacer(Modifier.width(4.dp))

                    // 中央: 特大駅名（埼京線と完全に同一の LcdStationCylinderRoll を使用）
                    BoxWithConstraints(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        val availWidthDp = (maxWidth.value - 6f).coerceAtLeast(112f)
                        val stationTextColor = if (targetStop.isAlightStation) LCD_ALIGHT_RED else JR315_INK_DARK

                        LcdStationCylinderRoll(
                            previousState = prevLangMode,
                            currentState = activeLangMode,
                            progressProvider = syncedLangProgressProvider,
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize()
                        ) { curLang ->
                            if (phase == TrainLcdPhase.BEFORE_DEPARTURE) {
                                when (curLang) {
                                    TrainLcdLangMode.KANJI -> {
                                        val (mainSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = headsignKanji,
                                            isFullWidth = true,
                                            availWidthDp = availWidthDp - 24f,
                                            maxSp = 42f
                                        )
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            Text(
                                                text = headsignKanji,
                                                color = JR315_INK_DARK,
                                                fontSize = mainSp.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = spacingSp.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                            Spacer(Modifier.width(3.dp))
                                            Text(
                                                text = headsignSuffixKanji,
                                                color = JR315_INK_DARK,
                                                fontSize = (mainSp * 0.56f).coerceIn(14f, 21f).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(bottom = 2.dp),
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                            )
                                        }
                                    }
                                    TrainLcdLangMode.ENGLISH -> {
                                        val (engSp, scaleX, _) = computeFittedMainHeaderStyle(
                                            text = headsignRomaji,
                                            isFullWidth = false,
                                            availWidthDp = availWidthDp,
                                            maxSp = 38f
                                        )
                                        Text(
                                            text = headsignRomaji,
                                            color = JR315_INK_DARK,
                                            fontSize = engSp.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.HIRAGANA -> {
                                        val (hiraSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = headsignHiragana,
                                            isFullWidth = true,
                                            isHiragana = true,
                                            availWidthDp = availWidthDp - 30f,
                                            maxSp = 37f
                                        )
                                        Row(verticalAlignment = Alignment.Bottom) {
                                            Text(
                                                text = headsignHiragana,
                                                color = JR315_INK_DARK,
                                                fontSize = hiraSp.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = spacingSp.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                            Spacer(Modifier.width(2.dp))
                                            Text(
                                                text = headsignSuffixHira,
                                                color = JR315_INK_DARK,
                                                fontSize = (hiraSp * 0.56f).coerceIn(13f, 18f).sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(bottom = 2.dp),
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                                )
                                            )
                                        }
                                    }
                                }
                            } else {
                                when (curLang) {
                                    TrainLcdLangMode.KANJI -> {
                                        val stKanji = targetStop.kanji
                                        val (mainSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = stKanji,
                                            isFullWidth = true,
                                            availWidthDp = availWidthDp,
                                            maxSp = 43f
                                        )
                                        // 資料3「由 比」のように2文字駅はゆったり広めに文字間をとる
                                        val jr315Spacing = if (stKanji.length == 2 && scaleX == 1f) (spacingSp + 5f) else spacingSp
                                        Text(
                                            text = stKanji,
                                            color = stationTextColor,
                                            fontSize = mainSp.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = jr315Spacing.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.ENGLISH -> {
                                        val stRomaji = targetStop.romaji
                                        val (engSp, scaleX, _) = computeFittedMainHeaderStyle(
                                            text = stRomaji,
                                            isFullWidth = false,
                                            availWidthDp = availWidthDp,
                                            maxSp = 38f
                                        )
                                        Text(
                                            text = stRomaji,
                                            color = stationTextColor,
                                            fontSize = engSp.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                    TrainLcdLangMode.HIRAGANA -> {
                                        val stHira = targetStop.hiragana
                                        val (hiraSp, scaleX, spacingSp) = computeFittedMainHeaderStyle(
                                            text = stHira,
                                            isFullWidth = true,
                                            isHiragana = true,
                                            availWidthDp = availWidthDp,
                                            maxSp = 38f
                                        )
                                        val jr315Spacing = if (stHira.length == 2 && scaleX == 1f) (spacingSp + 6f) else spacingSp
                                        Text(
                                            text = stHira,
                                            color = stationTextColor,
                                            fontSize = hiraSp.sp,
                                            fontWeight = FontWeight.Black,
                                            letterSpacing = jr315Spacing.sp,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(
                                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                textGeometricTransform = TextGeometricTransform(scaleX = scaleX)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.width(6.dp))

                    // 右側: JR東海2色駅ナンバリング正方形バッジ（CA / 08, CA / 09, CA / 12 — 資料1〜3準拠）
                    if (headerBadgePrefix.isNotBlank() && headerStationDigits.isNotBlank()) {
                        JrCentral315StationNumberBadge(
                            linePrefix = headerBadgePrefix,
                            stationDigits = headerStationDigits,
                            lineColor = headerBadgeColor
                        )
                    } else {
                        Spacer(Modifier.width(40.dp))
                    }
                }
            }

            // 右上: 号車番号バッジ（日本語: 黒角丸正方形「3」の下に「号車」 / 英語: 左に「Car No.」＋黒角丸正方形「3」）
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 4.dp, end = 6.dp)
                    .width(72.dp)
                    .height(38.dp),
                contentAlignment = Alignment.TopEnd
            ) {
                LcdLangCrossfade(
                    previousState = prevTopEnglish,
                    currentState = curTopEnglish,
                    progressProvider = syncedLangProgressProvider,
                    contentAlignment = Alignment.TopEnd,
                    modifier = Modifier.fillMaxSize()
                ) { isEn ->
                    val carSquareBox: @Composable () -> Unit = {
                        Box(
                            modifier = Modifier
                                .size(width = 25.dp, height = 24.dp)
                                .clip(RoundedCornerShape(3.5.dp))
                                .background(
                                    Brush.verticalGradient(
                                        0.0f to Color(0xFF47505C),
                                        0.48f to Color(0xFF232933),
                                        1.0f to Color(0xFF0E1218)
                                    )
                                )
                                .border(0.8.dp, Color(0xFF64748B), RoundedCornerShape(3.5.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$displayCarNo",
                                color = Color.White,
                                fontSize = 16.5.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                    if (isEn) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Text(
                                text = "Car No.",
                                color = JR315_INK_DARK,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                            carSquareBox()
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(1.5.dp)
                        ) {
                            carSquareBox()
                            Text(
                                text = "号車",
                                color = JR315_INK_DARK,
                                fontSize = 8.5.sp,
                                lineHeight = 8.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }
            }
        }

        // 3. ヘッダーと下段を分けるJR東海ラインカラー区切り帯（資料1〜3準拠）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.8.dp)
                .background(lineColor)
        )
    }
}

/**
 * JR東海 315系風 下段ビュー1: 8駅拡大路線図（資料1・3準拠）
 * - 左→右進行のラインカラー矢印バー、通過済グレー帯、白四角停車枠、赤/青白縁シェブロン現在地
 * - 各駅直上のミニ2色ナンバリング枠 [CA/12] 〜 [CA/19] ＋ 縦書き漢字 ⇔ 斜め英語（埼京線同一クロスフェード）
 * - 乗換駅直下のコンパクト乗換表示（例: 静岡直下の「新幹線」、富士直下の「[CC] 身延線 / Minobu Line」）
 */
@Composable
private fun TrainLcdJr315SingleRowProgressView(
    lcdState: TrainLcdResolvedState,
    lineColor: Color,
    linePrefix: String,
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    langProgressProvider: () -> Float
) {
    val rawStartIdx = lcdState.prevStopIndex.coerceIn(0, (lcdState.allStops.size - 1).coerceAtLeast(0))
    val spanToTarget = (lcdState.targetStopIndex - rawStartIdx).coerceAtLeast(1)

    val rawTrainOffsetInSpan: Float = when (lcdState.phase) {
        TrainLcdPhase.BEFORE_DEPARTURE, TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
        TrainLcdPhase.ARRIVING_AT -> (spanToTarget - 0.28f).coerceAtLeast(0.68f)
        TrainLcdPhase.NEXT_STATION -> {
            val baseFrac = lcdState.segmentProgress.coerceIn(0.22f, 0.78f)
            (spanToTarget * baseFrac).coerceIn(0.42f, (spanToTarget - 0.30f).coerceAtLeast(0.48f))
        }
    }

    val startIdx = when {
        lcdState.phase == TrainLcdPhase.BEFORE_DEPARTURE || lcdState.phase == TrainLcdPhase.STOPPING_AT || lcdState.phase == TrainLcdPhase.STATION_TRANSFER -> rawStartIdx
        spanToTarget > 7 -> {
            val followShift = (rawTrainOffsetInSpan - 1.2f).roundToInt().coerceIn(0, spanToTarget - 2)
            (rawStartIdx + followShift).coerceIn(0, (lcdState.allStops.size - 2).coerceAtLeast(0))
        }
        spanToTarget >= 4 && rawTrainOffsetInSpan >= 2.15f -> {
            val passSlide = (rawTrainOffsetInSpan - 1.35f).toInt().coerceIn(0, spanToTarget - 2)
            (rawStartIdx + passSlide).coerceIn(0, (lcdState.allStops.size - 2).coerceAtLeast(0))
        }
        else -> rawStartIdx
    }

    val windowStops = lcdState.allStops.drop(startIdx).take(8)
    val windowShift = (startIdx - rawStartIdx).coerceAtLeast(0)
    val targetSlotFromLeft = (lcdState.targetStopIndex - startIdx).coerceIn(1, 7)

    val currentTrainSlotPos: Float = when (lcdState.phase) {
        TrainLcdPhase.BEFORE_DEPARTURE, TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
        TrainLcdPhase.ARRIVING_AT -> (targetSlotFromLeft - 0.28f).coerceAtLeast(0.68f)
        TrainLcdPhase.NEXT_STATION -> {
            (rawTrainOffsetInSpan - windowShift.toFloat()).coerceIn(0.42f, (targetSlotFromLeft - 0.28f).coerceAtLeast(0.46f))
        }
    }

    val lcdFonts = LocalLcdFonts.current
    val (jpStationAlpha, enStationAlpha) = computeSyncedJpEnAlphas(
        prevIsEnglish = prevIsEnglish,
        curIsEnglish = curIsEnglish,
        progress = langProgressProvider()
    )

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(
                Brush.verticalGradient(
                    0.0f to JR315_LCD_BG_TOP,
                    0.55f to JR315_LCD_BG_MID,
                    1.0f to JR315_LCD_BG_BOTTOM
                )
            )
            .padding(top = 8.dp, bottom = 6.dp)
    ) {
        // 1. 駅名（縦書き漢字 ⇔ 斜め英語）＋ バー直上のミニ2色ナンバリング枠
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .padding(start = 10.dp, end = 28.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                for (slotIdx in 0 until 8) {
                    val stop = windowStops.getOrNull(slotIdx)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        if (stop != null) {
                            val isAlreadyPassed = (lcdState.phase == TrainLcdPhase.NEXT_STATION || lcdState.phase == TrainLcdPhase.ARRIVING_AT) &&
                                (slotIdx == 0 || slotIdx.toFloat() < currentTrainSlotPos)
                            val isDimmed = stop.isPassStation || isAlreadyPassed
                            val isAlightHighlight = stop.isAlightStation && !stop.isPassStation && !isAlreadyPassed
                            val textColor = when {
                                stop.isPassStation -> Color(0xFF93A0AE)
                                isAlreadyPassed -> JR315_INK_DIM
                                isAlightHighlight -> LCD_ALIGHT_RED
                                else -> JR315_INK_DARK
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Bottom,
                                modifier = Modifier.fillMaxHeight()
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    // 日本語縦書きレイヤー（資料3「由比〜用宗」準拠）
                                    if (jpStationAlpha > 0.005f) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .graphicsLayer { alpha = jpStationAlpha },
                                            contentAlignment = Alignment.BottomCenter
                                        ) {
                                            VerticalJapaneseStationName(
                                                name = stop.kanji,
                                                color = textColor,
                                                isHighlighted = isAlightHighlight,
                                                isDimmed = isDimmed,
                                                lineColor = lineColor,
                                                modifier = Modifier.padding(bottom = 3.dp)
                                            )
                                        }
                                    }

                                    // 英語斜め表記レイヤー（資料1「Fuji〜Kusanagi」準拠）
                                    run {
                                        val isRightEdgeSlot = slotIdx >= 6
                                        val formattedRomaji = remember(stop.romaji, isRightEdgeSlot) {
                                            when {
                                                stop.romaji.contains("-") && (stop.romaji.length >= 11 || (isRightEdgeSlot && stop.romaji.length >= 8)) ->
                                                    stop.romaji.replaceFirst("-", "-\n")
                                                stop.romaji.contains(" ") && stop.romaji.length >= 10 ->
                                                    stop.romaji.replaceFirst(" ", "\n")
                                                else -> stop.romaji
                                            }
                                        }
                                        val maxLineLen = remember(formattedRomaji) {
                                            formattedRomaji.split("\n").maxOfOrNull { it.length } ?: formattedRomaji.length
                                        }
                                        val diagSp = when {
                                            isRightEdgeSlot && maxLineLen >= 10 -> 9.2.sp
                                            maxLineLen >= 13 -> 9.5.sp
                                            maxLineLen >= 10 -> 10.5.sp
                                            else -> 11.5.sp
                                        }
                                        val diagScaleX = when {
                                            maxLineLen >= 12 -> 0.86f
                                            maxLineLen >= 9 -> 0.92f
                                            else -> 1f
                                        }
                                        val rotAngle = if (slotIdx == 7) -68f else -60f
                                        val xOff = if (slotIdx == 7) (-2).dp else 2.dp

                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(bottom = 3.dp),
                                            contentAlignment = Alignment.BottomCenter
                                        ) {
                                            Text(
                                                text = formattedRomaji,
                                                color = textColor.copy(alpha = textColor.alpha * enStationAlpha),
                                                fontSize = diagSp,
                                                lineHeight = (diagSp.value + 0.5f).sp,
                                                fontWeight = if (isDimmed) FontWeight.Bold else FontWeight.Black,
                                                fontFamily = lcdFonts.latin,
                                                maxLines = 2,
                                                softWrap = false,
                                                modifier = Modifier
                                                    .wrapContentWidth(unbounded = true, align = Alignment.Start)
                                                    .offset(x = xOff, y = (-3).dp)
                                                    .graphicsLayer {
                                                        transformOrigin = TransformOrigin(0f, 0.85f)
                                                        rotationZ = rotAngle
                                                    },
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(scaleX = diagScaleX)
                                                )
                                            )
                                        }
                                    }
                                }

                                // ミニJR東海2色ナンバリング枠（例: [CA / 12]）
                                if (stop.stationNumberCode.isNotBlank() && stop.stationNumberDigits.isNotBlank()) {
                                    val stopPrefix = stop.stationNumberCode.substringBefore("-", linePrefix)
                                    val stopColor = resolvePrefixOverrideBadgeColor(stopPrefix, lineColor)
                                    JrCentral315MiniStationBadge(
                                        linePrefix = stopPrefix,
                                        stationDigits = stop.stationNumberDigits,
                                        lineColor = stopColor,
                                        isDimmed = isDimmed,
                                        isAlightHighlight = isAlightHighlight
                                    )
                                } else {
                                    Spacer(Modifier.height(4.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(Modifier.height(3.dp))

        // 2. JR東海315系 左→右 ラインカラー進行バー（通過済グレー帯 ＋ 所要分数入り白四角停車枠 ＋ 赤/青白縁シェブロン ＋ 右先端「分/min」）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(27.dp)
                .padding(end = 4.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val arrowTipW = 24.dp.toPx()
                val contentStart = 10.dp.toPx()
                val contentEnd = w - 24.dp.toPx()
                val slotW = (contentEnd - contentStart) / 8f
                val slot0CenterX = contentStart + slotW * 0.5f

                val barPath = Path().apply {
                    moveTo(0f, 0f)
                    lineTo(w - arrowTipW, 0f)
                    lineTo(w, h / 2f)
                    lineTo(w - arrowTipW, h)
                    lineTo(0f, h)
                    close()
                }

                val barBrush = Brush.verticalGradient(
                    0.0f to lightenColor(lineColor, 0.10f),
                    0.45f to lineColor,
                    1.0f to darkenColor(lineColor, 0.16f)
                )
                drawPath(barPath, brush = barBrush)

                // 現在位置より左側（通過済・後方区間）をメタリックグレーで塗りつぶし（資料3「由比」左側のグレー帯準拠）
                val splitX = (slot0CenterX + slotW * currentTrainSlotPos).coerceIn(0f, w - arrowTipW)
                if (splitX > 0f) {
                    val grayBrush = Brush.verticalGradient(
                        0.0f to Color(0xFFA8B2BD),
                        0.45f to Color(0xFF848F9C),
                        1.0f to Color(0xFF636D79)
                    )
                    drawRect(
                        brush = grayBrush,
                        topLeft = Offset(0f, 0f),
                        size = Size(splitX, h)
                    )
                }

                drawPath(
                    barPath,
                    color = darkenColor(lineColor, 0.35f).copy(alpha = 0.65f),
                    style = Stroke(width = 0.8.dp.toPx())
                )
            }

            // 右先端の「分 / min」ラベル（埼京線と同一の同時等速クロスフェード）
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .width(26.dp)
                    .fillMaxHeight()
                    .padding(end = 5.dp),
                contentAlignment = Alignment.Center
            ) {
                LcdLangCrossfade(
                    previousState = prevIsEnglish,
                    currentState = curIsEnglish,
                    progressProvider = langProgressProvider,
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.fillMaxSize()
                ) { isEn ->
                    Text(
                        text = if (isEn) "min" else "分",
                        color = Color.White,
                        fontSize = if (isEn) 9.sp else 10.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }

            // 停車駅の所要分数入り白四角枠（通過駅は小ドット）
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(start = 10.dp, end = 24.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    for (slotIdx in 0 until 8) {
                        val stop = windowStops.getOrNull(slotIdx)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            contentAlignment = Alignment.Center
                        ) {
                            if (stop != null) {
                                val isCurrentStoppedSlot = slotIdx == 0 && (
                                    lcdState.phase == TrainLcdPhase.STOPPING_AT ||
                                        lcdState.phase == TrainLcdPhase.BEFORE_DEPARTURE ||
                                        lcdState.phase == TrainLcdPhase.STATION_TRANSFER
                                    )
                                val isAhead = slotIdx.toFloat() >= currentTrainSlotPos && !isCurrentStoppedSlot
                                if (isAhead) {
                                    if (stop.isPassStation) {
                                        Box(
                                            modifier = Modifier
                                                .size(4.5.dp)
                                                .background(Color.White.copy(alpha = 0.55f), CircleShape)
                                        )
                                    } else {
                                        val sqShape = RoundedCornerShape(2.dp)
                                        val minText = "${stop.minutesFromNow}"
                                        Box(
                                            modifier = Modifier
                                                .width(26.dp)
                                                .height(19.dp)
                                                .clip(sqShape)
                                                .background(
                                                    Brush.verticalGradient(
                                                        0.0f to Color(0xFFF8FAFC),
                                                        0.55f to Color(0xFFE6EDF4),
                                                        1.0f to Color(0xFFD0DAE5)
                                                    )
                                                )
                                                .border(
                                                    width = if (stop.isAlightStation) 1.5.dp else 0.7.dp,
                                                    color = if (stop.isAlightStation) LCD_ALIGHT_RED else Color(0xFF64748B).copy(alpha = 0.45f),
                                                    shape = sqShape
                                                ),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = minText,
                                                color = if (stop.isAlightStation) LCD_ALIGHT_RED else JR315_INK_DARK,
                                                fontSize = if (minText.length >= 3) 10.5.sp else 13.sp,
                                                fontWeight = FontWeight.Black,
                                                fontFamily = lcdFonts.latin,
                                                maxLines = 1,
                                                softWrap = false,
                                                style = LocalTextStyle.current.copy(
                                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                                    textGeometricTransform = TextGeometricTransform(
                                                        scaleX = if (minText.length >= 3) 0.84f else 1f
                                                    )
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // 現在地シェブロン（停車中・到着直前: 赤白縁 `>` [資料3準拠] / 駅間走行中: 青白縁 `>` [資料1・2準拠]）
                Jr315BarChevronOverlay(
                    currentSlotPos = currentTrainSlotPos,
                    totalSlots = 8,
                    isStoppedOrArriving = lcdState.phase == TrainLcdPhase.STOPPING_AT ||
                        lcdState.phase == TrainLcdPhase.BEFORE_DEPARTURE ||
                        lcdState.phase == TrainLcdPhase.ARRIVING_AT,
                    batterySaverMode = NavigationState.batterySaverMode,
                    modifier = Modifier.fillMaxSize()
                )
            }
        }

        // 3. バー直下のコンパクト乗換路線表示（資料3: 静岡直下の「新幹線」 / 資料1: Fuji直下の「[CC] Minobu Line」 / 松田「[OH] 小田急線」等）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .padding(start = 10.dp, end = 28.dp),
            contentAlignment = Alignment.TopCenter
        ) {
            val slotPrimaryTransfers = remember(windowStops) {
                (0 until 8).map { idx ->
                    val list = windowStops.getOrNull(idx)?.transferLines.orEmpty()
                    list.firstOrNull { it.nameJp.contains("新幹線") }
                        ?: list.firstOrNull { it.prefix.isNotBlank() }
                        ?: list.firstOrNull()
                }
            }
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                var lastRenderedTransferSlot = -2
                for (slotIdx in 0 until 8) {
                    val primaryTransfer = slotPrimaryTransfers[slotIdx]
                    val nextIsShinkansen = slotIdx < 7 && slotPrimaryTransfers[slotIdx + 1]?.nameJp?.contains("新幹線") == true
                    val isThisShinkansen = primaryTransfer?.nameJp?.contains("新幹線") == true
                    val canRenderHere = primaryTransfer != null &&
                        (slotIdx - lastRenderedTransferSlot >= 2) &&
                        !(nextIsShinkansen && !isThisShinkansen)
                    if (canRenderHere) lastRenderedTransferSlot = slotIdx

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(top = 3.dp),
                        contentAlignment = when (slotIdx) {
                            0 -> Alignment.TopStart
                            7 -> Alignment.TopEnd
                            else -> Alignment.TopCenter
                        }
                    ) {
                        if (canRenderHere) {
                            val transferBadge = primaryTransfer!!
                            val isShinkansen = transferBadge.nameJp.contains("新幹線")
                            Row(
                                modifier = Modifier.wrapContentWidth(
                                    unbounded = true,
                                    align = when (slotIdx) {
                                        0 -> Alignment.Start
                                        7 -> Alignment.End
                                        else -> Alignment.CenterHorizontally
                                    }
                                ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                            ) {
                                if (isShinkansen) {
                                    // 資料3の「静岡」直下にある青い新幹線ピクトグラム枠
                                    Box(
                                        modifier = Modifier
                                            .size(11.dp)
                                            .clip(RoundedCornerShape(2.dp))
                                            .background(Color(0xFF0072BC)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Canvas(modifier = Modifier.size(7.dp)) {
                                            val p = Path().apply {
                                                moveTo(size.width * 0.15f, size.height * 0.78f)
                                                lineTo(size.width * 0.30f, size.height * 0.25f)
                                                lineTo(size.width * 0.70f, size.height * 0.25f)
                                                lineTo(size.width * 0.85f, size.height * 0.78f)
                                                close()
                                            }
                                            drawPath(p, color = Color.White)
                                        }
                                    }
                                } else if (transferBadge.prefix.isNotBlank()) {
                                    // 資料1の「Fuji」直下にある小型路線記号枠（[CC] / [OH] 等）
                                    Box(
                                        modifier = Modifier
                                            .height(11.dp)
                                            .widthIn(min = 12.dp)
                                            .clip(RoundedCornerShape(1.5.dp))
                                            .background(transferBadge.color)
                                            .padding(horizontal = 2.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = transferBadge.prefix,
                                            color = Color.White,
                                            fontSize = 6.5.sp,
                                            lineHeight = 6.5.sp,
                                            fontWeight = FontWeight.Black,
                                            fontFamily = lcdFonts.latin,
                                            maxLines = 1,
                                            softWrap = false,
                                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                        )
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(RoundedCornerShape(1.5.dp))
                                            .background(transferBadge.color)
                                    )
                                }

                                LcdLangCrossfade(
                                    previousState = prevIsEnglish,
                                    currentState = curIsEnglish,
                                    progressProvider = langProgressProvider,
                                    contentAlignment = Alignment.CenterStart
                                ) { isEn ->
                                    val label = formatJr315CompactTransferLabel(transferBadge, isEn)
                                    Text(
                                        text = label,
                                        color = JR315_INK_DARK,
                                        fontSize = 8.5.sp,
                                        lineHeight = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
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

/**
 * JR東海315系 8駅路線図バー直下のコンパクト乗換ラベルを整形する。
 */
internal fun formatJr315CompactTransferLabel(
    badge: TrainTransferBadgeInfo,
    isEnglish: Boolean
): String {
    val jp = badge.nameJp
    return when {
        jp.contains("新幹線") -> if (isEnglish) "Shinkansen" else "新幹線"
        jp.contains("小田急小田原") -> if (isEnglish) "Odakyū Line" else "小田急線"
        jp.contains("静岡鉄道") -> if (isEnglish) "Shizuoka Rwy" else "静岡鉄道"
        jp.contains("駿豆線") -> if (isEnglish) "Sunzu Line" else "駿豆線"
        jp.contains("天竜浜名湖") -> if (isEnglish) "Tenhama Line" else "天浜線"
        jp.contains("大井川鐵道") -> if (isEnglish) "Ōigawa Rwy" else "大井川鐵道"
        jp.contains("遠州鉄道") -> if (isEnglish) "Enshū Rwy" else "遠州鉄道"
        jp.contains("御殿場線") -> if (isEnglish) "Gotemba Line" else "御殿場線"
        jp.contains("身延線") -> if (isEnglish) "Minobu Line" else "身延線"
        else -> if (isEnglish) badge.nameEn.substringBefore(" (") else jp.substringBefore("（")
    }
}

/**
 * JR東海315系 8駅路線図バー上の現在地シェブロン `>`（白縁付き赤/青シェブロン）。
 */
@Composable
private fun Jr315BarChevronOverlay(
    currentSlotPos: Float,
    totalSlots: Int,
    isStoppedOrArriving: Boolean,
    batterySaverMode: Boolean,
    modifier: Modifier = Modifier
) {
    val pulseAlpha = if (batterySaverMode) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "jr315ChevronPulse")
        transition.animateFloat(
            initialValue = 0.84f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "jr315ChevronAlpha"
        ).value
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val slotW = w / totalSlots.toFloat().coerceAtLeast(1f)
        val cx = (slotW * (currentSlotPos + 0.5f)).coerceIn(slotW * 0.35f, w - slotW * 0.35f)
        val chevW = 14.dp.toPx()
        val chevHalfH = h * 0.44f
        val cy = h * 0.5f
        val leftX = cx - chevW * 0.42f
        val tipX = cx + chevW * 0.52f
        val innerX = cx + chevW * 0.04f

        val chevronPath = Path().apply {
            moveTo(leftX, cy - chevHalfH)
            lineTo(innerX, cy - chevHalfH)
            lineTo(tipX, cy)
            lineTo(innerX, cy + chevHalfH)
            lineTo(leftX, cy + chevHalfH)
            lineTo(cx - chevW * 0.02f, cy)
            close()
        }

        val fillColor = if (isStoppedOrArriving) Color(0xFFD81E24) else Color(0xFF1D6FE2)
        // 白縁アウトライン（資料1・3のクッキリした白枠付きシェブロン）
        drawPath(
            path = chevronPath,
            color = Color.White,
            style = Stroke(width = 2.6.dp.toPx(), join = StrokeJoin.Miter)
        )
        drawPath(
            path = chevronPath,
            color = fillColor.copy(alpha = pulseAlpha)
        )
    }
}

/**
 * JR東海 315系風 下段ビュー2: 全区間俯瞰路線バー（資料2「富士 CA-08 〜 菊川 CA-26 〜 浜松 CA-34」準拠＋所要分数表示）
 * - 縦書き小型漢字駅名 ＋ 横書き駅番号（CA-08）
 * - 細身のラインカラー路線バー ＋ 白丸停車ドット ＋ 省略波線「〜」 ＋ 青色現在地シェブロン
 * - バー直下に各停車駅の所要分数（分 / min）をコンパクト表示
 */
@Composable
private fun TrainLcdJr315CorridorOverviewView(
    lcdState: TrainLcdResolvedState,
    lineColor: Color,
    prevIsEnglish: Boolean,
    curIsEnglish: Boolean,
    langProgressProvider: () -> Float
) {
    val startIdx = lcdState.prevStopIndex.coerceIn(0, (lcdState.allStops.size - 1).coerceAtLeast(0))
    val layout = remember(lcdState.allStops, startIdx) {
        buildJr315CorridorOverviewLayout(
            allStops = lcdState.allStops,
            startIdx = startIdx,
            maxDirectStops = 15
        )
    }
    val lcdFonts = LocalLcdFonts.current
    val spanToTarget = (lcdState.targetStopIndex - startIdx).coerceAtLeast(1)
    val trainSlotPos: Float = when (lcdState.phase) {
        TrainLcdPhase.BEFORE_DEPARTURE, TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 0f
        TrainLcdPhase.ARRIVING_AT -> (spanToTarget - 0.30f).coerceAtLeast(0.62f)
        TrainLcdPhase.NEXT_STATION -> (spanToTarget * lcdState.segmentProgress.coerceIn(0.25f, 0.75f))
            .coerceIn(0.45f, (spanToTarget - 0.25f).coerceAtLeast(0.50f))
    }.coerceAtMost((layout.directStops.size - 1).coerceAtLeast(0).toFloat())

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(192.dp)
            .background(
                Brush.verticalGradient(
                    0.0f to JR315_LCD_BG_TOP,
                    0.55f to JR315_LCD_BG_MID,
                    1.0f to JR315_LCD_BG_BOTTOM
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            // 1. 縦書き漢字駅名 ＋ CA-08 コード列
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                layout.directStops.forEachIndexed { idx, stop ->
                    val isAlreadyPassed = (lcdState.phase == TrainLcdPhase.NEXT_STATION || lcdState.phase == TrainLcdPhase.ARRIVING_AT) &&
                        (idx == 0 || idx.toFloat() < trainSlotPos)
                    val isDimmed = stop.isPassStation || isAlreadyPassed
                    val isAlightHighlight = stop.isAlightStation && !stop.isPassStation && !isAlreadyPassed
                    val textColor = when {
                        stop.isPassStation -> Color(0xFF93A0AE)
                        isAlreadyPassed -> JR315_INK_DIM
                        isAlightHighlight -> LCD_ALIGHT_RED
                        else -> JR315_INK_DARK
                    }
                    Jr315CorridorStopLabelCell(
                        stop = stop,
                        textColor = textColor,
                        isDimmed = isDimmed,
                        latinFont = lcdFonts.latin,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                    )
                }

                if (layout.hasWaveBreak && layout.terminusStop != null) {
                    Spacer(Modifier.width(10.dp))
                    val term = layout.terminusStop
                    val termColor = if (term.isAlightStation) LCD_ALIGHT_RED else JR315_INK_DARK
                    Jr315CorridorStopLabelCell(
                        stop = term,
                        textColor = termColor,
                        isDimmed = false,
                        latinFont = lcdFonts.latin,
                        modifier = Modifier
                            .width(26.dp)
                            .fillMaxHeight()
                    )
                }
            }

            Spacer(Modifier.height(3.dp))

            // 2. 細身ラインカラー路線バー（左右グレー端 ＋ 白丸停車ドット ＋ 波線「〜」 ＋ 青シェブロン）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(14.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val sidePad = 10.dp.toPx()
                    val waveGapPx = if (layout.hasWaveBreak && layout.terminusStop != null) 10.dp.toPx() else 0f
                    val termWidthPx = if (layout.hasWaveBreak && layout.terminusStop != null) 26.dp.toPx() else 0f
                    val directAreaW = (w - sidePad * 2f - waveGapPx - termWidthPx).coerceAtLeast(40f)
                    val directCount = layout.directStops.size.coerceAtLeast(1)
                    val slotW = directAreaW / directCount.toFloat()
                    val splitX = (sidePad + slotW * (trainSlotPos + 0.5f)).coerceIn(sidePad, w - sidePad)

                    // ベース（左右端の薄いグレー延長トラック — 資料2準拠）
                    val grayTrackBrush = Brush.verticalGradient(
                        0.0f to Color(0xFF9EA9B6),
                        0.5f to Color(0xFF7B8794),
                        1.0f to Color(0xFF5D6774)
                    )
                    drawRect(
                        brush = grayTrackBrush,
                        topLeft = Offset(0f, 0f),
                        size = Size(w, h)
                    )

                    // 進行先ラインカラー帯（現在地から終点右端の丸先端まで）
                    val orangeEndX = if (layout.hasWaveBreak && layout.terminusStop != null) {
                        w - sidePad + 2.dp.toPx()
                    } else {
                        sidePad + directAreaW + 2.dp.toPx()
                    }
                    val lineBrush = Brush.verticalGradient(
                        0.0f to lightenColor(lineColor, 0.12f),
                        0.5f to lineColor,
                        1.0f to darkenColor(lineColor, 0.16f)
                    )
                    val orangePath = Path().apply {
                        val r = h / 2f
                        moveTo(splitX, 0f)
                        lineTo((orangeEndX - r).coerceAtLeast(splitX), 0f)
                        lineTo(orangeEndX, r)
                        lineTo((orangeEndX - r).coerceAtLeast(splitX), h)
                        lineTo(splitX, h)
                        close()
                    }
                    drawPath(orangePath, brush = lineBrush)

                    // 各停車駅の白丸ドット
                    layout.directStops.forEachIndexed { idx, stop ->
                        val cx = sidePad + slotW * (idx + 0.5f)
                        val isPassed = idx.toFloat() < trainSlotPos
                        val radius = when {
                            stop.isPassStation -> 1.8.dp.toPx()
                            else -> 3.3.dp.toPx()
                        }
                        val dotColor = when {
                            stop.isPassStation -> Color.White.copy(alpha = 0.45f)
                            isPassed -> Color(0xFFCBD5E1)
                            else -> Color(0xFFF1F5F9)
                        }
                        drawCircle(color = dotColor, radius = radius, center = Offset(cx, h / 2f))
                        if (stop.isAlightStation && !stop.isPassStation && !isPassed) {
                            drawCircle(
                                color = LCD_ALIGHT_RED,
                                radius = radius + 0.8.dp.toPx(),
                                center = Offset(cx, h / 2f),
                                style = Stroke(width = 1.2.dp.toPx())
                            )
                        }
                    }

                    // 終点駅の白丸ドット ＋ 波線省略カット「〜」（資料2: 菊川と浜松の間の波線）
                    if (layout.hasWaveBreak && layout.terminusStop != null) {
                        val termCx = sidePad + directAreaW + waveGapPx + termWidthPx * 0.5f
                        val termDotR = 3.4.dp.toPx()
                        drawCircle(color = Color(0xFFF1F5F9), radius = termDotR, center = Offset(termCx, h / 2f))
                        if (layout.terminusStop.isAlightStation) {
                            drawCircle(
                                color = LCD_ALIGHT_RED,
                                radius = termDotR + 0.8.dp.toPx(),
                                center = Offset(termCx, h / 2f),
                                style = Stroke(width = 1.2.dp.toPx())
                            )
                        }

                        val waveX = sidePad + directAreaW + waveGapPx * 0.5f
                        val wavePath = Path().apply {
                            moveTo(waveX - 1.2.dp.toPx(), -1.dp.toPx())
                            cubicTo(
                                waveX - 3.6.dp.toPx(), h * 0.30f,
                                waveX + 2.8.dp.toPx(), h * 0.70f,
                                waveX + 0.4.dp.toPx(), h + 1.dp.toPx()
                            )
                        }
                        drawPath(
                            path = wavePath,
                            color = JR315_LCD_BG_MID,
                            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    // 現在地青シェブロン `>`（資料2: 富士と富士川の間の青シェブロン）
                    val chevW = 8.5.dp.toPx()
                    val chevHalfH = h * 0.46f
                    val cy = h * 0.5f
                    val chevPath = Path().apply {
                        moveTo(splitX - chevW * 0.45f, cy - chevHalfH)
                        lineTo(splitX + chevW * 0.05f, cy - chevHalfH)
                        lineTo(splitX + chevW * 0.55f, cy)
                        lineTo(splitX + chevW * 0.05f, cy + chevHalfH)
                        lineTo(splitX - chevW * 0.45f, cy + chevHalfH)
                        lineTo(splitX, cy)
                        close()
                    }
                    drawPath(
                        path = chevPath,
                        color = Color.White,
                        style = Stroke(width = 1.2.dp.toPx(), join = StrokeJoin.Miter)
                    )
                    drawPath(path = chevPath, color = Color(0xFF1D6FE2))
                }
            }

            Spacer(Modifier.height(3.dp))

            // 3. バー直下の所要分数行（各停車駅の所要分数 ＋ 右端「分 / min」単位ラベル）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(16.dp)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                layout.directStops.forEachIndexed { idx, stop ->
                    val isUpcomingStop = !stop.isPassStation && stop.minutesFromNow > 0 && idx.toFloat() >= trainSlotPos
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (isUpcomingStop) {
                            val minStr = "${stop.minutesFromNow}"
                            Text(
                                text = minStr,
                                color = if (stop.isAlightStation) LCD_ALIGHT_RED else Color(0xFF1E293B),
                                fontSize = if (minStr.length >= 3) 7.sp else 8.sp,
                                lineHeight = 8.5.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(
                                        scaleX = if (minStr.length >= 3) 0.80f else 0.92f
                                    )
                                )
                            )
                        } else if (idx == 0) {
                            LcdLangCrossfade(
                                previousState = prevIsEnglish,
                                currentState = curIsEnglish,
                                progressProvider = langProgressProvider,
                                contentAlignment = Alignment.Center,
                                modifier = Modifier.fillMaxSize()
                            ) { isEn ->
                                Text(
                                    text = if (isEn) "min" else "分",
                                    color = Color(0xFF475569),
                                    fontSize = 7.5.sp,
                                    lineHeight = 8.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontFamily = if (isEn) lcdFonts.latin else lcdFonts.jp,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        }
                    }
                }

                if (layout.hasWaveBreak && layout.terminusStop != null) {
                    Spacer(Modifier.width(10.dp))
                    val term = layout.terminusStop
                    Box(
                        modifier = Modifier
                            .width(26.dp)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        if (term.minutesFromNow > 0) {
                            val termMin = "${term.minutesFromNow}"
                            Text(
                                text = termMin,
                                color = if (term.isAlightStation) LCD_ALIGHT_RED else Color(0xFF1E293B),
                                fontSize = if (termMin.length >= 3) 7.5.sp else 8.5.sp,
                                lineHeight = 8.5.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = lcdFonts.latin,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(
                                        scaleX = if (termMin.length >= 3) 0.84f else 0.96f
                                    )
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Jr315CorridorStopLabelCell(
    stop: TrainLcdStopItem,
    textColor: Color,
    isDimmed: Boolean,
    latinFont: FontFamily,
    modifier: Modifier = Modifier
) {
    val clean = stop.kanji.removeSuffix("駅").trim()
    val chars = clean.toCharArray()
    val kanjiSp = when {
        chars.size >= 6 -> 7.2.sp
        chars.size == 5 -> 8.2.sp
        chars.size == 4 -> 9.0.sp
        else -> 10.2.sp
    }
    val kanjiLh = when {
        chars.size >= 6 -> 7.6.sp
        chars.size == 5 -> 8.6.sp
        chars.size == 4 -> 9.5.sp
        else -> 10.8.sp
    }
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom
        ) {
            if (chars.size == 2) {
                Text(
                    text = chars[0].toString(),
                    color = textColor,
                    fontSize = kanjiSp,
                    lineHeight = kanjiLh,
                    fontWeight = if (isDimmed) FontWeight.Medium else FontWeight.Bold,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    text = chars[1].toString(),
                    color = textColor,
                    fontSize = kanjiSp,
                    lineHeight = kanjiLh,
                    fontWeight = if (isDimmed) FontWeight.Medium else FontWeight.Bold,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            } else {
                for (ch in chars) {
                    val displayChar = if (ch == 'ー' || ch == '－' || ch == '-') "｜" else ch.toString()
                    Text(
                        text = displayChar,
                        color = textColor,
                        fontSize = kanjiSp,
                        lineHeight = kanjiLh,
                        fontWeight = if (isDimmed) FontWeight.Medium else FontWeight.Bold,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        if (stop.stationNumberCode.isNotBlank()) {
            Text(
                text = stop.stationNumberCode,
                color = textColor,
                fontSize = 6.5.sp,
                lineHeight = 7.sp,
                fontWeight = if (isDimmed) FontWeight.Bold else FontWeight.Black,
                fontFamily = latinFont,
                maxLines = 1,
                softWrap = false,
                style = LocalTextStyle.current.copy(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    textGeometricTransform = TextGeometricTransform(scaleX = 0.78f)
                )
            )
        } else {
            Spacer(Modifier.height(7.dp))
        }
    }
}

/**
 * 三菱電機セサミクロ準拠のJIS鉄道ピクトグラム（OS絵文字を使わずベクターCanvas描画）
 */
@Composable
private fun PlatformFacilityPictogram(
    kind: PlatformFacilityKind,
    tint: Color = Color.White,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeW = (minOf(w, h) * 0.13f).coerceAtLeast(1.1f)
        when (kind) {
            PlatformFacilityKind.ELEVATOR -> {
                // エレベーター：枠＋中央の人物シルエット＋右の上下▲▼矢印
                val boxLeft = w * 0.08f
                val boxTop = h * 0.12f
                val boxW = w * 0.56f
                val boxH = h * 0.76f
                drawRoundRect(
                    color = tint,
                    topLeft = Offset(boxLeft, boxTop),
                    size = Size(boxW, boxH),
                    cornerRadius = CornerRadius(1.2f, 1.2f),
                    style = Stroke(width = strokeW)
                )
                // 人物の頭
                val personCx = boxLeft + boxW * 0.5f
                drawCircle(
                    color = tint,
                    radius = boxW * 0.16f,
                    center = Offset(personCx, boxTop + boxH * 0.30f)
                )
                // 人物の体
                drawLine(
                    color = tint,
                    start = Offset(personCx, boxTop + boxH * 0.46f),
                    end = Offset(personCx, boxTop + boxH * 0.84f),
                    strokeWidth = (boxW * 0.28f).coerceAtLeast(1.6f),
                    cap = StrokeCap.Round
                )
                // 右側の上下三角（▲▼）
                val arrowCx = w * 0.84f
                val upPath = Path().apply {
                    moveTo(arrowCx, h * 0.18f)
                    lineTo(w * 0.96f, h * 0.42f)
                    lineTo(w * 0.72f, h * 0.42f)
                    close()
                }
                val downPath = Path().apply {
                    moveTo(arrowCx, h * 0.82f)
                    lineTo(w * 0.96f, h * 0.58f)
                    lineTo(w * 0.72f, h * 0.58f)
                    close()
                }
                drawPath(upPath, color = tint)
                drawPath(downPath, color = tint)
            }
            PlatformFacilityKind.STAIRS_ONLY -> {
                // 階段：4段のステップシルエット
                val steps = Path().apply {
                    moveTo(w * 0.10f, h * 0.84f)
                    lineTo(w * 0.30f, h * 0.84f)
                    lineTo(w * 0.30f, h * 0.64f)
                    lineTo(w * 0.52f, h * 0.64f)
                    lineTo(w * 0.52f, h * 0.44f)
                    lineTo(w * 0.74f, h * 0.44f)
                    lineTo(w * 0.74f, h * 0.24f)
                    lineTo(w * 0.92f, h * 0.24f)
                }
                drawPath(
                    path = steps,
                    color = tint,
                    style = Stroke(width = strokeW * 1.15f, cap = StrokeCap.Square, join = StrokeJoin.Miter)
                )
            }
            PlatformFacilityKind.ESCALATOR_ONLY -> {
                // エスカレーター：斜め手すり＋ベルト＋乗車シルエット
                val belt = Path().apply {
                    moveTo(w * 0.08f, h * 0.78f)
                    lineTo(w * 0.26f, h * 0.78f)
                    lineTo(w * 0.72f, h * 0.28f)
                    lineTo(w * 0.92f, h * 0.28f)
                }
                drawPath(
                    path = belt,
                    color = tint,
                    style = Stroke(width = strokeW * 1.3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                // 手すり下側ライン
                drawLine(
                    color = tint.copy(alpha = 0.78f),
                    start = Offset(w * 0.24f, h * 0.86f),
                    end = Offset(w * 0.78f, h * 0.36f),
                    strokeWidth = strokeW * 0.8f,
                    cap = StrokeCap.Round
                )
                // 人物頭・胴
                drawCircle(color = tint, radius = h * 0.11f, center = Offset(w * 0.44f, h * 0.26f))
                drawLine(
                    color = tint,
                    start = Offset(w * 0.44f, h * 0.38f),
                    end = Offset(w * 0.44f, h * 0.56f),
                    strokeWidth = strokeW * 1.2f,
                    cap = StrokeCap.Round
                )
            }
            PlatformFacilityKind.STAIRS_ESCALATOR -> {
                // 階段＋エスカレーター併設：左にステップ、右に斜めベルト矢印
                val steps = Path().apply {
                    moveTo(w * 0.06f, h * 0.84f)
                    lineTo(w * 0.22f, h * 0.84f)
                    lineTo(w * 0.22f, h * 0.62f)
                    lineTo(w * 0.38f, h * 0.62f)
                    lineTo(w * 0.38f, h * 0.40f)
                    lineTo(w * 0.54f, h * 0.40f)
                }
                drawPath(
                    path = steps,
                    color = tint,
                    style = Stroke(width = strokeW * 1.05f, cap = StrokeCap.Square)
                )
                // 斜めエスカレーター上り矢印
                drawLine(
                    color = tint,
                    start = Offset(w * 0.56f, h * 0.82f),
                    end = Offset(w * 0.90f, h * 0.24f),
                    strokeWidth = strokeW * 1.2f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.72f, h * 0.24f),
                    end = Offset(w * 0.90f, h * 0.24f),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = tint,
                    start = Offset(w * 0.90f, h * 0.44f),
                    end = Offset(w * 0.90f, h * 0.24f),
                    strokeWidth = strokeW,
                    cap = StrokeCap.Round
                )
            }
        }
    }
}

/**
 * ビュー3: 「ただいま ○○」停車中・実際のホーム構造図（階段・エスカレーター・エレベーター・出口/乗換案内板）
 * ＆ 推奨号車（「エスカレーター・階段に近い号車」およびターミナル駅の「乗換しやすい号車」）強調表示
 */
@Composable
private fun TrainLcdPlatformCarView(
    currentStop: TrainLcdStopItem,
    trainLeg: RouteLeg,
    platformLayout: StationPlatformLayoutInfo,
    lineColor: Color,
    carCount: Int,
    langMode: TrainLcdLangMode,
    isTerminus: Boolean = false
) {
    val totalCars = carCount.coerceIn(4, 15)
    val isEnglish = langMode == TrainLcdLangMode.ENGLISH
    val isHiragana = langMode == TrainLcdLangMode.HIRAGANA

    // 表示開始時に右から左へ電車が滑り込むスライドインアニメーション（実車LCD準拠の俊敏＆滑らかな減速）
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(currentStop.kanji) {
        entered = false
        entered = true
    }
    val slideOffsetFraction by animateFloatAsState(
        targetValue = if (entered) 0f else 0.72f,
        animationSpec = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
        label = "trainSlideIn"
    )
    val isTrainStopped = slideOffsetFraction <= 0.06f

    // 強調号車のハイライト点滅（60〜120fpsのInfiniteTransitionを使わず750ms周期トグルで省電力化）
    var isHighlightBlinkBright by remember { mutableStateOf(true) }
    val blinkForeground = NavigationState.isAppForeground
    val blinkBatterySaver = NavigationState.batterySaverMode
    LaunchedEffect(isTrainStopped, blinkForeground, blinkBatterySaver) {
        if (!isTrainStopped || !blinkForeground || blinkBatterySaver) {
            isHighlightBlinkBright = true
            return@LaunchedEffect
        }
        while (true) {
            delay(750L)
            isHighlightBlinkBright = !isHighlightBlinkBright
        }
    }

    val transferCarSet = remember(platformLayout) { platformLayout.transferRecommendedCars.toSet() }
    val stairsCarSet = remember(platformLayout) { platformLayout.stairsEscalatorCars.toSet() }
    val elevatorCarSet = remember(platformLayout) { platformLayout.elevatorCars.toSet() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .height(188.dp)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFF6F8FB),
                        Color(0xFFFFFFFF),
                        Color(0xFFEDF1F6)
                    )
                )
            )
            .clipToBounds()
    ) {
        val panelWidthDp = maxWidth.value
        val arrowBoxWidthDp = 20f
        val carSpacingDp = if (totalCars >= 12) 1.0f else 1.5f

        // 画面横幅(panelWidthDp)に合わせて10両・12両・15両が必ず見切れずに収まり、
        // かつ推奨号車（階段・エスカレーター・乗換）が一回り大きく強調されるように各号車の幅を動的に算出
        val usableWidthForCars = (panelWidthDp - arrowBoxWidthDp - 16f - (totalCars - 1) * carSpacingDp).coerceAtLeast(180f)
        val emphCount = (1..totalCars).count { it in transferCarSet || it in stairsCarSet }
        val normalCount = totalCars - emphCount
        val baseUnitWidth = usableWidthForCars / (normalCount + emphCount * 1.24f)
        val normalCarW = baseUnitWidth.coerceIn(15.5f, 24.5f)
        val emphCarW = (baseUnitWidth * 1.24f).coerceIn(19.5f, 30.0f)

        val carWidthsDp = FloatArray(totalCars + 1)
        var totalCarsRowWidthDp = arrowBoxWidthDp
        for (c in 1..totalCars) {
            val isEmph = (c in transferCarSet || c in stairsCarSet)
            val wDp = if (isEmph) emphCarW else normalCarW
            carWidthsDp[c] = wDp
            totalCarsRowWidthDp += wDp + if (c > 1) carSpacingDp else 0f
        }
        val rowStartXDp = ((panelWidthDp - totalCarsRowWidthDp) / 2f).coerceAtLeast(4f)
        val carCenterXDp = FloatArray(totalCars + 1)
        var cursorXDp = rowStartXDp + arrowBoxWidthDp
        for (c in 1..totalCars) {
            val wDp = carWidthsDp[c]
            carCenterXDp[c] = cursorXDp + wDp / 2f
            cursorXDp += wDp + carSpacingDp
        }

        // 1. 3D台形ホーム＋実際の階段・エスカレーター・エレベーター構造図＋黄色点字ブロック＋線路をCanvas描画
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val platTopY = 35.dp.toPx()
            val platBottomY = 95.dp.toPx()

            val platLeftTopX = (rowStartXDp - 4f).coerceAtLeast(10f).dp.toPx()
            val platRightTopX = (rowStartXDp + totalCarsRowWidthDp + 4f).coerceAtMost(panelWidthDp - 10f).dp.toPx()
            val platLeftBottomX = (platLeftTopX - 10.dp.toPx()).coerceAtLeast(4.dp.toPx())
            val platRightBottomX = (platRightTopX + 10.dp.toPx()).coerceAtMost(w - 4.dp.toPx())

            val platPath = Path().apply {
                moveTo(platLeftTopX, platTopY)
                lineTo(platRightTopX, platTopY)
                lineTo(platRightBottomX, platBottomY)
                lineTo(platLeftBottomX, platBottomY)
                close()
            }

            // 立体グレーグラデーション（動画4準拠）
            drawPath(
                path = platPath,
                brush = Brush.horizontalGradient(
                    0.0f to Color(0xFFEDEFF3),
                    0.55f to Color(0xFFD5DAE2),
                    1.0f to Color(0xFFA2A9B4)
                )
            )
            // ホーム奥側の側壁ライン
            drawLine(
                color = Color(0xFF94A3B8),
                start = Offset(platLeftTopX, platTopY),
                end = Offset(platRightTopX, platTopY),
                strokeWidth = 1.5.dp.toPx()
            )

            // ホーム手前側の黄色い点字ブロック破線
            val tactileY = platBottomY - 6.dp.toPx()
            drawLine(
                color = Color(0xFFFACC15),
                start = Offset(platLeftBottomX + 6.dp.toPx(), tactileY),
                end = Offset(platRightBottomX - 6.dp.toPx(), tactileY),
                strokeWidth = 3.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx(), 4.5.dp.toPx()), 0f)
            )

            // ホーム上の実際の階段・エスカレーター・エレベーター構造物を各号車位置に3D描画
            for (fac in platformLayout.facilities) {
                val cNo = fac.carNo.coerceIn(1, totalCars)
                val cx = carCenterXDp[cNo].dp.toPx()
                val accentColor = when {
                    fac.kind == PlatformFacilityKind.ELEVATOR -> Color(0xFF0284C7)
                    fac.isTransfer -> Color(0xFFEA580C)
                    else -> Color(0xFF059669)
                }

                if (fac.kind == PlatformFacilityKind.ELEVATOR) {
                    // 3Dエレベーター棟の描画
                    val evW = 18.dp.toPx()
                    val evH = 27.dp.toPx()
                    val evTop = platTopY + 12.dp.toPx()
                    val evLeft = cx - evW / 2f

                    // 立体側面シャドウ
                    drawRoundRect(
                        color = Color(0xFF64748B),
                        topLeft = Offset(evLeft + 2.dp.toPx(), evTop + 2.dp.toPx()),
                        size = Size(evW, evH),
                        cornerRadius = CornerRadius(2.5.dp.toPx())
                    )
                    // 本体ボックス
                    drawRoundRect(
                        color = Color(0xFFF8FAFC),
                        topLeft = Offset(evLeft, evTop),
                        size = Size(evW, evH),
                        cornerRadius = CornerRadius(2.5.dp.toPx())
                    )
                    drawRoundRect(
                        color = accentColor,
                        topLeft = Offset(evLeft, evTop),
                        size = Size(evW, evH),
                        cornerRadius = CornerRadius(2.5.dp.toPx()),
                        style = Stroke(width = 1.6.dp.toPx())
                    )
                    // エレベーター扉の縦分割線と上部ヘッダー
                    drawRect(
                        color = accentColor,
                        topLeft = Offset(evLeft, evTop),
                        size = Size(evW, 6.dp.toPx())
                    )
                    drawLine(
                        color = Color(0xFF64748B),
                        start = Offset(cx, evTop + 7.dp.toPx()),
                        end = Offset(cx, evTop + evH - 2.dp.toPx()),
                        strokeWidth = 1.dp.toPx()
                    )
                } else {
                    // 3D階段・エスカレーター構造物の描画（動画4の立体階段＋エスカレーターベルト表現）
                    val stW = 24.dp.toPx()
                    val stBottomY = platBottomY - 10.dp.toPx()
                    val stTopY = platTopY + 4.dp.toPx()
                    val leftX = cx - stW / 2f
                    val rightX = cx + stW / 2f
                    val slantShift = 6.dp.toPx()

                    // 階段の3D側面ポリゴン
                    val sideWall = Path().apply {
                        moveTo(leftX, stBottomY)
                        lineTo(leftX + slantShift, stTopY)
                        lineTo(rightX + slantShift, stTopY)
                        lineTo(rightX, stBottomY)
                        close()
                    }
                    drawPath(
                        path = sideWall,
                        brush = Brush.verticalGradient(
                            listOf(Color(0xFFFFFFFF), Color(0xFFE2E8F0), Color(0xFFCBD5E1))
                        )
                    )
                    drawPath(
                        path = sideWall,
                        color = accentColor,
                        style = Stroke(width = 1.6.dp.toPx())
                    )

                    // 階段のステップ段差（横線6本）
                    val steps = 6
                    for (s in 1 until steps) {
                        val frac = s.toFloat() / steps.toFloat()
                        val sy = stBottomY - (stBottomY - stTopY) * frac
                        val sxOffset = slantShift * frac
                        drawLine(
                            color = Color(0xFF475569),
                            start = Offset(leftX + sxOffset + 2.dp.toPx(), sy),
                            end = Offset(rightX + sxOffset - 2.dp.toPx(), sy),
                            strokeWidth = 1.2.dp.toPx()
                        )
                    }

                    // エスカレーター併設の場合は斜め手すりラインを描画
                    if (fac.kind == PlatformFacilityKind.STAIRS_ESCALATOR || fac.kind == PlatformFacilityKind.ESCALATOR_ONLY) {
                        drawLine(
                            color = accentColor,
                            start = Offset(cx + 2.dp.toPx(), stBottomY - 2.dp.toPx()),
                            end = Offset(cx + slantShift + 2.dp.toPx(), stTopY + 2.dp.toPx()),
                            strokeWidth = 2.4.dp.toPx(),
                            cap = StrokeCap.Round
                        )
                    }
                }
            }

            // ホーム下の線路（2本の破線レール）
            val rail1Y = platBottomY + 3.dp.toPx()
            val rail2Y = platBottomY + 7.5.dp.toPx()
            drawLine(
                color = Color(0xFF64748B),
                start = Offset(0f, rail1Y),
                end = Offset(w, rail1Y),
                strokeWidth = 1.6.dp.toPx()
            )
            drawLine(
                color = Color(0xFF334155),
                start = Offset(0f, rail1Y),
                end = Offset(w, rail1Y),
                strokeWidth = 1.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), 0f)
            )
            drawLine(
                color = Color(0xFF64748B),
                start = Offset(0f, rail2Y),
                end = Offset(w, rail2Y),
                strokeWidth = 1.6.dp.toPx()
            )
            drawLine(
                color = Color(0xFF334155),
                start = Offset(0f, rail2Y),
                end = Offset(w, rail2Y),
                strokeWidth = 1.6.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()), 4.dp.toPx())
            )
        }

        // 2. ホーム頭上の出口・乗換案内看板（支柱でホーム上の各階段・エスカレーター位置と接続）
        val mainSignFacilities = remember(platformLayout.facilities) {
            platformLayout.facilities
                .filter { it.kind != PlatformFacilityKind.ELEVATOR || platformLayout.facilities.size <= 2 }
                .sortedBy { it.carNo }
                .take(4)
        }
        val signBoxWidthDp = when {
            mainSignFacilities.size >= 4 -> 78f
            mainSignFacilities.size == 3 -> 96f
            else -> 118f
        }
        val signCentersDp = remember(mainSignFacilities, panelWidthDp, totalCars) {
            val rawCenters = mainSignFacilities.map { fac ->
                carCenterXDp[fac.carNo.coerceIn(1, totalCars)]
            }.toFloatArray()
            // 隣接する看板同士が重ならないようにX座標を自動調整
            val minGap = signBoxWidthDp + 4f
            for (pass in 0..3) {
                for (i in 0 until rawCenters.size - 1) {
                    val overlap = minGap - (rawCenters[i + 1] - rawCenters[i])
                    if (overlap > 0f) {
                        rawCenters[i] -= overlap * 0.5f
                        rawCenters[i + 1] += overlap * 0.5f
                    }
                }
                for (i in rawCenters.indices) {
                    val minX = signBoxWidthDp / 2f + 4f
                    val maxX = panelWidthDp - signBoxWidthDp / 2f - 4f
                    rawCenters[i] = rawCenters[i].coerceIn(minX, maxX)
                }
            }
            rawCenters
        }

        // 看板とホーム上の階段・エスカレーターを結ぶ案内引き出し線
        Canvas(modifier = Modifier.fillMaxSize()) {
            val signBottomY = 27.dp.toPx()
            val stairTopY = 39.dp.toPx()
            for (i in mainSignFacilities.indices) {
                val fac = mainSignFacilities[i]
                val signX = signCentersDp[i].dp.toPx()
                val stairX = carCenterXDp[fac.carNo.coerceIn(1, totalCars)].dp.toPx()
                val lineCol = if (fac.isTransfer) Color(0xFFEA580C) else Color(0xFF059669)
                drawLine(
                    color = lineCol,
                    start = Offset(signX, signBottomY),
                    end = Offset(stairX, stairTopY),
                    strokeWidth = 1.6.dp.toPx()
                )
            }
        }

        // 頭上看板およびホーム上の号車・設備ミニアイコンの配置
        for (i in mainSignFacilities.indices) {
            val fac = mainSignFacilities[i]
            val signLeftDp = (signCentersDp[i] - signBoxWidthDp / 2f).coerceIn(2f, panelWidthDp - signBoxWidthDp - 2f)
            val badgeBg = if (fac.isTransfer) Color(0xFFEA580C) else Color(0xFF059669)
            val typeTag = when {
                fac.isTransfer -> if (isEnglish) "Trans." else "乗換"
                fac.kind == PlatformFacilityKind.STAIRS_ESCALATOR -> if (isEnglish) "Stairs/ES" else "階段・ES"
                fac.kind == PlatformFacilityKind.ESCALATOR_ONLY -> if (isEnglish) "Escalator" else "ES"
                else -> if (isEnglish) "Stairs" else "階段"
            }
            val labelText = if (isEnglish) fac.labelEn else fac.labelJp

            Box(
                modifier = Modifier
                    .offset(x = signLeftDp.dp, y = 3.dp)
                    .width(signBoxWidthDp.dp)
                    .height(24.dp)
                    .background(Color(0xFF1E293B), RoundedCornerShape(4.dp))
                    .border(1.2.dp, badgeBg, RoundedCornerShape(4.dp))
                    .padding(horizontal = 3.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .background(badgeBg, RoundedCornerShape(2.dp))
                            .padding(horizontal = 3.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "${fac.carNo}号車 $typeTag",
                            color = Color.White,
                            fontSize = 7.5.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Text(
                        text = labelText,
                        color = Color.White,
                        fontSize = 8.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                        )
                    )
                }
            }
        }

        // ホーム上の各設備に直接重なるJISベクターピクトグラムバッジ（絵文字不使用・セサミクロ実車準拠）
        for (fac in platformLayout.facilities) {
            val cNo = fac.carNo.coerceIn(1, totalCars)
            val cxDp = carCenterXDp[cNo]
            val isEv = fac.kind == PlatformFacilityKind.ELEVATOR
            val badgeW = if (isEv) 24f else 30f
            val badgeColor = when {
                isEv -> Color(0xFF0284C7)
                fac.isTransfer -> Color(0xFFEA580C)
                else -> Color(0xFF059669)
            }
            val shortTag = when (fac.kind) {
                PlatformFacilityKind.ELEVATOR -> "EV"
                PlatformFacilityKind.STAIRS_ESCALATOR -> "階/ES"
                PlatformFacilityKind.ESCALATOR_ONLY -> "ES"
                PlatformFacilityKind.STAIRS_ONLY -> "階段"
            }
            Box(
                modifier = Modifier
                    .offset(x = (cxDp - badgeW / 2f).dp, y = if (isEv) 54.dp else 56.dp)
                    .width(badgeW.dp)
                    .height(14.dp)
                    .background(badgeColor, RoundedCornerShape(2.5.dp))
                    .border(0.8.dp, Color.White, RoundedCornerShape(2.5.dp))
                    .padding(horizontal = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.5.dp)
                ) {
                    PlatformFacilityPictogram(
                        kind = fac.kind,
                        tint = Color.White,
                        modifier = Modifier.size(9.dp)
                    )
                    Text(
                        text = shortTag,
                        color = Color.White,
                        fontSize = 6.5.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                        )
                    )
                }
            }
        }

        // 3. 線路上の車両編成ボックス (1号車〜N号車 + 左端の赤色進行方向矢印 ⬅)
        //    「エスカレーター・階段に近い号車」とターミナル駅の「乗換しやすい号車」だけを大きく色付き強調！
        Row(
            modifier = Modifier
                .offset(
                    x = rowStartXDp.dp + (slideOffsetFraction * 300f).dp,
                    y = 85.dp
                ),
            verticalAlignment = Alignment.Bottom
        ) {
            // 左端の赤い進行方向矢印 ⬅ (停車完了後に表示)
            Box(
                modifier = Modifier
                    .width(arrowBoxWidthDp.dp)
                    .height(34.dp)
                    .padding(end = 4.dp, bottom = 14.dp),
                contentAlignment = Alignment.Center
            ) {
                if (isTrainStopped) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height
                        val arrowPath = Path().apply {
                            moveTo(0f, h * 0.5f)
                            lineTo(w * 0.52f, h * 0.14f)
                            lineTo(w * 0.52f, h * 0.35f)
                            lineTo(w, h * 0.35f)
                            lineTo(w, h * 0.65f)
                            lineTo(w * 0.52f, h * 0.65f)
                            lineTo(w * 0.52f, h * 0.86f)
                            close()
                        }
                        drawPath(arrowPath, color = Color.White, style = Stroke(width = 2.2.dp.toPx()))
                        drawPath(arrowPath, color = Color(0xFFEF4444))
                    }
                }
            }

            // 1号車 〜 totalCars号車
            Row(
                horizontalArrangement = Arrangement.spacedBy(carSpacingDp.dp),
                verticalAlignment = Alignment.Bottom
            ) {
                for (carNum in 1..totalCars) {
                    val isTransferCar = (carNum in transferCarSet) && isTrainStopped
                    val isStairsEscCar = (carNum in stairsCarSet) && isTrainStopped
                    val isElevatorCar = (carNum in elevatorCarSet) && isTrainStopped
                    // ユーザー要望：「エスカレーター・階段に近い号車」とターミナル駅で「乗換しやすい号車」をその号車だけ強調
                    val isEmphasized = isTransferCar || isStairsEscCar
                    val isPulseBright = isEmphasized && isHighlightBlinkBright

                    val carW = carWidthsDp[carNum].dp
                    val carH = if (isEmphasized) 34.dp else 25.dp

                    val emphPrimaryColor = when {
                        isTransferCar -> Color(0xFFEA580C) // ターミナル乗換推奨号車: 鮮やかなオレンジ
                        isStairsEscCar -> Color(0xFF059669) // 階段・エスカレーター号車: 鮮やかなエメラルドグリーン
                        else -> lineColor
                    }

                    val boxBg = when {
                        isEmphasized && isPulseBright -> Brush.verticalGradient(
                            listOf(
                                lightenColor(emphPrimaryColor, 0.18f),
                                emphPrimaryColor,
                                darkenColor(emphPrimaryColor, 0.14f)
                            )
                        )
                        isEmphasized -> Brush.verticalGradient(
                            listOf(
                                Color(0xFFFFFFFF),
                                lightenColor(emphPrimaryColor, 0.72f),
                                lightenColor(emphPrimaryColor, 0.50f)
                            )
                        )
                        else -> Brush.verticalGradient(
                            listOf(
                                Color(0xFFF8FAFC),
                                Color(0xFFD8DEE6),
                                Color(0xFFB8C0CC)
                            )
                        )
                    }

                    val borderColor = when {
                        isEmphasized -> emphPrimaryColor
                        isElevatorCar -> Color(0xFF0284C7)
                        else -> Color(0xFF64748B)
                    }
                    val numColor = when {
                        isEmphasized && isPulseBright -> Color.White
                        isEmphasized -> Color(0xFF0B0E12)
                        else -> Color(0xFF334155)
                    }

                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom,
                        modifier = Modifier.width(carW)
                    ) {

                        val equipBadge = remember(trainLeg.lineName, totalCars, carNum) {
                            resolveCarEquipmentBadge(trainLeg.lineName, totalCars, carNum)
                        }

                        // 先頭車(1号車)・最後尾車(totalCars号車)のセサミクロ準拠・流線形ノーズ形状
                        val isLeadCar = carNum == 1
                        val isTailCar = carNum == totalCars
                        val carShape = when {
                            isLeadCar -> RoundedCornerShape(topStart = 8.dp, topEnd = 2.dp, bottomEnd = 2.dp, bottomStart = 2.dp)
                            isTailCar -> RoundedCornerShape(topStart = 2.dp, topEnd = 8.dp, bottomEnd = 2.dp, bottomStart = 2.dp)
                            else -> RoundedCornerShape(2.dp)
                        }

                        // 車両本体ボックス（設備マークは背景に透かし表示し、号車番号の高さは全車両で完全統一）
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(carH)
                                .clip(carShape)
                                .background(boxBg, carShape)
                                .border(
                                    width = if (isEmphasized) 1.8.dp else 0.9.dp,
                                    color = borderColor,
                                    shape = carShape
                                ),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                // 上半分の三菱セサミクロ風グロスハイライト
                                Box(
                                    modifier = Modifier
                                        .align(Alignment.TopCenter)
                                        .fillMaxWidth()
                                        .fillMaxHeight(0.45f)
                                        .background(
                                            Brush.verticalGradient(
                                                listOf(
                                                    Color.White.copy(alpha = if (isEmphasized) 0.30f else 0.24f),
                                                    Color.Transparent
                                                )
                                            )
                                        )
                                )
                                // 先頭車（1号車）左端の運転台窓・前照灯アクセント
                                if (isLeadCar) {
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopStart)
                                            .padding(start = 1.dp, top = 2.dp)
                                            .width(2.5.dp)
                                            .height(7.dp)
                                            .background(Color(0xFF1E293B).copy(alpha = 0.65f), RoundedCornerShape(1.dp))
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(start = 1.dp, bottom = 2.dp)
                                            .size(2.5.dp)
                                            .background(Color(0xFFFEF08A), CircleShape)
                                    )
                                }
                                // 1. 背面レイヤー：車両ボックスの背景に透かし（ウォーターマーク）として設備マークを映す
                                if (isTrainStopped && equipBadge != null) {
                                    // 車両上部ほんのり色づくグラデーション背景
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        equipBadge.second.copy(alpha = if (isEmphasized) 0.28f else 0.18f),
                                                        Color.Transparent
                                                    )
                                                )
                                            )
                                    )
                                    // 背景に馴染む透かし文字・アイコン
                                    Text(
                                        text = equipBadge.first,
                                        color = equipBadge.second.copy(alpha = if (isEmphasized) 0.35f else 0.25f),
                                        fontSize = if (totalCars >= 12) 10.5.sp else 12.5.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }

                                // 2. 前面レイヤー：号車番号（設備の有無にかかわらず全号車で完全に同じ高さ・サイズで中央配置）
                                if (isTrainStopped) {
                                    Text(
                                        text = "$carNum",
                                        color = numColor,
                                        fontSize = when {
                                            isEmphasized -> if (totalCars >= 12) 14.5.sp else 18.0.sp
                                            totalCars >= 12 -> 10.5.sp
                                            else -> 13.0.sp
                                        },
                                        fontWeight = if (isEmphasized) FontWeight.Black else FontWeight.SemiBold,
                                        fontFamily = LocalLcdFonts.current.latin,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            }
                            // 車両下端の路線カラー帯
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.2.dp)
                                    .background(lineColor)
                            )
                        }

                        // 号車直下の強調タグ（「乗換」「階段/ES」「乗換・ES」）
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(15.dp)
                                .padding(top = 1.5.dp),
                            contentAlignment = Alignment.TopCenter
                        ) {
                            if (isEmphasized) {
                                val subTagText = when {
                                    isTransferCar && isStairsEscCar -> if (isEnglish) "Tr/ES" else "乗換・ES"
                                    isTransferCar -> if (isEnglish) "Trans" else "乗換"
                                    else -> if (isEnglish) "Stairs" else "階段/ES"
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(13.dp)
                                        .background(emphPrimaryColor, RoundedCornerShape(2.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = subTagText,
                                        color = Color.White,
                                        fontSize = 6.8.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                            textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                                        )
                                    )
                                }
                            } else if (isElevatorCar) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(12.dp)
                                        .background(Color(0xFF0284C7), RoundedCornerShape(2.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "EV",
                                        color = Color.White,
                                        fontSize = 6.8.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 4. 最下部: 終点時は感謝・忘れ物注意メッセージ、それ以外は「乗換しやすい号車」＆「エスカレーター・階段に近い号車」サマリーバー
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(31.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF1E293B), Color(0xFF0F172A))
                    )
                )
                .padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            if (isTerminus) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFFDC2626), RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = when {
                                isEnglish -> "Terminus"
                                isHiragana -> "しゅうてん"
                                else -> "終点"
                            },
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Text(
                        text = when {
                            isEnglish -> "Thank you for riding with us. Please check your belongings."
                            isHiragana -> "ごりようありがとうございました。おわすれものにごちゅういください。"
                            else -> "本日はご利用ありがとうございました。お忘れ物にご注意ください。"
                        },
                        color = Color(0xFFFEF08A),
                        fontSize = 9.8.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.93f)
                        )
                    )
                }
            } else if (platformLayout.isTerminalOrTransfer && platformLayout.transferRecommendedCars.isNotEmpty()) {
                // ターミナル・乗換駅: 左に「乗換しやすい号車」、右に「階段・エスカレーターに近い号車」
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1.15f)
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFFEA580C), RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = if (isEnglish) "Transfer Car" else "乗換しやすい号車",
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Text(
                        text = if (isEnglish) platformLayout.transferSummaryEn else platformLayout.transferSummaryJp,
                        color = Color(0xFFFDE047),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.92f)
                        )
                    )
                }

                Spacer(Modifier.width(6.dp))

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(0.85f)
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF059669), RoundedCornerShape(3.dp))
                            .padding(horizontal = 4.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = if (isEnglish) "Stairs/ES" else "階段・ES",
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Text(
                        text = if (isEnglish) platformLayout.exitSummaryEn else platformLayout.exitSummaryJp,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.92f)
                        )
                    )
                }
            } else {
                // 一般駅: 左に「エスカレーター・階段に近い号車」、右に「エレベーター」
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF059669), RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp)
                    ) {
                        Text(
                            text = if (isEnglish) "Cars near Stairs / Escalator" else "階段・エスカレーターに近い号車",
                            color = Color.White,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Text(
                        text = if (isEnglish) platformLayout.exitSummaryEn else platformLayout.exitSummaryJp,
                        color = Color(0xFFA7F3D0),
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }

                if (platformLayout.elevatorCars.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xFF0284C7), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.5.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                            ) {
                                PlatformFacilityPictogram(
                                    kind = PlatformFacilityKind.ELEVATOR,
                                    tint = Color.White,
                                    modifier = Modifier.size(9.dp)
                                )
                                Text(
                                    text = if (isEnglish) "Elevator" else "エレベーター",
                                    color = Color.White,
                                    fontSize = 8.5.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                        }
                        Text(
                            text = if (isEnglish) {
                                "Car ${platformLayout.elevatorCars.joinToString("/")}"
                            } else {
                                "${platformLayout.elevatorCars.joinToString("・")}号車"
                            },
                            color = Color.White,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                }
            }
        }
    }
}

/**
 * 日本語縦書き駅名コンポーネント（大型フォント・2文字駅の上下均等配置・通過駅の薄字表示・長文駅名のはみ出し防止対応）
 */
@Composable
private fun VerticalJapaneseStationName(
    name: String,
    color: Color,
    isHighlighted: Boolean,
    isDimmed: Boolean = false,
    lineColor: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val clean = name.removeSuffix("駅").trim()
    val chars = clean.toCharArray()
    val fontSize = when {
        compact && chars.size >= 7 -> 7.5.sp
        compact && chars.size == 6 -> 8.5.sp
        compact && chars.size == 5 -> 9.8.sp
        compact -> 11.2.sp
        chars.size >= 10 -> 8.8.sp
        chars.size >= 8 -> 10.sp
        chars.size == 7 -> 11.2.sp
        chars.size == 6 -> 12.6.sp
        chars.size == 5 -> 14.5.sp
        else -> 17.sp
    }
    val lineHeight = when {
        compact && chars.size >= 7 -> 7.8.sp
        compact && chars.size == 6 -> 8.8.sp
        compact && chars.size == 5 -> 10.2.sp
        compact -> 11.6.sp
        chars.size >= 10 -> 9.0.sp
        chars.size >= 8 -> 10.3.sp
        chars.size == 7 -> 11.5.sp
        chars.size == 6 -> 13.sp
        chars.size == 5 -> 15.sp
        else -> 17.5.sp
    }
    val weight = if (isDimmed) FontWeight.Bold else FontWeight.Black
    val effectiveColor = if (isHighlighted && !isDimmed) LCD_ALIGHT_RED else color

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Bottom
    ) {
        if (!compact && chars.size == 2) {
            // 動画の「戸　田」「大　宮」と同様に、2文字駅は上下に1文字分の間隔を空けて3〜4文字駅と高さを揃える
            Text(
                text = chars[0].toString(),
                color = effectiveColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = weight,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
            Spacer(Modifier.height(14.dp))
            Text(
                text = chars[1].toString(),
                color = effectiveColor,
                fontSize = fontSize,
                lineHeight = lineHeight,
                fontWeight = weight,
                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
            )
        } else {
            for (ch in chars) {
                val displayChar = if (ch == 'ー' || ch == '－' || ch == '-') "｜" else ch.toString()
                Text(
                    text = displayChar,
                    color = effectiveColor,
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontWeight = weight,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
            }
        }
    }
}

/**
 * 駅名・路線名から実際のホーム構造（階段・エスカレーター・エレベーター位置）と
 * 「エスカレーター・階段に近い号車」およびターミナル駅の「乗換しやすい号車」を解決する
 * （JR中央線・青梅線・中央総武線・埼京線・山手線・横浜線・京王線等の実駅構造データ準拠）
 */
fun resolveStationPlatformLayout(
    stationKanji: String,
    lineName: String,
    totalCars: Int,
    nextLegLineName: String = ""
): StationPlatformLayoutInfo {
    val clean = stationKanji.removeSuffix("駅").trim()
    val clampCar = { c: Int -> c.coerceIn(1, totalCars) }

    val rawInfo: StationPlatformLayoutInfo = when (clean) {
        // =========================================================================
        // JR中央線 (東京 〜 高尾)
        // =========================================================================
        "高尾" -> StationPlatformLayoutInfo(
            stationKanji = "高尾",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6),
            transferRecommendedCars = listOf(6, 3),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ONLY, "北口改札・バス", "North Exit / Bus", isTransfer = true),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "北口・京王線EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "京王高尾線・南口", "Keiō Line / South Exit", isTransfer = true)
            ),
            transferSummaryJp = "6号車(京王線) / 3号車(北口バス)",
            transferSummaryEn = "Car 6 (Keiō) / Car 3 (North Bus)",
            exitSummaryJp = "3・6号車 (北口・南口)",
            exitSummaryEn = "Car 3, 6 (Exits)"
        )
        "西八王子" -> StationPlatformLayoutInfo(
            stationKanji = "西八王子",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(3, 5),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "北口・南口改札(東階段・ES)", "North/South Exit (ES)"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(5, PlatformFacilityKind.STAIRS_ONLY, "北口・南口改札(西階段)", "North/South Exit (Stairs)")
            ),
            exitSummaryJp = "3・5号車 (北口・南口改札)",
            exitSummaryEn = "Car 3, 5 (North/South Exit)"
        )
        "八王子" -> StationPlatformLayoutInfo(
            stationKanji = "八王子",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(5, 6, 8),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ONLY, "東跨線橋・横浜線", "Yokohama Line", isTransfer = false),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Central Exit EV"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・横浜線・北口バス", "Central Exit / Yokohama Line", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "八高線・南口連絡橋", "Hachikō Line / South Exit", isTransfer = true)
            ),
            transferSummaryJp = "5・6号車(横浜線・北口バス) / 8号車(八高線)",
            transferSummaryEn = "Car 5, 6 (Yokohama) / Car 8 (Hachikō)",
            exitSummaryJp = "3・6・8号車 (中央改札)",
            exitSummaryEn = "Car 3, 6, 8 (Central Exit)"
        )
        "豊田" -> StationPlatformLayoutInfo(
            stationKanji = "豊田",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(4, 6),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "北口・南口改札(階段・ES)", "Exit (Stairs/ES)"),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ONLY, "北口・南口改札(西階段)", "Exit (West Stairs)")
            ),
            exitSummaryJp = "4・6号車 (北口・南口改札)",
            exitSummaryEn = "Car 4, 6 (North/South Exit)"
        )
        "日野" -> StationPlatformLayoutInfo(
            stationKanji = "日野",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(4),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(3),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(階段・ES)", "Exit (Stairs/ES)")
            ),
            exitSummaryJp = "4号車 (改札口階段・ES)",
            exitSummaryEn = "Car 4 (Exit Stairs/ES)"
        )
        "立川" -> StationPlatformLayoutInfo(
            stationKanji = "立川",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 6, 8),
            transferRecommendedCars = listOf(2, 5, 6),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "東改札・南武線のりかえ", "East Exit / Nambu Line", isTransfer = true),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・青梅線・モノレール", "Central / Ōme / Monorail", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "西改札・エキュート", "West Exit")
            ),
            transferSummaryJp = "2号車(南武線) / 5・6号車(青梅線・多摩モノレール)",
            transferSummaryEn = "Car 2 (Nambu) / Car 5, 6 (Ōme / Monorail)",
            exitSummaryJp = "2・6・8号車 (東・中央・西改札)",
            exitSummaryEn = "Car 2, 6, 8 (Exits)"
        )
        "国立" -> StationPlatformLayoutInfo(
            stationKanji = "国立",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(3, 6),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(北口・南口)", "Central Exit (Stairs/ES)"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "nonowa口・西側階段", "nonowa Exit")
            ),
            exitSummaryJp = "3・6号車 (中央改札・nonowa口)",
            exitSummaryEn = "Car 3, 6 (Central / nonowa Exit)"
        )
        "西国分寺" -> StationPlatformLayoutInfo(
            stationKanji = "西国分寺",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(4, 6),
            transferRecommendedCars = listOf(4, 6),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "武蔵野線乗換・改札(階段・ES)", "Musashino Line / Exit", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "乗換・改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "武蔵野線連絡階段・ES", "Musashino Line", isTransfer = true)
            ),
            transferSummaryJp = "4・6号車 (武蔵野線 府中本町・南浦和方面)",
            transferSummaryEn = "Car 4, 6 (Musashino Line)",
            exitSummaryJp = "4・6号車 (中央改札)",
            exitSummaryEn = "Car 4, 6 (Central Exit)"
        )
        "国分寺" -> StationPlatformLayoutInfo(
            stationKanji = "国分寺",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(4, 7),
            transferRecommendedCars = listOf(4, 7),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "西武多摩湖線・東階段", "Seibu Tamako Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札・西武線EV", "Elevator"),
                PlatformFacilityItem(7, PlatformFacilityKind.STAIRS_ESCALATOR, "西武国分寺線・改札口", "Seibu Line / Exit", isTransfer = true)
            ),
            transferSummaryJp = "4・7号車 (西武国分寺線・西武多摩湖線)",
            transferSummaryEn = "Car 4, 7 (Seibu Lines)",
            exitSummaryJp = "4・7号車 (北口・南口改札)",
            exitSummaryEn = "Car 4, 7 (Exits)"
        )
        "武蔵小金井" -> StationPlatformLayoutInfo(
            stationKanji = "武蔵小金井",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(東階段・ES)", "Central Exit (East)"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(西階段・ES)", "Central Exit (West)"),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ONLY, "nonowa口改札", "nonowa Exit")
            ),
            exitSummaryJp = "3・6号車(中央改札) / 8号車(nonowa口)",
            exitSummaryEn = "Car 3, 6 (Central) / Car 8 (nonowa)"
        )
        "東小金井" -> StationPlatformLayoutInfo(
            stationKanji = "東小金井",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(3, 6),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(階段・ES)", "Central Exit"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ONLY, "nonowa口改札", "nonowa Exit")
            ),
            exitSummaryJp = "3・6号車 (中央改札・nonowa口)",
            exitSummaryEn = "Car 3, 6 (Central / nonowa Exit)"
        )
        "武蔵境" -> StationPlatformLayoutInfo(
            stationKanji = "武蔵境",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6),
            transferRecommendedCars = listOf(6),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(北口・南口)", "Central Exit"),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "西武多摩川線・nonowa口", "Seibu Tamagawa Line", isTransfer = true)
            ),
            transferSummaryJp = "6号車 (西武多摩川線 乗換)",
            transferSummaryEn = "Car 6 (Seibu Tamagawa Line)",
            exitSummaryJp = "3・6号車 (中央改札)",
            exitSummaryEn = "Car 3, 6 (Central Exit)"
        )
        "三鷹" -> StationPlatformLayoutInfo(
            stationKanji = "三鷹",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(3, 6),
            elevatorCars = listOf(7),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "総武線・東西線乗換階段", "Sōbu / Tōzai Line", isTransfer = true),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・総武線乗換", "Central Exit / Sōbu Line", isTransfer = true),
                PlatformFacilityItem(7, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "アトレヴィ改札口", "AtreVie Exit")
            ),
            transferSummaryJp = "3・6号車 (中央・総武線各停 / 東西線)",
            transferSummaryEn = "Car 3, 6 (Chūō-Sōbu / Tōzai Line)",
            exitSummaryJp = "3・6・8号車 (中央改札)",
            exitSummaryEn = "Car 3, 6, 8 (Exits)"
        )
        "吉祥寺" -> StationPlatformLayoutInfo(
            stationKanji = "吉祥寺",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(6, 8),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "中央口・北口バス", "Central / North Exit"),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "公園口・井の頭線のりかえ", "Park Exit / Inokashira Line", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "井の頭線・アトレ本館口", "Keiō Inokashira Line", isTransfer = true)
            ),
            transferSummaryJp = "6・8号車 (京王井の頭線 渋谷方面)",
            transferSummaryEn = "Car 6, 8 (Keiō Inokashira Line)",
            exitSummaryJp = "3・6・8号車 (中央口・公園口)",
            exitSummaryEn = "Car 3, 6, 8 (Exits)"
        )
        "西荻窪" -> StationPlatformLayoutInfo(
            stationKanji = "西荻窪",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(4, 6),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(東階段・ES)", "Exit (East Stairs/ES)"),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ONLY, "改札口(西階段)", "Exit (West Stairs)")
            ),
            exitSummaryJp = "4・6号車 (北口・南口改札)",
            exitSummaryEn = "Car 4, 6 (Exit)"
        )
        "荻窪" -> StationPlatformLayoutInfo(
            stationKanji = "荻窪",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 7, 9),
            transferRecommendedCars = listOf(2, 3, 7),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "東改札・丸ノ内線のりかえ", "East Exit / Marunouchi Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "東改札EV", "Elevator"),
                PlatformFacilityItem(7, PlatformFacilityKind.STAIRS_ONLY, "東改札・丸ノ内線通路", "Marunouchi Line", isTransfer = true),
                PlatformFacilityItem(9, PlatformFacilityKind.STAIRS_ESCALATOR, "西改札(北口・南口)", "West Exit")
            ),
            transferSummaryJp = "2・3・7号車 (東京メトロ丸ノ内線)",
            transferSummaryEn = "Car 2, 3, 7 (Marunouchi Line)",
            exitSummaryJp = "2・7号車(東口) / 9号車(西口)",
            exitSummaryEn = "Car 2, 7 (East) / Car 9 (West)"
        )
        "阿佐ケ谷", "高円寺" -> StationPlatformLayoutInfo(
            stationKanji = clean,
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(2, 5),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(東階段・ES)", "Exit (East Stairs/ES)"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(5, PlatformFacilityKind.STAIRS_ONLY, "改札口(西階段)", "Exit (West Stairs)")
            ),
            exitSummaryJp = "2・5号車 (北口・南口改札)",
            exitSummaryEn = "Car 2, 5 (North/South Exit)"
        )
        "中野" -> StationPlatformLayoutInfo(
            stationKanji = "中野",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 6, 9),
            transferRecommendedCars = listOf(6, 9),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ONLY, "南口改札(東階段)", "South Exit"),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "乗換通路EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "東西線・総武線のりかえ", "Tōzai / Sōbu Line", isTransfer = true),
                PlatformFacilityItem(9, PlatformFacilityKind.STAIRS_ESCALATOR, "北口・南口改札・東西線", "North/South Exit / Tōzai", isTransfer = true)
            ),
            transferSummaryJp = "6・9号車 (東京メトロ東西線・中央総武線)",
            transferSummaryEn = "Car 6, 9 (Tōzai / Chūō-Sōbu Line)",
            exitSummaryJp = "2・6・9号車 (北口・南口)",
            exitSummaryEn = "Car 2, 6, 9 (Exits)"
        )
        "新宿" -> StationPlatformLayoutInfo(
            stationKanji = "新宿",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 6, 8),
            transferRecommendedCars = listOf(2, 6, 8),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "南口・埼京線・湘南新宿", "South / Saikyō Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央通路EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央西口・京王線・小田急線", "Keiō / Odakyū Line", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "東西自由通路・山手線・丸ノ内", "Yamanote / Marunouchi", isTransfer = true)
            ),
            transferSummaryJp = "6号車(京王・小田急) / 8号車(山手・丸ノ内) / 2号車(埼京)",
            transferSummaryEn = "Car 6 (Keiō/Odakyū) / Car 8 (Yamanote) / Car 2 (Saikyō)",
            exitSummaryJp = "2・6・8号車 (南・中央・東/西口)",
            exitSummaryEn = "Car 2, 6, 8 (Exits)"
        )
        "四ツ谷" -> StationPlatformLayoutInfo(
            stationKanji = "四ツ谷",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(1, 6, 10),
            transferRecommendedCars = listOf(1, 9, 10),
            elevatorCars = listOf(7),
            facilities = listOf(
                PlatformFacilityItem(1, PlatformFacilityKind.STAIRS_ESCALATOR, "赤坂口・南北線のりかえ", "Namboku Line", isTransfer = true),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ONLY, "中央連絡階段", "Concourse"),
                PlatformFacilityItem(7, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(10, PlatformFacilityKind.STAIRS_ESCALATOR, "四ツ谷口・丸ノ内線のりかえ", "Marunouchi Line", isTransfer = true)
            ),
            transferSummaryJp = "1号車(南北線) / 9・10号車(丸ノ内線)",
            transferSummaryEn = "Car 1 (Namboku) / Car 9, 10 (Marunouchi)",
            exitSummaryJp = "1・6・10号車 (赤坂口・四ツ谷口)",
            exitSummaryEn = "Car 1, 6, 10 (Exits)"
        )
        "御茶ノ水" -> StationPlatformLayoutInfo(
            stationKanji = "御茶ノ水",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(1, 5, 8),
            transferRecommendedCars = listOf(1, 5, 8),
            elevatorCars = listOf(6),
            facilities = listOf(
                PlatformFacilityItem(1, PlatformFacilityKind.STAIRS_ESCALATOR, "聖橋口・千代田線のりかえ", "Chiyoda Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.STAIRS_ESCALATOR, "総武線(対面)・連絡橋", "Sōbu Line (Same Plat.)", isTransfer = true),
                PlatformFacilityItem(6, PlatformFacilityKind.ELEVATOR, "聖橋口EV", "Elevator"),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "御茶ノ水橋口・丸ノ内線", "Marunouchi Line", isTransfer = true)
            ),
            transferSummaryJp = "全号車対面(総武線) / 8号車(丸ノ内線) / 1号車(千代田線)",
            transferSummaryEn = "Same Plat.(Sōbu) / Car 8 (Marunouchi) / Car 1 (Chiyoda)",
            exitSummaryJp = "1・5・8号車 (聖橋口・御茶ノ水橋口)",
            exitSummaryEn = "Car 1, 5, 8 (Exits)"
        )
        "神田" -> StationPlatformLayoutInfo(
            stationKanji = "神田",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 6, 8),
            transferRecommendedCars = listOf(6, 8),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "南口・西口改札", "South / West Exit"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "南口EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "山手線・京浜東北線のりかえ", "Yamanote / Keihin-Tōhoku", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "北口・銀座線のりかえ", "Ginza Line / North Exit", isTransfer = true)
            ),
            transferSummaryJp = "6号車(山手・京浜東北) / 8号車(東京メトロ銀座線)",
            transferSummaryEn = "Car 6 (Yamanote) / Car 8 (Ginza Line)",
            exitSummaryJp = "2・6・8号車 (南・東・北口)",
            exitSummaryEn = "Car 2, 6, 8 (Exits)"
        )
        "東京" -> StationPlatformLayoutInfo(
            stationKanji = "東京",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 5, 7, 9),
            transferRecommendedCars = listOf(2, 5, 7),
            elevatorCars = listOf(6),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "南通路・京葉線・総武快速", "Keiyō / Sōbu Rapid", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.STAIRS_ESCALATOR, "中央通路・新幹線・山手・東海道", "Shinkansen / Yamanote", isTransfer = true),
                PlatformFacilityItem(6, PlatformFacilityKind.ELEVATOR, "中央通路EV", "Elevator"),
                PlatformFacilityItem(7, PlatformFacilityKind.STAIRS_ESCALATOR, "丸の内中央口・丸ノ内線", "Marunouchi Line", isTransfer = true),
                PlatformFacilityItem(9, PlatformFacilityKind.STAIRS_ESCALATOR, "北通路・八重洲北口", "North Exit")
            ),
            transferSummaryJp = "5・7号車(新幹線・山手・東海道・丸ノ内) / 2号車(京葉・横須賀)",
            transferSummaryEn = "Car 5, 7 (Shinkansen / Yamanote) / Car 2 (Keiyō)",
            exitSummaryJp = "2・5・7・9号車 (南・中央・北通路)",
            exitSummaryEn = "Car 2, 5, 7, 9 (Exits)"
        )

        // =========================================================================
        // JR青梅線・埼京線・京王線・横浜線・山手線 主要ターミナル駅
        // =========================================================================
        "拝島" -> StationPlatformLayoutInfo(
            stationKanji = "拝島",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(4, 7),
            transferRecommendedCars = listOf(4, 7),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "五日市線・八高線のりかえ", "Itsukaichi / Hachikō Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(7, PlatformFacilityKind.STAIRS_ESCALATOR, "西武拝島線・改札口", "Seibu Haijima Line", isTransfer = true)
            ),
            transferSummaryJp = "7号車(西武拝島線) / 4号車(五日市線・八高線)",
            transferSummaryEn = "Car 7 (Seibu) / Car 4 (Itsukaichi/Hachikō)",
            exitSummaryJp = "4・7号車 (自由通路改札)",
            exitSummaryEn = "Car 4, 7 (Exit)"
        )
        "大宮" -> StationPlatformLayoutInfo(
            stationKanji = "大宮",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(3, 6, 8),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "南改札・京浜東北・宇都宮線", "South / JR Lines", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・新幹線", "Shinkansen / Central", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "北改札・東武野田線", "Tōbu Urban Park Line", isTransfer = true)
            ),
            transferSummaryJp = "6号車(新幹線) / 3号車(JR各線) / 8号車(東武線)",
            transferSummaryEn = "Car 6 (Shinkansen) / Car 3 (JR) / Car 8 (Tōbu)",
            exitSummaryJp = "3・6・8号車 (南・中央・北改札)",
            exitSummaryEn = "Car 3, 6, 8 (Exits)"
        )
        "武蔵浦和" -> StationPlatformLayoutInfo(
            stationKanji = "武蔵浦和",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(4, 7),
            transferRecommendedCars = listOf(4, 7),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ESCALATOR, "武蔵野線乗換・改札口", "Musashino Line / Exit", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(7, PlatformFacilityKind.STAIRS_ESCALATOR, "武蔵野線連絡階段・ES", "Musashino Line", isTransfer = true)
            ),
            transferSummaryJp = "4・7号車 (武蔵野線 南浦和・西国分寺方面)",
            transferSummaryEn = "Car 4, 7 (Musashino Line)",
            exitSummaryJp = "4・7号車 (改札口)",
            exitSummaryEn = "Car 4, 7 (Exit)"
        )
        "赤羽" -> StationPlatformLayoutInfo(
            stationKanji = "赤羽",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 9),
            transferRecommendedCars = listOf(3, 6),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "南改札・京浜東北・宇都宮線", "Keihin-Tōhoku / Utsunomiya", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "北改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "北改札・湘南新宿ライン", "North Exit / JR Lines", isTransfer = true),
                PlatformFacilityItem(9, PlatformFacilityKind.STAIRS_ONLY, "北改札階段", "North Exit")
            ),
            transferSummaryJp = "3・6号車 (京浜東北線・宇都宮線・高崎線)",
            transferSummaryEn = "Car 3, 6 (Keihin-Tōhoku / Utsunomiya Line)",
            exitSummaryJp = "3号車(南改札) / 6・9号車(北改札)",
            exitSummaryEn = "Car 3, 6, 9 (Exits)"
        )
        "池袋" -> StationPlatformLayoutInfo(
            stationKanji = "池袋",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 9),
            transferRecommendedCars = listOf(3, 6, 9),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "南通路・西武池袋線・有楽町線", "Seibu / Yūrakuchō Line", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央通路EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央通路・丸ノ内線・山手線", "Marunouchi / Yamanote", isTransfer = true),
                PlatformFacilityItem(9, PlatformFacilityKind.STAIRS_ESCALATOR, "北通路・東武東上線・副都心線", "Tōbu / Fukutoshin Line", isTransfer = true)
            ),
            transferSummaryJp = "3号車(西武) / 6号車(山手・丸ノ内) / 9号車(東武・副都心)",
            transferSummaryEn = "Car 3 (Seibu) / Car 6 (Marunouchi) / Car 9 (Tōbu)",
            exitSummaryJp = "3・6・9号車 (南・中央・北改札)",
            exitSummaryEn = "Car 3, 6, 9 (Exits)"
        )
        "渋谷" -> StationPlatformLayoutInfo(
            stationKanji = "渋谷",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(3, 6, 8),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "南改札・東急線・新南改札", "Tōkyū Lines / South Exit", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "中央改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・銀座線・井の頭線", "Ginza / Inokashira Line", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ESCALATOR, "ハチ公改札・半蔵門線・田園都市", "Hachikō / Hanzōmon Line", isTransfer = true)
            ),
            transferSummaryJp = "6号車(銀座・井の頭) / 8号車(半蔵門・東急) / 3号車(南口)",
            transferSummaryEn = "Car 6 (Ginza/Inokashira) / Car 8 (Hanzōmon)",
            exitSummaryJp = "3・6・8号車 (南・中央・ハチ公改札)",
            exitSummaryEn = "Car 3, 6, 8 (Exits)"
        )
        "北野", "高幡不動", "調布", "明大前", "分倍河原" -> StationPlatformLayoutInfo(
            stationKanji = clean,
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8),
            transferRecommendedCars = listOf(3, 6),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "改札・乗換連絡通路(階段・ES)", "Transfer / Exit", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・乗換階段・ES", "Central Exit / Transfer", isTransfer = true),
                PlatformFacilityItem(8, PlatformFacilityKind.STAIRS_ONLY, "西側階段", "West Stairs")
            ),
            transferSummaryJp = when (clean) {
                "北野" -> "3・6号車 (京王高尾線 高尾山口方面)"
                "高幡不動" -> "3・6号車 (多摩都市モノレール・京王動物園線)"
                "調布" -> "3・6号車 (京王相模原線 橋本方面)"
                "明大前" -> "3・6号車 (京王井の頭線 渋谷・吉祥寺方面)"
                else -> "3・6号車 (JR南武線 立川・川崎方面)"
            },
            transferSummaryEn = "Car 3, 6 (Transfer)",
            exitSummaryJp = "3・6・8号車 (中央改札)",
            exitSummaryEn = "Car 3, 6, 8 (Central Exit)"
        )
        "相模湖" -> StationPlatformLayoutInfo(
            stationKanji = "相模湖",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(3, 5),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(4),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(階段・ES)", "Exit (Stairs/ES)"),
                PlatformFacilityItem(4, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator")
            ),
            exitSummaryJp = "3・5号車 (改札口)",
            exitSummaryEn = "Car 3, 5 (Exit)"
        )
        "上野原" -> StationPlatformLayoutInfo(
            stationKanji = "上野原",
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(2, 4),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(3),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(階段・ES)", "Exit (Stairs/ES)"),
                PlatformFacilityItem(3, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator")
            ),
            exitSummaryJp = "2・4号車 (改札口)",
            exitSummaryEn = "Car 2, 4 (Exit)"
        )
        "大月" -> StationPlatformLayoutInfo(
            stationKanji = "大月",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(2, 5),
            transferRecommendedCars = listOf(2, 5),
            elevatorCars = listOf(3),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "富士急行線のりかえ・改札", "Fujikyu Line / Exit", isTransfer = true),
                PlatformFacilityItem(3, PlatformFacilityKind.ELEVATOR, "改札EV", "Elevator"),
                PlatformFacilityItem(5, PlatformFacilityKind.STAIRS_ONLY, "富士急行線連絡階段", "Fujikyu Line", isTransfer = true)
            ),
            transferSummaryJp = "2・5号車 (富士急行線 富士山・河口湖方面)",
            transferSummaryEn = "Car 2, 5 (Fujikyu Line)",
            exitSummaryJp = "2・5号車 (改札口)",
            exitSummaryEn = "Car 2, 5 (Exit)"
        )
        "塩山", "山梨市", "石和温泉" -> StationPlatformLayoutInfo(
            stationKanji = clean,
            isTerminalOrTransfer = false,
            stairsEscalatorCars = listOf(2, 4),
            transferRecommendedCars = emptyList(),
            elevatorCars = listOf(3),
            facilities = listOf(
                PlatformFacilityItem(2, PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(階段・ES)", "Exit (Stairs/ES)"),
                PlatformFacilityItem(3, PlatformFacilityKind.ELEVATOR, "改札口EV", "Elevator"),
                PlatformFacilityItem(4, PlatformFacilityKind.STAIRS_ONLY, "改札口階段", "Exit (Stairs)")
            ),
            exitSummaryJp = "2・4号車 (改札口)",
            exitSummaryEn = "Car 2, 4 (Exit)"
        )
        "甲府" -> StationPlatformLayoutInfo(
            stationKanji = "甲府",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6),
            transferRecommendedCars = listOf(3, 6),
            elevatorCars = listOf(5),
            facilities = listOf(
                PlatformFacilityItem(3, PlatformFacilityKind.STAIRS_ESCALATOR, "南口改札・身延線のりかえ", "Minobu Line / South Exit", isTransfer = true),
                PlatformFacilityItem(5, PlatformFacilityKind.ELEVATOR, "改札EV", "Elevator"),
                PlatformFacilityItem(6, PlatformFacilityKind.STAIRS_ESCALATOR, "北口改札・身延線連絡", "North Exit / Minobu Line", isTransfer = true)
            ),
            transferSummaryJp = "3・6号車 (JR身延線 身延・富士方面)",
            transferSummaryEn = "Car 3, 6 (Minobu Line)",
            exitSummaryJp = "3・6号車 (南口・北口改札)",
            exitSummaryEn = "Car 3, 6 (Exits)"
        )

        // =========================================================================
        // 茨城県 主要駅（水戸・勝田・友部・土浦・取手・守谷・つくば・下館・大洗・鹿島神宮）
        // =========================================================================
        "水戸" -> StationPlatformLayoutInfo(
            stationKanji = "水戸",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(3, 6, 8).map { clampCar(it) }.distinct(),
            transferRecommendedCars = listOf(3, 6).map { clampCar(it) }.distinct(),
            elevatorCars = listOf(clampCar(5)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.STAIRS_ESCALATOR, "水郡線(1・2番線)・改札口", "Suigun Line / Exit", isTransfer = true),
                PlatformFacilityItem(clampCar(5), PlatformFacilityKind.ELEVATOR, "中央改札口EV", "Elevator"),
                PlatformFacilityItem(clampCar(6), PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・常磐線・水戸線・大洗鹿島線", "Jōban / Ōarai-Kashima Line", isTransfer = true),
                PlatformFacilityItem(clampCar(8), PlatformFacilityKind.STAIRS_ONLY, "東側連絡階段", "East Stairs")
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "3号車(水郡線) / 6号車(常磐線・水戸線・大洗鹿島線)",
            transferSummaryEn = "Car 3 (Suigun) / Car 6 (Jōban / Ōarai-Kashima)",
            exitSummaryJp = "${listOf(clampCar(3), clampCar(6)).distinct().joinToString("・")}号車 (北口・南口改札)",
            exitSummaryEn = "Car ${listOf(clampCar(3), clampCar(6)).distinct().joinToString(", ")} (Central Exit)"
        )
        "勝田" -> StationPlatformLayoutInfo(
            stationKanji = "勝田",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(3), clampCar(6)).distinct(),
            transferRecommendedCars = listOf(clampCar(3)).distinct(),
            elevatorCars = listOf(clampCar(5)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.STAIRS_ESCALATOR, "ひたちなか海浜鉄道湊線(1番線)・改札", "Minato Line / Exit", isTransfer = true),
                PlatformFacilityItem(clampCar(5), PlatformFacilityKind.ELEVATOR, "橋上改札EV", "Elevator"),
                PlatformFacilityItem(clampCar(6), PlatformFacilityKind.STAIRS_ESCALATOR, "東口・西口改札(階段・ES)", "East / West Exit")
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${clampCar(3)}号車 (ひたちなか海浜鉄道湊線 1番線)",
            transferSummaryEn = "Car ${clampCar(3)} (Hitachinaka Minato Line)",
            exitSummaryJp = "${listOf(clampCar(3), clampCar(6)).distinct().joinToString("・")}号車 (東口・西口改札)",
            exitSummaryEn = "Car ${listOf(clampCar(3), clampCar(6)).distinct().joinToString(", ")} (Exit)"
        )
        "友部" -> StationPlatformLayoutInfo(
            stationKanji = "友部",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(3), clampCar(6)).distinct(),
            transferRecommendedCars = listOf(clampCar(3), clampCar(6)).distinct(),
            elevatorCars = listOf(clampCar(4)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.STAIRS_ESCALATOR, "水戸線(3〜5番線)・常磐線乗換", "Mito / Jōban Line", isTransfer = true),
                PlatformFacilityItem(clampCar(4), PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(clampCar(6), PlatformFacilityKind.STAIRS_ESCALATOR, "北口・南口改札(階段・ES)", "Exit / Transfer", isTransfer = true)
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${listOf(clampCar(3), clampCar(6)).distinct().joinToString("・")}号車 (水戸線 笠間・下館・小山方面)",
            transferSummaryEn = "Car ${listOf(clampCar(3), clampCar(6)).distinct().joinToString(", ")} (Mito Line)",
            exitSummaryJp = "${listOf(clampCar(3), clampCar(6)).distinct().joinToString("・")}号車 (改札口)",
            exitSummaryEn = "Car ${listOf(clampCar(3), clampCar(6)).distinct().joinToString(", ")} (Exit)"
        )
        "土浦" -> StationPlatformLayoutInfo(
            stationKanji = "土浦",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(3), clampCar(6), clampCar(8)).distinct(),
            transferRecommendedCars = listOf(clampCar(6)),
            elevatorCars = listOf(clampCar(5)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.STAIRS_ONLY, "南側階段", "South Stairs"),
                PlatformFacilityItem(clampCar(5), PlatformFacilityKind.ELEVATOR, "プレイアトレ改札EV", "Elevator"),
                PlatformFacilityItem(clampCar(6), PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札(プレイアトレ土浦)・バス", "Central Exit / Bus", isTransfer = true),
                PlatformFacilityItem(clampCar(8), PlatformFacilityKind.STAIRS_ESCALATOR, "東口・西口連絡通路", "East / West Exit")
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${clampCar(6)}号車 (関東鉄道バス つくばセンター・霞ヶ浦方面)",
            transferSummaryEn = "Car ${clampCar(6)} (Bus Terminal)",
            exitSummaryJp = "${listOf(clampCar(6), clampCar(8)).distinct().joinToString("・")}号車 (西口・東口改札)",
            exitSummaryEn = "Car ${listOf(clampCar(6), clampCar(8)).distinct().joinToString(", ")} (Exit)"
        )
        "取手" -> StationPlatformLayoutInfo(
            stationKanji = "取手",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(3), clampCar(6), clampCar(8)).distinct(),
            transferRecommendedCars = listOf(clampCar(3), clampCar(6)).distinct(),
            elevatorCars = listOf(clampCar(5)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.STAIRS_ESCALATOR, "西口・関東鉄道常総線のりかえ", "Jōsō Line / West Exit", isTransfer = true),
                PlatformFacilityItem(clampCar(5), PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(clampCar(6), PlatformFacilityKind.STAIRS_ESCALATOR, "東口・常磐線各駅停車のりかえ", "Jōban Local / East Exit", isTransfer = true)
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${clampCar(3)}号車(関東鉄道常総線) / ${clampCar(6)}号車(常磐線)",
            transferSummaryEn = "Car ${clampCar(3)} (Jōsō Line) / Car ${clampCar(6)} (Jōban Line)",
            exitSummaryJp = "${listOf(clampCar(3), clampCar(6)).distinct().joinToString("・")}号車 (西口・東口改札)",
            exitSummaryEn = "Car ${listOf(clampCar(3), clampCar(6)).distinct().joinToString(", ")} (Exits)"
        )
        "守谷" -> StationPlatformLayoutInfo(
            stationKanji = "守谷",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(2), clampCar(4)).distinct(),
            transferRecommendedCars = listOf(clampCar(3), clampCar(4)).distinct(),
            elevatorCars = listOf(clampCar(3)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(2), PlatformFacilityKind.STAIRS_ESCALATOR, "中央改札・階段/ES", "Central Exit"),
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.ELEVATOR, "改札・乗換EV", "Elevator"),
                PlatformFacilityItem(clampCar(4), PlatformFacilityKind.STAIRS_ESCALATOR, "関東鉄道常総線のりかえ・中央改札", "Kantō Railway Jōsō Line", isTransfer = true)
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${clampCar(4)}号車 (2Fコンコース経由 関東鉄道常総線)",
            transferSummaryEn = "Car ${clampCar(4)} (Kantō Railway Jōsō Line)",
            exitSummaryJp = "${listOf(clampCar(2), clampCar(4)).distinct().joinToString("・")}号車 (中央改札口)",
            exitSummaryEn = "Car ${listOf(clampCar(2), clampCar(4)).distinct().joinToString(", ")} (Central Exit)"
        )
        "つくば" -> StationPlatformLayoutInfo(
            stationKanji = "つくば",
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(2), clampCar(5)).distinct(),
            transferRecommendedCars = listOf(clampCar(2), clampCar(5)).distinct(),
            elevatorCars = listOf(clampCar(3)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(2), PlatformFacilityKind.STAIRS_ESCALATOR, "改札口・つくばセンターバスターミナル", "Exit / Bus Terminal", isTransfer = true),
                PlatformFacilityItem(clampCar(3), PlatformFacilityKind.ELEVATOR, "改札口EV(A3・A4出口方面)", "Elevator"),
                PlatformFacilityItem(clampCar(5), PlatformFacilityKind.STAIRS_ESCALATOR, "改札口(階段・エスカレーター)", "Central Exit")
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = "${clampCar(2)}号車 (つくばセンター 筑波大学・筑波山バス)",
            transferSummaryEn = "Car ${clampCar(2)} (Tsukuba Center Bus Terminal)",
            exitSummaryJp = "${listOf(clampCar(2), clampCar(5)).distinct().joinToString("・")}号車 (中央改札口 A1〜A5出口)",
            exitSummaryEn = "Car ${listOf(clampCar(2), clampCar(5)).distinct().joinToString(", ")} (Central Exit)"
        )
        "下館", "鹿島神宮", "大洗" -> StationPlatformLayoutInfo(
            stationKanji = clean,
            isTerminalOrTransfer = true,
            stairsEscalatorCars = listOf(clampCar(1), clampCar(2)).distinct(),
            transferRecommendedCars = listOf(clampCar(1), clampCar(2)).distinct(),
            elevatorCars = listOf(clampCar(1)),
            facilities = listOf(
                PlatformFacilityItem(clampCar(1), PlatformFacilityKind.STAIRS_ESCALATOR, "改札口・他路線のりかえ", "Transfer / Exit", isTransfer = true),
                PlatformFacilityItem(clampCar(2), PlatformFacilityKind.ELEVATOR, "連絡通路・改札口", "Concourse / Exit")
            ).distinctBy { it.carNo to it.kind },
            transferSummaryJp = when (clean) {
                "下館" -> "${clampCar(1)}号車 (JR水戸線・関東鉄道常総線・真岡鐵道)"
                "鹿島神宮" -> "${clampCar(1)}号車 (JR鹿島線・大洗鹿島線 直通/乗換)"
                else -> "${clampCar(1)}号車 (アクアワールド大洗・大洗磯前神社バス)"
            },
            transferSummaryEn = "Car ${clampCar(1)} (Transfer / Exit)",
            exitSummaryJp = "${listOf(clampCar(1), clampCar(2)).distinct().joinToString("・")}号車 (改札口)",
            exitSummaryEn = "Car ${listOf(clampCar(1), clampCar(2)).distinct().joinToString(", ")} (Exit)"
        )
        else -> {
            // その他の駅の標準構造（1〜3両の短編成気動車・ローカル線から15両編成まで自然な号車位置を算出）
            val c1 = if (totalCars <= 2) 1 else (totalCars * 0.32f).roundToInt().coerceIn(1, (totalCars - 1).coerceAtLeast(1))
            val c2 = if (totalCars <= 1) 1 else if (totalCars <= 3) totalCars else (totalCars * 0.68f).roundToInt().coerceIn((c1 + 1).coerceAtMost(totalCars), totalCars)
            val ev = ((c1 + c2) / 2).coerceIn(1, totalCars)
            val transfers = resolveStationTransferBadges(clean, "")
            val isTerm = transfers.isNotEmpty()
            val trName = transfers.firstOrNull()?.nameJp ?: "他路線"
            StationPlatformLayoutInfo(
                stationKanji = clean,
                isTerminalOrTransfer = isTerm,
                stairsEscalatorCars = listOf(c1, c2).distinct(),
                transferRecommendedCars = if (isTerm) listOf(c1, c2).distinct() else emptyList(),
                elevatorCars = listOf(ev),
                facilities = listOf(
                    PlatformFacilityItem(
                        carNo = c1,
                        kind = PlatformFacilityKind.STAIRS_ESCALATOR,
                        labelJp = if (isTerm) "改札・${trName}のりかえ" else "改札口(階段・出口)",
                        labelEn = if (isTerm) "Transfer / Exit" else "Exit (Stairs/ES)",
                        isTransfer = isTerm
                    ),
                    PlatformFacilityItem(
                        carNo = ev,
                        kind = PlatformFacilityKind.ELEVATOR,
                        labelJp = "改札口EV・スロープ",
                        labelEn = "Elevator / Slope"
                    ),
                    PlatformFacilityItem(
                        carNo = c2,
                        kind = PlatformFacilityKind.STAIRS_ESCALATOR,
                        labelJp = "改札口(階段・出口)",
                        labelEn = "Exit",
                        isTransfer = false
                    )
                ).distinctBy { it.carNo to it.kind },
                transferSummaryJp = if (isTerm) "${listOf(c1, c2).distinct().joinToString("・")}号車 (${trName} 乗換)" else "",
                transferSummaryEn = if (isTerm) "Car ${listOf(c1, c2).distinct().joinToString(", ")} (Transfer)" else "",
                exitSummaryJp = "${listOf(c1, c2).distinct().joinToString("・")}号車 (改札口)",
                exitSummaryEn = "Car ${listOf(c1, c2).distinct().joinToString(", ")} (Exit)"
            )
        }
    }

    // 12両編成（中央線快速グリーン車連結編成など）の場合、中〜後方の号車位置(5号車以降)を12両実位置へスケーリング補正
    val scaleCarFor12 = { c: Int ->
        if (totalCars == 12 && lineName.contains("中央")) {
            when {
                c >= 9 -> (c + 2).coerceIn(1, 12)
                c >= 5 -> (c + 1).coerceIn(1, 12)
                else -> c.coerceIn(1, 12)
            }
        } else {
            clampCar(c)
        }
    }

    val scaledStairs = rawInfo.stairsEscalatorCars.map(scaleCarFor12).distinct()
    val scaledTransfer = rawInfo.transferRecommendedCars.map(scaleCarFor12).distinct()
    val scaledElevator = rawInfo.elevatorCars.map(scaleCarFor12).distinct()
    val scaledFacilities = rawInfo.facilities.map { it.copy(carNo = scaleCarFor12(it.carNo)) }

    val updatedExitJp = if (totalCars == 12 && lineName.contains("中央")) {
        "${scaledStairs.joinToString("・")}号車 (改札・階段/ES)"
    } else rawInfo.exitSummaryJp
    val updatedExitEn = if (totalCars == 12 && lineName.contains("中央")) {
        "Car ${scaledStairs.joinToString(", ")} (Exits)"
    } else rawInfo.exitSummaryEn

    return rawInfo.copy(
        stairsEscalatorCars = scaledStairs,
        transferRecommendedCars = scaledTransfer,
        elevatorCars = scaledElevator,
        facilities = scaledFacilities,
        exitSummaryJp = updatedExitJp,
        exitSummaryEn = updatedExitEn
    )
}

/**
 * 三菱セサミクロのウェーブ発光シェブロンを専用Canvas描画フェーズのみで駆動する軽量オーバーレイ。
 * 親路線図の60〜120fps再コンポーズを完全に防ぎ、省電力モード時は静的発光に切替える。
 */
@Composable
private fun SesamiWaveChevronOverlay(
    currentTrainSlotPos: Float,
    batterySaverMode: Boolean,
    modifier: Modifier = Modifier
) {
    val waveState = if (batterySaverMode) {
        null
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "chevronWave")
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "chevronWaveAnim"
        )
    }
    Canvas(modifier = modifier) {
        val slotW = size.width / 8f
        val slot0CenterX = size.width - slotW * 0.5f
        val cy = size.height / 2f
        val indicatorX = slot0CenterX - slotW * currentTrainSlotPos
        drawSesamiWaveChevrons(
            centerX = indicatorX,
            centerY = cy,
            barHeight = size.height,
            wavePhase = waveState?.value ?: 0.5f
        )
    }
}

/**
 * 三菱セサミクロ（埼京線E233-7000・東急5050系・東武60000/70000系）準拠:
 * 右→左へ進行方向に波打つように順次発光する3連赤白シェブロン `<<<` をCanvasに描画
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSesamiWaveChevrons(
    centerX: Float,
    centerY: Float,
    barHeight: Float,
    wavePhase: Float
) {
    val h = barHeight * 0.84f
    val halfH = h / 2f
    val chevW = 7.5.dp.toPx()
    val thickness = 4.6.dp.toPx()
    val spacing = 6.2.dp.toPx()

    // index 0 = 右端(後尾), 1 = 中央, 2 = 左端(先端) の順に光が進行方向へ流れる
    val offsets = floatArrayOf(spacing, 0f, -spacing)
    for (idx in 0..2) {
        val cx = centerX + offsets[idx]
        val path = Path().apply {
            moveTo(cx - chevW / 2f, centerY)
            lineTo(cx + chevW / 2f, centerY - halfH)
            lineTo(cx + chevW / 2f + thickness, centerY - halfH)
            lineTo(cx - chevW / 2f + thickness, centerY)
            lineTo(cx + chevW / 2f + thickness, centerY + halfH)
            lineTo(cx + chevW / 2f, centerY + halfH)
            close()
        }
        // 波のピーク位置を 0->1->2 と滑らかに走査
        val targetPeak = idx / 3f
        var dist = kotlin.math.abs(wavePhase - targetPeak)
        if (dist > 0.5f) dist = 1f - dist
        val glow = (1f - (dist / 0.38f)).coerceIn(0f, 1f)

        val fillColor = when (idx) {
            2 -> Color(
                red = 1f,
                green = (0.92f * glow + 0.22f * (1f - glow)).coerceIn(0f, 1f),
                blue = (0.92f * glow + 0.22f * (1f - glow)).coerceIn(0f, 1f),
                alpha = 0.96f
            )
            else -> Color(
                red = (0.98f * glow + 0.82f * (1f - glow)).coerceIn(0f, 1f),
                green = (0.28f * glow + 0.08f * (1f - glow)).coerceIn(0f, 1f),
                blue = (0.20f * glow + 0.08f * (1f - glow)).coerceIn(0f, 1f),
                alpha = 0.96f
            )
        }
        drawPath(path, color = Color.White, style = Stroke(width = 1.8.dp.toPx()))
        drawPath(path, color = fillColor)
    }
}

// ============================================================================
// GPS位置・時刻表に基づく鉄道走行状態リゾルバー
// ============================================================================

fun resolveTrainLcdState(
    trainLeg: RouteLeg,
    guidance: Guidance?,
    location: Location?,
    now: LocalDateTime,
    linePrefix: String,
    testPhaseOverride: TrainLcdPhase? = null,
    testStopIndexOverride: Int? = null,
    testProgressOverride: Float? = null
): TrainLcdResolvedState {
    val legStops = if (trainLeg.intermediateStops.size >= 2) {
        trainLeg.intermediateStops
    } else {
        listOf(trainLeg.fromName, trainLeg.toName)
    }

    val fullStops = if (trainLeg.tripRemainingStops.size > legStops.size) {
        trainLeg.tripRemainingStops
    } else {
        legStops
    }

    val fullKanas = if (trainLeg.tripRemainingKanas.size == fullStops.size) {
        trainLeg.tripRemainingKanas
    } else {
        trainLeg.stopKanas
    }

    val fullBaseMins = if (trainLeg.tripRemainingMinutes.size == fullStops.size) {
        trainLeg.tripRemainingMinutes
    } else if (trainLeg.stopArrMinutes.size == fullStops.size) {
        trainLeg.stopArrMinutes
    } else {
        val totalMin = if (trainLeg.depTime != null && trainLeg.arrTime != null) {
            Duration.between(trainLeg.depTime, trainLeg.arrTime).toMinutes().toInt().coerceAtLeast(legStops.size)
        } else {
            (fullStops.size - 1) * 2
        }
        fullStops.indices.map { idx ->
            if (idx == 0) 0 else ((idx.toDouble() / (legStops.size - 1).coerceAtLeast(1)) * totalMin).roundToInt().coerceAtLeast(idx * 2)
        }
    }

    val coords = trainLeg.stopCoords
    val alightIdx = (legStops.size - 1).coerceAtLeast(1)

    // GPS位置から現在の区間 [prevIdx, nextIdx] と進行度・フェーズを判定
    var resolvedPhase = TrainLcdPhase.NEXT_STATION
    var prevIdx = 0
    var targetIdx = 1.coerceAtMost(fullStops.lastIndex)
    var segProgress = 0.35f
    var gpsMatched = false

    // トンネル区間での古いGPS位置フリーズ防止: 5秒以上経過した古い実測GPSは破棄し、自律航法またはダイヤ推測へフォールバック
    val isLocationStale = location != null && location.time > 0L &&
        (System.currentTimeMillis() - location.time > 5000L) &&
        location.provider != "transit_dead_reckoning" &&
        location.provider != "lcd_test"

    val effectiveLocation = if (isLocationStale) null else location

    if (effectiveLocation != null && coords.size >= 2) {
        val lat = effectiveLocation.latitude
        val lon = effectiveLocation.longitude
        val stationDists = coords.map { (sLat, sLon) -> calcDistanceMeters(lat, lon, sLat, sLon) }

        // 各駅間セグメントへの垂線距離と射影パラメータ t in [0, 1] を計算
        var bestSeg = 0
        var bestSegDist = Double.MAX_VALUE
        var bestT = 0.0

        for (i in 0 until coords.size - 1) {
            val (lat1, lon1) = coords[i]
            val (lat2, lon2) = coords[i + 1]
            val cosLat = cos(Math.toRadians(lat1))
            val ax = 0.0
            val ay = 0.0
            val bx = (lon2 - lon1) * cosLat * 111320.0
            val by = (lat2 - lat1) * 110540.0
            val px = (lon - lon1) * cosLat * 111320.0
            val py = (lat - lat1) * 110540.0

            val abLenSq = bx * bx + by * by
            val t = if (abLenSq > 1.0) {
                ((px * bx + py * by) / abLenSq).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val projX = ax + t * bx
            val projY = ay + t * by
            val perpDist = hypot(px - projX, py - projY)

            if (perpDist < bestSegDist) {
                bestSegDist = perpDist
                bestSeg = i
                bestT = t
            }
        }

        if (bestSegDist <= 2500.0) {
            gpsMatched = true
            val dPrev = stationDists[bestSeg]
            val dNext = stationDists[bestSeg + 1]
            val isWaitingGuidance = guidance?.kind == GuidanceKind.WAIT

            if (bestSeg == 0 && dPrev <= 150) {
                val beforeDep = isWaitingGuidance ||
                    (trainLeg.depTime != null && now.isBefore(trainLeg.depTime.plusSeconds(15))) ||
                    bestT < 0.08
                if (beforeDep) {
                    resolvedPhase = TrainLcdPhase.BEFORE_DEPARTURE
                    prevIdx = 0
                    targetIdx = 1.coerceAtMost(fullStops.lastIndex)
                    segProgress = 0f
                } else {
                    resolvedPhase = TrainLcdPhase.NEXT_STATION
                    prevIdx = 0
                    targetIdx = 1.coerceAtMost(fullStops.lastIndex)
                    segProgress = bestT.toFloat().coerceIn(0.15f, 0.7f)
                }
            } else if (dNext <= 135) {
                // 次の駅に到着・停車中 ("ただいま")
                resolvedPhase = TrainLcdPhase.STOPPING_AT
                prevIdx = (bestSeg + 1).coerceAtMost(fullStops.lastIndex)
                targetIdx = prevIdx
                segProgress = 0f
            } else if (bestSeg >= 1 && dPrev <= 135) {
                // 前の駅に停車中 ("ただいま")
                resolvedPhase = TrainLcdPhase.STOPPING_AT
                prevIdx = bestSeg
                targetIdx = bestSeg
                segProgress = 0f
            } else if (dNext <= 480 || (bestT >= 0.74 && dNext <= 850)) {
                // 次の駅に接近中 ("まもなく")
                resolvedPhase = TrainLcdPhase.ARRIVING_AT
                prevIdx = bestSeg
                targetIdx = (bestSeg + 1).coerceAtMost(fullStops.lastIndex)
                segProgress = bestT.toFloat().coerceIn(0.75f, 0.95f)
            } else {
                // 駅間を走行中 ("次は")
                resolvedPhase = TrainLcdPhase.NEXT_STATION
                prevIdx = bestSeg
                targetIdx = (bestSeg + 1).coerceAtMost(fullStops.lastIndex)
                segProgress = bestT.toFloat().coerceIn(0.18f, 0.72f)
            }
        }
    }

    // GPSがルート外または未取得の場合は時刻表と現在時刻から精密に特定
    if (!gpsMatched) {
        val depTime = trainLeg.depTime
        if (guidance?.kind == GuidanceKind.WAIT || (depTime != null && now.isBefore(depTime))) {
            resolvedPhase = TrainLcdPhase.BEFORE_DEPARTURE
            prevIdx = 0
            targetIdx = 1.coerceAtMost(fullStops.lastIndex)
            segProgress = 0f
        } else if (depTime != null && fullStops.size >= 2) {
            val elapsedSec = Duration.between(depTime, now).seconds.coerceAtLeast(0L)
            val stopSecs = fullBaseMins.map { it * 60L }
            var foundSeg = 0
            for (i in 0 until (legStops.size - 1).coerceAtLeast(1)) {
                val s0 = stopSecs.getOrElse(i) { i * 120L }
                val s1 = stopSecs.getOrElse(i + 1) { (i + 1) * 120L }.coerceAtLeast(s0 + 60L)
                if (elapsedSec <= s1 || i == legStops.size - 2) {
                    foundSeg = i
                    val segDur = (s1 - s0).coerceAtLeast(60L)
                    val inSeg = (elapsedSec - s0).coerceIn(0L, segDur)
                    val ratio = (inSeg.toFloat() / segDur.toFloat()).coerceIn(0f, 1f)

                    when {
                        foundSeg == 0 && inSeg <= 15L -> {
                            resolvedPhase = TrainLcdPhase.BEFORE_DEPARTURE
                            prevIdx = 0
                            targetIdx = 1
                            segProgress = 0f
                        }
                        inSeg <= 20L && foundSeg >= 1 -> {
                            resolvedPhase = TrainLcdPhase.STOPPING_AT
                            prevIdx = foundSeg
                            targetIdx = foundSeg
                            segProgress = 0f
                        }
                        segDur - inSeg <= 20L -> {
                            resolvedPhase = TrainLcdPhase.STOPPING_AT
                            prevIdx = foundSeg + 1
                            targetIdx = foundSeg + 1
                            segProgress = 0f
                        }
                        segDur - inSeg <= 50L || ratio >= 0.76f -> {
                            resolvedPhase = TrainLcdPhase.ARRIVING_AT
                            prevIdx = foundSeg
                            targetIdx = foundSeg + 1
                            segProgress = ratio
                        }
                        else -> {
                            resolvedPhase = TrainLcdPhase.NEXT_STATION
                            prevIdx = foundSeg
                            targetIdx = foundSeg + 1
                            segProgress = ratio
                        }
                    }
                    break
                }
            }
        }
    }

    // テスト用モードのオーバーライドが指定されている場合は優先適用
    if (testPhaseOverride != null || testStopIndexOverride != null) {
        val ovPhase = testPhaseOverride ?: resolvedPhase
        resolvedPhase = ovPhase
        // 実際の乗車区間(legStops)の降車駅インデックスを上限とすることで、
        // 高尾〜西八王子のような短区間ナビ中に直通列車の先方駅（吉祥寺など）へ飛んでしまうのを防止する
        val maxLegIdx = (legStops.size - 1).coerceAtLeast(1)
        val reqIdx = (testStopIndexOverride ?: targetIdx).coerceIn(1, maxLegIdx)
        when (ovPhase) {
            TrainLcdPhase.BEFORE_DEPARTURE -> {
                prevIdx = 0
                targetIdx = 1.coerceAtMost(maxLegIdx)
                segProgress = 0f
            }
            TrainLcdPhase.STOPPING_AT -> {
                prevIdx = reqIdx
                targetIdx = reqIdx
                segProgress = 0f
            }
            TrainLcdPhase.STATION_TRANSFER -> {
                // 乗換案内モード時は必ず今回の乗車区間の降車駅（乗換駅 = alightIdx）を対象にする
                prevIdx = alightIdx.coerceIn(1, maxLegIdx)
                targetIdx = prevIdx
                segProgress = 0f
            }
            TrainLcdPhase.ARRIVING_AT -> {
                prevIdx = (reqIdx - 1).coerceAtLeast(0)
                targetIdx = reqIdx
                segProgress = testProgressOverride ?: 0.82f
            }
            TrainLcdPhase.NEXT_STATION -> {
                prevIdx = (reqIdx - 1).coerceAtLeast(0)
                targetIdx = reqIdx
                segProgress = testProgressOverride ?: 0.42f
            }
        }
    }

    // 現在位置からの経過分数を差し引き、各駅までの残り所要分数を算出
    val prevBaseMin = fullBaseMins.getOrElse(prevIdx) { prevIdx * 2 }
    val nextBaseMin = fullBaseMins.getOrElse(targetIdx) { prevBaseMin + 2 }
    val currentElapsedMin = prevBaseMin + ((nextBaseMin - prevBaseMin) * segProgress).roundToInt()

    // 駅ナンバリングの連番基準を解決
    val firstStDigits = resolveStationNumberDigits(linePrefix, fullStops.first(), fallbackNum = 26).toIntOrNull() ?: 26
    val secondStDigits = if (fullStops.size >= 2) {
        resolveStationNumberDigits(linePrefix, fullStops[1], fallbackNum = (firstStDigits - 1).coerceAtLeast(1)).toIntOrNull()
            ?: (firstStDigits - 1)
    } else firstStDigits - 1
    val stepDir = if (secondStDigits < firstStDigits) -1 else 1
    val rinkaiSet = setOf("新木場", "東雲", "国際展示場", "東京テレポート", "天王洲アイル", "品川シーサイド", "大井町")

    // 停車駅リストを展開し、快速・特快・特急などで通過する中間駅（isPassStation = true）を路線順に自動挿入
    // ※ ヘッダー案内（次は / まもなく / ただいま）の対象となる prevStopIndex / targetStopIndex は必ず停車駅のみを指す
    val stopItems = ArrayList<TrainLcdStopItem>()
    val expandedIndexForStop = IntArray(fullStops.size)

    for (idx in fullStops.indices) {
        val rawName = fullStops[idx]
        val kanji = cleanStationKanjiKey(rawName)
        val rawKana = fullKanas.getOrElse(idx) { "" }
        val hiragana = resolveStationHiragana(kanji, rawKana)
        val romaji = resolveStationRomaji(kanji, hiragana)
        val (effectivePrefix, _, digits) = resolveEffectiveLcdStopNumbering(
            linePrefix = linePrefix,
            lineColor = Color.Unspecified,
            stationKanji = kanji
        )
        val stCode = if (effectivePrefix.isNotBlank() && digits.isNotBlank()) "$effectivePrefix-$digits" else ""
        val rawMin = fullBaseMins.getOrElse(idx) { idx * 2 } - currentElapsedMin
        val minFromNow = if (idx <= prevIdx) 0 else rawMin.coerceAtLeast(idx - prevIdx)

        expandedIndexForStop[idx] = stopItems.size
        stopItems.add(
            TrainLcdStopItem(
                index = stopItems.size,
                kanji = kanji,
                hiragana = hiragana,
                romaji = romaji,
                stationNumberCode = stCode,
                stationNumberDigits = digits,
                minutesFromNow = minFromNow,
                isAlightStation = (idx == alightIdx),
                isPassStation = false,
                transferLines = resolveStationTransferBadges(kanji, effectivePrefix.ifBlank { linePrefix })
            )
        )

        // 次の停車駅との間に通過駅がある場合は薄字表示用（isPassStation = true）として挿入
        if (idx < fullStops.lastIndex) {
            val nextKanji = cleanStationKanjiKey(fullStops[idx + 1])
            val passLookupKey = if (effectivePrefix.isNotBlank()) effectivePrefix else if (linePrefix.isNotBlank()) linePrefix else trainLeg.lineName
            val passStations = findIntermediatePassStations(passLookupKey, kanji, nextKanji)
            for ((passKanji, passCodeOrDigits) in passStations) {
                val passHira = resolveStationHiragana(passKanji, "")
                val passRomaji = resolveStationRomaji(passKanji, passHira)
                val (passPrefix, passDigits) = if (passCodeOrDigits.contains("-")) {
                    val parts = passCodeOrDigits.split("-", limit = 2)
                    parts[0] to parts[1]
                } else {
                    val (resolvedPassPfx, _, resolvedPassDigits) = resolveEffectiveLcdStopNumbering(
                        linePrefix = linePrefix,
                        lineColor = Color.Unspecified,
                        stationKanji = passKanji
                    )
                    resolvedPassPfx to resolvedPassDigits.ifBlank { passCodeOrDigits }
                }
                val passCode = if (passPrefix.isNotBlank() && passDigits.isNotBlank()) "$passPrefix-$passDigits" else ""
                stopItems.add(
                    TrainLcdStopItem(
                        index = stopItems.size,
                        kanji = passKanji,
                        hiragana = passHira,
                        romaji = passRomaji,
                        stationNumberCode = passCode,
                        stationNumberDigits = passDigits,
                        minutesFromNow = 0,
                        isAlightStation = false,
                        isPassStation = true,
                        transferLines = emptyList()
                    )
                )
            }
        }
    }

    val expandedPrevIdx = expandedIndexForStop.getOrElse(prevIdx) { 0 }
    val expandedTargetIdx = expandedIndexForStop.getOrElse(targetIdx) { stopItems.lastIndex.coerceAtLeast(0) }
    val expandedAlightIdx = expandedIndexForStop.getOrElse(alightIdx) { stopItems.lastIndex.coerceAtLeast(0) }

    return TrainLcdResolvedState(
        phase = resolvedPhase,
        prevStopIndex = expandedPrevIdx,
        targetStopIndex = expandedTargetIdx,
        segmentProgress = segProgress,
        allStops = stopItems,
        alightStopIndex = expandedAlightIdx
    )
}

private data class PassingTrackCorridor(
    val prefixes: Set<String>,
    val primaryPrefix: String,
    val stations: List<String>
)

// 私鉄・直通系統の線路トポロジー順（分岐・直通境界・飛び番を正確に通過駅展開するための定義）
private val passingStationTrackCorridors: List<PassingTrackCorridor> by lazy {
    val tobuSkytreeBody = listOf(
        "曳舟", "東向島", "鐘ヶ淵", "堀切", "牛田", "北千住", "小菅", "五反野", "梅島",
        "西新井", "竹ノ塚", "谷塚", "草加", "獨協大学前", "新田", "蒲生", "新越谷", "越谷",
        "北越谷", "大袋", "せんげん台", "武里", "一ノ割", "春日部", "北春日部", "姫宮", "東武動物公園"
    )
    val tobuIsesakiNorth = listOf(
        "和戸", "久喜", "鷲宮", "花崎", "加須", "南羽生", "羽生", "川俣", "茂林寺前", "館林",
        "多々良", "県", "福居", "東武和泉", "足利市", "野州山辺", "韮川", "太田", "細谷",
        "木崎", "世良田", "境町", "剛志", "新伊勢崎", "伊勢崎"
    )
    val tobuNikkoNorth = listOf(
        "杉戸高野台", "幸手", "南栗橋", "栗橋", "新古河", "柳生", "板倉東洋大前", "藤岡", "静和",
        "新大平下", "栃木", "新栃木", "合戦場", "家中", "東武金崎", "楡木", "樅山", "新鹿沼",
        "北鹿沼", "板荷", "下小代", "明神", "下今市", "上今市", "東武日光"
    )
    val keioMainToChofu = listOf(
        "新宿", "笹塚", "代田橋", "明大前", "下高井戸", "桜上水", "上北沢", "八幡山",
        "芦花公園", "千歳烏山", "仙川", "つつじヶ丘", "柴崎", "国領", "布田", "調布"
    )
    val keioChofuToKitano = listOf(
        "西調布", "飛田給", "武蔵野台", "多磨霊園", "東府中", "府中", "分倍河原", "中河原",
        "聖蹟桜ヶ丘", "百草園", "高幡不動", "南平", "平山城址公園", "長沼", "北野"
    )
    val odakyuToShinyuri = listOf(
        "新宿", "南新宿", "参宮橋", "代々木八幡", "代々木上原", "東北沢", "下北沢", "世田谷代田",
        "梅ヶ丘", "豪徳寺", "経堂", "千歳船橋", "祖師ヶ谷大蔵", "成城学園前", "喜多見", "狛江",
        "和泉多摩川", "登戸", "向ヶ丘遊園", "生田", "読売ランド前", "百合ヶ丘", "新百合ヶ丘"
    )
    val odakyuShinyuriToSagamiOno = listOf(
        "柿生", "鶴川", "玉川学園前", "町田", "相模大野"
    )
    val seibuShinjukuToKodaira = listOf(
        "西武新宿", "高田馬場", "下落合", "中井", "新井薬師前", "沼袋", "野方", "都立家政",
        "鷺ノ宮", "下井草", "井荻", "上井草", "上石神井", "武蔵関", "東伏見", "西武柳沢",
        "田無", "花小金井", "小平"
    )
    val keikyuMainToKamata = listOf(
        "泉岳寺", "品川", "北品川", "新馬場", "青物横丁", "鮫洲", "立会川", "大森海岸",
        "平和島", "大森町", "梅屋敷", "京急蒲田"
    )
    val keikyuKamataToHorinouchi = listOf(
        "雑色", "六郷土手", "京急川崎", "八丁畷", "鶴見市場", "京急鶴見", "花月総持寺", "生麦",
        "京急新子安", "子安", "神奈川新町", "京急東神奈川", "神奈川", "横浜", "戸部", "日ノ出町",
        "黄金町", "南太田", "井土ヶ谷", "弘明寺", "上大岡", "屏風浦", "杉田", "京急富岡",
        "能見台", "金沢文庫", "金沢八景", "追浜", "京急田浦", "安針塚", "逸見", "汐入",
        "横須賀中央", "県立大学", "堀ノ内"
    )
    val keikyuAirportBranch = listOf(
        "糀谷", "大鳥居", "穴守稲荷", "天空橋", "羽田空港第3ターミナル", "羽田空港第1・第2ターミナル"
    )
    val keiseiOshiageToTakasago = listOf(
        "押上", "京成曳舟", "八広", "四ツ木", "京成立石", "青砥", "京成高砂"
    )
    val keiseiTakasagoToNarita = listOf(
        "京成小岩", "江戸川", "国府台", "市川真間", "菅野", "京成八幡", "鬼越", "京成中山",
        "東中山", "京成西船", "海神", "京成船橋", "大神宮下", "船橋競馬場", "谷津", "京成津田沼",
        "京成大久保", "実籾", "八千代台", "京成大和田", "勝田台", "志津", "ユーカリが丘",
        "京成臼井", "京成佐倉", "大佐倉", "京成酒々井", "宗吾参道", "公津の杜", "京成成田",
        "空港第2ビル", "成田空港"
    )
    val keiseiSkyAccessFromTakasago = listOf(
        "新柴又", "矢切", "北国分", "秋山", "東松戸", "松飛台", "大町", "新鎌ヶ谷",
        "西白井", "白井", "小室", "千葉ニュータウン中央", "印西牧の原", "印旛日本医大",
        "成田湯川", "空港第2ビル", "成田空港"
    )

    listOf(
        // === 東武鉄道 ===
        // 東武スカイツリーライン〜伊勢崎線（浅草発着：押上は支線なので含めない）
        PassingTrackCorridor(
            setOf("TS", "TI"), "TS",
            listOf("浅草", "とうきょうスカイツリー") + tobuSkytreeBody + tobuIsesakiNorth
        ),
        // 東武スカイツリーライン〜日光線（浅草発着：スペーシア・リバティ等）
        PassingTrackCorridor(
            setOf("TS", "TN"), "TS",
            listOf("浅草", "とうきょうスカイツリー") + tobuSkytreeBody + tobuNikkoNorth
        ),
        // 東武押上〜スカイツリーライン〜伊勢崎線（半蔵門線直通 久喜行等）
        PassingTrackCorridor(
            setOf("TS", "TI", "Z"), "TS",
            listOf("押上") + tobuSkytreeBody + tobuIsesakiNorth
        ),
        // 東武押上〜スカイツリーライン〜日光線（半蔵門線直通 南栗橋行等）
        PassingTrackCorridor(
            setOf("TS", "TN", "Z"), "TS",
            listOf("押上") + tobuSkytreeBody + tobuNikkoNorth
        ),
        // 東武鬼怒川線
        PassingTrackCorridor(
            setOf("TN", "TS"), "TN",
            listOf("下今市", "大谷向", "大桑", "新高徳", "小佐越", "東武ワールドスクウェア", "鬼怒川温泉", "鬼怒川公園", "新藤原")
        ),
        // 東武宇都宮線
        PassingTrackCorridor(
            setOf("TN"), "TN",
            listOf("新栃木", "野州平川", "野州大塚", "壬生", "おもちゃのまち", "国谷", "獨協医大前", "安塚", "西川田", "江曽島", "東武宇都宮")
        ),
        // 東武桐生線
        PassingTrackCorridor(
            setOf("TI", "TS"), "TI",
            listOf("太田", "三枚橋", "治良門橋", "藪塚", "阿左美", "新桐生", "相老", "新里", "赤城")
        ),
        // 東武佐野線
        PassingTrackCorridor(
            setOf("TI", "TS"), "TI",
            listOf("館林", "渡瀬", "田島", "佐野市", "佐野", "堀米", "吉水", "田沼", "多田", "葛生")
        ),
        // 東武東上線（池袋〜寄居）
        PassingTrackCorridor(
            setOf("TJ", "F", "Y"), "TJ",
            listOf(
                "池袋", "北池袋", "下板橋", "大山", "中板橋", "ときわ台", "上板橋", "東武練馬", "下赤塚", "成増",
                "和光市", "朝霞", "朝霞台", "志木", "柳瀬川", "みずほ台", "鶴瀬", "ふじみ野", "上福岡", "新河岸",
                "川越", "川越市", "霞ヶ関", "鶴ヶ島", "若葉", "坂戸", "北坂戸", "高坂", "東松山", "森林公園",
                "つきのわ", "武蔵嵐山", "小川町", "東武竹沢", "みなみ寄居", "男衾", "鉢形", "玉淀", "寄居"
            )
        ),
        // 東武越生線
        PassingTrackCorridor(
            setOf("TJ"), "TJ",
            listOf("坂戸", "一本松", "西大家", "川角", "武州長瀬", "東毛呂", "武州唐沢", "越生")
        ),
        // 東武アーバンパークライン（野田線）
        PassingTrackCorridor(
            setOf("TD"), "TD",
            listOf(
                "大宮", "北大宮", "大宮公園", "大和田", "七里", "岩槻", "東岩槻", "豊春", "八木崎", "春日部",
                "藤の牛島", "南桜井", "川間", "七光台", "清水公園", "愛宕", "野田市", "梅郷", "運河", "江戸川台",
                "初石", "流山おおたかの森", "豊四季", "柏", "新柏", "増尾", "逆井", "高柳", "六実", "新鎌ヶ谷",
                "鎌ヶ谷", "馬込沢", "塚田", "新船橋", "船橋"
            )
        ),

        // === 西武鉄道 ===
        PassingTrackCorridor(
            setOf("SI", "F", "Y"), "SI",
            listOf(
                "池袋", "椎名町", "東長崎", "江古田", "桜台", "練馬", "中村橋", "富士見台", "練馬高野台", "石神井公園",
                "大泉学園", "保谷", "ひばりヶ丘", "東久留米", "清瀬", "秋津", "所沢", "西所沢", "小手指", "狭山ヶ丘",
                "武蔵藤沢", "稲荷山公園", "入間市", "仏子", "元加治", "飯能", "東飯能", "高麗", "武蔵横手", "東吾野",
                "吾野", "西吾野", "正丸", "芦ヶ久保", "横瀬", "西武秩父"
            )
        ),
        PassingTrackCorridor(
            setOf("SI", "F", "Y"), "SI",
            listOf(
                "小竹向原", "新桜台", "練馬", "中村橋", "富士見台", "練馬高野台", "石神井公園",
                "大泉学園", "保谷", "ひばりヶ丘", "東久留米", "清瀬", "秋津", "所沢", "西所沢", "小手指",
                "狭山ヶ丘", "武蔵藤沢", "稲荷山公園", "入間市", "仏子", "元加治", "飯能"
            )
        ),
        PassingTrackCorridor(
            setOf("SS"), "SS",
            seibuShinjukuToKodaira + listOf("久米川", "東村山", "所沢", "航空公園", "新所沢", "入曽", "狭山市", "新狭山", "南大塚", "本川越")
        ),
        PassingTrackCorridor(
            setOf("SS"), "SS",
            seibuShinjukuToKodaira + listOf("萩山", "小川", "東大和市", "玉川上水", "武蔵砂川", "西武立川", "拝島")
        ),

        // === 京王電鉄 ===
        PassingTrackCorridor(
            setOf("KO"), "KO",
            keioMainToChofu + keioChofuToKitano + listOf("京王八王子")
        ),
        PassingTrackCorridor(
            setOf("KO", "S"), "KO",
            listOf("新宿", "初台", "幡ヶ谷") + keioMainToChofu.drop(1) + listOf(
                "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台",
                "京王永山", "京王多摩センター", "京王堀之内", "南大沢", "多摩境", "橋本"
            )
        ),
        PassingTrackCorridor(
            setOf("KO"), "KO",
            keioMainToChofu + listOf(
                "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台",
                "京王永山", "京王多摩センター", "京王堀之内", "南大沢", "多摩境", "橋本"
            )
        ),
        PassingTrackCorridor(
            setOf("KO"), "KO",
            keioMainToChofu + keioChofuToKitano + listOf("京王片倉", "山田", "めじろ台", "狭間", "高尾", "高尾山口")
        ),

        // === 小田急電鉄 ===
        PassingTrackCorridor(
            setOf("OH", "OE", "C"), "OE",
            odakyuToShinyuri + odakyuShinyuriToSagamiOno + listOf(
                "東林間", "中央林間", "南林間", "鶴間", "大和", "桜ヶ丘", "高座渋谷", "長後",
                "湘南台", "六会日大前", "善行", "藤沢本町", "藤沢", "本鵠沼", "鵠沼海岸", "片瀬江ノ島"
            )
        ),
        PassingTrackCorridor(
            setOf("OH", "OT", "C"), "OT",
            odakyuToShinyuri + listOf("五月台", "栗平", "黒川", "はるひ野", "小田急永山", "小田急多摩センター", "唐木田")
        ),

        // === 東急電鉄 ===
        PassingTrackCorridor(
            setOf("TY", "SH", "F"), "TY",
            listOf(
                "渋谷", "代官山", "中目黒", "祐天寺", "学芸大学", "都立大学", "自由が丘", "田園調布",
                "多摩川", "新丸子", "武蔵小杉", "元住吉", "日吉", "新綱島", "新横浜"
            )
        ),
        PassingTrackCorridor(
            setOf("MG", "SH", "N", "I"), "MG",
            listOf(
                "目黒", "不動前", "武蔵小山", "西小山", "洗足", "大岡山", "奥沢", "田園調布",
                "多摩川", "新丸子", "武蔵小杉", "元住吉", "日吉", "新綱島", "新横浜"
            )
        ),

        // === 相鉄 ===
        PassingTrackCorridor(
            setOf("SO"), "SO",
            listOf(
                "横浜", "平沼橋", "西横浜", "天王町", "星川", "和田町", "上星川", "西谷", "鶴ヶ峰",
                "二俣川", "希望ヶ丘", "三ツ境", "瀬谷", "大和", "相模大塚", "さがみ野", "かしわ台", "海老名"
            )
        ),
        PassingTrackCorridor(
            setOf("SO"), "SO",
            listOf(
                "横浜", "平沼橋", "西横浜", "天王町", "星川", "和田町", "上星川", "西谷", "鶴ヶ峰",
                "二俣川", "南万騎が原", "緑園都市", "弥生台", "いずみ野", "いずみ中央", "ゆめが丘", "湘南台"
            )
        ),
        PassingTrackCorridor(
            setOf("SO", "SH", "JA"), "SO",
            listOf(
                "海老名", "かしわ台", "さがみ野", "相模大塚", "大和", "瀬谷", "三ツ境", "希望ヶ丘",
                "二俣川", "鶴ヶ峰", "西谷", "羽沢横浜国大", "新横浜"
            )
        ),

        // === 京急 ===
        PassingTrackCorridor(
            setOf("KK", "A"), "KK",
            keikyuMainToKamata + keikyuKamataToHorinouchi + listOf("京急大津", "馬堀海岸", "浦賀")
        ),
        PassingTrackCorridor(
            setOf("KK", "A"), "KK",
            keikyuMainToKamata + keikyuKamataToHorinouchi + listOf(
                "新大津", "北久里浜", "京急久里浜", "YRP野比", "京急長沢", "津久井浜", "三浦海岸", "三崎口"
            )
        ),
        PassingTrackCorridor(
            setOf("KK", "A"), "KK",
            keikyuMainToKamata + keikyuAirportBranch
        ),
        PassingTrackCorridor(
            setOf("KK"), "KK",
            keikyuKamataToHorinouchi.reversed() + listOf("京急蒲田") + keikyuAirportBranch
        ),
        PassingTrackCorridor(
            setOf("KK"), "KK",
            listOf("金沢文庫", "金沢八景", "六浦", "神武寺", "逗子・葉山")
        ),

        // === 京成 ===
        PassingTrackCorridor(
            setOf("KS"), "KS",
            listOf("京成上野", "日暮里", "新三河島", "町屋", "千住大橋", "京成関屋", "堀切菖蒲園", "お花茶屋", "青砥", "京成高砂") +
                keiseiTakasagoToNarita
        ),
        PassingTrackCorridor(
            setOf("KS", "A"), "KS",
            keiseiOshiageToTakasago + keiseiTakasagoToNarita
        ),
        PassingTrackCorridor(
            setOf("KS", "A"), "KS",
            keiseiOshiageToTakasago + keiseiSkyAccessFromTakasago
        ),
        PassingTrackCorridor(
            setOf("KS"), "KS",
            listOf("京成上野", "日暮里", "新三河島", "町屋", "千住大橋", "京成関屋", "堀切菖蒲園", "お花茶屋", "青砥", "京成高砂") +
                keiseiSkyAccessFromTakasago
        ),

        // === JR中央線〜青梅線直通（青梅特快等） ===
        PassingTrackCorridor(
            setOf("JC", "CO"), "JC",
            listOf(
                "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ヶ谷", "荻窪", "西荻窪",
                "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川",
                "西立川", "東中神", "中神", "昭島", "拝島", "牛浜", "福生", "羽村", "小作", "河辺",
                "東青梅", "青梅", "宮ノ平", "日向和田", "石神前", "二俣尾", "軍畑", "沢井", "御嶽",
                "川井", "古里", "鳩ノ巣", "白丸", "奥多摩"
            )
        ),

        // === JR東日本 中央本線（東京〜高尾〜大月〜甲府〜小淵沢：特急あずさ・かいじ・富士回遊・普通） ===
        PassingTrackCorridor(
            setOf("CO", "JC"), "CO",
            listOf(
                "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ヶ谷", "荻窪", "西荻窪",
                "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川",
                "日野", "豊田", "八王子", "西八王子", "高尾",
                "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢", "猿橋", "大月",
                "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市", "春日居町",
                "石和温泉", "酒折", "甲府", "竜王", "塩崎", "韮崎", "新府", "穴山", "日野春", "長坂", "小淵沢"
            )
        ),

        // === JR東海 東海道本線（熱海〜静岡〜浜松〜豊橋：ホームライナー・サンライズ・普通） ===
        PassingTrackCorridor(
            setOf("CA", "JT"), "CA",
            listOf(
                "熱海", "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
                "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川", "用宗",
                "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川", "愛野", "袋井",
                "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪", "弁天島", "新居町", "鷲津",
                "新所原", "二川", "豊橋"
            )
        )
    )
}

private fun normalizePassMatchKey(raw: String): String =
    cleanStationKanjiKey(raw).replace('ケ', 'ヶ')

private fun resolveStationNumberForPassStation(
    preferredPrefixes: List<String>,
    stationName: String
): String {
    val clean = cleanStationKanjiKey(stationName)
    val alt1 = clean.replace('ヶ', 'ケ')
    val alt2 = clean.replace('ケ', 'ヶ')
    for (pfx in preferredPrefixes) {
        if (pfx == "JOSO") return ""
        val map = stationNumberExactMap[pfx] ?: continue
        val num = map[clean] ?: map[alt1] ?: map[alt2] ?: continue
        if (pfx == "JJ" && num !in 1..10) return ""
        return "$pfx-${String.format("%02d", num)}"
    }
    return ""
}

private fun resolvePreferredPrefixesForPassLookup(linePrefixOrName: String): List<String> {
    val key = linePrefixOrName.trim()
    if (key.isEmpty()) return emptyList()
    if (stationNumberExactMap.containsKey(key)) {
        return when (key) {
            "CO" -> listOf("CO", "JC")
            "JC" -> listOf("JC", "CO")
            "CA" -> listOf("CA", "JT")
            "JT" -> listOf("JT", "CA")
            "TS" -> listOf("TS", "TI", "TN")
            "TI" -> listOf("TI", "TS")
            "TN" -> listOf("TN", "TS")
            "OH" -> listOf("OH", "OE", "OT")
            "OE" -> listOf("OE", "OH")
            "OT" -> listOf("OT", "OH")
            "TY" -> listOf("TY", "SH")
            "MG" -> listOf("MG", "SH")
            "SH" -> listOf("SH", "TY", "MG", "SO")
            "SO" -> listOf("SO", "SH")
            else -> listOf(key)
        }
    }
    return when {
        key == "CO" -> listOf("JC")
        key == "JS" -> listOf("JT", "JA", "JO")
        key.contains("常総") -> listOf("JOSO")
        key.contains("東上") || key.contains("越生") -> listOf("TJ")
        key.contains("アーバン") || key.contains("野田") -> listOf("TD")
        key.contains("スカイツリ") || key.contains("亀戸") || key.contains("大師") -> listOf("TS", "TI", "TN")
        key.contains("伊勢崎") || key.contains("佐野") || key.contains("小泉") || key.contains("桐生") -> listOf("TI", "TS")
        key.contains("日光") || key.contains("鬼怒川") -> listOf("TN", "TS")
        key.contains("東武") -> listOf("TS", "TI", "TN", "TJ", "TD")
        key.contains("西武池袋") || key.contains("西武秩父") || key.contains("西武有楽町") || key.contains("池袋線") -> listOf("SI")
        key.contains("西武新宿") || key.contains("拝島") -> listOf("SS")
        key.contains("西武") -> listOf("SI", "SS")
        key.contains("井の頭") -> listOf("IN")
        key.contains("京王") || key.contains("相模原") || key.contains("高尾") -> listOf("KO")
        key.contains("江ノ島") -> listOf("OE", "OH")
        key.contains("小田急") && key.contains("多摩") -> listOf("OT", "OH")
        key.contains("小田急") -> listOf("OH", "OE", "OT")
        key.contains("東横") -> listOf("TY", "SH")
        key.contains("田園都市") -> listOf("DT")
        key.contains("目黒") -> listOf("MG", "SH")
        key.contains("大井町") -> listOf("OM")
        key.contains("東急新横浜") -> listOf("SH", "TY", "MG")
        key.contains("京急") -> listOf("KK")
        key.contains("京成") || key.contains("スカイアクセス") || key.contains("北総") -> listOf("KS")
        key.contains("相鉄") -> listOf("SO", "SH")
        key.contains("つくばエクス") -> listOf("TX")
        else -> emptyList()
    }
}

/**
 * 2つの連続する停車駅の間にある通過駅（駅名と駅番号のペア）を路線順で返す。
 * JR・東京メトロ・都営のほか、東武・西武・京王・小田急・東急・京急・京成・相鉄などの
 * 私鉄優等列車（分岐・直通境界・飛び番区間を含む）に完全対応。
 */
internal fun findIntermediatePassStations(
    linePrefixOrName: String,
    fromKanji: String,
    toKanji: String
): List<Pair<String, String>> {
    val cleanFrom = cleanStationKanjiKey(fromKanji)
    val cleanTo = cleanStationKanjiKey(toKanji)
    if (cleanFrom.isEmpty() || cleanTo.isEmpty() || cleanFrom == cleanTo) return emptyList()

    val normFrom = normalizePassMatchKey(cleanFrom)
    val normTo = normalizePassMatchKey(cleanTo)
    val preferredPrefixes = resolvePreferredPrefixesForPassLookup(linePrefixOrName)

    fun extractFromCorridor(corridor: PassingTrackCorridor): List<Pair<String, String>>? {
        val fromIdx = corridor.stations.indexOfFirst { normalizePassMatchKey(it) == normFrom }
        if (fromIdx < 0) return null
        val toIdx = corridor.stations.indexOfFirst { normalizePassMatchKey(it) == normTo }
        if (toIdx < 0) return null
        val diff = toIdx - fromIdx
        if (kotlin.math.abs(diff) !in 2..45) return null
        val badgePrefixes = (listOf(corridor.primaryPrefix) + preferredPrefixes + corridor.prefixes.toList()).distinct()
        val step = if (diff > 0) 1 else -1
        val result = ArrayList<Pair<String, String>>(kotlin.math.abs(diff) - 1)
        var cur = fromIdx + step
        while (cur != toIdx) {
            val stName = corridor.stations[cur]
            val codeOrDigits = resolveStationNumberForPassStation(badgePrefixes, stName)
            result.add(stName to codeOrDigits)
            cur += step
        }
        return result
    }

    fun branchBand(prefix: String, num: Int): Int = when (prefix) {
        "JC" -> if (num <= 32) 0 else if (num <= 74) 1 else 2
        "JN" -> if (num <= 30) 0 else 1
        "JI" -> if (num <= 15) 0 else if (num <= 59) 1 else 2
        "KO" -> if (num <= 34) 0 else if (num <= 45) 1 else if (num <= 47) 2 else 3
        "TJ" -> if (num <= 39) 0 else 1
        "TS" -> if (num <= 30) 0 else if (num <= 50) 1 else 2
        "TI" -> if (num <= 30) 0 else if (num <= 40) 1 else if (num <= 50) 2 else 3
        "TD" -> 0
        "TN" -> if (num <= 30) 0 else if (num <= 50) 1 else 2
        "SI" -> if (num <= 36) 0 else 1
        "SS" -> if (num <= 29) 0 else 1
        "SO" -> if (num <= 18) 0 else if (num <= 37) 1 else 2
        "KK" -> -1 // KKは分岐飛び番があるため必ずcorridor経由
        "KS" -> -1 // KSも分岐があるためcorridor経由
        else -> 0
    }

    fun extractFromExactMap(effectiveKey: String): List<Pair<String, String>>? {
        val lineMap = stationNumberExactMap[effectiveKey] ?: return null
        val fromNum = lineMap[cleanFrom]
            ?: lineMap[cleanFrom.replace('ヶ', 'ケ')]
            ?: lineMap[cleanFrom.replace('ケ', 'ヶ')]
            ?: return null
        val toNum = lineMap[cleanTo]
            ?: lineMap[cleanTo.replace('ヶ', 'ケ')]
            ?: lineMap[cleanTo.replace('ケ', 'ヶ')]
            ?: return null

        val bandFrom = branchBand(effectiveKey, fromNum)
        val bandTo = branchBand(effectiveKey, toNum)
        if (bandFrom < 0 || bandFrom != bandTo) return null

        val diff = toNum - fromNum
        if (kotlin.math.abs(diff) !in 2..45) return null

        val numToStation = HashMap<Int, String>()
        for ((st, num) in lineMap) {
            numToStation.putIfAbsent(num, st)
        }

        val result = ArrayList<Pair<String, String>>()
        val step = if (diff > 0) 1 else -1
        var cur = fromNum + step
        while (cur != toNum) {
            val stName = numToStation[cur]
            if (stName != null && stName != cleanFrom && stName != cleanTo) {
                val digitsStr = when {
                    effectiveKey == "JOSO" -> ""
                    effectiveKey == "JJ" && cur !in 1..10 -> ""
                    else -> "$effectiveKey-${String.format("%02d", cur)}"
                }
                result.add(stName to digitsStr)
            }
            cur += step
        }
        return if (result.isNotEmpty()) result else null
    }

    // 1. 優先プレフィックスに一致する線路トポロジー（分岐・直通境界対応）を最優先検索
    if (preferredPrefixes.isNotEmpty()) {
        for (pfx in preferredPrefixes) {
            for (corridor in passingStationTrackCorridors) {
                if (pfx in corridor.prefixes) {
                    val found = extractFromCorridor(corridor)
                    if (found != null) return found
                }
            }
        }
        // 2. 優先プレフィックスの駅ナンバリング連番辞書を検索（JR・メトロ・都営・TX等）
        for (pfx in preferredPrefixes) {
            val found = extractFromExactMap(pfx)
            if (found != null) return found
        }
    }

    // 3. 路線名が省略・直通先名になっていた場合のフォールバック（全線路トポロジーから最短通過列を検索）
    var bestFallback: List<Pair<String, String>>? = null
    for (corridor in passingStationTrackCorridors) {
        val found = extractFromCorridor(corridor)
        if (found != null && (bestFallback == null || found.size < bestFallback.size)) {
            bestFallback = found
        }
    }
    if (bestFallback != null) return bestFallback

    for (key in stationNumberExactMap.keys) {
        val found = extractFromExactMap(key)
        if (found != null && (bestFallback == null || found.size < bestFallback.size)) {
            bestFallback = found
        }
    }
    return bestFallback ?: emptyList()
}

// ============================================================================
// 路線カラー・路線記号・種別・多言語（漢字/ひらがな/英語）・駅ナンバリング辞書
// ============================================================================

fun resolveTrainLineTheme(
    lineName: String,
    operatorLabel: String,
    rawColorLong: Long
): TrainLineVisualTheme {
    val cleanLine = lineName.trim()
    val hasSpecificDbColor = rawColorLong != 0L && rawColorLong != 0xFF2563EBL && rawColorLong != 0xFF0284C7L

    val (officialColor, prefix, isCircle) = when {
        cleanLine.contains("八高") -> Triple(Color(0xFFA8A39D), "", false)
        cleanLine.contains("川越") && !cleanLine.contains("埼京") -> Triple(Color(0xFF00AC9A), "", false)
        cleanLine.contains("相模線") || (cleanLine.contains("相模") && !cleanLine.contains("相模原") && !cleanLine.contains("京王") && !cleanLine.contains("小田急") && !cleanLine.contains("相鉄") && !cleanLine.contains("相模鉄道") && !operatorLabel.contains("京王") && !operatorLabel.contains("相鉄")) -> Triple(Color(0xFF009793), "", false)
        cleanLine.contains("埼京") -> Triple(Color(0xFF00AC9A), "JA", false)
        (cleanLine.contains("中央") && cleanLine.contains("特急")) || cleanLine.contains("あずさ") || cleanLine.contains("かいじ") || cleanLine.contains("富士回遊") ->
            Triple(Color(0xFF7E22CE), "CO", false)
        cleanLine.contains("中央本線") ->
            Triple(Color(0xFF0068B7), "CO", false)
        cleanLine.contains("中央線") || cleanLine.contains("中央特快") || cleanLine.contains("青梅") || cleanLine.contains("五日市") ->
            Triple(Color(0xFFF15A22), "JC", false)
        cleanLine.contains("総武本線") -> Triple(Color(0xFFFFD400), "", false)
        cleanLine.contains("総武") && !cleanLine.contains("快速") -> Triple(Color(0xFFFFD400), "JB", false)
        cleanLine.contains("総武快速") || cleanLine.contains("横須賀") -> Triple(Color(0xFF0068B7), "JO", false)
        cleanLine.contains("山手") -> Triple(Color(0xFF9ACD32), "JY", false)
        cleanLine.contains("京浜東北") || cleanLine.contains("根岸") -> Triple(Color(0xFF00B2E5), "JK", false)
        cleanLine.contains("湘南新宿") -> Triple(Color(0xFFE21F26), "JS", false)
        // JR東海各線（JR東日本 JT より優先判定）
        cleanLine.contains("御殿場") -> Triple(Color(0xFF40743C), "CB", false)
        cleanLine.contains("身延") -> Triple(Color(0xFF6F2D98), "CC", false)
        cleanLine.contains("飯田線") -> Triple(Color(0xFF75A9D7), "CD", false)
        operatorLabel.contains("JR東海") || cleanLine.contains("JR東海") ||
            cleanLine.contains("ホームライナー") || cleanLine.contains("サンライズ") ->
            Triple(Color(0xFFF5761A), "CA", false)
        // 東武宇都宮線はJR宇都宮線より先に判定
        cleanLine.contains("宇都宮") && (cleanLine.contains("東武") || operatorLabel.contains("東武")) ->
            Triple(Color(0xFFF39800), "TN", false)
        cleanLine.contains("東海道") || cleanLine.contains("上野東京") || cleanLine.contains("宇都宮") || cleanLine.contains("高崎") ->
            Triple(Color(0xFFF68B1E), "JT", false)
        cleanLine.contains("京葉") -> Triple(Color(0xFFC9252F), "JE", false)
        cleanLine.contains("武蔵野") -> Triple(Color(0xFFF15A22), "JM", false)
        cleanLine.contains("横浜線") -> Triple(Color(0xFF80C241), "JH", false)
        cleanLine.contains("南武") -> Triple(Color(0xFFFFD400), "JN", false)
        cleanLine.contains("常磐") && cleanLine.contains("各") -> Triple(Color(0xFF00B261), "JL", false)
        cleanLine.contains("常磐") && cleanLine.contains("特急") -> Triple(Color(0xFFDC2626), "JJ", false)
        cleanLine.contains("常磐") -> Triple(Color(0xFF00B261), "JJ", false)
        cleanLine.contains("水戸線") -> Triple(Color(0xFF00B261), "", false)
        cleanLine.contains("水郡") -> Triple(Color(0xFF339966), "", false)
        cleanLine.contains("鹿島線") -> Triple(Color(0xFFB5651D), "", false)
        cleanLine.contains("常総") || cleanLine.contains("竜ヶ崎") || cleanLine.contains("関東鉄道") -> Triple(Color(0xFF0080FF), "", false)
        cleanLine.contains("大洗鹿島") || cleanLine.contains("鹿島臨海") -> Triple(Color(0xFFD9381E), "", false)
        cleanLine.contains("湊線") || cleanLine.contains("ひたちなか") -> Triple(Color(0xFFFF7F00), "", false)
        cleanLine.contains("鶴見") -> Triple(Color(0xFFFFD400), "JI", false)
        // 京王電鉄各線
        cleanLine.contains("京王井の頭") || cleanLine.contains("井の頭") -> Triple(Color(0xFF1D2088), "IN", true)
        cleanLine.contains("京王") || cleanLine.contains("高尾") || cleanLine.contains("相模原") || cleanLine.contains("競馬場") || cleanLine.contains("動物園") || operatorLabel.contains("京王") ->
            Triple(Color(0xFFDD0077), "KO", true)
        // 小田急電鉄各線
        cleanLine.contains("小田急") && cleanLine.contains("江ノ島") -> Triple(Color(0xFF007ED5), "OE", true)
        cleanLine.contains("小田急") && cleanLine.contains("多摩") -> Triple(Color(0xFF007ED5), "OT", true)
        cleanLine.contains("小田急") -> Triple(Color(0xFF007ED5), "OH", true)
        // 東武鉄道各線（RouteSearchの8文字省略名「東武アーバンパ…」「東武スカイツリ…」等にも対応）
        cleanLine.contains("東上") || cleanLine.contains("越生") -> Triple(Color(0xFF004098), "TJ", false)
        cleanLine.contains("アーバン") || cleanLine.contains("野田") -> Triple(Color(0xFF0091DA), "TD", false)
        cleanLine.contains("スカイツリ") || cleanLine.contains("亀戸") || cleanLine.contains("大師") -> Triple(Color(0xFF0F6CC3), "TS", false)
        cleanLine.contains("伊勢崎") || cleanLine.contains("佐野") || cleanLine.contains("小泉") || cleanLine.contains("桐生") -> Triple(Color(0xFFE02B2B), "TI", false)
        cleanLine.contains("日光") || cleanLine.contains("鬼怒川") || (cleanLine.contains("宇都宮") && (cleanLine.contains("東武") || operatorLabel.contains("東武"))) ->
            Triple(Color(0xFFF39800), "TN", false)
        cleanLine.contains("東武") || operatorLabel.contains("東武") -> Triple(Color(0xFF0F6CC3), "TS", false)
        // 西武鉄道各線
        cleanLine.contains("西武池袋") || cleanLine.contains("西武秩父") || cleanLine.contains("西武有楽町") || cleanLine.contains("豊島") || cleanLine.contains("狭山") || cleanLine.contains("池袋線") ->
            Triple(Color(0xFFEF7A00), "SI", false)
        cleanLine.contains("西武新宿") || cleanLine.contains("拝島") || (cleanLine.contains("新宿線") && !cleanLine.contains("都営") && !operatorLabel.contains("都営")) ->
            Triple(Color(0xFF00A0C6), "SS", false)
        cleanLine.contains("国分寺") || cleanLine.contains("多摩湖") || cleanLine.contains("多摩川") || cleanLine.contains("山口") || cleanLine.contains("西武園") ->
            Triple(Color(0xFF00A0C6), "SK", false)
        cleanLine.contains("西武") || operatorLabel.contains("西武") ->
            Triple(Color(0xFF00A0C6), "SS", false)
        // 東急電鉄各線（「東横線（有料指…」「田園都市線（有…」等の省略名にも対応）
        cleanLine.contains("東急新横浜") || (cleanLine.contains("新横浜") && (cleanLine.contains("東急") || operatorLabel.contains("東急"))) ->
            Triple(Color(0xFF890D84), "SH", false)
        cleanLine.contains("東横") -> Triple(Color(0xFFDA0442), "TY", false)
        cleanLine.contains("田園都市") -> Triple(Color(0xFF20A288), "DT", false)
        cleanLine.contains("目黒線") || (cleanLine.contains("目黒") && (cleanLine.contains("東急") || operatorLabel.contains("東急"))) ->
            Triple(Color(0xFF009CD2), "MG", false)
        cleanLine.contains("大井町") -> Triple(Color(0xFFF18C43), "OM", false)
        cleanLine.contains("池上") -> Triple(Color(0xFFEE86A7), "IK", false)
        cleanLine.contains("東急") || operatorLabel.contains("東急") -> Triple(Color(0xFFDA0442), "TY", false)
        // 相鉄
        cleanLine.contains("相鉄") || operatorLabel.contains("相鉄") -> Triple(Color(0xFF002060), "SO", false)
        // 京急・京成
        cleanLine.contains("京急") || operatorLabel.contains("京急") -> Triple(Color(0xFFE5002D), "KK", true)
        cleanLine.contains("京成") || cleanLine.contains("スカイアクセス") || cleanLine.contains("北総") || operatorLabel.contains("京成") ->
            Triple(Color(0xFF005AAA), "KS", true)
        // 東京メトロ各線
        cleanLine.contains("銀座") -> Triple(Color(0xFFFF9500), "G", true)
        cleanLine.contains("丸ノ内") -> Triple(Color(0xFFF62E36), "M", true)
        cleanLine.contains("日比谷") -> Triple(Color(0xFFB5B5AC), "H", true)
        cleanLine.contains("東西") -> Triple(Color(0xFF009BBF), "T", true)
        cleanLine.contains("千代田") -> Triple(Color(0xFF00BB85), "C", true)
        cleanLine.contains("有楽町") -> Triple(Color(0xFFC1A470), "Y", true)
        cleanLine.contains("半蔵門") -> Triple(Color(0xFF8F76D6), "Z", true)
        cleanLine.contains("南北") -> Triple(Color(0xFF00AC9B), "N", true)
        cleanLine.contains("副都心") -> Triple(Color(0xFF9C5E31), "F", true)
        // 都営地下鉄各線
        cleanLine.contains("浅草") -> Triple(Color(0xFFE85298), "A", true)
        cleanLine.contains("三田") -> Triple(Color(0xFF0079C2), "I", true)
        cleanLine.contains("都営新宿") || (cleanLine.contains("新宿線") && operatorLabel.contains("都営")) ->
            Triple(Color(0xFF6CBB5A), "S", true)
        cleanLine.contains("大江戸") -> Triple(Color(0xFFB6007A), "E", true)
        cleanLine.contains("多摩モノレール") || cleanLine.contains("モノレール") -> Triple(Color(0xFFEC6800), "TT", false)
        cleanLine.contains("りんかい") -> Triple(Color(0xFF004098), "R", false)
        cleanLine.contains("つくばエクス") -> Triple(Color(0xFF003B82), "TX", false)
        operatorLabel.contains("JR") -> Triple(Color(0xFF00AC9A), "JC", false)
        else -> Triple(Color(0xFF00AC9A), "", false)
    }

    val finalColor = if (hasSpecificDbColor) Color(rawColorLong) else officialColor
    return TrainLineVisualTheme(
        lineColor = finalColor,
        linePrefix = prefix,
        isCircleBadge = isCircle
    )
}

fun resolveTrainTypeDisplay(
    rawType: String,
    lineColor: Color,
    lineName: String = "",
    operatorLabel: String = ""
): Triple<String, String, Color> {
    val t = rawType.substringBefore("（").substringBefore("(").trim()
    val ln = lineName.trim()
    val op = operatorLabel.trim()

    val isSaikyo = ln.contains("埼京") || ln.contains("川越") || ln.contains("りんかい")
    val isChuoRapid = ln.contains("中央線") || ln.contains("中央快速") || ln.contains("青梅線") || ln.contains("五日市線")
    val isYokohamaOrNambu = ln.contains("横浜線") || ln.contains("南武線")
    val isTokyu = op.contains("東急") || ln.contains("東急") || ln.contains("東横") || ln.contains("田園都市") ||
        ln.contains("目黒線") || ln.contains("大井町") || ln.contains("池上線") || ln.contains("多摩川線") || ln.contains("新横浜線")
    val isTobu = op.contains("東武") || ln.contains("東武") || ln.contains("東上") || ln.contains("スカイツリー") ||
        ln.contains("伊勢崎") || ln.contains("アーバンパーク") || ln.contains("野田線") || ln.contains("日光線")
    val isKeio = op.contains("京王") || ln.contains("京王") || ln.contains("井の頭") || ln.contains("高尾線") || ln.contains("相模原線")
    val isOdakyu = op.contains("小田急") || ln.contains("小田急") || ln.contains("江ノ島線") || ln.contains("多摩線")
    val isSeibu = op.contains("西武") || ln.contains("西武") || ln.contains("池袋線") || ln.contains("新宿線") && !ln.contains("都営") && !ln.contains("京王")
    val isKeikyu = op.contains("京急") || ln.contains("京急") || ln.contains("京浜急行")
    val isJrCentral = isJrCentral315LcdSection(lineName = ln, operatorLabel = op)

    // 0. JR東海 315系・在来線各線（資料1〜3準拠: 普通は黒光沢バッジ＋白抜き「普通 / Local」）
    if (isJrCentral) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("普通", "Local", Color(0xFF1F252D))
            t.contains("新快速") ->
                Triple("新快速", "New Rapid", Color(0xFFF5761A))
            t.contains("特別快速") || t.contains("特快") ->
                Triple("特別快速", "Special Rapid", Color(0xFFD99A00))
            t.contains("区間快速") ->
                Triple("区間快速", "Semi Rapid", Color(0xFF009944))
            t.contains("快速") ->
                Triple("快速", "Rapid", Color(0xFF0072BC))
            t.contains("ホームライナー") ->
                Triple("ホームライナー", "Home Liner", Color(0xFF0284C7))
            t.contains("寝台") || t.contains("サンライズ") ->
                Triple("寝台特急", "Sleeper Ltd. Exp.", Color(0xFF1D4ED8))
            t.contains("ふじかわ") || t.contains("ふじさん") || t.contains("伊那路") ||
                t.contains("ひだ") || t.contains("しなの") || t.contains("南紀") || t.contains("特急") ->
                Triple(if (t.contains("特急")) "特急" else t, "Limited Exp.", Color(0xFFDC2626))
            else -> Triple(t, "Local", Color(0xFF1F252D))
        }
    }

    // 1. 埼京線・川越線 (E233系7000番台 三菱セサミクロ実車準拠)
    if (isSaikyo) {
        return when {
            t.contains("通勤快速") -> Triple("通勤快速", "Commuter Rapid", Color(0xFFE6007E))
            t.contains("快速") -> Triple("快速", "Rapid", Color(0xFF0072BC))
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", Color(0xFF009944))
            else -> Triple(t, "Local", lineColor)
        }
    }

    // 2. 東急電鉄 (5050系 / 2020系 / 3020系 三菱セサミクロ実車準拠)
    if (isTokyu) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", Color(0xFF0072BC))
            t.contains("Fライナー") && t.contains("特急") ->
                Triple("F特急", "F-Liner Ltd. Exp.", Color(0xFFF39800))
            t.contains("Fライナー") ->
                Triple("Fライナー", "F-Liner", Color(0xFF009944))
            t.contains("S-TRAIN") ->
                Triple("S-TRAIN", "S-TRAIN", Color(0xFF65A30D))
            t.contains("通勤特急") ->
                Triple("通勤特急", "Comm. Ltd. Exp.", Color(0xFFEA580C))
            t.contains("特急") ->
                Triple("特急", "Limited Exp.", Color(0xFFF39800))
            t.contains("急行") ->
                Triple("急行", "Express", Color(0xFFE60012))
            t.contains("準急") ->
                Triple("準急", "Semi-Express", Color(0xFF009944))
            t.contains("Q SEAT") ->
                Triple("Q SEAT", "Q SEAT", Color(0xFFEA580C))
            else -> Triple(t, "Local", Color(0xFF0072BC))
        }
    }

    // 3. 東武鉄道 (50070系 / 60000系 / 70000系 三菱セサミクロ実車準拠)
    if (isTobu) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("普通", "Local", Color(0xFF1E293B))
            t.contains("TJライナー") ->
                Triple("TJライナー", "TJ Liner", Color(0xFFF39800))
            t.contains("THライナー") ->
                Triple("THライナー", "TH Liner", Color(0xFFF39800))
            t.contains("川越特急") ->
                Triple("川越特急", "Kawagoe Ltd. Exp.", Color(0xFF9333EA))
            t.contains("快速急行") || t.contains("快急") ->
                Triple("快速急行", "Rapid Express", Color(0xFF0068B7))
            t.contains("区間急行") ->
                Triple("区間急行", "Section Express", Color(0xFFDC2626))
            t.contains("急行") ->
                Triple("急行", "Express", Color(0xFFE60012))
            t.contains("区間準急") ->
                Triple("区間準急", "Section Semi-Exp.", Color(0xFF65A30D))
            t.contains("準急") ->
                Triple("準急", "Semi-Express", Color(0xFF009944))
            t.contains("特急") ->
                Triple("特急", "Limited Exp.", Color(0xFFEA580C))
            else -> Triple(t, "Local", Color(0xFF1E293B))
        }
    }

    // 4. 京王電鉄 (5000系 / 8000系 / 9000系 三菱セサミクロ実車準拠)
    if (isKeio) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", Color(0xFF1F2937))
            t.contains("京王ライナー") ->
                Triple("京王ライナー", "KEIO LINER", Color(0xFFBE185D))
            t.contains("Mt.TAKAO") ->
                Triple("Mt.TAKAO", "Mt.TAKAO", Color(0xFFBE185D))
            t.contains("特急") ->
                Triple("特急", "Limited Exp.", Color(0xFFE6007E))
            t.contains("急行") && !t.contains("区間") ->
                Triple("急行", "Express", Color(0xFF009944))
            t.contains("区間急行") ->
                Triple("区間急行", "Semi-Express", Color(0xFF65A30D))
            t.contains("快速") ->
                Triple("快速", "Rapid", Color(0xFF0072BC))
            else -> Triple(t, "Local", Color(0xFF1F2937))
        }
    }

    // 5. JR中央線快速 (E233系0番台)
    if (isChuoRapid) {
        return when {
            t.contains("中央特快") -> Triple("中央特快", "Chūō Spec. Rapid", Color(0xFF0072BC))
            t.contains("青梅特快") -> Triple("青梅特快", "Ōme Spec. Rapid", Color(0xFF009944))
            t.contains("通勤特快") -> Triple("通勤特快", "Comm. Spec. Rapid", Color(0xFFDB2777))
            t.contains("通勤快速") -> Triple("通勤快速", "Commuter Rapid", Color(0xFF7C3AED))
            t.contains("快速") -> Triple("快速", "Rapid", Color(0xFFF15A22))
            t.contains("あずさ") || t.contains("かいじ") || t.contains("富士回遊") ->
                Triple(t, "Limited Exp.", Color(0xFF7E22CE))
            t.contains("特急") -> Triple("特急", "Limited Exp.", Color(0xFFDC2626))
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", if (ln.contains("総武")) Color(0xFFCA8A04) else lineColor)
            else -> Triple(t, "Local", lineColor)
        }
    }

    // 6. JR横浜線 (E233-6000) / 南武線 (E233-8000) 三菱セサミクロ実車準拠
    if (isYokohamaOrNambu) {
        return when {
            t.contains("快速") -> Triple("快速", "Rapid", Color(0xFFE6007E))
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", lineColor)
            else -> Triple(t, "Local", lineColor)
        }
    }

    // 7. 小田急電鉄
    if (isOdakyu) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", Color(0xFF0072BC))
            t.contains("快速急行") || t.contains("快急") ->
                Triple("快速急行", "Rapid Express", Color(0xFFF39800))
            t.contains("通勤急行") ->
                Triple("通勤急行", "Commuter Express", Color(0xFFDC2626))
            t.contains("急行") ->
                Triple("急行", "Express", Color(0xFFE60012))
            t.contains("通勤準急") ->
                Triple("通勤準急", "Comm. Semi-Exp.", Color(0xFF059669))
            t.contains("準急") ->
                Triple("準急", "Semi-Express", Color(0xFF009944))
            t.contains("特急") || t.contains("ロマンスカー") ->
                Triple(if (t.contains("ロマンス")) "特急" else t, "Limited Exp.", Color(0xFFEA580C))
            else -> Triple(t, "Local", Color(0xFF0072BC))
        }
    }

    // 8. 西武鉄道
    if (isSeibu) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("各駅停車", "Local", Color(0xFF0072BC))
            t.contains("S-TRAIN") -> Triple("S-TRAIN", "S-TRAIN", Color(0xFF65A30D))
            t.contains("快速急行") || t.contains("快急") ->
                Triple("快速急行", "Rapid Express", Color(0xFF7E22CE))
            t.contains("通勤急行") ->
                Triple("通勤急行", "Commuter Express", Color(0xFF7C3AED))
            t.contains("急行") ->
                Triple("急行", "Express", Color(0xFFEA580C))
            t.contains("快速") ->
                Triple("快速", "Rapid", Color(0xFF0088CE))
            t.contains("準急") ->
                Triple("準急", "Semi-Express", Color(0xFF009944))
            t.contains("特急") || t.contains("ラビュー") ->
                Triple("特急", "Limited Exp.", Color(0xFFF39800))
            else -> Triple(t, "Local", Color(0xFF0072BC))
        }
    }

    // 9. 京急電鉄
    if (isKeikyu) {
        return when {
            t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
                Triple("普通", "Local", Color(0xFF1E293B))
            t.contains("エアポート快特") ->
                Triple("エアポート快特", "Airport Ltd. Exp.", Color(0xFFF39800))
            t.contains("快特") ->
                Triple("快特", "Limited Exp.", Color(0xFF009944))
            t.contains("特急") ->
                Triple("特急", "Limited Exp.", Color(0xFFE60012))
            t.contains("エアポート急行") ->
                Triple("エアポート急行", "Airport Express", Color(0xFF0072BC))
            t.contains("急行") ->
                Triple("急行", "Express", Color(0xFF0072BC))
            else -> Triple(t, "Local", Color(0xFF1E293B))
        }
    }

    // 10. 汎用フォールバック（その他JR・地下鉄・私鉄）
    return when {
        t.isEmpty() || t == "普通" || t == "各停" || t == "各駅停車" ->
            Triple("各駅停車", "Local", lineColor)
        t.contains("中央特快") ->
            Triple("中央特快", "Chūō Spec. Rapid", Color(0xFF0072BC))
        t.contains("青梅特快") ->
            Triple("青梅特快", "Ōme Spec. Rapid", Color(0xFF009944))
        t.contains("通勤特快") ->
            Triple("通勤特快", "Comm. Spec. Rapid", Color(0xFFDB2777))
        t.contains("特別快速") || t.contains("特快") ->
            Triple("特別快速", "Special Rapid", Color(0xFFEA580C))
        t.contains("通勤快速") ->
            Triple("通勤快速", "Commuter Rapid", Color(0xFF7C3AED))
        t.contains("快速急行") || t.contains("快急") ->
            Triple("快速急行", "Rapid Express", Color(0xFFEA580C))
        t.contains("快速") ->
            Triple("快速", "Rapid", Color(0xFFDC2626))
        t.contains("準特急") ->
            Triple("準特急", "Semi-Ltd. Exp.", Color(0xFFEA580C))
        t.contains("寝台") || t.contains("サンライズ") ->
            Triple("寝台", "Sleeper Ltd. Exp.", Color(0xFF1D4ED8))
        t.contains("あずさ") || t.contains("かいじ") || t.contains("富士回遊") ->
            Triple(t, "Limited Exp.", Color(0xFF7E22CE))
        t.contains("特急") ->
            Triple("特急", "Limited Exp.", Color(0xFFDC2626))
        t.contains("急行") ->
            Triple("急行", "Express", Color(0xFFE11D48))
        t.contains("区間急行") ->
            Triple("区間急行", "Section Exp.", Color(0xFF16A34A))
        t.contains("準急") ->
            Triple("準急", "Semi-Express", Color(0xFF009944))
        else -> Triple(t, "Local", lineColor)
    }
}

/**
 * 駅名とDBのかな（または辞書）から正確なひらがな表記を取得
 */
private fun cleanStationKanjiKey(raw: String): String {
    return raw
        .replace("　", "")
        .replace(" ", "")
        .replace('塚', '塚')
        .replace('﨑', '崎')
        .replace('髙', '高')
        .replace('澁', '渋')
        .substringBefore("(")
        .substringBefore("（")
        .substringBefore("<")
        .substringBefore("〈")
        .substringBefore("〔")
        .substringBefore("[")
        .removeSuffix("駅")
        .trim()
}

fun resolveStationHiragana(kanjiName: String, dbKana: String): String {
    val cleanKanji = cleanStationKanjiKey(kanjiName)

    // 1. まず駅名辞書（完全一致および表記ゆれ「ケ/ヶ/が」正規化）を最優先で参照
    stationHiraganaMap[cleanKanji]?.let { return it }
    val altKe = cleanKanji.replace('ヶ', 'ケ')
    stationHiraganaMap[altKe]?.let { return it }
    val altSmallKe = cleanKanji.replace('ケ', 'ヶ')
    stationHiraganaMap[altSmallKe]?.let { return it }

    // 2. DBのかなが「純粋なひらがな・カタカナのみ」で構成されている場合のみ採用（漢字が混ざっている場合は無視）
    if (dbKana.isNotBlank()) {
        val conv = katakanaToHiragana(dbKana.trim().replace("　", "").replace(" ", ""))
        val isValidKana = conv.isNotEmpty() && conv.all { ch ->
            ch in 'ぁ'..'ゖ' || ch == 'ー' || ch == '・' || ch == '-'
        }
        if (isValidKana && conv != cleanKanji) {
            return conv
        }
    }

    // 3. 冠称（北・南・東・西・新・武蔵・相模・京王・小田急・西武・東武など）＋既知駅名の合成
    val prefixReadingMap = listOf(
        "武蔵" to "むさし", "相模" to "さがみ", "京王" to "けいおう", "小田急" to "おだきゅう",
        "西武" to "せいぶ", "東武" to "とうぶ", "東急" to "とうきゅう", "京急" to "けいきゅう",
        "京成" to "けいせい", "多摩" to "たま", "高麗" to "こま", "上総" to "かずさ", "下総" to "しもうさ",
        "安房" to "あわ", "常陸" to "ひたち", "ひたち野" to "ひたちの", "東" to "ひがし", "西" to "にし",
        "南" to "みなみ", "北" to "きた", "新" to "しん", "中" to "なか", "本" to "ほん", "元" to "もと"
    )
    for ((kPref, hPref) in prefixReadingMap) {
        if (cleanKanji.startsWith(kPref) && cleanKanji.length > kPref.length) {
            val rest = cleanKanji.removePrefix(kPref)
            stationHiraganaMap[rest]?.let { return "$hPref$it" }
        }
    }

    // 4. 前方一致・部分一致の合成フォールバック（後半部分も辞書にある場合のみ合成）
    for ((k, v) in stationHiraganaMap) {
        if (cleanKanji.startsWith(k) && cleanKanji.length > k.length) {
            val rest = cleanKanji.removePrefix(k)
            val restHira = stationHiraganaMap[rest]
            if (restHira != null) return "$v$restHira"
        }
    }
    return cleanKanji
}

/**
 * 駅名とひらがな読みから、JR東日本・首都圏鉄道準拠のヘボン式ローマ字表記を取得
 */
fun resolveStationRomaji(kanjiName: String, hiragana: String = ""): String {
    val cleanKanji = cleanStationKanjiKey(kanjiName)
    stationExactRomajiMap[cleanKanji]?.let { return it }
    stationExactRomajiMap[cleanKanji.replace('ヶ', 'ケ')]?.let { return it }
    stationExactRomajiMap[cleanKanji.replace('ケ', 'ヶ')]?.let { return it }

    val hira = if (hiragana.isNotBlank() && hiragana != cleanKanji) {
        katakanaToHiragana(hiragana)
    } else {
        resolveStationHiragana(cleanKanji, "")
    }
    // すべてかな文字の場合のみヘボン式変換を実行
    val isPureKana = hira.isNotBlank() && hira.all { ch ->
        ch in 'ぁ'..'ゖ' || ch == 'ー' || ch == '・' || ch == ' ' || ch == '-'
    }
    if (isPureKana) {
        return hiraganaToHepburnRomaji(hira, cleanKanji)
    }

    // 冠称（北・東・西・南・新・武蔵・相模など）＋既知ローマ字駅名の合成フォールバック
    val romajiPrefixes = listOf(
        "武蔵" to "Musashi-", "相模" to "Sagami-", "京王" to "Keiō-", "小田急" to "Odakyū-",
        "西武" to "Seibu-", "東武" to "Tōbu-", "東急" to "Tōkyū-", "京急" to "Keikyū-",
        "京成" to "Keisei-", "東" to "Higashi-", "西" to "Nishi-",
        "南" to "Minami-", "北" to "Kita-", "新" to "Shin-", "中" to "Naka-", "本" to "Hon-", "元" to "Moto-"
    )
    for ((kPref, rPref) in romajiPrefixes) {
        if (cleanKanji.startsWith(kPref) && cleanKanji.length > kPref.length) {
            val rest = cleanKanji.removePrefix(kPref)
            stationExactRomajiMap[rest]?.let { return "$rPref$it" }
        }
    }

    return cleanKanji
}

private fun katakanaToHiragana(text: String): String {
    val sb = StringBuilder(text.length)
    for (ch in text) {
        if (ch in 'ァ'..'ヶ') {
            sb.append((ch.code - 0x60).toChar())
        } else {
            sb.append(ch)
        }
    }
    return sb.toString()
}

/**
 * 任意のひらがな駅名をヘボン式ローマ字（JR東日本のハイフン・大文字規則対応）に自動変換
 */
private fun hiraganaToHepburnRomaji(hira: String, originalKanji: String): String {
    // 冠称（新・北・南・東・西・武蔵・相模・高麗・多摩・京王・小田急・西武・東武など）のハイフン分割
    val prefixes = listOf(
        "むさし" to "Musashi-",
        "さがみ" to "Sagami-",
        "けいおう" to "Keiō-",
        "おだきゅう" to "Odakyū-",
        "せいぶ" to "Seibu-",
        "とうぶ" to "Tōbu-",
        "ひがし" to "Higashi-",
        "にし" to "Nishi-",
        "みなみ" to "Minami-",
        "きた" to "Kita-",
        "しん" to "Shin-",
        "なか" to "Naka-"
    )
    val kanjiPrefixes = setOf("武蔵", "相模", "京王", "小田急", "西武", "東武", "東", "西", "南", "北", "新", "中")
    for ((hPref, rPref) in prefixes) {
        if (hira.startsWith(hPref) && hira.length > hPref.length + 1 && kanjiPrefixes.any { originalKanji.startsWith(it) && originalKanji.length > it.length }) {
            val remainder = hira.removePrefix(hPref)
            return rPref + convertPureHiraganaToRomaji(remainder).replaceFirstChar { it.uppercase() }
        }
    }
    return convertPureHiraganaToRomaji(hira).replaceFirstChar { it.uppercase() }
}

private fun convertPureHiraganaToRomaji(hira: String): String {
    val digraphs = mapOf(
        "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
        "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
        "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
        "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
        "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
        "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
        "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
        "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
        "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
        "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
        "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo"
    )
    val monographs = mapOf(
        'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
        'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
        'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
        'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
        'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
        'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
        'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
        'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
        'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
        'わ' to "wa", 'ゐ' to "i", 'ゑ' to "e", 'を' to "o", 'ん' to "n",
        'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
        'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
        'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
        'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
        'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
        'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o"
    )

    val tokens = ArrayList<String>()
    var i = 0
    while (i < hira.length) {
        if (hira[i] == 'っ') {
            tokens.add("SOKUON")
            i++
            continue
        }
        if (i + 1 < hira.length) {
            val pair = hira.substring(i, i + 2)
            val dg = digraphs[pair]
            if (dg != null) {
                tokens.add(dg)
                i += 2
                continue
            }
        }
        val mg = monographs[hira[i]] ?: hira[i].toString()
        tokens.add(mg)
        i++
    }

    val sb = StringBuilder()
    for (k in tokens.indices) {
        val cur = tokens[k]
        val next = tokens.getOrNull(k + 1)
        if (cur == "SOKUON") {
            if (next != null && next.isNotEmpty()) {
                if (next.startsWith("ch")) {
                    sb.append('t')
                } else {
                    sb.append(next[0])
                }
            }
        } else if (cur == "n" && next != null && next.isNotEmpty() && (next[0] == 'b' || next[0] == 'm' || next[0] == 'p')) {
            sb.append('m')
        } else {
            sb.append(cur)
        }
    }

    // 長音（ou, oo -> o / uu -> u）をヘボン式で簡潔に整形
    return sb.toString()
        .replace("ou", "o")
        .replace("oo", "o")
        .replace("uu", "u")
}

// 首都圏主要路線の全駅ナンバリング完全辞書（飛び番・欠番を一切なくし、通過駅の展開＆駅番号表示を100%正確にする）
private val stationNumberExactMap: Map<String, Map<String, Int>> = mapOf(
    "JA" to mapOf(
        "新木場" to 1, "東雲" to 2, "国際展示場" to 3, "東京テレポート" to 4,
        "天王洲アイル" to 5, "品川シーサイド" to 6, "大井町" to 7,
        "大崎" to 8, "恵比寿" to 9, "渋谷" to 10, "新宿" to 11, "池袋" to 12,
        "板橋" to 13, "十条" to 14, "赤羽" to 15, "北赤羽" to 16, "浮間舟渡" to 17,
        "戸田公園" to 18, "戸田" to 19, "北戸田" to 20, "武蔵浦和" to 21, "中浦和" to 22,
        "南与野" to 23, "与野本町" to 24, "北与野" to 25, "大宮" to 26
    ),
    "R" to mapOf(
        "新木場" to 1, "東雲" to 2, "国際展示場" to 3, "東京テレポート" to 4,
        "天王洲アイル" to 5, "品川シーサイド" to 6, "大井町" to 7, "大崎" to 8
    ),
    "JC" to mapOf(
        // 中央線快速・中央本線 (JC01 東京 〜 JC32 大月)
        "東京" to 1, "神田" to 2, "御茶ノ水" to 3, "四ツ谷" to 4, "新宿" to 5,
        "中野" to 6, "高円寺" to 7, "阿佐ケ谷" to 8, "阿佐ヶ谷" to 8, "荻窪" to 9, "西荻窪" to 10,
        "吉祥寺" to 11, "三鷹" to 12, "武蔵境" to 13, "東小金井" to 14, "武蔵小金井" to 15,
        "国分寺" to 16, "西国分寺" to 17, "国立" to 18, "立川" to 19, "日野" to 20,
        "豊田" to 21, "八王子" to 22, "西八王子" to 23, "高尾" to 24,
        "相模湖" to 25, "藤野" to 26, "上野原" to 27, "四方津" to 28,
        "梁川" to 29, "鳥沢" to 30, "猿橋" to 31, "大月" to 32,
        // 青梅線 (JC51 西立川 〜 JC74 奥多摩 全24駅完全収録)
        "西立川" to 51, "東中神" to 52, "中神" to 53, "昭島" to 54, "拝島" to 55,
        "牛浜" to 56, "福生" to 57, "羽村" to 58, "小作" to 59, "河辺" to 60,
        "東青梅" to 61, "青梅" to 62, "宮ノ平" to 63, "日向和田" to 64, "石神前" to 65,
        "二俣尾" to 66, "軍畑" to 67, "沢井" to 68, "御嶽" to 69, "川井" to 70,
        "古里" to 71, "鳩ノ巣" to 72, "白丸" to 73, "奥多摩" to 74,
        // 五日市線 (JC81 熊川 〜 JC86 武蔵五日市)
        "熊川" to 81, "東秋留" to 82, "秋川" to 83, "武蔵引田" to 84, "武蔵増戸" to 85, "武蔵五日市" to 86
    ),
    "JB" to mapOf(
        "三鷹" to 1, "吉祥寺" to 2, "西荻窪" to 3, "荻窪" to 4, "阿佐ケ谷" to 5, "阿佐ヶ谷" to 5,
        "高円寺" to 6, "中野" to 7, "東中野" to 8, "大久保" to 9, "新宿" to 10,
        "代々木" to 11, "千駄ケ谷" to 12, "千駄ヶ谷" to 12, "信濃町" to 13, "四ツ谷" to 14,
        "市ケ谷" to 15, "市ヶ谷" to 15, "飯田橋" to 16, "水道橋" to 17, "御茶ノ水" to 18,
        "秋葉原" to 19, "浅草橋" to 20, "両国" to 21, "錦糸町" to 22, "亀戸" to 23,
        "平井" to 24, "新小岩" to 25, "小岩" to 26, "市川" to 27, "本八幡" to 28,
        "下総中山" to 29, "西船橋" to 30, "船橋" to 31, "東船橋" to 32, "津田沼" to 33,
        "幕張本郷" to 34, "幕張" to 35, "新検見川" to 36, "稲毛" to 37, "西千葉" to 38, "千葉" to 39
    ),
    "JY" to mapOf(
        "東京" to 1, "神田" to 2, "秋葉原" to 3, "御徒町" to 4, "上野" to 5,
        "鶯谷" to 6, "日暮里" to 7, "西日暮里" to 8, "田端" to 9, "駒込" to 10,
        "巣鴨" to 11, "大塚" to 12, "池袋" to 13, "目白" to 14, "高田馬場" to 15,
        "新大久保" to 16, "新宿" to 17, "代々木" to 18, "原宿" to 19, "渋谷" to 20,
        "恵比寿" to 21, "目黒" to 22, "五反田" to 23, "大崎" to 24, "品川" to 25,
        "高輪ゲートウェイ" to 26, "田町" to 27, "浜松町" to 28, "新橋" to 29, "有楽町" to 30
    ),
    "JK" to mapOf(
        "大船" to 1, "本郷台" to 2, "港南台" to 3, "洋光台" to 4, "新杉田" to 5,
        "磯子" to 6, "根岸" to 7, "山手" to 8, "石川町" to 9, "関内" to 10,
        "桜木町" to 11, "横浜" to 12, "東神奈川" to 13, "新子安" to 14, "鶴見" to 15,
        "川崎" to 16, "蒲田" to 17, "大森" to 18, "大井町" to 19, "品川" to 20,
        "高輪ゲートウェイ" to 21, "田町" to 22, "浜松町" to 23, "新橋" to 24, "有楽町" to 25,
        "東京" to 26, "神田" to 27, "秋葉原" to 28, "御徒町" to 29, "上野" to 30,
        "鶯谷" to 31, "日暮里" to 32, "西日暮里" to 33, "田端" to 34, "上中里" to 35,
        "王子" to 36, "東十条" to 37, "赤羽" to 38, "川口" to 39, "西川口" to 40,
        "蕨" to 41, "南浦和" to 42, "浦和" to 43, "北浦和" to 44, "与野" to 45,
        "さいたま新都心" to 46, "大宮" to 47
    ),
    "JH" to mapOf(
        "大船" to 1, "本郷台" to 2, "港南台" to 3, "洋光台" to 4, "新杉田" to 5,
        "磯子" to 6, "根岸" to 7, "山手" to 8, "石川町" to 9, "関内" to 10,
        "桜木町" to 11, "横浜" to 12,
        "東神奈川" to 13, "大口" to 14, "菊名" to 15, "新横浜" to 16, "小机" to 17,
        "鴨居" to 18, "中山" to 19, "十日市場" to 20, "長津田" to 21, "成瀬" to 22,
        "町田" to 23, "古淵" to 24, "淵野辺" to 25, "矢部" to 26, "相模原" to 27,
        "橋本" to 28, "相原" to 29, "八王子みなみ野" to 30, "片倉" to 31, "八王子" to 32
    ),
    // 南武線 本線全26駅完全収録（JN01 川崎 〜 JN26 立川）＋ 南武支線（JN51〜JN54）
    "JN" to mapOf(
        "川崎" to 1, "尻手" to 2, "矢向" to 3, "鹿島田" to 4, "平間" to 5,
        "向河原" to 6, "武蔵小杉" to 7, "武蔵中原" to 8, "武蔵新城" to 9, "武蔵溝ノ口" to 10,
        "津田山" to 11, "久地" to 12, "宿河原" to 13, "登戸" to 14, "中野島" to 15,
        "稲田堤" to 16, "矢野口" to 17, "稲城長沼" to 18, "南多摩" to 19, "府中本町" to 20,
        "分倍河原" to 21, "西府" to 22, "谷保" to 23, "矢川" to 24, "西国立" to 25, "立川" to 26,
        "八丁畷" to 51, "川崎新町" to 52, "小田栄" to 53, "浜川崎" to 54
    ),
    // 鶴見線 全13駅完全収録（JI01 鶴見 〜 JI10 扇町 / JI51〜52 海芝浦支線 / JI61 大川支線）
    "JI" to mapOf(
        "鶴見" to 1, "国道" to 2, "鶴見小野" to 3, "弁天橋" to 4, "浅野" to 5,
        "安善" to 6, "武蔵白石" to 7, "浜川崎" to 8, "昭和" to 9, "扇町" to 10,
        "新芝浦" to 51, "海芝浦" to 52, "大川" to 61
    ),
    // 武蔵野線 全26駅完全収録（JM10 西船橋 〜 JM35 府中本町）
    "JM" to mapOf(
        "府中本町" to 35, "北府中" to 34, "西国分寺" to 33, "新小平" to 32, "新秋津" to 31,
        "東所沢" to 30, "新座" to 29, "北朝霞" to 28, "西浦和" to 27, "武蔵浦和" to 26,
        "南浦和" to 25, "東浦和" to 24, "東川口" to 23, "南越谷" to 22, "越谷レイクタウン" to 21,
        "吉川" to 20, "吉川美南" to 19, "新三郷" to 18, "三郷" to 17, "南流山" to 16,
        "新松戸" to 15, "新八柱" to 14, "東松戸" to 13, "市川大野" to 12, "船橋法典" to 11, "西船橋" to 10
    ),
    // 京葉線 全18駅完全収録（JE01 東京 〜 JE18 蘇我）
    "JE" to mapOf(
        "東京" to 1, "八丁堀" to 2, "越中島" to 3, "潮見" to 4, "新木場" to 5,
        "葛西臨海公園" to 6, "舞浜" to 7, "新浦安" to 8, "市川塩浜" to 9, "二俣新町" to 10,
        "南船橋" to 11, "新習志野" to 12, "幕張豊砂" to 13, "海浜幕張" to 14, "検見川浜" to 15,
        "稲毛海岸" to 16, "千葉みなと" to 17, "蘇我" to 18
    ),
    // 横須賀・総武快速線 全駅収録（JO01 久里浜 〜 JO28 千葉）
    "JO" to mapOf(
        "久里浜" to 1, "衣笠" to 2, "横須賀" to 3, "田浦" to 4, "東逗子" to 5,
        "逗子" to 6, "鎌倉" to 7, "北鎌倉" to 8, "大船" to 9, "戸塚" to 10,
        "東戸塚" to 11, "保土ケ谷" to 12, "保土ヶ谷" to 12, "横浜" to 13, "新川崎" to 14,
        "武蔵小杉" to 15, "西大井" to 16, "品川" to 17, "新橋" to 18, "東京" to 19,
        "新日本橋" to 20, "馬喰町" to 21, "錦糸町" to 22, "新小岩" to 23, "市川" to 24,
        "船橋" to 25, "津田沼" to 26, "稲毛" to 27, "千葉" to 28
    ),
    // 東海道線（JT01 東京 〜 JT21 熱海）
    "JT" to mapOf(
        "東京" to 1, "新橋" to 2, "品川" to 3, "川崎" to 4, "横浜" to 5,
        "戸塚" to 6, "大船" to 7, "藤沢" to 8, "辻堂" to 9, "茅ケ崎" to 10, "茅ヶ崎" to 10,
        "平塚" to 11, "大磯" to 12, "二宮" to 13, "国府津" to 14, "鴨宮" to 15,
        "小田原" to 16, "早川" to 17, "根府川" to 18, "真鶴" to 19, "湯河原" to 20, "熱海" to 21
    ),
    // 宇都宮線・高崎線（JU01 東京 〜 JU07 大宮）
    "JU" to mapOf(
        "東京" to 1, "上野" to 2, "尾久" to 3, "赤羽" to 4, "浦和" to 5, "さいたま新都心" to 6, "大宮" to 7
    ),
    // 湘南新宿ライン（JS13 横浜 〜 JS24 大宮・大船 JS09 〜 逗子 JS06）
    "JS" to mapOf(
        "逗子" to 6, "鎌倉" to 7, "北鎌倉" to 8, "大船" to 9, "戸塚" to 10,
        "東戸塚" to 11, "保土ケ谷" to 12, "保土ヶ谷" to 12, "横浜" to 13, "新川崎" to 14,
        "武蔵小杉" to 15, "西大井" to 16, "大崎" to 17, "恵比寿" to 18, "渋谷" to 19,
        "新宿" to 20, "池袋" to 21, "赤羽" to 22, "浦和" to 23, "大宮" to 24
    ),
    // 京王線・相模原線・高尾線・競馬場線・動物園線 全駅完全収録
    "KO" to mapOf(
        "新宿" to 1, "初台" to 2, "幡ヶ谷" to 3, "幡ケ谷" to 3, "笹塚" to 4, "笹塚" to 4, "代田橋" to 5,
        "明大前" to 6, "下高井戸" to 7, "桜上水" to 8, "上北沢" to 9, "八幡山" to 10,
        "芦花公園" to 11, "千歳烏山" to 12, "仙川" to 13, "つつじヶ丘" to 14, "つつじケ丘" to 14, "柴崎" to 15,
        "国領" to 16, "布田" to 17, "調布" to 18, "西調布" to 19, "飛田給" to 20,
        "武蔵野台" to 21, "多磨霊園" to 22, "東府中" to 23, "府中" to 24, "分倍河原" to 25,
        "中河原" to 26, "聖蹟桜ヶ丘" to 27, "聖蹟桜ケ丘" to 27, "百草園" to 28, "高幡不動" to 29, "南平" to 30,
        "平山城址公園" to 31, "長沼" to 32, "北野" to 33, "京王八王子" to 34,
        "京王多摩川" to 35, "京王稲田堤" to 36, "京王よみうりランド" to 37, "稲城" to 38,
        "若葉台" to 39, "京王永山" to 40, "京王多摩センター" to 41, "京王堀之内" to 42,
        "南大沢" to 43, "多摩境" to 44, "橋本" to 45,
        "府中競馬正門前" to 46, "多摩動物公園" to 47,
        "京王片倉" to 48, "山田" to 49, "めじろ台" to 50, "狭間" to 51, "高尾" to 52, "高尾山口" to 53
    ),
    // 東武東上線・越生線 全46駅完全収録 (TJ01 池袋 〜 TJ39 寄居 / TJ41 一本松 〜 TJ47 越生)
    "TJ" to mapOf(
        "池袋" to 1, "北池袋" to 2, "下板橋" to 3, "大山" to 4, "中板橋" to 5,
        "ときわ台" to 6, "上板橋" to 7, "東武練馬" to 8, "下赤塚" to 9, "成増" to 10,
        "和光市" to 11, "朝霞" to 12, "朝霞台" to 13, "志木" to 14, "柳瀬川" to 15,
        "みずほ台" to 16, "鶴瀬" to 17, "ふじみ野" to 18, "上福岡" to 19, "新河岸" to 20,
        "川越" to 21, "川越市" to 22, "霞ヶ関" to 23, "霞ケ関" to 23, "鶴ヶ島" to 24, "鶴ケ島" to 24,
        "若葉" to 25, "坂戸" to 26, "北坂戸" to 27, "高坂" to 28, "東松山" to 29,
        "森林公園" to 30, "つきのわ" to 31, "武蔵嵐山" to 32, "小川町" to 33, "東武竹沢" to 34,
        "みなみ寄居" to 35, "男衾" to 36, "鉢形" to 37, "玉淀" to 38, "寄居" to 39,
        "一本松" to 41, "西大家" to 42, "川角" to 43, "武州長瀬" to 44, "東毛呂" to 45,
        "武州唐沢" to 46, "越生" to 47
    ),
    // 東武スカイツリーライン・伊勢崎線・亀戸線・大師線 (TS01 浅草 〜 TS30 東武動物公園 / TS41〜44 亀戸線 / TS51 大師前)
    "TS" to mapOf(
        "浅草" to 1, "とうきょうスカイツリー" to 2, "東京スカイツリー" to 2, "押上" to 3, "曳舟" to 4,
        "東向島" to 5, "鐘ヶ淵" to 6, "鐘ケ淵" to 6, "堀切" to 7, "牛田" to 8, "北千住" to 9,
        "小菅" to 10, "五反野" to 11, "梅島" to 12, "西新井" to 13, "竹ノ塚" to 14, "竹の塚" to 14,
        "谷塚" to 15, "草加" to 16, "獨協大学前" to 17, "新田" to 18, "蒲生" to 19,
        "新越谷" to 20, "越谷" to 21, "北越谷" to 22, "大袋" to 23, "せんげん台" to 24,
        "武里" to 25, "一ノ割" to 26, "一の割" to 26, "春日部" to 27, "北春日部" to 28,
        "姫宮" to 29, "東武動物公園" to 30,
        "小村井" to 41, "東あずま" to 42, "亀戸水神" to 43, "亀戸" to 44, "大師前" to 51
    ),
    // 東武伊勢崎線・佐野線・小泉線・桐生線 (TI01 東武動物公園 〜 TI26 伊勢崎 / TI31〜39 佐野線 / TI41〜47 小泉線 / TI51〜58 桐生線)
    "TI" to mapOf(
        "東武動物公園" to 1, "和戸" to 2, "久喜" to 3, "鷲宮" to 4, "花崎" to 5,
        "加須" to 6, "南羽生" to 7, "羽生" to 8, "川俣" to 9, "茂林寺前" to 10,
        "館林" to 11, "多々良" to 12, "県" to 13, "福居" to 14, "東武和泉" to 15,
        "足利市" to 16, "野州山辺" to 17, "韮川" to 18, "太田" to 19, "細谷" to 20,
        "木崎" to 21, "世良田" to 22, "境町" to 23, "剛志" to 24, "新伊勢崎" to 25, "伊勢崎" to 26,
        "渡瀬" to 31, "田島" to 32, "佐野市" to 33, "佐野" to 34, "堀米" to 35,
        "吉水" to 36, "田沼" to 37, "多田" to 38, "葛生" to 39,
        "成島" to 41, "本中野" to 42, "篠塚" to 43, "東小泉" to 44, "小泉町" to 45,
        "西小泉" to 46, "竜舞" to 47,
        "三枚橋" to 51, "治良門橋" to 52, "藪塚" to 53, "阿左美" to 54, "新桐生" to 55,
        "相老" to 56, "新里" to 57, "赤城" to 58
    ),
    // 東武アーバンパークライン・野田線 全35駅完全収録 (TD01 大宮 〜 TD35 船橋)
    "TD" to mapOf(
        "大宮" to 1, "北大宮" to 2, "大宮公園" to 3, "大和田" to 4, "七里" to 5,
        "岩槻" to 6, "東岩槻" to 7, "豊春" to 8, "八木崎" to 9, "春日部" to 10,
        "藤の牛島" to 11, "南桜井" to 12, "川間" to 13, "七光台" to 14, "清水公園" to 15,
        "愛宕" to 16, "野田市" to 17, "梅郷" to 18, "運河" to 19, "江戸川台" to 20,
        "初石" to 21, "流山おおたかの森" to 22, "豊四季" to 23, "柏" to 24, "新柏" to 25,
        "増尾" to 26, "逆井" to 27, "高柳" to 28, "六実" to 29, "新鎌ヶ谷" to 30, "新鎌ケ谷" to 30,
        "鎌ヶ谷" to 31, "鎌ケ谷" to 31, "馬込沢" to 32, "塚田" to 33, "新船橋" to 34, "船橋" to 35
    ),
    // 東武日光線・宇都宮線・鬼怒川線 (TN01 東武動物公園 〜 TN26 東武日光 / TN31〜40 宇都宮線 / TN51〜58 鬼怒川線)
    "TN" to mapOf(
        "東武動物公園" to 1, "杉戸高野台" to 2, "幸手" to 3, "南栗橋" to 4, "栗橋" to 5,
        "新古河" to 6, "柳生" to 7, "板倉東洋大前" to 8, "藤岡" to 9, "静和" to 10,
        "新大平下" to 11, "栃木" to 12, "新栃木" to 13, "合戦場" to 14, "家中" to 15,
        "東武金崎" to 16, "楡木" to 17, "樅山" to 18, "新鹿沼" to 19, "北鹿沼" to 20,
        "板荷" to 21, "下小代" to 22, "明神" to 23, "下今市" to 24, "上今市" to 25, "東武日光" to 26,
        "野州平川" to 31, "野州大塚" to 32, "壬生" to 33, "おもちゃのまち" to 34, "国谷" to 35,
        "獨協医大前" to 36, "安塚" to 37, "西川田" to 38, "江曽島" to 39, "東武宇都宮" to 40,
        "大谷向" to 51, "大桑" to 52, "新高徳" to 53, "小佐越" to 54, "東武ワールドスクウェア" to 55,
        "鬼怒川温泉" to 56, "鬼怒川公園" to 57, "新藤原" to 58
    ),
    // 西武池袋線・秩父線・豊島線・狭山線 (SI01 池袋 〜 SI36 西武秩父 / SI39 豊島園 / SI41〜42 狭山線)
    "SI" to mapOf(
        "池袋" to 1, "椎名町" to 2, "東長崎" to 3, "江古田" to 4, "桜台" to 5,
        "練馬" to 6, "中村橋" to 7, "富士見台" to 8, "練馬高野台" to 9, "石神井公園" to 10,
        "大泉学園" to 11, "保谷" to 12, "ひばりヶ丘" to 13, "ひばりケ丘" to 13, "東久留米" to 14,
        "清瀬" to 15, "秋津" to 16, "所沢" to 17, "西所沢" to 18, "小手指" to 19,
        "狭山ヶ丘" to 20, "狭山ケ丘" to 20, "武蔵藤沢" to 21, "稲荷山公園" to 22, "入間市" to 23,
        "仏子" to 24, "元加治" to 25, "飯能" to 26, "東飯能" to 27, "高麗" to 28,
        "武蔵横手" to 29, "東吾野" to 30, "吾野" to 31, "西吾野" to 32, "正丸" to 33,
        "芦ヶ久保" to 34, "芦ケ久保" to 34, "横瀬" to 35, "西武秩父" to 36,
        "小竹向原" to 37, "新桜台" to 38, "豊島園" to 39, "下山口" to 41, "西武球場前" to 42
    ),
    // 西武新宿線・拝島線 全36駅完全収録 (SS01 西武新宿 〜 SS29 本川越 / SS30 萩山 〜 SS36 拝島)
    "SS" to mapOf(
        "西武新宿" to 1, "高田馬場" to 2, "下落合" to 3, "中井" to 4, "新井薬師前" to 5,
        "沼袋" to 6, "野方" to 7, "都立家政" to 8, "鷺ノ宮" to 9, "下井草" to 10,
        "井荻" to 11, "上井草" to 12, "上石神井" to 13, "武蔵関" to 14, "東伏見" to 15,
        "西武柳沢" to 16, "田無" to 17, "花小金井" to 18, "小平" to 19, "久米川" to 20,
        "東村山" to 21, "所沢" to 22, "航空公園" to 23, "新所沢" to 24, "入曽" to 25,
        "狭山市" to 26, "新狭山" to 27, "南大塚" to 28, "本川越" to 29,
        "萩山" to 30, "小川" to 31, "東大和市" to 32, "玉川上水" to 33, "武蔵砂川" to 34,
        "西武立川" to 35, "拝島" to 36
    ),
    // 西武国分寺線・多摩湖線・多摩川線・山口線・西武園線
    "SK" to mapOf(
        "国分寺" to 1, "恋ヶ窪" to 2, "恋ケ窪" to 2, "鷹の台" to 3, "小川" to 4, "東村山" to 5, "西武園" to 6,
        "一橋学園" to 2, "青梅街道" to 3, "萩山" to 4, "八坂" to 5, "武蔵大和" to 6, "多摩湖" to 7,
        "西武園ゆうえんち" to 25, "白糸台" to 2, "競艇場前" to 3, "是政" to 4
    ),
    // 相鉄本線・いずみ野線・新横浜線 (SO01 横浜 〜 SO18 海老名 / SO31〜37 いずみ野線 / SO51〜52 新横浜線)
    "SO" to mapOf(
        "横浜" to 1, "平沼橋" to 2, "西横浜" to 3, "天王町" to 4, "星川" to 5,
        "和田町" to 6, "上星川" to 7, "西谷" to 8, "鶴ヶ峰" to 9, "鶴ケ峰" to 9,
        "二俣川" to 10, "希望ヶ丘" to 11, "希望ケ丘" to 11, "三ツ境" to 12, "瀬谷" to 13,
        "大和" to 14, "相模大塚" to 15, "さがみ野" to 16, "かしわ台" to 17, "海老名" to 18,
        "南万騎が原" to 31, "緑園都市" to 32, "弥生台" to 33, "いずみ野" to 34,
        "いずみ中央" to 35, "ゆめが丘" to 36, "湘南台" to 37,
        "羽沢横浜国大" to 51, "新横浜" to 52
    ),
    // 東京メトロ 銀座線 (G01 渋谷 〜 G19 浅草)
    "G" to mapOf(
        "渋谷" to 1, "表参道" to 2, "外苑前" to 3, "青山一丁目" to 4, "赤坂見附" to 5,
        "溜池山王" to 6, "虎ノ門" to 7, "新橋" to 8, "銀座" to 9, "京橋" to 10,
        "日本橋" to 11, "三越前" to 12, "神田" to 13, "末広町" to 14, "上野広小路" to 15,
        "上野" to 16, "稲荷町" to 17, "田原町" to 18, "浅草" to 19
    ),
    // 東京メトロ 丸ノ内線 (M01 荻窪 〜 M25 池袋 / 方南町支線)
    "M" to mapOf(
        "荻窪" to 1, "南阿佐ケ谷" to 2, "南阿佐ヶ谷" to 2, "新高円寺" to 3, "東高円寺" to 4,
        "新中野" to 5, "中野坂上" to 6, "西新宿" to 7, "新宿" to 8, "新宿三丁目" to 9,
        "新宿御苑前" to 10, "四谷三丁目" to 11, "四ツ谷" to 12, "赤坂見附" to 13,
        "国会議事堂前" to 14, "霞ケ関" to 15, "霞ヶ関" to 15, "銀座" to 16, "東京" to 17,
        "大手町" to 18, "淡路町" to 19, "御茶ノ水" to 20, "本郷三丁目" to 21, "後楽園" to 22,
        "茗荷谷" to 23, "新大塚" to 24, "池袋" to 25,
        "中野新橋" to 3, "中野富士見町" to 4, "方南町" to 5
    ),
    // 東京メトロ 日比谷線 (H01 中目黒 〜 H22 北千住)
    "H" to mapOf(
        "中目黒" to 1, "恵比寿" to 2, "広尾" to 3, "六本木" to 4, "神谷町" to 5,
        "虎ノ門ヒルズ" to 6, "霞ケ関" to 7, "霞ヶ関" to 7, "日比谷" to 8, "銀座" to 9,
        "東銀座" to 10, "築地" to 11, "八丁堀" to 12, "茅場町" to 13, "人形町" to 14,
        "小伝馬町" to 15, "秋葉原" to 16, "仲御徒町" to 17, "上野" to 18, "入谷" to 19,
        "三ノ輪" to 20, "南千住" to 21, "北千住" to 22
    ),
    // 東京メトロ 東西線 (T01 中野 〜 T23 西船橋)
    "T" to mapOf(
        "中野" to 1, "落合" to 2, "高田馬場" to 3, "早稲田" to 4, "神楽坂" to 5,
        "飯田橋" to 6, "九段下" to 7, "竹橋" to 8, "大手町" to 9, "日本橋" to 10,
        "茅場町" to 11, "門前仲町" to 12, "木場" to 13, "東陽町" to 14, "南砂町" to 15,
        "西葛西" to 16, "葛西" to 17, "浦安" to 18, "南行徳" to 19, "行徳" to 20,
        "妙典" to 21, "原木中山" to 22, "西船橋" to 23
    ),
    // 東京メトロ 千代田線 (C01 代々木上原 〜 C20 北綾瀬)
    "C" to mapOf(
        "代々木上原" to 1, "代々木公園" to 2, "明治神宮前" to 3, "表参道" to 4, "乃木坂" to 5,
        "赤坂" to 6, "国会議事堂前" to 7, "霞ケ関" to 8, "霞ヶ関" to 8, "日比谷" to 9,
        "二重橋前" to 10, "大手町" to 11, "新御茶ノ水" to 12, "湯島" to 13, "根津" to 14,
        "千駄木" to 15, "西日暮里" to 16, "町屋" to 17, "北千住" to 18, "綾瀬" to 19, "北綾瀬" to 20
    ),
    // 東京メトロ 有楽町線 (Y01 和光市 〜 Y24 新木場)
    "Y" to mapOf(
        "和光市" to 1, "地下鉄成増" to 2, "地下鉄赤塚" to 3, "平和台" to 4, "氷川台" to 5,
        "小竹向原" to 6, "千川" to 7, "要町" to 8, "池袋" to 9, "東池袋" to 10,
        "護国寺" to 11, "江戸川橋" to 12, "飯田橋" to 13, "市ケ谷" to 14, "市ヶ谷" to 14,
        "麹町" to 15, "永田町" to 16, "桜田門" to 17, "有楽町" to 18, "銀座一丁目" to 19,
        "新富町" to 20, "月島" to 21, "豊洲" to 22, "辰巳" to 23, "新木場" to 24
    ),
    // 東京メトロ 半蔵門線 (Z01 渋谷 〜 Z14 押上)
    "Z" to mapOf(
        "渋谷" to 1, "表参道" to 2, "青山一丁目" to 3, "永田町" to 4, "半蔵門" to 5,
        "九段下" to 6, "神保町" to 7, "大手町" to 8, "三越前" to 9, "水天宮前" to 10,
        "清澄白河" to 11, "住吉" to 12, "錦糸町" to 13, "押上" to 14
    ),
    // 東京メトロ 南北線 (N01 目黒 〜 N19 赤羽岩淵)
    "N" to mapOf(
        "目黒" to 1, "白金台" to 2, "白金高輪" to 3, "麻布十番" to 4, "六本木一丁目" to 5,
        "溜池山王" to 6, "永田町" to 7, "四ツ谷" to 8, "市ケ谷" to 9, "市ヶ谷" to 9,
        "飯田橋" to 10, "後楽園" to 11, "東大前" to 12, "本駒込" to 13, "駒込" to 14,
        "西ケ原" to 15, "西ヶ原" to 15, "王子" to 16, "王子神谷" to 17, "志茂" to 18, "赤羽岩淵" to 19
    ),
    // 東京メトロ 副都心線 (F01 和光市 〜 F16 渋谷)
    "F" to mapOf(
        "和光市" to 1, "地下鉄成増" to 2, "地下鉄赤塚" to 3, "平和台" to 4, "氷川台" to 5,
        "小竹向原" to 6, "千川" to 7, "要町" to 8, "池袋" to 9, "雑司が谷" to 10,
        "西早稲田" to 11, "東新宿" to 12, "新宿三丁目" to 13, "北参道" to 14, "明治神宮前" to 15, "渋谷" to 16
    ),
    // 都営地下鉄 浅草線 (A01 西馬込 〜 A20 押上)
    "A" to mapOf(
        "西馬込" to 1, "馬込" to 2, "中延" to 3, "戸越" to 4, "五反田" to 5,
        "高輪台" to 6, "泉岳寺" to 7, "三田" to 8, "芝公園" to 9, "大門" to 10,
        "新橋" to 11, "東銀座" to 12, "宝町" to 13, "日本橋" to 14, "人形町" to 15,
        "東日本橋" to 16, "浅草橋" to 17, "蔵前" to 18, "浅草" to 19, "本所吾妻橋" to 20, "押上" to 21
    ),
    // 都営地下鉄 三田線 (I01 目黒 〜 I27 西高島平)
    "I" to mapOf(
        "目黒" to 1, "白金台" to 2, "白金高輪" to 3, "三田" to 4, "芝公園" to 5,
        "御成門" to 6, "内幸町" to 7, "日比谷" to 8, "大手町" to 9, "神保町" to 10,
        "水道橋" to 11, "春日" to 12, "白山" to 13, "千石" to 14, "巣鴨" to 15,
        "西巣鴨" to 16, "新板橋" to 17, "板橋区役所前" to 18, "板橋本町" to 19, "本蓮沼" to 20,
        "志村坂上" to 21, "志村三丁目" to 22, "蓮根" to 23, "西台" to 24, "高島平" to 25,
        "新高島平" to 26, "西高島平" to 27
    ),
    // 都営地下鉄 新宿線 (S01 新宿 〜 S21 本八幡)
    "S" to mapOf(
        "新宿" to 1, "新宿三丁目" to 2, "曙橋" to 3, "市ケ谷" to 4, "市ヶ谷" to 4,
        "九段下" to 5, "神保町" to 6, "小川町" to 7, "岩本町" to 8, "馬喰横山" to 9,
        "浜町" to 10, "森下" to 11, "菊川" to 12, "住吉" to 13, "西大島" to 14,
        "大島" to 15, "東大島" to 16, "船堀" to 17, "一之江" to 18, "瑞江" to 19,
        "篠崎" to 20, "本八幡" to 21
    ),
    // 都営地下鉄 大江戸線 (E01 新宿西口 〜 E38 光が丘)
    "E" to mapOf(
        "新宿西口" to 1, "東新宿" to 2, "若松河田" to 3, "牛込柳町" to 4, "牛込神楽坂" to 5,
        "飯田橋" to 6, "春日" to 7, "本郷三丁目" to 8, "上野御徒町" to 9, "新御徒町" to 10,
        "蔵前" to 11, "両国" to 12, "森下" to 13, "清澄白河" to 14, "門前仲町" to 15,
        "月島" to 16, "勝どき" to 17, "築地市場" to 18, "汐留" to 19, "大門" to 20,
        "赤羽橋" to 21, "麻布十番" to 22, "六本木" to 23, "青山一丁目" to 24, "国立競技場" to 25,
        "代々木" to 26, "新宿" to 27, "都庁前" to 28, "西新宿五丁目" to 29, "中野坂上" to 30,
        "東中野" to 31, "中井" to 32, "落合南長崎" to 33, "新江古田" to 34, "練馬" to 35,
        "豊島園" to 36, "練馬春日町" to 37, "光が丘" to 38
    ),
    // 東急電鉄各線 (TY01〜21, DT01〜27, MG01〜13, OM01〜16, IK01〜15)
    "TY" to mapOf(
        "渋谷" to 1, "代官山" to 2, "中目黒" to 3, "祐天寺" to 4, "学芸大学" to 5,
        "都立大学" to 6, "自由が丘" to 7, "田園調布" to 8, "多摩川" to 9, "新丸子" to 10,
        "武蔵小杉" to 11, "元住吉" to 12, "日吉" to 13, "綱島" to 14, "大倉山" to 15,
        "菊名" to 16, "妙蓮寺" to 17, "白楽" to 18, "東白楽" to 19, "反町" to 20, "横浜" to 21
    ),
    "DT" to mapOf(
        "渋谷" to 1, "池尻大橋" to 2, "三軒茶屋" to 3, "駒沢大学" to 4, "桜新町" to 5,
        "用賀" to 6, "二子玉川" to 7, "二子新地" to 8, "高津" to 9, "溝の口" to 10,
        "梶が谷" to 11, "宮崎台" to 12, "宮前平" to 13, "鷺沼" to 14, "たまプラーザ" to 15,
        "あざみ野" to 16, "江田" to 17, "市が尾" to 18, "藤が丘" to 19, "青葉台" to 20,
        "田奈" to 21, "長津田" to 22, "つくし野" to 23, "すずかけ台" to 24, "南町田グランベリーパーク" to 25,
        "つきみ野" to 26, "中央林間" to 27
    ),
    "MG" to mapOf(
        "目黒" to 1, "不動前" to 2, "武蔵小山" to 3, "西小山" to 4, "洗足" to 5,
        "大岡山" to 6, "奥沢" to 7, "田園調布" to 8, "多摩川" to 9, "新丸子" to 10,
        "武蔵小杉" to 11, "元住吉" to 12, "日吉" to 13
    ),
    "OM" to mapOf(
        "大井町" to 1, "下神明" to 2, "戸越公園" to 3, "中延" to 4, "荏原町" to 5,
        "旗の台" to 6, "北千束" to 7, "大岡山" to 8, "緑が丘" to 9, "自由が丘" to 10,
        "九品仏" to 11, "尾山台" to 12, "等々力" to 13, "上野毛" to 14, "二子玉川" to 15, "溝の口" to 16
    ),
    "IK" to mapOf(
        "五反田" to 1, "大崎広小路" to 2, "戸越銀座" to 3, "荏原中延" to 4, "旗の台" to 5,
        "長原" to 6, "洗足池" to 7, "石川台" to 8, "雪が谷大塚" to 9, "御嶽山" to 10,
        "久が原" to 11, "千鳥町" to 12, "池上" to 13, "蓮沼" to 14, "蒲田" to 15
    ),
    "SH" to mapOf(
        "新横浜" to 1, "新綱島" to 2, "日吉" to 3
    ),
    // 京急電鉄（本線・空港線・逗子線・久里浜線）公式駅ナンバリング
    "KK" to mapOf(
        "品川" to 1, "北品川" to 2, "新馬場" to 3, "青物横丁" to 4, "鮫洲" to 5,
        "立会川" to 6, "大森海岸" to 7, "平和島" to 8, "大森町" to 9, "梅屋敷" to 10,
        "京急蒲田" to 11, "糀谷" to 12, "大鳥居" to 13, "穴守稲荷" to 14, "天空橋" to 15,
        "羽田空港第3ターミナル" to 16, "羽田空港第1・第2ターミナル" to 17,
        "雑色" to 18, "六郷土手" to 19, "京急川崎" to 20, "八丁畷" to 27, "鶴見市場" to 28,
        "京急鶴見" to 29, "花月総持寺" to 30, "生麦" to 31, "京急新子安" to 32, "子安" to 33,
        "神奈川新町" to 34, "京急東神奈川" to 35, "神奈川" to 36, "横浜" to 37, "戸部" to 38,
        "日ノ出町" to 39, "黄金町" to 40, "南太田" to 41, "井土ヶ谷" to 42, "井土ケ谷" to 42,
        "弘明寺" to 43, "上大岡" to 44, "屏風浦" to 45, "杉田" to 46, "京急富岡" to 47,
        "能見台" to 48, "金沢文庫" to 49, "金沢八景" to 50, "六浦" to 51, "神武寺" to 52, "逗子・葉山" to 53,
        "追浜" to 54, "京急田浦" to 55, "安針塚" to 56, "逸見" to 57, "汐入" to 58,
        "横須賀中央" to 59, "県立大学" to 60, "堀ノ内" to 61, "京急大津" to 62, "馬堀海岸" to 63, "浦賀" to 64,
        "新大津" to 65, "北久里浜" to 66, "京急久里浜" to 67, "YRP野比" to 68,
        "京急長沢" to 69, "津久井浜" to 70, "三浦海岸" to 71, "三崎口" to 72
    ),
    // 京成電鉄（本線・押上線・成田スカイアクセス線）公式駅ナンバリング
    "KS" to mapOf(
        "京成上野" to 1, "日暮里" to 2, "新三河島" to 3, "町屋" to 4, "千住大橋" to 5,
        "京成関屋" to 6, "堀切菖蒲園" to 7, "お花茶屋" to 8, "青砥" to 9, "京成高砂" to 10,
        "京成小岩" to 11, "江戸川" to 12, "国府台" to 13, "市川真間" to 14, "菅野" to 15,
        "京成八幡" to 16, "鬼越" to 17, "京成中山" to 18, "東中山" to 19, "京成西船" to 20,
        "海神" to 21, "京成船橋" to 22, "大神宮下" to 23, "船橋競馬場" to 24, "谷津" to 25,
        "京成津田沼" to 26, "京成大久保" to 27, "実籾" to 28, "八千代台" to 29, "京成大和田" to 30,
        "勝田台" to 31, "志津" to 32, "ユーカリが丘" to 33, "京成臼井" to 34, "京成佐倉" to 35,
        "大佐倉" to 36, "京成酒々井" to 37, "宗吾参道" to 38, "公津の杜" to 39, "京成成田" to 40,
        "空港第2ビル" to 41, "成田空港" to 42, "成田湯川" to 43,
        "押上" to 45, "京成曳舟" to 46, "八広" to 47, "四ツ木" to 48, "京成立石" to 49
    ),
    // 京王井の頭線 全17駅完全収録 (IN01 渋谷 〜 IN17 吉祥寺)
    "IN" to mapOf(
        "渋谷" to 1, "神泉" to 2, "駒場東大前" to 3, "池ノ上" to 4, "下北沢" to 5,
        "新代田" to 6, "東松原" to 7, "明大前" to 8, "永福町" to 9, "西永福" to 10,
        "浜田山" to 11, "高井戸" to 12, "富士見ヶ丘" to 13, "富士見ケ丘" to 13, "久我山" to 14,
        "三鷹台" to 15, "井の頭公園" to 16, "吉祥寺" to 17
    ),
    // 小田急小田原線 全47駅完全収録 (OH01 新宿 〜 OH47 小田原)
    "OH" to mapOf(
        "新宿" to 1, "南新宿" to 2, "参宮橋" to 3, "代々木八幡" to 4, "代々木上原" to 5,
        "東北沢" to 6, "下北沢" to 7, "世田谷代田" to 8, "梅ヶ丘" to 9, "梅ケ丘" to 9, "豪徳寺" to 10,
        "経堂" to 11, "千歳船橋" to 12, "祖師ヶ谷大蔵" to 13, "祖師ケ谷大蔵" to 13, "成城学園前" to 14,
        "喜多見" to 15, "狛江" to 16, "和泉多摩川" to 17, "登戸" to 18, "向ヶ丘遊園" to 19, "向ケ丘遊園" to 19,
        "生田" to 20, "読売ランド前" to 21, "百合ヶ丘" to 22, "百合ケ丘" to 22, "新百合ヶ丘" to 23, "新百合ケ丘" to 23,
        "柿生" to 24, "鶴川" to 25, "玉川学園前" to 26, "町田" to 27, "相模大野" to 28,
        "小田急相模原" to 29, "相武台前" to 30, "座間" to 31, "海老名" to 32, "厚木" to 33,
        "本厚木" to 34, "愛甲石田" to 35, "伊勢原" to 36, "鶴巻温泉" to 37, "東海大学前" to 38,
        "秦野" to 39, "渋沢" to 40, "新松田" to 41, "開成" to 42, "栢山" to 43,
        "富水" to 44, "螢田" to 45, "足柄" to 46, "小田原" to 47
    ),
    "OE" to mapOf(
        "相模大野" to 28, "東林間" to 1, "中央林間" to 2, "南林間" to 3, "鶴間" to 4,
        "大和" to 5, "桜ヶ丘" to 6, "高座渋谷" to 7, "長後" to 8, "湘南台" to 9,
        "六会日大前" to 10, "善行" to 11, "藤沢本町" to 12, "藤沢" to 13, "本鵠沼" to 14,
        "鵠沼海岸" to 15, "片瀬江ノ島" to 16
    ),
    "OT" to mapOf(
        "新百合ヶ丘" to 23, "新百合ケ丘" to 23, "五月台" to 1, "栗平" to 2, "黒川" to 3,
        "はるひ野" to 4, "小田急永山" to 5, "小田急多摩センター" to 6, "唐木田" to 7
    ),
    "TX" to mapOf(
        "秋葉原" to 1, "新御徒町" to 2, "浅草" to 3, "南千住" to 4, "北千住" to 5,
        "青井" to 6, "六町" to 7, "八潮" to 8, "三郷中央" to 9, "南流山" to 10,
        "流山セントラルパーク" to 11, "流山おおたかの森" to 12, "柏の葉キャンパス" to 13,
        "柏たなか" to 14, "守谷" to 15, "みらい平" to 16, "みどりの" to 17,
        "万博記念公園" to 18, "研究学園" to 19, "つくば" to 20
    ),
    // JR常磐線快速・中距離・特急 (JJ01 上野 〜 JJ10 取手 ＋ 取手以北 藤代(11)〜いわき(39) の通過駅展開用連番)
    "JJ" to mapOf(
        "品川" to -2, "新橋" to -1, "東京" to 0,
        "上野" to 1, "日暮里" to 2, "三河島" to 3, "南千住" to 4, "北千住" to 5,
        "松戸" to 6, "柏" to 7, "我孫子" to 8, "天王台" to 9, "取手" to 10,
        "藤代" to 11, "龍ケ崎市" to 12, "龍ヶ崎市" to 12, "佐貫" to 12,
        "牛久" to 13, "ひたち野うしく" to 14, "荒川沖" to 15, "土浦" to 16,
        "神立" to 17, "高浜" to 18, "石岡" to 19, "羽鳥" to 20, "岩間" to 21,
        "友部" to 22, "内原" to 23, "赤塚" to 24, "水戸" to 25,
        "勝田" to 26, "佐和" to 27, "東海" to 28, "大甕" to 29, "常陸多賀" to 30,
        "日立" to 31, "小木津" to 32, "十王" to 33, "高萩" to 34, "南中郷" to 35,
        "磯原" to 36, "大津港" to 37, "勿来" to 38, "植田" to 39, "泉" to 40,
        "湯本" to 41, "内郷" to 42, "いわき" to 43
    ),
    // JR常磐線各駅停車 (JL19 綾瀬 〜 JL32 取手)
    "JL" to mapOf(
        "北千住" to 18, "綾瀬" to 19, "亀有" to 20, "金町" to 21, "松戸" to 22,
        "北松戸" to 23, "馬橋" to 24, "新松戸" to 25, "北小金" to 26, "南柏" to 27,
        "柏" to 28, "北柏" to 29, "我孫子" to 30, "天王台" to 31, "取手" to 32
    ),
    // 関東鉄道常総線 (快速列車の通過駅展開用連番: 1 取手 〜 25 下館)
    "JOSO" to mapOf(
        "取手" to 1, "西取手" to 2, "寺原" to 3, "新取手" to 4, "ゆめみ野" to 5,
        "稲戸井" to 6, "戸頭" to 7, "南守谷" to 8, "守谷" to 9, "新守谷" to 10,
        "小絹" to 11, "水海道" to 12, "北水海道" to 13, "中妻" to 14, "三妻" to 15,
        "南石下" to 16, "石下" to 17, "玉村" to 18, "宗道" to 19, "下妻" to 20,
        "大宝" to 21, "騰波ノ江" to 22, "黒子" to 23, "大田郷" to 24, "下館" to 25
    ),
    // JR東日本 中央本線 (CO32 大月 〜 CO51 小淵沢：公式駅ナンバリング完全収録)
    "CO" to mapOf(
        "大月" to 32, "初狩" to 33, "笹子" to 34, "甲斐大和" to 35, "勝沼ぶどう郷" to 36,
        "塩山" to 37, "東山梨" to 38, "山梨市" to 39, "春日居町" to 40, "石和温泉" to 41,
        "酒折" to 42, "甲府" to 43, "竜王" to 44, "塩崎" to 45, "韮崎" to 46,
        "新府" to 47, "穴山" to 48, "日野春" to 49, "長坂" to 50, "小淵沢" to 51
    ),
    // JR東海 東海道本線 (CA00 熱海 〜 CA42 豊橋)
    "CA" to mapOf(
        "熱海" to 0, "函南" to 1, "三島" to 2, "沼津" to 3, "片浜" to 4,
        "原" to 5, "東田子の浦" to 6, "吉原" to 7, "富士" to 8, "富士川" to 9,
        "新蒲原" to 10, "蒲原" to 11, "由比" to 12, "興津" to 13, "清水" to 14,
        "草薙" to 15, "東静岡" to 16, "静岡" to 17, "安倍川" to 18, "用宗" to 19,
        "焼津" to 20, "西焼津" to 21, "藤枝" to 22, "六合" to 23, "島田" to 24,
        "金谷" to 25, "菊川" to 26, "掛川" to 27, "愛野" to 28, "袋井" to 29,
        "御厨" to 30, "磐田" to 31, "豊田町" to 32, "天竜川" to 33, "浜松" to 34,
        "高塚" to 35, "舞阪" to 36, "弁天島" to 37, "新居町" to 38, "鷲津" to 39,
        "新所原" to 40, "二川" to 41, "豊橋" to 42
    ),
    // JR東海 御殿場線 (CB00 国府津 〜 CB18 沼津)
    "CB" to mapOf(
        "国府津" to 0, "下曽我" to 1, "上大井" to 2, "相模金子" to 3, "松田" to 4,
        "東山北" to 5, "山北" to 6, "谷峨" to 7, "駿河小山" to 8, "足柄" to 9,
        "御殿場" to 10, "南御殿場" to 11, "富士岡" to 12, "岩波" to 13, "裾野" to 14,
        "長泉なめり" to 15, "下土狩" to 16, "大岡" to 17, "沼津" to 18
    ),
    // JR東海 身延線 (CC00 富士 〜 CC07 西富士宮)
    "CC" to mapOf(
        "富士" to 0, "柚木" to 1, "竪堀" to 2, "入山瀬" to 3,
        "富士根" to 4, "源道寺" to 5, "富士宮" to 6, "西富士宮" to 7
    )
)

private val RINKAI_NUMBERING_STATIONS = setOf(
    "新木場", "東雲", "国際展示場", "東京テレポート", "天王洲アイル", "品川シーサイド", "大井町"
)

internal fun resolvePrefixOverrideBadgeColor(prefix: String, defaultColor: Color): Color = when (prefix) {
    "R" -> Color(0xFF003894)
    "JC" -> Color(0xFFF15A22)
    "CO" -> Color(0xFF0068B7)
    "CA" -> Color(0xFFF5761A)
    "CB" -> Color(0xFF40743C)
    "CC" -> Color(0xFF6F2D98)
    "JT" -> Color(0xFFF68B1E)
    else -> defaultColor
}

/**
 * 直通運転・会社境界をまたぐ駅ごとの公式ナンバリング記号・枠色・番号を解決する。
 * - 埼京線(JA) ⇄ りんかい線(R)
 * - 中央線快速(JC: 東京〜大月) ⇄ 中央本線(CO: 大月〜甲府〜小淵沢)
 * - JR東日本 東海道線(JT: 東京〜熱海) ⇄ JR東海 東海道本線(CA: 熱海〜静岡〜浜松〜豊橋)
 */
internal fun resolveEffectiveLcdStopNumbering(
    linePrefix: String,
    lineColor: Color,
    stationKanji: String
): Triple<String, Color, String> {
    val clean = cleanStationKanjiKey(stationKanji)
    if (linePrefix.isBlank()) return Triple("", lineColor, "")

    val effectivePrefix = when (linePrefix) {
        "JA" -> if (clean in RINKAI_NUMBERING_STATIONS) "R" else "JA"
        "CO" -> {
            // 大月(CO32)〜小淵沢(CO51)はCO、東京(JC01)〜猿橋(JC31)はJCを自動適用
            if (resolveStationNumberDigits("CO", clean, fallbackNum = 0).isNotBlank()) "CO"
            else if (resolveStationNumberDigits("JC", clean, fallbackNum = 0).isNotBlank()) "JC"
            else "CO"
        }
        "JC" -> {
            // 東京(JC01)〜大月(JC32)はJC、初狩(CO33)〜小淵沢(CO51)へ直通時はCOを自動適用
            if (resolveStationNumberDigits("JC", clean, fallbackNum = 0).isNotBlank()) "JC"
            else if (resolveStationNumberDigits("CO", clean, fallbackNum = 0).isNotBlank()) "CO"
            else "JC"
        }
        "CA" -> {
            // 熱海(CA00)〜豊橋(CA42)はCA、JR東日本区間(東京〜湯河原)はJT
            if (resolveStationNumberDigits("CA", clean, fallbackNum = 0).isNotBlank()) "CA"
            else if (resolveStationNumberDigits("JT", clean, fallbackNum = 0).isNotBlank()) "JT"
            else "CA"
        }
        "JT" -> {
            // 東京(JT01)〜熱海(JT21)はJT、函南(CA01)〜豊橋(CA42)のJR東海区間はCAを自動適用
            if (resolveStationNumberDigits("JT", clean, fallbackNum = 0).isNotBlank()) "JT"
            else if (resolveStationNumberDigits("CA", clean, fallbackNum = 0).isNotBlank()) "CA"
            else "JT"
        }
        else -> linePrefix
    }

    val digits = resolveStationNumberDigits(effectivePrefix, clean, fallbackNum = 0)
    if (digits.isBlank()) return Triple("", lineColor, "")
    val badgeColor = if (lineColor == Color.Unspecified) {
        Color.Unspecified
    } else if (effectivePrefix != linePrefix) {
        resolvePrefixOverrideBadgeColor(effectivePrefix, lineColor)
    } else {
        lineColor
    }
    return Triple(effectivePrefix, badgeColor, digits)
}

fun resolveStationNumberDigits(linePrefix: String, stationKanji: String, fallbackNum: Int): String {
    if (linePrefix.isBlank() || linePrefix == "JOSO") return ""
    val clean = cleanStationKanjiKey(stationKanji)
    val exactMap = stationNumberExactMap[linePrefix]
    if (exactMap != null) {
        val exactNum = exactMap[clean]
            ?: exactMap[clean.replace('ヶ', 'ケ')]
            ?: exactMap[clean.replace('ケ', 'ヶ')]
            ?: return ""
        // 常磐線(JJ)の公式駅ナンバリングは JJ01(上野)〜JJ10(取手) のみ（品川・東京や藤代以北は駅番号なし）
        if (linePrefix == "JJ" && exactNum !in 1..10) return ""
        // JR東海の公式00番駅: 熱海(CA00) / 国府津(CB00) / 富士(CC00)
        if (exactNum < 0 || (exactNum == 0 && linePrefix !in setOf("CA", "CB", "CC"))) return ""
        return String.format("%02d", exactNum)
    }
    return if (fallbackNum > 0) String.format("%02d", fallbackNum.coerceIn(1, 99)) else ""
}

// 主要駅の乗換路線バッジ情報（各乗換駅の全乗換路線を網羅）
fun resolveStationTransferBadges(stationKanji: String, currentPrefix: String): List<TrainTransferBadgeInfo> {
    val clean = cleanStationKanjiKey(stationKanji)
    val rawList = when (clean) {
        "武蔵浦和" -> listOf(
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JM", "武蔵野線", "Musashino Line", Color(0xFFF15A22))
        )
        "南浦和" -> listOf(
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JM", "武蔵野線", "Musashino Line", Color(0xFFF15A22))
        )
        "赤羽" -> listOf(
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JU", "宇都宮・高崎線", "Utsunomiya / Takasaki Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A))
        )
        "大宮" -> listOf(
            TrainTransferBadgeInfo("", "新幹線", "Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JU", "宇都宮・高崎線", "Utsunomiya / Takasaki Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("JA", "埼京・川越線", "Saikyō / Kawagoe Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("TD", "東武アーバンパークライン", "Tōbu Urban Park Line", Color(0xFF00B2E5))
        )
        "池袋" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36)),
            TrainTransferBadgeInfo("Y", "有楽町線", "Yūrakuchō Line", Color(0xFFC1A470)),
            TrainTransferBadgeInfo("F", "副都心線", "Fukutoshin Line", Color(0xFF9C5E31)),
            TrainTransferBadgeInfo("SI", "西武池袋線", "Seibu Ikebukuro Line", Color(0xFFEF7A00)),
            TrainTransferBadgeInfo("TJ", "東武東上線", "Tōbu Tōjō Line", Color(0xFF004098))
        )
        "高田馬場" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("SS", "西武新宿線", "Seibu Shinjuku Line", Color(0xFF00A0C6)),
            TrainTransferBadgeInfo("T", "東西線", "Tōzai Line", Color(0xFF009BBF))
        )
        "新宿" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線快速", "Chūō Line (Rapid)", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("KO", "京王線", "Keiō Line", Color(0xFFDD0077)),
            TrainTransferBadgeInfo("OH", "小田急線", "Odakyū Line", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36)),
            TrainTransferBadgeInfo("S", "都営新宿・大江戸線", "Toei Lines", Color(0xFF6CBB5A))
        )
        "代々木" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("E", "都営大江戸線", "Toei Ōedo Line", Color(0xFFB6007A))
        )
        "渋谷" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("G", "銀座線", "Ginza Line", Color(0xFFFF9500)),
            TrainTransferBadgeInfo("Z", "半蔵門・副都心線", "Hanzōmon / Fukutoshin", Color(0xFF8F76D6)),
            TrainTransferBadgeInfo("TY", "東急東横・田園都市", "Tōkyū Lines", Color(0xFFDA0442)),
            TrainTransferBadgeInfo("IN", "京王井の頭線", "Keiō Inokashira Line", Color(0xFF1D2088))
        )
        "恵比寿" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("H", "日比谷線", "Hibiya Line", Color(0xFFB5B5AC))
        )
        "目黒" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("MG", "東急目黒線", "Tōkyū Meguro Line", Color(0xFF009CD2)),
            TrainTransferBadgeInfo("N", "南北線・三田線", "Namboku / Mita Line", Color(0xFF00AC9B))
        )
        "大崎" -> listOf(
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JA", "埼京線", "Saikyō Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("JS", "湘南新宿ライン", "Shōnan-Shinjuku Line", Color(0xFFE21F26)),
            TrainTransferBadgeInfo("R", "りんかい線", "Rinkai Line", Color(0xFF004098))
        )
        "大井町" -> listOf(
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("OM", "東急大井町線", "Tōkyū Ōimachi Line", Color(0xFFF18C43)),
            TrainTransferBadgeInfo("R", "りんかい線", "Rinkai Line", Color(0xFF004098))
        )
        "品川" -> listOf(
            TrainTransferBadgeInfo("", "新幹線", "Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JT", "東海道・上野東京", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JO", "横須賀線", "Yokosuka Line", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("KK", "京急線", "Keikyū Line", Color(0xFFE5002D))
        )
        "新橋" -> listOf(
            TrainTransferBadgeInfo("JY", "山手・京浜東北", "Yamanote / Keihin-Tōhoku", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JT", "東海道・横須賀線", "Tōkaidō / Yokosuka", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("G", "銀座線", "Ginza Line", Color(0xFFFF9500)),
            TrainTransferBadgeInfo("A", "都営浅草線", "Toei Asakusa Line", Color(0xFFE85298)),
            TrainTransferBadgeInfo("U", "ゆりかもめ", "Yurikamome", Color(0xFF00B2E5))
        )
        "東京" -> listOf(
            TrainTransferBadgeInfo("", "新幹線", "Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JT", "東海道・上野東京", "Tōkaidō / Ueno-Tokyo", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JO", "横須賀・総武快速", "Yokosuka / Sōbu Rapid", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("JE", "京葉線", "Keiyō Line", Color(0xFFC9252F)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36))
        )
        "神田" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("G", "銀座線", "Ginza Line", Color(0xFFFF9500))
        )
        "秋葉原" -> listOf(
            TrainTransferBadgeInfo("JY", "山手・京浜東北", "Yamanote / Keihin-Tōhoku", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("H", "日比谷線", "Hibiya Line", Color(0xFFB5B5AC)),
            TrainTransferBadgeInfo("TX", "つくばエクスプレス", "Tsukuba Express", Color(0xFF003B82))
        )
        "上野" -> listOf(
            TrainTransferBadgeInfo("", "新幹線", "Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JY", "山手・京浜東北", "Yamanote / Keihin-Tōhoku", Color(0xFF9ACD32)),
            TrainTransferBadgeInfo("JT", "宇都宮・高崎・常磐", "Utsunomiya / Jōban", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("G", "銀座線", "Ginza Line", Color(0xFFFF9500)),
            TrainTransferBadgeInfo("H", "日比谷線", "Hibiya Line", Color(0xFFB5B5AC)),
            TrainTransferBadgeInfo("KS", "京成線", "Keisei Line", Color(0xFF005AAA))
        )
        "立川" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JC", "青梅・五日市線", "Ōme / Itsukaichi Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("TT", "多摩モノレール", "Tama Monorail", Color(0xFFEC6800))
        )
        "八王子" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("", "八高線", "Hachikō Line", Color(0xFFA8A39D)),
            TrainTransferBadgeInfo("KO", "京王線(京王八王子)", "Keiō Line", Color(0xFFDD0077))
        )
        "高尾" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線快速", "Chūō Line (Rapid)", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("CO", "中央本線（大月・甲府方面）", "Chūō Main Line", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("KO", "京王高尾線", "Keiō Takao Line", Color(0xFFDD0077))
        )
        "拝島" -> listOf(
            TrainTransferBadgeInfo("JC", "青梅線", "Ōme Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JC", "五日市線", "Itsukaichi Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("", "八高線", "Hachikō Line", Color(0xFFA8A39D)),
            TrainTransferBadgeInfo("SS", "西武拝島線", "Seibu Haijima Line", Color(0xFF00A0C6))
        )
        "東飯能" -> listOf(
            TrainTransferBadgeInfo("", "八高線", "Hachikō Line", Color(0xFFA8A39D)),
            TrainTransferBadgeInfo("SI", "西武池袋・秩父線", "Seibu Line", Color(0xFFEF7A00))
        )
        "高麗川" -> listOf(
            TrainTransferBadgeInfo("", "八高線", "Hachikō Line", Color(0xFFA8A39D)),
            TrainTransferBadgeInfo("", "川越線", "Kawagoe Line", Color(0xFF00AC9A))
        )
        "川越" -> listOf(
            TrainTransferBadgeInfo("", "川越線", "Kawagoe Line", Color(0xFF00AC9A)),
            TrainTransferBadgeInfo("TJ", "東武東上線", "Tōbu Tōjō Line", Color(0xFF004098)),
            TrainTransferBadgeInfo("SS", "西武新宿線(本川越)", "Seibu Line", Color(0xFF00A0C6))
        )
        "西国分寺" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JM", "武蔵野線", "Musashino Line", Color(0xFFF15A22))
        )
        "国分寺" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("SS", "西武国分寺線", "Seibu Kokubunji Line", Color(0xFF00A0C6)),
            TrainTransferBadgeInfo("SS", "西武多摩湖線", "Seibu Tamako Line", Color(0xFFFFB700))
        )
        "武蔵境" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("SW", "西武多摩川線", "Seibu Tamagawa Line", Color(0xFF00A0C6))
        )
        "三鷹" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線快速", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線各停", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("T", "東西線直通", "Tōzai Line", Color(0xFF009BBF))
        )
        "吉祥寺" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("IN", "京王井の頭線", "Keiō Inokashira Line", Color(0xFF1D2088))
        )
        "水戸" -> listOf(
            TrainTransferBadgeInfo("JJ", "常磐線", "Jōban Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "水戸線", "Mito Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "水郡線", "Suigun Line", Color(0xFF339966)),
            TrainTransferBadgeInfo("", "大洗鹿島線", "Ōarai-Kashima Line", Color(0xFFD9381E))
        )
        "勝田" -> listOf(
            TrainTransferBadgeInfo("JJ", "常磐線", "Jōban Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "ひたちなか海浜鉄道湊線", "Minato Line", Color(0xFFFF7F00))
        )
        "友部" -> listOf(
            TrainTransferBadgeInfo("JJ", "常磐線", "Jōban Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "水戸線", "Mito Line", Color(0xFF00B261))
        )
        "取手" -> listOf(
            TrainTransferBadgeInfo("JJ", "常磐線快速", "Jōban Line (Rapid)", Color(0xFF00B261)),
            TrainTransferBadgeInfo("JL", "常磐線各駅停車", "Jōban Line (Local)", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "関東鉄道常総線", "Kantō Railway Jōsō Line", Color(0xFF0080FF))
        )
        "守谷" -> listOf(
            TrainTransferBadgeInfo("TX", "つくばエクスプレス", "Tsukuba Express", Color(0xFF003B82)),
            TrainTransferBadgeInfo("", "関東鉄道常総線", "Kantō Railway Jōsō Line", Color(0xFF0080FF))
        )
        "下館" -> listOf(
            TrainTransferBadgeInfo("", "JR水戸線", "JR Mito Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "関東鉄道常総線", "Kantō Railway Jōsō Line", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("", "真岡鐵道真岡線", "Mooka Railway", Color(0xFF228B22))
        )
        "龍ケ崎市", "佐貫" -> listOf(
            TrainTransferBadgeInfo("JJ", "常磐線", "Jōban Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("", "関東鉄道竜ヶ崎線", "Kantō Railway Ryūgasaki Line", Color(0xFF0080FF))
        )
        "鹿島神宮" -> listOf(
            TrainTransferBadgeInfo("", "JR鹿島線", "JR Kashima Line", Color(0xFFB5651D)),
            TrainTransferBadgeInfo("", "大洗鹿島線", "Ōarai-Kashima Line", Color(0xFFD9381E))
        )
        "上菅谷" -> listOf(
            TrainTransferBadgeInfo("", "水郡線（常陸大宮・大子方面）", "Suigun Main Line", Color(0xFF339966)),
            TrainTransferBadgeInfo("", "水郡線（常陸太田支線）", "Hitachi-Ōta Branch", Color(0xFF339966))
        )
        "荻窪" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36))
        )
        "中野" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("T", "東西線", "Tōzai Line", Color(0xFF009BBF))
        )
        "四ツ谷" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36)),
            TrainTransferBadgeInfo("N", "南北線", "Namboku Line", Color(0xFF00AC9B))
        )
        "市ケ谷", "市ヶ谷" -> listOf(
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("Y", "有楽町線", "Yūrakuchō Line", Color(0xFFC1A470)),
            TrainTransferBadgeInfo("N", "南北線", "Namboku Line", Color(0xFF00AC9B)),
            TrainTransferBadgeInfo("S", "都営新宿線", "Toei Shinjuku Line", Color(0xFF6CBB5A))
        )
        "飯田橋" -> listOf(
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("T", "東西線", "Tōzai Line", Color(0xFF009BBF)),
            TrainTransferBadgeInfo("Y", "有楽町線", "Yūrakuchō Line", Color(0xFFC1A470)),
            TrainTransferBadgeInfo("N", "南北線", "Namboku Line", Color(0xFF00AC9B)),
            TrainTransferBadgeInfo("E", "都営大江戸線", "Toei Ōedo Line", Color(0xFFB6007A))
        )
        "御茶ノ水" -> listOf(
            TrainTransferBadgeInfo("JC", "中央線", "Chūō Line", Color(0xFFF15A22)),
            TrainTransferBadgeInfo("JB", "中央・総武線", "Chūō-Sōbu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("M", "丸ノ内線", "Marunouchi Line", Color(0xFFF62E36)),
            TrainTransferBadgeInfo("C", "千代田線(新御茶ノ水)", "Chiyoda Line", Color(0xFF00BB85))
        )
        "分倍河原" -> listOf(
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("KO", "京王線", "Keiō Line", Color(0xFFDD0077))
        )
        "府中本町" -> listOf(
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("JM", "武蔵野線", "Musashino Line", Color(0xFFF15A22))
        )
        "登戸" -> listOf(
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("OH", "小田急線", "Odakyū Line", Color(0xFF007ED5))
        )
        "武蔵溝ノ口" -> listOf(
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("DT", "東急田園都市・大井町", "Tōkyū Lines", Color(0xFF20A288))
        )
        "武蔵小杉" -> listOf(
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("JO", "横須賀・湘南新宿", "Yokosuka / Shōnan-Shinjuku", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("TY", "東急東横・目黒線", "Tōkyū Lines", Color(0xFFDA0442))
        )
        "川崎" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道・上野東京", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JK", "京浜東北線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JN", "南武線", "Nambu Line", Color(0xFFFFD400)),
            TrainTransferBadgeInfo("KK", "京急線(京急川崎)", "Keikyū Line", Color(0xFFE5002D))
        )
        "橋本" -> listOf(
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("", "相模線", "Sagami Line", Color(0xFF009793)),
            TrainTransferBadgeInfo("KO", "京王相模原線", "Keiō Sagamihara Line", Color(0xFFDD0077))
        )
        "町田" -> listOf(
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("OH", "小田急線", "Odakyū Line", Color(0xFF007ED5))
        )
        "長津田" -> listOf(
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("DT", "東急田園都市線", "Tōkyū Den-en-toshi", Color(0xFF20A288)),
            TrainTransferBadgeInfo("KD", "こどもの国線", "Kodomonokuni Line", Color(0xFF007ED5))
        )
        "中山" -> listOf(
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("G", "横浜市営地下鉄グリーンライン", "Subway Green Line", Color(0xFF00B261))
        )
        "新横浜" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("B", "横浜市営地下鉄・東急・相鉄新横浜線", "Subway / Tōkyū / Sōtetsu", Color(0xFF2563EB))
        )
        "菊名" -> listOf(
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("TY", "東急東横線", "Tōkyū Tōyoko Line", Color(0xFFDA0442))
        )
        "東神奈川" -> listOf(
            TrainTransferBadgeInfo("JK", "京浜東北・根岸線", "Keihin-Tōhoku Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("JH", "横浜線", "Yokohama Line", Color(0xFF80C241)),
            TrainTransferBadgeInfo("KK", "京急線(京急東神奈川)", "Keikyū Line", Color(0xFFE5002D))
        )
        "横浜" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道・横須賀・湘南新宿", "JR Lines", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JK", "京浜東北・根岸・横浜線", "Keihin-Tōhoku / Yokohama", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("TY", "東急東横・みなとみらい", "Tōkyū / Minatomirai", Color(0xFFDA0442)),
            TrainTransferBadgeInfo("KK", "京急線", "Keikyū Line", Color(0xFFE5002D)),
            TrainTransferBadgeInfo("SO", "相鉄線", "Sōtetsu Line", Color(0xFF004098)),
            TrainTransferBadgeInfo("B", "横浜市営地下鉄ブルーライン", "Subway Blue Line", Color(0xFF2563EB))
        )
        "桜木町", "関内" -> listOf(
            TrainTransferBadgeInfo("JK", "根岸・京浜東北・横浜線", "Negishi / Yokohama Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("B", "横浜市営地下鉄ブルーライン", "Subway Blue Line", Color(0xFF2563EB))
        )
        "大船" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道・上野東京", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("JO", "横須賀・湘南新宿", "Yokosuka / Shōnan-Shinjuku", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("JK", "根岸線", "Negishi Line", Color(0xFF00B2E5)),
            TrainTransferBadgeInfo("SM", "湘南モノレール", "Shōnan Monorail", Color(0xFFDC2626))
        )
        "明大前" -> listOf(
            TrainTransferBadgeInfo("KO", "京王線", "Keiō Line", Color(0xFFDD0077)),
            TrainTransferBadgeInfo("IN", "京王井の頭線", "Keiō Inokashira Line", Color(0xFF1D2088))
        )
        "調布" -> listOf(
            TrainTransferBadgeInfo("KO", "京王線", "Keiō Line", Color(0xFFDD0077)),
            TrainTransferBadgeInfo("KO", "京王相模原線", "Keiō Sagamihara Line", Color(0xFFDD0077))
        )
        "高幡不動" -> listOf(
            TrainTransferBadgeInfo("KO", "京王線・動物園線", "Keiō Line", Color(0xFFDD0077)),
            TrainTransferBadgeInfo("TT", "多摩モノレール", "Tama Monorail", Color(0xFFEC6800))
        )
        "北野" -> listOf(
            TrainTransferBadgeInfo("KO", "京王線", "Keiō Line", Color(0xFFDD0077)),
            TrainTransferBadgeInfo("KO", "京王高尾線", "Keiō Takao Line", Color(0xFFDD0077))
        )
        "大月" -> listOf(
            TrainTransferBadgeInfo("CO", "中央本線（甲府方面）", "Chūō Main Line", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("FJ", "富士急行線", "Fujikyu Railway", Color(0xFFE60012))
        )
        "甲府" -> listOf(
            TrainTransferBadgeInfo("CO", "中央本線", "Chūō Main Line", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("CC", "身延線", "Minobu Line", Color(0xFF6F2D98))
        )
        "小淵沢" -> listOf(
            TrainTransferBadgeInfo("CO", "中央本線", "Chūō Main Line", Color(0xFF0068B7)),
            TrainTransferBadgeInfo("", "小海線", "Koumi Line", Color(0xFF2E8B57))
        )
        // === JR東日本・JR東海 東海道線・御殿場線・身延線・接続各線主要乗換駅 ===
        "藤沢" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道線", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("OE", "小田急江ノ島線", "Odakyū Enoshima Line", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("EN", "江ノ島電鉄線", "Enoden", Color(0xFF009944))
        )
        "茅ケ崎", "茅ヶ崎" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道線", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("", "相模線", "Sagami Line", Color(0xFF009793))
        )
        "海老名" -> listOf(
            TrainTransferBadgeInfo("OH", "小田急小田原線", "Odakyū Odawara Line", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("SO", "相鉄本線", "Sōtetsu Main Line", Color(0xFF002060)),
            TrainTransferBadgeInfo("", "相模線", "Sagami Line", Color(0xFF009793))
        )
        "厚木" -> listOf(
            TrainTransferBadgeInfo("OH", "小田急小田原線", "Odakyū Odawara Line", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("", "相模線", "Sagami Line", Color(0xFF009793))
        )
        "国府津" -> listOf(
            TrainTransferBadgeInfo("JT", "東海道線", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("CB", "御殿場線", "Gotemba Line", Color(0xFF40743C))
        )
        "松田" -> listOf(
            TrainTransferBadgeInfo("CB", "御殿場線", "Gotemba Line", Color(0xFF40743C)),
            TrainTransferBadgeInfo("OH", "小田急小田原線（新松田）", "Odakyū Odawara Line (Shin-Matsuda)", Color(0xFF007ED5))
        )
        "新松田" -> listOf(
            TrainTransferBadgeInfo("OH", "小田急小田原線", "Odakyū Odawara Line", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("CB", "JR御殿場線（松田）", "JR Gotemba Line (Matsuda)", Color(0xFF40743C))
        )
        "小田原" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JT", "東海道線", "Tōkaidō Line", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("OH", "小田急小田原線・箱根登山線", "Odakyū / Hakone Tozan", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("ID", "伊豆箱根鉄道大雄山線", "Daiyūzan Line", Color(0xFF0072BC))
        )
        "箱根湯本" -> listOf(
            TrainTransferBadgeInfo("OH", "小田急・箱根登山線（小田原方面）", "Odakyū / Hakone Tozan", Color(0xFF007ED5)),
            TrainTransferBadgeInfo("OH", "箱根登山電車（強羅方面）", "Hakone Tozan Railway", Color(0xFFEA580C))
        )
        "熱海" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("JT", "東海道線（小田原・東京方面）", "Tōkaidō Line (JR East)", Color(0xFFF68B1E)),
            TrainTransferBadgeInfo("CA", "東海道本線（三島・静岡方面）", "Tōkaidō Line (JR Central)", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("JT", "伊東線", "Itō Line", Color(0xFF00B261))
        )
        "伊東" -> listOf(
            TrainTransferBadgeInfo("JT", "伊東線", "Itō Line", Color(0xFF00B261)),
            TrainTransferBadgeInfo("IZ", "伊豆急行線", "Izukyū Line", Color(0xFF0088CE))
        )
        "三島" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("IS", "伊豆箱根鉄道駿豆線", "Izuhakone Sunzu Line", Color(0xFF0072BC))
        )
        "沼津" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("CB", "御殿場線", "Gotemba Line", Color(0xFF40743C))
        )
        "吉原" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("", "岳南電車", "Gakunan Railway", Color(0xFFEA580C))
        )
        "富士" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("CC", "身延線", "Minobu Line", Color(0xFF6F2D98))
        )
        "清水" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("S", "静岡鉄道（新清水）", "Shizuoka Railway", Color(0xFF009944))
        )
        "草薙" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("S", "静岡鉄道（草薙）", "Shizuoka Railway", Color(0xFF009944))
        )
        "東静岡" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("S", "静岡鉄道（長沼）", "Shizuoka Railway (Naganuma)", Color(0xFF009944))
        )
        "静岡" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("S", "静岡鉄道（新静岡）", "Shizuoka Railway", Color(0xFF009944))
        )
        "金谷" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("", "大井川鐵道大井川本線", "Ōigawa Railway", Color(0xFF15803D))
        )
        "掛川" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("", "天竜浜名湖鉄道", "Tenryū Hamanako Line", Color(0xFFEA580C))
        )
        "浜松" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("ET", "遠州鉄道（新浜松）", "Enshū Railway", Color(0xFFDC2626))
        )
        "新所原" -> listOf(
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("", "天竜浜名湖鉄道", "Tenryū Hamanako Line", Color(0xFFEA580C))
        )
        "豊橋" -> listOf(
            TrainTransferBadgeInfo("", "東海道新幹線", "Tōkaidō Shinkansen", Color(0xFF0080FF)),
            TrainTransferBadgeInfo("CA", "東海道本線", "Tōkaidō Line", Color(0xFFF5761A)),
            TrainTransferBadgeInfo("CD", "飯田線", "Iida Line", Color(0xFF75A9D7)),
            TrainTransferBadgeInfo("NH", "名鉄名古屋本線", "Meitetsu Nagoya Line", Color(0xFFD12027)),
            TrainTransferBadgeInfo("", "豊橋鉄道渥美線・市内線", "Toyohashi Railroad", Color(0xFFE11D48))
        )
        else -> emptyList()
    }
    return rawList.filter { badge ->
        val keepSamePrefix = (clean == "立川" && badge.nameJp.contains("青梅")) ||
            (clean in setOf("調布", "北野")) ||
            (clean == "熱海" && badge.nameJp.contains("伊東"))
        badge.prefix.isBlank() || badge.prefix != currentPrefix || keepSamePrefix
    }
}

private val stationHiraganaMap = mapOf(
    // 埼京線・川越線・りんかい線
    "大宮" to "おおみや", "北与野" to "きたよの", "与野本町" to "よのほんまち", "南与野" to "みなみよの",
    "中浦和" to "なかうらわ", "武蔵浦和" to "むさしうらわ", "北戸田" to "きたとだ", "戸田" to "とだ",
    "戸田公園" to "とだこうえん", "浮間舟渡" to "うきまふなど", "北赤羽" to "きたあかばね", "赤羽" to "あかばね",
    "十条" to "じゅうじょう", "板橋" to "いたばし", "池袋" to "いけぶくろ", "新宿" to "しんじゅく",
    "渋谷" to "しぶや", "恵比寿" to "えびす", "大崎" to "おおさき", "大井町" to "おおいまち",
    "品川シーサイド" to "しながわしーさいど", "天王洲アイル" to "てんのうずあいる",
    "東京テレポート" to "とうきょうてれぽーと", "国際展示場" to "こくさいてんじじょう",
    "東雲" to "しののめ", "新木場" to "しんきば",
    "日進" to "にっしん", "西大宮" to "にしおおみや", "指扇" to "さしおうぎ", "南古谷" to "みなみふるや",
    "川越" to "かわごえ", "西川越" to "にしかわごえ", "的場" to "まとば", "笠幡" to "かさはた",
    "武蔵高萩" to "むさしたかはぎ", "高麗川" to "こまがわ",

    // 八高線（八王子〜高麗川〜高崎）
    "北八王子" to "きたはちおうじ", "小宮" to "こみや", "東福生" to "ひがしふっさ",
    "箱根ケ崎" to "はこねがさき", "箱根ヶ崎" to "はこねがさき", "金子" to "かねこ", "東飯能" to "ひがしはんのう",
    "毛呂" to "もろ", "越生" to "おごせ", "明覚" to "みょうかく", "小川町" to "おがわまち",
    "竹沢" to "たけざわ", "折原" to "おりはら", "寄居" to "よりい", "用土" to "ようど",
    "松久" to "まつひさ", "児玉" to "こだま", "丹荘" to "たんしょう", "群馬藤岡" to "ぐんまふじおか",
    "北藤岡" to "きたふじおか", "倉賀野" to "くらがの", "高崎" to "たかさき",

    // 中央線・青梅線・五日市線・中央総武線
    "東京" to "とうきょう", "神田" to "かんだ", "御茶ノ水" to "おちゃのみず", "水道橋" to "すいどうばし",
    "飯田橋" to "いいだばし", "市ケ谷" to "いちがや", "市ヶ谷" to "いちがや", "四ツ谷" to "よつや",
    "信濃町" to "しなのまち", "千駄ケ谷" to "せんだがや", "千駄ヶ谷" to "せんだがや",
    "代々木" to "よよぎ", "大久保" to "おおくぼ", "東中野" to "ひがしなかの",
    "中野" to "なかの", "高円寺" to "こうえんじ", "阿佐ケ谷" to "あさがや", "阿佐ヶ谷" to "あさがや",
    "荻窪" to "おぎくぼ", "西荻窪" to "にしおぎくぼ", "吉祥寺" to "きちじょうじ", "三鷹" to "みたか",
    "武蔵境" to "むさしさかい", "東小金井" to "ひがしこがねい", "武蔵小金井" to "むさしこがねい",
    "国分寺" to "こくぶんじ", "西国分寺" to "にしこくぶんじ", "国立" to "くにたち", "立川" to "たちかわ",
    "日野" to "ひの", "豊田" to "とよだ", "八王子" to "はちおうじ", "西八王子" to "にしはちおうじ",
    "高尾" to "たかお", "高尾山口" to "たかおさんぐち",
    "相模湖" to "さがみこ", "藤野" to "ふじの", "上野原" to "うえのはら", "四方津" to "しおつ",
    "梁川" to "やながわ", "鳥沢" to "とりさわ", "猿橋" to "さるはし", "大月" to "おおつき",
    "初狩" to "はつかり", "笹子" to "ささご", "甲斐大和" to "かいやまと", "勝沼ぶどう郷" to "かつぬまぶどうきょう",
    "塩山" to "えんざん", "東山梨" to "ひがしやまなし", "山梨市" to "やまなしし", "春日居町" to "かすがいちょう",
    "石和温泉" to "いさわおんせん", "酒折" to "さかおり", "甲府" to "こうふ",
    "竜王" to "りゅうおう", "塩崎" to "しおざき", "韮崎" to "にらさき", "新府" to "しんぷ",
    "穴山" to "あなやま", "日野春" to "ひのはる", "長坂" to "ながさか", "小淵沢" to "こぶちざわ",
    "西立川" to "にしたちかわ", "東中神" to "ひがしなかがみ", "中神" to "なかがみ", "昭島" to "あきしま",
    "拝島" to "はいじま", "牛浜" to "うしはま", "福生" to "ふっさ", "羽村" to "はむら",
    "小作" to "おざく", "河辺" to "かべ", "東青梅" to "ひがしおうめ", "青梅" to "おうめ",
    "宮ノ平" to "みやのたいら", "日向和田" to "ひなたわだ", "石神前" to "いしがみまえ",
    "二俣尾" to "ふたまたお", "軍畑" to "いくさばた", "沢井" to "さわい", "御嶽" to "みたけ",
    "川井" to "かわい", "古里" to "こり", "鳩ノ巣" to "はとのす", "白丸" to "しろまる", "奥多摩" to "おくたま",
    "熊川" to "くまがわ", "東秋留" to "ひがしあきる", "秋川" to "あきがわ", "武蔵引田" to "むさしひきだ",
    "武蔵増戸" to "むさしますこ", "武蔵五日市" to "むさしいつかいち",

    // 横浜線・根岸線・相模線
    "東神奈川" to "ひがしかながわ", "大口" to "おおぐち", "菊名" to "きくな", "新横浜" to "しんよこはま",
    "小机" to "こづくえ", "鴨居" to "かもい", "中山" to "なかやま", "十日市場" to "とおかいちば",
    "長津田" to "ながつた", "成瀬" to "なるせ", "町田" to "まちだ", "古淵" to "こぶち",
    "淵野辺" to "ふちのべ", "矢部" to "やべ", "相模原" to "さがみはら", "橋本" to "はしもと",
    "相原" to "あいはら", "八王子みなみ野" to "はちおうじみなみの", "片倉" to "かたくら",
    "横浜" to "よこはま", "桜木町" to "さくらぎちょう", "関内" to "かんない", "石川町" to "いしかわちょう",
    "山手" to "やまて", "根岸" to "ねぎし", "磯子" to "いそご", "新杉田" to "しんすぎた",
    "洋光台" to "ようこうだい", "港南台" to "こうなんだい", "本郷台" to "ほんごうだい", "大船" to "おおふな",
    "南橋本" to "みなみはしもと", "上溝" to "かみみぞ", "番田" to "ばんだ", "原当麻" to "はらたいま",
    "下溝" to "しもみぞ", "相武台下" to "そうぶだいした", "入谷" to "いりや", "海老名" to "えびな",
    "厚木" to "あつぎ", "社家" to "しゃけ", "門沢橋" to "かどさわばし", "倉見" to "くらみ",
    "宮山" to "みややま", "寒川" to "さむかわ", "香川" to "かがわ", "北茅ケ崎" to "きたちがさき",
    "北茅ヶ崎" to "きたちがさき", "茅ケ崎" to "ちがさき", "茅ヶ崎" to "ちがさき",

    // 南武線・武蔵野線・鶴見線
        "八丁畷" to "はっちょうなわて", "川崎新町" to "かわさきしんまち", "小田栄" to "おださかえ", "浜川崎" to "はまかわさき",
    "国道" to "こくどう", "鶴見小野" to "つるみおの", "弁天橋" to "べんてんばし", "浅野" to "あさの",
    "安善" to "あんぜん", "武蔵白石" to "むさししろいし", "昭和" to "しょうわ", "扇町" to "おうぎまち",
    "新芝浦" to "しんしばうら", "海芝浦" to "うみしばうら", "大川" to "おおかわ",
    "二俣新町" to "ふたまたしんまち", "新習志野" to "しんならしの", "幕張豊砂" to "まくはりとよすな",
    "検見川浜" to "けみがわはま", "稲毛海岸" to "いなげかいがん", "千葉みなと" to "ちばみなと",
    "新川崎" to "しんかわさき", "西大井" to "にしおおい", "新日本橋" to "しんにほんばし", "馬喰町" to "ばくろちょう",
    "北鎌倉" to "きたかまくら", "鎌倉" to "かまくら", "逗子" to "ずし", "東逗子" to "ひがしずし",
    "田浦" to "たうら", "横須賀" to "よこすか", "衣笠" to "きぬがさ", "久里浜" to "くりはま",
    "川崎" to "かわさき", "尻手" to "しって", "矢向" to "やこう", "鹿島田" to "かしまだ",
    "平間" to "ひらま", "向河原" to "むかいがわら", "武蔵小杉" to "むさしこすぎ",
    "武蔵中原" to "むさしなかはら", "武蔵新城" to "むさししんじょう", "武蔵溝ノ口" to "むさしみぞのくち",
    "津田山" to "つだやま", "久地" to "くじ", "宿河原" to "しゅくがわら", "登戸" to "のぼりと",
    "中野島" to "なかのしま", "稲田堤" to "いなだづつみ", "矢野口" to "やのくち",
    "稲城長沼" to "いなぎながぬま", "南多摩" to "みなみたま", "府中本町" to "ふちゅうほんまち",
    "分倍河原" to "ぶばいがわら", "西府" to "にしふ", "谷保" to "やほ", "矢川" to "やがわ", "西国立" to "にしくにたち",
    "北府中" to "きたふちゅう", "新小平" to "しんこだいら", "新秋津" to "しんあきつ",
    "東所沢" to "ひがしところざわ", "新座" to "にいざ", "北朝霞" to "きたあさか", "西浦和" to "にしうらわ",
    "南浦和" to "みなみうらわ", "東浦和" to "ひがしうらわ", "東川口" to "ひがしかわぐち",
    "南越谷" to "みなみこしがや", "越谷レイクタウン" to "こしがやれいくたうん", "吉川" to "よしかわ",
    "吉川美南" to "よしかわみなみ", "新三郷" to "しんみさと", "三郷" to "みさと",
    "南流山" to "みなみながれやま", "新松戸" to "しんまつど", "新八柱" to "しんやはしら",
    "東松戸" to "ひがしまつど", "市川大野" to "いちかわおおの", "船橋法典" to "ふなばしほうてん", "西船橋" to "にしふなばし",

    // 山手線・京浜東北線・東海道線・宇都宮線・高崎線・常磐線・総武線・京葉線主要駅
    "品川" to "しながわ", "高輪ゲートウェイ" to "たかなわげーとうぇい", "田町" to "たまち",
    "浜松町" to "はままつちょう", "新橋" to "しんばし", "有楽町" to "ゆうらくちょう",
    "秋葉原" to "あきはばら", "御徒町" to "おかちまち", "上野" to "うえの", "鶯谷" to "うぐいすだに",
    "日暮里" to "にっぽり", "西日暮里" to "にしにっぽり", "田端" to "たばた", "駒込" to "こまごめ",
    "巣鴨" to "すがも", "大塚" to "おおつか", "目白" to "めじろ", "高田馬場" to "たかだのばば",
    "新大久保" to "しんおおくぼ", "原宿" to "はらじゅく", "目黒" to "めぐろ", "五反田" to "ごたんだ",
    "大森" to "おおもり", "蒲田" to "かまた", "鶴見" to "つるみ", "新子安" to "しんこやす",
    "保土ケ谷" to "ほどがや", "東戸塚" to "ひがしとつか", "戸塚" to "とつか", "藤沢" to "ふじさわ",
    "辻堂" to "つじどう", "平塚" to "ひらつか", "大磯" to "おおいそ", "二宮" to "にのみや",
    "国府津" to "こうづ", "鴨宮" to "かものみや", "小田原" to "おだわら", "熱海" to "あたみ",
    // JR東海 東海道本線（函南〜静岡〜浜松〜豊橋）
    "函南" to "かんなみ", "三島" to "みしま", "沼津" to "ぬまづ", "片浜" to "かたはま",
    "原" to "はら", "東田子の浦" to "ひがしたごのうら", "吉原" to "よしわら", "富士" to "ふじ",
    "富士川" to "ふじかわ", "新蒲原" to "しんかんばら", "蒲原" to "かんばら", "由比" to "ゆい",
    "興津" to "おきつ", "清水" to "しみず", "草薙" to "くさなぎ", "東静岡" to "ひがししずおか",
    "静岡" to "しずおか", "安倍川" to "あべかわ", "用宗" to "もちむね", "焼津" to "やいづ",
    "西焼津" to "にしやいづ", "藤枝" to "ふじえだ", "六合" to "ろくごう", "島田" to "しまだ",
    "金谷" to "かなや", "菊川" to "きくがわ", "掛川" to "かけがわ", "愛野" to "あいの",
    "袋井" to "ふくろい", "御厨" to "みくりや", "磐田" to "いわた", "豊田町" to "とよだちょう",
    "天竜川" to "てんりゅうがわ", "浜松" to "はままつ", "高塚" to "たかつか", "舞阪" to "まいさか",
    "弁天島" to "べんてんじま", "新居町" to "あらいまち", "鷲津" to "わしづ", "新所原" to "しんじょはら",
    "二川" to "ふたがわ", "豊橋" to "とよはし",
    // JR東海 御殿場線（CB01 下曽我 〜 CB17 大岡）・身延線（CC01 柚木 〜 CC07 西富士宮）
    "下曽我" to "しもそが", "上大井" to "かみおおい", "相模金子" to "さがみかねこ", "松田" to "まつだ",
    "東山北" to "ひがしやまきた", "山北" to "やまきた", "谷峨" to "やが", "駿河小山" to "するがおやま",
    "足柄" to "あしがら", "御殿場" to "ごてんば", "南御殿場" to "みなみごてんば", "富士岡" to "ふじおか",
    "岩波" to "いわなみ", "裾野" to "すその", "長泉なめり" to "ながいずみなめり", "下土狩" to "しもとがり",
    "大岡" to "おおおか",
    "柚木" to "ゆのき", "竪堀" to "たてぼり", "入山瀬" to "いりやませ", "富士根" to "ふじね",
    "源道寺" to "げんどうじ", "富士宮" to "ふじのみや", "西富士宮" to "にしふじのみや",
    "上中里" to "かみなかざと", "王子" to "おうじ", "東十条" to "ひがしじゅうじょう",
    "川口" to "かわぐち", "西川口" to "にしかわぐち", "蕨" to "わらび", "浦和" to "うらわ",
    "北浦和" to "きたうらわ", "与野" to "よの", "さいたま新都心" to "さいたましんとしん",
    "土呂" to "とろ", "東大宮" to "ひがしおおみや", "蓮田" to "はすだ", "白岡" to "しらおか",
    "新白岡" to "しんしらおか", "久喜" to "くき", "東鷲宮" to "ひがしわしのみや", "栗橋" to "くりはし",
    "古河" to "こが", "小山" to "おやま", "宇都宮" to "うつのみや",
    "宮原" to "みやはら", "上尾" to "あげお", "北上尾" to "きたあげお", "桶川" to "おけがわ",
    "北本" to "きたもと", "鴻巣" to "こうのす", "北鴻巣" to "きたこうのす", "吹上" to "ふきあげ",
    "行田" to "ぎょうだ", "熊谷" to "くまがや", "籠原" to "かごはら", "深谷" to "ふかや",
    "岡部" to "おかべ", "本庄" to "ほんじょう", "神保原" to "じんぼはら", "新町" to "しんまち",
    "三河島" to "みかわしま", "南千住" to "みなみせんじゅ", "北千住" to "きたせんじゅ",
    "綾瀬" to "あやせ", "亀有" to "かめあり", "金町" to "かなまち", "松戸" to "まつど",
    "柏" to "かしわ", "我孫子" to "あびこ", "取手" to "とりで", "土浦" to "つちうら", "水戸" to "みと",
    "浅草橋" to "あさくさばし", "両国" to "りょうごく", "錦糸町" to "きんしちょう", "亀戸" to "かめいど",
    "平井" to "ひらい", "新小岩" to "しんこいわ", "小岩" to "こいわ", "市川" to "いちかわ",
    "本八幡" to "もとやわた", "下総中山" to "しもうさなかやま", "船橋" to "ふなばし",
    "東船橋" to "ひがしふなばし", "津田沼" to "つだぬま", "幕張本郷" to "まくはりほんごう",
    "幕張" to "まくはり", "新検見川" to "しんけみがわ", "稲毛" to "いなげ", "西千葉" to "にしちば", "千葉" to "ちば",
    "八丁堀" to "はっちょうぼり", "越中島" to "えっちゅうじま", "潮見" to "しおみ",
    "葛西臨海公園" to "かさいりんかいこうえん", "舞浜" to "まいはま", "新浦安" to "しんうらやす",
    "市川塩浜" to "いちかわしおはま", "南船橋" to "みなみふなばし", "海浜幕張" to "かいひんまくはり", "蘇我" to "そが",

    // 京王線・小田急線・西武線・東武線・多摩モノレール主要駅
    "京王八王子" to "けいおうはちおうじ", "北野" to "きたの", "長沼" to "ながぬま",
    "平山城址公園" to "ひらやまじょうしこうえん", "南平" to "みなみだいら", "高幡不動" to "たかはたふどう",
    "百草園" to "もぐさえん", "聖蹟桜ヶ丘" to "せいせきさくらがおか", "中河原" to "なかがわら",
    "府中" to "ふちゅう", "東府中" to "ひがしふちゅう", "多磨霊園" to "たまれいえん",
    "武蔵野台" to "むさしのだい", "飛田給" to "とびたきゅう", "西調布" to "にしちょうふ",
    "調布" to "ちょうふ", "布田" to "ふだ", "国領" to "こくりょう", "柴崎" to "しばさき",
    "つつじヶ丘" to "つつじがおか", "仙川" to "せんがわ", "千歳烏山" to "ちとせからすやま",
    "芦花公園" to "ろかこうえん", "八幡山" to "はちまんやま", "上北沢" to "かみきたざわ",
    "桜上水" to "さくらじょうすい", "下高井戸" to "しもたかいど", "明大前" to "めいだいまえ",
    "代田橋" to "だいたばし", "笹塚" to "ささづか", "幡ヶ谷" to "はたがや", "初台" to "はつだい",
    "京王片倉" to "けいおうかたくら", "山田" to "やまだ", "めじろ台" to "めじろだい", "狭間" to "はざま",
    "南大沢" to "みなみおおさわ", "京王多摩センター" to "けいおうたまセンター", "京王堀之内" to "けいおうほりのうち",
    "京王永山" to "けいおうながやま", "若葉台" to "わかばだい", "稲城" to "いなぎ",
    "京王よみうりランド" to "けいおうよみうりらんど", "京王稲田堤" to "けいおういなだづつみ", "京王多摩川" to "けいおうたまがわ",
    "代々木上原" to "よよぎうえはら", "下北沢" to "しもきたざわ", "経堂" to "きょうどう",
    "成城学園前" to "せいじょうがくえんまえ", "新百合ヶ丘" to "しんゆりがおか", "相模大野" to "さがみおおの",
    "本厚木" to "ほんあつぎ",

    // 茨城県・常磐線・つくばエクスプレス・水戸線・水郡線・常総線・竜ヶ崎線・大洗鹿島線・湊線・鹿島線 全駅
    "北松戸" to "きたまつど", "馬橋" to "まばし", "北小金" to "きたこがね", "南柏" to "みなみかしわ",
    "北柏" to "きたかしわ", "天王台" to "てんのうだい", "藤代" to "ふじしろ",
    "龍ケ崎市" to "りゅうがさきし", "龍ヶ崎市" to "りゅうがさきし", "佐貫" to "さぬき",
    "牛久" to "うしく", "ひたち野うしく" to "ひたちのうしく", "荒川沖" to "あらかわおき",
    "神立" to "かんだつ", "高浜" to "たかはま", "石岡" to "いしおか", "羽鳥" to "はとり",
    "岩間" to "いわま", "友部" to "ともべ", "内原" to "うちはら", "赤塚" to "あかつか",
    "偕楽園" to "かいらくえん", "勝田" to "かつた", "佐和" to "さわ", "東海" to "とうかい",
    "大甕" to "おおみか", "常陸多賀" to "ひたちたが", "日立" to "ひたち", "小木津" to "おぎつ",
    "十王" to "じゅうおう", "高萩" to "たかはぎ", "南中郷" to "みなみなかごう", "磯原" to "いそはら",
    "大津港" to "おおつこう", "勿来" to "なこそ", "植田" to "うえだ", "泉" to "いずみ",
    "湯本" to "ゆもと", "内郷" to "うちごう", "いわき" to "いわき",
    "新御徒町" to "しんおかちまち", "青井" to "あおい", "六町" to "ろくちょう", "八潮" to "やしお",
    "三郷中央" to "みさとちゅうおう", "流山セントラルパーク" to "ながれやませんとらるぱーく",
    "流山おおたかの森" to "ながれやまおおたかのもり", "柏の葉キャンパス" to "かしわのはきゃんぱす",
    "柏たなか" to "かしわたなか", "守谷" to "もりや", "みらい平" to "みらいだいら",
    "みどりの" to "みどりの", "万博記念公園" to "ばんぱくきねんこうえん", "研究学園" to "けんきゅうがくえん",
    "つくば" to "つくば",
    "小田林" to "おたばやし", "結城" to "ゆうき", "東結城" to "ひがしゆうき", "川島" to "かわしま",
    "玉戸" to "たまど", "下館" to "しもだて", "新治" to "にいはり", "岩瀬" to "いわせ",
    "羽黒" to "はぐろ", "福原" to "ふくはら", "稲田" to "いなだ", "笠間" to "かさま", "宍戸" to "ししど",
    "常陸青柳" to "ひたちあおやぎ", "常陸津田" to "ひたちつだ", "後台" to "ごだい",
    "下菅谷" to "しもすがや", "中菅谷" to "なかすがや", "上菅谷" to "かみすがや",
    "常陸鴻巣" to "ひたちこうのす", "瓜連" to "うりづら", "静" to "しず",
    "常陸大宮" to "ひたちおおみや", "玉川村" to "たまがわむら", "野上原" to "のがみはら",
    "山方宿" to "やまがたじゅく", "中舟生" to "なかふにゅう", "下小川" to "しもおがわ",
    "西金" to "さいがね", "上小川" to "かみおがわ", "袋田" to "ふくろだ", "常陸大子" to "ひたちだいご",
    "下野宮" to "しものみや", "矢祭山" to "やまつりやま", "東館" to "ひがしだて",
    "南石井" to "みなみいしい", "磐城石井" to "いわきいしい", "磐城塙" to "いわきはなわ",
    "近津" to "ちかつ", "中豊" to "なかとよ", "磐城棚倉" to "いわきたなくら", "郡山" to "こおりやま",
    "南酒出" to "みなみさかいで", "額田" to "ぬかだ", "河合" to "かわい", "谷河原" to "やがわら",
    "常陸太田" to "ひたちおおた",
    "西取手" to "にしとりで", "寺原" to "てらはら", "新取手" to "しんとりで", "ゆめみ野" to "ゆめみの",
    "稲戸井" to "いなとい", "戸頭" to "とがしら", "南守谷" to "みなみもりや", "新守谷" to "しんもりや",
    "小絹" to "こきぬ", "水海道" to "みつかいどう", "北水海道" to "きたみつかいどう",
    "中妻" to "なかつま", "三妻" to "みつま", "南石下" to "みなみいしげ", "石下" to "いしげ",
    "玉村" to "たまむら", "宗道" to "そうどう", "下妻" to "しもつま", "大宝" to "だいほう",
    "騰波ノ江" to "とばのえ", "黒子" to "くろご", "大田郷" to "おおたごう",
    "入地" to "いれじ", "竜ヶ崎" to "りゅうがさき", "竜ケ崎" to "りゅうがさき",
    "東水戸" to "ひがしみと", "常澄" to "つねずみ", "大洗" to "おおあらい", "涸沼" to "ひぬま",
    "鹿島旭" to "かしまあさひ", "徳宿" to "とくしゅく", "新鉾田" to "しんほこた",
    "北浦湖畔" to "きたうらこはん", "大洋" to "たいよう", "鹿島灘" to "かしまなだ",
    "鹿島大野" to "かしまおおの", "長者ヶ浜潮騒はまなす公園前" to "ちょうじゃがはましおさいはまなすこうえんまえ",
    "荒野台" to "こうやだい", "鹿島神宮" to "かしまじんぐう", "鹿島サッカースタジアム" to "かしまさっかーすたじあむ",
    "潮来" to "いたこ", "延方" to "のぶかた", "十二橋" to "じゅうにきょう", "香取" to "かとり",
    "工機前" to "こうきまえ", "金上" to "かねあげ", "中根" to "なかね", "高田の鉄橋" to "たかだのてっきょう",
    "那珂湊" to "なかみなと", "殿山" to "とのやま", "平磯" to "ひらいそ", "美乃浜学園" to "みのはまがくえん",
    "磯崎" to "いそざき", "阿字ヶ浦" to "あじがうら",
    // 東武東上線・越生線
    "北池袋" to "きたいけぶくろ", "下板橋" to "しもいたばし", "大山" to "おおやま", "中板橋" to "なかいたばし",
    "ときわ台" to "ときわだい", "上板橋" to "かみいたばし", "東武練馬" to "とうぶねりま", "下赤塚" to "しもあかつか",
    "成増" to "なります", "和光市" to "わこうし", "朝霞" to "あさか", "朝霞台" to "あさかだい",
    "志木" to "しき", "柳瀬川" to "やなせがわ", "みずほ台" to "みずほだい", "鶴瀬" to "つるせ",
    "ふじみ野" to "ふじみの", "上福岡" to "かみふくおか", "新河岸" to "しんがし", "川越市" to "かわごえし",
    "霞ヶ関" to "かすみがせき", "霞ケ関" to "かすみがせき", "鶴ヶ島" to "つるがしま", "鶴ケ島" to "つるがしま",
    "若葉" to "わかば", "坂戸" to "さかど", "北坂戸" to "きたさかど", "高坂" to "たかさか",
    "東松山" to "ひがしまつやま", "森林公園" to "しんりんこうえん", "つきのわ" to "つきのわ",
    "武蔵嵐山" to "むさしらんざん", "小川町" to "おがわまち", "東武竹沢" to "とうぶたけざわ",
    "みなみ寄居" to "みなみよりい", "男衾" to "おぶすま", "鉢形" to "はちがた", "玉淀" to "たまよど", "寄居" to "よりい",
    "一本松" to "いっぽんまつ", "西大家" to "にしおおや", "川角" to "かわかど", "武州長瀬" to "ぶしゅうながせ",
    "東毛呂" to "ひがしもろ", "武州唐沢" to "ぶしゅうからさわ", "越生" to "おごせ",
    // 東武スカイツリーライン・伊勢崎線・日光線・鬼怒川線・宇都宮線・アーバンパークライン
    "とうきょうスカイツリー" to "とうきょうすかいつりー", "東京スカイツリー" to "とうきょうすかいつりー",
    "押上" to "おしあげ", "曳舟" to "ひきふね", "東向島" to "ひがしむこうじま", "鐘ヶ淵" to "かねがふち", "鐘ケ淵" to "かねがふち",
    "堀切" to "ほりきり", "牛田" to "うしだ", "小菅" to "こすげ", "五反野" to "ごたんの", "梅島" to "うめじま",
    "西新井" to "にしあらい", "竹ノ塚" to "たけのつか", "竹の塚" to "たけのつか", "谷塚" to "やつか",
    "草加" to "そうか", "獨協大学前" to "どっきょうだいがくまえ", "新田" to "しんでん", "蒲生" to "がもう",
    "新越谷" to "しんこしがや", "越谷" to "こしがや", "北越谷" to "きたこしがや", "大袋" to "おおぶくろ",
    "せんげん台" to "せんげんだい", "武里" to "たけさと", "一ノ割" to "いちのわり", "春日部" to "かすかべ",
    "北春日部" to "きたかすかべ", "姫宮" to "ひめみや", "東武動物公園" to "とうぶどうぶつこうえん",
    "和戸" to "わど", "久喜" to "くき", "鷲宮" to "わしのみや", "花崎" to "はなさき", "加須" to "かぞ",
    "南羽生" to "みなみはにゅう", "羽生" to "はにゅう", "川俣" to "かわまた", "茂林寺前" to "もりんじまえ",
    "館林" to "たてばやし", "足利市" to "あしかがし", "太田" to "おおた", "新伊勢崎" to "しんいせさき", "伊勢崎" to "いせさき",
    "杉戸高野台" to "すぎとたかのだい", "幸手" to "さって", "南栗橋" to "みなみくりはし", "栗橋" to "くりはし",
    "新古河" to "しんこが", "柳生" to "やぎゅう", "板倉東洋大前" to "いたくらとうようだいまえ",
    "新大平下" to "しんおおひらした", "栃木" to "とちぎ", "新栃木" to "しんとちぎ", "新鹿沼" to "しんかぬま",
    "下今市" to "しもいまいち", "上今市" to "かみいまいち", "東武日光" to "とうぶにっこう",
    "鬼怒川温泉" to "きぬがわおんせん", "鬼怒川公園" to "きぬがわこうえん", "東武宇都宮" to "とうぶうつのみや",
    "北大宮" to "きたおおみや", "大宮公園" to "おおみやこうえん", "大和田" to "おおわだ", "七里" to "ななさと",
    "岩槻" to "いわつき", "東岩槻" to "ひがしいわつき", "豊春" to "とよはる", "八木崎" to "やぎさき",
    "藤の牛島" to "ふじのうしじま", "南桜井" to "みなみさくらい", "川間" to "かわま", "七光台" to "ななこうだい",
    "清水公園" to "しみずこうえん", "愛宕" to "あたご", "野田市" to "のだし", "梅郷" to "うめさと",
    "運河" to "うんが", "江戸川台" to "えどがわだい", "初石" to "はついし", "流山おおたかの森" to "ながれやまおおたかのもり",
    "豊四季" to "とよしき", "新柏" to "しんかしわ", "増尾" to "ますお", "逆井" to "さかさい",
    "高柳" to "たかやなぎ", "六実" to "むつみ", "新鎌ヶ谷" to "しんかまがや", "新鎌ケ谷" to "しんかまがや",
    "鎌ヶ谷" to "かまがや", "鎌ケ谷" to "かまがや", "馬込沢" to "まごめざわ", "塚田" to "つかだ", "新船橋" to "しんふなばし",
    // 西武池袋線・新宿線・拝島線
    "椎名町" to "しいなまち", "東長崎" to "ひがしながさき", "江古田" to "えこだ", "桜台" to "さくらだい",
    "練馬" to "ねりま", "中村橋" to "なかむらばし", "富士見台" to "ふじみだい", "練馬高野台" to "ねりまたかのだい",
    "石神井公園" to "しゃくじいこうえん", "大泉学園" to "おおいずみがくえん", "保谷" to "ほうや",
    "ひばりヶ丘" to "ひばりがおか", "ひばりケ丘" to "ひばりがおか", "東久留米" to "ひがしくるめ",
    "清瀬" to "きよせ", "秋津" to "あきつ", "所沢" to "ところざわ", "西所沢" to "にしところざわ",
    "小手指" to "こてさし", "狭山ヶ丘" to "さやまがおか", "狭山ケ丘" to "さやまがおか",
    "武蔵藤沢" to "むさしふじさわ", "稲荷山公園" to "いなりやまこうえん", "入間市" to "いるまし",
    "仏子" to "ぶし", "元加治" to "もとかじ", "飯能" to "はんのう", "東飯能" to "ひがしはんのう",
    "横瀬" to "よこぜ", "西武秩父" to "せいぶちちぶ", "小竹向原" to "こたけむかいはら", "新桜台" to "しんさくらだい",
    "西武新宿" to "せいぶしんじゅく", "下落合" to "しもおちあい", "中井" to "なかい",
    "新井薬師前" to "あらいやくしまえ", "沼袋" to "ぬまぶくろ", "野方" to "のがた", "都立家政" to "とりつかせい",
    "鷺ノ宮" to "さぎのみや", "下井草" to "しもいぐさ", "井荻" to "いおぎ", "上井草" to "かみいぐさ",
    "上石神井" to "かみしゃくじい", "武蔵関" to "むさしせき", "東伏見" to "ひがしふしみ",
    "西武柳沢" to "せいぶやぎさわ", "田無" to "たなし", "花小金井" to "はなこがねい", "小平" to "こだいら",
    "久米川" to "くめがわ", "東村山" to "ひがしむらやま", "航空公園" to "こうくうこうえん",
    "新所沢" to "しんところざわ", "入曽" to "いりそ", "狭山市" to "さやまし", "新狭山" to "しんさやま",
    "南大塚" to "みなみおおつか", "本川越" to "ほんかわごえ", "萩山" to "はぎやま", "小川" to "おがわ",
    "東大和市" to "ひがしやまとし", "玉川上水" to "たまがわじょうすい", "武蔵砂川" to "むさしすながわ", "西武立川" to "せいぶたちかわ",
    // 東急東横線・田園都市線・目黒線・大井町線・新横浜線
    "代官山" to "だいかんやま", "中目黒" to "なかめぐろ", "祐天寺" to "ゆうてんじ", "学芸大学" to "がくげいだいがく",
    "都立大学" to "とりつだいがく", "自由が丘" to "じゆうがおか", "田園調布" to "でんえんちょうふ",
    "多摩川" to "たまがわ", "新丸子" to "しんまるこ", "元住吉" to "もとすみよし", "日吉" to "ひよし",
    "綱島" to "つなしま", "大倉山" to "おおくらやま", "妙蓮寺" to "みょうれんじ", "白楽" to "はくらく",
    "東白楽" to "ひがしはくらく", "反町" to "たんまち", "新綱島" to "しんつなしま",
    "池尻大橋" to "いけじりおおはし", "三軒茶屋" to "さんげんぢゃや", "駒沢大学" to "こまざわだいがく",
    "桜新町" to "さくらしんまち", "用賀" to "ようが", "二子玉川" to "ふたこたまがわ", "二子新地" to "ふたこしんち",
    "高津" to "たかつ", "溝の口" to "みぞのくち", "梶が谷" to "かじがや", "宮崎台" to "みやざきだい",
    "宮前平" to "みやまえだいら", "鷺沼" to "さぎぬま", "たまプラーザ" to "たまぷらーざ",
    "あざみ野" to "あざみの", "江田" to "えだ", "市が尾" to "いちがお", "藤が丘" to "ふじがおか",
    "青葉台" to "あおばだい", "田奈" to "たな", "つくし野" to "つくしの", "すずかけ台" to "すずかけだい",
    "南町田グランベリーパーク" to "みなみまちだぐらんべりーぱーく", "つきみ野" to "つきみの", "中央林間" to "ちゅうおうりんかん",
    "不動前" to "ふどうまえ", "武蔵小山" to "むさしこやま", "西小山" to "にしこやま", "洗足" to "せんぞく",
    "大岡山" to "おおおかやま", "奥沢" to "おくさわ", "旗の台" to "はたのだい", "緑が丘" to "みどりがおか",
    "九品仏" to "くほんぶつ", "尾山台" to "おやまだい", "等々力" to "とどろき", "上野毛" to "かみのげ",
    // 相鉄・京急・京成の主要駅
    "星川" to "ほしかわ", "西谷" to "にしや", "二俣川" to "ふたまたがわ", "大和" to "やまと", "海老名" to "えびな",
    "いずみ野" to "いずみの", "湘南台" to "しょうなんだい", "羽沢横浜国大" to "はざわよこはまこくだい",
    "泉岳寺" to "せんがくじ", "平和島" to "へいわじま", "京急蒲田" to "けいきゅうかまた", "京急川崎" to "けいきゅうかわさき",
    "上大岡" to "かみおおおか", "金沢文庫" to "かなざわぶんこ", "金沢八景" to "かなざわはっけい",
    "横須賀中央" to "よこすかちゅうおう", "京急久里浜" to "けいきゅうくりはま", "三崎口" to "みさきぐち",
    "羽田空港第3ターミナル" to "はねだくうこうだい3たーみなる", "羽田空港第1・第2ターミナル" to "はねだくうこうだい1・だい2たーみなる",
    "京成上野" to "けいせいうえの", "青砥" to "あおと", "京成高砂" to "けいせいたかさご",
    "京成八幡" to "けいせいやわた", "京成船橋" to "けいせいふなばし", "京成津田沼" to "けいせいつだぬま",
    "八千代台" to "やちよだい", "勝田台" to "かつただい", "京成佐倉" to "けいせいさくら",
    "京成成田" to "けいせいなりた", "空港第2ビル" to "くうこうだい2びる", "成田空港" to "なりたくうこう"
)

private val stationExactRomajiMap = mapOf(
    // 埼京線・川越線・りんかい線
    "大宮" to "Ōmiya", "北与野" to "Kita-Yono", "与野本町" to "Yonohommachi", "南与野" to "Minami-Yono",
    "中浦和" to "Naka-Urawa", "武蔵浦和" to "Musashi-Urawa", "北戸田" to "Kita-Toda", "戸田" to "Toda",
    "戸田公園" to "Toda-Kōen", "浮間舟渡" to "Ukima-Funado", "北赤羽" to "Kita-Akabane", "赤羽" to "Akabane",
    "十条" to "Jūjō", "板橋" to "Itabashi", "池袋" to "Ikebukuro", "新宿" to "Shinjuku",
    "渋谷" to "Shibuya", "恵比寿" to "Ebisu", "大崎" to "Ōsaki", "大井町" to "Ōimachi",
    "品川シーサイド" to "Shinagawa Seaside", "天王洲アイル" to "Tennōzu Isle",
    "東京テレポート" to "Tokyo Teleport", "国際展示場" to "Kokusai-Tenjijō",
    "東雲" to "Shinonome", "新木場" to "Shin-Kiba",
    "日進" to "Nisshin", "西大宮" to "Nishi-Ōmiya", "指扇" to "Sashiōgi", "南古谷" to "Minami-Furuya",
    "川越" to "Kawagoe", "西川越" to "Nishi-Kawagoe", "的場" to "Matoba", "笠幡" to "Kasahata",
    "武蔵高萩" to "Musashi-Takahagi", "高麗川" to "Komagawa",

    // 八高線（八王子〜高麗川〜高崎）
    "北八王子" to "Kita-Hachiōji", "小宮" to "Komiya", "東福生" to "Higashi-Fussa",
    "箱根ケ崎" to "Hakonegasaki", "箱根ヶ崎" to "Hakonegasaki", "金子" to "Kaneko", "東飯能" to "Higashi-Hannō",
    "毛呂" to "Moro", "越生" to "Ogose", "明覚" to "Myōkaku", "小川町" to "Ogawamachi",
    "竹沢" to "Takezawa", "折原" to "Orihara", "寄居" to "Yorii", "用土" to "Yōdo",
    "松久" to "Matsuhisa", "児玉" to "Kodama", "丹荘" to "Tanshō", "群馬藤岡" to "Gumma-Fujioka",
    "北藤岡" to "Kita-Fujioka", "倉賀野" to "Kuragano", "高崎" to "Takasaki",

    // 中央線・青梅線・五日市線・中央総武線
    "東京" to "Tōkyō", "神田" to "Kanda", "御茶ノ水" to "Ochanomizu", "水道橋" to "Suidōbashi",
    "飯田橋" to "Iidabashi", "市ケ谷" to "Ichigaya", "市ヶ谷" to "Ichigaya", "四ツ谷" to "Yotsuya",
    "信濃町" to "Shinanomachi", "千駄ケ谷" to "Sendagaya", "千駄ヶ谷" to "Sendagaya",
    "代々木" to "Yoyogi", "大久保" to "Ōkubo", "東中野" to "Higashi-Nakano",
    "中野" to "Nakano", "高円寺" to "Kōenji", "阿佐ケ谷" to "Asagaya", "阿佐ヶ谷" to "Asagaya",
    "荻窪" to "Ogikubo", "西荻窪" to "Nishi-Ogikubo", "吉祥寺" to "Kichijōji", "三鷹" to "Mitaka",
    "武蔵境" to "Musashi-Sakai", "東小金井" to "Higashi-Koganei", "武蔵小金井" to "Musashi-Koganei",
    "国分寺" to "Kokubunji", "西国分寺" to "Nishi-Kokubunji", "国立" to "Kunitachi", "立川" to "Tachikawa",
    "日野" to "Hino", "豊田" to "Toyoda", "八王子" to "Hachiōji", "西八王子" to "Nishi-Hachiōji",
    "高尾" to "Takao", "高尾山口" to "Takaosanguchi",
    "相模湖" to "Sagamiko", "藤野" to "Fujino", "上野原" to "Uenohara", "四方津" to "Shiotsu",
    "梁川" to "Yanagawa", "鳥沢" to "Torisawa", "猿橋" to "Saruhashi", "大月" to "Ōtsuki",
    "初狩" to "Hatsukari", "笹子" to "Sasago", "甲斐大和" to "Kai-Yamato", "勝沼ぶどう郷" to "Katsunuma-budōkyō",
    "塩山" to "Enzan", "東山梨" to "Higashi-Yamanashi", "山梨市" to "Yamanashishi", "春日居町" to "Kasugaimachi",
    "石和温泉" to "Isawa-onsen", "酒折" to "Sakaori", "甲府" to "Kōfu",
    "竜王" to "Ryūō", "塩崎" to "Shiozaki", "韮崎" to "Nirasaki", "新府" to "Shimpu",
    "穴山" to "Anayama", "日野春" to "Hinoharu", "長坂" to "Nagasaka", "小淵沢" to "Kobuchizawa",
    "西立川" to "Nishi-Tachikawa", "東中神" to "Higashi-Nakagami", "中神" to "Nakagami", "昭島" to "Akishima",
    "拝島" to "Haijima", "牛浜" to "Ushihama", "福生" to "Fussa", "羽村" to "Hamura",
    "小作" to "Ozaku", "河辺" to "Kabe", "東青梅" to "Higashi-Ōme", "青梅" to "Ōme",
    "宮ノ平" to "Miyanotaira", "日向和田" to "Hinatawada", "石神前" to "Ishigamimae",
    "二俣尾" to "Futamatao", "軍畑" to "Ikusabata", "沢井" to "Sawai", "御嶽" to "Mitake",
    "川井" to "Kawai", "古里" to "Kori", "鳩ノ巣" to "Hatonosu", "白丸" to "Shiromaru", "奥多摩" to "Okutama",
    "熊川" to "Kumagawa", "東秋留" to "Higashi-Akiru", "秋川" to "Akigawa", "武蔵引田" to "Musashi-Hikida",
    "武蔵増戸" to "Musashi-Masuko", "武蔵五日市" to "Musashi-Itsukaichi",

    // 横浜線・根岸線・相模線
    "東神奈川" to "Higashi-Kanagawa", "大口" to "Ōguchi", "菊名" to "Kikuna", "新横浜" to "Shin-Yokohama",
    "小机" to "Kozukue", "鴨居" to "Kamoi", "中山" to "Nakayama", "十日市場" to "Tōkaichiba",
    "長津田" to "Nagatsuta", "成瀬" to "Naruse", "町田" to "Machida", "古淵" to "Kobuchi",
    "淵野辺" to "Fuchinobe", "矢部" to "Yabe", "相模原" to "Sagamihara", "橋本" to "Hashimoto",
    "相原" to "Aihara", "八王子みなみ野" to "Hachiōji-Minamino", "片倉" to "Katakura",
    "横浜" to "Yokohama", "桜木町" to "Sakuragichō", "関内" to "Kannai", "石川町" to "Ishikawachō",
    "山手" to "Yamate", "根岸" to "Negishi", "磯子" to "Isogo", "新杉田" to "Shin-Sugita",
    "洋光台" to "Yōkōdai", "港南台" to "Kōnandai", "本郷台" to "Hongōdai", "大船" to "Ōfuna",
    "南橋本" to "Minami-Hashimoto", "上溝" to "Kamimizo", "番田" to "Banda", "原当麻" to "Harataima",
    "下溝" to "Shimomizo", "相武台下" to "Sōbudaishita", "入谷" to "Iriya", "海老名" to "Ebina",
    "厚木" to "Atsugi", "社家" to "Shake", "門沢橋" to "Kadosawabashi", "倉見" to "Kurami",
    "宮山" to "Miyayama", "寒川" to "Samukawa", "香川" to "Kagawa", "北茅ケ崎" to "Kita-Chigasaki",
    "北茅ヶ崎" to "Kita-Chigasaki", "茅ケ崎" to "Chigasaki", "茅ヶ崎" to "Chigasaki",

    // 南武線・武蔵野線
        "八丁畷" to "Hatchōnawate", "川崎新町" to "Kawasaki-Shimmachi", "小田栄" to "Odasakae", "浜川崎" to "Hama-Kawasaki",
    "国道" to "Kokudō", "鶴見小野" to "Tsurumi-Ono", "弁天橋" to "Bentembashi", "浅野" to "Asano",
    "安善" to "Anzen", "武蔵白石" to "Musashi-Shiraishi", "昭和" to "Shōwa", "扇町" to "Ōgimachi",
    "新芝浦" to "Shin-Shibaura", "海芝浦" to "Umi-Shibaura", "大川" to "Ōkawa",
    "二俣新町" to "Futamatashimmachi", "新習志野" to "Shin-Narashino", "幕張豊砂" to "Makuharitoyosuna",
    "検見川浜" to "Kemigawahama", "稲毛海岸" to "Inagekaigan", "千葉みなと" to "Chibaminato",
    "新川崎" to "Shin-Kawasaki", "西大井" to "Nishi-Ōi", "新日本橋" to "Shin-Nihombashi", "馬喰町" to "Bakurochō",
    "北鎌倉" to "Kita-Kamakura", "鎌倉" to "Kamakura", "逗子" to "Zushi", "東逗子" to "Higashi-Zushi",
    "田浦" to "Taura", "横須賀" to "Yokosuka", "衣笠" to "Kinugasa", "久里浜" to "Kurihama",
    "川崎" to "Kawasaki", "尻手" to "Shitte", "矢向" to "Yakō", "鹿島田" to "Kashimada",
    "平間" to "Hirama", "向河原" to "Mukaigawara", "武蔵小杉" to "Musashi-Kosugi",
    "武蔵中原" to "Musashi-Nakahara", "武蔵新城" to "Musashi-Shinjō", "武蔵溝ノ口" to "Musashi-Mizonokuchi",
    "津田山" to "Tsudayama", "久地" to "Kuji", "宿河原" to "Shukugawara", "登戸" to "Noborito",
    "中野島" to "Nakanoshima", "稲田堤" to "Inadazutsumi", "矢野口" to "Yanokuchi",
    "稲城長沼" to "Inagi-Naganuma", "南多摩" to "Minami-Tama", "府中本町" to "Fuchūhommachi",
    "分倍河原" to "Bubaigawara", "西府" to "Nishifu", "谷保" to "Yaho", "矢川" to "Yagawa", "西国立" to "Nishi-Kunitachi",
    "北府中" to "Kita-Fuchū", "新小平" to "Shin-Kodaira", "新秋津" to "Shin-Akitsu",
    "東所沢" to "Higashi-Tokorozawa", "新座" to "Niiza", "北朝霞" to "Kita-Asaka", "西浦和" to "Nishi-Urawa",
    "南浦和" to "Minami-Urawa", "東浦和" to "Higashi-Urawa", "東川口" to "Higashi-Kawaguchi",
    "南越谷" to "Minami-Koshigaya", "越谷レイクタウン" to "Koshigaya-Laketown", "吉川" to "Yoshikawa",
    "吉川美南" to "Yoshikawaminami", "新三郷" to "Shin-Misato", "三郷" to "Misato",
    "南流山" to "Minami-Nagareyama", "新松戸" to "Shin-Matsudo", "新八柱" to "Shin-Yahashira",
    "東松戸" to "Higashi-Matsudo", "市川大野" to "Ichikawa-Ōno", "船橋法典" to "Funabashihōten", "西船橋" to "Nishi-Funabashi",

    // 山手線・京浜東北線・東海道線・宇都宮線・高崎線・常磐線・総武線・京葉線主要駅
    "品川" to "Shinagawa", "高輪ゲートウェイ" to "Takanawa Gateway", "田町" to "Tamachi",
    "浜松町" to "Hamamatsuchō", "新橋" to "Shimbashi", "有楽町" to "Yūrakuchō",
    "秋葉原" to "Akihabara", "御徒町" to "Okachimachi", "上野" to "Ueno", "鶯谷" to "Uguisudani",
    "日暮里" to "Nippori", "西日暮里" to "Nishi-Nippori", "田端" to "Tabata", "駒込" to "Komagome",
    "巣鴨" to "Sugamo", "大塚" to "Ōtsuka", "目白" to "Mejiro", "高田馬場" to "Takadanobaba",
    "新大久保" to "Shin-Ōkubo", "原宿" to "Harajuku", "目黒" to "Meguro", "五反田" to "Gotanda",
    "大森" to "Ōmori", "蒲田" to "Kamata", "鶴見" to "Tsurumi", "新子安" to "Shin-Koyasu",
    "保土ケ谷" to "Hodogaya", "東戸塚" to "Higashi-Totsuka", "戸塚" to "Totsuka", "藤沢" to "Fujisawa",
    "辻堂" to "Tsujidō", "平塚" to "Hiratsuka", "大磯" to "Ōiso", "二宮" to "Ninomiya",
    "国府津" to "Kōzu", "鴨宮" to "Kamonomiya", "小田原" to "Odawara", "熱海" to "Atami",
    // JR東海 東海道本線（函南〜静岡〜浜松〜豊橋）
    "函南" to "Kannami", "三島" to "Mishima", "沼津" to "Numazu", "片浜" to "Katahama",
    "原" to "Hara", "東田子の浦" to "Higashi-Tagonoura", "吉原" to "Yoshiwara", "富士" to "Fuji",
    "富士川" to "Fujikawa", "新蒲原" to "Shin-Kambara", "蒲原" to "Kambara", "由比" to "Yui",
    "興津" to "Okitsu", "清水" to "Shimizu", "草薙" to "Kusanagi", "東静岡" to "Higashi-Shizuoka",
    "静岡" to "Shizuoka", "安倍川" to "Abekawa", "用宗" to "Mochimune", "焼津" to "Yaizu",
    "西焼津" to "Nishi-Yaizu", "藤枝" to "Fujieda", "六合" to "Rokugō", "島田" to "Shimada",
    "金谷" to "Kanaya", "菊川" to "Kikugawa", "掛川" to "Kakegawa", "愛野" to "Aino",
    "袋井" to "Fukuroi", "御厨" to "Mikuriya", "磐田" to "Iwata", "豊田町" to "Toyodachō",
    "天竜川" to "Tenryūgawa", "浜松" to "Hamamatsu", "高塚" to "Takatsuka", "舞阪" to "Maisaka",
    "弁天島" to "Bentemjima", "新居町" to "Araimachi", "鷲津" to "Washizu", "新所原" to "Shinjohara",
    "二川" to "Futagawa", "豊橋" to "Toyohashi",
    // JR東海 御殿場線（CB01 下曽我 〜 CB17 大岡）・身延線（CC01 柚木 〜 CC07 西富士宮）
    "下曽我" to "Shimo-Soga", "上大井" to "Kami-Ōi", "相模金子" to "Sagami-Kaneko", "松田" to "Matsuda",
    "東山北" to "Higashi-Yamakita", "山北" to "Yamakita", "谷峨" to "Yaga", "駿河小山" to "Suruga-Oyama",
    "足柄" to "Ashigara", "御殿場" to "Gotemba", "南御殿場" to "Minami-Gotemba", "富士岡" to "Fujioka",
    "岩波" to "Iwanami", "裾野" to "Susono", "長泉なめり" to "Nagaizumi-Nameri", "下土狩" to "Shimo-Togari",
    "大岡" to "Ōoka",
    "柚木" to "Yunoki", "竪堀" to "Tatebori", "入山瀬" to "Iriyamase", "富士根" to "Fujine",
    "源道寺" to "Gendōji", "富士宮" to "Fujinomiya", "西富士宮" to "Nishi-Fujinomiya",
    "上中里" to "Kami-Nakazato", "王子" to "Ōji", "東十条" to "Higashi-Jūjō",
    "川口" to "Kawaguchi", "西川口" to "Nishi-Kawaguchi", "蕨" to "Warabi", "浦和" to "Urawa",
    "北浦和" to "Kita-Urawa", "与野" to "Yono", "さいたま新都心" to "Saitama-Shintoshin",
    "土呂" to "Toro", "東大宮" to "Higashi-Ōmiya", "蓮田" to "Hasuda", "白岡" to "Shiraoka",
    "新白岡" to "Shin-Shiraoka", "久喜" to "Kuki", "東鷲宮" to "Higashi-Washinomiya", "栗橋" to "Kurihashi",
    "古河" to "Koga", "小山" to "Oyama", "宇都宮" to "Utsunomiya",
    "宮原" to "Miyahara", "上尾" to "Ageo", "北上尾" to "Kita-Ageo", "桶川" to "Okegawa",
    "北本" to "Kitamoto", "鴻巣" to "Kōnosu", "北鴻巣" to "Kita-Kōnosu", "吹上" to "Fukiage",
    "行田" to "Gyōda", "熊谷" to "Kumagaya", "籠原" to "Kagohara", "深谷" to "Fukaya",
    "岡部" to "Okabe", "本庄" to "Honjō", "神保原" to "Jimbohara", "新町" to "Shimmachi",
    "三河島" to "Mikawashima", "南千住" to "Minami-Senju", "北千住" to "Kita-Senju",
    "綾瀬" to "Ayase", "亀有" to "Kameari", "金町" to "Kanamachi", "松戸" to "Matsudo",
    "柏" to "Kashiwa", "我孫子" to "Abiko", "取手" to "Toride", "土浦" to "Tsuchiura", "水戸" to "Mito",
    "浅草橋" to "Asakusabashi", "両国" to "Ryōgoku", "錦糸町" to "Kinshichō", "亀戸" to "Kameido",
    "平井" to "Hirai", "新小岩" to "Shin-Koiwa", "小岩" to "Koiwa", "市川" to "Ichikawa",
    "本八幡" to "Motoyawata", "下総中山" to "Shimōsa-Nakayama", "船橋" to "Funabashi",
    "東船橋" to "Higashi-Funabashi", "津田沼" to "Tsudanuma", "幕張本郷" to "Makuharihongō",
    "幕張" to "Makuhari", "新検見川" to "Shin-Kemigawa", "稲毛" to "Inage", "西千葉" to "Nishi-Chiba", "千葉" to "Chiba",
    "八丁堀" to "Hatchōbori", "越中島" to "Etchūjima", "潮見" to "Shiomi",
    "葛西臨海公園" to "Kasai-Rinkai-Kōen", "舞浜" to "Maihama", "新浦安" to "Shin-Urayasu",
    "市川塩浜" to "Ichikawashiohama", "南船橋" to "Minami-Funabashi", "海浜幕張" to "Kaihim-Makuhari", "蘇我" to "Soga",

    // 京王線・小田急線
    "京王八王子" to "Keiō-Hachiōji", "北野" to "Kitano", "長沼" to "Naganuma",
    "平山城址公園" to "Hirayamajōshi-kōen", "南平" to "Minamidaira", "高幡不動" to "Takahatafudō",
    "百草園" to "Mogusaen", "聖蹟桜ヶ丘" to "Seiseki-Sakuragaoka", "中河原" to "Nakagawara",
    "府中" to "Fuchū", "東府中" to "Higashi-Fuchū", "多磨霊園" to "Tama-Reien",
    "武蔵野台" to "Musashinodai", "飛田給" to "Tobitakyū", "西調布" to "Nishi-Chōfu",
    "調布" to "Chōfu", "布田" to "Fuda", "国領" to "Kokuryō", "柴崎" to "Shibasaki",
    "つつじヶ丘" to "Tsutsujigaoka", "仙川" to "Sengawa", "千歳烏山" to "Chitose-Karasuyama",
    "芦花公園" to "Roka-kōen", "八幡山" to "Hachimanyama", "上北沢" to "Kami-Kitazawa",
    "桜上水" to "Sakurajōsui", "下高井戸" to "Shimo-Takaido", "明大前" to "Meidaimae",
    "代田橋" to "Daitabashi", "笹塚" to "Sasazuka", "幡ヶ谷" to "Hatagaya", "初台" to "Hatsudai",
    "京王片倉" to "Keiō-Katakura", "山田" to "Yamada", "めじろ台" to "Mejirodai", "狭間" to "Hazama",
    "南大沢" to "Minami-Ōsawa", "京王多摩センター" to "Keiō-Tama-Center", "京王堀之内" to "Keiō-Horinouchi",
    "京王永山" to "Keiō-Nagayama", "若葉台" to "Wakabadai", "稲城" to "Inagi",
    "京王よみうりランド" to "Keiō-Yomiuriland", "京王稲田堤" to "Keiō-Inadazutsumi", "京王多摩川" to "Keiō-Tamagawa",
    "代々木上原" to "Yoyogi-Uehara", "下北沢" to "Shimokitazawa", "経堂" to "Kyōdō",
    "成城学園前" to "Seijōgakuen-mae", "新百合ヶ丘" to "Shin-Yurigaoka", "相模大野" to "Sagami-Ōno",
    "本厚木" to "Hon-Atsugi",

    // 茨城県・常磐線・つくばエクスプレス・水戸線・水郡線・常総線・竜ヶ崎線・大洗鹿島線・湊線・鹿島線 全駅
    "北松戸" to "Kita-Matsudo", "馬橋" to "Mabashi", "北小金" to "Kita-Kogane", "南柏" to "Minami-Kashiwa",
    "北柏" to "Kita-Kashiwa", "天王台" to "Tennōdai", "藤代" to "Fujishiro",
    "龍ケ崎市" to "Ryūgasakishi", "龍ヶ崎市" to "Ryūgasakishi", "佐貫" to "Sanuki",
    "牛久" to "Ushiku", "ひたち野うしく" to "Hitachino-Ushiku", "荒川沖" to "Arakawaoki",
    "神立" to "Kandatsu", "高浜" to "Takahama", "石岡" to "Ishioka", "羽鳥" to "Hatori",
    "岩間" to "Iwama", "友部" to "Tomobe", "内原" to "Uchihara", "赤塚" to "Akatsuka",
    "偕楽園" to "Kairakuen", "勝田" to "Katsuta", "佐和" to "Sawa", "東海" to "Tōkai",
    "大甕" to "Ōmika", "常陸多賀" to "Hitachi-Taga", "日立" to "Hitachi", "小木津" to "Ogitsu",
    "十王" to "Jūō", "高萩" to "Takahagi", "南中郷" to "Minami-Nakagō", "磯原" to "Isohara",
    "大津港" to "Ōtsukō", "勿来" to "Nakoso", "植田" to "Ueda", "泉" to "Izumi",
    "湯本" to "Yumoto", "内郷" to "Uchigō", "いわき" to "Iwaki",
    "新御徒町" to "Shin-Okachimachi", "青井" to "Aoi", "六町" to "Rokuchō", "八潮" to "Yashio",
    "三郷中央" to "Misato-chūō", "流山セントラルパーク" to "Nagareyama-centralpark",
    "流山おおたかの森" to "Nagareyama-ōtakanomori", "柏の葉キャンパス" to "Kashiwanoha-campus",
    "柏たなか" to "Kashiwa-tanaka", "守谷" to "Moriya", "みらい平" to "Miraidaira",
    "みどりの" to "Midorino", "万博記念公園" to "Bampaku-kinenkōen", "研究学園" to "Kenkyū-gakuen",
    "つくば" to "Tsukuba",
    "小田林" to "Otabayashi", "結城" to "Yūki", "東結城" to "Higashi-Yūki", "川島" to "Kawashima",
    "玉戸" to "Tamado", "下館" to "Shimodate", "新治" to "Niihari", "岩瀬" to "Iwase",
    "羽黒" to "Haguro", "福原" to "Fukuhara", "稲田" to "Inada", "笠間" to "Kasama", "宍戸" to "Shishido",
    "常陸青柳" to "Hitachi-Aoyagi", "常陸津田" to "Hitachi-Tsuda", "後台" to "Godai",
    "下菅谷" to "Shimo-Sugaya", "中菅谷" to "Naka-Sugaya", "上菅谷" to "Kami-Sugaya",
    "常陸鴻巣" to "Hitachi-Kōnosu", "瓜連" to "Urizura", "静" to "Shizu",
    "常陸大宮" to "Hitachi-Ōmiya", "玉川村" to "Tamagawamura", "野上原" to "Nogamihara",
    "山方宿" to "Yamagatajuku", "中舟生" to "Naka-Funyū", "下小川" to "Shimo-Ogawa",
    "西金" to "Saigane", "上小川" to "Kami-Ogawa", "袋田" to "Fukuroda", "常陸大子" to "Hitachi-Daigo",
    "下野宮" to "Shimonomiya", "矢祭山" to "Yamatsuriyama", "東館" to "Higashidate",
    "南石井" to "Minami-Ishii", "磐城石井" to "Iwaki-Ishii", "磐城塙" to "Iwaki-Hanawa",
    "近津" to "Chikatsu", "中豊" to "Nakatoyo", "磐城棚倉" to "Iwaki-Tanakura", "郡山" to "Kōriyama",
    "南酒出" to "Minami-Sakaide", "額田" to "Nukada", "河合" to "Kawai", "谷河原" to "Yagawara",
    "常陸太田" to "Hitachi-Ōta",
    "西取手" to "Nishi-Toride", "寺原" to "Terahara", "新取手" to "Shin-Toride", "ゆめみ野" to "Yumemino",
    "稲戸井" to "Inatoi", "戸頭" to "Togashira", "南守谷" to "Minami-Moriya", "新守谷" to "Shin-Moriya",
    "小絹" to "Kokinu", "水海道" to "Mitsukaidō", "北水海道" to "Kita-Mitsukaidō",
    "中妻" to "Nakatsuma", "三妻" to "Mitsuma", "南石下" to "Minami-Ishige", "石下" to "Ishige",
    "玉村" to "Tamamura", "宗道" to "Sōdō", "下妻" to "Shimotsuma", "大宝" to "Daihō",
    "騰波ノ江" to "Tobanoe", "黒子" to "Kurogo", "大田郷" to "Ōtagō",
    "入地" to "Ireji", "竜ヶ崎" to "Ryūgasaki", "竜ケ崎" to "Ryūgasaki",
    "東水戸" to "Higashi-Mito", "常澄" to "Tsunezumi", "大洗" to "Ōarai", "涸沼" to "Hinuma",
    "鹿島旭" to "Kashima-Asahi", "徳宿" to "Tokushuku", "新鉾田" to "Shin-Hokota",
    "北浦湖畔" to "Kitaura-kohan", "大洋" to "Taiyō", "鹿島灘" to "Kashima-Nada",
    "鹿島大野" to "Kashima-Ōno", "長者ヶ浜潮騒はまなす公園前" to "Chōjagahama-Shiosai-Hamanasu-Kōenmae",
    "荒野台" to "Kōyadai", "鹿島神宮" to "Kashima-Jingū", "鹿島サッカースタジアム" to "Kashima-Soccer-Stadium",
    "潮来" to "Itako", "延方" to "Nobukata", "十二橋" to "Jūnikyō", "香取" to "Katori",
    "工機前" to "Kōkimae", "金上" to "Kaneage", "中根" to "Nakane", "高田の鉄橋" to "Takadano-tekkyō",
    "那珂湊" to "Nakaminato", "殿山" to "Tonoyama", "平磯" to "Hiraiso", "美乃浜学園" to "Minohama-gakuen",
    "磯崎" to "Isozaki", "阿字ヶ浦" to "Ajigaura"
)

internal fun lightenColor(color: Color, fraction: Float): Color {
    val r = (color.red + (1f - color.red) * fraction).coerceIn(0f, 1f)
    val g = (color.green + (1f - color.green) * fraction).coerceIn(0f, 1f)
    val b = (color.blue + (1f - color.blue) * fraction).coerceIn(0f, 1f)
    return Color(r, g, b, color.alpha)
}

internal fun darkenColor(color: Color, fraction: Float): Color {
    val r = (color.red * (1f - fraction)).coerceIn(0f, 1f)
    val g = (color.green * (1f - fraction)).coerceIn(0f, 1f)
    val b = (color.blue * (1f - fraction)).coerceIn(0f, 1f)
    return Color(r, g, b, color.alpha)
}

// ============================================================================
// 現地に行かずに確認できる「車内LCDモニター テスト・プレビュー機能」
// ============================================================================

data class LcdTestPreset(
    val id: String,
    val title: String,
    val isBus: Boolean,
    val itinerary: Itinerary
)

/**
 * ナビ画面（NavigationOverlay）上で LCDテストモードがONのときに表示されるコンパクト操作バー
 */
@Composable
fun LcdTestNavOverlayBar(
    activeLeg: RouteLeg,
    modifier: Modifier = Modifier
) {
    val stopList = when {
        activeLeg.intermediateStops.size >= 2 -> activeLeg.intermediateStops
        activeLeg.tripRemainingStops.size >= 2 -> activeLeg.tripRemainingStops
        else -> listOf(activeLeg.fromName, activeLeg.toName)
    }
    val totalStops = stopList.size.coerceAtLeast(2)
    val maxIdx = (totalStops - 1).coerceAtLeast(1)

    // 自動デモ進行ループ
    LaunchedEffect(LcdTestController.autoDemo, maxIdx) {
        if (LcdTestController.autoDemo) {
            if (LcdTestController.phaseOverride == null) {
                LcdTestController.phaseOverride = TrainLcdPhase.BEFORE_DEPARTURE
                LcdTestController.stopIndexOverride = 1
                LcdTestController.twoRowOverride = false
            }
            while (LcdTestController.autoDemo) {
                delay(5500L)
                if (!LcdTestController.autoDemo) break
                when (LcdTestController.phaseOverride) {
                    TrainLcdPhase.BEFORE_DEPARTURE -> {
                        if (totalStops > 8 && LcdTestController.twoRowOverride != true) {
                            LcdTestController.twoRowOverride = true
                        } else {
                            LcdTestController.twoRowOverride = null
                            LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                        }
                    }
                    TrainLcdPhase.NEXT_STATION -> {
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.ARRIVING_AT
                    }
                    TrainLcdPhase.ARRIVING_AT -> {
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.STOPPING_AT
                    }
                    TrainLcdPhase.STOPPING_AT -> {
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.STATION_TRANSFER
                    }
                    TrainLcdPhase.STATION_TRANSFER -> {
                        LcdTestController.twoRowOverride = null
                        if (LcdTestController.stopIndexOverride < maxIdx) {
                            LcdTestController.stopIndexOverride += 1
                            LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                        } else {
                            LcdTestController.stopIndexOverride = 1
                            LcdTestController.phaseOverride = TrainLcdPhase.BEFORE_DEPARTURE
                            LcdTestController.twoRowOverride = false
                        }
                    }
                    null -> {
                        LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                    }
                }
            }
        }
    }

    val curStopIdx = LcdTestController.stopIndexOverride.coerceIn(1, maxIdx)
    val curStopName = stopList.getOrElse(curStopIdx) { activeLeg.toName }

    Surface(
        color = Color(0xEB0F172A),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, Color(0xFF38BDF8)),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "🧪 LCDテストモード（対象駅: $curStopName）",
                    color = Color(0xFF38BDF8),
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    LcdMiniChip(
                        text = "◀ 前の駅",
                        selected = false,
                        onClick = {
                            LcdTestController.stopIndexOverride = (curStopIdx - 1).coerceAtLeast(1)
                            if (LcdTestController.phaseOverride == null) {
                                LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                            }
                        }
                    )
                    LcdMiniChip(
                        text = "次の駅 ▶",
                        selected = false,
                        onClick = {
                            LcdTestController.stopIndexOverride = (curStopIdx + 1).coerceAtMost(maxIdx)
                            if (LcdTestController.phaseOverride == null) {
                                LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                            }
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                LcdMiniChip(
                    text = if (LcdTestController.autoDemo) "⏸ 自動デモ中" else "▶ 自動デモ",
                    selected = LcdTestController.autoDemo,
                    accentColor = Color(0xFF10B981),
                    onClick = {
                        LcdTestController.autoDemo = !LcdTestController.autoDemo
                        if (LcdTestController.autoDemo && LcdTestController.phaseOverride == null) {
                            LcdTestController.phaseOverride = TrainLcdPhase.BEFORE_DEPARTURE
                            LcdTestController.twoRowOverride = false
                        }
                    }
                )
                LcdMiniChip(
                    text = "この電車は",
                    selected = LcdTestController.phaseOverride == TrainLcdPhase.BEFORE_DEPARTURE && LcdTestController.twoRowOverride != true,
                    onClick = {
                        LcdTestController.autoDemo = false
                        LcdTestController.phaseOverride = TrainLcdPhase.BEFORE_DEPARTURE
                        LcdTestController.twoRowOverride = false
                    }
                )
                if (totalStops > 8) {
                    LcdMiniChip(
                        text = "2段全駅",
                        selected = LcdTestController.phaseOverride == TrainLcdPhase.BEFORE_DEPARTURE && LcdTestController.twoRowOverride == true,
                        onClick = {
                            LcdTestController.autoDemo = false
                            LcdTestController.phaseOverride = TrainLcdPhase.BEFORE_DEPARTURE
                            LcdTestController.twoRowOverride = true
                        }
                    )
                }
                LcdMiniChip(
                    text = "次は",
                    selected = LcdTestController.phaseOverride == TrainLcdPhase.NEXT_STATION,
                    onClick = {
                        LcdTestController.autoDemo = false
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
                    }
                )
                LcdMiniChip(
                    text = "まもなく",
                    selected = LcdTestController.phaseOverride == TrainLcdPhase.ARRIVING_AT,
                    onClick = {
                        LcdTestController.autoDemo = false
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.ARRIVING_AT
                    }
                )
                LcdMiniChip(
                    text = "ただいま(車両図)",
                    selected = LcdTestController.phaseOverride == TrainLcdPhase.STOPPING_AT,
                    onClick = {
                        LcdTestController.autoDemo = false
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.STOPPING_AT
                    }
                )
                LcdMiniChip(
                    text = "🔀 構内乗換図(3D)",
                    selected = LcdTestController.phaseOverride == TrainLcdPhase.STATION_TRANSFER,
                    accentColor = Color(0xFFEA580C),
                    onClick = {
                        LcdTestController.autoDemo = false
                        LcdTestController.twoRowOverride = null
                        LcdTestController.phaseOverride = TrainLcdPhase.STATION_TRANSFER
                    }
                )
                LcdMiniChip(
                    text = "GPS自動",
                    selected = LcdTestController.phaseOverride == null && !LcdTestController.autoDemo,
                    onClick = {
                        LcdTestController.reset()
                    }
                )
            }
        }
    }
}

@Composable
private fun LcdMiniChip(
    text: String,
    selected: Boolean,
    accentColor: Color = Color(0xFF0284C7),
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (selected) accentColor else Color(0xFF1E293B))
            .border(
                width = 1.dp,
                color = if (selected) Color.White else Color(0xFF475569),
                shape = RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            color = Color.White,
            fontSize = 10.5.sp,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
        )
    }
}

/**
 * 設定画面から直接開いて現地に行かずに車内LCDモニター（電車＆バス）を確認・操作できるフルプレビューダイアログ
 */
@Composable
fun LcdTestPreviewDialog(
    onDismiss: () -> Unit,
    onStartDemoNavigation: ((Itinerary) -> Unit)? = null
) {
    val presets = remember { buildSampleTestItineraries() }
    var selectedPresetIdx by remember { mutableIntStateOf(0) }
    val currentPreset = presets[selectedPresetIdx.coerceIn(presets.indices)]
    val activeLeg = currentPreset.itinerary.legs.first()

    // ダイアログを開いた時は初期状態で対象路線に応じたフェーズと停車駅をセット
    LaunchedEffect(selectedPresetIdx) {
        if (currentPreset.id.startsWith("transfer_")) {
            val stopCnt = activeLeg.intermediateStops.size.coerceAtLeast(2)
            LcdTestController.stopIndexOverride = (stopCnt - 1).coerceAtLeast(1)
            LcdTestController.phaseOverride = TrainLcdPhase.STATION_TRANSFER
        } else {
            LcdTestController.stopIndexOverride = 1
            if (LcdTestController.phaseOverride == null || LcdTestController.phaseOverride == TrainLcdPhase.STATION_TRANSFER) {
                LcdTestController.phaseOverride = TrainLcdPhase.NEXT_STATION
            }
        }
    }

    // バスモード用に選択した停留所の模擬GPS座標を生成
    val simulatedLocation = remember(
        selectedPresetIdx,
        LcdTestController.stopIndexOverride,
        LcdTestController.phaseOverride
    ) {
        val coords = activeLeg.stopCoords
        val idx = LcdTestController.stopIndexOverride.coerceIn(0, (coords.size - 1).coerceAtLeast(0))
        val prevCoord = coords.getOrElse((idx - 1).coerceAtLeast(0)) { Pair(35.655, 139.338) }
        val nextCoord = coords.getOrElse(idx) { prevCoord }
        val ratio = when (LcdTestController.phaseOverride) {
            TrainLcdPhase.BEFORE_DEPARTURE -> 0.0
            TrainLcdPhase.STOPPING_AT, TrainLcdPhase.STATION_TRANSFER -> 1.0
            TrainLcdPhase.ARRIVING_AT -> 0.85
            else -> 0.35
        }
        Location("lcd_test").apply {
            latitude = prevCoord.first + (nextCoord.first - prevCoord.first) * ratio
            longitude = prevCoord.second + (nextCoord.second - prevCoord.second) * ratio
            speed = if (LcdTestController.phaseOverride == TrainLcdPhase.STOPPING_AT ||
                LcdTestController.phaseOverride == TrainLcdPhase.STATION_TRANSFER ||
                LcdTestController.phaseOverride == TrainLcdPhase.BEFORE_DEPARTURE
            ) 0f else 18f
        }
    }

    val sampleGuidance = remember(currentPreset, LcdTestController.phaseOverride) {
        Guidance(
            kind = if (LcdTestController.phaseOverride == TrainLcdPhase.BEFORE_DEPARTURE ||
                LcdTestController.phaseOverride == TrainLcdPhase.STATION_TRANSFER
            ) GuidanceKind.WAIT else GuidanceKind.RIDE,
            title = if (LcdTestController.phaseOverride == TrainLcdPhase.STATION_TRANSFER) {
                "乗換: ${activeLeg.toName}"
            } else {
                "${activeLeg.toName}で降車"
            },
            subtitle = "${activeLeg.lineName} ${YamanoteHeadsignResolver.formatHeadsignForDisplay(activeLeg.headsign, shortSuffix = true)}",
            distanceMeters = 1200,
            targetLat = activeLeg.stopCoords.lastOrNull()?.first,
            targetLon = activeLeg.stopCoords.lastOrNull()?.second,
            next = "到着後、出口へ",
            remainingMinutes = 18L,
            arrival = LocalDateTime.now().plusMinutes(18)
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = Color(0xFF0B111E),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.5.dp, Color(0xFF334155)),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // ダイアログヘッダー
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "🖥️ 車内LCDモニター テスト・プレビュー",
                            color = Color.White,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = "現地に行かずに各路線・各走行フェーズ・3言語切替を確認できます",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("閉じる", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                    }
                }

                // 1. 路線プリセット選択タブ
                Text(
                    text = "① 路線プリセットを選択:",
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    presets.forEachIndexed { idx, preset ->
                        val selected = idx == selectedPresetIdx
                        LcdMiniChip(
                            text = preset.title,
                            selected = selected,
                            accentColor = Color(0xFF2563EB),
                            onClick = { selectedPresetIdx = idx }
                        )
                    }
                }

                // 1.5 導入アニメーション（車両斜め側面図→車内LCD）テスト切替＆リプレイ
                var previewIntroEnabled by remember { mutableStateOf(true) }
                var previewIntroReplay by remember { mutableIntStateOf(0) }
                if (!currentPreset.isBus) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LcdMiniChip(
                            text = if (previewIntroEnabled) "側面→LCD導入: ON" else "側面→LCD導入: OFF",
                            selected = previewIntroEnabled,
                            accentColor = Color(0xFFF15A22),
                            onClick = {
                                previewIntroEnabled = !previewIntroEnabled
                                if (previewIntroEnabled) previewIntroReplay++
                            }
                        )
                        LcdMiniChip(
                            text = "▶ 導入アニメを再生",
                            selected = false,
                            accentColor = Color(0xFF059669),
                            onClick = {
                                previewIntroEnabled = true
                                previewIntroReplay++
                            }
                        )
                    }
                }

                // 2. 実物大 車内LCDモニター本体プレビュー
                if (currentPreset.isBus) {
                    BusMonitorTopCard(
                        guidance = sampleGuidance,
                        itinerary = currentPreset.itinerary,
                        location = simulatedLocation,
                        testPhaseOverride = LcdTestController.phaseOverride,
                        testStopIndexOverride = LcdTestController.stopIndexOverride
                    )
                } else {
                    TrainLcdMonitorCard(
                        guidance = sampleGuidance,
                        itinerary = currentPreset.itinerary,
                        location = simulatedLocation,
                        introAnimationEnabled = previewIntroEnabled,
                        introReplayKey = previewIntroReplay
                    )
                }

                // 3. フェーズ・停車駅操作コントローラー
                LcdTestNavOverlayBar(activeLeg = activeLeg)

                // 4. 実際のナビ画面（地図＋運転台速度計＋LCD）でデモ開始するボタン
                if (onStartDemoNavigation != null) {
                    Button(
                        onClick = {
                            onStartDemoNavigation(currentPreset.itinerary)
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF059669)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "🗺️ この路線で実際のナビ画面（地図＋LCD＋速度計）を起動",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

/**
 * テスト用のサンプル路線データ（動画再現のJR埼京線・JR中央線・JR山手線・京王線・西東京バス）
 */
fun buildSampleTestItineraries(): List<LcdTestPreset> {
    val now = LocalDateTime.now()

    // 1. JR埼京線 各駅停車 新木場行 (大宮 -> 新木場) [参照動画4本と完全同一の路線・全26駅構成]
    val saikyoStops = listOf(
        "大宮", "北与野", "与野本町", "南与野", "中浦和", "武蔵浦和", "北戸田", "戸田",
        "戸田公園", "浮間舟渡", "北赤羽", "赤羽", "十条", "板橋", "池袋", "新宿",
        "渋谷", "恵比寿", "大崎", "大井町", "品川シーサイド", "天王洲アイル",
        "東京テレポート", "国際展示場", "東雲", "新木場"
    )
    val saikyoMins = listOf(0, 3, 5, 7, 9, 11, 13, 15, 17, 19, 21, 23, 26, 28, 31, 37, 42, 44, 48, 51, 53, 55, 58, 60, 62, 64)
    val saikyoCoords = saikyoStops.indices.map { i ->
        Pair(35.9063 - i * 0.011, 139.6240 + i * 0.008)
    }
    val saikyoLeg = RouteLeg(
        isWalk = false,
        fromName = "大宮",
        toName = "新木場",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(63),
        operatorLabel = "JR東日本",
        lineName = "埼京線",
        lineColor = 0xFF00AC9AL,
        headsign = "新木場",
        platform = "19番線",
        trainType = "各駅停車",
        fare = 760,
        path = saikyoCoords,
        intermediateStops = saikyoStops,
        stopCoords = saikyoCoords,
        stopArrMinutes = saikyoMins,
        headsignKana = "しんきば",
        tripRemainingStops = saikyoStops,
        tripRemainingMinutes = saikyoMins
    )

    // 2. JR埼京線 通勤快速 新木場行 (大宮 -> 武蔵浦和 -> 赤羽... 通過駅薄字表示テスト)
    val saikyoRapidStops = listOf(
        "大宮", "武蔵浦和", "赤羽", "十条", "板橋", "池袋", "新宿", "渋谷", "恵比寿", "大崎", "新木場"
    )
    val saikyoRapidMins = listOf(0, 7, 15, 18, 20, 23, 28, 33, 35, 39, 51)
    val saikyoRapidCoords = saikyoRapidStops.indices.map { i ->
        Pair(35.9063 - i * 0.025, 139.6240 + i * 0.018)
    }
    val saikyoRapidLeg = RouteLeg(
        isWalk = false,
        fromName = "大宮",
        toName = "新木場",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(50),
        operatorLabel = "JR東日本",
        lineName = "埼京線",
        lineColor = 0xFF00AC9AL,
        headsign = "新木場",
        platform = "19番線",
        trainType = "通勤快速",
        fare = 760,
        path = saikyoRapidCoords,
        intermediateStops = saikyoRapidStops,
        stopCoords = saikyoRapidCoords,
        stopArrMinutes = saikyoRapidMins,
        headsignKana = "しんきば",
        tripRemainingStops = saikyoRapidStops,
        tripRemainingMinutes = saikyoRapidMins
    )

    // 3. JR中央線 中央特快 東京行 (高尾 -> 東京, 国立・西国分寺・武蔵小金井・吉祥寺等の通過駅薄字表示)
    val chuoStops = listOf(
        "高尾", "西八王子", "八王子", "豊田", "日野", "立川", "国分寺", "三鷹", "中野", "新宿", "四ツ谷", "御茶ノ水", "神田", "東京"
    )
    val chuoMins = listOf(0, 3, 6, 10, 13, 17, 24, 31, 40, 45, 50, 55, 58, 60)
    val chuoCoords = listOf(
        Pair(35.6421, 139.2818), Pair(35.6566, 139.3125), Pair(35.6556, 139.3389), Pair(35.6595, 139.3814),
        Pair(35.6791, 139.3937), Pair(35.6980, 139.4137), Pair(35.7001, 139.4803), Pair(35.7027, 139.5608),
        Pair(35.7058, 139.6658), Pair(35.6896, 139.7006), Pair(35.6860, 139.7306), Pair(35.6998, 139.7638),
        Pair(35.6917, 139.7709), Pair(35.6812, 139.7671)
    )
    val chuoLeg = RouteLeg(
        isWalk = false,
        fromName = "高尾",
        toName = "東京",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(59),
        operatorLabel = "JR東日本",
        lineName = "中央線",
        lineColor = 0xFFF15A22L,
        headsign = "東京",
        platform = "2番線",
        trainType = "中央特快",
        fare = 900,
        path = chuoCoords,
        intermediateStops = chuoStops,
        stopCoords = chuoCoords,
        stopArrMinutes = chuoMins,
        headsignKana = "とうきょう",
        tripRemainingStops = chuoStops,
        tripRemainingMinutes = chuoMins
    )

    // 4. JR山手線 各駅停車 東京行 (新宿 -> 東京)
    val yamanoteStops = listOf(
        "新宿", "代々木", "原宿", "渋谷", "恵比寿", "目黒", "五反田", "大崎", "品川", "高輪ゲートウェイ", "田町", "浜松町", "新橋", "有楽町", "東京"
    )
    val yamanoteMins = listOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21, 23, 26, 28, 30, 32)
    val yamanoteCoords = listOf(
        Pair(35.6896, 139.7006), Pair(35.6830, 139.7020), Pair(35.6702, 139.7027), Pair(35.6580, 139.7016),
        Pair(35.6467, 139.7101), Pair(35.6340, 139.7158), Pair(35.6264, 139.7234), Pair(35.6197, 139.7286),
        Pair(35.6284, 139.7387), Pair(35.6355, 139.7407), Pair(35.6457, 139.7476), Pair(35.6554, 139.7571),
        Pair(35.6655, 139.7583), Pair(35.6751, 139.7631), Pair(35.6812, 139.7671)
    )
    val yamanoteLeg = RouteLeg(
        isWalk = false,
        fromName = "新宿",
        toName = "東京",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(31),
        operatorLabel = "JR東日本",
        lineName = "山手線",
        lineColor = 0xFF9ACD32L,
        headsign = "東京",
        platform = "14番線",
        trainType = "各駅停車",
        fare = 210,
        path = yamanoteCoords,
        intermediateStops = yamanoteStops,
        stopCoords = yamanoteCoords,
        stopArrMinutes = yamanoteMins,
        headsignKana = "とうきょう",
        tripRemainingStops = yamanoteStops,
        tripRemainingMinutes = yamanoteMins
    )

    // 5. 京王線 特急 新宿行 (京王八王子 -> 新宿, 長沼・平山城址公園・南平・百草園・中河原等の通過駅薄字表示)
    val keioStops = listOf(
        "京王八王子", "北野", "高幡不動", "聖蹟桜ヶ丘", "分倍河原", "府中", "調布", "千歳烏山", "明大前", "笹塚", "新宿"
    )
    val keioMins = listOf(0, 3, 9, 13, 17, 19, 25, 31, 35, 38, 42)
    val keioCoords = listOf(
        Pair(35.6580, 139.3430), Pair(35.6443, 139.3543), Pair(35.6622, 139.4132), Pair(35.6508, 139.4468),
        Pair(35.6685, 139.4690), Pair(35.6723, 139.4805), Pair(35.6518, 139.5446), Pair(35.6678, 139.6008),
        Pair(35.6687, 139.6502), Pair(35.6738, 139.6672), Pair(35.6896, 139.7006)
    )
    val keioLeg = RouteLeg(
        isWalk = false,
        fromName = "京王八王子",
        toName = "新宿",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(41),
        operatorLabel = "京王電鉄",
        lineName = "京王線",
        lineColor = 0xFFDD0077L,
        headsign = "新宿",
        platform = "2番線",
        trainType = "特急",
        fare = 410,
        path = keioCoords,
        intermediateStops = keioStops,
        stopCoords = keioCoords,
        stopArrMinutes = keioMins,
        headsignKana = "しんじゅく",
        tripRemainingStops = keioStops,
        tripRemainingMinutes = keioMins
    )

    // 5b. 京王高尾線 各駅停車 高尾山口行 (北野 -> 高尾山口, KO-33〜KO-53)
    val keioTakaoStops = listOf(
        "北野", "京王片倉", "山田", "めじろ台", "狭間", "高尾", "高尾山口"
    )
    val keioTakaoMins = listOf(0, 2, 4, 6, 8, 14, 17)
    val keioTakaoCoords = listOf(
        Pair(35.6443, 139.3543), Pair(35.6357, 139.3364), Pair(35.6445, 139.3175),
        Pair(35.6430, 139.3072), Pair(35.6393, 139.2941), Pair(35.6421, 139.2818),
        Pair(35.6327, 139.2701)
    )
    val keioTakaoLeg = RouteLeg(
        isWalk = false,
        fromName = "北野",
        toName = "高尾山口",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(16),
        operatorLabel = "京王電鉄",
        lineName = "高尾線",
        lineColor = 0xFFDD0077L,
        headsign = "高尾山口",
        platform = "2番線",
        trainType = "各駅停車",
        fare = 170,
        path = keioTakaoCoords,
        intermediateStops = keioTakaoStops,
        stopCoords = keioTakaoCoords,
        stopArrMinutes = keioTakaoMins,
        headsignKana = "たかおさんぐち",
        tripRemainingStops = keioTakaoStops,
        tripRemainingMinutes = keioTakaoMins
    )

    // 5c. 東武東上線 急行 小川町行 (池袋 -> 川越, TJ-01〜TJ-21: 通過駅は薄字自動展開)
    val tobuTojoStops = listOf(
        "池袋", "成増", "和光市", "朝霞台", "志木", "ふじみ野", "川越"
    )
    val tobuTojoMins = listOf(0, 10, 13, 17, 20, 25, 31)
    val tobuTojoCoords = listOf(
        Pair(35.7295, 139.7109), Pair(35.7770, 139.6330), Pair(35.7880, 139.6125),
        Pair(35.8152, 139.5872), Pair(35.8222, 139.5756), Pair(35.8606, 139.5218),
        Pair(35.9069, 139.4831)
    )
    val tobuTojoLeg = RouteLeg(
        isWalk = false,
        fromName = "池袋",
        toName = "川越",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(43),
        operatorLabel = "東武鉄道",
        lineName = "東上線",
        lineColor = 0xFF004098L,
        headsign = "小川町",
        platform = "1番線",
        trainType = "急行",
        fare = 480,
        path = tobuTojoCoords,
        intermediateStops = tobuTojoStops,
        stopCoords = tobuTojoCoords,
        stopArrMinutes = tobuTojoMins,
        headsignKana = "おがわまち",
        tripRemainingStops = tobuTojoStops,
        tripRemainingMinutes = tobuTojoMins
    )

    // 6. 西東京バス 恩方ターミナル行 (八王子駅北口 -> 恩方ターミナル)
    val busStops = listOf(
        "八王子駅北口", "追分", "楢原町", "川原宿", "川原宿大橋", "恩方上宿", "恩方営業所", "恩方ターミナル"
    )
    val busMins = listOf(0, 6, 14, 21, 23, 26, 29, 32)
    val busCoords = busStops.indices.map { i -> Pair(35.6565 + i * 0.004, 139.3385 - i * 0.012) }
    val busLeg = RouteLeg(
        isWalk = false,
        fromName = "八王子駅北口",
        toName = "恩方ターミナル",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(31),
        operatorLabel = "西東京バス",
        lineName = "西東京バス 陣04",
        lineColor = 0xFFC0262DL,
        headsign = "恩方ターミナル",
        platform = "9番のりば",
        trainType = "路線バス",
        fare = 450,
        path = busCoords,
        intermediateStops = busStops,
        stopCoords = busCoords,
        stopArrMinutes = busMins,
        tripRemainingStops = busStops,
        tripRemainingMinutes = busMins
    )

    // 7. 東京駅立体乗換プリセット (JR中央特快 高尾→東京 [1・2番線 3F] ➔ JR京葉線 東京→舞浜 [地下1〜4番線 B4F])
    val keiyoStops = listOf("東京", "八丁堀", "越中島", "潮見", "新木場", "葛西臨海公園", "舞浜")
    val keiyoMins = listOf(0, 2, 4, 7, 9, 13, 16)
    val keiyoCoords = keiyoStops.indices.map { i -> Pair(35.6812 - i * 0.006, 139.7671 + i * 0.018) }
    val chuoArrTokyoLeg = chuoLeg.copy(
        depTime = now.minusMinutes(60),
        arrTime = now,
        platform = "1・2番線"
    )
    val keiyoNextLeg = RouteLeg(
        isWalk = false,
        fromName = "東京",
        toName = "舞浜",
        depTime = now.plusMinutes(7),
        arrTime = now.plusMinutes(23),
        operatorLabel = "JR東日本",
        lineName = "京葉線",
        lineColor = 0xFFC9252FL,
        headsign = "蘇我",
        platform = "地下1・2番線",
        trainType = "快速",
        fare = 230,
        path = keiyoCoords,
        intermediateStops = keiyoStops,
        stopCoords = keiyoCoords,
        stopArrMinutes = keiyoMins,
        headsignKana = "そが",
        tripRemainingStops = keiyoStops,
        tripRemainingMinutes = keiyoMins
    )
    val tokyoTransferItin = Itinerary(
        legs = listOf(chuoArrTokyoLeg, keiyoNextLeg),
        departure = chuoArrTokyoLeg.depTime ?: now.minusMinutes(60),
        arrival = keiyoNextLeg.arrTime ?: now.plusMinutes(23),
        transfers = 1,
        fare = 1090,
        knownFare = 1090,
        routeKey = "test_transfer_tokyo",
        isDestStation = true
    )

    // 8. 新宿駅立体乗換プリセット (JR中央線 立川→新宿 ➔ 京王線特急 新宿→調布)
    val shinjukuChuoLeg = chuoLeg.copy(
        toName = "新宿",
        depTime = now.minusMinutes(30),
        arrTime = now,
        platform = "7・8番線",
        intermediateStops = chuoStops.take(10),
        stopCoords = chuoCoords.take(10),
        stopArrMinutes = chuoMins.take(10)
    )
    val shinjukuKeioNextLeg = RouteLeg(
        isWalk = false,
        fromName = "新宿",
        toName = "調布",
        depTime = now.plusMinutes(6),
        arrTime = now.plusMinutes(22),
        operatorLabel = "京王電鉄",
        lineName = "京王線",
        lineColor = 0xFFDD0077L,
        headsign = "京王八王子",
        platform = "地下2・3番線",
        trainType = "特急",
        fare = 280,
        path = keioCoords.reversed(),
        intermediateStops = keioStops.reversed(),
        stopCoords = keioCoords.reversed(),
        stopArrMinutes = keioMins,
        headsignKana = "けいおうはちおうじ",
        tripRemainingStops = keioStops.reversed(),
        tripRemainingMinutes = keioMins
    )
    val shinjukuTransferItin = Itinerary(
        legs = listOf(shinjukuChuoLeg, shinjukuKeioNextLeg),
        departure = shinjukuChuoLeg.depTime ?: now.minusMinutes(30),
        arrival = shinjukuKeioNextLeg.arrTime ?: now.plusMinutes(22),
        transfers = 1,
        fare = 760,
        knownFare = 760,
        routeKey = "test_transfer_shinjuku",
        isDestStation = true
    )

    // 9. 調布駅 地下2層ホーム立体乗換プリセット (京王線 新宿→調布 [B2F] ➔ 京王相模原線 調布→橋本 [B3F])
    val chofuKeioLeg = keioLeg.copy(
        fromName = "新宿",
        toName = "調布",
        depTime = now.minusMinutes(16),
        arrTime = now,
        platform = "地下1・2番線"
    )
    val sagamiharaStops = listOf("調布", "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台", "京王永山", "京王多摩センター", "南大沢", "橋本")
    val sagamiharaMins = listOf(0, 2, 5, 7, 9, 12, 15, 17, 21, 26)
    val sagamiharaCoords = sagamiharaStops.indices.map { i -> Pair(35.6518 - i * 0.006, 139.5446 - i * 0.020) }
    val chofuSagamiharaNextLeg = RouteLeg(
        isWalk = false,
        fromName = "調布",
        toName = "橋本",
        depTime = now.plusMinutes(4),
        arrTime = now.plusMinutes(30),
        operatorLabel = "京王電鉄",
        lineName = "京王相模原線",
        lineColor = 0xFFDD0077L,
        headsign = "橋本",
        platform = "地下1・2番線(B2F)",
        trainType = "特急",
        fare = 310,
        path = sagamiharaCoords,
        intermediateStops = sagamiharaStops,
        stopCoords = sagamiharaCoords,
        stopArrMinutes = sagamiharaMins,
        headsignKana = "はしもと",
        tripRemainingStops = sagamiharaStops,
        tripRemainingMinutes = sagamiharaMins
    )
    val chofuTransferItin = Itinerary(
        legs = listOf(chofuKeioLeg, chofuSagamiharaNextLeg),
        departure = chofuKeioLeg.depTime ?: now.minusMinutes(16),
        arrival = chofuSagamiharaNextLeg.arrTime ?: now.plusMinutes(30),
        transfers = 1,
        fare = 450,
        knownFare = 450,
        routeKey = "test_transfer_chofu",
        isDestStation = true
    )

    // 10. 高尾駅 乗換プリセット (JR中央線 八王子→高尾 ➔ 京王高尾線 高尾→高尾山口 [天狗面目印])
    val takaoJrLeg = chuoLeg.copy(
        fromName = "八王子",
        toName = "高尾",
        depTime = now.minusMinutes(7),
        arrTime = now,
        platform = "3・4番線"
    )
    val takaoKeioNextLeg = RouteLeg(
        isWalk = false,
        fromName = "高尾",
        toName = "高尾山口",
        depTime = now.plusMinutes(5),
        arrTime = now.plusMinutes(8),
        operatorLabel = "京王電鉄",
        lineName = "京王高尾線",
        lineColor = 0xFFDD0077L,
        headsign = "高尾山口",
        platform = "京王5番線",
        trainType = "各駅停車",
        fare = 140,
        path = listOf(Pair(35.6421, 139.2818), Pair(35.6324, 139.2699)),
        intermediateStops = listOf("高尾", "高尾山口"),
        stopCoords = listOf(Pair(35.6421, 139.2818), Pair(35.6324, 139.2699)),
        stopArrMinutes = listOf(0, 3),
        headsignKana = "たかおさんぐち",
        tripRemainingStops = listOf("高尾", "高尾山口"),
        tripRemainingMinutes = listOf(0, 3)
    )
    val takaoTransferItin = Itinerary(
        legs = listOf(takaoJrLeg, takaoKeioNextLeg),
        departure = takaoJrLeg.depTime ?: now.minusMinutes(7),
        arrival = takaoKeioNextLeg.arrTime ?: now.plusMinutes(8),
        transfers = 1,
        fare = 320,
        knownFare = 320,
        routeKey = "test_transfer_takao",
        isDestStation = true
    )

    // 11. JR東海 315系 東海道本線 普通 浜松行 (富士 CA08 → 浜松 CA34：資料1〜3再現プリセット)
    val jr315TokaidoStops = listOf(
        "富士", "富士川", "新蒲原", "蒲原", "由比", "興津", "清水", "草薙",
        "東静岡", "静岡", "安倍川", "用宗", "焼津", "西焼津", "藤枝", "六合",
        "島田", "金谷", "菊川", "掛川", "愛野", "袋井", "御厨", "磐田",
        "豊田町", "天竜川", "浜松"
    )
    val jr315TokaidoMins = listOf(
        0, 4, 7, 10, 14, 19, 24, 29,
        33, 37, 42, 46, 52, 56, 61, 66,
        70, 75, 83, 90, 95, 99, 103, 107,
        111, 115, 120
    )
    val jr315TokaidoCoords = jr315TokaidoStops.indices.map { i ->
        Pair(35.1512 - i * 0.017, 138.6512 - i * 0.036)
    }
    val jr315TokaidoLeg = RouteLeg(
        isWalk = false,
        fromName = "富士",
        toName = "浜松",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(119),
        operatorLabel = "JR東海",
        lineName = "東海道本線",
        lineColor = 0xFFF5761AL,
        headsign = "浜松",
        platform = "4番線",
        trainType = "普通",
        fare = 1980,
        path = jr315TokaidoCoords,
        intermediateStops = jr315TokaidoStops,
        stopCoords = jr315TokaidoCoords,
        stopArrMinutes = jr315TokaidoMins,
        headsignKana = "はままつ",
        tripRemainingStops = jr315TokaidoStops,
        tripRemainingMinutes = jr315TokaidoMins
    )

    // 12. JR東海 315系 御殿場線 普通 沼津行 (国府津 CB00 → 沼津 CB18)
    val jr315GotembaStops = listOf(
        "国府津", "下曽我", "上大井", "相模金子", "松田", "東山北", "山北", "谷峨",
        "駿河小山", "足柄", "御殿場", "南御殿場", "富士岡", "岩波", "裾野", "長泉なめり",
        "下土狩", "大岡", "沼津"
    )
    val jr315GotembaMins = listOf(
        0, 5, 8, 11, 14, 18, 22, 27,
        33, 39, 46, 51, 55, 61, 67, 71,
        75, 79, 84
    )
    val jr315GotembaCoords = jr315GotembaStops.indices.map { i ->
        Pair(35.2809 - i * 0.010, 139.2130 - i * 0.020)
    }
    val jr315GotembaLeg = RouteLeg(
        isWalk = false,
        fromName = "国府津",
        toName = "沼津",
        depTime = now.minusMinutes(1),
        arrTime = now.plusMinutes(83),
        operatorLabel = "JR東海",
        lineName = "御殿場線",
        lineColor = 0xFF40743CL,
        headsign = "沼津",
        platform = "3番線",
        trainType = "普通",
        fare = 1170,
        path = jr315GotembaCoords,
        intermediateStops = jr315GotembaStops,
        stopCoords = jr315GotembaCoords,
        stopArrMinutes = jr315GotembaMins,
        headsignKana = "ぬまづ",
        tripRemainingStops = jr315GotembaStops,
        tripRemainingMinutes = jr315GotembaMins
    )

    fun wrapItin(leg: RouteLeg, key: String) = Itinerary(
        legs = listOf(leg),
        departure = leg.depTime ?: now,
        arrival = leg.arrTime ?: now.plusMinutes(30),
        transfers = 0,
        fare = leg.fare,
        knownFare = leg.fare ?: 0,
        routeKey = key,
        isDestStation = true
    )

    return listOf(
        LcdTestPreset("jr_central_315_tokaido", "🚃 JR東海 315系 東海道本線 (富士→浜松)", false, wrapItin(jr315TokaidoLeg, "test_jr315_tokaido")),
        LcdTestPreset("jr_central_315_gotemba", "🚃 JR東海 315系 御殿場線 (国府津→沼津)", false, wrapItin(jr315GotembaLeg, "test_jr315_gotemba")),
        LcdTestPreset("transfer_tokyo", "🔀 東京駅 構内立体乗換 (中央線➔京葉線)", false, tokyoTransferItin),
        LcdTestPreset("transfer_shinjuku", "🔀 新宿駅 構内立体乗換 (中央線➔京王線)", false, shinjukuTransferItin),
        LcdTestPreset("transfer_chofu", "🔀 調布駅 地下2層乗換 (京王➔相模原線)", false, chofuTransferItin),
        LcdTestPreset("transfer_takao", "🔀 高尾駅 目印乗換 (JR➔京王高尾線)", false, takaoTransferItin),
        LcdTestPreset("saikyo", "🚃 JR埼京線 各停 (動画再現)", false, wrapItin(saikyoLeg, "test_saikyo")),
        LcdTestPreset("saikyo_rapid", "🚃 JR埼京線 通勤快速 (通過駅あり)", false, wrapItin(saikyoRapidLeg, "test_saikyo_rapid")),
        LcdTestPreset("chuo", "🚃 JR中央特快 (通過駅あり)", false, wrapItin(chuoLeg, "test_chuo")),
        LcdTestPreset("keio", "🚃 京王線特急 (通過駅あり)", false, wrapItin(keioLeg, "test_keio")),
        LcdTestPreset("keio_takao", "🚃 京王高尾線 各停 (高尾山口行)", false, wrapItin(keioTakaoLeg, "test_keio_takao")),
        LcdTestPreset("tobu_tojo", "🚃 東武東上線 急行 (TJ-01〜TJ-21)", false, wrapItin(tobuTojoLeg, "test_tobu_tojo")),
        LcdTestPreset("yamanote", "🚃 JR山手線 (新宿→東京)", false, wrapItin(yamanoteLeg, "test_yamanote")),
        LcdTestPreset("bus", "🚌 西東京バス (恩方行)", true, wrapItin(busLeg, "test_bus"))
    )
}

// ============================================================================
// 駅構内 3D立体構造図＆乗換ルートナビゲーション（1039_all.png 構内立体図準拠）
// ============================================================================

/**
 * 乗換駅・到着路線・次発路線から、実際の駅構内階層構造（高架・地上・橋上・地下コンコース・連絡通路・乗換改札・番線・推奨号車）を解決する
 */
fun resolveStationTransferStructure(
    stationKanji: String,
    fromLineName: String,
    fromPlatform: String,
    fromTotalCars: Int,
    nextTransitLeg: RouteLeg?,
    fallbackTransferBadges: List<TrainTransferBadgeInfo>
): StationTransferStructureInfo {
    val clean = stationKanji.removeSuffix("駅").trim()
    val stHira = resolveStationHiragana(clean, "")
    val stRomaji = resolveStationRomaji(clean, stHira)

    val fromTheme = resolveTrainLineTheme(fromLineName, "", 0L)
    val fromEn = resolveLineEnglishShort(fromLineName)

    val rawToLine = nextTransitLeg?.lineName?.takeIf { it.isNotBlank() }
        ?: fallbackTransferBadges.firstOrNull()?.nameJp
        ?: when (clean) {
            "東京" -> "京葉線"
            "新宿" -> "山手線"
            "高尾" -> "京王高尾線"
            "大月" -> "富士急行線"
            "甲府" -> "身延線"
            "国府津" -> "東海道線"
            "松田" -> "小田急小田原線（新松田）"
            "新松田" -> "JR御殿場線（松田）"
            "熱海" -> "東海道新幹線"
            "伊東" -> "伊豆急行線"
            "三島" -> "伊豆箱根鉄道駿豆線"
            "沼津" -> "御殿場線"
            "吉原" -> "岳南電車"
            "富士" -> "身延線"
            "清水" -> "静岡鉄道（新清水）"
            "草薙" -> "静岡鉄道（草薙）"
            "静岡" -> "東海道新幹線"
            "金谷" -> "大井川鐵道大井川本線"
            "掛川" -> "東海道新幹線"
            "浜松" -> "東海道新幹線"
            "新所原" -> "天竜浜名湖鉄道"
            "豊橋" -> "東海道新幹線"
            "調布" -> "京王相模原線"
            "明大前" -> "京王井の頭線"
            "分倍河原" -> "南武線"
            else -> "連絡線"
        }
    val toTheme = resolveTrainLineTheme(rawToLine, nextTransitLeg?.operatorLabel ?: "", nextTransitLeg?.lineColor ?: 0L)
    val toLineColor = fallbackTransferBadges.firstOrNull { rawToLine.contains(it.nameJp) || it.nameJp.contains(rawToLine) }?.color
        ?: toTheme.lineColor
    val toEn = fallbackTransferBadges.firstOrNull { rawToLine.contains(it.nameJp) || it.nameJp.contains(rawToLine) }?.nameEn
        ?: resolveLineEnglishShort(rawToLine)

    val nextDepHm = nextTransitLeg?.depTime?.let { String.format("%02d:%02d発", it.hour, it.minute) } ?: "随時発車"
    val rawNextHead = nextTransitLeg?.headsign?.removeSuffix("行")?.removeSuffix("ゆき")?.trim().orEmpty()

    val clampCar = { c: Int -> c.coerceIn(1, fromTotalCars.coerceAtLeast(1)) }

    // 1. 東京駅 (1039_all.png 構内立体図完全準拠)
    if (clean == "東京") {
        val tokyoZones = listOf(
            StationLandmarkZone("①② 中央線", "Chūō 1-2", "3F高架", 0.14f, 0.16f, Color(0xFFF15A22)),
            StationLandmarkZone("③〜⑥ 山手・京浜", "Yamanote/Keihin", "1F地上", 0.34f, 0.18f, Color(0xFF80C241)),
            StationLandmarkZone("⑦〜⑩ 東海道・上野東京", "Tōkaidō 7-10", "1F地上", 0.56f, 0.18f, Color(0xFFF68B1E)),
            StationLandmarkZone("⑭〜㉓ 新幹線", "Shinkansen 14-23", "高架", 0.82f, 0.16f, Color(0xFF0072BC)),
            StationLandmarkZone("北通路・中央通路・南通路", "Concourse 1F", "1F", 0.48f, 0.50f, Color(0xFF475569)),
            StationLandmarkZone("丸ノ内線", "Marunouchi", "B2F", 0.16f, 0.82f, Color(0xFFF62E36)),
            StationLandmarkZone("総武快速①〜④", "Sōbu Rapid B5F", "B5F", 0.42f, 0.84f, Color(0xFF0068B7)),
            StationLandmarkZone("京葉線①〜④", "Keiyō B4F", "B4F", 0.82f, 0.84f, Color(0xFFC9252F))
        )

        val isFromChuo = fromLineName.contains("中央")
        val fromPlatJp = fromPlatform.ifBlank { if (isFromChuo) "1・2番線" else "3〜6番線" }
        val fromPlatEn = if (isFromChuo) "Track 1·2" else "Track 3-6"
        val fromFlJp = if (isFromChuo) "高架3F" else "地上1F"
        val fromFlEn = if (isFromChuo) "3F" else "1F"

        return when {
            rawToLine.contains("京葉") || rawToLine.contains("武蔵野") -> {
                val rec = clampCar(2)
                StationTransferStructureInfo(
                    stationKanji = "東京",
                    stationRomaji = "Tōkyō",
                    fromLineName = fromLineName,
                    fromLineEn = fromEn,
                    fromLineColor = fromTheme.lineColor,
                    fromPlatformJp = fromPlatJp,
                    fromPlatformEn = fromPlatEn,
                    fromFloorJp = fromFlJp,
                    fromFloorEn = fromFlEn,
                    recommendedCar = rec,
                    nearFacilityJp = "${rec}号車付近 南側階段・エスカレーター",
                    nearFacilityEn = "South Stairs/ES near Car $rec",
                    elevatorCar = clampCar(6),
                    concourseNameJp = "1F南のりかえ通路 ➔ 八重洲連絡通路(動く歩道3本)",
                    concourseNameEn = "South Passage ➔ Keiyō Moving Walk (x3)",
                    concourseFloorJp = "1F➔B1〜B3F",
                    concourseFloorEn = "1F➔B3F",
                    hasTransferGate = false,
                    transferGateNameJp = "八重洲南口側 京葉線連絡エスカレーター",
                    transferGateNameEn = "Keiyō Underground Escalator",
                    toLineName = rawToLine,
                    toLineEn = toEn,
                    toLineColor = toLineColor,
                    toLinePrefix = "JE",
                    toPlatformJp = nextTransitLeg?.platform?.ifBlank { "京葉地下1〜4番線" } ?: "京葉地下1〜4番線",
                    toPlatformEn = "Keiyō B4F Track 1-4",
                    toFloorJp = "地下4F",
                    toFloorEn = "B4F",
                    toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "舞浜・蘇我・西船橋方面",
                    toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Maihama / Soga",
                    nextDepTimeHm = nextDepHm,
                    estWalkMinutes = 6,
                    verticalDir = TransferVerticalDirection.DOWN_TO_UNDERGROUND,
                    step1Jp = "${rec}号車(東京寄り先頭側)から1F南通路へ下りる",
                    step2Jp = "床の赤ラインと動く歩道3本(約250m)を直進",
                    step3Jp = "Keiyo Street先の長尺ESでB4F 1〜4番線へ",
                    step1En = "Car $rec (Front/South) -> Down to 1F South Passage",
                    step2En = "Follow Red Floor Line & 3 Moving Walks (250m)",
                    step3En = "Long Escalator down to B4F Keiyō Track 1-4",
                    contextZones = tokyoZones,
                    carPositionHintJp = "進行方向・東京寄り先頭側(南端)",
                    carPositionHintEn = "Front / South end of train",
                    orientationBannerJp = "⬅ 丸の内側(赤レンガ) ｜ 八重洲南口・京葉線連絡通路側 ➡",
                    orientationBannerEn = "⬅ Marunouchi Side ｜ Yaesu South / Keiyō Passage ➡",
                    signboardCueJp = "頭上の赤色「JE 京葉線」看板と床の赤色誘導帯が目印",
                    signboardCueEn = "Follow RED [JE Keiyō Line] signs & red floor stripe",
                    keyLandmarkJp = "ecute東京(サウスコート)脇 ➔ 動く歩道3本 ➔ Keiyo Street売店前",
                    keyLandmarkEn = "ecute South Court ➔ 3 Moving Walks ➔ Keiyo Street shops",
                    concoursePinLabelJp = "📍目印:床の赤帯＆動く歩道3本",
                    concoursePinLabelEn = "📍Red Stripe & Moving Walks",
                    beginnerTipJp = "改札口は出ません！1F南通路で八重洲南口側へ進み、床の赤い京葉線ラインを辿れば迷わずB4Fへ着けます",
                    beginnerTipEn = "Do NOT exit gates! Follow the red floor stripe toward Yaesu South to reach the B4F escalators"
                )
            }
            rawToLine.contains("総武") || rawToLine.contains("横須賀") -> {
                val rec = clampCar(2)
                StationTransferStructureInfo(
                    stationKanji = "東京",
                    stationRomaji = "Tōkyō",
                    fromLineName = fromLineName,
                    fromLineEn = fromEn,
                    fromLineColor = fromTheme.lineColor,
                    fromPlatformJp = fromPlatJp,
                    fromPlatformEn = fromPlatEn,
                    fromFloorJp = fromFlJp,
                    fromFloorEn = fromFlEn,
                    recommendedCar = rec,
                    nearFacilityJp = "${rec}号車・${clampCar(5)}号車 階段・ES",
                    nearFacilityEn = "Stairs/ES near Car $rec",
                    elevatorCar = clampCar(6),
                    concourseNameJp = "丸の内地下コンコース・総武地下直通ES",
                    concourseNameEn = "Marunouchi Underground Escalator",
                    concourseFloorJp = "1F➔B1F➔B4F",
                    concourseFloorEn = "1F➔B4F",
                    hasTransferGate = false,
                    transferGateNameJp = "改札内 丸の内地下連絡通路",
                    transferGateNameEn = "Underground Concourse",
                    toLineName = rawToLine,
                    toLineEn = toEn,
                    toLineColor = toLineColor,
                    toLinePrefix = "JO",
                    toPlatformJp = nextTransitLeg?.platform?.ifBlank { "総武地下1〜4番線" } ?: "総武地下1〜4番線",
                    toPlatformEn = "Sōbu B5F Track 1-4",
                    toFloorJp = "地下5F",
                    toFloorEn = "B5F",
                    toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "品川・横浜・千葉・成田空港方面",
                    toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Yokohama / Chiba",
                    nextDepTimeHm = nextDepHm,
                    estWalkMinutes = 4,
                    verticalDir = TransferVerticalDirection.DOWN_TO_UNDERGROUND,
                    step1Jp = "${rec}号車付近の階段・ESで1F丸の内側へ",
                    step2Jp = "青い「JO 総武線(地下)」看板の直通ESでB5Fへ",
                    step3Jp = "地下5F 横須賀・総武快速線 1〜4番線",
                    step1En = "Car $rec -> Down to 1F Marunouchi side",
                    step2En = "Follow BLUE [JO Sōbu Underground] Escalator",
                    step3En = "B5F Sōbu/Yokosuka Track 1-4",
                    contextZones = tokyoZones,
                    carPositionHintJp = "進行方向・東京寄り(2・5号車)",
                    carPositionHintEn = "Near Car 2 or Car 5",
                    orientationBannerJp = "⬅ 丸の内側(総武地下ホーム直結) ｜ 八重洲側 ➡",
                    orientationBannerEn = "⬅ Marunouchi (Sōbu B5F) ｜ Yaesu Side ➡",
                    signboardCueJp = "紺色「JO 横須賀・総武線(地下)」頭上看板が目印",
                    signboardCueEn = "Follow NAVY BLUE [JO Sōbu Line (Underground)] signs",
                    keyLandmarkJp = "1F丸の内南口/中央口近くの地下直通ロングエスカレーター",
                    keyLandmarkEn = "Direct underground escalator near Marunouchi Central/South",
                    concoursePinLabelJp = "📍目印:丸の内側 青色[JO地下]ES",
                    concoursePinLabelEn = "📍Blue [JO B5F] Escalator",
                    beginnerTipJp = "八重洲側ではなく「丸の内側(1・2番線真下方向)」へ進むと地下5階への直通エスカレーターがすぐ見つかります",
                    beginnerTipEn = "Head toward the Marunouchi side (directly beneath Track 1·2) for the direct escalator to B5F"
                )
            }
            rawToLine.contains("新幹線") -> {
                val rec = clampCar(5)
                StationTransferStructureInfo(
                    stationKanji = "東京",
                    stationRomaji = "Tōkyō",
                    fromLineName = fromLineName,
                    fromLineEn = fromEn,
                    fromLineColor = fromTheme.lineColor,
                    fromPlatformJp = fromPlatJp,
                    fromPlatformEn = fromPlatEn,
                    fromFloorJp = fromFlJp,
                    fromFloorEn = fromFlEn,
                    recommendedCar = rec,
                    nearFacilityJp = "${rec}号車・${clampCar(7)}号車 中央階段・ES",
                    nearFacilityEn = "Central Stairs/ES near Car $rec",
                    elevatorCar = clampCar(6),
                    concourseNameJp = "1F 中央通路 ➔ 新幹線中央乗換口 / 南乗換口",
                    concourseNameEn = "1F Central Passage ➔ Shinkansen Gate",
                    concourseFloorJp = "1F",
                    concourseFloorEn = "1F",
                    hasTransferGate = true,
                    transferGateNameJp = "新幹線 中央乗換口 / 南乗換口",
                    transferGateNameEn = "Shinkansen Transfer Gate",
                    toLineName = rawToLine,
                    toLineEn = toEn,
                    toLineColor = toLineColor,
                    toLinePrefix = "新幹線",
                    toPlatformJp = nextTransitLeg?.platform?.ifBlank { "14〜23番線" } ?: "14〜23番線",
                    toPlatformEn = "Track 14-23",
                    toFloorJp = "高架2F",
                    toFloorEn = "2F",
                    toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "新大阪・博多 / 仙台・新青森・金沢方面",
                    toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "Shinkansen Platforms",
                    nextDepTimeHm = nextDepHm,
                    estWalkMinutes = 4,
                    verticalDir = TransferVerticalDirection.DOWN_THEN_UP,
                    step1Jp = "${rec}号車付近から1F中央通路へ下りる",
                    step2Jp = "駅弁屋「祭」前の「新幹線乗換改札」を通過",
                    step3Jp = "2F 新幹線のりば(東北20〜23 / 東海道14〜19番線)",
                    step1En = "Car $rec -> Down to 1F Central Passage",
                    step2En = "Pass Shinkansen Transfer Gate (opposite Ekiben Matsuri)",
                    step3En = "Up to 2F Shinkansen Track 14-23",
                    contextZones = tokyoZones,
                    carPositionHintJp = "ホーム中央(5・7号車付近)",
                    carPositionHintEn = "Middle of platform (Car 5·7)",
                    orientationBannerJp = "⬅ 丸の内側 ｜ 1F中央通路を八重洲側(一番奥)へ直進 ➡",
                    orientationBannerEn = "⬅ Marunouchi ｜ Walk straight to Yaesu end of 1F Central ➡",
                    signboardCueJp = "東海道新幹線=青色🚄 / 東北・北陸新幹線=緑色🚄の頭上看板",
                    signboardCueEn = "Blue 🚄 = Tōkaidō Shinkansen / Green 🚄 = Tōhoku & Hokuriku",
                    keyLandmarkJp = "1F中央通路「駅弁屋 祭(緑の暖簾)」向かいの乗換改札口",
                    keyLandmarkEn = "Shinkansen Transfer Gate right across from 'Ekiben-ya Matsuri'",
                    concoursePinLabelJp = "📍目印:駅弁屋「祭」前の乗換改札",
                    concoursePinLabelEn = "📍Ekiben Matsuri / Transfer Gate",
                    beginnerTipJp = "外に出る八重洲改札ではなく、1F中央通路の奥にある「新幹線乗換口」を通ります（東北=緑・東海道=青の看板を確認）",
                    beginnerTipEn = "Use the 'Shinkansen Transfer Gate' inside 1F Central Passage (Green=Tōhoku/Hokuriku, Blue=Tōkaidō)"
                )
            }
            rawToLine.contains("丸ノ内") -> {
                val rec = clampCar(7)
                StationTransferStructureInfo(
                    stationKanji = "東京",
                    stationRomaji = "Tōkyō",
                    fromLineName = fromLineName,
                    fromLineEn = fromEn,
                    fromLineColor = fromTheme.lineColor,
                    fromPlatformJp = fromPlatJp,
                    fromPlatformEn = fromPlatEn,
                    fromFloorJp = fromFlJp,
                    fromFloorEn = fromFlEn,
                    recommendedCar = rec,
                    nearFacilityJp = "${rec}号車付近 丸の内地下階段・ES",
                    nearFacilityEn = "Stairs/ES near Car $rec",
                    elevatorCar = clampCar(6),
                    concourseNameJp = "B1F 丸の内地下中央口 ➔ メトロ改札(正面20m)",
                    concourseNameEn = "B1F Marunouchi Underground Central Gate",
                    concourseFloorJp = "B1F",
                    concourseFloorEn = "B1F",
                    hasTransferGate = true,
                    transferGateNameJp = "丸の内地下中央口 ➔ メトロ東京駅改札",
                    transferGateNameEn = "Marunouchi Underground Gate",
                    toLineName = rawToLine,
                    toLineEn = toEn,
                    toLineColor = toLineColor,
                    toLinePrefix = "M",
                    toPlatformJp = "1・2番線(B2F)",
                    toPlatformEn = "B2F Track 1·2",
                    toFloorJp = "地下2F",
                    toFloorEn = "B2F",
                    toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "銀座・霞ケ関・池袋方面",
                    toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Ginza / Ikebukuro",
                    nextDepTimeHm = nextDepHm,
                    estWalkMinutes = 4,
                    verticalDir = TransferVerticalDirection.DOWN_TO_UNDERGROUND,
                    step1Jp = "${rec}号車付近からB1Fグランスタ・丸の内地下へ",
                    step2Jp = "「丸の内地下中央口」を出て正面20mのメトロ改札へ",
                    step3Jp = "B2F 東京メトロ丸ノ内線 1・2番線ホーム",
                    step1En = "Car $rec -> Down to B1F Gransta / Marunouchi",
                    step2En = "Exit Marunouchi Underground Central -> Metro gate ahead",
                    step3En = "B2F Marunouchi Line Track 1·2",
                    contextZones = tokyoZones,
                    carPositionHintJp = "ホーム中ほど〜神田寄り(7号車)",
                    carPositionHintEn = "Near Car 7 (Middle-North)",
                    orientationBannerJp = "⬅ 丸の内地下中央口(メトロ直結) ｜ 八重洲・銀の鈴側 ➡",
                    orientationBannerEn = "⬅ Marunouchi Underground Exit (Metro) ｜ Yaesu Side ➡",
                    signboardCueJp = "赤色丸印「M 丸ノ内線」＆「丸の内地下中央口(B1F)」看板",
                    signboardCueEn = "Follow RED circle [M Marunouchi Line] & B1F Central Exit signs",
                    keyLandmarkJp = "B1Fグランスタ東京「丸の内坂」を下りた正面の改札口",
                    keyLandmarkEn = "Marunouchi Underground Central Gate at the bottom of Marunouchi Slope",
                    concoursePinLabelJp = "📍目印:B1F丸の内地下中央口正面",
                    concoursePinLabelEn = "📍B1F Marunouchi Central Gate",
                    beginnerTipJp = "地上(1F)の丸の内中央口ではなく「地下1階(B1F)の丸の内地下中央口」から出ると、目の前が丸ノ内線の改札です",
                    beginnerTipEn = "Exit from B1F 'Marunouchi Underground Central Gate' (not 1F) — the Metro gate is right in front of you"
                )
            }
            else -> {
                val rec = clampCar(5)
                val targetTracks = when {
                    rawToLine.contains("山手") -> "4・5番線"
                    rawToLine.contains("京浜東北") -> "3・6番線"
                    else -> "7〜10番線"
                }
                StationTransferStructureInfo(
                    stationKanji = "東京",
                    stationRomaji = "Tōkyō",
                    fromLineName = fromLineName,
                    fromLineEn = fromEn,
                    fromLineColor = fromTheme.lineColor,
                    fromPlatformJp = fromPlatJp,
                    fromPlatformEn = fromPlatEn,
                    fromFloorJp = fromFlJp,
                    fromFloorEn = fromFlEn,
                    recommendedCar = rec,
                    nearFacilityJp = "${rec}号車・${clampCar(7)}号車 中央階段・ES",
                    nearFacilityEn = "Central Stairs/ES near Car $rec",
                    elevatorCar = clampCar(6),
                    concourseNameJp = "1F 中央通路 (幅広いメインコンコース)",
                    concourseNameEn = "1F Central Concourse",
                    concourseFloorJp = "1F",
                    concourseFloorEn = "1F",
                    hasTransferGate = false,
                    transferGateNameJp = "改札内 1F中央通路",
                    transferGateNameEn = "In-gate Central Concourse",
                    toLineName = rawToLine,
                    toLineEn = toEn,
                    toLineColor = toLineColor,
                    toLinePrefix = toTheme.linePrefix,
                    toPlatformJp = nextTransitLeg?.platform?.ifBlank { targetTracks } ?: targetTracks,
                    toPlatformEn = "Track $targetTracks",
                    toFloorJp = "地上1F",
                    toFloorEn = "1F",
                    toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "品川・横浜 / 上野・大宮方面",
                    toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Shinagawa / Ueno",
                    nextDepTimeHm = nextDepHm,
                    estWalkMinutes = 3,
                    verticalDir = TransferVerticalDirection.DOWN_THEN_UP,
                    step1Jp = "${rec}号車付近の長いES・階段で1F中央通路へ",
                    step2Jp = "1F中央通路を八重洲方向へ進み番線看板を確認",
                    step3Jp = "${rawToLine} $targetTracks の階段・ESを上がる",
                    step1En = "Car $rec -> Escalator down to 1F Central",
                    step2En = "Walk along 1F Central Concourse toward Yaesu",
                    step3En = "Up to $rawToLine Platform ($targetTracks)",
                    contextZones = tokyoZones,
                    carPositionHintJp = "ホーム中央(5・6・7号車付近)",
                    carPositionHintEn = "Middle of platform (Car 5-7)",
                    orientationBannerJp = "⬅ ①②中央線(丸の内側) ｜ ③〜⑩各線ホーム(八重洲側へ順番に並ぶ) ➡",
                    orientationBannerEn = "⬅ Track 1·2 (Marunouchi) ｜ Track 3-10 lined up toward Yaesu ➡",
                    signboardCueJp = "頭上の大きな番線数字「③〜⑩」と路線カラー帯が目印",
                    signboardCueEn = "Look for large overhead Track numbers [3-10] & line colors",
                    keyLandmarkJp = "1F中央通路（天井が高い白壁のメインストリート・駅弁屋「祭」手前）",
                    keyLandmarkEn = "1F Central Passage (Wide high-ceiling main concourse)",
                    concoursePinLabelJp = "📍目印:1F中央通路 番線看板",
                    concoursePinLabelEn = "📍1F Central Track Signs",
                    beginnerTipJp = "東京駅の在来線は丸の内側から1・2番線(中央線)➔3〜6番線(山手・京浜)➔7〜10番線(東海道・上野東京)の順に並んでいます",
                    beginnerTipEn = "Platforms are numbered 1 to 10 in order from Marunouchi side toward Yaesu side along the 1F Central Passage"
                )
            }
        }
    }

    // 2. 新宿駅
    if (clean == "新宿") {
        val shinjukuZones = listOf(
            StationLandmarkZone("①〜④ 埼京・湘南新宿", "Saikyō 1-4", "1F南側", 0.14f, 0.20f, Color(0xFF00AC9A)),
            StationLandmarkZone("⑦〜⑫ 中央線快速・特急", "Chūō 7-12", "1F中央", 0.44f, 0.16f, Color(0xFFF15A22)),
            StationLandmarkZone("⑬〜⑯ 山手・中央総武", "Yamanote/Sōbu", "1F西側", 0.78f, 0.16f, Color(0xFF80C241)),
            StationLandmarkZone("東西自由通路・中央通路", "Concourse B1F", "B1F", 0.48f, 0.50f, Color(0xFF475569)),
            StationLandmarkZone("京王線①〜③", "Keiō B2F", "B2F西", 0.22f, 0.84f, Color(0xFFDD0077)),
            StationLandmarkZone("小田急線①〜⑩", "Odakyū", "1F/B1F", 0.52f, 0.84f, Color(0xFF0078C8)),
            StationLandmarkZone("丸ノ内・新宿・大江戸線", "Subway B2-B7F", "地下", 0.82f, 0.84f, Color(0xFFF62E36))
        )
        val isKeioOrOdakyu = rawToLine.contains("京王") || rawToLine.contains("小田急")
        val isSaikyo = rawToLine.contains("埼京") || rawToLine.contains("湘南")
        val rec = clampCar(if (isKeioOrOdakyu) 6 else if (isSaikyo) 2 else 8)
        val concourseJp = when {
            rawToLine.contains("京王") -> "B1F 中央西口コンコース・京王連絡改札口"
            rawToLine.contains("小田急") -> "B1F 中央西口・小田急線連絡改札口"
            isSaikyo -> "2F 南口・甲州街道改札内コンコース"
            else -> "B1F 中央通路・東西自由通路"
        }
        val toPlat = nextTransitLeg?.platform?.ifBlank {
            when {
                rawToLine.contains("京王") -> "京王地下1〜3番線"
                rawToLine.contains("小田急") -> "地上/地下ホーム"
                isSaikyo -> "1〜4番線"
                else -> "13〜16番線"
            }
        } ?: "乗換ホーム"
        val toFl = if (rawToLine.contains("京王") || rawToLine.contains("丸ノ内") || rawToLine.contains("都営")) "地下B2F" else "地上1F"
        val vDir = if (isSaikyo) TransferVerticalDirection.UP_OVERBRIDGE
        else if (toFl.contains("地下")) TransferVerticalDirection.DOWN_TO_UNDERGROUND
        else TransferVerticalDirection.DOWN_THEN_UP

        val signboardJp = when {
            rawToLine.contains("京王") -> "マゼンタ色「KO 京王線(中央西口)」の案内板が目印"
            rawToLine.contains("小田急") -> "青色「OH 小田急線(中央西口)」の案内板が目印"
            isSaikyo -> "緑色「JA 埼京線 ①〜④番線(南口側)」の頭上看板が目印"
            rawToLine.contains("丸ノ内") -> "赤丸「M 丸ノ内線(東西自由通路)」の案内板が目印"
            else -> "黄緑「JY 山手線」/ 黄色「JB 総武線 ⑬〜⑯番線」看板が目印"
        }
        val landmarkJp = when {
            rawToLine.contains("京王") -> "B1F中央西口「京王連絡改札」➔ 京王百貨店地下のりば"
            rawToLine.contains("小田急") -> "B1F中央西口「小田急乗換改札」(箱根そば・ロマンスカー案内前)"
            isSaikyo -> "2F南口コンコース(NewDays・ルミネ2側)奥の下りエスカレーター"
            else -> "B1F中央通路(アルプス広場・ベルク近く)から西側13〜16番線階段へ"
        }
        val tipJp = when {
            rawToLine.contains("京王") -> "南口ではなく「地下1F 中央西口(京王連絡口)」へ下りると、改札スルーで最短で京王百貨店地下ホームへ着けます"
            rawToLine.contains("小田急") -> "「B1F 中央西口」または「2F 南口」のどちらにも小田急乗換改札があります（6号車階段からB1Fが最短）"
            isSaikyo -> "埼京線・湘南新宿ライン(1〜4番線)は駅の南端にあります。地下(B1F)ではなく「2号車から2F南口側」へ上がるのが鉄則です！"
            else -> "新宿駅のJR番線は東口側から①〜④(埼京)➔⑦〜⑫(中央)➔⑬〜⑯(山手・総武)の順に西口側へ並んでいます"
        }

        return StationTransferStructureInfo(
            stationKanji = "新宿",
            stationRomaji = "Shinjuku",
            fromLineName = fromLineName,
            fromLineEn = fromEn,
            fromLineColor = fromTheme.lineColor,
            fromPlatformJp = fromPlatform.ifBlank { "7〜12番線" },
            fromPlatformEn = "Track 7-12",
            fromFloorJp = "地上1F",
            fromFloorEn = "1F",
            recommendedCar = rec,
            nearFacilityJp = "${rec}号車付近 階段・エスカレーター",
            nearFacilityEn = "Stairs/ES near Car $rec",
            elevatorCar = clampCar(5),
            concourseNameJp = concourseJp,
            concourseNameEn = "Shinjuku Transfer Concourse",
            concourseFloorJp = if (isSaikyo) "2F橋上" else "B1F地下",
            concourseFloorEn = if (isSaikyo) "2F" else "B1F",
            hasTransferGate = isKeioOrOdakyu || rawToLine.contains("メトロ") || rawToLine.contains("丸ノ内") || rawToLine.contains("都営"),
            transferGateNameJp = if (rawToLine.contains("京王")) "中央西口 京王線連絡改札口"
            else if (rawToLine.contains("小田急")) "小田急線乗換改札口"
            else "JR改札内連絡通路",
            transferGateNameEn = "Transfer Gate / Passage",
            toLineName = rawToLine,
            toLineEn = toEn,
            toLineColor = toLineColor,
            toLinePrefix = toTheme.linePrefix,
            toPlatformJp = toPlat,
            toPlatformEn = toPlat,
            toFloorJp = toFl,
            toFloorEn = if (toFl.contains("地下")) "B2F" else "1F",
            toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "${rawToLine}方面",
            toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for $toEn",
            nextDepTimeHm = nextDepHm,
            estWalkMinutes = if (isKeioOrOdakyu) 5 else 3,
            verticalDir = vDir,
            step1Jp = "${rec}号車付近の階段・ESで${if (isSaikyo) "2F南口コンコース" else "B1F中央西口/中央通路"}へ",
            step2Jp = if (isKeioOrOdakyu) "「中央西口 連絡改札」を通過し西口側へ" else "${concourseJp}を移動",
            step3Jp = "${toFl} ${rawToLine} ($toPlat) へ",
            step1En = "Car $rec -> Stairs/ES to ${if (isSaikyo) "2F South" else "B1F Central"}",
            step2En = "Follow signs for $toEn",
            step3En = "Arrive at $toEn ($toPlat)",
            contextZones = shinjukuZones,
            carPositionHintJp = if (isSaikyo) "東京・代々木寄り(2号車)" else if (isKeioOrOdakyu) "ホーム中央(6号車)" else "高尾・中野寄り(8号車)",
            carPositionHintEn = if (isSaikyo) "South end (Car 2)" else "Middle/North (Car $rec)",
            orientationBannerJp = "⬅ 東口・アルタ/ルミネエスト側 ｜ 西口・京王/小田急百貨店側 ➡",
            orientationBannerEn = "⬅ East Exit (Lumine Est) ｜ West Exit (Keiō / Odakyū Dept.) ➡",
            signboardCueJp = signboardJp,
            signboardCueEn = "Follow overhead color-coded transfer signs",
            keyLandmarkJp = landmarkJp,
            keyLandmarkEn = "Follow B1F Central West or 2F South Concourse signs",
            concoursePinLabelJp = if (isKeioOrOdakyu) "📍目印:B1F中央西口 連絡改札" else if (isSaikyo) "📍目印:2F南口コンコース" else "📍目印:B1F中央通路",
            concoursePinLabelEn = "📍Transfer Concourse",
            beginnerTipJp = tipJp,
            beginnerTipEn = "Check whether your transfer uses B1F Central Passage (West/Subway) or 2F South Concourse (Saikyō Line)"
        )
    }

    // 3. 御茶ノ水駅 (同一ホーム対面乗換: 中央線快速 ⇄ 中央・総武線各停)
    if (clean == "御茶ノ水" && (rawToLine.contains("総武") || rawToLine.contains("中央"))) {
        val rec = clampCar(5)
        return StationTransferStructureInfo(
            stationKanji = "御茶ノ水",
            stationRomaji = "Ochanomizu",
            fromLineName = fromLineName,
            fromLineEn = fromEn,
            fromLineColor = fromTheme.lineColor,
            fromPlatformJp = fromPlatform.ifBlank { "1・4番線" },
            fromPlatformEn = "Track 1·4",
            fromFloorJp = "地上1F",
            fromFloorEn = "1F",
            recommendedCar = rec,
            nearFacilityJp = "全号車OK！降りたホームの反対側（徒歩5秒）",
            nearFacilityEn = "Any Car! Opposite side of the same platform",
            elevatorCar = clampCar(6),
            concourseNameJp = "同一島式ホーム 対面のりかえ (階段不要・徒歩0分)",
            concourseNameEn = "Direct Cross-Platform Transfer (0 min)",
            concourseFloorJp = "1F同一面",
            concourseFloorEn = "1F Same",
            hasTransferGate = false,
            transferGateNameJp = "ホーム向かい側へそのまま歩くだけ",
            transferGateNameEn = "Walk directly across platform",
            toLineName = rawToLine,
            toLineEn = toEn,
            toLineColor = toLineColor,
            toLinePrefix = toTheme.linePrefix,
            toPlatformJp = nextTransitLeg?.platform?.ifBlank { "2・3番線(向かい側)" } ?: "2・3番線(向かい側)",
            toPlatformEn = "Track 2·3 (Opposite side)",
            toFloorJp = "地上1F",
            toFloorEn = "1F",
            toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "秋葉原・錦糸町・千葉方面",
            toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Akihabara / Chiba",
            nextDepTimeHm = nextDepHm,
            estWalkMinutes = 1,
            verticalDir = TransferVerticalDirection.SAME_PLATFORM,
            step1Jp = "電車を降りたら階段は上らずその場へ",
            step2Jp = "同じホームの反対側(向かい側番線)を見る",
            step3Jp = "向かい側 2・3番線(黄色い総武線)に乗車",
            step1En = "Alight onto the island platform",
            step2En = "Do not take stairs for same-direction transfer",
            step3En = "Board at the opposite Track 2·3",
            contextZones = listOf(
                StationLandmarkZone("① 中央線(新宿方面)", "Chūō 1", "1F", 0.20f, 0.18f, Color(0xFFF15A22)),
                StationLandmarkZone("② 総武線(新宿方面)", "Sōbu 2", "1F", 0.40f, 0.18f, Color(0xFFFFD400)),
                StationLandmarkZone("③ 総武線(千葉方面)", "Sōbu 3", "1F", 0.60f, 0.18f, Color(0xFFFFD400)),
                StationLandmarkZone("④ 中央線(東京行)", "Chūō 4", "1F", 0.80f, 0.18f, Color(0xFFF15A22)),
                StationLandmarkZone("聖橋口(2F橋上)", "Hijiribashi 2F", "2F", 0.25f, 0.82f, Color(0xFF475569)),
                StationLandmarkZone("丸ノ内線・千代田線", "Metro B1/B2F", "地下", 0.75f, 0.82f, Color(0xFFF62E36))
            ),
            carPositionHintJp = "全号車対面（逆方向乗換のみ5号車階段）",
            carPositionHintEn = "All cars (Car 5 stairs for reverse dir.)",
            orientationBannerJp = "⬅ ①中央線下り＝②総武線西行 ｜ ③総武線東行＝④中央線上り ➡",
            orientationBannerEn = "⬅ Track 1 & 2 (Westbound) ｜ Track 3 & 4 (Eastbound) ➡",
            signboardCueJp = "黄色「JB 中央・総武線(各駅停車)」ホーム番線標が目印",
            signboardCueEn = "Look for YELLOW [JB Chūō-Sōbu Local] signs right across the platform",
            keyLandmarkJp = "降りたホームのすぐ向かい側（秋葉原・錦糸町方面⇔神田・東京方面）",
            keyLandmarkEn = "Directly across the same island platform",
            concoursePinLabelJp = "📍目印:同じホームの向かい側！",
            concoursePinLabelEn = "📍Across Same Platform!",
            beginnerTipJp = "御茶ノ水駅は方向別の対面ホームです！東京方面から秋葉原・千葉方面へ行く場合のみ、5号車階段で隣のホームへ渡ります",
            beginnerTipEn = "Same-direction transfers are cross-platform (5 sec). Only use Car 5 overbridge when reversing direction"
        )
    }

    // 4. 調布駅 (京王線・京王相模原線 地下2層構造 B2F下り ⇄ B3F上り)
    if (clean == "調布") {
        val rec = clampCar(6)
        return StationTransferStructureInfo(
            stationKanji = "調布",
            stationRomaji = "Chōfu",
            fromLineName = fromLineName,
            fromLineEn = fromEn,
            fromLineColor = fromTheme.lineColor,
            fromPlatformJp = fromPlatform.ifBlank { "B2F(1・2番線) / B3F(3・4番線)" },
            fromPlatformEn = "B2F Track 1·2 / B3F Track 3·4",
            fromFloorJp = "地下2F/3F",
            fromFloorEn = "B2F/B3F",
            recommendedCar = rec,
            nearFacilityJp = "同一ホーム対面 または ${rec}号車・${clampCar(3)}号車 直通ES",
            nearFacilityEn = "Same Platform or Car $rec Escalator",
            elevatorCar = clampCar(5),
            concourseNameJp = "地下2層構造 (B2F:下り1・2番線 ⇄ B3F:上り3・4番線)",
            concourseNameEn = "Double-Deck Underground (B2F ⇄ B3F)",
            concourseFloorJp = "B2F⇄B3F",
            concourseFloorEn = "B2F⇄B3F",
            hasTransferGate = false,
            transferGateNameJp = "ホーム内直通エスカレーター・階段(B1Fへ上がらない)",
            transferGateNameEn = "Direct Platform Escalator (Stay on B2F/B3F)",
            toLineName = rawToLine,
            toLineEn = toEn,
            toLineColor = toLineColor,
            toLinePrefix = "KO",
            toPlatformJp = nextTransitLeg?.platform?.ifBlank { "1・2番線(B2F) / 3・4番線(B3F)" } ?: "1〜4番線",
            toPlatformEn = "B2F/B3F Track 1-4",
            toFloorJp = "地下2F/3F",
            toFloorEn = "B2F/B3F",
            toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "橋本・多摩センター / 新宿方面",
            toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for Hashimoto / Shinjuku",
            nextDepTimeHm = nextDepHm,
            estWalkMinutes = 2,
            verticalDir = TransferVerticalDirection.SAME_PLATFORM,
            step1Jp = "【同方向】降りたホームの向かい側番線へ(徒歩5秒)",
            step2Jp = "【別階層】3・6号車のホーム直通ESでB2F⇄B3F移動",
            step3Jp = "ホームドア上の行先表示(橋本方面/高尾方面)を確認し乗車",
            step1En = "Same dir: Walk across the same island platform",
            step2En = "Other floor: Use Car 3/6 direct B2F⇄B3F escalator",
            step3En = "Check platform screen door destination & board",
            contextZones = listOf(
                StationLandmarkZone("B1F 改札階(トリエ調布)", "Gate B1F (Trie)", "B1F", 0.50f, 0.16f, Color(0xFF475569)),
                StationLandmarkZone("B2F ①相模原線(橋本) ②京王線(八王子)", "Outbound B2F 1-2", "B2F", 0.26f, 0.82f, Color(0xFFDD0077)),
                StationLandmarkZone("B3F ③④ 上り新宿・都営新宿線方面", "Inbound B3F 3-4", "B3F", 0.75f, 0.82f, Color(0xFFDD0077))
            ),
            carPositionHintJp = "全号車対面（階層移動は3・6号車付近）",
            carPositionHintEn = "All cars (Car 3 & 6 for B2F⇄B3F ES)",
            orientationBannerJp = "⬆ B2F＝①橋本方面・②京王八王子/高尾方面 ｜ ⬇ B3F＝③④新宿方面",
            orientationBannerEn = "⬆ B2F = Track 1 (Hashimoto) · 2 (Takao) ｜ ⬇ B3F = Track 3·4 (Shinjuku)",
            signboardCueJp = "①番線=相模原線(橋本・よみうりランド) / ②番線=京王線(府中・高尾)",
            signboardCueEn = "Track 1 = Sagamihara Line (Hashimoto) / Track 2 = Keiō Line (Takao)",
            keyLandmarkJp = "フルスクリーンホームドア上の路線図＆3・6号車「B2F⇄B3F専用階段」",
            keyLandmarkEn = "Full-height platform doors & Car 3/6 direct B2F⇄B3F stairs",
            concoursePinLabelJp = "📍目印:B2F対面 or 直通ES",
            concoursePinLabelEn = "📍Same Deck or Direct ES",
            beginnerTipJp = "⚠️注意：地下1階(B1F)の改札階まで上がってしまうと遠回りです！B2F(下り)とB3F(上り)を直接結ぶエスカレーターを使ってください",
            beginnerTipEn = "Do NOT go all the way up to B1F concourse! Use the direct B2F⇄B3F escalators near Car 3 & 6"
        )
    }

    // 5. 高尾駅・八王子駅・立川駅・大月駅・甲府駅・明大前駅・分倍河原駅・北野駅・高幡不動駅・渋谷・池袋・大宮 等の実構造＆目印解決
    val layout = resolveStationPlatformLayout(clean, fromLineName, fromTotalCars, rawToLine)
    val recCar = layout.transferRecommendedCars.firstOrNull()
        ?: layout.stairsEscalatorCars.firstOrNull()
        ?: clampCar(fromTotalCars / 2)
    val evCar = layout.elevatorCars.firstOrNull() ?: clampCar(recCar + 1)

    val isCrossOperator = (fromLineName.contains("JR") || fromLineName.contains("中央") || fromLineName.contains("山手") || fromLineName.contains("埼京")) !=
        (rawToLine.contains("JR") || rawToLine.contains("中央") || rawToLine.contains("山手") || rawToLine.contains("埼京") || rawToLine.contains("横浜") || rawToLine.contains("南武") || rawToLine.contains("青梅") || rawToLine.contains("八高") || rawToLine.contains("武蔵野") || rawToLine.contains("身延") || rawToLine.contains("京葉") || rawToLine.contains("総武"))

    val (fromFlJp, concourseFlJp, toFlJp, vDir) = when (clean) {
        "明大前" -> Quadruple("地上2F(京王線)", "B1F中央連絡階段", "地下1F(井の頭線)", TransferVerticalDirection.DOWN_TO_UNDERGROUND)
        "北野" -> Quadruple("高架3F", "3F対面/2Fコンコース", "高架3F(1〜4番線)", TransferVerticalDirection.SAME_PLATFORM)
        "西国分寺" -> Quadruple("地上1F(中央線)", "2F乗換通路", "高架3F(武蔵野線)", TransferVerticalDirection.UP_OVERBRIDGE)
        "渋谷", "池袋" -> Quadruple("地上2F/1F", "1F/B1F乗換通路", "地下/高架ホーム", TransferVerticalDirection.UNDERGROUND_MULTI)
        else -> Quadruple("地上1F", "2F橋上連絡通路", "地上1F", TransferVerticalDirection.UP_OVERBRIDGE)
    }

    val concourseNameJp = when (clean) {
        "高尾" -> "2F 橋上連絡通路 ➔ 南口側「京王線乗換改札口」"
        "八王子" -> "2F 中央改札内跨線橋 (NewDays前・横浜線/八高線連絡)"
        "立川" -> "2F 中央・東改札内コンコース (ecute立川脇)"
        "大月" -> "丸太造り跨線橋 ➔ 3番線先端「富士急行のりかえ改札」"
        "甲府" -> "2F 橋上コンコース(信玄公像側) ➔ 身延線4・5番線階段"
        "分倍河原" -> "2F 橋上乗換改札口 (JR南武線⇄京王線 直結連絡改札)"
        "明大前" -> "ホーム中央「井の頭線連絡階段・ES」(改札内直結)"
        "高幡不動" -> "2F 橋上コンコース ➔ 京王高幡SC連絡通路(多摩モノレール)"
        "北野" -> "3F 同一ホーム対面(下り1・2番線) / 2F改札内コンコース"
        "吉祥寺" -> "2F/1F 公園口(南口)連絡通路 ➔ 京王井の頭線改札"
        "中野" -> "2F 乗換専用跨線橋 (改札内・東西線3・4番線直結)"
        "四ツ谷" -> "赤坂口・四ツ谷口コンコース ➔ 丸ノ内線(高架3F)/南北線(B3F)"
        "国分寺" -> "2F 橋上コンコース ➔ 西武線乗換改札口(5・7番線)"
        "西国分寺" -> "2F コンコース(NewDays脇) ➔ 3F高架 武蔵野線ホーム"
        "大宮" -> "2F 中央コンコース(まめの木・ecute大宮) ➔ 新幹線/各線"
        "池袋" -> "B1F 中央通路(いけふくろう像) / 南通路(西武) / 北通路(東武)"
        "渋谷" -> "3F ヒカリエ・スクランブルスクエアデッキ / 1Fハチ公改札"
        else -> layout.facilities.firstOrNull { it.isTransfer }?.labelJp ?: "乗換連絡通路・コンコース"
    }

    val defaultToPlat = nextTransitLeg?.platform?.ifBlank {
        when (clean) {
            "高尾" -> if (rawToLine.contains("京王")) "京王5・6番線" else "JR 1〜4番線"
            "八王子" -> if (rawToLine.contains("横浜")) "5・6番線" else if (rawToLine.contains("八高")) "1番線" else "2〜4番線"
            "立川" -> if (rawToLine.contains("南武")) "7・8番線" else if (rawToLine.contains("青梅")) "1・2番線" else "3〜6番線"
            "大月" -> if (rawToLine.contains("富士急")) "富士急1・2番線" else "JR 3〜5番線"
            "甲府" -> if (rawToLine.contains("身延")) "4・5番線" else "1〜3番線"
            "分倍河原" -> "1・2番線"
            "明大前" -> if (rawToLine.contains("井の頭")) "3・4番線(B1F)" else "1・2番線(2F)"
            "中野" -> if (rawToLine.contains("東西")) "3・4番線" else "1・2・5番線"
            "西国分寺" -> if (rawToLine.contains("武蔵野")) "3・4番線(3F)" else "1・2番線(1F)"
            else -> "乗換ホーム"
        }
    } ?: "乗換ホーム"

    val (carPosHint, orientBanner, signCue, keyLandmark, pinLabel, begTip) = when (clean) {
        "高尾" -> SixTuple(
            "八王子・東京寄り(6号車)階段",
            "⬅ 北口(天狗像・社寺風駅舎) ｜ 南口・京王高尾線のりば側 ➡",
            "ピンク色「KO 京王高尾線(高尾山口方面)」看板が目印",
            "3・4番線ホーム上の巨大「高尾山天狗面」横の階段を上がり右(南口側)へ",
            "📍目印:天狗面横階段➔京王連絡改札",
            "北口改札(外)へは出ず、2F通路を南口方向へ進むと「JR・京王乗換改札機」があります"
        )
        "八王子" -> SixTuple(
            "ホーム中央(5・6号車)階段・ES",
            "⬅ 北口(セレオ・京王八王子方面) ｜ 南口・横浜線⑤⑥番線側 ➡",
            "黄緑色「JH 横浜線 ⑤⑥番線」または橙色「八高線 ①番線」看板",
            "2F中央改札内コンコース「NewDays・駅弁売場」前のエスカレーター",
            "📍目印:2F NewDays前 ⑤⑥番線ES",
            if (rawToLine.contains("京王")) "JR八王子駅と京王八王子駅は約400m離れています。中央改札を出て右(北口)へ進み、歩行者デッキから東へ徒歩4分です"
            else "横浜線(新横浜・桜木町方面)は一番南側の5・6番線です。改札は出ずに2F跨線橋を南側へ渡ってください"
        )
        "立川" -> SixTuple(
            if (rawToLine.contains("南武")) "東京・国立寄り(2号車)東階段" else "ホーム中央(5・6号車)中央階段",
            "⬅ 北口(伊勢丹・立川北駅) ｜ 南口(グランデュオ・南武線⑦⑧番線) ➡",
            if (rawToLine.contains("南武")) "黄色「JN 南武線 ⑦⑧番線」頭上看板" else "オレンジ「JC 青梅・五日市線 ①②番線」看板",
            if (rawToLine.contains("南武")) "2号車階段から「東改札内跨線橋」を使うと混雑する中央通路を回避し最短！" else "2F ecute立川(エキナカ売店街)脇の1・2番線階段",
            if (rawToLine.contains("南武")) "📍目印:2号車 東跨線橋➔⑦⑧番線" else "📍目印:ecute立川脇 ①②番線階段",
            if (rawToLine.contains("モノレール")) "多摩モノレールはJR改札を出て2Fペデストリアンデッキ直結です（北口側=立川北駅 / 南口側=立川南駅）"
            else "南武線(7・8番線)へは東京寄り2号車の「東階段」を使うと一番早く乗り換えられます"
        )
        "大月" -> SixTuple(
            "高尾寄り(2号車)または甲府寄り(5号車)",
            "⬅ JR中央本線 ③〜⑤番線 ｜ 富士急行線 ①②番線(河口湖方面) ➡",
            "赤富士イラスト「🗻 富士急行線のりかえ口」看板が目印",
            "ログハウス風(丸太造り)の跨線橋を下り、3番線ホーム先端にある連絡改札機",
            "📍目印:丸太跨線橋➔3番線先端改札",
            "大月駅の富士急行線乗換は「3番線ホームの端にある専用のりかえ改札」を通ります（外の出口改札へ出ないよう注意！）"
        )
        "甲府" -> SixTuple(
            "ホーム中ほど(3・6号車付近)",
            "⬅ 南口(武田信玄公像・セレオ) ｜ 東側 ④⑤番線(JR身延線のりば) ➡",
            "オレンジ色「身延線(南甲府・身延・富士方面) ④⑤番線」看板",
            "2F橋上コンコースを東端(改札口と反対の奥側)へ進んだ突き当たりの階段",
            "📍目印:2Fコンコース奥 ④⑤番線階段",
            "身延線ホーム(4・5番線)は1番線のさらに東奥にあります。改札は出ずに2F通路の奥へ進んでください"
        )
        "明大前" -> SixTuple(
            "ホーム中央(3・6号車付近)下り階段",
            "⬅ 2F 京王線ホーム(新宿⇔調布) ｜ B1F 井の頭線ホーム(渋谷⇔吉祥寺) ➡",
            "水色/黄緑「IN 井の頭線(渋谷・下北沢・吉祥寺方面)」頭上看板",
            "ホーム中央にある幅広の下り階段・エスカレーター（端の出口階段ではなく中央！）",
            "📍目印:ホーム中央の直結下り階段",
            "💡迷い防止：ホーム端の階段は出口改札行きです！必ず「ホーム中央(3・6号車付近)の下り階段」を使えば改札なしで井の頭線へ直結します"
        )
        "分倍河原" -> SixTuple(
            "ホーム中央〜八王子寄り(3・6号車)",
            "⬅ 京王線ホーム(1・2番線) ｜ 2F連絡改札 ➔ JR南武線ホーム(1・2番線) ➡",
            "黄色「JN JR南武線(立川・府中本町・川崎方面)」看板",
            "階段を上がった2F橋上駅舎の中央にある「JR・京王 連絡自動改札機」",
            "📍目印:2F正面のJR・京王連絡改札",
            "階段を上がってすぐ正面の「乗換連絡改札機」にICカードをタッチすると、そのまま反対側の路線ホームへ下りられます"
        )
        "北野" -> SixTuple(
            "全号車対面（上り方面へは3・6号車階段）",
            "⬅ 3F ①②番線(京王八王子・高尾山口方面) ｜ ③④番線(新宿方面) ➡",
            "緑色「高尾山・高尾山口方面」またはピンク「京王八王子方面」案内板",
            "下り同士(新宿方面から高尾山口行)は降りた1・2番線ホームの向かい側で対面乗換！",
            "📍目印:下りは同じホーム向かい側",
            "新宿方面から来て高尾山口行に乗り換える場合は、階段を下りずに同じ島式ホーム(1・2番線)で待つだけです"
        )
        "高幡不動" -> SixTuple(
            "ホーム中央(3・6号車付近)上り階段",
            "⬅ 京王線・動物園線(1〜5番線) ｜ 京王高幡SC 2F連絡通路 ➔ 多摩モノレール ➡",
            "オレンジ色「多摩モノレール(立川・多摩センター方面)」案内サイン",
            "2F京王改札を出て直進 ➔ 京王高幡ショッピングセンター内の2F屋内連絡通路",
            "📍目印:2F高幡SC内の屋内連絡通路",
            "多摩モノレールへは2F改札を出てショッピングセンター内の2F通路をそのまま直進（外階段へ下りずに屋内移動できます）"
        )
        "中野" -> SixTuple(
            "ホーム中ほど〜東京寄り(6・9号車)",
            "⬅ ①②⑤中央線・総武線 ｜ ③④東京メトロ東西線(大手町・西船橋方面) ➡",
            "水色丸印「T 東京メトロ東西線 ③④番線」の頭上看板",
            "ホーム上の「乗換専用跨線橋(2F)」を上がり水色看板の3・4番線へ下りる",
            "📍目印:改札内2F跨線橋➔③④番線",
            "💡迷い防止：中野駅の東西線(3・4番線)はJRと同じ構内にあります！改札口は出ずに2Fの乗換跨線橋を渡ってください"
        )
        "西国分寺" -> SixTuple(
            "ホーム中央(4・6号車付近)階段・ES",
            "⬅ 1F 中央線ホーム(1・2番線) ｜ 3F高架 武蔵野線ホーム(3・4番線) ➡",
            "オレンジ色「JM 武蔵野線(府中本町・南浦和・新松戸方面)」看板",
            "2Fコンコースの「NewDays・はなまるうどん」前を通り3F高架ホームへのエスカレーターへ",
            "📍目印:2F NewDays横➔3F高架ES",
            "中央線(掘割1F)から2Fコンコースへ上がり、改札は出ずにそのまま3F高架の武蔵野線ホーム(3・4番線)へ上がります"
        )
        "吉祥寺" -> SixTuple(
            "ホーム中ほど〜新宿寄り(6・8号車)",
            "⬅ 北口(サンロード側) ｜ 公園口(南口)・京王井の頭線のりば側 ➡",
            "水色/ピンク「IN 京王井の頭線(下北沢・渋谷方面)」看板",
            "階段を下りて「公園口(南口)改札」方向の連絡通路を進み井の頭線改札へ",
            "📍目印:公園口側 井の頭線連絡口",
            "中央改札(北口)ではなく「公園口(南口)・アトレ本館側」の階段を下りると、屋内通路のまま井の頭線改札へ行けます"
        )
        "大宮" -> SixTuple(
            "ホーム中央(6号車付近)階段・ES",
            "⬅ 西口(そごう・新幹線13〜18番線) ｜ 東口(ルミネ・東武野田線) ➡",
            "緑色「🚄 東北・北海道・上越・北陸新幹線」頭上看板",
            "2F中央コンコース「まめの木(銀のモニュメント)」・ecute大宮脇の新幹線乗換口",
            "📍目印:2F「まめの木」＆新幹線乗換口",
            "2F中央コンコースに上がれば全路線へ繋がっています。新幹線は西口寄りの「新幹線乗換口」、東武線は「北改札」から東口北側へ"
        )
        else -> SixTuple(
            "${recCar}号車付近(階段・エスカレーター前)",
            "⬅ 到着ホーム(${fromFlJp}) ｜ 連絡通路(${concourseFlJp}) ➔ ${rawToLine}のりば ➡",
            "頭上の「${rawToLine}」路線カラー案内サインが目印",
            "${recCar}号車付近の階段・エスカレーターから${concourseNameJp}へ",
            "📍目印:${recCar}号車階段➔${concourseFlJp}",
            if (isCrossOperator) "階段付近の案内板に従い「${rawToLine} 乗換改札口」を通過して次発ホームへ向かってください"
            else "改札口は出ずに、頭上の「${rawToLine}」案内サインに従って連絡通路を進んでください"
        )
    }

    val zones = listOf(
        StationLandmarkZone("${fromLineName}ホーム", fromEn, fromFlJp, 0.18f, 0.20f, fromTheme.lineColor),
        StationLandmarkZone(concourseNameJp.take(12), "Concourse", concourseFlJp, 0.50f, 0.18f, Color(0xFF475569)),
        StationLandmarkZone("${rawToLine}($defaultToPlat)", toEn, toFlJp, 0.82f, 0.20f, toLineColor),
        StationLandmarkZone("🛗EV ${evCar}号車付近", "EV Car $evCar", fromFlJp, 0.25f, 0.84f, Color(0xFF0284C7)),
        StationLandmarkZone(layout.exitSummaryJp.ifBlank { "改札口・出口" }, "Exits", concourseFlJp, 0.75f, 0.84f, Color(0xFF059669))
    )

    return StationTransferStructureInfo(
        stationKanji = clean,
        stationRomaji = stRomaji,
        fromLineName = fromLineName,
        fromLineEn = fromEn,
        fromLineColor = fromTheme.lineColor,
        fromPlatformJp = fromPlatform.ifBlank { "到着ホーム" },
        fromPlatformEn = if (fromPlatform.isBlank()) "Arr. Track" else fromPlatform,
        fromFloorJp = fromFlJp,
        fromFloorEn = "Plat.",
        recommendedCar = recCar,
        nearFacilityJp = "${recCar}号車付近 階段・エスカレーター",
        nearFacilityEn = "Stairs/ES near Car $recCar",
        elevatorCar = evCar,
        concourseNameJp = concourseNameJp,
        concourseNameEn = "Transfer Concourse",
        concourseFloorJp = concourseFlJp,
        concourseFloorEn = "Concourse",
        hasTransferGate = isCrossOperator,
        transferGateNameJp = if (isCrossOperator) "${rawToLine} 連絡乗換改札口" else "改札内 乗換連絡通路",
        transferGateNameEn = if (isCrossOperator) "Transfer Gate" else "In-gate Passage",
        toLineName = rawToLine,
        toLineEn = toEn,
        toLineColor = toLineColor,
        toLinePrefix = toTheme.linePrefix,
        toPlatformJp = defaultToPlat,
        toPlatformEn = defaultToPlat,
        toFloorJp = toFlJp,
        toFloorEn = "Plat.",
        toHeadsignJp = if (rawNextHead.isNotBlank()) "${rawNextHead}行" else "${rawToLine}方面",
        toHeadsignEn = if (rawNextHead.isNotBlank()) "for $rawNextHead" else "for $toEn",
        nextDepTimeHm = nextDepHm,
        estWalkMinutes = if (isCrossOperator) 4 else 2,
        verticalDir = vDir,
        step1Jp = "${recCar}号車付近の階段・ESへ進む",
        step2Jp = "${concourseNameJp}を経由",
        step3Jp = "${rawToLine} ($defaultToPlat) へ",
        step1En = "Proceed to Stairs/ES near Car $recCar",
        step2En = if (isCrossOperator) "Pass through Transfer Gate" else "Walk along Transfer Concourse",
        step3En = "Arrive at $toEn ($defaultToPlat)",
        contextZones = zones,
        carPositionHintJp = carPosHint,
        carPositionHintEn = "Near Car $recCar",
        orientationBannerJp = orientBanner,
        orientationBannerEn = "Follow overhead transfer signs",
        signboardCueJp = signCue,
        signboardCueEn = "Follow overhead [$toEn] line-color signs",
        keyLandmarkJp = keyLandmark,
        keyLandmarkEn = "Proceed via $concourseFlJp transfer concourse",
        concoursePinLabelJp = pinLabel,
        concoursePinLabelEn = "📍Car $recCar ➔ $toEn",
        beginnerTipJp = begTip,
        beginnerTipEn = if (isCrossOperator) "Pass through the transfer gate for $toEn" else "Stay inside the gates and follow [$toEn] signs"
    )
}

private data class Quadruple<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)
private data class SixTuple<A, B, C, D, E, F>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D,
    val fifth: E,
    val sixth: F
)

private fun resolveLineEnglishShort(lineName: String): String = when {
    lineName.contains("中央本線") -> "Chūō Main Line"
    lineName.contains("中央") && lineName.contains("総武") -> "Chūō-Sōbu Line"
    lineName.contains("中央") -> "Chūō Line"
    lineName.contains("京葉") -> "Keiyō Line"
    lineName.contains("山手") -> "Yamanote Line"
    lineName.contains("京浜東北") -> "Keihin-Tōhoku"
    lineName.contains("埼京") -> "Saikyō Line"
    lineName.contains("総武快速") || lineName.contains("横須賀") -> "Sōbu/Yokosuka"
    lineName.contains("東海道新幹線") || lineName.contains("新幹線") -> "Shinkansen"
    lineName.contains("東海道") -> "Tōkaidō Line"
    lineName.contains("京王高尾") -> "Keiō Takao Line"
    lineName.contains("京王相模原") -> "Keiō Sagamihara"
    lineName.contains("井の頭") -> "Inokashira Line"
    lineName.contains("京王") -> "Keiō Line"
    lineName.contains("小田急") -> "Odakyū Line"
    lineName.contains("丸ノ内") -> "Marunouchi Line"
    lineName.contains("東西") -> "Tōzai Line"
    lineName.contains("千代田") -> "Chiyoda Line"
    lineName.contains("銀座") -> "Ginza Line"
    lineName.contains("横浜") -> "Yokohama Line"
    lineName.contains("南武") -> "Nambu Line"
    lineName.contains("青梅") -> "Ōme Line"
    lineName.contains("五日市") -> "Itsukaichi Line"
    lineName.contains("八高") -> "Hachikō Line"
    lineName.contains("武蔵野") -> "Musashino Line"
    lineName.contains("富士急") -> "Fujikyu Line"
    lineName.contains("身延") -> "Minobu Line"
    lineName.contains("モノレール") -> "Tama Monorail"
    else -> "Transfer Line"
}

/**
 * 駅構内3D立体構造図＆乗換ナビゲーション描画コンポーネント（1039_all.png 東京駅構内立体図インスパイア＋目印・看板色・初心者向け詳細案内対応）
 * ※ユーザー要望により、乗換ナビの図部分は英語切替を行わず常時日本語で固定表示する
 */
@Composable
private fun TrainLcdStationTransferStructureView(
    transferInfo: StationTransferStructureInfo,
    @Suppress("UNUSED_PARAMETER") langMode: TrainLcdLangMode,
    tickMillis: Long
) {
    // 乗換ナビの図部分は英語表記不要のため常時日本語表示に固定
    val isEnglish = false
    val animPhase = ((tickMillis % 2400L).toFloat() / 2400f)

    // 5段の非重複バンド構成（ヘッダー21dp + 看板目印20dp + 方角＆周辺番線帯34dp + 3D立体図＆3列カード104dp + 順路＆コツ39dp = 218dp）
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(218.dp)
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFF1F5F9),
                        Color(0xFFE2E8F0),
                        Color(0xFFF8FAFC)
                    )
                )
            )
            .clipToBounds()
    ) {
        // =========================================================================
        // 1. 最上部 (21.dp): 駅構内立体マップヘッダーバー（階層・推奨車両位置・EV号車・所要分数・次発時刻）
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(21.dp)
                .background(Color(0xFF1E293B))
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f)
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFF0284C7), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (isEnglish) "3D MAP" else "3D駅構内図",
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Text(
                    text = if (isEnglish) {
                        "${transferInfo.fromLineEn}(${transferInfo.fromFloorEn}) ➔ ${transferInfo.concourseNameEn}"
                    } else {
                        "${transferInfo.fromLineName}(${transferInfo.fromFloorJp}) ➔ ${transferInfo.concourseNameJp}"
                    },
                    color = Color(0xFFE2E8F0),
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                    )
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.5.dp)
            ) {
                // エレベーター号車バッジ（ベビーカー・大荷物でも安心）
                Box(
                    modifier = Modifier
                        .background(Color(0xFF0D9488), RoundedCornerShape(3.dp))
                        .padding(horizontal = 3.5.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (isEnglish) "🛗EV Car ${transferInfo.elevatorCar}" else "🛗EV ${transferInfo.elevatorCar}号車",
                        color = Color.White,
                        fontSize = 7.8.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .background(Color(0xFFEA580C), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = if (isEnglish) "~${transferInfo.estWalkMinutes}m" else "徒歩約${transferInfo.estWalkMinutes}分",
                        color = Color.White,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Box(
                    modifier = Modifier
                        .background(Color(0xFF0F172A), RoundedCornerShape(3.dp))
                        .border(0.8.dp, Color(0xFF38BDF8), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = transferInfo.nextDepTimeHm,
                        color = Color(0xFFFDE047),
                        fontSize = 8.2.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }

        // =========================================================================
        // 2. 第2段 (20.dp): 「🚩看板の色」＆「📍具体的な目印（店舗・モニュメント・通路特徴）」バー
        // =========================================================================
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color(0xFF0F172A),
                            Color(0xFF1E293B),
                            Color(0xFF0F172A)
                        )
                    )
                )
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // 頭上看板の色・サイン目印バッジ
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(0.47f)
            ) {
                Box(
                    modifier = Modifier
                        .background(transferInfo.toLineColor, RoundedCornerShape(2.5.dp))
                        .border(0.7.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(2.5.dp))
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                ) {
                    Text(
                        text = if (isEnglish) "🪧SIGN" else "🪧看板目印",
                        color = Color.White,
                        fontSize = 7.2.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Text(
                    text = if (isEnglish) transferInfo.signboardCueEn else transferInfo.signboardCueJp,
                    color = Color(0xFFFDE047),
                    fontSize = 8.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                    )
                )
            }

            // 区切り線
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(13.dp)
                    .background(Color(0xFF475569))
            )

            // 構内の具体的なランドマーク（店舗・モニュメント・階段位置）
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                modifier = Modifier.weight(0.53f)
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFFDC2626), RoundedCornerShape(2.5.dp))
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                ) {
                    Text(
                        text = if (isEnglish) "📍MARK" else "📍通過目印",
                        color = Color.White,
                        fontSize = 7.2.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Text(
                    text = if (isEnglish) transferInfo.keyLandmarkEn else transferInfo.keyLandmarkJp,
                    color = Color.White,
                    fontSize = 8.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                    )
                )
            }
        }

        // =========================================================================
        // 3. 第3段 (34.dp): 方角コンパス ＋ 周辺番線・路線コンテキスト帯（カードと一切重ならない専用エリア）
        // =========================================================================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(Color(0xFFE2E8F0).copy(alpha = 0.65f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .background(Color(0xDD0F172A), RoundedCornerShape(4.dp))
                    .border(0.7.dp, Color(0xFF475569), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 1.dp)
            ) {
                Text(
                    text = if (isEnglish) transferInfo.orientationBannerEn else transferInfo.orientationBannerJp,
                    color = Color(0xFFF8FAFC),
                    fontSize = 7.4.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.92f)
                    )
                )
            }
            if (transferInfo.contextZones.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                ) {
                    for (zone in transferInfo.contextZones) {
                        Row(
                            modifier = Modifier
                                .background(Color.White.copy(alpha = 0.94f), RoundedCornerShape(3.dp))
                                .border(0.8.dp, zone.color.copy(alpha = 0.85f), RoundedCornerShape(3.dp))
                                .padding(horizontal = 3.dp, vertical = 1.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(zone.color, RoundedCornerShape(2.dp))
                                    .padding(horizontal = 2.5.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = zone.floorTag,
                                    color = Color.White,
                                    fontSize = 6.2.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                            Text(
                                text = if (isEnglish) zone.labelEn else zone.labelJp,
                                color = Color(0xFF1E293B),
                                fontSize = 6.8.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                    }
                }
            }
        }

        // =========================================================================
        // 4. 中央 (104.dp): 3Dアイソメトリック駅構内立体フロア＋非重複3列乗換カード
        // =========================================================================
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            val vDir = transferInfo.verticalDir
            // 3つの立体フロアデッキのY座標比率を実際の階層移動方向に応じて決定
            val (arrDeckYRatio, concourseDeckYRatio, depDeckYRatio) = when (vDir) {
                TransferVerticalDirection.DOWN_TO_UNDERGROUND -> Triple(0.24f, 0.54f, 0.80f)
                TransferVerticalDirection.DOWN_THEN_UP -> Triple(0.26f, 0.78f, 0.28f)
                TransferVerticalDirection.UP_OVERBRIDGE -> Triple(0.76f, 0.26f, 0.76f)
                TransferVerticalDirection.SAME_PLATFORM -> Triple(0.52f, 0.52f, 0.52f)
                TransferVerticalDirection.UNDERGROUND_MULTI -> Triple(0.26f, 0.76f, 0.52f)
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // 背景の3Dアイソメトリック建築グリッド線（1039_all.png風の立体構内図パース）
                val gridColor = Color(0xFFCBD5E1).copy(alpha = 0.45f)
                for (i in 1..5) {
                    val gy = h * (i / 6f)
                    drawLine(
                        color = gridColor,
                        start = Offset(0f, gy),
                        end = Offset(w, gy),
                        strokeWidth = 0.8.dp.toPx()
                    )
                }
                for (i in -2..8) {
                    val gx = w * (i / 7f)
                    drawLine(
                        color = gridColor,
                        start = Offset(gx, 0f),
                        end = Offset(gx - 24.dp.toPx(), h),
                        strokeWidth = 0.8.dp.toPx()
                    )
                }

                // 3Dアイソメトリック・スラブ（立体ホーム・コンコース床板）描画ヘルパー
                fun drawIsometricSlab(
                    cx: Float,
                    cy: Float,
                    slabW: Float,
                    slabH: Float,
                    skewX: Float,
                    depth: Float,
                    topBrush: Brush,
                    edgeColor: Color,
                    hasTactile: Boolean,
                    floorGuideStripeColor: Color? = null
                ) {
                    val tl = Offset(cx - slabW / 2f + skewX, cy - slabH / 2f)
                    val tr = Offset(cx + slabW / 2f + skewX, cy - slabH / 2f)
                    val br = Offset(cx + slabW / 2f - skewX, cy + slabH / 2f)
                    val bl = Offset(cx - slabW / 2f - skewX, cy + slabH / 2f)

                    // 側面厚み（立体感）
                    val frontSide = Path().apply {
                        moveTo(bl.x, bl.y)
                        lineTo(br.x, br.y)
                        lineTo(br.x, br.y + depth)
                        lineTo(bl.x, bl.y + depth)
                        close()
                    }
                    drawPath(frontSide, color = darkenColor(edgeColor, 0.25f))

                    val rightSide = Path().apply {
                        moveTo(br.x, br.y)
                        lineTo(tr.x, tr.y)
                        lineTo(tr.x, tr.y + depth)
                        lineTo(br.x, br.y + depth)
                        close()
                    }
                    drawPath(rightSide, color = darkenColor(edgeColor, 0.40f))

                    // 上面スラブ
                    val topFace = Path().apply {
                        moveTo(tl.x, tl.y)
                        lineTo(tr.x, tr.y)
                        lineTo(br.x, br.y)
                        lineTo(bl.x, bl.y)
                        close()
                    }
                    drawPath(topFace, brush = topBrush)
                    drawPath(topFace, color = edgeColor, style = Stroke(width = 1.4.dp.toPx()))

                    // コンコース床面の案内カラーライン帯（東京駅の京葉線赤帯などの床面サイン表現）
                    if (floorGuideStripeColor != null) {
                        drawLine(
                            color = floorGuideStripeColor.copy(alpha = 0.65f),
                            start = Offset(bl.x + 8.dp.toPx(), cy + 2.dp.toPx()),
                            end = Offset(br.x - 8.dp.toPx(), cy + 2.dp.toPx()),
                            strokeWidth = 3.2.dp.toPx()
                        )
                    }

                    if (hasTactile) {
                        val tacY = br.y - 3.dp.toPx()
                        drawLine(
                            color = Color(0xFFFACC15),
                            start = Offset(bl.x + 6.dp.toPx(), tacY),
                            end = Offset(br.x - 6.dp.toPx(), tacY),
                            strokeWidth = 2.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 3.dp.toPx()), 0f)
                        )
                    }
                }

                val arrX = w * 0.19f
                val arrY = h * arrDeckYRatio
                val concX = w * 0.50f
                val concY = h * concourseDeckYRatio
                val depX = w * 0.81f
                val depY = h * depDeckYRatio

                val slabW = w * 0.28f
                val slabH = 22.dp.toPx()
                val skew = 8.dp.toPx()
                val depth = 5.dp.toPx()

                // 1) 降車ホーム3Dスラブ（左）
                drawIsometricSlab(
                    cx = arrX,
                    cy = arrY,
                    slabW = slabW,
                    slabH = slabH,
                    skewX = skew,
                    depth = depth,
                    topBrush = Brush.horizontalGradient(
                        listOf(Color(0xFFF8FAFC), Color(0xFFE2E8F0))
                    ),
                    edgeColor = transferInfo.fromLineColor,
                    hasTactile = true
                )

                // 降車ホーム上の列車シルエット＆推奨号車強調ブロック
                val trainCars = 5
                val carW = (slabW - 18.dp.toPx()) / trainCars
                val carStartX = arrX - slabW / 2f + 9.dp.toPx()
                for (i in 0 until trainCars) {
                    val isRec = (i == 2)
                    val cx = carStartX + i * carW
                    val cy = arrY - slabH / 2f - 6.5.dp.toPx()
                    drawRoundRect(
                        color = if (isRec) Color(0xFFEA580C) else transferInfo.fromLineColor.copy(alpha = 0.82f),
                        topLeft = Offset(cx + 1.dp.toPx(), cy),
                        size = Size(carW - 2.dp.toPx(), 7.5.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    )
                    if (isRec) {
                        drawRoundRect(
                            color = Color(0xFFFDE047),
                            topLeft = Offset(cx + 1.dp.toPx(), cy),
                            size = Size(carW - 2.dp.toPx(), 7.5.dp.toPx()),
                            cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx()),
                            style = Stroke(width = 1.3.dp.toPx())
                        )
                    }
                }

                // 2) コンコース・連絡通路・乗換改札 3Dスラブ（中央）＋床面案内カラー帯
                drawIsometricSlab(
                    cx = concX,
                    cy = concY,
                    slabW = w * 0.27f,
                    slabH = 21.dp.toPx(),
                    skewX = skew,
                    depth = 4.5.dp.toPx(),
                    topBrush = Brush.horizontalGradient(
                        listOf(Color(0xFFFEF3C7), Color(0xFFFDE68A))
                    ),
                    edgeColor = if (transferInfo.hasTransferGate) Color(0xFFEA580C) else Color(0xFF475569),
                    hasTactile = false,
                    floorGuideStripeColor = transferInfo.toLineColor
                )

                // 3) 乗車ホーム 3Dスラブ（右）
                drawIsometricSlab(
                    cx = depX,
                    cy = depY,
                    slabW = slabW,
                    slabH = slabH,
                    skewX = skew,
                    depth = depth,
                    topBrush = Brush.horizontalGradient(
                        listOf(Color(0xFFF8FAFC), Color(0xFFE2E8F0))
                    ),
                    edgeColor = transferInfo.toLineColor,
                    hasTactile = true
                )

                // 乗車ホーム上の次発列車シルエット
                val depCarStartX = depX - slabW / 2f + 9.dp.toPx()
                for (i in 0 until trainCars) {
                    val cx = depCarStartX + i * carW
                    val cy = depY - slabH / 2f - 6.5.dp.toPx()
                    drawRoundRect(
                        color = transferInfo.toLineColor,
                        topLeft = Offset(cx + 1.dp.toPx(), cy),
                        size = Size(carW - 2.dp.toPx(), 7.5.dp.toPx()),
                        cornerRadius = CornerRadius(2.dp.toPx(), 2.dp.toPx())
                    )
                }

                // 4) 立体階段・エスカレーター構造物（降車ホーム⇄コンコース、コンコース⇄乗車ホーム）
                fun draw3DStairsEscalator(p1: Offset, p2: Offset) {
                    val steps = 6
                    for (s in 0..steps) {
                        val t = s.toFloat() / steps.toFloat()
                        val sx = p1.x + (p2.x - p1.x) * t
                        val sy = p1.y + (p2.y - p1.y) * t
                        drawLine(
                            color = Color(0xFF334155),
                            start = Offset(sx - 4.5.dp.toPx(), sy),
                            end = Offset(sx + 4.5.dp.toPx(), sy),
                            strokeWidth = 1.6.dp.toPx()
                        )
                    }
                }

                val pStart = Offset(arrX + 6.dp.toPx(), arrY)
                val pMidLeft = Offset(concX - w * 0.09f, concY)
                val pMidRight = Offset(concX + w * 0.09f, concY)
                val pEnd = Offset(depX - 6.dp.toPx(), depY)

                if (vDir != TransferVerticalDirection.SAME_PLATFORM) {
                    draw3DStairsEscalator(pStart, pMidLeft)
                    draw3DStairsEscalator(pMidRight, pEnd)
                }

                // 5) アニメーション付き乗換誘導ルート（白縁＋オレンジ発光ライン＋進行ドット）
                val routePath = Path().apply {
                    moveTo(pStart.x, pStart.y)
                    lineTo(pMidLeft.x, pMidLeft.y)
                    lineTo(pMidRight.x, pMidRight.y)
                    lineTo(pEnd.x, pEnd.y)
                }

                drawPath(
                    path = routePath,
                    color = Color.White,
                    style = Stroke(width = 6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
                drawPath(
                    path = routePath,
                    color = Color(0xFFEA580C),
                    style = Stroke(width = 3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val segments = listOf(
                    Pair(pStart, pMidLeft),
                    Pair(pMidLeft, pMidRight),
                    Pair(pMidRight, pEnd)
                )
                for (seg in segments) {
                    val (a, b) = seg
                    for (k in 0..1) {
                        val frac = ((animPhase + k * 0.5f) % 1.0f)
                        val px = a.x + (b.x - a.x) * frac
                        val py = a.y + (b.y - a.y) * frac
                        drawCircle(
                            color = Color(0xFFFDE047),
                            radius = 3.dp.toPx(),
                            center = Offset(px, py)
                        )
                        drawCircle(
                            color = Color(0xFFDC2626),
                            radius = 1.6.dp.toPx(),
                            center = Offset(px, py)
                        )
                    }
                }

                // 出発点(現在地)と到着点(次発のりば)のピンサークル
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = pStart)
                drawCircle(color = Color(0xFFEA580C), radius = 4.dp.toPx(), center = pStart)
                drawCircle(color = Color.White, radius = 5.5.dp.toPx(), center = pEnd)
                drawCircle(color = transferInfo.toLineColor, radius = 4.dp.toPx(), center = pEnd)
            }

            // 3列均等Row（各列 weight(1f) + spacedBy(5.dp)）によりカード同士の横重なり・下端はみ出しを構造的に完全防止
            val (arrVertAlign, concVertAlign, depVertAlign) = when (vDir) {
                TransferVerticalDirection.DOWN_TO_UNDERGROUND ->
                    Triple(Alignment.TopCenter, Alignment.Center, Alignment.BottomCenter)
                TransferVerticalDirection.DOWN_THEN_UP ->
                    Triple(Alignment.TopCenter, Alignment.BottomCenter, Alignment.TopCenter)
                TransferVerticalDirection.UP_OVERBRIDGE ->
                    Triple(Alignment.BottomCenter, Alignment.TopCenter, Alignment.BottomCenter)
                TransferVerticalDirection.SAME_PLATFORM ->
                    Triple(Alignment.Center, Alignment.Center, Alignment.Center)
                TransferVerticalDirection.UNDERGROUND_MULTI ->
                    Triple(Alignment.TopCenter, Alignment.BottomCenter, Alignment.Center)
            }

            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 5.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                // 1) 左デッキのラベルカード（降車ホーム・番線・推奨号車＋車両位置の目安）
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = arrVertAlign
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xEE0F172A), RoundedCornerShape(5.dp))
                            .border(1.2.dp, transferInfo.fromLineColor, RoundedCornerShape(5.dp))
                            .padding(horizontal = 4.5.dp, vertical = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(1.5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(transferInfo.fromLineColor, RoundedCornerShape(2.dp))
                                    .padding(horizontal = 3.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = if (isEnglish) transferInfo.fromFloorEn else transferInfo.fromFloorJp,
                                    color = Color.White,
                                    fontSize = 6.8.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                            Text(
                                text = if (isEnglish) transferInfo.fromPlatformEn else transferInfo.fromPlatformJp,
                                color = Color.White,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                        Text(
                            text = if (isEnglish) {
                                "★Car ${transferInfo.recommendedCar} (${transferInfo.carPositionHintEn})"
                            } else {
                                "★${transferInfo.recommendedCar}号車 (${transferInfo.carPositionHintJp})"
                            },
                            color = Color(0xFFFDE047),
                            fontSize = 7.4.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                            )
                        )
                    }
                }

                // 2) 中央デッキの目印ピン吹き出し＋ラベルカード（連絡通路・コンコース・乗換改札口）
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = concVertAlign
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(Color(0xFFFEF08A), RoundedCornerShape(3.dp))
                                .border(1.dp, Color(0xFFDC2626), RoundedCornerShape(3.dp))
                                .padding(horizontal = 4.dp, vertical = 1.dp)
                        ) {
                            Text(
                                text = if (isEnglish) transferInfo.concoursePinLabelEn else transferInfo.concoursePinLabelJp,
                                color = Color(0xFF7F1D1D),
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                                )
                            )
                        }

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    if (transferInfo.hasTransferGate) Color(0xEE7C2D12) else Color(0xEE1E293B),
                                    RoundedCornerShape(5.dp)
                                )
                                .border(
                                    1.2.dp,
                                    if (transferInfo.hasTransferGate) Color(0xFFFACC15) else Color(0xFF94A3B8),
                                    RoundedCornerShape(5.dp)
                                )
                                .padding(horizontal = 4.5.dp, vertical = 2.5.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .background(
                                            if (transferInfo.hasTransferGate) Color(0xFFEA580C) else Color(0xFF475569),
                                            RoundedCornerShape(2.dp)
                                        )
                                        .padding(horizontal = 2.5.dp, vertical = 0.5.dp)
                                ) {
                                    Text(
                                        text = if (isEnglish) transferInfo.concourseFloorEn else transferInfo.concourseFloorJp,
                                        color = Color.White,
                                        fontSize = 6.4.sp,
                                        fontWeight = FontWeight.Black,
                                        maxLines = 1,
                                        softWrap = false,
                                        style = LocalTextStyle.current.copy(
                                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                                            textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                                        )
                                    )
                                }
                                Text(
                                    text = if (transferInfo.hasTransferGate) {
                                        if (isEnglish) "🎫Gate" else "🎫乗換改札"
                                    } else {
                                        if (isEnglish) "Passage" else "改札内通路"
                                    },
                                    color = Color(0xFFFDE047),
                                    fontSize = 7.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                    style = LocalTextStyle.current.copy(
                                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                                        textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                                    )
                                )
                            }
                            Text(
                                text = if (isEnglish) transferInfo.concourseNameEn else transferInfo.concourseNameJp,
                                color = Color.White,
                                fontSize = 7.2.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                                style = LocalTextStyle.current.copy(
                                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                                    textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                                )
                            )
                        }
                    }
                }

                // 3) 右デッキのラベルカード（乗換先のりば・番線・行先）
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = depVertAlign
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xEE0F172A), RoundedCornerShape(5.dp))
                            .border(1.5.dp, transferInfo.toLineColor, RoundedCornerShape(5.dp))
                            .padding(horizontal = 4.5.dp, vertical = 3.dp),
                        verticalArrangement = Arrangement.spacedBy(1.5.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .background(transferInfo.toLineColor, RoundedCornerShape(2.dp))
                                    .padding(horizontal = 3.dp, vertical = 0.5.dp)
                            ) {
                                Text(
                                    text = if (isEnglish) transferInfo.toFloorEn else transferInfo.toFloorJp,
                                    color = Color.White,
                                    fontSize = 6.8.sp,
                                    fontWeight = FontWeight.Black,
                                    maxLines = 1,
                                    softWrap = false,
                                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                                )
                            }
                            Text(
                                text = if (isEnglish) transferInfo.toLineEn else transferInfo.toLineName,
                                color = Color.White,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Black,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                        Text(
                            text = if (isEnglish) {
                                "${transferInfo.toPlatformEn} (${transferInfo.toHeadsignEn})"
                            } else {
                                "${transferInfo.toPlatformJp} (${transferInfo.toHeadsignJp})"
                            },
                            color = Color(0xFF7DD3FC),
                            fontSize = 7.4.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                            )
                        )
                    }
                }
            }
        }

        // =========================================================================
        // 5. 最下部 (39.dp): 2段構成
        //    上段: 3ステップ順路ナビ（①階段・ES ➔ ②通路・改札 ➔ ③のりば）
        //    下段: 💡初めての駅でも迷わないコツ（誤出場防止・通路選びのワンポイントアドバイス）
        // =========================================================================
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(39.dp)
                .background(Color(0xFF0F172A))
                .padding(horizontal = 6.dp, vertical = 1.5.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // 上段: ① ➔ ② ➔ ③ ステップバー
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.5.dp)
            ) {
                val steps = listOf(
                    Triple("①", if (isEnglish) transferInfo.step1En else transferInfo.step1Jp, Color(0xFFEA580C)),
                    Triple("②", if (isEnglish) transferInfo.step2En else transferInfo.step2Jp, Color(0xFF0284C7)),
                    Triple("③", if (isEnglish) transferInfo.step3En else transferInfo.step3Jp, transferInfo.toLineColor)
                )
                steps.forEachIndexed { idx, (num, text, badgeCol) ->
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .background(badgeCol, RoundedCornerShape(2.5.dp))
                                .padding(horizontal = 3.dp, vertical = 0.5.dp)
                        ) {
                            Text(
                                text = num,
                                color = Color.White,
                                fontSize = 7.8.sp,
                                fontWeight = FontWeight.Black,
                                style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                            )
                        }
                        Text(
                            text = text,
                            color = if (idx == 2) Color(0xFFFDE047) else Color.White,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                textGeometricTransform = TextGeometricTransform(scaleX = 0.87f)
                            )
                        )
                    }
                    if (idx < 2) {
                        Text(
                            text = "▶",
                            color = Color(0xFF94A3B8),
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Black
                        )
                    }
                }
            }

            // 下段: 💡初めての駅でも迷わないコツ（黄色強調ガイドバー）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(17.dp)
                    .background(Color(0xFF1E293B), RoundedCornerShape(3.dp))
                    .border(0.7.dp, Color(0xFFF59E0B).copy(alpha = 0.7f), RoundedCornerShape(3.dp))
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Box(
                    modifier = Modifier
                        .background(Color(0xFFD97706), RoundedCornerShape(2.dp))
                        .padding(horizontal = 3.5.dp, vertical = 0.5.dp)
                ) {
                    Text(
                        text = if (isEnglish) "💡TIP" else "💡迷わないコツ",
                        color = Color.White,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
                Text(
                    text = if (isEnglish) transferInfo.beginnerTipEn else transferInfo.beginnerTipJp,
                    color = Color(0xFFFEF08A),
                    fontSize = 7.8.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                    )
                )
            }
        }
    }
}


// ============================================================================
// ドア開閉方向判定 ＆ 実車映像準拠ドア開閉アニメーション (E233系 トレインビジョン)
// ============================================================================

enum class TrainDoorOpenSide {
    LEFT,    // 進行方向 左側
    RIGHT,   // 進行方向 右側
    UNKNOWN  // 番線により変動する駅（高尾など）は方向固定せず標準表示
}

/**
 * 方面別で開くドアの向きが100%確定している駅（西八王子などの対向式・固定島式ホーム）のドア方向を返す
 * 高尾・八王子・立川・新宿・東京など到着番線によって左右が変わる駅は UNKNOWN を返して誤案内を防止する
 */
/**
 * 全駅対応版：駅の物理ホーム構造（対向式・島式・2面3線）＋ 番線情報 ＋ 始発/終着/直通の運用ルールから
 * 進行方向どちら側のドアが開くか（LEFT / RIGHT）を全駅で特定する
 */
fun resolveStationDoorOpenSide(
    stationKanji: String,
    lineName: String,
    fromName: String,
    toName: String,
    headsignKanji: String,
    platformText: String = ""
): TrainDoorOpenSide {
    val clean = stationKanji.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
    val cleanFrom = fromName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
    val cleanTo = toName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
    val cleanHead = headsignKanji.removeSuffix("駅").removeSuffix("行").removeSuffix("ゆき").trim()

    // 路線ごとの駅並び順から、下り（起点から離れる方向: isOutbound = true）か上り（false）かを判定
    val chuoOrder = listOf(
        "東京", "神田", "御茶ノ水", "水道橋", "飯田橋", "市ケ谷", "市ヶ谷", "四ツ谷", "信濃町", "千駄ケ谷", "千駄ヶ谷",
        "代々木", "新宿", "大久保", "東中野", "中野", "高円寺", "阿佐ケ谷", "阿佐ヶ谷", "荻窪", "西荻窪",
        "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川",
        "日野", "豊田", "八王子", "西八王子", "高尾", "相模湖", "藤野", "上野原", "四方津", "梁川",
        "鳥沢", "猿橋", "大月", "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢", "茅野", "上諏訪", "岡谷", "塩尻", "松本"
    )
    val omeItsukaichiOrder = listOf(
        "立川", "西立川", "東中神", "中神", "昭島", "拝島",
        "牛浜", "福生", "羽村", "小作", "河辺", "東青梅", "青梅", "宮ノ平", "日向和田", "石神前", "二俣尾", "軍畑", "沢井", "御嶽", "川井", "古里", "鳩ノ巣", "白丸", "奥多摩",
        "熊川", "東秋留", "秋川", "武蔵引田", "武蔵増戸", "武蔵五日市"
    )
    val hachikoOrder = listOf("八王子", "北八王子", "小宮", "拝島", "東福生", "箱根ケ崎", "箱根ヶ崎", "金子", "東飯能", "高麗川")
    val yokohamaOrder = listOf(
        "東神奈川", "大口", "菊名", "新横浜", "小机", "鴨居", "中山", "十日市場", "長津田", "成瀬",
        "町田", "古淵", "淵野辺", "矢部", "相模原", "橋本", "相原", "八王子みなみ野", "片倉", "八王子"
    )
    val nambuOrder = listOf(
        "川崎", "尻手", "矢向", "鹿島田", "平間", "向河原", "武蔵小杉", "武蔵中原", "武蔵新城", "武蔵溝ノ口",
        "津田山", "久地", "宿河原", "登戸", "中野島", "稲田堤", "矢野口", "稲城長沼", "南多摩", "府中本町",
        "分倍河原", "西府", "谷保", "矢川", "西国立", "立川"
    )
    val keioOrder = listOf(
        "新宿", "初台", "幡ヶ谷", "笹塚", "代田橋", "明大前", "下高井戸", "桜上水", "上北沢", "八幡山",
        "芦花公園", "千歳烏山", "仙川", "つつじヶ丘", "柴崎", "国領", "布田", "調布",
        "西調布", "飛田給", "武蔵野台", "多磨霊園", "東府中", "府中", "分倍河原", "中河原", "聖蹟桜ヶ丘", "百草園", "高幡不動",
        "南平", "平山城址公園", "長沼", "北野", "京王八王子",
        "京王片倉", "山田", "めじろ台", "狭間", "高尾", "高尾山口",
        "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台", "京王永山", "京王多摩センター", "京王堀之内", "南大沢", "多摩境", "橋本"
    )
    val jobanOrder = listOf(
        "品川", "新橋", "東京", "上野", "日暮里", "三河島", "南千住", "北千住",
        "綾瀬", "亀有", "金町", "松戸", "北松戸", "馬橋", "新松戸", "北小金", "南柏", "柏", "北柏", "我孫子", "天王台", "取手",
        "藤代", "龍ケ崎市", "龍ヶ崎市", "佐貫", "牛久", "ひたち野うしく", "荒川沖", "土浦",
        "神立", "高浜", "石岡", "羽鳥", "岩間", "友部", "内原", "赤塚", "偕楽園", "水戸",
        "勝田", "佐和", "東海", "大甕", "常陸多賀", "日立", "小木津", "十王", "高萩", "南中郷",
        "磯原", "大津港", "勿来", "植田", "泉", "湯本", "内郷", "いわき", "仙台"
    )
    val txOrder = listOf(
        "秋葉原", "新御徒町", "浅草", "南千住", "北千住", "青井", "六町", "八潮", "三郷中央", "南流山",
        "流山セントラルパーク", "流山おおたかの森", "柏の葉キャンパス", "柏たなか", "守谷", "みらい平", "みどりの",
        "万博記念公園", "研究学園", "つくば"
    )
    val mitoOrder = listOf(
        "小山", "小田林", "結城", "東結城", "川島", "玉戸", "下館", "新治", "大和", "岩瀬",
        "羽黒", "福原", "稲田", "笠間", "宍戸", "友部", "内原", "赤塚", "水戸", "勝田"
    )
    val suigunOrder = listOf(
        "水戸", "常陸青柳", "常陸津田", "後台", "下菅谷", "中菅谷", "上菅谷",
        "南酒出", "額田", "河合", "谷河原", "常陸太田",
        "常陸鴻巣", "瓜連", "静", "常陸大宮", "玉川村", "野上原", "山方宿", "中舟生", "下小川", "西金", "上小川", "袋田", "常陸大子",
        "下野宮", "矢祭山", "東館", "南石井", "磐城石井", "磐城塙", "近津", "中豊", "磐城棚倉", "郡山"
    )
    val josoOrder = listOf(
        "取手", "西取手", "寺原", "新取手", "ゆめみ野", "稲戸井", "戸頭", "南守谷", "守谷", "新守谷", "小絹", "水海道",
        "北水海道", "中妻", "三妻", "南石下", "石下", "玉村", "宗道", "下妻", "大宝", "騰波ノ江", "黒子", "大田郷", "下館"
    )
    val oaraiKashimaOrder = listOf(
        "水戸", "東水戸", "常澄", "大洗", "涸沼", "鹿島旭", "徳宿", "新鉾田", "北浦湖畔", "大洋",
        "鹿島灘", "鹿島大野", "長者ヶ浜潮騒はまなす公園前", "荒野台", "鹿島サッカースタジアム", "鹿島神宮"
    )
    val minatoOrder = listOf(
        "勝田", "工機前", "金上", "中根", "高田の鉄橋", "那珂湊", "殿山", "平磯", "美乃浜学園", "磯崎", "阿字ヶ浦"
    )

    fun checkOrder(order: List<String>): Boolean? {
        val f = order.indexOf(cleanFrom)
        val t = order.indexOf(cleanTo)
        if (f >= 0 && t >= 0 && f != t) return t > f
        val s = order.indexOf(clean)
        val h = order.indexOf(cleanHead)
        if (s >= 0 && h >= 0 && s != h) return h > s
        return null
    }

    val isOutbound = when {
        lineName.contains("常磐") || lineName.contains("ひたち") || lineName.contains("ときわ") -> checkOrder(jobanOrder)
        lineName.contains("つくばエクスプレス") -> checkOrder(txOrder)
        lineName.contains("水戸線") -> checkOrder(mitoOrder)
        lineName.contains("水郡") -> checkOrder(suigunOrder)
        lineName.contains("常総") -> checkOrder(josoOrder)
        lineName.contains("大洗鹿島") || lineName.contains("鹿島臨海") -> checkOrder(oaraiKashimaOrder)
        lineName.contains("湊線") || lineName.contains("ひたちなか") -> checkOrder(minatoOrder)
        lineName.contains("青梅") || lineName.contains("五日市") -> checkOrder(omeItsukaichiOrder) ?: checkOrder(chuoOrder)
        lineName.contains("八高") -> checkOrder(hachikoOrder)
        lineName.contains("横浜") -> checkOrder(yokohamaOrder)
        lineName.contains("南武") -> checkOrder(nambuOrder)
        lineName.contains("京王") -> checkOrder(keioOrder)
        else -> checkOrder(chuoOrder)
            ?: checkOrder(jobanOrder)
            ?: checkOrder(txOrder)
            ?: checkOrder(mitoOrder)
            ?: checkOrder(suigunOrder)
            ?: checkOrder(josoOrder)
            ?: checkOrder(oaraiKashimaOrder)
            ?: checkOrder(minatoOrder)
            ?: checkOrder(omeItsukaichiOrder)
            ?: checkOrder(yokohamaOrder)
            ?: checkOrder(nambuOrder)
            ?: checkOrder(hachikoOrder)
            ?: checkOrder(keioOrder)
    } ?: (cleanHead !in setOf("東京", "品川", "上野", "秋葉原", "新宿", "千葉", "東神奈川", "川崎", "取手", "小山"))

    // 番線番号（数字）が含まれている場合は抽出
    val platNum = Regex("""(\d+)""").find(platformText)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val kofuSideStations = setOf(
        "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢", "猿橋", "大月",
        "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢", "松本", "河口湖"
    )

    // ------------------------------------------------------------------------
    // A. 主要駅・複数番線駅の精密判定（番線指定優先 ＋ 始発・終着・直通の運用推論）
    // ------------------------------------------------------------------------
    when (clean) {
        "高尾" -> {
            // TakaoPlatformDoorResolver により高尾駅の1〜4番線（京王5・6番線）と進入方向から正確に判定
            val takaoGuidance = TakaoPlatformDoorResolver.resolveTakaoArrival(
                lineName = lineName,
                headsign = cleanHead,
                fromName = cleanFrom,
                toName = cleanTo,
                stops = listOfNotNull(cleanFrom.takeIf { it.isNotBlank() }, "高尾", cleanTo.takeIf { it.isNotBlank() }).distinct(),
                rawPlatformHint = if (cleanFrom == "高尾") platformText else null
            )
            return takaoGuidance.doorSide
        }

        "八王子" -> {
            if (platNum != null) {
                return when (platNum) {
                    1 -> TrainDoorOpenSide.LEFT  // 八高線
                    2 -> TrainDoorOpenSide.LEFT  // 中央線上り本線
                    3 -> if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT // 中線
                    4 -> TrainDoorOpenSide.RIGHT // 中央線下り本線
                    5 -> TrainDoorOpenSide.RIGHT // 横浜線
                    6 -> TrainDoorOpenSide.LEFT  // 横浜線
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            return when {
                lineName.contains("八高") -> TrainDoorOpenSide.LEFT
                lineName.contains("横浜") -> TrainDoorOpenSide.LEFT
                // 中央線：下り本線(4番線)は右側、上り本線(2番線)は左側
                isOutbound -> TrainDoorOpenSide.RIGHT
                else -> TrainDoorOpenSide.LEFT
            }
        }

        "立川" -> {
            if (platNum != null) {
                return when (platNum) {
                    1 -> TrainDoorOpenSide.LEFT  // 青梅線
                    2 -> TrainDoorOpenSide.RIGHT // 青梅線
                    3 -> TrainDoorOpenSide.RIGHT // 中央線上り本線
                    4 -> TrainDoorOpenSide.LEFT  // 中央線上り待避
                    5 -> TrainDoorOpenSide.LEFT  // 中央線下り待避・青梅直通
                    6 -> TrainDoorOpenSide.RIGHT // 中央線下り本線
                    7 -> TrainDoorOpenSide.LEFT  // 南武線
                    8 -> TrainDoorOpenSide.RIGHT // 南武線
                    else -> TrainDoorOpenSide.RIGHT
                }
            }
            return when {
                lineName.contains("南武") -> TrainDoorOpenSide.LEFT
                lineName.contains("青梅") && cleanFrom == "立川" -> TrainDoorOpenSide.LEFT // 1番線発
                // 中央線本線は上り(3番線)・下り(6番線)ともに島式ホームの進行方向右側
                else -> TrainDoorOpenSide.RIGHT
            }
        }

        "豊田" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 4 -> TrainDoorOpenSide.RIGHT
                    2, 3 -> TrainDoorOpenSide.LEFT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            // 下り本線(2番線)・上り本線(3番線)ともに進行方向左側（当駅始発東京行きのみ4番線＝右側）
            return if (!isOutbound && cleanFrom == "豊田") TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "国分寺" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 3 -> TrainDoorOpenSide.LEFT
                    2, 4 -> TrainDoorOpenSide.RIGHT
                    else -> if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
                }
            }
            // 下り本線(2番線)は右側、上り本線(3番線)は左側
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "武蔵小金井" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 3 -> TrainDoorOpenSide.LEFT
                    2, 4 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            // 下り本線(1番線)・上り本線(3番線)ともに進行方向左側
            return if (!isOutbound && cleanFrom == "武蔵小金井") TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "三鷹" -> {
            if (platNum != null) {
                return when (platNum) {
                    3, 5 -> TrainDoorOpenSide.LEFT
                    4, 6 -> TrainDoorOpenSide.RIGHT
                    else -> if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
                }
            }
            // 快速下り本線(4番線)は右側、快速上り本線(5番線)は左側
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "中野" -> {
            if (platNum != null) {
                return when (platNum) {
                    6, 8 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            // 快速下り(6番線)は右側、快速上り(5番線)は左側
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "新宿" -> {
            if (lineName.contains("京王")) return TrainDoorOpenSide.LEFT
            if (platNum != null) {
                return if (platNum % 2 == 0) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
            }
            // 中央線快速本線（下り12番線・上り8番線・特急10番線）はすべて進行方向右側
            return TrainDoorOpenSide.RIGHT
        }

        "御茶ノ水" -> {
            // 方向別複々線：快速下り(1番線)＝左側、快速上り(4番線)＝右側
            return if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
        }

        "東京" -> {
            if (platNum == 1) return TrainDoorOpenSide.LEFT
            return TrainDoorOpenSide.RIGHT
        }

        "大月" -> {
            if (platNum != null) {
                return when (platNum) {
                    3, 4 -> TrainDoorOpenSide.LEFT
                    5 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            // 下り本線(3番線)・大月止まり折り返し(4番線)は左側、甲府方面からの上り直通(5番線)は右側
            return if (!isOutbound && cleanFrom in kofuSideStations && cleanFrom != "大月") {
                TrainDoorOpenSide.RIGHT
            } else {
                TrainDoorOpenSide.LEFT
            }
        }

        "甲府" -> {
            if (platNum == 1) return TrainDoorOpenSide.LEFT
            return if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
        }

        "拝島" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 2, 4 -> TrainDoorOpenSide.LEFT
                    3, 5 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            return if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
        }

        "橋本" -> {
            if (lineName.contains("京王")) {
                return if (platNum == 2) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
            }
            // 横浜線橋本駅：上り本線(1番線)・下り本線(3番線)ともに進行方向左側
            return TrainDoorOpenSide.LEFT
        }

        // --------------------------------------------------------------------
        // 茨城県 主要ターミナル・乗換駅の精密ドア開閉方向判定
        // --------------------------------------------------------------------
        "水戸" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 2 -> TrainDoorOpenSide.LEFT  // 水郡線 1・2番線
                    3, 5, 7 -> TrainDoorOpenSide.LEFT
                    4, 6, 8 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.RIGHT
                }
            }
            return when {
                lineName.contains("水郡") -> TrainDoorOpenSide.LEFT // 1・2番線（切り欠き・島式北側）は左側
                lineName.contains("大洗鹿島") || lineName.contains("鹿島臨海") -> TrainDoorOpenSide.RIGHT // 8番線は右側
                // 常磐線・水戸線：上り本線(4番線)・下り本線(6・7番線)ともに島式ホームで原則右側（下り7番線のみ左側）
                isOutbound -> TrainDoorOpenSide.LEFT
                else -> TrainDoorOpenSide.RIGHT
            }
        }

        "勝田" -> {
            if (platNum != null) {
                return when (platNum) {
                    1 -> TrainDoorOpenSide.LEFT  // ひたちなか海浜鉄道湊線
                    2 -> TrainDoorOpenSide.RIGHT // 常磐線上り
                    3 -> TrainDoorOpenSide.LEFT  // 常磐線中線
                    4 -> TrainDoorOpenSide.RIGHT // 常磐線下り
                    else -> TrainDoorOpenSide.RIGHT
                }
            }
            return if (lineName.contains("湊線") || lineName.contains("ひたちなか")) {
                TrainDoorOpenSide.LEFT
            } else {
                TrainDoorOpenSide.RIGHT // 2番線(上り)・4番線(下り)とも進行方向右側
            }
        }

        "友部" -> {
            if (platNum != null) {
                return when (platNum) {
                    1 -> TrainDoorOpenSide.RIGHT // 常磐線上り本線
                    2 -> TrainDoorOpenSide.LEFT  // 常磐線下り本線
                    3 -> if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT // 水戸線折返し・水戸直通
                    4, 5 -> TrainDoorOpenSide.LEFT // 水戸線
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            return when {
                lineName.contains("水戸線") -> TrainDoorOpenSide.LEFT
                isOutbound -> TrainDoorOpenSide.LEFT  // 下り2番線＝左
                else -> TrainDoorOpenSide.RIGHT       // 上り1番線＝右
            }
        }

        "土浦" -> {
            if (platNum != null) {
                return when (platNum) {
                    1 -> TrainDoorOpenSide.LEFT  // 下り本線（単式1番線）
                    2 -> TrainDoorOpenSide.LEFT  // 中線
                    3 -> TrainDoorOpenSide.RIGHT // 上り本線（島式3番線）
                    else -> if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
                }
            }
            return if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
        }

        "取手" -> {
            if (platNum != null) {
                return when (platNum) {
                    1, 3, 5, 7 -> TrainDoorOpenSide.LEFT
                    2, 4, 6, 8 -> TrainDoorOpenSide.RIGHT
                    else -> TrainDoorOpenSide.LEFT
                }
            }
            return when {
                lineName.contains("常総") || lineName.contains("関東鉄道") -> TrainDoorOpenSide.LEFT
                lineName.contains("各") -> TrainDoorOpenSide.LEFT
                isOutbound -> TrainDoorOpenSide.RIGHT // 下り本線(6番線)＝右
                else -> TrainDoorOpenSide.LEFT        // 上り本線(3番線)＝左
            }
        }

        "守谷" -> {
            if (lineName.contains("常総") || lineName.contains("関東鉄道")) {
                return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
            }
            // つくばエクスプレス守谷駅（2面4線：下り本線2番線＝右、上り本線3番線＝左）
            if (platNum != null) {
                return if (platNum in listOf(1, 3)) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
            }
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "流山おおたかの森", "八潮" -> {
            // つくばエクスプレス2面4線駅：下り本線(2番線)＝右、上り本線(3番線)＝左
            if (platNum != null) {
                return if (platNum in listOf(1, 3)) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
            }
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }

        "つくば", "秋葉原" -> {
            if (lineName.contains("つくばエクスプレス")) {
                // 島式1面2線終端駅：1番線＝右、2番線＝左
                return if (platNum == 1) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
            }
        }

        "下館" -> {
            return when {
                lineName.contains("常総") || lineName.contains("関東鉄道") -> TrainDoorOpenSide.LEFT
                lineName.contains("真岡") -> TrainDoorOpenSide.RIGHT
                isOutbound -> TrainDoorOpenSide.RIGHT // 水戸線下り(友部方面・2番線)＝右
                else -> TrainDoorOpenSide.LEFT        // 水戸線上り(小山方面・1番線)＝左
            }
        }

        "上菅谷" -> {
            // 1番線(上り水戸行)＝左、2番線(下り常陸大子行)＝右、3番線(常陸太田支線)＝左
            return when {
                cleanHead == "常陸太田" || cleanFrom == "常陸太田" -> TrainDoorOpenSide.LEFT
                isOutbound -> TrainDoorOpenSide.RIGHT
                else -> TrainDoorOpenSide.LEFT
            }
        }

        "常陸大宮", "常陸大子", "大洗", "新鉾田", "那珂湊" -> {
            return if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }
    }

    // ------------------------------------------------------------------------
    // B. 全路線・固定構造駅の完全辞書
    // ------------------------------------------------------------------------

    // 1. 対向式ホーム（2面2線：上り・下りとも進行方向「左側」が開く駅）
    val bothLeftStations = setOf(
        // 中央線・中央本線
        "西八王子", "西国分寺", "武蔵境", "水道橋", "勝沼ぶどう郷", "東山梨", "春日居町",
        // 青梅線・五日市線
        "東中神", "中神", "小作", "東青梅", "宮ノ平", "石神前", "軍畑", "沢井", "川井", "白丸", "秋川",
        // 八高線
        "北八王子", "金子",
        // 横浜線
        "片倉", "八王子みなみ野", "相原", "相模原", "矢部", "淵野辺", "古淵", "十日市場",
        // 南武線
        "西国立", "矢川", "谷保", "西府", "分倍河原", "南多摩", "矢野口", "稲田堤", "中野島",
        "宿河原", "久地", "津田山", "武蔵溝ノ口", "武蔵小杉", "向河原", "平間", "鹿島田", "矢向", "府中本町",
        // 武蔵野線
        "北府中", "新小平", "新秋津", "東所沢", "新座", "北朝霞", "西浦和", "東浦和", "東川口", "越谷レイクタウン", "吉川",
        // 山手線・京浜東北線（外回り・内回り対向）
        "新大久保", "高田馬場", "目白", "大塚", "巣鴨", "駒込", "鶯谷", "有楽町", "浜松町",
        // 京王線・高尾線・相模原線
        "長沼", "平山城址公園", "南平", "百草園", "中河原", "多磨霊園", "武蔵野台", "西調布",
        "布田", "国領", "柴崎", "仙川", "千歳烏山", "芦花公園", "上北沢", "下高井戸", "明大前", "代田橋",
        "京王片倉", "山田", "めじろ台", "狭間", "高尾山口",
        "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "京王堀之内", "南大沢", "多摩境",
        // つくばエクスプレス（対向式ホーム 2面2線）
        "南千住", "青井", "三郷中央", "南流山", "流山セントラルパーク", "柏の葉キャンパス", "柏たなか",
        "みらい平", "みどりの", "万博記念公園", "研究学園",
        // 常磐線（対向式2面2線・上り下りとも左側開扉）
        "三河島", "藤代", "ひたち野うしく", "牛久", "荒川沖", "神立", "羽鳥", "岩間", "内原", "赤塚", "偕楽園",
        "佐和", "東海", "大甕", "小木津", "南中郷", "磯原", "大津港", "勿来", "植田", "泉", "湯本", "内郷",
        // 水戸線・水郡線・常総線・竜ヶ崎線・大洗鹿島線・湊線・鹿島線（単式・対向式）
        "小田林", "結城", "東結城", "川島", "玉戸", "新治", "大和", "岩瀬", "羽黒", "福原", "稲田", "笠間", "宍戸",
        "常陸津田", "後台", "下菅谷", "中菅谷", "常陸鴻巣", "瓜連", "静", "玉川村", "野上原", "山方宿", "中舟生", "下小川", "西金", "上小川", "袋田", "南酒出", "額田", "河合", "谷河原", "常陸太田",
        "西取手", "寺原", "新取手", "ゆめみ野", "稲戸井", "戸頭", "南守谷", "新守谷", "小絹", "北水海道", "中妻", "三妻", "南石下", "石下", "玉村", "宗道", "下妻", "大宝", "騰波ノ江", "黒子", "大田郷",
        "入地", "竜ヶ崎",
        "東水戸", "常澄", "涸沼", "鹿島旭", "徳宿", "北浦湖畔", "大洋", "鹿島灘", "鹿島大野", "長者ヶ浜潮騒はまなす公園前", "荒野台",
        "工機前", "金上", "中根", "高田の鉄橋", "殿山", "平磯", "美乃浜学園", "磯崎", "阿字ヶ浦",
        "香取", "十二橋", "潮来", "延方"
    )
    if (clean in bothLeftStations) {
        return TrainDoorOpenSide.LEFT
    }

    // 2. 島式ホーム（1面2線：上り・下りとも進行方向「右側」が開く駅）
    val bothRightStations = setOf(
        // 中央線・中央本線
        "神田", "飯田橋", "市ケ谷", "市ヶ谷", "四ツ谷", "信濃町", "千駄ケ谷", "千駄ヶ谷", "代々木",
        "大久保", "東中野", "高円寺", "阿佐ケ谷", "阿佐ヶ谷", "荻窪", "西荻窪", "吉祥寺", "日野",
        "藤野", "上野原", "梁川", "鳥沢", "猿橋", "初狩", "笹子", "甲斐大和",
        // 青梅線・五日市線
        "西立川", "昭島", "牛浜", "福生", "羽村", "河辺", "青梅", "日向和田", "二俣尾", "御嶽", "古里", "鳩ノ巣", "奥多摩",
        "東秋留", "武蔵増戸", "武蔵五日市",
        // 八高線
        "小宮", "東福生", "箱根ケ崎", "箱根ヶ崎", "東飯能",
        // 横浜線
        "成瀬", "長津田", "鴨居", "新横浜", "菊名", "大口",
        // 南武線
        "武蔵新城",
        // 山手線
        "渋谷", "恵比寿", "目黒", "五反田", "新橋",
        // 京王線
        "初台", "幡ヶ谷", "八幡山",
        // つくばエクスプレス・常磐線・水郡線・鹿島線（島式ホーム 1面2線）
        "新御徒町", "浅草", "北千住", "六町",
        "亀有", "金町", "北松戸", "馬橋", "新松戸", "北小金", "南柏", "北柏", "天王台", "十王", "高萩", "鹿島神宮",
        "常陸青柳"
    )
    if (clean in bothRightStations) {
        return TrainDoorOpenSide.RIGHT
    }

    // 3. 2面3線・方向別非対称駅（下りが左側・上りが右側、またはその逆で確定している駅）
    return when (clean) {
        // 下り本線(1番線・単式)＝左側、上り本線(2/3番線・島式)＝右側
        "東小金井", "国立", "相模湖", "四方津", "塩山", "山梨市", "石和温泉", "酒折",
        "熊川", "武蔵引田", "高麗川" -> {
            if (isOutbound) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
        }
        // 下り本線＝右側、上り本線＝左側
        "町田", "中山", "登戸", "武蔵中原", "尻手",
        "松戸", "柏", "我孫子", "龍ケ崎市", "龍ヶ崎市", "佐貫", "石岡", "常陸多賀", "日立", "水海道" -> {
            if (isOutbound) TrainDoorOpenSide.RIGHT else TrainDoorOpenSide.LEFT
        }
        // その他・地方駅や未登録駅でも番線があれば偶奇で判定し、なければ標準の左側(LEFT)を返して全駅で方向を提示
        else -> {
            if (platNum != null) {
                if (platNum % 2 == 1) TrainDoorOpenSide.LEFT else TrainDoorOpenSide.RIGHT
            } else {
                TrainDoorOpenSide.LEFT
            }
        }
    }
}

/**
 * 号車ごとの設備ミニバッジ（弱冷房車・グリーン車・トイレ・車椅子スペース）を返す
 */
fun resolveCarEquipmentBadge(
    lineName: String,
    totalCars: Int,
    carNum: Int
): Pair<String, Color>? {
    val isChuo = lineName.contains("中央") || lineName.contains("青梅") || lineName.contains("五日市")
    val isJoban = lineName.contains("常磐") && !lineName.contains("各") && !lineName.contains("特急")
    return when {
        // 12両編成（中央線快速グリーン車連結編成）
        totalCars == 12 && isChuo -> when (carNum) {
            4, 5 -> "🍀" to Color(0xFF16A34A)       // グリーン車
            9 -> "❄️" to Color(0xFF0284C7)          // 弱冷房車
            1, 12 -> "♿" to Color(0xFF2563EB)       // 車椅子・ベビーカー
            else -> null
        }
        // 常磐線特急（E657系10両編成：5号車グリーン車）
        lineName.contains("ひたち") || lineName.contains("ときわ") || (lineName.contains("常磐") && lineName.contains("特急")) -> when {
            carNum == 5 -> "🍀" to Color(0xFF16A34A)
            carNum in listOf(1, 3, 5, 7, 9) -> "🚻" to Color(0xFF0284C7)
            else -> null
        }
        // 常磐線（E531系 10両・15両：4・5号車グリーン車）
        isJoban && (totalCars == 10 || totalCars == 15) -> when (carNum) {
            4, 5 -> "🍀" to Color(0xFF16A34A)
            1, 10 -> "🚻" to Color(0xFF0284C7)
            8, 12 -> "❄️" to Color(0xFF0284C7)
            else -> null
        }
        // 常磐線（水戸以北5両）・水戸線（E531系5両付属編成）
        totalCars == 5 && (lineName.contains("常磐") || lineName.contains("水戸線")) -> when (carNum) {
            1 -> "🚻" to Color(0xFF0284C7)
            4 -> "❄️" to Color(0xFF0284C7)
            5 -> "♿" to Color(0xFF2563EB)
            else -> null
        }
        // つくばエクスプレス（6両編成：3号車弱冷房車）
        totalCars == 6 && lineName.contains("つくばエクスプレス") -> when (carNum) {
            3 -> "❄️" to Color(0xFF0284C7)
            1, 6 -> "♿" to Color(0xFF2563EB)
            else -> null
        }
        // 6両編成（中央本線211系 / 南武線E233系など）
        totalCars == 6 -> when {
            lineName.contains("中央本線") && carNum == 1 -> "🚻" to Color(0xFF0284C7)
            lineName.contains("中央本線") && carNum == 6 -> "♿" to Color(0xFF2563EB)
            carNum == 5 && !lineName.contains("中央本線") -> "❄️" to Color(0xFF0284C7)
            carNum == 1 || carNum == 6 -> "♿" to Color(0xFF2563EB)
            else -> null
        }
        // 1〜3両編成（JR東海313系・373系 / 水郡線・大洗鹿島線・常総線・湊線・竜ヶ崎線など）
        totalCars in 1..3 -> when {
            (lineName.contains("東海道") || lineName.contains("ホームライナー") || lineName.contains("御殿場") || lineName.contains("身延") ||
                lineName.contains("水郡") || lineName.contains("大洗鹿島") || lineName.contains("鹿島")) && carNum == 1 -> "🚻" to Color(0xFF0284C7)
            (lineName.contains("東海道") || lineName.contains("御殿場") || lineName.contains("身延")) && carNum == totalCars -> "♿" to Color(0xFF2563EB)
            carNum == 1 -> "♿" to Color(0xFF2563EB)
            else -> null
        }
        // 特急（E353系など）
        lineName.contains("あずさ") || lineName.contains("かいじ") || lineName.contains("富士回遊") || lineName.contains("特急") -> when {
            carNum == 9 && totalCars >= 9 -> "🍀" to Color(0xFF16A34A)
            carNum % 2 == 1 -> "🚻" to Color(0xFF0284C7)
            else -> null
        }
        // 10両・8両編成
        else -> when (carNum) {
            totalCars - 1 -> "❄️" to Color(0xFF0284C7)
            1, totalCars -> "♿" to Color(0xFF2563EB)
            else -> null
        }
    }
}

/**
 * ビュー4: 実車映像(`2118.mp4` / E233系トレインビジョン)完全再現のドア開閉アニメーションビュー
 * - 両開きドアが中央から左右の戸袋へスライドして開き、「足元にご注意ください / WATCH YOUR STEP」と青矢印が出現
 * - 進行方向のどちら側が開くか確定している駅（西八王子など）では「進行方向 左側（または右側）のドアが開きます」と明記
 */
/**
 * ビュー4: 実車映像(E233系トレインビジョン)完全再現の60fps滑らかドア開閉アニメーションビュー
 */
@Composable
private fun TrainLcdDoorOpeningView(
    doorSide: TrainDoorOpenSide,
    @Suppress("UNUSED_PARAMETER") lineColor: Color,
    arrivalPlatformLabel: String = "",
    isTerminus: Boolean = false
) {
    // 60fps〜120fpsで連続駆動するアニメーション進行度 (0.0f 〜 1.0f を 4200ms 周期でループ)
    val infiniteTransition = rememberInfiniteTransition(label = "doorOpenSmoothLoop")
    val loopProgress by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "doorLoopProgress"
    )

    // 開閉予告LEDランプ点滅（実車E233-7000・東急5050/2020・東武70000のドア鴨居赤色点滅灯）
    val doorLampBlink by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "doorLedBlink"
    )

    // 動画(00:00〜00:04)のタイミングを精密再現:
    // 0.00〜0.14 (約0.6秒): ドア閉状態キープ
    // 0.14〜0.46 (約1.35秒): 左右へ滑らかにスライドして開扉 (FastOutSlowInカーブ)
    // 0.46〜0.88 (約1.75秒): 全開状態でキープ
    // 0.88〜1.00 (約0.5秒): 次のループ開始へ向けて閉扉リセット
    val openProgress: Float = when {
        loopProgress < 0.14f -> 0f
        loopProgress < 0.46f -> {
            val t = ((loopProgress - 0.14f) / 0.32f).coerceIn(0f, 1f)
            FastOutSlowInEasing.transform(t)
        }
        loopProgress < 0.88f -> 1f
        else -> 0f
    }
    val lampIntensity = if (loopProgress in 0.06f..0.88f) 0.25f + 0.75f * doorLampBlink else 0.12f

    // 動画 00:02〜00:03: ドアが開いたあと、下から青い「⬆」矢印がスーッとせり上がって止まる動き
    val stepArrowSlide: Float = when {
        loopProgress < 0.36f -> 0f
        loopProgress < 0.62f -> {
            val t = ((loopProgress - 0.36f) / 0.26f).coerceIn(0f, 1f)
            FastOutSlowInEasing.transform(t)
        }
        loopProgress < 0.88f -> 1f
        else -> 0f
    }

    val platPrefix = if (arrivalPlatformLabel.isNotBlank()) "$arrivalPlatformLabel · " else ""
    val (headerJp, headerEn, sideBadgeText) = when (doorSide) {
        TrainDoorOpenSide.LEFT -> Triple(
            "進行方向 左側のドアが開きます",
            "Doors on the left side will open.",
            "${platPrefix}◀ 進行方向：左側"
        )
        TrainDoorOpenSide.RIGHT -> Triple(
            "進行方向 右側のドアが開きます",
            "Doors on the right side will open.",
            "${platPrefix}進行方向：右側 ▶"
        )
        TrainDoorOpenSide.UNKNOWN -> Triple(
            "こちら側のドアが開きます",
            "Doors on this side will open.",
            arrivalPlatformLabel
        )
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(188.dp)
            .background(Color(0xFFD8DCE2))
    ) {
        // 1. 上部メッセージ帯（シルバーホワイトのグラデーション＋日英併記ヘッダー）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(27.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(
                            Color(0xFFCFD6DF),
                            Color(0xFFFFFFFF),
                            Color(0xFFDCE2EA)
                        )
                    )
                )
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = headerJp,
                    color = Color(0xFF1E293B),
                    fontSize = 11.2.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                    )
                )
                Text(
                    text = " / ",
                    color = Color(0xFF475569),
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                )
                Text(
                    text = headerEn,
                    color = Color(0xFF1E293B),
                    fontSize = 10.2.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.86f)
                    )
                )
            }
        }

        // ヘッダー下の細い境界線
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(Color(0xFF94A3B8))
        )

        // 2. メインのドア開閉アニメーション領域 (60fps〜120fps Canvas描画)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clipToBounds()
        ) {
            // 先に「足元にご注意ください」を奥のレイヤー（白い開口部の上、ドアの下）に配置することで、
            // 動画(00:01)のようにドアが左右に開くにつれて文字が中央から徐々に現れる実車通りの見え方になる
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .width(132.dp)
                    .padding(top = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                if (isTerminus) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFFDC2626), RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "終点・お忘れ物にご注意",
                            color = Color.White,
                            fontSize = 8.2.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(
                                platformStyle = PlatformTextStyle(includeFontPadding = false),
                                textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                            )
                        )
                    }
                    Spacer(Modifier.height(3.dp))
                } else if (sideBadgeText.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .background(Color(0xFF059669), RoundedCornerShape(3.dp))
                            .padding(horizontal = 5.dp, vertical = 1.5.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = sideBadgeText,
                            color = Color.White,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            softWrap = false,
                            style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    text = "足元にご注意ください",
                    color = Color(0xFFDC2626),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.92f)
                    )
                )
                Spacer(Modifier.height(1.dp))
                Text(
                    text = "WATCH YOUR STEP",
                    color = Color(0xFFDC2626),
                    fontSize = 9.0.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    style = LocalTextStyle.current.copy(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        textGeometricTransform = TextGeometricTransform(scaleX = 0.90f)
                    )
                )
            }

            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height

                // 中央のドア開口部幅（画面幅の30%）と左右の壁幅（各35%）
                val doorwayLeft = w * 0.35f
                val doorwayRight = w * 0.65f
                val doorwayWidth = doorwayRight - doorwayLeft
                val singleDoorWidth = doorwayWidth * 0.5f

                // (A) 開口部下端の青い上向き矢印（動画 00:02〜00:03 の下からせり上がる足元注意アロー）
                if (stepArrowSlide > 0.01f) {
                    val cx = w * 0.5f
                    val travelDist = 26.dp.toPx()
                    val currentUpOffset = stepArrowSlide * travelDist
                    val tipY = h + 4.dp.toPx() - currentUpOffset
                    val headBottomY = tipY + 11.dp.toPx()
                    val baseBottomY = tipY + 26.dp.toPx()
                    val headHalfW = 19.dp.toPx()
                    val shaftHalfW = 8.5.dp.toPx()

                    val blueArrowPath = Path().apply {
                        moveTo(cx, tipY)
                        lineTo(cx + headHalfW, headBottomY)
                        lineTo(cx + shaftHalfW, headBottomY)
                        lineTo(cx + shaftHalfW, baseBottomY)
                        lineTo(cx - shaftHalfW, baseBottomY)
                        lineTo(cx - shaftHalfW, headBottomY)
                        lineTo(cx - headHalfW, headBottomY)
                        close()
                    }
                    drawPath(
                        path = blueArrowPath,
                        brush = Brush.verticalGradient(
                            listOf(
                                Color(0xFF6B85E6),
                                Color(0xFF93A8F4),
                                Color(0x0093A8F4)
                            ),
                            startY = tipY,
                            endY = baseBottomY
                        )
                    )
                }

                // (B) 左右にスライドする2枚のドア本体（動画と同じく全開時に端の取っ手枠がわずかに残る 92% スライド）
                val slideOffsetPx = openProgress * (singleDoorWidth * 0.92f)

                fun drawDoorLeaf(leafLeftX: Float, isLeftLeaf: Boolean) {
                    // ドアパネル本体（ダークチャコールグレー）
                    drawRect(
                        brush = Brush.horizontalGradient(
                            listOf(
                                Color(0xFF474C47),
                                Color(0xFF383D39),
                                Color(0xFF454A45)
                            ),
                            startX = leafLeftX,
                            endX = leafLeftX + singleDoorWidth
                        ),
                        topLeft = Offset(leafLeftX, 0f),
                        size = Size(singleDoorWidth, h)
                    )

                    // ドア外枠のシルバーインナーフレーム
                    val frameInset = 4.dp.toPx()
                    drawRect(
                        color = Color(0xFFB8C0CC),
                        topLeft = Offset(leafLeftX + frameInset, 3.dp.toPx()),
                        size = Size(singleDoorWidth - frameInset * 2, h - 4.dp.toPx()),
                        style = Stroke(width = 1.2.dp.toPx())
                    )

                    // 角丸の白いドア窓
                    val winMarginX = singleDoorWidth * 0.20f
                    val winTopY = h * 0.14f
                    val winW = (singleDoorWidth - winMarginX * 2).coerceAtLeast(8f)
                    val winH = h * 0.44f
                    drawRoundRect(
                        color = Color(0xFF1E2220),
                        topLeft = Offset(leafLeftX + winMarginX - 1.5.dp.toPx(), winTopY - 1.5.dp.toPx()),
                        size = Size(winW + 3.dp.toPx(), winH + 3.dp.toPx()),
                        cornerRadius = CornerRadius(5.dp.toPx())
                    )
                    drawRoundRect(
                        color = Color.White,
                        topLeft = Offset(leafLeftX + winMarginX, winTopY),
                        size = Size(winW, winH),
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )

                    // 実車E233-7000・東急・東武準拠：ドア合わせ目側の黄色い安全注意ライン（戸挟み防止テープ）
                    val doorSafetyYellowW = 2.4.dp.toPx()
                    val doorSafetyX = if (isLeftLeaf) {
                        leafLeftX + singleDoorWidth - doorSafetyYellowW - 2.2.dp.toPx()
                    } else {
                        leafLeftX + 2.2.dp.toPx()
                    }
                    drawRect(
                        color = Color(0xFFFACC15),
                        topLeft = Offset(doorSafetyX, 0f),
                        size = Size(doorSafetyYellowW, h)
                    )

                    // 中央合わせ目のシルバー・ゴムパッキン縦ライン
                    val centerEdgeX = if (isLeftLeaf) leafLeftX + singleDoorWidth - 1.2.dp.toPx() else leafLeftX + 1.2.dp.toPx()
                    drawLine(
                        color = Color(0xFFD1D5DB),
                        start = Offset(centerEdgeX, 0f),
                        end = Offset(centerEdgeX, h),
                        strokeWidth = 1.6.dp.toPx()
                    )
                }

                // 左扉と右扉を描画（中央の赤文字を覆い隠し、開くにつれて文字が現れる）
                drawDoorLeaf(leafLeftX = doorwayLeft - slideOffsetPx, isLeftLeaf = true)
                drawDoorLeaf(leafLeftX = doorwayLeft + singleDoorWidth + slideOffsetPx, isLeftLeaf = false)

                // (C) 左右の車内壁面（戸袋パネル）をドアの外側に上重ね描画
                val wallBrush = Brush.verticalGradient(
                    listOf(
                        Color(0xFFD8DCE3),
                        Color(0xFFC2C8D2),
                        Color(0xFFB4BCC8),
                        Color(0xFFCFD5DF)
                    )
                )
                drawRect(
                    brush = wallBrush,
                    topLeft = Offset(0f, 0f),
                    size = Size(doorwayLeft, h)
                )
                drawRect(
                    brush = wallBrush,
                    topLeft = Offset(doorwayRight, 0f),
                    size = Size(w - doorwayRight, h)
                )

                // 鴨居バー＆ドア開閉予告赤色点滅LEDランプ（E233-7000 / 東急5050・2020 / 東武70000 実車準拠）
                val headerBeamH = 8.dp.toPx()
                drawRect(
                    brush = Brush.verticalGradient(
                        listOf(Color(0xFF64748B), Color(0xFF94A3B8), Color(0xFF475569)),
                        startY = 0f,
                        endY = headerBeamH
                    ),
                    topLeft = Offset(doorwayLeft, 0f),
                    size = Size(doorwayWidth, headerBeamH)
                )
                val lampW = 28.dp.toPx()
                val lampH = 4.6.dp.toPx()
                val lampLeft = w * 0.5f - lampW / 2f
                val lampTop = (headerBeamH - lampH) / 2f
                // ランプ筐体
                drawRoundRect(
                    color = Color(0xFF1E293B),
                    topLeft = Offset(lampLeft - 1.5.dp.toPx(), lampTop - 1.dp.toPx()),
                    size = Size(lampW + 3.dp.toPx(), lampH + 2.dp.toPx()),
                    cornerRadius = CornerRadius(2.5.dp.toPx())
                )
                // 点滅グロー
                if (lampIntensity > 0.2f) {
                    drawRoundRect(
                        color = Color(0xFFEF4444).copy(alpha = 0.40f * lampIntensity),
                        topLeft = Offset(lampLeft - 4.dp.toPx(), lampTop - 2.dp.toPx()),
                        size = Size(lampW + 8.dp.toPx(), lampH + 4.dp.toPx()),
                        cornerRadius = CornerRadius(5.dp.toPx())
                    )
                }
                // 赤色LED発光バー
                drawRoundRect(
                    color = Color(
                        red = 0.45f + 0.55f * lampIntensity,
                        green = 0.08f + 0.14f * lampIntensity,
                        blue = 0.08f + 0.12f * lampIntensity,
                        alpha = 1f
                    ),
                    topLeft = Offset(lampLeft, lampTop),
                    size = Size(lampW, lampH),
                    cornerRadius = CornerRadius(2.dp.toPx())
                )

                // 戸袋エッジの黄色い引き込まれ注意縦ラインとシルバー柱
                val yellowStripW = 2.8.dp.toPx()
                drawRect(
                    color = Color(0xFFEAB308),
                    topLeft = Offset(doorwayLeft - yellowStripW, 0f),
                    size = Size(yellowStripW, h)
                )
                drawRect(
                    color = Color(0xFFEAB308),
                    topLeft = Offset(doorwayRight, 0f),
                    size = Size(yellowStripW, h)
                )
                drawLine(
                    color = Color(0xFF64748B),
                    start = Offset(doorwayLeft, 0f),
                    end = Offset(doorwayLeft, h),
                    strokeWidth = 1.5.dp.toPx()
                )
                drawLine(
                    color = Color(0xFF64748B),
                    start = Offset(doorwayRight, 0f),
                    end = Offset(doorwayRight, h),
                    strokeWidth = 1.5.dp.toPx()
                )

                // (D) 左右壁面上のオレンジ色グラデーション矢印 (◀ / ▶) — ドアと連動して外側へ滑らかにスライド
                val arrowShiftPx = openProgress * 22.dp.toPx()
                val arrowCenterY = h * 0.45f
                val arrowHalfH = 26.dp.toPx()
                val arrowHeadW = 20.dp.toPx()
                val arrowTailW = 22.dp.toPx()

                // 左側のオレンジ左向き矢印 ◀
                val leftTipX = (doorwayLeft * 0.52f) - arrowShiftPx
                val leftArrowPath = Path().apply {
                    moveTo(leftTipX, arrowCenterY)
                    lineTo(leftTipX + arrowHeadW, arrowCenterY - arrowHalfH)
                    lineTo(leftTipX + arrowHeadW, arrowCenterY - arrowHalfH * 0.45f)
                    lineTo(leftTipX + arrowHeadW + arrowTailW, arrowCenterY - arrowHalfH * 0.45f)
                    lineTo(leftTipX + arrowHeadW + arrowTailW, arrowCenterY + arrowHalfH * 0.45f)
                    lineTo(leftTipX + arrowHeadW, arrowCenterY + arrowHalfH * 0.45f)
                    lineTo(leftTipX + arrowHeadW, arrowCenterY + arrowHalfH)
                    close()
                }
                drawPath(
                    path = leftArrowPath,
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color(0xFFEA580C),
                            Color(0xFFF97316),
                            Color(0x00F97316)
                        ),
                        startX = leftTipX,
                        endX = leftTipX + arrowHeadW + arrowTailW
                    )
                )

                // 右側のオレンジ右向き矢印 ▶
                val rightTipX = doorwayRight + (w - doorwayRight) * 0.48f + arrowShiftPx
                val rightArrowPath = Path().apply {
                    moveTo(rightTipX, arrowCenterY)
                    lineTo(rightTipX - arrowHeadW, arrowCenterY - arrowHalfH)
                    lineTo(rightTipX - arrowHeadW, arrowCenterY - arrowHalfH * 0.45f)
                    lineTo(rightTipX - arrowHeadW - arrowTailW, arrowCenterY - arrowHalfH * 0.45f)
                    lineTo(rightTipX - arrowHeadW - arrowTailW, arrowCenterY + arrowHalfH * 0.45f)
                    lineTo(rightTipX - arrowHeadW, arrowCenterY + arrowHalfH * 0.45f)
                    lineTo(rightTipX - arrowHeadW, arrowCenterY + arrowHalfH)
                    close()
                }
                drawPath(
                    path = rightArrowPath,
                    brush = Brush.horizontalGradient(
                        listOf(
                            Color(0x00F97316),
                            Color(0xFFF97316),
                            Color(0xFFEA580C)
                        ),
                        startX = rightTipX - arrowHeadW - arrowTailW,
                        endX = rightTipX
                    )
                )
            }

            // (E) 左右下端の黄色い注意喚起ラベル（「ドア引き込まれにご注意」／「Caution」）
            Row(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.33f)
                        .height(19.dp)
                        .background(Color(0xFFFACC15), RoundedCornerShape(1.5.dp))
                        .border(0.6.dp, Color(0xFFEAB308), RoundedCornerShape(1.5.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "ドア引き込まれにご注意",
                        color = Color(0xFF111317),
                        fontSize = 9.2.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(
                            platformStyle = PlatformTextStyle(includeFontPadding = false),
                            textGeometricTransform = TextGeometricTransform(scaleX = 0.88f)
                        )
                    )
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.49f)
                        .height(19.dp)
                        .background(Color(0xFFFACC15), RoundedCornerShape(1.5.dp))
                        .border(0.6.dp, Color(0xFFEAB308), RoundedCornerShape(1.5.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "Caution",
                        color = Color(0xFF111317),
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        style = LocalTextStyle.current.copy(platformStyle = PlatformTextStyle(includeFontPadding = false))
                    )
                }
            }
        }
    }
}

/**
 * 路線名・列車種別・始発/終着/停車駅から、実車に完全準拠した編成両数を返す
 */
fun resolveRealisticCarCount(trainLeg: RouteLeg): Int {
    val line = trainLeg.lineName
    val type = trainLeg.trainType
    val head = trainLeg.headsign
    val from = trainLeg.fromName.removeSuffix("駅").trim()
    val to = trainLeg.toName.removeSuffix("駅").trim()
    val allStops = (trainLeg.intermediateStops + trainLeg.tripRemainingStops + listOf(from, to, head.removeSuffix("行").removeSuffix("ゆき").trim()))
        .map { it.removeSuffix("駅").substringBefore("(").substringBefore("（").trim() }
        .toSet()

    // 1. 特急列車・寝台特急・ホームライナー
    if (line.contains("サンライズ") || type.contains("サンライズ")) return 14
    // 御殿場線 特急ふじさん（小田急60000形 MSE 6両編成）
    if (line.contains("ふじさん") || type.contains("ふじさん") ||
        (line.contains("御殿場") && (line.contains("特急") || type.contains("特急")))
    ) {
        return 6
    }
    if (line.contains("ホームライナー") || type.contains("ホームライナー") ||
        line.contains("ふじかわ") || type.contains("ふじかわ") ||
        (line.contains("身延") && (line.contains("特急") || type.contains("特急")))
    ) {
        return 3
    }
    if (line.contains("サフィール") || type.contains("サフィール")) return 8
    if (line.contains("踊り子") || type.contains("踊り子")) {
        return if (line.contains("駿豆") || allStops.contains("修善寺")) 5 else 9
    }
    if (line.contains("富士回遊") || type.contains("富士回遊")) return 3
    if (line.contains("あずさ") || line.contains("かいじ") || type.contains("あずさ") || type.contains("かいじ") ||
        type.contains("はちおうじ") || type.contains("おうめ") || (line.contains("中央") && type.contains("特急"))
    ) {
        return 9
    }
    if (line.contains("ひたち") || line.contains("ときわ") || type.contains("ひたち") || type.contains("ときわ") ||
        (line.contains("常磐") && type.contains("特急"))
    ) {
        return 10
    }
    if (line.contains("ロマンスカー") || type.contains("ロマンスカー") ||
        type.contains("えのしま") || type.contains("はこね") ||
        ((line.contains("小田急") || trainLeg.operatorLabel.contains("小田急")) && type.contains("特急"))
    ) {
        return if (type.contains("えのしま") || type.contains("ふじさん")) 6 else 7
    }
    if (line.contains("京王ライナー") || type.contains("京王ライナー")) return 10

    // 1.2. 茨城県内各路線（つくばエクスプレス・水戸線・水郡線・常総線・竜ヶ崎線・大洗鹿島線・湊線・鹿島線・常磐線）
    if (line.contains("つくばエクスプレス")) return 6
    if (line.contains("水戸線")) return 5
    if (line.contains("水郡")) return 2
    if (line.contains("湊線") || line.contains("ひたちなか") || line.contains("竜ヶ崎")) return 1
    if (line.contains("常総") || line.contains("関東鉄道") || line.contains("大洗鹿島") || line.contains("鹿島臨海") || line.contains("鹿島線")) {
        return 2
    }
    if (line.contains("常磐")) {
        if (line.contains("各")) return 10
        val jobanNorthOfKatsuta = setOf("東海", "大甕", "常陸多賀", "日立", "小木津", "十王", "高萩", "南中郷", "磯原", "大津港", "勿来", "植田", "泉", "湯本", "内郷", "いわき")
        val jobanSouthOfTsuchiura = setOf("品川", "新橋", "東京", "上野", "日暮里", "三河島", "南千住", "北千住", "松戸", "柏", "我孫子", "天王台", "取手", "藤代", "龍ケ崎市", "牛久", "ひたち野うしく", "荒川沖")
        // 水戸・勝田〜高萩・いわき間の線内普通列車はE531系5両付属編成またはE501系5両編成
        if (allStops.any { it in jobanNorthOfKatsuta } && allStops.none { it in jobanSouthOfTsuchiura }) {
            return 5
        }
        // 常磐線快速（品川・上野〜取手・成田間の快速電車）はE231系15両編成、中距離電車（土浦・水戸・勝田方面）は基本10両（一部15両）
        val jobanMediumNorth = setOf("土浦", "神立", "高浜", "石岡", "羽鳥", "岩間", "友部", "内原", "赤塚", "偕楽園", "水戸", "勝田")
        if (allStops.none { it in jobanMediumNorth } && allStops.none { it in jobanNorthOfKatsuta }) {
            return 15
        }
        return 10
    }

    // 1.5. JR相模線（茅ケ崎〜橋本：E131系500番台 4両ワンマン編成）
    val sagamiLineStations = setOf(
        "茅ケ崎", "茅ヶ崎", "北茅ケ崎", "北茅ヶ崎", "香川", "寒川", "宮山", "倉見",
        "門沢橋", "社家", "厚木", "海老名", "入谷", "相武台下", "下溝", "原当麻",
        "番田", "上溝", "南橋本", "橋本"
    )
    val isNonJrSagamiLeg = line.contains("相模原") || line.contains("京王") || line.contains("小田急") ||
        line.contains("相鉄") || line.contains("相模鉄道") ||
        trainLeg.operatorLabel.contains("京王") || trainLeg.operatorLabel.contains("小田急") || trainLeg.operatorLabel.contains("相鉄")
    if ((!isNonJrSagamiLeg && (line.contains("相模線") || line.contains("相模"))) ||
        (!isNonJrSagamiLeg && allStops.any { it in sagamiLineStations && it !in setOf("橋本", "海老名", "茅ケ崎", "茅ヶ崎", "厚木") })
    ) {
        return 4
    }

    // 2. 五日市線（拝島〜武蔵五日市）
    val itsukaichiStations = setOf("熊川", "東秋留", "秋川", "武蔵引田", "武蔵増戸", "武蔵五日市")
    if (line.contains("五日市") || allStops.any { it in itsukaichiStations }) {
        // 五日市線内は原則6両編成（東京直通分割便のみ4両だが、基本運用は6両）
        return 6
    }

    // 3. 青梅線（立川〜青梅〜奥多摩）
    val omeMountainStations = setOf(
        "宮ノ平", "日向和田", "石神前", "二俣尾", "軍畑", "沢井",
        "御嶽", "川井", "古里", "鳩ノ巣", "白丸", "奥多摩"
    )
    if (allStops.any { it in omeMountainStations }) {
        // 青梅〜奥多摩間に入る列車はすべて4両編成
        return 4
    }
    val chuoEastOfTachikawa = setOf(
        "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ケ谷", "阿佐ヶ谷",
        "荻窪", "西荻窪", "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立"
    )
    val omeLineStations = setOf(
        "西立川", "東中神", "中神", "昭島", "拝島", "牛浜", "福生", "羽村", "小作", "河辺", "東青梅", "青梅"
    )
    if (line.contains("青梅") || allStops.any { it in omeLineStations }) {
        // 国立・新宿・東京など立川より東へ直通する青梅線列車（青梅特快・通勤特快・中央線直通快速）は12両、
        // 立川〜青梅間の線内完結列車は10両編成
        val isChuoThrough = allStops.any { it in chuoEastOfTachikawa } ||
                type.contains("特快") ||
                head.contains("東京") || head.contains("新宿")
        return if (isChuoThrough) 12 else 10
    }

    // 4. 八高線・川越線
    val hachikoNorthStations = setOf("毛呂", "越生", "明覚", "小川町", "竹沢", "折原", "寄居", "用土", "松久", "児玉", "丹荘", "群馬藤岡", "北藤岡", "倉賀野", "高崎")
    if (line.contains("八高") || line.contains("川越") || allStops.any { it in setOf("北八王子", "小宮", "東福生", "箱根ケ崎", "箱根ヶ崎", "金子", "東飯能", "高麗川") }) {
        // 高麗川以北（非電化区間）は2両、八王子〜高麗川〜川越間は4両編成
        return if (allStops.any { it in hachikoNorthStations }) 2 else 4
    }

    // 5. 南武線・南武支線・鶴見線
    val nambuBranchStations = setOf("八丁畷", "川崎新町", "小田栄", "浜川崎")
    if (line.contains("南武支線") || (line.contains("南武") && allStops.any { it in nambuBranchStations })) {
        return 2
    }
    if (line.contains("南武")) return 6
    if (line.contains("鶴見")) return 3

    // 6. 横浜線・武蔵野線
    if (line.contains("横浜") || line.contains("武蔵野")) return 8

    // 7. 山手線
    if (line.contains("山手")) return 11

    // 7.5. JR東海 在来線（御殿場線 315系4両 / 身延線 313系2両 / 東海道本線 静岡地区3両・ラッシュ6両）および静岡・伊豆・箱根各私鉄
    if (line.contains("御殿場")) return 4
    if (line.contains("身延")) return 2
    if (line.contains("飯田線")) return 3
    if (line.contains("伊豆急")) return if (type.contains("特急")) 9 else 3
    if (line.contains("駿豆")) return if (type.contains("特急")) 5 else 3
    if (line.contains("大雄山")) return 3
    if (line.contains("静岡清水") || line.contains("静岡鉄道") || trainLeg.operatorLabel.contains("静岡鉄道")) return 2
    if (line.contains("岳南") || trainLeg.operatorLabel.contains("岳南")) return 1
    if (line.contains("大井川") || trainLeg.operatorLabel.contains("大井川")) return 2
    if (line.contains("天竜浜名湖") || trainLeg.operatorLabel.contains("天竜浜名湖")) return 1
    if (line.contains("遠州鉄道") || trainLeg.operatorLabel.contains("遠州鉄道")) return 2
    if (line.contains("富士急") || trainLeg.operatorLabel.contains("富士急")) return 3
    if (line.contains("箱根登山") || trainLeg.operatorLabel.contains("小田急箱根") || trainLeg.operatorLabel.contains("箱根登山")) {
        val mountainStops = setOf("塔ノ沢", "大平台", "宮ノ下", "小涌谷", "彫刻の森", "強羅")
        return if (allStops.any { it in mountainStops }) 3 else 4
    }
    val isJrCentralTokaido = trainLeg.operatorLabel.contains("JR東海") ||
        line.contains("JR東海") ||
        (line.contains("東海道") && allStops.any { st -> st != "熱海" && stationNumberExactMap["CA"]?.containsKey(st) == true })
    if (isJrCentralTokaido) {
        val depMin = trainLeg.depTime?.let { it.hour * 60 + it.minute }
        val isRushHour = depMin != null && (depMin in (7 * 60)..(9 * 60) || depMin in (17 * 60)..(19 * 60 + 30))
        return if (isRushHour) 6 else 3
    }

    // 8. JR東日本 東海道線・横須賀線・総武快速線・宇都宮線・高崎線・湘南新宿ライン・上野東京ライン
    if (line.contains("東海道") || line.contains("横須賀") || line.contains("総武快速") ||
        line.contains("宇都宮") || line.contains("高崎") || line.contains("湘南新宿") || line.contains("上野東京")
    ) {
        return 15
    }

    // 9. 京浜東北線・根岸線・埼京線・中央・総武各駅停車・常磐線
    if (line.contains("京浜東北") || line.contains("根岸") || line.contains("埼京") ||
        line.contains("総武") || line.contains("各駅停車") || line.contains("常磐")
    ) {
        return 10
    }

    // 10. 私鉄各線の実車準拠両数
    if (line.contains("競馬場線") || allStops.contains("府中競馬正門前")) return 2
    if (line.contains("動物園線") || (allStops.contains("多摩動物公園") && !line.contains("モノレール"))) return 4
    if (line.contains("井の頭")) return 5
    if (line.contains("世田谷") || line.contains("こどもの国") || line.contains("亀戸線") ||
        line.contains("小泉線") || line.contains("桐生線") ||
        (line.contains("大師線") && !line.contains("京急"))
    ) return 2
    if (line.contains("池上") || line.contains("東急多摩川") || line.contains("佐野線")) return 3
    if (line.contains("大井町")) return if (type.contains("急行")) 7 else 5
    if (line.contains("目黒線") || line.contains("東急新横浜")) return 8
    if (line.contains("東横") || line.contains("みなとみらい")) {
        return if (type.contains("各停") || type.contains("各駅") || type == "普通") 8 else 10
    }
    if (line.contains("田園都市")) return 10
    if (line.contains("京急") || trainLeg.operatorLabel.contains("京急")) {
        return when {
            line.contains("大師") -> 4
            type.contains("普通") || type.contains("各停") -> 6
            else -> 8
        }
    }
    if (line.contains("京成") || trainLeg.operatorLabel.contains("京成") || line.contains("北総")) {
        return when {
            line.contains("金町") -> 4
            line.contains("千葉線") || line.contains("千原線") -> 6
            !line.contains("北総") && (type.contains("普通") || type.contains("各停")) -> 6
            else -> 8
        }
    }
    if (line.contains("相鉄") || trainLeg.operatorLabel.contains("相鉄")) {
        return if (head.contains("目黒") || head.contains("浦和美園") || head.contains("西高島平")) 8 else 10
    }
    if (line.contains("野田") || line.contains("アーバンパーク")) return 6
    if (line.contains("越生") || line.contains("宇都宮") && line.contains("東武") || line.contains("鬼怒川")) return 4
    if (line.contains("多摩都市モノレール") || line.contains("モノレール")) return 4
    if (line.contains("西武多摩川") || line.contains("西武多摩湖") || line.contains("多摩湖") ||
        line.contains("狭山線") || line.contains("西武園") || line.contains("山口線") || line.contains("レオライナー")
    ) return 4
    if (line.contains("西武国分寺") || line.contains("国分寺線")) return 6
    if (line.contains("秩父")) {
        return when {
            type.contains("S-TRAIN") -> 10
            type.contains("特急") || type.contains("ラビュー") || type.contains("急行") -> 8
            else -> 4
        }
    }
    if (line.contains("西武") || trainLeg.operatorLabel.contains("西武")) {
        return if (type.contains("特急") || type.contains("ラビュー") || type.contains("各停") || type.contains("各駅") || type == "普通") 8 else 10
    }
    if (line.contains("東武") || trainLeg.operatorLabel.contains("東武") || line.contains("スカイツリー") || line.contains("伊勢崎") || line.contains("東上")) {
        return when {
            type.contains("リバティ") -> 3
            type.contains("特急") || type.contains("スペーシア") || type.contains("りょうもう") -> 6
            line.contains("東上") -> if (allStops.any { it in setOf("東武竹沢", "男衾", "鉢形", "玉淀", "寄居") }) 4 else 10
            type.contains("急行") || type.contains("準急") -> 10
            else -> 6
        }
    }
    if (line.contains("京王") || trainLeg.operatorLabel.contains("京王") || line.contains("高尾線") || line.contains("相模原線")) {
        return if ((type.contains("各停") || type.contains("各駅") || type == "普通") && !head.contains("本八幡")) 8 else 10
    }
    if (line.contains("小田急") || trainLeg.operatorLabel.contains("小田急") || line.contains("小田原線") || line.contains("江ノ島線") || line.contains("多摩線")) {
        return when {
            type.contains("急行") || type.contains("準急") -> 10
            line.contains("江ノ島") || line.contains("多摩線") -> 6
            else -> 8
        }
    }
    if (line.contains("銀座線") || line.contains("丸ノ内")) return 6
    if (line.contains("日比谷")) return 7
    if (line.contains("南北線")) return if (head.contains("海老名") || head.contains("湘南台") || head.contains("日吉")) 8 else 6
    if (line.contains("東西線") || line.contains("千代田") || line.contains("有楽町") || line.contains("半蔵門") || line.contains("副都心") || line.contains("都営新宿")) return 10
    if (line.contains("都営浅草") || line.contains("都営三田") || line.contains("大江戸")) return 8
    if (line.contains("荒川") || line.contains("都電") || line.contains("さくらトラム")) return 1
    if (line.contains("舎人")) return 5

    // 11. 中央本線・中央線快速（東京〜高尾〜大月〜甲府）
    val chuoWestOfTakao = setOf(
        "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢", "猿橋", "大月",
        "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢", "松本"
    )
    val chuoWestOfOtsuki = setOf(
        "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢", "松本"
    )
    if (line.contains("中央")) {
        // 大月以西（初狩〜甲府・松本）を通る普通列車はすべて211系6両編成
        if (allStops.any { it in chuoWestOfOtsuki }) {
            return 6
        }
        // 高尾〜大月間で、立川・新宿・東京方面と直通しない普通列車（高尾始発・大月始発）は211系6両編成
        if (allStops.any { it in chuoWestOfTakao }) {
            val isDirectE233 = allStops.any { it in chuoEastOfTachikawa || it in setOf("立川", "日野", "豊田", "八王子", "西八王子") } &&
                    (type.contains("快速") || type.contains("特快") || from in setOf("東京", "新宿", "立川", "八王子") || to in setOf("東京", "新宿", "立川", "八王子") || head in setOf("東京", "新宿"))
            return if (isDirectE233) 12 else 6
        }
        // 東京〜高尾間の中央線快速（E233系グリーン車連結編成）は12両
        return 12
    }

    // デフォルト（一般的な首都圏通勤電車）
    return 10
}