package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime

class OfflineCapabilitiesTest {

    @Test
    fun compassDirection8_returnsAccurateJapaneseDirections() {
        val baseLat = 35.6812
        val baseLon = 139.7671

        assertEquals("北", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat + 0.01, baseLon))
        assertEquals("東", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat, baseLon + 0.01))
        assertEquals("南", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat - 0.01, baseLon))
        assertEquals("西", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat, baseLon - 0.01))
        assertEquals("北東", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat + 0.01, baseLon + 0.01))
        assertEquals("南西", OfflineReverseGeocoder.compassDirection8(baseLat, baseLon, baseLat - 0.01, baseLon - 0.01))
    }

    @Test
    fun describeLocationOffline_withoutDbFallsBackGracefully() {
        val info = OfflineReverseGeocoder.describeLocationOffline(
            lat = 35.6812,
            lon = 139.7671,
            poiDb = null,
            searcher = null
        )
        assertEquals("指定地点", info.primaryTitle)
        assertTrue(info.compassSummary.contains("35.68120"))
        assertTrue(info.nearbyPlaces.isEmpty())
    }

    @Test
    fun bookmarkSignature_uniquelyIdentifiesItinerary() {
        val dep = LocalDateTime.of(2026, 11, 19, 8, 15)
        val arr = LocalDateTime.of(2026, 11, 19, 9, 5)
        val itin1 = Itinerary(
            legs = emptyList(),
            departure = dep,
            arrival = arr,
            transfers = 0,
            fare = 571,
            knownFare = 571,
            routeKey = "JR_CHUO_TAKAO_SHINJUKU"
        )
        val itin2 = itin1.copy(departure = dep.plusMinutes(10))

        val sig1 = OfflineRouteBookmarkRepository.buildBookmarkSignature("高尾", "新宿", itin1)
        val sig2 = OfflineRouteBookmarkRepository.buildBookmarkSignature("高尾", "新宿", itin2)

        assertTrue(sig1.contains("高尾"))
        assertTrue(sig1.contains("新宿"))
        assertNotEquals(sig1, sig2)
    }

    @Test
    fun timetableDayFilter_resolvesCorrectDayOfWeek() {
        val thursday = LocalDate.of(2026, 11, 19) // Thursday
        assertEquals(thursday, TimetableDayFilter.TODAY.resolveTargetDate(thursday))
        assertEquals(DayOfWeek.THURSDAY, TimetableDayFilter.WEEKDAY.resolveTargetDate(thursday).dayOfWeek)
        assertEquals(DayOfWeek.SATURDAY, TimetableDayFilter.SATURDAY.resolveTargetDate(thursday).dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, TimetableDayFilter.SUNDAY.resolveTargetDate(thursday).dayOfWeek)

        val sunday = LocalDate.of(2026, 11, 22) // Sunday
        val resolvedWeekday = TimetableDayFilter.WEEKDAY.resolveTargetDate(sunday)
        assertTrue(
            "Weekday filter on Sunday should resolve to Mon-Fri, got ${resolvedWeekday.dayOfWeek}",
            resolvedWeekday.dayOfWeek.value in 1..5
        )
    }

    @Test
    fun networkConnectionState_hasOfflineAndSlowModes() {
        assertTrue(NetworkConnectionState.OFFLINE.label.contains("オフライン"))
        assertTrue(NetworkConnectionState.SLOW_OR_METERED.label.contains("低速"))
    }
}
