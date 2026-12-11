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
import java.time.LocalDateTime
import java.util.concurrent.Executors

/**
 * Androidホーム画面ウィジェット（2つ目）：「運行情報・クイック出発」
 * - JR東日本（公式＋どこトレ）・JR東海（在来線＋東海道新幹線）・首都圏私鉄・バスの遅延／運転見合わせを一覧表示
 * - 「運行一覧」「自宅へ」「職場へ」「検索」をホーム画面から1タップで起動
 */
class ServiceStatusWidgetProvider : AppWidgetProvider() {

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
        if (intent.action == ACTION_REFRESH_STATUS_WIDGET) {
            val mgr = AppWidgetManager.getInstance(context)
            val explicitId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val ids = if (explicitId != AppWidgetManager.INVALID_APPWIDGET_ID) {
                intArrayOf(explicitId)
            } else {
                mgr.getAppWidgetIds(ComponentName(context, ServiceStatusWidgetProvider::class.java))
            }
            val fetchLive = intent.getBooleanExtra(EXTRA_FETCH_LIVE, false)
            dispatchAsyncUpdate(context, mgr, ids, fetchLive = fetchLive)
        }
    }

    private fun dispatchAsyncUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        fetchLive: Boolean
    ) {
        if (appWidgetIds.isEmpty()) return
        val pending = runCatching { goAsync() }.getOrNull()
        val appCtx = context.applicationContext
        val idsCopy = appWidgetIds.copyOf()
        executor.execute {
            try {
                if (fetchLive) {
                    QuickStatusNotificationManager.refreshLiveFeedsLight(appCtx, forceRefresh = true)
                }
                for (widgetId in idsCopy) {
                    runCatching { updateWidget(appCtx, appWidgetManager, widgetId) }
                }
                if (fetchLive) {
                    TransitStatusWidgetProvider.requestUpdate(appCtx)
                }
            } finally {
                runCatching { pending?.finish() }
            }
        }
    }

    companion object {
        const val ACTION_REFRESH_STATUS_WIDGET = "com.example.offlinetransitmap.ACTION_REFRESH_SERVICE_STATUS_WIDGET"
        private const val EXTRA_FETCH_LIVE = "extra_fetch_live"
        private val executor = Executors.newSingleThreadExecutor()

        fun requestUpdate(context: Context, fetchLive: Boolean = false) {
            val intent = Intent(context, ServiceStatusWidgetProvider::class.java).apply {
                action = ACTION_REFRESH_STATUS_WIDGET
                putExtra(EXTRA_FETCH_LIVE, fetchLive)
            }
            context.sendBroadcast(intent)
        }

        private fun updateWidget(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetId: Int
        ) {
            val views = RemoteViews(context.packageName, R.layout.widget_service_status)
            val now = LocalDateTime.now()
            val timeLabel = "%02d:%02d更新".format(now.hour, now.minute)

            val snapshot = QuickStatusNotificationManager.collectCurrentServiceSnapshot(context, now)
            val brief = summarizeServiceStatusForWidgetAndNotif(snapshot, maxIssues = 3)

            views.setTextViewText(R.id.status_widget_eyebrow, "運行情報 · $timeLabel")
            views.setTextViewText(
                R.id.status_widget_headline,
                when {
                    brief.suspendedCount > 0 -> "運転見合わせ ${brief.suspendedCount}路線"
                    brief.delayedCount > 0 -> "遅延 ${brief.delayedCount}路線"
                    brief.hasLiveFeed -> "おおむね平常運転"
                    else -> "オフライン（更新で取得）"
                }
            )
            views.setTextColor(
                R.id.status_widget_headline,
                when {
                    brief.suspendedCount > 0 -> Color.parseColor("#FCA5A5")
                    brief.delayedCount > 0 -> Color.parseColor("#FCD34D")
                    brief.hasLiveFeed -> Color.parseColor("#86EFAC")
                    else -> Color.parseColor("#CBD5E1")
                }
            )

            if (brief.topIssues.isNotEmpty()) {
                val i0 = brief.topIssues[0]
                views.setTextViewText(R.id.status_widget_line_1, formatIssueRow(i0))
                val i1 = brief.topIssues.getOrNull(1)
                views.setTextViewText(R.id.status_widget_line_2, i1?.let { formatIssueRow(it) } ?: "タップして詳細・迂回ルートを確認")
                val i2 = brief.topIssues.getOrNull(2)
                if (i2 != null) {
                    views.setViewVisibility(R.id.status_widget_line_3, View.VISIBLE)
                    views.setTextViewText(R.id.status_widget_line_3, formatIssueRow(i2))
                } else {
                    views.setViewVisibility(R.id.status_widget_line_3, View.GONE)
                }
            } else {
                val homePin = DailyOfflineRepository.getHome(context)
                val workPin = DailyOfflineRepository.getWork(context)
                views.setTextViewText(
                    R.id.status_widget_line_1,
                    if (brief.hasLiveFeed) "JR東日本・JR東海・私鉄 遅延なし" else "通信時にJR東日本・JR東海・私鉄を取得"
                )
                views.setTextViewText(
                    R.id.status_widget_line_2,
                    buildString {
                        append("自宅: ").append(homePin?.name ?: "未登録")
                        append(" / 職場: ").append(workPin?.name ?: "未登録")
                    }
                )
                views.setViewVisibility(R.id.status_widget_line_3, View.GONE)
            }

            // クリックアクション設定
            val boardPi = AppShortcutIntent.buildPendingIntent(
                context,
                3000 + appWidgetId * 8 + 1,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
            )
            val homePi = AppShortcutIntent.buildPendingIntent(
                context,
                3000 + appWidgetId * 8 + 2,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_GO_HOME)
            )
            val workPi = AppShortcutIntent.buildPendingIntent(
                context,
                3000 + appWidgetId * 8 + 3,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_GO_WORK)
            )
            val searchPi = AppShortcutIntent.buildPendingIntent(
                context,
                3000 + appWidgetId * 8 + 4,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SEARCH)
            )
            val refreshPi = PendingIntent.getBroadcast(
                context,
                3000 + appWidgetId * 8 + 5,
                Intent(context, ServiceStatusWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH_STATUS_WIDGET
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                    putExtra(EXTRA_FETCH_LIVE, true)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            views.setOnClickPendingIntent(R.id.status_widget_root, boardPi)
            views.setOnClickPendingIntent(R.id.status_widget_btn_board, boardPi)
            views.setOnClickPendingIntent(R.id.status_widget_btn_home, homePi)
            views.setOnClickPendingIntent(R.id.status_widget_btn_work, workPi)
            views.setOnClickPendingIntent(R.id.status_widget_btn_search, searchPi)
            views.setOnClickPendingIntent(R.id.status_widget_refresh_btn, refreshPi)

            appWidgetManager.updateAppWidget(appWidgetId, views)
        }

        internal fun formatIssueRow(issue: ServiceIssueBrief): String {
            val detail = issue.detailText.replace('\n', ' ').trim().take(34)
            return "${issue.lineName} [${issue.statusLabel}] $detail"
        }
    }
}
