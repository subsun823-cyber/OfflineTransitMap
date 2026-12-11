package com.example.offlinetransitmap

import android.content.Context
import android.util.Log
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * JR東海 公式リアルタイム運行情報マネージャー（在来線＋東海道新幹線）
 *
 * JR東海公式運行情報サイト（traininfo.jr-central.co.jp）の公開JSONフィードを
 * 低帯域対応HTTP（ETag/304・gzip・タイムアウト制御）で取得・キャッシュし、
 * 運行情報ボードおよび車内LCDモニター（315系風LCD含む）へリアルタイムに供給する。
 *
 * 取得エンドポイント（認証不要・合計約6KBの超軽量JSON）:
 * - 在来線運行状況: https://traininfo.jr-central.co.jp/zairaisen/data/trainInfo/json/unkou.json
 * - 東海道新幹線運行状況: https://traininfo.jr-central.co.jp/shinkansen/var/train_info/service_status.json
 * - 東海道新幹線お知らせ/本文: https://traininfo.jr-central.co.jp/shinkansen/var/train_info/ti01_ja.json
 */
object JrCentralRealtimeManager {

    private const val TAG = "JrCentralRealtime"

    internal const val URL_ZAIRAISEN_UNKOU =
        "https://traininfo.jr-central.co.jp/zairaisen/data/trainInfo/json/unkou.json"
    internal const val URL_SHINKANSEN_STATUS =
        "https://traininfo.jr-central.co.jp/shinkansen/var/train_info/service_status.json"
    internal const val URL_SHINKANSEN_TI01 =
        "https://traininfo.jr-central.co.jp/shinkansen/var/train_info/ti01_ja.json"

    private const val FILE_ZAIRAISEN_UNKOU = "jr_central_zairaisen_unkou.json"
    private const val FILE_SHINKANSEN_STATUS = "jr_central_shinkansen_status.json"
    private const val FILE_SHINKANSEN_TI01 = "jr_central_shinkansen_ti01.json"

    // 公式運行情報の鮮度上限（15分超の古いキャッシュはオフライン扱い）
    private const val PUBLIC_INFO_MAX_AGE_SECONDS = 900L
    private const val MIN_FETCH_INTERVAL_MS = 45_000L

    data class JrCentralLineStatus(
        val lineId: String,
        val lineNameJa: String,
        val linePrefix: String,
        val lineColorHex: Long,
        val statusKind: String,  // "suspend", "delay", "info", "normal"
        val statusLabel: String, // "運転見合わせ", "遅延", "遅れ／運休あり", "お知らせ", "平常運転"
        val noteText: String,
        val updatedEpochSec: Long
    )

    private data class BaselineLineDef(
        val id: String,
        val displayName: String,
        val prefix: String,
        val colorHex: Long,
        val matchAliases: List<String>
    )

    // JR東海 在来線 公式線区マスタ（hp_senku_master_ja.json 準拠・静岡/関東接続路線を上位配置）
    private val BASELINE_ZAIRAISEN_LINES = listOf(
        BaselineLineDef(
            id = "tokaido_shizuoka",
            displayName = "東海道本線（熱海〜豊橋）",
            prefix = "CA",
            colorHex = 0xFFF5761AL,
            matchAliases = listOf("東海道線(熱海～豊橋)", "東海道線（熱海～豊橋）", "東海道線(熱海〜豊橋)", "東海道本線(熱海～豊橋)", "東海道線（静岡地区）")
        ),
        BaselineLineDef(
            id = "gotemba",
            displayName = "御殿場線",
            prefix = "CB",
            colorHex = 0xFF40743CL,
            matchAliases = listOf("御殿場線")
        ),
        BaselineLineDef(
            id = "minobu",
            displayName = "身延線",
            prefix = "CC",
            colorHex = 0xFF6F2D98L,
            matchAliases = listOf("身延線")
        ),
        BaselineLineDef(
            id = "tokaido_nagoya",
            displayName = "東海道本線（豊橋〜米原）",
            prefix = "CA",
            colorHex = 0xFFF5761AL,
            matchAliases = listOf("東海道線(豊橋～米原)", "東海道線（豊橋～米原）", "東海道線(豊橋〜米原)", "東海道本線(豊橋～米原)", "美濃赤坂線")
        ),
        BaselineLineDef(
            id = "iida",
            displayName = "飯田線",
            prefix = "CD",
            colorHex = 0xFF75A9D7L,
            matchAliases = listOf("飯田線")
        ),
        BaselineLineDef(
            id = "chuo_west",
            displayName = "中央本線（名古屋〜塩尻）",
            prefix = "CF",
            colorHex = 0xFF406F90L,
            matchAliases = listOf("中央線(名古屋～塩尻)", "中央線（名古屋～塩尻）", "中央線", "中央本線")
        ),
        BaselineLineDef(
            id = "taketoyo",
            displayName = "武豊線",
            prefix = "CE",
            colorHex = 0xFF76432CL,
            matchAliases = listOf("武豊線")
        ),
        BaselineLineDef(
            id = "takayama",
            displayName = "高山本線（岐阜〜猪谷）",
            prefix = "CG",
            colorHex = 0xFFA61E2BL,
            matchAliases = listOf("高山線", "高山本線")
        ),
        BaselineLineDef(
            id = "taita",
            displayName = "太多線",
            prefix = "CI",
            colorHex = 0xFFB1A548L,
            matchAliases = listOf("太多線")
        ),
        BaselineLineDef(
            id = "kansai",
            displayName = "関西本線（名古屋〜亀山）",
            prefix = "CJ",
            colorHex = 0xFF05A88AL,
            matchAliases = listOf("関西線", "関西本線")
        ),
        BaselineLineDef(
            id = "kisei",
            displayName = "紀勢本線（亀山〜新宮）",
            prefix = "",
            colorHex = 0xFF64748BL,
            matchAliases = listOf("紀勢線", "紀勢本線")
        ),
        BaselineLineDef(
            id = "sangu",
            displayName = "参宮線",
            prefix = "",
            colorHex = 0xFF64748BL,
            matchAliases = listOf("参宮線")
        ),
        BaselineLineDef(
            id = "meisho",
            displayName = "名松線",
            prefix = "",
            colorHex = 0xFF64748BL,
            matchAliases = listOf("名松線")
        )
    )

    @Volatile
    private var initialized = false

    @Volatile
    private var lastFetchMs = 0L

    @Volatile
    private var cachedZairaisenStatuses: List<JrCentralLineStatus> = emptyList()

    @Volatile
    private var cachedShinkansenStatus: JrCentralLineStatus? = null

    @Volatile
    private var lastUpdatedEpochSec: Long = 0L

    private fun cacheDir(context: Context): File = File(context.filesDir, "jr_central_realtime")

    @Synchronized
    fun ensureInitialized(context: Context) {
        if (initialized) return
        initialized = true
        runCatching { loadCachedFiles(context) }
            .onFailure { Log.w(TAG, "cache load failed: ${it.message}") }
    }

    private fun loadCachedFiles(context: Context) {
        val dir = cacheDir(context)
        val nowEpoch = System.currentTimeMillis() / 1000L
        val zairaisenFile = File(dir, FILE_ZAIRAISEN_UNKOU)
        if (zairaisenFile.isFile) {
            val fileEpoch = zairaisenFile.lastModified() / 1000L
            if (nowEpoch - fileEpoch <= PUBLIC_INFO_MAX_AGE_SECONDS) {
                val parsed = parseJrCentralZairaisenUnkouJson(
                    zairaisenFile.readText(Charsets.UTF_8),
                    fileEpoch
                )
                if (parsed.isNotEmpty()) {
                    cachedZairaisenStatuses = parsed
                    if (fileEpoch > lastUpdatedEpochSec) lastUpdatedEpochSec = fileEpoch
                }
            }
        }
        val shinkStatusFile = File(dir, FILE_SHINKANSEN_STATUS)
        val shinkTi01File = File(dir, FILE_SHINKANSEN_TI01)
        if (shinkStatusFile.isFile) {
            val fileEpoch = shinkStatusFile.lastModified() / 1000L
            if (nowEpoch - fileEpoch <= PUBLIC_INFO_MAX_AGE_SECONDS) {
                val statusJson = shinkStatusFile.readText(Charsets.UTF_8)
                val ti01Json = if (shinkTi01File.isFile) shinkTi01File.readText(Charsets.UTF_8) else null
                val parsed = parseJrCentralShinkansenStatusJson(statusJson, ti01Json, fileEpoch)
                if (parsed != null) {
                    cachedShinkansenStatus = parsed
                    if (fileEpoch > lastUpdatedEpochSec) lastUpdatedEpochSec = fileEpoch
                }
            }
        }
    }

    /**
     * JR東海公式運行情報（在来線＋東海道新幹線）を取得してキャッシュを更新する。
     */
    fun fetchLiveFeeds(
        context: Context,
        forceRefresh: Boolean = false
    ): Boolean {
        ensureInitialized(context)
        val nowMs = System.currentTimeMillis()
        if (!forceRefresh && nowMs - lastFetchMs < MIN_FETCH_INTERVAL_MS && lastUpdatedEpochSec > 0L) {
            return true
        }
        if (NetworkStatusHelper.isOffline(context)) return false
        lastFetchMs = nowMs

        val dir = cacheDir(context).apply { mkdirs() }
        val nowEpoch = nowMs / 1000L
        var fetchedAny = false

        // 1. JR東海 在来線 公式運行状況 JSON (unkou.json)
        val zFile = File(dir, FILE_ZAIRAISEN_UNKOU)
        when (val res = LowBandwidthHttpHelper.fetchBytes(context, URL_ZAIRAISEN_UNKOU, cacheKey = "jrc_zairaisen_unkou")) {
            is LowBandwidthHttpHelper.FetchResult.Success -> {
                if (res.bytes.isNotEmpty()) {
                    val jsonText = String(res.bytes, Charsets.UTF_8)
                    val parsed = parseJrCentralZairaisenUnkouJson(jsonText, nowEpoch)
                    if (parsed.isNotEmpty()) {
                        runCatching { zFile.writeBytes(res.bytes) }
                        cachedZairaisenStatuses = parsed
                        lastUpdatedEpochSec = nowEpoch
                        fetchedAny = true
                    }
                }
            }
            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                if (zFile.isFile) {
                    runCatching { zFile.setLastModified(nowMs) }
                    val parsed = parseJrCentralZairaisenUnkouJson(zFile.readText(Charsets.UTF_8), nowEpoch)
                    if (parsed.isNotEmpty()) {
                        cachedZairaisenStatuses = parsed
                        lastUpdatedEpochSec = nowEpoch
                        fetchedAny = true
                    }
                }
            }
            is LowBandwidthHttpHelper.FetchResult.Failure -> {
                Log.w(TAG, "zairaisen fetch failed (${res.statusCode}): ${res.message}")
            }
        }

        // 2. 東海道新幹線 公式運行状況 JSON (service_status.json + ti01_ja.json)
        val sStatusFile = File(dir, FILE_SHINKANSEN_STATUS)
        val sTi01File = File(dir, FILE_SHINKANSEN_TI01)
        var statusJsonText: String? = null
        var ti01JsonText: String? = null

        when (val res = LowBandwidthHttpHelper.fetchBytes(context, URL_SHINKANSEN_STATUS, cacheKey = "jrc_shinkansen_status")) {
            is LowBandwidthHttpHelper.FetchResult.Success -> {
                val txt = String(res.bytes, Charsets.UTF_8)
                if (txt.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")) {
                    runCatching { sStatusFile.writeBytes(res.bytes) }
                    statusJsonText = txt
                }
            }
            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                if (sStatusFile.isFile) {
                    runCatching { sStatusFile.setLastModified(nowMs) }
                    statusJsonText = sStatusFile.readText(Charsets.UTF_8)
                }
            }
            is LowBandwidthHttpHelper.FetchResult.Failure -> {
                Log.w(TAG, "shinkansen status fetch failed (${res.statusCode}): ${res.message}")
            }
        }

        when (val res = LowBandwidthHttpHelper.fetchBytes(context, URL_SHINKANSEN_TI01, cacheKey = "jrc_shinkansen_ti01")) {
            is LowBandwidthHttpHelper.FetchResult.Success -> {
                val txt = String(res.bytes, Charsets.UTF_8)
                if (txt.trimStart('\uFEFF', ' ', '\n', '\r', '\t').startsWith("{")) {
                    runCatching { sTi01File.writeBytes(res.bytes) }
                    ti01JsonText = txt
                }
            }
            is LowBandwidthHttpHelper.FetchResult.NotModified -> {
                if (sTi01File.isFile) {
                    runCatching { sTi01File.setLastModified(nowMs) }
                    ti01JsonText = sTi01File.readText(Charsets.UTF_8)
                }
            }
            is LowBandwidthHttpHelper.FetchResult.Failure -> {
                // ti01 は補助本文のため失敗しても service_status 側だけで判定続行
            }
        }

        val parsedShink = parseJrCentralShinkansenStatusJson(statusJsonText, ti01JsonText, nowEpoch)
        if (parsedShink != null) {
            cachedShinkansenStatus = parsedShink
            lastUpdatedEpochSec = nowEpoch
            fetchedAny = true
        }

        return fetchedAny
    }

    /**
     * 現在有効な（鮮度15分以内の）JR東海 運行情報一覧を返す。
     * 先頭に東海道新幹線（取得済みの場合）、続けて在来線各線・特急/ライナー異常を返す。
     */
    fun getServiceStatusSnapshot(now: LocalDateTime = LocalDateTime.now()): List<JrCentralLineStatus> {
        val nowEpoch = now.atZone(ZoneId.systemDefault()).toEpochSecond()
        if (lastUpdatedEpochSec <= 0L || nowEpoch - lastUpdatedEpochSec > PUBLIC_INFO_MAX_AGE_SECONDS) {
            return emptyList()
        }
        val out = ArrayList<JrCentralLineStatus>(cachedZairaisenStatuses.size + 1)
        cachedShinkansenStatus?.let { shink ->
            if (nowEpoch - shink.updatedEpochSec <= PUBLIC_INFO_MAX_AGE_SECONDS) {
                out.add(shink)
            }
        }
        for (st in cachedZairaisenStatuses) {
            if (nowEpoch - st.updatedEpochSec <= PUBLIC_INFO_MAX_AGE_SECONDS) {
                out.add(st)
            }
        }
        return out
    }

    // =========================================================================
    // 純粋関数パーサー（JVMユニットテスト完全対応・Android org.json 非依存）
    // =========================================================================

    private fun extractLocalizedText(listAny: Any?, fieldName: String = "name"): String {
        val list = listAny as? List<*> ?: return ""
        var fallback = ""
        for (item in list) {
            val map = item as? Map<*, *> ?: continue
            val lang = (map["lang"] as? String).orEmpty()
            val text = (map[fieldName] as? String).orEmpty().trim()
            if (text.isEmpty()) continue
            if (lang == "ja") return text
            if (fallback.isEmpty()) fallback = text
        }
        return fallback
    }

    private fun normalizeJrCentralLineMatch(raw: String): String {
        return raw
            .replace("　", "")
            .replace(" ", "")
            .replace("（", "(")
            .replace("）", ")")
            .replace("〜", "～")
            .replace("~", "～")
            .trim()
    }

    private fun matchBaselineLine(rawLineName: String): BaselineLineDef? {
        val norm = normalizeJrCentralLineMatch(rawLineName)
        if (norm.isEmpty()) return null
        // 1. 完全一致または明示区間一致
        for (def in BASELINE_ZAIRAISEN_LINES) {
            if (def.matchAliases.any { normalizeJrCentralLineMatch(it) == norm }) {
                return def
            }
        }
        // 2. 東海道線（区間表記のゆれ対応）
        if (norm.contains("東海道")) {
            return if (norm.contains("米原") || norm.contains("名古屋") || norm.contains("岐阜") || norm.contains("大垣")) {
                BASELINE_ZAIRAISEN_LINES.firstOrNull { it.id == "tokaido_nagoya" }
            } else {
                BASELINE_ZAIRAISEN_LINES.firstOrNull { it.id == "tokaido_shizuoka" }
            }
        }
        // 3. 部分一致（御殿場・身延・飯田・武豊・高山・太多・関西・紀勢・参宮・名松・中央）
        for (def in BASELINE_ZAIRAISEN_LINES) {
            if (def.matchAliases.any { alias ->
                    val na = normalizeJrCentralLineMatch(alias)
                    na.length >= 3 && (norm.contains(na) || na.contains(norm))
                }
            ) {
                return def
            }
        }
        return null
    }

    private fun classifyZairaisenStatus(statusId: String, statusNameJa: String, messageText: String): Pair<String, String> {
        val st = statusNameJa.trim()
        val msg = messageText.trim()
        // 「運転を見合わせていましたが、〇〇時ごろに再開いたしました」等の再開済み文面が見合わせ語に引っ張られないよう優先判定
        ServiceStatusTextClassifier.classifyResumedStatus(st, msg)?.let { (kind, label) ->
            return kind to label
        }
        return when {
            st.startsWith("運転見合わせ") || st.contains("見合わせ") ||
                statusId in setOf("0001", "0002", "0003", "0004", "0005") ->
                "suspend" to (st.ifBlank { "運転見合わせ" })
            st == "運休あり" || statusId == "0008" || (msg.contains("運転を見合わせ") && !st.contains("遅れ")) ->
                "suspend" to (st.ifBlank { "運休・見合わせ" })
            st.contains("遅れ") || st.contains("遅延") || statusId == "0006" || statusId == "0011" ->
                "delay" to (if (st.contains("運休")) "遅れ・一部運休" else "遅延")
            statusId == "0007" || st.contains("お知らせ") ->
                "info" to (st.ifBlank { "お知らせ" })
            msg.contains("見合わせ") -> "suspend" to "運転見合わせ"
            msg.contains("遅れ") || msg.contains("遅延") || msg.contains("運休") -> "delay" to "遅延"
            msg.isNotEmpty() && !msg.contains("平常") && !msg.contains("遅れはありません") -> "info" to "お知らせ"
            else -> "normal" to "平常運転"
        }
    }

    private fun statusSeverityRank(kind: String): Int = when (kind) {
        "suspend" -> 0
        "delay" -> 1
        "info" -> 2
        else -> 3
    }

    /**
     * JR東海 在来線公式 `unkou.json` を解析し、全対象路線（異常路線＋平常運転路線）のリストを返す。
     */
    internal fun parseJrCentralZairaisenUnkouJson(
        jsonText: String,
        nowEpochSec: Long
    ): List<JrCentralLineStatus> {
        val cleaned = jsonText.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
        if (!cleaned.startsWith("{")) return emptyList()
        val root = runCatching { MiniJsonParser(cleaned).parse() }.getOrNull() as? Map<*, *> ?: return emptyList()

        // message_info: 路線ごとの公式日本語配信メッセージを集約
        val messagesByLine = LinkedHashMap<String, MutableList<String>>()
        val messageInfoList = root["message_info"] as? List<*> ?: emptyList<Any>()
        for (entry in messageInfoList) {
            val obj = entry as? Map<*, *> ?: continue
            val lineJa = extractLocalizedText(obj["trainline"], "name")
            val msgJa = extractLocalizedText(obj["delivery_msg"], "message")
                .replace("<br>", " ")
                .replace("<br/>", " ")
                .replace(Regex("<[^>]+>"), "")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (lineJa.isNotEmpty() && msgJa.isNotEmpty()) {
                messagesByLine.getOrPut(lineJa) { mutableListOf() }.add(msgJa)
            }
        }

        // 路線IDまたは特急名ごとに最も重大な運行ステータスを集約
        data class MutableLineAcc(
            val id: String,
            val displayName: String,
            val prefix: String,
            val colorHex: Long,
            var statusKind: String = "normal",
            var statusLabel: String = "平常運転",
            val notes: LinkedHashSet<String> = LinkedHashSet()
        )

        val accById = LinkedHashMap<String, MutableLineAcc>()
        for (def in BASELINE_ZAIRAISEN_LINES) {
            accById[def.id] = MutableLineAcc(
                id = def.id,
                displayName = def.displayName,
                prefix = def.prefix,
                colorHex = def.colorHex
            )
        }

        fun getOrCreateAcc(rawLineName: String, expressName: String = "", otherLinerName: String = ""): MutableLineAcc? {
            val express = expressName.trim().ifEmpty { otherLinerName.trim() }
            if (express.isNotEmpty() && express != "999") {
                val expDisplay = when {
                    express.contains("ホームライナー") || express.contains("その他") -> "ホームライナー（JR東海）"
                    express.startsWith("特急") || express.startsWith("快速") -> express
                    else -> "特急$express"
                }
                val expId = "express_${normalizeJrCentralLineMatch(expDisplay)}"
                return accById.getOrPut(expId) {
                    MutableLineAcc(
                        id = expId,
                        displayName = expDisplay,
                        prefix = "",
                        colorHex = if (expDisplay.contains("ホームライナー")) 0xFF0284C7L else 0xFFDC2626L
                    )
                }
            }
            val matched = matchBaselineLine(rawLineName)
            if (matched != null) return accById[matched.id]
            val cleanRaw = rawLineName.trim()
            if (cleanRaw.isEmpty() || cleanRaw == "全線") return null
            val dynId = "jrc_${normalizeJrCentralLineMatch(cleanRaw)}"
            return accById.getOrPut(dynId) {
                MutableLineAcc(
                    id = dynId,
                    displayName = cleanRaw,
                    prefix = "",
                    colorHex = 0xFFF5761AL
                )
            }
        }

        // events を解析
        val eventsList = root["events"] as? List<*> ?: emptyList<Any>()
        for (evAny in eventsList) {
            val ev = evAny as? Map<*, *> ?: continue
            val impLineJa = extractLocalizedText(ev["imp_line"], "name")
            val expressName = (ev["express_name"] as? String).orEmpty().trim()
            val otherLinerJa = extractLocalizedText(ev["other_liner_name"], "name")
            val statusId = (ev["status_id"] as? String).orEmpty().trim()
            val statusNameJa = extractLocalizedText(ev["status"], "name")
            val causeJa = extractLocalizedText(ev["cause"], "name")
            val accSecJa = extractLocalizedText(ev["accident_sec"], "name")
            val fromJa = extractLocalizedText(ev["imp_sec_from"], "name")
            val toJa = extractLocalizedText(ev["imp_sec_to"], "name")
            val dirJa = extractLocalizedText(ev["direction"], "name")
            val prospectTxtJa = extractLocalizedText(ev["prospect_txt"], "text")

            val matchedMsgs = messagesByLine[impLineJa].orEmpty()
            val combinedMsg = matchedMsgs.joinToString(" ")
            val (kind, label) = classifyZairaisenStatus(statusId, statusNameJa, combinedMsg)
            if (kind == "normal") continue

            val acc = getOrCreateAcc(impLineJa, expressName, otherLinerJa) ?: continue
            if (statusSeverityRank(kind) < statusSeverityRank(acc.statusKind)) {
                acc.statusKind = kind
                acc.statusLabel = label
            } else if (acc.statusKind == "normal") {
                acc.statusKind = kind
                acc.statusLabel = label
            }

            if (matchedMsgs.isNotEmpty()) {
                matchedMsgs.forEach { acc.notes.add(it) }
            } else {
                // delivery_msg が無いイベントでも原因・区間・見込みから分かりやすい日本語文を生成
                val parts = ArrayList<String>(4)
                if (accSecJa.isNotEmpty() && causeJa.isNotEmpty()) {
                    parts.add("${accSecJa}での${causeJa}の影響")
                } else if (causeJa.isNotEmpty()) {
                    parts.add("${causeJa}の影響")
                }
                if (fromJa.isNotEmpty() && toJa.isNotEmpty()) {
                    val dirSuffix = if (dirJa.isNotEmpty()) "（$dirJa）" else ""
                    parts.add("${fromJa}〜${toJa}間$dirSuffix")
                }
                if (prospectTxtJa.isNotEmpty()) {
                    parts.add(prospectTxtJa)
                }
                val synth = if (parts.isNotEmpty()) {
                    "${parts.joinToString("・")}により、$label となっています。"
                } else {
                    "$label となっています。"
                }
                acc.notes.add(synth)
            }
        }

        // events に無く message_info のみ存在する路線も取り込む
        for ((rawLine, msgs) in messagesByLine) {
            val acc = getOrCreateAcc(rawLine) ?: continue
            val combined = msgs.joinToString(" ")
            if (acc.statusKind == "normal") {
                val (kind, label) = classifyZairaisenStatus("", "", combined)
                if (kind != "normal") {
                    acc.statusKind = kind
                    acc.statusLabel = label
                    msgs.forEach { acc.notes.add(it) }
                }
            } else {
                msgs.forEach { acc.notes.add(it) }
            }
        }

        return accById.values.map { acc ->
            JrCentralLineStatus(
                lineId = acc.id,
                lineNameJa = acc.displayName,
                linePrefix = acc.prefix,
                lineColorHex = acc.colorHex,
                statusKind = acc.statusKind,
                statusLabel = acc.statusLabel,
                noteText = acc.notes.joinToString(" "),
                updatedEpochSec = nowEpochSec
            )
        }
    }

    /**
     * JR東海 東海道新幹線公式 `service_status.json` + `ti01_ja.json` を解析する。
     * 山陽新幹線のみのお知らせ（東海道新幹線に影響しないもの）は誤遅延扱いしない。
     */
    internal fun parseJrCentralShinkansenStatusJson(
        serviceStatusJson: String?,
        ti01JaJson: String?,
        nowEpochSec: Long
    ): JrCentralLineStatus? {
        val statusRoot = serviceStatusJson
            ?.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            ?.takeIf { it.startsWith("{") }
            ?.let { runCatching { MiniJsonParser(it).parse() }.getOrNull() as? Map<*, *> }

        val ti01Root = ti01JaJson
            ?.trimStart('\uFEFF', ' ', '\n', '\r', '\t')
            ?.takeIf { it.startsWith("{") }
            ?.let { runCatching { MiniJsonParser(it).parse() }.getOrNull() as? Map<*, *> }

        if (statusRoot == null && ti01Root == null) return null

        val infoMap = statusRoot?.get("serviceStatusInfo") as? Map<*, *>
        val isEnabled = infoMap?.get("serviceStatusIsEnabled") as? Boolean ?: false
        val dataList = infoMap?.get("data") as? List<*> ?: emptyList<Any>()

        val screenMap = ti01Root?.get("screen") as? Map<*, *>
        val rawScreenMsg = (screenMap?.get("message") as? String).orEmpty()
            .replace("<br>", " ")
            .replace("<br/>", " ")
            .replace(Regex("<[^>]+>"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

        val hasActiveStatusData = isEnabled || dataList.isNotEmpty()
        val combinedText = buildString {
            if (rawScreenMsg.isNotEmpty()) append(rawScreenMsg)
            for (d in dataList) {
                val m = d as? Map<*, *> ?: continue
                val txt = ((m["message"] as? String) ?: (m["statusText"] as? String) ?: (m["title"] as? String)).orEmpty()
                    .replace(Regex("<[^>]+>"), " ")
                    .replace(Regex("\\s+"), " ")
                    .trim()
                if (txt.isNotEmpty()) {
                    if (isNotEmpty()) append(" ")
                    append(txt)
                }
            }
        }.trim()

        val resumedShinkansen = ServiceStatusTextClassifier.classifyResumedStatus("", combinedText)
        val (kind, label, note) = when {
            resumedShinkansen != null ->
                Triple(resumedShinkansen.first, resumedShinkansen.second, combinedText)
            combinedText.contains("運転を見合わせ") || combinedText.contains("見合わせ") ->
                Triple("suspend", "運転見合わせ", combinedText)
            combinedText.contains("遅れ") || combinedText.contains("遅延") || combinedText.contains("運休") ->
                Triple("delay", "遅延", combinedText)
            hasActiveStatusData ->
                Triple("delay", "遅延・運行乱れ", combinedText.ifBlank { "東海道新幹線に遅れまたは運行情報の変更が発生しています。" })
            rawScreenMsg.isNotEmpty() && !rawScreenMsg.contains("平常") ->
                Triple("info", "お知らせ", rawScreenMsg)
            else ->
                Triple("normal", "平常運転", "")
        }

        return JrCentralLineStatus(
            lineId = "tokaido_shinkansen",
            lineNameJa = "東海道新幹線",
            linePrefix = "",
            lineColorHex = 0xFF0072BCL,
            statusKind = kind,
            statusLabel = label,
            noteText = note,
            updatedEpochSec = nowEpochSec
        )
    }

    /**
     * 首都圏・静岡エリアの車内LCD向けフィルタ判定（名古屋以西の遠方支線は首都圏LCDには表示しない）。
     */
    internal fun isJrCentralLineRelevantToKantoShizuoka(lineId: String, lineNameJa: String): Boolean {
        if (lineId in setOf("tokaido_shinkansen", "tokaido_shizuoka", "gotemba", "minobu", "iida")) return true
        if (lineNameJa.contains("ふじかわ") || lineNameJa.contains("ふじさん") || lineNameJa.contains("ホームライナー")) return true
        return false
    }

    // 超軽量純粋Kotlin JSONパーサー（JVMユニットテスト完全互換）
    private class MiniJsonParser(private val s: String) {
        private var pos = 0

        fun parse(): Any? {
            skipWs()
            return parseValue()
        }

        private fun skipWs() {
            while (pos < s.length) {
                val c = s[pos]
                if (c == ' ' || c == '\t' || c == '\r' || c == '\n') pos++ else break
            }
        }

        private fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) return null
            return when (s[pos]) {
                '{' -> parseObject()
                '[' -> parseArray()
                '"' -> parseString()
                't' -> if (s.startsWith("true", pos)) { pos += 4; true } else null
                'f' -> if (s.startsWith("false", pos)) { pos += 5; false } else null
                'n' -> if (s.startsWith("null", pos)) { pos += 4; null } else null
                else -> parseNumber()
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // '{'
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') {
                pos++
                return map
            }
            while (pos < s.length) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') break
                val key = parseString()
                skipWs()
                if (pos < s.length && s[pos] == ':') pos++
                val value = parseValue()
                map[key] = value
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == '}') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return map
        }

        private fun parseArray(): List<Any?> {
            pos++ // '['
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') {
                pos++
                return list
            }
            while (pos < s.length) {
                list.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') {
                    pos++
                } else if (pos < s.length && s[pos] == ']') {
                    pos++
                    break
                } else {
                    break
                }
            }
            return list
        }

        private fun parseString(): String {
            pos++ // '"'
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') break
                if (c == '\\' && pos < s.length) {
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            if (pos + 4 <= s.length) {
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16)
                                if (code != null) sb.append(code.toChar())
                                pos += 4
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

        private fun parseNumber(): Number? {
            val start = pos
            if (pos < s.length && (s[pos] == '-' || s[pos] == '+')) pos++
            var isFloat = false
            while (pos < s.length) {
                val c = s[pos]
                if (c in '0'..'9') {
                    pos++
                } else if (c == '.' || c == 'e' || c == 'E' || c == '+' || c == '-') {
                    if (c == '.' || c == 'e' || c == 'E') isFloat = true
                    pos++
                } else {
                    break
                }
            }
            val token = s.substring(start, pos)
            return if (isFloat) token.toDoubleOrNull() else token.toLongOrNull() ?: token.toDoubleOrNull()
        }
    }
}
