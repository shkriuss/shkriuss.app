package app.shkriuss.core.money

import android.icu.util.ULocale
import java.math.BigDecimal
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
 * The table of currencies, the reading of a typed amount, the text of an
 * amount to edit, and how amounts and names show
 * (docs/apps/budget/spec.md, "Money", and ADR 0048).
 */
@RunWith(RobolectricTestRunner::class)
class MoneyTest {
    // The table.

    @Test
    fun theTableHoldsEachCurrentCurrencyOnceWithItsDecimalPlaces() {
        assertEquals(155, TABLE.split(' ').size)
        assertEquals(TABLE, Currencies.codes.joinToString(" ") { "$it:${Currencies.placesOf(it)}" })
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
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12,50", "GEL", georgian, MOST))
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12.50", "GEL", georgian, MOST))
        // An English phone groups with a comma: it is no mark there.
        assertEquals(TypedAmount.Refused(AmountProblem.NOT_DIGITS), read("12,50"))
        val german = DecimalMarks(decimal = ',', grouping = '.')
        assertEquals(TypedAmount.Refused(AmountProblem.NOT_DIGITS), AmountText.read("1.250", "GEL", german, MOST))
        assertEquals(TypedAmount.Amount(1250), AmountText.read("12,5", "GEL", german, MOST))
    }

    @Test
    fun theMarksAreThoseOfThePhonesLanguage() {
        assertEquals(DecimalMarks(decimal = '.', grouping = ','), DecimalMarks.of(Locale.US))
        assertEquals(DecimalMarks(decimal = ',', grouping = '.'), DecimalMarks.of(Locale.GERMANY))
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
    fun anAmountIsFromOneToTheMostMinorUnitsOfTheAppInEveryCurrency() {
        assertEquals(TypedAmount.Amount(1), read("0.01"))
        assertEquals(TypedAmount.Amount(MOST), read("9999999999.99"))
        assertEquals(TypedAmount.Amount(MOST), read("999999999999", "JPY"))
        assertEquals(TypedAmount.Amount(MOST), read("999999999.999", "KWD"))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), read("1000000000000", "JPY"))
        // Far past 64 bits, still exact: too large, never wrong.
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), read("9".repeat(40)))
        // Each app has its own limit, up to the largest 64-bit number.
        assertEquals(TypedAmount.Amount(500), AmountText.read("5", "GEL", ENGLISH_MARKS, most = 500))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), AmountText.read("5.01", "GEL", ENGLISH_MARKS, most = 500))
        assertEquals(TypedAmount.Amount(Long.MAX_VALUE), AmountText.read("92233720368547758.07", "GEL", ENGLISH_MARKS, Long.MAX_VALUE))
        assertEquals(TypedAmount.Refused(AmountProblem.TOO_LARGE), AmountText.read("92233720368547758.08", "GEL", ENGLISH_MARKS, Long.MAX_VALUE))
    }

    @Test
    fun theTextToEditHasExactlyTheDecimalPlacesAndReadsBackToTheSameAmount() {
        assertEquals("1240.50", AmountText.of(124_050, "GEL", ENGLISH_MARKS))
        assertEquals("0.05", AmountText.of(5, "GEL", ENGLISH_MARKS))
        assertEquals("12500", AmountText.of(12_500, "JPY", ENGLISH_MARKS))
        assertEquals("1,250", AmountText.of(1250, "KWD", DecimalMarks(',', '.')))
        assertEquals("9999999999.99", AmountText.of(MOST, "GEL", ENGLISH_MARKS))
        for (code in Currencies.codes) {
            for (minor in listOf(1L, 99L, 1_000L, 123_456_789L, MOST)) {
                assertEquals("$minor $code", TypedAmount.Amount(minor), AmountText.read(AmountText.of(minor, code, ENGLISH_MARKS), code, ENGLISH_MARKS, MOST))
            }
        }
    }

    // Showing.

    @Test
    fun anAmountShowsInThePhonesFormatWithExactlyItsDecimalPlacesThenTheCode() {
        assertEquals("1,240.50 GEL", MoneyFormat.amount(Money(124_050, "GEL"), Locale.US))
        assertEquals("12,500 JPY", MoneyFormat.amount(Money(12_500, "JPY"), Locale.US))
        assertEquals("1.250 KWD", MoneyFormat.amount(Money(1250, "KWD"), Locale.US))
        assertEquals("0.05 GEL", MoneyFormat.amount(Money(5, "GEL"), Locale.US))
        assertEquals("9,999,999,999.99 GEL", MoneyFormat.amount(Money(MOST, "GEL"), Locale.US))
        assertEquals("1.240,50 GEL", MoneyFormat.amount(Money(124_050, "GEL"), Locale.GERMANY))
    }

    @Test
    fun aTotalShowsExactlyAtAnySize() {
        val total = BigInteger.valueOf(MOST).multiply(BigInteger.valueOf(100_000))
        assertEquals("999,999,999,999,000.00 GEL", MoneyFormat.amount(total, "GEL", Locale.US))
        assertEquals("0.00 GEL", MoneyFormat.amount(BigInteger.ZERO, "GEL", Locale.US))
        assertEquals("92,233,720,368,547,758.08 GEL", MoneyFormat.amount(PAST_64_BITS, "GEL", Locale.US))
        assertEquals("9,223,372,036,854,775.808 KWD", MoneyFormat.amount(PAST_64_BITS, "KWD", Locale.US))
    }

    @Test
    fun talkBackReadsAnAmountWithTheCurrencysFullNameInItsDecimalPlaces() {
        assertEquals("1,240.50 Georgian laris", MoneyFormat.spoken(BigInteger.valueOf(124_050), "GEL", Locale.US).lowercaseName())
        // In English a number with decimals shown takes the plural.
        assertEquals("1.00 Georgian laris", MoneyFormat.spoken(BigInteger.valueOf(100), "GEL", Locale.US).lowercaseName())
        assertEquals("1 Paraguayan guarani", MoneyFormat.spoken(BigInteger.ONE, "PYG", Locale.US).lowercaseName())
        assertEquals("12,500 Japanese yen", MoneyFormat.spoken(BigInteger.valueOf(12_500), "JPY", Locale.US).lowercaseName())
        // The table's decimal places, not Android's.
        assertEquals("1.250 Iraqi dinars", MoneyFormat.spoken(BigInteger.valueOf(1250), "IQD", Locale.US).lowercaseName())
        val total = BigInteger.valueOf(MOST).multiply(BigInteger.valueOf(100_000))
        assertTrue(MoneyFormat.spoken(total, "GEL", Locale.US).startsWith("999,999,999,999,000.00 "))
        assertEquals("92,233,720,368,547,758.08 Georgian laris", MoneyFormat.spoken(PAST_64_BITS, "GEL", Locale.US).lowercaseName())
    }

    @Test
    fun talkBackReadsAPriceWithTheCurrencysPlacesAndMoreOnlyAsNeeded() {
        fun spoken(price: String, currency: String, locale: Locale = Locale.US) =
            MoneyFormat.spokenPrice(BigDecimal(price), currency, mostPlaces = 8, locale)
        assertEquals("100.00 US dollars", spoken("100.00000000", "USD"))
        assertEquals("1.08345 US dollars", spoken("1.08345000", "USD"))
        assertEquals("0.00000001 US dollars", spoken("0.00000001", "USD"))
        assertEquals("1,250 Japanese yen", spoken("1250.00000000", "JPY"))
        assertEquals("1,250.5 Japanese yen", spoken("1250.50000000", "JPY"))
        assertEquals("9,999,999,999.99999999 US dollars", spoken("9999999999.99999999", "USD"))
        // The plural goes with the number as it shows.
        assertEquals("1 Paraguayan guarani", spoken("1.00000000", "PYG"))
        assertEquals("1.240,505 euros", spoken("1240.50500000", "EUR", Locale.forLanguageTag("en-DE")))
    }

    /**
     * In some languages and regions Android has a format of its own for a
     * currency, such as the euro in English with Germany as region, or the
     * lira in Turkish. `UnitWidth.FULL_NAME` of ICU throws there.
     */
    @Test
    fun talkBackReadsAnAmountInEveryLanguageAndRegionOfAndroid() {
        val minor = BigInteger.valueOf(124_050)
        assertEquals("1.240,50 euros", MoneyFormat.spoken(minor, "EUR", Locale.forLanguageTag("en-DE")).lowercaseName())
        assertEquals("1.240,50 Georgian laris", MoneyFormat.spoken(minor, "GEL", Locale.forLanguageTag("en-DE")).lowercaseName())
        assertEquals("1.240,50 Türk lirası", MoneyFormat.spoken(minor, "TRY", Locale.forLanguageTag("tr-TR")))
        assertEquals("1.240,50 Euro", MoneyFormat.spoken(minor, "EUR", Locale.forLanguageTag("tr-TR")))
        // Swahili is one of the languages that say the name first.
        assertEquals("lari za Jiojia 1,240.50", MoneyFormat.spoken(minor, "GEL", Locale.forLanguageTag("sw-KE")))

        val locales = ULocale.getAvailableLocales().map(ULocale::toLocale)
        assertTrue("${locales.size} locales", locales.size > 500)
        locales.forEach { locale ->
            // The number is the same in every currency with these decimal places.
            val numbers = listOf("JPY", "GEL", "KWD").associate { Currencies.placesOf(it) to MoneyFormat.number(minor, it, locale) }
            Currencies.codes.forEach { code ->
                val spoken = MoneyFormat.spoken(minor, code, locale)
                val number = numbers.getValue(Currencies.placesOf(code))
                assertTrue("$locale $code: $spoken", number in spoken && spoken.length > number.length && '¤' !in spoken)
            }
        }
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
        assertTrue("Spaces around it do not count", CurrencyNames.matches(" lari ", "GEL", "Georgian lari"))
        assertTrue(CurrencyNames.matches("", "GEL", "Georgian lari"))
        assertTrue(CurrencyNames.matches("cordoba", "NIO", "Nicaraguan córdoba"))
        assertTrue(CurrencyNames.matches("córdoba", "NIO", "Nicaraguan cordoba"))
        assertFalse(CurrencyNames.matches("euro", "GEL", "Georgian lari"))
        assertFalse(CurrencyNames.matches("lari", "GEL", null))
    }

    private fun read(typed: String, currency: String = "GEL"): TypedAmount = AmountText.read(typed, currency, ENGLISH_MARKS, MOST)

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

    private companion object {
        /** One more than the largest 64-bit number: 9,223,372,036,854,775,808 minor units. */
        val PAST_64_BITS: BigInteger = BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE)

        /** The largest amount of these tests: 9,999,999,999.99 GEL, as in Budget. */
        const val MOST = 999_999_999_999L

        /** The decimal marks of an English phone: a full stop for decimals, a comma for grouping. */
        val ENGLISH_MARKS: DecimalMarks = DecimalMarks(decimal = '.', grouping = ',')

        /**
         * Each code of ISO 4217's list of current currencies with its
         * decimal places, from A to Z, less the codes that the spec leaves
         * out ("Money", point 2). No code is ever taken out, and no
         * decimal places ever change. A new code raises the data version
         * of each app with money (point 4). The tests of each app tie its
         * data version to the table that it shipped with.
         */
        const val TABLE =
            "AED:2 AFN:2 ALL:2 AMD:2 AOA:2 ARS:2 AUD:2 AWG:2 AZN:2 BAM:2 BBD:2 " +
            "BDT:2 BHD:3 BIF:0 BMD:2 BND:2 BOB:2 BRL:2 BSD:2 BTN:2 BWP:2 BYN:2 " +
            "BZD:2 CAD:2 CDF:2 CHF:2 CLP:0 CNY:2 COP:2 CRC:2 CUP:2 CVE:2 CZK:2 " +
            "DJF:0 DKK:2 DOP:2 DZD:2 EGP:2 ERN:2 ETB:2 EUR:2 FJD:2 FKP:2 GBP:2 " +
            "GEL:2 GHS:2 GIP:2 GMD:2 GNF:0 GTQ:2 GYD:2 HKD:2 HNL:2 HTG:2 HUF:2 " +
            "IDR:2 ILS:2 INR:2 IQD:3 IRR:2 ISK:0 JMD:2 JOD:3 JPY:0 KES:2 KGS:2 " +
            "KHR:2 KMF:0 KPW:2 KRW:0 KWD:3 KYD:2 KZT:2 LAK:2 LBP:2 LKR:2 LRD:2 " +
            "LSL:2 LYD:3 MAD:2 MDL:2 MGA:2 MKD:2 MMK:2 MNT:2 MOP:2 MRU:2 MUR:2 " +
            "MVR:2 MWK:2 MXN:2 MYR:2 MZN:2 NAD:2 NGN:2 NIO:2 NOK:2 NPR:2 NZD:2 " +
            "OMR:3 PAB:2 PEN:2 PGK:2 PHP:2 PKR:2 PLN:2 PYG:0 QAR:2 RON:2 RSD:2 " +
            "RUB:2 RWF:0 SAR:2 SBD:2 SCR:2 SDG:2 SEK:2 SGD:2 SHP:2 SLE:2 SOS:2 " +
            "SRD:2 SSP:2 STN:2 SVC:2 SYP:2 SZL:2 THB:2 TJS:2 TMT:2 TND:3 TOP:2 " +
            "TRY:2 TTD:2 TWD:2 TZS:2 UAH:2 UGX:0 USD:2 UYU:2 UZS:2 VED:2 VES:2 " +
            "VND:0 VUV:0 WST:2 XAF:0 XCD:2 XCG:2 XOF:0 XPF:0 YER:2 ZAR:2 ZMW:2 " +
            "ZWG:2"
    }
}
