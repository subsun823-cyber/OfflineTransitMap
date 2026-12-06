package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OfflineTripPlannerTest {

    private val fixedNow = LocalDateTime.of(2026, 11, 27, 8, 30)

    @Test
    fun parseUserTurn_initialPrompt_extractsAreaDurationDeadlineAndAvoidPaid() {
        val initial = TripPlanPreferences()
        val (prefs, summary) = OfflineTripPlannerEngine.parseUserTurn(
            input = "高尾で半日、特急なしで17時までに帰りたい",
            current = initial,
            defaultOriginName = "新宿駅",
            defaultOriginLoc = Pair(35.6896, 139.7006),
            now = fixedNow
        )

        assertEquals("高尾", prefs.areaQuery)
        assertEquals(4.5, prefs.targetDurationHours, 0.01)
        assertEquals(17, prefs.endDeadlineHour)
        assertEquals(0, prefs.endDeadlineMinute)
        assertTrue(prefs.avoidPaidTrains)
        assertTrue(prefs.includeReturn)
        assertTrue("特急なし should not be added to excludedSpotKeywords", prefs.excludedSpotKeywords.isEmpty())
        assertTrue(summary.contains("高尾"))
    }

    @Test
    fun parseUserTurn_iterativeRefinement_preservesAreaAndUpdatesFoodPaceCount() {
        val (turn1, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "鎌倉で寺社巡り、9時30分から",
            current = TripPlanPreferences(),
            now = fixedNow
        )
        assertEquals("鎌倉", turn1.areaQuery)
        assertEquals(9, turn1.startHour)
        assertEquals(30, turn1.startMinute)
        assertTrue(TripTheme.SHRINE_HISTORY in turn1.themes)

        val (turn2, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "ランチはラーメンにして、もっとゆっくり回りたい",
            current = turn1,
            now = fixedNow
        )
        assertEquals("鎌倉", turn2.areaQuery)
        assertEquals("ラーメン", turn2.foodHint)
        assertEquals(TripPace.RELAXED, turn2.pace)
        assertTrue(TripTheme.GOURMET in turn2.themes)

        val (turn3, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "もう1箇所追加して",
            current = turn2,
            now = fixedNow
        )
        assertEquals("鎌倉", turn3.areaQuery)
        assertEquals(4, turn3.desiredStopCount) // RELAXED default 3 + 1 = 4
    }

    @Test
    fun parseUserTurn_railfanPrompt_detectsLineAndTheme() {
        val (prefs, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "中央線沿線で乗り鉄と踏切撮影を楽しみたい",
            current = TripPlanPreferences(),
            now = fixedNow
        )

        assertEquals("中央線", prefs.areaQuery)
        assertTrue(TripTheme.RAILFAN in prefs.themes)
    }

    @Test
    fun parseUserTurn_spotExclusionAndReset() {
        val (turn1, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "浅草で観光、浅草寺を外して",
            current = TripPlanPreferences(),
            now = fixedNow
        )
        assertEquals("浅草", turn1.areaQuery)
        assertTrue("浅草寺" in turn1.excludedSpotKeywords)

        val (turn2, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "リセットして吉祥寺でカフェ散歩",
            current = turn1,
            now = fixedNow
        )
        assertEquals("吉祥寺", turn2.areaQuery)
        assertTrue(turn2.excludedSpotKeywords.isEmpty())
        assertTrue(TripTheme.CAFE_WALK in turn2.themes)
    }

    @Test
    fun parseUserTurn_currentLocationClearsPreviousArea() {
        val prev = TripPlanPreferences(areaQuery = "川越")
        val (updated, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "現在地周辺で3時間散歩",
            current = prev,
            now = fixedNow
        )
        assertEquals("", updated.areaQuery)
        assertEquals(3.0, updated.targetDurationHours, 0.01)
    }

    @Test
    fun orderStopsSpatially_ordersNearestFirstWithLunchInMiddle() {
        val anchorLat = 35.3190
        val anchorLon = 139.5504
        val farPark = PlaceItem("p1", "遠方公園", "", 35.3350, 139.5650, PlaceCategory.PARK, "公園")
        val nearShrine = PlaceItem("p2", "駅前神社", "", 35.3200, 139.5510, PlaceCategory.LANDMARK, "神社")
        val midRamen = PlaceItem("p3", "名物ラーメン店", "", 35.3220, 139.5530, PlaceCategory.FACILITY, "ラーメン")

        val ordered = OfflineTripPlannerEngine.orderStopsSpatially(
            anchorLat = anchorLat,
            anchorLon = anchorLon,
            spots = listOf(farPark, midRamen, nearShrine)
        )

        assertEquals(3, ordered.size)
        assertEquals("駅前神社", ordered[0].name)
        assertEquals("名物ラーメン店", ordered[1].name)
        assertEquals("遠方公園", ordered[2].name)
    }

    @Test
    fun serializer_roundTripPreservesFullOfflineTripPlan() {
        val leg1 = TripLegPlan(
            fromName = "現在地",
            fromLat = 35.6896,
            fromLon = 139.7006,
            toName = "高尾山薬王院",
            toLat = 35.6251,
            toLon = 139.2437,
            travelMode = TravelMode.TRANSIT,
            departureTime = "10:00",
            arrivalTime = "10:52",
            durationMinutes = 52,
            fareYen = 410,
            transfers = 1,
            summaryLine = "京王線(特急)→高尾山口 (乗換1回)",
            avoidPaidTrains = true
        )
        val returnLeg = TripLegPlan(
            fromName = "高尾山薬王院",
            fromLat = 35.6251,
            fromLon = 139.2437,
            toName = "現在地",
            toLat = 35.6896,
            toLon = 139.7006,
            travelMode = TravelMode.TRANSIT,
            departureTime = "15:10",
            arrivalTime = "16:04",
            durationMinutes = 54,
            fareYen = 410,
            transfers = 1,
            summaryLine = "京王線(急行) (乗換1回)",
            avoidPaidTrains = true
        )
        val plan = OfflineTripPlan(
            id = "trip_test_1",
            title = "高尾 \"ゆったり\" 半日プラン",
            subtitle = "10:00〜16:04 · 🐢ゆったり · 特急なし",
            createdAtMillis = 1795500000000L,
            dateLabel = "本日 11/27(金)",
            originName = "現在地",
            originLat = 35.6896,
            originLon = 139.7006,
            areaName = "高尾",
            startTime = "10:00",
            endTime = "16:04",
            totalFareYen = 820,
            totalWalkMinutes = 18,
            totalTransitMinutes = 106,
            usedCloudGemini = false,
            aiSummary = "✅ ご希望の17:00までに収まる行程です。\n運賃合計目安: ¥820",
            stops = listOf(
                TripPlanStop(
                    order = 1,
                    name = "高尾山薬王院",
                    categoryLabel = "名所・観光",
                    emoji = "⛩️",
                    lat = 35.6251,
                    lon = 139.2437,
                    detail = "東京都八王子市高尾町",
                    arrivalTime = "10:52",
                    departureTime = "12:00",
                    stayMinutes = 68,
                    tip = "☀️ 光線(10:52): 南東 · 斜光線",
                    legFromPrevious = leg1
                )
            ),
            returnLeg = returnLeg,
            preferences = TripPlanPreferences(
                areaQuery = "高尾",
                endDeadlineHour = 17,
                pace = TripPace.RELAXED,
                themes = listOf(TripTheme.SHRINE_HISTORY, TripTheme.GOURMET),
                foodHint = "そば",
                avoidPaidTrains = true,
                excludedSpotKeywords = listOf("ケーブルカー")
            )
        )

        val encoded = TripPlanSerializer.encodeList(listOf(plan))
        val decoded = TripPlanSerializer.decodeList(encoded)

        assertEquals(1, decoded.size)
        val restored = decoded.first()
        assertEquals(plan.id, restored.id)
        assertEquals(plan.title, restored.title)
        assertEquals(plan.totalFareYen, restored.totalFareYen)
        assertEquals(plan.aiSummary, restored.aiSummary)
        assertFalse(restored.usedCloudGemini)
        assertEquals(1, restored.stops.size)
        assertEquals("高尾山薬王院", restored.stops[0].name)
        assertEquals(leg1.summaryLine, restored.stops[0].legFromPrevious?.summaryLine)
        assertNotNull(restored.returnLeg)
        assertEquals(410, restored.returnLeg?.fareYen)
        assertEquals("そば", restored.preferences.foodHint)
        assertEquals(listOf("ケーブルカー"), restored.preferences.excludedSpotKeywords)
        assertEquals(TripPace.RELAXED, restored.preferences.pace)
    }

    @Test
    fun parseGeminiApiResponse_separatesThoughtPartsFromJsonAnswer() {
        val rawBody = """
            {
              "candidates": [
                {
                  "content": {
                    "parts": [
                      { "thought": true, "text": "中央線沿線で特急なしの乗り鉄と踏切撮影プランを検討します。" },
                      { "thought": false, "text": "{\"title\":\"中央線 乗り鉄＆踏切撮影\"}" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val parsed = OfflineTripPlannerEngine.parseGeminiApiResponse(rawBody, "gemini-2.5-flash")
        assertNotNull(parsed)
        assertEquals("中央線沿線で特急なしの乗り鉄と踏切撮影プランを検討します。", parsed?.thoughtText)
        assertEquals("""{"title":"中央線 乗り鉄＆踏切撮影"}""", parsed?.answerText)
    }

    @Test
    fun parseGeminiPlanJson_supportsFreeFormSpotsAndThinkingSummary() {
        val json = """
            {
              "thinking": "・中央線の快速で立川〜高尾を巡る構成\n・特急あずさ/かいじは回避",
              "areaName": "JR中央線沿線（立川〜高尾）",
              "title": "中央線 乗り鉄＆踏切めぐり",
              "reply": "中央線の快速列車で立川から高尾方面へ巡り、撮影向き踏切も組み込みました。",
              "preserveOrder": true,
              "spots": [
                {
                  "candidateIndex": null,
                  "name": "日野駅周辺 多摩川橋梁",
                  "searchQuery": "日野駅",
                  "lat": 35.6797,
                  "lon": 139.3939,
                  "category": "CROSSING",
                  "stayMinutes": 40,
                  "tip": "中央線E233系の編成撮影に好適"
                },
                {
                  "candidateIndex": null,
                  "name": "高尾駅",
                  "searchQuery": "高尾駅",
                  "lat": 35.6421,
                  "lon": 139.2819,
                  "category": "STATION",
                  "stayMinutes": 45,
                  "tip": "天狗像と中央本線普通列車の乗換拠点"
                }
              ]
            }
        """.trimIndent()

        val curation = OfflineTripPlannerEngine.parseGeminiPlanJson(
            rawAnswer = json,
            candidates = emptyList(),
            nativeThought = "ネイティブ思考トレース"
        )
        assertNotNull(curation)
        assertEquals("中央線 乗り鉄＆踏切めぐり", curation?.title)
        assertEquals("JR中央線沿線（立川〜高尾）", curation?.areaName)
        assertEquals(2, curation?.selectedSpots?.size)
        assertEquals("日野駅周辺 多摩川橋梁", curation?.selectedSpots?.get(0)?.name)
        assertEquals(PlaceCategory.CROSSING, curation?.selectedSpots?.get(0)?.category)
        assertTrue(curation?.preserveOrder == true)
        assertTrue(curation?.thoughtSummary?.contains("中央線の快速") == true)
        assertTrue(curation?.thoughtSummary?.contains("ネイティブ思考トレース") == true)
    }

    @Test
    fun pickBestModelFromListJson_prefersGemini4HydrogenAndSkipsTried() {
        val listJson = """
            {
              "models": [
                { "name": "models/embedding-001", "supportedGenerationMethods": ["embedContent"] },
                { "name": "models/gemini-3.5-flash", "supportedGenerationMethods": ["generateContent"] },
                { "name": "models/gemini-4-hydrogen", "supportedGenerationMethods": ["generateContent"] },
                { "name": "models/gemini-3.8-flash", "supportedGenerationMethods": ["generateContent"] }
              ]
            }
        """.trimIndent()

        assertEquals(
            "gemini-4-hydrogen",
            OfflineTripPlannerEngine.pickBestModelFromListJson(listJson, emptySet())
        )
        assertEquals(
            "gemini-3.8-flash",
            OfflineTripPlannerEngine.pickBestModelFromListJson(listJson, setOf("gemini-4-hydrogen"))
        )
        assertEquals("Gemini 4 Hydrogen", OfflineTripPlannerEngine.formatFriendlyGeminiModelName("gemini-4-hydrogen"))
    }

    @Test
    fun parseUserTurn_doesNotForceStartTimeOrThemesWhenUnspecified() {
        val (prefs, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "横浜へおでかけしたい",
            current = TripPlanPreferences(),
            now = fixedNow
        )

        assertEquals("横浜", prefs.areaQuery)
        assertFalse("startTimeSpecified should remain false when unspecified", prefs.startTimeSpecified)
        assertTrue("themes should remain empty when unspecified", prefs.themes.isEmpty())
    }

    @Test
    fun formatTripDurationJp_formatsHoursAndMinutesNaturally() {
        assertEquals("0分", formatTripDurationJp(0))
        assertEquals("47分", formatTripDurationJp(47))
        assertEquals("1時間", formatTripDurationJp(60))
        assertEquals("1時間9分", formatTripDurationJp(69))
        assertEquals("1時間36分", formatTripDurationJp(96))
        assertEquals("2時間53分", formatTripDurationJp(173))
        assertEquals("7時間13分", formatTripDurationJp(433))
    }

    @Test
    fun proposalHistory_serializesRoundTripAndCapsAt30Entries() {
        fun sampleEntry(i: Int): TripProposalHistoryEntry {
            val plan = OfflineTripPlan(
                id = "plan_$i",
                title = "プラン$i",
                subtitle = "09:00〜17:00",
                createdAtMillis = 1_700_000_000_000L + i,
                dateLabel = "明日 11/29(日)",
                originName = "現在地",
                originLat = 35.65,
                originLon = 139.34,
                areaName = "都内",
                startTime = "09:00",
                endTime = "17:00",
                totalFareYen = 1200 + i,
                totalWalkMinutes = 20,
                totalTransitMinutes = 90,
                usedCloudGemini = true,
                aiSummary = "サマリー$i",
                stops = emptyList()
            )
            return TripProposalHistoryEntry(
                id = plan.id,
                prompt = "リクエスト$i",
                aiReply = "提案$i",
                createdAtMillis = plan.createdAtMillis,
                modelLabel = "Gemini 4 Hydrogen",
                thoughtSummary = "思考$i",
                plan = plan
            )
        }

        var list = emptyList<TripProposalHistoryEntry>()
        for (i in 1..35) {
            list = TripPlanRepository.appendHistoryEntry(list, sampleEntry(i))
        }
        assertEquals(30, TripPlanRepository.MAX_HISTORY_ENTRIES)
        assertEquals(30, list.size)
        assertEquals("plan_35", list.first().id)
        assertEquals("plan_6", list.last().id)

        val encoded = TripPlanSerializer.encodeHistoryList(list)
        val decoded = TripPlanSerializer.decodeHistoryList(encoded)
        assertEquals(30, decoded.size)
        assertEquals("リクエスト35", decoded.first().prompt)
        assertEquals("Gemini 4 Hydrogen", decoded.first().modelLabel)
        assertEquals("思考35", decoded.first().thoughtSummary)
        assertEquals("プラン6", decoded.last().plan.title)
    }

    @Test
    fun parseUserTurn_explicitOriginAndFullWidthTime_overridesCurrentLocation() {
        val hachiojiGps = Pair(35.6555, 139.3389)
        val initial = TripPlanPreferences(
            originName = "現在地",
            originLat = hachiojiGps.first,
            originLon = hachiojiGps.second
        )

        // ユーザー報告と同等の表現（全角数字「９時」＋「に」＋「出発」）
        val (prefs, summary) = OfflineTripPlannerEngine.parseUserTurn(
            input = "新宿を９時に出発して都内の踏切を巡りたい",
            current = initial,
            defaultOriginName = "現在地",
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )

        assertEquals("新宿", prefs.originName)
        assertTrue("originSpecified should be true", prefs.originSpecified)
        assertEquals(null, prefs.originLat)
        assertEquals(null, prefs.originLon)
        assertEquals(9, prefs.startHour)
        assertEquals(0, prefs.startMinute)
        assertTrue(prefs.startTimeSpecified)
        assertEquals("", prefs.areaQuery)
        assertTrue(TripTheme.RAILFAN in prefs.themes)
        assertTrue(summary.contains("出発地: 新宿"))

        // 座標解決でも現在地(八王子GPS)ではなく新宿座標に解決されること
        val (resolvedName, resolvedLat, resolvedLon) = OfflineTripPlannerEngine.resolveOriginLocation(
            prefs = prefs,
            homePin = null,
            currentLocation = hachiojiGps,
            placeSearcher = null,
            poiDb = null
        )
        assertEquals("新宿", resolvedName)
        assertEquals(35.6896, resolvedLat, 0.005)
        assertEquals(139.7006, resolvedLon, 0.005)
    }

    @Test
    fun parseUserTurn_explicitOriginSeparatedFromDestinationArea() {
        val hachiojiGps = Pair(35.6555, 139.3389)

        val (p1, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "新宿を9時に出発して鎌倉で寺社巡り",
            current = TripPlanPreferences(originName = "現在地", originLat = hachiojiGps.first, originLon = hachiojiGps.second),
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("新宿", p1.originName)
        assertTrue(p1.originSpecified)
        assertEquals("鎌倉", p1.areaQuery)
        assertEquals(9, p1.startHour)
        assertEquals(0, p1.startMinute)

        val (p2, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "9時半に東京駅から出発して浅草観光",
            current = TripPlanPreferences(),
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("東京駅", p2.originName)
        assertTrue(p2.originSpecified)
        assertEquals("浅草", p2.areaQuery)
        assertEquals(9, p2.startHour)
        assertEquals(30, p2.startMinute)

        val (p3, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "八王子発9時で高尾山へ",
            current = TripPlanPreferences(),
            defaultOriginLoc = Pair(35.6896, 139.7006),
            now = fixedNow
        )
        assertEquals("八王子", p3.originName)
        assertTrue(p3.originSpecified)
        assertEquals("高尾山", p3.areaQuery)
        assertEquals(9, p3.startHour)
        assertEquals(0, p3.startMinute)

        val (p4, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "あざみ野駅を10時に出発して渋谷へ",
            current = TripPlanPreferences(),
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("あざみ野駅", p4.originName)
        assertTrue(p4.originSpecified)
        assertEquals("渋谷", p4.areaQuery)
        assertEquals(10, p4.startHour)
    }

    @Test
    fun parseUserTurn_preservesExplicitOriginAcrossTurnsAndResetsToCurrentLocation() {
        val hachiojiGps = Pair(35.6555, 139.3389)

        val (turn1, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "新宿を9時に出発して鎌倉へ",
            current = TripPlanPreferences(),
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("新宿", turn1.originName)
        assertTrue(turn1.originSpecified)
        assertEquals(null, turn1.originLat)

        // 2ターン目の微調整でも GPS (八王子) に戻らないこと
        val (turn2, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "もっとゆっくり回りたい",
            current = turn1,
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("新宿", turn2.originName)
        assertTrue(turn2.originSpecified)
        assertEquals(null, turn2.originLat)
        assertEquals(TripPace.RELAXED, turn2.pace)

        // 明示的に「現在地から出発」と言ったら現在地へ戻る＆行き先も維持・更新
        val (turn3, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "現在地から出発して川越へ",
            current = turn2,
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("現在地", turn3.originName)
        assertFalse(turn3.originSpecified)
        assertEquals(hachiojiGps.first, turn3.originLat!!, 0.0001)
        assertEquals("川越", turn3.areaQuery)
    }

    @Test
    fun resolveOriginLocation_homeOriginUsesHomePinInsteadOfGps() {
        val hachiojiGps = Pair(35.6555, 139.3389)
        val homePin = SavedSpotPin(name = "自宅", lat = 35.7031, lon = 139.5798)
        val (prefs, _) = OfflineTripPlannerEngine.parseUserTurn(
            input = "自宅を8時半に出発して横浜へ",
            current = TripPlanPreferences(),
            defaultOriginLoc = hachiojiGps,
            now = fixedNow
        )
        assertEquals("自宅", prefs.originName)
        assertEquals(8, prefs.startHour)
        assertEquals(30, prefs.startMinute)
        assertEquals("横浜", prefs.areaQuery)

        val (name, lat, lon) = OfflineTripPlannerEngine.resolveOriginLocation(
            prefs = prefs,
            homePin = homePin,
            currentLocation = hachiojiGps,
            placeSearcher = null,
            poiDb = null
        )
        assertEquals("自宅", name)
        assertEquals(homePin.lat, lat, 0.0001)
        assertEquals(homePin.lon, lon, 0.0001)
    }

    @Test
    fun parseGeminiPlanJson_parsesOptionalOriginFields() {
        val json = """
            {
              "thinking": "・新宿駅を9時出発で設定",
              "originName": "新宿駅",
              "originLat": 35.6896,
              "originLon": 139.7006,
              "areaName": "都内踏切めぐり",
              "startTime": "09:00",
              "title": "新宿発 踏切撮影プラン",
              "reply": "新宿駅9時出発で組みました。",
              "preserveOrder": true,
              "spots": [
                {
                  "candidateIndex": null,
                  "name": "小田急 新宿第1号踏切",
                  "searchQuery": "南新宿駅",
                  "lat": 35.6845,
                  "lon": 139.6990,
                  "category": "CROSSING",
                  "stayMinutes": 30,
                  "tip": "高層ビル背景"
                }
              ]
            }
        """.trimIndent()

        val curation = OfflineTripPlannerEngine.parseGeminiPlanJson(
            rawAnswer = json,
            candidates = emptyList(),
            nativeThought = null
        )
        assertNotNull(curation)
        assertEquals("新宿駅", curation?.suggestedOriginName)
        assertEquals(35.6896, curation?.suggestedOriginLat!!, 0.0001)
        assertEquals(139.7006, curation?.suggestedOriginLon!!, 0.0001)
        assertEquals(9 to 0, curation?.suggestedStartTime)
    }
}
