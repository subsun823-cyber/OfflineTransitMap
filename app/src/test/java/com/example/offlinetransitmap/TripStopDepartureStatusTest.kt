package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class TripStopDepartureStatusTest {

    @Test
    fun futureUpstreamStopsBeforeSelectedStationAreNotMarkedDeparted() {
        // 18:32 時点で 19:59 北八王子発の便を開き、手前の経由地（19:24〜19:56）を表示したケース
        val now = LocalDateTime.of(2026, 12, 10, 18, 32)
        val upstreamStops = listOf(
            TripStop(seq = 1, name = "東飯能", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 24), isRealtime = true),
            TripStop(seq = 2, name = "金子", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 32), isRealtime = true),
            TripStop(seq = 5, name = "拝島", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 50), isRealtime = true),
            TripStop(seq = 6, name = "小宮", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 56), isRealtime = true)
        )

        for (stop in upstreamStops) {
            assertFalse(
                "${stop.name} (${stop.time}) must not be departed at $now",
                isTripStopDeparted(stop = stop, now = now, vehicleSeq = null)
            )
            assertEquals(
                "定刻出発予定",
                formatTripStopBaseStatus(stop = stop, now = now, vehicleSeq = null, isTerminal = false)
            )
        }
    }

    @Test
    fun stopsAreMarkedDepartedOnlyAfterActualDepartureTimePasses() {
        val now = LocalDateTime.of(2026, 12, 10, 19, 35)
        val pastStop = TripStop(seq = 1, name = "東飯能", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 24))
        val exactMinuteStop = TripStop(seq = 2, name = "金子", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 35))
        val futureStop = TripStop(seq = 3, name = "箱根ケ崎", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 37))
        val terminalFuture = TripStop(seq = 8, name = "八王子", platform = "1番線", time = LocalDateTime.of(2026, 12, 10, 20, 2))
        val terminalPast = TripStop(seq = 8, name = "八王子", platform = "1番線", time = LocalDateTime.of(2026, 12, 10, 19, 10))

        assertTrue(isTripStopDeparted(pastStop, now, vehicleSeq = null))
        assertEquals("定刻に出発済み", formatTripStopBaseStatus(pastStop, now, vehicleSeq = null, isTerminal = false))

        assertFalse(isTripStopDeparted(exactMinuteStop, now, vehicleSeq = null))
        assertEquals("定刻出発予定", formatTripStopBaseStatus(exactMinuteStop, now, vehicleSeq = null, isTerminal = false))

        assertFalse(isTripStopDeparted(futureStop, now, vehicleSeq = null))
        assertEquals("定刻出発予定", formatTripStopBaseStatus(futureStop, now, vehicleSeq = null, isTerminal = false))

        assertEquals("定刻到着予定", formatTripStopBaseStatus(terminalFuture, now, vehicleSeq = null, isTerminal = true))
        assertEquals("定刻に到着済み", formatTripStopBaseStatus(terminalPast, now, vehicleSeq = null, isTerminal = true))
    }

    @Test
    fun realtimeVehiclePositionDeterminesDepartedStopsRegardlessOfClockSkew() {
        val now = LocalDateTime.of(2026, 12, 10, 19, 52)
        val passedStop = TripStop(seq = 4, name = "東福生", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 48), isRealtime = true, delayMinutes = 5)
        val currentStop = TripStop(seq = 5, name = "拝島", platform = "", time = LocalDateTime.of(2026, 12, 10, 19, 55), isRealtime = true, delayMinutes = 5, isVehicleHere = true)
        val upcomingStop = TripStop(seq = 6, name = "小宮", platform = "", time = LocalDateTime.of(2026, 12, 10, 20, 1), isRealtime = true, delayMinutes = 5)

        val vehicleSeq = 5
        assertTrue(isTripStopDeparted(passedStop, now, vehicleSeq))
        assertEquals("約5分遅れで出発", formatTripStopBaseStatus(passedStop, now, vehicleSeq, isTerminal = false))

        assertFalse(isTripStopDeparted(currentStop, now, vehicleSeq))
        assertEquals("約5分遅れ", formatTripStopBaseStatus(currentStop, now, vehicleSeq, isTerminal = false))

        assertFalse(isTripStopDeparted(upcomingStop, now, vehicleSeq))
        assertEquals("約5分遅れ", formatTripStopBaseStatus(upcomingStop, now, vehicleSeq, isTerminal = false))
    }
}
