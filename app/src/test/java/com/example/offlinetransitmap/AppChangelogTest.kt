package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppChangelogTest {

    @Test
    fun changelogEntries_haveUniqueIdsAndCompleteMetadata() {
        val entries = AppChangelog.entries
        assertTrue("Changelog should not be empty", entries.isNotEmpty())
        assertEquals(entries.size, entries.map { it.id }.toSet().size)
        entries.forEach { e ->
            assertTrue("Title must not be blank for ${e.id}", e.title.isNotBlank())
            assertTrue("Summary must not be blank for ${e.id}", e.summary.isNotBlank())
            assertTrue("Date must not be blank for ${e.id}", e.date.isNotBlank())
            assertTrue("Modified files must not be empty for ${e.id}", e.modifiedFiles.isNotEmpty())
        }
    }

    @Test
    fun filterByCategory_andPlainTextFormat_workAccurately() {
        assertEquals(AppChangelog.entries.size, AppChangelog.filterByCategory(null).size)
        val fixes = AppChangelog.filterByCategory(ChangeCategory.FIX)
        assertTrue(fixes.isNotEmpty())
        assertTrue(fixes.all { it.category == ChangeCategory.FIX })

        val plain = AppChangelog.formatAsPlainText(fixes)
        assertTrue(plain.contains("OfflineTransitMap 変更ログ・修正履歴"))
        assertTrue(plain.contains("修正箇所:"))
        assertTrue(plain.contains("OfflineTripPlanner.kt"))
    }
}
