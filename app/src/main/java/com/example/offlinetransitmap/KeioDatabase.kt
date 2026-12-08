package com.example.offlinetransitmap

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import java.io.File
import kotlin.math.cos
import kotlin.math.hypot

internal object KeioDatabase {
    const val KEIO_PREFIX = "ODPT_KEIO:"
    private const val PREFIX = KEIO_PREFIX
    const val BUS_PREFIX = "GTFS_KEIO_BUS:"
    const val ODAKYU_PREFIX = "ODPT_ODAKYU:"
    const val TOKYO_METRO_PREFIX = "ODPT_TOKYO_METRO:"
    const val SEIBU_PREFIX = "ODPT_SEIBU:"
    const val TOBU_PREFIX = "ODPT_TOBU:"
    const val TOBU_BUS_PREFIX = "ODPT_TOBU_BUS:"
    const val TOKYU_PREFIX = "ODPT_TOKYU:"
    const val TOEI_PREFIX = "ODPT_TOEI:"
    const val KANACHU_BUS_PREFIX = "ODPT_KANACHU_BUS:"
    const val KEIKYU_PREFIX = "ODPT_KEIKYU:"
    const val CHUO_MAIN_PREFIX = "JR_CHUO_EXT:"
    const val IBARAKI_PREFIX = "IBARAKI_EXT:"
    const val JR_CENTRAL_TOKAIDO_PREFIX = "JR_CENTRAL_TOKAIDO:"
    const val SHIZUOKA_RAIL_PREFIX = "SHIZUOKA_RAIL:"

    val ALL_BUNDLES: List<Pair<String, String>> = listOf(
        "keio" to KEIO_PREFIX,
        "keio-bus" to BUS_PREFIX,
        "odakyu" to ODAKYU_PREFIX,
        "tokyometro" to TOKYO_METRO_PREFIX,
        "seibu" to SEIBU_PREFIX,
        "tobu" to TOBU_PREFIX,
        "tobu-bus" to TOBU_BUS_PREFIX,
        "tokyu" to TOKYU_PREFIX,
        "toei" to TOEI_PREFIX,
        "kanachu-bus" to KANACHU_BUS_PREFIX,
        "keikyu" to KEIKYU_PREFIX,
        "chuo_main" to CHUO_MAIN_PREFIX,
        "ibaraki" to IBARAKI_PREFIX,
        "jr_central_tokaido" to JR_CENTRAL_TOKAIDO_PREFIX,
        "shizuoka_rail" to SHIZUOKA_RAIL_PREFIX
    )

    private val SAFE_PREFIX_REGEX = Regex("^[A-Za-z0-9_.-]+:$")
    private val columns = linkedMapOf(
        "stations" to "station_id,name,lat,lon,kana,grp,kind",
        "stops" to "stop_id,station_id,name,platform,zone",
        "routes" to "route_id,operator,name,long_name,color,route_type",
        "trips" to "trip_no,trip_id,route_id,service_id,headsign,train_type",
        "stop_times" to "trip,seq,stop_id,station_id,arr_sec,dep_sec,headsign,can_board,can_alight",
        "calendar" to "service_id,start_date,end_date,mon,tue,wed,thu,fri,sat,sun",
        "calendar_dates" to "service_id,date,exception_type",
        "fares" to "route_id,from_zone,to_zone,price"
    )

    fun isValidPrefix(prefix: String): Boolean = SAFE_PREFIX_REGEX.matches(prefix)

    fun operatorDisplayNameForPrefix(prefix: String, fallback: String = "GTFS路線"): String = when (prefix) {
        KEIO_PREFIX -> "京王電鉄"
        BUS_PREFIX -> "京王バス"
        ODAKYU_PREFIX -> "小田急電鉄"
        TOKYO_METRO_PREFIX -> "東京メトロ"
        SEIBU_PREFIX -> "西武鉄道"
        TOBU_PREFIX -> "東武鉄道"
        TOBU_BUS_PREFIX -> "東武バス"
        TOKYU_PREFIX -> "東急電鉄"
        TOEI_PREFIX -> "東京都交通局"
        KANACHU_BUS_PREFIX -> "神奈川中央交通"
        KEIKYU_PREFIX -> "京急電鉄"
        CHUO_MAIN_PREFIX -> "JR東日本(中央本線)"
        IBARAKI_PREFIX -> "茨城県鉄道・バス"
        JR_CENTRAL_TOKAIDO_PREFIX -> "JR東海(東海道本線)"
        SHIZUOKA_RAIL_PREFIX -> "静岡県・周辺私鉄・JR線"
        "GTFS_NISHITOKYO_BUS:" -> "西東京バス"
        "GTFS_TOEI_BUS:" -> "都営バス"
        "GTFS_KANTETSU_BUS:" -> "関東鉄道バス"
        "GTFS_IBAKO_BUS:" -> "茨城交通"
        "GTFS_SEIBU_BUS:" -> "西武バス"
        "GTFS_KOKUSAI_BUS:" -> "国際興業バス"
        "GTFS_TOKYU_BUS:" -> "東急バス"
        "GTFS_YOKOHAMA_BUS:" -> "横浜市営バス"
        "GTFS_YOKOHAMA_SUBWAY:" -> "横浜市営地下鉄"
        "GTFS_KAWASAKI_BUS:" -> "川崎市バス"
        "GTFS_RINKO_BUS:" -> "川崎鶴見臨港バス"
        "GTFS_IZUHAKONE_BUS:" -> "伊豆箱根バス"
        "GTFS_OTONE_BUS:" -> "大利根交通バス"
        "GTFS_TSUKUBUS:" -> "つくば市 つくバス"
        "GTFS_TSUCHIMARU:" -> "土浦市 つちまるバス"
        "GTFS_HITACHINAKA_BUS:" -> "ひたちなか市 スマイルあおぞらバス"
        "GTFS_RYUGASAKI_BUS:" -> "龍ケ崎市コミュニティバス"
        "GTFS_KURURIN_BUS:" -> "立川市 くるりんバス"
        "GTFS_BUNBUS:" -> "国分寺市 ぶんバス"
        "GTFS_KUNIKKO:" -> "国立市 くにっこ"
        "GTFS_MACHIDA_BUS:" -> "町田市コミュニティバス"
        "GTFS_AKISHIMA_BUS:" -> "昭島市 Aバス"
        "GTFS_KANETSU_BUS:" -> "関越交通バス"
        "GTFS_GUNMA_BUS:" -> "群馬バス"
        "GTFS_KANTO_BUS:" -> "関東バス"
        "GTFS_ODAKYU_BUS:" -> "小田急バス"
        "GTFS_TACHIKAWA_BUS:" -> "立川バス"
        "GTFS_KEISEI_BUS:" -> "京成バス"
        "GTFS_JREAST:" -> "JR東日本"
        else -> fallback
    }

    /**
     * DBファイルを開く。
     * PixelなどのAndroid 11+端末では File.canWrite() がFUSEマウントの仕様でfalseを返すことがあるため、
     * 判定に依存せず常に OPEN_READWRITE を第一選択として開く。
     * これにより未完了のホットジャーナル (-journal / -wal) が存在してもSQLiteが自動ロールバックを実行し
     * SQLITE_READONLY_ROLLBACK (code 776) の発生を根本的に防止する。
     */
    private fun applyReadPerformancePragmas(db: SQLiteDatabase) {
        runCatching { db.rawQuery("PRAGMA temp_store = MEMORY", null).close() }
        runCatching { db.rawQuery("PRAGMA cache_size = -16000", null).close() }
        runCatching { db.rawQuery("PRAGMA mmap_size = 67108864", null).close() }
    }

    fun openDb(file: File, writable: Boolean = false): SQLiteDatabase {
        runCatching { file.setWritable(true, false) }
        val db = try {
            SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE)
        } catch (e: Exception) {
            if (!writable) {
                try {
                    SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
                } catch (_: Exception) {
                    throw e
                }
            } else {
                throw e
            }
        }
        applyReadPerformancePragmas(db)
        return db
    }

    /**
     * WALまたはロールバックジャーナルファイルが残っている場合にチェックポイント・自動ロールバックを実行し、
     * 安全なファイル置換・コピーを可能にする。
     */
    fun checkpointWalIfNeeded(file: File) {
        if (!file.isFile || file.length() == 0L) return
        val wal = File(file.path + "-wal")
        val journal = File(file.path + "-journal")
        if ((wal.exists() && wal.length() > 0L) || (journal.exists() && journal.length() > 0L)) {
            runCatching {
                TimetableDb.closeAndInvalidateAll()
                openDb(file, writable = true).use { db ->
                    if (wal.exists() && wal.length() > 0L) {
                        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).close()
                    }
                    db.rawQuery("SELECT 1 FROM sqlite_master LIMIT 1", null).close()
                }
            }
        }
        for (suffix in listOf("-wal", "-shm", "-journal")) {
            val aux = File(file.path + suffix)
            if (aux.exists() && aux.length() == 0L) {
                runCatching { aux.delete() }
            }
        }
    }

    fun setAppDataValue(file: File, key: String, value: String) {
        openDb(file, writable = true).use { db ->
            db.execSQL("CREATE TABLE IF NOT EXISTS app_data (key TEXT PRIMARY KEY,value TEXT)")
            db.execSQL("INSERT OR REPLACE INTO app_data VALUES (?,?)", arrayOf(key, value))
        }
    }

    fun validate(file: File, quickCheck: Boolean = false) {
        openDb(file).use { db ->
            if (quickCheck) {
                db.rawQuery("PRAGMA quick_check", null).use { c -> check(c.moveToFirst() && c.getString(0) == "ok") { "時刻表DBが破損しています" } }
            }
            for ((table, names) in columns) db.rawQuery("SELECT $names FROM $table LIMIT 0", null).close()
            db.rawQuery("SELECT key,value FROM meta LIMIT 0", null).close()
            db.rawQuery("SELECT start_date,end_date FROM feeds LIMIT 0", null).close()
        }
    }

    fun version(file: File, versionKey: String = "keio.version"): String? = runCatching {
        openDb(file).use { db ->
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_data'", null).use { it.moveToFirst() }
            if (!exists) null else db.rawQuery("SELECT value FROM app_data WHERE key=?", arrayOf(versionKey)).use { if (it.moveToFirst()) it.getString(0) else null }
        }
    }.getOrNull()

    fun getAllVersions(file: File): Map<String, String> = runCatching {
        openDb(file).use { db ->
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_data'", null).use { it.moveToFirst() }
            if (!exists) return@use emptyMap<String, String>()
            val map = mutableMapOf<String, String>()
            db.rawQuery("SELECT key, value FROM app_data WHERE key LIKE '%.version'", null).use { c ->
                while (c.moveToNext()) {
                    map[c.getString(0)] = c.getString(1)
                }
            }
            map
        }
    }.getOrDefault(emptyMap())

    fun isBootstrapOnly(file: File): Boolean = runCatching {
        openDb(file).use { db ->
            val exists = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name='app_data'", null).use { it.moveToFirst() }
            val marked = exists && db.rawQuery("SELECT 1 FROM app_data WHERE key='base.keio_only' AND value='true'", null).use { it.moveToFirst() }
            marked && !db.rawQuery("SELECT 1 FROM routes WHERE substr(route_id,1,${PREFIX.length}) != '$PREFIX' AND substr(route_id,1,${BUS_PREFIX.length}) != '$BUS_PREFIX' AND substr(route_id,1,${ODAKYU_PREFIX.length}) != '$ODAKYU_PREFIX' AND substr(route_id,1,${TOKYO_METRO_PREFIX.length}) != '$TOKYO_METRO_PREFIX' AND substr(route_id,1,${SEIBU_PREFIX.length}) != '$SEIBU_PREFIX' AND substr(route_id,1,${TOBU_PREFIX.length}) != '$TOBU_PREFIX' AND substr(route_id,1,${TOBU_BUS_PREFIX.length}) != '$TOBU_BUS_PREFIX' AND substr(route_id,1,${TOKYU_PREFIX.length}) != '$TOKYU_PREFIX' AND substr(route_id,1,${TOEI_PREFIX.length}) != '$TOEI_PREFIX' AND substr(route_id,1,${KANACHU_BUS_PREFIX.length}) != '$KANACHU_BUS_PREFIX' AND substr(route_id,1,${KEIKYU_PREFIX.length}) != '$KEIKYU_PREFIX' AND substr(route_id,1,${CHUO_MAIN_PREFIX.length}) != '$CHUO_MAIN_PREFIX' AND substr(route_id,1,${IBARAKI_PREFIX.length}) != '$IBARAKI_PREFIX' AND substr(route_id,1,${JR_CENTRAL_TOKAIDO_PREFIX.length}) != '$JR_CENTRAL_TOKAIDO_PREFIX' AND substr(route_id,1,${SHIZUOKA_RAIL_PREFIX.length}) != '$SHIZUOKA_RAIL_PREFIX' LIMIT 1", null).use { it.moveToFirst() }
        }
    }.getOrDefault(false)

    fun markBootstrapOnly(file: File) {
        openDb(file, writable = true).use {
            it.execSQL("INSERT OR REPLACE INTO app_data VALUES ('base.keio_only','true')")
        }
    }

    // 呼び出し元が既存DBのコピーを渡す。ライブのDBを書き換えない。
    fun merge(target: File, seed: File, version: String, prefix: String = PREFIX, versionKey: String = "keio.version") {
        require(isValidPrefix(prefix)) { "不正な事業者プレフィックスです: $prefix" }

        openDb(target, writable = true).use { db ->
            db.execSQL("ATTACH DATABASE ? AS keio", arrayOf(seed.path))
            try {
                db.beginTransaction()
                try {
                    db.execSQL("CREATE TABLE IF NOT EXISTS station_operators (station_id TEXT, operator TEXT, PRIMARY KEY(station_id,operator))")
                    db.execSQL("CREATE TABLE IF NOT EXISTS app_data (key TEXT PRIMARY KEY,value TEXT)")
                    // 以前にこの機能が追加した行だけを更新する。
                    val owned = "substr(trip_id,1,${prefix.length}) = '$prefix'"
                    db.execSQL("DELETE FROM stop_times WHERE trip IN (SELECT trip_no FROM trips WHERE $owned)")
                    db.execSQL("DELETE FROM trips WHERE $owned")
                    for ((table, key) in listOf("stops" to "stop_id", "stations" to "station_id", "routes" to "route_id", "calendar" to "service_id", "calendar_dates" to "service_id", "fares" to "route_id", "station_operators" to "station_id")) {
                        db.execSQL("DELETE FROM $table WHERE substr($key,1,${prefix.length}) = '$prefix'")
                    }
                    val offset = db.rawQuery("SELECT COALESCE(MAX(trip_no),0) FROM trips", null).use { it.moveToFirst(); it.getLong(0) }
                    for ((table, names) in columns) {
                        val selected = names.split(',').joinToString(",") {
                            if ((table == "trips" && it == "trip_no") || (table == "stop_times" && it == "trip")) "$it + $offset" else it
                        }
                        db.execSQL("INSERT OR REPLACE INTO $table ($names) SELECT $selected FROM keio.$table")
                    }
                    val hasSeedStationOps = db.rawQuery("SELECT 1 FROM keio.sqlite_master WHERE type='table' AND name='station_operators'", null).use { it.moveToFirst() }
                    if (hasSeedStationOps) {
                        db.execSQL("INSERT OR REPLACE INTO station_operators SELECT station_id,operator FROM keio.station_operators")
                    }
                    // 既存の同名・同種・近接する駅／バス停へ合流（従来の700mルール）。
                    db.rawQuery("SELECT station_id,name,lat,lon,grp,kind FROM keio.stations", null).use { rows ->
                        while (rows.moveToNext()) {
                            var group = rows.getString(4)
                            var nearest = 700.0
                            db.rawQuery("SELECT COALESCE(grp,station_id),lat,lon FROM stations WHERE kind=? AND name=? AND substr(station_id,1,${prefix.length}) != '$prefix'", arrayOf(rows.getString(5), rows.getString(1))).use { candidates ->
                                while (candidates.moveToNext()) {
                                    val meters = hypot((rows.getDouble(2)-candidates.getDouble(1))*110540, (rows.getDouble(3)-candidates.getDouble(2))*111320*cos(Math.toRadians(rows.getDouble(2))))
                                    if (meters <= nearest) { nearest = meters; group = candidates.getString(0) }
                                }
                            }
                            val values = ContentValues().apply { put("grp", group) }
                            db.update("stations", values, "station_id=?", arrayOf(rows.getString(0)))
                        }
                    }
                    val hasSeedAppData = db.rawQuery("SELECT 1 FROM keio.sqlite_master WHERE type='table' AND name='app_data'", null).use { it.moveToFirst() }
                    if (hasSeedAppData) {
                        db.execSQL("INSERT OR REPLACE INTO app_data SELECT key,value FROM keio.app_data")
                    }
                    if (prefix == CHUO_MAIN_PREFIX) {
                        db.execSQL("UPDATE routes SET color = 8266446 WHERE route_id = 'JR_CHUO_EXT:CHUO_LTD_EXP'")
                        val hasGtfsChuoRapid = db.rawQuery(
                            "SELECT 1 FROM routes WHERE route_id NOT LIKE 'JR_CHUO_EXT:%' AND (name LIKE '%中央線快速%' OR name = '中央線') LIMIT 1",
                            null
                        ).use { it.moveToFirst() }
                        if (hasGtfsChuoRapid) {
                            // GTFS側の中央線快速（東京〜高尾）が存在する場合、中央本線の上り東京行き直通列車は高尾〜東京での乗車を不可にし時刻表重複を防止
                            db.execSQL(
                                """
                                UPDATE stop_times SET can_board = 0
                                WHERE station_id BETWEEN 'JR_CHUO_EXT:ST_01' AND 'JR_CHUO_EXT:ST_24'
                                  AND trip IN (SELECT trip_no FROM trips WHERE route_id = 'JR_CHUO_EXT:CHUO_MAIN' AND headsign = '東京')
                                """.trimIndent()
                            )
                        }
                    }
                    db.execSQL("INSERT OR REPLACE INTO app_data VALUES (?,?)", arrayOf(versionKey, version))
                    val inferredOp = db.rawQuery("SELECT operator FROM keio.routes WHERE operator IS NOT NULL AND operator != '' LIMIT 1", null).use {
                        if (it.moveToFirst()) it.getString(0) else null
                    } ?: "GTFS路線"
                    // 元のv5 DBはprefix/name、同梱の最小DBはfeed_idを使用する。
                    val feedColumns = mutableSetOf<String>()
                    db.rawQuery("PRAGMA main.table_info(feeds)", null).use { c -> while (c.moveToNext()) feedColumns.add(c.getString(1)) }
                    val feedKey = if ("prefix" in feedColumns) "prefix" else "feed_id"
                    val seedFeedCols = mutableSetOf<String>()
                    db.rawQuery("PRAGMA keio.table_info(feeds)", null).use { c -> while (c.moveToNext()) seedFeedCols.add(c.getString(1)) }
                    val seedFeedKey = if ("feed_id" in seedFeedCols) "feed_id" else "prefix"
                    db.rawQuery("SELECT $seedFeedKey,start_date,end_date FROM keio.feeds", null).use { feeds ->
                        while (feeds.moveToNext()) {
                            val fId = feeds.getString(0)?.takeIf { it.isNotBlank() } ?: prefix
                            val values = ContentValues().apply {
                                put(feedKey, if (fId == prefix) prefix else prefix)
                                put("start_date", feeds.getInt(1)); put("end_date", feeds.getInt(2))
                                if ("name" in feedColumns) {
                                    put("name", operatorDisplayNameForPrefix(prefix, inferredOp))
                                }
                            }
                            check(db.insertWithOnConflict("feeds", null, values, SQLiteDatabase.CONFLICT_REPLACE) != -1L)
                        }
                    }
                    db.execSQL("CREATE INDEX IF NOT EXISTS app_stop_times_station ON stop_times(station_id,dep_sec)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS app_stop_times_trip ON stop_times(trip,seq)")
                    db.execSQL("CREATE INDEX IF NOT EXISTS app_fares_lookup ON fares(route_id,from_zone,to_zone)")
                    db.setTransactionSuccessful()
                } finally {
                    if (db.isOpen) {
                        runCatching { if (db.inTransaction()) db.endTransaction() }
                    }
                }
            } finally {
                if (db.isOpen) {
                    runCatching { db.execSQL("DETACH DATABASE keio") }
                }
            }
        }
        validate(target)
    }
}
