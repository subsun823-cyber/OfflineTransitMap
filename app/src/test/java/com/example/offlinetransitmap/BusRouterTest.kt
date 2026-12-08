package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BusRouterTest {

    @Test
    fun testIsBusTransitLegRecognizesAllNishiTokyoAndCommunityBuses() {
        assertTrue(BusRouter.isBusTransitLeg("陣04 恩方ターミナル行", "西東京バス"))
        assertTrue(BusRouter.isBusTransitLeg("西コース", "はむらん"))
        assertTrue(BusRouter.isBusTransitLeg("ひのでちゃん", "ぐるりーんひのでちゃん"))
        assertTrue(BusRouter.isBusTransitLeg("北部コース", "はちバス"))
        assertTrue(BusRouter.isBusTransitLeg("循環", "るのバス"))
        assertTrue(BusRouter.isBusTransitLeg("調39", "京王バス"))
        assertTrue(BusRouter.isBusTransitLeg("橋01", "神奈中バス"))
        assertTrue(BusRouter.isBusTransitLeg("川越01", "東武バス"))
        assertTrue(BusRouter.isBusTransitLeg("任意路線", "事業者", routeId = "NT_12345"))

        // 鉄道路線は誤判定しないこと
        assertFalse(BusRouter.isBusTransitLeg("JR中央線", "JR東日本"))
        assertFalse(BusRouter.isBusTransitLeg("京王線", "京王電鉄"))
        assertFalse(BusRouter.isBusTransitLeg("青梅線", "JR東日本"))
    }

    @Test
    fun testComputeBusEdgeCostFactorPrefersOsmBusRoutesAndCorrectOneway() {
        val busRouteFwd = BusRouter.computeBusEdgeCostFactor(roadClass = 2, isBusRoute = true, orientedOneway = 1)
        val busRouteRev = BusRouter.computeBusEdgeCostFactor(roadClass = 2, isBusRoute = true, orientedOneway = -1)
        val primary = BusRouter.computeBusEdgeCostFactor(roadClass = 1, isBusRoute = false, orientedOneway = 0)
        val secondary = BusRouter.computeBusEdgeCostFactor(roadClass = 2, isBusRoute = false, orientedOneway = 0)
        val residential = BusRouter.computeBusEdgeCostFactor(roadClass = 4, isBusRoute = false, orientedOneway = 0)
        val service = BusRouter.computeBusEdgeCostFactor(roadClass = 5, isBusRoute = false, orientedOneway = 0)

        assertTrue("OSM route=bus should have lowest cost", busRouteFwd < primary)
        assertTrue("Primary road should beat secondary", primary < secondary)
        assertTrue("Secondary road should beat residential", secondary < residential)
        assertTrue("Residential should beat service rotary", residential < service)
        assertTrue("Reverse oneway should incur gentle penalty", busRouteRev > busRouteFwd)
        assertEquals(0.65 * 1.35, busRouteRev, 0.001)
    }

    @Test
    fun testResolveOperatorBucketRecognizesCommunityBusesAsOpBus() {
        assertEquals(OP_BUS, resolveOperatorBucket("NT_HAMURAN_1", "はむらん", "西コース"))
        assertEquals(OP_BUS, resolveOperatorBucket("NT_HINODE_1", "ぐるりーんひのでちゃん", "循環"))
        assertEquals(OP_BUS, resolveOperatorBucket("NT_HACHI_1", "はちバス", "西部コース"))
        assertEquals(OP_BUS, resolveOperatorBucket("NT_RUNO_1", "るのバス", "循環"))
        assertEquals(OP_JR, resolveOperatorBucket("JR_Chuo", "JR東日本", "JR中央線"))
    }
}
