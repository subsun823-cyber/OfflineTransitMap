package com.example.offlinetransitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.roundToInt

/**
 * リアルタイム走行バスのマップ用ベクターアイコン生成ヘルパー
 */
object RealtimeBusMarkerHelper {

    fun createBusEmojiBitmap(
        context: Context,
        isDelayed: Boolean = false,
        sizeDp: Float = 20f,
        accentColorHex: String = "#C0262D"
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(30)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val accent = runCatching { Color.parseColor(accentColorHex) }.getOrDefault(Color.parseColor("#1B4F9C"))
        drawBusBadge(canvas, sizePx, density, accentColor = accent)

        // 右下に遅延（赤）・定刻（緑）ステータスドットを描画
        val dotRadius = 3.0f * density
        val dotCx = sizePx - dotRadius - 0.6f * density
        val dotCy = sizePx - dotRadius - 0.6f * density

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(dotCx, dotCy, dotRadius + 1.2f * density, borderPaint)

        val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (isDelayed) Color.parseColor("#D93025") else Color.parseColor("#188038")
            style = Paint.Style.FILL
        }
        canvas.drawCircle(dotCx, dotCy, dotRadius, statusPaint)

        return bitmap
    }

    fun createPlainBusEmojiBitmap(
        context: Context,
        sizeDp: Float = 20f
    ): Bitmap {
        val density = context.resources.displayMetrics.density
        val sizePx = (sizeDp * density).roundToInt().coerceAtLeast(30)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        drawBusBadge(canvas, sizePx, density, accentColor = Color.parseColor("#0F766E"))
        return bitmap
    }

    private fun drawBusBadge(canvas: Canvas, sizePx: Int, density: Float, accentColor: Int) {
        val cx = sizePx / 2f
        val cy = sizePx / 2f
        val outerR = (sizePx / 2f - 1.0f * density).coerceAtLeast(6f)
        val haloW = 1.4f * density
        val innerR = (outerR - haloW).coerceAtLeast(4f)

        val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(52, 15, 23, 42)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy + 0.6f * density, outerR, shadow)

        val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, outerR, halo)

        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, innerR, bg)

        // 24×24 正規化座標でバス正面ベクターを描画
        val glyphSize = innerR * 1.32f
        val scale = glyphSize / 24f
        canvas.save()
        canvas.translate(cx - glyphSize / 2f, cy - glyphSize / 2f)
        canvas.scale(scale, scale)

        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        val cut = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }

        // 車体
        canvas.drawRoundRect(RectF(5.2f, 4.4f, 18.8f, 17.6f), 2.8f, 2.8f, white)
        // フロントガラス
        canvas.drawRoundRect(RectF(7.0f, 6.8f, 17.0f, 12.2f), 1.2f, 1.2f, cut)
        // ヘッドライト
        canvas.drawCircle(8.4f, 15.0f, 1.15f, cut)
        canvas.drawCircle(15.6f, 15.0f, 1.15f, cut)
        // タイヤ
        canvas.drawRoundRect(RectF(6.6f, 17.0f, 9.2f, 19.6f), 0.9f, 0.9f, white)
        canvas.drawRoundRect(RectF(14.8f, 17.0f, 17.4f, 19.6f), 0.9f, 0.9f, white)

        canvas.restore()
    }
}
