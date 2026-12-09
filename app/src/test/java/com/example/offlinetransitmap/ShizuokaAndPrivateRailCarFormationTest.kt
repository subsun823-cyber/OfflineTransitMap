package com.example.offlinetransitmap

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class ShizuokaAndPrivateRailCarFormationTest {

    private fun dummyLeg(
        lineName: String,
        operatorLabel: String = "",
        trainType: String = "普通",
        fromName: String = "",
        toName: String = "",
        headsign: String = toName
    ): RouteLeg = RouteLeg(
        isWalk = false,
        fromName = fromName,
        toName = toName,
        depTime = LocalDateTime.of(2026, 12, 8, 10, 0),
        arrTime = LocalDateTime.of(2026, 12, 8, 10, 20),
        operatorLabel = operatorLabel,
        lineName = lineName,
        headsign = headsign,
        trainType = trainType
    )

    @Test
    fun gotembaLineUses315Series4CarsAndLtdExpFujisanUsesMse6Cars() {
        // 御殿場線 普通: 315系 4両編成
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("御殿場線", "普通", false, "御殿場", "沼津", "JR東海"))
        assertEquals(4, resolveRealisticCarCount(dummyLeg("御殿場線", "JR東海", "普通", "御殿場", "沼津")))
        assertEquals(
            "jr_central_315",
            TrainPhotoResolver.resolvePhotoKey("御殿場", emptyList(), "御殿場線", emptyList())
        )
        assertEquals("jr_central_315", TrainFrontIconResolver.resolveIconKey("御殿場線", "JR東海", "普通"))
        assertEquals(
            "315系",
            resolveTrainSideViewSpec("御殿場線", "JR東海", Color(0xFF3E7B3A), "普通", "沼津").seriesLabel
        )

        // 御殿場線 特急ふじさん: 小田急60000形 MSE 6両編成
        assertEquals(6, PlatformAndCarResolver.resolveCarCount("御殿場線特急（ふじさん）", "特急", false, "御殿場", "新宿", "JR東海"))
        assertEquals(6, PlatformAndCarResolver.resolveCarCount("御殿場線", "特急ふじさん", false, "松田", "御殿場", "JR東海"))
        assertEquals(6, resolveRealisticCarCount(dummyLeg("御殿場線特急（ふじさん）", "JR東海", "特急", "御殿場", "新宿")))
        assertEquals(
            "odakyu_mse",
            TrainPhotoResolver.resolvePhotoKey("御殿場", emptyList(), "御殿場線特急（ふじさん）", emptyList())
        )
        assertEquals("odakyu_romancecar", TrainFrontIconResolver.resolveIconKey("御殿場線特急（ふじさん）", "JR東海", "特急"))
        assertEquals(
            "60000形 MSE",
            resolveTrainSideViewSpec("御殿場線特急（ふじさん）", "JR東海", Color(0xFF0284C7), "特急", "新宿").seriesLabel
        )
    }

    @Test
    fun shizuokaAndGatewayLinesHaveAccurateCarCountsAndBackgroundPhotos() {
        // 身延線
        assertEquals(2, PlatformAndCarResolver.resolveCarCount("身延線", "普通", false, "富士宮", "甲府", "JR東海"))
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("特急ふじかわ", "特急", false, "富士", "甲府", "JR東海"))
        assertEquals("jr_central_313", TrainPhotoResolver.resolvePhotoKey("富士宮", emptyList(), "身延線", emptyList()))
        assertEquals("jr_central_373", TrainPhotoResolver.resolvePhotoKey("富士", emptyList(), "特急ふじかわ", emptyList()))

        // 静岡・伊豆・箱根・富士急 私鉄各線
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("伊豆急行線", "普通", false, "伊豆高原", "伊豆急下田", "伊豆急行"))
        assertEquals(9, PlatformAndCarResolver.resolveCarCount("特急踊り子（伊豆急行線）", "特急", false, "伊東", "伊豆急下田", "伊豆急行"))
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("駿豆線", "普通", false, "三島", "修善寺", "伊豆箱根鉄道"))
        assertEquals(5, PlatformAndCarResolver.resolveCarCount("特急踊り子（駿豆線）", "特急", false, "三島", "修善寺", "伊豆箱根鉄道"))
        assertEquals(2, PlatformAndCarResolver.resolveCarCount("静岡清水線", "普通", false, "新静岡", "新清水", "静岡鉄道"))
        assertEquals(1, PlatformAndCarResolver.resolveCarCount("岳南線", "普通", false, "吉原", "岳南江尾", "岳南電車"))
        assertEquals(2, PlatformAndCarResolver.resolveCarCount("大井川本線", "普通", false, "金谷", "家山", "大井川鐵道"))
        assertEquals(1, PlatformAndCarResolver.resolveCarCount("天竜浜名湖線", "普通", false, "掛川", "新所原", "天竜浜名湖鉄道"))
        assertEquals(2, PlatformAndCarResolver.resolveCarCount("遠州鉄道線", "普通", false, "新浜松", "西鹿島", "遠州鉄道"))
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("富士急行線", "普通", false, "大月", "河口湖", "富士急行"))
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("箱根登山電車", "普通", false, "箱根湯本", "強羅", "小田急箱根"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("箱根登山電車", "普通", false, "小田原", "箱根湯本", "小田急箱根"))
        assertEquals(3, PlatformAndCarResolver.resolveCarCount("大雄山線", "普通", false, "小田原", "大雄山", "伊豆箱根鉄道"))

        // 背景写真キーの検証
        assertEquals("izuhakone_sunzu", TrainPhotoResolver.resolvePhotoKey("三島広小路", emptyList(), "駿豆線", emptyList()))
        assertEquals("shizutetsu_a3000", TrainPhotoResolver.resolvePhotoKey("新静岡", emptyList(), "静岡清水線", emptyList()))
        assertEquals("gakunan_7000", TrainPhotoResolver.resolvePhotoKey("吉原", emptyList(), "岳南線", emptyList()))
        assertEquals("oigawa_railway", TrainPhotoResolver.resolvePhotoKey("新金谷", emptyList(), "大井川本線", emptyList()))
        assertEquals("tenhama_th2100", TrainPhotoResolver.resolvePhotoKey("天竜二俣", emptyList(), "天竜浜名湖線", emptyList()))
        assertEquals("entetsu_2000", TrainPhotoResolver.resolvePhotoKey("新浜松", emptyList(), "遠州鉄道線", emptyList()))
        assertEquals("fujikyu_6000", TrainPhotoResolver.resolvePhotoKey("富士山", emptyList(), "富士急行線", emptyList()))
        assertEquals("hakone_tozan", TrainPhotoResolver.resolvePhotoKey("強羅", emptyList(), "箱根登山電車", emptyList()))
        assertEquals("izuhakone_daiyuzan", TrainPhotoResolver.resolvePhotoKey("大雄山", emptyList(), "大雄山線", emptyList()))
    }

    @Test
    fun kantoPrivateRailFormationsAreAccurate() {
        // 京王
        assertEquals(2, PlatformAndCarResolver.resolveCarCount("京王競馬場線", "各停", false, "東府中", "府中競馬正門前", "京王電鉄"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("京王動物園線", "各停", false, "高幡不動", "多摩動物公園", "京王電鉄"))
        assertEquals(5, PlatformAndCarResolver.resolveCarCount("京王井の頭線", "急行", false, "渋谷", "吉祥寺", "京王電鉄"))
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("京王線", "各駅停車", false, "調布", "新宿", "京王電鉄"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("京王線", "特急", false, "高尾山口", "新宿", "京王電鉄"))

        // 東急・西武・東武・京急・京成・小田急
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("東急東横線", "各駅停車", false, "渋谷", "横浜", "東急電鉄"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("東急東横線", "特急", false, "渋谷", "元町・中華街", "東急電鉄"))
        assertEquals(4, resolveRealisticCarCount(dummyLeg("西武多摩湖線", "西武鉄道", "各停", "国分寺", "多摩湖")))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("京急大師線", "普通", false, "京急川崎", "小島新田", "京浜急行電鉄"))
        assertEquals(6, PlatformAndCarResolver.resolveCarCount("京急本線", "普通", false, "品川", "浦賀", "京浜急行電鉄"))
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("京急本線", "快特", false, "品川", "三崎口", "京浜急行電鉄"))
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("京成金町線", "普通", false, "京成高砂", "京成金町", "京成電鉄"))
        assertEquals(6, PlatformAndCarResolver.resolveCarCount("東武日光線", "特急スペーシアX", false, "浅草", "東武日光", "東武鉄道"))
        assertEquals(6, PlatformAndCarResolver.resolveCarCount("小田急江ノ島線", "各駅停車", false, "藤沢", "片瀬江ノ島", "小田急電鉄"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("小田急小田原線", "快速急行", false, "新宿", "小田原", "小田急電鉄"))
    }

    @Test
    fun allNewlyAddedTrainPhotosExistAsValidJpegs() {
        val photoDir = listOf(
            File("src/main/assets/train_photos"),
            File("app/src/main/assets/train_photos")
        ).firstOrNull { it.isDirectory } ?: error("assets/train_photos dir not found")

        val newKeys = listOf(
            "jr_central_315", "odakyu_mse", "izuhakone_sunzu", "shizutetsu_a3000",
            "gakunan_7000", "oigawa_railway", "tenhama_th2100", "entetsu_2000",
            "fujikyu_6000", "hakone_tozan", "izuhakone_daiyuzan"
        )
        for (k in newKeys) {
            val f = File(photoDir, "$k.jpg")
            assertTrue("Missing train photo: ${f.path}", f.isFile && f.length() > 10_000L)
            val hdr = f.inputStream().use { it.readNBytes(2) }
            assertEquals("Invalid JPEG header for $k.jpg", 0xFF.toByte(), hdr[0])
            assertEquals("Invalid JPEG header for $k.jpg", 0xD8.toByte(), hdr[1])
        }
    }

    @Test
    fun keioSagamiharaLine_isNeverMisclassifiedAsJrSagamiLine() {
        // 1. 両数判定: 橋本発・橋本行の京王相模原線（"相模原線" / "京王相模原線"）がJR相模線4両へ誤判定されないこと
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("相模原線", "各駅停車", false, "調布", "橋本", "京王電鉄"))
        assertEquals(8, PlatformAndCarResolver.resolveCarCount("相模原線", "各駅停車", false, "橋本", "新宿", ""))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("京王相模原線", "特急", false, "橋本", "新宿", "京王電鉄"))
        assertEquals(10, PlatformAndCarResolver.resolveCarCount("相模原線", "区間急行", false, "調布", "本八幡", "京王電鉄"))
        // 本物のJR相模線は引き続き4両
        assertEquals(4, PlatformAndCarResolver.resolveCarCount("相模線", "各駅停車", false, "橋本", "茅ケ崎", "JR東日本"))

        // 2. 背景車両写真: 橋本駅で相模原線を選択した際にJR相模線(sagami_e131)にならず京王(keio_line)になること
        val hashimotoLines = listOf(
            StationLine("京王相模原線", 0xFFDD0077, "京王電鉄"),
            StationLine("相模線", 0xFF009793, "JR東日本"),
            StationLine("横浜線", 0xFF80C241, "JR東日本")
        )
        assertEquals("keio_line", TrainPhotoResolver.resolvePhotoKey("橋本駅", hashimotoLines, "相模原線", emptyList()))
        assertEquals("keio_line", TrainPhotoResolver.resolvePhotoKey("橋本駅", hashimotoLines, "京王相模原線", emptyList()))
        assertEquals("sagami_e131", TrainPhotoResolver.resolvePhotoKey("橋本駅", hashimotoLines, "相模線", emptyList()))

        // 3. 車内LCD路線テーマ: "相模原線"（京王冠称なし）が相模線ティールではなく京王KOピンクになること
        val sagamiharaTheme = resolveTrainLineTheme("相模原線", "", 0L)
        assertEquals("KO", sagamiharaTheme.linePrefix)
        assertTrue(sagamiharaTheme.isCircleBadge)
        val sagamiTheme = resolveTrainLineTheme("相模線", "JR東日本", 0L)
        assertEquals("", sagamiTheme.linePrefix)

        // 4. JR東日本リアルタイム路線キー: 相模原線・京王相模原線が "sagami" にならないこと
        assertTrue(JrEastRealtimeManager.canonicalJrLineKey("相模原線") != "sagami")
        assertTrue(JrEastRealtimeManager.canonicalJrLineKey("京王相模原線") != "sagami")
        assertEquals("sagami", JrEastRealtimeManager.canonicalJrLineKey("相模線"))

        // 5. 正面アイコン＆LCDイントロ側面図: "相模原線" が京王車両になること
        assertEquals("keio_9000", TrainFrontIconResolver.resolveIconKey(lineName = "相模原線"))
        assertEquals("sagami", TrainFrontIconResolver.resolveIconKey(lineName = "相模線"))
        assertEquals("KEIO 9000", resolveTrainSideViewSpec("相模原線", "", androidx.compose.ui.graphics.Color(0xFFDD0077), "各駅停車", "橋本").seriesLabel)
    }
}
