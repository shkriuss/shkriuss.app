package app.shkriuss.feature.trades

import android.icu.util.ULocale
import app.shkriuss.core.money.DecimalMarks
import java.math.BigInteger
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Prices and quantities as whole hundred-millionths: typed, shown and put back into a field (docs/apps/trades/spec.md, "Prices and quantities" and "Typing a number"). */
@RunWith(RobolectricTestRunner::class)
class NumbersTest {
    private fun price(typed: String, marks: DecimalMarks = POINT) = NumberText.price(typed, marks)

    private fun quantity(typed: String, marks: DecimalMarks = POINT) = NumberText.quantity(typed, marks)

    @Test
    fun aNumberIsReadToTheLastOfEightPlaces() {
        mapOf(
            "10" to 1_000_000_000L,
            "1.08345" to 108_345_000L,
            "0.00000001" to 1L,
            "0.10000000" to 10_000_000L,
            ".5" to 50_000_000L,
            "5." to 500_000_000L,
            "007" to 700_000_000L,
            "9999999999.99999999" to 999_999_999_999_999_999L,
            "00000000000009999999999.99999999" to 999_999_999_999_999_999L,
        ).forEach { (typed, value) ->
            assertEquals(typed, TypedNumber.Read(value), price(typed))
            assertEquals(typed, TypedNumber.Read(value), quantity(typed))
        }
    }

    @Test
    fun zeroIsAPriceAndNoQuantity() {
        listOf("0", "0.0", ".0", "0.00000000", "000").forEach {
            assertEquals(it, TypedNumber.Read(0), price(it))
            assertEquals(it, TypedNumber.Refused(NumberProblem.ZERO), quantity(it))
        }
    }

    @Test
    fun whatIsNotOneNumberSaysWhy() {
        mapOf(
            "" to NumberProblem.EMPTY,
            "." to NumberProblem.NOT_DIGITS,
            "-1" to NumberProblem.NOT_DIGITS,
            "+1" to NumberProblem.NOT_DIGITS,
            " 1" to NumberProblem.NOT_DIGITS,
            "1 000" to NumberProblem.NOT_DIGITS,
            "1,000" to NumberProblem.NOT_DIGITS,
            "1.2.3" to NumberProblem.NOT_DIGITS,
            "1e5" to NumberProblem.NOT_DIGITS,
            "ten" to NumberProblem.NOT_DIGITS,
            "٣" to NumberProblem.NOT_DIGITS,
            "1\n" to NumberProblem.NOT_DIGITS,
            "0.000000001" to NumberProblem.TOO_MANY_PLACES,
            "1.000000000" to NumberProblem.TOO_MANY_PLACES,
            "10000000000" to NumberProblem.TOO_LARGE,
            "9".repeat(100_000) to NumberProblem.TOO_LARGE,
        ).forEach { (typed, problem) ->
            assertEquals(typed.take(20), TypedNumber.Refused(problem), price(typed))
            assertEquals(typed.take(20), TypedNumber.Refused(problem), quantity(typed))
        }
    }

    @Test
    fun theDecimalMarkIsThePhonesOrOneItDoesNotGroupWith() {
        assertEquals(TypedNumber.Read(150_000_000), price("1,5", COMMA))
        assertEquals("A full stop groups there", TypedNumber.Refused(NumberProblem.NOT_DIGITS), price("1.5", COMMA))
        val french = DecimalMarks(decimal = ',', grouping = '\u202f')
        assertEquals(TypedNumber.Read(150_000_000), price("1.5", french))
        assertEquals(TypedNumber.Read(150_000_000), price("1,5", french))
        assertEquals(TypedNumber.Refused(NumberProblem.NOT_DIGITS), price("1,5.5", french))
    }

    @Test
    fun aFieldThatEditsHoldsTheNumberAsItIsTyped() {
        assertEquals("10", NumberText.ofQuantity(units("10"), POINT))
        assertEquals("1200000", NumberText.ofQuantity(units("1200000"), POINT))
        assertEquals("0,25", NumberText.ofQuantity(units("0.25"), COMMA))
        assertEquals("0.00000001", NumberText.ofQuantity(1, POINT))
        assertEquals("100.00", NumberText.ofPrice(units("100"), "USD", POINT))
        assertEquals("112.25", NumberText.ofPrice(units("112.25"), "USD", POINT))
        assertEquals("1,08345", NumberText.ofPrice(units("1.08345"), "USD", COMMA))
        assertEquals("1250", NumberText.ofPrice(units("1250"), "JPY", POINT))
        assertEquals("0.5", NumberText.ofPrice(units("0.5"), "JPY", POINT))
        assertEquals("0.500", NumberText.ofPrice(units("0.5"), "KWD", POINT))
        assertEquals("0.00", NumberText.ofPrice(0, "USD", POINT))
    }

    @Test
    fun aFieldThatIsNotTouchedGivesTheSameNumberInEveryLanguage() {
        val values = listOf(1L, 10L, units("0.1"), units("10"), units("1234567.891"), HundredMillionths.MOST)
        ULocale.getAvailableLocales().map { DecimalMarks.of(it.toLocale()) }.distinct().forEach { marks ->
            values.forEach { value ->
                assertEquals("$marks", TypedNumber.Read(value), quantity(NumberText.ofQuantity(value, marks), marks))
                listOf("USD", "JPY", "KWD").forEach { assertEquals("$marks", TypedNumber.Read(value), price(NumberText.ofPrice(value, it, marks), marks)) }
            }
        }
    }

    @Test
    fun quantitiesAndPricesShowInThePhonesFormat() {
        fun shown(text: String, locale: Locale = Locale.UK) = NumberFormat.quantity(BigInteger.valueOf(units(text)), locale)
        assertEquals("10", shown("10"))
        assertEquals("0.25", shown("0.25"))
        assertEquals("1,234,567.00000001", shown("1234567.00000001"))
        assertEquals("1.234.567,5", shown("1234567.5", Locale.GERMANY))
        assertEquals("100.00 USD", NumberFormat.price(units("100"), "USD", Locale.UK))
        assertEquals("1.08345 USD", NumberFormat.price(units("1.08345"), "USD", Locale.UK))
        assertEquals("1,250 JPY", NumberFormat.price(units("1250"), "JPY", Locale.UK))
        assertEquals("1,250.5 JPY", NumberFormat.price(units("1250.5"), "JPY", Locale.UK))
        assertEquals("0.000 KWD", NumberFormat.price(0, "KWD", Locale.UK))
    }

    @Test
    fun aSumPast64BitsShowsWhole() {
        val ten = BigInteger.valueOf(HundredMillionths.MOST).multiply(BigInteger.TEN)
        assertTrue(ten > BigInteger.valueOf(Long.MAX_VALUE))
        assertEquals("99,999,999,999.9999999", NumberFormat.quantity(ten, Locale.UK))
    }

    @Test
    fun everyLanguageOfAndroidShowsThem() {
        ULocale.getAvailableLocales().map(ULocale::toLocale).forEach { locale ->
            assertTrue("$locale", NumberFormat.quantity(BigInteger.valueOf(units("1234.5")), locale).isNotBlank())
            assertTrue("$locale", NumberFormat.price(units("1234.5"), "EUR", locale).endsWith(" EUR"))
        }
    }
}
