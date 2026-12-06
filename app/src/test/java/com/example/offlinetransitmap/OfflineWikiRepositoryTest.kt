package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineWikiRepositoryTest {

    @Test
    fun normalizeTitle_stripsParenthesesAndPunctuation() {
        assertEquals("高尾駅", OfflineWikiRepository.normalizeTitle("高尾駅 (東京都)"))
        assertEquals("東京スカイツリー", OfflineWikiRepository.normalizeTitle("東京・スカイツリー"))
        assertEquals("iias高尾", OfflineWikiRepository.normalizeTitle("ｉｉａｓ　高尾"))
    }

    @Test
    fun candidateNormalizedNames_generatesStationAndOrgPrefixVariants() {
        val names = OfflineWikiRepository.candidateNormalizedNames("都立小宮公園")
        assertTrue(names.contains("都立小宮公園"))
        assertTrue(names.contains("小宮公園"))

        val stationNames = OfflineWikiRepository.candidateNormalizedNames("JR八王子駅")
        assertTrue(stationNames.contains("八王子駅"))
        assertTrue(stationNames.contains("八王子"))
    }

    @Test
    fun isGenericOrAddressTitle_detectsGenericAndAddresses() {
        assertTrue(OfflineWikiRepository.isGenericOrAddressTitle("目的地を設定しました"))
        assertTrue(OfflineWikiRepository.isGenericOrAddressTitle("八王子市高尾町12-3"))
        assertTrue(OfflineWikiRepository.isGenericOrAddressTitle("高尾駅付近"))
        assertFalse(OfflineWikiRepository.isGenericOrAddressTitle("高尾山"))
        assertFalse(OfflineWikiRepository.isGenericOrAddressTitle("浅草寺"))
    }

    @Test
    fun trimSummary_cutsCleanlyAtJapanesePeriod() {
        val longText = "高尾山は東京都八王子市にある標高599メートルの山である。明治の森高尾国定公園に指定されている。" +
            "年間を通じて多くの登山客や観光客が訪れ、ケーブルカーやリフトを利用して中腹まで登ることができる。" +
            "山頂からは天候に恵まれれば富士山や丹沢山地、関東平野を一望できるほか、薬王院への参拝客も多いことで知られている。" +
            "ミシュラン・グリーンガイド・ジャポンでも三つ星を獲得した日本有数の観光名所となっている。"
        val trimmed = OfflineWikiRepository.trimSummary(longText, maxChars = 160)
        assertTrue(trimmed.length <= 160)
        assertTrue("句点で綺麗に終わること: $trimmed", trimmed.endsWith("。"))
    }

    @Test
    fun pickBestMatch_matchesNearbyExactAndRejectsDistantHomonym() {
        val takaoLocal = WikiSpotSummary(
            pageId = 1L,
            title = "高尾山",
            summary = "東京都八王子市にある標高599mの山。",
            lat = 35.6251,
            lon = 139.2437,
            category = "mountain"
        )
        val takaoFar = WikiSpotSummary(
            pageId = 2L,
            title = "高尾山",
            summary = "遠方の同名山。",
            lat = 35.0000,
            lon = 135.7000,
            category = "mountain"
        )

        val matched = OfflineWikiRepository.pickBestMatch(
            queryTitle = "高尾山",
            lat = 35.6320,
            lon = 139.2600,
            candidates = listOf(takaoFar, takaoLocal)
        )
        assertNotNull(matched)
        assertEquals(1L, matched?.pageId)

        val rejected = OfflineWikiRepository.pickBestMatch(
            queryTitle = "高尾山",
            lat = 35.6895,
            lon = 139.6917, // 新宿（約40km離れている）
            candidates = listOf(takaoLocal)
        )
        assertNull(rejected)
    }

    @Test
    fun pickBestMatch_genericTitleOnlyMatchesWithin90Meters() {
        val sensoji = WikiSpotSummary(
            pageId = 10L,
            title = "浅草寺",
            summary = "東京都台東区浅草二丁目にある都内最古の寺。",
            lat = 35.7148,
            lon = 139.7967,
            category = "landmark"
        )

        // 30m以内なら汎用地点タップでも表示
        val near = OfflineWikiRepository.pickBestMatch(
            queryTitle = "目的地を設定しました",
            lat = 35.7150,
            lon = 139.7968,
            candidates = listOf(sensoji)
        )
        assertNotNull(near)

        // 200m離れていれば汎用地点タップでは誤爆させない
        val far = OfflineWikiRepository.pickBestMatch(
            queryTitle = "台東区浅草2丁目",
            lat = 35.7168,
            lon = 139.7967,
            candidates = listOf(sensoji)
        )
        assertNull(far)
    }

    @Test
    fun tokaiAndChuoPrefixesAndBundledDbAssetExist() {
        val jrCentral = OfflineWikiRepository.candidateNormalizedNames("JR東海静岡駅")
        assertTrue(jrCentral.contains("静岡駅"))
        assertTrue(jrCentral.contains("静岡"))

        val yamanashiMuseum = OfflineWikiRepository.candidateNormalizedNames("山梨県立美術館")
        assertTrue(yamanashiMuseum.contains("山梨県立美術館"))
        assertTrue(yamanashiMuseum.contains("美術館"))

        val bundled = listOf(
            java.io.File("src/main/assets/bootstrap/wiki_spots.db"),
            java.io.File("app/src/main/assets/bootstrap/wiki_spots.db")
        ).firstOrNull { it.isFile }
        assertNotNull("Bundled wiki_spots.db should exist", bundled)
        assertTrue("Expanded wiki_spots.db (Kanto+Tokai+Chuo) should be > 3MB", bundled!!.length() > 3_000_000L)
    }
}
