package com.example.offlinetransitmap

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt

enum class TravelMode {
    WALK,
    BICYCLE,
    TRANSIT
}

data class RoadRouteResult(
    val path: List<Pair<Double, Double>>,
    val distanceMeters: Int,
    val durationMinutes: Int,
    val isRoadBased: Boolean
)

fun bicycleDurationMinutes(meters: Int): Int =
    (meters / 250.0).roundToInt().coerceAtLeast(1)

fun travelDurationMinutes(meters: Int, mode: TravelMode): Int = when (mode) {
    TravelMode.WALK, TravelMode.TRANSIT -> walkDurationMinutes(meters)
    TravelMode.BICYCLE -> bicycleDurationMinutes(meters)
}

class RoadRouter private constructor(
    private val databases: List<SQLiteDatabase>,
    private val cacheFile: File? = null,
    private val busRouter: BusRouter? = null
) {

    companion object {
        private const val TAG = "RoadRouter"
        private const val DB_NAME = "roads.db"
        private const val EXTRA_KANTO_DB_NAME = "roads_kanto.db"
        private const val ROADS_DB_VERSION = 11 // DB更新用バージョンコード (最短距離・迂回防止アルゴリズム改修 v11)
        private const val KANTO_SYNTH_DB_IDX = 99
        private const val GRID_CELL_DEG = 0.01 // 約1.1km
        private const val MAX_SNAP_DISTANCE_M = 2500 // 道路ノードまでの最大許容スナップ距離

        @Volatile
        private var instance: RoadRouter? = null

        fun reload(context: Context): RoadRouter? {
            synchronized(this) {
                try {
                    instance?.close()
                } catch (e: Exception) {
                    android.util.Log.w(TAG, "Error closing existing RoadRouter databases", e)
                }
                instance = null
                BusRouter.reload(context)
                return open(context)
            }
        }

        private fun copyAssetDbIfNeeded(
            context: Context,
            assetName: String,
            targetFile: File,
            prefsKey: String,
            expectedVersion: Int
        ) {
            val prefs = context.getSharedPreferences("road_router_prefs", Context.MODE_PRIVATE)
            val installedVersion = prefs.getInt(prefsKey, -1)
            val assetStream = try {
                context.assets.open("bootstrap/$assetName")
            } catch (_: Exception) {
                null
            } ?: return

            val assetLength = try {
                context.assets.openFd("bootstrap/$assetName").use { it.length }
            } catch (_: Exception) {
                -1L
            }

            val needsCopy = !targetFile.exists() ||
                installedVersion != expectedVersion ||
                (assetLength > 0 && targetFile.length() != assetLength)

            if (needsCopy) {
                targetFile.parentFile?.mkdirs()
                val tempFile = File(targetFile.parentFile, "$assetName.tmp")
                if (tempFile.exists()) tempFile.delete()
                assetStream.use { input ->
                    FileOutputStream(tempFile).use { output ->
                        input.copyTo(output)
                    }
                }
                if (targetFile.exists()) targetFile.delete()
                if (tempFile.renameTo(targetFile)) {
                    prefs.edit().putInt(prefsKey, expectedVersion).apply()
                }
            } else {
                assetStream.close()
            }
        }

        fun open(context: Context): RoadRouter? {
            instance?.let { return it }
            synchronized(this) {
                instance?.let { return it }
                try {
                    val dbDir = context.getExternalFilesDir("roads") ?: File(context.filesDir, "roads")
                    if (!dbDir.exists()) dbDir.mkdirs()
                    val file = File(dbDir, DB_NAME)
                    val kantoFile = File(dbDir, EXTRA_KANTO_DB_NAME)

                    copyAssetDbIfNeeded(context, DB_NAME, file, "roads_db_installed_version", ROADS_DB_VERSION)
                    copyAssetDbIfNeeded(context, EXTRA_KANTO_DB_NAME, kantoFile, "roads_kanto_db_version", ROADS_DB_VERSION)

                    // 探索対象の全SQLite道路DBファイルを収集 (roads.db + roads_*.db)
                    val dbFiles = ArrayList<File>()
                    if (file.exists() && file.length() > 1024) {
                        dbFiles.add(file)
                    }

                    val extraDbs = dbDir.listFiles { f ->
                        f.isFile && f.name.endsWith(".db") && f.name != DB_NAME && f.length() >= RoadDownloadManager.MIN_NON_EMPTY_ROAD_DB_BYTES
                    }
                    if (extraDbs != null) {
                        for (f in extraDbs.sortedBy { it.name }) {
                            dbFiles.add(f)
                        }
                    }

                    val openedDbs = ArrayList<SQLiteDatabase>()
                    for (f in dbFiles) {
                        try {
                            val db = SQLiteDatabase.openDatabase(f.absolutePath, null, SQLiteDatabase.OPEN_READONLY)
                            openedDbs.add(db)
                        } catch (e: Exception) {
                            android.util.Log.e(TAG, "Failed to open road database: ${f.name}", e)
                        }
                    }

                    val cacheFile = File(dbDir, "road_route_cache_v12.json")
                    val busRouter = BusRouter.open(context)
                    val router = RoadRouter(openedDbs, cacheFile, busRouter)
                    instance = router
                    return router
                } catch (e: Exception) {
                    android.util.Log.e("RoadRouter", "Failed to open road router database", e)
                    return null
                }
            }
        }

        private fun gridCellKey(lat: Double, lon: Double): Int {
            val y = (lat / GRID_CELL_DEG).toInt()
            val x = (lon / GRID_CELL_DEG).toInt()
            return ((y and 0xFFFF) shl 16) or (x and 0xFFFF)
        }

        fun makeGlobalNodeId(dbIdx: Int, localId: Int): Long {
            return (dbIdx.toLong() shl 32) or (localId.toLong() and 0xFFFFFFFFL)
        }
    }

    fun close() {
        for (db in databases) {
            try {
                if (db.isOpen) db.close()
            } catch (_: Exception) {}
        }
    }

    private data class GraphNode(
        val id: Long,
        val lat: Double,
        val lon: Double,
        val dbIdx: Int
    )

    private data class GraphEdge(
        val toNode: Long,
        val distMeters: Int,
        val isWalk: Boolean,
        val isBike: Boolean,
        val roadClass: Int
    )

    private data class SearchState(
        val nodeId: Long,
        val cost: Double,
        val estimatedTotal: Double
    ) : Comparable<SearchState> {
        override fun compareTo(other: SearchState): Int =
            this.estimatedTotal.compareTo(other.estimatedTotal)
    }

    // =========================================================================
    // 東京都外（埼玉・神奈川・山梨・千葉）の主要幹線道路・街道ネットワーク内蔵グラフ
    // =========================================================================
    private class KantoHighwayGraph(
        val nodes: Map<Long, GraphNode>,
        val adj: Map<Long, List<GraphEdge>>,
        val gridIndex: Map<Int, List<GraphNode>>
    )

    private val kantoHighwayGraph: KantoHighwayGraph by lazy { buildKantoHighwayGraph() }

    private fun buildKantoHighwayGraph(): KantoHighwayGraph {
        val rawCorridors: List<Pair<Int, List<Pair<Double, Double>>>> = listOf(
            // 1. 成木街道・小曽木街道・県道28号・県道30号飯能寄居線（青梅 ➔ 飯能 ➔ 高麗川駅西口へ直結・遠回りなし！）
            1 to listOf(
                Pair(35.7882, 139.2760), // 東青梅
                Pair(35.7905, 139.2862), // 河辺北
                Pair(35.8012, 139.2815), // 吹上・成木街道入口
                Pair(35.8124, 139.2778), // 根ヶ布
                Pair(35.8195, 139.2825), // 小曾木福祉センター前
                Pair(35.8268, 139.2892), // 小曾木・黒沢川橋
                Pair(35.8336, 139.2952), // 富岡・岩蔵温泉北（都県境）
                Pair(35.8408, 139.3005), // 飯能市下畑
                Pair(35.8465, 139.3060), // 上畑・美杉台入口
                Pair(35.8502, 139.3125), // 大河原・飯能河原西
                Pair(35.8515, 139.3182), // 飯能駅
                Pair(35.8555, 139.3228), // 東飯能駅
                Pair(35.8625, 139.3252), // 中山・青木西
                Pair(35.8705, 139.3282), // 小久保・宮沢（県道30号直進）
                Pair(35.8792, 139.3318), // 上鹿山・高麗川南（県道30号直進）
                Pair(35.8878, 139.3348), // 高麗川駅南（直進で駅正面へ！）
                Pair(35.8962, 139.3379)  // 高麗川駅
            ),
            // 2. 岩蔵街道（青梅小曾木 ➔ 岩蔵温泉 ➔ 飯能市阿須 ➔ 東飯能 ➔ 高麗川ショートカット）
            1 to listOf(
                Pair(35.8195, 139.2825), // 小曾木
                Pair(35.8162, 139.2958), // 今井・岩蔵温泉
                Pair(35.8235, 139.3082), // 岩渕
                Pair(35.8342, 139.3175), // 阿須・落合橋
                Pair(35.8435, 139.3188), // 柳原
                Pair(35.8555, 139.3228)  // 東飯能駅
            ),
            // 3. 国道16号・八高線沿線（八王子 ➔ 拝島 ➔ 箱根ケ崎 ➔ 金子 ➔ 東飯能 ➔ 高麗川 ➔ 川越 ➔ 大宮）
            1 to listOf(
                Pair(35.6556, 139.3389), // 八王子駅
                Pair(35.6697, 139.3524), // 北八王子
                Pair(35.6860, 139.3688), // 小宮・多摩大橋北
                Pair(35.7061, 139.3512), // 昭島・拝島駅南
                Pair(35.7210, 139.3437), // 拝島駅
                Pair(35.7368, 139.3422), // 東福生・横田基地西
                Pair(35.7565, 139.3468), // 瑞穂・箱根ケ崎駅南
                Pair(35.7712, 139.3468), // 箱根ケ崎駅
                Pair(35.7925, 139.3392), // 二本木・入間市宮寺
                Pair(35.8108, 139.3285), // 金子駅
                Pair(35.8285, 139.3250), // 笠縫・阿須東
                Pair(35.8435, 139.3188), // 飯能市柳原
                Pair(35.8555, 139.3228), // 東飯能駅
                Pair(35.8962, 139.3379), // 高麗川駅
                Pair(35.9022, 139.3685), // 日高市高萩・武蔵高萩駅
                Pair(35.9052, 139.3995), // 笠幡駅
                Pair(35.9102, 139.4310), // 的場駅
                Pair(35.9145, 139.4468), // 西川越駅
                Pair(35.9072, 139.4830), // 川越駅
                Pair(35.9025, 139.5190), // 南古谷駅
                Pair(35.9135, 139.5640), // 指扇駅
                Pair(35.9168, 139.5880), // 西大宮駅
                Pair(35.9195, 139.6060), // 日進駅
                Pair(35.9063, 139.6240)  // 大宮駅
            ),
            // 4. 国道299号・西武池袋線沿線（飯能 ➔ 高麗 ➔ 高麗川 / 飯能 ➔ 入間 ➔ 所沢 ➔ 池袋）
            1 to listOf(
                Pair(35.8515, 139.3182), // 飯能駅
                Pair(35.8625, 139.3252), // 中山
                Pair(35.8758, 139.3125), // 高麗本郷・巾着田東
                Pair(35.8825, 139.2995), // 高麗駅
                Pair(35.8885, 139.3195), // 栗坪・楡木
                Pair(35.8962, 139.3379)  // 高麗川駅
            ),
            1 to listOf(
                Pair(35.8515, 139.3182), // 飯能駅
                Pair(35.8405, 139.3490), // 元加治・仏子
                Pair(35.8365, 139.3765), // 入間市駅
                Pair(35.8235, 139.3910), // 武蔵藤沢
                Pair(35.8075, 139.4125), // 小手指
                Pair(35.7995, 139.4350), // 西所沢
                Pair(35.7868, 139.4732), // 所沢駅
                Pair(35.7780, 139.4970), // 秋津・新秋津
                Pair(35.7605, 139.5345), // 清瀬・東久留米
                Pair(35.7510, 139.5865), // 保谷・大泉学園
                Pair(35.7380, 139.6535), // 練馬
                Pair(35.7295, 139.7109)  // 池袋駅
            ),
            // 5. 国道20号（甲州街道: 新宿 ➔ 立川 ➔ 日野 ➔ 八王子 ➔ 西八王子 ➔ 高尾 ➔ 相模湖 ➔ 藤野 ➔ 上野原 ➔ 大月 ➔ 勝沼 ➔ 甲府）
            1 to listOf(
                Pair(35.6896, 139.7004), // 新宿
                Pair(35.6725, 139.6215), // 高井戸
                Pair(35.6545, 139.5440), // 調布
                Pair(35.6705, 139.4800), // 府中
                Pair(35.6790, 139.4310), // 国立・谷保
                Pair(35.6981, 139.4138), // 立川
                Pair(35.6791, 139.3937), // 日野
                Pair(35.6556, 139.3389), // 八王子
                Pair(35.6567, 139.3126), // 西八王子
                Pair(35.6421, 139.2818), // 高尾駅
                Pair(35.6324, 139.2699), // 高尾山口駅
                Pair(35.6265, 139.2355), // 大垂水峠（都県境）
                Pair(35.6170, 139.1889), // 相模湖駅
                Pair(35.6158, 139.1525), // 藤野駅
                Pair(35.6187, 139.1158), // 上野原駅
                Pair(35.6143, 139.0726), // 四方津駅
                Pair(35.6054, 139.0382), // 梁川駅
                Pair(35.6083, 139.0034), // 鳥沢駅
                Pair(35.6128, 138.9677), // 猿橋駅
                Pair(35.6132, 138.9427), // 大月駅
                Pair(35.5946, 138.8844), // 初狩駅
                Pair(35.6042, 138.8270), // 笹子駅
                Pair(35.6396, 138.7807), // 甲斐大和駅
                Pair(35.6724, 138.7430), // 勝沼ぶどう郷駅
                Pair(35.7054, 138.7346), // 塩山駅
                Pair(35.6942, 138.7027), // 東山梨駅
                Pair(35.6851, 138.6832), // 山梨市駅
                Pair(35.6735, 138.6591), // 春日居町駅
                Pair(35.6576, 138.6353), // 石和温泉駅
                Pair(35.6594, 138.5992), // 酒折駅
                Pair(35.6672, 138.5690)  // 甲府駅
            ),
            // 6. 国道411号（青梅街道・滝山街道: 立川 ➔ 拝島 ➔ 福生 ➔ 羽村 ➔ 青梅 ➔ 御嶽 ➔ 奥多摩）
            1 to listOf(
                Pair(35.6981, 139.4138), // 立川駅
                Pair(35.7042, 139.3895), // 西立川
                Pair(35.7125, 139.3620), // 昭島・中神
                Pair(35.7210, 139.3437), // 拝島駅
                Pair(35.7420, 139.3275), // 福生駅
                Pair(35.7586, 139.3110), // 羽村駅
                Pair(35.7760, 139.3015), // 小作駅
                Pair(35.7845, 139.2862), // 河辺駅
                Pair(35.7882, 139.2760), // 東青梅駅
                Pair(35.7904, 139.2580), // 青梅駅
                Pair(35.7875, 139.2250), // 日向和田・二俣尾
                Pair(35.8012, 139.1825), // 御嶽駅
                Pair(35.8095, 139.0965)  // 奥多摩駅
            ),
            // 7. 横浜線・国道16号南・町田街道（八王子 ➔ 片倉 ➔ 八王子みなみ野 ➔ 相原 ➔ 橋本 ➔ 相模原 ➔ 町田 ➔ 長津田 ➔ 新横浜 ➔ 東神奈川 ➔ 横浜）
            1 to listOf(
                Pair(35.6556, 139.3389), // 八王子駅
                Pair(35.6395, 139.3412), // 片倉駅
                Pair(35.6265, 139.3310), // 八王子みなみ野駅
                Pair(35.6070, 139.3315), // 相原駅
                Pair(35.5948, 139.3450), // 橋本駅
                Pair(35.5815, 139.3705), // 相模原駅
                Pair(35.5685, 139.3945), // 淵野辺・古淵
                Pair(35.5422, 139.4452), // 町田駅
                Pair(35.5315, 139.4725), // 成瀬駅
                Pair(35.5272, 139.4945), // 長津田駅
                Pair(35.5145, 139.5395), // 中山駅
                Pair(35.5105, 139.5665), // 鴨居・小机
                Pair(35.5075, 139.6175), // 新横浜駅
                Pair(35.4988, 139.6310), // 菊名駅
                Pair(35.4778, 139.6332), // 東神奈川駅
                Pair(35.4658, 139.6223)  // 横浜駅
            ),
            // 8. 国道413号（津久井道・道志みち: 橋本 ➔ 津久井湖 ➔ 相模湖）
            2 to listOf(
                Pair(35.5948, 139.3450), // 橋本駅
                Pair(35.5955, 139.2980), // 城山・津久井湖
                Pair(35.5960, 139.2450), // 三ヶ木
                Pair(35.6170, 139.1889)  // 相模湖駅
            ),
            // 9. 南武線・府中街道・多摩川サイクリングロード（立川 ➔ 分倍河原 ➔ 府中本町 ➔ 稲城長沼 ➔ 登戸 ➔ 武蔵溝ノ口 ➔ 武蔵小杉 ➔ 川崎）
            1 to listOf(
                Pair(35.6981, 139.4138), // 立川駅
                Pair(35.6830, 139.4470), // 谷保駅
                Pair(35.6685, 139.4685), // 分倍河原駅
                Pair(35.6658, 139.4772), // 府中本町駅
                Pair(35.6442, 139.5042), // 稲城長沼駅
                Pair(35.6335, 139.5340), // 稲田堤駅
                Pair(35.6208, 139.5695), // 登戸駅
                Pair(35.5992, 139.6110), // 武蔵溝ノ口駅
                Pair(35.5875, 139.6295), // 武蔵新城・武蔵中原
                Pair(35.5765, 139.6595), // 武蔵小杉駅
                Pair(35.5522, 139.6750), // 鹿島田・平間
                Pair(35.5314, 139.6969)  // 川崎駅
            ),
            // 10. 府中街道・所沢街道・JR武蔵野線沿線（府中本町 ➔ 西国分寺 ➔ 新小平 ➔ 新秋津 ➔ 東所沢 ➔ 新座 ➔ 朝霞 ➔ 武蔵浦和 ➔ 南越谷 ➔ 西船橋）
            1 to listOf(
                Pair(35.6658, 139.4772), // 府中本町
                Pair(35.6998, 139.4660), // 西国分寺
                Pair(35.7310, 139.4765), // 新小平
                Pair(35.7780, 139.4970), // 新秋津
                Pair(35.7945, 139.5140), // 東所沢
                Pair(35.8038, 139.5562), // 新座
                Pair(35.8155, 139.5872), // 北朝霞
                Pair(35.8458, 139.6468), // 武蔵浦和
                Pair(35.8452, 139.6690), // 南浦和
                Pair(35.8760, 139.7910), // 南越谷
                Pair(35.8400, 139.9040), // 新松戸
                Pair(35.7072, 139.9592)  // 西船橋
            ),
            // 11. 埼京線・国道17号（新宿 ➔ 池袋 ➔ 赤羽 ➔ 戸田 ➔ 武蔵浦和 ➔ 大宮）
            1 to listOf(
                Pair(35.6896, 139.7004), // 新宿
                Pair(35.7295, 139.7109), // 池袋
                Pair(35.7778, 139.7208), // 赤羽
                Pair(35.8090, 139.6780), // 戸田公園
                Pair(35.8178, 139.6698), // 戸田
                Pair(35.8458, 139.6468), // 武蔵浦和
                Pair(35.8750, 139.6330), // 与野本町
                Pair(35.9063, 139.6240)  // 大宮
            ),
            // 12. 国道6号 水戸街道・常磐線沿線（上野・北千住 ➔ 松戸 ➔ 柏 ➔ 取手 ➔ 牛久 ➔ 土浦 ➔ 石岡 ➔ 友部 ➔ 水戸 ➔ 勝田 ➔ 日立 ➔ 高萩 ➔ いわき）
            1 to listOf(
                Pair(35.7138, 139.7771), // 上野
                Pair(35.7488, 139.8046), // 北千住
                Pair(35.7846, 139.9008), // 松戸
                Pair(35.8254, 139.9212), // 新松戸
                Pair(35.8621, 139.9710), // 柏
                Pair(35.8728, 140.0104), // 我孫子
                Pair(35.8953, 140.0629), // 取手
                Pair(35.9299, 140.1379), // 龍ケ崎市(佐貫)
                Pair(35.9752, 140.1410), // 牛久
                Pair(36.0306, 140.1660), // 荒川沖
                Pair(36.0786, 140.2062), // 土浦
                Pair(36.1915, 140.2798), // 石岡
                Pair(36.3505, 140.3060), // 友部
                Pair(36.3709, 140.4772), // 水戸
                Pair(36.3941, 140.5242), // 勝田
                Pair(36.4655, 140.5660), // 東海
                Pair(36.5129, 140.6194), // 大甕
                Pair(36.5903, 140.6618), // 日立
                Pair(36.7143, 140.7170), // 高萩
                Pair(36.7907, 140.7463), // 磯原
                Pair(37.0582, 140.8924)  // いわき
            ),
            // 13. つくばエクスプレス・国道294号・常総線沿線（秋葉原・北千住 ➔ 南流山 ➔ 流山おおたかの森 ➔ 守谷 ➔ つくば ➔ 土浦 / 守谷 ➔ 水海道 ➔ 下妻 ➔ 下館）
            1 to listOf(
                Pair(35.6987, 139.7742), // 秋葉原
                Pair(35.7488, 139.8046), // 北千住
                Pair(35.8382, 139.9036), // 南流山
                Pair(35.8718, 139.9251), // 流山おおたかの森
                Pair(35.8953, 140.0629), // 取手
                Pair(35.9505, 139.9924), // 守谷
                Pair(36.0293, 140.0562), // みどりの
                Pair(36.0825, 140.1115), // つくば駅・つくばセンター
                Pair(36.0786, 140.2062)  // 土浦
            ),
            1 to listOf(
                Pair(35.9505, 139.9924), // 守谷
                Pair(36.0171, 139.9918), // 水海道
                Pair(36.1171, 139.9856), // 石下
                Pair(36.1819, 139.9693), // 下妻
                Pair(36.3036, 139.9790)  // 下館
            ),
            // 14. 国道50号・水戸線・国道51号・国道118号（小山 ➔ 結城 ➔ 下館 ➔ 笠間 ➔ 友部 ➔ 水戸 ➔ 大洗 ➔ 新鉾田 ➔ 鹿島神宮 / 水戸 ➔ 常陸大宮 ➔ 常陸大子）
            1 to listOf(
                Pair(36.3134, 139.8066), // 小山
                Pair(36.3046, 139.8736), // 結城
                Pair(36.3036, 139.9790), // 下館
                Pair(36.3533, 140.1067), // 岩瀬
                Pair(36.3747, 140.2519), // 笠間
                Pair(36.3505, 140.3060), // 友部
                Pair(36.3709, 140.4772), // 水戸
                Pair(36.3149, 140.5631), // 大洗
                Pair(36.1585, 140.5206), // 新鉾田
                Pair(35.9707, 140.6259), // 鹿島神宮
                Pair(35.9375, 140.5497)  // 潮来
            ),
            1 to listOf(
                Pair(36.3709, 140.4772), // 水戸
                Pair(36.4579, 140.4960), // 上菅谷
                Pair(36.5306, 140.5277), // 常陸太田
                Pair(36.5447, 140.4132), // 常陸大宮
                Pair(36.7628, 140.3736), // 袋田
                Pair(36.7728, 140.3504)  // 常陸大子
            )
        )

        val nodes = HashMap<Long, GraphNode>(2048)
        val adj = HashMap<Long, ArrayList<GraphEdge>>(2048)
        val gridMap = HashMap<Int, ArrayList<GraphNode>>(1024)
        var nextLocalId = 1

        val coordToNodeId = HashMap<Long, Long>(2048)

        fun getOrCreateNode(lat: Double, lon: Double): GraphNode {
            val ky = (lat * 5000.0).roundToInt().toLong()
            val kx = (lon * 5000.0).roundToInt().toLong()
            val cKey = (ky shl 32) or (kx and 0xFFFFFFFFL)
            val existingId = coordToNodeId[cKey]
            if (existingId != null) {
                return nodes[existingId]!!
            }
            val gid = makeGlobalNodeId(KANTO_SYNTH_DB_IDX, nextLocalId++)
            val node = GraphNode(gid, lat, lon, KANTO_SYNTH_DB_IDX)
            nodes[gid] = node
            coordToNodeId[cKey] = gid
            val gKey = gridCellKey(lat, lon)
            gridMap.getOrPut(gKey) { ArrayList(4) }.add(node)
            return node
        }

        for ((roadClass, waypoints) in rawCorridors) {
            for (i in 0 until waypoints.size - 1) {
                val p0 = waypoints[i]
                val p1 = waypoints[i + 1]
                val totalDist = calcDistanceMeters(p0.first, p0.second, p1.first, p1.second).coerceAtLeast(1)
                val steps = (totalDist / 250).coerceIn(1, 80)
                var prevNode = getOrCreateNode(p0.first, p0.second)
                for (s in 1..steps) {
                    val t = s.toDouble() / steps.toDouble()
                    val lat = p0.first + (p1.first - p0.first) * t
                    val lon = p0.second + (p1.second - p0.second) * t
                    val currNode = getOrCreateNode(lat, lon)
                    if (currNode.id != prevNode.id) {
                        val segDist = calcDistanceMeters(prevNode.lat, prevNode.lon, currNode.lat, currNode.lon).coerceAtLeast(1)
                        val edgeFwd = GraphEdge(currNode.id, segDist, isWalk = true, isBike = true, roadClass = roadClass)
                        val edgeRev = GraphEdge(prevNode.id, segDist, isWalk = true, isBike = true, roadClass = roadClass)
                        adj.getOrPut(prevNode.id) { ArrayList(4) }.add(edgeFwd)
                        adj.getOrPut(currNode.id) { ArrayList(4) }.add(edgeRev)
                        prevNode = currNode
                    }
                }
            }
        }

        val allSynthNodes = nodes.values.toList()
        for (i in allSynthNodes.indices) {
            val a = allSynthNodes[i]
            for (j in i + 1 until allSynthNodes.size) {
                val b = allSynthNodes[j]
                if (abs(a.lat - b.lat) > 0.003 || abs(a.lon - b.lon) > 0.003) continue
                val d = calcDistanceMeters(a.lat, a.lon, b.lat, b.lon)
                if (d in 1..280) {
                    val existing = adj[a.id]?.any { it.toNode == b.id } == true
                    if (!existing) {
                        adj.getOrPut(a.id) { ArrayList(4) }.add(GraphEdge(b.id, d, isWalk = true, isBike = true, roadClass = 2))
                        adj.getOrPut(b.id) { ArrayList(4) }.add(GraphEdge(a.id, d, isWalk = true, isBike = true, roadClass = 2))
                    }
                }
            }
        }

        return KantoHighwayGraph(nodes, adj, gridMap)
    }

    // 最寄りの道路ノードを検索
    fun findNearestNode(lat: Double, lon: Double, mode: TravelMode = TravelMode.WALK): Pair<Long, Int>? {
        val y = (lat / GRID_CELL_DEG).toInt()
        val x = (lon / GRID_CELL_DEG).toInt()
        val modeColumn = if (mode == TravelMode.BICYCLE) "is_bike" else "is_walk"

        fun searchInRadius(r: Int): Pair<Long, Int>? {
            val gridKeys = ArrayList<Int>((2 * r + 1) * (2 * r + 1))
            for (dy in -r..r) {
                for (dx in -r..r) {
                    gridKeys.add((((y + dy) and 0xFFFF) shl 16) or ((x + dx) and 0xFFFF))
                }
            }

            data class Candidate(val globalId: Long, val localId: Int, val dist: Int, val lat: Double, val lon: Double, val dbIdx: Int)
            val candidates = ArrayList<Candidate>()

            for ((dbIdx, db) in databases.withIndex()) {
                if (!db.isOpen) continue
                for (chunk in gridKeys.chunked(500)) {
                    val inClause = chunk.joinToString(",")
                    val cursor = try {
                        db.rawQuery(
                            "SELECT id, lat, lon FROM road_nodes WHERE grid IN ($inClause)",
                            null
                        )
                    } catch (e: Exception) {
                        null
                    } ?: continue

                    cursor.use {
                        val idCol = it.getColumnIndexOrThrow("id")
                        val latCol = it.getColumnIndexOrThrow("lat")
                        val lonCol = it.getColumnIndexOrThrow("lon")
                        while (it.moveToNext()) {
                            val nid = it.getInt(idCol)
                            val nLat = it.getDouble(latCol)
                            val nLon = it.getDouble(lonCol)
                            val dist = calcDistanceMeters(lat, lon, nLat, nLon)
                            val maxSnap = if (r <= 2) MAX_SNAP_DISTANCE_M else 4500
                            if (dist <= maxSnap) {
                                val globalId = makeGlobalNodeId(dbIdx, nid)
                                candidates.add(Candidate(globalId, nid, dist, nLat, nLon, dbIdx))
                            }
                        }
                    }
                }
            }

            if (candidates.isEmpty()) {
                for (gk in gridKeys) {
                    val kNodes = kantoHighwayGraph.gridIndex[gk] ?: continue
                    for (kn in kNodes) {
                        val d = calcDistanceMeters(lat, lon, kn.lat, kn.lon)
                        if (d <= 5500) {
                            candidates.add(Candidate(kn.id, (kn.id and 0xFFFFFFFFL).toInt(), d, kn.lat, kn.lon, KANTO_SYNTH_DB_IDX))
                        }
                    }
                }
            }

            if (candidates.isEmpty()) return null
            candidates.sortBy { it.dist }

            if (candidates.first().dbIdx == KANTO_SYNTH_DB_IDX) {
                return Pair(candidates.first().globalId, candidates.first().dist)
            }

            val topCandidates = candidates.take(if (mode == TravelMode.TRANSIT) 25 else 15)
            var bestTransitNode: Candidate? = null
            var bestTransitScore = Double.MAX_VALUE

            for (cand in topCandidates) {
                if (cand.dbIdx == KANTO_SYNTH_DB_IDX) {
                    return Pair(cand.globalId, cand.dist)
                }
                val db = databases.getOrNull(cand.dbIdx) ?: continue
                if (!db.isOpen) continue
                val localAdj = HashMap<Int, ArrayList<Int>>()
                var minRc = 999
                val candY = (cand.lat / GRID_CELL_DEG).toInt()
                val candX = (cand.lon / GRID_CELL_DEG).toInt()
                val candGridKeys = ArrayList<Int>(9)
                for (cdy in -1..1) {
                    for (cdx in -1..1) {
                        candGridKeys.add((((candY + cdy) and 0xFFFF) shl 16) or ((candX + cdx) and 0xFFFF))
                    }
                }
                val chunkKeys = candGridKeys.joinToString(",")
                val edgeCursor = try {
                    db.rawQuery(
                        "SELECT u, v, road_class FROM road_edges WHERE $modeColumn = 1 AND grid IN ($chunkKeys)",
                        null
                    )
                } catch (e: Exception) {
                    null
                }
                edgeCursor?.use {
                    val uCol = it.getColumnIndexOrThrow("u")
                    val vCol = it.getColumnIndexOrThrow("v")
                    val rcCol = it.getColumnIndexOrThrow("road_class")
                    while (it.moveToNext()) {
                        val u = it.getInt(uCol)
                        val v = it.getInt(vCol)
                        val rc = it.getInt(rcCol)
                        localAdj.getOrPut(u) { ArrayList() }.add(v)
                        localAdj.getOrPut(v) { ArrayList() }.add(u)
                        if (u == cand.localId || v == cand.localId) {
                            if (rc < minRc) minRc = rc
                        }
                    }
                }

                val visited = HashSet<Int>()
                val queue = ArrayDeque<Int>()
                queue.add(cand.localId)
                visited.add(cand.localId)
                while (queue.isNotEmpty() && visited.size < 15) {
                    val curr = queue.removeFirst()
                    for (nxt in localAdj[curr] ?: emptyList()) {
                        if (visited.add(nxt)) {
                            queue.add(nxt)
                        }
                    }
                }

                if (visited.size >= 15) {
                    if (mode == TravelMode.TRANSIT) {
                        val rcWeight = when (minRc) {
                            1 -> 0.5
                            2 -> 0.65
                            4 -> 1.0
                            5 -> 4.0
                            6 -> 6.0
                            else -> 3.0
                        }
                        val score = cand.dist * rcWeight
                        if (score < bestTransitScore) {
                            bestTransitScore = score
                            bestTransitNode = cand
                        }
                    } else {
                        return Pair(cand.globalId, cand.dist)
                    }
                }
            }

            if (mode == TravelMode.TRANSIT && bestTransitNode != null) {
                return Pair(bestTransitNode.globalId, bestTransitNode.dist)
            }

            return Pair(candidates.first().globalId, candidates.first().dist)
        }

        val near = searchInRadius(2)
        if (near != null && near.second <= 2500) return near

        val expanded = searchInRadius(5)
        if (expanded != null && expanded.second <= 5500) return expanded

        var bestKantoNode: GraphNode? = null
        var bestKantoDist = Int.MAX_VALUE
        for (kn in kantoHighwayGraph.nodes.values) {
            val d = calcDistanceMeters(lat, lon, kn.lat, kn.lon)
            if (d < bestKantoDist) {
                bestKantoDist = d
                bestKantoNode = kn
            }
        }
        if (bestKantoNode != null && bestKantoDist <= 12000) {
            return Pair(bestKantoNode.id, bestKantoDist)
        }
        return null
    }

    // 2点間の道路ナビ経路キャッシュ (LRU 160件)
    private val routeCache = java.util.Collections.synchronizedMap(
        object : java.util.LinkedHashMap<String, RoadRouteResult>(32, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, RoadRouteResult>?): Boolean = size > 160
        }
    )

    // オンライン時用のOSRM道路形状取得（サイクルウェイの過剰な遠回りを防ぐため、最も距離が素直なルートを選抜＋ジグザグ除去フィルタ適用）
    private fun tryFetchOsrmRoadRoute(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        mode: TravelMode
    ): RoadRouteResult? {
        if (mode == TravelMode.TRANSIT) return null
        // 自転車モードでも routed-bike は川沿いサイクリングロードや農道へ大きく遠回りする傾向があるため、
        // 直進性の高い一般道(foot / driving)と両方比較し、無駄な迂回がない最短の道なりルートを採用する
        val urls = if (mode == TravelMode.BICYCLE) {
            listOf(
                "https://routing.openstreetmap.de/routed-foot/route/v1/driving/$originLon,$originLat;$destLon,$destLat?overview=full&geometries=geojson&alternatives=true&steps=true",
                "https://routing.openstreetmap.de/routed-bike/route/v1/driving/$originLon,$originLat;$destLon,$destLat?overview=full&geometries=geojson&alternatives=true&steps=true",
                "https://router.project-osrm.org/route/v1/driving/$originLon,$originLat;$destLon,$destLat?overview=full&geometries=geojson&steps=true"
            )
        } else {
            listOf(
                "https://routing.openstreetmap.de/routed-foot/route/v1/driving/$originLon,$originLat;$destLon,$destLat?overview=full&geometries=geojson&alternatives=true&steps=true"
            )
        }

        for (urlStr in urls) {
            try {
                // 128kbps低速回線でもgzip圧縮で素早く取得（タイムアウト時は即座に内蔵オフライン道路グラフへフォールバック）
                val lowBw = LowBandwidthHttpHelper.isLowBandwidthNetwork(null)
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = if (lowBw) 6000 else 3500
                    readTimeout = if (lowBw) 9000 else 5000
                    requestMethod = "GET"
                    setRequestProperty("User-Agent", "OfflineTransitMap/1.0")
                    setRequestProperty("Accept-Encoding", "gzip")
                }
                if (conn.responseCode == 200) {
                    val rawBytes = conn.inputStream.use { it.readBytes() }
                    val (decoded, _) = LowBandwidthHttpHelper.decodeMaybeGzip(rawBytes, conn.contentEncoding)
                    val body = String(decoded, Charsets.UTF_8)
                    val json = JSONObject(body)
                    val routes = json.optJSONArray("routes")
                    if (routes != null && routes.length() > 0) {
                        // 複数候補がある場合は一番距離が短い（無駄な迂回がない）ルートを選択
                        var bestRouteObj = routes.getJSONObject(0)
                        var minDist = bestRouteObj.optDouble("distance", Double.MAX_VALUE)
                        for (rIdx in 1 until routes.length()) {
                            val candObj = routes.getJSONObject(rIdx)
                            val d = candObj.optDouble("distance", Double.MAX_VALUE)
                            if (d < minDist) {
                                minDist = d
                                bestRouteObj = candObj
                            }
                        }

                        // OSRM steps から道路名(name)と路線番号(ref)を抽出してキャッシュに登録
                        runCatching {
                            val legsArr = bestRouteObj.optJSONArray("legs")
                            if (legsArr != null) {
                                for (lIdx in 0 until legsArr.length()) {
                                    val stepsArr = legsArr.getJSONObject(lIdx).optJSONArray("steps") ?: continue
                                    for (sIdx in 0 until stepsArr.length()) {
                                        val stObj = stepsArr.getJSONObject(sIdx)
                                        val stName = stObj.optString("name", "").trim()
                                        val stRef = stObj.optString("ref", "").trim()
                                        val locArr = stObj.optJSONObject("maneuver")?.optJSONArray("location")
                                        if (locArr != null && locArr.length() >= 2 && (stName.isNotEmpty() || stRef.isNotEmpty())) {
                                            val sLon = locArr.getDouble(0)
                                            val sLat = locArr.getDouble(1)
                                            RoadTurnByTurnEngine.registerOsrmHint(sLat, sLon, stName, stRef)
                                        }
                                    }
                                }
                            }
                        }

                        val coords = bestRouteObj.optJSONObject("geometry")?.optJSONArray("coordinates")
                        if (coords != null && coords.length() >= 2) {
                            val rawPts = ArrayList<Pair<Double, Double>>(coords.length())
                            for (i in 0 until coords.length()) {
                                val c = coords.getJSONArray(i)
                                rawPts.add(Pair(c.getDouble(1), c.getDouble(0)))
                            }
                            // 細かなジグザグ・コの字迂回を除去して滑らかな道なりパスに整形
                            val smoothedPts = simplifyAndRemoveDetourLoops(rawPts)
                            var distM = 0
                            for (i in 0 until smoothedPts.size - 1) {
                                distM += calcDistanceMeters(
                                    smoothedPts[i].first, smoothedPts[i].second,
                                    smoothedPts[i + 1].first, smoothedPts[i + 1].second
                                )
                            }
                            if (distM > 0) {
                                return RoadRouteResult(
                                    path = smoothedPts,
                                    distanceMeters = distM,
                                    durationMinutes = travelDurationMinutes(distM, mode),
                                    isRoadBased = true
                                )
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // オフライン時は内蔵グラフへ
            }
        }
        return null
    }

    /**
     * 経路上の不自然な「コの字迂回」「Uターン状の遠回りループ」「階段状のジグザグ右左折」を検出して
     * 直線距離に対して過剰に迂回している局所ループを短絡・平滑化するフィルタ
     */
    private fun simplifyAndRemoveDetourLoops(
        rawPath: List<Pair<Double, Double>>,
        adjMap: Map<Long, List<GraphEdge>>? = null,
        pathNodeIds: List<Long>? = null,
        nodesMap: Map<Long, GraphNode>? = null
    ): List<Pair<Double, Double>> {
        if (rawPath.size <= 3) return rawPath

        // 1. グラフ上のショートカット短絡（経路上のノード i と i+k が実は1本のエッジまたは短い2エッジで直結しているのに、
        //    道幅優先コストのせいで大回りしていた場合に直結エッジへ置き換える）
        var workingCoords = rawPath
        if (adjMap != null && pathNodeIds != null && nodesMap != null && pathNodeIds.size >= 4) {
            val prunedIds = ArrayList<Long>(pathNodeIds.size)
            var i = 0
            while (i < pathNodeIds.size) {
                val u = pathNodeIds[i]
                prunedIds.add(u)
                if (i >= pathNodeIds.size - 2) {
                    if (i == pathNodeIds.size - 2) prunedIds.add(pathNodeIds.last())
                    break
                }
                val uNode = nodesMap[u]
                var jumpedTo = -1
                val maxLookAhead = minOf(i + 18, pathNodeIds.size - 1)

                // 先方のノード v (最大18ステップ先まで) に対して、直接エッジまたは1中間ノードで短絡できるか検査
                for (j in maxLookAhead downTo i + 2) {
                    val v = pathNodeIds[j]
                    val uEdges = adjMap[u] ?: continue
                    // 直接繋がっている場合
                    if (uEdges.any { it.toNode == v }) {
                        jumpedTo = j
                        break
                    }
                    // 1つの中間ノード w を介して繋がっており、かつ現在の経路より明らかに短い場合
                    if (j >= i + 3 && uNode != null) {
                        val vNode = nodesMap[v] ?: continue
                        val directDist = calcDistanceMeters(uNode.lat, uNode.lon, vNode.lat, vNode.lon)
                        var currentSubDist = 0
                        for (k in i until j) {
                            val na = nodesMap[pathNodeIds[k]] ?: continue
                            val nb = nodesMap[pathNodeIds[k + 1]] ?: continue
                            currentSubDist += calcDistanceMeters(na.lat, na.lon, nb.lat, nb.lon)
                        }
                        if (currentSubDist > directDist * 1.25) {
                            for (e1 in uEdges) {
                                val w = e1.toNode
                                val wEdges = adjMap[w] ?: continue
                                val e2 = wEdges.firstOrNull { it.toNode == v }
                                if (e2 != null && (e1.distMeters + e2.distMeters) < currentSubDist * 0.88) {
                                    prunedIds.add(w)
                                    jumpedTo = j
                                    break
                                }
                            }
                            if (jumpedTo != -1) break
                        }
                    }
                }
                i = if (jumpedTo != -1) jumpedTo else i + 1
            }

            val rebuilt = ArrayList<Pair<Double, Double>>(prunedIds.size + 2)
            rebuilt.add(rawPath.first())
            for (nid in prunedIds) {
                val n = nodesMap[nid]
                if (n != null) rebuilt.add(Pair(n.lat, n.lon))
            }
            rebuilt.add(rawPath.last())
            workingCoords = rebuilt
        }

        // 2. 幾何学的な「ヒゲ状・ループ状の局所大回り（鹿山ループや階段ジグザグ）」の刈り込み
        //    ある2点 A(i) と B(j) の直線距離が 120m 以内なのに、道なり距離が 2.2倍以上（コの字・ループ迂回）になっている箇所をカット
        val loopRemoved = ArrayList<Pair<Double, Double>>(workingCoords.size)
        var idx = 0
        while (idx < workingCoords.size) {
            val ptA = workingCoords[idx]
            loopRemoved.add(ptA)
            if (idx >= workingCoords.size - 2) {
                if (idx == workingCoords.size - 2) loopRemoved.add(workingCoords.last())
                break
            }
            var skipIdx = -1
            val lookLimit = minOf(idx + 25, workingCoords.size - 1)
            var subPathDist = 0
            for (j in idx + 1..lookLimit) {
                subPathDist += calcDistanceMeters(
                    workingCoords[j - 1].first, workingCoords[j - 1].second,
                    workingCoords[j].first, workingCoords[j].second
                )
                if (j >= idx + 3) {
                    val ptB = workingCoords[j]
                    val crow = calcDistanceMeters(ptA.first, ptA.second, ptB.first, ptB.second)
                    // 始点と終点が非常に近い(140m以内)のに2.2倍以上大回りしているループ（鹿山のような遠回りループ）を除去
                    if (crow <= 140 && subPathDist >= crow * 2.2 && subPathDist >= 180) {
                        skipIdx = j
                    }
                }
            }
            idx = if (skipIdx != -1) skipIdx else idx + 1
        }

        return loopRemoved
    }

    // 点 (py, px) から線分 (ay, ax)-(by, bx) までの二乗距離（度単位）
    private fun pointToSegmentDistSqDeg(
        py: Double, px: Double,
        ay: Double, ax: Double,
        by: Double, bx: Double
    ): Double {
        val dy = by - ay
        val dx = bx - ax
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) {
            val ey = py - ay
            val ex = px - ax
            return ex * ex + ey * ey
        }
        val t = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0.0, 1.0)
        val projX = ax + t * dx
        val projY = ay + t * dy
        val ex = px - projX
        val ey = py - projY
        return ex * ex + ey * ey
    }

    /**
     * 自転車向けの3プロファイル（標準・おすすめ / 幹線・速達 / 裏道・安全）を一括探索し、
     * 候補ルート一覧として返す（重複経路は自然な範囲で整理）
     */
    fun routeBicycleCandidates(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double
    ): List<Pair<BicycleRouteProfile, RoadRouteResult>> {
        val raw = BicycleRouteProfile.entries.map { profile ->
            val res = route(originLat, originLon, destLat, destLon, TravelMode.BICYCLE, profile)
            val adjDur = BicycleMetricsHelper.estimateDurationMinutes(res.distanceMeters, profile.speedKmh)
            profile to res.copy(durationMinutes = adjDur)
        }
        val out = ArrayList<Pair<BicycleRouteProfile, RoadRouteResult>>()
        for (pair in raw) {
            val isDuplicate = out.any { (_, existing) ->
                abs(existing.distanceMeters - pair.second.distanceMeters) < 25 &&
                    existing.path.size == pair.second.path.size &&
                    existing.path.getOrNull(existing.path.size / 2) == pair.second.path.getOrNull(pair.second.path.size / 2)
            }
            if (!isDuplicate || out.isEmpty()) {
                out.add(pair)
            }
        }
        return out
    }

    // 2点間の道路ナビ経路を探索 (徒歩 / 自転車 / プロファイル別)
    fun route(
        originLat: Double,
        originLon: Double,
        destLat: Double,
        destLon: Double,
        mode: TravelMode = TravelMode.WALK,
        bikeProfile: BicycleRouteProfile = BicycleRouteProfile.BALANCED
    ): RoadRouteResult {
        val directMeters = calcDistanceMeters(originLat, originLon, destLat, destLon)
        val directDuration = if (mode == TravelMode.BICYCLE) {
            BicycleMetricsHelper.estimateDurationMinutes(directMeters, bikeProfile.speedKmh)
        } else {
            travelDurationMinutes(directMeters, mode)
        }
        val directFallback = RoadRouteResult(
            path = listOf(Pair(originLat, originLon), Pair(destLat, destLon)),
            distanceMeters = directMeters,
            durationMinutes = directDuration,
            isRoadBased = false
        )

        if (directMeters < 20 || directMeters > 80_000) {
            return directFallback
        }
        if (mode == TravelMode.TRANSIT && directMeters > 15_000) {
            return directFallback
        }

        val profileTag = if (mode == TravelMode.BICYCLE) "_bp${bikeProfile.ordinal}" else ""
        val cacheKey = "${(originLat * 10000).toInt()}_${(originLon * 10000).toInt()}_${(destLat * 10000).toInt()}_${(destLon * 10000).toInt()}_${mode.ordinal}$profileTag"
        routeCache[cacheKey]?.let { return it }

        // バス専用道路DB（bus_roads.db: 西東京バス完全OSM道路＋関東OSM route=bus）を最優先で使用
        if (mode == TravelMode.TRANSIT && busRouter != null) {
            busRouter.routeBusSegment(originLat, originLon, destLat, destLon)?.let { busRes ->
                if (busRes.isRoadBased && busRes.path.size >= 2) {
                    routeCache[cacheKey] = busRes
                    return busRes
                }
            }
        }

        return try {
            val startSnap = findNearestNode(originLat, originLon, mode)
            val goalSnap = findNearestNode(destLat, destLon, mode)

            val isOutsideDetailedDb = startSnap == null || goalSnap == null ||
                (startSnap.first shr 32).toInt() == KANTO_SYNTH_DB_IDX ||
                (goalSnap.first shr 32).toInt() == KANTO_SYNTH_DB_IDX ||
                startSnap.second > 900 || goalSnap.second > 900

            if (isOutsideDetailedDb && mode != TravelMode.TRANSIT) {
                tryFetchOsrmRoadRoute(originLat, originLon, destLat, destLon, mode)?.let { osrmRes ->
                    routeCache[cacheKey] = osrmRes
                    return osrmRes
                }
            }

            if (startSnap == null || goalSnap == null) return directFallback

            val startNodeId = startSnap.first
            val goalNodeId = goalSnap.first

            val margin = when {
                mode == TravelMode.TRANSIT && directMeters <= 1200 -> 0.009
                mode == TravelMode.TRANSIT && directMeters <= 5000 -> 0.015
                mode == TravelMode.TRANSIT -> 0.022
                directMeters <= 1200 -> 0.010
                directMeters <= 5000 -> 0.015
                directMeters <= 15000 -> 0.022
                else -> 0.018
            }
            val minLat = minOf(originLat, destLat) - margin
            val maxLat = maxOf(originLat, destLat) + margin
            val minLon = minOf(originLon, destLon) - margin
            val maxLon = maxOf(originLon, destLon) + margin

            val yMin = (minLat / GRID_CELL_DEG).toInt()
            val yMax = (maxLat / GRID_CELL_DEG).toInt()
            val xMin = (minLon / GRID_CELL_DEG).toInt()
            val xMax = (maxLon / GRID_CELL_DEG).toInt()

            val corridorRadiusDeg = margin + GRID_CELL_DEG * 1.2
            val corridorRadiusSq = corridorRadiusDeg * corridorRadiusDeg

            val gridKeySet = HashSet<Int>()
            for (y in yMin..yMax) {
                val cellLat = (y + 0.5) * GRID_CELL_DEG
                for (x in xMin..xMax) {
                    val cellLon = (x + 0.5) * GRID_CELL_DEG
                    if (pointToSegmentDistSqDeg(cellLat, cellLon, originLat, originLon, destLat, destLon) <= corridorRadiusSq) {
                        gridKeySet.add(((y and 0xFFFF) shl 16) or (x and 0xFFFF))
                    }
                }
            }

            fun addNeighborhood(lat: Double, lon: Double) {
                val cy = (lat / GRID_CELL_DEG).toInt()
                val cx = (lon / GRID_CELL_DEG).toInt()
                for (dy in -2..2) {
                    for (dx in -2..2) {
                        gridKeySet.add((((cy + dy) and 0xFFFF) shl 16) or (((cx + dx) and 0xFFFF)))
                    }
                }
            }
            addNeighborhood(originLat, originLon)
            addNeighborhood(destLat, destLon)

            val gridKeys = gridKeySet.toList()
            val maxAllowedCells = if (mode == TravelMode.TRANSIT) 220 else 1200
            if (gridKeys.isEmpty() || gridKeys.size > maxAllowedCells) return directFallback

            val nodesMap = HashMap<Long, GraphNode>(gridKeys.size * 64)
            for ((dbIdx, db) in databases.withIndex()) {
                if (!db.isOpen) continue
                for (chunk in gridKeys.chunked(200)) {
                    val inClause = chunk.joinToString(",")
                    val nodeCursor = try {
                        db.rawQuery(
                            "SELECT id, lat, lon FROM road_nodes WHERE grid IN ($inClause)",
                            null
                        )
                    } catch (e: Exception) {
                        null
                    } ?: continue

                    nodeCursor.use {
                        val idCol = it.getColumnIndexOrThrow("id")
                        val latCol = it.getColumnIndexOrThrow("lat")
                        val lonCol = it.getColumnIndexOrThrow("lon")
                        while (it.moveToNext()) {
                            val nid = it.getInt(idCol)
                            val globalId = makeGlobalNodeId(dbIdx, nid)
                            nodesMap[globalId] = GraphNode(globalId, it.getDouble(latCol), it.getDouble(lonCol), dbIdx)
                        }
                    }
                }
            }

            for ((id, kNode) in kantoHighwayGraph.nodes) {
                nodesMap[id] = kNode
            }

            fun ensureNodeLoaded(globalId: Long) {
                if (nodesMap.containsKey(globalId)) return
                val dbIdx = (globalId shr 32).toInt()
                if (dbIdx == KANTO_SYNTH_DB_IDX) {
                    kantoHighwayGraph.nodes[globalId]?.let { nodesMap[globalId] = it }
                    return
                }
                val localId = (globalId and 0xFFFFFFFFL).toInt()
                val db = databases.getOrNull(dbIdx) ?: return
                if (!db.isOpen) return
                val cursor = try {
                    db.rawQuery("SELECT lat, lon FROM road_nodes WHERE id = $localId", null)
                } catch (_: Exception) { null } ?: return
                cursor.use {
                    if (it.moveToNext()) {
                        val nLat = it.getDouble(0)
                        val nLon = it.getDouble(1)
                        nodesMap[globalId] = GraphNode(globalId, nLat, nLon, dbIdx)
                    }
                }
            }
            ensureNodeLoaded(startNodeId)
            ensureNodeLoaded(goalNodeId)

            val startNode = nodesMap[startNodeId] ?: return directFallback
            val goalNode = nodesMap[goalNodeId] ?: return directFallback

            if (startNodeId == goalNodeId) {
                val p = listOf(Pair(originLat, originLon), Pair(startNode.lat, startNode.lon), Pair(destLat, destLon))
                val res = RoadRouteResult(
                    path = p,
                    distanceMeters = directMeters,
                    durationMinutes = directDuration,
                    isRoadBased = true
                )
                routeCache[cacheKey] = res
                return res
            }

            val modeColumn = if (mode == TravelMode.BICYCLE) "is_bike" else "is_walk"
            val adj = HashMap<Long, ArrayList<GraphEdge>>(nodesMap.size)
            for ((dbIdx, db) in databases.withIndex()) {
                if (!db.isOpen) continue
                for (chunk in gridKeys.chunked(200)) {
                    val inClause = chunk.joinToString(",")
                    val edgeCursor = try {
                        db.rawQuery(
                            "SELECT u, v, dist_m, is_walk, is_bike, road_class FROM road_edges WHERE $modeColumn = 1 AND grid IN ($inClause)",
                            null
                        )
                    } catch (e: Exception) {
                        null
                    } ?: continue

                    edgeCursor.use {
                        val uCol = it.getColumnIndexOrThrow("u")
                        val vCol = it.getColumnIndexOrThrow("v")
                        val distCol = it.getColumnIndexOrThrow("dist_m")
                        val walkCol = it.getColumnIndexOrThrow("is_walk")
                        val bikeCol = it.getColumnIndexOrThrow("is_bike")
                        val rcCol = it.getColumnIndexOrThrow("road_class")

                        while (it.moveToNext()) {
                            val localU = it.getInt(uCol)
                            val localV = it.getInt(vCol)
                            val d = it.getInt(distCol)
                            val isWalk = it.getInt(walkCol) == 1
                            val isBike = it.getInt(bikeCol) == 1
                            val rc = it.getInt(rcCol)

                            val u = makeGlobalNodeId(dbIdx, localU)
                            val v = makeGlobalNodeId(dbIdx, localV)

                            if (nodesMap.containsKey(u) && nodesMap.containsKey(v)) {
                                adj.getOrPut(u) { ArrayList(4) }.add(GraphEdge(v, d, isWalk, isBike, rc))
                                adj.getOrPut(v) { ArrayList(4) }.add(GraphEdge(u, d, isWalk, isBike, rc))
                            }
                        }
                    }
                }
            }

            for ((u, kEdges) in kantoHighwayGraph.adj) {
                val list = adj.getOrPut(u) { ArrayList(kEdges.size + 2) }
                list.addAll(kEdges)
            }

            if (mode != TravelMode.TRANSIT) {
                val dbCellBuckets = HashMap<Int, ArrayList<GraphNode>>(gridKeys.size)
                for (node in nodesMap.values) {
                    if (node.dbIdx != KANTO_SYNTH_DB_IDX) {
                        val gk = gridCellKey(node.lat, node.lon)
                        dbCellBuckets.getOrPut(gk) { ArrayList(16) }.add(node)
                    }
                }
                for (kNode in kantoHighwayGraph.nodes.values) {
                    val cy = (kNode.lat / GRID_CELL_DEG).toInt()
                    val cx = (kNode.lon / GRID_CELL_DEG).toInt()
                    var bestDbNode: GraphNode? = null
                    var bestDist = 380
                    for (dy in -1..1) {
                        for (dx in -1..1) {
                            val gk = (((cy + dy) and 0xFFFF) shl 16) or ((cx + dx) and 0xFFFF)
                            val candidates = dbCellBuckets[gk] ?: continue
                            for (dbNode in candidates) {
                                val d = calcDistanceMeters(kNode.lat, kNode.lon, dbNode.lat, dbNode.lon)
                                if (d < bestDist) {
                                    bestDist = d
                                    bestDbNode = dbNode
                                }
                            }
                        }
                    }
                    if (bestDbNode != null) {
                        val d = bestDist.coerceAtLeast(1)
                        adj.getOrPut(kNode.id) { ArrayList(4) }.add(GraphEdge(bestDbNode.id, d, isWalk = true, isBike = true, roadClass = 2))
                        adj.getOrPut(bestDbNode.id) { ArrayList(4) }.add(GraphEdge(kNode.id, d, isWalk = true, isBike = true, roadClass = 2))
                    }
                }
            }

            // 3. 強化版ノード間ステッチング：
            //    OSMデータ上でT字路や交差点の頂点がわずかに分断されている箇所（これが「隣の区画をぐるっと回る謎のコの字迂回」の主原因！）を繋ぐため、
            //    端点(degree<=1)だけでなく次数2以下のノードも対象に、22m以内の近接道路ノード同士をスマートに接続する
            if (mode != TravelMode.TRANSIT && nodesMap.size <= 16000) {
                val fineDeg = 0.0005 // 約55m
                val fineGrid = HashMap<Long, ArrayList<GraphNode>>()
                val stitchCandidates = ArrayList<Long>()
                for (node in nodesMap.values) {
                    val edgeCount = adj[node.id]?.size ?: 0
                    if (edgeCount <= 2) {
                        stitchCandidates.add(node.id)
                    }
                    val fy = (node.lat / fineDeg).toLong()
                    val fx = (node.lon / fineDeg).toLong()
                    val fKey = (fy shl 32) or (fx and 0xFFFFFFFFL)
                    fineGrid.getOrPut(fKey) { ArrayList(4) }.add(node)
                }

                for (u in stitchCandidates) {
                    val uNode = nodesMap[u] ?: continue
                    val uEdges = adj[u]
                    val uDeg = uEdges?.size ?: 0
                    val maxStitchDist = if (uDeg <= 1) 35 else 18 // 端点は35m、中間点は18m以内の分断T字路を結合
                    val fy = (uNode.lat / fineDeg).toLong()
                    val fx = (uNode.lon / fineDeg).toLong()

                    var bestV: Long? = null
                    var bestD = Int.MAX_VALUE

                    for (dy in -1L..1L) {
                        for (dx in -1L..1L) {
                            val fKey = ((fy + dy) shl 32) or ((fx + dx) and 0xFFFFFFFFL)
                            val neighbors = fineGrid[fKey] ?: continue
                            for (vNode in neighbors) {
                                val v = vNode.id
                                if (v == u) continue
                                if (uEdges != null && uEdges.any { it.toNode == v }) continue
                                // 既に共通の隣接ノードを持っている場合は三角形の重複辺を作らない
                                val vEdges = adj[v]
                                if (uEdges != null && vEdges != null && uEdges.any { ue -> vEdges.any { ve -> ve.toNode == ue.toNode } }) {
                                    continue
                                }

                                val d = calcDistanceMeters(uNode.lat, uNode.lon, vNode.lat, vNode.lon)
                                if (d <= maxStitchDist && d < bestD) {
                                    bestD = d
                                    bestV = v
                                }
                            }
                        }
                    }

                    if (bestV != null) {
                        val d = maxOf(1, bestD)
                        adj.getOrPut(u) { ArrayList(4) }.add(GraphEdge(bestV, d, isWalk = true, isBike = true, roadClass = 4))
                        adj.getOrPut(bestV) { ArrayList(4) }.add(GraphEdge(u, d, isWalk = true, isBike = true, roadClass = 4))
                    }
                }
            }

            // 4. A* 探索 (無駄な遠回りを徹底排除した最短・直進バランス型コスト設定)
            val dist = HashMap<Long, Double>(minOf(nodesMap.size, 16384))
            val prev = HashMap<Long, Pair<Long, GraphEdge>>(minOf(nodesMap.size, 16384))
            val pq = PriorityQueue<SearchState>(512)

            dist[startNodeId] = 0.0
            // 最小コスト係数(0.92)と一致させた厳密なヒューリスティックにより、逆方向や横方向への無駄な探索・迂回を防止
            val heuristicScale = if (mode == TravelMode.TRANSIT) 0.55 else 0.92
            val initialH = calcDistanceMeters(startNode.lat, startNode.lon, goalNode.lat, goalNode.lon) * heuristicScale
            pq.add(SearchState(startNodeId, 0.0, initialH))

            var found = false
            var bestNodeId = startNodeId
            var bestDistToGoal = calcDistanceMeters(startNode.lat, startNode.lon, goalNode.lat, goalNode.lon)

            var searchSteps = 0
            val maxSearchSteps = if (mode == TravelMode.TRANSIT) 25_000 else 65_000

            while (pq.isNotEmpty() && searchSteps < maxSearchSteps) {
                searchSteps++
                val curr = pq.poll() ?: break
                val u = curr.nodeId

                val uNode = nodesMap[u] ?: continue
                val distToGoal = calcDistanceMeters(uNode.lat, uNode.lon, goalNode.lat, goalNode.lon)
                if (distToGoal < bestDistToGoal) {
                    bestDistToGoal = distToGoal
                    bestNodeId = u
                }

                if (u == goalNodeId) {
                    found = true
                    break
                }

                if (curr.cost > (dist[u] ?: Double.MAX_VALUE)) {
                    continue
                }

                val edges = adj[u] ?: continue
                for (edge in edges) {
                    val v = edge.toNode
                    val vNode = nodesMap[v] ?: continue

                    // 道路種別によるコスト係数:
                    // 以前は1級道路(0.80)と生活道路・細街路(1.45)の差が1.8倍以上あったため、
                    // 「目の前の道を300m直進すれば着くのに、わざわざ500m遠回りして大通りやサイクリングロードを経由する」現象が起きていた。
                    // 差を 0.92〜1.08 の穏やかな範囲に収めることで、大通りを好みつつも絶対に不自然な遠回りをしないように改善！
                    val classFactor = when (mode) {
                        TravelMode.BICYCLE -> when (bikeProfile) {
                            BicycleRouteProfile.BALANCED -> when (edge.roadClass) {
                                1 -> 0.92   // 主要幹線 (8%優遇: 自然な範囲で優先)
                                2 -> 0.94   // 主要地方道・県道 (6%優遇)
                                3 -> 0.95   // 自転車道 (5%優遇)
                                4 -> 1.00   // 一般生活道路 (基準)
                                5 -> 1.08   // 歩行者道
                                6 -> 1.08   // 細街路
                                7 -> 1.35   // 未舗装路
                                8 -> 6.00   // 階段 (自転車は回避)
                                else -> 1.00
                            }
                            BicycleRouteProfile.FAST_MAIN_ROAD -> when (edge.roadClass) {
                                1 -> 0.80   // 主要幹線を強く優遇（信号少なく高速巡航向き）
                                2 -> 0.84   // 主要地方道・県道
                                3 -> 0.85   // 自転車道・サイクリングロード
                                4 -> 1.05   // 一般生活道路
                                5 -> 1.30   // 歩行者道
                                6 -> 1.28   // 細街路
                                7 -> 1.60   // 未舗装路
                                8 -> 8.00   // 階段
                                else -> 1.05
                            }
                            BicycleRouteProfile.SAFE_BACKSTREET -> when (edge.roadClass) {
                                1 -> 1.24   // 交通量の多い主要幹線を回避
                                2 -> 1.08   // 主要地方道
                                3 -> 0.80   // 自転車専用道・河川敷を最優先
                                4 -> 0.92   // 静かな生活道路を優遇
                                5 -> 0.98   // 歩行者自転車共用路
                                6 -> 0.96   // 細街路
                                7 -> 1.30   // 未舗装路
                                8 -> 6.50   // 階段
                                else -> 1.00
                            }
                        }
                        TravelMode.TRANSIT -> when (edge.roadClass) {
                            1 -> 0.50
                            2 -> 0.65
                            3 -> 1.50
                            4 -> 1.00
                            5 -> 10.00
                            6 -> 5.00
                            7 -> 10.00
                            8 -> 50.00
                            else -> 1.00
                        }
                        TravelMode.WALK -> when (edge.roadClass) {
                            1 -> 0.94
                            2 -> 0.96
                            3 -> 0.95
                            4 -> 1.00
                            5 -> 0.92
                            6 -> 1.04
                            7 -> 1.25
                            8 -> 1.25
                            else -> 1.00
                        }
                    }

                    var edgeCost = edge.distMeters * classFactor

                    if (prev.containsKey(u)) {
                        val fromNodeId = prev[u]!!.first
                        val prevEdge = prev[u]!!.second
                        val fromNode = nodesMap[fromNodeId]
                        if (fromNode != null) {
                            val b1 = calcBearing(fromNode.lat, fromNode.lon, uNode.lat, uNode.lon)
                            val b2 = calcBearing(uNode.lat, uNode.lon, vNode.lat, vNode.lon)
                            val diff = abs(angleDiff(b1, b2))

                            var isConsecutive = false
                            if (diff > 45.0 && prev.containsKey(fromNodeId)) {
                                val fromFromNodeId = prev[fromNodeId]!!.first
                                val fromFromNode = nodesMap[fromFromNodeId]
                                if (fromFromNode != null) {
                                    val b0 = calcBearing(fromFromNode.lat, fromFromNode.lon, fromNode.lat, fromNode.lon)
                                    isConsecutive = abs(angleDiff(b0, b1)) > 45.0
                                }
                            }

                            val turnPenalty = computeTurnPenalty(
                                angleDiffDeg = diff,
                                prevEdgeDistMeters = prevEdge.distMeters.toDouble(),
                                isConsecutiveTurn = isConsecutive,
                                prevRoadClass = prevEdge.roadClass,
                                currRoadClass = edge.roadClass,
                                mode = mode
                            )
                            edgeCost += turnPenalty
                        }
                    }

                    val newCost = curr.cost + edgeCost

                    if (newCost < (dist[v] ?: Double.MAX_VALUE)) {
                        dist[v] = newCost
                        prev[v] = Pair(u, edge)
                        val h = calcDistanceMeters(vNode.lat, vNode.lon, goalNode.lat, goalNode.lon) * heuristicScale
                        pq.add(SearchState(v, newCost, newCost + h))
                    }
                }
            }

            val targetNodeId = if (found) goalNodeId else bestNodeId
            if (!found && targetNodeId == startNodeId) {
                return directFallback
            }

            val pathNodes = ArrayList<Long>()
            val visitedInPath = HashSet<Long>()
            var curr = targetNodeId
            pathNodes.add(curr)
            visitedInPath.add(curr)
            while (curr != startNodeId && pathNodes.size < 50_000) {
                val p = prev[curr] ?: break
                curr = p.first
                if (!visitedInPath.add(curr)) break
                pathNodes.add(curr)
            }
            pathNodes.reverse()

            // 未到達時に残り区間を関東広域幹線グラフでブリッジ補完
            if (!found && bestDistToGoal > 600) {
                val lastReachedNode = nodesMap[targetNodeId]
                if (lastReachedNode != null) {
                    val bridgeStart = kantoHighwayGraph.nodes.values.minByOrNull {
                        calcDistanceMeters(lastReachedNode.lat, lastReachedNode.lon, it.lat, it.lon)
                    }
                    val bridgeGoal = kantoHighwayGraph.nodes.values.minByOrNull {
                        calcDistanceMeters(destLat, destLon, it.lat, it.lon)
                    }
                    if (bridgeStart != null && bridgeGoal != null && bridgeStart.id != bridgeGoal.id) {
                        val bDist = HashMap<Long, Double>()
                        val bPrev = HashMap<Long, Long>()
                        val bPq = PriorityQueue<SearchState>()
                        bDist[bridgeStart.id] = 0.0
                        bPq.add(SearchState(bridgeStart.id, 0.0, 0.0))
                        while (bPq.isNotEmpty()) {
                            val st = bPq.poll() ?: break
                            if (st.nodeId == bridgeGoal.id) break
                            for (ed in kantoHighwayGraph.adj[st.nodeId] ?: emptyList()) {
                                val nc = st.cost + ed.distMeters
                                if (nc < (bDist[ed.toNode] ?: Double.MAX_VALUE)) {
                                    bDist[ed.toNode] = nc
                                    bPrev[ed.toNode] = st.nodeId
                                    bPq.add(SearchState(ed.toNode, nc, nc))
                                }
                            }
                        }
                        if (bPrev.containsKey(bridgeGoal.id)) {
                            val bridgeList = ArrayList<Long>()
                            var bc = bridgeGoal.id
                            bridgeList.add(bc)
                            while (bc != bridgeStart.id && bridgeList.size < 2000) {
                                bc = bPrev[bc] ?: break
                                bridgeList.add(bc)
                            }
                            bridgeList.reverse()
                            pathNodes.addAll(bridgeList)
                        }
                    }
                }
            }

            // 出発地・目的地と最初の道路ノード間の垂直スナップによる「0m地点での偽の右左折」を防止
            val trimmedNodeIds = ArrayList<Long>(pathNodes)
            if (trimmedNodeIds.size >= 2) {
                val n0 = nodesMap[trimmedNodeIds[0]]
                val n1 = nodesMap[trimmedNodeIds[1]]
                if (n0 != null && n1 != null) {
                    val d0 = calcDistanceMeters(originLat, originLon, n0.lat, n0.lon)
                    val d1 = calcDistanceMeters(originLat, originLon, n1.lat, n1.lon)
                    val seg01 = calcDistanceMeters(n0.lat, n0.lon, n1.lat, n1.lon)
                    val snapAngle = abs(angleDiff(
                        calcBearing(originLat, originLon, n0.lat, n0.lon),
                        calcBearing(n0.lat, n0.lon, n1.lat, n1.lon)
                    ))
                    if (d0 <= 45 && snapAngle > 50.0 && d1 <= seg01 + 25) {
                        trimmedNodeIds.removeAt(0)
                    }
                }
            }
            if (trimmedNodeIds.size >= 2) {
                val nLast = nodesMap[trimmedNodeIds[trimmedNodeIds.size - 1]]
                val nPrev = nodesMap[trimmedNodeIds[trimmedNodeIds.size - 2]]
                if (nLast != null && nPrev != null) {
                    val dLast = calcDistanceMeters(nLast.lat, nLast.lon, destLat, destLon)
                    val dPrev = calcDistanceMeters(nPrev.lat, nPrev.lon, destLat, destLon)
                    val segPrevLast = calcDistanceMeters(nPrev.lat, nPrev.lon, nLast.lat, nLast.lon)
                    val snapAngle = abs(angleDiff(
                        calcBearing(nPrev.lat, nPrev.lon, nLast.lat, nLast.lon),
                        calcBearing(nLast.lat, nLast.lon, destLat, destLon)
                    ))
                    if (dLast <= 45 && snapAngle > 50.0 && dPrev <= segPrevLast + 25) {
                        trimmedNodeIds.removeAt(trimmedNodeIds.size - 1)
                    }
                }
            }

            val rawFullPath = ArrayList<Pair<Double, Double>>(trimmedNodeIds.size + 2)
            rawFullPath.add(Pair(originLat, originLon))
            for (nid in trimmedNodeIds) {
                val node = nodesMap[nid]
                if (node != null) {
                    rawFullPath.add(Pair(node.lat, node.lon))
                }
            }
            rawFullPath.add(Pair(destLat, destLon))

            // 5. グラフ短絡＆ループ迂回除去フィルタを適用し、無駄なコの字・遠回りループを除去（トリム済みノード列を渡す）
            val smoothedPath = if (mode != TravelMode.TRANSIT) {
                simplifyAndRemoveDetourLoops(rawFullPath, adj, trimmedNodeIds, nodesMap)
            } else {
                rawFullPath
            }

            val cleanedPath = ArrayList<Pair<Double, Double>>(smoothedPath.size)
            for (pt in smoothedPath) {
                if (cleanedPath.isEmpty() ||
                    calcDistanceMeters(cleanedPath.last().first, cleanedPath.last().second, pt.first, pt.second) >= 2) {
                    cleanedPath.add(pt)
                }
            }

            var totalRoadDist = 0
            for (i in 0 until cleanedPath.size - 1) {
                totalRoadDist += calcDistanceMeters(
                    cleanedPath[i].first, cleanedPath[i].second,
                    cleanedPath[i + 1].first, cleanedPath[i + 1].second
                )
            }

            if (mode == TravelMode.TRANSIT && directMeters > 120 && totalRoadDist > directMeters * 4.2 + 250) {
                return directFallback
            }

            val totalDuration = if (mode == TravelMode.BICYCLE && bikeProfile.speedKmh > 0.0) {
                kotlin.math.ceil((totalRoadDist / 1000.0) / bikeProfile.speedKmh * 60.0).toInt().coerceAtLeast(1)
            } else {
                travelDurationMinutes(totalRoadDist, mode)
            }

            val res = RoadRouteResult(
                path = cleanedPath,
                distanceMeters = totalRoadDist,
                durationMinutes = totalDuration,
                isRoadBased = true
            )
            routeCache[cacheKey] = res
            res
        } catch (e: Throwable) {
            android.util.Log.e("RoadRouter", "Road route search failed gracefully", e)
            directFallback
        }
    }

    /**
     * 指定座標列に最も近い道路エッジの road_class (1:幹線, 2:中規模, 3:自転車道, 4:生活道路, 5:歩行者道/緑道, 6:細街路/路地, 7:未舗装, 8:階段)
     * を roads.db / roads_kanto.db からオフライン高速サンプリングする。
     */
    fun sampleRoadClassesForPoints(points: List<Pair<Double, Double>>): IntArray {
        val result = IntArray(points.size) { 0 }
        if (points.isEmpty() || databases.isEmpty()) return result

        // インデックス済み grid 単位でまとめてクエリする
        val pointsByGrid = HashMap<Int, MutableList<Int>>()
        for (i in points.indices) {
            val g = gridCellKey(points[i].first, points[i].second)
            pointsByGrid.getOrPut(g) { ArrayList() }.add(i)
        }

        val bestDist = DoubleArray(points.size) { 48.0 } // 48m以内の最近傍道路ノードを採用

        for ((gridKey, indices) in pointsByGrid) {
            for (db in databases) {
                if (!db.isOpen) continue
                try {
                    val nodeClassMap = HashMap<Int, Int>(256)
                    db.rawQuery(
                        "SELECT u, v, road_class FROM road_edges WHERE grid = ?",
                        arrayOf(gridKey.toString())
                    ).use { c ->
                        while (c.moveToNext()) {
                            val u = c.getInt(0)
                            val v = c.getInt(1)
                            val rc = c.getInt(2)
                            // 階段(8)・未舗装(7)・自転車道(3)は案内上の重要度が高いため優先保持、それ以外は上位道路優先
                            fun mergeClass(old: Int?, curr: Int): Int {
                                if (old == null) return curr
                                if (curr == 8 || old == 8) return 8
                                if (curr == 3 || old == 3) return 3
                                if (curr == 7 || old == 7) return 7
                                return minOf(old, curr)
                            }
                            nodeClassMap[u] = mergeClass(nodeClassMap[u], rc)
                            nodeClassMap[v] = mergeClass(nodeClassMap[v], rc)
                        }
                    }
                    if (nodeClassMap.isEmpty()) continue

                    db.rawQuery(
                        "SELECT id, lat, lon FROM road_nodes WHERE grid = ?",
                        arrayOf(gridKey.toString())
                    ).use { c ->
                        while (c.moveToNext()) {
                            val nid = c.getInt(0)
                            val rc = nodeClassMap[nid] ?: continue
                            val nLat = c.getDouble(1)
                            val nLon = c.getDouble(2)
                            for (ptIdx in indices) {
                                val pt = points[ptIdx]
                                val dLat = abs(nLat - pt.first)
                                if (dLat > 0.0006) continue
                                val dLon = abs(nLon - pt.second)
                                if (dLon > 0.0007) continue
                                val dm = calcDistanceMeters(pt.first, pt.second, nLat, nLon).toDouble()
                                if (dm < bestDist[ptIdx]) {
                                    bestDist[ptIdx] = dm
                                    result[ptIdx] = rc
                                }
                            }
                        }
                    }
                } catch (_: Exception) {
                    // DBクエリ失敗時は他DBまたはフォールバックへ
                }
            }
        }
        return result
    }
}

/**
 * 適正化された右左折・ジグザグ抑制ペナルティ
 * （以前の過度なペナルティによる「1回曲がるのを嫌って数百メートル大回りする現象」を解消しつつ、細かいジグザグだけをスマートに抑える）
 */
internal fun computeTurnPenalty(
    angleDiffDeg: Double,
    prevEdgeDistMeters: Double,
    isConsecutiveTurn: Boolean,
    prevRoadClass: Int,
    currRoadClass: Int,
    mode: TravelMode
): Double {
    if (angleDiffDeg <= 35.0) return 0.0

    var penalty = if (mode == TravelMode.BICYCLE) {
        when {
            angleDiffDeg >= 130.0 -> 120.0 + (angleDiffDeg - 130.0) * 0.8
            angleDiffDeg >= 85.0 -> 50.0 + (angleDiffDeg - 85.0) * 0.5
            angleDiffDeg >= 55.0 -> 32.0 + (angleDiffDeg - 55.0) * 0.6
            else -> 18.0 + (angleDiffDeg - 35.0) * 0.7
        }
    } else {
        when {
            angleDiffDeg >= 130.0 -> 70.0 + (angleDiffDeg - 130.0) * 0.5
            angleDiffDeg >= 85.0 -> 30.0 + (angleDiffDeg - 85.0) * 0.3
            angleDiffDeg >= 55.0 -> 20.0 + (angleDiffDeg - 55.0) * 0.33
            else -> 10.0 + (angleDiffDeg - 35.0) * 0.5
        }
    }

    // 頻繁な曲がり（短区間での連続ターン）ペナルティ: 70m未満ですぐまた曲がるのを強力に抑制
    if (prevEdgeDistMeters < 70.0) {
        penalty += if (mode == TravelMode.BICYCLE) 65.0 else 40.0
    }

    // 2連続ターン累積ペナルティ: 直前でも曲がっていた場合 (コの字型迂回の根絶)
    if (isConsecutiveTurn) {
        penalty += if (mode == TravelMode.BICYCLE) 75.0 else 45.0
    }

    // 大通りからの離脱ペナルティ: 大通り走行中はできるだけ直進維持 (自転車道への不要な逸脱も防止)
    if (prevRoadClass <= 2 && currRoadClass >= 3) {
        penalty += if (mode == TravelMode.BICYCLE) 50.0 else 30.0
        // 特に細街路・裏道への逸脱はさらに追加加算
        if (currRoadClass >= 6) {
            penalty += if (mode == TravelMode.BICYCLE) 35.0 else 20.0
        }
    }

    // 細街路・生活道路での右左折ペナルティ
    if (currRoadClass >= 6 || prevRoadClass >= 6) {
        penalty += if (mode == TravelMode.BICYCLE) 25.0 else 15.0
    }

    return penalty
}


// ============================================================================
// Googleマップ風 ターンバイターン道路名・路線番号・交差点案内エンジン
// ============================================================================

data class RoadNavStep(
    val stepIndex: Int,
    val maneuver: ManeuverType,
    val coord: Pair<Double, Double>,
    val pathIndex: Int,
    val distanceFromStartMeters: Int,
    val segmentDistanceMeters: Int,
    val segmentDurationMinutes: Int,
    val intersectionName: String,
    val headline: String,
    val turnVerb: String,
    val instructionTitle: String,
    val roadName: String,
    val routeNumber: String?,
    val isNationalHighway: Boolean,
    val roadDestinationLabel: String
)

data class LiveRoadGuidanceState(
    val primaryManeuver: ManeuverType,
    val distanceToNextTurnMeters: Int,
    val primaryHeadline: String,
    val primaryTurnVerb: String,
    val targetRoadName: String,
    val targetRouteNumber: String?,
    val targetIsNational: Boolean,
    val currentRoadLabel: String,
    val secondaryNextStepText: String,
    val steps: List<RoadNavStep>,
    val activeStepIndex: Int
)

object RoadTurnByTurnEngine {

    private data class NamedRoadCorridor(
        val routeNumber: String?,
        val roadName: String,
        val isNational: Boolean,
        val points: List<Pair<Double, Double>>
    )

    private data class NamedIntersection(
        val name: String,
        val lat: Double,
        val lon: Double
    )

    private data class OsrmHint(
        val lat: Double,
        val lon: Double,
        val roadName: String,
        val routeNumber: String?
    )

    private val osrmHints = java.util.Collections.synchronizedList(ArrayList<OsrmHint>())

    fun registerOsrmHint(lat: Double, lon: Double, rawName: String, rawRef: String) {
        val cleanNum = Regex("""(\d{1,3})""").find(rawRef)?.groupValues?.getOrNull(1)
            ?: Regex("""(?:国道|都道|県道|道道|府道)(\d{1,3})号""").find(rawName)?.groupValues?.getOrNull(1)
        val cleanName = rawName
            .replace(Regex("""^(東京都道|神奈川県道|埼玉県道|千葉県道|山梨県道)\d+号\s*"""), "")
            .trim()
        synchronized(osrmHints) {
            if (osrmHints.size > 600) osrmHints.subList(0, 200).clear()
            osrmHints.add(OsrmHint(lat, lon, cleanName, cleanNum))
        }
    }

    // 主要幹線道路・街道・通り・路線番号カタログ（多摩・八王子・立川・日野・国立・府中・青梅・飯能・相模原・関東全域）
    private val corridors: List<NamedRoadCorridor> by lazy {
        listOf(
            // 都道61号 山田宮の前線（美山通り・北浅川沿い）
            NamedRoadCorridor("61", "美山通り", false, listOf(
                Pair(35.7120, 139.2420), Pair(35.7025, 139.2510), Pair(35.6968, 139.2570),
                Pair(35.6915, 139.2615), Pair(35.6882, 139.2638), Pair(35.6795, 139.2712),
                Pair(35.6695, 139.2755), Pair(35.6675, 139.2772), Pair(35.6645, 139.2785),
                Pair(35.6615, 139.2810), Pair(35.6540, 139.2980), Pair(35.6445, 139.3130)
            )),
            // 都道521号 上野原八王子線（陣馬街道）
            NamedRoadCorridor("521", "陣馬街道", false, listOf(
                Pair(35.6565, 139.1850), Pair(35.6620, 139.2220), Pair(35.6640, 139.2470),
                Pair(35.6652, 139.2595), Pair(35.6685, 139.2680), Pair(35.6675, 139.2772),
                Pair(35.6625, 139.2885), Pair(35.6660, 139.2995), Pair(35.6672, 139.3025),
                Pair(35.6612, 139.3185), Pair(35.6585, 139.3235)
            )),
            // 都道46号 八王子あきる野線（高尾街道）
            NamedRoadCorridor("46", "高尾街道", false, listOf(
                Pair(35.6425, 139.2818), Pair(35.6535, 139.2915), Pair(35.6660, 139.2995),
                Pair(35.6765, 139.3055), Pair(35.6850, 139.3060), Pair(35.7020, 139.2855),
                Pair(35.7240, 139.2940)
            )),
            // 国道20号（甲州街道: 新宿〜調布〜府中〜国立〜日野〜八王子〜高尾〜相模湖〜大月〜甲府）
            NamedRoadCorridor("20", "甲州街道", true, listOf(
                Pair(35.6896, 139.7004), Pair(35.6725, 139.6215), Pair(35.6545, 139.5440),
                Pair(35.6705, 139.4800), Pair(35.6795, 139.4455), Pair(35.6825, 139.4065),
                Pair(35.6791, 139.3937), Pair(35.6675, 139.3755), Pair(35.6645, 139.3585),
                Pair(35.6580, 139.3385), Pair(35.6585, 139.3235), Pair(35.6567, 139.3126),
                Pair(35.6421, 139.2818), Pair(35.6324, 139.2699), Pair(35.6265, 139.2355),
                Pair(35.6170, 139.1889), Pair(35.6187, 139.1158), Pair(35.6132, 138.9427),
                Pair(35.6672, 138.5690)
            )),
            // 国道20号（日野バイパス: 国立インター前〜谷保〜石田大橋〜万願寺〜高倉〜大和田）
            NamedRoadCorridor("20", "日野バイパス", true, listOf(
                Pair(35.6765, 139.4480), Pair(35.6755, 139.4435), Pair(35.6765, 139.4385),
                Pair(35.6762, 139.4312), Pair(35.6758, 139.4285), Pair(35.6720, 139.4235),
                Pair(35.6710, 139.4180), Pair(35.6685, 139.4135), Pair(35.6650, 139.3980),
                Pair(35.6675, 139.3755), Pair(35.6645, 139.3585)
            )),
            // 都道256号 八王子国立線（甲州街道・日野橋〜日野駅〜立川境）
            NamedRoadCorridor("256", "甲州街道", false, listOf(
                Pair(35.6865, 139.4110), Pair(35.6825, 139.4065), Pair(35.6791, 139.3937),
                Pair(35.6710, 139.3820)
            )),
            // 都道16号・145号（富士見通り・大学通り: 国立〜矢川〜谷保）
            NamedRoadCorridor("145", "大学通り", false, listOf(
                Pair(35.6992, 139.4462), Pair(35.6910, 139.4465), Pair(35.6830, 139.4470),
                Pair(35.6795, 139.4455)
            )),
            NamedRoadCorridor("16", "富士見通り", false, listOf(
                Pair(35.6992, 139.4462), Pair(35.6915, 139.4390), Pair(35.6845, 139.4330),
                Pair(35.6830, 139.4470)
            )),
            // 都道14号 新宿国立線（東八道路）
            NamedRoadCorridor("14", "東八道路", false, listOf(
                Pair(35.6830, 139.5600), Pair(35.6820, 139.5100), Pair(35.6815, 139.4750),
                Pair(35.6790, 139.4500), Pair(35.6765, 139.4385)
            )),
            // 国道16号（東京環状: 橋本〜相原〜片倉〜八王子〜拝島橋〜福生〜瑞穂〜入間〜川越）
            NamedRoadCorridor("16", "国道16号", true, listOf(
                Pair(35.5948, 139.3450), Pair(35.6070, 139.3315), Pair(35.6395, 139.3412),
                Pair(35.6556, 139.3389), Pair(35.6655, 139.3395), Pair(35.6855, 139.3385),
                Pair(35.7105, 139.3445), Pair(35.7368, 139.3422), Pair(35.7712, 139.3468),
                Pair(35.8285, 139.3650), Pair(35.9072, 139.4830)
            )),
            // 国道411号（滝山街道・青梅街道: 八王子左入〜戸吹〜秋川〜河辺〜青梅〜御嶽〜奥多摩）
            NamedRoadCorridor("411", "滝山街道", true, listOf(
                Pair(35.6855, 139.3385), Pair(35.6960, 139.3120), Pair(35.7020, 139.2855),
                Pair(35.7250, 139.2880), Pair(35.7480, 139.2870), Pair(35.7845, 139.2862)
            )),
            NamedRoadCorridor("411", "青梅街道", true, listOf(
                Pair(35.7845, 139.2862), Pair(35.7882, 139.2760), Pair(35.7904, 139.2580),
                Pair(35.7875, 139.2250), Pair(35.8012, 139.1825), Pair(35.8095, 139.0965)
            )),
            // 都道169号 淵上日野線（新滝山街道）
            NamedRoadCorridor("169", "新滝山街道", false, listOf(
                Pair(35.6855, 139.3385), Pair(35.6980, 139.3220), Pair(35.7080, 139.2920),
                Pair(35.7220, 139.2750)
            )),
            // 都道32号 八王子五日市線（秋川街道）
            NamedRoadCorridor("32", "秋川街道", false, listOf(
                Pair(35.6610, 139.3320), Pair(35.6765, 139.3055), Pair(35.6850, 139.3060),
                Pair(35.7020, 139.2855), Pair(35.7280, 139.2650), Pair(35.7330, 139.2270)
            )),
            // 都道29号 奥多摩あきる野線（新奥多摩街道・奥多摩街道）
            NamedRoadCorridor("29", "新奥多摩街道", false, listOf(
                Pair(35.6865, 139.4110), Pair(35.6950, 139.3920), Pair(35.7030, 139.3650),
                Pair(35.7105, 139.3445), Pair(35.7350, 139.3250), Pair(35.7550, 139.3080),
                Pair(35.7760, 139.3015)
            )),
            // 都道59号 八王子武蔵村山線（多摩大橋通り）
            NamedRoadCorridor("59", "多摩大橋通り", false, listOf(
                Pair(35.6645, 139.3585), Pair(35.6860, 139.3688), Pair(35.7020, 139.3720),
                Pair(35.7150, 139.3750), Pair(35.7450, 139.3820)
            )),
            // 都道503号 相模原立川線（多摩モノレール通り）
            NamedRoadCorridor("503", "多摩モノレール通り", false, listOf(
                Pair(35.6981, 139.4138), Pair(35.6875, 139.4035), Pair(35.6685, 139.4135),
                Pair(35.6615, 139.4130), Pair(35.6420, 139.4080), Pair(35.6250, 139.4240)
            )),
            // 都道155号 町田平山八王子線（平山通り）
            NamedRoadCorridor("155", "平山通り", false, listOf(
                Pair(35.6567, 139.3126), Pair(35.6480, 139.3150), Pair(35.6445, 139.3280),
                Pair(35.6465, 139.3620), Pair(35.6485, 139.3800), Pair(35.6590, 139.3815)
            )),
            // 都道173号 上館日野線（北野街道）
            NamedRoadCorridor("173", "北野街道", false, listOf(
                Pair(35.6421, 139.2818), Pair(35.6390, 139.3020), Pair(35.6410, 139.3250),
                Pair(35.6445, 139.3540), Pair(35.6520, 139.3880), Pair(35.6615, 139.4130)
            )),
            // 都道20号・160号（野猿街道）
            NamedRoadCorridor("20", "野猿街道", false, listOf(
                Pair(35.6530, 139.3389), Pair(35.6420, 139.3520), Pair(35.6320, 139.3780),
                Pair(35.6290, 139.4120), Pair(35.6480, 139.4480)
            )),
            // 都道47号 八王子町田線（町田街道）
            NamedRoadCorridor("47", "町田街道", false, listOf(
                Pair(35.6421, 139.2818), Pair(35.6250, 139.2950), Pair(35.6070, 139.3315),
                Pair(35.5815, 139.3705), Pair(35.5422, 139.4452)
            )),
            // 都道9号・41号（川崎街道）
            NamedRoadCorridor("9", "川崎街道", false, listOf(
                Pair(35.6615, 139.4130), Pair(35.6510, 139.4465), Pair(35.6442, 139.5042),
                Pair(35.6208, 139.5695), Pair(35.5992, 139.6110), Pair(35.5314, 139.6969)
            )),
            // 都道17号・9号（府中街道）
            NamedRoadCorridor("17", "府中街道", false, listOf(
                Pair(35.7600, 139.4680), Pair(35.7310, 139.4765), Pair(35.6998, 139.4660),
                Pair(35.6685, 139.4685), Pair(35.6442, 139.5042), Pair(35.6208, 139.5695)
            )),
            // 都道18号（鎌倉街道）
            NamedRoadCorridor("18", "鎌倉街道", false, listOf(
                Pair(35.6705, 139.4800), Pair(35.6580, 139.4580), Pair(35.6510, 139.4465),
                Pair(35.6250, 139.4240), Pair(35.5422, 139.4452)
            )),
            // 都道7号（五日市街道）
            NamedRoadCorridor("7", "五日市街道", false, listOf(
                Pair(35.7040, 139.5600), Pair(35.7120, 139.4800), Pair(35.7180, 139.4150),
                Pair(35.7210, 139.3437), Pair(35.7280, 139.2650), Pair(35.7330, 139.2270)
            )),
            // 都道5号（青梅街道・新青梅街道）
            NamedRoadCorridor("5", "青梅街道", false, listOf(
                Pair(35.6930, 139.6900), Pair(35.7280, 139.5400), Pair(35.7450, 139.4200),
                Pair(35.7712, 139.3468), Pair(35.7882, 139.2760)
            )),
            // 成木街道・小曽木街道・県道28号・県道30号（青梅〜飯能〜高麗川）
            NamedRoadCorridor("28", "成木街道・小曽木街道", false, listOf(
                Pair(35.7882, 139.2760), Pair(35.8012, 139.2815), Pair(35.8195, 139.2825),
                Pair(35.8336, 139.2952), Pair(35.8515, 139.3182)
            )),
            NamedRoadCorridor("30", "飯能寄居線", false, listOf(
                Pair(35.8515, 139.3182), Pair(35.8555, 139.3228), Pair(35.8705, 139.3282),
                Pair(35.8878, 139.3348), Pair(35.8962, 139.3379)
            )),
            NamedRoadCorridor("299", "国道299号", true, listOf(
                Pair(35.8515, 139.3182), Pair(35.8758, 139.3125), Pair(35.8825, 139.2995),
                Pair(35.8962, 139.3379)
            )),
            // 浅川ゆったりロード（サイクリングロード・遊歩道）
            NamedRoadCorridor(null, "浅川ゆったりロード", false, listOf(
                Pair(35.6500, 139.2920), Pair(35.6610, 139.3180), Pair(35.6655, 139.3395),
                Pair(35.6580, 139.3650), Pair(35.6560, 139.3950), Pair(35.6650, 139.4150)
            )),
            // 多摩川サイクリングロード
            NamedRoadCorridor(null, "多摩川サイクリングロード", false, listOf(
                Pair(35.7550, 139.3020), Pair(35.7105, 139.3445), Pair(35.6860, 139.3688),
                Pair(35.6825, 139.4065), Pair(35.6720, 139.4235), Pair(35.6600, 139.4500),
                Pair(35.6442, 139.5042)
            ))
        )
    }

    // 主要交差点・橋梁・バス停・ランドマーク辞書
    private val intersections: List<NamedIntersection> by lazy {
        listOf(
            NamedIntersection("美山町", 35.7025, 139.2510),
            NamedIntersection("萩園", 35.6968, 139.2570),
            NamedIntersection("馬込松木", 35.6915, 139.2615),
            NamedIntersection("御屋敷入口", 35.6882, 139.2638),
            NamedIntersection("小津町入口", 35.6795, 139.2712),
            NamedIntersection("川原宿大橋", 35.6695, 139.2755),
            NamedIntersection("川原宿", 35.6675, 139.2772),
            NamedIntersection("下恩方町", 35.6645, 139.2785),
            NamedIntersection("恩方営業所", 35.6652, 139.2595),
            NamedIntersection("恩方ターミナル", 35.6640, 139.2470),
            NamedIntersection("大久保", 35.6685, 139.2680),
            NamedIntersection("小田野", 35.6625, 139.2885),
            NamedIntersection("四谷並木橋", 35.6660, 139.2995),
            NamedIntersection("四谷", 35.6672, 139.3025),
            NamedIntersection("楢原", 35.6765, 139.3055),
            NamedIntersection("犬目", 35.6850, 139.3060),
            NamedIntersection("戸吹", 35.7020, 139.2855),
            NamedIntersection("元本郷", 35.6612, 139.3185),
            NamedIntersection("追分", 35.6585, 139.3235),
            NamedIntersection("千人町", 35.6572, 139.3175),
            NamedIntersection("西八王子駅入口", 35.6567, 139.3126),
            NamedIntersection("並木町", 35.6535, 139.3025),
            NamedIntersection("東浅川", 35.6465, 139.2915),
            NamedIntersection("高尾駅北口", 35.6425, 139.2818),
            NamedIntersection("高尾駅南口", 35.6405, 139.2822),
            NamedIntersection("高尾山口駅前", 35.6324, 139.2699),
            NamedIntersection("八幡町", 35.6582, 139.3315),
            NamedIntersection("八王子駅入口", 35.6580, 139.3385),
            NamedIntersection("浅川大橋南", 35.6655, 139.3395),
            NamedIntersection("稲荷坂", 35.6725, 139.3390),
            NamedIntersection("左入", 35.6855, 139.3385),
            NamedIntersection("大和田", 35.6645, 139.3585),
            NamedIntersection("大和田橋南", 35.6615, 139.3525),
            NamedIntersection("北八王子駅入口", 35.6697, 139.3524),
            NamedIntersection("小宮駅入口", 35.6860, 139.3688),
            NamedIntersection("多摩大橋北", 35.6945, 139.3705),
            NamedIntersection("石川入口", 35.6695, 139.3695),
            NamedIntersection("高倉町", 35.6675, 139.3755),
            NamedIntersection("日野台", 35.6710, 139.3820),
            NamedIntersection("日野駅前", 35.6791, 139.3937),
            NamedIntersection("豊田駅北口", 35.6595, 139.3815),
            NamedIntersection("高幡不動駅前", 35.6615, 139.4130),
            NamedIntersection("日野橋南詰", 35.6825, 139.4065),
            NamedIntersection("日野橋北詰", 35.6865, 139.4110),
            NamedIntersection("立日橋北", 35.6875, 139.4035),
            NamedIntersection("万願寺", 35.6685, 139.4135),
            NamedIntersection("万願寺一丁目", 35.6710, 139.4180),
            NamedIntersection("石田一丁目", 35.6685, 139.4220),
            NamedIntersection("石田大橋南", 35.6720, 139.4235),
            NamedIntersection("石田大橋北", 35.6758, 139.4285),
            NamedIntersection("泉四丁目", 35.6762, 139.4312),
            NamedIntersection("泉一丁目", 35.6735, 139.4360),
            NamedIntersection("国立インター前", 35.6765, 139.4385),
            NamedIntersection("谷保六丁目", 35.6755, 139.4435),
            NamedIntersection("谷保天神前", 35.6795, 139.4455),
            NamedIntersection("谷保駅北口", 35.6830, 139.4470),
            NamedIntersection("矢川駅入口", 35.6860, 139.4385),
            NamedIntersection("青柳", 35.6845, 139.4285),
            NamedIntersection("西国立入口", 35.6935, 139.4245),
            NamedIntersection("錦町", 35.6920, 139.4190),
            NamedIntersection("立川駅南口", 35.6968, 139.4138),
            NamedIntersection("立川駅北口", 35.6995, 139.4138),
            NamedIntersection("国立駅南口", 35.6992, 139.4462),
            NamedIntersection("西国分寺", 35.6998, 139.4660),
            NamedIntersection("分倍河原", 35.6685, 139.4685),
            NamedIntersection("府中本町", 35.6658, 139.4772),
            NamedIntersection("府中駅前", 35.6720, 139.4800),
            NamedIntersection("関戸橋北", 35.6535, 139.4510),
            NamedIntersection("聖蹟桜ヶ丘", 35.6505, 139.4468),
            NamedIntersection("拝島橋北", 35.7105, 139.3445),
            NamedIntersection("拝島駅前", 35.7210, 139.3437),
            NamedIntersection("福生駅前", 35.7420, 139.3275),
            NamedIntersection("羽村駅前", 35.7586, 139.3110),
            NamedIntersection("小作坂下", 35.7760, 139.3015),
            NamedIntersection("河辺駅北口", 35.7865, 139.2862),
            NamedIntersection("東青梅", 35.7882, 139.2760),
            NamedIntersection("青梅駅前", 35.7904, 139.2580),
            NamedIntersection("小曾木福祉センター前", 35.8195, 139.2825),
            NamedIntersection("飯能河原", 35.8505, 139.3130),
            NamedIntersection("飯能駅前", 35.8515, 139.3182),
            NamedIntersection("東飯能", 35.8555, 139.3228),
            NamedIntersection("高麗川駅入口", 35.8962, 139.3379),
            NamedIntersection("片倉", 35.6395, 139.3412),
            NamedIntersection("八王子みなみ野", 35.6265, 139.3310),
            NamedIntersection("相原", 35.6070, 139.3315),
            NamedIntersection("橋本駅北口", 35.5948, 139.3450),
            NamedIntersection("相模原駅前", 35.5815, 139.3705),
            NamedIntersection("町田駅前", 35.5422, 139.4452)
        )
    }

    private fun pointToSegmentMetersAndBearing(
        lat: Double,
        lon: Double,
        aLat: Double,
        aLon: Double,
        bLat: Double,
        bLon: Double
    ): Pair<Int, Double> {
        val cosLat = cos(Math.toRadians(lat))
        val ax = (aLon - lon) * cosLat * 111320.0
        val ay = (aLat - lat) * 110540.0
        val bx = (bLon - lon) * cosLat * 111320.0
        val by = (bLat - lat) * 110540.0
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        val t = if (lenSq > 1e-6) (-(ax * dx + ay * dy) / lenSq).coerceIn(0.0, 1.0) else 0.0
        val px = ax + t * dx
        val py = ay + t * dy
        val distM = hypot(px, py).toInt()
        val brg = calcBearing(aLat, aLon, bLat, bLon)
        return Pair(distM, brg)
    }

    private fun axialAngleDiff(b1: Double, b2: Double): Double {
        val d = abs(angleDiff(b1, b2))
        return minOf(d, 180.0 - d)
    }

    // ある区間 (p1 -> p2) がどの道路（街道・通り・路線番号）に属するかを特定
    private fun resolveCorridorForSegment(
        p1: Pair<Double, Double>,
        p2: Pair<Double, Double>
    ): Triple<String?, String, Boolean> {
        val midLat = (p1.first + p2.first) * 0.5
        val midLon = (p1.second + p2.second) * 0.5
        val segBrg = calcBearing(p1.first, p1.second, p2.first, p2.second)

        // 1. OSRMヒントがあれば優先照合
        synchronized(osrmHints) {
            var bestHint: OsrmHint? = null
            var bestHintDist = 180
            for (h in osrmHints) {
                val d = calcDistanceMeters(midLat, midLon, h.lat, h.lon)
                if (d < bestHintDist && (h.roadName.isNotBlank() || h.routeNumber != null)) {
                    bestHintDist = d
                    bestHint = h
                }
            }
            if (bestHint != null && bestHint!!.roadName.isNotBlank()) {
                val num = bestHint!!.routeNumber
                val isNat = bestHint!!.roadName.contains("国道") || num in setOf("16", "20", "246", "254", "299", "411", "463")
                return Triple(num, bestHint!!.roadName, isNat)
            }
        }

        // 2. 内蔵の主要道路コリドー辞書と距離＋方位角で照合
        var bestCorridor: NamedRoadCorridor? = null
        var bestScore = Double.MAX_VALUE

        for (corr in corridors) {
            val pts = corr.points
            for (i in 0 until pts.size - 1) {
                val (distM, corrBrg) = pointToSegmentMetersAndBearing(
                    midLat, midLon,
                    pts[i].first, pts[i].second,
                    pts[i + 1].first, pts[i + 1].second
                )
                if (distM > 520) continue
                val angleDelta = axialAngleDiff(segBrg, corrBrg)
                if (angleDelta > 52.0) continue
                val score = distM + angleDelta * 4.5
                if (score < bestScore) {
                    bestScore = score
                    bestCorridor = corr
                }
            }
        }

        if (bestCorridor != null) {
            return Triple(bestCorridor.routeNumber, bestCorridor.roadName, bestCorridor.isNational)
        }

        // 3. 一般道フォールバック（方位表現つき）
        val dirName = bearingToJapaneseDirection(segBrg)
        return Triple(null, "${dirName}方向の道路", false)
    }

    private fun resolveIntersectionName(lat: Double, lon: Double): String? {
        var best: NamedIntersection? = null
        var bestDist = 420
        for (inter in intersections) {
            val d = calcDistanceMeters(lat, lon, inter.lat, inter.lon)
            if (d < bestDist) {
                bestDist = d
                best = inter
            }
        }
        return best?.name
    }

    private fun bearingToJapaneseDirection(brg: Double): String {
        val norm = ((brg % 360.0) + 360.0) % 360.0
        return when {
            norm < 22.5 || norm >= 337.5 -> "北"
            norm < 67.5 -> "北東"
            norm < 112.5 -> "東"
            norm < 157.5 -> "南東"
            norm < 202.5 -> "南"
            norm < 247.5 -> "南西"
            norm < 292.5 -> "西"
            else -> "北西"
        }
    }

    private fun turnVerbOf(maneuver: ManeuverType): String = when (maneuver) {
        ManeuverType.TURN_LEFT -> "左折"
        ManeuverType.TURN_RIGHT -> "右折"
        ManeuverType.SLIGHT_LEFT -> "斜め左"
        ManeuverType.SLIGHT_RIGHT -> "斜め右"
        ManeuverType.UTURN -> "Uターン"
        ManeuverType.ARRIVE -> "到着"
        ManeuverType.STRAIGHT -> "直進"
    }

    // 経路座標リストから Googleマップ風のターンバイターン詳細ステップ一覧を生成
    fun generateSteps(
        path: List<Pair<Double, Double>>,
        mode: TravelMode = TravelMode.BICYCLE,
        originName: String = "出発地",
        destName: String = "目的地"
    ): List<RoadNavStep> {
        val cleanDest = destName.removeSuffix("駅").trim().ifEmpty { "目的地" }
        val cleanOrigin = originName.removeSuffix("駅").trim().ifEmpty { "出発地" }

        if (path.size < 2) {
            return listOf(
                RoadNavStep(
                    stepIndex = 0,
                    maneuver = ManeuverType.ARRIVE,
                    coord = path.firstOrNull() ?: Pair(35.68, 139.76),
                    pathIndex = 0,
                    distanceFromStartMeters = 0,
                    segmentDistanceMeters = 0,
                    segmentDurationMinutes = 1,
                    intersectionName = cleanDest,
                    headline = cleanDest,
                    turnVerb = "到着",
                    instructionTitle = "$cleanDest に到着",
                    roadName = cleanDest,
                    routeNumber = null,
                    isNationalHighway = false,
                    roadDestinationLabel = "目的地周辺"
                )
            )
        }

        // 各頂点の累積距離を事前計算
        val cumDist = IntArray(path.size)
        for (i in 1 until path.size) {
            cumDist[i] = cumDist[i - 1] + calcDistanceMeters(
                path[i - 1].first, path[i - 1].second,
                path[i].first, path[i].second
            )
        }
        val totalDist = cumDist.last().coerceAtLeast(1)

        fun signedTurnAngleDeg(inBrg: Double, outBrg: Double): Double {
            return ((outBrg - inBrg + 540.0) % 360.0) - 180.0
        }

        // 35m〜55m前後のルックバック・ルックアヘッド窓を用いて交差点の実際の屈折角を計算
        data class TurnCandidate(
            val pathIdx: Int,
            val distFromStart: Int,
            val angle: Double,
            val maneuver: ManeuverType
        )

        val rawTurns = ArrayList<TurnCandidate>()
        for (i in 1 until path.size - 1) {
            val dHere = cumDist[i]
            // 出発直後(35m以内)と到着直前(25m以内)の微細なスナップ角は除外
            if (dHere < 35 || (totalDist - dHere) < 25) continue

            var backIdx = i - 1
            while (backIdx > 0 && (dHere - cumDist[backIdx]) < 35) {
                backIdx--
            }
            var fwdIdx = i + 1
            while (fwdIdx < path.size - 1 && (cumDist[fwdIdx] - dHere) < 35) {
                fwdIdx++
            }

            val bIn = calcBearing(path[backIdx].first, path[backIdx].second, path[i].first, path[i].second)
            val bOut = calcBearing(path[i].first, path[i].second, path[fwdIdx].first, path[fwdIdx].second)
            val diff = signedTurnAngleDeg(bIn, bOut)
            val absDiff = abs(diff)

            if (absDiff >= 34.0) {
                val mType = when {
                    absDiff >= 145.0 -> ManeuverType.UTURN
                    diff >= 55.0 -> ManeuverType.TURN_RIGHT
                    diff <= -55.0 -> ManeuverType.TURN_LEFT
                    diff > 0 -> ManeuverType.SLIGHT_RIGHT
                    else -> ManeuverType.SLIGHT_LEFT
                }
                rawTurns.add(TurnCandidate(i, dHere, diff, mType))
            }
        }

        // 近接する複数頂点（1つの交差点のカーブや道なり屈折）をピーク1点に統合し、S字カーブの相殺も除去
        val filteredTurns = ArrayList<TurnCandidate>()
        var idx = 0
        while (idx < rawTurns.size) {
            var best = rawTurns[idx]
            var j = idx + 1
            while (j < rawTurns.size && (rawTurns[j].distFromStart - best.distFromStart) <= 80) {
                if (abs(rawTurns[j].angle) > abs(best.angle)) {
                    best = rawTurns[j]
                }
                j++
            }
            val checkBackDist = (best.distFromStart - 90).coerceAtLeast(0)
            val checkFwdDist = (best.distFromStart + 90).coerceAtMost(totalDist)
            var bIdx = best.pathIdx
            while (bIdx > 0 && cumDist[bIdx] > checkBackDist) bIdx--
            var fIdx = best.pathIdx
            while (fIdx < path.size - 1 && cumDist[fIdx] < checkFwdDist) fIdx++

            val macroIn = calcBearing(path[bIdx].first, path[bIdx].second, path[best.pathIdx].first, path[best.pathIdx].second)
            val macroOut = calcBearing(path[best.pathIdx].first, path[best.pathIdx].second, path[fIdx].first, path[fIdx].second)
            val macroDiff = abs(signedTurnAngleDeg(macroIn, macroOut))

            val corrBefore = resolveCorridorForSegment(path[bIdx], path[best.pathIdx])
            val corrAfter = resolveCorridorForSegment(path[best.pathIdx], path[fIdx])
            val roadChanged = corrBefore.second != corrAfter.second && !corrAfter.second.endsWith("方向の道路")

            if (macroDiff >= 32.0 || roadChanged) {
                if (filteredTurns.isEmpty() || (best.distFromStart - filteredTurns.last().distFromStart) >= 85) {
                    filteredTurns.add(best)
                }
            }
            idx = j
        }

        // 緩やかな角度で別の主要街道・バイパスへ合流・分岐する箇所（例：追分で陣馬街道➔甲州街道、高倉で甲州街道➔日野バイパスなど）も漏れなくステップ化
        val corridorTransitions = ArrayList<TurnCandidate>()
        var lastKnownCorrName = ""
        var lastSampleIdx = 0
        for (i in 1 until path.size - 1) {
            if (cumDist[i] - cumDist[lastSampleIdx] < 180) continue
            val segCorr = resolveCorridorForSegment(path[lastSampleIdx], path[i])
            val cName = segCorr.second
            if (!cName.endsWith("方向の道路")) {
                if (lastKnownCorrName.isNotEmpty() && cName != lastKnownCorrName) {
                    val transitionIdx = lastSampleIdx
                    val dTrans = cumDist[transitionIdx]
                    val nearExisting = filteredTurns.any { abs(it.distFromStart - dTrans) <= 350 } ||
                        corridorTransitions.any { abs(it.distFromStart - dTrans) <= 350 }
                    if (!nearExisting && dTrans in 120..(totalDist - 120)) {
                        var bIdx = transitionIdx
                        while (bIdx > 0 && (dTrans - cumDist[bIdx]) < 60) bIdx--
                        var fIdx = transitionIdx
                        while (fIdx < path.size - 1 && (cumDist[fIdx] - dTrans) < 60) fIdx++
                        val bIn = calcBearing(path[bIdx].first, path[bIdx].second, path[transitionIdx].first, path[transitionIdx].second)
                        val bOut = calcBearing(path[transitionIdx].first, path[transitionIdx].second, path[fIdx].first, path[fIdx].second)
                        val ang = signedTurnAngleDeg(bIn, bOut)
                        val mType = when {
                            ang >= 45.0 -> ManeuverType.TURN_RIGHT
                            ang <= -45.0 -> ManeuverType.TURN_LEFT
                            ang >= 16.0 -> ManeuverType.SLIGHT_RIGHT
                            ang <= -16.0 -> ManeuverType.SLIGHT_LEFT
                            else -> ManeuverType.STRAIGHT
                        }
                        corridorTransitions.add(TurnCandidate(transitionIdx, dTrans, ang, mType))
                    }
                }
                lastKnownCorrName = cName
            }
            lastSampleIdx = i
        }

        val finalKeypoints = (filteredTurns + corridorTransitions)
            .sortedBy { it.distFromStart }
            .fold(ArrayList<TurnCandidate>()) { acc, cand ->
                if (acc.isEmpty() || (cand.distFromStart - acc.last().distFromStart) >= 90) {
                    acc.add(cand)
                }
                acc
            }

        // 同じ道路名（同じ路線）での小刻みな直進・微屈折ステップをスマートに結合して見やすく整理
        val steps = ArrayList<RoadNavStep>()

        // ステップ0: 出発ステップ
        val firstTargetIdx = finalKeypoints.firstOrNull()?.pathIdx ?: (path.size - 1)
        val firstSampleEnd = minOf(path.size - 1, maxOf(1, firstTargetIdx))
        val startCorr = resolveCorridorForSegment(path[0], path[firstSampleEnd])
        val firstSegDist = (cumDist[firstSampleEnd] - cumDist[0]).coerceAtLeast(1)
        val startInterName = resolveIntersectionName(path[0].first, path[0].second) ?: cleanOrigin

        steps.add(
            RoadNavStep(
                stepIndex = 0,
                maneuver = ManeuverType.STRAIGHT,
                coord = path[0],
                pathIndex = 0,
                distanceFromStartMeters = 0,
                segmentDistanceMeters = firstSegDist,
                segmentDurationMinutes = travelDurationMinutes(firstSegDist, mode),
                intersectionName = startInterName,
                headline = startCorr.second,
                turnVerb = "出発",
                instructionTitle = "$cleanOrigin を出発（${startCorr.second}）",
                roadName = startCorr.second,
                routeNumber = startCorr.first,
                isNationalHighway = startCorr.third,
                roadDestinationLabel = "${startCorr.second} を進む"
            )
        )

        // 中間右左折ステップ群
        for (k in finalKeypoints.indices) {
            val kp = finalKeypoints[k]
            val nextPathIdx = if (k + 1 < finalKeypoints.size) finalKeypoints[k + 1].pathIdx else (path.size - 1)
            val segDist = (cumDist[nextPathIdx] - cumDist[kp.pathIdx]).coerceAtLeast(1)

            // 曲がった先の道路名を判定（曲がった直後から次のポイントまでの区間）
            val lookAheadEnd = minOf(nextPathIdx, kp.pathIdx + maxOf(1, (nextPathIdx - kp.pathIdx) / 2))
            val outCorr = resolveCorridorForSegment(path[kp.pathIdx], path[lookAheadEnd.coerceAtLeast(kp.pathIdx + 1)])

            val turnPt = path[kp.pathIdx]
            val interName = resolveIntersectionName(turnPt.first, turnPt.second)
            val verb = turnVerbOf(kp.maneuver)

            // Googleマップ風のヘッドライン（交差点名があれば「川原宿」、なければ「陣馬街道 へ左折」等）
            val headlineText = interName ?: if (!outCorr.second.endsWith("方向の道路")) {
                outCorr.second
            } else {
                "次の交差点を$verb"
            }

            val instructionText = when {
                interName != null && kp.maneuver == ManeuverType.STRAIGHT -> "$interName を直進"
                interName != null -> "$interName を$verb"
                !outCorr.second.endsWith("方向の道路") -> "${outCorr.second} へ$verb"
                else -> "交差点を$verb"
            }

            val roadDestLabel = if (!outCorr.second.endsWith("方向の道路")) {
                "${outCorr.second} へ"
            } else {
                "${cleanDest}方面 へ"
            }

            // もし直前のステップと道路名も交差点名も完全に同一で、かつ斜め程度の微屈折なら前のステップに距離を合算
            val prevStep = steps.lastOrNull()
            if (prevStep != null && prevStep.stepIndex > 0 &&
                prevStep.roadName == outCorr.second &&
                interName != null && prevStep.intersectionName == interName &&
                (kp.maneuver == ManeuverType.SLIGHT_LEFT || kp.maneuver == ManeuverType.SLIGHT_RIGHT || kp.maneuver == ManeuverType.STRAIGHT)
            ) {
                val mergedDist = prevStep.segmentDistanceMeters + segDist
                steps[steps.lastIndex] = prevStep.copy(
                    segmentDistanceMeters = mergedDist,
                    segmentDurationMinutes = travelDurationMinutes(mergedDist, mode)
                )
                continue
            }

            steps.add(
                RoadNavStep(
                    stepIndex = steps.size,
                    maneuver = kp.maneuver,
                    coord = turnPt,
                    pathIndex = kp.pathIdx,
                    distanceFromStartMeters = kp.distFromStart,
                    segmentDistanceMeters = segDist,
                    segmentDurationMinutes = travelDurationMinutes(segDist, mode),
                    intersectionName = interName ?: "",
                    headline = headlineText,
                    turnVerb = verb,
                    instructionTitle = instructionText,
                    roadName = outCorr.second,
                    routeNumber = outCorr.first,
                    isNationalHighway = outCorr.third,
                    roadDestinationLabel = roadDestLabel
                )
            )
        }

        // 最終ステップ: 目的地到着
        steps.add(
            RoadNavStep(
                stepIndex = steps.size,
                maneuver = ManeuverType.ARRIVE,
                coord = path.last(),
                pathIndex = path.size - 1,
                distanceFromStartMeters = totalDist,
                segmentDistanceMeters = 0,
                segmentDurationMinutes = 0,
                intersectionName = cleanDest,
                headline = cleanDest,
                turnVerb = "到着",
                instructionTitle = "$cleanDest に到着",
                roadName = cleanDest,
                routeNumber = null,
                isNationalHighway = false,
                roadDestinationLabel = "目的地に到着"
            )
        )

        return steps
    }

    // ナビ実行中の現在地から「次の交差点・距離(2.1km)・道路番号バッジ([521] 陣馬街道へ)」をリアルタイム算出
    fun resolveLiveState(
        itinerary: Itinerary?,
        location: android.location.Location?,
        remainingPath: List<Pair<Double, Double>>?,
        mode: TravelMode = TravelMode.BICYCLE
    ): LiveRoadGuidanceState? {
        val roadLeg = itinerary?.legs?.firstOrNull { it.isWalk } ?: return null
        val fullPath = if (roadLeg.path.size >= 2) roadLeg.path else remainingPath ?: return null
        if (fullPath.size < 2) return null

        val effectiveMode = if (roadLeg.lineName == "自転車" || itinerary.routeKey == "bike_direct") {
            TravelMode.BICYCLE
        } else {
            mode
        }

        val steps = generateSteps(
            path = fullPath,
            mode = effectiveMode,
            originName = roadLeg.fromName,
            destName = roadLeg.toName
        )

        // 各頂点の累積距離
        val cumDist = IntArray(fullPath.size)
        for (i in 1 until fullPath.size) {
            cumDist[i] = cumDist[i - 1] + calcDistanceMeters(
                fullPath[i - 1].first, fullPath[i - 1].second,
                fullPath[i].first, fullPath[i].second
            )
        }

        // 現在地が経路上の何メートル地点にあるかを特定
        val currentProgressMeters: Int = if (location != null) {
            var bestIdx = 0
            var bestD = Int.MAX_VALUE
            for (i in fullPath.indices) {
                val d = calcDistanceMeters(location.latitude, location.longitude, fullPath[i].first, fullPath[i].second)
                if (d < bestD) {
                    bestD = d
                    bestIdx = i
                }
            }
            // 現在地がルートから大きく離れている（自宅から別駅のルートをプレビュー中など）場合は出発地点(0m)を基準にする
            if (bestD > 1500) 0 else cumDist[bestIdx]
        } else {
            0
        }

        // 次に到達する右左折ステップ (stepIndex >= 1) を探す
        var upcomingIdx = 1
        while (upcomingIdx < steps.size - 1 && steps[upcomingIdx].distanceFromStartMeters <= currentProgressMeters + 15) {
            upcomingIdx++
        }
        val currentRidingStepIdx = (upcomingIdx - 1).coerceAtLeast(0)
        val currentRidingStep = steps[currentRidingStepIdx]
        val upcomingStep = steps[upcomingIdx.coerceIn(0, steps.lastIndex)]
        val afterUpcomingStep = steps.getOrNull(upcomingIdx + 1)

        val distToNextTurn = (upcomingStep.distanceFromStartMeters - currentProgressMeters).coerceAtLeast(0)

        val curRoadPrefix = if (currentRidingStep.routeNumber != null) {
            val kind = if (currentRidingStep.isNationalHighway) "国道" else "都県道"
            "${kind}${currentRidingStep.routeNumber}号 ${currentRidingStep.roadName}"
        } else {
            currentRidingStep.roadName
        }

        val secondaryText = if (afterUpcomingStep != null) {
            val distAfter = upcomingStep.segmentDistanceMeters
            val distStr = if (distAfter >= 1000) String.format("%.1f km", distAfter / 1000.0) else "${(distAfter / 10) * 10} m"
            val nextRoadInfo = if (!afterUpcomingStep.roadName.endsWith("方向の道路") && afterUpcomingStep.maneuver != ManeuverType.ARRIVE) {
                " (${afterUpcomingStep.roadName})"
            } else ""
            "その先 $distStr ➔ ${afterUpcomingStep.instructionTitle}$nextRoadInfo"
        } else {
            "現在: $curRoadPrefix を走行中"
        }

        return LiveRoadGuidanceState(
            primaryManeuver = upcomingStep.maneuver,
            distanceToNextTurnMeters = distToNextTurn,
            primaryHeadline = upcomingStep.headline,
            primaryTurnVerb = upcomingStep.turnVerb,
            targetRoadName = upcomingStep.roadDestinationLabel,
            targetRouteNumber = upcomingStep.routeNumber,
            targetIsNational = upcomingStep.isNationalHighway,
            currentRoadLabel = curRoadPrefix,
            secondaryNextStepText = secondaryText,
            steps = steps,
            activeStepIndex = currentRidingStepIdx
        )
    }
}
