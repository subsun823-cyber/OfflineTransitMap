package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class CommuterFeaturesTest {

    @Test
    fun recommendedCarSummary_returnsGuidanceForTrainAndNullForBusAndWalk() {
        val dep = LocalDateTime.of(2026, 12, 6, 8, 10)
        val arr = LocalDateTime.of(2026, 12, 6, 8, 35)
        val trainLeg = RouteLeg(
            isWalk = false,
            fromName = "高尾",
            toName = "新宿",
            lineName = "中央線快速",
            operatorLabel = "JR東日本",
            trainType = "快速",
            depTime = dep,
            arrTime = arr,
            intermediateStops = listOf("高尾", "西八王子", "八王子", "立川", "新宿"),
            stopArrMinutes = listOf(490, 494, 498, 508, 515)
        )
        val transferSummary = buildRecommendedCarSummaryForLeg(trainLeg, nextTransitLineName = "山手線")
        assertNotNull(transferSummary)
        assertTrue(transferSummary!!.contains("乗換推奨"))
        assertTrue(transferSummary.contains("号車"))

        val alightSummary = buildRecommendedCarSummaryForLeg(trainLeg, nextTransitLineName = null)
        assertNotNull(alightSummary)
        assertTrue(alightSummary!!.contains("降車推奨"))
        assertTrue(alightSummary.contains("号車"))

        val busLeg = RouteLeg(
            isWalk = false,
            fromName = "高尾駅北口",
            toName = "霊園正門",
            lineName = "西東京バス [霊園01]",
            operatorLabel = "西東京バス",
            depTime = dep,
            arrTime = arr
        )
        assertNull(buildRecommendedCarSummaryForLeg(busLeg, nextTransitLineName = "中央線"))

        val walkLeg = RouteLeg(
            isWalk = true,
            fromName = "新宿",
            toName = "東京都庁",
            walkMinutes = 8,
            walkMeters = 600
        )
        assertNull(buildRecommendedCarSummaryForLeg(walkLeg, nextTransitLineName = null))
    }

    @Test
    fun intermediateStopRows_returnsExactMidStopsWithTimesAndLinearFallback() {
        val dep = LocalDateTime.of(2026, 12, 6, 8, 0)
        val arr = LocalDateTime.of(2026, 12, 6, 8, 20)
        val legWithArrMin = RouteLeg(
            isWalk = false,
            fromName = "高尾",
            toName = "立川",
            lineName = "中央線快速",
            depTime = dep,
            arrTime = arr,
            intermediateStops = listOf("高尾", "西八王子", "八王子", "豊田", "日野", "立川"),
            stopArrMinutes = listOf(480, 484, 488, 493, 496, 500)
        )
        val rows = buildIntermediateStopRows(legWithArrMin)
        assertEquals(4, rows.size)
        assertEquals("西八王子" to "8:04", rows[0])
        assertEquals("八王子" to "8:08", rows[1])
        assertEquals("豊田" to "8:13", rows[2])
        assertEquals("日野" to "8:16", rows[3])

        // stopArrMinutes が無い場合でも出発・到着時刻から線形補間した時刻を返す
        val legFallback = legWithArrMin.copy(stopArrMinutes = emptyList())
        val fallbackRows = buildIntermediateStopRows(legFallback)
        assertEquals(4, fallbackRows.size)
        assertEquals("西八王子" to "8:04", fallbackRows[0])
        assertEquals("日野" to "8:16", fallbackRows[3])

        // 途中駅なし（2駅のみ）なら空リスト
        val directLeg = legWithArrMin.copy(
            intermediateStops = listOf("高尾", "西八王子"),
            stopArrMinutes = listOf(480, 484)
        )
        assertTrue(buildIntermediateStopRows(directLeg).isEmpty())
    }

    @Test
    fun metroServiceStatusBoard_sortsBySeverityExcludesLongTermDisasterAndIncludesBus() {
        val now = LocalDateTime.of(2026, 12, 6, 9, 15)
        val epoch = 1765000000L
        val jrStatuses = listOf(
            JrEastRealtimeManager.PublicLineStatus(
                lineNameJa = "山手線",
                statusKind = "normal",
                statusLabel = "平常運転",
                noteText = "平常通り運転しています。",
                fetchedEpochSec = epoch
            ),
            JrEastRealtimeManager.PublicLineStatus(
                lineNameJa = "中央線快速",
                statusKind = "delay",
                statusLabel = "遅延",
                noteText = "新宿駅での安全確認の影響で遅れが出ています。",
                fetchedEpochSec = epoch
            ),
            JrEastRealtimeManager.PublicLineStatus(
                lineNameJa = "米坂線",
                statusKind = "suspend",
                statusLabel = "運転見合わせ",
                noteText = "豪雨災害の影響で今泉〜坂町駅間は運転を見合わせ、バス代行輸送を行っています。",
                fetchedEpochSec = epoch
            ),
            JrEastRealtimeManager.PublicLineStatus(
                lineNameJa = "埼京線",
                statusKind = "suspend",
                statusLabel = "運転見合わせ",
                noteText = "人身事故の影響で運転を見合わせています。",
                fetchedEpochSec = epoch
            )
        )
        val privateStatuses = listOf(
            OdptPrivateRailRealtimeManager.PrivateTrainInfoEntry(
                operatorId = "odpt.Operator:Keio",
                railwayId = "odpt.Railway:Keio.Keio",
                lineNameJa = "京王線",
                statusTextJa = "平常通り運転しています。",
                statusKind = "normal",
                updatedEpochSec = epoch,
                validUntilEpochSec = epoch + 600
            ),
            OdptPrivateRailRealtimeManager.PrivateTrainInfoEntry(
                operatorId = "odpt.Operator:TokyoMetro",
                railwayId = "odpt.Railway:TokyoMetro.Marunouchi",
                lineNameJa = "丸ノ内線",
                statusTextJa = "列車遅延のお知らせがあります。",
                statusKind = "info",
                updatedEpochSec = epoch,
                validUntilEpochSec = epoch + 600
            )
        )

        val snap = buildMetroServiceStatusBoard(
            jrStatuses = jrStatuses,
            privateStatuses = privateStatuses,
            busActiveCount = 24,
            busDelayedCount = 4,
            now = now
        )

        assertTrue(snap.hasLiveFeed)
        assertEquals("09:15現在", snap.updatedTimeLabel)
        // 米坂線は長期被災フィルタで除外される
        assertFalse(snap.items.any { it.lineName.contains("米坂") })
        // 見合わせ1 (埼京線), 遅延2 (中央線快速 + 西東京バス), お知らせ1 (丸ノ内線), 平常2 (山手線, 京王線)
        assertEquals(1, snap.suspendedCount)
        assertEquals(2, snap.delayedCount)
        assertEquals(1, snap.infoCount)
        assertEquals(2, snap.normalCount)
        assertEquals(3, snap.disruptionCount)

        // 重大度ソート順: suspend -> delay -> info -> normal
        assertEquals("埼京線", snap.items[0].lineName)
        assertEquals("suspend", snap.items[0].statusKind)
        assertEquals("delay", snap.items[1].statusKind)
        assertEquals("delay", snap.items[2].statusKind)
        assertEquals("info", snap.items[3].statusKind)
        assertEquals("normal", snap.items[4].statusKind)

        // 路線フォーカス座標解決
        val (chuoCoord, chuoName) = resolveLineFocusCoordinate("中央線快速")
        assertEquals("立川駅", chuoName)
        assertTrue(chuoCoord.first in 35.6..35.8)
    }

    @Test
    fun navRecoveryOrigins_includesCurrentLocationAndNextStop() {
        val now = LocalDateTime.of(2026, 12, 6, 8, 5)
        val leg = RouteLeg(
            isWalk = false,
            fromName = "高尾",
            toName = "立川",
            lineName = "中央線快速",
            depTime = now.minusMinutes(2),
            arrTime = now.plusMinutes(18),
            intermediateStops = listOf("高尾", "西八王子", "八王子", "立川"),
            stopCoords = listOf(
                35.6421 to 139.2823,
                35.6565 to 139.3125,
                35.6556 to 139.3389,
                35.6980 to 139.4138
            )
        )
        val itin = Itinerary(
            legs = listOf(leg),
            departure = now.minusMinutes(2),
            arrival = now.plusMinutes(18),
            transfers = 0,
            fare = 320,
            knownFare = 320,
            routeKey = "test_chuo_recovery"
        )

        val origins = buildNavRecoveryOrigins(
            currentItinerary = itin,
            currentLocation = null,
            fallbackLatLon = 35.6490 to 139.2970,
            now = now
        )
        assertEquals(2, origins.size)
        assertEquals("現在地から", origins[0].label)
        assertTrue(origins[1].label.startsWith("次駅（"))
        assertEquals("西八王子", origins[1].waypoint.name)
    }
}
