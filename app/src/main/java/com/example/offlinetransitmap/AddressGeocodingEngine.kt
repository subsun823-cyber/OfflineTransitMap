package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.location.Geocoder
import org.json.JSONArray
import java.net.URLEncoder
import java.util.Locale

/**
 * 日本語住所の解析・オフライン特定（pois.db）・オンラインピンポイント特定（国土地理院API + Android Geocoder）
 * を統合する住所ジオコーディングエンジン。
 *
 * - オフライン時: 全角/半角・郵便番号・漢数字丁目（3-20-3 ➔ 三丁目）を正規化し、pois.db の収録住所からエリア重心を即時算出
 * - オンライン時: 国土地理院 AddressSearch API（応答数百バイト・APIキー不要・128kbpsでも一瞬で受信）で番地・号までピンポイント特定
 */
object AddressGeocodingEngine {

    data class ParsedAddress(
        val rawQuery: String,
        val normalizedQuery: String,
        val prefecture: String?,
        val municipality: String?,
        val town: String?,
        val chomeNumber: Int?,
        val chomeKanji: String?,
        val banchi: String?
    )

    private val PREFECTURES = listOf(
        "北海道", "青森県", "岩手県", "宮城県", "秋田県", "山形県", "福島県",
        "茨城県", "栃木県", "群馬県", "埼玉県", "千葉県", "東京都", "神奈川県",
        "新潟県", "富山県", "石川県", "福井県", "山梨県", "長野県", "岐阜県",
        "静岡県", "愛知県", "三重県", "滋賀県", "京都府", "大阪府", "兵庫県",
        "奈良県", "和歌山県", "鳥取県", "島根県", "岡山県", "広島県", "山口県",
        "徳島県", "香川県", "愛媛県", "高知県", "福岡県", "佐賀県", "長崎県",
        "熊本県", "大分県", "宮崎県", "鹿児島県", "沖縄県"
    )

    private val KANJI_DIGITS = arrayOf("", "一", "二", "三", "四", "五", "六", "七", "八", "九")

    internal fun numberToKanji(n: Int): String {
        if (n <= 0 || n >= 100) return n.toString()
        val tens = n / 10
        val ones = n % 10
        return buildString {
            if (tens > 0) {
                if (tens > 1) append(KANJI_DIGITS[tens])
                append('十')
            }
            if (ones > 0) append(KANJI_DIGITS[ones])
        }
    }

    /**
     * 全角英数・ハイフン・郵便番号記号を半角標準形式へ正規化
     */
    internal fun normalizeAddressText(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw.trim()) {
            when {
                ch in '０'..'９' -> sb.append((ch.code - '０'.code + '0'.code).toChar())
                ch in 'Ａ'..'Ｚ' -> sb.append((ch.code - 'Ａ'.code + 'A'.code).toChar())
                ch in 'ａ'..'ｚ' -> sb.append((ch.code - 'ａ'.code + 'a'.code).toChar())
                ch == '　' -> sb.append(' ')
                ch == '－' || ch == '−' || ch == '―' || ch == '‐' || ch == 'ー' -> {
                    // カタカナの直後の「ー」（例: ゲートウェイ）は保持し、数字前後の長音のみハイフン化
                    val prev = sb.lastOrNull()
                    if (prev != null && prev.isDigit()) sb.append('-') else sb.append(ch)
                }
                else -> sb.append(ch)
            }
        }
        // 先頭の郵便番号 (〒185-0021 等) を除去
        return sb.toString()
            .replace(Regex("^〒?\\s*\\d{3}-?\\d{4}\\s*"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * 入力クエリが「住所らしい」かどうかを判定する純粋関数
     */
    fun isAddressLikeQuery(query: String): Boolean {
        val norm = normalizeAddressText(query)
        if (norm.length < 3) return false
        if (query.trim().startsWith("〒")) return true
        if (PREFECTURES.any { norm.startsWith(it) }) return true
        if (norm.contains("丁目") || norm.contains("番地")) return true
        // 市区町村名 + 町名または数字（例: 国分寺市南町3-20 / 新宿区西新宿2-8-1 / 立川市曙町）
        val hasMuni = Regex("[一-龥ぁ-んァ-ヶ]{1,6}[市区町村].+").containsMatchIn(norm)
        if (hasMuni) return true
        // 町名 + 番地ハイフン（例: 南町3-20-3 / 西新宿2-8）
        if (Regex("[一-龥ぁ-んァ-ヶ]{2,}\\s*\\d{1,3}-\\d{1,4}").containsMatchIn(norm)) return true
        return false
    }

    /**
     * 日本語住所を都道府県・市区町村・町名・丁目・番地へ構造化分解する純粋関数
     */
    fun parseAddressQuery(query: String): ParsedAddress {
        val norm = normalizeAddressText(query)
        var rest = norm

        val pref = PREFECTURES.firstOrNull { rest.startsWith(it) }
        if (pref != null) {
            rest = rest.removePrefix(pref).trim()
        }

        // 政令指定都市の区（例: 横浜市西区、さいたま市大宮区）または一般市区町村
        var muni: String? = null
        val muniRegex = Regex("^([一-龥ぁ-んァ-ヶ]{1,6}?市[一-龥ぁ-んァ-ヶ]{1,5}?区|[一-龥ぁ-んァ-ヶ]{1,6}?郡[一-龥ぁ-んァ-ヶ]{1,5}?[町村]|[一-龥ぁ-んァ-ヶ]{1,6}?[市区町村])")
        muniRegex.find(rest)?.let { m ->
            muni = m.value
            rest = rest.removePrefix(m.value).trim()
        }

        // 丁目・番地の抽出
        var chomeNum: Int? = null
        var chomeKanji: String? = null
        var banchi: String? = null
        var town: String? = null

        val kanjiChomeRegex = Regex("^(.*?)([一二三四五六七八九十]{1,3})丁目(.*)$")
        val arabicChomeRegex = Regex("^(.*?)(\\d{1,2})丁目(.*)$")
        val hyphenNumRegex = Regex("^([^0-9\\s]+?)\\s*(\\d{1,2})-(\\d{1,4}(?:-\\d{1,4})?)$")

        val km = kanjiChomeRegex.find(rest)
        val am = arabicChomeRegex.find(rest)
        val hm = hyphenNumRegex.find(rest)

        when {
            km != null -> {
                town = km.groupValues[1].trim().ifEmpty { null }
                chomeKanji = "${km.groupValues[2]}丁目"
                banchi = km.groupValues[3].trim().trimStart('-').ifEmpty { null }
            }
            am != null -> {
                town = am.groupValues[1].trim().ifEmpty { null }
                chomeNum = am.groupValues[2].toIntOrNull()
                chomeKanji = chomeNum?.let { "${numberToKanji(it)}丁目" }
                banchi = am.groupValues[3].trim().trimStart('-').ifEmpty { null }
            }
            hm != null -> {
                town = hm.groupValues[1].trim().ifEmpty { null }
                chomeNum = hm.groupValues[2].toIntOrNull()
                chomeKanji = chomeNum?.let { "${numberToKanji(it)}丁目" }
                banchi = hm.groupValues[3].trim().ifEmpty { null }
            }
            else -> {
                // 末尾の番地数字を分離
                val tailNum = Regex("^([^0-9\\s]+)\\s*(\\d.*)$").find(rest)
                if (tailNum != null) {
                    town = tailNum.groupValues[1].trim().ifEmpty { null }
                    banchi = tailNum.groupValues[2].trim().ifEmpty { null }
                } else {
                    town = rest.ifEmpty { null }
                }
            }
        }

        return ParsedAddress(
            rawQuery = query.trim(),
            normalizedQuery = norm,
            prefecture = pref,
            municipality = muni,
            town = town,
            chomeNumber = chomeNum,
            chomeKanji = chomeKanji,
            banchi = banchi
        )
    }

    /**
     * オフライン住所特定: pois.db 内の収録住所（detail / locality）から最も一致度の高いエリア重心を算出
     */
    fun resolveOfflineAddress(db: SQLiteDatabase?, query: String): PlaceItem? {
        if (db == null || !db.isOpen) return null
        val parsed = parseAddressQuery(query)
        val muni = parsed.municipality.orEmpty()
        val town = parsed.town.orEmpty()
        val chomeK = parsed.chomeKanji.orEmpty()

        // 検索パターンの優先順（細かい丁目一致 ➔ 町名一致 ➔ 市区町村一致）
        val candidates = ArrayList<Pair<String, List<String>>>()
        if (muni.isNotEmpty() && town.isNotEmpty() && chomeK.isNotEmpty()) {
            candidates.add("${muni}${town}${chomeK}" to listOf("%${muni}${town}${chomeK}%"))
            candidates.add("${muni} ${town}${chomeK}" to listOf("%${muni}%", "%${town}${chomeK}%"))
        }
        if (town.isNotEmpty() && chomeK.isNotEmpty()) {
            candidates.add("${town}${chomeK}" to listOf("%${town}${chomeK}%"))
        }
        if (muni.isNotEmpty() && town.isNotEmpty()) {
            candidates.add("${muni}${town}" to listOf("%${muni}${town}%"))
            candidates.add("${muni} ${town}" to listOf("%${muni}%", "%${town}%"))
        }
        if (town.isNotEmpty()) {
            candidates.add(town to listOf("%${town}%"))
        }
        if (muni.isNotEmpty()) {
            candidates.add(muni to listOf("%${muni}%"))
        }

        for ((label, patterns) in candidates) {
            val where = patterns.joinToString(" AND ") { "(detail LIKE ? OR name LIKE ?)" }
            val args = ArrayList<String>(patterns.size * 2)
            for (p in patterns) {
                args.add(p)
                args.add(p)
            }
            try {
                db.rawQuery(
                    "SELECT AVG(lat), AVG(lon), COUNT(*) FROM pois WHERE $where LIMIT 1",
                    args.toTypedArray()
                ).use { c ->
                    if (c.moveToFirst()) {
                        val cnt = c.getInt(2)
                        if (cnt > 0) {
                            val avgLat = c.getDouble(0)
                            val avgLon = c.getDouble(1)
                            if (avgLat in 20.0..46.0 && avgLon in 122.0..154.0) {
                                return PlaceItem(
                                    id = "addr_offline_${parsed.normalizedQuery.hashCode()}",
                                    name = parsed.normalizedQuery,
                                    kana = "",
                                    lat = avgLat,
                                    lon = avgLon,
                                    category = PlaceCategory.LANDMARK,
                                    detail = "📍 住所（オフライン特定 · ${label}付近）"
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    /**
     * オンライン住所ピンポイント特定: 国土地理院公式 AddressSearch API（超軽量・128kbps対応）
     * ＋ Android 標準 Geocoder フォールバック
     */
    fun geocodeOnlineAddress(context: Context, query: String, maxResults: Int = 5): List<PlaceItem> {
        val norm = normalizeAddressText(query)
        if (norm.length < 3) return emptyList()

        val out = ArrayList<PlaceItem>()
        val seenTitles = HashSet<String>()

        // 1. 国土地理院 AddressSearch API（応答数百バイト・APIキー不要・日本全国番地号対応）
        runCatching {
            val encoded = URLEncoder.encode(norm, "UTF-8")
            val url = "https://msearch.gsi.go.jp/address-search/AddressSearch?q=$encoded"
            val res = LowBandwidthHttpHelper.fetchBytes(context, url, maxRetries = 1)
            if (res is LowBandwidthHttpHelper.FetchResult.Success && res.bytes.size > 4) {
                val arr = JSONArray(String(res.bytes, Charsets.UTF_8))
                for (i in 0 until minOf(arr.length(), maxResults)) {
                    val feat = arr.optJSONObject(i) ?: continue
                    val geom = feat.optJSONObject("geometry") ?: continue
                    val coords = geom.optJSONArray("coordinates") ?: continue
                    if (coords.length() < 2) continue
                    val lon = coords.optDouble(0, Double.NaN)
                    val lat = coords.optDouble(1, Double.NaN)
                    if (lat.isNaN() || lon.isNaN()) continue
                    val title = feat.optJSONObject("properties")?.optString("title", "").orEmpty().trim()
                        .ifBlank { norm }
                    val cleanTitle = normalizeAddressText(title)
                    if (seenTitles.add(cleanTitle)) {
                        out.add(
                            PlaceItem(
                                id = "addr_gsi_${cleanTitle.hashCode()}_$i",
                                name = cleanTitle,
                                kana = "",
                                lat = lat,
                                lon = lon,
                                category = PlaceCategory.LANDMARK,
                                detail = "📍 住所（国土地理院ジオコーディング）"
                            )
                        )
                    }
                }
            }
        }

        // 2. GSIで未ヒット時は Android 標準 Geocoder をフォールバック試行
        if (out.isEmpty() && Geocoder.isPresent()) {
            runCatching {
                @Suppress("DEPRECATION")
                val addrs = Geocoder(context, Locale.JAPAN).getFromLocationName(norm, maxResults)
                addrs?.forEachIndexed { idx, a ->
                    val line = a.getAddressLine(0)?.removePrefix("日本、")?.trim().orEmpty().ifBlank { norm }
                    if (seenTitles.add(line)) {
                        out.add(
                            PlaceItem(
                                id = "addr_android_${line.hashCode()}_$idx",
                                name = line,
                                kana = "",
                                lat = a.latitude,
                                lon = a.longitude,
                                category = PlaceCategory.LANDMARK,
                                detail = "📍 住所（オンライン特定）"
                            )
                        )
                    }
                }
            }
        }

        return out
    }
}
