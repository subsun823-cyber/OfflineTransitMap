package com.example.offlinetransitmap

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class MapsQuickChipItem(
    val label: String,
    val icon: ImageVector,
    val accent: Color,
    val category: PlaceCategory? = null,
    val keyword: String? = null
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaceSearchScreen(
    searcher: PlaceSearcher,
    currentLocation: Pair<Double, Double>?,
    initialQuery: String = "",
    aiFuzzyEnabled: Boolean = true,
    geminiApiKey: String = "",
    onUpdateAiConfig: ((Boolean, String) -> Unit)? = null,
    onSelectPlace: (PlaceSearchResult) -> Unit,
    onOpenSavedItinerary: ((SavedOfflineItinerary) -> Unit)? = null,
    onOpenTripPlanner: (() -> Unit)? = null,
    onClose: () -> Unit
) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current

    var query by remember { mutableStateOf(initialQuery) }
    var selectedCategory by remember { mutableStateOf<PlaceCategory?>(null) }
    var results by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    var aiAnalysis by remember { mutableStateOf<AiQueryAnalysis?>(null) }
    var isSearching by remember { mutableStateOf(false) }
    var isAiAnalyzing by remember { mutableStateOf(false) }
    var isCloudAiAnalyzing by remember { mutableStateOf(false) }
    var aiProgressMessage by remember { mutableStateOf<String?>(null) }
    var showAiConfigDialog by remember { mutableStateOf(false) }
    var savedItineraries by remember { mutableStateOf(OfflineRouteBookmarkRepository.getSavedItineraries(context)) }
    var recentPlaces by remember { mutableStateOf(OfflineRouteBookmarkRepository.getRecentPlaces(context)) }
    val homePin = remember { DailyOfflineRepository.getHome(context) }
    val workPin = remember { DailyOfflineRepository.getWork(context) }
    val savedTripPlanCount = remember(query) { TripPlanRepository.getSavedPlans(context).size }

    val focusRequester = remember { FocusRequester() }
    val latestLocation by androidx.compose.runtime.rememberUpdatedState(currentLocation)

    // currentLocation の毎秒GPS更新で検索・GSI・Gemini APIが再発火しないよう、位置は latestLocation で参照する
    LaunchedEffect(query, selectedCategory, aiFuzzyEnabled, geminiApiKey) {
        val locSnapshot = latestLocation
        val trimmedQuery = query.trim()
        isCloudAiAnalyzing = false
        if (trimmedQuery.isNotEmpty()) {
            isSearching = true
            isAiAnalyzing = aiFuzzyEnabled
            if (aiFuzzyEnabled) {
                val preview = SmartAiPlaceSearchEngine.analyzeQueryOnDevice(trimmedQuery)
                aiProgressMessage = if (preview.isCompositeAreaTarget && preview.areaHint != null) {
                    val targetName = preview.canonicalBrand ?: preview.targetHint ?: trimmedQuery
                    "「${preview.areaHint}」周辺の「$targetName」を検索中…"
                } else {
                    "「$trimmedQuery」を検索中…"
                }
            } else {
                aiProgressMessage = "「$trimmedQuery」を検索中…"
            }
            kotlinx.coroutines.delay(180)
        } else {
            isSearching = true
            isAiAnalyzing = false
            aiProgressMessage = null
        }

        // 1. まず端末処理型簡易AI + オフライン住所特定で即座に検索を実行
        val isAddressQuery = selectedCategory == null && AddressGeocodingEngine.isAddressLikeQuery(trimmedQuery)
        fun toSearchResult(item: PlaceItem): PlaceSearchResult {
            val distM = locSnapshot?.let { (cLat, cLon) ->
                calcDistanceMeters(cLat, cLon, item.lat, item.lon)
            }
            val distTxt = distM?.let {
                if (it >= 1000) "%.1fkm".format(it / 1000.0) else "${it}m"
            } ?: ""
            return PlaceSearchResult(
                place = item,
                distanceMeters = distM,
                distanceText = distTxt
            )
        }

        val (localResponse, offlineAddrResult) = withContext(Dispatchers.Default) {
            val resp = searcher.searchWithAi(
                query = query,
                currentLat = locSnapshot?.first,
                currentLon = locSnapshot?.second,
                categoryFilter = selectedCategory,
                limit = 40,
                aiFuzzyEnabled = aiFuzzyEnabled,
                geminiApiKey = ""
            )
            val offAddr = if (isAddressQuery) {
                AddressGeocodingEngine.resolveOfflineAddress(PoiDatabase.open(context)?.db, trimmedQuery)
                    ?.let { toSearchResult(it) }
            } else null
            Pair(resp, offAddr)
        }
        val baseResults = if (offlineAddrResult != null) {
            listOf(offlineAddrResult) + localResponse.results.filterNot { it.place.id == offlineAddrResult.place.id }
        } else {
            localResponse.results
        }
        results = baseResults
        aiAnalysis = localResponse.aiAnalysis
        isSearching = false
        isAiAnalyzing = false
        aiProgressMessage = null

        // 1.5. 住所クエリかつオンライン時は国土地理院APIで番地・号までピンポイント特定
        var pinnedAddressResults: List<PlaceSearchResult> = listOfNotNull(offlineAddrResult)
        if (isAddressQuery && !NetworkStatusHelper.isOffline(context)) {
            val onlineAddrs = withContext(Dispatchers.IO) {
                AddressGeocodingEngine.geocodeOnlineAddress(context, trimmedQuery, maxResults = 5)
                    .map { toSearchResult(it) }
            }
            if (onlineAddrs.isNotEmpty()) {
                pinnedAddressResults = onlineAddrs
                val filteredBase = baseResults.filterNot { it.place.id.startsWith("addr_offline_") }
                results = onlineAddrs + filteredBase
            }
        }

        // 2. Gemini APIキー設定済み＋オンライン高速通信時のみバックグラウンドでクラウド照合
        if (aiFuzzyEnabled &&
            geminiApiKey.isNotBlank() &&
            trimmedQuery.length >= 3 &&
            !NetworkStatusHelper.isOfflineOrSlow(context)
        ) {
            isCloudAiAnalyzing = true
            aiProgressMessage = "オンライン候補を照合中…"
            kotlinx.coroutines.delay(420)
            val cloudResponse = withContext(Dispatchers.IO) {
                searcher.searchWithAi(
                    query = query,
                    currentLat = locSnapshot?.first,
                    currentLon = locSnapshot?.second,
                    categoryFilter = selectedCategory,
                    limit = 40,
                    aiFuzzyEnabled = true,
                    geminiApiKey = geminiApiKey
                )
            }
            if (cloudResponse.results.isNotEmpty()) {
                val pinnedIds = pinnedAddressResults.map { it.place.id }.toHashSet()
                results = pinnedAddressResults + cloudResponse.results.filterNot { it.place.id in pinnedIds }
                aiAnalysis = cloudResponse.aiAnalysis
            }
            isCloudAiAnalyzing = false
            aiProgressMessage = null
        }
    }

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
    }

    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    val hairline = cs.outlineVariant.copy(alpha = 0.6f)
    val pillBg = if (isDark) cs.surfaceVariant.copy(alpha = 0.72f) else Color.White

    val quickChips = remember {
        listOf(
            MapsQuickChipItem("駅", AppIcons.Train, Color(0xFF1B4F9C), category = PlaceCategory.STATION),
            MapsQuickChipItem("バス停", AppIcons.Bus, Color(0xFF0F766E), category = PlaceCategory.BUS_STOP),
            MapsQuickChipItem("コンビニ", AppIcons.Store, Color(0xFF0284C7), keyword = "コンビニ"),
            MapsQuickChipItem("病院", AppIcons.Hospital, Color(0xFFDC2626), keyword = "病院"),
            MapsQuickChipItem("カフェ", AppIcons.Cafe, Color(0xFFA16207), keyword = "カフェ"),
            MapsQuickChipItem("商業施設", AppIcons.Store, Color(0xFFD97706), category = PlaceCategory.COMMERCIAL),
            MapsQuickChipItem("公園", AppIcons.Park, Color(0xFF15803D), category = PlaceCategory.PARK),
            MapsQuickChipItem("観光", AppIcons.Flag, Color(0xFFBE185D), category = PlaceCategory.LANDMARK),
            MapsQuickChipItem("薬局", AppIcons.Pharmacy, Color(0xFFC81E68), keyword = "ドラッグストア"),
            MapsQuickChipItem("公共", AppIcons.Info, Color(0xFF0369A1), category = PlaceCategory.FACILITY)
        )
    }

    fun selectSavedSpot(pin: SavedSpotPin, label: String) {
        val dist = currentLocation?.let { (cLat, cLon) ->
            calcDistanceMeters(cLat, cLon, pin.lat, pin.lon)
        }
        val walkMin = dist?.let { walkDurationMinutes(it) }
        val item = PlaceItem(
            id = "saved_spot_${label}_${pin.name}",
            name = pin.name,
            kana = "",
            category = PlaceCategory.FACILITY,
            lat = pin.lat,
            lon = pin.lon,
            detail = pin.detail.ifBlank { label }
        )
        onSelectPlace(
            PlaceSearchResult(
                place = item,
                distanceMeters = dist,
                durationMinutes = walkMin,
                distanceText = dist?.let { formatDistance(it) } ?: "",
                durationText = walkMin?.let { formatDuration(it) } ?: ""
            )
        )
    }

    Surface(
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
        color = cs.surface
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // 1. Google Maps スタイルの一体型ピル検索バーヘッダー
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surface)
                    .statusBarsPadding()
                    .padding(top = 10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(28.dp),
                    color = pillBg,
                    shadowElevation = if (isDark) 2.dp else 3.dp,
                    border = BorderStroke(1.dp, if (query.isNotEmpty()) cs.primary.copy(alpha = 0.55f) else hairline),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp)
                        .height(50.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onClose,
                            modifier = Modifier.size(42.dp)
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "戻る",
                                tint = cs.onSurface,
                                modifier = Modifier.size(22.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .padding(horizontal = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (query.isEmpty()) {
                                Text(
                                    text = "ここを検索（駅・施設・住所）",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { query = it },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(
                                    color = cs.onSurface,
                                    fontWeight = FontWeight.Normal
                                ),
                                cursorBrush = SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .focusRequester(focusRequester)
                            )
                        }

                        AnimatedVisibility(
                            visible = isSearching || isAiAnalyzing || isCloudAiAnalyzing,
                            enter = fadeIn(tween(150)),
                            exit = fadeOut(tween(150))
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .size(18.dp),
                                strokeWidth = 2.dp,
                                color = cs.primary
                            )
                        }

                        AnimatedVisibility(
                            visible = query.isNotEmpty(),
                            enter = fadeIn(tween(140)),
                            exit = fadeOut(tween(120))
                        ) {
                            IconButton(
                                onClick = {
                                    query = ""
                                    selectedCategory = null
                                },
                                modifier = Modifier.size(38.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Clear,
                                    contentDescription = "クリア",
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }

                        if (onUpdateAiConfig != null) {
                            IconButton(
                                onClick = { showAiConfigDialog = true },
                                modifier = Modifier.size(40.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Tune,
                                    contentDescription = "検索設定",
                                    tint = if (aiFuzzyEnabled) cs.primary else cs.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // 2. Google Maps 風の横スクロール カテゴリ・周辺ショートカットチップ
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (chip in quickChips) {
                        val isSelected = (chip.category != null && selectedCategory == chip.category) ||
                            (chip.keyword != null && query.trim() == chip.keyword)
                        val bgColor by animateColorAsState(
                            targetValue = if (isSelected) cs.primary else if (isDark) cs.surfaceVariant.copy(alpha = 0.55f) else Color.White,
                            animationSpec = tween(160, easing = FastOutSlowInEasing),
                            label = "chip_bg"
                        )
                        val fgColor by animateColorAsState(
                            targetValue = if (isSelected) cs.onPrimary else cs.onSurface,
                            animationSpec = tween(160, easing = FastOutSlowInEasing),
                            label = "chip_fg"
                        )
                        Surface(
                            onClick = {
                                if (chip.category != null) {
                                    selectedCategory = if (selectedCategory == chip.category) null else chip.category
                                } else if (chip.keyword != null) {
                                    selectedCategory = null
                                    query = if (query.trim() == chip.keyword) "" else chip.keyword
                                }
                            },
                            shape = RoundedCornerShape(20.dp),
                            color = bgColor,
                            border = if (isSelected) null else BorderStroke(0.85.dp, hairline)
                        ) {
                            Row(
                                modifier = Modifier.padding(start = 10.dp, end = 13.dp, top = 7.dp, bottom = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = chip.icon,
                                    contentDescription = null,
                                    tint = if (isSelected) cs.onPrimary else chip.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = chip.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                    color = fgColor
                                )
                            }
                        }
                    }
                }

                // 検索進捗バー / 絞り込みインサイト（必要な時だけ滑らかに展開）
                AnimatedVisibility(
                    visible = isSearching || isAiAnalyzing || isCloudAiAnalyzing,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140))
                ) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp),
                        color = cs.primary,
                        trackColor = cs.surfaceVariant
                    )
                }

                val insightText = aiAnalysis?.aiInsightLabel
                AnimatedVisibility(
                    visible = !(isAiAnalyzing || isCloudAiAnalyzing) && aiFuzzyEnabled && !insightText.isNullOrBlank() && query.isNotBlank(),
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(140)) + fadeOut(tween(120))
                ) {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        shape = RoundedCornerShape(10.dp),
                        color = cs.primaryContainer.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = cs.onPrimaryContainer,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = insightText.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = cs.onPrimaryContainer,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                val activeProgressMsg = aiProgressMessage
                AnimatedVisibility(
                    visible = (isAiAnalyzing || isCloudAiAnalyzing) && !activeProgressMsg.isNullOrBlank(),
                    enter = expandVertically(tween(160)) + fadeIn(tween(140)),
                    exit = shrinkVertically(tween(120)) + fadeOut(tween(120))
                ) {
                    Text(
                        text = activeProgressMsg.orEmpty(),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp)
                    )
                }

                HorizontalDivider(color = hairline.copy(alpha = 0.7f), thickness = 0.7.dp)
            }

            // 3. 検索結果・履歴リスト（Google Maps リスト構成）
            if (isSearching && results.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = 56.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp, color = cs.primary)
                        Text(
                            text = "検索中…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            } else if (results.isEmpty() && query.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(28.dp),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 40.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(52.dp)
                                .clip(CircleShape)
                                .background(cs.surfaceVariant.copy(alpha = 0.7f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Search,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(26.dp)
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "該当する場所が見つかりません",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface
                        )
                        Text(
                            text = "別のキーワードや住所・駅名でお試しください",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            } else {
                val showAiBadgeOnRows = aiFuzzyEnabled && (aiAnalysis?.isCompositeAreaTarget == true || aiAnalysis?.canonicalBrand != null)
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp)
                ) {
                    if (query.isBlank() && selectedCategory == null) {
                        // A. Google Maps 風 登録スポット（自宅・職場）ショートカット行
                        if (homePin != null || workPin != null) {
                            item(key = "home_work_shortcuts") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(horizontal = 16.dp, vertical = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (homePin != null) {
                                        MapsPinnedShortcutPill(
                                            label = "自宅",
                                            sublabel = homePin.name,
                                            icon = AppIcons.Home,
                                            accent = cs.primary,
                                            onClick = { selectSavedSpot(homePin, "自宅") }
                                        )
                                    }
                                    if (workPin != null) {
                                        MapsPinnedShortcutPill(
                                            label = "職場",
                                            sublabel = workPin.name,
                                            icon = AppIcons.Work,
                                            accent = cs.tertiary,
                                            onClick = { selectSavedSpot(workPin, "職場") }
                                        )
                                    }
                                }
                                HorizontalDivider(color = cs.surfaceVariant.copy(alpha = 0.8f), thickness = 6.dp)
                            }
                        }

                        // B. おでかけ行程表（Google Maps アクション行スタイル＋コバルト→ティールバッジ）
                        if (onOpenTripPlanner != null) {
                            item(key = "trip_planner_entry") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(onClick = onOpenTripPlanner)
                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(38.dp)
                                            .clip(CircleShape)
                                            .background(brandGradient()),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Itinerary,
                                            contentDescription = null,
                                            tint = Color.White,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "おでかけ行程表を作成",
                                            style = MaterialTheme.typography.bodyLarge,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurface
                                        )
                                        Text(
                                            text = "エリア・時間帯から立寄り順と時刻表をまとめて提案",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (savedTripPlanCount > 0) {
                                        Surface(
                                            shape = RoundedCornerShape(10.dp),
                                            color = cs.primaryContainer
                                        ) {
                                            Text(
                                                text = "${savedTripPlanCount}件",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = cs.onPrimaryContainer,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                            )
                                        }
                                    } else {
                                        Icon(
                                            imageVector = AppIcons.ChevronRight,
                                            contentDescription = null,
                                            tint = cs.onSurfaceVariant.copy(alpha = 0.6f),
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                                HorizontalDivider(color = cs.surfaceVariant.copy(alpha = 0.8f), thickness = 6.dp)
                            }
                        }

                        // C. 最近の検索履歴（Google Maps の象徴的な時計アイコン行）
                        if (recentPlaces.isNotEmpty()) {
                            item(key = "header_recent_places") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "最近",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface
                                    )
                                    TextButton(
                                        onClick = {
                                            OfflineRouteBookmarkRepository.clearRecentPlaces(context)
                                            recentPlaces = emptyList()
                                        },
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            "履歴を消去",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = cs.primary
                                        )
                                    }
                                }
                            }
                            items(recentPlaces.take(8), key = { "recent_place_${it.id}" }, contentType = { "recent_row" }) { rp ->
                                val dist = currentLocation?.let {
                                    calcDistanceMeters(it.first, it.second, rp.lat, rp.lon)
                                }
                                val walkMin = dist?.let { walkDurationMinutes(it) }
                                val resItem = PlaceSearchResult(
                                    place = rp,
                                    distanceMeters = dist,
                                    durationMinutes = walkMin,
                                    distanceText = dist?.let { formatDistance(it) } ?: "",
                                    durationText = walkMin?.let { formatDuration(it) } ?: ""
                                )
                                GoogleMapsPlaceRow(
                                    item = resItem,
                                    isRecent = true,
                                    isAiIdentified = false,
                                    modifier = Modifier.animateItem(),
                                    onClick = {
                                        OfflineRouteBookmarkRepository.recordRecentPlace(context, rp)
                                        onSelectPlace(resItem)
                                    }
                                )
                                HorizontalDivider(
                                    color = hairline.copy(alpha = 0.5f),
                                    thickness = 0.6.dp,
                                    modifier = Modifier.padding(start = 70.dp, end = 16.dp)
                                )
                            }
                            item(key = "section_gap_recent") {
                                HorizontalDivider(color = cs.surfaceVariant.copy(alpha = 0.8f), thickness = 6.dp)
                            }
                        }

                        // D. 保存済みの経路（ブックマーク）
                        if (savedItineraries.isNotEmpty() && onOpenSavedItinerary != null) {
                            item(key = "header_saved_routes") {
                                Text(
                                    text = "保存済みの経路",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 6.dp)
                                )
                            }
                            items(savedItineraries, key = { "saved_itin_${it.id}" }, contentType = { "saved_itin" }) { saved ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .animateItem()
                                        .clickable { onOpenSavedItinerary(saved) }
                                        .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(cs.primaryContainer.copy(alpha = 0.75f)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = AppIcons.Bookmark,
                                            contentDescription = null,
                                            tint = cs.primary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    Spacer(Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${saved.originName} → ${saved.destName}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            color = cs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val farePart = (saved.itinerary.fare ?: saved.itinerary.knownFare.takeIf { it > 0 })?.let { " · IC ${it}円" } ?: ""
                                        Text(
                                            text = "${hm(saved.itinerary.departure)} → ${hm(saved.itinerary.arrival)} · 乗換${saved.itinerary.transfers}回$farePart",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            OfflineRouteBookmarkRepository.removeSavedItinerary(context, saved.id)
                                            savedItineraries = OfflineRouteBookmarkRepository.getSavedItineraries(context)
                                        },
                                        modifier = Modifier.size(34.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Clear,
                                            contentDescription = "保存解除",
                                            modifier = Modifier.size(16.dp),
                                            tint = cs.onSurfaceVariant
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    color = hairline.copy(alpha = 0.5f),
                                    thickness = 0.6.dp,
                                    modifier = Modifier.padding(start = 68.dp, end = 16.dp)
                                )
                            }
                            item(key = "section_gap_saved") {
                                HorizontalDivider(color = cs.surfaceVariant.copy(alpha = 0.8f), thickness = 6.dp)
                            }
                        }

                        // E. 周辺のスポット見出し
                        if (results.isNotEmpty()) {
                            item(key = "header_nearby_all") {
                                Text(
                                    text = if (currentLocation != null) "周辺の駅・スポット" else "主要な駅・スポット",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp)
                                )
                            }
                        }
                    }

                    // 検索結果リスト（Google Maps オートコンプリート行）
                    items(results, key = { it.place.id }, contentType = { "place_row" }) { item ->
                        GoogleMapsPlaceRow(
                            item = item,
                            isRecent = false,
                            isAiIdentified = showAiBadgeOnRows,
                            modifier = Modifier.animateItem(),
                            onClick = {
                                OfflineRouteBookmarkRepository.recordRecentPlace(context, item.place)
                                onSelectPlace(item)
                            }
                        )
                        HorizontalDivider(
                            color = hairline.copy(alpha = 0.5f),
                            thickness = 0.6.dp,
                            modifier = Modifier.padding(start = 70.dp, end = 16.dp)
                        )
                    }
                }
            }
        }
    }

    // 検索補助の設定ダイアログ
    if (showAiConfigDialog && onUpdateAiConfig != null) {
        var tempEnabled by remember(aiFuzzyEnabled) { mutableStateOf(aiFuzzyEnabled) }
        var tempApiKey by remember(geminiApiKey) { mutableStateOf(geminiApiKey) }
        AlertDialog(
            onDismissRequest = { showAiConfigDialog = false },
            title = {
                Text(
                    "検索補助の設定",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                            Text("表記ゆれ・複合語検索を有効にする", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                "「地名＋店舗名」や略称から周辺の該当施設を絞り込みます。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = tempEnabled, onCheckedChange = { tempEnabled = it })
                    }

                    HorizontalDivider()

                    Text(
                        "Gemini APIキー（任意）",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        "未設定でもオフラインで動作します。キーを設定するとオンライン時の候補精度が向上します。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = tempApiKey,
                        onValueChange = { tempApiKey = it },
                        placeholder = { Text("APIキーを入力（任意）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        onUpdateAiConfig(tempEnabled, tempApiKey.trim())
                        showAiConfigDialog = false
                    }
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAiConfigDialog = false }) {
                    Text("キャンセル")
                }
            }
        )
    }
}

@Composable
private fun MapsPinnedShortcutPill(
    label: String,
    sublabel: String,
    icon: ImageVector,
    accent: Color,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = cs.surfaceVariant.copy(alpha = 0.45f),
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.6f))
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(17.dp)
                )
            }
            Column {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
                Text(
                    text = sublabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/**
 * Google Maps Android 準拠の検索候補・履歴行：
 * 左側に円形アイコン＋直下に距離表示、中央に名称＋住所/カテゴリ、右端に控えめな矢印。
 */
@Composable
private fun GoogleMapsPlaceRow(
    item: PlaceSearchResult,
    isRecent: Boolean,
    isAiIdentified: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val accent = placeCategoryAccent(item.place.category)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(start = 14.dp, end = 16.dp, top = 11.dp, bottom = 11.dp)
    ) {
        // 左列：円形アイコン＋直下に距離（Google Maps スタイル）
        Column(
            modifier = Modifier.width(46.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (isRecent) cs.surfaceVariant.copy(alpha = 0.85f) else accent.copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isRecent) AppIcons.Clock else AppIcons.forPlaceCategory(item.place.category),
                    contentDescription = null,
                    tint = if (isRecent) cs.onSurfaceVariant else accent,
                    modifier = Modifier.size(18.dp)
                )
            }
            if (item.distanceText.isNotBlank()) {
                Text(
                    text = item.distanceText,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }

        Spacer(Modifier.width(10.dp))

        // 中央列：施設名＋カテゴリ・詳細・徒歩目安
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.place.name,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isAiIdentified) {
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .background(cs.primaryContainer, RoundedCornerShape(4.dp))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "候補",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onPrimaryContainer
                        )
                    }
                }
            }

            Spacer(Modifier.height(2.dp))
            val subtitleParts = buildList {
                add(item.place.category.label)
                if (item.place.detail.isNotBlank()) add(item.place.detail)
                if (item.durationText.isNotBlank()) add("徒歩${item.durationText}")
            }
            Text(
                text = subtitleParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = AppIcons.ChevronRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant.copy(alpha = 0.45f),
            modifier = Modifier.size(18.dp)
        )
    }
}
