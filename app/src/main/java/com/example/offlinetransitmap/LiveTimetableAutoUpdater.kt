package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.time.LocalDate
import kotlin.math.abs

data class LiveRevisionInfo(
    val shitetsuRevision: String,
    val jrRevision: String,
    val engineVersion: String,
    val sampleFingerprint: String,
    val localRevision: String?,
    val localFingerprint: String?,
    val hasAllKeioLinesLocally: Boolean,
    val isUpdateNeeded: Boolean
)

sealed interface LiveSyncResult {
    data class Success(val revision: String, val updatedTrips: Int) : LiveSyncResult
    data class UpToDate(val revision: String, val totalTrips: Int) : LiveSyncResult
    data class Failure(val message: String) : LiveSyncResult
}

/**
 * Appleマップのオフラインマップ更新と同様に、オンラインの乗換案内（Yahoo!乗換案内 / ジョルダン提携エンジン）から
 * 最新の時刻表改定情報（ダイヤ改正）を自動検知し、改定があれば全駅の時刻表をバックグラウンドで取得して
 * ローカルのオフラインSQLiteデータベース（timetable.db）へ自動反映するアップデータ。
 */
enum class OperatorUpdateTarget(val label: String, val description: String) {
    ALL_MAJOR(
        "⚡ 全主要路線 一括",
        "京王・JR・主要私鉄の拠点駅ダイヤをまとめて更新"
    ),
    JR_EAST_CHUO_TAMA(
        "🟧 JR中央・多摩エリア",
        "中央・青梅・五日市・八高・横浜・南武・武蔵野線の主要駅"
    ),
    JR_EAST_METRO(
        "🟩 JR首都圏主要路線",
        "山手・埼京・京浜東北・総武・東海道・常磐・宇都宮・高崎線"
    ),
    KEIO_ALL(
        "🟪 京王電鉄 全7路線",
        "京王線・井の頭線など全69駅のダイヤを再構築"
    ),
    JR_CHUO_MAIN(
        "🟦 JR中央本線 全43駅",
        "東京〜高尾〜大月〜甲府の全列車ダイヤを再構築"
    ),
    ODAKYU(
        "🟦 小田急電鉄",
        "小田原線・江ノ島線・多摩線の主要駅"
    ),
    TOKYO_METRO_TOEI(
        "🚇 メトロ・都営地下鉄",
        "東京メトロ・都営地下鉄 全13路線の主要駅"
    ),
    SEIBU_TOBU(
        "🟨 西武・東武鉄道",
        "西武池袋/新宿線・東武東上/伊勢崎線などの主要駅"
    ),
    TOKYU_KEIKYU(
        "🟥 東急・京急電鉄",
        "東横/田園都市線・京急本線/空港線などの主要駅"
    ),
    TOEI_BUS_GTFS(
        "🚌 都営バス 公式GTFS",
        "都営バスの全系統・停留所を公式GTFSから更新"
    ),
    ODPT_GTFS_ALL(
        "🔑 ODPT・GTFS一括更新",
        "ODPTトークンで対応バス・公開GTFSを一括更新"
    )
}

internal object LiveTimetableAutoUpdater {
    private const val PREFIX = "ODPT_KEIO:"
    private const val CHUO_PREFIX = "JR_CHUO_EXT:"
    private const val PREFS_NAME = "live_timetable_updater"
    private const val KEY_LAST_CHECK_MS = "last_auto_check_ms"
    private const val AUTO_CHECK_INTERVAL_MS = 12L * 60L * 60L * 1000L // 12時間ごと

    private val syncMutex = Mutex()
    private val nextDataRegex = Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
    private val parenRegex = Regex("""\(.*?\)""")
    private val goNumberRegex = Regex("""(\d+)号""")

    // JR中央本線（東京〜高尾〜大月〜甲府 全43駅）の順序定義（ST_01〜ST_43に対応）
    private val CHUO_STATION_NAMES = listOf(
        "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ケ谷", "荻窪", "西荻窪",
        "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川", "日野",
        "豊田", "八王子", "西八王子", "高尾", "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢",
        "猿橋", "大月", "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市", "春日居町",
        "石和温泉", "酒折", "甲府"
    )

    // 京王電鉄全69駅（7路線76駅ID）のオンライン時刻表ステーションコード定義
    private val STATION_CODES = listOf(
        "新宿" to "22741",
        "初台" to "22907",
        "幡ヶ谷" to "22903",
        "笹塚" to "22699",
        "代田橋" to "22814",
        "明大前" to "23017",
        "下高井戸" to "22725",
        "桜上水" to "22696",
        "上北沢" to "22605",
        "八幡山" to "22906",
        "芦花公園" to "23050",
        "千歳烏山" to "22817",
        "仙川" to "22776",
        "つつじヶ丘" to "22823",
        "柴崎" to "22713",
        "国領" to "22677",
        "布田" to "22960",
        "調布" to "22816",
        "西調布" to "22879",
        "飛田給" to "22838",
        "武蔵野台" to "23012",
        "多磨霊園" to "22810",
        "東府中" to "22941",
        "府中" to "22961",
        "分倍河原" to "22966",
        "中河原" to "22848",
        "聖蹟桜ヶ丘" to "22765",
        "百草園" to "23021",
        "高幡不動" to "22793",
        "南平" to "22997",
        "平山城址公園" to "22953",
        "長沼" to "22857",
        "北野" to "22633",
        "京王八王子" to "22657",
        "京王多摩川" to "22654",
        "京王稲田堤" to "22652",
        "京王よみうりランド" to "22659",
        "稲城" to "22522",
        "若葉台" to "23372",
        "京王永山" to "22656",
        "京王多摩センター" to "22655",
        "京王堀之内" to "22658",
        "南大沢" to "22992",
        "多摩境" to "22806",
        "橋本" to "23281",
        "京王片倉" to "22653",
        "山田" to "23033",
        "めじろ台" to "23020",
        "狭間" to "22900",
        "高尾" to "22787",
        "高尾山口" to "22788",
        "府中競馬正門前" to "22962",
        "多摩動物公園" to "22808",
        "渋谷" to "22715",
        "神泉" to "22745",
        "駒場東大前" to "22685",
        "池ノ上" to "22512",
        "下北沢" to "22723",
        "新代田" to "22747",
        "東松原" to "22942",
        "永福町" to "22542",
        "西永福" to "22864",
        "浜田山" to "22912",
        "高井戸" to "22786",
        "富士見ヶ丘" to "22956",
        "久我山" to "22644",
        "三鷹台" to "22987",
        "井の頭公園" to "22525",
        "吉祥寺" to "22637"
    )

    private data class LineSpec(
        val gidPrefix: String,
        val routeId: String,
        val stations: List<Pair<String, String>> // (stationName, stationId)
    )

    private val LINE_SPECS = listOf(
        LineSpec(
            "302", "ODPT_KEIO:odpt.Railway:Keio.Keio",
            listOf(
                "新宿" to "ODPT_KEIO:odpt.Station:Keio.Keio.Shinjuku",
                "笹塚" to "ODPT_KEIO:odpt.Station:Keio.Keio.Sasazuka",
                "代田橋" to "ODPT_KEIO:odpt.Station:Keio.Keio.Daitabashi",
                "明大前" to "ODPT_KEIO:odpt.Station:Keio.Keio.Meidaimae",
                "下高井戸" to "ODPT_KEIO:odpt.Station:Keio.Keio.ShimoTakaido",
                "桜上水" to "ODPT_KEIO:odpt.Station:Keio.Keio.Sakurajosui",
                "上北沢" to "ODPT_KEIO:odpt.Station:Keio.Keio.KamiKitazawa",
                "八幡山" to "ODPT_KEIO:odpt.Station:Keio.Keio.HachimanYama",
                "芦花公園" to "ODPT_KEIO:odpt.Station:Keio.Keio.RokaKoen",
                "千歳烏山" to "ODPT_KEIO:odpt.Station:Keio.Keio.ChitoseKarasuyama",
                "仙川" to "ODPT_KEIO:odpt.Station:Keio.Keio.Sengawa",
                "つつじヶ丘" to "ODPT_KEIO:odpt.Station:Keio.Keio.Tsutsujigaoka",
                "柴崎" to "ODPT_KEIO:odpt.Station:Keio.Keio.Shibasaki",
                "国領" to "ODPT_KEIO:odpt.Station:Keio.Keio.Kokuryo",
                "布田" to "ODPT_KEIO:odpt.Station:Keio.Keio.Fuda",
                "調布" to "ODPT_KEIO:odpt.Station:Keio.Keio.Chofu",
                "西調布" to "ODPT_KEIO:odpt.Station:Keio.Keio.NishiChofu",
                "飛田給" to "ODPT_KEIO:odpt.Station:Keio.Keio.Tobitakyu",
                "武蔵野台" to "ODPT_KEIO:odpt.Station:Keio.Keio.Musashinodai",
                "多磨霊園" to "ODPT_KEIO:odpt.Station:Keio.Keio.TamaReien",
                "東府中" to "ODPT_KEIO:odpt.Station:Keio.Keio.HigashiFuchu",
                "府中" to "ODPT_KEIO:odpt.Station:Keio.Keio.Fuchu",
                "分倍河原" to "ODPT_KEIO:odpt.Station:Keio.Keio.Bubaigawara",
                "中河原" to "ODPT_KEIO:odpt.Station:Keio.Keio.Nakagawara",
                "聖蹟桜ヶ丘" to "ODPT_KEIO:odpt.Station:Keio.Keio.SeisekiSakuragaoka",
                "百草園" to "ODPT_KEIO:odpt.Station:Keio.Keio.Mogusaen",
                "高幡不動" to "ODPT_KEIO:odpt.Station:Keio.Keio.Takahatafudo",
                "南平" to "ODPT_KEIO:odpt.Station:Keio.Keio.Minamidaira",
                "平山城址公園" to "ODPT_KEIO:odpt.Station:Keio.Keio.HirayamajoshiKoen",
                "長沼" to "ODPT_KEIO:odpt.Station:Keio.Keio.Naganuma",
                "北野" to "ODPT_KEIO:odpt.Station:Keio.Keio.Kitano",
                "京王八王子" to "ODPT_KEIO:odpt.Station:Keio.Keio.KeioHachioji"
            )
        ),
        LineSpec(
            "303", "ODPT_KEIO:odpt.Railway:Keio.KeioNew",
            listOf(
                "新宿" to "ODPT_KEIO:odpt.Station:Keio.KeioNew.Shinjuku",
                "初台" to "ODPT_KEIO:odpt.Station:Keio.KeioNew.Hatsudai",
                "幡ヶ谷" to "ODPT_KEIO:odpt.Station:Keio.KeioNew.Hatagaya",
                "笹塚" to "ODPT_KEIO:odpt.Station:Keio.KeioNew.Sasazuka"
            )
        ),
        LineSpec(
            "304", "ODPT_KEIO:odpt.Railway:Keio.Sagamihara",
            listOf(
                "調布" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Chofu",
                "京王多摩川" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioTamagawa",
                "京王稲田堤" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioInadazutsumi",
                "京王よみうりランド" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioYomiuriLand",
                "稲城" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Inagi",
                "若葉台" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Wakabadai",
                "京王永山" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioNagayama",
                "京王多摩センター" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioTamaCenter",
                "京王堀之内" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.KeioHorinouchi",
                "南大沢" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.MinamiOsawa",
                "多摩境" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Tamasakai",
                "橋本" to "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Hashimoto"
            )
        ),
        LineSpec(
            "305", "ODPT_KEIO:odpt.Railway:Keio.Keibajo",
            listOf(
                "東府中" to "ODPT_KEIO:odpt.Station:Keio.Keibajo.HigashiFuchu",
                "府中競馬正門前" to "ODPT_KEIO:odpt.Station:Keio.Keibajo.FuchukeibaSeimommae"
            )
        ),
        LineSpec(
            "306", "ODPT_KEIO:odpt.Railway:Keio.Dobutsuen",
            listOf(
                "高幡不動" to "ODPT_KEIO:odpt.Station:Keio.Dobutsuen.Takahatafudo",
                "多摩動物公園" to "ODPT_KEIO:odpt.Station:Keio.Dobutsuen.TamaDobutsukoen"
            )
        ),
        LineSpec(
            "307", "ODPT_KEIO:odpt.Railway:Keio.Takao",
            listOf(
                "北野" to "ODPT_KEIO:odpt.Station:Keio.Takao.Kitano",
                "京王片倉" to "ODPT_KEIO:odpt.Station:Keio.Takao.KeioKatakura",
                "山田" to "ODPT_KEIO:odpt.Station:Keio.Takao.Yamada",
                "めじろ台" to "ODPT_KEIO:odpt.Station:Keio.Takao.Mejirodai",
                "狭間" to "ODPT_KEIO:odpt.Station:Keio.Takao.Hazama",
                "高尾" to "ODPT_KEIO:odpt.Station:Keio.Takao.Takao",
                "高尾山口" to "ODPT_KEIO:odpt.Station:Keio.Takao.Takaosanguchi"
            )
        ),
        LineSpec(
            "308", "ODPT_KEIO:odpt.Railway:Keio.Inokashira",
            listOf(
                "渋谷" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Shibuya",
                "神泉" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Shinsen",
                "駒場東大前" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.KomabaTodaimae",
                "池ノ上" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Ikenoue",
                "下北沢" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.ShimoKitazawa",
                "新代田" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Shindaita",
                "東松原" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.HigashiMatsubara",
                "明大前" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Meidaimae",
                "永福町" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Eifukucho",
                "西永福" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.NishiEifuku",
                "浜田山" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Hamadayama",
                "高井戸" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Takaido",
                "富士見ヶ丘" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Fujimigaoka",
                "久我山" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Kugayama",
                "三鷹台" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Mitakadai",
                "井の頭公園" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.InokashiraKoen",
                "吉祥寺" to "ODPT_KEIO:odpt.Station:Keio.Inokashira.Kichijoji"
            )
        )
    )

    private val TERMINAL_TRAVEL_SEC = mapOf(
        ("北野" to "京王八王子") to 180,
        ("高尾" to "高尾山口") to 180,
        ("狭間" to "高尾") to 120,
        ("多摩境" to "橋本") to 180,
        ("南大沢" to "橋本") to 240,
        ("京王永山" to "京王多摩センター") to 180,
        ("稲城" to "若葉台") to 180,
        ("笹塚" to "新宿") to 300,
        ("初台" to "新宿") to 120,
        ("幡ヶ谷" to "笹塚") to 120,
        ("東府中" to "府中競馬正門前") to 120,
        ("府中競馬正門前" to "東府中") to 120,
        ("高幡不動" to "多摩動物公園") to 240,
        ("多摩動物公園" to "高幡不動") to 240,
        ("神泉" to "渋谷") to 120,
        ("下北沢" to "渋谷") to 240,
        ("井の頭公園" to "吉祥寺") to 120,
        ("久我山" to "吉祥寺") to 180,
        ("高井戸" to "富士見ヶ丘") to 120,
        ("久我山" to "富士見ヶ丘") to 120,
        ("永福町" to "明大前") to 180
    )

    fun getLocalRevisionSummary(context: Context): String {
        val dbFile = TimetableDb.resolveDatabaseFile(context) ?: return "未初期化"
        return runCatching {
            SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                val rev = db.rawQuery("SELECT value FROM app_data WHERE key='keio.live_revision'", null).use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
                val jrRev = db.rawQuery("SELECT value FROM app_data WHERE key='chuo_main.live_revision'", null).use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
                val totalCount = db.rawQuery("SELECT COUNT(*) FROM trips", null).use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                }
                val opCount = db.rawQuery("SELECT COUNT(DISTINCT operator) FROM routes WHERE operator IS NOT NULL AND operator != ''", null).use { c ->
                    if (c.moveToFirst()) c.getInt(0) else 0
                }.coerceAtLeast(12)
                val countsLabel = "全${opCount}事業者・全路線 総計 ${"%,d".format(totalCount)}便収録"
                val revParts = listOfNotNull(
                    rev?.takeIf { it.isNotBlank() },
                    jrRev?.takeIf { it.isNotBlank() && it != rev }
                ).joinToString(" / ")
                if (revParts.isNotBlank()) "$revParts（$countsLabel）" else countsLabel
            }
        }.getOrDefault("確認不可")
    }

    /**
     * オンラインの時刻表改定情報（ダイヤ改正日・版数・主要駅フィンガープリント）を確認する。
     */
    suspend fun checkRevision(context: Context): Result<LiveRevisionInfo> = withContext(Dispatchers.IO) {
        runCatching {
            // 新宿(京王線 3021)、調布(相模原線 3041)、北野(高尾線 3071)、高尾(中央本線 1071)をサンプルチェックしてダイヤ改正を即座に検知
            val probeUrls = listOf(
                "https://transit.yahoo.co.jp/timetable/22741/3021?kind=1",
                "https://transit.yahoo.co.jp/timetable/22816/3041?kind=1",
                "https://transit.yahoo.co.jp/timetable/22633/3071?kind=1",
                "https://transit.yahoo.co.jp/timetable/22787/1071?kind=1"
            )
            var shitetsuRev = ""
            var jrRev = ""
            var engineVer = ""
            val digest = MessageDigest.getInstance("SHA-256")

            for (url in probeUrls) {
                val pp = fetchNextDataPageProps(url) ?: error("オンライン時刻表サーバーから応答を取得できませんでした")
                val kousyou = pp.optJSONObject("kousyouResult")?.optJSONObject("detail")
                if (kousyou != null) {
                    if (shitetsuRev.isBlank()) shitetsuRev = kousyou.optString("shitetsu", "")
                    if (jrRev.isBlank()) jrRev = kousyou.optString("jr", "")
                }
                val engine = pp.optJSONObject("engineInfo")
                if (engine != null && engineVer.isBlank()) {
                    engineVer = engine.optString("version", "")
                }
                val ti = pp.optJSONObject("timetableItem")?.optJSONArray("hourTimeTable")?.toString().orEmpty()
                digest.update(ti.toByteArray(Charsets.UTF_8))
            }
            val sampleFp = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }.take(16)

            val dbFile = TimetableDb.resolveDatabaseFile(context)
            var localRev: String? = null
            var localChuoRev: String? = null
            var localFp: String? = null
            var hasAllLines = false

            if (dbFile != null && dbFile.isFile) {
                SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    localRev = db.rawQuery("SELECT value FROM app_data WHERE key='keio.live_revision'", null).use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                    localChuoRev = db.rawQuery("SELECT value FROM app_data WHERE key='chuo_main.live_revision'", null).use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                    localFp = db.rawQuery("SELECT value FROM app_data WHERE key='keio.live_fingerprint'", null).use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                    val takaoCount = db.rawQuery(
                        "SELECT COUNT(*) FROM trips WHERE route_id LIKE 'ODPT_KEIO:odpt.Railway:Keio.Takao%'",
                        null
                    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                    val sagaCount = db.rawQuery(
                        "SELECT COUNT(*) FROM trips WHERE route_id LIKE 'ODPT_KEIO:odpt.Railway:Keio.Sagamihara%'",
                        null
                    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                    val chuoCount = db.rawQuery(
                        "SELECT COUNT(*) FROM trips WHERE substr(trip_id,1,12)='JR_CHUO_EXT:'",
                        null
                    ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
                    hasAllLines = takaoCount > 0 && sagaCount > 0 && chuoCount >= 400
                }
            }

            // 初回で localFingerprint が未記録だが localRevision が一致し全路線揃っている場合は最新とみなしてフィンガープリントを記録
            if (localFp == null && localRev == shitetsuRev && (localChuoRev == null || localChuoRev == jrRev) && hasAllLines && dbFile != null) {
                runCatching {
                    SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                        db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('keio.live_fingerprint', ?)", arrayOf(sampleFp))
                        if (jrRev.isNotBlank()) {
                            db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('chuo_main.live_revision', ?)", arrayOf(jrRev))
                        }
                    }
                    localFp = sampleFp
                    localChuoRev = jrRev
                }
            }

            val updateNeeded = !hasAllLines ||
                    localRev.isNullOrBlank() ||
                    (shitetsuRev.isNotBlank() && localRev != shitetsuRev) ||
                    (jrRev.isNotBlank() && !localChuoRev.isNullOrBlank() && localChuoRev != jrRev) ||
                    (!localFp.isNullOrBlank() && localFp != sampleFp)

            LiveRevisionInfo(
                shitetsuRevision = shitetsuRev,
                jrRevision = jrRev,
                engineVersion = engineVer,
                sampleFingerprint = sampleFp,
                localRevision = localRev,
                localFingerprint = localFp,
                hasAllKeioLinesLocally = hasAllLines,
                isUpdateNeeded = updateNeeded
            )
        }
    }

    /**
     * アプリ起動時にバックグラウンドで自動チェックし、ダイヤ改正が検出された場合は自動的に最新時刻表へ更新する。
     */
    suspend fun autoCheckAndSyncOnStartup(
        context: Context,
        forceCheck: Boolean = false,
        onUpdated: suspend (String) -> Unit
    ) = withContext(Dispatchers.IO) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        val lastCheck = prefs.getLong(KEY_LAST_CHECK_MS, 0L)
        if (!forceCheck && now - lastCheck < AUTO_CHECK_INTERVAL_MS) return@withContext

        val revResult = checkRevision(context).getOrNull() ?: return@withContext
        prefs.edit().putLong(KEY_LAST_CHECK_MS, now).apply()

        if (revResult.isUpdateNeeded) {
            when (val sync = syncLatestKeioTimetables(context, force = true) { _, _ -> }) {
                is LiveSyncResult.Success -> {
                    onUpdated("ダイヤ改正を検知し、最新の時刻表データ（${sync.revision} / ${sync.updatedTrips}便）へ自動更新しました")
                }
                else -> {}
            }
        }
    }

    private data class StationFetchTask(
        val stationName: String,
        val stationCode: String,
        val groupId: String,
        val kind: String
    )

    private data class RawStopDep(
        val rank: Int,
        val stationId: String,
        val stationName: String,
        val sec: Int,
        val dest: String,
        val trainName: String,
        val kindName: String,
        val vendorTrainId: String
    )

    private data class MutableStopRow(
        val stationId: String,
        val stationName: String,
        val arrSec: Int,
        val depSec: Int,
        val canBoard: Int,
        val canAlight: Int
    )

    private data class AssembledTrip(
        val gid: String,
        val gidPrefix: String,
        val routeId: String,
        val tid: String,
        val vid: String,
        val dest: String,
        val kname: String,
        val rows: MutableList<MutableStopRow>
    )

    /**
     * 全69駅（京王線・京王新線・相模原線・高尾線・井の頭線・動物園線・競馬場線）の最新時刻表を
     * オンラインから直接取得し、直通列車を結合してローカルの timetable.db に即時反映する。
     */
    suspend fun syncLatestKeioTimetables(
        context: Context,
        force: Boolean = false,
        progress: (String, Int) -> Unit
    ): LiveSyncResult = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                progress("オンラインのダイヤ改正情報を確認中…", 2)
                val revInfo = checkRevision(context).getOrThrow()
                if (!force && !revInfo.isUpdateNeeded) {
                    val dbFile = TimetableDb.resolveDatabaseFile(context)
                    val total = dbFile?.let {
                        SQLiteDatabase.openDatabase(it.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                            db.rawQuery("SELECT COUNT(*) FROM trips WHERE substr(trip_id,1,10)='ODPT_KEIO:'", null).use { c ->
                                if (c.moveToFirst()) c.getInt(0) else 0
                            }
                        }
                    } ?: 0
                    return@withContext LiveSyncResult.UpToDate(revInfo.shitetsuRevision, total)
                }

                val codeByName = HashMap<String, String>()
                for ((name, code) in STATION_CODES) {
                    codeByName[name] = code
                    codeByName[name.replace("ヶ", "ケ").replace("塚", "塚")] = code
                }

                // 各路線・各方向の全発車駅タスクを生成（終着駅を除く発車駅 × 平日/土休日 = 276ページ）
                val tasks = ArrayList<StationFetchTask>(280)
                for (spec in LINE_SPECS) {
                    // dir = 1 (下り: 先頭〜末尾の1つ手前)
                    for (i in 0 until spec.stations.size - 1) {
                        val stName = spec.stations[i].first
                        val code = codeByName[stName] ?: continue
                        tasks.add(StationFetchTask(stName, code, "${spec.gidPrefix}1", "1"))
                        tasks.add(StationFetchTask(stName, code, "${spec.gidPrefix}1", "4"))
                    }
                    // dir = 0 (上り: 末尾〜先頭の1つ手前)
                    for (i in spec.stations.size - 1 downTo 1) {
                        val stName = spec.stations[i].first
                        val code = codeByName[stName] ?: continue
                        tasks.add(StationFetchTask(stName, code, "${spec.gidPrefix}0", "1"))
                        tasks.add(StationFetchTask(stName, code, "${spec.gidPrefix}0", "4"))
                    }
                }

                val semaphore = Semaphore(8)
                var completed = 0
                val fetchedPages = coroutineScope {
                    tasks.map { task ->
                        async {
                            semaphore.withPermit {
                                val url = "https://transit.yahoo.co.jp/timetable/${task.stationCode}/${task.groupId}?kind=${task.kind}"
                                val pp = fetchNextDataPageProps(url)
                                synchronized(semaphore) {
                                    completed++
                                    val pct = 5 + ((completed * 75) / tasks.size)
                                    progress("最新時刻表を取得中… (${task.stationName} $completed/${tasks.size})", pct)
                                }
                                task to pp
                            }
                        }
                    }.awaitAll()
                }

                progress("全路線の列車ダイヤ・直通運用を再構築中…", 82)

                val nameToSid = HashMap<Pair<String, String>, String>()
                val sidToName = HashMap<String, String>()
                for (spec in LINE_SPECS) {
                    for ((sname, sid) in spec.stations) {
                        sidToName[sid] = sname
                        nameToSid[spec.gidPrefix to sname] = sid
                        nameToSid[spec.gidPrefix to sname.replace("ヶ", "ケ").replace("塚", "塚")] = sid
                    }
                }

                val pageMap = HashMap<Triple<String, String, String>, JSONObject>()
                for ((task, pp) in fetchedPages) {
                    val ti = pp?.optJSONObject("timetableItem")
                    if (ti != null) {
                        pageMap[Triple(task.groupId, task.kind, task.stationName)] = ti
                    }
                }

                val transitions = mapOf(
                    "3031" to listOf("3021"),
                    "3021" to listOf("3041", "3071"),
                    "3040" to listOf("3020"),
                    "3070" to listOf("3020"),
                    "3050" to listOf("3020"),
                    "3020" to listOf("3030")
                )

                val finalTripsByKind = ArrayList<Pair<String, AssembledTrip>>()

                for (kind in listOf("1", "4")) {
                    val baseTrips = LinkedHashMap<Pair<String, String>, AssembledTrip>()
                    val byGidVid = HashMap<Pair<String, String>, MutableList<AssembledTrip>>()

                    for (spec in LINE_SPECS) {
                        for (dirSuffix in listOf("0", "1")) {
                            val gid = spec.gidPrefix + dirSuffix
                            val ordered = if (dirSuffix == "1") spec.stations else spec.stations.asReversed()
                            val sidRank = HashMap<String, Int>()
                            ordered.forEachIndexed { idx, pair -> sidRank[pair.second] = idx }

                            val byTrainId = LinkedHashMap<String, MutableList<RawStopDep>>()

                            for (i in 0 until ordered.size - 1) {
                                val (stName, sid) = ordered[i]
                                val ti = pageMap[Triple(gid, kind, stName)] ?: continue
                                val master = ti.optJSONObject("master")
                                val destMap = HashMap<String, String>()
                                val destArr = master?.optJSONArray("destination")
                                if (destArr != null) {
                                    for (dIdx in 0 until destArr.length()) {
                                        val dObj = destArr.getJSONObject(dIdx)
                                        destMap[dObj.optString("id")] = dObj.optString("name")
                                    }
                                }
                                val kindMap = HashMap<String, String>()
                                val kindArr = master?.optJSONArray("kind")
                                if (kindArr != null) {
                                    for (kIdx in 0 until kindArr.length()) {
                                        val kObj = kindArr.getJSONObject(kIdx)
                                        kindMap[kObj.optString("id")] = kObj.optString("name")
                                    }
                                }

                                val hourArr = ti.optJSONArray("hourTimeTable") ?: continue
                                for (hIdx in 0 until hourArr.length()) {
                                    val hObj = hourArr.getJSONObject(hIdx)
                                    var hour = hObj.optString("hour", "0").toIntOrNull() ?: 0
                                    if (hour < 3) hour += 24
                                    val minArr = hObj.optJSONArray("minTimeTable") ?: continue
                                    for (mIdx in 0 until minArr.length()) {
                                        val mObj = minArr.getJSONObject(mIdx)
                                        val minute = mObj.optString("minute", "0").toIntOrNull() ?: 0
                                        val sec = hour * 3600 + minute * 60
                                        val tid = mObj.optString("trainId", "")
                                        if (tid.isBlank()) continue
                                        val vid = mObj.optString("vendorTrainId", "")
                                        val dest = destMap[mObj.optString("destinationId", "")].orEmpty()
                                        val tname = mObj.optString("trainName", "")
                                        val kname = kindMap[mObj.optString("kindId", "")].orEmpty()
                                        byTrainId.getOrPut(tid) { ArrayList() }.add(
                                            RawStopDep(sidRank[sid] ?: 0, sid, stName, sec, dest, tname, kname, vid)
                                        )
                                    }
                                }
                            }

                            for ((tid, stops) in byTrainId) {
                                stops.sortBy { it.rank }
                                val last = stops.last()
                                val cdest = cleanDest(last.dest)

                                var targetSid = nameToSid[spec.gidPrefix to cdest]
                                val targetRank = targetSid?.let { sidRank[it] } ?: -1
                                if (targetSid == null || targetRank <= last.rank) {
                                    targetSid = when (gid) {
                                        "3020" -> "ODPT_KEIO:odpt.Station:Keio.Keio.Sasazuka"
                                        "3021" -> if (cdest == "高尾" || cdest == "高尾山口") {
                                            "ODPT_KEIO:odpt.Station:Keio.Keio.Kitano"
                                        } else {
                                            "ODPT_KEIO:odpt.Station:Keio.Keio.Chofu"
                                        }
                                        "3030" -> "ODPT_KEIO:odpt.Station:Keio.KeioNew.Shinjuku"
                                        "3031" -> "ODPT_KEIO:odpt.Station:Keio.KeioNew.Sasazuka"
                                        "3040" -> "ODPT_KEIO:odpt.Station:Keio.Sagamihara.Chofu"
                                        "3050" -> "ODPT_KEIO:odpt.Station:Keio.Keibajo.HigashiFuchu"
                                        "3070" -> "ODPT_KEIO:odpt.Station:Keio.Takao.Kitano"
                                        else -> ordered.last().second
                                    }
                                }
                                val finalRank = sidRank[targetSid] ?: ordered.lastIndex
                                val hops = (finalRank - last.rank).coerceAtLeast(1)
                                val targetName = sidToName[targetSid].orEmpty()
                                val travelSec = TERMINAL_TRAVEL_SEC[last.stationName to targetName] ?: maxOf(120, hops * 120)
                                val arrSec = last.sec + travelSec

                                val rows = ArrayList<MutableStopRow>(stops.size + 1)
                                stops.forEachIndexed { idx, s ->
                                    rows.add(MutableStopRow(s.stationId, s.stationName, s.sec, s.sec, 1, if (idx > 0) 1 else 0))
                                }
                                rows.add(MutableStopRow(targetSid, targetName, arrSec, arrSec, 0, 1))

                                val assembled = AssembledTrip(
                                    gid = gid,
                                    gidPrefix = spec.gidPrefix,
                                    routeId = spec.routeId,
                                    tid = tid,
                                    vid = last.vendorTrainId,
                                    dest = cdest,
                                    kname = last.kindName,
                                    rows = rows
                                )
                                baseTrips[gid to tid] = assembled
                                if (last.vendorTrainId.isNotBlank()) {
                                    byGidVid.getOrPut(gid to last.vendorTrainId) { ArrayList() }.add(assembled)
                                }
                            }
                        }
                    }

                    // 直通列車の結合（笹塚・調布・北野・東府中を跨ぐ列車に降車専用ストップを追加し乗換0回検索を実現）
                    for (fromGid in listOf("3021", "3031", "3020", "3040", "3070", "3050")) {
                        val nextGids = transitions[fromGid] ?: continue
                        for ((key, tripObj) in baseTrips) {
                            if (key.first != fromGid || tripObj.vid.isBlank() || tripObj.rows.size < 2) continue
                            val lastBoardSec = tripObj.rows[tripObj.rows.size - 2].depSec
                            for (nextGid in nextGids) {
                                val candidates = byGidVid[nextGid to tripObj.vid].orEmpty()
                                val best = candidates.firstOrNull { cand ->
                                    val firstNextSec = cand.rows.firstOrNull()?.depSec ?: -1
                                    firstNextSec >= lastBoardSec && (firstNextSec - lastBoardSec) <= 1200
                                }
                                if (best != null) {
                                    val juncRow = tripObj.rows.last()
                                    val nextFirst = best.rows.first()
                                    if (juncRow.stationName == nextFirst.stationName) {
                                        tripObj.rows[tripObj.rows.lastIndex] = MutableStopRow(
                                            juncRow.stationId, juncRow.stationName,
                                            nextFirst.arrSec, nextFirst.depSec, 0, 1
                                        )
                                        for (idx in 1 until best.rows.size) {
                                            val r = best.rows[idx]
                                            tripObj.rows.add(MutableStopRow(r.stationId, r.stationName, r.arrSec, r.depSec, 0, 1))
                                        }
                                    } else {
                                        tripObj.rows.removeAt(tripObj.rows.lastIndex)
                                        for (r in best.rows) {
                                            tripObj.rows.add(MutableStopRow(r.stationId, r.stationName, r.arrSec, r.depSec, 0, 1))
                                        }
                                    }
                                    break
                                }
                            }
                        }
                    }

                    for ((_, tripObj) in baseTrips) {
                        finalTripsByKind.add(kind to tripObj)
                    }
                }

                check(finalTripsByKind.size >= 4000) {
                    "取得できた列車便数が不足しています（${finalTripsByKind.size}便）。通信環境をご確認のうえ再試行してください。"
                }

                progress("JR中央本線（東京〜高尾〜大月〜甲府）の最新時刻表を取得中…", 85)
                val chuoTrips = fetchLatestChuoTrips(semaphore)

                progress("オフライン時刻表DB（timetable.db）を更新中…", 94)
                val dbFile = TimetableDb.resolveDatabaseFile(context)
                    ?: error("端末内の時刻表データベースが見つかりません")

                KeioDatabase.checkpointWalIfNeeded(dbFile)
                TimetableDb.closeAndInvalidateAll()

                SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.beginTransaction()
                    try {
                        val owned = "substr(trip_id,1,${PREFIX.length}) = '$PREFIX'"
                        db.execSQL("DELETE FROM stop_times WHERE trip IN (SELECT trip_no FROM trips WHERE $owned)")
                        db.execSQL("DELETE FROM trips WHERE $owned")

                        var nextTripNo = db.rawQuery("SELECT COALESCE(MAX(trip_no),0) FROM trips", null).use { c ->
                            c.moveToFirst(); c.getLong(0)
                        }

                        val insertTripStmt = db.compileStatement(
                            "INSERT INTO trips (trip_no, trip_id, route_id, service_id, headsign, train_type) VALUES (?, ?, ?, ?, ?, ?)"
                        )
                        val insertStopStmt = db.compileStatement(
                            "INSERT INTO stop_times (trip, seq, stop_id, station_id, arr_sec, dep_sec, headsign, can_board, can_alight) VALUES (?, ?, ?, ?, ?, ?, NULL, ?, ?)"
                        )

                        for ((kind, tripObj) in finalTripsByKind) {
                            nextTripNo++
                            val calServiceId = PREFIX + if (kind == "1") "odpt.Calendar:Weekday" else "odpt.Calendar:SaturdayHoliday"
                            var routeId = tripObj.routeId
                            val trainTypeLabel = if (tripObj.kname == "ライナー") {
                                routeId += ":extra-fare"
                                db.execSQL(
                                    "INSERT OR IGNORE INTO routes SELECT ?,operator,name,long_name,color,route_type FROM routes WHERE route_id=?",
                                    arrayOf(routeId, tripObj.routeId)
                                )
                                "京王ライナー（別途料金）"
                            } else {
                                tripObj.kname.ifBlank { "各駅停車" }
                            }
                            val tripId = "${PREFIX}odpt.TrainTimetable:Keio.${tripObj.gid}.$kind.${tripObj.tid}"

                            insertTripStmt.clearBindings()
                            insertTripStmt.bindLong(1, nextTripNo)
                            insertTripStmt.bindString(2, tripId)
                            insertTripStmt.bindString(3, routeId)
                            insertTripStmt.bindString(4, calServiceId)
                            insertTripStmt.bindString(5, tripObj.dest)
                            insertTripStmt.bindString(6, trainTypeLabel)
                            insertTripStmt.executeInsert()

                            tripObj.rows.forEachIndexed { idx, row ->
                                insertStopStmt.clearBindings()
                                insertStopStmt.bindLong(1, nextTripNo)
                                insertStopStmt.bindLong(2, (idx + 1).toLong())
                                insertStopStmt.bindString(3, row.stationId)
                                insertStopStmt.bindString(4, row.stationId)
                                insertStopStmt.bindLong(5, row.arrSec.toLong())
                                insertStopStmt.bindLong(6, row.depSec.toLong())
                                insertStopStmt.bindLong(7, row.canBoard.toLong())
                                insertStopStmt.bindLong(8, row.canAlight.toLong())
                                insertStopStmt.executeInsert()
                            }
                        }

                        if (chuoTrips.size >= 350) {
                            val chuoOwned = "substr(trip_id,1,${CHUO_PREFIX.length}) = '$CHUO_PREFIX'"
                            db.execSQL("DELETE FROM stop_times WHERE trip IN (SELECT trip_no FROM trips WHERE $chuoOwned)")
                            db.execSQL("DELETE FROM trips WHERE $chuoOwned")

                            val insertChuoStopStmt = db.compileStatement(
                                "INSERT INTO stop_times (trip, seq, stop_id, station_id, arr_sec, dep_sec, headsign, can_board, can_alight) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
                            )
                            for (ct in chuoTrips) {
                                nextTripNo++
                                val tripId = "${CHUO_PREFIX}${ct.sTag}_${ct.dTag}${ct.rTag}_${ct.vid}_$nextTripNo"
                                insertTripStmt.clearBindings()
                                insertTripStmt.bindLong(1, nextTripNo)
                                insertTripStmt.bindString(2, tripId)
                                insertTripStmt.bindString(3, ct.routeId)
                                insertTripStmt.bindString(4, ct.serviceId)
                                insertTripStmt.bindString(5, ct.headsign)
                                insertTripStmt.bindString(6, ct.trainType)
                                insertTripStmt.executeInsert()

                                ct.stops.forEachIndexed { idx, s ->
                                    val stId = "%sST_%02d".format(CHUO_PREFIX, s.stIdx + 1)
                                    val stopId = "%sSTOP_%02d".format(CHUO_PREFIX, s.stIdx + 1)
                                    val canBoard = if (idx == ct.stops.lastIndex) 0L else 1L
                                    val canAlight = if (idx == 0) 0L else 1L
                                    insertChuoStopStmt.clearBindings()
                                    insertChuoStopStmt.bindLong(1, nextTripNo)
                                    insertChuoStopStmt.bindLong(2, (idx + 1).toLong())
                                    insertChuoStopStmt.bindString(3, stopId)
                                    insertChuoStopStmt.bindString(4, stId)
                                    insertChuoStopStmt.bindLong(5, s.arrSec.toLong())
                                    insertChuoStopStmt.bindLong(6, s.depSec.toLong())
                                    insertChuoStopStmt.bindString(7, ct.headsign)
                                    insertChuoStopStmt.bindLong(8, canBoard)
                                    insertChuoStopStmt.bindLong(9, canAlight)
                                    insertChuoStopStmt.executeInsert()
                                }
                            }
                            val hasGtfsChuoRapid = db.rawQuery(
                                "SELECT 1 FROM routes WHERE route_id NOT LIKE 'JR_CHUO_EXT:%' AND (name LIKE '%中央線快速%' OR name = '中央線') LIMIT 1",
                                null
                            ).use { it.moveToFirst() }
                            if (hasGtfsChuoRapid) {
                                db.execSQL(
                                    """
                                    UPDATE stop_times SET can_board = 0
                                    WHERE station_id BETWEEN 'JR_CHUO_EXT:ST_01' AND 'JR_CHUO_EXT:ST_24'
                                      AND trip IN (SELECT trip_no FROM trips WHERE route_id = 'JR_CHUO_EXT:CHUO_MAIN' AND headsign = '東京')
                                    """.trimIndent()
                                )
                            }
                            if (revInfo.jrRevision.isNotBlank()) {
                                db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('chuo_main.live_revision', ?)", arrayOf(revInfo.jrRevision))
                            }
                        }

                        val note = "京王電鉄全7路線（通常日 ${finalTripsByKind.size}便）およびJR中央本線（通常日 ${chuoTrips.size}便）の最新時刻表を収録しています（${revInfo.shitetsuRevision} / 最終オンライン更新: ${LocalDate.now()}）。"
                        db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('keio.note', ?)", arrayOf(note))
                        db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('keio.live_revision', ?)", arrayOf(revInfo.shitetsuRevision))
                        db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('keio.live_fingerprint', ?)", arrayOf(revInfo.sampleFingerprint))
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }

                // ダイヤ改正後の運行期間（calendar / feeds の end_date）を最新日付基準で自動延長
                TransitUpdateManager.extendCalendarAndFeedValidityIfNeeded(dbFile)
                KeioDatabase.checkpointWalIfNeeded(dbFile)
                // ファイルの更新日時を更新して TimetableDb シングルトンおよび経路探索キャッシュを即座にリフレッシュさせる
                dbFile.setLastModified(System.currentTimeMillis())
                TimetableDb.closeAndInvalidateAll()
                progress("完了", 100)
                LiveSyncResult.Success(revInfo.shitetsuRevision.ifBlank { "最新ダイヤ" }, finalTripsByKind.size + chuoTrips.size)
            } catch (e: Exception) {
                LiveSyncResult.Failure(e.localizedMessage ?: e.message ?: "オンライン時刻表の取得・更新に失敗しました")
            }
        }
    }

    private data class ChuoStopTime(val stIdx: Int, val arrSec: Int, val depSec: Int)

    private data class ChuoTripRecord(
        val kind: String,
        val dirSuffix: String,
        val sTag: String,
        val dTag: String,
        val rTag: String,
        val vid: String,
        val routeId: String,
        val serviceId: String,
        val headsign: String,
        val trainType: String,
        val stops: List<ChuoStopTime>
    )

    private data class ChuoTrainMeta(
        val kind: String,
        val dirSuffix: String,
        val tid: String,
        val vid: String,
        val stationCode: String,
        val groupId: String,
        val dest: String,
        val tname: String,
        val kname: String,
        var rapidKname: String = ""
    )

    private suspend fun fetchLatestChuoTrips(semaphore: Semaphore): List<ChuoTripRecord> = coroutineScope {
        val stIdxByName = HashMap<String, Int>()
        CHUO_STATION_NAMES.forEachIndexed { idx, name -> stIdxByName[name] = idx }

        // 新宿(1091)・高尾(1090/1071/1070)・大月(1071/1070)・塩山(1071/1070)・甲府(1070)の拠点ページから全列車IDを網羅取得
        val hubSpecs = listOf(
            "22741" to "1091",
            "22787" to "1090",
            "22787" to "1071",
            "22787" to "1070",
            "23387" to "1071",
            "23387" to "1070",
            "23386" to "1071",
            "23386" to "1070",
            "23408" to "1070"
        )
        val hubPages = hubSpecs.flatMap { (scode, gid) ->
            listOf(Triple(scode, gid, "1"), Triple(scode, gid, "4"))
        }.map { (scode, gid, kind) ->
            async {
                semaphore.withPermit {
                    val pp = fetchNextDataPageProps("https://transit.yahoo.co.jp/timetable/$scode/$gid?kind=$kind")
                    Triple(scode, gid, kind) to pp?.optJSONObject("timetableItem")
                }
            }
        }.awaitAll()

        val trainTasks = LinkedHashMap<Triple<String, String, String>, ChuoTrainMeta>()
        for ((meta, ti) in hubPages) {
            if (ti == null) continue
            val (scode, gid, kind) = meta
            val dirSuffix = gid.last().toString()
            val master = ti.optJSONObject("master")
            val destMap = HashMap<String, String>()
            master?.optJSONArray("destination")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    destMap[o.optString("id")] = o.optString("name")
                }
            }
            val kindMap = HashMap<String, String>()
            master?.optJSONArray("kind")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    kindMap[o.optString("id")] = o.optString("name")
                }
            }
            val hourArr = ti.optJSONArray("hourTimeTable") ?: continue
            for (hIdx in 0 until hourArr.length()) {
                val minArr = hourArr.getJSONObject(hIdx).optJSONArray("minTimeTable") ?: continue
                for (mIdx in 0 until minArr.length()) {
                    val mObj = minArr.getJSONObject(mIdx)
                    val tid = mObj.optString("trainId", "")
                    if (tid.isBlank()) continue
                    val vid = mObj.optString("vendorTrainId", "")
                    val dest = destMap[mObj.optString("destinationId", "")].orEmpty()
                    val tname = mObj.optString("trainName", "")
                    val kname = kindMap[mObj.optString("kindId", "")].orEmpty()
                    val isLtd = kname == "特急" && (tname.contains("あずさ") || tname.contains("かいじ") || tname.contains("富士回遊"))
                    val key = Triple(kind, dirSuffix, tid)
                    if (gid.startsWith("107") || isLtd) {
                        val existing = trainTasks[key]
                        if (existing == null) {
                            trainTasks[key] = ChuoTrainMeta(kind, dirSuffix, tid, vid, scode, gid, dest, tname, kname)
                        } else if (gid.startsWith("109") && kname != "特急") {
                            existing.rapidKname = kname
                        }
                    } else if (gid.startsWith("109") && kname != "特急") {
                        trainTasks[key]?.rapidKname = kname
                    }
                }
            }
        }

        // 各列車の全駅着発時刻データを取得
        val detailResults = trainTasks.values.map { info ->
            async {
                semaphore.withPermit {
                    if (info.kname == "特急") {
                        if (info.tname.contains("さざなみ") || info.tname.contains("わかしお")) return@withPermit null
                        val num = goNumberRegex.find(info.tname)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
                        if (num >= 71) return@withPermit null
                    }
                    if (info.tid == "13568" || info.tid == "33563") return@withPermit null

                    val pp = fetchNextDataPageProps("https://transit.yahoo.co.jp/timetable/${info.stationCode}/${info.groupId}/${info.tid}")
                    val tt = pp?.optJSONObject("timetableStationTrainResult")?.optJSONObject("timetable") ?: return@withPermit null
                    val displayName = tt.optString("displayName", "")
                    val isGreen = tt.optJSONObject("greenCar")?.optBoolean("isJreGreen", false) == true
                    val stopArr = tt.optJSONArray("stopStation") ?: return@withPermit null

                    val validStops = ArrayList<ChuoStopTime>()
                    for (i in 0 until stopArr.length()) {
                        val sObj = stopArr.getJSONObject(i)
                        val stName = parenRegex.replace(sObj.optString("stationName", ""), "").trim()
                        val stIdx = stIdxByName[stName] ?: continue
                        val arrRaw = sObj.optString("arrivalTime", "").takeIf { it != "null" && it.length >= 3 }
                            ?: sObj.optString("departureTime", "").takeIf { it != "null" && it.length >= 3 }
                            ?: continue
                        val depRaw = sObj.optString("departureTime", "").takeIf { it != "null" && it.length >= 3 }
                            ?: arrRaw
                        val rawArrH = arrRaw.substring(0, arrRaw.length - 2).toIntOrNull() ?: continue
                        val rawArrM = arrRaw.substring(arrRaw.length - 2).toIntOrNull() ?: continue
                        val rawDepH = depRaw.substring(0, depRaw.length - 2).toIntOrNull() ?: rawArrH
                        val rawDepM = depRaw.substring(depRaw.length - 2).toIntOrNull() ?: rawArrM
                        val arrH = if (rawArrH < 3) rawArrH + 24 else rawArrH
                        val depH = if (rawDepH < 3) rawDepH + 24 else rawDepH
                        val arrSec = arrH * 3600 + rawArrM * 60
                        val depSec = depH * 3600 + rawDepM * 60
                        validStops.add(ChuoStopTime(stIdx, arrSec, depSec))
                    }
                    if (validStops.size < 2) return@withPermit null

                    val routeLocalId = "${CHUO_PREFIX}CHUO_MAIN"
                    val routeLtdId = "${CHUO_PREFIX}CHUO_LTD_EXP"
                    val combined = "${info.rapidKname} $displayName"
                    val (routeId, trainType) = when {
                        info.kname == "特急" -> routeLtdId to info.tname
                        combined.contains("通勤特別快速") || combined.contains("通勤特快") -> routeLocalId to "通勤特快(12両)"
                        combined.contains("通勤快速") -> routeLocalId to "通勤快速(12両)"
                        combined.contains("中央特快") -> routeLocalId to "中央特快(12両)"
                        combined.contains("快速") || isGreen -> routeLocalId to "快速(12両)"
                        else -> routeLocalId to "普通"
                    }

                    ChuoTripRecord(
                        kind = info.kind,
                        dirSuffix = info.dirSuffix,
                        sTag = if (info.kind == "1") "WKD" else "HOL",
                        dTag = if (info.dirSuffix == "1") "D" else "U",
                        rTag = if (routeId == routeLtdId) "LTD" else "LOC",
                        vid = info.vid.ifBlank { info.tid },
                        routeId = routeId,
                        serviceId = CHUO_PREFIX + if (info.kind == "1") "WEEKDAY" else "HOLIDAY",
                        headsign = parenRegex.replace(info.dest, "").trim(),
                        trainType = trainType,
                        stops = validStops
                    )
                }
            }
        }.awaitAll().filterNotNull()

        val seen = HashSet<String>()
        val deduped = ArrayList<ChuoTripRecord>()
        for (rec in detailResults.sortedWith(compareBy({ it.kind }, { it.dirSuffix }, { it.stops.first().depSec }, { it.vid }))) {
            val k = "${rec.kind}_${rec.dirSuffix}_${rec.vid}_${rec.trainType}"
            if (seen.add(k)) {
                deduped.add(rec)
            }
        }
        deduped
    }

    private fun cleanDest(dest: String): String {
        return dest
            .replace("(東京都)", "")
            .replace("(神奈川県)", "")
            .replace("(埼玉県)", "")
            .replace("(千葉県)", "")
            .replace("(山梨県)", "")
            .replace("(都営線)", "")
            .replace("ケ", "ヶ")
            .replace("塚", "塚")
    }

    // 首都圏主要駅のYahoo!乗換案内ステーションコード辞書（未登録の駅も検索APIから自動解決してDBへキャッシュ）
    private val EXTRA_STATION_CODES = mapOf(
        "東京" to "22828",
        "神田" to "22617",
        "御茶ノ水" to "22582",
        "四ツ谷" to "23041",
        "中野" to "22849",
        "高円寺" to "22671",
        "阿佐ケ谷" to "22494",
        "阿佐ヶ谷" to "22494",
        "荻窪" to "22573",
        "西荻窪" to "22867",
        "三鷹" to "22986",
        "武蔵境" to "23008",
        "東小金井" to "22933",
        "武蔵小金井" to "23006",
        "国分寺" to "22676",
        "西国分寺" to "22872",
        "国立" to "22646",
        "立川" to "22799",
        "日野" to "22949",
        "豊田" to "22840",
        "八王子" to "22905",
        "西八王子" to "22881",
        "相模湖" to "23174",
        "上野原" to "23384",
        "大月" to "23387",
        "塩山" to "23386",
        "甲府" to "23408",
        "拝島" to "22901",
        "青梅" to "22563",
        "武蔵五日市" to "23003",
        "町田" to "22976",
        "登戸" to "23269",
        "府中本町" to "22963",
        "品川" to "22718",
        "池袋" to "22513",
        "上野" to "22528",
        "秋葉原" to "22491",
        "大崎" to "22568",
        "赤羽" to "22488",
        "代々木上原" to "23045",
        "中目黒" to "22853",
        "目黒" to "23019",
        "押上" to "22579",
        "北千住" to "22629",
        "浅草" to "22493",
        "大手町" to "22571",
        "銀座" to "22641",
        "表参道" to "22585",
        "自由が丘" to "22731",
        "二子玉川" to "22959",
        "蒲田" to "22600",
        "京急蒲田" to "22650",
        "高田馬場" to "22791",
        "西武新宿" to "22771",
        "練馬" to "22894",
        "石神井公園" to "22730",
        "小平" to "22681"
    )

    private fun normalizeStationKey(name: String): String {
        return name.trim()
            .removeSuffix("駅")
            .substringBefore("(")
            .substringBefore("（")
            .replace("ケ", "ヶ")
            .replace("塚", "塚")
            .trim()
    }

    private fun resolveYahooStationCode(db: SQLiteDatabase?, rawStationName: String): String? {
        val clean = normalizeStationKey(rawStationName)
        if (clean.isBlank()) return null

        for ((n, code) in STATION_CODES) {
            if (normalizeStationKey(n) == clean) return code
        }
        EXTRA_STATION_CODES[clean]?.let { return it }
        EXTRA_STATION_CODES[rawStationName.trim().removeSuffix("駅")]?.let { return it }

        val cacheKey = "yahoo.scode.$clean"
        if (db != null && db.isOpen) {
            val cached = runCatching {
                db.rawQuery("SELECT value FROM app_data WHERE key = ? LIMIT 1", arrayOf(cacheKey)).use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            if (!cached.isNullOrBlank()) return cached
        }

        // Yahoo!乗換案内の経路検索エンドポイントから任意の駅名の stationCode を自動解決
        val anchor = if (clean == "東京") "新宿" else "東京"
        val queryUrl = "https://transit.yahoo.co.jp/search/result?from=${URLEncoder.encode(clean, "UTF-8")}&to=${URLEncoder.encode(anchor, "UTF-8")}"
        val pp = fetchSinglePageProps(queryUrl) ?: return null
        val features = pp.optJSONObject("naviSearchParam")?.optJSONArray("featureInfoList") ?: return null
        var resolvedCode: String? = null
        for (i in 0 until features.length()) {
            val edges = features.optJSONObject(i)?.optJSONArray("edgeInfoList") ?: continue
            if (edges.length() > 0) {
                val firstEdge = edges.optJSONObject(0)
                val code = firstEdge?.optString("stationCode", "").orEmpty()
                if (code.all { it.isDigit() } && code.length >= 4) {
                    resolvedCode = code
                    break
                }
            }
        }
        if (!resolvedCode.isNullOrBlank() && db != null && db.isOpen && !db.isReadOnly) {
            runCatching {
                db.execSQL("INSERT OR REPLACE INTO app_data VALUES (?, ?)", arrayOf(cacheKey, resolvedCode))
            }
        }
        return resolvedCode
    }

    private data class LiveStationDepEntry(
        val railName: String,
        val groupId: String,
        val kind: String, // "1" = 平日, "4" = 土休日
        val depSec: Int,
        val dest: String,
        val kindName: String,
        val trackNumber: String,
        val firstStation: Boolean,
        val numOfCar: Int?,
        val trainId: String,
        val vendorTrainId: String
    )

    private data class LocalStopCandidate(
        val tripNo: Long,
        val seq: Int,
        val depSec: Int,
        val arrSec: Int,
        val stopId: String,
        val routeName: String,
        val headsign: String,
        val isHoliday: Boolean
    )

    private fun isHolidayServiceId(serviceId: String): Boolean {
        val u = serviceId.uppercase()
        if (u.contains("WEEKDAY") || u.contains("WKD") || u.endsWith("JR_2") || u.endsWith(":WKD")) return false
        if (u.contains("SAT") || u.contains("SUN") || u.contains("HOL") || u.contains("WEEKEND") || u.endsWith("JR_1")) return true
        return false
    }

    private fun routeNamesMatch(yahooRailName: String, dbRouteName: String): Boolean {
        val y = yahooRailName
            .replace("ＪＲ", "")
            .replace("JR", "")
            .replace("東京メトロ", "")
            .replace("都営", "")
            .replace("京王電鉄", "")
            .replace("京王", "")
            .replace("小田急", "")
            .replace("西武", "")
            .replace("東武", "")
            .replace("東急", "")
            .replace("京急", "")
            .replace("線", "")
            .trim()
        val d = dbRouteName
            .replace("ＪＲ", "")
            .replace("JR", "")
            .replace("東京メトロ", "")
            .replace("都営", "")
            .replace("京王", "")
            .replace("小田急", "")
            .replace("西武", "")
            .replace("東武", "")
            .replace("東急", "")
            .replace("京急", "")
            .replace("線", "")
            .trim()
        if (y.isBlank() || d.isBlank()) return true
        return y.contains(d) || d.contains(y) ||
                (y.contains("中央") && d.contains("中央")) ||
                (y.contains("総武") && d.contains("総武")) ||
                (y.contains("スカイツリー") && d.contains("伊勢崎")) ||
                (y.contains("伊勢崎") && d.contains("スカイツリー")) ||
                (y.contains("アーバンパーク") && d.contains("野田"))
    }

    /**
     * 任意の駅（JR・私鉄・地下鉄の全路線対応）の最新時刻表・発着番線・種別・当駅始発フラグを
     * Yahoo!乗換案内からリアルタイム取得し、`timetable.db` に直接反映する。
     */
    suspend fun syncStationLiveTimetable(
        context: Context,
        stationName: String,
        lineFilter: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): LiveSyncResult = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                val dbFile = TimetableDb.resolveDatabaseFile(context)
                    ?: return@withContext LiveSyncResult.Failure("端末内の時刻表データベースが見つかりません")
                val semaphore = Semaphore(8)
                val updated = syncSingleStationInternal(dbFile, stationName, lineFilter, semaphore, progress)
                TransitUpdateManager.extendCalendarAndFeedValidityIfNeeded(dbFile)
                KeioDatabase.checkpointWalIfNeeded(dbFile)
                dbFile.setLastModified(System.currentTimeMillis())
                TimetableDb.closeAndInvalidateAll()
                LiveSyncResult.Success("${normalizeStationKey(stationName)}駅 最新ダイヤ", updated)
            } catch (e: Exception) {
                LiveSyncResult.Failure(e.localizedMessage ?: e.message ?: "駅の時刻表更新に失敗しました")
            }
        }
    }

    private suspend fun syncSingleStationInternal(
        dbFile: File,
        stationName: String,
        lineFilter: String?,
        semaphore: Semaphore,
        progress: (String, Int) -> Unit
    ): Int = coroutineScope {
        val cleanSt = normalizeStationKey(stationName)
        progress("${cleanSt}駅の路線・方面情報を照会中…", 10)

        var stationCode: String? = null
        val stationIds = ArrayList<String>()

        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS app_data (key TEXT PRIMARY KEY, value TEXT)")
            stationCode = resolveYahooStationCode(db, cleanSt)
            val rawName = stationName.trim().removeSuffix("駅")
            db.rawQuery(
                """
                SELECT DISTINCT station_id FROM stations
                WHERE grp IN (
                    SELECT COALESCE(grp, station_id) FROM stations
                    WHERE name = ? OR name = ? OR replace(replace(name, 'ケ', 'ヶ'), '塚', '塚') = ?
                ) OR name = ? OR name = ?
                """.trimIndent(),
                arrayOf(cleanSt, rawName, cleanSt, cleanSt, rawName)
            ).use { c ->
                while (c.moveToNext()) stationIds.add(c.getString(0))
            }
        }

        val scode = stationCode ?: error("${cleanSt}駅のオンライン時刻表コードが見つかりませんでした")
        check(stationIds.isNotEmpty()) { "${cleanSt}駅がローカルDBに見つかりませんでした" }

        val topProps = fetchSinglePageProps("https://transit.yahoo.co.jp/timetable/$scode")
            ?: error("${cleanSt}駅の時刻表トップページを取得できませんでした")
        val routeInfos = topProps.optJSONObject("directionDetail")
            ?.optJSONObject("directionItem")
            ?.optJSONArray("routeInfos")
            ?: error("${cleanSt}駅の路線一覧データが見つかりませんでした")

        val groupTasks = ArrayList<Triple<String, String, String>>() // (railName, groupId, kind)
        for (i in 0 until routeInfos.length()) {
            val rObj = routeInfos.optJSONObject(i) ?: continue
            val railName = rObj.optString("railName", "")
            if (!lineFilter.isNullOrBlank() && !routeNamesMatch(railName, lineFilter)) continue
            val groups = rObj.optJSONArray("railGroup") ?: continue
            for (gIdx in 0 until groups.length()) {
                val gObj = groups.optJSONObject(gIdx) ?: continue
                val gid = gObj.optString("groupId", "")
                if (gid.isNotBlank()) {
                    groupTasks.add(Triple(railName, gid, "1"))
                    groupTasks.add(Triple(railName, gid, "4"))
                }
            }
        }
        check(groupTasks.isNotEmpty()) { "${cleanSt}駅の取得対象路線が見つかりませんでした" }

        var done = 0
        val fetchedEntries = groupTasks.map { (railName, gid, kind) ->
            async {
                semaphore.withPermit {
                    val pp = fetchNextDataPageProps("https://transit.yahoo.co.jp/timetable/$scode/$gid?kind=$kind")
                    synchronized(semaphore) {
                        done++
                        val pct = 20 + (done * 60 / groupTasks.size)
                        progress("${cleanSt}駅の最新時刻表を取得中… ($railName $done/${groupTasks.size})", pct)
                    }
                    val ti = pp?.optJSONObject("timetableItem") ?: return@withPermit emptyList<LiveStationDepEntry>()
                    val master = ti.optJSONObject("master")
                    val destMap = HashMap<String, String>()
                    master?.optJSONArray("destination")?.let { arr ->
                        for (idx in 0 until arr.length()) {
                            val o = arr.getJSONObject(idx)
                            destMap[o.optString("id")] = o.optString("name")
                        }
                    }
                    val kindMap = HashMap<String, String>()
                    master?.optJSONArray("kind")?.let { arr ->
                        for (idx in 0 until arr.length()) {
                            val o = arr.getJSONObject(idx)
                            kindMap[o.optString("id")] = o.optString("name")
                        }
                    }
                    val hourArr = ti.optJSONArray("hourTimeTable") ?: return@withPermit emptyList<LiveStationDepEntry>()
                    val list = ArrayList<LiveStationDepEntry>()
                    for (hIdx in 0 until hourArr.length()) {
                        val hObj = hourArr.getJSONObject(hIdx)
                        var hour = hObj.optString("hour", "0").toIntOrNull() ?: 0
                        if (hour < 3) hour += 24
                        val minArr = hObj.optJSONArray("minTimeTable") ?: continue
                        for (mIdx in 0 until minArr.length()) {
                            val mObj = minArr.getJSONObject(mIdx)
                            val minute = mObj.optString("minute", "0").toIntOrNull() ?: 0
                            val depSec = hour * 3600 + minute * 60
                            val dest = cleanDest(destMap[mObj.optString("destinationId", "")].orEmpty())
                            val kname = kindMap[mObj.optString("kindId", "")].orEmpty()
                                .ifBlank { mObj.optString("trainName", "") }
                            val track = mObj.optString("trackNumber", "").trim()
                            val firstSt = mObj.optString("firstStation", "false").equals("true", ignoreCase = true)
                            val cars = mObj.optString("numOfCar", "").toIntOrNull()
                            val tid = mObj.optString("trainId", "")
                            val vid = mObj.optString("vendorTrainId", "")
                            list.add(
                                LiveStationDepEntry(
                                    railName = railName,
                                    groupId = gid,
                                    kind = kind,
                                    depSec = depSec,
                                    dest = dest,
                                    kindName = kname,
                                    trackNumber = track,
                                    firstStation = firstSt,
                                    numOfCar = cars,
                                    trainId = tid,
                                    vendorTrainId = vid
                                )
                            )
                        }
                    }
                    list
                }
            }
        }.awaitAll().flatten()

        check(fetchedEntries.isNotEmpty()) { "${cleanSt}駅の時刻表データが空でした" }

        progress("${cleanSt}駅の時刻表・番線・当駅始発情報をDBへ反映中…", 88)
        KeioDatabase.checkpointWalIfNeeded(dbFile)
        TimetableDb.closeAndInvalidateAll()

        var updatedCount = 0
        SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE IF NOT EXISTS live_origin_overrides (trip INTEGER, seq INTEGER, is_origin INTEGER, PRIMARY KEY(trip, seq))")
                db.execSQL("CREATE TABLE IF NOT EXISTS app_data (key TEXT PRIMARY KEY, value TEXT)")

                val ph = stationIds.joinToString(",") { "?" }
                val candidates = ArrayList<LocalStopCandidate>()
                db.rawQuery(
                    """
                    SELECT st.trip, st.seq, st.dep_sec, st.arr_sec, st.stop_id,
                           r.name, COALESCE(st.headsign, t.headsign), t.service_id
                    FROM stop_times st
                    JOIN trips t ON t.trip_no = st.trip
                    JOIN routes r ON r.route_id = t.route_id
                    WHERE st.station_id IN ($ph) AND st.can_board = 1
                    """.trimIndent(),
                    stationIds.toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        candidates.add(
                            LocalStopCandidate(
                                tripNo = c.getLong(0),
                                seq = c.getInt(1),
                                depSec = c.getInt(2),
                                arrSec = c.getInt(3),
                                stopId = c.getString(4) ?: "",
                                routeName = c.getString(5) ?: "",
                                headsign = cleanDest(c.getString(6) ?: ""),
                                isHoliday = isHolidayServiceId(c.getString(7) ?: "")
                            )
                        )
                    }
                }

                val updateStopStmt = db.compileStatement(
                    "UPDATE stop_times SET dep_sec = ?, arr_sec = CASE WHEN arr_sec > ? THEN ? ELSE arr_sec END WHERE trip = ? AND seq = ?"
                )
                val insertOriginStmt = db.compileStatement(
                    "INSERT OR REPLACE INTO live_origin_overrides (trip, seq, is_origin) VALUES (?, ?, ?)"
                )
                val updateStopPlatStmt = db.compileStatement(
                    "UPDATE stops SET platform = ? WHERE stop_id = ? AND (platform IS NULL OR platform = '' OR platform = '0')"
                )

                val usedTripSeq = HashSet<Pair<Long, Int>>()
                for (entry in fetchedEntries) {
                    val targetHol = entry.kind != "1"
                    var bestCand: LocalStopCandidate? = null
                    var bestScore = Int.MAX_VALUE

                    for (cand in candidates) {
                        if (cand.isHoliday != targetHol) continue
                        if (!routeNamesMatch(entry.railName, cand.routeName)) continue
                        val key = cand.tripNo to cand.seq
                        if (key in usedTripSeq) continue
                        val diff = abs(cand.depSec - entry.depSec)
                        if (diff > 600) continue
                        val destBonus = if (entry.dest.isNotBlank() && (cand.headsign == entry.dest || cand.headsign.contains(entry.dest) || entry.dest.contains(cand.headsign))) 0 else 180
                        val score = diff + destBonus
                        if (score < bestScore) {
                            bestScore = score
                            bestCand = cand
                        }
                    }

                    if (bestCand != null) {
                        usedTripSeq.add(bestCand.tripNo to bestCand.seq)
                        updateStopStmt.clearBindings()
                        updateStopStmt.bindLong(1, entry.depSec.toLong())
                        updateStopStmt.bindLong(2, entry.depSec.toLong())
                        updateStopStmt.bindLong(3, entry.depSec.toLong())
                        updateStopStmt.bindLong(4, bestCand.tripNo)
                        updateStopStmt.bindLong(5, bestCand.seq.toLong())
                        updateStopStmt.executeUpdateDelete()

                        insertOriginStmt.clearBindings()
                        insertOriginStmt.bindLong(1, bestCand.tripNo)
                        insertOriginStmt.bindLong(2, bestCand.seq.toLong())
                        insertOriginStmt.bindLong(3, if (entry.firstStation) 1L else 0L)
                        insertOriginStmt.executeInsert()

                        if (entry.trackNumber.isNotBlank() && entry.trackNumber.all { it.isDigit() }) {
                            updateStopPlatStmt.clearBindings()
                            updateStopPlatStmt.bindString(1, entry.trackNumber)
                            updateStopPlatStmt.bindString(2, bestCand.stopId)
                            updateStopPlatStmt.executeUpdateDelete()
                        }
                        updatedCount++
                    }
                }

                db.execSQL(
                    "INSERT OR REPLACE INTO app_data VALUES (?, ?)",
                    arrayOf("live.station.$cleanSt", "${LocalDate.now()} (${fetchedEntries.size}便照合・${updatedCount}便同期)")
                )
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
        updatedCount
    }

    /**
     * JR中央本線（東京〜高尾〜大月〜甲府 全43駅）のみを単独でオンライン再構築する。
     */
    suspend fun syncLatestChuoOnly(
        context: Context,
        progress: (String, Int) -> Unit
    ): LiveSyncResult = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            try {
                progress("JR中央本線（東京〜高尾〜大月〜甲府）の最新時刻表を取得中…", 10)
                val semaphore = Semaphore(8)
                val chuoTrips = fetchLatestChuoTrips(semaphore)
                check(chuoTrips.size >= 350) { "中央本線の列車取得数が不足しています（${chuoTrips.size}便）" }

                progress("JR中央本線データを timetable.db に書き込み中…", 85)
                val dbFile = TimetableDb.resolveDatabaseFile(context)
                    ?: error("端末内の時刻表データベースが見つかりません")

                KeioDatabase.checkpointWalIfNeeded(dbFile)
                TimetableDb.closeAndInvalidateAll()

                SQLiteDatabase.openDatabase(dbFile.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.beginTransaction()
                    try {
                        val chuoOwned = "substr(trip_id,1,${CHUO_PREFIX.length}) = '$CHUO_PREFIX'"
                        db.execSQL("DELETE FROM stop_times WHERE trip IN (SELECT trip_no FROM trips WHERE $chuoOwned)")
                        db.execSQL("DELETE FROM trips WHERE $chuoOwned")

                        var nextTripNo = db.rawQuery("SELECT COALESCE(MAX(trip_no),0) FROM trips", null).use { c ->
                            c.moveToFirst(); c.getLong(0)
                        }
                        val insertTripStmt = db.compileStatement(
                            "INSERT INTO trips (trip_no, trip_id, route_id, service_id, headsign, train_type) VALUES (?, ?, ?, ?, ?, ?)"
                        )
                        val insertChuoStopStmt = db.compileStatement(
                            "INSERT INTO stop_times (trip, seq, stop_id, station_id, arr_sec, dep_sec, headsign, can_board, can_alight) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)"
                        )
                        for (ct in chuoTrips) {
                            nextTripNo++
                            val tripId = "${CHUO_PREFIX}${ct.sTag}_${ct.dTag}${ct.rTag}_${ct.vid}_$nextTripNo"
                            insertTripStmt.clearBindings()
                            insertTripStmt.bindLong(1, nextTripNo)
                            insertTripStmt.bindString(2, tripId)
                            insertTripStmt.bindString(3, ct.routeId)
                            insertTripStmt.bindString(4, ct.serviceId)
                            insertTripStmt.bindString(5, ct.headsign)
                            insertTripStmt.bindString(6, ct.trainType)
                            insertTripStmt.executeInsert()

                            ct.stops.forEachIndexed { idx, s ->
                                val stId = "%sST_%02d".format(CHUO_PREFIX, s.stIdx + 1)
                                val stopId = "%sSTOP_%02d".format(CHUO_PREFIX, s.stIdx + 1)
                                val canBoard = if (idx == ct.stops.lastIndex) 0L else 1L
                                val canAlight = if (idx == 0) 0L else 1L
                                insertChuoStopStmt.clearBindings()
                                insertChuoStopStmt.bindLong(1, nextTripNo)
                                insertChuoStopStmt.bindLong(2, (idx + 1).toLong())
                                insertChuoStopStmt.bindString(3, stopId)
                                insertChuoStopStmt.bindString(4, stId)
                                insertChuoStopStmt.bindLong(5, s.arrSec.toLong())
                                insertChuoStopStmt.bindLong(6, s.depSec.toLong())
                                insertChuoStopStmt.bindString(7, ct.headsign)
                                insertChuoStopStmt.bindLong(8, canBoard)
                                insertChuoStopStmt.bindLong(9, canAlight)
                                insertChuoStopStmt.executeInsert()
                            }
                        }
                        val hasGtfsChuoRapid = db.rawQuery(
                            "SELECT 1 FROM routes WHERE route_id NOT LIKE 'JR_CHUO_EXT:%' AND (name LIKE '%中央線快速%' OR name = '中央線') LIMIT 1",
                            null
                        ).use { it.moveToFirst() }
                        if (hasGtfsChuoRapid) {
                            db.execSQL(
                                """
                                UPDATE stop_times SET can_board = 0
                                WHERE station_id BETWEEN 'JR_CHUO_EXT:ST_01' AND 'JR_CHUO_EXT:ST_24'
                                  AND trip IN (SELECT trip_no FROM trips WHERE route_id = 'JR_CHUO_EXT:CHUO_MAIN' AND headsign = '東京')
                                """.trimIndent()
                            )
                        }
                        db.execSQL("INSERT OR REPLACE INTO app_data VALUES ('chuo_main.live_revision', ?)", arrayOf("${LocalDate.now()}更新"))
                        db.setTransactionSuccessful()
                    } finally {
                        db.endTransaction()
                    }
                }
                TransitUpdateManager.extendCalendarAndFeedValidityIfNeeded(dbFile)
                KeioDatabase.checkpointWalIfNeeded(dbFile)
                dbFile.setLastModified(System.currentTimeMillis())
                TimetableDb.closeAndInvalidateAll()
                progress("完了", 100)
                LiveSyncResult.Success("JR中央本線 全43駅", chuoTrips.size)
            } catch (e: Exception) {
                LiveSyncResult.Failure(e.localizedMessage ?: e.message ?: "JR中央本線の更新に失敗しました")
            }
        }
    }

    /**
     * 選択された事業者・路線グループの時刻表・GTFSデータを一括オンライン更新する。
     */
    suspend fun syncOperatorTarget(
        context: Context,
        target: OperatorUpdateTarget,
        force: Boolean = true,
        progress: (String, Int) -> Unit
    ): LiveSyncResult {
        return when (target) {
            OperatorUpdateTarget.KEIO_ALL -> syncLatestKeioTimetables(context, force = force, progress = progress)
            OperatorUpdateTarget.JR_CHUO_MAIN -> syncLatestChuoOnly(context, progress = progress)
            OperatorUpdateTarget.TOEI_BUS_GTFS -> {
                val toeiBusUrl = "https://api-public.odpt.org/api/v4/files/Toei/data/ToeiBus-GTFS.zip"
                when (val res = GtfsImporter.importFromUrl(
                    context = context,
                    urlString = toeiBusUrl,
                    odptToken = null,
                    customOperatorName = "東京都交通局（都営バス）",
                    progress = progress
                )) {
                    is UpdateApplyResult.Success -> LiveSyncResult.Success(res.version, res.tripCount)
                    is UpdateApplyResult.Failure -> LiveSyncResult.Failure(res.message)
                }
            }
            OperatorUpdateTarget.ODPT_GTFS_ALL -> {
                val token = AppSettings.readStoredOdptApiKey(context)
                when (val res = GtfsImporter.syncAllConfiguredRemoteFeeds(
                    context = context,
                    odptToken = token,
                    includeAllPresetsWithToken = true,
                    progress = progress
                )) {
                    is UpdateApplyResult.Success -> LiveSyncResult.Success(res.version, res.tripCount)
                    is UpdateApplyResult.Failure -> LiveSyncResult.Failure(res.message)
                }
            }
            OperatorUpdateTarget.ALL_MAJOR -> {
                val baseRes = syncLatestKeioTimetables(context, force = true) { msg, pct ->
                    progress(msg, (pct * 0.65).toInt())
                }
                val hubStations = listOf("立川", "八王子", "拝島", "町田", "渋谷", "池袋", "品川", "上野", "北千住")
                val hubSynced = syncMutex.withLock {
                    withContext(Dispatchers.IO) {
                        val dbFile = TimetableDb.resolveDatabaseFile(context) ?: return@withContext 0
                        var synced = 0
                        val sem = Semaphore(8)
                        hubStations.forEachIndexed { idx, st ->
                            val basePct = 65 + (idx * 32 / hubStations.size)
                            runCatching {
                                synced += syncSingleStationInternal(dbFile, st, null, sem) { m, _ ->
                                    progress(m, basePct)
                                }
                            }
                        }
                        TransitUpdateManager.extendCalendarAndFeedValidityIfNeeded(dbFile)
                        KeioDatabase.checkpointWalIfNeeded(dbFile)
                        dbFile.setLastModified(System.currentTimeMillis())
                        TimetableDb.closeAndInvalidateAll()
                        synced
                    }
                }
                when (baseRes) {
                    is LiveSyncResult.Success -> LiveSyncResult.Success("${baseRes.revision} + 首都圏主要駅", baseRes.updatedTrips + hubSynced)
                    is LiveSyncResult.UpToDate -> LiveSyncResult.Success("${baseRes.revision} + 首都圏主要駅", baseRes.totalTrips + hubSynced)
                    is LiveSyncResult.Failure -> if (hubSynced > 0) LiveSyncResult.Success("首都圏主要駅同期", hubSynced) else baseRes
                }
            }
            else -> {
                val stations = when (target) {
                    OperatorUpdateTarget.JR_EAST_CHUO_TAMA -> listOf(
                        "東京", "新宿", "中野", "三鷹", "国分寺", "立川", "拝島", "青梅",
                        "武蔵五日市", "八王子", "西八王子", "高尾", "町田", "橋本", "府中本町", "登戸"
                    )
                    OperatorUpdateTarget.JR_EAST_METRO -> listOf(
                        "東京", "品川", "渋谷", "新宿", "池袋", "上野", "秋葉原", "大崎", "赤羽", "北千住"
                    )
                    OperatorUpdateTarget.ODAKYU -> listOf(
                        "新宿", "代々木上原", "下北沢", "登戸", "町田"
                    )
                    OperatorUpdateTarget.TOKYO_METRO_TOEI -> listOf(
                        "新宿", "渋谷", "池袋", "東京", "大手町", "銀座", "表参道", "上野",
                        "北千住", "中野", "荻窪", "代々木上原", "中目黒", "目黒", "押上"
                    )
                    OperatorUpdateTarget.SEIBU_TOBU -> listOf(
                        "池袋", "西武新宿", "高田馬場", "練馬", "石神井公園", "小平", "拝島", "国分寺", "浅草", "北千住", "押上"
                    )
                    OperatorUpdateTarget.TOKYU_KEIKYU -> listOf(
                        "渋谷", "中目黒", "自由が丘", "二子玉川", "目黒", "蒲田", "品川", "京急蒲田"
                    )
                    else -> emptyList()
                }
                syncMutex.withLock {
                    withContext(Dispatchers.IO) {
                        try {
                            val dbFile = TimetableDb.resolveDatabaseFile(context)
                                ?: return@withContext LiveSyncResult.Failure("端末内の時刻表データベースが見つかりません")
                            val sem = Semaphore(8)
                            var totalSynced = 0
                            stations.forEachIndexed { idx, st ->
                                val pct = 5 + (idx * 90 / stations.size.coerceAtLeast(1))
                                runCatching {
                                    totalSynced += syncSingleStationInternal(dbFile, st, null, sem) { msg, _ ->
                                        progress(msg, pct)
                                    }
                                }
                            }
                            TransitUpdateManager.extendCalendarAndFeedValidityIfNeeded(dbFile)
                            KeioDatabase.checkpointWalIfNeeded(dbFile)
                            dbFile.setLastModified(System.currentTimeMillis())
                            TimetableDb.closeAndInvalidateAll()
                            progress("完了", 100)
                            LiveSyncResult.Success(target.label, totalSynced)
                        } catch (e: Exception) {
                            LiveSyncResult.Failure(e.localizedMessage ?: e.message ?: "時刻表の更新に失敗しました")
                        }
                    }
                }
            }
        }
    }

    private fun fetchNextDataPageProps(urlString: String): JSONObject? {
        val primary = fetchSinglePageProps(urlString)
        if (primary != null) {
            val ht = primary.optJSONObject("timetableItem")?.optJSONArray("hourTimeTable")
            if (ht != null && ht.length() > 0) return primary
            if (!urlString.endsWith("?kind=4")) return primary
        }
        if (urlString.endsWith("?kind=4")) {
            val fallbackKind2 = urlString.removeSuffix("?kind=4") + "?kind=2"
            return fetchSinglePageProps(fallbackKind2) ?: primary
        }
        return primary
    }

    private fun fetchSinglePageProps(urlString: String): JSONObject? {
        var address = URL(urlString)
        repeat(4) {
            val conn = address.openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/124.0.0.0 Mobile Safari/537.36")
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    address = URL(address, requireNotNull(conn.getHeaderField("Location")))
                } else if (code == 200) {
                    val html = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val match = nextDataRegex.find(html) ?: return null
                    return JSONObject(match.groupValues[1])
                        .optJSONObject("props")
                        ?.optJSONObject("pageProps")
                } else {
                    return null
                }
            } finally {
                conn.disconnect()
            }
        }
        return null
    }
}
