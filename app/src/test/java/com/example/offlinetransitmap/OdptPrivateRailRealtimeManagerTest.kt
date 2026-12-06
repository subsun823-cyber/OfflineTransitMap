package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class OdptPrivateRailRealtimeManagerTest {

    @Test
    fun identifiesPrivateOdptRoutesAndNormalizesIds() {
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("ODPT_KEIO:odpt.Railway:Keio.Takao", "京王電鉄"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("ODPT_TOKYO_METRO:odpt.Railway:TokyoMetro.Marunouchi", "東京メトロ"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("ODPT_TOEI:odpt.Railway:Toei.Shinjuku", "東京都交通局"))
        assertTrue(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("ODPT_ODAKYU:odpt.Railway:Odakyu.Odawara:extra-fare", "小田急電鉄"))
        assertFalse(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("JR_11", "JR東日本"))
        assertFalse(OdptPrivateRailRealtimeManager.isPrivateOdptRoute("JR_CENTRAL_TOKAIDO:TOKAIDO_MAIN", "JR東海"))

        assertEquals(
            "odpt.Railway:Keio.Takao",
            OdptPrivateRailRealtimeManager.extractCanonicalOdptRailwayId("ODPT_KEIO:odpt.Railway:Keio.Takao:extra-fare")
        )
        assertEquals(
            "odpt.Station:Keio.Takao.Hazama",
            OdptPrivateRailRealtimeManager.extractCanonicalOdptStationId("ODPT_KEIO:odpt.Station:Keio.Takao.Hazama")
        )
        assertEquals("高尾線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Keio.Takao"))
        assertEquals("京王電鉄", OdptPrivateRailRealtimeManager.resolveOperatorJa("odpt.Operator:Keio"))
    }

    @Test
    fun parsesOdptTrainAndTrainInformationJsonForKeioTakaoAndMetro() {
        val infoJson = """
            [
              {
                "@type": "odpt:TrainInformation",
                "dc:date": "2026-11-29T22:45:04+09:00",
                "dct:valid": "2026-11-29T22:50:04+09:00",
                "odpt:railway": "odpt.Railway:Keio.Takao",
                "odpt:operator": "odpt.Operator:Keio",
                "odpt:trainInformationText": {
                  "en": "Normal operation",
                  "ja": "平常通り運転しています。"
                }
              },
              {
                "@type": "odpt:TrainInformation",
                "dc:date": "2026-11-29T22:45:04+09:00",
                "dct:valid": "2026-11-29T22:50:04+09:00",
                "odpt:railway": "odpt.Railway:TokyoMetro.Tozai",
                "odpt:operator": "odpt.Operator:TokyoMetro",
                "odpt:trainInformationText": {
                  "ja": "人身事故の影響で、一部列車に遅れが出ています。"
                }
              }
            ]
        """.trimIndent()

        val infos = OdptPrivateRailRealtimeManager.parseOdptTrainInformationJson(infoJson)
        assertEquals(2, infos.size)
        assertEquals("odpt.Railway:Keio.Takao", infos[0].railwayId)
        assertEquals("normal", infos[0].statusKind)
        assertEquals("odpt.Railway:TokyoMetro.Tozai", infos[1].railwayId)
        assertEquals("delay", infos[1].statusKind)

        val trainJson = """
            [
              {
                "@type": "odpt:Train",
                "dc:date": "2026-11-29T22:44:50+09:00",
                "dct:valid": "2026-11-29T22:49:50+09:00",
                "odpt:delay": 0,
                "odpt:railway": "odpt.Railway:Keio.Takao",
                "odpt:operator": "odpt.Operator:Keio",
                "odpt:toStation": null,
                "odpt:trainType": "odpt.TrainType:Keio.Local",
                "odpt:fromStation": "odpt.Station:Keio.Takao.Hazama",
                "odpt:trainNumber": "6125",
                "odpt:railDirection": "odpt.RailDirection:Outbound",
                "odpt:destinationStation": ["odpt.Station:Keio.Takao.Takaosanguchi"]
              },
              {
                "@type": "odpt:Train",
                "dc:date": "2026-11-29T22:44:50+09:00",
                "dct:valid": "2026-11-29T22:49:50+09:00",
                "odpt:delay": 180,
                "odpt:railway": "odpt.Railway:Keio.Keio",
                "odpt:operator": "odpt.Operator:Keio",
                "odpt:fromStation": "odpt.Station:Keio.Keio.Shinjuku",
                "odpt:toStation": "odpt.Station:Keio.Keio.Sasazuka",
                "odpt:trainType": "odpt.TrainType:Keio.SemiExpress",
                "odpt:trainNumber": "4725",
                "odpt:destinationStation": ["odpt.Station:Keio.Sagamihara.Hashimoto"]
              }
            ]
        """.trimIndent()

        val trains = OdptPrivateRailRealtimeManager.parseOdptTrainJson(trainJson)
        assertEquals(2, trains.size)
        val t6125 = trains[0]
        assertEquals("6125", t6125.trainNumber)
        assertEquals("高尾線", t6125.lineNameJa)
        assertEquals("各駅停車", t6125.trainTypeJa)
        assertEquals("odpt.Station:Keio.Takao.Hazama", t6125.fromStationId)
        assertEquals("", t6125.toStationId)
        assertEquals("odpt.Station:Keio.Takao.Takaosanguchi", t6125.destinationStationId)

        val t4725 = trains[1]
        assertEquals(180, t4725.delaySeconds)
        assertEquals("区間急行", t4725.trainTypeJa)
        assertEquals("odpt.Station:Keio.Keio.Sasazuka", t4725.toStationId)
    }

    @Test
    fun matchesUnofficialKeioTakaoScheduleTripByFourFactors() {
        // 非公式 keio.bundle の高尾線 22:36北野発→22:50高尾山口着 各駅停車（連番 trip_id: 53681）
        val stops = listOf(
            OdptPrivateRailRealtimeManager.TripStopMeta(1, "ODPT_KEIO:odpt.Station:Keio.Takao.Kitano", "odpt.Station:Keio.Takao.Kitano", "北野", 81360, 81360),
            OdptPrivateRailRealtimeManager.TripStopMeta(2, "ODPT_KEIO:odpt.Station:Keio.Takao.KeioKatakura", "odpt.Station:Keio.Takao.KeioKatakura", "京王片倉", 81480, 81480),
            OdptPrivateRailRealtimeManager.TripStopMeta(3, "ODPT_KEIO:odpt.Station:Keio.Takao.Yamada", "odpt.Station:Keio.Takao.Yamada", "山田", 81600, 81600),
            OdptPrivateRailRealtimeManager.TripStopMeta(4, "ODPT_KEIO:odpt.Station:Keio.Takao.Mejirodai", "odpt.Station:Keio.Takao.Mejirodai", "めじろ台", 81720, 81720),
            OdptPrivateRailRealtimeManager.TripStopMeta(5, "ODPT_KEIO:odpt.Station:Keio.Takao.Hazama", "odpt.Station:Keio.Takao.Hazama", "狭間", 81840, 81840), // 22:44
            OdptPrivateRailRealtimeManager.TripStopMeta(6, "ODPT_KEIO:odpt.Station:Keio.Takao.Takao", "odpt.Station:Keio.Takao.Takao", "高尾", 81960, 81960), // 22:46
            OdptPrivateRailRealtimeManager.TripStopMeta(7, "ODPT_KEIO:odpt.Station:Keio.Takao.Takaosanguchi", "odpt.Station:Keio.Takao.Takaosanguchi", "高尾山口", 82200, 82200) // 22:50
        )

        val stationNames = mapOf(
            "odpt.Station:Keio.Takao.Kitano" to "北野",
            "odpt.Station:Keio.Takao.KeioKatakura" to "京王片倉",
            "odpt.Station:Keio.Takao.Yamada" to "山田",
            "odpt.Station:Keio.Takao.Mejirodai" to "めじろ台",
            "odpt.Station:Keio.Takao.Hazama" to "狭間",
            "odpt.Station:Keio.Takao.Takao" to "高尾",
            "odpt.Station:Keio.Takao.Takaosanguchi" to "高尾山口"
        )

        val now = LocalDateTime.of(2026, 11, 29, 22, 44, 50)
        val ts = OdptPrivateRailRealtimeManager.parseIsoEpochSeconds("2026-11-29T22:44:50+09:00")
        val validTs = OdptPrivateRailRealtimeManager.parseIsoEpochSeconds("2026-11-29T22:49:50+09:00")

        val candidates = listOf(
            // 反対方向（高尾→北野）
            OdptPrivateRailRealtimeManager.PrivateTrainEntry(
                trainNumber = "6114",
                operatorId = "odpt.Operator:Keio",
                railwayId = "odpt.Railway:Keio.Takao",
                lineNameJa = "高尾線",
                delaySeconds = 0,
                fromStationId = "odpt.Station:Keio.Takao.Takao",
                toStationId = "",
                destinationStationId = "odpt.Station:Keio.Takao.Kitano",
                trainTypeId = "odpt.TrainType:Keio.Local",
                trainTypeJa = "各駅停車",
                railDirectionId = "odpt.RailDirection:Inbound",
                carComposition = 0,
                updatedEpochSec = ts,
                validUntilEpochSec = validTs
            ),
            // 別種別（特急・高尾山口行き）→ 各駅停車便にはマッチしないこと
            OdptPrivateRailRealtimeManager.PrivateTrainEntry(
                trainNumber = "0199",
                operatorId = "odpt.Operator:Keio",
                railwayId = "odpt.Railway:Keio.Takao",
                lineNameJa = "高尾線",
                delaySeconds = 0,
                fromStationId = "odpt.Station:Keio.Takao.Hazama",
                toStationId = "",
                destinationStationId = "odpt.Station:Keio.Takao.Takaosanguchi",
                trainTypeId = "odpt.TrainType:Keio.LimitedExpress",
                trainTypeJa = "特急",
                railDirectionId = "odpt.RailDirection:Outbound",
                carComposition = 0,
                updatedEpochSec = ts,
                validUntilEpochSec = validTs
            ),
            // 正解便（6125: 狭間在線・各駅停車・高尾山口行き）
            OdptPrivateRailRealtimeManager.PrivateTrainEntry(
                trainNumber = "6125",
                operatorId = "odpt.Operator:Keio",
                railwayId = "odpt.Railway:Keio.Takao",
                lineNameJa = "高尾線",
                delaySeconds = 0,
                fromStationId = "odpt.Station:Keio.Takao.Hazama",
                toStationId = "",
                destinationStationId = "odpt.Station:Keio.Takao.Takaosanguchi",
                trainTypeId = "odpt.TrainType:Keio.Local",
                trainTypeJa = "各駅停車",
                railDirectionId = "odpt.RailDirection:Outbound",
                carComposition = 0,
                updatedEpochSec = ts,
                validUntilEpochSec = validTs
            )
        )

        val matched = OdptPrivateRailRealtimeManager.matchTrainToTripStops(
            canonicalRailwayId = "odpt.Railway:Keio.Takao",
            tripId = "ODPT_KEIO:odpt.TrainTimetable:Keio.3071.4.53681",
            dbTrainType = "各駅停車",
            dbHeadsign = "高尾山口",
            stops = stops,
            boardSeq = 6,
            boardScheduledTime = LocalDateTime.of(2026, 11, 29, 22, 46, 0),
            now = now,
            candidates = candidates,
            stationNameResolver = { stationNames[it].orEmpty() }
        )

        assertNotNull("Expected Takao Line 6125 to match unofficial keio.bundle trip", matched)
        assertEquals("6125", matched!!.first.trainNumber)
        assertEquals(5, matched.second) // 狭間駅 (seq=5)

        // 5分遅延（300秒遅れ）時でも 22:49:50 に狭間在線なら遅延補正して正しくマッチすること
        val delayedNow = LocalDateTime.of(2026, 11, 29, 22, 49, 50)
        val delayedTs = OdptPrivateRailRealtimeManager.parseIsoEpochSeconds("2026-11-29T22:49:50+09:00")
        val delayedCand = candidates.last().copy(
            delaySeconds = 300,
            updatedEpochSec = delayedTs,
            validUntilEpochSec = delayedTs + 300
        )
        val delayedMatched = OdptPrivateRailRealtimeManager.matchTrainToTripStops(
            canonicalRailwayId = "odpt.Railway:Keio.Takao",
            tripId = "ODPT_KEIO:odpt.TrainTimetable:Keio.3071.4.53681",
            dbTrainType = "各駅停車",
            dbHeadsign = "高尾山口",
            stops = stops,
            boardSeq = 6,
            boardScheduledTime = LocalDateTime.of(2026, 11, 29, 22, 46, 0),
            now = delayedNow,
            candidates = listOf(delayedCand),
            stationNameResolver = { stationNames[it].orEmpty() }
        )
        assertNotNull(delayedMatched)
        assertEquals(300, delayedMatched!!.first.delaySeconds)

        // 20分前の古いフィードは鮮度切れで拒否されること
        val staleNow = LocalDateTime.of(2026, 11, 29, 23, 20, 0)
        val staleMatched = OdptPrivateRailRealtimeManager.matchTrainToTripStops(
            canonicalRailwayId = "odpt.Railway:Keio.Takao",
            tripId = "ODPT_KEIO:odpt.TrainTimetable:Keio.3071.4.53681",
            dbTrainType = "各駅停車",
            dbHeadsign = "高尾山口",
            stops = stops,
            boardSeq = 6,
            boardScheduledTime = LocalDateTime.of(2026, 11, 29, 22, 46, 0),
            now = staleNow,
            candidates = candidates,
            stationNameResolver = { stationNames[it].orEmpty() }
        )
        assertNull(staleMatched)
    }

    @Test
    fun departedOnTimeTrainIsNotKeptAsNowEvenIfRealtimePositionLagsAtStation() {
        val sched1834 = LocalDateTime.of(2026, 12, 1, 18, 34, 0)
        val staleRtAtTakao = NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
            isRealtime = true,
            delaySeconds = 0,
            delayMinutes = 0,
            scheduledTime = sched1834,
            expectedTime = sched1834,
            statusBadgeText = "定刻",
            vehicleStatusText = "🚃 列車 5175：高尾駅 停車中",
            currentStopSeq = 6,
            currentStopName = "高尾"
        )

        // 18:34:45（発車分内）: まだ「今すぐ」として案内継続
        assertTrue(
            isDepartureStillUpcoming(
                effectiveTime = sched1834,
                now = LocalDateTime.of(2026, 12, 1, 18, 34, 45),
                isBus = false,
                seq = 6,
                rt = staleRtAtTakao
            )
        )

        // 18:35:00（発車時刻の分を過ぎた直後）: ポーリング遅延で「高尾駅 停車中」でも出発済み扱い
        assertFalse(
            isDepartureStillUpcoming(
                effectiveTime = sched1834,
                now = LocalDateTime.of(2026, 12, 1, 18, 35, 0),
                isBus = false,
                seq = 6,
                rt = staleRtAtTakao
            )
        )

        // 18:36:10（定刻発車から2分経過）: 絶対に「今すぐ」のまま残らないこと
        assertFalse(
            isDepartureStillUpcoming(
                effectiveTime = sched1834,
                now = LocalDateTime.of(2026, 12, 1, 18, 36, 10),
                isBus = false,
                seq = 6,
                rt = staleRtAtTakao
            )
        )

        // 実際に5分遅れている列車（18:34定刻 → 18:39見込）は 18:36:10 時点で引き続き案内対象
        val delayed1839 = sched1834.plusMinutes(5)
        val delayedRt = staleRtAtTakao.copy(
            delaySeconds = 300,
            delayMinutes = 5,
            expectedTime = delayed1839,
            statusBadgeText = "約5分遅れ"
        )
        assertTrue(
            isDepartureStillUpcoming(
                effectiveTime = delayed1839,
                now = LocalDateTime.of(2026, 12, 1, 18, 36, 10),
                isBus = false,
                seq = 6,
                rt = delayedRt
            )
        )
    }

    @Test
    fun subMinuteDelayNormalizesToZeroSoSameMinuteIsNeverStruckThrough() {
        // 59秒以下の微小ズレは定刻 (0分, 0秒) 扱いとなり「22:50打消 → 22:50赤」が発生しないこと
        assertEquals(0 to 0, normalizeRealtimeDelay(0))
        assertEquals(0 to 0, normalizeRealtimeDelay(30))
        assertEquals(0 to 0, normalizeRealtimeDelay(45))
        assertEquals(0 to 0, normalizeRealtimeDelay(59))
        assertEquals(0 to 0, normalizeRealtimeDelay(-45))

        // 60秒以上は表示分数と分単位オフセットが完全一致すること
        assertEquals(1 to 60, normalizeRealtimeDelay(60))
        assertEquals(1 to 60, normalizeRealtimeDelay(89))
        assertEquals(2 to 120, normalizeRealtimeDelay(90))
        assertEquals(5 to 300, normalizeRealtimeDelay(300))
        assertEquals(-1 to -60, normalizeRealtimeDelay(-70))
    }

    @Test
    fun lookbackWindowShrinksWhenNoFreshDelayFeedAndExpandsWhenDelayedFeedActive() {
        // オフライン・遅延フィードなし時は鉄道60秒・バス120秒・上限24件へ短縮し350行スキャンを回避
        val offlineRail = resolveLookbackWindowsSec(kind = "rail", hasBusDelayFeed = false, hasRailDelayFeed = false)
        assertEquals(60L, offlineRail.railLookbackSec)
        assertEquals(120L, offlineRail.busLookbackSec)
        assertEquals(24, offlineRail.sqlLimit)

        val offlineBus = resolveLookbackWindowsSec(kind = "bus", hasBusDelayFeed = false, hasRailDelayFeed = false)
        assertEquals(60L, offlineBus.railLookbackSec)
        assertEquals(120L, offlineBus.busLookbackSec)
        assertEquals(24, offlineBus.sqlLimit)

        // 鉄道遅延フィードが新鮮な場合は鉄道30分ルックバック（上限350）を維持
        val liveRail = resolveLookbackWindowsSec(kind = "rail", hasBusDelayFeed = false, hasRailDelayFeed = true)
        assertEquals(1800L, liveRail.railLookbackSec)
        assertEquals(120L, liveRail.busLookbackSec)
        assertEquals(350, liveRail.sqlLimit)

        // バス遅延フィードが新鮮な場合はバス60分ルックバック（上限350）を維持
        val liveBus = resolveLookbackWindowsSec(kind = "bus", hasBusDelayFeed = true, hasRailDelayFeed = false)
        assertEquals(60L, liveBus.railLookbackSec)
        assertEquals(3600L, liveBus.busLookbackSec)
        assertEquals(350, liveBus.sqlLimit)

        // バス停を開いている時に鉄道遅延フィードがあっても不要な鉄道ルックバックへ拡張しない
        val busWithOnlyRailFeed = resolveLookbackWindowsSec(kind = "bus", hasBusDelayFeed = false, hasRailDelayFeed = true)
        assertEquals(60L, busWithOnlyRailFeed.railLookbackSec)
        assertEquals(120L, busWithOnlyRailFeed.busLookbackSec)
        assertEquals(24, busWithOnlyRailFeed.sqlLimit)
    }
}
