package app.shkriuss.feature.meals.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.feature.meals.DaySummary
import app.shkriuss.feature.meals.Meal
import app.shkriuss.feature.meals.MealKind
import java.time.LocalDate
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * How Meals' screens write dates, times, sizes and lines, and what
 * TalkBack reads for them (docs/apps/meals/spec.md, "Screens", "Limits,
 * defaults and units" and "TalkBack"), in British English, whose dates are
 * those of the spec's examples.
 */
@RunWith(RobolectricTestRunner::class)
class MealsFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val format = MealsFormat(resources, Locale.UK)

    private val today = LocalDate.of(2026, 12, 16)

    private fun meal(name: String = "Khachapuri", kind: MealKind = MealKind.LUNCH, minute: Int = 13 * 60 + 5) =
        Meal("00000000-0000-4000-8000-000000000001", kind, name, today, minute, "", createdAt = 1, changeNumber = 1)

    @Test
    fun datesAndTimesFollowThePhonesLanguageAndClock() {
        assertEquals("Wed, 16 Dec 2026", format.formDate(today))
        assertEquals("Thursday, 12 November 2026", format.fullDate(LocalDate.of(2026, 11, 12)))
        assertEquals("13:05", format.time(13 * 60 + 5))
        assertEquals("00:00", format.time(0))
        assertTrue(MealsFormat(resources, Locale.UK, is24Hour = false).time(13 * 60 + 5).startsWith("1:05"))
    }

    @Test
    fun aDayOfHistoryIsTodayYesterdayOrItsDateWithItsYearWhenItIsNotThisYear() {
        assertEquals("Today", format.historyDay(today, today))
        assertEquals("Yesterday", format.historyDay(today.minusDays(1), today))
        assertEquals("Thu 12 Nov", format.historyDay(LocalDate.of(2026, 11, 12), today))
        assertEquals("Fri, 12 Dec 2025", format.historyDay(LocalDate.of(2025, 12, 12), today))
    }

    @Test
    fun aMealsRowHasItsNameOrItsKindAndALineOfTheKindTimeAndPhotos() {
        assertEquals("Khachapuri", format.mealTitle(meal()))
        assertEquals("Lunch · 13:05 · 2 photos", format.mealLine(meal(), photos = 2))
        assertEquals("Lunch · 13:05 · 1 photo", format.mealLine(meal(), photos = 1))
        assertEquals("Lunch · 13:05", format.mealLine(meal(), photos = 0))
        val noName = meal(name = "", kind = MealKind.SNACK, minute = 16 * 60 + 30)
        assertEquals("Snack", format.mealTitle(noName))
        assertEquals("16:30 · 2 photos", format.mealLine(noName, photos = 2))
        assertEquals("16:30", format.mealLine(noName, photos = 0))
    }

    @Test
    fun talkBackReadsAMealsRowAsOneSentence() {
        assertEquals("Khachapuri, lunch at 13:05, 2 photos", format.mealSpoken(meal(), photos = 2))
        assertEquals("Khachapuri, lunch at 13:05", format.mealSpoken(meal(), photos = 0))
        assertEquals("Lunch at 13:05", format.mealSpoken(meal(name = ""), photos = 0))
        assertEquals("Breakfast at 08:00, 1 photo", format.mealSpoken(meal(name = "", kind = MealKind.BREAKFAST, minute = 8 * 60), photos = 1))
    }

    @Test
    fun aDayOfHistoryCountsItsMealsAndPhotos() {
        val yesterday = DaySummary(today.minusDays(1), meals = 3, photos = 2)
        assertEquals("3 meals · 2 photos", format.dayLine(yesterday))
        assertEquals("Yesterday, 3 meals, 2 photos", format.daySpoken(yesterday, today))
        val one = DaySummary(LocalDate.of(2026, 11, 12), meals = 1, photos = 0)
        assertEquals("1 meal", format.dayLine(one))
        assertEquals("Thursday 12 November, 1 meal", format.daySpoken(one, today))
        assertEquals("1,200 meals", format.dayLine(DaySummary(today, meals = 1_200, photos = 0)))
    }

    @Test
    fun aPhotoIsNamedByItsNumber() {
        assertEquals("Photo 2 of 3", format.photoOf(index = 1, count = 3))
    }

    @Test
    fun sizesAreInStepsOf1000WithOneDecimalUnder10() {
        assertEquals("0 B", format.size(0))
        assertEquals("512 B", format.size(512))
        assertEquals("999 B", format.size(999))
        assertEquals("1 MB", format.size(999_500))
        assertEquals("2.4 MB", format.size(2_400_000))
        assertEquals("2.4 MB", format.size(2_449_999))
        assertEquals("2.5 MB", format.size(2_450_000))
        assertEquals("10 MB", format.size(9_960_000))
        assertEquals("160 MB", format.size(160_000_000))
        assertEquals("1 GB", format.size(999_600_000))
        assertEquals("2 GB", format.size(2_000_000_000))
        assertEquals("1,200 GB", format.size(1_200_000_000_000))
    }

    @Test
    fun countsAreInThePhonesNumberFormat() {
        assertEquals("12,345", format.number(12_345))
    }

    /** Android's settings offer neither Toki Pona nor a calendar in the language. `java.time` refuses the patterns for both. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsDatesToo() {
        assertEquals("#13:05", MealsFormat(resources, Locale.forLanguageTag("tok")).time(13 * 60 + 5))
        assertEquals("Wed, Dec 16, 2026", MealsFormat(resources, Locale.forLanguageTag("en-US-u-ca-chinese")).formDate(today))
    }
}
