package com.example.offlinetransitmap

import android.location.Location
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime

class TransitDeadReckoningTest {

    @Before
    fun setUp() {
        TransitDeadReckoningEngine.reset()
    }

    @Test
    fun testDeadReckoningInTunnelWhenGpsLost() {
        val now = LocalDateTime.of(2026, 11, 7, 18, 0, 0)

        // 武蔵野線 新小平〜西国分寺 トンネル区間のモック線路ポリライン
        val trackCoords = listOf(
            Pair(35.7310, 139.4880), // 新小平
            Pair(35.7200, 139.4860), // トンネル内
            Pair(35.7100, 139.4840), // トンネル内
            Pair(35.7000, 139.4800)  // 西国分寺
        )
        val stops = listOf("新小平", "西国分寺")
        val stopCoords = listOf(trackCoords.first(), trackCoords.last())
        val stopMins = listOf(0, 4)

        val leg = RouteLeg(
            isWalk = false,
            fromName = "新小平",
            toName = "西国分寺",
            depTime = now,
            arrTime = now.plusMinutes(4),
            operatorLabel = "JR東日本",
            lineName = "武蔵野線",
            headsign = "府中本町",
            path = trackCoords,
            intermediateStops = stops,
            stopCoords = stopCoords,
            stopArrMinutes = stopMins
        )

        // 1. 最初はGPS正常受信中 (新小平駅発車直後)
        val nowMs = System.currentTimeMillis()
        TransitDeadReckoningEngine.onRealGpsCoords(
            lat = 35.7305,
            lon = 139.4879,
            speedMps = 21.0f,
            timeMs = nowMs,
            leg = leg
        )
        assertFalse("Real GPS should not trigger dead reckoning", TransitDeadReckoningEngine.isDeadReckoningActive)
        assertEquals(75.6f, TransitDeadReckoningEngine.currentEstimatedSpeedKmh, 0.5f)

        // 2. トンネル突入によりGPS途絶 (最後のGPSから4秒経過)
        Thread.sleep(50)
        TransitDeadReckoningEngine.step(leg, now.plusSeconds(3))

        // step() を数回進めてトンネル内の走行を確認
        val stateList = mutableListOf<TransitDeadReckoningEngine.DeadReckoningState>()
        for (i in 1..5) {
            TransitDeadReckoningEngine.step(leg, now.plusSeconds(3 + i.toLong()))
            val st = TransitDeadReckoningEngine.currentState
            assertNotNull(st)
            stateList.add(st!!)
        }

        assertTrue("Dead reckoning must be active in tunnel", TransitDeadReckoningEngine.isDeadReckoningActive)
        assertTrue("Estimated speed in tunnel should be around cruise speed (>50 km/h)", TransitDeadReckoningEngine.currentEstimatedSpeedKmh > 50f)

        // 3. トンネル内で線路に沿って進行していること (座標が南へ進んでいること)
        val firstState = stateList.first()
        val lastState = stateList.last()
        assertTrue("Train should move forward along track", lastState.latitude < firstState.latitude)

        // 4. トンネル脱出後に本物GPSが復帰
        TransitDeadReckoningEngine.onRealGpsCoords(
            lat = 35.7020,
            lon = 139.4805,
            speedMps = 18.0f,
            timeMs = System.currentTimeMillis(),
            leg = leg
        )
        assertFalse("Dead reckoning should disengage when real GPS recovers", TransitDeadReckoningEngine.isDeadReckoningActive)
        assertEquals(35.7020, TransitDeadReckoningEngine.currentState?.latitude ?: 0.0, 0.0001)
    }

    @Test
    fun testKeioUndergroundShinjukuToSasazuka() {
        val now = LocalDateTime.of(2026, 11, 7, 20, 0, 0)

        // 京王線 新宿〜初台〜幡ヶ谷〜笹塚 地下線区間
        val keioUnderground = listOf(
            Pair(35.6896, 139.7006), // 新宿地下ホーム
            Pair(35.6840, 139.6910), // 地下トンネル
            Pair(35.6800, 139.6840), // 初台
            Pair(35.6760, 139.6760), // 幡ヶ谷
            Pair(35.6738, 139.6672)  // 笹塚 (高架へ抜ける)
        )
        val stops = listOf("新宿", "初台", "幡ヶ谷", "笹塚")
        val stopCoords = listOf(keioUnderground[0], keioUnderground[2], keioUnderground[3], keioUnderground[4])
        val stopMins = listOf(0, 2, 4, 6)

        val leg = RouteLeg(
            isWalk = false,
            fromName = "新宿",
            toName = "笹塚",
            depTime = now,
            arrTime = now.plusMinutes(6),
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            headsign = "京王八王子",
            path = keioUnderground,
            intermediateStops = stops,
            stopCoords = stopCoords,
            stopArrMinutes = stopMins
        )

        // 新宿駅地下ホームでGPSが一切入らない状態からナビ開始
        TransitDeadReckoningEngine.step(leg, now)
        val startState = TransitDeadReckoningEngine.currentState
        assertNotNull(startState)
        assertTrue(TransitDeadReckoningEngine.isDeadReckoningActive)

        // 始点付近からスタートしていること
        assertEquals(keioUnderground[0].first, startState!!.latitude, 0.005)
        assertEquals(keioUnderground[0].second, startState.longitude, 0.005)

        // 10秒走行シミュレーション
        for (i in 1..10) {
            TransitDeadReckoningEngine.step(leg, now.plusSeconds(i.toLong()))
        }
        val progressed = TransitDeadReckoningEngine.currentState
        assertNotNull(progressed)
        // 西へ進んでいること (lon が小さくなっている)
        assertTrue("Train should progress westward from Shinjuku", progressed!!.longitude < keioUnderground[0].second)
    }

    @Test
    fun testStationaryUserDoesNotDriftDuringWalkToTrainNav() {
        val now = LocalDateTime.of(2026, 12, 8, 18, 0, 0)
        val trackCoords = listOf(
            Pair(35.6896, 139.7006),
            Pair(35.6800, 139.6840),
            Pair(35.6738, 139.6672)
        )
        val leg = RouteLeg(
            isWalk = false,
            fromName = "新宿",
            toName = "笹塚",
            depTime = now,
            arrTime = now.plusMinutes(6),
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            headsign = "京王八王子",
            path = trackCoords,
            intermediateStops = listOf("新宿", "笹塚"),
            stopCoords = listOf(trackCoords.first(), trackCoords.last()),
            stopArrMinutes = listOf(0, 6)
        )

        // 線路付近で静止している（速度 0.0 m/s）
        TransitDeadReckoningEngine.onRealGpsCoords(
            lat = 35.6896,
            lon = 139.7006,
            speedMps = 0.0f,
            timeMs = System.currentTimeMillis() - 5000L,
            leg = leg
        )

        // GPS間隔が空いて step() が呼ばれても勝手に動いてはならない
        for (i in 1..5) {
            TransitDeadReckoningEngine.step(leg, now.plusSeconds(i.toLong()))
        }
        assertFalse("Stationary user must not engage dead reckoning", TransitDeadReckoningEngine.isDeadReckoningActive)
        assertEquals(35.6896, TransitDeadReckoningEngine.currentState?.latitude ?: 0.0, 0.00001)
        assertEquals(139.7006, TransitDeadReckoningEngine.currentState?.longitude ?: 0.0, 0.00001)
    }

    @Test
    fun testOffTrackUserDoesNotTeleportOntoRailway() {
        val now = LocalDateTime.of(2026, 12, 8, 18, 0, 0)
        val trackCoords = listOf(
            Pair(35.6896, 139.7006),
            Pair(35.6800, 139.6840),
            Pair(35.6738, 139.6672)
        )
        val leg = RouteLeg(
            isWalk = false,
            fromName = "新宿",
            toName = "笹塚",
            depTime = now,
            arrTime = now.plusMinutes(6),
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            headsign = "京王八王子",
            path = trackCoords,
            intermediateStops = listOf("新宿", "笹塚"),
            stopCoords = listOf(trackCoords.first(), trackCoords.last()),
            stopArrMinutes = listOf(0, 6)
        )

        // 線路から約1km離れた自宅・駅外でGPSノイズにより速度が一時的に付いたケース
        TransitDeadReckoningEngine.onRealGpsCoords(
            lat = 35.6990,
            lon = 139.7006,
            speedMps = 4.0f,
            timeMs = System.currentTimeMillis() - 5000L,
            leg = leg
        )

        TransitDeadReckoningEngine.step(leg, now.plusSeconds(5))
        assertFalse("Off-track user (>350m away) must not engage dead reckoning", TransitDeadReckoningEngine.isDeadReckoningActive)
        assertEquals(35.6990, TransitDeadReckoningEngine.currentState?.latitude ?: 0.0, 0.00001)
        assertEquals(139.7006, TransitDeadReckoningEngine.currentState?.longitude ?: 0.0, 0.00001)
    }

    @Test
    fun testBeforeDepartureDoesNotMoveAndDisengageStopsDeadReckoning() {
        val depTime = LocalDateTime.of(2026, 12, 8, 18, 10, 0)
        val trackCoords = listOf(
            Pair(35.6896, 139.7006),
            Pair(35.6800, 139.6840),
            Pair(35.6738, 139.6672)
        )
        val leg = RouteLeg(
            isWalk = false,
            fromName = "新宿",
            toName = "笹塚",
            depTime = depTime,
            arrTime = depTime.plusMinutes(6),
            operatorLabel = "京王電鉄",
            lineName = "京王線",
            headsign = "京王八王子",
            path = trackCoords,
            intermediateStops = listOf("新宿", "笹塚"),
            stopCoords = listOf(trackCoords.first(), trackCoords.last()),
            stopArrMinutes = listOf(0, 6)
        )

        // 発車5分前（まだ徒歩で駅に向かっている／ホーム待機中）は地下でも勝手に進まない
        TransitDeadReckoningEngine.step(leg, depTime.minusMinutes(5))
        assertFalse("Must not engage dead reckoning before departure time", TransitDeadReckoningEngine.isDeadReckoningActive)

        // 発車時刻に地下発車して自律航法が作動した後、降車／徒歩へ切り替わったら即解除されること
        TransitDeadReckoningEngine.step(leg, depTime.plusSeconds(5))
        assertTrue("Underground departure at depTime should engage dead reckoning", TransitDeadReckoningEngine.isDeadReckoningActive)

        TransitDeadReckoningEngine.disengageIfNotRiding()
        assertFalse("disengageIfNotRiding must immediately disable dead reckoning", TransitDeadReckoningEngine.isDeadReckoningActive)
    }
}
