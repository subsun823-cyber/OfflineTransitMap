package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineToolkitTest {

    @Test
    fun encodesAndDecodesOfflineMemoPinsRoundTrip() {
        val pin1 = OfflineMemoPin(
            id = "memo_1",
            title = "南口駐輪場",
            emoji = "🚲",
            memo = "2階Aブロック",
            addressHint = "東京都国分寺市南町三丁目 付近",
            lat = 35.6993,
            lon = 139.4803,
            savedAtText = "11/23 11:45"
        )
        val pin2 = OfflineMemoPin(
            id = "memo_2",
            title = "多摩川撮影ポイント",
            emoji = "📷",
            memo = "午前順光",
            addressHint = "日野市 付近",
            lat = 35.6789,
            lon = 139.3945,
            savedAtText = "11/23 11:50"
        )
        val encoded = OfflineToolkitRepository.encodePins(listOf(pin1, pin2))
        val decoded = OfflineToolkitRepository.decodePins(encoded)

        assertEquals(2, decoded.size)
        assertEquals(pin1, decoded[0])
        assertEquals(pin2, decoded[1])
    }

    @Test
    fun classifiesTerrainFromElevationAccurately() {
        assertTrue(OfflineToolkitRepository.classifyTerrainFromElevation(3.5).contains("低地"))
        assertTrue(OfflineToolkitRepository.classifyTerrainFromElevation(42.0).contains("台地"))
        assertTrue(OfflineToolkitRepository.classifyTerrainFromElevation(110.0).contains("高台"))
        assertTrue(OfflineToolkitRepository.classifyTerrainFromElevation(550.0).contains("山地"))
    }

    @Test
    fun resolvesAllMajorPoiGenreKeywords() {
        assertEquals("family_restaurant", PoiDatabase.resolveKindFilter("ファミレス"))
        assertEquals("family_restaurant", PoiDatabase.resolveKindFilter("ファミリーレストラン"))
        assertTrue(PoiDatabase.buildKindWhereClause("family_restaurant").contains("ガスト"))
        assertTrue(PoiDatabase.buildKindWhereClause("family_restaurant").contains("サイゼリヤ"))

        assertEquals("convenience", PoiDatabase.resolveKindFilter("コンビニ"))
        assertEquals("bank", PoiDatabase.resolveKindFilter("銀行"))
        assertEquals("fuel", PoiDatabase.resolveKindFilter("ガソリンスタンド"))
        assertEquals("hotel", PoiDatabase.resolveKindFilter("ホテル"))
        assertEquals("bakery", PoiDatabase.resolveKindFilter("パン屋"))
        assertEquals("books", PoiDatabase.resolveKindFilter("本屋"))
        assertEquals("library", PoiDatabase.resolveKindFilter("図書館"))
        assertEquals("public_bath", PoiDatabase.resolveKindFilter("銭湯"))
        assertEquals("electronics", PoiDatabase.resolveKindFilter("家電"))
        assertEquals("doityourself", PoiDatabase.resolveKindFilter("ホームセンター"))
        assertEquals("variety_store", PoiDatabase.resolveKindFilter("100均"))
        assertEquals("fitness", PoiDatabase.resolveKindFilter("ジム"))
        assertEquals("parking", PoiDatabase.resolveKindFilter("駐車場"))
        assertEquals("bicycle_rental", PoiDatabase.resolveKindFilter("シェアサイクル"))
    }
}
