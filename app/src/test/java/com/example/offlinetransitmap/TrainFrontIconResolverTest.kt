package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class TrainFrontIconResolverTest {

    @Test
    fun allReferencedIconAssetsExistAsValidPngs() {
        val assetDir = listOf(
            File("src/main/assets/train_front_icons"),
            File("app/src/main/assets/train_front_icons")
        ).firstOrNull { it.isDirectory }
            ?: error("assets/train_front_icons directory not found")

        val allBusKeys = setOf(
            TrainFrontIconResolver.BUS_NISHITOKYO_KEY,
            TrainFrontIconResolver.BUS_KEIO_KEY,
            TrainFrontIconResolver.BUS_KANACHU_KEY
        )
        for (key in TrainFrontIconResolver.ALL_ICON_KEYS + allBusKeys) {
            val f = File(assetDir, "$key.png")
            assertTrue("Missing train front icon asset: ${f.path}", f.isFile && f.length() > 100L)
            val header = f.inputStream().use { it.readNBytes(8) }
            assertEquals("Invalid PNG header for $key.png", 0x89.toByte(), header[0])
            assertEquals("Invalid PNG header for $key.png", 'P'.code.toByte(), header[1])
            assertEquals("Invalid PNG header for $key.png", 'N'.code.toByte(), header[2])
            assertEquals("Invalid PNG header for $key.png", 'G'.code.toByte(), header[3])
        }
    }

    @Test
    fun resolvesJrEastLinesAndSubSectionsAccurately() {
        assertEquals("yamanote", TrainFrontIconResolver.resolveIconKey("JR山手線"))
        assertEquals("chuo_rapid", TrainFrontIconResolver.resolveIconKey("JR中央線(快速)"))
        assertEquals("chuo_rapid", TrainFrontIconResolver.resolveIconKey("JR青梅線"))
        assertEquals("chuo_main_211", TrainFrontIconResolver.resolveIconKey("JR中央本線"))
        assertEquals("chuo_e353", TrainFrontIconResolver.resolveIconKey("JR中央線", trainType = "特急あずさ"))
        assertEquals("chuo_sobu_local", TrainFrontIconResolver.resolveIconKey("JR中央・総武線"))
        assertEquals("sobu_yokosuka_rapid", TrainFrontIconResolver.resolveIconKey("JR横須賀線"))
        assertEquals("sobu_yokosuka_rapid", TrainFrontIconResolver.resolveIconKey("JR総武線快速"))
        assertEquals("keihin_tohoku", TrainFrontIconResolver.resolveIconKey("JR京浜東北線"))
        assertEquals("shonan_tokaido", TrainFrontIconResolver.resolveIconKey("JR湘南新宿ライン"))
        assertEquals("saikyo_kawagoe", TrainFrontIconResolver.resolveIconKey("JR埼京線"))
        assertEquals("saikyo_kawagoe", TrainFrontIconResolver.resolveIconKey("JR川越線", fromName = "大宮", toName = "川越"))
        assertEquals("hachiko_south", TrainFrontIconResolver.resolveIconKey("JR川越線", fromName = "川越", toName = "高麗川", headsign = "高麗川"))
        assertEquals("hachiko_south", TrainFrontIconResolver.resolveIconKey("JR八高線", fromName = "八王子", toName = "拝島"))
        assertEquals("hachiko_north", TrainFrontIconResolver.resolveIconKey("JR八高線", fromName = "高麗川", toName = "寄居", headsign = "高崎"))
        assertEquals("yokohama", TrainFrontIconResolver.resolveIconKey("JR横浜線"))
        assertEquals("nambu", TrainFrontIconResolver.resolveIconKey("JR南武線"))
        assertEquals("musashino", TrainFrontIconResolver.resolveIconKey("JR武蔵野線"))
        assertEquals("keiyo", TrainFrontIconResolver.resolveIconKey("JR京葉線"))
        assertEquals("sagami", TrainFrontIconResolver.resolveIconKey("JR相模線"))
        assertEquals("tsurumi", TrainFrontIconResolver.resolveIconKey("JR鶴見線"))
        assertEquals("joban_e531", TrainFrontIconResolver.resolveIconKey("JR常磐線"))
        assertEquals("joban_e531", TrainFrontIconResolver.resolveIconKey("JR水戸線"))
        assertEquals("joban_rapid_e231", TrainFrontIconResolver.resolveIconKey("JR常磐線快速"))
        assertEquals("joban_local_e233", TrainFrontIconResolver.resolveIconKey("JR常磐線各駅停車"))
        assertEquals("joban_e657", TrainFrontIconResolver.resolveIconKey("JR常磐線", trainType = "特急ひたち"))
        assertEquals("suigun_e130", TrainFrontIconResolver.resolveIconKey("JR水郡線"))
        assertEquals("boso_e131", TrainFrontIconResolver.resolveIconKey("JR鹿島線"))
        assertEquals("boso_209", TrainFrontIconResolver.resolveIconKey("JR内房線"))
        assertEquals("shonan_tokaido", TrainFrontIconResolver.resolveIconKey("東海道線", operatorLabel = "JR東日本", fromName = "東京", toName = "熱海"))

        // JR東海 在来線（東海道本線・身延線 313系 / 御殿場線 315系 / 御殿場線特急ふじさん MSE / 373系 / 285系）
        assertEquals("jr_central_313", TrainFrontIconResolver.resolveIconKey("東海道本線", operatorLabel = "JR東海", fromName = "熱海", toName = "静岡"))
        assertEquals("jr_central_313", TrainFrontIconResolver.resolveIconKey("東海道本線", fromName = "沼津", toName = "富士"))
        assertEquals("jr_central_315", TrainFrontIconResolver.resolveIconKey("御殿場線"))
        assertEquals("odakyu_romancecar", TrainFrontIconResolver.resolveIconKey("御殿場線特急（ふじさん）", trainType = "特急"))
        assertEquals("jr_central_313", TrainFrontIconResolver.resolveIconKey("身延線"))
        assertEquals("jr_central_373", TrainFrontIconResolver.resolveIconKey("身延線", trainType = "特急ふじかわ"))
        assertEquals("jr_central_373", TrainFrontIconResolver.resolveIconKey("ホームライナー", operatorLabel = "JR東海"))
        assertEquals("sunrise_285", TrainFrontIconResolver.resolveIconKey("サンライズ出雲・瀬戸", operatorLabel = "JR東海"))
    }

    @Test
    fun resolvesMetroToeiPrivateAndLocalLinesAccurately() {
        assertEquals("metro_ginza", TrainFrontIconResolver.resolveIconKey("東京メトロ銀座線"))
        assertEquals("metro_marunouchi", TrainFrontIconResolver.resolveIconKey("東京メトロ丸ノ内線"))
        assertEquals("metro_hibiya", TrainFrontIconResolver.resolveIconKey("東京メトロ日比谷線"))
        assertEquals("metro_tozai", TrainFrontIconResolver.resolveIconKey("東京メトロ東西線"))
        assertEquals("metro_chiyoda", TrainFrontIconResolver.resolveIconKey("東京メトロ千代田線"))
        assertEquals("metro_yurakucho", TrainFrontIconResolver.resolveIconKey("東京メトロ副都心線"))
        assertEquals("metro_hanzomon", TrainFrontIconResolver.resolveIconKey("東京メトロ半蔵門線"))
        assertEquals("metro_namboku", TrainFrontIconResolver.resolveIconKey("東京メトロ南北線"))

        assertEquals("toei_asakusa", TrainFrontIconResolver.resolveIconKey("都営浅草線"))
        assertEquals("toei_mita", TrainFrontIconResolver.resolveIconKey("都営三田線"))
        assertEquals("toei_shinjuku", TrainFrontIconResolver.resolveIconKey("都営新宿線"))
        assertEquals("toei_oedo", TrainFrontIconResolver.resolveIconKey("都営大江戸線"))
        assertEquals("toei_arakawa", TrainFrontIconResolver.resolveIconKey("東京さくらトラム（都電荒川線）"))
        assertEquals("toei_toneri", TrainFrontIconResolver.resolveIconKey("日暮里・舎人ライナー"))

        assertEquals("keio_8000", TrainFrontIconResolver.resolveIconKey("京王高尾線"))
        assertEquals("keio_9000", TrainFrontIconResolver.resolveIconKey("京王相模原線"))
        assertEquals("keio_5000", TrainFrontIconResolver.resolveIconKey("京王線", trainType = "京王ライナー"))
        assertEquals("keio_inokashira", TrainFrontIconResolver.resolveIconKey("京王井の頭線"))
        assertEquals("odakyu_5000", TrainFrontIconResolver.resolveIconKey("小田急小田原線"))
        assertEquals("odakyu_romancecar", TrainFrontIconResolver.resolveIconKey("小田急線", trainType = "特急ロマンスカー"))
        assertEquals("seibu_40000", TrainFrontIconResolver.resolveIconKey("西武池袋線"))
        assertEquals("seibu_laview", TrainFrontIconResolver.resolveIconKey("西武池袋線", trainType = "特急ラビュー"))
        assertEquals("seibu_chichibu", TrainFrontIconResolver.resolveIconKey("西武秩父線"))
        assertEquals("seibu_yamaguchi", TrainFrontIconResolver.resolveIconKey("西武山口線"))
        assertEquals("tobu_skytree", TrainFrontIconResolver.resolveIconKey("東武スカイツリーライン"))
        assertEquals("tobu_tojo", TrainFrontIconResolver.resolveIconKey("東武東上線"))
        assertEquals("tobu_8000", TrainFrontIconResolver.resolveIconKey("東武越生線"))
        assertEquals("tobu_noda", TrainFrontIconResolver.resolveIconKey("東武アーバンパークライン"))
        assertEquals("tobu_spacia", TrainFrontIconResolver.resolveIconKey("東武日光線", trainType = "特急スペーシアX"))
        assertEquals("tokyu_toyoko", TrainFrontIconResolver.resolveIconKey("東急東横線"))
        assertEquals("tokyu_denentoshi", TrainFrontIconResolver.resolveIconKey("東急田園都市線"))
        assertEquals("tokyu_meguro", TrainFrontIconResolver.resolveIconKey("東急目黒線"))
        assertEquals("tokyu_oimachi", TrainFrontIconResolver.resolveIconKey("東急大井町線"))
        assertEquals("tokyu_ikegami", TrainFrontIconResolver.resolveIconKey("東急池上線"))
        assertEquals("keikyu_2100", TrainFrontIconResolver.resolveIconKey("京急本線", trainType = "快特"))
        assertEquals("keikyu_1000", TrainFrontIconResolver.resolveIconKey("京急空港線", trainType = "普通"))
        assertEquals("keisei_skyliner", TrainFrontIconResolver.resolveIconKey("京成本線", trainType = "スカイライナー"))
        assertEquals("keisei_3000", TrainFrontIconResolver.resolveIconKey("京成本線"))
        assertEquals("sotetsu_12000", TrainFrontIconResolver.resolveIconKey("相鉄・JR直通線"))
        assertEquals("sotetsu_20000", TrainFrontIconResolver.resolveIconKey("相鉄新横浜線"))

        assertEquals("tx_2000", TrainFrontIconResolver.resolveIconKey("つくばエクスプレス"))
        assertEquals("kantetsu_joso", TrainFrontIconResolver.resolveIconKey("関東鉄道常総線"))
        assertEquals("kantetsu_ryugasaki", TrainFrontIconResolver.resolveIconKey("関東鉄道竜ヶ崎線"))
        assertEquals("kashima_rinkai", TrainFrontIconResolver.resolveIconKey("鹿島臨海鉄道大洗鹿島線"))
        assertEquals("hitachinaka_minato", TrainFrontIconResolver.resolveIconKey("ひたちなか海浜鉄道湊線"))
    }

    @Test
    fun returnsNullForBusesAndWalks() {
        assertNull(TrainFrontIconResolver.resolveIconKey("都営バス 都01系統", operatorLabel = "東京都交通局"))
        assertNull(TrainFrontIconResolver.resolveIconKey("西東京バス 陣01系統"))
        assertNull(TrainFrontIconResolver.resolveIconKey("茨城交通 水戸駅北口〜大洗", operatorLabel = "茨城交通"))
    }
}
