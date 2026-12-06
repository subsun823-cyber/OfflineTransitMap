package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AppUpdateManagerTest {

    @Test
    fun selectsNewestApkReleaseAndSkipsDataDraftAndPrerelease() {
        val dataOnlyLatest = """
            {
              "tag_name": "transit-data-latest",
              "name": "Timetable Data Snapshot",
              "draft": false,
              "prerelease": false,
              "assets": [
                { "name": "transit-manifest.json", "browser_download_url": "https://example.com/transit-manifest.json", "size": 1200 }
              ]
            }
        """.trimIndent()
        assertNull(AppUpdateManager.selectBestApkReleaseFromJson(dataOnlyLatest, currentVersion = "1.1"))

        val releasesList = """
            [
              {
                "tag_name": "transit-data-latest",
                "name": "Timetable Data",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "transit-manifest.json", "browser_download_url": "https://example.com/m.json", "size": 500 }
                ]
              },
              {
                "tag_name": "v1.4-beta",
                "name": "Beta Build",
                "draft": false,
                "prerelease": true,
                "assets": [
                  { "name": "app-beta.apk", "browser_download_url": "https://example.com/beta.apk", "size": 5000000 }
                ]
              },
              {
                "tag_name": "v1.5",
                "name": "Draft Release",
                "draft": true,
                "prerelease": false,
                "assets": [
                  { "name": "app-draft.apk", "browser_download_url": "https://example.com/draft.apk", "size": 5000000 }
                ]
              },
              {
                "tag_name": "v1.1",
                "name": "Release 1.1",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "OfflineTransitMap-v1.1.apk", "browser_download_url": "https://example.com/v1.1.apk", "size": 4000000 }
                ]
              },
              {
                "tag_name": "v1.2.1",
                "name": "Release 1.2.1",
                "body": "Bug fixes and speedups",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "notes.txt", "browser_download_url": "https://example.com/notes.txt", "size": 100 },
                  { "name": "OfflineTransitMap-v1.2.1.apk", "browser_download_url": "https://example.com/v1.2.1.apk", "size": 723499956 }
                ]
              },
              {
                "tag_name": "v1.2",
                "name": "Release 1.2",
                "draft": false,
                "prerelease": false,
                "assets": [
                  { "name": "OfflineTransitMap-v1.2.apk", "browser_download_url": "https://example.com/v1.2.apk", "size": 700000000 }
                ]
              }
            ]
        """.trimIndent()

        val selected = AppUpdateManager.selectBestApkReleaseFromJson(releasesList, currentVersion = "1.2")
        assertNotNull(selected)
        assertEquals("v1.2.1", selected!!.tagName)
        assertEquals("1.2.1", selected.versionName)
        assertEquals("OfflineTransitMap-v1.2.1.apk", selected.apkFileName)
        assertEquals(723499956L, selected.apkSize)
        assertTrue(selected.isNewerThanCurrent)

        val alreadyLatest = AppUpdateManager.selectBestApkReleaseFromJson(releasesList, currentVersion = "1.2.1")
        assertNotNull(alreadyLatest)
        assertFalse(alreadyLatest!!.isNewerThanCurrent)
    }

    @Test
    fun versionComparisonAndProgressFormattingWorkAccurately() {
        assertTrue(AppUpdateManager.isVersionNewer("1.1", "1.2"))
        assertTrue(AppUpdateManager.isVersionNewer("1.2", "1.10"))
        assertTrue(AppUpdateManager.isVersionNewer("1.2", "1.2.1"))
        assertFalse(AppUpdateManager.isVersionNewer("1.2", "1.2"))
        assertFalse(AppUpdateManager.isVersionNewer("1.3", "1.2.9"))

        assertEquals(
            "150.0 MB / 690.0 MB (22%)",
            AppUpdateManager.formatDownloadProgressMb(150L * 1024L * 1024L, 690L * 1024L * 1024L, 22)
        )

        val (speedBps, etaSec) = AppUpdateManager.computeSpeedAndEta(
            downloadedBytes = 100L * 1024L * 1024L,
            totalBytes = 700L * 1024L * 1024L,
            elapsedMs = 10_000L
        )
        assertEquals(10.0 * 1024.0 * 1024.0, speedBps, 1024.0)
        assertEquals(60L, etaSec)
        assertEquals("10.0 MB/s · 残り約 1分00秒", AppUpdateManager.formatSpeedAndEta(speedBps, etaSec))
        assertEquals("512 KB/s · 残り約 45秒", AppUpdateManager.formatSpeedAndEta(512.0 * 1024.0, 45L))
        assertEquals("", AppUpdateManager.formatSpeedAndEta(0.0, null))
    }

    @Test
    fun validatesCachedApkHeaderAndExactSize() {
        val dir = Files.createTempDirectory("apk_cache_test").toFile()
        try {
            val validApk = File(dir, "valid.apk")
            val payload = ByteArray(2048)
            payload[0] = 0x50 // 'P'
            payload[1] = 0x4B // 'K'
            payload[2] = 0x03
            payload[3] = 0x04
            validApk.writeBytes(payload)

            assertTrue(AppUpdateManager.isValidCachedApkFile(validApk, expectedSize = 2048L))
            assertTrue(AppUpdateManager.isValidCachedApkFile(validApk, expectedSize = 0L))
            assertFalse(AppUpdateManager.isValidCachedApkFile(validApk, expectedSize = 4096L))

            val htmlError = File(dir, "bad.apk")
            htmlError.writeText("<html><body>502 Bad Gateway</body></html>".repeat(50))
            assertFalse(AppUpdateManager.isValidCachedApkFile(htmlError, expectedSize = htmlError.length()))
        } finally {
            dir.deleteRecursively()
        }
    }
}
