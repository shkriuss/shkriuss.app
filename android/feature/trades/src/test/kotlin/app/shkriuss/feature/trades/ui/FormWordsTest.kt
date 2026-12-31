package app.shkriuss.feature.trades.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.money.AmountProblem
import app.shkriuss.core.money.Currencies
import app.shkriuss.feature.trades.NumberProblem
import app.shkriuss.feature.trades.TextProblem
import app.shkriuss.feature.trades.TradeText
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The words under each wrong field of the three forms, and above the currencies that a trade can take (docs/apps/trades/spec.md, "Rules of the three forms" and "The currency dialog"). */
@RunWith(RobolectricTestRunner::class)
class FormWordsTest {
    private val resources = ApplicationProvider.getApplicationContext<Application>().resources
    private val words = FormWords(resources, Locale.UK)

    @Test
    fun theWordsUnderAQuantity() {
        assertEquals("Enter a quantity.", words.quantityProblem(NumberProblem.EMPTY))
        assertEquals("Enter the quantity in digits, such as 12.5.", words.quantityProblem(NumberProblem.NOT_DIGITS))
        assertEquals("Enter a quantity above zero.", words.quantityProblem(NumberProblem.ZERO))
        assertEquals("A quantity has at most 8 decimal places.", words.quantityProblem(NumberProblem.TOO_MANY_PLACES))
        assertEquals("A quantity is at most 9,999,999,999.99999999.", words.quantityProblem(NumberProblem.TOO_LARGE))
    }

    @Test
    fun theWordsUnderAPrice() {
        assertEquals("Enter a price.", words.priceProblem(NumberProblem.EMPTY, "USD"))
        assertEquals("Enter the price in digits, such as 12.50.", words.priceProblem(NumberProblem.NOT_DIGITS, "USD"))
        assertEquals("A price has at most 8 decimal places.", words.priceProblem(NumberProblem.TOO_MANY_PLACES, "USD"))
        assertEquals("A price is at most 9,999,999,999.99999999 USD.", words.priceProblem(NumberProblem.TOO_LARGE, "USD"))
        assertEquals("Quantity times price is at most 999,999,999,999 USD.", words.priceProblem(NumberProblem.VALUE_TOO_LARGE, "USD"))
    }

    @Test
    fun theWordsUnderAFee() {
        assertEquals("Enter the fee in digits, such as 1.50.", words.feeProblem(AmountProblem.NOT_DIGITS, "USD"))
        assertEquals("Enter the fee in digits, such as 1.500.", words.feeProblem(AmountProblem.NOT_DIGITS, "KWD"))
        assertEquals("Enter the fee in digits, such as 150.", words.feeProblem(AmountProblem.NOT_DIGITS, "JPY"))
        assertEquals("USD has 2 decimal places.", words.feeProblem(AmountProblem.TOO_MANY_PLACES, "USD"))
        assertEquals("JPY has no decimal places.", words.feeProblem(AmountProblem.TOO_MANY_PLACES, "JPY"))
        assertEquals("A fee is at most 9,999,999,999.99 USD.", words.feeProblem(AmountProblem.TOO_LARGE, "USD"))
        // An empty fee is no fee.
        assertNull(words.feeProblem(AmountProblem.EMPTY, "USD"))
        assertNull(words.feeProblem(AmountProblem.ZERO, "USD"))
    }

    @Test
    fun theWordsUnderAText() {
        assertEquals("Enter the asset, such as AAPL.", words.textProblem(TradeText.ASSET, TextProblem.EMPTY))
        assertEquals("An asset has at most 40 characters.", words.textProblem(TradeText.ASSET, TextProblem.TOO_LONG))
        assertEquals("A reason has at most 2,000 characters.", words.textProblem(TradeText.REASON, TextProblem.TOO_LONG))
        assertEquals("A lesson has at most 2,000 characters.", words.textProblem(TradeText.LESSON, TextProblem.TOO_LONG))
    }

    @Test
    fun theLineAboveTheCurrenciesOfATrade() {
        assertEquals("Only currencies with 2 decimal places, as USD has, so that the fees stay right.", words.onlyCurrencies("USD"))
        assertEquals("Only currencies with 3 decimal places, as KWD has, so that the fees stay right.", words.onlyCurrencies("KWD"))
        assertEquals("Only currencies with no decimal places, as JPY has, so that the fees stay right.", words.onlyCurrencies("JPY"))
    }

    /** An example is a number as the user would type it on this phone, in every currency of the table. */
    @Test
    fun theExamplesHaveThePhonesDecimalMark() {
        val inGermany = FormWords(resources, Locale.GERMANY)
        assertEquals("Enter the quantity in digits, such as 12,5.", inGermany.quantityProblem(NumberProblem.NOT_DIGITS))
        assertEquals("Enter the price in digits, such as 12,50.", inGermany.priceProblem(NumberProblem.NOT_DIGITS, "EUR"))
        assertEquals("Enter the fee in digits, such as 1,50.", inGermany.feeProblem(AmountProblem.NOT_DIGITS, "EUR"))
        assertEquals("A quantity is at most 9.999.999.999,99999999.", inGermany.quantityProblem(NumberProblem.TOO_LARGE))
        Currencies.codes.forEach { code -> checkNotNull(words.feeProblem(AmountProblem.NOT_DIGITS, code)) }
    }
}
