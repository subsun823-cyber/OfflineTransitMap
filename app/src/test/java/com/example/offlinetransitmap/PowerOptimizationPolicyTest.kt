package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerOptimizationPolicyTest {

    @Test
    fun navFrameIntervalAdaptsToMovementModeAndBatterySaver() {
        // 通常走行中は電車・徒歩/自転車ともに60fps（16ms）で滑らかに描画
        assertEquals(16_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = false, isCameraSettled = true, batterySaverMode = false))
        assertEquals(33_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = false, isCameraSettled = true, batterySaverMode = true))

        assertEquals(16_000_000L, resolveNavFrameIntervalNs(isTrainNav = true, isStationary = false, isCameraSettled = true, batterySaverMode = false))
        assertEquals(50_000_000L, resolveNavFrameIntervalNs(isTrainNav = true, isStationary = false, isCameraSettled = true, batterySaverMode = true))

        assertEquals(200_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = true, batterySaverMode = false))
        assertEquals(500_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = true, batterySaverMode = true))

        // カメラ補間中（3D/2D切替直後など）は静止判定でも60fpsでスムーズに収束させる
        assertEquals(16_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = false, batterySaverMode = false))
    }

    @Test
    fun navGpsProfileAdaptsToPhaseStationaryBackgroundAndBatterySaver() {
        val walkMoving = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertEquals(1_000L, walkMoving.gpsMinTimeMs)
        assertEquals(1.5f, walkMoving.gpsMinDistanceM, 0.01f)

        val bikeMoving = resolveNavGpsProfile(GuidanceKind.BICYCLE, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertEquals(1_000L, bikeMoving.gpsMinTimeMs)

        val stationary = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = true, isTrainOrBus = false, batterySaverMode = false)
        assertTrue(stationary.gpsMinTimeMs >= 5_000L)
        assertTrue(stationary.gpsMinDistanceM >= 8f)

        val wait = resolveNavGpsProfile(GuidanceKind.WAIT, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertTrue(wait.gpsMinTimeMs >= 10_000L)
        assertTrue(wait.gpsMinDistanceM >= 25f)

        val ride = resolveNavGpsProfile(GuidanceKind.RIDE, isStationary = false, isTrainOrBus = true, batterySaverMode = false)
        assertEquals(1_000L, ride.gpsMinTimeMs)
        assertEquals(5f, ride.gpsMinDistanceM, 0.01f)

        val bgRide = resolveNavGpsProfile(GuidanceKind.RIDE, isStationary = false, isTrainOrBus = true, batterySaverMode = false, isAppForeground = false)
        assertTrue(bgRide.gpsMinTimeMs >= 5_000L)
        assertTrue(bgRide.gpsMinDistanceM >= 25f)
        assertTrue(bgRide.tickerIntervalMs >= 4_000L)

        val saverWalk = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = false, isTrainOrBus = false, batterySaverMode = true)
        assertTrue(saverWalk.gpsMinTimeMs > walkMoving.gpsMinTimeMs)
        assertTrue(saverWalk.gpsMinDistanceM > walkMoving.gpsMinDistanceM)
    }

    @Test
    fun smoothMapNavTracker_neverOvershootsBlueRouteAndTrimsLongRailPaths() {
        val tracker = SmoothMapNavTracker()
        // 1,200頂点（従来の900頂点上限を超える長距離路線）を構築
        val longRailPath = (0..1200).map { i -> Pair(35.6500 + i * 0.0001, 139.3400) }
        tracker.setMasterPolyline(longRailPath)
        val totalLen = tracker.totalLengthMeters
        assertTrue(totalLen > 10_000.0)

        // 1. 走行中の1Hz GPS追従＋60fpsステップ補間
        var tMs = 1_000_000L
        tracker.onLocationFix(35.6500, 139.3400, true, 20.0, true, 0.0, 800.0, nowMs = tMs)
        tMs += 1000L
        tracker.onLocationFix(35.65018, 139.3400, true, 20.0, true, 0.0, 800.0, nowMs = tMs)
        repeat(60) {
            tMs += 16L
            tracker.stepFrame(0.016, lookAheadMeters = 70.0, nowMs = tMs)
        }
        assertTrue(tracker.isLockedOnPath)
        val trimmed = tracker.buildTrimmedWalkRouteGeoJson()
        assertTrue("1200頂点超でも青線トリミングGeoJSONが生成されること", !trimmed.isNullOrBlank())
        assertTrue(
            "トリミング青線の先頭頂点が現在地アイコンのdisplayLon/displayLatと完全一致すること",
            trimmed!!.contains("[${tracker.displayLon},${tracker.displayLat}]")
        )

        // 2. 急減速・停車時に目標位置を通り越して飛び出さないこと（従来の55%巡航バグ回帰テスト）
        val stopLat = 35.65030
        tMs += 1000L
        tracker.onLocationFix(stopLat, 139.3400, true, 0.0, true, 0.0, 800.0, nowMs = tMs)
        val maxAllowedLat = stopLat + 0.00015 // 許容16m以内（従来バグでは+30〜60m以上暴走していた）
        repeat(120) {
            tMs += 16L
            tracker.stepFrame(0.016, lookAheadMeters = 70.0, nowMs = tMs)
            assertTrue("停車後に現在地が青線先方へ飛び出さないこと: ${tracker.displayLat}", tracker.displayLat <= maxAllowedLat)
        }

        // 3. ルート終端付近でも絶対にルート長を超過しないこと
        tMs += 1000L
        tracker.onLocationFix(longRailPath.last().first, 139.3400, true, 22.0, true, 0.0, 800.0, nowMs = tMs)
        repeat(90) {
            tMs += 16L
            tracker.stepFrame(0.016, lookAheadMeters = 70.0, nowMs = tMs)
            assertTrue("終端超過禁止", tracker.currentAlongMeters <= totalLen + 1e-6)
        }
    }

    @Test
    fun odptPollIntervalConservesModemAndMobileData() {
        assertEquals(60_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false))
        assertEquals(120_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false, batterySaverMode = true))
        assertEquals(30_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false, isHobbyRadarActive = true))
        assertEquals(60_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false, isHobbyRadarActive = true, batterySaverMode = true))
        assertEquals(120_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false, isNavigating = true))
        assertEquals(180_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = false, isNavigating = true, batterySaverMode = true))
        assertEquals(120_000L, LowBandwidthHttpHelper.computeRecommendedPollIntervalMs(isLowBandwidth = true, isHobbyRadarActive = true))
    }

    @Test
    fun mapLocationTrackingModeCyclesNorthAndHeadingUp() {
        assertEquals(MapLocationTrackingMode.FOLLOW_NORTH, nextMapLocationTrackingMode(MapLocationTrackingMode.FREE))
        assertEquals(MapLocationTrackingMode.FOLLOW_HEADING, nextMapLocationTrackingMode(MapLocationTrackingMode.FOLLOW_NORTH))
        assertEquals(MapLocationTrackingMode.FOLLOW_NORTH, nextMapLocationTrackingMode(MapLocationTrackingMode.FOLLOW_HEADING))
    }

    @Test
    fun compassAndOverlayButtonsNeverOverlapAcrossAllModes() {
        val density = 3.0f
        val compassPx = (48f * density).toInt()

        // 1. ホーム画面: 検索バー＋クイックチップ（例: 520px）の下に確実に余白を持って配置
        val (homeCompassTop, homeLocateTop) = computeCompassAnd3dTopMarginsPx(
            followMode = false,
            isTrainNav = false,
            navTopInsetPx = 0,
            topOverlayInsetPx = 520,
            statusBarInsetPx = 108,
            density = density
        )
        assertTrue(homeCompassTop >= 520 + (10f * density).toInt())
        assertTrue(homeLocateTop >= homeCompassTop + compassPx + (12f * density).toInt())

        // 2. 目的地カード・経路プレビュー時（上部ヘッダーなし）: ステータスバーより下に配置
        val (previewCompassTop, previewLocateTop) = computeCompassAnd3dTopMarginsPx(
            followMode = false,
            isTrainNav = false,
            navTopInsetPx = 0,
            topOverlayInsetPx = 0,
            statusBarInsetPx = 120,
            density = density
        )
        assertTrue(previewCompassTop >= 120 + (12f * density).toInt())
        assertTrue(previewLocateTop >= previewCompassTop + compassPx + (12f * density).toInt())

        // 3. 電車LCDナビ中: コンパス(12dp)と3D切替ボタンが絶対に重ならない
        val (trainCompassTop, train3dTop) = computeCompassAnd3dTopMarginsPx(
            followMode = true,
            isTrainNav = true,
            navTopInsetPx = 800,
            topOverlayInsetPx = 0,
            statusBarInsetPx = 108,
            density = density
        )
        assertEquals((12f * density).toInt(), trainCompassTop)
        assertTrue(train3dTop >= trainCompassTop + compassPx + (12f * density).toInt())

        // 4. 徒歩・自転車ナビ中: 上部ターンカードの下にコンパス、そのさらに下に3D切替ボタン
        val (walkCompassTop, walk3dTop) = computeCompassAnd3dTopMarginsPx(
            followMode = true,
            isTrainNav = false,
            navTopInsetPx = 540,
            topOverlayInsetPx = 0,
            statusBarInsetPx = 108,
            density = density
        )
        assertTrue(walkCompassTop >= 540 + (12f * density).toInt())
        assertTrue(walk3dTop >= walkCompassTop + compassPx + (12f * density).toInt())
    }
}
