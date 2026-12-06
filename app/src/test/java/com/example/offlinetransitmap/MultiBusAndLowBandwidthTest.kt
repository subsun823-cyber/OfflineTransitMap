package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class MultiBusAndLowBandwidthTest {

    @Test
    fun fiveNewPrivateRailOperatorsAreRegisteredAndResolved() {
        val slugs = OdptPrivateRailRealtimeManager.SUPPORTED_OPERATORS.map { it.slug }.toSet()
        assertTrue(slugs.containsAll(setOf("tamamonorail", "mir", "twr", "keisei", "sotetsu")))
        assertEquals(13, OdptPrivateRailRealtimeManager.SUPPORTED_OPERATORS.size)

        assertEquals("多摩モノレール", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:TamaMonorail.TamaMonorail"))
        assertEquals("つくばエクスプレス", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:MIR.TsukubaExpress"))
        assertEquals("りんかい線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:TWR.Rinkai"))
        assertEquals("京成本線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Keisei.Main"))
        assertEquals("成田スカイアクセス線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Keisei.NaritaSkyAccess"))
        assertEquals("相鉄新横浜線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Sotetsu.SotetsuShinYokohama"))

        assertEquals("多摩都市モノレール", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:TamaMonorail"))
        assertEquals("つくばエクスプレス", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:MIR"))
        assertEquals("りんかい線", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:TWR"))
        assertEquals("京成電鉄", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:Keisei"))
        assertEquals("相模鉄道", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:Sotetsu"))

        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", "多摩都市モノレール"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", "首都圏新都市鉄道"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", "東京臨海高速鉄道"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", "京成電鉄"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("", "相模鉄道"))
    }

    @Test
    fun lowBandwidthConcurrencyAndOperatorSchedulingRespects128KbpsLimits() {
        assertEquals(2, LowBandwidthHttpHelper.computeMaxConcurrentFetches(isLowBandwidth = true))
        assertEquals(4, LowBandwidthHttpHelper.computeMaxConcurrentFetches(isLowBandwidth = false))

        // 128kbps アイドル時は重い odpt:Train をスキップし、レーダー/ナビ中のみ取得
        assertFalse(LowBandwidthHttpHelper.shouldFetchHeavyTrainPositions(isLowBandwidth = true, isHobbyRadarActive = false, isNavigating = false))
        assertTrue(LowBandwidthHttpHelper.shouldFetchHeavyTrainPositions(isLowBandwidth = true, isHobbyRadarActive = true, isNavigating = false))
        assertTrue(LowBandwidthHttpHelper.shouldFetchHeavyTrainPositions(isLowBandwidth = true, isHobbyRadarActive = false, isNavigating = true))
        assertTrue(LowBandwidthHttpHelper.shouldFetchHeavyTrainPositions(isLowBandwidth = false, isHobbyRadarActive = false, isNavigating = false))

        val all = listOf("keio", "tokyometro", "toei", "odakyu", "tokyu", "seibu", "tobu", "keikyu", "tamamonorail", "mir", "twr", "keisei", "sotetsu")
        val priority = setOf("keio", "tamamonorail")

        // 通常回線: 優先先頭で全13社
        val normalPick = LowBandwidthHttpHelper.selectOperatorsForBandwidth(all, priority, isLowBandwidth = false, lowBwLimit = 5)
        assertEquals(13, normalPick.size)
        assertEquals("keio", normalPick[0])
        assertEquals("tamamonorail", normalPick[1])

        // 128kbps: 最大5社に絞り込み、優先2社＋残り3社をローテーション
        val lowPick0 = LowBandwidthHttpHelper.selectOperatorsForBandwidth(all, priority, isLowBandwidth = true, lowBwLimit = 5, rotationCursor = 0)
        val lowPick1 = LowBandwidthHttpHelper.selectOperatorsForBandwidth(all, priority, isLowBandwidth = true, lowBwLimit = 5, rotationCursor = 3)
        assertEquals(5, lowPick0.size)
        assertEquals(listOf("keio", "tamamonorail"), lowPick0.take(2))
        assertEquals(listOf("keio", "tamamonorail"), lowPick1.take(2))
        assertTrue("Non-priority operators should rotate across ticks", lowPick0.drop(2) != lowPick1.drop(2))
    }

    @Test
    fun viewportAwareBusOperatorFilteringSaves128KbpsBandwidth() {
        // 通常回線は常に全3社
        assertEquals(
            setOf(MultiBusRealtimeManager.OP_NISHITOKYO, MultiBusRealtimeManager.OP_KEIO, MultiBusRealtimeManager.OP_KANACHU),
            MultiBusRealtimeManager.resolveActiveBusOperatorsForViewport(35.6896, 139.7006, isLowBandwidth = false)
        )

        // 128kbps: 新宿周辺は京王バスのみ
        assertEquals(
            setOf(MultiBusRealtimeManager.OP_KEIO),
            MultiBusRealtimeManager.resolveActiveBusOperatorsForViewport(35.6896, 139.7006, isLowBandwidth = true)
        )

        // 128kbps: 横浜・湘南（藤沢）周辺は神奈中バスのみ
        assertEquals(
            setOf(MultiBusRealtimeManager.OP_KANACHU),
            MultiBusRealtimeManager.resolveActiveBusOperatorsForViewport(35.3388, 139.4867, isLowBandwidth = true)
        )

        // 128kbps: 青梅・奥多摩周辺は西東京バスのみ
        assertEquals(
            setOf(MultiBusRealtimeManager.OP_NISHITOKYO),
            MultiBusRealtimeManager.resolveActiveBusOperatorsForViewport(35.8050, 139.1800, isLowBandwidth = true)
        )

        // 128kbps: 首都圏外（静岡・大阪）は0社で通信量ゼロ
        assertTrue(
            MultiBusRealtimeManager.resolveActiveBusOperatorsForViewport(34.6937, 135.5023, isLowBandwidth = true).isEmpty()
        )
    }

    @Test
    fun parsesKeioBusGtfsRtAndKanachuOdptBusJsonWithOperatorMetadata() {
        val keioVehFeed = NishiTokyoBusRealtimeManager.GtfsRtFeedMessage(
            header = NishiTokyoBusRealtimeManager.GtfsRtFeedHeader("2.0", 0, 1_760_000_000L),
            entities = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtFeedEntity(
                    id = "v1",
                    vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition(
                        trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(tripId = "T101", routeId = "R01"),
                        vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehicleDescriptor(id = "K21001", label = "C21001"),
                        position = NishiTokyoBusRealtimeManager.GtfsRtPosition(latitude = 35.6519f, longitude = 139.5446f, bearing = 90f),
                        currentStopSequence = 3,
                        stopId = "S003",
                        currentStatus = 0
                    )
                )
            )
        )
        val keioTuFeed = NishiTokyoBusRealtimeManager.GtfsRtFeedMessage(
            header = NishiTokyoBusRealtimeManager.GtfsRtFeedHeader("2.0", 0, 1_760_000_000L),
            entities = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtFeedEntity(
                    id = "tu1",
                    tripUpdate = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
                        trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(tripId = "T101", routeId = "R01"),
                        delay = 240
                    )
                )
            )
        )
        val keioVehicles = MultiBusRealtimeManager.buildVehiclesFromGtfsRtFeed(
            operatorKey = MultiBusRealtimeManager.OP_KEIO,
            operatorName = "京王バス",
            vehicleFeed = keioVehFeed,
            tripUpdateFeed = keioTuFeed,
            alertFeed = null,
            routeNameResolver = { if (it == "R01") "調34" else it },
            headsignResolver = { _, _ -> "深大寺" },
            stopNameResolver = { if (it == "S003") "調布駅北口" else it }
        )
        assertEquals(1, keioVehicles.size)
        val kv = keioVehicles.first()
        assertEquals("keio", kv.operatorKey)
        assertEquals("京王バス", kv.operatorName)
        assertEquals("調34", kv.lineName)
        assertEquals("深大寺", kv.headsign)
        assertEquals(4, kv.delayMinutes)
        assertEquals(TrainFrontIconResolver.BUS_KEIO_KEY, TrainFrontIconResolver.resolveBusIconKey(kv.operatorKey, kv.operatorName))

        val kanachuJson = """
            [
              {
                "owl:sameAs": "odpt.Bus:Kanachu.Machida01.102",
                "odpt:busNumber": "ま102",
                "odpt:busroute": "odpt.Busroute:Kanachu.Machida01",
                "odpt:busroutePattern": "odpt.BusroutePattern:Kanachu.Machida01.1.1",
                "odpt:fromBusstopPole": "odpt.BusstopPole:Kanachu.MachidaBusCenter.1",
                "odpt:toBusstopPole": "odpt.BusstopPole:Kanachu.Morino3.1",
                "geo:lat": 35.5422,
                "geo:long": 139.4455,
                "odpt:azimuth": 180.0,
                "odpt:progress": 0.6,
                "odpt:delay": 180,
                "dc:date": "2026-12-06T12:00:00+09:00"
              }
            ]
        """.trimIndent()
        val parsedKanachu = MultiBusRealtimeManager.parseKanachuOdptBusJson(kanachuJson)
        assertEquals(1, parsedKanachu.size)
        val kanachuVehicles = MultiBusRealtimeManager.buildKanachuVehiclesFromOdpt(
            records = parsedKanachu,
            routeNameResolver = { "町01" },
            headsignResolver = { "淵野辺駅北口" },
            stopNameResolver = { if (it.contains("MachidaBusCenter")) "町田バスセンター" else "森野三丁目" }
        )
        assertEquals(1, kanachuVehicles.size)
        val knv = kanachuVehicles.first()
        assertEquals("kanachu", knv.operatorKey)
        assertEquals("神奈中バス", knv.operatorName)
        assertEquals("町01", knv.lineName)
        assertEquals("町田バスセンター", knv.currentStopName)
        assertEquals("森野三丁目", knv.nextStopName)
        assertEquals(3, knv.delayMinutes)
        assertEquals(TrainFrontIconResolver.BUS_KANACHU_KEY, TrainFrontIconResolver.resolveBusIconKey(knv.operatorKey, knv.operatorName))
    }

    @Test
    fun serviceStatusBoardIncludesAllThreeBusOperators() {
        val board = buildMetroServiceStatusBoard(
            jrStatuses = emptyList(),
            privateStatuses = emptyList(),
            now = LocalDateTime.of(2026, 12, 6, 16, 30),
            busSummaries = listOf(
                MultiBusRealtimeManager.BusOperatorStatusSummary(
                    operatorKey = MultiBusRealtimeManager.OP_NISHITOKYO,
                    operatorName = "西東京バス",
                    areaLabel = "西東京バス（八王子・高尾・青梅エリア）",
                    accentColorHex = "#D61C26",
                    focusLatLon = 35.6565 to 139.3389,
                    focusLabel = "八王子駅北口",
                    activeCount = 24,
                    delayedCount = 1
                ),
                MultiBusRealtimeManager.BusOperatorStatusSummary(
                    operatorKey = MultiBusRealtimeManager.OP_KEIO,
                    operatorName = "京王バス",
                    areaLabel = "京王バス（新宿・調布・府中・多摩・八王子）",
                    accentColorHex = "#0052A5",
                    focusLatLon = 35.6519 to 139.5446,
                    focusLabel = "調布駅",
                    activeCount = 48,
                    delayedCount = 5
                ),
                MultiBusRealtimeManager.BusOperatorStatusSummary(
                    operatorKey = MultiBusRealtimeManager.OP_KANACHU,
                    operatorName = "神奈中バス",
                    areaLabel = "神奈中バス（町田・相模原・厚木・横浜・湘南）",
                    accentColorHex = "#EA580C",
                    focusLatLon = 35.5422 to 139.4455,
                    focusLabel = "町田バスセンター",
                    activeCount = 62,
                    delayedCount = 0
                )
            )
        )
        assertTrue(board.hasLiveFeed)
        assertEquals(3, board.items.count { it.category == MetroServiceCategory.BUS })
        assertEquals(1, board.delayedCount)
        assertEquals(2, board.normalCount)
    }

    @Test
    fun resolvesKeioBusRouteNameFromTripIdWhenRouteIdIsEmpty() {
        val meta = MultiBusRealtimeManager.BusDbMetadata(
            routesByCleanId = mapOf(
                "12" to "日50",
                "1439" to "調39",
                "2" to "西55"
            ),
            routeNameByCleanTripId = mapOf(
                "05_01_0092_04_014391" to "調39"
            ),
            routeNameByTripTail = mapOf(
                "014391" to "調39",
                "009542" to "日50深夜"
            ),
            headsignByCleanRouteId = mapOf(
                "1439" to "調布車庫前",
                "12" to "日野駅"
            ),
            headsignByCleanTripId = mapOf(
                "05_01_0092_04_014391" to "調布車庫前"
            ),
            headsignByTripTail = mapOf(
                "009542" to "八王子駅北口"
            )
        )

        // 1. 全角数字・事業者名プレフィックスの正規化
        assertEquals("西55", MultiBusRealtimeManager.normalizeBusRouteDisplayName("西５５"))
        assertEquals("調34", MultiBusRealtimeManager.normalizeBusRouteDisplayName("京王バス 調３４"))

        // 2. route_id が空の VehiclePosition でも trip_id から系統名・行先を解決
        assertEquals("調39", MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, "", "05_01_0092_04_014391"))
        assertEquals("調39", MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, "", "20261206_05_01_9999_99_014391"))
        assertEquals("日50深夜", MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, "", "01_01_9999_99_009542"))
        assertEquals("日50", MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, "00012", ""))
        assertEquals("西55", MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, "", "01_02_8888_01_000022"))
        assertEquals("八王子駅北口", MultiBusRealtimeManager.resolveHeadsignFromDbMeta(meta, "", "01_01_9999_99_009542"))

        // 3. buildVehiclesFromGtfsRtFeed でも空 route_id が「京王バス」ではなく系統名になること
        val vpFeed = NishiTokyoBusRealtimeManager.GtfsRtFeedMessage(
            header = NishiTokyoBusRealtimeManager.GtfsRtFeedHeader("2.0", 0, 1_760_000_000L),
            entities = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtFeedEntity(
                    id = "k1",
                    vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition(
                        trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(tripId = "05_01_0092_04_014391", routeId = ""),
                        vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehicleDescriptor(id = "B21501", label = "B21501"),
                        position = NishiTokyoBusRealtimeManager.GtfsRtPosition(latitude = 35.6519f, longitude = 139.5446f),
                        currentStatus = 2
                    )
                )
            )
        )
        val built = MultiBusRealtimeManager.buildVehiclesFromGtfsRtFeed(
            operatorKey = MultiBusRealtimeManager.OP_KEIO,
            operatorName = "京王バス",
            vehicleFeed = vpFeed,
            tripUpdateFeed = null,
            alertFeed = null,
            tripRouteNameResolver = { tid, rid -> MultiBusRealtimeManager.resolveRouteNameFromDbMeta(meta, rid, tid) },
            headsignResolver = { tid, rid -> MultiBusRealtimeManager.resolveHeadsignFromDbMeta(meta, rid, tid) }
        )
        assertEquals(1, built.size)
        assertEquals("調39", built.first().lineName)
        assertEquals("調布車庫前", built.first().headsign)

        // 4. AppPreferences の表示バス会社フィルタ
        val keioOnly = AppPreferences(
            showRealtimeNishiTokyoBus = false,
            showRealtimeKeioBus = true,
            showRealtimeKanachuBus = false
        )
        assertEquals(setOf(MultiBusRealtimeManager.OP_KEIO), keioOnly.enabledRealtimeBusOperators())
        val allOff = AppPreferences(
            showRealtimeNishiTokyoBus = false,
            showRealtimeKeioBus = false,
            showRealtimeKanachuBus = false
        )
        assertTrue(allOff.enabledRealtimeBusOperators().isEmpty())
    }
}
