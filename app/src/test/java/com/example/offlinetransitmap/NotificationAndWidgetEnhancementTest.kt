package com.example.offlinetransitmap

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class NotificationAndWidgetEnhancementTest {

    private fun makeStatusItem(
        id: String,
        lineName: String,
        statusKind: String,
        statusLabel: String,
        detail: String,
        cat: MetroServiceCategory = MetroServiceCategory.JR_EAST
    ) = MetroServiceLineItem(
        id = id,
        operatorName = "JR東日本",
        lineName = lineName,
        lineColor = Color(0xFF1A73E8),
        linePrefix = "JC",
        isCircleBadge = false,
        category = cat,
        statusKind = statusKind,
        statusLabel = statusLabel,
        detailText = detail,
        focusLatLon = null,
        focusStationName = lineName
    )

    @Test
    fun summarizeServiceStatusPrioritizesSuspensionAndConcreteReasons() {
        val snap = MetroServiceBoardSnapshot(
            items = listOf(
                makeStatusItem("1", "南武線", "delay", "遅延", "一部列車に最大約5分の遅れ（2本）"),
                makeStatusItem("2", "中央線快速", "delay", "遅延", "高尾駅での信号確認の影響で上下線に遅れ"),
                makeStatusItem("3", "東海道本線（熱海〜豊橋）", "suspend", "運転見合わせ", "沿線火災の影響で運転を見合わせています", MetroServiceCategory.JR_CENTRAL),
                makeStatusItem("4", "山手線", "normal", "平常運転", "平常どおり運転しています")
            ),
            suspendedCount = 1,
            delayedCount = 2,
            infoCount = 0,
            normalCount = 1,
            hasLiveFeed = true,
            updatedTimeLabel = "18:10現在"
        )

        val brief = summarizeServiceStatusForWidgetAndNotif(snap, maxIssues = 3)
        assertEquals(1, brief.suspendedCount)
        assertEquals(2, brief.delayedCount)
        assertEquals("運転見合わせ 1路線", brief.badgeText)
        assertEquals(3, brief.topIssues.size)
        // 優先順: 運転見合わせ > 明確な理由あり遅延 > 汎用遅延
        assertEquals("東海道本線（熱海〜豊橋）", brief.topIssues[0].lineName)
        assertEquals("中央線快速", brief.topIssues[1].lineName)
        assertEquals("南武線", brief.topIssues[2].lineName)
        assertTrue(brief.topIssues[1].hasConcreteReason)
        assertFalse(brief.topIssues[2].hasConcreteReason)
    }

    @Test
    fun delayAlertCooldownPreventsDuplicateSpamAndSkipsGenericDelays() {
        QuickStatusNotificationManager.resetAlertCooldownsForTest()
        val chuoDelay1 = ServiceIssueBrief(
            "中央線快速",
            "JR東日本",
            "delay",
            "遅延",
            "19時10分現在、信号確認の影響で一部列車に約10分の遅れ",
            hasConcreteReason = true
        )
        val chuoDelaySlightlyUpdated = ServiceIssueBrief(
            "中央線快速電車",
            "JR東日本",
            "delay",
            "遅延",
            "19時25分現在、信号確認の影響で一部列車に約12分の遅れ",
            hasConcreteReason = true
        )
        val genericDelay = ServiceIssueBrief("南武線", "JR東日本", "delay", "遅延", "一部列車に遅れ", hasConcreteReason = false)
        val resumedDelay = ServiceIssueBrief(
            "京王線",
            "京王電鉄",
            "delay",
            "遅延",
            "人身事故の影響で運転を見合わせていましたが、19時15分ごろに再開いたしました。一部列車に遅れがでています。",
            hasConcreteReason = true
        )
        val t0 = 1_700_000_000_000L

        // 初回: 中央線快速のみ通知（理由なし遅延・再開済み残遅延は除外）
        val first = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(chuoDelay1, genericDelay, resumedDelay), t0)
        assertEquals(1, first.size)
        assertEquals("中央線快速", first[0].lineName)

        // 35分後・時刻や分数が僅かに変わった同一事象＋路線名表記揺れ → 6時間抑止で絶対に再通知しない
        val second = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(chuoDelaySlightlyUpdated), t0 + 35 * 60_000L)
        assertTrue(second.isEmpty())

        // 3時間後も同じ事象なら再通知しない
        val third = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(chuoDelaySlightlyUpdated), t0 + 3 * 60 * 60_000L)
        assertTrue(third.isEmpty())

        // 15分後に別路線の「通常遅延」が来ても全体45分スロットルで連続通知しない
        val otherLineDelay = ServiceIssueBrief("横浜線", "JR東日本", "delay", "遅延", "急病人救護の影響で遅れ", hasConcreteReason = true)
        val tooSoonOtherDelay = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(otherLineDelay), t0 + 15 * 60_000L)
        assertTrue(tooSoonOtherDelay.isEmpty())

        // ただし「運転見合わせ」への新規発生・深刻化は即座に通知可能
        val urgentSuspend = ServiceIssueBrief("中央線快速", "JR東日本", "suspend", "運転見合わせ", "人身事故の影響で運転を見合わせています", hasConcreteReason = true)
        val urgent = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(urgentSuspend), t0 + 20 * 60_000L)
        assertEquals(1, urgent.size)
        assertEquals("suspend", urgent[0].statusKind)

        // 6時間以上経過後は新規インシデントとして再通知可能
        val after6h = QuickStatusNotificationManager.selectNewDelayAlerts(listOf(chuoDelay1), t0 + 6 * 60 * 60_000L + 60_000L)
        assertEquals(1, after6h.size)
    }

    @Test
    fun widgetStationCyclingAndDepartureFormattingWorkCorrectly() {
        assertEquals(1, TransitStatusWidgetProvider.cycleStationIndex(0, 1, 3))
        assertEquals(0, TransitStatusWidgetProvider.cycleStationIndex(2, 1, 3))
        assertEquals(2, TransitStatusWidgetProvider.cycleStationIndex(0, -1, 3))
        assertEquals(0, TransitStatusWidgetProvider.cycleStationIndex(0, 1, 0))

        val now = LocalDateTime.of(2026, 12, 11, 18, 10)
        val dep = Departure(
            operatorLabel = "JR東日本",
            lineName = "中央線快速",
            lineColor = 0xFFF15A22L,
            headsign = "東京",
            detail = "2番線 · 快速",
            time = LocalDateTime.of(2026, 12, 11, 18, 15),
            platform = "2番線",
            isRealtime = true,
            delayMinutes = 3
        )
        val row = TransitStatusWidgetProvider.formatWidgetDepartureRow(dep, now)
        assertTrue(row.contains("18:15"))
        assertTrue(row.contains("4分後"))
        assertTrue(row.contains("+3分"))
        assertTrue(row.contains("東京行"))
        assertTrue(row.contains("2番線"))
    }

    @Test
    fun richNavNotificationSpecBuildsProgressSubTextAndRideDetails() {
        val depTime = LocalDateTime.of(2026, 12, 11, 18, 0)
        val arrTime = LocalDateTime.of(2026, 12, 11, 18, 20)
        val leg = RouteLeg(
            isWalk = false,
            fromName = "高尾",
            toName = "八王子",
            depTime = depTime,
            arrTime = arrTime,
            lineName = "中央線快速",
            lineColor = 0xFFF15A22L,
            headsign = "東京",
            platform = "3番線",
            intermediateStops = listOf("西八王子"),
            path = emptyList()
        )
        val itin = Itinerary(
            legs = listOf(leg),
            departure = depTime,
            arrival = arrTime,
            transfers = 0,
            fare = 200,
            knownFare = 200,
            routeKey = "test_chuo"
        )
        val guidance = Guidance(
            kind = GuidanceKind.RIDE,
            title = "八王子で降車",
            subtitle = "次は西八王子",
            distanceMeters = 1800,
            targetLat = 35.655,
            targetLon = 139.339,
            next = "八王子で横浜線へ乗換",
            remainingMinutes = 5,
            arrival = arrTime
        )

        val spec = buildRichNavNotificationSpec(
            title = guidance.title,
            baseText = guidance.subtitle,
            guidance = guidance,
            itinerary = itin,
            alertsMuted = true
        )
        assertEquals(75, spec.progressPercent)
        assertTrue(spec.subText.contains("八王子"))
        assertTrue(spec.subText.contains("18:20着予定"))
        assertTrue(spec.subText.contains("残り5分"))
        assertTrue(spec.subText.contains("アラート消音中"))
        assertTrue(spec.expandedText.contains("次：八王子で横浜線へ乗換"))
        assertTrue(spec.expandedText.contains("3番線"))

        val banner = TransitStatusWidgetProvider.buildActiveNavBannerText(true, guidance, itin)
        assertNotNull(banner)
        assertTrue(banner!!.contains("ナビ中：八王子で降車"))
        assertTrue(banner.contains("18:20着"))
        assertNull(TransitStatusWidgetProvider.buildActiveNavBannerText(false, guidance, itin))
    }

    @Test
    fun notificationPreferencesHaveSafeDefaults() {
        val prefs = AppPreferences()
        assertFalse(prefs.quickStatusNotificationEnabled)
        assertTrue(prefs.delayAlertNotificationEnabled)
    }

    @Test
    fun backgroundSchedulerSpecAdaptsToFlagsBatterySaverAndQuietHours() {
        // 両方OFFならバックグラウンドジョブは登録しない（null）
        assertNull(
            TransitBackgroundScheduler.resolveBackgroundJobSpec(
                quickStatusEnabled = false,
                delayAlertEnabled = false,
                batterySaverMode = false
            )
        )

        // 遅延通知のみON: 15分周期＋オンライン時のみ実行
        val delayOnly = TransitBackgroundScheduler.resolveBackgroundJobSpec(
            quickStatusEnabled = false,
            delayAlertEnabled = true,
            batterySaverMode = false
        )
        assertNotNull(delayOnly)
        assertEquals(15 * 60_000L, delayOnly!!.intervalMs)
        assertTrue(delayOnly.requireNetwork)

        // 常駐クイック通知ON: オフラインでも次発更新するため requireNetwork = false
        val quickOn = TransitBackgroundScheduler.resolveBackgroundJobSpec(
            quickStatusEnabled = true,
            delayAlertEnabled = true,
            batterySaverMode = false
        )
        assertNotNull(quickOn)
        assertEquals(15 * 60_000L, quickOn!!.intervalMs)
        assertFalse(quickOn.requireNetwork)

        // 省電力モードON: 30分周期へ延長
        val saver = TransitBackgroundScheduler.resolveBackgroundJobSpec(
            quickStatusEnabled = false,
            delayAlertEnabled = true,
            batterySaverMode = true
        )
        assertNotNull(saver)
        assertEquals(30 * 60_000L, saver!!.intervalMs)

        // 深夜静穏ウィンドウ（01:00〜04:29）判定
        assertFalse(TransitBackgroundScheduler.isQuietOvernightWindow(0, 59))
        assertTrue(TransitBackgroundScheduler.isQuietOvernightWindow(1, 0))
        assertTrue(TransitBackgroundScheduler.isQuietOvernightWindow(3, 15))
        assertTrue(TransitBackgroundScheduler.isQuietOvernightWindow(4, 29))
        assertFalse(TransitBackgroundScheduler.isQuietOvernightWindow(4, 30))
        assertFalse(TransitBackgroundScheduler.isQuietOvernightWindow(19, 30))
    }
}
