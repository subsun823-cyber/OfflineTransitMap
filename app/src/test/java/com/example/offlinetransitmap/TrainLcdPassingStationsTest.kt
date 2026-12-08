package com.example.offlinetransitmap

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class TrainLcdPassingStationsTest {

    @Test
    fun tobuTojoExpressExpandsPassingStations() {
        val ikebukuroToNarimasu = findIntermediatePassStations("TJ", "池袋", "成増").map { it.first }
        assertEquals(
            listOf("北池袋", "下板橋", "大山", "中板橋", "ときわ台", "上板橋", "東武練馬", "下赤塚"),
            ikebukuroToNarimasu
        )

        val shikiToFujimino = findIntermediatePassStations("TJ", "志木", "ふじみ野").map { it.first }
        assertEquals(listOf("柳瀬川", "みずほ台", "鶴瀬"), shikiToFujimino)

        val fujiminoToKawagoe = findIntermediatePassStations("TJ", "ふじみ野", "川越").map { it.first }
        assertEquals(listOf("上福岡", "新河岸"), fujiminoToKawagoe)

        // 副駅名 <...> 付き駅名でも正常に展開されること
        val ogawaToYorii = findIntermediatePassStations("TJ", "小川町", "みなみ寄居<ホンダ寄居前>").map { it.first }
        assertEquals(listOf("東武竹沢"), ogawaToYorii)
    }

    @Test
    fun tobuSkytreeIsesakiNikkoExpandsAndRespectsOshiageBranch() {
        // 浅草・とうきょうスカイツリー発着は支線の「押上」を誤って通過駅に含めない
        val skytreeToKitaSenju = findIntermediatePassStations("TS", "とうきょうスカイツリー", "北千住").map { it.first }
        assertFalse("押上 should not be between とうきょうスカイツリー and 北千住", "押上" in skytreeToKitaSenju)
        assertEquals(listOf("曳舟", "東向島", "鐘ヶ淵", "堀切", "牛田"), skytreeToKitaSenju)

        // 押上(スカイツリー前)発着は曳舟〜牛田を通過駅展開
        val oshiageToKitaSenju = findIntermediatePassStations("TS", "押上(スカイツリー前)", "北千住").map { it.first }
        assertEquals(listOf("曳舟", "東向島", "鐘ヶ淵", "堀切", "牛田"), oshiageToKitaSenju)

        // 草加 -> 新越谷（獨協大学前<草加松原> の表記ゆれ対応含む）
        val sokaToShinKoshigaya = findIntermediatePassStations("TS", "草加", "新越谷").map { it.first }
        assertEquals(listOf("獨協大学前", "新田", "蒲生"), sokaToShinKoshigaya)

        // TS -> TI 直通境界（東武動物公園 -> 久喜）
        val dobutsuToKuki = findIntermediatePassStations("TS", "東武動物公園", "久喜")
        assertEquals(listOf("和戸"), dobutsuToKuki.map { it.first })
        assertEquals("TI-02", dobutsuToKuki.first().second)

        // TS -> TN 直通境界（東武動物公園 -> 南栗橋）
        val dobutsuToMinamiKurihashi = findIntermediatePassStations("TS", "東武動物公園", "南栗橋")
        assertEquals(listOf("杉戸高野台", "幸手"), dobutsuToMinamiKurihashi.map { it.first })
        assertEquals(listOf("TN-02", "TN-03"), dobutsuToMinamiKurihashi.map { it.second })

        // TS -> TN 特急直通（春日部 -> 栃木）
        val kasukabeToTochigi = findIntermediatePassStations("TS", "春日部", "栃木").map { it.first }
        assertTrue("東武動物公園" in kasukabeToTochigi)
        assertTrue("南栗橋" in kasukabeToTochigi)
        assertTrue("新大平下" in kasukabeToTochigi)
    }

    @Test
    fun truncatedLineNamesResolveCorrectThemeAndPassStations() {
        // RouteSearch.shortenLabel(rawLineName, 8) による省略名
        val urbanParkTheme = resolveTrainLineTheme("東武アーバンパ…", "東武鉄道", 0L)
        assertEquals("TD", urbanParkTheme.linePrefix)

        val omiyaToIwatsuki = findIntermediatePassStations(urbanParkTheme.linePrefix, "大宮", "岩槻").map { it.first }
        assertEquals(listOf("北大宮", "大宮公園", "大和田", "七里"), omiyaToIwatsuki)

        val skytreeTheme = resolveTrainLineTheme("東武スカイツリ…", "東武鉄道", 0L)
        assertEquals("TS", skytreeTheme.linePrefix)

        val denentoshiTheme = resolveTrainLineTheme("田園都市線（有…", "東急電鉄", 0L)
        assertEquals("DT", denentoshiTheme.linePrefix)

        val shibuyaToFutako = findIntermediatePassStations(denentoshiTheme.linePrefix, "渋谷", "二子玉川").map { it.first }
        assertEquals(listOf("池尻大橋", "三軒茶屋", "駒沢大学", "桜新町", "用賀"), shibuyaToFutako)

        val tobuUtsunomiyaTheme = resolveTrainLineTheme("宇都宮線", "東武鉄道", 0L)
        assertEquals("TN", tobuUtsunomiyaTheme.linePrefix)
    }

    @Test
    fun seibuKeioOdakyuTokyuKeikyuKeiseiSotetsuExpandPassingStations() {
        // 西武新宿線 特急（26駅通過: 25駅上限超えも展開）
        val takadanobabaToHonKawagoe = findIntermediatePassStations("SS", "高田馬場", "本川越").map { it.first }
        assertEquals(26, takadanobabaToHonKawagoe.size)
        assertEquals("下落合", takadanobabaToHonKawagoe.first())
        assertEquals("南大塚", takadanobabaToHonKawagoe.last())

        // 西武拝島線分岐: 小平 -> 萩山は隣接駅（本川越側の駅を誤挿入しない）
        assertTrue(findIntermediatePassStations("SS", "小平", "萩山").isEmpty())
        assertEquals(
            listOf("萩山", "小川", "東大和市"),
            findIntermediatePassStations("SS", "小平", "玉川上水").map { it.first }
        )

        // 京王相模原線・高尾線分岐
        assertEquals(
            listOf("京王多摩川", "京王稲田堤", "京王よみうりランド", "稲城", "若葉台"),
            findIntermediatePassStations("KO", "調布", "京王永山").map { it.first }
        )
        assertEquals(
            listOf("京王片倉", "山田"),
            findIntermediatePassStations("KO", "北野", "めじろ台").map { it.first }
        )

        // 小田急江ノ島線・多摩線分岐
        assertEquals(
            listOf("東林間", "中央林間", "南林間", "鶴間"),
            findIntermediatePassStations("OH", "相模大野", "大和").map { it.first }
        )
        assertEquals(
            listOf("五月台", "栗平", "黒川", "はるひ野", "小田急永山"),
            findIntermediatePassStations("OH", "新百合ヶ丘", "小田急多摩センター").map { it.first }
        )

        // 東急目黒線 -> 東急新横浜線
        assertEquals(
            listOf("元住吉", "日吉", "新綱島"),
            findIntermediatePassStations("MG", "武蔵小杉", "新横浜").map { it.first }
        )

        // 京急本線（空港線飛び番を挟まず雑色・六郷土手のみ展開）＆空港線直通
        assertEquals(
            listOf("雑色", "六郷土手"),
            findIntermediatePassStations("KK", "京急蒲田", "京急川崎").map { it.first }
        )
        assertEquals(
            listOf("糀谷", "大鳥居", "穴守稲荷", "天空橋"),
            findIntermediatePassStations("KK", "京急蒲田", "羽田空港第3ターミナル").map { it.first }
        )

        // 京成本線・スカイアクセス線
        assertEquals(
            listOf("日暮里", "新三河島", "町屋", "千住大橋", "京成関屋", "堀切菖蒲園", "お花茶屋"),
            findIntermediatePassStations("KS", "京成上野", "青砥").map { it.first }
        )

        // 相鉄いずみ野線分岐（本線海老名側を誤挿入しない）
        assertEquals(
            listOf("南万騎が原", "緑園都市", "弥生台", "いずみ野", "いずみ中央", "ゆめが丘"),
            findIntermediatePassStations("SO", "二俣川", "湘南台").map { it.first }
        )
    }

    @Test
    fun resolveTrainLcdStateInsertsDimmedPassStationsForTobuExpress() {
        val now = LocalDateTime.of(2026, 11, 23, 12, 0)
        val leg = RouteLeg(
            isWalk = false,
            fromName = "大宮",
            toName = "春日部",
            depTime = now,
            arrTime = now.plusMinutes(15),
            operatorLabel = "東武鉄道",
            lineName = "東武アーバンパ…",
            lineColor = 0xFF0091DAL,
            headsign = "柏",
            trainType = "急行",
            intermediateStops = listOf("大宮", "岩槻", "春日部"),
            stopArrMinutes = listOf(0, 8, 15),
            tripRemainingStops = listOf("大宮", "岩槻", "春日部", "流山おおたかの森", "柏"),
            tripRemainingMinutes = listOf(0, 8, 15, 30, 36)
        )
        val theme = resolveTrainLineTheme(leg.lineName, leg.operatorLabel, leg.lineColor)
        val state = resolveTrainLcdState(
            trainLeg = leg,
            guidance = null,
            location = null,
            now = now.plusMinutes(2),
            linePrefix = theme.linePrefix
        )

        val passingNames = state.allStops.filter { it.isPassStation }.map { it.kanji }
        assertTrue("北大宮" in passingNames)
        assertTrue("七里" in passingNames)
        assertTrue("東岩槻" in passingNames)
        assertTrue("八木崎" in passingNames)

        // prevStopIndex / targetStopIndex は必ず停車駅（isPassStation == false）を指す
        assertFalse(state.allStops[state.prevStopIndex].isPassStation)
        assertFalse(state.allStops[state.targetStopIndex].isPassStation)
        assertEquals("大宮", state.allStops[state.prevStopIndex].kanji)
        assertEquals("岩槻", state.allStops[state.targetStopIndex].kanji)
        assertEquals("いわつき", state.allStops[state.targetStopIndex].hiragana)
    }

    @Test
    fun privateRailwayStationsResolveHiraganaProperly() {
        assertEquals("なります", resolveStationHiragana("成増", ""))
        assertEquals("わこうし", resolveStationHiragana("和光市", ""))
        assertEquals("あさかだい", resolveStationHiragana("朝霞台", ""))
        assertEquals("かすかべ", resolveStationHiragana("春日部", ""))
        assertEquals("とうぶどうぶつこうえん", resolveStationHiragana("東武動物公園", ""))
        assertEquals("ところざわ", resolveStationHiragana("所沢", ""))
        assertEquals("じゆうがおか", resolveStationHiragana("自由が丘", ""))
        assertEquals("けいきゅうかまた", resolveStationHiragana("京急蒲田", ""))
        assertEquals("ふたまたがわ", resolveStationHiragana("二俣川", ""))
    }

    @Test
    fun terminusOneStopBefore_hidesTopTypeAndDestinationAndShowsTerminusLabels() {
        val stops = listOf(
            TrainLcdStopItem(0, "八王子", "はちおうじ", "Hachioji", "JC-22", "22", 0, isAlightStation = false, transferLines = emptyList()),
            TrainLcdStopItem(1, "西八王子", "にしはちおうじ", "Nishi-Hachioji", "JC-23", "23", 3, isAlightStation = false, transferLines = emptyList()),
            TrainLcdStopItem(2, "高尾", "たかお", "Takao", "JC-24", "24", 6, isAlightStation = true, transferLines = emptyList())
        )

        // 終点1駅前（西八王子→高尾間）で次駅が高尾（高尾行）の場合: 終点判定 true
        assertTrue(isLcdTargetTrainTerminus("高尾", 2, stops, "高尾"))
        // 終点2駅前（八王子→西八王子間）で次駅が西八王子の場合: false
        assertFalse(isLcdTargetTrainTerminus("西八王子", 1, stops, "高尾"))
        // 途中降車駅（高尾行きの電車で立川下車・tripRemainingStops未展開時）: 行先不一致なので false
        val partialStops = listOf(
            TrainLcdStopItem(0, "国分寺", "こくぶんじ", "Kokubunji", "JC-16", "16", 0, isAlightStation = false, transferLines = emptyList()),
            TrainLcdStopItem(1, "立川", "たちかわ", "Tachikawa", "JC-19", "19", 6, isAlightStation = true, transferLines = emptyList())
        )
        assertFalse(isLcdTargetTrainTerminus("立川", 1, partialStops, "高尾"))

        // 種別・〇〇行の非表示制御
        assertTrue(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.NEXT_STATION, isTargetTerminus = true))
        assertTrue(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.ARRIVING_AT, isTargetTerminus = true))
        assertTrue(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.STOPPING_AT, isTargetTerminus = true))
        assertFalse(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.BEFORE_DEPARTURE, isTargetTerminus = true))
        assertFalse(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.STATION_TRANSFER, isTargetTerminus = true))
        assertFalse(shouldHideLcdTopTypeAndDestination(TrainLcdPhase.NEXT_STATION, isTargetTerminus = false))

        // 「次は終点」「まもなく終点」表記（漢字・ひらがな・英語）
        assertEquals("次は\n終点", resolveLcdStatusLabel(TrainLcdPhase.NEXT_STATION, TrainLcdLangMode.KANJI, true))
        assertEquals("つぎは\nしゅうてん", resolveLcdStatusLabel(TrainLcdPhase.NEXT_STATION, TrainLcdLangMode.HIRAGANA, true))
        assertEquals("Next\nTerminus", resolveLcdStatusLabel(TrainLcdPhase.NEXT_STATION, TrainLcdLangMode.ENGLISH, true))
        assertEquals("まもなく\n終点", resolveLcdStatusLabel(TrainLcdPhase.ARRIVING_AT, TrainLcdLangMode.KANJI, true))
        assertEquals("まもなく\nしゅうてん", resolveLcdStatusLabel(TrainLcdPhase.ARRIVING_AT, TrainLcdLangMode.HIRAGANA, true))
        assertEquals("Arriving at\nTerminus", resolveLcdStatusLabel(TrainLcdPhase.ARRIVING_AT, TrainLcdLangMode.ENGLISH, true))

        // 途中駅では従来通り「次は」「まもなく」
        assertEquals("次は", resolveLcdStatusLabel(TrainLcdPhase.NEXT_STATION, TrainLcdLangMode.KANJI, false))
        assertEquals("まもなく", resolveLcdStatusLabel(TrainLcdPhase.ARRIVING_AT, TrainLcdLangMode.KANJI, false))
    }

    @Test
    fun sesamiCroTrainTypeColorsMatchSaikyoTokyuTobuKeioAndJrSpecs() {
        val dummyColor = Color(0xFF009944)

        // 埼京線 (E233-7000): 各駅停車=緑, 快速=青, 通勤快速=マゼンタピンク
        val saikyoLocal = resolveTrainTypeDisplay("各駅停車", dummyColor, "埼京線", "JR東日本")
        assertEquals("各駅停車", saikyoLocal.first)
        assertEquals("Local", saikyoLocal.second)
        assertEquals(Color(0xFF009944), saikyoLocal.third)

        val saikyoRapid = resolveTrainTypeDisplay("快速", dummyColor, "埼京線", "JR東日本")
        assertEquals("快速", saikyoRapid.first)
        assertEquals("Rapid", saikyoRapid.second)
        assertEquals(Color(0xFF0072BC), saikyoRapid.third)

        val saikyoCommRapid = resolveTrainTypeDisplay("通勤快速", dummyColor, "埼京線", "JR東日本")
        assertEquals("通勤快速", saikyoCommRapid.first)
        assertEquals("Commuter Rapid", saikyoCommRapid.second)
        assertEquals(Color(0xFFE6007E), saikyoCommRapid.third)

        // 東急電鉄 (5050/2020系): 各停=青, 準急=緑, 急行=赤, 特急=橙
        assertEquals(Color(0xFF0072BC), resolveTrainTypeDisplay("各停", dummyColor, "東急東横線", "東急電鉄").third)
        assertEquals(Color(0xFF009944), resolveTrainTypeDisplay("準急", dummyColor, "東急田園都市線", "東急電鉄").third)
        assertEquals(Color(0xFFE60012), resolveTrainTypeDisplay("急行", dummyColor, "東急東横線", "東急電鉄").third)
        assertEquals(Color(0xFFF39800), resolveTrainTypeDisplay("特急", dummyColor, "東急東横線", "東急電鉄").third)

        // 東武鉄道 (60000/70000/50070系): 普通=黒紺, 準急=緑, 急行=赤, 快速急行=青
        val tobuLocal = resolveTrainTypeDisplay("普通", dummyColor, "東武東上線", "東武鉄道")
        assertEquals("普通", tobuLocal.first)
        assertEquals(Color(0xFF1E293B), tobuLocal.third)
        assertEquals(Color(0xFF009944), resolveTrainTypeDisplay("準急", dummyColor, "東武スカイツリーライン", "東武鉄道").third)
        assertEquals(Color(0xFFE60012), resolveTrainTypeDisplay("急行", dummyColor, "東武東上線", "東武鉄道").third)
        assertEquals(Color(0xFF0068B7), resolveTrainTypeDisplay("快速急行", dummyColor, "東武東上線", "東武鉄道").third)

        // 京王電鉄: 各駅停車=黒, 快速=青, 急行=緑, 特急=マゼンタ
        assertEquals(Color(0xFF1F2937), resolveTrainTypeDisplay("各駅停車", dummyColor, "京王線", "京王電鉄").third)
        assertEquals(Color(0xFF0072BC), resolveTrainTypeDisplay("快速", dummyColor, "京王線", "京王電鉄").third)
        assertEquals(Color(0xFF009944), resolveTrainTypeDisplay("急行", dummyColor, "京王線", "京王電鉄").third)
        assertEquals(Color(0xFFE6007E), resolveTrainTypeDisplay("特急", dummyColor, "京王高尾線", "京王電鉄").third)

        // JR横浜線・南武線: 快速=マゼンタ
        assertEquals(Color(0xFFE6007E), resolveTrainTypeDisplay("快速", dummyColor, "横浜線", "JR東日本").third)
        assertEquals(Color(0xFFE6007E), resolveTrainTypeDisplay("快速", dummyColor, "南武線", "JR東日本").third)
    }

    @Test
    fun jrThreeLetterStationCodesResolveOnlyForJrLines() {
        assertEquals("SJK", resolveJrThreeLetterCode("新宿", "JA"))
        assertEquals("IKB", resolveJrThreeLetterCode("池袋", "JA"))
        assertEquals("SBY", resolveJrThreeLetterCode("渋谷", "JA"))
        assertEquals("OMY", resolveJrThreeLetterCode("大宮", "JA"))
        assertEquals("TYO", resolveJrThreeLetterCode("東京", "JC"))
        assertEquals("YHM", resolveJrThreeLetterCode("横浜", "JH"))
        // 非スリーレター駅は空文字
        assertEquals("", resolveJrThreeLetterCode("高尾", "JC"))
        // 私鉄路線（京王・東急・東武）ではJRスリーレターを付与しない
        assertEquals("", resolveJrThreeLetterCode("新宿", "KO"))
        assertEquals("", resolveJrThreeLetterCode("渋谷", "TY"))
        assertEquals("", resolveJrThreeLetterCode("大宮", "TD"))
    }

    @Test
    fun trainSideViewSpecResolvesChuoE233ZeroKuhaAndOtherLines() {
        val chuo = resolveTrainSideViewSpec(
            lineName = "中央線快速",
            operatorLabel = "JR東日本",
            lineColor = Color(0xFFF15A22),
            trainType = "快速",
            headsign = "高尾行"
        )
        assertEquals("E233-0", chuo.seriesLabel)
        assertEquals("クハE233-1", chuo.carNumberLabel)
        assertEquals(Color(0xFFE8640C), chuo.mainBandColor)
        assertFalse(chuo.frontBandFullWidth) // E233-0中央線は前面中央白FRP＋コーナーのみ帯
        assertTrue(chuo.isE233Style)
        assertTrue(chuo.hasTopTwinHeadlights)
        assertTrue(chuo.hasSemiAutoDoorButtons)
        assertTrue(chuo.isWideBodyBevel)
        assertTrue(chuo.doorBandContinuous)
        assertEquals("高尾", chuo.ledDestText)

        val saikyo = resolveTrainSideViewSpec(
            lineName = "埼京線",
            operatorLabel = "JR東日本",
            lineColor = Color(0xFF009944),
            trainType = "快速",
            headsign = "大宮行"
        )
        assertEquals("E233-7000", saikyo.seriesLabel)
        assertEquals(Color(0xFF007B4B), saikyo.mainBandColor)
        assertTrue(saikyo.frontBandFullWidth)

        val keio = resolveTrainSideViewSpec(
            lineName = "京王線",
            operatorLabel = "京王電鉄",
            lineColor = Color(0xFFDD0077),
            trainType = "特急",
            headsign = "高尾山口行"
        )
        assertEquals("KEIO 9000", keio.seriesLabel)
        assertEquals(Color(0xFFDD0077), keio.mainBandColor)
        assertEquals(Color(0xFF00388B), keio.subBandColor)
    }

    @Test
    fun lcdLangCrossfadeSpecMatchesSaikyoLineVideoRollAndCrossfade() {
        assertEquals(520, LCD_LANG_TRANSITION_DURATION_MS)
        assertEquals(0.42f, LCD_STATION_ROLL_PIVOT_RATIO, 0.0001f)
        assertEquals(3000L, LCD_LANG_HOLD_KANJI_MS)
        assertEquals(3000L, LCD_LANG_HOLD_ENGLISH_MS)
        assertEquals(3000L, LCD_LANG_HOLD_HIRAGANA_MS)
        assertEquals(9000L, LCD_LANG_CYCLE_TOTAL_MS)

        // 実測どおり等速 (LinearEasing)
        assertEquals(0f, LcdLangTransitionEasing.transform(0f), 0.001f)
        assertEquals(0.25f, LcdLangTransitionEasing.transform(0.25f), 0.001f)
        assertEquals(0.5f, LcdLangTransitionEasing.transform(0.5f), 0.001f)
        assertEquals(1f, LcdLangTransitionEasing.transform(1f), 0.001f)

        // 種別・行先・「次は/Next」・号車・路線図用 同時等速クロスフェード
        val cfMid = computeLcdLangCrossfadeFrame(0.5f)
        assertEquals(0.5f, cfMid.oldAlpha, 0.0001f)
        assertEquals(0.5f, cfMid.newAlpha, 0.0001f)
        val (jpMidToEn, enMidToEn) = computeSyncedJpEnAlphas(prevIsEnglish = false, curIsEnglish = true, progress = 0.5f)
        assertEquals(0.5f, jpMidToEn, 0.0001f)
        assertEquals(0.5f, enMidToEn, 0.0001f)
        val (jpMidToJp, enMidToJp) = computeSyncedJpEnAlphas(prevIsEnglish = true, curIsEnglish = false, progress = 0.25f)
        assertEquals(0.25f, jpMidToJp, 0.0001f)
        assertEquals(0.75f, enMidToJp, 0.0001f)

        // 中央駅名用 コンパクト線形潰れロール（ヘッダー内 ±0.42H）
        val rollStart = computeLcdStationRollFrame(progress = 0f, containerHeightPx = 100f)
        assertEquals(1f, rollStart.oldAlpha, 0.0001f)
        assertEquals(1f, rollStart.oldScaleY, 0.0001f)
        assertEquals(0f, rollStart.oldTranslationYPx, 0.0001f)
        assertEquals(0f, rollStart.newAlpha, 0.0001f)
        assertEquals(-42f, rollStart.newTranslationYPx, 0.01f)

        // t=0.5: 新駅名(scaleY=0.5, y=-21)・旧駅名(scaleY=0.5, y=+21) が重ならずコンパクトに同時ロール
        val rollMid = computeLcdStationRollFrame(progress = 0.5f, containerHeightPx = 100f)
        assertEquals(0.5f, rollMid.oldAlpha, 0.0001f)
        assertEquals(0.5f, rollMid.oldScaleY, 0.0001f)
        assertEquals(21f, rollMid.oldTranslationYPx, 0.01f)
        assertEquals(0.5f, rollMid.newAlpha, 0.0001f)
        assertEquals(0.5f, rollMid.newScaleY, 0.0001f)
        assertEquals(-21f, rollMid.newTranslationYPx, 0.01f)

        val rollEnd = computeLcdStationRollFrame(progress = 1f, containerHeightPx = 100f)
        assertEquals(0f, rollEnd.oldAlpha, 0.0001f)
        assertEquals(42f, rollEnd.oldTranslationYPx, 0.01f)
        assertEquals(1f, rollEnd.newAlpha, 0.0001f)
        assertEquals(1f, rollEnd.newScaleY, 0.0001f)
        assertEquals(0f, rollEnd.newTranslationYPx, 0.0001f)
    }

    @Test
    fun mainHeaderKeepsLongStationNamesLargeWithRealTrainCondensing() {
        val typicalAvailW = 230f

        // 5文字漢字（例: 武蔵小金井・聖蹟桜ヶ丘）は実車同様 38sp 以上の大型サイズを維持
        val (kanji5Sp, kanji5Scale, _) = computeFittedMainHeaderStyle(
            text = "武蔵小金井",
            isFullWidth = true,
            availWidthDp = typicalAvailW,
            maxSp = 44f
        )
        assertTrue("Expected >= 38sp for 5-char kanji, got $kanji5Sp", kanji5Sp >= 38f)
        assertTrue("Expected scaleX in [0.58, 1.0], got $kanji5Scale", kanji5Scale in 0.58f..1f)

        // 7文字ひらがな（例: にしはちおうじ）は旧21spより大幅に大きく 34sp を維持
        val (hira7Sp, hira7Scale, _) = computeFittedMainHeaderStyle(
            text = "にしはちおうじ",
            isFullWidth = true,
            isHiragana = true,
            availWidthDp = typicalAvailW,
            maxSp = 39f
        )
        assertTrue("Expected >= 34sp for 7-char hiragana, got $hira7Sp", hira7Sp >= 34f)
        assertTrue("Expected scaleX in [0.56, 1.0], got $hira7Scale", hira7Scale in 0.56f..1f)

        // 10文字ひらがな（例: せいせきさくらがおか）も長体優先で 28sp 以上を確保しつつ幅内に収まる
        val (hira10Sp, hira10Scale, _) = computeFittedMainHeaderStyle(
            text = "せいせきさくらがおか",
            isFullWidth = true,
            isHiragana = true,
            availWidthDp = typicalAvailW,
            maxSp = 39f
        )
        assertTrue("Expected >= 28sp for 10-char hiragana, got $hira10Sp", hira10Sp >= 28f)
        assertTrue("Expected fitted width <= availW", 10 * hira10Sp * 0.96f * hira10Scale <= typicalAvailW)

        // 長い英語駅名（例: Seiseki-Sakuragaoka 19文字）も実車同様に大きく表示しつつ幅内に収まる
        val (en19Sp, en19Scale, _) = computeFittedMainHeaderStyle(
            text = "Seiseki-Sakuragaoka",
            isFullWidth = false,
            availWidthDp = typicalAvailW,
            maxSp = 39f
        )
        assertTrue("Expected >= 28sp for 19-char English, got $en19Sp", en19Sp >= 28f)
        assertTrue("Expected fitted width <= availW", 19 * en19Sp * 0.57f * en19Scale <= typicalAvailW)
    }

    @Test
    fun betweenStationPageCycleAndServiceInfoPrioritizationWorkCorrectly() {
        // 非乗換駅・平常運転時（全20.5秒サイクル: 0-6s 路線図 / 6-10.5s 運行情報 / 10.5-15.5s 路線図 / 15.5-20.5s 車内ご案内）
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(0L))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(5_500L))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(6_500L))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(10_000L))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(12_000L))
        assertEquals(LcdBetweenStationPage.ONBOARD_GUIDE, resolveBetweenStationPage(16_000L))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(20_500L))

        // 乗換駅接近時は「のりかえ / Transfer」が最初の情報枠（6〜12秒）に最優先表示され、後半に運行情報が来ること
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(2_000L, hasTransferLines = true))
        assertEquals(LcdBetweenStationPage.TRANSFER_LIST, resolveBetweenStationPage(6_500L, hasTransferLines = true))
        assertEquals(LcdBetweenStationPage.TRANSFER_LIST, resolveBetweenStationPage(11_500L, hasTransferLines = true))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(13_000L, hasTransferLines = true))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(18_000L, hasTransferLines = true))

        // 複数路線遅延時は1路線5秒×全ページ数（2枚=10秒、3枚=15秒）が確保され、3/3枚目まで全件表示されること
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(6_500L, hasDisruption = true, serviceInfoPageCount = 2))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(15_500L, hasDisruption = true, serviceInfoPageCount = 2))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(16_500L, hasDisruption = true, serviceInfoPageCount = 2))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(16_500L, hasDisruption = true, serviceInfoPageCount = 3))
        assertEquals(LcdBetweenStationPage.SERVICE_INFO, resolveBetweenStationPage(20_500L, hasDisruption = true, serviceInfoPageCount = 3))
        assertEquals(LcdBetweenStationPage.ROUTE_PROGRESS, resolveBetweenStationPage(21_500L, hasDisruption = true, serviceInfoPageCount = 3))

        // 停車中（ただいま）の乗換駅では「のりかえ / Transfer (7)」が優先的に長めに表示されること
        assertEquals(7, resolveStoppingViewMode(0L, hasStationTransfers = true, isAlightTransferStation = false))
        assertEquals(7, resolveStoppingViewMode(6_000L, hasStationTransfers = true, isAlightTransferStation = false))
        assertEquals(2, resolveStoppingViewMode(7_000L, hasStationTransfers = true, isAlightTransferStation = false))
        assertEquals(7, resolveStoppingViewMode(0L, hasStationTransfers = true, isAlightTransferStation = true))
        assertEquals(3, resolveStoppingViewMode(7_000L, hasStationTransfers = true, isAlightTransferStation = true))
        assertEquals(2, resolveStoppingViewMode(12_000L, hasStationTransfers = true, isAlightTransferStation = true))

        // 埼京線E233-7000準拠の運行情報見出し書式
        assertEquals("【りんかい線　遅延】", formatLcdServiceInfoHeading("りんかい線", "遅延", "Delayed", isEnglish = false))
        assertEquals("[りんかい線  Delayed]", formatLcdServiceInfoHeading("りんかい線", "遅延", "Delayed", isEnglish = true))

        // 長文本文の見切れ防止タイポグラフィ調整（文字数が増えるほど小さく・最大行数が増えること）
        val shortTypo = computeServiceInfoBodyTypography(35)
        val longTypo = computeServiceInfoBodyTypography(110)
        assertTrue(longTypo.first < shortTypo.first)
        assertTrue(longTypo.third > shortTypo.third)

        // 米坂線の豪雨被災・バス代行など長期運休や遠方ローカル線の除外判定
        assertTrue(
            isExcludedFromLcdServiceInfo(
                lineName = "米坂線",
                statusLabel = "運転見合わせ",
                detailText = "2022年8月の大雨による被災の影響で、今泉〜坂町駅間の上下線で終日運転を見合わせています。バスによる代行輸送を実施しています。",
                isCurrentOrTransferLine = false
            )
        )
        assertTrue(
            isExcludedFromLcdServiceInfo(
                lineName = "津軽線",
                statusLabel = "運転見合わせ",
                detailText = "大雨の影響により当面の間、運転を見合わせています。",
                isCurrentOrTransferLine = false
            )
        )
        assertFalse(
            isExcludedFromLcdServiceInfo(
                lineName = "りんかい線",
                statusLabel = "遅延",
                detailText = "りんかい線は、JR線内での踏切安全確認の影響で、遅れがでています。",
                isCurrentOrTransferLine = false
            )
        )

        // 埼京線(JA)で大崎駅停車時、山手線(JY)・湘南新宿ライン(JS)が乗換案内リストに含まれること
        val osakiTransfers = resolveStationTransferBadges("大崎", "JA")
        assertTrue(osakiTransfers.any { it.prefix == "JY" && it.nameJp == "山手線" && it.nameEn == "Yamanote Line" })
        assertTrue(osakiTransfers.any { it.prefix == "JS" && it.nameJp == "湘南新宿ライン" && it.nameEn == "Shōnan-Shinjuku Line" })
        assertFalse(osakiTransfers.any { it.prefix == "JA" })

        val now = LocalDateTime.of(2026, 12, 6, 0, 5)

        // 遅延・見合わせがある場合、乗車路線・乗換路線が最優先され最大3路線が返ること
        val disruptionSnapshot = buildLcdServiceInfoSnapshot(
            jrStatuses = listOf(
                JrEastRealtimeManager.PublicLineStatus("常磐線", "suspend", "運転見合わせ", "信号確認の影響", 100L),
                JrEastRealtimeManager.PublicLineStatus("中央線快速", "delay", "遅延", "一部列車に約5分の遅れ", 100L),
                JrEastRealtimeManager.PublicLineStatus("山手線", "normal", "平常運転", "", 100L)
            ),
            privateStatuses = listOf(
                OdptPrivateRailRealtimeManager.PrivateTrainInfoEntry(
                    operatorId = "odpt.Operator:Keio",
                    railwayId = "odpt.Railway:Keio.Keio",
                    lineNameJa = "京王線",
                    statusTextJa = "列車遅延のため一部ダイヤ乱れ",
                    statusKind = "delay",
                    updatedEpochSec = 100L,
                    validUntilEpochSec = 999L
                )
            ),
            currentLineName = "中央線快速",
            currentLineColor = Color(0xFFF15A22),
            nextTransferLineName = "京王線",
            nextTransferLineColor = Color(0xFFDD0077),
            nextStationTransferLines = emptyList(),
            now = now
        )
        assertTrue(disruptionSnapshot.hasLiveFeed)
        assertTrue(disruptionSnapshot.hasDisruption)
        assertEquals(3, disruptionSnapshot.items.size)
        // 乗車中(中央線快速)＆乗換先(京王線)が先頭2件に優先されること
        assertTrue(disruptionSnapshot.items[0].isCurrentOrTransferLine)
        assertTrue(disruptionSnapshot.items[1].isCurrentOrTransferLine)
        assertEquals("常磐線", disruptionSnapshot.items[2].lineName)

        // 全線平常運転時（米坂線の長期被災情報のみが混入している場合も含む）は平常運転ボードを構築
        val normalSnapshot = buildLcdServiceInfoSnapshot(
            jrStatuses = listOf(
                JrEastRealtimeManager.PublicLineStatus("中央線快速", "normal", "平常運転", "", 100L),
                JrEastRealtimeManager.PublicLineStatus("米坂線", "suspend", "運転見合わせ", "2022年8月の大雨による被災の影響で当面の間、バスによる代行輸送を実施しています。", 100L)
            ),
            privateStatuses = emptyList(),
            currentLineName = "中央線快速",
            currentLineColor = Color(0xFFF15A22),
            nextTransferLineName = "京王線",
            nextTransferLineColor = Color(0xFFDD0077),
            nextStationTransferLines = emptyList(),
            now = now
        )
        assertTrue(normalSnapshot.hasLiveFeed)
        assertFalse(normalSnapshot.hasDisruption)
        assertEquals("平常運転", normalSnapshot.items.first().statusLabelJp)

        // オフライン時は hasLiveFeed=false で定刻ダイヤフォールバック
        val offlineSnapshot = buildLcdServiceInfoSnapshot(
            jrStatuses = emptyList(),
            privateStatuses = emptyList(),
            currentLineName = "埼京線",
            currentLineColor = Color(0xFF00AC9A),
            nextTransferLineName = null,
            nextTransferLineColor = null,
            nextStationTransferLines = emptyList(),
            now = now
        )
        assertFalse(offlineSnapshot.hasLiveFeed)
        assertFalse(offlineSnapshot.hasDisruption)
        assertEquals("オフライン", offlineSnapshot.updatedTimeLabelJp)
    }

    @Test
    fun lcdTransferBadgePrefix_usesSolidSquareForUnnumberedLinesAndShinkansen() {
        // ナンバリング非導入路線は空文字（■路線カラー塗りつぶし正方形）として解決されること
        assertEquals("", resolveLcdTransferBadgePrefix("", "八高線"))
        assertEquals("", resolveLcdTransferBadgePrefix("", "相模線"))
        assertEquals("", resolveLcdTransferBadgePrefix("", "川越線"))
        assertEquals("", resolveLcdTransferBadgePrefix("", "水戸線"))
        assertEquals("", resolveLcdTransferBadgePrefix("", "水郡線"))
        assertEquals("", resolveLcdTransferBadgePrefix("", "総武本線"))
        assertEquals("", resolveLcdTransferBadgePrefix("SH", "新幹線"))
        assertEquals("", resolveLcdTransferBadgePrefix("SH", "東海道新幹線"))
        assertEquals("", resolveLcdTransferBadgePrefix("新幹線", "東北新幹線"))

        // ナンバリング導入路線は公式記号が維持されること（東急新横浜線のSHは維持）
        assertEquals("JH", resolveLcdTransferBadgePrefix("JH", "横浜線"))
        assertEquals("KO", resolveLcdTransferBadgePrefix("KO", "京王線"))
        assertEquals("JC", resolveLcdTransferBadgePrefix("", "中央線快速"))
        assertEquals("SH", resolveLcdTransferBadgePrefix("SH", "東急新横浜線"))

        // 八王子駅（八高線）・東京駅（新幹線）の乗換バッジ一覧でもナンバリング無し扱いになっていること
        val hachioji = resolveStationTransferBadges("八王子", "JC")
        assertTrue(hachioji.any { it.nameJp == "八高線" && it.prefix.isEmpty() })
        val tokyo = resolveStationTransferBadges("東京", "JC")
        assertTrue(tokyo.any { it.nameJp == "新幹線" && it.prefix.isEmpty() })
    }

    @Test
    fun jrCentralAndChuoMainLine_numberingPassingStationsAndTransfersWorkAccurately() {
        // 1. JR東海（東海道本線 CA / ホームライナー CA / 御殿場線 CB / 身延線 CC）の路線テーマ判定
        assertEquals("CA", resolveTrainLineTheme("東海道本線", "JR東海", 0L).linePrefix)
        assertEquals("CA", resolveTrainLineTheme("ホームライナー", "JR東海", 0L).linePrefix)
        assertEquals("CA", resolveTrainLineTheme("サンライズ出雲・瀬戸", "JR東海", 0L).linePrefix)
        assertEquals("CB", resolveTrainLineTheme("御殿場線", "JR東海", 0L).linePrefix)
        assertEquals("CC", resolveTrainLineTheme("身延線", "JR東海", 0L).linePrefix)
        // JR東日本の東海道線は引き続き JT
        assertEquals("JT", resolveTrainLineTheme("東海道線", "JR東日本", 0L).linePrefix)

        // 2. JR東海 駅ナンバリング（熱海 CA00 / 沼津 CA03 / 静岡 CA17 / 浜松 CA34 / 豊橋 CA42 / 国府津 CB00 / 富士 CC00）
        assertEquals("00", resolveStationNumberDigits("CA", "熱海", 0))
        assertEquals("03", resolveStationNumberDigits("CA", "沼津", 0))
        assertEquals("17", resolveStationNumberDigits("CA", "静岡", 0))
        assertEquals("34", resolveStationNumberDigits("CA", "浜松", 0))
        assertEquals("42", resolveStationNumberDigits("CA", "豊橋", 0))
        assertEquals("00", resolveStationNumberDigits("CB", "国府津", 0))
        assertEquals("10", resolveStationNumberDigits("CB", "御殿場", 0))
        assertEquals("00", resolveStationNumberDigits("CC", "富士", 0))
        assertEquals("06", resolveStationNumberDigits("CC", "富士宮", 0))

        // 3. 中央本線 CO（大月 CO32 〜 甲府 CO43 〜 小淵沢 CO51）および直通境界 JC ⇄ CO 自動切替
        assertEquals("32", resolveStationNumberDigits("CO", "大月", 0))
        assertEquals("33", resolveStationNumberDigits("CO", "初狩", 0))
        assertEquals("43", resolveStationNumberDigits("CO", "甲府", 0))
        assertEquals("51", resolveStationNumberDigits("CO", "小淵沢", 0))

        val (coAtShinjukuPfx, _, coAtShinjukuDigits) = resolveEffectiveLcdStopNumbering("CO", Color(0xFF0068B7), "新宿")
        assertEquals("JC", coAtShinjukuPfx)
        assertEquals("05", coAtShinjukuDigits)

        val (coAtKofuPfx, _, coAtKofuDigits) = resolveEffectiveLcdStopNumbering("CO", Color(0xFF0068B7), "甲府")
        assertEquals("CO", coAtKofuPfx)
        assertEquals("43", coAtKofuDigits)

        val (jtAtShizuokaPfx, _, jtAtShizuokaDigits) = resolveEffectiveLcdStopNumbering("JT", Color(0xFFF68B1E), "静岡")
        assertEquals("CA", jtAtShizuokaPfx)
        assertEquals("17", jtAtShizuokaDigits)

        // 4. 通過駅展開（中央本線特急: 大月→甲府 / JR東海ホームライナー: 沼津→富士）
        val otsukiToKofuPass = findIntermediatePassStations("CO", "大月", "甲府")
        assertTrue(otsukiToKofuPass.any { it.first == "初狩" && it.second == "CO-33" })
        assertTrue(otsukiToKofuPass.any { it.first == "塩山" && it.second == "CO-37" })
        assertTrue(otsukiToKofuPass.any { it.first == "石和温泉" && it.second == "CO-41" })

        val numazuToFujiPass = findIntermediatePassStations("CA", "沼津", "富士")
        assertEquals(
            listOf("片浜" to "CA-04", "原" to "CA-05", "東田子の浦" to "CA-06", "吉原" to "CA-07"),
            numazuToFujiPass
        )

        // 5. JR東海＆中央本線 主要駅の乗換案内バッジ
        val atamiOnCa = resolveStationTransferBadges("熱海", "CA")
        assertTrue(atamiOnCa.any { it.prefix == "JT" && it.nameJp.contains("東海道線") })
        assertTrue(atamiOnCa.any { it.prefix == "" && it.nameJp.contains("新幹線") })
        assertFalse(atamiOnCa.any { it.prefix == "CA" })

        val numazuOnCa = resolveStationTransferBadges("沼津", "CA")
        assertTrue(numazuOnCa.any { it.prefix == "CB" && it.nameJp == "御殿場線" })

        val fujiOnCa = resolveStationTransferBadges("富士", "CA")
        assertTrue(fujiOnCa.any { it.prefix == "CC" && it.nameJp == "身延線" })

        val shizuokaOnCa = resolveStationTransferBadges("静岡", "CA")
        assertTrue(shizuokaOnCa.any { it.prefix == "" && it.nameJp.contains("新幹線") })
        assertTrue(shizuokaOnCa.any { it.prefix == "S" && it.nameJp.contains("静岡鉄道") })

        val hamamatsuOnCa = resolveStationTransferBadges("浜松", "CA")
        assertTrue(hamamatsuOnCa.any { it.prefix == "ET" && it.nameJp.contains("遠州鉄道") })

        val toyohashiOnCa = resolveStationTransferBadges("豊橋", "CA")
        assertTrue(toyohashiOnCa.any { it.prefix == "CD" && it.nameJp == "飯田線" })
        assertTrue(toyohashiOnCa.any { it.prefix == "NH" && it.nameJp.contains("名鉄") })

        val kofuOnCo = resolveStationTransferBadges("甲府", "CO")
        assertTrue(kofuOnCo.any { it.prefix == "CC" && it.nameJp == "身延線" })
        assertFalse(kofuOnCo.any { it.prefix == "CO" })

        val otsukiOnJc = resolveStationTransferBadges("大月", "JC")
        assertTrue(otsukiOnJc.any { it.prefix == "CO" && it.nameJp.contains("中央本線") })
        assertTrue(otsukiOnJc.any { it.prefix == "FJ" && it.nameJp == "富士急行線" })

        // 6. JR東海主要駅のひらがな・ローマ字解決
        assertEquals("しずおか", resolveStationHiragana("静岡", ""))
        assertEquals("Shizuoka", resolveStationRomaji("静岡", "しずおか"))
        assertEquals("ぬまづ", resolveStationHiragana("沼津", ""))
        assertEquals("Numazu", resolveStationRomaji("沼津", "ぬまづ"))
        assertEquals("はままつ", resolveStationHiragana("浜松", ""))
        assertEquals("Hamamatsu", resolveStationRomaji("浜松", "はままつ"))

        // 7. JR東海区間の編成両数（15両にならず313系3両 / ラッシュ6両 / 373系3両 / サンライズ14両）
        val jrCentralDaytimeLeg = RouteLeg(
            isWalk = false,
            fromName = "熱海",
            toName = "静岡",
            lineName = "東海道本線",
            operatorLabel = "JR東海",
            depTime = java.time.LocalDateTime.of(2026, 12, 6, 13, 10),
            intermediateStops = listOf("熱海", "函南", "三島", "沼津", "富士", "静岡")
        )
        assertEquals(3, resolveRealisticCarCount(jrCentralDaytimeLeg))
        // operatorLabel 未設定でも函南〜豊橋区間ならJR東海3両
        assertEquals(3, resolveRealisticCarCount(jrCentralDaytimeLeg.copy(operatorLabel = "")))
        // 朝夕ラッシュ時間帯は6両（3両×2）
        val jrCentralRushLeg = jrCentralDaytimeLeg.copy(depTime = java.time.LocalDateTime.of(2026, 12, 7, 8, 5))
        assertEquals(6, resolveRealisticCarCount(jrCentralRushLeg))
        // ホームライナー373系は3両、サンライズ285系は14両
        assertEquals(3, resolveRealisticCarCount(jrCentralDaytimeLeg.copy(lineName = "ホームライナー")))
        assertEquals(14, resolveRealisticCarCount(jrCentralDaytimeLeg.copy(lineName = "サンライズ出雲・瀬戸")))
        // JR東日本 東海道線（東京〜熱海）は従来どおり15両
        val jrEastTokaidoLeg = RouteLeg(
            isWalk = false,
            fromName = "東京",
            toName = "熱海",
            lineName = "東海道線",
            operatorLabel = "JR東日本",
            intermediateStops = listOf("東京", "品川", "横浜", "小田原", "熱海")
        )
        assertEquals(15, resolveRealisticCarCount(jrEastTokaidoLeg))
    }

    @Test
    fun lcdAndBoardPrioritizeExplicitReasonDelaysAndFixToeiNegationAndEnglishLineNames() {
        val now = java.time.LocalDateTime.of(2026, 12, 8, 18, 25)

        // 1. 明確な理由あり遅延 vs 汎用「一部列車に遅れ」の判定
        assertFalse(hasExplicitDelayReason("一部列車に最大約3分の遅れ（2本）"))
        assertFalse(hasExplicitDelayReason("一部の列車が遅れています。"))
        assertTrue(hasExplicitDelayReason("立川駅での安全確認の影響で、上下線の一部列車に遅れがでています。"))
        assertTrue(hasExplicitDelayReason("車両点検のため、一部列車に遅れが出ています。"))

        // 2. LCD運行情報で明確な理由のある遅延（南武線・中央線）が、理由なし一部列車遅延（山手線・横浜線）より優先表示されること
        val snapshot = buildLcdServiceInfoSnapshot(
            jrStatuses = listOf(
                JrEastRealtimeManager.PublicLineStatus("山手線", "delay", "遅延", "一部列車に最大約3分の遅れ（2本）", 100L),
                JrEastRealtimeManager.PublicLineStatus("横浜線", "delay", "遅延", "一部列車に最大約4分の遅れ（1本）", 100L),
                JrEastRealtimeManager.PublicLineStatus("南武線", "delay", "遅延", "武蔵中原駅での安全確認の影響で、上下線の一部列車に遅れがでています。", 100L),
                JrEastRealtimeManager.PublicLineStatus("中央線快速", "delay", "遅延", "新宿駅での急病人救護の影響で、下り線の一部列車に遅れがでています。", 100L)
            ),
            privateStatuses = emptyList(),
            currentLineName = "京王線",
            currentLineColor = Color(0xFFDD0077),
            nextTransferLineName = null,
            nextTransferLineColor = null,
            nextStationTransferLines = listOf(TrainTransferBadgeInfo("JY", "山手線", "Yamanote Line", Color(0xFF80C241))),
            now = now
        )
        assertTrue(snapshot.hasDisruption)
        assertEquals(3, snapshot.items.size)
        // 上位2件は必ず理由ありの南武線・中央線快速が優先されること
        assertEquals(setOf("南武線", "中央線快速"), snapshot.items.take(2).map { it.lineName }.toSet())
        // 3件目に次駅乗換の山手線が来る
        assertEquals("山手線", snapshot.items[2].lineName)

        // 3. 都営交通の「現在、１５分以上の遅延はありません。」が delay に誤分類されないこと
        assertEquals(
            "normal",
            OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("", "現在、１５分以上の遅延はありません。")
        )
        assertEquals(
            "normal",
            OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("平常運転", "現在、平常通り運転しています。")
        )
        assertEquals(
            "delay",
            OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("遅延", "車両点検の影響で遅れが出ています。")
        )
        assertEquals(
            "suspend",
            OdptPrivateRailRealtimeManager.classifyOdptTrainInfoStatusKind("運転見合わせ", "人身事故の影響で運転を見合わせています。")
        )

        // 4. 相鉄直通線・東武各支線の英語表記が日本語へ解決されること
        assertEquals("相鉄線直通", JrEastRealtimeManager.resolveOdptRailwayNameJa("odpt.Railway:JR-East.SotetsuDirect"))
        assertEquals("東武スカイツリーライン（押上〜曳舟）", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Tobu.TobuSkytreeBranch"))
        assertEquals("東武佐野線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Tobu.Sano"))
        assertEquals("東武小泉線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Tobu.Koizumi"))
        assertEquals("東武桐生線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Tobu.Kiryu"))
        assertEquals("東武宇都宮線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Tobu.Utsunomiya"))
        assertEquals("相鉄・JR直通線", OdptPrivateRailRealtimeManager.resolveLineNameJa("odpt.Railway:Sotetsu.SotetsuJRDirect"))
    }
}
