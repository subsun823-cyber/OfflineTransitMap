package com.example.offlinetransitmap

/**
 * 首都圏・東海・茨城各路線の「単式・島式・相対式など、行先（方面）ごとに出発番線が固定されている駅」の
 * 実駅準拠番線ディレクトリ。
 *
 * 設計方針:
 * - 待避線や複数発着番線があり列車ごとに番線が入れ替わる駅（2面4線待避駅・多番線ターミナル等）は
 *   誤案内を防ぐため収録せず、番線が方面ごとに確定している駅のみ正確に返す。
 * - 複数路線が乗り入れる乗換駅（東京・新宿・渋谷・池袋・大手町・銀座・霞ケ関・武蔵小杉・国分寺 等）は
 *   路線名で厳密に区別し、別路線の番線が混入しないようにする。
 * - 高尾駅（JR・京王）は `TakaoPlatformDoorResolver` が単独管轄するため本ディレクトリでは一切扱わない。
 */
internal object StationPlatformDirectory {

    private data class DirPlatforms(
        val forward: String,   // 駅順リストの後ろ方向（下り / A線 / 外回り等）
        val backward: String   // 駅順リストの前方向（上り / B線 / 内回り等）
    )

    private data class LinearLineSpec(
        val stations: List<String>,
        val defaultForward: String,
        val defaultBackward: String,
        val fixedStandardStations: Set<String>,
        val customPlatforms: Map<String, DirPlatforms> = emptyMap(),
        val singlePlatformStations: Map<String, String> = emptyMap(),
        val forwardExtras: Set<String> = emptySet(),
        val backwardExtras: Set<String> = emptySet(),
        val forwardKeywords: List<String> = emptyList(),
        val backwardKeywords: List<String> = emptyList()
    )

    private fun normalizeName(raw: String): String = raw.trim()
        .removeSuffix("行き")
        .removeSuffix("ゆき")
        .removeSuffix("行")
        .removeSuffix("方面")
        .removeSuffix("駅")
        .substringBefore("(")
        .substringBefore("（")
        .replace("ヶ", "ケ")
        .replace("塚", "塚")
        .replace("　", " ")
        .trim()

    private fun Set<String>.normalized(): Set<String> = mapTo(HashSet(size * 2)) { normalizeName(it) }
    private fun List<String>.normalizedList(): List<String> = map { normalizeName(it) }
    private fun <V> Map<String, V>.normalizedKeys(): Map<String, V> = entries.associate { (k, v) -> normalizeName(k) to v }

    /**
     * 方向判定: true = forward (駅順の後ろ側), false = backward (駅順の前側), null = 判定不能
     */
    private fun resolveDirection(
        spec: LinearLineSpec,
        stationNorm: String,
        headNorm: String,
        fromNorm: String,
        toNorm: String,
        rawHeadsign: String
    ): Boolean? {
        if (spec.forwardKeywords.any { rawHeadsign.contains(it) }) return true
        if (spec.backwardKeywords.any { rawHeadsign.contains(it) }) return false

        val sIdx = spec.stations.indexOf(stationNorm)
        val hIdx = if (headNorm.isNotEmpty()) spec.stations.indexOf(headNorm) else -1
        if (sIdx >= 0 && hIdx >= 0 && sIdx != hIdx) {
            return hIdx > sIdx
        }
        if (headNorm.isNotEmpty()) {
            if (headNorm in spec.forwardExtras) return true
            if (headNorm in spec.backwardExtras) return false
            // 「〇〇・△△」形式の複合行先にも対応
            for (part in headNorm.split("・", "/", " ")) {
                val p = normalizeName(part)
                if (p.isEmpty()) continue
                val pIdx = spec.stations.indexOf(p)
                if (sIdx >= 0 && pIdx >= 0 && sIdx != pIdx) return pIdx > sIdx
                if (p in spec.forwardExtras) return true
                if (p in spec.backwardExtras) return false
            }
        }
        val fIdx = if (fromNorm.isNotEmpty()) spec.stations.indexOf(fromNorm) else -1
        val tIdx = if (toNorm.isNotEmpty()) spec.stations.indexOf(toNorm) else -1
        if (fIdx >= 0 && tIdx >= 0 && fIdx != tIdx) {
            return tIdx > fIdx
        }
        if (sIdx >= 0 && tIdx >= 0 && sIdx != tIdx) {
            return tIdx > sIdx
        }
        if (toNorm.isNotEmpty()) {
            if (toNorm in spec.forwardExtras) return true
            if (toNorm in spec.backwardExtras) return false
        }
        return null
    }

    private fun resolveLinear(
        spec: LinearLineSpec,
        stationNorm: String,
        headNorm: String,
        fromNorm: String,
        toNorm: String,
        rawHeadsign: String
    ): String {
        spec.singlePlatformStations[stationNorm]?.let { return it }
        val custom = spec.customPlatforms[stationNorm]
        val isStandard = stationNorm in spec.fixedStandardStations
        if (custom == null && !isStandard) return ""
        val isForward = resolveDirection(spec, stationNorm, headNorm, fromNorm, toNorm, rawHeadsign) ?: return ""
        return if (custom != null) {
            if (isForward) custom.forward else custom.backward
        } else {
            if (isForward) spec.defaultForward else spec.defaultBackward
        }
    }

    // =========================================================================
    // 1. 山手線（環状：内回り / 外回り）
    // =========================================================================
    private val yamanoteOrder = listOf(
        "大崎", "五反田", "目黒", "恵比寿", "渋谷", "原宿", "代々木", "新宿", "新大久保", "高田馬場",
        "目白", "池袋", "大塚", "巣鴨", "駒込", "田端", "西日暮里", "日暮里", "鶯谷", "上野",
        "御徒町", "秋葉原", "神田", "東京", "有楽町", "新橋", "浜松町", "田町", "高輪ゲートウェイ", "品川"
    ).normalizedList()

    // Pair(外回り番線, 内回り番線)
    private val yamanotePlatforms: Map<String, DirPlatforms> = mapOf(
        "五反田" to DirPlatforms("1番線", "2番線"),
        "目黒" to DirPlatforms("1番線", "2番線"),
        "恵比寿" to DirPlatforms("1番線", "2番線"),
        "渋谷" to DirPlatforms("1番線", "2番線"),
        "原宿" to DirPlatforms("2番線", "1番線"),
        "代々木" to DirPlatforms("2番線", "1番線"),
        "新宿" to DirPlatforms("15番線", "14番線"),
        "新大久保" to DirPlatforms("2番線", "1番線"),
        "高田馬場" to DirPlatforms("2番線", "1番線"),
        "目白" to DirPlatforms("2番線", "1番線"),
        "大塚" to DirPlatforms("2番線", "1番線"),
        "巣鴨" to DirPlatforms("2番線", "1番線"),
        "駒込" to DirPlatforms("2番線", "1番線"),
        "田端" to DirPlatforms("3番線", "2番線"),
        "西日暮里" to DirPlatforms("3番線", "2番線"),
        "日暮里" to DirPlatforms("11番線", "10番線"),
        "鶯谷" to DirPlatforms("3番線", "2番線"),
        "上野" to DirPlatforms("3番線", "2番線"),
        "御徒町" to DirPlatforms("3番線", "2番線"),
        "秋葉原" to DirPlatforms("3番線", "2番線"),
        "神田" to DirPlatforms("3番線", "2番線"),
        "東京" to DirPlatforms("5番線", "4番線"),
        "有楽町" to DirPlatforms("3番線", "2番線"),
        "新橋" to DirPlatforms("5番線", "4番線"),
        "浜松町" to DirPlatforms("3番線", "2番線"),
        "田町" to DirPlatforms("3番線", "2番線"),
        "高輪ゲートウェイ" to DirPlatforms("2番線", "1番線"),
        "品川" to DirPlatforms("3番線", "1番線")
    ).normalizedKeys()

    private fun resolveYamanote(
        stationNorm: String,
        headNorm: String,
        fromNorm: String,
        toNorm: String,
        rawHeadsign: String
    ): String {
        val plat = yamanotePlatforms[stationNorm] ?: return ""
        val isOuter: Boolean? = when {
            rawHeadsign.contains("外回り") -> true
            rawHeadsign.contains("内回り") -> false
            else -> {
                val n = yamanoteOrder.size
                val sIdx = yamanoteOrder.indexOf(stationNorm)
                fun circularIsOuter(target: String): Boolean? {
                    val tIdx = yamanoteOrder.indexOf(target)
                    if (sIdx < 0 || tIdx < 0 || sIdx == tIdx) return null
                    val cw = (tIdx - sIdx + n) % n
                    val ccw = (sIdx - tIdx + n) % n
                    return when {
                        cw < ccw -> true
                        ccw < cw -> false
                        else -> null
                    }
                }
                headNorm.split("・", "/", " ").firstNotNullOfOrNull { circularIsOuter(normalizeName(it)) }
                    ?: circularIsOuter(toNorm)
                    ?: run {
                        val fIdx = yamanoteOrder.indexOf(fromNorm)
                        val tIdx = yamanoteOrder.indexOf(toNorm)
                        if (fIdx >= 0 && tIdx >= 0 && fIdx != tIdx) {
                            val cw = (tIdx - fIdx + n) % n
                            val ccw = (fIdx - tIdx + n) % n
                            if (cw != ccw) cw < ccw else null
                        } else null
                    }
            }
        }
        return when (isOuter) {
            true -> plat.forward
            false -> plat.backward
            null -> ""
        }
    }

    // =========================================================================
    // 2. JR東日本 各路線
    // =========================================================================
    private val keihinTohokuSpec = LinearLineSpec(
        // forward = 南行（東京・横浜・大船方面）, backward = 北行（上野・大宮方面）
        stations = listOf(
            "大宮", "さいたま新都心", "与野", "北浦和", "浦和", "南浦和", "蕨", "西川口", "川口", "赤羽",
            "東十条", "王子", "上中里", "田端", "西日暮里", "日暮里", "鶯谷", "上野", "御徒町", "秋葉原",
            "神田", "東京", "有楽町", "新橋", "浜松町", "田町", "高輪ゲートウェイ", "品川", "大井町", "大森",
            "蒲田", "川崎", "鶴見", "新子安", "東神奈川", "横浜", "桜木町", "関内", "石川町", "山手",
            "根岸", "磯子", "新杉田", "洋光台", "港南台", "本郷台", "大船"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "さいたま新都心", "与野", "北浦和", "浦和", "蕨", "西川口", "川口", "赤羽", "王子", "上中里",
            "大井町", "大森", "鶴見", "新子安", "関内", "石川町", "山手", "根岸", "新杉田", "洋光台", "港南台", "本郷台"
        ).normalized(),
        customPlatforms = mapOf(
            "田端" to DirPlatforms("4番線", "1番線"),
            "西日暮里" to DirPlatforms("4番線", "1番線"),
            "日暮里" to DirPlatforms("12番線", "9番線"),
            "鶯谷" to DirPlatforms("4番線", "1番線"),
            "上野" to DirPlatforms("4番線", "1番線"),
            "御徒町" to DirPlatforms("4番線", "1番線"),
            "秋葉原" to DirPlatforms("4番線", "1番線"),
            "神田" to DirPlatforms("4番線", "1番線"),
            "東京" to DirPlatforms("6番線", "3番線"),
            "有楽町" to DirPlatforms("4番線", "1番線"),
            "新橋" to DirPlatforms("6番線", "3番線"),
            "浜松町" to DirPlatforms("4番線", "1番線"),
            "田町" to DirPlatforms("4番線", "1番線"),
            "高輪ゲートウェイ" to DirPlatforms("4番線", "3番線"),
            "品川" to DirPlatforms("5番線", "4番線"),
            "川崎" to DirPlatforms("3番線", "4番線"),
            "横浜" to DirPlatforms("3番線", "4番線")
        ).normalizedKeys(),
        forwardExtras = setOf("八王子", "橋本", "中山", "小机", "町田").normalized()
    )

    private val chuoRapidExtraSpec = LinearLineSpec(
        // forward = 下り（高尾・青梅・大月方面）, backward = 上り（東京方面）
        stations = listOf(
            "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ケ谷", "荻窪", "西荻窪",
            "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川",
            "日野", "豊田", "八王子", "西八王子", "高尾", "相模湖", "藤野", "上野原", "四方津", "梁川",
            "鳥沢", "猿橋", "大月", "甲府", "小淵沢", "松本"
        ).normalizedList(),
        defaultForward = "3番線",
        defaultBackward = "4番線",
        fixedStandardStations = setOf("高円寺", "阿佐ケ谷", "荻窪", "西荻窪", "吉祥寺").normalized(),
        customPlatforms = mapOf(
            "神田" to DirPlatforms("6番線", "5番線"),
            "御茶ノ水" to DirPlatforms("1番線", "4番線"),
            "四ツ谷" to DirPlatforms("2番線", "1番線")
        ).normalizedKeys(),
        forwardExtras = setOf("青梅", "河辺", "拝島", "奥多摩", "武蔵五日市", "箱根ケ崎", "高麗川", "河口湖").normalized()
    )

    private val chuoSobuLocalSpec = LinearLineSpec(
        // forward = 東行（千葉方面）, backward = 西行（三鷹方面）
        stations = listOf(
            "三鷹", "吉祥寺", "西荻窪", "荻窪", "阿佐ケ谷", "高円寺", "中野", "東中野", "大久保", "新宿",
            "代々木", "千駄ケ谷", "信濃町", "四ツ谷", "市ケ谷", "飯田橋", "水道橋", "御茶ノ水", "秋葉原",
            "浅草橋", "両国", "錦糸町", "亀戸", "平井", "新小岩", "小岩", "市川", "本八幡", "下総中山",
            "西船橋", "船橋", "東船橋", "津田沼", "幕張本郷", "幕張", "新検見川", "稲毛", "西千葉", "千葉"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "吉祥寺", "西荻窪", "荻窪", "阿佐ケ谷", "高円寺", "東中野", "大久保", "千駄ケ谷", "信濃町",
            "市ケ谷", "飯田橋", "水道橋", "浅草橋", "両国", "錦糸町", "亀戸", "平井", "新小岩", "小岩",
            "市川", "本八幡", "下総中山", "船橋", "東船橋", "幕張本郷", "新検見川", "稲毛", "西千葉"
        ).normalized(),
        customPlatforms = mapOf(
            "新宿" to DirPlatforms("13番線", "16番線"),
            "代々木" to DirPlatforms("3番線", "4番線"),
            "四ツ谷" to DirPlatforms("3番線", "4番線"),
            "御茶ノ水" to DirPlatforms("3番線", "2番線"),
            "秋葉原" to DirPlatforms("6番線", "5番線")
        ).normalizedKeys(),
        forwardExtras = setOf("東葉勝田台", "八千代緑が丘", "妙典", "浦安").normalized(),
        backwardExtras = setOf("武蔵小金井", "立川", "高尾", "八王子").normalized()
    )

    private val omeLineSpec = LinearLineSpec(
        // forward = 下り（青梅・奥多摩方面）, backward = 上り（立川・東京方面）
        stations = listOf(
            "立川", "西立川", "東中神", "中神", "昭島", "拝島", "牛浜", "福生", "羽村", "小作",
            "河辺", "東青梅", "青梅", "宮ノ平", "日向和田", "石神前", "二俣尾", "軍畑", "沢井",
            "御嶽", "川井", "古里", "鳩ノ巣", "白丸", "奥多摩"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "西立川", "東中神", "中神", "昭島", "牛浜", "福生", "羽村", "小作", "河辺", "東青梅"
        ).normalized(),
        singlePlatformStations = mapOf(
            "日向和田" to "1番線",
            "軍畑" to "1番線",
            "川井" to "1番線",
            "白丸" to "1番線"
        ).normalizedKeys(),
        forwardExtras = setOf("武蔵五日市", "箱根ケ崎", "高麗川").normalized(),
        backwardExtras = setOf("東京", "新宿", "中野", "三鷹", "国分寺", "武蔵小金井").normalized()
    )

    private val itsukaichiLineSpec = LinearLineSpec(
        stations = listOf("拝島", "熊川", "東秋留", "秋川", "武蔵引田", "武蔵増戸", "武蔵五日市").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = emptySet(),
        singlePlatformStations = mapOf(
            "熊川" to "1番線",
            "武蔵引田" to "1番線"
        ).normalizedKeys(),
        backwardExtras = setOf("立川", "東京", "新宿").normalized()
    )

    private val nambuLineSpec = LinearLineSpec(
        // forward = 下り（立川方面）, backward = 上り（川崎方面）
        stations = listOf(
            "川崎", "尻手", "矢向", "鹿島田", "平間", "向河原", "武蔵小杉", "武蔵中原", "武蔵新城",
            "武蔵溝ノ口", "津田山", "久地", "宿河原", "登戸", "中野島", "稲田堤", "矢野口", "稲城長沼",
            "南多摩", "府中本町", "分倍河原", "西府", "谷保", "矢川", "西国立", "立川"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "尻手", "矢向", "鹿島田", "平間", "向河原", "武蔵小杉", "武蔵新城", "津田山", "久地",
            "宿河原", "中野島", "稲田堤", "矢野口", "南多摩", "分倍河原", "西府", "谷保", "矢川", "西国立"
        ).normalized(),
        customPlatforms = mapOf(
            "府中本町" to DirPlatforms("4番線", "1番線")
        ).normalizedKeys()
    )

    private val yokohamaLineSpec = LinearLineSpec(
        // forward = 下り（八王子方面）, backward = 上り（東神奈川・横浜・大船方面）
        stations = listOf(
            "東神奈川", "大口", "菊名", "新横浜", "小机", "鴨居", "中山", "十日市場", "長津田", "成瀬",
            "町田", "古淵", "淵野辺", "矢部", "相模原", "橋本", "相原", "八王子みなみ野", "片倉", "八王子"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "大口", "菊名", "鴨居", "十日市場", "成瀬", "古淵", "淵野辺", "矢部", "相模原",
            "相原", "八王子みなみ野", "片倉"
        ).normalized(),
        customPlatforms = mapOf(
            "新横浜" to DirPlatforms("5番線", "6番線")
        ).normalizedKeys(),
        backwardExtras = setOf("横浜", "桜木町", "磯子", "大船").normalized()
    )

    private val musashinoLineSpec = LinearLineSpec(
        // forward = 下り（西船橋・東京方面）, backward = 上り（府中本町方面）
        stations = listOf(
            "府中本町", "北府中", "西国分寺", "新小平", "新秋津", "東所沢", "新座", "北朝霞", "西浦和",
            "武蔵浦和", "南浦和", "東浦和", "東川口", "南越谷", "越谷レイクタウン", "吉川", "吉川美南",
            "新三郷", "三郷", "南流山", "新松戸", "新八柱", "東松戸", "市川大野", "船橋法典", "西船橋"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "北府中", "新小平", "新秋津", "新座", "北朝霞", "西浦和", "武蔵浦和", "東川口", "南越谷",
            "越谷レイクタウン", "吉川", "新三郷", "三郷", "南流山", "新松戸", "新八柱", "東松戸",
            "市川大野", "船橋法典"
        ).normalized(),
        customPlatforms = mapOf(
            "西国分寺" to DirPlatforms("4番線", "3番線"),
            "南浦和" to DirPlatforms("6番線", "5番線")
        ).normalizedKeys(),
        forwardExtras = setOf("東京", "海浜幕張", "南船橋", "新習志野", "蘇我", "舞浜").normalized(),
        backwardExtras = setOf("八王子", "大宮").normalized()
    )

    private val saikyoLineSpec = LinearLineSpec(
        // forward = 北行（大宮・川越方面）, backward = 南行（新宿・大崎・新木場・海老名方面）
        stations = listOf(
            "大崎", "恵比寿", "渋谷", "新宿", "池袋", "板橋", "十条", "赤羽", "北赤羽", "浮間舟渡",
            "戸田公園", "戸田", "北戸田", "武蔵浦和", "中浦和", "南与野", "与野本町", "北与野", "大宮"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "板橋", "十条", "北赤羽", "浮間舟渡", "戸田", "北戸田", "中浦和", "南与野", "与野本町", "北与野"
        ).normalized(),
        customPlatforms = mapOf(
            "恵比寿" to DirPlatforms("3番線", "4番線"),
            "渋谷" to DirPlatforms("3番線", "4番線"),
            "赤羽" to DirPlatforms("8番線", "7番線")
        ).normalizedKeys(),
        forwardExtras = setOf("川越", "指扇", "南古谷", "日進", "西大宮").normalized(),
        backwardExtras = setOf("新木場", "東京テレポート", "大井町", "品川シーサイド", "海老名", "羽沢横浜国大", "西谷", "二俣川").normalized()
    )

    private val yokosukaLineSpec = LinearLineSpec(
        // forward = 下り（横浜・大船・逗子・久里浜方面）, backward = 上り（東京・千葉方面）
        stations = listOf(
            "東京", "新橋", "品川", "西大井", "武蔵小杉", "新川崎", "横浜", "保土ケ谷", "東戸塚",
            "戸塚", "大船", "北鎌倉", "鎌倉", "逗子", "東逗子", "田浦", "横須賀", "衣笠", "久里浜"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "新橋", "西大井", "新川崎", "保土ケ谷", "東戸塚", "北鎌倉", "鎌倉", "東逗子", "田浦", "衣笠"
        ).normalized(),
        customPlatforms = mapOf(
            "武蔵小杉" to DirPlatforms("3番線", "4番線"),
            "横浜" to DirPlatforms("9番線", "10番線"),
            "戸塚" to DirPlatforms("4番線", "1番線")
        ).normalizedKeys(),
        forwardExtras = setOf("小田原", "平塚", "国府津", "熱海", "茅ケ崎", "藤沢").normalized(),
        backwardExtras = setOf(
            "千葉", "津田沼", "成田空港", "君津", "上総一ノ宮", "佐倉", "成東", "鹿島神宮",
            "新宿", "池袋", "大宮", "宇都宮", "小金井", "古河", "高崎", "籠原", "前橋"
        ).normalized()
    )

    private val jrCentralTokaidoSpec = LinearLineSpec(
        // forward = 下り（静岡・浜松・豊橋方面）, backward = 上り（熱海・東京方面）
        stations = listOf(
            "熱海", "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
            "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川", "用宗",
            "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川", "愛野", "袋井",
            "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪", "弁天島", "新居町", "鷲津",
            "新所原", "二川", "豊橋"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = emptySet(),
        customPlatforms = mapOf(
            "函南" to DirPlatforms("1番線", "2番線"),
            "片浜" to DirPlatforms("2番線", "1番線"),
            "東田子の浦" to DirPlatforms("2番線", "1番線"),
            "新蒲原" to DirPlatforms("1番線", "2番線"),
            "草薙" to DirPlatforms("1番線", "2番線"),
            "東静岡" to DirPlatforms("1番線", "2番線"),
            "安倍川" to DirPlatforms("1番線", "2番線"),
            "焼津" to DirPlatforms("1番線", "2番線"),
            "西焼津" to DirPlatforms("2番線", "1番線"),
            "六合" to DirPlatforms("1番線", "2番線"),
            "金谷" to DirPlatforms("1番線", "2番線"),
            "愛野" to DirPlatforms("2番線", "1番線"),
            "御厨" to DirPlatforms("2番線", "1番線"),
            "豊田町" to DirPlatforms("2番線", "1番線"),
            "高塚" to DirPlatforms("1番線", "2番線")
        ).normalizedKeys(),
        forwardExtras = setOf("名古屋", "岐阜", "大垣", "米原", "岡崎", "蒲郡", "出雲市", "高松").normalized(),
        backwardExtras = setOf("東京", "小田原", "国府津", "品川", "上野", "宇都宮", "高崎").normalized()
    )

    // =========================================================================
    // 3. 東京メトロ（全9路線）
    // =========================================================================
    private val metroGinzaSpec = LinearLineSpec(
        // forward = 浅草方面, backward = 渋谷方面
        stations = listOf(
            "渋谷", "表参道", "外苑前", "青山一丁目", "赤坂見附", "溜池山王", "虎ノ門", "新橋",
            "銀座", "京橋", "日本橋", "三越前", "神田", "末広町", "上野広小路", "上野", "稲荷町", "田原町", "浅草"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "外苑前", "青山一丁目", "溜池山王", "虎ノ門", "新橋", "銀座", "京橋", "日本橋",
            "三越前", "神田", "末広町", "上野広小路", "稲荷町", "田原町"
        ).normalized(),
        customPlatforms = mapOf(
            "表参道" to DirPlatforms("6番線", "3番線"),
            "赤坂見附" to DirPlatforms("4番線", "1番線"),
            "上野" to DirPlatforms("1番線", "2番線")
        ).normalizedKeys(),
        singlePlatformStations = mapOf("渋谷" to "2番線").normalizedKeys()
    )

    private val metroMarunouchiSpec = LinearLineSpec(
        // forward = 荻窪・方南町方面, backward = 池袋方面
        stations = listOf(
            "池袋", "新大塚", "茗荷谷", "後楽園", "本郷三丁目", "御茶ノ水", "淡路町", "大手町", "東京",
            "銀座", "霞ケ関", "国会議事堂前", "赤坂見附", "四ツ谷", "四谷三丁目", "新宿御苑前", "新宿三丁目",
            "新宿", "西新宿", "中野坂上", "新中野", "東高円寺", "新高円寺", "南阿佐ケ谷", "荻窪"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "新大塚", "茗荷谷", "後楽園", "本郷三丁目", "御茶ノ水", "淡路町", "大手町", "東京",
            "霞ケ関", "国会議事堂前", "四ツ谷", "四谷三丁目", "新宿御苑前", "新宿三丁目", "新宿",
            "西新宿", "新中野", "東高円寺", "新高円寺", "南阿佐ケ谷"
        ).normalized(),
        customPlatforms = mapOf(
            "銀座" to DirPlatforms("3番線", "4番線"),
            "赤坂見附" to DirPlatforms("2番線", "3番線")
        ).normalizedKeys(),
        forwardExtras = setOf("方南町", "中野富士見町", "中野新橋").normalized()
    )

    private val metroMarunouchiBranchSpec = LinearLineSpec(
        // forward = 方南町方面, backward = 中野坂上・池袋方面
        stations = listOf("中野坂上", "中野新橋", "中野富士見町", "方南町").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("中野新橋", "中野富士見町").normalized(),
        backwardExtras = setOf("池袋", "新宿", "銀座", "東京", "大手町", "茗荷谷").normalized()
    )

    private val metroHibiyaSpec = LinearLineSpec(
        // forward = 北千住方面, backward = 中目黒方面
        stations = listOf(
            "中目黒", "恵比寿", "広尾", "六本木", "神谷町", "虎ノ門ヒルズ", "霞ケ関", "日比谷", "銀座",
            "東銀座", "築地", "八丁堀", "茅場町", "人形町", "小伝馬町", "秋葉原", "仲御徒町", "上野",
            "入谷", "三ノ輪", "南千住", "北千住"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "恵比寿", "広尾", "六本木", "神谷町", "虎ノ門ヒルズ", "日比谷", "東銀座", "築地",
            "八丁堀", "茅場町", "人形町", "小伝馬町", "秋葉原", "仲御徒町", "上野", "入谷", "三ノ輪", "南千住"
        ).normalized(),
        customPlatforms = mapOf(
            "霞ケ関" to DirPlatforms("4番線", "3番線"),
            "銀座" to DirPlatforms("6番線", "5番線")
        ).normalizedKeys(),
        singlePlatformStations = mapOf("中目黒" to "3番線").normalizedKeys(),
        forwardExtras = setOf("竹ノ塚", "北越谷", "北春日部", "東武動物公園", "南栗橋", "久喜", "草加").normalized()
    )

    private val metroTozaiSpec = LinearLineSpec(
        // forward = 西船橋方面, backward = 中野方面
        stations = listOf(
            "中野", "落合", "高田馬場", "早稲田", "神楽坂", "飯田橋", "九段下", "竹橋", "大手町",
            "日本橋", "茅場町", "門前仲町", "木場", "東陽町", "南砂町", "西葛西", "葛西", "浦安",
            "南行徳", "行徳", "妙典", "原木中山", "西船橋"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "落合", "高田馬場", "早稲田", "神楽坂", "飯田橋", "九段下", "竹橋", "門前仲町",
            "木場", "東陽町", "南砂町", "西葛西", "葛西", "浦安", "南行徳", "行徳", "原木中山"
        ).normalized(),
        customPlatforms = mapOf(
            "大手町" to DirPlatforms("3番線", "4番線"),
            "日本橋" to DirPlatforms("3番線", "4番線"),
            "茅場町" to DirPlatforms("3番線", "4番線")
        ).normalizedKeys(),
        forwardExtras = setOf("津田沼", "東葉勝田台", "八千代緑が丘", "船橋").normalized(),
        backwardExtras = setOf("三鷹", "吉祥寺", "荻窪").normalized()
    )

    private val metroChiyodaSpec = LinearLineSpec(
        // forward = 綾瀬・北綾瀬方面, backward = 代々木上原方面
        stations = listOf(
            "代々木上原", "代々木公園", "明治神宮前", "表参道", "乃木坂", "赤坂", "国会議事堂前",
            "霞ケ関", "日比谷", "二重橋前", "大手町", "新御茶ノ水", "湯島", "根津", "千駄木",
            "西日暮里", "町屋", "北千住", "綾瀬", "北綾瀬"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "代々木公園", "明治神宮前", "表参道", "乃木坂", "赤坂", "二重橋前",
            "新御茶ノ水", "湯島", "根津", "千駄木", "西日暮里", "町屋", "北千住"
        ).normalized(),
        customPlatforms = mapOf(
            "国会議事堂前" to DirPlatforms("4番線", "3番線"),
            "日比谷" to DirPlatforms("4番線", "3番線"),
            "霞ケ関" to DirPlatforms("6番線", "5番線"),
            "大手町" to DirPlatforms("6番線", "5番線")
        ).normalizedKeys(),
        forwardExtras = setOf("松戸", "柏", "我孫子", "取手").normalized(),
        backwardExtras = setOf("向ヶ丘遊園", "成城学園前", "唐木田", "伊勢原", "本厚木", "海老名", "町田", "相模大野", "経堂").normalized()
    )

    private val metroYurakuchoSpec = LinearLineSpec(
        // forward = 新木場方面, backward = 和光市方面
        stations = listOf(
            "和光市", "地下鉄成増", "地下鉄赤塚", "平和台", "氷川台", "小竹向原", "千川", "要町",
            "池袋", "東池袋", "護国寺", "江戸川橋", "飯田橋", "市ケ谷", "麹町", "永田町",
            "桜田門", "有楽町", "銀座一丁目", "新富町", "月島", "豊洲", "辰巳", "新木場"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "地下鉄成増", "地下鉄赤塚", "平和台", "氷川台", "千川", "要町", "東池袋", "護国寺",
            "江戸川橋", "市ケ谷", "麹町", "永田町", "桜田門", "有楽町", "銀座一丁目", "新富町", "月島", "辰巳"
        ).normalized(),
        customPlatforms = mapOf(
            "池袋" to DirPlatforms("3番線", "4番線"),
            "飯田橋" to DirPlatforms("3番線", "4番線")
        ).normalizedKeys(),
        singlePlatformStations = mapOf("新木場" to "2番線").normalizedKeys(),
        backwardExtras = setOf(
            "志木", "川越市", "森林公園", "小川町", "石神井公園", "保谷", "清瀬", "所沢", "小手指", "飯能", "西武球場前"
        ).normalized()
    )

    private val metroHanzomonSpec = LinearLineSpec(
        // forward = 押上方面, backward = 渋谷方面
        stations = listOf(
            "渋谷", "表参道", "青山一丁目", "永田町", "半蔵門", "九段下", "神保町",
            "大手町", "三越前", "水天宮前", "清澄白河", "住吉", "錦糸町", "押上"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf("渋谷", "半蔵門", "神保町", "水天宮前", "住吉", "錦糸町").normalized(),
        customPlatforms = mapOf(
            "青山一丁目" to DirPlatforms("4番線", "3番線"),
            "永田町" to DirPlatforms("4番線", "3番線"),
            "九段下" to DirPlatforms("4番線", "3番線"),
            "三越前" to DirPlatforms("4番線", "3番線"),
            "表参道" to DirPlatforms("5番線", "4番線"),
            "大手町" to DirPlatforms("8番線", "7番線")
        ).normalizedKeys(),
        forwardExtras = setOf("久喜", "南栗橋", "東武動物公園", "北春日部", "北越谷", "曳舟", "北千住").normalized(),
        backwardExtras = setOf("中央林間", "長津田", "鷺沼", "溝の口", "二子玉川", "あざみ野", "青葉台").normalized()
    )

    private val metroNambokuSpec = LinearLineSpec(
        // forward = 赤羽岩淵方面, backward = 目黒方面
        stations = listOf(
            "目黒", "白金台", "白金高輪", "麻布十番", "六本木一丁目", "溜池山王", "永田町", "四ツ谷",
            "市ケ谷", "飯田橋", "後楽園", "東大前", "本駒込", "駒込", "西ケ原", "王子", "王子神谷", "志茂", "赤羽岩淵"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "白金台", "麻布十番", "六本木一丁目", "東大前", "本駒込", "駒込", "西ケ原", "王子", "王子神谷", "志茂"
        ).normalized(),
        customPlatforms = mapOf(
            "溜池山王" to DirPlatforms("3番線", "4番線"),
            "四ツ谷" to DirPlatforms("3番線", "4番線"),
            "市ケ谷" to DirPlatforms("3番線", "4番線"),
            "後楽園" to DirPlatforms("3番線", "4番線"),
            "永田町" to DirPlatforms("5番線", "6番線"),
            "飯田橋" to DirPlatforms("5番線", "6番線")
        ).normalizedKeys(),
        forwardExtras = setOf("浦和美園", "鳩ヶ谷").normalized(),
        backwardExtras = setOf("日吉", "武蔵小杉", "新横浜", "海老名", "湘南台", "西谷", "西高島平").normalized()
    )

    private val metroFukutoshinSpec = LinearLineSpec(
        // forward = 渋谷方面, backward = 和光市方面
        stations = listOf(
            "和光市", "地下鉄成増", "地下鉄赤塚", "平和台", "氷川台", "小竹向原", "千川", "要町",
            "池袋", "雑司が谷", "西早稲田", "東新宿", "新宿三丁目", "北参道", "明治神宮前", "渋谷"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "地下鉄成増", "地下鉄赤塚", "平和台", "氷川台", "雑司が谷", "西早稲田", "東新宿", "北参道"
        ).normalized(),
        customPlatforms = mapOf(
            "千川" to DirPlatforms("3番線", "4番線"),
            "要町" to DirPlatforms("3番線", "4番線"),
            "新宿三丁目" to DirPlatforms("3番線", "4番線"),
            "明治神宮前" to DirPlatforms("3番線", "4番線"),
            "池袋" to DirPlatforms("5番線", "6番線")
        ).normalizedKeys(),
        forwardExtras = setOf(
            "元町・中華街", "横浜", "菊名", "武蔵小杉", "日吉", "自由が丘", "新横浜", "海老名", "湘南台"
        ).normalized(),
        backwardExtras = setOf(
            "志木", "川越市", "森林公園", "小川町", "石神井公園", "保谷", "清瀬", "所沢", "小手指", "飯能", "西武球場前"
        ).normalized()
    )

    // =========================================================================
    // 4. 東京都交通局（都営地下鉄4線 + 日暮里・舎人ライナー）
    // =========================================================================
    private val toeiAsakusaSpec = LinearLineSpec(
        // forward = 押上方面, backward = 西馬込方面
        stations = listOf(
            "西馬込", "馬込", "中延", "戸越", "五反田", "高輪台", "泉岳寺", "三田", "大門", "新橋",
            "東銀座", "宝町", "日本橋", "人形町", "東日本橋", "浅草橋", "蔵前", "浅草", "本所吾妻橋", "押上"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "馬込", "中延", "戸越", "五反田", "高輪台", "三田", "大門", "新橋", "東銀座", "宝町",
            "日本橋", "人形町", "東日本橋", "浅草橋", "蔵前", "浅草", "本所吾妻橋"
        ).normalized(),
        forwardExtras = setOf(
            "青砥", "京成高砂", "成田空港", "京成成田", "印旛日本医大", "印西牧の原", "芝山千代田", "京成佐倉", "京成津田沼"
        ).normalized(),
        backwardExtras = setOf(
            "羽田空港", "羽田空港第1・第2ターミナル", "羽田空港第１・第２ターミナル", "品川", "京急蒲田",
            "京急川崎", "横浜", "金沢文庫", "浦賀", "京急久里浜", "三崎口", "逗子・葉山"
        ).normalized()
    )

    private val toeiMitaSpec = LinearLineSpec(
        // forward = 西高島平方面, backward = 目黒方面
        stations = listOf(
            "目黒", "白金台", "白金高輪", "三田", "芝公園", "御成門", "内幸町", "日比谷", "大手町",
            "神保町", "水道橋", "春日", "白山", "千石", "巣鴨", "西巣鴨", "新板橋", "板橋区役所前",
            "板橋本町", "本蓮沼", "志村坂上", "志村三丁目", "蓮根", "西台", "高島平", "新高島平", "西高島平"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "白金台", "芝公園", "御成門", "内幸町", "日比谷", "大手町", "神保町", "水道橋", "春日",
            "白山", "千石", "巣鴨", "西巣鴨", "新板橋", "板橋区役所前", "板橋本町", "本蓮沼",
            "志村坂上", "志村三丁目", "蓮根", "西台", "新高島平"
        ).normalized(),
        customPlatforms = mapOf(
            "三田" to DirPlatforms("4番線", "3番線")
        ).normalizedKeys(),
        backwardExtras = setOf("日吉", "武蔵小杉", "新横浜", "海老名", "湘南台", "西谷").normalized()
    )

    private val toeiShinjukuSpec = LinearLineSpec(
        // forward = 本八幡方面, backward = 新宿方面
        stations = listOf(
            "新宿", "新宿三丁目", "曙橋", "市ケ谷", "九段下", "神保町", "小川町", "岩本町", "馬喰横山",
            "浜町", "森下", "菊川", "住吉", "西大島", "大島", "東大島", "船堀", "一之江", "瑞江", "篠崎", "本八幡"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "新宿三丁目", "曙橋", "市ケ谷", "神保町", "小川町", "馬喰横山", "浜町", "森下",
            "菊川", "住吉", "西大島", "東大島", "船堀", "一之江", "瑞江", "篠崎"
        ).normalized(),
        customPlatforms = mapOf(
            "九段下" to DirPlatforms("6番線", "5番線")
        ).normalizedKeys(),
        backwardExtras = setOf("笹塚", "桜上水", "つつじヶ丘", "調布", "橋本", "京王多摩センター", "高尾山口", "京王八王子").normalized()
    )

    private val toeiOedoRadialSpec = LinearLineSpec(
        // forward = 光が丘方面, backward = 都庁前・六本木・大門方面
        stations = listOf(
            "都庁前", "西新宿五丁目", "中野坂上", "東中野", "中井", "落合南長崎",
            "新江古田", "練馬", "豊島園", "練馬春日町", "光が丘"
        ).normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf(
            "西新宿五丁目", "中野坂上", "東中野", "中井", "落合南長崎", "新江古田", "練馬", "豊島園", "練馬春日町"
        ).normalized(),
        backwardExtras = setOf("六本木", "大門", "両国", "清澄白河", "飯田橋", "春日", "汐留", "新宿").normalized()
    )

    private val oedoLoopOrder = listOf(
        "都庁前", "新宿", "代々木", "国立競技場", "青山一丁目", "六本木", "麻布十番", "赤羽橋",
        "大門", "汐留", "築地市場", "勝どき", "月島", "門前仲町", "清澄白河", "森下", "両国",
        "蔵前", "新御徒町", "上野御徒町", "本郷三丁目", "春日", "飯田橋", "牛込神楽坂",
        "牛込柳町", "若松河田", "東新宿", "新宿西口"
    ).normalizedList()

    // Pair(反時計回り=都庁前→新宿→六本木→大門→両国→飯田橋→都庁前, 時計回り=逆)
    private val oedoLoopCustomPlatforms: Map<String, DirPlatforms> = mapOf(
        "新宿" to DirPlatforms("6番線", "7番線"),
        "大門" to DirPlatforms("3番線", "4番線"),
        "森下" to DirPlatforms("3番線", "4番線"),
        "春日" to DirPlatforms("3番線", "4番線")
    ).normalizedKeys()

    private val oedoLoopStandardStations: Set<String> = setOf(
        "代々木", "国立競技場", "青山一丁目", "六本木", "麻布十番", "赤羽橋", "汐留", "築地市場",
        "勝どき", "月島", "門前仲町", "両国", "蔵前", "新御徒町", "上野御徒町", "本郷三丁目",
        "飯田橋", "牛込神楽坂", "牛込柳町", "若松河田", "東新宿", "新宿西口"
    ).normalized()

    private fun resolveToeiOedo(
        stationNorm: String,
        headNorm: String,
        fromNorm: String,
        toNorm: String,
        rawHeadsign: String
    ): String {
        val radial = resolveLinear(toeiOedoRadialSpec, stationNorm, headNorm, fromNorm, toNorm, rawHeadsign)
        if (radial.isNotEmpty()) return radial

        val custom = oedoLoopCustomPlatforms[stationNorm]
        if (custom == null && stationNorm !in oedoLoopStandardStations) return ""
        val plat = custom ?: DirPlatforms("1番線", "2番線")

        val n = oedoLoopOrder.size
        val sIdx = oedoLoopOrder.indexOf(stationNorm)
        if (sIdx < 0) return ""
        val isCcw: Boolean? = when {
            headNorm == "光が丘" || toNorm == "光が丘" -> {
                // 環状部から光が丘へは都庁前へ戻る方向（新宿西口〜飯田橋側なら反時計、新宿〜六本木側なら時計回り）
                if (sIdx >= 14) true else false
            }
            headNorm == "都庁前" || toNorm == "都庁前" -> {
                val cw = (0 - sIdx + n) % n
                val ccw = sIdx
                if (cw != ccw) cw < ccw else null
            }
            else -> {
                fun checkTarget(t: String): Boolean? {
                    val tIdx = oedoLoopOrder.indexOf(t)
                    if (tIdx < 0 || tIdx == sIdx) return null
                    val ccwDist = (tIdx - sIdx + n) % n
                    val cwDist = (sIdx - tIdx + n) % n
                    return if (ccwDist != cwDist) ccwDist < cwDist else null
                }
                headNorm.split("・", "/", " ").firstNotNullOfOrNull { checkTarget(normalizeName(it)) }
                    ?: checkTarget(toNorm)
            }
        }
        return when (isCcw) {
            true -> plat.forward
            false -> plat.backward
            null -> ""
        }
    }

    private val nipporiToneriSpec = LinearLineSpec(
        // forward = 見沼代親水公園方面, backward = 日暮里方面
        stations = listOf(
            "日暮里", "西日暮里", "赤土小学校前", "熊野前", "足立小台", "扇大橋", "高野",
            "江北", "西新井大師西", "谷在家", "舎人公園", "舎人", "見沼代親水公園"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "西日暮里", "赤土小学校前", "熊野前", "足立小台", "扇大橋", "高野",
            "江北", "西新井大師西", "谷在家", "舎人"
        ).normalized()
    )

    // =========================================================================
    // 5. 京王電鉄（高尾駅は一切扱わない）
    // =========================================================================
    private val keioMainSpec = LinearLineSpec(
        // forward = 下り（京王八王子・橋本・高尾山口方面）, backward = 上り（新宿方面）
        stations = listOf(
            "新宿", "新線新宿", "初台", "幡ヶ谷", "笹塚", "代田橋", "明大前", "下高井戸", "桜上水",
            "上北沢", "八幡山", "芦花公園", "千歳烏山", "仙川", "つつじヶ丘", "柴崎", "国領", "布田",
            "調布", "西調布", "飛田給", "武蔵野台", "多磨霊園", "東府中", "府中", "分倍河原", "中河原",
            "聖蹟桜ヶ丘", "百草園", "高幡不動", "南平", "平山城址公園", "長沼", "北野", "京王八王子"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "初台", "幡ヶ谷", "代田橋", "明大前", "下高井戸", "上北沢", "芦花公園", "千歳烏山", "仙川",
            "柴崎", "国領", "布田", "西調布", "武蔵野台", "多磨霊園", "分倍河原", "中河原",
            "聖蹟桜ヶ丘", "百草園", "南平", "平山城址公園", "長沼"
        ).normalized(),
        forwardExtras = setOf(
            "橋本", "京王多摩センター", "若葉台", "南大沢", "高尾山口", "高尾", "多摩動物公園", "府中競馬正門前"
        ).normalized(),
        backwardExtras = setOf("本八幡", "大島", "瑞江", "岩本町", "篠崎").normalized()
    )

    private val keioSagamiharaSpec = LinearLineSpec(
        // forward = 下り（橋本方面）, backward = 上り（調布・新宿方面）
        stations = listOf(
            "調布", "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台",
            "京王永山", "京王多摩センター", "京王堀之内", "南大沢", "多摩境", "橋本"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城",
            "京王永山", "京王多摩センター", "京王堀之内", "南大沢", "多摩境"
        ).normalized(),
        backwardExtras = setOf("新宿", "新線新宿", "笹塚", "桜上水", "つつじヶ丘", "本八幡", "大島", "瑞江", "岩本町").normalized()
    )

    private val keioInokashiraSpec = LinearLineSpec(
        // forward = 下り（吉祥寺方面）, backward = 上り（渋谷方面）
        stations = listOf(
            "渋谷", "神泉", "駒場東大前", "池ノ上", "下北沢", "新代田", "東松原", "明大前",
            "永福町", "西永福", "浜田山", "高井戸", "富士見ヶ丘", "久我山", "三鷹台", "井の頭公園", "吉祥寺"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "神泉", "駒場東大前", "池ノ上", "下北沢", "新代田", "東松原", "明大前",
            "西永福", "浜田山", "高井戸", "富士見ヶ丘", "久我山", "三鷹台", "井の頭公園"
        ).normalized()
    )

    // =========================================================================
    // 6. 小田急電鉄
    // =========================================================================
    private val odakyuOdawaraSpec = LinearLineSpec(
        // forward = 下り（小田原・片瀬江ノ島・唐木田方面）, backward = 上り（新宿方面）
        stations = listOf(
            "新宿", "南新宿", "参宮橋", "代々木八幡", "代々木上原", "東北沢", "下北沢", "世田谷代田",
            "梅ヶ丘", "豪徳寺", "経堂", "千歳船橋", "祖師ヶ谷大蔵", "成城学園前", "喜多見", "狛江",
            "和泉多摩川", "登戸", "向ヶ丘遊園", "生田", "読売ランド前", "百合ヶ丘", "新百合ヶ丘", "柿生",
            "鶴川", "玉川学園前", "町田", "相模大野", "小田急相模原", "相武台前", "座間", "海老名",
            "厚木", "本厚木", "愛甲石田", "伊勢原", "鶴巻温泉", "東海大学前", "秦野", "渋沢",
            "新松田", "開成", "栢山", "富水", "螢田", "足柄", "小田原"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "南新宿", "参宮橋", "代々木八幡", "東北沢", "世田谷代田", "梅ヶ丘", "豪徳寺",
            "千歳船橋", "祖師ヶ谷大蔵", "喜多見", "狛江", "和泉多摩川", "生田", "読売ランド前",
            "百合ヶ丘", "柿生", "鶴川", "玉川学園前", "小田急相模原", "座間", "厚木",
            "愛甲石田", "鶴巻温泉", "東海大学前", "渋沢", "開成", "栢山", "富水", "螢田"
        ).normalized(),
        forwardExtras = setOf("唐木田", "小田急多摩センター", "藤沢", "片瀬江ノ島", "大和", "箱根湯本", "御殿場").normalized(),
        backwardExtras = setOf("綾瀬", "北綾瀬", "我孫子", "柏", "取手", "松戸", "北千住", "霞ケ関").normalized()
    )

    private val odakyuEnoshimaSpec = LinearLineSpec(
        // forward = 下り（藤沢・片瀬江ノ島方面）, backward = 上り（相模大野・新宿方面）
        stations = listOf(
            "相模大野", "東林間", "中央林間", "南林間", "鶴間", "大和", "桜ヶ丘", "高座渋谷",
            "長後", "湘南台", "六会日大前", "善行", "藤沢本町", "藤沢", "本鵠沼", "鵠沼海岸", "片瀬江ノ島"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "東林間", "中央林間", "南林間", "鶴間", "桜ヶ丘", "高座渋谷", "湘南台",
            "六会日大前", "善行", "藤沢本町", "本鵠沼", "鵠沼海岸"
        ).normalized(),
        backwardExtras = setOf("新宿", "町田", "新百合ヶ丘", "登戸", "成城学園前", "代々木上原").normalized()
    )

    private val odakyuTamaSpec = LinearLineSpec(
        // forward = 下り（唐木田方面）, backward = 上り（新百合ヶ丘・新宿方面）
        stations = listOf(
            "新百合ヶ丘", "五月台", "栗平", "黒川", "はるひ野", "小田急永山", "小田急多摩センター", "唐木田"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "五月台", "栗平", "黒川", "はるひ野", "小田急永山", "小田急多摩センター"
        ).normalized(),
        backwardExtras = setOf("新宿", "経堂", "成城学園前", "代々木上原", "綾瀬", "我孫子", "柏", "取手").normalized()
    )

    // =========================================================================
    // 7. 東急電鉄
    // =========================================================================
    private val tokyuToyokoSpec = LinearLineSpec(
        // forward = 下り（横浜・元町中華街方面）, backward = 上り（渋谷・池袋方面）
        stations = listOf(
            "渋谷", "代官山", "中目黒", "祐天寺", "学芸大学", "都立大学", "自由が丘", "田園調布",
            "多摩川", "新丸子", "武蔵小杉", "元住吉", "日吉", "綱島", "大倉山", "菊名",
            "妙蓮寺", "白楽", "東白楽", "反町", "横浜"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "代官山", "祐天寺", "学芸大学", "都立大学", "綱島", "大倉山", "妙蓮寺", "白楽", "東白楽", "反町", "横浜"
        ).normalized(),
        customPlatforms = mapOf(
            "中目黒" to DirPlatforms("1番線", "4番線"),
            "田園調布" to DirPlatforms("1番線", "4番線"),
            "多摩川" to DirPlatforms("1番線", "4番線"),
            "新丸子" to DirPlatforms("1番線", "4番線"),
            "武蔵小杉" to DirPlatforms("1番線", "4番線"),
            "日吉" to DirPlatforms("1番線", "4番線")
        ).normalizedKeys(),
        forwardExtras = setOf("元町・中華街", "みなとみらい", "新横浜", "海老名", "湘南台", "西谷", "二俣川").normalized(),
        backwardExtras = setOf(
            "新宿三丁目", "池袋", "和光市", "志木", "川越市", "森林公園", "小川町",
            "石神井公園", "保谷", "清瀬", "所沢", "小手指", "飯能", "西武球場前"
        ).normalized()
    )

    private val tokyuMeguroSpec = LinearLineSpec(
        // forward = 下り（日吉・新横浜方面）, backward = 上り（目黒方面）
        stations = listOf(
            "目黒", "不動前", "武蔵小山", "西小山", "洗足", "大岡山", "奥沢",
            "田園調布", "多摩川", "新丸子", "武蔵小杉", "元住吉", "日吉"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("不動前", "西小山", "洗足").normalized(),
        customPlatforms = mapOf(
            "大岡山" to DirPlatforms("1番線", "4番線"),
            "田園調布" to DirPlatforms("2番線", "3番線"),
            "多摩川" to DirPlatforms("2番線", "3番線"),
            "新丸子" to DirPlatforms("2番線", "3番線"),
            "武蔵小杉" to DirPlatforms("2番線", "3番線"),
            "日吉" to DirPlatforms("2番線", "3番線")
        ).normalizedKeys(),
        forwardExtras = setOf("新横浜", "海老名", "湘南台", "西谷", "二俣川", "新綱島").normalized(),
        backwardExtras = setOf("赤羽岩淵", "浦和美園", "鳩ヶ谷", "西高島平", "高島平", "白金高輪", "王子神谷").normalized()
    )

    private val tokyuShinYokohamaSpec = LinearLineSpec(
        stations = listOf("日吉", "新綱島", "新横浜").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("新綱島").normalized(),
        forwardExtras = setOf("海老名", "湘南台", "西谷", "二俣川").normalized(),
        backwardExtras = setOf("渋谷", "目黒", "池袋", "和光市", "浦和美園", "西高島平", "赤羽岩淵", "川越市").normalized()
    )

    private val tokyuDenEnToshiSpec = LinearLineSpec(
        // forward = 下り（中央林間方面）, backward = 上り（渋谷・押上方面）
        stations = listOf(
            "渋谷", "池尻大橋", "三軒茶屋", "駒沢大学", "桜新町", "用賀", "二子玉川", "二子新地",
            "高津", "溝の口", "梶が谷", "宮崎台", "宮前平", "鷺沼", "たまプラーザ", "あざみ野",
            "江田", "市が尾", "藤が丘", "青葉台", "田奈", "長津田", "つくし野", "すずかけ台",
            "南町田グランベリーパーク", "つきみ野", "中央林間"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "渋谷", "池尻大橋", "三軒茶屋", "駒沢大学", "桜新町", "用賀", "宮崎台", "宮前平",
            "たまプラーザ", "あざみ野", "市が尾", "青葉台", "田奈", "つくし野", "すずかけ台",
            "南町田グランベリーパーク", "つきみ野"
        ).normalized(),
        customPlatforms = mapOf(
            "二子玉川" to DirPlatforms("1番線", "4番線"),
            "二子新地" to DirPlatforms("1番線", "4番線"),
            "高津" to DirPlatforms("1番線", "4番線"),
            "溝の口" to DirPlatforms("1番線", "4番線")
        ).normalizedKeys(),
        backwardExtras = setOf("押上", "清澄白河", "半蔵門", "久喜", "南栗橋", "東武動物公園", "北越谷", "大井町").normalized()
    )

    private val tokyuOimachiSpec = LinearLineSpec(
        // forward = 下り（二子玉川・溝の口方面）, backward = 上り（大井町方面）
        stations = listOf(
            "大井町", "下神明", "戸越公園", "中延", "荏原町", "旗の台", "北千束", "大岡山", "緑が丘",
            "自由が丘", "九品仏", "尾山台", "等々力", "上野毛", "二子玉川", "二子新地", "高津", "溝の口"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "下神明", "戸越公園", "中延", "荏原町", "北千束", "緑が丘", "自由が丘",
            "九品仏", "尾山台", "等々力", "上野毛"
        ).normalized(),
        customPlatforms = mapOf(
            "大岡山" to DirPlatforms("2番線", "3番線"),
            "二子玉川" to DirPlatforms("2番線", "3番線")
        ).normalizedKeys(),
        singlePlatformStations = mapOf("溝の口" to "3番線").normalizedKeys(),
        forwardExtras = setOf("鷺沼", "長津田", "中央林間").normalized()
    )

    private val tokyuIkegamiSpec = LinearLineSpec(
        stations = listOf(
            "五反田", "大崎広小路", "戸越銀座", "荏原中延", "旗の台", "長原", "洗足池",
            "石川台", "雪が谷大塚", "御嶽山", "久が原", "千鳥町", "池上", "蓮沼", "蒲田"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "大崎広小路", "戸越銀座", "荏原中延", "旗の台", "長原", "洗足池",
            "石川台", "雪が谷大塚", "御嶽山", "久が原", "千鳥町", "池上", "蓮沼"
        ).normalized()
    )

    private val tokyuTamagawaSpec = LinearLineSpec(
        stations = listOf("多摩川", "沼部", "鵜の木", "下丸子", "武蔵新田", "矢口渡", "蒲田").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("沼部", "鵜の木", "下丸子", "武蔵新田", "矢口渡").normalized()
    )

    private val tokyuKodomonokuniSpec = LinearLineSpec(
        stations = listOf("長津田", "恩田", "こどもの国").normalizedList(),
        defaultForward = "2番線",
        defaultBackward = "1番線",
        fixedStandardStations = setOf("恩田").normalized(),
        singlePlatformStations = mapOf("長津田" to "7番線", "こどもの国" to "1番線").normalizedKeys()
    )

    // =========================================================================
    // 8. 京急電鉄
    // =========================================================================
    private val keikyuMainSpec = LinearLineSpec(
        // forward = 下り（横浜・浦賀方面）, backward = 上り（品川・泉岳寺方面）
        stations = listOf(
            "泉岳寺", "品川", "北品川", "新馬場", "青物横丁", "鮫洲", "立会川", "大森海岸", "平和島",
            "大森町", "梅屋敷", "京急蒲田", "雑色", "六郷土手", "京急川崎", "八丁畷", "鶴見市場",
            "京急鶴見", "花月総持寺", "生麦", "京急新子安", "子安", "神奈川新町", "京急東神奈川",
            "神奈川", "横浜", "戸部", "日ノ出町", "黄金町", "南太田", "井土ヶ谷", "弘明寺", "上大岡",
            "屏風浦", "杉田", "京急富岡", "能見台", "金沢文庫", "金沢八景", "追浜", "京急田浦",
            "安針塚", "逸見", "汐入", "横須賀中央", "県立大学", "堀ノ内", "京急大津", "馬堀海岸", "浦賀"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "北品川", "新馬場", "青物横丁", "鮫洲", "立会川", "大森海岸", "大森町", "梅屋敷",
            "雑色", "六郷土手", "八丁畷", "鶴見市場", "京急鶴見", "花月総持寺", "京急新子安",
            "京急東神奈川", "神奈川", "横浜", "戸部", "日ノ出町", "黄金町", "南太田", "井土ヶ谷",
            "弘明寺", "屏風浦", "杉田", "京急富岡", "能見台", "追浜", "京急田浦", "安針塚",
            "逸見", "汐入", "横須賀中央", "県立大学", "京急大津", "馬堀海岸"
        ).normalized(),
        forwardExtras = setOf(
            "三崎口", "京急久里浜", "三浦海岸", "逗子・葉山", "羽田空港", "羽田空港第1・第2ターミナル", "羽田空港第１・第２ターミナル"
        ).normalized(),
        backwardExtras = setOf(
            "押上", "青砥", "京成高砂", "成田空港", "印旛日本医大", "印西牧の原", "浅草橋", "西馬込", "京成成田", "京成佐倉"
        ).normalized()
    )

    private val keikyuAirportSpec = LinearLineSpec(
        stations = listOf(
            "京急蒲田", "糀谷", "大鳥居", "穴守稲荷", "天空橋", "羽田空港第3ターミナル", "羽田空港第１・第２ターミナル"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("糀谷", "大鳥居", "穴守稲荷", "天空橋", "羽田空港第3ターミナル", "羽田空港第３ターミナル").normalized(),
        forwardExtras = setOf("羽田空港", "羽田空港第1・第2ターミナル", "羽田空港第１・第２ターミナル").normalized(),
        backwardExtras = setOf(
            "品川", "泉岳寺", "押上", "青砥", "京成高砂", "成田空港", "印旛日本医大",
            "横浜", "逗子・葉山", "金沢文庫", "浦賀", "三崎口", "京急川崎"
        ).normalized()
    )

    private val keikyuDaishiSpec = LinearLineSpec(
        stations = listOf("京急川崎", "港町", "鈴木町", "川崎大師", "東門前", "大師橋", "小島新田").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("港町", "鈴木町", "川崎大師", "東門前", "大師橋").normalized()
    )

    private val keikyuZushiSpec = LinearLineSpec(
        stations = listOf("金沢八景", "六浦", "神武寺", "逗子・葉山").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("六浦", "神武寺").normalized(),
        backwardExtras = setOf("横浜", "品川", "泉岳寺", "羽田空港", "羽田空港第1・第2ターミナル", "羽田空港第１・第２ターミナル", "金沢文庫").normalized()
    )

    private val keikyuKurihamaSpec = LinearLineSpec(
        stations = listOf(
            "堀ノ内", "新大津", "北久里浜", "京急久里浜", "YRP野比", "京急長沢", "津久井浜", "三浦海岸", "三崎口"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("新大津", "北久里浜", "YRP野比", "ＹＲＰ野比", "京急長沢", "津久井浜", "三浦海岸").normalized(),
        backwardExtras = setOf("横浜", "品川", "泉岳寺", "押上", "青砥", "京成高砂", "成田空港", "金沢文庫").normalized()
    )

    // =========================================================================
    // 9. 西武鉄道
    // =========================================================================
    private val seibuIkebukuroSpec = LinearLineSpec(
        // forward = 下り（所沢・飯能方面）, backward = 上り（池袋方面）
        stations = listOf(
            "池袋", "椎名町", "東長崎", "江古田", "桜台", "練馬", "中村橋", "富士見台", "練馬高野台",
            "石神井公園", "大泉学園", "保谷", "ひばりヶ丘", "東久留米", "清瀬", "秋津", "所沢",
            "西所沢", "小手指", "狭山ヶ丘", "武蔵藤沢", "稲荷山公園", "入間市", "仏子", "元加治", "飯能"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "椎名町", "江古田", "桜台", "中村橋", "富士見台", "練馬高野台", "大泉学園",
            "東久留米", "秋津", "狭山ヶ丘", "武蔵藤沢", "稲荷山公園", "元加治"
        ).normalized(),
        forwardExtras = setOf("西武秩父", "西武球場前", "豊島園", "吾野").normalized(),
        backwardExtras = setOf("新木場", "渋谷", "元町・中華街", "横浜", "菊名", "武蔵小杉", "小竹向原").normalized()
    )

    private val seibuShinjukuSpec = LinearLineSpec(
        // forward = 下り（所沢・本川越・拝島方面）, backward = 上り（西武新宿方面）
        stations = listOf(
            "西武新宿", "高田馬場", "下落合", "中井", "新井薬師前", "沼袋", "野方", "都立家政",
            "鷺ノ宮", "下井草", "井荻", "上井草", "上石神井", "武蔵関", "東伏見", "西武柳沢",
            "田無", "花小金井", "小平", "久米川", "東村山", "所沢", "航空公園", "新所沢",
            "入曽", "狭山市", "新狭山", "南大塚", "本川越"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "下落合", "中井", "新井薬師前", "沼袋", "野方", "都立家政", "下井草", "井荻",
            "上井草", "武蔵関", "西武柳沢", "花小金井", "久米川", "航空公園", "入曽", "狭山市", "新狭山", "南大塚"
        ).normalized(),
        forwardExtras = setOf("拝島", "玉川上水", "西武遊園地", "多摩湖", "西武園").normalized()
    )

    private val seibuHaijimaSpec = LinearLineSpec(
        stations = listOf("小平", "萩山", "小川", "東大和市", "玉川上水", "武蔵砂川", "西武立川", "拝島").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("東大和市", "武蔵砂川", "西武立川").normalized(),
        backwardExtras = setOf("西武新宿", "高田馬場", "田無", "上石神井").normalized()
    )

    private val seibuYurakuchoSpec = LinearLineSpec(
        stations = listOf("練馬", "新桜台", "小竹向原").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("新桜台").normalized(),
        forwardExtras = setOf("新木場", "渋谷", "元町・中華街", "横浜", "武蔵小杉", "池袋").normalized(),
        backwardExtras = setOf("石神井公園", "保谷", "清瀬", "所沢", "小手指", "飯能").normalized()
    )

    private val seibuKokubunjiSpec = LinearLineSpec(
        stations = listOf("国分寺", "恋ヶ窪", "鷹の台", "小川", "東村山").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("恋ヶ窪").normalized(),
        singlePlatformStations = mapOf("国分寺" to "5番線", "鷹の台" to "1番線").normalizedKeys(),
        forwardExtras = setOf("本川越", "新所沢", "所沢", "西武園").normalized()
    )

    private val seibuTamakoSpec = LinearLineSpec(
        stations = listOf("国分寺", "一橋学園", "青梅街道", "萩山", "八坂", "武蔵大和", "多摩湖").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("一橋学園").normalized(),
        singlePlatformStations = mapOf(
            "国分寺" to "7番線",
            "青梅街道" to "1番線",
            "八坂" to "1番線",
            "武蔵大和" to "1番線"
        ).normalizedKeys()
    )

    private val seibuTamagawaSpec = LinearLineSpec(
        stations = listOf("武蔵境", "新小金井", "多磨", "白糸台", "競艇場前", "是政").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("新小金井", "多磨", "白糸台").normalized(),
        singlePlatformStations = mapOf("競艇場前" to "1番線", "是政" to "1番線").normalizedKeys()
    )

    // =========================================================================
    // 10. 東武鉄道
    // =========================================================================
    private val tobuTojoSpec = LinearLineSpec(
        // forward = 下り（川越・小川町・寄居方面）, backward = 上り（池袋方面）
        stations = listOf(
            "池袋", "北池袋", "下板橋", "大山", "中板橋", "ときわ台", "上板橋", "東武練馬", "下赤塚",
            "成増", "和光市", "朝霞", "朝霞台", "志木", "柳瀬川", "みずほ台", "鶴瀬", "ふじみ野",
            "上福岡", "新河岸", "川越", "川越市", "霞ヶ関", "鶴ヶ島", "若葉", "坂戸", "北坂戸",
            "高坂", "東松山", "森林公園", "つきのわ", "武蔵嵐山", "小川町", "東武竹沢", "みなみ寄居",
            "男衾", "鉢形", "玉淀", "寄居"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "北池袋", "下板橋", "大山", "ときわ台", "東武練馬", "下赤塚", "柳瀬川", "みずほ台",
            "鶴瀬", "上福岡", "新河岸", "川越", "霞ヶ関", "鶴ヶ島", "若葉", "北坂戸",
            "高坂", "東松山", "つきのわ", "武蔵嵐山", "東武竹沢", "男衾"
        ).normalized(),
        singlePlatformStations = mapOf(
            "みなみ寄居" to "1番線",
            "鉢形" to "1番線",
            "玉淀" to "1番線"
        ).normalizedKeys(),
        backwardExtras = setOf("新木場", "渋谷", "元町・中華街", "横浜", "武蔵小杉", "湘南台", "海老名", "新横浜").normalized()
    )

    private val tobuOgoseSpec = LinearLineSpec(
        stations = listOf("坂戸", "一本松", "西大家", "川角", "武州長瀬", "東毛呂", "武州唐沢", "越生").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("武州長瀬", "東毛呂").normalized(),
        singlePlatformStations = mapOf(
            "一本松" to "1番線",
            "西大家" to "1番線",
            "川角" to "1番線",
            "武州唐沢" to "1番線",
            "越生" to "1番線"
        ).normalizedKeys()
    )

    private val tobuSkytreeSpec = LinearLineSpec(
        // forward = 下り（春日部・東武動物公園方面）, backward = 上り（北千住・浅草方面）
        stations = listOf(
            "浅草", "とうきょうスカイツリー", "押上", "曳舟", "東向島", "鐘ヶ淵", "堀切", "牛田",
            "北千住", "小菅", "五反野", "梅島", "西新井", "竹ノ塚", "谷塚", "草加", "獨協大学前",
            "新田", "蒲生", "新越谷", "越谷", "北越谷", "大袋", "せんげん台", "武里", "一ノ割",
            "春日部", "北春日部", "姫宮", "東武動物公園"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "東向島", "堀切", "牛田", "小菅", "五反野", "梅島", "谷塚",
            "獨協大学前", "新田", "蒲生", "大袋", "武里", "一ノ割", "姫宮"
        ).normalized(),
        forwardExtras = setOf("久喜", "館林", "太田", "南栗橋", "東武日光", "鬼怒川温泉", "新栃木", "赤城", "伊勢崎").normalized(),
        backwardExtras = setOf("中目黒", "恵比寿", "霞ケ関", "渋谷", "中央林間", "長津田", "清澄白河", "半蔵門").normalized()
    )

    private val tobuUrbanParkSpec = LinearLineSpec(
        // forward = 下り（柏・船橋方面）, backward = 上り（大宮方面）
        stations = listOf(
            "大宮", "北大宮", "大宮公園", "大和田", "七里", "岩槻", "東岩槻", "豊春", "八木崎",
            "春日部", "藤の牛島", "南桜井", "川間", "七光台", "清水公園", "愛宕", "野田市", "梅郷",
            "運河", "江戸川台", "初石", "流山おおたかの森", "豊四季", "柏", "新柏", "増尾", "逆井",
            "高柳", "六実", "新鎌ヶ谷", "鎌ヶ谷", "馬込沢", "塚田", "新船橋", "船橋"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "北大宮", "大宮公園", "大和田", "七里", "東岩槻", "豊春", "八木崎", "藤の牛島",
            "南桜井", "川間", "清水公園", "愛宕", "梅郷", "江戸川台", "初石",
            "流山おおたかの森", "豊四季", "新柏", "増尾", "逆井", "鎌ヶ谷", "馬込沢", "塚田", "新船橋"
        ).normalized()
    )

    private val tobuKameidoSpec = LinearLineSpec(
        stations = listOf("曳舟", "小村井", "東あずま", "亀戸水神", "亀戸").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf("小村井", "東あずま", "亀戸水神").normalized()
    )

    private val tobuDaishiSpec = LinearLineSpec(
        stations = listOf("西新井", "大師前").normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "1番線",
        fixedStandardStations = emptySet(),
        singlePlatformStations = mapOf("大師前" to "1番線").normalizedKeys()
    )

    // =========================================================================
    // 11. つくばエクスプレス
    // =========================================================================
    private val tsukubaExpressSpec = LinearLineSpec(
        // forward = 下り（つくば方面）, backward = 上り（秋葉原方面）
        stations = listOf(
            "秋葉原", "新御徒町", "浅草", "南千住", "北千住", "青井", "六町", "八潮", "三郷中央",
            "南流山", "流山セントラルパーク", "流山おおたかの森", "柏の葉キャンパス", "柏たなか",
            "守谷", "みらい平", "みどりの", "万博記念公園", "研究学園", "つくば"
        ).normalizedList(),
        defaultForward = "1番線",
        defaultBackward = "2番線",
        fixedStandardStations = setOf(
            "新御徒町", "浅草", "南千住", "北千住", "青井", "六町", "三郷中央", "南流山",
            "流山セントラルパーク", "柏の葉キャンパス", "柏たなか", "みらい平", "みどりの",
            "万博記念公園", "研究学園"
        ).normalized()
    )

    /**
     * 路線名と駅名・行先から確定番線を返す。該当なしまたは複数番線変動駅は空文字 "" を返す。
     * ※ 高尾駅は呼び出し元（PlatformAndCarResolver）で TakaoPlatformDoorResolver へ先に分岐済み。
     */
    fun resolve(
        stationName: String,
        lineName: String,
        headsign: String,
        fromName: String = "",
        toName: String = ""
    ): String {
        val stNorm = normalizeName(stationName)
        if (stNorm.isEmpty() || stNorm == "高尾") return ""
        val headNorm = normalizeName(headsign)
        val fromNorm = normalizeName(fromName)
        val toNorm = normalizeName(toName)
        val ln = lineName.trim()
        if (ln.isEmpty()) return ""

        return when {
            // --- JR東日本 ---
            ln.contains("山手") -> resolveYamanote(stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京浜東北") || ln.contains("根岸") -> resolveLinear(keihinTohokuSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("中央・総武") || ln.contains("中央総武") || ln.contains("総武各駅") || ln.contains("総武線各駅") ->
                resolveLinear(chuoSobuLocalSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            (ln.contains("中央線快速") || ln.contains("中央快速") || ln.contains("中央特快") || ln.contains("中央本線")) && !ln.contains("総武") ->
                resolveLinear(chuoRapidExtraSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("青梅") -> resolveLinear(omeLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("五日市") -> resolveLinear(itsukaichiLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("南武") && !ln.contains("支線") -> resolveLinear(nambuLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("横浜線") -> resolveLinear(yokohamaLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("武蔵野") -> resolveLinear(musashinoLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("埼京") -> resolveLinear(saikyoLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("横須賀") -> resolveLinear(yokosukaLineSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("東海道") -> resolveLinear(jrCentralTokaidoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 東京メトロ ---
            ln.contains("銀座線") -> resolveLinear(metroGinzaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("丸ノ内線支線") || ln.contains("方南町支") ->
                resolveLinear(metroMarunouchiBranchSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("丸ノ内") -> {
                resolveLinear(metroMarunouchiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
                    .ifEmpty { resolveLinear(metroMarunouchiBranchSpec, stNorm, headNorm, fromNorm, toNorm, headsign) }
            }
            ln.contains("日比谷") -> resolveLinear(metroHibiyaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("東西線") -> resolveLinear(metroTozaiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("千代田") -> resolveLinear(metroChiyodaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("有楽町線") && !ln.contains("西武") -> resolveLinear(metroYurakuchoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("半蔵門") -> resolveLinear(metroHanzomonSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("南北線") -> resolveLinear(metroNambokuSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("副都心") -> resolveLinear(metroFukutoshinSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 東京都交通局 ---
            ln.contains("浅草線") -> resolveLinear(toeiAsakusaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("三田線") -> resolveLinear(toeiMitaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("都営新宿") -> resolveLinear(toeiShinjukuSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("大江戸") -> resolveToeiOedo(stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("日暮里・舎人") || ln.contains("舎人ライナー") ->
                resolveLinear(nipporiToneriSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 京王電鉄 ---
            ln.contains("井の頭") -> resolveLinear(keioInokashiraSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("相模原線") -> resolveLinear(keioSagamiharaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京王線") || ln.contains("京王新線") || ln.contains("高尾線") ->
                resolveLinear(keioMainSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 小田急電鉄 ---
            ln.contains("小田原線") -> resolveLinear(odakyuOdawaraSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("江ノ島線") -> resolveLinear(odakyuEnoshimaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("多摩線") -> resolveLinear(odakyuTamaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 東急電鉄 ---
            ln.contains("東横線") -> resolveLinear(tokyuToyokoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("目黒線") -> resolveLinear(tokyuMeguroSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("東急新横浜") -> resolveLinear(tokyuShinYokohamaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("田園都市") -> resolveLinear(tokyuDenEnToshiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("大井町線") -> resolveLinear(tokyuOimachiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("池上線") -> resolveLinear(tokyuIkegamiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("東急多摩川") -> resolveLinear(tokyuTamagawaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("こどもの国") -> resolveLinear(tokyuKodomonokuniSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 京急電鉄 ---
            ln.contains("京急本線") -> resolveLinear(keikyuMainSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京急空港") -> resolveLinear(keikyuAirportSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京急大師") -> resolveLinear(keikyuDaishiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京急逗子") -> resolveLinear(keikyuZushiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("京急久里浜") -> resolveLinear(keikyuKurihamaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 西武鉄道 ---
            ln.contains("西武有楽町") -> resolveLinear(seibuYurakuchoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("池袋線") -> resolveLinear(seibuIkebukuroSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("拝島線") -> resolveLinear(seibuHaijimaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("国分寺線") -> resolveLinear(seibuKokubunjiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("多摩湖線") -> resolveLinear(seibuTamakoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("多摩川線") && !ln.contains("東急") -> resolveLinear(seibuTamagawaSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("新宿線") && !ln.contains("都営") -> resolveLinear(seibuShinjukuSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- 東武鉄道 ---
            ln.contains("東上線") -> resolveLinear(tobuTojoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("越生線") -> resolveLinear(tobuOgoseSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("スカイツリー") || ln.contains("伊勢崎") ->
                resolveLinear(tobuSkytreeSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("アーバンパー") || ln.contains("野田線") ->
                resolveLinear(tobuUrbanParkSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("亀戸線") -> resolveLinear(tobuKameidoSpec, stNorm, headNorm, fromNorm, toNorm, headsign)
            ln.contains("大師線") && !ln.contains("京急") -> resolveLinear(tobuDaishiSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            // --- つくばエクスプレス ---
            ln.contains("つくばエクスプレス") || ln.contains("つくばエ") ->
                resolveLinear(tsukubaExpressSpec, stNorm, headNorm, fromNorm, toNorm, headsign)

            else -> ""
        }
    }
}
