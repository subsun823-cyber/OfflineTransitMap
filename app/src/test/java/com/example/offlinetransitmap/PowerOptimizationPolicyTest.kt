package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PowerOptimizationPolicyTest {

    @Test
    fun navFrameIntervalAdaptsToMovementModeAndBatterySaver() {
        assertEquals(33_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = false, isCameraSettled = true, batterySaverMode = false))
        assertEquals(66_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = false, isCameraSettled = true, batterySaverMode = true))

        assertEquals(50_000_000L, resolveNavFrameIntervalNs(isTrainNav = true, isStationary = false, isCameraSettled = true, batterySaverMode = false))
        assertEquals(83_000_000L, resolveNavFrameIntervalNs(isTrainNav = true, isStationary = false, isCameraSettled = true, batterySaverMode = true))

        assertEquals(200_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = true, batterySaverMode = false))
        assertEquals(500_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = true, batterySaverMode = true))

        // カメラ補間中（3D/2D切替直後など）は静止判定でもスムーズに収束させる
        assertEquals(33_000_000L, resolveNavFrameIntervalNs(isTrainNav = false, isStationary = true, isCameraSettled = false, batterySaverMode = false))
    }

    @Test
    fun navGpsProfileAdaptsToPhaseStationaryBackgroundAndBatterySaver() {
        val walkMoving = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertEquals(2_000L, walkMoving.gpsMinTimeMs)
        assertEquals(3f, walkMoving.gpsMinDistanceM, 0.01f)

        val bikeMoving = resolveNavGpsProfile(GuidanceKind.BICYCLE, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertEquals(1_500L, bikeMoving.gpsMinTimeMs)

        val stationary = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = true, isTrainOrBus = false, batterySaverMode = false)
        assertTrue(stationary.gpsMinTimeMs >= 5_000L)
        assertTrue(stationary.gpsMinDistanceM >= 8f)

        val wait = resolveNavGpsProfile(GuidanceKind.WAIT, isStationary = false, isTrainOrBus = false, batterySaverMode = false)
        assertTrue(wait.gpsMinTimeMs >= 10_000L)
        assertTrue(wait.gpsMinDistanceM >= 25f)

        val ride = resolveNavGpsProfile(GuidanceKind.RIDE, isStationary = false, isTrainOrBus = true, batterySaverMode = false)
        assertEquals(3_000L, ride.gpsMinTimeMs)
        assertEquals(15f, ride.gpsMinDistanceM, 0.01f)

        val bgRide = resolveNavGpsProfile(GuidanceKind.RIDE, isStationary = false, isTrainOrBus = true, batterySaverMode = false, isAppForeground = false)
        assertTrue(bgRide.gpsMinTimeMs >= 5_000L)
        assertTrue(bgRide.tickerIntervalMs >= 4_000L)

        val saverWalk = resolveNavGpsProfile(GuidanceKind.WALK, isStationary = false, isTrainOrBus = false, batterySaverMode = true)
        assertTrue(saverWalk.gpsMinTimeMs > walkMoving.gpsMinTimeMs)
        assertTrue(saverWalk.gpsMinDistanceM > walkMoving.gpsMinDistanceM)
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
