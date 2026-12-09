package com.example.offlinetransitmap

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Wikipedia等から収録した電車の実写写真による透かし背景
 * バスは透かしを適用せず元のシンプルな表示に戻す
 */
object TrainPhotoResolver {

    private val bitmapCache = ConcurrentHashMap<String, Bitmap>()
    private val imageBitmapCache = LruCache<String, ImageBitmap>(12)

    // 八高北線（高麗川以北）の駅名
    private val HACHIKO_NORTH_STATIONS = setOf(
        "毛呂", "越生", "明覚", "小川町", "竹沢", "折原", "寄居",
        "用土", "松久", "児玉", "丹荘", "群馬藤岡", "北藤岡", "倉賀野", "高崎"
    )

    // 川越線西側（高麗川～川越間）の中間駅
    private val KAWAGOE_WEST_STATIONS = setOf(
        "西川越", "的場", "笠幡", "武蔵高萩"
    )

    // 川越線東側（大宮～川越間）の中間駅
    private val KAWAGOE_EAST_STATIONS = setOf(
        "日進", "西大宮", "指扇", "南古谷"
    )

    // 東武越生線の駅名
    private val TOBU_OGOSE_STATIONS = setOf(
        "坂戸", "一本松", "西大家", "川角", "武州長瀬", "東毛呂", "武州唐沢", "越生"
    )

    // 東武東上線末端（小川町〜寄居間）の駅名
    private val TOBU_TOJO_TERMINAL_STATIONS = setOf(
        "東武竹沢", "男衾", "鉢形", "玉淀", "寄居"
    )

    // 京王高尾線の単独駅名
    private val KEIO_TAKAO_STATIONS = setOf(
        "京王片倉", "山田", "めじろ台", "狭間", "高尾山口"
    )

    // 相模線の駅名
    private val SAGAMI_STATIONS = setOf(
        "茅ケ崎", "茅ヶ崎", "北茅ケ崎", "北茅ヶ崎", "香川", "寒川", "宮山", "倉見",
        "門沢橋", "社家", "厚木", "海老名", "入谷", "相武台下", "下溝", "原当麻",
        "番田", "上溝", "南橋本", "橋本"
    )

    // 西武秩父線の単独駅名
    private val SEIBU_CHICHIBU_STATIONS = setOf(
        "東吾野", "吾野", "西吾野", "正丸", "芦ヶ久保", "横瀬", "西武秩父"
    )

    // 東武小泉線・佐野線・桐生線の主要駅名
    private val TOBU_BRANCH_STATIONS = setOf(
        "館林", "渡瀬", "田島", "佐野", "堀米", "吉水", "田沼", "多田", "葛生",
        "成島", "本中野", "篠塚", "十王", "西小泉", "竜舞", "太田",
        "三枚橋", "治良門橋", "藪塚", "阿左美", "新桐生", "相老", "赤城"
    )

    // JR東海 東海道本線（函南 CA01 〜 豊橋 CA42）の駅名
    private val JR_CENTRAL_TOKAIDO_STATIONS = setOf(
        "函南", "三島", "沼津", "片浜", "原", "東田子の浦", "吉原", "富士", "富士川",
        "新蒲原", "蒲原", "由比", "興津", "清水", "草薙", "東静岡", "静岡", "安倍川",
        "用宗", "焼津", "西焼津", "藤枝", "六合", "島田", "金谷", "菊川", "掛川",
        "愛野", "袋井", "御厨", "磐田", "豊田町", "天竜川", "浜松", "高塚", "舞阪",
        "弁天島", "新居町", "鷲津", "新所原", "二川", "豊橋"
    )

    // JR伊東線の単独駅名
    private val ITO_LINE_STATIONS = setOf(
        "来宮", "伊豆多賀", "網代", "宇佐美", "伊東"
    )

    /**
     * 駅名、路線情報から代表電車のフォトキーを解決
     * バス停・バス路線の場合は null を返し、透かし背景を適用しない（元の表示に戻す）
     */
    fun resolvePhotoKey(
        stationName: String,
        railLines: List<StationLine>,
        selectedLine: String?,
        departures: List<Departure>,
        selectedDeparture: Departure? = null
    ): String? {
        val cleanSt = stationName.removeSuffix("駅").substringBefore("(").substringBefore("（").trim()

        if (selectedDeparture != null && !selectedDeparture.isBus) {
            val depLine = selectedDeparture.lineName
            val depType = selectedDeparture.trainType
            val depOp = selectedDeparture.operatorLabel
            val depHead = selectedDeparture.headsign.removeSuffix("行").removeSuffix("ゆき").trim()
            // 寝台特急サンライズ出雲・瀬戸: 285系
            if (depLine.contains("サンライズ") || depType.contains("サンライズ") || depType.contains("寝台")) {
                return "sunrise_285"
            }
            // 御殿場線 特急ふじさん（小田急60000形 MSE 6両編成）および小田急ロマンスカー
            if (depLine.contains("ふじさん") || depType.contains("ふじさん") ||
                (depLine.contains("御殿場") && (depLine.contains("特急") || depType.contains("特急"))) ||
                depType.contains("ロマンスカー") || depLine.contains("ロマンスカー") ||
                depType.contains("はこね") || depType.contains("えのしま") ||
                ((depLine.contains("小田急") || depOp.contains("小田急")) && depType.contains("特急"))
            ) {
                return "odakyu_mse"
            }
            // JR東海 御殿場線（2027年〜 315系 4両編成）
            if (depLine.contains("御殿場")) {
                return "jr_central_315"
            }
            // 特急踊り子（熱海・三島〜修善寺・伊豆急下田方面）: E257系2000/2500番台
            if (depLine.contains("踊り子") || depType.contains("踊り子") ||
                (depLine.contains("駿豆") && depType.contains("特急")) ||
                (depLine.contains("伊豆急") && depType.contains("特急")) ||
                (depLine == "東海道本線" && depType.contains("特急") && depHead in setOf("修善寺", "東京") && cleanSt in setOf("熱海", "三島", "函南"))
            ) {
                return "odoriko_e257"
            }
            // 伊豆急行線・JR伊東線: 伊豆急8000系
            if (depLine.contains("伊東") || depLine.contains("伊豆急")) {
                return "ito_line"
            }
            // 伊豆箱根鉄道 駿豆線: 3000系
            if (depLine.contains("駿豆")) {
                return "izuhakone_sunzu"
            }
            // 伊豆箱根鉄道 大雄山線: 5000系
            if (depLine.contains("大雄山")) {
                return "izuhakone_daiyuzan"
            }
            // 静岡鉄道 静岡清水線: A3000形
            if (depLine.contains("静岡清水") || depLine.contains("静岡鉄道") || depOp.contains("静岡鉄道")) {
                return "shizutetsu_a3000"
            }
            // 岳南電車 岳南線: 7000形
            if (depLine.contains("岳南") || depOp.contains("岳南")) {
                return "gakunan_7000"
            }
            // 大井川鐵道 大井川本線: 16000系/21000系
            if (depLine.contains("大井川") || depOp.contains("大井川")) {
                return "oigawa_railway"
            }
            // 天竜浜名湖鉄道: TH2100形
            if (depLine.contains("天竜浜名湖") || depOp.contains("天竜浜名湖")) {
                return "tenhama_th2100"
            }
            // 遠州鉄道: 2000形
            if (depLine.contains("遠州鉄道") || depOp.contains("遠州鉄道")) {
                return "entetsu_2000"
            }
            // 富士急行線: 特急富士回遊はE353系、普通等は富士急6000系
            if (depLine.contains("富士急") || depOp.contains("富士急")) {
                return if (depType.contains("特急") || depLine.contains("特急") || depType.contains("富士回遊")) {
                    "chuo_e353"
                } else {
                    "fujikyu_6000"
                }
            }
            // 小田急箱根（箱根登山電車）: 3000形アレグラ
            if (depLine.contains("箱根登山") || depOp.contains("小田急箱根") || depOp.contains("箱根登山")) {
                return "hakone_tozan"
            }
            // JR東海 373系（東海道本線・身延線 特急ふじかわ・ホームライナー）
            if (depLine.contains("ホームライナー") || depType.contains("ホームライナー") ||
                depLine.contains("ふじかわ") || depType.contains("ふじかわ") ||
                (depLine.contains("身延") && depType.contains("特急")) ||
                (depLine == "東海道本線" && depType.contains("特急"))
            ) {
                return "jr_central_373"
            }
            // JR東海 313系（身延線普通・東海道本線 熱海〜豊橋）
            if (depLine.contains("身延") || depLine == "東海道本線" ||
                (depLine.contains("東海道") && (depOp.contains("JR東海") || depOp.contains("東海") || cleanSt in JR_CENTRAL_TOKAIDO_STATIONS))
            ) {
                return "jr_central_313"
            }
            if ((depLine.contains("中央") && depLine.contains("特急")) ||
                depType.contains("あずさ") || depType.contains("かいじ") || depType.contains("富士回遊")
            ) {
                return "chuo_e353"
            }
            if (depLine.contains("中央本線")) {
                return "chuo_main_211"
            }
            if (depLine.contains("京急") || depType.contains("ウィング")) {
                return "keikyu"
            }
            if (depLine.contains("高尾線")) {
                return "keio_takao"
            }
            if (depLine.contains("山口線") || depLine.contains("レオライナー")) {
                return "seibu_yamaguchi"
            }
            if (depLine.contains("秩父")) {
                return "seibu_chichibu"
            }
            if (depLine.contains("南北線")) {
                return "metro_nanboku"
            }
            if (depLine.contains("相鉄")) {
                return "sotetsu_jr"
            }
            if (depLine.contains("相模線") ||
                (depLine.contains("相模") && !depLine.contains("相模原") && !depLine.contains("京王") && !depLine.contains("小田急") && !depLine.contains("相鉄") && !depLine.contains("相模鉄道"))
            ) {
                return "sagami_e131"
            }
            if ((depLine.contains("常磐") && depLine.contains("特急")) ||
                depType.contains("ひたち") || depType.contains("ときわ")
            ) {
                return "joban_e657"
            }
            if (depLine.contains("水郡")) {
                return "suigun_kiha_e130"
            }
            if (depLine.contains("つくばエクスプレス")) {
                return "tx_2000"
            }
            if (depLine.contains("常総") || depLine.contains("竜ヶ崎") || depLine.contains("関東鉄道")) {
                return "kantetsu_joso"
            }
            if (depLine.contains("大洗鹿島") || depLine.contains("鹿島臨海")) {
                return "kashima_rinkai"
            }
            if (depLine.contains("湊線") || depLine.contains("ひたちなか")) {
                return "hitachinaka_minato"
            }
            if (depLine.contains("水戸線")) {
                return "joban_e531"
            }
            if (depLine.contains("鹿島線")) {
                return "sagami_e131"
            }
        }

        val targetLine = selectedDeparture?.lineName
            ?: selectedLine
            ?: railLines.firstOrNull()?.name
            ?: departures.firstOrNull()?.lineName
            ?: ""

        // バス停または路線バスの場合は透かしなし（null）
        val isBus = targetLine.contains("系統") ||
                targetLine.contains("バス") ||
                (railLines.isEmpty() && departures.isNotEmpty() && departures.all { it.isBus })
        if (isBus) {
            return null
        }

        val lineLower = targetLine.lowercase()
        val stationLower = cleanSt.lowercase()

        val isExplicitJrSagamiLine: (String) -> Boolean = { raw ->
            val low = raw.lowercase()
            low.contains("相模線") || (
                low.contains("相模") && !low.contains("相模原") &&
                    !low.contains("京王") && !low.contains("小田急") &&
                    !low.contains("相鉄") && !low.contains("相模鉄道")
                )
        }

        return when {
            // JR 相模線: E131系500番台（京王相模原線や橋本駅での京王便を絶対に誤判定しない）
            isExplicitJrSagamiLine(lineLower) ||
                    (cleanSt in SAGAMI_STATIONS && lineLower.isBlank() && departures.any { isExplicitJrSagamiLine(it.lineName) }) ||
                    (cleanSt in SAGAMI_STATIONS && cleanSt !in setOf("茅ケ崎", "茅ヶ崎", "海老名", "厚木", "橋本")) -> "sagami_e131"

            // 相鉄・JR直通線 / 相鉄各線: 相鉄12000系
            lineLower.contains("相鉄") || cleanSt == "羽沢横浜国大" -> "sotetsu_jr"

            // 京王高尾線: 京王8000系
            lineLower.contains("高尾線") ||
                    (KEIO_TAKAO_STATIONS.contains(cleanSt) && (lineLower.isBlank() || lineLower.contains("京王") || lineLower.contains("高尾"))) -> "keio_takao"

            // 西武山口線（レオライナー）: 西武8500系
            lineLower.contains("山口線") || lineLower.contains("レオライナー") || cleanSt == "西武園ゆうえんち" -> "seibu_yamaguchi"

            // 西武秩父線: 西武4000系
            lineLower.contains("秩父") || SEIBU_CHICHIBU_STATIONS.contains(cleanSt) -> "seibu_chichibu"

            // 東京メトロ南北線: 東京メトロ9000系
            lineLower.contains("南北") -> "metro_nanboku"

            // 横浜線: E233系6000番台
            lineLower.contains("横浜") -> "yokohama"

            // 南武線: E233系8000番台
            lineLower.contains("南武") -> "nambu"

            // 総武快速線 / 横須賀線: E235系1000番台
            lineLower.contains("総武快速") || lineLower.contains("総武線快速") ||
                    (lineLower.contains("総武") && lineLower.contains("快速")) ||
                    lineLower.contains("横須賀") -> "sobu_rapid"

            // 総武本線 / 房総各線 (内房線・外房線・成田線本線・東金線): 209系2000番台
            lineLower.contains("総武本線") || lineLower.contains("内房") ||
                    lineLower.contains("外房") || lineLower.contains("成田") ||
                    lineLower.contains("東金") -> "boso_209"

            // 総武緩行線 (中央・総武各駅停車): E231系500番台
            lineLower.contains("総武") -> "sobu"

            // 京葉線: E233系5000番台
            lineLower.contains("京葉") -> "keiyo"

            // 常磐緩行線 (各駅停車): E233系2000番台
            lineLower.contains("常磐") && (lineLower.contains("各駅") || lineLower.contains("緩行") || lineLower.contains("各停")) -> "joban_local"

            // 常磐快速線 / 成田線我孫子支線: E231系0番台 (緑快速)
            (lineLower.contains("常磐") && lineLower.contains("快速")) ||
                    (lineLower.contains("成田") && (
                            lineLower.contains("我孫子") || stationLower.contains("我孫子") ||
                            stationLower.contains("東我孫子") || stationLower.contains("湖北") ||
                            stationLower.contains("新木") || stationLower.contains("布佐") ||
                            stationLower.contains("木下") || stationLower.contains("小林") ||
                            stationLower.contains("安食") || stationLower.contains("下総松崎")
                    )) -> "joban_rapid_e231"

            // 常磐線特急（ひたち・ときわ）: E657系
            (lineLower.contains("常磐") && lineLower.contains("特急")) ||
                    lineLower.contains("ひたち") || lineLower.contains("ときわ") -> "joban_e657"

            // 常磐線 (中距離・本線) / 水戸線: E531系
            lineLower.contains("常磐") || lineLower.contains("水戸線") -> "joban_e531"

            // JR 水郡線: キハE130系
            lineLower.contains("水郡") -> "suigun_kiha_e130"

            // 関東鉄道常総線・竜ヶ崎線: キハ2400形・5000形
            lineLower.contains("常総") || lineLower.contains("竜ヶ崎") || lineLower.contains("関東鉄道") -> "kantetsu_joso"

            // 鹿島臨海鉄道大洗鹿島線: 6000形・8000形
            lineLower.contains("大洗鹿島") || lineLower.contains("鹿島臨海") -> "kashima_rinkai"

            // ひたちなか海浜鉄道湊線: キハ3710形
            lineLower.contains("湊線") || lineLower.contains("ひたちなか") -> "hitachinaka_minato"

            // 鹿島線: E131系0番台
            lineLower.contains("鹿島線") -> "sagami_e131"

            // つくばエクスプレス: TX-2000系
            lineLower.contains("つくばエクスプレス") -> "tx_2000"

            // 川越線（西側: 高麗川〜川越）: 八高南線と同じく E231系3000番台
            lineLower.contains("川越-高麗") || lineLower.contains("高麗川-川越") ||
                    (lineLower.contains("川越") && !lineLower.contains("埼京") && KAWAGOE_WEST_STATIONS.contains(cleanSt)) ||
                    (lineLower.contains("川越") && !lineLower.contains("埼京") && cleanSt == "川越" &&
                            departures.any { it.headsign.contains("高麗川") || it.headsign.contains("八王子") }) ||
                    (lineLower.contains("川越") && !lineLower.contains("埼京") && cleanSt == "高麗川" &&
                            !departures.any { it.headsign.contains("高崎") }) -> "hachiko"

            // 埼京線 / 川越線（東側: 川越〜大宮）: E233系7000番台
            lineLower.contains("埼京") ||
                    (lineLower.contains("川越") && (
                            KAWAGOE_EAST_STATIONS.contains(cleanSt) ||
                            cleanSt == "大宮" ||
                            (cleanSt == "川越" && !departures.any { it.headsign.contains("高麗川") || it.headsign.contains("八王子") })
                    )) -> "saikyo_e233_7000"

            // 八高線（高麗川以北）: HB-E220系
            lineLower.contains("八高") && (
                    HACHIKO_NORTH_STATIONS.contains(cleanSt) ||
                    departures.any { dep ->
                        val h = dep.headsign
                        h.contains("高崎") || h.contains("寄居") || h.contains("小川町") || h.contains("児玉")
                    }
            ) -> "hachiko_hbe220"

            // 八高線（高麗川以南）: E231系3000番台
            lineLower.contains("八高") -> "hachiko"

            // 武蔵野線: E231系0番台 (武蔵野線向け)
            lineLower.contains("武蔵野") -> "musashino"

            // JR 中央線特急・中央本線特急（あずさ・かいじ・富士回遊）: E353系
            (lineLower.contains("中央") && lineLower.contains("特急")) ||
                    lineLower.contains("あずさ") || lineLower.contains("かいじ") || lineLower.contains("富士回遊") -> "chuo_e353"

            // JR 中央本線（高尾〜大月〜甲府 普通列車等）: 211系長野色
            lineLower.contains("中央本線") -> "chuo_main_211"

            // JR 中央線（快速）・青梅線・五日市線: E233系0番台
            lineLower.contains("中央") || lineLower.contains("青梅") || lineLower.contains("五日市") -> "chuo"

            // JR 山手線: E235系0番台
            lineLower.contains("山手") -> "yamanote"

            // JR 京浜東北線・根岸線: E233系1000番台
            lineLower.contains("京浜東北") || lineLower.contains("根岸") -> "keihin_tohoku"

            // 寝台特急サンライズ出雲・瀬戸: 285系
            lineLower.contains("サンライズ") || lineLower.contains("寝台") -> "sunrise_285"

            // 御殿場線 特急ふじさん（小田急60000形 MSE 6両編成）
            lineLower.contains("ふじさん") ||
                    (lineLower.contains("御殿場") && lineLower.contains("特急")) -> "odakyu_mse"

            // JR東海 御殿場線（2027年〜 315系 4両編成）
            lineLower.contains("御殿場") -> "jr_central_315"

            // 特急踊り子: E257系2000番台
            lineLower.contains("踊り子") -> "odoriko_e257"

            // 伊豆急行線・JR伊東線: 伊豆急8000系
            lineLower.contains("伊東") || lineLower.contains("伊豆急") || cleanSt in ITO_LINE_STATIONS -> "ito_line"

            // 伊豆箱根鉄道 駿豆線: 3000系
            lineLower.contains("駿豆") -> "izuhakone_sunzu"

            // 伊豆箱根鉄道 大雄山線: 5000系
            lineLower.contains("大雄山") -> "izuhakone_daiyuzan"

            // 静岡鉄道 静岡清水線: A3000形
            lineLower.contains("静岡清水") || lineLower.contains("静岡鉄道") -> "shizutetsu_a3000"

            // 岳南電車 岳南線: 7000形
            lineLower.contains("岳南") -> "gakunan_7000"

            // 大井川鐵道 大井川本線: 16000系/21000系
            lineLower.contains("大井川") -> "oigawa_railway"

            // 天竜浜名湖鉄道: TH2100形
            lineLower.contains("天竜浜名湖") -> "tenhama_th2100"

            // 遠州鉄道: 2000形
            lineLower.contains("遠州鉄道") -> "entetsu_2000"

            // 富士急行線: 6000系（特急はE353系）
            lineLower.contains("富士急") && lineLower.contains("特急") -> "chuo_e353"
            lineLower.contains("富士急") -> "fujikyu_6000"

            // 小田急箱根（箱根登山電車）: 3000形アレグラ
            lineLower.contains("箱根登山") -> "hakone_tozan"

            // JR東海 373系: 特急ふじかわ・ホームライナー
            lineLower.contains("ホームライナー") || lineLower.contains("ふじかわ") -> "jr_central_373"

            // JR東海 313系: 身延線普通・東海道本線（熱海〜豊橋）
            lineLower.contains("身延") || lineLower == "東海道本線" ||
                    (lineLower.contains("東海道") && (
                            cleanSt in JR_CENTRAL_TOKAIDO_STATIONS ||
                                    departures.any { it.operatorLabel.contains("JR東海") && (selectedLine == null || it.lineName == selectedLine) }
                    )) -> "jr_central_313"

            // JR 湘南新宿ライン・上野東京ライン・東海道線・高崎線・宇都宮線: 湘南色等
            lineLower.contains("湘南新宿") || lineLower.contains("上野東京") ||
                    lineLower.contains("東海道") || lineLower.contains("高崎") ||
                    lineLower.contains("宇都宮") -> "shonan"

            // 東急東横線・みなとみらい線: 東急5050系
            lineLower.contains("東横") || lineLower.contains("みなとみらい") -> "tokyu_toyoko"

            // 東急田園都市線・大井町線・目黒線・新横浜線: 東急2020系
            lineLower.contains("田園都市") || lineLower.contains("大井町") ||
                    lineLower.contains("目黒") || lineLower.contains("新横浜") -> "tokyu_denentoshi"

            // 東急池上線・多摩川線: 東急7000系
            lineLower.contains("池上") || lineLower.contains("東急多摩川") -> "tokyu_ikegami"

            // 京急線各線（京急本線・空港線・大師線・久里浜線・逗子線）: 京急2100形・1000形
            lineLower.contains("京急") || lineLower.contains("空港線") ||
                    lineLower.contains("大師線") || lineLower.contains("久里浜線") ||
                    lineLower.contains("逗子線") -> "keikyu"

            // 京王線・京王新線・相模原線・競馬場線・動物園線: 京王5000系
            (lineLower.contains("京王") && !lineLower.contains("井の頭")) ||
                    lineLower.contains("相模原線") || lineLower.contains("競馬場線") ||
                    lineLower.contains("動物園線") -> "keio_line"

            // 京王井の頭線: 京王1000系
            lineLower.contains("井の頭") -> "keio_inokashira"

            // 小田急線各線: 小田急5000形
            lineLower.contains("小田急") || lineLower.contains("小田原") ||
                    lineLower.contains("江ノ島") || (lineLower.contains("多摩線") && !lineLower.contains("西武")) -> "odakyu"

            // 西武線各線（池袋線・新宿線・拝島線・国分寺線・多摩湖線・多摩川線・狭山線・西武園線・豊島線・西武有楽町線）: 西武40000系
            lineLower.contains("西武") ||
                    (lineLower.contains("新宿") && lineLower.contains("線") && !lineLower.contains("都営") && !lineLower.contains("湘南")) ||
                    lineLower.contains("拝島") || lineLower.contains("国分寺") ||
                    lineLower.contains("多摩湖") || lineLower.contains("多摩川線") ||
                    lineLower.contains("狭山線") || lineLower.contains("豊島線") ||
                    (lineLower.contains("池袋") && lineLower.contains("線")) -> "seibu"

            // 東武越生線・東上線末端（小川町〜寄居間）: 東武8000系
            lineLower.contains("越生") ||
                    (lineLower.contains("東武") && TOBU_OGOSE_STATIONS.contains(cleanSt) && cleanSt != "坂戸") ||
                    (lineLower.contains("東上") && TOBU_TOJO_TERMINAL_STATIONS.contains(cleanSt)) -> "tobu_8000"

            // 東武小泉線・佐野線・桐生線など: 東武10000系
            lineLower.contains("小泉") || lineLower.contains("佐野") || lineLower.contains("桐生") ||
                    (lineLower.contains("東武") && TOBU_BRANCH_STATIONS.contains(cleanSt)) -> "tobu_10000"

            // 東武線本線系（スカイツリーライン・伊勢崎線・日光線・東上線等）: 東武70000系
            lineLower.contains("東武") || lineLower.contains("スカイツリー") ||
                    lineLower.contains("伊勢崎") || lineLower.contains("日光") ||
                    lineLower.contains("東上") -> "tobu"

            // 東京メトロ丸ノ内線: 2000系
            lineLower.contains("丸ノ内") || lineLower.contains("丸の内") -> "metro_marunouchi"

            // 東京メトロ銀座線: 1000系
            lineLower.contains("銀座") -> "metro_ginza"

            // 東京メトロ日比谷線: 13000系
            lineLower.contains("日比谷") -> "metro_hibiya"

            // 東京メトロ東西線: 15000系
            lineLower.contains("東西") -> "metro_tozai"

            // 東京メトロ千代田線: 16000系
            lineLower.contains("千代田") -> "metro_chiyoda"

            // 東京メトロ有楽町線・副都心線: 17000系
            lineLower.contains("有楽町") || lineLower.contains("副都心") -> "metro_yurakucho"

            // 東京メトロ半蔵門線: 18000系
            lineLower.contains("半蔵門") -> "metro_hanzomon"

            // 都営地下鉄大江戸線: 12-600形
            lineLower.contains("大江戸") -> "toei_oedo"

            // 都営地下鉄浅草線: 5500形
            lineLower.contains("浅草") -> "toei_asakusa"

            // 都営地下鉄三田線: 6500形
            lineLower.contains("三田") -> "toei_mita"

            // 都営地下鉄新宿線: 10-300形
            lineLower.contains("新宿線") || lineLower.contains("都営新宿") -> "toei_shinjuku"

            // 東京さくらトラム（都電荒川線）: 8900形
            lineLower.contains("荒川") || lineLower.contains("都電") || lineLower.contains("さくらトラム") -> "toei_arakawa"

            // 日暮里・舎人ライナー: 330形
            lineLower.contains("舎人") -> "toei_toneri"

            // その他鉄道（単独駅や駅名からマッチング）
            stationLower.contains("駅") || railLines.isNotEmpty() -> "chuo"

            else -> null
        }
    }

    fun getCachedImageBitmap(key: String): ImageBitmap? = synchronized(imageBitmapCache) {
        imageBitmapCache.get(key)
    }

    /**
     * assets/train_photos/$key.jpg から透かし背景向けに最適化した ImageBitmap をロードする。
     * - 最大辺 960px 以下へダウンサンプリング + RGB_565 でデコード負荷と GPU テクスチャメモリを約 1/8 に削減
     * - IO スレッドから安全に呼び出し可能
     */
    fun loadImageBitmap(context: Context, key: String): ImageBitmap? {
        getCachedImageBitmap(key)?.let { return it }
        val bmp = loadBitmap(context, key) ?: return null
        val imageBmp = bmp.asImageBitmap()
        synchronized(imageBitmapCache) {
            imageBitmapCache.put(key, imageBmp)
        }
        return imageBmp
    }

    /**
     * assets/train_photos/$key.jpg から Bitmap を安全にロード（透かし用にダウンサンプリング＋RGB_565）
     */
    fun loadBitmap(context: Context, key: String): Bitmap? {
        bitmapCache[key]?.let { return it }
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.assets.open("train_photos/$key.jpg").use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
            var sampleSize = 1
            while (maxDim > 0 && maxDim / (sampleSize * 2) >= 720) {
                sampleSize *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bmp = context.assets.open("train_photos/$key.jpg").use { stream: InputStream ->
                BitmapFactory.decodeStream(stream, null, decodeOpts)
            }
            if (bmp != null) {
                if (bitmapCache.size >= 16) {
                    bitmapCache.clear()
                }
                bitmapCache[key] = bmp
            }
            bmp
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * 時刻表シートの背景に表示する実写電車の透かし背景。
 * - キャッシュ未ヒット時は IO スレッドで非同期デコードし、UI スレッドのフレーム落ちを防止
 * - Modifier.alpha()（シート全面のオフスクリーン saveLayer）を使わず Image(alpha = 0.18f) で直接描画し、
 *   120Hz スワイプ中の GPU オーバードローを最小化する
 */
@Composable
fun TrainPhotoWatermark(
    photoKey: String?,
    modifier: Modifier = Modifier
) {
    if (photoKey == null) return

    val context = LocalContext.current
    var imageBitmap by remember(photoKey) {
        mutableStateOf(TrainPhotoResolver.getCachedImageBitmap(photoKey))
    }

    LaunchedEffect(photoKey) {
        if (imageBitmap == null) {
            val loaded = withContext(Dispatchers.IO) {
                TrainPhotoResolver.loadImageBitmap(context, photoKey)
            }
            imageBitmap = loaded
        }
    }

    val img = imageBitmap ?: return
    Image(
        bitmap = img,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        alpha = 0.18f,
        modifier = modifier
    )
}
