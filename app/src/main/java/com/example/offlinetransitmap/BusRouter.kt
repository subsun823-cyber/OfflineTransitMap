package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.FileOutputStream
import java.util.Collections
import java.util.PriorityQueue
import kotlin.math.abs

/**
 * バス専用オフライン道路ネットワークDB（bootstrap/bus_roads.db）を用いて、
 * バス停留所間を実際のバス走行道路（OSM route=bus・幹線・駅前ロータリー・山間県道）に沿って
 * 高精度・高速に補間する専用ルーター。
 *
 * - 西東京バス全エリア（八王子・高尾・恩方・陣馬・あきる野・五日市・日の出・檜原・数馬・
 *   福生・羽村・瑞穂・昭島・青梅・奥多摩・丹波山・小菅等）の完全OSM道路トポロジーを収録
 * - 関東全域（京王バス・神奈中バス・東武バス・都営バス等）のOSMバス路線＋幹線・停留所周辺道路を収録
 * - is_bus_route（OSM relation[route=bus]）優先、oneway 緩やか優先、角度ペナルティ付きA*により
 *   裏路地への逸脱やロータリー逆走、山間部での直線フォールバックを解消
 */
class BusRouter private constructor(
    private val db: SQLiteDatabase
) {

    companion object {
        private const val TAG = "BusRouter"
        private const val DB_NAME = "bus_roads.db"
        private const val BUS_ROADS_DB_VERSION = 1
        private const val GRID_CELL_DEG = 0.01 // 約1.1km
        private const val MAX_BUS_SEG_DIRECT_M = 15_000
        private const val MAX_SNAP_DISTANCE_M = 450

        @Volatile
        private var instance: BusRouter? = null

        fun open(context: Context): BusRouter? {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                return try {
                    val dbDir = context.getExternalFilesDir("bus_roads") ?: File(context.filesDir, "bus_roads")
                    if (!dbDir.exists()) dbDir.mkdirs()
                    val file = File(dbDir, DB_NAME)
                    val prefs = context.getSharedPreferences("bus_router_prefs", Context.MODE_PRIVATE)
                    val installedVersion = prefs.getInt("bus_roads_db_version", -1)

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
                            installedVersion != BUS_ROADS_DB_VERSION ||
                            (assetLength > 0L && file.length() != assetLength)

                        if (needsCopy) {
                            val tempFile = File(dbDir, "$DB_NAME.tmp")
                            if (tempFile.exists()) tempFile.delete()
                            assetStream.use { input ->
                                FileOutputStream(tempFile).use { output ->
                                    input.copyTo(output)
                                }
                            }
                            if (file.exists()) file.delete()
                            if (tempFile.renameTo(file)) {
                                prefs.edit().putInt("bus_roads_db_version", BUS_ROADS_DB_VERSION).apply()
                            }
                        } else {
                            assetStream.close()
                        }
                    }

                    if (!file.exists() || file.length() < 4096L) return null

                    val sqlite = SQLiteDatabase.openDatabase(file.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                    val created = BusRouter(sqlite)
                    instance = created
                    created
                } catch (e: Exception) {
                    android.util.Log.e(TAG, "Failed to open bus_roads.db", e)
                    null
                }
            }
        }

        fun reload(context: Context): BusRouter? {
            synchronized(this) {
                try {
                    instance?.close()
                } catch (_: Exception) {
                }
                instance = null
                return open(context)
            }
        }

        /**
         * 路線名・事業者名・種別・routeId からバス乗車レグかを確実に判定する。
         * 「はむらん」「ぐるりーんひのでちゃん」「はちバス」「るのバス」等のコミュニティバスも含める。
         */
        fun isBusTransitLeg(
            lineName: String,
            operatorLabel: String,
            trainType: String = "",
            routeId: String = ""
        ): Boolean {
            if (routeId.startsWith("NT_") || routeId.contains("Bus", ignoreCase = true)) return true
            if (lineName.contains("バス") || operatorLabel.contains("バス") || trainType.contains("バス")) return true
            val combined = "$operatorLabel $lineName"
            return combined.contains("はむらん") ||
                combined.contains("ひのでちゃん") ||
                combined.contains("ぐるりーん") ||
                combined.contains("はちバス") ||
                combined.contains("るのバス") ||
                combined.contains("ちゅうバス") ||
                combined.contains("ぶんバス") ||
                combined.contains("にこまる") ||
                combined.contains("ムーバス") ||
                combined.contains("くるリン") ||
                combined.contains("ミニバス")
        }

        /**
         * バス専用道路グラフにおけるエッジ1本あたりのコスト係数を計算する（単体テスト可能）。
         * - OSM route=bus (isBusRoute == 1) を最優先
         * - 主要幹線(1) > 都道/県道(2) > 高速/バイパス(0) > 市道(3) > 住宅街(4) > ロータリー/構内(5)
         * - 一方通行の逆走方向 (orientedOneway == -1) には緩やかなペナルティ（1.35倍）を付与し、
         *   分断せず正しい進行車線・ロータリー周回方向を選好させる
         */
        internal fun computeBusEdgeCostFactor(
            roadClass: Int,
            isBusRoute: Boolean,
            orientedOneway: Int
        ): Double {
            var factor = when {
                isBusRoute -> 0.65
                roadClass == 1 -> 0.78
                roadClass == 2 -> 0.84
                roadClass == 0 -> 0.90
                roadClass == 3 -> 0.94
                roadClass == 4 -> 1.06
                else -> 1.18
            }
            if (orientedOneway == -1) {
                factor *= 1.35
            }
            return factor
        }

        internal fun pointToSegmentDistSqDeg(
            px: Double, py: Double,
            ax: Double, ay: Double,
            bx: Double, by: Double
        ): Double {
            val dx = bx - ax
            val dy = by - ay
            val lenSq = dx * dx + dy * dy
            if (lenSq <= 1e-12) {
                val ex = px - ax
                val ey = py - ay
                return ex * ex + ey * ey
            }
            val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
            val projX = ax + t * dx
            val projY = ay + t * dy
            val ex = px - projX
            val ey = py - projY
            return ex * ex + ey * ey
        }
    }

    private data class BusNode(val id: Int, val lat: Double, val lon: Double)

    private data class BusEdge(
        val toNode: Int,
        val distMeters: Int,
        val roadClass: Int,
        val isBusRoute: Boolean,
        val orientedOneway: Int
    )

    private data class SearchState(
        val nodeId: Int,
        val cost: Double,
        val priority: Double
    ) : Comparable<SearchState> {
        override fun compareTo(other: SearchState): Int = priority.compareTo(other.priority)
    }

    private val segmentCache = Collections.synchronizedMap(
        object : LinkedHashMap<String, RoadRouteResult>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RoadRouteResult>?): Boolean {
                return size > 2000
            }
        }
    )

    fun close() {
        try {
            if (db.isOpen) db.close()
        } catch (_: Exception) {
        }
    }

    /**
     * 停留所間のバス道なりポリラインを探索する。
     * bus_roads.db 上で有効な道路経路が見つからない場合は null を返し、RoadRouter 側へフォールバック可能にする。
     */
    fun routeBusSegment(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double
    ): RoadRouteResult? {
        if (!db.isOpen) return null
        val directMeters = calcDistanceMeters(originLat, originLon, destLat, destLon)
        if (directMeters < 20 || directMeters > MAX_BUS_SEG_DIRECT_M) return null

        val cacheKey = "${(originLat * 10000).toInt()}_${(originLon * 10000).toInt()}_${(destLat * 10000).toInt()}_${(destLon * 10000).toInt()}"
        segmentCache[cacheKey]?.let { return it }

        return try {
            val margin = when {
                directMeters <= 800 -> 0.008
                directMeters <= 3000 -> 0.012
                directMeters <= 7000 -> 0.018
                else -> 0.025
            }
            val minLat = minOf(originLat, destLat) - margin
            val maxLat = maxOf(originLat, destLat) + margin
            val minLon = minOf(originLon, destLon) - margin
            val maxLon = maxOf(originLon, destLon) + margin

            val yMin = (minLat / GRID_CELL_DEG).toInt()
            val yMax = (maxLat / GRID_CELL_DEG).toInt()
            val xMin = (minLon / GRID_CELL_DEG).toInt()
            val xMax = (maxLon / GRID_CELL_DEG).toInt()

            val corridorRadiusDeg = margin + GRID_CELL_DEG * 1.1
            val corridorRadiusSq = corridorRadiusDeg * corridorRadiusDeg

            val gridKeySet = HashSet<Int>(64)
            for (y in yMin..yMax) {
                val cellLat = (y + 0.5) * GRID_CELL_DEG
                for (x in xMin..xMax) {
                    val cellLon = (x + 0.5) * GRID_CELL_DEG
                    if (pointToSegmentDistSqDeg(cellLat, cellLon, originLat, originLon, destLat, destLon) <= corridorRadiusSq) {
                        gridKeySet.add(((y and 0xFFFF) shl 16) or (x and 0xFFFF))
                    }
                }
            }
            fun addNeighborhood(lat: Double, lon: Double) {
                val cy = (lat / GRID_CELL_DEG).toInt()
                val cx = (lon / GRID_CELL_DEG).toInt()
                for (dy in -1..1) {
                    for (dx in -1..1) {
                        gridKeySet.add((((cy + dy) and 0xFFFF) shl 16) or ((cx + dx) and 0xFFFF))
                    }
                }
            }
            addNeighborhood(originLat, originLon)
            addNeighborhood(destLat, destLon)

            val gridKeys = gridKeySet.toList()
            if (gridKeys.isEmpty() || gridKeys.size > 240) return null

            val nodesMap = HashMap<Int, BusNode>(gridKeys.size * 64)
            for (chunk in gridKeys.chunked(200)) {
                val inClause = chunk.joinToString(",")
                db.rawQuery("SELECT id, lat, lon FROM bus_nodes WHERE grid IN ($inClause)", null).use { cur ->
                    val idCol = cur.getColumnIndexOrThrow("id")
                    val latCol = cur.getColumnIndexOrThrow("lat")
                    val lonCol = cur.getColumnIndexOrThrow("lon")
                    while (cur.moveToNext()) {
                        val id = cur.getInt(idCol)
                        nodesMap[id] = BusNode(id, cur.getDouble(latCol), cur.getDouble(lonCol))
                    }
                }
            }
            if (nodesMap.isEmpty()) return null

            val adj = HashMap<Int, ArrayList<BusEdge>>(nodesMap.size)
            for (chunk in gridKeys.chunked(200)) {
                val inClause = chunk.joinToString(",")
                db.rawQuery(
                    "SELECT u, v, dist_m, road_class, is_bus_route, oneway FROM bus_edges WHERE grid IN ($inClause)",
                    null
                ).use { cur ->
                    val uCol = cur.getColumnIndexOrThrow("u")
                    val vCol = cur.getColumnIndexOrThrow("v")
                    val dCol = cur.getColumnIndexOrThrow("dist_m")
                    val rcCol = cur.getColumnIndexOrThrow("road_class")
                    val busCol = cur.getColumnIndexOrThrow("is_bus_route")
                    val owCol = cur.getColumnIndexOrThrow("oneway")
                    while (cur.moveToNext()) {
                        val u = cur.getInt(uCol)
                        val v = cur.getInt(vCol)
                        if (!nodesMap.containsKey(u) || !nodesMap.containsKey(v)) continue
                        val dm = cur.getInt(dCol)
                        val rc = cur.getInt(rcCol)
                        val isBus = cur.getInt(busCol) == 1
                        val ow = cur.getInt(owCol)
                        adj.getOrPut(u) { ArrayList(4) }.add(BusEdge(v, dm, rc, isBus, ow))
                        adj.getOrPut(v) { ArrayList(4) }.add(BusEdge(u, dm, rc, isBus, -ow))
                    }
                }
            }

            fun snapStop(lat: Double, lon: Double): Int? {
                var bestId: Int? = null
                var bestScore = Double.MAX_VALUE
                for ((nid, node) in nodesMap) {
                    if (abs(node.lat - lat) > 0.005 || abs(node.lon - lon) > 0.006) continue
                    val d = calcDistanceMeters(lat, lon, node.lat, node.lon)
                    if (d > MAX_SNAP_DISTANCE_M) continue
                    val edges = adj[nid] ?: continue
                    if (edges.isEmpty()) continue
                    var hasBus = false
                    var hasSurfaceRoad = false
                    var minSurfaceRc = 99
                    for (e in edges) {
                        if (e.isBusRoute) hasBus = true
                        if (e.roadClass != 0) {
                            hasSurfaceRoad = true
                            if (e.roadClass < minSurfaceRc) minSurfaceRc = e.roadClass
                        }
                    }
                    // 高速道路高架（圏央道・中央道等: road_class=0 のみ）への誤スナップを防止
                    val roadBonus = when {
                        hasBus -> 0.0
                        !hasSurfaceRoad -> 250.0
                        minSurfaceRc <= 2 -> 6.0
                        minSurfaceRc == 3 -> 14.0
                        minSurfaceRc == 4 -> 24.0
                        else -> 28.0
                    }
                    val score = d.toDouble() + roadBonus
                    if (score < bestScore) {
                        bestScore = score
                        bestId = nid
                    }
                }
                return bestId
            }

            val startId = snapStop(originLat, originLon) ?: return null
            val goalId = snapStop(destLat, destLon) ?: return null

            if (startId == goalId) {
                val n = nodesMap[startId]!!
                val res = RoadRouteResult(
                    path = listOf(Pair(originLat, originLon), Pair(n.lat, n.lon), Pair(destLat, destLon)),
                    distanceMeters = directMeters,
                    durationMinutes = travelDurationMinutes(directMeters, TravelMode.TRANSIT),
                    isRoadBased = true
                )
                segmentCache[cacheKey] = res
                return res
            }

            val startNode = nodesMap[startId]!!
            val goalNode = nodesMap[goalId]!!

            val dist = HashMap<Int, Double>(minOf(nodesMap.size, 8192))
            val prev = HashMap<Int, Int>(minOf(nodesMap.size, 8192))
            val pq = PriorityQueue<SearchState>(512)

            dist[startId] = 0.0
            val heuristicScale = 0.60
            pq.add(
                SearchState(
                    startId,
                    0.0,
                    calcDistanceMeters(startNode.lat, startNode.lon, goalNode.lat, goalNode.lon) * heuristicScale
                )
            )

            var found = false
            var steps = 0
            val maxSteps = 25_000

            while (pq.isNotEmpty() && steps < maxSteps) {
                steps++
                val curr = pq.poll() ?: break
                val u = curr.nodeId
                if (u == goalId) {
                    found = true
                    break
                }
                if (curr.cost > (dist[u] ?: Double.MAX_VALUE)) continue

                val uNode = nodesMap[u] ?: continue
                val pId = prev[u]
                val prevBearing = if (pId != null) {
                    val pNode = nodesMap[pId]
                    if (pNode != null) calcBearing(pNode.lat, pNode.lon, uNode.lat, uNode.lon) else null
                } else null

                val edges = adj[u] ?: continue
                for (edge in edges) {
                    val v = edge.toNode
                    val vNode = nodesMap[v] ?: continue
                    val factor = computeBusEdgeCostFactor(edge.roadClass, edge.isBusRoute, edge.orientedOneway)

                    var turnPenalty = 0.0
                    if (prevBearing != null) {
                        val nb = calcBearing(uNode.lat, uNode.lon, vNode.lat, vNode.lon)
                        val ad = abs(angleDiff(prevBearing, nb))
                        if (ad > 135.0) {
                            turnPenalty = 14.0
                        } else if (ad > 75.0) {
                            turnPenalty = 4.0
                        }
                    }

                    val nextCost = curr.cost + edge.distMeters * factor + turnPenalty
                    if (nextCost < (dist[v] ?: Double.MAX_VALUE)) {
                        dist[v] = nextCost
                        prev[v] = u
                        val h = calcDistanceMeters(vNode.lat, vNode.lon, goalNode.lat, goalNode.lon) * heuristicScale
                        pq.add(SearchState(v, nextCost, nextCost + h))
                    }
                }
            }

            if (!found) return null

            val nodeIds = ArrayList<Int>(64)
            var cur: Int? = goalId
            var guard = 0
            while (cur != null && guard < 10_000) {
                nodeIds.add(cur)
                if (cur == startId) break
                cur = prev[cur]
                guard++
            }
            if (nodeIds.lastOrNull() != startId) return null
            nodeIds.reverse()

            // 始点・終点の微小なスナップ折り返しスパイクをトリム
            if (nodeIds.size >= 2) {
                val n0 = nodesMap[nodeIds[0]]
                val n1 = nodesMap[nodeIds[1]]
                if (n0 != null && n1 != null) {
                    val d0 = calcDistanceMeters(originLat, originLon, n0.lat, n0.lon)
                    val d1 = calcDistanceMeters(originLat, originLon, n1.lat, n1.lon)
                    val seg01 = calcDistanceMeters(n0.lat, n0.lon, n1.lat, n1.lon)
                    val ang = abs(angleDiff(calcBearing(originLat, originLon, n0.lat, n0.lon), calcBearing(n0.lat, n0.lon, n1.lat, n1.lon)))
                    if (d0 <= 45 && ang > 65.0 && d1 <= seg01 + 25) {
                        nodeIds.removeAt(0)
                    }
                }
            }
            if (nodeIds.size >= 2) {
                val nLast = nodesMap[nodeIds[nodeIds.size - 1]]
                val nPrev = nodesMap[nodeIds[nodeIds.size - 2]]
                if (nLast != null && nPrev != null) {
                    val dLast = calcDistanceMeters(nLast.lat, nLast.lon, destLat, destLon)
                    val dPrev = calcDistanceMeters(nPrev.lat, nPrev.lon, destLat, destLon)
                    val segPL = calcDistanceMeters(nPrev.lat, nPrev.lon, nLast.lat, nLast.lon)
                    val ang = abs(angleDiff(calcBearing(nPrev.lat, nPrev.lon, nLast.lat, nLast.lon), calcBearing(nLast.lat, nLast.lon, destLat, destLon)))
                    if (dLast <= 45 && ang > 65.0 && dPrev <= segPL + 25) {
                        nodeIds.removeAt(nodeIds.size - 1)
                    }
                }
            }

            val path = ArrayList<Pair<Double, Double>>(nodeIds.size + 2)
            path.add(Pair(originLat, originLon))
            for (nid in nodeIds) {
                val n = nodesMap[nid] ?: continue
                if (calcDistanceMeters(path.last().first, path.last().second, n.lat, n.lon) >= 2) {
                    path.add(Pair(n.lat, n.lon))
                }
            }
            if (calcDistanceMeters(path.last().first, path.last().second, destLat, destLon) >= 2) {
                path.add(Pair(destLat, destLon))
            }

            var totalDist = 0
            for (i in 0 until path.size - 1) {
                totalDist += calcDistanceMeters(path[i].first, path[i].second, path[i + 1].first, path[i + 1].second)
            }

            // 山間部（陣馬・檜原・奥多摩・丹波山）のヘアピンカーブを許容しつつ、明らかな異常遠回りのみ弾く
            if (directMeters > 120 && totalDist > directMeters * 4.5 + 300) {
                return null
            }

            val result = RoadRouteResult(
                path = path,
                distanceMeters = totalDist,
                durationMinutes = travelDurationMinutes(totalDist, TravelMode.TRANSIT),
                isRoadBased = true
            )
            segmentCache[cacheKey] = result
            result
        } catch (e: Throwable) {
            android.util.Log.w(TAG, "Bus road segment routing failed gracefully", e)
            null
        }
    }
}
