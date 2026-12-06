package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class DailyOfflineFeaturesTest {

    @Test
    fun spotAndStationEncodeDecodeRoundTrip() {
        val home = SavedSpotPin("自宅（八王子市）", 35.6556, 139.3389, "東京都八王子市")
        val decodedHome = DailyOfflineRepository.decodeSpot(DailyOfflineRepository.encodeSpot(home))
        assertNotNull(decodedHome)
        assertEquals(home.name, decodedHome!!.name)
        assertEquals(home.lat, decodedHome.lat, 1e-6)
        assertEquals(home.lon, decodedHome.lon, 1e-6)
        assertEquals(home.detail, decodedHome.detail)

        val stations = listOf(
            PinnedMyStation("st_hachioji", "八王子", 35.6556, 139.3389, "rail"),
            PinnedMyStation("st_shinjuku", "新宿", 35.6896, 139.7006, "rail")
        )
        val decodedStations = DailyOfflineRepository.decodeStations(DailyOfflineRepository.encodeStations(stations))
        assertEquals(2, decodedStations.size)
        assertEquals("八王子", decodedStations[0].name)
        assertEquals("新宿", decodedStations[1].name)
    }

    @Test
    fun computeLastTrainCountdownWorksAccurately() {
        val now = LocalDateTime.of(2026, 11, 21, 22, 30)
        val d1 = Departure(
            operatorLabel = "JR東日本",
            lineName = "JR中央線",
            lineColor = 0xFFEA580CL,
            headsign = "東京",
            detail = "快速",
            time = LocalDateTime.of(2026, 11, 21, 22, 45)
        )
        val dLast = Departure(
            operatorLabel = "JR東日本",
            lineName = "JR中央線",
            lineColor = 0xFFEA580CL,
            headsign = "三鷹",
            detail = "各停",
            time = LocalDateTime.of(2026, 11, 21, 23, 55)
        )

        val summary = DailyOfflineRepository.computeLastTrainCountdown(listOf(d1, dLast), now)
        assertEquals(85L, summary.remainingMinutes)
        assertTrue(summary.statusText.contains("23:55"))
        assertTrue(summary.statusText.contains("1時間25分"))

        val afterLast = DailyOfflineRepository.computeLastTrainCountdown(
            listOf(d1, dLast),
            LocalDateTime.of(2026, 11, 21, 23, 58)
        )
        assertNull(afterLast.remainingMinutes)
        assertTrue(afterLast.statusText.contains("終了"))

        val empty = DailyOfflineRepository.computeLastTrainCountdown(emptyList(), now)
        assertNull(empty.lastDepartureTime)
    }

    @Test
    fun widgetDepartureRowAppliesOneMinuteAdvance() {
        val now = LocalDateTime.of(2026, 11, 21, 10, 0)
        val in1Min = Departure(
            operatorLabel = "JR東日本",
            lineName = "JR中央線",
            lineColor = 0xFFEA580CL,
            headsign = "高尾",
            detail = "快速",
            time = now.plusMinutes(1)
        )
        val in6Min = Departure(
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            lineColor = 0xFFC6007AL,
            headsign = "新宿",
            detail = "特急",
            time = now.plusMinutes(6)
        )
        val row1 = TransitStatusWidgetProvider.formatWidgetDepartureRow(in1Min, now)
        val row2 = TransitStatusWidgetProvider.formatWidgetDepartureRow(in6Min, now)
        assertTrue(row1.contains("今すぐ"))
        assertTrue(row2.contains("5分後"))
    }
}
