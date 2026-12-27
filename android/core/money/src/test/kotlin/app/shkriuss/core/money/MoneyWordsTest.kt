package app.shkriuss.core.money

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The words about money that every app says in the same way: a currency's
 * name and row, and the words under a wrong amount
 * (docs/apps/budget/spec.md, "Money", point 8, and "The entry form", rule
 * 1), in British English and with a German phone's numbers.
 */
@RunWith(RobolectricTestRunner::class)
class MoneyWordsTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val words = MoneyWords(resources, Locale.UK)

    @Test
    fun aCurrencyHasItsNameAndItsCodeOrTheCodeAlone() {
        assertName("Georgian lari", words.currencyName("GEL"))
        assertName("Georgian lari (GEL)", words.currencyRow("GEL"))
        assertEquals("Lari (GEL)", words.currencyRow("GEL", name = "Lari"))
        // Android has no name for a code, and the code stands in its place.
        assertEquals("ZZZ", words.currencyName("ZZZ"))
        assertEquals("ZZZ", words.currencyRow("ZZZ"))
        assertEquals("GEL", words.currencyRow("GEL", name = null))
    }

    @Test
    fun theWordsUnderAnAmountAreInTheCurrencysDecimalPlaces() {
        assertEquals("Enter an amount.", problem(AmountProblem.EMPTY, "GEL"))
        assertEquals("Enter the amount in digits, such as 12.50.", problem(AmountProblem.NOT_DIGITS, "GEL"))
        assertEquals("Enter the amount in digits, such as 12.", problem(AmountProblem.NOT_DIGITS, "JPY"))
        assertEquals("Enter the amount in digits, such as 12.500.", problem(AmountProblem.NOT_DIGITS, "KWD"))
        assertEquals("Enter an amount above zero.", problem(AmountProblem.ZERO, "GEL"))
        assertEquals("GEL has 2 decimal places.", problem(AmountProblem.TOO_MANY_PLACES, "GEL"))
        assertEquals("KWD has 3 decimal places.", problem(AmountProblem.TOO_MANY_PLACES, "KWD"))
        assertEquals("JPY has no decimal places.", problem(AmountProblem.TOO_MANY_PLACES, "JPY"))
    }

    @Test
    fun theLargestAmountIsTheOneOfTheApp() {
        assertEquals("An amount is at most 9,999,999,999.99 GEL.", problem(AmountProblem.TOO_LARGE, "GEL"))
        assertEquals("An amount is at most 999,999,999,999 JPY.", problem(AmountProblem.TOO_LARGE, "JPY"))
        assertEquals("An amount is at most 5.00 GEL.", words.amountProblem(AmountProblem.TOO_LARGE, "GEL", most = 500))
    }

    @Test
    fun theNumbersTakeThePhonesMarksAndDigits() {
        val german = MoneyWords(resources, Locale.GERMANY)
        assertEquals("Enter the amount in digits, such as 12,50.", german.amountProblem(AmountProblem.NOT_DIGITS, "EUR", MOST))
        assertEquals("An amount is at most 9.999.999.999,99 EUR.", german.amountProblem(AmountProblem.TOO_LARGE, "EUR", MOST))
        val arabic = MoneyWords(resources, Locale.forLanguageTag("ar-EG-u-nu-arab"))
        assertEquals("KWD has ٣ decimal places.", arabic.amountProblem(AmountProblem.TOO_MANY_PLACES, "KWD", MOST))
    }

    private fun problem(problem: AmountProblem, currency: String): String = words.amountProblem(problem, currency, MOST)

    /** Android may write the names of currencies with capitals, "Georgian Lari", and the spec's examples have none: the case is not compared. */
    private fun assertName(expected: String, actual: String) = assertEquals(expected.lowercase(Locale.UK), actual.lowercase(Locale.UK))

    private companion object {
        /** The largest amount of these tests: 9,999,999,999.99 GEL, as in Budget. */
        const val MOST = 999_999_999_999L
    }
}
