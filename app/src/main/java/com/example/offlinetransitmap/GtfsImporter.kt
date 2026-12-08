package com.example.offlinetransitmap

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

data class GtfsStationRow(
    val stationId: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val kana: String,
    val grp: String,
    val kind: String
)

data class GtfsStopRow(
    val stopId: String,
    val stationId: String,
    val name: String,
    val platform: String,
    val zone: String?
)

data class GtfsRouteRow(
    val routeId: String,
    val operator: String,
    val name: String,
    val longName: String,
    val color: Int,
    val routeType: Int
)

data class GtfsCalendarRow(
    val serviceId: String,
    val startDate: Int,
    val endDate: Int,
    val mon: Int,
    val tue: Int,
    val wed: Int,
    val thu: Int,
    val fri: Int,
    val sat: Int,
    val sun: Int
)

data class GtfsCalendarDateRow(
    val serviceId: String,
    val date: Int,
    val exceptionType: Int
)

data class GtfsTripRow(
    val tripNo: Int,
    val tripId: String,
    val routeId: String,
    val serviceId: String,
    val headsign: String,
    val trainType: String
)

data class GtfsStopTimeRow(
    val trip: Int,
    val seq: Int,
    val stopId: String,
    val stationId: String,
    val arrSec: Int,
    val depSec: Int,
    val headsign: String?,
    val canBoard: Int,
    val canAlight: Int
)

data class GtfsFareRow(
    val routeId: String,
    val fromZone: String,
    val toZone: String,
    val price: Int
)

data class GtfsFrequencyRow(
    val tripId: String,
    val startSec: Int,
    val endSec: Int,
    val headwaySec: Int
)

data class GtfsOpenDataPreset(
    val id: String,
    val region: String,
    val operatorName: String,
    val prefix: String,
    val url: String,
    val description: String,
    val requiresOdptToken: Boolean = false
)

data class ParsedGtfsFeed(
    val prefix: String,
    val operatorName: String,
    val versionKey: String,
    val feedVersion: String,
    val startDate: Int,
    val endDate: Int,
    val validityText: String,
    val stations: List<GtfsStationRow>,
    val stops: List<GtfsStopRow>,
    val routes: List<GtfsRouteRow>,
    val calendars: List<GtfsCalendarRow>,
    val calendarDates: List<GtfsCalendarDateRow>,
    val trips: List<GtfsTripRow>,
    val stopTimes: List<GtfsStopTimeRow>,
    val fares: List<GtfsFareRow>,
    val note: String
)

/**
 * 標準GTFS / GTFS-JP (.zip) アーカイブをストリーミング解析し、
 * アプリの v5 時刻表スキーマ（stations, stops, routes, trips, stop_times, calendar, calendar_dates, fares, feeds）へ変換するパーサ。
 * - UTF-8 / UTF-8 BOM / Shift_JIS (MS932) 自動判別
 * - 複数ZIPバンドル（親ZIP内に複数のGTFS .zip が格納されたアーカイブ）の再帰展開・一括統合
 * - frequencies.txt（ヘッドウェイ・間隔運行定義）の実便展開
 * - calendar_dates.txt のみで運用される日本のバスGTFS（平日・土曜・日祝パターン）の高精度曜日推論
 * - 複数 agency_id・鉄バス混在フィードの路線別 operator / station kind 精密解決
 */
internal object GtfsFeedParser {

    /**
     * 公共交通オープンデータセンター（ODPT / GTFS-JP）等の代表的な公開GTFSフィードカタログ
     */
    val OPEN_DATA_PRESETS: List<GtfsOpenDataPreset> = listOf(
        GtfsOpenDataPreset(
            id = "toei_bus",
            region = "東京",
            operatorName = "都営バス（東京都交通局）",
            prefix = "GTFS_TOEI_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/Toei/data/ToeiBus-GTFS.zip",
            description = "都営バス全路線の公式GTFS-JPオープンデータ（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "nishitokyo_bus",
            region = "多摩・八王子",
            operatorName = "西東京バス",
            prefix = "GTFS_NISHITOKYO_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/NishiTokyoBus/NTBus.zip?date=current",
            description = "八王子・高尾・青梅・奥多摩エリアの西東京バス全系統（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "keio_bus",
            region = "東京・多摩",
            operatorName = "京王バス",
            prefix = KeioDatabase.BUS_PREFIX,
            url = "https://api.odpt.org/api/v4/files/odpt/KeioBus/AllLines.zip?date=current",
            description = "京王バス・京王電鉄バス全系統GTFS（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "odakyu_bus",
            region = "東京・神奈川",
            operatorName = "小田急バス",
            prefix = "GTFS_ODAKYU_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/OdakyuBus/AIILines.zip?date=current",
            description = "小田急バス全路線の公式GTFSデータ（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "kanto_bus",
            region = "東京・多摩",
            operatorName = "関東バス",
            prefix = "GTFS_KANTO_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/KantoBus/AllLines.zip?date=current",
            description = "中野・杉並・武蔵野・三鷹エリアの関東バス全線（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "yokohama_municipal",
            region = "神奈川",
            operatorName = "横浜市営バス",
            prefix = "GTFS_YOKOHAMA_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/YokohamaMunicipal/Bus.zip?date=current",
            description = "横浜市交通局（市営バス）全路線の公式GTFS（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "yokohama_subway",
            region = "神奈川",
            operatorName = "横浜市営地下鉄",
            prefix = "GTFS_YOKOHAMA_SUBWAY:",
            url = "https://api.odpt.org/api/v4/files/odpt/YokohamaMunicipal/Train.zip?date=current",
            description = "横浜市営地下鉄ブルーライン・グリーンライン公式GTFS（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "kawasaki_city_bus",
            region = "神奈川",
            operatorName = "川崎市バス",
            prefix = "GTFS_KAWASAKI_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/TransportationBureau_CityOfKawasaki/AllLines.zip?date=current",
            description = "川崎市交通局（市バス）全路線の公式GTFS（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "kawasaki_tsurumi",
            region = "神奈川",
            operatorName = "川崎鶴見臨港バス",
            prefix = "GTFS_RINKO_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/KawasakiTsurumiRinkoBus/allrinko.zip?date=current",
            description = "臨港バス全路線の公式GTFS（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "izuhakone_bus",
            region = "神奈川・静岡",
            operatorName = "伊豆箱根バス",
            prefix = "GTFS_IZUHAKONE_BUS:",
            url = "https://api.odpt.org/api/v4/files/odpt/IzuhakoneBus/IZHB.zip?date=current",
            description = "小田原・箱根・熱海・三島エリアの伊豆箱根バス全線（要ODPTトークン）",
            requiresOdptToken = true
        ),
        GtfsOpenDataPreset(
            id = "otone_kotsu",
            region = "茨城",
            operatorName = "大利根交通バス",
            prefix = "GTFS_OTONE_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/OtoneKotsu/AllLines.zip?date=current",
            description = "取手〜守谷・利根エリアの大利根交通バス公式GTFS（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "tsukubus",
            region = "茨城",
            operatorName = "つくば市 つくバス",
            prefix = "GTFS_TSUKUBUS:",
            url = "https://api.gtfs-data.jp/v2/organizations/tsukubacity/feeds/TSUKUBUS/files/feed.zip",
            description = "つくば市コミュニティバス「つくバス」全路線（GTFS-Data.jp・トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "tsuchiura_tsuchimaru",
            region = "茨城",
            operatorName = "土浦市 つちまるバス",
            prefix = "GTFS_TSUCHIMARU:",
            url = "https://api.gtfs-data.jp/v2/organizations/tsuchiuracity/feeds/tsuchimarubus/files/feed.zip",
            description = "土浦市コミュニティバス「つちまるバス」（GTFS-Data.jp・トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "hitachinaka_smile",
            region = "茨城",
            operatorName = "ひたちなか市 スマイルあおぞらバス",
            prefix = "GTFS_HITACHINAKA_BUS:",
            url = "https://api.gtfs-data.jp/v2/organizations/hitachinakacity/feeds/Hitachinaka-smileaozorabus/files/feed.zip",
            description = "勝田・那珂湊・阿字ヶ浦エリアのスマイルあおぞらバス（GTFS-Data.jp・トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "ryugasaki_comm",
            region = "茨城",
            operatorName = "龍ケ崎市コミュニティバス",
            prefix = "GTFS_RYUGASAKI_BUS:",
            url = "https://api.gtfs-data.jp/v2/organizations/ryugasakicity/feeds/Ryugasakishi-communitybus/files/feed.zip",
            description = "龍ケ崎市コミュニティバス全路線（GTFS-Data.jp・トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "tachikawa_kururin",
            region = "多摩",
            operatorName = "立川市 くるりんバス",
            prefix = "GTFS_KURURIN_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/TachikawaCity/kururin_bus_alllines.zip?date=current",
            description = "立川市コミュニティバス「くるりんバス」全ルート（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "kokubunji_bunbus",
            region = "多摩",
            operatorName = "国分寺市 ぶんバス",
            prefix = "GTFS_BUNBUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/KokubunjiCity/kokubunji_city_bunbus.zip?date=current",
            description = "国分寺市地域バス「ぶんバス」全ルート（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "kunitachi_kunikko",
            region = "多摩",
            operatorName = "国立市 くにっこ",
            prefix = "GTFS_KUNIKKO:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/KunitachiCity/kunitachi_city_kunikko.zip?date=current",
            description = "国立市コミュニティバス「くにっこ」全ルート（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "machida_city_bus",
            region = "多摩",
            operatorName = "町田市コミュニティバス",
            prefix = "GTFS_MACHIDA_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/MachidaCity/AllLines.zip?date=current",
            description = "町田市コミュニティバス・市民バス全ルート（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "akishima_abus",
            region = "多摩",
            operatorName = "昭島市 Aバス",
            prefix = "GTFS_AKISHIMA_BUS:",
            url = "https://api.gtfs-data.jp/v2/organizations/akishimacity/feeds/Abus/files/feed.zip",
            description = "昭島市コミュニティバス「Aバス」全ルート（GTFS-Data.jp・トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "keisei_transit_bus",
            region = "千葉",
            operatorName = "京成バス千葉ウエスト",
            prefix = "GTFS_KEISEI_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/KeiseiTransitBus/AllLines.zip?date=current",
            description = "市川・浦安・松戸・船橋エリアの京成バス千葉ウエスト公式GTFS（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "kanetsu_bus",
            region = "群馬",
            operatorName = "関越交通バス",
            prefix = "GTFS_KANETSU_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/Kan_etsuTransportation/AllLines.zip?date=current",
            description = "渋川・伊香保・水上・尾瀬・沼田エリアの関越交通バス（トークン不要）",
            requiresOdptToken = false
        ),
        GtfsOpenDataPreset(
            id = "gunma_bus",
            region = "群馬・八王子",
            operatorName = "群馬バス",
            prefix = "GTFS_GUNMA_BUS:",
            url = "https://api-public.odpt.org/api/v4/files/odpt/GunmaBus/AllLines.zip?date=current",
            description = "高崎・前橋・榛名・ゆめぐり八王子号を含む群馬バス全線（トークン不要）",
            requiresOdptToken = false
        )
    )

    /**
     * バイト配列から文字エンコーディング（UTF-8 / UTF-16 / Shift_JIS(MS932)）を自動判定してテキスト行を読み取る。
     */
    internal fun decodeCsvLines(bytes: ByteArray): List<String> {
        if (bytes.isEmpty()) return emptyList()
        val charset = when {
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
            isValidUtf8(bytes) -> Charsets.UTF_8
            else -> runCatching { java.nio.charset.Charset.forName("MS932") }.getOrDefault(Charsets.UTF_8)
        }
        return BufferedReader(InputStreamReader(bytes.inputStream(), charset)).use { it.readLines() }
    }

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        var i = 0
        val len = minOf(bytes.size, 65536)
        while (i < len) {
            val b = bytes[i].toInt() and 0xFF
            val follow = when {
                b <= 0x7F -> 0
                b in 0xC2..0xDF -> 1
                b in 0xE0..0xEF -> 2
                b in 0xF0..0xF4 -> 3
                else -> return false
            }
            if (i + follow >= len) break
            for (k in 1..follow) {
                val nb = bytes[i + k].toInt() and 0xFF
                if (nb !in 0x80..0xBF) return false
            }
            i += follow + 1
        }
        return true
    }

    fun parseCsvLine(line: String): List<String> {
        val result = ArrayList<String>(12)
        val sb = StringBuilder()
        var inQuotes = false
        var i = 0
        val cleanLine = if (line.startsWith("\uFEFF")) line.substring(1) else line
        while (i < cleanLine.length) {
            val ch = cleanLine[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < cleanLine.length && cleanLine[i + 1] == '"') {
                        sb.append('"')
                        i += 2
                        continue
                    } else {
                        inQuotes = false
                    }
                } else {
                    sb.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        result.add(sb.toString().trim())
                        sb.setLength(0)
                    }
                    else -> sb.append(ch)
                }
            }
            i++
        }
        result.add(sb.toString().trim())
        return result
    }

    fun parseGtfsTimeSec(value: String): Int? {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) return null
        val parts = trimmed.split(':')
        if (parts.size < 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        val s = if (parts.size >= 3) (parts[2].toIntOrNull() ?: 0) else 0
        if (h !in 0..47 || m !in 0..59 || s !in 0..59) return null
        return h * 3600 + m * 60 + s
    }

    fun inferOperatorAndPrefix(
        agencyName: String,
        agencyId: String,
        customPrefix: String? = null,
        customOperatorName: String? = null
    ): Pair<String, String> {
        val combined = "$agencyName $agencyId ${customOperatorName.orEmpty()}"
        val detected = when {
            combined.contains("京王") && combined.contains("バス") -> "京王バス" to KeioDatabase.BUS_PREFIX
            combined.contains("西東京バス") || combined.contains("NishiTokyo", ignoreCase = true) -> "西東京バス" to "GTFS_NISHITOKYO_BUS:"
            combined.contains("東武バス") || combined.contains("TobuBus", ignoreCase = true) -> "東武バス" to KeioDatabase.TOBU_BUS_PREFIX
            combined.contains("神奈川中央") || combined.contains("神奈中") || combined.contains("Kanachu", ignoreCase = true) -> "神奈川中央交通" to KeioDatabase.KANACHU_BUS_PREFIX
            combined.contains("都営バス") || combined.contains("ToeiBus", ignoreCase = true) -> "都営バス" to "GTFS_TOEI_BUS:"
            combined.contains("東京都交通局") || combined.contains("都営") || combined.contains("Toei", ignoreCase = true) -> "東京都交通局" to KeioDatabase.TOEI_PREFIX
            combined.contains("関東鉄道") && combined.contains("バス") -> "関東鉄道バス" to "GTFS_KANTETSU_BUS:"
            combined.contains("茨城交通") || combined.contains("IbarakiKotsu", ignoreCase = true) -> "茨城交通" to "GTFS_IBAKO_BUS:"
            combined.contains("西武バス") || combined.contains("SeibuBus", ignoreCase = true) -> "西武バス" to "GTFS_SEIBU_BUS:"
            combined.contains("国際興業") || combined.contains("KokusaiKogyo", ignoreCase = true) -> "国際興業バス" to "GTFS_KOKUSAI_BUS:"
            combined.contains("東急バス") || combined.contains("TokyuBus", ignoreCase = true) -> "東急バス" to "GTFS_TOKYU_BUS:"
            combined.contains("横浜市") || combined.contains("YokohamaMunicipal", ignoreCase = true) -> "横浜市営バス" to "GTFS_YOKOHAMA_BUS:"
            combined.contains("臨港バス") || combined.contains("RinkoBus", ignoreCase = true) -> "川崎鶴見臨港バス" to "GTFS_RINKO_BUS:"
            combined.contains("関東バス") || combined.contains("KantoBus", ignoreCase = true) -> "関東バス" to "GTFS_KANTO_BUS:"
            combined.contains("小田急バス") || combined.contains("OdakyuBus", ignoreCase = true) -> "小田急バス" to "GTFS_ODAKYU_BUS:"
            combined.contains("立川バス") || combined.contains("TachikawaBus", ignoreCase = true) -> "立川バス" to "GTFS_TACHIKAWA_BUS:"
            combined.contains("京成バス") || combined.contains("KeiseiBus", ignoreCase = true) -> "京成バス" to "GTFS_KEISEI_BUS:"
            combined.contains("京王") || combined.contains("Keio", ignoreCase = true) -> "京王電鉄" to KeioDatabase.KEIO_PREFIX
            combined.contains("小田急") || combined.contains("Odakyu", ignoreCase = true) -> "小田急電鉄" to KeioDatabase.ODAKYU_PREFIX
            combined.contains("東京地下鉄") || combined.contains("東京メトロ") || combined.contains("TokyoMetro", ignoreCase = true) -> "東京メトロ" to KeioDatabase.TOKYO_METRO_PREFIX
            combined.contains("西武") || combined.contains("Seibu", ignoreCase = true) -> "西武鉄道" to KeioDatabase.SEIBU_PREFIX
            combined.contains("東武") || combined.contains("Tobu", ignoreCase = true) -> "東武鉄道" to KeioDatabase.TOBU_PREFIX
            combined.contains("東急") || combined.contains("Tokyu", ignoreCase = true) -> "東急電鉄" to KeioDatabase.TOKYU_PREFIX
            combined.contains("京浜急行") || combined.contains("京急") || combined.contains("Keikyu", ignoreCase = true) -> "京急電鉄" to KeioDatabase.KEIKYU_PREFIX
            combined.contains("東日本旅客") || combined.contains("JR東日本") || combined.contains("JREast", ignoreCase = true) -> "JR東日本" to "GTFS_JREAST:"
            else -> {
                val opLabel = customOperatorName?.takeIf { it.isNotBlank() }
                    ?: agencyName.replace("株式会社", "").replace("有限会社", "").trim().ifBlank { "GTFS交通事業者" }
                val safeId = agencyId.replace(Regex("[^A-Za-z0-9_]"), "").take(16).uppercase().ifBlank {
                    val hash = MessageDigest.getInstance("SHA-256").digest(opLabel.toByteArray(Charsets.UTF_8))
                        .joinToString("") { "%02X".format(it.toInt() and 255) }.take(8)
                    "FEED_$hash"
                }
                opLabel to "GTFS_${safeId}:"
            }
        }
        val finalOp = customOperatorName?.takeIf { it.isNotBlank() } ?: detected.first
        val finalPrefix = customPrefix?.trim()?.let { if (it.endsWith(":")) it else "$it:" }
            ?.takeIf { KeioDatabase.isValidPrefix(it) }
            ?: detected.second
        return finalOp to finalPrefix
    }

    /**
     * GTFSの拡張 route_type (HVT: 100〜1700番台) をアプリの標準 route_type (0:路面電車, 1:地下鉄, 2:鉄道, 3:バス) に正規化する。
     */
    internal fun normalizeGtfsRouteType(rawType: Int?): Int {
        return when (rawType) {
            0, 900, in 901..906 -> 0
            1, 400, 401, 402, 403, 405 -> 1
            2, 12, in 100..117, 404 -> 2
            3, 5, 11, in 200..209, in 700..716, 800 -> 3
            else -> 3
        }
    }

    fun versionKeyForPrefix(prefix: String): String = when (prefix) {
        KeioDatabase.KEIO_PREFIX -> "keio.version"
        KeioDatabase.BUS_PREFIX -> "keio-bus.version"
        KeioDatabase.ODAKYU_PREFIX -> "odakyu.version"
        KeioDatabase.TOKYO_METRO_PREFIX -> "tokyometro.version"
        KeioDatabase.SEIBU_PREFIX -> "seibu.version"
        KeioDatabase.TOBU_PREFIX -> "tobu.version"
        KeioDatabase.TOBU_BUS_PREFIX -> "tobu-bus.version"
        KeioDatabase.TOKYU_PREFIX -> "tokyu.version"
        KeioDatabase.TOEI_PREFIX -> "toei.version"
        KeioDatabase.KANACHU_BUS_PREFIX -> "kanachu-bus.version"
        KeioDatabase.KEIKYU_PREFIX -> "keikyu.version"
        KeioDatabase.CHUO_MAIN_PREFIX -> "chuo_main.version"
        KeioDatabase.IBARAKI_PREFIX -> "ibaraki.version"
        KeioDatabase.JR_CENTRAL_TOKAIDO_PREFIX -> "jr_central_tokaido.version"
        KeioDatabase.SHIZUOKA_RAIL_PREFIX -> "shizuoka_rail.version"
        else -> "${prefix.trimEnd(':').lowercase()}.version"
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        return hypot((lat1 - lat2) * 110540.0, (lon1 - lon2) * 111320.0 * cos(Math.toRadians(lat1)))
    }

    /**
     * 親ZIPの中にさらに複数の子GTFS (.zip) がバンドルされている構造（ODPT一括配布や自治体バス統合パック等）にも対応し、
     * 含まれるすべてのGTFSフィードを解析して返す。
     */
    fun parseZipAll(
        zipFile: File,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): List<ParsedGtfsFeed> = zipFile.inputStream().use { parseZipAll(it, customPrefix, customOperatorName, progress) }

    fun parseZipAll(
        inputStream: InputStream,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): List<ParsedGtfsFeed> {
        val interestedFiles = setOf(
            "agency.txt", "feed_info.txt", "translations.txt",
            "stops.txt", "routes.txt", "calendar.txt", "calendar_dates.txt",
            "trips.txt", "stop_times.txt", "frequencies.txt",
            "fare_attributes.txt", "fare_rules.txt"
        )
        val rootTables = HashMap<String, MutableList<Map<String, String>>>()
        val nestedZipBytesList = ArrayList<Pair<String, ByteArray>>()

        progress("GTFSアーカイブを展開中…", 10)
        ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val baseName = entry.name.substringAfterLast('/').lowercase()
                    if (baseName in interestedFiles) {
                        val lines = decodeCsvLines(zis.readBytes())
                        if (lines.isNotEmpty()) {
                            val headers = parseCsvLine(lines.first()).map { it.lowercase() }
                            val rows = rootTables.getOrPut(baseName) { ArrayList() }
                            for (lineIdx in 1 until lines.size) {
                                val raw = lines[lineIdx]
                                if (raw.isBlank()) continue
                                val values = parseCsvLine(raw)
                                val map = HashMap<String, String>(headers.size)
                                for (i in headers.indices) {
                                    if (i < values.size) {
                                        map[headers[i]] = values[i]
                                    }
                                }
                                rows.add(map)
                            }
                        }
                    } else if (baseName.endsWith(".zip")) {
                        val childBytes = zis.readBytes()
                        if (childBytes.size >= 32) {
                            nestedZipBytesList.add(baseName.removeSuffix(".zip") to childBytes)
                        }
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val results = ArrayList<ParsedGtfsFeed>()
        if (rootTables.containsKey("stops.txt") && rootTables.containsKey("routes.txt")) {
            results.add(parseTables(rootTables, customPrefix, customOperatorName, progress))
        }
        if (nestedZipBytesList.isNotEmpty()) {
            nestedZipBytesList.forEachIndexed { idx, (childName, bytes) ->
                val pct = 15 + (idx * 65 / nestedZipBytesList.size)
                progress("サブGTFS ($childName) を解析中… (${idx + 1}/${nestedZipBytesList.size})", pct)
                runCatching {
                    val childFeeds = parseZipAll(
                        inputStream = bytes.inputStream(),
                        customPrefix = if (nestedZipBytesList.size == 1) customPrefix else null,
                        customOperatorName = if (nestedZipBytesList.size == 1) customOperatorName else null
                    )
                    results.addAll(childFeeds)
                }.onFailure { e ->
                    if (results.isEmpty() && idx == nestedZipBytesList.lastIndex) throw e
                }
            }
        }

        if (results.isEmpty()) {
            // 必須ファイル欠落時は分かりやすいエラーメッセージを送出するため parseTables を呼ぶ
            results.add(parseTables(rootTables, customPrefix, customOperatorName, progress))
        }
        return results
    }

    fun parseZip(
        zipFile: File,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): ParsedGtfsFeed = parseZipAll(zipFile, customPrefix, customOperatorName, progress).first()

    fun parseZip(
        inputStream: InputStream,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): ParsedGtfsFeed = parseZipAll(inputStream, customPrefix, customOperatorName, progress).first()

    private fun parseTables(
        tables: Map<String, List<Map<String, String>>>,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): ParsedGtfsFeed {
        val stopRowsRaw = tables["stops.txt"] ?: error("GTFSアーカイブに stops.txt が含まれていません")
        val routeRowsRaw = tables["routes.txt"] ?: error("GTFSアーカイブに routes.txt が含まれていません")
        val tripRowsRaw = tables["trips.txt"] ?: error("GTFSアーカイブに trips.txt が含まれていません")
        val stopTimeRowsRaw = tables["stop_times.txt"] ?: error("GTFSアーカイブに stop_times.txt が含まれていません")
        check(stopRowsRaw.isNotEmpty() && routeRowsRaw.isNotEmpty() && tripRowsRaw.isNotEmpty() && stopTimeRowsRaw.isNotEmpty()) {
            "GTFSアーカイブの必須データ（stops / routes / trips / stop_times）が空です"
        }

        progress("GTFS事業者・路線・停留所を解析中…", 35)
        val agencies = tables["agency.txt"].orEmpty()
        val firstAgency = agencies.firstOrNull().orEmpty()
        val agencyNameById = HashMap<String, String>()
        for (ag in agencies) {
            val aid = ag["agency_id"].orEmpty().trim()
            val aname = ag["agency_name"].orEmpty().replace("株式会社", "").replace("有限会社", "").trim()
            if (aid.isNotBlank() && aname.isNotBlank()) {
                agencyNameById[aid] = aname
            }
        }
        val agencyName = firstAgency["agency_name"].orEmpty()
        val agencyId = firstAgency["agency_id"].orEmpty()
        val (operatorName, prefix) = inferOperatorAndPrefix(agencyName, agencyId, customPrefix, customOperatorName)
        val sid = { raw: String -> prefix + raw }

        // かな読み・プラットフォーム・行先翻訳辞書 (translations.txt: GTFS-JP v2/v3 両対応)
        val kanaMap = HashMap<String, String>()
        tables["translations.txt"]?.forEach { row ->
            val tableName = row["table_name"].orEmpty().lowercase()
            val fieldName = row["field_name"].orEmpty().lowercase()
            val lang = row["language"].orEmpty()
            val trans = row["translation"].orEmpty().trim()
            if ((tableName == "stops" || tableName.isEmpty()) &&
                (fieldName == "stop_name" || fieldName.isEmpty()) &&
                (lang.contains("Hrkt", ignoreCase = true) || lang.contains("kana", ignoreCase = true) || lang.equals("ja-hrkt", ignoreCase = true)) &&
                trans.isNotBlank()
            ) {
                val recId = row["record_id"]?.takeIf { it.isNotBlank() }
                val fieldVal = row["field_value"]?.takeIf { it.isNotBlank() }
                if (recId != null) kanaMap[recId] = trans
                if (fieldVal != null) kanaMap[fieldVal] = trans
            }
        }

        // 路線解析 (routes.txt: 複数agency_idおよびHVT拡張route_type対応)
        val routes = ArrayList<GtfsRouteRow>(routeRowsRaw.size)
        var hasRailRoute = false
        var hasBusRoute = false
        val routeZones = HashMap<String, MutableSet<String>>()
        val validRouteIds = HashSet<String>()
        val routeTypeByRawRouteId = HashMap<String, Int>(routeRowsRaw.size)

        for (r in routeRowsRaw) {
            val rawId = r["route_id"]?.takeIf { it.isNotBlank() } ?: continue
            val rType = normalizeGtfsRouteType(r["route_type"]?.toIntOrNull())
            routeTypeByRawRouteId[rawId] = rType
            if (rType == 3) hasBusRoute = true else hasRailRoute = true
            val routeAgencyId = r["agency_id"].orEmpty().trim()
            val routeOpName = customOperatorName?.takeIf { it.isNotBlank() }
                ?: agencyNameById[routeAgencyId]
                ?: operatorName
            val shortName = r["route_short_name"].orEmpty().ifBlank { r["route_long_name"].orEmpty() }.ifBlank { routeOpName }
            val longName = r["route_long_name"].orEmpty().ifBlank { shortName }
            val colorHex = r["route_color"].orEmpty().trim().trimStart('#')
            val defaultColor = if (rType == 3) 0x34659B else 0x1976D2
            val colorInt = colorHex.takeIf { it.length == 6 }?.toIntOrNull(16) ?: defaultColor
            routes.add(GtfsRouteRow(sid(rawId), routeOpName, shortName, longName, colorInt, rType))
            validRouteIds.add(rawId)
        }
        val defaultStationKind = if (hasRailRoute && !hasBusRoute) "rail" else "bus"

        // 鉄バス混在GTFSでも各停留所が鉄道駅かバス停かを正確に判別するため、trip -> stop_times の route_type を事前集計
        val tripRouteTypeMap = HashMap<String, Int>(tripRowsRaw.size)
        if (hasRailRoute && hasBusRoute) {
            for (tr in tripRowsRaw) {
                val tid = tr["trip_id"] ?: continue
                val rid = tr["route_id"] ?: continue
                val rt = routeTypeByRawRouteId[rid] ?: continue
                tripRouteTypeMap[tid] = rt
            }
        }
        val railStopRawIds = HashSet<String>()
        if (hasRailRoute && hasBusRoute) {
            for (st in stopTimeRowsRaw) {
                val tid = st["trip_id"] ?: continue
                if (tripRouteTypeMap[tid] in listOf(0, 1, 2)) {
                    st["stop_id"]?.let { railStopRawIds.add(it) }
                }
            }
        }

        // 駅・停留所解析 (stops.txt: 親駅 location_type=1 と子標柱の階層構造にも両対応)
        val rawStopsById = stopRowsRaw.associateBy { it["stop_id"].orEmpty() }
        val parentIdsWithChildren = HashSet<String>()
        for (s in stopRowsRaw) {
            val pid = s["parent_station"].orEmpty()
            if (pid.isNotBlank()) parentIdsWithChildren.add(pid)
        }
        val stations = ArrayList<GtfsStationRow>(stopRowsRaw.size)
        val stops = ArrayList<GtfsStopRow>(stopRowsRaw.size)
        val byNameGroups = HashMap<String, MutableList<Triple<Double, Double, String>>>()
        val stopZonesByRawId = HashMap<String, String>()
        val stopNameByRawId = HashMap<String, String>()

        for (s in stopRowsRaw) {
            val rawId = s["stop_id"]?.takeIf { it.isNotBlank() } ?: continue
            val locType = s["location_type"].orEmpty()
            // 出入口(2)・通路ノード(3)・乗車エリア(4)は停留所レコードではないためスキップ
            if (locType in setOf("2", "3", "4")) continue
            val parentId = s["parent_station"].orEmpty()
            val parentRow = if (parentId.isNotBlank()) rawStopsById[parentId] else null

            val name = s["stop_name"]?.takeIf { it.isNotBlank() }
                ?: parentRow?.get("stop_name")?.takeIf { it.isNotBlank() }
                ?: rawId
            val lat = s["stop_lat"]?.toDoubleOrNull()
                ?: parentRow?.get("stop_lat")?.toDoubleOrNull()
                ?: continue
            val lon = s["stop_lon"]?.toDoubleOrNull()
                ?: parentRow?.get("stop_lon")?.toDoubleOrNull()
                ?: continue
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

            val kana = s["stop_desc"]?.takeIf { it.isNotBlank() && it.all { ch -> ch in 'ぁ'..'ん' || ch in 'ァ'..'ヶ' || ch == 'ー' || ch == ' ' || ch == '　' } }
                ?: kanaMap[rawId]
                ?: (if (parentId.isNotBlank()) kanaMap[parentId] else null)
                ?: kanaMap[name]
                ?: ""
            val platform = s["platform_code"].orEmpty().ifBlank {
                // GTFS-JPで stop_code の末尾や stop_desc にのりば番号が入っている場合のフォールバック
                ""
            }
            val zoneRaw = s["zone_id"]?.takeIf { it.isNotBlank() }
                ?: parentRow?.get("zone_id")?.takeIf { it.isNotBlank() }
            if (zoneRaw != null) stopZonesByRawId[rawId] = zoneRaw
            stopNameByRawId[rawId] = name

            val stKind = when {
                hasRailRoute && hasBusRoute -> if (rawId in railStopRawIds || parentId in railStopRawIds) "rail" else "bus"
                else -> defaultStationKind
            }

            // 700m以内の同名・同種停留所を同一グループ(grp)へ束ねる
            val groupKey = "$stKind:$name"
            val existingSameName = byNameGroups.getOrPut(groupKey) { ArrayList() }
            val nearGroup = existingSameName.firstOrNull { distanceMeters(lat, lon, it.first, it.second) <= 700.0 }?.third
            val grpId = nearGroup ?: if (parentId.isNotBlank() && rawStopsById.containsKey(parentId)) sid(parentId) else sid(rawId)
            existingSameName.add(Triple(lat, lon, grpId))

            val fullStopId = sid(rawId)
            stations.add(GtfsStationRow(fullStopId, name, lat, lon, kana, grpId, stKind))
            if (locType == "" || locType == "0" || rawId !in parentIdsWithChildren) {
                stops.add(GtfsStopRow(fullStopId, fullStopId, name, platform, zoneRaw?.let(sid)))
            }
        }
        val validStopIds = stops.mapTo(HashSet()) { it.stopId.removePrefix(prefix) }

        progress("運行カレンダー・便・発着時刻を解析中…", 55)
        // 有効期間の決定 (feed_info.txt -> calendar.txt -> calendar_dates.txt -> 現在日付から2年間)
        val today = LocalDate.now()
        val ymdFmt = DateTimeFormatter.BASIC_ISO_DATE
        val defaultStartYmd = today.minusMonths(1).format(ymdFmt).toInt()
        val minFutureEndYmd = today.plusYears(1).format(ymdFmt).toInt()

        val feedInfo = tables["feed_info.txt"]?.firstOrNull().orEmpty()
        var feedStart = feedInfo["feed_start_date"]?.toIntOrNull() ?: 0
        var feedEnd = feedInfo["feed_end_date"]?.toIntOrNull() ?: 0
        val feedVersion = feedInfo["feed_version"].orEmpty().ifBlank {
            feedInfo["feed_start_date"].orEmpty().ifBlank { today.toString() }
        }

        val calendars = ArrayList<GtfsCalendarRow>()
        val knownServiceIds = HashSet<String>()

        tables["calendar.txt"]?.forEach { c ->
            val rawSvc = c["service_id"]?.takeIf { it.isNotBlank() } ?: return@forEach
            val cStart = c["start_date"]?.toIntOrNull() ?: defaultStartYmd
            val cEndRaw = c["end_date"]?.toIntOrNull() ?: minFutureEndYmd
            val cEnd = maxOf(cEndRaw, minFutureEndYmd)
            if (feedStart == 0 || cStart < feedStart) feedStart = cStart
            if (cEndRaw > feedEnd) feedEnd = cEndRaw
            knownServiceIds.add(rawSvc)
            calendars.add(
                GtfsCalendarRow(
                    serviceId = sid(rawSvc),
                    startDate = minOf(cStart, defaultStartYmd),
                    endDate = cEnd,
                    mon = c["monday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    tue = c["tuesday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    wed = c["wednesday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    thu = c["thursday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    fri = c["friday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    sat = c["saturday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0,
                    sun = c["sunday"]?.toIntOrNull()?.coerceIn(0, 1) ?: 0
                )
            )
        }

        val calendarDates = ArrayList<GtfsCalendarDateRow>()
        val addedDatesByRawSvc = HashMap<String, MutableList<Int>>()
        tables["calendar_dates.txt"]?.forEach { cd ->
            val rawSvc = cd["service_id"]?.takeIf { it.isNotBlank() } ?: return@forEach
            val date = cd["date"]?.toIntOrNull() ?: return@forEach
            val exc = cd["exception_type"]?.toIntOrNull() ?: return@forEach
            if (exc in 1..2) {
                if (feedStart == 0 || date < feedStart) feedStart = date
                if (date > feedEnd) feedEnd = date
                knownServiceIds.add(rawSvc)
                calendarDates.add(GtfsCalendarDateRow(sid(rawSvc), date, exc))
                if (exc == 1) {
                    addedDatesByRawSvc.getOrPut(rawSvc) { ArrayList() }.add(date)
                }
            }
        }

        if (feedStart == 0) feedStart = defaultStartYmd
        if (feedEnd < minFutureEndYmd) feedEnd = minFutureEndYmd

        // calendar.txt が省略され（または全て0で）calendar_dates.txt のみのGTFSの場合、
        // 実際の exception_type=1 の日付の曜日分布 + service_id 文字列から曜日フラグを高精度に補完し、
        // フィード有効期限が過ぎた後でも曜日ベースでオフライン時刻表が機能するようにする
        val calBySvcId = calendars.associateBy { it.serviceId }.toMutableMap()
        for (rawSvc in knownServiceIds) {
            val fullSvc = sid(rawSvc)
            val existingCal = calBySvcId[fullSvc]
            val isAllZeroCal = existingCal != null &&
                    (existingCal.mon + existingCal.tue + existingCal.wed + existingCal.thu + existingCal.fri + existingCal.sat + existingCal.sun == 0)
            if (existingCal == null || isAllZeroCal) {
                val dates = addedDatesByRawSvc[rawSvc].orEmpty()
                val dowCounts = IntArray(8) // 1..7 (MON..SUN)
                for (ymd in dates) {
                    val y = ymd / 10000
                    val m = (ymd / 100) % 100
                    val d = ymd % 100
                    if (y in 2000..2100 && m in 1..12 && d in 1..31) {
                        runCatching {
                            val dow = LocalDate.of(y, m, d).dayOfWeek.value
                            dowCounts[dow]++
                        }
                    }
                }
                val totalAdded = dates.size
                val inferred: GtfsCalendarRow = if (totalAdded >= 5) {
                    // その曜日に追加日が25%以上または2回以上集中していれば定期運行曜日と判定
                    fun activeDow(dow: Int): Int = if (dowCounts[dow] >= 2 && dowCounts[dow] * 10 >= totalAdded) 1 else 0
                    val mFlag = activeDow(1)
                    val tuFlag = activeDow(2)
                    val wFlag = activeDow(3)
                    val thFlag = activeDow(4)
                    val fFlag = activeDow(5)
                    val saFlag = activeDow(6)
                    val suFlag = activeDow(7)
                    if (mFlag + tuFlag + wFlag + thFlag + fFlag + saFlag + suFlag > 0) {
                        GtfsCalendarRow(
                            serviceId = fullSvc,
                            startDate = minOf(feedStart, defaultStartYmd),
                            endDate = maxOf(feedEnd, minFutureEndYmd),
                            mon = mFlag, tue = tuFlag, wed = wFlag, thu = thFlag, fri = fFlag,
                            sat = saFlag, sun = suFlag
                        )
                    } else {
                        inferCalendarFromServiceIdName(fullSvc, rawSvc, minOf(feedStart, defaultStartYmd), maxOf(feedEnd, minFutureEndYmd))
                    }
                } else {
                    inferCalendarFromServiceIdName(fullSvc, rawSvc, minOf(feedStart, defaultStartYmd), maxOf(feedEnd, minFutureEndYmd))
                }
                if (existingCal != null) {
                    calendars.remove(existingCal)
                }
                calendars.add(inferred)
                calBySvcId[fullSvc] = inferred
            }
        }

        // frequencies.txt（ヘッドウェイ・間隔運行定義）の解析
        val frequenciesByTripId = HashMap<String, MutableList<GtfsFrequencyRow>>()
        tables["frequencies.txt"]?.forEach { fq ->
            val tid = fq["trip_id"]?.takeIf { it.isNotBlank() } ?: return@forEach
            val sSec = parseGtfsTimeSec(fq["start_time"].orEmpty()) ?: return@forEach
            val eSec = parseGtfsTimeSec(fq["end_time"].orEmpty()) ?: return@forEach
            val hwSec = fq["headway_secs"]?.toIntOrNull()?.takeIf { it in 30..86400 } ?: return@forEach
            if (eSec > sSec) {
                frequenciesByTripId.getOrPut(tid) { ArrayList() }.add(GtfsFrequencyRow(tid, sSec, eSec, hwSec))
            }
        }

        // stop_times を trip_id 別にグループ化
        val stopTimesByTripId = HashMap<String, MutableList<Map<String, String>>>(tripRowsRaw.size)
        for (st in stopTimeRowsRaw) {
            val tid = st["trip_id"]?.takeIf { it.isNotBlank() } ?: continue
            val stopId = st["stop_id"]?.takeIf { it in validStopIds } ?: continue
            stopTimesByTripId.getOrPut(tid) { ArrayList() }.add(st)
        }

        val trips = ArrayList<GtfsTripRow>(tripRowsRaw.size)
        val stopTimes = ArrayList<GtfsStopTimeRow>(stopTimeRowsRaw.size)
        val seenTripIds = HashSet<String>()
        var tripCounter = 0

        for (tr in tripRowsRaw) {
            val rawTripId = tr["trip_id"]?.takeIf { it.isNotBlank() } ?: continue
            val rawRouteId = tr["route_id"]?.takeIf { it in validRouteIds } ?: continue
            val rawSvcId = tr["service_id"]?.takeIf { it.isNotBlank() } ?: continue
            if (!seenTripIds.add(rawTripId)) continue

            val rawStList = stopTimesByTripId[rawTripId] ?: continue
            if (rawStList.size < 2) continue
            rawStList.sortBy { it["stop_sequence"]?.toIntOrNull() ?: 0 }

            // 時刻解析と非タイムポイント停留所の線形補間
            val nStops = rawStList.size
            val parsedTimes = arrayOfNulls<IntArray>(nStops)
            for (idx in 0 until nStops) {
                val r = rawStList[idx]
                val aSec = parseGtfsTimeSec(r["arrival_time"].orEmpty()) ?: parseGtfsTimeSec(r["departure_time"].orEmpty())
                val dSec = parseGtfsTimeSec(r["departure_time"].orEmpty()) ?: aSec
                if (aSec != null && dSec != null) {
                    parsedTimes[idx] = intArrayOf(aSec, maxOf(aSec, dSec))
                }
            }
            if (parsedTimes.all { it == null }) continue

            var i = 0
            while (i < nStops) {
                if (parsedTimes[i] == null) {
                    val prevIdx = i - 1
                    var nextIdx = i
                    while (nextIdx < nStops && parsedTimes[nextIdx] == null) nextIdx++
                    val tStart = if (prevIdx >= 0 && parsedTimes[prevIdx] != null) parsedTimes[prevIdx]!![1] else (parsedTimes.getOrNull(nextIdx)?.get(0) ?: 0)
                    val tEnd = if (nextIdx < nStops && parsedTimes[nextIdx] != null) parsedTimes[nextIdx]!![0] else tStart + (nextIdx - prevIdx) * 90
                    val span = maxOf(1, nextIdx - prevIdx)
                    for (k in i until nextIdx) {
                        val interp = (tStart + (tEnd - tStart).toDouble() * (k - prevIdx) / span).roundToInt()
                        parsedTimes[k] = intArrayOf(interp, interp)
                    }
                    i = nextIdx
                } else {
                    i++
                }
            }

            // 時刻逆転の補正（深夜帯等で単調増加を保証）
            var prevDep = -1
            for (idx in 0 until nStops) {
                val pt = parsedTimes[idx] ?: continue
                if (pt[0] < prevDep) pt[0] = prevDep
                if (pt[1] < pt[0]) pt[1] = pt[0]
                prevDep = pt[1]
            }

            val lastStopRawId = rawStList.last()["stop_id"].orEmpty()
            val headsign = tr["trip_headsign"]?.takeIf { it.isNotBlank() }
                ?: rawStList.first()["stop_headsign"]?.takeIf { it.isNotBlank() }
                ?: stopNameByRawId[lastStopRawId].orEmpty()
            val trainType = tr["jp_trip_desc"]?.takeIf { it.isNotBlank() }
                ?: tr["trip_short_name"]?.takeIf { it.isNotBlank() && !it.all(Char::isDigit) }
                ?: ""

            if (rawSvcId !in knownServiceIds) {
                knownServiceIds.add(rawSvcId)
                calendars.add(
                    inferCalendarFromServiceIdName(sid(rawSvcId), rawSvcId, defaultStartYmd, minFutureEndYmd)
                )
            }

            val freqRules = frequenciesByTripId[rawTripId]
            val firstStopOriginDep = parsedTimes[0]!![1]
            // frequencies.txt が定義されている場合は start_time..end_time まで headway_secs 刻みで実便を展開
            val depOffsets: List< Pair<String, Int> > = if (!freqRules.isNullOrEmpty()) {
                val offsets = ArrayList<Pair<String, Int>>()
                var fqIdx = 0
                for (rule in freqRules) {
                    var dep = rule.startSec
                    while (dep < rule.endSec && fqIdx < 500) {
                        fqIdx++
                        offsets.add("${rawTripId}#FQ$fqIdx" to (dep - firstStopOriginDep))
                        dep += rule.headwaySec
                    }
                }
                if (offsets.isNotEmpty()) offsets else listOf(rawTripId to 0)
            } else {
                listOf(rawTripId to 0)
            }

            for ((effectiveRawTripId, deltaSec) in depOffsets) {
                tripCounter++
                trips.add(
                    GtfsTripRow(
                        tripNo = tripCounter,
                        tripId = sid(effectiveRawTripId),
                        routeId = sid(rawRouteId),
                        serviceId = sid(rawSvcId),
                        headsign = headsign,
                        trainType = trainType
                    )
                )

                for (idx in 0 until nStops) {
                    val r = rawStList[idx]
                    val stopRawId = r["stop_id"].orEmpty()
                    val fullStopId = sid(stopRawId)
                    val pt = parsedTimes[idx]!!
                    val stopHs = r["stop_headsign"]?.takeIf { it.isNotBlank() }
                    val canBoard = if (idx == nStops - 1 || r["pickup_type"] == "1") 0 else 1
                    val canAlight = if (idx == 0 || r["drop_off_type"] == "1") 0 else 1
                    stopTimes.add(
                        GtfsStopTimeRow(
                            trip = tripCounter,
                            seq = idx + 1,
                            stopId = fullStopId,
                            stationId = fullStopId,
                            arrSec = (pt[0] + deltaSec).coerceAtLeast(0),
                            depSec = (pt[1] + deltaSec).coerceAtLeast(0),
                            headsign = stopHs,
                            canBoard = canBoard,
                            canAlight = canAlight
                        )
                    )
                    stopZonesByRawId[stopRawId]?.let { z ->
                        routeZones.getOrPut(rawRouteId) { LinkedHashSet() }.add(z)
                    }
                }
            }
        }

        check(trips.isNotEmpty() && stopTimes.isNotEmpty()) {
            "GTFSアーカイブから有効な運行便（trips / stop_times）を抽出できませんでした"
        }

        progress("運賃データを解析中…", 80)
        // 運賃解析 (fare_attributes.txt + fare_rules.txt: 均一運賃・区間制運賃の両対応)
        val fares = ArrayList<GtfsFareRow>()
        val fareAttrs = HashMap<String, Int>()
        tables["fare_attributes.txt"]?.forEach { fa ->
            val fid = fa["fare_id"]?.takeIf { it.isNotBlank() } ?: return@forEach
            val price = fa["price"]?.toDoubleOrNull()?.roundToInt() ?: return@forEach
            if (price >= 0) fareAttrs[fid] = price
        }
        val fareRules = tables["fare_rules.txt"].orEmpty()
        if (fareAttrs.isNotEmpty() && fareRules.isNotEmpty()) {
            val excludedRoutes = fareRules.mapNotNullTo(HashSet()) { r ->
                r["route_id"]?.takeIf { !r["contains_id"].isNullOrBlank() }
            }
            val pricePairs = HashMap<Triple<String, String, String>, Int>()
            val allKnownZones = stopZonesByRawId.values.toSet()
            for (rule in fareRules) {
                val price = fareAttrs[rule["fare_id"].orEmpty()] ?: continue
                val rawRoute = rule["route_id"].orEmpty()
                val targetRoutes = if (rawRoute.isNotBlank()) {
                    if (rawRoute in excludedRoutes) emptyList() else listOf(rawRoute)
                } else {
                    validRouteIds.filter { it !in excludedRoutes }
                }
                for (rId in targetRoutes) {
                    val knownZones = routeZones[rId].takeIf { !it.isNullOrEmpty() } ?: allKnownZones
                    val origins = rule["origin_id"]?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: knownZones.toList()
                    val dests = rule["destination_id"]?.takeIf { it.isNotBlank() }?.let { listOf(it) } ?: knownZones.toList()
                    // 区間数が膨大な場合の組み合わせ爆発を抑止（最大2,500ペア/路線）
                    if (origins.size * dests.size > 2500) continue
                    for (a in origins) {
                        for (b in dests) {
                            if (a.isNotBlank() && b.isNotBlank()) {
                                pricePairs[Triple(rId, a, b)] = price
                            }
                        }
                    }
                }
            }
            for ((triple, price) in pricePairs) {
                fares.add(GtfsFareRow(sid(triple.first), sid(triple.second), sid(triple.third), price))
            }
        }

        val validityText = "${feedStart / 10000}/${(feedStart / 100) % 100}/${feedStart % 100}〜${feedEnd / 10000}/${(feedEnd / 100) % 100}/${feedEnd % 100}"
        val note = "$operatorName：GTFSデータ更新済み（${routes.size}系統・${stations.size}停留所・${trips.size}便、有効期間: $validityText）。"

        return ParsedGtfsFeed(
            prefix = prefix,
            operatorName = operatorName,
            versionKey = versionKeyForPrefix(prefix),
            feedVersion = feedVersion,
            startDate = feedStart,
            endDate = feedEnd,
            validityText = validityText,
            stations = stations,
            stops = stops,
            routes = routes,
            calendars = calendars,
            calendarDates = calendarDates,
            trips = trips,
            stopTimes = stopTimes,
            fares = fares,
            note = note
        )
    }

    private fun inferCalendarFromServiceIdName(
        fullServiceId: String,
        rawServiceId: String,
        startDate: Int,
        endDate: Int
    ): GtfsCalendarRow {
        val isHol = rawServiceId.contains("hol", ignoreCase = true) ||
                rawServiceId.contains("sun", ignoreCase = true) ||
                rawServiceId.contains("休日") ||
                rawServiceId.contains("日曜") ||
                rawServiceId.contains("祝日") ||
                rawServiceId.contains("日祝") ||
                rawServiceId.contains("土休")
        val isSat = rawServiceId.contains("sat", ignoreCase = true) ||
                rawServiceId.contains("土曜") ||
                rawServiceId.contains("土休")
        val isWkd = rawServiceId.contains("wkd", ignoreCase = true) ||
                rawServiceId.contains("weekday", ignoreCase = true) ||
                rawServiceId.contains("平日") ||
                (!isHol && !isSat)
        val wFlag = if (isWkd) 1 else 0
        return GtfsCalendarRow(
            serviceId = fullServiceId,
            startDate = startDate,
            endDate = endDate,
            mon = wFlag, tue = wFlag, wed = wFlag, thu = wFlag, fri = wFlag,
            sat = if (isSat || (isHol && !rawServiceId.contains("日曜") && !rawServiceId.contains("日祝"))) 1 else 0,
            sun = if (isHol) 1 else 0
        )
    }
}

/**
 * 端末上のファイル（.zip / .db / .db.gz / .bundle）またはURL（GTFS .zip / ODPT API / SQLite DB）から
 * 最新のGTFS・時刻表データを安全にステージング検証し、`timetable.db` にアトミック反映するインポータ。
 */
internal object GtfsImporter {

    suspend fun importFromUri(
        context: Context,
        uri: Uri,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val dbDir = context.getExternalFilesDir("timetable")
            ?: return@withContext UpdateApplyResult.Failure("時刻表の保存先ディレクトリを開けません")
        dbDir.mkdirs()
        val tempInput = File(dbDir, "gtfs_import_upload.tmp")
        try {
            progress("選択されたファイルを読み込み中…", 5)
            val resolver = context.contentResolver
            resolver.openInputStream(uri)?.use { input ->
                tempInput.outputStream().use { output ->
                    input.copyTo(output, 64 * 1024)
                    output.fd.sync()
                }
            } ?: return@withContext UpdateApplyResult.Failure("選択されたファイルを開けませんでした")

            importFromFile(context, tempInput, customPrefix, customOperatorName, progress)
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.localizedMessage ?: e.message ?: "ファイルのインポートに失敗しました")
        } finally {
            tempInput.delete()
        }
    }

    suspend fun importFromUrl(
        context: Context,
        urlString: String,
        odptToken: String? = null,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val dbDir = context.getExternalFilesDir("timetable")
            ?: return@withContext UpdateApplyResult.Failure("時刻表の保存先ディレクトリを開けません")
        dbDir.mkdirs()
        val tempDownload = File(dbDir, "gtfs_url_download.tmp")
        try {
            val trimmedUrl = urlString.trim()
            if (trimmedUrl.isBlank()) {
                return@withContext UpdateApplyResult.Failure("URLが指定されていません")
            }
            val isTokenFreePublicEndpoint = trimmedUrl.contains("://api-public.odpt.org/", ignoreCase = true) ||
                    trimmedUrl.contains("://api.gtfs-data.jp/", ignoreCase = true)
            val effectiveToken = if (isTokenFreePublicEndpoint) {
                null
            } else {
                odptToken?.trim()?.takeIf { it.isNotBlank() }
                    ?: AppSettings.readStoredOdptApiKey(context)
            }
            val finalUrl = buildAuthenticatedDistributionUrl(trimmedUrl, effectiveToken)

            // マニフェストJSON URLが指定された場合は TransitUpdateManager 経由でチェック＆適用
            if (finalUrl.substringBefore('?').endsWith(".json", ignoreCase = true) || finalUrl.contains("transit-manifest.json", ignoreCase = true)) {
                progress("配信マニフェストを確認中…", 5)
                return@withContext when (val checkRes = TransitUpdateManager.check(context, finalUrl)) {
                    is UpdateCheckResult.Available -> TransitUpdateManager.downloadAndApply(
                        context, checkRes.manifest.file, checkRes.manifest.version, progress
                    )
                    is UpdateCheckResult.UpToDate -> UpdateApplyResult.Success(
                        checkRes.manifest.version, checkRes.manifest.file.validityText, checkRes.manifest.file.tripCount
                    )
                    is UpdateCheckResult.Error -> UpdateApplyResult.Failure(checkRes.message)
                }
            }

            progress("GTFS・時刻表データをダウンロード中…", 5)
            downloadUrlWithOdptFallbacks(finalUrl, effectiveToken, tempDownload) { pct ->
                progress("GTFS・時刻表データをダウンロード中… ($pct%)", (5 + pct * 0.45).toInt())
            }
            val sourceCleanUrl = stripTokenFromUrlForStorage(trimmedUrl)
            importFromFile(context, tempDownload, customPrefix, customOperatorName, progress, sourceUrl = sourceCleanUrl)
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.localizedMessage ?: e.message ?: "URLからのGTFS取得に失敗しました")
        } finally {
            tempDownload.delete()
        }
    }

    /**
     * ODPT等の配布元URLに対し、アクセストークン（`acl:consumerKey`）のプレースホルダ置換または付与、
     * およびODPTファイルAPIの `?date=current` パラメータ自動補完を行う。
     */
    internal fun buildAuthenticatedDistributionUrl(rawUrl: String, token: String?): String {
        var url = rawUrl.trim()
        val cleanToken = token?.trim().orEmpty()

        // 1. ODPTカタログ等に頻出するプレースホルダ文字列（[アクセストークン/YOUR_ACCESS_TOKEN] 等）を実トークンに置換
        val placeholderRegex = Regex("""(\[[^\]]*(?:アクセストークン|ACCESS_TOKEN|consumerKey)[^\]]*\]|YOUR_ACCESS_TOKEN|<[^>]+>)""", RegexOption.IGNORE_CASE)
        if (placeholderRegex.containsMatchIn(url)) {
            url = if (cleanToken.isNotBlank()) {
                placeholderRegex.replace(url, cleanToken)
            } else {
                // トークン未指定時は空の acl:consumerKey=... パラメータを除去
                url.replace(Regex("""[?&]acl:consumerKey=[^&]*"""), "")
            }
        }

        // 2. api.odpt.org / api-public.odpt.org の /api/v4/files/odpt/ 配下かつ date= が無い場合は date=current を付与
        if (url.contains("odpt.org/api/v4/files/odpt/", ignoreCase = true) &&
            url.substringBefore('?').endsWith(".zip", ignoreCase = true) &&
            !url.contains("date=", ignoreCase = true)
        ) {
            val sep = if (url.contains("?")) "&" else "?"
            url = "${url}${sep}date=current"
        }

        // 3. トークンが指定されており、かつ認証必要な api.odpt.org 等でまだURLに含まれていない場合は付与
        // （トークン不要な api-public.odpt.org や api.gtfs-data.jp には余計なクエリパラメータを付与しない）
        if (cleanToken.isNotBlank()) {
            val existingKeyRegex = Regex("""([?&]acl:consumerKey=)([^&]*)""")
            url = when {
                existingKeyRegex.containsMatchIn(url) -> {
                    existingKeyRegex.replace(url) { m -> "${m.groupValues[1]}$cleanToken" }
                }
                url.contains("://api.odpt.org/", ignoreCase = true) -> {
                    val sep = if (url.contains("?")) "&" else "?"
                    "${url}${sep}acl:consumerKey=$cleanToken"
                }
                else -> url
            }
        }
        return url
    }

    internal fun stripTokenFromUrlForStorage(rawUrl: String): String {
        return rawUrl.trim()
            .replace(Regex("""([?&])acl:consumerKey=[^&]*&?"""), "$1")
            .replace(Regex("""[?&]$"""), "")
    }

    /**
     * ODPTのエンドポイントでは事業者によりファイル名が `AllLines.zip` / `NTBus.zip` / `AIILines.zip` / `Bus.zip` 等と異なるため、
     * 404 が返った場合に公式ポータル (`members-portal.odpt.org`) や代替パスへ自動フォールバックして確実にダウンロードする。
     */
    private fun downloadUrlWithOdptFallbacks(
        primaryUrl: String,
        token: String?,
        targetFile: File,
        onPercent: (Int) -> Unit
    ) {
        val candidateUrls = LinkedHashSet<String>()
        candidateUrls.add(primaryUrl)

        if (primaryUrl.contains("odpt.org/api/v4/files/", ignoreCase = true)) {
            // ODPT公式ポータルメタデータから最新の正確なURL（特定date=YYYYMMDD含む）を検索してフォールバック候補に追加
            val opMatch = Regex("""/api/v4/files/(?:odpt/)?([^/]+)/([^/?]+)""").find(primaryUrl)
            if (opMatch != null) {
                val operatorId = opMatch.groupValues[1]
                val filePart = opMatch.groupValues[2]
                // よくあるODPTファイル名の揺れを候補に追加
                val altFiles = when (operatorId) {
                    "NishiTokyoBus" -> listOf("NTBus.zip", "AllLines.zip")
                    "OdakyuBus" -> listOf("AIILines.zip", "AllLines.zip")
                    "KawasakiTsurumiRinkoBus" -> listOf("allrinko.zip", "AllLines.zip")
                    "YokohamaMunicipal" -> listOf("Bus.zip", "Train.zip", "AllLines.zip")
                    else -> listOf(filePart, "AllLines.zip", "alllines.zip")
                }.distinct()

                for (alt in altFiles) {
                    val altBase = "https://api.odpt.org/api/v4/files/odpt/$operatorId/$alt?date=current"
                    candidateUrls.add(buildAuthenticatedDistributionUrl(altBase, token))
                    val pubBase = "https://api-public.odpt.org/api/v4/files/odpt/$operatorId/$alt?date=current"
                    candidateUrls.add(buildAuthenticatedDistributionUrl(pubBase, null))
                }

                // members-portal.odpt.org のリソース一覧から当該事業者の最新改定日URLを解決
                resolveLatestOdptPortalUrls(operatorId, token).forEach { candidateUrls.add(it) }
            }
        }

        var lastError: Exception? = null
        for (cand in candidateUrls) {
            try {
                downloadUrlToFile(cand, targetFile, token, onPercent)
                if (targetFile.isFile && targetFile.length() >= 16L) {
                    return
                }
            } catch (e: Exception) {
                lastError = e
                // 認証エラー(401/403)かつ api-public 候補が残っていない場合はそのままエラーを保持して次候補を試す
            }
        }
        throw lastError ?: IllegalStateException("GTFSファイルのダウンロードに失敗しました")
    }

    /**
     * `https://members-portal.odpt.org/api/v1/resources?format=gtfs` から指定事業者 (`operatorLabel`) の最新データセットURLを動的に解決する。
     */
    internal fun resolveLatestOdptPortalUrls(operatorLabel: String, token: String?): List<String> {
        return runCatching {
            val conn = (URL("https://members-portal.odpt.org/api/v1/resources?format=gtfs").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
            }
            try {
                if (conn.responseCode != 200) return emptyList()
                val raw = conn.inputStream.readBytes()
                val text = if (raw.size >= 2 && raw[0] == 0x1f.toByte() && raw[1] == 0x8b.toByte()) {
                    GZIPInputStream(raw.inputStream()).bufferedReader(Charsets.UTF_8).use { it.readText() }
                } else {
                    String(raw, Charsets.UTF_8)
                }
                val arr = org.json.JSONArray(text)
                val urls = ArrayList<String>()
                for (i in 0 until arr.length()) {
                    val opObj = arr.getJSONObject(i)
                    if (!opObj.optString("label").equals(operatorLabel, ignoreCase = true) &&
                        !opObj.optString("name_ja").contains(operatorLabel, ignoreCase = true)
                    ) continue
                    val datasets = opObj.optJSONArray("datasets") ?: continue
                    for (j in 0 until datasets.length()) {
                        val ds = datasets.getJSONObject(j)
                        val resources = ds.optJSONArray("dataresource") ?: continue
                        if (resources.length() > 0) {
                            val latest = resources.getJSONObject(resources.length() - 1)
                            val rawUrl = latest.optString("url", "")
                            if (rawUrl.isNotBlank()) {
                                urls.add(buildAuthenticatedDistributionUrl(rawUrl, token))
                            }
                        }
                    }
                }
                urls
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun importFromFile(
        context: Context,
        sourceFile: File,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit,
        sourceUrl: String? = null
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        try {
            check(sourceFile.isFile && sourceFile.length() >= 16L) { "インポート対象のファイルが空か破損しています" }
            val header = ByteArray(16)
            sourceFile.inputStream().use { it.read(header) }

            val isZip = header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte() &&
                    header[2] == 3.toByte() && header[3] == 4.toByte()
            val isGzip = header[0] == 0x1f.toByte() && header[1] == 0x8b.toByte()
            val isSqlite = String(header, 0, 15, Charsets.US_ASCII) == "SQLite format 3"

            when {
                isZip -> {
                    val parsedList = sourceFile.inputStream().use { stream ->
                        GtfsFeedParser.parseZipAll(stream, customPrefix, customOperatorName, progress)
                    }
                    applyParsedGtfsListToDatabase(context, parsedList, progress, sourceUrl = sourceUrl)
                }
                isGzip -> {
                    val dbDir = requireNotNull(context.getExternalFilesDir("timetable"))
                    val decompressed = File(dbDir, "gtfs_decompressed.tmp")
                    try {
                        progress("圧縮データを展開中…", 40)
                        GZIPInputStream(BufferedInputStream(sourceFile.inputStream())).use { gz ->
                            decompressed.outputStream().use { out ->
                                gz.copyTo(out, 64 * 1024)
                                out.fd.sync()
                            }
                        }
                        importFromFile(context, decompressed, customPrefix, customOperatorName, progress, sourceUrl = sourceUrl)
                    } finally {
                        decompressed.delete()
                    }
                }
                isSqlite -> {
                    applySqliteFileToDatabase(context, sourceFile, customPrefix, progress, sourceUrl = sourceUrl)
                }
                else -> {
                    UpdateApplyResult.Failure("未対応のファイル形式です。GTFS (.zip) または 時刻表DB (.db / .db.gz / .bundle) を選択してください")
                }
            }
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.localizedMessage ?: e.message ?: "GTFSデータのインポートに失敗しました")
        }
    }

    /**
     * 端末上で複数選択されたGTFS (.zip) / 時刻表DB (.db / .db.gz / .bundle) のURI群を順次解析・統合し、
     * 単一のトランザクション・ステージングで `timetable.db` に一括反映する。
     */
    suspend fun importFromUris(
        context: Context,
        uris: List<Uri>,
        customPrefix: String? = null,
        customOperatorName: String? = null,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) return@withContext UpdateApplyResult.Failure("ファイルが選択されていません")
        if (uris.size == 1) {
            return@withContext importFromUri(context, uris.first(), customPrefix, customOperatorName, progress)
        }
        var totalImportedTrips = 0
        val importedNames = ArrayList<String>()
        var lastValidity = ""
        uris.forEachIndexed { idx, uri ->
            val basePct = (idx * 100) / uris.size
            val res = importFromUri(
                context = context,
                uri = uri,
                customPrefix = null,
                customOperatorName = null
            ) { msg, subPct ->
                val overallPct = (basePct + (subPct / uris.size)).coerceIn(1, 99)
                progress("(${idx + 1}/${uris.size}) $msg", overallPct)
            }
            when (res) {
                is UpdateApplyResult.Success -> {
                    totalImportedTrips += res.tripCount
                    importedNames.add(res.version)
                    if (res.validityText.isNotBlank()) lastValidity = res.validityText
                }
                is UpdateApplyResult.Failure -> {
                    if (idx == uris.lastIndex && importedNames.isEmpty()) {
                        return@withContext res
                    }
                }
            }
        }
        UpdateApplyResult.Success(
            version = importedNames.joinToString(" / "),
            validityText = lastValidity,
            tripCount = totalImportedTrips
        )
    }

    fun applyParsedGtfsToDatabase(
        context: Context,
        parsed: ParsedGtfsFeed,
        progress: (String, Int) -> Unit,
        sourceUrl: String? = null
    ): UpdateApplyResult = applyParsedGtfsListToDatabase(context, listOf(parsed), progress, sourceUrl = sourceUrl)

    /**
     * 解析済みGTFSフィード群（単一または親ZIP内の複数GTFSフィード）をシードDBに構築した上で、
     * ステージングコピーへ `KeioDatabase.merge` で安全にマージし、`timetable.db` をアトミック更新する。
     */
    fun applyParsedGtfsListToDatabase(
        context: Context,
        parsedList: List<ParsedGtfsFeed>,
        progress: (String, Int) -> Unit,
        sourceUrl: String? = null
    ): UpdateApplyResult {
        if (parsedList.isEmpty()) return UpdateApplyResult.Failure("有効なGTFSフィードが含まれていません")
        val target = TimetableDb.resolveDatabaseFile(context)
            ?: TransitUpdateManager.currentDatabaseFile(context)
            ?: return UpdateApplyResult.Failure("時刻表DBの保存先を開けません")
        val dbDir = target.parentFile ?: return UpdateApplyResult.Failure("時刻表DBディレクトリを開けません")
        dbDir.mkdirs()

        val seedFile = File(dbDir, "gtfs_seed.tmp.db")
        val stagedFile = File(dbDir, "timetable.gtfs.staged.db")
        try {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(seedFile.path + suffix).delete()
                File(stagedFile.path + suffix).delete()
            }

            KeioDatabase.checkpointWalIfNeeded(target)
            var stagedInitialized = false
            if (target.isFile && target.length() > 1024L) {
                target.copyTo(stagedFile, overwrite = true)
                stagedInitialized = true
            }

            var totalTrips = 0
            val opNames = ArrayList<String>()
            var lastValidity = ""

            parsedList.forEachIndexed { idx, parsed ->
                val stepPct = 82 + ((idx + 1) * 14 / parsedList.size)
                progress("${parsed.operatorName} のGTFSデータを時刻表DBへ統合中… (${idx + 1}/${parsedList.size})", stepPct)
                for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                    File(seedFile.path + suffix).delete()
                }
                buildSeedDatabaseFile(seedFile, parsed, sourceUrl = sourceUrl)
                val seedSha256 = sha256Hex(seedFile)
                if (!stagedInitialized) {
                    seedFile.copyTo(stagedFile, overwrite = true)
                    stagedInitialized = true
                }
                KeioDatabase.merge(
                    target = stagedFile,
                    seed = seedFile,
                    version = seedSha256,
                    prefix = parsed.prefix,
                    versionKey = parsed.versionKey
                )
                totalTrips += parsed.trips.size
                opNames.add("${parsed.operatorName} (${parsed.feedVersion})")
                if (parsed.validityText.isNotBlank()) lastValidity = parsed.validityText
            }

            progress("更新データベースを検証・反映中…", 98)
            KeioDatabase.validate(stagedFile, quickCheck = false)
            KeioDatabase.checkpointWalIfNeeded(target)
            TimetableDb.closeAndInvalidateAll()
            DataFileIO.commit(stagedFile, target)
            target.setLastModified(System.currentTimeMillis())

            progress("完了", 100)
            return UpdateApplyResult.Success(
                version = opNames.joinToString(" / "),
                validityText = lastValidity,
                tripCount = totalTrips
            )
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(seedFile.path + suffix).delete()
                File(stagedFile.path + suffix).delete()
            }
        }
    }

    /**
     * 特定の収録済みGTFS事業者 (`prefix`) を配布元URL（記録済み `source_url` またはプリセットカタログURL）から最新データに更新する。
     */
    suspend fun updateFeedFromSource(
        context: Context,
        prefix: String,
        operatorName: String,
        odptToken: String? = null,
        explicitSourceUrl: String? = null,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val resolvedToken = odptToken?.trim()?.takeIf { it.isNotBlank() }
            ?: AppSettings.readStoredOdptApiKey(context)

        val preset = GtfsFeedParser.OPEN_DATA_PRESETS.firstOrNull { it.prefix == prefix }
        val urlToUse = explicitSourceUrl?.takeIf { it.isNotBlank() }
            ?: preset?.url
            ?: return@withContext UpdateApplyResult.Failure("「$operatorName」の配布元URLが設定されていません")

        if ((preset?.requiresOdptToken == true || urlToUse.contains("://api.odpt.org/", ignoreCase = true)) &&
            resolvedToken.isNullOrBlank() &&
            !urlToUse.contains("acl:consumerKey=")
        ) {
            return@withContext UpdateApplyResult.Failure("「$operatorName」のODPT更新にはアクセストークン (acl:consumerKey) の入力が必要です")
        }

        importFromUrl(
            context = context,
            urlString = urlToUse,
            odptToken = resolvedToken,
            customPrefix = prefix,
            customOperatorName = operatorName,
            progress = progress
        )
    }

    /**
     * 現在収録されているGTFS事業者のうち、配布元URL（ODPT / GTFS-Data.jp 等）が存在し利用可能なすべてのフィードを一括アップデートする。
     * - トークン (`odptToken`) が入力されていれば要トークンODPT事業者（西東京バス・京王バス・小田急バス・関東バス・横浜市営・川崎市バス・臨港バス等）も一括更新。
     * - トークン未入力時はトークン不要なオープンデータ事業者（都営バス・つくバス・くるりんバス・大利根交通等）のみを更新。
     */
    suspend fun syncAllConfiguredRemoteFeeds(
        context: Context,
        odptToken: String? = null,
        includeAllPresetsWithToken: Boolean = false,
        progress: (String, Int) -> Unit
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        val resolvedToken = odptToken?.trim()?.takeIf { it.isNotBlank() }
            ?: AppSettings.readStoredOdptApiKey(context)

        val installed = TransitUpdateManager.getInstalledFeedsSummary(context)
        val targets = LinkedHashMap<String, Triple<String, String, String>>() // prefix -> (operatorName, url, prefix)

        for (feed in installed) {
            val url = feed.sourceUrl.ifBlank {
                GtfsFeedParser.OPEN_DATA_PRESETS.firstOrNull { it.prefix == feed.prefix }?.url.orEmpty()
            }
            if (url.isBlank()) continue
            val needsToken = url.contains("://api.odpt.org/", ignoreCase = true)
            if (needsToken && resolvedToken.isNullOrBlank()) continue
            targets[feed.prefix] = Triple(feed.operatorName, url, feed.prefix)
        }

        // トークンが指定されており、かつ主要ODPTバス事業者の自動アップデートが有効な場合は西東京バス・京王バス・都営バスを確実に含める
        if (!resolvedToken.isNullOrBlank() || includeAllPresetsWithToken) {
            val corePresets = GtfsFeedParser.OPEN_DATA_PRESETS.filter {
                it.id in setOf("nishitokyo_bus", "keio_bus", "toei_bus") &&
                        (!it.requiresOdptToken || !resolvedToken.isNullOrBlank())
            }
            for (p in corePresets) {
                if (!targets.containsKey(p.prefix)) {
                    targets[p.prefix] = Triple(p.operatorName, p.url, p.prefix)
                }
            }
        }

        if (targets.isEmpty()) {
            return@withContext if (resolvedToken.isNullOrBlank()) {
                UpdateApplyResult.Failure("更新可能なGTFS配布元が見つかりません。ODPTトークンを入力するか、カタログから事業者を追加してください")
            } else {
                UpdateApplyResult.Failure("更新対象のGTFS配布元がありません")
            }
        }

        val targetList = targets.values.toList()
        var totalTrips = 0
        val updatedNames = ArrayList<String>()
        var lastValidity = ""
        val errors = ArrayList<String>()

        targetList.forEachIndexed { idx, (opName, url, prefix) ->
            val basePct = (idx * 100) / targetList.size
            val res = importFromUrl(
                context = context,
                urlString = url,
                odptToken = resolvedToken,
                customPrefix = prefix,
                customOperatorName = opName
            ) { msg, subPct ->
                val pct = (basePct + (subPct / targetList.size)).coerceIn(1, 99)
                progress("[${idx + 1}/${targetList.size} $opName] $msg", pct)
            }
            when (res) {
                is UpdateApplyResult.Success -> {
                    totalTrips += res.tripCount
                    updatedNames.add(opName)
                    if (res.validityText.isNotBlank()) lastValidity = res.validityText
                }
                is UpdateApplyResult.Failure -> {
                    errors.add("$opName: ${res.message}")
                }
            }
        }

        if (updatedNames.isEmpty()) {
            UpdateApplyResult.Failure(errors.joinToString("\n").ifBlank { "GTFS配布元からの更新に失敗しました" })
        } else {
            val suffix = if (errors.isNotEmpty()) "（一部スキップ: ${errors.size}社）" else ""
            UpdateApplyResult.Success(
                version = "${updatedNames.joinToString("・")}$suffix",
                validityText = lastValidity,
                tripCount = totalTrips
            )
        }
    }

    /**
     * 追加インポートされた任意のGTFSフィード（prefix）を `timetable.db` から安全にアンインストール（削除）する。
     */
    suspend fun removeFeedByPrefix(
        context: Context,
        prefix: String,
        operatorName: String,
        progress: (String, Int) -> Unit = { _, _ -> }
    ): UpdateApplyResult = withContext(Dispatchers.IO) {
        if (!KeioDatabase.isValidPrefix(prefix) || prefix == "BASE_GTFS:") {
            return@withContext UpdateApplyResult.Failure("ベースGTFSは削除できません")
        }
        val target = TimetableDb.resolveDatabaseFile(context)
            ?: TransitUpdateManager.currentDatabaseFile(context)
            ?: return@withContext UpdateApplyResult.Failure("時刻表DBが見つかりません")
        val dbDir = target.parentFile ?: return@withContext UpdateApplyResult.Failure("保存先ディレクトリを開けません")
        val stagedFile = File(dbDir, "timetable.remove.staged.db")
        try {
            progress("「$operatorName」のデータを削除中…", 30)
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(stagedFile.path + suffix).delete()
            }
            KeioDatabase.checkpointWalIfNeeded(target)
            target.copyTo(stagedFile, overwrite = true)

            var remainingTrips = 0
            KeioDatabase.openDb(stagedFile, writable = true).use { db ->
                db.beginTransaction()
                try {
                    val owned = "substr(trip_id,1,${prefix.length}) = '$prefix'"
                    db.execSQL("DELETE FROM stop_times WHERE trip IN (SELECT trip_no FROM trips WHERE $owned)")
                    db.execSQL("DELETE FROM trips WHERE $owned")
                    for ((table, key) in listOf(
                        "stops" to "stop_id",
                        "stations" to "station_id",
                        "routes" to "route_id",
                        "calendar" to "service_id",
                        "calendar_dates" to "service_id",
                        "fares" to "route_id",
                        "station_operators" to "station_id"
                    )) {
                        runCatching { db.execSQL("DELETE FROM $table WHERE substr($key,1,${prefix.length}) = '$prefix'") }
                    }
                    val feedCols = mutableSetOf<String>()
                    db.rawQuery("PRAGMA table_info(feeds)", null).use { c -> while (c.moveToNext()) feedCols.add(c.getString(1)) }
                    val feedKey = if ("prefix" in feedCols) "prefix" else "feed_id"
                    runCatching { db.execSQL("DELETE FROM feeds WHERE $feedKey = ?", arrayOf(prefix)) }
                    val verKey = GtfsFeedParser.versionKeyForPrefix(prefix)
                    val noteKey = verKey.removeSuffix(".version") + ".note"
                    val srcKey = verKey.removeSuffix(".version") + ".source_url"
                    runCatching { db.execSQL("DELETE FROM app_data WHERE key IN (?, ?, ?)", arrayOf(verKey, noteKey, srcKey)) }
                    remainingTrips = db.rawQuery("SELECT COUNT(*) FROM trips", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
                    db.setTransactionSuccessful()
                } finally {
                    if (db.isOpen) {
                        runCatching { if (db.inTransaction()) db.endTransaction() }
                    }
                }
            }
            progress("データベースを検証・反映中…", 90)
            KeioDatabase.validate(stagedFile, quickCheck = false)
            KeioDatabase.checkpointWalIfNeeded(target)
            TimetableDb.closeAndInvalidateAll()
            DataFileIO.commit(stagedFile, target)
            target.setLastModified(System.currentTimeMillis())
            progress("完了", 100)
            UpdateApplyResult.Success("$operatorName を削除済み", "", remainingTrips)
        } catch (e: Exception) {
            UpdateApplyResult.Failure(e.localizedMessage ?: e.message ?: "フィード削除に失敗しました")
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(stagedFile.path + suffix).delete()
            }
        }
    }

    private fun buildSeedDatabaseFile(seedFile: File, parsed: ParsedGtfsFeed, sourceUrl: String? = null) {
        SQLiteDatabase.openOrCreateDatabase(seedFile, null).use { db ->
            db.beginTransaction()
            try {
                db.execSQL("CREATE TABLE meta (key TEXT PRIMARY KEY, value TEXT)")
                db.execSQL("CREATE TABLE feeds (feed_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER)")
                db.execSQL("CREATE TABLE stations (station_id TEXT PRIMARY KEY, name TEXT, lat REAL, lon REAL, kana TEXT, grp TEXT, kind TEXT)")
                db.execSQL("CREATE TABLE stops (stop_id TEXT PRIMARY KEY, station_id TEXT, name TEXT, platform TEXT, zone TEXT)")
                db.execSQL("CREATE TABLE routes (route_id TEXT PRIMARY KEY, operator TEXT, name TEXT, long_name TEXT, color INTEGER, route_type INTEGER)")
                db.execSQL("CREATE TABLE trips (trip_no INTEGER PRIMARY KEY, trip_id TEXT UNIQUE, route_id TEXT, service_id TEXT, headsign TEXT, train_type TEXT)")
                db.execSQL("CREATE TABLE stop_times (trip INTEGER, seq INTEGER, stop_id TEXT, station_id TEXT, arr_sec INTEGER, dep_sec INTEGER, headsign TEXT, can_board INTEGER, can_alight INTEGER)")
                db.execSQL("CREATE TABLE calendar (service_id TEXT PRIMARY KEY, start_date INTEGER, end_date INTEGER, mon INTEGER, tue INTEGER, wed INTEGER, thu INTEGER, fri INTEGER, sat INTEGER, sun INTEGER)")
                db.execSQL("CREATE TABLE calendar_dates (service_id TEXT, date INTEGER, exception_type INTEGER)")
                db.execSQL("CREATE TABLE fares (route_id TEXT, from_zone TEXT, to_zone TEXT, price INTEGER)")
                db.execSQL("CREATE TABLE station_operators (station_id TEXT, operator TEXT, PRIMARY KEY (station_id, operator))")
                db.execSQL("CREATE TABLE app_data (key TEXT PRIMARY KEY, value TEXT)")

                db.execSQL("INSERT INTO meta VALUES ('schema_version', '5')")
                db.execSQL("INSERT INTO feeds VALUES (?, ?, ?)", arrayOf<Any>(parsed.prefix, parsed.startDate, parsed.endDate))

                val stStmt = db.compileStatement("INSERT OR REPLACE INTO stations VALUES (?, ?, ?, ?, ?, ?, ?)")
                val opStmt = db.compileStatement("INSERT OR REPLACE INTO station_operators VALUES (?, ?)")
                for (s in parsed.stations) {
                    stStmt.clearBindings()
                    stStmt.bindString(1, s.stationId)
                    stStmt.bindString(2, s.name)
                    stStmt.bindDouble(3, s.lat)
                    stStmt.bindDouble(4, s.lon)
                    stStmt.bindString(5, s.kana)
                    stStmt.bindString(6, s.grp)
                    stStmt.bindString(7, s.kind)
                    stStmt.executeInsert()

                    if (s.kind == "rail") {
                        opStmt.clearBindings()
                        opStmt.bindString(1, s.stationId)
                        opStmt.bindString(2, parsed.operatorName)
                        opStmt.executeInsert()
                    }
                }

                val stopStmt = db.compileStatement("INSERT OR REPLACE INTO stops VALUES (?, ?, ?, ?, ?)")
                for (st in parsed.stops) {
                    stopStmt.clearBindings()
                    stopStmt.bindString(1, st.stopId)
                    stopStmt.bindString(2, st.stationId)
                    stopStmt.bindString(3, st.name)
                    stopStmt.bindString(4, st.platform)
                    if (st.zone != null) stopStmt.bindString(5, st.zone) else stopStmt.bindNull(5)
                    stopStmt.executeInsert()
                }

                val routeStmt = db.compileStatement("INSERT OR REPLACE INTO routes VALUES (?, ?, ?, ?, ?, ?)")
                for (r in parsed.routes) {
                    routeStmt.clearBindings()
                    routeStmt.bindString(1, r.routeId)
                    routeStmt.bindString(2, r.operator)
                    routeStmt.bindString(3, r.name)
                    routeStmt.bindString(4, r.longName)
                    routeStmt.bindLong(5, r.color.toLong())
                    routeStmt.bindLong(6, r.routeType.toLong())
                    routeStmt.executeInsert()
                }

                val calStmt = db.compileStatement("INSERT OR REPLACE INTO calendar VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)")
                for (c in parsed.calendars) {
                    calStmt.clearBindings()
                    calStmt.bindString(1, c.serviceId)
                    calStmt.bindLong(2, c.startDate.toLong())
                    calStmt.bindLong(3, c.endDate.toLong())
                    calStmt.bindLong(4, c.mon.toLong())
                    calStmt.bindLong(5, c.tue.toLong())
                    calStmt.bindLong(6, c.wed.toLong())
                    calStmt.bindLong(7, c.thu.toLong())
                    calStmt.bindLong(8, c.fri.toLong())
                    calStmt.bindLong(9, c.sat.toLong())
                    calStmt.bindLong(10, c.sun.toLong())
                    calStmt.executeInsert()
                }

                val calDateStmt = db.compileStatement("INSERT INTO calendar_dates VALUES (?, ?, ?)")
                for (cd in parsed.calendarDates) {
                    calDateStmt.clearBindings()
                    calDateStmt.bindString(1, cd.serviceId)
                    calDateStmt.bindLong(2, cd.date.toLong())
                    calDateStmt.bindLong(3, cd.exceptionType.toLong())
                    calDateStmt.executeInsert()
                }

                val tripStmt = db.compileStatement("INSERT INTO trips VALUES (?, ?, ?, ?, ?, ?)")
                for (t in parsed.trips) {
                    tripStmt.clearBindings()
                    tripStmt.bindLong(1, t.tripNo.toLong())
                    tripStmt.bindString(2, t.tripId)
                    tripStmt.bindString(3, t.routeId)
                    tripStmt.bindString(4, t.serviceId)
                    tripStmt.bindString(5, t.headsign)
                    tripStmt.bindString(6, t.trainType)
                    tripStmt.executeInsert()
                }

                val stTimeStmt = db.compileStatement("INSERT INTO stop_times VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)")
                for (st in parsed.stopTimes) {
                    stTimeStmt.clearBindings()
                    stTimeStmt.bindLong(1, st.trip.toLong())
                    stTimeStmt.bindLong(2, st.seq.toLong())
                    stTimeStmt.bindString(3, st.stopId)
                    stTimeStmt.bindString(4, st.stationId)
                    stTimeStmt.bindLong(5, st.arrSec.toLong())
                    stTimeStmt.bindLong(6, st.depSec.toLong())
                    if (st.headsign != null) stTimeStmt.bindString(7, st.headsign) else stTimeStmt.bindNull(7)
                    stTimeStmt.bindLong(8, st.canBoard.toLong())
                    stTimeStmt.bindLong(9, st.canAlight.toLong())
                    stTimeStmt.executeInsert()
                }

                val fareStmt = db.compileStatement("INSERT OR IGNORE INTO fares VALUES (?, ?, ?, ?)")
                for (f in parsed.fares) {
                    fareStmt.clearBindings()
                    fareStmt.bindString(1, f.routeId)
                    fareStmt.bindString(2, f.fromZone)
                    fareStmt.bindString(3, f.toZone)
                    fareStmt.bindLong(4, f.price.toLong())
                    fareStmt.executeInsert()
                }

                val baseAppKey = parsed.versionKey.removeSuffix(".version")
                val noteKey = "$baseAppKey.note"
                db.execSQL("INSERT OR REPLACE INTO app_data VALUES (?, ?)", arrayOf(noteKey, parsed.note))
                if (!sourceUrl.isNullOrBlank()) {
                    db.execSQL("INSERT OR REPLACE INTO app_data VALUES (?, ?)", arrayOf("$baseAppKey.source_url", sourceUrl))
                }
                db.setTransactionSuccessful()
            } finally {
                if (db.isOpen) {
                    runCatching { if (db.inTransaction()) db.endTransaction() }
                }
            }
        }
    }

    /**
     * SQLiteファイル（単一事業者の .bundle シードDB または 統合 timetable.db）を判別し、
     * 既存の他事業者データや高尾着番線テーブルを失わずに安全にマージ・更新する。
     */
    private fun applySqliteFileToDatabase(
        context: Context,
        sqliteFile: File,
        customPrefix: String?,
        progress: (String, Int) -> Unit,
        sourceUrl: String? = null
    ): UpdateApplyResult {
        progress("SQLiteデータベースを検証中…", 65)
        KeioDatabase.validate(sqliteFile, quickCheck = true)

        val target = TimetableDb.resolveDatabaseFile(context)
            ?: TransitUpdateManager.currentDatabaseFile(context)
            ?: return UpdateApplyResult.Failure("保存先を開けません")
        val dbDir = target.parentFile ?: return UpdateApplyResult.Failure("保存先ディレクトリを開けません")
        dbDir.mkdirs()

        // 単一事業者シードDBかどうかを判定（feedsテーブルが1件でコロン終端プレフィックスを持つ場合）
        var detectedPrefix: String? = customPrefix?.takeIf { KeioDatabase.isValidPrefix(it) }
        var tripCount = 0
        var validityText = ""
        SQLiteDatabase.openDatabase(sqliteFile.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
            tripCount = db.rawQuery("SELECT COUNT(*) FROM trips", null).use { if (it.moveToFirst()) it.getInt(0) else 0 }
            val feedCols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info(feeds)", null).use { c -> while (c.moveToNext()) feedCols.add(c.getString(1)) }
            val feedIdCol = if ("feed_id" in feedCols) "feed_id" else "prefix"
            val feeds = ArrayList<String>()
            db.rawQuery("SELECT $feedIdCol, start_date, end_date FROM feeds", null).use { c ->
                var minS = Int.MAX_VALUE
                var maxE = 0
                while (c.moveToNext()) {
                    val f = c.getString(0).orEmpty()
                    if (f.isNotBlank()) feeds.add(f)
                    val s = c.getInt(1)
                    val e = c.getInt(2)
                    if (s in 19000101..29991231 && s < minS) minS = s
                    if (e in 19000101..29991231 && e > maxE) maxE = e
                }
                if (minS <= maxE && maxE > 0) {
                    validityText = "${minS / 10000}/${(minS / 100) % 100}/${minS % 100}〜${maxE / 10000}/${(maxE / 100) % 100}/${maxE % 100}"
                }
            }
            if (detectedPrefix == null && feeds.size == 1 && feeds[0].endsWith(":") && KeioDatabase.isValidPrefix(feeds[0])) {
                detectedPrefix = feeds[0]
            }
        }

        val fileSha = sha256Hex(sqliteFile)
        val staged = File(dbDir, "timetable.sqlite.staged.db")
        try {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(staged.path + suffix).delete()
            }
            KeioDatabase.checkpointWalIfNeeded(target)

            if (detectedPrefix != null && target.isFile && target.length() > 1024L) {
                progress("事業者バンドル（$detectedPrefix）を既存DBへ統合中…", 82)
                target.copyTo(staged, overwrite = true)
                val verKey = GtfsFeedParser.versionKeyForPrefix(detectedPrefix!!)
                KeioDatabase.merge(staged, sqliteFile, fileSha, detectedPrefix!!, verKey)
                if (!sourceUrl.isNullOrBlank()) {
                    val srcKey = verKey.removeSuffix(".version") + ".source_url"
                    KeioDatabase.setAppDataValue(staged, srcKey, sourceUrl)
                }
                val opName = KeioDatabase.operatorDisplayNameForPrefix(detectedPrefix!!)
                TimetableDb.closeAndInvalidateAll()
                DataFileIO.commit(staged, target)
                target.setLastModified(System.currentTimeMillis())
                return UpdateApplyResult.Success("$opName (${fileSha.take(8)})", validityText, tripCount)
            } else {
                progress("統合時刻表DBをステージング・全事業者バンドルを同期中…", 82)
                sqliteFile.copyTo(staged, overwrite = true)
                TransitUpdateManager.ensureBundledOperatorsAndTables(context, staged, target)
                val finalTrips = SQLiteDatabase.openDatabase(staged.path, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.rawQuery("SELECT COUNT(*) FROM trips", null).use { if (it.moveToFirst()) it.getInt(0) else tripCount }
                }
                KeioDatabase.validate(staged, quickCheck = false)
                TimetableDb.closeAndInvalidateAll()
                DataFileIO.commit(staged, target)
                target.setLastModified(System.currentTimeMillis())
                return UpdateApplyResult.Success("統合DB (${fileSha.take(8)})", validityText, finalTrips)
            }
        } finally {
            for (suffix in listOf("", "-wal", "-shm", "-journal")) {
                File(staged.path + suffix).delete()
            }
        }
    }

    private fun downloadUrlToFile(
        urlString: String,
        targetFile: File,
        token: String? = null,
        onPercent: (Int) -> Unit
    ) {
        val initialUrl = URL(urlString)
        val initialHost = initialUrl.host.orEmpty()
        var address = initialUrl
        repeat(6) {
            val conn = address.openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "OfflineTransitMap-Android/1.2")
            // 注意: ODPT (api.odpt.org / api-public.odpt.org) や GTFS-Data.jp (api.gtfs-data.jp) は
            // 302 リダイレクト先が Azure Blob Storage (*.blob.core.windows.net) や AWS S3 (*.amazonaws.com) の署名付きURLであり、
            // そこに Authorization: Bearer ヘッダが付与されるとクラウドストレージ側が「署名方式の競合 (HTTP 400 Bad Request)」で拒否する。
            // したがって、リダイレクト後の別ホストやクラウドストレージ、ODPT/GTFS-Data.jpには Authorization ヘッダを一切送信しない。
            val currentHost = address.host.orEmpty()
            val isSameOrigin = currentHost.equals(initialHost, ignoreCase = true)
            val isPresignedCloudStorage = currentHost.contains("blob.core.windows.net", ignoreCase = true) ||
                    currentHost.contains("amazonaws.com", ignoreCase = true) ||
                    currentHost.contains("storage.googleapis.com", ignoreCase = true) ||
                    currentHost.contains("cloudfront.net", ignoreCase = true) ||
                    currentHost.contains("githubusercontent.com", ignoreCase = true) ||
                    address.query.orEmpty().let { q ->
                        q.contains("sig=", ignoreCase = true) ||
                        q.contains("Signature=", ignoreCase = true) ||
                        q.contains("X-Amz-Signature=", ignoreCase = true) ||
                        q.contains("acl:consumerKey=", ignoreCase = true)
                    }
            if (!token.isNullOrBlank() &&
                isSameOrigin &&
                !isPresignedCloudStorage &&
                !currentHost.contains("odpt.org", ignoreCase = true) &&
                !currentHost.contains("gtfs-data.jp", ignoreCase = true)
            ) {
                conn.setRequestProperty("Authorization", if (token.startsWith("Bearer ", ignoreCase = true)) token else "Bearer $token")
            }
            try {
                val code = conn.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    address = URL(address, requireNotNull(conn.getHeaderField("Location")))
                } else if (code == 200) {
                    val total = conn.contentLengthLong
                    conn.inputStream.use { input ->
                        targetFile.outputStream().use { output ->
                            val buf = ByteArray(64 * 1024)
                            var readBytes = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                output.write(buf, 0, n)
                                readBytes += n
                                if (total > 0) {
                                    val pct = ((readBytes * 100L) / total).toInt().coerceIn(0, 100)
                                    if (pct != lastPct) {
                                        onPercent(pct)
                                        lastPct = pct
                                    }
                                }
                            }
                            output.fd.sync()
                        }
                    }
                    return
                } else if (code == 401 || code == 403) {
                    error("認証エラー (HTTP $code): ODPT APIトークン (acl:consumerKey) が正しいか確認してください")
                } else if (code == 404) {
                    error("指定されたURLにファイルが見つかりません (HTTP 404)")
                } else {
                    error("ダウンロードに失敗しました (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        }
        error("リダイレクト回数が上限を超えました")
    }

    internal fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
