package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartAiPlaceSearchTest {

    @Test
    fun analyzeQueryOnDevice_decomposesShimoOngataSevenEleven() {
        val analysis = SmartAiPlaceSearchEngine.analyzeQueryOnDevice("下恩方のセブンイレブン")
        assertTrue(analysis.isCompositeAreaTarget)
        assertEquals("下恩方", analysis.areaHint)
        assertEquals("セブン-イレブン", analysis.canonicalBrand)
        assertEquals("convenience", analysis.kindFilter)
        assertNotNull(analysis.aiInsightLabel)
    }

    @Test
    fun analyzeQueryOnDevice_handlesUnseparatedAndSpaceSeparatedQueries() {
        val unseparated = SmartAiPlaceSearchEngine.analyzeQueryOnDevice("下恩方セブンイレブン")
        assertTrue(unseparated.isCompositeAreaTarget)
        assertEquals("下恩方", unseparated.areaHint)
        assertEquals("セブン-イレブン", unseparated.canonicalBrand)

        val spaceSeparated = SmartAiPlaceSearchEngine.analyzeQueryOnDevice("高尾駅近くのファミマ")
        assertTrue(spaceSeparated.isCompositeAreaTarget)
        assertEquals("高尾駅", spaceSeparated.areaHint)
        assertEquals("ファミリーマート", spaceSeparated.canonicalBrand)
    }

    @Test
    fun searchWithOnDeviceAi_resolvesHachiojiSenikogyodanchiStoreForShimoOngataSevenEleven() {
        val mockPlaces = listOf(
            PlaceItem(
                id = "area_place_shimoongata",
                name = "下恩方町",
                kana = "しもおんがたまち",
                lat = 35.665743,
                lon = 139.251199,
                category = PlaceCategory.LANDMARK,
                detail = "地名・エリア"
            ),
            PlaceItem(
                id = "poi_157784",
                name = "八王子繊維工業団地",
                kana = "はちおうじせんいこうぎょうだんち",
                lat = 35.678501,
                lon = 139.259844,
                category = PlaceCategory.FACILITY,
                detail = "工業団地 (下恩方町)"
            ),
            PlaceItem(
                id = "poi_157807",
                name = "セブン-イレブン 八王子繊維工業団地店",
                kana = "せぶんいれぶんはちおうじせんいこうぎょうだんちてん",
                lat = 35.677274,
                lon = 139.256894,
                category = PlaceCategory.COMMERCIAL,
                detail = "コンビニ (下恩方町・八王子繊維工業団地付近)"
            ),
            PlaceItem(
                id = "poi_156669",
                name = "セブン-イレブン 八王子下恩方町店",
                kana = "せぶんいれぶんはちおうじしもおんがたまちてん",
                lat = 35.675100,
                lon = 139.267617,
                category = PlaceCategory.COMMERCIAL,
                detail = "コンビニ (下恩方町)"
            )
        )

        val result = SmartAiPlaceSearchEngine.searchWithOnDeviceAi(
            query = "下恩方のセブンイレブン",
            allPlaces = mockPlaces,
            poiDatabase = null,
            userLocation = null,
            categoryFilter = null
        )

        assertTrue(result.items.isNotEmpty())
        assertTrue(result.items.any { it.name == "セブン-イレブン 八王子繊維工業団地店" })
    }

    @Test
    fun searchWithOnDeviceAi_prioritizesNonTokyoStationAnchorsOverTokyoBusStopSubstringMatches() {
        // 杉並区「大宮八幡前」などのバス停が先頭にあっても、埼玉県「大宮駅」を最優先アンカーとして特定できることを検証
        val mockPlaces = buildList {
            for (i in 1..15) {
                add(
                    PlaceItem(
                        id = "tokyo_bus_$i",
                        name = "大宮八幡入口$i",
                        kana = "おおみやはちまんいりぐち",
                        lat = 35.6800 + i * 0.0001,
                        lon = 139.6400,
                        category = PlaceCategory.BUS_STOP,
                        detail = "バス停留所 (東京都杉並区)"
                    )
                )
            }
            add(
                PlaceItem(
                    id = "saitama_omiya_st",
                    name = "大宮",
                    kana = "おおみや",
                    lat = 35.9063,
                    lon = 139.6240,
                    category = PlaceCategory.STATION,
                    detail = "鉄道駅 (埼玉県さいたま市大宮区)"
                )
            )
            add(
                PlaceItem(
                    id = "poi_omiya_711",
                    name = "セブン-イレブン さいたま大宮駅前店",
                    kana = "",
                    lat = 35.9068,
                    lon = 139.6251,
                    category = PlaceCategory.COMMERCIAL,
                    detail = "コンビニ (埼玉県さいたま市大宮区・大宮駅付近)"
                )
            )
        }

        val result = SmartAiPlaceSearchEngine.searchWithOnDeviceAi(
            query = "大宮のセブンイレブン",
            allPlaces = mockPlaces,
            poiDatabase = null,
            userLocation = Pair(35.6580, 139.7016), // 現在地が東京都内(渋谷)であっても大宮駅周辺を特定
            categoryFilter = null
        )

        assertTrue(result.items.isNotEmpty())
        assertEquals("セブン-イレブン さいたま大宮駅前店", result.items.first().name)
    }
}
