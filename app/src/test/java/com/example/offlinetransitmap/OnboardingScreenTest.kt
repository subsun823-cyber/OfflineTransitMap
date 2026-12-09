package com.example.offlinetransitmap

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnboardingScreenTest {

    @Test
    fun defaultPreferencesShowOnboardingOnFirstLaunch() {
        val prefs = AppPreferences()
        assertFalse(prefs.hasCompletedOnboarding)
        assertTrue(shouldShowOnboarding(hasCompletedOnboarding = prefs.hasCompletedOnboarding, isReplayRequested = false))
    }

    @Test
    fun onboardingVisibilityRespectsCompletionAndReplayFlag() {
        assertTrue(shouldShowOnboarding(hasCompletedOnboarding = false, isReplayRequested = false))
        assertTrue(shouldShowOnboarding(hasCompletedOnboarding = false, isReplayRequested = true))
        assertFalse(shouldShowOnboarding(hasCompletedOnboarding = true, isReplayRequested = false))
        assertTrue(shouldShowOnboarding(hasCompletedOnboarding = true, isReplayRequested = true))
    }

    @Test
    fun slideCatalogIsWellFormedAndCoversAllVisualKinds() {
        val slides = AppOnboardingSlides.items
        assertEquals(5, slides.size)
        assertEquals(slides.size, slides.map { it.id }.toSet().size)
        assertEquals(OnboardingVisualKind.entries.toSet(), slides.map { it.visualKind }.toSet())

        for (slide in slides) {
            assertTrue("id must not be blank", slide.id.isNotBlank())
            assertTrue("stepLabel must not be blank", slide.stepLabel.isNotBlank())
            assertTrue("title must not be blank", slide.title.isNotBlank())
            assertTrue("subtitle must not be blank", slide.subtitle.isNotBlank())
            assertEquals("each slide should have 3 highlights", 3, slide.highlights.size)
            for (hl in slide.highlights) {
                assertTrue("highlight title must not be blank", hl.title.isNotBlank())
                assertTrue("highlight caption must not be blank", hl.caption.isNotBlank())
            }
        }
    }

    @Test
    fun pageNavigationHelpersClampSafely() {
        assertEquals(1, nextOnboardingPageIndex(0, 5))
        assertEquals(4, nextOnboardingPageIndex(3, 5))
        assertEquals(4, nextOnboardingPageIndex(4, 5))
        assertEquals(0, nextOnboardingPageIndex(0, 0))

        assertEquals(0, prevOnboardingPageIndex(0, 5))
        assertEquals(0, prevOnboardingPageIndex(1, 5))
        assertEquals(3, prevOnboardingPageIndex(4, 5))
        assertEquals(0, prevOnboardingPageIndex(2, 0))
    }
}
