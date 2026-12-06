package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JrCentralTokaidoTest {

    @Test
    fun bundleRegistrationAndPrefixMetadata_areConfigured() {
        assertTrue(
            KeioDatabase.ALL_BUNDLES.any { (key, prefix) ->
                key == "jr_central_tokaido" && prefix == KeioDatabase.JR_CENTRAL_TOKAIDO_PREFIX
            }
        )
        assertEquals(
            "JR東海(東海道本線)",
            KeioDatabase.operatorDisplayNameForPrefix(KeioDatabase.JR_CENTRAL_TOKAIDO_PREFIX)
        )
        assertEquals(
            "jr_central_tokaido.version",
            GtfsFeedParser.versionKeyForPrefix(KeioDatabase.JR_CENTRAL_TOKAIDO_PREFIX)
        )
    }

    @Test
    fun stationNumbering_supportsCa00ThroughCa42() {
        assertEquals("00", resolveStationNumberDigits("CA", "熱海", 0))
        assertEquals("03", resolveStationNumberDigits("CA", "沼津", 0))
        assertEquals("17", resolveStationNumberDigits("CA", "静岡", 0))
        assertEquals("30", resolveStationNumberDigits("CA", "御厨", 0))
        assertEquals("34", resolveStationNumberDigits("CA", "浜松", 0))
        assertEquals("42", resolveStationNumberDigits("CA", "豊橋", 0))
    }

    @Test
    fun fareCalculator_resolvesOfficialTokaidoOperatingKm() {
        assertTrue(JrFareCalculator.isJrRoute("JR_CENTRAL_TOKAIDO:TOKAIDO_MAIN", "JR東海"))

        val atamiShizuoka = JrFareCalculator.resolveKilo("熱海", "静岡", "東海道本線")
        assertNotNull(atamiShizuoka)
        assertEquals(75.6, atamiShizuoka!!, 0.11)

        val shizuokaHamamatsu = JrFareCalculator.resolveKilo("静岡", "浜松", "東海道本線")
        assertNotNull(shizuokaHamamatsu)
        assertEquals(76.9, shizuokaHamamatsu!!, 0.11)

        val atamiToyohashi = JrFareCalculator.resolveKilo("熱海", "豊橋", "東海道本線")
        assertNotNull(atamiToyohashi)
        assertEquals(189.0, atamiToyohashi!!, 0.11)

        val tokyoShizuoka = JrFareCalculator.resolveKilo("東京", "静岡", "東海道本線")
        assertNotNull(tokyoShizuoka)
        assertEquals(180.2, tokyoShizuoka!!, 0.11)
    }

    @Test
    fun bootstrapAssets_includeJrCentralTokaidoBundleAndInfo() {
        val bootstrapDir = listOf(
            File("src/main/assets/bootstrap"),
            File("app/src/main/assets/bootstrap")
        ).firstOrNull { it.isDirectory }
        assertNotNull("bootstrap assets dir should exist", bootstrapDir)

        val bundle = File(bootstrapDir!!, "jr_central_tokaido.bundle")
        val info = File(bootstrapDir, "jr_central_tokaido-info.json")
        assertTrue("jr_central_tokaido.bundle must exist", bundle.isFile && bundle.length() > 50_000L)
        assertTrue("jr_central_tokaido-info.json must exist", info.isFile)
        val infoText = info.readText()
        assertTrue(infoText.contains("\"prefix\": \"JR_CENTRAL_TOKAIDO:\""))
        assertTrue(infoText.contains("\"stations\": 43"))
    }

    @Test
    fun stationIconsAndOperatorInference_useOrangeJrCentralSpecification() {
        assertEquals("JR東海", inferOperatorFromStationId("JR_CENTRAL_TOKAIDO:ST_18"))
        assertEquals("JR東日本", inferOperatorFromStationId("JR_CHUO_EXT:ST_01"))

        assertEquals("station-jr-central", railStationIcon(setOf("JR東海")))
        assertEquals("station-jr-central", railStationIcon(setOf("東海旅客鉄道")))
        assertEquals("station-jr-east-central", railStationIcon(setOf("JR東日本", "JR東海")))
        assertEquals("station-jr-east", railStationIcon(setOf("JR東日本")))
    }

    @Test
    fun carCountResolver_fixesJrCentralFormationsWithoutFake15Cars() {
        assertEquals(
            3,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "東海道本線",
                trainType = "特急",
                stationName = "静岡",
                headsign = "甲府",
                operatorLabel = "JR東海"
            )
        )
        assertEquals(
            5,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "東海道本線",
                trainType = "特急",
                stationName = "三島",
                headsign = "修善寺",
                operatorLabel = "JR東海"
            )
        )
        assertEquals(
            3,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "ホームライナー",
                trainType = "ホームライナー静岡2号",
                stationName = "浜松",
                headsign = "静岡",
                operatorLabel = "JR東海"
            )
        )
        assertEquals(
            14,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "サンライズ出雲・瀬戸",
                trainType = "寝台",
                stationName = "静岡",
                headsign = "東京",
                operatorLabel = "JR東海"
            )
        )
        // 静岡地区普通列車は編成が便ごとに異なるため誤った15両を返さないこと
        assertEquals(
            null,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "東海道本線",
                trainType = "普通",
                stationName = "静岡",
                headsign = "浜松",
                operatorLabel = "JR東海"
            )
        )
        // JR東日本区間（東京〜熱海）は従来通り15両維持
        assertEquals(
            15,
            PlatformAndCarResolver.resolveCarCount(
                lineName = "東海道線",
                trainType = "普通",
                stationName = "横浜",
                headsign = "熱海",
                operatorLabel = "JR東日本"
            )
        )
    }

    @Test
    fun sameStationProximity_separatesTokyoKikukawaFromShizuokaKikukawa() {
        // 都営新宿線「菊川」（墨田区）と JR東海「菊川」（静岡県菊川市）は約180km離れており絶対に統合されないこと
        assertEquals(
            false,
            isSameStationProximity(35.6884, 139.8056, 34.761648, 138.085227)
        )
        // 同一駅内の他社乗換（例: 熱海 JR東日本 ↔ JR東海 約50m）は統合されること
        assertEquals(
            true,
            isSameStationProximity(35.103667, 139.077722, 35.103852, 139.078117)
        )
    }

    @Test
    fun trainPhotoWatermark_maps313_373_sunrise_ito_andAssetsExist() {
        val shizuokaLines = listOf(
            StationLine("東海道本線", 0xFFF5761A, "JR東海"),
            StationLine("ホームライナー", 0xFF0284C7, "JR東海"),
            StationLine("サンライズ出雲・瀬戸", 0xFF9F1239, "JR東海")
        )
        assertEquals(
            "jr_central_313",
            TrainPhotoResolver.resolvePhotoKey("静岡駅", shizuokaLines, null, emptyList())
        )
        assertEquals(
            "jr_central_313",
            TrainPhotoResolver.resolvePhotoKey("熱海駅", shizuokaLines, "東海道本線", emptyList())
        )
        assertEquals(
            "jr_central_373",
            TrainPhotoResolver.resolvePhotoKey("静岡駅", shizuokaLines, "ホームライナー", emptyList())
        )
        assertEquals(
            "sunrise_285",
            TrainPhotoResolver.resolvePhotoKey("静岡駅", shizuokaLines, "サンライズ出雲・瀬戸", emptyList())
        )
        assertEquals(
            "ito_line",
            TrainPhotoResolver.resolvePhotoKey(
                "伊東駅",
                listOf(StationLine("伊東線", 0xFF00A0DE, "JR東日本")),
                "伊東線",
                emptyList()
            )
        )
        // 東海道本線の「特急」（ふじかわ）選択時は 373系 を返すこと
        val fujikawaDep = Departure(
            operatorLabel = "JR東海",
            lineName = "東海道本線",
            lineColor = 0xFFF5761A,
            headsign = "甲府",
            detail = "特急",
            time = java.time.LocalDateTime.of(2026, 11, 29, 9, 0),
            isBus = false,
            tripNo = 1L,
            trainType = "特急",
            platform = ""
        )
        assertEquals(
            "jr_central_373",
            TrainPhotoResolver.resolvePhotoKey("静岡駅", shizuokaLines, "東海道本線", listOf(fujikawaDep), selectedDeparture = fujikawaDep)
        )
        // 熱海・三島発着の「特急」（踊り子）選択時は E257系 を返すこと
        val odorikoDep = Departure(
            operatorLabel = "JR東海",
            lineName = "東海道本線",
            lineColor = 0xFFF5761A,
            headsign = "修善寺",
            detail = "特急",
            time = java.time.LocalDateTime.of(2026, 11, 29, 10, 30),
            isBus = false,
            tripNo = 2L,
            trainType = "特急",
            platform = ""
        )
        assertEquals(
            "odoriko_e257",
            TrainPhotoResolver.resolvePhotoKey("三島駅", shizuokaLines, "東海道本線", listOf(odorikoDep), selectedDeparture = odorikoDep)
        )
        // JR東日本の東海道線は従来通り湘南色写真を維持
        assertEquals(
            "shonan",
            TrainPhotoResolver.resolvePhotoKey(
                "横浜駅",
                listOf(StationLine("東海道線", 0xFFF68B1E, "JR東日本")),
                "東海道線",
                emptyList()
            )
        )

        val photosDir = listOf(
            File("src/main/assets/train_photos"),
            File("app/src/main/assets/train_photos")
        ).firstOrNull { it.isDirectory }
        assertNotNull("train_photos assets dir should exist", photosDir)
        assertTrue(File(photosDir!!, "jr_central_313.jpg").length() > 10_000L)
        assertTrue(File(photosDir, "jr_central_373.jpg").length() > 10_000L)
        assertTrue(File(photosDir, "sunrise_285.jpg").length() > 10_000L)
        assertTrue(File(photosDir, "ito_line.jpg").length() > 10_000L)
        assertTrue(File(photosDir, "odoriko_e257.jpg").length() > 10_000L)
    }
}
