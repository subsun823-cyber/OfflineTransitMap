package com.example.offlinetransitmap

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class JrCentralRealtimeManagerTest {

    @Test
    fun parseZairaisenUnkouJson_handlesBomLiveDelayAndBaselineNormalLines() {
        // 実際のJR東海公式 unkou.json（UTF-8 BOM付き・身延線遅延イベント）を再現
        val sampleJson = "\uFEFF" + """
            {
              "check": "1",
              "create_time": "20261209",
              "ono": "0000000000068750",
              "message_info": [
                {
                  "trainline": [{"lang": "ja", "name": "身延線"}, {"lang": "en", "name": "Minobu Line"}],
                  "delivery_msg": [
                    {"lang": "ja", "message": "甲府駅で、他列車からの接続待ちの影響により、一部の列車に遅れが発生しています。"},
                    {"lang": "en", "message": "Some services have been delayed."}
                  ]
                }
              ],
              "events": [
                {
                  "no": "1",
                  "imp_line": [{"lang": "ja", "name": "身延線"}],
                  "express_name": "",
                  "other_liner_name": [{"lang": "ja", "name": ""}],
                  "status_id": "0006",
                  "status": [{"lang": "ja", "name": "遅れ／運休あり"}],
                  "cause": [{"lang": "ja", "name": "他列車からの接続待ち"}],
                  "accident_sec": [{"lang": "ja", "name": "甲府"}]
                },
                {
                  "no": "2",
                  "imp_line": [{"lang": "ja", "name": "東海道線(熱海～豊橋)"}],
                  "express_name": "",
                  "other_liner_name": [{"lang": "ja", "name": ""}],
                  "status_id": "0001",
                  "status": [{"lang": "ja", "name": "運転見合わせ"}],
                  "imp_sec_from": [{"lang": "ja", "name": "富士"}],
                  "imp_sec_to": [{"lang": "ja", "name": "静岡"}],
                  "direction": [{"lang": "ja", "name": "上下線"}],
                  "cause": [{"lang": "ja", "name": "安全確認"}],
                  "accident_sec": [{"lang": "ja", "name": "清水駅"}]
                }
              ],
              "trans_info": []
            }
        """.trimIndent()

        val parsed = JrCentralRealtimeManager.parseJrCentralZairaisenUnkouJson(sampleJson, 1_796_828_400L)
        assertTrue(parsed.size >= 13)

        val minobu = parsed.firstOrNull { it.lineId == "minobu" }
        assertNotNull(minobu)
        assertEquals("身延線", minobu!!.lineNameJa)
        assertEquals("CC", minobu.linePrefix)
        assertEquals("delay", minobu.statusKind)
        assertTrue(minobu.noteText.contains("甲府駅"))

        val tokaidoShizuoka = parsed.firstOrNull { it.lineId == "tokaido_shizuoka" }
        assertNotNull(tokaidoShizuoka)
        assertEquals("CA", tokaidoShizuoka!!.linePrefix)
        assertEquals("suspend", tokaidoShizuoka.statusKind)
        assertTrue(tokaidoShizuoka.noteText.contains("安全確認"))
        assertTrue(tokaidoShizuoka.noteText.contains("富士〜静岡間"))

        // イベントのない御殿場線・飯田線は平常運転として収録される
        val gotemba = parsed.firstOrNull { it.lineId == "gotemba" }
        assertNotNull(gotemba)
        assertEquals("CB", gotemba!!.linePrefix)
        assertEquals("normal", gotemba.statusKind)
        assertEquals("平常運転", gotemba.statusLabel)
    }

    @Test
    fun parseShinkansenStatusJson_distinguishesNormalWithSanyoNoticeFromTokaidoDisruption() {
        val normalServiceStatus = """
            {
              "suspensionInfoIsEnabled": true,
              "serviceStatusInfo": {
                "datetime": 1796828400,
                "updateFlag": false,
                "serviceStatusIsEnabled": false,
                "serviceHistoryIsEnabled": false,
                "data": []
              }
            }
        """.trimIndent()
        val normalTi01 = """
            {
              "screen": {
                "tableLayoutFlag": false,
                "message": null,
                "noticeList": [
                  {
                    "noticeTitle": "■山陽新幹線　一部列車の行先変更及び区間運休について■",
                    "contents": "山陽新幹線から九州新幹線に直通する一部の列車で区間運休が発生しています。"
                  }
                ]
              }
            }
        """.trimIndent()

        val normal = JrCentralRealtimeManager.parseJrCentralShinkansenStatusJson(normalServiceStatus, normalTi01, 1_796_828_400L)
        assertNotNull(normal)
        assertEquals("東海道新幹線", normal!!.lineNameJa)
        assertEquals("normal", normal.statusKind)
        assertEquals("平常運転", normal.statusLabel)

        val delayedServiceStatus = """
            {
              "serviceStatusInfo": {
                "serviceStatusIsEnabled": true,
                "data": [{"message": "三島駅での安全確認の影響により、東海道新幹線の一部の列車に遅れが発生しています。"}]
              }
            }
        """.trimIndent()
        val delayed = JrCentralRealtimeManager.parseJrCentralShinkansenStatusJson(delayedServiceStatus, null, 1_796_828_400L)
        assertNotNull(delayed)
        assertEquals("delay", delayed!!.statusKind)
        assertTrue(delayed.noteText.contains("三島駅"))
    }

    @Test
    fun serviceStatusBoardAndLcdSnapshot_integrateJrCentralStatusesWithPriority() {
        val now = LocalDateTime.of(2026, 12, 9, 23, 55)
        val jrcStatuses = listOf(
            JrCentralRealtimeManager.JrCentralLineStatus(
                lineId = "tokaido_shinkansen",
                lineNameJa = "東海道新幹線",
                linePrefix = "",
                lineColorHex = 0xFF0072BCL,
                statusKind = "normal",
                statusLabel = "平常運転",
                noteText = "",
                updatedEpochSec = 1_796_828_400L
            ),
            JrCentralRealtimeManager.JrCentralLineStatus(
                lineId = "gotemba",
                lineNameJa = "御殿場線",
                linePrefix = "CB",
                lineColorHex = 0xFF40743CL,
                statusKind = "delay",
                statusLabel = "遅延",
                noteText = "松田駅での列車交換待ちの影響により、一部の列車に遅れが発生しています。",
                updatedEpochSec = 1_796_828_400L
            ),
            JrCentralRealtimeManager.JrCentralLineStatus(
                lineId = "sangu",
                lineNameJa = "参宮線",
                linePrefix = "",
                lineColorHex = 0xFF64748BL,
                statusKind = "delay",
                statusLabel = "遅延",
                noteText = "強風の影響により遅れが発生しています。",
                updatedEpochSec = 1_796_828_400L
            )
        )

        // 1. 運行情報ボード: JR東海カテゴリとして収録され、遅延件数にも反映される
        val board = buildMetroServiceStatusBoard(
            jrStatuses = emptyList(),
            privateStatuses = emptyList(),
            now = now,
            jrCentralStatuses = jrcStatuses
        )
        assertTrue(board.hasLiveFeed)
        assertEquals(2, board.delayedCount)
        assertEquals(1, board.normalCount)
        val gotembaItem = board.items.firstOrNull { it.lineName == "御殿場線" }
        assertNotNull(gotembaItem)
        assertEquals(MetroServiceCategory.JR_CENTRAL, gotembaItem!!.category)
        assertEquals("JR東海", gotembaItem.operatorName)
        assertEquals("CB", gotembaItem.linePrefix)
        assertEquals("御殿場駅", gotembaItem.focusStationName)

        // 2. 車内LCD（御殿場線乗車中）: 乗車中の御殿場線遅延が最優先表示される
        val lcdOnGotemba = buildLcdServiceInfoSnapshot(
            jrStatuses = emptyList(),
            privateStatuses = emptyList(),
            currentLineName = "御殿場線",
            currentLineColor = Color(0xFF40743C),
            nextTransferLineName = null,
            nextTransferLineColor = null,
            nextStationTransferLines = emptyList(),
            now = now,
            jrCentralStatuses = jrcStatuses
        )
        assertTrue(lcdOnGotemba.hasDisruption)
        assertEquals("御殿場線", lcdOnGotemba.items.first().lineName)

        // 3. 車内LCD（首都圏の埼京線乗車中）: 遠方の参宮線は除外され、関東・静岡接続の御殿場線は表示対象になる
        val lcdOnSaikyo = buildLcdServiceInfoSnapshot(
            jrStatuses = emptyList(),
            privateStatuses = emptyList(),
            currentLineName = "埼京線",
            currentLineColor = Color(0xFF00AC9A),
            nextTransferLineName = null,
            nextTransferLineColor = null,
            nextStationTransferLines = emptyList(),
            now = now,
            jrCentralStatuses = jrcStatuses
        )
        assertTrue(lcdOnSaikyo.items.any { it.lineName == "御殿場線" })
        assertFalse(lcdOnSaikyo.items.any { it.lineName == "参宮線" })
    }
}
