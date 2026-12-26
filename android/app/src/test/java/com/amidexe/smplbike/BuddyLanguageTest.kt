package com.amidexe.smplbike

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class BuddyLanguageTest {
    @Test fun russianPrimaryLanguageSelectsRussianAcrossRegions() {
        for (tag in listOf("ru", "ru-RU", "ru-KZ")) {
            assertEquals(BuddyLanguage.Russian, BuddyLanguage.resolve(null, Locale.forLanguageTag(tag)))
        }
    }

    @Test fun allOtherLanguagesDefaultToEnglishIncludingNonRussianPhonesInRussia() {
        for (tag in listOf("en", "en-RU", "es-MX", "fr-CA", "zh-Hans")) {
            assertEquals(BuddyLanguage.English, BuddyLanguage.resolve(null, Locale.forLanguageTag(tag)))
        }
    }

    @Test fun aSavedChoiceWinsAfterTheDeviceLanguageChanges() {
        assertEquals(BuddyLanguage.English, BuddyLanguage.resolve("English", Locale.forLanguageTag("ru")))
        assertEquals(BuddyLanguage.Russian, BuddyLanguage.resolve("Russian", Locale.US))
    }

    @Test fun anUnknownSavedPreferenceFallsBackToTheDeviceLanguage() {
        assertEquals(BuddyLanguage.Russian, BuddyLanguage.resolve("unknown", Locale.forLanguageTag("ru")))
        assertEquals(BuddyLanguage.English, BuddyLanguage.resolve("unknown", Locale.ITALY))
    }
}
