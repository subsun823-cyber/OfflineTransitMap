package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class AppAuditFixesTest {

    @Test
    fun jobanLocalAndRapidTrainsAreNotChargedLimitedExpressSurcharge() {
        assertNull(JrFareCalculator.calculateLimitedExpressSurcharge("上野", "土浦", "JR常磐線 普通"))
        assertNull(JrFareCalculator.calculateLimitedExpressSurcharge("北千住", "取手", "常磐線快速 快速"))
        assertNotNull(JrFareCalculator.calculateLimitedExpressSurcharge("品川", "水戸", "常磐線 特急ひたち"))
        assertNotNull(JrFareCalculator.calculateLimitedExpressSurcharge("上野", "土浦", "ときわ51号"))
    }

    @Test
    fun yamanoteLoopUsesShortestArcDistance() {
        val kmTokyoKanda = JrFareCalculator.resolveKilo("東京", "神田", "山手線")
        assertNotNull(kmTokyoKanda)
        assertTrue("東京〜神田は1.3km前後の最短弧であるべき (actual=$kmTokyoKanda)", kmTokyoKanda!! <= 2.0)

        val kmTokyoUeno = JrFareCalculator.resolveKilo("東京", "上野", "山手線")
        assertNotNull(kmTokyoUeno)
        assertTrue("東京〜上野は3.6km前後の最短弧であるべき (actual=$kmTokyoUeno)", kmTokyoUeno!! <= 4.5)
    }

    @Test
    fun fujiExcursionUsesOtsukiTierPlusFujikyuExtra() {
        val surcharge = JrFareCalculator.calculateLimitedExpressSurcharge("新宿", "河口湖", "特急富士回遊")
        assertNotNull(surcharge)
        // 新宿〜大月 (77.5km -> 100km区分 1,020円) + 富士急行線 600円 = 1,620円
        assertEquals(1620, surcharge!!.reservedSeatFare)
    }

    @Test
    fun deadReckoningDoesNotDeadlockAtStationOrProduceNegativeSpeed() {
        TransitDeadReckoningEngine.reset()
        val start = LocalDateTime.of(2026, 11, 26, 12, 0, 0)
        val leg = RouteLeg(
            isWalk = false,
            fromName = "A駅",
            toName = "C駅",
            depTime = start.minusMinutes(1),
            arrTime = start.plusMinutes(10),
            lineName = "中央線",
            path = listOf(
                Pair(35.6800, 139.7000),
                Pair(35.6800, 139.7100), // 約900m
                Pair(35.6800, 139.7250)  // 約2.25km
            ),
            stopCoords = listOf(
                Pair(35.6800, 139.7000),
                Pair(35.6800, 139.7100),
                Pair(35.6800, 139.7250)
            )
        )
        // 中間駅の手前80mに実GPSを置いてトンネル突入を模擬
        TransitDeadReckoningEngine.onRealGpsCoords(35.6800, 139.7091, 21.0f, 1000L, leg)
        var t = start
        var departedAfterStop = false
        for (i in 0 until 80) {
            t = t.plusSeconds(1)
            TransitDeadReckoningEngine.step(leg, t)
            val st = TransitDeadReckoningEngine.currentState
            assertNotNull(st)
            assertTrue("速度が負にならないこと (actual=${st!!.speedKmh})", st.speedKmh >= 0f)
            if (i >= 45 && st.speedKmh > 5f && st.longitude > 139.7105) {
                departedAfterStop = true
            }
        }
        assertTrue("中間駅停車後にデッドロックせず再発車して前進すること", departedAfterStop)
        TransitDeadReckoningEngine.reset()
    }

    @Test
    fun smartAiDoesNotSplitProperNounsContainingNo() {
        for (properNoun in listOf("江の島", "虎の門病院", "井の頭恩賜公園", "三鷹の森ジブリ美術館")) {
            val analysis = SmartAiPlaceSearchEngine.analyzeQueryOnDevice(properNoun)
            assertFalse("固有名詞「$properNoun」が誤ってエリア×店舗に分解されないこと", analysis.isCompositeAreaTarget)
        }
        val composite = SmartAiPlaceSearchEngine.analyzeQueryOnDevice("八王子のセブンイレブン")
        assertTrue("「八王子のセブンイレブン」は複合検索として解析されること", composite.isCompositeAreaTarget)
        assertEquals("八王子", composite.areaHint)
    }

    @Test
    fun widgetDepartureRowDoesNotDuplicateDestinationSuffix() {
        val now = LocalDateTime.of(2026, 11, 26, 10, 0)
        val dep1 = Departure(
            operatorLabel = "JR東日本",
            lineName = "中央線",
            lineColor = 0xFFFF6600L,
            headsign = "東京行き",
            detail = "1番線",
            time = now.plusMinutes(5),
            platform = "1番線"
        )
        val dep2 = dep1.copy(headsign = "高尾")
        val row1 = TransitStatusWidgetProvider.formatWidgetDepartureRow(dep1, now)
        val row2 = TransitStatusWidgetProvider.formatWidgetDepartureRow(dep2, now)
        assertFalse("「行き行」と重複しないこと: $row1", row1.contains("行き行"))
        assertTrue("末尾に「行」が付くこと: $row2", row2.endsWith("高尾行"))
    }

    @Test
    fun appVersionComparisonHandlesPreReleaseSuffixes() {
        assertTrue(AppUpdateManager.isVersionNewer("1.2.0", "1.2.1-hotfix"))
        assertFalse(AppUpdateManager.isVersionNewer("1.2.1-hotfix", "1.2.1"))
        assertTrue(AppUpdateManager.isVersionNewer("v1.2.1", "v1.3.0"))
    }

    @Test
    fun nishiTokyoBusRecognizesGtfsImportedPrefix() {
        assertTrue(NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute("GTFS_NISHITOKYO_BUS:101", null))
        assertTrue(NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute("NT_101", null))
    }
}
