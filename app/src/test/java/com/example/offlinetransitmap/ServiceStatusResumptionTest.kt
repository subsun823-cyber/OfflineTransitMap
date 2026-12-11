package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceStatusResumptionTest {

    @Test
    fun odptResumedWithDelayIsNotClassifiedAsSuspended() {
        val text = "京王線は、人身事故の影響で運転を見合わせていましたが、19時15分ごろに再開いたしました。なお、上下線に遅れと一部運休がでています。"
        assertTrue(ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(text))
        assertEquals("delay", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転見合わせ", text))
        assertEquals("delay", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("", text))
    }

    @Test
    fun odptResumedWithNoDelayOrNormalIsNotSuspended() {
        val resumedOnly = "小田原線は、信号確認の影響で運転見合わせとなっていましたが、19時10分ごろに再開いたしました。"
        assertEquals("info", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運行情報", resumedOnly))

        val resumedNormal = "田園都市線は、安全確認のため運転を見合わせておりましたが、18時45分頃に運転を再開しました。現在、平常どおり運転しています。"
        assertEquals("normal", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転再開", resumedNormal))
    }

    @Test
    fun estimatedResumptionTimeAndPartialOngoingSuspensionRemainSuspended() {
        val estimateOnly = "中央線快速は、人身事故の影響で上下線で運転を見合わせています。運転再開は19時50分頃を見込んでいます。"
        assertFalse(ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(estimateOnly))
        assertEquals("suspend", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転見合わせ", estimateOnly))

        val estimatePhrase2 = "人身事故のため運転見合わせ中です。20時00分ごろに再開予定です。"
        assertFalse(ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(estimatePhrase2))
        assertEquals("suspend", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転見合わせ", estimatePhrase2))

        val partialOngoing = "高尾〜大月間で運転を再開しましたが、大月〜甲府間では引き続き運転を見合わせています。"
        assertFalse(ServiceStatusTextClassifier.isResumedWithoutOngoingSuspension(partialOngoing))
        assertEquals("suspend", OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転見合わせ", partialOngoing))
    }

    @Test
    fun jrEastPublicHtmlResumedMessageIsDowngradedFromSuspend() {
        val html = """
            <li class="traininfo-routes__table__item">
              <span class="traininfo-routes__name">中央線快速</span>
              <p class="traininfo-routes__status suspend"><span>運転見合わせ</span></p>
              <p class="traininfo-routes__note">中央線快速電車は、人身事故の影響で運転を見合わせていましたが、19時20分ごろに再開いたしました。上下線の一部列車に遅れがでています。</p>
            </li>
            <li class="traininfo-routes__table__item">
              <span class="traininfo-routes__name">南武線</span>
              <p class="traininfo-routes__status suspend"><span>運転見合わせ</span></p>
              <p class="traininfo-routes__note">南武線は、踏切安全確認の影響で上下線で運転を見合わせています。運転再開は20時10分頃を見込んでいます。</p>
            </li>
        """.trimIndent()

        val list = JrEastRealtimeManager.parseJrEastPublicTrainInfoHtml(html, 1_700_000_000L)
        assertEquals(2, list.size)

        val chuo = list.first { it.lineNameJa == "中央線快速" }
        assertEquals("delay", chuo.statusKind)
        assertEquals("遅延", chuo.statusLabel)

        val nambu = list.first { it.lineNameJa == "南武線" }
        assertEquals("suspend", nambu.statusKind)
        assertEquals("運転見合わせ", nambu.statusLabel)
    }

    @Test
    fun jrCentralConventionalAndShinkansenResumedMessagesAreNotSuspended() {
        val zairaisenJson = """
            {
              "check": "1",
              "message_info": [
                {
                  "trainline": [{"lang": "ja", "name": "東海道線(熱海～豊橋)"}],
                  "delivery_msg": [
                    {"lang": "ja", "message": "踏切確認の影響で運転を見合わせていましたが、19時10分ごろに再開いたしました。上下線に遅れが発生しています。"}
                  ]
                }
              ],
              "events": [
                {
                  "no": "1",
                  "imp_line": [{"lang": "ja", "name": "東海道線(熱海～豊橋)"}],
                  "status_id": "0001",
                  "status": [{"lang": "ja", "name": "運転見合わせ"}]
                }
              ]
            }
        """.trimIndent()
        val zairaisen = JrCentralRealtimeManager.parseJrCentralZairaisenUnkouJson(zairaisenJson, 1_700_000_000L)
        val tokaido = zairaisen.first { it.lineId == "tokaido_shizuoka" }
        assertEquals("delay", tokaido.statusKind)
        assertEquals("遅延", tokaido.statusLabel)

        val shinkansenStatusJson = """{"serviceStatusInfo": {"serviceStatusIsEnabled": true, "data": []}}"""
        val shinkansenTi01Json = """{"screen": {"message": "東海道新幹線は停電の影響で運転を見合わせていましたが、19時05分ごろに再開いたしました。一部列車に遅れが出ています。"}}"""
        val shinkansen = JrCentralRealtimeManager.parseJrCentralShinkansenStatusJson(
            shinkansenStatusJson,
            shinkansenTi01Json,
            1_700_000_000L
        )
        assertEquals("delay", shinkansen?.statusKind)
        assertEquals("遅延", shinkansen?.statusLabel)
    }
}
