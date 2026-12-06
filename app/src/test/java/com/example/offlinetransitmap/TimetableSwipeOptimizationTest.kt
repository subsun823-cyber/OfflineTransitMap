package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class TimetableSwipeOptimizationTest {

    private fun sampleDep(
        hour: Int,
        minute: Int,
        dayOffset: Long = 0L,
        tripNo: Long = 1L,
        trainType: String = "各停",
        headsign: String = "新宿",
        isOrigin: Boolean = false
    ): Departure {
        val base = LocalDateTime.of(2026, 12, 5, 0, 0).plusDays(dayOffset).withHour(hour).withMinute(minute)
        return Departure(
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            lineColor = 0xFFDD0077L,
            headsign = headsign,
            detail = trainType,
            time = base,
            tripNo = tripNo,
            trainType = trainType,
            isOrigin = isOrigin
        )
    }

    @Test
    fun rushHourDeparturesAreChunkedIntoUniformRows() {
        // 8時台に32便（1行6列 → 6行へ分割: 6, 6, 6, 6, 6, 2）
        val deps = (0 until 32).map { idx ->
            sampleDep(
                hour = 8,
                minute = (idx * 60) / 32,
                tripNo = 100L + idx,
                trainType = if (idx % 3 == 0) "特急" else "各停",
                headsign = if (idx % 2 == 0) "新宿" else "高尾山口",
                isOrigin = idx == 0
            )
        }

        val rows = buildFullDayHourChunkRows(deps, columnsPerRow = 6)

        assertEquals(6, rows.size)
        assertTrue(rows.first().isFirstChunkOfHour)
        assertFalse(rows.first().isLastChunkOfHour)
        assertFalse(rows[1].isFirstChunkOfHour)
        assertFalse(rows[1].isLastChunkOfHour)
        assertFalse(rows.last().isFirstChunkOfHour)
        assertTrue(rows.last().isLastChunkOfHour)

        assertEquals(6, rows[0].cells.size)
        assertEquals(2, rows.last().cells.size)
        assertEquals(32, rows.sumOf { it.cells.size })

        // 全行キーが一意であること（LazyColumn key 衝突なし）
        assertEquals(rows.size, rows.map { it.key }.distinct().size)
        val allCellKeys = rows.flatMap { it.cells.map { c -> c.key } }
        assertEquals(32, allCellKeys.distinct().size)

        // 特急・始発フラグとサブラベルの事前計算が正しいこと
        val firstCell = rows[0].cells[0]
        assertTrue(firstCell.isSpecial)
        assertTrue(firstCell.isOrigin)
        assertEquals("00", firstCell.minuteText)
        assertEquals("特急·新宿", firstCell.subLabel)

        val secondCell = rows[0].cells[1]
        assertFalse(secondCell.isSpecial)
        assertEquals("高尾", secondCell.subLabel)
    }

    @Test
    fun overnightHoursSortAfter23AndFormatWithNextDayPrefix() {
        val deps = listOf(
            sampleDep(hour = 5, minute = 12, dayOffset = 0, tripNo = 1L),
            sampleDep(hour = 23, minute = 55, dayOffset = 0, tripNo = 2L),
            sampleDep(hour = 0, minute = 15, dayOffset = 1, tripNo = 3L),
            sampleDep(hour = 1, minute = 2, dayOffset = 1, tripNo = 4L)
        )

        val rows = buildFullDayHourChunkRows(deps, columnsPerRow = 5)

        assertEquals(listOf(5, 23, 24, 25), rows.map { it.hourKey })
        assertEquals(listOf("5", "23", "翌0", "翌1"), rows.map { it.displayHour })
        assertTrue(rows.all { it.isFirstChunkOfHour && it.isLastChunkOfHour })
    }

    @Test
    fun sheetSnapTargetMatchesGoogleMapsThreeStagePhysics() {
        val sheetHeight = 2000f
        val halfOffset = 840f // 42%

        // ハーフ位置から上フリック → 全画面展開
        assertEquals(
            SheetSnapTarget.EXPANDED,
            resolveSheetSnapTarget(currentOffsetPx = halfOffset, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = -900f)
        )
        // ハーフ位置からゆっくり半分以上引き上げ → 全画面展開
        assertEquals(
            SheetSnapTarget.EXPANDED,
            resolveSheetSnapTarget(currentOffsetPx = 300f, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = 0f)
        )
        // 全画面から軽く下フリック → いきなり閉じずハーフに吸着
        assertEquals(
            SheetSnapTarget.HALF,
            resolveSheetSnapTarget(currentOffsetPx = 220f, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = 950f)
        )
        // ハーフ付近から下フリック → 閉じる
        assertEquals(
            SheetSnapTarget.DISMISS,
            resolveSheetSnapTarget(currentOffsetPx = halfOffset, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = 950f)
        )
        // ハーフから大きく下へドラッグしてゆっくり離す → 閉じる
        assertEquals(
            SheetSnapTarget.DISMISS,
            resolveSheetSnapTarget(currentOffsetPx = 1350f, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = 0f)
        )
        // ハーフ付近で少し揺らしただけ → ハーフを維持
        assertEquals(
            SheetSnapTarget.HALF,
            resolveSheetSnapTarget(currentOffsetPx = halfOffset + 80f, halfOffsetPx = halfOffset, sheetHeightPx = sheetHeight, velocityYPxPerSec = 0f)
        )
    }
}
