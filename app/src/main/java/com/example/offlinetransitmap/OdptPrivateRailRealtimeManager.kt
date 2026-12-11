package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 私鉄・地下鉄（京王電鉄・東京メトロ・都営交通・小田急・東急・西武・東武・京急など）共通の
 * ODPT リアルタイム列車位置 (`odpt:Train`) ・運行情報 (`odpt:TrainInformation`) エンジン。
 *
 * - 非公式に構築した時刻表バンドル（高尾線を含む `keio.bundle`、および各私鉄バンドル）に対しても、
 *   1) 地図上リアルタイム位置表示: ODPT駅ID (`odpt.Station:...`) と `timetable.db` の座標を直接紐づけて高精度表示
 *   2) 路線運行情報: ODPT路線ID (`odpt.Railway:...`) 完全一致で遅延・見合わせバナーを表示
 *   3) 発車標・停車駅詳細・経路検索: 「①路線一致 ＋ ②種別一致 ＋ ③行先一致 ＋ ④現在在線駅＆遅延補正時刻一致」の
 *      4要素複合照合で、公式列番が trip_id に含まれない便でも1対1でリアルタイム遅延・現在位置を反映
 * - 別路線の遅延や位置を絶対に混入させない厳密路線一致・鮮度チェック（10分以内）を徹底。
 */
object OdptPrivateRailRealtimeManager {

    private const val TAG = "OdptPrivRT"
    private val TOKYO_ZONE: ZoneId = ZoneId.of("Asia/Tokyo")

    // 10分超の古いスナップショット・キャッシュはライブ遅延・位置として表示しない
    private const val LIVE_FEED_MAX_AGE_SECONDS = 600L

    // バッテリー・通信量節約用のクールダウン＆失敗エンドポイントバックオフ
    @Volatile
    private var lastLiveFetchMs = 0L
    private const val LIVE_FETCH_MIN_INTERVAL_MS = 60_000L
    private const val ENDPOINT_FAILURE_BACKOFF_MS = 15 * 60_000L
    private val failedEndpointBackoffUntilMs = ConcurrentHashMap<String, Long>()
    private val preferredEndpointCache = ConcurrentHashMap<String, Pair<String, String>>()
    private val lowBwRotationCounter = AtomicInteger(0)

    data class OperatorConfig(
        val operatorId: String,
        val slug: String,
        val operatorJa: String,
        val preferChallengeApi: Boolean
    )

    val SUPPORTED_OPERATORS: List<OperatorConfig> = listOf(
        OperatorConfig("odpt.Operator:Keio", "keio", "京王電鉄", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:TokyoMetro", "tokyometro", "東京メトロ", preferChallengeApi = false),
        OperatorConfig("odpt.Operator:Toei", "toei", "東京都交通局", preferChallengeApi = false),
        OperatorConfig("odpt.Operator:Odakyu", "odakyu", "小田急電鉄", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:Tokyu", "tokyu", "東急電鉄", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:Seibu", "seibu", "西武鉄道", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:Tobu", "tobu", "東武鉄道", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:Keikyu", "keikyu", "京急電鉄", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:TamaMonorail", "tamamonorail", "多摩都市モノレール", preferChallengeApi = false),
        OperatorConfig("odpt.Operator:MIR", "mir", "つくばエクスプレス", preferChallengeApi = false),
        OperatorConfig("odpt.Operator:TWR", "twr", "りんかい線", preferChallengeApi = false),
        OperatorConfig("odpt.Operator:Keisei", "keisei", "京成電鉄", preferChallengeApi = true),
        OperatorConfig("odpt.Operator:Sotetsu", "sotetsu", "相模鉄道", preferChallengeApi = true)
    )

    private val SUPPORTED_OPERATOR_IDS: Set<String> by lazy {
        SUPPORTED_OPERATORS.map { it.operatorId }.toSet()
    }

    data class PrivateTrainEntry(
        val trainNumber: String,
        val operatorId: String,
        val railwayId: String,
        val lineNameJa: String,
        val delaySeconds: Int,
        val fromStationId: String,
        val toStationId: String,
        val destinationStationId: String,
        val trainTypeId: String,
        val trainTypeJa: String,
        val railDirectionId: String,
        val carComposition: Int,
        val updatedEpochSec: Long,
        val validUntilEpochSec: Long
    )

    data class PrivateTrainInfoEntry(
        val operatorId: String,
        val railwayId: String,
        val lineNameJa: String,
        val statusTextJa: String,
        val statusKind: String, // "normal", "delay", "suspend", "info"
        val updatedEpochSec: Long,
        val validUntilEpochSec: Long
    )

    internal data class TripStopMeta(
        val seq: Int,
        val stationId: String,
        val canonicalStationId: String,
        val name: String,
        val arrSec: Int,
        val depSec: Int
    )

    private data class StationGeoMeta(
        val stationId: String,
        val canonicalId: String,
        val name: String,
        val lat: Double,
        val lon: Double
    )

    private data class RouteDbMeta(
        val canonicalRailwayId: String,
        val name: String,
        val operator: String,
        val colorHex: String
    )

    private data class TripDbHeader(
        val tripNo: Long,
        val tripId: String,
        val routeId: String,
        val canonicalRailwayId: String,
        val lineName: String,
        val operator: String,
        val trainType: String,
        val headsign: String,
        val serviceId: String
    )

    // 代表的な ODPT 路線ID -> 日本語路線名・デフォルトカラー
    private val ODPT_RAILWAY_META: Map<String, Pair<String, String>> = mapOf(
        // 京王電鉄
        "odpt.Railway:Keio.Keio" to Pair("京王線", "#C70075"),
        "odpt.Railway:Keio.KeioNew" to Pair("京王新線", "#C70075"),
        "odpt.Railway:Keio.Sagamihara" to Pair("相模原線", "#C70075"),
        "odpt.Railway:Keio.Takao" to Pair("高尾線", "#C70075"),
        "odpt.Railway:Keio.Keibajo" to Pair("競馬場線", "#C70075"),
        "odpt.Railway:Keio.Dobutsuen" to Pair("動物園線", "#C70075"),
        "odpt.Railway:Keio.Inokashira" to Pair("井の頭線", "#024287"),
        // 東京メトロ
        "odpt.Railway:TokyoMetro.Ginza" to Pair("銀座線", "#FF9500"),
        "odpt.Railway:TokyoMetro.Marunouchi" to Pair("丸ノ内線", "#F62E36"),
        "odpt.Railway:TokyoMetro.MarunouchiBranch" to Pair("丸ノ内線方南町支線", "#F62E36"),
        "odpt.Railway:TokyoMetro.Hibiya" to Pair("日比谷線", "#B5B5AC"),
        "odpt.Railway:TokyoMetro.Tozai" to Pair("東西線", "#009BBF"),
        "odpt.Railway:TokyoMetro.Chiyoda" to Pair("千代田線", "#00BB85"),
        "odpt.Railway:TokyoMetro.Yurakucho" to Pair("有楽町線", "#C1A470"),
        "odpt.Railway:TokyoMetro.Hanzomon" to Pair("半蔵門線", "#8F76D6"),
        "odpt.Railway:TokyoMetro.Namboku" to Pair("南北線", "#00AC9B"),
        "odpt.Railway:TokyoMetro.Fukutoshin" to Pair("副都心線", "#9C5E31"),
        // 都営交通
        "odpt.Railway:Toei.Asakusa" to Pair("都営浅草線", "#FF535F"),
        "odpt.Railway:Toei.Mita" to Pair("都営三田線", "#0067B0"),
        "odpt.Railway:Toei.Shinjuku" to Pair("都営新宿線", "#9FB01C"),
        "odpt.Railway:Toei.Oedo" to Pair("都営大江戸線", "#CF3366"),
        "odpt.Railway:Toei.Arakawa" to Pair("都電荒川線", "#EE86A7"),
        "odpt.Railway:Toei.NipporiToneri" to Pair("日暮里・舎人ライナー", "#FF69B4"),
        // 小田急電鉄
        "odpt.Railway:Odakyu.Odawara" to Pair("小田原線", "#0085CE"),
        "odpt.Railway:Odakyu.Enoshima" to Pair("江ノ島線", "#0085CE"),
        "odpt.Railway:Odakyu.Tama" to Pair("多摩線", "#0085CE"),
        // 東急電鉄
        "odpt.Railway:Tokyu.Toyoko" to Pair("東横線", "#DA0442"),
        "odpt.Railway:Tokyu.Meguro" to Pair("目黒線", "#009CD3"),
        "odpt.Railway:Tokyu.DenEnToshi" to Pair("田園都市線", "#00AA8E"),
        "odpt.Railway:Tokyu.Oimachi" to Pair("大井町線", "#F18C43"),
        "odpt.Railway:Tokyu.Ikegami" to Pair("池上線", "#EE86A7"),
        "odpt.Railway:Tokyu.TokyuTamagawa" to Pair("東急多摩川線", "#AE0379"),
        "odpt.Railway:Tokyu.Setagaya" to Pair("世田谷線", "#FCC80D"),
        "odpt.Railway:Tokyu.Kodomonokuni" to Pair("こどもの国線", "#0071BE"),
        "odpt.Railway:Tokyu.TokyuShinYokohama" to Pair("東急新横浜線", "#890D84"),
        // 西武鉄道
        "odpt.Railway:Seibu.Ikebukuro" to Pair("池袋線", "#FF710A"),
        "odpt.Railway:Seibu.SeibuChichibu" to Pair("西武秩父線", "#FF710A"),
        "odpt.Railway:Seibu.SeibuYurakucho" to Pair("西武有楽町線", "#FF710A"),
        "odpt.Railway:Seibu.Toshima" to Pair("豊島線", "#FF710A"),
        "odpt.Railway:Seibu.Sayama" to Pair("狭山線", "#FF710A"),
        "odpt.Railway:Seibu.Shinjuku" to Pair("新宿線", "#00A8B5"),
        "odpt.Railway:Seibu.Haijima" to Pair("拝島線", "#00A8B5"),
        "odpt.Railway:Seibu.Seibuen" to Pair("西武園線", "#00A943"),
        "odpt.Railway:Seibu.Kokubunji" to Pair("国分寺線", "#00A943"),
        "odpt.Railway:Seibu.Tamako" to Pair("多摩湖線", "#FFBE00"),
        "odpt.Railway:Seibu.Tamagawa" to Pair("多摩川線", "#FF710A"),
        "odpt.Railway:Seibu.Yamaguchi" to Pair("西武山口線（レオライナー）", "#FF710A"),
        // 東武鉄道
        "odpt.Railway:Tobu.TobuSkytree" to Pair("東武スカイツリーライン", "#0F6CC3"),
        "odpt.Railway:Tobu.TobuSkytreeBranch" to Pair("東武スカイツリーライン（押上〜曳舟）", "#0F6CC3"),
        "odpt.Railway:Tobu.Isesaki" to Pair("伊勢崎線", "#E62119"),
        "odpt.Railway:Tobu.Nikko" to Pair("日光線", "#F5A302"),
        "odpt.Railway:Tobu.Kinugawa" to Pair("鬼怒川線", "#F5A302"),
        "odpt.Railway:Tobu.TobuUrbanPark" to Pair("東武アーバンパークライン", "#00B2E5"),
        "odpt.Railway:Tobu.Tojo" to Pair("東上線", "#004098"),
        "odpt.Railway:Tobu.Ogose" to Pair("越生線", "#004098"),
        "odpt.Railway:Tobu.Kameido" to Pair("亀戸線", "#226BB8"),
        "odpt.Railway:Tobu.Daishi" to Pair("大師線", "#226BB8"),
        "odpt.Railway:Tobu.Sano" to Pair("東武佐野線", "#E62119"),
        "odpt.Railway:Tobu.Koizumi" to Pair("東武小泉線", "#E62119"),
        "odpt.Railway:Tobu.KoizumiBranch" to Pair("東武小泉線（支線）", "#E62119"),
        "odpt.Railway:Tobu.Kiryu" to Pair("東武桐生線", "#E62119"),
        "odpt.Railway:Tobu.Utsunomiya" to Pair("東武宇都宮線", "#F5A302"),
        // 東急電鉄（別名）
        "odpt.Railway:Tokyu.ShinYokohama" to Pair("東急新横浜線", "#890D84"),
        // 京急電鉄
        "odpt.Railway:Keikyu.Main" to Pair("京急本線", "#E8334A"),
        "odpt.Railway:Keikyu.Airport" to Pair("京急空港線", "#E8334A"),
        "odpt.Railway:Keikyu.Daishi" to Pair("京急大師線", "#E8334A"),
        "odpt.Railway:Keikyu.Zushi" to Pair("京急逗子線", "#E8334A"),
        "odpt.Railway:Keikyu.Kurihama" to Pair("京急久里浜線", "#E8334A"),
        // 多摩都市モノレール
        "odpt.Railway:TamaMonorail.TamaMonorail" to Pair("多摩モノレール", "#EC6800"),
        // つくばエクスプレス (MIR)
        "odpt.Railway:MIR.TsukubaExpress" to Pair("つくばエクスプレス", "#003B82"),
        // りんかい線 (TWR)
        "odpt.Railway:TWR.Rinkai" to Pair("りんかい線", "#004098"),
        // 京成電鉄
        "odpt.Railway:Keisei.Main" to Pair("京成本線", "#005AAA"),
        "odpt.Railway:Keisei.Oshiage" to Pair("京成押上線", "#005AAA"),
        "odpt.Railway:Keisei.Kanamachi" to Pair("京成金町線", "#005AAA"),
        "odpt.Railway:Keisei.Chiba" to Pair("京成千葉線", "#005AAA"),
        "odpt.Railway:Keisei.Chihara" to Pair("京成千原線", "#005AAA"),
        "odpt.Railway:Keisei.HigashiNarita" to Pair("京成東成田線", "#005AAA"),
        "odpt.Railway:Keisei.NaritaSkyAccess" to Pair("成田スカイアクセス線", "#FF7F00"),
        "odpt.Railway:Keisei.NaritaAirport" to Pair("成田スカイアクセス線", "#FF7F00"),
        // 相模鉄道（相鉄）
        "odpt.Railway:Sotetsu.Main" to Pair("相鉄本線", "#004098"),
        "odpt.Railway:Sotetsu.Izumino" to Pair("相鉄いずみ野線", "#004098"),
        "odpt.Railway:Sotetsu.SotetsuShinYokohama" to Pair("相鉄新横浜線", "#004098"),
        "odpt.Railway:Sotetsu.ShinYokohama" to Pair("相鉄新横浜線", "#004098"),
        "odpt.Railway:Sotetsu.SotetsuJRDirect" to Pair("相鉄・JR直通線", "#004098"),
        "odpt.Railway:Sotetsu.JRDirect" to Pair("相鉄・JR直通線", "#004098")
    )

    @Volatile
    private var initialized = false

    @Volatile
    var lastFetchStatus: String = ""
        private set

    @Volatile
    var lastMatchSummary: String = ""
        private set

    @Volatile
    private var trainsByRailway: Map<String, List<PrivateTrainEntry>> = emptyMap()

    @Volatile
    private var trainsByOperator: Map<String, List<PrivateTrainEntry>> = emptyMap()

    @Volatile
    private var trainInfoByRailway: Map<String, PrivateTrainInfoEntry> = emptyMap()

    @Volatile
    private var latestTrainFeedEpochSec: Long = 0L

    @Volatile
    private var latestInfoFeedEpochSec: Long = 0L

    @Volatile
    private var totalTrainCount: Int = 0

    @Volatile
    private var totalDelayedTrainCount: Int = 0

    @Volatile
    private var dbStationsByCanonicalId: Map<String, StationGeoMeta>? = null

    @Volatile
    private var dbStationsByOpSuffix: Map<String, StationGeoMeta>? = null

    @Volatile
    private var dbRoutesByCanonicalId: Map<String, RouteDbMeta>? = null

    @Volatile
    private var dbTripHeaderCache: Map<Long, TripDbHeader>? = null

    private val tripStopsCache = ConcurrentHashMap<Long, List<TripStopMeta>>()
    private val segmentTrackCache = ConcurrentHashMap<String, List<Pair<Double, Double>>>()
    private val lock = Any()

    // ========================================================================
    // 1. 路線・駅ID 正規化 & 種別変換（Pure Kotlin）
    // ========================================================================

    fun isPrivateOdptRoute(routeId: String, operator: String = ""): Boolean {
        if (routeId.contains("odpt.Railway:")) {
            if (routeId.contains("JR-East", ignoreCase = true) || routeId.contains("JR-Central", ignoreCase = true)) {
                return false
            }
            return true
        }
        val op = operator.trim()
        return op.contains("京王") || op.contains("東京メトロ") || op.contains("都営") ||
            op.contains("東京都交通局") || op.contains("小田急") || op.contains("東急") ||
            op.contains("西武") || op.contains("東武") || op.contains("京急") ||
            op.contains("多摩モノレール") || op.contains("多摩都市モノレール") ||
            op.contains("つくばエクスプレス") || op.contains("首都圏新都市") ||
            op.contains("りんかい") || op.contains("東京臨海高速") ||
            op.contains("京成") || op.contains("相鉄") || op.contains("相模鉄道")
    }

    /**
     * 現在地・表示エリアから 128kbps 低速回線時に優先取得すべき私鉄スラッグを決定する。
     */
    internal fun resolvePriorityOperatorsForLocation(lat: Double?, lon: Double?): Set<String> {
        if (lat == null || lon == null) {
            return setOf("keio", "tokyometro", "toei", "odakyu", "tokyu")
        }
        val set = LinkedHashSet<String>()
        // 西東京・多摩エリア
        if (lon <= 139.58) {
            set.add("keio")
            set.add("tamamonorail")
            set.add("odakyu")
            set.add("seibu")
        }
        // 神奈川・横浜・湘南エリア
        if (lat <= 35.58) {
            set.add("sotetsu")
            set.add("tokyu")
            set.add("keikyu")
            set.add("odakyu")
        }
        // 都心・湾岸エリア
        if (lat in 35.58..35.78 && lon in 139.58..139.86) {
            set.add("tokyometro")
            set.add("toei")
            set.add("twr")
            set.add("keio")
            set.add("tokyu")
        }
        // 東部・千葉・茨城・埼玉エリア
        if (lon >= 139.75 || lat >= 35.76) {
            set.add("keisei")
            set.add("mir")
            set.add("tobu")
            set.add("tokyometro")
        }
        if (set.isEmpty()) {
            set.addAll(listOf("keio", "tokyometro", "toei", "odakyu", "tokyu"))
        }
        return set
    }

    internal fun extractCanonicalOdptRailwayId(routeId: String): String {
        val raw = routeId.trim()
        val idx = raw.indexOf("odpt.Railway:")
        if (idx < 0) return ""
        val sub = raw.substring(idx)
        return sub.removeSuffix(":extra-fare").trim()
    }

    internal fun extractCanonicalOdptStationId(stationId: String): String {
        val raw = stationId.trim()
        val idx = raw.indexOf("odpt.Station:")
        if (idx < 0) return ""
        return raw.substring(idx).trim()
    }

    internal fun extractOperatorFromOdptId(odptId: String): String {
        val body = when {
            odptId.contains("odpt.Railway:") -> odptId.substringAfter("odpt.Railway:")
            odptId.contains("odpt.Station:") -> odptId.substringAfter("odpt.Station:")
            odptId.contains("odpt.Operator:") -> odptId.substringAfter("odpt.Operator:")
            else -> return ""
        }
        val opSlug = body.substringBefore('.').trim()
        return if (opSlug.isNotEmpty()) "odpt.Operator:$opSlug" else ""
    }

    internal fun resolveLineNameJa(railwayId: String): String {
        val canon = extractCanonicalOdptRailwayId(railwayId).ifEmpty { railwayId.trim() }
        ODPT_RAILWAY_META[canon]?.first?.let { return it }
        return canon.substringAfterLast('.')
    }

    internal fun resolveLineColorHex(railwayId: String): String {
        val canon = extractCanonicalOdptRailwayId(railwayId).ifEmpty { railwayId.trim() }
        return ODPT_RAILWAY_META[canon]?.second ?: "#10B981"
    }

    internal fun resolveOperatorJa(operatorId: String): String {
        SUPPORTED_OPERATORS.firstOrNull { it.operatorId.equals(operatorId, ignoreCase = true) }?.let { return it.operatorJa }
        return operatorId.substringAfterLast(':')
    }

    internal fun trainTypeIdToJa(trainTypeId: String): String {
        val raw = trainTypeId.substringAfterLast('.').trim()
        if (raw.isEmpty()) return ""
        return when (raw) {
            "Local" -> "各駅停車"
            "Express" -> "急行"
            "SemiExpress" -> "区間急行"
            "Rapid" -> "快速"
            "RapidExpress" -> "快速急行"
            "LimitedExpress" -> "特急"
            "SemiSpecialExpress" -> "準特急"
            "CommuterExpress" -> "通勤急行"
            "CommuterRapid" -> "通勤快速"
            "CommuterLimitedExpress" -> "通勤特急"
            "CommuterSemiExpress" -> "通勤準急"
            "SectionExpress" -> "区間急行"
            "SectionSemiExpress" -> "区間準急"
            "AirportRapidLimitedExpress" -> "エアポート快特"
            "AccessExpress" -> "アクセス特急"
            "KeioLiner" -> "京王ライナー"
            "MtTakao" -> "Mt.TAKAO"
            "F-Liner", "FLiner" -> "Fライナー"
            "S-Train", "STrain" -> "S-TRAIN"
            "TH-Liner", "THLiner" -> "THライナー"
            "TJ-Liner", "TJLiner" -> "TJライナー"
            else -> raw
        }
    }

    internal fun canonicalTrainTypeGroup(typeText: String): String {
        val t = typeText.trim()
        if (t.isEmpty()) return ""
        return when {
            t.contains("京王ライナー") || t.contains("Mt.TAKAO", ignoreCase = true) ||
                t.contains("ライナー") || t.contains("ロマンスカー") || t.contains("ラビュー") ||
                t.contains("スペーシア") || t.contains("S-TRAIN", ignoreCase = true) -> "liner"
            t.contains("各駅") || t.contains("各停") || t == "普通" || t.equals("Local", ignoreCase = true) -> "local"
            t.contains("区間急行") || t.equals("SemiExpress", ignoreCase = true) -> "semi_express"
            t.contains("区間準急") -> "section_semi_express"
            t.contains("準急") -> "junkyu"
            t.contains("快速急行") || t.contains("快急") -> "rapid_express"
            t.contains("通勤急行") -> "commuter_express"
            t.contains("通勤快速") -> "commuter_rapid"
            t.contains("通勤特急") -> "commuter_ltd_exp"
            t.contains("快速") || t.equals("Rapid", ignoreCase = true) -> "rapid"
            t.contains("準特急") -> "ltd_exp" // 京王準特急は特急へ統合済み
            t.contains("急行") || t.equals("Express", ignoreCase = true) -> "express"
            t.contains("特急") || t.contains("快特") || t.equals("LimitedExpress", ignoreCase = true) -> "ltd_exp"
            else -> t.lowercase()
        }
    }

    internal fun areTrainTypesCompatible(odptTypeJa: String, odptTypeId: String, dbTrainType: String): Boolean {
        val g1 = canonicalTrainTypeGroup(odptTypeJa.ifBlank { trainTypeIdToJa(odptTypeId) })
        val g2 = canonicalTrainTypeGroup(dbTrainType)
        if (g1.isEmpty() || g2.isEmpty()) return true
        if (g1 == g2) return true
        // 小田急・西武・東武などでは SemiExpress が「準急」を指す場合がある
        if ((g1 == "semi_express" && g2 == "junkyu") || (g1 == "junkyu" && g2 == "semi_express")) return true
        return false
    }

    internal fun parseIsoEpochSeconds(iso: String): Long {
        val raw = iso.trim()
        if (raw.isEmpty()) return 0L
        return runCatching { java.time.OffsetDateTime.parse(raw).toEpochSecond() }
            .recoverCatching { java.time.Instant.parse(raw).epochSecond }
            .getOrDefault(0L)
    }

    internal fun isTimestampFresh(
        updatedEpochSec: Long,
        validUntilEpochSec: Long,
        now: LocalDateTime,
        maxAgeSec: Long = LIVE_FEED_MAX_AGE_SECONDS
    ): Boolean {
        if (updatedEpochSec <= 0L) return false
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()
        if (abs(nowEpoch - updatedEpochSec) <= maxAgeSec) return true
        if (validUntilEpochSec > 0L && nowEpoch in (updatedEpochSec - 120L)..(validUntilEpochSec + 300L)) {
            return true
        }
        return false
    }

    fun isLiveFeedActive(now: LocalDateTime = LocalDateTime.now()): Boolean =
        isTrainFeedFresh(now) || isInfoFeedFresh(now)

    fun hasFreshDelayFeed(now: LocalDateTime = LocalDateTime.now()): Boolean =
        isTrainFeedFresh(now) && totalDelayedTrainCount > 0

    internal fun isTrainFeedFresh(now: LocalDateTime): Boolean =
        totalTrainCount > 0 && isTimestampFresh(latestTrainFeedEpochSec, 0L, now)

    internal fun isInfoFeedFresh(now: LocalDateTime): Boolean =
        trainInfoByRailway.isNotEmpty() && isTimestampFresh(latestInfoFeedEpochSec, 0L, now)

    fun activeFeedEntityCount(now: LocalDateTime = LocalDateTime.now()): Int =
        if (isTrainFeedFresh(now)) totalTrainCount else if (isInfoFeedFresh(now)) trainInfoByRailway.size else 0

    fun delayedTrainCount(now: LocalDateTime = LocalDateTime.now()): Int =
        if (isTrainFeedFresh(now)) {
            totalDelayedTrainCount
        } else if (isInfoFeedFresh(now)) {
            trainInfoByRailway.values.count { it.statusKind == "delay" || it.statusKind == "suspend" }
        } else 0

    /**
     * 車内LCDの運行情報画面向けに、鮮度内の私鉄・地下鉄運行情報スナップショットを返す。
     */
    fun getServiceStatusSnapshot(now: LocalDateTime = LocalDateTime.now()): List<PrivateTrainInfoEntry> {
        if (!isInfoFeedFresh(now)) return emptyList()
        return trainInfoByRailway.values.toList()
    }

    fun invalidateCache() {
        synchronized(lock) {
            dbStationsByCanonicalId = null
            dbStationsByOpSuffix = null
            dbRoutesByCanonicalId = null
            dbTripHeaderCache = null
            tripStopsCache.clear()
        }
    }

    // ========================================================================
    // 2. Pure-Kotlin JSON パーサー（Android・JVM単体テスト両対応）
    // ========================================================================

    private class MiniJsonParser(private val s: String) {
        private var i = 0
        private val n = s.length

        fun parse(): Any? {
            skipWs()
            if (i >= n) return null
            return parseValue()
        }

        private fun skipWs() {
            while (i < n && s[i] <= ' ') i++
        }

        private fun parseValue(): Any? {
            skipWs()
            if (i >= n) return null
            return when (s[i]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            i++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (i < n && s[i] == '}') { i++; return map }
            while (i < n) {
                skipWs()
                if (i >= n || s[i] != '"') break
                val key = parseString()
                skipWs()
                if (i < n && s[i] == ':') i++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (i < n && s[i] == ',') {
                    i++
                } else {
                    if (i < n && s[i] == '}') i++
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            i++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (i < n && s[i] == ']') { i++; return list }
            while (i < n) {
                list.add(parseValue())
                skipWs()
                if (i < n && s[i] == ',') {
                    i++
                } else {
                    if (i < n && s[i] == ']') i++
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            i++ // '"'
            val sb = StringBuilder()
            while (i < n) {
                val c = s[i++]
                if (c == '"') return sb.toString()
                if (c == '\\' && i < n) {
                    when (val esc = s[i++]) {
                        '"', '\\', '/' -> sb.append(esc)
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (i + 4 <= n) {
                                val code = s.substring(i, i + 4).toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                i += 4
                            }
                        }
                        else -> sb.append(esc)
                    }
                } else {
                    sb.append(c)
                }
            }
            return sb.toString()
        }

        private fun parseNumber(): Number {
            val start = i
            while (i < n) {
                val c = s[i]
                if (c in '0'..'9' || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++ else break
            }
            val token = s.substring(start, i)
            return token.toLongOrNull() ?: token.toDoubleOrNull() ?: 0L
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun parseOdptTrainJson(jsonText: String): List<PrivateTrainEntry> {
        if (jsonText.isBlank()) return emptyList()
        val parsed = runCatching { MiniJsonParser(jsonText).parse() }.getOrNull() as? List<*> ?: return emptyList()
        val out = ArrayList<PrivateTrainEntry>(parsed.size)
        for (item in parsed) {
            val obj = item as? Map<String, Any?> ?: continue
            val railway = (obj["odpt:railway"] as? String)?.trim().orEmpty()
            if (railway.isEmpty()) continue
            val operator = (obj["odpt:operator"] as? String)?.trim().orEmpty()
                .ifEmpty { extractOperatorFromOdptId(railway) }
            val trainNo = (obj["odpt:trainNumber"] as? String)?.trim().orEmpty()
            val delaySec = ((obj["odpt:delay"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
            val fromSt = (obj["odpt:fromStation"] as? String)?.trim().orEmpty()
            val toSt = (obj["odpt:toStation"] as? String)?.trim().orEmpty()
            val destRaw = obj["odpt:destinationStation"]
            val destSt = when (destRaw) {
                is List<*> -> destRaw.firstOrNull { it is String && it.isNotBlank() } as? String ?: ""
                is String -> destRaw.trim()
                else -> ""
            }
            val trainTypeId = (obj["odpt:trainType"] as? String)?.trim().orEmpty()
            val directionId = (obj["odpt:railDirection"] as? String)?.trim().orEmpty()
            val cars = ((obj["odpt:carComposition"] as? Number)?.toInt() ?: 0).coerceAtLeast(0)
            val updatedSec = parseIsoEpochSeconds((obj["dc:date"] as? String).orEmpty())
            val validSec = parseIsoEpochSeconds((obj["dct:valid"] as? String).orEmpty())

            out.add(
                PrivateTrainEntry(
                    trainNumber = trainNo,
                    operatorId = operator,
                    railwayId = railway,
                    lineNameJa = resolveLineNameJa(railway),
                    delaySeconds = delaySec,
                    fromStationId = fromSt,
                    toStationId = toSt,
                    destinationStationId = destSt,
                    trainTypeId = trainTypeId,
                    trainTypeJa = trainTypeIdToJa(trainTypeId),
                    railDirectionId = directionId,
                    carComposition = cars,
                    updatedEpochSec = updatedSec,
                    validUntilEpochSec = validSec
                )
            )
        }
        return out
    }

    /**
     * ODPT `odpt:TrainInformation` のステータス文言から種別を判定する純粋関数。
     * 都営交通などの「現在、１５分以上の遅延はありません。」のような否定文を
     * 誤って "delay" 判定しないよう、正常・否定フレーズを最優先で判定する。
     */
    internal fun classifyOdptTrainInfoStatusKind(statusLabel: String, statusTextJa: String): String {
        val combined = "$statusLabel $statusTextJa"
            .replace(" ", "")
            .replace("　", "")
            .trim()
        if (combined.isEmpty()) return "normal"
        val normalNegations = listOf(
            "遅延はありません",
            "遅延はありませ",
            "遅れはありません",
            "遅れはありませ",
            "遅延は発生していません",
            "遅れは発生していません",
            "運転見合わせはありません",
            "おおむね平常",
            "平常運転",
            "平常どおり",
            "平常通り"
        )
        // 「平常運転」かつ明確な見合わせ・遅延発生の記述が無い場合は正常扱い
        val hasNegatedDelay = combined.contains("遅延はありません") ||
            combined.contains("遅延はありませ") ||
            combined.contains("遅れはありません") ||
            combined.contains("遅れはありませ") ||
            combined.contains("遅延は発生していません") ||
            combined.contains("遅れは発生していません") ||
            combined.contains("運転見合わせはありません")
        if (hasNegatedDelay) return "normal"

        // 「運転を見合わせていましたが、〇〇時ごろに再開いたしました」等の再開済み文面を最優先で判定し、
        // 過去の「運転見合わせ」語に引っ張られて見合わせ判定され続けるのを防ぐ
        ServiceStatusTextClassifier.classifyResumedStatus(statusLabel, statusTextJa)?.let { (resumedKind, _) ->
            return resumedKind
        }

        val hasFullSuspension = combined.contains("運転見合") ||
            combined.contains("見合わせて") ||
            combined.contains("見合わせ") ||
            combined.contains("終日運休") ||
            combined.contains("全列車運休") ||
            combined.contains("全線運休")

        return when {
            hasFullSuspension -> "suspend"
            combined.contains("遅れ") || combined.contains("遅延") || combined.contains("ダイヤ乱れ") || combined.contains("運休") -> "delay"
            normalNegations.any { combined.contains(it) } -> "normal"
            else -> "info"
        }
    }

    @Suppress("UNCHECKED_CAST")
    internal fun parseOdptTrainInformationJson(jsonText: String): List<PrivateTrainInfoEntry> {
        if (jsonText.isBlank()) return emptyList()
        val parsed = runCatching { MiniJsonParser(jsonText).parse() }.getOrNull() as? List<*> ?: return emptyList()
        val out = ArrayList<PrivateTrainInfoEntry>(parsed.size)
        for (item in parsed) {
            val obj = item as? Map<String, Any?> ?: continue
            val railway = (obj["odpt:railway"] as? String)?.trim().orEmpty()
            if (railway.isEmpty()) continue
            val operator = (obj["odpt:operator"] as? String)?.trim().orEmpty()
                .ifEmpty { extractOperatorFromOdptId(railway) }
            val textField = obj["odpt:trainInformationText"]
            val statusTextJa = when (textField) {
                is Map<*, *> -> (textField["ja"] as? String)?.trim().orEmpty()
                is String -> textField.trim()
                else -> ""
            }
            val statusField = obj["odpt:trainInformationStatus"]
            val statusLabel = when (statusField) {
                is Map<*, *> -> (statusField["ja"] as? String)?.trim().orEmpty()
                is String -> statusField.trim()
                else -> ""
            }
            val statusKind = classifyOdptTrainInfoStatusKind(statusLabel, statusTextJa)
            val updatedSec = parseIsoEpochSeconds((obj["dc:date"] as? String).orEmpty())
            val validSec = parseIsoEpochSeconds((obj["dct:valid"] as? String).orEmpty())

            out.add(
                PrivateTrainInfoEntry(
                    operatorId = operator,
                    railwayId = railway,
                    lineNameJa = resolveLineNameJa(railway),
                    statusTextJa = statusTextJa.ifBlank { statusLabel },
                    statusKind = statusKind,
                    updatedEpochSec = updatedSec,
                    validUntilEpochSec = validSec
                )
            )
        }
        return out
    }

    // ========================================================================
    // 3. キャッシュ読込 & ライブ ODPT API 取得
    // ========================================================================

    private fun cacheDir(context: Context): File = File(context.filesDir, "gtfs_rt_cache")

    fun ensureInitialized(context: Context) {
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            loadFeedsFromCache(context)
            initialized = true
        }
    }

    /**
     * テストやローカルJSONインポート用に、直接 `odpt:Train` / `odpt:TrainInformation` の JSON テキストを反映する。
     */
    internal fun ingestJsonFeedsForTestOrImport(
        trainJsonList: List<String>,
        infoJsonList: List<String>,
        now: LocalDateTime = LocalDateTime.now()
    ) {
        val allTrains = ArrayList<PrivateTrainEntry>(128)
        for (txt in trainJsonList) {
            allTrains.addAll(parseOdptTrainJson(txt))
        }
        val allInfos = ArrayList<PrivateTrainInfoEntry>(32)
        for (txt in infoJsonList) {
            allInfos.addAll(parseOdptTrainInformationJson(txt))
        }
        applyParsedFeeds(allTrains, allInfos, now)
    }

    private fun loadFeedsFromCache(context: Context) {
        val dir = cacheDir(context)
        if (!dir.exists()) return
        val allTrains = ArrayList<PrivateTrainEntry>(256)
        val allInfos = ArrayList<PrivateTrainInfoEntry>(96)
        for (op in SUPPORTED_OPERATORS) {
            val trainFile = File(dir, "odpt_private_${op.slug}_train.json")
            if (trainFile.exists() && trainFile.length() > 10) {
                runCatching {
                    allTrains.addAll(parseOdptTrainJson(trainFile.readText(Charsets.UTF_8)))
                }
            }
            val infoFile = File(dir, "odpt_private_${op.slug}_info.json")
            if (infoFile.exists() && infoFile.length() > 10) {
                runCatching {
                    allInfos.addAll(parseOdptTrainInformationJson(infoFile.readText(Charsets.UTF_8)))
                }
            }
        }
        // 一括取得した運行情報キャッシュ（JR東日本の混入を除外して私鉄・地下鉄・新交通のみ反映）
        for (batchName in listOf("odpt_private_batch_info_std.json", "odpt_private_batch_info_ch.json")) {
            val batchFile = File(dir, batchName)
            if (batchFile.exists() && batchFile.length() > 10) {
                runCatching {
                    parseOdptTrainInformationJson(batchFile.readText(Charsets.UTF_8))
                        .filterTo(allInfos) { it.operatorId in SUPPORTED_OPERATOR_IDS }
                }
            }
        }
        applyParsedFeeds(allTrains, allInfos, LocalDateTime.now())
    }

    private fun applyParsedFeeds(
        allTrains: List<PrivateTrainEntry>,
        allInfos: List<PrivateTrainInfoEntry>,
        now: LocalDateTime
    ) {
        val byRail = HashMap<String, MutableList<PrivateTrainEntry>>()
        val byOp = HashMap<String, MutableList<PrivateTrainEntry>>()
        var latestTrainTs = 0L
        var delayedCnt = 0

        for (t in allTrains) {
            if (t.updatedEpochSec > latestTrainTs) latestTrainTs = t.updatedEpochSec
            byRail.getOrPut(t.railwayId) { ArrayList(8) }.add(t)
            byOp.getOrPut(t.operatorId) { ArrayList(16) }.add(t)
            if (t.delaySeconds >= 60) delayedCnt++
        }

        val infoByRail = HashMap<String, PrivateTrainInfoEntry>()
        var latestInfoTs = 0L
        for (inf in allInfos) {
            if (inf.updatedEpochSec > latestInfoTs) latestInfoTs = inf.updatedEpochSec
            val prev = infoByRail[inf.railwayId]
            if (prev == null || inf.updatedEpochSec >= prev.updatedEpochSec) {
                infoByRail[inf.railwayId] = inf
            }
        }

        trainsByRailway = byRail
        trainsByOperator = byOp
        trainInfoByRailway = infoByRail
        latestTrainFeedEpochSec = latestTrainTs
        latestInfoFeedEpochSec = latestInfoTs
        totalTrainCount = allTrains.size
        totalDelayedTrainCount = delayedCnt

        val trainFresh = isTimestampFresh(latestTrainTs, 0L, now)
        val infoFresh = isTimestampFresh(latestInfoTs, 0L, now)
        val activeOps = byOp.keys.map { resolveOperatorJa(it) }.distinct()
        val timeStampLabel = "%02d:%02d".format(now.hour, now.minute)

        lastFetchStatus = when {
            trainFresh && allTrains.isNotEmpty() ->
                "🟢 私鉄・地下鉄ライブ取得済（${activeOps.joinToString("・")} 計${allTrains.size}列車 / 遅延${delayedCnt} / $timeStampLabel）"
            infoFresh && infoByRail.isNotEmpty() ->
                "🟢 私鉄・地下鉄 運行情報取得済（${infoByRail.size}路線 / $timeStampLabel）"
            else ->
                "私鉄・地下鉄 ライブ未取得（ODPT APIキー設定で自動受信）"
        }

        val abnormalInfos = if (infoFresh) {
            infoByRail.values.filter { it.statusKind == "delay" || it.statusKind == "suspend" }
        } else emptyList()
        lastMatchSummary = when {
            abnormalInfos.isNotEmpty() ->
                "運行情報: " + abnormalInfos.take(3).joinToString(" / ") { "${it.lineNameJa}(${if (it.statusKind == "suspend") "見合わせ" else "遅延"})" }
            trainFresh && delayedCnt > 0 ->
                "遅延検出: ${delayedCnt}列車"
            trainFresh || infoFresh ->
                "取得済み私鉄路線 おおむね平常運転"
            else ->
                ""
        }
    }

    /**
     * オンライン時に ODPT API から私鉄・地下鉄・新交通13社の運行情報 (`odpt:TrainInformation`) および
     * 列車位置 (`odpt:Train`) を取得する。
     *
     * 128kbps 低速回線最適化:
     * 1. `odpt:TrainInformation` は事業者フィルタなしの一括エンドポイント（最大2回・gzip数KB）で全13社を一気に取得
     * 2. 通信量の大きい `odpt:Train` は `includeTrainPositions=true` のときのみ、帯域に応じた並列数（128kbps時は2並列・
     *    周辺事業者優先＋ローテーション）で取得し、成功エンドポイントをキャッシュして無駄な401/404往復を排除
     */
    fun fetchLiveOdptFeeds(
        context: Context,
        challengeApiKey: String? = null,
        standardApiKey: String? = null,
        forceRefresh: Boolean = false,
        includeTrainPositions: Boolean = true,
        priorityOperatorSlugs: Set<String> = emptySet()
    ): Boolean {
        ensureInitialized(context)
        val chKey = challengeApiKey?.trim().orEmpty()
        val stdKey = standardApiKey?.trim().orEmpty()
        if (chKey.isEmpty() && stdKey.isEmpty()) return false

        val nowMs = System.currentTimeMillis()
        if (forceRefresh) {
            failedEndpointBackoffUntilMs.clear()
        } else if (nowMs - lastLiveFetchMs < LIVE_FETCH_MIN_INTERVAL_MS) {
            return false
        }
        lastLiveFetchMs = nowMs

        val dir = cacheDir(context).apply { mkdirs() }
        val anySuccess = AtomicBoolean(false)
        val anyDiskFileUpdated = AtomicBoolean(false)
        val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(context)
        val maxWorkers = LowBandwidthHttpHelper.computeMaxConcurrentFetches(lowBw)

        fun buildTargetsFor(op: OperatorConfig, prefKey: String): List<Pair<String, String>> {
            val pairs = LinkedHashSet<Pair<String, String>>()
            preferredEndpointCache[prefKey]?.let { cached ->
                if (cached.second == chKey || cached.second == stdKey) {
                    pairs.add(cached)
                }
            }
            if (op.preferChallengeApi) {
                if (chKey.isNotEmpty()) {
                    pairs.add("https://api-challenge.odpt.org/api/v4" to chKey)
                    pairs.add("https://api.odpt.org/api/v4" to chKey)
                }
                if (stdKey.isNotEmpty()) {
                    pairs.add("https://api.odpt.org/api/v4" to stdKey)
                    pairs.add("https://api-challenge.odpt.org/api/v4" to stdKey)
                }
            } else {
                if (stdKey.isNotEmpty()) {
                    pairs.add("https://api.odpt.org/api/v4" to stdKey)
                    pairs.add("https://api-challenge.odpt.org/api/v4" to stdKey)
                }
                if (chKey.isNotEmpty()) {
                    pairs.add("https://api-challenge.odpt.org/api/v4" to chKey)
                    pairs.add("https://api.odpt.org/api/v4" to chKey)
                }
            }
            return pairs.toList()
        }

        fun downloadEndpoint(
            op: OperatorConfig,
            endpointPath: String,
            targetFileName: String,
            prefKind: String
        ): Boolean {
            val prefKey = "${op.slug}|$prefKind"
            val targets = buildTargetsFor(op, prefKey)
            for ((idx, pair) in targets.withIndex()) {
                val (base, token) = pair
                val backoffKey = "${op.slug}|$base|${token.takeLast(6)}|$targetFileName"
                if (!forceRefresh) {
                    val until = failedEndpointBackoffUntilMs[backoffKey] ?: 0L
                    if (nowMs < until) continue
                }
                val fullUrl = "$base$endpointPath&acl:consumerKey=$token"
                val cKey = if (forceRefresh) null else "odpt_priv_${op.slug}_${idx}_${token.takeLast(6)}_$targetFileName"
                when (val res = LowBandwidthHttpHelper.fetchBytes(context, fullUrl, cacheKey = cKey)) {
                    is LowBandwidthHttpHelper.FetchResult.Success -> {
                        if (res.bytes.size >= 4 && res.bytes[0] == '['.code.toByte()) {
                            val trimmed = String(res.bytes, Charsets.UTF_8).trim()
                            if (trimmed.length > 5) {
                                failedEndpointBackoffUntilMs.remove(backoffKey)
                                preferredEndpointCache[prefKey] = pair
                                File(dir, targetFileName).writeBytes(res.bytes)
                                anyDiskFileUpdated.set(true)
                                return true
                            } else {
                                failedEndpointBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                            }
                        }
                    }
                    is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                        preferredEndpointCache[prefKey] = pair
                        return true
                    }
                    is LowBandwidthHttpHelper.FetchResult.Failure -> {
                        if (res.statusCode == 401 || res.statusCode == 403 || res.statusCode == 404) {
                            failedEndpointBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                        }
                    }
                }
            }
            return false
        }

        // 1. 全事業者の運行情報 (odpt:TrainInformation) を最大2回の超軽量一括リクエストで取得
        val batchInfoTasks = ArrayList<Triple<String, String, String>>(2)
        if (stdKey.isNotEmpty()) {
            batchInfoTasks.add(Triple("https://api.odpt.org/api/v4", stdKey, "odpt_private_batch_info_std.json"))
        }
        if (chKey.isNotEmpty()) {
            batchInfoTasks.add(Triple("https://api-challenge.odpt.org/api/v4", chKey, "odpt_private_batch_info_ch.json"))
        } else if (stdKey.isNotEmpty()) {
            batchInfoTasks.add(Triple("https://api-challenge.odpt.org/api/v4", stdKey, "odpt_private_batch_info_ch.json"))
        }

        val batchInfoSucceeded = AtomicBoolean(false)
        val pool = Executors.newFixedThreadPool(maxWorkers)
        try {
            val batchFutures = batchInfoTasks.map { (base, token, fileName) ->
                pool.submit(Callable {
                    val backoffKey = "batch_info|$base|${token.takeLast(6)}"
                    if (!forceRefresh) {
                        val until = failedEndpointBackoffUntilMs[backoffKey] ?: 0L
                        if (nowMs < until) return@Callable false
                    }
                    val fullUrl = "$base/odpt:TrainInformation?acl:consumerKey=$token"
                    val cKey = if (forceRefresh) null else "odpt_priv_batch_info_${base.hashCode()}_${token.takeLast(6)}"
                    when (val res = LowBandwidthHttpHelper.fetchBytes(context, fullUrl, cacheKey = cKey)) {
                        is LowBandwidthHttpHelper.FetchResult.Success -> {
                            if (res.bytes.size >= 4 && res.bytes[0] == '['.code.toByte()) {
                                val trimmed = String(res.bytes, Charsets.UTF_8).trim()
                                if (trimmed.length > 5) {
                                    failedEndpointBackoffUntilMs.remove(backoffKey)
                                    File(dir, fileName).writeBytes(res.bytes)
                                    anyDiskFileUpdated.set(true)
                                    anySuccess.set(true)
                                    batchInfoSucceeded.set(true)
                                    return@Callable true
                                }
                            }
                            false
                        }
                        is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                            anySuccess.set(true)
                            batchInfoSucceeded.set(true)
                            true
                        }
                        is LowBandwidthHttpHelper.FetchResult.Failure -> {
                            if (res.statusCode == 401 || res.statusCode == 403 || res.statusCode == 404) {
                                failedEndpointBackoffUntilMs[backoffKey] = nowMs + ENDPOINT_FAILURE_BACKOFF_MS
                            }
                            false
                        }
                    }
                })
            }

            // 2. 列車位置 (odpt:Train) は必要時のみ帯域制御付き並列で取得
            val trainFutures = if (includeTrainPositions) {
                val selectedSlugs = LowBandwidthHttpHelper.selectOperatorsForBandwidth(
                    allSlugs = SUPPORTED_OPERATORS.map { it.slug },
                    prioritySlugs = priorityOperatorSlugs,
                    isLowBandwidth = lowBw,
                    lowBwLimit = 5,
                    rotationCursor = lowBwRotationCounter.getAndIncrement()
                )
                val opBySlug = SUPPORTED_OPERATORS.associateBy { it.slug }
                selectedSlugs.mapNotNull { opBySlug[it] }.map { op ->
                    pool.submit(Callable {
                        val ok = downloadEndpoint(
                            op = op,
                            endpointPath = "/odpt:Train?odpt:operator=${op.operatorId}",
                            targetFileName = "odpt_private_${op.slug}_train.json",
                            prefKind = "train"
                        )
                        if (ok) anySuccess.set(true)
                        ok
                    })
                }
            } else {
                emptyList()
            }

            batchFutures.forEach { runCatching { it.get() } }
            trainFutures.forEach { runCatching { it.get() } }

            // 3. 万が一バッチ取得が全滅した場合のみ、個別事業者 TrainInformation にフォールバック
            if (!batchInfoSucceeded.get()) {
                val fallbackSlugs = LowBandwidthHttpHelper.selectOperatorsForBandwidth(
                    allSlugs = SUPPORTED_OPERATORS.map { it.slug },
                    prioritySlugs = priorityOperatorSlugs,
                    isLowBandwidth = lowBw,
                    lowBwLimit = 6,
                    rotationCursor = 0
                )
                val opBySlug = SUPPORTED_OPERATORS.associateBy { it.slug }
                val fbFutures = fallbackSlugs.mapNotNull { opBySlug[it] }.map { op ->
                    pool.submit(Callable {
                        val ok = downloadEndpoint(
                            op = op,
                            endpointPath = "/odpt:TrainInformation?odpt:operator=${op.operatorId}",
                            targetFileName = "odpt_private_${op.slug}_info.json",
                            prefKind = "info"
                        )
                        if (ok) anySuccess.set(true)
                        ok
                    })
                }
                fbFutures.forEach { runCatching { it.get() } }
            }
        } finally {
            pool.shutdownNow()
        }

        // 新規データ書き込み時のみJSON再パースを実施（304未更新時のCPU消費をゼロ化）
        if (anyDiskFileUpdated.get() || forceRefresh) {
            synchronized(lock) {
                loadFeedsFromCache(context)
            }
        }
        return anySuccess.get()
    }

    // ========================================================================
    // 4. timetable.db 駅・路線・停車駅キャッシュ
    // ========================================================================

    private fun ensureDbMetaLoaded(db: SQLiteDatabase) {
        if (dbStationsByCanonicalId != null && dbRoutesByCanonicalId != null) return
        synchronized(lock) {
            if (dbStationsByCanonicalId != null && dbRoutesByCanonicalId != null) return
            val stByCanon = HashMap<String, StationGeoMeta>(4096)
            val stByOpSuffix = HashMap<String, StationGeoMeta>(2048)
            val rtByCanon = HashMap<String, RouteDbMeta>(256)
            try {
                db.rawQuery(
                    "SELECT station_id, name, lat, lon FROM stations WHERE station_id LIKE '%odpt.Station:%'",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val sid = c.getString(0)?.trim().orEmpty()
                        val name = c.getString(1)?.trim().orEmpty()
                        val lat = c.getDouble(2)
                        val lon = c.getDouble(3)
                        val canon = extractCanonicalOdptStationId(sid)
                        if (canon.isNotEmpty() && name.isNotEmpty()) {
                            val meta = StationGeoMeta(sid, canon, name, lat, lon)
                            stByCanon[canon] = meta
                            val opAndSt = canon.removePrefix("odpt.Station:")
                            val opSlug = opAndSt.substringBefore('.')
                            val stSlug = opAndSt.substringAfterLast('.')
                            if (opSlug.isNotEmpty() && stSlug.isNotEmpty()) {
                                stByOpSuffix.putIfAbsent("$opSlug.$stSlug", meta)
                            }
                        }
                    }
                }
                db.rawQuery(
                    "SELECT route_id, name, operator, color FROM routes WHERE route_id LIKE '%odpt.Railway:%'",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val rid = c.getString(0)?.trim().orEmpty()
                        val name = c.getString(1)?.trim().orEmpty()
                        val op = c.getString(2)?.trim().orEmpty()
                        val colorInt = c.getInt(3)
                        val canon = extractCanonicalOdptRailwayId(rid)
                        if (canon.isNotEmpty() && !rtByCanon.containsKey(canon)) {
                            val hex = "#%06X".format(colorInt and 0xFFFFFF)
                            rtByCanon[canon] = RouteDbMeta(canon, name, op, hex)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load ODPT private rail DB metadata", e)
            }
            dbStationsByCanonicalId = stByCanon
            dbStationsByOpSuffix = stByOpSuffix
            dbRoutesByCanonicalId = rtByCanon
        }
    }

    private fun ensureTripHeaderCache(db: SQLiteDatabase): Map<Long, TripDbHeader> {
        dbTripHeaderCache?.let { return it }
        synchronized(lock) {
            dbTripHeaderCache?.let { return it }
            val map = HashMap<Long, TripDbHeader>(32768)
            try {
                db.rawQuery(
                    """
                    SELECT t.trip_no, t.trip_id, t.route_id, r.name, r.operator, t.train_type, t.headsign, t.service_id
                    FROM trips t
                    JOIN routes r ON r.route_id = t.route_id
                    WHERE t.route_id LIKE '%odpt.Railway:%'
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val tNo = c.getLong(0)
                        val tId = c.getString(1) ?: ""
                        val rId = c.getString(2) ?: ""
                        val lName = c.getString(3) ?: ""
                        val op = c.getString(4) ?: ""
                        val tType = c.getString(5) ?: ""
                        val hs = c.getString(6) ?: ""
                        val sId = c.getString(7) ?: ""
                        val canon = extractCanonicalOdptRailwayId(rId)
                        if (canon.isNotEmpty()) {
                            map[tNo] = TripDbHeader(tNo, tId, rId, canon, lName, op, tType, hs, sId)
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load ODPT private trip headers", e)
            }
            dbTripHeaderCache = map
            return map
        }
    }

    private fun getTripStops(db: SQLiteDatabase, tripNo: Long): List<TripStopMeta> {
        tripStopsCache[tripNo]?.let { return it }
        val rows = ArrayList<TripStopMeta>(24)
        try {
            db.rawQuery(
                """
                SELECT st.seq, st.station_id, s.name, st.arr_sec, st.dep_sec
                FROM stop_times st
                JOIN stations s ON s.station_id = st.station_id
                WHERE st.trip = ?
                ORDER BY st.seq ASC
                """.trimIndent(),
                arrayOf(tripNo.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val sid = c.getString(1) ?: ""
                    rows.add(
                        TripStopMeta(
                            seq = c.getInt(0),
                            stationId = sid,
                            canonicalStationId = extractCanonicalOdptStationId(sid),
                            name = c.getString(2) ?: "",
                            arrSec = c.getInt(3),
                            depSec = c.getInt(4)
                        )
                    )
                }
            }
        } catch (_: Exception) {
        }
        if (tripStopsCache.size > 4000) tripStopsCache.clear()
        if (rows.isNotEmpty()) tripStopsCache[tripNo] = rows
        return rows
    }

    private fun resolveStationMeta(db: SQLiteDatabase?, odptStationId: String): StationGeoMeta? {
        if (odptStationId.isBlank()) return null
        val canon = extractCanonicalOdptStationId(odptStationId).ifEmpty { odptStationId.trim() }
        if (db != null && db.isOpen) ensureDbMetaLoaded(db)
        dbStationsByCanonicalId?.get(canon)?.let { return it }
        val body = canon.removePrefix("odpt.Station:")
        val opSlug = body.substringBefore('.')
        val stSlug = body.substringAfterLast('.')
        if (opSlug.isNotEmpty() && stSlug.isNotEmpty()) {
            dbStationsByOpSuffix?.get("$opSlug.$stSlug")?.let { return it }
        }
        return null
    }

    private fun resolveStationNameJa(db: SQLiteDatabase?, odptStationId: String): String {
        if (odptStationId.isBlank()) return ""
        resolveStationMeta(db, odptStationId)?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return JrEastRealtimeManager.resolveJapaneseStationName(db, odptStationId)
    }

    // ========================================================================
    // 5. 4要素複合照合（非公式バンドル高尾線等でも1対1特定）
    // ========================================================================

    internal fun cleanStationOrHeadsignName(raw: String): String = raw
        .removeSuffix("行き")
        .removeSuffix("ゆき")
        .removeSuffix("行")
        .removeSuffix("駅")
        .replace("ヶ", "ケ")
        .trim()

    /**
     * 純粋関数版の4要素照合（JVM単体テストでも直接検証可能）。
     * 戻り値: (matchedTrain, matchedStopSeq) または null
     */
    internal fun matchTrainToTripStops(
        canonicalRailwayId: String,
        tripId: String,
        dbTrainType: String,
        dbHeadsign: String,
        stops: List<TripStopMeta>,
        boardSeq: Int,
        boardScheduledTime: LocalDateTime,
        now: LocalDateTime,
        candidates: List<PrivateTrainEntry>,
        stationNameResolver: (String) -> String
    ): Pair<PrivateTrainEntry, Int>? {
        if (stops.size < 2 || candidates.isEmpty()) return null
        val boardStop = stops.firstOrNull { it.seq == boardSeq } ?: return null
        val midnight = boardScheduledTime.minusSeconds(boardStop.depSec.toLong())
        val targetHead = cleanStationOrHeadsignName(dbHeadsign.ifBlank { stops.last().name })
        val lastStopName = cleanStationOrHeadsignName(stops.last().name)

        var bestMatch: Pair<PrivateTrainEntry, Int>? = null
        var bestScore = Long.MAX_VALUE

        for (cand in candidates) {
            if (!isTimestampFresh(cand.updatedEpochSec, cand.validUntilEpochSec, now)) continue
            if (cand.fromStationId.isBlank()) continue

            val candFromCanon = extractCanonicalOdptStationId(cand.fromStationId).ifEmpty { cand.fromStationId }
            val candFromName = cleanStationOrHeadsignName(stationNameResolver(candFromCanon))
            val fromIdx = stops.indexOfFirst { sp ->
                (sp.canonicalStationId.isNotEmpty() && sp.canonicalStationId == candFromCanon) ||
                    (candFromName.isNotEmpty() && cleanStationOrHeadsignName(sp.name) == candFromName)
            }
            if (fromIdx < 0) continue

            // toStation がある場合（駅間走行中）は、この便の進行方向と一致していることを厳密検証
            var expectedStopSec = stops[fromIdx].depSec
            if (cand.toStationId.isNotBlank()) {
                val candToCanon = extractCanonicalOdptStationId(cand.toStationId).ifEmpty { cand.toStationId }
                val candToName = cleanStationOrHeadsignName(stationNameResolver(candToCanon))
                val toIdx = stops.indexOfFirst { sp ->
                    (sp.canonicalStationId.isNotEmpty() && sp.canonicalStationId == candToCanon) ||
                        (candToName.isNotEmpty() && cleanStationOrHeadsignName(sp.name) == candToName)
                }
                if (toIdx <= fromIdx) continue // 逆方向または別ルートのため除外
                expectedStopSec = (stops[fromIdx].depSec + stops[toIdx].arrSec) / 2
            }

            // 行先チェック（両方分かっている場合に矛盾があれば除外）
            if (cand.destinationStationId.isNotBlank()) {
                val candDestName = cleanStationOrHeadsignName(stationNameResolver(cand.destinationStationId))
                if (candDestName.isNotEmpty() && targetHead.isNotEmpty()) {
                    val destMatches = candDestName == targetHead ||
                        candDestName == lastStopName ||
                        targetHead.contains(candDestName) ||
                        candDestName.contains(targetHead)
                    if (!destMatches) continue
                }
            }

            // 種別チェック（各停 vs 急行・特急の誤照合を防止）
            if (!areTrainTypesCompatible(cand.trainTypeJa, cand.trainTypeId, dbTrainType)) continue

            // 遅延補正後の現在時刻と、この便の現在在線駅予定時刻の差を検証（±4分以内）
            val effectiveNow = now.minusSeconds(cand.delaySeconds.toLong())
            val expectedTimeAtFrom = midnight.plusSeconds(expectedStopSec.toLong())
            val deltaSec = abs(Duration.between(effectiveNow, expectedTimeAtFrom).seconds)
            if (deltaSec > 240L) continue

            // 同一路線ID一致 & 公式列番一致には優先スコアを与える
            val sameRailPenalty = if (cand.railwayId == canonicalRailwayId) 0L else 45L
            val trainNoBonus = if (cand.trainNumber.isNotBlank() && tripId.endsWith(cand.trainNumber)) -30L else 0L
            val score = deltaSec + sameRailPenalty + trainNoBonus
            if (score < bestScore) {
                bestScore = score
                bestMatch = Pair(cand, stops[fromIdx].seq)
            }
        }
        return bestMatch
    }

    private fun candidateTrainsForRailway(canonicalRailwayId: String): List<PrivateTrainEntry> {
        val direct = trainsByRailway[canonicalRailwayId].orEmpty()
        val opId = extractOperatorFromOdptId(canonicalRailwayId)
        if (opId.isEmpty()) return direct
        val sameOp = trainsByOperator[opId].orEmpty()
        if (sameOp.size == direct.size) return direct
        // 同一事業者の直通線（例: 京王線走行中で高尾山口行き → 高尾線直通）も候補に含め、停車駅一致で厳密検証する
        return sameOp
    }

    // ========================================================================
    // 6. 発車標・停車駅詳細・経路検索向けAPI
    // ========================================================================

    fun resolveDepartureRealtime(
        db: SQLiteDatabase,
        tripNo: Long,
        seq: Int,
        routeId: String,
        operator: String,
        lineName: String,
        headsign: String,
        trainType: String,
        scheduledTime: LocalDateTime,
        now: LocalDateTime,
        tripIdHint: String = ""
    ): NishiTokyoBusRealtimeManager.DepartureRealtimeStatus? {
        if (!isPrivateOdptRoute(routeId, operator)) return null

        val diffMin = Duration.between(now, scheduledTime).toMinutes()
        if (diffMin !in -120L..120L) return null

        val trainFresh = isTrainFeedFresh(now)
        val infoFresh = isInfoFeedFresh(now)
        if (!trainFresh && !infoFresh) return null

        val canonicalRailway = extractCanonicalOdptRailwayId(routeId)
        if (canonicalRailway.isEmpty()) return null

        val lineInfo = if (infoFresh) trainInfoByRailway[canonicalRailway] else null
        val lineInfoAlert = if (lineInfo != null && (lineInfo.statusKind == "delay" || lineInfo.statusKind == "suspend")) {
            lineInfo.statusTextJa.takeIf { it.isNotBlank() }
        } else null

        // 1. 個別在線列車（odpt:Train）との4要素厳密照合
        if (trainFresh) {
            val candidates = candidateTrainsForRailway(canonicalRailway)
            if (candidates.isNotEmpty()) {
                ensureDbMetaLoaded(db)
                val stops = getTripStops(db, tripNo)
                val header = if (tripIdHint.isNotBlank()) null else ensureTripHeaderCache(db)[tripNo]
                val effectiveType = trainType.ifBlank { header?.trainType.orEmpty() }
                val effectiveHead = headsign.ifBlank { header?.headsign.orEmpty() }
                val effectiveTripId = tripIdHint.ifBlank { header?.tripId.orEmpty() }
                val matched = matchTrainToTripStops(
                    canonicalRailwayId = canonicalRailway,
                    tripId = effectiveTripId,
                    dbTrainType = effectiveType,
                    dbHeadsign = effectiveHead,
                    stops = stops,
                    boardSeq = seq,
                    boardScheduledTime = scheduledTime,
                    now = now,
                    candidates = candidates,
                    stationNameResolver = { sid -> resolveStationNameJa(db, sid) }
                )
                if (matched != null) {
                    val (train, curStopSeq) = matched
                    val rawDelaySec = train.delaySeconds.coerceAtLeast(0)
                    val (delayMin, delaySec) = normalizeRealtimeDelay(rawDelaySec)
                    val expectedTime = scheduledTime.plusSeconds(delaySec.toLong())
                    val fromSt = resolveStationNameJa(db, train.fromStationId)
                    val toSt = resolveStationNameJa(db, train.toStationId)

                    val badgeText = when {
                        delayMin >= 1 -> "約${delayMin}分遅れ"
                        else -> "定刻"
                    }
                    val vehicleStatus = buildString {
                        if (train.trainNumber.isNotBlank()) {
                            append("🚃 列車 ${train.trainNumber}")
                        } else {
                            append("🚃 ${lineName.ifBlank { train.lineNameJa }}")
                        }
                        if (train.carComposition > 0) {
                            append("（${train.carComposition}両）")
                        }
                        when {
                            fromSt.isNotBlank() && toSt.isNotBlank() -> append("：${fromSt}〜${toSt}間を走行中")
                            fromSt.isNotBlank() -> append("：${fromSt}駅 停車中")
                            else -> append("：リアルタイム運行中")
                        }
                        if (delayMin >= 1) append("（+${delayMin}分）")
                    }
                    val alertText = lineInfoAlert ?: if (delayMin >= 3) {
                        "${lineName.ifBlank { train.lineNameJa }}は一部列車に遅れが出ています（約${delayMin}分遅れ）"
                    } else null

                    return NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
                        isRealtime = true,
                        delaySeconds = delaySec,
                        delayMinutes = delayMin,
                        scheduledTime = scheduledTime,
                        expectedTime = expectedTime,
                        statusBadgeText = badgeText,
                        vehicleStatusText = vehicleStatus,
                        alertText = alertText,
                        vehicleLabel = train.trainNumber,
                        currentStopSeq = curStopSeq,
                        currentStopName = fromSt
                    )
                }
            }
        }

        // 2. 個別列車未照合時は、該当路線（完全一致）に公式の遅延・見合わせ情報がある場合のみ表示
        if (lineInfoAlert != null && diffMin in -5L..90L) {
            val badge = if (lineInfo?.statusKind == "suspend") "運転見合" else "遅れあり"
            return NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
                isRealtime = true,
                delaySeconds = 0,
                delayMinutes = 0,
                scheduledTime = scheduledTime,
                expectedTime = scheduledTime,
                statusBadgeText = badge,
                vehicleStatusText = "",
                alertText = lineInfoAlert
            )
        }

        return null
    }

    /**
     * 停車駅詳細シート用: (delaySeconds, currentStopSeq, vehicleStatusLabel)
     */
    fun resolveTripDetailRealtime(
        db: SQLiteDatabase,
        tripNo: Long,
        now: LocalDateTime,
        boardSeq: Int = 0,
        boardScheduledTime: LocalDateTime? = null
    ): Triple<Int, Int, String>? {
        if (!isTrainFeedFresh(now)) return null
        val header = ensureTripHeaderCache(db)[tripNo] ?: return null
        if (boardScheduledTime != null) {
            val diffMin = Duration.between(now, boardScheduledTime).toMinutes()
            if (diffMin !in -120L..120L) return null
        }
        val candidates = candidateTrainsForRailway(header.canonicalRailwayId)
        if (candidates.isEmpty()) return null
        val stops = getTripStops(db, tripNo)
        if (stops.size < 2) return null

        val refSeq = if (boardSeq > 0) boardSeq else stops.first().seq
        val refTime = boardScheduledTime ?: run {
            val refStop = stops.firstOrNull { it.seq == refSeq } ?: return null
            now.toLocalDate().atStartOfDay().plusSeconds(refStop.depSec.toLong())
        }
        ensureDbMetaLoaded(db)
        val matched = matchTrainToTripStops(
            canonicalRailwayId = header.canonicalRailwayId,
            tripId = header.tripId,
            dbTrainType = header.trainType,
            dbHeadsign = header.headsign,
            stops = stops,
            boardSeq = refSeq,
            boardScheduledTime = refTime,
            now = now,
            candidates = candidates,
            stationNameResolver = { sid -> resolveStationNameJa(db, sid) }
        ) ?: return null

        val (train, curStopSeq) = matched
        val delaySec = train.delaySeconds.coerceAtLeast(0)
        val fromSt = resolveStationNameJa(db, train.fromStationId)
        val toSt = resolveStationNameJa(db, train.toStationId)
        val label = when {
            delaySec >= 60 && fromSt.isNotBlank() && toSt.isNotBlank() ->
                "🚃 ${fromSt}〜${toSt}間（約${(delaySec / 60.0).roundToInt()}分遅れ）"
            delaySec >= 60 ->
                "🚃 約${(delaySec / 60.0).roundToInt()}分遅れで走行中"
            fromSt.isNotBlank() && toSt.isNotBlank() ->
                "🚃 ${fromSt}〜${toSt}間を走行中（定刻）"
            fromSt.isNotBlank() ->
                "🚃 ${fromSt}駅 停車中（定刻）"
            else ->
                "🚃 運行中（定刻）"
        }
        return Triple(delaySec, curStopSeq, label)
    }

    fun getTripDelaySeconds(
        db: SQLiteDatabase,
        tripNo: Long,
        now: LocalDateTime,
        boardSeq: Int = 0,
        boardScheduledTime: LocalDateTime? = null
    ): Int {
        return resolveTripDetailRealtime(db, tripNo, now, boardSeq, boardScheduledTime)?.first ?: 0
    }

    // ========================================================================
    // 7. 趣味モード地図のリアルタイム列車リスト（高尾線含む私鉄全線）
    // ========================================================================

    fun getAvailableLineNames(now: LocalDateTime = LocalDateTime.now()): List<String> {
        if (!isTrainFeedFresh(now)) return emptyList()
        return trainsByRailway.entries
            .sortedByDescending { it.value.size }
            .map { resolveLineNameJa(it.key) }
            .distinct()
    }

    private fun resolveTrackPolyline(
        railRouter: RailRouter?,
        fromLat: Double,
        fromLon: Double,
        toLat: Double,
        toLon: Double,
        lineName: String,
        operatorJa: String
    ): List<Pair<Double, Double>> {
        val straight = listOf(Pair(fromLat, fromLon), Pair(toLat, toLon))
        if (railRouter == null) return straight
        val key = "%.5f,%.5f->%.5f,%.5f|%s".format(fromLat, fromLon, toLat, toLon, lineName)
        segmentTrackCache[key]?.let { return it }
        val routed = runCatching {
            railRouter.route(
                originLat = fromLat,
                originLon = fromLon,
                destLat = toLat,
                destLon = toLon,
                lineHint = lineName,
                operatorHint = operatorJa
            ) ?: railRouter.route(
                originLat = fromLat,
                originLon = fromLon,
                destLat = toLat,
                destLon = toLon,
                lineHint = "",
                operatorHint = ""
            )
        }.getOrNull()
        val result = if (routed != null && routed.size >= 2) routed else straight
        if (segmentTrackCache.size > 4000) segmentTrackCache.clear()
        segmentTrackCache[key] = result
        return result
    }

    /**
     * 趣味モード地図表示用: 現在稼働中の私鉄・地下鉄全列車を RealtimeJrTrain 互換形式で返す。
     */
    fun getActiveTrains(
        db: SQLiteDatabase?,
        lineFilter: String = "",
        now: LocalDateTime = LocalDateTime.now(),
        railRouter: RailRouter? = null
    ): List<JrEastRealtimeManager.RealtimeJrTrain> {
        if (!isTrainFeedFresh(now)) return emptyList()
        if (db != null && db.isOpen) ensureDbMetaLoaded(db)

        val out = ArrayList<JrEastRealtimeManager.RealtimeJrTrain>(totalTrainCount)
        for ((railwayId, list) in trainsByRailway) {
            val dbRoute = dbRoutesByCanonicalId?.get(railwayId)
            val lineNameJa = dbRoute?.name?.ifBlank { null } ?: resolveLineNameJa(railwayId)
            if (lineFilter.isNotBlank() && lineNameJa != lineFilter) continue

            val colorHex = dbRoute?.colorHex?.ifBlank { null } ?: resolveLineColorHex(railwayId)
            val operatorJa = dbRoute?.operator?.ifBlank { null } ?: resolveOperatorJa(extractOperatorFromOdptId(railwayId))

            for (entry in list) {
                if (!isTimestampFresh(entry.updatedEpochSec, entry.validUntilEpochSec, now)) continue
                val fromGeo = resolveStationMeta(db, entry.fromStationId)
                val toGeo = resolveStationMeta(db, entry.toStationId)
                val latLon = when {
                    fromGeo != null && toGeo != null -> {
                        val track = resolveTrackPolyline(
                            railRouter, fromGeo.lat, fromGeo.lon, toGeo.lat, toGeo.lon, lineNameJa, operatorJa
                        )
                        JrEastRealtimeManager.interpolatePointAlongPolyline(track, 0.5)
                    }
                    fromGeo != null -> Pair(fromGeo.lat, fromGeo.lon)
                    toGeo != null -> Pair(toGeo.lat, toGeo.lon)
                    else -> continue
                }
                if (latLon.first < 20.0 || latLon.second < 120.0) continue

                val fromName = fromGeo?.name?.ifBlank { null } ?: resolveStationNameJa(db, entry.fromStationId)
                val toName = toGeo?.name?.ifBlank { null } ?: resolveStationNameJa(db, entry.toStationId)
                val destName = resolveStationNameJa(db, entry.destinationStationId)
                val isBetween = fromName.isNotBlank() && toName.isNotBlank()
                val sectionText = when {
                    isBetween -> "${fromName}〜${toName}間を走行中"
                    fromName.isNotBlank() -> "${fromName}駅 停車中"
                    else -> "リアルタイム運行中"
                }
                val delayMin = (entry.delaySeconds / 60.0).roundToInt()
                val displayLine = if (entry.trainTypeJa.isNotBlank() && entry.trainTypeJa != "各駅停車") {
                    "$lineNameJa (${entry.trainTypeJa})"
                } else {
                    lineNameJa
                }
                val iconKey = TrainFrontIconResolver.resolveIconKey(
                    lineName = lineNameJa,
                    operatorLabel = operatorJa,
                    trainType = entry.trainTypeJa,
                    headsign = destName,
                    fromName = fromName,
                    toName = toName
                ) ?: "keio_8000"

                val detailText = JrEastRealtimeManager.buildDetailedPositionText(
                    fromName = fromName,
                    nextName = toName,
                    isRunningBetween = isBetween,
                    progress = if (isBetween) 0.5f else 0f,
                    sectionDurationSec = 150,
                    prevDepText = "",
                    nextArrText = ""
                )

                out.add(
                    JrEastRealtimeManager.RealtimeJrTrain(
                        id = "ODPT_PRIV:${entry.railwayId}|${entry.trainNumber}",
                        trainNumber = entry.trainNumber,
                        lineName = displayLine,
                        lineColorHex = colorHex,
                        iconKey = iconKey,
                        lat = latLon.first,
                        lon = latLon.second,
                        delayMinutes = delayMin,
                        cars = entry.carComposition,
                        fromStationName = fromName,
                        toStationName = toName,
                        destinationName = destName,
                        sectionText = sectionText,
                        isRunningBetweenStations = isBetween,
                        sectionProgress = if (isBetween) 0.5f else 0f,
                        nextStationName = toName,
                        positionDetailText = detailText
                    )
                )
            }
        }
        return out
    }

    fun enrichTrainWithTimetable(
        db: SQLiteDatabase?,
        train: JrEastRealtimeManager.RealtimeJrTrain,
        now: LocalDateTime = LocalDateTime.now()
    ): JrEastRealtimeManager.RealtimeJrTrain {
        val detail = JrEastRealtimeManager.buildDetailedPositionText(
            fromName = train.fromStationName,
            nextName = train.toStationName,
            isRunningBetween = train.isRunningBetweenStations,
            progress = if (train.sectionProgress >= 0f) train.sectionProgress else 0.5f,
            sectionDurationSec = 150,
            prevDepText = train.prevDepTimeText,
            nextArrText = train.nextArrTimeText
        )
        return train.copy(positionDetailText = detail)
    }
}
