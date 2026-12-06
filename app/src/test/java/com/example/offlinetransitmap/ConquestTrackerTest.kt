package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConquestTrackerTest {

    @Test
    fun allCatalogLineIconsExistInTrainFrontIconResolver() {
        for (line in ConquestCatalog.LINES) {
            assertTrue(
                "Missing TrainFrontIconResolver icon key '${line.iconKey}' for ${line.name}",
                line.iconKey in TrainFrontIconResolver.ALL_ICON_KEYS
            )
        }
    }

    @Test
    fun findsNearestKantoAndIbarakiAreasAccurately() {
        assertEquals("tokyo_shinjuku", ConquestCatalog.findNearestArea(35.6900, 139.7005)?.id)
        assertEquals("tokyo_hachioji", ConquestCatalog.findNearestArea(35.6556, 139.3389)?.id)
        assertEquals("kanagawa_yokohama", ConquestCatalog.findNearestArea(35.4657, 139.6223)?.id)
        assertEquals("ibaraki_mito", ConquestCatalog.findNearestArea(36.3709, 140.4762)?.id)
        assertEquals("ibaraki_tsukuba", ConquestCatalog.findNearestArea(36.0825, 140.1110)?.id)
        assertNull(ConquestCatalog.findNearestArea(43.0621, 141.3544)) // Sapporo -> outside Kanto/Ibaraki
    }

    @Test
    fun matchesLineIdsAndIgnoresBuses() {
        assertEquals("jr_yamanote", ConquestCatalog.matchLineId("JR山手線"))
        assertEquals("jr_chuo_exp", ConquestCatalog.matchLineId("JR中央線", "特急あずさ"))
        assertEquals("jr_joban_exp", ConquestCatalog.matchLineId("JR常磐線", "特急ひたち"))
        assertEquals("ibaraki_local", ConquestCatalog.matchLineId("ひたちなか海浜鉄道湊線"))
        assertEquals("tx", ConquestCatalog.matchLineId("つくばエクスプレス"))
        assertEquals("keio_inokashira", ConquestCatalog.matchLineId("京王井の頭線"))
        assertNull(ConquestCatalog.matchLineId("都営バス 都01系統"))
        assertNull(ConquestCatalog.matchLineId("徒歩"))
    }

    @Test
    fun computesConquestPercentagesAndEncodeDecodeRoundTrip() {
        val sampleLines = ConquestCatalog.LINES.take(ConquestCatalog.LINES.size / 2).map { it.id }.toSet()
        val sampleAreas = ConquestCatalog.AREAS.take(ConquestCatalog.AREAS.size / 2).map { it.id }.toSet()
        val summary = ConquestRepository.computeSummary(sampleLines, sampleAreas, listOf("八王子", "新宿"))
        assertEquals(50f, summary.linePercent, 0.5f)
        assertEquals(50f, summary.areaPercent, 0.5f)
        assertEquals(50f, summary.overallPercent, 0.5f)

        val encoded = ConquestRepository.encodeSet(listOf("jr_yamanote", "tx", "jr_yamanote"))
        val decoded = ConquestRepository.decodeSet(encoded)
        assertEquals(setOf("jr_yamanote", "tx"), decoded)
        assertNotNull(summary)
    }

    @Test
    fun computesPerCitySectorConquestPercentageAccurately() {
        val hachioji = ConquestCatalog.AREAS.first { it.id == "tokyo_hachioji" }
        assertEquals(16, hachioji.totalSectors)

        // 市内4区画訪問 -> 25.0%
        val sectors = mapOf("tokyo_hachioji" to setOf(0, 5, 10, 15))
        val encoded = ConquestRepository.encodeCitySectors(sectors)
        val decoded = ConquestRepository.decodeCitySectors(encoded)
        assertEquals(setOf(0, 5, 10, 15), decoded["tokyo_hachioji"])

        val summary = ConquestRepository.computeSummary(
            riddenLineIds = emptySet(),
            visitedAreaIds = setOf("tokyo_hachioji"),
            visitedPlaces = emptyList(),
            visitedSectorsByCity = decoded
        )
        val prog = summary.cityProgress(hachioji)
        assertEquals(25.0f, prog.percent, 0.01f)

        // 中心座標のセクター番号が有効範囲内であることを確認
        val centerSec = ConquestCatalog.computeSectorIndex(hachioji, hachioji.lat, hachioji.lon)
        assertTrue(centerSec in 0 until hachioji.totalSectors)
    }

    @Test
    fun gpsMatchesLineSectionsAndCalculatesLineSectionPercentage() {
        // JR中央線快速: 八王子(35.6556, 139.3389) と 豊田(35.6594, 139.3814) の中間点
        val midLat = (35.6556 + 35.6594) / 2.0
        val midLon = (139.3389 + 139.3814) / 2.0
        val hits = ConquestCatalog.matchLineSectionsAtPoint(
            lat = midLat,
            lon = midLon,
            maxDistanceMeters = 380.0,
            activeLineHint = "JR中央線快速"
        )
        assertEquals(1, hits.size)
        val (line, secIdx) = hits.first()
        assertEquals("jr_chuo_rapid", line.id)
        assertEquals("豊田–八王子", line.sectionLabel(secIdx))

        // 駅近傍の自動特定
        assertEquals("八王子", ConquestCatalog.findNearestKnownStationName(35.6558, 139.3390))

        // 路線区間制覇率の算出（14区間中7区間 -> 50%）
        val chuo = ConquestCatalog.LINES.first { it.id == "jr_chuo_rapid" }
        val riddenHalf = (0 until chuo.totalSections / 2).toSet()
        val summary = ConquestRepository.computeSummary(
            riddenLineIds = setOf("jr_chuo_rapid"),
            visitedAreaIds = emptySet(),
            visitedPlaces = emptyList(),
            riddenSectionsByLine = mapOf("jr_chuo_rapid" to riddenHalf)
        )
        assertEquals(50.0f, summary.lineProgress(chuo).percent, 0.5f)
    }
}
