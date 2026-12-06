package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class TransitUpdateManagerTest {

    @Test
    fun transitManifestDataModelRepresentsAttributesAccurately() {
        val file = TransitRemoteFile(
            id = "timetable",
            name = "統合時刻表データ",
            url = "https://example.invalid/timetable.db.gz",
            compressed = "gzip",
            size = 1234567,
            sha256 = "1111222233334444555566667777888899990000aaaabbbbccccddddeeeeffff",
            uncompressedSize = 9876543,
            uncompressedSha256 = "aaaabbbbccccddddeeeeffff1111222233334444555566667777888899990000",
            validityText = "2026/10/01〜2027/03/12",
            tripCount = 60866
        )
        val manifest = TransitManifest("20261007-01", "2026-10-07T12:00:00Z", file)

        assertEquals("20261007-01", manifest.version)
        assertEquals("timetable", manifest.file.id)
        assertEquals("gzip", manifest.file.compressed)
        assertEquals(60866, manifest.file.tripCount)
        assertEquals("2026/10/01〜2027/03/12", manifest.file.validityText)
    }

    @Test
    fun verifiesGzipDecompressionAndHashCalculation() {
        val testData = "Sample SQLite Timetable Payload Data for OfflineTransitMap".toByteArray(Charsets.UTF_8)
        val expectedSha256 = MessageDigest.getInstance("SHA-256")
            .digest(testData)
            .joinToString("") { "%02x".format(it.toInt() and 255) }

        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(testData) }
        val compressedBytes = bos.toByteArray()

        assertTrue(compressedBytes.isNotEmpty())

        val decompressedStream = java.util.zip.GZIPInputStream(ByteArrayInputStream(compressedBytes))
        val readBack = decompressedStream.readBytes()
        val actualSha256 = MessageDigest.getInstance("SHA-256")
            .digest(readBack)
            .joinToString("") { "%02x".format(it.toInt() and 255) }

        assertEquals(expectedSha256, actualSha256)
        assertEquals(String(testData, Charsets.UTF_8), String(readBack, Charsets.UTF_8))
    }

    @Test
    fun appPreferencesPreservesAutoUpdateDefaults() {
        val prefs = AppPreferences()
        assertTrue(prefs.autoCheckTransitUpdates)
        assertEquals("", prefs.customManifestUrl)
    }

    @Test
    fun gtfsFeedParserParsesCsvLineAndTimeSecCorrectly() {
        val cols = GtfsFeedParser.parseCsvLine("\uFEFF\"stop_1\",\"高尾駅北口, 1番のりば\",\"35.6421\",139.2818")
        assertEquals(listOf("stop_1", "高尾駅北口, 1番のりば", "35.6421", "139.2818"), cols)

        assertEquals(8 * 3600 + 30 * 60, GtfsFeedParser.parseGtfsTimeSec("8:30:00"))
        assertEquals(25 * 3600 + 15 * 60 + 30, GtfsFeedParser.parseGtfsTimeSec("25:15:30"))
        assertEquals(null, GtfsFeedParser.parseGtfsTimeSec(""))
    }

    @Test
    fun gtfsFeedParserInfersOperatorPrefixAndValidatesPrefix() {
        val (opKeioBus, prefixKeioBus) = GtfsFeedParser.inferOperatorAndPrefix("京王バス", "keio-bus-gtfs.zip")
        assertEquals("京王バス", opKeioBus)
        assertEquals("GTFS_KEIO_BUS:", prefixKeioBus)
        assertTrue(KeioDatabase.isValidPrefix(prefixKeioBus))

        val (opNishiTokyo, prefixNishiTokyo) = GtfsFeedParser.inferOperatorAndPrefix("西東京バス株式会社", "ntbus.zip")
        assertEquals("西東京バス", opNishiTokyo)
        assertEquals("GTFS_NISHITOKYO_BUS:", prefixNishiTokyo)
        assertTrue(KeioDatabase.isValidPrefix(prefixNishiTokyo))

        assertFalse(KeioDatabase.isValidPrefix("INVALID_NO_COLON"))
        assertFalse(KeioDatabase.isValidPrefix("DROP TABLE trips;:"))
    }

    @Test
    fun gtfsFeedParserParsesCompleteGtfsZipArchive() {
        val tempZip = Files.createTempFile("sample-gtfs-", ".zip").toFile()
        try {
            ZipOutputStream(tempZip.outputStream()).use { zos ->
                fun putCsv(name: String, content: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.trimIndent().toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }

                putCsv(
                    "agency.txt",
                    """
                    agency_id,agency_name,agency_url,agency_timezone
                    KEIOBUS,京王バス,https://www.keiobus.com,Asia/Tokyo
                    """
                )
                putCsv(
                    "feed_info.txt",
                    """
                    feed_publisher_name,feed_publisher_url,feed_lang,feed_start_date,feed_end_date,feed_version
                    京王バス,https://www.keiobus.com,ja,20261001,20270930,20261001_v2
                    """
                )
                putCsv(
                    "stops.txt",
                    """
                    stop_id,stop_name,stop_lat,stop_lon,location_type,parent_station,platform_code,zone_id
                    S1_P,高尾駅南口,35.6415,139.2820,1,,,
                    S1_1,高尾駅南口,35.6416,139.2821,0,S1_P,1,Z1
                    S2_1,西八王子駅南口,35.6565,139.3125,0,,2,Z2
                    S3_1,八王子駅南口,35.6550,139.3389,0,,5,Z3
                    """
                )
                putCsv(
                    "routes.txt",
                    """
                    route_id,agency_id,route_short_name,route_long_name,route_type,route_color
                    R01,KEIOBUS,八04,高尾駅南口〜八王子駅南口,3,1E3A8A
                    """
                )
                putCsv(
                    "calendar.txt",
                    """
                    service_id,monday,tuesday,wednesday,thursday,friday,saturday,sunday,start_date,end_date
                    WKD,1,1,1,1,1,0,0,20261001,20270930
                    """
                )
                putCsv(
                    "calendar_dates.txt",
                    """
                    service_id,date,exception_type
                    WKD,20261103,2
                    """
                )
                putCsv(
                    "trips.txt",
                    """
                    route_id,service_id,trip_id,trip_headsign
                    R01,WKD,T100,
                    """
                )
                putCsv(
                    "stop_times.txt",
                    """
                    trip_id,arrival_time,departure_time,stop_id,stop_sequence,stop_headsign,pickup_type,drop_off_type
                    T100,08:00:00,08:00:00,S1_1,1,,0,1
                    T100,,,S2_1,2,,0,0
                    T100,08:20:00,08:20:00,S3_1,3,,1,0
                    """
                )
                putCsv(
                    "fare_attributes.txt",
                    """
                    fare_id,price,currency_type,payment_method,transfers
                    F_220,220,JPY,0,0
                    """
                )
                putCsv(
                    "fare_rules.txt",
                    """
                    fare_id,route_id,origin_id,destination_id
                    F_220,R01,Z1,Z3
                    """
                )
            }

            val parsed = GtfsFeedParser.parseZip(tempZip)
            assertEquals("京王バス", parsed.operatorName)
            assertEquals("GTFS_KEIO_BUS:", parsed.prefix)
            assertEquals(20261001, parsed.startDate)
            assertTrue(parsed.endDate >= 20270930)
            assertEquals(4, parsed.stations.size)
            assertEquals(3, parsed.stops.size)
            assertEquals("GTFS_KEIO_BUS:S1_P", parsed.stations.first { it.stationId == "GTFS_KEIO_BUS:S1_1" }.grp)
            assertEquals(1, parsed.routes.size)
            assertEquals(1, parsed.trips.size)
            assertEquals(3, parsed.stopTimes.size)
            assertEquals(1, parsed.fares.size)

            // Terminal stop name should be inferred when trip_headsign is empty
            assertEquals("八王子駅南口", parsed.trips.first().headsign)

            // Intermediate stop time (seq 2) should be linearly interpolated between 08:00 and 08:20 -> 08:10
            val middleStopTime = parsed.stopTimes[1]
            assertEquals(8 * 3600 + 10 * 60, middleStopTime.arrSec)
            assertEquals(8 * 3600 + 10 * 60, middleStopTime.depSec)
        } finally {
            tempZip.delete()
        }
    }

    @Test
    fun gtfsFeedParserSupportsShiftJisFrequenciesAndNestedBundleZips() {
        val ms932 = java.nio.charset.Charset.forName("MS932")

        fun buildChildZipBytes(agencyId: String, agencyName: String, routeName: String, stop1: String, stop2: String): ByteArray {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                fun putSjisCsv(name: String, content: String) {
                    zos.putNextEntry(ZipEntry(name))
                    zos.write(content.trimIndent().toByteArray(ms932))
                    zos.closeEntry()
                }
                putSjisCsv(
                    "agency.txt",
                    """
                    agency_id,agency_name,agency_url,agency_timezone
                    $agencyId,$agencyName,https://example.jp,Asia/Tokyo
                    """
                )
                putSjisCsv(
                    "stops.txt",
                    """
                    stop_id,stop_name,stop_lat,stop_lon,zone_id
                    ST_A,$stop1,36.3709,140.4761,Z_ALL
                    ST_B,$stop2,36.3951,140.5248,Z_ALL
                    """
                )
                putSjisCsv(
                    "routes.txt",
                    """
                    route_id,agency_id,route_short_name,route_long_name,route_type
                    R_MAIN,$agencyId,$routeName,$stop1〜$stop2,700
                    """
                )
                putSjisCsv(
                    "calendar_dates.txt",
                    """
                    service_id,date,exception_type
                    SVC_SAT_ONLY,20261107,1
                    SVC_SAT_ONLY,20261114,1
                    SVC_SAT_ONLY,20261121,1
                    SVC_SAT_ONLY,20261128,1
                    SVC_SAT_ONLY,20261205,1
                    """
                )
                putSjisCsv(
                    "trips.txt",
                    """
                    route_id,service_id,trip_id,trip_headsign
                    R_MAIN,SVC_SAT_ONLY,TRIP_FREQ,$stop2
                    """
                )
                putSjisCsv(
                    "stop_times.txt",
                    """
                    trip_id,arrival_time,departure_time,stop_id,stop_sequence
                    TRIP_FREQ,09:00:00,09:00:00,ST_A,1
                    TRIP_FREQ,09:15:00,09:15:00,ST_B,2
                    """
                )
                putSjisCsv(
                    "frequencies.txt",
                    """
                    trip_id,start_time,end_time,headway_secs
                    TRIP_FREQ,09:00:00,09:30:00,600
                    """
                )
                putSjisCsv(
                    "fare_attributes.txt",
                    """
                    fare_id,price,currency_type,payment_method,transfers
                    FLAT_240,240,JPY,0,0
                    """
                )
                putSjisCsv(
                    "fare_rules.txt",
                    """
                    fare_id,route_id,origin_id,destination_id
                    FLAT_240,,,
                    """
                )
            }
            return baos.toByteArray()
        }

        val parentZip = Files.createTempFile("nested-gtfs-bundle-", ".zip").toFile()
        try {
            val child1 = buildChildZipBytes("IBAKO", "茨城交通株式会社", "勝田・東海線", "水戸駅北口", "ひたち海浜公園")
            val child2 = buildChildZipBytes("KANTETSU", "関東鉄道バス", "つくばセンター線", "土浦駅", "つくばセンター")
            ZipOutputStream(parentZip.outputStream()).use { zos ->
                zos.putNextEntry(ZipEntry("ibako_gtfs.zip"))
                zos.write(child1)
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("kantetsu_gtfs.zip"))
                zos.write(child2)
                zos.closeEntry()
            }

            val feeds = GtfsFeedParser.parseZipAll(parentZip)
            assertEquals(2, feeds.size)

            val ibako = feeds[0]
            assertEquals("茨城交通", ibako.operatorName)
            assertEquals("GTFS_IBAKO_BUS:", ibako.prefix)
            assertEquals("水戸駅北口", ibako.stations.first().name)
            // HVT route_type 700 should be normalized to 3 (Bus)
            assertEquals(3, ibako.routes.first().routeType)
            // frequencies.txt (09:00..09:30 every 600s -> 09:00, 09:10, 09:20 = 3 trips)
            assertEquals(3, ibako.trips.size)
            assertEquals(9 * 3600, ibako.stopTimes[0].depSec)
            assertEquals(9 * 3600 + 600, ibako.stopTimes[2].depSec)
            assertEquals(9 * 3600 + 1200, ibako.stopTimes[4].depSec)
            // calendar_dates with 5 Saturdays should infer sat=1, mon..fri=0, sun=0
            val cal = ibako.calendars.first()
            assertEquals(1, cal.sat)
            assertEquals(0, cal.mon)
            assertEquals(0, cal.sun)
            // Flat fare rule with empty route_id/origin/destination should expand to route fares
            assertTrue(ibako.fares.any { it.price == 240 })

            val kantetsu = feeds[1]
            assertEquals("関東鉄道バス", kantetsu.operatorName)
            assertEquals("GTFS_KANTETSU_BUS:", kantetsu.prefix)
            assertTrue(GtfsFeedParser.OPEN_DATA_PRESETS.isNotEmpty())
        } finally {
            parentZip.delete()
        }
    }

    @Test
    fun buildAuthenticatedDistributionUrlNormalizesOdptUrlsAndReplacesTokenPlaceholders() {
        // 1. Plain ODPT /api/v4/files/odpt/ URL without date or consumerKey -> adds ?date=current&acl:consumerKey=...
        val rawNishiTokyo = "https://api.odpt.org/api/v4/files/odpt/NishiTokyoBus/NTBus.zip"
        assertEquals(
            "https://api.odpt.org/api/v4/files/odpt/NishiTokyoBus/NTBus.zip?date=current&acl:consumerKey=my_secret_token_123",
            GtfsImporter.buildAuthenticatedDistributionUrl(rawNishiTokyo, "my_secret_token_123")
        )

        // 2. ODPT catalog URL with placeholder [アクセストークン/YOUR_ACCESS_TOKEN] -> replaces placeholder with real token
        val rawCatalogCopy = "https://api.odpt.org/api/v4/files/odpt/KeioBus/AllLines.zip?date=20260924&acl:consumerKey=[アクセストークン/YOUR_ACCESS_TOKEN]"
        assertEquals(
            "https://api.odpt.org/api/v4/files/odpt/KeioBus/AllLines.zip?date=20260924&acl:consumerKey=my_secret_token_123",
            GtfsImporter.buildAuthenticatedDistributionUrl(rawCatalogCopy, "my_secret_token_123")
        )

        // 3. Existing acl:consumerKey parameter gets overwritten when user inputs a new valid token
        val rawWithOldKey = "https://api.odpt.org/api/v4/files/odpt/OdakyuBus/AIILines.zip?date=current&acl:consumerKey=old_key"
        assertEquals(
            "https://api.odpt.org/api/v4/files/odpt/OdakyuBus/AIILines.zip?date=current&acl:consumerKey=new_valid_key",
            GtfsImporter.buildAuthenticatedDistributionUrl(rawWithOldKey, "new_valid_key")
        )

        // 4. Token-free public ODPT URL (api-public.odpt.org) and GTFS-Data.jp URL must not have consumerKey injected
        val rawPublicToei = "https://api-public.odpt.org/api/v4/files/Toei/data/ToeiBus-GTFS.zip"
        assertEquals(
            "https://api-public.odpt.org/api/v4/files/Toei/data/ToeiBus-GTFS.zip",
            GtfsImporter.buildAuthenticatedDistributionUrl(rawPublicToei, "my_secret_token_123")
        )
        val rawGtfsDataJp = "https://api.gtfs-data.jp/v2/organizations/tsukubacity/feeds/TSUKUBUS/files/feed.zip"
        assertEquals(
            "https://api.gtfs-data.jp/v2/organizations/tsukubacity/feeds/TSUKUBUS/files/feed.zip",
            GtfsImporter.buildAuthenticatedDistributionUrl(rawGtfsDataJp, "my_secret_token_123")
        )

        // 5. stripTokenFromUrlForStorage removes the token before persisting source_url in app_data
        val stripped = GtfsImporter.stripTokenFromUrlForStorage(
            "https://api.odpt.org/api/v4/files/odpt/KeioBus/AllLines.zip?date=current&acl:consumerKey=new_valid_key"
        )
        assertEquals("https://api.odpt.org/api/v4/files/odpt/KeioBus/AllLines.zip?date=current", stripped)
    }
}

