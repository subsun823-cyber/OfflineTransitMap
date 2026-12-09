package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class DokoTrainRealtimeManagerTest {

    private val sampleStationsJson = """
        {
          "2241805270": ["八王子", 35.65547, 139.339001],
          "2241809010": ["北八王子", 35.66941, 139.36324],
          "2241820050": ["拝島", 35.721168, 139.34386],
          "2241825010": ["高麗川", 35.89626, 139.33834],
          "2241901010": ["茅ケ崎", 35.33031, 139.40672],
          "2241901090": ["海老名", 35.45388, 139.38873],
          "2241901180": ["橋本", 35.59482, 139.34495]
        }
    """.trimIndent()

    @Test
    fun parseStationMasterAndLinesStatusCoversHachikoAndSagami() {
        val stations = DokoTrainRealtimeManager.parseStationMasterJson(sampleStationsJson)
        assertEquals(7, stations.size)
        assertEquals("八王子", stations["2241805270"]?.name)
        assertEquals("橋本", stations["2241901180"]?.name)

        val linesStatusJson = """
            {
              "announced_date": "2026/12/10 00:00:00 GMT",
              "LINE_STATUS": {
                "129": {"LINE_STAT_TOTAL": 5, "LINE_STAT_UP": 3, "LINE_STAT_DOWN": 2, "MAX_DELAY_MINUTES": 6},
                "147": {"LINE_STAT_TOTAL": 4, "LINE_STAT_UP": 2, "LINE_STAT_DOWN": 2, "MAX_DELAY_MINUTES": 0},
                "9999": {"LINE_STAT_TOTAL": 9, "LINE_STAT_UP": 4, "LINE_STAT_DOWN": 5, "MAX_DELAY_MINUTES": 10}
              }
            }
        """.trimIndent()

        val overviews = DokoTrainRealtimeManager.parseLinesStatusJson(linesStatusJson, 1_700_000_000L)
        assertEquals(2, overviews.size)
        val hachiko = overviews["129"]
        val sagami = overviews["147"]
        assertNotNull(hachiko)
        assertNotNull(sagami)
        assertEquals("八高線", hachiko!!.lineNameJa)
        assertEquals(5, hachiko.runningTotal)
        assertEquals(6, hachiko.maxDelayMinutes)
        assertEquals("相模線", sagami!!.lineNameJa)
        assertEquals(4, sagami.runningTotal)
        assertEquals(0, sagami.maxDelayMinutes)
    }

    @Test
    fun parseLineTrainStatusHandlesStoppedBetweenAndFiltersInactive() {
        val stations = DokoTrainRealtimeManager.parseStationMasterJson(sampleStationsJson)
        val hachikoJson = """
            {
              "LINE_dokotrain_ID": "129",
              "LINE_STATUS": {
                "1291": {
                  "1261E": {
                    "TRAIN_LCLID": "1261E",
                    "TRAIN_NNAME": "",
                    "TRAIN_NNO": "",
                    "RUN_TYPE": "0",
                    "STATUS": "0",
                    "LATENCY": 4,
                    "BOUND": "2",
                    "RUNNING_IN_FLAG": "0",
                    "END_STATION": "2241825010",
                    "PRE_STATION": "2241805270",
                    "CUR_STATION": "0",
                    "POS_STATION": "2241809010"
                  },
                  "1262E": {
                    "TRAIN_LCLID": "1262E",
                    "TRAIN_NNAME": "",
                    "TRAIN_NNO": "",
                    "RUN_TYPE": "0",
                    "STATUS": "0",
                    "LATENCY": 0,
                    "BOUND": "1",
                    "RUNNING_IN_FLAG": "0",
                    "END_STATION": "2241805270",
                    "PRE_STATION": "2241825010",
                    "CUR_STATION": "2241820050",
                    "POS_STATION": "2241809010"
                  },
                  "9991E": {
                    "TRAIN_LCLID": "9991E",
                    "RUN_TYPE": "0",
                    "STATUS": "2",
                    "LATENCY": 0,
                    "BOUND": "1",
                    "RUNNING_IN_FLAG": "0",
                    "CUR_STATION": "2241805270"
                  },
                  "9992E": {
                    "TRAIN_LCLID": "9992E",
                    "RUN_TYPE": "0",
                    "STATUS": "0",
                    "LATENCY": 0,
                    "BOUND": "2",
                    "RUNNING_IN_FLAG": "1",
                    "CUR_STATION": "2241805270"
                  }
                }
              }
            }
        """.trimIndent()

        val trains = DokoTrainRealtimeManager.parseLineTrainStatusJson(
            dokotrainLineId = "129",
            jsonText = hachikoJson,
            fetchedEpochSec = 1_700_000_000L,
            stations = stations
        )
        assertEquals(2, trains.size)

        val between = trains.first { it.trainNumber == "1261E" }
        assertTrue(between.isRunningBetweenStations)
        assertEquals("八王子", between.fromStationName)
        assertEquals("北八王子", between.toStationName)
        assertEquals("高麗川", between.destinationName)
        assertEquals(4, between.delayMinutes)
        assertNotNull(between.fromLat)
        assertNotNull(between.toLat)

        val stopped = trains.first { it.trainNumber == "1262E" }
        assertFalse(stopped.isRunningBetweenStations)
        assertEquals("拝島", stopped.fromStationName)
        assertEquals("八王子", stopped.destinationName)
        assertEquals(0, stopped.delayMinutes)
    }

    @Test
    fun mergeDokoTrainsSupplementsOdptWithoutDuplicates() {
        val odpt = listOf(
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "odpt:Ome:1101T",
                trainNumber = "1101T",
                lineName = "青梅線",
                lineColorHex = "#F15A22",
                lat = 35.72,
                lon = 139.34,
                delayMinutes = 2,
                cars = 10,
                fromStationName = "拝島",
                toStationName = "牛浜",
                destinationName = "青梅",
                sectionText = "拝島〜牛浜間を走行中",
                isRunningBetweenStations = true
            )
        )
        val doko = listOf(
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "doko:145:1101T",
                trainNumber = "1101T",
                lineName = "青梅線",
                lineColorHex = "#F15A22",
                lat = 35.72,
                lon = 139.34,
                delayMinutes = 2,
                cars = 0,
                fromStationName = "拝島",
                toStationName = "牛浜",
                destinationName = "青梅",
                sectionText = "拝島〜牛浜間を走行中（どこトレ）",
                isRunningBetweenStations = true
            ),
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "doko:129:1261E",
                trainNumber = "1261E",
                lineName = "八高線",
                lineColorHex = "#A8A39D",
                lat = 35.66,
                lon = 139.35,
                delayMinutes = 3,
                cars = 0,
                fromStationName = "八王子",
                toStationName = "北八王子",
                destinationName = "高麗川",
                sectionText = "八王子〜北八王子間を走行中（どこトレ）",
                isRunningBetweenStations = true
            ),
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "doko:147:1465F",
                trainNumber = "1465F",
                lineName = "相模線",
                lineColorHex = "#009793",
                lat = 35.45,
                lon = 139.39,
                delayMinutes = 0,
                cars = 0,
                fromStationName = "海老名",
                toStationName = "入谷",
                destinationName = "橋本",
                sectionText = "海老名駅 停車中（どこトレ）",
                isRunningBetweenStations = false
            )
        )

        val mergedOdpt = JrEastRealtimeManager.mergeDokoTrainsIntoOdpt(odpt, doko)
        assertEquals(3, mergedOdpt.size)
        assertEquals(1, mergedOdpt.count { it.trainNumber == "1101T" })
        assertTrue(mergedOdpt.any { it.lineName == "八高線" && it.trainNumber == "1261E" })
        assertTrue(mergedOdpt.any { it.lineName == "相模線" && it.trainNumber == "1465F" })

        val timetableFallback = listOf(
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "tt:yamanote:1001G",
                trainNumber = "1001G",
                lineName = "山手線",
                lineColorHex = "#9ACD32",
                lat = 35.69,
                lon = 139.70,
                delayMinutes = 0,
                cars = 11,
                fromStationName = "新宿",
                toStationName = "新大久保",
                destinationName = "池袋・上野方面",
                sectionText = "新宿〜新大久保間を走行中",
                isRunningBetweenStations = true
            ),
            JrEastRealtimeManager.RealtimeJrTrain(
                id = "tt:sagami:1465F",
                trainNumber = "1465F",
                lineName = "相模線",
                lineColorHex = "#009793",
                lat = 35.44,
                lon = 139.38,
                delayMinutes = 0,
                cars = 4,
                fromStationName = "厚木",
                toStationName = "海老名",
                destinationName = "橋本",
                sectionText = "厚木〜海老名間を走行中",
                isRunningBetweenStations = true
            )
        )
        val mergedTimetable = JrEastRealtimeManager.mergeDokoTrainsWithTimetable(timetableFallback, doko)
        assertTrue(mergedTimetable.any { it.lineName == "山手線" && it.trainNumber == "1001G" })
        assertEquals(1, mergedTimetable.count { it.lineName == "相模線" })
        assertEquals("doko:147:1465F", mergedTimetable.first { it.lineName == "相模線" }.id)
    }

    @Test
    fun lowBandwidthPrioritizesNearestSuburbanLinesAndFindLiveTrainMatches() {
        val selected = DokoTrainRealtimeManager.selectLinesToFetch(
            activeLines = DokoTrainRealtimeManager.TARGET_LINES,
            centerLat = 35.655,
            centerLon = 139.339,
            isLowBandwidth = true,
            rotationOffset = 0
        )
        assertEquals(8, selected.size)
        val ids = selected.map { it.dokotrainId }
        assertTrue("八高線(129) should be prioritized near Hachioji", "129" in ids)
        assertTrue("相模線(147) should be prioritized near Hachioji", "147" in ids)
        assertTrue("青梅線(145) should be prioritized near Hachioji", "145" in ids)

        val now = LocalDateTime.of(2026, 12, 10, 8, 30)
        val epoch = now.atZone(ZoneId.of("Asia/Tokyo")).toEpochSecond()
        val stations = DokoTrainRealtimeManager.parseStationMasterJson(sampleStationsJson)
        val train = DokoTrainRealtimeManager.DokoLiveTrain(
            id = "doko:147:865F",
            dokotrainLineId = "147",
            lineNameJa = "相模線",
            trainNumber = "865F",
            trainTypeJa = "普通",
            trainName = "",
            delayMinutes = 3,
            bound = 2,
            isRunningBetweenStations = false,
            curStationId = "2241901090",
            preStationId = "",
            posStationId = "2241901180",
            endStationId = "2241901180",
            fromStationName = "海老名",
            toStationName = "橋本",
            destinationName = "橋本",
            fromLat = 35.45388,
            fromLon = 139.38873,
            toLat = null,
            toLon = null,
            updatedEpochSec = epoch
        )
        DokoTrainRealtimeManager.injectForTest(stations = stations, trains = listOf(train), timestampEpochSec = epoch)
        val found = DokoTrainRealtimeManager.findLiveTrain("865F", "相模線", now, JrEastRealtimeManager::isSameJrLineFamily)
        assertNotNull(found)
        assertEquals("海老名", found!!.fromStationName)
        assertEquals(3, found.delayMinutes)
    }
}
