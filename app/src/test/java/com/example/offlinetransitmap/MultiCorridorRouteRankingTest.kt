package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class MultiCorridorRouteRankingTest {

    private fun makeTransitItin(
        routeKey: String,
        lineName: String,
        operatorLabel: String,
        depMin: Long,
        arrMin: Long,
        transfers: Int,
        fare: Int
    ): Itinerary {
        val base = LocalDateTime.of(2026, 12, 5, 14, 0)
        return Itinerary(
            legs = listOf(
                RouteLeg(
                    isWalk = false,
                    fromName = "高尾",
                    toName = "新宿",
                    depTime = base.plusMinutes(depMin),
                    arrTime = base.plusMinutes(arrMin),
                    operatorLabel = operatorLabel,
                    lineName = lineName
                )
            ),
            departure = base.plusMinutes(depMin),
            arrival = base.plusMinutes(arrMin),
            transfers = transfers,
            fare = fare,
            knownFare = fare,
            routeKey = routeKey
        )
    }

    @Test
    fun operatorBucketsSeparateCompetingRailOperators() {
        assertEquals(OP_JR, resolveOperatorBucket("JR_11", "JR東日本", "中央線快速"))
        assertEquals(OP_KEIO, resolveOperatorBucket("ODPT_KEIO:odpt.Railway:Keio.Takao", "京王電鉄", "京王高尾線"))
        assertEquals(OP_ODAKYU, resolveOperatorBucket("ODPT_ODAKYU:Odawara", "小田急電鉄", "小田原線"))
        assertEquals(OP_TOKYU, resolveOperatorBucket("ODPT_TOKYU:Toyoko", "東急電鉄", "東横線"))
        assertEquals(OP_METRO, resolveOperatorBucket("ODPT_METRO:Marunouchi", "東京メトロ", "丸ノ内線"))
        assertEquals(OP_TOEI, resolveOperatorBucket("ODPT_TOEI:Shinjuku", "東京都交通局", "都営新宿線"))
        assertEquals(OP_BUS, resolveOperatorBucket("NT_10001", "西東京バス", "高尾線"))
    }

    @Test
    fun selectDiverseCandidatesKeepsKeioCheapestAlongsideJrFastestForTakaoToShinjuku() {
        val jrRapid1 = makeTransitItin("jr_chuo_sp", "中央線特快", "JR東日本", 5, 51, transfers = 0, fare = 572)
        val jrRapid2 = makeTransitItin("jr_chuo_rapid", "中央線快速", "JR東日本", 8, 56, transfers = 0, fare = 572)
        val jrLtdExp = makeTransitItin("jr_chuo_ltd", "中央線特急", "JR東日本", 6, 48, transfers = 0, fare = 1332)
        val jrPlusTransfer = makeTransitItin("jr_chuo_sobu", "中央線・総武線", "JR東日本", 7, 57, transfers = 1, fare = 572)
        val keioCheapest = makeTransitItin("keio_takao_main", "京王高尾線", "京王電鉄", 10, 62, transfers = 1, fare = 410)

        val all = listOf(jrRapid1, jrRapid2, jrLtdExp, jrPlusTransfer, keioCheapest)

        // FASTEST でも最安の京王線ルートが必ず候補に残ること
        val fastest = RouteSearcher.selectDiverseCandidates(all, SortMode.FASTEST, maxCount = 5)
        assertEquals("jr_chuo_ltd", fastest.first().routeKey)
        assertTrue("京王線(最安)が候補に含まれること", fastest.any { it.routeKey == "keio_takao_main" })

        // CHEAPEST に切り替えると京王線(410円)が即座に第1候補になること
        val cheapest = RouteSearcher.selectDiverseCandidates(all, SortMode.CHEAPEST, maxCount = 5)
        assertEquals("keio_takao_main", cheapest.first().routeKey)
        assertEquals(410, cheapest.first().fare)

        // FEWEST_TRANSFERS では乗換0回ルートが先頭になること
        val fewest = RouteSearcher.selectDiverseCandidates(all, SortMode.FEWEST_TRANSFERS, maxCount = 5)
        assertEquals(0, fewest.first().transfers)
    }

    @Test
    fun computeCandidateBadgesHighlightsFastestCheapestAndFewestTransfers() {
        val jrFast = makeTransitItin("jr_chuo", "中央線快速", "JR東日本", 5, 51, transfers = 0, fare = 572)
        val keioCheap = makeTransitItin("keio_line", "京王線", "京王電鉄", 8, 60, transfers = 1, fare = 410)
        val badges = RouteSearcher.computeCandidateBadges(listOf(jrFast, keioCheap))

        assertEquals(2, badges.size)
        assertTrue(badges[0].isFastest)
        assertFalse(badges[0].isCheapest)
        assertTrue(badges[0].isFewestTransfers)

        assertFalse(badges[1].isFastest)
        assertTrue(badges[1].isCheapest)
        assertFalse(badges[1].isFewestTransfers)
    }
}
