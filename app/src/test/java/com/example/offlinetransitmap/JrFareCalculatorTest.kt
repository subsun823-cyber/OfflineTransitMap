package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JrFareCalculatorTest {

    @Test
    fun testIsJrRoute() {
        assertTrue(JrFareCalculator.isJrRoute("JR_11", "JR東日本"))
        assertTrue(JrFareCalculator.isJrRoute("JR_42", "JR東日本"))
        assertTrue(JrFareCalculator.isJrRoute("jr_sub", "JR"))
        assertTrue(JrFareCalculator.isJrRoute("R_123", "東日本旅客鉄道"))
        assertFalse(JrFareCalculator.isJrRoute("TB_10", "東武鉄道"))
        assertFalse(JrFareCalculator.isJrRoute("SB_01", "西武鉄道"))
        assertFalse(JrFareCalculator.isJrRoute("BUS_01", "西東京バス"))
    }

    @Test
    fun testCalculateFareDenchaTokutei() {
        assertEquals(155, JrFareCalculator.calculateFare(1, isTrunkLine = false))
        assertEquals(155, JrFareCalculator.calculateFare(3, isTrunkLine = false))
        assertEquals(199, JrFareCalculator.calculateFare(4, isTrunkLine = false))
        assertEquals(199, JrFareCalculator.calculateFare(6, isTrunkLine = false))
        assertEquals(209, JrFareCalculator.calculateFare(7, isTrunkLine = false))
        assertEquals(209, JrFareCalculator.calculateFare(10, isTrunkLine = false))
        assertEquals(253, JrFareCalculator.calculateFare(11, isTrunkLine = false))
        assertEquals(253, JrFareCalculator.calculateFare(15, isTrunkLine = false))
        assertEquals(341, JrFareCalculator.calculateFare(16, isTrunkLine = false))
        assertEquals(341, JrFareCalculator.calculateFare(20, isTrunkLine = false))
        assertEquals(429, JrFareCalculator.calculateFare(21, isTrunkLine = false))
        assertEquals(429, JrFareCalculator.calculateFare(25, isTrunkLine = false))
        assertEquals(528, JrFareCalculator.calculateFare(26, isTrunkLine = false))
        assertEquals(528, JrFareCalculator.calculateFare(30, isTrunkLine = false))
        assertEquals(616, JrFareCalculator.calculateFare(31, isTrunkLine = false))
        assertEquals(616, JrFareCalculator.calculateFare(35, isTrunkLine = false))
        assertEquals(792, JrFareCalculator.calculateFare(41, isTrunkLine = false))
        assertEquals(792, JrFareCalculator.calculateFare(45, isTrunkLine = false))
        assertEquals(891, JrFareCalculator.calculateFare(47, isTrunkLine = false))
        assertEquals(1034, JrFareCalculator.calculateFare(55, isTrunkLine = false))
        assertEquals(1221, JrFareCalculator.calculateFare(65, isTrunkLine = false))
    }

    @Test
    fun testCalculateFareYamanoteZone() {
        assertEquals(146, JrFareCalculator.calculateFare(2, isYamanote = true, isTrunkLine = false))
        assertEquals(167, JrFareCalculator.calculateFare(5, isYamanote = true, isTrunkLine = false))
        assertEquals(178, JrFareCalculator.calculateFare(9, isYamanote = true, isTrunkLine = false))
        assertEquals(209, JrFareCalculator.calculateFare(12, isYamanote = true, isTrunkLine = false))
        assertEquals(274, JrFareCalculator.calculateFare(18, isYamanote = true, isTrunkLine = false))
    }

    @Test
    fun testEstimateOperatingKm() {
        val shinjuku = StationEntry("s1", "新宿", "しんじゅく", 35.6909, 139.7003, group = "shinjuku")
        val shibuya = StationEntry("s2", "渋谷", "しぶや", 35.6580, 139.7016, group = "shibuya")
        val km = JrFareCalculator.estimateOperatingKm(listOf(shinjuku, shibuya))
        assertEquals(4, km)

        val fare = JrFareCalculator.calculateFare(km, isYamanote = true, isTrunkLine = false)
        assertEquals(167, fare)
    }
}
