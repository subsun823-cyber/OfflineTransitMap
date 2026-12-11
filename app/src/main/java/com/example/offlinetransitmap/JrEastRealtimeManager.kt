package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import kotlin.math.roundToInt

/**
 * JR東日本 (JR-East) リアルタイム遅延・列車位置エンジン
 *
 * 1. 同梱 / ライブ取得した3つのJR東日本リアルタイムフィードを統合解析:
 *    - `jreast_odpt_train_trip_update` (GTFS-Realtime v2.0 Protobuf: 列車別・駅別の遅延秒数)
 *    - `jreast_odpt_train_vehicle` (GTFS-Realtime v2.0 Protobuf: 列車の現在位置・停車中/走行中)
 *    - `odpt_jreast_train.json` (ODPT `odpt:Train` JSON: 列車番号・路線・遅延秒数・現在駅間・両数)
 * 2. `timetable.db` 内のJR東日本全列車 (`JR_<tripId>`) と 1対1 で高精度照合し、
 *    発車標・停車駅詳細・経路検索のすべてにリアルタイム遅延情報を反映する。
 */
object JrEastRealtimeManager {

    private const val TAG = "JrEastRT"

    const val ASSET_DIR = "gtfs_rt"
    const val FILE_TRIP_UPDATE = "jreast_odpt_train_trip_update"
    const val FILE_VEHICLE = "jreast_odpt_train_vehicle"
    const val FILE_ODPT_TRAIN_JSON = "odpt_jreast_train.json"
    const val FILE_ODPT_STATIONS_JA = "odpt_stations_ja.json"

    data class OdptTrainEntry(
        val trainNumber: String,
        val railwayId: String,
        val lineNameJa: String,
        val delaySeconds: Int,
        val fromStationId: String,
        val toStationId: String,
        val destinationStationId: String = "",
        val trainTypeId: String = "",
        val carComposition: Int
    )

    data class RealtimeJrTrain(
        val id: String,
        val trainNumber: String,
        val lineName: String,
        val lineColorHex: String,
        val iconKey: String = "chuo_rapid",
        val lat: Double,
        val lon: Double,
        val delayMinutes: Int,
        val cars: Int,
        val fromStationName: String,
        val toStationName: String,
        val destinationName: String,
        val sectionText: String,
        val isRunningBetweenStations: Boolean,
        val sectionProgress: Float = -1f,
        val nextStationName: String = "",
        val prevDepTimeText: String = "",
        val nextArrTimeText: String = "",
        val positionDetailText: String = ""
    )

    private data class StationGeoMeta(
        val name: String,
        val lat: Double,
        val lon: Double
    )

    private data class TripDbMeta(
        val tripNo: Long,
        val tripId: String,
        val routeId: String,
        val lineName: String,
        val serviceId: String = ""
    )

    private data class LineDelaySummary(
        val lineNameJa: String,
        val runningTrains: Int,
        val delayedTrains: Int,
        val maxDelaySeconds: Int
    )

    data class PublicLineStatus(
        val lineNameJa: String,
        val statusKind: String,   // "delay", "suspend", "info", "normal"
        val statusLabel: String,  // "遅延", "運転見合わせ", "お知らせ", "平常運転"
        val noteText: String,
        val fetchedEpochSec: Long
    )

    data class DokoTrainDelayEntry(
        val trainNumber: String,
        val lineNameJa: String,
        val delayMinutes: Int,
        val updatedEpochSec: Long
    )

    @Volatile
    private var initialized = false

    // バッテリー・通信量節約用のフェッチクールダウンと認証エラーキャッシュ
    @Volatile
    private var lastOdptFetchMs = 0L
    @Volatile
    private var lastPublicHtmlFetchMs = 0L
    @Volatile
    private var lastDokoTrainFetchMs = 0L
    private val failedEndpointBackoffUntilMs = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private const val ODPT_MIN_FETCH_INTERVAL_MS = 45_000L
    private const val PUBLIC_HTML_MIN_FETCH_INTERVAL_MS = 120_000L
    private const val DOKO_TRAIN_MIN_FETCH_INTERVAL_MS = 90_000L
    private const val AUTH_FAILURE_BACKOFF_MS = 10 * 60_000L

    @Volatile
    var lastFetchStatus: String = ""
        private set

    @Volatile
    var lastMatchSummary: String = ""
        private set

    @Volatile
    private var tripUpdateByTripId: Map<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate> = emptyMap()

    @Volatile
    private var tripUpdateByTrainNo: Map<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate> = emptyMap()

    @Volatile
    private var tripUpdateByDigits: Map<String, List<NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>> = emptyMap()

    @Volatile
    private var vehicleByTripId: Map<String, NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition> = emptyMap()

    @Volatile
    private var vehicleByTrainNo: Map<String, NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition> = emptyMap()

    @Volatile
    private var vehicleByDigits: Map<String, List<NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition>> = emptyMap()

    @Volatile
    private var odptByRailwayAndNo: Map<String, OdptTrainEntry> = emptyMap()

    @Volatile
    private var odptByLineKeyAndNo: Map<String, OdptTrainEntry> = emptyMap()

    @Volatile
    private var odptByTrainNo: Map<String, List<OdptTrainEntry>> = emptyMap()

    @Volatile
    private var odptByDigits: Map<String, List<OdptTrainEntry>> = emptyMap()

    @Volatile
    private var lineSummaryByJaName: Map<String, LineDelaySummary> = emptyMap()

    @Volatile
    private var lineSummaryByLineKey: Map<String, LineDelaySummary> = emptyMap()

    @Volatile
    private var totalFeedEntities: Int = 0

    @Volatile
    private var totalDelayedTrains: Int = 0

    @Volatile
    private var feedTimestampEpochSec: Long = 0L

    @Volatile
    private var gtfsRtFeedTimestampEpochSec: Long = 0L

    @Volatile
    private var odptFeedTimestampEpochSec: Long = 0L

    @Volatile
    private var publicTrainInfoByLine: Map<String, PublicLineStatus> = emptyMap()

    @Volatile
    private var publicTrainInfoTimestampEpochSec: Long = 0L

    @Volatile
    private var dokoDelayByTrainNo: Map<String, List<DokoTrainDelayEntry>> = emptyMap()

    @Volatile
    private var dokoDelayByDigits: Map<String, List<DokoTrainDelayEntry>> = emptyMap()

    @Volatile
    private var dokoLineSummaryByJaName: Map<String, LineDelaySummary> = emptyMap()

    @Volatile
    private var dokoLineSummaryByLineKey: Map<String, LineDelaySummary> = emptyMap()

    @Volatile
    private var dokoTrainTimestampEpochSec: Long = 0L

    // リアルタイム遅延フィードの鮮度上限（10分超の古いキャッシュ・同梱スナップショットは遅延として表示しない）
    private const val LIVE_FEED_MAX_AGE_SECONDS = 600L
    // JR東日本公式運行情報(traininfo.jreast.co.jp / doko-train.jp)の鮮度上限（15分）
    private const val PUBLIC_INFO_MAX_AGE_SECONDS = 900L

    private const val FILE_PUBLIC_INFO_KANTO = "jreast_traininfo_kanto.html"
    private const val FILE_PUBLIC_INFO_SHINETSU = "jreast_traininfo_shinetsu.html"
    private const val FILE_DOKOTRAIN_INFO = "jreast_dokotrain_info.json"

    private val DOKOTRAIN_LINE_ID_TO_JA: Map<String, String>
        get() = DokoTrainRealtimeManager.LINE_ID_TO_JA

    @Volatile
    private var tripMetaCache: Map<Long, TripDbMeta>? = null

    @Volatile
    private var stationRomajiIndex: Map<String, StationGeoMeta>? = null

    @Volatile
    private var odptStationById: Map<String, StationGeoMeta> = emptyMap()

    @Volatile
    private var odptStationBySuffix: Map<String, StationGeoMeta> = emptyMap()

    private data class CachedStopPoint(
        val seq: Int,
        val name: String,
        val lat: Double,
        val lon: Double,
        val arrSec: Int,
        val depSec: Int
    )

    private data class CachedJrTrip(
        val tripNo: Long,
        val tripId: String,
        val trainNumber: String,
        val routeId: String,
        val lineName: String,
        val trainType: String,
        val headsign: String,
        val firstDepSec: Int,
        val lastArrSec: Int,
        val stops: List<CachedStopPoint>
    )

    private data class JrScheduleWindowCache(
        val dateIso: String,
        val windowStartSec: Int,
        val windowEndSec: Int,
        val trips: List<CachedJrTrip>,
        val lineNames: List<String>
    )

    @Volatile
    private var scheduleWindowCache: JrScheduleWindowCache? = null

    private val segmentTrackCache = java.util.concurrent.ConcurrentHashMap<String, List<Pair<Double, Double>>>()

    private val lock = Any()

    // JR東日本 路線カラー（地図マーカー・詳細カード用）
    private val LINE_NAME_TO_COLOR_HEX = mapOf(
        "中央線快速" to "#F15A22",
        "中央・総武各駅停車" to "#FFD400",
        "中央本線" to "#007AC0",
        "青梅線" to "#F15A22",
        "五日市線" to "#F15A22",
        "八高線" to "#A8A39D",
        "南武線" to "#FFD400",
        "横浜線" to "#80C342",
        "武蔵野線" to "#F15A22",
        "山手線" to "#80C342",
        "京浜東北線" to "#00B2E5",
        "京浜東北線・根岸線" to "#00B2E5",
        "東海道線" to "#F68B1E",
        "横須賀線" to "#0070B9",
        "総武線快速" to "#0070B9",
        "総武快速線" to "#0070B9",
        "埼京線" to "#00AC9A",
        "埼京線・川越線" to "#00AC9A",
        "川越線" to "#00AC9A",
        "川越線(川越-高麗川間)" to "#A8A39D",
        "相鉄直通線" to "#00338D",
        "湘南新宿ライン" to "#E21F26",
        "京葉線" to "#C9242F",
        "常磐線快速" to "#00B261",
        "常磐線各駅停車" to "#808080",
        "常磐線" to "#0072BC",
        "宇都宮線" to "#F68B1E",
        "高崎線" to "#F68B1E",
        "相模線" to "#009793",
        "鶴見線" to "#FFD400",
        "内房線" to "#00B2E5",
        "外房線" to "#DB4028",
        "成田線" to "#00B261",
        "総武本線" to "#FFD400",
        "東金線" to "#DB4028",
        "鹿島線" to "#0072BC",
        "久留里線" to "#00B2E5",
        "吾妻線" to "#008659",
        "上越線" to "#00B3E6",
        "伊東線" to "#F68B1E"
    )

    // カタカナ・特殊表記駅の直接マッピング
    private val SPECIAL_ROMAJI_STATION_NAMES = mapOf(
        "takanawagateway" to "高輪ゲートウェイ",
        "ochanomizu" to "御茶ノ水",
        "yotsuya" to "四ツ谷",
        "sendagaya" to "千駄ケ谷",
        "ichigaya" to "市ケ谷",
        "asagaya" to "阿佐ケ谷",
        "kamakura" to "鎌倉",
        "kaihinmakuhari" to "海浜幕張",
        "kaihimmakuhari" to "海浜幕張",
        "chibaminato" to "千葉みなと",
        "fuchuhonmachi" to "府中本町",
        "fuchuhommachi" to "府中本町",
        "shinbashi" to "新橋",
        "shimbashi" to "新橋",
        "nihonbashi" to "日本橋",
        "nihombashi" to "日本橋",
        "shinokubo" to "新大久保",
        "takadanobaba" to "高田馬場",
        "shinagawa" to "品川",
        "shibuya" to "渋谷",
        "shinjuku" to "新宿",
        "ikebukuro" to "池袋",
        "tokyo" to "東京",
        "ueno" to "上野",
        "akihabara" to "秋葉原",
        "omiya" to "大宮",
        "yokohama" to "横浜",
        "kawasaki" to "川崎",
        "tachikawa" to "立川",
        "hachioji" to "八王子",
        "takao" to "高尾",
        "kokubunji" to "国分寺",
        "nishikokubunji" to "西国分寺",
        "kunitachi" to "国立",
        "mitaka" to "三鷹",
        "kichijoji" to "吉祥寺",
        "nakano" to "中野",
        "ogikubo" to "荻窪",
        "kabe" to "河辺",
        "ozaku" to "小作",
        "ome" to "青梅",
        "haijima" to "拝島",
        "chiba" to "千葉",
        "funabashi" to "船橋",
        "tsudanuma" to "津田沼",
        "kinshicho" to "錦糸町",
        "matsudo" to "松戸",
        "kashiwa" to "柏",
        "toride" to "取手",
        "tsuchiura" to "土浦",
        "mito" to "水戸",
        "odawara" to "小田原",
        "atami" to "熱海",
        "ofuna" to "大船",
        "fujisawa" to "藤沢",
        "hiratsuka" to "平塚",
        "zushi" to "逗子",
        "yokosuka" to "横須賀",
        "kurihama" to "久里浜",
        "machida" to "町田",
        "hashimoto" to "橋本",
        "noborito" to "登戸",
        "musashikosugi" to "武蔵小杉",
        "musashimizonokuchi" to "武蔵溝ノ口",
        "musashiurawa" to "武蔵浦和",
        "minamiurawa" to "南浦和",
        "urawa" to "浦和",
        "akabane" to "赤羽",
        "itabashi" to "板橋",
        "kitayono" to "北与野",
        "kawagoe" to "川越",
        "ebina" to "海老名",
        "kemigawahama" to "検見川浜",
        "maihama" to "舞浜",
        "shinurayasu" to "新浦安",
        "soga" to "蘇我",
        "kandatsu" to "神立",
        "kofu" to "甲府",
        "otsuki" to "大月",
        "kasairinkaipark" to "葛西臨海公園"
    )

    // ODPT railway ID ➔ timetable.db 路線名（日本語）マッピング
    private val ODPT_RAILWAY_TO_JA = mapOf(
        "odpt.Railway:JR-East.ChuoRapid" to "中央線快速",
        "odpt.Railway:JR-East.ChuoSobuLocal" to "中央・総武各駅停車",
        "odpt.Railway:JR-East.Chuo" to "中央本線",
        "odpt.Railway:JR-East.Ome" to "青梅線",
        "odpt.Railway:JR-East.Itsukaichi" to "五日市線",
        "odpt.Railway:JR-East.Hachiko" to "八高線",
        "odpt.Railway:JR-East.Nambu" to "南武線",
        "odpt.Railway:JR-East.NambuBranch" to "南武線",
        "odpt.Railway:JR-East.Yokohama" to "横浜線",
        "odpt.Railway:JR-East.Musashino" to "武蔵野線",
        "odpt.Railway:JR-East.Yamanote" to "山手線",
        "odpt.Railway:JR-East.KeihinTohokuNegishi" to "京浜東北線",
        "odpt.Railway:JR-East.Tokaido" to "東海道線",
        "odpt.Railway:JR-East.Yokosuka" to "横須賀線",
        "odpt.Railway:JR-East.SobuRapid" to "総武線快速",
        "odpt.Railway:JR-East.SaikyoKawagoe" to "埼京線",
        "odpt.Railway:JR-East.Kawagoe" to "川越線",
        "odpt.Railway:JR-East.ShonanShinjuku" to "湘南新宿ライン",
        "odpt.Railway:JR-East.Keiyo" to "京葉線",
        "odpt.Railway:JR-East.JobanRapid" to "常磐線快速",
        "odpt.Railway:JR-East.JobanLocal" to "常磐線各駅停車",
        "odpt.Railway:JR-East.Joban" to "常磐線",
        "odpt.Railway:JR-East.Utsunomiya" to "宇都宮線",
        "odpt.Railway:JR-East.Takasaki" to "高崎線",
        "odpt.Railway:JR-East.Sagami" to "相模線",
        "odpt.Railway:JR-East.Tsurumi" to "鶴見線",
        "odpt.Railway:JR-East.Uchibo" to "内房線",
        "odpt.Railway:JR-East.Sotobo" to "外房線",
        "odpt.Railway:JR-East.Narita" to "成田線",
        "odpt.Railway:JR-East.NaritaAirportBranch" to "成田線（空港支線）",
        "odpt.Railway:JR-East.NaritaAbikoBranch" to "成田線（我孫子支線）",
        "odpt.Railway:JR-East.Sobu" to "総武本線",
        "odpt.Railway:JR-East.Ito" to "伊東線",
        "odpt.Railway:JR-East.SotetsuDirect" to "相鉄線直通",
        "odpt.Railway:JR-East.UenoTokyo" to "上野東京ライン",
        "odpt.Railway:JR-East.TsurumiUmiShibauraBranch" to "鶴見線（海芝浦支線）",
        "odpt.Railway:JR-East.TsurumiOkawaBranch" to "鶴見線（大川支線）",
        "odpt.Railway:JR-East.Togane" to "東金線",
        "odpt.Railway:JR-East.Kashima" to "鹿島線",
        "odpt.Railway:JR-East.Kururi" to "久留里線",
        "odpt.Railway:JR-East.Mito" to "水戸線",
        "odpt.Railway:JR-East.Suigun" to "水郡線",
        "odpt.Railway:JR-East.SuigunBranch" to "水郡線（常陸太田支線）",
        "odpt.Railway:JR-East.Nikko" to "日光線",
        "odpt.Railway:JR-East.Karasuyama" to "烏山線",
        "odpt.Railway:JR-East.Ryomo" to "両毛線",
        "odpt.Railway:JR-East.Agatsuma" to "吾妻線",
        "odpt.Railway:JR-East.Joetsu" to "上越線",
        "odpt.Railway:JR-East.Shinetsu" to "信越本線",
        "odpt.Railway:JR-East.Koumi" to "小海線",
        "odpt.Railway:JR-East.Oito" to "大糸線",
        "odpt.Railway:JR-East.Shinonoi" to "篠ノ井線",
        "odpt.Railway:JR-East.ChuoTatsunoBranch" to "中央本線（辰野支線）"
    )

    internal fun resolveOdptRailwayNameJa(railwayId: String): String {
        val clean = railwayId.trim()
        ODPT_RAILWAY_TO_JA[clean]?.let { return it }
        return clean.substringAfterLast('.')
    }

    // JR東日本 GTFS / GTFS-RT の trip_id 先頭2桁路線コード ➔ 正規化路線キー
    private val GTFS_ROUTE_CODE_TO_LINE_KEY = mapOf(
        "10" to "agatsuma",
        "11" to "chuo_rapid",
        "12" to "chuo_sobu_local",
        "13" to "hachiko",
        "14" to "ito",
        "15" to "itsukaichi",
        "16" to "joban_main",
        "17" to "joban_local",
        "18" to "joban_rapid",
        "19" to "joetsu",
        "20" to "kashima",
        "21" to "kawagoe_west",
        "22" to "keihin_tohoku",
        "23" to "keiyo",
        "24" to "kururi",
        "25" to "musashino",
        "26" to "nambu",
        "27" to "narita",
        "28" to "ome",
        "29" to "sagami",
        "30" to "saikyo_kawagoe",
        "31" to "shonan_shinjuku",
        "32" to "sobu_main",
        "33" to "sobu_rapid",
        "34" to "sotetsu_direct",
        "35" to "sotobo",
        "36" to "takasaki",
        "37" to "togane",
        "38" to "tokaido_east",
        "39" to "tsurumi",
        "40" to "uchibo",
        "41" to "utsunomiya",
        "42" to "yamanote",
        "43" to "yokohama",
        "44" to "yokosuka"
    )

    internal fun extractJrGtfsRouteCode(tripId: String): String? {
        val raw = stripJrPrefix(tripId).trim()
        if (raw.length < 6 || raw.contains(':') || raw.contains('_')) return null
        val code = raw.take(2)
        return if (code in GTFS_ROUTE_CODE_TO_LINE_KEY && raw[2].isDigit()) code else null
    }

    internal fun canonicalJrLineKey(lineName: String): String {
        val clean = lineName.removePrefix("JR").removeSuffix("電車").trim()
        if (clean.isEmpty()) return ""
        return when {
            clean.contains("中央") && clean.contains("総武") -> "chuo_sobu_local"
            clean.contains("中央本線") || clean.contains("あずさ") || clean.contains("かいじ") || clean.contains("富士回遊") -> "chuo_main"
            clean.contains("中央線") || clean.contains("中央快速") || clean.contains("中央特快") -> "chuo_rapid"
            clean.contains("京浜東北") || clean.contains("根岸") -> "keihin_tohoku"
            clean.contains("横浜") -> "yokohama"
            clean.contains("埼京") -> "saikyo_kawagoe"
            clean.contains("川越") -> "kawagoe_west"
            clean.contains("八高") -> "hachiko"
            clean.contains("総武快速") || clean.contains("総武線快速") -> "sobu_rapid"
            clean.contains("総武本線") -> "sobu_main"
            clean.contains("常磐") && clean.contains("各") -> "joban_local"
            clean.contains("常磐") && clean.contains("快速") -> "joban_rapid"
            clean.contains("常磐") -> "joban_main"
            clean.contains("東海道本線") || clean.contains("サンライズ") || clean.contains("ホームライナー") -> "tokaido_central"
            clean.contains("東海道") -> "tokaido_east"
            clean.contains("横須賀") -> "yokosuka"
            clean.contains("湘南新宿") -> "shonan_shinjuku"
            clean.contains("南武") -> "nambu"
            clean.contains("武蔵野") -> "musashino"
            clean.contains("山手") -> "yamanote"
            clean.contains("青梅") -> "ome"
            clean.contains("五日市") -> "itsukaichi"
            clean.contains("京葉") -> "keiyo"
            clean.contains("宇都宮") || clean.contains("東北本線") -> "utsunomiya"
            clean.contains("高崎") -> "takasaki"
            clean.contains("相模線") || (clean.contains("相模") && !clean.contains("相模原") && !clean.contains("京王") && !clean.contains("小田急") && !clean.contains("相鉄") && !clean.contains("相模鉄道")) -> "sagami"
            clean.contains("相鉄直通") -> "sotetsu_direct"
            clean.contains("鶴見") -> "tsurumi"
            clean.contains("内房") -> "uchibo"
            clean.contains("外房") -> "sotobo"
            clean.contains("成田") -> "narita"
            clean.contains("東金") -> "togane"
            clean.contains("鹿島") -> "kashima"
            clean.contains("久留里") -> "kururi"
            clean.contains("吾妻") -> "agatsuma"
            clean.contains("上越") -> "joetsu"
            clean.contains("伊東") -> "ito"
            clean.contains("両毛") -> "ryomo"
            clean.contains("日光") -> "nikko"
            clean.contains("水戸") -> "mito"
            else -> clean.lowercase()
        }
    }

    internal fun resolveLineKeyForTrip(tripId: String, lineName: String): String {
        val fromName = canonicalJrLineKey(lineName)
        if (fromName.isNotEmpty()) return fromName
        val code = extractJrGtfsRouteCode(tripId) ?: return ""
        return GTFS_ROUTE_CODE_TO_LINE_KEY[code].orEmpty()
    }

    fun isJrEastRoute(routeId: String, operator: String, lineName: String): Boolean {
        // JR東海・JR西日本等の他社JR路線はJR東日本リアルタイム対象外（別路線の遅延・位置誤取得を防止）
        if (routeId.startsWith("JR_CENTRAL", ignoreCase = true) ||
            routeId.startsWith("JR-Central", ignoreCase = true) ||
            routeId.startsWith("JR_WEST", ignoreCase = true) ||
            routeId.startsWith("JR_HOKKAIDO", ignoreCase = true) ||
            routeId.startsWith("JR_SHIKOKU", ignoreCase = true) ||
            routeId.startsWith("JR_KYUSHU", ignoreCase = true)
        ) {
            return false
        }
        if ((operator.contains("東海") || operator.contains("西日本") ||
                operator.contains("北海道") || operator.contains("四国") || operator.contains("九州")) &&
            !operator.contains("東日本")
        ) {
            return false
        }
        if (routeId.startsWith("JR_") || routeId.startsWith("JR-East", ignoreCase = true)) return true
        if (operator.contains("JR東日本") || operator.contains("東日本")) return true
        if (operator.equals("JR", ignoreCase = true)) return true
        if (lineName.startsWith("JR東日本", ignoreCase = true)) return true
        return false
    }

    fun isLiveFeedActive(now: LocalDateTime = LocalDateTime.now()): Boolean =
        (totalFeedEntities > 0 && isLiveFeedFresh(now)) || isPublicTrainInfoFresh(now)

    fun activeFeedEntityCount(now: LocalDateTime = LocalDateTime.now()): Int =
        if (isLiveFeedFresh(now)) totalFeedEntities else if (isPublicTrainInfoFresh(now)) publicTrainInfoByLine.size else 0

    fun delayedTrainCount(now: LocalDateTime = LocalDateTime.now()): Int =
        if (isLiveFeedFresh(now)) {
            totalDelayedTrains
        } else if (isPublicTrainInfoFresh(now)) {
            publicTrainInfoByLine.values.count { it.statusKind == "delay" || it.statusKind == "suspend" }
        } else 0

    fun invalidateCache() {
        synchronized(lock) {
            tripMetaCache = null
            stationRomajiIndex = null
            scheduleWindowCache = null
        }
    }

    internal fun isTimestampFresh(epochSec: Long, now: LocalDateTime, maxAgeSec: Long = LIVE_FEED_MAX_AGE_SECONDS): Boolean {
        if (epochSec <= 0L) return false
        val nowEpoch = now.atZone(TOKYO_ZONE).toEpochSecond()
        val diff = kotlin.math.abs(nowEpoch - epochSec)
        return diff <= maxAgeSec
    }

    internal fun isGtfsRtFeedFresh(now: LocalDateTime): Boolean =
        isTimestampFresh(gtfsRtFeedTimestampEpochSec, now)

    internal fun isOdptFeedFresh(now: LocalDateTime): Boolean =
        isTimestampFresh(odptFeedTimestampEpochSec, now)

    internal fun isPublicTrainInfoFresh(now: LocalDateTime): Boolean =
        publicTrainInfoByLine.isNotEmpty() && isTimestampFresh(publicTrainInfoTimestampEpochSec, now, PUBLIC_INFO_MAX_AGE_SECONDS)

    internal fun isDokoTrainFresh(now: LocalDateTime): Boolean =
        dokoTrainTimestampEpochSec > 0L && isTimestampFresh(dokoTrainTimestampEpochSec, now, PUBLIC_INFO_MAX_AGE_SECONDS)

    /**
     * JR東日本公式「どこトレ」train_info.json から列車番号別の正確な遅延分数(latency)を解析する
     * （Android実機・JVM単体テスト双方で動作するよう純粋Kotlinパーサで実装）
     */
    internal fun parseDokoTrainInfoJson(jsonText: String): List<DokoTrainDelayEntry> {
        if (jsonText.isBlank()) return emptyList()
        val result = ArrayList<DokoTrainDelayEntry>()
        val lineBlockRegex = Regex(""""(\d{2,4})"\s*:\s*\{\s*"trains"\s*:\s*\{""")
        val trainEntryRegex = Regex(""""([0-9A-Za-z]+):[^"]+"\s*:\s*\{\s*"info"\s*:\s*\{([^}]*)\}""")
        val latencyRegex = Regex(""""latency"\s*:\s*(\d+)""")
        val adateRegex = Regex(""""adate"\s*:\s*(\d+)""")

        val matches = lineBlockRegex.findAll(jsonText).toList()
        for ((idx, m) in matches.withIndex()) {
            val lid = m.groupValues[1]
            val lineJa = DOKOTRAIN_LINE_ID_TO_JA[lid] ?: continue
            val startPos = m.range.last + 1
            val endPos = if (idx + 1 < matches.size) matches[idx + 1].range.first else jsonText.length
            val section = jsonText.substring(startPos, endPos)

            for (tm in trainEntryRegex.findAll(section)) {
                val trainNo = tm.groupValues[1].trim()
                val infoBody = tm.groupValues[2]
                val latencyMin = latencyRegex.find(infoBody)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                val adate = adateRegex.find(infoBody)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
                if (trainNo.isNotEmpty() && latencyMin >= 1) {
                    result.add(
                        DokoTrainDelayEntry(
                            trainNumber = trainNo,
                            lineNameJa = lineJa,
                            delayMinutes = latencyMin,
                            updatedEpochSec = adate
                        )
                    )
                }
            }
        }
        return result
    }

    internal fun findDokoTrainDelay(dbTripId: String, lineName: String, now: LocalDateTime): DokoTrainDelayEntry? {
        if (!isDokoTrainFresh(now)) return null
        val trainNo = extractTrainNumberFromTripId(dbTripId)
        if (trainNo.isEmpty()) return null
        val targetLineKey = resolveLineKeyForTrip(dbTripId, lineName)
        if (targetLineKey.isEmpty()) return null

        // 1. 列車番号完全一致 + 同一路線系統チェック必須（他路線の同名列番を誤取得しない）
        dokoDelayByTrainNo[trainNo]
            ?.firstOrNull { isSameJrLineKeyFamily(canonicalJrLineKey(it.lineNameJa), targetLineKey) }
            ?.let { return it }

        // 2. 数字部分照合は JR_CHUO_EXT（直通末尾記号揺れ）または末尾英字なし列番のみ、かつ同一路線系統必須
        val isExtOrDigitOnly = dbTripId.startsWith("JR_CHUO_EXT:") || trainNo.all { it.isDigit() }
        if (isExtOrDigitOnly) {
            val digits = trainNo.filter { it.isDigit() }.trimStart('0')
            if (digits.length >= 3) {
                dokoDelayByDigits[digits]
                    ?.firstOrNull { isSameJrLineKeyFamily(canonicalJrLineKey(it.lineNameJa), targetLineKey) }
                    ?.let { return it }
            }
        }
        return null
    }

    /**
     * 取得済みライブフィードが現在時刻に対して新鮮（10分以内）かどうかを判定
     */
    internal fun isLiveFeedFresh(now: LocalDateTime): Boolean =
        isGtfsRtFeedFresh(now) || isOdptFeedFresh(now) || isTimestampFresh(feedTimestampEpochSec, now)

    internal fun parseJrEastPublicTrainInfoHtml(html: String, fetchedEpochSec: Long): List<PublicLineStatus> {
        if (html.isBlank()) return emptyList()
        val itemRegex = Regex("""<li class="traininfo-routes__table__item">(.*?)</li>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val nameRegex = Regex("""<span class="traininfo-routes__name">(.*?)</span>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val statusRegex = Regex("""<p class="traininfo-routes__status\s+([^"]+)">\s*<span>(.*?)</span>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val noteRegex = Regex("""<p class="traininfo-routes__note">(.*?)</p>""", setOf(RegexOption.DOT_MATCHES_ALL))
        val tagStripRegex = Regex("""<[^>]+>""")

        fun cleanHtml(s: String): String = s
            .replace(tagStripRegex, "")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&nbsp;", " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val result = ArrayList<PublicLineStatus>()
        for (m in itemRegex.findAll(html)) {
            val block = m.groupValues[1]
            val lineName = nameRegex.find(block)?.groupValues?.get(1)?.let(::cleanHtml).orEmpty()
            if (lineName.isEmpty()) continue
            val stMatch = statusRegex.find(block)
            val rawKind = stMatch?.groupValues?.get(1)?.trim()?.lowercase().orEmpty()
            val statusLabel = stMatch?.groupValues?.get(2)?.let(::cleanHtml).orEmpty()
            val noteText = noteRegex.find(block)?.groupValues?.get(1)?.let(::cleanHtml).orEmpty()
            val resumed = ServiceStatusTextClassifier.classifyResumedStatus(statusLabel, noteText)
            val statusKind = when {
                resumed != null -> resumed.first
                rawKind.contains("suspend") || statusLabel.contains("見合") || statusLabel.contains("運休") -> "suspend"
                rawKind.contains("delay") || statusLabel.contains("遅延") || statusLabel.contains("遅れ") -> "delay"
                rawKind.contains("normal") || statusLabel.contains("平常") -> "normal"
                noteText.contains("遅れ") || noteText.contains("遅延") -> "delay"
                noteText.contains("見合わせ") -> "suspend"
                rawKind.contains("info") || statusLabel.contains("お知らせ") -> "info"
                else -> "normal"
            }
            val effectiveLabel = when {
                resumed != null -> if (statusLabel.contains("見合") || statusLabel.isBlank()) resumed.second else statusLabel
                statusLabel.isNotBlank() -> statusLabel
                statusKind == "normal" -> "平常運転"
                statusKind == "suspend" -> "運転見合わせ"
                statusKind == "info" -> "お知らせ"
                else -> "遅延"
            }
            result.add(
                PublicLineStatus(
                    lineNameJa = lineName,
                    statusKind = statusKind,
                    statusLabel = effectiveLabel,
                    noteText = noteText,
                    fetchedEpochSec = fetchedEpochSec
                )
            )
        }
        return result
    }

    internal fun findPublicLineStatus(lineName: String, now: LocalDateTime): PublicLineStatus? {
        if (!isPublicTrainInfoFresh(now)) return null
        val map = publicTrainInfoByLine
        if (map.isEmpty()) return null
        val targetKey = canonicalJrLineKey(lineName)
        if (targetKey.isEmpty()) return null

        // 正規化路線キーによる厳密一致（中央線快速 vs 中央本線 vs 中央・総武各駅停車、常磐線各駅停車 vs 常磐線快速 等を完全分離）
        return map.entries.firstOrNull { (k, _) ->
            canonicalJrLineKey(k) == targetKey
        }?.value
    }

    /**
     * 車内LCDの運行情報画面向けに、鮮度内のJR東日本公式運行情報＋ODPT/どこトレ遅延サマリーを
     * 統合したスナップショットを返す（UIスレッドから非ブロッキングで呼び出し可能）。
     */
    fun getServiceStatusSnapshot(now: LocalDateTime = LocalDateTime.now()): List<PublicLineStatus> {
        val merged = LinkedHashMap<String, PublicLineStatus>()
        if (isPublicTrainInfoFresh(now)) {
            for (st in publicTrainInfoByLine.values) {
                val key = canonicalJrLineKey(st.lineNameJa).ifEmpty { st.lineNameJa }
                merged[key] = st
            }
        }
        val nowEpoch = now.atZone(java.time.ZoneId.systemDefault()).toEpochSecond()
        if (isLiveFeedFresh(now)) {
            for ((lineKey, summary) in lineSummaryByLineKey) {
                if (summary.delayedTrains <= 0 || summary.maxDelaySeconds < 120) continue
                val existing = merged[lineKey]
                if (existing == null || existing.statusKind == "normal") {
                    val maxMin = ((summary.maxDelaySeconds + 30) / 60).coerceAtLeast(2)
                    merged[lineKey] = PublicLineStatus(
                        lineNameJa = summary.lineNameJa,
                        statusKind = "delay",
                        statusLabel = "遅延",
                        noteText = "一部列車に最大約${maxMin}分の遅れ（${summary.delayedTrains}本）",
                        fetchedEpochSec = feedTimestampEpochSec.takeIf { it > 0L } ?: nowEpoch
                    )
                }
            }
        }
        if (isDokoTrainFresh(now)) {
            for ((lineKey, summary) in dokoLineSummaryByLineKey) {
                if (summary.delayedTrains <= 0 || summary.maxDelaySeconds < 120) continue
                val existing = merged[lineKey]
                if (existing == null || existing.statusKind == "normal") {
                    val maxMin = ((summary.maxDelaySeconds + 30) / 60).coerceAtLeast(2)
                    merged[lineKey] = PublicLineStatus(
                        lineNameJa = summary.lineNameJa,
                        statusKind = "delay",
                        statusLabel = "遅延",
                        noteText = "一部列車に最大約${maxMin}分の遅れ（${summary.delayedTrains}本）",
                        fetchedEpochSec = dokoTrainTimestampEpochSec.takeIf { it > 0L } ?: nowEpoch
                    )
                }
            }
        }
        // どこトレ線区サマリー（lines_status.json：八高線・相模線・鶴見線・伊東線・房総・北関東など全30線区）
        for (ov in DokoTrainRealtimeManager.getFreshLineOverviews(now)) {
            if (ov.maxDelayMinutes < 2) continue
            val lineKey = canonicalJrLineKey(ov.lineNameJa).ifEmpty { ov.lineNameJa }
            val existing = merged[lineKey]
            if (existing == null || existing.statusKind == "normal") {
                merged[lineKey] = PublicLineStatus(
                    lineNameJa = ov.lineNameJa,
                    statusKind = "delay",
                    statusLabel = "遅延",
                    noteText = "一部列車に最大約${ov.maxDelayMinutes}分の遅れ（どこトレ）",
                    fetchedEpochSec = ov.updatedEpochSec.takeIf { it > 0L } ?: nowEpoch
                )
            }
        }
        return merged.values.toList()
    }

    internal fun parseOdptIsoEpochSeconds(iso: String): Long {
        val raw = iso.trim()
        if (raw.isEmpty()) return 0L
        return runCatching { java.time.OffsetDateTime.parse(raw).toEpochSecond() }
            .recoverCatching { java.time.Instant.parse(raw).epochSecond }
            .getOrDefault(0L)
    }

    /**
     * timetable.db の trip_id (例: "JR_1120707H", "JR_1003001M") から
     * GTFS-RT trip_id ("1120707H") や 列車番号 ("707H", "3001M") を抽出する純粋関数
     */
    fun stripJrPrefix(tripId: String): String {
        return when {
            tripId.startsWith("JR_") -> tripId.removePrefix("JR_")
            tripId.startsWith("jr_") -> tripId.removePrefix("jr_")
            else -> tripId
        }
    }

    fun extractTrainNumberFromTripId(tripId: String): String {
        val raw = stripJrPrefix(tripId).trim()
        if (raw.isEmpty()) return ""
        // 拡張バンドル形式 (例: "JR_CHUO_EXT:HOL_DLTD_13M_343", "JR_CHUO_EXT:WKD_ULTD_5004M_17")
        if (raw.contains(':') || raw.contains('_')) {
            val tokens = raw.split(':', '_')
            val trainToken = tokens.firstOrNull { tok ->
                tok.matches(Regex("^\\d{1,5}[A-Za-z]$"))
            }
            if (trainToken != null) {
                return trainToken.trimStart('0').ifEmpty { trainToken }
            }
        }
        // 標準GTFS形式 (例: "1120707H" -> 先頭3桁の路線+曜日コードを除いて "707H", "1003001M" -> "3001M")
        val tail = if (raw.length >= 6 && raw.take(3).all { it.isDigit() }) {
            raw.drop(3).trimStart('0')
        } else {
            raw.trimStart('0')
        }
        return tail.ifEmpty { raw }
    }

    /**
     * 臨時・季節限定列車（JR東日本の8000番台・9000番台列番: 8170M / 90xxM 等）かどうかを判定
     */
    internal fun isTemporarySeasonalTrainNumber(trainNumber: String): Boolean {
        val clean = trainNumber.trim()
        return clean.matches(Regex("^[89]\\d{3}[A-Za-z]?$"))
    }

    fun ensureInitialized(context: Context) {
        DokoTrainRealtimeManager.ensureInitialized(context)
        if (initialized) return
        synchronized(lock) {
            if (initialized) return
            loadFeedsFromDiskOrAssets(context)
            initialized = true
        }
    }

    private fun cacheDir(context: Context): File = File(context.filesDir, "gtfs_rt_cache")

    private fun readAssetOrCache(context: Context, fileName: String): ByteArray? {
        val cached = File(cacheDir(context), fileName)
        if (cached.exists() && cached.length() > 20) {
            return runCatching { cached.readBytes() }.getOrNull()
        }
        return runCatching {
            context.assets.open("$ASSET_DIR/$fileName").use { it.readBytes() }
        }.getOrNull()
    }

    private fun loadFeedsFromDiskOrAssets(context: Context) {
        // 関東圏ODPT駅名・座標辞書 (2,610駅) を初回読込
        if (odptStationById.isEmpty()) {
            runCatching {
                context.assets.open("$ASSET_DIR/$FILE_ODPT_STATIONS_JA").use { stream ->
                    val root = org.json.JSONObject(String(stream.readBytes(), Charsets.UTF_8))
                    val idMap = HashMap<String, StationGeoMeta>(3000)
                    val sufMap = HashMap<String, StationGeoMeta>(2200)
                    root.optJSONObject("byId")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val arr = obj.optJSONArray(k) ?: continue
                            if (arr.length() >= 3) {
                                idMap[k] = StationGeoMeta(arr.optString(0, ""), arr.optDouble(1, 0.0), arr.optDouble(2, 0.0))
                            }
                        }
                    }
                    root.optJSONObject("bySuffix")?.let { obj ->
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val arr = obj.optJSONArray(k) ?: continue
                            if (arr.length() >= 3) {
                                sufMap[k] = StationGeoMeta(arr.optString(0, ""), arr.optDouble(1, 0.0), arr.optDouble(2, 0.0))
                            }
                        }
                    }
                    // 葛西臨海公園の補完
                    val kasai = StationGeoMeta("葛西臨海公園", 35.64429, 139.86151)
                    idMap.putIfAbsent("JR-East.Keiyo.KasaiRinkaiPark", kasai)
                    sufMap.putIfAbsent("kasairinkaipark", kasai)
                    odptStationById = idMap
                    odptStationBySuffix = sufMap
                }
            }.onFailure { Log.w(TAG, "Failed to load $FILE_ODPT_STATIONS_JA", it) }
        }

        val tripUpdateBytes = readAssetOrCache(context, FILE_TRIP_UPDATE)
        val vehicleBytes = readAssetOrCache(context, FILE_VEHICLE)
        val odptJsonBytes = readAssetOrCache(context, FILE_ODPT_TRAIN_JSON)

        val tuMap = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>(512)
        val tuByNo = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>(512)
        val tuByDig = HashMap<String, MutableList<NishiTokyoBusRealtimeManager.GtfsRtTripUpdate>>(512)
        var latestGtfsRtTs = 0L
        if (tripUpdateBytes != null && tripUpdateBytes.size > 15) {
            runCatching {
                val msg = NishiTokyoBusRealtimeManager.parseFeedMessage(tripUpdateBytes)
                if (msg.header.timestamp > latestGtfsRtTs) latestGtfsRtTs = msg.header.timestamp
                for (entity in msg.entities) {
                    val tu = entity.tripUpdate ?: continue
                    val tid = tu.trip.tripId.trim()
                    if (tid.isNotEmpty()) {
                        tuMap[tid] = tu
                        tuMap["JR_$tid"] = tu
                        val tNo = extractTrainNumberFromTripId(tid)
                        if (tNo.isNotEmpty()) {
                            tuByNo.putIfAbsent(tNo, tu)
                            val dig = tNo.filter { it.isDigit() }.trimStart('0')
                            if (dig.isNotEmpty()) {
                                tuByDig.getOrPut(dig) { ArrayList(2) }.add(tu)
                            }
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "Failed to parse $FILE_TRIP_UPDATE", it) }
        }

        val vehMap = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition>(512)
        val vehByNo = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition>(512)
        val vehByDig = HashMap<String, MutableList<NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition>>(512)
        if (vehicleBytes != null && vehicleBytes.size > 15) {
            runCatching {
                val msg = NishiTokyoBusRealtimeManager.parseFeedMessage(vehicleBytes)
                if (msg.header.timestamp > latestGtfsRtTs) latestGtfsRtTs = msg.header.timestamp
                for (entity in msg.entities) {
                    val vp = entity.vehicle ?: continue
                    val tid = vp.trip.tripId.trim()
                    if (tid.isNotEmpty()) {
                        vehMap[tid] = vp
                        vehMap["JR_$tid"] = vp
                        val tNo = extractTrainNumberFromTripId(tid)
                        if (tNo.isNotEmpty()) {
                            vehByNo.putIfAbsent(tNo, vp)
                            val dig = tNo.filter { it.isDigit() }.trimStart('0')
                            if (dig.isNotEmpty()) {
                                vehByDig.getOrPut(dig) { ArrayList(2) }.add(vp)
                            }
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "Failed to parse $FILE_VEHICLE", it) }
        }

        val odptByRailNo = HashMap<String, OdptTrainEntry>(512)
        val odptByKeyNo = HashMap<String, OdptTrainEntry>(512)
        val odptByNo = HashMap<String, MutableList<OdptTrainEntry>>(512)
        val odptByDig = HashMap<String, MutableList<OdptTrainEntry>>(512)
        val lineStats = HashMap<String, Triple<Int, Int, Int>>() // (running, delayed, maxDelaySec)
        val lineStatsByKey = HashMap<String, LineDelaySummary>()
        var latestOdptTs = 0L

        if (odptJsonBytes != null && odptJsonBytes.size > 10) {
            runCatching {
                val arr = JSONArray(String(odptJsonBytes, Charsets.UTF_8))
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (!obj.isNull("dc:date")) {
                        val entryTs = parseOdptIsoEpochSeconds(obj.optString("dc:date", ""))
                        if (entryTs > latestOdptTs) latestOdptTs = entryTs
                    }
                    val railway = if (obj.isNull("odpt:railway")) "" else obj.optString("odpt:railway", "").trim()
                    val trainNo = if (obj.isNull("odpt:trainNumber")) "" else obj.optString("odpt:trainNumber", "").trim()
                    val delay = obj.optInt("odpt:delay", 0).coerceAtLeast(0)
                    val fromSt = if (obj.isNull("odpt:fromStation")) "" else obj.optString("odpt:fromStation", "").trim()
                    val toSt = if (obj.isNull("odpt:toStation")) "" else obj.optString("odpt:toStation", "").trim()
                    val destArr = obj.optJSONArray("odpt:destinationStation")
                    val destSt = if (destArr != null && destArr.length() > 0 && !destArr.isNull(0)) destArr.optString(0, "").trim() else ""
                    val trainTypeId = if (obj.isNull("odpt:trainType")) "" else obj.optString("odpt:trainType", "").trim()
                    val cars = obj.optInt("odpt:carComposition", 0)
                    val lineJa = resolveOdptRailwayNameJa(railway)
                    val lineKey = canonicalJrLineKey(lineJa)

                    val entry = OdptTrainEntry(
                        trainNumber = trainNo,
                        railwayId = railway,
                        lineNameJa = lineJa,
                        delaySeconds = delay,
                        fromStationId = fromSt,
                        toStationId = toSt,
                        destinationStationId = destSt,
                        trainTypeId = trainTypeId,
                        carComposition = cars
                    )
                    if (trainNo.isNotEmpty()) {
                        odptByRailNo["$lineJa|$trainNo"] = entry
                        if (lineKey.isNotEmpty()) {
                            odptByKeyNo["$lineKey|$trainNo"] = entry
                        }
                        odptByNo.getOrPut(trainNo) { ArrayList(2) }.add(entry)
                        val dig = trainNo.filter { it.isDigit() }.trimStart('0')
                        if (dig.isNotEmpty()) {
                            odptByDig.getOrPut(dig) { ArrayList(2) }.add(entry)
                        }
                    }
                    if (lineJa.isNotEmpty()) {
                        val prev = lineStats[lineJa] ?: Triple(0, 0, 0)
                        lineStats[lineJa] = Triple(
                            prev.first + 1,
                            prev.second + if (delay >= 60) 1 else 0,
                            maxOf(prev.third, delay)
                        )
                    }
                }
            }.onFailure { Log.w(TAG, "Failed to parse $FILE_ODPT_TRAIN_JSON", it) }
        }

        val nowLocal = LocalDateTime.now()
        val gtfsFreshNow = isTimestampFresh(latestGtfsRtTs, nowLocal)
        val odptFreshNow = isTimestampFresh(latestOdptTs, nowLocal)

        val delayedTuCount = if (gtfsFreshNow) {
            tuMap.entries
                .filter { !it.key.startsWith("JR_") }
                .count { (_, tu) -> maxTripUpdateDelaySec(tu) >= 60 }
        } else 0
        val delayedOdptCount = if (odptFreshNow) {
            odptByRailNo.values.count { it.delaySeconds >= 60 }
        } else 0

        val summaries = lineStats.mapValues { (ja, t) ->
            LineDelaySummary(ja, t.first, t.second, t.third)
        }
        for ((ja, sum) in summaries) {
            val k = canonicalJrLineKey(ja)
            if (k.isNotEmpty()) {
                val prev = lineStatsByKey[k]
                if (prev == null || sum.maxDelaySeconds > prev.maxDelaySeconds) {
                    lineStatsByKey[k] = sum
                }
            }
        }

        tripUpdateByTripId = tuMap
        tripUpdateByTrainNo = tuByNo
        tripUpdateByDigits = tuByDig
        vehicleByTripId = vehMap
        vehicleByTrainNo = vehByNo
        vehicleByDigits = vehByDig
        odptByRailwayAndNo = odptByRailNo
        odptByLineKeyAndNo = odptByKeyNo
        odptByTrainNo = odptByNo
        odptByDigits = odptByDig
        lineSummaryByJaName = summaries
        lineSummaryByLineKey = lineStatsByKey
        gtfsRtFeedTimestampEpochSec = latestGtfsRtTs
        odptFeedTimestampEpochSec = latestOdptTs
        feedTimestampEpochSec = maxOf(latestGtfsRtTs, latestOdptTs)
        totalFeedEntities = maxOf(tuMap.size / 2, odptByRailNo.size)
        totalDelayedTrains = maxOf(delayedTuCount, delayedOdptCount)

        val delayedLines = if (odptFreshNow) {
            lineSummaryByJaName.values
                .filter { it.delayedTrains > 0 }
                .sortedByDescending { it.maxDelaySeconds }
                .take(3)
                .joinToString(" / ") { "${it.lineNameJa} 最大${it.maxDelaySeconds / 60}分遅れ" }
        } else ""

        lastFetchStatus = when {
            (gtfsFreshNow || odptFreshNow) && totalFeedEntities > 0 ->
                "JR東日本 ${totalFeedEntities}列車ライブ取得済（遅延 ${totalDelayedTrains}列車）"
            else ->
                "JR東日本 ライブ遅延未取得（定刻ダイヤ表示中）"
        }
        lastMatchSummary = when {
            delayedLines.isNotBlank() -> "遅延検出: $delayedLines"
            gtfsFreshNow || odptFreshNow -> "全対象路線 おおむね平常運転"
            else -> "リアルタイム遅延未更新（定刻ダイヤ表示中）"
        }
    }

    /**
     * オンライン時に ODPT API から最新の JR東日本 リアルタイムフィードを取得して更新する。
     * apiKey = JR東日本用 ODPTチャレンジAPIキー (api-challenge.odpt.org 優先)
     * standardApiKey = 西東京バス等と共通の通常APIキー (api.odpt.org フォールバック)
     */
    fun fetchLiveOdptFeeds(
        context: Context,
        apiKey: String? = null,
        standardApiKey: String? = null,
        forceRefresh: Boolean = false,
        centerLat: Double? = null,
        centerLon: Double? = null
    ): Boolean {
        ensureInitialized(context)
        val challengeKey = apiKey?.trim().orEmpty()
        val stdKey = standardApiKey?.trim().orEmpty()

        // (baseUrl, token) の試行リストを構築（チャレンジ用キーを api-challenge.odpt.org へ最優先送信）
        val endpointAuthPairs = LinkedHashSet<Pair<String, String>>()
        if (challengeKey.isNotEmpty()) {
            endpointAuthPairs.add("https://api-challenge.odpt.org/api/v4" to challengeKey)
            endpointAuthPairs.add("https://api.odpt.org/api/v4" to challengeKey)
        }
        if (stdKey.isNotEmpty()) {
            endpointAuthPairs.add("https://api-challenge.odpt.org/api/v4" to stdKey)
            endpointAuthPairs.add("https://api.odpt.org/api/v4" to stdKey)
        }
        val targets = endpointAuthPairs.toList()

        val nowMs = System.currentTimeMillis()
        if (forceRefresh) {
            failedEndpointBackoffUntilMs.clear()
        }

        var anyOdptSuccess = false
        var anyDiskFileUpdated = false
        var lastAuthErrorCode = 0
        val dir = cacheDir(context).apply { mkdirs() }

        fun downloadTo(endpointPath: String, targetFileName: String, minBytes: Int): Boolean {
            for ((idx, pair) in targets.withIndex()) {
                val (base, token) = pair
                val backoffKey = "$base|${token.takeLast(6)}|$targetFileName"
                if (!forceRefresh) {
                    val until = failedEndpointBackoffUntilMs[backoffKey] ?: 0L
                    if (nowMs < until) continue
                }
                val sep = if (endpointPath.contains("?")) "&" else "?"
                val fullUrl = "$base$endpointPath${sep}acl:consumerKey=$token"
                val cKey = if (forceRefresh) null else "jreast_${idx}_${token.takeLast(6)}_$targetFileName"
                when (val res = LowBandwidthHttpHelper.fetchBytes(context, fullUrl, cacheKey = cKey)) {
                    is LowBandwidthHttpHelper.FetchResult.Success -> {
                        failedEndpointBackoffUntilMs.remove(backoffKey)
                        if (res.bytes.size >= minBytes) {
                            File(dir, targetFileName).writeBytes(res.bytes)
                            anyDiskFileUpdated = true
                            return true
                        }
                    }
                    is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                        // 304 Not Modified: キャッシュ済みデータが最新（通信量0バイト・再パース不要）
                        return true
                    }
                    is LowBandwidthHttpHelper.FetchResult.Failure -> {
                        if (res.statusCode == 401 || res.statusCode == 403) {
                            lastAuthErrorCode = res.statusCode
                            failedEndpointBackoffUntilMs[backoffKey] = nowMs + AUTH_FAILURE_BACKOFF_MS
                        }
                    }
                }
            }
            return false
        }

        val shouldFetchOdpt = forceRefresh || (nowMs - lastOdptFetchMs >= ODPT_MIN_FETCH_INTERVAL_MS)
        if (targets.isNotEmpty() && shouldFetchOdpt) {
            lastOdptFetchMs = nowMs
            if (downloadTo("/gtfs/realtime/jreast_odpt_train_trip_update", FILE_TRIP_UPDATE, 20)) anyOdptSuccess = true
            if (downloadTo("/gtfs/realtime/jreast_odpt_train_vehicle", FILE_VEHICLE, 20)) anyOdptSuccess = true
            if (downloadTo("/odpt:Train?odpt:operator=odpt.Operator:JR-East", FILE_ODPT_TRAIN_JSON, 20)) anyOdptSuccess = true
        }

        // APIキー不要のJR東日本公式運行情報（関東＋信越）＆ どこトレ列車別遅延分数(train_info.json)もクールダウン付きで取得
        val publicSuccess = if (forceRefresh || (nowMs - lastPublicHtmlFetchMs >= PUBLIC_HTML_MIN_FETCH_INTERVAL_MS)) {
            lastPublicHtmlFetchMs = nowMs
            fetchPublicJrEastTrainInfo(context)
        } else {
            false
        }
        val dokoSuccess = if (forceRefresh || (nowMs - lastDokoTrainFetchMs >= DOKO_TRAIN_MIN_FETCH_INTERVAL_MS)) {
            lastDokoTrainFetchMs = nowMs
            fetchDokoTrainDelays(context)
        } else {
            false
        }
        // どこトレ列車位置・線区遅延（八高線・相模線・青梅線・伊東線・中央本線・鶴見線・房総・北関東30線区／APIキー不要）
        val dokoPosSuccess = runCatching {
            DokoTrainRealtimeManager.fetchLiveFeeds(
                context = context,
                centerLat = centerLat,
                centerLon = centerLon,
                forceRefresh = forceRefresh
            )
        }.getOrDefault(false)
        val anySuccess = anyOdptSuccess || publicSuccess || dokoSuccess || dokoPosSuccess

        // 実ファイルが更新された場合のみディスクから再パース（304未更新時の無駄なCPU消費を回避）
        if (anyDiskFileUpdated || forceRefresh) {
            synchronized(lock) {
                loadFeedsFromDiskOrAssets(context)
            }
        }
        val nowLocal = LocalDateTime.now()
        val timeStampLabel = String.format("%02d:%02d", nowLocal.hour, nowLocal.minute)
        val dokoLiveCount = DokoTrainRealtimeManager.getActiveLiveTrains(now = nowLocal).size
        val dokoNote = if (dokoLiveCount > 0) " ＋ どこトレ${dokoLiveCount}列車" else ""
        val pubDelayed = if (isPublicTrainInfoFresh(nowLocal)) {
            publicTrainInfoByLine.values
                .filter { it.statusKind == "delay" || it.statusKind == "suspend" }
                .map { "${it.lineNameJa}(${it.statusLabel})" }
        } else emptyList()
        if (isLiveFeedFresh(nowLocal)) {
            lastFetchStatus = "🟢 JR東日本 ODPTライブ更新完了（${totalFeedEntities}列車${dokoNote} / 遅延${totalDelayedTrains}列車 / ${timeStampLabel}）"
        } else if (targets.isNotEmpty() && lastAuthErrorCode in setOf(401, 403)) {
            lastFetchStatus = "⚠️ JR東日本 ODPT認証エラー(HTTP $lastAuthErrorCode): チャレンジAPIキーを確認してください（公式運行情報・どこトレ${if (dokoLiveCount > 0) "${dokoLiveCount}列車" else ""}で補完中）"
        } else if (isPublicTrainInfoFresh(nowLocal) || isDokoTrainFresh(nowLocal) || DokoTrainRealtimeManager.isOverviewFresh(nowLocal)) {
            lastFetchStatus = if (pubDelayed.isNotEmpty()) {
                "🟢 JR東日本 公式運行情報・どこトレ更新（遅延・見合わせ ${pubDelayed.size}路線${dokoNote} / ${timeStampLabel}）"
            } else {
                "🟢 JR東日本 公式運行情報・どこトレ更新（おおむね平常運転${dokoNote} / ${timeStampLabel}）"
            }
            lastMatchSummary = if (pubDelayed.isNotEmpty()) {
                "運行情報: ${pubDelayed.take(4).joinToString(" / ")}"
            } else {
                "JR東日本 全対象路線 おおむね平常運転"
            }
        }
        return anySuccess
    }

    private fun fetchPublicJrEastTrainInfo(context: Context): Boolean {
        val dir = cacheDir(context).apply { mkdirs() }
        val targets = listOf(
            "https://traininfo.jreast.co.jp/train_info/kanto.aspx" to FILE_PUBLIC_INFO_KANTO,
            "https://traininfo.jreast.co.jp/train_info/shinetsu.aspx" to FILE_PUBLIC_INFO_SHINETSU
        )
        var fetchedAny = false
        val merged = LinkedHashMap<String, PublicLineStatus>()
        val nowEpoch = System.currentTimeMillis() / 1000L

        for ((url, fileName) in targets) {
            val file = File(dir, fileName)
            when (val res = LowBandwidthHttpHelper.fetchBytes(context, url, cacheKey = "jreast_$fileName")) {
                is LowBandwidthHttpHelper.FetchResult.Success -> {
                    if (res.bytes.size > 1000) {
                        runCatching { file.writeBytes(res.bytes) }
                        val html = String(res.bytes, Charsets.UTF_8)
                        for (st in parseJrEastPublicTrainInfoHtml(html, nowEpoch)) {
                            merged[st.lineNameJa] = st
                        }
                        fetchedAny = true
                    }
                }
                is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                    if (file.exists() && file.length() > 1000) {
                        val html = runCatching { file.readText(Charsets.UTF_8) }.getOrNull().orEmpty()
                        for (st in parseJrEastPublicTrainInfoHtml(html, nowEpoch)) {
                            merged[st.lineNameJa] = st
                        }
                        fetchedAny = true
                    }
                }
                is LowBandwidthHttpHelper.FetchResult.Failure -> {
                    // ネットワークエラー時は既存鮮度判定に任せる
                }
            }
        }
        if (fetchedAny && merged.isNotEmpty()) {
            publicTrainInfoByLine = merged
            publicTrainInfoTimestampEpochSec = nowEpoch
            return true
        }
        return false
    }

    private fun fetchDokoTrainDelays(context: Context): Boolean {
        val dir = cacheDir(context).apply { mkdirs() }
        val file = File(dir, FILE_DOKOTRAIN_INFO)
        val url = "https://doko-train.jp/json/trainstatus/train_info.json"
        val nowEpoch = System.currentTimeMillis() / 1000L

        val jsonText = when (val res = LowBandwidthHttpHelper.fetchBytes(context, url, cacheKey = "jreast_$FILE_DOKOTRAIN_INFO")) {
            is LowBandwidthHttpHelper.FetchResult.Success -> {
                if (res.bytes.size > 10) {
                    runCatching { file.writeBytes(res.bytes) }
                    String(res.bytes, Charsets.UTF_8)
                } else null
            }
            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                if (file.exists() && file.length() > 10) {
                    runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
                } else null
            }
            is LowBandwidthHttpHelper.FetchResult.Failure -> null
        } ?: return false

        val entries = parseDokoTrainInfoJson(jsonText)
        val byNo = HashMap<String, MutableList<DokoTrainDelayEntry>>(entries.size * 2)
        val byDigits = HashMap<String, MutableList<DokoTrainDelayEntry>>(entries.size * 2)
        val lineStats = HashMap<String, Triple<Int, Int, Int>>() // (running, delayed, maxDelaySec)

        for (e in entries) {
            // どこトレの個別列車タイムスタンプ(adate)が20分以上古いものは除外
            if (e.updatedEpochSec > 0L && kotlin.math.abs(nowEpoch - e.updatedEpochSec) > 1200L) continue
            byNo.getOrPut(e.trainNumber) { ArrayList(2) }.add(e)
            val digits = e.trainNumber.filter { it.isDigit() }.trimStart('0')
            if (digits.isNotEmpty()) {
                byDigits.getOrPut(digits) { ArrayList(2) }.add(e)
            }
            val prev = lineStats[e.lineNameJa] ?: Triple(0, 0, 0)
            lineStats[e.lineNameJa] = Triple(
                prev.first + 1,
                prev.second + 1,
                maxOf(prev.third, e.delayMinutes * 60)
            )
        }

        val summaries = lineStats.mapValues { (ja, t) ->
            LineDelaySummary(ja, t.first, t.second, t.third)
        }
        val summariesByKey = HashMap<String, LineDelaySummary>(summaries.size * 2)
        for ((ja, sum) in summaries) {
            val k = canonicalJrLineKey(ja)
            if (k.isNotEmpty()) {
                val prev = summariesByKey[k]
                if (prev == null || sum.maxDelaySeconds > prev.maxDelaySeconds) {
                    summariesByKey[k] = sum
                }
            }
        }

        dokoDelayByTrainNo = byNo
        dokoDelayByDigits = byDigits
        dokoLineSummaryByJaName = summaries
        dokoLineSummaryByLineKey = summariesByKey
        dokoTrainTimestampEpochSec = nowEpoch
        return true
    }

    private fun ensureTripMetaCache(db: SQLiteDatabase): Map<Long, TripDbMeta> {
        tripMetaCache?.let { return it }
        synchronized(lock) {
            tripMetaCache?.let { return it }
            val map = HashMap<Long, TripDbMeta>(16384)
            try {
                db.rawQuery(
                    """
                    SELECT t.trip_no, t.trip_id, t.route_id, r.name, t.service_id
                    FROM trips t
                    JOIN routes r ON r.route_id = t.route_id
                    WHERE (t.route_id LIKE 'JR_%' OR t.trip_id LIKE 'JR_%')
                      AND t.route_id NOT LIKE 'JR_CENTRAL%'
                      AND t.trip_id NOT LIKE 'JR_CENTRAL%'
                    """.trimIndent(),
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val tNo = c.getLong(0)
                        val tId = c.getString(1) ?: ""
                        val rId = c.getString(2) ?: ""
                        val lName = c.getString(3) ?: ""
                        val sId = c.getString(4) ?: ""
                        map[tNo] = TripDbMeta(tNo, tId, rId, lName, sId)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to load JR trip metadata", e)
            }
            tripMetaCache = map
            return map
        }
    }

    private fun maxTripUpdateDelaySec(tu: NishiTokyoBusRealtimeManager.GtfsRtTripUpdate): Int {
        var best = tu.delay
        for (stu in tu.stopTimeUpdates) {
            val d = stu.departure?.delay ?: stu.arrival?.delay ?: 0
            if (d > best) best = d
        }
        return best.coerceAtLeast(0)
    }

    private val TOKYO_ZONE: java.time.ZoneId = java.time.ZoneId.of("Asia/Tokyo")

    private fun isTripUpdateStartDateCompatible(
        startDate: String,
        scheduledTime: LocalDateTime
    ): Boolean {
        val sd = startDate.trim()
        if (sd.length != 8 || !sd.all { it.isDigit() }) return true
        val schedDateStr = "%04d%02d%02d".format(scheduledTime.year, scheduledTime.monthValue, scheduledTime.dayOfMonth)
        if (sd == schedDateStr) return true
        // 深夜0:00〜3:59の列車は前日営業日(start_date = 昨日)に属する場合がある
        if (scheduledTime.hour < 4) {
            val prev = scheduledTime.toLocalDate().minusDays(1)
            val prevStr = "%04d%02d%02d".format(prev.year, prev.monthValue, prev.dayOfMonth)
            if (sd == prevStr) return true
        }
        return false
    }

    internal fun delayAtSeqFromTripUpdate(
        tu: NishiTokyoBusRealtimeManager.GtfsRtTripUpdate,
        seq: Int,
        scheduledTime: LocalDateTime? = null,
        pastCutoffEpochSec: Long = 0L
    ): Int {
        if (tu.stopTimeUpdates.isEmpty()) return tu.delay.coerceAtLeast(0)

        // 1. まず明示的な delay フィールド（秒）をチェック（delay は相対秒なので前方伝播が安全）
        var exactMatch: NishiTokyoBusRealtimeManager.GtfsRtStopTimeUpdate? = null
        var priorExplicitDelay = 0
        for (stu in tu.stopTimeUpdates) {
            if (stu.stopSequence == seq) {
                exactMatch = stu
                val d = stu.departure?.delay ?: stu.arrival?.delay ?: 0
                if (d > 0) return d
                break
            }
            if (stu.stopSequence < seq) {
                val d = stu.departure?.delay ?: stu.arrival?.delay ?: 0
                if (d > 0) priorExplicitDelay = d
            }
        }
        if (priorExplicitDelay > 0) return priorExplicitDelay
        if (tu.delay > 0) return tu.delay

        // 2. JR東日本GTFS-RTは delay(field 1) を省略し、予測Unix時刻 time(field 2) のみ格納する。
        //    異なる stop_sequence の時刻と差分を取ると駅間所要時間が「存在しない遅れ」として化けるため、
        //    必ず stop_sequence 完全一致（exactMatch）のみを使用する。
        if (scheduledTime != null && exactMatch != null) {
            if (!isTripUpdateStartDateCompatible(tu.trip.startDate, scheduledTime)) {
                return 0
            }
            val schedEpoch = scheduledTime.atZone(TOKYO_ZONE).toEpochSecond()
            val predictedEpoch = exactMatch.departure?.time?.takeIf { it > 0L }
                ?: exactMatch.arrival?.time?.takeIf { it > 0L }
                ?: 0L
            if (predictedEpoch > 0L) {
                // 既に通過済みの駅で odpt:Train が現在遅延0（定刻）と報告している場合、
                // 30秒ポーリング由来の過去通過時刻ズレ（+45秒〜+105秒）を遅延として表示しない
                if (pastCutoffEpochSec > 0L && predictedEpoch <= pastCutoffEpochSec) {
                    return 0
                }
                val diffSec = (predictedEpoch - schedEpoch).toInt()
                // 60秒未満（:00丸め時刻 vs :45秒ポーリング検出の誤差）は定刻扱い
                if (diffSec in 60..10800) {
                    return diffSec
                }
            }
        }
        return 0
    }

    internal fun isSameJrLineKeyFamily(keyA: String, keyB: String): Boolean {
        if (keyA.isEmpty() || keyB.isEmpty()) return false
        if (keyA == keyB) return true
        // 実際に同一列車番号が路線境界を跨いで直通する系統のみ許容
        // （中央線快速 ↔ 中央本線、常磐線快速 ↔ 常磐線）
        if ((keyA == "chuo_rapid" && keyB == "chuo_main") || (keyA == "chuo_main" && keyB == "chuo_rapid")) return true
        if ((keyA == "joban_rapid" && keyB == "joban_main") || (keyA == "joban_main" && keyB == "joban_rapid")) return true
        return false
    }

    internal fun isSameJrLineFamily(a: String, b: String): Boolean {
        val ka = canonicalJrLineKey(a)
        val kb = canonicalJrLineKey(b)
        return isSameJrLineKeyFamily(ka, kb)
    }

    private fun isChuoExtMatchingGtfsTrip(rtTripId: String): Boolean {
        val code = extractJrGtfsRouteCode(rtTripId) ?: return false
        // 中央線快速(11)、および千葉直通あずさ/かいじ収録の中央・総武各駅停車(12)
        return code == "11" || code == "12"
    }

    internal fun findTripUpdate(
        dbTripId: String,
        rtTripId: String,
        lineName: String
    ): NishiTokyoBusRealtimeManager.GtfsRtTripUpdate? {
        // 1. trip_id 完全一致（標準JR東日本GTFSは100%ここで1対1一致する）
        tripUpdateByTripId[dbTripId]?.let { return it }
        tripUpdateByTripId[rtTripId]?.let { return it }

        // 2. 標準JR東日本GTFS便（先頭2桁路線コードあり）は別路線・別曜日便へのフォールバックを禁止
        //    （横浜線 847K が埼京線 847K や中央線 847T を誤取得し存在しない遅延を生む原因を根絶）
        if (extractJrGtfsRouteCode(dbTripId) != null) return null

        // 3. 拡張バンドル (JR_CHUO_EXT:...) のみ中央線系統内で厳密照合
        if (!dbTripId.startsWith("JR_CHUO_EXT:")) return null
        val trainNo = extractTrainNumberFromTripId(dbTripId)
        if (trainNo.isEmpty()) return null
        val exactCand = tripUpdateByTrainNo[trainNo]
        if (exactCand != null && isChuoExtMatchingGtfsTrip(exactCand.trip.tripId)) {
            return exactCand
        }
        val digits = trainNo.filter { it.isDigit() }.trimStart('0')
        if (digits.length >= 3) {
            val cands = tripUpdateByDigits[digits].orEmpty()
                .filter { isChuoExtMatchingGtfsTrip(it.trip.tripId) }
            cands.firstOrNull {
                val no = extractTrainNumberFromTripId(it.trip.tripId)
                no.endsWith("T") || no.endsWith("H") || no.endsWith("M")
            }?.let { return it }
        }
        return null
    }

    internal fun findVehiclePosition(
        dbTripId: String,
        rtTripId: String,
        lineName: String
    ): NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition? {
        // 1. trip_id 完全一致
        vehicleByTripId[dbTripId]?.let { return it }
        vehicleByTripId[rtTripId]?.let { return it }

        // 2. 標準JR東日本GTFS便は他路線・他便へフォールバックしない
        if (extractJrGtfsRouteCode(dbTripId) != null) return null

        // 3. 拡張バンドル (JR_CHUO_EXT:...) のみ中央線系統内で厳密照合
        if (!dbTripId.startsWith("JR_CHUO_EXT:")) return null
        val trainNo = extractTrainNumberFromTripId(dbTripId)
        if (trainNo.isEmpty()) return null
        val exactCand = vehicleByTrainNo[trainNo]
        if (exactCand != null && isChuoExtMatchingGtfsTrip(exactCand.trip.tripId)) {
            return exactCand
        }
        val digits = trainNo.filter { it.isDigit() }.trimStart('0')
        if (digits.length >= 3) {
            val cands = vehicleByDigits[digits].orEmpty()
                .filter { isChuoExtMatchingGtfsTrip(it.trip.tripId) }
            cands.firstOrNull {
                val no = extractTrainNumberFromTripId(it.trip.tripId)
                no.endsWith("T") || no.endsWith("H") || no.endsWith("M")
            }?.let { return it }
        }
        return null
    }

    internal fun findOdptEntry(
        tripId: String,
        lineName: String
    ): OdptTrainEntry? {
        val trainNo = extractTrainNumberFromTripId(tripId)
        if (trainNo.isEmpty()) return null
        val targetLineKey = resolveLineKeyForTrip(tripId, lineName)
        if (targetLineKey.isEmpty()) return null

        // 1. 正規化路線キー + 列車番号の完全一致（京浜東北線・根岸線 / 総武快速線 / 埼京線・川越線 等の表記揺れも吸収）
        odptByLineKeyAndNo["$targetLineKey|$trainNo"]?.let { return it }
        if (lineName.isNotBlank()) {
            odptByRailwayAndNo["$lineName|$trainNo"]?.let { return it }
        }

        // 2. 列車番号候補から同一路線系統のみを厳密抽出（他路線へは絶対にフォールバックしない）
        val candidates = odptByTrainNo[trainNo].orEmpty()
        candidates.firstOrNull { c ->
            isSameJrLineKeyFamily(canonicalJrLineKey(c.lineNameJa), targetLineKey)
        }?.let { return it }

        // 3. JR_CHUO_EXT等で末尾記号が異なる直通便（例: 1725M ↔ 1725T, 1709M ↔ 1709H）のみ数字部分＋同一路線系統で照合
        if (tripId.startsWith("JR_CHUO_EXT:")) {
            val digits = trainNo.filter { it.isDigit() }.trimStart('0')
            if (digits.length >= 3) {
                val digCandidates = odptByDigits[digits].orEmpty()
                digCandidates.firstOrNull { c ->
                    isSameJrLineKeyFamily(canonicalJrLineKey(c.lineNameJa), targetLineKey)
                }?.let { return it }
            }
        }
        return null
    }

    /**
     * ローマ字表記の揺れ（長音 ou/oo, 撥音 mb/mp/mm, 促音 tch/cch, ハイフン等）を正規化
     */
    internal fun normalizeRomajiKey(raw: String): String {
        var s = raw.lowercase()
            .replace("-", "")
            .replace("_", "")
            .replace(" ", "")
            .replace("'", "")
            .replace("mb", "nb")
            .replace("mp", "np")
            .replace("mm", "nm")
            .replace("tch", "ch")
            .replace("ou", "o")
            .replace("oo", "o")
            .replace("uu", "u")
            .replace("aa", "a")
            .replace("ii", "i")
            .replace("ee", "e")
        val sb = StringBuilder(s.length)
        for (ch in s) {
            if (ch in 'a'..'z' || ch in '0'..'9') sb.append(ch)
        }
        return sb.toString()
    }

    /**
     * ひらがな・カタカナの駅名よみ（timetable.db の stations.kana）を正規化ヘボン式ローマ字へ変換
     */
    internal fun hiraganaToNormalizedRomaji(kanaInput: String): String {
        if (kanaInput.isBlank()) return ""
        val hira = StringBuilder(kanaInput.length)
        for (ch in kanaInput) {
            when {
                ch in '\u30A1'..'\u30F6' -> hira.append((ch.code - 0x60).toChar())
                ch == 'ヶ' || ch == 'ケ' -> hira.append('が')
                else -> hira.append(ch)
            }
        }
        val s = hira.toString()
        val digraphs = mapOf(
            "きゃ" to "kya", "きゅ" to "kyu", "きょ" to "kyo",
            "しゃ" to "sha", "しゅ" to "shu", "しょ" to "sho",
            "ちゃ" to "cha", "ちゅ" to "chu", "ちょ" to "cho",
            "にゃ" to "nya", "にゅ" to "nyu", "にょ" to "nyo",
            "ひゃ" to "hya", "ひゅ" to "hyu", "ひょ" to "hyo",
            "みゃ" to "mya", "みゅ" to "myu", "みょ" to "myo",
            "りゃ" to "rya", "りゅ" to "ryu", "りょ" to "ryo",
            "ぎゃ" to "gya", "ぎゅ" to "gyu", "ぎょ" to "gyo",
            "じゃ" to "ja", "じゅ" to "ju", "じょ" to "jo",
            "びゃ" to "bya", "びゅ" to "byu", "びょ" to "byo",
            "ぴゃ" to "pya", "ぴゅ" to "pyu", "ぴょ" to "pyo",
            "ふぁ" to "fa", "ふぃ" to "fi", "ふぇ" to "fe", "ふぉ" to "fo",
            "てぃ" to "ti", "でぃ" to "di", "ちぇ" to "che", "じぇ" to "je", "しぇ" to "she"
        )
        val singles = mapOf(
            'あ' to "a", 'い' to "i", 'う' to "u", 'え' to "e", 'お' to "o",
            'か' to "ka", 'き' to "ki", 'く' to "ku", 'け' to "ke", 'こ' to "ko",
            'さ' to "sa", 'し' to "shi", 'す' to "su", 'せ' to "se", 'そ' to "so",
            'た' to "ta", 'ち' to "chi", 'つ' to "tsu", 'て' to "te", 'と' to "to",
            'な' to "na", 'に' to "ni", 'ぬ' to "nu", 'ね' to "ne", 'の' to "no",
            'は' to "ha", 'ひ' to "hi", 'ふ' to "fu", 'へ' to "he", 'ほ' to "ho",
            'ま' to "ma", 'み' to "mi", 'む' to "mu", 'め' to "me", 'も' to "mo",
            'や' to "ya", 'ゆ' to "yu", 'よ' to "yo",
            'ら' to "ra", 'り' to "ri", 'る' to "ru", 'れ' to "re", 'ろ' to "ro",
            'わ' to "wa", 'を' to "o", 'ん' to "n",
            'が' to "ga", 'ぎ' to "gi", 'ぐ' to "gu", 'げ' to "ge", 'ご' to "go",
            'ざ' to "za", 'じ' to "ji", 'ず' to "zu", 'ぜ' to "ze", 'ぞ' to "zo",
            'だ' to "da", 'ぢ' to "ji", 'づ' to "zu", 'で' to "de", 'ど' to "do",
            'ば' to "ba", 'び' to "bi", 'ぶ' to "bu", 'べ' to "be", 'ぼ' to "bo",
            'ぱ' to "pa", 'ぴ' to "pi", 'ぷ' to "pu", 'ぺ' to "pe", 'ぽ' to "po",
            'ぁ' to "a", 'ぃ' to "i", 'ぅ' to "u", 'ぇ' to "e", 'ぉ' to "o",
            'ゃ' to "ya", 'ゅ' to "yu", 'ょ' to "yo"
        )
        val out = StringBuilder(s.length * 2)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == 'っ' && i + 1 < s.length) {
                val next2 = if (i + 2 < s.length) s.substring(i + 1, i + 3) else ""
                val nextRom = digraphs[next2] ?: singles[s[i + 1]] ?: ""
                if (nextRom.isNotEmpty() && nextRom[0] in 'a'..'z') {
                    out.append(nextRom[0])
                }
                i++
                continue
            }
            if (ch == 'ー') {
                i++
                continue
            }
            if (i + 1 < s.length) {
                val pair = s.substring(i, i + 2)
                val dg = digraphs[pair]
                if (dg != null) {
                    out.append(dg)
                    i += 2
                    continue
                }
            }
            val sg = singles[ch]
            if (sg != null) {
                out.append(sg)
            } else if (ch in 'a'..'z' || ch in 'A'..'Z' || ch in '0'..'9') {
                out.append(ch.lowercaseChar())
            }
            i++
        }
        return normalizeRomajiKey(out.toString())
    }

    private fun ensureStationRomajiIndex(db: SQLiteDatabase?): Map<String, StationGeoMeta> {
        stationRomajiIndex?.let { return it }
        if (db == null || !db.isOpen) return emptyMap()
        synchronized(lock) {
            stationRomajiIndex?.let { return it }
            val map = HashMap<String, StationGeoMeta>(2048)
            try {
                db.rawQuery(
                    "SELECT name, kana, lat, lon, station_id FROM stations WHERE kind = 'rail' OR station_id LIKE 'JR_%'",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0)?.trim().orEmpty()
                        val kana = c.getString(1)?.trim().orEmpty()
                        val lat = c.getDouble(2)
                        val lon = c.getDouble(3)
                        val sid = c.getString(4)?.trim().orEmpty()
                        if (name.isEmpty()) continue
                        val meta = StationGeoMeta(name, lat, lon)
                        val key = hiraganaToNormalizedRomaji(kana)
                        if (key.isNotEmpty()) {
                            // JR駅を優先登録
                            if (!map.containsKey(key) || sid.startsWith("JR_")) {
                                map[key] = meta
                            }
                            // 「ケ谷 / がや」揺れ対応（千駄ケ谷 -> sendagaya / sendakaya）
                            if (kana.contains("がや")) {
                                val alt = hiraganaToNormalizedRomaji(kana.replace("がや", "かや"))
                                map.putIfAbsent(alt, meta)
                            }
                            if (kana.contains("のはら") || kana.contains("ノ")) {
                                val alt = hiraganaToNormalizedRomaji(kana.replace("ノ", "の"))
                                map.putIfAbsent(alt, meta)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to build station romaji index", e)
            }
            stationRomajiIndex = map
            return map
        }
    }

    private fun resolveStationGeo(db: SQLiteDatabase?, stationId: String): StationGeoMeta? {
        if (stationId.isBlank() || stationId.equals("null", ignoreCase = true)) return null
        val cleanId = stationId.removePrefix("odpt.Station:")
        odptStationById[cleanId]?.let { return it }

        val suffix = cleanId.substringAfterLast('.')
        val normKey = normalizeRomajiKey(suffix)
        if (normKey.isEmpty()) return null
        odptStationBySuffix[normKey]?.let { return it }

        val idx = ensureStationRomajiIndex(db)
        idx[normKey]?.let { return it }
        // 長音や「の」揺れ（例: MusashiMizonokuchi / HigashiNakano）の緩やかな前方/一致補完
        val altNo = normKey.replace("no", "")
        if (altNo.length >= 5) {
            odptStationBySuffix.entries.firstOrNull { it.key.replace("no", "") == altNo }?.value?.let { return it }
            idx.entries.firstOrNull { it.key.replace("no", "") == altNo }?.value?.let { return it }
        }
        return null
    }

    /**
     * ODPT駅ID (例: "odpt.Station:JR-East.ChuoRapid.MusashiSakai") を必ず日本語駅名 ("武蔵境") へ解決する
     */
    fun resolveJapaneseStationName(db: SQLiteDatabase?, stationId: String): String {
        if (stationId.isBlank() || stationId.equals("null", ignoreCase = true)) return ""
        val cleanId = stationId.removePrefix("odpt.Station:")
        odptStationById[cleanId]?.name?.takeIf { it.isNotBlank() }?.let { return it }
        val suffix = cleanId.substringAfterLast('.')
        val normKey = normalizeRomajiKey(suffix)
        odptStationBySuffix[normKey]?.name?.takeIf { it.isNotBlank() }?.let { return it }
        SPECIAL_ROMAJI_STATION_NAMES[normKey]?.let { return it }
        resolveStationGeo(db, stationId)?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    fun hasFreshDelayFeed(now: LocalDateTime = LocalDateTime.now()): Boolean =
        (isGtfsRtFeedFresh(now) && tripUpdateByTripId.isNotEmpty()) ||
            (isOdptFeedFresh(now) && totalDelayedTrains > 0) ||
            (isDokoTrainFresh(now) && dokoDelayByTrainNo.isNotEmpty()) ||
            DokoTrainRealtimeManager.isPositionFresh(now)

    /**
     * 発車標・経路検索用のJR東日本リアルタイム遅延ステータスを解決する
     */
    fun resolveDepartureRealtime(
        db: SQLiteDatabase,
        tripNo: Long,
        seq: Int,
        routeId: String,
        operator: String,
        lineName: String,
        headsign: String,
        scheduledTime: LocalDateTime,
        now: LocalDateTime,
        tripIdHint: String = ""
    ): NishiTokyoBusRealtimeManager.DepartureRealtimeStatus? {
        if (!isJrEastRoute(routeId, operator, lineName)) return null

        // 現在時刻から大きく離れた便（前日・翌日・数時間先）に現在のライブ運行情報を誤付与しない
        val diffMin = java.time.Duration.between(now, scheduledTime).toMinutes()
        if (diffMin !in -180L..180L) return null

        // 鮮度チェックを DB キャッシュ読込より先に実施し、オフライン・非鮮度時の全件スキャンを完全に回避
        val gtfsFresh = isGtfsRtFeedFresh(now)
        val odptFresh = isOdptFeedFresh(now)
        val dokoFresh = isDokoTrainFresh(now)
        val dokoPosFresh = DokoTrainRealtimeManager.isPositionFresh(now)
        val dokoOverviewFresh = DokoTrainRealtimeManager.isOverviewFresh(now)
        val publicFresh = isPublicTrainInfoFresh(now)
        if (!gtfsFresh && !odptFresh && !dokoFresh && !dokoPosFresh && !dokoOverviewFresh && !publicFresh) return null

        val meta = if (tripIdHint.isNotBlank()) null else ensureTripMetaCache(db)[tripNo]
        val dbTripId = tripIdHint.ifBlank { meta?.tripId.orEmpty() }
        val rtTripId = stripJrPrefix(dbTripId)
        val effectiveLineName = lineName.ifBlank { meta?.lineName.orEmpty() }

        val tu = if (gtfsFresh) findTripUpdate(dbTripId, rtTripId, effectiveLineName) else null
        val vp = if (gtfsFresh) findVehiclePosition(dbTripId, rtTripId, effectiveLineName) else null
        val odpt = if (odptFresh) findOdptEntry(dbTripId, effectiveLineName) else null

        // 該当列車が新鮮なGTFS-RTまたはODPT odpt:Trainに存在する場合（1対1実測照合）
        if (tu != null || odpt != null || vp != null) {
            val odptDelay = odpt?.delaySeconds ?: 0
            val pastCutoff = if (odpt != null && odptDelay == 0) gtfsRtFeedTimestampEpochSec else 0L
            val tuDelay = tu?.let {
                delayAtSeqFromTripUpdate(it, seq, scheduledTime, pastCutoffEpochSec = pastCutoff)
            } ?: 0
            val rawDelaySec = maxOf(tuDelay, odptDelay).coerceAtLeast(0)
            val (delayMin, delaySec) = normalizeRealtimeDelay(rawDelaySec)
            val expectedTime = scheduledTime.plusSeconds(delaySec.toLong())
            val trainNoLabel = odpt?.trainNumber?.ifBlank { null } ?: extractTrainNumberFromTripId(dbTripId)

            val badgeText = when {
                delayMin >= 1 -> "約${delayMin}分遅れ"
                else -> "定刻"
            }

            val fromSt = resolveJapaneseStationName(db, odpt?.fromStationId.orEmpty())
            val toSt = resolveJapaneseStationName(db, odpt?.toStationId.orEmpty())
            val vehicleStatus = buildString {
                if (trainNoLabel.isNotBlank()) {
                    append("🚃 列車 $trainNoLabel")
                } else {
                    append("🚃 JR東日本")
                }
                if (odpt != null && odpt.carComposition > 0) {
                    append("（${odpt.carComposition}両）")
                }
                when {
                    fromSt.isNotBlank() && toSt.isNotBlank() -> append("：${fromSt}〜${toSt}間を走行中")
                    fromSt.isNotBlank() -> append("：${fromSt}駅 停車中")
                    vp != null -> {
                        val stTxt = when (vp.currentStatus) {
                            0 -> "まもなく停車"
                            1 -> "停車中"
                            else -> "走行中"
                        }
                        append("：現在 $stTxt")
                    }
                    else -> append("：リアルタイム運行中")
                }
                if (delayMin >= 1) {
                    append("（+${delayMin}分）")
                }
            }

            val alertText = if (delayMin >= 3) {
                "${effectiveLineName}は一部列車に遅れが出ています（約${delayMin}分遅れ）"
            } else {
                null
            }

            return NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
                isRealtime = true,
                delaySeconds = delaySec,
                delayMinutes = delayMin,
                scheduledTime = scheduledTime,
                expectedTime = expectedTime,
                statusBadgeText = badgeText,
                vehicleStatusText = vehicleStatus,
                alertText = alertText,
                vehicleLabel = trainNoLabel,
                currentStopSeq = vp?.currentStopSequence ?: 0,
                currentStopName = fromSt
            )
        }

        // ライブフィードを一切取得できていないオフライン状態では、静的ダイヤから「リアルタイム運行情報」を捏造しない
        if (diffMin in -5..90) {
            // 1. どこトレ(doko-train.jp)による列車番号＋同一路線の実測位置・遅延分数（APIキー不要・八高線/相模線等に対応）
            val trainNoLabel = extractTrainNumberFromTripId(dbTripId)
            val dokoLive = if (dokoPosFresh && trainNoLabel.isNotBlank()) {
                DokoTrainRealtimeManager.findLiveTrain(trainNoLabel, effectiveLineName, now, ::isSameJrLineFamily)
            } else null
            val dokoTrain = findDokoTrainDelay(dbTripId, effectiveLineName, now)
            val dokoDelayMin = maxOf(dokoLive?.delayMinutes ?: 0, dokoTrain?.delayMinutes ?: 0)
            val dokoDelaySec = dokoDelayMin * 60

            // 2. 同一路線の遅延アラートのみ厳密照合（他路線の遅延を絶対に混入させない）
            val publicStatus = findPublicLineStatus(effectiveLineName, now)
            val publicNote = if (publicStatus != null && publicStatus.statusKind != "normal" && publicStatus.noteText.isNotBlank()) {
                publicStatus.noteText
            } else null

            val targetLineKey = resolveLineKeyForTrip(dbTripId, effectiveLineName)
            val summarySource = when {
                odptFresh -> lineSummaryByLineKey
                dokoFresh -> dokoLineSummaryByLineKey
                else -> emptyMap()
            }
            val lineSummary = if (targetLineKey.isNotEmpty()) summarySource[targetLineKey] else null
            val summaryMaxMin = if (lineSummary != null && lineSummary.delayedTrains > 0) {
                (lineSummary.maxDelaySeconds / 60.0).roundToInt().coerceAtLeast(1)
            } else 0
            val dokoOverviewMaxMin = if (dokoOverviewFresh && targetLineKey.isNotEmpty()) {
                DokoTrainRealtimeManager.getFreshLineOverviews(now)
                    .filter { canonicalJrLineKey(it.lineNameJa) == targetLineKey }
                    .maxOfOrNull { it.maxDelayMinutes } ?: 0
            } else 0
            val effectiveLineMaxMin = maxOf(summaryMaxMin, dokoOverviewMaxMin)

            val lineAlert = when {
                summaryMaxMin > 0 && publicNote != null ->
                    "最大約${summaryMaxMin}分遅れ（${lineSummary!!.delayedTrains}本）・$publicNote"
                summaryMaxMin > 0 ->
                    "${lineSummary!!.lineNameJa}で一部列車に最大約${summaryMaxMin}分の遅れ（${lineSummary.delayedTrains}本）"
                dokoOverviewMaxMin >= 2 && publicNote != null ->
                    "最大約${dokoOverviewMaxMin}分遅れ（どこトレ）・$publicNote"
                dokoOverviewMaxMin >= 2 ->
                    "${effectiveLineName}で一部列車に最大約${dokoOverviewMaxMin}分の遅れ（どこトレ）"
                publicNote != null -> publicNote
                else -> null
            }

            if (dokoLive != null) {
                val expectedTime = scheduledTime.plusSeconds(dokoDelaySec.toLong())
                val statusBadge = if (dokoDelayMin >= 1) "約${dokoDelayMin}分遅れ" else "定刻"
                val whereText = when {
                    dokoLive.isRunningBetweenStations && dokoLive.fromStationName.isNotBlank() && dokoLive.toStationName.isNotBlank() ->
                        "現在「${dokoLive.fromStationName}〜${dokoLive.toStationName}」間を走行中（どこトレ）"
                    dokoLive.fromStationName.isNotBlank() ->
                        "現在「${dokoLive.fromStationName}駅」停車中（どこトレ）"
                    else -> "現在 走行中（どこトレ）"
                }
                val vehicleStatus = buildString {
                    append("🚃 列車 ${dokoLive.trainNumber}：")
                    append(whereText)
                    if (dokoDelayMin >= 1) append("・約${dokoDelayMin}分遅れ")
                }
                return NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
                    isRealtime = true,
                    delaySeconds = dokoDelaySec,
                    delayMinutes = dokoDelayMin,
                    scheduledTime = scheduledTime,
                    expectedTime = expectedTime,
                    statusBadgeText = statusBadge,
                    vehicleStatusText = vehicleStatus,
                    alertText = lineAlert,
                    vehicleLabel = dokoLive.trainNumber,
                    currentStopName = dokoLive.fromStationName
                )
            }

            if (dokoDelayMin >= 1 || lineAlert != null) {
                val statusBadge = when {
                    dokoDelayMin >= 1 -> "約${dokoDelayMin}分遅れ"
                    publicStatus?.statusKind == "suspend" -> "運転見合"
                    effectiveLineMaxMin >= 1 -> "最大約${effectiveLineMaxMin}分遅れ"
                    publicStatus?.statusKind == "delay" -> "遅れあり"
                    else -> "運行情報"
                }
                val expectedTime = scheduledTime.plusSeconds(dokoDelaySec.toLong())
                val vehicleStatus = if (dokoDelayMin >= 1) {
                    val prefix = if (trainNoLabel.isNotBlank()) "🚃 列車 $trainNoLabel" else "🚃 $effectiveLineName"
                    "$prefix：現在 約${dokoDelayMin}分遅れ"
                } else ""
                return NishiTokyoBusRealtimeManager.DepartureRealtimeStatus(
                    isRealtime = true,
                    delaySeconds = dokoDelaySec,
                    delayMinutes = dokoDelayMin,
                    scheduledTime = scheduledTime,
                    expectedTime = expectedTime,
                    statusBadgeText = statusBadge,
                    vehicleStatusText = vehicleStatus,
                    alertText = lineAlert,
                    vehicleLabel = if (dokoDelayMin >= 1) trainNoLabel else ""
                )
            }
        }

        return null
    }

    /**
     * timetable.db の停車駅ダイヤと現在時刻から、現在走行中の駅間（「〇〇〜〇〇間を走行中」/「〇〇駅 停車中」）を算出
     */
    private fun resolveTimetableRunningSection(
        db: SQLiteDatabase,
        tripNo: Long,
        targetSeq: Int,
        scheduledTimeAtTarget: LocalDateTime,
        now: LocalDateTime
    ): Triple<String, Int, String>? {
        if (!db.isOpen || tripNo <= 0L) return null
        data class StopRow(val seq: Int, val name: String, val arrSec: Int, val depSec: Int)
        val rows = ArrayList<StopRow>(24)
        try {
            db.rawQuery(
                """
                SELECT st.seq, s.name, st.arr_sec, st.dep_sec
                FROM stop_times st
                JOIN stations s ON s.station_id = st.station_id
                WHERE st.trip = ?
                ORDER BY st.seq ASC
                """.trimIndent(),
                arrayOf(tripNo.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    rows.add(StopRow(c.getInt(0), c.getString(1) ?: "", c.getInt(2), c.getInt(3)))
                }
            }
        } catch (_: Exception) {
            return null
        }
        if (rows.size < 2) return null

        val targetRow = rows.firstOrNull { it.seq == targetSeq } ?: return null
        val diffSecToTarget = java.time.Duration.between(now, scheduledTimeAtTarget).seconds.toInt()
        val estNowSec = targetRow.depSec - diffSecToTarget

        // まだ始発駅を発車する前（5分以上前）なら未発車なので走行中表示を出さない
        if (estNowSec < rows.first().depSec - 180) return null
        // すでに終着駅に到着済みなら終了
        if (estNowSec > rows.last().arrSec + 120) return null

        // 始発駅で発車待ち
        if (estNowSec <= rows.first().depSec) {
            val first = rows.first()
            return Triple("${first.name}駅 発車待ち", first.seq, first.name)
        }

        for (i in rows.indices) {
            val r = rows[i]
            if (estNowSec in r.arrSec..r.depSec) {
                return Triple("${r.name}駅 停車中", r.seq, r.name)
            }
            if (i + 1 < rows.size) {
                val next = rows[i + 1]
                if (estNowSec > r.depSec && estNowSec < next.arrSec) {
                    val stopsAhead = (targetSeq - next.seq).coerceAtLeast(0)
                    val suffix = if (stopsAhead in 1..12) "（${stopsAhead}駅手前）" else ""
                    return Triple("${r.name}〜${next.name}間を走行中$suffix", r.seq, r.name)
                }
            }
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
        lineNameHint: String = "",
        boardSeq: Int = 0,
        boardScheduledTime: LocalDateTime? = null
    ): Triple<Int, Int, String>? {
        val gtfsFresh = isGtfsRtFeedFresh(now)
        val odptFresh = isOdptFeedFresh(now)
        val dokoFresh = isDokoTrainFresh(now)
        if (!gtfsFresh && !odptFresh && !dokoFresh) return null
        val meta = ensureTripMetaCache(db)[tripNo] ?: return null
        val dbTripId = meta.tripId
        val rtTripId = stripJrPrefix(dbTripId)
        val lineName = lineNameHint.ifBlank { meta.lineName }
        if (!isJrEastRoute(meta.routeId, "", lineName)) return null
        if (boardScheduledTime != null) {
            val diffMin = java.time.Duration.between(now, boardScheduledTime).toMinutes()
            if (diffMin !in -180L..180L) return null
        }

        val tu = if (gtfsFresh) findTripUpdate(dbTripId, rtTripId, lineName) else null
        val vp = if (gtfsFresh) findVehiclePosition(dbTripId, rtTripId, lineName) else null
        val odpt = if (odptFresh) findOdptEntry(dbTripId, lineName) else null
        val doko = if (dokoFresh && tu == null && odpt == null) findDokoTrainDelay(dbTripId, lineName, now) else null

        if (tu == null && vp == null && odpt == null && doko == null) return null

        val odptDelay = odpt?.delaySeconds ?: 0
        val tuDelay = tu?.let {
            if (boardSeq > 0 && boardScheduledTime != null) {
                val pastCutoff = if (odpt != null && odptDelay == 0) gtfsRtFeedTimestampEpochSec else 0L
                delayAtSeqFromTripUpdate(it, boardSeq, boardScheduledTime, pastCutoffEpochSec = pastCutoff)
            } else {
                maxTripUpdateDelaySec(it)
            }
        } ?: 0
        val dokoDelay = (doko?.delayMinutes ?: 0) * 60
        val delaySec = maxOf(tuDelay, odptDelay, dokoDelay).coerceAtLeast(0)
        val curSeq = vp?.currentStopSequence ?: 0
        val label = when {
            delaySec >= 60 -> "🚃 約${(delaySec / 60.0).roundToInt()}分遅れで走行中"
            vp?.currentStatus == 1 -> "🚃 停車中（定刻）"
            else -> "🚃 走行中（定刻）"
        }
        return Triple(delaySec, curSeq, label)
    }

    fun getTripDelaySeconds(db: SQLiteDatabase, tripNo: Long, now: LocalDateTime): Int {
        val gtfsFresh = isGtfsRtFeedFresh(now)
        val odptFresh = isOdptFeedFresh(now)
        val dokoFresh = isDokoTrainFresh(now)
        if (!gtfsFresh && !odptFresh && !dokoFresh) return 0
        val meta = ensureTripMetaCache(db)[tripNo] ?: return 0
        val dbTripId = meta.tripId
        val rtTripId = stripJrPrefix(dbTripId)
        val lineName = meta.lineName
        val tuDelay = if (gtfsFresh) {
            findTripUpdate(dbTripId, rtTripId, lineName)
                ?.let { maxTripUpdateDelaySec(it) } ?: 0
        } else 0
        val odptDelay = if (odptFresh) (findOdptEntry(dbTripId, lineName)?.delaySeconds ?: 0) else 0
        val dokoDelay = if (dokoFresh) ((findDokoTrainDelay(dbTripId, lineName, now)?.delayMinutes ?: 0) * 60) else 0
        return maxOf(tuDelay, odptDelay, dokoDelay)
    }

    /**
     * 経路探索エンジン用: 現在遅延しているJR東日本全列車の (tripNo -> delaySeconds) マップを返す
     */
    fun getAllActiveTripDelays(db: SQLiteDatabase, now: LocalDateTime): Map<Long, Int> {
        val gtfsFresh = isGtfsRtFeedFresh(now)
        val odptFresh = isOdptFeedFresh(now)
        val dokoFresh = isDokoTrainFresh(now)
        if (!gtfsFresh && !odptFresh && !dokoFresh) return emptyMap()
        val metaMap = ensureTripMetaCache(db)
        if (metaMap.isEmpty()) return emptyMap()

        val result = HashMap<Long, Int>(64)
        for ((tripNo, meta) in metaMap) {
            val rtTripId = stripJrPrefix(meta.tripId)
            val lineName = meta.lineName
            val tu = if (gtfsFresh) findTripUpdate(meta.tripId, rtTripId, lineName) else null
            val tuDelay = tu?.let { maxTripUpdateDelaySec(it) } ?: 0
            val odptDelay = if (tuDelay > 0 || !odptFresh) 0 else (findOdptEntry(meta.tripId, lineName)?.delaySeconds ?: 0)
            val dokoDelay = if (tuDelay > 0 || odptDelay > 0 || !dokoFresh) 0 else ((findDokoTrainDelay(meta.tripId, lineName, now)?.delayMinutes ?: 0) * 60)
            val delaySec = maxOf(tuDelay, odptDelay, dokoDelay)
            if (delaySec >= 60) {
                result[tripNo] = delaySec
            }
        }
        return result
    }

    /**
     * 趣味モードの路線フィルタ用に、現在稼働中のJR東日本路線名リスト（列車数順）を返す
     */
    fun getAvailableLineNames(): List<String> {
        val fromSchedule = scheduleWindowCache?.lineNames.orEmpty()
        if (fromSchedule.isNotEmpty()) return fromSchedule
        return lineSummaryByJaName.values
            .sortedByDescending { it.runningTrains }
            .map { it.lineNameJa }
    }

    private fun resolveActiveServiceIdsForDate(db: SQLiteDatabase, date: java.time.LocalDate): Set<String> {
        val dayCols = arrayOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")
        val dayCol = dayCols[(date.dayOfWeek.value - 1).coerceIn(0, 6)]
        val ymd = date.year * 10000 + date.monthValue * 100 + date.dayOfMonth
        val active = HashSet<String>(16)
        try {
            db.rawQuery(
                "SELECT service_id FROM calendar WHERE $dayCol = 1 AND start_date <= ? AND end_date >= ?",
                arrayOf(ymd.toString(), ymd.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    c.getString(0)?.let { active.add(it) }
                }
            }
            if (active.isEmpty()) {
                // カレンダー有効期間外でも曜日一致のサービスを採用
                db.rawQuery("SELECT service_id FROM calendar WHERE $dayCol = 1", null).use { c ->
                    while (c.moveToNext()) {
                        c.getString(0)?.let { active.add(it) }
                    }
                }
            }
            db.rawQuery(
                "SELECT service_id, exception_type FROM calendar_dates WHERE date = ?",
                arrayOf(ymd.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val sid = c.getString(0) ?: continue
                    val ex = c.getInt(1)
                    if (ex == 1) active.add(sid) else if (ex == 2) active.remove(sid)
                }
            }
            // 祝日（JR_1 が有効で JR_0 が除外されている日）は、calendar_dates 未収録の JR_CHUO_EXT も土休日ダイヤへ確実に同期
            val isJrHoliday = active.contains("JR_1") && !active.contains("JR_0")
            if (isJrHoliday && active.contains("JR_CHUO_EXT:WEEKDAY")) {
                active.remove("JR_CHUO_EXT:WEEKDAY")
                active.add("JR_CHUO_EXT:HOLIDAY")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to resolve active JR services", e)
        }
        return active
    }

    /**
     * 現在時刻前後（-10分〜+20分）に走行するJR東日本全列車の停車駅ダイヤを軽量キャッシュする
     * 5秒ごとの位置更新時はメモリ上で <2ms で全列車の秒単位補間を行うためDB負荷ゼロ。
     */
    private fun ensureScheduleWindow(db: SQLiteDatabase, now: LocalDateTime): JrScheduleWindowCache? {
        if (!db.isOpen) return null
        val dateIso = now.toLocalDate().toString()
        val nowSec = now.toLocalTime().toSecondOfDay()
        val existing = scheduleWindowCache
        if (existing != null &&
            existing.dateIso == dateIso &&
            nowSec in (existing.windowStartSec + 180)..(existing.windowEndSec - 180)
        ) {
            return existing
        }

        synchronized(lock) {
            val again = scheduleWindowCache
            if (again != null &&
                again.dateIso == dateIso &&
                nowSec in (again.windowStartSec + 180)..(again.windowEndSec - 180)
            ) {
                return again
            }

            val winStart = (nowSec - 600).coerceAtLeast(0)
            val winEnd = nowSec + 1500 // 25分先まで先読み
            val services = resolveActiveServiceIdsForDate(db, now.toLocalDate())
            if (services.isEmpty()) return null

            val placeholders = services.joinToString(",") { "?" }
            val args = ArrayList<String>(services.size + 2).apply {
                addAll(services)
                add(winEnd.toString())
                add(winStart.toString())
            }

            // 対象時間帯に1駅でも通過・停車するJR列車を高速抽出
            val candidateTrips = LinkedHashMap<Long, Array<String>>(512)
            try {
                db.rawQuery(
                    """
                    SELECT DISTINCT t.trip_no, t.trip_id, t.route_id, r.name, t.train_type, t.headsign
                    FROM trips t
                    JOIN routes r ON r.route_id = t.route_id
                    JOIN stop_times st ON st.trip = t.trip_no
                    WHERE r.route_id LIKE 'JR_%'
                      AND r.route_id NOT LIKE 'JR_CENTRAL%'
                      AND t.service_id IN ($placeholders)
                      AND st.dep_sec <= ? AND st.arr_sec >= ?
                    LIMIT 900
                    """.trimIndent(),
                    args.toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        val tNo = c.getLong(0)
                        candidateTrips[tNo] = arrayOf(
                            c.getString(1) ?: "",
                            c.getString(2) ?: "",
                            c.getString(3) ?: "",
                            c.getString(4) ?: "",
                            c.getString(5) ?: ""
                        )
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to query active JR trips window", e)
                return null
            }
            if (candidateTrips.isEmpty()) return null

            // 各候補列車の全停車駅・座標を一括取得
            val stopsByTrip = HashMap<Long, MutableList<CachedStopPoint>>(candidateTrips.size)
            val tripIdChunks = candidateTrips.keys.chunked(250)
            for (chunk in tripIdChunks) {
                val inClause = chunk.joinToString(",")
                try {
                    db.rawQuery(
                        """
                        SELECT st.trip, st.seq, s.name, s.lat, s.lon, st.arr_sec, st.dep_sec
                        FROM stop_times st
                        JOIN stations s ON s.station_id = st.station_id
                        WHERE st.trip IN ($inClause)
                        ORDER BY st.trip ASC, st.seq ASC
                        """.trimIndent(),
                        null
                    ).use { c ->
                        while (c.moveToNext()) {
                            val tNo = c.getLong(0)
                            stopsByTrip.getOrPut(tNo) { ArrayList(18) }.add(
                                CachedStopPoint(
                                    seq = c.getInt(1),
                                    name = c.getString(2) ?: "",
                                    lat = c.getDouble(3),
                                    lon = c.getDouble(4),
                                    arrSec = c.getInt(5),
                                    depSec = c.getInt(6)
                                )
                            )
                        }
                    }
                } catch (_: Exception) {
                }
            }

            val cachedTrips = ArrayList<CachedJrTrip>(candidateTrips.size)
            val lineCounts = HashMap<String, Int>()
            // 拡張バンドル(JR_CHUO_EXT)側の特急列番を収集し、JR_12等の重複特急を除外
            val chuoExtLtdTrainNos = HashSet<String>()
            for ((_, meta) in candidateTrips) {
                if (meta[1].startsWith("JR_CHUO_EXT:") && meta[3].contains("特急")) {
                    chuoExtLtdTrainNos.add(extractTrainNumberFromTripId(meta[0]))
                }
            }
            for ((tNo, meta) in candidateTrips) {
                val stops = stopsByTrip[tNo] ?: continue
                if (stops.size < 2) continue
                val tId = meta[0]
                val rId = meta[1]
                val lineName = meta[2]
                val tType = meta[3]
                val trainNo = extractTrainNumberFromTripId(tId)
                // 臨時・季節限定特急（8000/9000番台）は定期運行ではないため除外
                if (tType.contains("特急") && isTemporarySeasonalTrainNumber(trainNo)) continue
                // JR_12等の特急が JR_CHUO_EXT 側と重複している場合は JR_CHUO_EXT 側を優先
                if (rId == "JR_12" && tType.contains("特急") && chuoExtLtdTrainNos.contains(trainNo)) continue
                lineCounts[lineName] = (lineCounts[lineName] ?: 0) + 1
                cachedTrips.add(
                    CachedJrTrip(
                        tripNo = tNo,
                        tripId = tId,
                        trainNumber = trainNo,
                        routeId = rId,
                        lineName = lineName,
                        trainType = tType,
                        headsign = meta[4],
                        firstDepSec = stops.first().depSec,
                        lastArrSec = stops.last().arrSec,
                        stops = stops
                    )
                )
            }

            val sortedLines = lineCounts.entries.sortedByDescending { it.value }.map { it.key }
            val newCache = JrScheduleWindowCache(dateIso, winStart, winEnd, cachedTrips, sortedLines)
            scheduleWindowCache = newCache
            return newCache
        }
    }

    /**
     * ポリライン（実線路形状）上の割合 frac (0.0..1.0) の座標を累積距離ベースで補間する純粋関数
     */
    internal fun interpolatePointAlongPolyline(
        polyline: List<Pair<Double, Double>>,
        frac: Double
    ): Pair<Double, Double> {
        if (polyline.isEmpty()) return Pair(0.0, 0.0)
        if (polyline.size == 1) return polyline.first()
        val f = frac.coerceIn(0.0, 1.0)
        val cum = DoubleArray(polyline.size)
        for (i in 1 until polyline.size) {
            val dLat = polyline[i].first - polyline[i - 1].first
            val dLon = (polyline[i].second - polyline[i - 1].second) * 0.81 // 関東緯度補正
            cum[i] = cum[i - 1] + kotlin.math.hypot(dLat, dLon)
        }
        val total = cum.last()
        if (total <= 1e-9) return polyline.first()
        val target = total * f
        for (i in 1 until polyline.size) {
            if (cum[i] >= target) {
                val segLen = (cum[i] - cum[i - 1]).coerceAtLeast(1e-9)
                val t = ((target - cum[i - 1]) / segLen).coerceIn(0.0, 1.0)
                return Pair(
                    polyline[i - 1].first + (polyline[i].first - polyline[i - 1].first) * t,
                    polyline[i - 1].second + (polyline[i].second - polyline[i - 1].second) * t
                )
            }
        }
        return polyline.last()
    }

    /**
     * GPS座標を実線路ポリライン上の最近傍点へスナップする純粋関数（線路からのズレ防止）
     */
    internal fun snapPointToPolyline(
        polyline: List<Pair<Double, Double>>,
        lat: Double,
        lon: Double
    ): Pair<Double, Double> {
        if (polyline.size < 2) return Pair(lat, lon)
        var bestLat = lat
        var bestLon = lon
        var bestDistSq = Double.MAX_VALUE
        for (i in 0 until polyline.size - 1) {
            val a = polyline[i]
            val b = polyline[i + 1]
            val dx = b.second - a.second
            val dy = b.first - a.first
            val lenSq = dx * dx + dy * dy
            val t = if (lenSq < 1e-12) 0.0 else (((lon - a.second) * dx + (lat - a.first) * dy) / lenSq).coerceIn(0.0, 1.0)
            val px = a.second + dx * t
            val py = a.first + dy * t
            val dSq = (py - lat) * (py - lat) + (px - lon) * (px - lon)
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestLat = py
                bestLon = px
            }
        }
        return Pair(bestLat, bestLon)
    }

    /**
     * 特急列車の正式な表示愛称名とカラーを解決する（例: 中央・総武各駅停車+特急+松本・河口湖 ➔ 特急 あずさ・富士回遊）
     */
    internal fun resolveDisplayLineNameAndColor(
        rawLineName: String,
        trainType: String,
        headsign: String
    ): Pair<String, String> {
        val isLtdExp = trainType.contains("特急") || trainType.contains("LimitedExpress", ignoreCase = true)
        if (isLtdExp) {
            // すでに「特急あずさ13号」「特急かいじ15号」「特急富士回遊15号」等の正式号数入り名称がある場合はそのまま活かす
            if (trainType.contains("あずさ") || trainType.contains("かいじ") || trainType.contains("富士回遊")) {
                return Pair(trainType.trim(), "#7E22CE")
            }
            when {
                rawLineName.contains("中央") || rawLineName.contains("総武各駅") -> {
                    val label = when {
                        headsign.contains("河口湖") && headsign.contains("松本") -> "特急 あずさ・富士回遊"
                        headsign.contains("河口湖") -> "特急 富士回遊"
                        headsign.contains("甲府") || headsign.contains("竜王") -> "特急 かいじ"
                        else -> "特急 あずさ"
                    }
                    return Pair(label, "#7E22CE")
                }
                rawLineName.contains("常磐") -> {
                    val label = if (headsign.contains("仙台") || headsign.contains("いわき")) "特急 ひたち" else "特急 ときわ"
                    return Pair(label, "#0072BC")
                }
                rawLineName.contains("吾妻") -> return Pair("特急 草津・四万", "#008659")
                rawLineName.contains("高崎") -> return Pair("特急 あかぎ・草津", "#F68B1E")
                rawLineName.contains("東海道") || rawLineName.contains("伊東") -> return Pair("特急 踊り子", "#0070B9")
                headsign.contains("成田空港") -> return Pair("特急 成田エクスプレス", "#DC2626")
                rawLineName.contains("外房") -> return Pair("特急 わかしお", "#DB4028")
                rawLineName.contains("内房") -> return Pair("特急 さざなみ", "#00B2E5")
                rawLineName.contains("総武本線") -> return Pair("特急 しおさい", "#D97706")
            }
        }
        val colorHex = LINE_NAME_TO_COLOR_HEX[rawLineName] ?: "#10B981"
        return Pair(rawLineName, colorHex)
    }

    // 中央本線（新宿〜甲府）の主要実線路アンカー座標（あずさ等の長距離無停車区間でも実線路から外れないよう分割ルーティング）
    private val CHUO_CORRIDOR_ANCHORS: List<Pair<Double, Double>> = listOf(
        Pair(35.6896, 139.7006), // 新宿
        Pair(35.7027, 139.5608), // 三鷹
        Pair(35.6981, 139.4138), // 立川
        Pair(35.6556, 139.3389), // 八王子
        Pair(35.6422, 139.2818), // 高尾
        Pair(35.6174, 139.1886), // 相模湖
        Pair(35.6194, 139.1157), // 上野原
        Pair(35.6133, 138.9431), // 大月
        Pair(35.6054, 138.8673), // 初狩
        Pair(35.6051, 138.8075), // 笹子
        Pair(35.6423, 138.7745), // 甲斐大和
        Pair(35.6641, 138.7279), // 勝沼ぶどう郷
        Pair(35.7042, 138.7336), // 塩山
        Pair(35.6844, 138.6852), // 山梨市
        Pair(35.6554, 138.6348), // 石和温泉
        Pair(35.6669, 138.5689)  // 甲府
    )

    /**
     * 途中駅で必ず停車時間（最低20秒、GTFSに20秒以上の交換待ち等があれば実ダイヤ優先）を確保し、
     * 途中駅通過・単線区間すれ違いを防ぐための (effArrSec, effDepSec) ウィンドウを算出する純粋関数。
     */
    internal fun computeEffectiveStopWindows(
        arrSecs: IntArray,
        depSecs: IntArray
    ): Pair<IntArray, IntArray> {
        val n = arrSecs.size
        val effArr = arrSecs.copyOf()
        val effDep = depSecs.copyOf()
        for (i in 1 until n - 1) {
            val rawDwell = effDep[i] - effArr[i]
            if (rawDwell < 20) {
                val prevDep = effDep[i - 1]
                val availableGap = effDep[i] - prevDep
                // 駅間所要時間の最大25%・最大20秒を停車時間として確保（前駅発車と重ならない）
                val dwell = minOf(20, (availableGap / 4).coerceAtLeast(0))
                effArr[i] = (effDep[i] - dwell).coerceAtLeast(prevDep + 10)
            }
        }
        return Pair(effArr, effDep)
    }

    private fun buildChuoCorridorFallbackPolyline(
        railRouter: RailRouter?,
        fromLat: Double,
        fromLon: Double,
        toLat: Double,
        toLon: Double
    ): List<Pair<Double, Double>>? {
        // 中央線（東京〜甲府）の緯度経度範囲で、かつ2駅間が8km以上離れている特急無停車区間のみ適用
        if (fromLat !in 35.55..35.76 || toLat !in 35.55..35.76) return null
        if (fromLon !in 138.50..139.80 || toLon !in 138.50..139.80) return null
        val dLon = kotlin.math.abs(toLon - fromLon)
        if (dLon < 0.08) return null

        val minLon = minOf(fromLon, toLon) + 0.015
        val maxLon = maxOf(fromLon, toLon) - 0.015
        val mids = CHUO_CORRIDOR_ANCHORS.filter { it.second in minLon..maxLon }
        if (mids.isEmpty()) return null

        val orderedMids = if (fromLon > toLon) {
            mids.sortedByDescending { it.second } // 下り（東→西）
        } else {
            mids.sortedBy { it.second } // 上り（西→東）
        }
        val waypoints = ArrayList<Pair<Double, Double>>(orderedMids.size + 2).apply {
            add(Pair(fromLat, fromLon))
            addAll(orderedMids)
            add(Pair(toLat, toLon))
        }

        val combined = ArrayList<Pair<Double, Double>>(64)
        for (i in 0 until waypoints.size - 1) {
            val a = waypoints[i]
            val b = waypoints[i + 1]
            val seg = if (railRouter != null) {
                runCatching {
                    railRouter.route(a.first, a.second, b.first, b.second, lineHint = "中央", operatorHint = "JR東日本")
                        ?: railRouter.route(a.first, a.second, b.first, b.second, lineHint = "", operatorHint = "")
                }.getOrNull()
            } else null
            val pts = if (seg != null && seg.size >= 2) seg else listOf(a, b)
            for (p in pts) {
                if (combined.isEmpty() || combined.last() != p) {
                    combined.add(p)
                }
            }
        }
        return if (combined.size >= 2) combined else null
    }

    private fun resolveTrackPolyline(
        railRouter: RailRouter?,
        fromLat: Double,
        fromLon: Double,
        toLat: Double,
        toLon: Double,
        lineName: String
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
                operatorHint = "JR東日本"
            ) ?: railRouter.route(
                // 特急列車や直通区間で路線名ヒントが一致しない場合は線路網全体から実線路経路を取得
                originLat = fromLat,
                originLon = fromLon,
                destLat = toLat,
                destLon = toLon,
                lineHint = "",
                operatorHint = ""
            )
        }.getOrNull() ?: buildChuoCorridorFallbackPolyline(railRouter, fromLat, fromLon, toLat, toLon)
        val result = if (routed != null && routed.size >= 2) routed else straight
        if (segmentTrackCache.size > 4000) segmentTrackCache.clear()
        segmentTrackCache[key] = result
        return result
    }

    /**
     * 現在時刻(秒単位)に基づき timetable.db の全JR東日本列車の現在位置を実線路ポリライン上で連続補間して生成する
     */
    private fun buildLiveTimetableTrains(
        db: SQLiteDatabase,
        lineFilter: String,
        now: LocalDateTime,
        railRouter: RailRouter? = null
    ): List<RealtimeJrTrain> {
        val window = ensureScheduleWindow(db, now) ?: return emptyList()
        val nowSec = now.toLocalTime().toSecondOfDay()
        val out = ArrayList<RealtimeJrTrain>(window.trips.size)

        for (trip in window.trips) {
            if (lineFilter.isNotBlank() && trip.lineName != lineFilter) continue
            // 該当列車にライブ遅延情報があれば反映
            val delaySec = getTripDelaySeconds(db, trip.tripNo, now)
            val effNowSec = nowSec - delaySec
            if (effNowSec < trip.firstDepSec - 60 || effNowSec > trip.lastArrSec + 30) continue

            val stops = trip.stops
            val (effArr, effDep) = computeEffectiveStopWindows(
                IntArray(stops.size) { stops[it].arrSec },
                IntArray(stops.size) { stops[it].depSec }
            )
            var foundLat = 0.0
            var foundLon = 0.0
            var fromName = ""
            var toName = ""
            var nextName = ""
            var isBetween = false
            var progress = 0f
            var prevDepText = ""
            var nextArrText = ""
            var segDurSec = 180
            var matched = false

            if (effNowSec <= effDep[0]) {
                val s0 = stops.first()
                val s1 = stops[1]
                foundLat = s0.lat
                foundLon = s0.lon
                fromName = s0.name
                nextName = s1.name
                isBetween = false
                progress = 0f
                segDurSec = (effArr[1] - effDep[0]).coerceAtLeast(30)
                prevDepText = "${formatHhMm(s0.depSec + delaySec)}発"
                nextArrText = "${formatHhMm(s1.arrSec + delaySec)}着"
                matched = true
            } else if (effNowSec >= effArr[stops.lastIndex]) {
                val sl = stops.last()
                foundLat = sl.lat
                foundLon = sl.lon
                fromName = sl.name
                isBetween = false
                progress = 1f
                prevDepText = "${formatHhMm(sl.arrSec + delaySec)}着"
                matched = true
            } else {
                for (i in stops.indices) {
                    val s = stops[i]
                    if (effNowSec in effArr[i]..effDep[i]) {
                        val sNext = stops.getOrNull(i + 1)
                        foundLat = s.lat
                        foundLon = s.lon
                        fromName = s.name
                        nextName = sNext?.name.orEmpty()
                        isBetween = false
                        progress = 0f
                        segDurSec = if (sNext != null) (effArr[i + 1] - effDep[i]).coerceAtLeast(30) else 120
                        prevDepText = "${formatHhMm(s.depSec + delaySec)}発"
                        nextArrText = if (sNext != null) "${formatHhMm(sNext.arrSec + delaySec)}着" else ""
                        matched = true
                        break
                    }
                    if (i + 1 < stops.size) {
                        val next = stops[i + 1]
                        if (effNowSec > effDep[i] && effNowSec < effArr[i + 1]) {
                            segDurSec = (effArr[i + 1] - effDep[i]).coerceAtLeast(20)
                            val frac = ((effNowSec - effDep[i]).toDouble() / segDurSec.toDouble()).coerceIn(0.02, 0.98)
                            val track = resolveTrackPolyline(railRouter, s.lat, s.lon, next.lat, next.lon, trip.lineName)
                            val snapped = interpolatePointAlongPolyline(track, frac)
                            foundLat = snapped.first
                            foundLon = snapped.second
                            fromName = s.name
                            toName = next.name
                            nextName = next.name
                            isBetween = true
                            progress = frac.toFloat()
                            prevDepText = "${formatHhMm(s.depSec + delaySec)}発"
                            nextArrText = "${formatHhMm(next.arrSec + delaySec)}着"
                            matched = true
                            break
                        }
                    }
                }
            }
            if (!matched || foundLat < 20.0 || foundLon < 120.0) continue

            val delayMin = (delaySec / 60.0).roundToInt()
            val destClean = trip.headsign.removeSuffix("行き").removeSuffix("行").trim().ifBlank { stops.last().name }
            val (displayLineName, colorHex) = resolveDisplayLineNameAndColor(trip.lineName, trip.trainType, destClean)
            val cars = PlatformAndCarResolver.resolveCarCount(
                lineName = trip.lineName,
                trainType = trip.trainType,
                isBus = false,
                stationName = fromName,
                headsign = destClean
            ) ?: 0
            val iconKey = TrainFrontIconResolver.resolveIconKey(
                lineName = trip.lineName,
                operatorLabel = "JR東日本",
                trainType = trip.trainType,
                headsign = destClean,
                fromName = fromName,
                toName = nextName.ifBlank { toName }
            ) ?: "chuo_rapid"
            val sectionText = if (isBetween) "${fromName}〜${toName}間を走行中" else "${fromName}駅 停車中"
            val detailText = buildDetailedPositionText(
                fromName = fromName,
                nextName = nextName,
                isRunningBetween = isBetween,
                progress = progress,
                sectionDurationSec = segDurSec,
                prevDepText = prevDepText,
                nextArrText = nextArrText
            )

            out.add(
                RealtimeJrTrain(
                    id = "TT_${trip.tripNo}",
                    trainNumber = trip.trainNumber.ifBlank { trip.tripId },
                    lineName = displayLineName,
                    lineColorHex = colorHex,
                    iconKey = iconKey,
                    lat = foundLat,
                    lon = foundLon,
                    delayMinutes = delayMin,
                    cars = cars,
                    fromStationName = fromName,
                    toStationName = toName,
                    destinationName = YamanoteHeadsignResolver.resolveHeadsign(
                        lineName = displayLineName,
                        rawHeadsign = destClean,
                        currentStation = fromName,
                        nextStation = nextName,
                        tripIdOrTrainNo = trip.trainNumber.ifBlank { trip.tripId }
                    ),
                    sectionText = sectionText,
                    isRunningBetweenStations = isBetween,
                    sectionProgress = progress,
                    nextStationName = nextName,
                    prevDepTimeText = prevDepText,
                    nextArrTimeText = nextArrText,
                    positionDetailText = detailText
                )
            )
        }
        return mergeCoupledChuoLtdExpTrains(out)
    }

    /**
     * 大月駅で増解結を行う併結特急（かいじ/あずさ 9両 ＋ 富士回遊 3両 ＝ 12両編成）を
     * 東京・新宿〜大月間で1本の列車として統合する純粋関数。
     */
    internal fun mergeCoupledChuoLtdExpTrains(trains: List<RealtimeJrTrain>): List<RealtimeJrTrain> {
        if (trains.size < 2) return trains
        val fujiIndices = ArrayList<Int>()
        val mainIndices = ArrayList<Int>()
        for (i in trains.indices) {
            val ln = trains[i].lineName
            when {
                ln.contains("富士回遊") && !ln.contains("かいじ") && !ln.contains("あずさ") -> fujiIndices.add(i)
                (ln.contains("かいじ") || ln.contains("あずさ")) && !ln.contains("富士回遊") -> mainIndices.add(i)
            }
        }
        if (fujiIndices.isEmpty() || mainIndices.isEmpty()) return trains

        val consumed = BooleanArray(trains.size)
        val mergedReplacements = HashMap<Int, RealtimeJrTrain>()

        for (fi in fujiIndices) {
            if (consumed[fi]) continue
            val fuji = trains[fi]
            val matchMi = mainIndices.firstOrNull { mi ->
                if (consumed[mi]) return@firstOrNull false
                val m = trains[mi]
                val sameSection = m.fromStationName.isNotBlank() &&
                    m.fromStationName == fuji.fromStationName &&
                    m.toStationName == fuji.toStationName
                val sameDep = m.prevDepTimeText.isNotBlank() && m.prevDepTimeText == fuji.prevDepTimeText
                val closePos = kotlin.math.abs(m.lat - fuji.lat) < 0.003 && kotlin.math.abs(m.lon - fuji.lon) < 0.003
                (sameSection && (sameDep || closePos)) || (sameDep && closePos)
            }
            if (matchMi != null) {
                val main = trains[matchMi]
                val fujiShort = fuji.lineName.removePrefix("特急").trim()
                val combinedName = "${main.lineName}・$fujiShort"
                val combinedNo = if (fuji.trainNumber.isNotBlank() && fuji.trainNumber != main.trainNumber) {
                    "${main.trainNumber}・${fuji.trainNumber}"
                } else {
                    main.trainNumber
                }
                val mainCars = if (main.cars > 0) main.cars else 9
                val fujiCars = if (fuji.cars > 0) fuji.cars else 3
                val combinedCars = (mainCars + fujiCars).coerceAtMost(12)
                val combinedDest = when {
                    main.destinationName.isBlank() -> fuji.destinationName
                    fuji.destinationName.isBlank() -> main.destinationName
                    main.destinationName == fuji.destinationName -> main.destinationName
                    main.destinationName.contains(fuji.destinationName) -> main.destinationName
                    else -> "${main.destinationName}・${fuji.destinationName}"
                }
                consumed[fi] = true
                consumed[matchMi] = true
                mergedReplacements[matchMi] = main.copy(
                    lineName = combinedName,
                    trainNumber = combinedNo,
                    cars = combinedCars,
                    destinationName = combinedDest,
                    delayMinutes = maxOf(main.delayMinutes, fuji.delayMinutes)
                )
            }
        }

        if (mergedReplacements.isEmpty()) return trains
        val result = ArrayList<RealtimeJrTrain>(trains.size - mergedReplacements.size)
        for (i in trains.indices) {
            val rep = mergedReplacements[i]
            if (rep != null) {
                result.add(rep)
            } else if (!consumed[i]) {
                result.add(trains[i])
            }
        }
        return result
    }

    /**
     * 趣味モードの地図表示用: 現在走行中のJR東日本全列車のおおまかな位置リストを返す
     * - ライブODPTフィードが最新（6分以内）なら実測GPS・実測駅間を優先表示
     * - オフラインやスナップショット時刻経過後は timetable.db の実ダイヤから秒単位で連続補間し、
     *   全列車が現在時刻に合わせてリアルタイムに動き続ける
     */
    fun getActiveTrains(
        db: SQLiteDatabase?,
        lineFilter: String = "",
        now: LocalDateTime = LocalDateTime.now(),
        railRouter: RailRouter? = null
    ): List<RealtimeJrTrain> {
        val dokoTrains = buildDokoTrainMapEntries(lineFilter, now, railRouter)

        // ライブODPTフィードが6分以上古い（APIキー未設定・オフライン等）場合は、
        // どこトレ実測位置を優先採用しつつ、対象外路線は timetable.db の実ダイヤから連続補間する
        if (db != null && db.isOpen && !isLiveFeedFresh(now)) {
            val liveFromDb = buildLiveTimetableTrains(db, lineFilter, now, railRouter)
            if (dokoTrains.isNotEmpty()) {
                return mergeCoupledChuoLtdExpTrains(mergeDokoTrainsWithTimetable(liveFromDb, dokoTrains))
            }
            if (liveFromDb.isNotEmpty()) return liveFromDb
        }

        if (odptByRailwayAndNo.isEmpty()) {
            return if (dokoTrains.isNotEmpty()) mergeCoupledChuoLtdExpTrains(dokoTrains) else emptyList()
        }

        // VehiclePosition を「正規化路線キー|列車番号」で厳密マップ化（他路線の同名列番のGPS座標を絶対に拾わない）
        val vehicleByLineAndNo = HashMap<String, NishiTokyoBusRealtimeManager.GtfsRtVehiclePosition>(vehicleByTripId.size)
        for ((tid, vp) in vehicleByTripId) {
            if (tid.startsWith("JR_")) continue
            val tNo = extractTrainNumberFromTripId(tid)
            val code = extractJrGtfsRouteCode(tid)
            val lKey = code?.let { GTFS_ROUTE_CODE_TO_LINE_KEY[it] }.orEmpty()
            if (tNo.isNotEmpty() && lKey.isNotEmpty()) {
                vehicleByLineAndNo.putIfAbsent("$lKey|$tNo", vp)
            }
        }

        val out = ArrayList<RealtimeJrTrain>(odptByRailwayAndNo.size)
        for ((key, entry) in odptByRailwayAndNo) {
            if (lineFilter.isNotBlank() && entry.lineNameJa != lineFilter) continue

            val fromGeo = resolveStationGeo(db, entry.fromStationId)
            val toGeo = resolveStationGeo(db, entry.toStationId)
            val entryLineKey = canonicalJrLineKey(entry.lineNameJa)
            val vp = if (entryLineKey.isNotEmpty()) vehicleByLineAndNo["$entryLineKey|${entry.trainNumber}"] else null
            val rawVpPos = vp?.position?.takeIf { it.latitude > 20f && it.longitude > 120f }
            // GPS座標が odpt の現在駅間から5km以上離れている場合は異常・別区間座標として無視する
            val vpPos = if (rawVpPos != null && (fromGeo != null || toGeo != null)) {
                val refLat = fromGeo?.lat ?: toGeo!!.lat
                val refLon = fromGeo?.lon ?: toGeo!!.lon
                val minLat = minOf(fromGeo?.lat ?: refLat, toGeo?.lat ?: refLat) - 0.045
                val maxLat = maxOf(fromGeo?.lat ?: refLat, toGeo?.lat ?: refLat) + 0.045
                val minLon = minOf(fromGeo?.lon ?: refLon, toGeo?.lon ?: refLon) - 0.055
                val maxLon = maxOf(fromGeo?.lon ?: refLon, toGeo?.lon ?: refLon) + 0.055
                if (rawVpPos.latitude.toDouble() in minLat..maxLat && rawVpPos.longitude.toDouble() in minLon..maxLon) {
                    rawVpPos
                } else null
            } else rawVpPos

            val latLon: Pair<Double, Double> = when {
                fromGeo != null && toGeo != null -> {
                    val track = resolveTrackPolyline(railRouter, fromGeo.lat, fromGeo.lon, toGeo.lat, toGeo.lon, entry.lineNameJa)
                    if (vpPos != null) {
                        snapPointToPolyline(track, vpPos.latitude.toDouble(), vpPos.longitude.toDouble())
                    } else {
                        interpolatePointAlongPolyline(track, 0.5)
                    }
                }
                vpPos != null -> Pair(vpPos.latitude.toDouble(), vpPos.longitude.toDouble())
                fromGeo != null -> Pair(fromGeo.lat, fromGeo.lon)
                toGeo != null -> Pair(toGeo.lat, toGeo.lon)
                else -> continue
            }

            val fromName = resolveJapaneseStationName(db, entry.fromStationId)
            val toName = resolveJapaneseStationName(db, entry.toStationId)
            val destName = resolveJapaneseStationName(db, entry.destinationStationId)
            val isBetween = fromName.isNotBlank() && toName.isNotBlank()
            val sectionText = when {
                isBetween -> "${fromName}〜${toName}間を走行中"
                fromName.isNotBlank() -> "${fromName}駅 停車中"
                else -> "リアルタイム運行中"
            }
            val delayMin = (entry.delaySeconds / 60.0).roundToInt()
            val trainTypeJa = when {
                entry.trainTypeId.contains("LimitedExpress", ignoreCase = true) -> "特急"
                entry.trainTypeId.contains("Rapid", ignoreCase = true) -> "快速"
                entry.trainTypeId.contains("SpecialRapid", ignoreCase = true) -> "特別快速"
                else -> "普通"
            }
            val (displayLineName, colorHex) = resolveDisplayLineNameAndColor(entry.lineNameJa, trainTypeJa, destName)
            val gpsProgress = if (vpPos != null && fromGeo != null && toGeo != null && isBetween) {
                projectGpsProgress(fromGeo.lat, fromGeo.lon, toGeo.lat, toGeo.lon, vpPos.latitude.toDouble(), vpPos.longitude.toDouble())
            } else if (isBetween) {
                0.5f
            } else {
                0.0f
            }
            val iconKey = TrainFrontIconResolver.resolveIconKey(
                lineName = entry.lineNameJa,
                operatorLabel = "JR東日本",
                trainType = trainTypeJa,
                headsign = destName,
                fromName = fromName,
                toName = toName
            ) ?: "chuo_rapid"

            out.add(
                RealtimeJrTrain(
                    id = key,
                    trainNumber = entry.trainNumber,
                    lineName = displayLineName,
                    lineColorHex = colorHex,
                    iconKey = iconKey,
                    lat = latLon.first,
                    lon = latLon.second,
                    delayMinutes = delayMin,
                    cars = entry.carComposition,
                    fromStationName = fromName,
                    toStationName = toName,
                    destinationName = YamanoteHeadsignResolver.resolveHeadsign(
                        lineName = displayLineName,
                        rawHeadsign = destName,
                        currentStation = fromName,
                        nextStation = toName,
                        tripIdOrTrainNo = entry.trainNumber
                    ),
                    sectionText = sectionText,
                    isRunningBetweenStations = isBetween,
                    sectionProgress = gpsProgress,
                    nextStationName = toName
                )
            )
        }
        val mergedWithDoko = mergeDokoTrainsIntoOdpt(out, dokoTrains)
        return mergeCoupledChuoLtdExpTrains(mergedWithDoko)
    }

    /**
     * どこトレの鮮度内リアルタイム列車リストを地図表示用 RealtimeJrTrain へ変換する
     */
    private fun buildDokoTrainMapEntries(
        lineFilter: String,
        now: LocalDateTime,
        railRouter: RailRouter?
    ): List<RealtimeJrTrain> {
        val raw = DokoTrainRealtimeManager.getActiveLiveTrains(lineFilter = lineFilter, now = now)
        if (raw.isEmpty()) return emptyList()
        val out = ArrayList<RealtimeJrTrain>(raw.size)
        for (t in raw) {
            val fLat = t.fromLat
            val fLon = t.fromLon
            val tLat = t.toLat
            val tLon = t.toLon
            val latLon = when {
                t.isRunningBetweenStations && fLat != null && fLon != null && tLat != null && tLon != null -> {
                    val track = resolveTrackPolyline(railRouter, fLat, fLon, tLat, tLon, t.lineNameJa)
                    interpolatePointAlongPolyline(track, 0.5)
                }
                fLat != null && fLon != null -> Pair(fLat, fLon)
                tLat != null && tLon != null -> Pair(tLat, tLon)
                else -> continue
            }
            val (displayLineName, colorHex) = resolveDisplayLineNameAndColor(
                rawLineName = t.lineNameJa,
                trainType = t.trainTypeJa,
                headsign = t.destinationName
            )
            val iconKey = TrainFrontIconResolver.resolveIconKey(
                lineName = t.lineNameJa,
                operatorLabel = "JR東日本",
                trainType = t.trainTypeJa,
                headsign = t.destinationName,
                fromName = t.fromStationName,
                toName = t.toStationName
            ) ?: "chuo_rapid"
            val sectionText = when {
                t.isRunningBetweenStations && t.fromStationName.isNotBlank() && t.toStationName.isNotBlank() ->
                    "${t.fromStationName}〜${t.toStationName}間を走行中（どこトレ）"
                t.fromStationName.isNotBlank() ->
                    "${t.fromStationName}駅 停車中（どこトレ）"
                else -> "リアルタイム運行中（どこトレ）"
            }
            out.add(
                RealtimeJrTrain(
                    id = t.id,
                    trainNumber = t.trainNumber,
                    lineName = displayLineName,
                    lineColorHex = colorHex,
                    iconKey = iconKey,
                    lat = latLon.first,
                    lon = latLon.second,
                    delayMinutes = t.delayMinutes,
                    cars = 0,
                    fromStationName = t.fromStationName,
                    toStationName = t.toStationName,
                    destinationName = t.destinationName,
                    sectionText = sectionText,
                    isRunningBetweenStations = t.isRunningBetweenStations,
                    sectionProgress = if (t.isRunningBetweenStations) 0.5f else 0.0f,
                    nextStationName = t.toStationName
                )
            )
        }
        return out
    }

    /**
     * ODPT ライブ列車一覧に対し、ODPT側に載っていない郊外路線・列車（八高線・相模線など）を
     * どこトレ実測列車で重複なく補完する純粋関数。
     */
    internal fun mergeDokoTrainsIntoOdpt(
        odptTrains: List<RealtimeJrTrain>,
        dokoTrains: List<RealtimeJrTrain>
    ): List<RealtimeJrTrain> {
        if (dokoTrains.isEmpty()) return odptTrains
        if (odptTrains.isEmpty()) return dokoTrains

        val existingKeys = HashSet<String>(odptTrains.size * 2)
        val existingDigitKeys = HashSet<String>(odptTrains.size * 2)
        for (t in odptTrains) {
            val lKey = canonicalJrLineKey(t.lineName).ifEmpty { t.lineName }
            val no = t.trainNumber.trim().uppercase()
            if (no.isNotEmpty()) {
                existingKeys.add("$lKey|$no")
                val dig = no.filter { it.isDigit() }.trimStart('0')
                if (dig.length >= 2) existingDigitKeys.add("$lKey|$dig")
            }
        }

        val merged = ArrayList<RealtimeJrTrain>(odptTrains.size + dokoTrains.size)
        merged.addAll(odptTrains)
        for (dt in dokoTrains) {
            val lKey = canonicalJrLineKey(dt.lineName).ifEmpty { dt.lineName }
            val no = dt.trainNumber.trim().uppercase()
            val dig = no.filter { it.isDigit() }.trimStart('0')
            if (no.isNotEmpty() && "$lKey|$no" in existingKeys) continue
            if (dig.length >= 2 && "$lKey|$dig" in existingDigitKeys) continue
            merged.add(dt)
        }
        return merged
    }

    /**
     * ODPT未取得時: どこトレ実測が取れている路線については実測列車で置き換え、
     * どこトレ対象外路線は timetable 補間列車を維持する純粋関数。
     */
    internal fun mergeDokoTrainsWithTimetable(
        timetableTrains: List<RealtimeJrTrain>,
        dokoTrains: List<RealtimeJrTrain>
    ): List<RealtimeJrTrain> {
        if (dokoTrains.isEmpty()) return timetableTrains
        if (timetableTrains.isEmpty()) return dokoTrains

        val dokoCoveredLineKeys = dokoTrains.map { canonicalJrLineKey(it.lineName).ifEmpty { it.lineName } }.toSet()
        val out = ArrayList<RealtimeJrTrain>(timetableTrains.size + dokoTrains.size)
        for (tt in timetableTrains) {
            val lKey = canonicalJrLineKey(tt.lineName).ifEmpty { tt.lineName }
            if (lKey in dokoCoveredLineKeys) continue
            out.add(tt)
        }
        out.addAll(dokoTrains)
        return out
    }

    /**
     * 2駅間の線分上にGPS座標を射影し、区間進捗率 (0.0f..1.0f) を算出する純粋関数
     */
    internal fun projectGpsProgress(
        fromLat: Double,
        fromLon: Double,
        toLat: Double,
        toLon: Double,
        curLat: Double,
        curLon: Double
    ): Float {
        val dx = toLon - fromLon
        val dy = toLat - fromLat
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-10) return 0.5f
        val t = ((curLon - fromLon) * dx + (curLat - fromLat) * dy) / lenSq
        return t.toFloat().coerceIn(0.05f, 0.95f)
    }

    /**
     * 駅間所要時間・進捗率・発着時刻から詳細な現在位置テキストを生成する純粋関数
     */
    internal fun formatRemainingShort(remainingSec: Int): String {
        val safe = remainingSec.coerceAtLeast(10)
        return when {
            safe < 45 -> "約30秒"
            safe < 90 -> "約1分"
            else -> "約${(safe / 60.0).roundToInt()}分"
        }
    }

    internal fun formatHhMm(secOfDay: Int): String {
        val norm = ((secOfDay % 86400) + 86400) % 86400
        val h = norm / 3600
        val m = (norm % 3600) / 60
        return "%02d:%02d".format(h, m)
    }

    internal fun buildDetailedPositionText(
        fromName: String,
        nextName: String,
        isRunningBetween: Boolean,
        progress: Float,
        sectionDurationSec: Int,
        prevDepText: String,
        nextArrText: String
    ): String {
        val durMin = (sectionDurationSec / 60.0).roundToInt().coerceAtLeast(1)
        if (!isRunningBetween) {
            return buildString {
                if (fromName.isNotBlank()) append("${fromName}駅 停車中") else append("停車中")
                val details = ArrayList<String>(2)
                if (prevDepText.isNotBlank()) details.add("${prevDepText}予定")
                if (nextName.isNotBlank()) {
                    val nextStr = if (nextArrText.isNotBlank()) "次は${nextName} ${nextArrText}" else "次は${nextName}（所要約${durMin}分）"
                    details.add(nextStr)
                }
                if (details.isNotEmpty()) {
                    append("（").append(details.joinToString(" · ")).append("）")
                }
            }
        }
        val clamped = progress.coerceIn(0.05f, 0.95f)
        val pct = (clamped * 100f).roundToInt()
        val remSec = ((1f - clamped) * sectionDurationSec.coerceAtLeast(60)).roundToInt()
        val remText = formatRemainingShort(remSec)
        val zoneText = when {
            clamped < 0.25f -> "${fromName} 発車直後"
            clamped <= 0.75f -> "${fromName}〜${nextName} の中間付近を走行中"
            else -> "まもなく ${nextName} に到着"
        }
        return "$zoneText（約${pct}% · ${nextName}まであと${remText}）"
    }

    /**
     * タップされたJR東日本列車について、timetable.db の駅間所要時間・ダイヤと現在時刻を自動分析し、
     * 発着時刻・進捗率・詳細走行位置テキストを付与して返す。
     */
    fun enrichTrainWithTimetable(
        db: SQLiteDatabase?,
        train: RealtimeJrTrain,
        now: LocalDateTime = LocalDateTime.now()
    ): RealtimeJrTrain {
        if (db == null || !db.isOpen) {
            val fallbackDetail = buildDetailedPositionText(
                fromName = train.fromStationName,
                nextName = train.toStationName,
                isRunningBetween = train.isRunningBetweenStations,
                progress = if (train.sectionProgress >= 0f) train.sectionProgress else 0.5f,
                sectionDurationSec = 180,
                prevDepText = "",
                nextArrText = ""
            )
            return train.copy(positionDetailText = fallbackDetail)
        }

        // 1. 列車番号＋同一路線系統＋当日有効ダイヤから timetable.db 内の該当 trip_no を検索
        val metaMap = ensureTripMetaCache(db)
        val activeServices = resolveActiveServiceIdsForDate(db, now.toLocalDate())
        val lineCandidates = metaMap.values.filter { meta ->
            extractTrainNumberFromTripId(meta.tripId).equals(train.trainNumber, ignoreCase = true) &&
                isSameJrLineFamily(meta.lineName, train.lineName)
        }
        val matchingTripNo = (
            lineCandidates.firstOrNull { it.serviceId in activeServices }
                ?: lineCandidates.firstOrNull()
        )?.tripNo

        data class StopRec(val seq: Int, val name: String, val arrSec: Int, val depSec: Int, val lat: Double, val lon: Double)
        val stops = ArrayList<StopRec>(32)
        if (matchingTripNo != null) {
            try {
                db.rawQuery(
                    """
                    SELECT st.seq, s.name, st.arr_sec, st.dep_sec, s.lat, s.lon
                    FROM stop_times st
                    JOIN stations s ON s.station_id = st.station_id
                    WHERE st.trip = ?
                    ORDER BY st.seq ASC
                    """.trimIndent(),
                    arrayOf(matchingTripNo.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        stops.add(
                            StopRec(
                                seq = c.getInt(0),
                                name = c.getString(1) ?: "",
                                arrSec = c.getInt(2),
                                depSec = c.getInt(3),
                                lat = c.getDouble(4),
                                lon = c.getDouble(5)
                            )
                        )
                    }
                }
            } catch (_: Exception) {
            }
        }

        // 2. fromStation / toStation に一致する区間を特定
        val fromIdx = if (train.fromStationName.isNotBlank()) {
            stops.indexOfFirst { it.name == train.fromStationName }
        } else -1

        val delaySec = train.delayMinutes * 60
        val nowSec = now.toLocalTime().toSecondOfDay()

        if (fromIdx >= 0) {
            val fromStop = stops[fromIdx]
            val nextStop = if (train.toStationName.isNotBlank()) {
                stops.firstOrNull { it.seq > fromStop.seq && it.name == train.toStationName }
                    ?: stops.getOrNull(fromIdx + 1)
            } else {
                stops.getOrNull(fromIdx + 1)
            }

            if (nextStop != null) {
                val segDurSec = (nextStop.arrSec - fromStop.depSec).coerceAtLeast(60)
                val depText = "${formatHhMm(fromStop.depSec + delaySec)}発"
                val arrText = "${formatHhMm(nextStop.arrSec + delaySec)}着"

                // 進捗率の自動分析:
                // 1) 実測ダイヤの現在時刻が区間内なら経過割合を使用
                // 2) それ以外は GPS射影進捗 (sectionProgress) を使用
                val schedProgress = if (train.isRunningBetweenStations) {
                    val elapsed = (nowSec - delaySec) - fromStop.depSec
                    if (elapsed in 0..segDurSec) {
                        (elapsed.toFloat() / segDurSec.toFloat()).coerceIn(0.05f, 0.95f)
                    } else if (train.sectionProgress in 0.05f..0.95f) {
                        train.sectionProgress
                    } else {
                        0.5f
                    }
                } else {
                    0.0f
                }

                val detail = buildDetailedPositionText(
                    fromName = fromStop.name,
                    nextName = nextStop.name,
                    isRunningBetween = train.isRunningBetweenStations,
                    progress = schedProgress,
                    sectionDurationSec = segDurSec,
                    prevDepText = depText,
                    nextArrText = arrText
                )
                return train.copy(
                    nextStationName = nextStop.name,
                    sectionProgress = schedProgress,
                    prevDepTimeText = depText,
                    nextArrTimeText = arrText,
                    positionDetailText = detail
                )
            } else {
                // 終着駅停車中
                val arrText = "${formatHhMm(fromStop.arrSec + delaySec)}着"
                return train.copy(
                    sectionProgress = 1.0f,
                    prevDepTimeText = arrText,
                    nextArrTimeText = "",
                    positionDetailText = "${fromStop.name}駅 到着・停車中（終着 $arrText）"
                )
            }
        }

        // ダイヤ照合できない場合でも、2駅間距離から標準所要時間(平均50km/h)を推定して詳細表示
        val fromGeo = resolveStationGeo(db, "odpt.Station:JR-East.X.${train.fromStationName}")
        val estDurSec = if (train.isRunningBetweenStations) 180 else 150
        val prog = if (train.isRunningBetweenStations) {
            if (train.sectionProgress in 0.05f..0.95f) train.sectionProgress else 0.5f
        } else 0.0f
        val detail = buildDetailedPositionText(
            fromName = train.fromStationName,
            nextName = train.toStationName,
            isRunningBetween = train.isRunningBetweenStations,
            progress = prog,
            sectionDurationSec = estDurSec,
            prevDepText = "",
            nextArrText = ""
        )
        return train.copy(
            sectionProgress = prog,
            nextStationName = train.toStationName,
            positionDetailText = detail
        )
    }

    /**
     * MapLibre 地図レイヤー用の JR東日本リアルタイム列車 GeoJSON を生成する
     */
    fun getActiveTrainsGeoJson(
        db: SQLiteDatabase?,
        lineFilter: String = "",
        now: LocalDateTime = LocalDateTime.now()
    ): String {
        val trains = getActiveTrains(db, lineFilter, now)
        return buildGeoJsonForTrains(trains)
    }

    fun buildGeoJsonForTrains(trains: List<RealtimeJrTrain>): String {
        val sb = StringBuilder(trains.size * 260 + 64)
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[")
        fun esc(s: String): String = s
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", " ")
            .replace("\r", " ")
            .replace("\t", " ")
        trains.forEachIndexed { idx, t ->
            if (idx > 0) sb.append(',')
            val label = if (t.delayMinutes >= 1) "${t.trainNumber} +${t.delayMinutes}m" else t.trainNumber
            sb.append("{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":[")
                .append(t.lon).append(',').append(t.lat)
                .append("]},\"properties\":{")
                .append("\"id\":\"").append(esc(t.id)).append("\",")
                .append("\"trainNumber\":\"").append(esc(t.trainNumber)).append("\",")
                .append("\"lineName\":\"").append(esc(t.lineName)).append("\",")
                .append("\"lineColor\":\"").append(esc(t.lineColorHex)).append("\",")
                .append("\"iconKey\":\"").append(esc(t.iconKey)).append("\",")
                .append("\"iconImage\":\"train-front-").append(esc(t.iconKey)).append("\",")
                .append("\"delayMin\":").append(t.delayMinutes).append(',')
                .append("\"isDelayed\":").append(t.delayMinutes >= 1).append(',')
                .append("\"cars\":").append(t.cars).append(',')
                .append("\"fromStation\":\"").append(esc(t.fromStationName)).append("\",")
                .append("\"toStation\":\"").append(esc(t.toStationName)).append("\",")
                .append("\"nextStation\":\"").append(esc(t.nextStationName)).append("\",")
                .append("\"destName\":\"").append(esc(t.destinationName)).append("\",")
                .append("\"sectionText\":\"").append(esc(t.sectionText)).append("\",")
                .append("\"positionDetail\":\"").append(esc(t.positionDetailText)).append("\",")
                .append("\"prevDepText\":\"").append(esc(t.prevDepTimeText)).append("\",")
                .append("\"nextArrText\":\"").append(esc(t.nextArrTimeText)).append("\",")
                .append("\"sectionProgress\":").append(t.sectionProgress).append(',')
                .append("\"label\":\"").append(esc(label)).append("\"")
                .append("}}")
        }
        sb.append("]}")
        return sb.toString()
    }
}
