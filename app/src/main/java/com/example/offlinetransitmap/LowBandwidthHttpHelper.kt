package com.example.offlinetransitmap

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * 128kbps などの低速・節約モード回線でも安定してリアルタイムデータを受信するための
 * 省帯域 HTTP 通信ヘルパー。
 *
 * - gzip 圧縮転送（Accept-Encoding: gzip + 自動展開）で通信量を約 1/5〜1/10 に削減
 * - ETag / If-Modified-Since（304 Not Modified）で未更新時の通信量を 0 バイト化
 * - キャリア側 128kbps 制限を含む低速回線を自動検出し、タイムアウト延長とポーリング間隔最適化を実施
 */
object LowBandwidthHttpHelper {

    sealed class FetchResult {
        data class Success(val bytes: ByteArray, val statusCode: Int, val wasGzipped: Boolean) : FetchResult()
        data object NotModified : FetchResult()
        data class Failure(val statusCode: Int, val message: String) : FetchResult()
    }

    private data class ConditionalHeaders(
        val etag: String?,
        val lastModified: String?
    )

    private val conditionalCache = ConcurrentHashMap<String, ConditionalHeaders>()

    @Volatile
    private var lastObservedKbps: Double = 0.0

    @Volatile
    private var lastObservedAtMs: Long = 0L

    fun lastObservedThroughputKbps(): Double = lastObservedKbps

    /**
     * 128kbps 低速回線では TCP 輻輳・タイムアウトを防ぎつつ RTT 待ちを短縮するため 2 並列、
     * 通常回線では 4 並列でリアルタイムフィードを取得する。
     */
    internal fun computeMaxConcurrentFetches(isLowBandwidth: Boolean): Int =
        if (isLowBandwidth) 2 else 4

    /**
     * 通信量の大きい `odpt:Train`（全列車位置JSON）を取得すべきかを判定する。
     * - 通常回線では常に取得（時刻表・発車標へのライブ遅延反映用）
     * - 128kbps 低速回線では「列車レーダー表示中」または「公共交通ナビ中」のみ取得し、
     *   平常時は超軽量な一括 `odpt:TrainInformation`（数KB）のみで高速同期する。
     */
    internal fun shouldFetchHeavyTrainPositions(
        isLowBandwidth: Boolean,
        isHobbyRadarActive: Boolean,
        isNavigating: Boolean
    ): Boolean = !isLowBandwidth || isHobbyRadarActive || isNavigating

    /**
     * 帯域に応じて今回ポーリングする事業者スラッグを選択する。
     * - 通常回線: 優先事業者を先頭に全事業者を返す
     * - 128kbps 低速回線: 優先事業者を必ず含めつつ、最大 `lowBwLimit` 社に絞り込み、
     *   残りの事業者は `rotationCursor` で均等にローテーション取得する。
     */
    internal fun selectOperatorsForBandwidth(
        allSlugs: List<String>,
        prioritySlugs: Set<String>,
        isLowBandwidth: Boolean,
        lowBwLimit: Int = 5,
        rotationCursor: Int = 0
    ): List<String> {
        if (allSlugs.isEmpty()) return emptyList()
        val prioritized = allSlugs.filter { it in prioritySlugs }
        val others = allSlugs.filter { it !in prioritySlugs }
        if (!isLowBandwidth || lowBwLimit <= 0 || allSlugs.size <= lowBwLimit) {
            return prioritized + others
        }
        val result = ArrayList<String>(lowBwLimit)
        for (slug in prioritized) {
            if (result.size >= lowBwLimit) break
            result.add(slug)
        }
        val remainingSlots = lowBwLimit - result.size
        if (remainingSlots > 0 && others.isNotEmpty()) {
            val start = ((rotationCursor % others.size) + others.size) % others.size
            for (i in 0 until minOf(remainingSlots, others.size)) {
                result.add(others[(start + i) % others.size])
            }
        }
        return result
    }

    /**
     * OSの帯域推定値または直近の実測スループットから低速回線（128kbps〜512kbps級）かを判定
     */
    fun isLowBandwidthNetwork(context: Context?): Boolean {
        val now = System.currentTimeMillis()
        if (lastObservedAtMs > 0L && (now - lastObservedAtMs) < 180_000L && lastObservedKbps in 1.0..320.0) {
            return true
        }
        if (context == null) return false
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return@runCatching false
            val net = cm.activeNetwork ?: return@runCatching false
            val caps = cm.getNetworkCapabilities(net) ?: return@runCatching false
            val downKbps = caps.linkDownstreamBandwidthKbps
            downKbps in 1..512
        }.getOrDefault(false)
    }

    /**
     * 回線速度・画面状況に応じた推奨リアルタイム更新間隔（ms）
     * - 5G/LTEモデムがRRC Idleに入って電力を節約できるよう、通常は60秒間隔を基本とする
     * - 趣味モードの列車レーダー表示中は30秒（省電力時は60秒）
     * - 公共交通ナビ中は120秒（省電力時は180秒）
     * - 低速回線時は最低120秒
     */
    internal fun computeRecommendedPollIntervalMs(
        isLowBandwidth: Boolean,
        isNavigating: Boolean = false,
        isHobbyRadarActive: Boolean = false,
        batterySaverMode: Boolean = false
    ): Long {
        val base = when {
            isHobbyRadarActive -> if (batterySaverMode) 60_000L else 30_000L
            isNavigating -> if (batterySaverMode) 180_000L else 120_000L
            else -> if (batterySaverMode) 120_000L else 60_000L
        }
        return if (isLowBandwidth) maxOf(base, 120_000L) else base
    }

    fun recommendedOdptPollIntervalMs(
        context: Context?,
        isNavigating: Boolean = false,
        isHobbyRadarActive: Boolean = false,
        batterySaverMode: Boolean = false
    ): Long {
        return computeRecommendedPollIntervalMs(
            isLowBandwidth = isLowBandwidthNetwork(context),
            isNavigating = isNavigating,
            isHobbyRadarActive = isHobbyRadarActive,
            batterySaverMode = batterySaverMode
        )
    }

    /**
     * 帯域に応じた (connectTimeoutMs, readTimeoutMs) を返す純粋関数
     */
    internal fun resolveTimeoutsMs(isLowBandwidth: Boolean, attempt: Int): Pair<Int, Int> {
        return if (isLowBandwidth || attempt > 0) {
            Pair(20_000, 45_000)
        } else {
            Pair(12_000, 25_000)
        }
    }

    /**
     * GZIPマジックバイト (0x1F 0x8B) を判定し、必要なら展開する純粋関数
     */
    internal fun decodeMaybeGzip(rawBytes: ByteArray, contentEncoding: String?): Pair<ByteArray, Boolean> {
        val headerGzip = contentEncoding?.contains("gzip", ignoreCase = true) == true
        val magicGzip = rawBytes.size >= 2 &&
            (rawBytes[0].toInt() and 0xFF) == 0x1F &&
            (rawBytes[1].toInt() and 0xFF) == 0x8B
        if (!headerGzip && !magicGzip) return Pair(rawBytes, false)
        return runCatching {
            GZIPInputStream(rawBytes.inputStream()).use { gis ->
                Pair(gis.readBytes(), true)
            }
        }.getOrElse {
            Pair(rawBytes, false)
        }
    }

    fun fetchBytes(
        context: Context?,
        url: String,
        cacheKey: String? = null,
        maxRetries: Int = 1
    ): FetchResult {
        val lowBw = isLowBandwidthNetwork(context)
        var lastCode = 0
        var lastMsg = ""

        for (attempt in 0..maxRetries) {
            var conn: HttpURLConnection? = null
            try {
                val (connectMs, readMs) = resolveTimeoutsMs(lowBw, attempt)
                conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = connectMs
                    readTimeout = readMs
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "OfflineTransitMap/1.0")
                    setRequestProperty("Accept-Encoding", "gzip")
                    setRequestProperty("Connection", "keep-alive")
                    if (cacheKey != null) {
                        conditionalCache[cacheKey]?.let { ch ->
                            if (!ch.etag.isNullOrBlank()) setRequestProperty("If-None-Match", ch.etag)
                            if (!ch.lastModified.isNullOrBlank()) setRequestProperty("If-Modified-Since", ch.lastModified)
                        }
                    }
                }

                val code = conn.responseCode
                lastCode = code

                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    return FetchResult.NotModified
                }

                if (code in 200..299) {
                    val t0 = System.nanoTime()
                    val rawOut = ByteArrayOutputStream(16384)
                    val buf = ByteArray(8192)
                    BufferedInputStream(conn.inputStream, 8192).use { input ->
                        while (true) {
                            val n = input.read(buf)
                            if (n == -1) break
                            if (n > 0) rawOut.write(buf, 0, n)
                        }
                    }
                    val elapsedMs = ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
                    val rawBytes = rawOut.toByteArray()
                    // 4KB以上の転送で実測スループット(kbps)を計測し、キャリア側128kbps制限も自動検出
                    if (rawBytes.size >= 4096) {
                        val kbps = (rawBytes.size * 8.0) / elapsedMs.toDouble()
                        lastObservedKbps = kbps
                        lastObservedAtMs = System.currentTimeMillis()
                    }

                    val contentEnc = conn.contentEncoding
                    val looksGzip = contentEnc?.contains("gzip", ignoreCase = true) == true ||
                        (rawBytes.size >= 2 && (rawBytes[0].toInt() and 0xFF) == 0x1F && (rawBytes[1].toInt() and 0xFF) == 0x8B)
                    val (decoded, wasGzip) = decodeMaybeGzip(rawBytes, contentEnc)
                    if (looksGzip && !wasGzip) {
                        lastMsg = "GZIP展開失敗（データ破損または途中切断）"
                        continue
                    }

                    if (cacheKey != null) {
                        val etag = conn.getHeaderField("ETag")
                        val lm = conn.getHeaderField("Last-Modified")
                        if (!etag.isNullOrBlank() || !lm.isNullOrBlank()) {
                            conditionalCache[cacheKey] = ConditionalHeaders(etag, lm)
                        }
                    }

                    return FetchResult.Success(decoded, code, wasGzip)
                }

                runCatching { conn.errorStream?.close() }
                lastMsg = "HTTP $code"
                // 4xx はリトライ不要
                if (code in 400..499) {
                    return FetchResult.Failure(code, lastMsg)
                }
            } catch (e: Exception) {
                lastMsg = e.message ?: e.javaClass.simpleName
            } finally {
                runCatching { conn?.disconnect() }
            }

            if (attempt < maxRetries) {
                try {
                    Thread.sleep(700L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
        }
        return FetchResult.Failure(lastCode, lastMsg)
    }
}
