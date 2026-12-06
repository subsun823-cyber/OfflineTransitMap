package com.example.offlinetransitmap

import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.Normalizer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class WikiSpotSummary(
    val pageId: Long,
    val title: String,
    val summary: String,
    val lat: Double,
    val lon: Double,
    val category: String,
    val fromOnlineCache: Boolean = false
) {
    val articleUrl: String
        get() = "https://ja.wikipedia.org/wiki/" + URLEncoder.encode(title.replace(' ', '_'), "UTF-8")
}

/**
 * Apple マップ風のオフライン Wikipedia ミニ解説リポジトリ。
 * - 同梱の関東主要スポットDB (`assets/bootstrap/wiki_spots.db`) を完全オフラインで高速照合
 * - オンライン時に未収録スポットを選んだ場合は Wikipedia REST Summary API から自動取得し、
 *   端末内キャッシュDB (`wiki_spots_cache.db`) へ保存して次回以降はオフライン表示に対応
 */
object OfflineWikiRepository {
    private const val BUNDLED_ASSET_PATH = "bootstrap/wiki_spots.db"
    private const val BUNDLED_FILE_NAME = "wiki_spots.db"
    private const val BUNDLED_VERSION_FILE = "wiki_spots.db.ver"
    private const val BUNDLED_VERSION = "2"
    private const val CACHE_FILE_NAME = "wiki_spots_cache.db"
    private const val USER_AGENT = "OfflineTransitMap/1.0 (Android Offline Wiki Summary)"

    private val disambigSuffixRegex = Regex("""\s*[\(（][^()（）]+[\)）]\s*$""")
    private val stripCharsRegex = Regex("""[\s　・\-‐‑–—―_]+""")
    private val whitespaceRegex = Regex("""\s+""")
    private val addressLikeRegex = Regex("""(丁目|番地|\d+-\d+|付近$|周辺$|の地点$)""")
    private val commonOrgPrefixes = listOf(
        "東京都立", "神奈川県立", "埼玉県立", "千葉県立", "山梨県立", "静岡県立", "愛知県立",
        "都立", "県立", "市立", "区立",
        "JR東日本", "JR東海", "JR", "ＪＲ", "京王電鉄", "京王", "小田急電鉄", "小田急",
        "東急電鉄", "東急", "西武鉄道", "西武", "東武鉄道", "東武",
        "東京メトロ", "都営地下鉄", "都営", "富士急行", "静岡鉄道", "遠州鉄道", "名鉄"
    )

    @Volatile
    private var bundledDb: SQLiteDatabase? = null

    @Volatile
    private var cacheDb: SQLiteDatabase? = null

    private val dbLock = Any()

    internal fun normalizeTitle(raw: String): String {
        val nfkc = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
        val noParen = disambigSuffixRegex.replace(nfkc, "")
        return stripCharsRegex.replace(noParen, "").lowercase()
    }

    internal fun candidateNormalizedNames(rawTitle: String): List<String> {
        val base = normalizeTitle(rawTitle)
        if (base.isBlank()) return emptyList()
        val out = LinkedHashSet<String>()
        out.add(base)
        if (base.endsWith("駅") && base.length >= 2) {
            out.add(base.removeSuffix("駅"))
        } else if (base.length in 2..12) {
            out.add("${base}駅")
        }
        val nfkcRaw = Normalizer.normalize(rawTitle, Normalizer.Form.NFKC).trim()
        for (prefix in commonOrgPrefixes) {
            if (nfkcRaw.startsWith(prefix, ignoreCase = true) && nfkcRaw.length - prefix.length >= 2) {
                val stripped = normalizeTitle(nfkcRaw.substring(prefix.length))
                if (stripped.length >= 2) {
                    out.add(stripped)
                    if (stripped.endsWith("駅") && stripped.length >= 2) {
                        out.add(stripped.removeSuffix("駅"))
                    }
                }
            }
        }
        return out.toList()
    }

    internal fun isGenericOrAddressTitle(title: String): Boolean {
        val t = title.trim()
        if (t.isBlank()) return true
        if (t == "目的地" || t == "選択した地点" || t == "目的地を設定しました" || t == "ピン留め地点") return true
        if (addressLikeRegex.containsMatchIn(t)) return true
        return false
    }

    internal fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return r * 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
    }

    internal fun trimSummary(raw: String, maxChars: Int = 210): String {
        val clean = whitespaceRegex.replace(raw, " ").trim()
        if (clean.length < 20 || clean.contains("曖昧さ回避")) return ""
        if (clean.length <= maxChars) return clean
        val cut = clean.take(maxChars)
        val periodIdx = cut.lastIndexOf('。')
        return if (periodIdx >= 45) cut.substring(0, periodIdx + 1) else cut.trimEnd('、', ',', '・', ' ') + "…"
    }

    /**
     * 候補群から最も妥当な Wikipedia スポット解説をスコアリング選出する（誤爆防止ルール付き）。
     */
    internal fun pickBestMatch(
        queryTitle: String,
        lat: Double,
        lon: Double,
        candidates: List<WikiSpotSummary>
    ): WikiSpotSummary? {
        if (candidates.isEmpty()) return null
        val isGeneric = isGenericOrAddressTitle(queryTitle)
        val queryNorms = if (isGeneric) emptyList() else candidateNormalizedNames(queryTitle)

        var best: WikiSpotSummary? = null
        var bestScore = Double.NEGATIVE_INFINITY

        for (cand in candidates) {
            val dist = haversineMeters(lat, lon, cand.lat, cand.lon)
            val candNorm = normalizeTitle(cand.title)
            val candNoStation = candNorm.removeSuffix("駅")
            val isLargeArea = cand.category in setOf("mountain", "park", "airport", "isle", "waterbody", "forest", "city")
            val maxExactDist = if (isLargeArea) 3200.0 else 1500.0

            var score = Double.NEGATIVE_INFINITY

            if (!isGeneric && queryNorms.isNotEmpty()) {
                val isExact = queryNorms.any { q ->
                    q == candNorm || (q.length >= 2 && q == candNoStation)
                }
                if (isExact && dist <= maxExactDist) {
                    score = 2000.0 - dist * 0.25
                } else if (dist <= 500.0) {
                    val primaryQ = queryNorms.first()
                    val contained = (primaryQ.length >= 3 && candNorm.contains(primaryQ)) ||
                        (candNoStation.length >= 3 && primaryQ.contains(candNoStation))
                    if (contained) {
                        score = 1100.0 - dist
                    }
                }
            } else {
                // 住所タップ・座標長押し等の汎用タイトル時は、主要ランドマーク直上 (90m以内) のみ表示して誤爆を防止
                val landmarkCat = cand.category in setOf("landmark", "mountain", "park", "building", "airport", "isle", "edu", "waterbody")
                if (landmarkCat && dist <= 90.0) {
                    score = 300.0 - dist
                }
            }

            if (score > bestScore) {
                bestScore = score
                best = cand
            }
        }
        return best
    }

    private fun ensureBundledDb(context: Context): SQLiteDatabase? {
        bundledDb?.takeIf { it.isOpen }?.let { return it }
        synchronized(dbLock) {
            bundledDb?.takeIf { it.isOpen }?.let { return it }
            val appCtx = context.applicationContext
            val outFile = File(appCtx.filesDir, BUNDLED_FILE_NAME)
            val verFile = File(appCtx.filesDir, BUNDLED_VERSION_FILE)
            val needCopy = !outFile.exists() || outFile.length() < 4096L ||
                (runCatching { verFile.readText().trim() }.getOrNull() != BUNDLED_VERSION)
            if (needCopy) {
                val copied = runCatching {
                    val tmpFile = File(appCtx.filesDir, "$BUNDLED_FILE_NAME.tmp")
                    appCtx.assets.open(BUNDLED_ASSET_PATH).use { input ->
                        FileOutputStream(tmpFile).use { output ->
                            input.copyTo(output, bufferSize = 32768)
                        }
                    }
                    if (outFile.exists()) outFile.delete()
                    tmpFile.renameTo(outFile)
                    verFile.writeText(BUNDLED_VERSION)
                    true
                }.getOrDefault(false)
                if (!copied && !outFile.exists()) return null
            }
            return runCatching {
                SQLiteDatabase.openDatabase(outFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
            }.getOrNull()?.also { bundledDb = it }
        }
    }

    private fun ensureCacheDb(context: Context): SQLiteDatabase? {
        cacheDb?.takeIf { it.isOpen }?.let { return it }
        synchronized(dbLock) {
            cacheDb?.takeIf { it.isOpen }?.let { return it }
            val appCtx = context.applicationContext
            val file = File(appCtx.filesDir, CACHE_FILE_NAME)
            return runCatching {
                SQLiteDatabase.openOrCreateDatabase(file, null).apply {
                    execSQL(
                        """
                        CREATE TABLE IF NOT EXISTS wiki_spots (
                            page_id INTEGER PRIMARY KEY,
                            title TEXT NOT NULL,
                            norm_title TEXT NOT NULL,
                            lat REAL NOT NULL,
                            lon REAL NOT NULL,
                            category TEXT NOT NULL,
                            summary TEXT NOT NULL
                        )
                        """.trimIndent()
                    )
                    execSQL("CREATE INDEX IF NOT EXISTS idx_wiki_norm_title ON wiki_spots(norm_title)")
                    execSQL("CREATE INDEX IF NOT EXISTS idx_wiki_lat_lon ON wiki_spots(lat, lon)")
                }
            }.getOrNull()?.also { cacheDb = it }
        }
    }

    private fun queryDbCandidates(
        db: SQLiteDatabase,
        queryNorms: List<String>,
        lat: Double,
        lon: Double,
        fromCache: Boolean
    ): List<WikiSpotSummary> {
        val out = LinkedHashMap<Long, WikiSpotSummary>()

        // 1. 正規化タイトルでの高速インデックス検索
        if (queryNorms.isNotEmpty()) {
            val ph = queryNorms.joinToString(",") { "?" }
            runCatching {
                db.rawQuery(
                    "SELECT page_id, title, lat, lon, category, summary FROM wiki_spots WHERE norm_title IN ($ph) LIMIT 20",
                    queryNorms.toTypedArray()
                ).use { c ->
                    while (c.moveToNext()) {
                        val pid = c.getLong(0)
                        out[pid] = WikiSpotSummary(
                            pageId = pid,
                            title = c.getString(1) ?: continue,
                            lat = c.getDouble(2),
                            lon = c.getDouble(3),
                            category = c.getString(4) ?: "landmark",
                            summary = c.getString(5) ?: continue,
                            fromOnlineCache = fromCache
                        )
                    }
                }
            }
        }

        // 2. 周囲約500mの空間ボックス検索（部分一致・最寄りランドマーク検出用）
        val dLat = 0.0046
        val dLon = 0.0056
        runCatching {
            db.rawQuery(
                "SELECT page_id, title, lat, lon, category, summary FROM wiki_spots " +
                    "WHERE lat BETWEEN ? AND ? AND lon BETWEEN ? AND ? LIMIT 40",
                arrayOf(
                    (lat - dLat).toString(),
                    (lat + dLat).toString(),
                    (lon - dLon).toString(),
                    (lon + dLon).toString()
                )
            ).use { c ->
                while (c.moveToNext()) {
                    val pid = c.getLong(0)
                    if (!out.containsKey(pid)) {
                        out[pid] = WikiSpotSummary(
                            pageId = pid,
                            title = c.getString(1) ?: continue,
                            lat = c.getDouble(2),
                            lon = c.getDouble(3),
                            category = c.getString(4) ?: "landmark",
                            summary = c.getString(5) ?: continue,
                            fromOnlineCache = fromCache
                        )
                    }
                }
            }
        }
        return out.values.toList()
    }

    /**
     * 完全オフライン（同梱関東DB＋端末内ローカルキャッシュ）からスポット解説を検索する。
     */
    fun lookupOffline(
        context: Context,
        title: String,
        lat: Double,
        lon: Double
    ): WikiSpotSummary? {
        val isGeneric = isGenericOrAddressTitle(title)
        val queryNorms = if (isGeneric) emptyList() else candidateNormalizedNames(title)
        val candidates = ArrayList<WikiSpotSummary>()

        ensureBundledDb(context)?.let { db ->
            candidates.addAll(queryDbCandidates(db, queryNorms, lat, lon, fromCache = false))
        }
        ensureCacheDb(context)?.let { db ->
            candidates.addAll(queryDbCandidates(db, queryNorms, lat, lon, fromCache = true))
        }
        return pickBestMatch(title, lat, lon, candidates)
    }

    /**
     * まず完全オフラインDBを即時照合し、未収録かつオンラインの場合のみ Wikipedia REST API で補完・自動キャッシュする。
     */
    suspend fun lookupSpotSummary(
        context: Context,
        title: String,
        lat: Double,
        lon: Double,
        allowOnlineFallback: Boolean = true
    ): WikiSpotSummary? = withContext(Dispatchers.IO) {
        lookupOffline(context, title, lat, lon)?.let { return@withContext it }
        if (!allowOnlineFallback || isGenericOrAddressTitle(title)) return@withContext null

        val fetched = fetchOnlineSummaryAndVerify(title, lat, lon) ?: return@withContext null
        saveToCache(context, fetched)
        fetched
    }

    private fun fetchOnlineSummaryAndVerify(
        rawTitle: String,
        lat: Double,
        lon: Double
    ): WikiSpotSummary? {
        val cleanTitle = Normalizer.normalize(rawTitle, Normalizer.Form.NFKC).trim()
        if (cleanTitle.length < 2) return null
        val encoded = URLEncoder.encode(cleanTitle.replace(' ', '_'), "UTF-8")
        val url = URL("https://ja.wikipedia.org/api/rest_v1/page/summary/$encoded")
        var conn: HttpURLConnection? = null
        return try {
            conn = (url.openConnection() as HttpURLConnection).apply {
                connectTimeout = 2800
                readTimeout = 2800
                setRequestProperty("User-Agent", USER_AGENT)
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return null
            val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val json = JSONObject(body)
            if (json.optString("type") == "disambiguation") return null
            val pageId = json.optLong("pageid", 0L)
            val title = json.optString("title").trim()
            val summary = trimSummary(json.optString("extract"))
            if (pageId <= 0L || title.isBlank() || summary.isBlank()) return null

            val coords = json.optJSONObject("coordinates")
            val artLat: Double
            val artLon: Double
            if (coords != null && coords.has("lat") && coords.has("lon")) {
                artLat = coords.optDouble("lat", lat)
                artLon = coords.optDouble("lon", lon)
                // 同名の別地域スポットによる誤爆を防止（3.5km以内のみ採用）
                if (haversineMeters(lat, lon, artLat, artLon) > 3500.0) return null
            } else {
                // 座標のない一般名詞（例:「ファミリーマート」「スターバックス」等）はスポット解説として出さない
                return null
            }

            WikiSpotSummary(
                pageId = pageId,
                title = title,
                summary = summary,
                lat = artLat,
                lon = artLon,
                category = "landmark",
                fromOnlineCache = true
            )
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun saveToCache(context: Context, item: WikiSpotSummary) {
        val db = ensureCacheDb(context) ?: return
        runCatching {
            db.execSQL(
                "INSERT OR REPLACE INTO wiki_spots(page_id, title, norm_title, lat, lon, category, summary) VALUES (?,?,?,?,?,?,?)",
                arrayOf<Any>(
                    item.pageId,
                    item.title,
                    normalizeTitle(item.title),
                    item.lat,
                    item.lon,
                    item.category,
                    item.summary
                )
            )
        }
    }
}

/**
 * Apple マップ風の軽量オフライン Wikipedia スポット解説カード。
 * タップで全文をスムーズに展開でき、CC BY-SA 4.0 出典表記と記事リンクを備える。
 */
@Composable
fun WikiSpotSummaryCard(
    wiki: WikiSpotSummary,
    spotTitle: String,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var expanded by remember(wiki.pageId) { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    val isDark = cs.surface.luminance() < 0.5f
    val accentTeal = if (isDark) Color(0xFF4DD0E1) else Color(0xFF006B77)
    val badgeBg = if (isDark) Color(0xFF1A3A40) else Color(0xFFDDF3F7)
    val canExpand = wiki.summary.length > 74

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize(animationSpec = tween(200, easing = FastOutSlowInEasing)),
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceVariant.copy(alpha = if (isDark) 0.42f else 0.50f),
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.65f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = canExpand) { expanded = !expanded }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Apple マップ風のミニマルな Wikipedia "W" モノグラムバッジ
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (isDark) Color(0xFF2B313B) else Color.White)
                        .padding(1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "W",
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp,
                        lineHeight = 13.sp,
                        color = cs.onSurface
                    )
                }
                Spacer(Modifier.width(7.dp))
                val headerLabel = if (OfflineWikiRepository.normalizeTitle(wiki.title) == OfflineWikiRepository.normalizeTitle(spotTitle)) {
                    "スポット概要"
                } else {
                    wiki.title
                }
                Text(
                    text = headerLabel,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (wiki.fromOnlineCache) "キャッシュ" else "オフライン",
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    color = accentTeal,
                    modifier = Modifier
                        .background(badgeBg, RoundedCornerShape(100.dp))
                        .padding(horizontal = 7.dp, vertical = 1.5.dp)
                )
            }

            Text(
                text = wiki.summary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp,
                color = cs.onSurface.copy(alpha = 0.88f),
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "出典: Wikipedia (CC BY-SA 4.0)",
                    fontSize = 10.5.sp,
                    color = cs.onSurfaceVariant
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (canExpand) {
                        Text(
                            text = if (expanded) "閉じる" else "もっと見る",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = accentTeal,
                            modifier = Modifier.clickable { expanded = !expanded }
                        )
                    }
                    Text(
                        text = "記事を開く",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = accentTeal,
                        modifier = Modifier.clickable {
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(wiki.articleUrl))
                                )
                            }
                        }
                    )
                }
            }
        }
    }
}
