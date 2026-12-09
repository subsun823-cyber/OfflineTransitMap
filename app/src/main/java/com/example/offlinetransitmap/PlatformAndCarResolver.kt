package com.example.offlinetransitmap

import java.time.LocalDateTime

/**
 * 駅の発着番線および編成両数の解決ユーティリティ
 */
object PlatformAndCarResolver {

    private val chuoStationOrder = listOf(
        "東京", "神田", "御茶ノ水", "水道橋", "飯田橋", "市ケ谷", "市ヶ谷", "四ツ谷", "信濃町", "千駄ケ谷", "千駄ヶ谷",
        "代々木", "新宿", "大久保", "東中野", "中野", "高円寺", "阿佐ケ谷", "阿佐ヶ谷", "荻窪", "西荻窪",
        "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立", "立川",
        "日野", "豊田", "八王子", "西八王子", "高尾", "相模湖", "藤野", "上野原", "四方津", "梁川",
        "鳥沢", "猿橋", "大月", "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢", "茅野", "上諏訪", "岡谷", "塩尻", "松本", "河口湖"
    )

    private fun isChuoDownbound(
        stationClean: String,
        headClean: String,
        fromClean: String,
        toClean: String
    ): Boolean {
        val fIdx = chuoStationOrder.indexOf(fromClean)
        val tIdx = chuoStationOrder.indexOf(toClean)
        if (fIdx >= 0 && tIdx >= 0 && fIdx != tIdx) return tIdx > fIdx
        val sIdx = chuoStationOrder.indexOf(stationClean)
        val hIdx = chuoStationOrder.indexOf(headClean)
        if (sIdx >= 0 && hIdx >= 0 && sIdx != hIdx) return hIdx > sIdx
        val upTargets = setOf("東京", "新宿", "中野", "三鷹", "武蔵小金井", "立川", "八王子")
        if (headClean in upTargets && stationClean != "東京") return false
        return true
    }

    /**
     * 発着番線の解決
     * データベース内に明示的な番線・のりばデータ（rawPlatform）が存在する場合はそれを返し、
     * 高尾駅については `TakaoPlatformDoorResolver` の番線DB（JR 1〜4番線 / 京王 5・6番線）から解決します。
     */
    fun resolvePlatform(
        stationName: String,
        lineName: String,
        headsign: String,
        rawPlatform: String?,
        isBus: Boolean,
        seq: Int = 1,
        tripNo: Long = 0L,
        time: LocalDateTime? = null,
        trainType: String = "",
        fromName: String = "",
        toName: String = ""
    ): String {
        if (!rawPlatform.isNullOrBlank() && rawPlatform != "0") {
            val clean = rawPlatform.trim()
            return if (isBus) {
                if (clean.endsWith("のりば") || clean.endsWith("番線")) clean else "${clean}番のりば"
            } else {
                if (clean.endsWith("番線") || clean.endsWith("のりば")) clean else "${clean}番線"
            }
        }
        if (isBus) return ""

        // 高尾駅（JR・京王）の場合は TakaoPlatformDoorResolver から正確な番線を解決
        if (TakaoPlatformDoorResolver.isTakaoStation(stationName)) {
            val takaoInfo = TakaoPlatformDoorResolver.resolveTakaoArrival(
                tripNo = tripNo,
                arrivalTime = time,
                lineName = lineName,
                trainType = trainType,
                headsign = headsign,
                fromName = fromName.ifBlank { if (seq == 1) "高尾" else "" },
                toName = toName.ifBlank { headsign }
            )
            return takaoInfo.platformText
        }

        val stClean = stationName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val headClean = headsign.removeSuffix("行").removeSuffix("ゆき").removeSuffix("方面").removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val fromClean = fromName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val toClean = toName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()

        val isDown = isChuoDownbound(stClean, headClean, fromClean, toClean)

        val legacy = when (stClean) {
            "西八王子" -> if (isDown) "2番線" else "1番線"
            "八王子" -> when {
                lineName.contains("八高") -> "1番線"
                lineName.contains("横浜") -> "5・6番線"
                isDown -> "4番線"
                else -> "2番線"
            }
            "豊田" -> if (isDown) "2番線" else "3番線"
            "日野" -> if (isDown) "2番線" else "1番線"
            "立川" -> when {
                lineName.contains("南武") -> "7・8番線"
                lineName.contains("青梅") && fromClean == "立川" -> "1・2番線"
                isDown -> "6番線"
                else -> "3番線"
            }
            "国立" -> if (isDown) "1番線" else "2番線"
            "西国分寺" -> if (!lineName.contains("武蔵野")) {
                if (isDown) "2番線" else "1番線"
            } else ""
            "国分寺" -> if (!lineName.contains("西武") && !lineName.contains("国分寺線") && !lineName.contains("多摩湖線")) {
                if (isDown) "2番線" else "3番線"
            } else ""
            "武蔵小金井" -> if (isDown) "1番線" else "3番線"
            "東小金井" -> if (isDown) "1番線" else "3番線"
            "武蔵境" -> if (!lineName.contains("西武") && !lineName.contains("多摩川")) {
                if (isDown) "2番線" else "1番線"
            } else ""
            "三鷹" -> if (lineName.contains("総武") || lineName.contains("各駅")) "1・2番線" else if (isDown) "4番線" else "5番線"
            "相模湖" -> if (isDown) "1番線" else "3番線"
            "藤野", "上野原", "鳥沢", "猿橋" -> if (isDown) "2番線" else "1番線"
            "四方津" -> if (isDown) "1番線" else "2番線"
            "狭間", "めじろ台", "山田", "京王片倉" -> if (headClean.contains("高尾") || toClean.contains("高尾")) "1番線" else "2番線"
            // 茨城県内の主要駅番線
            "水戸" -> when {
                lineName.contains("水郡") -> "1・2番線"
                lineName.contains("大洗鹿島") || lineName.contains("鹿島臨海") -> "8番線"
                lineName.contains("水戸線") || headClean in setOf("小山", "下館", "笠間", "友部") -> "5・6番線"
                headClean in setOf("勝田", "日立", "高萩", "いわき", "原ノ町", "仙台") -> "3・4番線"
                else -> "6・7番線"
            }
            "勝田" -> when {
                lineName.contains("湊線") || lineName.contains("ひたちなか") -> "1番線"
                headClean in setOf("日立", "高萩", "いわき", "原ノ町") -> "3・4番線"
                else -> "2番線"
            }
            "友部" -> when {
                lineName.contains("水戸線") || headClean in setOf("小山", "下館", "結城", "笠間") -> "3・4番線"
                headClean in setOf("水戸", "勝田", "日立", "高萩", "いわき") -> "2番線"
                else -> "1番線"
            }
            "土浦" -> when {
                headClean in setOf("水戸", "勝田", "日立", "高萩", "いわき") -> "1番線"
                else -> "2・3番線"
            }
            "取手" -> when {
                lineName.contains("常総") || lineName.contains("関東鉄道") -> "7・8番線"
                lineName.contains("各駅") || headClean in setOf("我孫子", "松戸", "北千住", "代々木上原") -> "1・2番線"
                headClean in setOf("土浦", "水戸", "勝田", "高萩", "いわき") -> "5・6番線"
                else -> "3・4番線"
            }
            "守谷" -> when {
                lineName.contains("常総") || lineName.contains("関東鉄道") -> if (headClean in setOf("水海道", "下妻", "下館")) "3・4番線" else "1・2番線"
                headClean in setOf("つくば", "研究学園") -> "1・2番線"
                else -> "3・4番線"
            }
            "つくば" -> if (trainType.contains("快速")) "1番線" else "2番線"
            "下館" -> when {
                lineName.contains("常総") || lineName.contains("関東鉄道") -> "4・5番線"
                lineName.contains("真岡") -> "1番線"
                headClean in setOf("友部", "水戸", "笠間") -> "2番線"
                else -> "3番線"
            }
            "鹿島神宮" -> if (lineName.contains("大洗鹿島") || lineName.contains("鹿島臨海") || headClean in setOf("水戸", "大洗", "新鉾田")) "1番線" else "2番線"
            else -> ""
        }
        if (legacy.isNotEmpty()) return legacy

        // DB収録路線（JR東日本・JR東海・東京メトロ・都営・京王・小田急・東急・京急・西武・東武・TX）の
        // 単式・島式・相対式など方面ごとに出発番線が確定している駅から解決（高尾駅は上で既に解決済み）
        return StationPlatformDirectory.resolve(
            stationName = stClean,
            lineName = lineName,
            headsign = headsign,
            fromName = fromClean,
            toName = toClean
        )
    }

    private val hachikoNorthStations = setOf(
        "毛呂", "越生", "明覚", "小川町", "竹沢", "折原", "寄居",
        "用土", "松久", "児玉", "丹荘", "群馬藤岡", "北藤岡", "倉賀野", "高崎"
    )

    private val kawagoeWestStations = setOf(
        "西川越", "的場", "笠幡", "武蔵高萩", "高麗川"
    )

    private val kawagoeEastStations = setOf(
        "日進", "西大宮", "指扇", "南古谷", "大宮"
    )

    private val sagamiStations = setOf(
        "茅ケ崎", "茅ヶ崎", "北茅ケ崎", "北茅ヶ崎", "香川", "寒川", "宮山", "倉見",
        "門沢橋", "社家", "厚木", "海老名", "入谷", "相武台下", "下溝", "原当麻",
        "番田", "上溝", "南橋本", "橋本"
    )

    private val tojoTerminalStations = setOf(
        "東武竹沢", "男衾", "鉢形", "玉淀", "寄居"
    )

    private val omeMountainStations = setOf(
        "宮ノ平", "日向和田", "石神前", "二俣尾", "軍畑", "沢井",
        "御嶽", "川井", "古里", "鳩ノ巣", "白丸", "奥多摩"
    )

    private val chuoEastOfTachikawa = setOf(
        "東京", "神田", "御茶ノ水", "四ツ谷", "新宿", "中野", "高円寺", "阿佐ケ谷", "阿佐ヶ谷",
        "荻窪", "西荻窪", "吉祥寺", "三鷹", "武蔵境", "東小金井", "武蔵小金井", "国分寺", "西国分寺", "国立"
    )

    private val jrCentralTokaidoStations = setOf(
        "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
        "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川",
        "用宗", "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川",
        "愛野", "袋井", "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪",
        "弁天島", "新居町", "鷲津", "新所原", "二川", "豊橋"
    )

    /**
     * 編成両数の解決
     * 首都圏およびJR東海の路線名・列車種別・発駅・行先から実車準拠の編成両数を算出
     */
    fun resolveCarCount(
        lineName: String,
        trainType: String = "",
        isBus: Boolean = false,
        stationName: String = "",
        headsign: String = "",
        operatorLabel: String = ""
    ): Int? {
        if (isBus) return null

        val line = lineName.trim()
        val type = trainType.trim()
        val op = operatorLabel.trim()
        val curSt = stationName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()
        val dest = headsign.removeSuffix("行").removeSuffix("ゆき").removeSuffix("方面").removeSuffix("駅").substringBefore("(").substringBefore("（").trim()

        // 0. JR東海（御殿場線・身延線・東海道本線）および静岡・伊豆・箱根・富士急エリア各路線
        if (type.contains("サンライズ") || line.contains("サンライズ")) {
            return 14 // 285系 瀬戸7両＋出雲7両（東京〜岡山 14両併結）
        }
        // 御殿場線（2027年〜 普通は315系4両編成、特急ふじさんは小田急60000形MSE 6両編成）
        if (type.contains("ふじさん") || line.contains("ふじさん") ||
            (line.contains("御殿場") && (line.contains("特急") || type.contains("特急")))
        ) {
            return 6
        }
        if (line.contains("御殿場")) {
            return 4 // JR東海 315系3000番台 4両編成
        }
        // 身延線（特急ふじかわ 373系 3両 / 普通 313系 2両ワンマン基本）
        if (type.contains("ふじかわ") || line.contains("ふじかわ") ||
            (line.contains("身延") && (line.contains("特急") || type.contains("特急")))
        ) {
            return 3
        }
        if (line.contains("身延")) {
            return 2
        }
        if (type.contains("ホームライナー") || line.contains("ホームライナー")) {
            return 3 // 373系 基本3両編成
        }
        // 特急踊り子・サフィール踊り子（サフィール8両 / 駿豆線・修善寺編成5両 / 伊豆急下田編成9両）
        if (type.contains("サフィール") || line.contains("サフィール")) {
            return 8
        }
        if (type.contains("踊り子") || line.contains("踊り子")) {
            return if (line.contains("駿豆") || dest in setOf("修善寺", "三島") || curSt == "三島") 5 else 9
        }
        // 伊豆急行線（普通：3両 / 特急：踊り子9両・サフィール8両）
        if (line.contains("伊豆急")) {
            return if (type.contains("特急") || line.contains("特急")) 9 else 3
        }
        // 伊豆箱根鉄道 駿豆線（普通：3000系/7000系 3両 / 特急踊り子：5両）
        if (line.contains("駿豆")) {
            return if (type.contains("特急") || line.contains("特急")) 5 else 3
        }
        // 伊豆箱根鉄道 大雄山線（5000系 固定3両）
        if (line.contains("大雄山")) {
            return 3
        }
        // 静岡鉄道 静岡清水線（A3000形 固定2両）
        if (line.contains("静岡清水") || line.contains("静岡鉄道") || op.contains("静岡鉄道")) {
            return 2
        }
        // 岳南電車 岳南線（7000形 主力1両単行）
        if (line.contains("岳南") || op.contains("岳南")) {
            return 1
        }
        // 大井川鐵道 大井川本線（近鉄16000系・南海21000系等 2両編成）
        if (line.contains("大井川") || op.contains("大井川")) {
            return 2
        }
        // 天竜浜名湖鉄道（TH2100形 1両単行）
        if (line.contains("天竜浜名湖") || op.contains("天竜浜名湖")) {
            return 1
        }
        // 遠州鉄道（2000形・1000形 基本2両編成）
        if (line.contains("遠州鉄道") || op.contains("遠州鉄道")) {
            return 2
        }
        // 富士急行線（6000系 3両 / 富士回遊・フジサン特急 3両）
        if (line.contains("富士急") || op.contains("富士急")) {
            return 3
        }
        // 小田急箱根（箱根登山電車: 箱根湯本〜強羅 3両 / 小田原〜箱根湯本 4両 / ロマンスカー 7両）
        if (line.contains("箱根登山") || op.contains("小田急箱根") || op.contains("箱根登山")) {
            val mountainStops = setOf("塔ノ沢", "大平台", "宮ノ下", "小涌谷", "彫刻の森", "強羅")
            return when {
                type.contains("特急") || type.contains("ロマンスカー") || type.contains("はこね") -> 7
                curSt in mountainStops || dest in mountainStops -> 3
                else -> 4
            }
        }
        val isJrCentralTokaido = op.contains("JR東海") || op.contains("ＪＲ東海") || op.contains("東海旅客") ||
            (line.contains("東海道") && (curSt in jrCentralTokaidoStations || dest in jrCentralTokaidoStations))
        if (isJrCentralTokaido) {
            if (type.contains("特急")) {
                return if (dest in setOf("修善寺", "東京") && curSt in setOf("熱海", "三島", "函南")) 5 else 3
            }
            return null
        }

        // 1. 東武越生線（坂戸〜越生：8000系 4両ワンマン編成）
        if (line.contains("越生")) {
            return 4
        }

        // 2. JR相模線（茅ケ崎〜橋本：E131系500番台 4両ワンマン編成）
        // ※ 京王相模原線（「相模原線」「京王相模原線」）や橋本・海老名・厚木・茅ヶ崎等の共用接続駅を誤判定しないよう厳密分離
        val isNonJrSagami = line.contains("相模原") || line.contains("京王") || line.contains("小田急") ||
            line.contains("相鉄") || line.contains("相模鉄道") ||
            op.contains("京王") || op.contains("小田急") || op.contains("相鉄") || op.contains("相模鉄道") || op.contains("都営")
        val isExplicitSagamiLine = !isNonJrSagami && (line.contains("相模線") || line.contains("相模"))
        val sagamiOnlyStations = sagamiStations - setOf("橋本", "海老名", "厚木", "茅ケ崎", "茅ヶ崎")
        if (isExplicitSagamiLine ||
            (!isNonJrSagami && line.isBlank() && (curSt in sagamiOnlyStations || dest in sagamiOnlyStations))
        ) {
            return 4
        }

        // 2. 西武山口線（レオライナー 多摩湖〜西武球場前：8500系 4両編成）
        if (line.contains("山口線") || line.contains("レオライナー")) {
            return 4
        }

        // 3. 西武秩父線（飯能〜西武秩父：各停4000系は4両、特急ラビュー・急行等は8両、S-TRAINは10両）
        if (line.contains("秩父")) {
            return when {
                type.contains("S-TRAIN") || type.contains("Fライナー") -> 10
                type.contains("特急") || type.contains("ラビュー") || type.contains("ちちぶ") ||
                        type.contains("むさし") || type.contains("快速急行") ||
                        type.contains("急行") || type.contains("準急") ||
                        dest in setOf("池袋", "小手指", "所沢", "元町・中華街", "新木場") -> 8
                else -> 4
            }
        }

        // 4. 東武東上線（末端区間 小川町〜寄居間および森林公園〜小川町ワンマン普通：8000系 4両編成 / 本線：10両編成）
        if (line.contains("東上")) {
            val isTerminalSection = curSt in tojoTerminalStations ||
                    dest in tojoTerminalStations ||
                    (curSt in setOf("小川町", "武蔵嵐山", "つきのわ") &&
                            (type.isBlank() || type.contains("各駅") || type.contains("普通")) &&
                            dest in setOf("小川町", "森林公園", "寄居"))
            return if (isTerminalSection) 4 else 10
        }

        // 5. 埼京・川越線 ＆ 川越線（川越〜高麗川間） ＆ 八高線
        // - 川越線（川越〜高麗川間）・八高南線（八王子〜高麗川間）：E231系3000番台 / 209系3500番台 4両編成
        // - 埼京線・川越線（大宮〜川越間および新宿・新木場・相鉄直通）：E233系7000番台等 10両編成
        // - 八高北線（高麗川〜高崎間）：HB-E220系 / キハ110系 2両編成
        if (line.contains("八高")) {
            return if (curSt in hachikoNorthStations || dest in hachikoNorthStations) 2 else 4
        }
        if (line.contains("川越-高麗") || line.contains("高麗川")) {
            return 4
        }
        if (line.contains("埼京") || line.contains("川越")) {
            val isWestKawagoeOrHachiko = !line.contains("埼京") && (
                    curSt in kawagoeWestStations ||
                    dest in kawagoeWestStations ||
                    dest in setOf("八王子", "拝島", "箱根ケ崎", "東飯能")
            ) || (line.contains("埼京") && (dest in kawagoeWestStations || dest in setOf("八王子", "拝島", "箱根ケ崎")))
            if (isWestKawagoeOrHachiko) return 4
            if (line.contains("埼京") || curSt in kawagoeEastStations || dest in kawagoeEastStations ||
                dest in setOf("新宿", "池袋", "赤羽", "武蔵浦和", "大崎", "新木場", "海老名", "羽沢横浜国大") ||
                type.contains("快速") || type.contains("通勤快速")
            ) {
                return 10
            }
            // 川越単体表記で西側駅・行先でない場合も原則大宮方面10両（西側指定がある場合のみ4両）
            return 10
        }

        // 6. 15両編成の主要幹線（東武宇都宮線・東武日光線を除くJR幹線）
        if ((line.contains("東海道") || line.contains("湘南新宿") || line.contains("上野東京") ||
                    line.contains("常磐線快速") || line.contains("横須賀") || line.contains("総武快速")) ||
            ((line.contains("宇都宮") || line.contains("高崎")) && !line.contains("東武"))
        ) {
            return 15
        }

        // 7. 青梅線・五日市線・中央本線・中央線快速
        if (line.contains("五日市") || curSt in setOf("熊川", "東秋留", "秋川", "武蔵引田", "武蔵増戸", "武蔵五日市") ||
            dest in setOf("熊川", "東秋留", "秋川", "武蔵引田", "武蔵増戸", "武蔵五日市")
        ) {
            return 6
        }
        if (curSt in omeMountainStations || dest in omeMountainStations ||
            (line.contains("青梅") && (line.contains("奥多摩") || type.contains("ワンマン")))
        ) {
            return 4
        }
        if (line.contains("青梅")) {
            val isChuoThrough = type.contains("12両") ||
                    type.contains("特快") ||
                    dest in chuoEastOfTachikawa ||
                    curSt in chuoEastOfTachikawa
            return if (isChuoThrough) 12 else 10
        }
        if (type.contains("富士回遊") || line.contains("富士回遊")) return 3
        if (type.contains("あずさ") || type.contains("かいじ") || type.contains("はちおうじ") || type.contains("おうめ") ||
            (line.contains("中央") && type.contains("特急"))
        ) {
            return 9
        }
        if (line.contains("中央本線")) {
            val isChuoRapidDirect = type.contains("12両") ||
                    type.contains("特快") ||
                    type.contains("快速") ||
                    dest in chuoEastOfTachikawa ||
                    dest in setOf("立川", "日野", "豊田", "八王子", "西八王子")
            return if (isChuoRapidDirect) 12 else 6
        }
        if (line.contains("中央線快速") || line.contains("中央快速") || line.contains("中央特快") ||
            line.contains("青梅特快") ||
            (line.contains("中央線") && !line.contains("総武") && !line.contains("各駅"))
        ) {
            return 12
        }

        // 8. 4両編成 (多摩モノレール・西武多摩川線/多摩湖線/狭山線/西武園線・東武宇都宮線/鬼怒川線など)
        if (line.contains("多摩都市モノレール") || line.contains("多摩モノレール") ||
            line.contains("多摩川線") || line.contains("多摩湖線") ||
            line.contains("狭山線") || line.contains("西武園線") ||
            line.contains("鬼怒川線") || (line.contains("宇都宮") && line.contains("東武"))
        ) {
            return 4
        }

        // 9. 11両編成
        if (line.contains("山手")) return 11

        // 10. 首都圏大手私鉄の路線・種別ごとの実車準拠両数
        // 京王電鉄（競馬場線2両 / 動物園線4両 / 井の頭線5両 / 本線・高尾線・相模原線: 各停8両・優等/都営直通/ライナー10両）
        if (line.contains("競馬場線") || curSt == "府中競馬正門前" || dest == "府中競馬正門前") return 2
        if (line.contains("動物園線") || curSt == "多摩動物公園" || dest == "多摩動物公園") {
            if (!line.contains("モノレール")) return 4
        }
        if (line.contains("井の頭")) return 5
        if (line.contains("京王") || line.contains("高尾線") || line.contains("相模原線")) {
            val isLocalOnly = (type.contains("各駅") || type.contains("各停") || type == "普通") &&
                dest !in setOf("本八幡", "大島", "瑞江", "岩本町")
            return if (isLocalOnly) 8 else 10
        }

        // 小田急電鉄（特急ふじさん/えのしま6両・はこね等7両 / 江ノ島線・多摩線各停6両 / 小田原線各停8両 / 急行・快急10両）
        if (line.contains("小田急") || op.contains("小田急") || line.contains("小田原線") ||
            line.contains("江ノ島線") || (line.contains("多摩線") && !line.contains("西武"))
        ) {
            return when {
                type.contains("ふじさん") || type.contains("えのしま") || type.contains("メトロえのしま") -> 6
                type.contains("特急") || type.contains("ロマンスカー") || type.contains("はこね") ||
                    type.contains("モーニングウェイ") || type.contains("ホームウェイ") -> 7
                type.contains("急行") || type.contains("準急") || dest in setOf("我孫子", "綾瀬", "取手", "柏", "松戸") -> 10
                line.contains("江ノ島") || line.contains("多摩線") -> 6
                else -> 8
            }
        }

        // 東急電鉄（東横・みなとみらい: 各停8両・優等10両 / 田園都市10両 / 目黒・新横浜8両 / 大井町: 急行7両・各停5両 / 池上・多摩川3両 / 世田谷・こどもの国2両）
        if (line.contains("世田谷") || line.contains("こどもの国")) return 2
        if (line.contains("池上") || line.contains("東急多摩川")) return 3
        if (line.contains("大井町")) return if (type.contains("急行")) 7 else 5
        if (line.contains("東横") || line.contains("みなとみらい")) {
            return if (type.contains("各駅") || type.contains("各停") || type == "普通") 8 else 10
        }
        if (line.contains("目黒線") || line.contains("東急新横浜")) return 8
        if (line.contains("田園都市")) return 10

        // 京急電鉄（大師線4両 / 普通6両 / 快特・特急・急行・ウィング8両）
        if (line.contains("京急") || op.contains("京急") || line.contains("空港線") || line.contains("久里浜線") || line.contains("逗子線")) {
            return when {
                line.contains("大師") -> 4
                type.contains("普通") || type.contains("各駅") || type.contains("各停") -> 6
                else -> 8
            }
        }

        // 京成電鉄・北総線（金町線4両 / 千葉線・千原線・普通6両 / 快速・特急・アクセス特急・スカイライナー・北総8両）
        if (line.contains("京成") || op.contains("京成") || line.contains("北総")) {
            return when {
                line.contains("金町") -> 4
                line.contains("千葉線") || line.contains("千原線") -> 6
                !line.contains("北総") && (type.contains("普通") || type.contains("各駅") || type.contains("各停")) -> 6
                else -> 8
            }
        }

        // 相鉄線（目黒線直通8両 / 本線・いずみ野線・JR直通10両）
        if (line.contains("相鉄") || op.contains("相鉄") || line.contains("いずみ野")) {
            return if (dest in setOf("目黒", "赤羽岩淵", "浦和美園", "西高島平", "高島平") || line.contains("目黒")) 8 else 10
        }

        // 西武鉄道（池袋・新宿・拝島: 特急8両・各停8両・優等10両 / 国分寺6両）
        if (line.contains("国分寺線")) return 6
        if (line.contains("西武") || op.contains("西武") ||
            line.contains("池袋線") || line.contains("拝島") ||
            (line.contains("新宿線") && !line.contains("都営"))
        ) {
            return when {
                type.contains("特急") || type.contains("ラビュー") || type.contains("小江戸") ||
                    type.contains("ちちぶ") || type.contains("むさし") -> 8
                type.contains("各駅") || type.contains("各停") || type == "普通" -> 8
                else -> 10
            }
        }

        // 東武鉄道（特急スペーシア/りょうもう6両・リバティ3両 / スカイツリー・伊勢崎: 半蔵門直通10両・日比谷直通7両・浅草普通6両 / 野田6両 / 佐野3両 / 亀戸・大師・小泉・桐生2両）
        if (line.contains("亀戸線") || line.contains("大師線") || line.contains("小泉線") || line.contains("桐生線")) return 2
        if (line.contains("佐野線")) return 3
        if (line.contains("東武アーバン") || line.contains("野田線")) return 6
        if (line.contains("東武") || op.contains("東武") || line.contains("スカイツリー") || line.contains("伊勢崎") || line.contains("日光")) {
            return when {
                type.contains("リバティ") -> 3
                type.contains("特急") || type.contains("スペーシア") || type.contains("りょうもう") ||
                    type.contains("けごん") || type.contains("きぬ") -> 6
                dest in setOf("中目黒", "北千住", "東武動物公園", "南栗橋") &&
                    (type.contains("普通") || type.contains("各駅") || type.contains("各停")) &&
                    curSt != "浅草" && dest != "浅草" -> 7
                dest in setOf("中央林間", "長津田", "渋谷", "押上", "清澄白河") ||
                    type.contains("急行") || type.contains("準急") -> 10
                else -> 6
            }
        }

        // 11. 10両編成 (JR通勤主力・東京メトロ/都営10両路線)
        if (line.contains("京浜東北") || line.contains("根岸") ||
            line.contains("中央・総武") || line.contains("総武各駅") || line.contains("総武線各駅") ||
            line.contains("中央線各駅") || line.contains("京葉") || line.contains("常磐線各駅") ||
            line.contains("東西線") || line.contains("千代田") || line.contains("有楽町") ||
            line.contains("半蔵門") || line.contains("副都心") || line.contains("都営新宿")
        ) {
            return 10
        }

        // 12. 7〜8両編成 (JR横浜・武蔵野、メトロ日比谷・南北、都営浅草・三田・大江戸)
        if (line.contains("日比谷")) return 7
        if (line.contains("南北線")) {
            return if (dest in setOf("海老名", "湘南台", "新横浜", "日吉")) 8 else 6
        }
        if (line.contains("横浜線") || line.contains("武蔵野") ||
            line.contains("都営三田") || line.contains("都営浅草") || line.contains("大江戸")
        ) {
            return 8
        }

        // 13. 6両編成
        if (line.contains("南武") && (curSt in setOf("八丁畷", "川崎新町", "小田栄", "浜川崎") || dest in setOf("八丁畷", "川崎新町", "小田栄", "浜川崎") || line.contains("支線"))) {
            return 2
        }
        if (line.contains("南武") || line.contains("銀座線") || line.contains("丸ノ内") ||
            line.contains("つくば") || line.contains("ゆりかもめ")
        ) {
            return 6
        }

        // 14. 5両編成（日暮里舎人ライナー・JR水戸線・常磐線水戸以北普通）
        if (line.contains("水戸線") || line.contains("日暮里・舎人")) return 5

        // 茨城県・常磐線系統の編成両数解決
        if (type.contains("ひたち") || type.contains("ときわ") || (line.contains("常磐") && type.contains("特急"))) {
            return 10
        }
        if (line.contains("常磐") && !line.contains("各駅") && !line.contains("快速")) {
            val northOfMito = setOf("勝田", "佐和", "東海", "大甕", "常陸多賀", "日立", "小木津", "十王", "高萩", "南中郷", "磯原", "大津港", "勿来", "植田", "泉", "湯本", "内郷", "いわき", "原ノ町")
            return if (curSt in northOfMito || dest in northOfMito) 5 else 10
        }
        if (line.contains("水郡")) {
            return if (curSt in setOf("水戸", "上菅谷", "常陸大宮", "常陸太田") && dest in setOf("水戸", "常陸大宮", "常陸太田")) 3 else 2
        }
        if (line.contains("鹿島線") || line.contains("大洗鹿島") || line.contains("鹿島臨海") || line.contains("常総")) {
            return 2
        }
        if (line.contains("竜ヶ崎") || line.contains("竜ケ崎") || line.contains("湊線") || line.contains("ひたちなか")) {
            return 1
        }

        // 14. 3両編成
        if (line.contains("池上") || line.contains("東急多摩川") || line.contains("鶴見") || line.contains("佐野線")) return 3

        // 15. 2両編成
        if (line.contains("世田谷") || line.contains("こどもの国") || line.contains("南武支線") ||
            line.contains("亀戸線") || line.contains("大師線") || line.contains("小泉線") || line.contains("桐生線")
        ) {
            return 2
        }

        // 16. 1両編成 (東京さくらトラム・都電荒川線)
        if (line.contains("荒川") || line.contains("都電") || line.contains("さくらトラム")) return 1

        // 私鉄全般のデフォルト (京王、小田急、西武、東武、東急など)
        if (line.contains("京王") || line.contains("高尾線") || line.contains("相模原線") ||
            line.contains("小田急") || line.contains("東急") ||
            line.contains("西武") || line.contains("東武") || line.contains("地下鉄") || line.contains("メトロ")
        ) {
            return 10
        }

        // その他一般鉄道
        return 10
    }

    /**
     * 時刻表用の詳細テキストを生成
     * - 正式な番線がある場合: "定刻 · 2番線 · 12両編成" / "定刻 · 1番のりば"
     * - 番線がない場合: "定刻 · 12両編成" / "定刻に出発済み · 12両編成"
     */
    fun formatDepartureDetail(
        status: String,
        platform: String,
        carCount: Int?,
        isBus: Boolean
    ): String {
        val parts = mutableListOf<String>()
        parts.add(status)

        if (platform.isNotBlank()) {
            parts.add(platform)
        }

        if (carCount != null && carCount > 0 && !isBus) {
            parts.add("${carCount}両編成")
        }

        return parts.joinToString(" · ")
    }
}
