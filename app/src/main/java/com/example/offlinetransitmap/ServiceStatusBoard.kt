package com.example.offlinetransitmap

import android.location.Location
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime

// ============================================================================
// 首都圏 リアルタイム運行情報ボード（純粋Kotlin集約ロジック＋UI）
// ============================================================================

internal enum class MetroServiceCategory(val label: String) {
    ALL("すべて"),
    DISRUPTED("遅延・見合わせ"),
    JR_EAST("JR東日本"),
    JR_CENTRAL("JR東海"),
    PRIVATE_SUBWAY("私鉄・地下鉄"),
    BUS("バス")
}

internal data class MetroServiceLineItem(
    val id: String,
    val operatorName: String,
    val lineName: String,
    val lineColor: Color,
    val linePrefix: String,
    val isCircleBadge: Boolean,
    val category: MetroServiceCategory,
    val statusKind: String,  // "suspend", "delay", "info", "normal"
    val statusLabel: String,
    val detailText: String,
    val focusLatLon: Pair<Double, Double>?,
    val focusStationName: String?
)

internal data class MetroServiceBoardSnapshot(
    val items: List<MetroServiceLineItem>,
    val suspendedCount: Int,
    val delayedCount: Int,
    val infoCount: Int,
    val normalCount: Int,
    val hasLiveFeed: Boolean,
    val updatedTimeLabel: String
) {
    val disruptionCount: Int get() = suspendedCount + delayedCount
}

/**
 * 運行情報テキストから「すでに運転再開済みか」「再開後も別区間で見合わせ継続中か」を判定する共通分類器。
 * 「運転見合わせ〜、〇〇時ごろに再開いたしました」のような文面が「見合わせ」の語に引っ張られて
 * 見合わせ判定され続ける不具合をJR東日本・JR東海・ODPT私鉄のすべてで防止する。
 */
internal object ServiceStatusTextClassifier {
    private val COMPLETED_RESUME_PHRASES = listOf(
        "運転を再開しました",
        "運転を再開いたしました",
        "運転を再開致しました",
        "運転を再開しており",
        "運転を再開してい",
        "運転を再開し",
        "運転再開しました",
        "運転再開いたしました",
        "運転再開致しました",
        "運転再開しており",
        "運転再開してい",
        "運転再開済み",
        "運転見合わせを解除",
        "見合わせを解除",
        "に再開しました",
        "に再開いたしました",
        "に再開致しました",
        "に再開しており",
        "に再開してい",
        "に再開し",
        "を再開しました",
        "を再開いたしました",
        "を再開致しました",
        "を再開しており",
        "を再開してい",
        "再開しました",
        "再開いたしました",
        "再開致しました",
        "再開しております",
        "再開しています",
        "再開済み"
    )

    private val ONGOING_SUSPENSION_AFTER_RESUME = listOf(
        "引き続き運転を見合わせ",
        "引き続き見合わせ",
        "現在も運転を見合わせ",
        "現在も見合わせ",
        "運転を見合わせています",
        "運転を見合わせております",
        "見合わせています",
        "見合わせております",
        "終日運転を見合わせ",
        "終日運休"
    )

    private val RESIDUAL_DELAY_PHRASES = listOf(
        "遅れ",
        "遅延",
        "ダイヤ乱れ",
        "ダイヤが乱れ",
        "運休",
        "直通運転を中止",
        "直通運転中止",
        "運転を中止"
    )

    private val NORMAL_PHRASES = listOf(
        "平常運転",
        "平常どおり",
        "平常通り",
        "おおむね平常",
        "遅延はありません",
        "遅れはありません"
    )

    private fun normalize(text: String): String =
        text.replace(" ", "").replace("　", "").replace("\n", "").trim()

    fun isResumedWithoutOngoingSuspension(text: String): Boolean {
        val norm = normalize(text)
        if (norm.isEmpty()) return false

        var lastResumeEnd = -1
        for (phrase in COMPLETED_RESUME_PHRASES) {
            val idx = norm.lastIndexOf(phrase)
            if (idx >= 0) {
                val end = idx + phrase.length
                if (end > lastResumeEnd) lastResumeEnd = end
            }
        }
        if (lastResumeEnd < 0) return false

        if (norm.contains("引き続き運転を見合わせ") || norm.contains("引き続き見合わせ") ||
            norm.contains("現在も運転を見合わせ") || norm.contains("現在も見合わせ")
        ) {
            return false
        }

        val afterResume = norm.substring(lastResumeEnd)
        if (ONGOING_SUSPENSION_AFTER_RESUME.any { afterResume.contains(it) }) {
            return false
        }
        return true
    }

    /**
     * 再開済みと判定された場合に適切な (statusKind, statusLabel) を返す。未再開・一部継続見合わせなら null。
     */
    fun classifyResumedStatus(statusLabel: String, detailText: String): Pair<String, String>? {
        val combined = "$statusLabel $detailText"
        if (!isResumedWithoutOngoingSuspension(combined)) return null
        val norm = normalize(combined)
        val hasNegatedDelay = norm.contains("遅延はありません") ||
            norm.contains("遅れはありません") ||
            norm.contains("遅延は発生していません") ||
            norm.contains("遅れは発生していません")
        if (hasNegatedDelay) return "normal" to "平常運転"

        val hasResidualDelay = RESIDUAL_DELAY_PHRASES.any { norm.contains(it) }
        return when {
            hasResidualDelay -> "delay" to "遅延"
            NORMAL_PHRASES.any { norm.contains(it) } -> "normal" to "平常運転"
            else -> "info" to "運転再開"
        }
    }
}

/**
 * 路線名から首都圏地図上の代表フォーカス地点（主要ハブ駅座標）を返す。
 */
internal fun resolveLineFocusCoordinate(lineName: String): Pair<Pair<Double, Double>, String> {
    return when {
        lineName.contains("東海道新幹線") -> (34.9717 to 138.3891) to "静岡駅"
        lineName.contains("東海道本線（熱海") || lineName.contains("東海道線(熱海") -> (34.9717 to 138.3891) to "静岡駅"
        lineName.contains("東海道本線（豊橋") || lineName.contains("東海道線(豊橋") -> (35.1709 to 136.8815) to "名古屋駅"
        lineName.contains("御殿場") || lineName.contains("ふじさん") -> (35.3005 to 138.9344) to "御殿場駅"
        lineName.contains("身延") || lineName.contains("ふじかわ") -> (35.2206 to 138.6152) to "富士宮駅"
        lineName.contains("飯田線") || lineName.contains("伊那路") -> (34.7630 to 137.3819) to "豊橋駅"
        lineName.contains("ホームライナー") -> (34.9717 to 138.3891) to "静岡駅"
        lineName.contains("中央本線（名古屋") || lineName.contains("しなの") -> (35.1709 to 136.8815) to "名古屋駅"
        lineName.contains("関西本線") || lineName.contains("武豊") || lineName.contains("高山本線") ||
            lineName.contains("太多") || lineName.contains("紀勢") || lineName.contains("参宮") || lineName.contains("名松") ->
            (35.1709 to 136.8815) to "名古屋駅"
        lineName.contains("山手") -> (35.6896 to 139.7006) to "新宿駅"
        lineName.contains("中央線") || lineName.contains("中央・総武") || lineName.contains("中央本線") -> (35.6980 to 139.4138) to "立川駅"
        lineName.contains("青梅") || lineName.contains("五日市") -> (35.7294 to 139.3435) to "拝島駅"
        lineName.contains("南武") -> (35.5764 to 139.6596) to "武蔵小杉駅"
        lineName.contains("横浜線") -> (35.5422 to 139.4455) to "町田駅"
        lineName.contains("八高") -> (35.6556 to 139.3389) to "八王子駅"
        lineName.contains("埼京") || lineName.contains("川越") -> (35.7295 to 139.7109) to "池袋駅"
        lineName.contains("湘南新宿") -> (35.6580 to 139.7016) to "渋谷駅"
        lineName.contains("京浜東北") || lineName.contains("東海道") || lineName.contains("横須賀") -> (35.6285 to 139.7388) to "品川駅"
        lineName.contains("宇都宮") || lineName.contains("高崎") || lineName.contains("上野東京") -> (35.9063 to 139.6239) to "大宮駅"
        lineName.contains("常磐") -> (35.7495 to 139.8049) to "北千住駅"
        lineName.contains("武蔵野") -> (35.8458 to 139.6468) to "武蔵浦和駅"
        lineName.contains("京葉") -> (35.6361 to 139.8837) to "舞浜駅"
        lineName.contains("総武") -> (35.6984 to 139.7731) to "秋葉原駅"
        lineName.contains("りんかい") -> (35.6197 to 139.7286) to "大崎駅"
        lineName.contains("京王") -> (35.6519 to 139.5446) to "調布駅"
        lineName.contains("小田急") -> (35.6616 to 139.6666) to "下北沢駅"
        lineName.contains("東横") || lineName.contains("目黒") -> (35.6074 to 139.6687) to "自由が丘駅"
        lineName.contains("田園都市") || lineName.contains("大井町") -> (35.6115 to 139.6267) to "二子玉川駅"
        lineName.contains("西武") -> (35.7866 to 139.4733) to "所沢駅"
        lineName.contains("東武") -> (35.7295 to 139.7109) to "池袋駅"
        lineName.contains("京急") -> (35.5608 to 139.7238) to "京急蒲田駅"
        lineName.contains("京成") -> (35.7455 to 139.8559) to "青砥駅"
        lineName.contains("相鉄") -> (35.4658 to 139.6223) to "横浜駅"
        lineName.contains("銀座") || lineName.contains("丸ノ内") || lineName.contains("東西") ||
            lineName.contains("千代田") || lineName.contains("半蔵門") || lineName.contains("有楽町") ||
            lineName.contains("日比谷") || lineName.contains("南北") || lineName.contains("副都心") -> (35.6848 to 139.7661) to "大手町駅"
        lineName.contains("浅草") || lineName.contains("三田") || lineName.contains("大江戸") || lineName.contains("都営") -> (35.6896 to 139.7006) to "新宿駅"
        lineName.contains("荒川") || lineName.contains("さくらトラム") -> (35.7524 to 139.7376) to "王子駅前"
        lineName.contains("舎人") -> (35.7281 to 139.7706) to "日暮里駅"
        lineName.contains("つくば") -> (35.7495 to 139.8049) to "北千住駅"
        lineName.contains("多摩モノレール") -> (35.6980 to 139.4138) to "立川北駅"
        lineName.contains("西東京バス") -> (35.6565 to 139.3389) to "八王子駅北口"
        lineName.contains("京王バス") -> (35.6519 to 139.5446) to "調布駅"
        lineName.contains("神奈中") -> (35.5422 to 139.4455) to "町田バスセンター"
        else -> (35.6812 to 139.7671) to "東京駅"
    }
}

/**
 * JR東日本・JR東海・私鉄/地下鉄・路線バスのリアルタイム運行情報を集約し、
 * 長期被災・遠方ローカル線を除外した運行情報ボード用スナップショットを構築する。
 */
internal fun buildMetroServiceStatusBoard(
    jrStatuses: List<JrEastRealtimeManager.PublicLineStatus>,
    privateStatuses: List<OdptPrivateRailRealtimeManager.PrivateTrainInfoEntry>,
    busActiveCount: Int = 0,
    busDelayedCount: Int = 0,
    now: LocalDateTime = LocalDateTime.now(),
    busSummaries: List<MultiBusRealtimeManager.BusOperatorStatusSummary> = emptyList(),
    jrCentralStatuses: List<JrCentralRealtimeManager.JrCentralLineStatus> = emptyList()
): MetroServiceBoardSnapshot {
    val hasLive = jrStatuses.isNotEmpty() ||
        jrCentralStatuses.isNotEmpty() ||
        privateStatuses.isNotEmpty() ||
        busActiveCount > 0 ||
        busSummaries.any { it.activeCount > 0 }
    val hhmm = String.format("%02d:%02d", now.hour, now.minute)
    val items = ArrayList<MetroServiceLineItem>()
    val seen = HashSet<String>()

    // 1. JR東日本（長期被災・遠方ローカル線除外フィルタ適用）
    for (jr in jrStatuses) {
        val labelJp = jr.statusLabel.ifBlank {
            when (jr.statusKind) {
                "suspend" -> "運転見合わせ"
                "delay" -> "遅延"
                "info" -> "お知らせ"
                else -> "平常運転"
            }
        }
        if (isExcludedFromLcdServiceInfo(jr.lineNameJa, labelJp, jr.noteText, isCurrentOrTransferLine = false)) {
            continue
        }
        val key = "jr:${jr.lineNameJa.replace(" ", "").replace("　", "")}"
        if (!seen.add(key)) continue
        val theme = resolveTrainLineTheme(jr.lineNameJa, "JR東日本", 0L)
        val (coord, focusName) = resolveLineFocusCoordinate(jr.lineNameJa)
        items.add(
            MetroServiceLineItem(
                id = key,
                operatorName = "JR東日本",
                lineName = jr.lineNameJa,
                lineColor = theme.lineColor,
                linePrefix = theme.linePrefix,
                isCircleBadge = theme.isCircleBadge,
                category = MetroServiceCategory.JR_EAST,
                statusKind = jr.statusKind,
                statusLabel = labelJp,
                detailText = jr.noteText.trim(),
                focusLatLon = coord,
                focusStationName = focusName
            )
        )
    }

    // 1.5 JR東海（在来線＋東海道新幹線・公式JSON運行情報）
    for (jrc in jrCentralStatuses) {
        val labelJp = jrc.statusLabel.ifBlank {
            when (jrc.statusKind) {
                "suspend" -> "運転見合わせ"
                "delay" -> "遅延"
                "info" -> "お知らせ"
                else -> "平常運転"
            }
        }
        if (isExcludedFromLcdServiceInfo(jrc.lineNameJa, labelJp, jrc.noteText, isCurrentOrTransferLine = true)) {
            continue
        }
        val key = "jrc:${jrc.lineId}"
        if (!seen.add(key)) continue
        val color = if (jrc.lineColorHex != 0L) Color(jrc.lineColorHex) else Color(0xFFF5761A)
        val (coord, focusName) = resolveLineFocusCoordinate(jrc.lineNameJa)
        items.add(
            MetroServiceLineItem(
                id = key,
                operatorName = "JR東海",
                lineName = jrc.lineNameJa,
                lineColor = color,
                linePrefix = jrc.linePrefix,
                isCircleBadge = false,
                category = MetroServiceCategory.JR_CENTRAL,
                statusKind = jrc.statusKind,
                statusLabel = labelJp,
                detailText = jrc.noteText.trim(),
                focusLatLon = coord,
                focusStationName = focusName
            )
        )
    }

    // 2. 私鉄・地下鉄（ODPT）
    for (pr in privateStatuses) {
        val opName = OdptPrivateRailRealtimeManager.resolveOperatorJa(pr.operatorId).ifBlank { "私鉄・地下鉄" }
        val labelJp = when (pr.statusKind) {
            "suspend" -> "運転見合わせ"
            "delay" -> "遅延"
            "info" -> if (ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(pr.statusTextJa)) "運転再開" else "お知らせ"
            else -> "平常運転"
        }
        if (isExcludedFromLcdServiceInfo(pr.lineNameJa, labelJp, pr.statusTextJa, isCurrentOrTransferLine = false)) {
            continue
        }
        val key = "pr:${pr.operatorId}:${pr.lineNameJa.replace(" ", "").replace("　", "")}"
        if (!seen.add(key)) continue
        val theme = resolveTrainLineTheme(pr.lineNameJa, opName, 0L)
        val (coord, focusName) = resolveLineFocusCoordinate(pr.lineNameJa)
        items.add(
            MetroServiceLineItem(
                id = key,
                operatorName = opName,
                lineName = pr.lineNameJa,
                lineColor = theme.lineColor,
                linePrefix = theme.linePrefix,
                isCircleBadge = theme.isCircleBadge,
                category = MetroServiceCategory.PRIVATE_SUBWAY,
                statusKind = pr.statusKind,
                statusLabel = labelJp,
                detailText = pr.statusTextJa.trim(),
                focusLatLon = coord,
                focusStationName = focusName
            )
        )
    }

    // 3. 路線バス（西東京バス・京王バス・神奈中バス）リアルタイム運行状況
    if (busSummaries.isNotEmpty()) {
        for (busOp in busSummaries) {
            if (busOp.activeCount <= 0) continue
            val accentColor = runCatching { Color(android.graphics.Color.parseColor(busOp.accentColorHex)) }
                .getOrDefault(Color(0xFFC0262D))
            val busStatusKind = when {
                busOp.delayedCount >= 3 -> "delay"
                !busOp.alertText.isNullOrBlank() -> "info"
                else -> "normal"
            }
            val busLabel = when (busStatusKind) {
                "delay" -> "一部遅延"
                "info" -> "お知らせ"
                else -> "平常運転"
            }
            val baseDetail = if (busOp.delayedCount >= 3) {
                "稼働中 ${busOp.activeCount}便のうち ${busOp.delayedCount}便に遅れが発生しています。"
            } else {
                "稼働中 ${busOp.activeCount}便はおおむね定刻通り運行しています。"
            }
            val busDetail = if (!busOp.alertText.isNullOrBlank()) {
                "$baseDetail\n${busOp.alertText}"
            } else {
                baseDetail
            }
            items.add(
                MetroServiceLineItem(
                    id = "bus:${busOp.operatorKey}",
                    operatorName = busOp.operatorName,
                    lineName = busOp.areaLabel,
                    lineColor = accentColor,
                    linePrefix = "BUS",
                    isCircleBadge = false,
                    category = MetroServiceCategory.BUS,
                    statusKind = busStatusKind,
                    statusLabel = busLabel,
                    detailText = busDetail,
                    focusLatLon = busOp.focusLatLon,
                    focusStationName = busOp.focusLabel
                )
            )
        }
    } else if (busActiveCount > 0) {
        val (coord, focusName) = resolveLineFocusCoordinate("西東京バス")
        val busStatusKind = if (busDelayedCount >= 3) "delay" else "normal"
        val busLabel = if (busDelayedCount >= 3) "一部遅延" else "平常運転"
        val busDetail = if (busDelayedCount >= 3) {
            "稼働中 ${busActiveCount}便のうち ${busDelayedCount}便に遅れが発生しています。"
        } else {
            "稼働中 ${busActiveCount}便はおおむね定刻通り運行しています。"
        }
        items.add(
            MetroServiceLineItem(
                id = "bus:nishitokyo",
                operatorName = "西東京バス",
                lineName = "西東京バス（八王子・高尾・青梅エリア）",
                lineColor = Color(0xFFC0262D),
                linePrefix = "BUS",
                isCircleBadge = false,
                category = MetroServiceCategory.BUS,
                statusKind = busStatusKind,
                statusLabel = busLabel,
                detailText = busDetail,
                focusLatLon = coord,
                focusStationName = focusName
            )
        )
    }

    // 優先度順ソート: 運転見合わせ → 明確な理由がある遅延 → 理由なし一部列車遅延 → お知らせ → 平常運転
    val sorted = items.sortedWith(
        compareBy<MetroServiceLineItem> {
            computeServiceStatusPriorityRank(it.statusKind, it.detailText)
        }.thenBy { it.category.ordinal }.thenBy { it.lineName }
    )

    return MetroServiceBoardSnapshot(
        items = sorted,
        suspendedCount = sorted.count { it.statusKind == "suspend" },
        delayedCount = sorted.count { it.statusKind == "delay" },
        infoCount = sorted.count { it.statusKind == "info" },
        normalCount = sorted.count { it.statusKind == "normal" },
        hasLiveFeed = hasLive,
        updatedTimeLabel = if (hasLive) "${hhmm}現在" else "オフライン"
    )
}

@Composable
internal fun MetroServiceStatusBoardDialog(
    onDismiss: () -> Unit,
    onFocusMap: (lat: Double, lon: Double, label: String) -> Unit,
    onSearchDetour: (avoidLineHint: String) -> Unit,
    standardApiKey: String? = null,
    challengeApiKey: String? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshNonce by remember { mutableIntStateOf(0) }
    var isRefreshing by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(MetroServiceCategory.ALL) }
    var expandedIds by remember { mutableStateOf(emptySet<String>()) }

    val snapshot = remember(refreshNonce) {
        val now = LocalDateTime.now()
        buildMetroServiceStatusBoard(
            jrStatuses = JrEastRealtimeManager.getServiceStatusSnapshot(now),
            privateStatuses = OdptPrivateRailRealtimeManager.getServiceStatusSnapshot(now),
            busActiveCount = NishiTokyoBusRealtimeManager.activeFeedEntityCount(),
            busDelayedCount = 0,
            now = now,
            busSummaries = MultiBusRealtimeManager.getOperatorStatusSummaries(),
            jrCentralStatuses = JrCentralRealtimeManager.getServiceStatusSnapshot(now)
        )
    }

    suspend fun refreshBoardFeeds() = withContext(Dispatchers.IO) {
        coroutineScope {
            val jrJob = async {
                runCatching {
                    JrEastRealtimeManager.fetchLiveOdptFeeds(
                        context = context,
                        apiKey = challengeApiKey,
                        standardApiKey = standardApiKey,
                        forceRefresh = true
                    )
                }
            }
            val jrcJob = async {
                runCatching {
                    JrCentralRealtimeManager.fetchLiveFeeds(
                        context = context,
                        forceRefresh = true
                    )
                }
            }
            val privJob = async {
                runCatching {
                    // 運行情報ボードは超軽量な一括 TrainInformation のみ取得（128kbpsでも約0.5秒）
                    OdptPrivateRailRealtimeManager.fetchLiveOdptFeeds(
                        context = context,
                        challengeApiKey = challengeApiKey,
                        standardApiKey = standardApiKey,
                        forceRefresh = true,
                        includeTrainPositions = false
                    )
                }
            }
            val busJob = async {
                runCatching {
                    MultiBusRealtimeManager.fetchLiveFeeds(
                        context = context,
                        standardApiKey = standardApiKey,
                        challengeApiKey = challengeApiKey,
                        forceRefresh = true
                    )
                }
            }
            jrJob.await()
            jrcJob.await()
            privJob.await()
            busJob.await()
        }
    }

    // 開いた際にライブデータが未取得なら非同期で初回フェッチ
    LaunchedEffect(Unit) {
        if (!snapshot.hasLiveFeed) {
            isRefreshing = true
            refreshBoardFeeds()
            isRefreshing = false
            refreshNonce++
        }
    }

    val filteredItems = remember(snapshot, selectedCategory) {
        when (selectedCategory) {
            MetroServiceCategory.ALL -> snapshot.items
            MetroServiceCategory.DISRUPTED -> snapshot.items.filter { it.statusKind != "normal" }
            else -> snapshot.items.filter { it.category == selectedCategory }
        }
    }

    val maxDialogH = (LocalConfiguration.current.screenHeightDp * 0.84f).dp

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 16.dp)
                .heightIn(max = maxDialogH)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ヘッダー
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "首都圏 運行情報",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val badgeBg = when {
                                snapshot.suspendedCount > 0 -> Color(0xFFFCE8E6)
                                snapshot.delayedCount > 0 -> Color(0xFFFFF3E0)
                                snapshot.hasLiveFeed -> Color(0xFFE6F4EA)
                                else -> MaterialTheme.colorScheme.surfaceVariant
                            }
                            val badgeFg = when {
                                snapshot.suspendedCount > 0 -> Color(0xFFC5221F)
                                snapshot.delayedCount > 0 -> Color(0xFFE65100)
                                snapshot.hasLiveFeed -> Color(0xFF137333)
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            val badgeText = when {
                                snapshot.suspendedCount > 0 -> "見合わせ ${snapshot.suspendedCount} · 遅延 ${snapshot.delayedCount}"
                                snapshot.delayedCount > 0 -> "遅延 ${snapshot.delayedCount}路線"
                                snapshot.hasLiveFeed -> "おおむね平常"
                                else -> "オフライン"
                            }
                            Surface(shape = RoundedCornerShape(8.dp), color = badgeBg) {
                                Text(
                                    text = badgeText,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = badgeFg,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        Text(
                            text = "JR東日本・JR東海・私鉄・地下鉄・バス（${snapshot.updatedTimeLabel}）",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = {
                                if (!isRefreshing) {
                                    isRefreshing = true
                                    scope.launch {
                                        refreshBoardFeeds()
                                        isRefreshing = false
                                        refreshNonce++
                                    }
                                }
                            },
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                if (isRefreshing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Refresh,
                                        contentDescription = "更新",
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        Surface(
                            onClick = onDismiss,
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "閉じる",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                // カテゴリフィルタチップ
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MetroServiceCategory.entries.forEach { cat ->
                        val selected = selectedCategory == cat
                        val countSuffix = when (cat) {
                            MetroServiceCategory.DISRUPTED -> if (snapshot.disruptionCount + snapshot.infoCount > 0) " (${snapshot.disruptionCount + snapshot.infoCount})" else ""
                            else -> ""
                        }
                        Surface(
                            onClick = { selectedCategory = cat },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            border = if (selected) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = "${cat.label}$countSuffix",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                // 路線一覧
                if (filteredItems.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = when {
                                isRefreshing -> "最新の運行情報を取得しています…"
                                !snapshot.hasLiveFeed -> "オフラインのため運行情報を取得できません"
                                selectedCategory == MetroServiceCategory.DISRUPTED -> "現在、遅延・運転見合わせ中の路線はありません"
                                else -> "該当する路線情報はありません"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (!snapshot.hasLiveFeed && !isRefreshing) {
                            Text(
                                text = "オンライン接続後に右上の更新ボタンから最新情報を取得できます。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredItems, key = { it.id }) { item ->
                            val isExpanded = item.id in expandedIds || item.statusKind == "suspend" || item.statusKind == "delay"
                            val statusBg = when (item.statusKind) {
                                "suspend" -> Color(0xFFDC2626)
                                "delay" -> Color(0xFFEA580C)
                                "info" -> Color(0xFF0284C7)
                                else -> Color(0xFF15803D)
                            }
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    width = if (item.statusKind == "suspend" || item.statusKind == "delay") 1.2.dp else 0.8.dp,
                                    color = if (item.statusKind == "suspend" || item.statusKind == "delay") statusBg.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        expandedIds = if (item.id in expandedIds) expandedIds - item.id else expandedIds + item.id
                                    }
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
                                            val badgeShape = if (item.isCircleBadge) CircleShape else RoundedCornerShape(4.dp)
                                            if (item.linePrefix.isNotBlank()) {
                                                Box(
                                                    modifier = Modifier
                                                        .size(26.dp)
                                                        .clip(badgeShape)
                                                        .background(Color.White)
                                                        .border(2.2.dp, item.lineColor, badgeShape),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Text(
                                                        text = item.linePrefix.take(3),
                                                        color = Color(0xFF0F172A),
                                                        fontSize = if (item.linePrefix.length >= 3) 8.sp else 10.sp,
                                                        fontWeight = FontWeight.Black,
                                                        maxLines = 1,
                                                        softWrap = false
                                                    )
                                                }
                                            } else {
                                                Box(
                                                    modifier = Modifier
                                                        .size(26.dp)
                                                        .clip(RoundedCornerShape(4.dp))
                                                        .background(item.lineColor)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = item.lineName,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = item.operatorName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Spacer(Modifier.width(6.dp))
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = statusBg
                                        ) {
                                            Text(
                                                text = item.statusLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color.White,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                            )
                                        }
                                    }

                                    AnimatedVisibility(
                                        visible = isExpanded,
                                        enter = expandVertically(tween(160)) + fadeIn(tween(130)),
                                        exit = shrinkVertically(tween(140)) + fadeOut(tween(100))
                                    ) {
                                        Column(modifier = Modifier.padding(top = 8.dp)) {
                                            if (item.detailText.isNotBlank()) {
                                                Text(
                                                    text = item.detailText,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    lineHeight = 18.sp
                                                )
                                                Spacer(Modifier.height(8.dp))
                                            }
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                if (item.focusLatLon != null) {
                                                    OutlinedButton(
                                                        onClick = {
                                                            onFocusMap(
                                                                item.focusLatLon.first,
                                                                item.focusLatLon.second,
                                                                item.focusStationName ?: item.lineName
                                                            )
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                        modifier = Modifier.height(30.dp)
                                                    ) {
                                                        Text(
                                                            text = "地図で見る（${item.focusStationName ?: "周辺"}）",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                                if (item.statusKind == "suspend" || item.statusKind == "delay") {
                                                    Button(
                                                        onClick = { onSearchDetour(item.lineName) },
                                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                                        modifier = Modifier.height(30.dp)
                                                    ) {
                                                        Text(
                                                            text = "迂回ルート検索",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            fontWeight = FontWeight.Bold
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(8.dp)) }
                    }
                }
            }
        }
    }
}

// ============================================================================
// ナビ中「乗り遅れ・遅延リカバリー」ワンタップ再検索ダイアログ
// ============================================================================

internal data class NavRecoveryOriginOption(
    val label: String,
    val waypoint: RouteWaypoint
)

/**
 * ナビ中の現在地および現在レグの次停車駅から、リカバリー再検索用の出発地点候補を生成する。
 */
internal fun buildNavRecoveryOrigins(
    currentItinerary: Itinerary?,
    currentLocation: Location?,
    fallbackLatLon: Pair<Double, Double>?,
    now: LocalDateTime = LocalDateTime.now()
): List<NavRecoveryOriginOption> {
    val options = ArrayList<NavRecoveryOriginOption>(2)
    val locPt = currentLocation?.let { it.latitude to it.longitude } ?: fallbackLatLon
    if (locPt != null) {
        options.add(
            NavRecoveryOriginOption(
                label = "現在地から",
                waypoint = RouteWaypoint(name = "現在地", lat = locPt.first, lon = locPt.second)
            )
        )
    }

    val activeLeg = currentItinerary?.legs?.firstOrNull { leg ->
        !leg.isWalk && leg.lineName != "自転車" && (leg.arrTime == null || now.isBefore(leg.arrTime.plusMinutes(5)))
    }
    if (activeLeg != null && activeLeg.stopCoords.size >= 2 && activeLeg.intermediateStops.size == activeLeg.stopCoords.size) {
        // 現在地に最も近い前方停車駅（または降車駅）を候補に追加
        val nextIdx = if (currentLocation != null) {
            var bestSeg = 0
            var bestDist = Double.MAX_VALUE
            for (i in 0 until activeLeg.stopCoords.lastIndex) {
                val (_, perp) = projectPointOnBusSegment(
                    currentLocation.latitude, currentLocation.longitude,
                    activeLeg.stopCoords[i].first, activeLeg.stopCoords[i].second,
                    activeLeg.stopCoords[i + 1].first, activeLeg.stopCoords[i + 1].second
                )
                if (perp < bestDist) {
                    bestDist = perp
                    bestSeg = i
                }
            }
            (bestSeg + 1).coerceIn(1, activeLeg.intermediateStops.lastIndex)
        } else {
            1.coerceAtMost(activeLeg.intermediateStops.lastIndex)
        }
        val stName = cleanBusStopDisplayName(activeLeg.intermediateStops[nextIdx])
        val stCoord = activeLeg.stopCoords[nextIdx]
        if (stName.isNotBlank()) {
            options.add(
                NavRecoveryOriginOption(
                    label = "次駅（${stName}）から",
                    waypoint = RouteWaypoint(name = stName, lat = stCoord.first, lon = stCoord.second)
                )
            )
        }
    }
    return options
}

@Composable
internal fun NavRecoveryDialog(
    currentItinerary: Itinerary?,
    currentLocation: Location?,
    fallbackLatLon: Pair<Double, Double>?,
    destinationWaypoint: RouteWaypoint?,
    avoidPaidTrains: Boolean,
    searcher: RouteSearcher?,
    roadRouter: RoadRouter?,
    railRouter: RailRouter?,
    onSwitchItinerary: (Itinerary) -> Unit,
    onDismiss: () -> Unit
) {
    val origins = remember(currentItinerary, currentLocation?.latitude, currentLocation?.longitude, fallbackLatLon) {
        buildNavRecoveryOrigins(currentItinerary, currentLocation, fallbackLatLon, LocalDateTime.now())
    }
    val destWp = remember(destinationWaypoint, currentItinerary) {
        destinationWaypoint ?: currentItinerary?.legs?.lastOrNull()?.let { lastLeg ->
            val pt = lastLeg.path.lastOrNull() ?: lastLeg.stopCoords.lastOrNull()
            if (pt != null) RouteWaypoint(name = lastLeg.toName, lat = pt.first, lon = pt.second) else null
        }
    }

    var selectedOriginIdx by remember(origins) { mutableIntStateOf(0) }
    var departOffsetMin by remember { mutableIntStateOf(0) } // 0 = 今すぐ, 5 = 5分後, 10 = 10分後
    var isSearching by remember { mutableStateOf(true) }
    var candidates by remember { mutableStateOf<List<Itinerary>>(emptyList()) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedOriginIdx, departOffsetMin, destWp, searcher) {
        val origin = origins.getOrNull(selectedOriginIdx)?.waypoint
        if (origin == null || destWp == null || searcher == null) {
            isSearching = false
            candidates = emptyList()
            errorMsg = "現在地または目的地の情報が不足しています"
            return@LaunchedEffect
        }
        isSearching = true
        errorMsg = null
        val targetTime = LocalDateTime.now().plusMinutes(departOffsetMin.toLong())
        val found = withContext(Dispatchers.Default) {
            runCatching {
                searcher.findRoutesWithWaypoints(
                    waypoints = listOf(origin, destWp),
                    now = targetTime,
                    timeType = TimeTargetType.DEPART,
                    roadRouter = roadRouter,
                    railRouter = railRouter,
                    avoidPaidTrains = avoidPaidTrains,
                    sortMode = SortMode.FASTEST
                )
            }.getOrDefault(emptyList())
        }
        candidates = found.take(5)
        isSearching = false
        if (candidates.isEmpty()) {
            errorMsg = "条件に合う代替ルートが見つかりませんでした"
        }
    }

    val maxDialogH = (LocalConfiguration.current.screenHeightDp * 0.80f).dp

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            shadowElevation = 12.dp,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 16.dp)
                .heightIn(max = maxDialogH)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ヘッダー
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "乗り遅れ・遅延リカバリー再検索",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.ExtraBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "目的地: ${destWp?.name ?: "目的地"} への最新ルートへ即切替",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.size(32.dp)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "閉じる",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // 出発地切替（現在地 / 次停車駅）＋ 出発時刻オフセット（今すぐ / +5分 / +10分）
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    origins.forEachIndexed { idx, opt ->
                        val sel = idx == selectedOriginIdx
                        Surface(
                            onClick = { selectedOriginIdx = idx },
                            shape = RoundedCornerShape(14.dp),
                            color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            border = if (sel) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Text(
                                text = opt.label,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    listOf(0 to "今すぐ", 5 to "+5分後", 10 to "+10分後").forEach { (min, lbl) ->
                        val sel = departOffsetMin == min
                        Surface(
                            onClick = { departOffsetMin = min },
                            shape = RoundedCornerShape(14.dp),
                            color = if (sel) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(
                                1.dp,
                                if (sel) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.outlineVariant
                            )
                        ) {
                            Text(
                                text = lbl,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (sel) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(4.dp))

                if (isSearching) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.8.dp)
                        Text(
                            text = "最新の代替ルートを検索しています…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else if (candidates.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = errorMsg ?: "代替ルートが見つかりませんでした",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    val badgesList = remember(candidates) { RouteSearcher.computeCandidateBadges(candidates) }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(candidates.indices.toList()) { idx ->
                            val cand = candidates[idx]
                            val badges = badgesList.getOrElse(idx) { CandidateBadges() }
                            val durMin = Duration.between(cand.departure, cand.arrival).toMinutes().coerceAtLeast(1L)
                            val lineSummary = cand.legs
                                .filter { !it.isWalk && it.lineName.isNotBlank() }
                                .map { it.lineName }
                                .distinct()
                                .joinToString(" → ")
                                .ifBlank { "徒歩ルート" }
                            val fareVal = cand.fare ?: cand.knownFare.takeIf { it > 0 }
                            val maxDelay = cand.legs.filter { it.isRealtime }.maxOfOrNull { it.delayMinutes } ?: 0

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    if (idx == 0) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
                                    else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = "${hm(cand.departure)} → ${hm(cand.arrival)}",
                                                style = MaterialTheme.typography.titleMedium,
                                                fontWeight = FontWeight.ExtraBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (badges.isFastest) {
                                                Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFF1A73E8)) {
                                                    Text("早", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                }
                                            }
                                            if (badges.isCheapest) {
                                                Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFF059669)) {
                                                    Text("安", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                }
                                            }
                                            if (badges.isFewestTransfers && !badges.isFastest) {
                                                Surface(shape = RoundedCornerShape(4.dp), color = Color(0xFF7C3AED)) {
                                                    Text("楽", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Black, modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp))
                                                }
                                            }
                                        }
                                        Button(
                                            onClick = { onSwitchItinerary(cand) },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                                            modifier = Modifier.height(30.dp)
                                        ) {
                                            Text("切替", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Text(
                                        text = lineSummary,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )

                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "約${formatDurationHoursMinutes(durMin)}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = if (cand.transfers == 0) "乗換なし" else "乗換${cand.transfers}回",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (fareVal != null) {
                                            Text(
                                                text = "IC ${fareVal}円",
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                        if (maxDelay >= 1) {
                                            Text(
                                                text = "遅れ+${maxDelay}分",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFFDC2626)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(6.dp)) }
                    }
                }
            }
        }
    }
}
