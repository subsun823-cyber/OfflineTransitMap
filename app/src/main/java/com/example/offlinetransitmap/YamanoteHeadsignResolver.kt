package com.example.offlinetransitmap

/**
 * JR山手線の環状運転における「〇〇・〇〇方面」行先表示リゾルバ。
 *
 * GTFS / ODPT の山手線データは入出庫拠点である「大崎」を終点（headsign="大崎"）として
 * 1周分のトリップを収録しているため、そのまま表示すると全駅で「大崎行き」になってしまう。
 * 本リゾルバは現在の駅名と次停車駅（または列車番号・内回り/外回り表記）から
 * 外回り（時計回り）／内回り（反時計回り）を厳密判定し、JR東日本公式の駅発車標・E235系LCDと同じ
 * 「渋谷・新宿方面」「池袋・上野方面」等の2駅方面表記へ変換する。
 *
 * なお、深夜帯の「池袋」止まり・「品川」止まりなど大崎以外の実終点列車は元の行先をそのまま維持する。
 */
object YamanoteHeadsignResolver {

    // 外回り（時計回り）順の30駅
    private val ringOrder: List<String> = listOf(
        "大崎", "五反田", "目黒", "恵比寿", "渋谷", "原宿", "代々木", "新宿", "新大久保", "高田馬場",
        "目白", "池袋", "大塚", "巣鴨", "駒込", "田端", "西日暮里", "日暮里", "鶯谷", "上野",
        "御徒町", "秋葉原", "神田", "東京", "有楽町", "新橋", "浜松町", "田町", "高輪ゲートウェイ", "品川"
    )

    private val ringIndexByName: Map<String, Int> = ringOrder.withIndex().associate { (i, name) -> name to i }

    private val hubHiragana: Map<String, String> = mapOf(
        "渋谷" to "しぶや",
        "新宿" to "しんじゅく",
        "池袋" to "いけぶくろ",
        "上野" to "うえの",
        "東京" to "とうきょう",
        "品川" to "しながわ",
        "大崎" to "おおさき"
    )

    private val hubRomaji: Map<String, String> = mapOf(
        "渋谷" to "Shibuya",
        "新宿" to "Shinjuku",
        "池袋" to "Ikebukuro",
        "上野" to "Ueno",
        "東京" to "Tokyo",
        "品川" to "Shinagawa",
        "大崎" to "Osaki"
    )

    fun isYamanoteLine(lineName: String, routeId: String = ""): Boolean {
        if (lineName.contains("山手")) return true
        if (routeId == "JR_42") return true
        return routeId.contains("Yamanote", ignoreCase = true)
    }

    private fun normalizeStation(name: String): String {
        return name.trim()
            .removeSuffix("駅")
            .replace("　", "")
            .replace(" ", "")
            .substringBefore("(")
            .substringBefore("（")
            .trim()
    }

    /**
     * 山手線の GTFS 上のダミー終点（大崎）や汎用表記かどうかを判定。
     * 深夜帯の「池袋」「品川」止まりなどは false を返し、元の終点表示を維持する。
     */
    fun shouldRewriteToLoopAspect(rawHeadsign: String): Boolean {
        val clean = rawHeadsign.trim()
            .removeSuffix("行き")
            .removeSuffix("行")
            .removeSuffix("ゆき")
            .removeSuffix("駅")
            .trim()
        if (clean.isEmpty()) return true
        if (clean == "大崎" || clean == "山手線" || clean == "山手") return true
        if (clean == "内回り" || clean == "外回り" || clean == "山手線内回り" || clean == "山手線外回り") return true
        if (clean.contains("大崎") && (clean.contains("内回り") || clean.contains("外回り"))) return true
        return false
    }

    /**
     * 現在駅・次停車駅・rawHeadsign・tripId/列車番号から外回り(true) / 内回り(false)を判定する。
     */
    fun resolveIsClockwise(
        currentStation: String,
        nextStation: String? = null,
        rawHeadsign: String = "",
        tripIdOrTrainNo: String = ""
    ): Boolean? {
        val curIdx = ringIndexByName[normalizeStation(currentStation)]
        val nextIdx = nextStation?.let { ringIndexByName[normalizeStation(it)] }

        // 1. 次停車駅からの判定が最も確実（全データソース対応）
        if (curIdx != null && nextIdx != null && curIdx != nextIdx) {
            val n = ringOrder.size
            val cwDist = (nextIdx - curIdx + n) % n
            if (cwDist in 1..14) return true
            if (cwDist in 16..29) return false
        }

        // 2. headsign に明示表記がある場合
        if (rawHeadsign.contains("外回り")) return true
        if (rawHeadsign.contains("内回り")) return false

        // 3. JR東日本 GTFS / ODPT の列車番号規則（末尾Gの直前の数字: 奇数=外回り, 偶数=内回り / JR_420=外回り, JR_421=内回り）
        val tid = tripIdOrTrainNo.trim()
        if (tid.isNotEmpty()) {
            val gMatch = Regex("""(\d+)[Gg]\b""").find(tid)
            if (gMatch != null) {
                val num = gMatch.groupValues[1].toIntOrNull()
                if (num != null) return (num % 2) == 1
            }
            if (tid.startsWith("JR_420")) return true
            if (tid.startsWith("JR_421")) return false
        }

        return null
    }

    /**
     * 駅名と進行方向（外回り=true / 内回り=false）から、JR東日本公式の「〇〇・〇〇方面」を返す。
     */
    fun aspectFor(stationName: String, isClockwise: Boolean): String {
        val idx = ringIndexByName[normalizeStation(stationName)] ?: return if (isClockwise) "外回り" else "内回り"
        return if (isClockwise) {
            // 外回り（時計回り）: 大崎→渋谷→新宿→池袋→上野→東京→品川→大崎
            when (idx) {
                in 0..3 -> "渋谷・新宿方面"   // 大崎・五反田・目黒・恵比寿
                in 4..6 -> "新宿・池袋方面"   // 渋谷・原宿・代々木
                in 7..10 -> "池袋・上野方面"  // 新宿・新大久保・高田馬場・目白
                in 11..18 -> "上野・東京方面" // 池袋〜鶯谷
                in 19..22 -> "東京・品川方面" // 上野・御徒町・秋葉原・神田
                in 23..28 -> "品川・渋谷方面" // 東京〜高輪ゲートウェイ
                else -> "渋谷・新宿方面"      // 品川 (29)
            }
        } else {
            // 内回り（反時計回り）: 大崎→品川→東京→上野→池袋→新宿→渋谷→大崎
            when (idx) {
                in 0..4 -> "品川・東京方面"   // 大崎・五反田・目黒・恵比寿・渋谷
                in 5..7 -> "渋谷・品川方面"   // 原宿・代々木・新宿
                in 8..11 -> "新宿・渋谷方面"  // 新大久保・高田馬場・目白・池袋
                in 12..19 -> "池袋・新宿方面" // 大塚〜上野
                in 20..23 -> "上野・池袋方面" // 御徒町・秋葉原・神田・東京
                else -> "東京・上野方面"      // 有楽町〜品川 (24..29)
            }
        }
    }

    /**
     * 山手線の行先を「〇〇・〇〇方面」へ解決するメイン入口。
     * 山手線以外、または大崎以外の実終点（池袋止まり・品川止まり等）は rawHeadsign をそのまま返す。
     */
    fun resolveHeadsign(
        lineName: String,
        routeId: String = "",
        rawHeadsign: String,
        currentStation: String,
        nextStation: String? = null,
        tripIdOrTrainNo: String = ""
    ): String {
        if (!isYamanoteLine(lineName, routeId)) return rawHeadsign
        if (!shouldRewriteToLoopAspect(rawHeadsign)) return rawHeadsign
        val isClockwise = resolveIsClockwise(
            currentStation = currentStation,
            nextStation = nextStation,
            rawHeadsign = rawHeadsign,
            tripIdOrTrainNo = tripIdOrTrainNo
        ) ?: return rawHeadsign
        return aspectFor(currentStation, isClockwise)
    }

    /**
     * 「〇〇・〇〇方面」→ ひらがな本体（例: "しぶや・しんじゅく"）を返す。
     * 方面表記でない場合は null。
     */
    fun aspectBodyHiragana(headsign: String): String? {
        if (!headsign.endsWith("方面")) return null
        val parts = headsign.removeSuffix("方面").split("・").filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val mapped = parts.map { hubHiragana[it] ?: return null }
        return mapped.joinToString("・")
    }

    /**
     * 「〇〇・〇〇方面」→ 英語表記（例: "Shibuya & Shinjuku"）を返す。
     * 方面表記でない場合は null。
     */
    fun aspectRomaji(headsign: String): String? {
        if (!headsign.endsWith("方面")) return null
        val parts = headsign.removeSuffix("方面").split("・").filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val mapped = parts.map { hubRomaji[it] ?: return null }
        return mapped.joinToString(" & ")
    }

    /**
     * 「行き」「行」「方面」の二重付与（例: 「渋谷・新宿方面行き」）を防止する共通表示フォーマッタ。
     */
    fun formatHeadsignForDisplay(
        headsign: String,
        isBus: Boolean = false,
        hasTrip: Boolean = true,
        shortSuffix: Boolean = false
    ): String {
        val clean = headsign.trim()
        if (clean.isEmpty()) return ""
        if (clean.endsWith("方面") || clean.endsWith("行き") || clean.endsWith("行") ||
            clean.endsWith("ゆき") || clean.endsWith("内回り") || clean.endsWith("外回り")
        ) {
            return clean
        }
        return if (isBus || hasTrip) {
            clean + if (shortSuffix) "行" else "行き"
        } else {
            "${clean}方面"
        }
    }

    /**
     * 全日時刻表の方面フィルターチップ用ラベル（「渋谷・新宿方面方面」の二重付与を防止）。
     */
    fun formatDirectionFilterLabel(lineName: String, headsign: String): String {
        val clean = headsign.trim()
        val dirPart = when {
            clean.endsWith("方面") || clean.endsWith("内回り") || clean.endsWith("外回り") -> clean
            else -> "${clean}方面"
        }
        return "$lineName · $dirPart"
    }
}
