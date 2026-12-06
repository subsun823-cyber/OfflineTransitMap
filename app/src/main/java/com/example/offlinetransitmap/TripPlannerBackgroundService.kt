package com.example.offlinetransitmap

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import javax.net.ssl.SSLException

// ============================================================================
// 1. Pure-Kotlin バックグラウンド耐性ヘルパー（単体テスト可能）
// ============================================================================

/**
 * Gemini API 通信中にバックグラウンド移行・電波切替・一時的ソケット切断などで発生する
 * リトライ可能なネットワーク例外かを判定する。
 */
internal fun isRetryableGeminiException(t: Throwable): Boolean {
    if (t is CancellationException) return false
    return when (t) {
        is SocketTimeoutException,
        is SocketException,
        is EOFException,
        is ConnectException,
        is UnknownHostException,
        is SSLException -> true
        else -> {
            val cause = t.cause
            cause != null && cause !== t && isRetryableGeminiException(cause)
        }
    }
}

/**
 * Gemini 一時ネットワーク障害時のリトライ待機時間(ms)を算出する。
 */
internal fun computeGeminiRetryDelayMs(retryIndex: Int): Long = when (retryIndex.coerceAtLeast(0)) {
    0 -> 1_400L
    1 -> 2_800L
    else -> 4_000L
}

/**
 * MapLibre MapView のライフサイクル呼び出し（onCreate/onStart/onResume/onPause/onStop/onDestroy）を
 * 常に整合した順序・重複なしで管理するための状態機械。
 * バックグラウンド復帰時の再描画トリガー判定も一元化する。
 */
internal class MapViewLifecycleState {
    var isCreated: Boolean = false
        private set
    var isStarted: Boolean = false
        private set
    var isResumed: Boolean = false
        private set
    var isDestroyed: Boolean = false
        private set
    var wasEverStopped: Boolean = false
        private set

    fun handleCreate(onCreate: () -> Unit) {
        if (isDestroyed || isCreated) return
        isCreated = true
        onCreate()
    }

    fun handleStart(onCreate: () -> Unit, onStart: () -> Unit) {
        if (isDestroyed) return
        if (!isCreated) {
            isCreated = true
            onCreate()
        }
        if (!isStarted) {
            isStarted = true
            onStart()
        }
    }

    /**
     * @return バックグラウンド停止（ON_STOP）を経由した復帰であれば true
     */
    fun handleResume(onCreate: () -> Unit, onStart: () -> Unit, onResume: () -> Unit): Boolean {
        if (isDestroyed) return false
        val returningFromStop = wasEverStopped
        if (!isCreated) {
            isCreated = true
            onCreate()
        }
        if (!isStarted) {
            isStarted = true
            onStart()
        }
        if (!isResumed) {
            isResumed = true
            onResume()
        }
        return returningFromStop
    }

    fun handlePause(onPause: () -> Unit) {
        if (isDestroyed || !isResumed) return
        isResumed = false
        onPause()
    }

    fun handleStop(onPause: () -> Unit, onStop: () -> Unit) {
        if (isDestroyed) return
        if (isResumed) {
            isResumed = false
            onPause()
        }
        if (isStarted) {
            isStarted = false
            wasEverStopped = true
            onStop()
        }
    }

    fun handleDestroy(onPause: () -> Unit, onStop: () -> Unit, onDestroy: () -> Unit) {
        if (isDestroyed) return
        if (isResumed) {
            isResumed = false
            onPause()
        }
        if (isStarted) {
            isStarted = false
            wasEverStopped = true
            onStop()
        }
        isDestroyed = true
        onDestroy()
    }
}

// ============================================================================
// 2. お出かけプラン作成用 フォアグラウンドサービス（shortService）
//    アプリを閉じても Android のプロセス凍結・TCPソケット切断を防ぐ
// ============================================================================

class TripPlannerBackgroundService : Service() {

    companion object {
        private const val TAG = "TripPlannerBgSvc"
        private const val CHANNEL_PROGRESS = "trip_planner_progress"
        private const val CHANNEL_DONE = "trip_planner_done"
        private const val NOTIF_PROGRESS_ID = 2001
        private const val NOTIF_DONE_ID = 2002

        const val EXTRA_OPEN_TRIP_PLANNER = "com.example.offlinetransitmap.EXTRA_OPEN_TRIP_PLANNER"
        private const val ACTION_START = "com.example.offlinetransitmap.TRIP_BG_START"
        private const val ACTION_UPDATE = "com.example.offlinetransitmap.TRIP_BG_UPDATE"
        private const val ACTION_CANCEL = "com.example.offlinetransitmap.TRIP_BG_CANCEL"
        private const val EXTRA_STATUS_TEXT = "status_text"
        private const val EXTRA_PROMPT_PREVIEW = "prompt_preview"

        fun start(context: Context, promptPreview: String) {
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, TripPlannerBackgroundService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_PROMPT_PREVIEW, promptPreview.take(48))
                putExtra(EXTRA_STATUS_TEXT, "Gemini と時刻表から行程を作成しています…")
            }
            try {
                ContextCompat.startForegroundService(appCtx, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Foreground service start skipped/restricted: ${e.message}")
            }
        }

        fun updateProgress(context: Context, statusText: String) {
            val appCtx = context.applicationContext
            runCatching {
                ensureChannels(appCtx)
                val nm = appCtx.getSystemService(NotificationManager::class.java) ?: return
                val notif = buildProgressNotification(
                    context = appCtx,
                    title = "お出かけプランを作成中…",
                    text = statusText
                )
                nm.notify(NOTIF_PROGRESS_ID, notif)
            }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, TripPlannerBackgroundService::class.java))
            }
            runCatching {
                appCtx.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_PROGRESS_ID)
            }
        }

        fun notifyCompleted(context: Context, planTitle: String, summary: String) {
            val appCtx = context.applicationContext
            runCatching {
                ensureChannels(appCtx)
                val openIntent = Intent(appCtx, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra(EXTRA_OPEN_TRIP_PLANNER, true)
                }
                val pi = PendingIntent.getActivity(
                    appCtx,
                    NOTIF_DONE_ID,
                    openIntent,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val notif = NotificationCompat.Builder(appCtx, CHANNEL_DONE)
                    .setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle("お出かけプランが完成しました")
                    .setContentText(planTitle)
                    .setStyle(NotificationCompat.BigTextStyle().bigText("$planTitle\n$summary"))
                    .setAutoCancel(true)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                    .setContentIntent(pi)
                    .build()
                appCtx.getSystemService(NotificationManager::class.java)?.notify(NOTIF_DONE_ID, notif)
            }
        }

        fun dismissCompletedNotification(context: Context) {
            runCatching {
                context.applicationContext
                    .getSystemService(NotificationManager::class.java)
                    ?.cancel(NOTIF_DONE_ID)
            }
        }

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_PROGRESS,
                    "お出かけプラン作成（バックグラウンド通信）",
                    NotificationManager.IMPORTANCE_LOW
                )
            )
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_DONE,
                    "お出かけプラン完成のお知らせ",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }

        private fun buildProgressNotification(context: Context, title: String, text: String): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
                putExtra(EXTRA_OPEN_TRIP_PLANNER, true)
            }
            val openPi = PendingIntent.getActivity(
                context,
                NOTIF_PROGRESS_ID,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val cancelIntent = Intent(context, TripPlannerBackgroundService::class.java).apply {
                action = ACTION_CANCEL
            }
            val cancelPi = PendingIntent.getService(
                context,
                NOTIF_PROGRESS_ID + 10,
                cancelIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            return NotificationCompat.Builder(context, CHANNEL_PROGRESS)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setProgress(0, 0, true)
                .setContentIntent(openPi)
                .addAction(0, "中止", cancelPi)
                .build()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels(applicationContext)
        when (intent?.action) {
            ACTION_CANCEL -> {
                TripPlannerSessionManager.cancelGeneration(applicationContext)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val promptPreview = intent?.getStringExtra(EXTRA_PROMPT_PREVIEW).orEmpty()
                val statusText = intent?.getStringExtra(EXTRA_STATUS_TEXT)
                    ?: if (promptPreview.isNotBlank()) "「$promptPreview」を考案中…" else "Gemini でお出かけプランを作成中…"
                val notif = buildProgressNotification(
                    context = applicationContext,
                    title = "お出かけプランを作成中…",
                    text = statusText
                )
                val started = startAsShortForeground(notif)
                if (!started) {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startAsShortForeground(notif: Notification): Boolean {
        if (Build.VERSION.SDK_INT >= 34) {
            val ok = runCatching {
                startForeground(
                    NOTIF_PROGRESS_ID,
                    notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE
                )
            }.isSuccess
            if (ok) return true
        }
        return runCatching {
            startForeground(NOTIF_PROGRESS_ID, notif)
        }.isSuccess
    }

    // Android 14+ shortService の最大実行時間到達時にシステムクラッシュを防ぐ
    override fun onTimeout(startId: Int) {
        Log.w(TAG, "shortService timeout reached; stopping foreground service cleanly")
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "shortService timeout reached (fgsType=$fgsType); stopping foreground service cleanly")
        stopSelf()
    }
}

// ============================================================================
// 3. プロセス共有 お出かけプラン対話・バックグラウンド生成マネージャー
//    Compose 画面の開閉・Activity再生成・バックグラウンド移行でも通信と履歴を維持
// ============================================================================

object TripPlannerSessionManager {

    private val sessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null

    var messages by mutableStateOf<List<TripChatMessage>>(emptyList())
        private set
    var currentPrefs by mutableStateOf(TripPlanPreferences())
        private set
    var isGenerating by mutableStateOf(false)
        private set
    var liveThinkingSteps by mutableStateOf<List<TripThinkingStep>>(emptyList())
        private set
    var liveThoughtPreview by mutableStateOf<String?>(null)
        private set
    var activePromptPreview by mutableStateOf("")
        private set
    var hasUnreadCompletedPlan by mutableStateOf(false)
        private set
    var proposalHistoryVersion by mutableIntStateOf(0)
        private set

    @Volatile
    private var isPlannerScreenVisible: Boolean = false

    fun onScreenVisibleChanged(context: Context, visible: Boolean) {
        isPlannerScreenVisible = visible
        if (visible) {
            hasUnreadCompletedPlan = false
            TripPlannerBackgroundService.dismissCompletedNotification(context)
        }
    }

    fun ensureInitialized(currentLocation: Pair<Double, Double>?, isGeminiReady: Boolean) {
        if (messages.isEmpty()) {
            currentPrefs = TripPlanPreferences(
                originName = if (currentLocation != null) "現在地" else "東京駅",
                originLat = currentLocation?.first,
                originLon = currentLocation?.second,
                startTimeSpecified = false,
                themes = emptyList()
            )
            messages = listOf(buildWelcomeMessage(isGeminiReady))
        } else if (!currentPrefs.originSpecified && currentLocation != null && currentPrefs.originLat == null) {
            currentPrefs = currentPrefs.copy(
                originName = "現在地",
                originLat = currentLocation.first,
                originLon = currentLocation.second
            )
        }
    }

    fun resetConversation(
        context: Context,
        currentLocation: Pair<Double, Double>?,
        isGeminiReady: Boolean
    ) {
        cancelGeneration(context)
        currentPrefs = TripPlanPreferences(
            originName = if (currentLocation != null) "現在地" else "東京駅",
            originLat = currentLocation?.first,
            originLon = currentLocation?.second,
            startTimeSpecified = false,
            themes = emptyList()
        )
        messages = listOf(buildWelcomeMessage(isGeminiReady))
        hasUnreadCompletedPlan = false
    }

    fun restoreMessages(prefs: TripPlanPreferences, restoredMessages: List<TripChatMessage>) {
        currentPrefs = prefs
        messages = restoredMessages
        hasUnreadCompletedPlan = false
    }

    fun cancelGeneration(context: Context) {
        activeJob?.cancel()
        activeJob = null
        TripPlannerBackgroundService.stop(context)
        if (isGenerating) {
            isGenerating = false
            liveThinkingSteps = emptyList()
            liveThoughtPreview = null
            activePromptPreview = ""
        }
    }

    fun submitPrompt(
        context: Context,
        rawPrompt: String,
        placeSearcher: PlaceSearcher?,
        poiDb: PoiDatabase?,
        ensureRouteSearcher: () -> RouteSearcher?,
        roadRouter: RoadRouter?,
        railRouter: RailRouter?,
        currentLocation: Pair<Double, Double>?,
        geminiApiKey: String
    ) {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank() || isGenerating) return

        val appCtx = context.applicationContext
        val historySnapshot = messages.drop(1).takeLast(6).map { it.isUser to it.text }
        val prefsSnapshot = currentPrefs
        val nowLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))

        messages = messages + TripChatMessage(
            isUser = true,
            text = trimmed,
            timestampLabel = nowLabel
        )
        liveThinkingSteps = listOf(
            TripThinkingStep("リクエストを受け付けました", trimmed.take(48), isDone = true)
        )
        liveThoughtPreview = null
        activePromptPreview = trimmed.take(36)
        hasUnreadCompletedPlan = false
        isGenerating = true

        // バックグラウンド移行しても Android にソケットを切断されないよう shortService を起動
        TripPlannerBackgroundService.start(appCtx, trimmed)

        activeJob = sessionScope.launch {
            try {
                val (updatedPrefs, changeSummary) = OfflineTripPlannerEngine.parseUserTurn(
                    input = trimmed,
                    current = prefsSnapshot,
                    defaultOriginName = if (currentLocation != null) "現在地" else "東京駅",
                    defaultOriginLoc = currentLocation,
                    now = LocalDateTime.now()
                )
                withContext(Dispatchers.Main) {
                    currentPrefs = updatedPrefs
                }

                val activeRouteSearcher = ensureRouteSearcher()
                val result = OfflineTripPlannerEngine.generatePlan(
                    context = appCtx,
                    userMessage = trimmed,
                    prefs = updatedPrefs,
                    changeSummary = changeSummary,
                    placeSearcher = placeSearcher,
                    poiDb = poiDb,
                    routeSearcher = activeRouteSearcher,
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    currentLocation = currentLocation,
                    geminiApiKey = geminiApiKey,
                    conversationHistory = historySnapshot,
                    onProgress = { progressSteps, thoughtPreview ->
                        val latestTitle = progressSteps.lastOrNull()?.title.orEmpty()
                        if (latestTitle.isNotBlank()) {
                            TripPlannerBackgroundService.updateProgress(appCtx, latestTitle)
                        }
                        sessionScope.launch(Dispatchers.Main) {
                            if (isGenerating) {
                                liveThinkingSteps = progressSteps
                                if (!thoughtPreview.isNullOrBlank()) {
                                    liveThoughtPreview = thoughtPreview
                                }
                            }
                        }
                    }
                )

                // バックグラウンドのまま完了しても確実に履歴へ永続化
                TripPlanRepository.addProposalHistory(
                    context = appCtx,
                    entry = TripProposalHistoryEntry(
                        id = result.plan.id,
                        prompt = trimmed,
                        aiReply = result.aiReply,
                        createdAtMillis = System.currentTimeMillis(),
                        modelLabel = result.modelLabel,
                        thoughtSummary = result.thoughtSummary,
                        plan = result.plan
                    )
                )

                withContext(Dispatchers.Main) {
                    currentPrefs = result.plan.preferences
                    messages = messages + TripChatMessage(
                        isUser = false,
                        text = result.aiReply,
                        plan = result.plan,
                        isCloudGemini = result.usedCloudGemini,
                        timestampLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
                        thinkingSteps = result.thinkingSteps,
                        thoughtSummary = result.thoughtSummary,
                        modelLabel = result.modelLabel
                    )
                    proposalHistoryVersion++
                    if (!isPlannerScreenVisible || !NavigationState.isAppForeground) {
                        hasUnreadCompletedPlan = true
                    }
                }

                if (!NavigationState.isAppForeground || !isPlannerScreenVisible) {
                    val summaryLine = "${result.plan.stops.size}スポット · ${result.plan.startTime}〜${result.plan.endTime}"
                    TripPlannerBackgroundService.notifyCompleted(
                        context = appCtx,
                        planTitle = result.plan.title,
                        summary = summaryLine
                    )
                }
            } catch (_: CancellationException) {
                withContext(Dispatchers.Main) {
                    messages = messages + TripChatMessage(
                        isUser = false,
                        text = "プラン作成を中止しました。",
                        timestampLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
                    )
                }
            } catch (e: Throwable) {
                Log.e("OfflineTripPlanner", "Failed to generate trip plan", e)
                withContext(Dispatchers.Main) {
                    messages = messages + TripChatMessage(
                        isUser = false,
                        text = "行程の作成中にエラーが発生しました。別のエリア名や条件でもう一度お試しください。",
                        timestampLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm")),
                        thinkingSteps = liveThinkingSteps + TripThinkingStep(
                            title = "処理エラーが発生しました",
                            detail = "${e.javaClass.simpleName}: ${e.message.orEmpty().take(90)}",
                            isDone = true,
                            isError = true
                        )
                    )
                }
            } finally {
                TripPlannerBackgroundService.stop(appCtx)
                withContext(Dispatchers.Main) {
                    isGenerating = false
                    liveThinkingSteps = emptyList()
                    liveThoughtPreview = null
                    activePromptPreview = ""
                }
            }
        }
    }

    private fun buildWelcomeMessage(isGeminiReady: Boolean): TripChatMessage = TripChatMessage(
        isUser = false,
        text = "エリアや希望を入力すると、時刻表から行程表を作成します。",
        isCloudGemini = isGeminiReady,
        timestampLabel = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
    )
}
