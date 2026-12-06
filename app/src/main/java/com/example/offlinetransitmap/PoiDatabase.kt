package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import kotlin.math.cos

class PoiDatabase private constructor(val db: SQLiteDatabase) {

    companion object {
        private const val DB_NAME = "pois.db"
        private const val POIS_DB_VERSION = 6 // 関東7都県全域POI収録・AIあいまい検索・空間インデックス最適化版
        @Volatile
        private var instance: PoiDatabase? = null

        fun open(context: Context): PoiDatabase? {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                try {
                    val dbDir = context.getExternalFilesDir("pois") ?: context.filesDir
                    val file = File(dbDir, DB_NAME)
                    val prefs = context.getSharedPreferences("poi_prefs", Context.MODE_PRIVATE)
                    val installedVersion = prefs.getInt("pois_db_installed_version", -1)

                    val assetLength = try {
                        context.assets.openFd("bootstrap/$DB_NAME").use { it.length }
                    } catch (e: Exception) {
                        -1L
                    }

                    // ファイルが存在しない、バージョンが古い、またはサイズが一致しない場合のみストリームを開いてコピー
                    val needsCopy = !file.exists() ||
                            installedVersion != POIS_DB_VERSION ||
                            (assetLength > 0 && file.length() != assetLength)

                    if (needsCopy) {
                        val assetStream = try {
                            context.assets.open("bootstrap/$DB_NAME")
                        } catch (e: Exception) {
                            null
                        }
                        if (assetStream != null) {
                            file.parentFile?.mkdirs()
                            val tempFile = File(dbDir, "$DB_NAME.tmp")
                            assetStream.use { input ->
                                FileOutputStream(tempFile).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (file.exists()) file.delete()
                            if (tempFile.renameTo(file)) {
                                prefs.edit().putInt("pois_db_installed_version", POIS_DB_VERSION).apply()
                            }
                        }
                    }

                    if (!file.exists()) return null

                    val sqliteDb = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                    val poiDb = PoiDatabase(sqliteDb)
                    instance = poiDb
                    return poiDb
                } catch (e: Exception) {
                    return null
                }
            }
        }

        fun normalizeBrandAlias(raw: String): String {
            val cleaned = raw.trim()
                .replace("‐", "-")
                .replace("ー", "ー")
            val lower = cleaned.lowercase()
            return when {
                lower in listOf("セブン", "せぶん", "セブンイレブン", "せぶんいれぶん", "7-eleven", "7eleven", "711") -> "セブン-イレブン"
                cleaned.startsWith("セブンイレブン") -> "セブン-イレブン" + cleaned.removePrefix("セブンイレブン")
                lower in listOf("ファミマ", "ふぁみま", "familymart", "ふぁみりーまーと") -> "ファミリーマート"
                cleaned.startsWith("ファミマ") -> "ファミリーマート" + cleaned.removePrefix("ファミマ")
                lower in listOf("ローソン", "ろーそん", "lawson") -> "ローソン"
                lower in listOf("マック", "マクド", "まっく", "まくど", "まくどなるど", "mcdonalds") -> "マクドナルド"
                lower in listOf("スタバ", "すたば", "すたーばっくす", "starbucks") -> "スターバックス"
                lower in listOf("ミスド", "みすど", "みすたーどーなつ") -> "ミスタードーナツ"
                lower in listOf("ケンタ", "けんた", "kfc", "けんたっきー") -> "ケンタッキーフライドチキン"
                lower in listOf("マツキヨ", "まつきよ") -> "マツモトキヨシ"
                else -> cleaned
            }
        }

        fun resolveKindFilter(keyword: String): String? {
            val k = keyword.trim().lowercase()
            return when (k) {
                "コンビニ", "こんびに", "コンビニエンスストア" -> "convenience"
                "スーパー", "すーぱー", "スーパーマーケット" -> "supermarket"
                "薬局", "ドラッグストア", "どらっぐすとあ", "処方箋", "くすり", "薬" -> "pharmacy"
                "病院", "クリニック", "医院", "びょういん", "内科", "歯科", "歯医者", "小児科", "整形外科", "眼科" -> "hospital"
                "カフェ", "喫茶店", "喫茶", "かふぇ", "コーヒー", "こーひー" -> "cafe"
                "ファミレス", "ふぁみれす", "ファミリーレストラン" -> "family_restaurant"
                "レストラン", "飲食店", "食事", "ごはん", "ご飯", "ランチ", "ディナー", "定食", "食堂",
                "ラーメン", "らーめん", "中華", "中華料理", "居酒屋", "焼肉", "寿司", "回転寿司", "うどん", "そば", "蕎麦", "カレー", "イタリアン", "和食", "洋食" -> "restaurant"
                "ファストフード", "ファーストフード", "ハンバーガー", "牛丼", "どんぶり", "丼" -> "fast_food"
                "パン屋", "パン", "ベーカリー", "ぱんや" -> "bakery"
                "スイーツ", "ケーキ", "ケーキ屋", "お菓子", "和菓子", "洋菓子" -> "confectionery"
                "郵便局", "ゆうびんきょく", "ポスト" -> "post_office"
                "銀行", "ぎんこう", "atm", "信用金庫" -> "bank"
                "交番", "警察", "警察署", "駐在所", "こうばん" -> "police"
                "消防署", "消防" -> "fire_station"
                "市役所", "区役所", "役所", "役場", "公民館", "市民センター" -> "public_office"
                "学校", "小学校", "中学校", "高校", "大学", "がっこう" -> "school"
                "踏切", "ふみきり" -> "level_crossing"
                "公園", "こうえん", "広場", "緑地" -> "park"
                "神社", "お寺", "寺", "仏閣", "寺院" -> "place_of_worship"
                "ガソリンスタンド", "ガソリン", "スタンド", "給油" -> "fuel"
                "ホテル", "ほてる", "ビジネスホテル", "旅館", "宿" -> "hotel"
                "銭湯", "温泉", "スーパー銭湯", "風呂", "お風呂", "入浴" -> "public_bath"
                "本屋", "書店", "ほんや", "ブックストア" -> "books"
                "図書館", "としょかん" -> "library"
                "家電", "家電量販店", "電気屋", "でんきや" -> "electronics"
                "ホームセンター", "diy", "ほーむせんたー" -> "doityourself"
                "100均", "百均", "100円ショップ", "雑貨", "雑貨屋" -> "variety_store"
                "ジム", "フィットネス", "スポーツジム", "スポーツセンター", "体育館" -> "fitness"
                "美術館", "博物館", "資料館" -> "museum"
                "駐車場", "パーキング", "コインパーキング" -> "parking"
                "シェアサイクル", "レンタサイクル", "自転車レンタル", "サイクルポート" -> "bicycle_rental"
                "動物病院", "獣医" -> "veterinary"
                else -> null
            }
        }

        private val FAMILY_RESTAURANT_BRANDS = listOf(
            "ガスト", "サイゼリヤ", "ジョナサン", "デニーズ", "バーミヤン",
            "ロイヤルホスト", "ココス", "ジョイフル", "夢庵", "藍屋",
            "びっくりドンキー", "ビッグボーイ", "華屋与兵衛", "和食さと",
            "大戸屋", "やよい軒", "しゃぶ葉", "ステーキ", "グラッチェ", "とんでん"
        )

        internal fun buildKindWhereClause(kindFilter: String): String = when (kindFilter) {
            "hospital" -> "kind IN ('hospital', 'clinic', 'doctors')"
            "school" -> "kind IN ('school', 'university', 'college')"
            "public_office" -> "kind IN ('townhall', 'public_building', 'community_centre')"
            "fitness" -> "kind IN ('fitness_centre', 'sports_centre')"
            "park" -> "kind IN ('park', 'playground')"
            "family_restaurant" -> {
                val brandLikes = FAMILY_RESTAURANT_BRANDS.joinToString(" OR ") { "name LIKE '%$it%'" }
                "($brandLikes OR (kind = 'restaurant' AND (name LIKE '%レストラン%' OR name LIKE '%ダイニング%')))"
            }
            else -> "kind = '$kindFilter'"
        }
    }

    private fun mapCategory(kind: String, catStr: String, categoryFilter: PlaceCategory?): PlaceCategory? {
        val cat = if (kind == "level_crossing") {
            PlaceCategory.CROSSING
        } else {
            runCatching { PlaceCategory.valueOf(catStr) }.getOrDefault(PlaceCategory.FACILITY)
        }
        if (categoryFilter != null && cat != categoryFilter) return null
        return cat
    }

    /**
     * 現在地から同心円状（1.5km ➔ 4.5km ➔ 15km）に空間インデックス検索を段階拡大し、
     * 広域矩形の南端レコードばかり返るSQLiteのLIMIT偏りを完全に解消して「本当に近い順」に取得する。
     */
    private fun querySpatialExpandingRings(
        currentLat: Double,
        currentLon: Double,
        extraWhereSql: String,
        extraArgs: List<String>,
        categoryFilter: PlaceCategory?,
        targetCount: Int
    ): List<PlaceItem> {
        val rings = arrayOf(
            Triple(0.014, 0.018, 260), // 半径 約1.5km（徒歩・近所を最優先網羅）
            Triple(0.041, 0.052, 420), // 半径 約4.5km（隣駅・市内）
            Triple(0.135, 0.168, 520)  // 半径 約15km（郊外・広域）
        )
        val collected = LinkedHashMap<String, Pair<PlaceItem, Int>>(targetCount * 2)

        for ((dLat, dLon, sqlLimit) in rings) {
            val args = ArrayList<String>(4 + extraArgs.size + 1).apply {
                add((currentLat - dLat).toString())
                add((currentLat + dLat).toString())
                add((currentLon - dLon).toString())
                add((currentLon + dLon).toString())
                addAll(extraArgs)
                add(sqlLimit.toString())
            }
            try {
                db.rawQuery(
                    """
                    SELECT id, name, lat, lon, kind, category, detail
                    FROM pois
                    WHERE lat BETWEEN ? AND ?
                      AND lon BETWEEN ? AND ?
                      AND $extraWhereSql
                    LIMIT ?
                    """.trimIndent(),
                    args.toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (collected.containsKey(id)) continue
                        val name = c.getString(1)
                        val lat = c.getDouble(2)
                        val lon = c.getDouble(3)
                        val kind = c.getString(4)
                        val catStr = c.getString(5)
                        val detail = c.getString(6)
                        val cat = mapCategory(kind, catStr, categoryFilter)
                        if (cat != null) {
                            val d = calcDistanceMeters(currentLat, currentLon, lat, lon)
                            collected[id] = PlaceItem(id, name, "", lat, lon, cat, detail) to d
                        }
                    }
                }
            } catch (_: Exception) {
            }
            if (collected.size >= targetCount) break
        }

        return collected.values
            .sortedBy { it.second }
            .take(targetCount)
            .map { it.first }
    }

    /**
     * 施設検索（関東全域のコンビニ、店舗、病院、学校、観光地などの全施設を高速検索）
     */
    fun searchPois(
        query: String,
        categoryFilter: PlaceCategory? = null,
        limit: Int = 40,
        currentLat: Double? = null,
        currentLon: Double? = null
    ): List<PlaceItem> {
        val q = query.trim()
        if (q.isEmpty() && categoryFilter == null) return emptyList()

        val results = ArrayList<PlaceItem>()
        val seen = HashSet<String>()

        // ブランド・業態エイリアスの正規化
        val normalizedQuery = normalizeBrandAlias(q)

        // キーワードによる業種一括検索
        val kindFilter = resolveKindFilter(normalizedQuery)

        if (kindFilter != null) {
            val kindWhere = buildKindWhereClause(kindFilter)
            // 現在地がある場合は 1.5km ➔ 4.5km ➔ 15km の同心円リング検索で「本当に近所の店」から優先取得
            if (currentLat != null && currentLon != null) {
                val nearItems = querySpatialExpandingRings(
                    currentLat = currentLat,
                    currentLon = currentLon,
                    extraWhereSql = kindWhere,
                    extraArgs = emptyList(),
                    categoryFilter = categoryFilter,
                    targetCount = limit
                )
                for (item in nearItems) {
                    if (seen.add(item.id)) {
                        results.add(item)
                        if (results.size >= limit) return results
                    }
                }
            }

            try {
                db.rawQuery(
                    "SELECT id, name, lat, lon, kind, category, detail FROM pois WHERE $kindWhere LIMIT ?",
                    arrayOf((limit - results.size).coerceAtLeast(10).toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (seen.add(id)) {
                            val name = c.getString(1)
                            val lat = c.getDouble(2)
                            val lon = c.getDouble(3)
                            val kind = c.getString(4)
                            val catStr = c.getString(5)
                            val detail = c.getString(6)
                            val cat = mapCategory(kind, catStr, categoryFilter)
                            if (cat != null) {
                                results.add(PlaceItem(id, name, "", lat, lon, cat, detail))
                                if (results.size >= limit) break
                            }
                        }
                    }
                }
            } catch (e: Exception) {}
            return results
        }

        // カテゴリ単体指定でクエリが空の場合
        if (normalizedQuery.isEmpty() && categoryFilter != null) {
            if (currentLat != null && currentLon != null) {
                val nearItems = querySpatialExpandingRings(
                    currentLat = currentLat,
                    currentLon = currentLon,
                    extraWhereSql = "category = ?",
                    extraArgs = listOf(categoryFilter.name),
                    categoryFilter = categoryFilter,
                    targetCount = limit
                )
                for (item in nearItems) {
                    if (seen.add(item.id)) {
                        results.add(item)
                        if (results.size >= limit) return results
                    }
                }
            }
            try {
                db.rawQuery(
                    "SELECT id, name, lat, lon, kind, category, detail FROM pois WHERE category = ? LIMIT ?",
                    arrayOf(categoryFilter.name, limit.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (seen.add(id)) {
                            val name = c.getString(1)
                            val lat = c.getDouble(2)
                            val lon = c.getDouble(3)
                            val detail = c.getString(6)
                            results.add(PlaceItem(id, name, "", lat, lon, categoryFilter, detail))
                            if (results.size >= limit) break
                        }
                    }
                }
            } catch (e: Exception) {}
            return results
        }

        // 名称・詳細・地域名による検索（現在地周辺の同心円リング優先 ＋ 全国/関東前方一致）
        try {
            // 0. 現在地がある場合は 1.5km ➔ 4.5km ➔ 15km の同心円リングで近所の一致店舗・施設を最優先確保
            if (currentLat != null && currentLon != null) {
                val nearItems = querySpatialExpandingRings(
                    currentLat = currentLat,
                    currentLon = currentLon,
                    extraWhereSql = "(name LIKE ? OR detail LIKE ?)",
                    extraArgs = listOf("%$normalizedQuery%", "%$normalizedQuery%"),
                    categoryFilter = categoryFilter,
                    targetCount = (limit * 3 / 4).coerceAtLeast(20)
                )
                for (item in nearItems) {
                    if (seen.add(item.id)) {
                        results.add(item)
                    }
                }
            }

            // 1. 地名・自治体・前方一致（東京都内の「横浜家系ラーメン」等で枠が埋まらないよう、その地域自体の施設・地名も優先）
            val prefixLimit = (limit * 2).coerceAtLeast(60)
            db.rawQuery(
                """
                SELECT id, name, lat, lon, kind, category, detail
                FROM pois
                WHERE name LIKE ?
                ORDER BY CASE
                    WHEN name = ? THEN 0
                    WHEN id LIKE 'area_place_%' THEN 1
                    WHEN detail LIKE ? THEN 2
                    ELSE 3
                END
                LIMIT ?
                """.trimIndent(),
                arrayOf("$normalizedQuery%", normalizedQuery, "%$normalizedQuery%", prefixLimit.toString())
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val lat = c.getDouble(2)
                    val lon = c.getDouble(3)
                    val kind = c.getString(4)
                    val catStr = c.getString(5)
                    val detail = c.getString(6)
                    val cat = mapCategory(kind, catStr, categoryFilter)
                    if (cat != null && seen.add(id)) {
                        results.add(PlaceItem(id, name, "", lat, lon, cat, detail))
                        if (results.size >= limit) break
                    }
                }
            }

            // 2. 部分一致 + detail（都道府県・市区町村・町名・駅名）一致
            val remaining = (limit + 20) - results.size
            if (remaining > 0) {
                db.rawQuery(
                    "SELECT id, name, lat, lon, kind, category, detail FROM pois WHERE (name LIKE ? OR detail LIKE ?) AND name NOT LIKE ? LIMIT ?",
                    arrayOf("%$normalizedQuery%", "%$normalizedQuery%", "$normalizedQuery%", remaining.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (seen.add(id)) {
                            val name = c.getString(1)
                            val lat = c.getDouble(2)
                            val lon = c.getDouble(3)
                            val kind = c.getString(4)
                            val catStr = c.getString(5)
                            val detail = c.getString(6)
                            val cat = mapCategory(kind, catStr, categoryFilter)
                            if (cat != null) {
                                results.add(PlaceItem(id, name, "", lat, lon, cat, detail))
                            }
                        }
                    }
                }
            }
        } catch (e: Exception) {}

        return results
    }

    /**
     * AIあいまい検索用: 地名・エリア・都市・目印の座標アンカーを検索する（関東全域対応）
     */
    fun findAreaAnchors(areaKeyword: String, limit: Int = 30): List<PlaceItem> {
        val clean = areaKeyword.trim()
            .removeSuffix("付近")
            .removeSuffix("周辺")
            .removeSuffix("近く")
            .removeSuffix("駅")
            .trim()
        if (clean.isEmpty()) return emptyList()
        val variants = LinkedHashSet<String>().apply {
            add(clean)
            if (clean.endsWith("町") && clean.length >= 3) add(clean.removeSuffix("町"))
            if (clean.endsWith("市") && clean.length >= 3) add(clean.removeSuffix("市"))
            if (clean.endsWith("区") && clean.length >= 3) add(clean.removeSuffix("区"))
            if (!clean.endsWith("町") && !clean.endsWith("市") && !clean.endsWith("区")) {
                add("${clean}市")
                add("${clean}区")
                add("${clean}町")
            }
        }.toList()

        val results = ArrayList<PlaceItem>()
        val seen = HashSet<String>()
        try {
            for (v in variants) {
                // まず地名ノード (area_place_*) や完全・前方一致の施設・工業団地・公園等を優先
                db.rawQuery(
                    """
                    SELECT id, name, lat, lon, kind, category, detail
                    FROM pois
                    WHERE name = ? OR name LIKE ? OR detail LIKE ?
                    ORDER BY CASE
                        WHEN id LIKE 'area_place_%' AND name = ? THEN 0
                        WHEN name = ? THEN 1
                        WHEN id LIKE 'area_place_%' AND name LIKE ? THEN 2
                        WHEN name LIKE ? THEN 3
                        ELSE 4
                    END
                    LIMIT ?
                    """.trimIndent(),
                    arrayOf(v, "$v%", "%$v%", v, v, "$v%", "$v%", limit.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0)
                        if (seen.add(id)) {
                            val name = c.getString(1)
                            val lat = c.getDouble(2)
                            val lon = c.getDouble(3)
                            val kind = c.getString(4)
                            val catStr = c.getString(5)
                            val detail = c.getString(6)
                            val cat = mapCategory(kind, catStr, null) ?: PlaceCategory.FACILITY
                            results.add(PlaceItem(id, name, "", lat, lon, cat, detail))
                            if (results.size >= limit) return results
                        }
                    }
                }
            }
        } catch (e: Exception) {}
        return results
    }

    /**
     * AIあいまい検索用: 店舗・業種キーワード × エリア名キーワードの掛け合わせ検索
     */
    fun searchPoisByAreaAndTarget(
        targetPatterns: List<String>,
        kindFilter: String?,
        areaPatterns: List<String>,
        categoryFilter: PlaceCategory? = null,
        limit: Int = 60
    ): List<PlaceItem> {
        val results = ArrayList<PlaceItem>()
        val seen = HashSet<String>()
        if (targetPatterns.isEmpty() && kindFilter == null) return emptyList()

        val targetClauses = ArrayList<String>()
        val args = ArrayList<String>()

        if (kindFilter != null) {
            when (kindFilter) {
                "hospital" -> targetClauses.add("kind IN ('hospital', 'clinic', 'doctors')")
                "school" -> targetClauses.add("kind IN ('school', 'university', 'college')")
                "family_restaurant" -> targetClauses.add("kind IN ('restaurant', 'fast_food')")
                "public_office" -> targetClauses.add("kind IN ('townhall', 'community_centre', 'administrative', 'government')")
                "fitness" -> targetClauses.add("kind IN ('fitness_centre', 'sports_centre', 'swimming_pool', 'stadium')")
                "park" -> targetClauses.add("kind IN ('park', 'garden', 'playground', 'nature_reserve')")
                else -> {
                    targetClauses.add("kind = ?")
                    args.add(kindFilter)
                }
            }
        }
        for (pat in targetPatterns.take(5)) {
            if (pat.isNotBlank()) {
                targetClauses.add("(name LIKE ? OR detail LIKE ?)")
                args.add("%$pat%")
                args.add("%$pat%")
            }
        }
        if (targetClauses.isEmpty()) return emptyList()

        val areaClauses = ArrayList<String>()
        for (area in areaPatterns.take(4)) {
            if (area.isNotBlank()) {
                areaClauses.add("(name LIKE ? OR detail LIKE ?)")
                args.add("%$area%")
                args.add("%$area%")
            }
        }

        val whereSql = buildString {
            append("(").append(targetClauses.joinToString(" OR ")).append(")")
            if (areaClauses.isNotEmpty()) {
                append(" AND (").append(areaClauses.joinToString(" OR ")).append(")")
            }
            append(" AND id NOT LIKE 'area_place_%'")
        }
        args.add(limit.toString())

        try {
            db.rawQuery(
                "SELECT id, name, lat, lon, kind, category, detail FROM pois WHERE $whereSql LIMIT ?",
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    if (seen.add(id)) {
                        val name = c.getString(1)
                        val lat = c.getDouble(2)
                        val lon = c.getDouble(3)
                        val kind = c.getString(4)
                        val catStr = c.getString(5)
                        val detail = c.getString(6)
                        val cat = mapCategory(kind, catStr, categoryFilter)
                        if (cat != null) {
                            results.add(PlaceItem(id, name, "", lat, lon, cat, detail))
                        }
                    }
                }
            }
        } catch (e: Exception) {}
        return results
    }

    /**
     * AIあいまい検索用: 指定座標の周辺(radiusMeters)からターゲット店舗・業種を検索
     */
    fun searchPoisNearWithTarget(
        centerLat: Double,
        centerLon: Double,
        radiusMeters: Double,
        targetPatterns: List<String>,
        kindFilter: String?,
        categoryFilter: PlaceCategory? = null,
        limit: Int = 60
    ): List<PlaceItem> {
        val dLat = radiusMeters / 111320.0
        val cosLat = cos(Math.toRadians(centerLat)).coerceAtLeast(0.2)
        val dLon = radiusMeters / (111320.0 * cosLat)

        val targetClauses = ArrayList<String>()
        val args = ArrayList<String>()
        args.add((centerLat - dLat).toString())
        args.add((centerLat + dLat).toString())
        args.add((centerLon - dLon).toString())
        args.add((centerLon + dLon).toString())

        if (kindFilter != null) {
            when (kindFilter) {
                "hospital" -> targetClauses.add("kind IN ('hospital', 'clinic', 'doctors')")
                "school" -> targetClauses.add("kind IN ('school', 'university', 'college')")
                "family_restaurant" -> targetClauses.add("kind IN ('restaurant', 'fast_food')")
                "public_office" -> targetClauses.add("kind IN ('townhall', 'community_centre', 'administrative', 'government')")
                "fitness" -> targetClauses.add("kind IN ('fitness_centre', 'sports_centre', 'swimming_pool', 'stadium')")
                "park" -> targetClauses.add("kind IN ('park', 'garden', 'playground', 'nature_reserve')")
                else -> {
                    targetClauses.add("kind = ?")
                    args.add(kindFilter)
                }
            }
        }
        for (pat in targetPatterns.take(5)) {
            if (pat.isNotBlank()) {
                targetClauses.add("(name LIKE ? OR detail LIKE ?)")
                args.add("%$pat%")
                args.add("%$pat%")
            }
        }

        val targetSql = if (targetClauses.isNotEmpty()) {
            "AND (" + targetClauses.joinToString(" OR ") + ")"
        } else ""

        val rawCandidates = ArrayList<Pair<PlaceItem, Double>>()
        try {
            db.rawQuery(
                """
                SELECT id, name, lat, lon, kind, category, detail
                FROM pois
                WHERE lat BETWEEN ? AND ?
                  AND lon BETWEEN ? AND ?
                  AND id NOT LIKE 'area_place_%'
                  $targetSql
                LIMIT 80
                """.trimIndent(),
                args.toTypedArray()
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val lat = c.getDouble(2)
                    val lon = c.getDouble(3)
                    val kind = c.getString(4)
                    val catStr = c.getString(5)
                    val detail = c.getString(6)
                    val cat = mapCategory(kind, catStr, categoryFilter) ?: continue
                    val dist = calcDistanceMeters(centerLat, centerLon, lat, lon).toDouble()
                    if (dist <= radiusMeters) {
                        rawCandidates.add(PlaceItem(id, name, "", lat, lon, cat, detail) to dist)
                    }
                }
            }
        } catch (e: Exception) {}

        return rawCandidates
            .sortedBy { it.second }
            .take(limit)
            .map { it.first }
    }

    /**
     * 指定座標に最も近いランドマーク・工業団地・地名を取得し、店舗の支店名補完に利用する
     */
    fun findNearestLandmarksForBranchName(lat: Double, lon: Double, radiusMeters: Double = 600.0): List<PlaceItem> {
        val dLat = radiusMeters / 111320.0
        val cosLat = cos(Math.toRadians(lat)).coerceAtLeast(0.2)
        val dLon = radiusMeters / (111320.0 * cosLat)
        val candidates = ArrayList<Pair<PlaceItem, Double>>()
        try {
            db.rawQuery(
                """
                SELECT id, name, lat, lon, kind, category, detail
                FROM pois
                WHERE lat BETWEEN ? AND ?
                  AND lon BETWEEN ? AND ?
                LIMIT 80
                """.trimIndent(),
                arrayOf(
                    (lat - dLat).toString(),
                    (lat + dLat).toString(),
                    (lon - dLon).toString(),
                    (lon + dLon).toString()
                )
            ).use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0)
                    val name = c.getString(1)
                    val plat = c.getDouble(2)
                    val plon = c.getDouble(3)
                    val kind = c.getString(4)
                    val catStr = c.getString(5)
                    val detail = c.getString(6)
                    val d = calcDistanceMeters(lat, lon, plat, plon).toDouble()
                    if (d <= radiusMeters) {
                        val cat = mapCategory(kind, catStr, null) ?: PlaceCategory.FACILITY
                        candidates.add(PlaceItem(id, name, "", plat, plon, cat, detail) to d)
                    }
                }
            }
        } catch (e: Exception) {}
        return candidates.sortedBy { it.second }.map { it.first }
    }

    /**
     * バス表示（z13.0）より少し拡大した z13.5〜z15.1 でコンビニ・商業施設・主要施設が偏りなく見やすく表示されるよう、
     * 現在表示範囲の POI を優先度＋空間グリッド間引きで高速に GeoJSON 化する。
     */
    fun queryViewportKeyPoisGeoJson(
        southLat: Double,
        westLon: Double,
        northLat: Double,
        eastLon: Double,
        zoom: Double
    ): String {
        val empty = """{"type":"FeatureCollection","features":[]}"""
        if (zoom < 13.5 || zoom >= 15.15) return empty
        val minLat = minOf(southLat, northLat)
        val maxLat = maxOf(southLat, northLat)
        val minLon = minOf(westLon, eastLon)
        val maxLon = maxOf(westLon, eastLon)
        val latSpan = (maxLat - minLat).coerceAtLeast(1e-5)
        val lonSpan = (maxLon - minLon).coerceAtLeast(1e-5)

        val gridCols: Int
        val gridRows: Int
        val maxPerCell: Int
        val maxTotal: Int
        val primaryKinds: String
        val secondaryKinds: String

        when {
            zoom < 14.2 -> {
                gridCols = 8; gridRows = 8; maxPerCell = 3; maxTotal = 160
                primaryKinds = "'department_store','mall','shopping_centre','theme_park','supermarket','electronics','doityourself','hospital','museum'"
                secondaryKinds = "'convenience','pharmacy','hotel','fast_food','post_office'"
            }
            else -> {
                gridCols = 10; gridRows = 10; maxPerCell = 3; maxTotal = 220
                primaryKinds = "'department_store','mall','shopping_centre','theme_park','supermarket','electronics','doityourself','hospital','convenience'"
                secondaryKinds = "'pharmacy','fast_food','cafe','bank','post_office','hotel','fuel','books','variety_store','bakery','museum'"
            }
        }

        fun kindPriority(kind: String): Int = when (kind) {
            "department_store", "mall", "shopping_centre", "theme_park" -> 1
            "supermarket", "electronics", "doityourself", "hospital" -> 2
            "convenience" -> 3
            "museum", "hotel", "pharmacy", "fast_food", "cafe", "bank", "post_office", "fuel" -> 4
            else -> 5
        }

        data class RawPoi(val name: String, val lat: Double, val lon: Double, val kind: String, val prio: Int)

        val collected = ArrayList<RawPoi>(400)
        fun fetchBatch(kindsInSql: String, limit: Int) {
            try {
                db.rawQuery(
                    """
                    SELECT name, lat, lon, kind
                    FROM pois
                    WHERE lat BETWEEN ? AND ?
                      AND lon BETWEEN ? AND ?
                      AND kind IN ($kindsInSql)
                    LIMIT $limit
                    """.trimIndent(),
                    arrayOf(minLat.toString(), maxLat.toString(), minLon.toString(), maxLon.toString())
                ).use { c ->
                    while (c.moveToNext()) {
                        val name = c.getString(0) ?: continue
                        if (name.isBlank()) continue
                        val lat = c.getDouble(1)
                        val lon = c.getDouble(2)
                        val kind = c.getString(3) ?: continue
                        collected.add(RawPoi(name, lat, lon, kind, kindPriority(kind)))
                    }
                }
            } catch (_: Exception) {}
        }

        fetchBatch(primaryKinds, 600)
        fetchBatch(secondaryKinds, 900)
        if (collected.isEmpty()) return empty

        // 優先度順・グリッド均等配置で選別（画面の端だけに偏らないようにする）
        collected.sortBy { it.prio }
        val cellCounts = IntArray(gridCols * gridRows)
        val selected = ArrayList<RawPoi>(maxTotal)
        for (poi in collected) {
            if (selected.size >= maxTotal) break
            val gx = (((poi.lon - minLon) / lonSpan) * gridCols).toInt().coerceIn(0, gridCols - 1)
            val gy = (((poi.lat - minLat) / latSpan) * gridRows).toInt().coerceIn(0, gridRows - 1)
            val idx = gy * gridCols + gx
            if (cellCounts[idx] >= maxPerCell) continue
            cellCounts[idx]++
            selected.add(poi)
        }

        if (selected.isEmpty()) return empty

        fun escapeJson(s: String): String {
            val sb = StringBuilder(s.length + 8)
            for (ch in s) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append(' ')
                    '\r' -> sb.append(' ')
                    '\t' -> sb.append(' ')
                    else -> if (ch >= ' ') sb.append(ch)
                }
            }
            return sb.toString()
        }

        val sb = StringBuilder(selected.size * 110 + 48)
        sb.append("""{"type":"FeatureCollection","features":[""")
        for (i in selected.indices) {
            if (i > 0) sb.append(',')
            val p = selected[i]
            sb.append("""{"type":"Feature","geometry":{"type":"Point","coordinates":[""")
            sb.append(p.lon).append(',').append(p.lat)
            sb.append("""]},"properties":{"name":"""")
            sb.append(escapeJson(p.name))
            sb.append("""","kind":"""")
            sb.append(escapeJson(p.kind))
            sb.append("""","min_zoom":11}}""")
        }
        sb.append("]}")
        return sb.toString()
    }
}
