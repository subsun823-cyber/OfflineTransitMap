package com.example.offlinetransitmap

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * ウィジェット・通知からアプリ内の特定機能へ1タップで直行するためのディープリンク共通ヘルパー
 */
object AppShortcutIntent {
    const val EXTRA_APP_ACTION = "com.example.offlinetransitmap.EXTRA_APP_ACTION"
    const val ACTION_OPEN_STATION = "open_station"
    const val ACTION_GO_HOME = "go_home"
    const val ACTION_GO_WORK = "go_work"
    const val ACTION_OPEN_SERVICE_STATUS = "service_status"
    const val ACTION_OPEN_SEARCH = "search"

    const val EXTRA_STATION_ID = "com.example.offlinetransitmap.EXTRA_STATION_ID"
    const val EXTRA_STATION_NAME = "com.example.offlinetransitmap.EXTRA_STATION_NAME"
    const val EXTRA_STATION_LAT = "com.example.offlinetransitmap.EXTRA_STATION_LAT"
    const val EXTRA_STATION_LON = "com.example.offlinetransitmap.EXTRA_STATION_LON"
    const val EXTRA_STATION_KIND = "com.example.offlinetransitmap.EXTRA_STATION_KIND"

    fun buildOpenStationIntent(context: Context, station: PinnedMyStation): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.example.offlinetransitmap.SHORTCUT_STATION_${station.id}"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_APP_ACTION, ACTION_OPEN_STATION)
            putExtra(EXTRA_STATION_ID, station.id)
            putExtra(EXTRA_STATION_NAME, station.name)
            putExtra(EXTRA_STATION_LAT, station.lat)
            putExtra(EXTRA_STATION_LON, station.lon)
            putExtra(EXTRA_STATION_KIND, station.kind)
        }

    fun buildActionIntent(context: Context, shortcutAction: String): Intent =
        Intent(context, MainActivity::class.java).apply {
            action = "com.example.offlinetransitmap.SHORTCUT_$shortcutAction"
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_APP_ACTION, shortcutAction)
        }

    fun buildPendingIntent(context: Context, requestCode: Int, intent: Intent): PendingIntent =
        PendingIntent.getActivity(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
}

internal data class ServiceIssueBrief(
    val lineName: String,
    val operatorName: String,
    val statusKind: String,
    val statusLabel: String,
    val detailText: String,
    val hasConcreteReason: Boolean
)

internal data class ServiceStatusBrief(
    val hasLiveFeed: Boolean,
    val suspendedCount: Int,
    val delayedCount: Int,
    val topIssues: List<ServiceIssueBrief>,
    val compactSummary: String,
    val badgeText: String
) {
    val totalAffected: Int get() = suspendedCount + delayedCount
}

/**
 * 通知・ウィジェット向けの運行情報優先集約（運転見合わせ ＞ 明確な理由あり遅延 ＞ その他遅延）
 */
internal fun summarizeServiceStatusForWidgetAndNotif(
    snapshot: MetroServiceBoardSnapshot,
    maxIssues: Int = 3
): ServiceStatusBrief {
    val disrupted = snapshot.items.filter { it.statusKind == "suspend" || it.statusKind == "delay" }
    val suspendedCount = disrupted.count { it.statusKind == "suspend" }
    val delayedCount = disrupted.count { it.statusKind == "delay" }

    fun hasConcreteReason(detail: String): Boolean {
        val d = detail.trim()
        if (d.length < 6) return false
        val genericOnly = d.startsWith("一部列車に") && !d.contains("の影響") && !d.contains("のため") &&
            !d.contains("事故") && !d.contains("確認") && !d.contains("点検") && !d.contains("故障") &&
            !d.contains("急病人") && !d.contains("混雑") && !d.contains("強風") && !d.contains("大雨")
        return !genericOnly
    }

    val ranked = disrupted
        .distinctBy { it.lineName }
        .sortedWith(
            compareBy<MetroServiceLineItem>(
                { if (it.statusKind == "suspend") 0 else 1 },
                { if (hasConcreteReason(it.detailText)) 0 else 1 },
                { it.category.ordinal }
            )
        )
        .take(maxIssues)
        .map { item ->
            ServiceIssueBrief(
                lineName = item.lineName,
                operatorName = item.operatorName,
                statusKind = item.statusKind,
                statusLabel = item.statusLabel,
                detailText = item.detailText.ifBlank { item.statusLabel },
                hasConcreteReason = hasConcreteReason(item.detailText)
            )
        }

    val badgeText = when {
        suspendedCount > 0 -> "運転見合わせ ${suspendedCount}路線"
        delayedCount > 0 -> "遅延 ${delayedCount}路線"
        snapshot.hasLiveFeed -> "平常運転"
        else -> "オフライン"
    }

    val compactSummary = when {
        ranked.isNotEmpty() -> {
            val head = ranked.take(2).joinToString("・") { "${it.lineName}(${it.statusLabel})" }
            val extra = (disrupted.size - 2).coerceAtLeast(0)
            if (extra > 0) "運行情報：$head ほか${extra}路線" else "運行情報：$head"
        }
        snapshot.hasLiveFeed -> "運行情報：JR東日本・JR東海・私鉄 おおむね平常運転"
        else -> "運行情報：通信時に最新状況を取得します"
    }

    return ServiceStatusBrief(
        hasLiveFeed = snapshot.hasLiveFeed,
        suspendedCount = suspendedCount,
        delayedCount = delayedCount,
        topIssues = ranked,
        compactSummary = compactSummary,
        badgeText = badgeText
    )
}

/**
 * 通知バーの「クイック常駐通知（マイ駅次発・運行情報）」および「遅延・見合わせアラート通知」を管理するマネージャ
 */
object QuickStatusNotificationManager {
    const val CHANNEL_QUICK_STATUS = "quick_transit_status"
    const val CHANNEL_DELAY_ALERT = "service_delay_alert"
    const val NOTIF_ID_QUICK_STATUS = 2001
    const val NOTIF_ID_DELAY_ALERT = 2002

    const val ACTION_REFRESH_QUICK_NOTIF = "com.example.offlinetransitmap.ACTION_REFRESH_QUICK_NOTIF"
    const val ACTION_DISMISS_QUICK_NOTIF = "com.example.offlinetransitmap.ACTION_DISMISS_QUICK_NOTIF"

    private const val SAME_INCIDENT_COOLDOWN_MS = 6 * 60 * 60_000L   // 同一路線・同一内容の事象は6時間再通知しない
    private const val SAME_LINE_COOLDOWN_MS = 2 * 60 * 60_000L       // 同一路線・同種別（遅延継続など）は2時間再通知しない
    private const val GLOBAL_DELAY_COOLDOWN_MS = 45 * 60_000L        // 運転見合わせ以外の遅延通知は全体で最低45分あける
    private const val PREF_ALERT_HISTORY = "service_delay_alert_history_v2"
    private const val KEY_LAST_GLOBAL_DELAY_MS = "__last_global_delay_ms__"
    private const val KEY_LAST_ALERT_SIG = "__last_alert_sig__"
    private const val KEY_LAST_ALERT_SIG_MS = "__last_alert_sig_ms__"
    private val alertLock = Any()
    private val notifiedIssueTimestamps = ConcurrentHashMap<String, Long>()
    @Volatile
    private var lastGlobalDelayAlertMs: Long = 0L
    @Volatile
    private var lastQuickNotifContentSig: String = ""
    private val ioExecutor = Executors.newSingleThreadExecutor()

    fun hasNotificationPermission(context: Context): Boolean {
        return Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_QUICK_STATUS,
                "マイ駅・運行情報（常駐クイック確認）",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "登録したマイ駅の次発電車・終電と運行情報を通知バーからすぐ確認できます"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                CHANNEL_DELAY_ALERT,
                "運行情報の遅延・運転見合わせ通知",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "主要路線の運転見合わせや遅延を検知した際にお知らせします"
            }
        )
    }

    internal fun collectCurrentServiceSnapshot(context: Context, now: LocalDateTime = LocalDateTime.now()): MetroServiceBoardSnapshot {
        JrEastRealtimeManager.ensureInitialized(context)
        JrCentralRealtimeManager.ensureInitialized(context)
        OdptPrivateRailRealtimeManager.ensureInitialized(context)
        MultiBusRealtimeManager.ensureInitialized(context)
        return buildMetroServiceStatusBoard(
            jrStatuses = JrEastRealtimeManager.getServiceStatusSnapshot(now),
            privateStatuses = OdptPrivateRailRealtimeManager.getServiceStatusSnapshot(now),
            busActiveCount = NishiTokyoBusRealtimeManager.activeFeedEntityCount(),
            busDelayedCount = 0,
            now = now,
            busSummaries = MultiBusRealtimeManager.getOperatorStatusSummaries(),
            jrCentralStatuses = JrCentralRealtimeManager.getServiceStatusSnapshot(now)
        )
    }

    /**
     * ウィジェット／通知の「更新」タップ時に使う軽量ライブ運行情報取得（128kbpsでも高速）
     */
    fun refreshLiveFeedsLight(context: Context, forceRefresh: Boolean = false) {
        if (NetworkStatusHelper.isOffline(context)) return
        val stdKey = AppSettings.readStoredOdptApiKey(context)
        val chKey = AppSettings.readStoredOdptChallengeApiKey(context)
        runCatching {
            JrEastRealtimeManager.fetchLiveOdptFeeds(
                context = context,
                apiKey = chKey,
                standardApiKey = stdKey,
                forceRefresh = forceRefresh
            )
        }
        runCatching {
            JrCentralRealtimeManager.fetchLiveFeeds(
                context = context,
                forceRefresh = forceRefresh
            )
        }
        if (!stdKey.isNullOrBlank() || !chKey.isNullOrBlank()) {
            runCatching {
                OdptPrivateRailRealtimeManager.fetchLiveOdptFeeds(
                    context = context,
                    challengeApiKey = chKey,
                    standardApiKey = stdKey,
                    forceRefresh = forceRefresh,
                    includeTrainPositions = false
                )
            }
        }
    }

    fun syncQuickStatusNotificationAsync(context: Context, enabled: Boolean) {
        val appCtx = context.applicationContext
        if (!enabled) {
            dismissQuickStatusNotification(appCtx)
            return
        }
        ioExecutor.execute {
            runCatching { showOrUpdateQuickStatusNotification(appCtx, forceNotify = true) }
        }
    }

    fun showOrUpdateQuickStatusNotification(context: Context, forceNotify: Boolean = false) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)
        val now = LocalDateTime.now()
        val nowLabel = "%02d:%02d更新".format(now.hour, now.minute)
        val pinned = DailyOfflineRepository.getMyStations(context).firstOrNull()
        val snapshot = collectCurrentServiceSnapshot(context, now)
        val brief = summarizeServiceStatusForWidgetAndNotif(snapshot, maxIssues = 2)

        val upcoming = if (pinned != null) {
            val db = TimetableDb.open(context)
            if (db != null) {
                runCatching {
                    db.departures(
                        stationId = pinned.id,
                        now = now,
                        limit = 2,
                        stationName = pinned.name,
                        kind = pinned.kind
                    )
                }.getOrDefault(emptyList())
            } else emptyList()
        } else emptyList()

        val lastTrainText = if (pinned != null) {
            val db = TimetableDb.open(context)
            if (db != null) {
                val transitDate = if (now.hour < 4) now.toLocalDate().minusDays(1) else now.toLocalDate()
                val fullDay = runCatching {
                    db.fullDayDepartures(pinned.id, transitDate, pinned.name, pinned.kind)
                }.getOrDefault(emptyList())
                DailyOfflineRepository.computeLastTrainCountdown(fullDay, now).statusText
            } else ""
        } else ""

        val stationLabel = pinned?.let { st ->
            if (st.kind == "bus" || st.name.endsWith("駅") || st.name.endsWith("停留所")) st.name else "${st.name}駅"
        }

        val title = when {
            stationLabel != null && upcoming.isNotEmpty() ->
                "$stationLabel 次発 ${formatQuickDepartureLine(upcoming[0], now)}"
            stationLabel != null ->
                "$stationLabel（本日の発車便なし）"
            else ->
                "オフライン乗換 · ${brief.badgeText}"
        }

        val summaryText = when {
            stationLabel != null && upcoming.size >= 2 ->
                "その次 ${formatQuickDepartureLine(upcoming[1], now)}"
            else ->
                brief.compactSummary
        }

        val bigLines = buildList {
            if (stationLabel != null) {
                if (upcoming.isEmpty()) {
                    add("$stationLabel：本日の発車便はありません")
                } else {
                    upcoming.forEachIndexed { idx, dep ->
                        val prefix = if (idx == 0) "先発" else "次発"
                        add("$prefix ${formatQuickDepartureLine(dep, now)}")
                    }
                }
                if (lastTrainText.isNotBlank()) add("終電：$lastTrainText")
            } else {
                add("「マイ駅」を登録すると次発電車と終電をここに表示します")
            }
            add(brief.compactSummary)
            if (brief.topIssues.isNotEmpty()) {
                brief.topIssues.firstOrNull()?.let { issue ->
                    val trimmed = issue.detailText.take(64)
                    add("・${issue.lineName}：${trimmed}")
                }
            }
        }.joinToString("\n")

        val tapIntent = if (pinned != null) {
            AppShortcutIntent.buildOpenStationIntent(context, pinned)
        } else {
            AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
        }
        val tapPi = AppShortcutIntent.buildPendingIntent(context, 2100, tapIntent)

        val refreshPi = PendingIntent.getBroadcast(
            context,
            2101,
            Intent(context, QuickStatusActionReceiver::class.java).setAction(ACTION_REFRESH_QUICK_NOTIF),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val homePi = AppShortcutIntent.buildPendingIntent(
            context,
            2102,
            AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_GO_HOME)
        )
        val statusPi = AppShortcutIntent.buildPendingIntent(
            context,
            2103,
            AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
        )

        val contentSig = "$title|$summaryText|$bigLines|${brief.badgeText}"
        if (!forceNotify && contentSig == lastQuickNotifContentSig) {
            return
        }
        lastQuickNotifContentSig = contentSig

        val notif = NotificationCompat.Builder(context, CHANNEL_QUICK_STATUS)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(summaryText)
            .setSubText("${brief.badgeText} · $nowLabel")
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigLines))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(tapPi)
            .addAction(0, "更新", refreshPi)
            .addAction(0, "自宅へ", homePi)
            .addAction(0, "運行情報", statusPi)
            .build()

        runCatching {
            context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID_QUICK_STATUS, notif)
        }
    }

    fun dismissQuickStatusNotification(context: Context) {
        lastQuickNotifContentSig = ""
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ID_QUICK_STATUS)
        }
    }

    /**
     * 新たな運転見合わせ・明確な遅延を検知した際、同一事象・同一内容の再通知を徹底抑止しつつ1件にまとめて通知する
     */
    internal fun checkAndNotifyServiceDelays(
        context: Context,
        snapshot: MetroServiceBoardSnapshot,
        enabled: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (!enabled || !hasNotificationPermission(context)) return
        synchronized(alertLock) {
            val brief = summarizeServiceStatusForWidgetAndNotif(snapshot, maxIssues = 4)
            val alertCandidates = selectNewDelayAlertsPersisted(context, brief.topIssues, nowMs)
            if (alertCandidates.isEmpty()) return

            ensureChannels(context)
            val first = alertCandidates.first()
            val hasSuspendCandidate = alertCandidates.any { it.statusKind == "suspend" }
            val title = if (alertCandidates.size == 1) {
                "${first.lineName}：${first.statusLabel}"
            } else {
                "${first.lineName}ほか${alertCandidates.size}路線で${if (hasSuspendCandidate) "運転見合わせ・遅延" else "遅延"}"
            }
            val body = alertCandidates.joinToString("\n") { issue ->
                "${issue.lineName}（${issue.statusLabel}）：${issue.detailText.take(68)}"
            }

            // 直近と完全に同一の通知文面（数字・時刻揺れ除く）は絶対に再投稿しない
            val payloadSig = normalizeAlertTextForFingerprint("$title|$body")
            val sp = context.getSharedPreferences(PREF_ALERT_HISTORY, Context.MODE_PRIVATE)
            val prevSig = sp.getString(KEY_LAST_ALERT_SIG, null)
            val prevSigMs = sp.getLong(KEY_LAST_ALERT_SIG_MS, 0L)
            if (prevSig == payloadSig && (nowMs - prevSigMs) < SAME_INCIDENT_COOLDOWN_MS) {
                return
            }
            sp.edit()
                .putString(KEY_LAST_ALERT_SIG, payloadSig)
                .putLong(KEY_LAST_ALERT_SIG_MS, nowMs)
                .apply()

            val statusPi = AppShortcutIntent.buildPendingIntent(
                context,
                2201,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS)
            )
            val homePi = AppShortcutIntent.buildPendingIntent(
                context,
                2202,
                AppShortcutIntent.buildActionIntent(context, AppShortcutIntent.ACTION_GO_HOME)
            )

            val notif = NotificationCompat.Builder(context, CHANNEL_DELAY_ALERT)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(first.detailText.take(68))
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .setContentIntent(statusPi)
                .addAction(0, "運行情報を見る", statusPi)
                .addAction(0, "自宅へ迂回検索", homePi)
                .build()

            runCatching {
                context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID_DELAY_ALERT, notif)
            }
        }
    }

    internal fun normalizeLineKeyForAlert(lineName: String): String =
        lineName
            .replace(" ", "")
            .replace("　", "")
            .replace(Regex("（[^）]*）|\\([^)]*\\)"), "")
            .removeSuffix("電車")
            .trim()

    /**
     * 時刻表記や遅れ分数の微小変化（「19時15分」「約5分」→「約6分」等）を取り除き、
     * 同じ事故・トラブルの継続を同一フィンガープリントへ正規化する。
     */
    internal fun normalizeAlertTextForFingerprint(text: String): String =
        text
            .replace(" ", "")
            .replace("　", "")
            .replace("\n", "")
            .replace(Regex("[0-9０-９]{1,2}時[0-9０-９]{1,2}分(?:ごろ|頃|現在)?"), "")
            .replace(Regex("[0-9０-９]{1,2}:[0-9０-９]{2}"), "")
            .replace(Regex("約?[0-9０-９]+分"), "")
            .replace(Regex("[0-9０-９]+本"), "")
            .replace(Regex("[、。・.,!！?？「」『』（）()\\[\\]]"), "")
            .take(48)

    internal fun buildIncidentKey(issue: ServiceIssueBrief): String {
        val lineKey = normalizeLineKeyForAlert(issue.lineName)
        val fp = normalizeAlertTextForFingerprint(issue.detailText)
        return "inc|$lineKey|${issue.statusKind}|$fp"
    }

    internal fun buildLineStatusKey(issue: ServiceIssueBrief): String {
        val lineKey = normalizeLineKeyForAlert(issue.lineName)
        return "line|$lineKey|${issue.statusKind}"
    }

    private fun isAlertWorthyIssue(issue: ServiceIssueBrief): Boolean {
        if (issue.statusKind != "suspend" && !issue.hasConcreteReason) return false
        // すでに運転再開済みの残遅延は新規アラート通知として繰り返さない
        if (issue.statusKind != "suspend" &&
            ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(issue.detailText)
        ) {
            return false
        }
        return true
    }

    /**
     * プロセス終了・再起動後（JobService 実行時）でも同一事象を6時間・同一路線同種別を2時間・
     * 遅延全体の連続通知を45分間しっかり抑止するよう SharedPreferences へ永続化して判定する。
     */
    private fun selectNewDelayAlertsPersisted(
        context: Context,
        issues: List<ServiceIssueBrief>,
        nowMs: Long
    ): List<ServiceIssueBrief> {
        val sp = context.getSharedPreferences(PREF_ALERT_HISTORY, Context.MODE_PRIVATE)
        val lastGlobalMs = maxOf(lastGlobalDelayAlertMs, sp.getLong(KEY_LAST_GLOBAL_DELAY_MS, 0L))
        val newlyDetected = ArrayList<ServiceIssueBrief>()
        var hasNewSuspend = false

        for (issue in issues) {
            if (!isAlertWorthyIssue(issue)) continue
            val incKey = buildIncidentKey(issue)
            val lineKey = buildLineStatusKey(issue)
            val lastIncMs = maxOf(notifiedIssueTimestamps[incKey] ?: 0L, sp.getLong(incKey, 0L))
            val lastLineMs = maxOf(notifiedIssueTimestamps[lineKey] ?: 0L, sp.getLong(lineKey, 0L))
            if (lastIncMs > 0L && (nowMs - lastIncMs) < SAME_INCIDENT_COOLDOWN_MS) continue
            if (lastLineMs > 0L && (nowMs - lastLineMs) < SAME_LINE_COOLDOWN_MS) continue
            if (issue.statusKind == "suspend") hasNewSuspend = true
            newlyDetected.add(issue)
        }

        if (newlyDetected.isEmpty()) return emptyList()
        // 新規の運転見合わせがない場合、遅延全体の通知は最低45分間隔をあける
        if (!hasNewSuspend && lastGlobalMs > 0L && (nowMs - lastGlobalMs) < GLOBAL_DELAY_COOLDOWN_MS) {
            return emptyList()
        }

        val editor = sp.edit()
        for (issue in newlyDetected) {
            val incKey = buildIncidentKey(issue)
            val lineKey = buildLineStatusKey(issue)
            notifiedIssueTimestamps[incKey] = nowMs
            notifiedIssueTimestamps[lineKey] = nowMs
            editor.putLong(incKey, nowMs)
            editor.putLong(lineKey, nowMs)
        }
        lastGlobalDelayAlertMs = nowMs
        editor.putLong(KEY_LAST_GLOBAL_DELAY_MS, nowMs)
        // 24時間以上前の古い履歴キーを掃除して肥大化を防止
        for ((k, v) in sp.all) {
            if (k == KEY_LAST_GLOBAL_DELAY_MS || k == KEY_LAST_ALERT_SIG || k == KEY_LAST_ALERT_SIG_MS) continue
            val ts = (v as? Long) ?: continue
            if (nowMs - ts > 24 * 60 * 60_000L) editor.remove(k)
        }
        editor.apply()
        return newlyDetected
    }

    internal fun selectNewDelayAlerts(
        issues: List<ServiceIssueBrief>,
        nowMs: Long
    ): List<ServiceIssueBrief> {
        val newlyDetected = ArrayList<ServiceIssueBrief>()
        var hasNewSuspend = false
        for (issue in issues) {
            if (!isAlertWorthyIssue(issue)) continue
            val incKey = buildIncidentKey(issue)
            val lineKey = buildLineStatusKey(issue)
            val lastIncMs = notifiedIssueTimestamps[incKey] ?: 0L
            val lastLineMs = notifiedIssueTimestamps[lineKey] ?: 0L
            if (lastIncMs > 0L && (nowMs - lastIncMs) < SAME_INCIDENT_COOLDOWN_MS) continue
            if (lastLineMs > 0L && (nowMs - lastLineMs) < SAME_LINE_COOLDOWN_MS) continue
            if (issue.statusKind == "suspend") hasNewSuspend = true
            newlyDetected.add(issue)
        }
        if (newlyDetected.isEmpty()) return emptyList()
        if (!hasNewSuspend && lastGlobalDelayAlertMs > 0L && (nowMs - lastGlobalDelayAlertMs) < GLOBAL_DELAY_COOLDOWN_MS) {
            return emptyList()
        }
        for (issue in newlyDetected) {
            notifiedIssueTimestamps[buildIncidentKey(issue)] = nowMs
            notifiedIssueTimestamps[buildLineStatusKey(issue)] = nowMs
        }
        lastGlobalDelayAlertMs = nowMs
        return newlyDetected
    }

    internal fun resetAlertCooldownsForTest() {
        notifiedIssueTimestamps.clear()
        lastGlobalDelayAlertMs = 0L
        lastQuickNotifContentSig = ""
    }

    internal fun formatQuickDepartureLine(dep: Departure, now: LocalDateTime): String {
        val hhmm = "%02d:%02d".format(dep.time.hour, dep.time.minute)
        val rawMin = Duration.between(now, dep.time).toMinutes()
        val advMin = (rawMin - 1L).coerceAtLeast(0L)
        val remain = if (advMin <= 0L) "今すぐ" else "${advMin}分後"
        val delayPart = if (dep.isRealtime && dep.delayMinutes >= 1) " +${dep.delayMinutes}分" else ""
        val platPart = if (dep.platform.isNotBlank()) " ${dep.platform}" else ""
        val rawDest = dep.headsign.ifBlank { dep.lineName }.trim()
        val dest = if (rawDest.endsWith("行") || rawDest.endsWith("行き") || rawDest.contains("方面")) rawDest else "${rawDest}行"
        return "$hhmm($remain$delayPart) ${dep.lineName} $dest$platPart"
    }
}

class QuickStatusActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appCtx = context.applicationContext
        val pending = runCatching { goAsync() }.getOrNull()
        actionExecutor.execute {
            try {
                when (action) {
                    QuickStatusNotificationManager.ACTION_REFRESH_QUICK_NOTIF -> {
                        QuickStatusNotificationManager.refreshLiveFeedsLight(appCtx, forceRefresh = true)
                        QuickStatusNotificationManager.showOrUpdateQuickStatusNotification(appCtx, forceNotify = true)
                        TransitStatusWidgetProvider.requestUpdate(appCtx)
                        ServiceStatusWidgetProvider.requestUpdate(appCtx)
                    }
                    QuickStatusNotificationManager.ACTION_DISMISS_QUICK_NOTIF -> {
                        val sp = appCtx.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                        sp.edit().putBoolean("quick_status_notif_enabled", false).apply()
                        QuickStatusNotificationManager.dismissQuickStatusNotification(appCtx)
                        TransitBackgroundScheduler.syncFromStoredSettings(appCtx)
                    }
                }
            } finally {
                runCatching { pending?.finish() }
            }
        }
    }

    companion object {
        private val actionExecutor = Executors.newSingleThreadExecutor()
    }
}

internal data class BackgroundJobSpec(
    val intervalMs: Long,
    val flexMs: Long,
    val requireNetwork: Boolean
)

/**
 * アプリ終了中でも遅延・見合わせ検知通知および常駐クイック通知／ウィジェット定期更新を実行する
 * Android標準 JobScheduler 管理オブジェクト。
 */
object TransitBackgroundScheduler {
    const val JOB_ID = 4101
    private const val EXTRA_SPEC_SIG = "spec_sig"
    private const val NORMAL_INTERVAL_MS = 15 * 60_000L
    private const val NORMAL_FLEX_MS = 5 * 60_000L
    private const val SAVER_INTERVAL_MS = 30 * 60_000L
    private const val SAVER_FLEX_MS = 10 * 60_000L

    internal fun resolveBackgroundJobSpec(
        quickStatusEnabled: Boolean,
        delayAlertEnabled: Boolean,
        batterySaverMode: Boolean
    ): BackgroundJobSpec? {
        if (!quickStatusEnabled && !delayAlertEnabled) return null
        val intervalMs = if (batterySaverMode) SAVER_INTERVAL_MS else NORMAL_INTERVAL_MS
        val flexMs = if (batterySaverMode) SAVER_FLEX_MS else NORMAL_FLEX_MS
        // 常駐クイック通知がONならオフラインでも次発時刻を更新するため NETWORK_TYPE_NONE、
        // 遅延通知のみONならオンライン時だけOSに起こしてもらう（省電力）
        val requireNetwork = !quickStatusEnabled
        return BackgroundJobSpec(
            intervalMs = intervalMs,
            flexMs = flexMs,
            requireNetwork = requireNetwork
        )
    }

    /** 深夜帯（01:00〜04:29）は通常ダイヤ運行外のためバックグラウンド通信をスキップして電池を温存 */
    internal fun isQuietOvernightWindow(hour: Int, minute: Int): Boolean {
        val totalMin = hour * 60 + minute
        return totalMin in (1 * 60)..(4 * 60 + 29)
    }

    fun syncFromStoredSettings(context: Context) {
        val sp = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        val quickOn = sp.getBoolean("quick_status_notif_enabled", false)
        val delayOn = sp.getBoolean("delay_alert_notif_enabled", true)
        val saverOn = sp.getBoolean("battery_saver_mode", false)
        syncSchedule(context, quickOn, delayOn, saverOn)
    }

    fun syncSchedule(
        context: Context,
        quickStatusEnabled: Boolean,
        delayAlertEnabled: Boolean,
        batterySaverMode: Boolean
    ) {
        val appCtx = context.applicationContext
        val scheduler = appCtx.getSystemService(JobScheduler::class.java) ?: return
        val spec = resolveBackgroundJobSpec(quickStatusEnabled, delayAlertEnabled, batterySaverMode)
        if (spec == null) {
            runCatching { scheduler.cancel(JOB_ID) }
            return
        }

        val sig = "${spec.intervalMs}|${spec.requireNetwork}"
        val existing = runCatching { scheduler.getPendingJob(JOB_ID) }.getOrNull()
        if (existing != null && existing.extras.getString(EXTRA_SPEC_SIG) == sig) {
            return
        }

        val extras = PersistableBundle().apply { putString(EXTRA_SPEC_SIG, sig) }
        val networkType = if (spec.requireNetwork) JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE
        val info = JobInfo.Builder(JOB_ID, ComponentName(appCtx, TransitBackgroundCheckJobService::class.java))
            .setPeriodic(spec.intervalMs, spec.flexMs)
            .setRequiredNetworkType(networkType)
            .setPersisted(true)
            .setExtras(extras)
            .build()
        runCatching { scheduler.schedule(info) }
    }
}

/**
 * アプリを閉じていても OS から約15分ごと（省電力モード時は約30分ごと）に起動され、
 * 軽量運行情報の取得・遅延／見合わせ検知通知・常駐クイック通知＆ウィジェット同期を行う JobService。
 */
class TransitBackgroundCheckJobService : JobService() {

    @Volatile
    private var cancelled = false

    override fun onStartJob(params: JobParameters): Boolean {
        cancelled = false
        val appCtx = applicationContext
        jobExecutor.execute {
            try {
                val sp = appCtx.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
                val quickOn = sp.getBoolean("quick_status_notif_enabled", false)
                val delayOn = sp.getBoolean("delay_alert_notif_enabled", true)
                if (!quickOn && !delayOn) {
                    TransitBackgroundScheduler.syncSchedule(appCtx, false, false, false)
                    return@execute
                }

                val now = LocalDateTime.now()
                val quietNight = TransitBackgroundScheduler.isQuietOvernightWindow(now.hour, now.minute)

                if (!quietNight && !cancelled && !NetworkStatusHelper.isOffline(appCtx)) {
                    QuickStatusNotificationManager.refreshLiveFeedsLight(appCtx, forceRefresh = false)
                }
                if (cancelled) return@execute

                if (delayOn && !quietNight) {
                    val snap = QuickStatusNotificationManager.collectCurrentServiceSnapshot(appCtx, now)
                    QuickStatusNotificationManager.checkAndNotifyServiceDelays(
                        context = appCtx,
                        snapshot = snap,
                        enabled = true
                    )
                }

                if (quickOn) {
                    QuickStatusNotificationManager.showOrUpdateQuickStatusNotification(appCtx)
                }

                if (!quietNight || quickOn) {
                    TransitStatusWidgetProvider.requestUpdate(appCtx, fetchLive = false)
                    ServiceStatusWidgetProvider.requestUpdate(appCtx, fetchLive = false)
                }
            } catch (_: Throwable) {
                // バックグラウンド実行時の予期せぬ例外でOSリトライループにならないよう安全に吸収
            } finally {
                runCatching { jobFinished(params, false) }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        cancelled = true
        return true
    }

    companion object {
        private val jobExecutor = Executors.newSingleThreadExecutor()
    }
}

/**
 * 端末再起動・アプリアップデート後にバックグラウンド定期チェックおよび常駐通知を自動復元するレシーバ
 */
class TransitBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val appCtx = context.applicationContext
        TransitBackgroundScheduler.syncFromStoredSettings(appCtx)
        val sp = appCtx.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
        if (sp.getBoolean("quick_status_notif_enabled", false)) {
            QuickStatusNotificationManager.syncQuickStatusNotificationAsync(appCtx, true)
        }
    }
}
