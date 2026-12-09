package com.example.offlinetransitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.util.concurrent.ConcurrentHashMap

/**
 * Train Front View (http://www.trainfrontview.net/sozai.htm) から取得した
 * 路線別・車両別の実車正面アイコン（assets/train_front_icons/<key>.png）を
 * 乗車中の RouteLeg 情報から正確に解決してロードするリゾルバー。
 */
object TrainFrontIconResolver {

    const val BUS_NISHITOKYO_KEY = "nishitokyo_bus"
    const val BUS_KEIO_KEY = "keio_bus"
    const val BUS_KANACHU_KEY = "kanachu_bus"

    fun resolveBusIconKey(operatorKey: String, operatorName: String = ""): String {
        val k = operatorKey.lowercase()
        val n = operatorName
        return when {
            k == "keio" || n.contains("京王") -> BUS_KEIO_KEY
            k == "kanachu" || n.contains("神奈中") || n.contains("神奈川中央") -> BUS_KANACHU_KEY
            else -> BUS_NISHITOKYO_KEY
        }
    }

    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()

    private val HACHIKO_NORTH_STATIONS = setOf(
        "毛呂", "越生", "明覚", "小川町", "竹沢", "折原", "寄居",
        "用土", "松久", "児玉", "丹荘", "群馬藤岡", "北藤岡", "倉賀野", "高崎"
    )

    private val KAWAGOE_WEST_STATIONS = setOf(
        "西川越", "的場", "笠幡", "武蔵高萩"
    )

    private val KAWAGOE_EAST_STATIONS = setOf(
        "日進", "西大宮", "指扇", "南古谷"
    )

    private val TOBU_OGOSE_STATIONS = setOf(
        "一本松", "西大家", "川角", "武州長瀬", "東毛呂", "武州唐沢", "越生"
    )

    private val TOBU_TOJO_TERMINAL_STATIONS = setOf(
        "東武竹沢", "男衾", "鉢形", "玉淀", "寄居"
    )

    private val KEIO_TAKAO_STATIONS = setOf(
        "京王片倉", "山田", "めじろ台", "狭間", "高尾山口"
    )

    private val SEIBU_CHICHIBU_STATIONS = setOf(
        "東吾野", "吾野", "西吾野", "正丸", "芦ヶ久保", "横瀬", "西武秩父"
    )

    private val NARITA_ABIKO_STATIONS = setOf(
        "我孫子", "東我孫子", "湖北", "新木", "布佐", "木下", "小林", "安食", "下総松崎"
    )

    // JR東海 東海道本線（熱海以西：函南〜豊橋。熱海はJR東日本との境界駅のため除外）
    private val JR_CENTRAL_TOKAIDO_ONLY_STATIONS = setOf(
        "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
        "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川", "用宗",
        "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川", "愛野", "袋井",
        "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪", "弁天島", "新居町", "鷲津",
        "新所原", "二川", "豊橋"
    )

    /**
     * すべての収録済みアセットキー（ユニットテストの整合性検証にも利用）
     */
    val ALL_ICON_KEYS: Set<String> = setOf(
        "yamanote", "chuo_rapid", "chuo_main_211", "chuo_e353", "chuo_sobu_local",
        "sobu_yokosuka_rapid", "keihin_tohoku", "shonan_tokaido", "saikyo_kawagoe",
        "jr_central_313", "jr_central_315", "jr_central_373", "sunrise_285",
        "yokohama", "nambu", "musashino", "keiyo", "hachiko_south", "hachiko_north",
        "sagami", "tsurumi", "boso_209", "boso_e131", "joban_e531", "joban_rapid_e231",
        "joban_local_e233", "joban_e657", "suigun_e130", "nikko_e131", "ryomo_211",
        "metro_ginza", "metro_marunouchi", "metro_hibiya", "metro_tozai",
        "metro_chiyoda", "metro_yurakucho", "metro_hanzomon", "metro_namboku",
        "toei_asakusa", "toei_mita", "toei_shinjuku", "toei_oedo",
        "toei_arakawa", "toei_toneri",
        "keio_5000", "keio_8000", "keio_9000", "keio_inokashira",
        "odakyu_5000", "odakyu_romancecar",
        "seibu_40000", "seibu_laview", "seibu_chichibu", "seibu_yamaguchi",
        "tobu_skytree", "tobu_tojo", "tobu_noda", "tobu_10000", "tobu_8000", "tobu_spacia",
        "tokyu_toyoko", "tokyu_denentoshi", "tokyu_meguro", "tokyu_oimachi", "tokyu_ikegami",
        "keikyu_2100", "keikyu_1000",
        "keisei_3000", "keisei_skyliner", "keisei_skyaccess", "hokuso_7500",
        "sotetsu_12000", "sotetsu_20000",
        "tx_2000", "kantetsu_joso", "kantetsu_ryugasaki", "kashima_rinkai",
        "hitachinaka_minato", "rinkai_70000", "yurikamome_7500",
        "tokyo_monorail", "tama_monorail", "toyo_rapid"
    )

    fun resolveIconKey(leg: RouteLeg?): String? {
        if (leg == null || leg.isWalk || leg.lineName == "自転車") return null
        return resolveIconKey(
            lineName = leg.lineName,
            operatorLabel = leg.operatorLabel,
            trainType = leg.trainType,
            headsign = leg.headsign,
            fromName = leg.fromName,
            toName = leg.toName,
            intermediateStops = leg.intermediateStops
        )
    }

    fun resolveIconKey(
        lineName: String,
        operatorLabel: String = "",
        trainType: String = "",
        headsign: String = "",
        fromName: String = "",
        toName: String = "",
        intermediateStops: List<String> = emptyList()
    ): String? {
        val ln = lineName.trim()
        val op = operatorLabel.trim()
        val tt = trainType.trim()
        val hs = headsign.trim()

        // 路線バスは電車正面アイコン対象外
        if (isBusLeg(ln, op)) return null

        val allStations = buildList {
            add(cleanStation(fromName))
            add(cleanStation(toName))
            intermediateStops.forEach { add(cleanStation(it)) }
        }.filter { it.isNotBlank() }

        val lineLower = ln.lowercase()
        val opLower = op.lowercase()
        val typeLower = tt.lowercase()
        val combined = "$lineLower $opLower $typeLower"

        // ── 1. 特急・有料ライナー種別（最優先で正確な形式を選択） ──
        if (lineLower.contains("サンライズ") || typeLower.contains("サンライズ")) {
            return "sunrise_285"
        }
        if (lineLower.contains("ホームライナー") || typeLower.contains("ホームライナー") ||
            lineLower.contains("ふじかわ") || typeLower.contains("ふじかわ") ||
            (lineLower.contains("身延") && (lineLower.contains("特急") || typeLower.contains("特急"))) ||
            lineLower.contains("伊那路") || typeLower.contains("伊那路")
        ) {
            return "jr_central_373"
        }
        if (lineLower.contains("ふじさん") || typeLower.contains("ふじさん") ||
            (lineLower.contains("御殿場") && (lineLower.contains("特急") || typeLower.contains("特急")))
        ) {
            return "odakyu_romancecar"
        }
        if ((lineLower.contains("中央") && (lineLower.contains("特急") || typeLower.contains("特急"))) ||
            (lineLower.contains("富士急") && (lineLower.contains("特急") || typeLower.contains("特急"))) ||
            typeLower.contains("あずさ") || typeLower.contains("かいじ") || typeLower.contains("富士回遊") ||
            lineLower.contains("あずさ") || lineLower.contains("かいじ") || lineLower.contains("富士回遊")
        ) {
            return "chuo_e353"
        }
        if (!lineLower.contains("ひたちなか") && (
                (lineLower.contains("常磐") && (lineLower.contains("特急") || typeLower.contains("特急"))) ||
                typeLower.contains("ひたち") || typeLower.contains("ときわ") ||
                lineLower.contains("ひたち") || lineLower.contains("ときわ")
            )
        ) {
            return "joban_e657"
        }
        if (typeLower.contains("ロマンスカー") || lineLower.contains("ロマンスカー") ||
            typeLower.contains("はこね") || typeLower.contains("えのしま") ||
            typeLower.contains("モーニングウェイ") || typeLower.contains("ホームウェイ") ||
            ((lineLower.contains("小田急") || opLower.contains("小田急")) && typeLower.contains("特急"))
        ) {
            return "odakyu_romancecar"
        }
        if (typeLower.contains("ラビュー") || typeLower.contains("laview") ||
            typeLower.contains("ちちぶ") || typeLower.contains("むさし") ||
            ((lineLower.contains("西武") || opLower.contains("西武")) && typeLower.contains("特急"))
        ) {
            return "seibu_laview"
        }
        if (typeLower.contains("スペーシア") || typeLower.contains("リバティ") ||
            typeLower.contains("けごん") || typeLower.contains("きぬ") || typeLower.contains("りょうもう") ||
            ((lineLower.contains("東武") || opLower.contains("東武")) && typeLower.contains("特急"))
        ) {
            return "tobu_spacia"
        }
        if (typeLower.contains("スカイライナー") || lineLower.contains("スカイライナー") ||
            typeLower.contains("モーニングライナー") || typeLower.contains("イブニングライナー")
        ) {
            return "keisei_skyliner"
        }
        if (typeLower.contains("京王ライナー") || typeLower.contains("mt.takao")) {
            return "keio_5000"
        }

        // ── 2. 新交通・モノレール・茨城/関東ローカル鉄道 ──
        if (lineLower.contains("つくばエクスプレス") || opLower.contains("首都圏新都市") || lineLower.contains("tx")) {
            return "tx_2000"
        }
        if (lineLower.contains("竜ヶ崎") || lineLower.contains("竜ケ崎")) {
            return "kantetsu_ryugasaki"
        }
        if (lineLower.contains("常総") || opLower.contains("関東鉄道") || lineLower.contains("関東鉄道")) {
            return "kantetsu_joso"
        }
        if (lineLower.contains("大洗鹿島") || lineLower.contains("鹿島臨海") || opLower.contains("鹿島臨海")) {
            return "kashima_rinkai"
        }
        if (lineLower.contains("湊線") || lineLower.contains("ひたちなか") || opLower.contains("ひたちなか")) {
            return "hitachinaka_minato"
        }
        if (lineLower.contains("りんかい") || opLower.contains("東京臨海高速")) {
            return "rinkai_70000"
        }
        if (lineLower.contains("ゆりかもめ") || opLower.contains("ゆりかもめ")) {
            return "yurikamome_7500"
        }
        if (lineLower.contains("東京モノレール") || opLower.contains("東京モノレール")) {
            return "tokyo_monorail"
        }
        if (lineLower.contains("多摩モノレール") || lineLower.contains("多摩都市モノレール") || opLower.contains("多摩都市モノレール")) {
            return "tama_monorail"
        }
        if (lineLower.contains("東葉高速") || opLower.contains("東葉高速")) {
            return "toyo_rapid"
        }

        // ── 3. 東京メトロ ──
        if (lineLower.contains("銀座")) return "metro_ginza"
        if (lineLower.contains("丸ノ内") || lineLower.contains("丸の内")) return "metro_marunouchi"
        if (lineLower.contains("日比谷")) return "metro_hibiya"
        if (lineLower.contains("東西")) return "metro_tozai"
        if (lineLower.contains("千代田")) return "metro_chiyoda"
        if (lineLower.contains("有楽町") || lineLower.contains("副都心")) return "metro_yurakucho"
        if (lineLower.contains("半蔵門")) return "metro_hanzomon"
        if (lineLower.contains("南北")) return "metro_namboku"

        // ── 4. 都営交通 ──
        if (lineLower.contains("浅草")) return "toei_asakusa"
        if (lineLower.contains("三田")) return "toei_mita"
        if (lineLower.contains("大江戸")) return "toei_oedo"
        if (lineLower.contains("荒川") || lineLower.contains("都電") || lineLower.contains("さくらトラム")) return "toei_arakawa"
        if (lineLower.contains("舎人")) return "toei_toneri"
        if (lineLower.contains("都営新宿") || (lineLower.contains("新宿線") && (opLower.contains("都営") || opLower.contains("東京都交通局")))) {
            return "toei_shinjuku"
        }

        // ── 5. JR東日本（区間・番台単位で正確に振り分け） ──
        if (lineLower.contains("山手")) return "yamanote"
        if (lineLower.contains("京浜東北") || lineLower.contains("根岸")) return "keihin_tohoku"
        if (lineLower.contains("横浜") && !lineLower.contains("新横浜") && !lineLower.contains("横浜市")) return "yokohama"
        if (lineLower.contains("南武")) return "nambu"
        if (lineLower.contains("武蔵野")) return "musashino"
        if (lineLower.contains("京葉")) return "keiyo"
        if (lineLower.contains("鶴見")) return "tsurumi"
        if (lineLower.contains("水郡") || lineLower.contains("久留里")) return "suigun_e130"
        if (lineLower.contains("日光") && !lineLower.contains("東武") && !opLower.contains("東武")) return "nikko_e131"
        if (lineLower.contains("両毛") || lineLower.contains("吾妻") || lineLower.contains("上越")) return "ryomo_211"
        if (lineLower.contains("鹿島線")) return "boso_e131"

        // 相模線（京王相模原線・相模鉄道・小田急と厳密に区別）
        if (lineLower.contains("相模線") ||
            (lineLower.contains("相模") && !lineLower.contains("相模原") && !lineLower.contains("相模鉄道") && !lineLower.contains("相鉄") &&
                !lineLower.contains("京王") && !lineLower.contains("小田急") &&
                !opLower.contains("京王") && !opLower.contains("相鉄") && !opLower.contains("小田急"))
        ) {
            return "sagami"
        }

        // 総武快速線 / 横須賀線
        if (lineLower.contains("横須賀") || lineLower.contains("総武快速") || lineLower.contains("総武線快速") ||
            (lineLower.contains("総武") && (lineLower.contains("快速") || typeLower.contains("快速")))
        ) {
            return "sobu_yokosuka_rapid"
        }

        // 常磐緩行線 / 快速線 / 中距離線・水戸線
        if (lineLower.contains("常磐") && (lineLower.contains("各駅") || lineLower.contains("緩行") || lineLower.contains("各停"))) {
            return "joban_local_e233"
        }
        if ((lineLower.contains("常磐") && lineLower.contains("快速")) ||
            (lineLower.contains("成田") && (lineLower.contains("我孫子") || allStations.any { it in NARITA_ABIKO_STATIONS }))
        ) {
            return "joban_rapid_e231"
        }
        if (lineLower.contains("常磐") || lineLower.contains("水戸線")) {
            return "joban_e531"
        }

        // 房総各線（総武本線・内房・外房・成田・東金）
        if (lineLower.contains("総武本線") || lineLower.contains("内房") ||
            lineLower.contains("外房") || lineLower.contains("成田") || lineLower.contains("東金")
        ) {
            return "boso_209"
        }

        // 中央・総武各駅停車
        if (lineLower.contains("総武")) return "chuo_sobu_local"

        // 中央本線（高尾以西普通 211系） vs 中央線快速・青梅線・五日市線（E233-0）
        if (lineLower.contains("中央本線")) return "chuo_main_211"
        if (lineLower.contains("中央") || lineLower.contains("青梅") || lineLower.contains("五日市")) return "chuo_rapid"

        // 川越線（西側: E231-3000 / 東側: E233-7000）
        if (lineLower.contains("川越")) {
            val isWest = lineLower.contains("高麗") ||
                allStations.any { it in KAWAGOE_WEST_STATIONS } ||
                hs.contains("高麗川") || hs.contains("八王子")
            val isEast = lineLower.contains("埼京") ||
                allStations.any { it in KAWAGOE_EAST_STATIONS || it == "大宮" }
            return if (isWest && !isEast) "hachiko_south" else "saikyo_kawagoe"
        }
        if (lineLower.contains("埼京")) return "saikyo_kawagoe"

        // 八高線（高麗川以北: HB-E220 / 高麗川以南: E231-3000）
        if (lineLower.contains("八高")) {
            val isNorth = allStations.any { it in HACHIKO_NORTH_STATIONS } ||
                hs.contains("高崎") || hs.contains("寄居") || hs.contains("小川町") || hs.contains("児玉")
            return if (isNorth) "hachiko_north" else "hachiko_south"
        }

        // JR東海 御殿場線（2027年〜 315系 4両編成）
        if (lineLower.contains("御殿場")) {
            return "jr_central_315"
        }

        // JR東海 在来線（東海道本線 熱海〜豊橋・身延線・飯田線：313系）
        val isJrCentralByStation = allStations.any { it in JR_CENTRAL_TOKAIDO_ONLY_STATIONS }
        if (opLower.contains("jr東海") || lineLower.contains("jr東海") ||
            lineLower.contains("身延") || lineLower.contains("飯田線") ||
            (lineLower.contains("東海道") && isJrCentralByStation)
        ) {
            return "jr_central_313"
        }

        // 東海道線（JR東日本）・伊東線・宇都宮線・高崎線・上野東京ライン・湘南新宿ライン
        if (lineLower.contains("東海道") || lineLower.contains("伊東") || lineLower.contains("宇都宮") || lineLower.contains("高崎") ||
            lineLower.contains("上野東京") || lineLower.contains("湘南新宿")
        ) {
            return "shonan_tokaido"
        }

        // ── 6. 関東大手私鉄 ──
        // 京王
        if (lineLower.contains("井の頭")) return "keio_inokashira"
        if (lineLower.contains("高尾線") || allStations.any { it in KEIO_TAKAO_STATIONS }) return "keio_8000"
        if (lineLower.contains("相模原線") || lineLower.contains("京王新線")) return "keio_9000"
        if (lineLower.contains("京王") || opLower.contains("京王") ||
            lineLower.contains("競馬場線") || lineLower.contains("動物園線")
        ) {
            return "keio_8000"
        }

        // 小田急
        if (lineLower.contains("小田急") || opLower.contains("小田急") ||
            lineLower.contains("小田原線") || lineLower.contains("江ノ島線") ||
            (lineLower.contains("多摩線") && !lineLower.contains("西武"))
        ) {
            return "odakyu_5000"
        }

        // 西武
        if (lineLower.contains("山口線") || lineLower.contains("レオライナー")) return "seibu_yamaguchi"
        if (lineLower.contains("秩父") || allStations.any { it in SEIBU_CHICHIBU_STATIONS }) return "seibu_chichibu"
        if (lineLower.contains("西武") || opLower.contains("西武") ||
            (lineLower.contains("新宿線") && !lineLower.contains("都営") && !lineLower.contains("湘南")) ||
            lineLower.contains("池袋線") || lineLower.contains("拝島線") ||
            lineLower.contains("国分寺線") || lineLower.contains("多摩湖線") ||
            lineLower.contains("狭山線") || lineLower.contains("豊島線")
        ) {
            return "seibu_40000"
        }

        // 東武
        if (lineLower.contains("越生") ||
            ((lineLower.contains("東武") || opLower.contains("東武")) && allStations.any { it in TOBU_OGOSE_STATIONS }) ||
            (lineLower.contains("東上") && allStations.any { it in TOBU_TOJO_TERMINAL_STATIONS })
        ) {
            return "tobu_8000"
        }
        if (lineLower.contains("野田") || lineLower.contains("アーバンパーク")) return "tobu_noda"
        if (lineLower.contains("東上")) return "tobu_tojo"
        if (lineLower.contains("小泉") || lineLower.contains("佐野") || lineLower.contains("桐生")) return "tobu_10000"
        if (lineLower.contains("東武") || opLower.contains("東武") ||
            lineLower.contains("スカイツリー") || lineLower.contains("伊勢崎") || lineLower.contains("日光")
        ) {
            return "tobu_skytree"
        }

        // 東急
        if (lineLower.contains("東横") || lineLower.contains("みなとみらい")) return "tokyu_toyoko"
        if (lineLower.contains("田園都市")) return "tokyu_denentoshi"
        if (lineLower.contains("目黒") || lineLower.contains("東急新横浜")) return "tokyu_meguro"
        if (lineLower.contains("大井町")) return "tokyu_oimachi"
        if (lineLower.contains("池上") || lineLower.contains("東急多摩川")) return "tokyu_ikegami"
        if (lineLower.contains("東急") || opLower.contains("東急")) return "tokyu_toyoko"

        // 京急
        if (lineLower.contains("京急") || opLower.contains("京急") ||
            lineLower.contains("空港線") || lineLower.contains("大師線") ||
            lineLower.contains("久里浜線") || lineLower.contains("逗子線")
        ) {
            return if (typeLower.contains("快特") || typeLower.contains("ウィング")) {
                "keikyu_2100"
            } else {
                "keikyu_1000"
            }
        }

        // 京成・北総
        if (lineLower.contains("北総") || opLower.contains("北総")) return "hokuso_7500"
        if (lineLower.contains("スカイアクセス") || lineLower.contains("成田空港線")) return "keisei_skyaccess"
        if (lineLower.contains("京成") || opLower.contains("京成")) return "keisei_3000"

        // 相鉄
        if (lineLower.contains("相鉄") || opLower.contains("相鉄") || lineLower.contains("いずみ野")) {
            return if (lineLower.contains("東急") || lineLower.contains("新横浜")) {
                "sotetsu_20000"
            } else {
                "sotetsu_12000"
            }
        }

        // 都営新宿線（事業者名なしフォールバック）
        if (lineLower.contains("新宿線")) return "toei_shinjuku"

        // 事業者ラベルからのフォールバック
        if (combined.contains("jr")) return "chuo_rapid"

        return null
    }

    private fun isBusLeg(lineName: String, operatorLabel: String): Boolean {
        val text = "$lineName $operatorLabel"
        return text.contains("バス") ||
            text.contains("系統") ||
            text.contains("コミュニティ") ||
            text.contains("茨城交通") ||
            text.contains("国際興業") ||
            text.contains("関東バス")
    }

    private fun cleanStation(raw: String): String {
        return raw.removeSuffix("駅")
            .substringBefore("(")
            .substringBefore("（")
            .trim()
    }

    /**
     * assets/train_front_icons/$key.png から透明PNGの Bitmap を安全にロード（メモリキャッシュ付き）
     */
    fun loadBitmap(context: Context, key: String): Bitmap? {
        bitmapCache[key]?.let { return it }
        return try {
            context.assets.open("train_front_icons/$key.png").use { stream ->
                val bmp = BitmapFactory.decodeStream(stream)
                if (bmp != null) {
                    bitmapCache[key] = bmp
                }
                bmp
            }
        } catch (_: Exception) {
            null
        }
    }
}
