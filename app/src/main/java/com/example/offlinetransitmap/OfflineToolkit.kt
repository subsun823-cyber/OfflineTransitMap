package com.example.offlinetransitmap

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.widget.Toast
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
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * オフライン・マイメモピン（駐輪・駐車位置や自由なお気に入りメモを完全オフライン永続化）
 */
data class OfflineMemoPin(
    val id: String,
    val title: String,
    val emoji: String,
    val memo: String,
    val addressHint: String,
    val lat: Double,
    val lon: Double,
    val savedAtText: String
)

enum class OfflineRadarCategory(val label: String, val emoji: String, val dbKinds: List<String>) {
    CONVENIENCE("コンビニ", "🏪", listOf("convenience")),
    PARK_SHELTER("公園・避難", "🌳", listOf("park", "playground")),
    MEDICAL("病院・薬局", "🏥", listOf("hospital", "clinic", "pharmacy")),
    POLICE("交番・警察", "🚓", listOf("police")),
    BATH("銭湯・入浴", "♨️", listOf("public_bath")),
    BIKE_SHARE("シェアサイクル", "🚲", listOf("bicycle_rental")),
    BANK_POST("郵便局・銀行", "📮", listOf("post_office", "bank"))
}

data class OfflineNearbyPoi(
    val id: String,
    val name: String,
    val detail: String,
    val lat: Double,
    val lon: Double,
    val distanceMeters: Int
)

data class OfflineLocationReport(
    val lat: Double,
    val lon: Double,
    val elevationMeters: Double?,
    val terrainLabel: String,
    val addressLabel: String,
    val nearestStationName: String?,
    val nearestStationDistMeters: Int?
)

object OfflineToolkitRepository {
    private const val PREF_NAME = "offline_toolkit_v1"
    private const val KEY_PARKED = "parked_pin_v1"
    private const val KEY_MEMO_PINS = "memo_pins_v1"
    private const val SEP = "\u001F"
    private const val ROW_SEP = "\u001E"

    fun encodePin(pin: OfflineMemoPin): String {
        return listOf(
            pin.id,
            pin.title,
            pin.emoji,
            pin.memo,
            pin.addressHint,
            pin.lat.toString(),
            pin.lon.toString(),
            pin.savedAtText
        ).joinToString(SEP) { it.replace(SEP, " ").replace(ROW_SEP, " ") }
    }

    fun decodePin(raw: String?): OfflineMemoPin? {
        if (raw.isNullOrBlank()) return null
        val p = raw.split(SEP)
        if (p.size < 8) return null
        val lat = p[5].toDoubleOrNull() ?: return null
        val lon = p[6].toDoubleOrNull() ?: return null
        return OfflineMemoPin(
            id = p[0],
            title = p[1],
            emoji = p[2].ifBlank { "📌" },
            memo = p[3],
            addressHint = p[4],
            lat = lat,
            lon = lon,
            savedAtText = p[7]
        )
    }

    fun encodePins(list: List<OfflineMemoPin>): String = list.joinToString(ROW_SEP) { encodePin(it) }

    fun decodePins(raw: String?): List<OfflineMemoPin> {
        if (raw.isNullOrBlank()) return emptyList()
        return raw.split(ROW_SEP).mapNotNull { decodePin(it) }
    }

    fun getParkedPin(context: Context): OfflineMemoPin? {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodePin(sp.getString(KEY_PARKED, null))
    }

    fun saveParkedPin(context: Context, pin: OfflineMemoPin) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PARKED, encodePin(pin))
            .apply()
    }

    fun clearParkedPin(context: Context) {
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PARKED)
            .apply()
    }

    fun getMemoPins(context: Context): List<OfflineMemoPin> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodePins(sp.getString(KEY_MEMO_PINS, null))
    }

    fun addMemoPin(context: Context, pin: OfflineMemoPin): List<OfflineMemoPin> {
        val updated = (listOf(pin) + getMemoPins(context).filterNot { it.id == pin.id }).take(30)
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MEMO_PINS, encodePins(updated))
            .apply()
        return updated
    }

    fun removeMemoPin(context: Context, id: String): List<OfflineMemoPin> {
        val updated = getMemoPins(context).filterNot { it.id == id }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MEMO_PINS, encodePins(updated))
            .apply()
        return updated
    }

    /**
     * 標高値(m)から地形・防災目安ラベルを算出する純粋関数
     */
    fun classifyTerrainFromElevation(elevationMeters: Double?): String {
        if (elevationMeters == null) return "標高データ範囲外"
        return when {
            elevationMeters < 5.0 -> "低地・沿岸部（水害注意）"
            elevationMeters < 20.0 -> "低地・河川敷周辺"
            elevationMeters < 60.0 -> "台地・市街地"
            elevationMeters < 180.0 -> "高台・丘陵地"
            else -> "山地・高原エリア"
        }
    }

    /**
     * 現在地のオフライン詳細レポート（GSI標高・オフライン住所・最寄り駅）を生成
     */
    fun buildLocationReport(
        context: Context,
        lat: Double,
        lon: Double,
        poiDb: SQLiteDatabase?,
        timetableDb: SQLiteDatabase?
    ): OfflineLocationReport {
        val elev = OfflineElevationEngine.elevationMeters(context, lat, lon)
        val terrain = classifyTerrainFromElevation(elev)

        // pois.db の最寄りエントリからオフライン住所文字列を抽出
        var addrLabel = "現在地周辺"
        if (poiDb != null && poiDb.isOpen) {
            runCatching {
                val pad = 0.008
                poiDb.rawQuery(
                    """
                    SELECT detail, name, lat, lon FROM pois
                    WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
                    LIMIT 60
                    """.trimIndent(),
                    arrayOf((lat - pad).toString(), (lat + pad).toString(), (lon - pad).toString(), (lon + pad).toString())
                ).use { c ->
                    var bestDist = Int.MAX_VALUE
                    var bestAddr = ""
                    while (c.moveToNext()) {
                        val det = c.getString(0).orEmpty()
                        val nm = c.getString(1).orEmpty()
                        val pLat = c.getDouble(2)
                        val pLon = c.getDouble(3)
                        val dm = calcDistanceMeters(lat, lon, pLat, pLon)
                        val paren = Regex("\\(([^)]+)\\)").find(det)?.groupValues?.get(1)?.substringBefore("・")?.trim().orEmpty()
                        if (paren.isNotBlank() && dm < bestDist) {
                            bestDist = dm
                            bestAddr = "$paren 付近"
                        } else if (bestAddr.isBlank() && nm.isNotBlank() && dm < bestDist) {
                            bestDist = dm
                            bestAddr = "$nm 付近"
                        }
                    }
                    if (bestAddr.isNotBlank()) addrLabel = bestAddr
                }
            }
        }

        // 最寄り鉄道駅を timetable.db から検索
        var nearStName: String? = null
        var nearStDist: Int? = null
        if (timetableDb != null && timetableDb.isOpen) {
            runCatching {
                val pad = 0.045
                timetableDb.rawQuery(
                    """
                    SELECT name, lat, lon FROM stations
                    WHERE kind = 'rail' AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?
                    LIMIT 80
                    """.trimIndent(),
                    arrayOf((lat - pad).toString(), (lat + pad).toString(), (lon - pad).toString(), (lon + pad).toString())
                ).use { c ->
                    var bestD = Int.MAX_VALUE
                    while (c.moveToNext()) {
                        val sName = c.getString(0).orEmpty()
                        val sLat = c.getDouble(1)
                        val sLon = c.getDouble(2)
                        val dm = calcDistanceMeters(lat, lon, sLat, sLon)
                        if (dm < bestD && sName.isNotBlank()) {
                            bestD = dm
                            nearStName = sName
                            nearStDist = dm
                        }
                    }
                }
            }
        }

        return OfflineLocationReport(
            lat = lat,
            lon = lon,
            elevationMeters = elev,
            terrainLabel = terrain,
            addressLabel = addrLabel,
            nearestStationName = nearStName,
            nearestStationDistMeters = nearStDist
        )
    }

    /**
     * pois.db から現在地周辺の施設をカテゴリ別に完全オフライン高速検索
     */
    fun queryNearbyOfflinePois(
        poiDb: SQLiteDatabase?,
        lat: Double,
        lon: Double,
        category: OfflineRadarCategory,
        limit: Int = 20
    ): List<OfflineNearbyPoi> {
        if (poiDb == null || !poiDb.isOpen) return emptyList()
        val radiusM = 3500.0
        val dLat = radiusM / 111320.0
        val dLon = radiusM / (111320.0 * cos(Math.toRadians(lat)).coerceAtLeast(0.2))
        val placeholders = category.dbKinds.joinToString(",") { "?" }
        val args = ArrayList<String>(category.dbKinds.size + 4).apply {
            addAll(category.dbKinds)
            add((lat - dLat).toString())
            add((lat + dLat).toString())
            add((lon - dLon).toString())
            add((lon + dLon).toString())
        }
        val list = ArrayList<OfflineNearbyPoi>(32)
        runCatching {
            poiDb.rawQuery(
                """
                SELECT id, name, detail, lat, lon FROM pois
                WHERE kind IN ($placeholders)
                  AND lat BETWEEN ? AND ?
                  AND lon BETWEEN ? AND ?
                LIMIT 120
                """.trimIndent(),
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0).orEmpty()
                    val name = c.getString(1).orEmpty().trim()
                    val detail = c.getString(2).orEmpty().trim()
                    val pLat = c.getDouble(3)
                    val pLon = c.getDouble(4)
                    if (name.isBlank()) continue
                    val dist = calcDistanceMeters(lat, lon, pLat, pLon)
                    list.add(OfflineNearbyPoi(id, name, detail, pLat, pLon, dist))
                }
            }
        }
        return list.sortedBy { it.distanceMeters }.distinctBy { it.name }.take(limit)
    }
}

/**
 * 完全オフライン・ツールキットダイアログ
 * タブ1: 現在地レポート（海抜標高・住所・座標コピー）＋ 駐輪・駐車メモ
 * タブ2: 周辺オフラインレーダー（コンビニ・病院・公園・交番・銭湯・シェアサイクル）
 * タブ3: オフライン・マイメモピン（自由スポット保存＆1タップ経路案内）
 */
@Composable
fun OfflineToolkitDialog(
    currentLocation: Pair<Double, Double>?,
    poiDb: SQLiteDatabase?,
    timetableDb: SQLiteDatabase?,
    onNavigateToSpot: (SavedSpotPin, TravelMode) -> Unit,
    onClose: () -> Unit
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val hairline = cs.outlineVariant.copy(alpha = 0.65f)

    var selectedTab by remember { mutableIntStateOf(0) } // 0: 現在地＆駐輪, 1: 周辺スポット, 2: メモピン
    var parkedPin by remember { mutableStateOf(OfflineToolkitRepository.getParkedPin(context)) }
    var memoPins by remember { mutableStateOf(OfflineToolkitRepository.getMemoPins(context)) }
    var locationReport by remember { mutableStateOf<OfflineLocationReport?>(null) }

    var selectedRadarCat by remember { mutableStateOf(OfflineRadarCategory.CONVENIENCE) }
    var radarPois by remember { mutableStateOf<List<OfflineNearbyPoi>>(emptyList()) }

    var newPinTitle by remember { mutableStateOf("") }
    var newPinMemo by remember { mutableStateOf("") }
    var newPinEmoji by remember { mutableStateOf("★") }

    val effectiveLoc = currentLocation ?: Pair(35.6812, 139.7671)

    LaunchedEffect(effectiveLoc, poiDb, timetableDb) {
        locationReport = withContext(Dispatchers.IO) {
            OfflineToolkitRepository.buildLocationReport(
                context = context,
                lat = effectiveLoc.first,
                lon = effectiveLoc.second,
                poiDb = poiDb,
                timetableDb = timetableDb
            )
        }
    }

    LaunchedEffect(selectedTab, selectedRadarCat, effectiveLoc, poiDb) {
        if (selectedTab == 1) {
            radarPois = withContext(Dispatchers.IO) {
                OfflineToolkitRepository.queryNearbyOfflinePois(
                    poiDb = poiDb,
                    lat = effectiveLoc.first,
                    lon = effectiveLoc.second,
                    category = selectedRadarCat
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 24.dp)
                .heightIn(max = 680.dp),
            shape = RoundedCornerShape(22.dp),
            color = cs.background,
            border = BorderStroke(0.8.dp, hairline),
            shadowElevation = 10.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ヘッダー（ブランドグラデーション＋グラス3タブ）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(brandGradient())
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = AppIcons.Compass,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column {
                                Text(
                                    text = "オフラインツール",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "標高・駐輪メモ・周辺スポット検索",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.82f)
                                )
                            }
                        }
                        Surface(
                            onClick = onClose,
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

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("現在地・駐輪", "周辺スポット", "マイメモ (${memoPins.size})").forEachIndexed { idx, label ->
                            val active = selectedTab == idx
                            val pillBg by androidx.compose.animation.animateColorAsState(
                                targetValue = if (active) Color.White else Color.Transparent,
                                animationSpec = androidx.compose.animation.core.tween(160),
                                label = "toolkit_tab_bg"
                            )
                            val pillFg by androidx.compose.animation.animateColorAsState(
                                targetValue = if (active) Color(0xFF1B4F9C) else Color.White.copy(alpha = 0.9f),
                                animationSpec = androidx.compose.animation.core.tween(160),
                                label = "toolkit_tab_fg"
                            )
                            Surface(
                                onClick = { selectedTab = idx },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(9.dp),
                                color = pillBg
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 7.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        color = pillFg,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                androidx.compose.animation.Crossfade(
                    targetState = selectedTab,
                    animationSpec = androidx.compose.animation.core.tween(160),
                    label = "toolkit_tab_content"
                ) { tabIdx ->
                when (tabIdx) {
                    0 -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            contentPadding = PaddingValues(bottom = 6.dp)
                        ) {
                            item(key = "loc_report") {
                                val rep = locationReport
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    color = cs.surface,
                                    border = BorderStroke(0.8.dp, hairline)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "現在地情報",
                                            color = cs.primary,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(
                                            text = rep?.addressLabel ?: "現在地を確認中…",
                                            color = cs.onSurface,
                                            fontSize = 15.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp),
                                                color = cs.surfaceVariant.copy(alpha = 0.55f)
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text("標高", color = cs.onSurfaceVariant, fontSize = 10.sp)
                                                    val elevTxt = rep?.elevationMeters?.let { "%.1f m".format(it) } ?: "-- m"
                                                    Text(elevTxt, color = cs.primary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                                    Text(rep?.terrainLabel ?: "", color = cs.onSurfaceVariant, fontSize = 10.sp, maxLines = 1)
                                                }
                                            }
                                            Surface(
                                                modifier = Modifier.weight(1f),
                                                shape = RoundedCornerShape(12.dp),
                                                color = cs.surfaceVariant.copy(alpha = 0.55f)
                                            ) {
                                                Column(modifier = Modifier.padding(10.dp)) {
                                                    Text("最寄り駅", color = cs.onSurfaceVariant, fontSize = 10.sp)
                                                    Text(
                                                        text = rep?.nearestStationName ?: "検索中",
                                                        color = cs.onSurface,
                                                        fontSize = 14.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val dStr = rep?.nearestStationDistMeters?.let {
                                                        val walkM = (it / 80.0).roundToInt().coerceAtLeast(1)
                                                        "${formatBicycleDistance(it)} · 徒歩${walkM}分"
                                                    } ?: ""
                                                    Text(dStr, color = cs.onSurfaceVariant, fontSize = 10.sp, maxLines = 1)
                                                }
                                            }
                                        }

                                        val coordStr = "%.6f, %.6f".format(effectiveLoc.first, effectiveLoc.second)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                text = coordStr,
                                                color = cs.onSurfaceVariant,
                                                fontSize = 11.sp
                                            )
                                            Surface(
                                                onClick = {
                                                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                                    val elevNote = rep?.elevationMeters?.let { " / 標高%.1fm".format(it) } ?: ""
                                                    val shareTxt = "${rep?.addressLabel ?: "現在地"} ($coordStr$elevNote)"
                                                    cm.setPrimaryClip(ClipData.newPlainText("offline_location", shareTxt))
                                                    Toast.makeText(context, "座標・標高をコピーしました", Toast.LENGTH_SHORT).show()
                                                },
                                                shape = RoundedCornerShape(8.dp),
                                                color = cs.primaryContainer
                                            ) {
                                                Text(
                                                    text = "座標をコピー",
                                                    color = cs.onPrimaryContainer,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            item(key = "parked_card") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(16.dp),
                                    color = cs.surface,
                                    border = BorderStroke(0.8.dp, hairline)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "駐輪・駐車位置メモ",
                                            color = cs.primary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        val pk = parkedPin
                                        if (pk == null) {
                                            Text(
                                                text = "自転車や車を停めた位置を記録しておくと、帰り道の案内ができます。",
                                                color = cs.onSurfaceVariant,
                                                fontSize = 12.sp
                                            )
                                            Button(
                                                onClick = {
                                                    val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
                                                    val saved = OfflineMemoPin(
                                                        id = "parked",
                                                        title = "駐輪・駐車位置",
                                                        emoji = "P",
                                                        memo = "",
                                                        addressHint = locationReport?.addressLabel ?: "現在地周辺",
                                                        lat = effectiveLoc.first,
                                                        lon = effectiveLoc.second,
                                                        savedAtText = ts
                                                    )
                                                    OfflineToolkitRepository.saveParkedPin(context, saved)
                                                    parkedPin = saved
                                                    Toast.makeText(context, "駐輪・駐車位置を記録しました", Toast.LENGTH_SHORT).show()
                                                },
                                                modifier = Modifier.fillMaxWidth(),
                                                shape = RoundedCornerShape(12.dp)
                                            ) {
                                                Text("現在地を記録", fontWeight = FontWeight.SemiBold)
                                            }
                                        } else {
                                            val dist = calcDistanceMeters(effectiveLoc.first, effectiveLoc.second, pk.lat, pk.lon)
                                            val walkMin = (dist / 80.0).roundToInt().coerceAtLeast(1)
                                            Text(
                                                text = "${pk.addressHint}（${pk.savedAtText}）",
                                                color = cs.onSurface,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = "現在地から ${formatBicycleDistance(dist)} · 徒歩約${walkMin}分",
                                                color = cs.primary,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Button(
                                                    onClick = {
                                                        onClose()
                                                        onNavigateToSpot(
                                                            SavedSpotPin("駐輪・駐車位置", pk.lat, pk.lon, pk.addressHint),
                                                            TravelMode.WALK
                                                        )
                                                    },
                                                    modifier = Modifier.weight(1f),
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Text("ここへ戻る", fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                                }
                                                OutlinedButton(
                                                    onClick = {
                                                        OfflineToolkitRepository.clearParkedPin(context)
                                                        parkedPin = null
                                                    },
                                                    shape = RoundedCornerShape(12.dp)
                                                ) {
                                                    Text("解除", fontSize = 12.sp)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                OfflineRadarCategory.entries.forEach { cat ->
                                    val active = selectedRadarCat == cat
                                    Surface(
                                        onClick = { selectedRadarCat = cat },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (active) cs.primary else cs.surface,
                                        border = if (active) null else BorderStroke(0.75.dp, hairline)
                                    ) {
                                        Text(
                                            text = cat.label,
                                            color = if (active) cs.onPrimary else cs.onSurface,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            if (radarPois.isEmpty()) {
                                Text(
                                    text = "周辺3.5km以内に該当施設が見つかりませんでした",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 20.dp)
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                    contentPadding = PaddingValues(bottom = 8.dp)
                                ) {
                                    items(
                                        items = radarPois,
                                        key = { it.id },
                                        contentType = { "offline_radar_poi" }
                                    ) { poi ->
                                        val walkMin = (poi.distanceMeters / 80.0).roundToInt().coerceAtLeast(1)
                                        val bikeMin = BicycleMetricsHelper.estimateDurationMinutes(poi.distanceMeters, 15.0)
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onClose()
                                                    onNavigateToSpot(
                                                        SavedSpotPin(poi.name, poi.lat, poi.lon, poi.detail),
                                                        TravelMode.WALK
                                                    )
                                                },
                                            shape = RoundedCornerShape(12.dp),
                                            color = cs.surface,
                                            border = BorderStroke(0.75.dp, hairline)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = poi.name,
                                                        color = cs.onSurface,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    Text(
                                                        text = "${formatBicycleDistance(poi.distanceMeters)} · 徒歩${walkMin}分 · 自転車${bikeMin}分",
                                                        color = cs.onSurfaceVariant,
                                                        fontSize = 11.sp
                                                    )
                                                }
                                                Text(
                                                    text = "案内",
                                                    color = cs.primary,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(14.dp),
                                color = cs.surface,
                                border = BorderStroke(0.8.dp, hairline)
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "現在地をメモとして保存",
                                        color = cs.primary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    OutlinedTextField(
                                        value = newPinTitle,
                                        onValueChange = { newPinTitle = it },
                                        placeholder = { Text("場所の名前", fontSize = 12.sp) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = newPinMemo,
                                        onValueChange = { newPinMemo = it },
                                        placeholder = { Text("メモ（任意）", fontSize = 12.sp) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Button(
                                        onClick = {
                                            val title = newPinTitle.trim().ifBlank { locationReport?.addressLabel ?: "保存スポット" }
                                            val ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MM/dd HH:mm"))
                                            val pin = OfflineMemoPin(
                                                id = "memo_${System.currentTimeMillis()}",
                                                title = title,
                                                emoji = newPinEmoji,
                                                memo = newPinMemo.trim(),
                                                addressHint = locationReport?.addressLabel ?: "",
                                                lat = effectiveLoc.first,
                                                lon = effectiveLoc.second,
                                                savedAtText = ts
                                            )
                                            memoPins = OfflineToolkitRepository.addMemoPin(context, pin)
                                            newPinTitle = ""
                                            newPinMemo = ""
                                            Toast.makeText(context, "「$title」を保存しました", Toast.LENGTH_SHORT).show()
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = RoundedCornerShape(12.dp)
                                    ) {
                                        Text("現在地を保存", fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }

                            Spacer(Modifier.height(10.dp))

                            if (memoPins.isEmpty()) {
                                Text(
                                    text = "保存済みのメモはありません。",
                                    color = cs.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(7.dp),
                                    contentPadding = PaddingValues(bottom = 8.dp)
                                ) {
                                    items(
                                        items = memoPins,
                                        key = { it.id },
                                        contentType = { "offline_memo_pin" }
                                    ) { pin ->
                                        val dist = calcDistanceMeters(effectiveLoc.first, effectiveLoc.second, pin.lat, pin.lon)
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    onClose()
                                                    onNavigateToSpot(
                                                        SavedSpotPin(pin.title, pin.lat, pin.lon, pin.memo.ifBlank { pin.addressHint }),
                                                        TravelMode.WALK
                                                    )
                                                },
                                            shape = RoundedCornerShape(12.dp),
                                            color = cs.surface,
                                            border = BorderStroke(0.75.dp, hairline)
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 9.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = pin.title,
                                                        color = cs.onSurface,
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    val sub = listOfNotNull(
                                                        formatBicycleDistance(dist),
                                                        pin.memo.takeIf { it.isNotBlank() },
                                                        pin.savedAtText.takeIf { it.isNotBlank() }
                                                    ).joinToString(" · ")
                                                    Text(
                                                        text = sub,
                                                        color = cs.onSurfaceVariant,
                                                        fontSize = 11.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                IconButton(
                                                    onClick = {
                                                        memoPins = OfflineToolkitRepository.removeMemoPin(context, pin.id)
                                                    },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Delete,
                                                        contentDescription = "削除",
                                                        tint = cs.onSurfaceVariant,
                                                        modifier = Modifier.size(16.dp)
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
        }
    }
}
