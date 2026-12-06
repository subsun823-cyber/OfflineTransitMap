package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MapStyleValidationTest {

    @Test
    fun offlineStyleSeparatesJrShinkansenPrivateAndSubwayRailLayers() {
        val tokyo = KantoPrefectures.all.first { it.id == "tokyo" }
        val styleJson = offlineMultiStyleJson(
            downloadedPrefectures = listOf(tokyo to File("tokyo.pmtiles")),
            stationsGeoJson = """{"type":"FeatureCollection","features":[]}""",
            stationMinZoom = 11.0
        )

        // JR・新幹線・私鉄（単線1本）・地下鉄の分離レイヤーが roads と transit の両スキーマに存在し、旧無差別破線レイヤーが無いこと
        assertTrue(styleJson.contains(""""id": "rail-jr-casing-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-jr-dash-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-jr-casing-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-jr-dash-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-shinkansen-casing-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-shinkansen-dash-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-shinkansen-casing-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-private-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-private-tokyo""""))
        assertFalse(styleJson.contains(""""id": "rail-private-casing-tokyo""""))
        assertFalse(styleJson.contains(""""id": "transit-rail-casing-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-subway-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-subway-tokyo""""))
        assertTrue(styleJson.contains(""""id": "rail-name-tokyo""""))
        assertTrue(styleJson.contains(""""id": "transit-rail-name-tokyo""""))
        // JR・私鉄の色が真っ黒 (#111111 / #000000) から控えめなチャコール系になっていること
        assertFalse(styleJson.contains(""""line-color": "#111111""""))
        assertFalse(styleJson.contains(""""line-color": "#000000""""))
        assertTrue(styleJson.contains(""""line-color": "#6b737e""""))
        assertTrue(styleJson.contains(""""line-color": "#5c6470""""))

        // 施設の青点レイヤーが廃止され、Google Maps 風水滴ピン＋インフラ分離＋目的地ピンになっていること
        assertFalse(styleJson.contains(""""id": "pois-dot"""))
        assertTrue(styleJson.contains(""""id": "pois-symbols-tokyo""""))
        assertTrue(styleJson.contains(""""id": "pois-infra-symbols-tokyo""""))
        assertTrue(styleJson.contains(""""id": "key-pois-symbols""""))
        assertTrue(styleJson.contains(""""id": "destination-pin""""))
        assertTrue(styleJson.contains(""""icon-anchor": "bottom""""))
        assertTrue(styleJson.contains(""""key-pois":"""))
        assertTrue(styleJson.contains(""""poi-restaurant""""))
        assertTrue(styleJson.contains(""""poi-convenience""""))
        assertTrue(styleJson.contains(""""poi-hospital""""))
        assertTrue(styleJson.contains(""""poi-default""""))

        // 生成されたスタイルJSON全体とすべてのPOI式が厳密に有効なJSONであること
        assertValidJson(styleJson)
        assertValidJson(POI_ICON_EXPRESSION)
        assertValidJson(POI_INFRA_KINDS_FILTER)
        assertValidJson(POI_LABEL_COLOR_EXPRESSION_LIGHT)
        assertValidJson(POI_LABEL_COLOR_EXPRESSION_DARK)
        assertValidJson(POI_SORT_KEY_EXPRESSION)
    }

    private fun assertValidJson(input: String) {
        var i = 0
        val n = input.length
        fun skipWs() {
            while (i < n && input[i] in " \t\r\n") i++
        }
        fun expect(ch: Char) {
            skipWs()
            if (i >= n || input[i] != ch) {
                val ctx = input.substring((i - 30).coerceAtLeast(0), (i + 30).coerceAtMost(n))
                throw AssertionError("Expected '$ch' at index $i near: $ctx")
            }
            i++
        }
        fun parseString() {
            expect('"')
            while (i < n) {
                val c = input[i++]
                if (c == '\\') {
                    if (i >= n) throw AssertionError("Unterminated escape at $i")
                    i++
                } else if (c == '"') {
                    return
                }
            }
            throw AssertionError("Unterminated string")
        }
        fun parseValue() {
            skipWs()
            if (i >= n) throw AssertionError("Unexpected EOF")
            when (val c = input[i]) {
                '{' -> {
                    i++
                    skipWs()
                    if (i < n && input[i] == '}') { i++; return }
                    while (true) {
                        parseString()
                        expect(':')
                        parseValue()
                        skipWs()
                        if (i < n && input[i] == ',') { i++; continue }
                        expect('}')
                        return
                    }
                }
                '[' -> {
                    i++
                    skipWs()
                    if (i < n && input[i] == ']') { i++; return }
                    while (true) {
                        parseValue()
                        skipWs()
                        if (i < n && input[i] == ',') { i++; continue }
                        expect(']')
                        return
                    }
                }
                '"' -> parseString()
                't' -> {
                    if (!input.startsWith("true", i)) throw AssertionError("Invalid token at $i")
                    i += 4
                }
                'f' -> {
                    if (!input.startsWith("false", i)) throw AssertionError("Invalid token at $i")
                    i += 5
                }
                'n' -> {
                    if (!input.startsWith("null", i)) throw AssertionError("Invalid token at $i")
                    i += 4
                }
                '-', in '0'..'9' -> {
                    if (c == '-') i++
                    var hasDigit = false
                    while (i < n && input[i] in '0'..'9') { i++; hasDigit = true }
                    if (!hasDigit) throw AssertionError("Invalid number at $i")
                    if (i < n && input[i] == '.') {
                        i++
                        while (i < n && input[i] in '0'..'9') i++
                    }
                    if (i < n && (input[i] == 'e' || input[i] == 'E')) {
                        i++
                        if (i < n && (input[i] == '+' || input[i] == '-')) i++
                        while (i < n && input[i] in '0'..'9') i++
                    }
                }
                else -> {
                    val ctx = input.substring((i - 30).coerceAtLeast(0), (i + 30).coerceAtMost(n))
                    throw AssertionError("Unexpected char '$c' at $i near: $ctx")
                }
            }
        }
        parseValue()
        skipWs()
        if (i != n) throw AssertionError("Trailing content at index $i")
    }

    @Test
    fun darkModeDistinguishesJrPrivateAndShinkansenTracks() {
        val jrCasing = mapPaintColor(true, "rail-jr-casing-tokyo", "line-color", "#6b737e")
        val jrDash = mapPaintColor(true, "rail-jr-dash-tokyo", "line-color", "#ffffff")
        val privateRail = mapPaintColor(true, "rail-private-tokyo", "line-color", "#5c6470")
        val shinkansenCasing = mapPaintColor(true, "rail-shinkansen-casing-tokyo", "line-color", "#4a86c8")

        // JR・新幹線・私鉄のメインカラーが明確に区別され、私鉄は控えめな単線色であること
        assertEquals("#6e7b8b", privateRail)
        assertNotEquals("#151a22", jrCasing)
        assertNotEquals("#151a22", shinkansenCasing)
        assertNotEquals(jrCasing, privateRail)
        assertNotEquals(jrCasing, shinkansenCasing)
        assertNotEquals(jrCasing, jrDash)
        assertEquals("#c4d3e3", mapPaintColor(true, "rail-name-tokyo", "text-color", "#3f4d5e"))
        assertEquals("#90caf9", mapPaintColor(true, "key-pois-symbols", "text-color", "#1967d2"))
    }

    @Test
    fun pinFocusCameraInsetsKeepPinAboveBottomSheetAndWithinViewport() {
        val (top0, bottom0) = computePinFocusCameraInsets(
            viewHeightPx = 2400,
            topInsetPx = 144,
            bottomOverlayPx = 0,
            density = 3.0f
        )
        assertEquals(0.0, top0, 0.01)
        assertEquals(0.0, bottom0, 0.01)

        // 標準的なボトムシート（約1050px）表示時: 下部余白に14dpの余裕を加え、可視エリア中央へピンを配置
        val (top1, bottom1) = computePinFocusCameraInsets(
            viewHeightPx = 2400,
            topInsetPx = 144,
            bottomOverlayPx = 1050,
            density = 3.0f
        )
        assertEquals(144.0, top1, 0.01)
        assertEquals(1092.0, bottom1, 0.01)

        // 極端に高いカードでも画面高さの安全な上限内に収めること（MapLibreクラッシュ防止）
        val (top2, bottom2) = computePinFocusCameraInsets(
            viewHeightPx = 2400,
            topInsetPx = 144,
            bottomOverlayPx = 2200,
            density = 3.0f
        )
        assertTrue(top2 + bottom2 <= 2400 * 0.82 + 1.0)
        assertTrue(bottom2 <= 2400 * 0.68 + 1.0)
    }
}
