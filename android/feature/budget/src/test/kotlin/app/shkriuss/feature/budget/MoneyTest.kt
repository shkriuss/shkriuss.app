package app.shkriuss.feature.budget

import java.math.BigInteger
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Budget's table of currencies, the reading of a typed amount, the text
 * of an amount to edit, and how amounts and names show
 * (docs/apps/budget/spec.md, "Money", and ADR 0048).
 */
@RunWith(RobolectricTestRunner::class)
class MoneyTest {
    // The table.

    @Test
    fun theTableHoldsEachCurrentCurrencyOnceWithZeroTwoOrThreeDecimalPlaces() {
        assertEquals(155, Currencies.codes.size)
        assertEquals(Currencies.codes.sorted(), Currencies.codes)
        assertEquals(Currencies.codes.toSet().size, Currencies.codes.size)
        assertTrue(Currencies.codes.all { it.matches(Regex("[A-Z]{3}")) })
        assertEquals(setOf(0, 2, 3), Currencies.codes.map(Currencies::placesOf).toSet())
    }

    @Test
    fun theDecimalPlacesAreIso4217sNotAndroids() {
        assertEquals(2, Currencies.placesOf("GEL"))
        assertEquals(0, Currencies.placesOf("JPY"))
        assertEquals(3, Currencies.placesOf("KWD"))
        // Android's own data gives other numbers for these ("Money", point 3).
        assertEquals(3, Currencies.placesOf("IQD"))
        assertEquals(2, Currencies.placesOf("RSD"))
        assertEquals(0, Currencies.placesOf("ISK"))
        assertEquals(0, Currencies.placesOf("UGX"))
    }

    @Test
    fun theTableLeavesOutFundsMetalsBondUnitsUnitsOfAccountTheTestCodeAndNoCurrency() {
        val leftOut = listOf(
            "BOV", "CHE", "CHW", "CLF", "COU", "MXV", "USN", "UYI", "UYW",
            "XAG", "XAU", "XPD", "XPT",
            "XBA", "XBB", "XBC", "XBD",
            "XDR", "XSU", "XUA", "XAD",
            "XTS", "XXX",
        )
        assertEquals(emptyList<String>(), leftOut.filter(Currencies::isCode))
    }

    @Test
    fun aCodeThatIsNotInTheTableHasNoDecimalPlaces() {
        assertFalse(Currencies.isCode("gel"))
        assertFalse(Currencies.isCode(""))
        assertThrowsIllegalArgument { Currencies.placesOf("ABC") }
    }

    @Test
    fun theDefaultIsTheCurrencyOfThePhonesRegionIfTheTableHasItElseUsd() {
        assertEquals("GEL", Currencies.defaultFor(Locale.forLanguageTag("ka-GE")))
        assertEquals("EUR", Currencies.defaultFor(Locale.GERMANY))
        assertEquals("JPY", Currencies.defaultFor(Locale.JAPAN))
        assertEquals("USD", Currencies.defaultFor(Locale.ENGLISH))
        // Antarctica has no currency.
        assertEquals("USD", Currencies.defaultFor(Locale.forLanguageTag("en-AQ")))
    }

    // Typing.

    @Test
    fun theDigitsBeforeTheMarkAreWholeUnitsAndThoseAfterItMinorUnits() {
        assertEquals(TypedAmount.Amount(1250), read("12.5"))
        assertEquals(TypedAmount.Amount(1200), read("12"))
        assertEquals(TypedAmount.Amount(1250), read("12.50"))
        assertEquals(TypedAmount.Amount(1200), read("12."))
        assertEquals(TypedAmount.Amount(50), read(".5"))
        assertEquals(TypedAmount.Amount(1250), read("1250", "JPY"))
        assertEquals(TypedAmount.Amount(1250), read("1.25", "KWD"))
        assertEquals(TypedAmount.Amount(1250), read("1.250", "KWD"))
    }

    @Test
    fun theMarkIsThePhonesOrAFullStopOrACommaThatThePhoneDoesNotGroupWith() {
        val georgian = DecimalMarks(decimal = ',', grouping = ' ')
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12,50", "GEL", georgian))
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12.50", "GEL", georgian))
        // An English phone groups with a comma: it is no mark there.
        assertEquals(TypedAmount.Refused(AmountProblem.NOT_DIGITS), read("12,50"))
        val german = DecimalMarks(decimal = ',', grouping = '.')
        assertEquals(TypedAmount.Refused(AmountProblem.NOT_DIGITS), AmountText.read("1.250", "GEL", german))
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12,5", "GEL", german))
    }

    @Test
    fun anyOtherCharacterIsRefused() {
        for (typed in listOf("1,240.50", "-12", "+12", "12 50", " 12", "12.5.0", "1e3", "١٢", ".", "12..5", "12,5.0")) {
            assertEquals(typed, TypedAmount.Refused(AmountProblem.NOT_DIGITS), read(typed))
        }
    }

    @Test
    fun eachProblemHasItsOwnWords() {
        assertEquals(TypedAmount.Refused(AmountProblem.EMPTY), read(""))
        assertEquals(TypedAmount.Refused(AmountProblem.ZERO), read("0"))
        assertEquals(TypedAmount.Refused(AmountProblem.ZERO), read("0.00"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_MANY_PLACES), read("12.505"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_MANY_PLACES), read("12.5", "JPY"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_MANY_PLACES), read("12.", "JPY"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_MANY_PLACES), read("1.2505", "KWD"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), read("10000000000"))
    }

    @Test
    fun anAmountIsOneTo999999999999MinorUnitsInEveryCurrency() {
        assertEquals(TypedAmount.Amount(1), read("0.01"))
        assertEquals(TypedAmount.Amount(BudgetLimits.MOST_AMOUNT_MINOR), read("9999999999.99"))
        assertEquals(TypedAmount.Amount(BudgetLimits.MOST_AMOUNT_MINOR), read("999999999999", "JPY"))
        assertEquals(TypedAmount.Amount(BudgetLimits.MOST_AMOUNT_MINOR), read("999999999.999", "KWD"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), read("1000000000000", "JPY"))
        // Far past 64 bits, still exact: too large, never wrong.
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), read("9".repeat(40)))
    }

    @Test
    fun theTextToEditHasExactlyTheDecimalPlacesAndReadsBackToTheSameAmount() {
        assertEquals("1240.50", AmountText.of(124_050, "GEL", ENGLISH_MARKS))
        assertEquals("0.05", AmountText.of(5, "GEL", ENGLISH_MARKS))
        assertEquals("12500", AmountText.of(12_500, "JPY", ENGLISH_MARKS))
        assertEquals("1,250", AmountText.of(1250, "KWD", DecimalMarks(',', '.')))
        assertEquals("9999999999.99", AmountText.of(BudgetLimits.MOST_AMOUNT_MINOR, "GEL", ENGLISH_MARKS))
        for (code in Currencies.codes) {
            for (minor in listOf(1L, 99L, 1_000L, 123_456_789L, BudgetLimits.MOST_AMOUNT_MINOR)) {
                assertEquals("$minor $code", TypedAmount.Amount(minor), AmountText.read(AmountText.of(minor, code, ENGLISH_MARKS), code, ENGLISH_MARKS))
            }
        }
    }

    // Showing.

    @Test
    fun anAmountShowsInThePhonesFormatWithExactlyItsDecimalPlacesThenTheCode() {
        assertEquals("1,240.50 GEL", MoneyFormat.amount(gel(124_050), Locale.US))
        assertEquals("12,500 JPY", MoneyFormat.amount(Money(12_500, "JPY"), Locale.US))
        assertEquals("1.250 KWD", MoneyFormat.amount(Money(1250, "KWD"), Locale.US))
        assertEquals("0.05 GEL", MoneyFormat.amount(gel(5), Locale.US))
        assertEquals("9,999,999,999.99 GEL", MoneyFormat.amount(gel(BudgetLimits.MOST_AMOUNT_MINOR), Locale.US))
        assertEquals("1.240,50 GEL", MoneyFormat.amount(gel(124_050), Locale.GERMANY))
    }

    @Test
    fun aTotalShowsExactlyAtAnySize() {
        val total = BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR).multiply(BigInteger.valueOf(100_000))
        assertEquals("999,999,999,999,000.00 GEL", MoneyFormat.amount(total, "GEL", Locale.US))
        assertEquals("0.00 GEL", MoneyFormat.amount(BigInteger.ZERO, "GEL", Locale.US))
    }

    @Test
    fun talkBackReadsAnAmountWithTheCurrencysFullNameInItsDecimalPlaces() {
        assertEquals("1,240.50 Georgian laris", MoneyFormat.spoken(BigInteger.valueOf(124_050), "GEL", Locale.US).lowercaseName())
        // In English a number with decimals shown takes the plural.
        assertEquals("1.00 Georgian laris", MoneyFormat.spoken(BigInteger.valueOf(100), "GEL", Locale.US).lowercaseName())
        assertEquals("1 Paraguayan guarani", MoneyFormat.spoken(BigInteger.ONE, "PYG", Locale.US).lowercaseName())
        assertEquals("12,500 Japanese yen", MoneyFormat.spoken(BigInteger.valueOf(12_500), "JPY", Locale.US).lowercaseName())
        // Budget's decimal places, not Android's.
        assertEquals("1.250 Iraqi dinars", MoneyFormat.spoken(BigInteger.valueOf(1250), "IQD", Locale.US).lowercaseName())
        val total = BigInteger.valueOf(BudgetLimits.MOST_AMOUNT_MINOR).multiply(BigInteger.valueOf(100_000))
        assertTrue(MoneyFormat.spoken(total, "GEL", Locale.US).startsWith("999,999,999,999,000.00 "))
    }

    @Test
    fun aNameComesFromAndroidInThePhonesLanguageOrTheCodeStandsInItsPlace() {
        assertEquals("Georgian Lari".lowercase(), CurrencyNames.nameOf("GEL", Locale.ENGLISH)?.lowercase())
        assertNull(CurrencyNames.nameOf("ZZZ", Locale.ENGLISH))
    }

    @Test
    fun theSearchKeepsTheCodesAndNamesThatHoldWhatIsTypedWithCaseAndAccentsIgnored() {
        assertTrue(CurrencyNames.matches("gel", "GEL", "Georgian lari"))
        assertTrue(CurrencyNames.matches("LARI", "GEL", "Georgian lari"))
        assertTrue(CurrencyNames.matches("", "GEL", "Georgian lari"))
        assertTrue(CurrencyNames.matches("cordoba", "NIO", "Nicaraguan córdoba"))
        assertTrue(CurrencyNames.matches("córdoba", "NIO", "Nicaraguan cordoba"))
        assertFalse(CurrencyNames.matches("euro", "GEL", "Georgian lari"))
        assertFalse(CurrencyNames.matches("lari", "GEL", null))
    }

    private fun read(typed: String, currency: String = "GEL"): TypedAmount = AmountText.read(typed, currency, ENGLISH_MARKS)

    /** This text with the currency's name in lower case after the number, as Android's data may give "Georgian Laris". */
    private fun String.lowercaseName(): String = substringBefore(' ') + " " + substringAfter(' ').let { it.first() + it.drop(1).lowercase() }

    private fun assertThrowsIllegalArgument(action: () -> Unit) {
        try {
            action()
        } catch (_: IllegalArgumentException) {
            return
        }
        throw AssertionError("Expected an IllegalArgumentException")
    }
}
