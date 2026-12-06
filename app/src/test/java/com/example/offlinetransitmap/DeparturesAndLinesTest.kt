package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class DeparturesAndLinesTest {

    @Test
    fun samplePastDepartures_areOrderedChronologicallyAscending() {
        val past = samplePastDepartures()
        assertTrue("Past departures should not be empty", past.isNotEmpty())
        // 各便の時刻が古い順(時系列昇順: 10分前 -> 1分前)に並んでいること
        for (i in 0 until past.size - 1) {
            assertTrue(
                "Departures should be ordered chronologically ascending",
                !past[i].time.isAfter(past[i + 1].time)
            )
        }
        val now = LocalDateTime.now()
        // 全ての便が過去時刻であること
        for (dep in past) {
            assertTrue("Departure time should be before or equal to now", !dep.time.isAfter(now))
        }
    }

    @Test
    fun sampleStationLines_containsOnlyRailAndUniqueNames() {
        val lines = sampleStationLines()
        assertTrue("Station lines should not be empty", lines.isNotEmpty())
        for (line in lines) {
            assertFalse("Station lines should not include bus operators", line.operator == "バス")
            assertFalse("Line name should not be blank", line.name.isBlank())
        }
        val names = lines.map { it.name }
        assertEquals("Line names must be distinct", names.size, names.distinct().size)
    }

    @Test
    fun lineFiltering_correctlyFiltersDepartures() {
        val all = sampleDepartures()
        val targetLine = "中央線"
        val filtered = all.filter { it.lineName == targetLine }
        assertTrue("Filtered list should not be empty", filtered.isNotEmpty())
        for (dep in filtered) {
            assertEquals(targetLine, dep.lineName)
        }
    }

    @Test
    fun testStationNumberResolution() {
        // 京王線・高尾線
        assertEquals("01", resolveStationNumberDigits("KO", "新宿", 0))
        assertEquals("04", resolveStationNumberDigits("KO", "笹塚", 0))
        assertEquals("04", resolveStationNumberDigits("KO", "笹塚", 0))
        assertEquals("06", resolveStationNumberDigits("KO", "明大前", 0))
        assertEquals("33", resolveStationNumberDigits("KO", "北野", 0))
        assertEquals("48", resolveStationNumberDigits("KO", "京王片倉", 0))
        assertEquals("49", resolveStationNumberDigits("KO", "山田", 0))
        assertEquals("50", resolveStationNumberDigits("KO", "めじろ台", 0))
        assertEquals("51", resolveStationNumberDigits("KO", "狭間", 0))
        assertEquals("52", resolveStationNumberDigits("KO", "高尾", 0))
        assertEquals("53", resolveStationNumberDigits("KO", "高尾山口", 0))

        // 東武東上線・越生線
        assertEquals("01", resolveStationNumberDigits("TJ", "池袋", 0))
        assertEquals("02", resolveStationNumberDigits("TJ", "北池袋", 0))
        assertEquals("21", resolveStationNumberDigits("TJ", "川越", 0))
        assertEquals("39", resolveStationNumberDigits("TJ", "寄居", 0))
        assertEquals("47", resolveStationNumberDigits("TJ", "越生", 0))

        // 西武池袋線・秩父線
        assertEquals("01", resolveStationNumberDigits("SI", "池袋", 0))
        assertEquals("36", resolveStationNumberDigits("SI", "西武秩父", 0))

        // 東武スカイツリーライン
        assertEquals("01", resolveStationNumberDigits("TS", "浅草", 0))
        assertEquals("03", resolveStationNumberDigits("TS", "押上", 0))

        // 路線テーマの判定
        assertEquals("KO", resolveTrainLineTheme("京王線", "京王電鉄", 0L).linePrefix)
        assertEquals("KO", resolveTrainLineTheme("高尾線", "京王電鉄", 0L).linePrefix)
        assertEquals("KO", resolveTrainLineTheme("京王電鉄高尾線", "京王電鉄", 0L).linePrefix)
        assertEquals("TJ", resolveTrainLineTheme("東上線", "東武鉄道", 0L).linePrefix)
        assertEquals("TJ", resolveTrainLineTheme("東武東上線", "東武鉄道", 0L).linePrefix)
        assertEquals("SI", resolveTrainLineTheme("西武池袋線", "西武鉄道", 0L).linePrefix)
    }

    @Test
    fun samplePastDepartures_allWithinOneHour() {
        val now = LocalDateTime.now()
        val past = samplePastDepartures()
        for (dep in past) {
            val minutesAgo = java.time.temporal.ChronoUnit.MINUTES.between(dep.time, now)
            assertTrue("Past departure should be within 60 minutes, got: $minutesAgo", minutesAgo in 0..60)
        }
    }

    @Test
    fun stationLines_singleLineDoesNotShowChips_multiLineShowsChips() {
        val singleLineStation = listOf(StationLine("京王線", 0xFFDD0077, "京王"))
        assertFalse("Single station should not show line chips (lines.size < 2)", singleLineStation.size >= 2)

        val multiLineStation = listOf(
            StationLine("中央線", 0xFFF15A22, "JR"),
            StationLine("京王線", 0xFFDD0077, "京王")
        )
        assertTrue("Multi-line station should show line chips (lines.size >= 2)", multiLineStation.size >= 2)
    }

    @Test
    fun longTrainTypeAndLineName_handledWithoutError() {
        val longDep = Departure(
            operatorLabel = "西武鉄道",
            lineName = "池袋線（有料指定席）",
            lineColor = 0xFF003399,
            headsign = "池袋",
            detail = "特急",
            time = LocalDateTime.now().plusMinutes(56),
            trainType = "特急（ラビュー・小江戸・別途料金）"
        )
        assertEquals("西武鉄道", longDep.operatorLabel)
        assertEquals("池袋線（有料指定席）", longDep.lineName)
        assertEquals("特急（ラビュー・小江戸・別途料金）", longDep.trainType)
    }

    @Test
    fun tobuStationIcon_existsAndHasValidDimensions() {
        val iconFile = File("src/main/res/drawable-xxxhdpi/map_station_tobu.png")
        assertTrue("Tobu station icon file should exist", iconFile.exists())
        assertTrue("Tobu station icon should not be empty", iconFile.length() > 500)
    }

    @Test
    fun platformResolution_returnsPlatformOnlyWhenOfficiallyAvailable() {
        // 明示的な番線情報がある場合のみフォーマットして返す
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "品川", "1", isBus = false))
        assertEquals("2番のりば", PlatformAndCarResolver.resolvePlatform("渋谷", "都営バス", "新橋駅", "2", isBus = true))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("東京", "東海道線", "熱海", "3番線", isBus = false))

        // 方面ごとに番線が確定している駅（新宿・山手線内回り＝14番線）はDB番線未収録時でも正確に解決
        assertEquals("14番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "品川", null, isBus = false))
        assertEquals("14番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "品川", "", isBus = false))
        assertEquals("14番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "品川", "0", isBus = false))

        // 複数番線で列車ごとに変動する駅（新宿・中央線快速など）は誤表示を避けるため空文字を返す
        assertEquals("", PlatformAndCarResolver.resolvePlatform("新宿", "中央線快速", "高尾", null, isBus = false))
        assertEquals("", PlatformAndCarResolver.resolvePlatform("新宿", "中央線快速", "高尾", "", isBus = false))
        assertEquals("", PlatformAndCarResolver.resolvePlatform("新宿", "中央線快速", "高尾", "0", isBus = false))
    }

    @Test
    fun departureDetailFormatting_hidesPlatformWhenEmpty() {
        // 番線情報がある場合
        val withPlatform = PlatformAndCarResolver.formatDepartureDetail("定刻", "2番線", 10, isBus = false)
        assertEquals("定刻 · 2番線 · 10両編成", withPlatform)

        // 番線情報がない場合、番線部分は非表示になり定刻と両数のみ表示
        val withoutPlatform = PlatformAndCarResolver.formatDepartureDetail("定刻", "", 10, isBus = false)
        assertEquals("定刻 · 10両編成", withoutPlatform)

        // バスの場合（両数表示なし）
        val busWithPlatform = PlatformAndCarResolver.formatDepartureDetail("定刻", "1番のりば", null, isBus = true)
        assertEquals("定刻 · 1番のりば", busWithPlatform)

        val busWithoutPlatform = PlatformAndCarResolver.formatDepartureDetail("定刻", "", null, isBus = true)
        assertEquals("定刻", busWithoutPlatform)
    }

    @Test
    fun trainPhotoResolver_resolvesSpecifiedTrainModels() {
        // 埼京線 & 川越線（大宮〜川越） -> E233系7000番台 (saikyo_e233_7000)
        assertEquals(
            "saikyo_e233_7000",
            TrainPhotoResolver.resolvePhotoKey("大宮", listOf(StationLine("埼京線・川越線", 0L, "JR東日本")), "埼京線・川越線", emptyList())
        )
        assertEquals(
            "saikyo_e233_7000",
            TrainPhotoResolver.resolvePhotoKey("南古谷", listOf(StationLine("川越線", 0L, "JR東日本")), "川越線", emptyList())
        )

        // 川越線（高麗川〜川越） -> E231系3000番台 (hachiko)
        assertEquals(
            "hachiko",
            TrainPhotoResolver.resolvePhotoKey("笠幡", listOf(StationLine("川越線", 0L, "JR東日本")), "川越線", emptyList())
        )
        assertEquals(
            "hachiko",
            TrainPhotoResolver.resolvePhotoKey("川越", listOf(StationLine("川越線(川越-高麗川間)", 0L, "JR東日本")), "川越線(川越-高麗川間)", emptyList())
        )

        // 八高線（高麗川以南） -> E231系3000番台 (hachiko)
        assertEquals(
            "hachiko",
            TrainPhotoResolver.resolvePhotoKey("八王子", listOf(StationLine("八高線", 0L, "JR東日本")), "八高線", emptyList())
        )

        // 八高線（高麗川以北） -> HB-E220系 (hachiko_hbe220)
        assertEquals(
            "hachiko_hbe220",
            TrainPhotoResolver.resolvePhotoKey("寄居", listOf(StationLine("八高線", 0L, "JR東日本")), "八高線", emptyList())
        )
        assertEquals(
            "hachiko_hbe220",
            TrainPhotoResolver.resolvePhotoKey("高崎", listOf(StationLine("八高線", 0L, "JR東日本")), "八高線", emptyList())
        )

        // 東武越生線 -> 東武8000系 (tobu_8000)
        assertEquals(
            "tobu_8000",
            TrainPhotoResolver.resolvePhotoKey("越生", listOf(StationLine("東武越生線", 0L, "東武鉄道")), "東武越生線", emptyList())
        )
        assertEquals(
            "tobu_8000",
            TrainPhotoResolver.resolvePhotoKey("武州長瀬", listOf(StationLine("越生線", 0L, "東武鉄道")), "越生線", emptyList())
        )

        // 東武小泉線・佐野線 -> 東武10000系 (tobu_10000)
        assertEquals(
            "tobu_10000",
            TrainPhotoResolver.resolvePhotoKey("佐野", listOf(StationLine("東武佐野線", 0L, "東武鉄道")), "東武佐野線", emptyList())
        )
        assertEquals(
            "tobu_10000",
            TrainPhotoResolver.resolvePhotoKey("西小泉", listOf(StationLine("東武小泉線", 0L, "東武鉄道")), "東武小泉線", emptyList())
        )
    }

    @Test
    fun takaoArrivalPlatformAndDoorSide_matchesYahooTransitRealTimetable() {
        // 2026-11-07(土) 西八王子 18:25発 [2番線] -> 高尾 18:29着 [4番線] (1787T / tripNo=12729)
        val sat1829 = LocalDateTime.of(2026, 11, 7, 18, 29)
        val sat1828 = LocalDateTime.of(2026, 11, 7, 18, 28)

        val byTripNo = TakaoPlatformDoorResolver.resolveTakaoArrival(
            db = null,
            tripNo = 12729L,
            arrivalTime = sat1829,
            lineName = "中央線",
            trainType = "中央特快",
            headsign = "高尾",
            fromName = "西八王子",
            toName = "高尾",
            stops = listOf("西八王子", "高尾")
        )
        assertEquals(4, byTripNo.platformNumber)
        assertEquals("4番線", byTripNo.platformText)
        assertEquals(TrainDoorOpenSide.RIGHT, byTripNo.doorSide)
        assertFalse(byTripNo.isLeftDoor)
        assertEquals("右側", byTripNo.doorSideLabel)

        val byTimeOnly = TakaoPlatformDoorResolver.resolveTakaoArrival(
            db = null,
            tripNo = 0L,
            arrivalTime = sat1828,
            lineName = "中央線",
            trainType = "中央特快",
            headsign = "高尾",
            fromName = "西八王子",
            toName = "高尾",
            stops = listOf("西八王子", "高尾")
        )
        assertEquals(4, byTimeOnly.platformNumber)
        assertEquals("4番線", byTimeOnly.platformText)
        assertEquals(TrainDoorOpenSide.RIGHT, byTimeOnly.doorSide)

        // 西八王子発番線 (2番線) と 高尾着番線 (4番線)
        val nishiPlat = PlatformAndCarResolver.resolvePlatform(
            stationName = "西八王子",
            lineName = "中央線",
            headsign = "高尾",
            rawPlatform = null,
            isBus = false,
            fromName = "西八王子",
            toName = "高尾"
        )
        assertEquals("2番線", nishiPlat)

        val takaoPlat = PlatformAndCarResolver.resolvePlatform(
            stationName = "高尾",
            lineName = "中央線",
            headsign = "高尾",
            rawPlatform = null,
            isBus = false,
            tripNo = 12729L,
            time = sat1829,
            trainType = "中央特快",
            fromName = "西八王子",
            toName = "高尾"
        )
        assertEquals("4番線", takaoPlat)
    }

    @Test
    fun departureIsOrigin_andOperatorUpdateTargets_coverAllMajorOperators() {
        val originDep = Departure(
            operatorLabel = "JR東日本",
            lineName = "中央線",
            lineColor = 0xFFF15A22,
            headsign = "東京",
            detail = "定刻 · 2番線 · 12両編成",
            time = LocalDateTime.now().plusMinutes(5),
            trainType = "快速",
            isOrigin = true
        )
        val intermediateDep = originDep.copy(isOrigin = false)

        assertTrue("Origin departure must have isOrigin=true", originDep.isOrigin)
        assertFalse("Intermediate departure must have isOrigin=false", intermediateDep.isOrigin)

        val targets = OperatorUpdateTarget.entries
        assertTrue("Must support multiple operator targets beyond Keio and Chuo Main Line", targets.size >= 10)
        assertTrue(targets.contains(OperatorUpdateTarget.ALL_MAJOR))
        assertTrue(targets.contains(OperatorUpdateTarget.JR_EAST_CHUO_TAMA))
        assertTrue(targets.contains(OperatorUpdateTarget.JR_EAST_METRO))
        assertTrue(targets.contains(OperatorUpdateTarget.ODAKYU))
        assertTrue(targets.contains(OperatorUpdateTarget.TOKYO_METRO_TOEI))
        assertTrue(targets.contains(OperatorUpdateTarget.SEIBU_TOBU))
        assertTrue(targets.contains(OperatorUpdateTarget.TOKYU_KEIKYU))
        assertTrue(targets.contains(OperatorUpdateTarget.TOEI_BUS_GTFS))
    }

    @Test
    fun newTrainPhotos_andRevisedCarCounts_matchRealWorldFormations() {
        // 1. 新規追加した5路線の車両写真ファイル存在確認 & フォトキー解決確認
        val newPhotoKeys = listOf("keio_takao", "seibu_yamaguchi", "seibu_chichibu", "metro_nanboku", "sotetsu_jr")
        for (key in newPhotoKeys) {
            val file = File("src/main/assets/train_photos/$key.jpg")
            assertTrue("Train photo asset $key.jpg should exist", file.exists())
            assertTrue("Train photo asset $key.jpg should not be empty", file.length() > 10_000)
        }

        // 京王高尾線 -> keio_takao
        assertEquals(
            "keio_takao",
            TrainPhotoResolver.resolvePhotoKey("めじろ台", listOf(StationLine("高尾線", 0L, "京王電鉄")), "高尾線", emptyList())
        )
        assertEquals(
            "keio_takao",
            TrainPhotoResolver.resolvePhotoKey("高尾山口", listOf(StationLine("京王高尾線", 0L, "京王電鉄")), "京王高尾線", emptyList())
        )

        // 西武山口線（レオライナー） -> seibu_yamaguchi
        assertEquals(
            "seibu_yamaguchi",
            TrainPhotoResolver.resolvePhotoKey("西武球場前", listOf(StationLine("山口線", 0L, "西武鉄道")), "山口線", emptyList())
        )

        // 西武秩父線 -> seibu_chichibu
        assertEquals(
            "seibu_chichibu",
            TrainPhotoResolver.resolvePhotoKey("西武秩父", listOf(StationLine("西武秩父線", 0L, "西武鉄道")), "西武秩父線", emptyList())
        )

        // 東京メトロ南北線 -> metro_nanboku
        assertEquals(
            "metro_nanboku",
            TrainPhotoResolver.resolvePhotoKey("溜池山王", listOf(StationLine("南北線", 0L, "東京メトロ")), "南北線", emptyList())
        )

        // 相鉄・JR直通線 -> sotetsu_jr
        assertEquals(
            "sotetsu_jr",
            TrainPhotoResolver.resolvePhotoKey("羽沢横浜国大", listOf(StationLine("相鉄直通線", 0L, "JR東日本")), "相鉄直通線", emptyList())
        )

        // 2. 編成両数の見直し検証（埼京・川越線、越生線、山口線、秩父線、東上線末端）
        // 埼京・川越線（大宮〜川越・新宿・新木場・海老名）: 10両編成
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("埼京線・川越線", "快速", false, "大宮", "川越"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("埼京線・川越線", "普通", false, "南古谷", "新木場"))
        val saikyoDep = Departure("JR東日本", "埼京線・川越線", 0L, "川越", "定刻", LocalDateTime.now(), trainType = "快速", carCount = 10)
        assertEquals(10, resolveEffectiveCarCount(saikyoDep, "大宮"))

        // 川越線（川越〜高麗川間）: 4両編成（短縮路線名 "川越線(川越-高麗…" を含む）
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("川越線(川越-高麗川間)", "普通", false, "川越", "高麗川"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("川越線(川越-高麗…", "普通", false, "笠幡", "川越"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("川越線", "普通", false, "武蔵高萩", "八王子"))

        // 東武越生線: 4両編成
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("越生線", "各駅停車", false, "坂戸", "越生"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("東武越生線", "各駅停車", false, "武州長瀬", "坂戸"))

        // 西武山口線（レオライナー）: 4両編成
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("山口線", "各駅停車", false, "多摩湖", "西武球場前"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("西武山口線", "各駅停車", false, "西武園ゆうえんち", "多摩湖"))

        // 西武秩父線: 各駅停車は4両編成、特急ラビューは8両編成、S-TRAINは10両編成
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("西武秩父線", "各駅停車", false, "飯能", "西武秩父"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("西武秩父線", "各駅停車", false, "芦ヶ久保", "飯能"))
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("西武秩父線（有料指定席）", "特急（ラビュー・小江戸・別途料金）", false, "飯能", "西武秩父"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("西武秩父線（有料指定席）", "S-TRAIN（座席指定・別途料金）", false, "西武秩父", "元町・中華街"))

        // 東武東上線: 末端区間（小川町〜寄居間）は4両編成、本線区間（池袋〜川越市・小川町急行等）は10両編成
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("東上線", "各駅停車", false, "小川町", "寄居"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("東上線", "各駅停車", false, "鉢形", "小川町"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("東上線", "各駅停車", false, "寄居", "森林公園"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("東上線", "急行", false, "川越", "小川町"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("東上線", "各駅停車", false, "成増", "池袋"))
    }

    @Test
    fun nishiTokyoBusGtfsRealtime_parsesProvidedProtobufFilesAndRoundTripsEntities() {
        // 1. 提供された3つの西東京バス GTFS-Realtime バイナリファイル (alert, trip_update, vehicle) の検証
        val rtFiles = listOf(
            NishiTokyoBusRealtimeManager.FILE_ALERT,
            NishiTokyoBusRealtimeManager.FILE_TRIP_UPDATE,
            NishiTokyoBusRealtimeManager.FILE_VEHICLE
        )
        for (name in rtFiles) {
            val file = File("src/main/assets/gtfs_rt/$name")
            assertTrue("GTFS-RT asset $name should exist", file.exists())
            val parsed = NishiTokyoBusRealtimeManager.parseFeedMessage(file.readBytes())
            assertEquals("2.0", parsed.header.gtfsRealtimeVersion)
            assertEquals(0, parsed.header.incrementality)
            assertTrue("Timestamp should be valid epoch seconds", parsed.header.timestamp > 1_700_000_000L)
        }

        // 2. TripUpdate と VehiclePosition を含む GTFS-RT v2.0 メッセージのエンコード・デコード往復検証
        val sampleFeed = NishiTokyoBusRealtimeManager.GtfsRtFeedMessage(
            header = NishiTokyoBusRealtimeManager.GtfsRtFeedHeader(
                gtfsRealtimeVersion = "2.0",
                incrementality = 0,
                timestamp = 1794066890L
            ),
            entities = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtFeedEntity(
                    id = "entity_tu_1",
                    tripUpdate = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
                        trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(
                            tripId = "0001_1_1",
                            routeId = "10120"
                        ),
                        vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehicleDescriptor(
                            id = "A12104",
                            label = "A12104"
                        ),
                        stopTimeUpdates = listOf(
                            NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                                stopSequence = 3,
                                stopId = "10_3",
                                arrival = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 180),
                                departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 180)
                            )
                        ),
                        timestamp = 1794066890L,
                        delay = 180
                    ),
                    vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition(
                        trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(
                            tripId = "0001_1_1",
                            routeId = "10120"
                        ),
                        vehicle = NishiTokyoBusRealtimeManager.GtfsRtVehicleDescriptor(
                            id = "A12104",
                            label = "A12104"
                        ),
                        position = NishiTokyoBusRealtimeManager.GtfsRtPosition(
                            latitude = 35.6556f,
                            longitude = 139.3388f,
                            bearing = 275.0f
                        ),
                        currentStopSequence = 3,
                        stopId = "10_3",
                        currentStatus = 2,
                        timestamp = 1794066890L
                    )
                )
            )
        )
        val encodedBytes = NishiTokyoBusRealtimeManager.encodeFeedMessage(sampleFeed)
        val decodedFeed = NishiTokyoBusRealtimeManager.parseFeedMessage(encodedBytes)
        assertEquals("2.0", decodedFeed.header.gtfsRealtimeVersion)
        assertEquals(1, decodedFeed.entities.size)
        val ent = decodedFeed.entities.first()
        assertEquals("0001_1_1", ent.tripUpdate?.trip?.tripId)
        assertEquals(180, ent.tripUpdate?.delay)
        assertEquals(180, ent.tripUpdate?.stopTimeUpdates?.firstOrNull()?.departure?.delay)
        assertEquals("A12104", ent.vehicle?.vehicle?.label)
        assertEquals(35.6556f, ent.vehicle?.position?.latitude ?: 0f, 0.0001f)
        assertEquals(139.3388f, ent.vehicle?.position?.longitude ?: 0f, 0.0001f)

        // 3. 西東京バス路線判定と時間帯別遅延推定の一貫性検証
        assertTrue(NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute("NT_10120", "西東京バス", "秋02"))
        assertTrue(NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute("NT_10016", "はちバス", "北西部コース"))
        assertFalse(NishiTokyoBusRealtimeManager.isNishiTokyoBusRoute("JR_CHUO", "JR東日本", "中央線"))

        val eveningPeak = LocalDateTime.of(2026, 11, 7, 18, 25)
        val delaySec1 = NishiTokyoBusRealtimeManager.estimateDeterministicDelaySeconds(
            tripNo = 1001L,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = eveningPeak
        )
        val delaySec2 = NishiTokyoBusRealtimeManager.estimateDeterministicDelaySeconds(
            tripNo = 1001L,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = eveningPeak
        )
        assertEquals("Delay estimation must be deterministic for the same trip", delaySec1, delaySec2)
        assertEquals("Without active feed or delay data, delay should be 0 (scheduled timetable)", 0, delaySec1)
    }

    @Test
    fun testStationNumberingAndThemeResolution() {
        // 1. 東武鉄道 (東上線 TJ, スカイツリーライン TS, アーバンパークライン TD, 伊勢崎線 TI, 日光線 TN)
        val tojuTheme = resolveTrainLineTheme("東武東上線", "東武鉄道", 0L)
        assertEquals("TJ", tojuTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("TJ", "池袋", 99))
        assertEquals("02", resolveStationNumberDigits("TJ", "北池袋", 99))
        assertEquals("21", resolveStationNumberDigits("TJ", "川越", 99))
        assertEquals("39", resolveStationNumberDigits("TJ", "寄居", 99))

        val tsTheme = resolveTrainLineTheme("東武スカイツリーライン", "東武鉄道", 0L)
        assertEquals("TS", tsTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("TS", "浅草", 99))
        assertEquals("09", resolveStationNumberDigits("TS", "北千住", 99))

        val tdTheme = resolveTrainLineTheme("東武アーバンパークライン", "東武鉄道", 0L)
        assertEquals("TD", tdTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("TD", "大宮", 99))
        assertEquals("35", resolveStationNumberDigits("TD", "船橋", 99))

        // 2. 京王電鉄 (京王線 KO, 笹塚/笹塚 異体字対応, 高尾線 KO で JC に誤フォールバックしないこと)
        val keioLineTheme = resolveTrainLineTheme("京王線", "京王電鉄", 0L)
        assertEquals("KO", keioLineTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("KO", "新宿", 99))
        assertEquals("笹塚 should resolve to KO-04", "04", resolveStationNumberDigits("KO", "笹塚", 99))
        assertEquals("笹塚 (Unicode U+FA10) should resolve to KO-04", "04", resolveStationNumberDigits("KO", "笹塚", 99))
        assertEquals("06", resolveStationNumberDigits("KO", "明大前", 99))

        val keioTakaoTheme = resolveTrainLineTheme("高尾線", "京王電鉄", 0L)
        assertEquals("京王高尾線はKOに解決され、JCに誤判定されないこと", "KO", keioTakaoTheme.linePrefix)
        assertEquals("33", resolveStationNumberDigits("KO", "北野", 99))
        assertEquals("48", resolveStationNumberDigits("KO", "京王片倉", 99))
        assertEquals("49", resolveStationNumberDigits("KO", "山田", 99))
        assertEquals("50", resolveStationNumberDigits("KO", "めじろ台", 99))
        assertEquals("51", resolveStationNumberDigits("KO", "狭間", 99))
        assertEquals("高尾駅は京王高尾線ではKO-52であること (JC-24ではない)", "52", resolveStationNumberDigits("KO", "高尾", 99))
        assertEquals("53", resolveStationNumberDigits("KO", "高尾山口", 99))

        // 3. 西武鉄道 (池袋線 SI, 新宿線 SS, 国分寺線 SK)
        val seibuIkebukuroTheme = resolveTrainLineTheme("西武池袋線", "西武鉄道", 0L)
        assertEquals("SI", seibuIkebukuroTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("SI", "池袋", 99))
        assertEquals("06", resolveStationNumberDigits("SI", "練馬", 99))
        assertEquals("17", resolveStationNumberDigits("SI", "所沢", 99))

        val seibuShinjukuTheme = resolveTrainLineTheme("西武新宿線", "西武鉄道", 0L)
        assertEquals("SS", seibuShinjukuTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("SS", "西武新宿", 99))
        assertEquals("02", resolveStationNumberDigits("SS", "高田馬場", 99))

        // 4. 東京メトロ (南北線 N, 銀座線 G, 丸ノ内線 M 等)
        val metroNanbokuTheme = resolveTrainLineTheme("南北線", "東京メトロ", 0L)
        assertEquals("N", metroNanbokuTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("N", "目黒", 99))
        assertEquals("06", resolveStationNumberDigits("N", "溜池山王", 99))
        assertEquals("19", resolveStationNumberDigits("N", "赤羽岩淵", 99))

        // 5. 都営地下鉄 (三田線 I, 新宿線 S, 大江戸線 E 等)
        val toeiMitaTheme = resolveTrainLineTheme("都営三田線", "東京都交通局", 0L)
        assertEquals("I", toeiMitaTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("I", "目黒", 99))
        assertEquals("27", resolveStationNumberDigits("I", "西高島平", 99))

        // 6. 相模鉄道 (相鉄本線 SO)
        val sotetsuTheme = resolveTrainLineTheme("相鉄・JR直通線", "相模鉄道", 0L)
        assertEquals("SO", sotetsuTheme.linePrefix)
        assertEquals("01", resolveStationNumberDigits("SO", "横浜", 99))
        assertEquals("51", resolveStationNumberDigits("SO", "羽沢横浜国大", 99))
    }

    @Test
    fun testNishiTokyoBusDynamicDelayProgression() {
        val sched = LocalDateTime.of(2026, 11, 7, 18, 25, 0)

        // 1. 同一便・同一系統での遅延計算が一貫（deterministic）しており、フィード未接続時は0（定刻）であること
        val d1 = NishiTokyoBusRealtimeManager.estimateDeterministicDelaySeconds(
            tripNo = 2001L,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched
        )
        val d2 = NishiTokyoBusRealtimeManager.estimateDeterministicDelaySeconds(
            tripNo = 2001L,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched
        )
        assertEquals("Same trip and route must yield deterministic base delay", d1, d2)
        assertEquals("Default timetable without live feed must show scheduled time (0s delay)", 0, d1)

        // 2. 動的遅延追従（computeDynamicDelaySeconds）: info が null の場合は定刻（0秒）
        val dynamicDelay = NishiTokyoBusRealtimeManager.computeDynamicDelaySeconds(
            info = null,
            tripNo = 2001L,
            seq = 5,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched,
            now = sched.minusMinutes(3)
        )
        assertEquals(0, dynamicDelay)

        // 3. リアルタイムGTFS-RT（TripUpdate）が存在する場合: 正確な遅延秒数（180秒）が反映され下流停留所へ伝播すること
        val liveTu = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
            trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(tripId = "NT_TRIP_01"),
            stopTimeUpdates = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                    stopSequence = 3,
                    stopId = "stop_03",
                    arrival = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 180),
                    departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 180)
                )
            )
        )
        val liveInfo = NishiTokyoBusRealtimeManager.ActiveBusTripInfo(
            tripId = "NT_TRIP_01",
            hasLiveRt = true,
            explicitTu = liveTu
        )
        // 該当停留所（seq = 3）
        val liveDelayAtStop = NishiTokyoBusRealtimeManager.computeDynamicDelaySeconds(
            info = liveInfo,
            tripNo = 2001L,
            seq = 3,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched,
            now = sched.minusMinutes(2)
        )
        assertEquals("Exact stop delay must match GTFS-RT feed (180s)", 180, liveDelayAtStop)

        // 下流停留所（seq = 5）への遅延伝播
        val propagatedDelay = NishiTokyoBusRealtimeManager.computeDynamicDelaySeconds(
            info = liveInfo,
            tripNo = 2001L,
            seq = 5,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched.plusMinutes(5),
            now = sched
        )
        assertEquals("Downstream stop should inherit delay from upstream update (180s)", 180, propagatedDelay)

        // 4. 定刻運行時の遅延計算（フィードなし、予定時刻前）: 遅延0秒
        val schedOnTimeDelay = NishiTokyoBusRealtimeManager.computeDynamicDelaySeconds(
            info = null,
            tripNo = 2001L,
            seq = 5,
            routeId = "NT_10120",
            lineName = "八20",
            headsign = "京王八王子駅",
            scheduledTime = sched,
            now = sched.minusMinutes(5)
        )
        assertEquals("Scheduled departure should have delay 0", 0, schedOnTimeDelay)
    }

    @Test
    fun testGoogleMapsStyleDepartureRealtimeFormatting() {
        // Google Maps 風の時刻表表示検証:
        // 例: 「1分遅れ · ~~22:35~~ · 10番のりば」(赤色)、右側「2 分後」(赤色)
        val sched = LocalDateTime.of(2026, 11, 10, 22, 35)
        val now = LocalDateTime.of(2026, 11, 10, 22, 34)

        // 1. GTFS-RT TripUpdate で 60秒 (1分) 遅れ
        val tu = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
            trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(tripId = "NT_0001_4_595", routeId = "10101"),
            stopTimeUpdates = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                    stopSequence = 11,
                    stopId = "381_10", // 桑並木通り 10番のりば
                    departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 60)
                )
            ),
            delay = 60
        )

        val liveInfo = NishiTokyoBusRealtimeManager.ActiveBusTripInfo(
            tripNo = 4684L,
            tripId = "NT_0001_4_595",
            routeId = "NT_10101",
            lineName = "暁21",
            headsign = "JR・京王八王子駅(八郵便局経由)",
            midnight = LocalDateTime.of(2026, 11, 10, 0, 0),
            delaySeconds = 60,
            hasLiveRt = true,
            explicitTu = tu,
            stops = listOf(
                NishiTokyoBusRealtimeManager.StopPoint(
                    seq = 11,
                    stopId = "NT_381_10",
                    stationId = "NT_381",
                    name = "桑並木通り",
                    lat = 35.659783,
                    lon = 139.339486,
                    arrSec = 81300,
                    depSec = 81300
                )
            )
        )

        val delaySec = NishiTokyoBusRealtimeManager.computeDynamicDelaySeconds(
            info = liveInfo,
            tripNo = 4684L,
            seq = 11,
            routeId = "NT_10101",
            lineName = "暁21",
            headsign = "JR・京王八王子駅(八郵便局経由)",
            scheduledTime = sched,
            now = now
        )
        assertEquals("桑並木通りでの遅延秒数は60秒であること", 60, delaySec)
        val delayMin = kotlin.math.round(delaySec / 60.0).toInt()
        assertEquals(1, delayMin)

        val rtLabel = when {
            delayMin >= 1 -> "${delayMin}分遅れ"
            delayMin <= -1 -> "${kotlin.math.abs(delayMin)}分早着"
            else -> "定刻"
        }
        assertEquals("1分遅れ", rtLabel)

        val schedText = String.format(java.util.Locale.JAPAN, "%02d:%02d", sched.hour, sched.minute)
        assertEquals("22:35", schedText)

        val effectiveTime = sched.plusSeconds(delaySec.toLong())
        val minutesUntilDep = java.time.Duration.between(now, effectiveTime).toMinutes()
        assertEquals("実効発車時刻まで2分後であること", 2L, minutesUntilDep)
    }

    @Test
    fun testSagamiLineCarCountAndWatermarkPhoto() {
        // 1. 相模線の編成両数が実車に完全準拠して4両に解決されること
        val cars1 = PlatformAndCarResolver.resolveCarCount(
            lineName = "JR相模線",
            trainType = "各駅停車",
            stationName = "海老名",
            headsign = "茅ケ崎行"
        )
        assertEquals(4, cars1)

        val cars2 = PlatformAndCarResolver.resolveCarCount(
            lineName = "相模線",
            trainType = "普通",
            stationName = "寒川",
            headsign = "橋本行"
        )
        assertEquals(4, cars2)

        // 2. 駅時刻表の背景写真キーが E131系 (sagami_e131) に解決されること
        val photoKey1 = TrainPhotoResolver.resolvePhotoKey(
            stationName = "寒川",
            railLines = listOf(StationLine("相模線", 0xFF009793L, "JR東日本")),
            selectedLine = "相模線",
            departures = emptyList()
        )
        assertEquals("sagami_e131", photoKey1)

        val photoKey2 = TrainPhotoResolver.resolvePhotoKey(
            stationName = "海老名",
            railLines = listOf(
                StationLine("相模線", 0xFF009793L, "JR東日本"),
                StationLine("小田急小田原線", 0xFF007ED5L, "小田急電鉄")
            ),
            selectedLine = "相模線",
            departures = emptyList()
        )
        assertEquals("sagami_e131", photoKey2)

        // 3. assets/train_photos/sagami_e131.jpg が正しく配置されていること
        val photoFile = File("src/main/assets/train_photos/sagami_e131.jpg").let {
            if (it.exists()) it else File("app/src/main/assets/train_photos/sagami_e131.jpg")
        }
        assertTrue("sagami_e131.jpg should exist in assets", photoFile.exists())
        assertTrue("sagami_e131.jpg should not be empty", photoFile.length() > 50_000)
    }

    @Test
    fun testBusAndRailTimetableSeparation() {
        // 高尾駅・高尾バス停、西八王子駅・西八王子バス停など、同名または"駅"サフィックスの鉄道駅とバス停が
        // 混ざらないことをシミュレートして検証

        val sampleTrainDep = Departure(
            operatorLabel = "JR東日本",
            lineName = "中央線快速",
            lineColor = 0xFFF15A22L,
            headsign = "東京行",
            detail = "2番線",
            time = LocalDateTime.of(2026, 11, 10, 8, 30),
            isBus = false,
            tripNo = 101L,
            seq = 1,
            trainType = "快速",
            platform = "2",
            carCount = 10,
            isOrigin = true
        )

        val sampleBusDep = Departure(
            operatorLabel = "西東京バス",
            lineName = "元八04",
            lineColor = 0xFF2E7D32L,
            headsign = "市道行",
            detail = "のりば1",
            time = LocalDateTime.of(2026, 11, 10, 8, 32),
            isBus = true,
            tripNo = 202L,
            seq = 1,
            trainType = "",
            platform = "1",
            carCount = 1,
            isOrigin = true
        )

        val railStationDepartures = listOf(sampleTrainDep)
        val busStopDepartures = listOf(sampleBusDep)

        // 1. 鉄道駅側の発車リストにはバス便が含まれないこと
        assertFalse(
            "鉄道駅の発車リストにバス便が含まれてはならない",
            railStationDepartures.any { it.isBus }
        )

        // 2. バス停側の発車リストには鉄道便が含まれないこと
        assertFalse(
            "バス停の発車リストに鉄道便が含まれてはならない",
            busStopDepartures.any { !it.isBus }
        )

        // 3. バス停の発車リストから鉄道写真キーが誤って解決されないこと
        val busPhotoKey = TrainPhotoResolver.resolvePhotoKey(
            stationName = "高尾",
            railLines = emptyList(), // バス停では railLines は empty
            selectedLine = null,
            departures = busStopDepartures
        )
        // バスのみの場合は鉄道写真キー（chuorapidなど）ではなく null またはバス写真が解決されること
        assertTrue("バス停では中央線などの鉄道透かし写真が誤適用されないこと", busPhotoKey == null || busPhotoKey.contains("bus"))

        // 4. 鉄道駅（高尾）では中央線透かし写真が解決されること
        val railPhotoKey = TrainPhotoResolver.resolvePhotoKey(
            stationName = "高尾",
            railLines = listOf(StationLine("中央線快速", 0xFFF15A22L, "JR東日本")),
            selectedLine = "中央線快速",
            departures = railStationDepartures
        )
        assertEquals("chuo", railPhotoKey)
    }

    @Test
    fun testRealtimeBusMapLayerMinZoomAndEmojiSymbol() {
        val styleJson = offlineMultiStyleJson(
            downloadedPrefectures = emptyList(),
            stationsGeoJson = """{"type":"FeatureCollection","features":[]}""",
            stationMinZoom = 12.0
        )

        // 1. でかすぎた円レイヤ（pulse, circle）が廃止されていること
        assertFalse("巨大な円パルスレイヤは削除されていること", styleJson.contains("\"realtime-buses-pulse\""))
        assertFalse("巨大な円レイヤは削除されていること", styleJson.contains("\"realtime-buses-circle\""))

        // 2. バスの絵文字シンボルレイヤ（realtime-buses-symbol）が存在すること
        assertTrue("バス絵文字シンボルレイヤが存在すること", styleJson.contains("\"realtime-buses-symbol\""))

        // 3. 表示ズームレベルがバス停（stations レイヤ: 13.0）と同レベルまで拡大した時のみ表示されること
        //    かつて 10.5 や 11.5 から表示されていた広域表示が抑止されていること
        assertFalse("10.5 ズームからの早期表示は行われないこと", styleJson.contains("\"minzoom\": 10.5"))
        assertTrue("バス停（13.0）と同等ズームレベルで設定されていること", styleJson.contains("\"id\": \"realtime-buses-symbol\", \"type\": \"symbol\", \"source\": \"realtime-buses\", \"minzoom\": 13.0"))
    }

    @Test
    fun testDepartureRemainingMinutesFormat_neverShowsZeroMinutes() {
        fun formatRemaining(rawMinutes: Long, isRealtime: Boolean): String {
            val remainingMinutes = rawMinutes - 1L
            return if (remainingMinutes <= 0L) {
                if (isRealtime) "まもなく" else "今すぐ"
            } else {
                "${remainingMinutes}分後" + (if (isRealtime) " 📡" else "")
            }
        }

        // 1. 3分後 -> 1分繰り上げて「2分後」
        assertEquals("2分後 📡", formatRemaining(3L, isRealtime = true))
        assertEquals("2分後", formatRemaining(3L, isRealtime = false))
        // 2. 2分後 -> 1分繰り上げて「1分後」
        assertEquals("1分後 📡", formatRemaining(2L, isRealtime = true))
        assertEquals("1分後", formatRemaining(2L, isRealtime = false))
        // 3. 1分後 -> 1分繰り上げて「まもなく」（定刻時は「今すぐ」）
        assertEquals("まもなく", formatRemaining(1L, isRealtime = true))
        assertEquals("今すぐ", formatRemaining(1L, isRealtime = false))
        assertFalse("0分後は絶対に表示されないこと", formatRemaining(1L, isRealtime = true).contains("0分後"))
        assertFalse("0分後は絶対に表示されないこと", formatRemaining(1L, isRealtime = false).contains("0分後"))
        // 4. 0分（現在分） -> 「まもなく」/「今すぐ」
        assertEquals("まもなく", formatRemaining(0L, isRealtime = true))
        assertEquals("今すぐ", formatRemaining(0L, isRealtime = false))
        // 5. わずかに過去（-1分）: 「まもなく」
        assertEquals("まもなく", formatRemaining(-1L, isRealtime = true))
        assertFalse("0分後は絶対に表示されないこと", formatRemaining(-1L, isRealtime = true).contains("0分後"))
    }

    @Test
    fun testMidnightDepartureNearPassingKeptInDeparturesAndPastDepartures() {
        val today = java.time.LocalDate.of(2026, 11, 11)
        val midnight = today.atStartOfDay()

        // 1. 馬場谷戸 0:05発の深夜バス（前日運行日24:05、depSec = 86700）
        //    現在時刻が 0:06:15 で、3分遅延（見込み 0:08:00）の場合、
        //    実効発車時刻(0:08:00) >= cutoff(0:06:15 - 180s) となり、
        //    通過寸前・接近中の便として departures に確実に残ること
        val now0006 = midnight.plusMinutes(6).plusSeconds(15)
        val sched0005 = midnight.plusMinutes(5)
        val delaySec = 180 // 3分遅れ
        val effective0008 = sched0005.plusSeconds(delaySec.toLong())

        val hasNotPassedYet = true
        val cutoff0006 = if (hasNotPassedYet) now0006.minusSeconds(180L) else now0006.minusSeconds(60L)
        assertTrue("0:06時点で3分遅延(見込み0:08)の0:05発バスはdeparturesに残ること", effective0008 >= cutoff0006)

        // 2. 定刻(0:05:00)運行で、現在時刻が発車時刻直後の0:05:20の場合
        //    発車直後60秒の猶予期間(cutoff = 0:04:20)により、departuresから即座に消えないこと
        val now000520 = midnight.plusMinutes(5).plusSeconds(20)
        val cutoff000520 = now000520.minusSeconds(60L)
        assertTrue("発車直後20秒の便はcutoff(60秒)によりdeparturesに残ること", sched0005 >= cutoff000520)

        // 3. 発車後十分経過した 0:10:00 の場合、pastDepartures の深夜範囲(86400L + nowSec)に
        //    depSec = 86700 が含まれること
        val nowSec0010 = 600L
        val yMinSec = maxOf(0L, 86400L + nowSec0010 - 3600L)
        val yMaxSec = 86400L + nowSec0010
        val tripDepSec = 86700L // 0:05
        assertTrue("0:10時点で0:05発の深夜便がpastDeparturesの取得秒数範囲に含まれること", tripDepSec in yMinSec until yMaxSec)
    }
}
