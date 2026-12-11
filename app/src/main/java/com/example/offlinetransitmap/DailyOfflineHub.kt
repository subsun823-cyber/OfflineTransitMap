package com.example.offlinetransitmap

import android.content.Context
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime

data class SavedSpotPin(
    val name: String,
    val lat: Double,
    val lon: Double,
    val detail: String = ""
)

data class PinnedMyStation(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val kind: String = "rail"
)

data class LastTrainSummary(
    val lastDepartureTime: LocalDateTime?,
    val remainingMinutes: Long?,
    val lineName: String,
    val headsign: String,
    val statusText: String
)

enum class EmergencySpotCategory(val label: String, val emoji: String, val keywords: List<String>) {
    HOSPITAL("病院・医療", "🏥", listOf("病院", "クリニック", "医療", "医院")),
    SHELTER_PARK("公園・避難", "🌳", listOf("公園", "広場", "緑地", "避難")),
    PUBLIC("役所・公共", "🏛️", listOf("市役所", "区役所", "役場", "公民館", "体育館", "学校")),
    POLICE("交番・警察", "🚓", listOf("交番", "警察")),
    PHARMACY("薬局", "💊", listOf("ドラッグストア", "薬局"))
}

object DailyOfflineRepository {
    private const val PREF_NAME = "daily_offline_hub"
    private const val KEY_HOME = "pin_home_v1"
    private const val KEY_WORK = "pin_work_v1"
    private const val KEY_MY_STATIONS = "pinned_my_stations_v1"
    private const val SEP = "\u001F"
    private const val ROW_SEP = "\u001E"

    fun encodeSpot(pin: SavedSpotPin): String {
        return listOf(pin.name, pin.lat.toString(), pin.lon.toString(), pin.detail)
            .joinToString(SEP) { it.replace(SEP, " ").replace(ROW_SEP, " ") }
    }

    fun decodeSpot(raw: String?): SavedSpotPin? {
        if (raw.isNullOrBlank()) return null
        val parts = raw.split(SEP)
        if (parts.size < 3) return null
        val lat = parts[1].toDoubleOrNull() ?: return null
        val lon = parts[2].toDoubleOrNull() ?: return null
        return SavedSpotPin(
            name = parts[0],
            lat = lat,
            lon = lon,
            detail = parts.getOrNull(3).orEmpty()
        )
    }

    fun encodeStations(list: List<PinnedMyStation>): String {
        return list.joinToString(ROW_SEP) { st ->
            listOf(st.id, st.name, st.lat.toString(), st.lon.toString(), st.kind)
                .joinToString(SEP) { it.replace(SEP, " ").replace(ROW_SEP, " ") }
        }
    }

    fun decodeStations(raw: String?): List<PinnedMyStation> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(ROW_SEP).mapNotNull { row ->
            val p = row.split(SEP)
            if (p.size < 4) return@mapNotNull null
            val lat = p[2].toDoubleOrNull() ?: return@mapNotNull null
            val lon = p[3].toDoubleOrNull() ?: return@mapNotNull null
            PinnedMyStation(
                id = p[0],
                name = p[1],
                lat = lat,
                lon = lon,
                kind = p.getOrNull(4)?.ifBlank { "rail" } ?: "rail"
            )
        }
    }

    fun getHome(context: Context): SavedSpotPin? {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeSpot(sp.getString(KEY_HOME, null))
    }

    fun setHome(context: Context, pin: SavedSpotPin) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_HOME, encodeSpot(pin)).apply()
        ServiceStatusWidgetProvider.requestUpdate(context)
    }

    fun clearHome(context: Context) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().remove(KEY_HOME).apply()
        ServiceStatusWidgetProvider.requestUpdate(context)
    }

    fun getWork(context: Context): SavedSpotPin? {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeSpot(sp.getString(KEY_WORK, null))
    }

    fun setWork(context: Context, pin: SavedSpotPin) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_WORK, encodeSpot(pin)).apply()
        ServiceStatusWidgetProvider.requestUpdate(context)
    }

    fun clearWork(context: Context) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().remove(KEY_WORK).apply()
        ServiceStatusWidgetProvider.requestUpdate(context)
    }

    fun getMyStations(context: Context): List<PinnedMyStation> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeStations(sp.getString(KEY_MY_STATIONS, null))
    }

    fun addOrMoveToFrontMyStation(context: Context, station: PinnedMyStation): List<PinnedMyStation> {
        val cur = getMyStations(context).filterNot { it.name == station.name && it.id == station.id }
        val updated = (listOf(station) + cur).take(6)
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_MY_STATIONS, encodeStations(updated)).apply()
        TransitStatusWidgetProvider.requestUpdate(context)
        val notifOn = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getBoolean("quick_status_notif_enabled", false)
        if (notifOn) QuickStatusNotificationManager.syncQuickStatusNotificationAsync(context, true)
        return updated
    }

    fun removeMyStation(context: Context, station: PinnedMyStation): List<PinnedMyStation> {
        val updated = getMyStations(context).filterNot { it.name == station.name && it.id == station.id }
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        sp.edit().putString(KEY_MY_STATIONS, encodeStations(updated)).apply()
        TransitStatusWidgetProvider.requestUpdate(context)
        val notifOn = context.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
            .getBoolean("quick_status_notif_enabled", false)
        if (notifOn) QuickStatusNotificationManager.syncQuickStatusNotificationAsync(context, true)
        return updated
    }

    /**
     * 当日の発車リストから終電時刻と残り時間を計算（純Kotlin・オフライン動作）
     */
    fun computeLastTrainCountdown(
        departures: List<Departure>,
        now: LocalDateTime
    ): LastTrainSummary {
        if (departures.isEmpty()) {
            return LastTrainSummary(
                lastDepartureTime = null,
                remainingMinutes = null,
                lineName = "",
                headsign = "",
                statusText = "本日のダイヤ情報なし"
            )
        }
        val last = departures.maxByOrNull { it.time } ?: departures.last()
        val diffMin = Duration.between(now, last.time).toMinutes()
        val hhmm = "%02d:%02d".format(last.time.hour, last.time.minute)
        val status = when {
            diffMin < 0L -> "本日の終電($hhmm)は終了"
            diffMin == 0L -> "終電 $hhmm（まもなく発車）"
            else -> "終電 $hhmm（あと${formatCountdownMinutes(diffMin)}）"
        }
        return LastTrainSummary(
            lastDepartureTime = last.time,
            remainingMinutes = diffMin.coerceAtLeast(0L).takeIf { diffMin >= 0L },
            lineName = last.lineName,
            headsign = last.headsign,
            statusText = status
        )
    }

    fun formatCountdownMinutes(totalMinutes: Long): String {
        val mins = totalMinutes.coerceAtLeast(0L)
        val h = mins / 60L
        val m = mins % 60L
        return when {
            h <= 0L -> "${m}分"
            m == 0L -> "${h}時間"
            else -> "${h}時間${m}分"
        }
    }
}

/**
 * 自宅・職場・マイ駅（よく使う駅）の統合ハブダイアログ（オブシディアン × シャンパンゴールド調）
 */
@Composable
fun DailyCommuteHubDialog(
    placeSearcher: PlaceSearcher,
    timetableDb: TimetableDb?,
    currentLocation: Pair<Double, Double>?,
    onGoHome: (SavedSpotPin) -> Unit,
    onGoWork: (SavedSpotPin) -> Unit,
    onOpenStationTimetable: (PinnedMyStation) -> Unit,
    onPinsChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var homePin by remember { mutableStateOf(DailyOfflineRepository.getHome(context)) }
    var workPin by remember { mutableStateOf(DailyOfflineRepository.getWork(context)) }
    var myStations by remember { mutableStateOf(DailyOfflineRepository.getMyStations(context)) }

    // 登録モード: null / "home" / "work" / "station"
    var pickingMode by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var searchResults by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }

    // マイ駅先頭の終電カウントダウン
    var lastTrainText by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(myStations, timetableDb) {
        val primarySt = myStations.firstOrNull()
        if (primarySt != null && timetableDb != null) {
            val summary = withContext(Dispatchers.IO) {
                val now = LocalDateTime.now()
                val transitDate = if (now.hour < 4) now.toLocalDate().minusDays(1) else now.toLocalDate()
                val allDeps = timetableDb.fullDayDepartures(
                    stationId = primarySt.id,
                    targetDate = transitDate,
                    stationName = primarySt.name,
                    kind = primarySt.kind
                )
                DailyOfflineRepository.computeLastTrainCountdown(allDeps, now)
            }
            val stLabel = if (primarySt.kind == "bus" || primarySt.name.endsWith("駅") || primarySt.name.endsWith("停留所")) {
                primarySt.name
            } else {
                "${primarySt.name}駅"
            }
            lastTrainText = "$stLabel · ${summary.statusText}"
        } else {
            lastTrainText = null
        }
    }

    LaunchedEffect(pickingMode, searchQuery) {
        val mode = pickingMode ?: return@LaunchedEffect
        searchResults = withContext(Dispatchers.Default) {
            val cat = if (mode == "station") PlaceCategory.STATION else null
            placeSearcher.searchWithAi(
                query = searchQuery,
                currentLat = currentLocation?.first,
                currentLon = currentLocation?.second,
                categoryFilter = cat,
                limit = 20,
                aiFuzzyEnabled = true,
                geminiApiKey = ""
            ).results
        }
    }

    val cs = MaterialTheme.colorScheme
    val sheetBg = cs.background
    val cardBg = cs.surface
    val borderCol = cs.outlineVariant.copy(alpha = 0.65f)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 640.dp),
            shape = RoundedCornerShape(22.dp),
            color = sheetBg,
            border = BorderStroke(0.8.dp, borderCol),
            shadowElevation = 10.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ヘッダー（ブランドグラデーション）
                val currentLastTrain = lastTrainText
                BrandHeaderBanner(
                    title = when (pickingMode) {
                        "home" -> "自宅の場所を登録"
                        "work" -> "職場・学校を登録"
                        "station" -> "マイ駅を追加"
                        else -> "マイ駅・自宅"
                    },
                    subtitle = if (pickingMode == null) currentLastTrain else "駅や住所から検索して登録",
                    icon = when (pickingMode) {
                        "home" -> AppIcons.Home
                        "work" -> AppIcons.Work
                        else -> AppIcons.Train
                    },
                    trailing = {
                        Surface(
                            onClick = {
                                if (pickingMode != null) {
                                    pickingMode = null
                                    searchQuery = ""
                                } else {
                                    onDismiss()
                                }
                            },
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.18f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "閉じる",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                )

                if (pickingMode != null) {
                    // 登録検索モード
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            placeholder = {
                                Text(
                                    if (pickingMode == "station") "駅名を入力（例: 八王子、新宿）"
                                    else "駅名・施設名を入力"
                                )
                            },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (pickingMode != "station" && currentLocation != null) {
                            OutlinedButton(
                                onClick = {
                                    val label = "%.4f, %.4f".format(currentLocation.first, currentLocation.second)
                                    val pin = SavedSpotPin(
                                        name = if (pickingMode == "home") "自宅 ($label)" else "職場 ($label)",
                                        lat = currentLocation.first,
                                        lon = currentLocation.second,
                                        detail = label
                                    )
                                    if (pickingMode == "home") {
                                        DailyOfflineRepository.setHome(context, pin)
                                        homePin = pin
                                    } else {
                                        DailyOfflineRepository.setWork(context, pin)
                                        workPin = pin
                                    }
                                    onPinsChanged()
                                    pickingMode = null
                                    searchQuery = ""
                                },
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("📍 現在地をそのまま登録")
                            }
                        }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(searchResults, key = { it.place.id }) { res ->
                                Surface(
                                    onClick = {
                                        val p = res.place
                                        when (pickingMode) {
                                            "home" -> {
                                                val pin = SavedSpotPin(p.name, p.lat, p.lon, p.detail)
                                                DailyOfflineRepository.setHome(context, pin)
                                                homePin = pin
                                            }
                                            "work" -> {
                                                val pin = SavedSpotPin(p.name, p.lat, p.lon, p.detail)
                                                DailyOfflineRepository.setWork(context, pin)
                                                workPin = pin
                                            }
                                            "station" -> {
                                                val cleanId = p.id.removePrefix("st_")
                                                val st = PinnedMyStation(
                                                    id = cleanId,
                                                    name = p.name,
                                                    lat = p.lat,
                                                    lon = p.lon,
                                                    kind = if (p.category == PlaceCategory.BUS_STOP) "bus" else "rail"
                                                )
                                                myStations = DailyOfflineRepository.addOrMoveToFrontMyStation(context, st)
                                            }
                                        }
                                        onPinsChanged()
                                        pickingMode = null
                                        searchQuery = ""
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = cardBg,
                                    border = BorderStroke(0.8.dp, borderCol)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(res.place.category.iconEmoji, fontSize = 20.sp)
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = res.place.name,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (res.place.detail.isNotBlank()) {
                                                Text(
                                                    text = res.place.detail,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1
                                                )
                                            }
                                        }
                                        if (res.distanceText.isNotBlank()) {
                                            Text(
                                                text = res.distanceText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // メインハブ画面
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
                            // 自宅 & 職場 2カラムカード
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                listOf(
                                    Triple("自宅", homePin, "home"),
                                    Triple("職場・学校", workPin, "work")
                                ).forEach { (label, pin, key) ->
                                    Surface(
                                        shape = RoundedCornerShape(16.dp),
                                        color = cardBg,
                                        border = BorderStroke(0.8.dp, borderCol),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(14.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = label,
                                                style = MaterialTheme.typography.labelLarge,
                                                fontWeight = FontWeight.Bold
                                            )
                                            Text(
                                                text = pin?.name ?: "未登録",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                if (pin != null) {
                                                    Button(
                                                        onClick = {
                                                            if (key == "home") onGoHome(pin) else onGoWork(pin)
                                                            onDismiss()
                                                        },
                                                        shape = RoundedCornerShape(10.dp),
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .height(34.dp)
                                                    ) {
                                                        Text("経路", style = MaterialTheme.typography.labelMedium)
                                                    }
                                                }
                                                OutlinedButton(
                                                    onClick = { pickingMode = key },
                                                    shape = RoundedCornerShape(10.dp),
                                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                                    modifier = Modifier.height(34.dp)
                                                ) {
                                                    Text(if (pin != null) "変更" else "登録", style = MaterialTheme.typography.labelMedium)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        item {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(
                                        text = "よく使う駅（マイ駅）",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = cs.onSurface
                                    )
                                    Text(
                                        text = "ホーム画面やウィジェットに表示",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant
                                    )
                                }
                                OutlinedButton(
                                    onClick = { pickingMode = "station" },
                                    shape = RoundedCornerShape(12.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.height(34.dp)
                                ) {
                                    Text("駅を追加", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }

                        if (myStations.isEmpty()) {
                            item {
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = cardBg,
                                    border = BorderStroke(0.8.dp, borderCol),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = "よく使う駅を登録すると、ホームから時刻表をすぐ開けます。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            }
                        } else {
                            items(myStations, key = { "${it.id}_${it.name}" }) { st ->
                                Surface(
                                    onClick = {
                                        onOpenStationTimetable(st)
                                        onDismiss()
                                    },
                                    shape = RoundedCornerShape(14.dp),
                                    color = cardBg,
                                    border = BorderStroke(0.8.dp, borderCol),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = cs.primaryContainer,
                                            modifier = Modifier.size(34.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Text(
                                                    text = if (st.kind == "bus") "バ" else "駅",
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    color = cs.onPrimaryContainer
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = st.name,
                                                style = MaterialTheme.typography.bodyLarge,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "時刻表を表示",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = cs.onSurfaceVariant
                                            )
                                        }
                                        Surface(
                                            onClick = {
                                                myStations = DailyOfflineRepository.removeMyStation(context, st)
                                                onPinsChanged()
                                            },
                                            shape = CircleShape,
                                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            modifier = Modifier.size(28.dp)
                                        ) {
                                            Box(contentAlignment = Alignment.Center) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "削除",
                                                    modifier = Modifier.size(14.dp),
                                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 🆘 オフライン防災クイックモード（圏外でも最寄りの病院・公園/避難先・公共施設・交番へ即座に徒歩ナビ）
 */
@Composable
fun OfflineEmergencyDialog(
    placeSearcher: PlaceSearcher,
    currentLocation: Pair<Double, Double>?,
    onNavigateWalkTo: (PlaceItem) -> Unit,
    onDismiss: () -> Unit
) {
    var selectedTab by remember { mutableStateOf(EmergencySpotCategory.HOSPITAL) }
    var results by remember { mutableStateOf<List<PlaceSearchResult>>(emptyList()) }
    val areaLabel = remember(currentLocation) {
        if (currentLocation != null) {
            "%.4f, %.4f".format(currentLocation.first, currentLocation.second)
        } else {
            "現在地未取得（関東主要施設を表示）"
        }
    }

    LaunchedEffect(selectedTab, currentLocation) {
        results = withContext(Dispatchers.Default) {
            val seen = LinkedHashMap<String, PlaceSearchResult>()
            for (kw in selectedTab.keywords) {
                val res = placeSearcher.searchWithAi(
                    query = kw,
                    currentLat = currentLocation?.first,
                    currentLon = currentLocation?.second,
                    categoryFilter = null,
                    limit = 12,
                    aiFuzzyEnabled = true,
                    geminiApiKey = ""
                ).results
                for (item in res) {
                    if (!seen.containsKey(item.place.id)) {
                        seen[item.place.id] = item
                    }
                }
            }
            seen.values.sortedBy { it.distanceMeters ?: Int.MAX_VALUE }.take(20)
        }
    }

    val cs = MaterialTheme.colorScheme
    val sheetBg = cs.background
    val cardBg = cs.surface
    val borderCol = cs.outlineVariant.copy(alpha = 0.65f)
    val emergencyRed = Color(0xFFB91C1C)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 20.dp)
                .heightIn(max = 650.dp),
            shape = RoundedCornerShape(22.dp),
            color = sheetBg,
            border = BorderStroke(0.8.dp, borderCol),
            shadowElevation = 10.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                BrandHeaderBanner(
                    title = "周辺の防災・緊急施設",
                    subtitle = "現在地: $areaLabel",
                    icon = AppIcons.Shield,
                    brush = androidx.compose.ui.graphics.Brush.linearGradient(
                        listOf(Color(0xFFB91C1C), Color(0xFF881337))
                    ),
                    trailing = {
                        Surface(
                            onClick = onDismiss,
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.18f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "閉じる",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                )

                // カテゴリ切替チップ
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    for (tab in EmergencySpotCategory.entries) {
                        val selected = selectedTab == tab
                        Surface(
                            onClick = { selectedTab = tab },
                            shape = RoundedCornerShape(18.dp),
                            color = if (selected) emergencyRed else cardBg,
                            border = if (selected) null else BorderStroke(0.75.dp, borderCol)
                        ) {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (selected) Color.White else cs.onSurface,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                HorizontalDivider(color = borderCol, thickness = 0.6.dp)

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (results.isEmpty()) {
                        item {
                            Text(
                                text = "周辺に該当する施設が見つかりませんでした。",
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    } else {
                        items(results, key = { it.place.id }) { res ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = cardBg,
                                border = BorderStroke(0.8.dp, borderCol),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(selectedTab.emoji, fontSize = 22.sp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = res.place.name,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val sub = listOf(res.distanceText, res.durationText, res.place.detail)
                                            .filter { it.isNotBlank() }
                                            .joinToString(" · ")
                                        if (sub.isNotBlank()) {
                                            Text(
                                                text = sub,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    Button(
                                        onClick = {
                                            onNavigateWalkTo(res.place)
                                            onDismiss()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = Color(0xFFB91C1C),
                                            contentColor = Color.White
                                        ),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.height(34.dp)
                                    ) {
                                        Text("徒歩案内", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
