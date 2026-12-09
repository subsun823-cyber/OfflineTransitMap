package com.example.offlinetransitmap

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.sin

/**
 * 車体側面図（クハ先頭車）の実車準拠スペック
 */
data class TrainSideViewSpec(
    val seriesLabel: String,
    val carNumberLabel: String,
    val operatorBadge: String,
    val isE233Style: Boolean,
    val bodyTopColor: Color,
    val bodyMidColor: Color,
    val bodyBottomColor: Color,
    val cabFaceColor: Color,
    val mainBandColor: Color,
    val subBandColor: Color?,
    val roofStripeColor: Color,
    val frontBandFullWidth: Boolean,
    val doorBandContinuous: Boolean,
    val hasTopTwinHeadlights: Boolean,
    val hasSemiAutoDoorButtons: Boolean,
    val isWideBodyBevel: Boolean,
    val interiorSeatColor: Color,
    val accentLedColor: Color,
    val ledTypeText: String,
    val ledDestText: String
)

/**
 * 路線名・事業者・種別・行先から実車準拠のクハ先頭車（左斜め前3/4図）スペックを解決する。
 * 中央線系（中央線・中央快速・青梅線・五日市線）は JR東日本 E233系0番台 クハE233-0 を忠実に再現。
 */
fun resolveTrainSideViewSpec(
    lineName: String,
    operatorLabel: String,
    lineColor: Color,
    trainType: String = "",
    headsign: String = ""
): TrainSideViewSpec {
    val ln = lineName.trim()
    val op = operatorLabel.trim()
    val (typeJp, _, typeCol) = resolveTrainTypeDisplay(trainType, lineColor, ln, op)
    val cleanDest = headsign.removeSuffix("行").removeSuffix("行き").trim().ifBlank { "高尾" }

    val isChuoLtdExp = (ln.contains("中央") && (ln.contains("特急") || trainType.contains("特急"))) ||
        trainType.contains("あずさ") || trainType.contains("かいじ") || trainType.contains("富士回遊")
    val isChuo = ln.contains("中央") || ln.contains("青梅") || ln.contains("五日市")
    val isSaikyo = ln.contains("埼京") || ln.contains("川越")
    val isYokohama = ln.contains("横浜線")
    val isNambu = ln.contains("南武線")
    val isKeihin = ln.contains("京浜東北") || ln.contains("根岸")
    val isYamanote = ln.contains("山手")
    val isKeio = op.contains("京王") || ln.contains("京王") || ln.contains("高尾線") || ln.contains("相模原線") || ln.contains("競馬場線") || ln.contains("動物園線") || ln.contains("井の頭")
    val isTokyu = op.contains("東急") || ln.contains("東急") || ln.contains("東横") || ln.contains("田園都市")
    val isTobu = op.contains("東武") || ln.contains("東武") || ln.contains("東上") || ln.contains("スカイツリー")
    val isGotembaLtdExp = ln.contains("ふじさん") || trainType.contains("ふじさん") ||
        (ln.contains("御殿場") && (ln.contains("特急") || trainType.contains("特急")))
    val isGotemba315 = ln.contains("御殿場") && !isGotembaLtdExp
    val isMinobuLtdExp = ln.contains("ふじかわ") || trainType.contains("ふじかわ") ||
        (ln.contains("身延") && (ln.contains("特急") || trainType.contains("特急")))
    val isShizutetsu = op.contains("静岡鉄道") || ln.contains("静岡清水") || ln.contains("静岡鉄道")
    val isEntetsu = op.contains("遠州鉄道") || ln.contains("遠州鉄道")
    val isSunzu = ln.contains("駿豆")
    val isDaiyuzan = ln.contains("大雄山")
    val isIzukyu = ln.contains("伊豆急") || op.contains("伊豆急")
    val isFujikyu = ln.contains("富士急") || op.contains("富士急")
    val isHakone = ln.contains("箱根登山") || op.contains("小田急箱根") || op.contains("箱根登山")
    val isTenhama = ln.contains("天竜浜名湖") || op.contains("天竜浜名湖")
    val isGakunan = ln.contains("岳南") || op.contains("岳南")
    val isOigawa = ln.contains("大井川") || op.contains("大井川")
    val isJrCentral = op.contains("東海") || (ln.contains("東海道") && op.contains("東海")) || ln.contains("身延") || ln.contains("御殿場")

    return when {
        // JR東日本 E353系 特急あずさ・かいじ
        isChuoLtdExp -> TrainSideViewSpec(
            seriesLabel = "E353系",
            carNumberLabel = "クハE353-1",
            operatorBadge = "JR",
            isE233Style = false,
            bodyTopColor = Color(0xFFF6F8FB),
            bodyMidColor = Color(0xFFEDF1F6),
            bodyBottomColor = Color(0xFFD6DEE8),
            cabFaceColor = Color(0xFF1A202B),
            mainBandColor = Color(0xFF8E44AD),
            subBandColor = Color(0xFF1F2937),
            roofStripeColor = Color(0xFF8E44AD),
            frontBandFullWidth = false,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFF2563EB),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 中央線快速 E233系0番台（クハE233-0）
        isChuo -> TrainSideViewSpec(
            seriesLabel = "E233-0",
            carNumberLabel = "クハE233-1",
            operatorBadge = "JR",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = Color(0xFFE8640C), // 中央線オレンジバーミリオン
            subBandColor = null,
            roofStripeColor = Color(0xFFE8640C),
            frontBandFullWidth = false, // E233-0固有: 前面中央は白FRP、左右コーナーのみオレンジ回り込み
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = true,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFFD96B27),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 埼京線 E233系7000番台（クハE233-7000）
        isSaikyo -> TrainSideViewSpec(
            seriesLabel = "E233-7000",
            carNumberLabel = "クハE233-7001",
            operatorBadge = "JR",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = Color(0xFF007B4B),
            subBandColor = null,
            roofStripeColor = Color(0xFF007B4B),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFF15803D),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 横浜線 E233系6000番台
        isYokohama -> TrainSideViewSpec(
            seriesLabel = "E233-6000",
            carNumberLabel = "クハE233-6001",
            operatorBadge = "JR",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = Color(0xFF7FC342),
            subBandColor = Color(0xFF007A33),
            roofStripeColor = Color(0xFF7FC342),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFF16A34A),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 南武線 E233系8000番台
        isNambu -> TrainSideViewSpec(
            seriesLabel = "E233-8000",
            carNumberLabel = "クハE233-8001",
            operatorBadge = "JR",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = Color(0xFFFACC15),
            subBandColor = Color(0xFFEA580C),
            roofStripeColor = Color(0xFFFACC15),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFFCA8A04),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 京浜東北線 E233系1000番台
        isKeihin -> TrainSideViewSpec(
            seriesLabel = "E233-1000",
            carNumberLabel = "クハE233-1001",
            operatorBadge = "JR",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = Color(0xFF00A7E3),
            subBandColor = null,
            roofStripeColor = Color(0xFF00A7E3),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFF0284C7),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東日本 山手線 E235系0番台
        isYamanote -> TrainSideViewSpec(
            seriesLabel = "E235-0",
            carNumberLabel = "クハE235-1",
            operatorBadge = "JR",
            isE233Style = false,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFF1F2937),
            mainBandColor = Color(0xFF80C342),
            subBandColor = null,
            roofStripeColor = Color(0xFF80C342),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFF65A30D),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 京王電鉄 9000/8000系
        isKeio -> TrainSideViewSpec(
            seriesLabel = "KEIO 9000",
            carNumberLabel = "クハ9701",
            operatorBadge = "KO",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFFF8FAFC),
            mainBandColor = Color(0xFFDD0077),
            subBandColor = Color(0xFF00388B),
            roofStripeColor = Color(0xFFDD0077),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFFBE185D),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 東急電鉄 5050/2020系
        isTokyu -> TrainSideViewSpec(
            seriesLabel = "TOKYU 5050",
            carNumberLabel = "クハ5151",
            operatorBadge = "TK",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFFF8FAFC),
            mainBandColor = lineColor,
            subBandColor = Color(0xFF1E293B),
            roofStripeColor = lineColor,
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFFB91C1C),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 東武鉄道 50070/60000/70000系
        isTobu -> TrainSideViewSpec(
            seriesLabel = "TOBU 70000",
            carNumberLabel = "クハ71701",
            operatorBadge = "TB",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFFF1F5F9),
            mainBandColor = lineColor,
            subBandColor = Color(0xFF1E293B),
            roofStripeColor = lineColor,
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF1D4ED8),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 御殿場線 特急ふじさん（小田急60000形 MSE 6両編成）
        isGotembaLtdExp -> TrainSideViewSpec(
            seriesLabel = "60000形 MSE",
            carNumberLabel = "クハ60551",
            operatorBadge = "OH",
            isE233Style = false,
            bodyTopColor = Color(0xFF4A90C8),
            bodyMidColor = Color(0xFF2B6CB0),
            bodyBottomColor = Color(0xFF1E4E8C),
            cabFaceColor = Color(0xFF2B6CB0),
            mainBandColor = Color(0xFFEA580C),
            subBandColor = Color(0xFFF8FAFC),
            roofStripeColor = Color(0xFFEA580C),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = Color(0xFFEA580C),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東海 御殿場線 315系（4両編成）
        isGotemba315 -> TrainSideViewSpec(
            seriesLabel = "315系",
            carNumberLabel = "クハ315-3001",
            operatorBadge = "JR",
            isE233Style = false,
            bodyTopColor = Color(0xFFE6EBF2),
            bodyMidColor = Color(0xFFD0D9E4),
            bodyBottomColor = Color(0xFFB0BCCB),
            cabFaceColor = Color(0xFF1E2430),
            mainBandColor = Color(0xFFF5761A),
            subBandColor = Color(0xFFFFFFFF),
            roofStripeColor = Color(0xFFF5761A),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = true,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF1D4ED8),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東海 373系（身延線 特急ふじかわ）
        isMinobuLtdExp -> TrainSideViewSpec(
            seriesLabel = "373系",
            carNumberLabel = "クハ372-1",
            operatorBadge = "JR",
            isE233Style = false,
            bodyTopColor = Color(0xFFF1F5F9),
            bodyMidColor = Color(0xFFDCE4EE),
            bodyBottomColor = Color(0xFFB8C4D4),
            cabFaceColor = Color(0xFFF8FAFC),
            mainBandColor = Color(0xFFF5761A),
            subBandColor = Color(0xFF64748B),
            roofStripeColor = Color(0xFFF5761A),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF991B1B),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 静岡鉄道 A3000形
        isShizutetsu -> TrainSideViewSpec(
            seriesLabel = "A3000形",
            carNumberLabel = "クモハA3001",
            operatorBadge = "S",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFF2563EB),
            mainBandColor = Color(0xFF2563EB),
            subBandColor = Color(0xFFF8FAFC),
            roofStripeColor = Color(0xFF2563EB),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF1D4ED8),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 遠州鉄道 2000形（赤電）
        isEntetsu -> TrainSideViewSpec(
            seriesLabel = "2000形",
            carNumberLabel = "モハ2001",
            operatorBadge = "ET",
            isE233Style = false,
            bodyTopColor = Color(0xFFEF4444),
            bodyMidColor = Color(0xFFDC2626),
            bodyBottomColor = Color(0xFFB91C1C),
            cabFaceColor = Color(0xFFDC2626),
            mainBandColor = Color(0xFFFFFFFF),
            subBandColor = Color(0xFF991B1B),
            roofStripeColor = Color(0xFFDC2626),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF991B1B),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 伊豆箱根鉄道 駿豆線3000系 / 大雄山線5000系
        isSunzu || isDaiyuzan -> TrainSideViewSpec(
            seriesLabel = if (isSunzu) "3000系" else "5000系",
            carNumberLabel = if (isSunzu) "クハ3501" else "クハ5501",
            operatorBadge = if (isSunzu) "IS" else "ID",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFF1D4ED8),
            mainBandColor = Color(0xFF1D4ED8),
            subBandColor = Color(0xFFFFFFFF),
            roofStripeColor = Color(0xFF1D4ED8),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF1E40AF),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 伊豆急行 8000系
        isIzukyu -> TrainSideViewSpec(
            seriesLabel = "8000系",
            carNumberLabel = "クハ8001",
            operatorBadge = "IZ",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFF0284C7),
            mainBandColor = Color(0xFF0284C7),
            subBandColor = Color(0xFF38BDF8),
            roofStripeColor = Color(0xFF0284C7),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF0369A1),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 富士急行 6000系
        isFujikyu -> TrainSideViewSpec(
            seriesLabel = "6000系",
            carNumberLabel = "クモハ6001",
            operatorBadge = "FJ",
            isE233Style = false,
            bodyTopColor = Color(0xFFE5EAF0),
            bodyMidColor = Color(0xFFCFD8E2),
            bodyBottomColor = Color(0xFFAEB8C5),
            cabFaceColor = Color(0xFF0284C7),
            mainBandColor = Color(0xFF0284C7),
            subBandColor = Color(0xFFFACC15),
            roofStripeColor = Color(0xFF0284C7),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = true,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF0369A1),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 箱根登山電車 3000形アレグラ
        isHakone -> TrainSideViewSpec(
            seriesLabel = "3000形 アレグラ",
            carNumberLabel = "モハ3001",
            operatorBadge = "OH",
            isE233Style = false,
            bodyTopColor = Color(0xFFE11D48),
            bodyMidColor = Color(0xFFBE123C),
            bodyBottomColor = Color(0xFF9F1239),
            cabFaceColor = Color(0xFFBE123C),
            mainBandColor = Color(0xFFD4AF37),
            subBandColor = Color(0xFFFFFFFF),
            roofStripeColor = Color(0xFFE11D48),
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = false,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFF9F1239),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 天竜浜名湖鉄道 TH2100形 / 岳南電車 7000形 / 大井川鐵道 16000系
        isTenhama || isGakunan || isOigawa -> TrainSideViewSpec(
            seriesLabel = when {
                isTenhama -> "TH2100形"
                isGakunan -> "7000形"
                else -> "16000系"
            },
            carNumberLabel = when {
                isTenhama -> "TH2101"
                isGakunan -> "モハ7001"
                else -> "モハ16001"
            },
            operatorBadge = when {
                isTenhama -> "TH"
                isGakunan -> "GD"
                else -> "OR"
            },
            isE233Style = false,
            bodyTopColor = Color(0xFFF1F5F9),
            bodyMidColor = Color(0xFFE2E8F0),
            bodyBottomColor = Color(0xFFCBD5E1),
            cabFaceColor = lineColor,
            mainBandColor = lineColor,
            subBandColor = Color(0xFFF59E0B),
            roofStripeColor = lineColor,
            frontBandFullWidth = true,
            doorBandContinuous = false,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = false,
            interiorSeatColor = lineColor,
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // JR東海 313系
        isJrCentral -> TrainSideViewSpec(
            seriesLabel = "313系",
            carNumberLabel = "クハ312-1",
            operatorBadge = "JR",
            isE233Style = false,
            bodyTopColor = Color(0xFFE2E7EE),
            bodyMidColor = Color(0xFFCBD4DF),
            bodyBottomColor = Color(0xFFAAB5C3),
            cabFaceColor = Color(0xFFF8FAFC),
            mainBandColor = Color(0xFFF27B1A),
            subBandColor = Color(0xFFFFFFFF),
            roofStripeColor = Color(0xFFF27B1A),
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = true,
            isWideBodyBevel = false,
            interiorSeatColor = Color(0xFFB91C1C),
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
        // 汎用ステンレス通勤電車
        else -> TrainSideViewSpec(
            seriesLabel = lineName.take(8).ifBlank { "COMMUTER" },
            carNumberLabel = "クハ1",
            operatorBadge = if (op.contains("JR")) "JR" else "",
            isE233Style = true,
            bodyTopColor = Color(0xFFDCE2EA),
            bodyMidColor = Color(0xFFC5CDD8),
            bodyBottomColor = Color(0xFF9EA8B6),
            cabFaceColor = Color(0xFFF5F7FA),
            mainBandColor = lineColor,
            subBandColor = null,
            roofStripeColor = lineColor,
            frontBandFullWidth = true,
            doorBandContinuous = true,
            hasTopTwinHeadlights = true,
            hasSemiAutoDoorButtons = false,
            isWideBodyBevel = true,
            interiorSeatColor = lineColor,
            accentLedColor = typeCol,
            ledTypeText = typeJp,
            ledDestText = cleanDest
        )
    }
}

private val IntroEaseOut = CubicBezierEasing(0.16f, 1.0f, 0.30f, 1.0f)
private val IntroEaseInOut = CubicBezierEasing(0.42f, 0.0f, 0.22f, 1.0f)

private fun lerpF(start: Float, end: Float, fraction: Float): Float =
    start + (end - start) * fraction.coerceIn(0f, 1f)

/**
 * ナビ開始時に上部LCDカード枠内だけで完結する実車準拠導入アニメーション：
 *   1. VRM5 クハE233-50/0番台 左斜め3/4モデル準拠の高精細リアルレンダリングで線路へ滑らかに停車
 *   2. 視点が第1ドアへ回り込みながらズームイン → 両開きステンレス扉が開扉して車内へ進入
 *   3. 鴨居（ドア上）の2画面LCDモニター右画面へ一気に寄って本物のLCDへシームレス着地
 */
@Composable
fun TrainLcdIntroOverlay(
    spec: TrainSideViewSpec,
    replayNonce: Int,
    onProgressChanged: (Float) -> Unit,
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val animProgress = remember { Animatable(0f) }
    val microTextPaint = remember {
        Paint().apply {
            isAntiAlias = true
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
    }

    LaunchedEffect(replayNonce, spec.seriesLabel) {
        animProgress.snapTo(0f)
        onProgressChanged(0f)
        animProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 2700, easing = LinearEasing)
        ) {
            onProgressChanged(value)
        }
        onFinished()
    }

    val p = animProgress.value
    val overlayAlpha = if (p < 0.82f) 1f else lerpF(1f, 0f, (p - 0.82f) / 0.18f)

    Box(
        modifier = modifier
            .fillMaxSize()
            .clipToBounds()
            .graphicsLayer { alpha = overlayAlpha }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {
                    onProgressChanged(1f)
                    onFinished()
                }
            )
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height

            val arriveT = IntroEaseOut.transform((p / 0.30f).coerceIn(0f, 1f))
            val doorZoomT = IntroEaseInOut.transform(((p - 0.32f) / 0.34f).coerceIn(0f, 1f))
            val doorOpenT = FastOutSlowInEasing.transform(((p - 0.38f) / 0.26f).coerceIn(0f, 1f))
            val interiorT = IntroEaseInOut.transform(((p - 0.54f) / 0.24f).coerceIn(0f, 1f))
            val lcdZoomT = IntroEaseInOut.transform(((p - 0.72f) / 0.26f).coerceIn(0f, 1f))

            // 1. リアル軌道（道床バラスト・PC枕木＆締結金具・2本鋼鉄レール）＋清潔感ある駅空間背景
            if (interiorT < 0.98f) {
                drawRealisticTrackBackdrop(w, h, arriveT, doorZoomT)
            }

            // 2. VRM5実車比率＆ハイディテール クハE233-0 左斜め3/4モデル → 第1ドアへズーム＆開扉
            if (interiorT < 0.99f) {
                drawHighDetailKuhaTrain(
                    w = w,
                    h = h,
                    spec = spec,
                    microTextPaint = microTextPaint,
                    arriveT = arriveT,
                    doorZoomT = doorZoomT,
                    doorOpenT = doorOpenT,
                    interiorT = interiorT
                )
            }

            // 3. 車内（E233-0鴨居2画面トレインビジョン）→ 右画面セサミクロLCDへズーム着地
            if (interiorT > 0.05f) {
                drawCabinToLcdZoom(
                    w = w,
                    h = h,
                    spec = spec,
                    interiorT = interiorT,
                    lcdZoomT = lcdZoomT,
                    p = p
                )
            }
        }

        // 左上：車種・車両番号プレート（Stage 1〜2前半のみ控えめに表示）
        val badgeAlpha = when {
            p < 0.08f -> p / 0.08f
            p < 0.44f -> 1f
            p < 0.58f -> 1f - (p - 0.44f) / 0.14f
            else -> 0f
        }
        if (badgeAlpha > 0.02f) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(start = 8.dp, top = 7.dp)
                    .graphicsLayer { alpha = badgeAlpha }
                    .background(Color(0xD80F172A), RoundedCornerShape(6.dp))
                    .padding(horizontal = 7.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(spec.mainBandColor, CircleShape)
                )
                Text(
                    text = "${spec.seriesLabel} · ${spec.carNumberLabel}",
                    color = Color.White,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // 右下：タップで即スキップ案内
        if (p < 0.80f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 8.dp, bottom = 7.dp)
                    .background(Color(0x990F172A), RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = "タップでスキップ",
                    color = Color.White.copy(alpha = 0.88f),
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }
        }
    }
}

private fun DrawScope.drawRealisticTrackBackdrop(
    w: Float,
    h: Float,
    arriveT: Float,
    doorZoomT: Float
) {
    val envAlpha = (1f - doorZoomT * 1.15f).coerceIn(0f, 1f)

    // 明るく上品な昼の駅ホーム・空グラデーション（VRM5のクリーンな白〜淡青スタジオ空間）
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to Color(0xFFD5E1F0),
            0.44f to Color(0xFFF2F5FA),
            0.76f to Color(0xFFE3E9F1),
            1.0f to Color(0xFFCFD8E3)
        ),
        size = Size(w, h)
    )

    if (envAlpha > 0.02f) {
        // 遠景の架線柱・架線（トロリー線＋吊架線＋ハンガー）
        drawLine(
            color = Color(0xFF64748B).copy(alpha = 0.30f * envAlpha),
            start = Offset(0f, h * 0.13f),
            end = Offset(w, h * 0.21f),
            strokeWidth = 0.9.dp.toPx()
        )
        drawLine(
            color = Color(0xFF475569).copy(alpha = 0.22f * envAlpha),
            start = Offset(0f, h * 0.17f),
            end = Offset(w, h * 0.235f),
            strokeWidth = 0.7.dp.toPx()
        )

        // VRM5準拠：左下から右奥へ伸びる軌道（バラスト道床＋枕木＆締結装置＋鋼鉄レール2本）
        val railL_Y = h * 0.855f
        val railR_Y = h * 0.615f
        val gaugeDy = 11.dp.toPx()

        // 砕石バラスト道床（淡い帯状影）
        val ballastPath = Path().apply {
            moveTo(0f, railL_Y - gaugeDy * 0.75f)
            lineTo(w, railR_Y - gaugeDy * 0.45f)
            lineTo(w, railR_Y + gaugeDy * 0.85f)
            lineTo(0f, railL_Y + gaugeDy * 1.35f)
            close()
        }
        drawPath(
            path = ballastPath,
            brush = Brush.verticalGradient(
                listOf(Color(0xFFB5BDC8).copy(alpha = 0.42f * envAlpha), Color(0xFF949EAA).copy(alpha = 0.30f * envAlpha)),
                startY = railR_Y - gaugeDy,
                endY = railL_Y + gaugeDy * 1.4f
            )
        )

        // 枕木（木製茶色＋締結金具ハイライト・遠近縮小）
        val sleeperCount = 26
        for (i in 0..sleeperCount) {
            val t = i.toFloat() / sleeperCount.toFloat()
            val sx = lerpF(w * 0.02f, w * 1.02f, t)
            val sy = lerpF(railL_Y, railR_Y, t)
            val sw = lerpF(4.4.dp.toPx(), 2.0.dp.toPx(), t)
            val sg = lerpF(gaugeDy * 1.38f, gaugeDy * 0.70f, t)
            drawLine(
                color = Color(0xFF6B4C3E).copy(alpha = 0.84f * envAlpha),
                start = Offset(sx - sg * 0.56f, sy - sg * 0.28f),
                end = Offset(sx + sg * 0.68f, sy + sg * 0.52f),
                strokeWidth = sw,
                cap = StrokeCap.Butt
            )
            // 枕木上面の淡いエッジ
            drawLine(
                color = Color(0xFF8C6B5B).copy(alpha = 0.45f * envAlpha),
                start = Offset(sx - sg * 0.52f, sy - sg * 0.28f - sw * 0.3f),
                end = Offset(sx + sg * 0.64f, sy + sg * 0.52f - sw * 0.3f),
                strokeWidth = (sw * 0.28f).coerceAtLeast(0.6f)
            )
        }

        // 車両直下の接地ドロップシャドウ（線路へ重みをもって接地させる！）
        val arrivalShift = 1f - arriveT
        val shStartX = w * 0.08f + arrivalShift * w * 0.62f
        val shStartY = h * 0.835f - arrivalShift * h * 0.16f
        val shEndX = w * 1.02f + arrivalShift * w * 0.62f
        val shEndY = h * 0.61f - arrivalShift * h * 0.16f
        val contactShadow = Path().apply {
            moveTo(shStartX, shStartY - 3.dp.toPx())
            lineTo(shEndX, shEndY - 2.dp.toPx())
            lineTo(shEndX, shEndY + 7.dp.toPx())
            lineTo(shStartX + 12.dp.toPx(), shStartY + 12.dp.toPx())
            close()
        }
        drawPath(contactShadow, color = Color(0xFF0F172A).copy(alpha = 0.26f * envAlpha))

        // 奥側レール（鋼鉄側面＋上面反射）
        drawLine(
            color = Color(0xFF3E4856).copy(alpha = 0.90f * envAlpha),
            start = Offset(w * 0.01f, railL_Y - gaugeDy * 0.20f),
            end = Offset(w * 1.02f, railR_Y - gaugeDy * 0.14f),
            strokeWidth = 2.0.dp.toPx()
        )
        drawLine(
            color = Color(0xFFE2E8F0).copy(alpha = 0.58f * envAlpha),
            start = Offset(w * 0.01f, railL_Y - gaugeDy * 0.24f),
            end = Offset(w * 1.02f, railR_Y - gaugeDy * 0.17f),
            strokeWidth = 0.7.dp.toPx()
        )
        // 手前側レール（鋼鉄側面＋明るい踏面ハイライト）
        drawLine(
            color = Color(0xFF2B3440).copy(alpha = 0.94f * envAlpha),
            start = Offset(w * 0.05f, railL_Y + gaugeDy * 0.44f),
            end = Offset(w * 1.02f, railR_Y + gaugeDy * 0.23f),
            strokeWidth = 2.5.dp.toPx()
        )
        drawLine(
            color = Color(0xFFF1F5F9).copy(alpha = 0.80f * envAlpha),
            start = Offset(w * 0.05f, railL_Y + gaugeDy * 0.37f),
            end = Offset(w * 1.02f, railR_Y + gaugeDy * 0.19f),
            strokeWidth = 0.9.dp.toPx()
        )
    }
}

/**
 * VRM5実車モデル（クハE233-50/0番台）の正確な縦横比を維持したまま、細部を実車準拠で徹底的に描き込んだ
 * 左斜め3/4クハ先頭車レンダラー：
 * - FRP丸角前面：ツインHID前照灯＋赤尾灯、実テキスト入り前面LED（運番・種別・行先）、
 *   運転室内仕切り＆グラスコックピット計器盤＆TIMS微光、ダブルワイパー、JR＆社名白ライン、
 *   左右コーナー巻き込み帯、ステップ凹み、柴田式密着連結器＋2段電気連結器＋ジャンパ栓＆ブレーキホース＋
 *   2本スリット入り強化型スカート＆排障器
 * - 屋根：歩み板・雨どい・FRP端カバー＆5連ルーバー＆上面ファン影付きAU726B冷房・台座付き無線アンテナ・信号炎管
 * - 側面：2トーンSUS301Lステンレス質感・屋根肩帯・立体曲面シェーディング腰帯・拡幅裾絞り・
 *   運転台窓＆乗務員扉＆手すり＆足掛けステップ＆JR緑マーク＆車番・車側灯（赤）・
 *   半自動ドア開閉ボタン（開緑/閉橙）・6:4非対称窓（荷棚・つり革・シート・ステッカー・2重反射）・
 *   側面フルカラーLED・詳細床下機器＆配管・TR255ボルスタレス台車（空気ばね・ダンパ・軸箱・軸ばね・フランジ車輪）
 */
private fun DrawScope.drawHighDetailKuhaTrain(
    w: Float,
    h: Float,
    spec: TrainSideViewSpec,
    microTextPaint: Paint,
    arriveT: Float,
    doorZoomT: Float,
    doorOpenT: Float,
    interiorT: Float
) {
    val lineDark = Color(0xFF18202A)
    val lineMid = Color(0xFF435061)

    val arrivalShift = 1f - arriveT
    val arrivalDx = arrivalShift * w * 0.62f
    val arrivalDy = -arrivalShift * h * 0.16f

    val scale = lerpF(1.0f, 3.45f, doorZoomT)
    val tilt = lerpF(1.0f, 0.0f, doorZoomT)

    // 実車VRM5比率（ユーザー承認済みの黄金比を厳守）
    val frontW = minOf(w * 0.275f, h * 0.36f)
    val baseBodyH = frontW * 0.86f
    val sideW = w * 0.72f

    val cornerX = w * 0.335f + arrivalDx
    val cornerTopY = h * 0.375f + arrivalDy
    val cornerBotY = cornerTopY + baseBodyH

    val focusLocalX = cornerX + sideW * 0.315f
    val focusLocalY = cornerTopY + baseBodyH * 0.50f
    val targetCenterX = w * 0.50f
    val targetCenterY = h * 0.53f

    fun sidePt(u: Float, v: Float): Offset {
        val localX = cornerX + u * sideW
        val topRise = -tilt * u * baseBodyH * 0.14f
        val botRise = -tilt * u * baseBodyH * 0.50f
        val localTop = cornerTopY + topRise
        val localBot = cornerBotY + botRise
        val localY = localTop + v * (localBot - localTop)

        val sx = lerpF(localX, targetCenterX + (localX - focusLocalX) * scale, doorZoomT)
        val sy = lerpF(localY, targetCenterY + (localY - focusLocalY) * scale, doorZoomT)
        return Offset(sx, sy)
    }

    fun frontPt(fu: Float, v: Float): Offset {
        val effFrontW = frontW * (0.38f + 0.62f * tilt)
        // E233-0 先頭車の3D曲面造形：
        // 1. 水平方向の弓なり曲面（中央 fu=0.5 が前方へわずかに張り出す立体ドーム）
        val bow = sin(fu.coerceIn(0f, 1f) * PI).toFloat()
        val bowDx = -bow * effFrontW * 0.048f * tilt
        val bowDy = bow * baseBodyH * 0.040f * tilt
        // 2. 垂直方向の緩やかな後傾スラント（上部ほど後方へ寝る＋額の上端丸み）
        val slantX = (1f - v).coerceIn(0f, 1.25f) * effFrontW * 0.068f * (1f - fu)
        // 3. 2950mm 拡幅車体の前面裾絞り（v > 0.80 で下部コーナーがわずかに内側へ絞られる）
        val chinFrac = ((v - 0.80f) / 0.20f).coerceIn(0f, 1.5f)
        val chinInsetX = when {
            fu < 0.25f -> chinFrac * effFrontW * 0.045f * (1f - fu / 0.25f)
            fu > 0.75f -> -chinFrac * effFrontW * 0.025f * ((fu - 0.75f) / 0.25f)
            else -> 0f
        }
        val leftTopDrop = (1f - fu) * baseBodyH * 0.022f * tilt
        val leftBotRise = -(1f - fu) * baseBodyH * 0.062f * tilt
        val localX = cornerX - (1f - fu) * effFrontW + slantX + bowDx + chinInsetX
        val localTop = cornerTopY + leftTopDrop
        val localBot = cornerBotY + leftBotRise
        val localY = localTop + v * (localBot - localTop) + bowDy

        val sx = lerpF(localX, targetCenterX + (localX - focusLocalX) * scale, doorZoomT)
        val sy = lerpF(localY, targetCenterY + (localY - focusLocalY) * scale, doorZoomT)
        return Offset(sx, sy)
    }

    fun quadPath(p0: Offset, p1: Offset, p2: Offset, p3: Offset): Path = Path().apply {
        moveTo(p0.x, p0.y); lineTo(p1.x, p1.y); lineTo(p2.x, p2.y); lineTo(p3.x, p3.y); close()
    }

    /**
     * 弓なりに湾曲するE233-0の3D前面曲面に完全追従する帯パスを生成する。
     * 直線クワッドではなく多分割サンプリングすることで、全パーツが実車同様の3D曲面上に乗る！
     */
    fun curvedFrontBand(
        fu0: Float,
        fu1: Float,
        v0: Float,
        v1: Float,
        steps: Int = 8,
        topPinch: Float = 0f,
        botPinch: Float = 0f
    ): Path = Path().apply {
        val tFu0 = fu0 + topPinch
        val tFu1 = fu1 - topPinch
        val bFu0 = fu0 + botPinch
        val bFu1 = fu1 - botPinch
        for (i in 0..steps) {
            val f = i.toFloat() / steps.toFloat()
            val pt = frontPt(lerpF(tFu0, tFu1, f), v0)
            if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
        }
        for (i in steps downTo 0) {
            val f = i.toFloat() / steps.toFloat()
            val pt = frontPt(lerpF(bFu0, bFu1, f), v1)
            lineTo(pt.x, pt.y)
        }
        close()
    }

    fun curvedFrontLine(fu0: Float, fu1: Float, v: Float, steps: Int = 8): Path = Path().apply {
        for (i in 0..steps) {
            val f = i.toFloat() / steps.toFloat()
            val pt = frontPt(lerpF(fu0, fu1, f), v)
            if (i == 0) moveTo(pt.x, pt.y) else lineTo(pt.x, pt.y)
        }
    }

    // =========================================================================
    // 1. 屋根曲面・歩み板・AU726B冷房（FRP前後カバー＋5連スリット＋ファン影）・各種アンテナ
    // =========================================================================
    if (doorZoomT < 0.85f) {
        val roofPath = Path().apply {
            val fL = frontPt(0.03f, 0.02f)
            val fTopL = frontPt(0.14f, -0.145f)
            val fTopMid = frontPt(0.54f, -0.165f)
            val fTopR = frontPt(0.95f, -0.155f)
            val sTopR = sidePt(1.0f, -0.165f)
            val sR = sidePt(1.0f, 0.01f)
            val cMid = sidePt(0.0f, 0.01f)
            moveTo(fL.x, fL.y)
            quadraticTo(frontPt(0.04f, -0.125f).x, frontPt(0.04f, -0.125f).y, fTopL.x, fTopL.y)
            quadraticTo(fTopMid.x, fTopMid.y, fTopR.x, fTopR.y)
            lineTo(sTopR.x, sTopR.y)
            lineTo(sR.x, sR.y)
            lineTo(cMid.x, cMid.y)
            close()
        }
        drawPath(
            path = roofPath,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF8C97A6),
                0.42f to Color(0xFFBDC6D2),
                0.78f to Color(0xFFDDE3EC),
                1.0f to Color(0xFFB4BECA),
                startY = frontPt(0.5f, -0.155f).y,
                endY = sidePt(0f, 0.01f).y
            )
        )
        // 屋根上の防滑歩み板（中央〜側肩の濃いグレー帯）
        val walkway = quadPath(sidePt(0.06f, -0.105f), sidePt(0.99f, -0.115f), sidePt(0.99f, -0.065f), sidePt(0.06f, -0.055f))
        drawPath(walkway, color = Color(0xFF7B8796).copy(alpha = 0.35f))
        drawPath(roofPath, color = lineMid.copy(alpha = 0.72f), style = Stroke(0.9.dp.toPx()))

        // AU726B冷房キセ（屋根上への落ち影＋ステンレス本体＋FRP傾斜カバー＋5連ルーバー＋上面ファン枠）
        val acShadow = quadPath(sidePt(0.32f, -0.105f), sidePt(0.79f, -0.115f), sidePt(0.79f, -0.085f), sidePt(0.32f, -0.075f))
        drawPath(acShadow, color = Color(0xFF1E293B).copy(alpha = 0.25f))

        // クーラー前後FRP端カバー（わずかに白っぽいマット仕上げ）
        val acFrontCap = quadPath(sidePt(0.31f, -0.225f), sidePt(0.37f, -0.245f), sidePt(0.37f, -0.105f), sidePt(0.295f, -0.105f))
        drawPath(acFrontCap, color = Color(0xFFDCE2EA))
        drawPath(acFrontCap, color = lineMid, style = Stroke(0.7.dp.toPx()))

        val acMain = quadPath(sidePt(0.365f, -0.250f), sidePt(0.745f, -0.255f), sidePt(0.765f, -0.110f), sidePt(0.365f, -0.105f))
        drawPath(
            path = acMain,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFFEDF2F7),
                0.35f to Color(0xFFC8D1DC),
                0.80f to Color(0xFF9EA9B8),
                1.0f to Color(0xFF7D8897),
                startY = sidePt(0.365f, -0.250f).y,
                endY = sidePt(0.365f, -0.105f).y
            )
        )
        // クーラー上面のツインファン排気グリル影
        drawLine(Color(0xFF475569).copy(alpha = 0.65f), sidePt(0.42f, -0.238f), sidePt(0.53f, -0.240f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(Color(0xFF475569).copy(alpha = 0.65f), sidePt(0.58f, -0.241f), sidePt(0.69f, -0.243f), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        // 側面の5連通風ルーバーグリル（細桟入り）
        for (li in 0..4) {
            val lu1 = 0.395f + li * 0.068f
            val lu2 = lu1 + 0.050f
            val slit = quadPath(sidePt(lu1, -0.195f), sidePt(lu2, -0.195f), sidePt(lu2, -0.130f), sidePt(lu1, -0.130f))
            drawPath(slit, color = Color(0xFF333F4F))
            drawLine(Color(0xFF64748B), sidePt(lu1, -0.162f), sidePt(lu2, -0.162f), strokeWidth = 0.6.dp.toPx())
        }
        drawPath(acMain, color = lineDark.copy(alpha = 0.78f), style = Stroke(0.85.dp.toPx()))

        // 運転台屋根上機器（VRM5準拠：台座付き列車無線アンテナ2基＋信号炎管＋WiMAXアンテナ）
        fun drawRoofAntenna(base: Offset, heightPx: Float, tiltPx: Float) {
            // 円筒台座
            drawRoundRect(
                color = Color(0xFFCBD5E1),
                topLeft = Offset(base.x - 2.dp.toPx(), base.y - 2.dp.toPx()),
                size = Size(4.dp.toPx(), 2.5.dp.toPx()),
                cornerRadius = CornerRadius(1.dp.toPx())
            )
            // アンテナ本体（逆L字棒）
            val top = Offset(base.x + tiltPx, base.y - heightPx)
            drawLine(lineDark, base, top, strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
            drawLine(lineDark, top, Offset(top.x + 3.dp.toPx(), top.y + 0.6.dp.toPx()), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
        }
        drawRoofAntenna(frontPt(0.36f, -0.135f), 6.5.dp.toPx(), 0.5.dp.toPx())
        drawRoofAntenna(frontPt(0.76f, -0.140f), 7.5.dp.toPx(), 0.8.dp.toPx())
        // 信号炎管（細い白銀円筒）
        val flareP = sidePt(0.11f, -0.125f)
        drawLine(Color(0xFFCBD5E1), flareP, Offset(flareP.x, flareP.y - 5.5.dp.toPx()), strokeWidth = 1.6.dp.toPx(), cap = StrokeCap.Round)
        drawLine(lineDark, flareP, Offset(flareP.x, flareP.y - 5.5.dp.toPx()), strokeWidth = 0.6.dp.toPx())
        // WiMAX / デジタル無線アンテナ（運転室後方）
        drawRoofAntenna(sidePt(0.19f, -0.135f), 6.2.dp.toPx(), 1.0.dp.toPx())
    }

    // =========================================================================
    // 2. 精密な床下機器群（配管・ルーバー付き）＆TR255ボルスタレス台車＆強化型スカート
    // =========================================================================
    if (doorZoomT < 0.85f) {
        // 台枠シャシー（奥行き影）
        val chassis = quadPath(sidePt(0f, 0.98f), sidePt(1f, 0.98f), sidePt(1f, 1.11f), sidePt(0f, 1.11f))
        drawPath(chassis, color = Color(0xFF1A212B))

        // 床下空気配管（台枠下に走る2本の金属パイプ）
        drawLine(Color(0xFF5A6778), sidePt(0.05f, 1.035f), sidePt(0.98f, 1.035f), strokeWidth = 1.1.dp.toPx())
        drawLine(Color(0xFF3E4A5B), sidePt(0.05f, 1.065f), sidePt(0.98f, 1.065f), strokeWidth = 0.9.dp.toPx())

        // 床下機器キャビネット（ATS-P・蓄電池・ブレーキ制御装置・元空気溜めタンク）
        val equipSpecs = listOf(
            Triple(0.34f, 0.45f, 1.24f),
            Triple(0.465f, 0.585f, 1.28f),
            Triple(0.600f, 0.685f, 1.23f),
            Triple(0.700f, 0.765f, 1.25f)
        )
        for ((idx, item) in equipSpecs.withIndex()) {
            val (eu1, eu2, eBot) = item
            val eBox = quadPath(sidePt(eu1, 1.015f), sidePt(eu2, 1.015f), sidePt(eu2, eBot), sidePt(eu1, eBot))
            drawPath(
                path = eBox,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF424E5E), Color(0xFF28313E), Color(0xFF1D242E)),
                    startY = sidePt(eu1, 1.015f).y,
                    endY = sidePt(eu1, eBot).y
                )
            )
            drawPath(eBox, color = lineDark, style = Stroke(0.85.dp.toPx()))
            // 機器箱の点検扉ライン＆冷却スリット
            val midU = (eu1 + eu2) * 0.5f
            drawLine(Color(0xFF141922), sidePt(midU, 1.03f), sidePt(midU, eBot - 0.02f), strokeWidth = 0.8.dp.toPx())
            drawLine(Color(0xFF64748B), sidePt(eu1 + 0.01f, 1.07f), sidePt(eu2 - 0.01f, 1.07f), strokeWidth = 0.7.dp.toPx())
            if (idx == 1) {
                // 冷却用横ルーバー3本
                for (ry in listOf(1.13f, 1.17f, 1.21f)) {
                    drawLine(Color(0xFF141922), sidePt(eu1 + 0.015f, ry), sidePt(eu2 - 0.015f, ry), strokeWidth = 0.8.dp.toPx())
                }
            }
        }

        // TR255 ボルスタレス台車（前位 u=0.195, 後位 u=0.875：空気ばね・ヨーダンパ・軸箱・軸ばね・フランジ車輪）
        for (bu in listOf(0.195f, 0.875f)) {
            val wL = sidePt(bu - 0.068f, 1.19f)
            val wR = sidePt(bu + 0.068f, 1.19f)
            val wheelR = ((wR.x - wL.x) * 0.30f).coerceIn(4.8.dp.toPx(), 10.5.dp.toPx())

            // 台車サイドフレーム（上面金属ハイライト＋側面キャストグレー）
            val bBeam = quadPath(
                sidePt(bu - 0.105f, 1.045f),
                sidePt(bu + 0.105f, 1.045f),
                sidePt(bu + 0.098f, 1.17f),
                sidePt(bu - 0.098f, 1.17f)
            )
            drawPath(
                path = bBeam,
                brush = Brush.verticalGradient(
                    listOf(Color(0xFF536070), Color(0xFF323C4A), Color(0xFF1F2733)),
                    startY = sidePt(bu, 1.045f).y,
                    endY = sidePt(bu, 1.17f).y
                )
            )
            drawPath(bBeam, color = lineDark, style = Stroke(0.9.dp.toPx()))
            // 台車中央の空気ばね（黒ゴムベローズ＋上下銀リング）
            val springC = sidePt(bu, 1.065f)
            drawRoundRect(
                color = Color(0xFF10151E),
                topLeft = Offset(springC.x - wheelR * 0.62f, springC.y - wheelR * 0.24f),
                size = Size(wheelR * 1.24f, wheelR * 0.72f),
                cornerRadius = CornerRadius(2.2.dp.toPx())
            )
            drawLine(
                color = Color(0xFF94A3B8),
                start = Offset(springC.x - wheelR * 0.56f, springC.y - wheelR * 0.16f),
                end = Offset(springC.x + wheelR * 0.56f, springC.y - wheelR * 0.16f),
                strokeWidth = 1.0.dp.toPx()
            )
            // 横ダンパ（斜め円筒）
            drawLine(
                color = Color(0xFF64748B),
                start = Offset(springC.x - wheelR * 0.8f, springC.y + wheelR * 0.45f),
                end = Offset(springC.x + wheelR * 0.8f, springC.y + wheelR * 0.15f),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
            // 左右車輪（踏面金属光沢＋輪心＋軸箱＋軸ばね）
            for (wc in listOf(wL, wR)) {
                drawCircle(Color(0xFF0E131B), radius = wheelR, center = wc)
                // 光沢ある鋼鉄フランジ外輪
                drawCircle(Color(0xFFAAB5C4), radius = wheelR * 0.86f, center = wc, style = Stroke(1.2.dp.toPx()))
                drawCircle(Color(0xFF475569), radius = wheelR * 0.70f, center = wc)
                drawCircle(Color(0xFF1F2733), radius = wheelR * 0.48f, center = wc)
                // 軸箱カバー（四角形）＋軸ばね（上部コイル表現）
                drawRoundRect(
                    color = Color(0xFF4B5768),
                    topLeft = Offset(wc.x - wheelR * 0.34f, wc.y - wheelR * 0.34f),
                    size = Size(wheelR * 0.68f, wheelR * 0.68f),
                    cornerRadius = CornerRadius(1.5.dp.toPx())
                )
                drawLine(Color(0xFF94A3B8), Offset(wc.x - wheelR * 0.25f, wc.y - wheelR * 0.52f), Offset(wc.x + wheelR * 0.25f, wc.y - wheelR * 0.52f), strokeWidth = 1.2.dp.toPx())
                drawCircle(Color(0xFFCBD5E1), radius = wheelR * 0.16f, center = wc)
            }
        }

        // 先頭床下ポケット＆3D強化型スプリットスカート＆突出3D柴田式密着連結器＋2段電気連結器＋ジャンパ栓ホース
        val frontUnder = curvedFrontBand(0.05f, 0.99f, 0.96f, 1.24f, steps = 6)
        drawPath(frontUnder, color = Color(0xFF10151E))

        // 左ジャンパ栓＆垂れ下がるブレーキホース曲線
        val hoseStart = frontPt(0.18f, 1.02f)
        val hoseEnd = frontPt(0.32f, 1.07f)
        val hosePath = Path().apply {
            moveTo(hoseStart.x, hoseStart.y)
            quadraticTo(frontPt(0.22f, 1.16f).x, frontPt(0.22f, 1.16f).y, hoseEnd.x, hoseEnd.y)
        }
        drawPath(hosePath, color = Color(0xFF334155), style = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(Color(0xFF64748B), radius = 1.7.dp.toPx(), center = hoseStart)

        // 左側3D強化型スカート（湾曲前面に沿う曲面＋上面光沢＋車体下からの落ち影）
        val skirtL = Path().apply {
            val a = frontPt(0.06f, 1.03f); val ab = frontPt(0.21f, 1.03f); val b = frontPt(0.365f, 1.03f)
            val c = frontPt(0.425f, 1.255f); val cd = frontPt(0.26f, 1.255f); val d = frontPt(0.105f, 1.255f)
            moveTo(a.x, a.y); quadraticTo(ab.x, ab.y, b.x, b.y)
            lineTo(c.x, c.y); quadraticTo(cd.x, cd.y, d.x, d.y); close()
        }
        drawPath(
            path = skirtL,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF8C97A8),   // バンパー直下の落ち影
                0.24f to Color(0xFFE4EAF2),  // スカート面ハイライト
                0.78f to Color(0xFFB8C2CE),
                1.0f to Color(0xFF7D8898),
                startY = frontPt(0.2f, 1.03f).y,
                endY = frontPt(0.2f, 1.255f).y
            )
        )
        drawPath(skirtL, color = lineDark.copy(alpha = 0.85f), style = Stroke(0.85.dp.toPx()))

        // 右側3D強化型スカート（湾曲前面＋右側面回り込み奥行き＋2本水平スリット穴）
        val skirtR = Path().apply {
            val a = frontPt(0.635f, 1.03f); val ab = frontPt(0.80f, 1.03f); val b = frontPt(0.965f, 1.03f)
            val c = frontPt(0.935f, 1.245f); val cd = frontPt(0.75f, 1.255f); val d = frontPt(0.575f, 1.255f)
            moveTo(a.x, a.y); quadraticTo(ab.x, ab.y, b.x, b.y)
            lineTo(c.x, c.y); quadraticTo(cd.x, cd.y, d.x, d.y); close()
        }
        drawPath(
            path = skirtR,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF8C97A8),
                0.24f to Color(0xFFE8EEF5),
                0.78f to Color(0xFFBCC6D3),
                1.0f to Color(0xFF7D8898),
                startY = frontPt(0.8f, 1.03f).y,
                endY = frontPt(0.8f, 1.255f).y
            )
        )
        // 右スカートの側面への厚み（奥行き立体表現）
        val skirtRSide = quadPath(frontPt(0.965f, 1.03f), sidePt(0.038f, 1.03f), sidePt(0.032f, 1.225f), frontPt(0.935f, 1.245f))
        drawPath(skirtRSide, color = Color(0xFF8C97A8))
        drawPath(skirtR, color = lineDark.copy(alpha = 0.85f), style = Stroke(0.85.dp.toPx()))
        drawLine(Color(0xFF334155), frontPt(0.72f, 1.13f), frontPt(0.87f, 1.13f), strokeWidth = 1.1.dp.toPx(), cap = StrokeCap.Round)
        drawLine(Color(0xFF334155), frontPt(0.72f, 1.185f), frontPt(0.87f, 1.185f), strokeWidth = 1.1.dp.toPx(), cap = StrokeCap.Round)

        // 中央：手前へ立体突出する3D柴田式密着連結器（右側面厚み＋前面ヘッド＋2段電気連結器）
        val coupDx = -3.2.dp.toPx() * tilt
        val coupDy = 1.6.dp.toPx() * tilt
        val cTL = frontPt(0.415f, 1.015f) + Offset(coupDx, coupDy)
        val cTR = frontPt(0.575f, 1.015f) + Offset(coupDx, coupDy)
        val cBR = frontPt(0.575f, 1.145f) + Offset(coupDx, coupDy)
        val cBL = frontPt(0.415f, 1.145f) + Offset(coupDx, coupDy)
        // 連結器の右側面奥行き（3D立体突出！）
        drawPath(quadPath(cTR, frontPt(0.60f, 1.005f), frontPt(0.60f, 1.135f), cBR), color = Color(0xFF283240))
        // 連結器上面
        drawPath(quadPath(frontPt(0.43f, 1.005f), frontPt(0.60f, 1.005f), cTR, cTL), color = Color(0xFF7B8898))
        // 連結器前面ヘッド
        val couplerHead = quadPath(cTL, cTR, cBR, cBL)
        drawPath(couplerHead, brush = Brush.verticalGradient(listOf(Color(0xFF64748B), Color(0xFF334155)), startY = cTL.y, endY = cBL.y))
        drawPath(couplerHead, color = lineDark, style = Stroke(0.85.dp.toPx()))
        val pinCenter = Offset((cTL.x + cTR.x) * 0.48f, (cTL.y + cBL.y) * 0.50f)
        drawCircle(Color(0xFFE2E8F0), radius = 1.9.dp.toPx(), center = pinCenter)
        drawCircle(Color(0xFF1E293B), radius = 0.85.dp.toPx(), center = pinCenter)
        // 下段2段電気連結器（こちらも手前突出）
        val eTL = frontPt(0.43f, 1.15f) + Offset(coupDx * 0.7f, coupDy * 0.7f)
        val eTR = frontPt(0.565f, 1.15f) + Offset(coupDx * 0.7f, coupDy * 0.7f)
        val eBR = frontPt(0.565f, 1.245f) + Offset(coupDx * 0.7f, coupDy * 0.7f)
        val eBL = frontPt(0.43f, 1.245f) + Offset(coupDx * 0.7f, coupDy * 0.7f)
        drawPath(quadPath(eTR, frontPt(0.585f, 1.145f), frontPt(0.585f, 1.235f), eBR), color = Color(0xFF2B3543))
        val elecCoup = quadPath(eTL, eTR, eBR, eBL)
        drawPath(elecCoup, color = Color(0xFF525F70))
        drawLine(Color(0xFF94A3B8), Offset(eTL.x + 1.5.dp.toPx(), (eTL.y + eBL.y) * 0.5f), Offset(eTR.x - 1.5.dp.toPx(), (eTR.y + eBR.y) * 0.5f), strokeWidth = 0.8.dp.toPx())
        drawPath(elecCoup, color = lineDark, style = Stroke(0.8.dp.toPx()))
    }

    // =========================================================================
    // 3. SUS301L 2トーンステンレス車体側面（前面より一段落ち着いた指向性3D陰影！）
    // =========================================================================
    val sideBody = quadPath(sidePt(0f, 0f), sidePt(1f, 0f), sidePt(1f, 1f), sidePt(0f, 1f))
    drawPath(
        path = sideBody,
        brush = Brush.verticalGradient(
            0.0f to Color(0xFF9FAAB8),       // 屋根肩の落ち影
            0.10f to Color(0xFFDCE3EC),      // 上部ステンレス艶帯（前面の純白より一段暗くして立体対比！）
            0.22f to Color(0xFFC4CDD9),      // 窓帯マットステンレス
            0.56f to Color(0xFFB1BBC8),      // 腰上陰影
            0.83f to Color(0xFF96A2B2),      // 下部ステンレス
            0.85f to Color(0xFFB5C0CE),      // 拡幅裾絞り屈折ハイライト
            1.0f to Color(0xFF697587),       // 裾下端の巻き込み影
            startY = sidePt(0f, 0f).y,
            endY = sidePt(0f, 1f).y
        )
    )

    // 先頭FRP白カバー側面回り込み（VRM5準拠：前面の白FRPが運転台窓手前まで滑らかに接続）
    if (spec.isE233Style) {
        val frpWrap = quadPath(sidePt(0f, 0f), sidePt(0.056f, 0f), sidePt(0.056f, 0.99f), sidePt(0f, 0.99f))
        drawPath(
            path = frpWrap,
            brush = Brush.horizontalGradient(
                0.0f to spec.cabFaceColor,
                0.65f to Color(0xFFE7ECF2),
                1.0f to Color(0xFFD0D8E2),
                startX = sidePt(0f, 0.5f).x,
                endX = sidePt(0.056f, 0.5f).x
            )
        )
        drawLine(Color(0xFF64748B).copy(alpha = 0.55f), sidePt(0.056f, 0.01f), sidePt(0.056f, 0.98f), strokeWidth = 0.8.dp.toPx())
    }

    // 屋根肩の雨どいモールド＆オレンジバーミリオン細帯
    drawLine(Color.White.copy(alpha = 0.72f), sidePt(0.052f, 0.024f), sidePt(1f, 0.024f), strokeWidth = 0.9.dp.toPx())
    val roofStripe = quadPath(sidePt(0.052f, 0.032f), sidePt(1f, 0.032f), sidePt(1f, 0.092f), sidePt(0.052f, 0.092f))
    drawPath(
        path = roofStripe,
        brush = Brush.verticalGradient(
            listOf(lightenColor(spec.roofStripeColor, 0.12f), spec.roofStripeColor, darkenColor(spec.roofStripeColor, 0.14f)),
            startY = sidePt(0.052f, 0.032f).y,
            endY = sidePt(0.052f, 0.092f).y
        )
    )

    // 腰部の太帯（VRM5準拠の立体シェーディング＋極細上下エッジ線）
    val waistBand = quadPath(sidePt(0f, 0.600f), sidePt(1f, 0.600f), sidePt(1f, 0.795f), sidePt(0f, 0.795f))
    drawPath(
        path = waistBand,
        brush = Brush.verticalGradient(
            0.0f to lightenColor(spec.mainBandColor, 0.10f),
            0.25f to spec.mainBandColor,
            0.78f to spec.mainBandColor,
            1.0f to darkenColor(spec.mainBandColor, 0.16f),
            startY = sidePt(0f, 0.600f).y,
            endY = sidePt(0f, 0.795f).y
        )
    )
    spec.subBandColor?.let { subCol ->
        val subBand = quadPath(sidePt(0f, 0.745f), sidePt(1f, 0.745f), sidePt(1f, 0.800f), sidePt(0f, 0.800f))
        drawPath(subBand, color = subCol)
    }

    // 拡幅車体の裾絞り屈折ライン
    if (spec.isWideBodyBevel) {
        drawLine(Color.White.copy(alpha = 0.55f), sidePt(0f, 0.842f), sidePt(1f, 0.842f), strokeWidth = 0.8.dp.toPx())
        drawLine(Color(0xFF334155).copy(alpha = 0.30f), sidePt(0f, 0.854f), sidePt(1f, 0.854f), strokeWidth = 0.7.dp.toPx())
    }

    // 外板パネルの極細縦継ぎ目
    for (seamU in listOf(0.215f, 0.415f, 0.692f, 0.868f)) {
        drawLine(Color(0xFF475569).copy(alpha = 0.25f), sidePt(seamU, 0.095f), sidePt(seamU, 0.98f), strokeWidth = 0.7.dp.toPx())
    }

    // 車側灯（ドア開閉表示用の赤色極小ランプ：肩帯すぐ下のドア付近）
    for (lampU in listOf(0.222f, 0.700f)) {
        val lp = sidePt(lampU, 0.105f)
        drawRoundRect(
            color = Color(0xFFDC2626),
            topLeft = Offset(lp.x - 2.dp.toPx(), lp.y - 1.dp.toPx()),
            size = Size(4.dp.toPx(), 2.dp.toPx()),
            cornerRadius = CornerRadius(0.8.dp.toPx())
        )
    }

    // =========================================================================
    // 4. 運転台側面＆乗務員室扉（窓サッシ・手すり・ステップ・JR緑ロゴ・車番）
    // =========================================================================
    val cabWin = quadPath(sidePt(0.065f, 0.16f), sidePt(0.132f, 0.16f), sidePt(0.132f, 0.52f), sidePt(0.065f, 0.52f))
    drawPath(cabWin, color = Color(0xFF17222F))
    // 運転台窓の斜め反射＋横開閉サッシ
    drawPath(quadPath(sidePt(0.072f, 0.175f), sidePt(0.102f, 0.175f), sidePt(0.082f, 0.505f), sidePt(0.069f, 0.505f)), color = Color.White.copy(alpha = 0.14f))
    drawLine(Color(0xFF64748B), sidePt(0.065f, 0.37f), sidePt(0.132f, 0.37f), strokeWidth = 1.1.dp.toPx())
    drawPath(cabWin, color = lineDark, style = Stroke(0.95.dp.toPx()))

    // 乗務員室扉
    val crewDoor = quadPath(sidePt(0.142f, 0.13f), sidePt(0.202f, 0.13f), sidePt(0.202f, 0.945f), sidePt(0.142f, 0.945f))
    drawPath(crewDoor, color = Color(0xFF334155).copy(alpha = 0.72f), style = Stroke(0.9.dp.toPx()))
    val crewWin = quadPath(sidePt(0.153f, 0.17f), sidePt(0.191f, 0.17f), sidePt(0.191f, 0.47f), sidePt(0.153f, 0.47f))
    drawPath(crewWin, color = Color(0xFF17222F))
    drawPath(crewWin, color = lineDark, style = Stroke(0.85.dp.toPx()))
    // 凹み扉取っ手＋両側ステンレス手すり＋下部足掛けステップ
    drawPath(quadPath(sidePt(0.147f, 0.52f), sidePt(0.155f, 0.52f), sidePt(0.155f, 0.59f), sidePt(0.147f, 0.59f)), color = Color(0xFF334155))
    drawLine(Color(0xFFF8FAFC), sidePt(0.136f, 0.47f), sidePt(0.136f, 0.82f), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
    drawLine(Color(0xFFF8FAFC), sidePt(0.208f, 0.47f), sidePt(0.208f, 0.82f), strokeWidth = 1.2.dp.toPx(), cap = StrokeCap.Round)
    val crewStep = quadPath(sidePt(0.152f, 0.99f), sidePt(0.192f, 0.99f), sidePt(0.192f, 1.045f), sidePt(0.152f, 1.045f))
    drawPath(crewStep, color = Color(0xFF94A3B8), style = Stroke(1.0.dp.toPx()))

    // JR緑マーク＋極小車番プレート
    if (spec.operatorBadge == "JR") {
        val jrBox = quadPath(sidePt(0.068f, 0.858f), sidePt(0.116f, 0.858f), sidePt(0.116f, 0.945f), sidePt(0.068f, 0.945f))
        drawPath(jrBox, color = Color(0xFF008C45))
        drawLine(Color.White, sidePt(0.078f, 0.925f), sidePt(0.090f, 0.882f), strokeWidth = 1.0.dp.toPx())
        drawLine(Color.White, sidePt(0.096f, 0.925f), sidePt(0.108f, 0.882f), strokeWidth = 1.0.dp.toPx())
    }

    // =========================================================================
    // 5. 大型2連客室窓（6:4非対称サッシ・荷棚・つり革・シート・ステッカー・2重反射）＋ 側面LED
    // =========================================================================
    fun drawPassengerWindow(uStart: Float, uEnd: Float) {
        val span = uEnd - uStart
        val frame = quadPath(sidePt(uStart, 0.158f), sidePt(uEnd, 0.158f), sidePt(uEnd, 0.548f), sidePt(uStart, 0.548f))
        drawPath(
            path = frame,
            brush = Brush.verticalGradient(
                listOf(Color(0xFF1F2D3D), Color(0xFF141E2A)),
                startY = sidePt(uStart, 0.158f).y,
                endY = sidePt(uStart, 0.548f).y
            )
        )
        // 車内の白い天井・荷棚パイプ・オレンジ座席背もたれ
        drawPath(quadPath(sidePt(uStart + span * 0.03f, 0.17f), sidePt(uEnd - span * 0.03f, 0.17f), sidePt(uEnd - span * 0.03f, 0.25f), sidePt(uStart + span * 0.03f, 0.25f)), color = Color(0xFFE2E8F0).copy(alpha = 0.17f))
        drawLine(Color(0xFFCBD5E1).copy(alpha = 0.28f), sidePt(uStart + span * 0.03f, 0.27f), sidePt(uEnd - span * 0.03f, 0.27f), strokeWidth = 0.9.dp.toPx())
        drawPath(quadPath(sidePt(uStart + span * 0.03f, 0.45f), sidePt(uEnd - span * 0.03f, 0.45f), sidePt(uEnd - span * 0.03f, 0.538f), sidePt(uStart + span * 0.03f, 0.538f)), color = spec.interiorSeatColor.copy(alpha = 0.36f))
        // つり革シルエット（4個）
        for (ti in 0..3) {
            val tu = uStart + span * (0.14f + ti * 0.24f)
            val tTop = sidePt(tu, 0.20f)
            val tBot = sidePt(tu, 0.32f)
            drawLine(Color(0xFFE2E8F0).copy(alpha = 0.26f), tTop, tBot, strokeWidth = 0.8.dp.toPx())
            drawCircle(Color(0xFFE2E8F0).copy(alpha = 0.26f), radius = 1.9.dp.toPx(), center = tBot, style = Stroke(0.8.dp.toPx()))
        }
        // 斜め空ガラス反射（2本）
        drawPath(
            quadPath(
                sidePt(uStart + span * 0.08f, 0.168f),
                sidePt(uStart + span * 0.27f, 0.168f),
                sidePt(uStart + span * 0.13f, 0.538f),
                sidePt(uStart + span * 0.03f, 0.538f)
            ),
            color = Color.White.copy(alpha = 0.14f)
        )
        drawPath(
            quadPath(
                sidePt(uStart + span * 0.65f, 0.168f),
                sidePt(uStart + span * 0.74f, 0.168f),
                sidePt(uStart + span * 0.64f, 0.538f),
                sidePt(uStart + span * 0.59f, 0.538f)
            ),
            color = Color.White.copy(alpha = 0.08f)
        )
        // 右下隅の優先席/弱冷房ステッカー風アクセント
        drawPath(quadPath(sidePt(uEnd - span * 0.11f, 0.43f), sidePt(uEnd - span * 0.03f, 0.43f), sidePt(uEnd - span * 0.03f, 0.525f), sidePt(uEnd - span * 0.11f, 0.525f)), color = Color(0xFF38BDF8).copy(alpha = 0.55f))
        // 6:4 非対称2分割サッシ柱（立体2トーン）
        val splitU = uStart + span * 0.61f
        drawLine(Color(0xFF2B3645), sidePt(splitU, 0.158f), sidePt(splitU, 0.548f), strokeWidth = 2.0.dp.toPx())
        drawLine(Color(0xFF64748B), sidePt(splitU + 0.003f, 0.158f), sidePt(splitU + 0.003f, 0.548f), strokeWidth = 0.7.dp.toPx())
        drawPath(frame, color = lineDark, style = Stroke(1.1.dp.toPx()))
    }

    drawPassengerWindow(0.435f, 0.675f)
    drawPassengerWindow(0.880f, 1.000f)

    // 側面フルカラーLED行先表示器（Window 1 上部中央：黒ベゼル＋種別色＋白行先ドット）
    val ledFrame = quadPath(sidePt(0.492f, 0.096f), sidePt(0.618f, 0.096f), sidePt(0.618f, 0.146f), sidePt(0.492f, 0.146f))
    drawPath(ledFrame, color = Color(0xFF070A10))
    drawPath(ledFrame, color = Color(0xFF475569), style = Stroke(0.7.dp.toPx()))
    drawPath(quadPath(sidePt(0.499f, 0.104f), sidePt(0.542f, 0.104f), sidePt(0.542f, 0.138f), sidePt(0.499f, 0.138f)), color = spec.accentLedColor)
    for (di in 0..2) {
        val du1 = 0.551f + di * 0.021f
        drawPath(quadPath(sidePt(du1, 0.108f), sidePt(du1 + 0.014f, 0.108f), sidePt(du1 + 0.014f, 0.134f), sidePt(du1, 0.134f)), color = Color(0xFFF8FAFC).copy(alpha = 0.94f))
    }

    // =========================================================================
    // 6. 両開き客用ドア（Door 1 [開扉ターゲット] & Door 2）＋ 半自動ドア開閉ボタン
    // =========================================================================
    fun drawDoubleDoor(uStart: Float, uEnd: Float, openFraction: Float, isTargetDoor: Boolean) {
        val uMid = (uStart + uEnd) * 0.5f
        val halfSpan = (uEnd - uStart) * 0.5f
        val doorwayPath = quadPath(sidePt(uStart, 0.118f), sidePt(uEnd, 0.118f), sidePt(uEnd, 0.975f), sidePt(uStart, 0.975f))

        // ドア上部の水切り（ステンレスドリップレール）
        drawLine(Color(0xFF475569), sidePt(uStart - 0.004f, 0.110f), sidePt(uEnd + 0.004f, 0.110f), strokeWidth = 1.0.dp.toPx())

        // 中央線E233-0の半自動ドア開閉ボタン（ステンレス台座＋開[緑]・閉[橙]ランプボタン）
        if (spec.hasSemiAutoDoorButtons && uEnd < 0.86f) {
            val btnBox = quadPath(sidePt(uEnd + 0.008f, 0.475f), sidePt(uEnd + 0.026f, 0.475f), sidePt(uEnd + 0.026f, 0.590f), sidePt(uEnd + 0.008f, 0.590f))
            drawPath(btnBox, color = Color(0xFF64748B))
            drawPath(btnBox, color = lineDark, style = Stroke(0.65.dp.toPx()))
            drawCircle(Color(0xFF22C55E), radius = 1.25.dp.toPx(), center = sidePt(uEnd + 0.017f, 0.512f))
            drawCircle(Color(0xFFF97316), radius = 1.25.dp.toPx(), center = sidePt(uEnd + 0.017f, 0.556f))
        }

        // 開扉時：開口部奥にE233-0の明るい車内（鴨居2画面LCD＋握り棒＋袖仕切り＋吊革）を透視描画
        if (isTargetDoor && openFraction > 0.01f) {
            clipPath(doorwayPath) {
                val tl = sidePt(uStart, 0.118f)
                val br = sidePt(uEnd, 0.975f)
                val dw = (br.x - tl.x).coerceAtLeast(1f)
                val dh = (br.y - tl.y).coerceAtLeast(1f)
                drawRect(
                    brush = Brush.verticalGradient(
                        0.0f to Color(0xFFD6DFEB),
                        0.26f to Color(0xFFF1F5F9),
                        0.72f to Color(0xFFCBD5E1),
                        1.0f to Color(0xFF94A3B8),
                        startY = tl.y,
                        endY = br.y
                    ),
                    topLeft = tl,
                    size = Size(dw, dh)
                )
                // 車内鴨居2画面LCD枠
                val bezelW = dw * 0.78f
                val bezelH = dh * 0.19f
                val bezelLeft = tl.x + (dw - bezelW) * 0.5f
                val bezelTop = tl.y + dh * 0.075f
                drawRoundRect(
                    color = Color(0xFF1A202A),
                    topLeft = Offset(bezelLeft, bezelTop),
                    size = Size(bezelW, bezelH),
                    cornerRadius = CornerRadius(3.dp.toPx())
                )
                val scrPad = bezelW * 0.04f
                val scrW = (bezelW - scrPad * 3f) * 0.5f
                val scrH = bezelH * 0.72f
                val scrTop = bezelTop + (bezelH - scrH) * 0.5f
                drawRect(Color(0xFF1D4ED8), Offset(bezelLeft + scrPad, scrTop), Size(scrW, scrH))
                drawRect(Color.White, Offset(bezelLeft + scrPad * 2f + scrW, scrTop), Size(scrW, scrH))
                drawRect(spec.mainBandColor, Offset(bezelLeft + scrPad * 2f + scrW, scrTop + scrH * 0.34f), Size(scrW, scrH * 0.14f))

                // 左右のドア横袖仕切り＆オレンジ座席端シルエット
                drawRect(spec.interiorSeatColor.copy(alpha = 0.65f), Offset(tl.x, tl.y + dh * 0.64f), Size(dw * 0.12f, dh * 0.24f))
                drawRect(spec.interiorSeatColor.copy(alpha = 0.65f), Offset(tl.x + dw * 0.88f, tl.y + dh * 0.64f), Size(dw * 0.12f, dh * 0.24f))
                // 吊革
                val strapY = bezelTop + bezelH + dh * 0.07f
                for (si in 0..2) {
                    val sx = tl.x + dw * (0.22f + si * 0.28f)
                    drawLine(Color(0xFF475569), Offset(sx, bezelTop + bezelH), Offset(sx, strapY), strokeWidth = 1.2.dp.toPx())
                    drawCircle(Color(0xFF334155), radius = dw * 0.048f, center = Offset(sx, strapY + dw * 0.048f), style = Stroke(1.4.dp.toPx()))
                }
            }
        }

        // 左右スライドステンレス扉（やや明るい光沢ステンレス仕上げ）
        clipPath(doorwayPath) {
            val slide = openFraction * halfSpan * 0.90f
            fun drawLeaf(luStart: Float, luEnd: Float, isLeftLeaf: Boolean) {
                val leafPath = quadPath(sidePt(luStart, 0.118f), sidePt(luEnd, 0.118f), sidePt(luEnd, 0.975f), sidePt(luStart, 0.975f))
                drawPath(
                    path = leafPath,
                    brush = Brush.verticalGradient(
                        0.0f to Color(0xFFEDF2F7),
                        0.50f to Color(0xFFD0D8E2),
                        0.84f to Color(0xFFB0BBC8),
                        1.0f to Color(0xFF8894A4),
                        startY = sidePt(luStart, 0.118f).y,
                        endY = sidePt(luStart, 0.975f).y
                    )
                )
                if (spec.doorBandContinuous) {
                    val doorBand = quadPath(sidePt(luStart, 0.600f), sidePt(luEnd, 0.600f), sidePt(luEnd, 0.795f), sidePt(luStart, 0.795f))
                    drawPath(
                        path = doorBand,
                        brush = Brush.verticalGradient(
                            0.0f to lightenColor(spec.mainBandColor, 0.10f),
                            0.25f to spec.mainBandColor,
                            0.78f to spec.mainBandColor,
                            1.0f to darkenColor(spec.mainBandColor, 0.16f),
                            startY = sidePt(luStart, 0.600f).y,
                            endY = sidePt(luStart, 0.795f).y
                        )
                    )
                    spec.subBandColor?.let { subCol ->
                        drawPath(quadPath(sidePt(luStart, 0.745f), sidePt(luEnd, 0.745f), sidePt(luEnd, 0.800f), sidePt(luStart, 0.800f)), color = subCol)
                    }
                }
                // ドア窓（E233の大型縦長複層ガラス＋反射＋室内縦手すりシルエット）
                val padU = (luEnd - luStart) * 0.17f
                val dWin = quadPath(sidePt(luStart + padU, 0.168f), sidePt(luEnd - padU, 0.168f), sidePt(luEnd - padU, 0.542f), sidePt(luStart + padU, 0.542f))
                drawPath(dWin, color = Color(0xFF17222F))
                val dMidU = (luStart + luEnd) * 0.5f
                drawLine(Color(0xFFCBD5E1).copy(alpha = 0.18f), sidePt(dMidU, 0.18f), sidePt(dMidU, 0.53f), strokeWidth = 0.8.dp.toPx())
                drawPath(
                    quadPath(
                        sidePt(luStart + padU + (luEnd - luStart) * 0.06f, 0.18f),
                        sidePt(luStart + padU + (luEnd - luStart) * 0.30f, 0.18f),
                        sidePt(luStart + padU + (luEnd - luStart) * 0.12f, 0.53f),
                        sidePt(luStart + padU + (luEnd - luStart) * 0.03f, 0.53f)
                    ),
                    color = Color.White.copy(alpha = 0.12f)
                )
                drawPath(dWin, color = lineDark, style = Stroke(0.95.dp.toPx()))
                // 合わせ目の黄色安全ライン＋黒戸先ゴム
                val yellowU = if (isLeftLeaf) luEnd - (luEnd - luStart) * 0.09f else luStart + (luEnd - luStart) * 0.09f
                drawLine(Color(0xFFFACC15), sidePt(yellowU, 0.135f), sidePt(yellowU, 0.955f), strokeWidth = 1.0.dp.toPx())
                val rubberU = if (isLeftLeaf) luEnd - (luEnd - luStart) * 0.02f else luStart + (luEnd - luStart) * 0.02f
                drawLine(Color(0xFF10151E), sidePt(rubberU, 0.12f), sidePt(rubberU, 0.97f), strokeWidth = 1.5.dp.toPx())
                drawPath(leafPath, color = lineMid.copy(alpha = 0.65f), style = Stroke(0.8.dp.toPx()))
            }
            drawLeaf(uStart - slide, uMid - slide, isLeftLeaf = true)
            drawLeaf(uMid + slide, uEnd + slide, isLeftLeaf = false)
        }

        drawPath(doorwayPath, color = lineDark, style = Stroke(1.15.dp.toPx()))
    }

    drawDoubleDoor(0.235f, 0.395f, openFraction = doorOpenT, isTargetDoor = true)
    drawDoubleDoor(0.710f, 0.855f, openFraction = doorOpenT * 0.80f, isTargetDoor = false)

    drawPath(sideBody, color = lineDark, style = Stroke(1.2.dp.toPx()))

    // =========================================================================
    // 7. 実車同様の3D弓なり曲面E233-0前面（立体FRP丸み・陰影・カプセルHID前照灯・凹みガラス・シームレス曲面帯）
    // =========================================================================
    if (doorZoomT < 0.80f) {
        // 3D弓なり曲面FRP前面本体（上下とも8分割曲線サンプリング＋四隅Rで真の立体造形！）
        val frontFace = curvedFrontBand(0f, 1f, 0f, 1f, steps = 10)
        // 水平方向の円筒シェーディング（左奥へ回り込む深い陰影 → 中央の純白FRP → 右角の艶ハイライト）
        drawPath(
            path = frontFace,
            brush = Brush.horizontalGradient(
                0.0f to darkenColor(spec.cabFaceColor, 0.22f),
                0.10f to darkenColor(spec.cabFaceColor, 0.06f),
                0.45f to Color.White,
                0.84f to spec.cabFaceColor,
                0.94f to Color.White,
                1.0f to Color(0xFFD8E0EA),
                startX = frontPt(0f, 0.5f).x,
                endX = frontPt(1f, 0.5f).x
            )
        )
        // 垂直方向のドーム光沢（上部額の太陽光反射＋下部顎の柔らかな照り返し影）
        drawPath(
            path = frontFace,
            brush = Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.35f),
                0.14f to Color.Transparent,
                0.70f to Color.Transparent,
                0.86f to Color(0xFF64748B).copy(alpha = 0.14f),
                1.0f to Color(0xFF1E293B).copy(alpha = 0.25f),
                startY = frontPt(0.5f, 0f).y,
                endY = frontPt(0.5f, 1f).y
            )
        )

        // 白FRP額縁の内側ベベル影（ブラックマスクが数cm奥まって嵌め込まれている実車立体感！）
        val maskRecess = curvedFrontBand(0.055f, 0.935f, 0.028f, 0.618f, steps = 8, topPinch = 0.0f, botPinch = 0.032f)
        drawPath(maskRecess, color = Color(0xFF64748B).copy(alpha = 0.55f))

        // 上部のワイドな曲面黒FRPマスク（逆台形＋3D弓なりカーブ）
        val blackMask = curvedFrontBand(0.064f, 0.926f, 0.036f, 0.610f, steps = 8, topPinch = 0.0f, botPinch = 0.030f)
        drawPath(
            path = blackMask,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF202836),
                0.16f to Color(0xFF10151E),
                0.82f to Color(0xFF0C1118),
                1.0f to Color(0xFF1C2430),
                startY = frontPt(0.5f, 0.036f).y,
                endY = frontPt(0.5f, 0.610f).y
            )
        )

        // 上部LED表示器（3D曲面カーブに沿って配置：左=運番、中央=種別、右=行先）
        val ledBox = curvedFrontBand(0.255f, 0.735f, 0.065f, 0.168f, steps = 6)
        drawPath(ledBox, color = Color(0xFF05080D))
        drawPath(ledBox, color = Color(0xFF334155).copy(alpha = 0.75f), style = Stroke(0.65.dp.toPx()))
        val typeLedBox = curvedFrontBand(0.455f, 0.575f, 0.080f, 0.152f, steps = 4)
        drawPath(typeLedBox, color = spec.accentLedColor)
        val ledPixelH = (frontPt(0.5f, 0.152f).y - frontPt(0.5f, 0.080f).y).coerceAtLeast(3f)
        if (doorZoomT < 0.50f && ledPixelH >= 4f) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                microTextPaint.color = Color(0xFFE0F2FE).toArgb()
                microTextPaint.textSize = (ledPixelH * 0.70f).coerceIn(4f, 10.5f)
                val pNo = frontPt(0.355f, 0.132f)
                nc.drawText("1815T", pNo.x, pNo.y, microTextPaint)
                microTextPaint.color = Color.White.toArgb()
                microTextPaint.textSize = (ledPixelH * 0.74f).coerceIn(4f, 10.5f)
                val pTp = frontPt(0.515f, 0.134f)
                nc.drawText(spec.ledTypeText.take(2), pTp.x, pTp.y, microTextPaint)
                val pDs = frontPt(0.655f, 0.134f)
                nc.drawText(spec.ledDestText.take(3), pDs.x, pDs.y, microTextPaint)
            }
        }

        // 実車E233-0の横長カプセル型HID前照灯＋内側赤尾灯（VRM5準拠の落ち着いた銀反射レンズ＋温白光！）
        if (spec.hasTopTwinHeadlights) {
            fun drawE233LampPod(fuOuter: Float, fuInner: Float, isLeftPod: Boolean) {
                val fu0 = minOf(fuOuter, fuInner)
                val fu1 = maxOf(fuOuter, fuInner)
                val podHousing = curvedFrontBand(fu0, fu1, 0.080f, 0.152f, steps = 4)
                drawPath(podHousing, color = Color(0xFF1F2733))
                drawPath(podHousing, color = Color(0xFF475569), style = Stroke(0.6.dp.toPx()))
                // 外側：HIDプロジェクター反射鏡（銀円＋温白コア＋控えめな光輪）
                val hidFu = if (isLeftPod) lerpF(fu0, fu1, 0.34f) else lerpF(fu0, fu1, 0.66f)
                val hidC = frontPt(hidFu, 0.116f)
                val r = 2.2.dp.toPx() * (1f - doorZoomT * 0.35f)
                drawCircle(Color(0xFFFFFBEB).copy(alpha = 0.28f), radius = r * 2.0f, center = hidC)
                drawCircle(Color(0xFFCBD5E1), radius = r * 1.15f, center = hidC)
                drawCircle(Color(0xFFFFFFFF), radius = r * 0.78f, center = hidC)
                // 内側：赤色LED尾灯（消灯〜薄赤のリアルレンズ）
                val tailFu = if (isLeftPod) lerpF(fu0, fu1, 0.76f) else lerpF(fu0, fu1, 0.24f)
                val tailC = frontPt(tailFu, 0.120f)
                drawCircle(Color(0xFF6B1515), radius = r * 0.56f, center = tailC)
                drawCircle(Color(0xFFDC2626).copy(alpha = 0.55f), radius = r * 0.30f, center = tailC)
            }
            drawE233LampPod(0.092f, 0.232f, isLeftPod = true)
            drawE233LampPod(0.898f, 0.758f, isLeftPod = false)
        }

        // ワイドな3D曲面パノラマ前面ガラス（凹み影＋運転室内仕切り＆奥の明るい客室＋計器盤＋曲面反射）
        val frontGlass = curvedFrontBand(0.100f, 0.890f, 0.190f, 0.505f, steps = 8, topPinch = 0f, botPinch = 0.018f)
        drawPath(
            path = frontGlass,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFF0E151F),   // 上部ひさしの深い影
                0.22f to Color(0xFF243244),  // ガラス中段の空映り込み
                0.78f to Color(0xFF15202D),
                1.0f to Color(0xFF0D141D),
                startY = frontPt(0.5f, 0.190f).y,
                endY = frontPt(0.5f, 0.505f).y
            )
        )
        // 運転室内の3D奥行き（貫通扉窓・客室仕切り窓・明るい客室透け・運転席＆TIMSコンソール）
        val cabWin1 = curvedFrontBand(0.145f, 0.315f, 0.230f, 0.440f, steps = 4)
        drawPath(cabWin1, color = Color(0xFF94A3B8).copy(alpha = 0.18f))
        drawPath(cabWin1, color = Color(0xFF64748B).copy(alpha = 0.42f), style = Stroke(0.85.dp.toPx()))
        val cabWin2 = curvedFrontBand(0.370f, 0.635f, 0.230f, 0.405f, steps = 4)
        drawPath(cabWin2, color = Color(0xFFE2E8F0).copy(alpha = 0.20f))
        drawPath(cabWin2, color = Color(0xFF64748B).copy(alpha = 0.42f), style = Stroke(0.85.dp.toPx()))
        // 運転席ヘッドレストシルエット（右側）
        val seatHead = curvedFrontBand(0.68f, 0.80f, 0.28f, 0.41f, steps = 3)
        drawPath(seatHead, color = Color(0xFF0B1018).copy(alpha = 0.55f))
        // 運転台コンソール（手前へせり出すグラスコックピット＋TIMS青緑微光）
        val consoleDesk = curvedFrontBand(0.38f, 0.845f, 0.395f, 0.498f, steps = 6)
        drawPath(consoleDesk, color = Color(0xFF334155).copy(alpha = 0.72f))
        drawPath(curvedFrontBand(0.62f, 0.71f, 0.42f, 0.47f, steps = 3), color = Color(0xFF38BDF8).copy(alpha = 0.35f))
        drawPath(curvedFrontBand(0.73f, 0.81f, 0.42f, 0.47f, steps = 3), color = Color(0xFF4ADE80).copy(alpha = 0.28f))
        // 曲面ガラスの斜め空ハイライト反射（ガラス全体の曲面感を一気に強調！）
        val glint1 = Path().apply {
            val a = frontPt(0.14f, 0.195f); val b = frontPt(0.41f, 0.195f)
            val c = frontPt(0.24f, 0.500f); val d = frontPt(0.12f, 0.500f)
            moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
        }
        drawPath(glint1, brush = Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.04f)), startY = frontPt(0.25f, 0.195f).y, endY = frontPt(0.20f, 0.500f).y))
        val glint2 = Path().apply {
            val a = frontPt(0.48f, 0.195f); val b = frontPt(0.57f, 0.195f)
            val c = frontPt(0.43f, 0.500f); val d = frontPt(0.37f, 0.500f)
            moveTo(a.x, a.y); lineTo(b.x, b.y); lineTo(c.x, c.y); lineTo(d.x, d.y); close()
        }
        drawPath(glint2, color = Color.White.copy(alpha = 0.09f))
        // ガラス外枠の微細な銀反射エッジ
        drawPath(frontGlass, color = Color(0xFF475569).copy(alpha = 0.65f), style = Stroke(0.75.dp.toPx()))

        // ダブルパンタグラフワイパー（ガラス下端に低く端正に収納された実車位置）
        for (wx in listOf(0.45f, 0.77f)) {
            val pivot = frontPt(wx, 0.528f)
            val tip = frontPt(wx - 0.19f, 0.460f)
            drawCircle(Color(0xFF475569), radius = 1.1.dp.toPx(), center = pivot)
            drawLine(Color(0xFF0A0D12), pivot, tip, strokeWidth = 1.4.dp.toPx(), cap = StrokeCap.Round)
            drawLine(Color(0xFF1E293B), frontPt(wx - 0.04f, 0.518f), frontPt(wx - 0.21f, 0.468f), strokeWidth = 0.8.dp.toPx(), cap = StrokeCap.Round)
        }

        // 黒マスク下縁の白極細社名ライン＆JRロゴ文字（3D曲面カーブに追従！）
        drawPath(curvedFrontLine(0.44f, 0.74f, 0.582f, steps = 5), color = Color.White.copy(alpha = 0.65f), style = Stroke(0.8.dp.toPx()))
        if (spec.operatorBadge == "JR" && doorZoomT < 0.55f) {
            drawIntoCanvas { canvas ->
                microTextPaint.color = Color.White.toArgb()
                microTextPaint.textSize = (baseBodyH * 0.072f).coerceIn(4.5f, 9f)
                val pJr = frontPt(0.815f, 0.590f)
                canvas.nativeCanvas.drawText("JR", pJr.x, pJr.y, microTextPaint)
            }
        }

        // 前面腰帯（3D曲面追従！中央線E233-0は中央の純白FRP曲面を活かし左右コーナーのみ側面へ連続巻き込み！）
        if (spec.frontBandFullWidth) {
            val fullBand = curvedFrontBand(0.0f, 1.0f, 0.600f, 0.795f, steps = 10)
            drawPath(
                path = fullBand,
                brush = Brush.horizontalGradient(
                    0.0f to darkenColor(spec.mainBandColor, 0.24f),
                    0.20f to spec.mainBandColor,
                    0.65f to lightenColor(spec.mainBandColor, 0.10f),
                    0.94f to lightenColor(spec.mainBandColor, 0.16f),
                    1.0f to spec.mainBandColor,
                    startX = frontPt(0f, 0.7f).x,
                    endX = frontPt(1f, 0.7f).x
                )
            )
            spec.subBandColor?.let { subCol ->
                drawPath(curvedFrontBand(0.0f, 1.0f, 0.745f, 0.800f, steps = 10), color = subCol)
            }
        } else {
            // E233-0 中央線：左右コーナーの曲面オレンジ帯（側面帯へ黒線なしで完全に滑らか接続！）
            val cornerL = curvedFrontBand(0.0f, 0.085f, 0.600f, 0.795f, steps = 4)
            val cornerR = curvedFrontBand(0.895f, 1.00f, 0.600f, 0.795f, steps = 4)
            drawPath(
                path = cornerL,
                brush = Brush.horizontalGradient(
                    listOf(darkenColor(spec.mainBandColor, 0.28f), spec.mainBandColor),
                    startX = frontPt(0f, 0.7f).x,
                    endX = frontPt(0.085f, 0.7f).x
                )
            )
            drawPath(
                path = cornerR,
                brush = Brush.horizontalGradient(
                    listOf(lightenColor(spec.mainBandColor, 0.14f), spec.mainBandColor),
                    startX = frontPt(0.895f, 0.7f).x,
                    endX = frontPt(1f, 0.7f).x
                )
            )
        }

        // 白FRP顎とステンレスバンパーの間の深い立体段差影（前面が立体的に張り出して見える決め手！）
        drawPath(curvedFrontLine(0.02f, 0.99f, 0.812f, steps = 8), color = Color(0xFF475569).copy(alpha = 0.65f), style = Stroke(1.2.dp.toPx()))

        // 前面下端の3D曲面ステンレスバンパー（上面光沢棚＋斜面＋足掛け凹みスロット2箇所）
        val bumper = curvedFrontBand(0.0f, 1.0f, 0.822f, 0.992f, steps = 10)
        drawPath(
            path = bumper,
            brush = Brush.verticalGradient(
                0.0f to Color(0xFFE4EBF3),   // バンパー上面の光沢棚
                0.22f to Color(0xFFBDC7D4),
                0.70f to Color(0xFF94A0B0),
                1.0f to Color(0xFF5E6A7B),   // 下顎への巻き込み暗部
                startY = frontPt(0.5f, 0.822f).y,
                endY = frontPt(0.5f, 0.992f).y
            )
        )
        drawPath(curvedFrontLine(0.03f, 0.98f, 0.832f, steps = 8), color = Color.White.copy(alpha = 0.82f), style = Stroke(0.9.dp.toPx()))
        // 足掛けステップ凹み2箇所（曲面追従）
        drawPath(curvedFrontBand(0.18f, 0.32f, 0.885f, 0.945f, steps = 3), color = Color(0xFF3E4A59).copy(alpha = 0.75f))
        drawPath(curvedFrontBand(0.68f, 0.82f, 0.885f, 0.945f, steps = 3), color = Color(0xFF3E4A59).copy(alpha = 0.75f))

        // 外周の自然な輪郭（右のコーナー角には硬い黒線を引かず、曲面ハイライトで前面と側面を一体造形！）
        drawPath(curvedFrontLine(0f, 1f, 0f, steps = 10), color = lineDark.copy(alpha = 0.75f), style = Stroke(1.0.dp.toPx()))
        drawPath(curvedFrontLine(0f, 1f, 1f, steps = 10), color = lineDark.copy(alpha = 0.85f), style = Stroke(1.1.dp.toPx()))
        // 左外縁（空との境界）のみシャープな輪郭
        drawLine(lineDark.copy(alpha = 0.80f), frontPt(0f, 0f), frontPt(0f, 1f), strokeWidth = 1.1.dp.toPx())
        // 前面↔側面の丸角コーナーRに沿う柔らかな円筒スペキュラハイライト（帯の上にも自然に光が乗る！）
        drawLine(
            brush = Brush.verticalGradient(
                0.0f to Color.White.copy(alpha = 0.65f),
                0.58f to Color.White.copy(alpha = 0.45f),
                0.70f to Color.White.copy(alpha = 0.32f),
                1.0f to Color.White.copy(alpha = 0.15f),
                startY = sidePt(0f, 0f).y,
                endY = sidePt(0f, 1f).y
            ),
            start = sidePt(0f, 0.02f),
            end = sidePt(0f, 0.97f),
            strokeWidth = 1.6.dp.toPx()
        )
    }

    // Stage 2→3 ドア枠通過時の短い奥行きトランジション
    if (interiorT > 0.01f && interiorT < 0.99f) {
        val tunnelFade = sin(interiorT * PI).toFloat() * 0.22f
        drawRect(Color(0xFF0F172A).copy(alpha = tunnelFade), size = Size(w, h))
    }
}

/**
 * Stage 3: 車内のドア上（鴨居）2画面トレインビジョン枠から、
 * 右側の三菱セサミクロLCD画面へ滑らかにズームインして実画面と1:1着地する描画。
 */
private fun DrawScope.drawCabinToLcdZoom(
    w: Float,
    h: Float,
    spec: TrainSideViewSpec,
    interiorT: Float,
    lcdZoomT: Float,
    p: Float
) {
    val alphaIn = (interiorT / 0.55f).coerceIn(0f, 1f)

    val targetRightL = lerpF(w * 0.515f, 0f, lcdZoomT)
    val targetRightT = lerpF(h * 0.23f, 0f, lcdZoomT)
    val targetRightW = lerpF(w * 0.345f, w, lcdZoomT)
    val targetRightH = lerpF(h * 0.40f, h, lcdZoomT)

    val gapX = targetRightW * 0.085f
    val bezelPadX = targetRightW * 0.09f
    val bezelPadTop = targetRightH * 0.14f
    val bezelPadBot = targetRightH * 0.18f

    val leftScreenL = targetRightL - gapX - targetRightW
    val bezelL = leftScreenL - bezelPadX
    val bezelT = targetRightT - bezelPadTop
    val bezelW = targetRightW * 2f + gapX + bezelPadX * 2f
    val bezelH = targetRightH + bezelPadTop + bezelPadBot

    // 1. 車内天井＆鴨居パネル背景
    drawRect(
        brush = Brush.verticalGradient(
            0.0f to Color(0xFFD5DCE6).copy(alpha = alphaIn),
            0.42f to Color(0xFFECEFF4).copy(alpha = alphaIn),
            0.78f to Color(0xFFD1D8E2).copy(alpha = alphaIn),
            1.0f to Color(0xFFB8C2CE).copy(alpha = alphaIn)
        ),
        size = Size(w, h)
    )

    // 鴨居下のドア鴨居バー＆赤色開閉予告LEDランプ
    val doorTopY = bezelT + bezelH + targetRightH * 0.06f
    if (doorTopY < h) {
        drawRect(
            color = Color(0xFF64748B).copy(alpha = alphaIn * 0.55f),
            topLeft = Offset(0f, doorTopY),
            size = Size(w, 2.dp.toPx())
        )
        val ledBlink = 0.5f + 0.5f * sin(p * 26f)
        val lampW = targetRightW * 0.22f
        val lampH = (targetRightH * 0.055f).coerceAtLeast(3.dp.toPx())
        val lampCenterX = bezelL + bezelW * 0.5f
        val lampTop = bezelT + bezelH - bezelPadBot * 0.55f
        drawRoundRect(
            color = Color(0xFF1E293B).copy(alpha = alphaIn),
            topLeft = Offset(lampCenterX - lampW * 0.5f, lampTop),
            size = Size(lampW, lampH),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
        drawRoundRect(
            color = Color(0xFFEF4444).copy(alpha = alphaIn * (0.45f + 0.55f * ledBlink)),
            topLeft = Offset(lampCenterX - lampW * 0.44f, lampTop + lampH * 0.18f),
            size = Size(lampW * 0.88f, lampH * 0.64f),
            cornerRadius = CornerRadius(1.5.dp.toPx())
        )
    }

    // 2. 鴨居の2画面LCD筐体（ダークメタリックベゼル）
    drawRoundRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFF2B3340).copy(alpha = alphaIn), Color(0xFF14181F).copy(alpha = alphaIn)),
            startY = bezelT,
            endY = bezelT + bezelH
        ),
        topLeft = Offset(bezelL, bezelT),
        size = Size(bezelW, bezelH),
        cornerRadius = CornerRadius(lerpF(10.dp.toPx(), 4.dp.toPx(), lcdZoomT))
    )

    // 3. 左画面（トレインチャンネル風・情報パネル）
    if (leftScreenL + targetRightW > 0f) {
        drawRoundRect(
            brush = Brush.linearGradient(
                listOf(Color(0xFF1E3A8A).copy(alpha = alphaIn), Color(0xFF0F766E).copy(alpha = alphaIn)),
                start = Offset(leftScreenL, targetRightT),
                end = Offset(leftScreenL + targetRightW, targetRightT + targetRightH)
            ),
            topLeft = Offset(leftScreenL, targetRightT),
            size = Size(targetRightW, targetRightH),
            cornerRadius = CornerRadius(3.dp.toPx())
        )
        drawRoundRect(
            color = Color.White.copy(alpha = alphaIn * 0.22f),
            topLeft = Offset(leftScreenL + targetRightW * 0.10f, targetRightT + targetRightH * 0.16f),
            size = Size(targetRightW * 0.80f, targetRightH * 0.26f),
            cornerRadius = CornerRadius(3.dp.toPx())
        )
        drawRoundRect(
            color = Color.White.copy(alpha = alphaIn * 0.14f),
            topLeft = Offset(leftScreenL + targetRightW * 0.10f, targetRightT + targetRightH * 0.50f),
            size = Size(targetRightW * 0.55f, targetRightH * 0.14f),
            cornerRadius = CornerRadius(2.dp.toPx())
        )
    }

    // 4. 右画面（三菱セサミクロ案内LCD — 実画面レイアウトと1:1一致）
    val rCorner = CornerRadius(lerpF(3.dp.toPx(), 7.dp.toPx(), lcdZoomT))
    drawRoundRect(
        color = Color.White.copy(alpha = alphaIn),
        topLeft = Offset(targetRightL, targetRightT),
        size = Size(targetRightW, targetRightH),
        cornerRadius = rCorner
    )
    val hdrH = targetRightH * 0.12f
    drawRect(
        brush = Brush.verticalGradient(
            listOf(Color(0xFFB3BCC8).copy(alpha = alphaIn), Color.White.copy(alpha = alphaIn)),
            startY = targetRightT,
            endY = targetRightT + hdrH
        ),
        topLeft = Offset(targetRightL, targetRightT),
        size = Size(targetRightW, hdrH)
    )
    drawRoundRect(
        color = spec.accentLedColor.copy(alpha = alphaIn),
        topLeft = Offset(targetRightL + targetRightW * 0.03f, targetRightT + hdrH * 0.16f),
        size = Size(targetRightW * 0.22f, hdrH * 0.68f),
        cornerRadius = CornerRadius(2.dp.toPx())
    )
    val divY = targetRightT + targetRightH * 0.34f
    val divH = (targetRightH * 0.025f).coerceAtLeast(2.dp.toPx())
    drawRect(
        color = spec.mainBandColor.copy(alpha = alphaIn),
        topLeft = Offset(targetRightL, divY),
        size = Size(targetRightW, divH)
    )
    val barY = targetRightT + targetRightH * 0.72f
    val barH = targetRightH * 0.11f
    val barL = targetRightL + targetRightW * 0.04f
    val barR = targetRightL + targetRightW * 0.96f
    val tipW = targetRightW * 0.08f
    val miniBarPath = Path().apply {
        moveTo(barL, barY + barH * 0.5f)
        lineTo(barL + tipW, barY)
        lineTo(barR, barY)
        lineTo(barR, barY + barH)
        lineTo(barL + tipW, barY + barH)
        close()
    }
    drawPath(miniBarPath, color = spec.mainBandColor.copy(alpha = alphaIn))

    val glassSheenAlpha = alphaIn * (1f - lcdZoomT) * 0.16f
    if (glassSheenAlpha > 0.01f) {
        val sheenPath = Path().apply {
            moveTo(targetRightL, targetRightT)
            lineTo(targetRightL + targetRightW * 0.45f, targetRightT)
            lineTo(targetRightL + targetRightW * 0.18f, targetRightT + targetRightH)
            lineTo(targetRightL, targetRightT + targetRightH)
            close()
        }
        drawPath(sheenPath, color = Color.White.copy(alpha = glassSheenAlpha))
    }
}
