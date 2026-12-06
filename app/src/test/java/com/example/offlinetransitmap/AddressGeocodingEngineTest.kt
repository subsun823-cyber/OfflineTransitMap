package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressGeocodingEngineTest {

    @Test
    fun detectsAddressQueriesAccurately() {
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("東京都国分寺市南町3-20-3"))
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("八王子市旭町1-1"))
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("新宿区西新宿２丁目８－１"))
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("〒185-0021 東京都国分寺市南町3-20"))
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("日野市多摩平一丁目"))
        assertTrue(AddressGeocodingEngine.isAddressLikeQuery("南町3-20-3"))

        assertFalse(AddressGeocodingEngine.isAddressLikeQuery("東京駅"))
        assertFalse(AddressGeocodingEngine.isAddressLikeQuery("コンビニ"))
        assertFalse(AddressGeocodingEngine.isAddressLikeQuery("スタバ"))
    }

    @Test
    fun parsesJapaneseAddressesAndConvertsChomeToKanji() {
        val p1 = AddressGeocodingEngine.parseAddressQuery("〒185-0021 東京都国分寺市南町３－２０－３")
        assertEquals("東京都", p1.prefecture)
        assertEquals("国分寺市", p1.municipality)
        assertEquals("南町", p1.town)
        assertEquals(3, p1.chomeNumber)
        assertEquals("三丁目", p1.chomeKanji)
        assertEquals("20-3", p1.banchi)

        val p2 = AddressGeocodingEngine.parseAddressQuery("神奈川県横浜市西区高島2丁目16-1")
        assertEquals("神奈川県", p2.prefecture)
        assertEquals("横浜市西区", p2.municipality)
        assertEquals("高島", p2.town)
        assertEquals("二丁目", p2.chomeKanji)
        assertEquals("16-1", p2.banchi)

        val p3 = AddressGeocodingEngine.parseAddressQuery("青梅市二俣尾五丁目")
        assertEquals("青梅市", p3.municipality)
        assertEquals("二俣尾", p3.town)
        assertEquals("五丁目", p3.chomeKanji)
    }
}
