package app.shkriuss.core.design

import android.icu.util.Calendar
import android.icu.util.ULocale
import android.text.format.DateFormat
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Checks [shkDateTimeFormatter] with Android's own patterns, in every
 * language that Android knows and with every calendar.
 *
 * `java.time` is the computer's here, not the phone's. The phone's does
 * not know the letter "B" in a pattern, so a text with it would show here
 * and take the second pattern there.
 */
@RunWith(RobolectricTestRunner::class)
class ShkDateTimeFormatTest {
    @Test
    fun aDateHasTheOrderAndTheSignsOfTheLanguage() {
        assertEquals("Mon 16 Nov", written(Locale.UK, "EEEdMMM"))
        assertEquals("Mon, Nov 16", written(Locale.US, "EEEdMMM"))
        assertEquals("16. November 2026", written(Locale.GERMANY, "dMMMMy"))
        assertEquals("2026年11月16日", written(Locale.CHINA, "dMMMy"))
        assertEquals("14:05", written(Locale.UK, "Hm"))
        assertEquals("2:05 PM", written(Locale.US, "hm").replace(NARROW_SPACE, ' '))
    }

    @Test
    fun everyLanguageOfAndroidGetsItsDates() {
        val refused = mutableSetOf<String>()
        ULocale.getAvailableLocales().map(ULocale::toLocale).forEach { language ->
            SKELETONS.forEach { skeleton ->
                val text = written(language, skeleton)
                val asItComes = runCatching { asItComes(language, skeleton) }.onFailure { refused += language.language }
                assertEquals("$language, $skeleton", asItComes.getOrDefault(text), text)
            }
        }
        assertEquals("The languages whose patterns java.time refuses", setOf("tok"), refused)
    }

    @Test
    fun tokiPonaHasItsNumberSigns() {
        val tokiPona = Locale.forLanguageTag("tok")

        assertEquals("#14:05", written(tokiPona, "Hm"))
        assertEquals("sike #2026 ) #11 ) #16", written(tokiPona, "dMMMy"))
    }

    @Test
    fun aCalendarInTheLanguageChangesNoDate() {
        val calendars = Calendar.getKeywordValuesForLocale("calendar", ULocale.ROOT, false).mapNotNull { ULocale.toUnicodeLocaleType("calendar", it) }
        assertTrue("$calendars", calendars.containsAll(listOf("chinese", "dangi", "buddhist", "gregory")))
        listOf("en-US", "de-DE", "zh-CN", "ko-KR", "ja-JP", "th-TH", "fa-IR", "ar-EG-u-nu-arab", "ka-GE").forEach { tag ->
            val language = Locale.forLanguageTag(tag)
            calendars.forEach { calendar ->
                val withCalendar = Locale.Builder().setLocale(language).setUnicodeLocaleKeyword("ca", calendar).build()
                SKELETONS.forEach { skeleton -> assertEquals("$withCalendar, $skeleton", written(language, skeleton), written(withCalendar, skeleton)) }
            }
        }
        assertThrows(IllegalArgumentException::class.java) { asItComes(Locale.forLanguageTag("zh-CN-u-ca-chinese"), "dMMMy") }
    }

    @Test
    fun onlyTheCalendarGoesFromTheLanguage() {
        assertEquals("de-DE-u-fw-sun-nu-latn", Locale.forLanguageTag("de-DE-u-ca-chinese-fw-sun-nu-latn").withoutCalendar().toLanguageTag())
        val withoutOne = Locale.forLanguageTag("de-DE-u-fw-sun")
        assertSame(withoutOne, withoutOne.withoutCalendar())
    }

    @Test
    fun aSignThatJavaKeepsForItselfIsTextAlsoBesideAndInQuotes() {
        assertEquals("a#b#14{05} o'clock", formatterFrom(Locale.UK) { "'a#b'#HH{mm} 'o''clock'" }.format(NOON))
        assertEquals("##14", formatterFrom(Locale.UK) { "##HH" }.format(NOON))
    }

    @Test
    fun aPatternThatCannotBeReadGivesWayToTheOneOfNoLanguage() {
        listOf("r(U) MMM d", "d MMM y]", "d 'MMM").forEach { unreadable ->
            assertThrows(unreadable, IllegalArgumentException::class.java) { DateTimeFormatter.ofPattern(unreadable) }

            val formatter = formatterFrom(Locale.GERMANY) { if (it == Locale.ROOT) DateFormat.getBestDateTimePattern(it, "EEEdMMMMy") else unreadable }

            assertEquals(unreadable, "2026 November 16, Mo.", formatter.format(NOON))
        }
    }

    private fun written(language: Locale, skeleton: String): String = shkDateTimeFormatter(language, skeleton).format(NOON)

    /** The text with Android's pattern handed to `java.time` as it is. */
    private fun asItComes(language: Locale, skeleton: String): String =
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(language, skeleton), language).format(NOON)

    private companion object {
        /** Monday, 16 November 2026, 14:05. */
        val NOON: LocalDateTime = LocalDateTime.of(2026, 11, 16, 14, 5)

        /** What the apps ask for. */
        val SKELETONS = listOf("Hm", "hm", "EEEdMMM", "EEEdMMMy", "EEEEdMMMM", "EEEEdMMMMy", "dMMM", "dMMMy", "dMMMMy", "MMMMy")

        /** What Android has before "PM" in American English. */
        const val NARROW_SPACE = '\u202f'
    }
}
