package com.example.offlinetransitmap

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.zip.GZIPInputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh

/**
 * オフライン地図（PMTiles v3 ベクトルタイル）または Overpass API (OpenStreetMap) から
 * RoadRouter.kt 互換の SQLite 道路ネットワーク DB（roads_*.db）を端末上で直接生成するビルダー。
 *
 * - Protomaps v4 (`kind` / `kind_detail`) および Protomaps v3 (`pmap:kind` / `pmap:kind_detail`) の両方に対応
 * - プリミティブ配列ベースの省メモリ空間スナップ（~7m）により、Android端末でもOOMを起こさず全都道府県を生成可能
 */
object PmtilesRoadDbBuilder {

    private const val GRID_CELL_DEG = 0.01
    private const val SNAP_DIST_M = 7.0
    private const val RDP_EPSILON_M = 4.0
    private const val COMPRESSION_NONE = 1
    private const val COMPRESSION_GZIP = 2

    private val OVERPASS_ENDPOINTS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://lz4.overpass-api.de/api/interpreter",
        "https://overpass.kumi.systems/api/interpreter"
    )

    internal data class PmtilesHeader(
        val rootDirOffset: Long,
        val rootDirLength: Long,
        val leafDirsOffset: Long,
        val leafDirsLength: Long,
        val tileDataOffset: Long,
        val tileDataLength: Long,
        val internalCompression: Int,
        val tileCompression: Int,
        val tileType: Int,
        val minZoom: Int,
        val maxZoom: Int
    )

    internal data class TileEntry(
        val tileId: Long,
        val offset: Long,
        val length: Int,
        val runLength: Int
    )

    internal data class DecodedRoadLine(
        val isWalk: Int,
        val isBike: Int,
        val roadClass: Int,
        val points: List<Pair<Double, Double>>
    )

    data class BuildSummary(
        val nodeCount: Int,
        val edgeCount: Int,
        val tileCount: Int
    )

    // ========================================================================
    // 1. PMTiles v3 ヘッダー・ディレクトリ・Hilbert曲線デコーダ（Pure Kotlin）
    // ========================================================================

    internal fun readHeader(raf: RandomAccessFile): PmtilesHeader {
        val buf = ByteArray(127)
        raf.seek(0L)
        raf.readFully(buf)
        val magic = String(buf, 0, 7, Charsets.US_ASCII)
        require(magic == "PMTiles" && buf[7].toInt() == 3) {
            "PMTiles v3 形式ではありません"
        }
        return PmtilesHeader(
            rootDirOffset = readUInt64LE(buf, 8),
            rootDirLength = readUInt64LE(buf, 16),
            leafDirsOffset = readUInt64LE(buf, 40),
            leafDirsLength = readUInt64LE(buf, 48),
            tileDataOffset = readUInt64LE(buf, 56),
            tileDataLength = readUInt64LE(buf, 64),
            internalCompression = buf[97].toInt() and 0xFF,
            tileCompression = buf[98].toInt() and 0xFF,
            tileType = buf[99].toInt() and 0xFF,
            minZoom = buf[100].toInt() and 0xFF,
            maxZoom = buf[101].toInt() and 0xFF
        )
    }

    private fun readUInt64LE(buf: ByteArray, off: Int): Long {
        var result = 0L
        for (i in 0 until 8) {
            result = result or ((buf[off + i].toLong() and 0xFFL) shl (i * 8))
        }
        return result
    }

    internal fun tileIdToZxy(tileId: Long): Triple<Int, Int, Int> {
        var acc = 0L
        var z = 0
        while (z <= 26) {
            val count = 1L shl (2 * z)
            if (tileId < acc + count) {
                val pos = tileId - acc
                val n = 1L shl z
                var t = pos
                var x = 0L
                var y = 0L
                var s = 1L
                while (s < n) {
                    val rx = 1L and (t / 2L)
                    val ry = 1L and (t xor rx)
                    if (ry == 0L) {
                        if (rx == 1L) {
                            x = s - 1L - x
                            y = s - 1L - y
                        }
                        val tmp = x
                        x = y
                        y = tmp
                    }
                    x += s * rx
                    y += s * ry
                    t /= 4L
                    s *= 2L
                }
                return Triple(z, x.toInt(), y.toInt())
            }
            acc += count
            z++
        }
        return Triple(0, 0, 0)
    }

    internal fun zoomRangeTileIds(zoom: Int): Pair<Long, Long> {
        var start = 0L
        for (z in 0 until zoom) {
            start += 1L shl (2 * z)
        }
        val end = start + (1L shl (2 * zoom)) - 1L
        return Pair(start, end)
    }

    private fun decompress(bytes: ByteArray, compression: Int): ByteArray {
        val isGzipMagic = bytes.size >= 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()
        if (compression == COMPRESSION_GZIP || (compression == 0 && isGzipMagic) || isGzipMagic) {
            GZIPInputStream(ByteArrayInputStream(bytes)).use { gis ->
                val out = ByteArrayOutputStream(max(bytes.size * 3, 4096))
                val tmp = ByteArray(8192)
                while (true) {
                    val n = gis.read(tmp)
                    if (n < 0) break
                    out.write(tmp, 0, n)
                }
                return out.toByteArray()
            }
        }
        require(compression == COMPRESSION_NONE || compression == 0) {
            "未対応のPMTiles圧縮方式です (compression=$compression)"
        }
        return bytes
    }

    private class ByteReader(private val data: ByteArray, private var pos: Int = 0, private val end: Int = data.size) {
        fun hasRemaining(): Boolean = pos < end
        fun position(): Int = pos
        fun skip(n: Int) { pos = (pos + n).coerceAtMost(end) }

        fun readVarint(): Long {
            var shift = 0
            var result = 0L
            while (pos < end) {
                val b = data[pos++].toInt() and 0xFF
                result = result or ((b.toLong() and 0x7FL) shl shift)
                if ((b and 0x80) == 0) return result
                shift += 7
                if (shift > 63) break
            }
            return result
        }

        fun readString(len: Int): String {
            val actual = len.coerceAtMost(end - pos).coerceAtLeast(0)
            val s = String(data, pos, actual, Charsets.UTF_8)
            pos += actual
            return s
        }

        fun skipField(wireType: Int) {
            when (wireType) {
                0 -> readVarint()
                1 -> skip(8)
                2 -> skip(readVarint().toInt().coerceAtLeast(0))
                5 -> skip(4)
                else -> pos = end
            }
        }
    }

    private fun deserializeDirectory(rawBytes: ByteArray, compression: Int): List<TileEntry> {
        val data = decompress(rawBytes, compression)
        val r = ByteReader(data)
        val numEntries = r.readVarint().toInt()
        if (numEntries <= 0) return emptyList()

        val tileIds = LongArray(numEntries)
        var lastId = 0L
        for (i in 0 until numEntries) {
            lastId += r.readVarint()
            tileIds[i] = lastId
        }
        val runLengths = IntArray(numEntries) { r.readVarint().toInt() }
        val lengths = IntArray(numEntries) { r.readVarint().toInt() }
        val offsets = LongArray(numEntries)
        for (i in 0 until numEntries) {
            val rawOff = r.readVarint()
            offsets[i] = if (rawOff == 0L && i > 0) {
                offsets[i - 1] + lengths[i - 1].toLong()
            } else {
                rawOff - 1L
            }
        }
        return List(numEntries) { i ->
            TileEntry(tileIds[i], offsets[i], lengths[i], runLengths[i])
        }
    }

    internal fun collectTargetZoomTiles(
        raf: RandomAccessFile,
        header: PmtilesHeader,
        targetZoom: Int
    ): List<Pair<TileEntry, Triple<Int, Int, Int>>> {
        val (zoomMinId, zoomMaxId) = zoomRangeTileIds(targetZoom)
        val results = ArrayList<Pair<TileEntry, Triple<Int, Int, Int>>>()

        fun scanDirectory(offset: Long, length: Long, depth: Int) {
            if (depth > 6 || length <= 0L) return
            val raw = ByteArray(length.toInt())
            raf.seek(offset)
            raf.readFully(raw)
            val entries = deserializeDirectory(raw, header.internalCompression)
            for (i in entries.indices) {
                val entry = entries[i]
                if (entry.runLength == 0) {
                    // Leaf directory: 次のエントリ開始ID（なければ最大値）との重なりで対象ズームのみ探索
                    val leafStart = entry.tileId
                    val leafEndExclusive = if (i + 1 < entries.size) entries[i + 1].tileId else Long.MAX_VALUE
                    if (leafStart <= zoomMaxId && leafEndExclusive > zoomMinId) {
                        scanDirectory(header.leafDirsOffset + entry.offset, entry.length.toLong(), depth + 1)
                    }
                } else {
                    val runEnd = entry.tileId + entry.runLength.toLong() - 1L
                    if (runEnd < zoomMinId || entry.tileId > zoomMaxId) continue
                    val fromId = max(entry.tileId, zoomMinId)
                    val toId = min(runEnd, zoomMaxId)
                    var tid = fromId
                    while (tid <= toId) {
                        val zxy = tileIdToZxy(tid)
                        if (zxy.first == targetZoom) {
                            results.add(entry to zxy)
                        }
                        tid++
                    }
                }
            }
        }

        scanDirectory(header.rootDirOffset, header.rootDirLength, 0)
        return results
    }

    // ========================================================================
    // 2. MVT (Mapbox Vector Tile) Protobuf "roads" レイヤーデコーダ
    // ========================================================================

    internal fun decodeRoadsLayerFromTile(
        tileBytes: ByteArray,
        z: Int,
        x: Int,
        y: Int,
        tileCompression: Int = COMPRESSION_GZIP
    ): List<DecodedRoadLine> {
        val raw = decompress(tileBytes, tileCompression)
        val tileReader = ByteReader(raw)
        val output = ArrayList<DecodedRoadLine>()

        while (tileReader.hasRemaining()) {
            val tag = tileReader.readVarint().toInt()
            val fieldNum = tag ushr 3
            val wireType = tag and 0x7
            if (fieldNum == 3 && wireType == 2) {
                val layerLen = tileReader.readVarint().toInt()
                val layerStart = tileReader.position()
                val layerEnd = (layerStart + layerLen).coerceAtMost(raw.size)
                decodeLayerSlice(raw, layerStart, layerEnd, z, x, y, output)
                tileReader.skip(layerLen)
            } else {
                tileReader.skipField(wireType)
            }
        }
        return output
    }

    private fun decodeLayerSlice(
        data: ByteArray,
        start: Int,
        end: Int,
        z: Int,
        x: Int,
        y: Int,
        out: MutableList<DecodedRoadLine>
    ) {
        // Pass 1: レイヤー名・extent・keys・values のみ抽出（"roads" 以外は即スキップ）
        var layerName = ""
        var extent = 4096
        val keys = ArrayList<String>()
        val values = ArrayList<String?>()
        val featureRanges = ArrayList<Pair<Int, Int>>()

        val r = ByteReader(data, start, end)
        while (r.hasRemaining()) {
            val tag = r.readVarint().toInt()
            val fieldNum = tag ushr 3
            val wireType = tag and 0x7
            when {
                fieldNum == 1 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    layerName = r.readString(len)
                    if (layerName != "roads" && layerName != "transportation") return
                }
                fieldNum == 2 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    val fStart = r.position()
                    val fEnd = (fStart + len).coerceAtMost(end)
                    featureRanges.add(fStart to fEnd)
                    r.skip(len)
                }
                fieldNum == 3 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    keys.add(r.readString(len))
                }
                fieldNum == 4 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    val vStart = r.position()
                    val vEnd = (vStart + len).coerceAtMost(end)
                    values.add(decodeValueString(data, vStart, vEnd))
                    r.skip(len)
                }
                fieldNum == 5 && wireType == 0 -> {
                    extent = r.readVarint().toInt().coerceAtLeast(1)
                }
                else -> r.skipField(wireType)
            }
        }
        if ((layerName != "roads" && layerName != "transportation") || featureRanges.isEmpty()) return

        // キーのインデックスを事前解決（Protomaps v4 / v3 / OpenMapTiles 全対応）
        val kindKeyIdx = keys.indexOf("kind")
        val pmapKindKeyIdx = keys.indexOf("pmap:kind")
        val detailKeyIdx = keys.indexOf("kind_detail")
        val pmapDetailKeyIdx = keys.indexOf("pmap:kind_detail")
        val classKeyIdx = keys.indexOf("class")
        val subclassKeyIdx = keys.indexOf("subclass")

        // Pass 2: LINESTRING フィーチャのみデコード
        for ((fStart, fEnd) in featureRanges) {
            decodeRoadFeature(
                data = data,
                start = fStart,
                end = fEnd,
                values = values,
                kindKeyIdx = kindKeyIdx,
                pmapKindKeyIdx = pmapKindKeyIdx,
                detailKeyIdx = detailKeyIdx,
                pmapDetailKeyIdx = pmapDetailKeyIdx,
                classKeyIdx = classKeyIdx,
                subclassKeyIdx = subclassKeyIdx,
                z = z,
                x = x,
                y = y,
                extent = extent,
                out = out
            )
        }
    }

    private fun decodeValueString(data: ByteArray, start: Int, end: Int): String? {
        val r = ByteReader(data, start, end)
        while (r.hasRemaining()) {
            val tag = r.readVarint().toInt()
            val fieldNum = tag ushr 3
            val wireType = tag and 0x7
            if (fieldNum == 1 && wireType == 2) {
                val len = r.readVarint().toInt()
                return r.readString(len)
            } else {
                r.skipField(wireType)
            }
        }
        return null
    }

    private fun decodeRoadFeature(
        data: ByteArray,
        start: Int,
        end: Int,
        values: List<String?>,
        kindKeyIdx: Int,
        pmapKindKeyIdx: Int,
        detailKeyIdx: Int,
        pmapDetailKeyIdx: Int,
        classKeyIdx: Int,
        subclassKeyIdx: Int,
        z: Int,
        x: Int,
        y: Int,
        extent: Int,
        out: MutableList<DecodedRoadLine>
    ) {
        var geomType = 0
        var kind = ""
        var kindDetail = ""
        var omtClass = ""
        var omtSubclass = ""
        var geomStart = -1
        var geomEnd = -1

        val r = ByteReader(data, start, end)
        while (r.hasRemaining()) {
            val tag = r.readVarint().toInt()
            val fieldNum = tag ushr 3
            val wireType = tag and 0x7
            when {
                fieldNum == 2 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    val tEnd = (r.position() + len).coerceAtMost(end)
                    val tr = ByteReader(data, r.position(), tEnd)
                    while (tr.hasRemaining()) {
                        val kIdx = tr.readVarint().toInt()
                        if (!tr.hasRemaining()) break
                        val vIdx = tr.readVarint().toInt()
                        if (vIdx in values.indices) {
                            when (kIdx) {
                                kindKeyIdx, pmapKindKeyIdx -> if (kind.isEmpty()) kind = values[vIdx].orEmpty()
                                detailKeyIdx, pmapDetailKeyIdx -> if (kindDetail.isEmpty()) kindDetail = values[vIdx].orEmpty()
                                classKeyIdx -> if (omtClass.isEmpty()) omtClass = values[vIdx].orEmpty()
                                subclassKeyIdx -> if (omtSubclass.isEmpty()) omtSubclass = values[vIdx].orEmpty()
                            }
                        }
                    }
                    r.skip(len)
                }
                fieldNum == 3 && wireType == 0 -> {
                    geomType = r.readVarint().toInt()
                }
                fieldNum == 4 && wireType == 2 -> {
                    val len = r.readVarint().toInt()
                    geomStart = r.position()
                    geomEnd = (geomStart + len).coerceAtMost(end)
                    r.skip(len)
                }
                else -> r.skipField(wireType)
            }
        }

        // LINESTRING (2) のみ対象
        if (geomType != 2 || geomStart < 0 || geomEnd <= geomStart) return

        val effectiveKind: String
        val effectiveDetail: String
        if (kind.isNotEmpty()) {
            effectiveKind = kind
            effectiveDetail = kindDetail
        } else if (omtClass.isNotEmpty()) {
            // OpenMapTiles "transportation" スキーマを Protomaps 互換へマッピング
            effectiveKind = when (omtClass) {
                "trunk", "primary" -> "major_road"
                "secondary", "tertiary" -> "medium_road"
                "minor", "service", "residential", "unclassified", "living_street" -> "minor_road"
                "path", "track", "footway", "cycleway", "pedestrian", "steps", "bridleway" -> "path"
                "motorway" -> "highway"
                else -> omtClass
            }
            effectiveDetail = omtSubclass.ifEmpty { omtClass }
        } else {
            return
        }

        val (isWalk, isBike, roadClass) = classifyRoad(effectiveKind, effectiveDetail) ?: return

        val polylines = decodeLineStrings(data, geomStart, geomEnd)
        val extF = extent.toDouble()
        for (rawPoly in polylines) {
            if (rawPoly.size < 2) continue
            for (clipped in clipPolyline(rawPoly, extF)) {
                if (clipped.size < 2) continue
                val latLons = ArrayList<Pair<Double, Double>>(clipped.size)
                for (pt in clipped) {
                    latLons.add(tilePixelToLatLon(z, x, y, pt.first, pt.second, extF))
                }
                val simplified = rdpSimplify(latLons, RDP_EPSILON_M)
                if (simplified.size >= 2) {
                    out.add(DecodedRoadLine(isWalk, isBike, roadClass, simplified))
                }
            }
        }
    }

    internal fun classifyRoad(kind: String, kindDetail: String): Triple<Int, Int, Int>? {
        // 高速道路・自動車専用道路・歩道単体・駐車場内通路は除外
        if (kind == "highway" || kind == "rail" || kind == "ferry" || kind == "aerialway") return null
        if (kindDetail == "motorway" || kindDetail == "motorway_link") return null
        if (kindDetail == "sidewalk" || kindDetail == "crossing" || kindDetail == "parking_aisle" || kindDetail == "driveway") return null

        var isWalk = 0
        var isBike = 0
        when (kind) {
            "major_road", "medium_road" -> {
                isWalk = 1; isBike = 1
            }
            "minor_road" -> {
                if (kindDetail in setOf("residential", "unclassified", "service", "alley", "living_street", "")) {
                    isWalk = 1; isBike = 1
                }
            }
            "path" -> {
                when (kindDetail) {
                    "steps" -> { isWalk = 1; isBike = 0 }
                    "cycleway", "pedestrian", "footway", "path", "track", "bridleway", "" -> {
                        isWalk = 1; isBike = 1
                    }
                }
            }
            else -> return null
        }
        if (isWalk == 0 && isBike == 0) return null

        val roadClass = when (kind) {
            "major_road" -> if (kindDetail in setOf("trunk", "trunk_link", "primary", "primary_link")) 1 else 2
            "medium_road" -> 2
            "path" -> when (kindDetail) {
                "cycleway" -> 3
                "steps" -> 8
                "track" -> 7
                "alley" -> 6
                else -> 5
            }
            "minor_road" -> if (kindDetail in setOf("service", "alley")) 6 else 4
            else -> 4
        }
        return Triple(isWalk, isBike, roadClass)
    }

    private fun decodeLineStrings(data: ByteArray, start: Int, end: Int): List<List<Pair<Double, Double>>> {
        val gr = ByteReader(data, start, end)
        val result = ArrayList<List<Pair<Double, Double>>>()
        var current = ArrayList<Pair<Double, Double>>()
        var cx = 0
        var cy = 0

        while (gr.hasRemaining()) {
            val cmdInt = gr.readVarint().toInt()
            val cmdId = cmdInt and 0x7
            val count = cmdInt ushr 3
            when (cmdId) {
                1 -> { // MoveTo
                    for (i in 0 until count) {
                        if (current.size >= 2) result.add(current)
                        current = ArrayList()
                        cx += zigzagDecode(gr.readVarint().toInt())
                        cy += zigzagDecode(gr.readVarint().toInt())
                        current.add(Pair(cx.toDouble(), cy.toDouble()))
                    }
                }
                2 -> { // LineTo
                    for (i in 0 until count) {
                        cx += zigzagDecode(gr.readVarint().toInt())
                        cy += zigzagDecode(gr.readVarint().toInt())
                        current.add(Pair(cx.toDouble(), cy.toDouble()))
                    }
                }
                7 -> { // ClosePath (ignore for roads)
                }
                else -> break
            }
        }
        if (current.size >= 2) result.add(current)
        return result
    }

    private fun zigzagDecode(v: Int): Int = (v ushr 1) xor -(v and 1)

    // Liang-Barsky クリップ（タイル境界 [0, extent] に正確にクリップして隣接タイルとシームレス接続）
    private fun clipSegment(
        x1: Double,
        y1: Double,
        x2: Double,
        y2: Double,
        extent: Double
    ): DoubleArray? {
        val dx = x2 - x1
        val dy = y2 - y1
        var u1 = 0.0
        var u2 = 1.0

        fun clipEdge(p: Double, q: Double): Boolean {
            if (p == 0.0) return q >= 0.0
            val t = q / p
            if (p < 0.0) {
                if (t > u2) return false
                if (t > u1) u1 = t
            } else {
                if (t < u1) return false
                if (t < u2) u2 = t
            }
            return true
        }

        if (!clipEdge(-dx, x1)) return null
        if (!clipEdge(dx, extent - x1)) return null
        if (!clipEdge(-dy, y1)) return null
        if (!clipEdge(dy, extent - y1)) return null

        return doubleArrayOf(x1 + u1 * dx, y1 + u1 * dy, x1 + u2 * dx, y1 + u2 * dy)
    }

    private fun clipPolyline(pts: List<Pair<Double, Double>>, extent: Double): List<List<Pair<Double, Double>>> {
        val out = ArrayList<List<Pair<Double, Double>>>()
        var current = ArrayList<Pair<Double, Double>>()
        for (i in 0 until pts.size - 1) {
            val seg = clipSegment(pts[i].first, pts[i].second, pts[i + 1].first, pts[i + 1].second, extent)
            if (seg != null) {
                val sp = Pair(seg[0], seg[1])
                val ep = Pair(seg[2], seg[3])
                if (current.isEmpty()) {
                    current.add(sp)
                } else {
                    val last = current.last()
                    if (hypot(sp.first - last.first, sp.second - last.second) > 0.05) {
                        if (current.size >= 2) out.add(current)
                        current = ArrayList()
                        current.add(sp)
                    }
                }
                current.add(ep)
            } else if (current.isNotEmpty()) {
                if (current.size >= 2) out.add(current)
                current = ArrayList()
            }
        }
        if (current.size >= 2) out.add(current)
        return out
    }

    internal fun tilePixelToLatLon(
        z: Int,
        x: Int,
        y: Int,
        px: Double,
        py: Double,
        extent: Double = 4096.0
    ): Pair<Double, Double> {
        val n = (1 shl z).toDouble()
        val lon = (x + px / extent) / n * 360.0 - 180.0
        val my = y + py / extent
        val latRad = atan(sinh(PI * (1.0 - 2.0 * my / n)))
        val lat = Math.toDegrees(latRad)
        return Pair(lat, lon)
    }

    private fun approxDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dy = (lat2 - lat1) * 110540.0
        val dx = (lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) * 0.5)) * 111320.0
        return hypot(dx, dy)
    }

    private fun pointToSegmentMeters(
        p: Pair<Double, Double>,
        a: Pair<Double, Double>,
        b: Pair<Double, Double>
    ): Double {
        val cosLat = cos(Math.toRadians((a.first + b.first) * 0.5))
        val sx = a.second * cosLat * 111320.0
        val sy = a.first * 110540.0
        val ex = b.second * cosLat * 111320.0
        val ey = b.first * 110540.0
        val px = p.second * cosLat * 111320.0
        val py = p.first * 110540.0
        val dx = ex - sx
        val dy = ey - sy
        val mag = hypot(dx, dy)
        if (mag < 1e-6) return hypot(px - sx, py - sy)
        return abs(dx * (sy - py) - dy * (sx - px)) / mag
    }

    private fun rdpSimplify(pts: List<Pair<Double, Double>>, epsilonM: Double): List<Pair<Double, Double>> {
        if (pts.size < 3) return pts
        var maxD = 0.0
        var maxIdx = 0
        val first = pts.first()
        val last = pts.last()
        for (i in 1 until pts.size - 1) {
            val d = pointToSegmentMeters(pts[i], first, last)
            if (d > maxD) {
                maxD = d
                maxIdx = i
            }
        }
        return if (maxD > epsilonM) {
            val left = rdpSimplify(pts.subList(0, maxIdx + 1), epsilonM)
            val right = rdpSimplify(pts.subList(maxIdx, pts.size), epsilonM)
            val merged = ArrayList<Pair<Double, Double>>(left.size + right.size - 1)
            merged.addAll(left.subList(0, left.size - 1))
            merged.addAll(right)
            merged
        } else {
            listOf(first, last)
        }
    }

    internal fun gridCellKey(lat: Double, lon: Double): Int {
        val y = (lat / GRID_CELL_DEG).toInt()
        val x = (lon / GRID_CELL_DEG).toInt()
        return ((y and 0xFFFF) shl 16) or (x and 0xFFFF)
    }

    // ========================================================================
    // 3. 省メモリ プリミティブ空間スナップテーブル（~7m統合・Android OOM防止）
    // ========================================================================

    internal class CompactSpatialSnapper(initialCapacity: Int = 65536) {
        var size: Int = 0
            private set

        private var latE6 = IntArray(initialCapacity)
        private var lonE6 = IntArray(initialCapacity)
        private var nextInCell = IntArray(initialCapacity) { -1 }

        // Open-addressed hash table: cellKey -> head node index in linked list
        private var mask: Int
        private var bucketKeys: LongArray
        private var bucketHeads: IntArray
        private var bucketCount = 0

        init {
            val cap = Integer.highestOneBit((initialCapacity * 2).coerceAtLeast(1024)) shl 1
            mask = cap - 1
            bucketKeys = LongArray(cap) { Long.MIN_VALUE }
            bucketHeads = IntArray(cap) { -1 }
        }

        private fun cellKey(cy: Int, cx: Int): Long =
            (cy.toLong() shl 32) or (cx.toLong() and 0xFFFFFFFFL)

        private fun hash(key: Long): Int {
            var h = key xor (key ushr 33)
            h *= -0xae502812aa7333L
            h = h xor (h ushr 33)
            return h.toInt()
        }

        private fun findBucketHead(key: Long): Int {
            var idx = hash(key) and mask
            while (true) {
                val k = bucketKeys[idx]
                if (k == key) return bucketHeads[idx]
                if (k == Long.MIN_VALUE) return -1
                idx = (idx + 1) and mask
            }
        }

        private fun insertIntoBucket(key: Long, nodeIdx: Int) {
            if ((bucketCount + 1) * 10 >= bucketKeys.size * 7) {
                rehash()
            }
            var idx = hash(key) and mask
            while (true) {
                val k = bucketKeys[idx]
                if (k == Long.MIN_VALUE) {
                    bucketKeys[idx] = key
                    nextInCell[nodeIdx] = -1
                    bucketHeads[idx] = nodeIdx
                    bucketCount++
                    return
                }
                if (k == key) {
                    nextInCell[nodeIdx] = bucketHeads[idx]
                    bucketHeads[idx] = nodeIdx
                    return
                }
                idx = (idx + 1) and mask
            }
        }

        private fun rehash() {
            val newCap = bucketKeys.size shl 1
            val newMask = newCap - 1
            val newKeys = LongArray(newCap) { Long.MIN_VALUE }
            val newHeads = IntArray(newCap) { -1 }
            for (i in bucketKeys.indices) {
                val k = bucketKeys[i]
                if (k != Long.MIN_VALUE) {
                    var idx = hash(k) and newMask
                    while (newKeys[idx] != Long.MIN_VALUE) {
                        idx = (idx + 1) and newMask
                    }
                    newKeys[idx] = k
                    newHeads[idx] = bucketHeads[i]
                }
            }
            bucketKeys = newKeys
            bucketHeads = newHeads
            mask = newMask
        }

        fun getOrAddNode(lat: Double, lon: Double): Int {
            // 1セル約7.2m (緯度方向 65 micro-deg ≒ 7.2m, 経度方向 80 micro-deg ≒ 7.2m at 35°N)
            val lE6 = (lat * 1_000_000.0).roundToInt()
            val nE6 = (lon * 1_000_000.0).roundToInt()
            val cy = Math.floorDiv(lE6, 65)
            val cx = Math.floorDiv(nE6, 80)

            for (dy in -1..1) {
                for (dx in -1..1) {
                    var nid = findBucketHead(cellKey(cy + dy, cx + dx))
                    while (nid != -1) {
                        val cLat = latE6[nid] / 1_000_000.0
                        val cLon = lonE6[nid] / 1_000_000.0
                        if (approxDistanceMeters(lat, lon, cLat, cLon) <= SNAP_DIST_M) {
                            return nid
                        }
                        nid = nextInCell[nid]
                    }
                }
            }

            if (size >= latE6.size) {
                val newCap = latE6.size + (latE6.size shr 1).coerceAtLeast(32768)
                latE6 = latE6.copyOf(newCap)
                lonE6 = lonE6.copyOf(newCap)
                val oldNext = nextInCell
                nextInCell = IntArray(newCap) { -1 }
                System.arraycopy(oldNext, 0, nextInCell, 0, oldNext.size)
            }
            val newId = size++
            latE6[newId] = lE6
            lonE6[newId] = nE6
            insertIntoBucket(cellKey(cy, cx), newId)
            return newId
        }

        fun latOf(id: Int): Double = latE6[id] / 1_000_000.0
        fun lonOf(id: Int): Double = lonE6[id] / 1_000_000.0
    }

    // プリミティブ重複エッジ除去セット (min(u,v) << 32 | max(u,v))
    private class CompactLongHashSet(initialCapacity: Int = 131072) {
        private var keys: LongArray
        private var mask: Int
        private var count = 0

        init {
            val cap = Integer.highestOneBit(initialCapacity.coerceAtLeast(1024)) shl 1
            keys = LongArray(cap) { Long.MIN_VALUE }
            mask = cap - 1
        }

        private fun hash(key: Long): Int {
            var h = key xor (key ushr 33)
            h *= -0xae502812aa7333L
            h = h xor (h ushr 33)
            return h.toInt()
        }

        fun add(key: Long): Boolean {
            if ((count + 1) * 10 >= keys.size * 7) rehash()
            var idx = hash(key) and mask
            while (true) {
                val k = keys[idx]
                if (k == key) return false
                if (k == Long.MIN_VALUE) {
                    keys[idx] = key
                    count++
                    return true
                }
                idx = (idx + 1) and mask
            }
        }

        private fun rehash() {
            val newCap = keys.size shl 1
            val newMask = newCap - 1
            val newKeys = LongArray(newCap) { Long.MIN_VALUE }
            for (k in keys) {
                if (k != Long.MIN_VALUE) {
                    var idx = hash(k) and newMask
                    while (newKeys[idx] != Long.MIN_VALUE) {
                        idx = (idx + 1) and newMask
                    }
                    newKeys[idx] = k
                }
            }
            keys = newKeys
            mask = newMask
        }
    }

    // ========================================================================
    // 4. PMTiles ファイル -> RoadRouter 互換 SQLite DB 直接生成
    // ========================================================================

    private fun applyFastWritePragmas(db: SQLiteDatabase) {
        // Android の SQLiteDatabase.execSQL() は結果行を返す PRAGMA journal_mode で SQLiteException を投げるため
        // 必ず rawQuery で実行してカーソルを閉じる（端末上での100%失敗原因を解消）
        runCatching { db.rawQuery("PRAGMA journal_mode = OFF", null).use { it.moveToFirst() } }
        runCatching { db.rawQuery("PRAGMA synchronous = OFF", null).use { it.moveToFirst() } }
        runCatching { db.rawQuery("PRAGMA temp_store = MEMORY", null).use { it.moveToFirst() } }
    }

    private fun cleanupSqliteSidecars(dbFile: File) {
        for (suffix in listOf("-journal", "-wal", "-shm")) {
            runCatching { File(dbFile.path + suffix).delete() }
        }
    }

    fun buildFromPmtiles(
        pmtilesFile: File,
        outputDbFile: File,
        onProgress: (percent: Int) -> Unit = {}
    ): BuildSummary {
        require(pmtilesFile.exists() && pmtilesFile.length() >= 127) {
            "元の地図ファイル（${pmtilesFile.name}）が見つかりません"
        }
        if (outputDbFile.exists()) outputDbFile.delete()
        cleanupSqliteSidecars(outputDbFile)
        outputDbFile.parentFile?.mkdirs()

        val snapper = CompactSpatialSnapper()
        val seenEdges = CompactLongHashSet()
        var edgeId = 0
        var processedTiles = 0

        onProgress(2)
        val db = SQLiteDatabase.openOrCreateDatabase(outputDbFile, null)
        try {
            applyFastWritePragmas(db)
            db.execSQL(
                """
                CREATE TABLE road_nodes (
                    id INTEGER PRIMARY KEY,
                    lat REAL NOT NULL,
                    lon REAL NOT NULL,
                    grid INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE road_edges (
                    id INTEGER PRIMARY KEY,
                    u INTEGER NOT NULL,
                    v INTEGER NOT NULL,
                    dist_m INTEGER NOT NULL,
                    is_walk INTEGER NOT NULL,
                    is_bike INTEGER NOT NULL,
                    road_class INTEGER NOT NULL,
                    grid INTEGER NOT NULL
                )
                """.trimIndent()
            )

            val insertEdgeStmt: SQLiteStatement = db.compileStatement(
                "INSERT INTO road_edges (id, u, v, dist_m, is_walk, is_bike, road_class, grid) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
            )

            RandomAccessFile(pmtilesFile, "r").use { raf ->
                val header = readHeader(raf)
                var targetZoom = min(14, header.maxZoom).coerceAtLeast(header.minZoom)
                var targetTiles = collectTargetZoomTiles(raf, header, targetZoom)
                while (targetTiles.isEmpty() && targetZoom > header.minZoom) {
                    targetZoom--
                    targetTiles = collectTargetZoomTiles(raf, header, targetZoom)
                }
                check(targetTiles.isNotEmpty()) {
                    "地図ファイル内にズーム${targetZoom}の道路タイルが見つかりません"
                }
                onProgress(5)

                db.beginTransaction()
                var lastPct = 5
                var lastEmptyOffset = -1L
                var lastEmptyLength = -1
                try {
                    for ((idx, pair) in targetTiles.withIndex()) {
                        val (entry, zxy) = pair
                        if (entry.length <= 0) continue
                        // runLength > 1 の同一空白・水域タイルを繰り返し読込・展開しない高速化
                        if (entry.offset == lastEmptyOffset && entry.length == lastEmptyLength) {
                            processedTiles++
                            val pct = 5 + ((idx + 1) * 70) / targetTiles.size
                            if (pct != lastPct) {
                                lastPct = pct
                                onProgress(pct)
                            }
                            continue
                        }
                        val tileBytes = ByteArray(entry.length)
                        raf.seek(header.tileDataOffset + entry.offset)
                        raf.readFully(tileBytes)

                        val lines = runCatching {
                            decodeRoadsLayerFromTile(tileBytes, zxy.first, zxy.second, zxy.third, header.tileCompression)
                        }.getOrDefault(emptyList())

                        if (lines.isEmpty()) {
                            lastEmptyOffset = entry.offset
                            lastEmptyLength = entry.length
                        } else {
                            for (line in lines) {
                                val pts = line.points
                                var prevNode = snapper.getOrAddNode(pts[0].first, pts[0].second)
                                for (i in 1 until pts.size) {
                                    val nextNode = snapper.getOrAddNode(pts[i].first, pts[i].second)
                                    if (prevNode != nextNode) {
                                        val lo = min(prevNode, nextNode).toLong()
                                        val hi = max(prevNode, nextNode).toLong()
                                        val edgeKey = (lo shl 32) or (hi and 0xFFFFFFFFL)
                                        if (seenEdges.add(edgeKey)) {
                                            val uLat = snapper.latOf(prevNode)
                                            val uLon = snapper.lonOf(prevNode)
                                            val vLat = snapper.latOf(nextNode)
                                            val vLon = snapper.lonOf(nextNode)
                                            val distM = approxDistanceMeters(uLat, uLon, vLat, vLon).roundToInt().coerceAtLeast(1)
                                            val grid = gridCellKey(uLat, uLon)
                                            insertEdgeStmt.bindLong(1, edgeId.toLong())
                                            insertEdgeStmt.bindLong(2, prevNode.toLong())
                                            insertEdgeStmt.bindLong(3, nextNode.toLong())
                                            insertEdgeStmt.bindLong(4, distM.toLong())
                                            insertEdgeStmt.bindLong(5, line.isWalk.toLong())
                                            insertEdgeStmt.bindLong(6, line.isBike.toLong())
                                            insertEdgeStmt.bindLong(7, line.roadClass.toLong())
                                            insertEdgeStmt.bindLong(8, grid.toLong())
                                            insertEdgeStmt.executeInsert()
                                            edgeId++
                                        }
                                    }
                                    prevNode = nextNode
                                }
                            }
                        }
                        processedTiles++

                        // 進捗 5%..75%（タイル解析＋エッジ書き込み）
                        val pct = 5 + ((idx + 1) * 70) / targetTiles.size
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                        if ((idx + 1) % 250 == 0) {
                            db.setTransactionSuccessful()
                            db.endTransaction()
                            db.beginTransaction()
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                    insertEdgeStmt.close()
                }
            }

            check(snapper.size > 0 && edgeId > 0) {
                "地図ファイルから有効な道路ネットワークを抽出できませんでした"
            }

            // ノード書き込み（進捗 75%..90%）
            val insertNodeStmt = db.compileStatement(
                "INSERT INTO road_nodes (id, lat, lon, grid) VALUES (?, ?, ?, ?)"
            )
            db.beginTransaction()
            try {
                val totalNodes = snapper.size
                for (nid in 0 until totalNodes) {
                    val lat = snapper.latOf(nid)
                    val lon = snapper.lonOf(nid)
                    insertNodeStmt.bindLong(1, nid.toLong())
                    insertNodeStmt.bindDouble(2, lat)
                    insertNodeStmt.bindDouble(3, lon)
                    insertNodeStmt.bindLong(4, gridCellKey(lat, lon).toLong())
                    insertNodeStmt.executeInsert()
                    if (nid % 20000 == 0) {
                        onProgress(75 + (nid * 15) / totalNodes.coerceAtLeast(1))
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                insertNodeStmt.close()
            }

            onProgress(92)
            db.execSQL("CREATE INDEX idx_road_nodes_grid ON road_nodes(grid)")
            onProgress(96)
            db.execSQL("CREATE INDEX idx_road_edges_grid ON road_edges(grid)")
            onProgress(99)
        } catch (t: Throwable) {
            runCatching { db.close() }
            outputDbFile.delete()
            cleanupSqliteSidecars(outputDbFile)
            throw t
        }
        db.close()
        cleanupSqliteSidecars(outputDbFile)

        return BuildSummary(
            nodeCount = snapper.size,
            edgeCount = edgeId,
            tileCount = processedTiles
        )
    }

    /**
     * Pure-Kotlin 抽出テスト用ヘルパー（JVM単体テストで実PMTilesから道路本数を検証可能）。
     */
    internal fun sampleExtractRoadsFromPmtiles(pmtilesFile: File, maxTiles: Int = 5): Pair<Int, Int> {
        RandomAccessFile(pmtilesFile, "r").use { raf ->
            val header = readHeader(raf)
            val targetZoom = min(14, header.maxZoom).coerceAtLeast(header.minZoom)
            val tiles = collectTargetZoomTiles(raf, header, targetZoom).take(maxTiles)
            val snapper = CompactSpatialSnapper(4096)
            var edges = 0
            for ((entry, zxy) in tiles) {
                val tileBytes = ByteArray(entry.length)
                raf.seek(header.tileDataOffset + entry.offset)
                raf.readFully(tileBytes)
                val lines = decodeRoadsLayerFromTile(tileBytes, zxy.first, zxy.second, zxy.third, header.tileCompression)
                for (line in lines) {
                    var prev = snapper.getOrAddNode(line.points[0].first, line.points[0].second)
                    for (i in 1 until line.points.size) {
                        val next = snapper.getOrAddNode(line.points[i].first, line.points[i].second)
                        if (prev != next) edges++
                        prev = next
                    }
                }
            }
            return Pair(snapper.size, edges)
        }
    }

    // ========================================================================
    // 5. Overpass API (OSM) フォールバックビルダー（PMTiles未公開県用）
    // ========================================================================

    fun buildFromOverpassFallback(
        info: PrefectureMapInfo,
        outputDbFile: File,
        onProgress: (percent: Int) -> Unit = {}
    ): BuildSummary {
        // 県庁所在地・中心市街地周辺（約10km×10km）をタイムアウトせず安定取得
        val halfDegLat = 0.045
        val halfDegLon = 0.055
        val s = (info.centerLat - halfDegLat).coerceAtLeast(info.south)
        val n = (info.centerLat + halfDegLat).coerceAtMost(info.north)
        val w = (info.centerLon - halfDegLon).coerceAtLeast(info.west)
        val e = (info.centerLon + halfDegLon).coerceAtMost(info.east)

        val query = """
            [out:json][timeout:25];
            (
              way["highway"~"^(trunk|primary|secondary|tertiary|unclassified|residential|cycleway|footway|pedestrian|path|trunk_link|primary_link|secondary_link|tertiary_link)$"]($s,$w,$n,$e);
            );
            out body;
            >;
            out skel qt;
        """.trimIndent()
        val postBody = "data=" + URLEncoder.encode(query, "UTF-8")

        onProgress(8)
        var jsonText: String? = null
        var lastError: String? = null
        for ((epIdx, ep) in OVERPASS_ENDPOINTS.withIndex()) {
            onProgress((10 + epIdx * 8).coerceAtMost(30))
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(ep).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10_000
                    readTimeout = 28_000
                    doOutput = true
                    setRequestProperty("User-Agent", "OfflineTransitMap-Android")
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                }
                conn.outputStream.use { it.write(postBody.toByteArray(Charsets.UTF_8)) }
                if (conn.responseCode in 200..299) {
                    onProgress(35)
                    jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    break
                } else {
                    lastError = "HTTP ${conn.responseCode}"
                }
            } catch (ex: Exception) {
                lastError = ex.message
            } finally {
                conn?.disconnect()
            }
        }
        val body = jsonText ?: throw IllegalStateException("OpenStreetMap道路データの取得に失敗しました ($lastError)")
        onProgress(45)

        val root = JSONObject(body)
        val elements = root.optJSONArray("elements")
            ?: throw IllegalStateException("OpenStreetMapの応答に道路要素がありません")

        val osmNodes = HashMap<Long, Pair<Double, Double>>(32768)
        for (i in 0 until elements.length()) {
            val el = elements.optJSONObject(i) ?: continue
            if (el.optString("type") == "node") {
                val id = el.optLong("id", -1L)
                if (id >= 0L) {
                    osmNodes[id] = Pair(el.optDouble("lat"), el.optDouble("lon"))
                }
            }
        }
        onProgress(60)

        if (outputDbFile.exists()) outputDbFile.delete()
        cleanupSqliteSidecars(outputDbFile)
        outputDbFile.parentFile?.mkdirs()

        val snapper = CompactSpatialSnapper(16384)
        val seenEdges = CompactLongHashSet(32768)
        var edgeId = 0

        val db = SQLiteDatabase.openOrCreateDatabase(outputDbFile, null)
        try {
            applyFastWritePragmas(db)
            db.execSQL("CREATE TABLE road_nodes (id INTEGER PRIMARY KEY, lat REAL NOT NULL, lon REAL NOT NULL, grid INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE road_edges (id INTEGER PRIMARY KEY, u INTEGER NOT NULL, v INTEGER NOT NULL, dist_m INTEGER NOT NULL, is_walk INTEGER NOT NULL, is_bike INTEGER NOT NULL, road_class INTEGER NOT NULL, grid INTEGER NOT NULL)")

            val insertEdgeStmt = db.compileStatement(
                "INSERT INTO road_edges (id, u, v, dist_m, is_walk, is_bike, road_class, grid) VALUES (?, ?, ?, ?, ?, ?, ?, ?)"
            )
            db.beginTransaction()
            try {
                for (i in 0 until elements.length()) {
                    val el = elements.optJSONObject(i) ?: continue
                    if (el.optString("type") != "way") continue
                    val tags = el.optJSONObject("tags") ?: continue
                    val hw = tags.optString("highway", "")
                    val roadClass = when (hw) {
                        "trunk", "primary", "trunk_link", "primary_link" -> 1
                        "secondary", "tertiary", "secondary_link", "tertiary_link" -> 2
                        "cycleway" -> 3
                        "pedestrian", "footway", "path" -> 5
                        else -> 4
                    }
                    val nodeIds = el.optJSONArray("nodes") ?: continue
                    if (nodeIds.length() < 2) continue

                    var prevNode = -1
                    for (j in 0 until nodeIds.length()) {
                        val coord = osmNodes[nodeIds.optLong(j)] ?: continue
                        val nid = snapper.getOrAddNode(coord.first, coord.second)
                        if (prevNode != -1 && prevNode != nid) {
                            val lo = min(prevNode, nid).toLong()
                            val hi = max(prevNode, nid).toLong()
                            val key = (lo shl 32) or (hi and 0xFFFFFFFFL)
                            if (seenEdges.add(key)) {
                                val uLat = snapper.latOf(prevNode)
                                val uLon = snapper.lonOf(prevNode)
                                val vLat = snapper.latOf(nid)
                                val vLon = snapper.lonOf(nid)
                                val distM = approxDistanceMeters(uLat, uLon, vLat, vLon).roundToInt().coerceAtLeast(1)
                                insertEdgeStmt.bindLong(1, edgeId.toLong())
                                insertEdgeStmt.bindLong(2, prevNode.toLong())
                                insertEdgeStmt.bindLong(3, nid.toLong())
                                insertEdgeStmt.bindLong(4, distM.toLong())
                                insertEdgeStmt.bindLong(5, 1L)
                                insertEdgeStmt.bindLong(6, 1L)
                                insertEdgeStmt.bindLong(7, roadClass.toLong())
                                insertEdgeStmt.bindLong(8, gridCellKey(uLat, uLon).toLong())
                                insertEdgeStmt.executeInsert()
                                edgeId++
                            }
                        }
                        prevNode = nid
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                insertEdgeStmt.close()
            }

            check(snapper.size > 0 && edgeId > 0) {
                "${info.name}の道路データを取得できませんでした"
            }

            onProgress(82)
            val insertNodeStmt = db.compileStatement(
                "INSERT INTO road_nodes (id, lat, lon, grid) VALUES (?, ?, ?, ?)"
            )
            db.beginTransaction()
            try {
                for (nid in 0 until snapper.size) {
                    val lat = snapper.latOf(nid)
                    val lon = snapper.lonOf(nid)
                    insertNodeStmt.bindLong(1, nid.toLong())
                    insertNodeStmt.bindDouble(2, lat)
                    insertNodeStmt.bindDouble(3, lon)
                    insertNodeStmt.bindLong(4, gridCellKey(lat, lon).toLong())
                    insertNodeStmt.executeInsert()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
                insertNodeStmt.close()
            }

            onProgress(94)
            db.execSQL("CREATE INDEX idx_road_nodes_grid ON road_nodes(grid)")
            db.execSQL("CREATE INDEX idx_road_edges_grid ON road_edges(grid)")
            onProgress(99)
        } catch (t: Throwable) {
            runCatching { db.close() }
            outputDbFile.delete()
            cleanupSqliteSidecars(outputDbFile)
            throw t
        }
        db.close()
        cleanupSqliteSidecars(outputDbFile)

        return BuildSummary(snapper.size, edgeId, 1)
    }
}
