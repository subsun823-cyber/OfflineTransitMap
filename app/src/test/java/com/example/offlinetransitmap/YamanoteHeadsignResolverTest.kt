package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YamanoteHeadsignResolverTest {

    @Test
    fun resolvesMajorStationsOuterAndInnerLoopFromNextStop() {
        // 新宿: 外回り(次=新大久保) -> 池袋・上野方面 / 内回り(次=代々木) -> 渋谷・品川方面
        assertEquals(
            "池袋・上野方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "新宿", nextStation = "新大久保")
        )
        assertEquals(
            "渋谷・品川方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "新宿", nextStation = "代々木")
        )

        // 渋谷: 外回り(次=原宿) -> 新宿・池袋方面 / 内回り(次=恵比寿) -> 品川・東京方面
        assertEquals(
            "新宿・池袋方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "渋谷", nextStation = "原宿")
        )
        assertEquals(
            "品川・東京方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "渋谷", nextStation = "恵比寿")
        )

        // 東京: 外回り(次=有楽町) -> 品川・渋谷方面 / 内回り(次=神田) -> 上野・池袋方面
        assertEquals(
            "品川・渋谷方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "東京", nextStation = "有楽町")
        )
        assertEquals(
            "上野・池袋方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "東京", nextStation = "神田")
        )

        // 池袋・上野・品川・大崎
        assertEquals(
            "上野・東京方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "池袋", nextStation = "大塚")
        )
        assertEquals(
            "新宿・渋谷方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "池袋", nextStation = "目白")
        )
        assertEquals(
            "東京・品川方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "上野", nextStation = "御徒町")
        )
        assertEquals(
            "池袋・新宿方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "上野", nextStation = "鶯谷")
        )
        assertEquals(
            "渋谷・新宿方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "品川", nextStation = "大崎")
        )
        assertEquals(
            "東京・上野方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "品川", nextStation = "高輪ゲートウェイ")
        )
        assertEquals(
            "渋谷・新宿方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "大崎", nextStation = "五反田")
        )
        assertEquals(
            "品川・東京方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "大崎", nextStation = "品川")
        )
    }

    @Test
    fun preservesGenuineNonOsakiTerminatingTrainsAndOtherLines() {
        assertEquals(
            "池袋",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "池袋", "新宿", nextStation = "新大久保")
        )
        assertEquals(
            "品川",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "品川", "東京", nextStation = "有楽町")
        )
        // 埼京線の大崎行きは実際に大崎終点なので書き換えない
        assertEquals(
            "大崎",
            YamanoteHeadsignResolver.resolveHeadsign("埼京線", "JR_SA", "大崎", "新宿", nextStation = "渋谷")
        )
    }

    @Test
    fun fallsBackToTripIdTrainNumberParityWhenNextStopUnknown() {
        assertEquals(
            "池袋・上野方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "新宿", nextStation = null, tripIdOrTrainNo = "JR_4200401G")
        )
        assertEquals(
            "渋谷・品川方面",
            YamanoteHeadsignResolver.resolveHeadsign("山手線", "JR_42", "大崎", "新宿", nextStation = null, tripIdOrTrainNo = "JR_4210400G")
        )
    }

    @Test
    fun formattersNeverAppendDuplicateSuffixes() {
        assertEquals("渋谷・新宿方面", YamanoteHeadsignResolver.formatHeadsignForDisplay("渋谷・新宿方面"))
        assertEquals("渋谷・新宿方面", YamanoteHeadsignResolver.formatHeadsignForDisplay("渋谷・新宿方面", shortSuffix = true))
        assertEquals("池袋行き", YamanoteHeadsignResolver.formatHeadsignForDisplay("池袋"))
        assertEquals("池袋行", YamanoteHeadsignResolver.formatHeadsignForDisplay("池袋", shortSuffix = true))

        assertEquals("山手線 · 渋谷・新宿方面", YamanoteHeadsignResolver.formatDirectionFilterLabel("山手線", "渋谷・新宿方面"))
        assertEquals("中央線 · 高尾方面", YamanoteHeadsignResolver.formatDirectionFilterLabel("中央線", "高尾"))
    }

    @Test
    fun aspectReadingsAndPlatformsMatchJrEast() {
        assertEquals("いけぶくろ・うえの", YamanoteHeadsignResolver.aspectBodyHiragana("池袋・上野方面"))
        assertEquals("Ikebukuro & Ueno", YamanoteHeadsignResolver.aspectRomaji("池袋・上野方面"))
        assertNull(YamanoteHeadsignResolver.aspectRomaji("高尾"))

        // 方面解決後の headsign で新宿駅の山手線外回り(15番線)／内回り(14番線)が正確に分離される
        assertEquals("15番線", StationPlatformDirectory.resolve("新宿", "山手線", "池袋・上野方面"))
        assertEquals("14番線", StationPlatformDirectory.resolve("新宿", "山手線", "渋谷・品川方面"))
    }
}
