package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.PriorityQueue
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * 実際の鉄道線路（OpenStreetMap / PMTiles の railway ジオメトリ）に沿った
 * 列車経路のポリライン生成と距離計算を行うルーター。
 *
 * - 進行方向を考慮したエッジ状態 A* により、駅間での180°折り返し・側線往復を数学的に排除
 * - 駅座標の直交射影トリミングにより、駅手前・駅通過後の往復スパイクを除去
 * - 結合後ポリラインの往復サニタイズにより、LCD進捗・残距離計算の異常を防止
 */
class RailRouter(private val db: SQLiteDatabase) {

    companion object {
        private const val TAG = "RailRouter"
        private const val DB_NAME = "railways.db"
        private const val RAILWAYS_DB_VERSION = 3
        private const val GRID_CELL_DEG = 0.01 // 約1.1km

        @Volatile
        private var instance: RailRouter? = null

        fun getInstance(context: Context): RailRouter? {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                try {
                    val dbDir = context.getExternalFilesDir("railways") ?: context.filesDir
                    val file = File(dbDir, DB_NAME)
                    val prefs = context.getSharedPreferences("rail_router_prefs", Context.MODE_PRIVATE)
                    val installedVersion = prefs.getInt("railways_db_installed_version", -1)

                    val assetStream = try {
                        context.assets.open("bootstrap/$DB_NAME")
                    } catch (_: Exception) {
                        null
                    }

                    if (assetStream != null) {
                        val assetLength = try {
                            context.assets.openFd("bootstrap/$DB_NAME").use { it.length }
                        } catch (_: Exception) {
                            -1L
                        }

                        val needsCopy = !file.exists() ||
                                installedVersion != RAILWAYS_DB_VERSION ||
                                (assetLength > 0 && file.length() != assetLength)

                        if (needsCopy) {
                            file.parentFile?.mkdirs()
                            val tempFile = File(dbDir, "$DB_NAME.tmp")
                            if (tempFile.exists()) tempFile.delete()
                            assetStream.use { input ->
                                FileOutputStream(tempFile).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (file.exists()) file.delete()
                            val renamed = tempFile.renameTo(file)
                            if (renamed) {
                                prefs.edit().putInt("railways_db_installed_version", RAILWAYS_DB_VERSION).apply()
                            }
                        } else {
                            assetStream.close()
                        }
                    }

                    if (!file.exists()) return null

                    val db = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                    val router = RailRouter(db)
                    instance = router
                    return router
                } catch (e: Exception) {
                    android.util.Log.e(TAG, "Failed to open railways database", e)
                    return null
                }
            }
        }

        private fun coordPairKey(
            p1: Pair<Double, Double>,
            p2: Pair<Double, Double>,
            lineHint: String = "",
            operatorHint: String = ""
        ): Long {
            val y1 = (p1.first * 10000.0).toLong()
            val x1 = (p1.second * 10000.0).toLong()
            val y2 = (p2.first * 10000.0).toLong()
            val x2 = (p2.second * 10000.0).toLong()
            var h = 17L
            h = h * 31L + y1
            h = h * 31L + x1
            h = h * 31L + y2
            h = h * 31L + x2
            h = h * 31L + lineHint.hashCode().toLong()
            h = h * 31L + operatorHint.hashCode().toLong()
            return h
        }

        /** 路線名ヒントから OSM/PMTiles エッジ名照合用の正規化トークンを抽出する */
        internal fun extractLineTokens(lineHint: String, operatorHint: String = ""): List<String> {
            val tokens = LinkedHashSet<String>()
            val raw = lineHint.trim()
            if (raw.isNotBlank()) {
                tokens.add(raw)
                val base = raw
                    .replace("JR東日本", "")
                    .replace("JR", "")
                    .replace("快速", "")
                    .replace("特別快速", "")
                    .replace("通勤快速", "")
                    .replace("各駅停車", "")
                    .replace("普通", "")
                    .replace("急行", "")
                    .replace("準急", "")
                    .replace("特急", "")
                    .replace("(", "")
                    .replace(")", "")
                    .trim()
                if (base.length >= 2) tokens.add(base)
                if (base.endsWith("線") && base.length >= 3) {
                    val stem = base.dropLast(1)
                    tokens.add(stem)
                    if (stem == "中央") {
                        tokens.add("中央本線")
                        tokens.add("中央緩行")
                    }
                }
            }
            val op = operatorHint.trim()
            if (op.length >= 2) tokens.add(op)
            return tokens.filter { it.length >= 2 }
        }

        internal fun unitVectorMeters(
            lat1: Double, lon1: Double,
            lat2: Double, lon2: Double
        ): Pair<Double, Double>? {
            val dy = (lat2 - lat1) * 110540.0
            val dx = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) * 0.5)) * 111320.0
            val len = hypot(dx, dy)
            if (len < 1e-6) return null
            return Pair(dx / len, dy / len)
        }

        internal data class SegmentProjection(
            val lat: Double,
            val lon: Double,
            val t: Double,
            val distMeters: Double
        )

        internal fun projectPointOntoSegment(
            py: Double, px: Double,
            ay: Double, ax: Double,
            by: Double, bx: Double
        ): SegmentProjection {
            val cosLat = cos(Math.toRadians((ay + by) * 0.5))
            val dy = by - ay
            val dx = (bx - ax) * cosLat
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-14) {
                return SegmentProjection(ay, ax, 0.0, calcDistanceMeters(py, px, ay, ax).toDouble())
            }
            val t = ((((px - ax) * cosLat) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            val projY = ay + t * (by - ay)
            val projX = ax + t * (bx - ax)
            return SegmentProjection(projY, projX, t, calcDistanceMeters(py, px, projY, projX).toDouble())
        }

        /**
         * 線路ポリラインの始端・終端を駅座標 p1 / p2 の直交射影点にトリミングし、
         * 駅手前・通過後の折り返しスパイクを完全に除去する（Pure Kotlin・単体テスト可能）。
         */
        internal fun trimEndpointsToStations(
            rawPts: List<Pair<Double, Double>>,
            p1: Pair<Double, Double>,
            p2: Pair<Double, Double>
        ): List<Pair<Double, Double>> {
            if (rawPts.size < 2) return rawPts

            // 始端側: 先頭 850m 範囲から p1 に最も近い線分射影点を探す
            var bestStartIdx = 0
            var bestStartProj = SegmentProjection(rawPts[0].first, rawPts[0].second, 0.0, Double.MAX_VALUE)
            var acc = 0.0
            for (i in 0 until rawPts.size - 1) {
                val a = rawPts[i]
                val b = rawPts[i + 1]
                val proj = projectPointOntoSegment(p1.first, p1.second, a.first, a.second, b.first, b.second)
                if (proj.distMeters < bestStartProj.distMeters) {
                    bestStartProj = proj
                    bestStartIdx = i
                }
                acc += calcDistanceMeters(a.first, a.second, b.first, b.second)
                if (acc > 850.0) break
            }

            val startTrimmed = ArrayList<Pair<Double, Double>>(rawPts.size)
            startTrimmed.add(Pair(bestStartProj.lat, bestStartProj.lon))
            for (i in (bestStartIdx + 1) until rawPts.size) {
                startTrimmed.add(rawPts[i])
            }
            if (startTrimmed.size < 2) return rawPts

            // 終端側: 末尾 850m 範囲から p2 に最も近い線分射影点を探す
            var bestEndIdx = startTrimmed.size - 2
            var bestEndProj = SegmentProjection(
                startTrimmed.last().first,
                startTrimmed.last().second,
                1.0,
                Double.MAX_VALUE
            )
            acc = 0.0
            for (i in (startTrimmed.size - 2) downTo 0) {
                val a = startTrimmed[i]
                val b = startTrimmed[i + 1]
                val proj = projectPointOntoSegment(p2.first, p2.second, a.first, a.second, b.first, b.second)
                if (proj.distMeters < bestEndProj.distMeters) {
                    bestEndProj = proj
                    bestEndIdx = i
                }
                acc += calcDistanceMeters(a.first, a.second, b.first, b.second)
                if (acc > 850.0) break
            }

            val result = ArrayList<Pair<Double, Double>>(bestEndIdx + 2)
            for (i in 0..bestEndIdx) {
                result.add(startTrimmed[i])
            }
            result.add(Pair(bestEndProj.lat, bestEndProj.lon))
            return result
        }

        /**
         * ポリラインから重複点（2m未満）と急角度の往復・折り返しスパイク（>115°）を除去する。
         * LCD 進捗計算や残距離計算がジグザグ往復で狂うのを防ぐ（Pure Kotlin・単体テスト可能）。
         */
        internal fun sanitizeRailPolyline(rawPts: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
            if (rawPts.size < 2) return rawPts
            // 1. 微小重複点の除去
            var pts = ArrayList<Pair<Double, Double>>(rawPts.size)
            for (pt in rawPts) {
                if (pts.isEmpty() || calcDistanceMeters(pts.last().first, pts.last().second, pt.first, pt.second) >= 2) {
                    pts.add(pt)
                }
            }
            if (pts.size < 3) return pts

            // 2. 往復ヘアピン・スパイク（cosTheta < -0.42 ≒ 115°超の急反転）を反復除去
            repeat(6) {
                var changed = false
                val next = ArrayList<Pair<Double, Double>>(pts.size)
                var i = 0
                while (i < pts.size) {
                    if (next.size >= 1 && i + 1 < pts.size) {
                        val a = next.last()
                        val b = pts[i]
                        val c = pts[i + 1]
                        val v1 = unitVectorMeters(a.first, a.second, b.first, b.second)
                        val v2 = unitVectorMeters(b.first, b.second, c.first, c.second)
                        if (v1 != null && v2 != null) {
                            val cosTheta = v1.first * v2.first + v1.second * v2.second
                            if (cosTheta < -0.42) {
                                // b で鋭く折り返している（往復スパイク）→ b をスキップして直進に修復
                                changed = true
                                i++
                                continue
                            }
                        }
                    }
                    if (next.isEmpty() || calcDistanceMeters(next.last().first, next.last().second, pts[i].first, pts[i].second) >= 2) {
                        next.add(pts[i])
                    }
                    i++
                }
                pts = next
                if (!changed || pts.size < 3) return@repeat
            }

            // 3. 2頂点幅の Z 字往復（a -> b -> c -> d で b->c が逆行して d が進行方向に戻るパターン）を検出・解消
            if (pts.size >= 4) {
                val cleaned = ArrayList<Pair<Double, Double>>(pts.size)
                var i = 0
                while (i < pts.size) {
                    if (cleaned.size >= 1 && i + 2 < pts.size) {
                        val a = cleaned.last()
                        val b = pts[i]
                        val c = pts[i + 1]
                        val d = pts[i + 2]
                        val vab = unitVectorMeters(a.first, a.second, b.first, b.second)
                        val vbc = unitVectorMeters(b.first, b.second, c.first, c.second)
                        val vcd = unitVectorMeters(c.first, c.second, d.first, d.second)
                        if (vab != null && vbc != null && vcd != null) {
                            val dot1 = vab.first * vbc.first + vab.second * vbc.second
                            val dot2 = vbc.first * vcd.first + vbc.second * vcd.second
                            val bcLen = calcDistanceMeters(b.first, b.second, c.first, c.second)
                            if (dot1 < -0.35 && dot2 < -0.35 && bcLen <= 250) {
                                // b->c の短い逆行を飛ばして a -> d を滑らかに接続
                                i += 2
                                continue
                            }
                        }
                    }
                    cleaned.add(pts[i])
                    i++
                }
                pts = cleaned
            }

            return pts
        }

        internal fun polylineLengthMeters(pts: List<Pair<Double, Double>>): Int {
            if (pts.size < 2) return 0
            var total = 0
            for (i in 0 until pts.size - 1) {
                total += calcDistanceMeters(pts[i].first, pts[i].second, pts[i + 1].first, pts[i + 1].second)
            }
            return total
        }
    }

    private data class RailNode(val id: Long, val lat: Double, val lon: Double)
    private data class RailEdge(val toNode: Long, val distMeters: Int, val name: String)
    private data class EdgeStateKey(val prevNodeId: Long, val currNodeId: Long)

    private data class SearchState(
        val prevNodeId: Long,
        val nodeId: Long,
        val cost: Double,
        val estimatedTotal: Double
    ) : Comparable<SearchState> {
        override fun compareTo(other: SearchState): Int =
            this.estimatedTotal.compareTo(other.estimatedTotal)
    }

    // 駅間線路セグメントの LRU キャッシュ (上限500件)
    private val railSegmentCache = Collections.synchronizedMap(
        object : LinkedHashMap<Long, List<Pair<Double, Double>>>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, List<Pair<Double, Double>>>?): Boolean = size > 500
        }
    )

    fun close() {
        synchronized(Companion) {
            if (instance === this) instance = null
        }
        try {
            if (db.isOpen) db.close()
        } catch (_: Exception) {}
    }

    // 最寄りの線路ノードを検索 (最大600m以内)
    fun findNearestNode(lat: Double, lon: Double): Pair<Long, Int>? {
        val candidates = findCandidateNodes(lat, lon, lineHint = "", maxDist = 600, maxCount = 1)
        return candidates.firstOrNull()?.let { Pair(it.first, it.second) }
    }

    /**
     * 指定座標周辺の線路ノード候補を検索。
     * 複線・複々線（上下線・急行線・緩行線）のいずれの軌道も取りこぼさないよう、
     * 路線名一致ノードと最寄りノードの両方からバランスよく候補を返す。
     */
    fun findCandidateNodes(
        lat: Double,
        lon: Double,
        lineHint: String = "",
        operatorHint: String = "",
        maxDist: Int = 750,
        maxCount: Int = 16
    ): List<Triple<Long, Int, Pair<Double, Double>>> {
        val y = (lat / GRID_CELL_DEG).toInt()
        val x = (lon / GRID_CELL_DEG).toInt()

        val gridKeys = ArrayList<Int>(9)
        for (dy in -1..1) {
            for (dx in -1..1) {
                gridKeys.add((((y + dy) and 0xFFFF) shl 16) or ((x + dx) and 0xFFFF))
            }
        }

        val inClause = gridKeys.joinToString(",")
        val cursor = try {
            db.rawQuery("SELECT id, lat, lon FROM rail_nodes WHERE grid IN ($inClause)", null)
        } catch (_: Exception) {
            null
        } ?: return emptyList()

        val rawList = ArrayList<Triple<Long, Int, Pair<Double, Double>>>()

        cursor.use {
            val idCol = it.getColumnIndexOrThrow("id")
            val latCol = it.getColumnIndexOrThrow("lat")
            val lonCol = it.getColumnIndexOrThrow("lon")
            while (it.moveToNext()) {
                val nid = it.getLong(idCol)
                val nLat = it.getDouble(latCol)
                val nLon = it.getDouble(lonCol)
                val d = calcDistanceMeters(lat, lon, nLat, nLon)
                if (d <= maxDist) {
                    rawList.add(Triple(nid, d, Pair(nLat, nLon)))
                }
            }
        }

        if (rawList.isEmpty()) return emptyList()
        rawList.sortBy { it.second }

        val tokens = extractLineTokens(lineHint, operatorHint)
        if (tokens.isEmpty()) {
            return rawList.take(maxCount)
        }

        // 近傍上位60ノードに対してエッジ路線名を照合
        val topPool = rawList.take(60)
        val scoredList = topPool.map { item ->
            val nid = item.first
            var matchScore = 0
            try {
                db.rawQuery(
                    "SELECT name FROM rail_edges WHERE u = $nid OR v = $nid LIMIT 6",
                    null
                ).use { ec ->
                    val nameCol = ec.getColumnIndex("name")
                    while (ec.moveToNext()) {
                        val eName = if (nameCol >= 0) ec.getString(nameCol) ?: "" else ""
                        if (eName.isNotBlank() && tokens.any { tok -> eName.contains(tok) }) {
                            matchScore = 2
                            break
                        }
                    }
                }
            } catch (_: Exception) {}
            Pair(matchScore, item)
        }.sortedWith(
            compareByDescending<Pair<Int, Triple<Long, Int, Pair<Double, Double>>>> { it.first }
                .thenBy { it.second.second }
        )

        val chosen = ArrayList<Triple<Long, Int, Pair<Double, Double>>>(maxCount + 6)
        val seenIds = HashSet<Long>()
        for ((_, item) in scoredList) {
            if (chosen.size >= maxCount) break
            if (seenIds.add(item.first)) {
                chosen.add(item)
            }
        }
        // エッジ名が空や別表記の並行軌道も確実に拾えるよう最寄り6ノードを保証追加
        for (item in rawList.take(6)) {
            if (seenIds.add(item.first)) {
                chosen.add(item)
            }
        }
        return chosen
    }

    // 点 (py, px) から線分 (ay, ax)-(by, bx) までの二乗距離（度単位）
    private fun pointToSegmentDistSqDeg(
        py: Double, px: Double,
        ay: Double, ax: Double,
        by: Double, bx: Double
    ): Double {
        val dy = by - ay
        val dx = bx - ax
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) {
            val ey = py - ay
            val ex = px - ax
            return ex * ex + ey * ey
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        val ex = px - projX
        val ey = py - projY
        return ex * ex + ey * ey
    }

    /**
     * 2駅間の線路経路を「進行方向・旋回角制約付き A*」で探索し、
     * 折り返しや駅前後スパイクのない実線路ポリラインを生成する。
     */
    fun route(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        lineHint: String = "",
        operatorHint: String = ""
    ): List<Pair<Double, Double>>? {
        val p1 = Pair(originLat, originLon)
        val p2 = Pair(destLat, destLon)
        val key = coordPairKey(p1, p2, lineHint, operatorHint)
        val cached = railSegmentCache[key]
        if (cached != null) return cached.takeIf { it.isNotEmpty() }

        val directMeters = calcDistanceMeters(originLat, originLon, destLat, destLon)
        if (directMeters < 30) {
            val trivial = listOf(p1, p2)
            railSegmentCache[key] = trivial
            return trivial
        }
        if (directMeters > 80000) {
            railSegmentCache[key] = emptyList()
            return null
        }

        val startCandidates = findCandidateNodes(originLat, originLon, lineHint, operatorHint, maxDist = 750, maxCount = 16)
        val goalCandidates = findCandidateNodes(destLat, destLon, lineHint, operatorHint, maxDist = 750, maxCount = 16)
        if (startCandidates.isEmpty() || goalCandidates.isEmpty()) {
            railSegmentCache[key] = emptyList()
            return null
        }

        val tokens = extractLineTokens(lineHint, operatorHint)
        val goalDistMap = HashMap<Long, Double>(goalCandidates.size * 2)
        for (g in goalCandidates) {
            goalDistMap[g.first] = g.second.toDouble()
        }

        // 直線コリドー内の線路ノード・エッジのみを展開しメモリ消費を抑える
        val margin = when {
            directMeters <= 5000 -> 0.026
            directMeters <= 15000 -> 0.035
            else -> 0.045
        }
        val minLat = minOf(originLat, destLat) - margin
        val maxLat = maxOf(originLat, destLat) + margin
        val minLon = minOf(originLon, destLon) - margin
        val maxLon = maxOf(originLon, destLon) + margin

        val yMin = (minLat / GRID_CELL_DEG).toInt()
        val yMax = (maxLat / GRID_CELL_DEG).toInt()
        val xMin = (minLon / GRID_CELL_DEG).toInt()
        val xMax = (maxLon / GRID_CELL_DEG).toInt()

        val corridorDeg = margin + GRID_CELL_DEG * 1.5
        val corridorSq = corridorDeg * corridorDeg

        val gridKeySet = HashSet<Int>()
        for (y in yMin..yMax) {
            val cLat = (y + 0.5) * GRID_CELL_DEG
            for (x in xMin..xMax) {
                val cLon = (x + 0.5) * GRID_CELL_DEG
                if (pointToSegmentDistSqDeg(cLat, cLon, originLat, originLon, destLat, destLon) <= corridorSq) {
                    gridKeySet.add(((y and 0xFFFF) shl 16) or (x and 0xFFFF))
                }
            }
        }

        val gridKeys = gridKeySet.toList()
        if (gridKeys.isEmpty() || gridKeys.size > 480) {
            railSegmentCache[key] = emptyList()
            return null
        }

        val nodesMap = HashMap<Long, RailNode>(gridKeys.size * 32)
        for (chunk in gridKeys.chunked(200)) {
            val inClause = chunk.joinToString(",")
            val nodeCursor = try {
                db.rawQuery("SELECT id, lat, lon FROM rail_nodes WHERE grid IN ($inClause)", null)
            } catch (_: Exception) {
                null
            } ?: continue

            nodeCursor.use {
                val idCol = it.getColumnIndexOrThrow("id")
                val latCol = it.getColumnIndexOrThrow("lat")
                val lonCol = it.getColumnIndexOrThrow("lon")
                while (it.moveToNext()) {
                    val nid = it.getLong(idCol)
                    nodesMap[nid] = RailNode(nid, it.getDouble(latCol), it.getDouble(lonCol))
                }
            }
        }

        for (item in startCandidates + goalCandidates) {
            val nid = item.first
            if (!nodesMap.containsKey(nid)) {
                nodesMap[nid] = RailNode(nid, item.third.first, item.third.second)
            }
        }

        val rawEdges = ArrayList<Pair<Triple<Long, Long, Int>, String>>()
        val missingNodeIds = HashSet<Long>()
        for (chunk in gridKeys.chunked(200)) {
            val inClause = chunk.joinToString(",")
            val edgeCursor = try {
                db.rawQuery("SELECT u, v, dist_m, name FROM rail_edges WHERE grid IN ($inClause)", null)
            } catch (_: Exception) {
                null
            } ?: continue

            edgeCursor.use {
                val uCol = it.getColumnIndexOrThrow("u")
                val vCol = it.getColumnIndexOrThrow("v")
                val distCol = it.getColumnIndexOrThrow("dist_m")
                val nameCol = it.getColumnIndex("name")
                while (it.moveToNext()) {
                    val u = it.getLong(uCol)
                    val v = it.getLong(vCol)
                    val d = it.getInt(distCol)
                    val nm = if (nameCol >= 0) it.getString(nameCol) ?: "" else ""
                    rawEdges.add(Pair(Triple(u, v, d), nm))
                    if (!nodesMap.containsKey(u)) missingNodeIds.add(u)
                    if (!nodesMap.containsKey(v)) missingNodeIds.add(v)
                }
            }
        }

        if (missingNodeIds.isNotEmpty()) {
            for (chunk in missingNodeIds.chunked(200)) {
                val inClause = chunk.joinToString(",")
                val cursor = try {
                    db.rawQuery("SELECT id, lat, lon FROM rail_nodes WHERE id IN ($inClause)", null)
                } catch (_: Exception) { null } ?: continue
                cursor.use {
                    val idCol = it.getColumnIndexOrThrow("id")
                    val latCol = it.getColumnIndexOrThrow("lat")
                    val lonCol = it.getColumnIndexOrThrow("lon")
                    while (it.moveToNext()) {
                        val nid = it.getLong(idCol)
                        nodesMap[nid] = RailNode(nid, it.getDouble(latCol), it.getDouble(lonCol))
                    }
                }
            }
        }

        val adj = HashMap<Long, ArrayList<RailEdge>>(nodesMap.size)
        for ((triple, nm) in rawEdges) {
            val (u, v, d) = triple
            if (nodesMap.containsKey(u) && nodesMap.containsKey(v)) {
                adj.getOrPut(u) { ArrayList(3) }.add(RailEdge(v, d, nm))
                adj.getOrPut(v) { ArrayList(3) }.add(RailEdge(u, d, nm))
            }
        }

        // 進行方向・旋回角制約付き Edge-Directed A* 探索
        // 駅間の走行中に物理的に不可能な 100°超の急折り返し（ヘアピン往復）を禁止する
        val distMap = HashMap<EdgeStateKey, Double>(minOf(nodesMap.size * 2, 8192))
        val prevMap = HashMap<EdgeStateKey, EdgeStateKey>(minOf(nodesMap.size * 2, 8192))
        val pq = PriorityQueue<SearchState>(256)

        for (cand in startCandidates) {
            val nid = cand.first
            val startDist = cand.second.toDouble()
            val node = nodesMap[nid] ?: continue
            val h = calcDistanceMeters(node.lat, node.lon, destLat, destLon).toDouble() * 0.92
            val keyState = EdgeStateKey(-1L, nid)
            distMap[keyState] = startDist
            pq.add(SearchState(-1L, nid, startDist, startDist + h))
        }

        var bestFinalCost = Double.MAX_VALUE
        var bestFinalState: EdgeStateKey? = null
        var searchSteps = 0
        val maxSteps = 26000

        while (pq.isNotEmpty() && searchSteps < maxSteps) {
            searchSteps++
            val curr = pq.poll() ?: break
            if (curr.estimatedTotal >= bestFinalCost) break

            val currKey = EdgeStateKey(curr.prevNodeId, curr.nodeId)
            if (curr.cost > (distMap[currKey] ?: Double.MAX_VALUE)) continue

            val goalDist = goalDistMap[curr.nodeId]
            if (goalDist != null) {
                val totalWithGoal = curr.cost + goalDist
                if (totalWithGoal < bestFinalCost) {
                    bestFinalCost = totalWithGoal
                    bestFinalState = currKey
                }
            }

            val uNode = nodesMap[curr.nodeId] ?: continue
            val prevNode = if (curr.prevNodeId != -1L) nodesMap[curr.prevNodeId] else null
            val inVec = if (prevNode != null) {
                unitVectorMeters(prevNode.lat, prevNode.lon, uNode.lat, uNode.lon)
            } else null

            val edges = adj[curr.nodeId] ?: continue
            for (edge in edges) {
                val v = edge.toNode
                if (v == curr.prevNodeId) continue // 即時Uターン禁止
                val vNode = nodesMap[v] ?: continue

                var turnPenalty = 0.0
                if (inVec != null) {
                    val outVec = unitVectorMeters(uNode.lat, uNode.lon, vNode.lat, vNode.lon)
                    if (outVec != null) {
                        val cosTheta = inVec.first * outVec.first + inVec.second * outVec.second
                        if (cosTheta < -0.17) continue // 100°超の急折り返しは列車走行不可のため除外
                        if (cosTheta < 0.34) turnPenalty = 180.0 // 70°〜100°の急曲線を抑制
                    }
                }

                val lineMult = if (tokens.isNotEmpty() && edge.name.isNotBlank()) {
                    if (tokens.any { edge.name.contains(it) }) 0.92 else 1.15
                } else 1.0

                val nc = curr.cost + edge.distMeters * lineMult + turnPenalty
                val nextKey = EdgeStateKey(curr.nodeId, v)
                if (nc < (distMap[nextKey] ?: Double.MAX_VALUE)) {
                    distMap[nextKey] = nc
                    prevMap[nextKey] = currKey
                    val h = calcDistanceMeters(vNode.lat, vNode.lon, destLat, destLon).toDouble() * 0.92
                    pq.add(SearchState(curr.nodeId, v, nc, nc + h))
                }
            }
        }

        val finalState = bestFinalState
        if (finalState == null) {
            railSegmentCache[key] = emptyList()
            return null
        }

        // 経路復元
        val pathNodes = ArrayList<Long>()
        var trace: EdgeStateKey? = finalState
        while (trace != null && pathNodes.size < 5000) {
            pathNodes.add(trace.currNodeId)
            trace = prevMap[trace]
        }
        pathNodes.reverse()

        // 直線高架区間等で駅座標が始端/終端の外側隣接スパンに乗る場合、最大3エッジまで順方向に延長してから射影トリミング
        repeat(3) {
            if (pathNodes.size >= 2) {
                val s0 = pathNodes[0]
                val s1 = pathNodes[1]
                val n0 = nodesMap[s0]
                val n1 = nodesMap[s1]
                if (n0 != null && n1 != null) {
                    val curD = calcDistanceMeters(originLat, originLon, n0.lat, n0.lon).toDouble()
                    val vFwd = unitVectorMeters(n0.lat, n0.lon, n1.lat, n1.lon)
                    var bestPre: Long? = null
                    var bestPreD = curD
                    for (e in adj[s0].orEmpty()) {
                        val nb = e.toNode
                        if (nb == s1 || nb in pathNodes) continue
                        val nbNode = nodesMap[nb] ?: continue
                        val vBack = unitVectorMeters(nbNode.lat, nbNode.lon, n0.lat, n0.lon)
                        if (vFwd != null && vBack != null && (vFwd.first * vBack.first + vFwd.second * vBack.second) > 0.55) {
                            val proj = projectPointOntoSegment(originLat, originLon, nbNode.lat, nbNode.lon, n0.lat, n0.lon)
                            if (proj.distMeters < bestPreD - 1.5) {
                                bestPreD = proj.distMeters
                                bestPre = nb
                            }
                        }
                    }
                    if (bestPre != null) {
                        pathNodes.add(0, bestPre)
                    }
                }
            }
        }

        repeat(3) {
            if (pathNodes.size >= 2) {
                val e1 = pathNodes[pathNodes.size - 2]
                val e0 = pathNodes[pathNodes.size - 1]
                val n1 = nodesMap[e1]
                val n0 = nodesMap[e0]
                if (n1 != null && n0 != null) {
                    val curD = calcDistanceMeters(destLat, destLon, n0.lat, n0.lon).toDouble()
                    val vIn = unitVectorMeters(n1.lat, n1.lon, n0.lat, n0.lon)
                    var bestPost: Long? = null
                    var bestPostD = curD
                    for (e in adj[e0].orEmpty()) {
                        val nb = e.toNode
                        if (nb == e1 || nb in pathNodes) continue
                        val nbNode = nodesMap[nb] ?: continue
                        val vOut = unitVectorMeters(n0.lat, n0.lon, nbNode.lat, nbNode.lon)
                        if (vIn != null && vOut != null && (vIn.first * vOut.first + vIn.second * vOut.second) > 0.55) {
                            val proj = projectPointOntoSegment(destLat, destLon, n0.lat, n0.lon, nbNode.lat, nbNode.lon)
                            if (proj.distMeters < bestPostD - 1.5) {
                                bestPostD = proj.distMeters
                                bestPost = nb
                            }
                        }
                    }
                    if (bestPost != null) {
                        pathNodes.add(bestPost)
                    }
                }
            }
        }

        val rawRailPts = pathNodes.mapNotNull { nid ->
            nodesMap[nid]?.let { Pair(it.lat, it.lon) }
        }
        val trimmed = trimEndpointsToStations(rawRailPts, p1, p2)
        val cleaned = sanitizeRailPolyline(trimmed)

        // 異常迂回ガード: 実線路距離が直線距離に対して極端に長すぎる場合は無効扱いにして安全フォールバック
        val totalLen = polylineLengthMeters(cleaned)
        val maxReasonable = max((directMeters * 2.4).toInt(), directMeters + 2200)
        if (cleaned.size < 2 || totalLen > maxReasonable || totalLen < (directMeters * 0.45).toInt()) {
            railSegmentCache[key] = emptyList()
            return null
        }

        railSegmentCache[key] = cleaned
        return cleaned
    }

    /**
     * 鉄道区間の停車駅列（駅0, 駅1, 駅2...）を受け取り、
     * 駅間を実際の線路ジオメトリに沿って高精度に補間したポリラインを生成。
     * 線路データのない未収録区間がある場合は、その区間のみ Catmull-Rom スプライン補間に安全にフォールバック。
     */
    fun interpolateRailLegPath(
        rawStations: List<Pair<Double, Double>>,
        lineHint: String = "",
        operatorHint: String = ""
    ): List<Pair<Double, Double>> {
        if (rawStations.size < 2) return rawStations
        val result = ArrayList<Pair<Double, Double>>()

        for (i in 0 until rawStations.size - 1) {
            val st1 = rawStations[i]
            val st2 = rawStations[i + 1]

            val railSegment = route(st1.first, st1.second, st2.first, st2.second, lineHint, operatorHint)
            val segPoints = if (railSegment != null && railSegment.size >= 2) {
                railSegment
            } else {
                RouteSearcher.smoothRailPath(listOf(st1, st2))
            }

            if (result.isEmpty()) {
                result.addAll(segPoints)
            } else {
                // 前の駅間終端と次の駅間始端の接続部で重複や逆行スパイクが生じないよう滑らかに接続
                val startIdx = if (
                    calcDistanceMeters(result.last().first, result.last().second, segPoints.first().first, segPoints.first().second) < 5
                ) 1 else 0
                for (k in startIdx until segPoints.size) {
                    result.add(segPoints[k])
                }
            }
        }
        return sanitizeRailPolyline(result)
    }
}
