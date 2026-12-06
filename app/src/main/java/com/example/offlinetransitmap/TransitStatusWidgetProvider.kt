package com.example.offlinetransitmap

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * Androidホーム画面ウィジェット:
 * 登録済み「マイ駅」の次発2本（1分繰り上げ表示）と終電カウントダウンを完全オフラインで表示
 */
class TransitStatusWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        widgetExecutor.execute {
            try {
                for (widgetId in idsCopy) {
                    runCatching { updateSingleWidget(appCtx, appWidgetManager, widgetId) }
                }
            } finally {
                runCatching { pendingResult?.finish() }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH_WIDGET) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, TransitStatusWidgetProvider::class.java))
            onUpdate(context, mgr, ids)
        }
    }

    companion object {
        const val ACTION_REFRESH_WIDGET = "com.example.offlinetransitmap.ACTION_REFRESH_TRANSIT_WIDGET"
        private val widgetExecutor = Executors.newSingleThreadExecutor()

        fun requestUpdate(context: Context) {
            val intent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
            }
            context.sendBroadcast(intent)
        }

        private fun updateSingleWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_transit_status)

            // アプリ起動用 PendingIntent
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val launchPi = PendingIntent.getActivity(
                context,
                appWidgetId * 2,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, launchPi)

            // 更新ボタン用 PendingIntent
            val refreshIntent = Intent(context, TransitStatusWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_WIDGET
            }
            val refreshPi = PendingIntent.getBroadcast(
                context,
                appWidgetId * 2 + 1,
                refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_refresh_btn, refreshPi)

            val pinned = DailyOfflineRepository.getMyStations(context).firstOrNull()
            if (pinned == null) {
                views.setTextViewText(R.id.widget_station_name, "マイ駅未登録")
                views.setTextViewText(R.id.widget_dep_1, "アプリ内の「マイ駅」から駅を登録してください")
                views.setTextViewText(R.id.widget_dep_2, "次発電車と終電までの時間を表示します")
                views.setTextViewText(R.id.widget_last_train, "")
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }

            val now = LocalDateTime.now()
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
                views.setTextViewText(R.id.widget_last_train, "アプリを一度起動してください")
                appWidgetManager.updateAppWidget(appWidgetId, views)
                return
            }

            val upcoming = try {
                db.departures(
                    stationId = pinned.id,
                    now = now,
                    limit = 2,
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
            } else {
                views.setTextViewText(R.id.widget_dep_1, formatWidgetDepartureRow(upcoming[0], now))
                views.setTextViewText(
                    R.id.widget_dep_2,
                    upcoming.getOrNull(1)?.let { formatWidgetDepartureRow(it, now) } ?: ""
                )
            }

            val lastTrain = DailyOfflineRepository.computeLastTrainCountdown(fullDay, now)
            views.setTextViewText(R.id.widget_last_train, lastTrain.statusText)
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun formatWidgetDepartureRow(dep: Departure, now: LocalDateTime): String {
            val hhmm = "%02d:%02d".format(dep.time.hour, dep.time.minute)
            val rawMin = Duration.between(now, dep.time).toMinutes()
            // アプリ内の時刻表と揃えた1分繰り上げ表示
            val advMin = (rawMin - 1L).coerceAtLeast(0L)
            val remain = if (advMin <= 0L) "今すぐ" else "${advMin}分後"
            val rawDest = dep.headsign.ifBlank { dep.lineName }.trim()
            val destWithSuffix = if (rawDest.endsWith("行") || rawDest.endsWith("行き")) rawDest else "${rawDest}行"
            return "$hhmm ($remain)  ${dep.lineName} $destWithSuffix"
        }
    }
}
