package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BicycleNavEnhancementsTest {

    @Test
    fun estimatesDurationCaloriesAndCo2Accurately() {
        // 5km @ 15km/h -> 20分
        assertEquals(20, BicycleMetricsHelper.estimateDurationMinutes(5000, 15.0))
        // 5km @ 20km/h -> 15分
        assertEquals(15, BicycleMetricsHelper.estimateDurationMinutes(5000, 20.0))
        // 5km @ 12km/h -> 25分
        assertEquals(25, BicycleMetricsHelper.estimateDurationMinutes(5000, 12.0))

        // 消費カロリー & CO2削減量
        val kcal = BicycleMetricsHelper.estimateCaloriesKcal(5000, 15.0)
        assertTrue("Expected realistic cycling kcal (100..200), got $kcal", kcal in 100..200)
        assertEquals(650, BicycleMetricsHelper.estimateCo2SavedGrams(5000))

        // 要約フォーマット
        val summary = BicycleMetricsHelper.formatBikeRouteSummary(BicycleRouteProfile.SAFE_BACKSTREET, 5000)
        assertTrue(summary.contains("安全"))
        assertTrue(summary.contains("kcal"))
        assertTrue(summary.contains("CO2"))
    }

    @Test
    fun pacePresetCyclesCleanly() {
        assertEquals(BicyclePacePreset.STANDARD, BicyclePacePreset.RELAXED.next())
        assertEquals(BicyclePacePreset.SPORT, BicyclePacePreset.STANDARD.next())
        assertEquals(BicyclePacePreset.RELAXED, BicyclePacePreset.SPORT.next())
    }

    @Test
    fun formatsBicycleDistanceAndResolvesProfile() {
        assertEquals("450 m", formatBicycleDistance(450))
        assertEquals("1.0 km", formatBicycleDistance(1000))
        assertEquals("3.5 km", formatBicycleDistance(3500))

        val now = java.time.LocalDateTime.of(2026, 11, 22, 10, 0)
        val fastItin = Itinerary(
            legs = emptyList(),
            departure = now,
            arrival = now.plusMinutes(15),
            transfers = 0,
            fare = 0,
            knownFare = 0,
            routeKey = "bike_direct_fast_main_road"
        )
        val safeItin = fastItin.copy(routeKey = "bike_direct_safe_backstreet")
        val balancedItin = fastItin.copy(routeKey = "bike_direct_balanced")

        assertEquals(BicycleRouteProfile.FAST_MAIN_ROAD, resolveBicycleProfile(fastItin))
        assertEquals(BicycleRouteProfile.SAFE_BACKSTREET, resolveBicycleProfile(safeItin))
        assertEquals(BicycleRouteProfile.BALANCED, resolveBicycleProfile(balancedItin))
    }

    @Test
    fun computesElevationProfileAndRoadEnvironments() {
        // 起伏プロファイル計算（平坦区間 -> 急坂 -> 下り）
        val elevations = listOf(40.0, 42.0, 50.0, 62.0, 74.0, 60.0)
        val segDists = listOf(150, 150, 150, 150, 200)
        val profile = OfflineElevationEngine.computeElevationProfile(elevations, segDists)!!

        assertTrue("Expected ascent >= 25m, got ${profile.totalAscentMeters}", profile.totalAscentMeters >= 25)
        assertTrue("Expected descent >= 8m, got ${profile.totalDescentMeters}", profile.totalDescentMeters >= 8)
        assertTrue("Expected max grade >= 5.0%, got ${profile.maxGradePercent}", profile.maxGradePercent >= 5.0)
        assertEquals("坂道あり", profile.difficultyLabel)
        assertEquals(6, profile.samples.size)

        // 道路種別マッピング（生活道路・自転車道・細街路・階段）
        assertEquals(RoadEnvironmentType.MAJOR_ROAD, RoadEnvironmentType.fromRoadClass(1))
        assertEquals(RoadEnvironmentType.CYCLEWAY, RoadEnvironmentType.fromRoadClass(3))
        assertEquals(RoadEnvironmentType.RESIDENTIAL, RoadEnvironmentType.fromRoadClass(4))
        assertEquals(RoadEnvironmentType.PEDESTRIAN_GREENWAY, RoadEnvironmentType.fromRoadClass(5))
        assertEquals(RoadEnvironmentType.NARROW_ALLEY, RoadEnvironmentType.fromRoadClass(6))
        assertEquals(RoadEnvironmentType.STAIRS, RoadEnvironmentType.fromRoadClass(8))

        // 標識表示テキスト
        val stopSign = BicycleRoadSign(BicycleRoadSignKind.STOP_SIGN)
        assertEquals("🛑 一時停止注意", stopSign.displayText)
        val crossingSign = BicycleRoadSign(BicycleRoadSignKind.LEVEL_CROSSING, "西国分寺踏切")
        assertEquals("🚂 西国分寺踏切", crossingSign.displayText)
    }
}
