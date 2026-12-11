package com.example.offlinetransitmap

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.zIndex
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import com.example.offlinetransitmap.ui.theme.OfflineTransitMapTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.time.LocalDateTime

data class PendingAppShortcut(
    val nonce: Int,
    val action: String,
    val stationId: String = "",
    val stationName: String = "",
    val stationLat: Double = 0.0,
    val stationLon: Double = 0.0,
    val stationKind: String = "rail"
)

class MainActivity : ComponentActivity() {
    private var openTripPlannerNonce by mutableIntStateOf(0)
    private var shortcutCounter = 0
    private var pendingShortcut by mutableStateOf<PendingAppShortcut?>(null)

    private fun consumeIntentExtras(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(TripPlannerBackgroundService.EXTRA_OPEN_TRIP_PLANNER, false)) {
            openTripPlannerNonce++
            intent.removeExtra(TripPlannerBackgroundService.EXTRA_OPEN_TRIP_PLANNER)
        }
        val shortcutAction = intent.getStringExtra(AppShortcutIntent.EXTRA_APP_ACTION)
        if (!shortcutAction.isNullOrBlank()) {
            shortcutCounter++
            pendingShortcut = PendingAppShortcut(
                nonce = shortcutCounter,
                action = shortcutAction,
                stationId = intent.getStringExtra(AppShortcutIntent.EXTRA_STATION_ID).orEmpty(),
                stationName = intent.getStringExtra(AppShortcutIntent.EXTRA_STATION_NAME).orEmpty(),
                stationLat = intent.getDoubleExtra(AppShortcutIntent.EXTRA_STATION_LAT, 0.0),
                stationLon = intent.getDoubleExtra(AppShortcutIntent.EXTRA_STATION_LON, 0.0),
                stationKind = intent.getStringExtra(AppShortcutIntent.EXTRA_STATION_KIND).orEmpty().ifBlank { "rail" }
            )
            intent.removeExtra(AppShortcutIntent.EXTRA_APP_ACTION)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIntentExtras(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeIntentExtras(intent)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContent {
            val settings = remember {
                AppSettings(applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE))
            }
            var replayOnboarding by rememberSaveable { mutableStateOf(false) }
            val dark = settings.value.theme.isDark(isSystemInDarkTheme())
            OfflineTransitMapTheme(darkTheme = dark) {
                val surface = MaterialTheme.colorScheme.surface.toArgb()
                SideEffect {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = surface
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = surface
                    WindowCompat.getInsetsController(window, window.decorView).apply {
                        isAppearanceLightStatusBars = !dark
                        isAppearanceLightNavigationBars = !dark
                    }
                }
                if (!settings.value.hasCompletedOnboarding) {
                    AppOnboardingScreen(
                        isReplay = false,
                        onFinish = {
                            settings.update(settings.value.copy(hasCompletedOnboarding = true))
                        }
                    )
                } else {
                    Box(modifier = Modifier.fillMaxSize()) {
                        PreparedOfflineApp { dataNote ->
                            MapScreen(
                                settings = settings,
                                darkTheme = dark,
                                dataNote = dataNote,
                                openTripPlannerNonce = openTripPlannerNonce,
                                pendingShortcut = pendingShortcut,
                                onConsumeShortcut = { pendingShortcut = null },
                                onShowOnboarding = { replayOnboarding = true }
                            )
                        }
                        AnimatedVisibility(
                            visible = replayOnboarding,
                            enter = fadeIn(tween(200)),
                            exit = fadeOut(tween(180)),
                            modifier = Modifier
                                .fillMaxSize()
                                .zIndex(50f)
                        ) {
                            AppOnboardingScreen(
                                isReplay = true,
                                onFinish = { replayOnboarding = false }
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class SelectedStation(val id: String, val name: String, val lat: Double = 0.0, val lon: Double = 0.0, val kind: String = "")

// 端末が最後に取得した現在地(緯度, 経度)。無ければ null
@SuppressLint("MissingPermission")
internal fun lastKnownLatLon(context: Context): Pair<Double, Double>? {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    var best: Location? = null
    for (p in listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER
    )) {
        val l = try {
            lm.getLastKnownLocation(p)
        } catch (e: Exception) {
            null
        }
        if (l != null && (best == null || l.time > best.time)) best = l
    }
    return best?.let { Pair(it.latitude, it.longitude) }
}

// 現在地アイコン(円と十字の目盛り)。アイコンの追加ライブラリなしで描く
@Composable
private fun MyLocationIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(24.dp)) {
        val c = center
        val unit = size.minDimension
        val stroke = unit * 0.09f
        drawCircle(color = color, radius = unit * 0.27f, center = c, style = Stroke(width = stroke))
        drawCircle(color = color, radius = unit * 0.12f, center = c)
        val outer = unit * 0.48f
        val inner = unit * 0.36f
        drawLine(color, Offset(c.x, c.y - outer), Offset(c.x, c.y - inner), strokeWidth = stroke)
        drawLine(color, Offset(c.x, c.y + outer), Offset(c.x, c.y + inner), strokeWidth = stroke)
        drawLine(color, Offset(c.x - outer, c.y), Offset(c.x - inner, c.y), strokeWidth = stroke)
        drawLine(color, Offset(c.x + outer, c.y), Offset(c.x + inner, c.y), strokeWidth = stroke)
    }
}

// ヘディングアップ追従（向いている方向を上にする）アイコン
@Composable
private fun HeadingUpArrowIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.50f, h * 0.10f)
            lineTo(w * 0.84f, h * 0.86f)
            lineTo(w * 0.50f, h * 0.68f)
            lineTo(w * 0.16f, h * 0.86f)
            close()
        }
        drawPath(path = path, color = color)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(
    settings: AppSettings,
    darkTheme: Boolean,
    dataNote: String,
    openTripPlannerNonce: Int = 0,
    pendingShortcut: PendingAppShortcut? = null,
    onConsumeShortcut: () -> Unit = {},
    onShowOnboarding: () -> Unit = {}
) {
    val context = LocalContext.current
    val preferences = settings.value
    var isAppForeground by remember { mutableStateOf(true) }
    val activityLifecycle = remember(context) {
        var ctx: Context? = context
        var act: ComponentActivity? = null
        while (ctx != null) {
            if (ctx is ComponentActivity) {
                act = ctx
                break
            }
            ctx = (ctx as? android.content.ContextWrapper)?.baseContext
        }
        act?.lifecycle
    }
    DisposableEffect(activityLifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START, Lifecycle.Event.ON_RESUME -> {
                    isAppForeground = true
                    NavigationState.isAppForeground = true
                }
                Lifecycle.Event.ON_STOP -> {
                    isAppForeground = false
                    NavigationState.isAppForeground = false
                }
                else -> {}
            }
        }
        activityLifecycle?.addObserver(observer)
        onDispose {
            activityLifecycle?.removeObserver(observer)
        }
    }
    LaunchedEffect(preferences.batterySaverMode) {
        NavigationState.batterySaverMode = preferences.batterySaverMode
    }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var mapReloadKey by remember { mutableIntStateOf(0) }
    // 時刻表DB。無ければ null(従来どおりサンプル表示)
    val timetable = remember(mapReloadKey) { TimetableDb.open(context) }
    val stationsGeoJson by produceState(
        initialValue = if (timetable == null) demoStationsGeoJson() else """{"type":"FeatureCollection","features":[]}""",
        key1 = timetable
    ) {
        if (timetable != null) value = withContext(Dispatchers.IO) { timetable.stationsGeoJson() }
    }
    // 経路検索(DBが新しい形式のときだけ使える)
    val searcher = remember(timetable) {
        timetable?.let { RouteSearcher.getInstance(it.db) }?.takeIf { it.isSupported() }
    }
    var dynamicSearcherCache by remember(mapReloadKey) { mutableStateOf<RouteSearcher?>(null) }

    // 起動時にバックグラウンドで最新のダイヤ改正を自動確認・自動反映（オフライン・低速通信時は無駄な通信を行わない）
    LaunchedEffect(preferences.autoCheckTransitUpdates) {
        if (preferences.autoCheckTransitUpdates && !NetworkStatusHelper.isOfflineOrSlow(context)) {
            LiveTimetableAutoUpdater.autoCheckAndSyncOnStartup(context) { msg ->
                withContext(Dispatchers.Main) {
                    mapReloadKey++
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // 通信状態（オフライン / 低速節約 / オンライン）をフォアグラウンド時のみ定期監視（バックグラウンド時は完全停止）
    var networkState by remember { mutableStateOf(NetworkStatusHelper.detectConnectionState(context)) }
    LaunchedEffect(isAppForeground) {
        if (!isAppForeground) return@LaunchedEffect
        while (true) {
            networkState = NetworkStatusHelper.detectConnectionState(context)
            kotlinx.coroutines.delay(30_000L)
        }
    }
    fun ensureSearcher(): RouteSearcher? {
        searcher?.let { return it }
        dynamicSearcherCache?.let { return it }
        val t = TimetableDb.open(context)
        if (t != null) {
            val s = RouteSearcher.getInstance(t.db).takeIf { it.isSupported() }
            dynamicSearcherCache = s
            return s
        }
        return null
    }
    var selectedStation by remember { mutableStateOf<SelectedStation?>(null) }

    // 経路検索・ルート表示の状態
    var searchLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    // 結果から選ばれた経路(地図に線を出し、詳細パネルを表示する)
    // バックグラウンド中のActivity再生成でもナビ中の経路を自動復元する
    var selectedItinerary by remember {
        mutableStateOf<Itinerary?>(if (NavigationState.active) NavigationState.itinerary else null)
    }
    LaunchedEffect(NavigationState.active, NavigationState.itinerary) {
        if (NavigationState.active && selectedItinerary == null && NavigationState.itinerary != null) {
            selectedItinerary = NavigationState.itinerary
        }
    }
    var candidateItineraries by remember { mutableStateOf<List<Itinerary>?>(null) }
    var isTransitRoutePanelOpen by remember { mutableStateOf(false) }
    var showNoTransitDialog by remember { mutableStateOf(false) }

    // 施設・場所・駅・バス停の検索
    val poiDb = remember { PoiDatabase.open(context) }
    val placeSearcher = remember(timetable, poiDb) { PlaceSearcher(timetable?.db, poiDb) }
    val roadRouter = remember(mapReloadKey) { RoadRouter.open(context) }
    val railRouter = remember(mapReloadKey) { RailRouter.getInstance(context) }
    var showPlaceSearch by remember { mutableStateOf(false) }
    var showTripPlanner by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(openTripPlannerNonce) {
        if (openTripPlannerNonce > 0) {
            showSettings = false
            showPlaceSearch = false
            showTripPlanner = true
        }
    }
    var placeSearchInitialQuery by remember { mutableStateOf("") }
    var showCommuteHub by remember { mutableStateOf(false) }
    var showEmergencyGuide by remember { mutableStateOf(false) }
    var showOfflineToolkit by remember { mutableStateOf(false) }
    var showConquestDialog by remember { mutableStateOf(false) }
    var showServiceStatusBoard by remember { mutableStateOf(false) }
    var showNavRecoveryDialog by remember { mutableStateOf(false) }
    var dailyPinsVersion by remember { mutableStateOf(0) }
    var conquestVersion by remember { mutableStateOf(0) }

    // 趣味モード（踏切撮影）の状態
    var selectedCrossing by remember { mutableStateOf<LevelCrossingItem?>(null) }
    var showCrossingListDialog by remember { mutableStateOf(false) }
    var nearbyCrossingAlert by remember { mutableStateOf<LevelCrossingItem?>(null) }
    var refreshCrossingsTrigger by remember { mutableIntStateOf(0) }

    val crossingsGeoJson by produceState<String?>(
        initialValue = null,
        poiDb,
        preferences.hobbyCrossingMode,
        preferences.hobbyHighlightCrossings,
        refreshCrossingsTrigger
    ) {
        if (preferences.hobbyCrossingMode && preferences.hobbyHighlightCrossings && poiDb != null) {
            value = withContext(Dispatchers.IO) {
                CrossingRepository.getCrossingsGeoJson(poiDb.db, context)
            }
        } else {
            value = null
        }
    }

    // 西東京バス & JR東日本 リアルタイム走行位置 & 遅延情報 (10秒ごとに自動更新)
    var realtimeBusesGeoJson by remember { mutableStateOf<String?>(null) }
    var selectedRealtimeBus by remember { mutableStateOf<NishiTokyoBusRealtimeManager.RealtimeBusVehicle?>(null) }
    var busRealtimeTick by remember { mutableIntStateOf(0) }

    // 趣味モード: JR東日本 リアルタイム列車レーダー
    var realtimeTrainsGeoJson by remember { mutableStateOf<String?>(null) }
    var realtimeTrainsList by remember { mutableStateOf<List<JrEastRealtimeManager.RealtimeJrTrain>>(emptyList()) }
    var realtimeTrainsTick by remember { mutableIntStateOf(0) }
    var realtimeTrainsVisibleCount by remember { mutableIntStateOf(0) }
    var realtimeTrainsDelayedCount by remember { mutableIntStateOf(0) }
    var realtimeTrainLines by remember { mutableStateOf<List<String>>(emptyList()) }
    var selectedRealtimeTrain by remember { mutableStateOf<JrEastRealtimeManager.RealtimeJrTrain?>(null) }

    LaunchedEffect(
        timetable,
        mapReloadKey,
        preferences.hobbyCrossingMode,
        preferences.hobbyLiveTrains,
        preferences.hobbyTrainLineFilter,
        preferences.batterySaverMode,
        isAppForeground,
        showSettings,
        showPlaceSearch,
        showTripPlanner
    ) {
        if (!preferences.hobbyCrossingMode || !preferences.hobbyLiveTrains) {
            realtimeTrainsGeoJson = """{"type":"FeatureCollection","features":[]}"""
            realtimeTrainsList = emptyList()
            realtimeTrainsVisibleCount = 0
            realtimeTrainsDelayedCount = 0
            selectedRealtimeTrain = null
            realtimeTrainsTick++
            return@LaunchedEffect
        }
        if (!isAppForeground || showSettings || showPlaceSearch || showTripPlanner) {
            return@LaunchedEffect
        }
        val db = timetable?.db
        while (true) {
            try {
                val nowTime = LocalDateTime.now()
                val (geo, list, lines, delayed) = withContext(Dispatchers.IO) {
                    JrEastRealtimeManager.ensureInitialized(context)
                    OdptPrivateRailRealtimeManager.ensureInitialized(context)
                    val jrTrains = JrEastRealtimeManager.getActiveTrains(db, preferences.hobbyTrainLineFilter, nowTime, railRouter)
                    val privTrains = OdptPrivateRailRealtimeManager.getActiveTrains(db, preferences.hobbyTrainLineFilter, nowTime, railRouter)
                    val trains = jrTrains + privTrains
                    val geoJson = JrEastRealtimeManager.buildGeoJsonForTrains(trains)
                    val availLines = (JrEastRealtimeManager.getAvailableLineNames() + OdptPrivateRailRealtimeManager.getAvailableLineNames(nowTime)).distinct()
                    val delayedCnt = trains.count { it.delayMinutes >= 1 }
                    listOf(geoJson, trains, availLines, delayedCnt)
                }
                realtimeTrainsGeoJson = geo as String
                @Suppress("UNCHECKED_CAST")
                val trainList = list as List<JrEastRealtimeManager.RealtimeJrTrain>
                realtimeTrainsList = trainList
                @Suppress("UNCHECKED_CAST")
                realtimeTrainLines = lines as List<String>
                realtimeTrainsVisibleCount = trainList.size
                realtimeTrainsDelayedCount = delayed as Int
                selectedRealtimeTrain?.let { cur ->
                    val updated = trainList.firstOrNull { it.id == cur.id || it.trainNumber == cur.trainNumber }
                    if (updated != null) {
                        selectedRealtimeTrain = if (updated.positionDetailText.isNotBlank()) {
                            updated
                        } else {
                            withContext(Dispatchers.IO) {
                                if (updated.id.startsWith("ODPT_PRIV:")) {
                                    OdptPrivateRailRealtimeManager.enrichTrainWithTimetable(db, updated, nowTime)
                                } else {
                                    JrEastRealtimeManager.enrichTrainWithTimetable(db, updated, nowTime)
                                }
                            }
                        }
                    }
                }
                realtimeTrainsTick++
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Throwable) {
                // 一時的なエラーで列車レーダーループが永久停止しないよう継続
            }
            kotlinx.coroutines.delay(if (preferences.batterySaverMode) 10_000L else 5_000L)
        }
    }
    val activeNavActive = NavigationState.active
    val activeNavIsDirectRoad = NavigationState.active && NavigationState.itinerary?.legs?.all { it.isWalk } == true
    var lastCameraCenterLatLon by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var showMapDisplayFilterDialog by remember { mutableStateOf(false) }
    val enabledBusOperators = remember(
        preferences.showRealtimeNishiTokyoBus,
        preferences.showRealtimeKeioBus,
        preferences.showRealtimeKanachuBus
    ) { preferences.enabledRealtimeBusOperators() }
    LaunchedEffect(
        timetable,
        mapReloadKey,
        preferences.odptApiKey,
        preferences.odptChallengeApiKey,
        preferences.hobbyCrossingMode,
        preferences.hobbyLiveTrains,
        preferences.batterySaverMode,
        enabledBusOperators,
        isAppForeground,
        activeNavActive,
        activeNavIsDirectRoad
    ) {
        val db = timetable?.db ?: return@LaunchedEffect
        // バックグラウンド・画面OFF時や徒歩/自転車単独ナビ中は、不要なODPT鉄道・バス通信を停止して電池と通信量を節約
        if (!isAppForeground || activeNavIsDirectRoad) return@LaunchedEffect
        val isHobbyRadar = preferences.hobbyCrossingMode && preferences.hobbyLiveTrains
        // バス会社フィルタ変更時はまずキャッシュ済み車両から即座に地図表示を反映
        val immediateJson = withContext(Dispatchers.IO) {
            runCatching {
                MultiBusRealtimeManager.ensureInitialized(context)
                val cachedVehicles = MultiBusRealtimeManager.getAllActiveVehicles(
                    db = db,
                    now = LocalDateTime.now(),
                    enabledOperators = enabledBusOperators
                )
                NishiTokyoBusRealtimeManager.buildGeoJsonForVehicles(cachedVehicles)
            }.getOrNull()
        }
        if (immediateJson != null) {
            realtimeBusesGeoJson = immediateJson
            busRealtimeTick++
        }
        if (selectedRealtimeBus != null && selectedRealtimeBus?.operatorKey !in enabledBusOperators) {
            selectedRealtimeBus = null
        }
        while (true) {
            val nowTime = LocalDateTime.now()
            val refLatLon = lastCameraCenterLatLon ?: runCatching { lastKnownLatLon(context) }.getOrNull()
            val (geoJson, updatedVehicles) = withContext(Dispatchers.IO) {
                runCatching {
                    MultiBusRealtimeManager.ensureInitialized(context)
                    JrEastRealtimeManager.ensureInitialized(context)
                    JrCentralRealtimeManager.ensureInitialized(context)
                    OdptPrivateRailRealtimeManager.ensureInitialized(context)
                    // オフラインでない場合のみリアルタイムフィードを並列取得（128kbps時は軽量一括運行情報＋表示エリア優先で高速化）
                    if (!NetworkStatusHelper.isOffline(context)) {
                        val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(context)
                        val includePrivatePositions = LowBandwidthHttpHelper.shouldFetchHeavyTrainPositions(
                            isLowBandwidth = lowBw,
                            isHobbyRadarActive = isHobbyRadar,
                            isNavigating = activeNavActive
                        )
                        val priorityRailSlugs = OdptPrivateRailRealtimeManager.resolvePriorityOperatorsForLocation(
                            refLatLon?.first,
                            refLatLon?.second
                        )
                        coroutineScope {
                            val busJob = async {
                                if (enabledBusOperators.isNotEmpty() &&
                                    (preferences.odptApiKey.isNotBlank() || preferences.odptChallengeApiKey.isNotBlank())
                                ) {
                                    runCatching {
                                        MultiBusRealtimeManager.fetchLiveFeeds(
                                            context = context,
                                            standardApiKey = preferences.odptApiKey.ifBlank { null },
                                            challengeApiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                            centerLat = refLatLon?.first,
                                            centerLon = refLatLon?.second,
                                            enabledOperators = enabledBusOperators
                                        )
                                    }
                                }
                            }
                            val jrJob = async {
                                runCatching {
                                    JrEastRealtimeManager.fetchLiveOdptFeeds(
                                        context = context,
                                        apiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                        standardApiKey = preferences.odptApiKey.ifBlank { null },
                                        centerLat = refLatLon?.first,
                                        centerLon = refLatLon?.second
                                    )
                                }
                            }
                            val jrcJob = async {
                                runCatching {
                                    JrCentralRealtimeManager.fetchLiveFeeds(context = context)
                                }
                            }
                            val privJob = async {
                                runCatching {
                                    OdptPrivateRailRealtimeManager.fetchLiveOdptFeeds(
                                        context = context,
                                        challengeApiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                        standardApiKey = preferences.odptApiKey.ifBlank { null },
                                        includeTrainPositions = includePrivatePositions,
                                        priorityOperatorSlugs = priorityRailSlugs
                                    )
                                }
                            }
                            busJob.await()
                            jrJob.await()
                            jrcJob.await()
                            privJob.await()
                        }
                        // 最新運行情報の取得後、通知バー常駐表示・遅延アラート通知・ウィジェットを自動同期
                        val statusSnap = QuickStatusNotificationManager.collectCurrentServiceSnapshot(context, nowTime)
                        if (preferences.quickStatusNotificationEnabled) {
                            runCatching { QuickStatusNotificationManager.showOrUpdateQuickStatusNotification(context) }
                        }
                        if (preferences.delayAlertNotificationEnabled) {
                            runCatching {
                                QuickStatusNotificationManager.checkAndNotifyServiceDelays(
                                    context = context,
                                    snapshot = statusSnap,
                                    enabled = true
                                )
                            }
                        }
                        runCatching {
                            TransitStatusWidgetProvider.requestUpdate(context)
                            ServiceStatusWidgetProvider.requestUpdate(context)
                        }
                    }
                    // 選択されたバス会社の車両リストを統合し、そのままGeoJSONを構築
                    val vehicles = MultiBusRealtimeManager.getAllActiveVehicles(
                        db = db,
                        now = nowTime,
                        enabledOperators = enabledBusOperators
                    )
                    val json = NishiTokyoBusRealtimeManager.buildGeoJsonForVehicles(vehicles)
                    Pair(json, vehicles)
                }.getOrNull() ?: Pair(null, emptyList())
            }
            if (geoJson != null) {
                realtimeBusesGeoJson = geoJson
            }
            // タップ中のバス詳細カードがあれば、最新の走行位置・遅延・ステータスにライブ追従更新
            selectedRealtimeBus?.let { curBus ->
                val matched = updatedVehicles.firstOrNull { it.vehicleId == curBus.vehicleId || (curBus.tripNo > 0 && it.tripNo == curBus.tripNo) }
                if (matched != null) {
                    selectedRealtimeBus = matched
                }
            }
            busRealtimeTick++
            kotlinx.coroutines.delay(
                LowBandwidthHttpHelper.recommendedOdptPollIntervalMs(
                    context = context,
                    isNavigating = activeNavActive,
                    isHobbyRadarActive = isHobbyRadar,
                    batterySaverMode = preferences.batterySaverMode
                )
            )
        }
    }

    // 目的地の状態（施設名、カテゴリ、アイコン、距離、所要時間など）
    var destinationPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var destinationTitle by remember { mutableStateOf("目的地") }
    var destinationCategoryLabel by remember { mutableStateOf<String?>(null) }
    var destinationIconEmoji by remember { mutableStateOf("📍") }
    var destinationNearbyPlaces by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var destinationCurrentDistance by remember { mutableStateOf<Int?>(null) }
    var destinationCurrentDuration by remember { mutableStateOf<Int?>(null) }
    var destinationBicycleDuration by remember { mutableStateOf<Int?>(null) }
    var destinationTransitDuration by remember { mutableStateOf<Int?>(null) }
    var selectedTravelMode by remember { mutableStateOf(TravelMode.WALK) }
    var targetCameraPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    var targetCameraRequestId by remember { mutableIntStateOf(0) }
    var targetCameraPreserveZoom by remember { mutableStateOf(false) }
    var destCardHeightPx by remember { mutableIntStateOf(0) }
    var crossingCardHeightPx by remember { mutableIntStateOf(0) }
    var trainCardHeightPx by remember { mutableIntStateOf(0) }
    var busCardHeightPx by remember { mutableIntStateOf(0) }
    var homeHeaderHeightPx by remember { mutableIntStateOf(0) }
    var topBannerHeightPx by remember { mutableIntStateOf(0) }
    var mapLocationTrackingMode by remember { mutableStateOf(MapLocationTrackingMode.FREE) }
    fun focusMapOnPoint(point: Pair<Double, Double>, preserveZoom: Boolean) {
        targetCameraPoint = point
        targetCameraPreserveZoom = preserveZoom
        targetCameraRequestId++
    }
    var destinationStation by remember { mutableStateOf<StationEntry?>(null) }
    var destinationDistance by remember { mutableStateOf<Int?>(null) }
    var isSearchingForDestination by remember { mutableStateOf(false) }
    var cachedTransitRoutes by remember { mutableStateOf<List<Itinerary>?>(null) }
    var transitSearchJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var routeOriginWaypoint by remember { mutableStateOf<RouteWaypoint?>(null) }
    var routeDestWaypoint by remember { mutableStateOf<RouteWaypoint?>(null) }
    var routeViaWaypoints by remember { mutableStateOf<List<RouteWaypoint>>(emptyList()) }
    var stationSelectTarget by remember { mutableStateOf<String?>(null) }
    var routeTargetTime by remember { mutableStateOf(LocalDateTime.now()) }
    var routeTimeType by remember { mutableStateOf(TimeTargetType.DEPART) }
    var avoidPaidTrains by remember { mutableStateOf(false) }
    var routeSortMode by remember { mutableStateOf(SortMode.FASTEST) }
    val scope = rememberCoroutineScope()

    // ナビ中の経路・案内・地図の向き
    val navItin = if (NavigationState.active) NavigationState.itinerary else null
    val navMode = navItin != null
    val view = LocalView.current
    DisposableEffect(view, navMode, preferences.keepScreenOnDuringNavigation) {
        val previous = view.keepScreenOn
        view.keepScreenOn = navMode && preferences.keepScreenOnDuringNavigation
        onDispose { view.keepScreenOn = previous }
    }
    val overlayItin = navItin ?: selectedItinerary
    val remainingPath = NavigationState.remainingPath
    val routeOverlay = remember(overlayItin, navMode, remainingPath) {
        if (navMode && remainingPath != null && remainingPath.size >= 2) {
            remainingRoadOverlay(remainingPath)
        } else {
            overlayItin?.toOverlay()
        }
    }
    val isDirectRoadNav = navItin?.legs?.all { it.isWalk } == true
    val navLine: String? = null
    var mapBearing by remember { mutableDoubleStateOf(0.0) }
    var followLost by remember { mutableStateOf(false) }
    var navTopInsetPx by remember { mutableIntStateOf(0) }
    var navBottomInsetPx by remember { mutableIntStateOf(0) }
    var navEffectiveLocation by remember { mutableStateOf<Location?>(null) }
    var isTrainLcdNav by remember { mutableStateOf(false) }

    LaunchedEffect(navMode) {
        if (!navMode) {
            navTopInsetPx = 0
            navBottomInsetPx = 0
            navEffectiveLocation = null
            isTrainLcdNav = false
        } else {
            mapLocationTrackingMode = MapLocationTrackingMode.FREE
        }
    }

    var undownloadedPrefecture by remember { mutableStateOf<PrefectureMapInfo?>(null) }
    var isQuickDownloadingMap by remember { mutableStateOf(false) }
    var quickDownloadPercent by remember { mutableIntStateOf(0) }

    // ナビ中の踏切接近監視（150m以内）
    val navLoc = NavigationState.location
    LaunchedEffect(navLoc, navMode, preferences.hobbyCrossingMode, preferences.hobbyCrossingAlert) {
        if (navMode && navLoc != null && preferences.hobbyCrossingMode && preferences.hobbyCrossingAlert) {
            withContext(Dispatchers.Default) {
                val db = poiDb?.db
                if (db != null) {
                    val nearby = CrossingRepository.getNearbyCrossings(
                        db = db,
                        userLat = navLoc.latitude,
                        userLon = navLoc.longitude,
                        context = context,
                        limit = 1
                    ).firstOrNull()
                    val alert = if (nearby != null && (nearby.distanceMeters ?: Int.MAX_VALUE) <= 150) nearby else null
                    withContext(Dispatchers.Main) {
                        nearbyCrossingAlert = alert
                    }
                }
            }
        } else {
            nearbyCrossingAlert = null
        }
    }

    // 「現在地に戻る」が押された回数(増えるたびに地図側が現在地へ移動する)
    var recenterRequest by remember { mutableIntStateOf(0) }

    // 目的地カードが開いているときの戻る操作（下位レイヤから順に登録し、上位モーダルが優先されるようにする）
    BackHandler(enabled = destinationPoint != null && selectedItinerary == null && !isTransitRoutePanelOpen && !navMode && !showSettings && !showPlaceSearch && !showTripPlanner) {
        destinationPoint = null
        destinationStation = null
        destinationDistance = null
        destinationCurrentDistance = null
        destinationCurrentDuration = null
        destinationBicycleDuration = null
        destinationTransitDuration = null
        candidateItineraries = null
        routeOriginWaypoint = null
        routeViaWaypoints = emptyList()
        selectedTravelMode = TravelMode.WALK
        targetCameraPoint = null
    }

    // 踏切・列車・バス詳細カードの戻る操作
    BackHandler(enabled = (selectedCrossing != null || selectedRealtimeTrain != null || selectedRealtimeBus != null) && !navMode && !showSettings && !showPlaceSearch && !showTripPlanner) {
        selectedCrossing = null
        selectedRealtimeTrain = null
        selectedRealtimeBus = null
        targetCameraPoint = null
    }

    // 経路の詳細パネルで「戻る」操作をしたら、パネルを完全に閉じて目的地カードに戻る
    BackHandler(enabled = (selectedItinerary != null || isTransitRoutePanelOpen) && !navMode && !showSettings && !showTripPlanner && stationSelectTarget == null) {
        selectedItinerary = null
        candidateItineraries = null
        isTransitRoutePanelOpen = false
    }

    // 駅選択ダイアログの戻る操作（最優先）
    BackHandler(enabled = stationSelectTarget != null) {
        stationSelectTarget = null
    }

    // 施設検索画面・AI行程表画面の戻る操作
    BackHandler(enabled = showPlaceSearch) { showPlaceSearch = false }
    BackHandler(enabled = showTripPlanner) { showTripPlanner = false }

    BackHandler(enabled = showSettings) { showSettings = false }

    // 位置情報の許可(正確・おおよそのどちらかが許可されていれば true)
    var hasLocationPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.ACCESS_FINE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(
                        context, Manifest.permission.ACCESS_COARSE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        hasLocationPermission = result.values.any { it }
    }
    val locationPermissions = arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )

    // ナビの開始。Android 13以降は、通知の許可が必要
    var pendingNavItinerary by remember { mutableStateOf<Itinerary?>(null) }
    var pendingNavMode by remember { mutableStateOf(TravelMode.WALK) }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val itin = pendingNavItinerary
        val mode = pendingNavMode
        pendingNavItinerary = null
        if (granted && itin != null) {
            runCatching {
                NavigationController.start(context, itin, mode)
            }.onFailure {
                Toast.makeText(context, "ナビを開始できませんでした", Toast.LENGTH_SHORT).show()
            }
        } else {
            Toast.makeText(context, "通知が許可されていないため、ナビを開始できません", Toast.LENGTH_LONG).show()
        }
    }
    fun startNavigation(itin: Itinerary, mode: TravelMode = TravelMode.WALK) {
        ConquestRepository.recordItinerary(context, itin)
        conquestVersion++
        val effectiveMode = if (itin.routeKey.startsWith("bike_direct") || itin.legs.any { it.lineName == "自転車" }) {
            TravelMode.BICYCLE
        } else {
            mode
        }
        if (!hasLocationPermission && !preferences.lcdTestMode) {
            permissionLauncher.launch(locationPermissions)
            Toast.makeText(context, "位置情報を許可してから、もう一度「ナビ開始」を押してください", Toast.LENGTH_LONG).show()
        } else if (!preferences.lcdTestMode && Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(
                context, Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingNavItinerary = itin
            pendingNavMode = effectiveMode
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            runCatching {
                NavigationController.start(context, itin, effectiveMode)
            }.onFailure {
                Toast.makeText(context, "ナビを開始できませんでした", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val handleDestinationSearch: (startNavImmediately: Boolean) -> Unit = { startNavImmediately ->
        val dest = destinationPoint
        if (dest != null) {
            val currentSearcher = ensureSearcher()
            val customOrigin = routeOriginWaypoint
            if (currentSearcher == null && roadRouter == null) {
                Toast.makeText(context, "経路検索には、新しいデータが必要です", Toast.LENGTH_LONG).show()
            } else if (customOrigin == null && !hasLocationPermission) {
                permissionLauncher.launch(locationPermissions)
                Toast.makeText(context, "現在地を取得するため、位置情報を許可してください（または出発地を指定してください）", Toast.LENGTH_SHORT).show()
            } else {
                val curLoc = customOrigin?.let { Pair(it.lat, it.lon) } ?: lastKnownLatLon(context)
                if (curLoc == null) {
                    Toast.makeText(context, "現在地を取得できませんでした。出発地を手動で指定するかGPSを確認してください", Toast.LENGTH_LONG).show()
                } else {
                    transitSearchJob?.cancel()
                    isSearchingForDestination = true
                    transitSearchJob = scope.launch {
                        try {
                            val resolvedName = if (destinationTitle != "目的地を設定しました" && destinationTitle != "目的地") {
                                destinationTitle
                            } else {
                                destinationStation?.name?.let { "$it 付近" } ?: "目的地"
                            }
                            val startName = customOrigin?.name ?: "現在地"
                            val crowDistance = calcDistanceMeters(curLoc.first, curLoc.second, dest.first, dest.second)

                            if (selectedTravelMode == TravelMode.WALK || selectedTravelMode == TravelMode.BICYCLE) {
                                val isBike = selectedTravelMode == TravelMode.BICYCLE
                                val directCandidates = withContext(Dispatchers.Default) {
                                    val router = roadRouter ?: runCatching { RoadRouter.open(context) }.getOrNull()
                                    val now = LocalDateTime.now()
                                    if (isBike && router != null && !startNavImmediately) {
                                        // 自転車モード: 最大3プロファイル（おすすめ / 幹線・速達 / 裏道・安全）を自動探索
                                        val bikeResults = runCatching {
                                            router.routeBicycleCandidates(curLoc.first, curLoc.second, dest.first, dest.second)
                                        }.getOrElse { emptyList() }
                                        if (bikeResults.isNotEmpty()) {
                                            bikeResults.map { (profile, roadRes) ->
                                                val distM = roadRes.distanceMeters
                                                val durM = roadRes.durationMinutes
                                                val leg = RouteLeg(
                                                    isWalk = true,
                                                    fromName = startName,
                                                    toName = resolvedName,
                                                    walkMinutes = durM,
                                                    walkMeters = distM,
                                                    lineName = "自転車",
                                                    trainType = profile.label,
                                                    fareNote = BicycleMetricsHelper.formatBikeRouteSummary(profile, distM),
                                                    path = roadRes.path
                                                )
                                                Itinerary(
                                                    legs = listOf(leg),
                                                    departure = now,
                                                    arrival = now.plusMinutes(durM.toLong()),
                                                    transfers = 0,
                                                    fare = 0,
                                                    knownFare = 0,
                                                    routeKey = "bike_direct_${profile.name.lowercase()}"
                                                )
                                            }
                                        } else emptyList()
                                    } else {
                                        emptyList()
                                    }.ifEmpty {
                                        val roadRes = runCatching {
                                            router?.route(curLoc.first, curLoc.second, dest.first, dest.second, selectedTravelMode)
                                        }.getOrNull()
                                        val distM = roadRes?.distanceMeters ?: crowDistance
                                        val durM = roadRes?.durationMinutes ?: travelDurationMinutes(distM, selectedTravelMode)
                                        val path = roadRes?.path ?: listOf(curLoc, dest)
                                        val modeLabel = if (isBike) "自転車" else "徒歩"
                                        val leg = RouteLeg(
                                            isWalk = true,
                                            fromName = startName,
                                            toName = resolvedName,
                                            walkMinutes = durM,
                                            walkMeters = distM,
                                            lineName = modeLabel,
                                            trainType = if (isBike) BicycleRouteProfile.BALANCED.label else modeLabel,
                                            fareNote = if (isBike) BicycleMetricsHelper.formatBikeRouteSummary(BicycleRouteProfile.BALANCED, distM) else null,
                                            path = path
                                        )
                                        listOf(
                                            Itinerary(
                                                legs = listOf(leg),
                                                departure = now,
                                                arrival = now.plusMinutes(durM.toLong()),
                                                transfers = 0,
                                                fare = 0,
                                                knownFare = 0,
                                                routeKey = if (isBike) "bike_direct" else "walk_direct"
                                            )
                                        )
                                    }
                                }
                                val primaryItin = directCandidates.first()
                                isSearchingForDestination = false
                                if (startNavImmediately) {
                                    runCatching {
                                        startNavigation(primaryItin, selectedTravelMode)
                                    }.onFailure {
                                        Toast.makeText(context, "ナビを開始できませんでした", Toast.LENGTH_SHORT).show()
                                    }
                                } else {
                                    candidateItineraries = directCandidates
                                    selectedItinerary = primaryItin
                                }
                            } else {
                                val activeSearcher = ensureSearcher()
                                val originWp = customOrigin ?: run {
                                    val originStation = activeSearcher?.nearestStation(curLoc.first, curLoc.second)
                                    if (originStation != null) {
                                        RouteWaypoint(
                                            name = originStation.name,
                                            lat = originStation.lat,
                                            lon = originStation.lon,
                                            stationId = originStation.id
                                        )
                                    } else {
                                        RouteWaypoint(
                                            name = "現在地",
                                            lat = curLoc.first,
                                            lon = curLoc.second
                                        )
                                    }
                                }
                                val destWp = RouteWaypoint(
                                    name = resolvedName,
                                    lat = dest.first,
                                    lon = dest.second,
                                    stationId = destinationStation?.id
                                )
                                routeOriginWaypoint = originWp
                                routeDestWaypoint = destWp
                                routeViaWaypoints = emptyList()
                                val searchTime = routeTargetTime
                                val searchTimeType = routeTimeType
                                val searchAvoidPaid = avoidPaidTrains
                                val searchSortMode = routeSortMode

                                val candidates = withContext(Dispatchers.Default) {
                                    try {
                                        val cached = cachedTransitRoutes
                                        if (cached != null && cached.isNotEmpty()) {
                                            RouteSearcher.selectDiverseCandidates(cached, searchSortMode, maxCount = 5)
                                        } else if (activeSearcher != null) {
                                            val computed = activeSearcher.findRoutesWithWaypoints(
                                                waypoints = listOf(originWp, destWp),
                                                now = searchTime,
                                                timeType = searchTimeType,
                                                roadRouter = roadRouter,
                                                railRouter = railRouter,
                                                avoidPaidTrains = searchAvoidPaid,
                                                sortMode = searchSortMode
                                            )
                                            cachedTransitRoutes = computed
                                            computed
                                        } else {
                                            emptyList()
                                        }
                                    } catch (e: Throwable) {
                                        android.util.Log.e("MainActivity", "Transit route computation failed", e)
                                        emptyList()
                                    }
                                }
                                isSearchingForDestination = false
                                val bestItin = candidates.firstOrNull()
                                if (bestItin != null) {
                                    candidateItineraries = candidates
                                    selectedItinerary = bestItin
                                    if (bestItin.isNextDayFirstTrain) {
                                        routeTargetTime = bestItin.departure
                                    }
                                    isTransitRoutePanelOpen = true
                                } else {
                                    candidateItineraries = emptyList()
                                    selectedItinerary = null
                                    isTransitRoutePanelOpen = true
                                    showNoTransitDialog = true
                                }
                            }
                        } catch (e: Throwable) {
                            android.util.Log.e("MainActivity", "handleDestinationSearch unexpected failure", e)
                            isSearchingForDestination = false
                            Toast.makeText(context, "経路の計算中にエラーが発生しました", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
    }

    // 起動時に、まだ許可がなければ確認ダイアログを出す
    LaunchedEffect(Unit) {
        if (!hasLocationPermission) {
            permissionLauncher.launch(locationPermissions)
        }
    }

    // 起動時＆移動中のGPS位置に応じて、行った市区町村・区画・近傍駅・鉄道路線区間を自動で地図埋め記録
    LaunchedEffect(hasLocationPermission) {
        if (hasLocationPermission) {
            lastKnownLatLon(context)?.let { (lat, lon) ->
                val res = ConquestRepository.recordGpsPoint(context, lat, lon, accuracyMeters = 25f)
                if (res.hasNewConquest) {
                    conquestVersion++
                }
            }
        }
    }

    // 制覇トラッカー記録用: 独立したGPS_PROVIDERを常時起動せず、追加消費電力ゼロのPASSIVE_PROVIDERのみをフォアグラウンド非ナビ時だけ購読
    // （ナビ中は NavigationService 側で記録するため重複リスナーを完全排除）
    DisposableEffect(hasLocationPermission, isAppForeground, navMode) {
        if (!hasLocationPermission || !isAppForeground || navMode) {
            onDispose { }
        } else {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val passiveListener = object : android.location.LocationListener {
                override fun onLocationChanged(location: android.location.Location) {
                    val res = ConquestRepository.recordGpsPoint(
                        context = context,
                        lat = location.latitude,
                        lon = location.longitude,
                        accuracyMeters = location.accuracy
                    )
                    if (res.hasNewConquest) {
                        conquestVersion++
                    }
                }
            }
            try {
                if (lm?.isProviderEnabled(LocationManager.PASSIVE_PROVIDER) == true) {
                    lm.requestLocationUpdates(LocationManager.PASSIVE_PROVIDER, 30_000L, 100f, passiveListener)
                }
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
            onDispose {
                try {
                    lm?.removeUpdates(passiveListener)
                } catch (_: Exception) {
                }
            }
        }
    }

    Scaffold(
        contentWindowInsets = if (navMode) {
            androidx.compose.material3.ScaffoldDefaults.contentWindowInsets
        } else {
            androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
        },
        floatingActionButton = {
            val showHomeFabs = !showSettings && !showPlaceSearch && !showTripPlanner && selectedItinerary == null && !navMode && destinationPoint == null && selectedCrossing == null && selectedRealtimeTrain == null && selectedRealtimeBus == null
            AnimatedVisibility(
                visible = showHomeFabs,
                enter = fadeIn(tween(180)) + scaleIn(tween(180, easing = FastOutSlowInEasing), initialScale = 0.88f),
                exit = fadeOut(tween(130)) + scaleOut(tween(130, easing = FastOutSlowInEasing), targetScale = 0.88f)
            ) {
                val cs = MaterialTheme.colorScheme
                Column(
                    modifier = Modifier.navigationBarsPadding(),
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // 趣味モード: 構図グリッドのトグルボタン
                    if (preferences.hobbyCrossingMode) {
                        Surface(
                            onClick = {
                                settings.update(preferences.copy(hobbyCompositionGrid = !preferences.hobbyCompositionGrid))
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = if (preferences.hobbyCompositionGrid) cs.primary else cs.surface,
                            border = if (preferences.hobbyCompositionGrid) null else BorderStroke(0.9.dp, cs.primary.copy(alpha = 0.25f)),
                            shadowElevation = 6.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Grid,
                                    contentDescription = null,
                                    tint = if (preferences.hobbyCompositionGrid) cs.onPrimary else cs.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "グリッド",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (preferences.hobbyCompositionGrid) cs.onPrimary else cs.onSurface
                                )
                            }
                        }
                    }
                    // 現在地に戻る ⇄ ヘディングアップ（向いている方向を上にする）2段階トグル
                    val isHeadingMode = mapLocationTrackingMode == MapLocationTrackingMode.FOLLOW_HEADING
                    val isFollowNorth = mapLocationTrackingMode == MapLocationTrackingMode.FOLLOW_NORTH
                    Surface(
                        onClick = {
                            if (hasLocationPermission) {
                                val nextMode = nextMapLocationTrackingMode(mapLocationTrackingMode)
                                mapLocationTrackingMode = nextMode
                                recenterRequest++
                                if (nextMode == MapLocationTrackingMode.FOLLOW_HEADING) {
                                    Toast.makeText(context, "向いている方向を上にして追従します", Toast.LENGTH_SHORT).show()
                                } else if (isHeadingMode) {
                                    Toast.makeText(context, "北を上にして現在地を追従します", Toast.LENGTH_SHORT).show()
                                }
                            } else {
                                permissionLauncher.launch(locationPermissions)
                            }
                        },
                        shape = androidx.compose.foundation.shape.CircleShape,
                        color = if (isHeadingMode) cs.primary else cs.surface,
                        border = when {
                            isHeadingMode -> null
                            isFollowNorth -> BorderStroke(1.6.dp, cs.primary)
                            else -> BorderStroke(1.dp, cs.primary.copy(alpha = 0.25f))
                        },
                        shadowElevation = 7.dp,
                        modifier = Modifier.size(50.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (isHeadingMode) {
                                HeadingUpArrowIcon(color = cs.onPrimary)
                            } else {
                                MyLocationIcon(color = if (isFollowNorth) cs.primary else cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        val localDensity = androidx.compose.ui.platform.LocalDensity.current
        val mapTopReservedDp = if (navMode && isTrainLcdNav && navTopInsetPx > 0) {
            with(localDensity) { navTopInsetPx.toDp() }
        } else 0.dp
        val mapBottomReservedDp = if (navMode && isTrainLcdNav && navBottomInsetPx > 0) {
            with(localDensity) { (navBottomInsetPx.toDp() - 18.dp).coerceAtLeast(0.dp) }
        } else 0.dp
        val showDestCard = destinationPoint != null && !navMode && !showSettings && !showPlaceSearch && selectedItinerary == null
        val showCrossingCard = selectedCrossing != null && !navMode && !showSettings && !showPlaceSearch && selectedItinerary == null
        val showTrainCard = selectedRealtimeTrain != null && !navMode && !showSettings && !showPlaceSearch && selectedItinerary == null
        val showBusCard = selectedRealtimeBus != null && !navMode && !showSettings && !showPlaceSearch && selectedItinerary == null
        val activeBottomOverlayInsetPx = when {
            showDestCard -> destCardHeightPx
            showCrossingCard -> crossingCardHeightPx
            showTrainCard -> trainCardHeightPx
            showBusCard -> busCardHeightPx
            else -> 0
        }
        val expectBottomOverlay = showDestCard || showCrossingCard || showTrainCard || showBusCard
        val isHomeHeaderShowing = !navMode && !showSettings && !showPlaceSearch && !showTripPlanner &&
            selectedItinerary == null && !isTransitRoutePanelOpen && destinationPoint == null &&
            selectedCrossing == null && selectedRealtimeTrain == null && selectedRealtimeBus == null
        val activeTopOverlayInsetPx = when {
            isHomeHeaderShowing -> homeHeaderHeightPx
            !navMode && undownloadedPrefecture != null -> topBannerHeightPx
            else -> 0
        }
        val isMapCanvasVisible = !showSettings && !showPlaceSearch && !showTripPlanner &&
            !showCommuteHub && !showEmergencyGuide && !showOfflineToolkit

        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            MapLibreMapView(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = mapTopReservedDp, bottom = mapBottomReservedDp),
                stationsGeoJson = stationsGeoJson,
                preferences = preferences,
                darkTheme = darkTheme,
                stationMinZoom = if (timetable != null) 12.0 else 0.0,
                locationGranted = hasLocationPermission,
                recenterRequest = recenterRequest,
                routeOverlay = routeOverlay,
                followMode = navMode,
                navLocation = navEffectiveLocation ?: NavigationState.location,
                isTrainNav = isTrainLcdNav,
                navTopInsetPx = navTopInsetPx,
                navBottomInsetPx = navBottomInsetPx,
                navLineJson = navLine,
                destinationPoint = destinationPoint,
                destinationName = destinationTitle,
                targetCameraPoint = targetCameraPoint,
                targetCameraRequestId = targetCameraRequestId,
                targetCameraPreserveZoom = targetCameraPreserveZoom,
                topOverlayInsetPx = activeTopOverlayInsetPx,
                bottomOverlayInsetPx = activeBottomOverlayInsetPx,
                expectBottomOverlay = expectBottomOverlay,
                crossingsGeoJson = crossingsGeoJson,
                realtimeBusesGeoJson = realtimeBusesGeoJson,
                realtimeBusesTick = busRealtimeTick,
                realtimeTrainsGeoJson = realtimeTrainsGeoJson,
                realtimeTrainsList = realtimeTrainsList,
                realtimeTrainsTick = realtimeTrainsTick,
                mapReloadKey = mapReloadKey,
                mapVisible = isMapCanvasVisible,
                pauseBackgroundAnimations = selectedStation != null,
                locationTrackingMode = mapLocationTrackingMode,
                onLocationTrackingModeChange = { mapLocationTrackingMode = it },
                onFollowLostChange = { followLost = it },
                onBearingChange = { mapBearing = it },
                onRealtimeTrainClick = { train ->
                    if (!navMode) {
                        selectedRealtimeBus = null
                        selectedCrossing = null
                        selectedStation = null
                        destinationPoint = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        selectedRealtimeTrain = train
                        focusMapOnPoint(Pair(train.lat, train.lon), preserveZoom = true)
                        scope.launch {
                            val enriched = withContext(Dispatchers.IO) {
                                if (train.id.startsWith("ODPT_PRIV:")) {
                                    OdptPrivateRailRealtimeManager.enrichTrainWithTimetable(timetable?.db, train, LocalDateTime.now())
                                } else {
                                    JrEastRealtimeManager.enrichTrainWithTimetable(timetable?.db, train, LocalDateTime.now())
                                }
                            }
                            if (selectedRealtimeTrain?.id == train.id) {
                                selectedRealtimeTrain = enriched
                            }
                        }
                    }
                },
                onRealtimeBusClick = { vId, vLabel, lName, hs, dMin, summary, curStop, nxtStop, expArr, tNo, bLat, bLon, opKey, opName ->
                    if (!navMode) {
                        selectedRealtimeTrain = null
                        selectedCrossing = null
                        selectedStation = null
                        destinationPoint = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        targetCameraPoint = Pair(bLat, bLon)
                        selectedRealtimeBus = NishiTokyoBusRealtimeManager.RealtimeBusVehicle(
                            vehicleId = vId,
                            vehicleLabel = vLabel,
                            tripNo = tNo,
                            tripId = "",
                            routeId = "",
                            lineName = lName,
                            headsign = hs,
                            lat = bLat,
                            lon = bLon,
                            bearing = 0f,
                            delaySeconds = dMin * 60,
                            delayMinutes = dMin,
                            currentStopSeq = 0,
                            currentStopName = curStop,
                            nextStopSeq = 0,
                            nextStopName = nxtStop,
                            currentStatus = 2,
                            statusSummary = summary,
                            expectedNextArrival = expArr,
                            operatorName = opName,
                            operatorKey = opKey
                        )
                    }
                },
                onCrossingClick = { id, name, lat, lon ->
                    if (!navMode) {
                        destinationPoint = null
                        destinationStation = null
                        destinationDistance = null
                        destinationCurrentDistance = null
                        destinationCurrentDuration = null
                        destinationBicycleDuration = null
                        selectedStation = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        focusMapOnPoint(Pair(lat, lon), preserveZoom = true)
                        val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                        val dist = curLoc?.let { calcDistanceMeters(it.first, it.second, lat, lon) }
                        val sun = SunPositionCalculator.calculate(lat, lon)
                        selectedCrossing = LevelCrossingItem(
                            id = id,
                            name = name,
                            lat = lat,
                            lon = lon,
                            detail = "踏切",
                            distanceMeters = dist,
                            sunPosition = sun,
                            memo = CrossingRepository.loadMemo(context, id),
                            railwayLine = "確認中..."
                        )
                        scope.launch {
                            val (resolvedId, memo, line) = withContext(Dispatchers.IO) {
                                val rId = CrossingRepository.resolveCrossingId(poiDb?.db, id, lat, lon)
                                val m = CrossingRepository.loadMemo(context, rId)
                                val l = CrossingRepository.resolveRailwayLine(name, lat, lon, timetable?.db)
                                Triple(rId, m, l)
                            }
                            if (selectedCrossing?.lat == lat && selectedCrossing?.lon == lon) {
                                selectedCrossing = selectedCrossing?.copy(id = resolvedId, memo = memo, railwayLine = line)
                            }
                        }
                    }
                },
                onStationClick = { id, name, lat, lon, kind ->
                    if (!navMode) {
                        transitSearchJob?.cancel()
                        cachedTransitRoutes = null
                        selectedCrossing = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        destinationPoint = null
                        destinationStation = null
                        destinationDistance = null
                        destinationCurrentDistance = null
                        destinationCurrentDuration = null
                        destinationBicycleDuration = null
                        destinationTransitDuration = null
                        selectedTravelMode = TravelMode.WALK
                        targetCameraPoint = null
                        selectedStation = SelectedStation(id, name, lat, lon, kind)
                    }
                },
                onPoiClick = { poiName, poiKind, pLat, pLon ->
                    if (!navMode && !showSettings && !showPlaceSearch && selectedItinerary == null && !isTransitRoutePanelOpen) {
                        selectedCrossing = null
                        selectedStation = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        candidateItineraries = null
                        routeOriginWaypoint = null
                        routeViaWaypoints = emptyList()
                        destinationPoint = Pair(pLat, pLon)
                        destinationTitle = poiName
                        destinationCategoryLabel = when (poiKind) {
                            "shrine", "temple", "place_of_worship" -> "神社・寺院"
                            "park", "garden", "national_park", "nature_reserve", "forest" -> "公園・自然"
                            "museum", "gallery", "attraction", "castle", "monument", "theme_park", "zoo", "aquarium" -> "観光・文化施設"
                            "university", "college", "school", "library" -> "教育・文化"
                            "hospital", "clinic", "dentist", "pharmacy" -> "医療・薬局"
                            "restaurant", "cafe", "fast_food", "bakery", "bar" -> "グルメ・飲食"
                            "convenience", "supermarket", "department_store", "mall", "shopping_centre", "electronics" -> "買い物・商業施設"
                            "hotel", "resort", "hostel", "guest_house" -> "宿泊施設"
                            else -> "施設・スポット"
                        }
                        destinationIconEmoji = "📍"
                        destinationNearbyPlaces = emptyList()
                        destinationStation = null
                        destinationDistance = null
                        focusMapOnPoint(Pair(pLat, pLon), preserveZoom = true)
                        routeTargetTime = LocalDateTime.now()
                        routeTimeType = TimeTargetType.DEPART
                        cachedTransitRoutes = null
                        transitSearchJob?.cancel()
                        transitSearchJob = null
                        destinationTransitDuration = null
                        val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                        if (curLoc != null) {
                            val directDist = calcDistanceMeters(curLoc.first, curLoc.second, pLat, pLon)
                            val estDist = (directDist * 1.22).toInt().coerceAtLeast(directDist)
                            destinationCurrentDistance = estDist
                            destinationCurrentDuration = walkDurationMinutes(estDist)
                            destinationBicycleDuration = bicycleDurationMinutes(estDist)
                            selectedTravelMode = if (directDist > 2000) TravelMode.TRANSIT else TravelMode.WALK
                        } else {
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            selectedTravelMode = TravelMode.WALK
                        }
                        scope.launch(Dispatchers.Default) {
                            val activeSearcher = ensureSearcher()
                            val revInfo = OfflineReverseGeocoder.describeLocationOffline(
                                lat = pLat,
                                lon = pLon,
                                poiDb = poiDb,
                                searcher = activeSearcher
                            )
                            withContext(Dispatchers.Main) {
                                if (destinationPoint == Pair(pLat, pLon)) {
                                    destinationStation = revInfo.nearestStation
                                    destinationDistance = revInfo.nearestStationDistanceMeters
                                    destinationNearbyPlaces = revInfo.nearbyPlaces
                                }
                            }
                        }
                    }
                },
                onMapClick = { _, _ ->
                    if (!navMode && selectedItinerary == null && !isTransitRoutePanelOpen) {
                        val hadOverlaySelection = selectedCrossing != null || selectedRealtimeTrain != null || selectedRealtimeBus != null
                        selectedCrossing = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        if (destinationPoint != null) {
                            transitSearchJob?.cancel()
                            cachedTransitRoutes = null
                            destinationPoint = null
                            destinationStation = null
                            destinationDistance = null
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            destinationTransitDuration = null
                            selectedTravelMode = TravelMode.WALK
                            targetCameraPoint = null
                        } else if (hadOverlaySelection) {
                            targetCameraPoint = null
                        }
                    }
                },
                onMapLongClick = { lat, lon ->
                    if (!navMode && !showSettings && !showPlaceSearch) {
                        selectedCrossing = null
                        selectedStation = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        candidateItineraries = null
                        routeOriginWaypoint = null
                        routeViaWaypoints = emptyList()
                        destinationPoint = Pair(lat, lon)
                        destinationTitle = "目的地を設定しました"
                        destinationCategoryLabel = null
                        destinationIconEmoji = "📍"
                        destinationNearbyPlaces = emptyList()
                        destinationStation = null
                        destinationDistance = null
                        focusMapOnPoint(Pair(lat, lon), preserveZoom = true)
                        selectedTravelMode = TravelMode.WALK
                        routeTargetTime = LocalDateTime.now()
                        routeTimeType = TimeTargetType.DEPART
                        val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                        if (curLoc != null) {
                            val directDist = calcDistanceMeters(curLoc.first, curLoc.second, lat, lon)
                            val estDist = (directDist * 1.22).toInt().coerceAtLeast(directDist)
                            destinationCurrentDistance = estDist
                            destinationCurrentDuration = walkDurationMinutes(estDist)
                            destinationBicycleDuration = bicycleDurationMinutes(estDist)
                            destinationTransitDuration = null
                            // 2.5km以内の近距離のみ道路グラフで徒歩距離を精密化し、長距離での無駄な大量メモリ消費を防ぐ
                            if (directDist <= 2500) {
                                scope.launch(Dispatchers.Default) {
                                    try {
                                        val router = roadRouter ?: runCatching { RoadRouter.open(context) }.getOrNull()
                                        val roadWalk = router?.route(curLoc.first, curLoc.second, lat, lon, TravelMode.WALK)
                                        withContext(Dispatchers.Main) {
                                            if (destinationPoint == Pair(lat, lon) && roadWalk != null && roadWalk.isRoadBased) {
                                                destinationCurrentDistance = roadWalk.distanceMeters
                                                destinationCurrentDuration = roadWalk.durationMinutes
                                                destinationBicycleDuration = bicycleDurationMinutes(roadWalk.distanceMeters)
                                            }
                                        }
                                    } catch (e: Throwable) {
                                        android.util.Log.e("MainActivity", "onMapLongClick road calculation failed", e)
                                    }
                                }
                            }
                            cachedTransitRoutes = null
                            transitSearchJob?.cancel()
                            transitSearchJob = null
                            destinationTransitDuration = null
                        } else {
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            destinationTransitDuration = null
                        }
                        scope.launch(Dispatchers.Default) {
                            val activeSearcher = ensureSearcher()
                            val revInfo = OfflineReverseGeocoder.describeLocationOffline(
                                lat = lat,
                                lon = lon,
                                poiDb = poiDb,
                                searcher = activeSearcher
                            )
                            withContext(Dispatchers.Main) {
                                if (destinationPoint == Pair(lat, lon)) {
                                    destinationStation = revInfo.nearestStation
                                    destinationDistance = revInfo.nearestStationDistanceMeters
                                    if (destinationTitle == "目的地を設定しました") {
                                        destinationTitle = revInfo.primaryTitle
                                    }
                                    destinationCategoryLabel = revInfo.areaSubtitle
                                    destinationNearbyPlaces = revInfo.nearbyPlaces
                                }
                            }
                        }
                    }
                },
                onCameraIdle = { cLat, cLon, zoom ->
                    lastCameraCenterLatLon = Pair(cLat, cLon)
                    if (zoom >= 8.5) {
                        val pref = KantoPrefectures.nationalList.firstOrNull { p ->
                            cLat in p.south..p.north && cLon in p.west..p.east && !KantoPrefectures.isDownloaded(context, p)
                        }
                        undownloadedPrefecture = pref
                    } else {
                        undownloadedPrefecture = null
                    }
                }
            )
            // ホーム画面: 地図上に浮かぶ大型フローティングヘッダー（グリーティング・検索・クイックアクセス）
            val isHomeOverlay = !navMode && !showSettings && !showPlaceSearch && !showTripPlanner && selectedItinerary == null && !isTransitRoutePanelOpen && destinationPoint == null && selectedCrossing == null && selectedRealtimeTrain == null && selectedRealtimeBus == null
            var quickDownloadingPref by remember { mutableStateOf<PrefectureMapInfo?>(null) }
            val prefBanner: @Composable (Modifier) -> Unit = { bannerModifier ->
                val bannerPref = if (isQuickDownloadingMap) (quickDownloadingPref ?: undownloadedPrefecture) else undownloadedPrefecture
                bannerPref?.let { pref ->
                    Surface(
                        modifier = bannerModifier,
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.95f),
                    shadowElevation = 4.dp
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isQuickDownloadingMap) {
                            Column(
                                modifier = Modifier.padding(vertical = 2.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.2.dp
                                    )
                                    Text(
                                        text = if (quickDownloadPercent > 0) {
                                            "${pref.name}の地図を取得中… ($quickDownloadPercent%)"
                                        } else {
                                            "${pref.name}の地図へ接続中…"
                                        },
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                if (quickDownloadPercent > 0) {
                                    androidx.compose.material3.LinearProgressIndicator(
                                        progress = { quickDownloadPercent / 100f },
                                        modifier = Modifier
                                            .width(190.dp)
                                            .height(5.dp)
                                    )
                                } else {
                                    androidx.compose.material3.LinearProgressIndicator(
                                        modifier = Modifier
                                            .width(190.dp)
                                            .height(5.dp)
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "${pref.name}の地図をダウンロード",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Button(
                                onClick = {
                                    isQuickDownloadingMap = true
                                    quickDownloadingPref = pref
                                    quickDownloadPercent = 0
                                    scope.launch {
                                        val customUrl = if (preferences.customMapBaseUrl.isNotBlank()) {
                                            KantoPrefectures.getDownloadUrl(pref, preferences.customMapBaseUrl)
                                        } else null
                                        val res = MapDownloadManager.downloadPrefecture(context, pref, customUrl) { p ->
                                            scope.launch(Dispatchers.Main) { quickDownloadPercent = p }
                                        }
                                        isQuickDownloadingMap = false
                                        quickDownloadingPref = null
                                        when (res) {
                                            is MapDownloadResult.Success -> {
                                                mapReloadKey++
                                                if (undownloadedPrefecture?.id == pref.id) {
                                                    undownloadedPrefecture = null
                                                }
                                                Toast.makeText(context, "${pref.name}の地図をダウンロードしました", Toast.LENGTH_SHORT).show()
                                            }
                                            is MapDownloadResult.Failure -> {
                                                Toast.makeText(context, "${pref.name}の地図取得に失敗しました: ${res.message}", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.height(28.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                            ) {
                                Text("取得", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                }
            }
            val dailyHomePin = remember(dailyPinsVersion) { DailyOfflineRepository.getHome(context) }
            val dailyMyStations = remember(dailyPinsVersion) { DailyOfflineRepository.getMyStations(context) }
            val conquestSummary = remember(conquestVersion) { ConquestRepository.getSummary(context) }

            fun launchSpotRoute(pin: SavedSpotPin, mode: TravelMode, autoStartNav: Boolean = false) {
                val pt = Pair(pin.lat, pin.lon)
                selectedStation = null
                destinationPoint = pt
                destinationTitle = pin.name
                destinationCategoryLabel = if (pin.detail.isNotBlank()) pin.detail else "登録スポット"
                destinationIconEmoji = if (mode == TravelMode.WALK) "🆘" else "🏠"
                selectedTravelMode = mode
                targetCameraPoint = pt
                cachedTransitRoutes = null
                routeOriginWaypoint = null
                handleDestinationSearch(autoStartNav)
            }

            LaunchedEffect(
                preferences.quickStatusNotificationEnabled,
                preferences.delayAlertNotificationEnabled,
                preferences.batterySaverMode
            ) {
                QuickStatusNotificationManager.syncQuickStatusNotificationAsync(
                    context = context,
                    enabled = preferences.quickStatusNotificationEnabled
                )
                TransitBackgroundScheduler.syncSchedule(
                    context = context,
                    quickStatusEnabled = preferences.quickStatusNotificationEnabled,
                    delayAlertEnabled = preferences.delayAlertNotificationEnabled,
                    batterySaverMode = preferences.batterySaverMode
                )
            }

            LaunchedEffect(pendingShortcut?.nonce) {
                val sc = pendingShortcut ?: return@LaunchedEffect
                showSettings = false
                when (sc.action) {
                    AppShortcutIntent.ACTION_OPEN_STATION -> {
                        if (sc.stationName.isNotBlank()) {
                            showPlaceSearch = false
                            showServiceStatusBoard = false
                            selectedStation = SelectedStation(
                                id = sc.stationId,
                                name = sc.stationName,
                                lat = sc.stationLat,
                                lon = sc.stationLon,
                                kind = sc.stationKind
                            )
                            if (sc.stationLat != 0.0 || sc.stationLon != 0.0) {
                                targetCameraPoint = Pair(sc.stationLat, sc.stationLon)
                            }
                        }
                    }
                    AppShortcutIntent.ACTION_GO_HOME -> {
                        showPlaceSearch = false
                        showServiceStatusBoard = false
                        val home = DailyOfflineRepository.getHome(context)
                        if (home != null) {
                            launchSpotRoute(home, TravelMode.TRANSIT, autoStartNav = false)
                        } else {
                            showCommuteHub = true
                        }
                    }
                    AppShortcutIntent.ACTION_GO_WORK -> {
                        showPlaceSearch = false
                        showServiceStatusBoard = false
                        val work = DailyOfflineRepository.getWork(context)
                        if (work != null) {
                            launchSpotRoute(work, TravelMode.TRANSIT, autoStartNav = false)
                        } else {
                            showCommuteHub = true
                        }
                    }
                    AppShortcutIntent.ACTION_OPEN_SERVICE_STATUS -> {
                        showPlaceSearch = false
                        showServiceStatusBoard = true
                    }
                    AppShortcutIntent.ACTION_OPEN_SEARCH -> {
                        showServiceStatusBoard = false
                        searchLocation = if (hasLocationPermission) lastKnownLatLon(context) else null
                        placeSearchInitialQuery = ""
                        showPlaceSearch = true
                    }
                }
                onConsumeShortcut()
            }

            AnimatedVisibility(
                visible = isHomeOverlay,
                enter = fadeIn(tween(180)) + slideInVertically(tween(200, easing = FastOutSlowInEasing)) { -it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { -it / 3 },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .zIndex(10f)
            ) {
                val serviceStatusChipLabel = remember(realtimeTrainsVisibleCount, realtimeTrainsDelayedCount, showServiceStatusBoard) {
                    val now = LocalDateTime.now()
                    val snap = buildMetroServiceStatusBoard(
                        jrStatuses = JrEastRealtimeManager.getServiceStatusSnapshot(now),
                        privateStatuses = OdptPrivateRailRealtimeManager.getServiceStatusSnapshot(now),
                        busActiveCount = NishiTokyoBusRealtimeManager.activeFeedEntityCount(),
                        busDelayedCount = 0,
                        now = now,
                        jrCentralStatuses = JrCentralRealtimeManager.getServiceStatusSnapshot(now)
                    )
                    when {
                        snap.suspendedCount > 0 -> "🔴 見合わせ ${snap.suspendedCount}"
                        snap.delayedCount > 0 -> "🟠 遅延 ${snap.delayedCount}"
                        else -> "🟢 運行情報"
                    }
                }
                val tripBgGenerating = TripPlannerSessionManager.isGenerating
                val tripBgReady = TripPlannerSessionManager.hasUnreadCompletedPlan
                val dynamicChips = buildList {
                    if (tripBgGenerating) {
                        add("✨ プラン作成中…" to "__TRIP_PLANNER__")
                    } else if (tripBgReady) {
                        add("✨ プラン完成！確認" to "__TRIP_PLANNER__")
                    }
                    add((if (dailyHomePin != null) "自宅へ" else "自宅を登録") to "__GO_HOME__")
                    add(serviceStatusChipLabel to "__SERVICE_STATUS__")
                    val busFilterChipLabel = when (enabledBusOperators.size) {
                        0 -> "🚌 バス非表示"
                        3 -> "🚌 表示設定"
                        else -> "🚌 バス ${enabledBusOperators.size}/3"
                    }
                    add(busFilterChipLabel to "__MAP_DISPLAY_FILTER__")
                    add("マイ駅" to "__COMMUTE_HUB__")
                    dailyMyStations.take(3).forEachIndexed { i, st ->
                        add(st.name to "__MY_STATION__:$i")
                    }
                    add("オフライン" to "__OFFLINE_TOOLKIT__")
                    add("制覇 %.0f%%".format(conquestSummary.overallPercent) to "__CONQUEST__")
                    add("防災" to "__EMERGENCY__")
                    add("保存経路" to "")
                    add("コンビニ" to "コンビニ")
                    add("病院" to "病院")
                    add("薬局" to "ドラッグストア")
                    add("スーパー" to "スーパー")
                    add("カフェ" to "カフェ")
                }
                HomeFloatingHeader(
                    networkState = networkState,
                    showCrossingButton = preferences.hobbyCrossingMode,
                    quickChips = dynamicChips,
                    onSearchClick = {
                        searchLocation = if (hasLocationPermission) lastKnownLatLon(context) else null
                        placeSearchInitialQuery = ""
                        showPlaceSearch = true
                    },
                    onQuickChipClick = { chipQuery ->
                        when {
                            chipQuery == "__TRIP_PLANNER__" -> {
                                showTripPlanner = true
                            }
                            chipQuery == "__GO_HOME__" -> {
                                val home = DailyOfflineRepository.getHome(context)
                                if (home != null) {
                                    launchSpotRoute(home, TravelMode.TRANSIT, autoStartNav = false)
                                } else {
                                    showCommuteHub = true
                                }
                            }
                            chipQuery == "__SERVICE_STATUS__" -> {
                                showServiceStatusBoard = true
                            }
                            chipQuery == "__MAP_DISPLAY_FILTER__" -> {
                                showMapDisplayFilterDialog = true
                            }
                            chipQuery == "__OFFLINE_TOOLKIT__" -> {
                                showOfflineToolkit = true
                            }
                            chipQuery == "__CONQUEST__" -> {
                                showConquestDialog = true
                            }
                            chipQuery == "__COMMUTE_HUB__" -> {
                                showCommuteHub = true
                            }
                            chipQuery == "__EMERGENCY__" -> {
                                showEmergencyGuide = true
                            }
                            chipQuery.startsWith("__MY_STATION__:") -> {
                                val idx = chipQuery.removePrefix("__MY_STATION__:").toIntOrNull()
                                val st = idx?.let { dailyMyStations.getOrNull(it) }
                                if (st != null) {
                                    selectedStation = SelectedStation(st.id, st.name, st.lat, st.lon, st.kind)
                                    targetCameraPoint = Pair(st.lat, st.lon)
                                }
                            }
                            else -> {
                                searchLocation = if (hasLocationPermission) lastKnownLatLon(context) else null
                                placeSearchInitialQuery = chipQuery
                                showPlaceSearch = true
                            }
                        }
                    },
                    onSettingsClick = { showSettings = true },
                    onCrossingListClick = { showCrossingListDialog = true },
                    modifier = Modifier.onSizeChanged { homeHeaderHeightPx = it.height },
                    bottomSlot = {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            prefBanner(Modifier)
                            if (preferences.hobbyCrossingMode) {
                                HobbyModeRadarDock(
                                    visibleTrainCount = realtimeTrainsVisibleCount,
                                    delayedTrainCount = realtimeTrainsDelayedCount,
                                    availableLines = realtimeTrainLines,
                                    selectedLineFilter = preferences.hobbyTrainLineFilter,
                                    liveTrainsEnabled = preferences.hobbyLiveTrains,
                                    highlightCrossingsEnabled = preferences.hobbyHighlightCrossings,
                                    compositionGridEnabled = preferences.hobbyCompositionGrid,
                                    onToggleLiveTrains = {
                                        settings.update(preferences.copy(hobbyLiveTrains = !preferences.hobbyLiveTrains))
                                    },
                                    onSelectLineFilter = { newFilter ->
                                        settings.update(preferences.copy(hobbyTrainLineFilter = newFilter))
                                    },
                                    onToggleHighlightCrossings = {
                                        settings.update(preferences.copy(hobbyHighlightCrossings = !preferences.hobbyHighlightCrossings))
                                    },
                                    onToggleCompositionGrid = {
                                        settings.update(preferences.copy(hobbyCompositionGrid = !preferences.hobbyCompositionGrid))
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                )
                            }
                        }
                    }
                )
            }
            AnimatedVisibility(
                visible = !isHomeOverlay && !navMode && !showSettings && !showPlaceSearch,
                enter = fadeIn(tween(160)),
                exit = fadeOut(tween(120)),
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp)
                    .onSizeChanged { topBannerHeightPx = it.height }
                    .zIndex(10f)
            ) {
                prefBanner(Modifier)
            }
            // 目的地カードや経路プレビュー表示中（ナビ未開始）でも、歩きながら現在地追従・ヘディングアップに切替できる補助ボタン
            // コンパス（48dp）の真下に配置して一切重ならないようにする
            val showOverlayLocateButton = !isHomeHeaderShowing && !navMode && isMapCanvasVisible
            if (showOverlayLocateButton) {
                val cs = MaterialTheme.colorScheme
                val isHeadingMode = mapLocationTrackingMode == MapLocationTrackingMode.FOLLOW_HEADING
                val isFollowNorth = mapLocationTrackingMode == MapLocationTrackingMode.FOLLOW_NORTH
                val statusBarPx = remember(context) {
                    val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
                    if (resId > 0) context.resources.getDimensionPixelSize(resId) else (context.resources.displayMetrics.density * 36f).toInt()
                }
                val (_, locateBtnTopPx) = computeCompassAnd3dTopMarginsPx(
                    followMode = false,
                    isTrainNav = false,
                    navTopInsetPx = 0,
                    topOverlayInsetPx = activeTopOverlayInsetPx,
                    statusBarInsetPx = statusBarPx,
                    density = context.resources.displayMetrics.density
                )
                val locateBtnTopDp = with(localDensity) { locateBtnTopPx.toDp() }
                Surface(
                    onClick = {
                        if (hasLocationPermission) {
                            val nextMode = nextMapLocationTrackingMode(mapLocationTrackingMode)
                            mapLocationTrackingMode = nextMode
                            recenterRequest++
                            if (nextMode == MapLocationTrackingMode.FOLLOW_HEADING) {
                                Toast.makeText(context, "向いている方向を上にして追従します", Toast.LENGTH_SHORT).show()
                            } else if (isHeadingMode) {
                                Toast.makeText(context, "北を上にして現在地を追従します", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            permissionLauncher.launch(locationPermissions)
                        }
                    },
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = if (isHeadingMode) cs.primary else cs.surface,
                    border = when {
                        isHeadingMode -> null
                        isFollowNorth -> BorderStroke(1.5.dp, cs.primary)
                        else -> BorderStroke(1.dp, cs.primary.copy(alpha = 0.25f))
                    },
                    shadowElevation = 6.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = locateBtnTopDp, end = 14.dp)
                        .size(44.dp)
                        .zIndex(11f)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isHeadingMode) {
                            HeadingUpArrowIcon(color = cs.onPrimary, modifier = Modifier.size(20.dp))
                        } else {
                            MyLocationIcon(
                                color = if (isFollowNorth) cs.primary else cs.onSurfaceVariant,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                    }
                }
            }
            var cachedDestPoint by remember { mutableStateOf<Pair<Double, Double>?>(null) }
            if (destinationPoint != null) cachedDestPoint = destinationPoint
            AnimatedVisibility(
                visible = showDestCard,
                enter = fadeIn(tween(180)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                cachedDestPoint?.let { point ->
                    val isDestStationOrBusStop = remember(destinationTitle, destinationCategoryLabel, destinationStation, destinationDistance) {
                        val cat = destinationCategoryLabel ?: ""
                        cat.contains("駅") || cat.contains("バス停") ||
                            (destinationStation != null &&
                                (destinationDistance ?: Int.MAX_VALUE) <= 120 &&
                                destinationTitle.removeSuffix("駅").trim() == destinationStation?.name?.removeSuffix("駅")?.trim())
                    }
                    DestinationWithOriginCard(
                        point = point,
                        title = destinationTitle,
                        categoryLabel = destinationCategoryLabel,
                        iconEmoji = destinationIconEmoji,
                        originWaypoint = routeOriginWaypoint,
                        onSelectOriginClick = { stationSelectTarget = "card_origin" },
                        onResetOriginToCurrentLocation = {
                            routeOriginWaypoint = null
                            cachedTransitRoutes = null
                        },
                        onQuickSelectFavoriteOrigin = { fav ->
                            routeOriginWaypoint = RouteWaypoint(
                                name = fav.name,
                                lat = fav.lat,
                                lon = fav.lon,
                                stationId = fav.stationId
                            )
                            cachedTransitRoutes = null
                        },
                        currentLocationDistanceMeters = destinationCurrentDistance,
                        currentLocationDurationMinutes = destinationCurrentDuration,
                        currentLocationBicycleDurationMinutes = destinationBicycleDuration,
                        currentLocationTransitDurationMinutes = destinationTransitDuration,
                        selectedTravelMode = selectedTravelMode,
                        onTravelModeChange = { selectedTravelMode = it },
                        nearestStation = destinationStation,
                        nearestDistanceMeters = destinationDistance,
                        isSearching = isSearchingForDestination,
                        targetTime = routeTargetTime,
                        timeType = routeTimeType,
                        onTimeChanged = { newTime, newType ->
                            routeTargetTime = newTime
                            routeTimeType = newType
                            cachedTransitRoutes = null
                        },
                        avoidPaidTrains = avoidPaidTrains,
                        onAvoidPaidTrainsChanged = { newValue ->
                            avoidPaidTrains = newValue
                            cachedTransitRoutes = null
                        },
                        onStartNavigation = { handleDestinationSearch(true) },
                        onViewRoute = { handleDestinationSearch(false) },
                        onOpenTimetable = if (isDestStationOrBusStop) {
                            {
                                val st = destinationStation
                                val isCloseMatch = st != null && (destinationDistance ?: Int.MAX_VALUE) <= 120
                                val isBus = destinationCategoryLabel?.contains("バス") == true || st?.id?.startsWith("bus_") == true
                                val stId = if (isCloseMatch) st!!.id else ""
                                val stName = if (isCloseMatch) st!!.name else destinationTitle
                                val stLat = if (isCloseMatch) st!!.lat else point.first
                                val stLon = if (isCloseMatch) st!!.lon else point.second
                                transitSearchJob?.cancel()
                                cachedTransitRoutes = null
                                destinationPoint = null
                                destinationStation = null
                                destinationDistance = null
                                destinationNearbyPlaces = emptyList()
                                destinationCurrentDistance = null
                                destinationCurrentDuration = null
                                destinationBicycleDuration = null
                                destinationTransitDuration = null
                                candidateItineraries = null
                                selectedStation = SelectedStation(
                                    id = stId,
                                    name = stName,
                                    lat = stLat,
                                    lon = stLon,
                                    kind = if (isBus) "bus" else "rail"
                                )
                            }
                        } else null,
                        nearbyPlaces = destinationNearbyPlaces,
                        onSelectNearbyPlace = { res ->
                            val p = res.place
                            val newPoint = Pair(p.lat, p.lon)
                            destinationPoint = newPoint
                            destinationTitle = p.name
                            destinationCategoryLabel = if (p.detail.isNotBlank()) "${p.category.label} · ${p.detail}" else p.category.label
                            destinationIconEmoji = p.category.iconEmoji
                            focusMapOnPoint(newPoint, preserveZoom = false)
                            cachedTransitRoutes = null
                            val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                            if (curLoc != null) {
                                val directDist = calcDistanceMeters(curLoc.first, curLoc.second, p.lat, p.lon)
                                val estDist = (directDist * 1.22).toInt().coerceAtLeast(directDist)
                                destinationCurrentDistance = estDist
                                destinationCurrentDuration = walkDurationMinutes(estDist)
                                destinationBicycleDuration = bicycleDurationMinutes(estDist)
                                selectedTravelMode = if (directDist > 2000) TravelMode.TRANSIT else TravelMode.WALK
                            }
                        },
                        onClose = {
                            transitSearchJob?.cancel()
                            cachedTransitRoutes = null
                            destinationPoint = null
                            destinationStation = null
                            destinationDistance = null
                            destinationNearbyPlaces = emptyList()
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            destinationTransitDuration = null
                            candidateItineraries = null
                            routeOriginWaypoint = null
                            selectedTravelMode = TravelMode.WALK
                            targetCameraPoint = null
                        },
                        modifier = Modifier.onSizeChanged { destCardHeightPx = it.height }
                    )
                }
            }

            var cachedCrossing by remember { mutableStateOf<LevelCrossingItem?>(null) }
            if (selectedCrossing != null) cachedCrossing = selectedCrossing
            AnimatedVisibility(
                visible = showCrossingCard,
                enter = fadeIn(tween(180)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                cachedCrossing?.let { crossing ->
                    CrossingDetailCard(
                        crossing = crossing,
                        onStartNavWalk = {
                            selectedTravelMode = TravelMode.WALK
                            destinationPoint = Pair(crossing.lat, crossing.lon)
                            destinationTitle = crossing.name
                            handleDestinationSearch(true)
                            selectedCrossing = null
                        },
                        onStartNavBike = {
                            selectedTravelMode = TravelMode.BICYCLE
                            destinationPoint = Pair(crossing.lat, crossing.lon)
                            destinationTitle = crossing.name
                            handleDestinationSearch(true)
                            selectedCrossing = null
                        },
                        onSaveMemo = { memo ->
                            CrossingRepository.saveMemo(context, crossing.id, memo)
                            selectedCrossing = crossing.copy(memo = memo)
                            refreshCrossingsTrigger++
                        },
                        onClose = {
                            selectedCrossing = null
                            targetCameraPoint = null
                        },
                        modifier = Modifier.onSizeChanged { crossingCardHeightPx = it.height }
                    )
                }
            }
            // 趣味モード: タップしたJR東日本リアルタイム列車の詳細カード
            var cachedRealtimeTrain by remember { mutableStateOf<JrEastRealtimeManager.RealtimeJrTrain?>(null) }
            if (selectedRealtimeTrain != null) cachedRealtimeTrain = selectedRealtimeTrain
            AnimatedVisibility(
                visible = showTrainCard,
                enter = fadeIn(tween(180)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 3 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(12f)
            ) {
                cachedRealtimeTrain?.let { train ->
                    RealtimeJrTrainDetailCard(
                        train = train,
                        onClose = {
                            selectedRealtimeTrain = null
                            targetCameraPoint = null
                        },
                        modifier = Modifier.onSizeChanged { trainCardHeightPx = it.height }
                    )
                }
            }
            // タップした西東京バス リアルタイム車両の詳細カード（電車カード統一デザイン＋西東京バス正面アイコン）
            var cachedRealtimeBus by remember { mutableStateOf<NishiTokyoBusRealtimeManager.RealtimeBusVehicle?>(null) }
            if (selectedRealtimeBus != null) cachedRealtimeBus = selectedRealtimeBus
            AnimatedVisibility(
                visible = showBusCard,
                enter = fadeIn(tween(180)) + slideInVertically(tween(210, easing = FastOutSlowInEasing)) { it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 3 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .zIndex(12f)
            ) {
                cachedRealtimeBus?.let { bus ->
                    RealtimeNishiTokyoBusDetailCard(
                        bus = bus,
                        onOpenNextStopTimetable = {
                            val stopName = bus.nextStopName
                            val lat = bus.lat
                            val lon = bus.lon
                            selectedRealtimeBus = null
                            if (stopName.isNotBlank()) {
                                selectedStation = SelectedStation("", stopName, lat, lon, "bus")
                            }
                        },
                        onFocusBus = {
                            focusMapOnPoint(Pair(bus.lat, bus.lon), preserveZoom = true)
                        },
                        onClose = {
                            selectedRealtimeBus = null
                            targetCameraPoint = null
                        },
                        modifier = Modifier.onSizeChanged { busCardHeightPx = it.height }
                    )
                }
            }

            // 撮影構図ファインダー枠（趣味モード）
            if (preferences.hobbyCrossingMode && preferences.hobbyCompositionGrid && !showSettings && !showPlaceSearch && !showTripPlanner) {
                CompositionGridOverlay()
            }
            if (showMapDisplayFilterDialog) {
                MapRealtimeFilterDialog(
                    preferences = preferences,
                    onUpdatePreferences = { settings.update(it) },
                    onDismiss = { showMapDisplayFilterDialog = false }
                )
            }
            if (showServiceStatusBoard) {
                MetroServiceStatusBoardDialog(
                    onDismiss = { showServiceStatusBoard = false },
                    onFocusMap = { lat, lon, label ->
                        showServiceStatusBoard = false
                        targetCameraPoint = Pair(lat, lon)
                        Toast.makeText(context, "${label}周辺を表示します", Toast.LENGTH_SHORT).show()
                    },
                    onSearchDetour = { lineHint ->
                        showServiceStatusBoard = false
                        searchLocation = if (hasLocationPermission) lastKnownLatLon(context) else null
                        placeSearchInitialQuery = ""
                        showPlaceSearch = true
                        Toast.makeText(context, "${lineHint}以外の迂回先を検索してください", Toast.LENGTH_SHORT).show()
                    },
                    standardApiKey = preferences.odptApiKey.ifBlank { null },
                    challengeApiKey = preferences.odptChallengeApiKey.ifBlank { null }
                )
            }

            if (showCommuteHub) {
                val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                DailyCommuteHubDialog(
                    placeSearcher = placeSearcher,
                    timetableDb = timetable,
                    currentLocation = curLoc,
                    onGoHome = { pin -> launchSpotRoute(pin, TravelMode.TRANSIT, autoStartNav = false) },
                    onGoWork = { pin -> launchSpotRoute(pin, TravelMode.TRANSIT, autoStartNav = false) },
                    onOpenStationTimetable = { st ->
                        selectedStation = SelectedStation(st.id, st.name, st.lat, st.lon, st.kind)
                        targetCameraPoint = Pair(st.lat, st.lon)
                    },
                    onPinsChanged = { dailyPinsVersion++ },
                    onDismiss = { showCommuteHub = false }
                )
            }

            if (showOfflineToolkit) {
                val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                OfflineToolkitDialog(
                    currentLocation = curLoc,
                    poiDb = poiDb?.db,
                    timetableDb = timetable?.db,
                    onNavigateToSpot = { spot, mode ->
                        showOfflineToolkit = false
                        launchSpotRoute(spot, mode, autoStartNav = false)
                    },
                    onClose = { showOfflineToolkit = false }
                )
            }

            if (showEmergencyGuide) {
                val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                OfflineEmergencyDialog(
                    placeSearcher = placeSearcher,
                    currentLocation = curLoc,
                    onNavigateWalkTo = { place ->
                        launchSpotRoute(
                            SavedSpotPin(place.name, place.lat, place.lon, place.detail),
                            TravelMode.WALK,
                            autoStartNav = true
                        )
                    },
                    onDismiss = { showEmergencyGuide = false }
                )
            }

            if (showConquestDialog) {
                val curLoc = if (hasLocationPermission) lastKnownLatLon(context) else null
                ConquestTrackerDialog(
                    currentLocation = curLoc,
                    onSummaryChanged = { conquestVersion++ },
                    onDismiss = { showConquestDialog = false }
                )
            }

            AnimatedVisibility(
                visible = showPlaceSearch && !navMode && !showSettings,
                enter = fadeIn(tween(170)) + slideInVertically(tween(190, easing = FastOutSlowInEasing)) { it / 20 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(150, easing = FastOutSlowInEasing)) { it / 20 },
                modifier = Modifier.zIndex(20f)
            ) {
                PlaceSearchScreen(
                    searcher = placeSearcher,
                    currentLocation = searchLocation,
                    initialQuery = placeSearchInitialQuery,
                    aiFuzzyEnabled = preferences.aiFuzzySearchEnabled,
                    geminiApiKey = preferences.geminiApiKey,
                    onUpdateAiConfig = { enabled, apiKey ->
                        settings.update(
                            preferences.copy(
                                aiFuzzySearchEnabled = enabled,
                                geminiApiKey = apiKey
                            )
                        )
                    },
                    onSelectPlace = { res ->
                        showPlaceSearch = false
                        selectedStation = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        candidateItineraries = null
                        selectedCrossing = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        routeOriginWaypoint = null
                        routeViaWaypoints = emptyList()
                        val p = res.place
                        val point = Pair(p.lat, p.lon)
                        destinationPoint = point
                        destinationTitle = p.name
                        destinationCategoryLabel = if (p.detail.isNotBlank()) "${p.category.label} · ${p.detail}" else p.category.label
                        destinationIconEmoji = p.category.iconEmoji
                        destinationNearbyPlaces = emptyList()
                        destinationCurrentDistance = res.distanceMeters
                        destinationCurrentDuration = res.durationMinutes
                        destinationBicycleDuration = res.distanceMeters?.let { bicycleDurationMinutes(it) }
                        destinationTransitDuration = null
                        routeTargetTime = LocalDateTime.now()
                        routeTimeType = TimeTargetType.DEPART
                        focusMapOnPoint(point, preserveZoom = false)
                        val curLoc = searchLocation
                        val initialDirectDist = curLoc?.let { calcDistanceMeters(it.first, it.second, p.lat, p.lon) }
                        val initialCheckDist = res.distanceMeters ?: initialDirectDist ?: 0
                        selectedTravelMode = if (initialCheckDist > 2000) TravelMode.TRANSIT else TravelMode.WALK
                        if (curLoc != null) {
                            val directDist = initialDirectDist!!
                            if (res.distanceMeters == null) {
                                val estDist = (directDist * 1.22).toInt().coerceAtLeast(directDist)
                                destinationCurrentDistance = estDist
                                destinationCurrentDuration = walkDurationMinutes(estDist)
                                destinationBicycleDuration = bicycleDurationMinutes(estDist)
                            }
                            // 2.5km以内の近距離のみ道路グラフで徒歩距離を精密化し、検索直後の乗換検索とのメモリ競合(OOM)を防ぐ
                            if (directDist <= 2500) {
                                scope.launch(Dispatchers.Default) {
                                    try {
                                        val router = roadRouter ?: runCatching { RoadRouter.open(context) }.getOrNull()
                                        val roadWalk = router?.route(curLoc.first, curLoc.second, p.lat, p.lon, TravelMode.WALK)
                                        withContext(Dispatchers.Main) {
                                            if (destinationPoint == point && roadWalk != null && roadWalk.isRoadBased) {
                                                destinationCurrentDistance = roadWalk.distanceMeters
                                                destinationCurrentDuration = roadWalk.durationMinutes
                                                destinationBicycleDuration = bicycleDurationMinutes(roadWalk.distanceMeters)
                                            }
                                        }
                                    } catch (e: Throwable) {
                                        android.util.Log.e("MainActivity", "onSelectPlace road calculation failed", e)
                                    }
                                }
                            }
                            cachedTransitRoutes = null
                            transitSearchJob?.cancel()
                            transitSearchJob = null
                            destinationTransitDuration = null
                        }
                        scope.launch(Dispatchers.Default) {
                            val activeSearcher = ensureSearcher()
                            val revInfo = OfflineReverseGeocoder.describeLocationOffline(
                                lat = p.lat,
                                lon = p.lon,
                                poiDb = poiDb,
                                searcher = activeSearcher
                            )
                            withContext(Dispatchers.Main) {
                                if (destinationPoint == point) {
                                    destinationStation = revInfo.nearestStation
                                    destinationDistance = revInfo.nearestStationDistanceMeters
                                    destinationNearbyPlaces = revInfo.nearbyPlaces.filter { it.place.name != p.name }
                                }
                            }
                        }
                    },
                    onOpenSavedItinerary = { saved ->
                        showPlaceSearch = false
                        selectedStation = null
                        selectedCrossing = null
                        val firstLeg = saved.itinerary.legs.firstOrNull()
                        val lastLeg = saved.itinerary.legs.lastOrNull()
                        val origCoord = firstLeg?.path?.firstOrNull() ?: firstLeg?.stopCoords?.firstOrNull()
                        val destCoord = lastLeg?.path?.lastOrNull() ?: lastLeg?.stopCoords?.lastOrNull()
                        if (origCoord != null) {
                            routeOriginWaypoint = RouteWaypoint(saved.originName, origCoord.first, origCoord.second)
                        }
                        if (destCoord != null) {
                            routeDestWaypoint = RouteWaypoint(saved.destName, destCoord.first, destCoord.second)
                            destinationPoint = destCoord
                            destinationTitle = saved.destName
                        }
                        candidateItineraries = listOf(saved.itinerary)
                        selectedItinerary = saved.itinerary
                        isTransitRoutePanelOpen = true
                    },
                    onOpenTripPlanner = {
                        showPlaceSearch = false
                        showTripPlanner = true
                    },
                    onClose = { showPlaceSearch = false }
                )
            }
            AnimatedVisibility(
                visible = showTripPlanner && !navMode && !showSettings,
                enter = fadeIn(tween(180)) + slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 6 },
                exit = fadeOut(tween(140)) + slideOutHorizontally(tween(170, easing = FastOutSlowInEasing)) { it / 6 },
                modifier = Modifier.zIndex(22f)
            ) {
                val tripCurLoc = if (hasLocationPermission) lastKnownLatLon(context) else searchLocation
                OfflineTripPlannerScreen(
                    placeSearcher = placeSearcher,
                    poiDb = poiDb,
                    ensureRouteSearcher = { ensureSearcher() },
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    currentLocation = tripCurLoc,
                    geminiApiKey = preferences.geminiApiKey,
                    onNavigateLeg = { leg ->
                        showTripPlanner = false
                        showPlaceSearch = false
                        selectedStation = null
                        selectedCrossing = null
                        selectedRealtimeTrain = null
                        selectedRealtimeBus = null
                        selectedItinerary = null
                        candidateItineraries = null
                        cachedTransitRoutes = null
                        val destPt = Pair(leg.toLat, leg.toLon)
                        routeOriginWaypoint = RouteWaypoint(
                            name = leg.fromName,
                            lat = leg.fromLat,
                            lon = leg.fromLon
                        )
                        routeViaWaypoints = emptyList()
                        destinationPoint = destPt
                        destinationTitle = leg.toName
                        destinationCategoryLabel = leg.summaryLine
                        destinationIconEmoji = "🗓️"
                        selectedTravelMode = leg.travelMode
                        avoidPaidTrains = leg.avoidPaidTrains
                        val parts = leg.departureTime.split(":")
                        val targetDt = if (parts.size == 2) {
                            val h = parts[0].toIntOrNull()
                            val m = parts[1].toIntOrNull()
                            if (h != null && m != null) {
                                LocalDateTime.now().withHour(h.coerceIn(0, 23)).withMinute(m.coerceIn(0, 59)).withSecond(0)
                            } else LocalDateTime.now()
                        } else LocalDateTime.now()
                        routeTargetTime = targetDt
                        routeTimeType = TimeTargetType.DEPART
                        targetCameraPoint = destPt
                        handleDestinationSearch(false)
                    },
                    onClose = { showTripPlanner = false }
                )
            }
            AnimatedVisibility(
                visible = (selectedItinerary != null || isTransitRoutePanelOpen) && !navMode && !showSettings,
                enter = fadeIn(tween(180)) + slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it / 3 },
                exit = fadeOut(tween(130)) + slideOutVertically(tween(160, easing = FastOutSlowInEasing)) { it / 3 },
                modifier = Modifier.align(Alignment.BottomCenter)
            ) {
                val originWp = routeOriginWaypoint
                val destWp = routeDestWaypoint
                val vias = routeViaWaypoints

                val recalculateRoutes: (RouteWaypoint, List<RouteWaypoint>, RouteWaypoint, LocalDateTime, TimeTargetType, Boolean, SortMode) -> Unit = { o, v, d, tTime, tType, avoidPaid, sMode ->
                    val activeSearcher = ensureSearcher()
                    if (activeSearcher != null) {
                        transitSearchJob?.cancel()
                        isSearchingForDestination = true
                        transitSearchJob = scope.launch(Dispatchers.Default) {
                            val routes = activeSearcher.findRoutesWithWaypoints(
                                waypoints = listOf(o) + v + listOf(d),
                                now = tTime,
                                timeType = tType,
                                roadRouter = roadRouter,
                                railRouter = railRouter,
                                avoidPaidTrains = avoidPaid,
                                sortMode = sMode
                            )
                            withContext(Dispatchers.Main) {
                                isSearchingForDestination = false
                                if (routes.isNotEmpty()) {
                                    candidateItineraries = routes
                                    val first = routes.first()
                                    selectedItinerary = first
                                    if (first.isNextDayFirstTrain) {
                                        routeTargetTime = first.departure
                                    }
                                } else {
                                    candidateItineraries = emptyList()
                                    selectedItinerary = null
                                    showNoTransitDialog = true
                                }
                            }
                        }
                    }
                }

                val isBikeRoutePreview = selectedItinerary?.let { itin ->
                    itin.routeKey.startsWith("bike_direct") || itin.legs.any { it.lineName == "自転車" }
                } ?: (selectedTravelMode == TravelMode.BICYCLE && isSearchingForDestination)

                if (isBikeRoutePreview) {
                    BicycleRoutePreviewPanel(
                        itin = selectedItinerary,
                        candidates = candidateItineraries,
                        onSelectCandidate = { selectedItinerary = it },
                        originName = originWp?.name ?: "現在地",
                        destName = destWp?.name ?: destinationTitle,
                        isSearching = isSearchingForDestination,
                        onClose = {
                            selectedItinerary = null
                            candidateItineraries = null
                            isTransitRoutePanelOpen = false
                        },
                        modifier = Modifier,
                        navigating = selectedItinerary != null && NavigationState.active && NavigationState.itinerary === selectedItinerary,
                        onStartNavigation = selectedItinerary?.let { itin -> { startNavigation(itin, TravelMode.BICYCLE) } },
                        onStopNavigation = {
                            NavigationController.stop(context)
                            transitSearchJob?.cancel()
                            cachedTransitRoutes = null
                            destinationPoint = null
                            destinationStation = null
                            destinationDistance = null
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            destinationTransitDuration = null
                            candidateItineraries = null
                            targetCameraPoint = null
                            isTransitRoutePanelOpen = false
                        },
                        roadRouter = roadRouter,
                        poiDb = poiDb?.db
                    )
                } else {
                    RouteDetailPanel(
                        itin = selectedItinerary,
                        candidates = candidateItineraries,
                        onSelectCandidate = { selectedItinerary = it },
                        originName = originWp?.name ?: "出発地",
                        destName = destWp?.name ?: destinationTitle,
                        viaNames = vias.map { it.name },
                        targetTime = routeTargetTime,
                        timeType = routeTimeType,
                        avoidPaidTrains = avoidPaidTrains,
                        onAvoidPaidTrainsChanged = { newAvoid ->
                            avoidPaidTrains = newAvoid
                            cachedTransitRoutes = null
                            if (originWp != null && destWp != null) {
                                recalculateRoutes(originWp, vias, destWp, routeTargetTime, routeTimeType, newAvoid, routeSortMode)
                            }
                        },
                        sortMode = routeSortMode,
                        onSortModeChanged = { newMode ->
                            routeSortMode = newMode
                            val curPool = candidateItineraries.orEmpty()
                            if (vias.isNotEmpty() && originWp != null && destWp != null) {
                                cachedTransitRoutes = null
                                recalculateRoutes(originWp, vias, destWp, routeTargetTime, routeTimeType, avoidPaidTrains, newMode)
                            } else if (curPool.isNotEmpty()) {
                                val reordered = RouteSearcher.selectDiverseCandidates(curPool, newMode, maxCount = 5)
                                if (reordered.isNotEmpty()) {
                                    candidateItineraries = reordered
                                    selectedItinerary = reordered.first()
                                }
                            }
                        },
                        isSearching = isSearchingForDestination,
                        onTimeChanged = { newTime, newType ->
                            routeTargetTime = newTime
                            routeTimeType = newType
                            cachedTransitRoutes = null
                            if (originWp != null && destWp != null) {
                                recalculateRoutes(originWp, vias, destWp, newTime, newType, avoidPaidTrains, routeSortMode)
                            }
                        },
                        onSearchTomorrowMorning = {
                            val baseDate = if (routeTargetTime.hour < 4) routeTargetTime.toLocalDate() else routeTargetTime.toLocalDate().plusDays(1)
                            val nextMorning = baseDate.atTime(6, 0)
                            routeTargetTime = nextMorning
                            routeTimeType = TimeTargetType.DEPART
                            cachedTransitRoutes = null
                            if (originWp != null && destWp != null) {
                                recalculateRoutes(originWp, vias, destWp, nextMorning, TimeTargetType.DEPART, avoidPaidTrains, routeSortMode)
                            }
                        },
                        onSwapOriginDest = if (originWp != null && destWp != null) {
                            {
                                val newOrig = destWp
                                val newDest = originWp
                                val newVias = vias.reversed()
                                routeOriginWaypoint = newOrig
                                routeDestWaypoint = newDest
                                routeViaWaypoints = newVias
                                cachedTransitRoutes = null
                                recalculateRoutes(newOrig, newVias, newDest, routeTargetTime, routeTimeType, avoidPaidTrains, routeSortMode)
                            }
                        } else null,
                        onAddVia = if (vias.size < 2) {
                            { stationSelectTarget = "via_add" }
                        } else null,
                        onRemoveVia = { removeIdx ->
                            if (originWp != null && destWp != null) {
                                val newVias = vias.filterIndexed { i, _ -> i != removeIdx }
                                routeViaWaypoints = newVias
                                cachedTransitRoutes = null
                                recalculateRoutes(originWp, newVias, destWp, routeTargetTime, routeTimeType, avoidPaidTrains, routeSortMode)
                            }
                        },
                        onClickOrigin = { stationSelectTarget = "origin" },
                        onClickDest = { stationSelectTarget = "dest" },
                        onClickVia = { editIdx -> stationSelectTarget = "via_edit_$editIdx" },
                        onBackToResults = {
                            selectedItinerary = null
                            candidateItineraries = null
                            isTransitRoutePanelOpen = false
                        },
                        onClose = {
                            selectedItinerary = null
                            candidateItineraries = null
                            isTransitRoutePanelOpen = false
                        },
                        modifier = Modifier,
                        navigating = selectedItinerary != null && NavigationState.active && NavigationState.itinerary === selectedItinerary,
                        onStartNavigation = selectedItinerary?.let { itin -> { startNavigation(itin, selectedTravelMode) } },
                        onStopNavigation = {
                            NavigationController.stop(context)
                            transitSearchJob?.cancel()
                            cachedTransitRoutes = null
                            destinationPoint = null
                            destinationStation = null
                            destinationDistance = null
                            destinationCurrentDistance = null
                            destinationCurrentDuration = null
                            destinationBicycleDuration = null
                            destinationTransitDuration = null
                            candidateItineraries = null
                            targetCameraPoint = null
                            isTransitRoutePanelOpen = false
                        }
                    )
                }
            }

            stationSelectTarget?.let { target ->
                val activeSearcher = ensureSearcher()
                val curLoc = lastKnownLatLon(context)
                val curLocStation = curLoc?.let { activeSearcher?.nearestStation(it.first, it.second) }
                val dialogTitle = when {
                    target == "origin" || target == "card_origin" -> "出発地を選択"
                    target == "dest" -> "目的地を選択"
                    target == "via_add" -> "経由地を追加"
                    target.startsWith("via_edit_") -> "経由地を変更"
                    else -> "駅を選択"
                }
                StationSelectDialog(
                    title = dialogTitle,
                    onSearch = { q -> activeSearcher?.searchStations(q) ?: emptyList() },
                    currentLocationStation = curLocStation,
                    allowCurrentLocationOption = (target == "origin" || target == "card_origin"),
                    onSelectCurrentLocation = {
                        routeOriginWaypoint = null
                        cachedTransitRoutes = null
                        stationSelectTarget = null
                    },
                    onSelectStation = { st ->
                        val selectedWp = RouteWaypoint(name = st.name, lat = st.lat, lon = st.lon, stationId = st.id)
                        if (target == "card_origin") {
                            routeOriginWaypoint = selectedWp
                            cachedTransitRoutes = null
                            stationSelectTarget = null
                            return@StationSelectDialog
                        }
                        val orig = routeOriginWaypoint ?: curLocStation?.let { RouteWaypoint(it.name, it.lat, it.lon, it.id) }
                        val dest = routeDestWaypoint ?: destinationStation?.let { RouteWaypoint(it.name, it.lat, it.lon, it.id) }
                        val vias = routeViaWaypoints

                        val runRecalc: (RouteWaypoint, List<RouteWaypoint>, RouteWaypoint) -> Unit = { o, v, d ->
                            if (activeSearcher != null) {
                                transitSearchJob?.cancel()
                                isSearchingForDestination = true
                                transitSearchJob = scope.launch(Dispatchers.Default) {
                                    val routes = activeSearcher.findRoutesWithWaypoints(
                                        waypoints = listOf(o) + v + listOf(d),
                                        now = routeTargetTime,
                                        timeType = routeTimeType,
                                        roadRouter = roadRouter,
                                        railRouter = railRouter,
                                        avoidPaidTrains = avoidPaidTrains,
                                        sortMode = routeSortMode
                                    )
                                    withContext(Dispatchers.Main) {
                                        isSearchingForDestination = false
                                        if (routes.isNotEmpty()) {
                                            candidateItineraries = routes
                                            val first = routes.first()
                                            selectedItinerary = first
                                            if (first.isNextDayFirstTrain) {
                                                routeTargetTime = first.departure
                                            }
                                        } else {
                                            Toast.makeText(context, "指定された区間の経路が見つかりませんでした", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }

                        when {
                            target == "origin" -> {
                                routeOriginWaypoint = selectedWp
                                if (dest != null) runRecalc(selectedWp, vias, dest)
                            }
                            target == "dest" -> {
                                routeDestWaypoint = selectedWp
                                if (orig != null) runRecalc(orig, vias, selectedWp)
                            }
                            target == "via_add" -> {
                                val newVias = vias + selectedWp
                                routeViaWaypoints = newVias
                                if (orig != null && dest != null) runRecalc(orig, newVias, dest)
                            }
                            target.startsWith("via_edit_") -> {
                                val idx = target.removePrefix("via_edit_").toIntOrNull() ?: 0
                                val newVias = vias.toMutableList().also { if (idx in it.indices) it[idx] = selectedWp }
                                routeViaWaypoints = newVias
                                if (orig != null && dest != null) runRecalc(orig, newVias, dest)
                            }
                        }
                        stationSelectTarget = null
                    },
                    onDismiss = { stationSelectTarget = null }
                )
            }
            AnimatedVisibility(
                visible = navMode && !showSettings,
                enter = fadeIn(tween(220)),
                exit = fadeOut(tween(160)),
                modifier = Modifier.zIndex(18f)
            ) {
                NavigationOverlay(
                    guidance = NavigationState.guidance,
                    location = NavigationState.location,
                    mapBearing = mapBearing,
                    followLost = followLost,
                    onRecenter = { recenterRequest++ },
                    nearbyCrossing = nearbyCrossingAlert,
                    lcdTestMode = preferences.lcdTestMode,
                    lcdIntroAnimationEnabled = preferences.lcdIntroAnimationEnabled,
                    onViewportMetricsChanged = { topPx, bottomPx, effectiveLoc, isTrainLcd ->
                        navTopInsetPx = topPx
                        navBottomInsetPx = bottomPx
                        navEffectiveLocation = effectiveLoc
                        isTrainLcdNav = isTrainLcd
                    },
                    onOpenRecovery = { showNavRecoveryDialog = true },
                    onStop = {
                        showNavRecoveryDialog = false
                        NavigationController.stop(context)
                        LcdTestController.reset()
                        transitSearchJob?.cancel()
                        cachedTransitRoutes = null
                        selectedItinerary = null
                        isTransitRoutePanelOpen = false
                        routeOriginWaypoint = null
                        routeViaWaypoints = emptyList()
                        destinationPoint = null
                        destinationStation = null
                        destinationDistance = null
                        destinationCurrentDistance = null
                        destinationCurrentDuration = null
                        destinationBicycleDuration = null
                        destinationTransitDuration = null
                        candidateItineraries = null
                        targetCameraPoint = null
                    }
                )
            }
            if (showNavRecoveryDialog && navMode) {
                NavRecoveryDialog(
                    currentItinerary = NavigationState.itinerary,
                    currentLocation = NavigationState.location,
                    fallbackLatLon = if (hasLocationPermission) lastKnownLatLon(context) else null,
                    destinationWaypoint = routeDestWaypoint,
                    avoidPaidTrains = avoidPaidTrains,
                    searcher = ensureSearcher(),
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    onSwitchItinerary = { newItin ->
                        showNavRecoveryDialog = false
                        selectedItinerary = newItin
                        candidateItineraries = listOf(newItin)
                        startNavigation(newItin, TravelMode.TRANSIT)
                        Toast.makeText(
                            context,
                            "新しいルートへ切り替えました（${hm(newItin.arrival)}着予定）",
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    onDismiss = { showNavRecoveryDialog = false }
                )
            }
            AnimatedVisibility(
                visible = showSettings,
                enter = fadeIn(tween(180)) + slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { it / 5 },
                exit = fadeOut(tween(140)) + slideOutHorizontally(tween(170, easing = FastOutSlowInEasing)) { it / 5 },
                modifier = Modifier
                    .fillMaxSize()
                    .zIndex(25f)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        shadowElevation = 3.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .statusBarsPadding()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            IconButton(onClick = { showSettings = false }) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                    contentDescription = "戻る",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = "設定",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        SettingsScreen(
                            preferences = preferences,
                            onChange = settings::update,
                            dataNote = dataNote,
                            onMapUpdated = { mapReloadKey++ },
                            onStartDemoNavigation = { demoItin ->
                                settings.update(preferences.copy(lcdTestMode = true))
                                showSettings = false
                                selectedItinerary = demoItin
                                selectedTravelMode = TravelMode.TRANSIT
                                NavigationController.start(context, demoItin, TravelMode.TRANSIT)
                                demoItin.legs.firstOrNull()?.stopCoords?.firstOrNull()?.let { pt ->
                                    targetCameraPoint = pt
                                }
                            },
                            onShowOnboarding = onShowOnboarding
                        )
                    }
                }
            }

            if (showCrossingListDialog) {
                val curLoc = remember { lastKnownLatLon(context) }
                NearbyCrossingsDialog(
                    poiDatabase = poiDb,
                    userLocation = curLoc,
                    timetableDb = timetable?.db,
                    onSelectCrossing = { item ->
                        showCrossingListDialog = false
                        selectedStation = null
                        selectedItinerary = null
                        destinationPoint = null
                        targetCameraPoint = Pair(item.lat, item.lon)
                        selectedCrossing = item
                        refreshCrossingsTrigger++
                    },
                    onDismiss = {
                        showCrossingListDialog = false
                        refreshCrossingsTrigger++
                    }
                )
            }
        }
    }

    selectedStation?.let { station ->
        val onDismissTimetable = remember { { selectedStation = null } }
        val onIncrementReloadKey = remember { { mapReloadKey++; Unit } }
        val onNavigateToStation = remember(station) {
            {
                scope.launch(Dispatchers.Default) {
                    val activeSearcher = ensureSearcher()
                    val stEntry = activeSearcher?.searchStations(station.name)?.firstOrNull { it.id == station.id || it.name == station.name }
                        ?: activeSearcher?.searchStations(station.name)?.firstOrNull()
                    val finalLat = if (station.lat != 0.0) station.lat else (stEntry?.lat ?: 35.68)
                    val finalLon = if (station.lon != 0.0) station.lon else (stEntry?.lon ?: 139.76)
                    val targetPoint = Pair(finalLat, finalLon)

                    withContext(Dispatchers.Main) {
                        selectedStation = null
                        destinationPoint = targetPoint
                        destinationTitle = station.name
                        destinationCategoryLabel = "駅"
                        destinationIconEmoji = "🚉"
                        destinationStation = stEntry
                        selectedTravelMode = TravelMode.TRANSIT
                        routeTargetTime = LocalDateTime.now()
                        routeTimeType = TimeTargetType.DEPART
                        cachedTransitRoutes = null
                        targetCameraPoint = targetPoint
                        handleDestinationSearch(false)
                    }
                }
                Unit
            }
        }
        StationTimetableOverlay(
            station = station,
            timetable = timetable,
            mapReloadKey = mapReloadKey,
            onIncrementReloadKey = onIncrementReloadKey,
            onNavigateToStation = onNavigateToStation,
            onDismiss = onDismissTimetable
        )
    }

    if (showNoTransitDialog) {
        AlertDialog(
            onDismissRequest = { showNoTransitDialog = false },
            title = {
                Text(
                    text = "運行便が見つかりません",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "指定された時間帯（深夜・終電後など）には運行している電車・バスがありませんでした。",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "翌朝の始発時刻で検索するか、日時を変更してください。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showNoTransitDialog = false
                        val baseDate = if (routeTargetTime.hour < 4) routeTargetTime.toLocalDate() else routeTargetTime.toLocalDate().plusDays(1)
                        val nextMorning = baseDate.atTime(6, 0)
                        routeTargetTime = nextMorning
                        routeTimeType = TimeTargetType.DEPART
                        val orig = routeOriginWaypoint
                        val dest = routeDestWaypoint
                        if (orig != null && dest != null) {
                            val activeSearcher = ensureSearcher()
                            if (activeSearcher != null) {
                                transitSearchJob?.cancel()
                                isSearchingForDestination = true
                                transitSearchJob = scope.launch(Dispatchers.Default) {
                                    val routes = activeSearcher.findRoutesWithWaypoints(
                                        waypoints = listOf(orig) + routeViaWaypoints + listOf(dest),
                                        now = nextMorning,
                                        timeType = TimeTargetType.DEPART,
                                        roadRouter = roadRouter,
                                        railRouter = railRouter,
                                        avoidPaidTrains = avoidPaidTrains,
                                        sortMode = routeSortMode
                                    )
                                    withContext(Dispatchers.Main) {
                                        isSearchingForDestination = false
                                        if (routes.isNotEmpty()) {
                                            candidateItineraries = routes
                                            selectedItinerary = routes.first()
                                        } else {
                                            candidateItineraries = emptyList()
                                            selectedItinerary = null
                                            Toast.makeText(context, "翌朝の便も見つかりませんでした。日時をご確認ください", Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            }
                        }
                    }
                ) {
                    Text("翌朝 06:00 で検索", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNoTransitDialog = false }) {
                    Text("閉じる")
                }
            }
        )
    }
}

/**
 * 駅時刻表シート専用ホスト Composable。
 * MainActivity ルート側の地図方位・GPS・リアルタイム列車更新による再コンポーズから
 * DepartureSheet を完全に隔離し、スワイプ・スクロール中の不安定な再描画を防ぐ。
 */
@Composable
private fun StationTimetableOverlay(
    station: SelectedStation,
    timetable: TimetableDb?,
    mapReloadKey: Int,
    onIncrementReloadKey: () -> Unit,
    onNavigateToStation: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val now = remember(station.id, station.name, mapReloadKey) { LocalDateTime.now() }
    var selectedLine by remember(station.id, station.name) { mutableStateOf<String?>(null) }
    var isUpdatingStationTimetable by remember(station.id, station.name) { mutableStateOf(false) }
    var stationUpdateMessage by remember(station.id, station.name) { mutableStateOf<String?>(null) }

    var departures by remember(station.id, station.name, selectedLine, mapReloadKey) {
        mutableStateOf<List<Departure>?>(null)
    }
    var pastDepartures by remember(station.id, station.name, selectedLine, mapReloadKey) {
        mutableStateOf<List<Departure>?>(null)
    }
    var railLines by remember(station.id, station.name, mapReloadKey) {
        mutableStateOf<List<StationLine>?>(null)
    }
    var isLoadingTimetable by remember(station.id, station.name, selectedLine, mapReloadKey) {
        mutableStateOf(true)
    }

    // 直近の発車便を最優先で即時取得・表示し、路線チップや初期折りたたみの「前に出発した便」は
    // SQLiteロック競合を避けて直後に非同期補完する（急いでいるときの初期表示を最短化）
    LaunchedEffect(station.id, station.name, selectedLine, timetable, mapReloadKey) {
        isLoadingTimetable = (departures == null)
        runCatching {
            val deps = withContext(Dispatchers.IO) {
                timetable?.departures(
                    stationId = station.id,
                    now = now,
                    lineName = selectedLine,
                    stationName = station.name,
                    kind = station.kind.ifBlank { null }
                ) ?: (if (selectedLine == null) sampleDepartures() else sampleDepartures().filter { it.lineName == selectedLine })
            }
            departures = deps
        }.onFailure {
            departures = departures ?: emptyList()
        }
        isLoadingTimetable = false

        if (railLines == null) {
            runCatching {
                val lines = withContext(Dispatchers.IO) {
                    timetable?.stationRailLines(station.id, station.name, station.kind.ifBlank { null }) ?: sampleStationLines()
                }
                railLines = lines
            }.onFailure {
                railLines = railLines ?: emptyList()
            }
        }

        runCatching {
            val p = withContext(Dispatchers.IO) {
                timetable?.pastDepartures(
                    stationId = station.id,
                    now = now,
                    windowMinutes = 60,
                    lineName = selectedLine,
                    stationName = station.name,
                    kind = station.kind.ifBlank { null }
                ) ?: (if (selectedLine == null) samplePastDepartures() else samplePastDepartures().filter { it.lineName == selectedLine })
            }
            pastDepartures = p
        }.onFailure {
            pastDepartures = pastDepartures ?: emptyList()
        }
    }

    val loadTripStops = remember(timetable) {
        { d: Departure -> timetable?.tripStops(d) ?: emptyList() }
    }
    val loadFullDayDepartures: suspend (java.time.LocalDate, String?) -> List<Departure> = remember(station.id, station.name, station.kind, timetable) {
        { targetDate, lineFilter ->
            timetable?.fullDayDepartures(
                stationId = station.id,
                targetDate = targetDate,
                lineName = lineFilter,
                stationName = station.name,
                kind = station.kind.ifBlank { null }
            ) ?: emptyList()
        }
    }
    val onSelectLine = remember { { line: String? -> selectedLine = line } }
    val onUpdateStationTimetable = remember(station.name, selectedLine, isUpdatingStationTimetable) {
        {
            if (!isUpdatingStationTimetable) {
                scope.launch {
                    isUpdatingStationTimetable = true
                    stationUpdateMessage = "${station.name}駅の最新ダイヤを取得しています…"
                    when (val sync = LiveTimetableAutoUpdater.syncStationLiveTimetable(
                        context = context,
                        stationName = station.name,
                        lineFilter = selectedLine
                    ) { msg, _ ->
                        stationUpdateMessage = msg
                    }) {
                        is LiveSyncResult.Success -> {
                            onIncrementReloadKey()
                            stationUpdateMessage = "${station.name}駅のダイヤを更新しました（${sync.updatedTrips}便）"
                        }
                        is LiveSyncResult.UpToDate -> {
                            stationUpdateMessage = "${station.name}駅のダイヤは最新です（${sync.revision}）"
                        }
                        is LiveSyncResult.Failure -> {
                            stationUpdateMessage = sync.message
                        }
                    }
                    isUpdatingStationTimetable = false
                }
            }
            Unit
        }
    }

    DepartureSheet(
        stationName = station.name,
        departures = departures ?: emptyList(),
        pastDepartures = pastDepartures ?: emptyList(),
        railLines = railLines ?: emptyList(),
        isLoading = isLoadingTimetable,
        selectedLine = selectedLine,
        onSelectLine = onSelectLine,
        note = null,
        loadTripStops = loadTripStops,
        loadFullDayDepartures = loadFullDayDepartures,
        onNavigateToStation = onNavigateToStation,
        onUpdateStationTimetable = onUpdateStationTimetable,
        isUpdatingStationTimetable = isUpdatingStationTimetable,
        stationUpdateMessage = stationUpdateMessage,
        onDismiss = onDismiss
    )
}
