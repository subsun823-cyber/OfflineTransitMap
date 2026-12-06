package com.example.offlinetransitmap

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class AiQueryAnalysis(
    val rawQuery: String,
    val areaHint: String?,
    val targetHint: String?,
    val canonicalBrand: String?,
    val targetPatterns: List<String>,
    val kindFilter: String?,
    val areaPatterns: List<String>,
    val isCompositeAreaTarget: Boolean,
    val aiInsightLabel: String?,
    val isCloudGeminiUsed: Boolean = false
)

data class AiSearchResult(
    val items: List<PlaceItem>,
    val analysis: AiQueryAnalysis?
)

/**
 * 端末処理型簡易AI（オフライン自然言語解析・空間推論・あいまい一致）＋ Gemini API（任意連携）のハイブリッド検索エンジン。
 *
 * 例: 「下恩方のセブンイレブン」「下恩方 セブン」「高尾駅近くのファミマ」などを
 * エリア（下恩方）× ターゲット（セブン-イレブン）に分解し、周辺の工業団地・ランドマーク・地名から
 * 「セブン-イレブン 八王子繊維工業団地店」「セブン-イレブン 八王子下恩方町店」などを特定して返す。
 */
object SmartAiPlaceSearchEngine {

    private data class BrandSpec(
        val canonical: String,
        val aliases: List<String>,
        val sqlPatterns: List<String>,
        val defaultKind: String? = null
    )

    private val BRAND_DICTIONARY: List<BrandSpec> = listOf(
        BrandSpec(
            canonical = "セブン-イレブン",
            aliases = listOf(
                "セブン-イレブン", "セブンイレブン", "セブン‐イレブン", "セブン",
                "せぶんいれぶん", "せぶん-いれぶん", "せぶん", "7-eleven", "7eleven", "7-11", "711"
            ),
            sqlPatterns = listOf("セブン-イレブン", "セブンイレブン", "セブン‐イレブン"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "ファミリーマート",
            aliases = listOf(
                "ファミリーマート", "ファミマ", "ふぁみりーまーと", "ふぁみま", "familymart", "family mart"
            ),
            sqlPatterns = listOf("ファミリーマート", "FamilyMart"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "ローソン",
            aliases = listOf(
                "ローソン", "ろーそん", "ナチュラルローソン", "ローソンストア100", "ローソン100", "lawson"
            ),
            sqlPatterns = listOf("ローソン", "Lawson"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "ミニストップ",
            aliases = listOf("ミニストップ", "みにすとっぷ", "ministop"),
            sqlPatterns = listOf("ミニストップ"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "デイリーヤマザキ",
            aliases = listOf("デイリーヤマザキ", "ヤマザキショップ", "でいりーやまざき", "デイリー"),
            sqlPatterns = listOf("デイリーヤマザキ", "ヤマザキ"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "NewDays",
            aliases = listOf("newdays", "ニューデイズ", "にゅーでいず"),
            sqlPatterns = listOf("NewDays", "ニューデイズ"),
            defaultKind = "convenience"
        ),
        BrandSpec(
            canonical = "マクドナルド",
            aliases = listOf("マクドナルド", "マック", "マクド", "まくどなるど", "まっく", "まくど", "mcdonalds"),
            sqlPatterns = listOf("マクドナルド"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "スターバックス",
            aliases = listOf("スターバックス", "スタバ", "すたーばっくす", "すたば", "starbucks"),
            sqlPatterns = listOf("スターバックス"),
            defaultKind = "cafe"
        ),
        BrandSpec(
            canonical = "ドトールコーヒーショップ",
            aliases = listOf("ドトールコーヒーショップ", "ドトール", "どとーる", "doutor"),
            sqlPatterns = listOf("ドトール"),
            defaultKind = "cafe"
        ),
        BrandSpec(
            canonical = "コメダ珈琲店",
            aliases = listOf("コメダ珈琲店", "コメダ珈琲", "コメダ", "こめだ"),
            sqlPatterns = listOf("コメダ"),
            defaultKind = "cafe"
        ),
        BrandSpec(
            canonical = "タリーズコーヒー",
            aliases = listOf("タリーズコーヒー", "タリーズ", "たりーず", "tullys"),
            sqlPatterns = listOf("タリーズ"),
            defaultKind = "cafe"
        ),
        BrandSpec(
            canonical = "すき家",
            aliases = listOf("すき家", "すきや", "sukiya"),
            sqlPatterns = listOf("すき家"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "吉野家",
            aliases = listOf("吉野家", "よしのや", "yoshinoya"),
            sqlPatterns = listOf("吉野家"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "松屋",
            aliases = listOf("松屋", "まつや", "matsuya"),
            sqlPatterns = listOf("松屋"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "サイゼリヤ",
            aliases = listOf("サイゼリヤ", "サイゼリア", "サイゼ", "さいぜりや", "さいぜ"),
            sqlPatterns = listOf("サイゼリヤ"),
            defaultKind = "restaurant"
        ),
        BrandSpec(
            canonical = "ガスト",
            aliases = listOf("ガスト", "がすと", "gusto"),
            sqlPatterns = listOf("ガスト"),
            defaultKind = "restaurant"
        ),
        BrandSpec(
            canonical = "モスバーガー",
            aliases = listOf("モスバーガー", "モス", "もすばーがー", "もす"),
            sqlPatterns = listOf("モスバーガー"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "ケンタッキーフライドチキン",
            aliases = listOf("ケンタッキーフライドチキン", "ケンタッキー", "ケンタ", "けんたっきー", "kfc"),
            sqlPatterns = listOf("ケンタッキー"),
            defaultKind = "fast_food"
        ),
        BrandSpec(
            canonical = "ミスタードーナツ",
            aliases = listOf("ミスタードーナツ", "ミスド", "みすたーどーなつ", "みすど"),
            sqlPatterns = listOf("ミスタードーナツ"),
            defaultKind = "cafe"
        ),
        BrandSpec(
            canonical = "ウエルシア",
            aliases = listOf("ウエルシア", "ウェルシア", "うえるしあ", "welcia"),
            sqlPatterns = listOf("ウエルシア", "ウェルシア"),
            defaultKind = "pharmacy"
        ),
        BrandSpec(
            canonical = "マツモトキヨシ",
            aliases = listOf("マツモトキヨシ", "マツキヨ", "まつもときよし", "まつきよ"),
            sqlPatterns = listOf("マツモトキヨシ"),
            defaultKind = "pharmacy"
        ),
        BrandSpec(
            canonical = "スギ薬局",
            aliases = listOf("スギ薬局", "スギドラッグ", "すぎやっきょく"),
            sqlPatterns = listOf("スギ薬局", "スギドラッグ"),
            defaultKind = "pharmacy"
        ),
        BrandSpec(
            canonical = "ダイソー",
            aliases = listOf("ダイソー", "だいそー", "daiso", "100均", "百均"),
            sqlPatterns = listOf("ダイソー", "DAISO")
        ),
        BrandSpec(
            canonical = "イオン",
            aliases = listOf("イオン", "いおん", "aeon"),
            sqlPatterns = listOf("イオン")
        ),
        BrandSpec(
            canonical = "まいばすけっと",
            aliases = listOf("まいばすけっと", "まいばす", "マイバスケット"),
            sqlPatterns = listOf("まいばすけっと"),
            defaultKind = "supermarket"
        ),
        BrandSpec(
            canonical = "イトーヨーカドー",
            aliases = listOf("イトーヨーカドー", "ヨーカドー", "いとーよーかどー"),
            sqlPatterns = listOf("イトーヨーカドー"),
            defaultKind = "supermarket"
        )
    )

    private val GENERIC_CATEGORY_KEYWORDS: Map<String, Pair<String, String>> = mapOf(
        "コンビニ" to ("convenience" to "コンビニ"),
        "こんびに" to ("convenience" to "コンビニ"),
        "コンビニエンスストア" to ("convenience" to "コンビニ"),
        "スーパー" to ("supermarket" to "スーパー"),
        "すーぱー" to ("supermarket" to "スーパー"),
        "スーパーマーケット" to ("supermarket" to "スーパー"),
        "薬局" to ("pharmacy" to "薬局・ドラッグストア"),
        "ドラッグストア" to ("pharmacy" to "薬局・ドラッグストア"),
        "どらっぐすとあ" to ("pharmacy" to "薬局・ドラッグストア"),
        "病院" to ("hospital" to "病院・クリニック"),
        "クリニック" to ("hospital" to "病院・クリニック"),
        "医院" to ("hospital" to "病院・クリニック"),
        "カフェ" to ("cafe" to "カフェ・喫茶店"),
        "喫茶店" to ("cafe" to "カフェ・喫茶店"),
        "郵便局" to ("post_office" to "郵便局"),
        "交番" to ("police" to "警察・交番"),
        "警察" to ("police" to "警察・交番"),
        "駐在所" to ("police" to "警察・駐在所"),
        "学校" to ("school" to "学校"),
        "小学校" to ("school" to "小学校"),
        "中学校" to ("school" to "中学校"),
        "高校" to ("school" to "高校"),
        "大学" to ("school" to "大学"),
        "踏切" to ("level_crossing" to "踏切"),
        "ふみきり" to ("level_crossing" to "踏切"),
        "公園" to ("park" to "公園"),
        "神社" to ("place_of_worship" to "神社・寺"),
        "お寺" to ("place_of_worship" to "神社・寺"),
        "寺" to ("place_of_worship" to "神社・寺"),
        "ラーメン" to ("restaurant" to "ラーメン・飲食店"),
        "レストラン" to ("restaurant" to "レストラン・飲食店"),
        "ファミレス" to ("restaurant" to "ファミレス・飲食店"),
        "飲食店" to ("restaurant" to "飲食店")
    )

    private val AREA_CONNECTORS = listOf(
        "の近くにある", "の近くの", "の周辺の", "の付近の", "の辺りの", "のあたりの",
        "近くにある", "周辺にある", "付近にある", "にある", "近くの", "周辺の", "付近の", "辺りの", "あたりの", "方面の", "前の",
        "の"
    )

    private val BARE_BRAND_NAMES = BRAND_DICTIONARY.flatMap { it.sqlPatterns + it.canonical }.toSet()

    /**
     * 検索文字列の正規化（全角英数・カタカナ→ひらがな・ハイフン除去）
     */
    fun normalizeForMatch(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.trim().lowercase(Locale.ROOT)) {
            when (ch) {
                ' ', '　', '-', '‐', '‑', '–', '—', 'ー', '−', '・', '･', '(', ')', '（', '）' -> {
                    // ハイフン・長音・空白・括弧は比較時に吸収
                }
                in 'ァ'..'ン' -> sb.append((ch.code - 0x60).toChar())
                in 'Ａ'..'Ｚ' -> sb.append((ch.code - 0xFEE0 + 0x20).toChar())
                in 'ａ'..'ｚ' -> sb.append((ch.code - 0xFEE0).toChar())
                in '０'..'９' -> sb.append((ch.code - 0xFEE0).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    /**
     * 端末処理型簡易AI: クエリ文字列を解析し、「エリア・地名」と「ターゲット店舗・業種」に分解する
     */
    fun analyzeQueryOnDevice(rawQuery: String): AiQueryAnalysis {
        val q = rawQuery.trim()
        if (q.isEmpty()) {
            return AiQueryAnalysis(
                rawQuery = q,
                areaHint = null,
                targetHint = null,
                canonicalBrand = null,
                targetPatterns = emptyList(),
                kindFilter = null,
                areaPatterns = emptyList(),
                isCompositeAreaTarget = false,
                aiInsightLabel = null
            )
        }

        // 1. 空白区切り（「下恩方 セブンイレブン」「セブンイレブン 下恩方」など）または助詞・接続表現（「下恩方のセブンイレブン」「高尾駅近くのファミマ」など）
        var extractedArea: String? = null
        var extractedTarget: String? = null

        val spaceTokens = q.split(Regex("[\\s　]+")).filter { it.isNotBlank() }
        if (spaceTokens.size >= 2) {
            val firstBrand = matchBrandOrCategory(spaceTokens.first())
            val lastBrand = matchBrandOrCategory(spaceTokens.last())
            if (lastBrand != null && firstBrand == null) {
                extractedArea = spaceTokens.dropLast(1).joinToString("")
                extractedTarget = spaceTokens.last()
            } else if (firstBrand != null && lastBrand == null) {
                extractedTarget = spaceTokens.first()
                extractedArea = spaceTokens.drop(1).joinToString("")
            } else {
                extractedArea = spaceTokens.first()
                extractedTarget = spaceTokens.drop(1).joinToString(" ")
            }
        }

        if (extractedArea == null || extractedTarget == null) {
            for (conn in AREA_CONNECTORS) {
                val idx = q.indexOf(conn)
                if (idx > 0 && idx + conn.length < q.length) {
                    val left = q.substring(0, idx).trim()
                    val right = q.substring(idx + conn.length).trim()
                    if (left.isNotEmpty() && right.isNotEmpty()) {
                        // 単一文字「の」は「江の島」「虎の門病院」「井の頭公園」等の固有名詞を壊さないよう、
                        // 左辺2文字以上かつ右辺が既知ブランド/業種カテゴリのときのみ複合分解する
                        if (conn == "の") {
                            val rightLower = right.lowercase(Locale.ROOT)
                            val isKnownTarget = matchBrandSpec(right) != null ||
                                GENERIC_CATEGORY_KEYWORDS.containsKey(rightLower) ||
                                PoiDatabase.resolveKindFilter(right) != null
                            if (left.length < 2 || !isKnownTarget) continue
                        }
                        extractedArea = left
                        extractedTarget = right
                        break
                    }
                }
            }
        }

        // 2. 助詞なしで直結しているケース（「下恩方セブンイレブン」「セブンイレブン下恩方」「高尾ファミマ」など）
        if (extractedArea == null && extractedTarget == null) {
            val allAliases = ArrayList<Pair<String, BrandSpec>>()
            for (spec in BRAND_DICTIONARY) {
                for (alias in spec.aliases) {
                    if (alias.length >= 3) {
                        allAliases.add(alias to spec)
                    }
                }
            }
            allAliases.sortByDescending { it.first.length }

            val qLower = q.lowercase(Locale.ROOT)
            for ((alias, _) in allAliases) {
                val aLower = alias.lowercase(Locale.ROOT)
                if (qLower.endsWith(aLower) && q.length > alias.length) {
                    val areaCandidate = q.substring(0, q.length - alias.length).trim('の', ' ', '　', '・')
                    if (areaCandidate.length >= 2) {
                        extractedArea = areaCandidate
                        extractedTarget = alias
                        break
                    }
                } else if (qLower.startsWith(aLower) && q.length > alias.length) {
                    val tailCandidate = q.substring(alias.length).trim('の', ' ', '　', '・')
                    if (tailCandidate.length >= 2 && !tailCandidate.endsWith("店")) {
                        extractedArea = tailCandidate
                        extractedTarget = alias
                        break
                    }
                }
            }

            // 一般カテゴリ接尾辞（「下恩方コンビニ」「八王子駅カフェ」など）
            // 固有名詞になりやすい語尾（「病院」「公園」「美術館」「大学」等）は、左辺が明確な地名接尾辞を持つ場合のみ分割する
            if (extractedArea == null) {
                val properNounSuffixes = setOf("病院", "クリニック", "医院", "公園", "美術館", "博物館", "大学", "高校", "学校", "神社", "寺", "寺院", "図書館", "ホテル", "旅館")
                val explicitAreaEndings = listOf("駅", "市", "区", "町", "村", "周辺", "付近", "近く", "あたり", "辺り")
                for ((catKey, _) in GENERIC_CATEGORY_KEYWORDS.entries.sortedByDescending { it.key.length }) {
                    if (q.endsWith(catKey) && q.length > catKey.length) {
                        val areaCandidate = q.substring(0, q.length - catKey.length).trim('の', ' ', '　')
                        if (areaCandidate.length < 2) continue
                        if (catKey in properNounSuffixes && explicitAreaEndings.none { areaCandidate.endsWith(it) }) {
                            continue
                        }
                        extractedArea = areaCandidate
                        extractedTarget = catKey
                        break
                    }
                }
            }
        }

        val cleanArea = extractedArea
            ?.removeSuffix("周辺")
            ?.removeSuffix("付近")
            ?.removeSuffix("近く")
            ?.removeSuffix("あたり")
            ?.removeSuffix("辺り")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        val targetRaw = (extractedTarget ?: q).trim()
        val matchedBrand = matchBrandSpec(targetRaw)
        val matchedGeneric = GENERIC_CATEGORY_KEYWORDS[targetRaw.lowercase(Locale.ROOT)]
            ?: GENERIC_CATEGORY_KEYWORDS.entries.firstOrNull { targetRaw.endsWith(it.key) }?.value

        val canonicalBrand = matchedBrand?.canonical
        val kindFilter = matchedBrand?.defaultKind ?: matchedGeneric?.first ?: PoiDatabase.resolveKindFilter(targetRaw)

        val targetPatterns = LinkedHashSet<String>().apply {
            if (matchedBrand != null) {
                addAll(matchedBrand.sqlPatterns)
                add(matchedBrand.canonical)
            } else if (matchedGeneric == null) {
                val normAlias = PoiDatabase.normalizeBrandAlias(targetRaw)
                add(normAlias)
                add(targetRaw)
                if (normAlias.contains("-")) add(normAlias.replace("-", ""))
            }
        }.filter { it.isNotBlank() }

        val areaPatterns = LinkedHashSet<String>().apply {
            if (cleanArea != null) {
                add(cleanArea)
                if (cleanArea.endsWith("駅") && cleanArea.length >= 2) {
                    add(cleanArea.removeSuffix("駅"))
                }
                if (cleanArea.endsWith("町") && cleanArea.length >= 3) {
                    add(cleanArea.removeSuffix("町"))
                } else if (!cleanArea.endsWith("町") && !cleanArea.endsWith("駅")) {
                    add("${cleanArea}町")
                }
            }
        }.toList()

        val isComposite = cleanArea != null && (matchedBrand != null || matchedGeneric != null || targetRaw.isNotEmpty())
        val displayTarget = canonicalBrand ?: matchedGeneric?.second ?: targetRaw
        val insight = when {
            isComposite -> "「$cleanArea」周辺の「$displayTarget」を検索"
            matchedBrand != null && rawQuery.trim() != matchedBrand.canonical ->
                "「${matchedBrand.canonical}」として検索"
            else -> null
        }

        return AiQueryAnalysis(
            rawQuery = rawQuery,
            areaHint = cleanArea,
            targetHint = targetRaw,
            canonicalBrand = canonicalBrand,
            targetPatterns = targetPatterns,
            kindFilter = kindFilter,
            areaPatterns = areaPatterns,
            isCompositeAreaTarget = isComposite,
            aiInsightLabel = insight
        )
    }

    private fun matchBrandSpec(text: String): BrandSpec? {
        val normText = normalizeForMatch(text)
        if (normText.isEmpty()) return null
        for (spec in BRAND_DICTIONARY) {
            for (alias in spec.aliases) {
                if (normalizeForMatch(alias) == normText) {
                    return spec
                }
            }
        }
        // 前方一致または部分一致（例: 「セブンイレブン店舗」など）
        val cleaned = text.removeSuffix("店舗").removeSuffix("のお店").removeSuffix("の店").trim()
        val normCleaned = normalizeForMatch(cleaned)
        for (spec in BRAND_DICTIONARY) {
            for (alias in spec.aliases) {
                if (normalizeForMatch(alias) == normCleaned) {
                    return spec
                }
            }
        }
        return null
    }

    private fun matchBrandOrCategory(token: String): String? {
        matchBrandSpec(token)?.let { return it.canonical }
        GENERIC_CATEGORY_KEYWORDS[token.lowercase(Locale.ROOT)]?.let { return it.second }
        return null
    }

    /**
     * 端末処理型AIによる空間検索・支店名自動補完・あいまいスコアリングを実行する
     */
    fun searchWithOnDeviceAi(
        query: String,
        allPlaces: List<PlaceItem>,
        poiDatabase: PoiDatabase?,
        userLocation: Pair<Double, Double>?,
        categoryFilter: PlaceCategory?,
        maxResults: Int = 50
    ): AiSearchResult {
        val analysis = analyzeQueryOnDevice(query)
        val results = ArrayList<ScoredPlace>()
        val seenIds = HashSet<String>()

        // --- A. エリア × 店舗/業種の複合クエリ（例: 「下恩方のセブンイレブン」「横浜のスタバ」「大宮駅のファミマ」） ---
        if (analysis.isCompositeAreaTarget && analysis.areaHint != null) {
            val areaHint = analysis.areaHint
            val cleanAreaBase = areaHint.removeSuffix("駅").removeSuffix("市").removeSuffix("区").removeSuffix("町")
            val normArea = normalizeForMatch(cleanAreaBase.ifEmpty { areaHint })

            data class AnchorCandidate(
                val lat: Double,
                val lon: Double,
                val name: String,
                val priority: Int,
                val userDist: Double
            )

            // 1) エリアアンカー座標の特定（鉄道駅・自治体地名ノード・工業団地・ランドマークをバス停の部分一致より最優先）
            val anchorCandidates = ArrayList<AnchorCandidate>()

            for (p in allPlaces) {
                val pNorm = normalizeForMatch(p.name.removeSuffix("駅"))
                val kNorm = if (p.kana.isNotEmpty()) normalizeForMatch(p.kana.removeSuffix("えき")) else ""
                val isExact = pNorm == normArea || (kNorm.isNotEmpty() && kNorm == normArea)
                val isPrefix = !isExact && (pNorm.startsWith(normArea) || (kNorm.isNotEmpty() && kNorm.startsWith(normArea)))
                val isContains = !isExact && !isPrefix && normArea.length >= 2 && pNorm.contains(normArea)
                if (!isExact && !isPrefix && !isContains) continue

                val prio = when {
                    isExact && p.category == PlaceCategory.STATION -> 1000
                    isExact && p.id.startsWith("spot_") -> 960
                    isPrefix && p.category == PlaceCategory.STATION -> 820
                    isExact && p.category == PlaceCategory.BUS_STOP -> 650
                    isPrefix && p.id.startsWith("spot_") -> 700
                    isPrefix && p.category == PlaceCategory.BUS_STOP -> 420
                    p.category == PlaceCategory.STATION -> 550
                    else -> 220
                }
                val uDist = userLocation?.let { calcDistanceMeters(it.first, it.second, p.lat, p.lon).toDouble() } ?: Double.MAX_VALUE
                anchorCandidates.add(AnchorCandidate(p.lat, p.lon, p.name, prio, uDist))
            }

            // pois.db から地名(area_place_*)・工業団地・施設アンカーを収集
            if (poiDatabase != null) {
                val dbAnchors = poiDatabase.findAreaAnchors(areaHint, limit = 30)
                for (a in dbAnchors) {
                    val aNorm = normalizeForMatch(a.name.removeSuffix("市").removeSuffix("区").removeSuffix("町"))
                    val isExact = aNorm == normArea || normalizeForMatch(a.name) == normalizeForMatch(areaHint)
                    val isAreaNode = a.id.startsWith("area_place_")
                    val isIndustrial = a.name.contains("工業団地")
                    val prio = when {
                        isIndustrial && aNorm.contains(normArea) -> 980
                        isAreaNode && isExact -> 940
                        isExact -> 860
                        isAreaNode && aNorm.startsWith(normArea) -> 780
                        aNorm.startsWith(normArea) -> 600
                        else -> 380
                    }
                    val uDist = userLocation?.let { calcDistanceMeters(it.first, it.second, a.lat, a.lon).toDouble() } ?: Double.MAX_VALUE
                    anchorCandidates.add(AnchorCandidate(a.lat, a.lon, a.name, prio, uDist))
                }
            }

            anchorCandidates.sortWith(compareByDescending<AnchorCandidate> { it.priority }.thenBy { it.userDist })

            // 2) 直接キーワード掛け合わせ検索（name または detail にエリア名＆ターゲット名が含まれるPOI）
            if (poiDatabase != null) {
                val directMatches = poiDatabase.searchPoisByAreaAndTarget(
                    targetPatterns = analysis.targetPatterns,
                    kindFilter = analysis.kindFilter,
                    areaPatterns = analysis.areaPatterns,
                    categoryFilter = categoryFilter,
                    limit = 60
                )
                for (item in directMatches) {
                    val enriched = ensureSpecificBranchName(item, areaHint, poiDatabase, allPlaces)
                    if (seenIds.add(enriched.id)) {
                        val nameHasArea = enriched.name.contains(cleanAreaBase.ifEmpty { areaHint })
                        val detailHasArea = enriched.detail.contains(cleanAreaBase.ifEmpty { areaHint })
                        val bonus = when {
                            nameHasArea && detailHasArea -> 2650
                            detailHasArea -> 2400
                            nameHasArea -> 2250
                            else -> 2050
                        }
                        results.add(ScoredPlace(enriched, bonus, distanceMeters(userLocation, enriched)))
                    }
                }
            }

            // 3) エリアアンカー周辺の空間検索（半径 2,400m 以内の対象ブランド・業種店舗を抽出し、支店名を補完）
            if (poiDatabase != null && anchorCandidates.isNotEmpty()) {
                // アンカーの重複を間引く（350m以上離れた高優先度代表点最大10箇所）
                val distinctAnchors = ArrayList<AnchorCandidate>()
                for (cand in anchorCandidates) {
                    if (distinctAnchors.none { calcDistanceMeters(it.lat, it.lon, cand.lat, cand.lon) < 350 }) {
                        distinctAnchors.add(cand)
                        if (distinctAnchors.size >= 10) break
                    }
                }

                for (anchor in distinctAnchors) {
                    val spatialMatches = poiDatabase.searchPoisNearWithTarget(
                        centerLat = anchor.lat,
                        centerLon = anchor.lon,
                        radiusMeters = 2400.0,
                        targetPatterns = analysis.targetPatterns,
                        kindFilter = analysis.kindFilter,
                        categoryFilter = categoryFilter,
                        limit = 45
                    )
                    for (item in spatialMatches) {
                        val anchorDist = calcDistanceMeters(anchor.lat, anchor.lon, item.lat, item.lon).toDouble()
                        val enriched = ensureSpecificBranchName(item, areaHint, poiDatabase, allPlaces)
                        if (seenIds.add(enriched.id)) {
                            // アンカー優先度（主要駅・自治体中心）＋距離＋工業団地・地域名一致でスコアリング
                            val distScore = (2400.0 - anchorDist.coerceAtMost(2400.0)).toInt()
                            val anchorTierBonus = (anchor.priority / 2)
                            val industrialBonus = if (enriched.name.contains("工業団地")) 350 else 0
                            val areaInDetailBonus = if (enriched.detail.contains(cleanAreaBase.ifEmpty { areaHint }) || enriched.name.contains(cleanAreaBase.ifEmpty { areaHint })) 350 else 0
                            results.add(
                                ScoredPlace(
                                    item = enriched,
                                    score = 1300 + anchorTierBonus + distScore + industrialBonus + areaInDetailBonus,
                                    distanceM = distanceMeters(userLocation, enriched)
                                )
                            )
                        }
                    }
                }
            }

            // 4) メモリ上の allPlaces からもエリア×ターゲット一致を検索
            val topAnchors = anchorCandidates.take(12)
            for (p in allPlaces) {
                if (categoryFilter != null && p.category != categoryFilter) continue
                if (!matchesTarget(p, analysis)) continue
                val minAnchorDist = if (topAnchors.isNotEmpty()) {
                    topAnchors.minOf { calcDistanceMeters(it.lat, it.lon, p.lat, p.lon).toDouble() }
                } else Double.MAX_VALUE
                val textMatchesArea = analysis.areaPatterns.any { pat -> p.name.contains(pat) || p.detail.contains(pat) }
                if (textMatchesArea || minAnchorDist <= 2200.0) {
                    val enriched = ensureSpecificBranchName(p, areaHint, poiDatabase, allPlaces)
                    if (seenIds.add(enriched.id)) {
                        val score = if (textMatchesArea) 2000 else (1400 + (2200.0 - minAnchorDist).toInt().coerceAtLeast(0))
                        results.add(ScoredPlace(enriched, score, distanceMeters(userLocation, enriched)))
                    }
                }
            }
        }

        // --- B. 単一ブランド・地域名・あいまい文字列検索（表記ゆれ・誤字・部分一致） ---
        val normQuery = normalizeForMatch(analysis.canonicalBrand ?: query)
        if (poiDatabase != null) {
            val dbItems = poiDatabase.searchPois(
                query = analysis.canonicalBrand ?: query,
                categoryFilter = categoryFilter,
                limit = maxResults,
                currentLat = userLocation?.first,
                currentLon = userLocation?.second
            )
            for (item in dbItems) {
                val enriched = ensureSpecificBranchName(item, analysis.areaHint, poiDatabase, allPlaces)
                if (seenIds.add(enriched.id)) {
                    val simScore = computeFuzzyScore(normQuery, enriched)
                    results.add(ScoredPlace(enriched, simScore, distanceMeters(userLocation, enriched)))
                }
            }
        }

        // allPlaces に対するあいまい検索（直接一致が少ない場合のみ実行し、3万件のフルスキャン負荷を大幅軽減）
        if (normQuery.isNotEmpty() && results.size < 15) {
            for (p in allPlaces) {
                if (categoryFilter != null && p.category != categoryFilter) continue
                if (seenIds.contains(p.id)) continue
                val rawName = p.name
                if (rawName.isEmpty()) continue
                val sim = computeFuzzyScore(normQuery, p, allowHeavyFuzzy = results.size < 8)
                if (sim >= 520) {
                    seenIds.add(p.id)
                    results.add(ScoredPlace(p, sim, distanceMeters(userLocation, p)))
                    if (results.size >= maxResults * 2) break
                }
            }
        }

        val sorted = results
            .sortedWith(
                compareByDescending<ScoredPlace> { it.score }
                    .thenBy { it.distanceM ?: Double.MAX_VALUE }
                    .thenBy { it.item.name.length }
            )
            .take(maxResults)
            .map { it.item }

        val updatedInsight = when {
            analysis.isCompositeAreaTarget && sorted.isNotEmpty() -> {
                val topName = sorted.first().name
                "「${analysis.areaHint}」の「${analysis.canonicalBrand ?: analysis.targetHint}」: $topName ほか${sorted.size}件"
            }
            analysis.aiInsightLabel != null -> analysis.aiInsightLabel
            sorted.isNotEmpty() && query.trim().isNotEmpty() -> {
                "「${query.trim()}」の候補 ${sorted.size}件"
            }
            else -> null
        }

        return AiSearchResult(
            items = sorted,
            analysis = analysis.copy(aiInsightLabel = updatedInsight)
        )
    }

    /**
     * 店舗名がブランド名のみ（例: 「セブン-イレブン」）の場合、周辺の工業団地・駅・バス停・町名から
     * 具体的な支店名（例: 「セブン-イレブン 八王子繊維工業団地店」）を動的合成する
     */
    fun ensureSpecificBranchName(
        item: PlaceItem,
        areaHint: String?,
        poiDatabase: PoiDatabase?,
        allPlaces: List<PlaceItem>
    ): PlaceItem {
        val trimmedName = item.name.trim()
        val canonical = when (trimmedName) {
            "セブンイレブン", "セブン‐イレブン" -> "セブン-イレブン"
            else -> trimmedName
        }
        val isBareBrand = canonical in BARE_BRAND_NAMES
        if (!isBareBrand) {
            return if (canonical != item.name) item.copy(name = canonical) else item
        }

        val nearbyPois = poiDatabase?.findNearestLandmarksForBranchName(item.lat, item.lon, 600.0).orEmpty()

        // 1. 工業団地が近く（400m以内）にあれば最優先で支店名に採用（例: 八王子繊維工業団地 -> 八王子繊維工業団地店）
        val industrialPark = nearbyPois.firstOrNull {
            it.id != item.id && it.name.contains("工業団地") &&
                calcDistanceMeters(item.lat, item.lon, it.lat, it.lon) <= 400
        }
        if (industrialPark != null) {
            val branchName = "${canonical} ${industrialPark.name}店"
            val detailSuffix = if (!item.detail.contains(industrialPark.name)) {
                val areaLabel = areaHint?.let { if (it.endsWith("町")) it else "${it}町" } ?: ""
                val ctx = listOfNotNull(areaLabel.takeIf { it.isNotEmpty() }, "${industrialPark.name}付近").joinToString("・")
                "${item.detail} ($ctx)"
            } else item.detail
            return item.copy(name = branchName, detail = detailSuffix)
        }

        // 2. 鉄道駅が300m以内にあれば「〇〇駅前店」
        val nearStation = allPlaces.firstOrNull {
            it.category == PlaceCategory.STATION && calcDistanceMeters(item.lat, item.lon, it.lat, it.lon) <= 300
        }
        if (nearStation != null) {
            val stBase = nearStation.name.removeSuffix("駅")
            return item.copy(name = "$canonical ${stBase}駅前店")
        }

        // 3. 地名ノード (area_place_*) または areaHint から町名店を合成（例: 八王子下恩方町店）
        val nearTown = nearbyPois.firstOrNull { it.id.startsWith("area_place_") }?.name
            ?: areaHint?.let { if (it.endsWith("町")) it else "${it}町" }
        if (!nearTown.isNullOrBlank()) {
            val cityPrefix = if (item.lat in 35.60..35.72 && item.lon in 139.20..139.42 && !nearTown.startsWith("八王子")) {
                "八王子"
            } else ""
            return item.copy(name = "$canonical ${cityPrefix}${nearTown}店")
        }

        return item.copy(name = canonical)
    }

    private fun matchesTarget(item: PlaceItem, analysis: AiQueryAnalysis): Boolean {
        val normName = normalizeForMatch(item.name)
        val normDetail = normalizeForMatch(item.detail)
        for (pat in analysis.targetPatterns) {
            val np = normalizeForMatch(pat)
            if (np.isNotEmpty() && (normName.contains(np) || normDetail.contains(np))) {
                return true
            }
        }
        if (analysis.kindFilter == "convenience" && item.detail.contains("コンビニ")) return true
        if (analysis.kindFilter == "supermarket" && item.detail.contains("スーパー")) return true
        if (analysis.kindFilter == "pharmacy" && (item.detail.contains("薬局") || item.detail.contains("ドラッグ"))) return true
        if (analysis.kindFilter == "cafe" && (item.detail.contains("カフェ") || item.detail.contains("喫茶"))) return true
        return false
    }

    /**
     * 表記ゆれ・誤字（1〜2文字のタイポ）・部分一致を考慮したあいまい類似度スコア (0..1200)
     * オブジェクト割り当て（GC負荷）を最小化した軽量実装
     */
    fun computeFuzzyScore(normQuery: String, item: PlaceItem, allowHeavyFuzzy: Boolean = true): Int {
        if (normQuery.isEmpty()) return 0
        val normName = normalizeForMatch(item.name)
        if (normName == normQuery) return 1200
        if (normName.startsWith(normQuery)) return 1000
        if (normName.contains(normQuery)) return 850

        val normKana = if (item.kana.isNotEmpty()) normalizeForMatch(item.kana) else ""
        if (normKana.isNotEmpty()) {
            if (normKana == normQuery) return 1200
            if (normKana.startsWith(normQuery)) return 1000
            if (normKana.contains(normQuery)) return 850
        }

        if (item.detail.isNotEmpty() && normalizeForMatch(item.detail).contains(normQuery)) return 720

        // Bigram 類似度 + 編集距離によるあいまい一致（候補が少ない場合のみ・アロケーションゼロ）
        if (allowHeavyFuzzy && normQuery.length >= 3 && normName.length >= 3) {
            if (kotlin.math.abs(normName.length - normQuery.length) <= 6) {
                val bigramSim = bigramDiceCoefficientZeroAlloc(normQuery, normName)
                if (bigramSim >= 0.55) {
                    return (500 + (bigramSim * 300).toInt()).coerceAtMost(800)
                }
            }
            if (normQuery.length >= 4 && normName[0] == normQuery[0]) {
                val prefixLen = min(normName.length, normQuery.length + 1)
                val editDist = levenshteinPrefixDistance(normQuery, normName, prefixLen)
                if (editDist <= 1) {
                    return 640
                }
            }
        }
        return 0
    }

    /**
     * HashSet や substring を一切生成しないゼロアロケーション Bigram Dice 係数計算
     */
    private fun bigramDiceCoefficientZeroAlloc(a: String, b: String): Double {
        val lenA = a.length - 1
        val lenB = b.length - 1
        if (lenA <= 0 || lenB <= 0) return 0.0
        var matches = 0
        for (i in 0 until lenA) {
            val c0 = a[i]
            val c1 = a[i + 1]
            for (j in 0 until lenB) {
                if (b[j] == c0 && b[j + 1] == c1) {
                    matches++
                    break
                }
            }
        }
        return (2.0 * matches) / (lenA + lenB).toDouble()
    }

    private fun levenshteinPrefixDistance(s1: String, s2: String, s2Len: Int): Int {
        val m = s1.length
        val n = s2Len
        if (m == 0) return n
        if (n == 0) return m
        if (kotlin.math.abs(m - n) > 2) return 99
        var prev = IntArray(n + 1) { it }
        var curr = IntArray(n + 1)
        for (i in 1..m) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..n) {
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                val v = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                curr[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > 2) return 99 // 早期打ち切り
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[n]
    }

    private fun distanceMeters(origin: Pair<Double, Double>?, item: PlaceItem): Double? {
        if (origin == null) return null
        return calcDistanceMeters(origin.first, origin.second, item.lat, item.lon).toDouble()
    }

    private data class ScoredPlace(
        val item: PlaceItem,
        val score: Int,
        val distanceM: Double?
    )

    /**
     * Gemini API キーが設定されている場合、ローカル候補(RAG)とともにGeminiモデルで高度な意図解析・店舗名推論を行う。
     * オフライン時やAPI未設定・エラー時は即座に端末内AIの結果をそのまま使用する。
     */
    fun enhanceWithGeminiIfConfigured(
        query: String,
        onDeviceResult: AiSearchResult,
        apiKey: String,
        allPlaces: List<PlaceItem>,
        poiDatabase: PoiDatabase?,
        userLocation: Pair<Double, Double>?,
        categoryFilter: PlaceCategory?
    ): AiSearchResult {
        val trimmedKey = apiKey.trim()
        if (trimmedKey.isEmpty() || query.trim().length < 2) return onDeviceResult

        return try {
            val candidates = onDeviceResult.items.take(20)
            val candidateJson = JSONArray()
            candidates.forEachIndexed { idx, item ->
                candidateJson.put(
                    JSONObject().apply {
                        put("index", idx)
                        put("id", item.id)
                        put("name", item.name)
                        put("detail", item.detail)
                        put("lat", item.lat)
                        put("lon", item.lon)
                    }
                )
            }

            val prompt = """
                あなたは日本の地理・店舗・鉄道に詳しい地図検索AIアシスタントです。
                ユーザーの検索クエリ: 「$query」
                
                以下のローカルPOI候補リスト(JSON)を分析し、ユーザーの意図に最も合致する候補のindex順(最大10件)と、
                もし候補の店舗名が「セブン-イレブン」のように支店名を含まない場合や、正式な支店名が推論できる場合（例：「下恩方のセブンイレブン」→「セブン-イレブン 八王子繊維工業団地店」など）は、`renamed_names` に index と正式支店名のマップを入れてください。
                また、`insight` に1行の簡潔な検索補足（例: 「下恩方周辺のセブン-イレブン（八王子繊維工業団地店など）」）を入れてください。
                もしローカル候補に該当がない場合は、クエリから「area」(地名)と「target」(店舗・施設名)を分解して返してください。

                候補リスト:
                $candidateJson

                出力は以下のJSON形式のみとしてください:
                {
                  "ranked_indices": [0, 1, ...],
                  "renamed_names": {"0": "正式店舗名"},
                  "area": "地名または空文字",
                  "target": "対象店舗または空文字",
                  "insight": "検索補足..."
                }
            """.trimIndent()

            val responseText = callGeminiGenerateContent(trimmedKey, prompt) ?: return onDeviceResult
            val cleanJson = responseText
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val obj = JSONObject(cleanJson)

            val rankedIndices = obj.optJSONArray("ranked_indices")
            val renamedObj = obj.optJSONObject("renamed_names")
            val geminiInsight = obj.optString("insight", "").takeIf { it.isNotBlank() }

            // もしオンデバイス結果が空で、Geminiが area / target を抽出した場合は再検索
            var baseItems = onDeviceResult.items.toMutableList()
            if (baseItems.isEmpty()) {
                val gArea = obj.optString("area", "").trim()
                val gTarget = obj.optString("target", "").trim()
                if (gArea.isNotEmpty() || gTarget.isNotEmpty()) {
                    val syntheticQuery = listOf(gArea, gTarget).filter { it.isNotEmpty() }.joinToString("の")
                    val retry = searchWithOnDeviceAi(syntheticQuery, allPlaces, poiDatabase, userLocation, categoryFilter)
                    baseItems = retry.items.toMutableList()
                }
            }

            if (renamedObj != null) {
                for (key in renamedObj.keys()) {
                    val idx = key.toIntOrNull() ?: continue
                    val newName = renamedObj.optString(key, "").trim()
                    if (idx in baseItems.indices && newName.isNotEmpty()) {
                        baseItems[idx] = baseItems[idx].copy(name = newName)
                    }
                }
            }

            val reordered = ArrayList<PlaceItem>()
            val used = HashSet<Int>()
            if (rankedIndices != null) {
                for (i in 0 until rankedIndices.length()) {
                    val idx = rankedIndices.optInt(i, -1)
                    if (idx in baseItems.indices && used.add(idx)) {
                        reordered.add(baseItems[idx])
                    }
                }
            }
            for (i in baseItems.indices) {
                if (used.add(i)) {
                    reordered.add(baseItems[i])
                }
            }

            val prevAnalysis = onDeviceResult.analysis ?: analyzeQueryOnDevice(query)
            AiSearchResult(
                items = reordered,
                analysis = prevAnalysis.copy(
                    aiInsightLabel = geminiInsight ?: prevAnalysis.aiInsightLabel,
                    isCloudGeminiUsed = true
                )
            )
        } catch (e: Exception) {
            onDeviceResult
        }
    }

    private fun callGeminiGenerateContent(apiKey: String, prompt: String): String? {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return null
        val models = listOf(
            "gemini-4-hydrogen" to true,
            "gemini-4-hydrogen" to false,
            "gemini-3.8-flash" to false,
            "gemini-3.5-flash" to false,
            "gemini-3.5-flash-lite" to false
        )
        val failed404 = HashSet<String>()
        for ((model, useLowThinking) in models) {
            if (model in failed404) continue
            var conn: HttpURLConnection? = null
            try {
                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 7000
                    readTimeout = 14000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setRequestProperty("x-goog-api-key", cleanKey)
                }

                val genConfig = JSONObject().apply {
                    put("temperature", 0.1)
                    put("responseMimeType", "application/json")
                    if (useLowThinking && model == "gemini-4-hydrogen") {
                        put("thinkingConfig", JSONObject().put("thinkingLevel", "LOW"))
                    }
                }

                val payload = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", prompt))
                            )
                        )
                    )
                    put("generationConfig", genConfig)
                }

                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(payload.toString())
                    writer.flush()
                }

                val code = conn.responseCode
                if (code in 200..299) {
                    val body = BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { it.readText() }
                    val root = JSONObject(body)
                    val parts = root.optJSONArray("candidates")
                        ?.optJSONObject(0)
                        ?.optJSONObject("content")
                        ?.optJSONArray("parts")
                    if (parts != null) {
                        val answerSb = StringBuilder()
                        for (i in 0 until parts.length()) {
                            val p = parts.optJSONObject(i) ?: continue
                            if (p.optBoolean("thought", false)) continue
                            val t = p.optString("text", "")
                            if (t.isNotBlank()) answerSb.append(t)
                        }
                        val text = answerSb.toString().trim()
                        if (text.isNotBlank()) return text
                    }
                } else {
                    if (code == 404) failed404.add(model)
                    val err = runCatching {
                        conn.errorStream?.let { BufferedReader(InputStreamReader(it, Charsets.UTF_8)).readText() }
                    }.getOrNull().orEmpty().take(200)
                    android.util.Log.w("SmartAiSearch", "Gemini $model HTTP $code: $err")
                    if (code == 401 || code == 403) return null
                }
            } catch (e: Exception) {
                android.util.Log.w("SmartAiSearch", "Gemini $model failed: ${e.javaClass.simpleName}: ${e.message}")
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }
}
