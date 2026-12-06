package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class BusLcdMonitorTest {

    @Test
    fun busTransitLegDetectionCoversMajorKantoOperatorsAndExcludesTrains() {
        assertTrue(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "八王子駅北口", toName = "恩方ターミナル", operatorLabel = "西東京バス", lineName = "陣04")))
        assertTrue(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "新宿駅西口", toName = "中野車庫", operatorLabel = "京王バス", lineName = "宿45")))
        assertTrue(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "渋谷駅前", toName = "新橋駅前", operatorLabel = "都営バス", lineName = "都01")))
        assertTrue(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "町田バスセンター", toName = "橋本駅", operatorLabel = "神奈川中央交通", lineName = "町30")))
        assertFalse(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "高尾", toName = "新宿", operatorLabel = "JR東日本", lineName = "中央線快速")))
        assertFalse(isBusTransitLeg(RouteLeg(isWalk = true, fromName = "A", toName = "B", operatorLabel = "", lineName = "徒歩")))
        assertFalse(isBusTransitLeg(RouteLeg(isWalk = false, fromName = "A", toName = "B", operatorLabel = "", lineName = "自転車")))
    }

    @Test
    fun forwardSegmentProjectionAdvancesPastPassedStops() {
        // 停留所A(0,0) → 停留所B(0, 0.01) → 停留所C(0, 0.02)
        // Bを通過した直後（Bから少しC寄り: 0.012）では、B→C区間(t=0.2)に射影されBに逆戻りしない
        val (tAB, distAB) = projectPointOnBusSegment(35.65, 139.312, 35.65, 139.300, 35.65, 139.310)
        val (tBC, distBC) = projectPointOnBusSegment(35.65, 139.312, 35.65, 139.310, 35.65, 139.320)
        assertTrue("Point past B should project closer to BC ($distBC m) than AB ($distAB m)", distBC < distAB)
        assertEquals(1.0f, tAB, 0.01f)
        assertEquals(0.2f, tBC, 0.02f)
    }

    @Test
    fun busScheduleProgressAndOneStopBeforeAlightAlertWorkAccurately() {
        val dep = LocalDateTime.of(2026, 12, 6, 12, 0)
        val stops = listOf("八王子駅北口", "追分", "楢原町", "川原宿", "恩方ターミナル")
        val mins = listOf(0, 5, 10, 15, 20)
        val leg = RouteLeg(
            isWalk = false,
            fromName = "八王子駅北口",
            toName = "川原宿", // 終点の1つ手前で降車
            depTime = dep,
            arrTime = dep.plusMinutes(15),
            operatorLabel = "西東京バス",
            lineName = "西東京バス 陣04",
            headsign = "恩方ターミナル",
            platform = "9番のりば",
            fare = 380,
            intermediateStops = stops.take(4),
            stopArrMinutes = mins.take(4),
            tripRemainingStops = stops,
            tripRemainingMinutes = mins
        )

        // 出発2分後（八王子駅北口→追分を走行中）：次は追分、降車(川原宿)まであと3停
        val early = resolveBusMonitorState(leg, location = null, now = dep.plusMinutes(2), isRiding = true)
        assertEquals("陣04", early.routeNumber)
        assertEquals("追分", early.nextStopName)
        assertEquals(3, early.stopsUntilAlight)
        assertFalse(early.isAlightNext)
        assertEquals(BusLcdPhase.RUNNING_BETWEEN_STOPS, early.phase)

        // 出発12分後（楢原町を通過し、次が降車停留所「川原宿」）：isAlightNext=true で降車ブザー案内対象
        val beforeAlight = resolveBusMonitorState(leg, location = null, now = dep.plusMinutes(12), isRiding = true)
        assertEquals("川原宿", beforeAlight.nextStopName)
        assertEquals(1, beforeAlight.stopsUntilAlight)
        assertTrue(beforeAlight.isAlightNext)
        assertEquals(380, beforeAlight.icFareYen)
        assertFalse(beforeAlight.isFlatFare)
        assertTrue(beforeAlight.fareZones.any { it.isUserBoardingZone && it.icFareYen == 380 })
    }

    @Test
    fun flatFareVsZoneFareAndPageCycleBehaveCorrectly() {
        val toeiTheme = resolveBusOperatorTheme("都営バス", "都01", 0L)
        val (toeiFlat, toeiZones) = buildBusFareZones(210, toeiTheme, totalStops = 12, currentStopIdx = 4)
        assertTrue(toeiFlat)
        assertEquals(1, toeiZones.size)
        assertEquals(210, toeiZones.first().icFareYen)

        val ntbTheme = resolveBusOperatorTheme("西東京バス", "陣04", 0L)
        val (ntbFlat, ntbZones) = buildBusFareZones(450, ntbTheme, totalStops = 10, currentStopIdx = 5)
        assertFalse(ntbFlat)
        assertEquals(6, ntbZones.size)
        assertEquals(450, ntbZones.first().icFareYen)

        // 0ms直後は必ず次停留所・路線図（ROUTE_STOPS）から開始
        assertEquals(BusLcdPage.ROUTE_STOPS, resolveBusLcdPage(0L, isAlightNext = false))
        assertEquals(BusLcdPage.FARE_TABLE, resolveBusLcdPage(9_000L, isAlightNext = false))
        assertEquals(BusLcdPage.ROUTE_INFO, resolveBusLcdPage(14_000L, isAlightNext = false))
        // 次が降車停留所のときは路線図を10秒間優先保持
        assertEquals(BusLcdPage.ROUTE_STOPS, resolveBusLcdPage(9_000L, isAlightNext = true))
        assertEquals(BusLcdPage.FARE_TABLE, resolveBusLcdPage(11_000L, isAlightNext = true))
    }
}
