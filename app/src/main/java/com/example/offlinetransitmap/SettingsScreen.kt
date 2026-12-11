package com.example.offlinetransitmap

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.File

import androidx.compose.material3.Button
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.CardDefaults
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.sp

data class PrefectureDownloadState(
    val info: PrefectureMapInfo,
    val isMapDownloaded: Boolean,
    val mapSizeBytes: Long,
    val isRoadDownloaded: Boolean,
    val roadSizeBytes: Long
)

@Composable
fun SettingsScreen(
    preferences: AppPreferences,
    onChange: (AppPreferences) -> Unit,
    dataNote: String = "",
    onMapUpdated: () -> Unit = {},
    onStartDemoNavigation: ((Itinerary) -> Unit)? = null,
    onShowOnboarding: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedData by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var prefectureStates by remember { mutableStateOf<List<PrefectureDownloadState>>(emptyList()) }
    var downloadingPrefectureId by remember { mutableStateOf<String?>(null) }
    var downloadingRoadPrefectureId by remember { mutableStateOf<String?>(null) }
    var mapDownloadPercent by remember { mutableStateOf(0) }
    var roadDownloadPercent by remember { mutableStateOf(0) }
    var mapActionMessage by remember { mutableStateOf<String?>(null) }
    var roadActionMessage by remember { mutableStateOf<String?>(null) }

    var urlDialogPrefecture by remember { mutableStateOf<PrefectureMapInfo?>(null) }
    var roadUrlDialogPrefecture by remember { mutableStateOf<PrefectureMapInfo?>(null) }
    var inputCustomUrl by remember { mutableStateOf("") }
    var inputCustomRoadUrl by remember { mutableStateOf("") }
    var showBaseUrlDialog by remember { mutableStateOf(false) }
    var inputBaseUrl by remember { mutableStateOf("") }
    var importTargetPrefecture by remember { mutableStateOf<PrefectureMapInfo?>(null) }
    var importRoadTargetPrefecture by remember { mutableStateOf<PrefectureMapInfo?>(null) }

    // アプリ本体のGitHubアップデート管理用
    var appUpdateCheckStatus by remember { mutableStateOf<String?>(null) }
    var availableAppRelease by remember { mutableStateOf<GitHubReleaseInfo?>(null) }
    var isCheckingAppUpdate by remember { mutableStateOf(false) }
    var isDownloadingAppUpdate by remember { mutableStateOf(false) }
    var appUpdateProgressPercent by remember { mutableStateOf(0) }
    var appUpdateProgressDetail by remember { mutableStateOf<String?>(null) }
    var appUpdateSnapshot by remember { mutableStateOf<DownloadProgressSnapshot?>(null) }
    var appUpdateDownloadJob by remember { mutableStateOf<Job?>(null) }
    var pendingInstallApkFile by remember { mutableStateOf<File?>(null) }
    var showChangelogDialog by remember { mutableStateOf(false) }

    // 「不明なアプリのインストール」権限設定から戻ってきた際、ダウンロード済みAPKで自動的にインストーラーを再開
    val settingsLifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(settingsLifecycleOwner, pendingInstallApkFile) {
        val pendingFile = pendingInstallApkFile
        if (pendingFile == null) {
            onDispose { }
        } else {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME && pendingFile.isFile) {
                    if (AppUpdateManager.canRequestPackageInstalls(context)) {
                        pendingInstallApkFile = null
                        appUpdateCheckStatus = "権限を確認しました。インストーラーを起動しています…"
                        try {
                            AppUpdateManager.launchApkInstall(context, pendingFile)
                        } catch (e: Exception) {
                            appUpdateCheckStatus = "インストーラーの起動に失敗しました: ${e.localizedMessage ?: e.message}"
                        }
                    }
                }
            }
            settingsLifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                settingsLifecycleOwner.lifecycle.removeObserver(observer)
            }
        }
    }

    suspend fun refreshPrefectureStates() {
        prefectureStates = withContext(Dispatchers.IO) {
            KantoPrefectures.nationalList.map { pref ->
                val mapFile = KantoPrefectures.getFile(context, pref)
                val mapDownloaded = KantoPrefectures.isDownloaded(context, pref)
                val roadFile = KantoPrefectures.getRoadFile(context, pref)
                val roadDownloaded = KantoPrefectures.isRoadDownloaded(context, pref)
                PrefectureDownloadState(
                    info = pref,
                    isMapDownloaded = mapDownloaded,
                    mapSizeBytes = if (mapDownloaded) mapFile.length() else 0L,
                    isRoadDownloaded = roadDownloaded,
                    roadSizeBytes = if (roadDownloaded) roadFile.length() else 0L
                )
            }
        }
    }

    suspend fun refreshSavedData() {
        savedData = withContext(Dispatchers.IO) {
            val mapDownloaded = KantoPrefectures.getDownloadedList(context)
            val mapStatus = if (mapDownloaded.isNotEmpty()) {
                val totalBytes = mapDownloaded.sumOf { KantoPrefectures.getFile(context, it).length() }
                "保存済み: ${mapDownloaded.joinToString("、") { it.name }}（%.1f MB）".format(totalBytes / 1024.0 / 1024.0)
            } else "未保存"

            val roadDownloaded = KantoPrefectures.getRoadDownloadedList(context)
            val roadStatus = if (roadDownloaded.isNotEmpty()) {
                val totalBytes = RoadDownloadManager.getTotalRoadSizeBytes(context)
                "保存済み: ${roadDownloaded.joinToString("、") { it.name }}（%.1f MB）".format(totalBytes / 1024.0 / 1024.0)
            } else "未保存（同梱データのみ）"

            val timetableFile = context.getExternalFilesDir("timetable")?.let { File(it, "timetable.db") }
            val timetableStatus = if (timetableFile != null && timetableFile.isFile && timetableFile.length() > 0) {
                "保存済み（%.1f MB）".format(timetableFile.length() / 1024.0 / 1024.0)
            } else "未保存"

            listOf(
                "地図" to mapStatus,
                "道路データ" to roadStatus,
                "時刻表" to timetableStatus
            )
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val pref = importTargetPrefecture
        importTargetPrefecture = null
        if (uri != null && pref != null) {
            downloadingPrefectureId = pref.id
            mapDownloadPercent = 0
            mapActionMessage = "${pref.name}の地図をインポート中…"
            scope.launch {
                val result = MapDownloadManager.importMapFile(context, pref, uri) { p ->
                    mapDownloadPercent = p
                }
                when (result) {
                    is MapDownloadResult.Success -> {
                        mapActionMessage = "${pref.name}の地図をインポートしました"
                        refreshPrefectureStates()
                        refreshSavedData()
                        onMapUpdated()
                    }
                    is MapDownloadResult.Failure -> {
                        mapActionMessage = "${pref.name}のインポートに失敗しました: ${result.message}"
                    }
                }
                downloadingPrefectureId = null
            }
        }
    }

    val roadFilePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val pref = importRoadTargetPrefecture
        importRoadTargetPrefecture = null
        if (uri != null && pref != null) {
            downloadingRoadPrefectureId = pref.id
            roadDownloadPercent = 0
            roadActionMessage = "${pref.name}の道路データをインポート中…"
            scope.launch {
                val result = RoadDownloadManager.importRoadFile(context, pref, uri) { p ->
                    roadDownloadPercent = p
                }
                when (result) {
                    is RoadDownloadResult.Success -> {
                        roadActionMessage = "${pref.name}の道路データをインポートしました"
                        refreshPrefectureStates()
                        refreshSavedData()
                    }
                    is RoadDownloadResult.Failure -> {
                        roadActionMessage = "${pref.name}の道路インポートに失敗しました: ${result.message}"
                    }
                }
                downloadingRoadPrefectureId = null
            }
        }
    }

    var updateStatusMessage by remember { mutableStateOf<String?>(null) }
    var availableUpdate by remember { mutableStateOf<TransitManifest?>(null) }
    var isCheckingOrUpdating by remember { mutableStateOf(false) }
    var updateProgressPercent by remember { mutableStateOf(0) }
    var liveRevSummary by remember { mutableStateOf("確認中…") }
    var installedFeeds by remember { mutableStateOf<List<InstalledFeedInfo>>(emptyList()) }
    var showInstalledFeeds by remember { mutableStateOf(false) }
    var showGtfsUrlDialog by remember { mutableStateOf(false) }
    var showGtfsCatalogDialog by remember { mutableStateOf(false) }
    var inputGtfsUrl by remember { mutableStateOf("") }
    var inputOdptToken by remember(preferences.odptApiKey) { mutableStateOf(preferences.odptApiKey) }
    var inputCustomOperatorName by remember { mutableStateOf("") }
    var inputCustomPrefix by remember { mutableStateOf("") }
    var selectedOperatorTarget by remember { mutableStateOf(OperatorUpdateTarget.ALL_MAJOR) }
    var showStationSyncDialog by remember { mutableStateOf(false) }
    var inputStationSyncName by remember { mutableStateOf("") }
    var inputStationSyncLine by remember { mutableStateOf("") }

    suspend fun refreshTimetableSummary() {
        withContext(Dispatchers.IO) {
            val summary = LiveTimetableAutoUpdater.getLocalRevisionSummary(context)
            val feeds = TransitUpdateManager.getInstalledFeedsSummary(context)
            liveRevSummary = summary
            installedFeeds = feeds
        }
    }

    val gtfsFilePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.GetMultipleContents()
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                isCheckingOrUpdating = true
                updateProgressPercent = 5
                updateStatusMessage = "選択された${uris.size}件のGTFS・時刻表ファイルを解析・インポート中…"
                val res = GtfsImporter.importFromUris(
                    context = context,
                    uris = uris,
                    customPrefix = inputCustomPrefix.trim().ifBlank { null },
                    customOperatorName = inputCustomOperatorName.trim().ifBlank { null }
                ) { msg, pct ->
                    updateStatusMessage = msg
                    updateProgressPercent = pct
                }
                when (res) {
                    is UpdateApplyResult.Success -> {
                        val validPart = if (res.validityText.isNotBlank()) " / 有効期間: ${res.validityText}" else ""
                        updateStatusMessage = "GTFS・時刻表データをインポートしました: ${res.version}（計${res.tripCount}便$validPart）"
                        availableUpdate = null
                        refreshTimetableSummary()
                        refreshSavedData()
                        onMapUpdated()
                    }
                    is UpdateApplyResult.Failure -> {
                        updateStatusMessage = "インポート失敗: ${res.message}"
                    }
                }
                isCheckingOrUpdating = false
            }
        }
    }

    LaunchedEffect(Unit) {
        refreshPrefectureStates()
        refreshSavedData()
        refreshTimetableSummary()
    }
    var showDataNoteDialog by remember { mutableStateOf(false) }

    val cs = MaterialTheme.colorScheme
    val hairline = cs.outlineVariant.copy(alpha = 0.65f)

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = cs.surfaceContainerLowest
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 0.dp, bottom = 48.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            item(key = "settings_hero", contentType = "hero") {
                val downloadedMapsCount = prefectureStates.count { it.isMapDownloaded }
                val downloadedRoadsCount = prefectureStates.count { it.isRoadDownloaded }
                val compactThemeLabel = when (preferences.theme) {
                    ThemeMode.SYSTEM -> "端末連動"
                    ThemeMode.LIGHT -> "ライト"
                    ThemeMode.DARK -> "ダーク"
                }
                val isDarkUi = cs.surface.luminance() < 0.5f
                val accent = if (isDarkUi) MapsPalette.BlueDark else MapsPalette.Blue
                val tint = if (isDarkUi) Color(0xFF3C4043) else MapsPalette.BlueTint
                val stats = listOf(
                    Triple(AppIcons.Map, "保存済み地図", if (downloadedMapsCount > 0) "${downloadedMapsCount}地域" else "なし"),
                    Triple(AppIcons.Itinerary, "道路データ", if (downloadedRoadsCount > 0) "${downloadedRoadsCount}地域" else "なし"),
                    Triple(AppIcons.Tune, "外観", compactThemeLabel)
                )
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 20.dp, end = 12.dp, top = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "この端末のデータ",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Medium,
                            color = accent
                        )
                        if (dataNote.isNotBlank()) {
                            TextButton(
                                onClick = { showDataNoteDialog = true },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(28.dp)
                            ) {
                                Text("収録データを見る", style = MaterialTheme.typography.labelMedium, color = accent)
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 14.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        stats.forEach { (icon, label, value) ->
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                androidx.compose.foundation.layout.Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .background(tint, androidx.compose.foundation.shape.CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    androidx.compose.material3.Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = accent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Text(
                                    text = value,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    maxLines = 1
                                )
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .background(cs.surfaceContainer)
                    )
                }
            }
            item {
                SettingsGroup("表示テーマ") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = cs.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            for (mode in ThemeMode.entries) {
                                val selected = preferences.theme == mode
                                val modeBg by androidx.compose.animation.animateColorAsState(
                                    targetValue = if (selected) cs.primary else androidx.compose.ui.graphics.Color.Transparent,
                                    animationSpec = androidx.compose.animation.core.tween(160),
                                    label = "theme_pill_bg"
                                )
                                val modeFg by androidx.compose.animation.animateColorAsState(
                                    targetValue = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                                    animationSpec = androidx.compose.animation.core.tween(160),
                                    label = "theme_pill_fg"
                                )
                                Surface(
                                    onClick = { onChange(preferences.copy(theme = mode)) },
                                    shape = RoundedCornerShape(9.dp),
                                    color = modeBg,
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(38.dp)
                                ) {
                                    androidx.compose.foundation.layout.Box(contentAlignment = Alignment.Center) {
                                        Text(
                                            text = mode.label,
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                            color = modeFg,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingNote("画面と地図の配色に反映します。")
                }
            }
            item {
                SettingsGroup("地図の表示") {
                    SettingSwitch("施設名を表示", "飲食店や公園などの名称", preferences.showPoiNames) {
                        onChange(preferences.copy(showPoiNames = it))
                    }
                    HorizontalDivider()
                    SettingSwitch("施設マークを表示", "地図上の施設アイコン", preferences.showPoiIcons) {
                        onChange(preferences.copy(showPoiIcons = it))
                    }
                    SettingNote("駅・バス停と選択中の経路は常に表示します。")
                }
            }
            item {
                var showGeminiKeyDialog by remember { mutableStateOf(false) }
                var draftGeminiKey by remember(preferences.geminiApiKey) { mutableStateOf(preferences.geminiApiKey) }
                SettingsGroup("検索アシスト") {
                    SettingSwitch(
                        "あいまい・複合語検索",
                        "略称や「地名＋店名」で施設を絞り込みます",
                        preferences.aiFuzzySearchEnabled
                    ) {
                        onChange(preferences.copy(aiFuzzySearchEnabled = it))
                    }
                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            val keyStatus = if (preferences.geminiApiKey.isNotBlank()) {
                                "設定済み（オンライン時に併用）"
                            } else {
                                "未設定（オフラインで動作）"
                            }
                            Text("Gemini APIキー（任意）", style = MaterialTheme.typography.bodyLarge)
                            SettingNote(keyStatus)
                        }
                        OutlinedButton(
                            onClick = {
                                draftGeminiKey = preferences.geminiApiKey
                                showGeminiKeyDialog = true
                            }
                        ) {
                            Text("キー設定")
                        }
                    }
                }

                if (showGeminiKeyDialog) {
                    AlertDialog(
                        onDismissRequest = { showGeminiKeyDialog = false },
                        title = { Text("Gemini APIキー設定") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "オンライン時に Gemini で自然文検索を強化します（空欄でもオフライン検索が使えます）。",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                OutlinedTextField(
                                    value = draftGeminiKey,
                                    onValueChange = { draftGeminiKey = it },
                                    placeholder = { Text("AIzaSy...") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            Button(
                                onClick = {
                                    onChange(preferences.copy(geminiApiKey = draftGeminiKey.trim()))
                                    showGeminiKeyDialog = false
                                }
                            ) {
                                Text("保存")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showGeminiKeyDialog = false }) {
                                Text("キャンセル")
                            }
                        }
                    )
                }
            }
            item {
                var showLcdPreviewDialog by remember { mutableStateOf(false) }
                SettingsGroup("ナビゲーション・車内LCDモニター") {
                    SettingSwitch(
                        "ナビ中は画面を消さない",
                        "ナビ表示中はスリープしません（電池消費増）",
                        preferences.keepScreenOnDuringNavigation
                    ) { onChange(preferences.copy(keepScreenOnDuringNavigation = it)) }

                    HorizontalDivider()
                    SettingSwitch(
                        "省電力モード",
                        "地図描画・GPS・通信を抑えて電池持ちを延ばします",
                        preferences.batterySaverMode
                    ) { onChange(preferences.copy(batterySaverMode = it)) }

                    HorizontalDivider()
                    SettingSwitch(
                        "車内LCDテストモード",
                        "現地に行かずに車内LCDのデモ表示や駅切替を試せます",
                        preferences.lcdTestMode
                    ) { enabled ->
                        if (!enabled) LcdTestController.reset()
                        onChange(preferences.copy(lcdTestMode = enabled))
                    }
                    HorizontalDivider()
                    SettingSwitch(
                        "車両側面→LCD導入アニメーション",
                        "ナビ開始時に車両側面→ドア開閉の演出を再生します",
                        preferences.lcdIntroAnimationEnabled
                    ) { enabled ->
                        onChange(preferences.copy(lcdIntroAnimationEnabled = enabled))
                    }

                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = { showLcdPreviewDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("車内LCDテスト画面を開く")
                    }
                    SettingNote("主要路線の車内LCD表示をプレビューできます。")
                }

                if (showLcdPreviewDialog) {
                    LcdTestPreviewDialog(
                        onDismiss = { showLcdPreviewDialog = false },
                        onStartDemoNavigation = onStartDemoNavigation?.let { startNav ->
                            { demoItin ->
                                showLcdPreviewDialog = false
                                onChange(preferences.copy(lcdTestMode = true))
                                startNav(demoItin)
                            }
                        }
                    )
                }
            }
            item {
                var isRefreshingWidgets by remember { mutableStateOf(false) }
                val notifPermLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        onChange(preferences.copy(quickStatusNotificationEnabled = true))
                        QuickStatusNotificationManager.syncQuickStatusNotificationAsync(context, true)
                    } else {
                        Toast.makeText(context, "通知権限が許可されていません", Toast.LENGTH_SHORT).show()
                    }
                }
                SettingsGroup("通知・ウィジェット") {
                    SettingSwitch(
                        "通知バーにマイ駅・運行情報を常駐表示",
                        "アプリを閉じていても次発・終電・運行情報を定期更新（約15分ごと／省電力時は約30分ごと）し、更新・自宅検索・運行情報へ1タップ移動できます",
                        preferences.quickStatusNotificationEnabled
                    ) { enabled ->
                        if (enabled && !QuickStatusNotificationManager.hasNotificationPermission(context)) {
                            if (android.os.Build.VERSION.SDK_INT >= 33) {
                                notifPermLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                            }
                        } else {
                            onChange(preferences.copy(quickStatusNotificationEnabled = enabled))
                            QuickStatusNotificationManager.syncQuickStatusNotificationAsync(context, enabled)
                            TransitBackgroundScheduler.syncSchedule(
                                context = context,
                                quickStatusEnabled = enabled,
                                delayAlertEnabled = preferences.delayAlertNotificationEnabled,
                                batterySaverMode = preferences.batterySaverMode
                            )
                        }
                    }

                    HorizontalDivider()
                    SettingSwitch(
                        "遅延・運転見合わせを自動通知",
                        "アプリを閉じていても約15分ごと（省電力時は約30分ごと・深夜1:00〜4:29除く）に運行情報を確認し、見合わせや遅延を検知すると通知します",
                        preferences.delayAlertNotificationEnabled
                    ) { enabled ->
                        onChange(preferences.copy(delayAlertNotificationEnabled = enabled))
                        TransitBackgroundScheduler.syncSchedule(
                            context = context,
                            quickStatusEnabled = preferences.quickStatusNotificationEnabled,
                            delayAlertEnabled = enabled,
                            batterySaverMode = preferences.batterySaverMode
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = {
                            if (isRefreshingWidgets) return@OutlinedButton
                            isRefreshingWidgets = true
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    QuickStatusNotificationManager.refreshLiveFeedsLight(context, forceRefresh = true)
                                    if (preferences.quickStatusNotificationEnabled) {
                                        QuickStatusNotificationManager.showOrUpdateQuickStatusNotification(context, forceNotify = true)
                                    }
                                    TransitStatusWidgetProvider.requestUpdate(context, fetchLive = false)
                                    ServiceStatusWidgetProvider.requestUpdate(context, fetchLive = false)
                                }
                                isRefreshingWidgets = false
                                Toast.makeText(context, "通知とウィジェットを最新情報へ更新しました", Toast.LENGTH_SHORT).show()
                            }
                        },
                        enabled = !isRefreshingWidgets,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isRefreshingWidgets) "更新中…" else "通知・ウィジェットを今すぐ更新")
                    }
                    SettingNote("ホーム画面のウィジェット一覧から「マイ駅 次発・運行情報」（複数駅切替・次発3本・ナビ中表示・クイック起動）と「運行情報・クイック出発」（遅延一覧・自宅／職場ルート）の2種類を配置できます。")
                }
            }
            item {
                var showCrossingSpotsDialog by remember { mutableStateOf(false) }
                SettingsGroup("趣味モード（鉄道ライブ＆撮影）") {
                    SettingSwitch(
                        "鉄道趣味モードを有効化",
                        "列車レーダー・踏切・太陽光線・構図枠を表示します",
                        preferences.hobbyCrossingMode
                    ) { onChange(preferences.copy(hobbyCrossingMode = it)) }

                    if (preferences.hobbyCrossingMode) {
                        Spacer(Modifier.height(8.dp))
                        HorizontalDivider()
                        SettingSwitch(
                            "リアルタイム列車レーダー",
                            "走行中列車の位置と遅延を地図に表示します",
                            preferences.hobbyLiveTrains
                        ) { onChange(preferences.copy(hobbyLiveTrains = it)) }

                        HorizontalDivider()
                        SettingSwitch(
                            "踏切を強調表示", "広域でも踏切アイコンを目立たせます",
                            preferences.hobbyHighlightCrossings
                        ) { onChange(preferences.copy(hobbyHighlightCrossings = it)) }

                        HorizontalDivider()
                        SettingSwitch(
                            "太陽光線ガイド", "太陽の向きから順光・逆光を表示します",
                            preferences.hobbySunGuide
                        ) { onChange(preferences.copy(hobbySunGuide = it)) }

                        HorizontalDivider()
                        SettingSwitch(
                            "踏切接近アラート", "踏切の150m手前で通知します",
                            preferences.hobbyCrossingAlert
                        ) { onChange(preferences.copy(hobbyCrossingAlert = it)) }

                        HorizontalDivider()
                        SettingSwitch(
                            "撮影構図グリッド", "3:2枠と三分割グリッドを重ねます",
                            preferences.hobbyCompositionGrid
                        ) { onChange(preferences.copy(hobbyCompositionGrid = it)) }

                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = { showCrossingSpotsDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("路線別の踏切一覧を開く")
                        }
                    } else {
                        SettingNote("列車位置・踏切強調・太陽光線・構図枠が使えます。")
                    }
                }

                if (showCrossingSpotsDialog) {
                    val poiDb = remember { PoiDatabase.open(context) }
                    val timetable = remember { TimetableDb.open(context) }
                    val curLoc = remember { lastKnownLatLon(context) }
                    NearbyCrossingsDialog(
                        poiDatabase = poiDb,
                        userLocation = curLoc,
                        timetableDb = timetable?.db,
                        onSelectCrossing = {
                            showCrossingSpotsDialog = false
                            onMapUpdated()
                        },
                        onDismiss = { showCrossingSpotsDialog = false }
                    )
                }
            }
            item(key = "settings_offline_maps", contentType = "group") {
                var selectedRegionFilter by remember { mutableStateOf("関東") }
                SettingsGroup("オフライン地図・道路データ（ナビ）") {
                    val mapDownloadedCount = remember(prefectureStates) { prefectureStates.count { it.isMapDownloaded } }
                    val roadDownloadedCount = remember(prefectureStates) { prefectureStates.count { it.isRoadDownloaded } }
                    val mapTotalMb = remember(prefectureStates) {
                        prefectureStates.filter { it.isMapDownloaded }.sumOf { it.mapSizeBytes } / 1024.0 / 1024.0
                    }
                    val roadTotalMb = remember(prefectureStates) {
                        prefectureStates.filter { it.isRoadDownloaded }.sumOf { it.roadSizeBytes } / 1024.0 / 1024.0
                    }
                    var showPrefectureList by remember { mutableStateOf(false) }

                    Text(
                        "地図保存: $mapDownloadedCount 都県（%.1f MB） / 道路保存: $roadDownloadedCount 都県（%.1f MB）".format(mapTotalMb, roadTotalMb),
                        style = MaterialTheme.typography.titleSmall
                    )
                    SettingNote("都道府県ごとにオフライン地図と道路データを保存できます。")
                    Spacer(Modifier.height(10.dp))

                    OutlinedButton(
                        onClick = { showPrefectureList = !showPrefectureList },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            if (showPrefectureList) "都道府県リストを閉じる"
                            else "都道府県別の地図・道路データを管理（全${prefectureStates.size}地域）"
                        )
                    }

                    if (showPrefectureList) {
                    Spacer(Modifier.height(8.dp))

                    // 地域絞り込みボタン (横スクロール対応)
                    val regionFilters = listOf("関東", "関西", "中部・東海", "東北・北海道", "中国・四国", "九州・沖縄", "すべて")
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        regionFilters.forEach { regionFilter ->
                            val isSelected = selectedRegionFilter == regionFilter
                            if (isSelected) {
                                Button(
                                    onClick = { selectedRegionFilter = regionFilter },
                                    modifier = Modifier.height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                ) {
                                    Text(regionFilter, style = MaterialTheme.typography.labelMedium)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { selectedRegionFilter = regionFilter },
                                    modifier = Modifier.height(34.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                                ) {
                                    Text(regionFilter, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    HorizontalDivider()

                    val filteredStates = remember(prefectureStates, selectedRegionFilter) {
                        prefectureStates.filter {
                            when (selectedRegionFilter) {
                                "関東" -> it.info.region == "関東"
                                "関西" -> it.info.region == "関西"
                                "中部・東海" -> it.info.region in listOf("甲信越", "北陸", "東海")
                                "東北・北海道" -> it.info.region in listOf("北海道", "東北")
                                "中国・四国" -> it.info.region in listOf("中国", "四国")
                                "九州・沖縄" -> it.info.region in listOf("九州", "沖縄")
                                else -> true
                            }
                        }
                    }

                    for (state in filteredStates) {
                        val pref = state.info
                        val isMapDownloading = downloadingPrefectureId == pref.id
                        val isRoadDownloading = downloadingRoadPrefectureId == pref.id

                        Column(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    "${pref.name} (${pref.region})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }

                            Spacer(Modifier.height(4.dp))

                            // 1. 地図（PMTiles）行
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    val statusText = when {
                                        isMapDownloading -> "地図取得中… ($mapDownloadPercent%)"
                                        state.isMapDownloaded -> "地図: 保存済み（%.1f MB）".format(state.mapSizeBytes / 1024.0 / 1024.0)
                                        pref.id == "tokyo" -> "地図: 未保存（同梱より即座に復元可）"
                                        else -> "地図: 未保存（約${pref.approximateSizeMb} MB）"
                                    }
                                    SettingNote(statusText)
                                    if (isMapDownloading) {
                                        Spacer(Modifier.height(6.dp))
                                        DownloadProgressCard(
                                            title = "${pref.name}の地図をダウンロード中",
                                            percent = if (mapDownloadPercent > 0) mapDownloadPercent else -1,
                                            subtitleLeft = if (mapDownloadPercent > 0) "オフライン地図タイルを取得しています" else "配布サーバーへ接続中…"
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (state.isMapDownloaded) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val deleted = withContext(Dispatchers.IO) {
                                                        MapDownloadManager.deletePrefecture(context, pref)
                                                    }
                                                    if (deleted) {
                                                        mapActionMessage = "${pref.name}の地図を削除しました"
                                                        refreshPrefectureStates()
                                                        refreshSavedData()
                                                        onMapUpdated()
                                                    }
                                                }
                                            },
                                            enabled = downloadingPrefectureId == null,
                                            modifier = Modifier.height(34.dp).defaultMinSize(minWidth = 74.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                        ) {
                                            Text("地図削除", style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                downloadingPrefectureId = pref.id
                                                mapDownloadPercent = 0
                                                val customUrl = if (preferences.customMapBaseUrl.isNotBlank()) {
                                                    KantoPrefectures.getDownloadUrl(pref, preferences.customMapBaseUrl)
                                                } else null
                                                mapActionMessage = "${pref.name}の地図を取得中…"
                                                scope.launch {
                                                    val result = MapDownloadManager.downloadPrefecture(context, pref, customUrl) { p ->
                                                        scope.launch(Dispatchers.Main) { mapDownloadPercent = p }
                                                    }
                                                    when (result) {
                                                        is MapDownloadResult.Success -> {
                                                            mapActionMessage = "${pref.name}の地図を取得しました"
                                                            refreshPrefectureStates()
                                                            refreshSavedData()
                                                            onMapUpdated()
                                                        }
                                                        is MapDownloadResult.Failure -> {
                                                            mapActionMessage = "${pref.name}の地図取得失敗: ${result.message}"
                                                        }
                                                    }
                                                    downloadingPrefectureId = null
                                                }
                                            },
                                            enabled = downloadingPrefectureId == null,
                                            modifier = Modifier.height(34.dp).defaultMinSize(minWidth = 74.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                        ) {
                                            Text(if (isMapDownloading) "取得中…" else "地図取得", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }

                            // 2. 道路データ（OSMナビ）行
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    val roadText = when {
                                        isRoadDownloading -> "道路データ取得・生成中… ($roadDownloadPercent%)"
                                        state.isRoadDownloaded -> "道路: 保存済み（%.1f MB）".format(state.roadSizeBytes / 1024.0 / 1024.0)
                                        pref.id == "tokyo" -> "道路: 準備済み（アプリ内同梱）"
                                        state.isMapDownloaded -> "道路: 未保存（保存済み地図から生成可）"
                                        else -> "道路: 未保存（約${pref.roadApproximateSizeMb} MB）"
                                    }
                                    SettingNote(roadText)
                                    if (isRoadDownloading) {
                                        Spacer(Modifier.height(6.dp))
                                        DownloadProgressCard(
                                            title = "${pref.name}の道路データを取得・生成中",
                                            percent = if (roadDownloadPercent > 0) roadDownloadPercent else -1,
                                            subtitleLeft = if (roadDownloadPercent > 0) "徒歩・自転車ナビ用の道路グラフを構築中" else "データ準備・接続中…"
                                        )
                                    }
                                }

                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (state.isRoadDownloaded) {
                                        OutlinedButton(
                                            onClick = {
                                                scope.launch {
                                                    val deleted = withContext(Dispatchers.IO) {
                                                        RoadDownloadManager.deleteRoad(context, pref)
                                                    }
                                                    if (deleted) {
                                                        roadActionMessage = "${pref.name}の道路データを削除しました"
                                                        refreshPrefectureStates()
                                                        refreshSavedData()
                                                        onMapUpdated()
                                                    }
                                                }
                                            },
                                            enabled = downloadingRoadPrefectureId == null,
                                            modifier = Modifier.height(34.dp).defaultMinSize(minWidth = 74.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                        ) {
                                            Text("道路削除", style = MaterialTheme.typography.labelSmall)
                                        }
                                    } else {
                                        Button(
                                            onClick = {
                                                downloadingRoadPrefectureId = pref.id
                                                roadDownloadPercent = 0
                                                val customBase = preferences.customMapBaseUrl.takeIf { it.isNotBlank() }
                                                roadActionMessage = if (state.isMapDownloaded) {
                                                    "${pref.name}の保存済み地図から道路データを生成中…"
                                                } else {
                                                    "${pref.name}の道路データを取得中…"
                                                }
                                                scope.launch {
                                                    val result = RoadDownloadManager.downloadRoad(
                                                        context = context,
                                                        info = pref,
                                                        customUrl = null,
                                                        customMapBaseUrl = customBase
                                                    ) { p ->
                                                        scope.launch(Dispatchers.Main) { roadDownloadPercent = p }
                                                    }
                                                    when (result) {
                                                        is RoadDownloadResult.Success -> {
                                                            roadActionMessage = "${pref.name}の道路データを取得しました"
                                                            refreshPrefectureStates()
                                                            refreshSavedData()
                                                            onMapUpdated()
                                                        }
                                                        is RoadDownloadResult.Failure -> {
                                                            roadActionMessage = "${pref.name}の道路データ取得失敗: ${result.message}"
                                                        }
                                                    }
                                                    downloadingRoadPrefectureId = null
                                                }
                                            },
                                            enabled = downloadingRoadPrefectureId == null,
                                            modifier = Modifier.height(34.dp).defaultMinSize(minWidth = 74.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                        ) {
                                            Text(if (isRoadDownloading) "取得中…" else "道路取得", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }

                            // 補助操作（URL指定・ファイル選択）
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                TextButton(
                                    onClick = {
                                        urlDialogPrefecture = pref
                                        inputCustomUrl = KantoPrefectures.getDownloadUrl(pref, preferences.customMapBaseUrl)
                                    },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("地図URL", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(
                                    onClick = {
                                        importTargetPrefecture = pref
                                        filePickerLauncher.launch("*/*")
                                    },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("地図ファイル選択", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(
                                    onClick = {
                                        roadUrlDialogPrefecture = pref
                                        inputCustomRoadUrl = KantoPrefectures.getRoadDownloadUrl(pref, preferences.customMapBaseUrl)
                                    },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("道路URL", style = MaterialTheme.typography.labelSmall)
                                }
                                TextButton(
                                    onClick = {
                                        importRoadTargetPrefecture = pref
                                        roadFilePickerLauncher.launch("*/*")
                                    },
                                    modifier = Modifier.height(30.dp),
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                ) {
                                    Text("道路ファイル選択", style = MaterialTheme.typography.labelSmall)
                                }
                            }

                            HorizontalDivider(modifier = Modifier.padding(top = 6.dp))
                        }
                    }
                    }

                    if (mapActionMessage != null || roadActionMessage != null) {
                        Spacer(Modifier.height(8.dp))
                        mapActionMessage?.let { SettingNote(it) }
                        roadActionMessage?.let { SettingNote(it) }
                    }

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val activeBaseUrl = preferences.customMapBaseUrl.ifBlank { KantoPrefectures.DEFAULT_BASE_URL }
                        Column(modifier = Modifier.weight(1f)) {
                            SettingNote("配信元ベースURL: $activeBaseUrl")
                        }
                        TextButton(
                            onClick = {
                                inputBaseUrl = preferences.customMapBaseUrl
                                showBaseUrlDialog = true
                            }
                        ) {
                            Text("URL変更")
                        }
                    }
                }
            }

            // アプリ本体のGitHubアップデート管理グループ
            item {
                SettingsGroup("アプリ本体の更新 (GitHub)") {
                    Text(
                        "現在のバージョン: v${AppUpdateManager.getCurrentVersionName(context)}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    SettingNote("GitHubの最新リリースからAPKを取得して更新します。")
                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isCheckingAppUpdate = true
                                    appUpdateCheckStatus = "GitHubの最新リリースを確認中…"
                                    when (val result = AppUpdateManager.checkUpdate(context)) {
                                        is AppUpdateCheckResult.UpdateAvailable -> {
                                            availableAppRelease = result.info
                                            appUpdateCheckStatus = "新しいバージョン（${result.info.tagName}）が見つかりました！"
                                        }
                                        is AppUpdateCheckResult.UpToDate -> {
                                            availableAppRelease = null
                                            appUpdateCheckStatus = "お使いのアプリは最新バージョンです（${result.currentVersion}）"
                                        }
                                        is AppUpdateCheckResult.Error -> {
                                            availableAppRelease = null
                                            appUpdateCheckStatus = "確認エラー: ${result.message}"
                                        }
                                    }
                                    isCheckingAppUpdate = false
                                }
                            },
                            enabled = !isCheckingAppUpdate && !isDownloadingAppUpdate
                        ) {
                            if (isCheckingAppUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(Modifier.width(6.dp))
                            }
                            Text(if (isCheckingAppUpdate) "確認中…" else "最新版を確認")
                        }

                        availableAppRelease?.let { release ->
                            val hasCachedApk = remember(release, isDownloadingAppUpdate) {
                                AppUpdateManager.findCachedValidApk(context, release) != null
                            }
                            Button(
                                onClick = {
                                    appUpdateDownloadJob?.cancel()
                                    appUpdateDownloadJob = scope.launch {
                                        isDownloadingAppUpdate = true
                                        appUpdateProgressPercent = 0
                                        appUpdateProgressDetail = null
                                        appUpdateSnapshot = DownloadProgressSnapshot(
                                            phase = if (hasCachedApk) "キャッシュ済みAPKを確認中…" else "GitHub サーバーへ接続中…",
                                            totalBytes = release.apkSize,
                                            percent = -1
                                        )
                                        appUpdateCheckStatus = if (hasCachedApk) {
                                            "ダウンロード済みのAPK（${release.apkFileName}）を検証中…"
                                        } else {
                                            "最新APK（${release.apkFileName}）をダウンロード中…"
                                        }
                                        try {
                                            val dlResult = AppUpdateManager.downloadApk(
                                                context = context,
                                                info = release,
                                                onProgress = { pct -> appUpdateProgressPercent = pct },
                                                onProgressDetail = { dl, tot, pct ->
                                                    appUpdateProgressDetail = AppUpdateManager.formatDownloadProgressMb(dl, tot, pct)
                                                },
                                                onSnapshot = { snap ->
                                                    appUpdateSnapshot = snap
                                                }
                                            )
                                            when (dlResult) {
                                                is AppDownloadResult.Success -> {
                                                    try {
                                                        when (AppUpdateManager.launchApkInstall(context, dlResult.apkFile)) {
                                                            ApkInstallLaunchResult.INSTALLER_LAUNCHED -> {
                                                                pendingInstallApkFile = null
                                                                appUpdateCheckStatus = if (dlResult.reusedCache) {
                                                                    "キャッシュ済みAPKでインストーラーを起動しました。"
                                                                } else {
                                                                    "ダウンロード完了。インストーラーを起動しました。"
                                                                }
                                                            }
                                                            ApkInstallLaunchResult.PERMISSION_SETTINGS_OPENED -> {
                                                                pendingInstallApkFile = dlResult.apkFile
                                                                appUpdateCheckStatus = "「この提供元のアプリを許可」をONにして戻ると、自動でインストールを開始します。"
                                                            }
                                                        }
                                                    } catch (e: Exception) {
                                                        appUpdateCheckStatus = "インストーラーの起動に失敗しました: ${e.localizedMessage ?: e.message}"
                                                    }
                                                }
                                                is AppDownloadResult.Failure -> {
                                                    appUpdateCheckStatus = "ダウンロード失敗: ${dlResult.message}"
                                                }
                                            }
                                        } catch (_: kotlinx.coroutines.CancellationException) {
                                            appUpdateCheckStatus = "ダウンロードを中止しました。"
                                        } finally {
                                            appUpdateProgressDetail = null
                                            appUpdateSnapshot = null
                                            appUpdateDownloadJob = null
                                            isDownloadingAppUpdate = false
                                        }
                                    }
                                },
                                enabled = !isDownloadingAppUpdate
                            ) {
                                if (isDownloadingAppUpdate) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(
                                    when {
                                        isDownloadingAppUpdate -> "取得中…"
                                        hasCachedApk -> "ダウンロード済みをインストール"
                                        else -> "更新をインストール"
                                    }
                                )
                            }
                        }
                    }

                    if (isCheckingAppUpdate) {
                        Spacer(Modifier.height(10.dp))
                        DownloadProgressCard(
                            title = "GitHub の最新リリースを確認中…",
                            percent = -1,
                            subtitleLeft = "APK付き最新バージョンを照会しています"
                        )
                    }

                    if (isDownloadingAppUpdate) {
                        Spacer(Modifier.height(10.dp))
                        val snap = appUpdateSnapshot
                        val leftText = if (snap != null && snap.downloadedBytes > 0L) {
                            AppUpdateManager.formatDownloadProgressMb(
                                snap.downloadedBytes,
                                snap.totalBytes,
                                snap.percent.coerceAtLeast(0)
                            )
                        } else {
                            appUpdateProgressDetail ?: "サーバー応答を待機しています…"
                        }
                        val rightText = if (snap != null) {
                            AppUpdateManager.formatSpeedAndEta(snap.speedBytesPerSec, snap.etaSeconds)
                        } else ""
                        DownloadProgressCard(
                            title = snap?.phase ?: "APKをダウンロード中…",
                            percent = snap?.percent ?: if (appUpdateProgressPercent > 0) appUpdateProgressPercent else -1,
                            subtitleLeft = leftText,
                            subtitleRight = rightText,
                            onCancel = { appUpdateDownloadJob?.cancel() }
                        )
                    }

                    appUpdateCheckStatus?.let { status ->
                        Spacer(Modifier.height(8.dp))
                        SettingNote(status)
                    }

                    availableAppRelease?.let { release ->
                        Spacer(Modifier.height(8.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = androidx.compose.material3.CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    "${release.releaseTitle} (${release.tagName})",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                if (release.apkSize > 0) {
                                    Text(
                                        "ファイルサイズ: %.1f MB".format(release.apkSize / 1024.0 / 1024.0),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (release.releaseNotes.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        release.releaseNotes,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 変更ログ・修正履歴グループ
            item {
                val allLogs = AppChangelog.entries
                val latestDate = allLogs.firstOrNull()?.date.orEmpty()
                SettingsGroup("変更ログ・修正履歴") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "最新の変更・修正箇所（全${allLogs.size}件）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (latestDate.isNotBlank()) {
                            Text(
                                text = "更新: $latestDate",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    SettingNote("機能追加・改善・不具合修正の履歴を確認できます。")
                    Spacer(Modifier.height(8.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        allLogs.take(3).forEach { entry ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.22f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(5.dp),
                                            color = Color(entry.category.badgeColorArgb).copy(alpha = 0.14f)
                                        ) {
                                            Text(
                                                text = entry.category.label,
                                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                fontWeight = FontWeight.Bold,
                                                color = Color(entry.category.badgeColorArgb),
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                            )
                                        }
                                        Text(
                                            text = entry.date,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = "· 修正${entry.modifiedFiles.size}ファイル",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Text(
                                        text = entry.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showChangelogDialog = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = "変更ログ・修正箇所をすべて見る",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = {
                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                cm?.setPrimaryClip(
                                    ClipData.newPlainText("OfflineTransitMap Changelog", AppChangelog.formatAsPlainText())
                                )
                                Toast.makeText(context, "変更ログをコピーしました", Toast.LENGTH_SHORT).show()
                            },
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Text("コピー", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onShowOnboarding,
                        modifier = Modifier.fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = "アプリの機能紹介をもう一度見る",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            item {
                SettingsGroup("オフラインデータ") {
                    if (savedData.isEmpty()) {
                        Text("確認中…", style = MaterialTheme.typography.bodyMedium)
                    } else {
                        savedData.forEachIndexed { index, (label, status) ->
                            if (index > 0) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.Top
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(end = 16.dp)
                                )
                                Text(
                                    text = status,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.End,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    SettingNote("端末に保存されているデータの一覧です。")
                    if (dataNote.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        SettingNote(dataNote)
                    }
                }
            }
            item {
                SettingsGroup("時刻表・GTFSデータの更新（ダイヤ改正対応）") {
                    SettingSwitch(
                        "ダイヤ改正の自動更新",
                        "ダイヤ改正を検知して時刻表を自動更新します",
                        preferences.autoCheckTransitUpdates
                    ) { onChange(preferences.copy(autoCheckTransitUpdates = it)) }

                    Spacer(Modifier.height(4.dp))
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Text(
                                "現在の時刻表バージョン",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(2.dp))
                            Text(
                                liveRevSummary,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Text(
                        "ODPT APIトークン・オンライン自動更新",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = inputOdptToken,
                        onValueChange = {
                            inputOdptToken = it
                            onChange(preferences.copy(odptApiKey = it.trim()))
                        },
                        label = { Text("ODPT アクセストークン (acl:consumerKey)") },
                        placeholder = { Text("developer.odpt.org で発行したトークンを入力") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    SettingNote(
                        if (inputOdptToken.isNotBlank()) "設定済み：ODPT対象バスと公開GTFSを更新できます。"
                        else "未設定：公開データと鉄道ダイヤのみ更新します。"
                    )
                    Spacer(Modifier.height(8.dp))

                    // オンライン自動検知・更新アクション
                    Button(
                        onClick = {
                            scope.launch {
                                isCheckingOrUpdating = true
                                updateProgressPercent = 5
                                val activeToken = inputOdptToken.trim().ifBlank { preferences.odptApiKey.trim() }.ifBlank { null }
                                updateStatusMessage = "乗換案内サーバーおよびODPT・GTFS配信元へ最新のダイヤ改正情報を照会中…"

                                // 1. まず登録済みまたはODPTトークン対応のGTFS配布元（バス・オープンデータ）を最新化
                                var gtfsSyncedNote = ""
                                if (activeToken != null || installedFeeds.any { it.sourceUrl.isNotBlank() && !it.sourceUrl.contains("://api.odpt.org/") }) {
                                    when (val gtfsRes = GtfsImporter.syncAllConfiguredRemoteFeeds(
                                        context = context,
                                        odptToken = activeToken,
                                        includeAllPresetsWithToken = false
                                    ) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = (5 + pct * 0.45).toInt()
                                    }) {
                                        is UpdateApplyResult.Success -> {
                                            gtfsSyncedNote = " / GTFS配布元更新: ${gtfsRes.version}（${gtfsRes.tripCount}便）"
                                        }
                                        is UpdateApplyResult.Failure -> {}
                                    }
                                }

                                val revRes = LiveTimetableAutoUpdater.checkRevision(context)
                                val revInfo = revRes.getOrNull()
                                if (revInfo != null && !revInfo.isUpdateNeeded) {
                                    when (val result = TransitUpdateManager.check(context, preferences.customManifestUrl, activeToken)) {
                                        is UpdateCheckResult.Available -> {
                                            val validText = result.manifest.file.validityText.ifBlank { "最新版" }
                                            updateStatusMessage = "新しいGTFS統合パック（${validText}）を検知しました。自動適用中…"
                                            when (val dlRes = TransitUpdateManager.downloadAndApply(context, result.manifest.file, result.manifest.version) { msg, pct ->
                                                updateStatusMessage = msg
                                                updateProgressPercent = pct
                                            }) {
                                                is UpdateApplyResult.Success -> {
                                                    updateStatusMessage = "GTFS統合パックを最新版（${dlRes.version}・計${dlRes.tripCount}便$gtfsSyncedNote）へ更新しました！"
                                                    availableUpdate = null
                                                    refreshTimetableSummary()
                                                    refreshSavedData()
                                                    onMapUpdated()
                                                }
                                                is UpdateApplyResult.Failure -> {
                                                    updateStatusMessage = "GTFSパック更新エラー: ${dlRes.message}$gtfsSyncedNote"
                                                    availableUpdate = result.manifest
                                                }
                                            }
                                        }
                                        else -> {
                                            updateStatusMessage = "最新のダイヤ改正データです（${revInfo.shitetsuRevision} / ${revInfo.jrRevision}$gtfsSyncedNote）"
                                            availableUpdate = null
                                            if (gtfsSyncedNote.isNotBlank()) {
                                                refreshTimetableSummary()
                                                refreshSavedData()
                                                onMapUpdated()
                                            }
                                        }
                                    }
                                } else if (revInfo != null && revInfo.isUpdateNeeded) {
                                    updateStatusMessage = "新しいダイヤ改正（${revInfo.shitetsuRevision}）を検知しました。全駅の時刻表を自動更新中…"
                                    when (val sync = LiveTimetableAutoUpdater.syncLatestKeioTimetables(context, force = true) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = 50 + (pct / 2)
                                    }) {
                                        is LiveSyncResult.Success -> {
                                            updateStatusMessage = "最新ダイヤ（${sync.revision}・計${sync.updatedTrips}便$gtfsSyncedNote）をオフラインDBに自動反映しました！"
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is LiveSyncResult.UpToDate -> {
                                            updateStatusMessage = "時刻表データは最新です（${sync.revision}$gtfsSyncedNote）"
                                            if (gtfsSyncedNote.isNotBlank()) {
                                                refreshTimetableSummary()
                                                refreshSavedData()
                                                onMapUpdated()
                                            }
                                        }
                                        is LiveSyncResult.Failure -> {
                                            updateStatusMessage = "自動更新エラー: ${sync.message}$gtfsSyncedNote"
                                        }
                                    }
                                } else {
                                    when (val result = TransitUpdateManager.check(context, preferences.customManifestUrl, activeToken)) {
                                        is UpdateCheckResult.UpToDate -> {
                                            updateStatusMessage = "時刻表データは最新です（${result.manifest.version}$gtfsSyncedNote）"
                                            availableUpdate = null
                                            if (gtfsSyncedNote.isNotBlank()) {
                                                refreshTimetableSummary()
                                                refreshSavedData()
                                                onMapUpdated()
                                            }
                                        }
                                        is UpdateCheckResult.Available -> {
                                            val validText = result.manifest.file.validityText.ifBlank { "最新版" }
                                            updateStatusMessage = "新しいGTFSデータが見つかりました（${validText}$gtfsSyncedNote）"
                                            availableUpdate = result.manifest
                                        }
                                        is UpdateCheckResult.Error -> {
                                            updateStatusMessage = if (gtfsSyncedNote.isNotBlank()) {
                                                "$gtfsSyncedNote"
                                            } else {
                                                "確認に失敗しました: ${revRes.exceptionOrNull()?.localizedMessage ?: result.message}"
                                            }
                                            availableUpdate = null
                                            if (gtfsSyncedNote.isNotBlank()) {
                                                refreshTimetableSummary()
                                                refreshSavedData()
                                                onMapUpdated()
                                            }
                                        }
                                    }
                                }
                                isCheckingOrUpdating = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isCheckingOrUpdating
                    ) {
                        if (isCheckingOrUpdating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onPrimary
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(if (isCheckingOrUpdating && availableUpdate == null) "確認・更新中…" else "最新ダイヤ・ODPT配布元を確認・自動更新")
                    }

                    if (isCheckingOrUpdating) {
                        Spacer(Modifier.height(8.dp))
                        DownloadProgressCard(
                            title = "時刻表・ダイヤデータを更新中",
                            percent = if (updateProgressPercent > 0) updateProgressPercent else -1,
                            subtitleLeft = updateStatusMessage ?: "最新データを確認しています…"
                        )
                    }

                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                isCheckingOrUpdating = true
                                updateProgressPercent = 5
                                val activeToken = inputOdptToken.trim().ifBlank { preferences.odptApiKey.trim() }.ifBlank { null }
                                updateStatusMessage = "ODPTおよび登録済みGTFS配布元から最新GTFSデータを一括アップデート中…"
                                when (val res = GtfsImporter.syncAllConfiguredRemoteFeeds(
                                    context = context,
                                    odptToken = activeToken,
                                    includeAllPresetsWithToken = true
                                ) { msg, pct ->
                                    updateStatusMessage = msg
                                    updateProgressPercent = pct
                                }) {
                                    is UpdateApplyResult.Success -> {
                                        val validPart = if (res.validityText.isNotBlank()) " / 有効期間: ${res.validityText}" else ""
                                        updateStatusMessage = "ODPT・GTFS配布元から一括更新しました: ${res.version}（計${res.tripCount}便$validPart）"
                                        refreshTimetableSummary()
                                        refreshSavedData()
                                        onMapUpdated()
                                    }
                                    is UpdateApplyResult.Failure -> {
                                        updateStatusMessage = "GTFS配布元更新エラー: ${res.message}"
                                    }
                                }
                                isCheckingOrUpdating = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isCheckingOrUpdating
                    ) {
                        Text("トークンを使ってODPT・GTFS配布元から更新", style = MaterialTheme.typography.labelSmall)
                    }

                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isCheckingOrUpdating = true
                                    updateProgressPercent = 2
                                    updateStatusMessage = "「${selectedOperatorTarget.label}」の最新時刻表を取得中…"
                                    when (val sync = LiveTimetableAutoUpdater.syncOperatorTarget(context, selectedOperatorTarget, force = true) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = pct
                                    }) {
                                        is LiveSyncResult.Success -> {
                                            updateStatusMessage = "「${selectedOperatorTarget.label}」の時刻表（${sync.revision}・${sync.updatedTrips}便）を更新しました"
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is LiveSyncResult.UpToDate -> {
                                            updateStatusMessage = "時刻表データは最新です（${sync.revision}）"
                                        }
                                        is LiveSyncResult.Failure -> {
                                            updateStatusMessage = "再取得に失敗しました: ${sync.message}"
                                        }
                                    }
                                    isCheckingOrUpdating = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                        ) {
                            Text("選択事業者を更新", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = { showStationSyncDialog = true },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                        ) {
                            Text("駅名指定で更新", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }

                    if (availableUpdate != null) {
                        Spacer(Modifier.height(8.dp))
                        Button(
                            onClick = {
                                val update = availableUpdate ?: return@Button
                                scope.launch {
                                    isCheckingOrUpdating = true
                                    val res = TransitUpdateManager.downloadAndApply(context, update.file, update.version) { msg, percent ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = percent
                                    }
                                    when (res) {
                                        is UpdateApplyResult.Success -> {
                                            updateStatusMessage = "時刻表データを最新版に更新しました（${res.version}・計${res.tripCount}便）"
                                            availableUpdate = null
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is UpdateApplyResult.Failure -> {
                                            updateStatusMessage = "更新に失敗しました: ${res.message}"
                                        }
                                    }
                                    isCheckingOrUpdating = false
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.secondary),
                            enabled = !isCheckingOrUpdating
                        ) {
                            Text(if (isCheckingOrUpdating) "適用中…" else "GTFS最新版を適用")
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        "更新対象の事業者:",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OperatorUpdateTarget.entries.forEach { target ->
                            FilterChip(
                                selected = selectedOperatorTarget == target,
                                onClick = { selectedOperatorTarget = target },
                                label = { Text(target.label, style = MaterialTheme.typography.labelSmall) },
                                enabled = !isCheckingOrUpdating
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    SettingNote("選択中: ${selectedOperatorTarget.description}")

                    HorizontalDivider(modifier = Modifier.padding(vertical = 12.dp))

                    Text(
                        "GTFSインポート・データ管理",
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = { gtfsFilePickerLauncher.launch("*/*") },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                        ) {
                            Text("GTFSファイル選択", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = {
                                inputGtfsUrl = preferences.customManifestUrl
                                showGtfsUrlDialog = true
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                        ) {
                            Text("配信URL指定", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { showGtfsCatalogDialog = true },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            Text("公開GTFSカタログ", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isCheckingOrUpdating = true
                                    updateProgressPercent = 5
                                    updateStatusMessage = "同梱データから時刻表を再構築中…"
                                    val res = TransitUpdateManager.rebuildFromBundledAssets(context) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = pct
                                    }
                                    when (res) {
                                        is UpdateApplyResult.Success -> {
                                            updateStatusMessage = "同梱データから時刻表を再構築しました（${res.tripCount}便）"
                                            availableUpdate = null
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is UpdateApplyResult.Failure -> {
                                            updateStatusMessage = "再構築エラー: ${res.message}"
                                        }
                                    }
                                    isCheckingOrUpdating = false
                                }
                            },
                            modifier = Modifier.weight(1f),
                            enabled = !isCheckingOrUpdating,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                        ) {
                            Text("初期データを再構築", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                        }
                    }

                    if (isCheckingOrUpdating && updateProgressPercent in 1..99) {
                        Spacer(Modifier.height(10.dp))
                        LinearProgressIndicator(
                            progress = { updateProgressPercent / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (!updateStatusMessage.isNullOrBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = requireNotNull(updateStatusMessage),
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp),
                                modifier = Modifier.padding(10.dp),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val totalFeedTrips = installedFeeds.sumOf { it.tripCount }
                        Text(
                            "収録事業者: ${installedFeeds.size}社（約${totalFeedTrips}便）",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(
                            onClick = { showInstalledFeeds = !showInstalledFeeds },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text(
                                if (showInstalledFeeds) "一覧を閉じる" else "収録一覧・管理を開く",
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }

                    if (showInstalledFeeds && installedFeeds.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                installedFeeds.forEachIndexed { i, feed ->
                                    if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(feed.operatorName, style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold))
                                            val detailParts = buildList {
                                                if (feed.validityText.isNotBlank()) add(feed.validityText)
                                                if (feed.versionOrNote.isNotBlank()) add(feed.versionOrNote)
                                            }.joinToString(" ・ ")
                                            if (detailParts.isNotBlank()) {
                                                Text(detailParts, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Text("${feed.tripCount}便", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                            if (feed.sourceUrl.isNotBlank()) {
                                                TextButton(
                                                    onClick = {
                                                        val activeToken = inputOdptToken.trim().ifBlank { preferences.odptApiKey.trim() }.ifBlank { null }
                                                        scope.launch {
                                                            isCheckingOrUpdating = true
                                                            updateProgressPercent = 5
                                                            updateStatusMessage = "「${feed.operatorName}」を配布元からアップデート中…"
                                                            when (val upRes = GtfsImporter.updateFeedFromSource(
                                                                context = context,
                                                                prefix = feed.prefix,
                                                                operatorName = feed.operatorName,
                                                                odptToken = activeToken,
                                                                explicitSourceUrl = feed.sourceUrl
                                                            ) { msg, pct ->
                                                                updateStatusMessage = msg
                                                                updateProgressPercent = pct
                                                            }) {
                                                                is UpdateApplyResult.Success -> {
                                                                    val validPart = if (upRes.validityText.isNotBlank()) " / 有効期間: ${upRes.validityText}" else ""
                                                                    updateStatusMessage = "${feed.operatorName} を最新GTFSに更新しました（計${upRes.tripCount}便$validPart）"
                                                                    refreshTimetableSummary()
                                                                    refreshSavedData()
                                                                    onMapUpdated()
                                                                }
                                                                is UpdateApplyResult.Failure -> {
                                                                    updateStatusMessage = "${feed.operatorName} の更新エラー: ${upRes.message}"
                                                                }
                                                            }
                                                            isCheckingOrUpdating = false
                                                        }
                                                    },
                                                    enabled = !isCheckingOrUpdating,
                                                    modifier = Modifier.height(26.dp),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                                ) {
                                                    Text("更新", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                }
                                            }
                                            if (feed.isCustomImport) {
                                                TextButton(
                                                    onClick = {
                                                        scope.launch {
                                                            isCheckingOrUpdating = true
                                                            updateProgressPercent = 20
                                                            updateStatusMessage = "「${feed.operatorName}」のGTFSフィードを削除中…"
                                                            when (val delRes = GtfsImporter.removeFeedByPrefix(context, feed.prefix, feed.operatorName) { msg, pct ->
                                                                updateStatusMessage = msg
                                                                updateProgressPercent = pct
                                                            }) {
                                                                is UpdateApplyResult.Success -> {
                                                                    updateStatusMessage = "${feed.operatorName} のGTFSデータを削除しました（残り計${delRes.tripCount}便）"
                                                                    refreshTimetableSummary()
                                                                    refreshSavedData()
                                                                    onMapUpdated()
                                                                }
                                                                is UpdateApplyResult.Failure -> {
                                                                    updateStatusMessage = "削除エラー: ${delRes.message}"
                                                                }
                                                            }
                                                            isCheckingOrUpdating = false
                                                        }
                                                    },
                                                    enabled = !isCheckingOrUpdating,
                                                    modifier = Modifier.height(26.dp),
                                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                                                ) {
                                                    Text("削除", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    SettingNote("対応形式：GTFS (.zip) / SQLite (.db・.bundle)")
                }
            }
            item {
                var localOdptKey by remember(preferences.odptApiKey) { mutableStateOf(preferences.odptApiKey) }
                var localOdptChallengeKey by remember(preferences.odptChallengeApiKey) { mutableStateOf(preferences.odptChallengeApiKey) }
                var isFetchingRt by remember { mutableStateOf(false) }
                var rtStatusNote by remember { mutableStateOf<String?>(null) }

                SettingsGroup("リアルタイム運行情報") {
                    Text(
                        "列車位置・遅延を取得し、発車標や経路検索へ反映します。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(8.dp))

                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("西東京バス (通常API)", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    if (NishiTokyoBusRealtimeManager.isLiveFeedActive()) "接続中 (${NishiTokyoBusRealtimeManager.activeFeedEntityCount()}便更新中)"
                                    else "未接続 / 定刻ダイヤ運行",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (NishiTokyoBusRealtimeManager.isLiveFeedActive()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (NishiTokyoBusRealtimeManager.lastFetchStatus.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    NishiTokyoBusRealtimeManager.lastFetchStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (NishiTokyoBusRealtimeManager.lastMatchSummary.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    NishiTokyoBusRealtimeManager.lastMatchSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("JR東日本 (チャレンジAPI)", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    if (JrEastRealtimeManager.isLiveFeedActive()) {
                                        "${JrEastRealtimeManager.activeFeedEntityCount()}件 (遅延 ${JrEastRealtimeManager.delayedTrainCount()})"
                                    } else {
                                        "未接続"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (JrEastRealtimeManager.isLiveFeedActive()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (JrEastRealtimeManager.lastFetchStatus.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    JrEastRealtimeManager.lastFetchStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (JrEastRealtimeManager.lastMatchSummary.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    JrEastRealtimeManager.lastMatchSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("私鉄・地下鉄 (京王/高尾線・メトロ・都営等)", style = MaterialTheme.typography.labelMedium)
                                Text(
                                    if (OdptPrivateRailRealtimeManager.isLiveFeedActive()) {
                                        "${OdptPrivateRailRealtimeManager.activeFeedEntityCount()}件 (遅延 ${OdptPrivateRailRealtimeManager.delayedTrainCount()})"
                                    } else {
                                        "未接続"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                    color = if (OdptPrivateRailRealtimeManager.isLiveFeedActive()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (OdptPrivateRailRealtimeManager.lastFetchStatus.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    OdptPrivateRailRealtimeManager.lastFetchStatus,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (OdptPrivateRailRealtimeManager.lastMatchSummary.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    OdptPrivateRailRealtimeManager.lastMatchSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = localOdptKey,
                        onValueChange = {
                            localOdptKey = it
                            onChange(preferences.copy(odptApiKey = it.trim()))
                        },
                        label = { Text("西東京バス用 ODPT標準APIキー (api.odpt.org)") },
                        placeholder = { Text("通常ODPTアクセストークンを入力") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = localOdptChallengeKey,
                        onValueChange = {
                            localOdptChallengeKey = it
                            onChange(preferences.copy(odptChallengeApiKey = it.trim()))
                        },
                        label = { Text("JR東日本用 ODPTチャレンジAPIキー (api-challenge.odpt.org)") },
                        placeholder = { Text("ODPTチャレンジ用アクセストークンを入力") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(4.dp))
                    SettingNote("西東京バス・京王バス・神奈中バス・東京メトロ・都営・多摩モノレール・TX・りんかい線（通常API）とJR東日本・大手私鉄（チャレンジAPI）は別キーが必要です。")

                    Spacer(Modifier.height(10.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    SettingSwitch(
                        "西東京バスを地図に表示",
                        "八王子・高尾・青梅エリア（OFF時は通信も停止）",
                        preferences.showRealtimeNishiTokyoBus
                    ) { onChange(preferences.copy(showRealtimeNishiTokyoBus = it)) }
                    HorizontalDivider()
                    SettingSwitch(
                        "京王バスを地図に表示",
                        "新宿・調布・府中・多摩・八王子エリア（OFF時は通信も停止）",
                        preferences.showRealtimeKeioBus
                    ) { onChange(preferences.copy(showRealtimeKeioBus = it)) }
                    HorizontalDivider()
                    SettingSwitch(
                        "神奈中バスを地図に表示",
                        "町田・相模原・厚木・横浜・湘南エリア（OFF時は通信も停止）",
                        preferences.showRealtimeKanachuBus
                    ) { onChange(preferences.copy(showRealtimeKanachuBus = it)) }
                    HorizontalDivider()

                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                isFetchingRt = true
                                rtStatusNote = "バス3社・JR東日本・私鉄/地下鉄13社のリアルタイムフィードを並列照会中…"
                                withContext(Dispatchers.IO) {
                                    coroutineScope {
                                        val jBus = async {
                                            runCatching {
                                                MultiBusRealtimeManager.fetchLiveFeeds(
                                                    context = context,
                                                    standardApiKey = preferences.odptApiKey.ifBlank { null },
                                                    challengeApiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                                    forceRefresh = true
                                                )
                                            }
                                        }
                                        val jJr = async {
                                            runCatching {
                                                JrEastRealtimeManager.fetchLiveOdptFeeds(
                                                    context = context,
                                                    apiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                                    standardApiKey = preferences.odptApiKey.ifBlank { null },
                                                    forceRefresh = true
                                                )
                                            }
                                        }
                                        val jPriv = async {
                                            runCatching {
                                                OdptPrivateRailRealtimeManager.fetchLiveOdptFeeds(
                                                    context = context,
                                                    challengeApiKey = preferences.odptChallengeApiKey.ifBlank { null },
                                                    standardApiKey = preferences.odptApiKey.ifBlank { null },
                                                    forceRefresh = true,
                                                    includeTrainPositions = true
                                                )
                                            }
                                        }
                                        jBus.await()
                                        jJr.await()
                                        jPriv.await()
                                    }
                                }
                                rtStatusNote = listOf(
                                    MultiBusRealtimeManager.lastFetchStatus.ifBlank { NishiTokyoBusRealtimeManager.lastFetchStatus },
                                    JrEastRealtimeManager.lastFetchStatus,
                                    OdptPrivateRailRealtimeManager.lastFetchStatus
                                ).filter { it.isNotBlank() }.joinToString("\n")
                                isFetchingRt = false
                                onMapUpdated()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isFetchingRt
                    ) {
                        Text(if (isFetchingRt) "取得中…" else "今すぐリアルタイム情報を取得・更新")
                    }

                    if (!rtStatusNote.isNullOrBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            rtStatusNote ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(16.dp)) }
        }

        if (showStationSyncDialog) {
            AlertDialog(
                onDismissRequest = { showStationSyncDialog = false },
                title = { Text("駅名を指定して最新ダイヤを更新") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "指定した駅の全路線・最新時刻表を取得してオフラインDBに反映します。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = inputStationSyncName,
                            onValueChange = { inputStationSyncName = it },
                            label = { Text("駅名（必須）") },
                            placeholder = { Text("例: 立川 / 八王子 / 町田 / 拝島 / 渋谷 / 大宮") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = inputStationSyncLine,
                            onValueChange = { inputStationSyncLine = it },
                            label = { Text("路線名の絞り込み（任意・空欄で全路線）") },
                            placeholder = { Text("例: 青梅線 / 小田急線 / 京王線（空欄ならその駅の全路線）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val targetSt = inputStationSyncName.trim()
                            val targetLine = inputStationSyncLine.trim().ifBlank { null }
                            if (targetSt.isNotBlank()) {
                                showStationSyncDialog = false
                                scope.launch {
                                    isCheckingOrUpdating = true
                                    updateProgressPercent = 5
                                    updateStatusMessage = "「${targetSt}」駅の最新時刻表をオンラインから取得中…"
                                    when (val sync = LiveTimetableAutoUpdater.syncStationLiveTimetable(
                                        context = context,
                                        stationName = targetSt,
                                        lineFilter = targetLine
                                    ) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = pct
                                    }) {
                                        is LiveSyncResult.Success -> {
                                            updateStatusMessage = "「${targetSt}」駅の最新時刻表（${sync.revision}・計${sync.updatedTrips}便）をオフラインDBに反映しました！"
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is LiveSyncResult.UpToDate -> {
                                            updateStatusMessage = "「${targetSt}」駅の時刻表データは最新です（${sync.revision}）"
                                        }
                                        is LiveSyncResult.Failure -> {
                                            updateStatusMessage = "駅ダイヤ更新エラー: ${sync.message}"
                                        }
                                    }
                                    isCheckingOrUpdating = false
                                }
                            }
                        }
                    ) {
                        Text("最新ダイヤを取得")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showStationSyncDialog = false }) {
                        Text("キャンセル")
                    }
                }
            )
        }

        if (showGtfsUrlDialog) {
            AlertDialog(
                onDismissRequest = { showGtfsUrlDialog = false },
                title = { Text("GTFS (.zip) / 配信URL指定で時刻表を更新") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "GTFS (.zip) やマニフェスト・DBの配信URLを入力してください。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = inputGtfsUrl,
                            onValueChange = { inputGtfsUrl = it },
                            label = { Text("GTFS (.zip) または マニフェストURL") },
                            placeholder = { Text(TransitUpdateManager.DEFAULT_MANIFEST_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = inputOdptToken,
                            onValueChange = { inputOdptToken = it },
                            label = { Text("ODPT APIトークン (任意: acl:consumerKey)") },
                            placeholder = { Text("odpt.org のURLを使用する場合のみ入力") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = inputCustomOperatorName,
                            onValueChange = { inputCustomOperatorName = it },
                            label = { Text("事業者名 (任意: 空欄でagency.txtから自動判定)") },
                            placeholder = { Text("例: 京王バス / 西東京バス / 関東鉄道バス / 茨城交通") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = inputCustomPrefix,
                            onValueChange = { inputCustomPrefix = it },
                            label = { Text("カスタムプレフィックス (任意: 空欄で自動生成)") },
                            placeholder = { Text("例: GTFS_CUSTOM_BUS:") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val targetUrl = inputGtfsUrl.trim()
                            val token = inputOdptToken.trim()
                            val opName = inputCustomOperatorName.trim()
                            val prefStr = inputCustomPrefix.trim()
                            showGtfsUrlDialog = false
                            onChange(preferences.copy(
                                customManifestUrl = targetUrl,
                                odptApiKey = if (token.isNotBlank()) token else preferences.odptApiKey
                            ))
                            if (targetUrl.isNotBlank()) {
                                scope.launch {
                                    isCheckingOrUpdating = true
                                    updateProgressPercent = 5
                                    updateStatusMessage = "指定されたURLからGTFS・時刻表データを取得中…"
                                    val res = GtfsImporter.importFromUrl(
                                        context = context,
                                        urlString = targetUrl,
                                        odptToken = token.ifBlank { null },
                                        customPrefix = prefStr.ifBlank { null },
                                        customOperatorName = opName.ifBlank { null }
                                    ) { msg, pct ->
                                        updateStatusMessage = msg
                                        updateProgressPercent = pct
                                    }
                                    when (res) {
                                        is UpdateApplyResult.Success -> {
                                            val validPart = if (res.validityText.isNotBlank()) " / 有効期間: ${res.validityText}" else ""
                                            updateStatusMessage = "URLからGTFS・時刻表データを更新しました: ${res.version}（計${res.tripCount}便$validPart）"
                                            availableUpdate = null
                                            refreshTimetableSummary()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is UpdateApplyResult.Failure -> {
                                            updateStatusMessage = "URL更新エラー: ${res.message}"
                                        }
                                    }
                                    isCheckingOrUpdating = false
                                }
                            }
                        }
                    ) {
                        Text("取得して更新")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(
                            onClick = {
                                onChange(preferences.copy(customManifestUrl = inputGtfsUrl.trim()))
                                showGtfsUrlDialog = false
                            }
                        ) {
                            Text("URLのみ保存")
                        }
                        TextButton(onClick = { showGtfsUrlDialog = false }) {
                            Text("キャンセル")
                        }
                    }
                }
            )
        }

        if (showGtfsCatalogDialog) {
            AlertDialog(
                onDismissRequest = { showGtfsCatalogDialog = false },
                title = { Text("公開GTFSカタログ") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "公開されているGTFS時刻表を追加できます。",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = inputOdptToken,
                            onValueChange = {
                                inputOdptToken = it
                                onChange(preferences.copy(odptApiKey = it.trim()))
                            },
                            label = { Text("ODPT APIトークン (要トークン事業者用)") },
                            placeholder = { Text("developer.odpt.org の acl:consumerKey") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(300.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(GtfsFeedParser.OPEN_DATA_PRESETS.size) { index ->
                                val preset = GtfsFeedParser.OPEN_DATA_PRESETS[index]
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                            Text(
                                                "${preset.operatorName} [${preset.region}]",
                                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold)
                                            )
                                            Text(
                                                preset.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Button(
                                            onClick = {
                                                val token = inputOdptToken.trim()
                                                if (preset.requiresOdptToken && token.isBlank()) {
                                                    // トークン未入力時はURL指定ダイアログへプリセットを引き継いで開く
                                                    inputGtfsUrl = preset.url
                                                    inputCustomOperatorName = preset.operatorName
                                                    inputCustomPrefix = preset.prefix
                                                    showGtfsCatalogDialog = false
                                                    showGtfsUrlDialog = true
                                                } else {
                                                    showGtfsCatalogDialog = false
                                                    scope.launch {
                                                        isCheckingOrUpdating = true
                                                        updateProgressPercent = 5
                                                        updateStatusMessage = "「${preset.operatorName}」の公式GTFSデータを取得・解析中…"
                                                        val res = GtfsImporter.importFromUrl(
                                                            context = context,
                                                            urlString = preset.url,
                                                            odptToken = if (preset.requiresOdptToken) token.ifBlank { null } else null,
                                                            customPrefix = preset.prefix,
                                                            customOperatorName = preset.operatorName
                                                        ) { msg, pct ->
                                                            updateStatusMessage = msg
                                                            updateProgressPercent = pct
                                                        }
                                                        when (res) {
                                                            is UpdateApplyResult.Success -> {
                                                                val validPart = if (res.validityText.isNotBlank()) " / 有効期間: ${res.validityText}" else ""
                                                                updateStatusMessage = "${preset.operatorName} をインポートしました: 計${res.tripCount}便$validPart"
                                                                availableUpdate = null
                                                                refreshTimetableSummary()
                                                                refreshSavedData()
                                                                onMapUpdated()
                                                            }
                                                            is UpdateApplyResult.Failure -> {
                                                                updateStatusMessage = "${preset.operatorName} の取得エラー: ${res.message}"
                                                            }
                                                        }
                                                        isCheckingOrUpdating = false
                                                    }
                                                }
                                            },
                                            modifier = Modifier.height(32.dp),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp)
                                        ) {
                                            Text(if (preset.requiresOdptToken && inputOdptToken.isBlank()) "設定" else "追加", style = MaterialTheme.typography.labelSmall)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showGtfsCatalogDialog = false }) {
                        Text("閉じる")
                    }
                }
            )
        }

        if (showChangelogDialog) {
            var selectedCategory by remember { mutableStateOf<ChangeCategory?>(null) }
            val filteredEntries = remember(selectedCategory) { AppChangelog.filterByCategory(selectedCategory) }
            AlertDialog(
                onDismissRequest = { showChangelogDialog = false },
                title = {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "変更ログ・修正履歴",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "全${filteredEntries.size}件を表示中",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedCategory == null,
                                onClick = { selectedCategory = null },
                                label = { Text("すべて (${AppChangelog.entries.size})", style = MaterialTheme.typography.labelSmall) }
                            )
                            ChangeCategory.entries.forEach { cat ->
                                val count = AppChangelog.filterByCategory(cat).size
                                if (count > 0) {
                                    FilterChip(
                                        selected = selectedCategory == cat,
                                        onClick = { selectedCategory = if (selectedCategory == cat) null else cat },
                                        label = { Text("${cat.label} ($count)", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(380.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(filteredEntries.size, key = { filteredEntries[it].id }) { idx ->
                                val entry = filteredEntries[idx]
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                    border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Surface(
                                                shape = RoundedCornerShape(5.dp),
                                                color = Color(entry.category.badgeColorArgb).copy(alpha = 0.16f)
                                            ) {
                                                Text(
                                                    text = entry.category.label,
                                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                    fontWeight = FontWeight.Bold,
                                                    color = Color(entry.category.badgeColorArgb),
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                            Text(
                                                text = entry.date,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = entry.title,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = entry.summary,
                                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 17.sp),
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (entry.modifiedFiles.isNotEmpty()) {
                                            HorizontalDivider(
                                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
                                                modifier = Modifier.padding(vertical = 2.dp)
                                            )
                                            Text(
                                                text = "修正箇所:",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                entry.modifiedFiles.forEach { filePath ->
                                                    Text(
                                                        text = "• $filePath",
                                                        style = MaterialTheme.typography.labelSmall.copy(
                                                            fontFamily = FontFamily.Monospace,
                                                            fontSize = 10.5.sp
                                                        ),
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showChangelogDialog = false }) {
                        Text("閉じる")
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(
                                ClipData.newPlainText(
                                    "OfflineTransitMap Changelog",
                                    AppChangelog.formatAsPlainText(filteredEntries)
                                )
                            )
                            Toast.makeText(context, "表示中の変更ログをコピーしました", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Text("ログをコピー")
                    }
                }
            )
        }

        if (showBaseUrlDialog) {
            AlertDialog(
                onDismissRequest = { showBaseUrlDialog = false },
                title = { Text("地図・道路データの配信元ベースURL設定") },
                text = {
                    Column {
                        Text("地図・道路データの配信元URLを設定します（空欄で既定値）。")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = inputBaseUrl,
                            onValueChange = { inputBaseUrl = it },
                            label = { Text("ベースURL") },
                            placeholder = { Text(KantoPrefectures.DEFAULT_BASE_URL) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            onChange(preferences.copy(customMapBaseUrl = inputBaseUrl.trim()))
                            showBaseUrlDialog = false
                        }
                    ) {
                        Text("保存")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showBaseUrlDialog = false }) {
                        Text("キャンセル")
                    }
                }
            )
        }

        urlDialogPrefecture?.let { pref ->
            AlertDialog(
                onDismissRequest = { urlDialogPrefecture = null },
                title = { Text("${pref.name}の地図URL指定ダウンロード") },
                text = {
                    Column {
                        Text("PMTiles ファイル（${pref.fileName}）のダウンロードURLを入力してください。")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = inputCustomUrl,
                            onValueChange = { inputCustomUrl = it },
                            label = { Text("ダウンロードURL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val urlToDownload = inputCustomUrl.trim()
                            urlDialogPrefecture = null
                            if (urlToDownload.isNotBlank()) {
                                downloadingPrefectureId = pref.id
                                mapDownloadPercent = 0
                                mapActionMessage = "${pref.name}の地図をダウンロード中…"
                                scope.launch {
                                    val result = MapDownloadManager.downloadPrefecture(context, pref, urlToDownload) { p ->
                                        mapDownloadPercent = p
                                    }
                                    when (result) {
                                        is MapDownloadResult.Success -> {
                                            mapActionMessage = "${pref.name}の地図ダウンロード完了"
                                            refreshPrefectureStates()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is MapDownloadResult.Failure -> {
                                            mapActionMessage = "${pref.name}の地図ダウンロード失敗: ${result.message}"
                                        }
                                    }
                                    downloadingPrefectureId = null
                                }
                            }
                        }
                    ) {
                        Text("ダウンロード")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { urlDialogPrefecture = null }) {
                        Text("キャンセル")
                    }
                }
            )
        }

        roadUrlDialogPrefecture?.let { pref ->
            AlertDialog(
                onDismissRequest = { roadUrlDialogPrefecture = null },
                title = { Text("${pref.name}の道路データURL指定ダウンロード") },
                text = {
                    Column {
                        Text("SQLite 道路データファイル（${pref.roadFileName}）のダウンロードURLを入力してください。")
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = inputCustomRoadUrl,
                            onValueChange = { inputCustomRoadUrl = it },
                            label = { Text("ダウンロードURL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val urlToDownload = inputCustomRoadUrl.trim()
                            roadUrlDialogPrefecture = null
                            if (urlToDownload.isNotBlank()) {
                                downloadingRoadPrefectureId = pref.id
                                roadDownloadPercent = 0
                                roadActionMessage = "${pref.name}の道路データをダウンロード中…"
                                scope.launch {
                                    val result = RoadDownloadManager.downloadRoad(context, pref, urlToDownload) { p ->
                                        scope.launch(Dispatchers.Main) { roadDownloadPercent = p }
                                    }
                                    when (result) {
                                        is RoadDownloadResult.Success -> {
                                            roadActionMessage = "${pref.name}の道路データダウンロード完了"
                                            refreshPrefectureStates()
                                            refreshSavedData()
                                            onMapUpdated()
                                        }
                                        is RoadDownloadResult.Failure -> {
                                            roadActionMessage = "${pref.name}の道路データダウンロード失敗: ${result.message}"
                                        }
                                    }
                                    downloadingRoadPrefectureId = null
                                }
                            }
                        }
                    ) {
                        Text("ダウンロード")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { roadUrlDialogPrefecture = null }) {
                        Text("キャンセル")
                    }
                }
            )
        }

        if (showDataNoteDialog && dataNote.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { showDataNoteDialog = false },
                title = {
                    Text(
                        text = "収録ダイヤ・データ詳細",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                },
                text = {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = dataNote,
                            style = MaterialTheme.typography.bodySmall.copy(lineHeight = 20.sp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showDataNoteDialog = false }) {
                        Text("閉じる", fontWeight = FontWeight.SemiBold)
                    }
                }
            )
        }
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    val headerColor = if (isDark) MapsPalette.BlueDark else MapsPalette.Blue

    // Google マップの設定のように、白い面を全幅で並べ、セクション間は太めの区切りで分ける
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            color = headerColor,
            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 6.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = tween(190, easing = FastOutSlowInEasing))
                .padding(start = 20.dp, end = 20.dp, bottom = 14.dp)
        ) {
            content()
        }
        androidx.compose.foundation.layout.Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(8.dp)
                .background(cs.surfaceContainer)
        )
    }
}

@Composable
private fun SettingNote(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun SettingSwitch(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (detail.isNotBlank()) {
                Spacer(Modifier.height(3.dp))
                SettingNote(detail)
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = null
        )
    }
}

/**
 * ダウンロード・更新処理が進行中であることを一目で伝えるアニメーション付き進捗カード。
 * - 左側に常時回転するスピナー（0%接続中・検証中でも静止して見えない）
 * - 太めの角丸バー＋なめらかな進捗アニメーション＋光沢シマー走査
 * - MB進捗・転送速度（MB/s）・残り推定時間（ETA）・キャンセル操作に対応
 */
@Composable
private fun DownloadProgressCard(
    title: String,
    percent: Int, // -1 または 0 の場合は接続中・準備中の不定アニメーションバーを表示
    subtitleLeft: String = "",
    subtitleRight: String = "",
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val isDeterminate = percent in 1..100
    val animatedProgress by animateFloatAsState(
        targetValue = (percent.coerceIn(0, 100) / 100f),
        animationSpec = tween(durationMillis = 220, easing = FastOutSlowInEasing),
        label = "dl_progress"
    )
    val shimmerTransition = rememberInfiniteTransition(label = "dl_shimmer")
    val shimmerPhase by shimmerTransition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1250, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dl_shimmer_phase"
    )

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = cs.primaryContainer.copy(alpha = 0.34f),
        border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.28f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.2.dp,
                        color = cs.primary
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = cs.primary
                    ) {
                        Text(
                            text = if (isDeterminate) "$percent%" else "処理中",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.ExtraBold,
                            color = cs.onPrimary,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                    if (onCancel != null) {
                        TextButton(
                            onClick = onCancel,
                            contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
                            modifier = Modifier.height(26.dp)
                        ) {
                            Text("中止", style = MaterialTheme.typography.labelSmall, color = cs.error)
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            if (isDeterminate) {
                // 確定進捗バー＋走査シマー光沢（動いていることが一目でわかる）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(cs.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(animatedProgress.coerceIn(0.02f, 1f))
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(5.dp))
                            .background(
                                Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0f to cs.primary,
                                        (shimmerPhase - 0.18f).coerceIn(0f, 1f) to cs.primary,
                                        shimmerPhase.coerceIn(0f, 1f) to cs.primary.copy(alpha = 0.55f),
                                        (shimmerPhase + 0.18f).coerceIn(0f, 1f) to cs.primary,
                                        1f to cs.primary
                                    )
                                )
                            )
                    )
                }
            } else {
                // 0% 接続中・準備中も必ず流れる不定アニメーションバーを表示
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp)),
                    color = cs.primary,
                    trackColor = cs.surfaceVariant
                )
            }

            if (subtitleLeft.isNotBlank() || subtitleRight.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = subtitleLeft,
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    if (subtitleRight.isNotBlank()) {
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = subtitleRight,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.primary,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}
