package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.GZIPOutputStream

class PmtilesRoadDbBuilderTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun tileIdToZxy_matchesOfficialPmtilesSpecVectors() {
        assertEquals(Triple(0, 0, 0), PmtilesRoadDbBuilder.tileIdToZxy(0L))
        assertEquals(Triple(1, 0, 1), PmtilesRoadDbBuilder.tileIdToZxy(2L))
        assertEquals(Triple(1, 1, 1), PmtilesRoadDbBuilder.tileIdToZxy(3L))
        assertEquals(Triple(14, 14546, 6463), PmtilesRoadDbBuilder.tileIdToZxy(293554758L))
        assertEquals(Triple(14, 14552, 6451), PmtilesRoadDbBuilder.tileIdToZxy(293554628L))
        assertEquals(Triple(15, 29104, 12902), PmtilesRoadDbBuilder.tileIdToZxy(1174218515L))
    }

    @Test
    fun classifyRoad_handlesWalkBikeAndExclusions() {
        assertNull(PmtilesRoadDbBuilder.classifyRoad("highway", "motorway"))
        assertNull(PmtilesRoadDbBuilder.classifyRoad("rail", "rail"))
        assertNull(PmtilesRoadDbBuilder.classifyRoad("path", "sidewalk"))
        assertEquals(Triple(1, 1, 1), PmtilesRoadDbBuilder.classifyRoad("major_road", "primary"))
        assertEquals(Triple(1, 1, 2), PmtilesRoadDbBuilder.classifyRoad("medium_road", "tertiary"))
        assertEquals(Triple(1, 1, 3), PmtilesRoadDbBuilder.classifyRoad("path", "cycleway"))
        assertEquals(Triple(1, 1, 4), PmtilesRoadDbBuilder.classifyRoad("minor_road", "residential"))
        assertEquals(Triple(1, 0, 8), PmtilesRoadDbBuilder.classifyRoad("path", "steps"))
    }

    @Test
    fun decodeRoadsLayer_supportsProtomapsV3PmapKindKeys() {
        // Protomaps v3 (kanagawa.pmtiles / osaka.pmtiles 等) の pmap:kind / pmap:kind_detail を含むMVTを合成
        val mvtRaw = buildSyntheticRoadMvt(
            kindKey = "pmap:kind",
            kindValue = "major_road",
            detailKey = "pmap:kind_detail",
            detailValue = "primary"
        )
        val gzipped = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(mvtRaw) }
        }.toByteArray()

        val lines = PmtilesRoadDbBuilder.decodeRoadsLayerFromTile(
            tileBytes = gzipped,
            z = 14,
            x = 14546,
            y = 6463,
            tileCompression = 2
        )

        assertEquals(1, lines.size)
        val line = lines.first()
        assertEquals(1, line.isWalk)
        assertEquals(1, line.isBike)
        assertEquals(1, line.roadClass)
        assertTrue(line.points.size >= 2)
        // 横浜駅付近 (z=14, x=14546, y=6463) の座標帯に収まること
        assertTrue(line.points[0].first in 35.40..35.55)
        assertTrue(line.points[0].second in 139.55..139.70)
    }

    @Test
    fun spatialSnapper_snapsNearbyAndSeparatesDistant() {
        val snapper = PmtilesRoadDbBuilder.CompactSpatialSnapper(64)
        val id1 = snapper.getOrAddNode(35.46580, 139.62230)
        // 約3m離れた点は同一ノードにスナップ
        val id2 = snapper.getOrAddNode(35.46582, 139.62232)
        // 約50m離れた点は別ノード
        val id3 = snapper.getOrAddNode(35.46625, 139.62230)

        assertEquals(id1, id2)
        assertTrue(id3 != id1)
        assertEquals(2, snapper.size)
    }

    @Test
    fun realTokyoPmtiles_extractsThousandsOfValidRoadNodesAndEdges() {
        val candidates = listOf(
            File("src/main/assets/bootstrap/tokyo.pmtiles"),
            File("app/src/main/assets/bootstrap/tokyo.pmtiles")
        )
        val tokyoPmtiles = candidates.firstOrNull { it.exists() }
        assertNotNull("tokyo.pmtiles asset should exist for verification", tokyoPmtiles)

        val (nodes, edges) = PmtilesRoadDbBuilder.sampleExtractRoadsFromPmtiles(tokyoPmtiles!!, maxTiles = 5)
        assertTrue("Expected > 200 road nodes from 5 z14 tiles, got $nodes", nodes > 200)
        assertTrue("Expected > 200 road edges from 5 z14 tiles, got $edges", edges > 200)

        // ヘッダー確認
        RandomAccessFile(tokyoPmtiles, "r").use { raf ->
            val header = PmtilesRoadDbBuilder.readHeader(raf)
            assertTrue(header.maxZoom >= 14)
        }
    }

    @Test
    fun hasValidRoadGraphData_rejectsEmpty20KbSkeletonFile() {
        val stub20kb = tempFolder.newFile("roads_osaka_empty.db")
        val bytes = ByteArray(20480)
        val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, bytes, 0, magic.size)
        stub20kb.writeBytes(bytes)

        // ヘッダー自体は SQLite だが、20,480バイトの空スケルトンは hasValidRoadGraphData で false になること
        RoadDownloadManager.validateRoadDbFile(stub20kb)
        assertFalse(RoadDownloadManager.hasValidRoadGraphData(stub20kb))
    }

    @Test
    fun decodeRoadsLayer_supportsOpenMapTilesTransportationLayer() {
        val mvtRaw = buildSyntheticRoadMvt(
            layerName = "transportation",
            kindKey = "class",
            kindValue = "primary",
            detailKey = "subclass",
            detailValue = "primary"
        )
        val gzipped = ByteArrayOutputStream().apply {
            GZIPOutputStream(this).use { it.write(mvtRaw) }
        }.toByteArray()

        val lines = PmtilesRoadDbBuilder.decodeRoadsLayerFromTile(
            tileBytes = gzipped,
            z = 14,
            x = 14546,
            y = 6463,
            tileCompression = 2
        )
        assertEquals(1, lines.size)
        assertEquals(1, lines.first().isWalk)
        assertEquals(1, lines.first().isBike)
        assertEquals(1, lines.first().roadClass)
    }

    @Test
    fun pmtilesBuilder_doesNotCallExecSqlForJournalModePragma() {
        // Android SQLiteDatabase.execSQL("PRAGMA journal_mode = ...") は SQLiteException で必ず失敗するため回帰防止
        val src = listOf(
            File("src/main/java/com/example/offlinetransitmap/PmtilesRoadDbBuilder.kt"),
            File("app/src/main/java/com/example/offlinetransitmap/PmtilesRoadDbBuilder.kt")
        ).firstOrNull { it.exists() }
        assertNotNull(src)
        val content = src!!.readText(Charsets.UTF_8)
        assertFalse(
            "execSQL must not be used for PRAGMA journal_mode on Android",
            Regex("""execSQL\s*\(\s*"PRAGMA\s+journal_mode""", RegexOption.IGNORE_CASE).containsMatchIn(content)
        )
    }

    // ------------------------------------------------------------------------
    // MVT Protobuf テストデータビルダー
    // ------------------------------------------------------------------------

    private fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    private fun writeLengthDelimited(out: ByteArrayOutputStream, fieldNum: Int, payload: ByteArray) {
        writeVarint(out, ((fieldNum shl 3) or 2).toLong())
        writeVarint(out, payload.size.toLong())
        out.write(payload)
    }

    private fun zigzagEncode(v: Int): Long = ((v shl 1) xor (v shr 31)).toLong() and 0xFFFFFFFFL

    private fun buildSyntheticRoadMvt(
        kindKey: String,
        kindValue: String,
        detailKey: String,
        detailValue: String,
        layerName: String = "roads"
    ): ByteArray {
        val value1 = ByteArrayOutputStream().also { writeLengthDelimited(it, 1, kindValue.toByteArray()) }.toByteArray()
        val value2 = ByteArrayOutputStream().also { writeLengthDelimited(it, 1, detailValue.toByteArray()) }.toByteArray()

        val tagsBytes = ByteArrayOutputStream().apply {
            writeVarint(this, 0); writeVarint(this, 0) // keys[0] -> values[0]
            writeVarint(this, 1); writeVarint(this, 1) // keys[1] -> values[1]
        }.toByteArray()

        // MoveTo(1000, 1000), LineTo(+600, +400)
        val geomBytes = ByteArrayOutputStream().apply {
            writeVarint(this, ((1 shl 3) or 1).toLong()) // MoveTo count=1
            writeVarint(this, zigzagEncode(1000))
            writeVarint(this, zigzagEncode(1000))
            writeVarint(this, ((1 shl 3) or 2).toLong()) // LineTo count=1
            writeVarint(this, zigzagEncode(600))
            writeVarint(this, zigzagEncode(400))
        }.toByteArray()

        val featureBytes = ByteArrayOutputStream().apply {
            writeLengthDelimited(this, 2, tagsBytes)
            writeVarint(this, ((3 shl 3) or 0).toLong()); writeVarint(this, 2L) // LINESTRING
            writeLengthDelimited(this, 4, geomBytes)
        }.toByteArray()

        val layerBytes = ByteArrayOutputStream().apply {
            writeLengthDelimited(this, 1, layerName.toByteArray())
            writeLengthDelimited(this, 2, featureBytes)
            writeLengthDelimited(this, 3, kindKey.toByteArray())
            writeLengthDelimited(this, 3, detailKey.toByteArray())
            writeLengthDelimited(this, 4, value1)
            writeLengthDelimited(this, 4, value2)
            writeVarint(this, ((5 shl 3) or 0).toLong()); writeVarint(this, 4096L) // extent
        }.toByteArray()

        return ByteArrayOutputStream().apply {
            writeLengthDelimited(this, 3, layerBytes)
        }.toByteArray()
    }
}
