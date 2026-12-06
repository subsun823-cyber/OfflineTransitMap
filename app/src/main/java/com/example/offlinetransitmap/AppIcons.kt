package com.example.offlinetransitmap

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * アプリ共通のフラット・ベクターアイコン集（24×24dp Material 準拠）。
 * 絵文字や単文字バッジの代わりに、シャープで統一感のあるアイコンを提供する。
 */
object AppIcons {

    private fun buildIcon(name: String, block: ImageVector.Builder.() -> Unit): ImageVector =
        ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f
        ).apply(block).build()

    val Train: ImageVector by lazy {
        buildIcon("Train") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                // 車体
                moveTo(12f, 2f)
                curveTo(8f, 2f, 4f, 2.5f, 4f, 6f)
                verticalLineTo(15.5f)
                curveTo(4f, 17.43f, 5.57f, 19f, 7.5f, 19f)
                lineTo(6f, 20.5f)
                verticalLineTo(21f)
                horizontalLineTo(8.2f)
                lineTo(10f, 19f)
                horizontalLineTo(14f)
                lineTo(15.8f, 21f)
                horizontalLineTo(18f)
                verticalLineTo(20.5f)
                lineTo(16.5f, 19f)
                curveTo(18.43f, 19f, 20f, 17.43f, 20f, 15.5f)
                verticalLineTo(6f)
                curveTo(20f, 2.5f, 16.42f, 2f, 12f, 2f)
                close()
                // 窓
                moveTo(6f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(11f)
                horizontalLineTo(6f)
                close()
                // ライト左
                moveTo(7.5f, 16.5f)
                arcTo(1.5f, 1.5f, 0f, true, true, 7.5f, 13.5f)
                arcTo(1.5f, 1.5f, 0f, true, true, 7.5f, 16.5f)
                close()
                // ライト右
                moveTo(16.5f, 16.5f)
                arcTo(1.5f, 1.5f, 0f, true, true, 16.5f, 13.5f)
                arcTo(1.5f, 1.5f, 0f, true, true, 16.5f, 16.5f)
                close()
            }
        }
    }

    val Bus: ImageVector by lazy {
        buildIcon("Bus") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(4f, 16f)
                curveTo(4f, 16.88f, 4.39f, 17.67f, 5f, 18.22f)
                verticalLineTo(20f)
                curveTo(5f, 20.55f, 5.45f, 21f, 6f, 21f)
                horizontalLineTo(7f)
                curveTo(7.55f, 21f, 8f, 20.55f, 8f, 20f)
                verticalLineTo(19f)
                horizontalLineTo(16f)
                verticalLineTo(20f)
                curveTo(16f, 20.55f, 16.45f, 21f, 17f, 21f)
                horizontalLineTo(18f)
                curveTo(18.55f, 21f, 19f, 20.55f, 19f, 20f)
                verticalLineTo(18.22f)
                curveTo(19.61f, 17.67f, 20f, 16.88f, 20f, 16f)
                verticalLineTo(6f)
                curveTo(20f, 3.5f, 16.42f, 3f, 12f, 3f)
                curveTo(7.58f, 3f, 4f, 3.5f, 4f, 6f)
                close()
                moveTo(6f, 6f)
                horizontalLineTo(18f)
                verticalLineTo(11f)
                horizontalLineTo(6f)
                close()
                moveTo(7.5f, 16f)
                arcTo(1.3f, 1.3f, 0f, true, true, 7.5f, 13.4f)
                arcTo(1.3f, 1.3f, 0f, true, true, 7.5f, 16f)
                close()
                moveTo(16.5f, 16f)
                arcTo(1.3f, 1.3f, 0f, true, true, 16.5f, 13.4f)
                arcTo(1.3f, 1.3f, 0f, true, true, 16.5f, 16f)
                close()
            }
        }
    }

    val Walk: ImageVector by lazy {
        buildIcon("Walk") {
            path(fill = SolidColor(Color.Black)) {
                // 頭
                moveTo(13.5f, 5.5f)
                arcTo(2f, 2f, 0f, true, true, 13.5f, 1.5f)
                arcTo(2f, 2f, 0f, true, true, 13.5f, 5.5f)
                close()
                // 歩行ポーズ
                moveTo(9.8f, 8.9f)
                lineTo(7f, 22f)
                horizontalLineTo(9.1f)
                lineTo(10.9f, 14f)
                lineTo(13f, 16f)
                verticalLineTo(22f)
                horizontalLineTo(15f)
                verticalLineTo(14.5f)
                lineTo(12.9f, 12.5f)
                lineTo(13.5f, 9.5f)
                curveTo(14.8f, 11f, 16.8f, 12f, 19f, 12f)
                verticalLineTo(10f)
                curveTo(17.1f, 10f, 15.5f, 9f, 14.7f, 7.6f)
                lineTo(13.7f, 6f)
                curveTo(13.3f, 5.4f, 12.7f, 5f, 12f, 5f)
                curveTo(11.7f, 5f, 11.4f, 5.1f, 11.2f, 5.2f)
                lineTo(6f, 7.3f)
                verticalLineTo(12f)
                horizontalLineTo(8f)
                verticalLineTo(8.6f)
                lineTo(9.8f, 7.9f)
                close()
            }
        }
    }

    val Bicycle: ImageVector by lazy {
        buildIcon("Bicycle") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                // 後輪・前輪
                moveTo(9.5f, 16.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 2.5f, 16.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 9.5f, 16.5f)
                moveTo(21.5f, 16.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 14.5f, 16.5f)
                arcTo(3.5f, 3.5f, 0f, true, true, 21.5f, 16.5f)
                // フレーム
                moveTo(6f, 16.5f)
                lineTo(10.5f, 10f)
                horizontalLineTo(15.5f)
                lineTo(18f, 16.5f)
                moveTo(10.5f, 10f)
                lineTo(12f, 16.5f)
                horizontalLineTo(6f)
                moveTo(14.5f, 7.5f)
                horizontalLineTo(17.2f)
                moveTo(15.5f, 10f)
                lineTo(16f, 7.5f)
                moveTo(8.8f, 10f)
                horizontalLineTo(11.6f)
            }
        }
    }

    val Home: ImageVector by lazy {
        buildIcon("Home") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 3f)
                lineTo(3f, 11f)
                horizontalLineTo(5.8f)
                verticalLineTo(20f)
                horizontalLineTo(10.2f)
                verticalLineTo(14.5f)
                horizontalLineTo(13.8f)
                verticalLineTo(20f)
                horizontalLineTo(18.2f)
                verticalLineTo(11f)
                horizontalLineTo(21f)
                close()
            }
        }
    }

    val Work: ImageVector by lazy {
        buildIcon("Work") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(20f, 7f)
                horizontalLineTo(16f)
                verticalLineTo(5f)
                curveTo(16f, 3.9f, 15.1f, 3f, 14f, 3f)
                horizontalLineTo(10f)
                curveTo(8.9f, 3f, 8f, 3.9f, 8f, 5f)
                verticalLineTo(7f)
                horizontalLineTo(4f)
                curveTo(2.9f, 7f, 2f, 7.9f, 2f, 9f)
                verticalLineTo(19f)
                curveTo(2f, 20.1f, 2.9f, 21f, 4f, 21f)
                horizontalLineTo(20f)
                curveTo(21.1f, 21f, 22f, 20.1f, 22f, 19f)
                verticalLineTo(9f)
                curveTo(22f, 7.9f, 21.1f, 7f, 20f, 7f)
                close()
                moveTo(10f, 5f)
                horizontalLineTo(14f)
                verticalLineTo(7f)
                horizontalLineTo(10f)
                close()
            }
        }
    }

    val Store: ImageVector by lazy {
        buildIcon("Store") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(4f, 4f)
                horizontalLineTo(20f)
                verticalLineTo(6f)
                horizontalLineTo(4f)
                close()
                moveTo(20f, 7f)
                horizontalLineTo(4f)
                lineTo(3f, 12f)
                verticalLineTo(14f)
                horizontalLineTo(4f)
                verticalLineTo(20f)
                horizontalLineTo(14f)
                verticalLineTo(14f)
                horizontalLineTo(18f)
                verticalLineTo(20f)
                horizontalLineTo(20f)
                verticalLineTo(14f)
                horizontalLineTo(21f)
                verticalLineTo(12f)
                close()
                moveTo(6f, 14f)
                horizontalLineTo(12f)
                verticalLineTo(18f)
                horizontalLineTo(6f)
                close()
            }
        }
    }

    val Hospital: ImageVector by lazy {
        buildIcon("Hospital") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(9.5f, 3.5f)
                horizontalLineTo(14.5f)
                verticalLineTo(9.5f)
                horizontalLineTo(20.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(14.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(9.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(3.5f)
                verticalLineTo(9.5f)
                horizontalLineTo(9.5f)
                close()
            }
        }
    }

    val Pharmacy: ImageVector by lazy {
        buildIcon("Pharmacy") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(10.5f, 20.5f)
                lineTo(20.5f, 10.5f)
                arcTo(4.95f, 4.95f, 0f, false, false, 13.5f, 3.5f)
                lineTo(3.5f, 13.5f)
                arcTo(4.95f, 4.95f, 0f, false, false, 10.5f, 20.5f)
                close()
                moveTo(8.5f, 8.5f)
                lineTo(15.5f, 15.5f)
            }
        }
    }

    val Cafe: ImageVector by lazy {
        buildIcon("Cafe") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(4f, 5f)
                horizontalLineTo(18f)
                curveTo(19.66f, 5f, 21f, 6.34f, 21f, 8f)
                curveTo(21f, 9.66f, 19.66f, 11f, 18f, 11f)
                horizontalLineTo(16f)
                verticalLineTo(13f)
                curveTo(16f, 15.21f, 14.21f, 17f, 12f, 17f)
                horizontalLineTo(8f)
                curveTo(5.79f, 17f, 4f, 15.21f, 4f, 13f)
                close()
                moveTo(16f, 7f)
                verticalLineTo(9f)
                horizontalLineTo(18f)
                curveTo(18.55f, 9f, 19f, 8.55f, 19f, 8f)
                curveTo(19f, 7.45f, 18.55f, 7f, 18f, 7f)
                close()
                moveTo(3f, 19f)
                horizontalLineTo(19f)
                verticalLineTo(21f)
                horizontalLineTo(3f)
                close()
            }
        }
    }

    val Park: ImageVector by lazy {
        buildIcon("Park") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 2.5f)
                lineTo(6.5f, 10.5f)
                horizontalLineTo(9.2f)
                lineTo(5.2f, 16.5f)
                horizontalLineTo(10.6f)
                verticalLineTo(21.5f)
                horizontalLineTo(13.4f)
                verticalLineTo(16.5f)
                horizontalLineTo(18.8f)
                lineTo(14.8f, 10.5f)
                horizontalLineTo(17.5f)
                close()
            }
        }
    }

    val Shield: ImageVector by lazy {
        buildIcon("Shield") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(12f, 2.5f)
                lineTo(4.5f, 5.8f)
                verticalLineTo(11.4f)
                curveTo(4.5f, 16.4f, 7.7f, 20.6f, 12f, 22f)
                curveTo(16.3f, 20.6f, 19.5f, 16.4f, 19.5f, 11.4f)
                verticalLineTo(5.8f)
                close()
                moveTo(11f, 8f)
                horizontalLineTo(13f)
                verticalLineTo(11f)
                horizontalLineTo(16f)
                verticalLineTo(13f)
                horizontalLineTo(13f)
                verticalLineTo(16f)
                horizontalLineTo(11f)
                verticalLineTo(13f)
                horizontalLineTo(8f)
                verticalLineTo(11f)
                horizontalLineTo(11f)
                close()
            }
        }
    }

    val Bookmark: ImageVector by lazy {
        buildIcon("Bookmark") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 3f)
                horizontalLineTo(18f)
                curveTo(19.1f, 3f, 20f, 3.9f, 20f, 5f)
                verticalLineTo(21f)
                lineTo(12f, 17.5f)
                lineTo(4f, 21f)
                verticalLineTo(5f)
                curveTo(4f, 3.9f, 4.9f, 3f, 6f, 3f)
                close()
            }
        }
    }

    val BookmarkOutline: ImageVector by lazy {
        buildIcon("BookmarkOutline") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 3.5f)
                horizontalLineTo(18f)
                curveTo(18.83f, 3.5f, 19.5f, 4.17f, 19.5f, 5f)
                verticalLineTo(20.5f)
                lineTo(12f, 17f)
                lineTo(4.5f, 20.5f)
                verticalLineTo(5f)
                curveTo(4.5f, 4.17f, 5.17f, 3.5f, 6f, 3.5f)
                close()
            }
        }
    }

    val Compass: ImageVector by lazy {
        buildIcon("Compass") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(15.8f, 8.2f)
                lineTo(13.6f, 13.6f)
                lineTo(8.2f, 15.8f)
                lineTo(10.4f, 10.4f)
                close()
            }
        }
    }

    val Trophy: ImageVector by lazy {
        buildIcon("Trophy") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(6f, 4f)
                horizontalLineTo(18f)
                verticalLineTo(10f)
                curveTo(18f, 13.31f, 15.31f, 16f, 12f, 16f)
                curveTo(8.69f, 16f, 6f, 13.31f, 6f, 10f)
                close()
                moveTo(10.8f, 15.5f)
                horizontalLineTo(13.2f)
                verticalLineTo(18.5f)
                horizontalLineTo(16.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(7.5f)
                verticalLineTo(18.5f)
                horizontalLineTo(10.8f)
                close()
            }
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 6f)
                horizontalLineTo(3.5f)
                verticalLineTo(8.5f)
                curveTo(3.5f, 10.4f, 4.6f, 11.6f, 6.2f, 11.8f)
                moveTo(18f, 6f)
                horizontalLineTo(20.5f)
                verticalLineTo(8.5f)
                curveTo(20.5f, 10.4f, 19.4f, 11.6f, 17.8f, 11.8f)
            }
        }
    }

    val Crossing: ImageVector by lazy {
        buildIcon("Crossing") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.4f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(5f, 5f)
                lineTo(19f, 19f)
                moveTo(19f, 5f)
                lineTo(5f, 19f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 10.2f)
                arcTo(1.8f, 1.8f, 0f, true, true, 12f, 13.8f)
                arcTo(1.8f, 1.8f, 0f, true, true, 12f, 10.2f)
                close()
            }
        }
    }

    val Itinerary: ImageVector by lazy {
        buildIcon("Itinerary") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(6f, 6.5f)
                arcTo(2.2f, 2.2f, 0f, true, true, 6f, 2.1f)
                arcTo(2.2f, 2.2f, 0f, true, true, 6f, 6.5f)
                moveTo(18f, 21.9f)
                arcTo(2.2f, 2.2f, 0f, true, true, 18f, 17.5f)
                arcTo(2.2f, 2.2f, 0f, true, true, 18f, 21.9f)
                moveTo(8.5f, 4.5f)
                horizontalLineTo(15.5f)
                curveTo(17.5f, 4.5f, 19f, 6f, 19f, 8f)
                curveTo(19f, 10f, 17.5f, 11.5f, 15.5f, 11.5f)
                horizontalLineTo(8.5f)
                curveTo(6.5f, 11.5f, 5f, 13f, 5f, 15f)
                curveTo(5f, 17f, 6.5f, 19.5f, 8.5f, 19.5f)
                horizontalLineTo(15.5f)
            }
        }
    }

    val Clock: ImageVector by lazy {
        buildIcon("Clock") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                moveTo(12f, 7f)
                verticalLineTo(12f)
                lineTo(15.5f, 14f)
            }
        }
    }

    val Calendar: ImageVector by lazy {
        buildIcon("Calendar") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 5.5f)
                horizontalLineTo(19f)
                curveTo(20.1f, 5.5f, 21f, 6.4f, 21f, 7.5f)
                verticalLineTo(19f)
                curveTo(21f, 20.1f, 20.1f, 21f, 19f, 21f)
                horizontalLineTo(5f)
                curveTo(3.9f, 21f, 3f, 20.1f, 3f, 19f)
                verticalLineTo(7.5f)
                curveTo(3f, 6.4f, 3.9f, 5.5f, 5f, 5.5f)
                close()
                moveTo(3f, 10f)
                horizontalLineTo(21f)
                moveTo(8f, 3f)
                verticalLineTo(6.5f)
                moveTo(16f, 3f)
                verticalLineTo(6.5f)
            }
        }
    }

    val Map: ImageVector by lazy {
        buildIcon("Map") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3.5f, 6f)
                lineTo(9f, 3.8f)
                lineTo(15f, 6.2f)
                lineTo(20.5f, 4f)
                verticalLineTo(18f)
                lineTo(15f, 20.2f)
                lineTo(9f, 17.8f)
                lineTo(3.5f, 20f)
                close()
                moveTo(9f, 3.8f)
                verticalLineTo(17.8f)
                moveTo(15f, 6.2f)
                verticalLineTo(20.2f)
            }
        }
    }

    val Download: ImageVector by lazy {
        buildIcon("Download") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(12f, 4f)
                verticalLineTo(15f)
                moveTo(7.5f, 11f)
                lineTo(12f, 15.5f)
                lineTo(16.5f, 11f)
                moveTo(5f, 19.5f)
                horizontalLineTo(19f)
            }
        }
    }

    val Grid: ImageVector by lazy {
        buildIcon("Grid") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(4f, 4f)
                horizontalLineTo(20f)
                verticalLineTo(20f)
                horizontalLineTo(4f)
                close()
                moveTo(9.33f, 4f)
                verticalLineTo(20f)
                moveTo(14.67f, 4f)
                verticalLineTo(20f)
                moveTo(4f, 9.33f)
                horizontalLineTo(20f)
                moveTo(4f, 14.67f)
                horizontalLineTo(20f)
            }
        }
    }

    val Tune: ImageVector by lazy {
        buildIcon("Tune") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(4f, 7f)
                horizontalLineTo(20f)
                moveTo(4f, 12f)
                horizontalLineTo(20f)
                moveTo(4f, 17f)
                horizontalLineTo(20f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(9f, 5f)
                arcTo(2f, 2f, 0f, true, true, 9f, 9f)
                arcTo(2f, 2f, 0f, true, true, 9f, 5f)
                close()
                moveTo(15f, 10f)
                arcTo(2f, 2f, 0f, true, true, 15f, 14f)
                arcTo(2f, 2f, 0f, true, true, 15f, 10f)
                close()
                moveTo(10f, 15f)
                arcTo(2f, 2f, 0f, true, true, 10f, 19f)
                arcTo(2f, 2f, 0f, true, true, 10f, 15f)
                close()
            }
        }
    }

    val Pin: ImageVector by lazy {
        buildIcon("Pin") {
            path(fill = SolidColor(Color.Black), pathFillType = PathFillType.EvenOdd) {
                moveTo(12f, 2.5f)
                curveTo(8.13f, 2.5f, 5f, 5.63f, 5f, 9.5f)
                curveTo(5f, 14.75f, 12f, 21.5f, 12f, 21.5f)
                curveTo(12f, 21.5f, 19f, 14.75f, 19f, 9.5f)
                curveTo(19f, 5.63f, 15.87f, 2.5f, 12f, 2.5f)
                close()
                moveTo(12f, 12f)
                arcTo(2.5f, 2.5f, 0f, true, true, 12f, 7f)
                arcTo(2.5f, 2.5f, 0f, true, true, 12f, 12f)
                close()
            }
        }
    }

    val Flag: ImageVector by lazy {
        buildIcon("Flag") {
            path(fill = SolidColor(Color.Black)) {
                moveTo(5.5f, 3.5f)
                horizontalLineTo(14.2f)
                lineTo(14.8f, 5.5f)
                horizontalLineTo(19.5f)
                verticalLineTo(14.5f)
                horizontalLineTo(13.2f)
                lineTo(12.6f, 12.5f)
                horizontalLineTo(7.5f)
                verticalLineTo(20.5f)
                horizontalLineTo(5.5f)
                close()
            }
        }
    }

    val Elevation: ImageVector by lazy {
        buildIcon("Elevation") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(3f, 18.5f)
                lineTo(9.2f, 8.5f)
                lineTo(13.6f, 14.2f)
                lineTo(16.6f, 10.5f)
                lineTo(21f, 18.5f)
                close()
            }
        }
    }

    val ChevronRight: ImageVector by lazy {
        buildIcon("ChevronRight") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 2.0f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(9.5f, 6.5f)
                lineTo(15f, 12f)
                lineTo(9.5f, 17.5f)
            }
        }
    }

    val Offline: ImageVector by lazy {
        buildIcon("Offline") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round
            ) {
                moveTo(5f, 12.5f)
                curveTo(7.2f, 10.3f, 9.6f, 9.3f, 12f, 9.3f)
                curveTo(14.4f, 9.3f, 16.8f, 10.3f, 19f, 12.5f)
                moveTo(8.5f, 15.8f)
                curveTo(9.6f, 14.7f, 10.8f, 14.2f, 12f, 14.2f)
                curveTo(13.2f, 14.2f, 14.4f, 14.7f, 15.5f, 15.8f)
                moveTo(4f, 4f)
                lineTo(20f, 20f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 18.2f)
                arcTo(1.3f, 1.3f, 0f, true, true, 12f, 20.8f)
                arcTo(1.3f, 1.3f, 0f, true, true, 12f, 18.2f)
                close()
            }
        }
    }

    val Info: ImageVector by lazy {
        buildIcon("Info") {
            path(
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.9f,
                strokeLineCap = StrokeCap.Round
            ) {
                moveTo(21f, 12f)
                arcTo(9f, 9f, 0f, true, true, 3f, 12f)
                arcTo(9f, 9f, 0f, true, true, 21f, 12f)
                moveTo(12f, 11f)
                verticalLineTo(16.5f)
            }
            path(fill = SolidColor(Color.Black)) {
                moveTo(12f, 7.2f)
                arcTo(1.1f, 1.1f, 0f, true, true, 12f, 9.4f)
                arcTo(1.1f, 1.1f, 0f, true, true, 12f, 7.2f)
                close()
            }
        }
    }

    fun forPlaceCategory(category: PlaceCategory?): ImageVector = when (category) {
        PlaceCategory.STATION -> Train
        PlaceCategory.BUS_STOP -> Bus
        PlaceCategory.LANDMARK -> Flag
        PlaceCategory.COMMERCIAL -> Store
        PlaceCategory.LEISURE -> Compass
        PlaceCategory.PARK -> Park
        PlaceCategory.FACILITY -> Info
        PlaceCategory.TRANSPORT -> Itinerary
        PlaceCategory.CROSSING -> Crossing
        null -> Pin
    }
}
