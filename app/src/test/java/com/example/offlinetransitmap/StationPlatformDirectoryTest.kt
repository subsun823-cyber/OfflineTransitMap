package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDateTime

class StationPlatformDirectoryTest {

    @Test
    fun yamanoteAndKeihinTohokuResolveExactFixedPlatforms() {
        // 山手線（渋谷・恵比寿・新宿・東京・品川）
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("渋谷", "山手線", "新宿・池袋方面", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("渋谷", "山手線", "品川・東京方面", null, false))
        assertEquals("15番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "池袋・上野方面", null, false))
        assertEquals("14番線", PlatformAndCarResolver.resolvePlatform("新宿", "山手線", "渋谷・品川方面", null, false))
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("東京", "山手線", "品川・渋谷方面", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("東京", "山手線", "上野・池袋方面", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("品川", "山手線", "渋谷・新宿方面", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("品川", "山手線", "東京・上野方面", null, false))

        // 京浜東北線・根岸線
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("東京", "京浜東北線・根岸線", "大船", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("東京", "京浜東北線・根岸線", "大宮", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("大井町", "京浜東北線・根岸線", "横浜", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("大井町", "京浜東北線・根岸線", "南浦和", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("横浜", "京浜東北線・根岸線", "磯子", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("横浜", "京浜東北線・根岸線", "大宮", null, false))
    }

    @Test
    fun jrCommuterAndTokaidoFixedPlatformStationsResolveAccurately() {
        // 中央線快速（東側）＆中央・総武各駅停車（緩行線）
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("吉祥寺", "中央線快速", "高尾", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("吉祥寺", "中央線快速", "東京", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("吉祥寺", "中央・総武各駅停車", "三鷹", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("吉祥寺", "中央・総武各駅停車", "千葉", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("御茶ノ水", "中央線快速", "高尾", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("御茶ノ水", "中央線快速", "東京", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("御茶ノ水", "中央・総武各駅停車", "三鷹", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("御茶ノ水", "中央・総武各駅停車", "津田沼", null, false))
        assertEquals("13番線", PlatformAndCarResolver.resolvePlatform("新宿", "中央・総武各駅停車", "千葉", null, false))
        assertEquals("16番線", PlatformAndCarResolver.resolvePlatform("新宿", "中央・総武各駅停車", "三鷹", null, false))

        // 青梅線・五日市線（単式含む）
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("昭島", "青梅線", "青梅", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("昭島", "青梅線", "東京", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("日向和田", "青梅線", "奥多摩", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("熊川", "五日市線", "拝島", null, false))

        // 南武線・武蔵野線・横須賀線・横浜線・埼京線
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "南武線", "立川", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "南武線", "川崎", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "横須賀線", "久里浜", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "横須賀線", "千葉", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("西国分寺", "武蔵野線", "西船橋", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("西国分寺", "武蔵野線", "府中本町", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("西国分寺", "中央線快速", "高尾", null, false))
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("新横浜", "横浜線", "八王子", null, false))
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("新横浜", "横浜線", "東神奈川", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("渋谷", "埼京線・川越線", "川越", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("渋谷", "埼京線・川越線", "新木場", null, false))

        // JR東海 東海道本線
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("東静岡", "東海道本線", "浜松", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("東静岡", "東海道本線", "熱海", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("西焼津", "東海道本線", "浜松", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("西焼津", "東海道本線", "静岡", null, false))
    }

    @Test
    fun metroAndToeiTransferStationsResolveLineSpecificPlatformsWithoutCollision() {
        // 銀座駅（銀座線1・2 / 丸ノ内線3・4 / 日比谷線5・6）
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("銀座", "銀座線", "浅草", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("銀座", "銀座線", "渋谷", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("銀座", "丸ノ内線", "荻窪", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("銀座", "丸ノ内線", "池袋", null, false))
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("銀座", "日比谷線", "北千住", null, false))
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("銀座", "日比谷線", "中目黒", null, false))

        // 大手町駅（丸ノ内1・2 / 東西3・4 / 千代田5・6 / 半蔵門7・8）
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("大手町", "東西線", "東葉勝田台", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("大手町", "東西線", "三鷹", null, false))
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("大手町", "千代田線", "代々木上原", null, false))
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("大手町", "千代田線", "我孫子", null, false))
        assertEquals("7番線", PlatformAndCarResolver.resolvePlatform("大手町", "半蔵門線", "中央林間", null, false))
        assertEquals("8番線", PlatformAndCarResolver.resolvePlatform("大手町", "半蔵門線", "久喜", null, false))

        // 表参道（銀座3・6 / 半蔵門4・5 / 千代田1・2）
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("表参道", "銀座線", "浅草", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("表参道", "半蔵門線", "渋谷", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("表参道", "千代田線", "綾瀬", null, false))

        // 都営地下鉄（三田・大門・森下・春日・新宿西口・九段下）
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("三田", "都営浅草線", "成田空港", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("三田", "都営三田線", "西高島平", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("大門", "都営大江戸線", "両国", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("大門", "都営大江戸線", "六本木", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("春日", "都営大江戸線", "都庁前", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("春日", "都営大江戸線", "両国", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("新宿西口", "都営大江戸線", "光が丘", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("新宿西口", "都営大江戸線", "飯田橋", null, false))
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("新宿", "都営大江戸線", "六本木", null, false))
        assertEquals("7番線", PlatformAndCarResolver.resolvePlatform("新宿", "都営大江戸線", "光が丘", null, false))
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("九段下", "都営新宿線", "橋本", null, false))
        assertEquals("6番線", PlatformAndCarResolver.resolvePlatform("九段下", "都営新宿線", "本八幡", null, false))
    }

    @Test
    fun privateRailwaysResolveDirectionAndThroughServicePlatformsAccurately() {
        // 京王電鉄
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("明大前", "京王線", "京王八王子", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("明大前", "京王線", "新宿", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("南大沢", "相模原線", "橋本", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("南大沢", "相模原線", "本八幡", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("下北沢", "井の頭線", "吉祥寺", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("下北沢", "井の頭線", "渋谷", null, false))

        // 小田急電鉄
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("豪徳寺", "小田原線", "小田原", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("豪徳寺", "小田原線", "新宿", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("湘南台", "江ノ島線", "片瀬江ノ島", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("湘南台", "江ノ島線", "新宿", null, false))

        // 東急電鉄（直通先含む・複々線4線駅含む）
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("学芸大学", "東横線", "元町・中華街", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("学芸大学", "東横線", "川越市", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "東横線", "海老名", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "東横線", "和光市", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "目黒線", "新横浜", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("武蔵小杉", "目黒線", "西高島平", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("二子玉川", "田園都市線", "中央林間", null, false))
        assertEquals("4番線", PlatformAndCarResolver.resolvePlatform("二子玉川", "田園都市線", "久喜", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("二子玉川", "大井町線", "溝の口", null, false))
        assertEquals("3番線", PlatformAndCarResolver.resolvePlatform("二子玉川", "大井町線", "大井町", null, false))
        assertEquals("7番線", PlatformAndCarResolver.resolvePlatform("長津田", "こどもの国線", "こどもの国", null, false))

        // 京急電鉄
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("横浜", "京急本線", "三崎口", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("横浜", "京急本線", "成田空港", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("天空橋", "京急空港線", "羽田空港第１・第２ターミナル", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("天空橋", "京急空港線", "品川", null, false))

        // 西武鉄道（国分寺のJR/西武分離＋単式駅含む）
        assertEquals("5番線", PlatformAndCarResolver.resolvePlatform("国分寺", "国分寺線", "東村山", null, false))
        assertEquals("7番線", PlatformAndCarResolver.resolvePlatform("国分寺", "多摩湖線", "多摩湖", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("国分寺", "中央線快速", "高尾", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("大泉学園", "池袋線", "飯能", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("大泉学園", "池袋線", "元町・中華街", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("花小金井", "新宿線", "本川越", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("花小金井", "新宿線", "西武新宿", null, false))

        // 東武鉄道・つくばエクスプレス（10文字短縮路線名にも対応）
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("川越", "東上線", "小川町", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("川越", "東上線", "池袋", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("一本松", "越生線", "坂戸", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("流山おおたかの森", "東武アーバンパー…", "柏", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("流山おおたかの森", "東武アーバンパー…", "大宮", null, false))
        assertEquals("1番線", PlatformAndCarResolver.resolvePlatform("柏の葉キャンパス", "つくばエクスプレ…", "つくば", null, false))
        assertEquals("2番線", PlatformAndCarResolver.resolvePlatform("柏の葉キャンパス", "つくばエクスプレ…", "秋葉原", null, false))
    }

    @Test
    fun multiTrackVariableStationsStayEmptyAndTakaoStationRemainsUntouched() {
        // 2面4線待避・多番線ターミナルで列車ごとに番線が変動する駅は空文字のまま（誤案内しない）
        assertEquals("", PlatformAndCarResolver.resolvePlatform("調布", "京王線", "京王八王子", null, false))
        assertEquals("", PlatformAndCarResolver.resolvePlatform("新宿", "中央線快速", "高尾", null, false))
        assertEquals("", PlatformAndCarResolver.resolvePlatform("自由が丘", "東横線", "横浜", null, false))
        assertEquals("", PlatformAndCarResolver.resolvePlatform("流山おおたかの森", "つくばエクスプレス", "つくば", null, false))

        // 高尾駅は StationPlatformDirectory では一切扱わず、従来通り TakaoPlatformDoorResolver の結果をそのまま返す
        assertEquals("", StationPlatformDirectory.resolve("高尾", "中央線快速", "東京"))
        assertEquals("", StationPlatformDirectory.resolve("高尾", "高尾線", "新宿"))
        val takaoRes = PlatformAndCarResolver.resolvePlatform(
            stationName = "高尾",
            lineName = "中央線快速",
            headsign = "東京",
            rawPlatform = null,
            isBus = false,
            seq = 1,
            time = LocalDateTime.of(2026, 12, 4, 8, 0)
        )
        assertNotEquals("", takaoRes)
    }
}
