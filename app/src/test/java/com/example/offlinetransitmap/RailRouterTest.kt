package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.acos

class RailRouterTest {

    @Test
    fun extractLineTokens_normalizesChuoAndRapidNames() {
        val tokens = RailRouter.extractLineTokens("JR中央線快速", "JR東日本")
        assertTrue(tokens.contains("中央線"))
        assertTrue(tokens.contains("中央本線"))
        assertTrue(tokens.contains("中央緩行"))
        assertTrue(tokens.contains("中央"))
    }

    @Test
    fun trimEndpointsToStations_removesStartAndEndOvershootSpikes() {
        // 駅A (35.6500, 139.3000) -> 駅B (35.6500, 139.3200) の直線線路で
        // 線路ノードが始端より手前 (139.2970) や終端より先 (139.3230) に突き出ているケース
        val rawRail = listOf(
            Pair(35.6500, 139.2970), // 駅Aの270m手前（オーバーシュート）
            Pair(35.6500, 139.3050),
            Pair(35.6500, 139.3150),
            Pair(35.6500, 139.3230)  // 駅Bの270m先（オーバーシュート）
        )
        val p1 = Pair(35.6500, 139.3000)
        val p2 = Pair(35.6500, 139.3200)

        val trimmed = RailRouter.trimEndpointsToStations(rawRail, p1, p2)
        val len = RailRouter.polylineLengthMeters(trimmed)
        val direct = calcDistanceMeters(p1.first, p1.second, p2.first, p2.second)

        assertTrue("Trimmed length ($len) should match direct ($direct) without overshoot", kotlin.math.abs(len - direct) < 25)
        assertEquals(p1.second, trimmed.first().second, 0.0002)
        assertEquals(p2.second, trimmed.last().second, 0.0002)
    }

    @Test
    fun sanitizeRailPolyline_removesHairpinAndZBacktrackSpikes() {
        // タイル境界の70m Z字往復（進行 -> 70m逆行 -> 再進行）を含むポリライン
        val buggy = listOf(
            Pair(35.6500, 139.3000),
            Pair(35.6500, 139.3050),
            Pair(35.6500, 139.3054), // タイル境界 +35m 突き出し
            Pair(35.6500, 139.3046), // 70m 逆行（180°折り返し）
            Pair(35.6500, 139.3100),
            Pair(35.6500, 139.3150)
        )

        val cleaned = RailRouter.sanitizeRailPolyline(buggy)
        val direct = calcDistanceMeters(35.6500, 139.3000, 35.6500, 139.3150)
        val cleanedLen = RailRouter.polylineLengthMeters(cleaned)

        assertTrue("Sanitized length ($cleanedLen) should match direct ($direct)", kotlin.math.abs(cleanedLen - direct) < 20)

        // 115°以上の急折り返しがゼロであること
        for (i in 1 until cleaned.size - 1) {
            val v1 = RailRouter.unitVectorMeters(cleaned[i - 1].first, cleaned[i - 1].second, cleaned[i].first, cleaned[i].second)!!
            val v2 = RailRouter.unitVectorMeters(cleaned[i].first, cleaned[i].second, cleaned[i + 1].first, cleaned[i + 1].second)!!
            val cosA = (v1.first * v2.first + v1.second * v2.second).coerceIn(-1.0, 1.0)
            val deg = Math.toDegrees(acos(cosA))
            assertTrue("No hairpin reversal should remain (found $deg deg at $i)", deg < 115.0)
        }
    }
}
