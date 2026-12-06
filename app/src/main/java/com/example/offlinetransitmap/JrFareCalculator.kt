package com.example.offlinetransitmap

import kotlin.math.abs
import kotlin.math.ceil

data class JrFareDetail(
    val icFare: Int,
    val ticketFare: Int,
    val operatingKm: Double
)

data class LimitedExpressSurcharge(
    val trainLabel: String,
    val reservedSeatFare: Int,   // 通常指定席特急料金（事前料金）
    val ticketlessFare: Int,     // 在来線チケットレス特急料金
    val operatingKm: Double
)

object JrFareCalculator {

    // 起点駅からの公式営業キロ辞書 (路線識別子 to (駅名 to 起点キロ))
    private val lineKiloMap: Map<String, Map<String, Double>> = mapOf(
        // 中央本線 (東京 0.0km 〜 甲府 134.1km 〜 松本 222.1km)
        "CHUO_MAIN" to mapOf(
            "東京" to 0.0, "神田" to 1.3, "御茶ノ水" to 2.6, "水道橋" to 3.4,
            "飯田橋" to 4.3, "市ケ谷" to 5.8, "市ヶ谷" to 5.8, "四ツ谷" to 6.6,
            "信濃町" to 7.9, "千駄ケ谷" to 8.6, "千駄ヶ谷" to 8.6, "代々木" to 9.6,
            "新宿" to 10.3, "大久保" to 11.7, "東中野" to 12.8, "中野" to 14.7,
            "高円寺" to 16.1, "阿佐ケ谷" to 17.3, "阿佐ヶ谷" to 17.3, "荻窪" to 18.7,
            "西荻窪" to 20.6, "吉祥寺" to 22.5, "三鷹" to 24.1, "武蔵境" to 25.7,
            "東小金井" to 27.4, "武蔵小金井" to 28.8, "国分寺" to 31.4, "西国分寺" to 32.8,
            "国立" to 34.5, "立川" to 37.5, "日野" to 40.8, "豊田" to 43.1,
            "八王子" to 47.4, "西八王子" to 49.8, "高尾" to 53.1,
            // 高尾以西（幹線区間）の公式営業キロ
            "相模湖" to 62.6,       // 高尾から 9.5km
            "藤野" to 66.3,         // 高尾から 13.2km
            "上野原" to 69.8,       // 高尾から 16.7km
            "四方津" to 74.0,       // 高尾から 20.9km
            "梁川" to 77.7,         // 高尾から 24.6km
            "鳥沢" to 81.2,         // 高尾から 28.1km
            "猿橋" to 85.3,         // 高尾から 32.2km
            "大月" to 87.8,         // 高尾から 34.7km
            "初狩" to 93.9,         // 高尾から 40.8km (大月から 6.1km)
            "笹子" to 100.4,        // 高尾から 47.3km (大月から 12.6km)
            "甲斐大和" to 106.5,    // 高尾から 53.4km (大月から 18.7km)
            "勝沼ぶどう郷" to 112.5, // 高尾から 59.4km (大月から 24.7km)
            "塩山" to 116.9,        // 高尾から 63.8km (大月から 29.1km)
            "東山梨" to 120.1,      // 高尾から 67.0km (大月から 32.3km)
            "山梨市" to 122.2,      // 高尾から 69.1km (大月から 34.4km)
            "春日居町" to 125.9,    // 高尾から 72.8km (大月から 38.1km)
            "石和温泉" to 127.8,    // 高尾から 74.7km (大月から 40.0km)
            "酒折" to 131.2,        // 高尾から 78.1km (大月から 43.4km)
            "甲府" to 134.1,        // 高尾から 81.0km (大月から 46.3km)
            "竜王" to 138.6, "韮崎" to 146.9, "小淵沢" to 173.7,
            "富士見" to 182.9, "茅野" to 195.6, "上諏訪" to 202.3,
            "下諏訪" to 206.7, "岡谷" to 210.8, "塩尻" to 222.1, "松本" to 235.8
        ),
        // 青梅線 (立川 0.0km 〜 奥多摩 37.2km)
        "OME" to mapOf(
            "立川" to 0.0, "西立川" to 1.9, "東中神" to 2.7, "中神" to 3.6,
            "昭島" to 5.0, "拝島" to 6.9, "牛浜" to 8.6, "福生" to 9.6,
            "羽村" to 11.7, "小作" to 14.1, "河辺" to 15.9, "東青梅" to 17.2,
            "青梅" to 18.5, "宮ノ平" to 20.6, "日向和田" to 21.4, "石神前" to 22.4,
            "二俣尾" to 23.6, "軍畑" to 24.5, "沢井" to 25.9, "御嶽" to 27.2,
            "川井" to 30.0, "古里" to 31.6, "鳩ノ巣" to 33.8, "白丸" to 35.2, "奥多摩" to 37.2
        ),
        // 五日市線 (拝島 0.0km 〜 武蔵五日市 11.1km)
        "ITSUKAICHI" to mapOf(
            "拝島" to 0.0, "熊川" to 1.1, "東秋留" to 3.5, "秋川" to 5.7,
            "武蔵引田" to 7.2, "武蔵増戸" to 8.5, "武蔵五日市" to 11.1
        ),
        // 南武線 (川崎 0.0km 〜 立川 35.5km)
        "NAMBU" to mapOf(
            "川崎" to 0.0, "尻手" to 1.7, "矢向" to 2.6, "鹿島田" to 4.1,
            "平間" to 5.3, "向河原" to 6.6, "武蔵小杉" to 7.5, "武蔵中原" to 9.2,
            "武蔵新城" to 10.5, "武蔵溝ノ口" to 12.7, "津田山" to 13.9, "久地" to 14.9,
            "宿河原" to 16.2, "登戸" to 17.3, "中野島" to 19.5, "稲田堤" to 20.8,
            "矢野口" to 22.4, "稲城長沼" to 24.1, "南多摩" to 25.5, "府中本町" to 27.9,
            "分倍河原" to 28.8, "西府" to 30.0, "谷保" to 31.6, "矢川" to 33.0,
            "西国立" to 34.3, "立川" to 35.5,
            "八丁畷" to 4.1, "川崎新町" to 5.2, "小田栄" to 5.9, "浜川崎" to 7.1
        ),
        // 横浜線 (東神奈川 0.0km 〜 八王子 42.6km)
        "YOKOHAMA" to mapOf(
            "東神奈川" to 0.0, "大口" to 2.2, "菊名" to 4.8, "新横浜" to 6.1,
            "小机" to 7.8, "鴨居" to 10.9, "中山" to 13.5, "十日市場" to 15.9,
            "長津田" to 17.9, "成瀬" to 20.2, "町田" to 22.9, "古淵" to 25.7,
            "淵野辺" to 28.4, "矢部" to 29.2, "相模原" to 31.0, "橋本" to 33.8,
            "相原" to 35.7, "八王子みなみ野" to 38.6, "片倉" to 40.0, "八王子" to 42.6
        ),
        // 八高線 (八王子 0.0km 〜 高麗川 31.1km 〜 高崎 96.5km)
        "HACHIKO" to mapOf(
            "八王子" to 0.0, "北八王子" to 3.1, "小宮" to 5.1, "拝島" to 9.2,
            "東福生" to 12.7, "箱根ケ崎" to 15.7, "箱根ヶ崎" to 15.7, "金子" to 20.5,
            "東飯能" to 25.6, "高麗川" to 31.1, "毛呂" to 36.9, "越生" to 39.6,
            "明覚" to 44.8, "小川町" to 52.8, "竹沢" to 56.3, "折原" to 60.3,
            "寄居" to 63.9, "用土" to 68.4, "松久" to 71.1, "児玉" to 75.9,
            "丹荘" to 79.9, "群馬藤岡" to 84.7, "北藤岡" to 88.4, "倉賀野" to 92.0, "高崎" to 96.5
        ),
        // 武蔵野線 (府中本町 0.0km 〜 西船橋 71.8km)
        "MUSASHINO" to mapOf(
            "府中本町" to 0.0, "北府中" to 1.7, "西国分寺" to 3.9, "新小平" to 7.4,
            "新秋津" to 13.0, "東所沢" to 15.7, "新座" to 19.5, "北朝霞" to 22.8,
            "西浦和" to 27.8, "武蔵浦和" to 29.8, "南浦和" to 31.7, "東浦和" to 35.4,
            "東川口" to 39.2, "南越谷" to 43.5, "越谷レイクタウン" to 46.3, "吉川" to 48.2,
            "吉川美南" to 49.8, "新三郷" to 51.3, "三郷" to 53.4, "南流山" to 55.4,
            "新松戸" to 57.5, "新八柱" to 61.6, "東松戸" to 64.0, "市川大野" to 65.9,
            "船橋法典" to 68.9, "西船橋" to 71.8
        ),
        // 山手線
        "YAMANOTE" to mapOf(
            "東京" to 0.0, "有楽町" to 0.8, "新橋" to 1.9, "浜松町" to 3.1,
            "田町" to 4.6, "高輪ゲートウェイ" to 5.5, "品川" to 6.8, "大崎" to 8.8,
            "五反田" to 9.7, "目黒" to 10.9, "恵比寿" to 12.4, "渋谷" to 14.0,
            "原宿" to 15.2, "代々木" to 16.7, "新宿" to 17.4, "新大久保" to 18.7,
            "高田馬場" to 20.1, "目白" to 21.0, "池袋" to 22.2, "大塚" to 24.0,
            "巣鴨" to 25.1, "駒込" to 26.1, "田端" to 27.7, "西日暮里" to 28.5,
            "日暮里" to 29.0, "鶯谷" to 30.1, "上野" to 31.2, "御徒町" to 31.8,
            "秋葉原" to 32.8, "神田" to 33.5
        ),
        // 常磐線 (品川 0.0km 〜 東京 6.8km 〜 上野 10.4km 〜 取手 50.0km 〜 土浦 76.4km 〜 水戸 127.9km 〜 いわき 220.4km)
        "JOBAN" to mapOf(
            "品川" to 0.0, "新橋" to 4.9, "東京" to 6.8, "上野" to 10.4,
            "日暮里" to 12.6, "三河島" to 13.8, "南千住" to 15.6, "北千住" to 17.5,
            "綾瀬" to 20.0, "亀有" to 22.2, "金町" to 24.1, "松戸" to 28.0,
            "北松戸" to 30.1, "馬橋" to 31.4, "新松戸" to 33.0, "北小金" to 34.3,
            "南柏" to 36.8, "柏" to 39.2, "北柏" to 41.5, "我孫子" to 43.6,
            "天王台" to 46.3, "取手" to 49.7, "藤代" to 55.7, "龍ケ崎市" to 57.8,
            "佐貫" to 57.8, "牛久" to 62.9, "ひたち野うしく" to 66.8, "荒川沖" to 69.5,
            "土浦" to 76.4, "神立" to 82.5, "高浜" to 89.0, "石岡" to 92.6,
            "羽鳥" to 99.1, "岩間" to 104.5, "友部" to 111.4, "内原" to 116.1,
            "赤塚" to 121.9, "偕楽園" to 126.0, "水戸" to 127.9, "勝田" to 133.7,
            "佐和" to 137.9, "東海" to 142.6, "大甕" to 150.0, "常陸多賀" to 154.6,
            "日立" to 159.5, "小木津" to 165.0, "十王" to 169.2, "高萩" to 175.1,
            "南中郷" to 179.6, "磯原" to 184.2, "大津港" to 191.3, "勿来" to 195.8,
            "植田" to 200.4, "泉" to 207.6, "湯本" to 214.1, "内郷" to 217.6, "いわき" to 222.0
        ),
        // 水戸線 (小山 0.0km 〜 下館 16.2km 〜 笠間 43.3km 〜 友部 50.2km 〜 水戸 66.9km)
        "MITO" to mapOf(
            "小山" to 0.0, "小田林" to 4.9, "結城" to 6.6, "東結城" to 8.3,
            "川島" to 10.4, "玉戸" to 12.5, "下館" to 16.2, "新治" to 22.3,
            "大和" to 25.9, "岩瀬" to 29.6, "羽黒" to 32.8, "福原" to 37.0,
            "稲田" to 40.1, "笠間" to 43.3, "宍戸" to 48.5, "友部" to 50.2,
            "内原" to 54.9, "赤塚" to 60.7, "水戸" to 66.9
        ),
        // 水郡線 (水戸 0.0km 〜 上菅谷 10.1km 〜 常陸大宮 23.4km 〜 袋田 51.8km 〜 常陸大子 55.6km / 常陸太田 19.6km)
        "SUIGUN" to mapOf(
            "水戸" to 0.0, "常陸青柳" to 1.9, "常陸津田" to 4.1, "後台" to 6.5,
            "下菅谷" to 7.8, "中菅谷" to 9.0, "上菅谷" to 10.1, "常陸鴻巣" to 13.4,
            "瓜連" to 16.7, "静" to 18.1, "常陸大宮" to 23.4, "玉川村" to 28.8,
            "野上原" to 32.5, "山方宿" to 35.2, "中舟生" to 37.9, "下小川" to 40.7,
            "西金" to 44.1, "上小川" to 47.3, "袋田" to 51.8, "常陸大子" to 55.6,
            "南酒出" to 12.6, "額田" to 14.4, "河合" to 17.2, "谷河原" to 18.7, "常陸太田" to 19.6
        ),
        // 鹿島線 (佐原 0.0km 〜 香取 3.6km 〜 潮来 11.4km 〜 鹿島神宮 17.8km)
        "KASHIMA" to mapOf(
            "佐原" to 0.0, "香取" to 3.6, "十二橋" to 6.6, "潮来" to 8.8, "延方" to 14.0, "鹿島神宮" to 17.8
        ),
        // 東海道本線 (東京 0.0km 〜 熱海 104.6km 〜 静岡 180.2km 〜 浜松 257.1km 〜 豊橋 293.6km)
        "TOKAIDO_MAIN" to mapOf(
            "東京" to 0.0, "新橋" to 1.9, "品川" to 6.8, "川崎" to 18.2, "横浜" to 28.8,
            "戸塚" to 40.9, "大船" to 46.5, "藤沢" to 51.1, "辻堂" to 54.8,
            "茅ケ崎" to 58.6, "茅ヶ崎" to 58.6, "平塚" to 63.8, "大磯" to 67.8,
            "二宮" to 73.1, "国府津" to 77.7, "鴨宮" to 80.8, "小田原" to 83.9,
            "早川" to 86.0, "根府川" to 90.4, "真鶴" to 95.8, "湯河原" to 99.1,
            // JR東海区間 (CA00 熱海 〜 CA42 豊橋)
            "熱海" to 104.6, "函南" to 114.5, "三島" to 120.7, "沼津" to 126.2,
            "片浜" to 130.3, "原" to 132.8, "東田子の浦" to 137.4, "吉原" to 141.3,
            "富士" to 146.2, "富士川" to 149.7, "新蒲原" to 152.5, "蒲原" to 154.9,
            "由比" to 158.4, "興津" to 164.3, "清水" to 169.0, "草薙" to 174.2,
            "東静岡" to 177.7, "静岡" to 180.2, "安倍川" to 184.5, "用宗" to 186.6,
            "焼津" to 193.7, "西焼津" to 197.0, "藤枝" to 200.3, "六合" to 204.9,
            "島田" to 207.8, "金谷" to 212.9, "菊川" to 222.2, "掛川" to 229.3,
            "愛野" to 234.6, "袋井" to 238.1, "御厨" to 242.7, "磐田" to 245.9,
            "豊田町" to 248.8, "天竜川" to 252.7, "浜松" to 257.1, "高塚" to 262.4,
            "舞阪" to 267.5, "弁天島" to 269.8, "新居町" to 272.9, "鷲津" to 276.6,
            "新所原" to 282.4, "二川" to 286.7, "豊橋" to 293.6
        )
    )

    // 中央本線（高尾以西）・茨城県内・JR東海（熱海以西）の幹線運賃適用駅のセット
    private val chuoTrunkStations = setOf(
        "相模湖", "藤野", "上野原", "四方津", "梁川", "鳥沢", "猿橋", "大月",
        "初狩", "笹子", "甲斐大和", "勝沼ぶどう郷", "塩山", "東山梨", "山梨市",
        "春日居町", "石和温泉", "酒折", "甲府", "竜王", "韮崎", "小淵沢",
        "富士見", "茅野", "上諏訪", "下諏訪", "岡谷", "塩尻", "松本",
        // 常磐線（取手以北）・水戸線・水郡線・鹿島線
        "藤代", "龍ケ崎市", "牛久", "ひたち野うしく", "荒川沖", "土浦", "神立", "高浜", "石岡",
        "羽鳥", "岩間", "友部", "内原", "赤塚", "水戸", "勝田", "佐和", "東海", "大甕",
        "常陸多賀", "日立", "小木津", "十王", "高萩", "南中郷", "磯原", "大津港", "勿来", "いわき",
        "小山", "小田林", "結城", "東結城", "川島", "玉戸", "下館", "新治", "大和", "岩瀬", "羽黒", "福原", "稲田", "笠間", "宍戸",
        "常陸青柳", "常陸津田", "後台", "下菅谷", "中菅谷", "上菅谷", "常陸鴻巣", "瓜連", "静", "常陸大宮", "袋田", "常陸大子", "常陸太田",
        "潮来", "延方", "鹿島神宮",
        // JR東海 東海道本線（函南〜豊橋）
        "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
        "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川",
        "用宗", "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川",
        "愛野", "袋井", "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪",
        "弁天島", "新居町", "鷲津", "新所原", "二川", "豊橋"
    )

    fun isJrRoute(routeId: String, operator: String): Boolean {
        if (routeId.startsWith("JR") || routeId.startsWith("EAST_JR")) return true
        if (operator.contains("JR") || operator.contains("東日本") || operator.contains("東海")) return true
        return false
    }

    private fun cleanName(name: String): String =
        name.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()

    // 2駅間の正確な公式営業キロ（小数）を解決
    fun resolveKilo(fromStation: String, toStation: String, lineHint: String = ""): Double? {
        val stFrom = cleanName(fromStation)
        val stTo = cleanName(toStation)
        if (stFrom == stTo) return 0.0

        val targetLines = when {
            lineHint.contains("東海道") || lineHint.contains("ホームライナー") || lineHint.contains("ふじかわ") || lineHint.contains("サンライズ") ->
                listOf("TOKAIDO_MAIN")
            lineHint.contains("中央") || lineHint.contains("あずさ") || lineHint.contains("かいじ") || lineHint.contains("富士回遊") ->
                listOf("CHUO_MAIN", "OME", "ITSUKAICHI")
            lineHint.contains("常磐") || lineHint.contains("ひたち") || lineHint.contains("ときわ") ->
                listOf("JOBAN", "MITO", "SUIGUN")
            lineHint.contains("水戸線") -> listOf("MITO", "JOBAN", "SUIGUN")
            lineHint.contains("水郡") -> listOf("SUIGUN", "JOBAN", "MITO")
            lineHint.contains("鹿島") -> listOf("KASHIMA")
            lineHint.contains("青梅") -> listOf("OME", "CHUO_MAIN", "ITSUKAICHI")
            lineHint.contains("五日市") -> listOf("ITSUKAICHI", "OME", "CHUO_MAIN")
            lineHint.contains("南武") -> listOf("NAMBU")
            lineHint.contains("横浜") -> listOf("YOKOHAMA")
            lineHint.contains("八高") -> listOf("HACHIKO")
            lineHint.contains("武蔵野") -> listOf("MUSASHINO")
            lineHint.contains("山手") -> listOf("YAMANOTE")
            else -> lineKiloMap.keys.toList()
        }

        for (lKey in targetLines) {
            val map = lineKiloMap[lKey] ?: continue
            val k1 = map[stFrom]
            val k2 = map[stTo]
            if (k1 != null && k2 != null) {
                val diff = abs(k2 - k1)
                return if (lKey == "YAMANOTE") minOf(diff, (34.5 - diff).coerceAtLeast(0.0)) else diff
            }
        }

        // 中央線直通（立川経由で東京〜青梅線など）の合算解決
        val chuoMap = lineKiloMap["CHUO_MAIN"]!!
        val omeMap = lineKiloMap["OME"]!!
        if (chuoMap.containsKey(stFrom) && omeMap.containsKey(stTo)) {
            return abs(chuoMap[stFrom]!! - chuoMap["立川"]!!) + omeMap[stTo]!!
        }
        if (omeMap.containsKey(stFrom) && chuoMap.containsKey(stTo)) {
            return omeMap[stFrom]!! + abs(chuoMap["立川"]!! - chuoMap[stTo]!!)
        }

        for ((lKey, map) in lineKiloMap) {
            val k1 = map[stFrom]
            val k2 = map[stTo]
            if (k1 != null && k2 != null) {
                val diff = abs(k2 - k1)
                return if (lKey == "YAMANOTE") minOf(diff, (34.5 - diff).coerceAtLeast(0.0)) else diff
            }
        }
        return null
    }

    // 停車駅リストから正確な営業キロ（小数）を算出
    fun estimateOperatingKmDouble(stations: List<StationEntry>): Double {
        if (stations.size < 2) return 1.0
        // 始発駅と終着駅が同一路線テーブルにあれば、一発の引き算で誤差ゼロにする
        resolveKilo(stations.first().name, stations.last().name)?.let { return it }

        var totalKm = 0.0
        for (i in 0 until stations.size - 1) {
            val s1 = stations[i].name
            val s2 = stations[i + 1].name
            val km = resolveKilo(s1, s2)
            if (km != null) {
                totalKm += km
            } else {
                val crowM = calcDistanceMeters(stations[i].lat, stations[i].lon, stations[i + 1].lat, stations[i + 1].lon)
                totalKm += (crowM / 1000.0) * 1.15
            }
        }
        return totalKm.coerceAtLeast(1.0)
    }

    fun estimateOperatingKm(stations: List<StationEntry>): Int =
        ceil(estimateOperatingKmDouble(stations)).toInt().coerceAtLeast(1)

    fun isAllYamanote(stations: List<StationEntry>): Boolean {
        val ymMap = lineKiloMap["YAMANOTE"] ?: return false
        return stations.isNotEmpty() && stations.all { ymMap.containsKey(cleanName(it.name)) }
    }

    // 中央本線（高尾以西）等の幹線区間を含むか判定
    fun includesTrunkSection(stations: List<StationEntry>): Boolean =
        stations.any { cleanName(it.name) in chuoTrunkStations }

    /**
     * 営業キロからJR東日本の公式運賃（IC運賃・切符運賃）を算出
     * @param km 切り上げ後の営業キロ整数（例: 34.7km -> 35km, 47.3km -> 48km）
     * @param isYamanote 山手線内完結かどうか
     * @param isTrunkLine 高尾以西（相模湖・大月・笹子・塩山・甲府方面）の幹線運賃テーブルを使うかどうか
     */
    fun calculateFareDetail(
        km: Int,
        isYamanote: Boolean = false,
        isTrunkLine: Boolean = true
    ): JrFareDetail {
        val k = km.coerceAtLeast(1)

        if (isYamanote && !isTrunkLine) {
            val (ic, ticket) = when {
                k <= 3 -> 146 to 150
                k <= 6 -> 167 to 170
                k <= 10 -> 178 to 180
                k <= 15 -> 209 to 210
                k <= 20 -> 274 to 280
                else -> 314 to 320
            }
            return JrFareDetail(ic, ticket, k.toDouble())
        }

        // 高尾以西（相模湖・大月・笹子・塩山・甲府）のJR東日本 幹線運賃テーブル
        // ※高尾〜大月(34.7km=35km区分): 616円 / 高尾〜笹子(47.3km=50km区分): 902円(旧幹線858円) / 高尾〜塩山(63.8km=70km区分): 1,221円
        if (isTrunkLine) {
            val (ic, ticket) = when {
                k <= 3 -> 155 to 160
                k <= 6 -> 199 to 200
                k <= 10 -> 209 to 210
                k <= 15 -> 253 to 260
                k <= 20 -> 341 to 350
                k <= 25 -> 429 to 430
                k <= 30 -> 517 to 520
                k <= 35 -> 616 to 620   // 例: 高尾〜猿橋・大月 (32.2〜34.7km) = 616円
                k <= 40 -> 704 to 710   // 例: 大月〜石和温泉 (40.0km) = 704円
                k <= 45 -> 803 to 800   // 例: 高尾〜初狩 (40.8km) = 803円
                k <= 50 -> 902 to 900   // 例: 高尾〜笹子 (47.3km)・大月〜甲府 (46.3km) = 902円
                k <= 60 -> 1034 to 1040 // 例: 高尾〜甲斐大和・勝沼ぶどう郷 (53.4〜59.4km) = 1,034円
                k <= 70 -> 1221 to 1230 // 例: 高尾〜塩山・山梨市 (63.8〜69.1km) = 1,221円
                k <= 80 -> 1408 to 1410 // 例: 高尾〜石和温泉・酒折 (74.7〜78.1km) = 1,408円
                k <= 90 -> 1595 to 1600 // 例: 高尾〜甲府 (81.0km) = 1,595円
                k <= 100 -> 1782 to 1790 // 例: 八王子〜甲府 (86.7km)・立川〜甲府 (96.6km)
                k <= 120 -> 2090 to 2090
                k <= 140 -> 2453 to 2460 // 例: 新宿・東京〜甲府 (123.8〜134.1km) = 2,453円
                k <= 160 -> 2816 to 2820
                k <= 180 -> 3190 to 3190
                k <= 200 -> 3553 to 3560
                else -> {
                    val base10 = (((k * 17.05) + 5.0).toInt() / 10) * 10
                    val icVal = (base10 * 1.10).toInt()
                    val tickVal = ((icVal + 9) / 10) * 10
                    icVal to tickVal
                }
            }
            return JrFareDetail(ic, ticket, k.toDouble())
        }

        // 東京近郊・電車特定区間（高尾以東・南武線・横浜線・武蔵野線・青梅線など）
        val (ic, ticket) = when {
            k <= 3 -> 155 to 160
            k <= 6 -> 199 to 200
            k <= 10 -> 209 to 210
            k <= 15 -> 253 to 260
            k <= 20 -> 341 to 350
            k <= 25 -> 429 to 430
            k <= 30 -> 528 to 530
            k <= 35 -> 616 to 620
            k <= 40 -> 704 to 710
            k <= 45 -> 792 to 800
            k <= 50 -> 891 to 900
            k <= 60 -> 1034 to 1040
            k <= 70 -> 1221 to 1230
            k <= 80 -> 1408 to 1410
            k <= 90 -> 1595 to 1600
            k <= 100 -> 1782 to 1790
            else -> return calculateFareDetail(k, isYamanote = false, isTrunkLine = true)
        }
        return JrFareDetail(ic, ticket, k.toDouble())
    }

    fun calculateFare(km: Int, isYamanote: Boolean = false, isTrunkLine: Boolean = true): Int =
        calculateFareDetail(km, isYamanote, isTrunkLine).icFare

    /**
     * 特急「あずさ」「かいじ」「富士回遊」「はちおうじ」「おうめ」「ひたち」「ときわ」の公式指定席特急料金を算出
     * （運賃とは別途必要な特急券の価格を正確に返す）
     */
    fun calculateLimitedExpressSurcharge(
        fromStation: String,
        toStation: String,
        trainTypeOrName: String
    ): LimitedExpressSurcharge? {
        val isJobanLtdExp = trainTypeOrName.contains("ひたち") ||
                trainTypeOrName.contains("ときわ") ||
                (trainTypeOrName.contains("常磐") && trainTypeOrName.contains("特急"))
        val isChuoLtdExp = trainTypeOrName.contains("あずさ") ||
                trainTypeOrName.contains("かいじ") ||
                trainTypeOrName.contains("富士回遊") ||
                trainTypeOrName.contains("はちおうじ") ||
                trainTypeOrName.contains("おうめ") ||
                trainTypeOrName.contains("特急")
        if (!isChuoLtdExp && !isJobanLtdExp) return null

        val cleanFrom = cleanName(fromStation)
        val cleanTo = cleanName(toStation)
        val fujikyuSet = setOf("河口湖", "富士急ハイランド", "富士山", "下吉田", "月江寺", "都留文科大学前", "谷村町", "都留市", "禾生", "田野倉")
        val jrFrom = if (cleanFrom in fujikyuSet) "大月" else cleanFrom
        val jrTo = if (cleanTo in fujikyuSet) "大月" else cleanTo
        val rawKm = resolveKilo(jrFrom, jrTo, if (isJobanLtdExp) "常磐" else "中央") ?: 50.0
        val kmInt = ceil(rawKm).toInt().coerceAtLeast(1)

        // 中央線・常磐線特急（全車指定席 事前料金 & えきねっとチケットレス料金）
        val (reserved, ticketless) = when {
            kmInt <= 50 -> 760 to 660     // 例: 新宿〜立川/八王子, 水戸〜勝田/日立, 土浦〜水戸
            kmInt <= 100 -> 1020 to 920   // 例: 上野/東京〜土浦/石岡, 水戸〜いわき, 新宿〜大月(富士回遊JR区間)
            kmInt <= 150 -> 1580 to 1480  // 例: 品川/東京/上野〜水戸・勝田
            kmInt <= 200 -> 2240 to 2140  // 例: 品川/東京/上野〜日立・高萩・磯原・勿来
            kmInt <= 300 -> 2550 to 2450  // 例: 品川/東京/上野〜湯本・いわき
            else -> 2990 to 2890
        }

        // 富士回遊で富士急行線（河口湖・富士山・富士急ハイランド・都留文科大学前）へ直通する場合の加算
        val fujikyuExtra = if (cleanFrom in fujikyuSet || cleanTo in fujikyuSet) 600 else 0

        val label = when {
            trainTypeOrName.contains("ひたち") -> "特急ひたち"
            trainTypeOrName.contains("ときわ") -> "特急ときわ"
            isJobanLtdExp -> "常磐線特急"
            trainTypeOrName.contains("あずさ") -> "特急あずさ"
            trainTypeOrName.contains("かいじ") -> "特急かいじ"
            trainTypeOrName.contains("富士回遊") -> "特急富士回遊"
            else -> "中央線特急"
        }

        return LimitedExpressSurcharge(
            trainLabel = label,
            reservedSeatFare = reserved + fujikyuExtra,
            ticketlessFare = ticketless + fujikyuExtra,
            operatingKm = rawKm
        )
    }
}