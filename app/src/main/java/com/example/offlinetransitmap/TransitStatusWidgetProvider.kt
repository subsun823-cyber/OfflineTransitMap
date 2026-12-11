package com.example.offlinetransitmap

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * Androidホーム画面ウィジェット（マイ駅 次発・運行情報・クイック出発）:
 * - 複数の登録済み「マイ駅」をウィジェット上から ◀ / ▶ で切替可能
 * - 次発3本（1分繰り上げ表示＋リアルタイム遅れ＋番線）、終電カウントダウン、運行情報サマリーを表示
 * - ナビ実行中は最上部にライブ案内バナー（次の停車／降車駅・到着予定時刻）を表示
 * - 「時刻表」「自宅へ」「運行情報」「検索」の1タップ起動に対応
 */
class TransitStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        dispatchAsyncUpdate(context, appWidgetManager, appWidgetIds, fetchLive = false)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        val mgr = AppWidgetManager.getInstance(context)
        when (action) {
            ACTION_REFRESH_WIDGET -> {
                val explicitId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                val ids = if (explicitId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                    intArrayOf(explicitId)
                } else {
                    mgr.getAppWidgetIds(ComponentName(context, TransitStatusWidgetProvider::class.java))
                }
                val fetchLive = intent.getBooleanExtra(EXTRA_FETCH_LIVE, false)
                dispatchAsyncUpdate(context, mgr, ids, fetchLive = fetchLive)
            }
            ACTION_PREV_STATION, ACTION_NEXT_STATION -> {
                val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
                if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return
                val stations = DailyOfflineRepository.getMyStations(context)
                if (stations.size >= 2) {
                    val curIdx = readSelectedStationIndex(context, widgetId)
                    val delta = if (action == ACTION_NEXT_STATION) 1 else -1
                    val nextIdx = cycleStationIndex(curIdx, delta, stations.size)
                    writeSelectedStationIndex(context, widgetId, nextIdx)
                }
                dispatchAsyncUpdate(context, mgr, intArrayOf(widgetId), fetchLive = false)
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        val sp = context.getSharedPreferences(PREF_WIDGET, Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) {
            sp.remove("station_idx_$id")
        }
        sp.apply()
    }

    private fun dispatchAsyncUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        fetchLive: Boolean
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        widgetExecutor.execute {
            try {
                if (fetchLive) {
                    QuickStatusNotificationManager.refreshLiveFeedsLight(appCtx, forceRefresh = true)
                }
                for (widgetId in idsCopy) {
                    runCatching { updateSingleWidget(appCtx, appWidgetManager, widgetId) }
                }
                if (fetchLive) {
                    ServiceStatusWidgetProvider.requestUpdate(appCtx)
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.example.offlinetransitmap.ACTION_REFRESH_TRANSIT_WIDGET"
        const val ACTION_PREV_STATION = "com.example.offlinetransitmap.ACTION_WIDGET_PREV_STATION"
        const val ACTION_NEXT_STATION = "com.example.offlinetransitmap.ACTION_WIDGET_NEXT_STATION"
        private const val EXTRA_FETCH_LIVE = "extra_fetch_live"
        private const val PREF_WIDGET = "transit_status_widget_prefs"
        private val widgetExecutor = Executors.newSingleThreadExecutor()

        fun requestUpdate(context: Context, fetchLive: Boolean = false) {
            val intent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
                putExtra(EXTRA_FETCH_LIVE, fetchLive)
            }
            context.sendBroadcast(intent)
        }

        internal fun cycleStationIndex(currentIndex: Int, delta: Int, totalCount: Int): Int {
            if (totalCount <= 0) return 0
            val safe = currentIndex.coerceIn(0, totalCount - 1)
            return ((safe + delta) % totalCount + totalCount) % totalCount
        }

        private fun readSelectedStationIndex(context: Context, appWidgetId: Int): Int {
            val sp = context.getSharedPreferences(PREF_WIDGET, Context.MODE_PRIVATE)
            return sp.getInt("station_idx_$appWidgetId", 0).coerceAtLeast(0)
        }

        private fun writeSelectedStationIndex(context: Context, appWidgetId: Int, index: Int) {
            val sp = context.getSharedPreferences(PREF_WIDGET, Context.MODE_PRIVATE)
            sp.edit().putInt("station_idx_$appWidgetId", index.coerceAtLeast(0)).apply()
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_transit_status)
            val now = LocalDateTime.now()
            val timeLabel = "%02d:%02d".format(now.hour, now.minute)

            // アプリ通常起動
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPi = AppShortcutIntent.buildPendingIntent(context, appWidgetId * 16 + 1, launchIntent)
            views.setOnClickPendingIntent(R.id.widget_root, launchPi)

            // ナビ実行中バナー
            val navBanner = buildActiveNavBannerText(
                active = NavigationState.active,
                guidance = NavigationState.guidance,
                itinerary = NavigationState.itinerary
            )
            if (navBanner != null) {
                views.setViewVisibility(R.id.widget_nav_banner, View.VISIBLE)
                views.setTextViewText(R.id.widget_nav_banner, navBanner)
                views.setOnClickPendingIntent(R.id.widget_nav_banner, launchPi)
            } else {
                views.setViewVisibility(R.id.widget_nav_banner, View.GONE)
            }

            // 更新ボタン（オンライン時はライブ運行情報も再取得）
            val refreshIntent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                putExtra(EXTRA_FETCH_LIVE, true)
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                appWidgetId * 16 + 2,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_btn, refreshPi)

            // 複数マイ駅切替ボタン
            val stations = DailyOfflineRepository.getMyStations(context)
            val showSwitch = stations.size >= 2
            views.setViewVisibility(R.id.widget_prev_station_btn, if (showSwitch) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_next_station_btn, if (showSwitch) View.VISIBLE else View.GONE)
            if (showSwitch) {
                val prevIntent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                    action = ACTION_PREV_STATION
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                }
                val nextIntent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                    action = ACTION_NEXT_STATION
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                }
                views.setOnClickPendingIntent(
                    R.id.widget_prev_station_btn,
                    PendingIntent.getBroadcast(context, appWidgetId * 16 + 3, prevIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
                views.setOnClickPendingIntent(
                    R.id.widget_next_station_btn,
                    PendingIntent.getBroadcast(context, appWidgetId * 16 + 4, nextIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                )
            }

            // 運行情報サマリー（全ウィジェット共通で表示）
            val statusSnapshot = QuickStatusNotificationManager.collectCurrentServiceSnapshot(context, now)
            val statusBrief = summarizeServiceStatusForWidgetAndNotif(statusSnapshot, maxIssues = 2)
            views.setTextViewText(R.id.widget_service_status, statusBrief.compactSummary)
            val statusColor = when {
                statusBrief.suspendedCount > 0 -> Color.parseColor("#FCA5A5")
                statusBrief.delayedCount > 0 -> Color.parseColor("#FCD34D")
                statusBrief.hasLiveFeed -> Color.parseColor("#86EFAC")
                else -> Color.parseColor("#94A3B8")
            }
            views.setTextColor(R.id.widget_service_status, statusColor)

            val statusPi = AppShortcutIntent.buildPendingIntent(
                context,
                appWidgetId * 16 + 5,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
            )
            val homePi = AppShortcutIntent.buildPendingIntent(
                context,
                appWidgetId * 16 + 6,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_GO_HOME)
            )
            val searchPi = AppShortcutIntent.buildPendingIntent(
                context,
                appWidgetId * 16 + 7,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SEARCH)
            )
            views.setOnClickPendingIntent(R.id.widget_service_status, statusPi)
            views.setOnClickPendingIntent(R.id.widget_btn_status, statusPi)
            views.setOnClickPendingIntent(R.id.widget_btn_home, homePi)
            views.setOnClickPendingIntent(R.id.widget_btn_search, searchPi)

            val selectedIdx = if (stations.isEmpty()) 0 else readSelectedStationIndex(context, appWidgetId).coerceIn(0, stations.lastIndex)
            val pinned = stations.getOrNull(selectedIdx)
            if (pinned == null) {
                views.setTextViewText(R.id.widget_eyebrow, "マイ駅 時刻表 · $timeLabel")
                views.setTextViewText(R.id.widget_station_name, "マイ駅未登録")
                views.setTextViewText(R.id.widget_dep_1, "アプリ内の「マイ駅」から駅を登録してください")
                views.setTextViewText(R.id.widget_dep_2, "次発電車・終電・運行情報をまとめて表示します")
                views.setViewVisibility(R.id.widget_dep_3, View.GONE)
                views.setTextViewText(R.id.widget_last_train, "")
                views.setOnClickPendingIntent(R.id.widget_station_header, launchPi)
                views.setOnClickPendingIntent(R.id.widget_btn_timetable, launchPi)
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }

            // 駅名ヘッダー・時刻表ボタンでその駅の時刻表シートを直接開く
            val openStationPi = AppShortcutIntent.buildPendingIntent(
                context,
                appWidgetId * 16 + 8,
                AppShortcutIntent.buildOpenStationIntent(context, pinned)
            )
            views.setOnClickPendingIntent(R.id.widget_station_header, openStationPi)
            views.setOnClickPendingIntent(R.id.widget_btn_timetable, openStationPi)

            val eyebrow = if (stations.size >= 2) {
                "マイ駅 ${selectedIdx + 1}/${stations.size} · ${timeLabel}更新"
            } else {
                "マイ駅 時刻表 · ${timeLabel}更新"
            }
            views.setTextViewText(R.id.widget_eyebrow, eyebrow)
            val stationLabel = if (pinned.kind == "bus" || pinned.name.endsWith("駅") || pinned.name.endsWith("停留所")) {
                pinned.name
            } else {
                "${pinned.name}駅"
            }
            views.setTextViewText(R.id.widget_station_name, stationLabel)

            val db = TimetableDb.open(context)
            if (db == null) {
                views.setTextViewText(R.id.widget_dep_1, "時刻表データを準備中…")
                views.setTextViewText(R.id.widget_dep_2, "")
                views.setViewVisibility(R.id.widget_dep_3, View.GONE)
                views.setTextViewText(R.id.widget_last_train, "アプリを一度起動してください")
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }

            val upcoming = try {
                db.departures(
                    stationId = pinned.id,
                    now = now,
                    limit = 3,
                    stationName = pinned.name,
                    kind = pinned.kind
                )
            } catch (_: Exception) {
                emptyList()
            }

            // 深夜0:00〜3:59は前日ダイヤの終電を参照する
            val transitDate = if (now.hour < 4) now.toLocalDate().minusDays(1) else now.toLocalDate()
            val fullDay = try {
                db.fullDayDepartures(
                    stationId = pinned.id,
                    targetDate = transitDate,
                    stationName = pinned.name,
                    kind = pinned.kind
                )
            } catch (_: Exception) {
                emptyList()
            }

            if (upcoming.isEmpty()) {
                views.setTextViewText(R.id.widget_dep_1, "本日の発車便はありません")
                views.setTextViewText(R.id.widget_dep_2, "")
                views.setViewVisibility(R.id.widget_dep_3, View.GONE)
            } else {
                views.setTextViewText(R.id.widget_dep_1, formatWidgetDepartureRow(upcoming[0], now))
                views.setTextViewText(
                    R.id.widget_dep_2,
                    upcoming.getOrNull(1)?.let { formatWidgetDepartureRow(it, now) } ?: ""
                )
                val dep3 = upcoming.getOrNull(2)
                if (dep3 != null) {
                    views.setViewVisibility(R.id.widget_dep_3, View.VISIBLE)
                    views.setTextViewText(R.id.widget_dep_3, formatWidgetDepartureRow(dep3, now))
                } else {
                    views.setViewVisibility(R.id.widget_dep_3, View.GONE)
                }
            }

            val lastTrain = DailyOfflineRepository.computeLastTrainCountdown(fullDay, now)
            views.setTextViewText(R.id.widget_last_train, "終電：${lastTrain.statusText}")
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun buildActiveNavBannerText(
            active: Boolean,
            guidance: Guidance?,
            itinerary: Itinerary?
        ): String? {
            if (!active || guidance == null) return null
            val eta = "%02d:%02d着".format(guidance.arrival.hour, guidance.arrival.minute)
            val rem = if (guidance.remainingMinutes > 0L) "残り${guidance.remainingMinutes}分" else "まもなく到着"
            val title = guidance.title.ifBlank { itinerary?.legs?.lastOrNull()?.toName ?: "ナビ中" }
            return "ナビ中：$title · $rem($eta)"
        }

        internal fun formatWidgetDepartureRow(dep: Departure, now: LocalDateTime): String {
            val hhmm = "%02d:%02d".format(dep.time.hour, dep.time.minute)
            val rawMin = Duration.between(now, dep.time).toMinutes()
            // アプリ内の時刻表と揃えた1分繰り上げ表示
            val advMin = (rawMin - 1L).coerceAtLeast(0L)
            val remain = if (advMin <= 0L) "今すぐ" else "${advMin}分後"
            val delaySuffix = if (dep.isRealtime && dep.delayMinutes >= 1) " +${dep.delayMinutes}分" else ""
            val platPrefix = if (dep.platform.isNotBlank()) "[${dep.platform}] " else ""
            val rawDest = dep.headsign.ifBlank { dep.lineName }.trim()
            val destWithSuffix = if (rawDest.endsWith("行") || rawDest.endsWith("行き") || rawDest.contains("方面")) rawDest else "${rawDest}行"
            return "$hhmm ($remain$delaySuffix) $platPrefix${dep.lineName} $destWithSuffix"
        }
    }
}
