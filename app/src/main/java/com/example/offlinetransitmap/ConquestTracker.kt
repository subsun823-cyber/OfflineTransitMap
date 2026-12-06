package com.example.offlinetransitmap

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 市区町村マスター（各市区町村を gridCols × gridRows の区画に分割して「市ごとの制覇率％」を算出）
 */
data class ConquestAreaSpec(
    val id: String,
    val name: String,
    val prefecture: String,
    val lat: Double,
    val lon: Double,
    val radiusKm: Double = 5.0,
    val gridCols: Int = 3,
    val gridRows: Int = 3
) {
    val totalSectors: Int get() = gridCols * gridRows
}

data class ConquestStationNode(
    val name: String,
    val lat: Double,
    val lon: Double
)

data class ConquestLineSpec(
    val id: String,
    val name: String,
    val operatorGroup: String,
    val iconKey: String,
    val matchKeywords: List<String>,
    val stations: List<ConquestStationNode> = emptyList()
) {
    /** 駅間（区間）の総数。駅リストが2駅未満の場合は1区間扱い */
    val totalSections: Int get() = (stations.size - 1).coerceAtLeast(1)

    fun sectionLabel(sectionIndex: Int): String {
        if (stations.size < 2) return name
        val i = sectionIndex.coerceIn(0, stations.size - 2)
        return "${stations[i].name}–${stations[i + 1].name}"
    }
}

data class CityConquestProgress(
    val area: ConquestAreaSpec,
    val visitedSectorIndices: Set<Int>,
    val percent: Float
)

data class LineConquestProgress(
    val line: ConquestLineSpec,
    val riddenSectionIndices: Set<Int>,
    val percent: Float
)

data class GpsConquestUpdateResult(
    val newlyConqueredArea: ConquestAreaSpec? = null,
    val newlyConqueredLineSections: List<Pair<ConquestLineSpec, Int>> = emptyList(),
    val newlyVisitedStationName: String? = null
) {
    val hasNewConquest: Boolean
        get() = newlyConqueredArea != null || newlyConqueredLineSections.isNotEmpty() || newlyVisitedStationName != null
}

data class ConquestSummary(
    val riddenLineIds: Set<String>,
    val visitedAreaIds: Set<String>,
    val visitedSectorsByCity: Map<String, Set<Int>>,
    val riddenSectionsByLine: Map<String, Set<Int>>,
    val visitedPlaces: List<String>,
    val linePercent: Float,
    val areaPercent: Float,
    val overallPercent: Float
) {
    fun cityProgress(area: ConquestAreaSpec): CityConquestProgress {
        val sectors = visitedSectorsByCity[area.id].orEmpty()
        val pct = if (area.totalSectors <= 0) 0f else (sectors.size.coerceAtMost(area.totalSectors) * 100f / area.totalSectors)
        return CityConquestProgress(area = area, visitedSectorIndices = sectors, percent = pct)
    }

    fun lineProgress(line: ConquestLineSpec): LineConquestProgress {
        val sections = riddenSectionsByLine[line.id].orEmpty()
        val pct = if (line.totalSections <= 0) 0f else (sections.size.coerceAtMost(line.totalSections) * 100f / line.totalSections)
        return LineConquestProgress(line = line, riddenSectionIndices = sections, percent = pct)
    }
}

object ConquestCatalog {
    /**
     * 関東・茨城の主要66市区町村マスター（市・区ごとの制覇率％対応）
     */
    val AREAS: List<ConquestAreaSpec> = listOf(
        // 東京都 23区・多摩各市
        ConquestAreaSpec("tokyo_chiyoda", "千代田区", "東京都", 35.6940, 139.7536, 2.8, 3, 2),
        ConquestAreaSpec("tokyo_chuo", "中央区", "東京都", 35.6706, 139.7720, 2.8, 3, 2),
        ConquestAreaSpec("tokyo_minato", "港区", "東京都", 35.6581, 139.7514, 3.6, 3, 3),
        ConquestAreaSpec("tokyo_shinjuku", "新宿区", "東京都", 35.6938, 139.7034, 3.4, 3, 3),
        ConquestAreaSpec("tokyo_shibuya", "渋谷区", "東京都", 35.6619, 139.7041, 3.2, 3, 3),
        ConquestAreaSpec("tokyo_toshima", "豊島区", "東京都", 35.7295, 139.7109, 3.0, 3, 2),
        ConquestAreaSpec("tokyo_taito", "台東区", "東京都", 35.7126, 139.7800, 2.8, 3, 2),
        ConquestAreaSpec("tokyo_sumida", "墨田区", "東京都", 35.7107, 139.8015, 3.2, 3, 2),
        ConquestAreaSpec("tokyo_koto", "江東区", "東京都", 35.6728, 139.8174, 4.5, 3, 3),
        ConquestAreaSpec("tokyo_shinagawa", "品川区", "東京都", 35.6092, 139.7302, 3.6, 3, 3),
        ConquestAreaSpec("tokyo_ota", "大田区", "東京都", 35.5613, 139.7160, 5.2, 3, 3),
        ConquestAreaSpec("tokyo_setagaya", "世田谷区", "東京都", 35.6466, 139.6532, 5.0, 3, 3),
        ConquestAreaSpec("tokyo_nakano", "中野区", "東京都", 35.7074, 139.6638, 3.0, 3, 2),
        ConquestAreaSpec("tokyo_suginami", "杉並区", "東京都", 35.6995, 139.6364, 4.0, 3, 3),
        ConquestAreaSpec("tokyo_nerima", "練馬区", "東京都", 35.7356, 139.6517, 4.8, 3, 3),
        ConquestAreaSpec("tokyo_itabashi", "板橋区", "東京都", 35.7512, 139.7092, 4.0, 3, 3),
        ConquestAreaSpec("tokyo_adachi", "足立区", "東京都", 35.7750, 139.8044, 5.0, 3, 3),
        ConquestAreaSpec("tokyo_katsushika", "葛飾区", "東京都", 35.7434, 139.8472, 4.2, 3, 3),
        ConquestAreaSpec("tokyo_edogawa", "江戸川区", "東京都", 35.7066, 139.8683, 4.8, 3, 3),
        ConquestAreaSpec("tokyo_hachioji", "八王子市", "東京都", 35.6580, 139.3230, 8.5, 4, 4),
        ConquestAreaSpec("tokyo_tachikawa", "立川市", "東京都", 35.7020, 139.4140, 4.0, 3, 3),
        ConquestAreaSpec("tokyo_musashino", "武蔵野市", "東京都", 35.7177, 139.5661, 3.0, 3, 2),
        ConquestAreaSpec("tokyo_mitaka", "三鷹市", "東京都", 35.6835, 139.5596, 3.2, 3, 2),
        ConquestAreaSpec("tokyo_fuchu", "府中市", "東京都", 35.6690, 139.4777, 4.2, 3, 3),
        ConquestAreaSpec("tokyo_chofu", "調布市", "東京都", 35.6506, 139.5407, 3.8, 3, 3),
        ConquestAreaSpec("tokyo_machida", "町田市", "東京都", 35.5650, 139.4420, 6.5, 4, 3),
        ConquestAreaSpec("tokyo_hino", "日野市", "東京都", 35.6713, 139.3949, 4.2, 3, 3),
        ConquestAreaSpec("tokyo_tama", "多摩市", "東京都", 35.6369, 139.4463, 3.8, 3, 3),
        ConquestAreaSpec("tokyo_kokubunji", "国分寺市", "東京都", 35.7024, 139.4633, 3.0, 3, 2),
        ConquestAreaSpec("tokyo_akishima", "昭島市", "東京都", 35.7056, 139.3536, 3.4, 3, 2),
        ConquestAreaSpec("tokyo_ome", "青梅市", "東京都", 35.7880, 139.2750, 7.5, 4, 3),
        ConquestAreaSpec("tokyo_akiruno", "あきる野市", "東京都", 35.7290, 139.2940, 6.0, 3, 3),

        // 神奈川県
        ConquestAreaSpec("kanagawa_yokohama", "横浜市", "神奈川県", 35.4658, 139.6223, 10.5, 4, 4),
        ConquestAreaSpec("kanagawa_kawasaki", "川崎市", "神奈川県", 35.5508, 139.6629, 7.5, 4, 3),
        ConquestAreaSpec("kanagawa_sagamihara", "相模原市", "神奈川県", 35.5715, 139.3735, 9.0, 4, 4),
        ConquestAreaSpec("kanagawa_fujisawa", "藤沢市", "神奈川県", 35.3390, 139.4890, 6.0, 3, 3),
        ConquestAreaSpec("kanagawa_kamakura", "鎌倉市", "神奈川県", 35.3192, 139.5467, 4.8, 3, 3),
        ConquestAreaSpec("kanagawa_ebina", "海老名市", "神奈川県", 35.4464, 139.3908, 4.5, 3, 3),
        ConquestAreaSpec("kanagawa_atsugi", "厚木市", "神奈川県", 35.4431, 139.3616, 6.5, 3, 3),
        ConquestAreaSpec("kanagawa_yokosuka", "横須賀市", "神奈川県", 35.2815, 139.6720, 7.5, 3, 3),
        ConquestAreaSpec("kanagawa_odawara", "小田原市", "神奈川県", 35.2646, 139.1522, 7.5, 3, 3),

        // 埼玉県
        ConquestAreaSpec("saitama_city", "さいたま市", "埼玉県", 35.8950, 139.6300, 8.5, 4, 4),
        ConquestAreaSpec("saitama_kawaguchi", "川口市", "埼玉県", 35.8077, 139.7241, 5.2, 3, 3),
        ConquestAreaSpec("saitama_tokorozawa", "所沢市", "埼玉県", 35.7995, 139.4689, 6.0, 3, 3),
        ConquestAreaSpec("saitama_kawagoe", "川越市", "埼玉県", 35.9251, 139.4858, 7.0, 4, 3),
        ConquestAreaSpec("saitama_koshigaya", "越谷市", "埼玉県", 35.8911, 139.7909, 5.5, 3, 3),
        ConquestAreaSpec("saitama_kasukabe", "春日部市", "埼玉県", 35.9752, 139.7524, 5.8, 3, 3),
        ConquestAreaSpec("saitama_kumagaya", "熊谷市", "埼玉県", 36.1473, 139.3886, 8.5, 3, 3),
        ConquestAreaSpec("saitama_chichibu", "秩父市", "埼玉県", 35.9917, 139.0854, 11.0, 3, 3),

        // 千葉県
        ConquestAreaSpec("chiba_city", "千葉市", "千葉県", 35.6130, 140.1130, 9.0, 4, 4),
        ConquestAreaSpec("chiba_funabashi", "船橋市", "千葉県", 35.6947, 139.9826, 6.0, 3, 3),
        ConquestAreaSpec("chiba_ichikawa", "市川市", "千葉県", 35.7219, 139.9311, 5.0, 3, 3),
        ConquestAreaSpec("chiba_urayasu", "浦安市", "千葉県", 35.6532, 139.9019, 3.8, 3, 2),
        ConquestAreaSpec("chiba_matsudo", "松戸市", "千葉県", 35.7877, 139.9031, 5.2, 3, 3),
        ConquestAreaSpec("chiba_kashiwa", "柏市", "千葉県", 35.8676, 139.9757, 6.8, 3, 3),
        ConquestAreaSpec("chiba_narita", "成田市", "千葉県", 35.7767, 140.3188, 9.5, 3, 3),
        ConquestAreaSpec("chiba_kisarazu", "木更津市", "千葉県", 35.3760, 139.9169, 8.5, 3, 3),

        // 茨城県
        ConquestAreaSpec("ibaraki_mito", "水戸市", "茨城県", 36.3708, 140.4760, 8.5, 4, 4),
        ConquestAreaSpec("ibaraki_tsukuba", "つくば市", "茨城県", 36.0825, 140.1110, 9.5, 4, 4),
        ConquestAreaSpec("ibaraki_tsuchiura", "土浦市", "茨城県", 36.0718, 140.1960, 7.0, 3, 3),
        ConquestAreaSpec("ibaraki_hitachinaka", "ひたちなか市", "茨城県", 36.3966, 140.5346, 7.5, 3, 3),
        ConquestAreaSpec("ibaraki_hitachi", "日立市", "茨城県", 36.5993, 140.6515, 9.5, 3, 3),
        ConquestAreaSpec("ibaraki_moriya", "守谷市", "茨城県", 35.9514, 139.9753, 5.0, 3, 3),
        ConquestAreaSpec("ibaraki_toride", "取手市", "茨城県", 35.9114, 140.0503, 5.5, 3, 3),
        ConquestAreaSpec("ibaraki_kashima", "鹿嶋市", "茨城県", 35.9656, 140.6448, 8.5, 3, 3),
        ConquestAreaSpec("ibaraki_oarai", "大洗町", "茨城県", 36.3133, 140.5748, 5.0, 3, 2)
    )

    private fun st(name: String, lat: Double, lon: Double) = ConquestStationNode(name, lat, lon)

    /**
     * 関東・茨城の主要鉄道路線マスター（主要駅座標付き・GPS自動区間塗りつぶし対応）
     */
    val LINES: List<ConquestLineSpec> = listOf(
        // JR東日本
        ConquestLineSpec(
            "jr_yamanote", "JR山手線", "JR東日本", "yamanote", listOf("山手"),
            listOf(
                st("東京", 35.6812, 139.7671), st("秋葉原", 35.6984, 139.7731), st("上野", 35.7141, 139.7774),
                st("日暮里", 35.7278, 139.7710), st("巣鴨", 35.7334, 139.7393), st("池袋", 35.7295, 139.7109),
                st("新宿", 35.6896, 139.7006), st("渋谷", 35.6580, 139.7016), st("恵比寿", 35.6467, 139.7101),
                st("大崎", 35.6197, 139.7286), st("品川", 35.6285, 139.7388), st("新橋", 35.6664, 139.7583),
                st("東京", 35.6812, 139.7671)
            )
        ),
        ConquestLineSpec(
            "jr_chuo_rapid", "JR中央線快速", "JR東日本", "chuo_rapid", listOf("中央線", "中央快速", "青梅", "五日市"),
            listOf(
                st("東京", 35.6812, 139.7671), st("御茶ノ水", 35.6996, 139.7652), st("四ツ谷", 35.6860, 139.7306),
                st("新宿", 35.6896, 139.7006), st("中野", 35.7058, 139.6658), st("荻窪", 35.7045, 139.6201),
                st("吉祥寺", 35.7031, 139.5798), st("三鷹", 35.7027, 139.5608), st("国分寺", 35.7002, 139.4802),
                st("立川", 35.6980, 139.4138), st("日野", 35.6795, 139.3941), st("豊田", 35.6594, 139.3814),
                st("八王子", 35.6556, 139.3389), st("西八王子", 35.6566, 139.3125), st("高尾", 35.6421, 139.2819)
            )
        ),
        ConquestLineSpec(
            "jr_chuo_main", "JR中央本線（高尾〜甲府）", "JR東日本", "chuo_main_211", listOf("中央本線"),
            listOf(
                st("高尾", 35.6421, 139.2819), st("相模湖", 35.6177, 139.1887), st("上野原", 35.6186, 139.1157),
                st("大月", 35.6133, 138.9430), st("塩山", 35.7054, 138.7347), st("甲府", 35.6670, 138.5690)
            )
        ),
        ConquestLineSpec(
            "jr_chuo_exp", "JR中央線特急（あずさ・かいじ）", "JR東日本", "chuo_e353", listOf("あずさ", "かいじ", "富士回遊"),
            listOf(
                st("新宿", 35.6896, 139.7006), st("立川", 35.6980, 139.4138), st("八王子", 35.6556, 139.3389),
                st("大月", 35.6133, 138.9430), st("甲府", 35.6670, 138.5690)
            )
        ),
        ConquestLineSpec(
            "jr_chuo_sobu", "JR中央・総武各駅停車", "JR東日本", "chuo_sobu_local", listOf("総武線", "中央・総武"),
            listOf(
                st("三鷹", 35.7027, 139.5608), st("中野", 35.7058, 139.6658), st("新宿", 35.6896, 139.7006),
                st("秋葉原", 35.6984, 139.7731), st("錦糸町", 35.6967, 139.8144), st("市川", 35.7290, 139.9082),
                st("船橋", 35.7017, 139.9854), st("津田沼", 35.6913, 140.0204), st("千葉", 35.6131, 140.1135)
            )
        ),
        ConquestLineSpec(
            "jr_sobu_yokosuka", "JR横須賀線・総武快速線", "JR東日本", "sobu_yokosuka_rapid", listOf("横須賀", "総武快速", "総武線快速"),
            listOf(
                st("久里浜", 35.2329, 139.7011), st("横須賀", 35.2842, 139.6550), st("鎌倉", 35.3190, 139.5504),
                st("大船", 35.3541, 139.5313), st("横浜", 35.4658, 139.6223), st("武蔵小杉", 35.5765, 139.6596),
                st("品川", 35.6285, 139.7388), st("東京", 35.6812, 139.7671), st("船橋", 35.7017, 139.9854),
                st("千葉", 35.6131, 140.1135)
            )
        ),
        ConquestLineSpec(
            "jr_keihin", "JR京浜東北・根岸線", "JR東日本", "keihin_tohoku", listOf("京浜東北", "根岸"),
            listOf(
                st("大宮", 35.9063, 139.6240), st("浦和", 35.8589, 139.6572), st("赤羽", 35.7781, 139.7209),
                st("上野", 35.7141, 139.7774), st("東京", 35.6812, 139.7671), st("品川", 35.6285, 139.7388),
                st("川崎", 35.5314, 139.6969), st("横浜", 35.4658, 139.6223), st("大船", 35.3541, 139.5313)
            )
        ),
        ConquestLineSpec(
            "jr_shonan", "JR東海道・宇都宮・高崎・湘南新宿", "JR東日本", "shonan_tokaido", listOf("東海道", "宇都宮", "高崎", "湘南新宿", "上野東京"),
            listOf(
                st("小田原", 35.2562, 139.1556), st("藤沢", 35.3389, 139.4875), st("横浜", 35.4658, 139.6223),
                st("川崎", 35.5314, 139.6969), st("品川", 35.6285, 139.7388), st("東京", 35.6812, 139.7671),
                st("上野", 35.7141, 139.7774), st("赤羽", 35.7781, 139.7209), st("大宮", 35.9063, 139.6240)
            )
        ),
        ConquestLineSpec(
            "jr_saikyo", "JR埼京線・川越線", "JR東日本", "saikyo_kawagoe", listOf("埼京", "川越"),
            listOf(
                st("大崎", 35.6197, 139.7286), st("渋谷", 35.6580, 139.7016), st("新宿", 35.6896, 139.7006),
                st("池袋", 35.7295, 139.7109), st("赤羽", 35.7781, 139.7209), st("武蔵浦和", 35.8459, 139.6468),
                st("大宮", 35.9063, 139.6240), st("川越", 35.9070, 139.4831)
            )
        ),
        ConquestLineSpec(
            "jr_yokohama", "JR横浜線", "JR東日本", "yokohama", listOf("横浜線"),
            listOf(
                st("東神奈川", 35.4779, 139.6334), st("新横浜", 35.5075, 139.6176), st("中山", 35.5147, 139.5393),
                st("長津田", 35.5316, 139.4950), st("町田", 35.5422, 139.4455), st("橋本", 35.5948, 139.3450),
                st("八王子", 35.6556, 139.3389)
            )
        ),
        ConquestLineSpec(
            "jr_nambu", "JR南武線", "JR東日本", "nambu", listOf("南武"),
            listOf(
                st("川崎", 35.5314, 139.6969), st("武蔵小杉", 35.5765, 139.6596), st("武蔵溝ノ口", 35.5997, 139.6114),
                st("登戸", 35.6209, 139.5698), st("府中本町", 35.6662, 139.4772), st("立川", 35.6980, 139.4138)
            )
        ),
        ConquestLineSpec(
            "jr_musashino", "JR武蔵野線", "JR東日本", "musashino", listOf("武蔵野"),
            listOf(
                st("府中本町", 35.6662, 139.4772), st("西国分寺", 35.6997, 139.4661), st("新秋津", 35.7780, 139.4932),
                st("北朝霞", 35.8154, 139.5872), st("南浦和", 35.8477, 139.6691), st("南越谷", 35.8760, 139.7905),
                st("新松戸", 35.8254, 139.9212), st("西船橋", 35.7073, 139.9592)
            )
        ),
        ConquestLineSpec(
            "jr_keiyo", "JR京葉線", "JR東日本", "keiyo", listOf("京葉"),
            listOf(
                st("東京", 35.6812, 139.7671), st("新木場", 35.6458, 139.8266), st("舞浜", 35.6362, 139.8837),
                st("南船橋", 35.6819, 139.9956), st("海浜幕張", 35.6484, 140.0419), st("蘇我", 35.5819, 140.1309)
            )
        ),
        ConquestLineSpec(
            "jr_hachiko", "JR八高線", "JR東日本", "hachiko_south", listOf("八高"),
            listOf(
                st("八王子", 35.6556, 139.3389), st("拝島", 35.7211, 139.3436), st("東飯能", 35.8531, 139.3263),
                st("高麗川", 35.8961, 139.3381), st("越生", 35.9624, 139.2995), st("小川町", 36.0588, 139.2610),
                st("寄居", 36.1180, 139.1945), st("高崎", 36.3224, 139.0127)
            )
        ),
        ConquestLineSpec(
            "jr_sagami", "JR相模線", "JR東日本", "sagami", listOf("相模線"),
            listOf(
                st("茅ヶ崎", 35.3303, 139.4067), st("寒川", 35.3765, 139.3879), st("海老名", 35.4545, 139.3895),
                st("原当麻", 35.5240, 139.3768), st("橋本", 35.5948, 139.3450)
            )
        ),
        ConquestLineSpec(
            "jr_joban", "JR常磐線・水戸線", "JR東日本", "joban_e531", listOf("常磐", "水戸線"),
            listOf(
                st("上野", 35.7141, 139.7774), st("北千住", 35.7497, 139.8049), st("松戸", 35.7844, 139.9007),
                st("柏", 35.8622, 139.9710), st("我孫子", 35.8729, 140.0104), st("取手", 35.8962, 140.0632),
                st("土浦", 36.0789, 140.2058), st("石岡", 36.1912, 140.2788), st("友部", 36.3484, 140.3069),
                st("水戸", 36.3708, 140.4760), st("勝田", 36.3941, 140.5246), st("日立", 36.5910, 140.6615)
            )
        ),
        ConquestLineSpec(
            "jr_joban_exp", "JR常磐線特急（ひたち・ときわ）", "JR東日本", "joban_e657", listOf("ひたち", "ときわ"),
            listOf(
                st("品川", 35.6285, 139.7388), st("東京", 35.6812, 139.7671), st("上野", 35.7141, 139.7774),
                st("柏", 35.8622, 139.9710), st("土浦", 36.0789, 140.2058), st("水戸", 36.3708, 140.4760),
                st("勝田", 36.3941, 140.5246), st("日立", 36.5910, 140.6615)
            )
        ),
        ConquestLineSpec(
            "jr_suigun", "JR水郡線", "JR東日本", "suigun_e130", listOf("水郡"),
            listOf(
                st("水戸", 36.3708, 140.4760), st("上菅谷", 36.4472, 140.4785), st("常陸大宮", 36.5446, 140.4150),
                st("常陸大子", 36.7702, 140.3510)
            )
        ),
        ConquestLineSpec(
            "jr_boso", "JR内房・外房・成田・鹿島線", "JR東日本", "boso_209", listOf("内房", "外房", "成田", "鹿島線", "総武本線"),
            listOf(
                st("千葉", 35.6131, 140.1135), st("蘇我", 35.5819, 140.1309), st("木更津", 35.3812, 139.9261),
                st("佐倉", 35.7097, 140.2261), st("成田", 35.7778, 140.3137), st("鹿島神宮", 35.9708, 140.6258)
            )
        ),

        // 東京メトロ
        ConquestLineSpec(
            "metro_ginza", "東京メトロ銀座線", "東京メトロ", "metro_ginza", listOf("銀座"),
            listOf(
                st("渋谷", 35.6580, 139.7016), st("表参道", 35.6652, 139.7123), st("銀座", 35.6712, 139.7650),
                st("日本橋", 35.6824, 139.7736), st("上野", 35.7141, 139.7774), st("浅草", 35.7118, 139.7984)
            )
        ),
        ConquestLineSpec(
            "metro_marunouchi", "東京メトロ丸ノ内線", "東京メトロ", "metro_marunouchi", listOf("丸ノ内", "丸の内"),
            listOf(
                st("荻窪", 35.7045, 139.6201), st("新宿", 35.6896, 139.7006), st("赤坂見附", 35.6770, 139.7370),
                st("東京", 35.6812, 139.7671), st("大手町", 35.6868, 139.7661), st("池袋", 35.7295, 139.7109)
            )
        ),
        ConquestLineSpec(
            "metro_hibiya", "東京メトロ日比谷線", "東京メトロ", "metro_hibiya", listOf("日比谷"),
            listOf(
                st("中目黒", 35.6443, 139.6991), st("六本木", 35.6628, 139.7314), st("銀座", 35.6712, 139.7650),
                st("秋葉原", 35.6984, 139.7731), st("上野", 35.7141, 139.7774), st("北千住", 35.7497, 139.8049)
            )
        ),
        ConquestLineSpec(
            "metro_tozai", "東京メトロ東西線", "東京メトロ", "metro_tozai", listOf("東西"),
            listOf(
                st("中野", 35.7058, 139.6658), st("高田馬場", 35.7128, 139.7038), st("飯田橋", 35.7021, 139.7450),
                st("大手町", 35.6868, 139.7661), st("門前仲町", 35.6719, 139.7959), st("浦安", 35.6659, 139.8931),
                st("西船橋", 35.7073, 139.9592)
            )
        ),
        ConquestLineSpec(
            "metro_chiyoda", "東京メトロ千代田線", "東京メトロ", "metro_chiyoda", listOf("千代田"),
            listOf(
                st("代々木上原", 35.6690, 139.6798), st("表参道", 35.6652, 139.7123), st("大手町", 35.6868, 139.7661),
                st("西日暮里", 35.7321, 139.7668), st("北千住", 35.7497, 139.8049), st("綾瀬", 35.7623, 139.8250)
            )
        ),
        ConquestLineSpec(
            "metro_yurakucho", "東京メトロ有楽町・副都心線", "東京メトロ", "metro_yurakucho", listOf("有楽町", "副都心"),
            listOf(
                st("和光市", 35.7885, 139.6126), st("池袋", 35.7295, 139.7109), st("新宿三丁目", 35.6908, 139.7046),
                st("渋谷", 35.6580, 139.7016), st("有楽町", 35.6750, 139.7633), st("豊洲", 35.6550, 139.7962),
                st("新木場", 35.6458, 139.8266)
            )
        ),
        ConquestLineSpec(
            "metro_hanzomon", "東京メトロ半蔵門線", "東京メトロ", "metro_hanzomon", listOf("半蔵門"),
            listOf(
                st("渋谷", 35.6580, 139.7016), st("表参道", 35.6652, 139.7123), st("永田町", 35.6787, 139.7402),
                st("大手町", 35.6868, 139.7661), st("錦糸町", 35.6967, 139.8144), st("押上", 35.7106, 139.8132)
            )
        ),
        ConquestLineSpec(
            "metro_namboku", "東京メトロ南北線", "東京メトロ", "metro_namboku", listOf("南北"),
            listOf(
                st("目黒", 35.6339, 139.7158), st("四ツ谷", 35.6860, 139.7306), st("飯田橋", 35.7021, 139.7450),
                st("王子", 35.7524, 139.7382), st("赤羽岩淵", 35.7834, 139.7222)
            )
        ),

        // 都営交通
        ConquestLineSpec(
            "toei_asakusa", "都営浅草線", "都営交通", "toei_asakusa", listOf("浅草"),
            listOf(
                st("西馬込", 35.5872, 139.7059), st("五反田", 35.6264, 139.7234), st("新橋", 35.6664, 139.7583),
                st("日本橋", 35.6824, 139.7736), st("浅草", 35.7118, 139.7984), st("押上", 35.7106, 139.8132)
            )
        ),
        ConquestLineSpec(
            "toei_mita", "都営三田線", "都営交通", "toei_mita", listOf("三田"),
            listOf(
                st("目黒", 35.6339, 139.7158), st("三田", 35.6481, 139.7488), st("大手町", 35.6868, 139.7661),
                st("巣鴨", 35.7334, 139.7393), st("西高島平", 35.7908, 139.6462)
            )
        ),
        ConquestLineSpec(
            "toei_shinjuku", "都営新宿線", "都営交通", "toei_shinjuku", listOf("都営新宿"),
            listOf(
                st("新宿", 35.6896, 139.7006), st("市ヶ谷", 35.6911, 139.7356), st("神保町", 35.6959, 139.7576),
                st("森下", 35.6881, 139.7981), st("本八幡", 35.7212, 139.9273)
            )
        ),
        ConquestLineSpec(
            "toei_oedo", "都営大江戸線", "都営交通", "toei_oedo", listOf("大江戸"),
            listOf(
                st("新宿", 35.6896, 139.7006), st("六本木", 35.6628, 139.7314), st("大門", 35.6567, 139.7544),
                st("月島", 35.6646, 139.7848), st("上野御徒町", 35.7077, 139.7745), st("練馬", 35.7377, 139.6544),
                st("光が丘", 35.7584, 139.6285)
            )
        ),
        ConquestLineSpec(
            "toei_arakawa", "都電荒川線・舎人ライナー", "都営交通", "toei_arakawa", listOf("荒川", "都電", "さくらトラム", "舎人"),
            listOf(
                st("早稲田", 35.7116, 139.7191), st("大塚駅前", 35.7314, 139.7285), st("王子駅前", 35.7524, 139.7382),
                st("三ノ輪橋", 35.7318, 139.7916)
            )
        ),

        // 関東私鉄・茨城ローカル
        ConquestLineSpec(
            "keio", "京王線・高尾線・相模原線", "私鉄・ローカル", "keio_8000", listOf("京王", "高尾線", "相模原線"),
            listOf(
                st("新宿", 35.6896, 139.7006), st("明大前", 35.6684, 139.6505), st("調布", 35.6518, 139.5441),
                st("府中", 35.6722, 139.4803), st("聖蹟桜ヶ丘", 35.6507, 139.4469), st("高幡不動", 35.6621, 139.4133),
                st("北野", 35.6444, 139.3547), st("京王八王子", 35.6579, 139.3432), st("高尾山口", 35.6322, 139.2699)
            )
        ),
        ConquestLineSpec(
            "keio_inokashira", "京王井の頭線", "私鉄・ローカル", "keio_inokashira", listOf("井の頭"),
            listOf(
                st("渋谷", 35.6580, 139.7016), st("下北沢", 35.6616, 139.6681), st("明大前", 35.6684, 139.6505),
                st("久我山", 35.6881, 139.6003), st("吉祥寺", 35.7031, 139.5798)
            )
        ),
        ConquestLineSpec(
            "odakyu", "小田急線", "私鉄・ローカル", "odakyu_5000", listOf("小田急", "小田原", "江ノ島"),
            listOf(
                st("新宿", 35.6896, 139.7006), st("下北沢", 35.6616, 139.6681), st("登戸", 35.6209, 139.5698),
                st("新百合ヶ丘", 35.6039, 139.5076), st("町田", 35.5422, 139.4455), st("海老名", 35.4545, 139.3895),
                st("本厚木", 35.4393, 139.3642), st("小田原", 35.2562, 139.1556)
            )
        ),
        ConquestLineSpec(
            "seibu", "西武線各線", "私鉄・ローカル", "seibu_40000", listOf("西武", "池袋線", "拝島", "秩父"),
            listOf(
                st("池袋", 35.7295, 139.7109), st("練馬", 35.7377, 139.6544), st("石神井公園", 35.7438, 139.6069),
                st("所沢", 35.7867, 139.4734), st("入間市", 35.8407, 139.3905), st("飯能", 35.8511, 139.3183),
                st("西武秩父", 35.9896, 139.0835)
            )
        ),
        ConquestLineSpec(
            "tobu", "東武線各線", "私鉄・ローカル", "tobu_skytree", listOf("東武", "スカイツリー", "東上", "アーバンパーク", "野田"),
            listOf(
                st("浅草", 35.7118, 139.7984), st("北千住", 35.7497, 139.8049), st("越谷", 35.8878, 139.7858),
                st("春日部", 35.9799, 139.7523), st("池袋", 35.7295, 139.7109), st("和光市", 35.7885, 139.6126),
                st("川越", 35.9070, 139.4831), st("坂戸", 35.9571, 139.3941)
            )
        ),
        ConquestLineSpec(
            "tokyu", "東急線各線", "私鉄・ローカル", "tokyu_toyoko", listOf("東急", "東横", "田園都市", "大井町", "目黒", "池上", "みなとみらい"),
            listOf(
                st("渋谷", 35.6580, 139.7016), st("中目黒", 35.6443, 139.6991), st("自由が丘", 35.6073, 139.6687),
                st("武蔵小杉", 35.5765, 139.6596), st("日吉", 35.5535, 139.6467), st("横浜", 35.4658, 139.6223)
            )
        ),
        ConquestLineSpec(
            "keikyu", "京急線各線", "私鉄・ローカル", "keikyu_2100", listOf("京急", "空港線"),
            listOf(
                st("品川", 35.6285, 139.7388), st("京急蒲田", 35.5608, 139.7239), st("羽田空港", 35.5494, 139.7798),
                st("京急川崎", 35.5335, 139.7005), st("横浜", 35.4658, 139.6223), st("上大岡", 35.4083, 139.5960),
                st("横須賀中央", 35.2788, 139.6698)
            )
        ),
        ConquestLineSpec(
            "keisei", "京成線・北総線", "私鉄・ローカル", "keisei_3000", listOf("京成", "スカイライナー", "北総"),
            listOf(
                st("京成上野", 35.7115, 139.7741), st("日暮里", 35.7278, 139.7710), st("青砥", 35.7457, 139.8561),
                st("京成船橋", 35.6999, 139.9854), st("京成成田", 35.7764, 140.3150), st("成田空港", 35.7654, 140.3863)
            )
        ),
        ConquestLineSpec(
            "sotetsu", "相鉄線", "私鉄・ローカル", "sotetsu_12000", listOf("相鉄"),
            listOf(
                st("横浜", 35.4658, 139.6223), st("二俣川", 35.4636, 139.5326), st("大和", 35.4698, 139.4616),
                st("海老名", 35.4545, 139.3895)
            )
        ),
        ConquestLineSpec(
            "tx", "つくばエクスプレス (TX)", "私鉄・ローカル", "tx_2000", listOf("つくばエクスプレス", "tx"),
            listOf(
                st("秋葉原", 35.6984, 139.7731), st("北千住", 35.7497, 139.8049), st("南流山", 35.8380, 139.9041),
                st("流山おおたかの森", 35.8716, 139.9255), st("守谷", 35.9507, 139.9912),
                st("研究学園", 36.0821, 140.0823), st("つくば", 36.0825, 140.1116)
            )
        ),
        ConquestLineSpec(
            "kantetsu", "関東鉄道常総線・竜ヶ崎線", "私鉄・ローカル", "kantetsu_joso", listOf("常総", "竜ヶ崎", "関東鉄道"),
            listOf(
                st("取手", 35.8962, 140.0632), st("守谷", 35.9507, 139.9912), st("水海道", 36.0135, 139.9911),
                st("下妻", 36.1835, 139.9693), st("下館", 36.3025, 139.9781)
            )
        ),
        ConquestLineSpec(
            "ibaraki_local", "鹿島臨海鉄道・ひたちなか海浜鉄道", "私鉄・ローカル", "kashima_rinkai", listOf("鹿島臨海", "大洗鹿島", "ひたちなか", "湊線"),
            listOf(
                st("水戸", 36.3708, 140.4760), st("大洗", 36.3142, 140.5633), st("新鉾田", 36.1587, 140.5256),
                st("鹿島神宮", 35.9708, 140.6258), st("勝田", 36.3941, 140.5246), st("那珂湊", 36.3422, 140.5880),
                st("阿字ヶ浦", 36.3820, 140.6105)
            )
        )
    )

    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val midLat = Math.toRadians((lat1 + lat2) / 2.0)
        val dx = (lon2 - lon1) * 111_000.0 * cos(midLat)
        val dy = (lat2 - lat1) * 111_000.0
        return hypot(dx, dy)
    }

    /**
     * 点 P(lat, lon) から線分 A-B までの最短距離（メートル）
     */
    fun distancePointToSegmentMeters(
        lat: Double, lon: Double,
        latA: Double, lonA: Double,
        latB: Double, lonB: Double
    ): Double {
        val cosLat = cos(Math.toRadians((latA + latB) / 2.0))
        val px = (lon - lonA) * 111_000.0 * cosLat
        val py = (lat - latA) * 111_000.0
        val bx = (lonB - lonA) * 111_000.0 * cosLat
        val by = (latB - latA) * 111_000.0
        val lenSq = bx * bx + by * by
        if (lenSq < 1e-6) return hypot(px, py)
        val t = ((px * bx + py * by) / lenSq).coerceIn(0.0, 1.0)
        val projX = t * bx
        val projY = t * by
        return hypot(px - projX, py - projY)
    }

    /**
     * 緯度経度から該当する市区町村を判定
     */
    fun findNearestArea(lat: Double, lon: Double): ConquestAreaSpec? {
        var best: ConquestAreaSpec? = null
        var bestDistKm = Double.MAX_VALUE
        for (area in AREAS) {
            val dLat = (lat - area.lat) * 111.0
            val dLon = (lon - area.lon) * 111.0 * cos(Math.toRadians(area.lat))
            val distKm = hypot(dLat, dLon)
            if (distKm <= area.radiusKm && distKm < bestDistKm) {
                bestDistKm = distKm
                best = area
            }
        }
        return best
    }

    /**
     * 緯度経度がその市区町村内のどの区画（0 .. totalSectors-1）に属するかを計算
     */
    fun computeSectorIndex(area: ConquestAreaSpec, lat: Double, lon: Double): Int {
        val dLatKm = (lat - area.lat) * 111.0
        val dLonKm = (lon - area.lon) * 111.0 * cos(Math.toRadians(area.lat))
        val span = area.radiusKm.coerceAtLeast(1.0)
        val normX = ((dLonKm + span) / (2.0 * span)).coerceIn(0.0, 0.9999)
        val normY = ((span - dLatKm) / (2.0 * span)).coerceIn(0.0, 0.9999)
        val col = (normX * area.gridCols).toInt().coerceIn(0, area.gridCols - 1)
        val row = (normY * area.gridRows).toInt().coerceIn(0, area.gridRows - 1)
        return row * area.gridCols + col
    }

    fun sectorDirectionLabel(area: ConquestAreaSpec, sectorIndex: Int): String {
        val r = sectorIndex / area.gridCols
        val c = sectorIndex % area.gridCols
        val vLabel = when {
            r == 0 -> "北"
            r == area.gridRows - 1 -> "南"
            else -> ""
        }
        val hLabel = when {
            c == 0 -> "西"
            c == area.gridCols - 1 -> "東"
            else -> ""
        }
        return "$vLabel$hLabel".ifEmpty { "中心" }
    }

    /**
     * GPS座標から、通過中の路線および該当区間インデックスを自動特定
     * （activeLineHint がある場合はその路線を優先し、並行路線との誤判定を防止）
     */
    fun matchLineSectionsAtPoint(
        lat: Double,
        lon: Double,
        maxDistanceMeters: Double = 380.0,
        activeLineHint: String? = null,
        activeTrainTypeHint: String? = null
    ): List<Pair<ConquestLineSpec, Int>> {
        val hintLineId = activeLineHint?.takeIf { it.isNotBlank() }?.let {
            matchLineId(it, activeTrainTypeHint.orEmpty())
        }
        val candidates = if (hintLineId != null) {
            LINES.filter { it.id == hintLineId }
        } else {
            LINES
        }

        val hits = ArrayList<Pair<ConquestLineSpec, Int>>()
        for (line in candidates) {
            if (line.stations.size < 2) continue
            var bestIdx = -1
            var bestDist = Double.MAX_VALUE
            for (i in 0 until line.stations.size - 1) {
                val a = line.stations[i]
                val b = line.stations[i + 1]
                val d = distancePointToSegmentMeters(lat, lon, a.lat, a.lon, b.lat, b.lon)
                if (d <= maxDistanceMeters && d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            if (bestIdx >= 0) {
                hits.add(line to bestIdx)
            }
        }
        return hits
    }

    /**
     * GPS座標の近傍（450m以内）にある登録駅名を特定
     */
    fun findNearestKnownStationName(lat: Double, lon: Double, maxDistanceMeters: Double = 450.0): String? {
        var bestName: String? = null
        var bestDist = Double.MAX_VALUE
        for (line in LINES) {
            for (s in line.stations) {
                val d = distanceMeters(lat, lon, s.lat, s.lon)
                if (d <= maxDistanceMeters && d < bestDist) {
                    bestDist = d
                    bestName = s.name
                }
            }
        }
        return bestName
    }

    fun matchLineId(lineName: String, trainType: String = ""): String? {
        val text = "$lineName $trainType".lowercase()
        if (text.contains("バス") || text.contains("系統") || text.contains("徒歩") || text.contains("自転車")) {
            return null
        }
        if (text.contains("ひたちなか") || text.contains("湊線") || text.contains("鹿島臨海") || text.contains("大洗鹿島")) return "ibaraki_local"
        if (text.contains("ひたち") || text.contains("ときわ")) return "jr_joban_exp"
        if (text.contains("あずさ") || text.contains("かいじ") || text.contains("富士回遊")) return "jr_chuo_exp"
        if (text.contains("井の頭")) return "keio_inokashira"
        if (text.contains("中央本線")) return "jr_chuo_main"
        if (text.contains("横須賀") || text.contains("総武快速") || text.contains("総武線快速")) return "jr_sobu_yokosuka"
        if (text.contains("相模線")) return "jr_sagami"

        for (spec in LINES) {
            if (spec.matchKeywords.any { text.contains(it.lowercase()) }) {
                return spec.id
            }
        }
        return null
    }
}

object ConquestRepository {
    private const val PREF_NAME = "conquest_tracker_v1"
    private const val KEY_LINES = "ridden_lines"
    private const val KEY_LINE_SECTIONS = "ridden_line_sections_v2"
    private const val KEY_AREAS = "visited_areas"
    private const val KEY_SECTORS = "visited_city_sectors_v2"
    private const val KEY_PLACES = "visited_places"
    private const val SEP = "\u001F"
    private const val ENTRY_SEP = "\u001E"

    // 連続GPS補間用の直前ポイント（プロセス内キャッシュ）
    @Volatile private var lastGpsLat: Double? = null
    @Volatile private var lastGpsLon: Double? = null
    @Volatile private var lastMatchedLineSection: Pair<String, Int>? = null

    fun encodeSet(set: Collection<String>): String =
        set.map { it.replace(SEP, " ").trim() }.filter { it.isNotEmpty() }.distinct().joinToString(SEP)

    fun decodeSet(raw: String?): LinkedHashSet<String> {
        if (raw.isNullOrBlank()) return LinkedHashSet()
        return LinkedHashSet(raw.split(SEP).filter { it.isNotBlank() })
    }

    fun encodeIndexMap(map: Map<String, Set<Int>>): String {
        return map.entries
            .filter { it.value.isNotEmpty() }
            .joinToString(ENTRY_SEP) { (id, indices) ->
                "$id$SEP${indices.sorted().joinToString(",")}"
            }
    }

    fun decodeIndexMap(raw: String?): MutableMap<String, MutableSet<Int>> {
        val out = LinkedHashMap<String, MutableSet<Int>>()
        if (raw.isNullOrBlank()) return out
        for (entry in raw.split(ENTRY_SEP)) {
            val parts = entry.split(SEP)
            if (parts.size < 2) continue
            val id = parts[0].trim()
            if (id.isEmpty()) continue
            val idxs = parts[1].split(",").mapNotNull { it.toIntOrNull() }.toMutableSet()
            if (idxs.isNotEmpty()) out[id] = idxs
        }
        return out
    }

    // 互換エイリアス（テスト用）
    fun encodeCitySectors(map: Map<String, Set<Int>>): String = encodeIndexMap(map)
    fun decodeCitySectors(raw: String?): MutableMap<String, MutableSet<Int>> = decodeIndexMap(raw)

    fun getRiddenLineIds(context: Context): Set<String> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeSet(sp.getString(KEY_LINES, null))
    }

    fun getRiddenLineSections(context: Context): Map<String, Set<Int>> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_LINE_SECTIONS, null))
        val legacyLines = decodeSet(sp.getString(KEY_LINES, null))
        for (lineId in legacyLines) {
            if (map[lineId].isNullOrEmpty()) {
                val spec = ConquestCatalog.LINES.firstOrNull { it.id == lineId }
                if (spec != null) {
                    map[lineId] = mutableSetOf(0)
                }
            }
        }
        return map
    }

    fun getVisitedAreaIds(context: Context): Set<String> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeSet(sp.getString(KEY_AREAS, null))
    }

    fun getVisitedCitySectors(context: Context): Map<String, Set<Int>> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_SECTORS, null))
        val legacyAreas = decodeSet(sp.getString(KEY_AREAS, null))
        for (areaId in legacyAreas) {
            if (map[areaId].isNullOrEmpty()) {
                val spec = ConquestCatalog.AREAS.firstOrNull { it.id == areaId }
                if (spec != null) {
                    map[areaId] = mutableSetOf(spec.totalSectors / 2)
                }
            }
        }
        return map
    }

    fun getVisitedPlaces(context: Context): List<String> {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        return decodeSet(sp.getString(KEY_PLACES, null)).toList()
    }

    fun getSummary(context: Context): ConquestSummary {
        return computeSummary(
            riddenLineIds = getRiddenLineIds(context),
            visitedAreaIds = getVisitedAreaIds(context),
            visitedPlaces = getVisitedPlaces(context),
            visitedSectorsByCity = getVisitedCitySectors(context),
            riddenSectionsByLine = getRiddenLineSections(context)
        )
    }

    fun computeSummary(
        riddenLineIds: Set<String>,
        visitedAreaIds: Set<String>,
        visitedPlaces: List<String>,
        visitedSectorsByCity: Map<String, Set<Int>> = emptyMap(),
        riddenSectionsByLine: Map<String, Set<Int>> = emptyMap()
    ): ConquestSummary {
        val linePct = if (riddenSectionsByLine.isNotEmpty()) {
            val totalAllSections = ConquestCatalog.LINES.sumOf { it.totalSections }.coerceAtLeast(1)
            val riddenAllSections = ConquestCatalog.LINES.sumOf { line ->
                riddenSectionsByLine[line.id]?.size?.coerceAtMost(line.totalSections) ?: 0
            }
            riddenAllSections * 100f / totalAllSections
        } else {
            val validLines = riddenLineIds.count { id -> ConquestCatalog.LINES.any { it.id == id } }
            if (ConquestCatalog.LINES.isEmpty()) 0f else (validLines * 100f / ConquestCatalog.LINES.size)
        }

        val areaPct = if (visitedSectorsByCity.isNotEmpty()) {
            val totalAllSectors = ConquestCatalog.AREAS.sumOf { it.totalSectors }.coerceAtLeast(1)
            val visitedAllSectors = ConquestCatalog.AREAS.sumOf { area ->
                visitedSectorsByCity[area.id]?.size?.coerceAtMost(area.totalSectors) ?: 0
            }
            visitedAllSectors * 100f / totalAllSectors
        } else {
            val validAreas = visitedAreaIds.count { id -> ConquestCatalog.AREAS.any { it.id == id } }
            if (ConquestCatalog.AREAS.isEmpty()) 0f else (validAreas * 100f / ConquestCatalog.AREAS.size)
        }

        val effectiveLines = LinkedHashSet(riddenLineIds).apply {
            riddenSectionsByLine.forEach { (id, s) -> if (s.isNotEmpty()) add(id) }
        }
        val effectiveAreas = LinkedHashSet(visitedAreaIds).apply {
            visitedSectorsByCity.forEach { (id, s) -> if (s.isNotEmpty()) add(id) }
        }
        val overallPct = (linePct + areaPct) / 2f
        return ConquestSummary(
            riddenLineIds = effectiveLines,
            visitedAreaIds = effectiveAreas,
            visitedSectorsByCity = visitedSectorsByCity,
            riddenSectionsByLine = riddenSectionsByLine,
            visitedPlaces = visitedPlaces,
            linePercent = linePct,
            areaPercent = areaPct,
            overallPercent = overallPct
        )
    }

    fun toggleLineSection(context: Context, line: ConquestLineSpec, sectionIndex: Int): ConquestSummary {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_LINE_SECTIONS, null))
        val set = map.getOrPut(line.id) { mutableSetOf() }
        if (!set.remove(sectionIndex)) set.add(sectionIndex)
        val lines = decodeSet(sp.getString(KEY_LINES, null))
        if (set.isEmpty()) lines.remove(line.id) else lines.add(line.id)
        sp.edit()
            .putString(KEY_LINE_SECTIONS, encodeIndexMap(map))
            .putString(KEY_LINES, encodeSet(lines))
            .apply()
        return getSummary(context)
    }

    fun toggleFullLine(context: Context, line: ConquestLineSpec): ConquestSummary {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_LINE_SECTIONS, null))
        val cur = map[line.id].orEmpty()
        val lines = decodeSet(sp.getString(KEY_LINES, null))
        if (cur.size >= line.totalSections) {
            map.remove(line.id)
            lines.remove(line.id)
        } else {
            map[line.id] = (0 until line.totalSections).toMutableSet()
            lines.add(line.id)
        }
        sp.edit()
            .putString(KEY_LINE_SECTIONS, encodeIndexMap(map))
            .putString(KEY_LINES, encodeSet(lines))
            .apply()
        return getSummary(context)
    }

    fun toggleCitySector(context: Context, area: ConquestAreaSpec, sectorIndex: Int): ConquestSummary {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_SECTORS, null))
        val sectors = map.getOrPut(area.id) { mutableSetOf() }
        if (!sectors.remove(sectorIndex)) sectors.add(sectorIndex)
        val areas = decodeSet(sp.getString(KEY_AREAS, null))
        if (sectors.isEmpty()) areas.remove(area.id) else areas.add(area.id)
        sp.edit()
            .putString(KEY_SECTORS, encodeIndexMap(map))
            .putString(KEY_AREAS, encodeSet(areas))
            .apply()
        return getSummary(context)
    }

    fun toggleFullCity(context: Context, area: ConquestAreaSpec): ConquestSummary {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val map = decodeIndexMap(sp.getString(KEY_SECTORS, null))
        val cur = map[area.id].orEmpty()
        val areas = decodeSet(sp.getString(KEY_AREAS, null))
        if (cur.size >= area.totalSectors) {
            map.remove(area.id)
            areas.remove(area.id)
        } else {
            map[area.id] = (0 until area.totalSectors).toMutableSet()
            areas.add(area.id)
        }
        sp.edit()
            .putString(KEY_SECTORS, encodeIndexMap(map))
            .putString(KEY_AREAS, encodeSet(areas))
            .apply()
        return getSummary(context)
    }

    /**
     * GPS位置情報から、行った場所（市区町村＆区画）・近傍駅・通過中の鉄道路線＆駅間区間を自動塗りつぶし！
     * 高速移動中の電車でも直前GPSと同一路線なら中間区間を自動補間して漏れなく記録します。
     */
    @Synchronized
    fun recordGpsPoint(
        context: Context,
        lat: Double,
        lon: Double,
        accuracyMeters: Float = 20f,
        activeLineHint: String? = null,
        activeTrainTypeHint: String? = null,
        forceRecord: Boolean = false
    ): GpsConquestUpdateResult {
        if (accuracyMeters > 120f) return GpsConquestUpdateResult()
        val pLat = lastGpsLat
        val pLon = lastGpsLon
        if (!forceRecord && pLat != null && pLon != null && ConquestCatalog.distanceMeters(pLat, pLon, lat, lon) < 80.0) {
            return GpsConquestUpdateResult()
        }
        lastGpsLat = lat
        lastGpsLon = lon

        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val areas = decodeSet(sp.getString(KEY_AREAS, null))
        val sectorMap = decodeIndexMap(sp.getString(KEY_SECTORS, null))
        val lines = decodeSet(sp.getString(KEY_LINES, null))
        val lineSecMap = decodeIndexMap(sp.getString(KEY_LINE_SECTIONS, null))
        val places = decodeSet(sp.getString(KEY_PLACES, null))

        var changed = false
        var newArea: ConquestAreaSpec? = null
        val newLineSecs = ArrayList<Pair<ConquestLineSpec, Int>>()
        var newStation: String? = null

        // 1. 市区町村＆市内区画の自動記録
        ConquestCatalog.findNearestArea(lat, lon)?.let { area ->
            val sec = ConquestCatalog.computeSectorIndex(area, lat, lon)
            val secAdded = sectorMap.getOrPut(area.id) { mutableSetOf() }.add(sec)
            val areaAdded = areas.add(area.id)
            if (secAdded || areaAdded) {
                changed = true
                newArea = area
            }
        }

        // 2. 近傍駅の自動訪問記録
        ConquestCatalog.findNearestKnownStationName(lat, lon)?.let { stName ->
            val label = "${stName}駅"
            if (places.add(label)) {
                changed = true
                newStation = label
            }
        }

        // 3. 路線＆駅間区間の自動記録（同一路線上の連続移動時は中間区間も自動補間）
        val matchedSections = ConquestCatalog.matchLineSectionsAtPoint(
            lat = lat,
            lon = lon,
            maxDistanceMeters = 380.0,
            activeLineHint = activeLineHint,
            activeTrainTypeHint = activeTrainTypeHint
        )
        for ((line, secIdx) in matchedSections) {
            val secSet = lineSecMap.getOrPut(line.id) { mutableSetOf() }
            val prev = lastMatchedLineSection
            val range = if (prev != null && prev.first == line.id && kotlin.math.abs(prev.second - secIdx) <= 4) {
                min(prev.second, secIdx)..max(prev.second, secIdx)
            } else {
                secIdx..secIdx
            }
            for (idx in range) {
                if (secSet.add(idx)) {
                    changed = true
                    newLineSecs.add(line to idx)
                }
            }
            if (lines.add(line.id)) changed = true
            lastMatchedLineSection = line.id to secIdx
        }

        if (changed) {
            sp.edit()
                .putString(KEY_AREAS, encodeSet(areas))
                .putString(KEY_SECTORS, encodeIndexMap(sectorMap))
                .putString(KEY_LINES, encodeSet(lines))
                .putString(KEY_LINE_SECTIONS, encodeIndexMap(lineSecMap))
                .putString(KEY_PLACES, encodeSet(places.toList().takeLast(80)))
                .apply()
        }

        return GpsConquestUpdateResult(
            newlyConqueredArea = newArea,
            newlyConqueredLineSections = newLineSecs,
            newlyVisitedStationName = newStation
        )
    }

    @Synchronized
    fun recordVisit(context: Context, lat: Double, lon: Double, placeName: String? = null): ConquestAreaSpec? {
        val res = recordGpsPoint(context, lat, lon, accuracyMeters = 10f, forceRecord = true)
        val cleanPlace = placeName?.trim().orEmpty()
        if (cleanPlace.isNotEmpty() && cleanPlace != "現在地" && cleanPlace != "出発地") {
            val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            val places = decodeSet(sp.getString(KEY_PLACES, null))
            places.remove(cleanPlace)
            val updated = (listOf(cleanPlace) + places).take(80)
            sp.edit().putString(KEY_PLACES, encodeSet(updated)).apply()
        }
        return res.newlyConqueredArea ?: ConquestCatalog.findNearestArea(lat, lon)
    }

    /**
     * ナビ開始した経路から乗車路線・該当区間・発着駅・通過市区町村区画を自動記録
     */
    @Synchronized
    fun recordItinerary(context: Context, itinerary: Itinerary) {
        val sp = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val lines = decodeSet(sp.getString(KEY_LINES, null))
        val lineSecMap = decodeIndexMap(sp.getString(KEY_LINE_SECTIONS, null))
        val areas = decodeSet(sp.getString(KEY_AREAS, null))
        val sectorMap = decodeIndexMap(sp.getString(KEY_SECTORS, null))
        val places = decodeSet(sp.getString(KEY_PLACES, null))
        var changed = false

        fun markCoord(lat: Double, lon: Double, lineHint: String? = null, typeHint: String? = null) {
            ConquestCatalog.findNearestArea(lat, lon)?.let { area ->
                val sec = ConquestCatalog.computeSectorIndex(area, lat, lon)
                if (sectorMap.getOrPut(area.id) { mutableSetOf() }.add(sec)) changed = true
                if (areas.add(area.id)) changed = true
            }
            if (lineHint != null) {
                ConquestCatalog.matchLineSectionsAtPoint(lat, lon, 600.0, lineHint, typeHint).forEach { (line, secIdx) ->
                    if (lineSecMap.getOrPut(line.id) { mutableSetOf() }.add(secIdx)) changed = true
                    if (lines.add(line.id)) changed = true
                }
            }
        }

        for (leg in itinerary.legs) {
            val isRail = !leg.isWalk && leg.lineName != "自転車"
            val matchedLineId = if (isRail) ConquestCatalog.matchLineId(leg.lineName, leg.trainType) else null
            if (matchedLineId != null) {
                if (lines.add(matchedLineId)) changed = true
                listOf(leg.fromName, leg.toName).forEach { st ->
                    val clean = st.trim()
                    if (clean.isNotEmpty() && clean != "現在地" && places.add(clean)) changed = true
                }
            }
            val hintName = if (isRail) leg.lineName else null
            val hintType = if (isRail) leg.trainType else null
            for ((lat, lon) in leg.stopCoords) {
                markCoord(lat, lon, hintName, hintType)
            }
            val step = (leg.path.size / 16).coerceAtLeast(1)
            for (i in leg.path.indices step step) {
                val (lat, lon) = leg.path[i]
                markCoord(lat, lon, hintName, hintType)
            }
            leg.path.lastOrNull()?.let { (lat, lon) -> markCoord(lat, lon, hintName, hintType) }
        }

        if (changed) {
            sp.edit()
                .putString(KEY_LINES, encodeSet(lines))
                .putString(KEY_LINE_SECTIONS, encodeIndexMap(lineSecMap))
                .putString(KEY_AREAS, encodeSet(areas))
                .putString(KEY_SECTORS, encodeIndexMap(sectorMap))
                .putString(KEY_PLACES, encodeSet(places.toList().takeLast(80)))
                .apply()
        }
    }
}

/**
 * 🏆 GPS自動記録対応：市区町村別＆路線区間別の制覇率％ダッシュボード（オブシディアン × シャンパンゴールド調）
 */
@Composable
fun ConquestTrackerDialog(
    currentLocation: Pair<Double, Double>?,
    onSummaryChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var summary by remember { mutableStateOf(ConquestRepository.getSummary(context)) }
    var activeTab by remember { mutableStateOf(0) } // 0=市区町村別, 1=路線区間別, 2=訪問ログ
    var selectedPrefFilter by remember { mutableStateOf("すべて") }
    var expandedCityId by remember { mutableStateOf<String?>(null) }
    var expandedLineId by remember { mutableStateOf<String?>(null) }
    var checkInMessage by remember { mutableStateOf<String?>(null) }

    val cs = MaterialTheme.colorScheme
    val isDark = (0.299f * cs.background.red + 0.587f * cs.background.green + 0.114f * cs.background.blue) < 0.5f
    val sheetBg = cs.background
    val cardBg = cs.surface
    val borderCol = cs.outlineVariant.copy(alpha = 0.65f)
    val gold = cs.primary
    val goldText = cs.primary

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 18.dp)
                .heightIn(max = 700.dp),
            shape = RoundedCornerShape(22.dp),
            color = sheetBg,
            border = BorderStroke(0.8.dp, borderCol)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // ヘッダー（コバルト→ティールのブランドグラデーション）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(brandGradient())
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Trophy,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "訪問・乗車記録",
                                style = MaterialTheme.typography.labelMedium,
                                color = Color.White.copy(alpha = 0.85f)
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = "%.1f%%".format(summary.overallPercent),
                                    style = MaterialTheme.typography.headlineMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.White
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = "総合達成率",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    modifier = Modifier.padding(bottom = 4.dp)
                                )
                            }
                        }
                        Surface(
                            onClick = onDismiss,
                            shape = CircleShape,
                            color = Color.White.copy(alpha = 0.18f),
                            modifier = Modifier.size(34.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "閉じる",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    val animatedProgress by androidx.compose.animation.core.animateFloatAsState(
                        targetValue = (summary.overallPercent / 100f).coerceIn(0f, 1f),
                        animationSpec = androidx.compose.animation.core.tween(
                            durationMillis = 360,
                            easing = androidx.compose.animation.core.FastOutSlowInEasing
                        ),
                        label = "conquest_progress"
                    )
                    LinearProgressIndicator(
                        progress = { animatedProgress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp),
                        color = Color.White,
                        trackColor = Color.White.copy(alpha = 0.25f)
                    )

                    val totalLineSections = remember { ConquestCatalog.LINES.sumOf { it.totalSections } }
                    val riddenLineSections = summary.riddenSectionsByLine.values.sumOf { it.size }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val stats = listOf(
                            Triple("市区町村", "%.1f%%".format(summary.areaPercent), "${summary.visitedAreaIds.size}/${ConquestCatalog.AREAS.size}"),
                            Triple("路線区間", "%.1f%%".format(summary.linePercent), "$riddenLineSections/$totalLineSections"),
                            Triple("訪問駅", "${summary.visitedPlaces.size}", "記録済み")
                        )
                        stats.forEach { (kicker, value, sub) ->
                            Surface(
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = Color.White.copy(alpha = 0.15f)
                            ) {
                                Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
                                    Text(
                                        text = kicker,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White.copy(alpha = 0.82f)
                                    )
                                    Text(
                                        text = value,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White
                                    )
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                        color = Color.White.copy(alpha = 0.78f),
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    if (currentLocation != null) {
                        Button(
                            onClick = {
                                val res = ConquestRepository.recordGpsPoint(
                                    context,
                                    currentLocation.first,
                                    currentLocation.second,
                                    accuracyMeters = 10f
                                )
                                val area = res.newlyConqueredArea ?: ConquestCatalog.findNearestArea(
                                    currentLocation.first,
                                    currentLocation.second
                                )
                                summary = ConquestRepository.getSummary(context)
                                onSummaryChanged()
                                val parts = buildList {
                                    area?.let {
                                        expandedCityId = it.id
                                        add("${it.name}(%.1f%%)".format(summary.cityProgress(it).percent))
                                    }
                                    res.newlyConqueredLineSections.firstOrNull()?.let { (line, secIdx) ->
                                        expandedLineId = line.id
                                        add("${line.name} ${line.sectionLabel(secIdx)}")
                                    }
                                    res.newlyVisitedStationName?.let { add(it) }
                                }
                                checkInMessage = if (parts.isNotEmpty()) {
                                    "記録しました: ${parts.joinToString(" · ")}"
                                } else {
                                    "現在地は記録済み、または対象エリア外です。"
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF1B4F9C)
                            ),
                            contentPadding = PaddingValues(vertical = 9.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(
                                imageVector = AppIcons.Pin,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(
                                text = "現在地・路線区間を記録",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    checkInMessage?.let { msg ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.92f)
                        )
                    }
                }
                HorizontalDivider(color = borderCol, thickness = 0.7.dp)

                // 3タブ切替
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("市区町村", "路線・区間", "訪問履歴").forEachIndexed { idx, label ->
                        val selected = activeTab == idx
                        val tabBg by androidx.compose.animation.animateColorAsState(
                            targetValue = if (selected) cs.primary else cardBg,
                            animationSpec = androidx.compose.animation.core.tween(160),
                            label = "conquest_tab_bg"
                        )
                        val tabFg by androidx.compose.animation.animateColorAsState(
                            targetValue = if (selected) cs.onPrimary else cs.onSurface,
                            animationSpec = androidx.compose.animation.core.tween(160),
                            label = "conquest_tab_fg"
                        )
                        Surface(
                            onClick = { activeTab = idx },
                            shape = RoundedCornerShape(10.dp),
                            color = tabBg,
                            border = if (selected) null else BorderStroke(0.75.dp, borderCol),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier.padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = tabFg
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = borderCol, thickness = 0.6.dp)

                // タブコンテンツ
                when (activeTab) {
                    0 -> {
                        val prefFilters = listOf("すべて", "東京都", "神奈川県", "埼玉県", "千葉県", "茨城県")
                        val filteredAreas = remember(selectedPrefFilter) {
                            if (selectedPrefFilter == "すべて") ConquestCatalog.AREAS
                            else ConquestCatalog.AREAS.filter { it.prefecture == selectedPrefFilter }
                        }
                        val areasByPref = remember(filteredAreas) { filteredAreas.groupBy { it.prefecture } }

                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item(key = "conquest_mini_map", contentType = "minimap") {
                                ConquestMiniMapCard(
                                    summary = summary,
                                    currentLocation = currentLocation
                                )
                            }
                            item(key = "pref_filter_bar", contentType = "filter") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    for (pf in prefFilters) {
                                        val sel = selectedPrefFilter == pf
                                        Surface(
                                            onClick = { selectedPrefFilter = pf },
                                            shape = RoundedCornerShape(16.dp),
                                            color = if (sel) cs.primary else cardBg,
                                            border = if (sel) null else BorderStroke(0.75.dp, borderCol)
                                        ) {
                                            Text(
                                                text = pf,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Medium,
                                                color = if (sel) cs.onPrimary else cs.onSurface,
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            areasByPref.forEach { (pref, prefAreas) ->
                                val prefTotalSec = prefAreas.sumOf { it.totalSectors }.coerceAtLeast(1)
                                val prefVisitedSec = prefAreas.sumOf { summary.cityProgress(it).visitedSectorIndices.size }
                                val prefPct = prefVisitedSec * 100f / prefTotalSec
                                item(key = "pref_hdr_$pref", contentType = "header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = pref,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "%.1f%% 制覇".format(prefPct),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = goldText
                                        )
                                    }
                                }

                                items(prefAreas, key = { it.id }, contentType = { "city_row" }) { area ->
                                    val prog = summary.cityProgress(area)
                                    val expanded = expandedCityId == area.id
                                    val hasAny = prog.visitedSectorIndices.isNotEmpty()
                                    Surface(
                                        onClick = { expandedCityId = if (expanded) null else area.id },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (hasAny) cs.primaryContainer.copy(alpha = 0.35f) else cardBg,
                                        border = BorderStroke(
                                            0.8.dp,
                                            if (hasAny) gold.copy(alpha = 0.65f) else borderCol
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 11.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = area.name,
                                                    style = MaterialTheme.typography.bodyLarge,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "%.1f%%".format(prog.percent),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (hasAny) goldText else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.width(8.dp))
                                                Text(
                                                    text = "${prog.visitedSectorIndices.size}/${area.totalSectors}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = if (expanded) "▲" else "▼",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            LinearProgressIndicator(
                                                progress = { (prog.percent / 100f).coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(5.dp),
                                                color = if (prog.percent >= 100f) Color(0xFF16A34A) else gold,
                                                trackColor = borderCol
                                            )

                                            if (expanded) {
                                                Spacer(Modifier.height(2.dp))
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "区画タップで切替（${area.gridCols}×${area.gridRows}）",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Surface(
                                                        onClick = {
                                                            summary = ConquestRepository.toggleFullCity(context, area)
                                                            onSummaryChanged()
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = cs.primaryContainer
                                                    ) {
                                                        Text(
                                                            text = if (prog.percent >= 100f) "リセット" else "全市100%",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = cs.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    for (r in 0 until area.gridRows) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                        ) {
                                                            for (c in 0 until area.gridCols) {
                                                                val idx = r * area.gridCols + c
                                                                val hit = idx in prog.visitedSectorIndices
                                                                val dirLabel = ConquestCatalog.sectorDirectionLabel(area, idx)
                                                                Surface(
                                                                    onClick = {
                                                                        summary = ConquestRepository.toggleCitySector(context, area, idx)
                                                                        onSummaryChanged()
                                                                    },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    color = if (hit) gold else (if (isDark) Color(0xFF1F2636) else Color(0xFFEAE6DC)),
                                                                    modifier = Modifier
                                                                        .weight(1f)
                                                                        .height(30.dp)
                                                                ) {
                                                                    Box(contentAlignment = Alignment.Center) {
                                                                        Text(
                                                                            text = if (hit) "✓ $dirLabel" else dirLabel,
                                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                                            fontWeight = if (hit) FontWeight.Bold else FontWeight.Normal,
                                                                            color = if (hit) Color(0xFF0E1117) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                            maxLines = 1
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    1 -> {
                        val linesByGroup = remember { ConquestCatalog.LINES.groupBy { it.operatorGroup } }
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            linesByGroup.forEach { (group, groupLines) ->
                                val groupTotalSec = groupLines.sumOf { it.totalSections }.coerceAtLeast(1)
                                val groupRiddenSec = groupLines.sumOf { summary.lineProgress(it).riddenSectionIndices.size }
                                val groupPct = groupRiddenSec * 100f / groupTotalSec
                                item(key = "line_hdr_$group", contentType = "header") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 6.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = group,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = "$groupRiddenSec / $groupTotalSec 区間（%.1f%%）".format(groupPct),
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = goldText
                                        )
                                    }
                                }
                                items(groupLines, key = { it.id }, contentType = { "line_row" }) { line ->
                                    val prog = summary.lineProgress(line)
                                    val hasAny = prog.riddenSectionIndices.isNotEmpty()
                                    val expanded = expandedLineId == line.id
                                    val bmp = remember(line.iconKey) {
                                        TrainFrontIconResolver.loadBitmap(context, line.iconKey)?.asImageBitmap()
                                    }
                                    Surface(
                                        onClick = { expandedLineId = if (expanded) null else line.id },
                                        shape = RoundedCornerShape(16.dp),
                                        color = if (hasAny) cs.primaryContainer.copy(alpha = 0.35f) else cardBg,
                                        border = BorderStroke(
                                            0.8.dp,
                                            if (hasAny) gold.copy(alpha = 0.7f) else borderCol
                                        )
                                    ) {
                                        Column(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                if (bmp != null) {
                                                    Image(
                                                        bitmap = bmp,
                                                        contentDescription = line.name,
                                                        contentScale = ContentScale.Fit,
                                                        modifier = Modifier
                                                            .size(32.dp)
                                                            .alpha(if (hasAny) 1f else 0.35f)
                                                    )
                                                } else {
                                                    Text("🚃", fontSize = 20.sp)
                                                }
                                                Spacer(Modifier.width(10.dp))
                                                Text(
                                                    text = line.name,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                Text(
                                                    text = "%.1f%%".format(prog.percent),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (hasAny) goldText else MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.width(6.dp))
                                                Text(
                                                    text = "${prog.riddenSectionIndices.size}/${line.totalSections}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.width(5.dp))
                                                Text(
                                                    text = if (expanded) "▲" else "▼",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            LinearProgressIndicator(
                                                progress = { (prog.percent / 100f).coerceIn(0f, 1f) },
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .height(5.dp),
                                                color = if (prog.percent >= 100f) Color(0xFF16A34A) else gold,
                                                trackColor = borderCol
                                            )

                                            if (expanded) {
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "区間タップで乗車済切替（GPS通過で自動点灯）",
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    Surface(
                                                        onClick = {
                                                            summary = ConquestRepository.toggleFullLine(context, line)
                                                            onSummaryChanged()
                                                        },
                                                        shape = RoundedCornerShape(8.dp),
                                                        color = cs.primaryContainer
                                                    ) {
                                                        Text(
                                                            text = if (prog.percent >= 100f) "リセット" else "全区間100%",
                                                            style = MaterialTheme.typography.labelSmall,
                                                            color = cs.onPrimaryContainer,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }

                                                // 2列の駅間区間チップ一覧
                                                val secIndices = (0 until line.totalSections).toList()
                                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                                    secIndices.chunked(2).forEach { pair ->
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                                                        ) {
                                                            pair.forEach { secIdx ->
                                                                val hit = secIdx in prog.riddenSectionIndices
                                                                Surface(
                                                                    onClick = {
                                                                        summary = ConquestRepository.toggleLineSection(context, line, secIdx)
                                                                        onSummaryChanged()
                                                                    },
                                                                    shape = RoundedCornerShape(8.dp),
                                                                    color = if (hit) gold else (if (isDark) Color(0xFF1F2636) else Color(0xFFEAE6DC)),
                                                                    modifier = Modifier
                                                                        .weight(1f)
                                                                        .height(30.dp)
                                                                ) {
                                                                    Box(
                                                                        modifier = Modifier.padding(horizontal = 6.dp),
                                                                        contentAlignment = Alignment.Center
                                                                    ) {
                                                                        Text(
                                                                            text = (if (hit) "✓ " else "") + line.sectionLabel(secIdx),
                                                                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                                                            fontWeight = if (hit) FontWeight.Bold else FontWeight.Normal,
                                                                            color = if (hit) Color(0xFF0E1117) else MaterialTheme.colorScheme.onSurfaceVariant,
                                                                            maxLines = 1,
                                                                            overflow = TextOverflow.Ellipsis
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                            if (pair.size == 1) Spacer(Modifier.weight(1f))
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp),
                            contentPadding = PaddingValues(vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (summary.visitedPlaces.isEmpty()) {
                                item(key = "empty_log") {
                                    Text(
                                        text = "GPSをオンにして移動すると、訪問した駅・地域・路線が自動記録されます。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.padding(14.dp)
                                    )
                                }
                            } else {
                                items(summary.visitedPlaces, key = { "visit_$it" }, contentType = { "visit_row" }) { place ->
                                    Surface(
                                        shape = RoundedCornerShape(14.dp),
                                        color = cardBg,
                                        border = BorderStroke(0.8.dp, borderCol)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = place,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 関東・茨城66市区町村の訪問進捗を可視化するミニマップ
 */
@Composable
private fun ConquestMiniMapCard(
    summary: ConquestSummary,
    currentLocation: Pair<Double, Double>?
) {
    val cs = MaterialTheme.colorScheme
    val gridColor = cs.outlineVariant.copy(alpha = 0.35f)
    val visitedColor = cs.primary
    val completeColor = Color(0xFF16A34A)
    val unvisitedColor = cs.outlineVariant

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cs.surface,
        border = BorderStroke(0.8.dp, cs.outlineVariant.copy(alpha = 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "市区町村マップ",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
                Text(
                    text = "訪問済みに応じて点灯",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = cs.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(144.dp)
            ) {
                val minLat = 35.15
                val maxLat = 36.70
                val minLon = 138.95
                val maxLon = 140.75
                val pad = 12.dp.toPx()
                val w = (size.width - pad * 2).coerceAtLeast(1f)
                val h = (size.height - pad * 2).coerceAtLeast(1f)

                fun project(lat: Double, lon: Double): Offset {
                    val x = pad + (((lon - minLon) / (maxLon - minLon)).toFloat().coerceIn(0f, 1f)) * w
                    val y = pad + (1f - ((lat - minLat) / (maxLat - minLat)).toFloat().coerceIn(0f, 1f)) * h
                    return Offset(x, y)
                }

                for (i in 1..3) {
                    val gx = pad + w * (i / 4f)
                    val gy = pad + h * (i / 4f)
                    drawLine(gridColor, Offset(gx, pad), Offset(gx, pad + h), 1f)
                    drawLine(gridColor, Offset(pad, gy), Offset(pad + w, gy), 1f)
                }

                for (area in ConquestCatalog.AREAS) {
                    val pt = project(area.lat, area.lon)
                    val pct = summary.cityProgress(area).percent
                    if (pct > 0f) {
                        val ratio = (pct / 100f).coerceIn(0.2f, 1f)
                        drawCircle(visitedColor.copy(alpha = 0.22f * ratio), radius = (6f + 6f * ratio).dp.toPx(), center = pt)
                        drawCircle(
                            color = if (pct >= 100f) completeColor else visitedColor,
                            radius = (3.2f + 2f * ratio).dp.toPx(),
                            center = pt
                        )
                    } else {
                        drawCircle(unvisitedColor, radius = 2.6.dp.toPx(), center = pt)
                    }
                }

                if (currentLocation != null) {
                    val curPt = project(currentLocation.first, currentLocation.second)
                    drawCircle(Color(0xFF2563EB), radius = 5.dp.toPx(), center = curPt)
                    drawCircle(Color.White, radius = 2.2.dp.toPx(), center = curPt)
                }
            }
        }
    }
}
