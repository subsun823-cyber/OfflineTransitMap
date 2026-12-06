package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class JrEastRealtimeManagerTest {

    @Test
    fun identifiesJrEastRoutesAndExtractsTrainNumbers() {
        assertTrue(JrEastRealtimeManager.isJrEastRoute("JR_11", "JR東日本", "中央線快速"))
        assertTrue(JrEastRealtimeManager.isJrEastRoute("JR_18", "JR東日本", "常磐線快速"))
        assertFalse(JrEastRealtimeManager.isJrEastRoute("NT_1", "西東京バス", "ひ01"))

        assertEquals("1120707H", JrEastRealtimeManager.stripJrPrefix("JR_1120707H"))
        assertEquals("707H", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_1120707H"))
        assertEquals("3001M", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_1003001M"))
        assertEquals("723T", JrEastRealtimeManager.extractTrainNumberFromTripId("1120723T"))
        // 拡張バンドル(chuo_main.bundle)のあずさ・かいじ・富士回遊の列番抽出
        assertEquals("13M", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_CHUO_EXT:HOL_DLTD_13M_343"))
        assertEquals("5004M", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_CHUO_EXT:WKD_ULTD_5004M_17"))
        assertEquals("3115M", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_CHUO_EXT:HOL_DLTD_3115M_345"))
        assertEquals("2115M", JrEastRealtimeManager.extractTrainNumberFromTripId("JR_CHUO_EXT:HOL_DLTD_2115M_344"))

        // 臨時特急（8000/9000番台）判定
        assertTrue(JrEastRealtimeManager.isTemporarySeasonalTrainNumber("8170M"))
        assertTrue(JrEastRealtimeManager.isTemporarySeasonalTrainNumber("9021M"))
        assertFalse(JrEastRealtimeManager.isTemporarySeasonalTrainNumber("13M"))
        assertFalse(JrEastRealtimeManager.isTemporarySeasonalTrainNumber("5004M"))
        assertFalse(JrEastRealtimeManager.isTemporarySeasonalTrainNumber("3115M"))

        // 正式号数入り名称の保持
        assertEquals("特急あずさ13号", JrEastRealtimeManager.resolveDisplayLineNameAndColor("中央本線特急", "特急あずさ13号", "松本").first)
    }

    @Test
    fun rejectsStaleBundledOrCachedDelayTimestamps() {
        val staleTs = JrEastRealtimeManager.parseOdptIsoEpochSeconds("2026-11-23T08:16:46+09:00")
        assertTrue("Expected positive epoch for ISO dc:date", staleTs > 1_700_000_000L)

        // 翌日 18:35 時点では前日 08:16 のスナップショットは明確に期限切れ（遅延表示しない）
        val nextDayEvening = java.time.LocalDateTime.of(2026, 11, 24, 18, 35)
        assertFalse(JrEastRealtimeManager.isTimestampFresh(staleTs, nextDayEvening))

        // 3分後の鮮度内であれば有効
        val threeMinLater = java.time.LocalDateTime.of(2026, 11, 23, 8, 19, 46)
        assertTrue(JrEastRealtimeManager.isTimestampFresh(staleTs, threeMinLater))

        // 15分後は期限切れ
        val fifteenMinLater = java.time.LocalDateTime.of(2026, 11, 23, 8, 31, 46)
        assertFalse(JrEastRealtimeManager.isTimestampFresh(staleTs, fifteenMinLater))
    }

    @Test
    fun parsesOfficialJrEastPublicTrainInfoHtmlAndResolvesTakaoOriginPlatform() {
        val sampleHtml = """
            <li class="traininfo-routes__table__item">
              <p class="traininfo-routes__title"><span class="traininfo-routes__name">中央本線</span></p>
              <a class="traininfo-routes__info">
                <p class="traininfo-routes__status delay"><span>遅延</span></p>
                <p class="traininfo-routes__note">中央本線は、横浜線内での線路に人立入の影響で、高尾～小淵沢駅間の上下線の一部列車に遅れがでています。</p>
              </a>
            </li>
            <li class="traininfo-routes__table__item">
              <p class="traininfo-routes__title"><span class="traininfo-routes__name">上越線</span></p>
              <a class="traininfo-routes__info">
                <p class="traininfo-routes__status normal"><span>平常運転</span></p>
              </a>
            </li>
        """.trimIndent()

        val parsed = JrEastRealtimeManager.parseJrEastPublicTrainInfoHtml(sampleHtml, 1_795_515_000L)
        assertEquals(2, parsed.size)
        assertEquals("中央本線", parsed[0].lineNameJa)
        assertEquals("delay", parsed[0].statusKind)
        assertTrue(parsed[0].noteText.contains("高尾～小淵沢"))
        assertEquals("上越線", parsed[1].lineNameJa)
        assertEquals("normal", parsed[1].statusKind)

        // 高尾始発の中央本線普通（小淵沢行・甲府行）は4番線固定ではなく2番線になること
        val takaoOriginLocal = PlatformAndCarResolver.resolvePlatform(
            stationName = "高尾",
            lineName = "中央本線",
            headsign = "小淵沢",
            rawPlatform = null,
            isBus = false,
            seq = 1,
            time = java.time.LocalDateTime.of(2026, 11, 24, 17, 17),
            trainType = "普通",
            fromName = "高尾",
            toName = "小淵沢"
        )
        assertEquals("2番線", takaoOriginLocal)
    }

    @Test
    fun parsesDokoTrainPerTrainDelayMinutes() {
        val sampleJson = """
            {
              "data": {
                "1421": {
                  "trains": {
                    "447M:2241805300-2251115040": { "info": { "latency": 12, "lvl": "1", "adate": 1795518629 } },
                    "5045M:2241601010-2251115040": { "info": { "latency": 28, "lvl": "1", "adate": 1795516751 } },
                    "1023M:3000000320-2251111140": { "spd": { "status": "T" } }
                  }
                },
                "145": {
                  "trains": {
                    "1905:2241820120-2241820240": { "info": { "latency": 6, "lvl": "1", "adate": 1795518309 } }
                  }
                }
              }
            }
        """.trimIndent()

        val parsed = JrEastRealtimeManager.parseDokoTrainInfoJson(sampleJson)
        assertEquals(3, parsed.size)
        val m447 = parsed.first { it.trainNumber == "447M" }
        assertEquals("中央本線", m447.lineNameJa)
        assertEquals(12, m447.delayMinutes)
        val m5045 = parsed.first { it.trainNumber == "5045M" }
        assertEquals("中央本線", m5045.lineNameJa)
        assertEquals(28, m5045.delayMinutes)
        val t1905 = parsed.first { it.trainNumber == "1905" }
        assertEquals("青梅線", t1905.lineNameJa)
        assertEquals(6, t1905.delayMinutes)
    }

    @Test
    fun parsesBundledJrEastGtfsRtProtobufFeeds() {
        val assetDir = File("src/main/assets/gtfs_rt").let {
            if (it.exists()) it else File("app/src/main/assets/gtfs_rt")
        }
        val tripUpdateFile = File(assetDir, JrEastRealtimeManager.FILE_TRIP_UPDATE)
        val vehicleFile = File(assetDir, JrEastRealtimeManager.FILE_VEHICLE)
        val odptJsonFile = File(assetDir, JrEastRealtimeManager.FILE_ODPT_TRAIN_JSON)

        assertTrue("Missing ${tripUpdateFile.path}", tripUpdateFile.exists())
        assertTrue("Missing ${vehicleFile.path}", vehicleFile.exists())
        assertTrue("Missing ${odptJsonFile.path}", odptJsonFile.exists())

        val tuMsg = NishiTokyoBusRealtimeManager.parseFeedMessage(tripUpdateFile.readBytes())
        assertTrue("Expected > 100 JR East trip_update entities, got ${tuMsg.entities.size}", tuMsg.entities.size > 100)
        val sampleTu = tuMsg.entities.firstNotNullOfOrNull { it.tripUpdate }
        assertTrue("Expected non-empty tripId", !sampleTu?.trip?.tripId.isNullOrBlank())

        // JR東日本GTFS-RTのStopTimeEvent.time（予測Unix時刻）が正しくデコードできていることを検証
        val withPredictedTime = tuMsg.entities.count { e ->
            val tu = e.tripUpdate ?: return@count false
            tu.stopTimeUpdates.any { (it.departure?.time ?: it.arrival?.time ?: 0L) > 1_700_000_000L }
        }
        assertTrue("Expected > 100 trips with predicted epoch timestamps, got $withPredictedTime", withPredictedTime > 100)

        // 予測時刻(time)と予定時刻の差分から実測遅延秒数を算出できることを検証
        val firstStu = sampleTu!!.stopTimeUpdates.first()
        val predEpoch = firstStu.departure?.time ?: firstStu.arrival!!.time
        val schedMinus180 = java.time.Instant.ofEpochSecond(predEpoch - 180L)
            .atZone(java.time.ZoneId.of("Asia/Tokyo")).toLocalDateTime()
        assertEquals(180, JrEastRealtimeManager.delayAtSeqFromTripUpdate(sampleTu, firstStu.stopSequence, schedMinus180))

        // odpt_jreast_train.json に遅延データが含まれていることを検証
        val jsonText = odptJsonFile.readText(Charsets.UTF_8)
        assertTrue(
            "Expected delayed train entries in odpt_jreast_train.json",
            Regex("\"odpt:delay\"\\s*:\\s*[1-9]\\d*").containsMatchIn(jsonText)
        )

        val vehMsg = NishiTokyoBusRealtimeManager.parseFeedMessage(vehicleFile.readBytes())
        assertTrue("Expected > 100 JR East vehicle entities, got ${vehMsg.entities.size}", vehMsg.entities.size > 100)
    }

    @Test
    fun resolvesOdptRomajiStationIdsToJapanese() {
        assertEquals("kokubunji", JrEastRealtimeManager.hiraganaToNormalizedRomaji("こくぶんじ"))
        assertEquals("omiya", JrEastRealtimeManager.hiraganaToNormalizedRomaji("おおみや"))
        assertEquals("fuchuhonmachi", JrEastRealtimeManager.hiraganaToNormalizedRomaji("ふちゅうほんまち"))
        assertEquals("kaihinmakuhari", JrEastRealtimeManager.hiraganaToNormalizedRomaji("かいひんまくはり"))

        assertEquals("河辺", JrEastRealtimeManager.resolveJapaneseStationName(null, "odpt.Station:JR-East.Ome.Kabe"))
        assertEquals("小作", JrEastRealtimeManager.resolveJapaneseStationName(null, "odpt.Station:JR-East.Ome.Ozaku"))
        assertEquals("国分寺", JrEastRealtimeManager.resolveJapaneseStationName(null, "odpt.Station:JR-East.ChuoRapid.Kokubunji"))
        assertEquals("高輪ゲートウェイ", JrEastRealtimeManager.resolveJapaneseStationName(null, "odpt.Station:JR-East.Yamanote.TakanawaGateway"))
    }

    @Test
    fun analyzesDetailedSectionProgressAndPositionText() {
        val mid = JrEastRealtimeManager.projectGpsProgress(35.659, 139.381, 35.679, 139.394, 35.669, 139.3875)
        assertTrue("Expected ~0.5 progress, got $mid", mid in 0.45f..0.55f)

        val runningText = JrEastRealtimeManager.buildDetailedPositionText(
            fromName = "豊田",
            nextName = "日野",
            isRunningBetween = true,
            progress = 0.58f,
            sectionDurationSec = 180,
            prevDepText = "09:43発",
            nextArrText = "09:46着"
        )
        assertTrue(runningText.contains("豊田〜日野"))
        assertTrue(runningText.contains("58%"))
        assertTrue(runningText.contains("日野まであと"))

        val approachingText = JrEastRealtimeManager.buildDetailedPositionText(
            fromName = "豊田",
            nextName = "日野",
            isRunningBetween = true,
            progress = 0.88f,
            sectionDurationSec = 180,
            prevDepText = "09:43発",
            nextArrText = "09:46着"
        )
        assertTrue(approachingText.contains("まもなく 日野"))

        val stoppedText = JrEastRealtimeManager.buildDetailedPositionText(
            fromName = "豊田",
            nextName = "日野",
            isRunningBetween = false,
            progress = 0f,
            sectionDurationSec = 180,
            prevDepText = "09:43発",
            nextArrText = "09:46着"
        )
        assertTrue(stoppedText.contains("豊田駅 停車中"))
        assertTrue(stoppedText.contains("09:43発予定"))
        assertTrue(stoppedText.contains("次は日野 09:46着"))
    }

    @Test
    fun interpolatesAlongCurvedTrackAndResolvesAllJrIcons() {
        // 湾曲した線路（L字カーブ）の50%位置が直線ショートカットではなくカーブ頂点上に乗ることを検証
        val curve = listOf(Pair(35.0, 139.0), Pair(35.0, 139.01), Pair(35.01, 139.01))
        val mid = JrEastRealtimeManager.interpolatePointAlongPolyline(curve, 0.5)
        assertTrue("Expected point near bend (35.0, 139.01), got $mid", kotlin.math.abs(mid.second - 139.01) < 0.002)

        // 線路外のGPS点が最も近い線路上へスナップされることを検証
        val snapped = JrEastRealtimeManager.snapPointToPolyline(curve, 35.005, 139.013)
        assertEquals(35.005, snapped.first, 0.0005)
        assertEquals(139.01, snapped.second, 0.0005)

        // 相鉄直通線・伊東線・吾妻線・上越線・久留里線などが中央線アイコンにならないことを検証
        assertEquals("sotetsu_12000", TrainFrontIconResolver.resolveIconKey("相鉄直通線", "JR東日本"))
        assertEquals("shonan_tokaido", TrainFrontIconResolver.resolveIconKey("伊東線", "JR東日本"))
        assertEquals("ryomo_211", TrainFrontIconResolver.resolveIconKey("吾妻線", "JR東日本"))
        assertEquals("ryomo_211", TrainFrontIconResolver.resolveIconKey("上越線", "JR東日本"))
        assertEquals("suigun_e130", TrainFrontIconResolver.resolveIconKey("久留里線", "JR東日本"))
        assertEquals("hachiko_south", TrainFrontIconResolver.resolveIconKey("川越線(川越-高麗川間)", "JR東日本"))
        assertEquals("sobu_yokosuka_rapid", TrainFrontIconResolver.resolveIconKey("総武快速線", "JR東日本"))

        // 特急列車の正式愛称名解決（中央・総武各駅停車+特急 -> 特急 あずさ・富士回遊 等）
        assertEquals("特急 あずさ・富士回遊", JrEastRealtimeManager.resolveDisplayLineNameAndColor("中央・総武各駅停車", "特急", "松本・河口湖").first)
        assertEquals("特急 かいじ", JrEastRealtimeManager.resolveDisplayLineNameAndColor("中央線快速", "特急", "甲府").first)
        assertEquals("特急 あずさ", JrEastRealtimeManager.resolveDisplayLineNameAndColor("中央・総武各駅停車", "特急", "千葉").first)
        assertEquals("特急 ひたち", JrEastRealtimeManager.resolveDisplayLineNameAndColor("常磐線", "特急", "いわき").first)
        assertEquals("特急 草津・四万", JrEastRealtimeManager.resolveDisplayLineNameAndColor("吾妻線", "特急", "長野原草津口").first)
        assertEquals("特急 踊り子", JrEastRealtimeManager.resolveDisplayLineNameAndColor("東海道線", "特急", "伊豆急下田").first)
    }

    @Test
    fun lowBandwidthHelperHandlesGzipAndTimeouts() {
        // 128kbps低速回線ではタイムアウトを十分延長することを検証
        val (lowConn, lowRead) = LowBandwidthHttpHelper.resolveTimeoutsMs(isLowBandwidth = true, attempt = 0)
        assertTrue("Expected low-bw connect timeout >= 15s, got $lowConn", lowConn >= 15_000)
        assertTrue("Expected low-bw read timeout >= 40s, got $lowRead", lowRead >= 40_000)

        // GZIP圧縮ペイロードの自動展開を検証
        val original = """{"odpt:delay":120,"line":"中央線快速"}""".repeat(20).toByteArray(Charsets.UTF_8)
        val baos = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(baos).use { it.write(original) }
        val compressed = baos.toByteArray()
        assertTrue("Expected gzip to shrink payload", compressed.size < original.size / 3)

        val (decoded, wasGzip) = LowBandwidthHttpHelper.decodeMaybeGzip(compressed, "gzip")
        assertTrue(wasGzip)
        assertEquals(String(original, Charsets.UTF_8), String(decoded, Charsets.UTF_8))

        // 非圧縮ペイロードはそのまま透過
        val (plain, wasGzipPlain) = LowBandwidthHttpHelper.decodeMaybeGzip(original, null)
        assertFalse(wasGzipPlain)
        assertEquals(String(original, Charsets.UTF_8), String(plain, Charsets.UTF_8))
    }

    @Test
    fun mergesCoupledKaijiAndFujiExcursionIntoTwelveCarTrain() {
        val kaiji = JrEastRealtimeManager.RealtimeJrTrain(
            id = "TT_345",
            trainNumber = "3115M",
            lineName = "特急かいじ15号",
            lineColorHex = "#7E22CE",
            iconKey = "chuo_e353",
            lat = 35.662,
            lon = 139.380,
            delayMinutes = 0,
            cars = 9,
            fromStationName = "立川",
            toStationName = "八王子",
            destinationName = "甲府",
            sectionText = "立川〜八王子間を走行中",
            isRunningBetweenStations = true,
            sectionProgress = 0.5f,
            nextStationName = "八王子",
            prevDepTimeText = "10:53発",
            nextArrTimeText = "11:02着"
        )
        val fuji = kaiji.copy(
            id = "TT_344",
            trainNumber = "2115M",
            lineName = "特急富士回遊15号",
            cars = 3,
            destinationName = "河口湖"
        )
        val merged = JrEastRealtimeManager.mergeCoupledChuoLtdExpTrains(listOf(kaiji, fuji))
        assertEquals(1, merged.size)
        val train = merged.first()
        assertEquals("特急かいじ15号・富士回遊15号", train.lineName)
        assertEquals("3115M・2115M", train.trainNumber)
        assertEquals(12, train.cars)
        assertEquals("甲府・河口湖", train.destinationName)
    }

    @Test
    fun ensuresIntermediateStationDwellWindow() {
        // 途中駅1はGTFS上arr==dep(0秒停車) -> 20秒停車ウィンドウを確保
        // 途中駅2は単線交換待ち等で120秒停車 -> 実ダイヤの120秒停車をそのまま維持
        val arr = intArrayOf(36000, 36180, 36360, 36660)
        val dep = intArrayOf(36000, 36180, 36480, 36660)
        val (effArr, effDep) = JrEastRealtimeManager.computeEffectiveStopWindows(arr, dep)

        assertEquals(36000, effDep[0])
        assertEquals(36160, effArr[1]) // 20秒前に到着して停車
        assertEquals(36180, effDep[1])
        assertEquals(36360, effArr[2]) // 実120秒停車を維持
        assertEquals(36480, effDep[2])
        assertEquals(36660, effArr[3])
    }

    @Test
    fun preventsCrossLineDelayAndPhantomDelayLeaks() {
        // 1. JR東海はJR東日本リアルタイム対象外であること（同名列番での他路線遅延誤取得を防止）
        assertFalse(JrEastRealtimeManager.isJrEastRoute("JR_CENTRAL_TOKAIDO:TOKAIDO_MAIN", "JR東海", "東海道本線"))
        assertFalse(JrEastRealtimeManager.isJrEastRoute("JR_CENTRAL_TOKAIDO:SUNRISE", "JR東海", "サンライズ出雲・瀬戸"))
        assertTrue(JrEastRealtimeManager.isJrEastRoute("JR_43", "JR東日本", "横浜線"))
        assertTrue(JrEastRealtimeManager.isJrEastRoute("JR_13", "JR東日本", "八高線"))

        // 2. GTFS trip_id の2桁路線コード抽出
        assertEquals("43", JrEastRealtimeManager.extractJrGtfsRouteCode("JR_4320847K"))
        assertEquals("30", JrEastRealtimeManager.extractJrGtfsRouteCode("3001847K"))
        assertEquals("13", JrEastRealtimeManager.extractJrGtfsRouteCode("JR_1321071E"))
        assertEquals(null, JrEastRealtimeManager.extractJrGtfsRouteCode("JR_CHUO_EXT:HOL_DLTD_13M_343"))

        // 3. 同一路線系統の厳密判定（別路線や空文字での誤一致を完全禁止）
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("横浜線", "埼京線・川越線"))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("横浜線", "京浜東北線・根岸線"))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("常磐線", "常磐線各駅停車"))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("中央・総武各駅停車", "中央線快速"))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("川越線(川越-高麗川間)", "埼京線・川越線"))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("横浜線", ""))
        assertFalse(JrEastRealtimeManager.isSameJrLineFamily("", "横浜線"))
        assertTrue(JrEastRealtimeManager.isSameJrLineFamily("京浜東北線", "京浜東北線・根岸線"))
        assertTrue(JrEastRealtimeManager.isSameJrLineFamily("総武線快速", "総武快速線"))
        assertTrue(JrEastRealtimeManager.isSameJrLineFamily("埼京線", "埼京線・川越線"))
        assertTrue(JrEastRealtimeManager.isSameJrLineFamily("中央線快速", "中央本線"))

        // 4. delayAtSeqFromTripUpdate: stop_sequence 不一致で別駅時刻差分から偽の遅延(+28分等)を作らないこと
        val baseTime = java.time.LocalDateTime.of(2026, 11, 29, 9, 50, 0)
        val baseEpoch = baseTime.atZone(java.time.ZoneId.of("Asia/Tokyo")).toEpochSecond()
        val fakeOtherStopTu = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
            trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(
                tripId = "4320847K",
                routeId = "",
                startTime = "",
                startDate = "20261129"
            ),
            stopTimeUpdates = listOf(
                // seq=25 に 28分後 (10:18) の時刻が入っているだけ（seq=18 は未収録）
                NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                    stopSequence = 25,
                    stopId = "",
                    arrival = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 0, time = baseEpoch + 28 * 60),
                    departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 0, time = baseEpoch + 28 * 60)
                )
            ),
            delay = 0
        )
        assertEquals(0, JrEastRealtimeManager.delayAtSeqFromTripUpdate(fakeOtherStopTu, seq = 18, scheduledTime = baseTime))

        // 5. 60秒未満のポーリング秒丸め誤差 (+46秒) や 通過済み過去駅の揺らぎ (+105秒) を遅延扱いしないこと
        val jitterTu = NishiTokyoBusRealtimeManager.GtfsRtTripUpdate(
            trip = NishiTokyoBusRealtimeManager.GtfsRtTripDescriptor(
                tripId = "1120707H",
                routeId = "",
                startTime = "",
                startDate = "20261129"
            ),
            stopTimeUpdates = listOf(
                NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                    stopSequence = 3,
                    stopId = "",
                    departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 0, time = baseEpoch + 46)
                ),
                NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate(
                    stopSequence = 4,
                    stopId = "",
                    departure = NishiTokyoBusRealtimeManager.GtfsRtStopTimeEvent(delay = 0, time = baseEpoch + 105)
                )
            ),
            delay = 0
        )
        assertEquals(0, JrEastRealtimeManager.delayAtSeqFromTripUpdate(jitterTu, seq = 3, scheduledTime = baseTime))
        // 既に通過済みの駅 (predictedEpoch <= pastCutoffEpochSec) は過去ポーリング誤差を除外
        assertEquals(
            0,
            JrEastRealtimeManager.delayAtSeqFromTripUpdate(
                jitterTu,
                seq = 4,
                scheduledTime = baseTime,
                pastCutoffEpochSec = baseEpoch + 300
            )
        )
        // startDate が異なる日（前日フィード等）は遅延採用しない
        val wrongDateTime = java.time.LocalDateTime.of(2026, 11, 30, 9, 50, 0)
        assertEquals(0, JrEastRealtimeManager.delayAtSeqFromTripUpdate(jitterTu, seq = 4, scheduledTime = wrongDateTime))
    }
}
